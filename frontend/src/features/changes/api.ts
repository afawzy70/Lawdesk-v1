import { api } from '../../api/http';

/** LD-073: a researcher asks for a change; the system administrator approves or rejects it. */
export type ChangeKind = 'EDIT' | 'HIDE' | 'RESTORE';
export type ChangeTargetType = 'CASE' | 'PROCEEDING' | 'PARTY' | 'DOCUMENT';
export type ChangeStatus = 'PENDING' | 'APPROVED' | 'REJECTED' | 'WITHDRAWN';

export interface ChangeLine {
  field: string;
  current: string;
  proposed: string;
  currentLabel: string | null;
  proposedLabel: string | null;
}

export interface ChangeRequest {
  id: string;
  number: number;
  kind: ChangeKind;
  targetType: ChangeTargetType;
  targetId: string;
  caseId: string;
  caseReferenceNo: string;
  changes: ChangeLine[] | null;
  reason: string;
  supportingDocumentId: string | null;
  status: ChangeStatus;
  requestedBy: string;
  requestedByName: string;
  requestedAt: string;
  decidedBy: string | null;
  decidedAt: string | null;
  decisionReason: string | null;
  appliedAt: string | null;
  lastApplyError: string | null;
  targetChanged: boolean;
}

export interface ChangeRequestPage {
  items: ChangeRequest[];
  page: number;
  size: number;
  totalItems: number;
  totalPages: number;
}

export interface ChangeEvent {
  id: number;
  requestId: string;
  number: number;
  event: string;
  actorId: string | null;
  at: string;
  note: string | null;
}

export interface ChangeEventPage {
  items: ChangeEvent[];
  totalItems: number;
  totalPages: number;
}

export interface HiddenItem {
  targetType: ChangeTargetType;
  id: string;
  hiddenAt: string;
  openRequestId: string | null;
  mayRequest: boolean;
}

export interface NewChangeRequest {
  kind: ChangeKind;
  targetType: ChangeTargetType;
  targetId: string;
  caseId: string;
  changes?: { field: string; proposed: string }[];
  reason: string;
  supportingDocumentId?: string | null;
}

/** The fields a request may name for each kind of record: the white list of the backend. */
export const EDITABLE_FIELDS: Record<'CASE' | 'PROCEEDING', readonly string[]> = {
  CASE: ['title', 'subject', 'openedOn'],
  PROCEEDING: ['courtId', 'courtCaseNumber', 'courtCaseYear', 'filingDate'],
};

export const mayRequestChange = async (caseId: string, signal?: AbortSignal): Promise<{ mayRequest: boolean }> => {
  const answer = await api<{ mayRequest?: boolean }>(
    `/api/v1/change-requests/eligibility?caseId=${encodeURIComponent(caseId)}`,
    signal === undefined ? {} : { signal },
  );
  return { mayRequest: answer.mayRequest === true };
};

export const submitChangeRequest = (body: NewChangeRequest): Promise<ChangeRequest> =>
  api('/api/v1/change-requests', { method: 'POST', body });

export const listChangeRequests = async (
  params: { status?: string; caseId?: string; mine?: boolean; page?: number },
  signal?: AbortSignal,
): Promise<ChangeRequestPage> => {
  const query = new URLSearchParams();
  if (params.status !== undefined && params.status !== '') query.set('status', params.status);
  if (params.caseId !== undefined) query.set('caseId', params.caseId);
  if (params.mine === true) query.set('mine', 'true');
  query.set('page', String(params.page ?? 0));
  const page = await api<ChangeRequestPage>(`/api/v1/change-requests?${query.toString()}`, signal === undefined ? {} : { signal });
  return { ...page, items: Array.isArray(page.items) ? page.items : [] };
};

export const withdrawChangeRequest = (id: string): Promise<undefined> =>
  api(`/api/v1/change-requests/${encodeURIComponent(id)}/withdraw`, { method: 'POST', body: {} });

export const approveChangeRequest = (id: string, acknowledgeConflict: boolean): Promise<ChangeRequest> =>
  api(`/api/v1/change-requests/${encodeURIComponent(id)}/approve`, { method: 'POST', body: { acknowledgeConflict } });

export const rejectChangeRequest = (id: string, reason: string): Promise<ChangeRequest> =>
  api(`/api/v1/change-requests/${encodeURIComponent(id)}/reject`, { method: 'POST', body: { reason } });

export const listChangeLog = (page: number, signal?: AbortSignal): Promise<ChangeEventPage> =>
  api(`/api/v1/change-requests-log?page=${String(page)}`, signal === undefined ? {} : { signal });

export const listHiddenItems = async (caseId: string, signal?: AbortSignal): Promise<HiddenItem[]> => {
  const items = await api<HiddenItem[]>(`/api/v1/cases/${encodeURIComponent(caseId)}/hidden-items`, signal === undefined ? {} : { signal });
  return Array.isArray(items) ? items : [];
};

export const setDirectSupervisor = (userId: string, supervisorId: string | null): Promise<undefined> =>
  api(`/api/v1/users/${encodeURIComponent(userId)}/direct-supervisor`, { method: 'PUT', body: { supervisorId } });

export const supportingDocumentUrl = (id: string): string =>
  `/api/v1/change-requests/${encodeURIComponent(id)}/supporting-document`;
