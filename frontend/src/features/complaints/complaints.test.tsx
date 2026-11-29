import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter, Route, Routes } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { jsonResponse } from '../../test/http';
import type { Complaint } from './api';
import { ComplaintPage } from './ComplaintPage';
import { ComplaintsPage } from './ComplaintsPage';

/** LD-064: the complaint screens. Synthetic data only. */
const COMPLAINT: Complaint = {
  summary: {
    id: 'k1',
    internalNumber: 'CMP-2025-00001',
    prosecutionNumber: null,
    prosecutionYear: null,
    prosecution: 'Test prosecution',
    submittedOn: '2025-03-10',
    status: 'ARCHIVED',
    researcherId: 'm1',
    researcherName: 'Test Researcher',
  },
  incidentSummary: 'Test incident',
  incidentOn: '2025-03-01',
  legalQualification: 'Test only',
  version: 3,
  respondents: [{ id: 'r1', name: 'Sample Respondent', kind: 'PERSON', identifier: null, removedReason: null }],
  access: [],
  history: [],
  sessions: [],
  requests: [],
  documents: [],
  archive: { reason: 'Test reason', decidedOn: '2025-04-01', authorityKnewOn: '2025-04-02', decisionDocumentId: 'd1' },
  grievance: { decision: 'NO_GRIEVANCE', reason: 'x', approverName: 'Sample Approver', decidedOn: '2025-04-05' },
  referral: null,
};

const fetchMock = vi.fn((url: string, init?: RequestInit) => {
  if (url.startsWith('/api/v1/cases/members')) return Promise.resolve(jsonResponse([{ id: 'm1', displayName: 'Test Researcher' }]));
  if (url.startsWith('/api/v1/courts')) return Promise.resolve(jsonResponse({ items: [], page: 0, totalPages: 0 }));
  if (url.startsWith('/api/v1/complaint-alerts')) return Promise.resolve(jsonResponse({}, 403));
  if (url.startsWith('/api/v1/complaints?')) return Promise.resolve(jsonResponse({}, 403));
  if (init?.method === 'POST') {
    return Promise.resolve(jsonResponse({ ...COMPLAINT, summary: { ...COMPLAINT.summary, status: 'CLOSED' } }));
  }
  return Promise.resolve(jsonResponse(COMPLAINT));
});

const show = (path: string) =>
  render(
    <MemoryRouter initialEntries={[path]}>
      <LocaleProvider>
        <Routes>
          <Route path="/complaints" element={<ComplaintsPage />} />
          <Route path="/complaints/:id" element={<ComplaintPage />} />
        </Routes>
      </LocaleProvider>
    </MemoryRouter>,
  );

describe('complaints', () => {
  beforeEach(() => {
    window.localStorage.setItem('lawdesk.locale', 'en');
    fetchMock.mockClear();
    vi.stubGlobal('fetch', fetchMock);
  });

  it('tells a user outside the legal department that complaints are not for them', async () => {
    show('/complaints');
    expect(await screen.findByText(/members of the legal department only/)).toBeInTheDocument();
  });

  it('says the grievance period is not calculated and closes after a decision not to file one', async () => {
    const user = userEvent.setup();
    show('/complaints/k1');

    expect(await screen.findByText(/grievance period is not calculated/)).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Close the complaint' }));

    expect(await screen.findByRole('heading', { level: 1, name: 'CMP-2025-00001 — Closed' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Attach a document' })).not.toBeInTheDocument();
  });
});
