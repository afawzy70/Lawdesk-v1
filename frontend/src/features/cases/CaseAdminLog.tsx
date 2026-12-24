import { useContext, useEffect, useState } from 'react';
import { api } from '../../api/http';
import { useI18n } from '../../i18n/I18nContext';
import { formatDateTime } from '../../i18n/format';
import { AuthContext } from '../auth/AuthContext';

/** One thing an administrator changed outside the ordinary rules (LD-076): the row before and after, who, when and why. */
interface LogEntry {
  id: number;
  occurredAt: string;
  actorName: string | null;
  reason: string;
  table: string;
  operation: 'INSERT' | 'UPDATE' | 'DELETE';
  before: Record<string, unknown> | null;
  after: Record<string, unknown> | null;
}

function changedFields(entry: LogEntry): string[] {
  const before = entry.before ?? {};
  const after = entry.after ?? {};
  return [...new Set([...Object.keys(before), ...Object.keys(after)])].filter(
    (key) => JSON.stringify(before[key]) !== JSON.stringify(after[key]) && key !== 'updated_at' && key !== 'version',
  );
}

export function CaseAdminLog({ caseId, generation }: { caseId: string; generation: number }) {
  const { t, locale } = useI18n();
  const auth = useContext(AuthContext);
  const administrator = auth?.state.status === 'signedIn' && auth.state.me.permissions.includes('ROLE_MANAGE');
  const [entries, setEntries] = useState<LogEntry[] | null>(null);
  useEffect(() => {
    if (!administrator) return undefined;
    const controller = new AbortController();
    api<LogEntry[]>(`/api/v1/admin/change-log?caseId=${encodeURIComponent(caseId)}`, { signal: controller.signal }).then(
      (rows) => {
        if (!controller.signal.aborted) setEntries(Array.isArray(rows) ? rows : []);
      },
      () => undefined,
    );
    return () => {
      controller.abort();
    };
  }, [caseId, generation, administrator]);
  if (!administrator) return null;
  return (
    <section className="case-admin-log" aria-label={t('adminLog.title')}>
      <h2>{t('adminLog.title')}</h2>
      {entries === null || entries.length === 0 ? (
        <p>{t('adminLog.none')}</p>
      ) : (
        <ul>
          {entries.map((entry) => (
            <li key={entry.id}>
              <strong>
                {entry.operation} {entry.table}
              </strong>{' '}
              {formatDateTime(entry.occurredAt, locale)}
              {entry.actorName === null ? '' : ` — ${entry.actorName}`}
              <div>{entry.reason}</div>
              <div>{t('adminLog.changed', { fields: changedFields(entry).join(', ') })}</div>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
