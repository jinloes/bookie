import { describe, expect, it, vi } from 'vitest';
import {
  buildCashflowCsvRows,
  buildMonthlyBreakdown,
  computeMonthlyTrends,
  downloadCsv,
  formatCsvContent,
  pctChange,
  resolveDashboardPeriod,
} from './dashboardUtils.js';

describe('formatCsvContent and downloadCsv', () => {
  it('quotes every cell and escapes embedded double quotes', () => {
    const csv = formatCsvContent([
      ['Name', 'Notes'],
      ['With,Comma', 'Quoted "value"'],
    ]);
    expect(csv).toBe('"Name","Notes"\n"With,Comma","Quoted ""value"""');
  });

  it('creates an object URL, clicks a download link, and revokes the URL', () => {
    const createObjectURL = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:csv-test');
    const revokeObjectURL = vi.spyOn(URL, 'revokeObjectURL').mockImplementation(() => {});
    const fakeAnchor = { href: '', download: '', click: vi.fn() };
    const createElementSpy = vi
      .spyOn(document, 'createElement')
      .mockReturnValue(/** @type {any} */ (fakeAnchor));

    try {
      downloadCsv('cashflow-2026.csv', [['Col'], ['Val']]);
      expect(createObjectURL).toHaveBeenCalledTimes(1);
      expect(fakeAnchor.download).toBe('cashflow-2026.csv');
      expect(fakeAnchor.click).toHaveBeenCalledTimes(1);
      expect(revokeObjectURL).toHaveBeenCalledWith('blob:csv-test');
    } finally {
      createObjectURL.mockRestore();
      revokeObjectURL.mockRestore();
      createElementSpy.mockRestore();
    }
  });
});

describe('buildMonthlyBreakdown and computeMonthlyTrends', () => {
  it('aggregates monthly income and expenses and computes month-over-month trends', () => {
    const rows = buildMonthlyBreakdown(
      [
        { date: '2026-01-10', amount: 1000 },
        { date: '2026-02-15', amount: 1500 },
      ],
      [
        { date: '2026-01-12', amount: 400 },
        { date: '2026-02-20', amount: 300 },
      ],
      2026,
      2026,
      3
    );

    expect(rows).toHaveLength(3);
    expect(rows[0]).toMatchObject({ month: '2026-01', income: 1000, expenses: 400, net: 600 });
    expect(rows[1]).toMatchObject({ month: '2026-02', income: 1500, expenses: 300, net: 1200 });
    expect(rows[2]).toMatchObject({ month: '2026-03', income: 0, expenses: 0, net: 0 });

    const trends = computeMonthlyTrends(rows.slice(0, 2));
    expect(trends).toEqual({
      maxMonthlyValue: 1500,
      incomeChangePct: 50,
      expensesChangePct: -25,
      netChangePct: 100,
      incomeSparkline: [1000, 1500],
      expensesSparkline: [400, 300],
      netSparkline: [600, 1200],
    });
  });

  it('handles empty or zero-baseline edge cases', () => {
    expect(buildMonthlyBreakdown([], [], 2026, 2026, 3)).toEqual([]);
    expect(pctChange(100, 0)).toBeNull();
    expect(
      computeMonthlyTrends([{ month: '2026-01', income: 100, expenses: 50, net: 50 }])
    ).toMatchObject({
      incomeChangePct: null,
      expensesChangePct: null,
      netChangePct: null,
    });
  });
});

describe('resolveDashboardPeriod', () => {
  it('computes this_year, last_year, and all-time period configurations', () => {
    expect(resolveDashboardPeriod('this_year', 2026)).toMatchObject({
      effectivePeriod: 'this_year',
      rangeFrom: '2026-01-01',
      rangeTo: '2026-12-31',
      breakdownYear: 2026,
      periodFilenameSlug: '2026',
    });
    expect(resolveDashboardPeriod('last_year', 2026)).toMatchObject({
      effectivePeriod: 'last_year',
      rangeFrom: '2025-01-01',
      rangeTo: '2025-12-31',
      breakdownYear: 2025,
      periodFilenameSlug: '2025',
    });
    expect(resolveDashboardPeriod('all', 2026)).toMatchObject({
      effectivePeriod: 'all',
      rangeFrom: '1900-01-01',
      rangeTo: '9999-12-31',
      breakdownYear: 2026,
      periodFilenameSlug: 'all-time',
    });
  });
});

describe('buildCashflowCsvRows', () => {
  it('builds header, activity rows, and total row', () => {
    const rows = buildCashflowCsvRows(
      [
        {
          activity: { name: 'Maple Duplex', owner: { name: 'Alex' } },
          income: 2000,
          expenses: 500,
          netCashflow: 1500,
        },
      ],
      { totalIncome: 2000, totalExpenses: 500, netCashflow: 1500 }
    );
    expect(rows).toEqual([
      ['Owner', 'Activity', 'Income', 'Expenses', 'Net cashflow'],
      ['Alex', 'Maple Duplex', '2000.00', '500.00', '1500.00'],
      ['', 'Total', '2000.00', '500.00', '1500.00'],
    ]);
  });
});
