package com.bookie.intake.sources;

import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxArtifact;
import com.bookie.intake.domain.InboxArtifactType;
import com.bookie.intake.domain.InboxItem;
import com.bookie.integrations.outlook.OutlookFolder;
import com.bookie.integrations.outlook.OutlookMailPort;
import com.bookie.integrations.outlook.OutlookMessage;
import com.bookie.integrations.outlook.OutlookMessagePage;
import com.bookie.integrations.outlook.OutlookMessageQuery;
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.domain.ExpenseSource;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.commons.collections4.CollectionUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class OutlookRentalEmailLoader {

  private static final int PAGE_SIZE = 10;
  private static final int GRAPH_FETCH_SIZE = 100;
  private static final int MAX_MESSAGES_PER_FOLDER = 500;
  private static final String FOLDER_DISPLAY_FILTER =
      "displayName eq 'inbox' or displayName eq 'Rent Expenses' or displayName eq 'Taxes'";
  // receivedDateTime must appear before categories in the filter because the Graph API requires
  // any property used in $orderby to appear first in $filter, or it returns InefficientFilter.
  private static final String RENTAL_CATEGORY_FILTER_TEMPLATE =
      "receivedDateTime ge %d-01-01T00:00:00Z"
          + " and receivedDateTime lt %d-01-01T00:00:00Z"
          + " and categories/any(c:c eq 'Rental')";
  private static final String INTAKE_DATE_FILTER_TEMPLATE =
      "receivedDateTime ge %d-01-01T00:00:00Z" + " and receivedDateTime lt %d-01-01T00:00:00Z";

  private final OutlookMailPort outlookMail;
  private final LedgerImportReferenceQuery ledgerImportReferenceQuery;
  private final OutlookSettingsRepository outlookSettingsRepository;
  private final InboxItemStore inboxItemStore;

  OutlookEmailsPage getRentalEmails(int page, int year) {
    List<OutlookEmail> unsaved = loadRentalEmails(year).unsaved();
    int from = page * PAGE_SIZE;
    if (from >= unsaved.size()) {
      return new OutlookEmailsPage(List.of(), page, false);
    }
    int to = Math.min(from + PAGE_SIZE, unsaved.size());
    return new OutlookEmailsPage(unsaved.subList(from, to), page, to < unsaved.size());
  }

  List<OutlookEmail> listUnqueuedRentalEmails(int year) {
    LoadedRentalEmails loaded = loadRentalEmails(year);
    return loaded.unsaved().stream()
        .filter(email -> !loaded.queuedMessageIds().contains(email.id()))
        .toList();
  }

  static Optional<InboxArtifact> outlookArtifact(InboxItem item) {
    return item.getArtifacts().stream()
        .filter(artifact -> artifact.getType() == InboxArtifactType.OUTLOOK_EMAIL)
        .filter(artifact -> StringUtils.isNotBlank(artifact.getExternalId()))
        .findFirst();
  }

  private LoadedRentalEmails loadRentalEmails(int year) {
    List<FolderContext> folderContexts = resolveConfiguredFolderContexts();

    // Graph API $orderby applies per-folder only; a client-side sort is required
    // to produce a globally ordered result after merging across folders.
    // Deduplicate by email ID (same email may appear in multiple folders)
    Map<String, FetchedEmail> uniqueEmailsMap =
        folderContexts.stream()
            .flatMap(context -> fetchMessagesFromFolder(context, year).stream())
            .collect(
                Collectors.toMap(
                    fetched -> fetched.email().id(), fetched -> fetched, (first, second) -> first));
    List<FetchedEmail> allFetched =
        uniqueEmailsMap.values().stream()
            .sorted(
                Comparator.comparing((FetchedEmail fetched) -> fetched.email().receivedAt())
                    .reversed())
            .toList();

    List<String> allEmailIds = allFetched.stream().map(fetched -> fetched.email().id()).toList();
    Set<String> queuedMessageIds =
        inboxItemStore.findActiveForOutlookMessages(allEmailIds).stream()
            .map(InboxItem::findOutlookMessageId)
            .flatMap(Optional::stream)
            .collect(Collectors.toSet());
    // Saving moves the message, which changes its legacy ID, so the ledger holds the pre-move ID.
    // Saved items sharing the stable immutable ID recover that ID.
    Map<String, Set<String>> savedParentIdsByImmutableId =
        inboxItemStore
            .findSavedForOutlookImmutableIds(
                allFetched.stream()
                    .map(FetchedEmail::immutableId)
                    .filter(StringUtils::isNotBlank)
                    .distinct()
                    .toList())
            .stream()
            .collect(
                Collectors.groupingBy(
                    InboxItem::getImmutableSourceId,
                    Collectors.flatMapping(
                        item -> item.findOutlookMessageId().stream(), Collectors.toSet())));
    Set<String> lookupIds = new LinkedHashSet<>(allEmailIds);
    savedParentIdsByImmutableId.values().forEach(lookupIds::addAll);
    Set<String> savedMessageIds =
        ledgerImportReferenceQuery.findSavedParentExternalIds(
            ExpenseSource.OUTLOOK_EMAIL.name(), List.copyOf(lookupIds));
    List<OutlookEmail> unsaved =
        allFetched.stream()
            .filter(fetched ->
                !isSaved(fetched, savedMessageIds, savedParentIdsByImmutableId)
                    || queuedMessageIds.contains(fetched.email().id()))
            .map(FetchedEmail::email)
            .toList();
    return new LoadedRentalEmails(unsaved, queuedMessageIds);
  }

  private List<FolderContext> resolveConfiguredFolderContexts() {
    return outlookSettingsRepository
        .findById(1L)
        .map(OutlookSettings::getFolderSettings)
        .map(this::expandFolderSettings)
        .orElseGet(this::resolveDefaultFolderContexts);
  }

  private List<FolderContext> expandFolderSettings(List<FolderSetting> folderSettings) {
    List<FolderContext> contexts = new ArrayList<>();
    for (FolderSetting setting : CollectionUtils.emptyIfNull(folderSettings)) {
      if (setting == null || StringUtils.isBlank(setting.getFolderId())) {
        continue;
      }
      boolean rentalOnly = setting.getActivityId() == null;
      contexts.add(new FolderContext(setting.getFolderId(), setting.getActivityId(), rentalOnly));
      if (setting.isExpandSubfolders()) {
        outlookMail.listChildFolders(setting.getFolderId(), null).stream()
            .map(OutlookFolder::id)
            .filter(StringUtils::isNotBlank)
            .map(id -> new FolderContext(id, setting.getActivityId(), rentalOnly))
            .forEach(contexts::add);
      }
    }
    return contexts;
  }

  private List<FolderContext> resolveDefaultFolderContexts() {
    return outlookMail.listFolders(FOLDER_DISPLAY_FILTER, null).stream()
        .flatMap(folder -> expandDefaultFolderWithChildren(folder).stream())
        .toList();
  }

  private List<FolderContext> expandDefaultFolderWithChildren(OutlookFolder folder) {
    List<FolderContext> contexts = new ArrayList<>();
    contexts.add(new FolderContext(folder.id(), null, true));
    if ("Taxes".equalsIgnoreCase(folder.displayName())) {
      outlookMail.listChildFolders(folder.id(), null).stream()
          .map(OutlookFolder::id)
          .filter(StringUtils::isNotBlank)
          .map(id -> new FolderContext(id, null, true))
          .forEach(contexts::add);
    }
    return contexts;
  }

  private static boolean isSaved(
      FetchedEmail fetched,
      Set<String> savedMessageIds,
      Map<String, Set<String>> savedParentIdsByImmutableId) {
    return savedMessageIds.contains(fetched.email().id())
        || Optional.ofNullable(fetched.immutableId()).map(savedParentIdsByImmutableId::get).stream()
            .flatMap(Set::stream)
            .anyMatch(savedMessageIds::contains);
  }

  private List<FetchedEmail> fetchMessagesFromFolder(FolderContext context, int year) {
    String filter =
        (context.rentalOnly() ? RENTAL_CATEGORY_FILTER_TEMPLATE : INTAKE_DATE_FILTER_TEMPLATE)
            .formatted(year, year + 1);
    List<FetchedEmail> result = new ArrayList<>();

    OutlookMessagePage page =
        outlookMail.listMessages(
            context.folderId(),
            OutlookMessageQuery.builder()
                .filter(filter)
                .select(List.of("subject", "from", "receivedDateTime", "bodyPreview"))
                .orderBy(List.of("receivedDateTime desc"))
                .top(GRAPH_FETCH_SIZE)
                .build());

    while (page != null && result.size() < MAX_MESSAGES_PER_FOLDER) {
      page.messages().stream()
          .map(message ->
              new FetchedEmail(
                  toOutlookEmail(message, context.activityId()), message.identity().immutableId()))
          .forEach(result::add);
      if (page.nextLink() == null) {
        break;
      }
      page = outlookMail.listNextMessages(page.nextLink());
    }
    return result;
  }

  private OutlookEmail toOutlookEmail(OutlookMessage msg, Long activityId) {
    return OutlookEmail.builder()
        // Preserve the legacy ID exposed by the existing API and persisted as sourceId. The
        // adapter retains the immutable ID alongside it for move/idempotency operations.
        .id(StringUtils.defaultIfBlank(msg.identity().legacyId(), msg.identity().immutableId()))
        .subject(msg.subject())
        .sender(msg.sender())
        .receivedAt(Optional.ofNullable(msg.receivedAt()).map(Object::toString).orElse(""))
        .preview(msg.preview())
        .activityId(activityId)
        .build();
  }

  private record LoadedRentalEmails(List<OutlookEmail> unsaved, Set<String> queuedMessageIds) {}

  private record FolderContext(String folderId, Long activityId, boolean rentalOnly) {}

  private record FetchedEmail(OutlookEmail email, String immutableId) {}
}
