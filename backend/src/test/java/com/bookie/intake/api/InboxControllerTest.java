package com.bookie.intake.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.ActivityType;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.activity.domain.TaxTreatment;
import com.bookie.catalog.category.application.CategoryCatalog;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.intake.application.BackgroundJobService;
import com.bookie.intake.application.BankImportCommand;
import com.bookie.intake.application.BankImportResult;
import com.bookie.intake.application.InboxCommands;
import com.bookie.intake.application.InboxEventStream;
import com.bookie.intake.application.InboxQueryService;
import com.bookie.intake.application.SaveInboxItemCommand;
import com.bookie.intake.application.VenmoImportCommand;
import com.bookie.intake.application.VenmoImportResult;
import com.bookie.intake.domain.BackgroundJob;
import com.bookie.intake.domain.BackgroundJobState;
import com.bookie.intake.domain.BackgroundJobType;
import com.bookie.intake.domain.ExternalSyncState;
import com.bookie.intake.domain.InboxArtifact;
import com.bookie.intake.domain.InboxArtifactType;
import com.bookie.intake.domain.InboxItem;
import com.bookie.intake.domain.InboxState;
import com.bookie.ledger.domain.ExpenseSource;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@WebMvcTest(InboxController.class)
@Import(InboxItemResponseAssembler.class)
class InboxControllerTest {

  @Autowired private MockMvc mockMvc;

  @MockitoBean private InboxQueryService queryService;
  @MockitoBean private InboxCommands inboxCommands;
  @MockitoBean private InboxEventStream eventStream;
  @MockitoBean private BackgroundJobService backgroundJobService;
  @MockitoBean private ActivityCatalog activityCatalog;
  @MockitoBean private CategoryCatalog categoryCatalog;

  @Nested
  class FindActive {

