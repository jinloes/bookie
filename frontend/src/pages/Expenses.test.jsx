import React from 'react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import * as api from '../api/index.js';
import * as persistentStore from '../utils/persistentStore.js';
import { screen, waitFor, within } from '@testing-library/react';
import { renderWithProviders } from '../test/render.jsx';

vi.mock('@mantine/notifications', () => ({ notifications: { show: vi.fn() } }));

vi.mock('@mantine/modals', () => ({ modals: { openConfirmModal: vi.fn() } }));
import { modals } from '@mantine/modals';
const mockOpenConfirmModal = vi.mocked(modals.openConfirmModal);

vi.mock('../api/index.js', async (importOriginal) => {
  /** @type {typeof import('../api/index.js')} */
  const actual = await importOriginal();
  return {
    toLedgerRow: actual.toLedgerRow,
    getTransactions: vi.fn(),
    getTransactionYears: vi.fn(),
    createTransaction: vi.fn(),
    updateTransaction: vi.fn(),
    deleteTransaction: vi.fn(),
    getFinancialActivities: vi.fn(),
    getFinancialCategories: vi.fn(),
    getProperties: vi.fn(),
    getCounterparties: vi.fn(),
    createCounterparty: vi.fn(),
    uploadReceipt: vi.fn(),
  };
});
const mockGetTransactions = vi.mocked(api.getTransactions);
const mockCreateTransaction = vi.mocked(api.createTransaction);
const mockUpdateTransaction = vi.mocked(api.updateTransaction);
const mockDeleteTransaction = vi.mocked(api.deleteTransaction);
const mockGetFinancialActivities = vi.mocked(api.getFinancialActivities);
const mockGetFinancialCategories = vi.mocked(api.getFinancialCategories);
const mockGetProperties = vi.mocked(api.getProperties);
const mockGetCounterparties = vi.mocked(api.getCounterparties);
const mockCreateCounterparty = vi.mocked(api.createCounterparty);
const mockUploadReceipt = vi.mocked(api.uploadReceipt);

vi.mock('../utils/persistentStore.js');
const mockGetPersisted = vi.mocked(persistentStore.getPersisted);

import { notifications } from '@mantine/notifications';
import { queryKeys } from '../queryKeys.js';
import Expenses from './Expenses.jsx';

const properties = [{ id: 1, name: 'Oak Street', address: '123 Oak Street' }];
/** @type {import('../api/index.js').NormalizedCounterpartyResponse[]} */
const payers = [{ id: 2, name: "Joe's Plumbing", type: 'COMPANY' }];
const activities = [
  {
    id: 10,
    name: 'Oak Street rental',
    active: true,
    owner: { id: 1, name: 'Household' },
    property: { id: 1, name: 'Oak Street' },
  },
];
/** @type {import('../generated/api/models/FinancialCategoryResponse').FinancialCategoryResponse[]} */
const financialCategories = [
  { id: 20, key: 'REPAIRS', label: 'Repairs', direction: 'EXPENSE', neutralCategoryId: 120 },
];
/** @type {import('../api/index.js').TransactionResponse[]} */
const transactions = [
  {
    id: 11,
    version: 4,
    direction: 'EXPENSE',
    amount: 125,
    description: 'Plumbing repair',
    date: '2026-03-10',
    activity: activities[0],
    propertyId: 1,
    counterpartyId: 2,
    category: { id: 120, key: 'REPAIRS_AND_MAINTENANCE', label: 'Repairs and maintenance' },
    importReferences: [{ origin: 'MANUAL', externalId: null }],
    attachments: [],
  },
  {
    id: 12,
    version: 0,
    direction: 'INCOME',
    amount: 900,
    description: 'Rent received',
    date: '2026-03-01',
    activity: activities[0],
    propertyId: 1,
    category: { id: 130, key: 'RENTAL_INCOME', label: 'Rental income' },
    importReferences: [],
    attachments: [],
  },
];

beforeEach(() => {
  sessionStorage.clear();
  vi.clearAllMocks();
  mockGetPersisted.mockResolvedValue(undefined);
  mockGetTransactions.mockResolvedValue(transactions);
  vi.mocked(api.getTransactionYears).mockResolvedValue([2026, 2025]);
  mockGetFinancialActivities.mockResolvedValue(activities);
  mockGetFinancialCategories.mockResolvedValue(financialCategories);
  mockGetProperties.mockResolvedValue(properties);
  mockGetCounterparties.mockResolvedValue(payers);
  mockCreateTransaction.mockResolvedValue({ id: 13 });
  mockUpdateTransaction.mockResolvedValue({ id: 11 });
  mockDeleteTransaction.mockResolvedValue(null);
  mockCreateCounterparty.mockResolvedValue({ id: 9, name: 'New Payer', type: 'COMPANY' });
  mockUploadReceipt.mockResolvedValue({ receipt: { id: 'receipt-1', name: 'receipt.pdf' } });
});

