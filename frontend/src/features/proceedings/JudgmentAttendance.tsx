import { useState } from 'react';
import { useI18n } from '../../i18n/I18nContext';
import { listCaseDocuments, contentUrl } from '../operations/documents/documentsApi';
import { documentOptions } from '../pleadings/pickers';
import { ChoiceField, Notice, TextField } from '../pleadings/ui';
import { orNull, saveMessage, useLoad } from '../pleadings/useLoad';
import type { MessageKey } from '../../i18n/catalog';
import { listAttendance, recordAttendance, START_EVENTS, type Attendance, type Litigant, type StartEvent } from './attendanceApi';
import { formatDate } from './dates';

/** LD-070: presence, service and the event said to start each litigant's appeal period, opened on demand. */
export function JudgmentAttendance({ judgmentId, caseId }: { judgmentId: string; caseId: string }) {
  const { t } = useI18n();
  const [open, setOpen] = useState(false);
  return (
    <div>
      <button type="button" aria-expanded={open} onClick={() => { setOpen(!open); }}>
        {t('proceedings.attendance.title')}
      </button>
      {open ? <Panel judgmentId={judgmentId} caseId={caseId} /> : null}
    </div>
  );
}

function Panel({ judgmentId, caseId }: { judgmentId: string; caseId: string }) {
  const { t, locale } = useI18n();
  const litigants = useLoad((signal) => listAttendance(judgmentId, signal), [judgmentId]);
  const [editing, setEditing] = useState<Litigant | null>(null);
  const rows = Array.isArray(litigants.data) ? litigants.data : null;
  const nameOf = (l: Litigant) => l.partyName ?? t('proceedings.attendance.authority');

  if (litigants.status !== null) return <p className="case-alert">{t('proceedings.attendance.failed')}</p>;
  if (rows === null) return null;
  return (
    <section aria-label={t('proceedings.attendance.title')}>
      <p className="case-field-hint">{t('proceedings.attendance.hint')}</p>
      <ul>
        {rows.map((l) => (
          <li key={l.casePartyId ?? 'authority'}>
            <strong>{nameOf(l)}</strong>
            {l.former ? ` (${t('proceedings.attendance.former')})` : ''}
            {l.recordedAt === null ? ` · ${t('proceedings.attendance.none')}` : null}
            {l.attendance === null ? null : ` · ${t(`proceedings.attendance.${l.attendance}`)}`}
            {l.servedOn === null ? null : ` · ${t('proceedings.attendance.servedOn', { date: formatDate(l.servedOn, locale) })}`}
            {l.startEvent === null ? null : ` · ${t('proceedings.attendance.startsFrom', { event: t(`proceedings.attendance.event.${l.startEvent}`) })}`}
            {l.startEventNote === null ? '' : ` · ${l.startEventNote}`}
            {l.proofDocumentId === null ? null : (
              <>
                {' · '}
                <a href={contentUrl(l.proofDocumentId)} download>
                  {t('proceedings.attendance.proof')}
                </a>
              </>
            )}{' '}
            {l.former ? null : (
              <button type="button" aria-label={t('proceedings.attendance.editFor', { name: nameOf(l) })} onClick={() => { setEditing(l); }}>
                {t('proceedings.attendance.edit')}
              </button>
            )}
          </li>
        ))}
      </ul>
      {editing === null ? null : (
        <Editor
          key={editing.casePartyId ?? 'authority'}
          judgmentId={judgmentId}
          caseId={caseId}
          litigant={editing}
          name={nameOf(editing)}
          onDone={(saved) => {
            setEditing(null);
            if (saved) litigants.reload();
          }}
        />
      )}
    </section>
  );
}

interface EditorProps {
  judgmentId: string;
  caseId: string;
  litigant: Litigant;
  name: string;
  onDone: (saved: boolean) => void;
}

function Editor({ judgmentId, caseId, litigant, name, onDone }: EditorProps) {
  const { t } = useI18n();
  const documents = useLoad((signal) => listCaseDocuments(caseId, signal), [caseId]);
  const [attendance, setAttendance] = useState<string>(litigant.attendance ?? '');
  const [servedOn, setServedOn] = useState(litigant.servedOn ?? '');
  const [event, setEvent] = useState<string>(litigant.startEvent ?? '');
  const [note, setNote] = useState(litigant.startEventNote ?? '');
  const [proof, setProof] = useState(litigant.proofDocumentId ?? '');
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<MessageKey | null>(null);

  const save = () => {
    setBusy(true);
    setMessage(null);
    recordAttendance(judgmentId, {
      casePartyId: litigant.casePartyId,
      attendance: attendance === '' ? null : (attendance as Attendance),
      servedOn: orNull(servedOn),
      startEvent: event === '' ? null : (event as StartEvent),
      startEventNote: orNull(note),
      proofDocumentId: orNull(proof),
    }).then(
      () => { onDone(true); },
      (error: unknown) => {
        setBusy(false);
        setMessage(saveMessage(error));
      },
    );
  };

  return (
    <div className="case-form" role="group" aria-label={t('proceedings.attendance.editFor', { name })}>
      <ChoiceField
        label={t('proceedings.attendance.presence')}
        value={attendance}
        onChange={setAttendance}
        options={[
          ['PRESENT', t('proceedings.attendance.PRESENT')],
          ['ABSENT', t('proceedings.attendance.ABSENT')],
        ]}
        empty={t('pl.notSpecified')}
      />
      <TextField label={t('proceedings.attendance.serviceDate')} type="date" value={servedOn} onChange={setServedOn} />
      <ChoiceField
        label={t('proceedings.attendance.startEvent')}
        value={event}
        onChange={setEvent}
        options={START_EVENTS.map((e) => [e, t(`proceedings.attendance.event.${e}`)] as const)}
        empty={t('pl.notSpecified')}
      />
      <TextField label={t('proceedings.attendance.note')} value={note} onChange={setNote} max={500} />
      <ChoiceField
        label={t('proceedings.attendance.proofField')}
        value={proof}
        onChange={setProof}
        options={documentOptions(documents.data ?? [])}
        empty={t('pl.notSpecified')}
      />
      {message === null ? null : <Notice failed>{t(message)}</Notice>}
      <div className="case-actions">
        <button type="button" disabled={busy} onClick={save}>
          {t('proceedings.attendance.save')}
        </button>
        <button type="button" onClick={() => { onDone(false); }}>
          {t('proceedings.attendance.cancel')}
        </button>
      </div>
    </div>
  );
}
