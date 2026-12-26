import React, { useMemo, useState } from 'react';
import {
  Alert,
  Badge,
  Button,
  Card,
  Group,
  List,
  SegmentedControl,
  Select,
  SimpleGrid,
  Stack,
  Table,
  Text,
  Title,
} from '@mantine/core';
import { IconAlertCircle, IconDownload } from '@tabler/icons-react';
import { useQuery } from '@tanstack/react-query';
import { getFinancialActivities } from '../api/index.js';
import { useTaxSummaryReport } from '../hooks/useReports.js';
import { fmtCurrency } from '../utils/formatters.js';
import { getErrorMessage } from '../utils/errors.js';
import { SummaryPageSkeleton } from '../components/PageLoadingSkeleton.jsx';
import { queryKeys } from '../queryKeys.js';

const PROFILE_META = {
  SCHEDULE_E: {
    label: 'Schedule E',
    subtitle: 'Schedule E rental activity summary calculated by the server.',
    incomeCard: 'Rental Income',
    expenseCard: 'Schedule E Expenses',
    netCard: 'Net Rental Income',
    activityPlaceholder: 'All rental activities',
    emptyActivities: 'No Schedule E rental activities are configured.',
    csvSlug: 'schedule-e',
    csvTitle: 'Schedule E',
  },
  SCHEDULE_C: {
    label: 'Schedule C',
    subtitle: 'Schedule C self-employment income and expense summary calculated by the server.',
    incomeCard: 'Gross Business Income',
    expenseCard: 'Schedule C Expenses',
    netCard: 'Net Business Profit / Loss',
    activityPlaceholder: 'All Schedule C activities',
    emptyActivities: 'No Schedule C self-employment activities are configured.',
    csvSlug: 'schedule-c',
    csvTitle: 'Schedule C',
  },
  W2: {
    label: 'W-2 Employment',
    subtitle: 'W-2 employment income, reimbursements, and educator/work expenses.',
    incomeCard: 'W-2 & Reimbursed Income',
    expenseCard: 'Employment Expenses',
    netCard: 'Net Employment Cashflow',
    activityPlaceholder: 'All W-2 activities',
    emptyActivities: 'No W-2 employment activities are configured.',
    csvSlug: 'w2',
    csvTitle: 'W-2 Employment',
  },
};

function downloadCsv(filename, rows) {
  const csv = rows
    .map((row) => row.map((cell) => `"${String(cell ?? '').replace(/"/g, '""')}"`).join(','))
    .join('\n');
  const blob = new Blob([csv], { type: 'text/csv' });
  const url = URL.createObjectURL(blob);
  const anchor = document.createElement('a');
  anchor.href = url;
  anchor.download = filename;
  anchor.click();
  URL.revokeObjectURL(url);
}

