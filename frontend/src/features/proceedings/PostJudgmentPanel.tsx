import { useContext, useId, useState, type SyntheticEvent } from 'react';
import { ApiError } from '../../api/http';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { en } from '../../i18n/messages/en';
import { AuthContext } from '../auth/AuthContext';
import { useLoad } from '../pleadings/useLoad';
import { AppealsSection } from './AppealsSection';
import { formatDate } from './dates';
import {
  addLitigant,
  getPostJudgment,
  registerPostJudgment,
  savePeriodDraft,
  voidPeriodDraft,
  type Litigant,
  type PeriodDraft,
  type PostJudgment,
} from './postJudgmentApi';

function known(key: string): key is MessageKey {
  return key in en;
}

function ruleMessage(rule: string | null | undefined): MessageKey {
  const key = `postj.rule.${rule ?? ''}`;
  return known(key) ? key : 'postj.error.save';
}

function errorMessage(error: unknown): MessageKey {
  if (!(error instanceof ApiError)) return 'postj.error.save';
  if (error.status === 400) return 'postj.error.fields';
  if (error.status === 403) return 'postj.error.forbidden';
  if (error.status === 409) return 'postj.error.conflict';
  if (error.status === 422) return ruleMessage(error.problem?.rule);
  return 'postj.error.save';
}

interface Props {
  judgmentId: string;
  judgmentDate: string;
  caseId: string;
  /** Called after an appeal recorded a new next-level proceeding, so the stages can be read again. */
  onProceedingRecorded?: () => void;
}

/**
 * "After the judgment" (LD-061): the procedural status, the position of each side and each litigant's own draft of when
 * its appeal period starts. It never shows an end date: none is computed until a legal setting is approved.
 */
