import { useContext, useId, useState, type SyntheticEvent } from 'react';
import { PagedSelect } from '../../components/PagedSelect';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { AuthContext } from '../auth/AuthContext';
import { CircuitPicker } from '../courts/CircuitPicker';
import type { Court } from '../courts/courtsApi';
import type { Permission } from '../../api/permissions';
import { listCaseDocuments } from '../operations/documents/documentsApi';
import { useLoad } from '../pleadings/useLoad';
import { formatDate } from './dates';
import {
  addAppealDocument,
  recordAppeal,
  recordDecision,
  removeAppealDocument,
  voidAppeal,
  type Appeal,
  type AppealDecision,
  type PostJudgment,
} from './postJudgmentApi';
import { listCourtsPage } from './proceedingsApi';

interface Props {
  record: PostJudgment;
  appealType: 'APPEAL' | 'CASSATION';
  judgmentDate: string;
  caseId: string;
  mayEdit: boolean;
  busy: boolean;
  run: (request: () => Promise<PostJudgment>) => Promise<boolean>;
  onProceedingRecorded: (() => void) | undefined;
}

const today = () => new Date().toISOString().slice(0, 10);
const blankToNull = (value: string) => (value.trim() === '' ? null : value.trim());

/**
 * The authority's decisions and the appeals of a judgment (LD-062): recorded facts, one appeal per party, each with its
 * own proceeding at the next level. Nothing here computes a period or makes the judgment final.
 */
export function AppealsSection(props: Props) {
  const { record, appealType, mayEdit } = props;
  const { t, locale } = useI18n();
  const filed = new Set(record.appeals.filter((a) => a.status === 'FILED').map((a) => a.litigantId));
  const eligible = record.litigants.filter(
    (l) => !filed.has(l.id) && !(l.kind === 'CITRA' && record.citraDecision === 'NOT_APPEAL'),
  );
  const nameOf = (id: string) => record.litigants.find((l) => l.id === id)?.name ?? '';

  return (
    <>
      <h5>{t('postj.decide.title')}</h5>
      {record.decisions.length === 0 ? null : (
        <ul>
          {record.decisions.map((d, index) => (
            <li key={`${d.decidedOn}-${String(index)}`}>
              {t('postj.decide.line', { date: formatDate(d.decidedOn, locale), decision: t(`postj.decision.${d.decision}`) })}
              {d.approverName === null ? '' : ` · ${t('postj.decide.approvedBy', { name: d.approverName })}`}
              {d.reason === null ? '' : ` — ${d.reason}`}
            </li>
          ))}
        </ul>
      )}
      {record.citraDecision === 'NOT_APPEAL' ? <p className="judicial-hint">{t('postj.decide.noFinality')}</p> : null}
      {mayEdit ? <DecisionEntry {...props} /> : null}

      <h5>{t('postj.appeals.title')}</h5>
      {record.appeals.length === 0 ? <p className="judicial-hint">{t('postj.appeals.none')}</p> : null}
      <ul className="post-judgment-litigants">
        {record.appeals.map((appeal) => (
          <AppealRow key={`${appeal.id}-${String(appeal.version)}`} appeal={appeal} name={nameOf(appeal.litigantId)} {...props} />
        ))}
      </ul>
      {mayEdit && eligible.length > 0 ? (
        <AppealEntry key={`${appealType}-${String(record.appeals.length)}`} eligible={eligible} {...props} />
      ) : null}
    </>
  );
}

