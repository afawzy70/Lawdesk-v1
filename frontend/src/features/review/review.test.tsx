import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { ADMIN, fakeApi } from '../../test/api';
import { jsonResponse } from '../../test/http';
import { AuthContext } from '../auth/AuthContext';
import type { Review } from './api';
import { CaseReviewSection } from './CaseReviewSection';
import { ReviewQueuePage } from './ReviewQueuePage';

/** LD-068: sending, approving and returning a case, and the list of cases waiting. */

vi.setConfig({ testTimeout: 20_000 });

const REVIEW = '/api/v1/cases/c1/review';
const SETTINGS = '/api/v1/case-reviews/settings';
const review = (o: Partial<Review> = {}): Review => ({
  state: 'PENDING', submissionId: 's1', canSubmit: false, canDecide: true, ownSubmission: false, importance: null,
  riskAssessed: false,
  history: [{ id: 's1', action: 'SUBMITTED', note: null, importance: null, actedAt: '2026-02-03T08:00:00Z', actedByName: 'Sara' }],
  ...o,
});
const failure = (status: number) => () =>
  new Response(JSON.stringify({ status }), { status, headers: { 'Content-Type': 'application/problem+json' } });

function show(element: React.ReactElement, roles: string[] = ['ADMIN']) {
  return render(
    <MemoryRouter initialEntries={['/?lang=en']}>
      <LocaleProvider>
        <AuthContext.Provider
          value={{
            state: { status: 'signedIn', me: { ...ADMIN, roles } },
            signIn: () => Promise.resolve(true), signOut: () => Promise.resolve(), refresh: () => Promise.resolve(),
          }}
        >
          {element}
        </AuthContext.Provider>
      </LocaleProvider>
    </MemoryRouter>,
  );
}

const bodies = (api: ReturnType<typeof fakeApi>, method: string) =>
  api.mock.calls.filter(([, init]) => init?.method === method).map(([url, init]) => [url, JSON.parse(init?.body as string) as Record<string, unknown>] as const);

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=tok; path=/';
});

