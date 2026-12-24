import { useContext, useEffect, useId, useState, type SyntheticEvent } from 'react';
import { AuthContext } from '../auth/AuthContext';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import {
  changeLitigationStatus,
  getClosingCheck,
  getLitigationHistory,
  getLitigationReference,
  LITIGATION_STATUSES,
  type ClosingFinding,
  type LegalCase,
  type LitigationChange,
  type LitigationEntry,
  type LitigationReference,
  type LitigationStatus,
} from './api';
import { formatDateTime } from '../../i18n/format';
import { formatDate } from './format';
import { isStatus, problemMessage } from './problems';

interface Props {
  legalCase: LegalCase;
  editable: boolean;
  onChanged: () => void;
  onReload: () => void;
}

const EMPTY: LitigationChange = {
  status: LITIGATION_STATUSES[0],
  nextHearingOn: '',
  waitingParty: '',
  waitingUntil: '',
  note: '',
  overrideReason: '',
};

function explain(error: unknown): MessageKey {
  if (isStatus(error, 422, 'STATUS_TRANSITION_NOT_ALLOWED')) return 'litigation.notAllowed';
  if (isStatus(error, 422, 'STATUS_UNCHANGED')) return 'litigation.unchanged';
  if (isStatus(error, 422, 'REASON_REQUIRED')) return 'litigation.reasonRequired';
  if (isStatus(error, 409)) return 'cases.edit.conflict';
  if (isStatus(error, 403)) return 'litigation.forbidden';
  if (isStatus(error, 400)) return 'litigation.missing';
  return problemMessage(error, 'litigation.failed');
}

