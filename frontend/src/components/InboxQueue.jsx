import React, { useCallback, useEffect, useRef, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { modals } from '@mantine/modals';
import {
  Alert,
  Button,
  Group,
  Loader,
  SegmentedControl,
  Select,
  Stack,
  Text,
  VisuallyHidden,
} from '@mantine/core';
import { useWindowEvent } from '@mantine/hooks';
import { INTAKE_SOURCE_LABELS, PENDING_STATUS, isTransientInboxState } from '../constants.js';
import { queryKeys } from '../queryKeys.js';
import { useBatchInboxActions } from '../hooks/useBatchInboxActions.js';
import { useOpenReviewItem } from '../hooks/useOpenReviewItem.js';
import { useInboxQuery } from '../hooks/usePendingQueue.js';
import { useReviewDrafts } from '../hooks/useReviewDrafts.js';
import { buildSaveRequest, pendingItemTitle } from '../utils/pendingItemUtils.js';
import PendingItem from './PendingItem.jsx';
import { PendingItemList } from './pending-item/PendingItemList.jsx';
import './review-queue.css';

const SOURCE_OPTIONS = Object.entries(INTAKE_SOURCE_LABELS).map(([value, label]) => ({
  value,
  label,
}));

function without(ids, removed) {
  return new Set([...ids].filter((id) => !removed.includes(id)));
}

export default function InboxQueue({ onSaved }) {
  const queryClient = useQueryClient();
  const sheetRef = useRef(null);
  const openItemRef = useRef(null);
  const [statusFilter, setStatusFilter] = useState('ALL');
  const [sourceFilter, setSourceFilter] = useState(null);
  const [selectedIds, setSelectedIds] = useState(() => new Set());
  // Below the two-column width the list and the open item take turns.
  const [narrowView, setNarrowView] = useState('list');
  const [focusRequest, setFocusRequest] = useState(null);
  const [failedSaveId, setFailedSaveId] = useState(null);
  const { batchSave, batchDismiss, batchSaving, batchDismissing } = useBatchInboxActions({
    onSaved,
  });
  const { data: items = [], isLoading, error, isFetching, refetch } = useInboxQuery();
  const { entries, payers, activities, updateForm, discardDraft } = useReviewDrafts(items);

  const statusOf = (item) =>
    item.state === PENDING_STATUS.READY && entries.get(item.id)?.issue
      ? 'NEEDS_DETAILS'
      : item.state;
  const matches = (item, status = statusFilter, source = sourceFilter) =>
    (status === 'ALL' || statusOf(item) === status) && (!source || item.origin === source);
  const { visibleItems, openItem, position, notice, openItemById, openFirst, moveOn } =
    useOpenReviewItem(items, (item) => matches(item));

  // A queue that failed to load is not an empty one, so leave its counts out.
  const withCount = (label, count) => (error && !items.length ? label : `${label} ${count}`);
  const countOf = (status) => items.filter((item) => statusOf(item) === status).length;
  const selectableIds = visibleItems
    .filter((item) => statusOf(item) === PENDING_STATUS.READY)
    .map((item) => item.id);
  const selectedItems = visibleItems.filter(
    (item) => !isTransientInboxState(item.state) && selectedIds.has(item.id)
  );
  const saveableItems = selectedItems.filter(
    (item) => entries.has(item.id) && !Object.keys(entries.get(item.id).problems).length
  );

  useEffect(() => {
    if (!focusRequest) return;
    const sheet = sheetRef.current;
    const active = document.activeElement;
    const row = sheet?.querySelector('[data-review-row][aria-current]');
    row?.scrollIntoView?.({ block: 'nearest' });
    if (focusRequest.to === 'row') {
      row?.focus();
    } else if (focusRequest.to === 'item' || !active || active === document.body) {
      sheet?.querySelector('[data-review-title]')?.focus({ preventScroll: true });
    }
  }, [focusRequest]);

  useWindowEvent('keydown', (event) => {
    const inSheet = sheetRef.current?.contains(/** @type {Node} */ (event.target));
    if (
      event.key === 'Enter' &&
      (event.ctrlKey || event.metaKey) &&
      inSheet &&
      !event.repeat &&
      !event.defaultPrevented
    ) {
      event.preventDefault();
      openItemRef.current?.save();
    }
  });

  const changeFilter = (status, source) => {
    setStatusFilter(status);
    setSourceFilter(source);
    if (openItem && !matches(openItem, status, source)) openFirst();
  };

  const toggleSelected = useCallback((itemId) => {
    setSelectedIds((prev) =>
      prev.has(itemId) ? without(prev, [itemId]) : new Set([...prev, itemId])
    );
  }, []);

  const toggleSelectReady = () => {
    setSelectedIds((prev) =>
      selectableIds.every((id) => prev.has(id))
        ? without(prev, selectableIds)
        : new Set([...prev, ...selectableIds])
    );
  };

  const handleBatchSave = async () => {
    const { succeededIds } = await batchSave(
      saveableItems.map((item) => ({
        id: item.id,
        request: buildSaveRequest(item, entries.get(item.id).form),
      }))
    );
    setSelectedIds((prev) => without(prev, succeededIds));
  };

  const handleBatchDismiss = () => {
    const ids = selectedItems.map((item) => item.id);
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
        setSelectedIds((prev) => without(prev, succeededIds));
      },
    });
  };

  const leaveQueue = (item, message) => {
    setSelectedIds((prev) => without(prev, [item.id]));
    moveOn(item.id, message);
  };

  const handleSaved = (item, savedItem) => {
    queryClient.setQueryData(queryKeys.inbox, (/** @type {any[] | undefined} */ prev) =>
      (prev ?? []).filter((candidate) => candidate.id !== item.id)
    );
    leaveQueue(item, `Saved ${pendingItemTitle(item, entries.get(item.id)?.form)}.`);
    // The focused row is about to disappear, so note now whether focus belongs to the list.
    setFocusRequest({ to: document.activeElement?.closest('.review-list') ? 'row' : 'open' });
    onSaved?.(savedItem);
  };

  const handleDismissed = (item) => {
    leaveQueue(item, `Dismissed ${pendingItemTitle(item)}.`);
    setFocusRequest({ to: 'item' });
  };

  const handleRetried = (itemId) => {
    setSelectedIds((prev) => without(prev, [itemId]));
    discardDraft(itemId);
  };

  const handleOpen = (itemId) => {
    openItemById(itemId);
    if (itemId === failedSaveId) setFailedSaveId(null);
    setNarrowView('item');
    const detail = sheetRef.current?.querySelector('.review-detail');
    if (detail && window.getComputedStyle(detail).display === 'none') {
      setFocusRequest({ to: 'item' });
    }
  };

  const handleBack = () => {
    setNarrowView('list');
    setFocusRequest({ to: 'row' });
  };

  if (isLoading)
    return (
      <Group gap="xs" pt="md" role="status">
        <Loader size="sm" aria-hidden="true" />
        <Text size="sm" c="dimmed">
          Loading the Review Queue
        </Text>
      </Group>
    );

  const openEntry = openItem ? entries.get(openItem.id) : undefined;
  const failedSave = items.find((item) => item.id === failedSaveId);

  return (
    <Stack gap="sm" className="review-queue">
      <Group justify="space-between" gap="xs">
        <Group gap="xs">
          <SegmentedControl
            size="xs"
            aria-label="Filter queue by status"
            value={statusFilter}
            onChange={(status) => changeFilter(status, sourceFilter)}
            data={[
              { value: 'ALL', label: withCount('All', items.length) },
              {
                value: PENDING_STATUS.READY,
                label: withCount('Ready', countOf(PENDING_STATUS.READY)),
              },
              {
                value: 'NEEDS_DETAILS',
                label: withCount('Needs details', countOf('NEEDS_DETAILS')),
              },
              {
                value: PENDING_STATUS.FAILED,
                label: withCount('Failed', countOf(PENDING_STATUS.FAILED)),
              },
            ]}
          />
          <Select
            size="xs"
            w={150}
            aria-label="Filter queue by source"
            placeholder="All sources"
            clearButtonProps={{ 'aria-label': 'Clear source' }}
            clearable
            data={SOURCE_OPTIONS}
            value={sourceFilter}
            onChange={(source) => changeFilter(statusFilter, source)}
          />
        </Group>
        <Group gap="xs">
          {saveableItems.length > 0 && (
            <Button
              size="xs"
              variant="default"
              loading={batchSaving}
              disabled={batchDismissing}
              onClick={handleBatchSave}
            >
              Save selected ({saveableItems.length})
            </Button>
          )}
          {selectedItems.length > 0 && (
            <Button
              size="xs"
              variant="default"
              loading={batchDismissing}
              disabled={batchSaving}
              onClick={handleBatchDismiss}
            >
              Dismiss selected ({selectedItems.length})
            </Button>
          )}
        </Group>
      </Group>
      <VisuallyHidden role="status">{notice}</VisuallyHidden>
      {error && (
        <Alert color="red" title="Could not load the Review Queue">
          <Group gap="xs">
            {items.length > 0 && <Text size="sm">Showing the last items loaded.</Text>}
            <Button
              size="compact-xs"
              variant="default"
              loading={isFetching}
              onClick={() => refetch()}
            >
              Try again
            </Button>
          </Group>
        </Alert>
      )}
      {failedSave && (
        <Alert
          color="red"
          title={`Could not save ${pendingItemTitle(failedSave, entries.get(failedSave.id)?.form)}`}
          withCloseButton
          closeButtonLabel="Close message"
          onClose={() => setFailedSaveId(null)}
        >
          <Group gap="xs">
            <Text size="sm">It is still in the queue with your edits.</Text>
            {failedSave.id !== openItem?.id && (
              <Button size="compact-xs" variant="default" onClick={() => handleOpen(failedSave.id)}>
                Open it
              </Button>
            )}
          </Group>
        </Alert>
      )}
      {!openItem && !error && (
        <div className="review-empty">
          {notice && <Text size="sm">{notice}</Text>}
          {items.length === 0 ? (
            <Text size="sm" c="dimmed">
              Nothing left to review. Import a file or check for new items to add more.
            </Text>
          ) : (
            <>
              <Text size="sm" c="dimmed">
                No items match these filters.
              </Text>
              <Button size="xs" variant="default" onClick={() => changeFilter('ALL', null)}>
                Clear filters
              </Button>
            </>
          )}
        </div>
      )}
      {openItem && (
        <div className="review-sheet" ref={sheetRef} data-view={narrowView}>
          <PendingItemList
            items={visibleItems}
            entries={entries}
            openId={openItem.id}
            selectedIds={selectedIds}
            selectableIds={selectableIds}
            onToggleSelect={toggleSelected}
            onToggleSelectReady={toggleSelectReady}
            onOpen={handleOpen}
            onBrowse={openItemById}
            onRetried={handleRetried}
          />
          <PendingItem
            key={openItem.id}
            ref={openItemRef}
            item={openItem}
            entry={openEntry}
            payers={payers}
            activities={activities}
            position={`${position} of ${visibleItems.length}`}
            notice={notice}
            onFormChange={(change) => updateForm(openItem.id, change)}
            onReset={() => discardDraft(openItem.id)}
            onBack={handleBack}
            onSaved={(_itemId, savedItem) => handleSaved(openItem, savedItem)}
            onSaveFailedAway={() => setFailedSaveId(openItem.id)}
            onDismissed={() => handleDismissed(openItem)}
            onRetried={handleRetried}
          />
        </div>
      )}
    </Stack>
  );
}
