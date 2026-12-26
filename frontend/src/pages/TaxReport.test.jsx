import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import * as api from '../api/index.js';
import { renderWithProviders } from '../test/render.jsx';
import TaxReport from './TaxReport.jsx';

vi.mock('../api/index.js');

describe('TaxReport', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.getFinancialActivities).mockResolvedValue([
      {
        id: 10,
        name: 'Oak Street rental',
        activityType: 'RENTAL',
        taxTreatment: 'SCHEDULE_E',
        active: true,
        needsClassification: false,
        owner: { id: 1, name: 'Household' },
        property: { id: 2, name: 'Oak Street' },
      },
      {
        id: 11,
        name: 'Design Consulting',
        activityType: 'SELF_EMPLOYMENT',
        taxTreatment: 'SCHEDULE_C',
        active: true,
        needsClassification: false,
        owner: { id: 1, name: 'Household' },
      },
    ]);
    vi.mocked(api.getTaxSummaryReport).mockImplementation(async (profile) => {
      if (profile === 'SCHEDULE_C') {
        return {
          profile: 'SCHEDULE_C',
          year: 2026,
          totalIncome: 5000,
          totalExpenses: 750,
          netIncome: 4250,
          activities: [
            {
              activity: {
                id: 11,
                name: 'Design Consulting',
                owner: { id: 1, name: 'Household' },
              },
              totalIncome: 5000,
              totalExpenses: 750,
              netIncome: 4250,
              incomeCategories: [
                {
                  category: { id: 30, label: 'Service Income', taxLine: 'Part I, Line 1' },
                  total: 5000,
                },
              ],
              expenseCategories: [
                {
                  category: { id: 31, label: 'Contract labor', taxLine: 'Line 11' },
                  total: 750,
                },
              ],
            },
          ],
        };
      }
      return {
        profile: 'SCHEDULE_E',
        year: 2026,
        totalIncome: 1000,
        totalExpenses: 1200,
        netIncome: -200,
        activities: [
          {
            activity: {
              id: 10,
              name: 'Oak Street rental',
              owner: { id: 1, name: 'Household' },
              property: { id: 2, name: 'Oak Street' },
            },
            totalIncome: 1000,
            totalExpenses: 1200,
            netIncome: -200,
            incomeCategories: [
              {
                category: { id: 25, label: 'Rental Income', taxLine: 'Rents received' },
                total: 1000,
              },
            ],
            expenseCategories: [
              {
                category: { id: 20, label: 'Repairs', taxLine: '14' },
                total: 1200,
              },
            ],
          },
        ],
      };
    });
  });

  it('renders server totals, preserves negative net rental results, and switches to Schedule C', async () => {
    const { user } = renderWithProviders(<TaxReport />);

    expect((await screen.findAllByText('Oak Street rental')).length).toBeGreaterThan(0);
    expect(screen.getByText('Repairs')).toBeInTheDocument();
    expect(screen.getAllByText('-$200.00').length).toBeGreaterThan(0);

    await user.click(screen.getByRole('radio', { name: 'Schedule C' }));

    expect((await screen.findAllByText('Design Consulting')).length).toBeGreaterThan(0);
    expect(screen.getByText('Part I, Line 1')).toBeInTheDocument();
    expect(screen.getByText('Line 11')).toBeInTheDocument();
    expect(api.getTaxSummaryReport).toHaveBeenCalledWith(
      'SCHEDULE_C',
      expect.any(String),
      null,
      null
    );
  });

  it('lists transactions that a changed tax treatment leaves out', async () => {
    vi.mocked(api.getTaxSummaryReport).mockResolvedValue({
      profile: 'SCHEDULE_E',
      year: 2026,
      totalIncome: 0,
      totalExpenses: 0,
      netIncome: 0,
      activities: [
        {
          activity: { id: 11, name: 'Design Consulting' },
          totalIncome: 0,
          totalExpenses: 0,
          netIncome: 0,
          incomeCategories: [],
          expenseCategories: [],
          leftOutCategories: [
            { category: { id: 50, label: 'Other Income', direction: 'INCOME' }, total: 500 },
          ],
        },
      ],
    });

    renderWithProviders(<TaxReport />);

    const alert = await screen.findByRole('alert');
    expect(alert).toHaveTextContent('Some transactions are not in these totals');
    expect(alert).toHaveTextContent('Design Consulting: Other Income (+$500.00)');
  });
});
