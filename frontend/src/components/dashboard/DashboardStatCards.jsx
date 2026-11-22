import React from 'react';
import { Box, Card, Group, SimpleGrid, Skeleton, Text } from '@mantine/core';
import { IconScale, IconTrendingDown, IconTrendingUp } from '@tabler/icons-react';
import { fmtCurrency } from '../../utils/formatters.js';

function TrendBadge({ changePct, invert }) {
  if (changePct === null || !Number.isFinite(changePct)) {
    return null;
  }
  const isUp = changePct >= 0;
  // "Good" direction depends on the metric: rising income/net is good, rising expenses is bad.
  const isGood = invert ? !isUp : isUp;
  const TrendIcon = isUp ? IconTrendingUp : IconTrendingDown;
  return (
    <Group gap={4} wrap="nowrap">
      <TrendIcon
        size={12}
        style={{ color: `var(--mantine-color-${isGood ? 'green' : 'red'}-6)` }}
      />
      <Text size="xs" fw={600} c={isGood ? 'green' : 'red'}>
        {isUp ? '+' : ''}
        {changePct.toFixed(1)}%
      </Text>
      <Text size="xs" c="dimmed">
        vs last month
      </Text>
    </Group>
  );
}

function Sparkline({ values, color }) {
  if (!values || values.length < 2) {
    return null;
  }
  const width = 100;
  const height = 28;
  const min = Math.min(...values);
  const max = Math.max(...values);
  const range = max - min || 1;
  const points = values
    .map((v, idx) => {
      const x = (idx / (values.length - 1)) * width;
      const y = height - ((v - min) / range) * height;
      return `${x},${y}`;
    })
    .join(' ');
  return (
    <svg width={width} height={height} style={{ display: 'block' }}>
      <polyline
        points={points}
        fill="none"
        stroke={`var(--mantine-color-${color}-4)`}
        strokeWidth={2}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function StatCard({
  label,
  value,
  color,
  icon: Icon,
  loading,
  changePct,
  invert = false,
  sparklineValues,
}) {
  return (
    <Card withBorder p="xl" radius="md">
      <Group justify="space-between" align="flex-start">
        <Box>
          <Group gap={6} mb={10}>
            <Icon size={14} style={{ color: `var(--mantine-color-${color}-5)` }} />
            <Text
              style={{
                fontSize: '0.75rem',
                fontWeight: 700,
                textTransform: 'uppercase',
                letterSpacing: '0.06em',
                color: 'var(--mantine-color-dimmed)',
              }}
            >
              {label}
            </Text>
          </Group>
          {loading ? (
            <Skeleton height={30} width={120} />
          ) : (
            <Text
              style={{
                fontSize: '1.875rem',
                fontWeight: 800,
                fontVariantNumeric: 'tabular-nums',
                lineHeight: 1,
                color: `var(--mantine-color-${color}-7)`,
              }}
            >
              {value}
            </Text>
          )}
          <Box mt={8}>
            <TrendBadge changePct={changePct} invert={invert} />
          </Box>
        </Box>
        {!loading && sparklineValues && sparklineValues.length >= 2 && (
          <Sparkline values={sparklineValues} color={color} />
        )}
      </Group>
    </Card>
  );
}

export function DashboardStatCards({ cashflowReport, loading, trends }) {
  const totalIncomeVal = cashflowReport?.totalIncome ?? 0;
  const totalExpensesVal = cashflowReport?.totalExpenses ?? 0;
  const net = Number(cashflowReport?.netCashflow ?? 0).toFixed(2);
  const netPositive = Number(net) >= 0;

  return (
    <SimpleGrid cols={{ base: 1, md: 3 }}>
      <StatCard
        label="Total Income"
        value={fmtCurrency(totalIncomeVal)}
        color="green"
        icon={IconTrendingUp}
        loading={loading}
        changePct={trends.incomeChangePct}
        sparklineValues={trends.incomeSparkline}
      />
      <StatCard
        label="Total Expenses"
        value={fmtCurrency(totalExpensesVal)}
        color="red"
        icon={IconTrendingDown}
        loading={loading}
        changePct={trends.expensesChangePct}
        invert
        sparklineValues={trends.expensesSparkline}
      />
      <StatCard
        label="Net Cashflow"
        value={`${netPositive ? '+' : ''}${fmtCurrency(net)}`}
        color={netPositive ? 'violet' : 'orange'}
        icon={IconScale}
        loading={loading}
        changePct={trends.netChangePct}
        sparklineValues={trends.netSparkline}
      />
    </SimpleGrid>
  );
}
