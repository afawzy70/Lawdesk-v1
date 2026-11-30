import { api } from '../../api/http';

/** LD-067: the members assigned to a case, and the open work of one of them. */
export type TeamRole = 'PRIMARY' | 'ALTERNATE' | 'PRINCIPAL' | 'ASSISTANT';

export interface Assignment {
  id: string;
  memberId: string;
  memberName: string;
  role: TeamRole;
  /** Null for an assignment made before the history was kept. */
  startedAt: string | null;
  endedAt: string | null;
}

export interface OpenItems {
  tasks: { id: string; title: string; dueDate: string | null; version: number }[];
  hearings: { id: string; hearingDate: string; version: number }[];
}

const base = (caseId: string) => `/api/v1/cases/${encodeURIComponent(caseId)}/assignments`;

export function getTeam(caseId: string, signal?: AbortSignal): Promise<Assignment[]> {
  return api(base(caseId), signal === undefined ? {} : { signal });
}

export function addTeamMember(caseId: string, memberId: string, role: 'PRINCIPAL' | 'ASSISTANT'): Promise<Assignment[]> {
  return api(base(caseId), { method: 'POST', body: { memberId, role } });
}

export function endAssignment(caseId: string, assignmentId: string): Promise<void> {
  return api(`${base(caseId)}/${encodeURIComponent(assignmentId)}`, { method: 'DELETE' });
}

export function getOpenItems(caseId: string, memberId: string): Promise<OpenItems> {
  return api(`${base(caseId)}/open-items?memberId=${encodeURIComponent(memberId)}`);
}
