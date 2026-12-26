package com.bookie.reporting.api;

import com.bookie.catalog.activity.api.FinancialActivityResponse;
import com.bookie.catalog.category.api.FinancialCategoryResponse;
import com.bookie.reporting.domain.ReportResults;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import lombok.Builder;

public final class ReportResponses {

  private ReportResponses() {}

  @Builder
  public record ActivityCashflowResponse(
      FinancialActivityResponse activity,
      BigDecimal income,
      BigDecimal expenses,
      BigDecimal netCashflow) {

    private static ActivityCashflowResponse from(ReportResults.ActivityCashflow result) {
      return ActivityCashflowResponse.builder()
          .activity(FinancialActivityResponse.from(result.activity()))
          .income(result.income())
          .expenses(result.expenses())
          .netCashflow(result.netCashflow())
          .build();
    }
  }

  @Builder
  public record CashflowSummaryResponse(
      LocalDate from,
      LocalDate to,
      BigDecimal totalIncome,
      BigDecimal totalExpenses,
      BigDecimal netCashflow,
      List<ActivityCashflowResponse> activities) {

    public CashflowSummaryResponse {
      activities = List.copyOf(activities);
    }

    public static CashflowSummaryResponse from(ReportResults.Cashflow result) {
      return CashflowSummaryResponse.builder()
          .from(result.from())
          .to(result.to())
          .totalIncome(result.totalIncome())
          .totalExpenses(result.totalExpenses())
          .netCashflow(result.netCashflow())
          .activities(result.activities().stream().map(ActivityCashflowResponse::from).toList())
          .build();
    }
  }

  public record CategoryTotalResponse(FinancialCategoryResponse category, BigDecimal total) {

    private static CategoryTotalResponse from(
        ReportResults.CategoryTotal result, String taxTreatment) {
      NeutralCategoryRef category =
          NeutralCategoryRef.from(result.category(), taxTreatment, result.reportLine());
      return new CategoryTotalResponse(category.response(), result.total());
    }

    private record NeutralCategoryRef(FinancialCategoryResponse response) {
      private static NeutralCategoryRef from(
          com.bookie.catalog.category.domain.NeutralCategory category,
          String taxTreatment,
          String reportLine) {
        return new NeutralCategoryRef(
            new FinancialCategoryResponse(
                category.getId(),
                category.getKey(),
                category.getLabel(),
                category.getDirection(),
                taxTreatment,
                reportLine,
                category.isActive(),
                category.isSystem()));
      }
    }
  }

  @Builder
  public record TaxSummaryActivityResponse(
      FinancialActivityResponse activity,
      BigDecimal totalIncome,
      BigDecimal totalExpenses,
      BigDecimal netIncome,
      List<CategoryTotalResponse> incomeCategories,
      List<CategoryTotalResponse> expenseCategories,
      @Schema(
              description =
                  "Totals whose category is not on this tax form, so no other amount includes them")
          List<CategoryTotalResponse> leftOutCategories) {

    public TaxSummaryActivityResponse {
      incomeCategories = List.copyOf(incomeCategories);
      expenseCategories = List.copyOf(expenseCategories);
      leftOutCategories = List.copyOf(leftOutCategories);
    }

    private static TaxSummaryActivityResponse from(
        ReportResults.TaxSummaryActivity result, String taxTreatment) {
      return TaxSummaryActivityResponse.builder()
          .activity(FinancialActivityResponse.from(result.activity()))
          .totalIncome(result.totalIncome())
          .totalExpenses(result.totalExpenses())
          .netIncome(result.netIncome())
          .incomeCategories(
              result.incomeCategories().stream()
                  .map(cat -> CategoryTotalResponse.from(cat, taxTreatment))
                  .toList())
          .expenseCategories(
              result.expenseCategories().stream()
                  .map(cat -> CategoryTotalResponse.from(cat, taxTreatment))
                  .toList())
          .leftOutCategories(
              result.leftOutCategories().stream()
                  .map(cat -> CategoryTotalResponse.from(cat, null))
                  .toList())
          .build();
    }
  }

  @Builder
  public record TaxSummaryReportResponse(
      String profile,
      int year,
      BigDecimal totalIncome,
      BigDecimal totalExpenses,
      BigDecimal netIncome,
      List<TaxSummaryActivityResponse> activities) {

    public TaxSummaryReportResponse {
      activities = List.copyOf(activities);
    }

    public static TaxSummaryReportResponse from(ReportResults.TaxSummary result) {
      String profileName = result.profile().name();
      return TaxSummaryReportResponse.builder()
          .profile(profileName)
          .year(result.year())
          .totalIncome(result.totalIncome())
          .totalExpenses(result.totalExpenses())
          .netIncome(result.netIncome())
          .activities(
              result.activities().stream()
                  .map(act -> TaxSummaryActivityResponse.from(act, profileName))
                  .toList())
          .build();
    }
  }
}
