package com.bookie.intake.sources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bookie.catalog.category.domain.TransactionDirection;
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
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ReceiptArchiverTest {

  private static final Clock CLOCK =
      Clock.fixed(Instant.parse("2026-09-22T19:00:00Z"), ZoneOffset.UTC);
  private static final byte[] SAMPLE_BYTES = "abc".getBytes(StandardCharsets.UTF_8);
  private static final String SAMPLE_SHA =
      "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

  @Mock private OneDrivePort oneDrive;
  @Mock private ReceiptHashRepository receiptHashRepository;
  @Mock private LedgerImportReferenceQuery ledgerImportReferenceQuery;
  @Mock private LedgerTransactionService ledgerTransactionService;

  private ReceiptArchiver archiver;

  @BeforeEach
  void setUp() {
    archiver =
        new ReceiptArchiver(
            CLOCK,
            oneDrive,
            receiptHashRepository,
            ledgerImportReferenceQuery,
            ledgerTransactionService);
  }

  @Nested
  class HasReceiptChecksum {

    @Test
    void handlesBlankExpectedNullStreamMatchMismatchAndIoFailure() {
      assertThat(archiver.hasReceiptChecksum("r1", " ")).isFalse();

      when(oneDrive.download("r-null")).thenReturn(null);
      assertThat(archiver.hasReceiptChecksum("r-null", SAMPLE_SHA)).isFalse();

      when(oneDrive.download("r-ok")).thenReturn(new ByteArrayInputStream(SAMPLE_BYTES));
      assertThat(archiver.hasReceiptChecksum("r-ok", SAMPLE_SHA)).isTrue();

      when(oneDrive.download("r-bad")).thenReturn(new ByteArrayInputStream(SAMPLE_BYTES));
      assertThat(archiver.hasReceiptChecksum("r-bad", "0".repeat(64))).isFalse();

      when(oneDrive.download("r-io")).thenReturn(failingStream());
      assertThatThrownBy(() -> archiver.hasReceiptChecksum("r-io", SAMPLE_SHA))
          .isInstanceOf(IntegrationException.class)
          .extracting(ex -> ((IntegrationException) ex).getKind())
          .isEqualTo(IntegrationFailureKind.TRANSIENT);
    }
  }

  @Nested
  class MoveTaxesFolderForJob {

    @Test
    void movesWhenItemLookupEmptyOrParentBlankOrRelativePathDiffers() {
      when(oneDrive.getItem("missing-meta")).thenReturn(Optional.empty());
      when(oneDrive.ensureFolder("///bookie/taxes", "2026")).thenReturn("folder-2026");

      archiver.moveTaxesFolderForJob("missing-meta", "///bookie/taxes", 2026);
      verify(oneDrive).move("missing-meta", "folder-2026");

      OneDriveItem blankParent = OneDriveItem.builder().id("blank-p").parentPath(" ").build();
      when(oneDrive.getItem("blank-p")).thenReturn(Optional.of(blankParent));
      when(oneDrive.isAppFolderItem(blankParent)).thenReturn(true);
      when(oneDrive.ensureFolder("taxes", "2026")).thenReturn("f2");

      archiver.moveTaxesFolderForJob("blank-p", "taxes", 2026);
      verify(oneDrive).move("blank-p", "f2");

      OneDriveItem pendingRel =
          OneDriveItem.builder().id("pend").parentPath("/drive/root:/taxes/pending").build();
      when(oneDrive.getItem("pend")).thenReturn(Optional.of(pendingRel));
      when(oneDrive.isAppFolderItem(pendingRel)).thenReturn(true);
      when(oneDrive.appFolderRelativeParentPath(pendingRel))
          .thenReturn(Optional.of("taxes/pending"));

      archiver.moveTaxesFolderForJob("pend", "taxes", 2026);
      verify(oneDrive).move("pend", "f2");
    }

    @Test
    void skipsMoveWhenAppFolderRelativeParentMatchesRelativeOrFullTarget() {
      OneDriveItem relMatch = OneDriveItem.builder().id("i1").parentPath("/p").build();
      when(oneDrive.getItem("i1")).thenReturn(Optional.of(relMatch));
      when(oneDrive.isAppFolderItem(relMatch)).thenReturn(true);
      when(oneDrive.appFolderRelativeParentPath(relMatch)).thenReturn(Optional.of("taxes/2026"));

      archiver.moveTaxesFolderForJob("i1", "bookie/taxes", 2026);

      OneDriveItem fullMatch = OneDriveItem.builder().id("i2").parentPath("/p").build();
      when(oneDrive.getItem("i2")).thenReturn(Optional.of(fullMatch));
      when(oneDrive.isAppFolderItem(fullMatch)).thenReturn(true);
      when(oneDrive.appFolderRelativeParentPath(fullMatch))
          .thenReturn(Optional.of("bookie/taxes/2026"));

      archiver.moveTaxesFolderForJob("i2", "bookie/taxes", 2026);

      verify(oneDrive, never()).move(any(), any());
    }

    @ParameterizedTest
    @ValueSource(
        strings = {
          "\\drive\\apps\\Bookie\\taxes\\2026//",
          "/drive/root:/taxes/2026",
          "/drive/root/bookie/taxes/2026",
          "/drive/root:/bookie/taxes/2026"
        })
    void skipsMoveAcrossRawParentPathVariantsAndMovesWhenUnmatched(String matchingParentPath) {
      OneDriveItem matched = OneDriveItem.builder().id("m").parentPath(matchingParentPath).build();
      when(oneDrive.getItem("m")).thenReturn(Optional.of(matched));
      when(oneDrive.isAppFolderItem(matched)).thenReturn(true);
      when(oneDrive.appFolderRelativeParentPath(matched)).thenReturn(Optional.empty());

      archiver.moveTaxesFolderForJob("m", "bookie/taxes", 2026);
      verify(oneDrive, never()).move(eq("m"), any());

      OneDriveItem unmatched =
          OneDriveItem.builder().id("u").parentPath("/drive/root:/other/2025").build();
      when(oneDrive.getItem("u")).thenReturn(Optional.of(unmatched));
      when(oneDrive.isAppFolderItem(unmatched)).thenReturn(true);
      when(oneDrive.appFolderRelativeParentPath(unmatched)).thenReturn(Optional.empty());
      when(oneDrive.ensureFolder("bookie/taxes", "2026")).thenReturn("f-2026");

      archiver.moveTaxesFolderForJob("u", "bookie/taxes", 2026);
      verify(oneDrive).move("u", "f-2026");
    }

    @Test
    void archivesExternalReceiptsCoveringSameNameDisambiguationUploadAndFailures() {
      OneDriveItem nullStreamExt = OneDriveItem.builder().id("ext-null").name("a.pdf").build();
      when(oneDrive.getItem("ext-null")).thenReturn(Optional.of(nullStreamExt));
      when(oneDrive.isAppFolderItem(nullStreamExt)).thenReturn(false);
      when(oneDrive.download("ext-null")).thenReturn(null);
      assertThatThrownBy(() -> archiver.moveTaxesFolderForJob("ext-null", "bookie/taxes", 2026))
          .isInstanceOf(IntegrationException.class);

      OneDriveItem ioExt = OneDriveItem.builder().id("ext-io").name("a.pdf").build();
      when(oneDrive.getItem("ext-io")).thenReturn(Optional.of(ioExt));
      when(oneDrive.isAppFolderItem(ioExt)).thenReturn(false);
      when(oneDrive.download("ext-io")).thenReturn(failingStream());
      assertThatThrownBy(() -> archiver.moveTaxesFolderForJob("ext-io", "bookie/taxes", 2026))
          .isInstanceOf(IntegrationException.class);

      // Reuses existing same-name archive when checksum matches & hash already stored
      OneDriveItem extSame = OneDriveItem.builder().id("ext-same").name("").build();
      OneDriveItem existingSame =
          OneDriveItem.builder().id("arch-same").name("receipt.pdf").folder(false).build();
      when(oneDrive.getItem("ext-same")).thenReturn(Optional.of(extSame));
      when(oneDrive.isAppFolderItem(extSame)).thenReturn(false);
      when(oneDrive.download("ext-same")).thenReturn(new ByteArrayInputStream(SAMPLE_BYTES));
      when(oneDrive.listChildren("bookie/taxes/2026"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("sub").name("receipt.pdf").folder(true).build(),
                  existingSame));
      when(oneDrive.download("arch-same")).thenReturn(new ByteArrayInputStream(SAMPLE_BYTES));
      when(receiptHashRepository.findBySha256(SAMPLE_SHA))
          .thenReturn(Optional.of(ReceiptHash.builder().sha256(SAMPLE_SHA).build()));
      when(ledgerImportReferenceQuery.findActiveLinks(List.of("ext-same")))
          .thenReturn(
              List.of(
                  new LinkedTransaction("ext-same", 99L, 1L, TransactionDirection.EXPENSE),
                  new LinkedTransaction("ext-same", 99L, 1L, TransactionDirection.EXPENSE)));

      archiver.moveTaxesFolderForJob("ext-same", "bookie/taxes", 2026);
      verify(ledgerTransactionService)
          .repointReceiptAttachment(99L, "arch-same", "receipt.pdf", SAMPLE_SHA);

      // Reuses disambiguated extensionless archive when same-name collides with different bytes
      String disambiguatedNoExt = "scan-" + SAMPLE_SHA.substring(0, 8);
      OneDriveItem extNoExt = OneDriveItem.builder().id("ext-noext").name("scan").build();
      when(oneDrive.getItem("ext-noext")).thenReturn(Optional.of(extNoExt));
      when(oneDrive.isAppFolderItem(extNoExt)).thenReturn(false);
      when(oneDrive.download("ext-noext")).thenReturn(new ByteArrayInputStream(SAMPLE_BYTES));
      when(oneDrive.listChildren("taxes/2026"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("collide").name("scan").folder(false).build(),
                  OneDriveItem.builder()
                      .id("disambig-ok")
                      .name(disambiguatedNoExt)
                      .folder(false)
                      .build()));
      when(oneDrive.download("collide"))
          .thenReturn(new ByteArrayInputStream("other".getBytes(StandardCharsets.UTF_8)));
      when(oneDrive.download("disambig-ok")).thenReturn(new ByteArrayInputStream(SAMPLE_BYTES));
      when(ledgerImportReferenceQuery.findActiveLinks(List.of("ext-noext"))).thenReturn(List.of());

      archiver.moveTaxesFolderForJob("ext-noext", "taxes", 2026);

      // Uploads disambiguated dotted name when both same-name and disambiguated fail checksum
      String disambiguatedPdf = "inv-" + SAMPLE_SHA.substring(0, 8) + ".pdf";
      OneDriveItem extUpload = OneDriveItem.builder().id("ext-up").name("inv.pdf").build();
      OneDriveItem uploaded =
          OneDriveItem.builder().id("uploaded-id").name(disambiguatedPdf).build();
      when(oneDrive.getItem("ext-up")).thenReturn(Optional.of(extUpload));
      when(oneDrive.isAppFolderItem(extUpload)).thenReturn(false);
      when(oneDrive.download("ext-up")).thenReturn(new ByteArrayInputStream(SAMPLE_BYTES));
      when(oneDrive.listChildren("taxes/2025"))
          .thenReturn(
              List.of(
                  OneDriveItem.builder().id("c1").name("inv.pdf").folder(false).build(),
                  OneDriveItem.builder().id("c2").name(disambiguatedPdf).folder(false).build()));
      when(oneDrive.download("c1"))
          .thenReturn(new ByteArrayInputStream("x".getBytes(StandardCharsets.UTF_8)));
      when(oneDrive.download("c2"))
          .thenReturn(new ByteArrayInputStream("y".getBytes(StandardCharsets.UTF_8)));
      when(oneDrive.upload(eq("taxes/2025/" + disambiguatedPdf), any())).thenReturn(uploaded);
      when(receiptHashRepository.findBySha256(SAMPLE_SHA)).thenReturn(Optional.empty());
      when(ledgerImportReferenceQuery.findActiveLinks(List.of("ext-up"))).thenReturn(List.of());

      archiver.moveTaxesFolderForJob("ext-up", "taxes", 2025);
      verify(receiptHashRepository).save(any(ReceiptHash.class));
    }
  }

  private static InputStream failingStream() {
    return new InputStream() {
      @Override
      public int read() throws IOException {
        throw new IOException("boom");
      }

      @Override
      public int read(byte[] b, int off, int len) throws IOException {
        throw new IOException("boom");
      }
    };
  }
}
