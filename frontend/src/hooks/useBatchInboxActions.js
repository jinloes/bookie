import { useState } from 'react';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { batchDismissInboxItems, batchSaveInboxItems } from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { getErrorMessage } from '../utils/errors.js';

const BATCH_CHUNK_SIZE = 100;

function chunkItems(items, size = BATCH_CHUNK_SIZE) {
  const chunks = [];
  for (let i = 0; i < items.length; i += size) {
    chunks.push(items.slice(i, i + size));
  }
  return chunks;
}

/**
 * @param {{ onSaved?: (item?: any) => void }} [options]
 */
export function useBatchInboxActions({ onSaved = undefined } = {}) {
  const queryClient = useQueryClient();
  const [batchSaving, setBatchSaving] = useState(false);
  const [batchDismissing, setBatchDismissing] = useState(false);

  const invalidateSaveRelatedQueries = async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: queryKeys.inbox }),
      queryClient.invalidateQueries({ queryKey: queryKeys.transactions }),
      queryClient.invalidateQueries({ queryKey: queryKeys.receipts }),
      queryClient.invalidateQueries({ queryKey: queryKeys.financialActivities }),
      queryClient.invalidateQueries({ queryKey: queryKeys.counterparties }),
      queryClient.invalidateQueries({ queryKey: queryKeys.outlookRentalEmailsAll }),
      queryClient.invalidateQueries({ queryKey: queryKeys.activityKeywords }),
      queryClient.invalidateQueries({ queryKey: queryKeys.counterpartyKeywords }),
      queryClient.invalidateQueries({ queryKey: queryKeys.propertyKeywords }),
      queryClient.invalidateQueries({ queryKey: ['reports'] }),
    ]);
  };

  const batchSave = async (entries) => {
    if (!entries?.length || batchSaving) {
      return { succeededIds: [], failures: [] };
    }
    setBatchSaving(true);
    try {
      const succeededIds = [];
      const failures = [];
      for (const chunk of chunkItems(entries)) {
        const result = await batchSaveInboxItems(chunk);
        succeededIds.push(...(result?.succeededIds ?? []));
        failures.push(...(result?.failures ?? []));
      }
      await invalidateSaveRelatedQueries();
      if (succeededIds.length > 0) {
        onSaved?.(succeededIds);
      }
      if (failures.length === 0) {
        notifications.show({
          title: 'Items saved',
          message: `Saved ${succeededIds.length} item${succeededIds.length === 1 ? '' : 's'} to the ledger.`,
          color: 'green',
        });
      } else {
        notifications.show({
          title: succeededIds.length > 0 ? 'Batch save partially completed' : 'Batch save failed',
          message: `Saved ${succeededIds.length}; ${failures.length} failed (${failures[0].message || 'check item fields'}).`,
          color: succeededIds.length > 0 ? 'yellow' : 'red',
        });
      }
      return { succeededIds, failures };
    } catch (error) {
      notifications.show({
        title: 'Batch save failed',
        message: getErrorMessage(error, 'Could not save the selected items.'),
        color: 'red',
      });
      return { succeededIds: [], failures: [] };
    } finally {
      setBatchSaving(false);
    }
  };

  const batchDismiss = async (ids) => {
    if (!ids?.length || batchDismissing) {
      return { succeededIds: [], failures: [] };
    }
    setBatchDismissing(true);
    try {
      const succeededIds = [];
      const failures = [];
      for (const chunk of chunkItems(ids)) {
        const result = await batchDismissInboxItems(chunk);
        succeededIds.push(...(result?.succeededIds ?? []));
        failures.push(...(result?.failures ?? []));
      }
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: queryKeys.inbox }),
        queryClient.invalidateQueries({ queryKey: queryKeys.receipts }),
        queryClient.invalidateQueries({ queryKey: queryKeys.outlookRentalEmailsAll }),
      ]);
      if (failures.length === 0) {
        notifications.show({
          title: 'Items dismissed',
          message: `Dismissed ${succeededIds.length} item${succeededIds.length === 1 ? '' : 's'}.`,
          color: 'green',
        });
      } else {
        notifications.show({
          title:
            succeededIds.length > 0 ? 'Batch dismiss partially completed' : 'Batch dismiss failed',
          message: `Dismissed ${succeededIds.length}; ${failures.length} could not be dismissed.`,
          color: succeededIds.length > 0 ? 'yellow' : 'red',
        });
      }
      return { succeededIds, failures };
    } catch (error) {
      notifications.show({
        title: 'Batch dismiss failed',
        message: getErrorMessage(error, 'Could not dismiss the selected items.'),
        color: 'red',
      });
      return { succeededIds: [], failures: [] };
    } finally {
      setBatchDismissing(false);
    }
  };

  return {
    batchSaving,
    batchDismissing,
    batchSave,
    batchDismiss,
  };
}
