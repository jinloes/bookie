package com.bookie.intake.infrastructure;

import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.application.InboxItemUpdated;
import com.bookie.intake.domain.InboxItem;
import com.bookie.intake.domain.InboxState;
import com.bookie.ledger.domain.ExpenseSource;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.commons.collections4.ListUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class JpaInboxItemStore implements InboxItemStore {

  private static final Set<InboxState> TERMINAL_STATES =
      EnumSet.of(InboxState.SAVED, InboxState.DISMISSED);

  // SQL Server allows at most 2,100 parameters in one query.
  private static final int IDS_PER_QUERY = 1_000;

  private final InboxItemRepository repository;
  private final ApplicationEventPublisher events;

  @Override
  public InboxItem save(InboxItem item) {
    InboxItem saved = repository.save(item);
    events.publishEvent(InboxItemUpdated.from(saved));
    return saved;
  }

  @Override
  public Optional<InboxItem> findById(Long id) {
    return repository.findById(id);
  }

  @Override
  public Optional<InboxItem> findBySourceIdentity(ExpenseSource origin, String sourceId) {
    return repository.findByOriginAndSourceId(origin, sourceId);
  }

  @Override
  public List<InboxItem> findBySourceIdentities(
      ExpenseSource origin, Collection<String> sourceIds) {
    return ListUtils.partition(List.copyOf(sourceIds), IDS_PER_QUERY).stream()
        .flatMap(ids -> repository.findByOriginAndSourceIdIn(origin, ids).stream())
        .toList();
  }

  @Override
  public List<InboxItem> findAll() {
    return repository.findAll(Sort.by(Sort.Direction.DESC, "createdAt"));
  }

  @Override
  public List<InboxItem> findActive() {
    return repository.findByStateNotInOrderByCreatedAtDescIdDesc(TERMINAL_STATES);
  }

  @Override
  public List<InboxItem> findActiveForOutlookMessages(Collection<String> messageIds) {
    if (messageIds.isEmpty()) {
      return List.of();
    }
    return repository.findActiveForOutlookMessages(messageIds, TERMINAL_STATES);
  }

  @Override
  public List<InboxItem> findSavedForOutlookImmutableIds(Collection<String> immutableIds) {
    if (immutableIds.isEmpty()) {
      return List.of();
    }
    return repository.findByOriginAndStateAndImmutableSourceIdIn(
        ExpenseSource.OUTLOOK_EMAIL, InboxState.SAVED, immutableIds);
  }

  @Override
  public void reassignActivity(
      Long activityId, Long replacementActivityId, Long incomeCategoryId, Long expenseCategoryId) {
    repository.reassignClassifiedActivity(
        activityId, replacementActivityId, incomeCategoryId, expenseCategoryId);
    repository.clearConfiguredActivity(activityId);
  }

  @Override
  public void detachProperty(Long propertyId) {
    repository.clearProperty(propertyId);
  }

  @Override
  public void detachCounterparty(Long counterpartyId) {
    repository.clearCounterparty(counterpartyId);
  }

  @Override
  public long countActivityReferences(Long activityId) {
    return repository.countActivityReferences(activityId);
  }

  @Override
  public long countPropertyReferences(Long propertyId) {
    return repository.countByPropertyId(propertyId);
  }

  @Override
  public long countCounterpartyReferences(Long counterpartyId) {
    return repository.countByCounterpartyId(counterpartyId);
  }
}
