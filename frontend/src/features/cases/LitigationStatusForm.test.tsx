import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { Permission } from '../../api/permissions';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { ADMIN, fakeApi } from '../../test/api';
import { jsonResponse } from '../../test/http';
import { AuthContext } from '../auth/AuthContext';
import type { LegalCase, LitigationReference, LitigationStatus } from './api';
import { LITIGATION_STATUSES } from './api';
import { LitigationStatusForm } from './LitigationStatusForm';

/** LD-076: the status of a case along the approved transitions, with its history. */

vi.setConfig({ testTimeout: 20_000 });

const REFERENCE: LitigationReference[] = LITIGATION_STATUSES.map((status) => ({
  status,
  code: status,
  main: 'IN_COURT',
  final: false,
  needsNextHearing: status === 'ACTIVE',
  waiting: status === 'AWAITING_BRIEF',
  next: status === 'ASSIGNED' ? ['UNDER_STUDY', 'ACTIVE', 'AWAITING_BRIEF'] : [],
}));
const HISTORY = [
  {
    id: 'h1', fromStatus: 'NEW', toStatus: 'ASSIGNED', changedAt: '2026-12-01T08:00:00Z', changedByName: 'Sara',
    nextHearingOn: '2027-01-10', waitingParty: 'The authority', waitingUntil: '2027-01-05', note: 'handed over', overrideReason: 'late entry',
  },
  {
    id: 'h0', fromStatus: null, toStatus: 'NEW', changedAt: '2026-11-01T08:00:00Z', changedByName: null,
    nextHearingOn: null, waitingParty: null, waitingUntil: null, note: null, overrideReason: null,
  },
];
const failure = (status: number, rule?: string) => () =>
  new Response(JSON.stringify({ status, ...(rule === undefined ? {} : { rule }) }), {
    status,
    headers: { 'Content-Type': 'application/problem+json' },
  });

const caseWith = (litigationStatus: LitigationStatus | null) =>
  ({ id: 'c1', status: 'OPEN', version: 4, details: { litigationStatus } }) as unknown as LegalCase;

function show(
  options: {
    status?: LitigationStatus | null;
    permissions?: Permission[] | null;
    editable?: boolean;
    post?: () => Response;
    closing?: { code: string; count: number }[];
  } = {},
) {
  const { status = 'ASSIGNED', permissions = [], editable = true, post = () => jsonResponse({}), closing = [] } = options;
  const api = fakeApi({
    routes: {
      'GET /api/v1/litigation-statuses': () => jsonResponse(REFERENCE),
      'GET /api/v1/cases/c1/litigation-status/history': () => jsonResponse(HISTORY),
      'POST /api/v1/cases/c1/litigation-status': post,
      'GET /api/v1/cases/c1/closing-check': () => jsonResponse({ findings: closing }),
    },
  });
  vi.stubGlobal('fetch', api);
  const onChanged = vi.fn();
  const onReload = vi.fn();
  const form = (
    <LitigationStatusForm legalCase={caseWith(status)} editable={editable} onChanged={onChanged} onReload={onReload} />
  );
  render(
    <MemoryRouter initialEntries={['/?lang=en']}>
      <LocaleProvider>
        {permissions === null ? form : (
          <AuthContext.Provider
            value={{
              state: { status: 'signedIn', me: { ...ADMIN, permissions } },
              signIn: () => Promise.resolve(true), signOut: () => Promise.resolve(), refresh: () => Promise.resolve(),
            }}
          >
            {form}
          </AuthContext.Provider>
        )}
      </LocaleProvider>
    </MemoryRouter>,
  );
  const bodies = () =>
    api.mock.calls.filter(([, init]) => init?.method === 'POST').map(([, init]) => JSON.parse(init?.body as string) as unknown);
  return { onChanged, onReload, bodies };
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=tok; path=/';
});