function renderExpenses() {
  return renderWithProviders(<Expenses />);
}

function getField(scope, path) {
  const field = scope.querySelector(`[data-path="${path}"]`);
  if (!field) {
    throw new Error(`Could not find field for path ${path}`);
  }
  return field;
}

async function openDrawer(user, buttonName, dialogName) {
  await user.click(screen.getByRole('button', { name: buttonName }));
  return screen.findByRole('dialog', { name: dialogName });
}

async function selectOption(user, scope, path) {
  await user.click(getField(scope, path));
  await user.keyboard('{ArrowDown}{Enter}');
}

async function fillExpenseForm(user, scope, values) {
  await user.click(getField(scope, 'amount'));
  await user.paste(values.amount);
  await user.click(getField(scope, 'description'));
  await user.paste(values.description);
  await user.clear(getField(scope, 'date'));
  await user.paste(values.date);
  await selectOption(user, scope, 'payerId');
  const activityField = scope.querySelector('input[placeholder="Select activity"]');
  if (!activityField) throw new Error('Could not find activity selector');
  await user.click(activityField);
  await user.keyboard('{ArrowDown}{Enter}');
  await waitFor(() => expect(mockGetFinancialCategories).toHaveBeenCalledWith('EXPENSE', '10'));
  await selectOption(user, scope, 'categoryId');
}

