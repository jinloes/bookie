package com.bookie.datalifecycle.migration;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import com.bookie.datalifecycle.portable.DatabaseVendorOperations;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.apache.commons.lang3.StringUtils;
import org.flywaydb.core.api.MigrationVersion;
import org.springframework.stereotype.Component;

@Component
public class MigrationIntegrityVerifier {

  public static final String UNVERSIONED = "unversioned";
  private static final Set<String> REFERENCE_COLUMNS =
      Set.of("SOURCE_ID", "RECEIPT_ONE_DRIVE_ID", "RECEIPT_FILE_NAME");

  /**
   * Tables V20 and V25 retire. A released backup may contain them; after migration they are either
   * gone or (the V20 counterparty mirror) replaced by the renamed payer tables.
   */
  static final Set<String> RETIRED_TABLES =
      Set.of(
          "PENDING_EXPENSE_IDENTITY_EVIDENCE",
          "PENDING_INCOME_IDENTITY_EVIDENCE",
          "PENDING_EXPENSE_ALIASES",
          "PENDING_EXPENSES",
          "PENDING_INCOMES",
          "LEGACY_INBOX_MAP",
          "LEGACY_TRANSACTION_MAP",
          "LEDGER_MIGRATION_QUARANTINE",
          "EXPENSES",
          "INCOMES",
          "LEGACY_PAYER_MAP",
          "COUNTERPARTY_ALIASES",
          "COUNTERPARTY_ACCOUNTS",
          "COUNTERPARTIES",
          "PAYERS",
          "PAYER_ALIASES",
          "PAYER_ACCOUNTS",
          "FINANCIAL_CATEGORIES",
          "LEGACY_CATEGORY_MAP",
          "PAYER_CATEGORY_HISTORY",
          "EMAIL_KEYWORD_CATEGORY_HISTORY",
          "JOBRUNR_JOBS",
          "JOBRUNR_RECURRING_JOBS",
          "JOBRUNR_BACKGROUNDJOBSERVERS",
          "JOBRUNR_METADATA",
          "JOBRUNR_MIGRATIONS");

  /** Retired tables whose rows live on, renamed, in a successor table. */
  private static final Map<String, String> RETIRED_SUCCESSORS =
      Map.of(
          "PAYERS", "COUNTERPARTIES",
          "PAYER_ALIASES", "COUNTERPARTY_ALIASES",
          "PAYER_ACCOUNTS", "COUNTERPARTY_ACCOUNTS");

  /**
   * Columns a migration deliberately rewrites, keyed by that migration's version. Reconciliation of
   * an upgrade crossing the version skips them; the migration's own postcheck guards the result.
   */
  private static final Map<MigrationVersion, Map<String, Set<String>>> REWRITTEN_COLUMNS =
      Map.of(
          // V23 extends each activity's earliest profile assignment back to 0001-01-01.
          MigrationVersion.fromVersion("23"),
          Map.of("ACTIVITY_REPORTING_PROFILE_ASSIGNMENTS", Set.of("EFFECTIVE_FROM")),
          // V25 replaces legacy_category_id/financial_category_id with neutral_category_id, drops
          // category_reporting_mappings.legacy_category_id, and removes JobRunr binding columns.
          MigrationVersion.fromVersion("25"),
          Map.of(
              "INBOX_ITEMS",
              Set.of("LEGACY_CATEGORY_ID"),
              "EMAIL_KEYWORD_CLASSIFICATION_HISTORY",
              Set.of("FINANCIAL_CATEGORY_ID"),
              "CATEGORY_REPORTING_MAPPINGS",
              Set.of("LEGACY_CATEGORY_ID"),
              "BACKGROUND_JOBS",
              Set.of(
                  "STATE",
                  "MAX_ATTEMPTS",
                  "LEASE_OWNER",
                  "LEASE_EXPIRES_AT",
                  "EXECUTION_ID",
                  "EXECUTION_ATTEMPT_BASE",
                  "EXECUTION_PREVIOUS_MAX_ATTEMPTS",
                  "EXECUTION_STARTED")),
          // V26 populates report_line labels on system Schedule C and W-2 category mappings.
          MigrationVersion.fromVersion("26"),
          Map.of("CATEGORY_REPORTING_MAPPINGS", Set.of("REPORT_LINE")));

  private static final Set<String> RETIRED_LEDGER_TABLES = Set.of("INCOMES", "EXPENSES");
  private static final String UNIFIED_LEDGER_TABLE = "FINANCIAL_TRANSACTIONS";

  private final MigrationIntegrityManifestCodec codec = new MigrationIntegrityManifestCodec();

