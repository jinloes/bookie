package com.bookie.intake.sources;

import com.bookie.catalog.activity.application.ActivityCatalog;
import com.bookie.catalog.activity.domain.FinancialActivity;
import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.catalog.counterparty.domain.Counterparty;
import com.bookie.catalog.property.domain.Property;
import com.bookie.intake.application.BankImportCommand;
import com.bookie.intake.application.BankImportResult;
import com.bookie.intake.application.InboxItemStore;
import com.bookie.intake.application.StatementDirectionFilter;
import com.bookie.intake.domain.ExternalSyncState;
import com.bookie.intake.domain.InboxItem;
import com.bookie.intake.domain.InboxState;
import com.bookie.intake.domain.InboxStateMachine;
import com.bookie.integrations.bank.BankInputException;
import com.bookie.integrations.bank.BankStatement;
import com.bookie.integrations.bank.BankStatementInputPort;
import com.bookie.integrations.bank.BankTransaction;
import com.bookie.ledger.domain.ExpenseSource;
import java.time.Clock;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Imports the deposits of an OFX/QFX bank statement as READY inbox income awaiting review. The
 * uploaded file is never stored or logged; only the extracted transaction fields are kept.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankImportService {

  private static final String DEFAULT_SOURCE_LABEL = "Bank";

  private final Clock clock;
  private final ActivityCatalog activityCatalog;
  private final BankStatementInputPort bankStatementInput;
  private final InboxItemStore inboxItemStore;
  private final StatementLookups statementLookups;

  @Transactional
  public BankImportResult importStatement(BankImportCommand command) {
    StatementDirectionFilter directionFilter =
        command.direction() == null ? StatementDirectionFilter.INCOME : command.direction();
    FinancialActivity selectedActivity =
        command.activityId() == null
            ? null
            : activityCatalog.resolveForTransaction(command.activityId(), null);
    BankStatement statement;
    try {
      statement = bankStatementInput.parse(command.content());
    } catch (BankInputException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
    }
    StatementLookups.Statement lookups =
        statementLookups.forStatement(
            ExpenseSource.BANK,
            statement.transactions().stream().map(BankTransaction::sourceId).toList());
    int importedRows = 0;
    int skippedDebitRows = 0;
    int skippedCreditRows = 0;
    int skippedDuplicateRows = 0;
    int skippedInvalidRows = statement.invalidRows();

    int nextRowIndex = 0;
    for (BankTransaction transaction : statement.transactions()) {
      int rowIndex = nextRowIndex++;
      try {
        int signum = transaction.amount().signum();
        if (signum == 0) {
          if (!directionFilter.includesExpense()) {
            skippedDebitRows++;
          } else {
            skippedInvalidRows++;
          }
          continue;
        }
        if (signum < 0 && !directionFilter.includesExpense()) {
          skippedDebitRows++;
          continue;
        }
        if (signum > 0 && !directionFilter.includesIncome()) {
          skippedCreditRows++;
          continue;
        }
        TransactionDirection rowDirection =
            signum > 0 ? TransactionDirection.INCOME : TransactionDirection.EXPENSE;
        if (lookups.isDuplicate(transaction.sourceId())) {
          skippedDuplicateRows++;
          continue;
        }
        propose(lookups, transaction, rowDirection, selectedActivity);
        importedRows++;
      } catch (RuntimeException ex) {
        skippedInvalidRows++;
        // Index and exception type only: the row's payer, amount and source ID must not be logged.
        log.warn(
            "Bank statement import row {} could not be proposed: {}",
            rowIndex,
            ex.getClass().getSimpleName());
      }
    }

    log.info(
        "Bank statement import: {} rows, {} imported, {} debits skipped, {} credits skipped, {}"
            + " duplicates, {} invalid",
        statement.totalRows(),
        importedRows,
        skippedDebitRows,
        skippedCreditRows,
        skippedDuplicateRows,
        skippedInvalidRows);
    return BankImportResult.builder()
        .totalRows(statement.totalRows())
        .importedRows(importedRows)
        .skippedDebitRows(skippedDebitRows)
        .skippedCreditRows(skippedCreditRows)
        .skippedDuplicateRows(skippedDuplicateRows)
        .skippedInvalidRows(skippedInvalidRows)
        .activityName(selectedActivity != null ? selectedActivity.getName() : null)
        .build();
  }

  private void propose(
      StatementLookups.Statement lookups,
      BankTransaction transaction,
      TransactionDirection direction,
      FinancialActivity selectedActivity) {
    Counterparty payer = lookups.counterparty(transaction.name());
    Property property =
        selectedActivity != null ? selectedActivity.getProperty() : lookups.usualProperty(payer);
    FinancialActivity activity =
        selectedActivity != null ? selectedActivity : lookups.activityFor(property);
    InboxItem item =
        lookups
            .existingItem(transaction.sourceId())
            .orElseGet(() ->
                InboxItem.builder()
                    .origin(ExpenseSource.BANK)
                    .state(InboxState.RECEIVED)
                    .externalSyncState(ExternalSyncState.NOT_REQUIRED)
                    .build());
    if (item.getState() == InboxState.DISMISSED) {
      InboxStateMachine.transition(item, InboxState.RECEIVED);
    }
    String counterpartyLabel =
        payer != null
            ? payer.getName()
            : StringUtils.defaultIfBlank(transaction.name(), DEFAULT_SOURCE_LABEL);
    item.setSourceId(transaction.sourceId());
    item.setRawStatus(InboxState.READY.name());
    item.setProposedDirection(direction);
    item.setProposedAmount(transaction.amount().abs());
    item.setProposedDescription(describe(transaction));
    item.setProposedDate(transaction.date());
    item.setProposedCounterpartyName(StringUtils.trimToNull(transaction.name()));
    item.setProposedSourceLabel(
        direction == TransactionDirection.INCOME ? counterpartyLabel : null);
    item.setActivityId(activity.getId());
    item.setNeutralCategoryId(lookups.defaultCategory(activity, direction).getId());
    item.setPropertyId(property == null ? null : property.getId());
    item.setCounterpartyId(payer == null ? null : payer.getId());
    item.setClassificationAmbiguous(
        ActivityCatalog.NEEDS_CLASSIFICATION_KEY.equals(activity.getSystemKey()));
    item.setErrorMessage(null);
    item.setCreatedAt(LocalDateTime.now(clock));
    InboxStateMachine.transition(item, InboxState.READY);
    lookups.imported(inboxItemStore.save(item));
  }

  private static String describe(BankTransaction transaction) {
    String name = StringUtils.defaultIfBlank(transaction.name(), DEFAULT_SOURCE_LABEL);
    String memo = transaction.memo();
    return StringUtils.isNotBlank(memo) && !memo.equalsIgnoreCase(name)
        ? name + " - " + memo
        : name;
  }
}
