import { useCallback, useEffect, useState } from 'react';
import { formatDateTime } from '../../i18n/format';
import { useI18n } from '../../i18n/I18nContext';
import type { MessageKey } from '../../i18n/catalog';
import { usePageTitle } from '../../i18n/usePageTitle';
import { ruleOf } from './errors';
import { AdminTabs } from '../admin/AdminTabs';
import {
  approveChangeRequest,
  listChangeLog,
  listChangeRequests,
  rejectChangeRequest,
  supportingDocumentUrl,
  type ChangeEventPage,
  type ChangeRequest,
  type ChangeRequestPage,
} from './api';

type Tab = 'pending' | 'all' | 'log';

function Card({ request, onDone }: { request: ChangeRequest; onDone: (message: string) => void }) {
  const { t, locale } = useI18n();
  const [acknowledged, setAcknowledged] = useState(false);
  const [rejecting, setRejecting] = useState(false);
  const [reason, setReason] = useState('');
  const [error, setError] = useState<MessageKey | null>(null);
  const open = request.status === 'PENDING';

  const approve = async () => {
    setError(null);
    try {
      await approveChangeRequest(request.id, acknowledged);
      onDone(t('changes.admin.approved', { number: String(request.number) }));
    } catch (e) {
      const rule = ruleOf(e);
      setError(rule === 'CHANGE_NOT_APPLIED' ? 'changes.admin.notApplied' : rule === 'CHANGE_OWN_REQUEST' ? 'changes.admin.ownRequest' : 'changes.admin.failed');
      if (rule === 'CHANGE_NOT_APPLIED') onDone('');
    }
  };
  const reject = async () => {
    setError(null);
    try {
      await rejectChangeRequest(request.id, reason.trim());
      onDone(t('changes.admin.rejected', { number: String(request.number) }));
    } catch (e) {
      const rule = ruleOf(e);
      setError(rule === 'CHANGE_OWN_REQUEST' ? 'changes.admin.ownRequest' : 'changes.admin.failed');
    }
  };

  return (
    <li className="change-card">
      <h3>
        {t('changes.admin.heading', {
          number: String(request.number),
          kind: `${t(`changes.kind.${request.kind}`)} ${t(`changes.type.${request.targetType}`)}`,
          caseReferenceNo: request.caseReferenceNo,
        })}{' '}
        — {t(`changes.status.${request.status}`)}
      </h3>
      <p>{t('changes.admin.by', { name: request.requestedByName, date: formatDateTime(request.requestedAt, locale) })}</p>
      {request.changes === null ? null : (
        <table>
          <thead>
            <tr>
              <th>{t('changes.field')}</th>
              <th>{t('changes.current')}</th>
              <th>{t('changes.proposed')}</th>
            </tr>
          </thead>
          <tbody>
            {request.changes.map((c) => (
              <tr key={c.field}>
                <td>{t(`changes.field.${c.field}` as MessageKey)}</td>
                <td>{c.currentLabel ?? c.current}</td>
                <td>{c.proposedLabel ?? c.proposed}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      <p>{t('changes.admin.reasonLabel', { reason: request.reason })}</p>
      {request.supportingDocumentId === null ? null : (
        <p>
          <a href={supportingDocumentUrl(request.id)}>{t('changes.admin.document')}</a>
        </p>
      )}
      {request.decisionReason === null ? null : <p>{t('changes.admin.decision', { reason: request.decisionReason })}</p>}
      {request.lastApplyError === null || !open ? null : <p role="alert">{t('changes.admin.failure', { error: request.lastApplyError })}</p>}
      {error === null ? null : <p role="alert">{t(error)}</p>}
      {open && request.targetChanged ? (
        <p role="alert">
          {t('changes.admin.conflict')}{' '}
          <label>
            <input
              type="checkbox"
              checked={acknowledged}
              onChange={(e) => {
                setAcknowledged(e.target.checked);
              }}
            />
            {t('changes.admin.acknowledge')}
          </label>
        </p>
      ) : null}
      {open ? (
        <>
          <button type="button" disabled={request.targetChanged && !acknowledged} onClick={() => void approve()}>
            {t('changes.admin.approve')}
          </button>{' '}
          {rejecting ? (
            <>
              <label>
                {t('changes.admin.rejectReason')}
                <textarea
                  value={reason}
                  maxLength={500}
                  onChange={(e) => {
                    setReason(e.target.value);
                  }}
                />
              </label>
              <button type="button" disabled={reason.trim().length < 10} onClick={() => void reject()}>
                {t('changes.admin.rejectConfirm')}
              </button>
            </>
          ) : (
            <button
              type="button"
              onClick={() => {
                setRejecting(true);
              }}
            >
              {t('changes.admin.reject')}
            </button>
          )}
        </>
      ) : null}
    </li>
  );
}

/** LD-073: «الطلبات المعلقة»: the requests waiting for the system administrator, all requests, and the log of every step. */
export function ChangeRequestsPage() {
  const { t, locale } = useI18n();
  usePageTitle(t('changes.admin.title'));
  const [tab, setTab] = useState<Tab>('pending');
  const [requests, setRequests] = useState<ChangeRequestPage | null>(null);
  const [log, setLog] = useState<ChangeEventPage | null>(null);
  const [message, setMessage] = useState('');
  const [tick, setTick] = useState(0);

  useEffect(() => {
    const controller = new AbortController();
    const done = (fn: () => void) => {
      if (!controller.signal.aborted) fn();
    };
    if (tab === 'log') {
      listChangeLog(0, controller.signal).then(
        (r) => {
          done(() => {
            setLog(r);
          });
        },
        () => undefined,
      );
    } else {
      listChangeRequests({ status: tab === 'pending' ? 'PENDING' : '' }, controller.signal).then(
        (r) => {
          done(() => {
            setRequests(r);
          });
        },
        () => undefined,
      );
    }
    return () => {
      controller.abort();
    };
  }, [tab, tick]);

  const finished = useCallback((text: string) => {
    setMessage(text);
    setTick((n) => n + 1);
  }, []);

  return (
    <>
      <AdminTabs />
      <h1>{t('changes.admin.title')}</h1>
      <div role="tablist">
        {(['pending', 'all', 'log'] as const).map((id) => (
          <button
            key={id}
            type="button"
            role="tab"
            aria-selected={tab === id}
            onClick={() => {
              setTab(id);
            }}
          >
            {t(`changes.admin.tabs.${id}`)}
          </button>
        ))}
      </div>
      {message === '' ? null : <p role="status">{message}</p>}
      {tab === 'log' ? (
        log === null || log.items.length === 0 ? (
          <p>{t('changes.admin.empty')}</p>
        ) : (
          <ul>
            {log.items.map((e) => (
              <li key={e.id}>
                {t('changes.log.line', {
                  number: String(e.number),
                  event: t(`changes.log.event.${e.event}` as MessageKey),
                  date: formatDateTime(e.at, locale),
                })}
                {e.note === null ? '' : ` — ${e.note}`}
              </li>
            ))}
          </ul>
        )
      ) : requests === null || requests.items.length === 0 ? (
        <p>{t('changes.admin.empty')}</p>
      ) : (
        <ul className="change-list">
          {requests.items.map((r) => (
            <Card key={r.id} request={r} onDone={finished} />
          ))}
        </ul>
      )}
    </>
  );
}
