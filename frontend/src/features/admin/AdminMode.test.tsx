import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { api, ApiError } from '../../api/http';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { ADMIN } from '../../test/api';
import { jsonResponse } from '../../test/http';
import { AuthContext } from '../auth/AuthContext';
import { AdminModeProvider, AdminModeSwitch } from './AdminMode';

/** LD-076: the administrator's mode asks for confirmation, then for a reason before every change, and sends both. */

vi.setConfig({ testTimeout: 20_000 });

function show(permissions: string[]) {
  const fetchMock = vi.fn(() => Promise.resolve(jsonResponse({ ok: true })));
  vi.stubGlobal('fetch', fetchMock);
  render(
    <MemoryRouter initialEntries={['/?lang=en']}>
      <LocaleProvider>
        <AuthContext.Provider
          value={{
            state: { status: 'signedIn', me: { ...ADMIN, permissions: permissions as never } },
            signIn: () => Promise.resolve(true), signOut: () => Promise.resolve(), refresh: () => Promise.resolve(),
          }}
        >
          <AdminModeProvider>
            <AdminModeSwitch />
          </AdminModeProvider>
        </AuthContext.Provider>
      </LocaleProvider>
    </MemoryRouter>,
  );
  return fetchMock;
}

const headersOf = (fetchMock: ReturnType<typeof vi.fn>, call: number) =>
  new Headers((fetchMock.mock.calls[call] as unknown as [string, RequestInit])[1].headers);

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=tok; path=/';
});

describe('administrator mode', () => {
  it('is offered only to a user who manages roles', () => {
    show([]);
    expect(screen.queryByRole('button', { name: 'Administrator mode' })).not.toBeInTheDocument();
  });

  it('needs a confirmation, marks every request, and asks for the reason of each change', async () => {
    const user = userEvent.setup();
    const fetchMock = show(['ROLE_MANAGE']);
    await api('/api/v1/cases/c1', { method: 'PUT', body: {} });
    expect(headersOf(fetchMock, 0).get('X-Admin-Mode')).toBeNull();

    await user.click(screen.getByRole('button', { name: 'Administrator mode' }));
    expect(screen.getByRole('dialog', { name: 'Turn on administrator mode' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Turn it on' }));
    expect(screen.getByRole('status')).toHaveTextContent('Administrator mode is on');
    expect(screen.getByRole('button', { name: 'Administrator mode' })).toHaveAttribute('aria-pressed', 'true');

    await api('/api/v1/cases/c1');
    expect(headersOf(fetchMock, 1).get('X-Admin-Mode')).toBe('1');
    expect(headersOf(fetchMock, 1).get('X-Override-Reason')).toBeNull();

    const change = api('/api/v1/cases/c1', { method: 'PUT', body: {} });
    const dialog = await screen.findByRole('dialog', { name: 'Reason for the change' });
    const proceed = screen.getByRole('button', { name: 'Confirm and continue' });
    expect(proceed).toBeDisabled();
    await user.type(screen.getByLabelText('Reason'), 'too short');
    expect(proceed).toBeDisabled();
    await user.type(screen.getByLabelText('Reason'), ' but now long enough');
    await user.click(proceed);
    await change;
    expect(dialog).not.toBeInTheDocument();
    expect(headersOf(fetchMock, 2).get('X-Admin-Mode')).toBe('1');
    expect(headersOf(fetchMock, 2).get('X-Override-Reason')).toBe('too short but now long enough');
  });

  it('sends nothing when the administrator cancels the reason, and can turn the mode off', async () => {
    const user = userEvent.setup();
    const fetchMock = show(['ROLE_MANAGE']);
    await user.click(screen.getByRole('button', { name: 'Administrator mode' }));
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Administrator mode' }));
    await user.click(screen.getByRole('button', { name: 'Turn it on' }));

    const change = api('/api/v1/cases/c1', { method: 'PUT', body: {} });
    const rejected = expect(change).rejects.toBeInstanceOf(ApiError);
    await screen.findByRole('dialog', { name: 'Reason for the change' });
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    await rejected;
    expect(fetchMock).not.toHaveBeenCalled();

    await user.click(screen.getByRole('button', { name: 'Administrator mode' }));
    expect(screen.queryByRole('status')).not.toBeInTheDocument();
    await waitFor(() => {
      expect(screen.getByRole('button', { name: 'Administrator mode' })).toHaveAttribute('aria-pressed', 'false');
    });
  });
});
