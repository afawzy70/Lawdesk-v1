import { useContext, useId, useState, type SyntheticEvent } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import type { MessageKey } from '../../i18n/catalog';
import { AuthContext } from '../auth/AuthContext';
import { useLoad } from '../pleadings/useLoad';
import { getMemoAlert, saveMemoAlert } from './api';
import { archiveError } from './errors';

/** LD-070: how many days before a memo's due date its member is told. Only the roles that set alert periods see it. */
export function MemoAlertSetting() {
  const auth = useContext(AuthContext)?.state;
  const administers = auth?.status === 'signedIn' && auth.me.roles.some((r) => r === 'ADMIN' || r === 'LEGAL_MANAGER');
  return administers ? <Setting /> : null;
}

function Setting() {
  const { t } = useI18n();
  const id = useId();
  const loaded = useLoad((signal) => getMemoAlert(signal), []);
  const [typed, setTyped] = useState<string | null>(null);
  const [message, setMessage] = useState<MessageKey | null>(null);
  if (loaded.data === null) return null;
  const value = typed ?? String(loaded.data.leadDays ?? '');

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    saveMemoAlert(value === '' ? null : Number(value)).then(
      () => { setMessage('wp5.legal.alert.saved'); },
      (error: unknown) => { setMessage(archiveError(error)); },
    );
  };

  return (
    <form className="case-form" aria-label={t('wp5.legal.alert.title')} onSubmit={submit}>
      <h4>{t('wp5.legal.alert.title')}</h4>
      <p className="case-field-hint">{t('wp5.legal.alert.hint')}</p>
      <div className="case-field">
        <label htmlFor={id}>{t('wp5.legal.alert.days')}</label>
        <input id={id} type="number" min={0} max={365} value={value} onChange={(e) => { setTyped(e.target.value); }} />
      </div>
      {message === null ? null : <p role="status">{t(message)}</p>}
      <div className="archive-actions">
        <button type="submit">{t('wp5.legal.alert.save')}</button>
      </div>
    </form>
  );
}
