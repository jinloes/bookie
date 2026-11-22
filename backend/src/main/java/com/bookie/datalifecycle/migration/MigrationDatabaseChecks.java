package com.bookie.datalifecycle.migration;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.ColumnDefinition;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.IndexedColumn;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableDefinition;
import com.bookie.datalifecycle.portable.DatabaseVendorOperations;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;

class MigrationDatabaseChecks {

  private static final Set<String> LEGACY_MAPPED_TABLES = Set.of("INCOMES", "EXPENSES");

  List<ConstraintCheck> uniquenessChecks(
      Connection connection, DatabaseVendorOperations vendor, List<TableDefinition> tables)
      throws SQLException {
    // Keyed by the indexed columns, not the index name, so the same constraint matches across
    // vendors that name their indexes differently.
    Map<String, ConstraintCheck> checks = new TreeMap<>();
    DatabaseMetaData metadata = connection.getMetaData();
    for (TableDefinition table : tables) {
      Map<String, List<IndexedColumn>> indexes = new TreeMap<>();
      try (ResultSet rows =
          metadata.getIndexInfo(
              null, vendor.schema(), vendor.physicalName(table.name()), true, false)) {
        while (rows.next()) {
          String index = rows.getString("INDEX_NAME");
          String column = rows.getString("COLUMN_NAME");
          short position = rows.getShort("ORDINAL_POSITION");
          if (index != null && column != null) {
            indexes
                .computeIfAbsent(index, ignored -> new ArrayList<>())
                .add(new IndexedColumn(column.toUpperCase(Locale.ROOT), position));
          }
        }
      }
      for (List<IndexedColumn> index : indexes.values()) {
        index.sort(Comparator.comparingInt(IndexedColumn::position));
        List<String> columns = index.stream().map(IndexedColumn::name).toList();
        String name = table.name() + ".UNIQUE(" + String.join(",", columns) + ")";
        if (checks.containsKey(name)) {
          continue;
        }
        String selected = columns.stream().map(vendor::quote).collect(Collectors.joining(", "));
        String nonNull =
            columns.stream()
                .map(column -> vendor.quote(column) + " IS NOT NULL")
                .collect(Collectors.joining(" AND "));
        String sql =
            "SELECT COUNT(*) FROM (SELECT "
                + selected
                + " FROM "
                + vendor.qualified(table.name())
                + " WHERE "
                + nonNull
                + " GROUP BY "
                + selected
                + " HAVING COUNT(*) > 1) duplicate_keys";
        checks.put(name, new ConstraintCheck(name, queryLong(connection, sql)));
      }
    }
    return List.copyOf(checks.values());
  }

  List<ConstraintCheck> orphanChecks(
      Connection connection, DatabaseVendorOperations vendor, List<TableDefinition> tables)
      throws SQLException {
    Set<String> knownTables =
        tables.stream().map(TableDefinition::name).collect(Collectors.toSet());
    Map<String, ConstraintCheck> checks = new TreeMap<>();
    DatabaseMetaData metadata = connection.getMetaData();
    for (TableDefinition table : tables) {
      Map<String, ForeignKey> keys = new LinkedHashMap<>();
      try (ResultSet rows =
          metadata.getImportedKeys(null, vendor.schema(), vendor.physicalName(table.name()))) {
        while (rows.next()) {
          String parentTable = rows.getString("PKTABLE_NAME").toUpperCase(Locale.ROOT);
          if (!knownTables.contains(parentTable)) {
            continue;
          }
          String name = StringUtils.defaultIfBlank(rows.getString("FK_NAME"), "FK_" + table.name());
          ForeignKey key = keys.computeIfAbsent(name, ignored -> new ForeignKey(name, parentTable));
          key.columns()
              .add(
                  new ForeignKeyColumn(
                      rows.getString("FKCOLUMN_NAME").toUpperCase(Locale.ROOT),
                      rows.getString("PKCOLUMN_NAME").toUpperCase(Locale.ROOT),
                      rows.getShort("KEY_SEQ")));
        }
      }
      for (ForeignKey key : keys.values()) {
        key.columns().sort(Comparator.comparingInt(ForeignKeyColumn::position));
        // Keyed by columns and parent, not the constraint name, which differs across vendors.
        String name =
            table.name()
                + ".FK("
                + key.columns().stream()
                    .map(ForeignKeyColumn::child)
                    .collect(Collectors.joining(","))
                + ")->"
                + key.parentTable();
        if (checks.containsKey(name)) {
          continue;
        }
        String join =
            key.columns().stream()
                .map(column ->
                    "child."
                        + vendor.quote(column.child())
                        + " = parent."
                        + vendor.quote(column.parent()))
                .collect(Collectors.joining(" AND "));
        String childPresent =
            key.columns().stream()
                .map(column -> "child." + vendor.quote(column.child()) + " IS NOT NULL")
                .collect(Collectors.joining(" AND "));
        String parentMissing =
            "parent." + vendor.quote(key.columns().getFirst().parent()) + " IS NULL";
        String sql =
            "SELECT COUNT(*) FROM "
                + vendor.qualified(table.name())
                + " child LEFT JOIN "
                + vendor.qualified(key.parentTable())
                + " parent ON "
                + join
                + " WHERE "
                + childPresent
                + " AND "
                + parentMissing;
        checks.put(name, new ConstraintCheck(name, queryLong(connection, sql)));
      }
    }
    return List.copyOf(checks.values());
  }

