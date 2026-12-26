import React, { useMemo, useState } from 'react';
import {
  Card,
  Text,
  Group,
  Button,
  Stack,
  Badge,
  Loader,
  Center,
  Alert,
  ActionIcon,
  Select,
  Switch,
} from '@mantine/core';
import { IconAlertCircle, IconMail, IconClock, IconRefresh, IconX } from '@tabler/icons-react';
import { useQuery } from '@tanstack/react-query';
import { getFinancialActivities, getOutlookRentalEmails } from '../api/index.js';
import { fmtDate } from '../utils/formatters.js';
import { PENDING_STATUS } from '../constants.js';
import { queryKeys } from '../queryKeys.js';
import { useOutlookStatus } from '../hooks/useOutlookStatus.js';
import { useParseEmail } from '../hooks/useParseEmail.js';
import { useInboxQuery } from '../hooks/usePendingQueue.js';

const YEAR_LOOKBACK_COUNT = 5;

/**
 * Maps each email to its state in the Review Queue: 'failed' when every item made from it failed,
 * otherwise 'queued'. Emails that are not in the queue are absent.
 */
function queueStates(inboxItems) {
  const states = new Map();
  inboxItems.forEach((item) => {
    if (!item.outlookMessageId) {
      return;
    }
    const failed = item.state === PENDING_STATUS.FAILED;
    const allFailed = failed && states.get(item.outlookMessageId) !== 'queued';
    states.set(item.outlookMessageId, allFailed ? 'failed' : 'queued');
  });
  return states;
}

