package com.bookie.intake.sources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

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
import com.bookie.ledger.application.LedgerImportReferenceQuery;
import com.bookie.ledger.domain.ExpenseSource;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class StatementLookupsTest {

  private static final TransactionDirection INCOME = TransactionDirection.INCOME;

  @Mock private CounterpartyCatalog counterpartyCatalog;
  @Mock private ActivityCatalog activityCatalog;
  @Mock private ClassificationHistory classificationHistory;
  @Mock private FinancialCategoryService financialCategoryService;
  @Mock private InboxItemStore inboxItemStore;
  @Mock private LedgerImportReferenceQuery ledgerImportReferenceQuery;

  private final Property property = Property.builder().id(4L).build();
  private final Counterparty jane = Counterparty.builder().id(12L).name("Jane").build();
  private final FinancialActivity rental = FinancialActivity.builder().id(42L).build();
  private final NeutralCategory rent = NeutralCategory.builder().id(30L).build();

  private StatementLookups lookups;

  @BeforeEach
  void setUp() {
    lookups =
        new StatementLookups(
            counterpartyCatalog,
            activityCatalog,
            classificationHistory,
            financialCategoryService,
            inboxItemStore,
            ledgerImportReferenceQuery);
  }

  private StatementLookups.Statement statement() {
    return lookups.forStatement(ExpenseSource.BANK, List.of("a", "b"));
  }

  @Nested
  class ForStatement {

    @Test
    void readsEverySourceIdentityOnceForTheWholeStatement() {
      StatementLookups.Statement statement =
          lookups.forStatement(ExpenseSource.BANK, Arrays.asList("a", " ", null, "a"));

      assertThat(statement.isDuplicate("a")).isFalse();
      verify(inboxItemStore).findBySourceIdentities(ExpenseSource.BANK, List.of("a"));
      verify(ledgerImportReferenceQuery).findActiveExternalIds("BANK", List.of("a"));
      verifyNoMoreInteractions(inboxItemStore, ledgerImportReferenceQuery);
    }
  }

  @Nested
  class RepeatedRows {

    @Test
    void lookUpEachNameCounterpartyAndPropertyOnce() {
      when(counterpartyCatalog.findByName("Jane")).thenReturn(Optional.empty());
      when(counterpartyCatalog.findByAlias("Jane")).thenReturn(Optional.of(jane));
      when(classificationHistory.findMostLikelyPropertyForCounterparty(12L))
          .thenReturn(Optional.of(property));
      when(activityCatalog.resolveForProperty(property)).thenReturn(rental);
      StatementLookups.Statement statement = statement();

      for (int row = 0; row < 3; row++) {
        assertThat(statement.counterparty(" Jane ")).isSameAs(jane);
        assertThat(statement.usualProperty(jane)).isSameAs(property);
        assertThat(statement.activityFor(property)).isSameAs(rental);
      }

      verify(counterpartyCatalog, times(1)).findByName("Jane");
      verify(counterpartyCatalog, times(1)).findByAlias("Jane");
      verify(classificationHistory, times(1)).findMostLikelyPropertyForCounterparty(12L);
      verify(activityCatalog, times(1)).resolveForProperty(property);
    }

    @Test
    void haveNoCounterpartyOrPropertyWithoutAName() {
      StatementLookups.Statement statement = statement();

      assertThat(statement.counterparty(" ")).isNull();
      assertThat(statement.usualProperty(null)).isNull();
      verifyNoInteractions(counterpartyCatalog, classificationHistory);
    }
  }

  @Nested
  class DefaultCategory {

    @Test
    void isLookedUpOncePerActivityAndDirection() {
      NeutralCategory other = NeutralCategory.builder().id(31L).build();
      when(financialCategoryService.defaultFor(rental, INCOME)).thenReturn(rent);
      when(financialCategoryService.defaultFor(rental, TransactionDirection.EXPENSE))
          .thenReturn(other);
      StatementLookups.Statement statement = statement();

      assertThat(statement.defaultCategory(rental, INCOME)).isSameAs(rent);
      assertThat(statement.defaultCategory(rental, INCOME)).isSameAs(rent);
      assertThat(statement.defaultCategory(rental, TransactionDirection.EXPENSE)).isSameAs(other);

      verify(financialCategoryService, times(1)).defaultFor(rental, INCOME);
    }
  }
}
