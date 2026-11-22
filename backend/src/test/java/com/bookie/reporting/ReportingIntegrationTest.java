package com.bookie.reporting;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:transaction_controller;DB_CLOSE_DELAY=-1",
      "spring.jpa.hibernate.ddl-auto=validate",
      "spring.jpa.open-in-view=false",
      "bookie.auto-import.enabled=false",
      "bookie.intake.worker.enabled=false"
    })
@AutoConfigureMockMvc
@Transactional
class ReportingIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbc;

  @Test
  void aggregatesScheduleCAndW2FromSeededFlywayMappingsExcludingDeletedAndOutOfYearRows()
      throws Exception {
    Long ownerId =
        jdbc.queryForObject(
            "SELECT id FROM household_members ORDER BY id FETCH FIRST 1 ROW ONLY", Long.class);
    Long scheduleCProfileId =
        jdbc.queryForObject(
            "SELECT id FROM reporting_profiles WHERE profile_key = 'SCHEDULE_C'", Long.class);
    Long w2ProfileId =
        jdbc.queryForObject(
            "SELECT id FROM reporting_profiles WHERE profile_key = 'W2'", Long.class);

    jdbc.update(
        """
        INSERT INTO financial_activities
            (name, activity_type, tax_treatment, owner_id, active)
        VALUES ('Design Studio', 'SELF_EMPLOYMENT', 'SCHEDULE_C', ?, TRUE)
        """,
        ownerId);
    Long scheduleCActivityId =
        jdbc.queryForObject(
            "SELECT id FROM financial_activities WHERE name = 'Design Studio'", Long.class);
    jdbc.update(
        """
        INSERT INTO activity_reporting_profile_assignments
            (activity_id, reporting_profile_id, effective_from, effective_to)
        VALUES (?, ?, DATE '0001-01-01', NULL)
        """,
        scheduleCActivityId,
        scheduleCProfileId);

    jdbc.update(
        """
        INSERT INTO financial_activities
            (name, activity_type, tax_treatment, owner_id, active)
        VALUES ('Day Job', 'EMPLOYMENT', 'W2', ?, TRUE)
        """,
        ownerId);
    Long w2ActivityId =
        jdbc.queryForObject(
            "SELECT id FROM financial_activities WHERE name = 'Day Job'", Long.class);
    jdbc.update(
        """
        INSERT INTO activity_reporting_profile_assignments
            (activity_id, reporting_profile_id, effective_from, effective_to)
        VALUES (?, ?, DATE '0001-01-01', NULL)
        """,
        w2ActivityId,
        w2ProfileId);

    Long serviceIncomeCatId =
        jdbc.queryForObject(
            "SELECT id FROM neutral_categories WHERE category_key = 'SERVICE_INCOME'", Long.class);
    Long contractLaborCatId =
        jdbc.queryForObject(
            "SELECT id FROM neutral_categories WHERE category_key = 'SCHEDULE_C_CONTRACT_LABOR'",
            Long.class);
    Long wagesCatId =
        jdbc.queryForObject(
            "SELECT id FROM neutral_categories WHERE category_key = 'WAGES'", Long.class);
    Long educatorCatId =
        jdbc.queryForObject(
            "SELECT id FROM neutral_categories WHERE category_key = 'EDUCATOR_EXPENSE'",
            Long.class);

    jdbc.update(
        """
        INSERT INTO financial_transactions
            (amount, direction, transaction_date, description, activity_id, neutral_category_id, created_at, updated_at, version, deleted_at)
        VALUES
            (4000.00, 'INCOME', DATE '2026-06-15', 'Client retainer', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, NULL),
            (750.00, 'EXPENSE', DATE '2026-12-31', 'Freelance subcontractor', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, NULL),
            (999.00, 'EXPENSE', DATE '2026-07-01', 'Tombstoned row', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, CURRENT_TIMESTAMP),
            (500.00, 'INCOME', DATE '2025-12-31', 'Prior year invoice', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, NULL),
            (8500.00, 'INCOME', DATE '2026-01-01', 'January paycheck', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, NULL),
            (250.00, 'EXPENSE', DATE '2026-09-01', 'Classroom books', ?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0, NULL)
        """,
        scheduleCActivityId,
        serviceIncomeCatId,
        scheduleCActivityId,
        contractLaborCatId,
        scheduleCActivityId,
        contractLaborCatId,
        scheduleCActivityId,
        serviceIncomeCatId,
        w2ActivityId,
        wagesCatId,
        w2ActivityId,
        educatorCatId);

    mockMvc
        .perform(get("/api/reports/tax-summary?profile=SCHEDULE_C&year=2026"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.profile").value("SCHEDULE_C"))
        .andExpect(jsonPath("$.totalIncome").value(4000.0))
        .andExpect(jsonPath("$.totalExpenses").value(750.0))
        .andExpect(jsonPath("$.netIncome").value(3250.0))
        .andExpect(
            jsonPath("$.activities[0].incomeCategories[0].category.taxLine")
                .value("Part I, Line 1"))
        .andExpect(
            jsonPath("$.activities[0].expenseCategories[0].category.taxLine").value("Line 11"));

    mockMvc
        .perform(get("/api/reports/tax-summary?profile=W2&year=2026"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.profile").value("W2"))
        .andExpect(jsonPath("$.totalIncome").value(8500.0))
        .andExpect(jsonPath("$.totalExpenses").value(250.0))
        .andExpect(jsonPath("$.netIncome").value(8250.0))
        .andExpect(
            jsonPath("$.activities[0].incomeCategories[0].category.taxLine")
                .value("Form W-2, Box 1"))
        .andExpect(
            jsonPath("$.activities[0].expenseCategories[0].category.taxLine")
                .value("Schedule 1 educator expense"));
  }
}
