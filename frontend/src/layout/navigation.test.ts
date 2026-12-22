import { describe, expect, it } from 'vitest';
import type { Permission } from '../api/permissions';
import { DASHBOARD, NAV_ITEMS, type NavItem, visibleNav } from './navigation';

/** architecture/CONTRACTS.md §6: ready areas need their permission; planned areas keep the "coming later" page. */
describe('visibleNav', () => {
  const paths = (granted: Permission[]) => visibleNav(new Set(granted)).map((item) => item.path);

  it('always shows the dashboard and every planned area', () => {
    const planned = NAV_ITEMS.filter((item) => item.status === 'planned').map((item) => item.path);

    expect(paths([])).toEqual(['/', ...planned]);
  });

  it('declares a permission for every area except the dashboard', () => {
    for (const item of NAV_ITEMS.filter((nav) => nav.path !== '/')) {
      expect(item.requires ?? item.requiresAny, item.path).toBeDefined();
    }
  });

  it('shows the administration area to someone who may only review cases', () => {
    const admin = NAV_ITEMS.filter((nav) => nav.path === '/admin');
    expect(visibleNav(new Set(['CASE_REVIEW']), admin)).toHaveLength(1);
    expect(visibleNav(new Set(['USER_VIEW']), admin)).toHaveLength(1);
    expect(visibleNav(new Set(['CASE_VIEW']), admin)).toHaveLength(0);
  });

  it('hides a ready area from users without its permission and shows it to users with it', () => {
    const ready: NavItem = { path: '/ready', label: 'nav.cases', requires: 'CASE_VIEW', status: 'ready' };
    const items: NavItem[] = [DASHBOARD, ready];

    expect(visibleNav(new Set(), items).map((item) => item.path)).toEqual(['/']);
    expect(visibleNav(new Set<Permission>(['CASE_VIEW']), items).map((item) => item.path)).toEqual(['/', '/ready']);
  });

  // architecture/CONTRACTS.md §8: each Phase 5 and 6 area is opened by its own permission.
  it('guards the legal operations and reporting areas with their own permissions', () => {
    const area = (path: string) => NAV_ITEMS.find((item) => item.path === path);

    expect(area('/experts')?.requires).toBe('EXPERT_VIEW');
    expect(area('/reports')?.requires).toBe('REPORT_VIEW');
    // The merged screens open for any of the permissions of the screens they gather.
    expect(area('/calendar')?.requiresAny).toEqual(['CALENDAR_VIEW', 'HEARING_VIEW', 'DEADLINE_VIEW']);
    expect(area('/directives')?.requiresAny).toEqual(['CASE_VIEW', 'TASK_VIEW']);
    expect(area('/library')?.requiresAny).toContain('DOCUMENT_VIEW');
    for (const gone of ['/hearings', '/tasks', '/documents', '/deadlines', '/judgments', '/archive', '/templates', '/defense-wording', '/assistant', '/case-reviews']) {
      expect(area(gone)).toBeUndefined();
    }
  });
});
