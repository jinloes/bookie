import React, { useMemo, useState } from 'react';
import { ActionIcon, Group, ScrollArea, Table, Text, ThemeIcon, Tooltip } from '@mantine/core';
import {
  IconArrowDown,
  IconArrowUp,
  IconBrandOffice,
  IconPencil,
  IconPencilMinus,
  IconReceipt,
  IconTrash,
} from '@tabler/icons-react';
import { EXPENSE_SOURCE } from '../constants.js';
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

export function ExpensesTable({ table }) {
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

  const sortedExpenses = useMemo(() => {
    if (!sortBy) return table.expenses;
    const dir = sortDir === 'asc' ? 1 : -1;
    return [...table.expenses].sort((a, b) => {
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
  }, [sortBy, sortDir, table.expenses]);

  const ariaSort = (column) =>
    sortBy === column ? (sortDir === 'asc' ? 'ascending' : 'descending') : 'none';

  return (
    <ScrollArea viewportProps={{ tabIndex: 0, role: 'region', 'aria-label': 'Expenses ledger' }}>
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
            <Table.Th w={165}>Category</Table.Th>
            <Table.Th w={72} style={{ textAlign: 'center' }}>
              Source
            </Table.Th>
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
          {sortedExpenses.length === 0 ? (
            <Table.Tr>
              <Table.Td colSpan={7}>
                <Text ta="center" py="xl" size="sm" style={{ color: COLORS.TEXT_MUTED }}>
                  {hasFilters ? 'No expenses match the current filters' : 'No expense records yet'}
                </Text>
              </Table.Td>
            </Table.Tr>
          ) : (
            sortedExpenses.map((expense) => {
              const propertyName = expense.property?.name || expense.activity?.property?.name;
              const showProperty = propertyName && !sameText(propertyName, expense.activity?.name);
              return (
                <Table.Tr
                  key={expense.id}
                  className="bookie-ledger-row"
                  onClick={(event) => {
                    if (!(
                      event.target instanceof globalThis.Element &&
                      event.target.closest('button, a, input')
                    )) {
                      table.onEdit(expense);
                    }
                  }}
                  style={{
                    background: table.highlightId === expense.id ? COLORS.ROW_HIGHLIGHT : undefined,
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
                    {formatLedgerDate(expense.date)}
                  </Table.Td>
                  <Table.Td>
                    <Text
                      size="sm"
                      fw={500}
                      style={{ color: COLORS.TEXT_STRONG, maxWidth: '64ch' }}
                    >
                      {expense.description}
                    </Text>
                    {expense.payer?.name && (
                      <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                        {expense.payer.name}
                      </Text>
                    )}
                  </Table.Td>
                  <Table.Td>
                    <Text size="sm" style={{ color: COLORS.TEXT_STRONG }}>
                      {expense.activity?.name || 'Needs classification'}
                    </Text>
                    <Group gap={4} wrap="nowrap">
                      <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
                        {expense.activity?.owner?.name || '—'}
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
                      {expense.neutralCategory?.label || expense.category}
                    </span>
                  </Table.Td>
                  <Table.Td style={{ textAlign: 'center' }}>
                    {expense.sourceType === EXPENSE_SOURCE.OUTLOOK_EMAIL ? (
                      <Tooltip label="Outlook Email">
                        <ThemeIcon variant="subtle" color="gray" size="sm">
                          <IconBrandOffice size={16} />
                        </ThemeIcon>
                      </Tooltip>
                    ) : expense.sourceType === EXPENSE_SOURCE.MANUAL ? (
                      <Tooltip label="Manual">
                        <ThemeIcon variant="subtle" color="gray" size="sm">
                          <IconPencilMinus size={16} />
                        </ThemeIcon>
                      </Tooltip>
                    ) : expense.sourceType === EXPENSE_SOURCE.RECEIPT ? (
                      <Tooltip
                        label={
                          expense.receiptFileName
                            ? `Receipt: ${expense.receiptFileName}`
                            : 'Receipt'
                        }
                      >
                        <ThemeIcon variant="subtle" color="pine" size="sm">
                          <IconReceipt size={16} />
                        </ThemeIcon>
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
                      color: COLORS.DEBIT,
                      whiteSpace: 'nowrap',
                    }}
                  >
                    -{fmtCurrency(expense.amount)}
                  </Table.Td>
                  <Table.Td style={{ textAlign: 'right' }}>
                    <div className="bookie-row-actions">
                      <ActionIcon
                        variant="subtle"
                        color="gray"
                        size="sm"
                        onClick={() => table.onEdit(expense)}
                        aria-label={`Edit expense ${expense.description}`}
                      >
                        <IconPencil size={15} />
                      </ActionIcon>
                      <ActionIcon
                        variant="subtle"
                        color="gray"
                        size="sm"
                        className="bookie-row-delete"
                        onClick={() => table.onDelete(expense.id)}
                        aria-label={`Delete expense ${expense.description}`}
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
