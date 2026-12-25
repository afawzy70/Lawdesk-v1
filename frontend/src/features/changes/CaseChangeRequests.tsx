import { type SyntheticEvent, useCallback, useEffect, useId, useMemo, useState } from 'react';
import { formatDateTime } from '../../i18n/format';
import { useI18n } from '../../i18n/I18nContext';
import type { MessageKey } from '../../i18n/catalog';
import { getCaseParties, type CaseParty } from '../cases/api';
import { listCaseDocuments, type CaseDocument } from '../operations/documents/documentsApi';
import { listCourtsPage, listProceedings, type Proceeding } from '../proceedings/proceedingsApi';
import type { Court } from '../courts/courtsApi';
import {
  EDITABLE_FIELDS,
  listChangeRequests,
  listHiddenItems,
  mayRequestChange,
  submitChangeRequest,
  withdrawChangeRequest,
  type ChangeRequest,
  type ChangeTargetType,
  type HiddenItem,
  type NewChangeRequest,
} from './api';
import { changeError } from './errors';

/**
 * LD-073: the two icons at the top of the case (✏️ edit, 🗑️ remove) and the hidden records. Nothing is changed here:
 * each request goes to the system administrator, and "remove" only ever hides.
 */
interface CaseFacts {
  id: string;
  title: string;
  subject?: string | null;
  openedOn: string;
}

interface Props {
  legalCase: CaseFacts;
  generation: number;
}

interface Target {
  key: string;
  type: ChangeTargetType;
  id: string;
  label: string;
  fields: readonly string[];
  values: Record<string, string>;
  stage?: Proceeding['stage'];
}

const DOCUMENT_FIELDS = ['title', 'description'] as const;

function SupportAndReason({
  documents,
  reason,
  setReason,
  support,
  setSupport,
}: {
  documents: CaseDocument[];
  reason: string;
  setReason: (value: string) => void;
  support: string;
  setSupport: (value: string) => void;
}) {
  const { t } = useI18n();
  return (
    <>
      <label>
        {t('changes.reason')}
        <textarea
          value={reason}
          maxLength={500}
          onChange={(e) => {
            setReason(e.target.value);
          }}
        />
      </label>
      <label>
        {t('changes.support')}
        <select
          value={support}
          onChange={(e) => {
            setSupport(e.target.value);
          }}
        >
          <option value="">{t('changes.support.none')}</option>
          {documents.map((d) => (
            <option key={d.id} value={d.id}>
              {d.title}
            </option>
          ))}
        </select>
      </label>
    </>
  );
}

interface Row {
  field: string;
  proposed: string;
}

