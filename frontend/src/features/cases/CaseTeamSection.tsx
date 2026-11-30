import { useCallback, useContext, useEffect, useId, useState, type SyntheticEvent } from 'react';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { AuthContext } from '../auth/AuthContext';
import { reassignHearing } from '../calendar/api';
import { reassignTask } from '../operations/tasks/tasksApi';
import { listCaseMembers, type MemberRef } from './api';
import { formatDate } from './format';
import { isStatus } from './problems';
import { addTeamMember, endAssignment, getOpenItems, getTeam, type Assignment, type OpenItems } from './teamApi';

interface Props {
  caseId: string;
  editable: boolean;
  generation: number;
}

interface Message {
  key: MessageKey;
  failed: boolean;
  values?: Record<string, string>;
}

function explain(error: unknown): MessageKey {
  if (isStatus(error, 409)) return 'team.conflict';
  if (isStatus(error, 403)) return 'team.forbidden';
  if (isStatus(error, 422)) return 'intake.rule.MEMBER_NOT_ELIGIBLE';
  return 'team.failed';
}

/** Hands the chosen open tasks and hearings of one member to another, one by one through their own rules. */
function Handover({ caseId, from, to, onDone }: { caseId: string; from: Assignment[]; to: Assignment[]; onDone: (message: Message) => void }) {
  const { locale, t } = useI18n();
  const id = useId();
  const [source, setSource] = useState('');
  const [target, setTarget] = useState('');
  const [items, setItems] = useState<OpenItems | null>(null);
  const [chosen, setChosen] = useState<string[]>([]);
  const [busy, setBusy] = useState(false);

  const pick = async (member: string) => {
    setSource(member);
    setItems(null);
    setChosen([]);
    if (member === '') return;
    try {
      setItems(await getOpenItems(caseId, member));
    } catch (error) {
      onDone({ key: explain(error), failed: true });
    }
  };

  const toggle = (key: string) => {
    setChosen((list) => (list.includes(key) ? list.filter((other) => other !== key) : [...list, key]));
  };

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    if (items === null || target === '' || target === source || chosen.length === 0) {
      onDone({ key: 'team.handover.incomplete', failed: true });
      return;
    }
    setBusy(true);
    let moved = 0;
    let refused = 0;
    const attempt = async (work: Promise<unknown>) => {
      try {
        await work;
        moved += 1;
      } catch {
        refused += 1;
      }
    };
    for (const task of items.tasks.filter((x) => chosen.includes(x.id))) {
      await attempt(reassignTask(task.id, target, t('team.handover.reason'), task.version));
    }
    for (const hearing of items.hearings.filter((x) => chosen.includes(x.id))) {
      await attempt(reassignHearing(hearing.id, target));
    }
    setBusy(false);
    await pick(source);
    onDone({
      key: refused === 0 ? 'team.handover.done' : 'team.handover.partly',
      failed: refused > 0,
      values: { moved: String(moved), refused: String(refused) },
    });
  };

  const options = (list: Assignment[]) =>
    [...new Map(list.map((a) => [a.memberId, a.memberName])).entries()].map(([value, name]) => (
      <option key={value} value={value}>
        {name}
      </option>
    ));
  const checkbox = (key: string, label: string) => (
    <label key={key} className="case-radio">
      <input type="checkbox" checked={chosen.includes(key)} onChange={() => { toggle(key); }} />
      {label}
    </label>
  );

  return (
    <form className="case-form" aria-label={t('team.handover.title')} noValidate onSubmit={(e) => void submit(e)}>
      <h3>{t('team.handover.title')}</h3>
      <p className="case-field-hint">{t('team.handover.hint')}</p>
      <div className="case-field">
        <label htmlFor={`${id}-from`}>{t('team.handover.from')}</label>
        <select id={`${id}-from`} value={source} onChange={(e) => void pick(e.target.value)}>
          <option value="">{t('intake.choose')}</option>
          {options(from)}
        </select>
      </div>
      <div className="case-field">
        <label htmlFor={`${id}-to`}>{t('team.handover.to')}</label>
        <select id={`${id}-to`} value={target} onChange={(e) => { setTarget(e.target.value); }}>
          <option value="">{t('intake.choose')}</option>
          {options(to.filter((a) => a.memberId !== source))}
        </select>
      </div>
      {items === null ? null : items.tasks.length + items.hearings.length === 0 ? (
        <p>{t('team.handover.nothing')}</p>
      ) : (
        <fieldset className="case-fieldset">
          <legend>{t('team.handover.items')}</legend>
          {items.tasks.map((task) => checkbox(task.id, t('team.handover.task', { title: task.title })))}
          {items.hearings.map((hearing) =>
            checkbox(hearing.id, t('team.handover.hearing', { date: formatDate(hearing.hearingDate, locale) })),
          )}
        </fieldset>
      )}
      <div className="case-actions">
        <button type="submit" disabled={busy}>{t('team.handover.submit')}</button>
      </div>
    </form>
  );
}

