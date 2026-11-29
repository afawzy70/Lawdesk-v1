import { ApiError } from '../../api/http';
import type { MessageKey } from '../../i18n/catalog';
import { en } from '../../i18n/messages/en';

function known(key: string): key is MessageKey {
  return key in en;
}

/** What a refused save means, in the user's words. */
export function failureKey(error: unknown): MessageKey {
  if (!(error instanceof ApiError)) return 'complaint.error.save';
  if (error.status === 400) return 'complaint.error.fields';
  if (error.status === 403) return 'complaint.error.forbidden';
  if (error.status === 404) return 'complaint.error.notFound';
  if (error.status === 409) return 'complaint.error.conflict';
  const key = `complaint.rule.${error.problem?.rule ?? ''}`;
  return error.status === 422 && known(key) ? key : 'complaint.error.save';
}
