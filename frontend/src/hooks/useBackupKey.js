import { useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { confirmBackupKey, getBackupStatus, revealBackupKey } from '../api/index.js';
import { queryKeys } from '../queryKeys.js';

// Nested under the backups key so invalidating the backup list also refreshes the status.
export const BACKUP_STATUS_KEY = [...queryKeys.backups, 'status'];

/** The backup encryption key: whether the user saved it, and showing it until they have. */
export function useBackupKey() {
  const queryClient = useQueryClient();
  const { data: status } = useQuery({ queryKey: BACKUP_STATUS_KEY, queryFn: getBackupStatus });
  const [pending, setPending] = useState(null);
  const [revealedKey, setRevealedKey] = useState(null);

  const run = async (name, action) => {
    setPending(name);
    try {
      await action();
    } finally {
      setPending(null);
    }
  };

  const revealKey = () =>
    run('reveal', async () => {
      const { key } = await revealBackupKey();
      setRevealedKey(key);
    });

  const confirmKey = () =>
    run('confirm', async () => {
      await confirmBackupKey();
      await queryClient.invalidateQueries({ queryKey: queryKeys.backups });
      setRevealedKey(null);
    });

  return {
    unconfirmed: status?.keyConfirmed === false,
    pending,
    revealedKey,
    revealKey,
    confirmKey,
  };
}
