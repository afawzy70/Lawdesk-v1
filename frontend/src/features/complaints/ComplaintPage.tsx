import { useState } from 'react';
import { Link, useParams } from 'react-router';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { withLang } from '../../i18n/locale';
import { usePageTitle } from '../../i18n/usePageTitle';
import { formatDate } from '../cases/format';
import { useLoad } from '../pleadings/useLoad';
import { listCourtsPage } from '../proceedings/proceedingsApi';
import { CATEGORIES, documentUrl, getComplaint, REQUEST_KINDS, RESPONDENT_KINDS, write, type Complaint } from './api';
import { complaintBody, complaintFields, orNull } from './fields';
import { failureKey } from './errors';
import { RecordForm } from './RecordForm';
import { useMembers } from './useMembers';
import '../followup/followup.css';

/** One complaint through its stages. The server refuses what a stage does not allow; the screen hides the obvious. */
export function ComplaintPage() {
  const { id = '' } = useParams();
  const { t, locale } = useI18n();
  usePageTitle(t('complaint.title'));
  const loaded = useLoad((signal) => getComplaint(id, signal), [id]);
  const [saved, setSaved] = useState<Complaint | null>(null);
  const [failure, setFailure] = useState<MessageKey | null>(null);
  const members = useMembers();
  const courts = useLoad((signal) => listCourtsPage('FIRST_INSTANCE', 0, '', signal), []);

  const complaint = saved?.summary.id === id ? saved : loaded.data;
  if (loaded.status !== null) return <p role="alert">{t(loaded.status === 404 ? 'complaint.error.notFound' : 'complaint.error.load')}</p>;
  if (complaint === null) return <p>{t('complaint.loading')}</p>;

  const s = complaint.summary;
  const send = async (path: string, method: 'POST' | 'PUT' | 'DELETE', body?: object | FormData) => {
    setSaved(await write(id, path, method, body));
  };
  const act = (path: string, method: 'POST' | 'DELETE', body?: object) => {
    setFailure(null);
    send(path, method, body).catch((e: unknown) => {
      setFailure(failureKey(e));
    });
  };
  const day = (value: string) => formatDate(value, locale);
  const open = s.status !== 'CLOSED';
  const investigating = s.status === 'SUBMITTED' || s.status === 'UNDER_INVESTIGATION';
  const decisionCopies = complaint.documents.filter((d) => d.category === 'DECISION_COPY');

  return (
    <>
      <p>
        <Link to={withLang('/complaints', locale)}>{t('complaint.back')}</Link>
      </p>
      <h1>
        {s.internalNumber} — {t(`complaint.status.${s.status}`)}
      </h1>
      {failure === null ? null : (
        <p className="case-alert" role="alert">
          {t(failure)}
        </p>
      )}

      <section className="wp3-section">
        <h2>{t('complaint.section.submission')}</h2>
        <p>
          {s.prosecution}
          {s.prosecutionNumber === null ? '' : ` · ${s.prosecutionNumber}/${String(s.prosecutionYear ?? '')}`} · {day(s.submittedOn)} ·{' '}
          {s.researcherName}
        </p>
        <p>
          {t('complaint.field.incidentOn')}: {day(complaint.incidentOn)}
        </p>
        <p>{complaint.incidentSummary}</p>
        <p>{complaint.legalQualification}</p>
        {open ? (
          <RecordForm
            key={`edit-${String(complaint.version)}`}
            title="complaint.edit"
            fields={complaintFields(members, complaint)}
            onSave={(values) => send('', 'PUT', { ...complaintBody(values), version: complaint.version })}
          />
        ) : null}
        <h3>{t('complaint.section.respondents')}</h3>
        <ul>
          {complaint.respondents.map((r) => (
            <li key={r.id}>
              {r.name} ({t(`complaint.kind.${r.kind}`)}){r.identifier === null ? '' : ` · ${r.identifier}`}
              {r.removedReason === null ? null : <span className="judicial-badge">{t('complaint.removed', { reason: r.removedReason })}</span>}
              {open && r.removedReason === null ? (
                <RecordForm
                  title="complaint.remove"
                  fields={[{ name: 'reason', label: 'complaint.field.reason', required: true }]}
                  onSave={(v) => send(`/respondents/${r.id}/remove`, 'POST', { reason: v.reason })}
                />
              ) : null}
            </li>
          ))}
        </ul>
        {open ? (
          <RecordForm
            title="complaint.addRespondent"
            fields={[
              { name: 'name', label: 'complaint.field.name', required: true },
              {
                name: 'kind',
                label: 'complaint.field.respondentKind',
                type: 'select',
                options: RESPONDENT_KINDS.map((k) => ({ value: k, label: t(`complaint.kind.${k}`) })),
              },
              { name: 'identifier', label: 'complaint.field.identifier' },
            ]}
            onSave={(v) => send('/respondents', 'POST', { name: v.name, kind: v.kind, identifier: orNull(v.identifier) })}
          />
        ) : null}
      </section>

      <section className="wp3-section">
        <h2>{t('complaint.section.documents')}</h2>
        <ul>
          {complaint.documents.map((d) => (
            <li key={d.id}>
              <a href={documentUrl(id, d.id)}>{d.title}</a> · {t(`complaint.category.${d.category}`)}
            </li>
          ))}
        </ul>
        {open ? (
          <RecordForm
            title="complaint.addDocument"
            fields={[
              {
                name: 'category',
                label: 'complaint.field.category',
                type: 'select',
                options: CATEGORIES.map((c) => ({ value: c, label: t(`complaint.category.${c}`) })),
              },
              { name: 'title', label: 'complaint.field.title' },
              { name: 'file', label: 'complaint.field.file', type: 'file', required: true },
            ]}
            onSave={(v, files) => {
              const form = new FormData();
              if (files.file !== undefined) form.append('file', files.file);
              form.append('category', v.category ?? '');
              if (v.title !== undefined && v.title !== '') form.append('title', v.title);
              return send('/documents', 'POST', form);
            }}
          />
        ) : null}
      </section>

      <section className="wp3-section">
        <h2>{t('complaint.section.investigation')}</h2>
        <ul>
          {complaint.sessions.map((x) => (
            <li key={x.id}>
              {day(x.heldOn)} · {x.attendees} — {x.proceedings}
              {x.nextOn === null ? '' : ` · ${t('complaint.nextSession', { date: day(x.nextOn) })}`}
              {x.requiredBefore === null ? '' : ` · ${t('complaint.requiredBefore', { what: x.requiredBefore })}`}
            </li>
          ))}
        </ul>
        {investigating ? (
          <RecordForm
            title="complaint.addSession"
            fields={[
              { name: 'heldOn', label: 'complaint.field.sessionDate', type: 'date', required: true },
              { name: 'attendees', label: 'complaint.field.attendees', required: true },
              { name: 'proceedings', label: 'complaint.field.proceedings', type: 'textarea', required: true },
              { name: 'nextOn', label: 'complaint.field.nextOn', type: 'date' },
              { name: 'requiredBefore', label: 'complaint.field.requiredBefore' },
            ]}
            onSave={(v) =>
              send('/sessions', 'POST', {
                heldOn: v.heldOn,
                attendees: v.attendees,
                proceedings: v.proceedings,
                nextOn: orNull(v.nextOn),
                requiredBefore: orNull(v.requiredBefore),
              })
            }
          />
        ) : null}
        <h3>{t('complaint.section.requests')}</h3>
        <ul>
          {complaint.requests.map((r) => (
            <li key={r.id}>
              {day(r.requestedOn)} · {t(`complaint.request.${r.kind}`)} — {r.description}{' '}
              {r.respondedOn === null ? (
                <span className="judicial-badge">{t('complaint.unanswered')}</span>
              ) : (
                <span>
                  {t('complaint.answered', { date: day(r.respondedOn) })}
                  {r.responseNote === null ? '' : ` — ${r.responseNote}`}
                </span>
              )}
              {open && r.respondedOn === null ? (
                <RecordForm
                  title="complaint.recordResponse"
                  fields={[
                    { name: 'respondedOn', label: 'complaint.field.respondedOn', type: 'date', required: true },
                    { name: 'note', label: 'complaint.field.note' },
                  ]}
                  onSave={(v) => send(`/requests/${r.id}/response`, 'PUT', { respondedOn: v.respondedOn, note: orNull(v.note), version: r.version })}
                />
              ) : null}
            </li>
          ))}
        </ul>
        {investigating ? (
          <RecordForm
            title="complaint.addRequest"
            fields={[
              {
                name: 'kind',
                label: 'complaint.field.requestKind',
                type: 'select',
                options: REQUEST_KINDS.map((k) => ({ value: k, label: t(`complaint.request.${k}`) })),
              },
              { name: 'description', label: 'complaint.field.description', type: 'textarea', required: true },
              { name: 'requestedOn', label: 'complaint.field.requestedOn', type: 'date', required: true },
            ]}
            onSave={(v) => send('/requests', 'POST', { kind: v.kind, description: v.description, requestedOn: v.requestedOn })}
          />
        ) : null}
      </section>

      <section className="wp3-section">
        <h2>{t('complaint.section.decision')}</h2>
        {complaint.archive === null ? null : (
          <p>
            {t('complaint.archivedOn', { date: day(complaint.archive.decidedOn), known: day(complaint.archive.authorityKnewOn) })} —{' '}
            {complaint.archive.reason}
          </p>
        )}
        {s.status === 'UNDER_INVESTIGATION' ? (
          decisionCopies.length === 0 ? (
            <p className="case-field-hint">{t('complaint.needDecisionCopy')}</p>
          ) : (
            <RecordForm
              title="complaint.recordArchive"
              fields={[
                { name: 'reason', label: 'complaint.field.archiveReason', type: 'textarea', required: true },
                { name: 'decidedOn', label: 'complaint.field.decidedOn', type: 'date', required: true },
                { name: 'authorityKnewOn', label: 'complaint.field.knownOn', type: 'date', required: true },
                {
                  name: 'decisionDocumentId',
                  label: 'complaint.field.decisionCopy',
                  type: 'select',
                  options: decisionCopies.map((d) => ({ value: d.id, label: d.title })),
                },
              ]}
              onSave={(v) => send('/archive-decision', 'POST', v)}
            />
          )
        ) : null}
        {s.status === 'ARCHIVED' || complaint.grievance !== null ? <p className="case-notice">{t('complaint.noGrievancePeriod')}</p> : null}
        {complaint.grievance === null ? null : (
          <p>
            {t(`complaint.grievance.${complaint.grievance.decision}`)} · {day(complaint.grievance.decidedOn)}
            {complaint.grievance.approverName === null ? '' : ` · ${t('complaint.approvedBy', { name: complaint.grievance.approverName })}`}
            {complaint.grievance.reason === null ? '' : ` — ${complaint.grievance.reason}`}
          </p>
        )}
        {s.status === 'ARCHIVED' && complaint.grievance === null ? (
          <RecordForm
            title="complaint.recordGrievance"
            fields={[
              {
                name: 'decision',
                label: 'complaint.field.grievance',
                type: 'select',
                options: [
                  { value: 'GRIEVANCE', label: t('complaint.grievance.GRIEVANCE') },
                  { value: 'NO_GRIEVANCE', label: t('complaint.grievance.NO_GRIEVANCE') },
                ],
              },
              { name: 'reason', label: 'complaint.field.reason' },
              { name: 'approverName', label: 'complaint.field.approver' },
              { name: 'decidedOn', label: 'complaint.field.decidedOn', type: 'date', required: true },
            ]}
            onSave={(v) =>
              send('/grievance-decision', 'POST', {
                decision: v.decision,
                reason: orNull(v.reason),
                approverName: orNull(v.approverName),
                decidedOn: v.decidedOn,
              })
            }
          />
        ) : null}
        {s.status === 'ARCHIVED' && complaint.grievance?.decision === 'NO_GRIEVANCE' ? (
          <button type="button" onClick={() => { act('/close', 'POST', { version: complaint.version }); }}>
            {t('complaint.close')}
          </button>
        ) : null}

        {s.status === 'UNDER_INVESTIGATION' || complaint.referral !== null ? (
          <>
            <h3>{t('complaint.section.referral')}</h3>
            <p className="case-notice">{t('complaint.referralPending')}</p>
            {complaint.referral === null ? null : (
              <p>
                {complaint.referral.referredOn === null ? '' : `${day(complaint.referral.referredOn)} · `}
                {(locale === 'ar' ? complaint.referral.courtNameAr : complaint.referral.courtNameEn) ?? ''}
                {complaint.referral.courtCaseNumber === null ? '' : ` · ${complaint.referral.courtCaseNumber}`}
                {complaint.referral.charges === null ? '' : ` — ${complaint.referral.charges}`}
                {complaint.referral.missing.length === 0
                  ? ''
                  : ` · ${t('complaint.missing', { fields: complaint.referral.missing.map((m) => t(`complaint.referral.${m}`)).join(', ') })}`}
              </p>
            )}
            {s.status === 'UNDER_INVESTIGATION' ? (
              <RecordForm
                key={`referral-${String(complaint.referral?.version ?? 'new')}`}
                title="complaint.recordReferral"
                fields={[
                  { name: 'referredOn', label: 'complaint.referral.referredOn', type: 'date', initial: complaint.referral?.referredOn ?? '' },
                  {
                    name: 'courtId',
                    label: 'complaint.referral.courtId',
                    type: 'select',
                    initial: complaint.referral?.courtId ?? '',
                    options: [
                      { value: '', label: '—' },
                      ...(courts.data?.items ?? []).map((c) => ({ value: c.id, label: locale === 'ar' ? c.nameAr : c.nameEn })),
                    ],
                  },
                  { name: 'courtCaseNumber', label: 'complaint.referral.courtCaseNumber', initial: complaint.referral?.courtCaseNumber ?? '' },
                  { name: 'charges', label: 'complaint.referral.charges', type: 'textarea', initial: complaint.referral?.charges ?? '' },
                ]}
                onSave={(v) =>
                  send('/referral-draft', 'PUT', {
                    referredOn: orNull(v.referredOn),
                    courtId: orNull(v.courtId),
                    courtCaseNumber: orNull(v.courtCaseNumber),
                    charges: orNull(v.charges),
                    version: complaint.referral?.version ?? null,
                  })
                }
              />
            ) : null}
          </>
        ) : null}
      </section>

      <section className="wp3-section">
        <h2>{t('complaint.section.access')}</h2>
        <p className="case-field-hint">{t('complaint.visibility')}</p>
        <ul>
          {complaint.access.map((a) => (
            <li key={a.userId}>
              {a.name}
              {open ? (
                <button type="button" onClick={() => { act(`/access/${a.userId}`, 'DELETE'); }}>
                  {t('complaint.revoke', { name: a.name })}
                </button>
              ) : null}
            </li>
          ))}
        </ul>
        {open ? (
          <RecordForm
            title="complaint.grant"
            fields={[
              {
                name: 'userId',
                label: 'complaint.field.member',
                type: 'select',
                required: true,
                options: [{ value: '', label: '—' }, ...members.map((m) => ({ value: m.id, label: m.displayName }))],
              },
            ]}
            onSave={(v) => send('/access', 'POST', { userId: v.userId })}
          />
        ) : null}
      </section>

      <section className="wp3-section">
        <h2>{t('complaint.section.history')}</h2>
        <ul>
          {complaint.history.map((h) => (
            <li key={`${h.changedAt}-${h.toStatus}`}>
              {day(h.changedAt.slice(0, 10))} — {t(`complaint.status.${h.toStatus}`)} · {h.changedByName}
            </li>
          ))}
        </ul>
      </section>
    </>
  );
}
