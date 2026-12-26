package com.bookie.intake.sources;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.domain.NeutralCategory;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.classification.application.ClassificationHistory;
import com.bookie.catalog.counterparty.application.CounterpartyCatalog;
import com.bookie.catalog.counterparty.domain.Counterparty;
import com.bookie.catalog.financialcategory.application.FinancialCategoryService;
import com.bookie.catalog.property.domain.Property;
import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.domain.InboxItem;
import com.bookie.intake.domain.InboxState;
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.domain.ExpenseSource;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

/**
 * What a statement import looks up about its rows. Every query is a round trip to Azure SQL, so
 * source identities are read for the whole statement at once, and each distinct name, counterparty,
 * property and default category only once.
 */
@Component
@RequiredArgsConstructor
class StatementLookups {

  private final CounterpartyCatalog counterpartyCatalog;
  private final ActivityCatalog activityCatalog;
  private final ClassificationHistory classificationHistory;
  private final FinancialCategoryService financialCategoryService;
  private final InboxItemStore inboxItemStore;
  private final LedgerImportReferenceQuery ledgerImportReferenceQuery;

  /** Starts the lookups of one statement; {@code sourceIds} may have blanks. */
  Statement forStatement(ExpenseSource origin, Collection<String> sourceIds) {
    List<String> ids = sourceIds.stream().filter(StringUtils::isNotBlank).distinct().toList();
    Map<String, InboxItem> items = new HashMap<>();
    inboxItemStore
        .findBySourceIdentities(origin, ids)
        .forEach(item -> items.put(item.getSourceId(), item));
    return new Statement(
        items, ledgerImportReferenceQuery.findActiveExternalIds(origin.name(), ids));
  }

  @RequiredArgsConstructor
  class Statement {

    private final Map<String, InboxItem> itemsBySourceId;
    private final Set<String> savedSourceIds;
    private final Map<String, Optional<Counterparty>> counterparties = new HashMap<>();
    private final Map<Long, Optional<Property>> propertiesByCounterparty = new HashMap<>();
    private final Map<Long, FinancialActivity> activitiesByProperty = new HashMap<>();
    private final Map<DefaultKey, NeutralCategory> defaults = new HashMap<>();

    /** Whether the row is already in the ledger or in the Review Queue. */
    boolean isDuplicate(String sourceId) {
      return savedSourceIds.contains(sourceId)
          || existingItem(sourceId)
              .filter(item -> item.getState() != InboxState.DISMISSED)
              .isPresent();
    }

    Optional<InboxItem> existingItem(String sourceId) {
      return Optional.ofNullable(itemsBySourceId.get(sourceId));
    }

    /** Records an imported row, so a repeat of it later in the statement is a duplicate. */
    void imported(InboxItem item) {
      itemsBySourceId.put(item.getSourceId(), item);
    }

    /** The counterparty with this name or alias, or null when the name is blank or unknown. */
    Counterparty counterparty(String name) {
      String trimmed = StringUtils.trimToNull(name);
      if (trimmed == null) {
        return null;
      }
      return counterparties
          .computeIfAbsent(
              trimmed,
              key ->
                  counterpartyCatalog
                      .findByName(key)
                      .or(() -> counterpartyCatalog.findByAlias(key)))
          .orElse(null);
    }

    /** The property this counterparty's transactions usually belong to, or null. */
    Property usualProperty(Counterparty counterparty) {
      if (counterparty == null) {
        return null;
      }
      return propertiesByCounterparty
          .computeIfAbsent(
              counterparty.getId(), classificationHistory::findMostLikelyPropertyForCounterparty)
          .orElse(null);
    }

    FinancialActivity activityFor(Property property) {
      return activitiesByProperty.computeIfAbsent(
          property == null ? null : property.getId(),
          ignored -> activityCatalog.resolveForProperty(property));
    }

    NeutralCategory defaultCategory(FinancialActivity activity, TransactionDirection direction) {
      return defaults.computeIfAbsent(
          new DefaultKey(activity.getId(), direction),
          ignored -> financialCategoryService.defaultFor(activity, direction));
    }
  }

  private record DefaultKey(Long activityId, TransactionDirection direction) {}
}
