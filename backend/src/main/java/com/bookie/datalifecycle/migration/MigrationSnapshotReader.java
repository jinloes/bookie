package com.bookie.datalifecycle.migration;

import com.bookie.datalifecycle.portable.DatabaseVendorOperations;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.stream.Collectors;

class MigrationSnapshotReader {

  private static final Set<String> REFERENCE_COLUMNS =
      Set.of("SOURCE_ID", "RECEIPT_ONE_DRIVE_ID", "RECEIPT_FILE_NAME");

  List<TableDefinition> discoverTables(
      Connection connection, DatabaseVendorOperations vendor, boolean includeEngineTables)
      throws SQLException {
    Map<String, List<ColumnDefinition>> columnsByTable = new TreeMap<>();
    DatabaseMetaData metadata = connection.getMetaData();
    try (ResultSet tables =
        metadata.getTables(null, vendor.schema(), "%", new String[] {"BASE TABLE", "TABLE"})) {
      while (tables.next()) {
        String table = tables.getString("TABLE_NAME").toUpperCase(Locale.ROOT);
        if (DatabaseVendorOperations.isBookieTable(table)
            || (includeEngineTables
                && table.startsWith(DatabaseVendorOperations.JOBRUNR_TABLE_PREFIX))) {
          columnsByTable.put(table, new ArrayList<>());
        }
      }
    }
    for (Map.Entry<String, List<ColumnDefinition>> entry : columnsByTable.entrySet()) {
      try (ResultSet columns =
          metadata.getColumns(null, vendor.schema(), vendor.physicalName(entry.getKey()), "%")) {
        while (columns.next()) {
          entry
              .getValue()
              .add(
                  new ColumnDefinition(
                      columns.getString("COLUMN_NAME").toUpperCase(Locale.ROOT),
                      DatabaseVendorOperations.typeFamily(
                          columns.getInt("DATA_TYPE"), columns.getString("TYPE_NAME")),
                      columns.getInt("ORDINAL_POSITION")));
        }
      }
      entry.getValue().sort(Comparator.comparingInt(ColumnDefinition::ordinal));
    }
    List<TableDefinition> definitions = new ArrayList<>();
    for (Map.Entry<String, List<ColumnDefinition>> entry : columnsByTable.entrySet()) {
      List<IndexedColumn> primaryKey = new ArrayList<>();
      try (ResultSet keys =
          metadata.getPrimaryKeys(null, vendor.schema(), vendor.physicalName(entry.getKey()))) {
        while (keys.next()) {
          primaryKey.add(
              new IndexedColumn(
                  keys.getString("COLUMN_NAME").toUpperCase(Locale.ROOT),
                  keys.getShort("KEY_SEQ")));
        }
      }
      primaryKey.sort(Comparator.comparingInt(IndexedColumn::position));
      List<String> identityColumns =
          primaryKey.isEmpty()
              ? entry.getValue().stream().map(ColumnDefinition::name).toList()
              : primaryKey.stream().map(IndexedColumn::name).toList();
      definitions.add(
          new TableDefinition(
              entry.getKey(), List.copyOf(entry.getValue()), List.copyOf(identityColumns)));
    }
    return List.copyOf(definitions);
  }

  TableSnapshot hashRows(
      Connection connection, DatabaseVendorOperations vendor, TableDefinition table)
      throws SQLException {
    List<String> hashes = new ArrayList<>();
    SortedMap<String, SortedMap<String, String>> preservedColumnHashes = new TreeMap<>();
    Map<String, Integer> identityOccurrences = new HashMap<>();
    String selectedColumns =
        table.columns().stream()
            .map(ColumnDefinition::name)
            .map(vendor::quote)
            .collect(Collectors.joining(", "));
    String sql = "SELECT " + selectedColumns + " FROM " + vendor.qualified(table.name());
    try (var statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      while (rows.next()) {
        MessageDigest digest = MigrationIntegrityManifestCodec.sha256Digest();
        MessageDigest identityDigest = MigrationIntegrityManifestCodec.sha256Digest();
        SortedMap<String, String> columnHashes = new TreeMap<>();
        for (int index = 1; index <= table.columns().size(); index++) {
          ColumnDefinition definition = table.columns().get(index - 1);
          String column = definition.name();
          String type = definition.type();
          String value = canonicalValue(rows, index, type);
          appendDigest(digest, column);
          appendDigest(digest, type);
          appendDigest(digest, value);
          MessageDigest columnDigest = MigrationIntegrityManifestCodec.sha256Digest();
          appendDigest(columnDigest, type);
          appendDigest(columnDigest, value);
          columnHashes.put(column, HexFormat.of().formatHex(columnDigest.digest()));
          if (table.identityColumns().contains(column)) {
            appendDigest(identityDigest, column);
            appendDigest(identityDigest, type);
            appendDigest(identityDigest, value);
          }
        }
        hashes.add(HexFormat.of().formatHex(digest.digest()));
        String baseIdentity = HexFormat.of().formatHex(identityDigest.digest());
        int occurrence = identityOccurrences.merge(baseIdentity, 1, Integer::sum);
        preservedColumnHashes.put(baseIdentity + "#" + occurrence, columnHashes);
      }
    }
    hashes.sort(String::compareTo);
    return new TableSnapshot(List.copyOf(hashes), preservedColumnHashes);
  }

