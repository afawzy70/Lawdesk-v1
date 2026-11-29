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
  decisions: [],
  appeals: [],
  linkable: [],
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
          <PostJudgmentPanel judgmentId="j1" judgmentDate="2025-04-20" caseId="c1" />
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

  it('records a decision not to appeal with its reason and approver, and says it is not finality', async () => {
    const decided: PostJudgment = {
      ...REGISTERED,
      citraDecision: 'NOT_APPEAL',
      decisions: [{ decision: 'NOT_APPEAL', reason: 'no ground', approverName: 'Sample Approver', decidedOn: '2025-04-25' }],
    };
    fetchMock.mockResolvedValueOnce(jsonResponse(REGISTERED)).mockResolvedValueOnce(jsonResponse(decided));
    const user = userEvent.setup();
    show(['JUDGMENT_VIEW', 'JUDGMENT_MANAGE']);

    await user.click(await screen.findByRole('button', { name: 'Record a decision' }));
    await user.type(screen.getByLabelText('Reason for not appealing'), 'no ground');
    await user.type(screen.getByLabelText('Approved by'), 'Sample Approver');
    await user.type(screen.getByLabelText('Decision date'), '2025-04-25');
    await user.click(screen.getByRole('button', { name: 'Save decision' }));

    expect(await screen.findByText(/approved by Sample Approver/)).toBeInTheDocument();
    expect(sent(1)).toEqual({ decision: 'NOT_APPEAL', reason: 'no ground', approverName: 'Sample Approver', decidedOn: '2025-04-25' });
    expect(screen.getByText('A decision not to appeal does not make the judgment final.')).toBeInTheDocument();
    // the authority decided not to appeal, and without the right to record proceedings there is nothing to link
    expect(screen.queryByRole('button', { name: 'Record an appeal' })).not.toBeInTheDocument();
  });

  it('shows each appeal with the authority’s capacity and links an existing next-level proceeding', async () => {
    const linkable: PostJudgment = {
      ...REGISTERED,
      linkable: [{ proceedingId: 'p9', courtCaseNumber: '55', courtCaseYear: 2025, filingDate: '2025-05-03' }],
    };
    const filed: PostJudgment = {
      ...REGISTERED,
      proceduralStatus: 'UNDER_APPEAL',
      judicialStatus: 'APPEAL_FILED',
      appeals: [
        {
          id: 'a1',
          litigantId: 'l2',
          appealType: 'APPEAL',
          proceedingId: 'p9',
          courtCaseNumber: '55',
          courtCaseYear: 2025,
          courtNameAr: 'محكمة',
          courtNameEn: 'Appeal Court',
          circuitName: null,
          filedOn: '2025-05-03',
          citraCapacity: 'RESPONDENT',
          note: null,
          status: 'FILED',
          voidReason: null,
          version: 0,
          documents: [],
        },
      ],
    };
    fetchMock.mockResolvedValueOnce(jsonResponse(linkable)).mockResolvedValueOnce(jsonResponse(filed));
    const user = userEvent.setup();
    show(['JUDGMENT_VIEW', 'JUDGMENT_MANAGE']);

    await user.click(await screen.findByRole('button', { name: 'Record an appeal' }));
    await user.selectOptions(screen.getByLabelText('Appealing party'), 'l2');
    await user.click(screen.getByRole('button', { name: 'Save appeal' }));

    expect(await screen.findByText('The authority’s capacity: respondent to the appeal')).toBeInTheDocument();
    expect(sent(1)).toEqual({ litigantId: 'l2', existingProceedingId: 'p9', note: null });
    expect(screen.getByText('Appeal filed')).toBeInTheDocument();
    expect(screen.getAllByText('Under appeal')).not.toHaveLength(0);
  });
});
