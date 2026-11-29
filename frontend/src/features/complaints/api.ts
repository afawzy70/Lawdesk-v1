import { api } from '../../api/http';
import type { PagedResult } from '../../components/PagedSelect';

/** Prosecution complaints (LD-064). The server decides who sees which complaint. */
export const STATUSES = ['SUBMITTED', 'UNDER_INVESTIGATION', 'ARCHIVED', 'CLOSED'] as const;
export const RESPONDENT_KINDS = ['PERSON', 'ENTITY'] as const;
export const REQUEST_KINDS = ['DOCUMENTS', 'TECHNICAL_REPORT', 'WITNESSES', 'OTHER'] as const;
export const CATEGORIES = ['COMPLAINT_COPY', 'ATTACHMENT', 'MEMO', 'DECISION_COPY'] as const;

export type Status = (typeof STATUSES)[number];

export interface Summary {
  id: string;
  internalNumber: string;
  prosecutionNumber: string | null;
  prosecutionYear: number | null;
  prosecution: string;
  submittedOn: string;
  status: Status;
  researcherId: string;
  researcherName: string | null;
}

export interface Complaint {
  summary: Summary;
  incidentSummary: string;
  incidentOn: string;
  legalQualification: string;
  version: number;
  respondents: { id: string; name: string; kind: (typeof RESPONDENT_KINDS)[number]; identifier: string | null; removedReason: string | null }[];
  access: { userId: string; name: string }[];
  history: { fromStatus: Status | null; toStatus: Status; changedAt: string; changedByName: string | null }[];
  sessions: { id: string; heldOn: string; attendees: string; proceedings: string; nextOn: string | null; requiredBefore: string | null }[];
  requests: {
    id: string;
    kind: (typeof REQUEST_KINDS)[number];
    description: string;
    requestedOn: string;
    respondedOn: string | null;
    responseNote: string | null;
    version: number;
  }[];
  documents: { id: string; category: (typeof CATEGORIES)[number]; title: string; fileName: string }[];
  archive: { reason: string; decidedOn: string; authorityKnewOn: string; decisionDocumentId: string } | null;
  grievance: { decision: 'GRIEVANCE' | 'NO_GRIEVANCE'; reason: string | null; approverName: string | null; decidedOn: string } | null;
  referral: {
    referredOn: string | null;
    courtId: string | null;
    courtNameAr: string | null;
    courtNameEn: string | null;
    courtCaseNumber: string | null;
    charges: string | null;
    version: number;
    missing: ('referredOn' | 'courtId' | 'courtCaseNumber' | 'charges')[];
  } | null;
}

const BASE = '/api/v1/complaints';

export const listComplaints = (status: string, page: number, signal: AbortSignal) => {
  const query = new URLSearchParams({ page: String(page), size: '20' });
  if (status !== '') query.set('status', status);
  return api<PagedResult<Summary>>(`${BASE}?${query.toString()}`, { signal });
};

export const getComplaint = (id: string, signal: AbortSignal) => api<Complaint>(`${BASE}/${encodeURIComponent(id)}`, { signal });

export const createComplaint = (body: object) => api<Complaint>(BASE, { method: 'POST', body });

/** Every other write: it answers the complaint as it now stands. */
export const write = (id: string, path: string, method: 'POST' | 'PUT' | 'DELETE', body?: object | FormData) =>
  api<Complaint>(`${BASE}/${encodeURIComponent(id)}${path}`, body === undefined ? { method } : { method, body });

export const documentUrl = (id: string, documentId: string) => `${BASE}/${id}/documents/${documentId}/content`;
