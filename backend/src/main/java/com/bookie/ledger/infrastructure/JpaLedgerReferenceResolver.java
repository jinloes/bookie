package com.bookie.ledger.infrastructure;

import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import com.bookie.ledger.application.LedgerReferenceResolver;
import com.bookie.ledger.application.ResolvedTransactionReferences;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequiredArgsConstructor
class JpaLedgerReferenceResolver implements LedgerReferenceResolver {

  private final EntityManager entityManager;
  private final JdbcTemplate jdbcTemplate;
  private final ReportPolicyResolver reportPolicyResolver;

  @Override
  public ResolvedTransactionReferences resolve(
      Long activityId, Long neutralCategoryId, Long counterpartyId) {
    FinancialActivity activity = requiredActivity(activityId);
    NeutralCategory neutralCategory = entityManager.find(NeutralCategory.class, neutralCategoryId);
    if (neutralCategory == null) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Neutral category is missing: " + neutralCategoryId);
    }
    if (!reportPolicyResolver.policyFor(activity.getTaxTreatment()).includes(neutralCategory)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Category does not match the selected activity's tax treatment");
    }
    if (counterpartyId != null && !counterpartyExists(counterpartyId)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Counterparty is missing: " + counterpartyId);
    }
    return new ResolvedTransactionReferences(activity, neutralCategory, counterpartyId);
  }

  @Override
  public ResolvedTransactionReferences resolveReassignment(
      Long activityId, Long neutralCategoryId) {
    FinancialActivity activity = requiredActivity(activityId);
    NeutralCategory neutralCategory = entityManager.find(NeutralCategory.class, neutralCategoryId);
    if (neutralCategory == null) {
      throw new IllegalStateException("Neutral category is missing: " + neutralCategoryId);
    }
    return new ResolvedTransactionReferences(activity, neutralCategory, null);
  }

  private boolean counterpartyExists(Long counterpartyId) {
    Long matches =
        jdbcTemplate.queryForObject(
            "SELECT COUNT(*) FROM counterparties WHERE id = ?", Long.class, counterpartyId);
    return matches != null && matches > 0;
  }

  private FinancialActivity requiredActivity(Long activityId) {
    FinancialActivity activity = entityManager.find(FinancialActivity.class, activityId);
    if (activity == null || !activity.isActive()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Financial activity is missing or inactive: " + activityId);
    }
    return activity;
  }
}