/** LD-076: the status of the case along the approved transitions, with its history. */
export function LitigationStatusForm({ legalCase, editable, onChanged, onReload }: Props) {
  const { t, locale } = useI18n();
  const auth = useContext(AuthContext);
  const id = useId();
  const current = legalCase.details?.litigationStatus ?? null;
  const [reference, setReference] = useState<LitigationReference[]>([]);
  const [history, setHistory] = useState<LitigationEntry[]>([]);
  const [choice, setChoice] = useState<LitigationStatus | ''>('');
  const [values, setValues] = useState<LitigationChange>(EMPTY);
  const [override, setOverride] = useState(false);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const [saving, setSaving] = useState(false);
  const [open, setOpen] = useState<ClosingFinding[] | null>(null);
  const canOverride = auth?.state.status === 'signedIn' && auth.state.me.permissions.includes('ROLE_MANAGE');

  useEffect(() => {
    const controller = new AbortController();
    getLitigationReference(controller.signal).then(
      (rows) => {
        if (!controller.signal.aborted) setReference(Array.isArray(rows) ? rows : []);
      },
      () => undefined,
    );
    getLitigationHistory(legalCase.id, controller.signal).then(
      (rows) => {
        if (!controller.signal.aborted) setHistory(Array.isArray(rows) ? rows : []);
      },
      () => undefined,
    );
    return () => {
      controller.abort();
    };
  }, [legalCase.id, legalCase.version]);

  const byStatus = new Map(reference.map((row) => [row.status, row]));
  const options: readonly LitigationStatus[] =
    current === null || override ? LITIGATION_STATUSES : (byStatus.get(current)?.next ?? []);
  const target = choice === '' ? undefined : byStatus.get(choice);
  const mainOfCurrent = current === null ? undefined : byStatus.get(current)?.main;
  const set = (patch: Partial<LitigationChange>) => {
    setValues({ ...values, ...patch });
  };

  const submit = async (event: SyntheticEvent | null, acknowledge = false) => {
    event?.preventDefault();
    if (choice === '') {
      setFailure('litigation.missing');
      return;
    }
    setSaving(true);
    setFailure(null);
    try {
      await changeLitigationStatus(
        legalCase.id,
        { ...values, status: choice, overrideReason: override ? values.overrideReason : '' },
        legalCase.version,
        acknowledge,
      );
      onChanged();
    } catch (error) {
      if (isStatus(error, 422, 'CLOSING_OPEN_ITEMS_NOT_ACKNOWLEDGED')) {
        try {
          setOpen((await getClosingCheck(legalCase.id)).findings);
        } catch (inner) {
          setFailure(explain(inner));
        }
      } else {
        setFailure(explain(error));
      }
    } finally {
      setSaving(false);
    }
  };

  return (
    <section className="case-litigation" aria-label={t('litigation.change')}>
      <h2>{t('litigation.change')}</h2>
      <p>
        {t('litigation.current')}:{' '}
        <strong>{current === null ? t('litigation.none') : t(`details.litigation.${current}`)}</strong>
        {mainOfCurrent === undefined ? null : <> ({t(`litigation.main.${mainOfCurrent}` as MessageKey)})</>}
      </p>
      {editable ? (
        <form className="case-form" noValidate onSubmit={(e) => void submit(e)}>
          {failure === null ? null : (
            <div className="case-alert" role="alert">
              <p>{t(failure)}</p>
              {failure === 'cases.edit.conflict' ? (
                <button type="button" onClick={onReload}>
                  {t('cases.edit.reload')}
                </button>
              ) : null}
            </div>
          )}
          {open === null ? null : (
            <div className="case-alert" role="alert" aria-label={t('gap.closing.title')}>
              <p>{t('gap.closing.title')}</p>
              <ul>
                {open.map((finding) => (
                  <li key={finding.code}>{t(`gap.closing.${finding.code}` as MessageKey, { count: String(finding.count) })}</li>
                ))}
              </ul>
              <button
                type="button"
                disabled={saving}
                onClick={() => {
                  void submit(null, true);
                }}
              >
                {t('gap.closing.confirm')}
              </button>
            </div>
          )}
          <div className="case-field">
            <label htmlFor={`${id}-status`}>{t('litigation.new')}</label>
            <select
              id={`${id}-status`}
              value={choice}
              onChange={(e) => {
                setChoice(e.target.value as LitigationStatus | '');
              }}
            >
              <option value="">{t('litigation.choose')}</option>
              {options
                .filter((status) => status !== current)
                .map((status) => (
                  <option key={status} value={status}>
                    {t(`details.litigation.${status}`)}
                  </option>
                ))}
            </select>
          </div>
          {target?.needsNextHearing === true ? (
            <div className="case-field">
              <label htmlFor={`${id}-hearing`}>{t('litigation.nextHearing')}</label>
              <input
                id={`${id}-hearing`}
                type="date"
                value={values.nextHearingOn}
                onChange={(e) => {
                  set({ nextHearingOn: e.target.value });
                }}
              />
            </div>
          ) : null}
          {target?.waiting === true ? (
            <>
              <div className="case-field">
                <label htmlFor={`${id}-party`}>{t('litigation.waitingParty')}</label>
                <input
                  id={`${id}-party`}
                  maxLength={200}
                  value={values.waitingParty}
                  onChange={(e) => {
                    set({ waitingParty: e.target.value });
                  }}
                />
              </div>
              <div className="case-field">
                <label htmlFor={`${id}-until`}>{t('litigation.waitingUntil')}</label>
                <input
                  id={`${id}-until`}
                  type="date"
                  value={values.waitingUntil}
                  onChange={(e) => {
                    set({ waitingUntil: e.target.value });
                  }}
                />
              </div>
            </>
          ) : null}
          <div className="case-field">
            <label htmlFor={`${id}-note`}>{t('litigation.note')}</label>
            <textarea
              id={`${id}-note`}
              rows={2}
              maxLength={1000}
              value={values.note}
              onChange={(e) => {
                set({ note: e.target.value });
              }}
            />
          </div>
          {canOverride ? (
            <div className="case-field">
              <label>
                <input
                  type="checkbox"
                  checked={override}
                  onChange={(e) => {
                    setOverride(e.target.checked);
                  }}
                />{' '}
                {t('litigation.override')}
              </label>
              {override ? (
                <input
                  aria-label={t('litigation.overrideReason')}
                  maxLength={500}
                  value={values.overrideReason}
                  onChange={(e) => {
                    set({ overrideReason: e.target.value });
                  }}
                />
              ) : null}
            </div>
          ) : null}
          <div className="case-actions">
            <button type="submit" className="primary" disabled={saving}>
              {t(saving ? 'cases.form.saving' : 'litigation.change')}
            </button>
          </div>
        </form>
      ) : null}
      <h3>{t('litigation.history')}</h3>
      {history.length === 0 ? (
        <p>{t('litigation.history.none')}</p>
      ) : (
        <ul className="case-litigation-history">
          {history.map((entry) => (
            <li key={entry.id}>
              <strong>
                {entry.fromStatus === null ? t('litigation.history.first') : t(`details.litigation.${entry.fromStatus}`)} →{' '}
                {t(`details.litigation.${entry.toStatus}`)}
              </strong>{' '}
              <span>
                {formatDateTime(entry.changedAt, locale)}
                {entry.changedByName === null ? '' : ` — ${entry.changedByName}`}
              </span>
              {entry.nextHearingOn === null ? null : (
                <div>{t('litigation.history.hearing', { date: formatDate(entry.nextHearingOn, locale) })}</div>
              )}
              {entry.waitingParty === null || entry.waitingUntil === null ? null : (
                <div>
                  {t('litigation.history.waiting', {
                    party: entry.waitingParty,
                    until: formatDate(entry.waitingUntil, locale),
                  })}
                </div>
              )}
              {entry.note === null ? null : <div>{entry.note}</div>}
              {entry.overrideReason === null ? null : (
                <div>{t('litigation.history.overridden', { reason: entry.overrideReason })}</div>
              )}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
