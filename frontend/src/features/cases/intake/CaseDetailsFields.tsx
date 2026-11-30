import { useId } from 'react';
import { useI18n } from '../../../i18n/I18nContext';
import { type DetailsInput, IMPORTANCE_LEVELS } from '../api';

interface Props {
  value: DetailsInput;
  onChange: (next: DetailsInput) => void;
}

/**
 * The importance of the case. LD-066 (owner decision): the other additional case-record fields are no longer entered.
 * Values recorded earlier stay in `value`, so saving an edit sends them back unchanged.
 */
export function CaseDetailsFields({ value, onChange }: Props) {
  const { t } = useI18n();
  const id = useId();
  return (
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
  );
}