describe('Expenses', () => {
  it('recovers from a failed ledger load without showing an empty balance', async () => {
    mockGetTransactions.mockRejectedValueOnce(new Error('Unavailable'));
    const { user } = renderWithProviders(<Expenses />);
    expect(await screen.findByText('Could not load expenses.')).toBeInTheDocument();
    expect(screen.queryByText('No expense records yet')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Try again' }));
    expect(await screen.findByText('Plumbing repair')).toBeInTheDocument();
    expect(screen.getByRole('group', { name: 'Expense summary' })).toHaveTextContent('-$125.00');
  });

  it('renders only expense transactions with their resolved property, payer and category', async () => {
    const { user } = renderExpenses();

    expect(await screen.findByText('Plumbing repair')).toBeInTheDocument();
    expect(screen.queryByText('Rent received')).not.toBeInTheDocument();
    expect(screen.getByText('1 expense')).toBeInTheDocument();
    expect(screen.getAllByText('-$125.00').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Oak Street').length).toBeGreaterThan(0);
    expect(screen.getAllByText("Joe's Plumbing").length).toBeGreaterThan(0);
    expect(screen.getAllByText('Repairs and maintenance').length).toBeGreaterThan(0);
    expect(mockGetTransactions).toHaveBeenCalledTimes(1);

    const search = screen.getByPlaceholderText('Search expenses…');
    await user.type(search, 'nomatch');
    expect(await screen.findByText('0 of 1 expenses')).toBeInTheDocument();
    expect(screen.getByRole('group', { name: 'Expense summary' })).not.toHaveTextContent('Total');
    expect(screen.getByText('No expenses match the current filters')).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /clear filters/i }));
    expect(await screen.findByText('Plumbing repair')).toBeInTheDocument();
  });

  it('creates an expense transaction with the neutral category and counterparty', async () => {
    const { queryClient, user } = renderExpenses();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');

    await screen.findByText('Plumbing repair');
    const dialog = await openDrawer(user, /\+ add expense/i, /new expense/i);

    await fillExpenseForm(user, dialog, {
      amount: '250',
      description: 'Water heater repair',
      date: '2026-04-15',
      payerOption: "Joe's Plumbing (Company)",
      propertyOption: 'Oak Street',
      categoryOption: 'Line 14 — Repairs',
    });

    await user.click(within(dialog).getByRole('button', { name: /^save$/i }));

    await waitFor(() => expect(mockCreateTransaction).toHaveBeenCalledTimes(1));
    expect(mockCreateTransaction).toHaveBeenCalledWith(
      expect.objectContaining({
        amount: 250,
        direction: 'EXPENSE',
        description: 'Water heater repair',
        date: '2026-04-15',
        counterpartyId: 2,
        activityId: 10,
        neutralCategoryId: 120,
      })
    );
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.transactions });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.inbox });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['reports'] });
    expect(notifications.show).toHaveBeenCalledWith(
      expect.objectContaining({ title: 'Expense saved', color: 'green' })
    );
  });

  it('updates an existing expense with its version, references and source identity', async () => {
    const { user } = renderExpenses();

    const editButton = await screen.findByRole('button', {
      name: /edit expense plumbing repair/i,
    });
    await user.click(editButton);

    const dialog = await screen.findByRole('dialog', { name: /edit expense/i });
    const description = getField(dialog, 'description');
    await user.clear(description);
    await user.paste('Updated plumbing repair');
    await user.click(within(dialog).getByRole('button', { name: /^save$/i }));

    await waitFor(() => expect(mockUpdateTransaction).toHaveBeenCalledTimes(1));
    expect(mockUpdateTransaction).toHaveBeenCalledWith(
      11,
      expect.objectContaining({
        version: 4,
        direction: 'EXPENSE',
        description: 'Updated plumbing repair',
        counterpartyId: 2,
        activityId: 10,
        neutralCategoryId: 120,
      })
    );
    expect(mockUpdateTransaction.mock.calls[0][1].origin).toBeUndefined();
    expect(notifications.show).toHaveBeenCalledWith(
      expect.objectContaining({ title: 'Expense updated', color: 'green' })
    );
  });

  it('starts on the current year and loads another year when it is selected', async () => {
    const { user } = renderExpenses();
    await screen.findByText('Plumbing repair');
    const currentYear = new Date().getFullYear();
    expect(mockGetTransactions).toHaveBeenCalledExactlyOnceWith({
      direction: 'EXPENSE',
      year: currentYear,
    });

    const yearInput = screen.getByPlaceholderText('All years');
    expect(yearInput).toHaveValue(String(currentYear));
    await user.click(yearInput);
    await user.click(screen.getByRole('option', { name: '2025', hidden: true }));

    await waitFor(() =>
      expect(mockGetTransactions).toHaveBeenCalledWith({ direction: 'EXPENSE', year: 2025 })
    );
  });

  it('keeps showing all years after the year is cleared and the page is reopened', async () => {
    const { user, unmount } = renderExpenses();
    await screen.findByText('Plumbing repair');

    await user.click(screen.getByLabelText('Clear year'));
    await waitFor(() =>
      expect(mockGetTransactions).toHaveBeenLastCalledWith({ direction: 'EXPENSE' })
    );
    unmount();
    mockGetTransactions.mockClear();
    renderExpenses();

    await screen.findByText('Plumbing repair');
    expect(mockGetTransactions).toHaveBeenCalledExactlyOnceWith({ direction: 'EXPENSE' });
    expect(screen.getByPlaceholderText('All years')).toHaveValue('');
  });
  it('keeps an active persisted filterYear visible in year options even when that year has zero rows', async () => {
    sessionStorage.setItem('expenses.filterYear', JSON.stringify('2024'));
    mockGetTransactions.mockResolvedValue([]);
    vi.mocked(api.getTransactionYears).mockResolvedValue([]);

    renderExpenses();

    const yearSelect = await screen.findByPlaceholderText('All years');
    expect(yearSelect).toHaveValue('2024');
  });

  it('shows the API error when creating an expense fails', async () => {
    mockCreateTransaction.mockRejectedValueOnce(new Error('Expense save failed'));

    const { user } = renderExpenses();

    await screen.findByText('Plumbing repair');
    const dialog = await openDrawer(user, /\+ add expense/i, /new expense/i);

    await fillExpenseForm(user, dialog, {
      amount: '175',
      description: 'Leaky faucet',
      date: '2026-04-20',
      payerOption: "Joe's Plumbing (Company)",
      propertyOption: 'Oak Street',
      categoryOption: 'Line 14 — Repairs',
    });

    await user.click(within(dialog).getByRole('button', { name: /^save$/i }));

    expect(await within(dialog).findByText('Expense save failed')).toBeInTheDocument();
    expect(notifications.show).not.toHaveBeenCalled();
  });

  it('deletes an expense after confirmation and invalidates the expense queries', async () => {
    const { queryClient, user } = renderExpenses();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');

    const deleteButton = await screen.findByRole('button', {
      name: /delete expense plumbing repair/i,
    });
    await user.click(deleteButton);

    expect(mockOpenConfirmModal).toHaveBeenCalledTimes(1);
    const modalConfig = mockOpenConfirmModal.mock.calls[0][0];

    await modalConfig.onConfirm();

    await waitFor(() => expect(mockDeleteTransaction).toHaveBeenCalledWith(11, 4));
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.transactions });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['reports'] });
  });
});
