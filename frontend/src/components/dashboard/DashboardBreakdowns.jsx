import React from 'react';
import { Box, Card, Group, Table, Text } from '@mantine/core';
import { COLORS } from '../../designTokens.js';
import { fmtCurrency } from '../../utils/formatters.js';
import { MonthlyTrends } from './DashboardStatCards.jsx';

function sameText(a, b) {
  return Boolean(a && b) && a.trim().toLowerCase() === b.trim().toLowerCase();
}

export function DashboardBreakdowns({
  breakdownYear,
  monthlyData,
  maxMonthlyValue,
  activityBreakdown,
  trends,
}) {
  return (
    <>
      <Card withBorder p="md">
        <Text fw={600} size="sm" mb="md" style={{ color: COLORS.TEXT_STRONG }}>
          {breakdownYear} Monthly Breakdown
        </Text>
        {monthlyData.length === 0 ? (
          <Text size="sm" ta="center" py="lg" style={{ color: COLORS.TEXT_MUTED }}>
            Add income or expenses to see the {breakdownYear} monthly breakdown.
          </Text>
        ) : (
          <Box
            className="cashflow-scroll"
            tabIndex={0}
            role="region"
            aria-label="Monthly breakdown"
          >
            <Table>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th w={64}>Month</Table.Th>
                  <Table.Th>Income</Table.Th>
                  <Table.Th>Expenses</Table.Th>
                  <Table.Th style={{ textAlign: 'right' }}>Net</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {monthlyData.map((m) => (
                  <Table.Tr key={m.month}>
                    <Table.Td fw={500} style={{ color: COLORS.TEXT_MUTED }}>
                      {m.label}
                    </Table.Td>
                    <Table.Td>
                      <Group gap="xs" wrap="nowrap">
                        <Box
                          style={{
                            width: 80,
                            flexShrink: 0,
                            height: 8,
                            background: COLORS.SURFACE_SUBTLE,
                            borderRadius: 4,
                          }}
                        >
                          <Box
                            style={{
                              width: `${(m.income / maxMonthlyValue) * 100}%`,
                              minWidth: m.income > 0 ? 3 : 0,
                              height: 8,
                              background: COLORS.CREDIT_BAR,
                              borderRadius: 4,
                            }}
                          />
                        </Box>
                        <Text
                          size="sm"
                          fw={500}
                          className="bookie-mono-figure"
                          style={{ color: COLORS.CREDIT }}
                        >
                          {fmtCurrency(m.income)}
                        </Text>
                      </Group>
                    </Table.Td>
                    <Table.Td>
                      <Group gap="xs" wrap="nowrap">
                        <Box
                          style={{
                            width: 80,
                            flexShrink: 0,
                            height: 8,
                            background: COLORS.SURFACE_SUBTLE,
                            borderRadius: 4,
                          }}
                        >
                          <Box
                            style={{
                              width: `${(m.expenses / maxMonthlyValue) * 100}%`,
                              minWidth: m.expenses > 0 ? 3 : 0,
                              height: 8,
                              background: COLORS.DEBIT_BAR,
                              borderRadius: 4,
                            }}
                          />
                        </Box>
                        <Text
                          size="sm"
                          fw={500}
                          className="bookie-mono-figure"
                          style={{ color: COLORS.DEBIT }}
                        >
                          {fmtCurrency(m.expenses)}
                        </Text>
                      </Group>
                    </Table.Td>
                    <Table.Td
                      fw={600}
                      className="bookie-mono-figure"
                      style={{
                        textAlign: 'right',
                        color: m.net >= 0 ? COLORS.ACCENT_TEXT : COLORS.ATTENTION,
                      }}
                    >
                      {m.net >= 0 ? '+' : ''}
                      {fmtCurrency(m.net)}
                    </Table.Td>
                  </Table.Tr>
                ))}
              </Table.Tbody>
            </Table>
          </Box>
        )}
        <MonthlyTrends months={monthlyData} trends={trends} year={breakdownYear} />
      </Card>

      <Card withBorder p="md">
        <Text fw={600} size="sm" mb="md" style={{ color: COLORS.TEXT_STRONG }}>
          By Financial Activity
        </Text>
        {activityBreakdown.length === 0 ? (
          <Text size="sm" ta="center" py="lg" style={{ color: COLORS.TEXT_MUTED }}>
            Add classified income or expenses to see an activity breakdown here.
          </Text>
        ) : (
          <Box
            className="cashflow-scroll"
            tabIndex={0}
            role="region"
            aria-label="By financial activity"
          >
            <Table>
              <Table.Thead>
                <Table.Tr>
                  <Table.Th>Activity</Table.Th>
                  <Table.Th style={{ textAlign: 'right' }}>Income</Table.Th>
                  <Table.Th style={{ textAlign: 'right' }}>Expenses</Table.Th>
                  <Table.Th style={{ textAlign: 'right' }}>Net</Table.Th>
                </Table.Tr>
              </Table.Thead>
              <Table.Tbody>
                {activityBreakdown.map((row) => {
                  const propertyName = row.activity.property?.name;
                  const showProperty = propertyName && !sameText(propertyName, row.activity.name);
                  return (
                    <Table.Tr key={row.activity.id}>
                      <Table.Td>
                        <Text fw={500} style={{ color: COLORS.TEXT_STRONG }}>
                          {row.activity.name}
                        </Text>
                        <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                          {row.activity.owner?.name ?? 'Household'}
                          {showProperty ? ` · ${propertyName}` : ''}
                        </Text>
                      </Table.Td>
                      <Table.Td
                        fw={500}
                        className="bookie-mono-figure"
                        style={{ textAlign: 'right', color: COLORS.CREDIT }}
                      >
                        {fmtCurrency(row.income)}
                      </Table.Td>
                      <Table.Td
                        fw={500}
                        className="bookie-mono-figure"
                        style={{ textAlign: 'right', color: COLORS.DEBIT }}
                      >
                        {fmtCurrency(row.expenses)}
                      </Table.Td>
                      <Table.Td
                        fw={600}
                        className="bookie-mono-figure"
                        style={{
                          textAlign: 'right',
                          color:
                            Number(row.netCashflow) >= 0 ? COLORS.ACCENT_TEXT : COLORS.ATTENTION,
                        }}
                      >
                        {Number(row.netCashflow) >= 0 ? '+' : ''}
                        {fmtCurrency(row.netCashflow)}
                      </Table.Td>
                    </Table.Tr>
                  );
                })}
              </Table.Tbody>
            </Table>
          </Box>
        )}
      </Card>
    </>
  );
}
