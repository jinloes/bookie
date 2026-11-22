package com.bookie.intake.sources;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.intake.application.InboxItemStore;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.outlook.OutlookFolder;
import com.bookie.integrations.outlook.OutlookMailPort;
import com.bookie.integrations.outlook.OutlookMessageIdentity;
import com.bookie.integrations.outlook.OutlookMoveResult;
import com.bookie.ledger.domain.ExpenseSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Service for interacting with Outlook email via Microsoft Graph API. */
@Slf4j
@Service
@RequiredArgsConstructor
public class OutlookService {

  private final OutlookMailPort outlookMail;
  private final OutlookSettingsRepository outlookSettingsRepository;
  private final ActivityCatalog activityCatalog;
  private final InboxItemStore inboxItemStore;
  private final OutlookRentalEmailLoader rentalEmailLoader;
  private final OutlookMessageContentReader messageContentReader;

  /**
   * Returns a paginated list of rental emails from Outlook for the given year.
   *
   * @param page zero-based page index
   * @param year calendar year to filter by; defaults to current year if not specified
   * @return the page of rental emails
   */
  public OutlookEmailsPage getRentalEmails(int page, int year) {
    return rentalEmailLoader.getRentalEmails(page, year);
  }

  /**
   * Returns all unsaved Outlook emails for {@code year} that do not yet have an active inbox item,
   * scanning configured folders once instead of re-fetching every folder per UI page.
   */
  public List<OutlookEmail> listUnqueuedRentalEmails(int year) {
    return rentalEmailLoader.listUnqueuedRentalEmails(year);
  }

  /** Available folder entry returned by {@link #getAvailableFolders()}. */
  public record FolderInfo(String id, String displayPath) {}

  /**
   * Returns all top-level mail folders and their immediate children as a flat list with display
   * paths (e.g. "Taxes", "Taxes > 2024"). Child folders are fetched in parallel to reduce latency.
   */
  public List<FolderInfo> getAvailableFolders() {
    List<OutlookFolder> topLevel = outlookMail.listFolders(null, 100);

    return topLevel.stream()
        .flatMap(folder -> {
          List<FolderInfo> items = new ArrayList<>();
          items.add(new FolderInfo(folder.id(), folder.displayName()));
          outlookMail.listChildFolders(folder.id(), 100).stream()
              .map(child ->
                  new FolderInfo(child.id(), folder.displayName() + " > " + child.displayName()))
              .forEach(items::add);
          return items.stream();
        })
        .toList();
  }

  /** Returns the configured folder settings, or an empty list if no settings have been saved. */
  public List<FolderSetting> getConfiguredFolderSettings() {
    return outlookSettingsRepository
        .findById(1L)
        .map(OutlookSettings::getFolderSettings)
        .orElse(List.of());
  }

  /** Saves the given folder settings as the configured search folders. */
  public void updateConfiguredFolderSettings(List<FolderSetting> folderSettings) {
    List<FolderSetting> validatedSettings =
        CollectionUtils.emptyIfNull(folderSettings).stream()
            .filter(Objects::nonNull)
            .peek(setting -> {
              if (setting.getActivityId() != null) {
                activityCatalog.findActiveById(setting.getActivityId());
              }
            })
            .toList();
    OutlookSettings settings =
        outlookSettingsRepository
            .findById(1L)
            .orElseGet(() ->
                OutlookSettings.builder()
                    .id(1L)
                    .folderSettings(new ArrayList<>())
                    .receiptsFolderBase(OutlookSettings.DEFAULT_RECEIPTS_FOLDER)
                    .build());
    settings.setFolderSettings(new ArrayList<>(validatedSettings));
    outlookSettingsRepository.save(settings);
  }

  /** Move settings returned by {@link #getMoveSettings()}. */
  public record MoveSettings(boolean enabled, String folderId) {}

  /** Returns the current auto-move settings. Defaults to disabled when no settings exist. */
  public MoveSettings getMoveSettings() {
    return outlookSettingsRepository
        .findById(1L)
        .map(s -> new MoveSettings(s.isAutoMoveEnabled(), s.getMoveDestinationFolderId()))
        .orElse(new MoveSettings(false, null));
  }

