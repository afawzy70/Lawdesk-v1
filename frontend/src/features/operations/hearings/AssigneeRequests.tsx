import { useContext, useEffect, useId, useState } from 'react';
import { useI18n } from '../../../i18n/I18nContext';
import { AuthContext } from '../../auth/AuthContext';
import { formatDay } from '../days';
import { decideAssigneeRequest, listAssigneeRequests, type AssigneeRequest } from './hearingsApi';

interface Props {
  /** One case's requests; every case the user may decide when absent. */
  caseId?: string | undefined;
  /** Read again when this changes (a hearing was saved). */
  refresh: number;
  onDecided: () => void;
}

/** LD-069: assistants' requests to hand a hearing to another member, for whoever distributes the case's work. */
export function AssigneeRequests({ caseId, refresh, onDecided }: Props) {
  const { locale, t } = useI18n();
  const headingId = useId();
  // Not useAuth(): without a session the list simply stays hidden.
  const state = useContext(AuthContext)?.state;
  const supervisor = state?.status === 'signedIn' && state.me.permissions.includes('ASSIGN_CASE');
  const [requests, setRequests] = useState<AssigneeRequest[]>([]);
  const [round, setRound] = useState(0);
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    if (!supervisor) return undefined;
    const controller = new AbortController();
    listAssigneeRequests(caseId, controller.signal).then(
      (found) => {
        if (!controller.signal.aborted && Array.isArray(found)) setRequests(found);
      },
      () => {
        // The hearings do not depend on this list.
      },
    );
    return () => {
      controller.abort();
    };
  }, [supervisor, caseId, refresh, round]);

  if (!supervisor || requests.length === 0) return null;

  const decide = async (request: AssigneeRequest, approve: boolean) => {
    setBusy(true);
    setFailed(false);
    try {
      await decideAssigneeRequest(request.id, approve);
      onDecided();
    } catch {
      setFailed(true);
    }
    setRound((n) => n + 1);
    setBusy(false);
  };

  return (
    <section className="case-notice" aria-labelledby={headingId}>
      <h3 id={headingId}>{t('operations.assignee.title')}</h3>
      {failed ? <p role="alert">{t('operations.assignee.failed')}</p> : null}
      <ul className="ops-list">
        {requests.map((r) => {
          const values = { date: formatDay(r.hearingDate, locale), reference: r.caseReferenceNo };
          return (
            <li key={r.id} className="ops-item">
              <p className="ops-wrap">
                {t('operations.assignee.line', {
                  ...values,
                  by: r.requestedByName ?? '—',
                  to: r.requestedMemberName,
                  from: r.currentMemberName ?? t('wp3.notSpecified'),
                })}
              </p>
              {r.ownRequest ? (
                <p className="ops-hint">{t('operations.assignee.own')}</p>
              ) : (
                <div className="ops-actions">
                  <button type="button" disabled={busy} aria-label={t('operations.assignee.approveLabel', values)}
                    onClick={() => { void decide(r, true); }}>
                    {t('operations.assignee.approve')}
                  </button>
                  <button type="button" disabled={busy} aria-label={t('operations.assignee.rejectLabel', values)}
                    onClick={() => { void decide(r, false); }}>
                    {t('operations.assignee.reject')}
                  </button>
                </div>
              )}
            </li>
          );
        })}
      </ul>
    </section>
  );
}
