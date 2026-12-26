package com.bookie.ledger.infrastructure;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.ledger.application.LedgerReportData;
import com.bookie.ledger.application.LedgerReportQuery;
import com.bookie.ledger.domain.FinancialTransaction;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component("unifiedLedgerReportQuery")
@RequiredArgsConstructor
class UnifiedLedgerReportQuery implements LedgerReportQuery {

  private static final Sort REPORT_ORDER = Sort.by(Sort.Order.asc("date"), Sort.Order.asc("id"));

  private final FinancialTransactionRepository transactionRepository;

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
  public LedgerReportData.TaxSummaryTotals taxSummary(LocalDate from, LocalDate to) {
    Map<CategoryKey, BigDecimal> incomeByCategory = new LinkedHashMap<>();
    Map<CategoryKey, BigDecimal> expensesByCategory = new LinkedHashMap<>();
    for (FinancialTransaction transaction : transactions(from, to)) {
      Map<CategoryKey, BigDecimal> destination =
          transaction.getDirection() == TransactionDirection.INCOME
              ? incomeByCategory
              : expensesByCategory;
      destination.merge(
          new CategoryKey(
              transaction.getActivity().getId(), transaction.getNeutralCategory().getId()),
          transaction.getAmount(),
          BigDecimal::add);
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
