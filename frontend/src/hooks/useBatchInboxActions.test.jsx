import { act, renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../api/index.js';
import { createQueryWrapper, createTestQueryClient } from '../test/render.jsx';
import { queryKeys } from '../queryKeys.js';

vi.mock('@mantine/notifications', () => ({ notifications: { show: vi.fn() } }));
vi.mock('../api/index.js');

import { notifications } from '@mantine/notifications';
import { useBatchInboxActions } from './useBatchInboxActions.js';

describe('useBatchInboxActions', () => {
  let queryClient;

  beforeEach(() => {
    vi.clearAllMocks();
    queryClient = createTestQueryClient();
  });

  it('saves selected items, invalidates ledger/report/inbox caches, and reports partial failures', async () => {
    vi.mocked(api.batchSaveInboxItems).mockResolvedValue({
      succeededIds: [1],
      failures: [{ id: 2, message: 'Amount must be positive' }],
    });
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    const onSaved = vi.fn();
    const { result } = renderHook(() => useBatchInboxActions({ onSaved }), {
      wrapper: createQueryWrapper(queryClient),
    });

    await act(async () => {
      await result.current.batchSave([
        {
          id: 1,
          request: {
            direction: 'INCOME',
            amount: 100,
            date: '2026-06-01',
            description: 'Rent',
            activityId: 10,
            neutralCategoryId: 30,
          },
        },
      ]);
    });

    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.inbox });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.transactions });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.receipts });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.financialActivities });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.counterparties });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.outlookRentalEmailsAll });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.activityKeywords });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.counterpartyKeywords });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.propertyKeywords });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: ['reports'] });
    expect(onSaved).toHaveBeenCalledWith([1]);
    expect(notifications.show).toHaveBeenCalledWith(
      expect.objectContaining({ color: 'yellow', title: 'Batch save partially completed' })
    );
  });

  it('chunks >100 items across batchDismiss calls and invalidates inbox, receipts, and outlook emails', async () => {
    vi.mocked(api.batchDismissInboxItems)
      .mockResolvedValueOnce({
        succeededIds: Array.from({ length: 100 }, (_, i) => i + 1),
        failures: [],
      })
      .mockResolvedValueOnce({
        succeededIds: [101, 102],
        failures: [],
      });
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    const { result } = renderHook(() => useBatchInboxActions(), {
      wrapper: createQueryWrapper(queryClient),
    });

    const ids = Array.from({ length: 102 }, (_, i) => i + 1);
    let outcome;
    await act(async () => {
      outcome = await result.current.batchDismiss(ids);
    });

    expect(api.batchDismissInboxItems).toHaveBeenCalledTimes(2);
    expect(vi.mocked(api.batchDismissInboxItems).mock.calls[0][0]).toHaveLength(100);
    expect(vi.mocked(api.batchDismissInboxItems).mock.calls[1][0]).toEqual([101, 102]);
    expect(outcome.succeededIds).toHaveLength(102);
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.inbox });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.receipts });
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.outlookRentalEmailsAll });
    expect(notifications.show).toHaveBeenCalledWith(
      expect.objectContaining({ color: 'green', title: 'Items dismissed' })
    );
  });
});