function DecisionEntry({ record, judgmentDate, busy, run }: Props) {
  const { t } = useI18n();
  const id = useId();
  const [open, setOpen] = useState(false);
  const [decision, setDecision] = useState<AppealDecision['decision']>('NOT_APPEAL');
  const [reason, setReason] = useState('');
  const [approver, setApprover] = useState('');
  const [decidedOn, setDecidedOn] = useState('');
  const notAppeal = decision === 'NOT_APPEAL';

  if (!open) {
    return (
      <button
        type="button"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('postj.decide.record')}
      </button>
    );
  }
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    void run(() =>
      recordDecision(record.judgmentId, {
        decision,
        reason: blankToNull(reason),
        approverName: blankToNull(approver),
        decidedOn,
      }),
    ).then((ok) => {
      if (ok) setOpen(false);
    });
  };
  return (
    <form onSubmit={submit}>
      <label htmlFor={`${id}-decision`}>{t('postj.decide.decision')}</label>
      <select
        id={`${id}-decision`}
        value={decision}
        onChange={(e) => {
          setDecision(e.target.value === 'APPEAL' ? 'APPEAL' : 'NOT_APPEAL');
        }}
      >
        <option value="NOT_APPEAL">{t('postj.decision.NOT_APPEAL')}</option>
        <option value="APPEAL">{t('postj.decision.APPEAL')}</option>
      </select>
      <label htmlFor={`${id}-reason`}>{t('postj.decide.reason')}</label>
      <input
        id={`${id}-reason`}
        required={notAppeal}
        maxLength={2000}
        value={reason}
        onChange={(e) => {
          setReason(e.target.value);
        }}
      />
      <label htmlFor={`${id}-approver`}>{t('postj.decide.approver')}</label>
      <input
        id={`${id}-approver`}
        required={notAppeal}
        maxLength={200}
        value={approver}
        onChange={(e) => {
          setApprover(e.target.value);
        }}
      />
      <label htmlFor={`${id}-date`}>{t('postj.decide.date')}</label>
      <input
        id={`${id}-date`}
        type="date"
        required
        min={judgmentDate}
        max={today()}
        value={decidedOn}
        onChange={(e) => {
          setDecidedOn(e.target.value);
        }}
      />
      <button type="submit" disabled={busy}>
        {t('postj.decide.save')}
      </button>
      <button
        type="button"
        onClick={() => {
          setOpen(false);
        }}
      >
        {t('postj.cancel')}
      </button>
    </form>
  );
}

