import { type SyntheticEvent, useId, useState } from 'react';
import { api, ApiError } from '../../api/http';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { useLoad } from '../pleadings/useLoad';

const BASE = '/api/v1/appeal-deadline-settings';
const LEVELS = ['FIRST_INSTANCE', 'APPEAL', 'CASSATION'] as const;
const TYPES = ['APPEAL', 'CASSATION', 'RECONSIDERATION'] as const;
const CLAIMS = ['ALL', 'ORDINARY', 'URGENT', 'ADMINISTRATIVE', 'LABOUR'] as const;
const BASES = ['JUDGMENT_DATE', 'NOTIFICATION'] as const;

interface Entry {
  id: string;
  judgmentLevel: (typeof LEVELS)[number];
  appealType: (typeof TYPES)[number];
  claimType: (typeof CLAIMS)[number];
  periodDays: number;
  startBasis: (typeof BASES)[number];
  legalReference: string;
  effectiveFrom: string;
  effectiveTo: string | null;
  status: 'DRAFT' | 'SUSPENDED';
  version: number;
}

/**
 * The entries of the appeal-deadline settings (LD-063). The server answers only the administrator and the legal affairs
 * manager; for anyone else the panel is not shown. No entry can be activated and no date is calculated from it.
 */
export function AppealSettingsPanel({ canManage }: { canManage: boolean }) {
  const { t } = useI18n();
  const id = useId();
  const entries = useLoad((signal) => api<Entry[]>(BASE, { signal }), []);
  const [editing, setEditing] = useState<Entry | 'new' | null>(null);

  if (entries.status === 403) return null;
  return (
    <section aria-labelledby={`${id}-h`} className="wp3-section">
      <h2 id={`${id}-h`}>{t('wp4.appealSettings.title')}</h2>
      <p className="case-notice">{t('wp4.appealSettings.inactive')}</p>
      {entries.status === null ? null : <p role="alert">{t('wp4.appealSettings.loadError')}</p>}
      {entries.data?.length === 0 ? <p>{t('wp4.appealSettings.empty')}</p> : null}
      <ul>
        {(entries.data ?? []).map((e) => (
          <li key={e.id}>
            {t('wp4.appealSettings.line', {
              level: t(`wp4.appealSettings.level.${e.judgmentLevel}`),
              type: t(`wp4.appealSettings.type.${e.appealType}`),
              claim: t(`wp4.appealSettings.claim.${e.claimType}`),
              days: String(e.periodDays),
              basis: t(`wp4.appealSettings.basis.${e.startBasis}`),
            })}{' '}
            <span className="judicial-badge">{t(`wp4.appealSettings.status.${e.status}`)}</span>
            <br />
            {e.legalReference} · <span dir="ltr">{e.effectiveFrom} – {e.effectiveTo ?? '…'}</span>
            {canManage ? (
              <button
                type="button"
                onClick={() => {
                  setEditing(e);
                }}
              >
                {t('wp4.appealSettings.edit')}
              </button>
            ) : null}
          </li>
        ))}
      </ul>
      {!canManage ? null : editing === null ? (
        <button
          type="button"
          onClick={() => {
            setEditing('new');
          }}
        >
          {t('wp4.appealSettings.add')}
        </button>
      ) : (
        <EntryForm
          key={editing === 'new' ? 'new' : `${editing.id}-${String(editing.version)}`}
          entry={editing === 'new' ? null : editing}
          onClose={() => {
            setEditing(null);
          }}
          onSaved={() => {
            setEditing(null);
            entries.reload();
          }}
        />
      )}
    </section>
  );
}

