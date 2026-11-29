import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { jsonResponse } from '../../test/http';
import { AuthContext } from '../auth/AuthContext';
import { PostJudgmentPanel } from './PostJudgmentPanel';
import type { PostJudgment } from './postJudgmentApi';

/** LD-061 (R6 M1 first slice): the "after the judgment" panel. */

const NONE: PostJudgment = {
  judgmentId: 'j1',
  registered: false,
  blockedBy: null,
  appealType: 'APPEAL',
  proceduralStatus: null,
  citraDecision: null,
  judicialStatus: null,
  litigants: [],
  candidates: [],
  history: [],
};

const REGISTERED: PostJudgment = {
  ...NONE,
  registered: true,
  proceduralStatus: 'PREPARING_APPEAL',
  citraDecision: 'UNDECIDED',
  judicialStatus: null,
  litigants: [
    { id: 'l1', kind: 'CITRA', partyId: null, name: 'الهيئة', position: 'UNRESOLVED', addedReason: null, draft: null },
    { id: 'l2', kind: 'OPPOSING', partyId: 'p2', name: 'Sample Opponent', position: 'UNRESOLVED', addedReason: null, draft: null },
  ],
  history: [{ fromStatus: null, toStatus: 'PREPARING_APPEAL', changedAt: '2025-04-21T08:00:00Z' }],
};

const fetchMock = vi.fn();

function show(permissions: string[]) {
  const auth = { state: { status: 'signedIn', me: { permissions } } } as never;
  return render(
    <MemoryRouter>
      <LocaleProvider>
        <AuthContext.Provider value={auth}>
          <PostJudgmentPanel judgmentId="j1" judgmentDate="2025-04-20" />
        </AuthContext.Provider>
      </LocaleProvider>
    </MemoryRouter>,
  );
}

const sent = (call: number): unknown => JSON.parse((fetchMock.mock.calls[call]?.[1] as RequestInit).body as string);

describe('PostJudgmentPanel', () => {
  beforeEach(() => {
    window.localStorage.setItem('lawdesk.locale', 'en');
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
  });

  it('asks for confirmation before starting a record', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(NONE)).mockResolvedValueOnce(jsonResponse(REGISTERED, 201));
    const user = userEvent.setup();
    show(['JUDGMENT_VIEW', 'JUDGMENT_MANAGE']);

    await user.click(await screen.findByRole('button', { name: 'Start the post-judgment record' }));
    expect(fetchMock).toHaveBeenCalledTimes(1);
    await user.click(screen.getByRole('button', { name: 'Confirm and start' }));

    expect(await screen.findAllByText('Appeal being prepared')).not.toHaveLength(0);
    expect(screen.getByText('Not decided')).toBeInTheDocument();
    expect(screen.getByText(/No period or end date is calculated/)).toBeInTheDocument();
    expect(screen.getByText('Not determined')).toBeInTheDocument();
    expect(screen.queryByText(/period open/i)).not.toBeInTheDocument();
  });

  it('saves each litigant’s own start date', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(REGISTERED)).mockResolvedValueOnce(jsonResponse(REGISTERED));
    const user = userEvent.setup();
    show(['JUDGMENT_VIEW', 'JUDGMENT_MANAGE']);

    const opponent = await screen.findByRole('listitem', { name: 'Opponent: Sample Opponent' });
    await user.click(within(opponent).getByRole('button', { name: 'Record the period start' }));
    await user.selectOptions(within(opponent).getByLabelText('Counted from'), 'NOTIFICATION');
    const start = within(opponent).getByLabelText('Start date');
    await user.clear(start);
    await user.type(start, '2025-05-02');
    await user.click(within(opponent).getByRole('button', { name: 'Save draft' }));

    expect(String(fetchMock.mock.calls[1]?.[0])).toBe('/api/v1/judgments/j1/post-judgment/litigants/l2/deadline-draft');
    expect(sent(1)).toEqual({ startOn: '2025-05-02', startBasis: 'NOTIFICATION', note: null, version: null });
  });

  it('offers no editing without the judgment permission', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse(REGISTERED));
    show(['JUDGMENT_VIEW']);

    expect(await screen.findByRole('listitem', { name: 'Opponent: Sample Opponent' })).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });

  it('explains why a judgment cannot get a record', async () => {
    fetchMock.mockResolvedValueOnce(jsonResponse({ ...NONE, blockedBy: 'JUDGMENT_ALREADY_FINAL' }));
    show(['JUDGMENT_VIEW', 'JUDGMENT_MANAGE']);

    expect(await screen.findByText(/already recorded as final/)).toBeInTheDocument();
    expect(screen.queryByRole('button')).not.toBeInTheDocument();
  });
});