export default function TaxReport() {
  const currentYear = new Date().getFullYear();
  const [profile, setProfile] = useState('SCHEDULE_E');
  const [selectedYear, setSelectedYear] = useState(String(currentYear));
  const [ownerId, setOwnerId] = useState(null);
  const [activityId, setActivityId] = useState(null);
  const meta = PROFILE_META[profile] ?? PROFILE_META.SCHEDULE_E;
  const {
    data: financialActivities = [],
    isLoading: activitiesLoading,
    error: activitiesError,
  } = useQuery({
    queryKey: queryKeys.financialActivities,
    queryFn: getFinancialActivities,
  });
  const {
    data: report,
    isLoading,
    error: reportError,
  } = useTaxSummaryReport(profile, selectedYear, { ownerId, activityId });
  const yearOptions = useMemo(
    () =>
      Array.from({ length: 8 }, (_, offset) => String(currentYear - offset)).map((year) => ({
        value: year,
        label: year,
      })),
    [currentYear]
  );
  const ownerOptions = useMemo(() => {
    const owners = new Map();
    financialActivities.forEach((activity) => {
      if (activity.owner?.id != null) {
        owners.set(String(activity.owner.id), activity.owner.name);
      }
    });
    return [...owners.entries()].map(([value, label]) => ({ value, label }));
  }, [financialActivities]);
  const activityOptions = useMemo(
    () =>
      financialActivities
        .filter(
          (activity) =>
            activity.taxTreatment === profile &&
            (!ownerId || String(activity.owner?.id) === String(ownerId))
        )
        .map((activity) => ({ value: String(activity.id), label: activity.name })),
    [financialActivities, ownerId, profile]
  );

  if (reportError || activitiesError) {
    return (
      <Alert icon={<IconAlertCircle size={16} />} color="red" title="Error">
        {getErrorMessage(reportError || activitiesError, 'Could not load the tax report.')}
      </Alert>
    );
  }

  if (isLoading || activitiesLoading || !report) {
    return <SummaryPageSkeleton metricCount={3} cardCount={2} rowCount={5} />;
  }

  const activities = report.activities ?? [];
  const totalIncome = report.totalIncome ?? 0;
  const totalExpenses = report.totalExpenses ?? 0;
  const netIncome = report.netIncome ?? 0;
  const noData = Number(totalIncome) === 0 && Number(totalExpenses) === 0;
  const leftOut = activities.flatMap((row) =>
    (row.leftOutCategories ?? []).map((category) => ({ activity: row.activity, ...category }))
  );

  const handleProfileChange = (nextProfile) => {
    setProfile(nextProfile);
    const selectedActivity = financialActivities.find(
      (activity) => String(activity.id) === String(activityId)
    );
    if (activityId && selectedActivity?.taxTreatment !== nextProfile) {
      setActivityId(null);
    }
  };
  const handleOwnerChange = (nextOwnerId) => {
    setOwnerId(nextOwnerId);
    const selectedActivity = financialActivities.find(
      (activity) => String(activity.id) === String(activityId)
    );
    if (activityId && nextOwnerId && String(selectedActivity?.owner?.id) !== String(nextOwnerId)) {
      setActivityId(null);
    }
  };

  const handleExportCsv = () => {
    const rows = [
      [`Bookie ${meta.csvTitle} Report — ${selectedYear}`],
      [],
      ['Activity', 'Owner', 'Property', 'Income', 'Expenses', 'Net'],
      ...activities.map((row) => [
        row.activity.name,
        row.activity.owner?.name ?? '',
        row.activity.property?.name ?? '',
        Number(row.totalIncome).toFixed(2),
        Number(row.totalExpenses).toFixed(2),
        Number(row.netIncome).toFixed(2),
      ]),
      [
        'TOTAL',
        '',
        '',
        Number(totalIncome).toFixed(2),
        Number(totalExpenses).toFixed(2),
        Number(netIncome).toFixed(2),
      ],
      [],
      ['Activity', 'Direction', 'Report Line', 'Category', 'Amount'],
      ...activities.flatMap((row) => [
        ...(row.incomeCategories ?? []).map((category) => [
          row.activity.name,
          'INCOME',
          category.category.taxLine ?? '',
          category.category.label,
          Number(category.total).toFixed(2),
        ]),
        ...(row.expenseCategories ?? []).map((category) => [
          row.activity.name,
          'EXPENSE',
          category.category.taxLine ?? '',
          category.category.label,
          Number(category.total).toFixed(2),
        ]),
      ]),
      ...(leftOut.length > 0
        ? [
            [],
            [`Not included: categories that are not on ${meta.csvTitle}`],
            ...leftOut.map(({ activity, category, total }) => [
              activity.name,
              category.direction,
              '',
              category.label,
              Number(total).toFixed(2),
            ]),
          ]
        : []),
    ];
    downloadCsv(`bookie-${meta.csvSlug}-${selectedYear}.csv`, rows);
  };

  return (
    <Stack gap="lg">
      <Group justify="space-between" align="flex-start" wrap="wrap">
        <div>
          <Title order={2}>Tax Report</Title>
          <Text size="sm" c="dimmed">
            {meta.subtitle}
          </Text>
        </div>
        <SegmentedControl
          aria-label="Tax report profile"
          value={profile}
          onChange={handleProfileChange}
          data={[
            { value: 'SCHEDULE_E', label: 'Schedule E' },
            { value: 'SCHEDULE_C', label: 'Schedule C' },
            { value: 'W2', label: 'W-2 Employment' },
          ]}
        />
      </Group>

      <Group justify="flex-end" wrap="wrap">
        <Select
          aria-label="Year"
          value={selectedYear}
          onChange={(value) => setSelectedYear(value ?? String(currentYear))}
          data={yearOptions}
          size="sm"
          style={{ width: 100 }}
        />
        <Select
          aria-label="Owner"
          placeholder="All owners"
          data={ownerOptions}
          value={ownerId}
          onChange={handleOwnerChange}
          clearable
          searchable
          style={{ width: 160 }}
        />
        <Select
          aria-label="Activity"
          placeholder={meta.activityPlaceholder}
          data={activityOptions}
          value={activityId}
          onChange={setActivityId}
          clearable
          searchable
          style={{ width: 220 }}
        />
        <Button
          leftSection={<IconDownload size={16} />}
          variant="default"
          disabled={noData}
          onClick={handleExportCsv}
        >
          Export CSV
        </Button>
      </Group>

      {leftOut.length > 0 && (
        <Alert
          icon={<IconAlertCircle size={16} />}
          color="orange"
          title="Some transactions are not in these totals"
        >
          <Text size="sm">
            Their categories are not on {meta.label}, usually because the activity&apos;s tax
            treatment changed. To include them, edit those transactions and choose a {meta.label}{' '}
            category.
          </Text>
          <List size="sm" mt="xs">
            {leftOut.map(({ activity, category, total }) => (
              <List.Item key={`${activity.id}-${category.id}`}>
                {activity.name}: {category.label} ({category.direction === 'INCOME' ? '+' : '−'}
                {fmtCurrency(total)})
              </List.Item>
            ))}
          </List>
        </Alert>
      )}

      <SimpleGrid cols={{ base: 1, sm: 3 }}>
        <Card withBorder>
          <Text size="xs" c="dimmed" fw={600} tt="uppercase">
            {meta.incomeCard}
          </Text>
          <Text size="xl" fw={600} className="bookie-mono-figure" c="var(--bookie-credit)">
            {fmtCurrency(totalIncome)}
          </Text>
        </Card>
        <Card withBorder>
          <Text size="xs" c="dimmed" fw={600} tt="uppercase">
            {meta.expenseCard}
          </Text>
          <Text size="xl" fw={600} className="bookie-mono-figure" c="var(--bookie-debit)">
            {fmtCurrency(totalExpenses)}
          </Text>
        </Card>
        <Card withBorder>
          <Text size="xs" c="dimmed" fw={600} tt="uppercase">
            {meta.netCard}
          </Text>
          <Text
            size="xl"
            fw={600}
            className="bookie-mono-figure"
            c={Number(netIncome) >= 0 ? 'var(--bookie-accent-text)' : 'var(--bookie-attention)'}
          >
            {fmtCurrency(netIncome)}
          </Text>
        </Card>
      </SimpleGrid>

      {activities.length === 0 ? (
        <Text ta="center" c="dimmed" py="xl">
          {meta.emptyActivities}
        </Text>
      ) : (
        activities.map((row) => {
          const incomeRows = row.incomeCategories ?? [];
          const expenseRows = row.expenseCategories ?? [];
          return (
            <Card withBorder p={0} key={row.activity.id}>
              <Group p="md" justify="space-between">
                <div>
                  <Text fw={700}>{row.activity.name}</Text>
                  <Text size="xs" c="dimmed">
                    {row.activity.property?.name ? `${row.activity.property.name} - ` : ''}
                    {row.activity.owner?.name ?? 'Household'}
                  </Text>
                </div>
                <Group gap="lg">
                  <Text size="sm" className="bookie-mono-figure" c="var(--bookie-credit)">
                    Income {fmtCurrency(row.totalIncome)}
                  </Text>
                  <Text size="sm" className="bookie-mono-figure" c="var(--bookie-debit)">
                    Expenses {fmtCurrency(row.totalExpenses)}
                  </Text>
                  <Text
                    size="sm"
                    fw={600}
                    className="bookie-mono-figure"
                    c={
                      Number(row.netIncome) >= 0
                        ? 'var(--bookie-accent-text)'
                        : 'var(--bookie-attention)'
                    }
                  >
                    Net {fmtCurrency(row.netIncome)}
                  </Text>
                </Group>
              </Group>
              <Table>
                <Table.Thead>
                  <Table.Tr>
                    <Table.Th w={160}>Line</Table.Th>
                    <Table.Th w={110}>Type</Table.Th>
                    <Table.Th>Category</Table.Th>
                    <Table.Th style={{ textAlign: 'right' }}>Amount</Table.Th>
                  </Table.Tr>
                </Table.Thead>
                <Table.Tbody>
                  {incomeRows.length === 0 && expenseRows.length === 0 ? (
                    <Table.Tr>
                      <Table.Td colSpan={4}>
                        <Text size="sm" c="dimmed" ta="center" py="md">
                          No mapped {meta.label} transactions in {selectedYear}
                        </Text>
                      </Table.Td>
                    </Table.Tr>
                  ) : (
                    <>
                      {incomeRows.map((category) => (
                        <Table.Tr key={`inc-${category.category.id}`}>
                          <Table.Td>
                            <Badge variant="outline" color="gray">
                              {category.category.taxLine ?? '-'}
                            </Badge>
                          </Table.Td>
                          <Table.Td>
                            <Badge variant="light" color="green" size="xs">
                              Income
                            </Badge>
                          </Table.Td>
                          <Table.Td>{category.category.label}</Table.Td>
                          <Table.Td
                            className="bookie-mono-figure"
                            c="var(--bookie-credit)"
                            style={{ textAlign: 'right' }}
                          >
                            {fmtCurrency(category.total)}
                          </Table.Td>
                        </Table.Tr>
                      ))}
                      {expenseRows.map((category) => (
                        <Table.Tr key={`exp-${category.category.id}`}>
                          <Table.Td>
                            <Badge variant="outline" color="gray">
                              {category.category.taxLine ?? '-'}
                            </Badge>
                          </Table.Td>
                          <Table.Td>
                            <Badge variant="light" color="red" size="xs">
                              Expense
                            </Badge>
                          </Table.Td>
                          <Table.Td>{category.category.label}</Table.Td>
                          <Table.Td
                            className="bookie-mono-figure"
                            c="var(--bookie-debit)"
                            style={{ textAlign: 'right' }}
                          >
                            {fmtCurrency(category.total)}
                          </Table.Td>
                        </Table.Tr>
                      ))}
                    </>
                  )}
                </Table.Tbody>
              </Table>
            </Card>
          );
        })
      )}

      <Text size="xs" c="dimmed">
        Tax report line mappings are classification metadata, not filing advice. Consult a tax
        professional before filing.
      </Text>
    </Stack>
  );
}
