import React from 'react';
import { Box, Card, Group, Table, Text } from '@mantine/core';
import { COLORS } from '../../designTokens.js';
import { fmtCurrency } from '../../utils/formatters.js';

export function DashboardBreakdowns({
  breakdownYear,
  monthlyData,
  maxMonthlyValue,
  activityBreakdown,
}) {
  return (
    <>
      <Card withBorder p="lg" radius="md">
        <Text fw={600} size="sm" mb="md">
          {breakdownYear} Monthly Breakdown
        </Text>
        {monthlyData.length === 0 ? (
          <Text size="sm" c="dimmed" ta="center" py="lg">
            Add income or expenses to see the {breakdownYear} monthly breakdown.
          </Text>
        ) : (
          <Table highlightOnHover>
            <Table.Thead>
              <Table.Tr>
                <Table.Th w={50}>Month</Table.Th>
                <Table.Th>Income</Table.Th>
                <Table.Th>Expenses</Table.Th>
                <Table.Th style={{ textAlign: 'right' }}>Net</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {monthlyData.map((m) => (
                <Table.Tr key={m.month}>
                  <Table.Td c="dimmed" fw={500}>
                    {m.label}
                  </Table.Td>
                  <Table.Td>
                    <Group gap="xs" wrap="nowrap">
                      <Box
                        style={{
                          width: 80,
                          flexShrink: 0,
                          height: 10,
                          background: COLORS.SURFACE_SUBTLE,
                          borderRadius: 5,
                        }}
                      >
                        <Box
                          style={{
                            width: `${(m.income / maxMonthlyValue) * 100}%`,
                            minWidth: m.income > 0 ? 3 : 0,
                            height: 10,
                            background: 'var(--mantine-color-green-5)',
                            borderRadius: 5,
                          }}
                        />
                      </Box>
                      <Text
                        size="sm"
                        c="green"
                        fw={500}
                        style={{ fontVariantNumeric: 'tabular-nums' }}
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
                          height: 10,
                          background: COLORS.SURFACE_SUBTLE,
                          borderRadius: 5,
                        }}
                      >
                        <Box
                          style={{
                            width: `${(m.expenses / maxMonthlyValue) * 100}%`,
                            minWidth: m.expenses > 0 ? 3 : 0,
                            height: 10,
                            background: 'var(--mantine-color-red-5)',
                            borderRadius: 5,
                          }}
                        />
                      </Box>
                      <Text
                        size="sm"
                        c="red"
                        fw={500}
                        style={{ fontVariantNumeric: 'tabular-nums' }}
                      >
                        {fmtCurrency(m.expenses)}
                      </Text>
                    </Group>
                  </Table.Td>
                  <Table.Td
                    fw={600}
                    c={m.net >= 0 ? 'violet' : 'orange'}
                    style={{ textAlign: 'right', fontVariantNumeric: 'tabular-nums' }}
                  >
                    {m.net >= 0 ? '+' : ''}
                    {fmtCurrency(m.net)}
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        )}
      </Card>

      <Card withBorder p="lg" radius="md">
        <Text fw={600} size="sm" mb="md">
          By Financial Activity
        </Text>
        {activityBreakdown.length === 0 ? (
          <Text size="sm" c="dimmed" ta="center" py="lg">
            Add classified income or expenses to see an activity breakdown here.
          </Text>
        ) : (
          <Table highlightOnHover>
            <Table.Thead>
              <Table.Tr>
                <Table.Th>Activity</Table.Th>
                <Table.Th style={{ textAlign: 'right' }}>Income</Table.Th>
                <Table.Th style={{ textAlign: 'right' }}>Expenses</Table.Th>
                <Table.Th style={{ textAlign: 'right' }}>Net</Table.Th>
              </Table.Tr>
            </Table.Thead>
            <Table.Tbody>
              {activityBreakdown.map((row) => (
                <Table.Tr key={row.activity.id}>
                  <Table.Td>
                    <Text fw={500}>{row.activity.name}</Text>
                    <Text size="xs" c="dimmed">
                      {row.activity.owner?.name ?? 'Household'}
                      {row.activity.property?.name ? ` · ${row.activity.property.name}` : ''}
                    </Text>
                  </Table.Td>
                  <Table.Td
                    c="green"
                    fw={500}
                    style={{ textAlign: 'right', fontVariantNumeric: 'tabular-nums' }}
                  >
                    {fmtCurrency(row.income)}
                  </Table.Td>
                  <Table.Td
                    c="red"
                    fw={500}
                    style={{ textAlign: 'right', fontVariantNumeric: 'tabular-nums' }}
                  >
                    {fmtCurrency(row.expenses)}
                  </Table.Td>
                  <Table.Td
                    fw={600}
                    c={Number(row.netCashflow) >= 0 ? 'violet' : 'orange'}
                    style={{ textAlign: 'right', fontVariantNumeric: 'tabular-nums' }}
                  >
                    {Number(row.netCashflow) >= 0 ? '+' : ''}
                    {fmtCurrency(row.netCashflow)}
                  </Table.Td>
                </Table.Tr>
              ))}
            </Table.Tbody>
          </Table>
        )}
      </Card>
    </>
  );
}
