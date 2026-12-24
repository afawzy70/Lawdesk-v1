import { useContext, useEffect, useState } from 'react';
import { api, ApiError } from '../../api/http';
import { useI18n } from '../../i18n/I18nContext';
import type { MessageKey } from '../../i18n/catalog';
import { AuthContext } from '../auth/AuthContext';
import {
  EFFECTS_ON_AUTHORITY,
  OUTCOMES,
  listCourtsPage,
  listJudgments,
  listProceedings,
  type Judgment,
  type Proceeding,
  type Stage,
} from '../proceedings/proceedingsApi';
import type { Court } from '../courts/courtsApi';
import { getFormerParties, restoreCaseParty, type FormerParty } from './api';

/**
 * LD-076: the corrections only a system administrator makes. Each is its own action with a reason (at least 10 characters) and an
 * explicit confirmation; none of them switches a database rule off, and each is written to the administrator change log.
 */
const BASE = '/api/v1/admin/corrections';

interface Props {
  caseId: string;
  generation: number;
  onChanged: () => void;
}

function Confirmation({
  reason,
  setReason,
  confirmed,
  setConfirmed,
}: {
  reason: string;
  setReason: (value: string) => void;
  confirmed: boolean;
  setConfirmed: (value: boolean) => void;
}) {
  const { t } = useI18n();
  return (
    <>
      <div className="case-field">
        <label>
          {t('correct.reason')}
          <input
            type="text"
            maxLength={500}
            value={reason}
            onChange={(event) => {
              setReason(event.target.value);
            }}
          />
        </label>
      </div>
      <label>
        <input
          type="checkbox"
          checked={confirmed}
          onChange={(event) => {
            setConfirmed(event.target.checked);
          }}
        />{' '}
        {t('correct.confirm')}
      </label>
    </>
  );
}

function useSubmit(onDone: () => void) {
  const [message, setMessage] = useState<{ failed: boolean; key: MessageKey } | null>(null);
  const [busy, setBusy] = useState(false);
  const submit = async (path: string, body: Record<string, unknown>, success: MessageKey = 'correct.done') => {
    setBusy(true);
    setMessage(null);
    try {
      await api(`${BASE}/${path}`, { method: 'POST', body: { ...body, confirm: true } });
      setMessage({ failed: false, key: success });
      onDone();
    } catch (error) {
      setMessage({ failed: true, key: error instanceof ApiError && error.status === 409 ? 'correct.conflict' : 'correct.failed' });
    } finally {
      setBusy(false);
    }
  };
  return { message, busy, submit };
}

function Result({ message }: { message: { failed: boolean; key: MessageKey } | null }) {
  const { t } = useI18n();
  if (message === null) return null;
  return <p role={message.failed ? 'alert' : 'status'}>{t(message.key)}</p>;
}

function NumberCorrection({ proceedings, onDone }: { proceedings: Proceeding[]; onDone: () => void }) {
  const { t } = useI18n();
  const [chosen, setChosen] = useState('');
  const [number, setNumber] = useState('');
  const [year, setYear] = useState('');
  const [reason, setReason] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const { message, busy, submit } = useSubmit(onDone);
  const proceeding = proceedings.find((p) => p.id === chosen);
  const choose = (id: string) => {
    setChosen(id);
    const found = proceedings.find((p) => p.id === id);
    setNumber(found?.courtCaseNumber ?? '');
    setYear(found === undefined ? '' : String(found.courtCaseYear));
  };
  const ready = proceeding !== undefined && number.trim() !== '' && year.trim() !== '' && reason.trim().length >= 10 && confirmed;
  return (
    <form
      className="case-form"
      aria-label={t('correct.number.title')}
      onSubmit={(event) => {
        event.preventDefault();
        if (proceeding === undefined) return;
        void submit(`proceedings/${proceeding.id}/case-number`, {
          courtId: proceeding.courtId,
          courtCaseNumber: number.trim(),
          courtCaseYear: Number(year),
          version: proceeding.version,
          reason: reason.trim(),
        });
      }}
    >
      <h3>{t('correct.number.title')}</h3>
      <p className="case-field-hint">{t('correct.number.hint')}</p>
      <label>
        {t('correct.stage')}
        <select
          value={chosen}
          onChange={(event) => {
            choose(event.target.value);
          }}
        >
          <option value="" />
          {proceedings.map((p) => (
            <option key={p.id} value={p.id}>
              {t(`proceedings.stage.${p.stage}`)} — {p.courtCaseNumber}/{p.courtCaseYear}
            </option>
          ))}
        </select>
      </label>
      <label>
        {t('correct.number')}
        <input
          type="text"
          maxLength={32}
          value={number}
          onChange={(event) => {
            setNumber(event.target.value);
          }}
        />
      </label>
      <label>
        {t('correct.year')}
        <input
          type="number"
          value={year}
          onChange={(event) => {
            setYear(event.target.value);
          }}
        />
      </label>
      <Confirmation reason={reason} setReason={setReason} confirmed={confirmed} setConfirmed={setConfirmed} />
      <button type="submit" disabled={!ready || busy}>
        {t('correct.apply')}
      </button>
      <Result message={message} />
    </form>
  );
}

