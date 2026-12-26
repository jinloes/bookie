import React from 'react';
import { Button, Checkbox, Group, Loader, Text, UnstyledButton } from '@mantine/core';
import {
  EMAIL_TYPE,
  EXPENSE_SOURCE,
  PENDING_STATUS,
  isTransientInboxState,
} from '../../constants.js';
import { usePendingItemActions } from '../../hooks/usePendingItemActions.js';
import { fmtCurrency, fmtDate } from '../../utils/formatters.js';
import { pendingItemTitle } from '../../utils/pendingItemUtils.js';

const sourceNoun = (item) => (item.origin === EXPENSE_SOURCE.OUTLOOK_EMAIL ? 'email' : 'file');

/** Arrow keys walk the list and open each item without leaving it. */
function browse(event, onBrowse) {
  const step = { ArrowDown: 1, ArrowUp: -1 }[event.key];
  if (!step) return;
  const rows = [...event.currentTarget.closest('ul').querySelectorAll('[data-review-row]')];
  const next = rows[rows.indexOf(event.currentTarget) + step];
  if (!next) return;
  event.preventDefault();
  next.focus();
  onBrowse(Number(next.dataset.reviewRow));
}

function PendingItemRow({
  item,
  entry,
  open,
  selected,
  onToggleSelect,
  onOpen,
  onBrowse,
  onRetried,
}) {
  const { retrying, retryParse } = usePendingItemActions({ item, onRetried });
  const form = entry?.form;
  const title = pendingItemTitle(item, form);
  const income = form?.direction === EMAIL_TYPE.INCOME;
  const failed = item.state === PENDING_STATUS.FAILED;
  const reading = isTransientInboxState(item.state);

  return (
    <li className="review-row" data-open={open || undefined}>
      {reading ? (
        <Loader size={14} aria-hidden="true" />
      ) : (
        <Checkbox
          size="24px"
          checked={selected}
          onChange={() => onToggleSelect(item.id)}
          aria-label={`Select ${title}`}
        />
      )}
      <UnstyledButton
        className="review-row-main"
        data-review-row={item.id}
        aria-current={open || undefined}
        onClick={() => onOpen(item.id)}
        onKeyDown={(event) => browse(event, onBrowse)}
      >
        <span className="review-row-title" title={title}>
          {title}
        </span>
        {Number(form?.amount) > 0 && (
          <span
            className="review-row-amount bookie-mono-figure"
            data-direction={income ? 'INCOME' : 'EXPENSE'}
          >
            {income ? '+' : '-'}
            {fmtCurrency(form.amount)}
          </span>
        )}
        <span className="review-row-party" data-failed={failed || undefined}>
          {failed
            ? 'Could not be read'
            : reading
              ? `Reading the ${sourceNoun(item)}`
              : item.counterpartyName || form?.source || item.propertyName || item.subject}
        </span>
        {form?.date && <span className="review-row-date">{fmtDate(form.date)}</span>}
        {entry?.issue && <span className="review-row-issue">{entry.issue}</span>}
      </UnstyledButton>
      {failed && (
        <Button
          className="review-row-retry"
          size="compact-xs"
          variant="default"
          loading={retrying}
          onClick={retryParse}
          aria-label={`Try again: ${title}`}
        >
          Try again
        </Button>
      )}
    </li>
  );
}

export function PendingItemList({
  items,
  entries,
  openId,
  selectedIds,
  selectableIds,
  onToggleSelect,
  onToggleSelectReady,
  onOpen,
  onBrowse,
  onRetried,
}) {
  const selectedReady = selectableIds.filter((id) => selectedIds.has(id)).length;

  return (
    <div className="review-list">
      <Group className="review-list-head" justify="space-between" wrap="nowrap" gap="xs">
        {selectableIds.length > 0 && (
          <Checkbox
            size="24px"
            label="Select ready"
            checked={selectedReady === selectableIds.length}
            indeterminate={selectedReady > 0 && selectedReady < selectableIds.length}
            onChange={onToggleSelectReady}
          />
        )}
        <Text size="xs" fw={500} c="dimmed" ms="auto">
          Not saved yet
        </Text>
      </Group>
      <ul aria-label="Items to review">
        {items.map((item) => (
          <PendingItemRow
            key={item.id}
            item={item}
            entry={entries.get(item.id)}
            open={item.id === openId}
            selected={selectedIds.has(item.id)}
            onToggleSelect={onToggleSelect}
            onOpen={onOpen}
            onBrowse={onBrowse}
            onRetried={onRetried}
          />
        ))}
      </ul>
    </div>
  );
}
