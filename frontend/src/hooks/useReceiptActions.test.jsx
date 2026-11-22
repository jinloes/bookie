import { act, renderHook } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { notifications } from '@mantine/notifications';
import * as api from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { createQueryWrapper, createTestQueryClient } from '../test/render.jsx';
import { useReceiptActions } from './useReceiptActions.js';

vi.mock('../api/index.js');
vi.mock('@mantine/notifications', () => ({
  notifications: {
    show: vi.fn(),
  },
}));

describe('useReceiptActions', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('uploads the selected receipt, clears file selection, and invalidates receipts query', async () => {
    const queryClient = createTestQueryClient();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    const file = new File(['pdf'], 'invoice.pdf', { type: 'application/pdf' });
    const uploadResponse = { duplicate: false, receipt: { id: 'rec-1', name: 'invoice.pdf' } };
    vi.mocked(api.uploadReceipt).mockResolvedValue(uploadResponse);

    const { result } = renderHook(() => useReceiptActions(), {
      wrapper: createQueryWrapper(queryClient),
    });

    act(() => {
      result.current.setReceiptFile(file);
    });

    await act(async () => {
      await result.current.handleReceiptUpload();
    });

    expect(api.uploadReceipt).toHaveBeenCalledWith(file);
    expect(result.current.receiptFile).toBeNull();
    expect(result.current.uploadResult).toEqual(uploadResponse);
    expect(result.current.uploadingReceipt).toBe(false);
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.receipts });
  });

  it('shows a red notification and preserves selected file when upload fails', async () => {
    const queryClient = createTestQueryClient();
    const file = new File(['pdf'], 'broken.pdf', { type: 'application/pdf' });
    vi.mocked(api.uploadReceipt).mockRejectedValue(new Error('OneDrive quota full'));

    const { result } = renderHook(() => useReceiptActions(), {
      wrapper: createQueryWrapper(queryClient),
    });

    act(() => {
      result.current.setReceiptFile(file);
    });

    await act(async () => {
      await result.current.handleReceiptUpload();
    });

    expect(result.current.receiptFile).toBe(file);
    expect(result.current.uploadingReceipt).toBe(false);
    expect(notifications.show).toHaveBeenCalledWith({
      title: 'Upload failed',
      message: 'OneDrive quota full',
      color: 'red',
    });
  });

  it('deletes a receipt and invalidates receipts query on success', async () => {
    const queryClient = createTestQueryClient();
    const invalidateSpy = vi.spyOn(queryClient, 'invalidateQueries');
    vi.mocked(api.deleteReceipt).mockResolvedValue(undefined);

    const { result } = renderHook(() => useReceiptActions(), {
      wrapper: createQueryWrapper(queryClient),
    });

    let deleted;
    await act(async () => {
      deleted = await result.current.deleteReceiptById('rec-9');
    });

    expect(deleted).toBe(true);
    expect(api.deleteReceipt).toHaveBeenCalledWith('rec-9');
    expect(invalidateSpy).toHaveBeenCalledWith({ queryKey: queryKeys.receipts });
  });

  it('shows a red notification when deleting a receipt fails', async () => {
    const queryClient = createTestQueryClient();
    vi.mocked(api.deleteReceipt).mockRejectedValue(new Error('Item locked'));

    const { result } = renderHook(() => useReceiptActions(), {
      wrapper: createQueryWrapper(queryClient),
    });

    let deleted;
    await act(async () => {
      deleted = await result.current.deleteReceiptById('rec-9');
    });

    expect(deleted).toBe(false);
    expect(notifications.show).toHaveBeenCalledWith({
      title: 'Delete failed',
      message: 'Item locked',
      color: 'red',
    });
  });
});
