import { describe, expect, it } from 'vitest';
import {
  buildReceiptDownloadUrl,
  isAwaitingReview,
  isImageReceipt,
  isIntegrationBlockedError,
  linkedRecord,
  sortReceipts,
} from './receiptUtils.js';

describe('linkedRecord and isAwaitingReview', () => {
  it('identifies linked expense or income records and review status', () => {
    const pendingUnlinked = { id: 'r1', pending: true, expenseId: null, incomeId: null };
    const pendingSavedExpense = { id: 'r2', pending: true, expenseId: 12, incomeId: null };
    const savedIncome = { id: 'r3', pending: false, expenseId: null, incomeId: 8 };

    expect(linkedRecord(pendingUnlinked)).toBeNull();
    expect(isAwaitingReview(pendingUnlinked)).toBe(true);

    expect(linkedRecord(pendingSavedExpense)).toEqual({ id: 12, type: 'expense' });
    expect(isAwaitingReview(pendingSavedExpense)).toBe(false);

    expect(linkedRecord(savedIncome)).toEqual({ id: 8, type: 'income' });
    expect(isAwaitingReview(savedIncome)).toBe(false);
  });
});

describe('sortReceipts', () => {
  it('sorts awaiting-review receipts first, then newest year, then filename', () => {
    const items = [
      { id: '1', name: 'zebra.pdf', year: 2026, pending: false },
      { id: '2', name: 'alpha.pdf', year: 2025, pending: false },
      { id: '3', name: 'pending-b.pdf', year: 2024, pending: true },
      { id: '4', name: 'alpha.pdf', year: 2026, pending: false },
    ];

    expect(sortReceipts(items).map((r) => r.id)).toEqual(['3', '4', '1', '2']);
  });
});

describe('isImageReceipt', () => {
  it('matches supported image extensions case-insensitively', () => {
    expect(isImageReceipt('scan.JPG')).toBe(true);
    expect(isImageReceipt('photo.jpeg')).toBe(true);
    expect(isImageReceipt('receipt.Png')).toBe(true);
    expect(isImageReceipt('anim.gif')).toBe(true);
    expect(isImageReceipt('invoice.pdf')).toBe(false);
    expect(isImageReceipt('')).toBe(false);
  });
});

describe('isIntegrationBlockedError and buildReceiptDownloadUrl', () => {
  it('flags Outlook/OneDrive auth and availability error codes', () => {
    expect(isIntegrationBlockedError({ code: 'SERVICE_UNAVAILABLE' })).toBe(true);
    expect(isIntegrationBlockedError({ code: 'OUTLOOK_AUTH_REQUIRED' })).toBe(true);
    expect(isIntegrationBlockedError({ code: 'INTERNAL_ERROR' })).toBe(false);
    expect(isIntegrationBlockedError(null)).toBe(false);
  });

  it('encodes receipt IDs in download URLs', () => {
    expect(buildReceiptDownloadUrl('http://localhost:8080', 'item#1/2')).toBe(
      'http://localhost:8080/api/receipts/item%231%2F2/download'
    );
  });
});
