import { api } from '../../api/http';
import { LIST_PAGE_SIZE } from '../../api/pagedList';
import type { PagedResult } from '../../components/PagedSelect';
import type { CourtLevel } from './courtsApi';

/** Judicial circuits of the courts (LD-060, `/api/v1/circuits`): a supplied dataset, read-only here. */
export interface Circuit {
  id: string;
  courtId: string;
  courtCode: string;
  courtNameAr: string;
  level: CourtLevel;
  circuitType: string;
  circuitNumber: number;
  nameAr: string;
  locationAr: string | null;
  governorate: string | null;
  venueHall: string | null;
  sittingDays: string | null;
  benchFormation: string | null;
  memberCount: number | null;
  notes: string | null;
  sourceYear: string;
  sourceSheet: string;
  sourceRow: number;
  active: boolean;
}

/** The circuit as a proceeding answers it. */
export type CircuitSummary = Pick<
  Circuit,
  'id' | 'circuitType' | 'circuitNumber' | 'nameAr' | 'locationAr' | 'governorate' | 'venueHall' | 'sittingDays' | 'benchFormation' | 'memberCount' | 'active'
> & { courtId: string };

export interface CircuitFilters {
  governorates: string[];
  types: { level: CourtLevel; values: string[] }[];
  sourceYears: string[];
}

export interface CircuitQuery {
  courtId: string;
  type: string;
  governorate: string;
  q: string;
}

export function listCircuitsPage(query: CircuitQuery, page: number, signal: AbortSignal): Promise<PagedResult<Circuit>> {
  const params = new URLSearchParams({ active: 'true', courtId: query.courtId, page: String(page), size: String(LIST_PAGE_SIZE) });
  if (query.type !== '') params.set('type', query.type);
  if (query.governorate !== '') params.set('governorate', query.governorate);
  if (query.q.trim() !== '') params.set('q', query.q.trim());
  return api<PagedResult<Circuit>>(`/api/v1/circuits?${params.toString()}`, { signal });
}

export function getCircuitFilters(signal: AbortSignal): Promise<CircuitFilters> {
  return api<CircuitFilters>('/api/v1/circuits/filters', { signal });
}

/** "جزائي 1 — الدائرة الجزائية الأولي (العاصمة)": what a list option and a recorded proceeding show. */
export function circuitLabel(c: Pick<Circuit, 'circuitType' | 'circuitNumber' | 'nameAr' | 'governorate'>): string {
  return `${c.circuitType} ${String(c.circuitNumber)} — ${c.nameAr}${c.governorate === null ? '' : ` (${c.governorate})`}`;
}