function EntryForm({ entry, onSaved, onClose }: { entry: Entry | null; onSaved: () => void; onClose: () => void }) {
  const { t } = useI18n();
  const id = useId();
  const [level, setLevel] = useState<string>(entry?.judgmentLevel ?? 'FIRST_INSTANCE');
  const [type, setType] = useState<string>(entry?.appealType ?? 'APPEAL');
  const [claim, setClaim] = useState<string>(entry?.claimType ?? 'ALL');
  const [days, setDays] = useState(entry === null ? '' : String(entry.periodDays));
  const [basis, setBasis] = useState<string>(entry?.startBasis ?? 'JUDGMENT_DATE');
  const [reference, setReference] = useState(entry?.legalReference ?? '');
  const [from, setFrom] = useState(entry?.effectiveFrom ?? '');
  const [to, setTo] = useState(entry?.effectiveTo ?? '');
  const [status, setStatus] = useState<string>(entry?.status ?? 'DRAFT');
  const [error, setError] = useState<MessageKey | null>(null);

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    const body = {
      judgmentLevel: level,
      appealType: type,
      claimType: claim,
      periodDays: Number(days),
      startBasis: basis,
      legalReference: reference.trim(),
      effectiveFrom: from,
      effectiveTo: to === '' ? null : to,
      status,
      version: entry?.version ?? null,
    };
    try {
      await api(entry === null ? BASE : `${BASE}/${entry.id}`, { method: entry === null ? 'POST' : 'PUT', body });
      onSaved();
    } catch (e) {
      setError(e instanceof ApiError && e.status === 409 ? 'wp4.appealSettings.conflict' : 'wp4.appealSettings.saveError');
    }
  };

  const choice = (name: string, label: MessageKey, value: string, set: (v: string) => void, options: readonly (readonly [string, MessageKey])[]) => (
    <div className="case-field">
      <label htmlFor={`${id}-${name}`}>{t(label)}</label>
      <select
        id={`${id}-${name}`}
        value={value}
        onChange={(e) => {
          set(e.target.value);
        }}
      >
        {options.map(([code, key]) => (
          <option key={code} value={code}>
            {t(key)}
          </option>
        ))}
      </select>
    </div>
  );
  const input = (name: string, label: MessageKey, value: string, set: (v: string) => void, type: string, required: boolean) => (
    <div className="case-field">
      <label htmlFor={`${id}-${name}`}>{t(label)}</label>
      <input
        id={`${id}-${name}`}
        type={type}
        required={required}
        value={value}
        onChange={(e) => {
          set(e.target.value);
        }}
      />
    </div>
  );

  return (
    <form className="case-form" aria-label={t('wp4.appealSettings.title')} onSubmit={(e) => void submit(e)}>
      {error === null ? null : (
        <p className="case-alert" role="alert">
          {t(error)}
        </p>
      )}
      {choice('level', 'wp4.appealSettings.field.level', level, setLevel, LEVELS.map((c) => [c, `wp4.appealSettings.level.${c}`] as const))}
      {choice('type', 'wp4.appealSettings.field.type', type, setType, TYPES.map((c) => [c, `wp4.appealSettings.type.${c}`] as const))}
      {choice('claim', 'wp4.appealSettings.field.claim', claim, setClaim, CLAIMS.map((c) => [c, `wp4.appealSettings.claim.${c}`] as const))}
      {input('days', 'wp4.appealSettings.field.days', days, setDays, 'number', true)}
      {choice('basis', 'wp4.appealSettings.field.basis', basis, setBasis, BASES.map((c) => [c, `wp4.appealSettings.basis.${c}`] as const))}
      {input('reference', 'wp4.appealSettings.field.reference', reference, setReference, 'text', true)}
      {input('from', 'wp4.appealSettings.field.from', from, setFrom, 'date', true)}
      {input('to', 'wp4.appealSettings.field.to', to, setTo, 'date', false)}
      {choice('status', 'wp4.appealSettings.field.status', status, setStatus, [
        ['DRAFT', 'wp4.appealSettings.status.DRAFT'],
        ['SUSPENDED', 'wp4.appealSettings.status.SUSPENDED'],
      ])}
      <button type="submit">{t('wp4.appealSettings.save')}</button>
      <button type="button" onClick={onClose}>
        {t('wp4.appealSettings.cancel')}
      </button>
    </form>
  );
}
