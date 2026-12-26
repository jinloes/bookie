package com.bookie.catalog.financialcategory.application;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.reportpolicy.application.ReportPolicy;
import com.bookie.catalog.reportpolicy.application.ReportPolicyParityException;
import com.bookie.catalog.reportpolicy.application.ReportPolicyResolver;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
@RequiredArgsConstructor
public class FinancialCategoryService {

  public record CompatibleCategory(
      NeutralCategory category, String taxTreatment, String reportLine) {}

  private final CategoryCatalog categoryCatalog;
  private final ActivityCatalog activityCatalog;
  private final ReportPolicyResolver reportPolicyResolver;

  public List<CompatibleCategory> findCompatible(TransactionDirection direction, Long activityId) {
    List<NeutralCategory> activeCategories =
        filterByDirection(categoryCatalog.findAllActive(), direction);
    if (activityId == null) {
      return activeCategories.stream()
          .map(category -> new CompatibleCategory(category, null, null))
          .toList();
    }

    ReportPolicy policy = policyOf(activityCatalog.findActiveById(activityId));
    return activeCategories.stream()
        .filter(policy::includes)
        .map(category ->
            new CompatibleCategory(
                category, policy.treatment().name(), policy.reportLine(category)))
        .toList();
  }

  public NeutralCategory findById(Long id) {
    return categoryCatalog
        .findById(id)
        .orElseThrow(() ->
            new ResponseStatusException(
                HttpStatus.NOT_FOUND, "Financial category not found: " + id));
  }

  public NeutralCategory resolve(
      Long neutralCategoryId,
      String categoryKey,
      TransactionDirection direction,
      FinancialActivity activity) {
    NeutralCategory category;
    if (neutralCategoryId != null) {
      category = findById(neutralCategoryId);
    } else if (categoryKey != null && !categoryKey.isBlank()) {
      category =
          categoryCatalog
              .findByKey(categoryKey)
              .orElseThrow(() ->
                  new ResponseStatusException(
                      HttpStatus.BAD_REQUEST, "Unknown financial category: " + categoryKey));
    } else {
      return defaultFor(activity, direction);
    }

    validateBasicCompatibility(category, direction);
    if (!policyOf(activity).includes(category)) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Category does not match the selected activity's tax treatment");
    }
    return category;
  }

  public NeutralCategory defaultFor(FinancialActivity activity, TransactionDirection direction) {
    String key =
        switch (activity.getTaxTreatment()) {
          case SCHEDULE_E ->
              direction == TransactionDirection.INCOME ? "RENTAL_INCOME" : "OTHER_EXPENSE";
          case SCHEDULE_C ->
              direction == TransactionDirection.INCOME ? "SERVICE_INCOME" : "OTHER_EXPENSE";
          case W2 ->
              direction == TransactionDirection.INCOME ? "WAGES" : "EMPLOYMENT_OTHER_EXPENSE";
          case NONE -> direction == TransactionDirection.INCOME ? "OTHER_INCOME" : "OTHER_EXPENSE";
        };
    NeutralCategory category =
        categoryCatalog
            .findByKey(key)
            .orElseThrow(
                () -> new IllegalStateException("Required neutral category is missing: " + key));
    if (!policyOf(activity).includes(category)) {
      throw new ReportPolicyParityException(
          "Default category " + key + " is not in the rules for " + activity.getTaxTreatment());
    }
    return category;
  }

  private ReportPolicy policyOf(FinancialActivity activity) {
    return reportPolicyResolver.policyFor(activity.getTaxTreatment());
  }

  private List<NeutralCategory> filterByDirection(
      List<NeutralCategory> categories, TransactionDirection direction) {
    if (direction == null) {
      return categories;
    }
    return categories.stream().filter(category -> category.getDirection() == direction).toList();
  }

  private void validateBasicCompatibility(
      NeutralCategory category, TransactionDirection direction) {
    if (!category.isActive()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Financial category is inactive: " + category.getId());
    }
    if (category.getDirection() != direction) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Category direction does not match the transaction");
    }
  }
}
