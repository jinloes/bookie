package com.bookie.ledger.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.ledger.application.LedgerReportData;
import com.bookie.ledger.domain.FinancialTransaction;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Sort;

@ExtendWith(MockitoExtension.class)
class UnifiedLedgerReportQueryTest {

  private static final LocalDate FROM = LocalDate.of(2026, 1, 1);
  private static final LocalDate TO = LocalDate.of(2026, 12, 31);

  @Mock private FinancialTransactionRepository transactionRepository;

  private UnifiedLedgerReportQuery query;
  private FinancialActivity activity;
  private NeutralCategory incomeCategory;
  private NeutralCategory expenseCategory;

  @BeforeEach
  void setUp() {
    query = new UnifiedLedgerReportQuery(transactionRepository);
    activity = FinancialActivity.builder().id(10L).build();
    incomeCategory =
        NeutralCategory.builder()
            .id(20L)
            .direction(TransactionDirection.INCOME)
            .active(true)
            .build();
    expenseCategory =
        NeutralCategory.builder()
            .id(21L)
            .direction(TransactionDirection.EXPENSE)
            .active(true)
            .build();
  }

  @Nested
  class Cashflow {

    @Test
    void aggregatesUnifiedAmountsByDirectionAndActivity() {
      when(transactionRepository.findAllByDateBetweenAndDeletedAtIsNull(
              eq(FROM), eq(TO), any(Sort.class)))
          .thenReturn(
              List.of(
                  transaction(1L, TransactionDirection.INCOME, incomeCategory, "10.10"),
                  transaction(2L, TransactionDirection.INCOME, incomeCategory, "2.20"),
                  transaction(3L, TransactionDirection.EXPENSE, expenseCategory, "4.05")));

      LedgerReportData.CashflowTotals result = query.cashflow(FROM, TO);

      assertThat(result.incomeTotals())
          .containsExactly(new LedgerReportData.ActivityTotal(10L, new BigDecimal("12.30")));
      assertThat(result.expenseTotals())
          .containsExactly(new LedgerReportData.ActivityTotal(10L, new BigDecimal("4.05")));
    }
  }

  @Nested
  class TaxSummary {

    @Test
    void addsUpBothDirectionsByActivityAndCategory() {
      FinancialTransaction income =
          transaction(1L, TransactionDirection.INCOME, incomeCategory, "500.00");
      FinancialTransaction expense =
          transaction(2L, TransactionDirection.EXPENSE, expenseCategory, "120.50");
      NeutralCategory unmappedCustom =
          NeutralCategory.builder()
              .id(99L)
              .direction(TransactionDirection.EXPENSE)
              .active(true)
              .build();
      FinancialTransaction customRow =
          transaction(3L, TransactionDirection.EXPENSE, unmappedCustom, "15.00");
      when(transactionRepository.findAllByDateBetweenAndDeletedAtIsNull(
              eq(FROM), eq(TO), any(Sort.class)))
          .thenReturn(List.of(income, expense, customRow));

      LedgerReportData.TaxSummaryTotals result = query.taxSummary(FROM, TO);

      assertThat(result.incomeTotals())
          .containsExactly(
              LedgerReportData.ActivityCategoryTotal.builder()
                  .activityId(10L)
                  .neutralCategoryId(20L)
                  .total(new BigDecimal("500.00"))
                  .build());
      assertThat(result.expenseTotals())
          .containsExactly(
              LedgerReportData.ActivityCategoryTotal.builder()
                  .activityId(10L)
                  .neutralCategoryId(21L)
                  .total(new BigDecimal("120.50"))
                  .build(),
              LedgerReportData.ActivityCategoryTotal.builder()
                  .activityId(10L)
                  .neutralCategoryId(99L)
                  .total(new BigDecimal("15.00"))
                  .build());
    }
  }

  private FinancialTransaction transaction(
      Long id, TransactionDirection direction, NeutralCategory neutralCategory, String amount) {
    return FinancialTransaction.builder()
        .id(id)
        .activity(activity)
        .direction(direction)
        .neutralCategory(neutralCategory)
        .date(LocalDate.of(2026, 6, Math.toIntExact(id)))
        .amount(new BigDecimal(amount))
        .build();
  }
}
