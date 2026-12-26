import React, { useState } from 'react';
import {
  Stack,
  Group,
  Title,
  Button,
  Card,
  Table,
  Text,
  Alert,
  ActionIcon,
  Tooltip,
  Badge,
  Checkbox,
  CopyButton,
  Code,
} from '@mantine/core';
import { modals } from '@mantine/modals';
import {
  IconCloudUpload,
  IconCloudDownload,
  IconAlertCircle,
  IconCheck,
  IconTrash,
  IconKey,
} from '@tabler/icons-react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { triggerBackup, listBackups, deleteBackup } from '../api/index.js';
import { useBackupKey } from '../hooks/useBackupKey.js';
import { useRestoreBackup } from '../hooks/useRestoreBackup.js';
import { fmtDateTime } from '../utils/formatters.js';
import { getErrorMessage } from '../utils/errors.js';
import { queryKeys } from '../queryKeys.js';
import { TablePageSkeleton } from '../components/PageLoadingSkeleton.jsx';

const CATEGORY_LABELS = {
  PORTABLE: { label: 'Backup', color: 'blue' },
  // Scripts of the retired local database, which Bookie can no longer restore.
  LEGACY: { label: 'Old format', color: 'gray' },
  PRE_MIGRATION: { label: 'Before upgrade', color: 'grape' },
  ROLLBACK: { label: 'Rollback', color: 'orange' },
};

function CategoryBadge({ category }) {
  const meta = CATEGORY_LABELS[category] ?? CATEGORY_LABELS.LEGACY;
  return (
    <Badge variant="light" color={meta.color}>
      {meta.label}
    </Badge>
  );
}

function BackupKeyCard({ revealedKey, pending, onReveal, onConfirm }) {
  const [saved, setSaved] = useState(false);
  return (
    <Alert
      icon={<IconKey size={16} />}
      color="yellow"
      title="Save your backup encryption key"
      styles={{ title: { color: 'var(--bookie-ink)' } }}
    >
      <Stack gap="sm">
        <Text size="sm">
          Backups are encrypted. Without this key they cannot be restored, so save it in your
          password manager before Bookie uploads any backups.
        </Text>
        {revealedKey ? (
          <>
            <Group gap="xs" wrap="nowrap">
              <Code style={{ wordBreak: 'break-all' }}>{revealedKey}</Code>
              <CopyButton value={revealedKey}>
                {({ copied, copy }) => (
                  <Button size="xs" variant="light" onClick={copy}>
                    {copied ? 'Copied' : 'Copy key'}
                  </Button>
                )}
              </CopyButton>
            </Group>
            <Checkbox
              label="I saved this key in my password manager"
              checked={saved}
              onChange={(event) => setSaved(event.currentTarget.checked)}
            />
            <Group>
              <Button
                size="xs"
                disabled={!saved}
                loading={pending === 'confirm'}
                onClick={onConfirm}
              >
                Confirm key saved
              </Button>
            </Group>
          </>
        ) : (
          <Group>
            <Button size="xs" variant="light" loading={pending === 'reveal'} onClick={onReveal}>
              Show backup key
            </Button>
          </Group>
        )}
      </Stack>
    </Alert>
  );
}

