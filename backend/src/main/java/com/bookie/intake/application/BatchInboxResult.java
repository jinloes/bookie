package com.bookie.intake.application;

import java.util.List;
import lombok.Builder;
import org.apache.commons.collections4.CollectionUtils;

@Builder
public record BatchInboxResult(List<Long> succeededIds, List<ItemFailure> failures) {

  public BatchInboxResult {
    succeededIds = List.copyOf(CollectionUtils.emptyIfNull(succeededIds));
    failures = List.copyOf(CollectionUtils.emptyIfNull(failures));
  }

  public record SaveEntry(Long id, SaveInboxItemCommand command) {}

  public record ItemFailure(Long id, String message) {}
}
