import React from 'react';
import { Box, Card, Group, SimpleGrid, Skeleton, Text } from '@mantine/core';
import { IconScale, IconTrendingDown, IconTrendingUp } from '@tabler/icons-react';
import { COLORS } from '../../designTokens.js';
import { fmtCurrency } from '../../utils/formatters.js';

function TrendBadge({ changePct, invert }) {
  if (changePct === null || !Number.isFinite(changePct)) {
    return null;
  }
  const isUp = changePct >= 0;
  // "Good" direction depends on the metric: rising income/net is good, rising expenses is bad.
  const isGood = invert ? !isUp : isUp;
  const TrendIcon = isUp ? IconTrendingUp : IconTrendingDown;
  const signalColor = isGood ? COLORS.CREDIT : COLORS.DEBIT;
  return (
    <Group gap={4} wrap="nowrap">
      <TrendIcon size={12} style={{ color: signalColor }} />
      <Text size="xs" fw={600} className="bookie-mono-figure" style={{ color: signalColor }}>
        {isUp ? '+' : ''}
        {changePct.toFixed(1)}%
      </Text>
      <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
        vs last month
      </Text>
    </Group>
  );
}

function Sparkline({ values, strokeColor }) {
  if (!values || values.length < 2) {
    return null;
  }
  const width = 96;
  const height = 26;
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
    <svg width={width} height={height} style={{ display: 'block' }} aria-hidden="true">
      <polyline
        points={points}
        fill="none"
        stroke={strokeColor}
        strokeWidth={1.75}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

function StatCard({
  label,
  value,
  valueColor,
  sparklineColor,
  icon: Icon,
  loading,
  changePct,
  invert = false,
  sparklineValues,
}) {
  return (
    <Card withBorder p="lg" radius="sm">
      <Group justify="space-between" align="flex-start">
        <Box>
          <Group gap={6} mb={10}>
            <Icon size={14} style={{ color: COLORS.TEXT_MUTED }} stroke={1.75} />
            <Text size="xs" fw={600} style={{ color: COLORS.TEXT_MUTED }}>
              {label}
            </Text>
          </Group>
          {loading ? (
            <Skeleton height={28} width={120} />
          ) : (
            <Text
              className="bookie-mono-figure"
              style={{
                fontSize: '1.625rem',
                fontWeight: 600,
                letterSpacing: '-0.02em',
                lineHeight: 1.1,
                color: valueColor,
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
          <Sparkline values={sparklineValues} strokeColor={sparklineColor} />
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
        valueColor={COLORS.CREDIT}
        sparklineColor={COLORS.CREDIT_BAR}
        icon={IconTrendingUp}
        loading={loading}
        changePct={trends.incomeChangePct}
        sparklineValues={trends.incomeSparkline}
      />
      <StatCard
        label="Total Expenses"
        value={fmtCurrency(totalExpensesVal)}
        valueColor={COLORS.DEBIT}
        sparklineColor={COLORS.DEBIT_BAR}
        icon={IconTrendingDown}
        loading={loading}
        changePct={trends.expensesChangePct}
        invert
        sparklineValues={trends.expensesSparkline}
      />
      <StatCard
        label="Net Cashflow"
        value={`${netPositive ? '+' : ''}${fmtCurrency(net)}`}
        valueColor={netPositive ? COLORS.ACCENT_TEXT : COLORS.ATTENTION}
        sparklineColor={netPositive ? COLORS.ACCENT : COLORS.ATTENTION}
        icon={IconScale}
        loading={loading}
        changePct={trends.netChangePct}
        sparklineValues={trends.netSparkline}
      />
    </SimpleGrid>
  );
}
