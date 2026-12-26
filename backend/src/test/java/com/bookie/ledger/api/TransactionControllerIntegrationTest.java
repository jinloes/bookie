package com.bookie.ledger.api;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:transaction_controller;DB_CLOSE_DELAY=-1",
      "spring.jpa.hibernate.ddl-auto=validate",
      "spring.jpa.open-in-view=false",
      "bookie.auto-import.enabled=false",
      "bookie.intake.worker.enabled=false"
    })
@AutoConfigureMockMvc
class TransactionControllerIntegrationTest {

  @Autowired private MockMvc mockMvc;
  @Autowired private JdbcTemplate jdbcTemplate;

  @Nested
  class GetTransactions {

    @Test
    void serializesActivityOwnerAfterTheLedgerReadTransactionCloses() throws Exception {
      Long activityId =
          id("SELECT id FROM financial_activities WHERE system_key = 'NEEDS_CLASSIFICATION'");
      Long neutralCategoryId =
          id("SELECT id FROM neutral_categories WHERE category_key = 'OTHER_INCOME'");
      Long ownerId =
          jdbcTemplate.queryForObject(
              "SELECT owner_id FROM financial_activities WHERE id = ?", Long.class, activityId);
      String ownerName =
          jdbcTemplate.queryForObject(
              """
              SELECT member.name
              FROM household_members member
              JOIN financial_activities activity ON activity.owner_id = member.id
              WHERE activity.id = ?
              """,
              String.class,
              activityId);
      String request =
          """
          {
            "amount": 1250.25,
            "direction": "INCOME",
            "date": "2026-08-27",
            "description": "Detached owner regression",
            "activityId": %d,
            "neutralCategoryId": %d
          }
          """
              .formatted(activityId, neutralCategoryId);

      mockMvc
          .perform(
              post("/api/v2/transactions").contentType(MediaType.APPLICATION_JSON).content(request))
          .andExpect(status().isOk());
      Long transactionId =
          id(
              """
              SELECT id
              FROM financial_transactions
              WHERE description = 'Detached owner regression'
              """);

      mockMvc
          .perform(get("/api/v2/transactions"))
          .andExpect(status().isOk())
          .andExpect(
              jsonPath("$[?(@.id == %d)].activity.owner.name".formatted(transactionId))
                  .value(hasItem(ownerName)));
      mockMvc
          .perform(get("/api/v2/transactions/needs-classification"))
          .andExpect(status().isOk())
          .andExpect(
              jsonPath("$[?(@.id == %d)].activity.owner.name".formatted(transactionId))
                  .value(hasItem(ownerName)))
          .andExpect(jsonPath("$[?(@.activity.needsClassification == false)]").isEmpty());
      mockMvc
          .perform(get("/api/v2/transactions/{id}", transactionId))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.activity.owner.id").value(ownerId))
          .andExpect(jsonPath("$.activity.owner.name").value(ownerName));

      mockMvc
          .perform(get("/api/v2/transactions/years").param("direction", "INCOME"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$").value(hasItem(2026)));
    }

    @Test
    void putPreservesImportedProvenanceAndAttachmentWhenOmittedAndSupportsClearAttachment()
        throws Exception {
      Long activityId =
          id("SELECT id FROM financial_activities WHERE system_key = 'NEEDS_CLASSIFICATION'");
      Long neutralCategoryId =
          id("SELECT id FROM neutral_categories WHERE category_key = 'OTHER_INCOME'");
      String createPayload =
          """
          {
            "amount": 500.00,
            "direction": "INCOME",
            "date": "2025-04-10",
            "description": "Imported Venmo payment",
            "activityId": %d,
            "neutralCategoryId": %d,
            "origin": "VENMO",
            "externalId": "venmo-preserve-test-1",
            "sourceLabel": "Original Sender",
            "attachmentExternalId": "drive-item-55",
            "attachmentFileName": "receipt-2025.pdf"
          }
          """
              .formatted(activityId, neutralCategoryId);

      mockMvc
          .perform(
              post("/api/v2/transactions")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(createPayload))
          .andExpect(status().isOk());

      Long txId =
          id(
              """
              SELECT id
              FROM financial_transactions
              WHERE description = 'Imported Venmo payment'
              """);
      Long version =
          jdbcTemplate.queryForObject(
              "SELECT version FROM financial_transactions WHERE id = ?", Long.class, txId);

      String updateWithoutProvenance =
          """
          {
            "version": %d,
            "amount": 525.00,
            "direction": "INCOME",
            "date": "2025-04-10",
            "description": "Imported Venmo payment edited",
            "activityId": %d,
            "neutralCategoryId": %d,
            "sourceLabel": "Updated Sender",
            "attachmentExternalId": "   ",
            "attachmentFileName": ""
          }
          """
              .formatted(version, activityId, neutralCategoryId);

      mockMvc
          .perform(
              put("/api/v2/transactions/{id}", txId)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(updateWithoutProvenance))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.importReferences[0].origin").value("VENMO"))
          .andExpect(jsonPath("$.importReferences[0].externalId").value("venmo-preserve-test-1"))
          .andExpect(jsonPath("$.importReferences[0].sourceLabel").value("Updated Sender"))
          .andExpect(jsonPath("$.attachments[0].externalId").value("drive-item-55"))
          .andExpect(jsonPath("$.attachments[0].fileName").value("receipt-2025.pdf"));

      Long nextVersion =
          jdbcTemplate.queryForObject(
              "SELECT version FROM financial_transactions WHERE id = ?", Long.class, txId);
      String clearAttachmentPayload =
          """
          {
            "version": %d,
            "amount": 525.00,
            "direction": "INCOME",
            "date": "2025-04-10",
            "description": "Imported Venmo payment edited",
            "activityId": %d,
            "neutralCategoryId": %d,
            "sourceLabel": "Updated Sender",
            "clearAttachment": true
          }
          """
              .formatted(nextVersion, activityId, neutralCategoryId);

      mockMvc
          .perform(
              put("/api/v2/transactions/{id}", txId)
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(clearAttachmentPayload))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.importReferences[0].origin").value("VENMO"))
          .andExpect(jsonPath("$.attachments").isEmpty());
    }
  }

  private Long id(String sql) {
    return jdbcTemplate.queryForObject(sql, Long.class);
  }
}