describe('the status of a case', () => {
  it('offers only the statuses the approved list allows from the current one, and lists the history', async () => {
    show();
    const select = await screen.findByLabelText('New litigation status');
    await waitFor(() => {
      expect(within(select).getAllByRole('option').map((o) => o.textContent)).toEqual([
        'Choose the status', 'Under study', 'In progress', 'Awaiting a memo',
      ]);
    });
    expect(screen.getByText('Assigned')).toBeInTheDocument();
    expect(await screen.findByText(/Next session: /)).toBeInTheDocument();
    expect(screen.getByText(/Waiting for: The authority/)).toBeInTheDocument();
    expect(screen.getByText('handed over')).toBeInTheDocument();
    expect(screen.getByText('Override: late entry')).toBeInTheDocument();
    expect(screen.getByText(/First recording/)).toBeInTheDocument();
  });

  it('asks for the next session and for the party that must act only when the status needs them', async () => {
    const user = userEvent.setup();
    const { onChanged, bodies } = show();
    const select = await screen.findByLabelText('New litigation status');
    await screen.findByRole('option', { name: 'In progress' });
    expect(screen.queryByLabelText('Next session date (status)')).not.toBeInTheDocument();
    await user.selectOptions(select, 'ACTIVE');
    await user.type(screen.getByLabelText('Next session date (status)'), '2027-02-01');
    await user.type(screen.getByLabelText('Status notes'), 'pleading');
    await user.click(screen.getByRole('button', { name: 'Change the case status' }));
    await waitFor(() => {
      expect(onChanged).toHaveBeenCalled();
    });
    expect(bodies()).toEqual([
      { status: 'ACTIVE', nextHearingOn: '2027-02-01', waitingParty: null, waitingUntil: null, note: 'pleading', overrideReason: null, version: 4 },
    ]);
    await user.selectOptions(select, 'AWAITING_BRIEF');
    expect(screen.queryByLabelText('Next session date (status)')).not.toBeInTheDocument();
    await user.type(screen.getByLabelText('Party who must act'), 'The authority');
    await user.type(screen.getByLabelText('Waiting deadline'), '2027-02-10');
  });

  it('says what went wrong and offers a reload on a conflict', async () => {
    const user = userEvent.setup();
    const answers = [failure(422, 'STATUS_TRANSITION_NOT_ALLOWED'), failure(409), failure(400), failure(403), failure(422, 'STATUS_UNCHANGED')];
    let n = 0;
    const { onReload } = show({ post: () => (answers[n++ % answers.length] as () => Response)() });
    const select = await screen.findByLabelText('New litigation status');
    await screen.findByRole('option', { name: 'Under study' });
    const submit = screen.getByRole('button', { name: 'Change the case status' });
    await user.click(submit);
    expect(await screen.findByText('Fill in what the chosen status asks for.')).toBeInTheDocument();
    await user.selectOptions(select, 'UNDER_STUDY');
    for (const expected of [
      'This transition is not allowed by the approved list of statuses.',
      'cases.edit.conflict',
      'Fill in what the chosen status asks for.',
      'Only an administrator may leave the approved transitions.',
      'The case already has this status.',
    ]) {
      await user.click(submit);
      if (expected === 'cases.edit.conflict') {
        await user.click(await screen.findByRole('button', { name: /reload/i }));
        expect(onReload).toHaveBeenCalled();
      } else {
        expect(await screen.findByText(expected)).toBeInTheDocument();
      }
    }
  });

  it('shows the open items before a case is ended and ends it only after they are acknowledged', async () => {
    const user = userEvent.setup();
    let calls = 0;
    const { bodies } = show({
      post: () => (calls++ === 0 ? failure(422, 'CLOSING_OPEN_ITEMS_NOT_ACKNOWLEDGED')() : jsonResponse({})),
      closing: [{ code: 'OPEN_TASK', count: 2 }],
    });
    const select = await screen.findByLabelText('New litigation status');
    await screen.findByRole('option', { name: 'Under study' });
    await user.selectOptions(select, 'UNDER_STUDY');
    await user.click(screen.getByRole('button', { name: 'Change the case status' }));
    expect(await screen.findByText(/open items/i)).toBeInTheDocument();
    await user.click(await screen.findByRole('button', { name: 'Close the case anyway' }));
    await waitFor(() => {
      expect(bodies()).toHaveLength(2);
    });
    expect(bodies()[1]).toMatchObject({ status: 'UNDER_STUDY', acknowledgeOpenItems: true });
  });

  it('asks for the reason when a closed case is reopened', async () => {
    const user = userEvent.setup();
    show({ post: failure(422, 'REASON_REQUIRED') });
    const select = await screen.findByLabelText('New litigation status');
    await screen.findByRole('option', { name: 'Under study' });
    await user.selectOptions(select, 'UNDER_STUDY');
    await user.click(screen.getByRole('button', { name: 'Change the case status' }));
    expect(await screen.findByText('Reopening a closed case needs a note giving the reason.')).toBeInTheDocument();
  });

  it('lets an administrator leave the approved transitions, with a reason', async () => {
    const user = userEvent.setup();
    const { bodies } = show({ permissions: ['ROLE_MANAGE'] });
    const select = await screen.findByLabelText('New litigation status');
    await user.click(await screen.findByLabelText('Leave the approved transitions (administrator)'));
    expect(within(select).getAllByRole('option')).toHaveLength(LITIGATION_STATUSES.length);
    await user.selectOptions(select, 'LAPSED');
    await user.type(screen.getByLabelText('Reason for leaving them'), 'recorded late');
    await user.click(screen.getByRole('button', { name: 'Change the case status' }));
    await waitFor(() => {
      expect(bodies()).toHaveLength(1);
    });
    expect(bodies()[0]).toMatchObject({ status: 'LAPSED', overrideReason: 'recorded late' });
  });

  it('offers no override to a user without the administration right, any status for a case with none, and no form when read only', async () => {
    show({ permissions: [], status: null });
    const select = await screen.findByLabelText('New litigation status');
    expect(screen.queryByLabelText('Leave the approved transitions (administrator)')).not.toBeInTheDocument();
    expect(screen.getByText('No status recorded yet')).toBeInTheDocument();
    await waitFor(() => {
      expect(within(select).getAllByRole('option')).toHaveLength(LITIGATION_STATUSES.length + 1);
    });
  });

  it('shows only the history of an archived case', async () => {
    show({ editable: false, permissions: null });
    await screen.findByText(/First recording/);
    expect(screen.queryByLabelText('New litigation status')).not.toBeInTheDocument();
  });
});
