import { type SyntheticEvent, useContext, useId, useState } from 'react';
import { Link } from 'react-router';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { withLang } from '../../i18n/locale';
import { usePageTitle } from '../../i18n/usePageTitle';
import { AdminTabs } from '../admin/AdminTabs';
import { AuthContext } from '../auth/AuthContext';
import { formatDate } from '../cases/format';
import { casePath } from '../cases/paths';
import { useLoad } from '../pleadings/useLoad';
import { getQueue, getReviewSettings, saveReviewSettings } from './api';
import '../cases/cases.css';

/** The period after which a waiting case is reported as late; empty switches the alert off. */
function LateSetting() {
  const { t } = useI18n();
  const id = useId();
  const loaded = useLoad((signal) => getReviewSettings(signal), []);
  const [typed, setTyped] = useState<string | null>(null);
  const [message, setMessage] = useState<MessageKey | null>(null);
  if (loaded.data === null) return null;
  const value = typed ?? String(loaded.data.lateAfterDays ?? '');

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    saveReviewSettings(value === '' ? null : Number(value)).then(
      () => { setMessage('review.setting.saved'); },
      () => { setMessage('review.setting.failed'); },
    );
  };

  return (
    <form className="case-form" aria-label={t('review.setting.title')} onSubmit={submit}>
      <h2>{t('review.setting.title')}</h2>
      <p className="case-field-hint">{t('review.setting.hint')}</p>
      {message === null ? null : <p role="status">{t(message)}</p>}
      <div className="case-field">
        <label htmlFor={`${id}-days`}>{t('review.setting.days')}</label>
        <input id={`${id}-days`} type="number" min={1} max={365} value={value} onChange={(e) => { setTyped(e.target.value); }} />
      </div>
      <div className="case-actions">
        <button type="submit">{t('review.setting.save')}</button>
      </div>
    </form>
  );
}

/** LD-068: the cases the signed-in user may see that wait for a reviewer or were returned, longest waiting first. */
export function ReviewQueuePage() {
  const { t, locale } = useI18n();
  usePageTitle(t('review.queue.title'));
  const id = useId();
  const auth = useContext(AuthContext)?.state;
  const administers = auth?.status === 'signedIn' && auth.me.roles.some((r) => r === 'ADMIN' || r === 'LEGAL_MANAGER');
  const [state, setState] = useState('PENDING');
  const [page, setPage] = useState(0);
  const loaded = useLoad((signal) => getQueue(state, page, signal), [state, page]);
  const data = loaded.data !== null && Array.isArray(loaded.data.items) ? loaded.data : null;

  return (
    <>
      <AdminTabs />
      <h1>{t('review.queue.title')}</h1>
      <div className="case-field">
        <label htmlFor={`${id}-state`}>{t('review.queue.show')}</label>
        <select id={`${id}-state`} value={state} onChange={(e) => { setState(e.target.value); setPage(0); }}>
          <option value="PENDING">{t('review.state.PENDING')}</option>
          <option value="RETURNED">{t('review.state.RETURNED')}</option>
        </select>
      </div>
      {loaded.status !== null ? <p className="case-alert" role="alert">{t('review.queue.failed')}</p> : null}
      {data === null ? null : data.items.length === 0 ? (
        <p>{t('review.queue.empty')}</p>
      ) : (
        <>
          <table className="case-table">
            <thead>
              <tr>
                <th scope="col">{t('review.queue.case')}</th>
                <th scope="col">{t('cases.field.title')}</th>
                <th scope="col">{t('review.queue.since')}</th>
                <th scope="col">{t('review.queue.by')}</th>
              </tr>
            </thead>
            <tbody>
              {data.items.map((row) => (
                <tr key={row.caseId}>
                  <td><Link to={withLang(casePath(row.caseId), locale)}>{row.referenceNo}</Link></td>
                  <td>{row.title}</td>
                  <td>{formatDate(row.since.slice(0, 10), locale)}</td>
                  <td>{row.byName}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {data.totalPages > 1 ? (
            <div className="case-actions">
              <button type="button" disabled={page === 0} onClick={() => { setPage(page - 1); }}>{t('review.queue.previous')}</button>
              <button type="button" disabled={page + 1 >= data.totalPages} onClick={() => { setPage(page + 1); }}>{t('review.queue.next')}</button>
            </div>
          ) : null}
        </>
      )}
      {administers ? <LateSetting /> : null}
    </>
  );
}
