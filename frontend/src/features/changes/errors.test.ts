import { describe, expect, it } from 'vitest';
import { ApiError } from '../../api/http';
import { changeError, ruleOf } from './errors';

describe('the sentence for a refused change request', () => {
  const refused = (status: number, rule?: string) => new ApiError(status, rule === undefined ? null : { status, rule });

  it('names what to do for each rule and status', () => {
    expect(changeError(refused(403))).toBe('changes.error.forbidden');
    expect(changeError(refused(422, 'CHANGE_REQUEST_ALREADY_OPEN'))).toBe('changes.error.open');
    expect(changeError(refused(422, 'CHANGE_NOTHING_TO_CHANGE'))).toBe('changes.error.same');
    expect(changeError(refused(422, 'CHANGE_NUMBER_TAKEN'))).toBe('changes.error.duplicate');
    expect(changeError(refused(400))).toBe('changes.error.invalid');
    expect(changeError(refused(422, 'OTHER'))).toBe('changes.error.invalid');
    expect(changeError(refused(500))).toBe('changes.error.generic');
    expect(changeError(new Error('offline'))).toBe('changes.error.generic');
  });

  it('reads the rule only from a refusal that named one', () => {
    expect(ruleOf(refused(422, 'X'))).toBe('X');
    expect(ruleOf(refused(500))).toBeUndefined();
    expect(ruleOf(new Error('offline'))).toBeUndefined();
  });
});
