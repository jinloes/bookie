import React, { useCallback, useMemo, useState } from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { modals } from '@mantine/modals';
import { Alert, Stack, Group, Text, Button, Loader, SegmentedControl, Select } from '@mantine/core';
import { IconCheck, IconRefresh, IconTrash } from '@tabler/icons-react';
import { getCounterparties, getFinancialActivities, getProperties } from '../api/index.js';
import { EMAIL_TYPE, EXPENSE_SOURCE, PENDING_STATUS, isTransientInboxState } from '../constants.js';
import { queryKeys } from '../queryKeys.js';
import { useBatchInboxActions } from '../hooks/useBatchInboxActions.js';
import { useInboxQuery } from '../hooks/usePendingQueue.js';
import PendingItem from './PendingItem.jsx';

const ORIGIN_OPTIONS = [
  { value: EXPENSE_SOURCE.OUTLOOK_EMAIL, label: 'Outlook email' },
  { value: EXPENSE_SOURCE.RECEIPT, label: 'Receipt' },
  { value: 'VENMO', label: 'Venmo CSV' },
  { value: 'BANK', label: 'Bank statement' },
];

function buildSaveRequestFromItemAndDraft(item, draftEntry, payers) {
  const form = draftEntry?.form;
  const direction =
    form?.direction ??
    (item.proposedDirection === EMAIL_TYPE.INCOME ? EMAIL_TYPE.INCOME : EMAIL_TYPE.EXPENSE);
  const income = direction === EMAIL_TYPE.INCOME;
  const amount = Number(form ? form.amount : item.amount);
  const date = form ? form.date : item.date;
  const description = form ? form.description : item.description;
  const activityId = form ? form.activityId : item.activity?.id;
  const categoryId = form ? form.categoryId : item.category?.neutralCategoryId;
  let counterpartyId;
  if (form) {
    counterpartyId = income ? form.counterpartyId : form.payerId;
  } else {
    counterpartyId =
      item.counterpartyId ??
      (item.counterpartyName
        ? payers.find(
            (p) =>
              p.name.toLowerCase() === item.counterpartyName.toLowerCase() ||
              (p.aliases ?? []).some((a) => a.toLowerCase() === item.counterpartyName.toLowerCase())
          )?.id
        : undefined);
  }
  const sourceLabel = income
    ? (form?.source ?? item.sourceLabel ?? item.counterpartyName ?? item.subject ?? undefined)
    : undefined;
  return {
    direction: /** @type {'INCOME' | 'EXPENSE'} */ (direction),
    amount,
    date: date ?? '',
    description: description ?? '',
    activityId: activityId ? Number(activityId) : 0,
    neutralCategoryId: categoryId ? Number(categoryId) : 0,
    counterpartyId: counterpartyId ? Number(counterpartyId) : undefined,
    sourceLabel: sourceLabel || undefined,
  };
}

function readySelectionIssue(item, draftEntry, activities) {
  const form = draftEntry?.form;
  const edited = Boolean(draftEntry?.edited);
  const amount = Number(form ? form.amount : item.amount);
  const date = String((form ? form.date : item.date) ?? '').trim();
  const description = String((form ? form.description : item.description) ?? '').trim();
  const activityId = form ? form.activityId : item.activity?.id;
  const categoryId = form ? form.categoryId : item.category?.neutralCategoryId;
  const activity =
    activities.find((candidate) => String(candidate.id) === String(activityId)) ?? item.activity;
  if (!activityId || activity?.needsClassification) return 'Choose an activity';
  if (!categoryId) return 'Choose a category';
  if (!(amount > 0)) return 'Enter a positive amount';
  if (!date) return 'Enter a date';
  if (!description) return 'Enter a description';
  if (item.classificationAmbiguous && !edited) {
    return 'Check the classification';
  }
  return null;
}