  public MigrationIntegrityManifest capture(
      DataSource dataSource, String applicationVersion, String sourceDatabaseHash) {
    try (Connection connection = dataSource.getConnection()) {
      return capture(connection, applicationVersion, sourceDatabaseHash);
    } catch (SQLException e) {
      throw new MigrationIntegrityException("Could not capture migration integrity manifest", e);
    }
  }

  /**
   * Captures every Bookie table plus JobRunr's tables, as a restored H2 file must preserve both.
   */
  public MigrationIntegrityManifest capture(
      Connection connection, String applicationVersion, String sourceDatabaseHash) {
    return capture(connection, applicationVersion, sourceDatabaseHash, true);
  }

  /**
   * Captures only the Bookie tables, which is what a portable backup carries; JobRunr recreates its
   * own tables on each database vendor.
   */
  public MigrationIntegrityManifest captureBookieTables(
      Connection connection, String applicationVersion, String sourceDatabaseHash) {
    return capture(connection, applicationVersion, sourceDatabaseHash, false);
  }

  private MigrationIntegrityManifest capture(
      Connection connection,
      String applicationVersion,
      String sourceDatabaseHash,
      boolean includeEngineTables) {
    try {
      // A caller-owned transaction (a snapshot export or an import's post-check) must not be
      // switched to read-only mid-flight.
      if (connection.getAutoCommit()) {
        connection.setReadOnly(true);
      }
      DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
      List<TableDefinition> tables = discoverTables(connection, vendor, includeEngineTables);
      SortedMap<String, List<String>> rowHashes = new TreeMap<>();
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> preservedColumnHashes =
          new TreeMap<>();
      SortedMap<String, Long> tableCounts = new TreeMap<>();
      SortedMap<String, List<String>> tableColumns = new TreeMap<>();
      SortedMap<String, List<String>> tableIdentityColumns = new TreeMap<>();
      SortedMap<String, Long> referenceCounts = new TreeMap<>();
      for (TableDefinition table : tables) {
        TableSnapshot snapshot = hashRows(connection, vendor, table);
        rowHashes.put(table.name(), snapshot.rowHashes());
        preservedColumnHashes.put(table.name(), snapshot.preservedColumnHashes());
        tableCounts.put(table.name(), (long) snapshot.rowHashes().size());
        tableColumns.put(
            table.name(),
            table.columns().stream().map(column -> column.name() + ":" + column.type()).toList());
        tableIdentityColumns.put(table.name(), table.identityColumns());
        referenceCounts.putAll(referenceCounts(connection, vendor, table));
      }
      List<ConstraintCheck> uniquenessChecks = uniquenessChecks(connection, vendor, tables);
      List<ConstraintCheck> orphanChecks = orphanChecks(connection, vendor, tables);
      List<FinancialAggregate> financialAggregates =
          financialAggregates(connection, vendor, tables);
      String canonicalDatabaseHash =
          MigrationIntegrityManifestCodec.sha256(
              rowHashes.entrySet().stream()
                  .map(entry -> entry.getKey() + ":" + String.join(",", entry.getValue()))
                  .collect(Collectors.joining("\n")));
      MigrationIntegrityManifest manifest =
          new MigrationIntegrityManifest(
              MigrationIntegrityManifest.CURRENT_VERSION,
              currentSchemaVersion(connection),
              StringUtils.defaultIfBlank(applicationVersion, "unknown"),
              StringUtils.defaultIfBlank(sourceDatabaseHash, canonicalDatabaseHash),
              tableCounts,
              tableColumns,
              tableIdentityColumns,
              financialAggregates,
              referenceCounts,
              uniquenessChecks,
              orphanChecks,
              rowHashes,
              preservedColumnHashes,
              "");
      return codec.seal(manifest);
    } catch (SQLException e) {
      throw new MigrationIntegrityException("Could not capture migration integrity manifest", e);
    }
  }

  public void assertHealthy(MigrationIntegrityManifest manifest) {
    codec.verify(manifest);
    List<String> failures = new ArrayList<>();
    appendConstraintFailures("unique", manifest.uniquenessChecks(), failures);
    appendConstraintFailures("orphan", manifest.orphanChecks(), failures);
    if (!failures.isEmpty()) {
      throw new MigrationIntegrityException(
          "Migration integrity checks failed:\n" + String.join("\n", failures));
    }
  }

