import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { restoreBackup } from '../api/index.js';

/** Restores a backup, then reloads everything, because a restore replaces all data. */
export function useRestoreBackup() {
  const queryClient = useQueryClient();
  const [restoringId, setRestoringId] = useState(null);

  const restore = async (fileId) => {
    setRestoringId(fileId);
    try {
      await restoreBackup(fileId);
      await queryClient.invalidateQueries();
    } finally {
      setRestoringId(null);
    }
  };

  return { restore, restoringId };
}