function AppealEntry({
  record,
  appealType,
  judgmentDate,
  busy,
  run,
  onProceedingRecorded,
  eligible,
}: Props & { eligible: PostJudgment['litigants'] }) {
  const { t, locale } = useI18n();
  const id = useId();
  const mayCreate = useHas('PROCEEDING_MANAGE');
  const [open, setOpen] = useState(false);
  const [litigant, setLitigant] = useState(eligible[0]?.id ?? '');
  const [existing, setExisting] = useState(record.linkable[0]?.proceedingId ?? '');
  const [courtId, setCourtId] = useState('');
  const [circuitId, setCircuitId] = useState('');
  const [number, setNumber] = useState('');
  const [year, setYear] = useState('');
  const [filedOn, setFiledOn] = useState('');
  const [note, setNote] = useState('');
  // Without the right to record proceedings, only an existing one can be linked.
  if (!mayCreate && record.linkable.length === 0) return null;
  if (!open) {
    return (
      <button
        type="button"
        onClick={() => {
          setOpen(true);
        }}
      >
        {t('postj.appeals.record')}
      </button>
    );
  }
  const creating = existing === '';
  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    void run(() =>
      recordAppeal(
        record.judgmentId,
        creating
          ? {
              litigantId: litigant,
              courtId: courtId === '' ? undefined : courtId,
              courtCaseNumber: number.trim(),
              courtCaseYear: year.trim() === '' ? null : Number(year),
              filedOn: blankToNull(filedOn),
              ...(circuitId === '' ? {} : { circuitId }),
              note: blankToNull(note),
            }
          : { litigantId: litigant, existingProceedingId: existing, note: blankToNull(note) },
      ),
    ).then((ok) => {
      if (!ok) return;
      setOpen(false);
      if (creating) onProceedingRecorded?.();
    });
  };

  return (
    <form onSubmit={submit} aria-label={t('postj.appeals.record')}>
      <label htmlFor={`${id}-by`}>{t('postj.appeals.by')}</label>
      <select
        id={`${id}-by`}
        value={litigant}
        onChange={(e) => {
          setLitigant(e.target.value);
        }}
      >
        {eligible.map((l) => (
          <option key={l.id} value={l.id}>
            {t(l.kind === 'CITRA' ? 'postj.litigant.CITRA' : 'postj.litigant.OPPOSING')}: {l.name}
          </option>
        ))}
      </select>
      {record.linkable.length === 0 ? null : (
        <>
          <label htmlFor={`${id}-existing`}>{t('postj.appeals.proceeding')}</label>
          <select
            id={`${id}-existing`}
            value={existing}
            onChange={(e) => {
              setExisting(e.target.value);
            }}
          >
            {record.linkable.map((p) => (
              <option key={p.proceedingId} value={p.proceedingId}>
                {t('postj.appeals.existing', {
                  number: p.courtCaseNumber,
                  year: String(p.courtCaseYear),
                  date: formatDate(p.filingDate, locale),
                })}
              </option>
            ))}
            {mayCreate ? <option value="">{t('postj.appeals.newProceeding')}</option> : null}
          </select>
        </>
      )}
      {!creating ? null : (
        <>
          <label htmlFor={`${id}-court`}>{t('postj.appeals.court')}</label>
          <PagedSelect<Court>
            selectProps={{ id: `${id}-court`, required: true }}
            value={courtId}
            onChange={(court) => {
              setCourtId(court);
              setCircuitId('');
            }}
            load={(page, query, signal) => listCourtsPage(appealType, page, query, signal)}
            optionLabel={(court) => (locale === 'ar' ? court.nameAr : court.nameEn)}
            serverSearch
            searchLabel={t('proceedings.searchCourts')}
            chooseLabel={t('proceedings.choose')}
          />
          <CircuitPicker courtId={courtId} level={appealType} value={circuitId} onChange={setCircuitId} selectProps={{ id: `${id}-circuit` }} />
          <label htmlFor={`${id}-number`}>{t('postj.appeals.number')}</label>
          <input
            id={`${id}-number`}
            required
            dir="ltr"
            maxLength={32}
            value={number}
            onChange={(e) => {
              setNumber(e.target.value);
            }}
          />
          <label htmlFor={`${id}-year`}>{t('postj.appeals.year')}</label>
          <input
            id={`${id}-year`}
            required
            dir="ltr"
            inputMode="numeric"
            value={year}
            onChange={(e) => {
              setYear(e.target.value);
            }}
          />
          <label htmlFor={`${id}-filed`}>{t('postj.appeals.filedOn')}</label>
          <input
            id={`${id}-filed`}
            type="date"
            required
            min={judgmentDate}
            max={today()}
            value={filedOn}
            onChange={(e) => {
              setFiledOn(e.target.value);
            }}
          />
        </>
      )}
      <label htmlFor={`${id}-note`}>{t('postj.appeals.note')}</label>
      <input
        id={`${id}-note`}
        maxLength={1000}
        value={note}
        onChange={(e) => {
          setNote(e.target.value);
        }}
      />
      <button type="submit" disabled={busy}>
        {t('postj.appeals.save')}
      </button>
      <button
        type="button"
        onClick={() => {
          setOpen(false);
        }}
      >
        {t('postj.cancel')}
      </button>
    </form>
  );
}