  List<FinancialAggregate> financialAggregates(
      Connection connection, DatabaseVendorOperations vendor, List<TableDefinition> tables)
      throws SQLException {
    List<FinancialAggregate> aggregates = new ArrayList<>();
    boolean hasLegacyCategoryMap =
        tables.stream().anyMatch(table -> table.name().equals("LEGACY_CATEGORY_MAP"));
    for (TableDefinition table : tables) {
      Set<String> columns =
          table.columns().stream().map(ColumnDefinition::name).collect(Collectors.toSet());
      String dateColumn =
          columns.contains("TRANSACTION_DATE")
              ? "TRANSACTION_DATE"
              : columns.contains("DATE") ? "DATE" : null;
      if (!columns.contains("AMOUNT") || dateColumn == null) {
        continue;
      }
      String directionExpression;
      if (columns.contains("DIRECTION")) {
        directionExpression = "source_row." + vendor.quote("DIRECTION");
      } else if (table.name().contains("INCOME")) {
        directionExpression = "'INCOME'";
      } else if (table.name().contains("EXPENSE")) {
        directionExpression = "'EXPENSE'";
      } else {
        continue;
      }
      String activityExpression =
          columns.contains("ACTIVITY_ID")
              ? "source_row." + vendor.quote("ACTIVITY_ID")
              : "CAST(NULL AS BIGINT)";
      String categoryExpression = "CAST(NULL AS BIGINT)";
      String categoryJoin = "";
      if (columns.contains("NEUTRAL_CATEGORY_ID")) {
        categoryExpression = "source_row." + vendor.quote("NEUTRAL_CATEGORY_ID");
      } else if (columns.contains("CATEGORY_ID")) {
        if (hasLegacyCategoryMap && LEGACY_MAPPED_TABLES.contains(table.name())) {
          categoryExpression = "category_map." + vendor.quote("NEUTRAL_CATEGORY_ID");
          categoryJoin =
              " LEFT JOIN "
                  + vendor.qualified("LEGACY_CATEGORY_MAP")
                  + " category_map ON category_map."
                  + vendor.quote("LEGACY_CATEGORY_ID")
                  + " = source_row."
                  + vendor.quote("CATEGORY_ID");
        } else {
          categoryExpression = "source_row." + vendor.quote("CATEGORY_ID");
        }
      }
      String dateExpression = "source_row." + vendor.quote(dateColumn);
      String sql =
          "SELECT "
              + directionExpression
              + " AS direction, YEAR("
              + dateExpression
              + ") AS transaction_year, "
              + activityExpression
              + ", "
              + categoryExpression
              + ", COUNT(*), COALESCE(SUM("
              + "source_row."
              + vendor.quote("AMOUNT")
              + "), 0) FROM "
              + vendor.qualified(table.name())
              + " source_row"
              + categoryJoin
              + (columns.contains("DELETED_AT")
                  ? " WHERE source_row." + vendor.quote("DELETED_AT") + " IS NULL"
                  : "")
              + " GROUP BY "
              // SQL Server rejects a constant GROUP BY expression such as 'INCOME'.
              + (columns.contains("DIRECTION") ? directionExpression + ", " : "")
              + "YEAR("
              + dateExpression
              + ")"
              + (columns.contains("ACTIVITY_ID") ? ", " + activityExpression : "")
              + (!categoryExpression.equals("CAST(NULL AS BIGINT)")
                  ? ", " + categoryExpression
                  : "");
      try (var statement = connection.createStatement();
          ResultSet rows = statement.executeQuery(sql)) {
        while (rows.next()) {
          aggregates.add(
              new FinancialAggregate(
                  table.name(),
                  rows.getString(1),
                  rows.getInt(2),
                  nullableLong(rows, 3),
                  nullableLong(rows, 4),
                  rows.getLong(5),
                  rows.getBigDecimal(6)));
        }
      }
    }
    return aggregates.stream()
        .sorted(
            Comparator.comparing(FinancialAggregate::table)
                .thenComparing(FinancialAggregate::direction)
                .thenComparingInt(FinancialAggregate::year)
                .thenComparing(
                    FinancialAggregate::activityId, Comparator.nullsFirst(Long::compareTo))
                .thenComparing(
                    FinancialAggregate::categoryId, Comparator.nullsFirst(Long::compareTo)))
        .toList();
  }

  static long queryLong(Connection connection, String sql) throws SQLException {
    try (var statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      rows.next();
      return rows.getLong(1);
    }
  }

  private static Long nullableLong(ResultSet rows, int column) throws SQLException {
    long value = rows.getLong(column);
    return rows.wasNull() ? null : value;
  }

  private record ForeignKeyColumn(String child, String parent, int position) {}

  private record ForeignKey(String name, String parentTable, List<ForeignKeyColumn> columns) {
    private ForeignKey(String name, String parentTable) {
      this(name, parentTable, new ArrayList<>());
    }
  }
}
