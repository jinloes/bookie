import React from 'react';
import { Box, Group, Text } from '@mantine/core';
import { COLORS } from '../designTokens.js';
import { fmtCurrency } from '../utils/formatters.js';

/** @param {{direction: 'INCOME' | 'EXPENSE', count: number, totalCount?: number, totalAmount: number, filtered: boolean}} props */
export function LedgerSummary({ direction, count, totalCount = count, totalAmount, filtered }) {
  const income = direction === 'INCOME';
  const noun = income ? 'income record' : 'expense';
  return (
    <Box
      className="bookie-ledger-summary"
      role="group"
      aria-label={income ? 'Income summary' : 'Expense summary'}
    >
      <Text size="xs" fw={500} style={{ color: COLORS.TEXT_MUTED }}>
        {filtered
          ? `${count} of ${totalCount} ${noun}s`
          : `${count} ${noun}${count === 1 ? '' : 's'}`}
      </Text>
      {count > 0 && (
        <Group gap={8} align="baseline" wrap="nowrap">
          <Text size="xs" style={{ color: COLORS.TEXT_MUTED }}>
            Total
          </Text>
          <Text
            size="sm"
            fw={600}
            className="bookie-mono-figure"
            style={{ color: income ? COLORS.CREDIT : COLORS.DEBIT }}
          >
            {income ? '+' : '-'}
            {fmtCurrency(totalAmount)}
          </Text>
        </Group>
      )}
    </Box>
  );
}
