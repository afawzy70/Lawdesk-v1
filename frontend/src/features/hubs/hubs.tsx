import { Navigate, useLocation, useSearchParams } from 'react-router';
import { useI18n } from '../../i18n/I18nContext';
import { ScreenTabs } from '../../layout/ScreenTabs';
import { usePageTitle } from '../../i18n/usePageTitle';
import { ArchiveSearchPage } from '../archive/ArchiveSearchPage';
import { CalendarPage } from '../calendar/CalendarPage';
import { DeadlinesPage } from '../deadlines/DeadlinesPage';
import { DefenseWordingPage } from '../gaps/DefenseWordingPage';
import { JudgmentsPage } from '../gaps/JudgmentsPage';
import { LibraryPage } from '../library/LibraryPage';
import { DocumentsPage } from '../operations/documents/DocumentsPage';
import { HearingsPage } from '../operations/hearings/HearingsPage';
import { TasksPage } from '../operations/tasks/TasksPage';
import { DirectivesPage } from '../wp9/DirectivesPage';
import { SearchPage } from '../wp9/SearchPage';
import { TemplatesPage } from '../wp9/TemplatesPage';

/** «القرارات والتكليفات والمهام»: the directives register and the tasks, followed from one place. */
export function DirectivesHub() {
  const { t } = useI18n();
  usePageTitle(t('hub.directives.title'));
  return (
    <ScreenTabs
      label="hub.directives.title"
      tabs={[
        { key: 'directives', label: 'hub.directives.directives', requiresAny: ['CASE_VIEW'], content: <DirectivesPage /> },
        { key: 'tasks', label: 'hub.directives.tasks', requiresAny: ['TASK_VIEW'], content: <TasksPage /> },
      ]}
    />
  );
}

/** «التقويم والجلسات»: the calendar, the sessions schedule and the legal deadlines. */
export function CalendarHub() {
  const { t } = useI18n();
  usePageTitle(t('hub.calendar.title'));
  return (
    <ScreenTabs
      label="hub.calendar.title"
      tabs={[
        { key: 'calendar', label: 'hub.calendar.calendar', requiresAny: ['CALENDAR_VIEW'], content: <CalendarPage /> },
        { key: 'sessions', label: 'hub.calendar.sessions', requiresAny: ['HEARING_VIEW'], content: <HearingsPage /> },
        { key: 'deadlines', label: 'hub.calendar.deadlines', requiresAny: ['DEADLINE_VIEW'], content: <DeadlinesPage /> },
      ]}
    />
  );
}

/** «المكتبة القانونية»: judgments, documents, the archive, legal templates and defence wording, with one search over all. */
export function LegalLibraryHub() {
  const { t } = useI18n();
  usePageTitle(t('hub.library.title'));
  const [params, setParams] = useSearchParams();
  const q = params.get('q')?.trim() ?? '';
  return (
    <>
      <form
        role="search"
        aria-label={t('hub.library.search')}
        onSubmit={(event) => {
          event.preventDefault();
          const typed = new FormData(event.currentTarget).get('q');
          const next = new URLSearchParams(params);
          if (typeof typed === 'string' && typed.trim() !== '') next.set('q', typed.trim());
          else next.delete('q');
          setParams(next, { replace: true });
        }}
      >
        <label>
          {t('hub.library.search')}
          <input name="q" type="search" defaultValue={q} />
        </label>
        <button type="submit">{t('hub.library.searchGo')}</button>
      </form>
      {q !== '' ? (
        <SearchPage />
      ) : (
        <ScreenTabs
          label="hub.library.title"
          tabs={[
            {
              key: 'judgments',
              label: 'hub.library.judgments',
              requiresAny: ['LIBRARY_VIEW', 'JUDGMENT_VIEW'],
              content: (
                <>
                  <JudgmentsPage />
                  <LibraryPage />
                </>
              ),
            },
            { key: 'documents', label: 'hub.library.documents', requiresAny: ['DOCUMENT_VIEW'], content: <DocumentsPage /> },
            { key: 'archive', label: 'hub.library.archive', requiresAny: ['DOCUMENT_VIEW'], content: <ArchiveSearchPage /> },
            { key: 'templates', label: 'hub.library.templates', requiresAny: ['TEMPLATE_MANAGE'], content: <TemplatesPage /> },
            { key: 'wording', label: 'hub.library.wording', requiresAny: ['DEFENSE_VIEW'], content: <DefenseWordingPage /> },
          ]}
        />
      )}
    </>
  );
}

/** An old address of a merged screen opens the merged one on the right tab. */
export function ToHub({ to, tab }: { to: string; tab: string }) {
  return <Navigate to={`${to}?tab=${tab}`} replace />;
}

/** The old search address opens the library with the same query. */
export function SearchRedirect() {
  const { search } = useLocation();
  return <Navigate to={`/library${search}`} replace />;
}
