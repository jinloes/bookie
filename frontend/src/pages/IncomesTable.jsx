import React, { useMemo, useState } from 'react';
import { ActionIcon, Group, ScrollArea, Table, Text, Tooltip } from '@mantine/core';
import { IconArrowDown, IconArrowUp, IconPencil, IconTrash } from '@tabler/icons-react';
import { COLORS } from '../designTokens.js';
import { fmtCurrency, fmtDate } from '../utils/formatters.js';

function formatLedgerDate(iso) {
  if (!iso) return '—';
  const formatted = fmtDate(iso);
  return formatted === 'Invalid Date' ? iso : formatted;
}

function sameText(a, b) {
  return Boolean(a && b) && a.trim().toLowerCase() === b.trim().toLowerCase();
}

function SortHeader({ label, column, sortBy, sortDir, onSort, align = 'left' }) {
  const active = sortBy === column;
  return (
    <button
      type="button"
      className="bookie-sort-btn"
      onClick={() => onSort(column)}
      style={{ justifyContent: align === 'right' ? 'flex-end' : 'flex-start', width: '100%' }}
    >
      <span>{label}</span>
      {active &&
        (sortDir === 'asc' ? (
          <IconArrowUp size={13} stroke={2} aria-hidden="true" />
        ) : (
          <IconArrowDown size={13} stroke={2} aria-hidden="true" />
        ))}
    </button>
  );
}

