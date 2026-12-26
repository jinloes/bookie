import React from 'react';
import { describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import * as api from '../api/index.js';
import { renderWithProviders } from '../test/render.jsx';
import Activities from './Activities.jsx';

vi.mock('../api/index.js');

describe('Activities', () => {
  it('says that a changed tax treatment applies to every year', async () => {
    vi.mocked(api.getFinancialActivities).mockResolvedValue([
      {
        id: 5,
        name: 'Tutoring',
        activityType: 'SELF_EMPLOYMENT',
        taxTreatment: 'NONE',
        owner: { id: 1, name: 'Alex' },
        active: true,
      },
    ]);
    vi.mocked(api.getHouseholdMembers).mockResolvedValue([{ id: 1, name: 'Alex', active: true }]);
    vi.mocked(api.getFinancialActivityTypes).mockResolvedValue([
      { value: 'SELF_EMPLOYMENT', label: 'Self-employment' },
    ]);
    vi.mocked(api.getTaxTreatments).mockResolvedValue([
      { value: 'SCHEDULE_C', label: 'Schedule C' },
      { value: 'NONE', label: 'No tax report' },
    ]);
    vi.mocked(api.getActivityKeywords).mockResolvedValue([]);
    const { user } = renderWithProviders(<Activities />);

    await user.click(await screen.findByRole('button', { name: 'Edit activity Tutoring' }));
    const treatment = await screen.findByRole('combobox', { name: 'Tax treatment' });
    expect(screen.queryByText(/Applies to every year/)).not.toBeInTheDocument();

    await user.click(treatment);
    await user.click(await screen.findByRole('option', { name: 'Schedule C' }));

    expect(screen.getByText(/Applies to every year/)).toBeInTheDocument();
  });
});
