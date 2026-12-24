import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { ADMIN, fakeApi } from '../../test/api';
import { jsonResponse } from '../../test/http';
import { AuthContext } from '../auth/AuthContext';
import { CaseAdminLog } from './CaseAdminLog';

/** LD-076: what administrators changed outside the ordinary rules, for the administrator only. */

function show(permissions: string[], rows: unknown) {
  const api = fakeApi({ routes: { 'GET /api/v1/admin/change-log?caseId=c1': () => jsonResponse(rows) } });
  vi.stubGlobal('fetch', api);
  render(
    <MemoryRouter initialEntries={['/?lang=en']}>
      <LocaleProvider>
        <AuthContext.Provider
          value={{
            state: { status: 'signedIn', me: { ...ADMIN, permissions: permissions as never } },
            signIn: () => Promise.resolve(true), signOut: () => Promise.resolve(), refresh: () => Promise.resolve(),
          }}
        >
          <CaseAdminLog caseId="c1" generation={0} />
        </AuthContext.Provider>
      </LocaleProvider>
    </MemoryRouter>,
  );
  return api;
}

describe('administrator change log of a case', () => {
  it('lists each change with who, when, why and the fields that changed', async () => {
    show(['ROLE_MANAGE'], [
      { id: 2, occurredAt: '2026-12-24T10:00:00Z', actorName: 'Maha', reason: 'fixing a wrong date', table: 'judgment', operation: 'UPDATE',
        before: { judgment_date: '2026-01-01', version: 0, updated_at: 'a' }, after: { judgment_date: '2026-01-02', version: 1, updated_at: 'b' } },
    ]);
    expect(await screen.findByText('UPDATE judgment')).toBeInTheDocument();
    expect(screen.getByText('fixing a wrong date')).toBeInTheDocument();
    expect(screen.getByText('Changed: judgment_date')).toBeInTheDocument();
  });

  it('says so when nothing was changed or the answer is not a list, and shows nothing to anyone else', async () => {
    show(['ROLE_MANAGE'], { not: 'a list' });
    expect(await screen.findByText('No changes logged.')).toBeInTheDocument();
  });

  it('is not shown to a user who does not manage roles', () => {
    const api = show([], []);
    expect(screen.queryByRole('region')).not.toBeInTheDocument();
    expect(api).not.toHaveBeenCalledWith('/api/v1/admin/change-log?caseId=c1', expect.anything());
  });
});
