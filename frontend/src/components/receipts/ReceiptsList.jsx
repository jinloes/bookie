import React from 'react';
import {
  ActionIcon,
  Badge,
  Button,
  Card,
  Group,
  ScrollArea,
  SimpleGrid,
  Stack,
  Table,
  Text,
  ThemeIcon,
  Tooltip,
} from '@mantine/core';
import {
  IconExternalLink,
  IconFileTypePdf,
  IconInfoCircle,
  IconPhoto,
  IconReceipt,
  IconTrash,
  IconTrendingUp,
} from '@tabler/icons-react';
import { fmtDate } from '../../utils/formatters.js';
import { openExternalUrl } from '../../utils/links.js';
import { isAwaitingReview, isImageReceipt, linkedRecord } from '../../utils/receiptUtils.js';

function getReceiptTypeUi(name) {
  return isImageReceipt(name)
    ? { icon: IconPhoto, color: 'blue', label: 'Image receipt' }
    : { icon: IconFileTypePdf, color: 'red', label: 'PDF receipt' };
}

function ReceiptStatusBadge({ receipt, size = undefined }) {
  if (isAwaitingReview(receipt)) {
    return (
      <Badge color="orange" variant="light" size={size}>
        Pending
      </Badge>
    );
  }
  return (
    <Badge color="teal" variant="light" size={size}>
      {receipt.pending ? 'Saved' : receipt.year}
    </Badge>
  );
}