export default function RentalEmails({ onQueued, refreshKey }) {
  const currentYear = new Date().getFullYear();
  const [year, setYear] = useState(String(currentYear));
  const [page, setPage] = useState(0);
  const [hideQueued, setHideQueued] = useState(false);

  const yearOptions = useMemo(
    () =>
      Array.from({ length: YEAR_LOOKBACK_COUNT }, (_, idx) => {
        const value = String(currentYear - idx);
        return { value, label: value };
      }),
    [currentYear]
  );
  const selectedYear = Number(year) || currentYear;

  const statusQuery = useOutlookStatus({ refreshKey });
  const connected = statusQuery.connected;

  // One request scans every watched Outlook folder, so this never polls. The inbox query already
  // follows parsing.
  const emailsQuery = useQuery({
    queryKey: queryKeys.outlookRentalEmails(page, refreshKey, selectedYear),
    queryFn: () => getOutlookRentalEmails(page, selectedYear),
    enabled: connected,
  });
  const inboxQuery = useInboxQuery();
  const queueStateByEmail = useMemo(() => queueStates(inboxQuery.data ?? []), [inboxQuery.data]);
  const emails = emailsQuery.data?.emails ?? [];
  const hasMore = emailsQuery.data?.hasMore ?? false;
  const { data: activities = [] } = useQuery({
    queryKey: queryKeys.financialActivities,
    queryFn: getFinancialActivities,
    enabled: connected,
  });
  const activityNameById = new Map(
    activities.map((activity) => [String(activity.id), activity.name])
  );

  const { converting, convertError, handleConvert, clearConvertError } = useParseEmail({
    onQueued,
  });

  if (statusQuery.isChecking)
    return (
      <Center mb="xl">
        <Loader size="sm" />
      </Center>
    );

  if (statusQuery.isDisconnected) {
    return (
      <Card withBorder p="lg">
        <Text size="sm" c="dimmed">
          Email feed is unavailable while Outlook is disconnected. Reconnect from the banner above
          or Settings.
        </Text>
      </Card>
    );
  }

  return (
    <Card withBorder p="lg">
      <Group justify="space-between" mb="md">
        <Group gap="xs">
          <IconMail size={18} />
          <Text fw={600}>Financial Intake Emails</Text>
        </Group>
        <Group gap="xs">
          <Select
            size="xs"
            aria-label="Email year"
            data={yearOptions}
            value={year}
            allowDeselect={false}
            onChange={(nextYear) => {
              if (nextYear) {
                setYear(nextYear);
                setPage(0);
              }
            }}
            style={{ width: 96 }}
          />
          <Switch
            label="Hide queued"
            checked={hideQueued}
            onChange={(e) => setHideQueued(e.currentTarget.checked)}
            size="md"
          />
          <Badge variant="light" color="gray">
            {emails.length} email{emails.length !== 1 ? 's' : ''}
          </Badge>
          <ActionIcon
            variant="subtle"
            color="gray"
            onClick={() => emailsQuery.refetch()}
            title="Refresh emails"
            size="lg"
            aria-label="Refresh emails"
          >
            <IconRefresh size={16} />
          </ActionIcon>
        </Group>
      </Group>

      {convertError && (
        <Alert
          icon={<IconAlertCircle size={14} />}
          color="red"
          mb="sm"
          withCloseButton
          onClose={() => clearConvertError()}
        >
          {convertError}
        </Alert>
      )}

      {emailsQuery.isLoading || inboxQuery.isLoading ? (
        <Center py="md">
          <Loader size="sm" />
        </Center>
      ) : emails.length === 0 ? (
        <Text c="dimmed" size="sm">
          No matching financial-intake emails
        </Text>
      ) : (
        <Stack gap={0}>
          {emails
            .filter((email) => !hideQueued || queueStateByEmail.get(email.id) !== 'queued')
            .map((email, i, arr) => (
              <div
                key={email.id}
                style={{
                  borderBottom:
                    i < arr.length - 1 ? '1px solid var(--mantine-color-gray-2)' : 'none',
                  paddingTop: 10,
                  paddingBottom: 10,
                }}
              >
                <Group justify="space-between" mb={2}>
                  <Text fw={600} size="sm">
                    {email.subject}
                  </Text>
                  <Text size="xs" c="dimmed">
                    {fmtDate(email.receivedAt)}
                  </Text>
                </Group>
                <Text size="xs" c="dimmed" mb={2}>
                  {email.sender}
                </Text>
                {email.activityId && (
                  <Badge variant="light" color="violet" size="xs" mb={4}>
                    Activity:{' '}
                    {activityNameById.get(String(email.activityId)) ?? `#${email.activityId}`}
                  </Badge>
                )}
                <Text size="xs" c="dimmed" truncate mb={6}>
                  {email.preview}
                </Text>
                {queueStateByEmail.get(email.id) === 'queued' ? (
                  <Group gap="xs">
                    <IconClock size={14} color="var(--mantine-color-blue-6)" />
                    <Text size="xs" c="blue" fw={600}>
                      In Review Queue
                    </Text>
                  </Group>
                ) : queueStateByEmail.get(email.id) === 'failed' ? (
                  <Group gap="xs">
                    <IconX size={14} color="var(--mantine-color-red-6)" />
                    <Text size="xs" c="red" fw={600}>
                      Parsing failed
                    </Text>
                    <Button
                      size="sm"
                      variant="subtle"
                      color="red"
                      onClick={() => handleConvert(email)}
                    >
                      Retry
                    </Button>
                  </Group>
                ) : (
                  <Button
                    size="sm"
                    loading={converting === email.id}
                    onClick={() => handleConvert(email)}
                  >
                    Send to Review Queue
                  </Button>
                )}
              </div>
            ))}
          <Group justify="space-between" mt="md">
            <Button
              variant="default"
              size="sm"
              disabled={page === 0}
              onClick={() => setPage((p) => p - 1)}
            >
              ← Prev
            </Button>
            <Text size="xs" c="dimmed">
              Page {page + 1}
            </Text>
            <Button
              variant="default"
              size="sm"
              disabled={!hasMore}
              onClick={() => setPage((p) => p + 1)}
            >
              Next →
            </Button>
          </Group>
        </Stack>
      )}
    </Card>
  );
}
