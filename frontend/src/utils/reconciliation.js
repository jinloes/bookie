import { PENDING_STATUS, isTransientInboxState } from '../constants.js';

export function buildReconciliationState(receipts = [], pendingExpenses = [], transactions = []) {
  const linkedReceipts = receipts.filter((r) => r.expenseId || r.incomeId);
  const unresolvedReceipts = receipts.filter((r) => !r.expenseId && !r.incomeId);
  const readyPending = pendingExpenses.filter((i) => i.state === PENDING_STATUS.READY);
  const failedPending = pendingExpenses.filter((i) => i.state === PENDING_STATUS.FAILED);
  const processingPending = pendingExpenses.filter((i) => isTransientInboxState(i.state));
  const needsClassificationTransactions = transactions.filter(
    (t) => t?.activity?.needsClassification === true
  );

  return {
    linkedReceipts,
    unresolvedReceipts,
    readyPending,
    failedPending,
    processingPending,
    needsClassificationTransactions,
    unresolvedCount:
      unresolvedReceipts.length +
      readyPending.length +
      failedPending.length +
      needsClassificationTransactions.length,
    resolvedCount: linkedReceipts.length,
  };
}
