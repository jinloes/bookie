package com.bookie.reporting.domain;

import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.domain.NeutralCategory;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.Builder;

public final class ReportResults {

  private ReportResults() {}

  @Builder
  public record ActivityCashflow(
      FinancialActivity activity, BigDecimal income, BigDecimal expenses, BigDecimal netCashflow) {}

  @Builder
  public record Cashflow(
      LocalDate from,
      LocalDate to,
      BigDecimal totalIncome,
      BigDecimal totalExpenses,
      BigDecimal netCashflow,
      List<ActivityCashflow> activities) {

    public Cashflow {
      activities = List.copyOf(activities);
    }
  }

  @Builder
  public record CategoryTotal(NeutralCategory category, String reportLine, BigDecimal total) {}

  /**
   * One activity's totals on a tax form.
   *
   * @param leftOutCategories totals of transactions whose category is not on the form, so they are
   *     in none of the other amounts; this happens after the activity's tax treatment changes
   */
  @Builder
  public record TaxSummaryActivity(
      FinancialActivity activity,
      BigDecimal totalIncome,
      BigDecimal totalExpenses,
      BigDecimal netIncome,
      List<CategoryTotal> incomeCategories,
      List<CategoryTotal> expenseCategories,
      List<CategoryTotal> leftOutCategories) {

    public TaxSummaryActivity {
      incomeCategories = List.copyOf(incomeCategories);
      expenseCategories = List.copyOf(expenseCategories);
      leftOutCategories = List.copyOf(leftOutCategories);
    }
  }

  @Builder
  public record TaxSummary(
      TaxTreatment profile,
      int year,
      BigDecimal totalIncome,
      BigDecimal totalExpenses,
      BigDecimal netIncome,
      List<TaxSummaryActivity> activities) {

    public TaxSummary {
      activities = List.copyOf(activities);
    }
  }
}
