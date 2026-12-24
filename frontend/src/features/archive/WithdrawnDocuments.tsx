import { useState } from 'react';
import { formatDateTime } from '../../i18n/format';
import { useI18n } from '../../i18n/I18nContext';
import type { MessageKey } from '../../i18n/catalog';
import type { CaseDocument } from '../operations/documents/documentsApi';
import { api } from '../../api/http';
import { Notice } from '../pleadings/ui';
import { useLoad } from '../pleadings/useLoad';
import { asList, restoreDocument } from './api';
import { archiveError } from './errors';

interface Props {
  caseId: string;
  /** Kept for the callers; since LD-076 nothing is deleted for good, so the right no longer shows a button. */
  canAdminister?: boolean;
  /** Called after a document came back into the case file. */
  onRestored: () => void;
  /** Bumped by the parent whenever it withdrew something, so this list reloads. */
  generation: number;
}

/**
 * Documents taken out of the case file are kept, with the reason they were taken out; only a system administrator may restore
 * them (with a reason); others ask through the approval cycle. LD-076: nothing is deleted for good.
 */
export function WithdrawnDocuments({ caseId, canAdminister = false, onRestored, generation }: Props) {
  const { t, locale } = useI18n();
  const withdrawn = useLoad(
    (signal) => api<CaseDocument[]>(`/api/v1/cases/${encodeURIComponent(caseId)}/documents/withdrawn`, { signal }),
    [caseId, generation],
  );
  const [message, setMessage] = useState<{ failed: boolean; key: MessageKey } | null>(null);
  const [reasons, setReasons] = useState<Record<string, string>>({});

  const restore = async (d: CaseDocument) => {
    setMessage(null);
    try {
      await restoreDocument(d.id, d.version, (reasons[d.id] ?? '').trim());
      setMessage({ failed: false, key: 'wp5.doc.restored' });
      withdrawn.reload();
      onRestored();
    } catch (error) {
      setMessage({ failed: true, key: archiveError(error) });
    }
  };

  const list = asList(withdrawn.data);
  if (list.length === 0 && message === null) return null;
  return (
    <section aria-label={t('wp5.doc.withdrawnList')}>
      <h4>{t('wp5.doc.withdrawnList')}</h4>
      {message === null ? null : <Notice failed={message.failed}>{t(message.key)}</Notice>}
      <ul className="archive-list">
        {list.map((d) => (
          <li key={d.id} className="archive-item">
            <p>
              <strong>{d.title}</strong>
            </p>
            <p className="archive-meta">
              {d.withdrawnAt === null || d.withdrawnAt === undefined ? '' : `${formatDateTime(d.withdrawnAt, locale)} · `}
              {t('wp5.doc.withdrawnReason', { reason: d.withdrawnReason ?? '' })}
            </p>
            <div className="archive-actions">
              {canAdminister ? (
                <>
                  <input
                    aria-label={t('wp5.doc.restoreReason', { title: d.title })}
                    value={reasons[d.id] ?? ''}
                    maxLength={500}
                    onChange={(e) => {
                      setReasons({ ...reasons, [d.id]: e.target.value });
                    }}
                  />
                  <button
                    type="button"
                    disabled={(reasons[d.id] ?? '').trim().length < 10}
                    aria-label={t('wp5.doc.restoreLabel', { title: d.title })}
                    onClick={() => void restore(d)}
                  >
                    {t('wp5.doc.restore')}
                  </button>
                </>
              ) : (
                <span className="archive-meta">{t('wp5.doc.restoreByAdmin')}</span>
              )}
            </div>
          </li>
        ))}
      </ul>
    </section>
  );
}
