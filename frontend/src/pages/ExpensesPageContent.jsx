import React from 'react';
import { Box, Button, Card, Group, Stack, Text } from '@mantine/core';
import { COLORS } from '../designTokens.js';
import { fmtCurrency } from '../utils/formatters.js';
import { ExpensesFilters } from './ExpensesFilters.jsx';
import { ExpensesForm } from './ExpensesForm.jsx';
import { ExpensesTable } from './ExpensesTable.jsx';
import { IncomesImportDrawer } from './IncomesImportDrawer.jsx';

export function ExpensesPageContent({ pageActions, importForm, expenseForm, filters, table }) {
  const count = table.expenses.length;
  const totalCount = table.totalCount ?? count;
  const totalAmount = table.totalAmount ?? 0;

  return (
    <Stack gap="md">
      <ExpensesForm expenseForm={expenseForm} />
      {importForm && <IncomesImportDrawer importForm={importForm} />}

      <Card withBorder p={0} style={{ overflow: 'hidden' }}>
        <Box px="md" py="sm">
          <Group justify="space-between" align="center" gap="sm" wrap="wrap">
            <ExpensesFilters filters={filters} />
            <Group gap="xs" wrap="nowrap">
              {pageActions.openImportForm && (
                <Button size="xs" variant="default" onClick={pageActions.openImportForm}>
                  Import statement
                </Button>
              )}
              <Button size="xs" onClick={pageActions.openCreateForm}>
                + Add Expense
              </Button>
            </Group>
          </Group>
        </Box>

        <Box className="bookie-ledger-summary">
          <Text size="xs" fw={500} style={{ color: COLORS.TEXT_MUTED }}>
            {filters.hasActiveFilters
              ? `${count} of ${totalCount} expenses`
              : `${count} expense${count === 1 ? '' : 's'}`}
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
                style={{ color: COLORS.DEBIT }}
              >
                -{fmtCurrency(totalAmount)}
              </Text>
            </Group>
          )}
        </Box>

        <ExpensesTable table={table} />
      </Card>
    </Stack>
  );
}
