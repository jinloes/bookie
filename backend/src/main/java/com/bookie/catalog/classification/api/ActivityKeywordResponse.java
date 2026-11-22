package com.bookie.catalog.classification.api;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.classification.application.ActivityKeywordHistory;
import io.swagger.v3.oas.annotations.media.Schema;

@Schema(name = "EmailKeywordClassificationHistory")
public record ActivityKeywordResponse(
    Long id,
    String keyword,
    ActivityKeywordRefResponse activity,
    CategoryKeywordRefResponse category,
    int occurrences,
    Long version) {

  public record ActivityKeywordRefResponse(Long id, String name) {}

  public record CategoryKeywordRefResponse(
      Long id, String key, String label, TransactionDirection direction) {}

  public static ActivityKeywordResponse from(ActivityKeywordHistory history) {
    ActivityKeywordRefResponse activity =
        history.activityId() == null
            ? null
            : new ActivityKeywordRefResponse(history.activityId(), history.activityName());
    CategoryKeywordRefResponse category =
        history.categoryId() == null
            ? null
            : new CategoryKeywordRefResponse(
                history.categoryId(),
                history.categoryKey(),
                history.categoryLabel(),
                history.categoryDirection());
    return new ActivityKeywordResponse(
        history.id(),
        history.keyword(),
        activity,
        category,
        history.occurrences(),
        history.version());
  }
}