describe('the review of a case', () => {
  const section = (onChanged = vi.fn()) => <CaseReviewSection caseId="c1" generation={0} onChanged={onChanged} />;

  it('asks for the importance before approving, then sends it with the sending it read', async () => {
    const api = fakeApi({ routes: {
      [`GET ${REVIEW}`]: () => jsonResponse(review()),
      [`POST ${REVIEW}/decisions`]: () => jsonResponse(review({
        state: 'APPROVED', canDecide: false, submissionId: null,
        history: [{ id: 's2', action: 'APPROVED', note: 'ok', importance: 'HIGH', actedAt: '2026-02-04T08:00:00Z', actedByName: 'Nada' }],
      })),
    } });
    vi.stubGlobal('fetch', api);
    const onChanged = vi.fn();
    const user = userEvent.setup();
    show(section(onChanged));
    expect(await screen.findByText('Waiting for review')).toBeInTheDocument();
    expect(screen.getByText(/No risk assessment is recorded/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Approve the case' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Choose the importance');
    await user.selectOptions(screen.getByLabelText('Importance of the case'), 'HIGH');
    await user.type(screen.getByLabelText(/^Notes/), ' ok ');
    await user.click(screen.getByRole('button', { name: 'Approve the case' }));
    expect(await screen.findByText('The case is approved.')).toBeInTheDocument();
    expect(screen.getByRole('list', { name: 'Review history' })).toHaveTextContent('Approved — Nada — 04/02/2026 — High');
    expect(bodies(api, 'POST')).toEqual([[`${REVIEW}/decisions`, { submissionId: 's1', decision: 'APPROVE', importance: 'HIGH', note: 'ok' }]]);
    expect(onChanged).toHaveBeenCalledTimes(1);
  });

  it('returns a case only with what is missing, and offers no approval of one’s own sending', async () => {
    const api = fakeApi({ routes: {
      [`GET ${REVIEW}`]: () => jsonResponse(review({ ownSubmission: true, riskAssessed: true })),
      [`POST ${REVIEW}/decisions`]: () => jsonResponse(review({ state: 'RETURNED', canDecide: false, canSubmit: true })),
    } });
    vi.stubGlobal('fetch', api);
    const user = userEvent.setup();
    show(section());
    await screen.findByText(/somebody else approves it/);
    expect(screen.queryByRole('button', { name: 'Approve the case' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Return for completion' }));
    expect(screen.getByRole('alert')).toHaveTextContent('Write what is missing');
    await user.type(screen.getByLabelText(/^Notes/), 'no claim sheet');
    await user.click(screen.getByRole('button', { name: 'Return for completion' }));
    expect(await screen.findByText('The case was returned.')).toBeInTheDocument();
    expect(bodies(api, 'POST')[0]?.[1]).toMatchObject({ decision: 'RETURN', note: 'no claim sheet', importance: null });
  });

  it('sends a returned case again', async () => {
    const api = fakeApi({ routes: {
      [`GET ${REVIEW}`]: () => jsonResponse(review({ state: 'RETURNED', canDecide: false, canSubmit: true, submissionId: null })),
      [`POST ${REVIEW}/submissions`]: () => jsonResponse(review({ canDecide: false })),
    } });
    vi.stubGlobal('fetch', api);
    const user = userEvent.setup();
    show(section());
    await user.click(await screen.findByRole('button', { name: 'Send for review' }));
    expect(await screen.findByText('Sent for review.')).toBeInTheDocument();
    expect(bodies(api, 'POST')).toEqual([[`${REVIEW}/submissions`, { note: null }]]);
  });

  it.each([
    [409, 'The case changed meanwhile'],
    [403, 'You may not do this'],
    [422, 'not possible in the current state'],
    [500, 'could not be saved'],
  ])('says why a refused step (%i) was refused', async (status, text) => {
    vi.stubGlobal('fetch', fakeApi({ routes: {
      [`GET ${REVIEW}`]: () => jsonResponse(review({ importance: 'LOW' })),
      [`POST ${REVIEW}/decisions`]: failure(status),
    } }));
    const user = userEvent.setup();
    show(section());
    await user.click(await screen.findByRole('button', { name: 'Approve the case' }));
    expect(await screen.findByRole('alert')).toHaveTextContent(text);
  });

  it('shows nothing when the review cannot be read', async () => {
    const api = fakeApi({ routes: { [`GET ${REVIEW}`]: failure(500) } });
    vi.stubGlobal('fetch', api);
    show(section());
    await waitFor(() => { expect(api).toHaveBeenCalled(); });
    expect(screen.queryByRole('heading')).not.toBeInTheDocument();
  });
});

describe('the cases waiting for review', () => {
  const page = (items: unknown[], totalPages = 1) => () => jsonResponse({ items, page: 0, totalItems: items.length, totalPages });
  const row = { caseId: 'c1', referenceNo: 'LD-2026-00001', title: 'A claim', state: 'PENDING', since: '2026-02-03T08:00:00Z', byName: 'Sara' };

  it('lists them, moves between pages and saves the late period', async () => {
    const api = fakeApi({ routes: {
      'GET /api/v1/case-reviews?state=PENDING&page=0&size=20': page([row], 2),
      'GET /api/v1/case-reviews?state=PENDING&page=1&size=20': page([{ ...row, caseId: 'c2', referenceNo: 'LD-2026-00002' }], 2),
      'GET /api/v1/case-reviews?state=RETURNED&page=0&size=20': page([]),
      [`GET ${SETTINGS}`]: () => jsonResponse({ lateAfterDays: null }),
      [`PUT ${SETTINGS}`]: () => jsonResponse({ lateAfterDays: 4 }),
    } });
    vi.stubGlobal('fetch', api);
    const user = userEvent.setup();
    show(<ReviewQueuePage />, ['LEGAL_MANAGER']);
    expect(await screen.findByRole('link', { name: 'LD-2026-00001' })).toHaveAttribute('href', '/cases/c1?lang=en');
    await user.click(screen.getByRole('button', { name: 'Next' }));
    expect(await screen.findByRole('link', { name: 'LD-2026-00002' })).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Previous' }));
    await user.selectOptions(screen.getByLabelText('Show'), 'RETURNED');
    expect(await screen.findByText('No case is in this state.')).toBeInTheDocument();
    await user.type(screen.getByLabelText('Days before a review is late'), '4');
    await user.click(screen.getByRole('button', { name: 'Save the period' }));
    expect(await screen.findByText('Saved.')).toBeInTheDocument();
    expect(bodies(api, 'PUT')).toEqual([[SETTINGS, { lateAfterDays: 4 }]]);
  });

  it('reports a failed save and a failed list, and hides the period from others', async () => {
    vi.stubGlobal('fetch', fakeApi({ routes: {
      [`GET ${SETTINGS}`]: () => jsonResponse({ lateAfterDays: 3 }),
      [`PUT ${SETTINGS}`]: failure(500),
    } }));
    const user = userEvent.setup();
    const view = show(<ReviewQueuePage />);
    expect(await screen.findByRole('alert')).toHaveTextContent('The list could not be loaded');
    await user.clear(await screen.findByLabelText('Days before a review is late'));
    await user.click(screen.getByRole('button', { name: 'Save the period' }));
    expect(await screen.findByText('The period could not be saved.')).toBeInTheDocument();
    view.unmount();
    show(<ReviewQueuePage />, ['SECTION_HEAD']);
    await screen.findByRole('alert');
    expect(screen.queryByRole('heading', { name: 'Late review alert' })).not.toBeInTheDocument();
  });
});
