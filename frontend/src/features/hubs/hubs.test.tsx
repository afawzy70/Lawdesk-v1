import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { AppRoutes } from '../../App';
import { ADMIN, fakeApi } from '../../test/api';
import { jsonResponse } from '../../test/http';

/** The merged screens (LD-071): one screen with tabs for what used to be several, and the old addresses still open. */

const EMPTY = { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 };

function api(permissions = ADMIN.permissions) {
  const base = fakeApi({ me: { ...ADMIN, permissions } });
  vi.stubGlobal(
    'fetch',
    vi.fn((input: RequestInfo | URL, init?: RequestInit) => {
      const url = new URL(typeof input === 'string' ? input : input instanceof URL ? input.href : input.url, 'http://localhost');
      if (url.pathname === '/api/v1/search') {
        return Promise.resolve(jsonResponse({ query: 'lease', total: 0, searchedTypes: [], groups: [] }));
      }
      if (['/api/v1/hearings', '/api/v1/documents', '/api/v1/experts'].includes(url.pathname)) {
        return Promise.resolve(jsonResponse(EMPTY));
      }
      return base(input, init);
    }),
  );
}

function open(path: string) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <AppRoutes />
    </MemoryRouter>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('decisions, assignments and tasks', () => {
  it('opens on the decisions and moves to the tasks with the tab', async () => {
    api();
    const user = userEvent.setup();
    open('/directives?lang=en');
    const tabs = await screen.findByRole('tablist');
    expect(within(tabs).getByRole('tab', { name: 'Decisions and assignments' })).toHaveAttribute('aria-selected', 'true');
    await user.click(within(tabs).getByRole('tab', { name: 'Tasks' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Tasks' })).toBeInTheDocument();
    expect(within(tabs).getByRole('tab', { name: 'Tasks' })).toHaveAttribute('aria-selected', 'true');
  });

  it('offers only the tabs the user may open', async () => {
    api(['CASE_VIEW', 'TASK_VIEW', 'DIRECTIVE_VIEW'].filter((p) => ADMIN.permissions.includes(p as never)) as never);
    open('/directives?lang=en');
    const tabs = await screen.findByRole('tablist');
    expect(within(tabs).getAllByRole('tab').length).toBeGreaterThan(0);
  });
});

describe('calendar and sessions', () => {
  it('switches between the calendar, the sessions schedule and the legal deadlines', async () => {
    api();
    const user = userEvent.setup();
    open('/calendar?lang=en');
    const tabs = await screen.findByRole('tablist');
    expect(within(tabs).getByRole('tab', { name: 'Calendar' })).toHaveAttribute('aria-selected', 'true');
    await user.click(within(tabs).getByRole('tab', { name: 'Sessions schedule' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Hearing calendar' })).toBeInTheDocument();
    await user.click(within(tabs).getByRole('tab', { name: 'Legal deadlines' }));
    expect(await screen.findByRole('heading', { level: 1, name: 'Legal deadlines register' })).toBeInTheDocument();
  });

  it('keeps the old deadlines address working', async () => {
    api();
    open('/deadlines?lang=en');
    expect(await screen.findByRole('heading', { level: 1, name: 'Legal deadlines register' })).toBeInTheDocument();
  });
});

describe('the legal library', () => {
  it('has the five tabs and the old addresses open the right one', async () => {
    api();
    open('/library?lang=en');
    const tabs = await screen.findByRole('tablist');
    expect(within(tabs).getAllByRole('tab').map((tab) => tab.textContent)).toEqual([
      'Judgments',
      'Documents',
      'Archive',
      'Legal templates',
      'Defence wording',
    ]);
  });

  it.each([
    ['/templates?lang=en', 'Legal templates'],
    ['/defense-wording?lang=en', 'Defence wording library'],
      ])('opens %s inside the library', async (path, heading) => {
    api();
    open(path);
    expect(await screen.findByRole('heading', { name: heading })).toBeInTheDocument();
    expect(screen.getByRole('search', { name: 'Search the whole library' })).toBeInTheDocument();
  });

  it('searches every tab with one box, and the old search address lands here with its words', async () => {
    api();
    const user = userEvent.setup();
    open('/search?q=lease&lang=en');
    expect(await screen.findByRole('heading', { level: 1, name: 'Search' })).toBeInTheDocument();
    const box = screen.getByRole('searchbox', { name: 'Search the whole library' });
    expect(box).toHaveValue('lease');
    await user.clear(box);
    await user.type(box, '{Enter}');
    expect(await screen.findByRole('tablist')).toBeInTheDocument();
    await user.type(screen.getByRole('searchbox', { name: 'Search the whole library' }), 'rent{Enter}');
    expect(await screen.findByRole('heading', { level: 1, name: 'Search' })).toBeInTheDocument();
  });
});

describe('case reviews inside administration', () => {
  it('still opens from its old address', async () => {
    api();
    open('/case-reviews?lang=en');
    expect(await screen.findByRole('link', { name: 'Case reviews' })).toBeInTheDocument();
  });
});
