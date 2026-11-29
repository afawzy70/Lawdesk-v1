import { useId, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { useI18n } from '../../i18n/I18nContext';
import { withLang } from '../../i18n/locale';
import { usePageTitle } from '../../i18n/usePageTitle';
import { formatDate } from '../cases/format';
import { useLoad } from '../pleadings/useLoad';
import { AlertSettings } from './AlertSettings';
import { createComplaint, listComplaints, RESPONDENT_KINDS, STATUSES } from './api';
import { complaintBody, complaintFields, orNull } from './fields';
import { RecordForm } from './RecordForm';
import { useMembers } from './useMembers';
import '../followup/followup.css';

/** The complaints the signed-in member may see, and the form that records a new one. */
export function ComplaintsPage() {
  const { t, locale } = useI18n();
  usePageTitle(t('complaint.title'));
  const id = useId();
  const navigate = useNavigate();
  const members = useMembers();
  const [status, setStatus] = useState('');
  const [page, setPage] = useState(0);
  const loaded = useLoad((signal) => listComplaints(status, page, signal), [status, page]);

  if (loaded.status === 403) {
    return (
      <>
        <h1>{t('complaint.title')}</h1>
        <p className="case-notice">{t('complaint.membersOnly')}</p>
      </>
    );
  }
  const respondentFields = [1, 2, 3].flatMap((n) => [
    { name: `respondent${String(n)}`, label: `complaint.field.respondent${String(n) as '1' | '2' | '3'}` as const, required: n === 1 },
    {
      name: `kind${String(n)}`,
      label: 'complaint.field.respondentKind' as const,
      type: 'select' as const,
      options: RESPONDENT_KINDS.map((k) => ({ value: k, label: t(`complaint.kind.${k}`) })),
    },
    { name: `identifier${String(n)}`, label: 'complaint.field.identifier' as const },
  ]);

  return (
    <>
      <h1>{t('complaint.title')}</h1>
      <p className="case-field-hint">{t('complaint.visibility')}</p>
      <RecordForm
        title="complaint.new"
        fields={[...complaintFields(members), ...respondentFields]}
        onSave={async (values) => {
          const respondents = [1, 2, 3]
            .filter((n) => values[`respondent${String(n)}`] !== '')
            .map((n) => ({
              name: values[`respondent${String(n)}`],
              kind: values[`kind${String(n)}`],
              identifier: orNull(values[`identifier${String(n)}`]),
            }));
          const created = await createComplaint({ ...complaintBody(values), respondents });
          void navigate(withLang(`/complaints/${created.summary.id}`, locale));
        }}
      />
      <div className="case-field">
        <label htmlFor={`${id}-status`}>{t('complaint.field.status')}</label>
        <select
          id={`${id}-status`}
          value={status}
          onChange={(e) => {
            setStatus(e.target.value);
            setPage(0);
          }}
        >
          <option value="">{t('complaint.all')}</option>
          {STATUSES.map((s) => (
            <option key={s} value={s}>
              {t(`complaint.status.${s}`)}
            </option>
          ))}
        </select>
      </div>
      {loaded.status !== null ? <p role="alert">{t('complaint.error.load')}</p> : null}
      {loaded.data?.items.length === 0 ? <p>{t('complaint.empty')}</p> : null}
      <ul>
        {(loaded.data?.items ?? []).map((c) => (
          <li key={c.id}>
            <Link to={withLang(`/complaints/${c.id}`, locale)}>{c.internalNumber}</Link> — {c.prosecution} ·{' '}
            {formatDate(c.submittedOn, locale)} · {t(`complaint.status.${c.status}`)} · {c.researcherName}
          </li>
        ))}
      </ul>
      {(loaded.data?.totalPages ?? 0) > 1 ? (
        <p>
          <button type="button" disabled={page === 0} onClick={() => { setPage(page - 1); }}>
            {t('complaint.previous')}
          </button>
          <button type="button" disabled={page + 1 >= (loaded.data?.totalPages ?? 0)} onClick={() => { setPage(page + 1); }}>
            {t('complaint.next')}
          </button>
        </p>
      ) : null}
      <AlertSettings />
    </>
  );
}
