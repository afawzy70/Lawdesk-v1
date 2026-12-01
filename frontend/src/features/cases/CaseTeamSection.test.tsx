import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Permission } from '../../api/permissions';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { MemoryRouter } from 'react-router';
import { ADMIN, fakeApi } from '../../test/api';
import { jsonResponse } from '../../test/http';
import { AuthContext } from '../auth/AuthContext';
import { CaseTeamSection } from './CaseTeamSection';
import type { Assignment } from './teamApi';

/** LD-067: the case team, its history and the handover of open work. */

vi.setConfig({ testTimeout: 20_000 });

const one = (o: Partial<Assignment>): Assignment => ({
  id: 'a1', memberId: 'm1', memberName: 'Sara', role: 'PRIMARY', startedAt: '2026-01-05T08:00:00Z', endedAt: null, ...o,
});
const TEAM = [
  one({}),
  one({ id: 'a2', memberId: 'm2', memberName: 'Omar', role: 'ASSISTANT', startedAt: null }),
  one({ id: 'a3', memberId: 'm3', memberName: 'Huda', role: 'ALTERNATE', startedAt: '2025-01-05T08:00:00Z', endedAt: '2025-03-09T08:00:00Z' }),
];
const MEMBERS = [{ id: 'm1', displayName: 'Sara' }, { id: 'm4', displayName: 'Nada' }];
const BASE = '/api/v1/cases/c1/assignments';
const failure = (status: number) => () =>
  new Response(JSON.stringify({ status }), { status, headers: { 'Content-Type': 'application/problem+json' } });

const routes = (extra: Record<string, () => Response> = {}) => ({
  [`GET ${BASE}`]: () => jsonResponse(TEAM),
  'GET /api/v1/cases/members': () => jsonResponse(MEMBERS),
  ...extra,
});

function show(permissions: Permission[] | null, editable = true) {
  const section = <CaseTeamSection caseId="c1" editable={editable} generation={0} />;
  return render(
    <MemoryRouter initialEntries={['/?lang=en']}>
      <LocaleProvider>
        {permissions === null ? section : (
          <AuthContext.Provider
            value={{
              state: { status: 'signedIn', me: { ...ADMIN, permissions } },
              signIn: () => Promise.resolve(true), signOut: () => Promise.resolve(), refresh: () => Promise.resolve(),
            }}
          >
            {section}
          </AuthContext.Provider>
        )}
      </LocaleProvider>
    </MemoryRouter>,
  );
}

const sent = (api: ReturnType<typeof fakeApi>, method: string) =>
  api.mock.calls.filter(([, init]) => init?.method === method).map(([url, init]) => [url, init?.body]);

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=tok; path=/';
});

