package com.bookie.datalifecycle.portable;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Catalog and identity operations on the Azure SQL database. Logical table and column names are
 * upper case, as backup archives store them; the database uses a case-sensitive collation with
 * lower-case identifiers, so {@link #physicalName} converts between the two.
 */
public final class SqlServerOperations {

  /** Recorded in archives; ones written before H2 support ended can also say {@code h2}. */
  public static final String VENDOR = "sqlserver";

  public static final String SCHEMA = "dbo";

  // SQLServerConnection.TRANSACTION_SNAPSHOT; by value to keep the driver off the compile path.
  static final int TRANSACTION_SNAPSHOT = 4096;

  private static final Set<String> NON_BOOKIE_TABLES = Set.of("FLYWAY_SCHEMA_HISTORY");

  private SqlServerOperations() {}

  public static String physicalName(String logicalName) {
    return logicalName.toLowerCase(Locale.ROOT);
  }

  public static String quote(String logicalName) {
    return "\"" + physicalName(logicalName).replace("\"", "\"\"") + "\"";
  }

  public static String qualified(String logicalTable) {
    return "\"" + SCHEMA + "\"." + quote(logicalTable);
  }

  public static boolean isBookieTable(String logicalName) {
    return !NON_BOOKIE_TABLES.contains(logicalName);
  }

  /**
   * Starts a read-consistent snapshot transaction on {@code connection}.
   *
   * @throws IllegalStateException when snapshot isolation is off for the database
   */
  static void beginSnapshot(Connection connection) throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet result =
            statement.executeQuery(
                "SELECT snapshot_isolation_state FROM sys.databases WHERE name = DB_NAME()")) {
      if (!result.next() || result.getInt(1) != 1) {
        throw new IllegalStateException(
            """
            Snapshot isolation is off for this database. Run \
            ALTER DATABASE CURRENT SET ALLOW_SNAPSHOT_ISOLATION ON and retry.\
            """);
      }
    }
    connection.setAutoCommit(false);
    connection.setTransactionIsolation(TRANSACTION_SNAPSHOT);
  }

  /** Allows or forbids explicit values in {@code table}'s identity column. */
  static void setIdentityInsert(Connection connection, String table, boolean enabled)
      throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute("SET IDENTITY_INSERT " + qualified(table) + (enabled ? " ON" : " OFF"));
    }
  }

  /** Moves {@code table}'s identity so newly generated values follow {@code floor}. */
  static void reseed(Connection connection, String table, long floor) throws SQLException {
    try (Statement statement = connection.createStatement()) {
      statement.execute(
          "DBCC CHECKIDENT ('"
              + SCHEMA
              + "."
              + physicalName(table)
              + "', RESEED, "
              + floor
              + ") WITH NO_INFOMSGS");
    }
  }

  /** The highest identity value in {@code table}, or 0 when it has no rows. */
  static long maxIdentity(Connection connection, String table, ColumnMetadata identity)
      throws SQLException {
    try (Statement statement = connection.createStatement();
        ResultSet result =
            statement.executeQuery(
                "SELECT MAX(" + quote(identity.name()) + ") FROM " + qualified(table))) {
      result.next();
      return result.getLong(1);
    }
  }

  /**
   * The family of a column type, so archives compare columns and values by meaning rather than by
   * exact SQL type.
   */
  public static String typeFamily(int jdbcType, String typeName) {
    String name = typeName == null ? "" : typeName.toUpperCase(Locale.ROOT);
    if (name.equals("UNIQUEIDENTIFIER")) {
      return "UUID";
    }
    return switch (jdbcType) {
      case Types.BIGINT, Types.INTEGER, Types.SMALLINT, Types.TINYINT -> "INTEGER";
      case Types.DECIMAL, Types.NUMERIC -> "DECIMAL";
      case Types.BOOLEAN, Types.BIT -> "BOOLEAN";
      case Types.CHAR,
          Types.VARCHAR,
          Types.NCHAR,
          Types.NVARCHAR,
          Types.LONGVARCHAR,
          Types.LONGNVARCHAR,
          Types.CLOB,
          Types.NCLOB ->
          "STRING";
      case Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY, Types.BLOB -> "BINARY";
      case Types.DOUBLE, Types.FLOAT, Types.REAL -> "FLOAT";
      case Types.DATE -> "DATE";
      case Types.TIME -> "TIME";
      case Types.TIMESTAMP -> "TIMESTAMP";
      // -155 is SQL Server's DATETIMEOFFSET.
      case Types.TIMESTAMP_WITH_TIMEZONE, -155 -> "TIMESTAMP_TZ";
      default -> "OTHER:" + name;
    };
  }

  /** One column of a Bookie table. */
  public record ColumnMetadata(
      String name, String family, int jdbcType, boolean autoIncrement, boolean generated) {}

  /** One Bookie table, with its columns in ordinal order and the Bookie tables it references. */
  public record TableMetadata(String name, List<ColumnMetadata> columns, Set<String> parents) {

    public List<ColumnMetadata> insertableColumns() {
      return columns.stream().filter(column -> !column.generated()).toList();
    }

    public ColumnMetadata identityColumn() {
      return columns.stream().filter(ColumnMetadata::autoIncrement).findFirst().orElse(null);
    }
  }

  /** Bookie tables in foreign-key order: every table follows the tables it references. */
  static List<TableMetadata> bookieTables(Connection connection) throws SQLException {
    DatabaseMetaData metadata = connection.getMetaData();
    Map<String, String> physicalByLogical = new TreeMap<>();
    try (ResultSet tables = metadata.getTables(null, SCHEMA, "%", new String[] {"TABLE"})) {
      while (tables.next()) {
        String physical = tables.getString("TABLE_NAME");
        String logical = physical.toUpperCase(Locale.ROOT);
        if (isBookieTable(logical)) {
          physicalByLogical.put(logical, physical);
        }
      }
    }
    Map<String, TableMetadata> byName = new LinkedHashMap<>();
    for (Map.Entry<String, String> table : physicalByLogical.entrySet()) {
      Map<Integer, ColumnMetadata> columns = new TreeMap<>();
      try (ResultSet rows = metadata.getColumns(null, SCHEMA, table.getValue(), "%")) {
        while (rows.next()) {
          int jdbcType = rows.getInt("DATA_TYPE");
          columns.put(
              rows.getInt("ORDINAL_POSITION"),
              new ColumnMetadata(
                  rows.getString("COLUMN_NAME").toUpperCase(Locale.ROOT),
                  typeFamily(jdbcType, rows.getString("TYPE_NAME")),
                  jdbcType,
                  "YES".equalsIgnoreCase(rows.getString("IS_AUTOINCREMENT")),
                  "YES".equalsIgnoreCase(rows.getString("IS_GENERATEDCOLUMN"))));
        }
      }
      Set<String> parents = new LinkedHashSet<>();
      try (ResultSet keys = metadata.getImportedKeys(null, SCHEMA, table.getValue())) {
        while (keys.next()) {
          String parent = keys.getString("PKTABLE_NAME").toUpperCase(Locale.ROOT);
          if (!parent.equals(table.getKey()) && physicalByLogical.containsKey(parent)) {
            parents.add(parent);
          }
        }
      }
      byName.put(
          table.getKey(),
          new TableMetadata(table.getKey(), List.copyOf(columns.values()), Set.copyOf(parents)));
    }
    return foreignKeyOrder(byName.values());
  }

  static List<TableMetadata> foreignKeyOrder(Iterable<TableMetadata> tables) {
    List<TableMetadata> remaining = new ArrayList<>();
    tables.forEach(remaining::add);
    remaining.sort(Comparator.comparing(TableMetadata::name));
    List<TableMetadata> ordered = new ArrayList<>();
    Set<String> placed = new LinkedHashSet<>();
    while (!remaining.isEmpty()) {
      List<TableMetadata> ready =
          remaining.stream().filter(table -> placed.containsAll(table.parents())).toList();
      if (ready.isEmpty()) {
        throw new IllegalStateException("Foreign keys between Bookie tables form a cycle");
      }
      ready.forEach(table -> placed.add(table.name()));
      ordered.addAll(ready);
      remaining.removeAll(ready);
    }
    return List.copyOf(ordered);
  }
}
