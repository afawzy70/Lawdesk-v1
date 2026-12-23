import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { aCase, jsonResponse, problem, renderCases, scriptedFetch } from './testSupport';

const CASE = aCase({ primaryMember: { id: 'm1', displayName: 'Sara Specialist' } });
const API = `/api/v1/cases/${CASE.id}`;

const hearing = (id: string, hearingDate: string, status: string, decision: string | null = null) => ({
  id, caseId: CASE.id, caseReferenceNo: CASE.referenceNo, caseTitle: CASE.title, proceedingId: 'p1', stage: 'FIRST_INSTANCE',
  courtId: 'c', courtCode: 'FI', courtNameAr: 'محكمة', courtNameEn: 'Sample Court', courtCaseNumber: '100', courtCaseYear: 2023,
  hearingDate, hearingTime: null, purpose: 'OTHER', notes: null, status, decision, adjournedFromId: null, nextHearingId: null,
  awaitingResult: false, version: 0, createdAt: '2020-01-01T08:00:00Z', updatedAt: '2020-01-01T08:00:00Z', chamber: null,
  kind: 'COURT', judgeOrExpert: null, responsibleMemberId: null, responsibleMemberName: null, attendees: null,
  proceedingsSummary: null, opponentsRequests: null, requiredAction: null, adjournmentReason: null, noNextDate: false,
  noNextDateReason: null, followUp: false,
});
const page = (items: unknown[]) => jsonResponse({ items, page: 0, size: 100, totalItems: items.length, totalPages: 1 });
const proceeding = {
  id: 'p1', caseId: CASE.id, stage: 'FIRST_INSTANCE', courtId: 'c', courtCode: 'FI', courtNameAr: 'محكمة', courtNameEn: 'Sample Court',
  courtCaseNumber: '100', courtCaseYear: 2023, filingDate: '2023-01-10', parentProceedingId: null, hasJudgment: false, version: 0,
  createdAt: '2023-01-10T08:00:00Z', updatedAt: '2023-01-10T08:00:00Z',
};

function serve(over: { hearings?: unknown[] | 'forbidden'; documents?: unknown[] | 'forbidden' } = {}) {
  scriptedFetch((request) => {
    const path = new URL(request.url, 'http://localhost').pathname;
    if (path === API) return jsonResponse(CASE);
    if (path === `${API}/parties`) return jsonResponse([{ partyId: 'x', kind: 'PERSON', name: 'Ahmed Hassan', role: 'CLIENT', addedAt: '2026-03-01T09:00:00Z' }]);
    if (path === `${API}/proceedings`) return page([proceeding]);
    if (path === `${API}/hearings`) return over.hearings === 'forbidden' ? problem(403) : page(over.hearings ?? []);
    if (path === `${API}/documents`) return over.documents === 'forbidden' ? problem(403) : page(over.documents ?? []);
    if (path === `${API}/timeline`) return page([]);
    return problem(500);
  });
}

describe('the simple case view (LD-072)', () => {
  it('shows the basic data, the parties, the court and the stages', async () => {
    serve();
    renderCases(`/cases/${CASE.id}`);
    const basic = await screen.findByRole('group', { name: 'Basic data' });
    expect(await within(basic).findByText('Sample Court')).toBeInTheDocument();
    expect(within(basic).getByText('Sara Specialist')).toBeInTheDocument();
    expect(within(basic).getByText('Open')).toHaveAttribute('data-status', 'OPEN');
    const parties = screen.getByRole('group', { name: 'Parties' });
    expect(await within(parties).findByText(/Ahmed Hassan/)).toBeInTheDocument();
    const stages = screen.getByRole('group', { name: 'Case stages' });
    expect(await within(stages).findByText(/100\/2023/)).toBeInTheDocument();
  });

  it('shows the last and next hearing and the others on request', async () => {
    serve({
      hearings: [
        hearing('a', '2020-01-10', 'HELD'),
        hearing('b', '2020-02-10', 'ADJOURNED', 'Adjourned for reply'),
        hearing('c', '2099-12-30', 'SCHEDULED'),
      ],
    });
    renderCases(`/cases/${CASE.id}`);
    const hearings = await screen.findByRole('group', { name: 'Hearings' });
    expect(await within(hearings).findByText(/Adjourned for reply/)).toBeInTheDocument();
    expect(within(hearings).getByText(/30\/12\/2099/)).toBeInTheDocument();
    const user = userEvent.setup();
    await user.click(within(hearings).getByRole('button', { name: 'Show the other hearings (1)' }));
    expect(within(hearings).getAllByRole('listitem')).toHaveLength(1);
    await user.click(within(hearings).getByRole('button', { name: 'Hide the other hearings' }));
    expect(within(hearings).queryAllByRole('listitem')).toHaveLength(0);
  });

  it('lists the documents with a download link, and says when a section is not available', async () => {
    serve({
      hearings: 'forbidden',
      documents: [{ id: 'd1', title: 'Statement of claim', createdAt: '2026-03-02T10:00:00Z' }],
    });
    renderCases(`/cases/${CASE.id}`);
    const documents = await screen.findByRole('group', { name: 'Documents' });
    expect(await within(documents).findByText(/Statement of claim/)).toBeInTheDocument();
    expect(within(documents).getByRole('link', { name: 'Download Statement of claim' })).toHaveAttribute('href', '/api/v1/documents/d1/content');
    const hearings = screen.getByRole('group', { name: 'Hearings' });
    expect(await within(hearings).findByText('This section is not available to you.')).toBeInTheDocument();
  });
});
