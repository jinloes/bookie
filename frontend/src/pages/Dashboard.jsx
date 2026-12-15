import React, { useMemo } from 'react';
import {
  Anchor,
  Alert,
  Button,
  Card,
  Group,
  Select,
  Skeleton,
  Stack,
  Text,
  Title,
} from '@mantine/core';
import { Link } from 'react-router-dom';
import { IconAlertCircle, IconDownload, IconInbox } from '@tabler/icons-react';
import { useQuery } from '@tanstack/react-query';
import {
  getFinancialActivities,
  getCounterparties,
  getProperties,
  getReceiptSettings,
  getTransactions,
  toLedgerRow,
} from '../api/index.js';
import { queryKeys } from '../queryKeys.js';
import { PENDING_STATUS } from '../constants.js';
import { getErrorMessage } from '../utils/errors.js';
import {
  buildCashflowCsvRows,
  buildMonthlyBreakdown,
  computeMonthlyTrends,
  downloadCsv,
  resolveDashboardPeriod,
} from '../utils/dashboardUtils.js';
import { useOutlookStatus } from '../hooks/useOutlookStatus.js';
import { useInboxQuery } from '../hooks/usePendingQueue.js';
import { useCashflowReport } from '../hooks/useReports.js';
import { useSessionState } from '../hooks/useSessionState.js';
import { DashboardBreakdowns } from '../components/dashboard/DashboardBreakdowns.jsx';
import { DashboardRecentLists } from '../components/dashboard/DashboardRecentLists.jsx';
import { DashboardStatCards } from '../components/dashboard/DashboardStatCards.jsx';
import './dashboard.css';

export { buildMonthlyBreakdown };

