import React, { useMemo, useState } from 'react';
import { Button, Card, Group, Skeleton, Stack, Text } from '@mantine/core';
import { modals } from '@mantine/modals';
import { IconRefresh } from '@tabler/icons-react';
import { useQuery } from '@tanstack/react-query';
import { useMediaQuery } from '@mantine/hooks';
import { getReceiptSettings, listReceipts } from '../api/index.js';
import { resolveApiUrl } from '../api/client.js';
import { getErrorMessage } from '../utils/errors.js';
import { isIntegrationBlockedError, sortReceipts } from '../utils/receiptUtils.js';
import { queryKeys } from '../queryKeys.js';
import { useParseReceipt } from '../hooks/useParseReceipt.js';
import { useReceiptActions } from '../hooks/useReceiptActions.js';
import { ReceiptPreviewModal } from '../components/receipts/ReceiptPreviewModal.jsx';
import { ReceiptsList } from '../components/receipts/ReceiptsList.jsx';
import { ReceiptUploadCard } from '../components/receipts/ReceiptUploadCard.jsx';

export default function Receipts() {
  const isNarrow = useMediaQuery('(max-width: 62em)');
  const {
    data: receipts = [],
    isLoading: receiptsLoading,
    isFetching: receiptsFetching,
    error: receiptsQueryError,
    refetch: refetchReceipts,
  } = useQuery({
    queryKey: queryKeys.receipts,
    queryFn: listReceipts,
  });
  const { data: receiptSettings } = useQuery({
    queryKey: queryKeys.receiptSettings,
    queryFn: getReceiptSettings,
  });
  const folderBase = receiptSettings?.folderBase || '';
  const { data: apiOrigin } = useQuery({
    queryKey: queryKeys.backendOrigin,
    queryFn: () => resolveApiUrl(''),
    staleTime: Infinity,
  });

  const {
    receiptFile,
    setReceiptFile,
    uploadingReceipt,
    uploadResult,
    handleReceiptUpload,
    deleteReceiptById,
  } = useReceiptActions();
  const { parsingReceiptId, handleParseReceipt } = useParseReceipt();
  const [previewReceipt, setPreviewReceipt] = useState(null);

  const sortedReceipts = useMemo(() => sortReceipts(receipts), [receipts]);

  const handleDeleteReceipt = (itemId, name, hasLinkedRecord) => {
    modals.openConfirmModal({
      title: 'Delete receipt',
      children: (
        <Text size="sm">
          {hasLinkedRecord
            ? `"${name}" and its linked record will be permanently deleted. This cannot be undone.`
            : `"${name}" will be permanently deleted from OneDrive. This cannot be undone.`}
        </Text>
      ),
      labels: { confirm: 'Delete', cancel: 'Cancel' },
      confirmProps: { color: 'red' },
      onConfirm: () => deleteReceiptById(itemId),
    });
  };

  const integrationBlocked = isIntegrationBlockedError(receiptsQueryError);

  return (
    <Stack gap="md">
      <ReceiptPreviewModal
        previewReceipt={previewReceipt}
        apiOrigin={apiOrigin}
        onClose={() => setPreviewReceipt(null)}
      />

      <ReceiptUploadCard
        folderBase={folderBase}
        receiptFile={receiptFile}
        onFileChange={setReceiptFile}
        uploadingReceipt={uploadingReceipt}
        onUpload={handleReceiptUpload}
        uploadResult={uploadResult}
      />

      <Card withBorder p={0}>
        <Group justify="flex-end" p="md" pb={0}>
          <Button
            variant="default"
            leftSection={<IconRefresh size={14} />}
            onClick={() => refetchReceipts()}
            loading={receiptsFetching && !receiptsLoading}
          >
            Refresh from OneDrive
          </Button>
        </Group>
        {receiptsLoading ? (
          <Stack p="md" gap="sm">
            {Array.from({ length: 6 }).map((_, index) => (
              <Group key={index} justify="space-between" align="flex-start" wrap="nowrap">
                <Group gap="xs" wrap="nowrap" style={{ flex: 1 }}>
                  <Skeleton height={32} circle />
                  <Stack gap={6} style={{ flex: 1 }}>
                    <Skeleton height={14} width={index % 2 === 0 ? '42%' : '56%'} />
                    <Skeleton height={11} width={index % 2 === 0 ? '24%' : '30%'} />
                  </Stack>
                </Group>
                <Skeleton height={24} width={72} />
              </Group>
            ))}
          </Stack>
        ) : integrationBlocked ? (
          <Text size="sm" c="dimmed" p="md">
            Receipt sync is paused until Outlook/OneDrive reconnects.
          </Text>
        ) : receiptsQueryError ? (
          <Text role="alert" ta="center" c="var(--bookie-debit)" py="xl">
            {getErrorMessage(receiptsQueryError, 'Could not load receipts.')}
          </Text>
        ) : receipts.length === 0 ? (
          <Text ta="center" c="dimmed" py="xl">
            No receipts found in OneDrive. Upload a PDF to get started.
          </Text>
        ) : (
          <ReceiptsList
            receipts={sortedReceipts}
            isNarrow={isNarrow}
            parsingReceiptId={parsingReceiptId}
            onPreviewReceipt={setPreviewReceipt}
            onParseReceipt={handleParseReceipt}
            onDeleteReceipt={handleDeleteReceipt}
          />
        )}
      </Card>
    </Stack>
  );
}
