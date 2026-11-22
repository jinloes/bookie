package com.bookie.reporting.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.bookie.catalog.activity.domain.ActivityType;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.reportpolicy.application.ReportPolicyParityException;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolution;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import com.bookie.catalog.reportpolicy.application.ReportingProfilePeriodResolution;
import com.bookie.catalog.reportpolicy.domain.ReportingProfile;
import com.bookie.catalog.reportpolicy.domain.ReportingProfileKey;
import com.bookie.ledger.application.LedgerReportData;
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

@ExtendWith(MockitoExtension.class)
class ReportPolicyEvaluatorTest {

  private static final LocalDate FROM = LocalDate.of(2026, 1, 1);
  private static final LocalDate TO = LocalDate.of(2026, 12, 31);

  @Mock private CategoryCatalog categoryCatalog;
  @Mock private ReportPolicyResolver reportPolicyResolver;

  private ReportPolicyEvaluator evaluator;
  private FinancialActivity activity;

  @BeforeEach
  void setUp() {
    evaluator = new ReportPolicyEvaluator(categoryCatalog, reportPolicyResolver);
    activity =
        FinancialActivity.builder()
            .id(10L)
            .name("Oak Street")
            .activityType(ActivityType.RENTAL)
            .taxTreatment(TaxTreatment.SCHEDULE_E)
            .active(true)
            .build();
  }

  @Nested
  class UsesScheduleEProfile {

