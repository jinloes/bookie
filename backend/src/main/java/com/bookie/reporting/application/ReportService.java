package com.bookie.reporting.application;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.reportpolicy.application.ReportPolicy;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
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
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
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
  private final CategoryCatalog categoryCatalog;
  private final ReportPolicyResolver reportPolicyResolver;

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

  public ReportResults.TaxSummary taxSummary(
      TaxTreatment profile, int year, Long ownerId, Long activityId) {
    if (profile == null || profile == TaxTreatment.NONE) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Tax summary profile must be SCHEDULE_E, SCHEDULE_C, or W2");
    }
    if (year < 1900 || year > 9999) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid report year");
    }
    LedgerReportData.TaxSummaryTotals totals =
        ledgerReportQuery.taxSummary(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31));
    Map<Long, List<LedgerReportData.ActivityCategoryTotal>> incomesByActivity =
        groupCategoryTotalsByActivity(totals.incomeTotals());
    Map<Long, List<LedgerReportData.ActivityCategoryTotal>> expensesByActivity =
        groupCategoryTotalsByActivity(totals.expenseTotals());
    ReportPolicy policy = reportPolicyResolver.policyFor(profile);
    Map<Long, NeutralCategory> categories =
        categoryCatalog.findAll().stream()
            .collect(Collectors.toMap(NeutralCategory::getId, Function.identity()));

    List<ReportResults.TaxSummaryActivity> rows =
        activityCatalog.findAll().stream()
            .filter(activity -> matchesFilters(activity, ownerId, activityId))
            .filter(activity -> activity.getTaxTreatment() == profile)
            .map(activity ->
                taxSummaryActivity(
                    activity,
                    policy,
                    categoryTotals(
                        incomesByActivity.getOrDefault(activity.getId(), List.of()),
                        categories,
                        policy),
                    categoryTotals(
                        expensesByActivity.getOrDefault(activity.getId(), List.of()),
                        categories,
                        policy)))
            .sorted(
                Comparator.comparing(
                    row -> row.activity().getName(), String.CASE_INSENSITIVE_ORDER))
            .toList();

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

  private static ReportResults.TaxSummaryActivity taxSummaryActivity(
      FinancialActivity activity,
      ReportPolicy policy,
      List<ReportResults.CategoryTotal> incomes,
      List<ReportResults.CategoryTotal> expenses) {
    Predicate<ReportResults.CategoryTotal> onForm = total -> policy.includes(total.category());
    List<ReportResults.CategoryTotal> incomeCategories = incomes.stream().filter(onForm).toList();
    List<ReportResults.CategoryTotal> expenseCategories = expenses.stream().filter(onForm).toList();
    BigDecimal totalIncome = sum(incomeCategories);
    BigDecimal totalExpenses = sum(expenseCategories);
    return ReportResults.TaxSummaryActivity.builder()
        .activity(activity)
        .totalIncome(totalIncome)
        .totalExpenses(totalExpenses)
        .netIncome(totalIncome.subtract(totalExpenses))
        .incomeCategories(incomeCategories)
        .expenseCategories(expenseCategories)
        .leftOutCategories(
            Stream.concat(incomes.stream(), expenses.stream()).filter(onForm.negate()).toList())
        .build();
  }

  private static List<ReportResults.CategoryTotal> categoryTotals(
      List<LedgerReportData.ActivityCategoryTotal> totals,
      Map<Long, NeutralCategory> categories,
      ReportPolicy policy) {
    return totals.stream()
        .map(total -> {
          NeutralCategory category = categories.get(total.neutralCategoryId());
          if (category == null) {
            throw new IllegalStateException(
                "Report references missing category: " + total.neutralCategoryId());
          }
          return new ReportResults.CategoryTotal(
              category, policy.reportLine(category), total.total());
        })
        .sorted(
            Comparator.comparing(
                total -> total.category().getLabel(), String.CASE_INSENSITIVE_ORDER))
        .toList();
  }

  private static BigDecimal sum(List<ReportResults.CategoryTotal> totals) {
    return totals.stream().map(ReportResults.CategoryTotal::total).reduce(ZERO, BigDecimal::add);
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