export function IncomesTable({ table }) {
  const [sortBy, setSortBy] = useState(null);
  const [sortDir, setSortDir] = useState('desc');
  const hasFilters = Object.values(table.activeFilters ?? {}).some(Boolean);

  const handleSort = (column) => {
    if (sortBy === column) {
      setSortDir((prev) => (prev === 'desc' ? 'asc' : 'desc'));
    } else {
      setSortBy(column);
      setSortDir(column === 'date' || column === 'amount' ? 'desc' : 'asc');
    }
  };

  const sortedIncomes = useMemo(() => {
    if (!sortBy) return table.incomes;
    const dir = sortDir === 'asc' ? 1 : -1;
    return [...table.incomes].sort((a, b) => {
      if (sortBy === 'amount') {
        return ((Number(a.amount) || 0) - (Number(b.amount) || 0)) * dir;
      }
      if (sortBy === 'date') {
        return (a.date ?? '').localeCompare(b.date ?? '') * dir;
      }
      if (sortBy === 'activity') {
        return (a.activity?.name ?? '').localeCompare(b.activity?.name ?? '') * dir;
      }
      return (a.description ?? '').localeCompare(b.description ?? '') * dir;
    });
  }, [sortBy, sortDir, table.incomes]);

  const ariaSort = (column) =>
    sortBy === column ? (sortDir === 'asc' ? 'ascending' : 'descending') : 'none';

  return (
    <ScrollArea viewportProps={{ tabIndex: 0, role: 'region', 'aria-label': 'Income ledger' }}>
      <Table miw={840}>
        <Table.Thead>
          <Table.Tr>
            <Table.Th w={118} aria-sort={ariaSort('date')}>
              <SortHeader
                label="Date"
                column="date"
                sortBy={sortBy}
                sortDir={sortDir}
                onSort={handleSort}
              />
            </Table.Th>
            <Table.Th aria-sort={ariaSort('description')}>
              <SortHeader
                label="Description"
                column="description"
                sortBy={sortBy}
                sortDir={sortDir}
                onSort={handleSort}
              />
            </Table.Th>
            <Table.Th w={200} aria-sort={ariaSort('activity')}>
              <SortHeader
                label="Activity"
                column="activity"
                sortBy={sortBy}
                sortDir={sortDir}
                onSort={handleSort}
              />
            </Table.Th>
            <Table.Th w={155}>Category</Table.Th>
            <Table.Th w={165}>Source</Table.Th>
            <Table.Th w={132} style={{ textAlign: 'right' }} aria-sort={ariaSort('amount')}>
              <SortHeader
                label="Amount"
                column="amount"
                sortBy={sortBy}
                sortDir={sortDir}
                onSort={handleSort}
                align="right"
              />
            </Table.Th>
            <Table.Th w={76} style={{ textAlign: 'right' }}>
              Actions
            </Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {sortedIncomes.length === 0 ? (
            <Table.Tr>
              <Table.Td colSpan={7}>
                <Text ta="center" py="xl" size="sm" style={{ color: COLORS.TEXT_MUTED }}>
                  {hasFilters
                    ? 'No income records match the current filters'
                    : 'No income records yet. Import a Venmo CSV or bank statement, or add income manually.'}
                </Text>
              </Table.Td>
            </Table.Tr>
          ) : (
            sortedIncomes.map((income) => {
              const propertyName = income.property?.name || income.activity?.property?.name;
              const showProperty = propertyName && !sameText(propertyName, income.activity?.name);
              const showPayerUnderDescription =
                income.payer?.name && !sameText(income.payer.name, income.source);

              return (
                <Table.Tr
                  key={income.id}
                  className="bookie-ledger-row"
                  onClick={(event) => {
                    if (!(
                      event.target instanceof globalThis.Element &&
                      event.target.closest('button, a, input')
                    )) {
                      table.onEdit(income);
                    }
                  }}
                  style={{
                    background: table.highlightId === income.id ? COLORS.ROW_HIGHLIGHT : undefined,
                  }}
                >
                  <Table.Td
                    className="bookie-mono-figure"
                    style={{
                      color: COLORS.TEXT_MUTED,
                      fontSize: '0.8125rem',
                      whiteSpace: 'nowrap',
                    }}
                  >
                    {formatLedgerDate(income.date)}
                  </Table.Td>
                  <Table.Td>
                    <Text
                      size="sm"
                      fw={500}
                      style={{ color: COLORS.TEXT_STRONG, maxWidth: '64ch' }}
                    >
                      {income.description}
                    </Text>
                    {showPayerUnderDescription && (
                      <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                        {income.payer.name}
                      </Text>
                    )}
                  </Table.Td>
                  <Table.Td>
                    <Text size="sm" style={{ color: COLORS.TEXT_STRONG }}>
                      {income.activity?.name || 'Needs classification'}
                    </Text>
                    <Group gap={4} wrap="nowrap">
                      <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                        {income.activity?.owner?.name || '—'}
                      </Text>
                      {showProperty && (
                        <>
                          <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                            ·
                          </Text>
                          <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                            {propertyName}
                          </Text>
                        </>
                      )}
                    </Group>
                  </Table.Td>
                  <Table.Td>
                    <span className="bookie-category-tag">
                      {income.neutralCategory?.label || 'Unclassified'}
                    </span>
                  </Table.Td>
                  <Table.Td style={{ maxWidth: 165 }}>
                    {income.source ? (
                      <Tooltip
                        label={income.source}
                        openDelay={300}
                        disabled={income.source.length < 22}
                      >
                        <Text size="xs" lineClamp={1} style={{ color: COLORS.TEXT_MUTED }}>
                          {income.source}
                        </Text>
                      </Tooltip>
                    ) : (
                      <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                        —
                      </Text>
                    )}
                  </Table.Td>
                  <Table.Td
                    className="bookie-mono-figure"
                    style={{
                      textAlign: 'right',
                      fontWeight: 600,
                      color: COLORS.CREDIT,
                      whiteSpace: 'nowrap',
                    }}
                  >
                    +{fmtCurrency(income.amount)}
                  </Table.Td>
                  <Table.Td style={{ textAlign: 'right' }}>
                    <div className="bookie-row-actions">
                      <ActionIcon
                        variant="subtle"
                        color="gray"
                        size="sm"
                        onClick={() => table.onEdit(income)}
                        aria-label={`Edit income ${income.description}`}
                      >
                        <IconPencil size={15} />
                      </ActionIcon>
                      <ActionIcon
                        variant="subtle"
                        color="gray"
                        size="sm"
                        className="bookie-row-delete"
                        onClick={() => table.onDelete(income.id)}
                        aria-label={`Delete income ${income.description}`}
                      >
                        <IconTrash size={15} />
                      </ActionIcon>
                    </div>
                  </Table.Td>
                </Table.Tr>
              );
            })
          )}
        </Table.Tbody>
      </Table>
    </ScrollArea>
  );
}