function JudgmentCorrection({ judgments, onDone }: { judgments: Judgment[]; onDone: () => void }) {
  const { t } = useI18n();
  const [chosen, setChosen] = useState('');
  const [date, setDate] = useState('');
  const [outcome, setOutcome] = useState('');
  const [effect, setEffect] = useState('');
  const [isFinal, setIsFinal] = useState(false);
  const [reason, setReason] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const { message, busy, submit } = useSubmit(onDone);
  const judgment = judgments.find((j) => j.id === chosen);
  const choose = (id: string) => {
    setChosen(id);
    const found = judgments.find((j) => j.id === id);
    setDate(found?.judgmentDate ?? '');
    setOutcome(found?.outcome ?? '');
    setEffect(found?.effectOnAuthority ?? '');
    setIsFinal(found?.final ?? false);
  };
  const ready = judgment !== undefined && date !== '' && outcome !== '' && effect !== '' && reason.trim().length >= 10 && confirmed;
  return (
    <form
      className="case-form"
      aria-label={t('correct.judgment.title')}
      onSubmit={(event) => {
        event.preventDefault();
        if (judgment === undefined) return;
        void submit(
          `judgments/${judgment.id}/frozen`,
          { judgmentDate: date, outcome, effectOnAuthority: effect, final: isFinal, version: judgment.version, reason: reason.trim() },
          'correct.judgment.done',
        );
      }}
    >
      <h3>{t('correct.judgment.title')}</h3>
      <p className="case-field-hint">{t('correct.judgment.hint')}</p>
      <label>
        {t('correct.judgment.which')}
        <select
          value={chosen}
          onChange={(event) => {
            choose(event.target.value);
          }}
        >
          <option value="" />
          {judgments.map((j) => (
            <option key={j.id} value={j.id}>
              {j.judgmentDate}
            </option>
          ))}
        </select>
      </label>
      <label>
        {t('correct.judgment.date')}
        <input
          type="date"
          value={date}
          onChange={(event) => {
            setDate(event.target.value);
          }}
        />
      </label>
      <label>
        {t('correct.judgment.outcome')}
        <select
          value={outcome}
          onChange={(event) => {
            setOutcome(event.target.value);
          }}
        >
          <option value="" />
          {OUTCOMES.map((o) => (
            <option key={o} value={o}>
              {t(`proceedings.outcome.${o}`)}
            </option>
          ))}
        </select>
      </label>
      <label>
        {t('correct.judgment.effect')}
        <select
          value={effect}
          onChange={(event) => {
            setEffect(event.target.value);
          }}
        >
          <option value="" />
          {EFFECTS_ON_AUTHORITY.map((e) => (
            <option key={e} value={e}>
              {t(`proceedings.effect.${e}`)}
            </option>
          ))}
        </select>
      </label>
      <label>
        <input
          type="checkbox"
          checked={isFinal}
          onChange={(event) => {
            setIsFinal(event.target.checked);
          }}
        />{' '}
        {t('correct.judgment.final')}
      </label>
      <Confirmation reason={reason} setReason={setReason} confirmed={confirmed} setConfirmed={setConfirmed} />
      <button type="submit" disabled={!ready || busy}>
        {t('correct.apply')}
      </button>
      <Result message={message} />
    </form>
  );
}