  /** Saves the auto-move toggle and destination folder. */
  public void updateMoveSettings(boolean enabled, String folderId) {
    OutlookSettings settings =
        outlookSettingsRepository
            .findById(1L)
            .orElseGet(() ->
                OutlookSettings.builder()
                    .id(1L)
                    .folderSettings(new ArrayList<>())
                    .receiptsFolderBase(OutlookSettings.DEFAULT_RECEIPTS_FOLDER)
                    .build());
    settings.setAutoMoveEnabled(enabled);
    settings.setMoveDestinationFolderId(folderId);
    outlookSettingsRepository.save(settings);
  }

  /**
   * Throws {@code 400 Bad Request} when the source is an Outlook email, auto-move is enabled, and
   * no destination folder has been configured. Call this before persisting the expense/income so
   * the save fails cleanly rather than after the record is committed.
   */
  public void validateEmailAutoMove(ExpenseSource sourceType) {
    if (sourceType != ExpenseSource.OUTLOOK_EMAIL) {
      return;
    }
    MoveSettings settings = getMoveSettings();
    if (settings.enabled() && StringUtils.isBlank(settings.folderId())) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Auto-move is enabled but no destination folder is configured");
    }
  }

  /**
   * Moves the Outlook message to the configured destination folder when auto-move is enabled.
   *
   * @return the original persisted message ID after a move, or empty if no move was needed. The
   *     immutable identity remains available through {@link #moveEmailIdentityIfConfigured(String)}
   *     without overwriting the legacy source ID.
   */
  public Optional<String> moveEmailIfConfigured(String messageId) {
    return moveEmailIdentityIfConfigured(messageId)
        .filter(result -> result.status() == OutlookMoveResult.Status.MOVED)
        .map(ignored -> messageId);
  }

  /** Returns a completed move, including the immutable ID, without rewriting the legacy ID. */
  public Optional<OutlookMoveResult> moveEmailIdentityIfConfigured(String messageId) {
    return moveEmailIdentityIfConfigured(OutlookMessageIdentity.unresolved(messageId));
  }

  /** Moves by durable identity while retaining the original legacy ID for compatibility. */
  public Optional<OutlookMoveResult> moveEmailIdentityIfConfigured(
      OutlookMessageIdentity messageIdentity) {
    return outlookSettingsRepository
        .findById(1L)
        .filter(
            s -> s.isAutoMoveEnabled() && StringUtils.isNotBlank(s.getMoveDestinationFolderId()))
        .map(s -> moveEmail(messageIdentity, s.getMoveDestinationFolderId()));
  }

  private OutlookMoveResult moveEmail(OutlookMessageIdentity messageIdentity, String folderId) {
    try {
      OutlookMoveResult result = outlookMail.moveToFolder(messageIdentity, folderId);
      if (result.status() == OutlookMoveResult.Status.ALREADY_AT_DESTINATION) {
        log.debug(
            "moveEmail: message {} already in folder {}, skipping",
            messageIdentity.durableId(),
            folderId);
      }
      return result;
    } catch (IntegrationException e) {
      if (e.getKind() == IntegrationFailureKind.RECONNECT_REQUIRED) {
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Outlook reconnection required");
      }
      throw e;
    }
  }

  public record IntakeTarget(
      String sourceId,
      String outlookMessageId,
      String attachmentId,
      String attachmentName,
      String subject) {}

  /** Holds the subject, plain-text body, and received date (YYYY-MM-DD) of an email message. */
  public record MessageContent(String subject, String body, String receivedDate) {}

  public List<IntakeTarget> discoverIntakeTargets(String messageId) {
    return messageContentReader.discoverIntakeTargets(messageId);
  }

  /**
   * Fetches the subject and plain-text body of a message by ID.
   *
   * @param messageId the Outlook message ID
   * @return the message content
   */
  public MessageContent fetchMessageBody(String messageId) {
    return messageContentReader.fetchMessageBody(messageId);
  }

  public MessageContent fetchMessageContent(String messageId, String attachmentId) {
    return messageContentReader.fetchMessageContent(messageId, attachmentId);
  }

  /**
   * Like {@link #fetchMessageContent} but fails with a non-retryable {@code NOT_FOUND} when the
   * message no longer exists, so a re-parse never replaces a proposal with an empty document.
   */
  public MessageContent requireMessageContent(String messageId, String attachmentId) {
    return messageContentReader.requireMessageContent(messageId, attachmentId);
  }

  public boolean hasPendingItems(String outlookMessageId) {
    return !inboxItemStore.findActiveForOutlookMessages(List.of(outlookMessageId)).isEmpty();
  }
}
