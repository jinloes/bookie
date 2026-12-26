package com.bookie.datalifecycle.migration;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.IndexedColumn;
import com.bookie.datalifecycle.migration.MigrationSnapshotReader.TableDefinition;
import com.bookie.datalifecycle.portable.SqlServerOperations;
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

  private static final String LEDGER_TABLE = "FINANCIAL_TRANSACTIONS";

  List<ConstraintCheck> uniquenessChecks(Connection connection, List<TableDefinition> tables)
      throws SQLException {
    // Keyed by the indexed columns, not the index name, which a migration may change.
    Map<String, ConstraintCheck> checks = new TreeMap<>();
    DatabaseMetaData metadata = connection.getMetaData();
    for (TableDefinition table : tables) {
      Map<String, List<IndexedColumn>> indexes = new TreeMap<>();
      try (ResultSet rows =
          metadata.getIndexInfo(
              null,
              SqlServerOperations.SCHEMA,
              SqlServerOperations.physicalName(table.name()),
              true,
              false)) {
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
        String selected =
            columns.stream().map(SqlServerOperations::quote).collect(Collectors.joining(", "));
        String nonNull =
            columns.stream()
                .map(column -> SqlServerOperations.quote(column) + " IS NOT NULL")
                .collect(Collectors.joining(" AND "));
        String sql =
            "SELECT COUNT(*) FROM (SELECT "
                + selected
                + " FROM "
                + SqlServerOperations.qualified(table.name())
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

  List<ConstraintCheck> orphanChecks(Connection connection, List<TableDefinition> tables)
      throws SQLException {
    Set<String> knownTables =
        tables.stream().map(TableDefinition::name).collect(Collectors.toSet());
    Map<String, ConstraintCheck> checks = new TreeMap<>();
    DatabaseMetaData metadata = connection.getMetaData();
    for (TableDefinition table : tables) {
      Map<String, ForeignKey> keys = new LinkedHashMap<>();
      try (ResultSet rows =
          metadata.getImportedKeys(
              null, SqlServerOperations.SCHEMA, SqlServerOperations.physicalName(table.name()))) {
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
        // Keyed by columns and parent, not the constraint name, which a migration may change.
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
                        + SqlServerOperations.quote(column.child())
                        + " = parent."
                        + SqlServerOperations.quote(column.parent()))
                .collect(Collectors.joining(" AND "));
        String childPresent =
            key.columns().stream()
                .map(
                    column -> "child." + SqlServerOperations.quote(column.child()) + " IS NOT NULL")
                .collect(Collectors.joining(" AND "));
        String parentMissing =
            "parent." + SqlServerOperations.quote(key.columns().getFirst().parent()) + " IS NULL";
        String sql =
            "SELECT COUNT(*) FROM "
                + SqlServerOperations.qualified(table.name())
                + " child LEFT JOIN "
                + SqlServerOperations.qualified(key.parentTable())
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

  /** Totals of undeleted transactions by direction, year, activity and category. */
  List<FinancialAggregate> financialAggregates(Connection connection, List<TableDefinition> tables)
      throws SQLException {
    List<FinancialAggregate> aggregates = new ArrayList<>();
    if (tables.stream().noneMatch(table -> table.name().equals(LEDGER_TABLE))) {
      return aggregates;
    }
    String groups =
        "%s, YEAR(%s), %s, %s"
            .formatted(
                SqlServerOperations.quote("DIRECTION"),
                SqlServerOperations.quote("TRANSACTION_DATE"),
                SqlServerOperations.quote("ACTIVITY_ID"),
                SqlServerOperations.quote("NEUTRAL_CATEGORY_ID"));
    String sql =
        "SELECT %s, COUNT(*), SUM(%s) FROM %s WHERE %s IS NULL GROUP BY %s"
            .formatted(
                groups,
                SqlServerOperations.quote("AMOUNT"),
                SqlServerOperations.qualified(LEDGER_TABLE),
                SqlServerOperations.quote("DELETED_AT"),
                groups);
    try (var statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      while (rows.next()) {
        aggregates.add(
            new FinancialAggregate(
                LEDGER_TABLE,
                rows.getString(1),
                rows.getInt(2),
                rows.getLong(3),
                rows.getLong(4),
                rows.getLong(5),
                rows.getBigDecimal(6)));
      }
    }
    return aggregates.stream()
        .sorted(
            Comparator.comparing(FinancialAggregate::direction)
                .thenComparingInt(FinancialAggregate::year)
                .thenComparing(FinancialAggregate::activityId)
                .thenComparing(FinancialAggregate::categoryId))
        .toList();
  }

  static long queryLong(Connection connection, String sql) throws SQLException {
    try (var statement = connection.createStatement();
        ResultSet rows = statement.executeQuery(sql)) {
      rows.next();
      return rows.getLong(1);
    }
  }

  private record ForeignKeyColumn(String child, String parent, int position) {}

  private record ForeignKey(String name, String parentTable, List<ForeignKeyColumn> columns) {
    private ForeignKey(String name, String parentTable) {
      this(name, parentTable, new ArrayList<>());
    }
  }
}
