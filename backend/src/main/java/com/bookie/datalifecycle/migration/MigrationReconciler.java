package com.bookie.datalifecycle.migration;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.flywaydb.core.api.MigrationVersion;

class MigrationReconciler {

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

  private final MigrationIntegrityManifestCodec codec;

  MigrationReconciler(MigrationIntegrityManifestCodec codec) {
    this.codec = codec;
  }

  void assertHealthy(MigrationIntegrityManifest manifest) {
    codec.verify(manifest);
    List<String> failures = new ArrayList<>();
    appendConstraintFailures("unique", manifest.uniquenessChecks(), failures);
    appendConstraintFailures("orphan", manifest.orphanChecks(), failures);
    if (!failures.isEmpty()) {
      throw new MigrationIntegrityException(
          "Migration integrity checks failed:\n" + String.join("\n", failures));
    }
  }

  void reconcile(MigrationIntegrityManifest before, MigrationIntegrityManifest after) {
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

  void assertFinancialParity(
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
    return MigrationIntegrityVerifier.UNVERSIONED.equals(schemaVersion)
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
