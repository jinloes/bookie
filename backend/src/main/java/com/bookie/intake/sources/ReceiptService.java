package com.bookie.intake.sources;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.intake.application.InboxCommands;
import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxState;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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

  private final Clock clock;

  private static final String PENDING_SUBFOLDER = "pending";
  private static final Set<InboxState> DISMISSIBLE =
      EnumSet.of(
          InboxState.RECEIVED,
          InboxState.QUEUED,
          InboxState.PROCESSING,
          InboxState.READY,
          InboxState.FAILED);

  private final OneDrivePort oneDrive;
  private final OutlookAuthorization outlookAuthorization;
  private final OutlookSettingsRepository outlookSettingsRepository;
  private final ReceiptHashRepository receiptHashRepository;
  private final LedgerImportReferenceQuery ledgerImportReferenceQuery;
  private final LedgerTransactionService ledgerTransactionService;
  private final InboxItemStore inboxItemStore;
  // Resolved lazily: inbox commands import Venmo statements through this service.
  private final ObjectProvider<InboxCommands> inboxCommands;

  public boolean isConnected() {
    return outlookAuthorization.isConnected();
  }

  private static String sha256Hex(InputStream content) throws java.io.IOException {
    try {
      MessageDigest digest = MessageDigest.getInstance("SHA-256");
      byte[] buffer = new byte[8192];
      int read;
      while ((read = content.read(buffer)) != -1) {
        digest.update(buffer, 0, read);
      }
      return HexFormat.of().formatHex(digest.digest());
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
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

    // Primary check: content hash — catches duplicates regardless of filename or folder location
    Optional<ReceiptHash> existingHash = receiptHashRepository.findBySha256(sha256);
    if (existingHash.isPresent()) {
      String driveItemId = existingHash.get().getDriveItemId();
      Links links = links(List.of(driveItemId));
      Long expenseId = links.expenseId(driveItemId);
      Long incomeId = expenseId != null ? null : links.incomeId(driveItemId);
      log.info("Duplicate receipt detected by content hash: {}", filename);
      try {
        Optional<OneDriveItem> item = oneDrive.getItem(driveItemId);
        if (item.isPresent()) {
          return new UploadReceiptResponse(toDto(item.get(), 0, expenseId, incomeId, true), true);
        }
      } catch (Exception e) {
        log.warn("Could not fetch duplicate item {}: {}", driveItemId, e.getMessage());
      }
      return new UploadReceiptResponse(
          new ReceiptDto(driveItemId, filename, 0, null, null, expenseId, incomeId, true), true);
    }

    // Fallback: name-based check in the pending folder (covers pre-hash pending receipts)
    String base = getReceiptsFolderBase();
    String pendingPath = base + "/" + PENDING_SUBFOLDER;
    Optional<OneDriveItem> inPending = findByName(pendingPath, filename);
    if (inPending.isPresent()) {
      OneDriveItem item = inPending.get();
      Links links = links(List.of(item.id()));
      Long expenseId = links.expenseId(item.id());
      Long incomeId = expenseId != null ? null : links.incomeId(item.id());
      log.info("Duplicate receipt detected by name in pending folder: {}", filename);
      return new UploadReceiptResponse(toDto(item, 0, expenseId, incomeId, true), true);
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
    return new UploadReceiptResponse(toDto(uploaded, 0, null, null, true), false);
  }

  static String sha256Hex(byte[] content) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(content);
      return HexFormat.of().formatHex(hash);
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
  }

  /**
   * Idempotently files a receipt for a durable job. Items inside Bookie's app folder are moved into
   * {@code {base}/{year}}; items discovered from read-only external import folders are copied into
   * {@code {base}/{year}} inside the app folder while leaving the external scanner file untouched.
   */
  public void moveTaxesFolderForJob(String itemId, int year) {
    String base = getReceiptsFolderBase();
    String targetPath = base + "/" + year;
    String appRelativeTarget = stripLeadingBookiePrefix(base) + "/" + year;
    Optional<OneDriveItem> current = oneDrive.getItem(itemId);
    if (current.isPresent()) {
      OneDriveItem item = current.get();
      if (!oneDrive.isAppFolderItem(item)) {
        archiveExternalReceiptToYearFolder(item, base, year);
        return;
      }
      if (isAlreadyInYearFolder(item, targetPath, appRelativeTarget)) {
        return;
      }
    }
    String folderId = oneDrive.ensureFolder(base, String.valueOf(year));
    oneDrive.move(itemId, folderId);
  }

  private boolean isAlreadyInYearFolder(
      OneDriveItem item, String targetPath, String appRelativeTarget) {
    if (StringUtils.isBlank(item.parentPath()) || !oneDrive.isAppFolderItem(item)) {
      return false;
    }
    Optional<String> appRel = oneDrive.appFolderRelativeParentPath(item);
    if (appRel.isPresent()) {
      String rel = appRel.get();
      return rel.equalsIgnoreCase(appRelativeTarget) || rel.equalsIgnoreCase(targetPath);
    }
    String path = item.parentPath().replace('\\', '/');
    while (path.endsWith("/")) {
      path = path.substring(0, path.length() - 1);
    }
    String lowerPath = path.toLowerCase(Locale.ROOT);
    String lowerTarget = targetPath.toLowerCase(Locale.ROOT);
    String lowerAppTarget = appRelativeTarget.toLowerCase(Locale.ROOT);
    return lowerPath.endsWith("/" + lowerAppTarget)
        || lowerPath.endsWith(":/" + lowerAppTarget)
        || lowerPath.endsWith("/" + lowerTarget)
        || lowerPath.endsWith(":/" + lowerTarget);
  }

  private void archiveExternalReceiptToYearFolder(
      OneDriveItem externalItem, String base, int year) {
    byte[] bytes;
    try (InputStream stream = oneDrive.download(externalItem.id())) {
      if (stream == null) {
        throw IntegrationException.builder()
            .kind(IntegrationFailureKind.NOT_FOUND)
            .message("External receipt could not be downloaded for archiving: " + externalItem.id())
            .build();
      }
      bytes = stream.readAllBytes();
    } catch (java.io.IOException e) {
      throw IntegrationException.builder()
          .kind(IntegrationFailureKind.TRANSIENT)
          .message("Failed reading external receipt bytes before archiving")
          .cause(e)
          .build();
    }
    String sha256 = sha256Hex(bytes);
    String yearFolderPath = base + "/" + year;
    String desiredName = StringUtils.defaultIfBlank(externalItem.name(), "receipt.pdf");
    OneDriveItem archived = findOrUploadArchiveCopy(yearFolderPath, desiredName, bytes, sha256);
    if (receiptHashRepository.findBySha256(sha256).isEmpty()) {
      receiptHashRepository.save(
          ReceiptHash.builder()
              .sha256(sha256)
              .driveItemId(archived.id())
              .uploadedAt(LocalDateTime.now(clock))
              .build());
    }
    ledgerImportReferenceQuery.findActiveLinks(List.of(externalItem.id())).stream()
        .map(LinkedTransaction::transactionId)
        .distinct()
        .forEach(txId ->
            ledgerTransactionService.repointReceiptAttachment(
                txId, archived.id(), archived.name(), sha256));
  }

  private OneDriveItem findOrUploadArchiveCopy(
      String yearFolderPath, String desiredName, byte[] bytes, String sha256) {
    List<OneDriveItem> existingInYear = oneDrive.listChildren(yearFolderPath);
    Optional<OneDriveItem> sameName =
        existingInYear.stream()
            .filter(child -> !child.folder() && desiredName.equalsIgnoreCase(child.name()))
            .findFirst();
    if (sameName.isPresent() && hasReceiptChecksum(sameName.get().id(), sha256)) {
      return sameName.get();
    }
    String targetName =
        sameName.isPresent() ? disambiguateFileName(desiredName, sha256) : desiredName;
    Optional<OneDriveItem> sameDisambiguated =
        existingInYear.stream()
            .filter(child -> !child.folder() && targetName.equalsIgnoreCase(child.name()))
            .findFirst();
    if (sameDisambiguated.isPresent() && hasReceiptChecksum(sameDisambiguated.get().id(), sha256)) {
      return sameDisambiguated.get();
    }
    return oneDrive.upload(yearFolderPath + "/" + targetName, new ByteArrayInputStream(bytes));
  }

  private static String disambiguateFileName(String filename, String sha256) {
    String suffix = "-" + sha256.substring(0, 8);
    int dot = filename.lastIndexOf('.');
    if (dot > 0) {
      return filename.substring(0, dot) + suffix + filename.substring(dot);
    }
    return filename + suffix;
  }

  private static String stripLeadingBookiePrefix(String path) {
    String normalized = path.replace('\\', '/');
    while (normalized.startsWith("/")) {
      normalized = normalized.substring(1);
    }
    if (normalized.regionMatches(true, 0, "bookie/", 0, 7)) {
      return normalized.substring(7);
    }
    return normalized;
  }

  /** Verifies the current remote bytes before a durable receipt move. */
  public boolean hasReceiptChecksum(String itemId, String expectedSha256) {
    if (StringUtils.isBlank(expectedSha256)) {
      return false;
    }
    try (InputStream content = oneDrive.download(itemId)) {
      return content != null && expectedSha256.equals(sha256Hex(content));
    } catch (java.io.IOException e) {
      throw IntegrationException.builder()
          .kind(IntegrationFailureKind.TRANSIENT)
          .message("Could not checksum receipt before move")
          .cause(e)
          .build();
    }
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
    String base = getReceiptsFolderBase();

    // Use a map keyed by item ID to dedupe in case an import folder overlaps with the managed
    // pending/year folders.
    Map<String, DriveItemWithYear> filesById = new LinkedHashMap<>();

    // Pending folder
    for (OneDriveItem file : oneDrive.listChildren(base + "/" + PENDING_SUBFOLDER)) {
      if (file.folder()) {
        continue;
      }
      filesById.put(file.id(), new DriveItemWithYear(file, 0, true));
    }

    // Year subfolders — plus any loose files sitting directly in the base folder itself (e.g. a
    // file a user drags/drops or copies straight into {base} without knowing about the pending/
    // convention). Those are treated as unorganized, same as the pending folder.
    for (OneDriveItem child : oneDrive.listChildren(base)) {
      if (!child.folder()) {
        filesById.put(child.id(), new DriveItemWithYear(child, 0, true));
        continue;
      }
      if (PENDING_SUBFOLDER.equalsIgnoreCase(child.name())) {
        continue;
      }
      int year = parseYear(child.name());
      if (year < 0) {
        continue;
      }
      for (OneDriveItem file : oneDrive.listChildrenById(child.id())) {
        if (file.folder()) {
          continue;
        }
        filesById.put(file.id(), new DriveItemWithYear(file, year, false));
      }
    }

    // Legacy root year subfolders (read-only fallback for pre-AppFolder receipts when accessible).
    for (OneDriveItem child : listRootChildrenIfPermitted(base)) {
      if (!child.folder() || PENDING_SUBFOLDER.equalsIgnoreCase(child.name())) {
        continue;
      }
      int year = parseYear(child.name());
      if (year < 0) {
        continue;
      }
      for (OneDriveItem file : oneDrive.listChildrenById(child.id())) {
        if (file.folder()) {
          continue;
        }
        filesById.putIfAbsent(file.id(), new DriveItemWithYear(file, year, false));
      }
    }

    Set<String> appAndLegacyIds = Set.copyOf(filesById.keySet());
    Set<String> externalCandidateIds = new java.util.LinkedHashSet<>();

    // Additional import folders — scanned via read-only Files.Read only when granted.
    if (outlookAuthorization.hasWholeDriveRead()) {
      for (String importFolder : getReceiptsImportFolders()) {
        for (OneDriveItem file : listRootChildrenIfPermitted(importFolder)) {
          if (file.folder()) {
            continue;
          }
          if (!filesById.containsKey(file.id())) {
            filesById.put(file.id(), new DriveItemWithYear(file, 0, true));
            externalCandidateIds.add(file.id());
          }
        }
      }
    }

    List<DriveItemWithYear> filesByYear = new ArrayList<>(filesById.values());

    if (filesByYear.isEmpty()) {
      return List.of();
    }

    List<String> driveItemIds =
        filesByYear.stream()
            .map(DriveItemWithYear::item)
            .map(OneDriveItem::id)
            .filter(StringUtils::isNotBlank)
            .distinct()
            .toList();

    List<LinkedTransaction> rawLinks =
        driveItemIds.isEmpty()
            ? List.of()
            : ledgerImportReferenceQuery.findActiveLinks(driveItemIds);
    Set<Long> transactionsWithManagedCopy =
        rawLinks.stream()
            .filter(link -> appAndLegacyIds.contains(link.externalId()))
            .map(LinkedTransaction::transactionId)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    Set<String> redundantExternalIds =
        rawLinks.stream()
            .filter(link -> externalCandidateIds.contains(link.externalId()))
            .filter(link -> transactionsWithManagedCopy.contains(link.transactionId()))
            .map(LinkedTransaction::externalId)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());

    Links links = new Links(rawLinks);

    List<ReceiptDto> receipts = new ArrayList<>(filesByYear.size());
    for (DriveItemWithYear fileWithYear : filesByYear) {
      String fileId = fileWithYear.item().id();
      if (fileId != null && redundantExternalIds.contains(fileId)) {
        continue;
      }
      Long expenseId = fileId != null ? links.expenseId(fileId) : null;
      Long incomeId = expenseId != null || fileId == null ? null : links.incomeId(fileId);
      receipts.add(
          toDto(
              fileWithYear.item(),
              fileWithYear.year(),
              expenseId,
              incomeId,
              fileWithYear.pending()));
    }
    return receipts;
  }

  private List<OneDriveItem> listRootChildrenIfPermitted(String folderPath) {
    try {
      return oneDrive.listRootChildren(folderPath);
    } catch (IntegrationException e) {
      if (e.getKind() == IntegrationFailureKind.NOT_FOUND
          || (e.getKind() == IntegrationFailureKind.RECONNECT_REQUIRED
              && Integer.valueOf(403).equals(e.getStatusCode()))) {
        return List.of();
      }
      throw e;
    }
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

  private Links links(List<String> driveItemIds) {
    if (driveItemIds.isEmpty()) {
      return new Links(List.of());
    }
    return new Links(ledgerImportReferenceQuery.findActiveLinks(driveItemIds));
  }

  /** Active ledger transactions linked to receipts, by OneDrive item ID and direction. */
  private record Links(List<LinkedTransaction> links) {

    Long expenseId(String driveItemId) {
      return first(driveItemId, TransactionDirection.EXPENSE);
    }

    Long incomeId(String driveItemId) {
      return first(driveItemId, TransactionDirection.INCOME);
    }

    private Long first(String driveItemId, TransactionDirection direction) {
      return links.stream()
          .filter(link -> driveItemId.equals(link.externalId()))
          .filter(link -> link.direction() == direction)
          .map(LinkedTransaction::transactionId)
          .findFirst()
          .orElse(null);
    }
  }

  private int parseYear(String name) {
    try {
      int year = Integer.parseInt(name);
      return (year >= 2000 && year <= 2100) ? year : -1;
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  private ReceiptDto toDto(
      OneDriveItem item, int year, Long expenseId, Long incomeId, boolean pending) {
    String uploadedAt = item.created();
    return new ReceiptDto(
        item.id(), item.name(), year, item.webUrl(), uploadedAt, expenseId, incomeId, pending);
  }

  private record DriveItemWithYear(OneDriveItem item, int year, boolean pending) {}
}
