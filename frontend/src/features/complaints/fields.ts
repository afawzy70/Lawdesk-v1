import type { MemberRef } from '../cases/api';
import type { Complaint } from './api';
import type { Field, Values } from './RecordForm';

const orNull = (value: string | undefined) => (value === undefined || value === '' ? null : value);

/** The data of the submission stage (program document, second part). */
export function complaintFields(members: readonly MemberRef[], current?: Complaint): Field[] {
  const s = current?.summary;
  return [
    { name: 'prosecution', label: 'complaint.field.prosecution', required: true, initial: s?.prosecution ?? '' },
    { name: 'prosecutionNumber', label: 'complaint.field.prosecutionNumber', initial: s?.prosecutionNumber ?? '' },
    { name: 'prosecutionYear', label: 'complaint.field.prosecutionYear', type: 'number', initial: String(s?.prosecutionYear ?? '') },
    { name: 'submittedOn', label: 'complaint.field.submittedOn', type: 'date', required: true, initial: s?.submittedOn ?? '' },
    { name: 'incidentOn', label: 'complaint.field.incidentOn', type: 'date', required: true, initial: current?.incidentOn ?? '' },
    { name: 'incidentSummary', label: 'complaint.field.incidentSummary', type: 'textarea', required: true, initial: current?.incidentSummary ?? '' },
    { name: 'legalQualification', label: 'complaint.field.legalQualification', type: 'textarea', required: true, initial: current?.legalQualification ?? '' },
    {
      name: 'researcherId',
      label: 'complaint.field.researcher',
      type: 'select',
      required: true,
      initial: s?.researcherId ?? '',
      options: [{ value: '', label: '—' }, ...members.map((m) => ({ value: m.id, label: m.displayName }))],
    },
  ];
}

export function complaintBody(values: Values) {
  return {
    prosecution: values.prosecution,
    prosecutionNumber: orNull(values.prosecutionNumber),
    prosecutionYear: values.prosecutionYear === '' ? null : Number(values.prosecutionYear),
    submittedOn: orNull(values.submittedOn),
    incidentOn: orNull(values.incidentOn),
    incidentSummary: values.incidentSummary,
    legalQualification: values.legalQualification,
    researcherId: orNull(values.researcherId),
  };
}

export { orNull };