    @Test
    void returnsTrueOnlyForActiveScheduleEProfile() {
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_E, true)));
      assertThat(evaluator.usesScheduleEProfile(activity, FROM, TO)).isTrue();

      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_C, true)));
      assertThat(evaluator.usesScheduleEProfile(activity, FROM, TO)).isFalse();
    }

    @Test
    void rejectsMissingOrInactiveProfilePeriods() {
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.Missing(10L, FROM, TO));
      assertThatThrownBy(() -> evaluator.usesScheduleEProfile(activity, FROM, TO))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessage("Activity reporting profile period is missing or ambiguous");

      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_E, false)));
      assertThatThrownBy(() -> evaluator.usesScheduleEProfile(activity, FROM, TO))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessage("Activity reporting profile period is missing or ambiguous");
    }
  }

  @Nested
  class UsesProfileForTaxSummary {

    @Test
    void matchesActiveResolvedProfileKey() {
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_C, true)));

      assertThat(
              evaluator.usesProfileForTaxSummary(
                  activity, ReportingProfileKey.SCHEDULE_C, false, FROM, TO))
          .isTrue();
      assertThat(
              evaluator.usesProfileForTaxSummary(activity, ReportingProfileKey.W2, false, FROM, TO))
          .isFalse();
    }

    @Test
    void excludesUnselectedActivityWhenSpannedProfilesDoNotContainRequestedProfile() {
      LocalDate mid = FROM.plusDays((TO.toEpochDay() - FROM.toEpochDay()) / 2);
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.SpansMultipleProfiles(10L, FROM, TO));
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, mid))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(profile(ReportingProfileKey.W2, true)));
      when(reportPolicyResolver.resolveProfileForPeriod(10L, mid.plusDays(1), TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.NONE, true)));

      assertThat(
              evaluator.usesProfileForTaxSummary(
                  activity, ReportingProfileKey.SCHEDULE_E, false, FROM, TO))
          .isFalse();
    }

    @Test
    void failsWhenSpannedProfilesIncludeRequestedProfileOrExplicitlySelectedOrInvalidSubPeriod() {
      LocalDate mid = FROM.plusDays((TO.toEpochDay() - FROM.toEpochDay()) / 2);
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(new ReportingProfilePeriodResolution.SpansMultipleProfiles(10L, FROM, TO));
      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, mid))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.SCHEDULE_C, true)));
      when(reportPolicyResolver.resolveProfileForPeriod(10L, mid.plusDays(1), TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(profile(ReportingProfileKey.W2, true)));

      assertThatThrownBy(() ->
              evaluator.usesProfileForTaxSummary(
                  activity, ReportingProfileKey.SCHEDULE_C, false, FROM, TO))
          .isInstanceOf(ReportPolicyParityException.class);

      assertThatThrownBy(() ->
              evaluator.usesProfileForTaxSummary(
                  activity, ReportingProfileKey.SCHEDULE_E, true, FROM, TO))
          .isInstanceOf(ReportPolicyParityException.class);
    }

    @Test
    void failsWhenSpannedSubPeriodIsInactiveMissingOrSingleDaySpan() {
      LocalDate d1 = LocalDate.of(2026, 5, 1);
      when(reportPolicyResolver.resolveProfileForPeriod(10L, d1, d1))
          .thenReturn(new ReportingProfilePeriodResolution.SpansMultipleProfiles(10L, d1, d1));
      assertThatThrownBy(() ->
              evaluator.usesProfileForTaxSummary(activity, ReportingProfileKey.W2, false, d1, d1))
          .isInstanceOf(ReportPolicyParityException.class);

      LocalDate d2 = LocalDate.of(2026, 5, 2);
      when(reportPolicyResolver.resolveProfileForPeriod(10L, d1, d2))
          .thenReturn(new ReportingProfilePeriodResolution.SpansMultipleProfiles(10L, d1, d2));
      when(reportPolicyResolver.resolveProfileForPeriod(10L, d1, d1))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.W2, false)));
      assertThatThrownBy(() ->
              evaluator.usesProfileForTaxSummary(
                  activity, ReportingProfileKey.SCHEDULE_E, false, d1, d2))
          .isInstanceOf(ReportPolicyParityException.class);

      when(reportPolicyResolver.resolveProfileForPeriod(10L, d1, d1))
          .thenReturn(new ReportingProfilePeriodResolution.Missing(10L, d1, d1));
      assertThatThrownBy(() ->
              evaluator.usesProfileForTaxSummary(
                  activity, ReportingProfileKey.SCHEDULE_E, false, d1, d2))
          .isInstanceOf(ReportPolicyParityException.class);

      when(reportPolicyResolver.resolveProfileForPeriod(10L, FROM, TO))
          .thenReturn(
              new ReportingProfilePeriodResolution.Resolved(
                  profile(ReportingProfileKey.W2, false)));
      assertThatThrownBy(() ->
              evaluator.usesProfileForTaxSummary(activity, ReportingProfileKey.W2, false, FROM, TO))
          .isInstanceOf(ReportPolicyParityException.class);
    }
  }

  @Nested
  class ResolveProfileCategories {

    @Test
    void sortsIncludedCategoriesAndSkipsExcludedCombinationsWhenStableAcrossPeriod() {
      NeutralCategory supplies = category(1L, "Supplies", TransactionDirection.EXPENSE, true);
      NeutralCategory advertising = category(2L, "advertising", TransactionDirection.EXPENSE, true);
      NeutralCategory unmapped = category(3L, "Personal", TransactionDirection.EXPENSE, true);
      NeutralCategory inactiveProfile = category(4L, "Dormant", TransactionDirection.EXPENSE, true);
      NeutralCategory otherProfile = category(5L, "Other", TransactionDirection.EXPENSE, true);
      NeutralCategory inactiveCat = category(6L, "Archived", TransactionDirection.EXPENSE, false);
      NeutralCategory wrongDir = category(7L, "Rent", TransactionDirection.INCOME, true);
      NeutralCategory inactiveMap = category(8L, "Unlinked", TransactionDirection.EXPENSE, true);

      for (NeutralCategory c :
          List.of(
              supplies,
              advertising,
              unmapped,
              inactiveProfile,
              otherProfile,
              inactiveCat,
              wrongDir,
              inactiveMap)) {
        when(categoryCatalog.findById(c.getId())).thenReturn(Optional.of(c));
      }

      ReportingProfile activeSchedE = profile(ReportingProfileKey.SCHEDULE_E, true);
      stubBothDates(
          supplies, new ReportPolicyResolution.Resolved(supplies, activeSchedE, "Line 15", true));
      stubBothDates(
          advertising,
          new ReportPolicyResolution.Resolved(advertising, activeSchedE, "Line 5", true));
      stubBothDates(
          unmapped,
          new ReportPolicyResolution.Missing(
              ReportPolicyResolution.Component.CATEGORY_REPORTING_MAPPING));
      stubBothDates(
          inactiveProfile,
          new ReportPolicyResolution.Resolved(
              inactiveProfile, profile(ReportingProfileKey.SCHEDULE_E, false), "Line 19", true));
      stubBothDates(
          otherProfile,
          new ReportPolicyResolution.Resolved(
              otherProfile, profile(ReportingProfileKey.SCHEDULE_C, true), "Line 19", true));
      stubBothDates(
          inactiveCat,
          new ReportPolicyResolution.Resolved(inactiveCat, activeSchedE, "Line 19", true));
      stubBothDates(
          wrongDir, new ReportPolicyResolution.Resolved(wrongDir, activeSchedE, "Line 3", true));
      stubBothDates(
          inactiveMap,
          new ReportPolicyResolution.Resolved(inactiveMap, activeSchedE, "Line 19", false));

      List<ReportResults.CategoryTotal> result =
          evaluator.resolveProfileCategories(
              activity,
              ReportingProfileKey.SCHEDULE_E,
              TransactionDirection.EXPENSE,
              List.of(
                  total(1L, "50.00"),
                  total(2L, "20.00"),
                  total(3L, "10.00"),
                  total(4L, "10.00"),
                  total(5L, "10.00"),
                  total(6L, "10.00"),
                  total(7L, "10.00"),
                  total(8L, "10.00")),
              FROM,
              TO);

      assertThat(result)
          .extracting(row -> row.category().getLabel())
          .containsExactly("advertising", "Supplies");
    }

    @Test
    void rejectsMissingCategoryAmbiguousMappingMismatchedCategoryOrMidPeriodDrift() {
      when(categoryCatalog.findById(99L)).thenReturn(Optional.empty());
      assertThatThrownBy(() ->
              evaluator.resolveProfileCategories(
                  activity,
                  ReportingProfileKey.SCHEDULE_E,
                  TransactionDirection.EXPENSE,
                  List.of(total(99L, "10.00")),
                  FROM,
                  TO))
          .isInstanceOf(IllegalStateException.class)
          .hasMessage("Report references missing category: 99");

      NeutralCategory repairs = category(1L, "Repairs", TransactionDirection.EXPENSE, true);
      when(categoryCatalog.findById(1L)).thenReturn(Optional.of(repairs));
      ReportingProfile activeSchedE = profile(ReportingProfileKey.SCHEDULE_E, true);

      // Missing ACTIVITY_ASSIGNMENT, Ambiguous, and Mismatched neutral category ID
      when(reportPolicyResolver.resolveNeutral(10L, repairs, FROM))
          .thenReturn(
              new ReportPolicyResolution.Missing(
                  ReportPolicyResolution.Component.ACTIVITY_ASSIGNMENT));
      assertThatThrownBy(() -> evaluateSingle(repairs))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessage("Report category mapping is missing or ambiguous");

      when(reportPolicyResolver.resolveNeutral(10L, repairs, FROM))
          .thenReturn(
              new ReportPolicyResolution.Ambiguous(
                  ReportPolicyResolution.Component.CATEGORY_REPORTING_MAPPING, 2));
      assertThatThrownBy(() -> evaluateSingle(repairs))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessage("Report category mapping is missing or ambiguous");

      NeutralCategory wrongCategory = category(2L, "Other", TransactionDirection.EXPENSE, true);
      when(reportPolicyResolver.resolveNeutral(10L, repairs, FROM))
          .thenReturn(resolved(wrongCategory, activeSchedE, "Line 14", true));
      assertThatThrownBy(() -> evaluateSingle(repairs))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessage("Ledger and report-policy neutral categories differ");

      ReportPolicyResolution missingMapping =
          new ReportPolicyResolution.Missing(
              ReportPolicyResolution.Component.CATEGORY_REPORTING_MAPPING);
      assertDrift(
          repairs,
          resolved(repairs, activeSchedE, "Line 14", true),
          resolved(repairs, activeSchedE, "Line 14", false));
      assertDrift(
          repairs,
          resolved(repairs, activeSchedE, "Line 14", true),
          resolved(repairs, activeSchedE, "Line 19", true));
      assertDrift(repairs, missingMapping, resolved(repairs, activeSchedE, null, false));
      assertDrift(repairs, resolved(repairs, activeSchedE, null, false), missingMapping);
      assertDrift(
          repairs,
          resolved(repairs, profile(ReportingProfileKey.SCHEDULE_C, true), null, true),
          resolved(repairs, profile(ReportingProfileKey.W2, true), null, true));

      NeutralCategory inactive = category(1L, "Repairs", TransactionDirection.EXPENSE, false);
      when(categoryCatalog.findById(1L)).thenReturn(Optional.of(inactive));
      assertDrift(
          inactive,
          resolved(inactive, activeSchedE, "Line 14", true),
          resolved(inactive, activeSchedE, "Line 14", false));
    }

    private void assertDrift(
        NeutralCategory category, ReportPolicyResolution start, ReportPolicyResolution end) {
      when(reportPolicyResolver.resolveNeutral(10L, category, FROM)).thenReturn(start);
      when(reportPolicyResolver.resolveNeutral(10L, category, TO)).thenReturn(end);
      assertThatThrownBy(() -> evaluateSingle(category))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessage("Report category mapping changes within the report period");
    }

    private ReportPolicyResolution.Resolved resolved(
        NeutralCategory category,
        ReportingProfile profile,
        String reportLine,
        boolean mappingActive) {
      return new ReportPolicyResolution.Resolved(category, profile, reportLine, mappingActive);
    }

    private List<ReportResults.CategoryTotal> evaluateSingle(NeutralCategory category) {
      return evaluator.resolveProfileCategories(
          activity,
          ReportingProfileKey.SCHEDULE_E,
          TransactionDirection.EXPENSE,
          List.of(total(category.getId(), "25.00")),
          FROM,
          TO);
    }

    private void stubBothDates(NeutralCategory category, ReportPolicyResolution resolution) {
      when(reportPolicyResolver.resolveNeutral(10L, category, FROM)).thenReturn(resolution);
      when(reportPolicyResolver.resolveNeutral(10L, category, TO)).thenReturn(resolution);
    }
  }

  private ReportingProfile profile(ReportingProfileKey key, boolean active) {
    return ReportingProfile.builder().id(1L).key(key).label(key.name()).active(active).build();
  }

  private NeutralCategory category(
      Long id, String label, TransactionDirection direction, boolean active) {
    return NeutralCategory.builder()
        .id(id)
        .key("CAT_" + id)
        .label(label)
        .direction(direction)
        .active(active)
        .build();
  }

  private LedgerReportData.ActivityCategoryTotal total(Long categoryId, String amount) {
    return new LedgerReportData.ActivityCategoryTotal(10L, categoryId, new BigDecimal(amount));
  }
}
