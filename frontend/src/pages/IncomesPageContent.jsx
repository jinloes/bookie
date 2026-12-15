import React from 'react';
import { Box, Button, Card, Group, Stack } from '@mantine/core';
import { LedgerSummary } from '../components/LedgerSummary.jsx';
import { IncomesFilters } from './IncomesFilters.jsx';
import { IncomesForm } from './IncomesForm.jsx';
import { IncomesImportDrawer } from './IncomesImportDrawer.jsx';
import { IncomesTable } from './IncomesTable.jsx';

export function IncomesPageContent({
  pageActions,
  incomeForm,
  importForm,
  filters,
  finalizedTable,
  loadError,
  retryLoad,
}) {
  return (
    <Stack gap="md">
      <IncomesForm incomeForm={incomeForm} />
      <IncomesImportDrawer importForm={importForm} />

      <Card withBorder p={0} style={{ overflow: 'hidden' }}>
        <Box px="md" py="sm">
          <Group justify="space-between" align="center" gap="sm" wrap="wrap">
            <IncomesFilters filters={filters} />
            <Group gap="xs" wrap="wrap">
              <Button size="xs" variant="default" onClick={pageActions.openImportForm}>
                Import statement
              </Button>
              <Button size="xs" onClick={pageActions.openCreateForm}>
                + Add Income
              </Button>
            </Group>
          </Group>
        </Box>

        {loadError ? (
          <Box p="md" role="alert">
            Could not load income. <Button onClick={() => retryLoad()}>Try again</Button>
          </Box>
        ) : (
          <>
            <LedgerSummary
              direction="INCOME"
              count={finalizedTable.incomes.length}
              totalCount={finalizedTable.totalCount}
              totalAmount={finalizedTable.totalAmount}
              filtered={filters.hasActiveFilters}
            />

            <IncomesTable table={finalizedTable} />
          </>
        )}
      </Card>
    </Stack>
  );
}