/** LD-067: who works on the case and since when; supervisors add and end further members and hand work over. */
export function CaseTeamSection({ caseId, editable, generation }: Props) {
  const { locale, t } = useI18n();
  const id = useId();
  // Not useAuth(): without a session the controls simply stay hidden.
  const state = useContext(AuthContext)?.state;
  const supervisor = editable && state?.status === 'signedIn' && state.me.permissions.includes('ASSIGN_CASE');
  const [team, setTeam] = useState<Assignment[]>([]);
  const [members, setMembers] = useState<MemberRef[]>([]);
  const [member, setMember] = useState('');
  const [role, setRole] = useState<'PRINCIPAL' | 'ASSISTANT'>('ASSISTANT');
  const [message, setMessage] = useState<Message | null>(null);
  const [round, setRound] = useState(0);
  const [unreadable, setUnreadable] = useState(false);
  const reload = useCallback(() => {
    setRound((n) => n + 1);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    getTeam(caseId, controller.signal).then(
      (found) => {
        if (controller.signal.aborted) return;
        setTeam(Array.isArray(found) ? found : []);
        setUnreadable(false);
      },
      () => {
        if (!controller.signal.aborted) setUnreadable(true);
      },
    );
    return () => {
      controller.abort();
    };
  }, [caseId, generation, round]);

  useEffect(() => {
    if (!supervisor) return undefined;
    const controller = new AbortController();
    listCaseMembers(controller.signal).then(
      (list) => {
        if (!controller.signal.aborted) setMembers(Array.isArray(list) ? list : []);
      },
      () => {
        if (!controller.signal.aborted) setMessage({ key: 'intake.members.failed', failed: true });
      },
    );
    return () => {
      controller.abort();
    };
  }, [supervisor]);

  const run = async (work: () => Promise<unknown>, done: MessageKey) => {
    setMessage(null);
    try {
      await work();
      setMessage({ key: done, failed: false });
      reload();
    } catch (error) {
      setMessage({ key: explain(error), failed: true });
    }
  };

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    if (member === '') {
      setMessage({ key: 'team.choose', failed: true });
      return;
    }
    await run(async () => {
      await addTeamMember(caseId, member, role);
      setMember('');
    }, 'team.added');
  };

  const current = team.filter((a) => a.endedAt === null);
  const past = team.filter((a) => a.endedAt !== null);
  const day = (instant: string | null) => (instant === null ? t('team.unknownStart') : formatDate(instant.slice(0, 10), locale));

  if (team.length === 0 && !supervisor && message === null && !unreadable) return null;
  return (
    <section className="case-section" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('team.title')}</h2>
      {message === null ? null : (
        <p className={message.failed ? 'case-alert' : 'case-notice'} role={message.failed ? 'alert' : 'status'}>
          {t(message.key, message.values)}
        </p>
      )}
      {unreadable ? <p className="case-field-hint">{t('team.failed')}</p> : null}
      {current.length === 0 ? (
        unreadable ? null : <p>{t('team.none')}</p>
      ) : (
        <ul aria-label={t('team.current')}>
          {current.map((a) => (
            <li key={a.id}>
              <strong>{a.memberName}</strong> — {t(`team.role.${a.role}`)} — {t('team.since', { from: day(a.startedAt) })}
              {supervisor && (a.role === 'PRINCIPAL' || a.role === 'ASSISTANT') ? (
                <>
                  {' '}
                  <button
                    type="button"
                    aria-label={t('team.endNamed', { name: a.memberName })}
                    onClick={() => void run(() => endAssignment(caseId, a.id), 'team.ended')}
                  >
                    {t('team.end')}
                  </button>
                </>
              ) : null}
            </li>
          ))}
        </ul>
      )}
      {past.length === 0 ? null : (
        <>
          <h3>{t('team.past')}</h3>
          <ul aria-label={t('team.past')}>
            {past.map((a) => (
              <li key={a.id}>
                {a.memberName} — {t(`team.role.${a.role}`)} — {t('team.period', { from: day(a.startedAt), to: day(a.endedAt) })}
              </li>
            ))}
          </ul>
        </>
      )}
      {supervisor ? (
        <>
          <form className="case-form" aria-label={t('team.add')} noValidate onSubmit={(e) => void submit(e)}>
            <div className="case-field">
              <label htmlFor={`${id}-member`}>{t('team.member')}</label>
              <select id={`${id}-member`} value={member} onChange={(e) => { setMember(e.target.value); }}>
                <option value="">{t('intake.choose')}</option>
                {members
                  .filter((candidate) => !current.some((a) => a.memberId === candidate.id))
                  .map((candidate) => (
                    <option key={candidate.id} value={candidate.id}>
                      {candidate.displayName}
                    </option>
                  ))}
              </select>
            </div>
            <div className="case-field">
              <label htmlFor={`${id}-role`}>{t('team.roleLabel')}</label>
              <select id={`${id}-role`} value={role} onChange={(e) => { setRole(e.target.value as 'PRINCIPAL' | 'ASSISTANT'); }}>
                <option value="ASSISTANT">{t('team.role.ASSISTANT')}</option>
                <option value="PRINCIPAL">{t('team.role.PRINCIPAL')}</option>
              </select>
              <p className="case-field-hint">{t(role === 'ASSISTANT' ? 'team.hint.ASSISTANT' : 'team.hint.PRINCIPAL')}</p>
            </div>
            <div className="case-actions">
              <button type="submit">{t('team.add')}</button>
            </div>
          </form>
          {current.length > 0 ? <Handover caseId={caseId} from={team} to={current} onDone={setMessage} /> : null}
        </>
      ) : null}
    </section>
  );
}
