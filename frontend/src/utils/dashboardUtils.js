import { sumByKey } from './formatters.js';

export function formatCsvContent(rows) {
  const escape = (value) => `"${String(value ?? '').replaceAll('"', '""')}"`;
  return rows.map((row) => row.map(escape).join(',')).join('\n');
}

export function downloadCsv(filename, rows) {
  const csv = formatCsvContent(rows);
  const url = URL.createObjectURL(new Blob([csv], { type: 'text/csv;charset=utf-8' }));
  const link = document.createElement('a');
  link.href = url;
  link.download = filename;
  link.click();
  URL.revokeObjectURL(url);
}

export function buildMonthlyBreakdown(incomes, expenses, breakdownYear, currentYear, currentMonth) {
  const yearPrefix = `${breakdownYear}-`;
  const monthKey = (row) => (row.date?.startsWith(yearPrefix) ? row.date.slice(0, 7) : null);
  const incomeByMonth = sumByKey(incomes, monthKey, (i) => i.amount);
  const expensesByMonth = sumByKey(expenses, monthKey, (e) => e.amount);
  const activeMonths = [...new Set([...incomeByMonth.keys(), ...expensesByMonth.keys()])];
  if (activeMonths.length === 0) {
    return [];
  }
  const maxDataMonth = activeMonths.reduce(
    (max, key) => Math.max(max, Number(key.slice(5, 7)) || 0),
    1
  );
  const endMonth =
    breakdownYear < currentYear ? 12 : Math.min(12, Math.max(currentMonth, maxDataMonth));

  return Array.from({ length: endMonth }, (_, index) => {
    const monthNumber = index + 1;
    const month = `${breakdownYear}-${String(monthNumber).padStart(2, '0')}`;
    const income = incomeByMonth.get(month) ?? 0;
    const expensesAmt = expensesByMonth.get(month) ?? 0;
    return {
      month,
      income,
      expenses: expensesAmt,
      net: income - expensesAmt,
      // Construct a local Date so US/western time zones never shift YYYY-MM-01 back a month.
      label: new Date(breakdownYear, monthNumber - 1, 1).toLocaleDateString('en-US', {
        month: 'short',
      }),
    };
  });
}

export function resolveDashboardPeriod(period, currentYear) {
  const effectivePeriod = period || 'this_year';
  const lastYear = currentYear - 1;
  const periodOptions = [
    { value: 'this_year', label: `This year (${currentYear})` },
    { value: 'last_year', label: `Last year (${lastYear})` },
    { value: 'all', label: 'All time' },
  ];
  if (effectivePeriod === 'last_year') {
    return {
      effectivePeriod,
      rangeFrom: `${lastYear}-01-01`,
      rangeTo: `${lastYear}-12-31`,
      breakdownYear: lastYear,
      periodFilenameSlug: String(lastYear),
      periodOptions,
    };
  }
  if (effectivePeriod === 'all') {
    return {
      effectivePeriod,
      rangeFrom: '1900-01-01',
      rangeTo: '9999-12-31',
      breakdownYear: currentYear,
      periodFilenameSlug: 'all-time',
      periodOptions,
    };
  }
  return {
    effectivePeriod,
    rangeFrom: `${currentYear}-01-01`,
    rangeTo: `${currentYear}-12-31`,
    breakdownYear: currentYear,
    periodFilenameSlug: String(currentYear),
    periodOptions,
  };
}

export function pctChange(current, previous) {
  if (!previous) {
    return null;
  }
  return ((current - previous) / Math.abs(previous)) * 100;
}

export function computeMonthlyTrends(monthlyData) {
  const lastMonth = monthlyData[monthlyData.length - 1];
  const prevMonth = monthlyData[monthlyData.length - 2];
  return {
    maxMonthlyValue: monthlyData.reduce((m, x) => Math.max(m, x.income, x.expenses), 1),
    incomeChangePct: lastMonth && prevMonth ? pctChange(lastMonth.income, prevMonth.income) : null,
    expensesChangePct:
      lastMonth && prevMonth ? pctChange(lastMonth.expenses, prevMonth.expenses) : null,
    netChangePct: lastMonth && prevMonth ? pctChange(lastMonth.net, prevMonth.net) : null,
    incomeSparkline: monthlyData.map((m) => m.income),
    expensesSparkline: monthlyData.map((m) => m.expenses),
    netSparkline: monthlyData.map((m) => m.net),
  };
}

export function buildCashflowCsvRows(activityBreakdown, cashflowReport) {
  return [
    ['Owner', 'Activity', 'Income', 'Expenses', 'Net cashflow'],
    ...activityBreakdown.map((row) => [
      row.activity.owner?.name ?? '',
      row.activity.name,
      Number(row.income).toFixed(2),
      Number(row.expenses).toFixed(2),
      Number(row.netCashflow).toFixed(2),
    ]),
    [
      '',
      'Total',
      Number(cashflowReport?.totalIncome ?? 0).toFixed(2),
      Number(cashflowReport?.totalExpenses ?? 0).toFixed(2),
      Number(cashflowReport?.netCashflow ?? 0).toFixed(2),
    ],
  ];
}
