package com.bookie.intake.sources;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.application.LedgerImportReferenceQuery.LinkedTransaction;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class ReceiptDirectoryScanner {

  static final String PENDING_SUBFOLDER = "pending";

  private final OneDrivePort oneDrive;
  private final OutlookAuthorization outlookAuthorization;
  private final LedgerImportReferenceQuery ledgerImportReferenceQuery;

  List<ReceiptDto> listReceipts(String base, List<String> importFolders) {
    Map<String, DriveItemWithYear> filesById = new LinkedHashMap<>();

    for (OneDriveItem file : oneDrive.listChildren(base + "/" + PENDING_SUBFOLDER)) {
      if (file.folder()) {
        continue;
      }
      filesById.put(file.id(), new DriveItemWithYear(file, 0, true));
    }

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
    Set<String> externalCandidateIds = new LinkedHashSet<>();

    if (outlookAuthorization.hasWholeDriveRead()) {
      for (String importFolder : importFolders) {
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
            .collect(Collectors.toUnmodifiableSet());
    Set<String> redundantExternalIds =
        rawLinks.stream()
            .filter(link -> externalCandidateIds.contains(link.externalId()))
            .filter(link -> transactionsWithManagedCopy.contains(link.transactionId()))
            .map(LinkedTransaction::externalId)
            .collect(Collectors.toUnmodifiableSet());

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

  Links links(List<String> driveItemIds) {
    if (driveItemIds.isEmpty()) {
      return new Links(List.of());
    }
    return new Links(ledgerImportReferenceQuery.findActiveLinks(driveItemIds));
  }

  static ReceiptDto toDto(
      OneDriveItem item, int year, Long expenseId, Long incomeId, boolean pending) {
    return new ReceiptDto(
        item.id(), item.name(), year, item.webUrl(), item.created(), expenseId, incomeId, pending);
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

  private static int parseYear(String name) {
    try {
      int year = Integer.parseInt(name);
      return (year >= 2000 && year <= 2100) ? year : -1;
    } catch (NumberFormatException e) {
      return -1;
    }
  }

  record Links(List<LinkedTransaction> links) {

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

  private record DriveItemWithYear(OneDriveItem item, int year, boolean pending) {}
}
