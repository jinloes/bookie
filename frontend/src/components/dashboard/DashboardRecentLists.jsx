import React from 'react';
import { Link } from 'react-router-dom';
import { Anchor, Box, Card, Group, SimpleGrid, Skeleton, Stack, Text } from '@mantine/core';
import { COLORS } from '../../designTokens.js';
import { fmtCurrency } from '../../utils/formatters.js';

function RecentTransactionsCard({
  title,
  to,
  loading,
  rows,
  emptyLabel,
  emptyLinkLabel,
  amountColor,
  amountPrefix,
}) {
  return (
    <Card withBorder p="lg" radius="md">
      <Group justify="space-between" mb="md">
        <Text fw={600} size="sm">
          {title}
        </Text>
        <Anchor component={Link} to={to} size="xs" c="dimmed">
          View all →
        </Anchor>
      </Group>
      {loading ? (
        <Stack gap={8}>
          {[1, 2, 3].map((n) => (
            <Group
              key={n}
              justify="space-between"
              py={8}
              style={{ borderBottom: `1px solid ${COLORS.BORDER_SUBTLE}` }}
            >
              <Box style={{ flex: 1 }}>
                <Skeleton height={14} width="60%" mb={4} />
                <Skeleton height={11} width="30%" />
              </Box>
              <Skeleton height={14} width={60} />
            </Group>
          ))}
        </Stack>
      ) : rows.length === 0 ? (
        <Text size="sm" c="dimmed">
          {emptyLabel}{' '}
          <Anchor component={Link} to={to} size="sm">
            {emptyLinkLabel}
          </Anchor>
        </Text>
      ) : (
        <Stack gap={0}>
          {rows.map((row) => (
            <Group
              key={row.id}
              justify="space-between"
              py={8}
              style={{ borderBottom: `1px solid ${COLORS.BORDER_SUBTLE}` }}
            >
              <Box>
                <Text size="sm">{row.description}</Text>
                <Text size="xs" c="dimmed">
                  {row.date}
                </Text>
              </Box>
              <Text
                size="sm"
                fw={600}
                c={amountColor}
                style={{ fontVariantNumeric: 'tabular-nums' }}
              >
                {amountPrefix}
                {fmtCurrency(row.amount)}
              </Text>
            </Group>
          ))}
        </Stack>
      )}
    </Card>
  );
}

export function DashboardRecentLists({ loading, recentIncomes, recentExpenses }) {
  return (
    <SimpleGrid cols={{ base: 1, md: 2 }}>
      <RecentTransactionsCard
        title="Recent Income"
        to="/transactions/income"
        loading={loading}
        rows={recentIncomes}
        emptyLabel="No income yet."
        emptyLinkLabel="Add income →"
        amountColor="green"
        amountPrefix="+"
      />
      <RecentTransactionsCard
        title="Recent Expenses"
        to="/transactions/expenses"
        loading={loading}
        rows={recentExpenses}
        emptyLabel="No expenses yet."
        emptyLinkLabel="Add expense →"
        amountColor="red"
        amountPrefix="-"
      />
    </SimpleGrid>
  );
}