  SortedMap<String, Long> referenceCounts(
      Connection connection, DatabaseVendorOperations vendor, TableDefinition table)
      throws SQLException {
    SortedMap<String, Long> counts = new TreeMap<>();
    Set<String> columnNames =
        table.columns().stream().map(ColumnDefinition::name).collect(Collectors.toSet());
    for (String column : REFERENCE_COLUMNS) {
      if (columnNames.contains(column)) {
        String sql =
            "SELECT COUNT(*) FROM "
                + vendor.qualified(table.name())
                + " WHERE "
                + vendor.quote(column)
                + " IS NOT NULL";
        counts.put(table.name() + "." + column, MigrationDatabaseChecks.queryLong(connection, sql));
      }
    }
    if (table.name().contains("ATTACHMENT") || table.name().contains("IMPORT_REFERENCE")) {
      counts.put(
          table.name() + ".*",
          MigrationDatabaseChecks.queryLong(
              connection, "SELECT COUNT(*) FROM " + vendor.qualified(table.name())));
    }
    return counts;
  }

  String currentSchemaVersion(Connection connection) throws SQLException {
    DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
    if (!tableExists(connection, vendor, "FLYWAY_SCHEMA_HISTORY")) {
      return MigrationIntegrityVerifier.UNVERSIONED;
    }
    // Flyway creates its history table with lower-case quoted names on both vendors. Filtering in
    // Java avoids vendor-specific boolean literals and row limits.
    String sql =
        """
        SELECT "version", "success"
        FROM "flyway_schema_history"
        ORDER BY "installed_rank" DESC
        """;
    try (var statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      while (rows.next()) {
        String version = rows.getString(1);
        if (rows.getBoolean(2) && version != null) {
          return version;
        }
      }
      return MigrationIntegrityVerifier.UNVERSIONED;
    }
  }

  static String canonicalValue(ResultSet rows, int index, String family) throws SQLException {
    String value =
        switch (family) {
          case "INTEGER" -> wasNullOr(rows, Long.toString(rows.getLong(index)));
          case "DECIMAL" ->
              Optional.ofNullable(rows.getBigDecimal(index))
                  .map(BigDecimal::toPlainString)
                  .orElse(null);
          case "BOOLEAN" -> wasNullOr(rows, Boolean.toString(rows.getBoolean(index)));
          case "FLOAT" -> wasNullOr(rows, Double.toString(rows.getDouble(index)));
          case "UUID" ->
              Optional.ofNullable(rows.getString(index))
                  .map(text -> text.toLowerCase(Locale.ROOT))
                  .orElse(null);
          case "BINARY" ->
              Optional.ofNullable(rows.getBytes(index))
                  .map(Base64.getEncoder()::encodeToString)
                  .orElse(null);
          case "DATE" -> temporal(rows.getObject(index, LocalDate.class));
          case "TIME" -> temporal(rows.getObject(index, LocalTime.class));
          case "TIMESTAMP" -> temporal(rows.getObject(index, LocalDateTime.class));
          case "TIMESTAMP_TZ" -> temporal(rows.getObject(index, OffsetDateTime.class));
          default -> rows.getString(index);
        };
    return value == null ? "<NULL>" : value;
  }

  private static boolean tableExists(
      Connection connection, DatabaseVendorOperations vendor, String table) throws SQLException {
    try (ResultSet rows = connection.getMetaData().getTables(null, vendor.schema(), "%", null)) {
      while (rows.next()) {
        if (table.equalsIgnoreCase(rows.getString("TABLE_NAME"))) {
          return true;
        }
      }
      return false;
    }
  }

  private static String wasNullOr(ResultSet rows, String value) throws SQLException {
    return rows.wasNull() ? null : value;
  }

  private static String temporal(Object value) {
    return value == null ? null : value.toString();
  }

  private static void appendDigest(MessageDigest digest, String value) {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
    digest.update(bytes);
  }

  record ColumnDefinition(String name, String type, int ordinal) {}

  record TableDefinition(
      String name, List<ColumnDefinition> columns, List<String> identityColumns) {}

  record TableSnapshot(
      List<String> rowHashes, SortedMap<String, SortedMap<String, String>> preservedColumnHashes) {}

  record IndexedColumn(String name, int position) {}
}
