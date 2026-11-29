import { type SyntheticEvent, useId, useState } from 'react';
import { api } from '../../api/http';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { useLoad } from '../pleadings/useLoad';
import { failureKey } from './errors';

const URL = '/api/v1/complaint-alerts/settings';
const FIELDS = [
  ['sessionDaysBefore', 'complaint.alerts.session'],
  ['unansweredAfterDays', 'complaint.alerts.unanswered'],
  ['inactivityAfterDays', 'complaint.alerts.inactivity'],
] as const;

type Settings = Record<(typeof FIELDS)[number][0], number | null>;

/** The periods of the complaint alerts (LD-065). Shown only to those the server lets read them. */
export function AlertSettings() {
  const { t } = useI18n();
  const id = useId();
  const loaded = useLoad((signal) => api<Settings>(URL, { signal }), []);
  const [typed, setTyped] = useState<Record<string, string>>({});
  const [message, setMessage] = useState<MessageKey | null>(null);

  if (loaded.data === null) return null;
  const current = loaded.data;
  const valueOf = (name: keyof Settings) => typed[name] ?? String(current[name] ?? '');

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    const body = Object.fromEntries(FIELDS.map(([name]) => [name, valueOf(name) === '' ? null : Number(valueOf(name))]));
    api(URL, { method: 'PUT', body }).then(
      () => {
        setMessage('complaint.alerts.saved');
      },
      (e: unknown) => {
        setMessage(failureKey(e));
      },
    );
  };

  return (
    <form className="case-form" aria-label={t('complaint.alerts.title')} onSubmit={submit}>
      <h2>{t('complaint.alerts.title')}</h2>
      <p className="case-field-hint">{t('complaint.alerts.hint')}</p>
      {message === null ? null : <p role="status">{t(message)}</p>}
      {FIELDS.map(([name, label]) => (
        <div className="case-field" key={name}>
          <label htmlFor={`${id}-${name}`}>{t(label)}</label>
          <input
            id={`${id}-${name}`}
            type="number"
            min={1}
            value={valueOf(name)}
            onChange={(e) => {
              setTyped((x) => ({ ...x, [name]: e.target.value }));
            }}
          />
        </div>
      ))}
      <button type="submit">{t('complaint.save')}</button>
    </form>
  );
}
