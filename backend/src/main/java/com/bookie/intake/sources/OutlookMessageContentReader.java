package com.bookie.intake.sources;

import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxArtifact;
import com.bookie.intake.sources.OutlookService.IntakeTarget;
import com.bookie.intake.sources.OutlookService.MessageContent;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.documents.DocumentTextExtractor;
import com.bookie.integrations.documents.HtmlTextExtractor;
import com.bookie.integrations.outlook.OutlookAttachment;
import com.bookie.integrations.outlook.OutlookMailPort;
import com.bookie.integrations.outlook.OutlookMessage;
import com.bookie.ledger.domain.ExpenseSource;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequiredArgsConstructor
class OutlookMessageContentReader {

  private static final Set<String> SUPPORTED_ATTACHMENT_CONTENT_TYPES =
      Set.of("application/pdf", "image/jpeg", "image/jpg", "image/png", "image/gif", "image/webp");
  private static final Set<String> SUPPORTED_ATTACHMENT_EXTENSIONS =
      Set.of(".pdf", ".jpg", ".jpeg", ".png", ".gif", ".webp");

  private final OutlookMailPort outlookMail;
  private final DocumentTextExtractor pdfExtractorService;
  private final InboxItemStore inboxItemStore;

  List<IntakeTarget> discoverIntakeTargets(String messageId) {
    OutlookMessage message =
        outlookMail
            .getMessage(messageId, true)
            .orElseThrow(() ->
                new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Outlook message not found: " + messageId));
    String parentId = StringUtils.defaultIfBlank(message.identity().legacyId(), messageId);
    List<OutlookAttachment> supported =
        message.attachments().stream().filter(this::isSupportedAttachment).toList();
    if (supported.isEmpty()) {
      return List.of(
          new IntakeTarget(
              parentId, parentId, null, null, StringUtils.defaultString(message.subject())));
    }

    Set<String> attachmentIds = new HashSet<>();
    List<IntakeTarget> targets = new ArrayList<>();
    for (OutlookAttachment attachment : supported) {
      if (StringUtils.isBlank(attachment.id()) || !attachmentIds.add(attachment.id())) {
        throw IntegrationException.builder()
            .kind(IntegrationFailureKind.INVALID_RESPONSE)
            .message("Outlook attachments require unique stable IDs")
            .build();
      }
      targets.add(
          new IntakeTarget(
              OutlookAttachmentIdentity.sourceId(parentId, attachment.id()),
              parentId,
              attachment.id(),
              attachment.name(),
              OutlookAttachmentIdentity.label(message.subject(), attachment.name())));
    }
    return List.copyOf(targets);
  }

  MessageContent fetchMessageBody(String messageId) {
    Optional<InboxArtifact> source =
        inboxItemStore
            .findBySourceIdentity(ExpenseSource.OUTLOOK_EMAIL, messageId)
            .flatMap(OutlookRentalEmailLoader::outlookArtifact);
    if (source.isPresent()) {
      return fetchMessageContent(source.get().getExternalId(), source.get().getTextValue());
    }
    return fetchMessageContent(messageId, null);
  }

  MessageContent fetchMessageContent(String messageId, String attachmentId) {
    return outlookMail
        .getMessage(messageId, true)
        .map(message -> messageContent(message, attachmentId))
        .orElseGet(() -> new MessageContent("", "", ""));
  }

  MessageContent requireMessageContent(String messageId, String attachmentId) {
    return outlookMail
        .getMessage(messageId, true)
        .map(message -> messageContent(message, attachmentId))
        .orElseThrow(() ->
            IntegrationException.builder()
                .kind(IntegrationFailureKind.NOT_FOUND)
                .message("Source email no longer exists")
                .build());
  }

  private MessageContent messageContent(OutlookMessage message, String attachmentId) {
    MessageContent base = toMessageContent(message);
    if (StringUtils.isBlank(attachmentId)) {
      return base;
    }
    OutlookAttachment attachment =
        message.attachments().stream()
            .filter(candidate -> attachmentId.equals(candidate.id()))
            .filter(this::isSupportedAttachment)
            .findFirst()
            .orElseThrow(() ->
                new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Outlook attachment not found: " + attachmentId));
    String attachmentText =
        pdfExtractorService.extractText(attachment.contentBytes(), attachment.name());
    String body =
        base.body()
            + "\n\n[Attachment: "
            + StringUtils.defaultIfBlank(attachment.name(), "Attachment")
            + "]\n"
            + attachmentText;
    return new MessageContent(
        OutlookAttachmentIdentity.label(base.subject(), attachment.name()),
        body.trim(),
        base.receivedDate());
  }

  private static MessageContent toMessageContent(OutlookMessage message) {
    String plainText = HtmlTextExtractor.extractPlainText(message.body());
    String receivedDate =
        Optional.ofNullable(message.receivedAt()).map(dt -> dt.toLocalDate().toString()).orElse("");
    return new MessageContent(message.subject(), plainText, receivedDate);
  }

  private boolean isSupportedAttachment(OutlookAttachment attachment) {
    if (attachment.inline()) {
      return false;
    }
    String contentType =
        StringUtils.defaultString(attachment.contentType()).toLowerCase(Locale.ROOT);
    if (SUPPORTED_ATTACHMENT_CONTENT_TYPES.contains(contentType)) {
      return true;
    }
    String name = StringUtils.defaultString(attachment.name()).toLowerCase(Locale.ROOT);
    return SUPPORTED_ATTACHMENT_EXTENSIONS.stream().anyMatch(name::endsWith);
  }
}