export function ReceiptsList({
  receipts,
  isNarrow,
  parsingReceiptId,
  onPreviewReceipt,
  onParseReceipt,
  onDeleteReceipt,
}) {
  if (isNarrow) {
    return (
      <Stack p="md" gap="sm">
        {receipts.map((r) => {
          const linked = linkedRecord(r);
          const typeUi = getReceiptTypeUi(r.name);
          const TypeIcon = typeUi.icon;
          return (
            <Card key={r.id} withBorder padding="md">
              <Stack gap="xs">
                <Group justify="space-between" align="flex-start">
                  <Group gap="xs" wrap="nowrap">
                    <ThemeIcon variant="light" color={typeUi.color} size="md">
                      <TypeIcon size={14} />
                    </ThemeIcon>
                    <Button
                      variant="subtle"
                      size="compact-sm"
                      px={0}
                      onClick={(e) => {
                        e.preventDefault();
                        onPreviewReceipt(r);
                      }}
                      aria-label={`Preview receipt ${r.name}`}
                    >
                      {r.name}
                    </Button>
                  </Group>
                  <ReceiptStatusBadge receipt={r} />
                </Group>
                <SimpleGrid cols={2} spacing="xs">
                  <Text size="xs" c="dimmed">
                    Uploaded
                  </Text>
                  <Text size="xs">{r.uploadedAt ? fmtDate(r.uploadedAt) : '—'}</Text>
                  <Text size="xs" c="dimmed">
                    Linked
                  </Text>
                  <Text size="xs">
                    {linked
                      ? `${linked.type === 'income' ? 'Income' : 'Expense'} #${linked.id}`
                      : 'Not linked'}
                  </Text>
                </SimpleGrid>
                <Group gap="xs">
                  {r.webUrl && (
                    <Button
                      size="sm"
                      variant="default"
                      component="a"
                      href={r.webUrl}
                      target="_blank"
                      rel="noopener noreferrer"
                      onClick={(e) => {
                        e.preventDefault();
                        openExternalUrl(r.webUrl);
                      }}
                      leftSection={<IconExternalLink size={14} />}
                    >
                      Open
                    </Button>
                  )}
                  {!linked && (
                    <Button
                      size="sm"
                      variant="default"
                      loading={parsingReceiptId === r.id}
                      onClick={() => onParseReceipt(r.id)}
                    >
                      Send to Review Queue
                    </Button>
                  )}
                  <ActionIcon
                    variant="subtle"
                    color="red"
                    size="lg"
                    aria-label={`Delete receipt ${r.name}`}
                    onClick={() => onDeleteReceipt(r.id, r.name, Boolean(linked))}
                  >
                    <IconTrash size={16} />
                  </ActionIcon>
                </Group>
              </Stack>
            </Card>
          );
        })}
      </Stack>
    );
  }

  return (
    <ScrollArea>
      <Table striped highlightOnHover miw={700}>
        <Table.Thead>
          <Table.Tr>
            <Table.Th>
              <Group gap={4} wrap="nowrap">
                File
                <Tooltip
                  label="Sorted by: pending first, then by year (newest first), then by filename."
                  multiline
                  w={220}
                >
                  <IconInfoCircle
                    size={13}
                    style={{
                      color: 'var(--mantine-color-gray-6)',
                      cursor: 'help',
                      flexShrink: 0,
                    }}
                  />
                </Tooltip>
              </Group>
            </Table.Th>
            {['Status', 'Uploaded', 'Linked Record', 'Actions'].map((h) => (
              <Table.Th key={h}>{h}</Table.Th>
            ))}
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {receipts.map((r) => {
            const linked = linkedRecord(r);
            const typeUi = getReceiptTypeUi(r.name);
            const TypeIcon = typeUi.icon;
            return (
              <Table.Tr key={r.id}>
                <Table.Td>
                  <Group gap="xs">
                    <ThemeIcon variant="light" color={typeUi.color} size="sm">
                      <TypeIcon size={12} />
                    </ThemeIcon>
                    <Button
                      variant="subtle"
                      size="compact-sm"
                      px={0}
                      onClick={(e) => {
                        e.preventDefault();
                        onPreviewReceipt(r);
                      }}
                      aria-label={`Preview receipt ${r.name}`}
                    >
                      {r.name}
                    </Button>
                  </Group>
                </Table.Td>
                <Table.Td>
                  <ReceiptStatusBadge receipt={r} size="sm" />
                </Table.Td>
                <Table.Td>
                  <Text size="xs" c="dimmed">
                    {r.uploadedAt ? fmtDate(r.uploadedAt) : '—'}
                  </Text>
                </Table.Td>
                <Table.Td>
                  {linked ? (
                    <Badge
                      color={linked.type === 'income' ? 'green' : 'red'}
                      variant="light"
                      size="sm"
                      leftSection={
                        linked.type === 'income' ? (
                          <IconTrendingUp size={10} />
                        ) : (
                          <IconReceipt size={10} />
                        )
                      }
                    >
                      {linked.type === 'income' ? 'Income' : 'Expense'} #{linked.id}
                    </Badge>
                  ) : (
                    <Badge color="gray" variant="outline" size="sm">
                      Not linked
                    </Badge>
                  )}
                </Table.Td>
                <Table.Td>
                  <Group gap="xs">
                    {r.webUrl && (
                      <Tooltip label="Open in OneDrive">
                        <ActionIcon
                          variant="subtle"
                          color="blue"
                          component="a"
                          href={r.webUrl}
                          target="_blank"
                          rel="noopener noreferrer"
                          onClick={(e) => {
                            e.preventDefault();
                            openExternalUrl(r.webUrl);
                          }}
                          size="lg"
                          aria-label={`Open receipt ${r.name} in OneDrive`}
                        >
                          <IconExternalLink size={16} />
                        </ActionIcon>
                      </Tooltip>
                    )}
                    {!linked && (
                      <Tooltip label="Parse receipt and create expense or income">
                        <Button
                          size="sm"
                          variant="default"
                          loading={parsingReceiptId === r.id}
                          onClick={() => onParseReceipt(r.id)}
                        >
                          Send to Review Queue
                        </Button>
                      </Tooltip>
                    )}
                    <Tooltip label={linked ? 'Delete receipt and linked record' : 'Delete receipt'}>
                      <ActionIcon
                        variant="subtle"
                        color="red"
                        onClick={() => onDeleteReceipt(r.id, r.name, Boolean(linked))}
                        size="lg"
                        aria-label={`Delete receipt ${r.name}`}
                      >
                        <IconTrash size={16} />
                      </ActionIcon>
                    </Tooltip>
                  </Group>
                </Table.Td>
              </Table.Tr>
            );
          })}
        </Table.Tbody>
      </Table>
    </ScrollArea>
  );
}
