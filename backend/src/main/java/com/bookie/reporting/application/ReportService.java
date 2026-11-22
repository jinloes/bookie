package com.bookie.reporting.application;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.reportpolicy.domain.ReportingProfileKey;
import com.bookie.ledger.application.LedgerReportData;
import com.bookie.ledger.application.LedgerReportQuery;
import com.bookie.reporting.domain.ReportResults;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class ReportService {

  private static final BigDecimal ZERO = BigDecimal.ZERO;

  private final LedgerReportQuery ledgerReportQuery;
  private final ActivityCatalog activityCatalog;
  private final ReportPolicyEvaluator reportPolicyEvaluator;

  public ReportResults.Cashflow cashflow(LocalDate from, LocalDate to) {
    return cashflow(from, to, null, null);
  }

  public ReportResults.Cashflow cashflow(
      LocalDate from, LocalDate to, Long ownerId, Long activityId) {
    validatePeriod(from, to);
    LedgerReportData.CashflowTotals totals = ledgerReportQuery.cashflow(from, to);
    Map<Long, BigDecimal> incomeByActivity = totalsByActivity(totals.incomeTotals());
    Map<Long, BigDecimal> expensesByActivity = totalsByActivity(totals.expenseTotals());

    Map<Long, FinancialActivity> activities = activitiesById();
    List<ReportResults.ActivityCashflow> rows = new ArrayList<>();
    for (Long rowActivityId : unionKeys(incomeByActivity, expensesByActivity)) {
      FinancialActivity activity = requiredActivity(activities, rowActivityId);
      if (!matchesFilters(activity, ownerId, activityId)) {
        continue;
      }
      BigDecimal income = incomeByActivity.getOrDefault(rowActivityId, ZERO);
      BigDecimal expenses = expensesByActivity.getOrDefault(rowActivityId, ZERO);
      rows.add(
          ReportResults.ActivityCashflow.builder()
              .activity(activity)
              .income(income)
              .expenses(expenses)
              .netCashflow(income.subtract(expenses))
              .build());
    }
    rows.sort(Comparator.comparing(row -> row.activity().getName(), String.CASE_INSENSITIVE_ORDER));

    BigDecimal totalIncome =
        rows.stream().map(ReportResults.ActivityCashflow::income).reduce(ZERO, BigDecimal::add);
    BigDecimal totalExpenses =
        rows.stream().map(ReportResults.ActivityCashflow::expenses).reduce(ZERO, BigDecimal::add);
    return ReportResults.Cashflow.builder()
        .from(from)
        .to(to)
        .totalIncome(totalIncome)
        .totalExpenses(totalExpenses)
        .netCashflow(totalIncome.subtract(totalExpenses))
        .activities(rows)
        .build();
  }

  public ReportResults.ScheduleE scheduleE(int year) {
    return scheduleE(year, null, null);
  }

  public ReportResults.ScheduleE scheduleE(int year, Long ownerId, Long activityId) {
    if (year < 1900 || year > 9999) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid report year");
    }
    LocalDate from = LocalDate.of(year, 1, 1);
    LocalDate to = LocalDate.of(year, 12, 31);
    LedgerReportData.ScheduleETotals totals = ledgerReportQuery.scheduleE(from, to);
    Map<Long, BigDecimal> incomeByActivity = totalsByActivity(totals.incomeTotals());
    Map<Long, List<LedgerReportData.ActivityCategoryTotal>> expensesByActivity =
        groupCategoryTotalsByActivity(totals.expenseTotals());

    List<ReportResults.ScheduleEActivity> rows = new ArrayList<>();
    for (FinancialActivity activity : activityCatalog.findAll()) {
      if (!matchesFilters(activity, ownerId, activityId)
          || !reportPolicyEvaluator.usesScheduleEProfile(activity, from, to)) {
        continue;
      }
      List<ReportResults.CategoryTotal> categoryTotals =
          reportPolicyEvaluator.resolveProfileCategories(
              activity,
              ReportingProfileKey.SCHEDULE_E,
              TransactionDirection.EXPENSE,
              expensesByActivity.getOrDefault(activity.getId(), List.of()),
              from,
              to);
      BigDecimal expenses =
          categoryTotals.stream()
              .map(ReportResults.CategoryTotal::total)
              .reduce(ZERO, BigDecimal::add);
      BigDecimal income = incomeByActivity.getOrDefault(activity.getId(), ZERO);
      rows.add(
          ReportResults.ScheduleEActivity.builder()
              .activity(activity)
              .rentalIncome(income)
              .expenses(expenses)
              .netIncome(income.subtract(expenses))
              .categories(categoryTotals)
              .build());
    }
    rows.sort(Comparator.comparing(row -> row.activity().getName(), String.CASE_INSENSITIVE_ORDER));
    BigDecimal totalIncome =
        rows.stream()
            .map(ReportResults.ScheduleEActivity::rentalIncome)
            .reduce(ZERO, BigDecimal::add);
    BigDecimal totalExpenses =
        rows.stream().map(ReportResults.ScheduleEActivity::expenses).reduce(ZERO, BigDecimal::add);
    return ReportResults.ScheduleE.builder()
        .year(year)
        .rentalIncome(totalIncome)
        .expenses(totalExpenses)
        .netIncome(totalIncome.subtract(totalExpenses))
        .activities(rows)
        .build();
  }

  public ReportResults.TaxSummary taxSummary(
      ReportingProfileKey profile, int year, Long ownerId, Long activityId) {
    if (profile == null || profile == ReportingProfileKey.NONE) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Tax summary profile must be SCHEDULE_E, SCHEDULE_C, or W2");
    }
    if (year < 1900 || year > 9999) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid report year");
    }
    LocalDate from = LocalDate.of(year, 1, 1);
    LocalDate to = LocalDate.of(year, 12, 31);
    LedgerReportData.TaxSummaryTotals totals = ledgerReportQuery.taxSummary(from, to);
    Map<Long, List<LedgerReportData.ActivityCategoryTotal>> incomesByActivity =
        groupCategoryTotalsByActivity(totals.incomeTotals());
    Map<Long, List<LedgerReportData.ActivityCategoryTotal>> expensesByActivity =
        groupCategoryTotalsByActivity(totals.expenseTotals());

    List<ReportResults.TaxSummaryActivity> rows = new ArrayList<>();
    for (FinancialActivity activity : activityCatalog.findAll()) {
      if (!matchesFilters(activity, ownerId, activityId)
          || !reportPolicyEvaluator.usesProfileForTaxSummary(
              activity, profile, activityId != null, from, to)) {
        continue;
      }
      List<ReportResults.CategoryTotal> incomeCategories =
          reportPolicyEvaluator.resolveProfileCategories(
              activity,
              profile,
              TransactionDirection.INCOME,
              incomesByActivity.getOrDefault(activity.getId(), List.of()),
              from,
              to);
      List<ReportResults.CategoryTotal> expenseCategories =
          reportPolicyEvaluator.resolveProfileCategories(
              activity,
              profile,
              TransactionDirection.EXPENSE,
              expensesByActivity.getOrDefault(activity.getId(), List.of()),
              from,
              to);
      BigDecimal activityIncome =
          incomeCategories.stream()
              .map(ReportResults.CategoryTotal::total)
              .reduce(ZERO, BigDecimal::add);
      BigDecimal activityExpenses =
          expenseCategories.stream()
              .map(ReportResults.CategoryTotal::total)
              .reduce(ZERO, BigDecimal::add);
      rows.add(
          ReportResults.TaxSummaryActivity.builder()
              .activity(activity)
              .totalIncome(activityIncome)
              .totalExpenses(activityExpenses)
              .netIncome(activityIncome.subtract(activityExpenses))
              .incomeCategories(incomeCategories)
              .expenseCategories(expenseCategories)
              .build());
    }
    rows.sort(Comparator.comparing(row -> row.activity().getName(), String.CASE_INSENSITIVE_ORDER));

    BigDecimal totalIncome =
        rows.stream()
            .map(ReportResults.TaxSummaryActivity::totalIncome)
            .reduce(ZERO, BigDecimal::add);
    BigDecimal totalExpenses =
        rows.stream()
            .map(ReportResults.TaxSummaryActivity::totalExpenses)
            .reduce(ZERO, BigDecimal::add);
    return ReportResults.TaxSummary.builder()
        .profile(profile)
        .year(year)
        .totalIncome(totalIncome)
        .totalExpenses(totalExpenses)
        .netIncome(totalIncome.subtract(totalExpenses))
        .activities(rows)
        .build();
  }

  private Map<Long, List<LedgerReportData.ActivityCategoryTotal>> groupCategoryTotalsByActivity(
      List<LedgerReportData.ActivityCategoryTotal> totals) {
    Map<Long, List<LedgerReportData.ActivityCategoryTotal>> grouped = new HashMap<>();
    totals.forEach(total ->
        grouped.computeIfAbsent(total.activityId(), ignored -> new ArrayList<>()).add(total));
    return grouped;
  }

  private Map<Long, FinancialActivity> activitiesById() {
    Map<Long, FinancialActivity> activities = new LinkedHashMap<>();
    activityCatalog.findAll().forEach(activity -> activities.put(activity.getId(), activity));
    return activities;
  }

  private FinancialActivity requiredActivity(
      Map<Long, FinancialActivity> activities, Long activityId) {
    FinancialActivity activity = activities.get(activityId);
    if (activity == null) {
      throw new IllegalStateException("Report references missing activity: " + activityId);
    }
    return activity;
  }

  private Map<Long, BigDecimal> totalsByActivity(List<LedgerReportData.ActivityTotal> totals) {
    Map<Long, BigDecimal> byActivity = new HashMap<>();
    totals.forEach(total -> byActivity.merge(total.activityId(), total.total(), BigDecimal::add));
    return byActivity;
  }

  private Set<Long> unionKeys(
      Map<Long, BigDecimal> incomeByActivity, Map<Long, BigDecimal> expensesByActivity) {
    Set<Long> keys = new LinkedHashSet<>(incomeByActivity.keySet());
    keys.addAll(expensesByActivity.keySet());
    return keys;
  }

  private void validatePeriod(LocalDate from, LocalDate to) {
    if (from == null || to == null || from.isAfter(to)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Report start date must be on or before end date");
    }
  }

  private boolean matchesFilters(
      FinancialActivity activity, Long ownerId, Long selectedActivityId) {
    if (selectedActivityId != null && !selectedActivityId.equals(activity.getId())) {
      return false;
    }
    return ownerId == null || ownerId.equals(activity.getOwner().getId());
  }
}
