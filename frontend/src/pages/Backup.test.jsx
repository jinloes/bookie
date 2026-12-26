import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { act, screen, within } from '@testing-library/react';
import { modals } from '@mantine/modals';
import * as api from '../api/index.js';
import { renderWithProviders } from '../test/render.jsx';
import Backup from './Backup.jsx';

vi.mock('../api/index.js');
vi.mock('@mantine/modals', () => ({ modals: { openConfirmModal: vi.fn() } }));

const backup = (overrides) => ({
  id: 'file-1',
  name: 'bookie-1.bookiebak',
  category: 'PORTABLE',
  size: 1024,
  lastModified: '2026-01-01T00:00:00Z',
  ...overrides,
});

const confirmModal = () =>
  act(async () => {
    await vi.mocked(modals.openConfirmModal).mock.calls[0][0].onConfirm();
  });

describe('Backup', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.listBackups).mockResolvedValue([]);
    vi.mocked(api.getBackupStatus).mockResolvedValue({ keyConfirmed: true });
  });

  it('blocks backups until the key is shown and confirmed', async () => {
    let status = { keyConfirmed: false };
    vi.mocked(api.getBackupStatus).mockImplementation(() => Promise.resolve(status));
    vi.mocked(api.revealBackupKey).mockResolvedValue({ key: 'bookie-secret-key' });
    vi.mocked(api.confirmBackupKey).mockImplementation(() => {
      status = { keyConfirmed: true };
      return Promise.resolve();
    });
    const { user } = renderWithProviders(<Backup />);

    await user.click(await screen.findByRole('button', { name: 'Show backup key' }));
    expect(screen.getByRole('button', { name: 'Backup Now' })).toBeDisabled();
    expect(await screen.findByText('bookie-secret-key')).toBeInTheDocument();
    const confirm = screen.getByRole('button', { name: 'Confirm key saved' });
    expect(confirm).toBeDisabled();

    await user.click(screen.getByRole('checkbox', { name: /saved this key/ }));
    await user.click(confirm);

    expect(
      await screen.findByText('Backup key confirmed. Encrypted backups can now be uploaded.')
    ).toBeInTheDocument();
    expect(screen.queryByText('bookie-secret-key')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Backup Now' })).toBeEnabled();
  });

  it('labels each backup and offers no restore for the old format', async () => {
    vi.mocked(api.listBackups).mockResolvedValue([
      backup({ id: 'f1', name: 'before.bookiebak', category: 'PRE_MIGRATION' }),
      backup({ id: 'f2', name: 'old.sql', category: 'LEGACY' }),
    ]);
    renderWithProviders(<Backup />);

    const upgrade = within(await screen.findByRole('row', { name: /before\.bookiebak/ }));
    expect(upgrade.getByText('Before upgrade')).toBeInTheDocument();
    expect(upgrade.getByRole('button', { name: 'Restore' })).toBeEnabled();
    const old = within(screen.getByRole('row', { name: /old\.sql/ }));
    expect(old.getByText('Old format')).toBeInTheDocument();
    expect(old.queryByRole('button', { name: 'Restore' })).not.toBeInTheDocument();
    expect(old.getByRole('button', { name: 'Delete backup old.sql' })).toBeEnabled();
  });

  it('restores after confirmation and reloads everything', async () => {
    vi.mocked(api.listBackups).mockResolvedValue([backup()]);
    vi.mocked(api.restoreBackup).mockResolvedValue({ message: 'Backup restored and checked' });
    const { user } = renderWithProviders(<Backup />);

    await user.click(await screen.findByRole('button', { name: 'Restore' }));
    expect(api.restoreBackup).not.toHaveBeenCalled();
    await confirmModal();

    expect(api.restoreBackup).toHaveBeenCalledWith('file-1');
    expect(await screen.findByText('Restored: bookie-1.bookiebak')).toBeInTheDocument();
    expect(api.listBackups).toHaveBeenCalledTimes(2);
  });

  it('shows why a restore failed', async () => {
    vi.mocked(api.listBackups).mockResolvedValue([backup()]);
    vi.mocked(api.restoreBackup).mockRejectedValue(new Error('Update Bookie, then restore it.'));
    const { user } = renderWithProviders(<Backup />);

    await user.click(await screen.findByRole('button', { name: 'Restore' }));
    await confirmModal();

    expect(await screen.findByText('Update Bookie, then restore it.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Restore' })).toBeEnabled();
  });
});