export function PostJudgmentPanel({ judgmentId, judgmentDate, caseId, onProceedingRecorded }: Props) {
  const { t, locale } = useI18n();
  const headingId = useId();
  const state = useContext(AuthContext)?.state;
  const mayEdit = state?.status === 'signedIn' && state.me.permissions.includes('JUDGMENT_MANAGE');
  const loaded = useLoad((signal) => getPostJudgment(judgmentId, signal), [judgmentId]);
  const [saved, setSaved] = useState<PostJudgment | null>(null);
  const [error, setError] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirming, setConfirming] = useState(false);

  const record = saved?.judgmentId === judgmentId ? saved : loaded.data;

  const run = async (request: () => Promise<PostJudgment>): Promise<boolean> => {
    setBusy(true);
    setError(null);
    try {
      setSaved(await request());
      return true;
    } catch (e) {
      setError(errorMessage(e));
      return false;
    } finally {
      setBusy(false);
    }
  };

  if (loaded.status !== null) return <p role="alert">{t('postj.error.load')}</p>;
  if (record === null) return null;

  return (
    <section className="post-judgment" aria-labelledby={headingId}>
      <h4 id={headingId}>{t('postj.title')}</h4>
      {error === null ? null : (
        <p role="alert" className="judicial-alert">
          {t(error)}
        </p>
      )}
      {!record.registered ? (
        record.blockedBy !== null ? (
          <p className="judicial-hint">{t(ruleMessage(record.blockedBy))}</p>
        ) : !mayEdit ? (
          <p className="judicial-hint">{t('postj.none')}</p>
        ) : confirming ? (
          <div>
            <p>{t('postj.register.warning')}</p>
            <button type="button" disabled={busy} onClick={() => void run(() => registerPostJudgment(judgmentId))}>
              {t('postj.register.confirm')}
            </button>
            <button
              type="button"
              onClick={() => {
                setConfirming(false);
              }}
            >
              {t('postj.cancel')}
            </button>
          </div>
        ) : (
          <button
            type="button"
            onClick={() => {
              setConfirming(true);
            }}
          >
            {t('postj.register')}
          </button>
        )
      ) : (
        <>
          <p className="judicial-hint">{t('postj.noEndDate')}</p>
          <dl className="post-judgment-status">
            <dt>{t('postj.proceduralStatus')}</dt>
            <dd>{record.proceduralStatus === null ? '' : t(`postj.status.${record.proceduralStatus}`)}</dd>
            <dt>{t('postj.citraDecision')}</dt>
            <dd>{t(`postj.decision.${record.citraDecision ?? 'UNDECIDED'}`)}</dd>
            <dt>{t('postj.judicialStatus')}</dt>
            <dd>{t(record.judicialStatus === 'APPEAL_FILED' ? 'postj.judicial.APPEAL_FILED' : 'postj.judicial.notDetermined')}</dd>
          </dl>
          <ul className="post-judgment-litigants">
            {record.litigants.map((litigant) => (
              <LitigantRow
                key={`${litigant.id}-${String(litigant.draft?.version ?? 'new')}-${litigant.draft?.id ?? ''}`}
                litigant={litigant}
                judgmentDate={judgmentDate}
                editable={mayEdit && record.appealType !== null}
                busy={busy}
                onSave={(body) => run(() => savePeriodDraft(judgmentId, litigant.id, body))}
                onVoid={(reason, version) => run(() => voidPeriodDraft(judgmentId, litigant.id, reason, version))}
              />
            ))}
          </ul>
          {record.appealType === null ? <p className="judicial-hint">{t('postj.rule.NO_FURTHER_APPEAL_LEVEL')}</p> : null}
          {mayEdit && record.candidates.length > 0 ? (
            <LateLitigant candidates={record.candidates} busy={busy} onAdd={(party, reason) => run(() => addLitigant(judgmentId, party, reason))} />
          ) : null}
          {record.appealType === null ? null : (
            <AppealsSection
              record={record}
              appealType={record.appealType}
              judgmentDate={judgmentDate}
              caseId={caseId}
              mayEdit={mayEdit}
              busy={busy}
              run={run}
              onProceedingRecorded={onProceedingRecorded}
            />
          )}
          <h5>{t('postj.history')}</h5>
          <ul>
            {record.history.map((h) => (
              <li key={`${h.changedAt}-${h.toStatus}`}>
                {formatDate(h.changedAt.slice(0, 10), locale)} — {t(`postj.status.${h.toStatus}`)}
              </li>
            ))}
          </ul>
        </>
      )}
    </section>
  );
}

interface RowProps {
  litigant: Litigant;
  judgmentDate: string;
  editable: boolean;
  busy: boolean;
  onSave: (body: { startOn: string; startBasis: PeriodDraft['startBasis']; note: string | null; version: number | null }) => Promise<boolean>;
  onVoid: (reason: string, version: number) => Promise<boolean>;
}

