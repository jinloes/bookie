import React, { useEffect, useImperativeHandle, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { modals } from '@mantine/modals';
import { Button, Group, Loader, Text, Title } from '@mantine/core';
import { IconArrowLeft } from '@tabler/icons-react';
import { getFinancialCategories } from '../api/index.js';
import {
  EMAIL_TYPE,
  EXPENSE_SOURCE,
  INTAKE_SOURCE_LABELS,
  PENDING_STATUS,
  isTransientInboxState,
} from '../constants.js';
import { queryKeys } from '../queryKeys.js';
import { usePendingItemActions } from '../hooks/usePendingItemActions.js';
import { useSavePendingItem } from '../hooks/useSavePendingItem.js';
import { fmtDate } from '../utils/formatters.js';
import { buildHighlightTerms, pendingItemTitle } from '../utils/pendingItemUtils.js';
import { PendingItemForm, focusField } from './pending-item/PendingItemForm.jsx';
import { PendingItemSourcePreview } from './pending-item/PendingItemSourcePreview.jsx';

/**
 * The open Review Queue item: its source, its editable proposal and its actions.
 *
 * `ref` exposes `save()` so the queue can bind Ctrl+Enter wherever focus is.
 */
export default function PendingItem({
  ref = undefined,
  item,
  entry = undefined,
  payers,
  activities,
  position = '',
  notice = '',
  onFormChange,
  onReset,
  onBack = undefined,
  onSaved,
  onSaveFailedAway = undefined,
  onDismissed = undefined,
  onRetried = undefined,
}) {
  const [showProblems, setShowProblems] = useState(false);
  const mountedRef = useRef(true);
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const { form = null, activity = null, problems = {}, edited = false } = entry ?? {};
  const title = pendingItemTitle(item, form);
  const direction = form?.direction ?? EMAIL_TYPE.EXPENSE;
  const isIncome = direction === EMAIL_TYPE.INCOME;
  const isEmail = item.origin === EXPENSE_SOURCE.OUTLOOK_EMAIL;
  const isReceipt = item.origin === EXPENSE_SOURCE.RECEIPT;

  const {
    retrying,
    creatingPayer,
    actionError,
    clearActionError,
    dismissItem,
    retryParse,
    createSuggestedPayer,
  } = usePendingItemActions({ item, onDismissed, onRetried });
  const { savePendingItem, saving, saveError, clearSaveError } = useSavePendingItem({
    itemId: item.id,
    onSaved,
  });

  const { data: compatibleCategories = [] } = useQuery({
    queryKey: queryKeys.financialCategories(direction, form?.activityId ?? null),
    queryFn: () => getFinancialCategories(direction, form?.activityId ?? null),
    enabled: Boolean(form?.activityId),
  });

  const handleSave = async () => {
    if (!form || saving) return;
    const [firstProblem] = Object.keys(problems);
    if (firstProblem) {
      setShowProblems(true);
      focusField(item.id, firstProblem);
      return;
    }
    clearActionError();
    const saved = await savePendingItem({
      ...form,
      source: form.source ?? item.counterpartyName ?? item.subject ?? '',
    });
    // The error normally shows on the form; once another item is open the queue has to report it.
    if (!saved && !mountedRef.current) onSaveFailedAway?.();
  };
  useImperativeHandle(ref, () => ({ save: handleSave }));

  const handleReset = () => {
    onReset();
    setShowProblems(false);
    clearActionError();
    clearSaveError();
  };

  const handleDismiss = () => {
    modals.openConfirmModal({
      title: `Dismiss ${title}?`,
      children: (
        <Text size="sm">
          This item will be removed from your Review Queue. This action cannot be undone.
        </Text>
      ),
      labels: { confirm: 'Dismiss', cancel: 'Cancel' },
      confirmProps: { color: 'red' },
      onConfirm: dismissItem,
    });
  };

  const handleReadAgain = () => {
    modals.openConfirmModal({
      title: `Read this ${isEmail ? 'email' : 'receipt'} again?`,
      children: (
        <Text size="sm">
          Bookie will read the amount, date, counterparty and category again. Any unsaved edits to
          this item will be replaced.
        </Text>
      ),
      labels: { confirm: 'Read again', cancel: 'Cancel' },
      onConfirm: retryParse,
    });
  };

  const handleCreatePayer = async () => {
    const newPayer = await createSuggestedPayer(form.suggestedPayerName);
    if (newPayer) {
      onFormChange((current) => ({ ...current, payerId: newPayer.id, suggestedPayerName: null }));
    }
  };

  const dismissButton = (
    <Button variant="subtle" color="gray" px="sm" disabled={saving} onClick={handleDismiss}>
      Dismiss
    </Button>
  );
  const source = (isEmail || isReceipt) && (
    <PendingItemSourcePreview
      item={item}
      entry={entry}
      payers={payers}
      highlightTerms={buildHighlightTerms(item, form, isIncome, activities, compatibleCategories)}
    />
  );

  return (
    <section className="review-detail" aria-label={title}>
      <header className="review-detail-head">
        {onBack && (
          <Button
            className="review-back"
            variant="subtle"
            size="compact-sm"
            leftSection={<IconArrowLeft size={14} />}
            onClick={onBack}
          >
            Back to queue
          </Button>
        )}
        <div className="review-detail-title">
          <Title order={3} lineClamp={2} tabIndex={-1} data-review-title>
            {title}
          </Title>
          <Text size="xs" c="dimmed">
            {form ? 'Not saved yet. ' : ''}
            {INTAKE_SOURCE_LABELS[item.origin] ?? 'Item'}
            {item.createdAt ? ` added ${fmtDate(item.createdAt)}` : ''}
          </Text>
        </div>
        <Text size="xs" c="dimmed" className="review-position">
          {position}
        </Text>
      </header>

      {isTransientInboxState(item.state) && (
        <div className="review-state">
          <Group gap="xs">
            <Loader size="xs" aria-hidden="true" />
            <Text fw={500}>Reading the {isEmail ? 'email' : 'file'}</Text>
          </Group>
          <Text size="sm" c="dimmed">
            The amount, date and category will appear here when it is done.
          </Text>
          <Group gap="xs">{dismissButton}</Group>
        </div>
      )}

      {item.state === PENDING_STATUS.FAILED && (
        <div className="review-body" data-source={Boolean(source) || undefined}>
          <div className="review-state">
            <Text fw={600} c="var(--bookie-debit)">
              The {isEmail ? 'email' : 'file'} could not be read
            </Text>
            {item.errorMessage && <Text size="sm">{item.errorMessage}</Text>}
            <Text size="sm" c="dimmed">
              Try again, or dismiss it and add the transaction yourself on the Expenses or Income
              tab.
            </Text>
            <Group gap="xs">
              <Button loading={retrying} onClick={retryParse}>
                Try again
              </Button>
              {dismissButton}
            </Group>
          </div>
          {source}
        </div>
      )}

      {form && (
        <>
          <div className="review-body" data-source={Boolean(source) || undefined}>
            {source}
            <PendingItemForm
              item={item}
              form={form}
              setForm={onFormChange}
              isIncome={isIncome}
              activity={activity}
              activities={activities}
              payers={payers}
              compatibleCategories={compatibleCategories}
              problems={problems}
              showProblems={showProblems}
              error={actionError || saveError}
              creatingPayer={creatingPayer}
              onCreatePayer={handleCreatePayer}
            />
          </div>
          <footer className="review-actions" data-source={Boolean(source) || undefined}>
            <Text size="xs" c="dimmed" className="review-hint" aria-hidden={Boolean(notice)}>
              {notice || 'Ctrl+Enter saves and opens next'}
            </Text>
            <Group gap="xs" className="review-buttons">
              <Button loading={saving} onClick={handleSave}>
                {isIncome ? 'Save Income' : 'Save Expense'}
              </Button>
              {source && (
                <Button
                  variant="subtle"
                  color="gray"
                  px="sm"
                  loading={retrying}
                  disabled={saving}
                  onClick={handleReadAgain}
                >
                  Read again
                </Button>
              )}
              {dismissButton}
              {edited && (
                <Button
                  variant="subtle"
                  color="gray"
                  px="sm"
                  disabled={saving}
                  onClick={handleReset}
                >
                  Reset
                </Button>
              )}
            </Group>
          </footer>
        </>
      )}
    </section>
  );
}
