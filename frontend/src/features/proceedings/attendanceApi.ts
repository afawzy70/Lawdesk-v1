import { api } from '../../api/http';

/** LD-070: who attended and was served for a judgment. Facts only; nothing is calculated from them. */

export const START_EVENTS = ['JUDGMENT_DATE', 'NOTIFICATION', 'OTHER'] as const;
export type StartEvent = (typeof START_EVENTS)[number];
export type Attendance = 'PRESENT' | 'ABSENT';

export interface AttendanceEntry {
  casePartyId: string | null;
  attendance: Attendance | null;
  servedOn: string | null;
  startEvent: StartEvent | null;
  startEventNote: string | null;
  proofDocumentId: string | null;
}

export interface Litigant extends AttendanceEntry {
  partyName: string | null;
  role: 'CLIENT' | 'OPPONENT' | 'OTHER' | null;
  former: boolean;
  proofFileName: string | null;
  recordedAt: string | null;
  recordedByName: string | null;
}

const path = (judgmentId: string) => `/api/v1/judgments/${encodeURIComponent(judgmentId)}/attendance`;

export const listAttendance = (judgmentId: string, signal?: AbortSignal) =>
  api<Litigant[]>(path(judgmentId), signal === undefined ? {} : { signal });

export const recordAttendance = (judgmentId: string, entry: AttendanceEntry) =>
  api<Litigant[]>(path(judgmentId), { method: 'POST', body: { entries: [entry] } });
