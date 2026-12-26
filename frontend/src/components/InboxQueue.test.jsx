import React from 'react';
import { beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../api/index.js';
import { act, screen, waitFor, within } from '@testing-library/react';
import { renderWithProviders } from '../test/render.jsx';
import { queryKeys } from '../queryKeys.js';

vi.mock('../api/index.js');
vi.mock('@mantine/modals', () => ({ modals: { openConfirmModal: vi.fn() } }));
import { modals } from '@mantine/modals';
vi.mock('@mantine/notifications', () => ({ notifications: { show: vi.fn() } }));
import { notifications } from '@mantine/notifications';

import InboxQueue from './InboxQueue.jsx';

const household = { id: 10, name: 'Household', active: true, owner: { id: 1, name: 'Demo Home' } };
const unclassified = {
  id: 99,
  name: 'Needs classification',
  active: true,
  needsClassification: true,
};

const receipt = {
  id: 1,
  sourceId: 'receipt-1',
  origin: 'RECEIPT',
  proposedDirection: 'EXPENSE',
  subject: 'scan.pdf',
  state: 'READY',
  amount: 100,
  description: 'First receipt',
  date: '2026-07-01',
  activity: household,
  category: { id: 120, label: 'Supplies', neutralCategoryId: 120 },
  createdAt: '2026-07-18T23:00:00',
  version: 1,
};
const second = { ...receipt, id: 2, sourceId: 'receipt-2', description: 'Second receipt' };
const third = { ...receipt, id: 3, sourceId: 'receipt-3', description: 'Third receipt' };
const email = {
  ...receipt,
  id: 4,
  sourceId: 'message-4',
  origin: 'OUTLOOK_EMAIL',
  description: 'Emailed bill',
};

beforeAll(() => {
  URL.createObjectURL = vi.fn(() => 'blob:receipt-preview');
  URL.revokeObjectURL = vi.fn();
});

beforeEach(() => {
  vi.clearAllMocks();
  vi.mocked(api.getProperties).mockResolvedValue([]);
  vi.mocked(api.getCounterparties).mockResolvedValue([]);
  vi.mocked(api.getFinancialActivities).mockResolvedValue([household, unclassified]);
  vi.mocked(api.getFinancialCategories).mockImplementation((direction) =>
    Promise.resolve([
      direction === 'INCOME'
        ? { id: 21, label: 'Other income', direction: 'INCOME', neutralCategoryId: 121 }
        : { id: 20, label: 'Supplies', direction: 'EXPENSE', neutralCategoryId: 120 },
    ])
  );
  vi.mocked(api.downloadReceipt).mockResolvedValue(
    new Blob(['receipt'], { type: 'application/pdf' })
  );
});

/** Renders the queue over a server list that shrinks as items are saved or dismissed. */
async function renderQueue(...items) {
  let remaining = /** @type {any[]} */ (items);
  const remove = (id) => {
    remaining = remaining.filter((item) => item.id !== id);
  };
  vi.mocked(api.getInboxItems).mockImplementation(() => Promise.resolve(remaining));
  vi.mocked(api.saveInboxItem).mockImplementation((id) => {
    remove(id);
    return Promise.resolve({ id: Number(id), state: 'SAVED' });
  });
  vi.mocked(api.dismissInboxItem).mockImplementation((id) => {
    remove(id);
    return Promise.resolve();
  });
  const view = renderWithProviders(<InboxQueue onSaved={vi.fn()} />);
  await screen.findByRole('list', { name: 'Items to review' });
  return view;
}

const row = (name) =>
  within(screen.getByRole('list', { name: 'Items to review' })).getByRole('button', { name });
const openTitle = () => screen.getByRole('heading', { level: 3 });
const confirmModal = () => {
  const { onConfirm } = vi.mocked(modals.openConfirmModal).mock.lastCall[0];
  return act(() => onConfirm());
};

describe('moving through the queue', () => {
  it('saves with Ctrl+Enter from the list and opens the next item there', async () => {
    const { user } = await renderQueue(receipt, second, third);

    await user.click(row(/Second receipt/));
    await user.keyboard('{Control>}{Enter}{/Control}');

    await waitFor(() => expect(openTitle()).toHaveTextContent('Third receipt'));
    expect(vi.mocked(api.saveInboxItem).mock.calls.map(([id]) => id)).toEqual([2]);
    expect(screen.getByRole('status')).toHaveTextContent('Saved Second receipt.');
    expect(row(/Third receipt/)).toHaveFocus();
  });

  it('keeps edits when browsing to another item with the arrow keys and back', async () => {
    const { user } = await renderQueue(receipt, second);
    const description = screen.getByLabelText('Description');
    await user.clear(description);
    await user.paste('Corrected receipt');

    await user.click(row(/Corrected receipt/));
    await user.keyboard('{ArrowDown}');
    expect(openTitle()).toHaveTextContent('Second receipt');
    await user.keyboard('{ArrowUp}');

    expect(screen.getByLabelText('Description')).toHaveValue('Corrected receipt');
    await user.click(screen.getByRole('button', { name: 'Reset' }));
    expect(screen.getByLabelText('Description')).toHaveValue('First receipt');
  });

  it('stays on the open item when new items arrive above it', async () => {
    const { user, queryClient } = await renderQueue(second, third);
    await user.click(row(/Third receipt/));

    act(() => {
      queryClient.setQueryData(queryKeys.inbox, [receipt, second, third]);
    });

    await waitFor(() => expect(row(/First receipt/)).toBeInTheDocument());
    expect(openTitle()).toHaveTextContent('Third receipt');
  });

  it('opens the neighbor and says so when the open item is handled elsewhere', async () => {
    const { user, queryClient } = await renderQueue(receipt, second, third);
    await user.click(row(/Second receipt/));

    act(() => {
      queryClient.setQueryData(queryKeys.inbox, [receipt, third]);
    });

    await waitFor(() => expect(openTitle()).toHaveTextContent('Third receipt'));
    expect(screen.getByRole('status')).toHaveTextContent(/left the queue/);
  });

  it('reports a failed save after the user has opened another item', async () => {
    const { user } = await renderQueue(receipt, second);
    let fail;
    vi.mocked(api.saveInboxItem).mockImplementation(
      () => new Promise((_resolve, reject) => (fail = reject))
    );

    await user.click(screen.getByRole('button', { name: 'Save Expense' }));
    await user.click(row(/Second receipt/));
    await act(async () => fail(new Error('Unavailable')));

    expect(await screen.findByText('Could not save First receipt')).toBeInTheDocument();
    expect(openTitle()).toHaveTextContent('Second receipt');
    await user.click(screen.getByRole('button', { name: 'Open it' }));
    expect(openTitle()).toHaveTextContent('First receipt');
  });
});

describe('checking and saving an item', () => {
  it('asks for an activity instead of saving an unclassified item', async () => {
    const { user } = await renderQueue({ ...receipt, activity: unclassified });

    await user.click(screen.getByRole('button', { name: 'Save Expense' }));

    expect(api.saveInboxItem).not.toHaveBeenCalled();
    expect(screen.getByRole('combobox', { name: 'Activity' })).toHaveFocus();
    expect(screen.getByRole('combobox', { name: 'Activity' })).toBeInvalid();
  });

  it('warns about ambiguity and saves the direction and category the user picked', async () => {
    const { user } = await renderQueue({ ...receipt, classificationAmbiguous: true });
    expect(screen.getByText(/classification needs review/i)).toBeInTheDocument();

    await user.click(screen.getByRole('radio', { name: 'Income' }));
    await waitFor(() => expect(api.getFinancialCategories).toHaveBeenCalledWith('INCOME', 10));
    await user.click(screen.getByRole('combobox', { name: 'Transaction category' }));
    await user.click(await screen.findByRole('option', { name: 'Other income' }));
    await user.click(screen.getByRole('button', { name: 'Save Income' }));

    await waitFor(() =>
      expect(api.saveInboxItem).toHaveBeenCalledWith(
        1,
        expect.objectContaining({ direction: 'INCOME', activityId: 10, neutralCategoryId: 121 })
      )
    );
  });

  it('quotes the email line behind each value and says when a value is not there', async () => {
    vi.mocked(api.getOutlookEmailContent).mockResolvedValue({
      subject: 'Statement',
      body: 'Balance forward $0.00\nAmount due $100.00',
      receivedDate: '2026-07-02',
    });
    await renderQueue(email);

    const amount = (await screen.findByText('Amount', { selector: 'dt' })).nextElementSibling;
    const date = screen.getByText('Date', { selector: 'dt' }).nextElementSibling;
    expect(amount).toHaveTextContent('Amount due $100.00');
    expect(date).toHaveTextContent('Not found in the email');
    expect(api.getOutlookEmailContent).toHaveBeenCalledWith('message-4');
  });

  it('shows the original receipt beside the form', async () => {
    const { user } = await renderQueue(receipt);

    await user.click(screen.getByRole('button', { name: 'View receipt' }));

    expect(await screen.findByTitle('Preview scan.pdf')).toHaveAttribute(
      'src',
      'blob:receipt-preview'
    );
    expect(api.downloadReceipt).toHaveBeenCalledWith('receipt-1');
    expect(screen.getByLabelText('Description')).toHaveValue('First receipt');
    expect(screen.getByRole('button', { name: 'Full size' })).toBeEnabled();
  });

  it('uses the counterparty list when it loads after the item', async () => {
    let load;
    vi.mocked(api.getCounterparties).mockReturnValue(new Promise((resolve) => (load = resolve)));
    vi.mocked(api.batchSaveInboxItems).mockResolvedValue({ succeededIds: [1], failures: [] });
    const { user } = await renderQueue({ ...receipt, counterpartyName: 'Ace Hardware' });

    await act(async () => load([{ id: 77, name: 'Ace Hardware' }]));
    await user.click(screen.getByRole('checkbox', { name: 'Select First receipt' }));
    await user.click(screen.getByRole('button', { name: 'Save selected (1)' }));

    expect(api.batchSaveInboxItems).toHaveBeenCalledWith([
      { id: 1, request: expect.objectContaining({ activityId: 10, counterpartyId: 77 }) },
    ]);
  });
});

describe('reading an item again', () => {
  const reread = { ...email, version: 2, amount: 297.05, description: 'Automatic payment' };

  it('replaces unsaved edits once the user confirms', async () => {
    vi.mocked(api.reparseInboxItem).mockResolvedValue({ id: 4, state: 'QUEUED' });
    const { user, queryClient } = await renderQueue(email);
    await user.type(screen.getByLabelText('Description'), ' edited');

    await user.click(screen.getByRole('button', { name: 'Read again' }));
    expect(api.reparseInboxItem).not.toHaveBeenCalled();
    await confirmModal();
    expect(api.reparseInboxItem).toHaveBeenCalledWith(4);
    expect(screen.queryByRole('button', { name: /save/i })).not.toBeInTheDocument();

    act(() => {
      queryClient.setQueryData(queryKeys.inbox, [reread]);
    });
    expect(await screen.findByLabelText('Description')).toHaveValue('Automatic payment');
  });

  it('shows newer values but never overwrites edits when the item changes by itself', async () => {
    const { user, queryClient } = await renderQueue(email, second);
    await user.click(row(/Second receipt/));
    await user.type(screen.getByLabelText('Description'), ' edited');

    act(() => {
      queryClient.setQueryData(queryKeys.inbox, [
        reread,
        { ...second, version: 2, description: 'Server value' },
      ]);
    });

    await waitFor(() => expect(row(/Automatic payment/)).toBeInTheDocument());
    expect(screen.getByLabelText('Description')).toHaveValue('Second receipt edited');
  });

  it('is not offered for statement rows', async () => {
    await renderQueue({ ...receipt, origin: 'VENMO' });
    expect(screen.queryByRole('button', { name: 'Read again' })).not.toBeInTheDocument();
  });

  it('retries an unreadable item from its row and reports a failure', async () => {
    const failed = { ...receipt, state: 'FAILED', errorMessage: 'No text found' };
    const { user } = await renderQueue(failed);
    expect(screen.getByText('No text found')).toBeInTheDocument();
    vi.mocked(api.reparseInboxItem).mockRejectedValueOnce(new Error('Unavailable'));

    await user.click(screen.getByRole('button', { name: 'Try again: First receipt' }));

    await waitFor(() =>
      expect(notifications.show).toHaveBeenCalledWith(
        expect.objectContaining({ title: 'Retry failed' })
      )
    );
  });
});

describe('dismissing an item', () => {
  it('opens the neighbor after confirmation', async () => {
    const { user } = await renderQueue(receipt, second);
    await user.click(screen.getByRole('button', { name: 'Dismiss' }));
    expect(api.dismissInboxItem).not.toHaveBeenCalled();

    await confirmModal();

    await waitFor(() => expect(openTitle()).toHaveTextContent('Second receipt'));
    expect(openTitle()).toHaveFocus();
  });

  it('keeps the item open when dismissing fails', async () => {
    const { user } = await renderQueue(receipt, second);
    vi.mocked(api.dismissInboxItem).mockRejectedValueOnce(new Error('Unavailable'));
    await user.click(screen.getByRole('button', { name: 'Dismiss' }));
    await confirmModal();

    expect(notifications.show).toHaveBeenCalledWith(
      expect.objectContaining({ title: 'Dismiss failed' })
    );
    expect(openTitle()).toHaveTextContent('First receipt');
  });
});
