import { api } from '../../api/http';
import { LIST_PAGE_SIZE, listAll } from '../../api/pagedList';
import type { PagedResult } from '../../components/PagedSelect';
import type { CircuitSummary } from '../courts/circuitsApi';
import type { Court } from '../courts/courtsApi';
import type { JudgmentDetailsInput, ClaimResultInput } from '../pleadings/api';

/** Proceedings, judgments and special decisions of a case (LD-019…LD-023, docs/delivery/PHASE-4-ACCEPTANCE.md). */
export const STAGES = ['FIRST_INSTANCE', 'APPEAL', 'CASSATION', 'CONSTITUTIONAL', 'ENFORCEMENT', 'GRIEVANCE'] as const;
export type Stage = (typeof STAGES)[number];

export const OUTCOMES = ['IN_FAVOUR', 'AGAINST', 'PARTIAL', 'DISMISSED', 'INADMISSIBLE', 'NO_JURISDICTION', 'OTHER'] as const;
export type Outcome = (typeof OUTCOMES)[number];

/** What a judgment means for the authority in its stage (LD-076); required when a judgment is recorded. */
export const EFFECTS_ON_AUTHORITY = ['FULLY_FOR', 'FULLY_AGAINST', 'PARTLY_AGAINST'] as const;
export type EffectOnAuthority = (typeof EFFECTS_ON_AUTHORITY)[number];

/** The capacities of the authority a stage may hold (LD-076); an appeal may hold both, for a cross appeal. */
export const STAGE_CAPACITIES = {
  FIRST_INSTANCE: ['PLAINTIFF', 'DEFENDANT', 'INTERVENER'],
  APPEAL: ['APPELLANT', 'APPELLEE'],
  CASSATION: ['PETITIONER', 'RESPONDENT'],
} as const;
export type Capacity = 'PLAINTIFF' | 'DEFENDANT' | 'INTERVENER' | 'APPELLANT' | 'APPELLEE' | 'PETITIONER' | 'RESPONDENT';

export const DECISION_TYPES = ['ENFORCEMENT_SUSPENSION', 'URGENT_MEASURE', 'OTHER'] as const;
export type DecisionType = (typeof DECISION_TYPES)[number];

export const DECISION_EFFECTS = ['GRANTED', 'PARTIALLY_GRANTED', 'REFUSED'] as const;
export type DecisionEffect = (typeof DECISION_EFFECTS)[number];

export interface Proceeding {
  id: string;
  caseId: string;
  stage: Stage;
  courtId: string;
  courtCode: string;
  courtNameAr: string;
  courtNameEn: string;
  courtCaseNumber: string;
  courtCaseYear: number;
  filingDate: string;
  parentProceedingId: string | null;
  hasJudgment: boolean;
  version: number;
  createdAt: string;
  updatedAt: string;
  /** The judicial circuit chosen for this proceeding (LD-060), if any. */
  circuit?: CircuitSummary | null;
  /** The capacity of the authority in this stage (LD-076); absent or null when not specified. */
  authorityCapacities?: Capacity[] | null;
  /** The stages before this one were never recorded in the system (LD-076). */
  earlierStagesUnrecorded?: boolean;
}

/** The extended judgment of LD-051 (section 9); every field is null until recorded. */
export interface JudgmentDetails {
  chamber: string | null;
  judgmentTypeId: string | null;
  judgmentTypeLabelAr: string | null;
  judgmentTypeLabelEn: string | null;
  natureId: string | null;
  natureLabelAr: string | null;
  natureLabelEn: string | null;
  operativeText: string | null;
  reasons: string | null;
  costsAmount: string | null;
  lawyerFeesAmount: string | null;
  appealable: boolean | null;
  notifiedOn: string | null;
  status: 'ISSUED' | 'NOTIFIED' | 'CHALLENGED' | 'OTHER' | null;
  copyDocumentId: string | null;
}

