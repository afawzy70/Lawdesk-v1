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
  position: 'UNRESOLVED' | 'APPEALED';
  addedReason: string | null;
  draft: PeriodDraft | null;
}

export interface AppealDecision {
  decision: 'APPEAL' | 'NOT_APPEAL';
  reason: string | null;
  approverName: string | null;
  decidedOn: string;
}

export interface Appeal {
  id: string;
  litigantId: string;
  appealType: 'APPEAL' | 'CASSATION';
  proceedingId: string;
  courtCaseNumber: string;
  courtCaseYear: number;
  courtNameAr: string;
  courtNameEn: string;
  circuitName: string | null;
  filedOn: string;
  citraCapacity: 'APPELLANT' | 'RESPONDENT';
  note: string | null;
  status: 'FILED' | 'VOID';
  voidReason: string | null;
  version: number;
  documents: { documentId: string; title: string }[];
}

export type ProceduralStatus = 'AWAITING_APPEAL_PERIOD' | 'PREPARING_APPEAL' | 'UNDER_APPEAL' | 'UNDER_CASSATION';

export interface PostJudgment {
  judgmentId: string;
  registered: boolean;
  blockedBy: string | null;
  appealType: 'APPEAL' | 'CASSATION' | null;
  proceduralStatus: ProceduralStatus | null;
  citraDecision: 'UNDECIDED' | 'APPEAL' | 'NOT_APPEAL' | null;
  /** Only a recorded filing is stated; whether a period is open or the judgment is final is never determined. */
  judicialStatus: 'APPEAL_FILED' | null;
  litigants: Litigant[];
  candidates: { partyId: string; name: string }[];
  history: { fromStatus: string | null; toStatus: ProceduralStatus; changedAt: string }[];
  decisions: AppealDecision[];
  appeals: Appeal[];
  linkable: { proceedingId: string; courtCaseNumber: string; courtCaseYear: number; filingDate: string }[];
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

export const recordDecision = (
  judgmentId: string,
  body: { decision: AppealDecision['decision']; reason: string | null; approverName: string | null; decidedOn: string },
) => api<PostJudgment>(`${base(judgmentId)}/decisions`, { method: 'POST', body });

export interface AppealInput {
  litigantId: string;
  existingProceedingId?: string;
  courtId?: string | undefined;
  courtCaseNumber?: string;
  courtCaseYear?: number | null;
  filedOn?: string | null;
  circuitId?: string;
  note?: string | null;
}

export const recordAppeal = (judgmentId: string, body: AppealInput) =>
  api<PostJudgment>(`${base(judgmentId)}/appeals`, { method: 'POST', body });

export const voidAppeal = (judgmentId: string, appealId: string, reason: string, version: number) =>
  api<PostJudgment>(`${base(judgmentId)}/appeals/${appealId}/void`, { method: 'POST', body: { reason, version } });

export const addAppealDocument = (judgmentId: string, appealId: string, documentId: string) =>
  api<PostJudgment>(`${base(judgmentId)}/appeals/${appealId}/documents`, { method: 'POST', body: { documentId } });

export const removeAppealDocument = (judgmentId: string, appealId: string, documentId: string) =>
  api<PostJudgment>(`${base(judgmentId)}/appeals/${appealId}/documents/${documentId}`, { method: 'DELETE' });
