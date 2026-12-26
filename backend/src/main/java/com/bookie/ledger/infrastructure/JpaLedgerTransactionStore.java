package com.bookie.ledger.infrastructure;

import com.bookie.catalog.category.domain.TransactionDirection;
import com.bookie.ledger.application.LedgerTransactionStore;
import com.bookie.ledger.domain.FinancialTransaction;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class JpaLedgerTransactionStore implements LedgerTransactionStore {

  private static final Sort NEWEST_FIRST = Sort.by(Sort.Order.desc("date"), Sort.Order.desc("id"));

  private final FinancialTransactionRepository transactionRepository;

  @Override
  public FinancialTransaction save(FinancialTransaction transaction) {
    return transactionRepository.saveAndFlush(transaction);
  }

  @Override
  public Optional<FinancialTransaction> findActiveById(Long id) {
    return transactionRepository.findByIdAndDeletedAtIsNull(id);
  }

  @Override
  public Optional<FinancialTransaction> findBySourceIdentity(String origin, String externalId) {
    return transactionRepository.findBySourceIdentity(origin, externalId);
  }

  @Override
  public List<FinancialTransaction> findAllActive() {
    return transactionRepository.findAllByDeletedAtIsNull(NEWEST_FIRST);
  }

  @Override
  public List<FinancialTransaction> findAllActiveByDirection(TransactionDirection direction) {
    return transactionRepository.findAllByDirectionAndDeletedAtIsNull(direction, NEWEST_FIRST);
  }

  @Override
  public List<FinancialTransaction> findActiveFiltered(
      TransactionDirection direction, LocalDate from, LocalDate to) {
    return transactionRepository.findFiltered(direction, from, to, NEWEST_FIRST);
  }

  @Override
  public List<FinancialTransaction> findAllActiveByActivityId(Long activityId) {
    return transactionRepository.findAllByActivityIdAndDeletedAtIsNull(activityId);
  }

  @Override
  public List<FinancialTransaction> findAllActiveByActivitySystemKey(String systemKey) {
    return transactionRepository.findAllByActivitySystemKeyAndDeletedAtIsNull(
        systemKey, NEWEST_FIRST);
  }

  @Override
  public List<FinancialTransaction> findAllActiveByCounterpartyId(Long counterpartyId) {
    return transactionRepository.findAllByCounterpartyIdAndDeletedAtIsNull(counterpartyId);
  }

  @Override
  public long countActiveByActivityId(Long activityId) {
    return transactionRepository.countByActivityIdAndDeletedAtIsNull(activityId);
  }

  @Override
  public long countActiveByCounterpartyId(Long counterpartyId) {
    return transactionRepository.countByCounterpartyIdAndDeletedAtIsNull(counterpartyId);
  }

  @Override
  public List<Integer> findDistinctActiveYears(TransactionDirection direction) {
    return transactionRepository.findDistinctActiveYears(direction).stream()
        .filter(Objects::nonNull)
        .sorted(Comparator.reverseOrder())
        .toList();
  }
}