export function CaseChangeRequests({ legalCase, generation }: Props) {
  const { t, locale } = useI18n();
  const caseId = legalCase.id;
  const formId = useId();
  const [may, setMay] = useState(false);
  const [mode, setMode] = useState<'edit' | 'hide-confirm' | 'hide' | { restore: HiddenItem } | null>(null);
  const [documents, setDocuments] = useState<CaseDocument[]>([]);
  const [parties, setParties] = useState<CaseParty[]>([]);
  const [proceedings, setProceedings] = useState<Proceeding[]>([]);
  const [courts, setCourts] = useState<Record<string, Court[]>>({});
  const [hidden, setHidden] = useState<HiddenItem[]>([]);
  const [mine, setMine] = useState<ChangeRequest[]>([]);
  const [message, setMessage] = useState<{ failed: boolean; text: string } | null>(null);
  const [tick, setTick] = useState(0);
  const [targetKey, setTargetKey] = useState('');
  const [rows, setRows] = useState<Row[]>([{ field: '', proposed: '' }]);
  const [reason, setReason] = useState('');
  const [support, setSupport] = useState('');
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    const controller = new AbortController();
    const quiet = () => undefined;
    mayRequestChange(caseId, controller.signal).then((r) => {
      if (!controller.signal.aborted) setMay(r.mayRequest);
    }, quiet);
    listHiddenItems(caseId, controller.signal).then((r) => {
      if (!controller.signal.aborted) setHidden(r);
    }, quiet);
    listChangeRequests({ caseId, mine: true }, controller.signal).then((r) => {
      if (!controller.signal.aborted) setMine(r.items);
    }, quiet);
    return () => {
      controller.abort();
    };
  }, [caseId, generation, tick]);

  // The records a request may name are read only when the researcher opens a form.
  useEffect(() => {
    if (mode === null) return;
    const controller = new AbortController();
    const quiet = () => undefined;
    listCaseDocuments(caseId, controller.signal).then((r) => {
      if (!controller.signal.aborted) setDocuments(r);
    }, quiet);
    if (mode === 'edit' || mode === 'hide') {
      getCaseParties(caseId, controller.signal).then((r) => {
        if (!controller.signal.aborted) setParties(r);
      }, quiet);
      listProceedings(caseId, controller.signal).then((r) => {
        if (!controller.signal.aborted) setProceedings(r);
      }, quiet);
    }
    return () => {
      controller.abort();
    };
  }, [caseId, mode]);

  const targets = useMemo<Target[]>(() => {
    const list: Target[] = [];
    if (mode === 'edit') {
      list.push({
        key: 'CASE', type: 'CASE', id: caseId, label: t('changes.target.case'), fields: EDITABLE_FIELDS.CASE,
        values: { title: legalCase.title, subject: (legalCase.subject ?? ''), openedOn: legalCase.openedOn },
      });
      for (const p of proceedings) {
        list.push({
          key: `PROCEEDING:${p.id}`, type: 'PROCEEDING', id: p.id, stage: p.stage,
          label: t('changes.target.stage', { label: `${p.courtCaseNumber}/${String(p.courtCaseYear)}` }),
          fields: EDITABLE_FIELDS.PROCEEDING,
          values: {
            courtId: p.courtId, courtCaseNumber: p.courtCaseNumber, courtCaseYear: String(p.courtCaseYear), filingDate: p.filingDate,
          },
        });
      }
      for (const d of documents) {
        list.push({
          key: `DOCUMENT:${d.id}`, type: 'DOCUMENT', id: d.id, label: t('changes.target.document', { label: d.title }),
          fields: DOCUMENT_FIELDS, values: { title: d.title, description: d.description ?? '' },
        });
      }
    } else if (mode === 'hide') {
      for (const p of parties.filter((x) => x.authority !== true)) {
        list.push({ key: `PARTY:${p.partyId}`, type: 'PARTY', id: p.partyId, label: t('changes.target.party', { label: p.name }), fields: [], values: {} });
      }
      for (const d of documents) {
        list.push({ key: `DOCUMENT:${d.id}`, type: 'DOCUMENT', id: d.id, label: t('changes.target.document', { label: d.title }), fields: [], values: {} });
      }
    }
    return list;
  }, [mode, caseId, legalCase, proceedings, parties, documents, t]);

  const target = targets.find((x) => x.key === targetKey);
  const stage = target?.stage;
  useEffect(() => {
    if (stage === undefined || courts[stage] !== undefined) return;
    const controller = new AbortController();
    listCourtsPage(stage, 0, '', controller.signal).then(
      (page) => {
        if (!controller.signal.aborted) setCourts((c) => ({ ...c, [stage]: page.items }));
      },
      () => undefined,
    );
    return () => {
      controller.abort();
    };
  }, [stage, courts]);

  const close = useCallback(() => {
    setMode(null);
    setTargetKey('');
    setRows([{ field: '', proposed: '' }]);
    setReason('');
    setSupport('');
  }, []);

  const changed = rows.filter((r) => r.field !== '' && r.proposed.trim() !== '' && r.proposed.trim() !== (target?.values[r.field] ?? ''));
  const restore = typeof mode === 'object' && mode !== null ? mode.restore : null;
  const ready =
    reason.trim().length >= 10 &&
    (restore !== null || (target !== undefined && (mode === 'hide' || changed.length > 0)));

  const send = async (event: SyntheticEvent) => {
    event.preventDefault();
    let body: NewChangeRequest;
    if (restore !== null) {
      body = { kind: 'RESTORE', targetType: restore.targetType, targetId: restore.id, caseId, reason: reason.trim() };
    } else if (target === undefined) {
      return;
    } else if (mode === 'hide') {
      body = { kind: 'HIDE', targetType: target.type, targetId: target.id, caseId, reason: reason.trim() };
    } else {
      body = {
        kind: 'EDIT', targetType: target.type, targetId: target.id, caseId, reason: reason.trim(),
        changes: changed.map((r) => ({ field: r.field, proposed: r.proposed.trim() })),
      };
    }
    if (support !== '') body.supportingDocumentId = support;
    setBusy(true);
    try {
      const created = await submitChangeRequest(body);
      setMessage({ failed: false, text: t('changes.sent', { number: String(created.number) }) });
      close();
      setTick((n) => n + 1);
    } catch (error) {
      setMessage({ failed: true, text: t(changeError(error)) });
    } finally {
      setBusy(false);
    }
  };

  const withdraw = async (request: ChangeRequest) => {
    try {
      await withdrawChangeRequest(request.id);
      setMessage({ failed: false, text: t('changes.withdrawn') });
      setTick((n) => n + 1);
    } catch (error) {
      setMessage({ failed: true, text: t(changeError(error)) });
    }
  };

  if (!may && hidden.length === 0 && mine.length === 0) return null;
  const typeLabel = (type: ChangeTargetType) => t(`changes.type.${type}`);

  return (
    <section aria-label={t('changes.panel.title')} className="change-requests">
      {may ? (
        <p className="change-icons">
          <button
            type="button"
            aria-label={t('changes.edit')}
            title={t('changes.edit')}
            onClick={() => {
              setMessage(null);
              setMode('edit');
            }}
          >
            ✏️
          </button>
          <button
            type="button"
            aria-label={t('changes.hide')}
            title={t('changes.hide')}
            onClick={() => {
              setMessage(null);
              setMode('hide-confirm');
            }}
          >
            🗑️
          </button>
        </p>
      ) : null}
      {message === null ? null : <p role={message.failed ? 'alert' : 'status'}>{message.text}</p>}

      {mode === 'hide-confirm' ? (
        <div role="alertdialog" aria-label={t('changes.hide.title')}>
          <p>{t('changes.hide.confirm')}</p>
          <button
            type="button"
            onClick={() => {
              setMode('hide');
            }}
          >
            {t('changes.hide.continue')}
          </button>
          <button type="button" onClick={close}>
            {t('changes.cancel')}
          </button>
        </div>
      ) : null}

      {mode === 'edit' || mode === 'hide' || restore !== null ? (
        <form role="dialog" aria-label={restore !== null ? t('changes.restore.title') : mode === 'edit' ? t('changes.edit.title') : t('changes.hide.title')} onSubmit={(e) => void send(e)}>
          {restore === null ? (
            <label>
              {t('changes.target')}
              <select
                id={`${formId}-target`}
                value={targetKey}
                onChange={(e) => {
                  setTargetKey(e.target.value);
                  setRows([{ field: '', proposed: '' }]);
                }}
              >
                <option value="" />
                {targets.map((x) => (
                  <option key={x.key} value={x.key}>
                    {x.label}
                  </option>
                ))}
              </select>
            </label>
          ) : (
            <p>{typeLabel(restore.targetType)}</p>
          )}
          {mode === 'edit' && target !== undefined
            ? rows.map((row, index) => {
                const key = `${targetKey}-${String(index)}`;
                const current = target.values[row.field] ?? '';
                const choices = courts[target.stage ?? 'FIRST_INSTANCE'] ?? [];
                const courtName = (id: string) => {
                  const c = choices.find((x) => x.id === id);
                  return c === undefined ? id : locale === 'en' ? c.nameEn : c.nameAr;
                };
                return (
                  <fieldset key={key}>
                    <label>
                      {t('changes.field')}
                      <select
                        value={row.field}
                        onChange={(e) => {
                          setRows(rows.map((r, i) => (i === index ? { field: e.target.value, proposed: '' } : r)));
                        }}
                      >
                        <option value="" />
                        {target.fields.map((f) => (
                          <option key={f} value={f} disabled={rows.some((r, i) => i !== index && r.field === f)}>
                            {t(`changes.field.${f}` as MessageKey)}
                          </option>
                        ))}
                      </select>
                    </label>
                    {row.field === '' ? null : (
                      <>
                        <p>
                          {t('changes.current')}: {row.field === 'courtId' ? courtName(current) : current === '' ? '—' : current}
                        </p>
                        <label>
                          {t('changes.proposed')}
                          {row.field === 'courtId' ? (
                            <select
                              value={row.proposed}
                              onChange={(e) => {
                                setRows(rows.map((r, i) => (i === index ? { ...r, proposed: e.target.value } : r)));
                              }}
                            >
                              <option value="" />
                              {choices.map((c) => (
                                <option key={c.id} value={c.id}>
                                  {locale === 'en' ? c.nameEn : c.nameAr}
                                </option>
                              ))}
                            </select>
                          ) : (
                            <input
                              type={row.field === 'openedOn' || row.field === 'filingDate' ? 'date' : row.field === 'courtCaseYear' ? 'number' : 'text'}
                              value={row.proposed}
                              onChange={(e) => {
                                setRows(rows.map((r, i) => (i === index ? { ...r, proposed: e.target.value } : r)));
                              }}
                            />
                          )}
                        </label>
                      </>
                    )}
                  </fieldset>
                );
              })
            : null}
          {mode === 'edit' && target !== undefined && rows.length < target.fields.length ? (
            <button
              type="button"
              onClick={() => {
                setRows([...rows, { field: '', proposed: '' }]);
              }}
            >
              {t('changes.addField')}
            </button>
          ) : null}
          <SupportAndReason documents={documents} reason={reason} setReason={setReason} support={support} setSupport={setSupport} />
          <button type="submit" disabled={!ready || busy}>
            {t('changes.submit')}
          </button>
          <button type="button" onClick={close}>
            {t('changes.cancel')}
          </button>
        </form>
      ) : null}

      {hidden.length === 0 ? null : (
        <div>
          <h3>{t('changes.hidden.title')}</h3>
          <ul>
            {hidden.map((h) => (
              <li key={`${h.targetType}-${h.id}`}>
                {t('changes.hidden.line', { type: typeLabel(h.targetType), date: formatDateTime(h.hiddenAt, locale) })}{' '}
                {h.openRequestId !== null ? (
                  <span>{t('changes.hidden.pending')}</span>
                ) : h.mayRequest ? (
                  <button
                    type="button"
                    onClick={() => {
                      setMessage(null);
                      setMode({ restore: h });
                    }}
                  >
                    {t('changes.hidden.restore')}
                  </button>
                ) : null}
              </li>
            ))}
          </ul>
        </div>
      )}

      {mine.length === 0 ? null : (
        <div>
          <h3>{t('changes.mine')}</h3>
          <ul>
            {mine.map((r) => (
              <li key={r.id}>
                #{r.number} — {t(`changes.kind.${r.kind}`)} {typeLabel(r.targetType)} — {t(`changes.status.${r.status}`)}
                {r.status === 'REJECTED' && r.decisionReason !== null ? ` (${r.decisionReason})` : ''}{' '}
                {r.status === 'PENDING' ? (
                  <button
                    type="button"
                    onClick={() => {
                      void withdraw(r);
                    }}
                  >
                    {t('changes.withdraw')}
                  </button>
                ) : null}
              </li>
            ))}
          </ul>
        </div>
      )}
    </section>
  );
}