function LitigantRow({ litigant, judgmentDate, editable, busy, onSave, onVoid }: RowProps) {
  const { t, locale } = useI18n();
  const id = useId();
  const draft = litigant.draft;
  const [open, setOpen] = useState(false);
  const [basis, setBasis] = useState<PeriodDraft['startBasis']>(draft?.startBasis ?? 'JUDGMENT_DATE');
  const [startOn, setStartOn] = useState(draft?.startOn ?? judgmentDate);
  const [note, setNote] = useState(draft?.note ?? '');
  const [reason, setReason] = useState('');

  const submit = (event: SyntheticEvent) => {
    event.preventDefault();
    void onSave({
      // A period counted from the judgment starts on the judgment's own date.
      startOn: basis === 'JUDGMENT_DATE' ? judgmentDate : startOn,
      startBasis: basis,
      note: note.trim() === '' ? null : note.trim(),
      version: draft?.version ?? null,
    });
  };

  const who = t(litigant.kind === 'CITRA' ? 'postj.litigant.CITRA' : 'postj.litigant.OPPOSING');
  return (
    <li aria-label={`${who}: ${litigant.name}`}>
      <p>
        <strong>{who}:</strong> {litigant.name}
      </p>
      {draft === null ? (
        <p className="judicial-hint">{t('postj.draft.none')}</p>
      ) : (
        <p>
          {t('postj.draft.starts', { date: formatDate(draft.startOn, locale), basis: t(`postj.basis.${draft.startBasis}`) })}{' '}
          <span className="judicial-badge">{t('postj.draft.badge')}</span>
          {draft.note === null ? null : ` — ${draft.note}`}
        </p>
      )}
      {!editable ? null : !open ? (
        <button
          type="button"
          onClick={() => {
            setOpen(true);
          }}
        >
          {t(draft === null ? 'postj.draft.record' : 'postj.draft.change')}
        </button>
      ) : (
        <form onSubmit={submit}>
          <label htmlFor={`${id}-basis`}>{t('postj.draft.basis')}</label>
          <select
            id={`${id}-basis`}
            value={basis}
            onChange={(e) => {
              setBasis(e.target.value === 'NOTIFICATION' ? 'NOTIFICATION' : 'JUDGMENT_DATE');
            }}
          >
            <option value="JUDGMENT_DATE">{t('postj.basis.JUDGMENT_DATE')}</option>
            <option value="NOTIFICATION">{t('postj.basis.NOTIFICATION')}</option>
          </select>
          <label htmlFor={`${id}-start`}>{t('postj.draft.startOn')}</label>
          <input
            id={`${id}-start`}
            type="date"
            required
            min={judgmentDate}
            disabled={basis === 'JUDGMENT_DATE'}
            value={basis === 'JUDGMENT_DATE' ? judgmentDate : startOn}
            onChange={(e) => {
              setStartOn(e.target.value);
            }}
          />
          <label htmlFor={`${id}-note`}>{t('postj.draft.note')}</label>
          <input
            id={`${id}-note`}
            maxLength={1000}
            value={note}
            onChange={(e) => {
              setNote(e.target.value);
            }}
          />
          <button type="submit" disabled={busy}>
            {t('postj.draft.save')}
          </button>
          <button
            type="button"
            onClick={() => {
              setOpen(false);
            }}
          >
            {t('postj.cancel')}
          </button>
          {draft === null ? null : (
            <>
              <label htmlFor={`${id}-void`}>{t('postj.draft.voidReason')}</label>
              <input
                id={`${id}-void`}
                maxLength={1000}
                value={reason}
                onChange={(e) => {
                  setReason(e.target.value);
                }}
              />
              <button type="button" disabled={busy || reason.trim() === ''} onClick={() => void onVoid(reason.trim(), draft.version)}>
                {t('postj.draft.void')}
              </button>
            </>
          )}
        </form>
      )}
    </li>
  );
}

interface LateProps {
  candidates: PostJudgment['candidates'];
  busy: boolean;
  onAdd: (partyId: string, reason: string) => Promise<boolean>;
}

function LateLitigant({ candidates, busy, onAdd }: LateProps) {
  const { t } = useI18n();
  const id = useId();
  const [party, setParty] = useState(candidates[0]?.partyId ?? '');
  const [reason, setReason] = useState('');
  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        void onAdd(party, reason.trim());
      }}
    >
      <label htmlFor={`${id}-party`}>{t('postj.late.party')}</label>
      <select
        id={`${id}-party`}
        value={party}
        onChange={(e) => {
          setParty(e.target.value);
        }}
      >
        {candidates.map((c) => (
          <option key={c.partyId} value={c.partyId}>
            {c.name}
          </option>
        ))}
      </select>
      <label htmlFor={`${id}-reason`}>{t('postj.late.reason')}</label>
      <input
        id={`${id}-reason`}
        required
        maxLength={1000}
        value={reason}
        onChange={(e) => {
          setReason(e.target.value);
        }}
      />
      <button type="submit" disabled={busy || reason.trim() === ''}>
        {t('postj.late.add')}
      </button>
    </form>
  );
}
