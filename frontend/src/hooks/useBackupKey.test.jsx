import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import * as api from '../api/index.js';
import { createQueryWrapper, createTestQueryClient } from '../test/render.jsx';
import { useBackupKey } from './useBackupKey.js';

vi.mock('../api/index.js');

describe('useBackupKey', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.getBackupStatus).mockResolvedValue({ keyConfirmed: false });
  });

  const renderKey = () =>
    renderHook(useBackupKey, { wrapper: createQueryWrapper(createTestQueryClient()) });

  it('shows the key and hides it once confirmed', async () => {
    vi.mocked(api.revealBackupKey).mockResolvedValue({ key: 'secret-key' });
    vi.mocked(api.confirmBackupKey).mockResolvedValue(undefined);
    const { result } = renderKey();
    expect(result.current.unconfirmed).toBe(false);
    await waitFor(() => expect(result.current.unconfirmed).toBe(true));

    await act(() => result.current.revealKey());
    expect(result.current.revealedKey).toBe('secret-key');

    vi.mocked(api.getBackupStatus).mockResolvedValue({ keyConfirmed: true });
    await act(() => result.current.confirmKey());

    expect(result.current.revealedKey).toBeNull();
    await waitFor(() => expect(result.current.unconfirmed).toBe(false));
  });

  it('keeps no key when revealing fails', async () => {
    vi.mocked(api.revealBackupKey).mockRejectedValue(new Error('already confirmed'));
    const { result } = renderKey();

    await act(async () => {
      await expect(result.current.revealKey()).rejects.toThrow('already confirmed');
    });

    expect(result.current.revealedKey).toBeNull();
    expect(result.current.pending).toBeNull();
  });
});
