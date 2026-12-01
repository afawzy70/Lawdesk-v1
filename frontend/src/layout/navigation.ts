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
  status: 'ready' | 'planned';
}

export const DASHBOARD: NavItem = { path: '/', label: 'nav.dashboard', status: 'ready' };

export const PLANNED_AREAS: readonly NavItem[] = [
  { path: '/cases', label: 'nav.cases', requires: 'CASE_VIEW', status: 'ready' },
  { path: '/case-reviews', label: 'nav.caseReviews', requires: 'CASE_REVIEW', status: 'ready' },
  { path: '/courts', label: 'nav.courts', requires: 'COURT_VIEW', status: 'ready' },
  { path: '/hearings', label: 'nav.hearings', requires: 'HEARING_VIEW', status: 'ready' },
  { path: '/judgments', label: 'nav.judgments', requires: 'JUDGMENT_VIEW', status: 'ready' },
  { path: '/complaints', label: 'nav.complaints', requires: 'CASE_VIEW', status: 'ready' },
  { path: '/library', label: 'nav.library', requires: 'LIBRARY_VIEW', status: 'ready' },
  { path: '/experts', label: 'nav.experts', requires: 'EXPERT_VIEW', status: 'ready' },
  { path: '/documents', label: 'nav.documents', requires: 'DOCUMENT_VIEW', status: 'ready' },
  { path: '/deadlines', label: 'nav.deadlines', requires: 'DEADLINE_VIEW', status: 'ready' },
  { path: '/archive', label: 'nav.archive', requires: 'DOCUMENT_VIEW', status: 'ready' },
  { path: '/enforcement', label: 'nav.enforcement', requires: 'ENFORCEMENT_VIEW', status: 'ready' },
  { path: '/tasks', label: 'nav.tasks', requires: 'TASK_VIEW', status: 'ready' },
  { path: '/directives', label: 'nav.directives', requires: 'CASE_VIEW', status: 'ready' },
  { path: '/templates', label: 'nav.templates', requires: 'TEMPLATE_MANAGE', status: 'ready' },
  { path: '/defense-wording', label: 'nav.wording', requires: 'DEFENSE_VIEW', status: 'ready' },
  { path: '/info-requests/report', label: 'nav.responsiveness', requires: 'INFO_REQUEST_VIEW', status: 'ready' },
  { path: '/calendar', label: 'nav.calendar', requires: 'CALENDAR_VIEW', status: 'ready' },
  { path: '/assistant', label: 'nav.assistant', requires: 'ASSISTANT_USE', status: 'ready' },
  { path: '/reports', label: 'nav.reports', requires: 'REPORT_VIEW', status: 'ready' },
  { path: '/admin', label: 'nav.admin', requires: 'USER_VIEW', status: 'ready' },
];

export const NAV_ITEMS: readonly NavItem[] = [DASHBOARD, ...PLANNED_AREAS];

export function visibleNav(granted: ReadonlySet<Permission>, items: readonly NavItem[] = NAV_ITEMS): NavItem[] {
  return items.filter(
    (item) => item.status === 'planned' || item.requires === undefined || granted.has(item.requires),
  );
}
