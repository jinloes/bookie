import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { notifications } from '@mantine/notifications';
import { deleteReceipt, uploadReceipt } from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { getErrorMessage } from '../utils/errors.js';

/**
 * Owns receipt upload and delete mutations along with receipts query invalidation
 * and user-facing failure notifications.
 */
export function useReceiptActions() {
  const queryClient = useQueryClient();
  const [receiptFile, setReceiptFile] = useState(null);
  const [uploadingReceipt, setUploadingReceipt] = useState(false);
  const [uploadResult, setUploadResult] = useState(null);

  const handleReceiptUpload = async () => {
    if (!receiptFile) return null;
    setUploadingReceipt(true);
    setUploadResult(null);
    try {
      const result = await uploadReceipt(receiptFile);
      setUploadResult(result);
      setReceiptFile(null);
      queryClient.invalidateQueries({ queryKey: queryKeys.receipts });
      return result;
    } catch (err) {
      notifications.show({
        title: 'Upload failed',
        message: getErrorMessage(err, 'Receipt upload failed. Please try again.'),
        color: 'red',
      });
      return null;
    } finally {
      setUploadingReceipt(false);
    }
  };

  const deleteReceiptById = async (itemId) => {
    try {
      await deleteReceipt(itemId);
      queryClient.invalidateQueries({ queryKey: queryKeys.receipts });
      return true;
    } catch (err) {
      notifications.show({
        title: 'Delete failed',
        message: getErrorMessage(err, 'Could not delete the receipt. Please try again.'),
        color: 'red',
      });
      return false;
    }
  };

  return {
    receiptFile,
    setReceiptFile,
    uploadingReceipt,
    uploadResult,
    handleReceiptUpload,
    deleteReceiptById,
  };
}
