import { fireEvent, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { CASE, problem, proceeding, renderWith, serve } from '../pleadings/testSupport';
import { CaseChangeRequests } from './CaseChangeRequests';

/** LD-073: the icons at the top of the case, the hidden records and the researcher's own requests. */

const FACTS = { id: CASE, title: 'Old title', subject: null, openedOn: '2026-01-10' };
const DOC = { id: 'd1', caseId: CASE, title: 'Memo', fileName: 'm.pdf', mediaType: 'application/pdf', sizeBytes: 5, sha256: 'a', version: 0, createdAt: '', createdBy: 'u', description: null };
const PARTY = { partyId: 'p1', kind: 'PERSON', name: 'Nile Trading', role: 'OPPONENT', addedAt: '' };
const AUTHORITY = { partyId: 'p0', kind: 'ORGANIZATION', name: 'The Authority', role: 'CLIENT', addedAt: '', authority: true };
const COURT = { id: 'court2', code: 'F2', nameAr: 'محكمة ثانية', nameEn: 'Second court', level: 'FIRST_INSTANCE', governorate: null, active: true, version: 0, createdAt: '', updatedAt: '' };
const REQUEST = {
  id: 'r1', number: 7, kind: 'EDIT', targetType: 'CASE', targetId: CASE, caseId: CASE, caseReferenceNo: 'LD-1', changes: null, reason: 'a reason long enough',
  supportingDocumentId: null, status: 'PENDING', requestedBy: 'u', requestedByName: 'Maha', requestedAt: '2026-12-01T08:00:00Z', decidedBy: null,
  decidedAt: null, decisionReason: null, appliedAt: null, lastApplyError: null, targetChanged: false,
};
const page = (items: unknown[]) => ({ items, page: 0, size: 25, totalItems: items.length, totalPages: 1 });

function routes(extra: Record<string, unknown> = {}, may = true, hidden: unknown[] = [], mine: unknown[] = []) {
  return {
    'GET /api/v1/change-requests/eligibility': { mayRequest: may },
    [`GET /api/v1/cases/${CASE}/hidden-items`]: hidden,
    'GET /api/v1/change-requests': page(mine),
    [`GET /api/v1/cases/${CASE}/documents`]: page([DOC]),
    [`GET /api/v1/cases/${CASE}/parties`]: [PARTY, AUTHORITY],
    [`GET /api/v1/cases/${CASE}/proceedings`]: page([proceeding('s1', 'FIRST_INSTANCE', '55')]),
    'GET /api/v1/courts': page([COURT]),
    ...extra,
  };
}

const show = (lang: 'en' | 'ar' = 'en') => renderWith(<CaseChangeRequests legalCase={FACTS} generation={0} />, { lang });

describe('change requests on a case', () => {
  it('shows nothing to somebody who cannot ask and has nothing to see', async () => {
    const backend = serve(routes({}, false));
    const { container } = show();
    await vi_until(() => backend.to('GET', '/api/v1/change-requests/eligibility').length === 1);
    expect(container).toBeEmptyDOMElement();
  });

  it('asks for an edit of two fields with a reason and a supporting document', async () => {
    const user = userEvent.setup();
    const backend = serve(routes({ 'POST /api/v1/change-requests': { ...REQUEST } }));
    show();
    await user.click(await screen.findByRole('button', { name: 'Request an edit' }));
    const form = screen.getByRole('dialog', { name: 'Request an edit' });
    await user.selectOptions(await within(form).findByLabelText('What do you want to change?'), 'CASE');
    expect(within(form).getByRole('button', { name: 'Send for approval' })).toBeDisabled();
    await user.selectOptions(within(form).getByLabelText('Field'), 'title');
    expect(within(form).getByText(/Current value: Old title/)).toBeVisible();
    await user.type(within(form).getByLabelText('Proposed value'), 'New title');
    await user.click(within(form).getByRole('button', { name: 'Add another field' }));
    const fields = within(form).getAllByLabelText('Field');
    await user.selectOptions(fields[1] as HTMLElement, 'openedOn');
    expect(within(form).getByText(/Current value: 2026-01-10/)).toBeVisible();
    await user.type(within(form).getByLabelText('Reason (at least 10 characters)'), 'the title was mistyped');
    await user.selectOptions(within(form).getByLabelText('Supporting document (optional)'), 'd1');
    await user.click(within(form).getByRole('button', { name: 'Send for approval' }));
    expect(await screen.findByText('Request #7 was sent for approval.')).toBeVisible();
    expect(backend.to('POST', '/api/v1/change-requests')[0]?.body).toEqual({
      kind: 'EDIT', targetType: 'CASE', targetId: CASE, caseId: CASE, reason: 'the title was mistyped', supportingDocumentId: 'd1',
      changes: [{ field: 'title', proposed: 'New title' }],
    });
  });

  it('edits the court of a stage from the list of courts of its level', async () => {
    const user = userEvent.setup();
    const backend = serve(routes({ 'POST /api/v1/change-requests': { ...REQUEST, targetType: 'PROCEEDING' } }));
    show();
    await user.click(await screen.findByRole('button', { name: 'Request an edit' }));
    const form = screen.getByRole('dialog', { name: 'Request an edit' });
    await user.selectOptions(await within(form).findByLabelText('What do you want to change?'), 'PROCEEDING:s1');
    await user.selectOptions(within(form).getByLabelText('Field'), 'courtId');
    await user.selectOptions(await within(form).findByLabelText('Proposed value'), 'court2');
    await user.type(within(form).getByLabelText('Reason (at least 10 characters)'), 'recorded at the wrong court');
    await user.click(within(form).getByRole('button', { name: 'Send for approval' }));
    await screen.findByText('Request #7 was sent for approval.');
    expect(backend.to('POST', '/api/v1/change-requests')[0]?.body).toMatchObject({ targetType: 'PROCEEDING', targetId: 's1', changes: [{ field: 'courtId', proposed: 'court2' }] });
  });

  it('hides only after a confirmation, never offers the authority, and says why a request was refused', async () => {
    const user = userEvent.setup();
    const backend = serve(routes({ 'POST /api/v1/change-requests': problem(422, { rule: 'CHANGE_REQUEST_ALREADY_OPEN' }) }));
    show();
    await user.click(await screen.findByRole('button', { name: 'Request removal' }));
    expect(screen.getByText(/Nothing is deleted for good/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Continue' }));
    const form = screen.getByRole('dialog', { name: 'Request removal' });
    const choose = await within(form).findByLabelText('What do you want to change?');
    expect(within(choose).queryByText(/The Authority/)).not.toBeInTheDocument();
    await user.selectOptions(choose, 'PARTY:p1');
    await user.type(within(form).getByLabelText('Reason (at least 10 characters)'), 'entered on the wrong case');
    await user.click(within(form).getByRole('button', { name: 'Send for approval' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('An open request already exists');
    expect(backend.to('POST', '/api/v1/change-requests')[0]?.body).toMatchObject({ kind: 'HIDE', targetType: 'PARTY', targetId: 'p1' });
    await user.click(within(form).getByRole('button', { name: 'Cancel' }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('shows a hidden record as a line without content with a way to ask for it back', async () => {
    const user = userEvent.setup();
    const hidden = [
      { targetType: 'DOCUMENT', id: 'd9', hiddenAt: '2026-12-01T08:00:00Z', openRequestId: null, mayRequest: true },
      { targetType: 'PARTY', id: 'p9', hiddenAt: '2026-12-02T08:00:00Z', openRequestId: 'r5', mayRequest: true },
    ];
    const backend = serve(routes({ 'POST /api/v1/change-requests': { ...REQUEST, kind: 'RESTORE' } }, true, hidden));
    show();
    expect(await screen.findByText(/Document — hidden on/)).toBeVisible();
    expect(screen.getByText('A restore request is under review.')).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Request restore' }));
    const form = screen.getByRole('dialog', { name: 'Request restore' });
    await user.type(within(form).getByLabelText('Reason (at least 10 characters)'), 'hidden by mistake');
    await user.click(within(form).getByRole('button', { name: 'Send for approval' }));
    await screen.findByText('Request #7 was sent for approval.');
    expect(backend.to('POST', '/api/v1/change-requests')[0]?.body).toEqual({ kind: 'RESTORE', targetType: 'DOCUMENT', targetId: 'd9', caseId: CASE, reason: 'hidden by mistake' });
  });

  it('lists the researcher’s own requests and withdraws an open one', async () => {
    const user = userEvent.setup();
    const rejected = { ...REQUEST, id: 'r2', number: 8, status: 'REJECTED', decisionReason: 'the filing is right' };
    const backend = serve(routes({ 'POST /api/v1/change-requests/r1/withdraw': new Response(null, { status: 204 }) }, false, [], [REQUEST, rejected]));
    show();
    expect(await screen.findByText(/#8 — Edit Case — Rejected \(the filing is right\)/)).toBeVisible();
    await user.click(screen.getByRole('button', { name: 'Withdraw' }));
    expect(await screen.findByText('The request was withdrawn.')).toBeVisible();
    expect(backend.to('POST', '/api/v1/change-requests/r1/withdraw')).toHaveLength(1);
  });

  it('treats an answer that is not a list as nothing to show', async () => {
    const backend = serve(routes({ [`GET /api/v1/cases/${CASE}/hidden-items`]: { unexpected: true }, 'GET /api/v1/change-requests': { unexpected: true } }, false));
    const { container } = show();
    await vi_until(() => backend.to('GET', '/api/v1/change-requests').length === 1);
    expect(container).toBeEmptyDOMElement();
  });

  it('edits several fields of a stage, in either language, and keeps the other rows when one changes', async () => {
    const user = userEvent.setup();
    const backend = serve(routes({ 'POST /api/v1/change-requests': { ...REQUEST, targetType: 'PROCEEDING' } }, true, [{ targetType: 'DOCUMENT', id: 'd8', hiddenAt: '2026-12-01T08:00:00Z', openRequestId: null, mayRequest: false }]));
    show('ar');
    await user.click(await screen.findByRole('button', { name: 'طلب تعديل' }));
    const form = screen.getByRole('dialog', { name: 'طلب تعديل' });
    await user.selectOptions(await within(form).findByLabelText('ما المطلوب تغييره؟'), 'PROCEEDING:s1');
    await user.selectOptions(within(form).getByLabelText('الحقل'), 'courtId');
    expect(within(form).getByText(/المحكمة|court/i, { selector: 'p' })).toBeVisible();
    await user.selectOptions(await within(form).findByLabelText('القيمة المقترحة'), 'court2');
    await user.click(within(form).getByRole('button', { name: 'إضافة حقل آخر' }));
    await user.selectOptions(within(form).getAllByLabelText('الحقل')[1] as HTMLElement, 'courtCaseYear');
    await user.type(within(form).getAllByLabelText('القيمة المقترحة')[1] as HTMLElement, '2027');
    await user.click(within(form).getByRole('button', { name: 'إضافة حقل آخر' }));
    await user.selectOptions(within(form).getAllByLabelText('الحقل')[2] as HTMLElement, 'filingDate');
    fireEvent.change(within(form).getAllByLabelText('القيمة المقترحة')[2] as HTMLElement, { target: { value: '2026-02-01' } });
    await user.type(within(form).getAllByLabelText('القيمة المقترحة')[1] as HTMLElement, '1');
    await user.type(within(form).getByLabelText('السبب (10 أحرف على الأقل)'), 'recorded wrongly at intake');
    // a row whose value equals the current one does not count as a change
    await user.selectOptions(within(form).getAllByLabelText('الحقل')[2] as HTMLElement, 'courtCaseNumber');
    await user.type(within(form).getAllByLabelText('القيمة المقترحة')[2] as HTMLElement, '55');
    await user.click(within(form).getByRole('button', { name: 'إرسال للاعتماد' }));
    await screen.findByText('تم إرسال الطلب رقم 7 للاعتماد.');
    expect(backend.to('POST', '/api/v1/change-requests')[0]?.body).toMatchObject({
      changes: [{ field: 'courtId', proposed: 'court2' }, { field: 'courtCaseYear', proposed: '20271' }],
    });
    expect(screen.getByText(/مخفي منذ/)).toBeVisible();
    expect(screen.queryByRole('button', { name: 'طلب استرجاع' })).not.toBeInTheDocument();
  });

  it('does not send a form that is not complete, and ignores what arrives after it was closed', async () => {
    const user = userEvent.setup();
    const backend = serve(routes());
    const { unmount } = show();
    await user.click(await screen.findByRole('button', { name: 'Request an edit' }));
    const form = screen.getByRole('dialog', { name: 'Request an edit' });
    fireEvent.submit(form);
    expect(backend.to('POST', '/api/v1/change-requests')).toHaveLength(0);
    unmount();
    await vi_until(() => false);
  });

  it('tells somebody who may not ask that only the researchers do', async () => {
    const user = userEvent.setup();
    serve(routes({ 'POST /api/v1/change-requests': problem(403) }));
    show();
    await user.click(await screen.findByRole('button', { name: 'Request an edit' }));
    const form = screen.getByRole('dialog', { name: 'Request an edit' });
    await user.selectOptions(await within(form).findByLabelText('What do you want to change?'), 'CASE');
    await user.selectOptions(within(form).getByLabelText('Field'), 'subject');
    await user.type(within(form).getByLabelText('Proposed value'), 'A subject');
    await user.type(within(form).getByLabelText('Reason (at least 10 characters)'), 'the subject was left empty');
    await user.click(within(form).getByRole('button', { name: 'Send for approval' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('Only the responsible researcher');
  });
});

async function vi_until(check: () => boolean): Promise<void> {
  for (let i = 0; i < 50 && !check(); i += 1) await new Promise((r) => setTimeout(r, 20));
}
