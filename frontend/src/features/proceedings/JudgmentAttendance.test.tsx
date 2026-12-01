import { fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { CASE, page, problem, renderWith, serve } from '../pleadings/testSupport';
import type { Litigant } from './attendanceApi';
import { JudgmentAttendance } from './JudgmentAttendance';

/** LD-070: presence, service and the event said to start each litigant's appeal period. */

const URL = '/api/v1/judgments/j1/attendance';

const litigant = (extra: Partial<Litigant> = {}): Litigant => ({
  casePartyId: null,
  partyName: null,
  role: null,
  former: false,
  attendance: null,
  servedOn: null,
  startEvent: null,
  startEventNote: null,
  proofDocumentId: null,
  proofFileName: null,
  recordedAt: null,
  recordedByName: null,
  ...extra,
});

const rows = [
  litigant(),
  litigant({ casePartyId: 'p1', partyName: 'Opponent Co', role: 'OPPONENT', attendance: 'ABSENT', servedOn: '2026-03-05', startEvent: 'OTHER', startEventNote: 'publication', proofDocumentId: 'doc1', recordedAt: '2026-03-06T08:00:00Z' }),
  litigant({ casePartyId: 'p2', partyName: 'Former Co', former: true, attendance: 'PRESENT', recordedAt: '2026-03-06T08:00:00Z' }),
];

describe('attendance and service of a judgment', () => {
  it('shows what is recorded for each litigant and records a party’s facts', async () => {
    const user = userEvent.setup();
    const answers = [problem(400), rows];
    const backend = serve({
      [`GET ${URL}`]: rows,
      [`GET /api/v1/cases/${CASE}/documents`]: page([{ id: 'doc9', title: 'Service report' }]),
      [`POST ${URL}`]: () => answers.shift(),
    });
    renderWith(<JudgmentAttendance judgmentId="j1" caseId={CASE} />);
    await user.click(screen.getByRole('button', { name: 'Attendance and service' }));
    expect(await screen.findByText('The authority')).toBeVisible();
    expect(screen.getByText(/nothing recorded/)).toBeVisible();
    expect(screen.getByText(/served on 5 Mar 2026/)).toHaveTextContent('publication');
    expect(screen.getByText(/no longer a party/)).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Record for Former Co' })).not.toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Supporting document' })).toHaveAttribute('href', '/api/v1/documents/doc1/content');

    await user.click(screen.getByRole('button', { name: 'Record for The authority' }));
    const form = screen.getByRole('group', { name: 'Record for The authority' });
    await user.selectOptions(within(form).getByLabelText('Presence'), 'PRESENT');
    fireEvent.change(within(form).getByLabelText('Service date'), { target: { value: '2026-03-07' } });
    await user.selectOptions(within(form).getByLabelText('Event that starts the appeal period'), 'NOTIFICATION');
    await within(form).findByRole('option', { name: 'Service report' });
    await user.selectOptions(within(form).getByLabelText('Document of the service or event'), 'doc9');
    await user.click(within(form).getByRole('button', { name: 'Save the record' }));
    expect(await within(form).findByRole('alert')).toBeVisible();
    await user.click(within(form).getByRole('button', { name: 'Save the record' }));
    await screen.findByText('The authority');
    expect(backend.to('POST', URL)[1]?.body).toEqual({
      entries: [{ casePartyId: null, attendance: 'PRESENT', servedOn: '2026-03-07', startEvent: 'NOTIFICATION', startEventNote: null, proofDocumentId: 'doc9' }],
    });

    await user.click(screen.getByRole('button', { name: 'Record for Opponent Co' }));
    await user.click(screen.getByRole('button', { name: 'Close' }));
    expect(screen.queryByRole('group', { name: 'Record for Opponent Co' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Attendance and service' }));
    expect(screen.queryByText('The authority')).not.toBeInTheDocument();
  });

  it('says when the record cannot be read', async () => {
    const user = userEvent.setup();
    serve({ [`GET ${URL}`]: problem(403) });
    renderWith(<JudgmentAttendance judgmentId="j1" caseId={CASE} />);
    await user.click(screen.getByRole('button', { name: 'Attendance and service' }));
    expect(await screen.findByText('The attendance record could not be read.')).toBeVisible();
  });
});
