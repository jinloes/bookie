package com.bookie.catalog;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class CatalogOpenApiContractTest {

  @Autowired private MockMvc mockMvc;

  @Test
  void packageMovePreservesCatalogOperationsAndSchemas() throws Exception {
    mockMvc
        .perform(get("/v3/api-docs"))
        .andExpect(status().isOk())
        .andExpect(
            jsonPath("$.paths['/api/activities'].get.operationId").value("getFinancialActivities"))
        .andExpect(
            jsonPath("$.paths['/api/activities'].post.operationId")
                .value("createFinancialActivity"))
        .andExpect(
            jsonPath("$.paths['/api/household-members'].get.operationId")
                .value("getHouseholdMembers"))
        .andExpect(
            jsonPath("$.paths['/api/household-members'].post.operationId")
                .value("createHouseholdMember"))
        .andExpect(jsonPath("$.paths['/api/properties'].get.operationId").value("getProperties"))
        .andExpect(jsonPath("$.paths['/api/properties'].post.operationId").value("createProperty"))
        .andExpect(
            jsonPath("$.paths['/api/activities/keywords'].get.operationId")
                .value("getActivityKeywords"))
        .andExpect(
            jsonPath("$.paths['/api/activities/keywords/{id}'].delete.operationId")
                .value("deleteActivityKeyword"))
        .andExpect(
            jsonPath("$.paths['/api/properties/keywords'].get.operationId")
                .value("getPropertyKeywords"))
        .andExpect(
            jsonPath("$.paths['/api/properties/keywords/{id}'].delete.operationId")
                .value("deletePropertyKeyword"))
        .andExpect(
            jsonPath("$.paths['/api/counterparties'].get.operationId").value("getCounterparties"))
        .andExpect(
            jsonPath("$.paths['/api/counterparties'].post.operationId").value("createCounterparty"))
        .andExpect(
            jsonPath("$.paths['/api/counterparties/{id}'].put.operationId")
                .value("updateCounterparty"))
        .andExpect(
            jsonPath("$.paths['/api/counterparties/types'].get.operationId")
                .value("getCounterpartyTypes"))
        .andExpect(
            jsonPath("$.paths['/api/counterparties/keywords'].get.operationId")
                .value("getCounterpartyKeywords"))
        .andExpect(
            jsonPath("$.paths['/api/counterparties/keywords/{id}'].delete.operationId")
                .value("deleteCounterpartyKeyword"))
        .andExpect(jsonPath("$.paths['/api/payers']").doesNotExist())
        .andExpect(jsonPath("$.paths['/api/payers/keywords']").doesNotExist())
        .andExpect(
            jsonPath("$.components.schemas.FinancialCategoryResponse.properties.neutralCategoryId")
                .exists())
        .andExpect(
            jsonPath("$.components.schemas.FinancialActivityResponse.properties.activityType")
                .exists())
        .andExpect(
            jsonPath("$.components.schemas.FinancialActivityResponse.properties.taxTreatment")
                .exists())
        .andExpect(
            jsonPath("$.components.schemas.FinancialActivityResponse.properties.owner").exists())
        .andExpect(
            jsonPath("$.components.schemas.FinancialActivityResponse.properties.property").exists())
        .andExpect(
            jsonPath("$.components.schemas.HouseholdMemberResponse.properties.name").exists())
        .andExpect(
            jsonPath("$.components.schemas.UpsertFinancialActivityRequest.properties.ownerId")
                .exists())
        .andExpect(
            jsonPath("$.components.schemas.UpsertHouseholdMemberRequest.properties.active")
                .exists())
        .andExpect(jsonPath("$.components.schemas.PropertyResponse.properties.accounts").exists())
        .andExpect(jsonPath("$.components.schemas.CreatePropertyRequest.properties.type").exists())
        .andExpect(
            jsonPath("$.components.schemas.CounterpartyResponse.properties.aliases").exists())
        .andExpect(
            jsonPath("$.components.schemas.CounterpartyResponse.properties.accounts").exists())
        .andExpect(
            jsonPath("$.components.schemas.UpsertCounterpartyRequest.properties.type").exists())
        .andExpect(jsonPath("$.components.schemas.PayerResponse").doesNotExist())
        .andExpect(
            jsonPath("$.components.schemas.EmailKeywordClassificationHistory.properties.activity")
                .exists())
        .andExpect(
            jsonPath("$.components.schemas.EmailKeywordClassificationHistory.properties.category")
                .exists())
        .andExpect(
            jsonPath("$.components.schemas.EmailKeywordPayerHistory.properties.payer").exists())
        .andExpect(
            jsonPath("$.components.schemas.EmailKeywordPropertyHistory.properties.property")
                .exists())
        .andExpect(jsonPath("$.components.schemas.CounterpartyKeywordHistory").doesNotExist())
        .andExpect(jsonPath("$.components.schemas.PropertyKeywordHistory").doesNotExist())
        .andExpect(jsonPath("$.components.schemas.Counterparty").doesNotExist())
        .andExpect(jsonPath("$.components.schemas.Property").doesNotExist());
  }
}
