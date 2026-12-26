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

  private static final String LEDGER = "FINANCIAL_TRANSACTIONS";
  private static final String MAPPINGS = "CATEGORY_REPORTING_MAPPINGS";

  private final MigrationIntegrityManifestCodec codec = new MigrationIntegrityManifestCodec();
  private final MigrationReconciler reconciler = new MigrationReconciler(codec);

  private MigrationIntegrityManifest sealed(
      String schemaVersion,
      Map<String, Long> counts,
      Map<String, List<String>> columns,
      List<FinancialAggregate> aggregates,
      Map<String, Long> references,
      List<ConstraintCheck> uniqueChecks,
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> rows) {
    return codec.seal(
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
            List.of(new ConstraintCheck("o1", 0)),
            new TreeMap<>(),
            rows,
            ""));
  }

  private static SortedMap<String, SortedMap<String, SortedMap<String, String>>> row(
      String table, Map<String, String> columns) {
    SortedMap<String, SortedMap<String, String>> rows = new TreeMap<>();
    rows.put("1", new TreeMap<>(columns));
    return new TreeMap<>(Map.of(table, rows));
  }

  private static FinancialAggregate total(String table, long category, long rows, String amount) {
    return new FinancialAggregate(
        table, "EXPENSE", 2026, 1L, category, rows, new BigDecimal(amount));
  }

  /** One mapping row, which V25 strips of its legacy category and V26 gives a report line. */
  private MigrationIntegrityManifest mapping(String version, Map<String, String> columns) {
    return sealed(
        version,
        Map.of(MAPPINGS, 1L),
        Map.of(MAPPINGS, columns.keySet().stream().map(column -> column + ":STRING").toList()),
        List.of(),
        Map.of(),
        List.of(),
        row(MAPPINGS, columns));
  }

  @Nested
  class Reconcile {

    @Test
    void acceptsRetiredTablesAndColumnsRewrittenByTheMigrationsInBetween() {
      MigrationIntegrityManifest before =
          sealed(
              "24",
              Map.of("FINANCIAL_CATEGORIES", 3L, "EMPTY", 0L, MAPPINGS, 1L),
              Map.of(
                  MAPPINGS,
                  List.of("ID:INTEGER", "LEGACY_CATEGORY_ID:INTEGER", "REPORT_LINE:STRING")),
              List.of(total("FINANCIAL_CATEGORIES", 1, 1, "1")),
              Map.of("FINANCIAL_CATEGORIES.SOURCE_ID", 2L, "EMPTY.SOURCE_ID", 0L),
              List.of(),
              row(MAPPINGS, Map.of("ID", "1", "LEGACY_CATEGORY_ID", "9", "REPORT_LINE", "old")));
      MigrationIntegrityManifest after =
          sealed(
              "26",
              Map.of("EMPTY", 0L, MAPPINGS, 1L),
              Map.of(MAPPINGS, List.of("ID:INTEGER", "REPORT_LINE:STRING")),
              List.of(),
              Map.of("EMPTY.SOURCE_ID", 0L),
              List.of(new ConstraintCheck("u1", 0)),
              row(MAPPINGS, Map.of("ID", "1", "REPORT_LINE", "new")));

      assertThatCode(() -> reconciler.reconcile(before, after)).doesNotThrowAnyException();
    }

    @Test
    void acceptsWhatV27Drops() {
      MigrationIntegrityManifest before =
          sealed(
              "26",
              Map.of(
                  "INBOX_ITEMS",
                  1L,
                  "ACTIVITY_REPORTING_PROFILE_ASSIGNMENTS",
                  1L,
                  "EMAIL_KEYWORD_PROPERTY_HISTORY",
                  1L),
              Map.of("INBOX_ITEMS", List.of("ID:INTEGER", "LEGACY_SOURCE_TYPE:STRING")),
              List.of(),
              Map.of(),
              List.of(),
              row("INBOX_ITEMS", Map.of("ID", "1", "LEGACY_SOURCE_TYPE", "BANK")));
      MigrationIntegrityManifest after =
          sealed(
              "27",
              Map.of("INBOX_ITEMS", 1L),
              Map.of("INBOX_ITEMS", List.of("ID:INTEGER")),
              List.of(),
              Map.of(),
              List.of(),
              row("INBOX_ITEMS", Map.of("ID", "1")));

      assertThatCode(() -> reconciler.reconcile(before, after)).doesNotThrowAnyException();
    }

    @Test
    void comparesTotalsByDirectionAndYearSoAMigrationMayMoveCategories() {
      MigrationIntegrityManifest before =
          sealed(
              "25",
              Map.of(LEDGER, 0L),
              Map.of(),
              List.of(total(LEDGER, 10, 1, "10.00"), total(LEDGER, 11, 1, "5.50")),
              Map.of(),
              List.of(),
              new TreeMap<>());
      MigrationIntegrityManifest after =
          sealed(
              "26",
              Map.of(LEDGER, 0L),
              Map.of(),
              List.of(total(LEDGER, 12, 2, "15.50")),
              Map.of(),
              List.of(),
              new TreeMap<>());

      assertThatCode(() -> reconciler.reconcile(before, after)).doesNotThrowAnyException();
    }

    @Test
    void rejectsARewrittenColumnOutsideTheVersionsThatRewriteIt() {
      MigrationIntegrityManifest v25 = mapping("25", Map.of("ID", "1", "LEGACY_CATEGORY_ID", "8"));
      MigrationIntegrityManifest v26 = mapping("26", Map.of("ID", "1", "LEGACY_CATEGORY_ID", "9"));
      assertThatThrownBy(() -> reconciler.reconcile(v25, v26))
          .hasMessageContaining("canonical row hashes changed for preserved columns");

      MigrationIntegrityManifest unversioned =
          mapping(MigrationIntegrityVerifier.UNVERSIONED, Map.of("ID", "1", "REPORT_LINE", "a"));
      MigrationIntegrityManifest v24 = mapping("24", Map.of("ID", "1", "REPORT_LINE", "b"));
      assertThatThrownBy(() -> reconciler.reconcile(unversioned, v24))
          .hasMessageContaining("canonical row hashes changed for preserved columns");
    }

    @Test
    void reportsEveryDifference() {
      Map<String, List<String>> columns =
          Map.of("CHANGED", List.of("ID:STRING"), "NO_HASHES", List.of("ID:INTEGER"));
      MigrationIntegrityManifest before =
          sealed(
              "26",
              Map.of("CHANGED", 1L, "NO_HASHES", 1L, "RESIZED", 2L, "GONE", 1L),
              columns,
              List.of(total("CHANGED", 1, 1, "10")),
              Map.of("RESIZED.SOURCE_ID", 2L),
              List.of(),
              row("CHANGED", Map.of("ID", "a")));
      SortedMap<String, SortedMap<String, SortedMap<String, String>>> afterRows =
          row("CHANGED", Map.of("ID", "b"));
      afterRows.putAll(row("NO_HASHES", Map.of("ID", "1")));
      afterRows.putAll(row("RESIZED", Map.of("ID", "1")));
      MigrationIntegrityManifest after =
          sealed(
              "26",
              Map.of("CHANGED", 1L, "NO_HASHES", 1L, "RESIZED", 5L),
              columns,
              List.of(total("CHANGED", 1, 1, "11")),
              Map.of("RESIZED.SOURCE_ID", 0L),
              List.of(new ConstraintCheck("u_bad", 1)),
              afterRows);

      assertThatThrownBy(() -> reconciler.reconcile(before, after))
          .isInstanceOf(MigrationIntegrityException.class)
          .hasMessageContaining("table GONE disappeared but is not retired")
          .hasMessageContaining("table RESIZED count changed from 2 to 5")
          .hasMessageContaining("table NO_HASHES canonical row hashes are missing")
          .hasMessageContaining("table CHANGED canonical row hashes changed")
          .hasMessageContaining("reference RESIZED.SOURCE_ID count changed from 2 to 0")
          .hasMessageContaining("financial aggregates changed")
          .hasMessageContaining("unique check u_bad has 1 violations");
    }

    @Test
    void reportsHashesMissingAfterwards() {
      MigrationIntegrityManifest before = mapping("26", Map.of("ID", "1"));
      MigrationIntegrityManifest after =
          sealed(
              "26",
              Map.of(MAPPINGS, 1L),
              Map.of(MAPPINGS, List.of("ID:STRING")),
              List.of(),
              Map.of(),
              List.of(),
              new TreeMap<>());

      assertThatThrownBy(() -> reconciler.reconcile(before, after))
          .hasMessageContaining("canonical row hashes are missing");
    }
  }
}