export default function InboxQueue({ onSaved, toolbarActions = null }) {
  const queryClient = useQueryClient();
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [originFilter, setOriginFilter] = useState(null);
  const [selectedIds, setSelectedIds] = useState(() => new Set());
  const [drafts, setDrafts] = useState({});
  const { batchSave, batchDismiss, batchSaving, batchDismissing } = useBatchInboxActions({
    onSaved,
  });
  const { data: items = [], isLoading, error, isFetching } = useInboxQuery();
  const { data: properties = [] } = useQuery({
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

  const handleDraftChange = useCallback((itemId, form, edited) => {
    setDrafts((prev) => ({ ...prev, [itemId]: { form, edited } }));
  }, []);

  const toggleSelected = useCallback((itemId) => {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (next.has(itemId)) {
        next.delete(itemId);
      } else {
        next.add(itemId);
      }
      return next;
    });
  }, []);

  const counts = useMemo(() => {
    let ready = 0;
    let failed = 0;
    items.forEach((item) => {
      if (item.state === PENDING_STATUS.READY) ready += 1;
      else if (item.state === PENDING_STATUS.FAILED) failed += 1;
    });
    return { all: items.length, ready, failed };
  }, [items]);

  const visibleItems = useMemo(
    () =>
      items.filter((item) => {
        if (statusFilter === 'READY' && item.state !== PENDING_STATUS.READY) return false;
        if (statusFilter === 'FAILED' && item.state !== PENDING_STATUS.FAILED) return false;
        if (originFilter && item.origin !== originFilter) return false;
        return true;
      }),
    [items, originFilter, statusFilter]
  );

  const firstReadyId = useMemo(
    () => visibleItems.find((item) => item.state === PENDING_STATUS.READY)?.id ?? null,
    [visibleItems]
  );

  const readyItems = visibleItems.filter((item) => item.state === PENDING_STATUS.READY);
  const selectionIssues = new Map(
    readyItems.map((item) => [item.id, readySelectionIssue(item, drafts[item.id], activities)])
  );
  const eligibleReadyIds = readyItems
    .filter((item) => !selectionIssues.get(item.id))
    .map((item) => item.id);

  const visibleSelectedItems = useMemo(
    () =>
      visibleItems.filter((item) => !isTransientInboxState(item.state) && selectedIds.has(item.id)),
    [selectedIds, visibleItems]
  );
  const selectedReadyItems = useMemo(
    () => visibleSelectedItems.filter((item) => item.state === PENDING_STATUS.READY),
    [visibleSelectedItems]
  );
  const allEligibleSelected =
    eligibleReadyIds.length > 0 && eligibleReadyIds.every((id) => selectedIds.has(id));

  const handleToggleSelectReady = () => {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (allEligibleSelected) {
        eligibleReadyIds.forEach((id) => next.delete(id));
      } else {
        eligibleReadyIds.forEach((id) => next.add(id));
      }
      return next;
    });
  };

  const handleBatchSave = async () => {
    if (!selectedReadyItems.length) {
      return;
    }
    const payload = selectedReadyItems.map((item) => ({
      id: item.id,
      request: buildSaveRequestFromItemAndDraft(item, drafts[item.id], payers),
    }));
    const { succeededIds } = await batchSave(payload);
    if (succeededIds.length > 0) {
      setSelectedIds((prev) => {
        const next = new Set(prev);
        succeededIds.forEach((id) => next.delete(id));
        return next;
      });
    }
  };

  const handleBatchDismiss = () => {
    const ids = visibleSelectedItems.map((item) => item.id);
    if (!ids.length) {
      return;
    }
    modals.openConfirmModal({
      title: `Dismiss ${ids.length} selected item${ids.length === 1 ? '' : 's'}?`,
      children: (
        <Text size="sm">
          Selected items will be removed from your Review Queue. This action cannot be undone.
        </Text>
      ),
      labels: { confirm: 'Dismiss selected', cancel: 'Cancel' },
      confirmProps: { color: 'red' },
      onConfirm: async () => {
        const { succeededIds } = await batchDismiss(ids);
        if (succeededIds.length > 0) {
          setSelectedIds((prev) => {
            const next = new Set(prev);
            succeededIds.forEach((id) => next.delete(id));
            return next;
          });
        }
      },
    });
  };

  const handleSaved = (inboxItemId, savedItem) => {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      next.delete(inboxItemId);
      return next;
    });
    queryClient.setQueryData(queryKeys.inbox, (/** @type {any[] | undefined} */ prev) =>
      (prev ?? []).filter((i) => i.id !== inboxItemId)
    );
    onSaved?.(savedItem);
  };

  if (isLoading)
    return (
      <Stack pt="md">
        <Loader size="sm" />
      </Stack>
    );

  const hasFilters = statusFilter !== 'ALL' || Boolean(originFilter);

  return (
    <Stack gap="sm" className="review-workspace">
      <Group justify="space-between" align="center" wrap="wrap" gap="xs">
        <Group gap="xs" wrap="wrap">
          <SegmentedControl
            size="xs"
            aria-label="Filter queue by status"
            value={statusFilter}
            onChange={(val) => setStatusFilter(String(val))}
            data={[
              { value: 'ALL', label: `All (${counts.all})` },
              { value: 'READY', label: `Ready (${counts.ready})` },
              { value: 'FAILED', label: `Failed (${counts.failed})` },
            ]}
          />
          <Select
            size="xs"
            aria-label="Filter queue by source"
            placeholder="All sources"
            clearButtonProps={{ 'aria-label': 'Clear source' }}
            clearable
            data={ORIGIN_OPTIONS}
            value={originFilter}
            onChange={setOriginFilter}
            style={{ width: 165 }}
          />
          {eligibleReadyIds.length > 0 && (
            <Button variant="subtle" size="xs" onClick={handleToggleSelectReady}>
              {allEligibleSelected
                ? 'Clear ready selection'
                : `Select ready (${eligibleReadyIds.length})`}
            </Button>
          )}
        </Group>
        <Group gap="xs" wrap="wrap">
          {selectedReadyItems.length > 0 && (
            <Button
              size="xs"
              color="green"
              leftSection={<IconCheck size={14} />}
              loading={batchSaving}
              disabled={batchDismissing}
              onClick={handleBatchSave}
            >
              Save selected ({selectedReadyItems.length})
            </Button>
          )}
          {visibleSelectedItems.length > 0 && (
            <Button
              size="xs"
              variant="light"
              color="red"
              leftSection={<IconTrash size={14} />}
              loading={batchDismissing}
              disabled={batchSaving}
              onClick={handleBatchDismiss}
            >
              Dismiss selected ({visibleSelectedItems.length})
            </Button>
          )}
          {toolbarActions}
          <Button
            variant="subtle"
            size="xs"
            leftSection={<IconRefresh size={14} />}
            onClick={() => queryClient.invalidateQueries({ queryKey: queryKeys.inbox })}
            loading={isFetching && Boolean(error)}
          >
            Refresh
          </Button>
        </Group>
      </Group>
      {error && (
        <Alert color="red" title="Could not refresh the Review Queue">
          {items.length > 0 ? 'Showing the last available items. ' : ''}Use Refresh to try again.
        </Alert>
      )}
      {visibleItems.length > 0 && (
        <div className="review-summary">
          <Text size="sm" fw={600}>
            Not yet saved
          </Text>
          {readyItems.length > 0 && (
            <Text size="sm" role="status">
              Ready for review: {readyItems.length}. Eligible for Select ready:{' '}
              {eligibleReadyIds.length}.
            </Text>
          )}
        </div>
      )}
      {visibleItems.length === 0
        ? !error && (
            <Text c="dimmed" size="sm" ta="center" py="xl">
              {items.length === 0 || !hasFilters
                ? 'No items in the Review Queue'
                : 'No items match the current Review Queue filters'}
            </Text>
          )
        : visibleItems.map((item) => (
            <PendingItem
              key={item.id}
              item={item}
              selectionIssue={selectionIssues.get(item.id)}
              properties={properties}
              payers={payers}
              activities={activities}
              defaultExpanded={item.id === firstReadyId}
              selected={selectedIds.has(item.id)}
              onToggleSelect={toggleSelected}
              onDraftChange={handleDraftChange}
              onRetried={(id) =>
                setSelectedIds((prev) => {
                  if (!prev.has(id)) {
                    return prev;
                  }
                  const next = new Set(prev);
                  next.delete(id);
                  return next;
                })
              }
              onSaved={handleSaved}
            />
          ))}
    </Stack>
  );
}
