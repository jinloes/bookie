package com.bookie.intake.extraction;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.classification.application.ClassificationHistory;
import com.bookie.catalog.classification.application.HistoryHint;
import com.bookie.catalog.financialcategory.application.FinancialCategoryService;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resolves intake classifications from explicit context and confirmed history. The model never
 * chooses an owner, activity, or tax treatment; those values always come from a stored activity.
 */
@Service
@RequiredArgsConstructor
public class AutomatedIntakeClassificationService {

  private final ActivityCatalog activityCatalog;
  private final FinancialCategoryService financialCategoryService;
  private final ClassificationHistory classificationHistory;

  public Resolution resolve(
      TransactionDirection direction,
      Long configuredActivityId,
      String suggestedPropertyName,
      List<String> keywords) {
    boolean ambiguous = false;
    FinancialActivity activity;

    if (configuredActivityId != null) {
      activity = activityCatalog.findActiveById(configuredActivityId);
    } else {
      List<String> activityCandidates =
          distinctValues(classificationHistory.getActivityHints(keywords));
      if (activityCandidates.size() == 1) {
        activity = findActiveActivityByName(activityCandidates.get(0));
      } else if (activityCandidates.isEmpty() && StringUtils.isNotBlank(suggestedPropertyName)) {
        activity = activityCatalog.resolveForSuggestedProperty(suggestedPropertyName);
      } else {
        activity = activityCatalog.getNeedsClassification();
        ambiguous = true;
      }
    }

    if (ActivityCatalog.NEEDS_CLASSIFICATION_KEY.equals(activity.getSystemKey())) {
      ambiguous = true;
    }

    List<String> categoryCandidates =
        distinctValues(
            classificationHistory.getFinancialCategoryHints(activity.getId(), direction, keywords));

    NeutralCategory category;
    if (categoryCandidates.size() == 1) {
      try {
        category =
            financialCategoryService.resolve(null, categoryCandidates.get(0), direction, activity);
      } catch (ResponseStatusException staleHistory) {
        category = financialCategoryService.defaultFor(activity, direction);
        ambiguous = true;
      }
    } else {
      category = financialCategoryService.defaultFor(activity, direction);
      ambiguous = true;
    }

    return new Resolution(activity, category, ambiguous);
  }

  public Resolution resolveFromFreeform(TransactionDirection direction, String userMessage) {
    String normalized = StringUtils.defaultString(userMessage).toLowerCase(Locale.ROOT);
    List<FinancialActivity> matches =
        activityCatalog.findAll().stream()
            .filter(FinancialActivity::isActive)
            .filter(activity -> activity.getOwner() != null && activity.getOwner().isActive())
            .filter(activity -> StringUtils.isNotBlank(activity.getName()))
            .filter(activity -> normalized.contains(activity.getName().toLowerCase(Locale.ROOT)))
            .toList();
    Long configuredActivityId = matches.size() == 1 ? matches.get(0).getId() : null;
    return resolve(direction, configuredActivityId, null, List.of());
  }

  private FinancialActivity findActiveActivityByName(String name) {
    return activityCatalog.findAll().stream()
        .filter(FinancialActivity::isActive)
        .filter(activity -> activity.getOwner() != null && activity.getOwner().isActive())
        .filter(activity -> activity.getName().equalsIgnoreCase(name))
        .findFirst()
        .orElseGet(activityCatalog::getNeedsClassification);
  }

  private List<String> distinctValues(List<HistoryHint> hints) {
    Set<String> values = new LinkedHashSet<>();
    for (HistoryHint hint : hints) {
      if (hint != null && StringUtils.isNotBlank(hint.value())) {
        values.add(hint.value());
      }
    }
    return List.copyOf(values);
  }

  public record Resolution(
      FinancialActivity activity, NeutralCategory category, boolean classificationAmbiguous) {}
}
