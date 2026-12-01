import { api } from '../../api/http';

/** LD-068: the review of a case, the cases waiting for it and the period after which one is late. */
export type ReviewState = 'NONE' | 'PENDING' | 'APPROVED' | 'RETURNED';
export const IMPORTANCE = ['LOW', 'NORMAL', 'HIGH', 'CRITICAL'] as const;
export type Importance = (typeof IMPORTANCE)[number];

export interface ReviewStep {
  id: string;
  action: 'SUBMITTED' | 'APPROVED' | 'RETURNED';
  note: string | null;
  importance: Importance | null;
  actedAt: string;
  actedByName: string;
}

export interface Review {
  state: ReviewState;
  submissionId: string | null;
  canSubmit: boolean;
  canDecide: boolean;
  ownSubmission: boolean;
  importance: Importance | null;
  riskAssessed: boolean;
  history: ReviewStep[];
}

export interface QueuedCase {
  caseId: string;
  referenceNo: string;
  title: string;
  state: 'PENDING' | 'RETURNED';
  since: string;
  byName: string;
}

export interface QueuePage {
  items: QueuedCase[];
  page: number;
  totalItems: number;
  totalPages: number;
}

const base = (caseId: string) => `/api/v1/cases/${encodeURIComponent(caseId)}/review`;
const QUEUE = '/api/v1/case-reviews';

export function getReview(caseId: string, signal?: AbortSignal): Promise<Review> {
  return api(base(caseId), signal === undefined ? {} : { signal });
}

export function submitForReview(caseId: string, note: string | null): Promise<Review> {
  return api(`${base(caseId)}/submissions`, { method: 'POST', body: { note } });
}

export function decideReview(
  caseId: string,
  body: { submissionId: string; decision: 'APPROVE' | 'RETURN'; importance: Importance | null; note: string | null },
): Promise<Review> {
  return api(`${base(caseId)}/decisions`, { method: 'POST', body });
}

export function getQueue(state: string, page: number, signal: AbortSignal): Promise<QueuePage> {
  return api(`${QUEUE}?state=${state}&page=${String(page)}&size=20`, { signal });
}

export function getReviewSettings(signal: AbortSignal): Promise<{ lateAfterDays: number | null }> {
  return api(`${QUEUE}/settings`, { signal });
}

export function saveReviewSettings(lateAfterDays: number | null): Promise<unknown> {
  return api(`${QUEUE}/settings`, { method: 'PUT', body: { lateAfterDays } });
}
