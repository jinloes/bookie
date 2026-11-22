package com.bookie.catalog.classification.application;

import com.bookie.catalog.category.domain.TransactionDirection;
import lombok.Builder;

@Builder
public record ActivityKeywordHistory(
    Long id,
    String keyword,
    Long activityId,
    String activityName,
    Long categoryId,
    String categoryKey,
    String categoryLabel,
    TransactionDirection categoryDirection,
    int occurrences,
    Long version) {}
