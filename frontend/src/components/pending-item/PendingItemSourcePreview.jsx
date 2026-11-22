import React, { useEffect, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Button, Card, Group, Loader, Modal, Stack, Text } from '@mantine/core';
import { IconExternalLink } from '@tabler/icons-react';
import { downloadReceipt, getOutlookEmailContent } from '../../api/index.js';
import { COLORS } from '../../designTokens.js';
import { queryKeys } from '../../queryKeys.js';
import { splitHighlightedSegments } from '../../utils/pendingItemUtils.js';

const HIGHLIGHT_STYLE = {
  backgroundColor: COLORS.KEYWORD_HIGHLIGHT,
  borderRadius: 3,
  padding: '0 2px',
};

function renderHighlightedText(rawText, terms) {
  if (!rawText) return '(empty body)';
  if (!terms.length) return rawText;
  return splitHighlightedSegments(rawText, terms).map((segment, idx) =>
    segment.matched ? (
      <mark key={`h-${idx}`} style={HIGHLIGHT_STYLE}>
        {segment.text}
      </mark>
    ) : (
      <React.Fragment key={`t-${idx}`}>{segment.text}</React.Fragment>
    )
  );
}

export function PendingItemSourcePreview({
  item,
  expanded,
  canShowOriginalEmail,
  canShowOriginalReceipt,
  highlightTerms,
  receiptInlineOpen,
  onOpenReceiptInline,
}) {
  const [receiptPreviewOpen, setReceiptPreviewOpen] = useState(false);
  const [receiptObjectUrl, setReceiptObjectUrl] = useState(null);

  const {
    data: originalEmail,
    isLoading: loadingOriginalEmail,
    error: originalEmailError,
  } = useQuery({
    queryKey: queryKeys.outlookEmailContent(item.sourceId),
    queryFn: () => getOutlookEmailContent(item.sourceId),
    enabled: expanded && canShowOriginalEmail,
    staleTime: 60_000,
  });

  const {
    data: receiptContent,
    isLoading: loadingReceiptContent,
    error: receiptContentError,
  } = useQuery({
    queryKey: queryKeys.receiptContent(item.sourceId),
    queryFn: () => downloadReceipt(item.sourceId),
    enabled: (receiptInlineOpen || receiptPreviewOpen) && canShowOriginalReceipt,
    staleTime: Infinity,
  });

  useEffect(() => {
    if (!receiptContent) {
      setReceiptObjectUrl(null);
      return undefined;
    }
    const objectUrl = URL.createObjectURL(receiptContent);
    setReceiptObjectUrl(objectUrl);
    return () => URL.revokeObjectURL(objectUrl);
  }, [receiptContent]);

  return (
    <div>
      <Modal
        opened={receiptPreviewOpen}
        onClose={() => setReceiptPreviewOpen(false)}
        title={item.subject || 'Receipt preview'}
        size="xl"
        padding="md"
      >
        {loadingReceiptContent && <Loader size="sm" />}
        {receiptContentError && (
          <Text size="sm" c="red">
            Could not load the receipt.
          </Text>
        )}
        {receiptObjectUrl &&
          (receiptContent?.type?.startsWith('image/') ? (
            <img
              alt={item.subject || 'Receipt'}
              src={receiptObjectUrl}
              style={{
                display: 'block',
                maxWidth: '100%',
                maxHeight: '80vh',
                width: 'auto',
                height: 'auto',
                margin: '0 auto',
                objectFit: 'contain',
              }}
            />
          ) : (
            <iframe
              title={`Preview ${item.subject || 'receipt'}`}
              src={receiptObjectUrl}
              style={{ width: '100%', height: '80vh', border: 0 }}
            />
          ))}
      </Modal>

      {canShowOriginalEmail && (
        <Card
          withBorder
          p="sm"
          style={{
            background: COLORS.SURFACE_SUBTLE,
            maxHeight: 520,
            overflowY: 'auto',
          }}
        >
          <Stack gap={4}>
            <Group justify="space-between" align="baseline">
              <Text size="xs" fw={600}>
                Original email
              </Text>
              {loadingOriginalEmail && <Loader size={12} />}
            </Group>
            {originalEmailError && (
              <Text size="xs" c="red">
                Could not load original email content.
              </Text>
            )}
            {originalEmail && (
              <>
                <Text size="xs" c="dimmed">
                  Received {originalEmail.receivedDate || 'unknown date'}
                </Text>
                <Text size="xs" c="dimmed">
                  Highlighted values: amount, date, payer, property, and extracted fields.
                </Text>
                <Text size="xs" fw={500}>
                  {originalEmail.subject || item.subject || '(no subject)'}
                </Text>
                <Text size="xs" style={{ whiteSpace: 'pre-wrap' }}>
                  {renderHighlightedText(originalEmail.body, highlightTerms)}
                </Text>
              </>
            )}
          </Stack>
        </Card>
      )}

      {canShowOriginalReceipt && (
        <Card withBorder p="sm" style={{ background: COLORS.SURFACE_SUBTLE }}>
          <Stack gap="xs">
            <Group justify="space-between" align="center">
              <Text size="xs" fw={600}>
                Original receipt
              </Text>
              <Group gap="xs">
                {!receiptInlineOpen ? (
                  <Button
                    size="xs"
                    variant="default"
                    onClick={onOpenReceiptInline}
                    leftSection={<IconExternalLink size={12} />}
                  >
                    View receipt
                  </Button>
                ) : (
                  <Button
                    size="xs"
                    variant="default"
                    onClick={() => setReceiptPreviewOpen(true)}
                    leftSection={<IconExternalLink size={12} />}
                  >
                    Full size
                  </Button>
                )}
              </Group>
            </Group>
            {!receiptInlineOpen && (
              <Text size="xs" c="dimmed">
                Load the receipt side-by-side to verify extracted fields without leaving this form.
              </Text>
            )}
            {receiptInlineOpen && loadingReceiptContent && <Loader size="sm" />}
            {receiptInlineOpen && receiptContentError && (
              <Text size="xs" c="red">
                Could not load the receipt.
              </Text>
            )}
            {receiptInlineOpen &&
              !receiptPreviewOpen &&
              receiptObjectUrl &&
              (receiptContent?.type?.startsWith('image/') ? (
                <img
                  alt={item.subject || 'Receipt'}
                  src={receiptObjectUrl}
                  style={{
                    display: 'block',
                    maxWidth: '100%',
                    maxHeight: 440,
                    width: 'auto',
                    height: 'auto',
                    margin: '0 auto',
                    objectFit: 'contain',
                    borderRadius: 6,
                  }}
                />
              ) : (
                <iframe
                  title={`Preview ${item.subject || 'receipt'}`}
                  src={receiptObjectUrl}
                  style={{ width: '100%', height: 440, border: 0, borderRadius: 6 }}
                />
              ))}
          </Stack>
        </Card>
      )}
    </div>
  );
}
