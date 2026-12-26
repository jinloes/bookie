import { act, renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../api/index.js';
import { createQueryWrapper, createTestQueryClient } from '../test/render.jsx';
import { useRestoreBackup } from './useRestoreBackup.js';

vi.mock('../api/index.js');

describe('useRestoreBackup', () => {
  let queryClient;
  let invalidateQueries;

  beforeEach(() => {
    vi.clearAllMocks();
    queryClient = createTestQueryClient();
    invalidateQueries = vi.spyOn(queryClient, 'invalidateQueries');
  });

  const renderRestore = () =>
    renderHook(useRestoreBackup, { wrapper: createQueryWrapper(queryClient) });

  it('invalidates every query after the restore', async () => {
    vi.mocked(api.restoreBackup).mockResolvedValue({ message: 'restored' });
    const { result } = renderRestore();

    await act(() => result.current.restore('file-1'));

    expect(api.restoreBackup).toHaveBeenCalledWith('file-1');
    expect(invalidateQueries).toHaveBeenCalledWith();
    expect(result.current.restoringId).toBeNull();
  });

  it('keeps the cached data when the restore fails', async () => {
    vi.mocked(api.restoreBackup).mockRejectedValue(new Error('damaged'));
    const { result } = renderRestore();

    await act(async () => {
      await expect(result.current.restore('file-1')).rejects.toThrow('damaged');
    });

    expect(invalidateQueries).not.toHaveBeenCalled();
    expect(result.current.restoringId).toBeNull();
  });
});
