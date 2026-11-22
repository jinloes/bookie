package com.bookie.catalog.classification.api;

import com.bookie.catalog.classification.application.ClassificationHistory;
import io.swagger.v3.oas.annotations.Operation;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequiredArgsConstructor
public class ClassificationHistoryController {

  private final ClassificationHistory classificationHistory;

  @Operation(operationId = "getActivityKeywords")
  @GetMapping("/api/activities/keywords")
  public List<ActivityKeywordResponse> getActivityKeywords() {
    return classificationHistory.getAllActivityKeywords().stream()
        .map(ActivityKeywordResponse::from)
        .toList();
  }

  @Operation(operationId = "deleteActivityKeyword")
  @DeleteMapping("/api/activities/keywords/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteActivityKeyword(@PathVariable Long id) {
    if (!classificationHistory.deleteActivityKeyword(id)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Activity keyword not found: " + id);
    }
  }

  @Operation(operationId = "getPropertyKeywords")
  @GetMapping("/api/properties/keywords")
  public List<PropertyKeywordResponse> getPropertyKeywords() {
    return classificationHistory.getAllPropertyKeywords().stream()
        .map(PropertyKeywordResponse::from)
        .toList();
  }

  @Operation(operationId = "deletePropertyKeyword")
  @DeleteMapping("/api/properties/keywords/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deletePropertyKeyword(@PathVariable Long id) {
    if (!classificationHistory.deletePropertyKeyword(id)) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Property keyword not found: " + id);
    }
  }

  @Operation(operationId = "getCounterpartyKeywords")
  @GetMapping("/api/counterparties/keywords")
  public List<CounterpartyKeywordResponse> getCounterpartyKeywords() {
    return classificationHistory.getAllPayerKeywords().stream()
        .map(CounterpartyKeywordResponse::from)
        .toList();
  }

  @Operation(operationId = "deleteCounterpartyKeyword")
  @DeleteMapping("/api/counterparties/keywords/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void deleteCounterpartyKeyword(@PathVariable Long id) {
    if (!classificationHistory.deleteCounterpartyKeyword(id)) {
      throw new ResponseStatusException(
          HttpStatus.NOT_FOUND, "Counterparty keyword not found: " + id);
    }
  }
}
