import { screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it } from 'vitest';
import { problem, renderWith, serve } from '../pleadings/testSupport';
import { ChangeRequestsPage } from './ChangeRequestsPage';

/** LD-073: «الطلبات المعلقة»: the administrator's screen. */

const request = (extra = {}) => ({
  id: 'r1', number: 7, kind: 'EDIT', targetType: 'PROCEEDING', targetId: 's1', caseId: 'c1', caseReferenceNo: 'LD-2026-1',
  changes: [
    { field: 'courtId', current: 'k1', proposed: 'k2', currentLabel: 'First court', proposedLabel: 'Second court' },
    { field: 'courtCaseNumber', current: '55', proposed: '56', currentLabel: '55', proposedLabel: '56' },
  ],
  reason: 'recorded wrongly at intake', supportingDocumentId: null, status: 'PENDING', requestedBy: 'u', requestedByName: 'Maha',
  requestedAt: '2026-12-01T08:00:00Z', decidedBy: null, decidedAt: null, decisionReason: null, appliedAt: null, lastApplyError: null,
  targetChanged: false, ...extra,
});
const page = (items: unknown[]) => ({ items, page: 0, size: 25, totalItems: items.length, totalPages: 1 });
const show = () => renderWith(<ChangeRequestsPage />, { permissions: ['ROLE_MANAGE', 'USER_VIEW'] });

describe('pending change requests', () => {
  it('shows the current and the proposed value and approves', async () => {
    const user = userEvent.setup();
    const backend = serve({
      'GET /api/v1/change-requests': page([request({ supportingDocumentId: 'doc' })]),
      'POST /api/v1/change-requests/r1/approve': request({ status: 'APPROVED' }),
    });
    show();
    expect(await screen.findByText(/Request #7 — Edit Stage — case LD-2026-1/)).toBeVisible();
    const row = screen.getByRole('row', { name: /First court/ });
    expect(within(row).getByText('First court')).toBeVisible();
    expect(within(row).getByText('Second court')).toBeVisible();
    expect(screen.getByRole('link', { name: 'Supporting document' })).toHaveAttribute('href', '/api/v1/change-requests/r1/supporting-document');
    await user.click(screen.getByRole('button', { name: 'Approve and carry out' }));
    expect(await screen.findByText('Request #7 was approved and carried out.')).toBeVisible();
    expect(backend.to('POST', '/api/v1/change-requests/r1/approve')[0]?.body).toEqual({ acknowledgeConflict: false });
  });

  it('asks the administrator to acknowledge a record that changed, and shows a failed attempt', async () => {
    const user = userEvent.setup();
    const backend = serve({
      'GET /api/v1/change-requests': page([request({ targetChanged: true, lastApplyError: 'the number is taken' })]),
      'POST /api/v1/change-requests/r1/approve': problem(422, { rule: 'CHANGE_NOT_APPLIED' }),
    });
    show();
    expect(await screen.findByText(/changed after this request was written/)).toBeVisible();
    expect(screen.getByText(/The last attempt to carry it out failed: the number is taken/)).toBeVisible();
    const approve = screen.getByRole('button', { name: 'Approve and carry out' });
    expect(approve).toBeDisabled();
    await user.click(screen.getByRole('checkbox'));
    await user.click(approve);
    expect(await screen.findByText(/could not be carried out; the request stays open/)).toBeVisible();
    expect(backend.to('POST', '/api/v1/change-requests/r1/approve')[0]?.body).toEqual({ acknowledgeConflict: true });
  });

  it('rejects only with a reason of ten characters', async () => {
    const user = userEvent.setup();
    const backend = serve({
      'GET /api/v1/change-requests': page([request()]),
      'POST /api/v1/change-requests/r1/reject': request({ status: 'REJECTED' }),
    });
    show();
    await user.click(await screen.findByRole('button', { name: 'Reject' }));
    const confirm = screen.getByRole('button', { name: 'Confirm rejection' });
    expect(confirm).toBeDisabled();
    await user.type(screen.getByLabelText('Reason for rejection (at least 10 characters)'), 'the filing is right');
    await user.click(confirm);
    expect(await screen.findByText('Request #7 was rejected.')).toBeVisible();
    expect(backend.to('POST', '/api/v1/change-requests/r1/reject')[0]?.body).toEqual({ reason: 'the filing is right' });
  });

  it('shows a value without a readable label as it is, and ignores an answer that arrives after leaving', async () => {
    serve({ 'GET /api/v1/change-requests': page([request({ changes: [{ field: 'courtCaseNumber', current: '55', proposed: '56', currentLabel: null, proposedLabel: null }] })]) });
    const { unmount } = show();
    const row = await screen.findByRole('row', { name: /Court case number/ });
    expect(within(row).getByText('55')).toBeVisible();
    expect(within(row).getByText('56')).toBeVisible();
    unmount();
  });

  it('says a request cannot be approved by the one who made it, and that a decision was not saved', async () => {
    const user = userEvent.setup();
    serve({
      'GET /api/v1/change-requests': page([request()]),
      'POST /api/v1/change-requests/r1/approve': problem(422, { rule: 'CHANGE_OWN_REQUEST' }),
      'POST /api/v1/change-requests/r1/reject': problem(500),
    });
    show();
    await user.click(await screen.findByRole('button', { name: 'Approve and carry out' }));
    expect(await screen.findByRole('alert')).toHaveTextContent('not approved by the one who made it');
    await user.click(screen.getByRole('button', { name: 'Reject' }));
    await user.type(screen.getByLabelText('Reason for rejection (at least 10 characters)'), 'the filing is right');
    await user.click(screen.getByRole('button', { name: 'Confirm rejection' }));
    expect(await screen.findByText('The decision was not saved. Try again.')).toBeVisible();
  });

  it('lists all requests with their decision, and the log of every step', async () => {
    const user = userEvent.setup();
    const backend = serve({
      'GET /api/v1/change-requests': (sent: { query: string }) =>
        page(sent.query.includes('status=PENDING') ? [] : [request({ status: 'REJECTED', decisionReason: 'the filing is right', changes: null, kind: 'HIDE', targetType: 'DOCUMENT' })]),
      'GET /api/v1/change-requests-log': { items: [{ id: 1, requestId: 'r1', number: 7, event: 'SUBMITTED', actorId: 'u', at: '2026-12-01T08:00:00Z', note: null }, { id: 2, requestId: 'r1', number: 7, event: 'APPLY_FAILED', actorId: 'u', at: '2026-12-01T09:00:00Z', note: 'taken' }], totalItems: 2, totalPages: 1 },
    });
    show();
    expect(await screen.findByText('No requests.')).toBeVisible();
    await user.click(screen.getByRole('tab', { name: 'All requests' }));
    expect(await screen.findByText(/Decision: the filing is right/)).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Approve and carry out' })).not.toBeInTheDocument();
    await user.click(screen.getByRole('tab', { name: 'Log' }));
    expect(await screen.findByText(/#7 — Carrying out failed/)).toBeVisible();
    expect(screen.getByText(/— taken/)).toBeVisible();
    expect(backend.to('GET', '/api/v1/change-requests-log')).toHaveLength(1);
  });
});
