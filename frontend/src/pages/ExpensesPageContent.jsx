import React from 'react';
import { Box, Button, Card, Group, Stack } from '@mantine/core';
import { LedgerSummary } from '../components/LedgerSummary.jsx';
import { ExpensesFilters } from './ExpensesFilters.jsx';
import { ExpensesForm } from './ExpensesForm.jsx';
import { ExpensesTable } from './ExpensesTable.jsx';
import { IncomesImportDrawer } from './IncomesImportDrawer.jsx';

export function ExpensesPageContent({
  pageActions,
  importForm,
  expenseForm,
  filters,
  table,
  loadError,
  retryLoad,
}) {
  return (
    <Stack gap="md">
      <ExpensesForm expenseForm={expenseForm} />
      {importForm && <IncomesImportDrawer importForm={importForm} />}

      <Card withBorder p={0} style={{ overflow: 'hidden' }}>
        <Box px="md" py="sm">
          <Group justify="space-between" align="center" gap="sm" wrap="wrap">
            <ExpensesFilters filters={filters} />
            <Group gap="xs" wrap="wrap">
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

        {loadError ? (
          <Box p="md" role="alert">
            Could not load expenses. <Button onClick={() => retryLoad()}>Try again</Button>
          </Box>
        ) : (
          <>
            <LedgerSummary
              direction="EXPENSE"
              count={table.expenses.length}
              totalCount={table.totalCount}
              totalAmount={table.totalAmount}
              filtered={filters.hasActiveFilters}
            />

            <ExpensesTable table={table} />
          </>
        )}
      </Card>
    </Stack>
  );
}
