import { act, renderHook, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { focusManager } from '@tanstack/react-query';
import * as api from '../api/index.js';
import { createQueryWrapper, createTestQueryClient } from '../test/render.jsx';
import { useOutlookStatus } from './useOutlookStatus.js';

vi.mock('../api/index.js');
const getOutlookStatus = vi.mocked(api.getOutlookStatus);

describe('useOutlookStatus', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    getOutlookStatus.mockResolvedValue({ connected: true, hasWholeDriveRead: false });
  });

  const renderStatus = (options) =>
    renderHook(() => useOutlookStatus(options), {
      wrapper: createQueryWrapper(createTestQueryClient()),
    });

  const returnToWindow = () =>
    act(async () => {
      focusManager.setFocused(false);
      focusManager.setFocused(true);
      window.dispatchEvent(new window.Event('focus'));
    });

  it('does not recheck a working connection when the window regains focus', async () => {
    const { result } = renderStatus();
    await waitFor(() => expect(result.current.connected).toBe(true));

    await returnToWindow();

    expect(getOutlookStatus).toHaveBeenCalledTimes(1);
  });

  it('rechecks on focus until the read access it waits for is granted', async () => {
    const { result } = renderStatus({ awaitsWholeDriveRead: true });
    await waitFor(() => expect(result.current.connected).toBe(true));

    getOutlookStatus.mockResolvedValue({ connected: true, hasWholeDriveRead: true });
    await returnToWindow();
    await waitFor(() => expect(result.current.hasWholeDriveRead).toBe(true));
    await returnToWindow();

    expect(getOutlookStatus).toHaveBeenCalledTimes(2);
  });

  it('rechecks on focus while disconnected, as after signing in from a browser', async () => {
    getOutlookStatus.mockResolvedValue({ connected: false });
    const { result } = renderStatus();
    await waitFor(() => expect(result.current.data).toBeDefined());

    getOutlookStatus.mockResolvedValue({ connected: true, hasWholeDriveRead: false });
    await returnToWindow();

    await waitFor(() => expect(result.current.connected).toBe(true));
  });
});
