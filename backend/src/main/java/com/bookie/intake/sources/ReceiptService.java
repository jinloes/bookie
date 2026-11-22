package com.bookie.intake.sources;

import com.bookie.intake.application.InboxCommands;
import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxState;
import com.bookie.intake.sources.ReceiptDirectoryScanner.Links;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.application.LedgerImportReferenceQuery.LinkedTransaction;
import com.bookie.ledger.application.LedgerTransactionService;
import com.bookie.ledger.domain.ExpenseSource;
import jakarta.transaction.Transactional;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

/**
 * Manages PDF receipt files stored in OneDrive.
 *
 * <p>Uploaded receipts land in {@code {base}/pending/}. After the associated transaction commits,
 * {@link #moveTaxesFolderForJob} relocates the file to {@code {base}/{year}/} using the transaction
 * date's year, through a durable MOVE_RECEIPT job (scheduled by an inbox save, or by {@link
 * ReceiptFilingListener} for a manual entry). OneDrive moves preserve the item ID, so the stored
 * attachment ID remains valid after the move.
 *
 * <p>{@link #listReceipts()} also scans any additional folders configured via {@link
 * #updateReceiptsImportFolders(List)} — this lets receipts placed directly into OneDrive by
 * something other than Bookie (e.g. a phone scanning app) show up for parsing without first being
 * re-uploaded through the app.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReceiptService {

  private static final Set<InboxState> DISMISSIBLE =
      EnumSet.of(
          InboxState.RECEIVED,
          InboxState.QUEUED,
          InboxState.PROCESSING,
          InboxState.READY,
          InboxState.FAILED);

  private final Clock clock;
  private final OneDrivePort oneDrive;
  private final OutlookAuthorization outlookAuthorization;
  private final OutlookSettingsRepository outlookSettingsRepository;
  private final ReceiptHashRepository receiptHashRepository;
  private final LedgerImportReferenceQuery ledgerImportReferenceQuery;
  private final LedgerTransactionService ledgerTransactionService;
  private final InboxItemStore inboxItemStore;
  // Resolved lazily: inbox commands import Venmo statements through this service.
  private final ObjectProvider<InboxCommands> inboxCommands;
  private final ReceiptArchiver receiptArchiver;
  private final ReceiptDirectoryScanner receiptDirectoryScanner;

  public boolean isConnected() {
    return outlookAuthorization.isConnected();
  }

  /** Returns the configured base folder path (e.g., {@code "bookie/taxes"}). */
  public String getReceiptsFolderBase() {
    return outlookSettingsRepository
        .findById(1L)
        .map(OutlookSettings::getReceiptsFolderBase)
        .filter(StringUtils::isNotBlank)
        .orElse(OutlookSettings.DEFAULT_RECEIPTS_FOLDER);
  }

  /** Updates the base folder path where receipts are stored in OneDrive. */
  public void updateReceiptsFolderBase(String folderBase) {
    OutlookSettings settings =
        outlookSettingsRepository
            .findById(1L)
            .orElseGet(() ->
                OutlookSettings.builder()
                    .id(1L)
                    .folderSettings(new ArrayList<>())
                    .receiptsFolderBase(OutlookSettings.DEFAULT_RECEIPTS_FOLDER)
                    .build());
    settings.setReceiptsFolderBase(folderBase);
    outlookSettingsRepository.save(settings);
  }

  /** Returns the additional OneDrive folders (outside the managed base) scanned for receipts. */
  public List<String> getReceiptsImportFolders() {
    return outlookSettingsRepository
        .findById(1L)
        .map(OutlookSettings::getReceiptsImportFolders)
        .orElse(List.of());
  }

  /**
   * Updates the additional OneDrive folders scanned for receipts already placed there (e.g. by a
   * phone scanning app), separate from the app-managed {@code {base}/pending} upload folder.
   */
  public void updateReceiptsImportFolders(List<String> importFolders) {
    List<String> cleaned =
        CollectionUtils.emptyIfNull(importFolders).stream()
            .map(String::trim)
            .filter(StringUtils::isNotBlank)
            .distinct()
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
    settings.setReceiptsImportFolders(new ArrayList<>(cleaned));
    outlookSettingsRepository.save(settings);
  }

  /**
   * Uploads a PDF receipt to the pending folder ({@code {base}/pending/}).
   *
   * <p>Duplicate detection uses a two-step strategy:
   *
   * <ol>
   *   <li><b>Content hash (primary):</b> the SHA-256 of the raw bytes is checked against the {@code
   *       receipt_hashes} table. This catches duplicates regardless of filename and works for files
   *       that have already been moved to a year subfolder.
   *   <li><b>Pending folder by name:</b> checks the pending folder for a file with the same name,
   *       as a fallback for receipts uploaded before hash tracking was introduced.
   * </ol>
   *
   * If a duplicate is found, the existing {@link ReceiptDto} is returned with {@code
   * duplicate=true} and no upload is performed.
   */
  public UploadReceiptResponse uploadReceipt(String filename, byte[] content) {
    String sha256 = sha256Hex(content);

    Optional<ReceiptHash> existingHash = receiptHashRepository.findBySha256(sha256);
    if (existingHash.isPresent()) {
      String driveItemId = existingHash.get().getDriveItemId();
      Links links = receiptDirectoryScanner.links(List.of(driveItemId));
      Long expenseId = links.expenseId(driveItemId);
      Long incomeId = expenseId != null ? null : links.incomeId(driveItemId);
      log.info("Duplicate receipt detected by content hash: {}", filename);
      try {
        Optional<OneDriveItem> item = oneDrive.getItem(driveItemId);
        if (item.isPresent()) {
          return new UploadReceiptResponse(
              ReceiptDirectoryScanner.toDto(item.get(), 0, expenseId, incomeId, true), true);
        }
      } catch (Exception e) {
        log.warn("Could not fetch duplicate item {}: {}", driveItemId, e.getMessage());
      }
      return new UploadReceiptResponse(
          new ReceiptDto(driveItemId, filename, 0, null, null, expenseId, incomeId, true), true);
    }

    String base = getReceiptsFolderBase();
    String pendingPath = base + "/" + ReceiptDirectoryScanner.PENDING_SUBFOLDER;
    Optional<OneDriveItem> inPending = findByName(pendingPath, filename);
    if (inPending.isPresent()) {
      OneDriveItem item = inPending.get();
      Links links = receiptDirectoryScanner.links(List.of(item.id()));
      Long expenseId = links.expenseId(item.id());
      Long incomeId = expenseId != null ? null : links.incomeId(item.id());
      log.info("Duplicate receipt detected by name in pending folder: {}", filename);
      return new UploadReceiptResponse(
          ReceiptDirectoryScanner.toDto(item, 0, expenseId, incomeId, true), true);
    }

    OneDriveItem uploaded =
        oneDrive.upload(pendingPath + "/" + filename, new ByteArrayInputStream(content));

    receiptHashRepository.save(
        ReceiptHash.builder()
            .sha256(sha256)
            .driveItemId(uploaded.id())
            .uploadedAt(LocalDateTime.now(clock))
            .build());
    log.info("Uploaded receipt to pending: {}", filename);
    return new UploadReceiptResponse(
        ReceiptDirectoryScanner.toDto(uploaded, 0, null, null, true), false);
  }

  static String sha256Hex(byte[] content) {
    return ReceiptArchiver.sha256Hex(content);
  }

  /**
   * Idempotently files a receipt for a durable job. Items inside Bookie's app folder are moved into
   * {@code {base}/{year}}; items discovered from read-only external import folders are copied into
   * {@code {base}/{year}} inside the app folder while leaving the external scanner file untouched.
   */
  public void moveTaxesFolderForJob(String itemId, int year) {
    receiptArchiver.moveTaxesFolderForJob(itemId, getReceiptsFolderBase(), year);
  }

  /** Verifies the current remote bytes before a durable receipt move. */
  public boolean hasReceiptChecksum(String itemId, String expectedSha256) {
    return receiptArchiver.hasReceiptChecksum(itemId, expectedSha256);
  }

  /**
   * Best-effort {@link #moveTaxesFolderForJob}: a failure is logged and the file stays in pending.
   *
   * <p>OneDrive moves preserve the item ID, so a stored attachment ID does not need to change after
   * this call.
   */
  public void moveTaxesFolder(String itemId, int year) {
    String base = getReceiptsFolderBase();
    String targetPath = base + "/" + year;
    try {
      moveTaxesFolderForJob(itemId, year);
      log.info("Moved receipt {} to {}", itemId, targetPath);
    } catch (Exception e) {
      // Non-fatal: the expense is already saved, and the receipt is still accessible in
      // the pending folder via the same item ID.
      log.warn(
          "Could not move receipt {} to {} — expense saved, file stays in pending: {}",
          itemId,
          targetPath,
          e.getMessage());
    }
  }

  /**
   * Lists all receipts from both the pending folder and all year subfolders, annotated with their
   * linked expense IDs.
   */
  public List<ReceiptDto> listReceipts() {
    return receiptDirectoryScanner.listReceipts(
        getReceiptsFolderBase(), getReceiptsImportFolders());
  }

  /** Returns the raw content stream for the given OneDrive item. */
  public InputStream getReceiptContent(String itemId) {
    return oneDrive.download(itemId);
  }

  /** Returns the filename of the given OneDrive item, or {@code null} if not found. */
  public String getReceiptName(String itemId) {
    try {
      return oneDrive.getItem(itemId).map(OneDriveItem::name).orElse(null);
    } catch (Exception e) {
      log.warn("Could not fetch receipt name for {}: {}", itemId, e.getMessage());
      return null;
    }
  }

  /**
   * Deletes a receipt and all associated data.
   *
   * <p>In order:
   *
   * <ol>
   *   <li>Removes the file from OneDrive (best-effort; logs a warning on failure).
   *   <li>Deletes the ledger transactions that attach the receipt, if any.
   *   <li>Dismisses any active inbox item parsing the receipt.
   *   <li>Removes the content-hash record so the file can be re-uploaded later.
   * </ol>
   */
  @Transactional
  public void deleteReceipt(String itemId) {
    try {
      oneDrive.delete(itemId);
      log.info("Deleted OneDrive item {}", itemId);
    } catch (Exception e) {
      log.warn("Could not delete OneDrive item {}: {}", itemId, e.getMessage());
    }

    ledgerImportReferenceQuery.findActiveLinks(List.of(itemId)).stream()
        .map(LinkedTransaction::transactionId)
        .distinct()
        .map(ledgerTransactionService::findById)
        .forEach(transaction -> {
          ledgerTransactionService.delete(transaction.getId(), transaction.getVersion());
          log.info("Deleted transaction {} linked to receipt {}", transaction.getId(), itemId);
        });

    inboxItemStore
        .findBySourceIdentity(ExpenseSource.RECEIPT, itemId)
        .filter(item -> DISMISSIBLE.contains(item.getState()))
        .ifPresent(item -> inboxCommands.getObject().dismiss(item.getId()));

    receiptHashRepository.deleteByDriveItemId(itemId);
  }

  private Optional<OneDriveItem> findByName(String folderPath, String filename) {
    if (StringUtils.isBlank(filename)) {
      return Optional.empty();
    }
    return oneDrive.listChildren(folderPath).stream()
        .filter(item -> filename.equalsIgnoreCase(item.name()))
        .findFirst();
  }
}
