import { ApiError } from '../../api/http';
import type { MessageKey } from '../../i18n/catalog';

/** The rule the backend named for a refusal, when it named one. */
export function ruleOf(error: unknown): string | undefined {
  return error instanceof ApiError ? error.problem?.rule : undefined;
}

/** The sentence for a refused request (LD-073); the backend names the rule, the screen says what to do. */
export function changeError(error: unknown): MessageKey {
  if (error instanceof ApiError) {
    if (error.status === 403) return 'changes.error.forbidden';
    const rule = error.problem?.rule;
    if (rule === 'CHANGE_REQUEST_ALREADY_OPEN') return 'changes.error.open';
    if (rule === 'CHANGE_NOTHING_TO_CHANGE') return 'changes.error.same';
    if (rule === 'CHANGE_NUMBER_TAKEN') return 'changes.error.duplicate';
    if (error.status === 400 || error.status === 422) return 'changes.error.invalid';
  }
  return 'changes.error.generic';
}
