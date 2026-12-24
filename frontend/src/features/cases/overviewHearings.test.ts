import { describe, expect, it } from 'vitest';
import type { Hearing } from '../operations/hearings/hearingsApi';
import { splitHearings } from './overviewHearings';

const hearing = (id: string, hearingDate: string, status: Hearing['status']) =>
  ({ id, hearingDate, status }) as Hearing;

describe('splitHearings', () => {
  it('picks the last past hearing, the next scheduled one and the rest', () => {
    const all = [
      hearing('a', '2026-01-10', 'HELD'),
      hearing('b', '2026-02-10', 'ADJOURNED'),
      hearing('c', '2026-12-30', 'SCHEDULED'),
      hearing('d', '2027-02-01', 'SCHEDULED'),
    ];
    const { last, next, others } = splitHearings(all, '2026-12-23');
    expect(last?.id).toBe('b');
    expect(next?.id).toBe('c');
    expect(others.map((h) => h.id)).toEqual(['d', 'a']);
  });
  it('has neither when there are no hearings', () => {
    expect(splitHearings([], '2026-12-23')).toEqual({
      last: null,
      next: null,
      others: [],
    });
  });
});
