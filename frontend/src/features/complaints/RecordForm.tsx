import { type SyntheticEvent, useId, useState } from 'react';
import type { MessageKey } from '../../i18n/catalog';
import { useI18n } from '../../i18n/I18nContext';
import { failureKey } from './errors';

export interface Field {
  name: string;
  label: MessageKey;
  type?: 'text' | 'date' | 'number' | 'textarea' | 'select' | 'file';
  required?: boolean;
  options?: readonly { value: string; label: string }[];
  initial?: string;
}

export type Values = Record<string, string>;

interface Props {
  title: MessageKey;
  fields: readonly Field[];
  onSave: (values: Values, files: Record<string, File>) => Promise<unknown>;
  /** Shown from the start, without a button to open it. */
  open?: boolean;
}

/** One small labelled form behind a button: the complaint screens are a list of such records. */
export function RecordForm({ title, fields, onSave, open = false }: Props) {
  const { t } = useI18n();
  const id = useId();
  const [shown, setShown] = useState(open);
  const [values, setValues] = useState<Values>({});
  const [files, setFiles] = useState<Record<string, File>>({});
  const [error, setError] = useState<MessageKey | null>(null);
  const [busy, setBusy] = useState(false);

  if (!shown) {
    return (
      <button
        type="button"
        onClick={() => {
          setShown(true);
        }}
      >
        {t(title)}
      </button>
    );
  }
  const valueOf = (field: Field) => values[field.name] ?? field.initial ?? (field.type === 'select' ? (field.options?.[0]?.value ?? '') : '');

  const submit = async (event: SyntheticEvent) => {
    event.preventDefault();
    setBusy(true);
    setError(null);
    try {
      await onSave(Object.fromEntries(fields.map((f) => [f.name, valueOf(f).trim()])), files);
      setValues({});
      setFiles({});
      setShown(open);
    } catch (e) {
      setError(failureKey(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="case-form" aria-label={t(title)} onSubmit={(e) => void submit(e)}>
      <h3>{t(title)}</h3>
      {error === null ? null : (
        <p className="case-alert" role="alert">
          {t(error)}
        </p>
      )}
      {fields.map((field) => {
        const fieldId = `${id}-${field.name}`;
        const set = (value: string) => {
          setValues((current) => ({ ...current, [field.name]: value }));
        };
        return (
          <div className="case-field" key={field.name}>
            <label htmlFor={fieldId}>{t(field.label)}</label>
            {field.type === 'textarea' ? (
              <textarea id={fieldId} required={field.required} value={valueOf(field)} onChange={(e) => { set(e.target.value); }} />
            ) : field.type === 'select' ? (
              <select id={fieldId} required={field.required} value={valueOf(field)} onChange={(e) => { set(e.target.value); }}>
                {field.options?.map((o) => (
                  <option key={o.value} value={o.value}>
                    {o.label}
                  </option>
                ))}
              </select>
            ) : field.type === 'file' ? (
              <input
                id={fieldId}
                type="file"
                required={field.required}
                onChange={(e) => {
                  const file = e.target.files?.[0];
                  if (file !== undefined) setFiles((current) => ({ ...current, [field.name]: file }));
                }}
              />
            ) : (
              <input id={fieldId} type={field.type ?? 'text'} required={field.required} value={valueOf(field)} onChange={(e) => { set(e.target.value); }} />
            )}
          </div>
        );
      })}
      <button type="submit" disabled={busy}>
        {t('complaint.save')}
      </button>
      {open ? null : (
        <button
          type="button"
          onClick={() => {
            setShown(false);
          }}
        >
          {t('complaint.cancel')}
        </button>
      )}
    </form>
  );
}
