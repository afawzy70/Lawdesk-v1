import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { jsonResponse } from '../../test/http';
import { AppealSettingsPanel } from './AppealSettingsPanel';

/** LD-063: the appeal-deadline settings entries. Test values only. */
const fetchMock = vi.fn();

const show = () =>
  render(
    <MemoryRouter>
      <LocaleProvider>
        <AppealSettingsPanel canManage />
      </LocaleProvider>
    </MemoryRouter>,
  );

describe('AppealSettingsPanel', () => {
  beforeEach(() => {
    window.localStorage.setItem('lawdesk.locale', 'en');
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
  });

  it('is not shown to a user the server refuses', async () => {
    fetchMock.mockResolvedValue(jsonResponse({}, 403));
    show();
    await vi.waitFor(() => {
      expect(screen.queryByRole('heading')).not.toBeInTheDocument();
    });
  });

  it('adds an entry as a draft and says that nothing is calculated', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse([])).mockResolvedValueOnce(jsonResponse({}, 201)).mockResolvedValueOnce(jsonResponse([]));
    const user = userEvent.setup();
    show();

    expect(await screen.findByText('No entry yet.')).toBeInTheDocument();
    expect(screen.getByText(/no date is calculated/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Add an entry' }));
    await user.type(screen.getByLabelText('Period in days'), '7');
    await user.type(screen.getByLabelText('Legal basis (article and law)'), 'TEST ONLY');
    await user.type(screen.getByLabelText('Effective from'), '2026-01-01');
    await user.click(screen.getByRole('button', { name: 'Save' }));

    expect(JSON.parse((fetchMock.mock.calls[1]?.[1] as RequestInit).body as string)).toMatchObject({
      periodDays: 7,
      status: 'DRAFT',
      effectiveTo: null,
      version: null,
    });
  });
});
