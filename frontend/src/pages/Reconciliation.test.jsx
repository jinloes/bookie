import React from 'react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { screen } from '@testing-library/react';
import * as api from '../api/index.js';
import { renderWithProviders } from '../test/render.jsx';

vi.mock('../api/index.js', () => ({
  listReceipts: vi.fn(),
  getOutlookStatus: vi.fn(),
  getInboxItems: vi.fn(),
  getTransactionsNeedingClassification: vi.fn(),
}));
const mockListReceipts = vi.mocked(api.listReceipts);
const mockGetInboxItems = vi.mocked(api.getInboxItems);
const mockNeedingClassification = vi.mocked(api.getTransactionsNeedingClassification);

import Reconciliation from './Reconciliation.jsx';

describe('Reconciliation', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.getOutlookStatus).mockResolvedValue({ connected: true });
    mockListReceipts.mockResolvedValue([]);
    mockNeedingClassification.mockResolvedValue([]);
  });

  it('shows an error with Retry instead of a false all-clear when the inbox fails to load', async () => {
    mockGetInboxItems.mockRejectedValueOnce(new Error('backend down'));
    mockGetInboxItems.mockResolvedValue([]);

    const { user } = renderWithProviders(<Reconciliation />);

    expect(await screen.findByText('Could not load reconciliation data')).toBeInTheDocument();
    expect(screen.queryByText('No unresolved pending items.')).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Retry' }));

    expect(await screen.findByText('No unresolved pending items.')).toBeInTheDocument();
    expect(screen.queryByText('Could not load reconciliation data')).not.toBeInTheDocument();
  });

  it('shows an error when receipts fail to load', async () => {
    mockGetInboxItems.mockResolvedValue([]);
    mockListReceipts.mockReset();
    mockListReceipts.mockRejectedValue(new Error('backend down'));

    renderWithProviders(<Reconciliation />);

    expect(await screen.findByText('Could not load reconciliation data')).toBeInTheDocument();
  });

  it('surfaces ledger transactions on NEEDS_CLASSIFICATION with links to Income and Expenses', async () => {
    mockGetInboxItems.mockResolvedValue([]);
    mockNeedingClassification.mockResolvedValue([
      {
        id: 501,
        direction: 'EXPENSE',
        description: 'Detached plumbing bill',
        date: '2026-02-10',
        amount: 140,
        activity: { id: 99, name: 'Needs Classification', needsClassification: true },
      },
      {
        id: 502,
        direction: 'INCOME',
        description: 'Unclassified deposit',
        date: '2026-02-12',
        amount: 600,
        activity: { id: 99, name: 'Needs Classification', needsClassification: true },
      },
    ]);

    renderWithProviders(<Reconciliation />);

    expect(await screen.findByText('Detached plumbing bill')).toBeInTheDocument();
    expect(screen.getByText('Unclassified deposit')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Classify in Expenses' })).toHaveAttribute(
      'href',
      '/transactions/expenses'
    );
    expect(screen.getByRole('link', { name: 'Classify in Income' })).toHaveAttribute(
      'href',
      '/transactions/income'
    );
  });
});
