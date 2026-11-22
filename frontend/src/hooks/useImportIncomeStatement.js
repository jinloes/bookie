import { useRef, useState } from 'react';
import { notifications } from '@mantine/notifications';
import { useQueryClient } from '@tanstack/react-query';
import { importBankToInbox, importVenmoToInbox } from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { getErrorMessage } from '../utils/errors.js';

export const STATEMENT_SOURCE = {
  VENMO: 'VENMO',
  BANK: 'BANK',
};

export const STATEMENT_DIRECTION = {
  BOTH: 'BOTH',
  INCOME: 'INCOME',
  EXPENSE: 'EXPENSE',
};

const SOURCE_LABELS = {
  [STATEMENT_SOURCE.VENMO]: 'Venmo CSV',
  [STATEMENT_SOURCE.BANK]: 'bank or credit-card statement',
};

const venmoSummary = (summary) => {
  let message = `Imported ${summary.importedRows} rows (${summary.skippedDuplicateRows} duplicates, ${summary.skippedSenderRows} counterparty mismatch, ${summary.skippedOutgoingRows} outgoing skipped, ${summary.skippedIncomingRows ?? 0} incoming skipped, ${summary.skippedInvalidRows} invalid).`;
  if (summary.propertyName) {
    message += ` Property: ${summary.propertyName}`;
  }
  return message;
};

const bankSummary = (summary) =>
  `Imported ${summary.importedRows} rows (${summary.skippedDuplicateRows} duplicates, ${summary.skippedDebitRows} debits skipped, ${summary.skippedCreditRows ?? 0} credits skipped, ${summary.skippedInvalidRows} invalid).`;

/**
 * Import drawer state and submit for Venmo CSV and bank/credit-card statement (OFX/QFX) imports.
 *
 * @param {{ defaultDirection?: string }} [options]
 */
export function useImportIncomeStatement({ defaultDirection = STATEMENT_DIRECTION.INCOME } = {}) {
  const queryClient = useQueryClient();
  const [opened, setOpened] = useState(false);
  const [source, setSourceState] = useState(STATEMENT_SOURCE.VENMO);
  const [direction, setDirection] = useState(defaultDirection);
  const [payerId, setPayerId] = useState(null);
  const [activityId, setActivityId] = useState(null);
  const [file, setFile] = useState(null);
  const [error, setError] = useState(null);
  const [submitting, setSubmitting] = useState(false);
  // Guards against a second click before the re-render that disables the button.
  const submittingRef = useRef(false);

  const open = () => {
    setDirection(defaultDirection);
    setOpened(true);
  };

  const close = () => {
    setOpened(false);
    setSourceState(STATEMENT_SOURCE.VENMO);
    setDirection(defaultDirection);
    setPayerId(null);
    setActivityId(null);
    setFile(null);
    setError(null);
  };

  // The request keeps running server-side, so closing mid-import would hide its outcome.
  const cancel = () => {
    if (!submitting) {
      close();
    }
  };

  // Each source accepts a different file type, so a file picked for one never carries over.
  const setSource = (nextSource) => {
    setSourceState(nextSource);
    setFile(null);
    setError(null);
  };

  const submit = async () => {
    if (submittingRef.current) {
      return;
    }
    const label = SOURCE_LABELS[source];
    if (!file) {
      setError(`Please select a ${label} file.`);
      return;
    }

    setError(null);
    submittingRef.current = true;
    setSubmitting(true);

    try {
      let title;
      let message;
      if (source === STATEMENT_SOURCE.BANK) {
        const summary = await importBankToInbox(file, activityId, direction);
        title = 'Bank statement import completed';
        message = bankSummary(summary);
      } else {
        const summary = await importVenmoToInbox(file, payerId, null, activityId, direction);
        title = 'Venmo import completed';
        message = venmoSummary(summary);
      }
      notifications.show({ title, message, color: 'green' });
      queryClient.invalidateQueries({ queryKey: queryKeys.transactions });
      queryClient.invalidateQueries({ queryKey: ['reports'] });
      queryClient.invalidateQueries({ queryKey: queryKeys.inbox });
      close();
    } catch (err) {
      const explicitMessage =
        err?.message && !String(err.message).startsWith('HTTP ') ? err.message : null;
      setError(explicitMessage || getErrorMessage(err, `Could not import ${label}.`));
    } finally {
      submittingRef.current = false;
      setSubmitting(false);
    }
  };

  return {
    open,
    importForm: {
      opened,
      source,
      setSource,
      direction,
      setDirection,
      payerId,
      setPayerId,
      activityId,
      setActivityId,
      file,
      setFile,
      error,
      submitting,
      onCancel: cancel,
      onSubmit: submit,
    },
  };
}
