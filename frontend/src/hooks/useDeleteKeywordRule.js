import { useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { notifications } from '@mantine/notifications';
import {
  deleteActivityKeyword,
  deleteCounterpartyKeyword,
  deletePropertyKeyword,
} from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { getErrorMessage } from '../utils/errors.js';

const RULE_CONFIG = {
  activity: {
    fn: deleteActivityKeyword,
    queryKey: queryKeys.activityKeywords,
  },
  counterparty: {
    fn: deleteCounterpartyKeyword,
    queryKey: queryKeys.counterpartyKeywords,
  },
  property: {
    fn: deletePropertyKeyword,
    queryKey: queryKeys.propertyKeywords,
  },
};

/**
 * Deletes a learned keyword association and invalidates the corresponding keyword query cache.
 *
 * @param {'activity' | 'counterparty' | 'property'} kind
 */
export function useDeleteKeywordRule(kind) {
  const queryClient = useQueryClient();
  const [deleting, setDeleting] = useState(false);
  const config = RULE_CONFIG[kind];

  const deleteKeywordRule = async (item) => {
    if (!config || item?.id == null) {
      return;
    }
    setDeleting(true);
    try {
      await config.fn(item.id);
      await queryClient.invalidateQueries({ queryKey: config.queryKey });
      notifications.show({
        title: 'Keyword rule removed',
        message: item.keyword ? `Removed "${item.keyword}".` : 'Keyword association removed.',
        color: 'green',
      });
    } catch (error) {
      notifications.show({
        title: 'Delete failed',
        message: getErrorMessage(error, 'Could not remove keyword association.'),
        color: 'red',
      });
    } finally {
      setDeleting(false);
    }
  };

  return { deleteKeywordRule, deleting };
}
