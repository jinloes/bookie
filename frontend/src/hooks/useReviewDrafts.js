import { useCallback, useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { getCounterparties, getFinancialActivities, getProperties } from '../api/index.js';
import { EMAIL_TYPE, PENDING_STATUS } from '../constants.js';
import { queryKeys } from '../queryKeys.js';
import {
  buildInitialPendingItemForm,
  findSaveProblems,
  firstReviewIssue,
  hasClassificationChanged,
} from '../utils/pendingItemUtils.js';

/**
 * Holds unsaved edits for the whole queue, so they survive moving between items. An item without
 * edits always shows its latest server values; an edited one keeps the edits until they are saved
 * or discarded.
 */
export function useReviewDrafts(items) {
  const [drafts, setDrafts] = useState({});
  const { data: properties } = useQuery({
    queryKey: queryKeys.properties,
    queryFn: getProperties,
  });
  const { data: payers = [] } = useQuery({
    queryKey: queryKeys.counterparties,
    queryFn: getCounterparties,
  });
  const { data: activities = [] } = useQuery({
    queryKey: queryKeys.financialActivities,
    queryFn: getFinancialActivities,
  });

  const entries = useMemo(
    () =>
      new Map(
        items
          .filter((item) => item.state === PENDING_STATUS.READY)
          .map((item) => {
            const draft = drafts[item.id];
            const initial =
              draft?.initial ??
              buildInitialPendingItemForm(
                item,
                item.proposedDirection === EMAIL_TYPE.INCOME,
                properties ?? [],
                payers,
                activities
              );
            const form = draft?.form ?? initial;
            const activity =
              [...activities, item.activity].find(
                (candidate) => candidate && String(candidate.id) === String(form.activityId)
              ) ?? null;
            const problems = findSaveProblems(form, activity);
            return [
              item.id,
              {
                form,
                initial,
                activity,
                problems,
                edited: Boolean(draft),
                issue: firstReviewIssue(
                  problems,
                  item.classificationAmbiguous && !hasClassificationChanged(form, initial)
                ),
              },
            ];
          })
      ),
    [items, drafts, properties, payers, activities]
  );

  const updateForm = useCallback(
    (itemId, change) => {
      const initial = entries.get(itemId)?.initial;
      setDrafts((prev) => {
        const draft = prev[itemId] ?? { form: initial, initial };
        return { ...prev, [itemId]: { ...draft, form: change(draft.form) } };
      });
    },
    [entries]
  );

  const discardDraft = useCallback((itemId) => {
    setDrafts((prev) => {
      const next = { ...prev };
      delete next[itemId];
      return next;
    });
  }, []);

  return { entries, payers, activities, updateForm, discardDraft };
}
