import { useEffect, useState, type SelectHTMLAttributes } from 'react';
import { PagedSelect } from '../../components/PagedSelect';
import { useI18n } from '../../i18n/I18nContext';
import type { CourtLevel } from './courtsApi';
import { circuitLabel, getCircuitFilters, listCircuitsPage, type Circuit, type CircuitFilters } from './circuitsApi';
import './circuits.css';

interface Props {
  courtId: string;
  level: CourtLevel;
  value: string;
  onChange: (id: string) => void;
  selectProps: SelectHTMLAttributes<HTMLSelectElement>;
}

/**
 * Chooses the judicial circuit of the selected court (LD-060): search in Arabic, filter by circuit type and governorate,
 * and read the sitting days and venue of the choice. Optional; hidden until a court is chosen and until circuits have
 * been imported for that court's level. Unknown details are shown as unknown, never guessed.
 */
export function CircuitPicker({ courtId, level, value, onChange, selectProps }: Props) {
  const { t } = useI18n();
  const [filters, setFilters] = useState<CircuitFilters | null>(null);
  const [type, setType] = useState('');
  const [governorate, setGovernorate] = useState('');
  const [chosen, setChosen] = useState<Circuit | null>(null);

  useEffect(() => {
    const controller = new AbortController();
    getCircuitFilters(controller.signal).then(
      // An answer without the expected lists (no circuits imported, an older server) leaves the picker out.
      (answer) => {
        setFilters(Array.isArray(answer.types) ? answer : null);
      },
      () => {
        setFilters(null);
      },
    );
    return () => {
      controller.abort();
    };
  }, []);

  const types = filters?.types.find((group) => group.level === level)?.values ?? [];
  if (courtId === '' || filters === null || types.length === 0) return null;
  const unknown = t('circuits.unknown');

  return (
    <fieldset className="circuit-picker">
      <legend>{t('circuits.title')}</legend>
      <label>
        {t('circuits.type')}
        <select
          value={type}
          onChange={(event) => {
            setType(event.target.value);
            setChosen(null);
            onChange('');
          }}
        >
          <option value="">{t('circuits.any')}</option>
          {types.map((v) => (
            <option key={v} value={v}>
              {v}
            </option>
          ))}
        </select>
      </label>
      <label>
        {t('circuits.governorate')}
        <select
          value={governorate}
          onChange={(event) => {
            setGovernorate(event.target.value);
            setChosen(null);
            onChange('');
          }}
        >
          <option value="">{t('circuits.any')}</option>
          {filters.governorates.map((v) => (
            <option key={v} value={v}>
              {v}
            </option>
          ))}
        </select>
      </label>
      <PagedSelect<Circuit>
        key={`${courtId}|${type}|${governorate}`}
        selectProps={selectProps}
        value={value}
        onChange={onChange}
        onSelect={setChosen}
        load={(page, q, signal) => listCircuitsPage({ courtId, type, governorate, q }, page, signal)}
        optionLabel={circuitLabel}
        serverSearch
        searchLabel={t('circuits.search')}
        chooseLabel={t('circuits.choose')}
      />
      {chosen === null ? null : (
        <dl className="circuit-details" aria-label={t('circuits.details')}>
          <dt>{t('circuits.sittingDays')}</dt>
          <dd>{chosen.sittingDays ?? unknown}</dd>
          <dt>{t('circuits.venue')}</dt>
          <dd>{chosen.venueHall ?? unknown}</dd>
          <dt>{t('circuits.formation')}</dt>
          <dd>
            {chosen.benchFormation ?? unknown}
            {chosen.memberCount === null ? '' : ` (${String(chosen.memberCount)})`}
          </dd>
          {chosen.notes === null ? null : (
            <>
              <dt>{t('circuits.notes')}</dt>
              <dd>{chosen.notes}</dd>
            </>
          )}
          <dt>{t('circuits.source')}</dt>
          <dd>{t('circuits.sourceValue', { year: chosen.sourceYear })}</dd>
        </dl>
      )}
    </fieldset>
  );
}