function UnrecordedStart({ caseId, onDone }: { caseId: string; onDone: () => void }) {
  const { t } = useI18n();
  const [stage, setStage] = useState<Stage>('APPEAL');
  const [courts, setCourts] = useState<Court[]>([]);
  const [court, setCourt] = useState('');
  const [number, setNumber] = useState('');
  const [year, setYear] = useState('');
  const [filed, setFiled] = useState('');
  const [reason, setReason] = useState('');
  const [confirmed, setConfirmed] = useState(false);
  const { message, busy, submit } = useSubmit(onDone);
  useEffect(() => {
    const controller = new AbortController();
    listCourtsPage(stage, 0, '', controller.signal).then(
      (page) => {
        if (!controller.signal.aborted) setCourts(page.items);
      },
      () => undefined,
    );
    return () => {
      controller.abort();
    };
  }, [stage]);
  const ready = court !== '' && number.trim() !== '' && year !== '' && filed !== '' && reason.trim().length >= 10 && confirmed;
  return (
    <form
      className="case-form"
      aria-label={t('correct.start.title')}
      onSubmit={(event) => {
        event.preventDefault();
        void submit(`cases/${caseId}/unrecorded-start`, {
          stage,
          courtId: court,
          courtCaseNumber: number.trim(),
          courtCaseYear: Number(year),
          filingDate: filed,
          reason: reason.trim(),
        });
      }}
    >
      <h3>{t('correct.start.title')}</h3>
      <p className="case-field-hint">{t('correct.start.hint')}</p>
      <label>
        {t('correct.start.stage')}
        <select
          value={stage}
          onChange={(event) => {
            setStage(event.target.value as Stage);
            setCourt('');
          }}
        >
          <option value="APPEAL">{t('proceedings.stage.APPEAL')}</option>
          <option value="CASSATION">{t('proceedings.stage.CASSATION')}</option>
        </select>
      </label>
      <label>
        {t('correct.start.court')}
        <select
          value={court}
          onChange={(event) => {
            setCourt(event.target.value);
          }}
        >
          <option value="" />
          {courts.map((c) => (
            <option key={c.id} value={c.id}>
              {c.code} — {c.nameAr}
            </option>
          ))}
        </select>
      </label>
      <label>
        {t('correct.number')}
        <input
          type="text"
          maxLength={32}
          value={number}
          onChange={(event) => {
            setNumber(event.target.value);
          }}
        />
      </label>
      <label>
        {t('correct.year')}
        <input
          type="number"
          value={year}
          onChange={(event) => {
            setYear(event.target.value);
          }}
        />
      </label>
      <label>
        {t('correct.start.filed')}
        <input
          type="date"
          value={filed}
          onChange={(event) => {
            setFiled(event.target.value);
          }}
        />
      </label>
      <Confirmation reason={reason} setReason={setReason} confirmed={confirmed} setConfirmed={setConfirmed} />
      <button type="submit" disabled={!ready || busy}>
        {t('correct.apply')}
      </button>
      <Result message={message} />
    </form>
  );
}

function HiddenParties({ caseId, generation, onDone }: { caseId: string; generation: number; onDone: () => void }) {
  const { t } = useI18n();
  const [former, setFormer] = useState<FormerParty[]>([]);
  const [reason, setReason] = useState('');
  const [message, setMessage] = useState<{ failed: boolean; key: MessageKey } | null>(null);
  useEffect(() => {
    const controller = new AbortController();
    getFormerParties(caseId, controller.signal).then(
      (rows) => {
        if (!controller.signal.aborted) setFormer(rows);
      },
      () => undefined,
    );
    return () => {
      controller.abort();
    };
  }, [caseId, generation]);
  if (former.length === 0) return null;
  const restore = async (party: FormerParty) => {
    setMessage(null);
    try {
      await restoreCaseParty(caseId, party.partyId, reason.trim());
      setMessage({ failed: false, key: 'correct.restore.done' });
      setReason('');
      onDone();
    } catch {
      setMessage({ failed: true, key: 'correct.failed' });
    }
  };
  return (
    <section aria-label={t('correct.restore.title')}>
      <h3>{t('correct.restore.title')}</h3>
      <label>
        {t('correct.reason')}
        <input
          type="text"
          maxLength={500}
          value={reason}
          onChange={(event) => {
            setReason(event.target.value);
          }}
        />
      </label>
      <ul>
        {former.map((party) => (
          <li key={`${party.partyId}-${party.leftAt}`}>
            {party.name}{' '}
            <button
              type="button"
              disabled={reason.trim().length < 5}
              aria-label={t('correct.restore.named', { name: party.name })}
              onClick={() => {
                void restore(party);
              }}
            >
              {t('correct.restore.button')}
            </button>
          </li>
        ))}
      </ul>
      <Result message={message} />
    </section>
  );
}

export function CaseCorrections({ caseId, generation, onChanged }: Props) {
  const { t } = useI18n();
  const auth = useContext(AuthContext);
  const administrator = auth?.state.status === 'signedIn' && auth.state.me.permissions.includes('ROLE_MANAGE');
  const [proceedings, setProceedings] = useState<Proceeding[]>([]);
  const [judgments, setJudgments] = useState<Judgment[]>([]);
  const [round, setRound] = useState(0);
  useEffect(() => {
    if (!administrator) return undefined;
    const controller = new AbortController();
    listProceedings(caseId, controller.signal).then(
      (rows) => {
        if (!controller.signal.aborted) setProceedings(rows);
      },
      () => undefined,
    );
    listJudgments(caseId, controller.signal).then(
      (rows) => {
        if (!controller.signal.aborted) setJudgments(rows);
      },
      () => undefined,
    );
    return () => {
      controller.abort();
    };
  }, [caseId, generation, round, administrator]);
  if (!administrator) return null;
  const done = () => {
    setRound((n) => n + 1);
    onChanged();
  };
  return (
    <details className="case-corrections">
      <summary>{t('correct.title')}</summary>
      <p className="case-alert">{t('correct.warning')}</p>
      <NumberCorrection proceedings={proceedings} onDone={done} />
      <UnrecordedStart caseId={caseId} onDone={done} />
      <JudgmentCorrection judgments={judgments} onDone={done} />
      <HiddenParties caseId={caseId} generation={generation + round} onDone={done} />
    </details>
  );
}
