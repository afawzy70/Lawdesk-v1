import { api } from '../../api/http';

/** The post-judgment record of a judgment (LD-061). Facts and drafts only: the server holds no end date. */
export interface PeriodDraft {
  id: string;
  startOn: string;
  startBasis: 'JUDGMENT_DATE' | 'NOTIFICATION';
  note: string | null;
  legalBasisStatus: 'UNAPPROVED';
  version: number;
}

export interface Litigant {
  id: string;
  kind: 'CITRA' | 'OPPOSING';
  partyId: string | null;
  name: string;
  position: 'UNRESOLVED';
  addedReason: string | null;
  draft: PeriodDraft | null;
}

export interface PostJudgment {
  judgmentId: string;
  registered: boolean;
  blockedBy: string | null;
  appealType: 'APPEAL' | 'CASSATION' | null;
  proceduralStatus: 'AWAITING_APPEAL_PERIOD' | 'PREPARING_APPEAL' | null;
  citraDecision: 'UNDECIDED' | null;
  /** Always null so far: no legal position is determined. */
  judicialStatus: null;
  litigants: Litigant[];
  candidates: { partyId: string; name: string }[];
  history: { fromStatus: string | null; toStatus: 'AWAITING_APPEAL_PERIOD' | 'PREPARING_APPEAL'; changedAt: string }[];
}

const base = (judgmentId: string) => `/api/v1/judgments/${judgmentId}/post-judgment`;

export const getPostJudgment = (judgmentId: string, signal: AbortSignal) => api<PostJudgment>(base(judgmentId), { signal });

export const registerPostJudgment = (judgmentId: string) => api<PostJudgment>(base(judgmentId), { method: 'POST' });

export const addLitigant = (judgmentId: string, partyId: string, reason: string) =>
  api<PostJudgment>(`${base(judgmentId)}/litigants`, { method: 'POST', body: { partyId, reason } });

export const savePeriodDraft = (
  judgmentId: string,
  litigantId: string,
  body: { startOn: string; startBasis: PeriodDraft['startBasis']; note: string | null; version: number | null },
) => api<PostJudgment>(`${base(judgmentId)}/litigants/${litigantId}/deadline-draft`, { method: 'PUT', body });

export const voidPeriodDraft = (judgmentId: string, litigantId: string, reason: string, version: number) =>
  api<PostJudgment>(`${base(judgmentId)}/litigants/${litigantId}/deadline-draft/void`, { method: 'POST', body: { reason, version } });