  public void reconcile(MigrationIntegrityManifest before, MigrationIntegrityManifest after) {
    codec.verify(before);
    codec.verify(after);
    List<String> failures = new ArrayList<>();
    Set<String> retiredAndGone =
        before.tableCounts().keySet().stream()
            .filter(RETIRED_TABLES::contains)
            .filter(table -> !after.tableCounts().containsKey(table))
            .collect(Collectors.toCollection(TreeSet::new));
    for (Map.Entry<String, Long> expected : before.tableCounts().entrySet()) {
      String table = expected.getKey();
      Long observed = after.tableCounts().get(table);
      if (retiredAndGone.contains(table)) {
        reconcileSuccessor(table, expected.getValue(), after, failures);
        continue;
      }
      if (observed == null) {
        failures.add("table " + table + " disappeared but is not retired");
        continue;
      }
      if (!Objects.equals(expected.getValue(), observed)) {
        failures.add(
            "table " + table + " count changed from " + expected.getValue() + " to " + observed);
      }
      if (RETIRED_TABLES.contains(table)
          && !Objects.equals(before.tableColumns().get(table), after.tableColumns().get(table))) {
        // A retired table replaced by a renamed successor with a different column shape (the
        // counterparty mirror's VARCHAR type versus the payer table's ENUM) keeps only the count
        // rule; V20 proved the values equal before dropping the mirror.
        continue;
      }
      reconcilePreservedColumns(before, after, table, failures);
    }
    for (Map.Entry<String, Long> expected : before.referenceCounts().entrySet()) {
      String table = expected.getKey().substring(0, expected.getKey().indexOf('.'));
      if (retiredAndGone.contains(table)) {
        continue;
      }
      Long observed = after.referenceCounts().get(expected.getKey());
      if (!Objects.equals(expected.getValue(), observed)) {
        failures.add(
            "reference "
                + expected.getKey()
                + " count changed from "
                + expected.getValue()
                + " to "
                + observed);
      }
    }
    Set<String> summarizedTables = new LinkedHashSet<>(before.tableCounts().keySet());
    summarizedTables.removeAll(retiredAndGone);
    Map<AggregateKey, AggregateValue> expectedAggregates =
        aggregateSummaryValues(before.financialAggregates(), summarizedTables);
    Map<AggregateKey, AggregateValue> observedAggregates =
        aggregateSummaryValues(after.financialAggregates(), summarizedTables);
    if (!expectedAggregates.equals(observedAggregates)) {
      failures.add("legacy financial aggregates changed");
    }
    if (retiredAndGone.stream().anyMatch(RETIRED_LEDGER_TABLES::contains)
        && !directionYearTotals(before.financialAggregates(), RETIRED_LEDGER_TABLES)
            .equals(
                directionYearTotals(after.financialAggregates(), Set.of(UNIFIED_LEDGER_TABLE)))) {
      failures.add("retired legacy ledger totals differ from active unified transactions");
    }
    appendConstraintFailures("unique", after.uniquenessChecks(), failures);
    appendConstraintFailures("orphan", after.orphanChecks(), failures);
    if (!failures.isEmpty()) {
      throw new MigrationIntegrityException(
          "Migration reconciliation failed:\n" + String.join("\n", failures));
    }
  }

  private static void reconcileSuccessor(
      String table, Long expected, MigrationIntegrityManifest after, List<String> failures) {
    String successor = RETIRED_SUCCESSORS.get(table);
    if (successor == null) {
      return;
    }
    Long observed = after.tableCounts().get(successor);
    if (!Objects.equals(expected, observed)) {
      failures.add(
          "retired table "
              + table
              + " count "
              + expected
              + " does not match successor "
              + successor
              + " count "
              + observed);
    }
  }

  private static Map<AggregateKey, AggregateValue> directionYearTotals(
      List<FinancialAggregate> aggregates, Set<String> tables) {
    Map<AggregateKey, AggregateValue> totals = new TreeMap<>();
    aggregates.stream()
        .filter(aggregate -> tables.contains(aggregate.table()))
        .forEach(aggregate ->
            totals.merge(
                new AggregateKey("", aggregate.direction(), aggregate.year(), null, null),
                new AggregateValue(aggregate.rowCount(), aggregate.amountTotal()),
                AggregateValue::add));
    // Legacy and unified amount columns may differ in scale; compare totals by value.
    totals.replaceAll((key, value) ->
        new AggregateValue(value.rowCount(), value.amountTotal().stripTrailingZeros()));
    return totals;
  }

  public void assertFinancialParity(
      MigrationIntegrityManifest manifest,
      Collection<String> sourceTables,
      Collection<String> targetTables) {
    codec.verify(manifest);
    Map<ParityKey, AggregateValue> source =
        parityValues(manifest.financialAggregates(), upperCase(sourceTables));
    Map<ParityKey, AggregateValue> target =
        parityValues(manifest.financialAggregates(), upperCase(targetTables));
    if (!source.equals(target)) {
      throw new MigrationIntegrityException(
          "Financial compatibility views diverged: source=" + source + ", target=" + target);
    }
  }