    @Test
    void exposesActiveItemsWithProposalAndResolvedCatalogReferences() throws Exception {
      when(queryService.findActive()).thenReturn(List.of(readyItem()));
      when(activityCatalog.findAll()).thenReturn(List.of(activity()));
      when(categoryCatalog.findAll()).thenReturn(List.of(category()));

      mockMvc
          .perform(get("/api/v2/inbox"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[0].id").value(2))
          .andExpect(jsonPath("$[0].sourceId").value("receipt-file"))
          .andExpect(jsonPath("$[0].outlookMessageId").value(nullValue()))
          .andExpect(jsonPath("$[0].state").value("READY"))
          .andExpect(jsonPath("$[0].proposedDirection").value("EXPENSE"))
          .andExpect(jsonPath("$[0].amount").value(12.34))
          .andExpect(jsonPath("$[0].description").value("Synthetic supplies"))
          .andExpect(jsonPath("$[0].date").value("2026-08-20"))
          .andExpect(jsonPath("$[0].proposedCategory").value("SUPPLIES"))
          .andExpect(jsonPath("$[0].propertyName").value("Synthetic House"))
          .andExpect(jsonPath("$[0].counterpartyName").value("Synthetic Vendor"))
          .andExpect(jsonPath("$[0].sourceLabel").value("Synthetic label"))
          .andExpect(jsonPath("$[0].activity.id").value(10))
          .andExpect(jsonPath("$[0].category.id").value(40))
          .andExpect(jsonPath("$[0].category.neutralCategoryId").value(40))
          .andExpect(jsonPath("$[0].counterpartyId").value(50))
          .andExpect(jsonPath("$[0].classificationAmbiguous").value(true))
          .andExpect(jsonPath("$[0].receiptExternalId").value("receipt-file"))
          .andExpect(jsonPath("$[0].receiptFileName").value("receipt.pdf"));
    }

    @Test
    void saysWhichMessageAnAttachmentCameFrom() throws Exception {
      InboxItem attachment = item();
      attachment.setSourceId("outlook-attachment:abc");
      attachment.addArtifact(
          InboxArtifact.builder()
              .type(InboxArtifactType.OUTLOOK_EMAIL)
              .externalId("message-1")
              .build());
      when(queryService.findActive()).thenReturn(List.of(attachment));

      mockMvc
          .perform(get("/api/v2/inbox"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[0].outlookMessageId").value("message-1"));
    }

    @Test
    void looksUpNoCatalogForAnEmptyQueue() throws Exception {
      when(queryService.findActive()).thenReturn(List.of());

      mockMvc
          .perform(get("/api/v2/inbox"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$").isEmpty());
      verifyNoInteractions(activityCatalog, categoryCatalog);
    }

    @Test
    void leavesUnresolvedCatalogReferencesEmpty() throws Exception {
      when(queryService.findActive()).thenReturn(List.of(item()));
      when(activityCatalog.findAll()).thenReturn(List.of());

      mockMvc
          .perform(get("/api/v2/inbox"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[0].sourceId").value("legacy-message"))
          .andExpect(jsonPath("$[0].outlookMessageId").value("legacy-message"))
          .andExpect(jsonPath("$[0].activity").value(nullValue()))
          .andExpect(jsonPath("$[0].category").value(nullValue()))
          .andExpect(jsonPath("$[0].externalSyncState").value("MANUAL_REVIEW"));
    }
  }

  @Nested
  class FindById {

    @Test
    void returnsOneAssembledItem() throws Exception {
      when(queryService.findById(1L)).thenReturn(item());
      when(activityCatalog.findAll()).thenReturn(List.of());

      mockMvc
          .perform(get("/api/v2/inbox/1"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.id").value(1))
          .andExpect(jsonPath("$.state").value("SAVED"));
    }
  }

  @Nested
  class Subscribe {

    @Test
    void opensTheInboxEventStream() throws Exception {
      when(eventStream.subscribe()).thenReturn(new SseEmitter());

      mockMvc.perform(get("/api/v2/inbox/events")).andExpect(request().asyncStarted());

      verify(eventStream).subscribe();
    }
  }

  @Nested
  class Save {

    @Test
    void savesThroughTheInboxCommandPort() throws Exception {
      InboxItem saved = item();
      when(inboxCommands.save(eq(2L), any())).thenReturn(saved);
      when(activityCatalog.findAll()).thenReturn(List.of());

      mockMvc
          .perform(
              post("/api/v2/inbox/2/save")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"direction":"EXPENSE","amount":12.34,"date":"2026-08-20",
                       "description":"Synthetic supplies","activityId":10,
                       "neutralCategoryId":40,"counterpartyId":50,"sourceLabel":"label"}
                      """))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.state").value("SAVED"));

      ArgumentCaptor<SaveInboxItemCommand> command =
          ArgumentCaptor.forClass(SaveInboxItemCommand.class);
      verify(inboxCommands).save(eq(2L), command.capture());
      assertThat(command.getValue())
          .isEqualTo(
              SaveInboxItemCommand.builder()
                  .direction(TransactionDirection.EXPENSE)
                  .amount(new BigDecimal("12.34"))
                  .date(LocalDate.of(2026, 8, 20))
                  .description("Synthetic supplies")
                  .activityId(10L)
                  .neutralCategoryId(40L)
                  .counterpartyId(50L)
                  .sourceLabel("label")
                  .build());
    }

    @Test
    void rejectsIncompleteProposalBeforeCallingThePort() throws Exception {
      mockMvc
          .perform(
              post("/api/v2/inbox/2/save")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"direction\":\"EXPENSE\",\"amount\":12.34}"))
          .andExpect(status().isBadRequest());

      verifyNoInteractions(inboxCommands);
    }

    @Test
    void surfacesConflictsFromThePort() throws Exception {
      when(inboxCommands.save(eq(2L), any()))
          .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "processing"));

      mockMvc
          .perform(
              post("/api/v2/inbox/2/save")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"direction":"INCOME","amount":5,"date":"2026-08-20",
                       "description":"Income","activityId":10,"neutralCategoryId":41}
                      """))
          .andExpect(status().isConflict());
    }
  }

  @Nested
  class Reparse {

    @Test
    void returnsTheRequeuedItem() throws Exception {
      InboxItem queued = item();
      queued.setState(InboxState.QUEUED);
      when(inboxCommands.reparse(1L)).thenReturn(queued);
      when(activityCatalog.findAll()).thenReturn(List.of());

      mockMvc
          .perform(post("/api/v2/inbox/1/reparse"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.state").value("QUEUED"));
    }
  }

  @Nested
  class Dismiss {

    @Test
    void dismissesWithoutContent() throws Exception {
      mockMvc.perform(delete("/api/v2/inbox/1")).andExpect(status().isNoContent());

      verify(inboxCommands).dismiss(1L);
    }

    @Test
    void batchSaveAndDismissAcceptPartialPayloadsWithoutWholeRequestRejection() throws Exception {
      when(inboxCommands.batchSave(any()))
          .thenReturn(
              com.bookie.intake.application.BatchInboxResult.builder()
                  .succeededIds(List.of(1L))
                  .failures(
                      List.of(
                          new com.bookie.intake.application.BatchInboxResult.ItemFailure(
                              2L, "Amount must be positive")))
                  .build());
      when(inboxCommands.batchDismiss(List.of(4L, 5L)))
          .thenReturn(
              com.bookie.intake.application.BatchInboxResult.builder()
                  .succeededIds(List.of(4L, 5L))
                  .failures(List.of())
                  .build());

      mockMvc
          .perform(
              post("/api/v2/inbox/batch-save")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content(
                      """
                      {"items":[
                        {"id":1,"request":{"direction":"INCOME","amount":5,"date":"2026-08-20","description":"Valid","activityId":10,"neutralCategoryId":41}},
                        {"id":2,"request":{"direction":"INCOME","amount":0,"date":"2026-08-20","description":"","activityId":10,"neutralCategoryId":41}}
                      ]}
                      """))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.succeededIds[0]").value(1))
          .andExpect(jsonPath("$.failures[0].id").value(2));

      mockMvc
          .perform(
              post("/api/v2/inbox/batch-dismiss")
                  .contentType(MediaType.APPLICATION_JSON)
                  .content("{\"ids\":[4,5]}"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.succeededIds.length()").value(2));
    }
  }

  @Nested
  class ImportVenmo {

    @Test
    void passesTheStatementAndOptionalFiltersToThePort() throws Exception {
      when(inboxCommands.importVenmo(any()))
          .thenReturn(
              VenmoImportResult.builder()
                  .totalRows(3)
                  .importedRows(1)
                  .skippedSenderRows(1)
                  .skippedOutgoingRows(1)
                  .senderFilter("Synthetic Payer")
                  .activityName("Rental")
                  .build());
      MockMultipartFile file =
          new MockMultipartFile("file", "venmo.csv", "text/csv", "csv".getBytes());

      mockMvc
          .perform(
              multipart("/api/v2/inbox/imports/venmo")
                  .file(file)
                  .param("counterpartyId", "50")
                  .param("activityId", "10")
                  .param("direction", "BOTH"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.totalRows").value(3))
          .andExpect(jsonPath("$.importedRows").value(1))
          .andExpect(jsonPath("$.skippedSenderRows").value(1))
          .andExpect(jsonPath("$.senderFilter").value("Synthetic Payer"));

      ArgumentCaptor<VenmoImportCommand> command =
          ArgumentCaptor.forClass(VenmoImportCommand.class);
      verify(inboxCommands).importVenmo(command.capture());
      assertThat(command.getValue().fileName()).isEqualTo("venmo.csv");
      assertThat(command.getValue().content()).isEqualTo("csv".getBytes());
      assertThat(command.getValue().counterpartyId()).isEqualTo(50L);
      assertThat(command.getValue().activityId()).isEqualTo(10L);
      assertThat(command.getValue().propertyId()).isNull();
      assertThat(command.getValue().direction())
          .isEqualTo(com.bookie.intake.application.StatementDirectionFilter.BOTH);
    }
  }

  @Nested
  class ImportBank {

    @Test
    void passesTheStatementAndOptionalActivityToThePort() throws Exception {
      when(inboxCommands.importBank(any()))
          .thenReturn(
              BankImportResult.builder()
                  .totalRows(4)
                  .importedRows(1)
                  .skippedDebitRows(1)
                  .skippedDuplicateRows(1)
                  .skippedInvalidRows(1)
                  .activityName("Rental")
                  .build());
      MockMultipartFile file =
          new MockMultipartFile(
              "file", "statement.qfx", "application/octet-stream", "ofx".getBytes());

      mockMvc
          .perform(multipart("/api/v2/inbox/imports/bank").file(file).param("activityId", "10"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.totalRows").value(4))
          .andExpect(jsonPath("$.importedRows").value(1))
          .andExpect(jsonPath("$.skippedDebitRows").value(1))
          .andExpect(jsonPath("$.skippedDuplicateRows").value(1))
          .andExpect(jsonPath("$.skippedInvalidRows").value(1))
          .andExpect(jsonPath("$.activityName").value("Rental"));

      ArgumentCaptor<BankImportCommand> command = ArgumentCaptor.forClass(BankImportCommand.class);
      verify(inboxCommands).importBank(command.capture());
      assertThat(command.getValue().content()).isEqualTo("ofx".getBytes());
      assertThat(command.getValue().activityId()).isEqualTo(10L);
    }

    @Test
    void activityIsOptional() throws Exception {
      when(inboxCommands.importBank(any())).thenReturn(BankImportResult.builder().build());

      mockMvc
          .perform(
              multipart("/api/v2/inbox/imports/bank")
                  .file(new MockMultipartFile("file", "s.ofx", null, "ofx".getBytes())))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.activityName").value(nullValue()));

      ArgumentCaptor<BankImportCommand> command = ArgumentCaptor.forClass(BankImportCommand.class);
      verify(inboxCommands).importBank(command.capture());
      assertThat(command.getValue().activityId()).isNull();
    }

    @Test
    void rejectsAnUnreadableStatement() throws Exception {
      when(inboxCommands.importBank(any()))
          .thenThrow(
              new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not an OFX bank statement."));

      mockMvc
          .perform(
              multipart("/api/v2/inbox/imports/bank")
                  .file(new MockMultipartFile("file", "s.ofx", null, "x".getBytes())))
          .andExpect(status().isBadRequest());
    }
  }

  @Nested
  class FindJobs {

    @Test
    void exposesTerminalFailureWithoutHidingAttempts() throws Exception {
      BackgroundJob job = job();
      when(queryService.findJobs(1L)).thenReturn(List.of(job));

      mockMvc
          .perform(get("/api/v2/inbox/1/jobs"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$[0].type").value("MOVE_OUTLOOK"))
          .andExpect(jsonPath("$[0].state").value("TERMINAL"))
          .andExpect(jsonPath("$[0].attempts").value(5))
          .andExpect(jsonPath("$[0].terminalReason").value("MANUAL_REVIEW"));
    }
  }

  @Nested
  class Retry {

    @Test
    void resetsAnExplicitlyRetriedJobWhoseServicePublishesTheKick() throws Exception {
      BackgroundJob job = job();
      job.setState(BackgroundJobState.AVAILABLE);
      job.setAttempts(0);
      job.setTerminalReason(null);
      when(backgroundJobService.retry(9L)).thenReturn(job);

      mockMvc
          .perform(post("/api/v2/inbox/jobs/9/retry"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.state").value("AVAILABLE"));

      // BackgroundJobService.retry publishes InboxItemQueued; the controller kicks nothing itself.
      verify(backgroundJobService).retry(9L);
    }

    @Test
    void aRetriedJobWithoutAnInboxItemReportsANullInboxItemId() throws Exception {
      BackgroundJob job = job();
      job.setInboxItem(null);
      job.setSourceExternalId("drive-9");
      job.setType(BackgroundJobType.MOVE_RECEIPT);
      job.setState(BackgroundJobState.AVAILABLE);
      when(backgroundJobService.retry(9L)).thenReturn(job);

      mockMvc
          .perform(post("/api/v2/inbox/jobs/9/retry"))
          .andExpect(status().isOk())
          .andExpect(jsonPath("$.inboxItemId").value(nullValue()))
          .andExpect(jsonPath("$.type").value("MOVE_RECEIPT"));
    }
  }

  private InboxItem item() {
    return InboxItem.builder()
        .id(1L)
        .origin(ExpenseSource.OUTLOOK_EMAIL)
        .sourceId("legacy-message")
        .state(InboxState.SAVED)
        .externalSyncState(ExternalSyncState.MANUAL_REVIEW)
        .rawStatus("READY")
        .createdAt(LocalDateTime.of(2026, 8, 25, 10, 0))
        .updatedAt(LocalDateTime.of(2026, 8, 25, 11, 0))
        .version(2L)
        .build();
  }

  private InboxItem readyItem() {
    return InboxItem.builder()
        .id(2L)
        .origin(ExpenseSource.RECEIPT)
        .sourceId("receipt-file")
        .state(InboxState.READY)
        .externalSyncState(ExternalSyncState.NOT_REQUIRED)
        .proposedDirection(TransactionDirection.EXPENSE)
        .rawStatus("READY")
        .subject("receipt.pdf")
        .proposedAmount(new BigDecimal("12.34"))
        .proposedDescription("Synthetic supplies")
        .proposedDate(LocalDate.of(2026, 8, 20))
        .proposedCategory("SUPPLIES")
        .proposedPropertyName("Synthetic House")
        .proposedCounterpartyName("Synthetic Vendor")
        .proposedSourceLabel("Synthetic label")
        .activityId(10L)
        .neutralCategoryId(40L)
        .counterpartyId(50L)
        .classificationAmbiguous(true)
        .receiptExternalId("receipt-file")
        .receiptFileName("receipt.pdf")
        .createdAt(LocalDateTime.of(2026, 8, 25, 10, 0))
        .updatedAt(LocalDateTime.of(2026, 8, 25, 11, 0))
        .version(0L)
        .build();
  }

  private FinancialActivity activity() {
    return FinancialActivity.builder()
        .id(10L)
        .name("Synthetic rental")
        .activityType(ActivityType.RENTAL)
        .taxTreatment(TaxTreatment.SCHEDULE_E)
        .active(true)
        .build();
  }

  private NeutralCategory category() {
    return NeutralCategory.builder()
        .id(40L)
        .key("SUPPLIES")
        .label("Supplies")
        .direction(TransactionDirection.EXPENSE)
        .active(true)
        .system(true)
        .build();
  }

  private BackgroundJob job() {
    return BackgroundJob.builder()
        .id(9L)
        .inboxItem(item())
        .type(BackgroundJobType.MOVE_OUTLOOK)
        .state(BackgroundJobState.TERMINAL)
        .attempts(5)
        .maxAttempts(5)
        .availableAt(LocalDateTime.of(2026, 8, 25, 10, 0))
        .lastError("Reconnect Outlook")
        .terminalReason("MANUAL_REVIEW")
        .createdAt(LocalDateTime.of(2026, 8, 25, 10, 0))
        .updatedAt(LocalDateTime.of(2026, 8, 25, 11, 0))
        .version(3L)
        .build();
  }
}
