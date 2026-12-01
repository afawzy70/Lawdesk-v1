import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../../i18n/LocaleProvider';
import { ADMIN, fakeApi } from '../../../test/api';
import { jsonResponse } from '../../../test/http';
import { AuthContext } from '../../auth/AuthContext';
import { AssigneeRequests } from './AssigneeRequests';
import type { AssigneeRequest } from './hearingsApi';

/** LD-069: the head of the department answers an assistant's request. */

const LIST = '/api/v1/hearings/assignee-requests?caseId=c1';
const request = (o: Partial<AssigneeRequest> = {}): AssigneeRequest => ({
  id: 'r1', hearingId: 'h1', caseId: 'c1', caseReferenceNo: 'LD-1', hearingDate: '2026-12-15', currentMemberName: null,
  requestedMemberName: 'Nada', requestedByName: 'Sara', requestedAt: '2026-12-01T08:00:00Z', ownRequest: false, ...o,
});

function show(permissions: (typeof ADMIN)['permissions'], onDecided = vi.fn()) {
  return render(
    <MemoryRouter initialEntries={['/?lang=en']}>
    <LocaleProvider>
      <AuthContext.Provider
        value={{
          state: { status: 'signedIn', me: { ...ADMIN, permissions } },
          signIn: () => Promise.resolve(true), signOut: () => Promise.resolve(), refresh: () => Promise.resolve(),
        }}
      >
        <AssigneeRequests caseId="c1" refresh={0} onDecided={onDecided} />
      </AuthContext.Provider>
    </LocaleProvider>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=tok; path=/';
});

describe('requests to change a hearing’s member', () => {
  it('lets the supervisor approve or reject, and reads the list again', async () => {
    const api = fakeApi({ routes: {
      [`GET ${LIST}`]: () => jsonResponse([request()]),
      'POST /api/v1/hearings/assignee-requests/r1/decision': () => new Response(null, { status: 204 }),
    } });
    vi.stubGlobal('fetch', api);
    const onDecided = vi.fn();
    const user = userEvent.setup();
    show(['ASSIGN_CASE'], onDecided);
    expect(await screen.findByText(/Sara asks to move it from/)).toHaveTextContent('to Nada');
    await user.click(screen.getByRole('button', { name: /Approve the request/ }));
    await waitFor(() => { expect(onDecided).toHaveBeenCalledTimes(1); });
    await user.click(screen.getByRole('button', { name: /Reject the request/ }));
    await waitFor(() => { expect(onDecided).toHaveBeenCalledTimes(2); });
    const sent = api.mock.calls.filter(([, init]) => init?.method === 'POST').map(([, init]) => init?.body);
    expect(sent).toEqual(['{"approve":true}', '{"approve":false}']);
  });

  it('says when a decision fails and offers nothing on one’s own request', async () => {
    const api = fakeApi({ routes: {
      [`GET ${LIST}`]: () => jsonResponse([request(), request({ id: 'r2', ownRequest: true, requestedByName: null })]),
      'POST /api/v1/hearings/assignee-requests/r1/decision': () => new Response('{}', { status: 409 }),
    } });
    vi.stubGlobal('fetch', api);
    const user = userEvent.setup();
    show(['ASSIGN_CASE']);
    expect(await screen.findByText(/Your own request/)).toBeInTheDocument();
    expect(screen.getAllByRole('button')).toHaveLength(2);
    await user.click(screen.getByRole('button', { name: /Approve the request/ }));
    expect(await screen.findByRole('alert')).toHaveTextContent('could not be recorded');
  });

  it('asks nothing for a user who does not distribute work', () => {
    const api = fakeApi({ routes: {} });
    vi.stubGlobal('fetch', api);
    show(['HEARING_MANAGE']);
    expect(api).not.toHaveBeenCalled();
    expect(screen.queryByRole('heading')).not.toBeInTheDocument();
  });
});
