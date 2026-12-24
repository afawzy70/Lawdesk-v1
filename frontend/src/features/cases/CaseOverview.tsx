import { useEffect, useId, useState, type ReactNode } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import {
  listCaseDocuments,
  contentUrl,
  type CaseDocument,
} from '../operations/documents/documentsApi';
import {
  listCaseHearings,
  type Hearing,
} from '../operations/hearings/hearingsApi';
import { legalToday } from '../operations/days';
import {
  listProceedings,
  type Proceeding,
} from '../proceedings/proceedingsApi';
import { getCaseParties, type CaseParty, type LegalCase } from './api';
import { formatDate } from './format';
import { splitHearings } from './overviewHearings';

/** One list as a section loads it: still loading, refused or failed (the section then says so), or the rows. */
type Loaded<T> =
  { kind: 'loading' } | { kind: 'unavailable' } | { kind: 'ready'; rows: T[] };

function useRows<T>(
  load: (signal: AbortSignal) => Promise<T[]>,
  key: string,
): Loaded<T> {
  const [state, setState] = useState<{ key: string; value: Loaded<T> } | null>(
    null,
  );
  useEffect(() => {
    const controller = new AbortController();
    load(controller.signal).then(
      (rows) => {
        if (!controller.signal.aborted)
          setState({ key, value: { kind: 'ready', rows } });
      },
      () => {
        if (!controller.signal.aborted)
          setState({ key, value: { kind: 'unavailable' } });
      },
    );
    return () => {
      controller.abort();
    };
    // `load` is rebuilt on every render; the case (and its version) identify what is loaded.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key]);
  return state?.key === key ? state.value : { kind: 'loading' };
}

function Section({ title, children }: { title: string; children: ReactNode }) {
  const headingId = useId();
  // A group, not a landmark: the case tools below have regions of the same names.
  return (
    <div className="case-overview-section" role="group" aria-labelledby={headingId}>
      <h2 id={headingId}>{title}</h2>
      {children}
    </div>
  );
}

function Hearings({ caseId, version }: { caseId: string; version: number }) {
  const { t, locale } = useI18n();
  const state = useRows(
    (signal) => listCaseHearings(caseId, signal),
    `${caseId}-${String(version)}`,
  );
  const [all, setAll] = useState(false);
  if (state.kind === 'loading')
    return <p role="status">{t('overview.loading')}</p>;
  if (state.kind === 'unavailable') return <p>{t('overview.unavailable')}</p>;
  const { last, next, others } = splitHearings(state.rows, legalToday());
  const line = (h: Hearing) => (
    <>
      {formatDate(h.hearingDate, locale)} —{' '}
      {t(`operations.hearingStatus.${h.status}`)}
      {h.decision === null ? '' : ` — ${h.decision}`}
    </>
  );
  return (
    <>
      <dl className="case-facts">
        <dt>{t('overview.hearings.last')}</dt>
        <dd>{last === null ? t('overview.none') : line(last)}</dd>
        <dt>{t('overview.hearings.next')}</dt>
        <dd>{next === null ? t('overview.none') : line(next)}</dd>
      </dl>
      {others.length === 0 ? null : (
        <>
          <button
            type="button"
            aria-expanded={all}
            onClick={() => {
              setAll((v) => !v);
            }}
          >
            {t(all ? 'overview.hearings.hide' : 'overview.hearings.show', {
              count: String(others.length),
            })}
          </button>
          {all ? (
            <ul>
              {others.map((h) => (
                <li key={h.id}>{line(h)}</li>
              ))}
            </ul>
          ) : null}
        </>
      )}
    </>
  );
}

function Stages({ caseId, version }: { caseId: string; version: number }) {
  const { t, locale } = useI18n();
  const state = useRows(
    (signal) => listProceedings(caseId, signal),
    `${caseId}-${String(version)}`,
  );
  if (state.kind === 'loading')
    return <p role="status">{t('overview.loading')}</p>;
  if (state.kind === 'unavailable') return <p>{t('overview.unavailable')}</p>;
  if (state.rows.length === 0) return <p>{t('overview.none')}</p>;
  return (
    <ul>
      {state.rows.map((p: Proceeding) => (
        <li key={p.id}>
          {t(`proceedings.stage.${p.stage}`)} —{' '}
          {locale === 'ar' ? p.courtNameAr : p.courtNameEn} —{' '}
          {p.courtCaseNumber}/{String(p.courtCaseYear)}
          {p.authorityCapacities == null
            ? null
            : ` — ${p.authorityCapacities.map((c) => t(`proceedings.capacity.${c}`)).join(' / ')}`}
        </li>
      ))}
    </ul>
  );
}

function Documents({ caseId, version }: { caseId: string; version: number }) {
  const { t, locale } = useI18n();
  const state = useRows(
    (signal) => listCaseDocuments(caseId, signal),
    `${caseId}-${String(version)}`,
  );
  if (state.kind === 'loading')
    return <p role="status">{t('overview.loading')}</p>;
  if (state.kind === 'unavailable') return <p>{t('overview.unavailable')}</p>;
  if (state.rows.length === 0) return <p>{t('overview.none')}</p>;
  return (
    <ul>
      {state.rows.map((d: CaseDocument) => (
        <li key={d.id}>
          {d.title} — {formatDate(d.createdAt.slice(0, 10), locale)}{' '}
          <a
            href={contentUrl(d.id)}
            download
            aria-label={t('operations.document.downloadLabel', {
              title: d.title,
            })}
          >
            {t('operations.document.download')}
          </a>
        </li>
      ))}
    </ul>
  );
}

function Parties({ caseId, version }: { caseId: string; version: number }) {
  const { t } = useI18n();
  const state = useRows(
    (signal) => getCaseParties(caseId, signal),
    `${caseId}-${String(version)}`,
  );
  if (state.kind === 'loading')
    return <p role="status">{t('overview.loading')}</p>;
  if (state.kind === 'unavailable') return <p>{t('overview.unavailable')}</p>;
  if (state.rows.length === 0) return <p>{t('overview.none')}</p>;
  return (
    <ul>
      {state.rows.map((p: CaseParty) => (
        <li key={p.partyId}>
          {p.name} —{' '}
          {t(
            p.side == null
              ? `cases.role.${p.role}`
              : `intake.position.${p.side}`,
          )}
        </li>
      ))}
    </ul>
  );
}

/**
 * The simple one-page view of a case (requirements section 1): its basic data, parties, hearings (the last and the
 * next, the rest on request), stages and documents. The tools of the case follow below it, unchanged.
 */
export function CaseOverview({ legalCase }: { legalCase: LegalCase }) {
  const { t, locale } = useI18n();
  const key = legalCase.id;
  const version = legalCase.version;
  const proceedings = useRows(
    (signal) => listProceedings(key, signal),
    `${key}-${String(version)}`,
  );
  const court =
    proceedings.kind === 'ready' ? (proceedings.rows.at(-1) ?? null) : null;
  return (
    <div className="case-overview">
      <Section title={t('overview.basic')}>
        <dl className="case-facts">
          <dt>{t('intake.details.referenceNo')}</dt>
          <dd>{legalCase.referenceNo}</dd>
          <dt>{t('cases.field.title')}</dt>
          <dd>{legalCase.title}</dd>
          <dt>{t('cases.field.caseType')}</dt>
          <dd>{t(`cases.type.${legalCase.caseType}`)}</dd>
          <dt>{t('cases.field.subject')}</dt>
          <dd>{legalCase.subject ?? t('intake.details.notSpecified')}</dd>
          <dt>{t('cases.field.status')}</dt>
          <dd>
            <span
              className="case-status case-status-large"
              data-status={legalCase.status}
            >
              {t(`cases.status.${legalCase.status}`)}
            </span>
          </dd>
          <dt>{t('overview.court')}</dt>
          <dd>
            {court === null
              ? t('overview.none')
              : locale === 'ar'
                ? court.courtNameAr
                : court.courtNameEn}
          </dd>
          <dt>{t('intake.details.primary')}</dt>
          <dd>
            {legalCase.primaryMember?.displayName ??
              t('intake.details.notSpecified')}
          </dd>
        </dl>
      </Section>
      <Section title={t('overview.parties')}>
        <Parties caseId={key} version={version} />
      </Section>
      <Section title={t('overview.hearings')}>
        <Hearings caseId={key} version={version} />
      </Section>
      <Section title={t('overview.stages')}>
        <Stages caseId={key} version={version} />
      </Section>
      <Section title={t('overview.documents')}>
        <Documents caseId={key} version={version} />
      </Section>
    </div>
  );
}
