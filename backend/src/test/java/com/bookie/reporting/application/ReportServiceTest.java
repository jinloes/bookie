package com.bookie.reporting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.when;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.ActivityType;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.household.domain.HouseholdMember;
import com.bookie.catalog.reportpolicy.application.ReportPolicy;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import com.bookie.ledger.application.LedgerReportData;
import com.bookie.ledger.application.LedgerReportQuery;
import com.bookie.reporting.domain.ReportResults;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ReportServiceTest {

  private static final LocalDate FROM = LocalDate.of(2026, 1, 1);
  private static final LocalDate TO = LocalDate.of(2026, 12, 31);

  @Mock private LedgerReportQuery ledgerReportQuery;
  @Mock private ActivityCatalog activityCatalog;
  @Mock private CategoryCatalog categoryCatalog;
  @Mock private ReportPolicyResolver reportPolicyResolver;

  private ReportService reportService;
  private HouseholdMember owner;
  private FinancialActivity teaching;
  private FinancialActivity tutoring;
  private FinancialActivity rental;

  @BeforeEach
  void setUp() {
    reportService =
        new ReportService(
            ledgerReportQuery, activityCatalog, categoryCatalog, reportPolicyResolver);
    owner = HouseholdMember.builder().id(1L).name("Alex").active(true).build();
    teaching = activity(10L, "Teaching", ActivityType.EMPLOYMENT, TaxTreatment.W2, owner);
    tutoring =
        activity(11L, "Tutoring", ActivityType.SELF_EMPLOYMENT, TaxTreatment.SCHEDULE_C, owner);
    rental = activity(12L, "Oak Street", ActivityType.RENTAL, TaxTreatment.SCHEDULE_E, owner);
  }

  @Nested
  class Cashflow {

    @Test
    void combinesAndSortsTotalsWithoutClampingNegativeNet() {
      when(ledgerReportQuery.cashflow(FROM, TO))
          .thenReturn(
              new LedgerReportData.CashflowTotals(
                  List.of(activityTotal(10L, "2400.00"), activityTotal(11L, "600.00")),
                  List.of(activityTotal(10L, "2600.00"), activityTotal(11L, "100.00"))));
      when(activityCatalog.findAll()).thenReturn(List.of(tutoring, teaching));

      ReportResults.Cashflow report = reportService.cashflow(FROM, TO);

      assertThat(report.totalIncome()).isEqualByComparingTo("3000.00");
      assertThat(report.totalExpenses()).isEqualByComparingTo("2700.00");
      assertThat(report.netCashflow()).isEqualByComparingTo("300.00");
      assertThat(report.activities())
          .extracting(row -> row.activity().getName())
          .containsExactly("Teaching", "Tutoring");
      assertThat(report.activities().getFirst().netCashflow()).isEqualByComparingTo("-200.00");
    }

    @Test
    void filtersByOwnerAndActivityAndHandlesEmptyData() {
      HouseholdMember otherOwner =
          HouseholdMember.builder().id(2L).name("Jordan").active(true).build();
      tutoring.setOwner(otherOwner);
      when(ledgerReportQuery.cashflow(FROM, TO))
          .thenReturn(
              new LedgerReportData.CashflowTotals(
                  List.of(activityTotal(10L, "20.00"), activityTotal(11L, "5.00")),
                  List.of(activityTotal(10L, "2.00"))));
      when(activityCatalog.findAll()).thenReturn(List.of(teaching, tutoring));

      ReportResults.Cashflow report =
          reportService.cashflow(FROM, TO, owner.getId(), teaching.getId());

      assertThat(report.totalIncome()).isEqualByComparingTo("20.00");
      assertThat(report.activities())
          .singleElement()
          .satisfies(row -> assertThat(row.activity()).isSameAs(teaching));
    }

    @Test
    void rejectsInvalidPeriodsAndMissingActivities() {
      assertThatThrownBy(() -> reportService.cashflow(null, TO))
          .isInstanceOf(ResponseStatusException.class);
      assertThatThrownBy(() -> reportService.cashflow(FROM, null))
          .isInstanceOf(ResponseStatusException.class);
      assertThatThrownBy(() -> reportService.cashflow(TO, FROM))
          .isInstanceOf(ResponseStatusException.class);

      when(ledgerReportQuery.cashflow(FROM, TO))
          .thenReturn(
              new LedgerReportData.CashflowTotals(List.of(activityTotal(99L, "1.00")), List.of()));
      when(activityCatalog.findAll()).thenReturn(List.of());
      assertThatThrownBy(() -> reportService.cashflow(FROM, TO))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("missing activity");
    }
  }

  @Nested
  class TaxSummary {

    private final NeutralCategory serviceIncome =
        category(40L, "Service Income", TransactionDirection.INCOME);
    private final NeutralCategory supplies =
        category(41L, "Supplies", TransactionDirection.EXPENSE);
    private final NeutralCategory advertising =
        category(42L, "Advertising", TransactionDirection.EXPENSE);

    private void stubScheduleC(
        Map<Long, String> lines,
        List<LedgerReportData.ActivityCategoryTotal> incomes,
        List<LedgerReportData.ActivityCategoryTotal> expenses) {
      when(ledgerReportQuery.taxSummary(FROM, TO))
          .thenReturn(new LedgerReportData.TaxSummaryTotals(incomes, expenses));
      when(activityCatalog.findAll()).thenReturn(List.of(tutoring, rental, teaching));
      when(categoryCatalog.findAll()).thenReturn(List.of(serviceIncome, supplies, advertising));
      when(reportPolicyResolver.policyFor(TaxTreatment.SCHEDULE_C))
          .thenReturn(new ReportPolicy(TaxTreatment.SCHEDULE_C, lines));
    }

    private ReportResults.TaxSummary scheduleC(Long ownerId, Long activityId) {
      return reportService.taxSummary(TaxTreatment.SCHEDULE_C, 2026, ownerId, activityId);
    }

    @Test
    void addsUpOnlyTheActivitiesOfTheFormAndKeepsLosses() {
      stubScheduleC(
          Map.of(40L, "Part I, Line 1", 41L, "Line 22", 42L, "Line 8"),
          List.of(categoryTotal(11L, 40L, "500.00"), categoryTotal(12L, 40L, "9000.00")),
          List.of(categoryTotal(11L, 41L, "800.00"), categoryTotal(11L, 42L, "50.00")));

      ReportResults.TaxSummary summary = scheduleC(null, null);

      assertThat(summary.profile()).isEqualTo(TaxTreatment.SCHEDULE_C);
      assertThat(summary.totalIncome()).isEqualByComparingTo("500.00");
      assertThat(summary.totalExpenses()).isEqualByComparingTo("850.00");
      assertThat(summary.netIncome()).isEqualByComparingTo("-350.00");
      assertThat(summary.activities())
          .singleElement()
          .satisfies(row -> {
            assertThat(row.activity()).isSameAs(tutoring);
            assertThat(row.incomeCategories())
                .extracting(ReportResults.CategoryTotal::reportLine)
                .containsExactly("Part I, Line 1");
            assertThat(row.expenseCategories())
                .extracting(ReportResults.CategoryTotal::reportLine)
                .containsExactly("Line 8", "Line 22");
            assertThat(row.leftOutCategories()).isEmpty();
          });
    }

    @Test
    void reportsWhatAChangedTaxTreatmentLeavesOut() {
      stubScheduleC(
          Map.of(40L, "Part I, Line 1"),
          List.of(categoryTotal(11L, 40L, "500.00")),
          List.of(categoryTotal(11L, 41L, "800.00"), categoryTotal(11L, 42L, "50.00")));

      ReportResults.TaxSummary summary = scheduleC(null, null);

      assertThat(summary.totalExpenses()).isEqualByComparingTo("0.00");
      assertThat(summary.activities().getFirst().leftOutCategories())
          .extracting(total -> total.category().getLabel(), ReportResults.CategoryTotal::total)
          .containsExactly(
              tuple("Advertising", new BigDecimal("50.00")),
              tuple("Supplies", new BigDecimal("800.00")));
    }

    @Test
    void filtersByOwnerAndActivityAndListsActivitiesWithoutTransactions() {
      stubScheduleC(Map.of(40L, "Part I, Line 1"), List.of(), List.of());

      assertThat(scheduleC(1L, 11L).activities())
          .singleElement()
          .satisfies(row -> assertThat(row.netIncome()).isEqualByComparingTo(BigDecimal.ZERO));
      assertThat(scheduleC(2L, null).activities()).isEmpty();
      assertThat(scheduleC(null, 12L).activities()).isEmpty();
    }

    @Test
    void failsWhenTheLedgerReferencesAMissingCategory() {
      stubScheduleC(
          Map.of(40L, "Part I, Line 1"), List.of(categoryTotal(11L, 99L, "10.00")), List.of());

      assertThatThrownBy(() -> scheduleC(null, null))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("missing category");
    }

    @Test
    void rejectsAFormWithoutAReportAndInvalidYears() {
      assertThatThrownBy(() -> reportService.taxSummary(TaxTreatment.NONE, 2026, null, null))
          .isInstanceOf(ResponseStatusException.class);
      assertThatThrownBy(() -> reportService.taxSummary(null, 2026, null, null))
          .isInstanceOf(ResponseStatusException.class);
      assertThatThrownBy(() -> reportService.taxSummary(TaxTreatment.W2, 1899, null, null))
          .isInstanceOf(ResponseStatusException.class);
      assertThatThrownBy(() -> reportService.taxSummary(TaxTreatment.W2, 10000, null, null))
          .isInstanceOf(ResponseStatusException.class);
    }
  }

  private FinancialActivity activity(
      Long id,
      String name,
      ActivityType activityType,
      TaxTreatment taxTreatment,
      HouseholdMember activityOwner) {
    return FinancialActivity.builder()
        .id(id)
        .name(name)
        .activityType(activityType)
        .taxTreatment(taxTreatment)
        .owner(activityOwner)
        .active(true)
        .build();
  }

  private static NeutralCategory category(Long id, String label, TransactionDirection direction) {
    return NeutralCategory.builder().id(id).label(label).direction(direction).active(true).build();
  }

  private LedgerReportData.ActivityTotal activityTotal(Long activityId, String total) {
    return new LedgerReportData.ActivityTotal(activityId, new BigDecimal(total));
  }

  private LedgerReportData.ActivityCategoryTotal categoryTotal(
      Long activityId, Long neutralCategoryId, String total) {
    return LedgerReportData.ActivityCategoryTotal.builder()
        .activityId(activityId)
        .neutralCategoryId(neutralCategoryId)
        .total(new BigDecimal(total))
        .build();
  }
}
