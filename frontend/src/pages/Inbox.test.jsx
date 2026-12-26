import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../api/index.js';
import { screen, waitFor } from '@testing-library/react';
import { renderWithProviders } from '../test/render.jsx';

vi.mock('../api/index.js');
const mockGetInboxItems = vi.mocked(api.getInboxItems);
const mockSaveInboxItem = vi.mocked(api.saveInboxItem);
const mockGetCounterparties = vi.mocked(api.getCounterparties);
const mockGetFinancialActivities = vi.mocked(api.getFinancialActivities);
const mockGetFinancialCategories = vi.mocked(api.getFinancialCategories);
const mockGetProperties = vi.mocked(api.getProperties);

vi.mock('@mantine/notifications', () => ({
  notifications: { show: vi.fn() },
}));

import Inbox from './Inbox.jsx';
import Transactions from './Transactions.jsx';

const row = (name) => screen.findByRole('button', { name });

beforeEach(() => {
  vi.clearAllMocks();
  mockGetInboxItems.mockResolvedValue([
    {
      id: 51,
      origin: 'VENMO',
      proposedDirection: 'INCOME',
      state: 'READY',
      amount: 425,
      description: 'Synthetic tutoring payment',
      date: '2026-02-14',
      sourceLabel: 'Demo Learner',
      counterpartyName: 'Demo Learner',
      counterpartyId: 31,
      activity: {
        id: 10,
        name: 'Synthetic tutoring activity',
        owner: { id: 1, name: 'Demo Household' },
      },
      category: { id: 121, label: 'Tutoring income', neutralCategoryId: 121 },
      classificationAmbiguous: true,
      version: 1,
    },
  ]);
  mockGetProperties.mockResolvedValue([]);
  mockGetCounterparties.mockResolvedValue([]);
  mockGetFinancialActivities.mockResolvedValue([
    {
      id: 10,
      name: 'Synthetic tutoring activity',
      active: true,
      owner: { id: 1, name: 'Demo Household' },
    },
  ]);
  mockGetFinancialCategories.mockResolvedValue([
    { id: 121, label: 'Tutoring income', direction: 'INCOME', neutralCategoryId: 121 },
  ]);
  mockSaveInboxItem.mockResolvedValue({ id: 51, state: 'SAVED' });
});

