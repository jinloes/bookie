import React from 'react';
import { Link } from 'react-router-dom';
import { Alert, Anchor, Button, Card, FileInput, Group, Text, Title } from '@mantine/core';
import { IconAlertTriangle, IconCheck, IconReceipt, IconUpload } from '@tabler/icons-react';
import { linkedRecord } from '../../utils/receiptUtils.js';

export function ReceiptUploadCard({
  folderBase,
  receiptFile,
  onFileChange,
  uploadingReceipt,
  onUpload,
  uploadResult,
}) {
  return (
    <Card withBorder p="md">
      <Group justify="space-between" mb="md">
        <Title order={4}>Upload Receipt</Title>
        <Button variant="default" size="xs" component={Link} to="/settings">
          Open Settings
        </Button>
      </Group>
      {folderBase ? (
        <Text size="xs" c="dimmed" mb="xs">
          Uploads to: <strong>{folderBase}/pending/</strong> — moved to the correct year folder when
          the entry is saved
        </Text>
      ) : (
        <Alert color="yellow" variant="light" icon={<IconAlertTriangle size={16} />} mb="xs">
          Set a OneDrive receipt folder in{' '}
          <Anchor component={Link} to="/settings" size="xs">
            Settings
          </Anchor>{' '}
          before uploading.
        </Alert>
      )}
      <Text size="xs" c="dimmed" mb="sm">
        Parsed receipts are reviewed in the Review Queue tab.{' '}
        <Anchor component={Link} to="/transactions/review" size="xs">
          Open Review Queue
        </Anchor>
      </Text>
      <Group align="flex-end" gap="sm">
        <FileInput
          label="Receipt file"
          placeholder="Select PDF or image"
          styles={{ placeholder: { color: 'var(--bookie-ink-muted)' } }}
          accept="application/pdf,image/*"
          value={receiptFile}
          onChange={onFileChange}
          leftSection={<IconReceipt size={16} />}
          style={{ flex: '1 1 16rem', minWidth: 0 }}
          clearButtonProps={{ 'aria-label': 'Clear receipt file' }}
          clearable
        />
        <Button
          leftSection={<IconUpload size={16} />}
          onClick={onUpload}
          loading={uploadingReceipt}
          disabled={!receiptFile}
          mt="lg"
        >
          Upload
        </Button>
      </Group>

      {uploadResult && (
        <Alert
          mt="sm"
          color={uploadResult.duplicate ? 'yellow' : 'green'}
          icon={uploadResult.duplicate ? <IconAlertTriangle size={16} /> : <IconCheck size={16} />}
          title={uploadResult.duplicate ? 'File already uploaded' : 'Upload successful'}
        >
          {uploadResult.duplicate ? (
            <>
              This file was already uploaded.{' '}
              {linkedRecord(uploadResult.receipt) ? (
                <span>It is already linked to a record.</span>
              ) : (
                <span>Not linked yet — send it to the Review Queue below.</span>
              )}
            </>
          ) : (
            <>Receipt saved to OneDrive.</>
          )}
        </Alert>
      )}
    </Card>
  );
}