export default function Dashboard() {
  const now = new Date();
  const currentYear = now.getFullYear();
  const currentMonth = now.getMonth() + 1;
  const [period, setPeriod] = useSessionState('dashboard.period', 'this_year');
  const [ownerId, setOwnerId] = useSessionState('dashboard.ownerId', null);
  const [activityId, setActivityId] = useSessionState('dashboard.activityId', null);
  const { effectivePeriod, rangeFrom, rangeTo, breakdownYear, periodFilenameSlug, periodOptions } =
    useMemo(() => resolveDashboardPeriod(period, currentYear), [currentYear, period]);

  const {
    data: inboxItems = [],
    error: inboxError,
    isLoading: inboxLoading,
    refetch: refreshInbox,
  } = useInboxQuery();
  const {
    data: activities = [],
    isLoading: activitiesLoading,
    error: activitiesError,
    refetch: refreshActivities,
  } = useQuery({
    queryKey: queryKeys.financialActivities,
    queryFn: getFinancialActivities,
  });
  const {
    data: cashflowReport,
    isLoading: reportLoading,
    error: reportError,
    refetch: refreshReport,
  } = useCashflowReport(rangeFrom, rangeTo, { ownerId, activityId });
  const transactionsQueryKey =
    effectivePeriod === 'all'
      ? queryKeys.transactions
      : queryKeys.transactionsByRange(rangeFrom, rangeTo);
  const {
    data: transactions = [],
    isLoading: transactionsLoading,
    error,
    refetch: refreshTransactions,
  } = useQuery({
    queryKey: transactionsQueryKey,
    queryFn: () =>
      effectivePeriod === 'all'
        ? getTransactions()
        : getTransactions({ from: rangeFrom, to: rangeTo }),
  });
  const { data: properties } = useQuery({
    queryKey: queryKeys.properties,
    queryFn: getProperties,
  });
  const { data: payers } = useQuery({
    queryKey: queryKeys.counterparties,
    queryFn: getCounterparties,
  });
  const incomes = useMemo(
    () =>
      transactions
        .filter((transaction) => transaction.direction === 'INCOME')
        .map((transaction) => toLedgerRow(transaction, { properties, counterparties: payers })),
    [payers, properties, transactions]
  );
  const expenses = useMemo(
    () =>
      transactions
        .filter((transaction) => transaction.direction === 'EXPENSE')
        .map((transaction) => toLedgerRow(transaction, { properties, counterparties: payers })),
    [payers, properties, transactions]
  );
  const outlookStatus = useOutlookStatus();
  const { data: receiptSettings } = useQuery({
    queryKey: queryKeys.receiptSettings,
    queryFn: getReceiptSettings,
  });

  const ownerOptions = useMemo(() => {
    const owners = new Map();
    activities.forEach((activity) => {
      if (activity.owner?.id != null) {
        owners.set(String(activity.owner.id), activity.owner.name);
      }
    });
    return [...owners.entries()].map(([value, label]) => ({ value, label }));
  }, [activities]);
  const activityOptions = useMemo(
    () =>
      activities
        .filter((activity) => !ownerId || String(activity.owner?.id) === String(ownerId))
        .map((activity) => ({ value: String(activity.id), label: activity.name })),
    [activities, ownerId]
  );
  const inPeriod = (date) =>
    effectivePeriod === 'all' || (Boolean(date) && date >= rangeFrom && date <= rangeTo);
  const filteredIncomes = useMemo(
    () =>
      incomes.filter(
        (income) =>
          inPeriod(income.date) &&
          (!ownerId || String(income.activity?.owner?.id) === String(ownerId)) &&
          (!activityId || String(income.activity?.id) === String(activityId))
      ),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [activityId, effectivePeriod, incomes, ownerId, rangeFrom, rangeTo]
  );
  const filteredExpenses = useMemo(
    () =>
      expenses.filter(
        (expense) =>
          inPeriod(expense.date) &&
          (!ownerId || String(expense.activity?.owner?.id) === String(ownerId)) &&
          (!activityId || String(expense.activity?.id) === String(activityId))
      ),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [activityId, effectivePeriod, expenses, ownerId, rangeFrom, rangeTo]
  );

  const recentIncomes = [...filteredIncomes]
    .sort((a, b) => (b.date ?? '').localeCompare(a.date ?? ''))
    .slice(0, 5);
  const recentExpenses = [...filteredExpenses]
    .sort((a, b) => (b.date ?? '').localeCompare(a.date ?? ''))
    .slice(0, 5);

  const activityBreakdown = cashflowReport?.activities ?? [];

  const monthlyData = useMemo(
    () =>
      buildMonthlyBreakdown(
        filteredIncomes,
        filteredExpenses,
        breakdownYear,
        currentYear,
        currentMonth
      ),
    [breakdownYear, currentMonth, currentYear, filteredExpenses, filteredIncomes]
  );
  const trends = useMemo(() => computeMonthlyTrends(monthlyData), [monthlyData]);

  const pendingCount = inboxItems.filter((item) => item.state === PENDING_STATUS.READY).length;
  const setupItems = [
    outlookStatus.status === 'disconnected' ? { label: 'Connect Outlook', to: '/settings' } : null,
    receiptSettings && !receiptSettings.folderBase
      ? { label: 'Set receipt folder', to: '/settings' }
      : null,
    properties?.length === 0 ? { label: 'Create a property', to: '/properties' } : null,
    payers?.length === 0 ? { label: 'Add a counterparty', to: '/payers' } : null,
  ].filter(Boolean);

  const handleOwnerChange = (nextOwnerId) => {
    setOwnerId(nextOwnerId);
    const selectedActivity = activities.find(
      (activity) => String(activity.id) === String(activityId)
    );
    if (activityId && nextOwnerId && String(selectedActivity?.owner?.id) !== String(nextOwnerId)) {
      setActivityId(null);
    }
  };

  const exportCashflow = () => {
    downloadCsv(
      `cashflow-${periodFilenameSlug}.csv`,
      buildCashflowCsvRows(activityBreakdown, cashflowReport)
    );
  };

  if (error || reportError || activitiesError) {
    return (
      <Alert icon={<IconAlertCircle size={16} />} color="red" title="Dashboard unavailable">
        {getErrorMessage(error || reportError || activitiesError, 'Could not load dashboard data.')}
        <Button
          display="block"
          mt="sm"
          onClick={() => {
            if (error) refreshTransactions();
            if (reportError) refreshReport();
            if (activitiesError) refreshActivities();
          }}
        >
          Try again
        </Button>
      </Alert>
    );
  }

  return (
    <Stack gap="md" className="cashflow-dashboard">
      <Title order={2}>Dashboard</Title>
      {setupItems.length > 0 && (
        <Alert icon={<IconInbox size={16} />} color="blue" title="Finish setup" variant="light">
          <Stack gap={4}>
            <Text size="sm">Bookie works best after a quick setup pass. Do these next:</Text>
            <Group gap="sm">
              {setupItems.map((item) => (
                <Anchor key={item.label} component={Link} to={item.to} size="sm">
                  {item.label}
                </Anchor>
              ))}
            </Group>
          </Stack>
        </Alert>
      )}

      <Card withBorder p="md">
        <div className="cashflow-filters">
          <Select
            label="Period"
            aria-label="Period"
            data={periodOptions}
            value={effectivePeriod}
            onChange={(value) => setPeriod(value ?? 'this_year')}
            allowDeselect={false}
          />
          <Select
            label="Owner"
            placeholder="All owners"
            data={ownerOptions}
            value={ownerId}
            onChange={handleOwnerChange}
            clearable
            searchable
            disabled={activitiesLoading}
            clearButtonProps={{ 'aria-label': 'Clear owner' }}
          />
          <Select
            label="Activity"
            placeholder="All activities"
            data={activityOptions}
            value={activityId}
            onChange={setActivityId}
            clearable
            searchable
            disabled={activitiesLoading}
            clearButtonProps={{ 'aria-label': 'Clear activity' }}
          />
          <Button
            variant="light"
            leftSection={<IconDownload size={16} />}
            onClick={exportCashflow}
            disabled={!cashflowReport}
          >
            Export cashflow CSV
          </Button>
        </div>
      </Card>

      <div className="cashflow-layout">
        <DashboardStatCards cashflowReport={cashflowReport} loading={reportLoading} />
        <Stack className="cashflow-side" gap="md">
          {inboxLoading ? (
            <Skeleton height={100} />
          ) : inboxError ? (
            <Alert color="red" title="Could not load the Review Queue">
              <Button size="xs" onClick={() => refreshInbox()}>
                Try again
              </Button>
            </Alert>
          ) : (
            pendingCount > 0 && (
              <Card withBorder p="md" className="cashflow-queue">
                <Text size="sm" fw={600}>
                  Review Queue for the whole household
                </Text>
                <Text size="sm" my={6}>
                  {pendingCount} {pendingCount === 1 ? 'item is' : 'items are'} ready to review. Not
                  included in cashflow.
                </Text>
                <Anchor component={Link} to="/transactions/review" size="sm" fw={600}>
                  Open Review Queue
                </Anchor>
              </Card>
            )
          )}
          <DashboardRecentLists
            loading={transactionsLoading}
            recentIncomes={recentIncomes}
            recentExpenses={recentExpenses}
          />
        </Stack>
        <Stack gap="md" className="cashflow-detail">
          {transactionsLoading || reportLoading ? (
            <Skeleton height={280} />
          ) : (
            <DashboardBreakdowns
              breakdownYear={breakdownYear}
              monthlyData={monthlyData}
              maxMonthlyValue={trends.maxMonthlyValue}
              activityBreakdown={activityBreakdown}
              trends={trends}
            />
          )}
        </Stack>
      </div>
    </Stack>
  );
}
