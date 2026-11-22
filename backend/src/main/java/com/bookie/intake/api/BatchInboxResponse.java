package com.bookie.intake.api;

import com.bookie.intake.application.BatchInboxResult;
import java.util.List;

public record BatchInboxResponse(List<Long> succeededIds, List<BatchItemFailureResponse> failures) {

  public record BatchItemFailureResponse(Long id, String message) {}

  static BatchInboxResponse from(BatchInboxResult result) {
    return new BatchInboxResponse(
        result.succeededIds(),
        result.failures().stream()
            .map(f -> new BatchItemFailureResponse(f.id(), f.message()))
            .toList());
  }
}
