import React from 'react';
import { describe, it, expect, vi, beforeEach } from 'vitest';
import { act, screen, waitFor } from '@testing-library/react';
import * as api from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { renderWithProviders } from '../test/render.jsx';
import RentalEmails from './RentalEmails.jsx';

vi.mock('../api/index.js');
vi.mock('../hooks/useOutlookStatus.js', () => ({
  useOutlookStatus: () => ({ connected: true, isChecking: false, isDisconnected: false }),
}));

const mockGetOutlookRentalEmails = vi.mocked(api.getOutlookRentalEmails);
const mockGetFinancialActivities = vi.mocked(api.getFinancialActivities);
const mockGetInboxItems = vi.mocked(api.getInboxItems);

describe('RentalEmails', () => {
  const currentYear = new Date().getFullYear();

  beforeEach(() => {
    vi.clearAllMocks();
    mockGetFinancialActivities.mockResolvedValue([]);
    mockGetInboxItems.mockResolvedValue([]);
  });

  it('requests the selected year when the year filter changes', async () => {
    mockGetOutlookRentalEmails.mockResolvedValue({ emails: [], page: 0, hasMore: false });
    const { user } = renderWithProviders(<RentalEmails onQueued={vi.fn()} refreshKey={0} />);

    await waitFor(() => expect(mockGetOutlookRentalEmails).toHaveBeenCalledWith(0, currentYear));

    await user.click(screen.getByRole('combobox', { name: 'Email year' }));
    await user.click(await screen.findByRole('option', { name: String(currentYear - 1) }));

    await waitFor(() =>
      expect(mockGetOutlookRentalEmails).toHaveBeenCalledWith(0, currentYear - 1)
    );
  });

  const email = (id, subject) => ({
    id,
    subject,
    sender: 'Utility',
    receivedAt: `${currentYear}-02-01T10:00:00Z`,
    preview: 'Amount due',
  });

  it('follows parsing through the inbox without reading Outlook again', async () => {
    mockGetOutlookRentalEmails.mockResolvedValue({
      emails: [email('msg-1', 'Electric bill')],
      page: 0,
      hasMore: false,
    });
    mockGetInboxItems.mockResolvedValue([
      { id: 1, outlookMessageId: 'msg-1', state: 'PROCESSING' },
    ]);

    const { queryClient } = renderWithProviders(<RentalEmails onQueued={vi.fn()} refreshKey={0} />);
    expect(await screen.findByText('In Review Queue')).toBeInTheDocument();

    mockGetInboxItems.mockResolvedValue([{ id: 1, outlookMessageId: 'msg-1', state: 'FAILED' }]);
    await act(() => queryClient.invalidateQueries({ queryKey: queryKeys.inbox }));

    expect(await screen.findByRole('button', { name: 'Retry' })).toBeInTheDocument();
    expect(mockGetOutlookRentalEmails).toHaveBeenCalledTimes(1);
  });

  it('counts an email as failed only when every item made from it failed', async () => {
    mockGetOutlookRentalEmails.mockResolvedValue({
      emails: [email('msg-1', 'Two attachments'), email('msg-2', 'Not queued')],
      page: 0,
      hasMore: false,
    });
    mockGetInboxItems.mockResolvedValue([
      { id: 1, outlookMessageId: 'msg-1', state: 'READY' },
      { id: 2, outlookMessageId: 'msg-1', state: 'FAILED' },
      { id: 3, state: 'FAILED' },
    ]);

    const { user } = renderWithProviders(<RentalEmails onQueued={vi.fn()} refreshKey={0} />);

    expect(await screen.findByText('In Review Queue')).toBeInTheDocument();
    expect(screen.queryByText('Parsing failed')).not.toBeInTheDocument();
    expect(screen.getAllByRole('button', { name: 'Send to Review Queue' })).toHaveLength(1);

    await user.click(screen.getByRole('switch', { name: 'Hide queued' }));

    expect(screen.queryByText('Two attachments')).not.toBeInTheDocument();
    expect(screen.getByText('Not queued')).toBeInTheDocument();
  });
});
