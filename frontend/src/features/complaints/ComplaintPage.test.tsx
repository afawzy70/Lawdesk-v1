import { fireEvent, render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../api/http';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { jsonResponse } from '../../test/http';
import { AlertSettings } from './AlertSettings';
import type { Complaint } from './api';
import { ComplaintPage } from './ComplaintPage';
import { ComplaintsPage } from './ComplaintsPage';
import { failureKey } from './errors';

/** LD-064: every stage of the complaint screens. Synthetic data only. */
const BASE: Complaint = {
  summary: {
    id: 'k1',
    internalNumber: 'CMP-2025-00001',
    prosecutionNumber: '12',
    prosecutionYear: 2025,
    prosecution: 'Test prosecution',
    submittedOn: '2025-03-10',
    status: 'UNDER_INVESTIGATION',
    researcherId: 'm1',
    researcherName: 'Test Researcher',
  },
  incidentSummary: 'Test incident',
  incidentOn: '2025-03-01',
  legalQualification: 'Test only',
  version: 3,
  respondents: [
    { id: 'r1', name: 'Sample Respondent', kind: 'PERSON', identifier: 'ID-1', removedReason: null },
    { id: 'r2', name: 'Removed Entity', kind: 'ENTITY', identifier: null, removedReason: 'duplicate' },
  ],
  access: [{ userId: 'm2', name: 'Second Member' }],
  history: [{ fromStatus: null, toStatus: 'SUBMITTED', changedAt: '2025-03-10T08:00:00Z', changedByName: 'Test Researcher' }],
  sessions: [
    { id: 's1', heldOn: '2025-03-20', attendees: 'A', proceedings: 'P', nextOn: '2025-04-20', requiredBefore: 'papers' },
    { id: 's2', heldOn: '2025-03-22', attendees: 'B', proceedings: 'Q', nextOn: null, requiredBefore: null },
  ],
  requests: [
    { id: 'q1', kind: 'DOCUMENTS', description: 'open one', requestedOn: '2025-03-21', respondedOn: null, responseNote: null, version: 0 },
    { id: 'q2', kind: 'OTHER', description: 'closed one', requestedOn: '2025-03-21', respondedOn: '2025-03-25', responseNote: 'sent', version: 1 },
  ],
  documents: [{ id: 'd1', category: 'DECISION_COPY', title: 'Decision copy', fileName: 'd.pdf' }],
  archive: null,
  grievance: null,
  referral: {
    referredOn: '2025-04-01',
    courtId: null,
    courtNameAr: null,
    courtNameEn: null,
    courtCaseNumber: null,
    charges: 'Test charge',
    version: 0,
    missing: ['courtId', 'courtCaseNumber'],
  },
};

let current: Complaint = BASE;
let refuse: Response | null = null;
const writes: { url: string; method: string; body: unknown }[] = [];

const fetchMock = vi.fn((url: string, init?: RequestInit) => {
  const method = init?.method ?? 'GET';
  if (url.startsWith('/api/v1/cases/members')) return Promise.resolve(jsonResponse([{ id: 'm1', displayName: 'Test Researcher' }, { id: 'm3', displayName: 'Third Member' }]));
  if (url.startsWith('/api/v1/courts')) return Promise.resolve(jsonResponse({ items: [{ id: 'c1', nameAr: 'محكمة', nameEn: 'Test Court' }], page: 0, totalPages: 1 }));
  if (url.startsWith('/api/v1/complaint-alerts') && method === 'GET') {
    return Promise.resolve(jsonResponse({ sessionDaysBefore: 3, unansweredAfterDays: null, inactivityAfterDays: null }));
  }
  if (url.startsWith('/api/v1/complaints?')) {
    return Promise.resolve(jsonResponse({ items: [current.summary], page: 0, size: 20, totalItems: 25, totalPages: 2 }));
  }
  if (method !== 'GET') {
    writes.push({ url, method, body: init?.body instanceof FormData ? Object.fromEntries(init.body) : init?.body === undefined || init.body === null ? null : JSON.parse(init.body as string) });
    if (refuse !== null) return Promise.resolve(refuse.clone());
  }
  return Promise.resolve(jsonResponse(current));
});

const show = (path: string, locale: 'en' | 'ar' = 'en') => {
  return render(
    <MemoryRouter initialEntries={[`${path}?lang=${locale}`]}>
      <LocaleProvider>
        <Routes>
          <Route path="/complaints" element={<ComplaintsPage />} />
          <Route path="/complaints/:id" element={<ComplaintPage />} />
          <Route path="/alerts" element={<AlertSettings />} />
        </Routes>
      </LocaleProvider>
    </MemoryRouter>,
  );
};

async function submit(user: ReturnType<typeof userEvent.setup>, button: string, fill: Record<string, string> = {}) {
  await user.click(await screen.findByRole('button', { name: button }));
  const form = screen.getByRole('form', { name: button });
  for (const [label, value] of Object.entries(fill)) {
    const field = within(form).getByLabelText(label);
    if (field instanceof HTMLSelectElement) await user.selectOptions(field, value);
    else await user.type(field, value);
  }
  await user.click(within(form).getByRole('button', { name: 'Save' }));
}

describe('complaint screens', { timeout: 30_000 }, () => {
  beforeEach(() => {
    current = BASE;
    refuse = null;
    writes.length = 0;
    fetchMock.mockClear();
    vi.stubGlobal('fetch', fetchMock);
  });

  it('records each entry of the investigation stage', async () => {
    const user = userEvent.setup();
    show('/complaints/k1');
    expect(await screen.findByText(/missing: Competent court, Case number/)).toBeInTheDocument();
    expect(screen.getByText('Removed: duplicate')).toBeInTheDocument();

    await submit(user, 'Record a session', { 'Session date': '2025-03-23', 'Who attended for the authority': 'A', 'What happened': 'B' });
    await submit(user, 'Record a request', { Description: 'more', 'Request date': '2025-03-23' });
    await submit(user, 'Record the response', { 'Response date': '2025-03-24' });
    await submit(user, 'Add a party complained against', { Name: 'Another' });
    await submit(user, 'Remove', { Reason: 'mistake' });
    await submit(user, 'Give access', { Member: 'm3' });
    await submit(user, 'Record a preservation decision', {
      'Reason for preservation': 'r',
      'Decision date': '2025-04-01',
      'Date the authority learned of it': '2025-04-02',
    });
    await submit(user, 'Record the referral draft', { 'Competent court': 'c1', 'Case number': '77' });
    await submit(user, 'Edit the submission data');
    await user.click(screen.getByRole('button', { name: 'Remove access of Second Member' }));

    expect(writes.map((w) => `${w.method} ${w.url.replace('/api/v1/complaints/k1', '')}`)).toEqual([
      'POST /sessions',
      'POST /requests',
      'PUT /requests/q1/response',
      'POST /respondents',
      'POST /respondents/r1/remove',
      'POST /access',
      'POST /archive-decision',
      'PUT /referral-draft',
      'PUT ',
      'DELETE /access/m2',
    ]);
    expect(writes[0]?.body).toMatchObject({ nextOn: null, requiredBefore: null });
    expect(writes[7]?.body).toMatchObject({ courtId: 'c1', courtCaseNumber: '77', version: 0 });
  });

  it('uploads a document and explains a refusal', async () => {
    const user = userEvent.setup();
    refuse = jsonResponse({ rule: 'COMPLAINT_CLOSED' }, 422);
    show('/complaints/k1');
    await user.click(await screen.findByRole('button', { name: 'Attach a document' }));
    await user.upload(screen.getByLabelText('File'), new File(['%PDF'], 'a.pdf', { type: 'application/pdf' }));
    await user.type(screen.getByLabelText('Title (optional)'), 'T');
    // jsdom does not count an uploaded file for a required input, so the form is submitted directly.
    fireEvent.submit(screen.getByRole('form', { name: 'Attach a document' }));

    expect(await screen.findByRole('alert')).toHaveTextContent('A closed complaint cannot be changed.');
    expect(writes[0]?.body).toMatchObject({ category: 'COMPLAINT_COPY', title: 'T' });
    await user.click(screen.getByRole('button', { name: 'Cancel' }));
    await user.click(screen.getByRole('button', { name: 'Remove access of Second Member' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('A closed complaint cannot be changed.');
  });

  it('asks for the grievance decision after preservation, in Arabic', async () => {
    const user = userEvent.setup();
    current = {
      ...BASE,
      summary: { ...BASE.summary, status: 'ARCHIVED', prosecutionNumber: null },
      archive: { reason: 'سبب', decidedOn: '2025-04-01', authorityKnewOn: '2025-04-02', decisionDocumentId: 'd1' },
      referral: null,
    };
    show('/complaints/k1', 'ar');

    await screen.findByRole('heading', { level: 1 });
    await user.click(screen.getByRole('button', { name: 'تسجيل قرار التظلم' }));
    const form = screen.getByRole('form', { name: 'تسجيل قرار التظلم' });
    await user.selectOptions(within(form).getByLabelText('قرار الباحث'), 'NO_GRIEVANCE');
    await user.type(within(form).getByLabelText('تاريخ القرار'), '2025-04-05');
    await user.click(within(form).getByRole('button', { name: 'حفظ' }));

    expect(writes[0]?.body).toEqual({ decision: 'NO_GRIEVANCE', reason: null, approverName: null, decidedOn: '2025-04-05' });
    expect(screen.queryByText('مسودة الإحالة')).not.toBeInTheDocument();
  });

  it('shows a complete referral draft with its court and no decision form without a copy', async () => {
    current = {
      ...BASE,
      documents: [],
      sessions: [],
      requests: [],
      referral: { version: 0, referredOn: null, courtId: 'c1', courtNameAr: 'محكمة', courtNameEn: 'Test Court', courtCaseNumber: '9', charges: null, missing: [] },
    };
    show('/complaints/k1');
    expect(await screen.findByText(/attach the copy of the decision/)).toBeInTheDocument();
    expect(screen.getByText(/Test Court · 9/)).toBeInTheDocument();
  });

  it('reports a complaint that cannot be seen', async () => {
    fetchMock.mockImplementationOnce(() => Promise.resolve(jsonResponse({}, 404)));
    show('/complaints/zz');
    expect(await screen.findByRole('alert')).toHaveTextContent('may not see it');
  });

  it('lists, filters, pages and records a new complaint', async () => {
    const user = userEvent.setup();
    show('/complaints');
    expect(await screen.findByRole('link', { name: 'CMP-2025-00001' })).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText('Status'), 'CLOSED');
    await user.click(await screen.findByRole('button', { name: 'Next' }));
    await user.click(await screen.findByRole('button', { name: 'Previous' }));
    await submit(user, 'New complaint', {
      'Competent prosecution': 'P',
      'Submission date': '2025-03-10',
      'Date of the incident': '2025-03-01',
      'Summary of the incident': 'S',
      'Legal qualification (article and law)': 'Q',
      'Responsible researcher': 'm1',
      'First party complained against': 'X',
    });
    expect(writes[0]?.body).toMatchObject({ prosecutionYear: null, researcherId: 'm1', respondents: [{ name: 'X', kind: 'PERSON', identifier: null }] });
  });

  it('saves the alert periods, an empty one switching it off', async () => {
    const user = userEvent.setup();
    show('/alerts');
    await user.type(await screen.findByLabelText('Days without a response to a request'), '10');
    await user.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByRole('status')).toHaveTextContent('Saved.');
    expect(writes[0]?.body).toEqual({ sessionDaysBefore: 3, unansweredAfterDays: 10, inactivityAfterDays: null });
  });

  it('names every kind of refusal', () => {
    const of = (status: number, rule?: string) => failureKey(new ApiError(status, rule === undefined ? null : { rule }));
    expect([400, 403, 404, 409, 500].map((s) => of(s))).toEqual([
      'complaint.error.fields',
      'complaint.error.forbidden',
      'complaint.error.notFound',
      'complaint.error.conflict',
      'complaint.error.save',
    ]);
    expect(of(422, 'COMPLAINT_DATE_ORDER')).toBe('complaint.rule.COMPLAINT_DATE_ORDER');
    expect(of(422, 'SOMETHING_ELSE')).toBe('complaint.error.save');
    expect(of(422)).toBe('complaint.error.save');
    expect(failureKey(new Error('x'))).toBe('complaint.error.save');
  });
});
