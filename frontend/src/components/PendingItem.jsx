import React, { useEffect, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { modals } from '@mantine/modals';
import { Card, Collapse, SimpleGrid, Text } from '@mantine/core';
import { getFinancialCategories } from '../api/index.js';
import { EMAIL_TYPE, EXPENSE_SOURCE, PENDING_STATUS, isTransientInboxState } from '../constants.js';
import { queryKeys } from '../queryKeys.js';
import { usePendingItemActions } from '../hooks/usePendingItemActions.js';
import { useSavePendingItem } from '../hooks/useSavePendingItem.js';
import {
  buildHighlightTerms,
  buildInitialPendingItemForm,
  hasClassificationChanged,
} from '../utils/pendingItemUtils.js';
import { PendingItemForm } from './pending-item/PendingItemForm.jsx';
import { PendingItemHeader } from './pending-item/PendingItemHeader.jsx';
import { PendingItemSourcePreview } from './pending-item/PendingItemSourcePreview.jsx';

export default function PendingItem({
  item,
  properties,
  payers,
  activities,
  defaultExpanded = false,
  selected = false,
  selectionIssue = null,
  onToggleSelect = undefined,
  onDraftChange = undefined,
  onSaved,
  onDismissed = undefined,
  onPayerCreated = undefined,
  onRetried = undefined,
}) {
  const [expanded, setExpanded] = useState(Boolean(defaultExpanded));
  const [form, setForm] = useState(null);
  const [receiptInlineOpen, setReceiptInlineOpen] = useState(false);
  const initialFormRef = useRef(null);
  const formVersionRef = useRef(null);

  useEffect(() => {
    if (defaultExpanded && item.state === PENDING_STATUS.READY) {
      setExpanded(true);
    }
  }, [defaultExpanded, item.state]);

  const {
    retrying,
    creatingPayer,
    actionError: error,
    clearActionError,
    dismissItem,
    retryParse: handleRetryParse,
    createSuggestedPayer,
  } = usePendingItemActions({
    item,
    onDismissed,
    onRetried,
    onPayerCreated,
  });
  const {
    savePendingItem,
    saving,
    saveError: mutationError,
    clearSaveError,
  } = useSavePendingItem({ itemId: item.id, onSaved });

  const direction =
    form?.direction ??
    (item.proposedDirection === EMAIL_TYPE.INCOME ? EMAIL_TYPE.INCOME : EMAIL_TYPE.EXPENSE);
  const isIncome = direction === EMAIL_TYPE.INCOME;
  const { data: compatibleCategories = [] } = useQuery({
    queryKey: queryKeys.financialCategories(direction, form?.activityId ?? null),
    queryFn: () => getFinancialCategories(direction, form?.activityId ?? null),
    enabled: Boolean(form?.activityId),
  });
  const highlightTerms = buildHighlightTerms(
    item,
    form,
    isIncome,
    activities,
    compatibleCategories
  );
  const canShowOriginalEmail = item.origin === EXPENSE_SOURCE.OUTLOOK_EMAIL;
  const canShowOriginalReceipt = item.origin === EXPENSE_SOURCE.RECEIPT;

  useEffect(() => {
    if (item.state !== PENDING_STATUS.READY) return;
    // A newer server version or late-resolving catalog replaces the form only while it is unedited.
    const pristine = form === initialFormRef.current;
    if (form && !pristine) return;
    const initial = buildInitialPendingItemForm(item, isIncome, properties, payers, activities);
    if (
      form &&
      formVersionRef.current === item.version &&
      JSON.stringify(initial) === JSON.stringify(initialFormRef.current)
    ) {
      return;
    }
    formVersionRef.current = item.version;
    initialFormRef.current = initial;
    setForm(initial);
  }, [form, isIncome, item, activities, payers, properties]);

  useEffect(() => {
    if (form && onDraftChange) {
      onDraftChange(item.id, form, hasClassificationChanged(form, initialFormRef.current));
    }
  }, [form, item.id, onDraftChange]);

  const handleReset = () => {
    if (initialFormRef.current) {
      setForm(initialFormRef.current);
      clearActionError();
      clearSaveError();
    }
  };

  const handleSave = async () => {
    clearActionError();
    try {
      await savePendingItem({
        ...form,
        source: form.source ?? item.counterpartyName ?? item.subject ?? '',
      });
    } catch {
      // useSavePendingItem owns the user-visible mutation error.
    }
  };

  const handleDismiss = () => {
    modals.openConfirmModal({
      title: 'Dismiss pending item',
      children: (
        <Text size="sm">
          This pending item will be removed from your Review Queue. This action cannot be undone.
        </Text>
      ),
      labels: { confirm: 'Dismiss', cancel: 'Cancel' },
      confirmProps: { color: 'red' },
      onConfirm: dismissItem,
    });
  };

  // Only parsed sources can be reparsed; the backend rejects imported statement rows.
  const canReparseReady =
    item.state === PENDING_STATUS.READY &&
    (item.origin === EXPENSE_SOURCE.OUTLOOK_EMAIL || item.origin === EXPENSE_SOURCE.RECEIPT);

  const handleReparseReady = () => {
    modals.openConfirmModal({
      title: 'Re-parse this item?',
      children: (
        <Text size="sm">
          Bookie will extract the amount, date, payer and category again. Any unsaved edits to this
          item will be replaced.
        </Text>
      ),
      labels: { confirm: 'Re-parse', cancel: 'Cancel' },
      onConfirm: handleRetryParse,
    });
  };

  const handleCreatePayer = async () => {
    const newPayer = await createSuggestedPayer(form.suggestedPayerName);
    if (newPayer) {
      setForm((f) => ({ ...f, payerId: newPayer.id, suggestedPayerName: null }));
    }
  };

  const isProcessing = isTransientInboxState(item.state);

  return (
    <Card withBorder p="sm" className="review-item" data-selected={selected || undefined}>
      <PendingItemHeader
        selectionIssue={selectionIssue}
        item={item}
        expanded={expanded}
        onToggleExpand={() => setExpanded((e) => !e)}
        selected={selected}
        onToggleSelect={onToggleSelect}
        isProcessing={isProcessing}
        isIncome={isIncome}
        direction={direction}
        canReparseReady={canReparseReady}
        retrying={retrying}
        onRetryParse={handleRetryParse}
        onReparseReady={handleReparseReady}
        onDismiss={handleDismiss}
      />

      <Collapse expanded={expanded} id={`pending-item-content-${item.id}`}>
        {expanded && (
          <SimpleGrid
            type="container"
            cols={{ base: 1, '56.25rem': canShowOriginalEmail || canShowOriginalReceipt ? 2 : 1 }}
            spacing="md"
            mt="sm"
          >
            {(canShowOriginalEmail || canShowOriginalReceipt) && (
              <PendingItemSourcePreview
                item={item}
                expanded={expanded}
                canShowOriginalEmail={canShowOriginalEmail}
                canShowOriginalReceipt={canShowOriginalReceipt}
                highlightTerms={highlightTerms}
                receiptInlineOpen={receiptInlineOpen}
                onOpenReceiptInline={() => setReceiptInlineOpen(true)}
              />
            )}

            <PendingItemForm
              item={item}
              form={form}
              setForm={setForm}
              direction={direction}
              isIncome={isIncome}
              activities={activities}
              payers={payers}
              compatibleCategories={compatibleCategories}
              error={error || mutationError}
              retrying={retrying}
              onRetryParse={handleRetryParse}
              creatingPayer={creatingPayer}
              onCreatePayer={handleCreatePayer}
              saving={saving}
              onSave={handleSave}
              onReset={handleReset}
            />
          </SimpleGrid>
        )}
      </Collapse>
    </Card>
  );
}
