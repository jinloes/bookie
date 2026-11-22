import React from 'react';
import { describe, it, expect, vi } from 'vitest';
import { screen } from '@testing-library/react';
import { renderWithProviders } from '../test/render.jsx';
import { STATEMENT_SOURCE } from '../hooks/useImportIncomeStatement.js';
import { IncomesImportDrawer } from './IncomesImportDrawer.jsx';

function renderDrawer(overrides = {}) {
  const importForm = {
    opened: true,
    source: STATEMENT_SOURCE.VENMO,
    setSource: vi.fn(),
    direction: 'BOTH',
    setDirection: vi.fn(),
    payerId: null,
    setPayerId: vi.fn(),
    activityId: null,
    setActivityId: vi.fn(),
    activityOptions: [],
    payerOptions: [],
    file: new File(['a,b'], 'venmo-2026.csv', { type: 'text/csv' }),
    setFile: vi.fn(),
    error: null,
    submitting: false,
    onCancel: vi.fn(),
    onSubmit: vi.fn(),
    ...overrides,
  };
  renderWithProviders(<IncomesImportDrawer importForm={importForm} />);
  return importForm;
}

describe('IncomesImportDrawer', () => {
  it('shows the import status and locks the form while importing', async () => {
    renderDrawer({ submitting: true });

    expect(await screen.findByRole('status')).toHaveTextContent(
      'Importing venmo-2026.csv… Large statements can take a minute.'
    );
    expect(screen.getByRole('button', { name: /cancel/i })).toBeDisabled();
    expect(screen.getByRole('combobox', { name: 'Activity context (optional)' })).toBeDisabled();
    expect(screen.getByRole('combobox', { name: 'Payer filter (optional)' })).toBeDisabled();
  });

  it('shows no status and leaves the form and direction selector editable when idle', async () => {
    const importForm = renderDrawer();

    expect(await screen.findByRole('button', { name: /^import$/i })).toBeEnabled();
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: /cancel/i })).toBeEnabled();
    expect(screen.getByRole('radio', { name: 'Expenses only' })).toBeInTheDocument();
    expect(importForm.direction).toBe('BOTH');
  });
});
