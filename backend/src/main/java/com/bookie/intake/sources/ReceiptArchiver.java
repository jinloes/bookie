package com.bookie.intake.sources;

import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.application.LedgerImportReferenceQuery.LinkedTransaction;
import com.bookie.ledger.application.LedgerTransactionService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReceiptArchiver {

  private final Clock clock;
  private final OneDrivePort oneDrive;
  private final ReceiptHashRepository receiptHashRepository;
  private final LedgerImportReferenceQuery ledgerImportReferenceQuery;
  private final LedgerTransactionService ledgerTransactionService;

  void moveTaxesFolderForJob(String itemId, String base, int year) {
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

  boolean hasReceiptChecksum(String itemId, String expectedSha256) {
    if (StringUtils.isBlank(expectedSha256)) {
      return false;
    }
    try (InputStream content = oneDrive.download(itemId)) {
      return content != null && expectedSha256.equals(sha256Hex(content));
    } catch (IOException e) {
      throw IntegrationException.builder()
          .kind(IntegrationFailureKind.TRANSIENT)
          .message("Could not checksum receipt before move")
          .cause(e)
          .build();
    }
  }

  static String sha256Hex(byte[] content) {
    return HexFormat.of().formatHex(sha256Digest().digest(content));
  }

  static String sha256Hex(InputStream content) throws IOException {
    MessageDigest digest = sha256Digest();
    byte[] buffer = new byte[8192];
    int read;
    while ((read = content.read(buffer)) != -1) {
      digest.update(buffer, 0, read);
    }
    return HexFormat.of().formatHex(digest.digest());
  }

  private static MessageDigest sha256Digest() {
    try {
      return MessageDigest.getInstance("SHA-256");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 not available", e);
    }
  }

  private boolean isAlreadyInYearFolder(
      OneDriveItem item, String targetPath, String appRelativeTarget) {
    if (StringUtils.isBlank(item.parentPath())) {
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
    } catch (IOException e) {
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
}
