import React from 'react';
import { Link } from 'react-router-dom';
import {
  Alert,
  Badge,
  Button,
  Card,
  Group,
  SimpleGrid,
  Stack,
  Table,
  Text,
  Title,
} from '@mantine/core';
import { IconCheck, IconRefresh } from '@tabler/icons-react';
import { useQuery } from '@tanstack/react-query';
import {
  getOutlookStatus,
  getTransactionsNeedingClassification,
  listReceipts,
} from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { buildReconciliationState } from '../utils/reconciliation.js';
import { fmtCurrency, fmtDate } from '../utils/formatters.js';
import { getErrorMessage } from '../utils/errors.js';
import { EMAIL_TYPE } from '../constants.js';
import { useInboxQuery } from '../hooks/usePendingQueue.js';
import { SummaryPageSkeleton } from '../components/PageLoadingSkeleton.jsx';

function MetricCard({ label, value, color = 'gray' }) {
  return (
    <Card withBorder>
      <Text size="xs" c="dimmed" fw={600}>
        {label}
      </Text>
      <Text size="xl" fw={600} c={color} className="bookie-mono-figure">
        {value}
      </Text>
    </Card>
  );
}

export default function Reconciliation() {
  const receiptsQuery = useQuery({
    queryKey: queryKeys.receipts,
    queryFn: listReceipts,
  });
  const inboxQuery = useInboxQuery();
  const transactionsQuery = useQuery({
    queryKey: queryKeys.transactionsNeedingClassification,
    queryFn: getTransactionsNeedingClassification,
  });
  const outlookStatusQuery = useQuery({
    queryKey: queryKeys.outlookStatus,
    queryFn: getOutlookStatus,
  });

  const loading =
    receiptsQuery.isLoading ||
    inboxQuery.isLoading ||
    transactionsQuery.isLoading ||
    outlookStatusQuery.isLoading;
  const inboxItems = inboxQuery.data ?? [];
  const state = buildReconciliationState(
    receiptsQuery.data ?? [],
    inboxItems,
    transactionsQuery.data ?? []
  );
  const pendingIncomeCount = inboxItems.filter(
    (item) => item.proposedDirection === EMAIL_TYPE.INCOME
  ).length;

  const handleRefresh = async () => {
    await Promise.all([
      receiptsQuery.refetch(),
      inboxQuery.refetch(),
      transactionsQuery.refetch(),
      outlookStatusQuery.refetch(),
    ]);
  };

  if (loading) {
    return <SummaryPageSkeleton metricCount={4} cardCount={3} rowCount={4} />;
  }

  const failedQueries = [receiptsQuery, inboxQuery, transactionsQuery].filter(
    (query) => query.isError
  );
  if (failedQueries.length > 0) {
    return (
      <Stack gap="lg">
        <Title order={2}>Reconciliation</Title>
        <Alert color="red" title="Could not load reconciliation data">
          <Stack gap="xs" align="flex-start">
            <Text size="sm">
              {getErrorMessage(failedQueries[0].error, 'Could not load reconciliation data.')}
            </Text>
            <Button
              size="xs"
              variant="light"
              color="red"
              onClick={() => Promise.all(failedQueries.map((query) => query.refetch()))}
            >
              Retry
            </Button>
          </Stack>
        </Alert>
      </Stack>
    );
  }

  return (
    <Stack gap="lg">
      <Group justify="space-between">
        <div>
          <Title order={2}>Reconciliation</Title>
          <Text size="sm" c="dimmed">
            Resolve imported items that are not fully matched to final expense/income records.
          </Text>
        </div>
        <Button
          variant="default"
          leftSection={<IconRefresh size={14} />}
          onClick={handleRefresh}
          loading={
            receiptsQuery.isFetching || inboxQuery.isFetching || transactionsQuery.isFetching
          }
        >
          Refresh
        </Button>
      </Group>

      <SimpleGrid cols={{ base: 1, sm: 2, md: 4 }}>
        <MetricCard
          label="Unresolved total"
          value={state.unresolvedCount}
          color="var(--bookie-attention)"
        />
        <MetricCard label="Pending income" value={pendingIncomeCount} color="var(--bookie-ink)" />
        <MetricCard
          label="Failed parse items"
          value={state.failedPending.length}
          color="var(--bookie-debit)"
        />
        <MetricCard
          label="Resolved receipts"
          value={state.resolvedCount}
          color="var(--bookie-accent-text)"
        />
      </SimpleGrid>

      <Card withBorder>
        <Group justify="space-between" mb="xs">
          <Text fw={600}>Pending items requiring review</Text>
          <Button size="xs" variant="subtle" component={Link} to="/transactions/review">
            Open Review Queue
          </Button>
        </Group>
        {state.readyPending.length === 0 && state.failedPending.length === 0 ? (
          <Text size="sm" c="dimmed">
            No unresolved pending items.
          </Text>
        ) : (
          <Stack gap="xs">
            {state.readyPending.length > 0 && (
              <Text size="sm">
                <Badge color="blue" variant="light" mr={8}>
                  Ready
                </Badge>
                {state.readyPending.length} item{state.readyPending.length !== 1 ? 's' : ''} ready
                for final save.
              </Text>
            )}
            {state.failedPending.map((item) => (
              <Group key={item.id} justify="space-between" align="center" wrap="wrap">
                <Text size="sm">
                  <Badge color="red" variant="light" mr={8}>
                    Failed
                  </Badge>
                  {item.subject || '(no subject)'} — {item.errorMessage || 'Parsing failed'}
                </Text>
                <Button size="xs" variant="default" component={Link} to="/transactions/review">
                  Resolve in Review Queue
                </Button>
              </Group>
            ))}
          </Stack>
        )}
      </Card>

      <Card withBorder p={0}>
        <Group justify="space-between" p="md" pb={0}>
          <Text fw={600}>Transactions needing classification</Text>
          <Group gap="xs">
            <Button size="xs" variant="subtle" component={Link} to="/transactions/expenses">
              Open Expenses
            </Button>
            <Button size="xs" variant="subtle" component={Link} to="/transactions/income">
              Open Income
            </Button>
          </Group>
        </Group>
        {state.needsClassificationTransactions.length === 0 ? (
          <Text size="sm" c="dimmed" p="md">
            All saved transactions are assigned to a concrete activity.
          </Text>
        ) : (
          <Table>
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Description</Table.Th>
                <Table.Th>Date</Table.Th>
                <Table.Th>Direction</Table.Th>
                <Table.Th>Amount</Table.Th>
                <Table.Th>Action</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {state.needsClassificationTransactions.map((tx) => {
                const isIncome = tx.direction === EMAIL_TYPE.INCOME;
                return (
                  <Table.Tr key={tx.id}>
                    <Table.Td>{tx.description || '—'}</Table.Td>
                    <Table.Td c="dimmed">{tx.date ? fmtDate(tx.date) : '—'}</Table.Td>
                    <Table.Td>
                      <Badge color={isIncome ? 'teal' : 'gray'} variant="light">
                        {isIncome ? 'Income' : 'Expense'}
                      </Badge>
                    </Table.Td>
                    <Table.Td>{fmtCurrency(tx.amount)}</Table.Td>
                    <Table.Td>
                      <Button
                        size="xs"
                        variant="default"
                        component={Link}
                        to={isIncome ? '/transactions/income' : '/transactions/expenses'}
                      >
                        {isIncome ? 'Classify in Income' : 'Classify in Expenses'}
                      </Button>
                    </Table.Td>
                  </Table.Tr>
                );
              })}
            </Table.Tbody>
          </Table>
        )}
      </Card>

      <Card withBorder p={0}>
        <Group justify="space-between" p="md" pb={0}>
          <Text fw={600}>Unlinked receipts</Text>
          <Button size="xs" variant="subtle" component={Link} to="/transactions/receipts">
            Open Receipts
          </Button>
        </Group>
        {state.unresolvedReceipts.length === 0 ? (
          <Text size="sm" c="dimmed" p="md">
            All receipts are linked to expenses or income.
          </Text>
        ) : (
          <Table>
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Receipt</Table.Th>
                <Table.Th>Uploaded</Table.Th>
                <Table.Th>Action</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {state.unresolvedReceipts.map((receipt) => (
                <Table.Tr key={receipt.id}>
                  <Table.Td>{receipt.name}</Table.Td>
                  <Table.Td c="dimmed">
                    {receipt.uploadedAt ? fmtDate(receipt.uploadedAt) : '—'}
                  </Table.Td>
                  <Table.Td>
                    <Group gap="xs">
                      <Button size="xs" component={Link} to="/transactions/receipts">
                        Open in Receipts
                      </Button>
                      <Button
                        size="xs"
                        variant="default"
                        component={Link}
                        to="/transactions/review"
                      >
                        Open Review Queue
                      </Button>
                    </Group>
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        )}
      </Card>

      {state.resolvedCount > 0 && (
        <Alert icon={<IconCheck size={16} />} color="green" variant="light">
          {state.resolvedCount} receipt{state.resolvedCount !== 1 ? 's' : ''} already linked.
        </Alert>
      )}
    </Stack>
  );
}
