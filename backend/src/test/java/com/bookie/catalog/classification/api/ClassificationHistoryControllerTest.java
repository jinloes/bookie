package com.bookie.catalog.classification.api;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.classification.application.ActivityKeywordHistory;
import com.bookie.catalog.classification.application.ClassificationHistory;
import com.bookie.catalog.classification.application.CounterpartyKeywordHistory;
import com.bookie.catalog.classification.application.PropertyKeywordHistory;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(ClassificationHistoryController.class)
class ClassificationHistoryControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private ClassificationHistory classificationHistory;

  @Test
  void servesPropertyKeywordHistory() throws Exception {
    when(classificationHistory.getAllPropertyKeywords())
        .thenReturn(
            List.of(
                new PropertyKeywordHistory(1L, "property-keyword", 10L, "Wild Indigo", 2, 1L),
                new PropertyKeywordHistory(2L, "orphan-property-keyword", null, null, 1, null)));

    mockMvc
        .perform(get("/api/properties/keywords"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].keyword").value("property-keyword"))
        .andExpect(jsonPath("$[0].property.id").value(10))
        .andExpect(jsonPath("$[0].property.name").value("Wild Indigo"))
        .andExpect(jsonPath("$[1].property").value(org.hamcrest.Matchers.nullValue()));
  }

  @Test
  void servesCounterpartyKeywordHistory() throws Exception {
    when(classificationHistory.getAllPayerKeywords())
        .thenReturn(
            List.of(
                new CounterpartyKeywordHistory(1L, "payer-keyword", 20L, "ACWD", 3, 1L),
                new CounterpartyKeywordHistory(2L, "orphan-payer-keyword", null, null, 1, null)));

    mockMvc
        .perform(get("/api/counterparties/keywords"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].keyword").value("payer-keyword"))
        .andExpect(jsonPath("$[0].payer.id").value(20))
        .andExpect(jsonPath("$[0].payer.name").value("ACWD"))
        .andExpect(jsonPath("$[1].payer").value(org.hamcrest.Matchers.nullValue()));
  }

  @Test
  void servesActivityKeywordHistory() throws Exception {
    when(classificationHistory.getAllActivityKeywords())
        .thenReturn(
            List.of(
                ActivityKeywordHistory.builder()
                    .id(1L)
                    .keyword("staples")
                    .activityId(12L)
                    .activityName("Tutoring")
                    .categoryId(80L)
                    .categoryKey("SUPPLIES")
                    .categoryLabel("Supplies")
                    .categoryDirection(TransactionDirection.EXPENSE)
                    .occurrences(3)
                    .version(1L)
                    .build(),
                ActivityKeywordHistory.builder().id(2L).keyword("orphan").occurrences(1).build()));

    mockMvc
        .perform(get("/api/activities/keywords"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(1))
        .andExpect(jsonPath("$[0].keyword").value("staples"))
        .andExpect(jsonPath("$[0].activity.id").value(12))
        .andExpect(jsonPath("$[0].activity.name").value("Tutoring"))
        .andExpect(jsonPath("$[0].category.id").value(80))
        .andExpect(jsonPath("$[0].category.key").value("SUPPLIES"))
        .andExpect(jsonPath("$[0].category.label").value("Supplies"))
        .andExpect(jsonPath("$[0].category.direction").value("EXPENSE"))
        .andExpect(jsonPath("$[1].activity").value(org.hamcrest.Matchers.nullValue()))
        .andExpect(jsonPath("$[1].category").value(org.hamcrest.Matchers.nullValue()));
  }

  @Test
  void deletesActivityPropertyAndCounterpartyKeywordsOrReturns404() throws Exception {
    when(classificationHistory.deleteActivityKeyword(1L)).thenReturn(true);
    when(classificationHistory.deleteActivityKeyword(99L)).thenReturn(false);
    when(classificationHistory.deletePropertyKeyword(2L)).thenReturn(true);
    when(classificationHistory.deletePropertyKeyword(99L)).thenReturn(false);
    when(classificationHistory.deleteCounterpartyKeyword(3L)).thenReturn(true);
    when(classificationHistory.deleteCounterpartyKeyword(99L)).thenReturn(false);

    mockMvc.perform(delete("/api/activities/keywords/1")).andExpect(status().isNoContent());
    mockMvc.perform(delete("/api/activities/keywords/99")).andExpect(status().isNotFound());
    mockMvc.perform(delete("/api/properties/keywords/2")).andExpect(status().isNoContent());
    mockMvc.perform(delete("/api/properties/keywords/99")).andExpect(status().isNotFound());
    mockMvc.perform(delete("/api/counterparties/keywords/3")).andExpect(status().isNoContent());
    mockMvc.perform(delete("/api/counterparties/keywords/99")).andExpect(status().isNotFound());
  }
}
