package com.bookie.intake.sources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.integrations.IntegrationException;
import com.bookie.integrations.IntegrationFailureKind;
import com.bookie.integrations.onedrive.OneDriveItem;
import com.bookie.integrations.onedrive.OneDrivePort;
import com.bookie.integrations.outlook.OutlookAuthorization;
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.application.LedgerImportReferenceQuery.LinkedTransaction;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReceiptDirectoryScannerTest {

  @Mock private OneDrivePort oneDrive;
  @Mock private OutlookAuthorization outlookAuthorization;
  @Mock private LedgerImportReferenceQuery ledgerImportReferenceQuery;

  private ReceiptDirectoryScanner scanner;

  @BeforeEach
  void setUp() {
    scanner =
        new ReceiptDirectoryScanner(oneDrive, outlookAuthorization, ledgerImportReferenceQuery);
  }

  @Nested
  class ListReceipts {

    @Test
    void returnsEmptyWhenNoFilesExistAndWholeDriveReadDisabled() {
      when(oneDrive.listChildren("bookie/taxes/pending")).thenReturn(List.of());
      when(oneDrive.listChildren("bookie/taxes")).thenReturn(List.of());
      when(oneDrive.listRootChildren("bookie/taxes"))
          .thenThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.NOT_FOUND)
                  .message("missing")
                  .build());
      when(outlookAuthorization.hasWholeDriveRead()).thenReturn(false);

      assertThat(scanner.listReceipts("bookie/taxes", List.of("Scans"))).isEmpty();
    }

    @Test
    void scansManagedLegacyAndExternalFoldersDeduplicatingRedundantCopies() {
      when(oneDrive.listChildren("bookie/taxes/pending"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("sub-p").name("sub").folder(true).build(),
                  OneDriveItem.builder().id("p-exp").name("exp.pdf").folder(false).build()));
      when(oneDrive.listChildren("bookie/taxes"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("loose-inc").name("inc.pdf").folder(false).build(),
                  OneDriveItem.builder().id("pend-dir").name("pending").folder(true).build(),
                  OneDriveItem.builder().id("bad-yr").name("notes").folder(true).build(),
                  OneDriveItem.builder().id("low-yr").name("1999").folder(true).build(),
                  OneDriveItem.builder().id("high-yr").name("2101").folder(true).build(),
                  OneDriveItem.builder().id("yr-2026").name("2026").folder(true).build()));
      when(oneDrive.listChildrenById("yr-2026"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("nested-dir").name("sub").folder(true).build(),
                  OneDriveItem.builder().id("m-2026").name("managed.pdf").folder(false).build()));

      when(oneDrive.listRootChildren("bookie/taxes"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("root-file").name("f.pdf").folder(false).build(),
                  OneDriveItem.builder().id("root-pend").name("pending").folder(true).build(),
                  OneDriveItem.builder().id("root-bad").name("archive").folder(true).build(),
                  OneDriveItem.builder().id("root-2025").name("2025").folder(true).build()));
      when(oneDrive.listChildrenById("root-2025"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("leg-dir").name("sub").folder(true).build(),
                  OneDriveItem.builder().id("m-2026").name("dup.pdf").folder(false).build(),
                  OneDriveItem.builder().id("leg-2025").name("leg.pdf").folder(false).build()));

      when(outlookAuthorization.hasWholeDriveRead()).thenReturn(true);
      when(oneDrive.listRootChildren("Forbidden"))
          .thenThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.RECONNECT_REQUIRED)
                  .statusCode(403)
                  .message("forbidden")
                  .build());
      when(oneDrive.listRootChildren("Scans"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("scan-dir").name("sub").folder(true).build(),
                  OneDriveItem.builder().id("m-2026").name("overlap.pdf").folder(false).build(),
                  OneDriveItem.builder().id("ext-redundant").name("r.pdf").folder(false).build(),
                  OneDriveItem.builder().id("ext-keep").name("keep.pdf").folder(false).build()));

      when(ledgerImportReferenceQuery.findActiveLinks(
              List.of("p-exp", "loose-inc", "m-2026", "leg-2025", "ext-redundant", "ext-keep")))
          .thenReturn(
              List.of(
                  new LinkedTransaction("p-exp", 10L, 1L, TransactionDirection.EXPENSE),
                  new LinkedTransaction("loose-inc", 20L, 1L, TransactionDirection.INCOME),
                  new LinkedTransaction("m-2026", 30L, 1L, TransactionDirection.EXPENSE),
                  new LinkedTransaction("ext-redundant", 30L, 1L, TransactionDirection.EXPENSE),
                  new LinkedTransaction("ext-keep", 40L, 1L, TransactionDirection.EXPENSE)));

      List<ReceiptDto> result = scanner.listReceipts("bookie/taxes", List.of("Forbidden", "Scans"));

      assertThat(result)
          .extracting(ReceiptDto::id)
          .containsExactly("p-exp", "loose-inc", "m-2026", "leg-2025", "ext-keep");
      assertThat(result.get(0).expenseId()).isEqualTo(10L);
      assertThat(result.get(0).incomeId()).isNull();
      assertThat(result.get(1).incomeId()).isEqualTo(20L);
    }

    @Test
    void handlesNullFileIdItemsAndPropagatesNon403IntegrationFailures() {
      when(oneDrive.listChildren("base/pending")).thenReturn(List.of());
      when(oneDrive.listChildren("base")).thenReturn(List.of());
      when(oneDrive.listRootChildren("base")).thenReturn(List.of());
      when(outlookAuthorization.hasWholeDriveRead()).thenReturn(true);
      when(oneDrive.listRootChildren("Scans"))
          .thenReturn(
              List.of(OneDriveItem.builder().id(null).name("anon.pdf").folder(false).build()));

      List<ReceiptDto> nullIdResult = scanner.listReceipts("base", List.of("Scans"));
      assertThat(nullIdResult).hasSize(1);
      assertThat(nullIdResult.get(0).expenseId()).isNull();
      assertThat(nullIdResult.get(0).incomeId()).isNull();

      doThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.RECONNECT_REQUIRED)
                  .statusCode(401)
                  .message("unauthorized")
                  .build())
          .when(oneDrive)
          .listRootChildren("base");
      assertThatThrownBy(() -> scanner.listReceipts("base", List.of()))
          .isInstanceOf(IntegrationException.class);

      doThrow(
              IntegrationException.builder()
                  .kind(IntegrationFailureKind.TRANSIENT)
                  .message("transient")
                  .build())
          .when(oneDrive)
          .listRootChildren("base");
      assertThatThrownBy(() -> scanner.listReceipts("base", List.of()))
          .isInstanceOf(IntegrationException.class);
    }
  }

  @Nested
  class LinksLookup {

    @Test
    void returnsEmptyLinksWithoutQueryingWhenItemIdsEmpty() {
      assertThat(scanner.links(List.of()).expenseId("any")).isNull();
    }
  }
}
