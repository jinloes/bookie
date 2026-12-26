package com.bookie.catalog.reportpolicy.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.reportpolicy.application.ReportPolicy;
import com.bookie.catalog.reportpolicy.application.ReportPolicyParityException;
import com.bookie.config.ClockConfiguration;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import({ClockConfiguration.class, JpaReportPolicyResolver.class})
class JpaReportPolicyResolverTest {

  @Autowired private JpaReportPolicyResolver resolver;
  @Autowired private JdbcTemplate jdbc;

  private NeutralCategory category(String key) {
    Long id =
        jdbc.queryForObject(
            "SELECT id FROM neutral_categories WHERE category_key = ?", Long.class, key);
    return NeutralCategory.builder().id(id).key(key).build();
  }

  @Nested
  class PolicyFor {

    @Test
    void includesOnlyTheCategoriesOfTheTreatmentWithTheirLines() {
      ReportPolicy scheduleC = resolver.policyFor(TaxTreatment.SCHEDULE_C);

      assertThat(scheduleC.treatment()).isEqualTo(TaxTreatment.SCHEDULE_C);
      assertThat(scheduleC.includes(category("SUPPLIES"))).isTrue();
      assertThat(scheduleC.reportLine(category("SUPPLIES"))).isEqualTo("Line 22");
      assertThat(scheduleC.includes(category("WAGES"))).isFalse();
      assertThat(scheduleC.reportLine(category("WAGES"))).isNull();
    }

    @Test
    void includesCategoriesWithoutALine() {
      ReportPolicy none = resolver.policyFor(TaxTreatment.NONE);

      assertThat(none.includes(category("OTHER_INCOME"))).isTrue();
      assertThat(none.reportLine(category("OTHER_INCOME"))).isNull();
    }

    @Test
    void ignoresInactiveMappings() {
      jdbc.update(
          "UPDATE category_reporting_mappings SET active = FALSE WHERE neutral_category_id = ?",
          category("SUPPLIES").getId());

      assertThat(resolver.policyFor(TaxTreatment.SCHEDULE_C).includes(category("SUPPLIES")))
          .isFalse();
    }

    @Test
    void failsWhenATreatmentHasNoRules() {
      jdbc.update("UPDATE reporting_profiles SET active = FALSE WHERE profile_key = 'W2'");

      assertThatThrownBy(() -> resolver.policyFor(TaxTreatment.W2))
          .isInstanceOf(ReportPolicyParityException.class)
          .hasMessageContaining("W2");
    }
  }
}
