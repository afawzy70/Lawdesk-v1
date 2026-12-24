import { useId } from 'react';
import { useI18n } from '../../../i18n/I18nContext';
import { type DetailsInput, IMPORTANCE_LEVELS, LITIGATION_STATUSES } from '../api';

interface Props {
  value: DetailsInput;
  onChange: (next: DetailsInput) => void;
  /** LD-076: the status of an existing case changes only along the approved transitions, on its own form. */
  statusLocked?: boolean;
}

/**
 * The importance of the case. LD-066 (owner decision): the other additional case-record fields are no longer entered.
 * Values recorded earlier stay in `value`, so saving an edit sends them back unchanged.
 */
export function CaseDetailsFields({ value, onChange, statusLocked = false }: Props) {
  const { t } = useI18n();
  const id = useId();
  return (
    <>
    <div className="case-field">
      <label htmlFor={`${id}-importance`}>{t('details.importance')}</label>
      <select
        id={`${id}-importance`}
        value={value.importance}
        onChange={(e) => {
          onChange({ ...value, importance: e.target.value as DetailsInput['importance'] });
        }}
      >
        <option value="">{t('details.notSpecified')}</option>
        {IMPORTANCE_LEVELS.map((level) => (
          <option key={level} value={level}>
            {t(`details.importance.${level}`)}
          </option>
        ))}
      </select>
    </div>
    <div className="case-field">
      <label htmlFor={`${id}-litigation`}>{t('details.litigationStatus')}</label>
      <select
        id={`${id}-litigation`}
        value={value.litigationStatus}
        disabled={statusLocked}
        onChange={(e) => {
          onChange({ ...value, litigationStatus: e.target.value as DetailsInput['litigationStatus'] });
        }}
      >
        <option value="">{t('details.notSpecified')}</option>
        {LITIGATION_STATUSES.map((status) => (
          <option key={status} value={status}>
            {t(`details.litigation.${status}`)}
          </option>
        ))}
      </select>
    </div>
    </>
  );
}
