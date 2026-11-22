package com.bookie.reporting.application;

import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.reportpolicy.application.ReportPolicyParityException;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolution;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import com.bookie.catalog.reportpolicy.application.ReportingProfilePeriodResolution;
import com.bookie.catalog.reportpolicy.domain.ReportingProfileKey;
import com.bookie.ledger.application.LedgerReportData;
import com.bookie.reporting.domain.ReportResults;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReportPolicyEvaluator {

  private final CategoryCatalog categoryCatalog;
  private final ReportPolicyResolver reportPolicyResolver;

  boolean usesScheduleEProfile(
      FinancialActivity activity, LocalDate effectiveFrom, LocalDate effectiveTo) {
    ReportingProfilePeriodResolution resolution =
        reportPolicyResolver.resolveProfileForPeriod(activity.getId(), effectiveFrom, effectiveTo);
    if (!(resolution instanceof ReportingProfilePeriodResolution.Resolved resolved)
        || !resolved.reportingProfile().isActive()) {
      throw parityFailure("Activity reporting profile period is missing or ambiguous");
    }
    return resolved.reportingProfile().getKey() == ReportingProfileKey.SCHEDULE_E;
  }

  boolean usesProfileForTaxSummary(
      FinancialActivity activity,
      ReportingProfileKey expectedProfile,
      boolean explicitlySelected,
      LocalDate effectiveFrom,
      LocalDate effectiveTo) {
    ReportingProfilePeriodResolution resolution =
        reportPolicyResolver.resolveProfileForPeriod(activity.getId(), effectiveFrom, effectiveTo);
    if (resolution instanceof ReportingProfilePeriodResolution.Resolved resolved
        && resolved.reportingProfile().isActive()) {
      return resolved.reportingProfile().getKey() == expectedProfile;
    }
    if (!explicitlySelected
        && resolution instanceof ReportingProfilePeriodResolution.SpansMultipleProfiles) {
      EnumSet<ReportingProfileKey> spanned = EnumSet.noneOf(ReportingProfileKey.class);
      collectActiveSpannedProfiles(activity.getId(), effectiveFrom, effectiveTo, spanned);
      if (!spanned.contains(expectedProfile)) {
        return false;
      }
    }
    throw parityFailure("Activity reporting profile period is missing or ambiguous");
  }

  List<ReportResults.CategoryTotal> resolveProfileCategories(
      FinancialActivity activity,
      ReportingProfileKey expectedProfile,
      TransactionDirection expectedDirection,
      List<LedgerReportData.ActivityCategoryTotal> totals,
      LocalDate from,
      LocalDate to) {
    return totals.stream()
        .map(
            total -> profileCategory(activity, expectedProfile, expectedDirection, total, from, to))
        .flatMap(Optional::stream)
        .sorted(
            Comparator.comparing(
                total -> total.category().getLabel(), String.CASE_INSENSITIVE_ORDER))
        .toList();
  }

  private Optional<ReportResults.CategoryTotal> profileCategory(
      FinancialActivity activity,
      ReportingProfileKey expectedProfile,
      TransactionDirection expectedDirection,
      LedgerReportData.ActivityCategoryTotal total,
      LocalDate from,
      LocalDate to) {
    NeutralCategory category =
        categoryCatalog
            .findById(total.neutralCategoryId())
            .orElseThrow(() ->
                new IllegalStateException(
                    "Report references missing category: " + total.neutralCategoryId()));
    PolicyCategory start =
        resolvePolicyCategoryForProfile(
            activity, expectedProfile, expectedDirection, category, from);
    PolicyCategory end =
        resolvePolicyCategoryForProfile(activity, expectedProfile, expectedDirection, category, to);
    if (!start.sameAs(end)) {
      throw parityFailure("Report category mapping changes within the report period");
    }
    return start.included()
        ? Optional.of(categoryTotal(category, start.reportLine(), total.total()))
        : Optional.empty();
  }

  private PolicyCategory resolvePolicyCategoryForProfile(
      FinancialActivity activity,
      ReportingProfileKey expectedProfile,
      TransactionDirection expectedDirection,
      NeutralCategory category,
      LocalDate effectiveOn) {
    ReportPolicyResolution resolution =
        reportPolicyResolver.resolveNeutral(activity.getId(), category, effectiveOn);
    if (resolution instanceof ReportPolicyResolution.Missing missing
        && missing.component() == ReportPolicyResolution.Component.CATEGORY_REPORTING_MAPPING) {
      return new PolicyCategory(false, null, null);
    }
    if (!(resolution instanceof ReportPolicyResolution.Resolved resolved)) {
      throw parityFailure("Report category mapping is missing or ambiguous");
    }
    if (!category.getId().equals(resolved.neutralCategory().getId())) {
      throw parityFailure("Ledger and report-policy neutral categories differ");
    }
    boolean included =
        resolved.reportingProfile().isActive()
            && resolved.reportingProfile().getKey() == expectedProfile
            && resolved.neutralCategory().isActive()
            && resolved.neutralCategory().getDirection() == expectedDirection
            && resolved.mappingActive();
    return new PolicyCategory(included, resolved.reportLine(), resolved);
  }

  private void collectActiveSpannedProfiles(
      Long activityId, LocalDate start, LocalDate end, Set<ReportingProfileKey> out) {
    ReportingProfilePeriodResolution sub =
        reportPolicyResolver.resolveProfileForPeriod(activityId, start, end);
    if (sub instanceof ReportingProfilePeriodResolution.Resolved resolved) {
      if (!resolved.reportingProfile().isActive()) {
        throw parityFailure("Activity reporting profile period is missing or ambiguous");
      }
      out.add(resolved.reportingProfile().getKey());
      return;
    }
    if (!(sub instanceof ReportingProfilePeriodResolution.SpansMultipleProfiles)
        || start.equals(end)) {
      throw parityFailure("Activity reporting profile period is missing or ambiguous");
    }
    LocalDate mid = start.plusDays((end.toEpochDay() - start.toEpochDay()) / 2);
    collectActiveSpannedProfiles(activityId, start, mid, out);
    collectActiveSpannedProfiles(activityId, mid.plusDays(1), end, out);
  }

  private ReportResults.CategoryTotal categoryTotal(
      NeutralCategory category, String reportLine, BigDecimal total) {
    return ReportResults.CategoryTotal.builder()
        .category(category)
        .reportLine(reportLine)
        .total(total)
        .build();
  }

  private ReportPolicyParityException parityFailure(String message) {
    return new ReportPolicyParityException(message);
  }

  private record PolicyCategory(
      boolean included, String reportLine, ReportPolicyResolution.Resolved resolved) {

    private boolean sameAs(PolicyCategory other) {
      if (included != other.included || !Objects.equals(reportLine, other.reportLine)) {
        return false;
      }
      if (resolved == null || other.resolved == null) {
        return resolved == other.resolved;
      }
      return resolved.reportingProfile().getKey() == other.resolved.reportingProfile().getKey()
          && resolved.mappingActive() == other.resolved.mappingActive();
    }
  }
}
