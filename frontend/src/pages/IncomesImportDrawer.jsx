import React from 'react';
import {
  Button,
  Drawer,
  FileInput,
  Group,
  Loader,
  SegmentedControl,
  Select,
  Stack,
  Text,
} from '@mantine/core';
import { STATEMENT_DIRECTION, STATEMENT_SOURCE } from '../hooks/useImportIncomeStatement.js';

const SOURCES = {
  [STATEMENT_SOURCE.VENMO]: {
    fileLabel: 'Venmo CSV file',
    accept: '.csv,text/csv',
    help: 'If no activity is selected, rental property may be auto-detected from counterparty history. Optionally filter to a single counterparty.',
  },
  [STATEMENT_SOURCE.BANK]: {
    fileLabel: 'Bank or credit-card statement (OFX/QFX)',
    accept: '.ofx,.qfx',
    help: 'Download an OFX or QFX statement from your bank or card issuer. Matching rows are imported into the Review Queue; the raw file is never stored.',
  },
};

export function IncomesImportDrawer({ importForm }) {
  const source = SOURCES[importForm.source];
  const isVenmo = importForm.source === STATEMENT_SOURCE.VENMO;
  const busy = Boolean(importForm.submitting);
  const directionValue = importForm.direction ?? STATEMENT_DIRECTION.INCOME;

  return (
    <Drawer
      opened={importForm.opened}
      onClose={importForm.onCancel}
      title="Import statement"
      position="right"
      size="md"
      closeOnClickOutside={!busy}
      closeOnEscape={!busy}
      withCloseButton={!busy}
    >
      <Stack gap="sm">
        <SegmentedControl
          value={importForm.source}
          onChange={importForm.setSource}
          disabled={busy}
          data={[
            { value: STATEMENT_SOURCE.VENMO, label: 'Venmo CSV' },
            { value: STATEMENT_SOURCE.BANK, label: 'Bank / Card (OFX/QFX)' },
          ]}
        />
        {importForm.setDirection && (
          <SegmentedControl
            aria-label="Statement transaction directions"
            value={directionValue}
            onChange={importForm.setDirection}
            disabled={busy}
            data={[
              { value: STATEMENT_DIRECTION.BOTH, label: 'Both' },
              { value: STATEMENT_DIRECTION.INCOME, label: 'Income only' },
              { value: STATEMENT_DIRECTION.EXPENSE, label: 'Expenses only' },
            ]}
          />
        )}
        <Text size="sm" c="dimmed">
          Choose an activity to classify every imported row deterministically. {source.help}
        </Text>
        <Select
          label="Activity context (optional)"
          value={importForm.activityId}
          onChange={importForm.setActivityId}
          data={importForm.activityOptions}
          disabled={busy}
          clearable
          searchable
          placeholder="Use payer/property history"
        />
        {isVenmo && (
          <Select
            label="Payer filter (optional)"
            value={importForm.payerId}
            onChange={importForm.setPayerId}
            data={importForm.payerOptions}
            disabled={busy}
            clearable
            searchable
            placeholder="All senders"
          />
        )}
        <FileInput
          label={source.fileLabel}
          value={importForm.file}
          onChange={importForm.setFile}
          accept={source.accept}
          disabled={busy}
          clearable
        />
        {busy && (
          <Group gap="xs" wrap="nowrap" role="status" aria-live="polite">
            <Loader size="xs" />
            <Text size="sm" c="dimmed">
              Importing {importForm.file?.name ?? 'statement'}… Large statements can take a minute.
            </Text>
          </Group>
        )}
        {importForm.error && (
          <Text c="red" size="sm">
            {importForm.error}
          </Text>
        )}
        <Group pt="sm">
          <Button onClick={importForm.onSubmit} loading={busy}>
            Import
          </Button>
          <Button variant="default" onClick={importForm.onCancel} disabled={busy}>
            Cancel
          </Button>
        </Group>
      </Stack>
    </Drawer>
  );
}
