package com.bookie.datalifecycle.migration;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.ConstraintCheck;
import com.bookie.datalifecycle.migration.MigrationIntegrityManifest.FinancialAggregate;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class MigrationReconcilerTest {

  private final MigrationIntegrityManifestCodec codec = new MigrationIntegrityManifestCodec();
  private final MigrationReconciler reconciler = new MigrationReconciler(codec);

  private MigrationIntegrityManifest sealedManifest(
      String schemaVersion,
      Map<String, Long> counts,
      Map<String, List<String>> columns,
      List<FinancialAggregate> aggregates,
      Map<String, Long> references,
      List<ConstraintCheck> uniqueChecks,
      List<ConstraintCheck> orphanChecks,
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> preservedRows) {
    MigrationIntegrityManifest unsealed =
        new MigrationIntegrityManifest(
            MigrationIntegrityManifest.CURRENT_VERSION,
            schemaVersion,
            "1.0",
            "db-hash",
            new TreeMap<>(counts),
            new TreeMap<>(columns),
            new TreeMap<>(),
            aggregates,
            new TreeMap<>(references),
            uniqueChecks,
            orphanChecks,
            new TreeMap<>(),
            preservedRows,
            "");
    return codec.seal(unsealed);
  }

  private static SortedMap<String, SortedMap<String, SortedMap<String, String>>> rowsMap(
      String table, String rowKey, Map<String, String> colValues) {
    SortedMap<String, SortedMap<String, String>> tableRows = new TreeMap<>();
    tableRows.put(rowKey, new TreeMap<>(colValues));
    SortedMap<String, SortedMap<String, SortedMap<String, String>>> all = new TreeMap<>();
    all.put(table, tableRows);
    return all;
  }

  @Nested
  class AssertHealthy {

    @Test
    void passesWhenZeroViolationsAndReportsUniqueAndOrphanViolations() {
      MigrationIntegrityManifest ok =
          sealedManifest(
              "26",
              Map.of(),
              Map.of(),
              List.of(),
              Map.of(),
              List.of(new ConstraintCheck("u1", 0)),
              List.of(new ConstraintCheck("o1", 0)),
              new TreeMap<>());
      assertThatCode(() -> reconciler.assertHealthy(ok)).doesNotThrowAnyException();

      MigrationIntegrityManifest bad =
          sealedManifest(
              "26",
              Map.of(),
              Map.of(),
              List.of(),
              Map.of(),
              List.of(new ConstraintCheck("u1", 2)),
              List.of(new ConstraintCheck("o1", 1)),
              new TreeMap<>());
      assertThatThrownBy(() -> reconciler.assertHealthy(bad))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("unique check u1 has 2 violations")
          .hasMessageContaining("orphan check o1 has 1 violations");
    }
  }

  @Nested
  class Reconcile {

    @Test
    void acceptsRetiredTablesSuccessorRenameRewrittenColumnsAndUnifiedLedgerTotals() {
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> beforeRows =
          rowsMap(
              "CATEGORY_REPORTING_MAPPINGS",
              "1",
              Map.of("ID", "h1", "LEGACY_CATEGORY_ID", "old", "REPORT_LINE", "oldLine"));
      beforeRows.put(
          "COUNTERPARTIES", new TreeMap<>(Map.of("1", new TreeMap<>(Map.of("ID", "1")))));

      SortedMap<String, SortedMap<String, SortedMap<String, String>>> afterRows =
          rowsMap("CATEGORY_REPORTING_MAPPINGS", "1", Map.of("ID", "h1", "REPORT_LINE", "newLine"));
      afterRows.put("COUNTERPARTIES", new TreeMap<>(Map.of("1", new TreeMap<>(Map.of("ID", "1")))));

      MigrationIntegrityManifest before =
          sealedManifest(
              MigrationIntegrityVerifier.UNVERSIONED,
              Map.of(
                  "EMPTY_TBL",
                  0L,
                  "PAYERS",
                  1L,
                  "COUNTERPARTIES",
                  1L,
                  "EXPENSES",
                  2L,
                  "CATEGORY_REPORTING_MAPPINGS",
                  1L),
              Map.of(
                  "EMPTY_TBL",
                  List.of("ID:BIGINT"),
                  "COUNTERPARTIES",
                  List.of("ID:BIGINT", "KIND:VARCHAR"),
                  "CATEGORY_REPORTING_MAPPINGS",
                  List.of("ID:BIGINT", "LEGACY_CATEGORY_ID:BIGINT", "REPORT_LINE:VARCHAR")),
              List.of(
                  new FinancialAggregate(
                      "EXPENSES", "EXPENSE", 2026, 1L, 10L, 1L, new BigDecimal("10.00")),
                  new FinancialAggregate(
                      "EXPENSES", "EXPENSE", 2026, 1L, 11L, 1L, new BigDecimal("5.50")),
                  new FinancialAggregate(
                      "EMPTY_TBL", "INCOME", 2025, null, null, 1L, BigDecimal.ONE)),
              Map.of("EXPENSES.CAT_ID", 2L, "EMPTY_TBL.REF", 0L),
              List.of(),
              List.of(),
              beforeRows);

      MigrationIntegrityManifest after =
          sealedManifest(
              "26",
              Map.of(
                  "EMPTY_TBL",
                  0L,
                  "COUNTERPARTIES",
                  1L,
                  "CATEGORY_REPORTING_MAPPINGS",
                  1L,
                  "FINANCIAL_TRANSACTIONS",
                  2L),
              Map.of(
                  "EMPTY_TBL",
                  List.of("ID:BIGINT"),
                  "COUNTERPARTIES",
                  List.of("ID:BIGINT", "KIND:ENUM"),
                  "CATEGORY_REPORTING_MAPPINGS",
                  List.of("ID:BIGINT", "REPORT_LINE:VARCHAR")),
              List.of(
                  new FinancialAggregate(
                      "FINANCIAL_TRANSACTIONS",
                      "EXPENSE",
                      2026,
                      1L,
                      10L,
                      2L,
                      new BigDecimal("15.5")),
                  new FinancialAggregate(
                      "EMPTY_TBL", "INCOME", 2025, null, null, 1L, BigDecimal.ONE)),
              Map.of("EMPTY_TBL.REF", 0L),
              List.of(),
              List.of(),
              afterRows);

      assertThatCode(() -> reconciler.reconcile(before, after)).doesNotThrowAnyException();
    }

    @Test
    void reportsDisappearedCountMismatchMissingHashesColumnDriftAndLedgerAggregateErrors() {
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> beforeRows =
          rowsMap("PAYER_ALIASES", "1", Map.of("ID", "a1"));
      beforeRows.put(
          "MISSING_HASH_TBL", new TreeMap<>(Map.of("1", new TreeMap<>(Map.of("ID", "1")))));

      SortedMap<String, SortedMap<String, SortedMap<String, String>>> afterRows =
          rowsMap("PAYER_ALIASES", "1", Map.of("ID", "changed"));

      MigrationIntegrityManifest before =
          sealedManifest(
              "26",
              Map.of(
                  "PAYERS",
                  3L,
                  "PAYER_ALIASES",
                  1L,
                  "MISSING_HASH_TBL",
                  1L,
                  "COUNT_DIFF_TBL",
                  2L,
                  "GONE_TBL",
                  1L,
                  "INCOMES",
                  1L),
              Map.of(
                  "PAYER_ALIASES",
                  List.of("ID:VARCHAR"),
                  "MISSING_HASH_TBL",
                  List.of("ID:BIGINT"),
                  "COUNT_DIFF_TBL",
                  List.of("ID:BIGINT")),
              List.of(
                  new FinancialAggregate(
                      "COUNT_DIFF_TBL", "EXPENSE", 2026, null, null, 1L, BigDecimal.TEN),
                  new FinancialAggregate(
                      "INCOMES", "INCOME", 2026, null, null, 1L, BigDecimal.TEN)),
              Map.of("COUNT_DIFF_TBL.REF", 2L),
              List.of(),
              List.of(),
              beforeRows);

      MigrationIntegrityManifest after =
          sealedManifest(
              "26",
              Map.of(
                  "COUNTERPARTIES",
                  1L,
                  "PAYER_ALIASES",
                  1L,
                  "MISSING_HASH_TBL",
                  1L,
                  "COUNT_DIFF_TBL",
                  5L,
                  "FINANCIAL_TRANSACTIONS",
                  1L),
              Map.of(
                  "PAYER_ALIASES",
                  List.of("ID:VARCHAR"),
                  "MISSING_HASH_TBL",
                  List.of("ID:BIGINT"),
                  "COUNT_DIFF_TBL",
                  List.of("ID:BIGINT")),
              List.of(
                  new FinancialAggregate(
                      "COUNT_DIFF_TBL", "EXPENSE", 2026, null, null, 1L, BigDecimal.ONE),
                  new FinancialAggregate(
                      "FINANCIAL_TRANSACTIONS", "INCOME", 2026, null, null, 1L, BigDecimal.ONE)),
              Map.of("COUNT_DIFF_TBL.REF", 0L),
              List.of(new ConstraintCheck("u_bad", 1)),
              List.of(),
              afterRows);

      assertThatThrownBy(() -> reconciler.reconcile(before, after))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("retired table PAYERS count 3 does not match successor")
          .hasMessageContaining("table GONE_TBL disappeared but is not retired")
          .hasMessageContaining("table COUNT_DIFF_TBL count changed from 2 to 5")
          .hasMessageContaining("table MISSING_HASH_TBL canonical row hashes are missing")
          .hasMessageContaining("table PAYER_ALIASES canonical row hashes changed")
          .hasMessageContaining("reference COUNT_DIFF_TBL.REF count changed")
          .hasMessageContaining("legacy financial aggregates changed")
          .hasMessageContaining("retired legacy ledger totals differ")
          .hasMessageContaining("unique check u_bad has 1 violations");
    }

    @Test
    void detectsMissingExpectedHashesAndEnforcesFutureVersionRewrittenColumns() {
      MigrationIntegrityManifest beforeMissing =
          sealedManifest(
              "27",
              Map.of("T", 1L),
              Map.of("T", List.of("ID:BIGINT")),
              List.of(),
              Map.of(),
              List.of(),
              List.of(),
              new TreeMap<>());
      MigrationIntegrityManifest afterMissing =
          sealedManifest(
              "26",
              Map.of("T", 1L),
              Map.of("T", List.of("ID:BIGINT")),
              List.of(),
              Map.of(),
              List.of(),
              List.of(),
              rowsMap("T", "1", Map.of("ID", "1")));

      assertThatThrownBy(() -> reconciler.reconcile(beforeMissing, afterMissing))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("table T canonical row hashes are missing");

      MigrationIntegrityManifest v22 =
          sealedManifest(
              "22",
              Map.of("CATEGORY_REPORTING_MAPPINGS", 1L),
              Map.of("CATEGORY_REPORTING_MAPPINGS", List.of("ID:BIGINT", "REPORT_LINE:VARCHAR")),
              List.of(),
              Map.of(),
              List.of(),
              List.of(),
              rowsMap("CATEGORY_REPORTING_MAPPINGS", "1", Map.of("ID", "1", "REPORT_LINE", "a")));
      MigrationIntegrityManifest v24 =
          sealedManifest(
              "24",
              Map.of("CATEGORY_REPORTING_MAPPINGS", 1L),
              Map.of("CATEGORY_REPORTING_MAPPINGS", List.of("ID:BIGINT", "REPORT_LINE:VARCHAR")),
              List.of(),
              Map.of(),
              List.of(),
              List.of(),
              rowsMap("CATEGORY_REPORTING_MAPPINGS", "1", Map.of("ID", "1", "REPORT_LINE", "b")));

      assertThatThrownBy(() -> reconciler.reconcile(v22, v24))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining(
              "table CATEGORY_REPORTING_MAPPINGS canonical row hashes changed for preserved columns");
    }
  }

  @Nested
  class AssertFinancialParity {

    @Test
    void verifiesMatchingCaseInsensitiveParityAndRejectsDivergence() {
      MigrationIntegrityManifest matching =
          sealedManifest(
              "26",
              Map.of(),
              Map.of(),
              List.of(
                  new FinancialAggregate(
                      "EXPENSES", "EXPENSE", 2026, null, null, 1L, BigDecimal.ONE),
                  new FinancialAggregate("EXPENSES", "EXPENSE", 2026, 1L, 2L, 1L, BigDecimal.TWO),
                  new FinancialAggregate("INCOMES", "EXPENSE", 2026, 1L, 2L, 1L, BigDecimal.ONE),
                  new FinancialAggregate(
                      "UNIFIED", "EXPENSE", 2026, null, null, 1L, BigDecimal.ONE),
                  new FinancialAggregate(
                      "UNIFIED", "EXPENSE", 2026, 1L, 2L, 2L, new BigDecimal("3"))),
              Map.of(),
              List.of(),
              List.of(),
              new TreeMap<>());

      assertThatCode(() ->
              reconciler.assertFinancialParity(
                  matching, List.of("expenses", "incomes"), List.of("unified")))
          .doesNotThrowAnyException();

      assertThatThrownBy(() ->
              reconciler.assertFinancialParity(matching, List.of("expenses"), List.of("unified")))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("Financial compatibility views diverged");
    }
  }
}
