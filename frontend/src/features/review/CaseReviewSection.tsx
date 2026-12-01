import { type SyntheticEvent, useEffect, useId, useState } from 'react';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { formatDate } from '../cases/format';
import { isStatus } from '../cases/problems';
import { decideReview, getReview, IMPORTANCE, submitForReview, type Importance, type Review } from './api';

interface Props {
  caseId: string;
  generation: number;
  /** After a step: an approval may change the case itself (its importance). */
  onChanged: () => void;
}

function explain(error: unknown): MessageKey {
  if (isStatus(error, 409)) return 'review.stale';
  if (isStatus(error, 403)) return 'review.forbidden';
  if (isStatus(error, 422)) return 'review.refused';
  return 'review.failed';
}

/** LD-068: where the case stands in its review, the steps so far, and sending, approving or returning it. */
export function CaseReviewSection({ caseId, generation, onChanged }: Props) {
  const { locale, t } = useI18n();
  const id = useId();
  const [review, setReview] = useState<Review | null>(null);
  const [round, setRound] = useState(0);
  const [note, setNote] = useState('');
  const [chosen, setChosen] = useState<Importance | ''>('');
  const [message, setMessage] = useState<{ key: MessageKey; failed: boolean } | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    getReview(caseId, controller.signal).then(
      (found) => {
        if (!controller.signal.aborted && Array.isArray(found.history)) setReview(found);
      },
      () => {
        // The rest of the case page does not depend on this section.
      },
    );
    return () => {
      controller.abort();
    };
  }, [caseId, generation, round]);

  if (review === null) return null;
  const importance = chosen === '' ? (review.importance ?? '') : chosen;

  const run = async (work: () => Promise<Review>, done: MessageKey) => {
    setBusy(true);
    setMessage(null);
    try {
      setReview(await work());
      setNote('');
      setChosen('');
      setMessage({ key: done, failed: false });
      onChanged();
    } catch (error) {
      setMessage({ key: explain(error), failed: true });
      setRound((n) => n + 1);
    }
    setBusy(false);
  };

  const written = note.trim() === '' ? null : note.trim();
  const approve = (event: SyntheticEvent) => {
    event.preventDefault();
    const submissionId = review.submissionId;
    if (submissionId === null || importance === '') {
      setMessage({ key: 'review.needImportance', failed: true });
      return;
    }
    void run(() => decideReview(caseId, { submissionId, decision: 'APPROVE', importance, note: written }), 'review.done.approved');
  };
  const sendBack = () => {
    const submissionId = review.submissionId;
    if (submissionId === null || written === null) {
      setMessage({ key: 'review.needNote', failed: true });
      return;
    }
    void run(() => decideReview(caseId, { submissionId, decision: 'RETURN', importance: null, note: written }), 'review.done.returned');
  };

  const noteField = (label: MessageKey) => (
    <div className="case-field">
      <label htmlFor={`${id}-note`}>{t(label)}</label>
      <textarea id={`${id}-note`} maxLength={1000} value={note} onChange={(e) => { setNote(e.target.value); }} />
    </div>
  );

  return (
    <section className="case-section" aria-labelledby={`${id}-h`}>
      <h2 id={`${id}-h`}>{t('review.title')}</h2>
      {message === null ? null : (
        <p className={message.failed ? 'case-alert' : 'case-notice'} role={message.failed ? 'alert' : 'status'}>
          {t(message.key)}
        </p>
      )}
      <p><strong>{t(`review.state.${review.state}`)}</strong></p>
      {review.history.length === 0 ? null : (
        <ul aria-label={t('review.history')}>
          {review.history.map((step) => (
            <li key={step.id}>
              {t(`review.action.${step.action}`)} — {step.actedByName} — {formatDate(step.actedAt.slice(0, 10), locale)}
              {step.importance === null ? null : ` — ${t(`details.importance.${step.importance}`)}`}
              {step.note === null ? null : <div>{step.note}</div>}
            </li>
          ))}
        </ul>
      )}
      {review.canSubmit ? (
        <form
          className="case-form"
          aria-label={t('review.send')}
          onSubmit={(e) => {
            e.preventDefault();
            void run(() => submitForReview(caseId, written), 'review.done.sent');
          }}
        >
          {noteField('review.sendNote')}
          <div className="case-actions">
            <button type="submit" disabled={busy}>{t('review.send')}</button>
          </div>
        </form>
      ) : null}
      {review.canDecide ? (
        <form className="case-form" aria-label={t('review.decide')} noValidate onSubmit={approve}>
          {review.riskAssessed ? null : <p className="case-field-hint">{t('review.noRisk')}</p>}
          {review.ownSubmission ? <p className="case-field-hint">{t('review.own')}</p> : null}
          <div className="case-field">
            <label htmlFor={`${id}-importance`}>{t('review.importance')}</label>
            <select id={`${id}-importance`} value={importance} onChange={(e) => { setChosen(e.target.value as Importance | ''); }}>
              <option value="">{t('intake.choose')}</option>
              {IMPORTANCE.map((value) => (
                <option key={value} value={value}>{t(`details.importance.${value}`)}</option>
              ))}
            </select>
          </div>
          {noteField('review.note')}
          <div className="case-actions">
            {review.ownSubmission ? null : <button type="submit" disabled={busy}>{t('review.approve')}</button>}
            <button type="button" disabled={busy} onClick={sendBack}>{t('review.return')}</button>
          </div>
        </form>
      ) : null}
    </section>
  );
}