describe('the case team', () => {
  it('shows current and earlier assignments without controls to someone who may not assign', async () => {
    vi.stubGlobal('fetch', fakeApi({ routes: routes() }));
    show(null);
    const current = await screen.findByRole('list', { name: 'Current members' });
    expect(current).toHaveTextContent('Sara — Specialist (responsible) — since 05/01/2026');
    expect(current).toHaveTextContent('Omar — Assistant — since an unrecorded date');
    expect(screen.getByRole('list', { name: 'Earlier assignments' }))
      .toHaveTextContent('Huda — Alternate — from 05/01/2025 to 09/03/2025');
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it('is absent when nobody was ever assigned and the viewer may not assign', async () => {
    const api = fakeApi({ routes: routes({ [`GET ${BASE}`]: () => jsonResponse([]) }) });
    vi.stubGlobal('fetch', api);
    show(null);
    await waitFor(() => { expect(api).toHaveBeenCalled(); });
    expect(screen.queryByRole('heading', { name: 'Case team' })).not.toBeInTheDocument();
  });

  it('lets a supervisor add a further member and end an assignment', async () => {
    const api = fakeApi({ routes: routes({
      [`POST ${BASE}`]: () => jsonResponse(TEAM, 201),
      [`DELETE ${BASE}/a2`]: () => new Response(null, { status: 204 }),
    }) });
    vi.stubGlobal('fetch', api);
    const user = userEvent.setup();
    show(['ASSIGN_CASE']);
    const form = await screen.findByRole('form', { name: 'Add to the team' });
    await user.click(within(form).getByRole('button', { name: 'Add to the team' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Choose a member.');

    await within(form).findByRole('option', { name: 'Nada' });
    expect(within(form).queryByRole('option', { name: 'Sara' })).not.toBeInTheDocument();
    await user.selectOptions(within(form).getByLabelText('Member'), 'm4');
    expect(form).toHaveTextContent('Cannot change the case record');
    await user.selectOptions(within(form).getByLabelText('Role'), 'PRINCIPAL');
    expect(form).toHaveTextContent('like the specialist member');
    await user.click(within(form).getByRole('button', { name: 'Add to the team' }));
    expect(await screen.findByText('The member was added.')).toBeInTheDocument();
    expect(sent(api, 'POST')).toEqual([[BASE, JSON.stringify({ memberId: 'm4', role: 'PRINCIPAL' })]]);

    // The specialist is changed through the assignment form, not here.
    expect(screen.queryByRole('button', { name: 'End the assignment of Sara' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'End the assignment of Omar' }));
    expect(await screen.findByText('The assignment ended.')).toBeInTheDocument();
  });

  it.each([
    [409, 'already, or the assignment changed'],
    [403, 'not allowed to change the assignment'],
    [422, 'not an active member of the legal department'],
    [500, 'could not be loaded or saved'],
  ])('explains a refused end (%i)', async (status, text) => {
    vi.stubGlobal('fetch', fakeApi({ routes: routes({ [`DELETE ${BASE}/a2`]: failure(status) }) }));
    const user = userEvent.setup();
    show(['ASSIGN_CASE']);
    await user.click(await screen.findByRole('button', { name: 'End the assignment of Omar' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(text);
  });

  it('moves only the chosen open work and reports what was refused', async () => {
    const api = fakeApi({ routes: routes({
      [`GET ${BASE}/open-items?memberId=m3`]: () => jsonResponse({
        tasks: [{ id: 't1', title: 'Draft the memo', dueDate: null, version: 4 }],
        hearings: [{ id: 'h1', hearingDate: '2026-12-15', version: 2 }],
      }),
      [`GET ${BASE}/open-items?memberId=m2`]: () => jsonResponse({ tasks: [], hearings: [] }),
      'POST /api/v1/tasks/t1/reassign': () => jsonResponse({}),
      'POST /api/v1/hearings/h1/reassign': failure(403),
    }) });
    vi.stubGlobal('fetch', api);
    const user = userEvent.setup();
    show(['ASSIGN_CASE']);
    const form = await screen.findByRole('form', { name: 'Hand over open work' });
    const move = within(form).getByRole('button', { name: 'Move the selected items' });
    await user.click(move);
    expect(await screen.findByRole('alert')).toHaveTextContent('Choose both members');

    await user.selectOptions(within(form).getByLabelText('From member'), 'm2');
    expect(await within(form).findByText(/no open task or scheduled hearing/)).toBeInTheDocument();
    await user.selectOptions(within(form).getByLabelText('From member'), 'm3');
    await user.selectOptions(within(form).getByLabelText('To member'), 'm1');
    const task = await within(form).findByRole('checkbox', { name: 'Task: Draft the memo' });
    await user.click(task);
    await user.click(task);
    await user.click(task);
    await user.click(within(form).getByRole('checkbox', { name: 'Hearing on 15/12/2026' }));
    await user.click(move);

    expect(await screen.findByText('Moved: 1. Refused: 1.')).toBeInTheDocument();
    expect(sent(api, 'POST')).toEqual([
      ['/api/v1/tasks/t1/reassign', JSON.stringify({ assigneeId: 'm1', reason: 'Case reassignment', version: 4 })],
      ['/api/v1/hearings/h1/reassign', JSON.stringify({ memberId: 'm1' })],
    ]);
  });

  it('says when the team, the members or the open work cannot be read', async () => {
    vi.stubGlobal('fetch', fakeApi({ routes: routes({ [`GET ${BASE}`]: failure(500) }) }));
    const first = show(null);
    expect(await screen.findByText('The case team could not be loaded or saved.')).toBeInTheDocument();
    expect(screen.queryByText('No member is assigned.')).not.toBeInTheDocument();
    first.unmount();

    vi.stubGlobal('fetch', fakeApi({ routes: routes({ 'GET /api/v1/cases/members': failure(500) }) }));
    const second = show(['ASSIGN_CASE']);
    expect(await screen.findByRole('alert')).toHaveTextContent('members could not be read');
    second.unmount();

    vi.stubGlobal('fetch', fakeApi({ routes: routes({ [`GET ${BASE}/open-items?memberId=m1`]: failure(403) }) }));
    const user = userEvent.setup();
    show(['ASSIGN_CASE']);
    const form = await screen.findByRole('form', { name: 'Hand over open work' });
    await user.selectOptions(within(form).getByLabelText('From member'), 'm1');
    expect(await screen.findByRole('alert')).toHaveTextContent('not allowed');
  });

  it('is read-only on an archived case', async () => {
    vi.stubGlobal('fetch', fakeApi({ routes: routes() }));
    show(['ASSIGN_CASE'], false);
    await screen.findByRole('list', { name: 'Current members' });
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });
});
