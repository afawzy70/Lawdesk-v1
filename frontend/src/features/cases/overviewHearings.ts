import type { Hearing } from '../operations/hearings/hearingsApi';

/** The last held hearing, the next scheduled one and the rest, from the hearings of the case. */
export function splitHearings(hearings: readonly Hearing[], today: string) {
  const byDate = [...hearings].sort((a, b) =>
    a.hearingDate.localeCompare(b.hearingDate),
  );
  const next =
    byDate.find((h) => h.status === 'SCHEDULED' && h.hearingDate >= today) ??
    null;
  const past = byDate.filter((h) => h !== next && h.hearingDate <= today);
  const last = past.at(-1) ?? null;
  const others = byDate.filter((h) => h !== next && h !== last).reverse();
  return { last, next, others };
}
