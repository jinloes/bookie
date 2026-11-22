package com.bookie.intake.sources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxArtifact;
import com.bookie.intake.domain.InboxArtifactType;
import com.bookie.intake.domain.InboxItem;
import com.bookie.intake.sources.OutlookService.IntakeTarget;
import com.bookie.intake.sources.OutlookService.MessageContent;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.documents.DocumentTextExtractor;
import com.bookie.integrations.outlook.OutlookAttachment;
import com.bookie.integrations.outlook.OutlookMailPort;
import com.bookie.integrations.outlook.OutlookMessage;
import com.bookie.integrations.outlook.OutlookMessageIdentity;
import com.bookie.ledger.domain.ExpenseSource;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class OutlookMessageContentReaderTest {

  @Mock private OutlookMailPort outlookMail;
  @Mock private DocumentTextExtractor pdfExtractorService;
  @Mock private InboxItemStore inboxItemStore;

  private OutlookMessageContentReader reader;

  @BeforeEach
  void setUp() {
    reader = new OutlookMessageContentReader(outlookMail, pdfExtractorService, inboxItemStore);
  }

  @Nested
  class DiscoverIntakeTargets {

    @Test
    void throwsNotFoundWhenMessageMissing() {
      when(outlookMail.getMessage("missing", true)).thenReturn(Optional.empty());

      assertThatThrownBy(() -> reader.discoverIntakeTargets("missing"))
          .isInstanceOf(ResponseStatusException.class)
          .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
          .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void returnsParentMessageTargetWhenOnlyInlineOrUnsupportedAttachmentsExist() {
      OutlookAttachment inlinePdf =
          new OutlookAttachment("a1", "logo.pdf", "application/pdf", true, new byte[] {1});
      OutlookAttachment unsupported =
          new OutlookAttachment("a2", "notes.txt", "text/plain", false, new byte[] {2});
      OutlookMessage message =
          new OutlookMessage(
              new OutlookMessageIdentity(null, "imm-1"),
              null,
              "sender@example.com",
              null,
              "p",
              "b",
              "f",
              List.of(inlinePdf, unsupported));
      when(outlookMail.getMessage("req-id", true)).thenReturn(Optional.of(message));

      assertThat(reader.discoverIntakeTargets("req-id"))
          .containsExactly(new IntakeTarget("req-id", "req-id", null, null, ""));
    }

    @Test
    void discoversSupportedAttachmentsByContentTypeAndExtension() {
      OutlookAttachment byType =
          new OutlookAttachment("att-1", "invoice", "APPLICATION/PDF", false, new byte[] {1});
      OutlookAttachment byExt =
          new OutlookAttachment(
              "att-2", "scan.WEBP", "application/octet-stream", false, new byte[] {2});
      OutlookMessage message =
          new OutlookMessage(
              new OutlookMessageIdentity("leg-1", "imm-1"),
              "Bill",
              "sender@example.com",
              null,
              "p",
              "b",
              "f",
              List.of(byType, byExt));
      when(outlookMail.getMessage("leg-1", true)).thenReturn(Optional.of(message));

      List<IntakeTarget> targets = reader.discoverIntakeTargets("leg-1");

      assertThat(targets).extracting(IntakeTarget::attachmentId).containsExactly("att-1", "att-2");
    }

    @Test
    void rejectsBlankOrDuplicateAttachmentIds() {
      OutlookAttachment blankId =
          new OutlookAttachment(" ", "a.pdf", "application/pdf", false, new byte[] {1});
      OutlookMessage withBlank =
          new OutlookMessage(
              new OutlookMessageIdentity("m1", null),
              "Bill",
              "s@e.com",
              null,
              "p",
              "b",
              "f",
              List.of(blankId));
      when(outlookMail.getMessage("m1", true)).thenReturn(Optional.of(withBlank));

      assertThatThrownBy(() -> reader.discoverIntakeTargets("m1"))
          .isInstanceOf(IntegrationException.class)
          .extracting(ex -> ((IntegrationException) ex).getKind())
          .isEqualTo(IntegrationFailureKind.INVALID_RESPONSE);

      OutlookAttachment dup1 =
          new OutlookAttachment("dup", "a.pdf", "application/pdf", false, new byte[] {1});
      OutlookAttachment dup2 =
          new OutlookAttachment("dup", "b.pdf", "application/pdf", false, new byte[] {2});
      OutlookMessage withDup =
          new OutlookMessage(
              new OutlookMessageIdentity("m2", null),
              "Bill",
              "s@e.com",
              null,
              "p",
              "b",
              "f",
              List.of(dup1, dup2));
      when(outlookMail.getMessage("m2", true)).thenReturn(Optional.of(withDup));

      assertThatThrownBy(() -> reader.discoverIntakeTargets("m2"))
          .isInstanceOf(IntegrationException.class)
          .extracting(ex -> ((IntegrationException) ex).getKind())
          .isEqualTo(IntegrationFailureKind.INVALID_RESPONSE);
    }
  }

  @Nested
  class FetchAndRequireMessageContent {

    @Test
    void resolvesArtifactIdentityInFetchMessageBodyAndFallsBackWhenAbsent() {
      byte[] bytes = "pdf".getBytes(StandardCharsets.UTF_8);
      OutlookAttachment unnamedSupported =
          new OutlookAttachment("att-1", "", "application/pdf", false, bytes);
      OutlookMessage message =
          new OutlookMessage(
              new OutlookMessageIdentity("msg-real", null),
              "Invoice",
              "s@e.com",
              OffsetDateTime.of(2026, 4, 10, 9, 0, 0, 0, ZoneOffset.UTC),
              "p",
              "<p>Hello</p>",
              "f",
              List.of(unnamedSupported));
      InboxItem item =
          InboxItem.builder()
              .artifacts(
                  new LinkedHashSet<>(
                      Set.of(
                          InboxArtifact.builder()
                              .type(InboxArtifactType.OUTLOOK_EMAIL)
                              .externalId("msg-real")
                              .textValue("att-1")
                              .build())))
              .build();
      when(inboxItemStore.findBySourceIdentity(ExpenseSource.OUTLOOK_EMAIL, "composite-id"))
          .thenReturn(Optional.of(item));
      when(outlookMail.getMessage("msg-real", true)).thenReturn(Optional.of(message));
      when(pdfExtractorService.extractText(bytes, "")).thenReturn("Extracted total $50");

      MessageContent fromArtifact = reader.fetchMessageBody("composite-id");
      assertThat(fromArtifact.receivedDate()).isEqualTo("2026-04-10");
      assertThat(fromArtifact.body())
          .contains("Hello", "[Attachment: Attachment]", "Extracted total $50");

      when(inboxItemStore.findBySourceIdentity(ExpenseSource.OUTLOOK_EMAIL, "plain-id"))
          .thenReturn(Optional.empty());
      when(outlookMail.getMessage("plain-id", true)).thenReturn(Optional.empty());
      assertThat(reader.fetchMessageBody("plain-id")).isEqualTo(new MessageContent("", "", ""));
    }

    @Test
    void handlesBaseMessageMissingAttachmentAndRequireMessageContentNotFound() {
      OutlookAttachment other =
          new OutlookAttachment("other", "x.pdf", "application/pdf", false, new byte[] {1});
      OutlookAttachment inlineSameId =
          new OutlookAttachment("inline-id", "x.pdf", "application/pdf", true, new byte[] {1});
      OutlookMessage message =
          new OutlookMessage(
              new OutlookMessageIdentity("m1", null),
              "Plain",
              "s@e.com",
              null,
              "p",
              "Body text",
              "f",
              List.of(other, inlineSameId));
      when(outlookMail.getMessage("m1", true)).thenReturn(Optional.of(message));

      assertThat(reader.requireMessageContent("m1", null))
          .isEqualTo(new MessageContent("Plain", "Body text", ""));

      assertThatThrownBy(() -> reader.fetchMessageContent("m1", "inline-id"))
          .isInstanceOf(ResponseStatusException.class);

      when(outlookMail.getMessage("gone", true)).thenReturn(Optional.empty());
      assertThatThrownBy(() -> reader.requireMessageContent("gone", null))
          .isInstanceOf(IntegrationException.class)
          .extracting(ex -> ((IntegrationException) ex).getKind())
          .isEqualTo(IntegrationFailureKind.NOT_FOUND);
    }
  }
}
