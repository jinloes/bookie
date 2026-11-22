package com.bookie.intake.sources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxArtifact;
import com.bookie.intake.domain.InboxArtifactType;
import com.bookie.intake.domain.InboxItem;
import com.bookie.intake.domain.InboxState;
import com.bookie.integrations.outlook.OutlookFolder;
import com.bookie.integrations.outlook.OutlookMailPort;
import com.bookie.integrations.outlook.OutlookMessage;
import com.bookie.integrations.outlook.OutlookMessageIdentity;
import com.bookie.integrations.outlook.OutlookMessagePage;
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.domain.ExpenseSource;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OutlookRentalEmailLoaderTest {

  @Mock private OutlookMailPort outlookMail;
  @Mock private LedgerImportReferenceQuery ledgerImportReferenceQuery;
  @Mock private OutlookSettingsRepository outlookSettingsRepository;
  @Mock private InboxItemStore inboxItemStore;

  private OutlookRentalEmailLoader loader;

  @BeforeEach
  void setUp() {
    loader =
        new OutlookRentalEmailLoader(
            outlookMail, ledgerImportReferenceQuery, outlookSettingsRepository, inboxItemStore);
  }

  @Nested
  class GetRentalEmails {

    @Test
    void returnsEmptyPageWhenRequestedPageExceedsUnsavedCount() {
      when(outlookSettingsRepository.findById(1L)).thenReturn(Optional.empty());
      when(outlookMail.listFolders(any(), eq(null))).thenReturn(List.of());
      when(inboxItemStore.findActiveForOutlookMessages(List.of())).thenReturn(List.of());
      when(inboxItemStore.findSavedForOutlookImmutableIds(List.of())).thenReturn(List.of());
      when(ledgerImportReferenceQuery.findSavedParentExternalIds(
              ExpenseSource.OUTLOOK_EMAIL.name(), List.of()))
          .thenReturn(Set.of());

      OutlookEmailsPage page = loader.getRentalEmails(1, 2026);

      assertThat(page.emails()).isEmpty();
      assertThat(page.page()).isEqualTo(1);
      assertThat(page.hasMore()).isFalse();
    }

    @Test
    void paginatesDeduplicatesSortsAndAggregatesAllInboxStates() {
      FolderSetting expandedWithActivity = new FolderSetting("f-act", true, 7L);
      FolderSetting unexpandedRental = new FolderSetting("f-rent", false, null);
      FolderSetting blankSetting = new FolderSetting(" ", true, null);
      OutlookSettings settings =
          OutlookSettings.builder()
              .id(1L)
              .folderSettings(
                  Arrays.asList(null, blankSetting, expandedWithActivity, unexpandedRental))
              .build();
      when(outlookSettingsRepository.findById(1L)).thenReturn(Optional.of(settings));
      when(outlookMail.listChildFolders("f-act", null))
          .thenReturn(List.of(new OutlookFolder("", "Blank"), new OutlookFolder("f-sub", "Sub")));

      List<OutlookMessage> batch =
          IntStream.rangeClosed(1, 11)
              .mapToObj(i ->
                  message(
                      "m-" + i,
                      "imm-" + i,
                      OffsetDateTime.of(2026, 1, i, 12, 0, 0, 0, ZoneOffset.UTC)))
              .toList();
      when(outlookMail.listMessages(eq("f-act"), any()))
          .thenReturn(new OutlookMessagePage(batch.subList(0, 6), "next-link"));
      when(outlookMail.listNextMessages("next-link"))
          .thenReturn(new OutlookMessagePage(batch.subList(6, 11), null));
      when(outlookMail.listMessages(eq("f-sub"), any())).thenReturn(null);
      // Duplicate m-11 in second folder plus fallback-to-immutable ID with null receivedAt
      OutlookMessage duplicate =
          message("m-11", "imm-11", OffsetDateTime.of(2026, 1, 11, 12, 0, 0, 0, ZoneOffset.UTC));
      OutlookMessage immutableOnly =
          new OutlookMessage(
              new OutlookMessageIdentity(null, "imm-only"),
              "Subj",
              "a@b.com",
              null,
              "p",
              "b",
              "f",
              List.of());
      when(outlookMail.listMessages(eq("f-rent"), any()))
          .thenReturn(new OutlookMessagePage(List.of(duplicate, immutableOnly), null));

      InboxItem processingItem =
          itemWithArtifacts(
              101L,
              "fallback",
              null,
              InboxState.PROCESSING,
              InboxArtifact.builder().type(InboxArtifactType.RECEIPT).externalId("x").build(),
              InboxArtifact.builder().type(InboxArtifactType.OUTLOOK_EMAIL).externalId(" ").build(),
              InboxArtifact.builder()
                  .type(InboxArtifactType.OUTLOOK_EMAIL)
                  .externalId("m-11")
                  .build());
      InboxItem failedItem = itemWithArtifacts(102L, "m-10", null, InboxState.FAILED);
      InboxItem readyItem = itemWithArtifacts(103L, "m-9", null, InboxState.READY);
      when(inboxItemStore.findActiveForOutlookMessages(any()))
          .thenReturn(List.of(processingItem, failedItem, readyItem));
      when(inboxItemStore.findSavedForOutlookImmutableIds(any())).thenReturn(List.of());
      when(ledgerImportReferenceQuery.findSavedParentExternalIds(
              eq(ExpenseSource.OUTLOOK_EMAIL.name()), any()))
          .thenReturn(Set.of());

      OutlookEmailsPage firstPage = loader.getRentalEmails(0, 2026);
      OutlookEmailsPage secondPage = loader.getRentalEmails(1, 2026);

      assertThat(firstPage.hasMore()).isTrue();
      assertThat(firstPage.emails()).hasSize(10);
      assertThat(firstPage.emails().get(0).id()).isEqualTo("m-11");
      assertThat(firstPage.emails().get(0).activityId()).isEqualTo(7L);
      assertThat(firstPage.emails().get(0).inboxItemId()).isEqualTo(101L);
      assertThat(firstPage.emails().get(0).inboxState()).isEqualTo("PROCESSING");
      assertThat(firstPage.emails().get(1).inboxState()).isEqualTo("FAILED");
      assertThat(firstPage.emails().get(2).inboxState()).isEqualTo("READY");
      assertThat(firstPage.emails().get(3).inboxState()).isNull();
      assertThat(secondPage.hasMore()).isFalse();
      assertThat(secondPage.emails())
          .extracting(OutlookEmail::id)
          .containsExactly("m-1", "imm-only");
    }

    @Test
    void usesDefaultFoldersCapsAtFiveHundredMessagesAndHandlesSavedAndMovedMessages() {
      when(outlookSettingsRepository.findById(1L)).thenReturn(Optional.empty());
      when(outlookMail.listFolders(any(), eq(null)))
          .thenReturn(
              List.of(
                  new OutlookFolder("inbox-id", "Inbox"), new OutlookFolder("taxes-id", "Taxes")));
      when(outlookMail.listChildFolders("taxes-id", null))
          .thenReturn(
              List.of(new OutlookFolder(" ", "Blank"), new OutlookFolder("taxes-2026", "2026")));

      List<OutlookMessage> fiveHundred =
          IntStream.rangeClosed(1, 500)
              .mapToObj(i ->
                  message(
                      "cap-" + i, null, OffsetDateTime.of(2026, 2, 1, 0, 0, 0, 0, ZoneOffset.UTC)))
              .toList();
      when(outlookMail.listMessages(eq("inbox-id"), any()))
          .thenReturn(new OutlookMessagePage(fiveHundred, "page-2"));
      when(outlookMail.listNextMessages("page-2"))
          .thenReturn(
              new OutlookMessagePage(
                  List.of(
                      message(
                          "ignored-501",
                          null,
                          OffsetDateTime.of(2026, 2, 2, 0, 0, 0, 0, ZoneOffset.UTC))),
                  "unused-page-3"));
      when(outlookMail.listMessages(eq("taxes-id"), any()))
          .thenReturn(
              new OutlookMessagePage(
                  List.of(
                      message(
                          "moved-legacy",
                          "imm-moved",
                          OffsetDateTime.of(2026, 3, 1, 0, 0, 0, 0, ZoneOffset.UTC)),
                      message(
                          "saved-but-active",
                          "imm-unmatched",
                          OffsetDateTime.of(2026, 3, 2, 0, 0, 0, 0, ZoneOffset.UTC))),
                  null));
      when(outlookMail.listMessages(eq("taxes-2026"), any()))
          .thenReturn(new OutlookMessagePage(List.of(), null));

      InboxItem activeOnSaved = itemWithArtifacts(201L, "saved-but-active", null, InboxState.READY);
      when(inboxItemStore.findActiveForOutlookMessages(any())).thenReturn(List.of(activeOnSaved));
      InboxItem priorSaved =
          itemWithArtifacts(202L, "old-pre-move-id", "imm-moved", InboxState.SAVED);
      InboxItem unmatchedSaved =
          itemWithArtifacts(203L, "unsaved-parent", "imm-unmatched", InboxState.SAVED);
      when(inboxItemStore.findSavedForOutlookImmutableIds(any()))
          .thenReturn(List.of(priorSaved, unmatchedSaved));
      when(ledgerImportReferenceQuery.findSavedParentExternalIds(
              eq(ExpenseSource.OUTLOOK_EMAIL.name()), any()))
          .thenReturn(Set.of("old-pre-move-id", "saved-but-active"));

      List<OutlookEmail> unqueued = loader.listUnqueuedRentalEmails(2026);

      assertThat(unqueued).hasSize(500);
      assertThat(unqueued)
          .extracting(OutlookEmail::id)
          .doesNotContain("moved-legacy", "saved-but-active", "ignored-501");
      verify(outlookMail, org.mockito.Mockito.never()).listNextMessages("unused-page-3");
    }
  }

  private static OutlookMessage message(
      String legacyId, String immutableId, OffsetDateTime receivedAt) {
    return new OutlookMessage(
        new OutlookMessageIdentity(legacyId, immutableId),
        "Subject " + legacyId,
        "sender@example.com",
        receivedAt,
        "preview",
        "body",
        "folder",
        List.of());
  }

  private static InboxItem itemWithArtifacts(
      Long id,
      String sourceId,
      String immutableSourceId,
      InboxState state,
      InboxArtifact... artifacts) {
    return InboxItem.builder()
        .id(id)
        .sourceId(sourceId)
        .immutableSourceId(immutableSourceId)
        .state(state)
        .artifacts(new LinkedHashSet<>(Arrays.asList(artifacts)))
        .build();
  }
}
