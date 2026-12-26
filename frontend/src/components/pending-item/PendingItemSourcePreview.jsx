import React, { useEffect, useId, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Box, Button, Group, Loader, Modal, Text } from '@mantine/core';
import { IconExternalLink } from '@tabler/icons-react';
import { downloadReceipt, getOutlookEmailContent } from '../../api/index.js';
import { EMAIL_TYPE, EXPENSE_SOURCE } from '../../constants.js';
import { queryKeys } from '../../queryKeys.js';
import { fmtDate } from '../../utils/formatters.js';
import { buildSourceEvidence, splitHighlightedSegments } from '../../utils/sourceEvidence.js';

function Highlighted({ segments }) {
  return segments.map((segment, index) =>
    segment.matched ? (
      <mark key={index}>{segment.text}</mark>
    ) : (
      <React.Fragment key={index}>{segment.text}</React.Fragment>
    )
  );
}

function OriginalEmail({ item, entry, payers, highlightTerms }) {
  const [showAll, setShowAll] = useState(false);
  const bodyId = useId();
  const {
    data: email,
    isLoading,
    error,
    refetch,
  } = useQuery({
    queryKey: queryKeys.outlookEmailContent(item.sourceId),
    queryFn: () => getOutlookEmailContent(item.sourceId),
    staleTime: 60_000,
  });

  const { form, activity } = entry ?? {};
  const payer = payers.find((candidate) => String(candidate.id) === String(form?.payerId));
  const evidence =
    form && email
      ? buildSourceEvidence(email.body, {
          amount: form.amount,
          date: form.date,
          parties:
            form.direction === EMAIL_TYPE.INCOME
              ? [form.source, item.counterpartyName]
              : [payer?.name, ...(payer?.aliases ?? []), item.counterpartyName],
          places: activity?.needsClassification
            ? [item.propertyName]
            : [activity?.property?.name, item.propertyName],
        })
      : [];

  return (
    <section className="review-source" aria-label="Original email">
      <Group justify="space-between" wrap="nowrap" gap="xs">
        <Text size="sm" fw={600}>
          {form ? 'Found in the email' : 'Original email'}
        </Text>
        {email && (
          <Button
            className="review-source-toggle"
            variant="subtle"
            size="compact-xs"
            aria-expanded={showAll}
            aria-controls={bodyId}
            onClick={() => setShowAll((shown) => !shown)}
          >
            {showAll ? 'Hide full email' : 'Show full email'}
          </Button>
        )}
      </Group>
      {isLoading && (
        <Group gap="xs">
          <Loader size="xs" aria-hidden="true" />
          <Text size="xs" c="dimmed">
            Loading the email
          </Text>
        </Group>
      )}
      {error && (
        <Group gap="xs">
          <Text size="sm" c="var(--bookie-debit)">
            Could not load the original email.
          </Text>
          <Button size="compact-xs" variant="default" onClick={() => refetch()}>
            Load again
          </Button>
        </Group>
      )}
      {evidence.length > 0 && (
        <dl className="review-evidence">
          {evidence.map(({ label, quote }) => (
            <React.Fragment key={label}>
              <dt>{label}</dt>
              <dd data-missing={!quote || undefined}>
                {quote ? <Highlighted segments={quote} /> : 'Not found in the email'}
              </dd>
            </React.Fragment>
          ))}
        </dl>
      )}
      {email && (
        <Box
          id={bodyId}
          className="review-email"
          data-open={showAll || undefined}
          role="region"
          aria-label="Full email"
          tabIndex={0}
        >
          <Text size="xs" fw={500}>
            {email.subject || item.subject || '(no subject)'}
          </Text>
          <Text size="xs" c="dimmed" mb={6}>
            {email.receivedDate
              ? `Received ${fmtDate(email.receivedDate)}`
              : 'Received date unknown'}
          </Text>
          <Text size="xs" component="div" className="review-email-text">
            {email.body ? (
              <Highlighted segments={splitHighlightedSegments(email.body, highlightTerms)} />
            ) : (
              'This email has no text.'
            )}
          </Text>
        </Box>
      )}
    </section>
  );
}

function ReceiptFile({ item, content, url, fullSize = false }) {
  const label = item.subject || 'receipt';
  return content?.type?.startsWith('image/') ? (
    <img
      alt={label}
      src={url}
      className="review-receipt-image"
      data-full-size={fullSize || undefined}
    />
  ) : (
    <iframe
      title={`Preview ${label}`}
      src={url}
      className="review-receipt-file"
      data-full-size={fullSize || undefined}
    />
  );
}

function OriginalReceipt({ item, proposed }) {
  const [shown, setShown] = useState(false);
  const [fullSize, setFullSize] = useState(false);
  const [objectUrl, setObjectUrl] = useState(null);
  const {
    data: content,
    isLoading,
    error,
    refetch,
  } = useQuery({
    queryKey: queryKeys.receiptContent(item.sourceId),
    queryFn: () => downloadReceipt(item.sourceId),
    enabled: shown,
    staleTime: Infinity,
  });

  useEffect(() => {
    if (!content) {
      setObjectUrl(null);
      return undefined;
    }
    const url = URL.createObjectURL(content);
    setObjectUrl(url);
    return () => URL.revokeObjectURL(url);
  }, [content]);

  return (
    <section className="review-source" aria-label="Original receipt">
      <Modal
        opened={fullSize}
        onClose={() => setFullSize(false)}
        title={item.subject || 'Receipt preview'}
        size="xl"
        padding="md"
      >
        {objectUrl && <ReceiptFile item={item} content={content} url={objectUrl} fullSize />}
      </Modal>
      <Group justify="space-between" wrap="nowrap" gap="xs">
        <Text size="sm" fw={600}>
          Original receipt
        </Text>
        <Button
          size="compact-sm"
          variant="default"
          leftSection={<IconExternalLink size={12} />}
          disabled={shown && !objectUrl}
          onClick={() => (shown ? setFullSize(true) : setShown(true))}
        >
          {shown ? 'Full size' : 'View receipt'}
        </Button>
      </Group>
      {!shown && (
        <Text size="xs" c="dimmed">
          {proposed
            ? 'View the receipt to check the proposed details before saving.'
            : 'View the receipt to see what is in it.'}
        </Text>
      )}
      {isLoading && <Loader size="sm" />}
      {error && (
        <Group gap="xs">
          <Text size="sm" c="var(--bookie-debit)">
            Could not load the receipt.
          </Text>
          <Button size="compact-xs" variant="default" onClick={() => refetch()}>
            Load again
          </Button>
        </Group>
      )}
      {objectUrl && !fullSize && <ReceiptFile item={item} content={content} url={objectUrl} />}
    </section>
  );
}

export function PendingItemSourcePreview({ item, entry, payers, highlightTerms }) {
  return item.origin === EXPENSE_SOURCE.RECEIPT ? (
    <OriginalReceipt item={item} proposed={Boolean(entry)} />
  ) : (
    <OriginalEmail item={item} entry={entry} payers={payers} highlightTerms={highlightTerms} />
  );
}
