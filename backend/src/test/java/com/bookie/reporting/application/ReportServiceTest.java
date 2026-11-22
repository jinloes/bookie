package com.bookie.reporting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.ActivityType;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.household.domain.HouseholdMember;
import com.bookie.catalog.reportpolicy.application.ReportPolicyParityException;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolution;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import com.bookie.catalog.reportpolicy.application.ReportingProfilePeriodResolution;
import com.bookie.catalog.reportpolicy.domain.ReportingProfile;
import com.bookie.catalog.reportpolicy.domain.ReportingProfileKey;
import com.bookie.ledger.application.LedgerReportData;
import com.bookie.ledger.application.LedgerReportQuery;
import com.bookie.reporting.domain.ReportResults;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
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
            ledgerReportQuery,
            activityCatalog,
            new ReportPolicyEvaluator(categoryCatalog, reportPolicyResolver));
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
  class ScheduleE {

    @Test
    void groupsIncludedPolicyCategoriesAndPreservesNegativeNet() {
      NeutralCategory repairs = category(30L);
      NeutralCategory educatorExpense = category(31L);
      ReportingProfile scheduleE = profile(ReportingProfileKey.SCHEDULE_E);
      stubScheduleTotals();
      when(activityCatalog.findAll()).thenReturn(List.of(rental, teaching));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.Resolved(scheduleE));
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(profile(ReportingProfileKey.W2)));
      when(categoryCatalog.findById(30L)).thenReturn(Optional.of(repairs));
      when(categoryCatalog.findById(31L)).thenReturn(Optional.of(educatorExpense));
      when(reportPolicyResolver.resolveNeutral(12L, repairs, FROM))
          .thenReturn(resolved(repairs, scheduleE, "14"));
      when(reportPolicyResolver.resolveNeutral(12L, repairs, TO))
          .thenReturn(resolved(repairs, scheduleE, "14"));
      when(reportPolicyResolver.resolveNeutral(12L, educatorExpense, FROM))
          .thenReturn(
              new ReportPolicyResolution.Missing(
                  ReportPolicyResolution.Component.CATEGORY_REPORTING_MAPPING));
      when(reportPolicyResolver.resolveNeutral(12L, educatorExpense, TO))
          .thenReturn(
              new ReportPolicyResolution.Missing(
                  ReportPolicyResolution.Component.CATEGORY_REPORTING_MAPPING));

      ReportResults.ScheduleE report = reportService.scheduleE(2026);

      assertThat(report.rentalIncome()).isEqualByComparingTo("1000.00");
      assertThat(report.expenses()).isEqualByComparingTo("1200.00");
      assertThat(report.netIncome()).isEqualByComparingTo("-200.00");
      assertThat(report.activities())
          .singleElement()
          .satisfies(row ->
              assertThat(row.categories())
                  .singleElement()
                  .satisfies(total -> assertThat(total.reportLine()).isEqualTo("14")));
    }

    @Test
    void includesEmptyRentalActivitiesAndRejectsInvalidYears() {
      when(ledgerReportQuery.scheduleE(FROM, TO))
          .thenReturn(new LedgerReportData.ScheduleETotals(List.of(), List.of()));
      when(activityCatalog.findAll()).thenReturn(List.of(rental));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_E)));

      assertThat(reportService.scheduleE(2026).activities())
          .singleElement()
          .satisfies(row -> {
            assertThat(row.rentalIncome()).isEqualByComparingTo(BigDecimal.ZERO);
            assertThat(row.expenses()).isEqualByComparingTo(BigDecimal.ZERO);
          });
      assertThatThrownBy(() -> reportService.scheduleE(1899))
          .isInstanceOf(ResponseStatusException.class);
      assertThatThrownBy(() -> reportService.scheduleE(10000))
          .isInstanceOf(ResponseStatusException.class);
    }

    @Test
    void failsClosedWhenTheLedgerReferencesAMissingCategory() {
      when(ledgerReportQuery.scheduleE(FROM, TO))
          .thenReturn(
              new LedgerReportData.ScheduleETotals(
                  List.of(), List.of(categoryTotal(12L, 99L, "10.00"))));
      when(activityCatalog.findAll()).thenReturn(List.of(rental));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_E)));

      assertThatThrownBy(() -> reportService.scheduleE(2026))
          .isInstanceOf(IllegalStateException.class)
          .hasMessageContaining("missing category");
    }

    @Test
    void failsClosedWhenTheActivityProfilePeriodIsMissing() {
      when(ledgerReportQuery.scheduleE(FROM, TO))
          .thenReturn(new LedgerReportData.ScheduleETotals(List.of(), List.of()));
      when(activityCatalog.findAll()).thenReturn(List.of(rental));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.Missing(12L, FROM, TO));

      assertThatThrownBy(() -> reportService.scheduleE(2026))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessageContaining("missing or ambiguous");
    }

    @Test
    void usesEffectiveProfileAndReportLine() {
      FinancialActivity newlyRental =
          activity(12L, "Oak Street", ActivityType.RENTAL, TaxTreatment.W2, owner);
      NeutralCategory category = category(30L);
      ReportingProfile profile = profile(ReportingProfileKey.SCHEDULE_E);
      when(ledgerReportQuery.scheduleE(FROM, TO))
          .thenReturn(
              new LedgerReportData.ScheduleETotals(
                  List.of(activityTotal(12L, "100.00")),
                  List.of(categoryTotal(12L, 30L, "25.00"))));
      when(activityCatalog.findAll()).thenReturn(List.of(newlyRental));
      when(categoryCatalog.findById(30L)).thenReturn(Optional.of(category));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.Resolved(profile));
      when(reportPolicyResolver.resolveNeutral(12L, category, FROM))
          .thenReturn(resolved(category, profile, "effective-line"));
      when(reportPolicyResolver.resolveNeutral(12L, category, TO))
          .thenReturn(resolved(category, profile, "effective-line"));

      ReportResults.ScheduleE report = reportService.scheduleE(2026);

      assertThat(report.activities().getFirst().categories().getFirst().reportLine())
          .isEqualTo("effective-line");
    }

    @Test
    void failsClosedWhenAMappingChangesWithinThePeriod() {
      NeutralCategory repairs = category(30L);
      ReportingProfile profile = profile(ReportingProfileKey.SCHEDULE_E);
      when(ledgerReportQuery.scheduleE(FROM, TO))
          .thenReturn(
              new LedgerReportData.ScheduleETotals(
                  List.of(), List.of(categoryTotal(12L, 30L, "25.00"))));
      when(activityCatalog.findAll()).thenReturn(List.of(rental));
      when(categoryCatalog.findById(30L)).thenReturn(Optional.of(repairs));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.Resolved(profile));
      when(reportPolicyResolver.resolveNeutral(12L, repairs, FROM))
          .thenReturn(resolved(repairs, profile, "14"));
      when(reportPolicyResolver.resolveNeutral(12L, repairs, TO))
          .thenReturn(resolved(repairs, profile, "15"));

      assertThatThrownBy(() -> reportService.scheduleE(2026))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessageContaining("changes within");
    }
  }

  @Nested
  class TaxSummary {

    @Test
    void aggregatesScheduleCIncomeAndExpensesIgnoringUnrelatedMidYearTransitions() {
      NeutralCategory serviceIncome =
          NeutralCategory.builder()
              .id(40L)
              .key("SERVICE_INCOME")
              .label("Service Income")
              .direction(TransactionDirection.INCOME)
              .active(true)
              .system(true)
              .build();
      NeutralCategory supplies = category(41L);
      ReportingProfile scheduleC = profile(ReportingProfileKey.SCHEDULE_C);
      when(ledgerReportQuery.taxSummary(FROM, TO))
          .thenReturn(
              new LedgerReportData.TaxSummaryTotals(
                  List.of(categoryTotal(11L, 40L, "5000.00")),
                  List.of(categoryTotal(11L, 41L, "800.00"))));
      when(activityCatalog.findAll()).thenReturn(List.of(tutoring, rental));
      // Unrelated rental activity had a mid-year NONE -> SCHEDULE_E change, which must not fail
      // Schedule C even if its current taxTreatment were mutated later.
      LocalDate mid = FROM.plusDays((TO.toEpochDay() - FROM.toEpochDay()) / 2);
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.SpansMultipleProfiles(12L, FROM, TO));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, FROM, mid))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(profile(ReportingProfileKey.NONE)));
      when(reportPolicyResolver.resolveProfileForPeriod(12L, mid.plusDays(1), TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_E)));
      when(reportPolicyResolver.resolveProfileForPeriod(11L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.Resolved(scheduleC));
      when(categoryCatalog.findById(40L)).thenReturn(Optional.of(serviceIncome));
      when(categoryCatalog.findById(41L)).thenReturn(Optional.of(supplies));
      when(reportPolicyResolver.resolveNeutral(11L, serviceIncome, FROM))
          .thenReturn(resolved(serviceIncome, scheduleC, "Part I, Line 1"));
      when(reportPolicyResolver.resolveNeutral(11L, serviceIncome, TO))
          .thenReturn(resolved(serviceIncome, scheduleC, "Part I, Line 1"));
      when(reportPolicyResolver.resolveNeutral(11L, supplies, FROM))
          .thenReturn(resolved(supplies, scheduleC, "Line 22"));
      when(reportPolicyResolver.resolveNeutral(11L, supplies, TO))
          .thenReturn(resolved(supplies, scheduleC, "Line 22"));

      ReportResults.TaxSummary summary =
          reportService.taxSummary(ReportingProfileKey.SCHEDULE_C, 2026, null, null);

      assertThat(summary.profile()).isEqualTo(ReportingProfileKey.SCHEDULE_C);
      assertThat(summary.totalIncome()).isEqualByComparingTo("5000.00");
      assertThat(summary.totalExpenses()).isEqualByComparingTo("800.00");
      assertThat(summary.netIncome()).isEqualByComparingTo("4200.00");
      assertThat(summary.activities())
          .singleElement()
          .satisfies(row -> {
            assertThat(row.incomeCategories())
                .singleElement()
                .extracting(ReportResults.CategoryTotal::reportLine)
                .isEqualTo("Part I, Line 1");
            assertThat(row.expenseCategories())
                .singleElement()
                .extracting(ReportResults.CategoryTotal::reportLine)
                .isEqualTo("Line 22");
          });
    }

    @Test
    void failsClosedWhenAnActivityTransitionsAwayFromRequestedProfileMidYear() {
      FinancialActivity formerScheduleC =
          FinancialActivity.builder()
              .id(33L)
              .name("Design Studio")
              .taxTreatment(com.bookie.catalog.activity.domain.TaxTreatment.NONE)
              .build();
      LocalDate mid = FROM.plusDays((TO.toEpochDay() - FROM.toEpochDay()) / 2);
      when(ledgerReportQuery.taxSummary(FROM, TO))
          .thenReturn(new LedgerReportData.TaxSummaryTotals(List.of(), List.of()));
      when(activityCatalog.findAll()).thenReturn(List.of(formerScheduleC));
      when(reportPolicyResolver.resolveProfileForPeriod(33L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.SpansMultipleProfiles(33L, FROM, TO));
      when(reportPolicyResolver.resolveProfileForPeriod(33L, FROM, mid))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_C)));
      when(reportPolicyResolver.resolveProfileForPeriod(33L, mid.plusDays(1), TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(profile(ReportingProfileKey.NONE)));

      assertThatThrownBy(
              () -> reportService.taxSummary(ReportingProfileKey.SCHEDULE_C, 2026, null, null))
          .isInstanceOf(ReportPolicyParityException.class);
    }

    @Test
    void ignoresPriorYearNonMatchingTransitionsEvenWhenCurrentTaxTreatmentMatches() {
      LocalDate from2025 = LocalDate.of(2025, 1, 1);
      LocalDate to2025 = LocalDate.of(2025, 12, 31);
      LocalDate mid2025 = from2025.plusDays((to2025.toEpochDay() - from2025.toEpochDay()) / 2);
      when(ledgerReportQuery.taxSummary(from2025, to2025))
          .thenReturn(new LedgerReportData.TaxSummaryTotals(List.of(), List.of()));
      // tutoring currently has SCHEDULE_C, but in 2025 it transitioned strictly between NONE and W2
      when(activityCatalog.findAll()).thenReturn(List.of(tutoring));
      when(reportPolicyResolver.resolveProfileForPeriod(11L, from2025, to2025))
          .thenReturn(
              new ReportingProfilePeriodResolution.SpansMultipleProfiles(11L, from2025, to2025));
      when(reportPolicyResolver.resolveProfileForPeriod(11L, from2025, mid2025))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(profile(ReportingProfileKey.NONE)));
      when(reportPolicyResolver.resolveProfileForPeriod(11L, mid2025.plusDays(1), to2025))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(profile(ReportingProfileKey.W2)));

      ReportResults.TaxSummary summary =
          reportService.taxSummary(ReportingProfileKey.SCHEDULE_C, 2025, null, null);

      assertThat(summary.activities()).isEmpty();
    }

    @Test
    void rejectsNoneProfileAndInvalidYears() {
      assertThatThrownBy(() -> reportService.taxSummary(ReportingProfileKey.NONE, 2026, null, null))
          .isInstanceOf(ResponseStatusException.class);
      assertThatThrownBy(() -> reportService.taxSummary(ReportingProfileKey.W2, 1800, null, null))
          .isInstanceOf(ResponseStatusException.class);
    }
  }

  private void stubScheduleTotals() {
    when(ledgerReportQuery.scheduleE(FROM, TO))
        .thenReturn(
            new LedgerReportData.ScheduleETotals(
                List.of(activityTotal(12L, "1000.00")),
                List.of(categoryTotal(12L, 30L, "1200.00"), categoryTotal(12L, 31L, "500.00"))));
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

  private NeutralCategory category(Long id) {
    return NeutralCategory.builder()
        .id(id)
        .key("CATEGORY_" + id)
        .label("Category " + id)
        .direction(TransactionDirection.EXPENSE)
        .active(true)
        .system(true)
        .build();
  }

  private ReportingProfile profile(ReportingProfileKey key) {
    return ReportingProfile.builder().id(40L).key(key).active(true).build();
  }

  private ReportPolicyResolution.Resolved resolved(
      NeutralCategory neutral, ReportingProfile profile, String reportLine) {
    return new ReportPolicyResolution.Resolved(neutral, profile, reportLine, true);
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
