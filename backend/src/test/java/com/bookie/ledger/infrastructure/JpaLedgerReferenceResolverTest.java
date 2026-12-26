package com.bookie.ledger.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.reportpolicy.application.ReportPolicy;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import com.bookie.config.ClockConfiguration;
import com.bookie.ledger.application.ResolvedTransactionReferences;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jpa.test.autoconfigure.TestEntityManager;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Import(ClockConfiguration.class)
class JpaLedgerReferenceResolverTest {

  @Autowired private TestEntityManager entityManager;
  @Autowired private JdbcTemplate jdbcTemplate;

  private JpaLedgerReferenceResolver resolver;
  private long activityId;
  private long otherIncomeId;
  private long wagesId;

  @BeforeEach
  void setUp() {
    activityId = id("financial_activities", "system_key", "NEEDS_CLASSIFICATION");
    otherIncomeId = id("neutral_categories", "category_key", "OTHER_INCOME");
    wagesId = id("neutral_categories", "category_key", "WAGES");
    ReportPolicyResolver reportPolicyResolver = mock(ReportPolicyResolver.class);
    when(reportPolicyResolver.policyFor(TaxTreatment.NONE))
        .thenReturn(new ReportPolicy(TaxTreatment.NONE, Map.of(otherIncomeId, "")));
    resolver =
        new JpaLedgerReferenceResolver(
            entityManager.getEntityManager(), jdbcTemplate, reportPolicyResolver);
  }

  private long id(String table, String column, String value) {
    return jdbcTemplate.queryForObject(
        "SELECT id FROM %s WHERE %s = ?".formatted(table, column), Long.class, value);
  }

  private void assertRejected(Long activity, Long category, Long counterparty, String reason) {
    assertThatThrownBy(() -> resolver.resolve(activity, category, counterparty))
        .isInstanceOfSatisfying(
            ResponseStatusException.class,
            e -> {
              assertThat(e.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
              assertThat(e.getReason()).contains(reason);
            });
  }

  @Nested
  class Resolve {

    @Test
    void acceptsACategoryOfTheActivitysTreatment() {
      ResolvedTransactionReferences references = resolver.resolve(activityId, otherIncomeId, null);

      assertThat(references.activity().getId()).isEqualTo(activityId);
      assertThat(references.neutralCategory().getId()).isEqualTo(otherIncomeId);
    }

    @Test
    void rejectsACategoryOfAnotherTreatment() {
      assertRejected(activityId, wagesId, null, "does not match the selected activity's tax");
    }

    @Test
    void rejectsMissingReferences() {
      assertRejected(-1L, otherIncomeId, null, "activity is missing");
      assertRejected(activityId, -1L, null, "category is missing");
      assertRejected(activityId, otherIncomeId, -1L, "Counterparty is missing");
    }
  }
}