export default function Backup() {
  const queryClient = useQueryClient();
  const {
    data: backups = [],
    isLoading,
    error: backupsError,
  } = useQuery({
    queryKey: queryKeys.backups,
    queryFn: listBackups,
  });
  const { unconfirmed, pending, revealedKey, revealKey, confirmKey } = useBackupKey();
  const [backing, setBacking] = useState(false);
  const [deleting, setDeleting] = useState(null);
  const [message, setMessage] = useState(null);
  const [actionError, setActionError] = useState(null);
  const { restore, restoringId } = useRestoreBackup();
  const isRestoring = restoringId !== null;

  const handleBackup = async () => {
    setBacking(true);
    setMessage(null);
    setActionError(null);
    try {
      const result = await triggerBackup();
      setMessage(`Backup created: ${result.name}`);
      queryClient.invalidateQueries({ queryKey: queryKeys.backups });
    } catch (e) {
      setActionError(getErrorMessage(e, 'Backup failed. Please try again.'));
    } finally {
      setBacking(false);
    }
  };

  const handleRevealKey = async () => {
    setActionError(null);
    try {
      await revealKey();
    } catch (e) {
      setActionError(getErrorMessage(e, 'Could not show the backup key.'));
    }
  };

  const handleConfirmKey = async () => {
    setMessage(null);
    setActionError(null);
    try {
      await confirmKey();
      setMessage('Backup key confirmed. Encrypted backups can now be uploaded.');
    } catch (e) {
      setActionError(getErrorMessage(e, 'Could not confirm the backup key.'));
    }
  };

  const handleRestore = (fileId, name) => {
    modals.openConfirmModal({
      title: 'Restore backup',
      children: (
        <Text size="sm">
          Replace all current data with <strong>{name}</strong>? Bookie saves a safety backup of the
          current data to OneDrive first, and changes nothing if the restore fails.
        </Text>
      ),
      labels: { confirm: 'Restore', cancel: 'Cancel' },
      confirmProps: { color: 'orange' },
      onConfirm: async () => {
        setMessage(null);
        setActionError(null);
        try {
          await restore(fileId);
          setMessage(`Restored: ${name}`);
        } catch (e) {
          setActionError(getErrorMessage(e, 'Restore failed. Please try again.'));
        }
      },
    });
  };

  const handleDelete = (fileId, name) => {
    modals.openConfirmModal({
      title: 'Delete backup',
      children: (
        <Text size="sm">
          Delete <strong>{name}</strong> from OneDrive? This cannot be undone.
        </Text>
      ),
      labels: { confirm: 'Delete', cancel: 'Cancel' },
      confirmProps: { color: 'red' },
      onConfirm: async () => {
        setDeleting(fileId);
        setMessage(null);
        setActionError(null);
        try {
          await deleteBackup(fileId);
          setMessage(`Deleted: ${name}`);
          queryClient.invalidateQueries({ queryKey: queryKeys.backups });
        } catch (e) {
          setActionError(getErrorMessage(e, 'Delete failed. Please try again.'));
        } finally {
          setDeleting(null);
        }
      },
    });
  };

  if (isLoading) {
    return <TablePageSkeleton filterCount={0} rowCount={5} />;
  }

  return (
    <Stack gap="lg">
      <Group justify="space-between" align="flex-start">
        <div>
          <Title order={2}>Backups</Title>
          <Text size="sm" c="dimmed">
            Bookie saves an encrypted backup to OneDrive once a day while it runs, and before every
            database upgrade. This needs Outlook connected and your backup key confirmed.
          </Text>
        </div>
        <Button
          onClick={handleBackup}
          loading={backing}
          disabled={isRestoring || unconfirmed}
          leftSection={<IconCloudUpload size={16} />}
        >
          Backup Now
        </Button>
      </Group>

      {unconfirmed && (
        <BackupKeyCard
          revealedKey={revealedKey}
          pending={pending}
          onReveal={handleRevealKey}
          onConfirm={handleConfirmKey}
        />
      )}

      {message && (
        <Alert
          icon={<IconCheck size={16} />}
          color="green"
          withCloseButton
          onClose={() => setMessage(null)}
        >
          <Text size="sm">{message}</Text>
        </Alert>
      )}
      {(actionError || backupsError) && (
        <Alert
          icon={<IconAlertCircle size={16} />}
          color="red"
          withCloseButton
          onClose={() => setActionError(null)}
        >
          {actionError || getErrorMessage(backupsError, 'Failed to load backups.')}
        </Alert>
      )}

      <Card withBorder p={0}>
        <Table striped highlightOnHover>
          <Table.Thead>
            <Table.Tr>
              {['File', 'Type', 'Last Modified', 'Size', 'Actions'].map((h) => (
                <Table.Th key={h}>{h}</Table.Th>
              ))}
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {backups.length === 0 ? (
              <Table.Tr>
                <Table.Td colSpan={5}>
                  <Text ta="center" c="dimmed" py="xl">
                    No backups yet — click "Backup Now" to create one
                  </Text>
                </Table.Td>
              </Table.Tr>
            ) : (
              backups.map((b) => (
                <Table.Tr key={b.id}>
                  <Table.Td fw={500}>{b.name}</Table.Td>
                  <Table.Td>
                    <CategoryBadge category={b.category} />
                  </Table.Td>
                  <Table.Td c="dimmed">
                    {b.lastModified ? fmtDateTime(b.lastModified) : '—'}
                  </Table.Td>
                  <Table.Td c="dimmed">
                    {b.size ? `${(b.size / 1024).toFixed(1)} KB` : '—'}
                  </Table.Td>
                  <Table.Td>
                    <Group gap="xs">
                      {b.category !== 'LEGACY' && (
                        <Button
                          size="sm"
                          variant="light"
                          color="orange"
                          leftSection={<IconCloudDownload size={14} />}
                          loading={restoringId === b.id}
                          disabled={isRestoring}
                          onClick={() => handleRestore(b.id, b.name)}
                        >
                          Restore
                        </Button>
                      )}
                      <Tooltip label="Delete backup">
                        <ActionIcon
                          variant="subtle"
                          color="red"
                          loading={deleting === b.id}
                          disabled={isRestoring}
                          onClick={() => handleDelete(b.id, b.name)}
                          size="lg"
                          aria-label={`Delete backup ${b.name}`}
                        >
                          <IconTrash size={16} />
                        </ActionIcon>
                      </Tooltip>
                    </Group>
                  </Table.Td>
                </Table.Tr>
              ))
            )}
          </Table.Tbody>
        </Table>
      </Card>
    </Stack>
  );
}