describe('Inbox unified review queue', () => {
  it('offers to try again rather than claiming the queue is empty after a failed load', async () => {
    mockGetInboxItems.mockRejectedValueOnce(new Error('Unavailable'));
    const { user } = renderWithProviders(<Inbox />);
    expect(await screen.findByText('Could not load the Review Queue')).toBeInTheDocument();
    expect(screen.queryByText(/nothing left to review/i)).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await row(/Synthetic tutoring payment/)).toBeInTheDocument();
    expect(mockSaveInboxItem).not.toHaveBeenCalled();
  });

  it('opens the first ready item, persists edits on Save Income, and advances to the next ready item', async () => {
    /** @type {import('../api/index.js').InboxItemResponse} */
    const secondItem = {
      id: 52,
      origin: 'VENMO',
      proposedDirection: 'INCOME',
      state: 'READY',
      amount: 210,
      description: 'Second tutoring payment',
      date: '2026-02-20',
      sourceLabel: 'Second Learner',
      counterpartyName: 'Second Learner',
      counterpartyId: 32,
      activity: {
        id: 10,
        name: 'Synthetic tutoring activity',
        owner: { id: 1, name: 'Demo Household' },
      },
      category: { id: 121, label: 'Tutoring income', neutralCategoryId: 121 },
      classificationAmbiguous: false,
      version: 1,
    };
    mockGetInboxItems
      .mockResolvedValueOnce([
        {
          id: 51,
          origin: 'VENMO',
          proposedDirection: 'INCOME',
          state: 'READY',
          amount: 425,
          description: 'Synthetic tutoring payment',
          date: '2026-02-14',
          sourceLabel: 'Demo Learner',
          counterpartyName: 'Demo Learner',
          counterpartyId: 31,
          activity: {
            id: 10,
            name: 'Synthetic tutoring activity',
            owner: { id: 1, name: 'Demo Household' },
          },
          category: { id: 121, label: 'Tutoring income', neutralCategoryId: 121 },
          classificationAmbiguous: true,
          version: 1,
        },
        secondItem,
      ])
      .mockResolvedValue([secondItem]);
    const { user } = renderWithProviders(<Inbox />);

    expect(await row(/Synthetic tutoring payment/)).toHaveAttribute('aria-current', 'true');
    expect(await row(/Second tutoring payment/)).not.toHaveAttribute('aria-current');
    expect(await screen.findByText(/classification needs review/i)).toBeInTheDocument();
    expect(mockSaveInboxItem).not.toHaveBeenCalled();

    const amount = screen.getByLabelText(/^Amount/);
    await user.clear(amount);
    await user.paste('450');
    const description = screen.getByLabelText(/^Description/);
    await user.clear(description);
    await user.paste('Edited synthetic tutoring payment');
    const date = screen.getByLabelText(/^Date/);
    await user.clear(date);
    await user.paste('2026-02-15');
    const source = screen.getByLabelText(/^Source$/);
    await user.clear(source);
    await user.paste('Edited Demo Learner');

    await user.click(screen.getByRole('button', { name: /save income/i }));

    await waitFor(() => expect(mockSaveInboxItem).toHaveBeenCalledTimes(1));
    expect(mockSaveInboxItem).toHaveBeenCalledWith(51, {
      direction: 'INCOME',
      amount: 450,
      description: 'Edited synthetic tutoring payment',
      date: '2026-02-15',
      sourceLabel: 'Edited Demo Learner',
      counterpartyId: 31,
      activityId: 10,
      neutralCategoryId: 121,
    });
    await waitFor(() =>
      expect(screen.getByLabelText(/^Description/)).toHaveValue('Second tutoring payment')
    );
  });

  it('filters failed items and opens the statement import drawer from the Import menu', async () => {
    mockGetInboxItems.mockResolvedValueOnce([
      {
        id: 51,
        origin: 'VENMO',
        proposedDirection: 'INCOME',
        state: 'READY',
        amount: 425,
        description: 'Synthetic tutoring payment',
        date: '2026-02-14',
        version: 1,
      },
      {
        id: 99,
        origin: 'RECEIPT',
        subject: 'Unreadable receipt.pdf',
        state: 'FAILED',
        errorMessage: 'OCR timeout',
        version: 1,
      },
    ]);
    const { user } = renderWithProviders(<Transactions />, { route: '/review' });

    await user.click(await screen.findByRole('radio', { name: 'Failed 1' }));
    expect(
      screen.queryByRole('button', { name: /Synthetic tutoring payment/ })
    ).not.toBeInTheDocument();
    expect(await row(/^Unreadable receipt.pdf/)).toHaveAttribute('aria-current', 'true');

    await user.click(screen.getByRole('button', { name: /^import$/i }));
    await user.click(await screen.findByRole('menuitem', { name: /statement \(venmo \/ bank\)/i }));
    expect(await screen.findByRole('dialog', { name: /import statement/i })).toBeInTheDocument();
  });

  it('selects only non-ambiguous ready items with Select ready and batch-saves them', async () => {
    vi.mocked(api.batchSaveInboxItems).mockResolvedValue({
      succeededIds: [61],
      failures: [],
    });
    mockGetInboxItems.mockResolvedValueOnce([
      {
        id: 61,
        origin: 'VENMO',
        proposedDirection: 'INCOME',
        state: 'READY',
        amount: 900,
        description: 'Clear rent deposit',
        date: '2026-03-01',
        sourceLabel: 'Tenant',
        counterpartyId: 31,
        activity: {
          id: 10,
          name: 'Synthetic tutoring activity',
          needsClassification: false,
          owner: { id: 1, name: 'Demo Household' },
        },
        category: { id: 121, label: 'Tutoring income', neutralCategoryId: 121 },
        classificationAmbiguous: false,
        version: 1,
      },
      {
        id: 62,
        origin: 'BANK',
        proposedDirection: 'EXPENSE',
        state: 'READY',
        amount: 45,
        description: 'Unknown debit',
        date: '2026-03-02',
        activity: {
          id: 99,
          name: 'Needs classification',
          needsClassification: true,
          owner: { id: 1, name: 'Demo Household' },
        },
        category: { id: 199, label: 'Other Expense', neutralCategoryId: 199 },
        classificationAmbiguous: true,
        version: 1,
      },
    ]);
    const { user } = renderWithProviders(<Inbox />);

    const selectReady = await screen.findByRole('checkbox', { name: 'Select ready' });
    expect(screen.getByRole('radio', { name: 'Ready 1' })).toBeInTheDocument();
    expect(screen.getByRole('radio', { name: 'Needs details 1' })).toBeInTheDocument();
    expect(await row(/Unknown debit.*Choose an activity/)).toBeInTheDocument();
    await user.click(selectReady);

    const saveSelectedBtn = await screen.findByRole('button', { name: 'Save selected (1)' });
    await user.click(saveSelectedBtn);

    await waitFor(() => expect(api.batchSaveInboxItems).toHaveBeenCalledTimes(1));
    expect(api.batchSaveInboxItems).toHaveBeenCalledWith([
      {
        id: 61,
        request: expect.objectContaining({
          direction: 'INCOME',
          amount: 900,
          date: '2026-03-01',
          description: 'Clear rent deposit',
          activityId: 10,
          neutralCategoryId: 121,
        }),
      },
    ]);
  });

  it('keeps classificationAmbiguous items excluded from Select ready when only non-classification fields are edited and excludes transient items from batch dismiss', async () => {
    mockGetInboxItems.mockResolvedValueOnce([
      {
        id: 71,
        origin: 'VENMO',
        proposedDirection: 'INCOME',
        state: 'READY',
        amount: 300,
        description: 'Ambiguous deposit',
        date: '2026-03-05',
        activity: {
          id: 10,
          name: 'Synthetic tutoring activity',
          needsClassification: false,
          owner: { id: 1, name: 'Demo Household' },
        },
        category: { id: 121, label: 'Tutoring income', neutralCategoryId: 121 },
        classificationAmbiguous: true,
        version: 1,
      },
      {
        id: 72,
        origin: 'OUTLOOK_EMAIL',
        state: 'PROCESSING',
        subject: 'In-flight email',
        version: 1,
      },
    ]);
    const { user } = renderWithProviders(<Inbox />);

    expect(await row(/Ambiguous deposit.*Check the classification/)).toBeInTheDocument();
    const descriptionInput = screen.getByLabelText(/^Description/);
    await user.clear(descriptionInput);
    await user.paste('Edited description only');

    expect(screen.queryByRole('checkbox', { name: 'Select ready' })).not.toBeInTheDocument();
    expect(screen.queryByRole('checkbox', { name: /In-flight email/i })).not.toBeInTheDocument();
  });
});
