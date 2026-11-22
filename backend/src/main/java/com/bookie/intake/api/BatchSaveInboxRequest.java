package com.bookie.intake.api;

import com.bookie.intake.application.BatchInboxResult;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Optional;

public record BatchSaveInboxRequest(@NotEmpty @Size(max = 100) List<BatchSaveItemRequest> items) {

  public record BatchSaveItemRequest(Long id, SaveInboxItemRequest request) {}

  List<BatchInboxResult.SaveEntry> toEntries() {
    return items.stream()
        .map(item ->
            new BatchInboxResult.SaveEntry(
                Optional.ofNullable(item).map(BatchSaveItemRequest::id).orElse(null),
                Optional.ofNullable(item)
                    .map(BatchSaveItemRequest::request)
                    .map(SaveInboxItemRequest::toCommand)
                    .orElse(null)))
        .toList();
  }
}
