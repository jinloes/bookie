import React from 'react';
import { Card, Skeleton, Text } from '@mantine/core';
import { COLORS } from '../../designTokens.js';
import { fmtCurrency } from '../../utils/formatters.js';

export function DashboardStatCards({ cashflowReport, loading }) {
  const net = cashflowReport?.netCashflow ?? 0;
  const totals = [
    { label: 'Total Income', value: cashflowReport?.totalIncome, color: COLORS.CREDIT },
    { label: 'Total Expenses', value: cashflowReport?.totalExpenses, color: COLORS.DEBIT },
    {
      label: 'Net Cashflow',
      value: net,
      prefix: net >= 0 ? '+' : '',
      color: net >= 0 ? COLORS.ACCENT_TEXT : COLORS.ATTENTION,
    },
  ];
  return (
    <Card withBorder p="md" className="cashflow-totals">
      <Text fw={600} size="sm">
        Saved cashflow
      </Text>
      <dl>
        {totals.map(({ label, value, color, prefix = '' }) => (
          <div key={label}>
            <dt>{label}</dt>
            <dd className="bookie-mono-figure" style={{ color }}>
              {loading ? <Skeleton h={28} w={120} /> : `${prefix}${fmtCurrency(value ?? 0)}`}
            </dd>
          </div>
        ))}
      </dl>
    </Card>
  );
}

function Sparkline({ values, color }) {
  const min = Math.min(...values);
  const range = Math.max(...values) - min || 1;
  const points = values
    .map((v, i) => `${2 + (i * 92) / (values.length - 1)},${24 - ((v - min) * 22) / range}`)
    .join(' ');
  return (
    <svg width="96" height="26" aria-hidden="true">
      <polyline
        points={points}
        fill="none"
        stroke={color}
        strokeWidth={1.75}
        strokeLinecap="round"
        strokeLinejoin="round"
      />
    </svg>
  );
}

export function MonthlyTrends({ months, trends, year }) {
  if (months.length < 2) return null;
  return (
    <div className="cashflow-trends">
      <Text size="sm" fw={600}>
        {months.at(-1).label} vs {months.at(-2).label} {year}
      </Text>
      {[
        ['Income', trends.incomeSparkline, trends.incomeChangePct, COLORS.CREDIT_BAR],
        ['Expenses', trends.expensesSparkline, trends.expensesChangePct, COLORS.DEBIT_BAR],
        ['Net', trends.netSparkline, trends.netChangePct, COLORS.ACCENT],
      ].map(([label, values, change, color]) => (
        <div key={label}>
          <span>{label}</span>
          <Sparkline values={values} color={color} />
          {Number.isFinite(change) && (
            <span
              className="bookie-mono-figure"
              style={{
                color: (label === 'Expenses' ? change < 0 : change >= 0)
                  ? COLORS.CREDIT
                  : COLORS.DEBIT,
              }}
            >
              {change >= 0 ? '+' : ''}
              {change.toFixed(1)}%
            </span>
          )}
        </div>
      ))}
    </div>
  );
}
