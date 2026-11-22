package com.bookie.reporting.api;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bookie.catalog.activity.domain.ActivityType;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.household.domain.HouseholdMember;
import com.bookie.reporting.application.ReportService;
import com.bookie.reporting.domain.ReportResults;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ReportController.class)
class ReportControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private ReportService reportService;

  @Nested
  class Cashflow {

    @Test
    void preservesTheExistingPayloadAndFilters() throws Exception {
      when(reportService.cashflow(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 4L, 10L))
          .thenReturn(
              ReportResults.Cashflow.builder()
                  .from(LocalDate.of(2026, 1, 1))
                  .to(LocalDate.of(2026, 12, 31))
                  .totalIncome(new BigDecimal("3000.00"))
                  .totalExpenses(new BigDecimal("2700.00"))
                  .netCashflow(new BigDecimal("300.00"))
                  .activities(List.of())
                  .build());

      mockMvc
          .perform(
              get("/api/reports/cashflow?from=2026-01-01&to=2026-12-31&ownerId=4&activityId=10"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.totalIncome").value(3000.0))
          .andExpect(jsonPath("$.totalExpenses").value(2700.0))
          .andExpect(jsonPath("$.netCashflow").value(300.0))
          .andExpect(jsonPath("$.activities").isArray());
    }
  }

  @Nested
  class ScheduleE {

    @Test
    void usesTheResolvedReportLineWithoutChangingThePayloadShape() throws Exception {
      HouseholdMember owner = HouseholdMember.builder().id(1L).name("Alex").active(true).build();
      FinancialActivity activity =
          FinancialActivity.builder()
              .id(10L)
              .name("Oak Street")
              .activityType(ActivityType.RENTAL)
              .taxTreatment(TaxTreatment.SCHEDULE_E)
              .owner(owner)
              .active(true)
              .build();
      NeutralCategory category =
          NeutralCategory.builder()
              .id(20L)
              .key("REPAIRS")
              .label("Repairs")
              .direction(TransactionDirection.EXPENSE)
              .active(true)
              .system(true)
              .build();
      ReportResults.CategoryTotal categoryTotal =
          ReportResults.CategoryTotal.builder()
              .category(category)
              .reportLine("14")
              .total(new BigDecimal("25.00"))
              .build();
      ReportResults.ScheduleEActivity activityTotal =
          ReportResults.ScheduleEActivity.builder()
              .activity(activity)
              .rentalIncome(new BigDecimal("100.00"))
              .expenses(new BigDecimal("25.00"))
              .netIncome(new BigDecimal("75.00"))
              .categories(List.of(categoryTotal))
              .build();
      when(reportService.scheduleE(2026, 1L, 10L))
          .thenReturn(
              ReportResults.ScheduleE.builder()
                  .year(2026)
                  .rentalIncome(new BigDecimal("100.00"))
                  .expenses(new BigDecimal("25.00"))
                  .netIncome(new BigDecimal("75.00"))
                  .activities(List.of(activityTotal))
                  .build());

      mockMvc
          .perform(get("/api/reports/schedule-e?year=2026&ownerId=1&activityId=10"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.year").value(2026))
          .andExpect(jsonPath("$.activities[0].activity.name").value("Oak Street"))
          .andExpect(jsonPath("$.activities[0].categories[0].category.taxLine").value("14"))
          .andExpect(jsonPath("$.netIncome").value(75.0));
    }
  }

  @Nested
  class TaxSummary {

    @Test
    void stampsRequestedTaxProfileOnIncomeAndExpenseCategoryResponses() throws Exception {
      HouseholdMember owner = HouseholdMember.builder().id(1L).name("Alex").active(true).build();
      FinancialActivity activity =
          FinancialActivity.builder()
              .id(11L)
              .name("Consulting")
              .activityType(ActivityType.SELF_EMPLOYMENT)
              .taxTreatment(TaxTreatment.SCHEDULE_C)
              .owner(owner)
              .active(true)
              .build();
      NeutralCategory incomeCat =
          NeutralCategory.builder()
              .id(30L)
              .key("SERVICE_INCOME")
              .label("Service Income")
              .direction(TransactionDirection.INCOME)
              .active(true)
              .system(true)
              .build();
      NeutralCategory expenseCat =
          NeutralCategory.builder()
              .id(31L)
              .key("SUPPLIES")
              .label("Supplies")
              .direction(TransactionDirection.EXPENSE)
              .active(true)
              .system(true)
              .build();
      when(reportService.taxSummary(
              com.bookie.catalog.reportpolicy.domain.ReportingProfileKey.SCHEDULE_C, 2026, 1L, 11L))
          .thenReturn(
              ReportResults.TaxSummary.builder()
                  .profile(com.bookie.catalog.reportpolicy.domain.ReportingProfileKey.SCHEDULE_C)
                  .year(2026)
                  .totalIncome(new BigDecimal("1000.00"))
                  .totalExpenses(new BigDecimal("150.00"))
                  .netIncome(new BigDecimal("850.00"))
                  .activities(
                      List.of(
                          ReportResults.TaxSummaryActivity.builder()
                              .activity(activity)
                              .totalIncome(new BigDecimal("1000.00"))
                              .totalExpenses(new BigDecimal("150.00"))
                              .netIncome(new BigDecimal("850.00"))
                              .incomeCategories(
                                  List.of(
                                      ReportResults.CategoryTotal.builder()
                                          .category(incomeCat)
                                          .reportLine("Part I, Line 1")
                                          .total(new BigDecimal("1000.00"))
                                          .build()))
                              .expenseCategories(
                                  List.of(
                                      ReportResults.CategoryTotal.builder()
                                          .category(expenseCat)
                                          .reportLine("Line 22")
                                          .total(new BigDecimal("150.00"))
                                          .build()))
                              .build()))
                  .build());

      mockMvc
          .perform(
              get("/api/reports/tax-summary?profile=SCHEDULE_C&year=2026&ownerId=1&activityId=11"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.profile").value("SCHEDULE_C"))
          .andExpect(
              jsonPath("$.activities[0].incomeCategories[0].category.taxTreatment")
                  .value("SCHEDULE_C"))
          .andExpect(
              jsonPath("$.activities[0].incomeCategories[0].category.taxLine")
                  .value("Part I, Line 1"))
          .andExpect(
              jsonPath("$.activities[0].expenseCategories[0].category.taxLine").value("Line 22"));
    }
  }
}