function AppealRow({ appeal, name, record, caseId, mayEdit, busy, run }: Props & { appeal: Appeal; name: string }) {
  const { t, locale } = useI18n();
  const id = useId();
  const mayLink = useHas('DOCUMENT_VIEW') && mayEdit && appeal.status === 'FILED';
  const [reason, setReason] = useState('');
  const [voiding, setVoiding] = useState(false);
  const [linking, setLinking] = useState(false);
  const line = t('postj.appeals.line', {
    type: t(`postj.type.${appeal.appealType}`),
    number: appeal.courtCaseNumber,
    year: String(appeal.courtCaseYear),
    date: formatDate(appeal.filedOn, locale),
  });
  const capacity: MessageKey = `postj.capacity.${appeal.appealType}.${appeal.citraCapacity}`;

  return (
    <li aria-label={`${line}: ${name}`}>
      <p>
        <strong>{name}</strong> — {line}
        {appeal.status === 'VOID' ? <span className="judicial-badge">{t('postj.appeals.voided', { reason: appeal.voidReason ?? '' })}</span> : null}
      </p>
      <p>
        {locale === 'ar' ? appeal.courtNameAr : appeal.courtNameEn}
        {appeal.circuitName === null ? '' : ` · ${t('postj.appeals.circuit', { name: appeal.circuitName })}`}
      </p>
      <p>{t('postj.appeals.capacity', { capacity: t(capacity) })}</p>
      {appeal.note === null ? null : <p>{appeal.note}</p>}
      {appeal.documents.length === 0 ? null : (
        <ul>
          {appeal.documents.map((d) => (
            <li key={d.documentId}>
              <a href={`/api/v1/documents/${d.documentId}/content`}>{d.title}</a>
              {mayLink ? (
                <button type="button" disabled={busy} onClick={() => void run(() => removeAppealDocument(record.judgmentId, appeal.id, d.documentId))}>
                  {t('postj.appeals.removeDocument', { title: d.title })}
                </button>
              ) : null}
            </li>
          ))}
        </ul>
      )}
      {!mayLink ? null : !linking ? (
        <button
          type="button"
          onClick={() => {
            setLinking(true);
          }}
        >
          {t('postj.appeals.addDocument')}
        </button>
      ) : (
        <DocumentLink
          caseId={caseId}
          taken={new Set(appeal.documents.map((d) => d.documentId))}
          busy={busy}
          onLink={(documentId) =>
            run(() => addAppealDocument(record.judgmentId, appeal.id, documentId)).then((ok) => {
              if (ok) setLinking(false);
            })
          }
        />
      )}
      {!mayEdit || appeal.status !== 'FILED' ? null : !voiding ? (
        <button
          type="button"
          onClick={() => {
            setVoiding(true);
          }}
        >
          {t('postj.appeals.void')}
        </button>
      ) : (
        <>
          <label htmlFor={`${id}-void`}>{t('postj.appeals.voidReason')}</label>
          <input
            id={`${id}-void`}
            maxLength={1000}
            value={reason}
            onChange={(e) => {
              setReason(e.target.value);
            }}
          />
          <button
            type="button"
            disabled={busy || reason.trim() === ''}
            onClick={() => void run(() => voidAppeal(record.judgmentId, appeal.id, reason.trim(), appeal.version))}
          >
            {t('postj.appeals.void')}
          </button>
        </>
      )}
    </li>
  );
}

interface LinkProps {
  caseId: string;
  taken: Set<string>;
  busy: boolean;
  onLink: (documentId: string) => Promise<void>;
}

function DocumentLink({ caseId, taken, busy, onLink }: LinkProps) {
  const { t } = useI18n();
  const id = useId();
  const loaded = useLoad((signal) => listCaseDocuments(caseId, signal), [caseId]);
  const [chosen, setChosen] = useState('');
  const options = (loaded.data ?? []).filter((d) => !taken.has(d.id) && !d.withdrawnAt);
  return (
    <>
      <label htmlFor={`${id}-document`}>{t('postj.appeals.document')}</label>
      <select
        id={`${id}-document`}
        value={chosen}
        onChange={(e) => {
          setChosen(e.target.value);
        }}
      >
        <option value="">{t('proceedings.choose')}</option>
        {options.map((d) => (
          <option key={d.id} value={d.id}>
            {d.title}
          </option>
        ))}
      </select>
      <button type="button" disabled={busy || chosen === ''} onClick={() => void onLink(chosen)}>
        {t('postj.appeals.addDocument')}
      </button>
    </>
  );
}

function useHas(permission: Permission): boolean {
  const state = useContext(AuthContext)?.state;
  return state?.status === 'signedIn' && state.me.permissions.includes(permission);
}

