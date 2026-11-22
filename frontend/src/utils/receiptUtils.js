export function linkedRecord(receipt) {
  if (receipt?.expenseId) return { id: receipt.expenseId, type: 'expense' };
  if (receipt?.incomeId) return { id: receipt.incomeId, type: 'income' };
  return null;
}

export function isAwaitingReview(receipt) {
  return Boolean(receipt?.pending && !linkedRecord(receipt));
}

export function sortReceipts(receipts) {
  return [...receipts].sort((a, b) => {
    const aAwaitingReview = isAwaitingReview(a);
    const bAwaitingReview = isAwaitingReview(b);
    if (aAwaitingReview !== bAwaitingReview) return aAwaitingReview ? -1 : 1;
    return b.year - a.year || a.name.localeCompare(b.name);
  });
}

export function isImageReceipt(name) {
  if (!name) return false;
  const lower = name.toLowerCase();
  return (
    lower.endsWith('.jpg') ||
    lower.endsWith('.jpeg') ||
    lower.endsWith('.png') ||
    lower.endsWith('.gif')
  );
}

export function isIntegrationBlockedError(error) {
  const code = /** @type {{ code?: string } | null | undefined} */ (error)?.code;
  return code === 'SERVICE_UNAVAILABLE' || code === 'OUTLOOK_AUTH_REQUIRED';
}

export function buildReceiptDownloadUrl(apiOrigin, receiptId) {
  return `${apiOrigin}/api/receipts/${encodeURIComponent(receiptId)}/download`;
}