  private List<TableDefinition> discoverTables(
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

  private TableSnapshot hashRows(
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
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        var identityDigest = java.security.MessageDigest.getInstance("SHA-256");
        SortedMap<String, String> columnHashes = new TreeMap<>();
        for (int index = 1; index <= table.columns().size(); index++) {
          ColumnDefinition definition = table.columns().get(index - 1);
          String column = definition.name();
          String type = definition.type();
          String value = canonicalValue(rows, index, type);
          appendDigest(digest, column);
          appendDigest(digest, type);
          appendDigest(digest, value);
          var columnDigest = java.security.MessageDigest.getInstance("SHA-256");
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
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is unavailable", e);
    }
    hashes.sort(String::compareTo);
    return new TableSnapshot(List.copyOf(hashes), preservedColumnHashes);
  }

  private SortedMap<String, Long> referenceCounts(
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
        counts.put(table.name() + "." + column, queryLong(connection, sql));
      }
    }
    if (table.name().contains("ATTACHMENT") || table.name().contains("IMPORT_REFERENCE")) {
      counts.put(
          table.name() + ".*",
          queryLong(connection, "SELECT COUNT(*) FROM " + vendor.qualified(table.name())));
    }
    return counts;
  }

  private List<ConstraintCheck> uniquenessChecks(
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

  private List<ConstraintCheck> orphanChecks(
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
        String parentMissing = "parent." + vendor.quote(key.columns().get(0).parent()) + " IS NULL";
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

  private List<FinancialAggregate> financialAggregates(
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
        if (hasLegacyCategoryMap && Set.of("INCOMES", "EXPENSES").contains(table.name())) {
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

  /** The latest successfully applied Flyway version, or {@value #UNVERSIONED}. */
  public String currentSchemaVersion(Connection connection) throws SQLException {
    DatabaseVendorOperations vendor = DatabaseVendorOperations.of(connection);
    if (!tableExists(connection, vendor, "FLYWAY_SCHEMA_HISTORY")) {
      return UNVERSIONED;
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
      return UNVERSIONED;
    }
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

  private static void appendConstraintFailures(
      String kind, List<ConstraintCheck> checks, List<String> failures) {
    checks.stream()
        .filter(check -> check.violationCount() != 0)
        .forEach(check ->
            failures.add(
                kind
                    + " check "
                    + check.name()
                    + " has "
                    + check.violationCount()
                    + " violations"));
  }

  private static void reconcilePreservedColumns(
      MigrationIntegrityManifest before,
      MigrationIntegrityManifest after,
      String table,
      List<String> failures) {
    if (Objects.equals(before.tableCounts().get(table), 0L)) {
      return;
    }
    SortedMap<String, SortedMap<String, String>> expectedRows =
        before.preservedColumnHashes().get(table);
    SortedMap<String, SortedMap<String, String>> observedRows =
        after.preservedColumnHashes().get(table);
    if (expectedRows == null || observedRows == null) {
      failures.add("table " + table + " canonical row hashes are missing");
      return;
    }
    Set<String> rewrittenColumns = rewrittenColumns(before, after, table);
    List<String> preservedColumns =
        before.tableColumns().get(table).stream()
            .map(column -> column.substring(0, column.indexOf(':')))
            .filter(column -> !rewrittenColumns.contains(column))
            .toList();
    if (!preservedRowSignatures(expectedRows, preservedColumns)
        .equals(preservedRowSignatures(observedRows, preservedColumns))) {
      failures.add("table " + table + " canonical row hashes changed for preserved columns");
    }
  }

  private static Set<String> rewrittenColumns(
      MigrationIntegrityManifest before, MigrationIntegrityManifest after, String table) {
    MigrationVersion from = comparableVersion(before.schemaVersion());
    MigrationVersion to = comparableVersion(after.schemaVersion());
    return REWRITTEN_COLUMNS.entrySet().stream()
        .filter(entry -> from.compareTo(entry.getKey()) < 0 && entry.getKey().compareTo(to) <= 0)
        .flatMap(entry -> entry.getValue().getOrDefault(table, Set.of()).stream())
        .collect(Collectors.toSet());
  }

  private static MigrationVersion comparableVersion(String schemaVersion) {
    return UNVERSIONED.equals(schemaVersion)
        ? MigrationVersion.EMPTY
        : MigrationVersion.fromVersion(schemaVersion);
  }

  private static List<String> preservedRowSignatures(
      SortedMap<String, SortedMap<String, String>> rows, List<String> columns) {
    return rows.values().stream()
        .map(row ->
            MigrationIntegrityManifestCodec.sha256(
                columns.stream()
                    .map(column -> column + ":" + row.getOrDefault(column, "<MISSING>"))
                    .collect(Collectors.joining("\n"))))
        .sorted()
        .toList();
  }

  private static Map<AggregateKey, AggregateValue> aggregateSummaryValues(
      List<FinancialAggregate> aggregates, Set<String> includedTables) {
    Map<AggregateKey, AggregateValue> values = new TreeMap<>();
    aggregates.stream()
        .filter(aggregate -> includedTables.contains(aggregate.table()))
        .forEach(aggregate -> {
          AggregateKey key =
              new AggregateKey(
                  aggregate.table(), aggregate.direction(), aggregate.year(), null, null);
          values.merge(
              key,
              new AggregateValue(aggregate.rowCount(), aggregate.amountTotal()),
              AggregateValue::add);
        });
    return values;
  }

  private static Map<ParityKey, AggregateValue> parityValues(
      List<FinancialAggregate> aggregates, Set<String> includedTables) {
    Map<ParityKey, AggregateValue> values = new TreeMap<>();
    aggregates.stream()
        .filter(aggregate -> includedTables.contains(aggregate.table()))
        .forEach(aggregate -> {
          ParityKey key =
              new ParityKey(
                  aggregate.direction(),
                  aggregate.year(),
                  aggregate.activityId(),
                  aggregate.categoryId());
          values.merge(
              key,
              new AggregateValue(aggregate.rowCount(), aggregate.amountTotal()),
              AggregateValue::add);
        });
    return values;
  }

  private static Set<String> upperCase(Collection<String> values) {
    return values.stream()
        .map(String::toUpperCase)
        .collect(Collectors.toCollection(LinkedHashSet::new));
  }

  private static long queryLong(Connection connection, String sql) throws SQLException {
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

  /**
   * The vendor-neutral text of one column value, read through the getter for its type family so H2
   * and SQL Server rows with equal values hash identically.
   */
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

  private static String wasNullOr(ResultSet rows, String value) throws SQLException {
    return rows.wasNull() ? null : value;
  }

  private static String temporal(Object value) {
    return value == null ? null : value.toString();
  }

  private static void appendDigest(java.security.MessageDigest digest, String value) {
    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
    digest.update(java.nio.ByteBuffer.allocate(Integer.BYTES).putInt(bytes.length).array());
    digest.update(bytes);
  }

  private record ColumnDefinition(String name, String type, int ordinal) {}

  private record TableDefinition(
      String name, List<ColumnDefinition> columns, List<String> identityColumns) {}

  private record TableSnapshot(
      List<String> rowHashes, SortedMap<String, SortedMap<String, String>> preservedColumnHashes) {}

  private record IndexedColumn(String name, int position) {}

  private record ForeignKeyColumn(String child, String parent, int position) {}

  private record ForeignKey(String name, String parentTable, List<ForeignKeyColumn> columns) {
    private ForeignKey(String name, String parentTable) {
      this(name, parentTable, new ArrayList<>());
    }
  }

  private record AggregateKey(
      String table, String direction, int year, Long activityId, Long categoryId)
      implements Comparable<AggregateKey> {
    @Override
    public int compareTo(AggregateKey other) {
      return Comparator.comparing(AggregateKey::table)
          .thenComparing(AggregateKey::direction)
          .thenComparingInt(AggregateKey::year)
          .thenComparing(AggregateKey::activityId, Comparator.nullsFirst(Long::compareTo))
          .thenComparing(AggregateKey::categoryId, Comparator.nullsFirst(Long::compareTo))
          .compare(this, other);
    }
  }

  private record ParityKey(String direction, int year, Long activityId, Long categoryId)
      implements Comparable<ParityKey> {
    @Override
    public int compareTo(ParityKey other) {
      return Comparator.comparing(ParityKey::direction)
          .thenComparingInt(ParityKey::year)
          .thenComparing(ParityKey::activityId, Comparator.nullsFirst(Long::compareTo))
          .thenComparing(ParityKey::categoryId, Comparator.nullsFirst(Long::compareTo))
          .compare(this, other);
    }
  }

  private record AggregateValue(long rowCount, BigDecimal amountTotal) {
    private AggregateValue add(AggregateValue other) {
      return new AggregateValue(rowCount + other.rowCount, amountTotal.add(other.amountTotal));
    }
  }
}
