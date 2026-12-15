import React from 'react';
import { Link } from 'react-router-dom';
import { Anchor, Box, Card, Group, Skeleton, Stack, Text } from '@mantine/core';
import { COLORS } from '../../designTokens.js';
import { fmtCurrency, fmtDate } from '../../utils/formatters.js';

function formatLedgerDate(iso) {
  if (!iso) return '—';
  const formatted = fmtDate(iso);
  return formatted === 'Invalid Date' ? iso : formatted;
}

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
    <Card withBorder p="md">
      <Group justify="space-between" mb="sm">
        <Text fw={600} size="sm" style={{ color: COLORS.TEXT_STRONG }}>
          {title}
        </Text>
        <Anchor
          component={Link}
          to={to}
          size="sm"
          aria-label={`View all ${title.replace('Recent ', '').toLowerCase()}`}
          style={{ color: COLORS.ACCENT_TEXT }}
        >
          View all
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
        <Text size="sm" style={{ color: COLORS.TEXT_MUTED }}>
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
              wrap="wrap"
              gap="sm"
              py={8}
              style={{ borderBottom: `1px solid ${COLORS.BORDER_SUBTLE}` }}
            >
              <Box style={{ minWidth: 0 }}>
                <Text size="sm" style={{ color: COLORS.TEXT_STRONG }}>
                  {row.description}
                </Text>
                <Text size="xs" className="bookie-mono-figure" style={{ color: COLORS.TEXT_MUTED }}>
                  {formatLedgerDate(row.date)}
                </Text>
              </Box>
              <Text
                size="sm"
                fw={600}
                className="bookie-mono-figure"
                style={{ color: amountColor, whiteSpace: 'nowrap' }}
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
    <>
      <RecentTransactionsCard
        title="Recent Income"
        to="/transactions/income"
        loading={loading}
        rows={recentIncomes}
        emptyLabel="No income yet."
        emptyLinkLabel="Add income"
        amountColor={COLORS.CREDIT}
        amountPrefix="+"
      />
      <RecentTransactionsCard
        title="Recent Expenses"
        to="/transactions/expenses"
        loading={loading}
        rows={recentExpenses}
        emptyLabel="No expenses yet."
        emptyLinkLabel="Add expense"
        amountColor={COLORS.DEBIT}
        amountPrefix="-"
      />
    </>
  );
}
