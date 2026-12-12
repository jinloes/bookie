import React from 'react';
import { Box, Button, Card, Group, Stack, Text } from '@mantine/core';
import { COLORS } from '../designTokens.js';
import { fmtCurrency } from '../utils/formatters.js';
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
}) {
  const count = finalizedTable.incomes.length;
  const totalCount = finalizedTable.totalCount ?? count;
  const totalAmount = finalizedTable.totalAmount ?? 0;

  return (
    <Stack gap="md">
      <IncomesForm incomeForm={incomeForm} />
      <IncomesImportDrawer importForm={importForm} />

      <Card withBorder p={0} style={{ overflow: 'hidden' }}>
        <Box px="md" py="sm">
          <Group justify="space-between" align="center" gap="sm" wrap="wrap">
            <IncomesFilters filters={filters} />
            <Group gap="xs" wrap="nowrap">
              <Button size="xs" variant="default" onClick={pageActions.openImportForm}>
                Import statement
              </Button>
              <Button size="xs" onClick={pageActions.openCreateForm}>
                + Add Income
              </Button>
            </Group>
          </Group>
        </Box>

        <Box className="bookie-ledger-summary">
          <Text size="xs" fw={500} style={{ color: COLORS.TEXT_MUTED }}>
            {filters.hasActiveFilters
              ? `${count} of ${totalCount} income records`
              : `${count} income record${count === 1 ? '' : 's'}`}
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
                style={{ color: COLORS.CREDIT }}
              >
                +{fmtCurrency(totalAmount)}
              </Text>
            </Group>
          )}
        </Box>

        <IncomesTable table={finalizedTable} />
      </Card>
    </Stack>
  );
}
