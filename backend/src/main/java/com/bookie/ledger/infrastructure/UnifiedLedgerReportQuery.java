package com.bookie.ledger.infrastructure;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolution;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import com.bookie.ledger.application.LedgerReportData;
import com.bookie.ledger.application.LedgerReportParityException;
import com.bookie.ledger.application.LedgerReportQuery;
import com.bookie.ledger.domain.FinancialTransaction;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("unifiedLedgerReportQuery")
@RequiredArgsConstructor
class UnifiedLedgerReportQuery implements LedgerReportQuery {

  private static final Sort REPORT_ORDER = Sort.by(Sort.Order.asc("date"), Sort.Order.asc("id"));

  private final FinancialTransactionRepository transactionRepository;
  private final ReportPolicyResolver reportPolicyResolver;

  @Override
  @Transactional(readOnly = true)
  public LedgerReportData.CashflowTotals cashflow(LocalDate from, LocalDate to) {
    Map<Long, BigDecimal> incomeByActivity = new LinkedHashMap<>();
    Map<Long, BigDecimal> expensesByActivity = new LinkedHashMap<>();
    for (FinancialTransaction transaction : transactions(from, to)) {
      Map<Long, BigDecimal> destination =
          transaction.getDirection() == TransactionDirection.INCOME
              ? incomeByActivity
              : expensesByActivity;
      destination.merge(
          transaction.getActivity().getId(), transaction.getAmount(), BigDecimal::add);
    }
    return new LedgerReportData.CashflowTotals(
        activityTotals(incomeByActivity), activityTotals(expensesByActivity));
  }

  @Override
  @Transactional(readOnly = true)
  public LedgerReportData.ScheduleETotals scheduleE(LocalDate from, LocalDate to) {
    List<FinancialTransaction> rows = transactions(from, to);
    Map<Long, BigDecimal> incomeByActivity = new LinkedHashMap<>();
    Map<CategoryKey, BigDecimal> expensesByCategory = new LinkedHashMap<>();
    Set<Long> expenseActivityIds = new LinkedHashSet<>();
    for (FinancialTransaction transaction : rows) {
      if (transaction.getDirection() == TransactionDirection.EXPENSE) {
        expenseActivityIds.add(transaction.getActivity().getId());
      }
    }
    ReportPolicyResolver.ReportPolicyBatchResolver batchResolver =
        expenseActivityIds.isEmpty()
            ? null
            : reportPolicyResolver.forPeriod(expenseActivityIds, from, to);

    for (FinancialTransaction transaction : rows) {
      if (transaction.getDirection() == TransactionDirection.INCOME) {
        incomeByActivity.merge(
            transaction.getActivity().getId(), transaction.getAmount(), BigDecimal::add);
        continue;
      }
      ReportPolicyResolution resolution =
          batchResolver.resolveNeutral(
              transaction.getActivity().getId(),
              transaction.getNeutralCategory(),
              transaction.getDate());
      if (!(resolution instanceof ReportPolicyResolution.Resolved resolved)) {
        throw new LedgerReportParityException(
            "Unified ledger report category has no unique effective mapping");
      }
      if (!transaction.getNeutralCategory().getId().equals(resolved.neutralCategory().getId())) {
        throw new LedgerReportParityException(
            "Unified ledger report category resolution returned a different neutral category");
      }
      CategoryKey key =
          new CategoryKey(
              transaction.getActivity().getId(), transaction.getNeutralCategory().getId());
      expensesByCategory.merge(key, transaction.getAmount(), BigDecimal::add);
    }
    return new LedgerReportData.ScheduleETotals(
        activityTotals(incomeByActivity), categoryTotals(expensesByCategory));
  }

  @Override
  @Transactional(readOnly = true)
  public LedgerReportData.TaxSummaryTotals taxSummary(LocalDate from, LocalDate to) {
    List<FinancialTransaction> rows = transactions(from, to);
    Map<CategoryKey, BigDecimal> incomeByCategory = new LinkedHashMap<>();
    Map<CategoryKey, BigDecimal> expensesByCategory = new LinkedHashMap<>();
    Set<Long> activityIds = new LinkedHashSet<>();
    for (FinancialTransaction transaction : rows) {
      activityIds.add(transaction.getActivity().getId());
    }
    ReportPolicyResolver.ReportPolicyBatchResolver batchResolver =
        activityIds.isEmpty() ? null : reportPolicyResolver.forPeriod(activityIds, from, to);

    for (FinancialTransaction transaction : rows) {
      ReportPolicyResolution resolution =
          batchResolver.resolveNeutral(
              transaction.getActivity().getId(),
              transaction.getNeutralCategory(),
              transaction.getDate());
      if (resolution instanceof ReportPolicyResolution.Missing missing
          && missing.component() == ReportPolicyResolution.Component.CATEGORY_REPORTING_MAPPING) {
        // Custom or cross-profile categories without a mapping for that activity's profile are
        // evaluated by ReportService rather than failing the entire period query.
      } else if (!(resolution instanceof ReportPolicyResolution.Resolved resolved)) {
        throw new LedgerReportParityException(
            "Unified ledger report category has no unique effective mapping");
      } else if (!transaction
          .getNeutralCategory()
          .getId()
          .equals(resolved.neutralCategory().getId())) {
        throw new LedgerReportParityException(
            "Unified ledger report category resolution returned a different neutral category");
      }
      CategoryKey key =
          new CategoryKey(
              transaction.getActivity().getId(), transaction.getNeutralCategory().getId());
      Map<CategoryKey, BigDecimal> destination =
          transaction.getDirection() == TransactionDirection.INCOME
              ? incomeByCategory
              : expensesByCategory;
      destination.merge(key, transaction.getAmount(), BigDecimal::add);
    }
    return new LedgerReportData.TaxSummaryTotals(
        categoryTotals(incomeByCategory), categoryTotals(expensesByCategory));
  }

  private List<FinancialTransaction> transactions(LocalDate from, LocalDate to) {
    return transactionRepository.findAllByDateBetweenAndDeletedAtIsNull(from, to, REPORT_ORDER);
  }

  private List<LedgerReportData.ActivityTotal> activityTotals(
      Map<Long, BigDecimal> totalsByActivity) {
    return totalsByActivity.entrySet().stream()
        .map(entry -> new LedgerReportData.ActivityTotal(entry.getKey(), entry.getValue()))
        .sorted(Comparator.comparing(LedgerReportData.ActivityTotal::activityId))
        .toList();
  }

  private List<LedgerReportData.ActivityCategoryTotal> categoryTotals(
      Map<CategoryKey, BigDecimal> totalsByCategory) {
    return totalsByCategory.entrySet().stream()
        .map(entry ->
            LedgerReportData.ActivityCategoryTotal.builder()
                .activityId(entry.getKey().activityId())
                .neutralCategoryId(entry.getKey().neutralCategoryId())
                .total(entry.getValue())
                .build())
        .sorted(
            Comparator.comparing(LedgerReportData.ActivityCategoryTotal::activityId)
                .thenComparing(LedgerReportData.ActivityCategoryTotal::neutralCategoryId))
        .toList();
  }

  private record CategoryKey(Long activityId, Long neutralCategoryId) {}
}
