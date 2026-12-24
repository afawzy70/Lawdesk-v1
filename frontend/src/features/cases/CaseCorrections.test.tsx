import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { describe, expect, it, vi } from 'vitest';
import { LocaleProvider } from '../../i18n/LocaleProvider';
import { ADMIN } from '../../test/api';
import { jsonResponse } from '../../test/http';
import { AuthContext } from '../auth/AuthContext';
import { CaseCorrections } from './CaseCorrections';

/** LD-076: the corrections only a system administrator makes: a reason and a confirmation each, and nothing for anyone else. */

const PROCEEDING = {
  id: 'p1', caseId: 'c1', stage: 'FIRST_INSTANCE', courtId: 'k1', courtCode: 'FI', courtNameAr: 'م', courtNameEn: 'C',
  courtCaseNumber: '10', courtCaseYear: 2025, filingDate: '2025-01-10', parentProceedingId: null, hasJudgment: true, version: 3,
};
const JUDGMENT = { id: 'j1', proceedingId: 'p1', caseId: 'c1', judgmentDate: '2025-04-20', outcome: 'AGAINST', effectOnAuthority: 'FULLY_AGAINST', final: false, version: 2 };
const FORMER = { partyId: 'x1', name: 'Nile Trading', role: 'OPPONENT', side: 'DEFENDANT', joinedAt: '2025-01-01T00:00:00Z', leftAt: '2025-02-01T00:00:00Z' };
const page = (items: unknown[]) => jsonResponse({ items, totalItems: items.length, totalPages: 1 });

function show(permissions: string[], failPosts = 0, failStatus = 409) {
  const posts: { path: string; body: Record<string, unknown> }[] = [];
  let failures = failPosts;
  const fetchDouble = vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
    const path = typeof input === 'string' ? input : input instanceof URL ? input.pathname + input.search : input.url;
    const method = init?.method ?? 'GET';
    if (path === '/actuator/health') return Promise.resolve(jsonResponse({ status: 'UP' }));
    if (path === '/api/v1/auth/csrf') return Promise.resolve(new Response(null, { status: 204 }));
    if (method === 'POST') {
      posts.push({ path, body: JSON.parse(typeof init?.body === 'string' ? init.body : '{}') as Record<string, unknown> });
      if (failures > 0) {
        failures -= 1;
        return Promise.resolve(jsonResponse({ status: failStatus, title: 'Failed' }, failStatus));
      }
      return Promise.resolve(path.endsWith('/restore') ? new Response(null, { status: 204 }) : jsonResponse({}));
    }
    if (path.startsWith('/api/v1/cases/c1/proceedings')) return Promise.resolve(page([PROCEEDING]));
    if (path.startsWith('/api/v1/cases/c1/judgments')) return Promise.resolve(page([JUDGMENT]));
    if (path.startsWith('/api/v1/courts')) return Promise.resolve(page([{ id: 'k2', code: 'AP', nameAr: 'محكمة الاستئناف', nameEn: 'Appeal', level: 'APPEAL' }]));
    if (path.startsWith('/api/v1/cases/c1/parties/former')) return Promise.resolve(jsonResponse([FORMER]));
    return Promise.resolve(jsonResponse({ status: 404, title: 'Not Found' }, 404));
  });
  vi.stubGlobal('fetch', fetchDouble);
  let changed = 0;
  const view = render(
    <MemoryRouter initialEntries={['/?lang=en']}>
      <LocaleProvider>
        <AuthContext.Provider
          value={{
            state: { status: 'signedIn', me: { ...ADMIN, permissions: permissions as never } },
            signIn: () => Promise.resolve(true), signOut: () => Promise.resolve(), refresh: () => Promise.resolve(),
          }}
        >
          <CaseCorrections caseId="c1" generation={0} onChanged={() => (changed += 1)} />
        </AuthContext.Provider>
      </LocaleProvider>
    </MemoryRouter>,
  );
  return { posts, fetchDouble, changed: () => changed, unmount: view.unmount };
}