export interface Judgment {
  id: string;
  proceedingId: string;
  caseId: string;
  judgmentDate: string;
  outcome: Outcome;
  /** Absent on judgments recorded before LD-076. */
  effectOnAuthority?: EffectOnAuthority | null;
  summary: string | null;
  final: boolean;
  /** Absent in answers of servers older than LD-051. */
  details?: JudgmentDetails;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface SpecialDecision {
  id: string;
  proceedingId: string;
  caseId: string;
  decisionType: DecisionType;
  decisionDate: string;
  effect: DecisionEffect;
  summary: string | null;
  judgmentId: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

const casePath = (caseId: string, what: string) => `/api/v1/cases/${encodeURIComponent(caseId)}/${what}`;
const proceedingPath = (id: string, what: string) => `/api/v1/proceedings/${encodeURIComponent(id)}/${what}`;

/** The lists of a case are read in full, page by page (QAD-044), never cut at the first page. */
export function listProceedings(caseId: string, signal: AbortSignal): Promise<Proceeding[]> {
  return listAll<Proceeding>(casePath(caseId, 'proceedings'), {}, signal);
}

export function listJudgments(caseId: string, signal: AbortSignal): Promise<Judgment[]> {
  return listAll<Judgment>(casePath(caseId, 'judgments'), {}, signal);
}

export function listSpecialDecisions(caseId: string, signal: AbortSignal): Promise<SpecialDecision[]> {
  return listAll<SpecialDecision>(casePath(caseId, 'special-decisions'), {}, signal);
}

/** One page of the active courts of the level that hears `stage`, in code order, matching `q` on code and names. */
export function listCourtsPage(stage: Stage, page: number, q: string, signal: AbortSignal): Promise<PagedResult<Court>> {
  const query = new URLSearchParams({ active: 'true', level: stage, page: String(page), size: String(LIST_PAGE_SIZE), sort: 'code,asc' });
  if (q.trim() !== '') query.set('q', q.trim());
  return api<PagedResult<Court>>(`/api/v1/courts?${query.toString()}`, { signal });
}

export interface ProceedingInput {
  stage: Stage;
  courtId: string | null;
  courtCaseNumber: string;
  courtCaseYear: number | null;
  filingDate: string | null;
  parentProceedingId: string | null;
  circuitId?: string | null;
  /** LD-076: the capacity of the authority in this stage; at most two for an appeal, one elsewhere. */
  authorityCapacities?: Capacity[];
}

export function createProceeding(caseId: string, input: ProceedingInput): Promise<Proceeding> {
  return api<Proceeding>(`/api/v1/cases/${encodeURIComponent(caseId)}/proceedings`, { method: 'POST', body: input });
}

export interface JudgmentInput {
  judgmentDate: string | null;
  outcome: Outcome | null;
  effectOnAuthority: EffectOnAuthority | null;
  final: boolean;
  summary: string | null;
  /** Left out, the extended fields are untouched; given, it replaces all of them. */
  details?: JudgmentDetailsInput;
  /** Only when recording: the result on every registered claim, stored with the judgment or not at all. */
  claimResults?: ClaimResultInput[];
  version?: number;
}

export function updateJudgment(id: string, input: JudgmentInput): Promise<Judgment> {
  return api<Judgment>(`/api/v1/judgments/${encodeURIComponent(id)}`, { method: 'PUT', body: input });
}

export function createJudgment(proceedingId: string, input: JudgmentInput): Promise<Judgment> {
  return api<Judgment>(proceedingPath(proceedingId, 'judgment'), { method: 'POST', body: input });
}

export interface SpecialDecisionInput {
  decisionType: DecisionType;
  decisionDate: string | null;
  effect: DecisionEffect | null;
  judgmentId: string | null;
  summary: string | null;
}

export function createSpecialDecision(proceedingId: string, input: SpecialDecisionInput): Promise<SpecialDecision> {
  return api<SpecialDecision>(proceedingPath(proceedingId, 'special-decisions'), { method: 'POST', body: input });
}
