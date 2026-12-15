import React from 'react';
import {
  ActionIcon,
  Badge,
  Checkbox,
  Group,
  Loader,
  Stack,
  Text,
  Tooltip,
  UnstyledButton,
} from '@mantine/core';
import { IconChevronDown, IconChevronRight, IconRefresh, IconTrash } from '@tabler/icons-react';
import {
  PENDING_STATUS,
  importedIncomeSourceLabel,
  isImportedIncomeOrigin,
} from '../../constants.js';
import { fmtDateTime } from '../../utils/formatters.js';
import { buildPendingItemSummaryParts } from '../../utils/pendingItemUtils.js';

const STATUS_COLORS = {
  [PENDING_STATUS.RECEIVED]: 'blue',
  [PENDING_STATUS.QUEUED]: 'blue',
  [PENDING_STATUS.PROCESSING]: 'blue',
  [PENDING_STATUS.READY]: 'green',
  [PENDING_STATUS.FAILED]: 'red',
};

const STATUS_LABELS = {
  [PENDING_STATUS.RECEIVED]: 'Queued…',
  [PENDING_STATUS.QUEUED]: 'Queued…',
  [PENDING_STATUS.PROCESSING]: 'Processing…',
  [PENDING_STATUS.READY]: 'Ready',
  [PENDING_STATUS.FAILED]: 'Failed',
};

export function PendingItemHeader({
  item,
  expanded,
  onToggleExpand,
  selected = false,
  selectionIssue = null,
  onToggleSelect = undefined,
  isProcessing,
  isIncome,
  direction,
  canReparseReady,
  retrying,
  onRetryParse,
  onReparseReady,
  onDismiss,
}) {
  const summaryParts = buildPendingItemSummaryParts(item);

  return (
    <Group className="review-item-heading" justify="space-between" gap="sm" align="flex-start">
      {onToggleSelect && !isProcessing && (
        <Checkbox
          size="lg"
          checked={selected}
          onChange={() => onToggleSelect(item.id)}
          aria-label={`Select ${item.subject || item.description || item.counterpartyName || `item ${item.id}`}`}
        />
      )}
      <UnstyledButton
        aria-expanded={expanded}
        aria-controls={`pending-item-content-${item.id}`}
        aria-describedby={selectionIssue ? `selection-issue-${item.id}` : undefined}
        disabled={isProcessing}
        onClick={onToggleExpand}
        style={{ flex: 1, cursor: isProcessing ? 'default' : 'pointer' }}
      >
        <Group gap="xs" wrap="nowrap" align="flex-start">
          {!isProcessing ? (
            expanded ? (
              <IconChevronDown size={14} />
            ) : (
              <IconChevronRight size={14} />
            )
          ) : (
            <Loader size={10} color="blue" />
          )}
          <Stack gap={0} miw={0}>
            <Text fw={600} size="sm">
              {item.subject || item.description || item.counterpartyName || '(no subject)'}
            </Text>
            {summaryParts.length > 0 && <Text size="xs">{summaryParts.join(' · ')}</Text>}
            {selectionIssue && (
              <Text
                id={`selection-issue-${item.id}`}
                aria-hidden="true"
                size="xs"
                fw={500}
                c="var(--bookie-attention)"
              >
                {selectionIssue} before using Select ready
              </Text>
            )}
            {item.createdAt && (
              <Text size="xs" c="dimmed">
                Queued {fmtDateTime(item.createdAt)}
              </Text>
            )}
          </Stack>
        </Group>
      </UnstyledButton>
      <Group gap="xs">
        {isImportedIncomeOrigin(item.origin) && (
          <Badge color="teal" variant="outline" size="sm">
            {importedIncomeSourceLabel(item.origin)}
          </Badge>
        )}
        <Badge color={STATUS_COLORS[item.state]} variant="light" data-state={item.state}>
          {STATUS_LABELS[item.state]}
        </Badge>
        {item.state === PENDING_STATUS.READY && (
          <Badge color={isIncome ? 'green' : 'red'} variant="light" data-direction={direction}>
            {direction}
          </Badge>
        )}
        {item.state === PENDING_STATUS.FAILED && (
          <Tooltip label="Retry parse">
            <ActionIcon
              variant="subtle"
              color="blue"
              size="md"
              loading={retrying}
              onClick={onRetryParse}
              aria-label="Retry parse"
            >
              <IconRefresh size={15} />
            </ActionIcon>
          </Tooltip>
        )}
        {canReparseReady && (
          <Tooltip label="Re-parse">
            <ActionIcon
              variant="subtle"
              color="blue"
              size="md"
              loading={retrying}
              onClick={onReparseReady}
              aria-label="Re-parse pending item"
            >
              <IconRefresh size={15} />
            </ActionIcon>
          </Tooltip>
        )}
        <Tooltip label="Dismiss from Review Queue">
          <ActionIcon
            variant="subtle"
            color="gray"
            size="md"
            onClick={onDismiss}
            aria-label="Dismiss pending item"
          >
            <IconTrash size={15} />
          </ActionIcon>
        </Tooltip>
      </Group>
    </Group>
  );
}
