import { beforeEach, describe, expect, it, vi } from 'vitest';
import { act, renderHook } from '@testing-library/react';
import { notifications } from '@mantine/notifications';
import * as api from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { createQueryWrapper, createTestQueryClient } from '../test/render.jsx';
import { useDeleteKeywordRule } from './useDeleteKeywordRule.js';

vi.mock('@mantine/notifications', () => ({ notifications: { show: vi.fn() } }));
vi.mock('../api/index.js', () => ({
  deleteActivityKeyword: vi.fn(),
  deleteCounterpartyKeyword: vi.fn(),
  deletePropertyKeyword: vi.fn(),
}));

describe('useDeleteKeywordRule', () => {
  let queryClient;

  beforeEach(() => {
    vi.clearAllMocks();
    queryClient = createTestQueryClient();
  });

  it('deletes an activity keyword and invalidates activityKeywords', async () => {
    vi.mocked(api.deleteActivityKeyword).mockResolvedValue(undefined);
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    const { result } = renderHook(() => useDeleteKeywordRule('activity'), {
      wrapper: createQueryWrapper(queryClient),
    });

    await act(async () => {
      await result.current.deleteKeywordRule({ id: 7, keyword: 'staples' });
    });

    expect(api.deleteActivityKeyword).toHaveBeenCalledWith(7);
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.activityKeywords });
    expect(notifications.show).toHaveBeenCalledWith(expect.objectContaining({ color: 'green' }));
  });

  it('deletes counterparty and property keywords and handles errors', async () => {
    vi.mocked(api.deleteCounterpartyKeyword).mockResolvedValue(undefined);
    vi.mocked(api.deletePropertyKeyword).mockRejectedValue(new Error('Not found'));
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');

    const cpHook = renderHook(() => useDeleteKeywordRule('counterparty'), {
      wrapper: createQueryWrapper(queryClient),
    });
    await act(async () => {
      await cpHook.result.current.deleteKeywordRule({ id: 11, keyword: 'acwd' });
    });
    expect(api.deleteCounterpartyKeyword).toHaveBeenCalledWith(11);
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.counterpartyKeywords });

    const propHook = renderHook(() => useDeleteKeywordRule('property'), {
      wrapper: createQueryWrapper(queryClient),
    });
    await act(async () => {
      await propHook.result.current.deleteKeywordRule({ id: 22, keyword: 'oak' });
    });
    expect(api.deletePropertyKeyword).toHaveBeenCalledWith(22);
    expect(notifications.show).toHaveBeenCalledWith(expect.objectContaining({ color: 'red' }));
  });
});
