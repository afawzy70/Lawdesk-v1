import type { Permission } from '../api/permissions';
import type { MessageKey } from '../i18n/catalog';

/**
 * A primary navigation area (architecture/CONTRACTS.md §6). `ready` areas are real screens, shown only to users
 * holding `requires`; `planned` areas keep the "coming later" page. Hiding an item is a convenience, never the
 * access control: the backend checks every permission.
 */
export interface NavItem {
  path: string;
  label: MessageKey;
  requires?: Permission;
  /** Shown when the user holds any of these (the administration area gathers several permissions). */
  requiresAny?: readonly Permission[];
  status: 'ready' | 'planned';
}

export const DASHBOARD: NavItem = { path: '/', label: 'nav.dashboard', status: 'ready' };

export const PLANNED_AREAS: readonly NavItem[] = [
  { path: '/cases', label: 'nav.cases', requires: 'CASE_VIEW', status: 'ready' },
  { path: '/courts', label: 'nav.courts', requires: 'COURT_VIEW', status: 'ready' },
  { path: '/complaints', label: 'nav.complaints', requires: 'CASE_VIEW', status: 'ready' },
  { path: '/library', label: 'nav.library', requiresAny: ['LIBRARY_VIEW', 'JUDGMENT_VIEW', 'DOCUMENT_VIEW', 'TEMPLATE_MANAGE', 'DEFENSE_VIEW'], status: 'ready' },
  { path: '/experts', label: 'nav.experts', requires: 'EXPERT_VIEW', status: 'ready' },
  { path: '/enforcement', label: 'nav.enforcement', requires: 'ENFORCEMENT_VIEW', status: 'ready' },
  { path: '/directives', label: 'nav.directives', requiresAny: ['CASE_VIEW', 'TASK_VIEW'], status: 'ready' },
  { path: '/info-requests/report', label: 'nav.responsiveness', requires: 'INFO_REQUEST_VIEW', status: 'ready' },
  { path: '/calendar', label: 'nav.calendar', requiresAny: ['CALENDAR_VIEW', 'HEARING_VIEW', 'DEADLINE_VIEW'], status: 'ready' },
  { path: '/reports', label: 'nav.reports', requires: 'REPORT_VIEW', status: 'ready' },
  { path: '/admin', label: 'nav.admin', requiresAny: ['USER_VIEW', 'CASE_REVIEW'], status: 'ready' },
];

export const NAV_ITEMS: readonly NavItem[] = [DASHBOARD, ...PLANNED_AREAS];

export function visibleNav(granted: ReadonlySet<Permission>, items: readonly NavItem[] = NAV_ITEMS): NavItem[] {
  return items.filter(
    (item) =>
      item.status === 'planned' ||
      (item.requiresAny !== undefined ? item.requiresAny.some((p) => granted.has(p)) : item.requires === undefined || granted.has(item.requires)),
  );
}