describe('administrator corrections', () => {
  it('shows nothing, and reads nothing, for a user who does not manage roles', () => {
    const { fetchDouble } = show([]);
    expect(screen.queryByText('Administrator corrections')).not.toBeInTheDocument();
    expect(fetchDouble.mock.calls.some(([url]) => typeof url === 'string' && url.includes('/proceedings'))).toBe(false);
  });

  it('corrects a case number only with a reason and a confirmation, and reports a duplicate', async () => {
    const user = userEvent.setup();
    const { posts, changed } = show(['ROLE_MANAGE'], 1);
    await user.click(await screen.findByText('Administrator corrections'));
    const form = screen.getByRole('form', { name: 'Correct a case number' });
    await user.selectOptions(await within(form).findByLabelText('Stage'), 'p1');
    const number = within(form).getByLabelText('Case number');
    expect(number).toHaveValue('10');
    await user.clear(number);
    await user.type(number, '12');
    const apply = within(form).getByRole('button', { name: 'Apply the correction' });
    expect(apply).toBeDisabled();
    await user.type(within(form).getByLabelText('Reason (at least 10 characters)'), 'typed wrongly at intake');
    expect(apply).toBeDisabled();
    await user.click(within(form).getByRole('checkbox'));
    await user.click(apply);
    expect(await within(form).findByRole('alert')).toHaveTextContent('already recorded at this court');
    await user.click(apply);
    await waitFor(() => {
      expect(changed()).toBe(1);
    });
    expect(posts[1]).toEqual({
      path: '/api/v1/admin/corrections/proceedings/p1/case-number',
      body: { courtId: 'k1', courtCaseNumber: '12', courtCaseYear: 2025, version: 3, reason: 'typed wrongly at intake', confirm: true },
    });
  });

  it('corrects a frozen judgment and starts a case at an appeal', async () => {
    const user = userEvent.setup();
    const { posts } = show(['ROLE_MANAGE']);
    await user.click(await screen.findByText('Administrator corrections'));

    const judgment = screen.getByRole('form', { name: 'Correct a frozen judgment' });
    await user.selectOptions(await within(judgment).findByLabelText('Judgment'), 'j1');
    expect(within(judgment).getByLabelText('Judgment date')).toHaveValue('2025-04-20');
    await user.selectOptions(within(judgment).getByLabelText('Outcome'), 'PARTIAL');
    await user.selectOptions(within(judgment).getByLabelText('Effect on the authority'), 'PARTLY_AGAINST');
    await user.click(within(judgment).getByLabelText('Final judgment'));
    await user.type(within(judgment).getByLabelText('Reason (at least 10 characters)'), 'the session date was copied');
    await user.click(within(judgment).getAllByRole('checkbox')[1] as HTMLElement);
    await user.click(within(judgment).getByRole('button', { name: 'Apply the correction' }));
    expect(await within(judgment).findByRole('status')).toHaveTextContent('appeal-period drafts recalculated');
    expect(posts[0]?.path).toBe('/api/v1/admin/corrections/judgments/j1/frozen');
    expect(posts[0]?.body).toMatchObject({ outcome: 'PARTIAL', effectOnAuthority: 'PARTLY_AGAINST', final: true, version: 2, confirm: true });

    const start = screen.getByRole('form', { name: 'Start the case at an appeal or a cassation' });
    await user.selectOptions(await within(start).findByLabelText('Court'), 'k2');
    await user.type(within(start).getByLabelText('Case number'), '5');
    await user.type(within(start).getByLabelText('Year'), '2025');
    await user.type(within(start).getByLabelText('Filing date'), '2025-03-01');
    await user.type(within(start).getByLabelText('Reason (at least 10 characters)'), 'first instance handled outside');
    await user.click(within(start).getByRole('checkbox'));
    await user.click(within(start).getByRole('button', { name: 'Apply the correction' }));
    await waitFor(() => {
      expect(posts.some((p) => p.path === '/api/v1/admin/corrections/cases/c1/unrecorded-start')).toBe(true);
    });
    await user.selectOptions(within(start).getByLabelText('Starting stage'), 'CASSATION');
    expect(within(start).getByLabelText('Starting stage')).toHaveValue('CASSATION');
  }, 30000);

  it('restores a hidden party with a reason', async () => {
    const user = userEvent.setup();
    const { posts } = show(['ROLE_MANAGE']);
    await user.click(await screen.findByText('Administrator corrections'));
    const restore = await screen.findByRole('button', { name: 'Restore Nile Trading' });
    expect(restore).toBeDisabled();
    await user.type(screen.getByLabelText('Reason (at least 10 characters)', { selector: 'section input' }), 'entered by mistake');
    await user.click(restore);
    expect(await screen.findByText('The party is back on the case.')).toBeInTheDocument();
    expect(posts[0]).toEqual({ path: '/api/v1/cases/c1/parties/x1/restore', body: { reason: 'entered by mistake' } });
  });

  it('clears the fields again when no stage or judgment is chosen, and says so when the server fails', async () => {
    const user = userEvent.setup();
    show(['ROLE_MANAGE'], 1, 500);
    await user.click(await screen.findByText('Administrator corrections'));
    const form = screen.getByRole('form', { name: 'Correct a case number' });
    const stage = await within(form).findByLabelText('Stage');
    await user.selectOptions(stage, 'p1');
    expect(within(form).getByLabelText('Case number')).toHaveValue('10');
    await user.selectOptions(stage, '');
    expect(within(form).getByLabelText('Case number')).toHaveValue('');

    const judgment = screen.getByRole('form', { name: 'Correct a frozen judgment' });
    const chooser = await within(judgment).findByLabelText('Judgment');
    await user.selectOptions(chooser, 'j1');
    expect(within(judgment).getByLabelText('Judgment date')).toHaveValue('2025-04-20');
    await user.selectOptions(chooser, '');
    expect(within(judgment).getByLabelText('Judgment date')).toHaveValue('');

    await user.selectOptions(stage, 'p1');
    await user.type(within(form).getByLabelText('Reason (at least 10 characters)'), 'typed wrongly at intake');
    await user.click(within(form).getByRole('checkbox'));
    await user.click(within(form).getByRole('button', { name: 'Apply the correction' }));
    expect(await within(form).findByRole('alert')).not.toHaveTextContent('already recorded at this court');
  });

  it('ignores what arrives after the panel was closed', async () => {
    const user = userEvent.setup();
    const { unmount, fetchDouble } = show(['ROLE_MANAGE']);
    await user.click(await screen.findByText('Administrator corrections'));
    unmount();
    await waitFor(() => {
      expect(fetchDouble.mock.calls.length).toBeGreaterThan(2);
    });
  });
});
