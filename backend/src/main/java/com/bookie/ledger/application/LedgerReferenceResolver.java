package com.bookie.ledger.application;

public interface LedgerReferenceResolver {

  /**
   * Resolves a transaction's activity, neutral category and counterparty, verifying that the
   * category belongs to the activity's tax treatment.
   */
  ResolvedTransactionReferences resolve(
      Long activityId, Long neutralCategoryId, Long counterpartyId);

  /** Resolves an activity and neutral category during administrative activity reassignment. */
  ResolvedTransactionReferences resolveReassignment(Long activityId, Long neutralCategoryId);
}
