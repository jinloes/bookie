import React from 'react';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { screen } from '@testing-library/react';
import * as api from '../api/index.js';
import * as links from '../utils/links.js';
import { renderWithProviders } from '../test/render.jsx';
import Settings from './Settings.jsx';

vi.mock('../api/index.js');
vi.mock('../utils/links.js');
vi.mock('@tauri-apps/plugin-autostart', () => ({
  enable: vi.fn(),
  disable: vi.fn(),
  isEnabled: vi.fn().mockResolvedValue(false),
}));

describe('Settings', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.mocked(api.getOutlookAvailableFolders).mockResolvedValue([]);
    vi.mocked(api.getOutlookFolderSettings).mockResolvedValue([]);
    vi.mocked(api.getOutlookMoveSettings).mockResolvedValue({ enabled: false, folderId: null });
    vi.mocked(api.getFinancialActivities).mockResolvedValue([]);
  });

  it('prompts for read-only OneDrive folder consent when external import folders are configured without Files.Read', async () => {
    vi.mocked(api.getOutlookStatus).mockResolvedValue({
      connected: true,
      hasWholeDriveRead: false,
    });
    vi.mocked(api.getReceiptSettings).mockResolvedValue({
      folderBase: 'bookie/receipts',
      importFolders: ['Scans/Receipts'],
    });
    const { user } = renderWithProviders(<Settings />);
    await user.click(screen.getByRole('tab', { name: /receipt/i }));

    const grantButton = await screen.findByRole('button', {
      name: 'Grant OneDrive Read Access',
    });
    expect(grantButton).toBeInTheDocument();

    await user.click(grantButton);
    expect(links.openOutlookConnect).toHaveBeenCalledWith(api.resolveApiUrl, {
      includeWholeDriveRead: true,
    });
  });

  it('hides the incremental read-consent banner once whole-drive read is granted', async () => {
    vi.mocked(api.getOutlookStatus).mockResolvedValue({
      connected: true,
      hasWholeDriveRead: true,
    });
    vi.mocked(api.getReceiptSettings).mockResolvedValue({
      folderBase: 'bookie/receipts',
      importFolders: ['Scans/Receipts'],
    });
    const { user } = renderWithProviders(<Settings />);
    await user.click(screen.getByRole('tab', { name: /receipt/i }));

    expect(await screen.findByLabelText('OneDrive folder path')).toHaveValue('bookie/receipts');
    expect(
      screen.queryByRole('button', { name: 'Grant OneDrive Read Access' })
    ).not.toBeInTheDocument();
  });

  it('persists newly entered external import folders before starting incremental OAuth consent', async () => {
    vi.mocked(api.getOutlookStatus).mockResolvedValue({
      connected: true,
      hasWholeDriveRead: false,
    });
    vi.mocked(api.getReceiptSettings).mockResolvedValue({
      folderBase: 'bookie/receipts',
      importFolders: [],
    });
    vi.mocked(api.updateReceiptSettings).mockResolvedValue(undefined);

    const { user } = renderWithProviders(<Settings />);
    await user.click(screen.getByRole('tab', { name: /receipt/i }));

    const tagsInput = await screen.findByPlaceholderText('e.g. Scans/Receipts');
    await user.type(tagsInput, 'Scanner/2026{Enter}');

    const grantButton = await screen.findByRole('button', { name: 'Grant OneDrive Read Access' });
    await user.click(grantButton);

    expect(api.updateReceiptSettings).toHaveBeenCalledWith('bookie/receipts', ['Scanner/2026']);
    expect(links.openOutlookConnect).toHaveBeenCalledWith(api.resolveApiUrl, {
      includeWholeDriveRead: true,
    });
  });
});
