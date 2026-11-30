import { useCallback, useEffect, useId, useState } from 'react';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { type CaseParty, type Counsel, getCaseParties, listCounsel, removeCounsel } from './api';

/**
 * Lawyers and agents recorded earlier. LD-066 (owner decision): they are no longer entered, so the section appears only
 * for a case that has some; a wrong entry can still be removed.
 */
export function CaseCounselSection({ caseId, editable, generation }: { caseId: string; editable: boolean; generation: number }) {
  const { t } = useI18n();
  const id = useId();
  const [items, setItems] = useState<Counsel[]>([]);
  const [parties, setParties] = useState<CaseParty[]>([]);
  const [message, setMessage] = useState<{ key: MessageKey; failed: boolean } | null>(null);
  const [round, setRound] = useState(0);
  const reload = useCallback(() => {
    setRound((n) => n + 1);
  }, []);

  useEffect(() => {
    const controller = new AbortController();
    Promise.all([listCounsel(caseId, controller.signal), getCaseParties(caseId, controller.signal)]).then(
      ([found, list]) => {
        if (controller.signal.aborted) return;
        setItems(found);
        setParties(list);
      },
      () => {
        if (!controller.signal.aborted) setMessage({ key: 'counsel.failed', failed: true });
      },
    );
    return () => {
      controller.abort();
    };
  }, [caseId, generation, round]);

  const nameOf = (party: string) => parties.find((candidate) => candidate.partyId === party)?.name ?? '';

  const remove = async (item: Counsel) => {
    setMessage(null);
    try {
      await removeCounsel(caseId, item.id);
      setMessage({ key: 'counsel.removed', failed: false });
      reload();
    } catch {
      setMessage({ key: 'counsel.failed', failed: true });
    }
  };

  if (items.length === 0 && message === null) return null;
  return (
    <section aria-labelledby={`${id}-h`} className="case-counsel">
      <h2 id={`${id}-h`}>{t('counsel.title')}</h2>
      {message === null ? null : (
        <p className={message.failed ? 'case-alert' : 'case-notice'} role={message.failed ? 'alert' : 'status'}>
          {t(message.key)}
        </p>
      )}
      {items.length === 0 ? null : (
        <ul>
          {items.map((item) => (
            <li key={item.id}>
              <strong>{item.name}</strong> — {t(`counsel.kind.${item.kind}`)} — {nameOf(item.partyId)}
              {item.phone === null ? null : <> — {item.phone}</>}
              {editable ? (
                <>
                  {' '}
                  <button type="button" onClick={() => void remove(item)}>
                    {t('counsel.remove')}
                  </button>
                </>
              ) : null}
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
