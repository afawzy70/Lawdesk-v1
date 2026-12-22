import type { ReactElement } from 'react';
import { Route } from 'react-router';
import { DirectivesHub, SearchRedirect, ToHub } from '../hubs/hubs';

export const SEARCH_PATH = '/search';
export const DIRECTIVES_PATH = '/directives';
export const TEMPLATES_PATH = '/templates';

/** The routes of WP9 (LD-057): unified search, the directives register and the template library. Call it, do not render it. */
export function wp9Routes(): ReactElement[] {
  return [
    <Route key="search" path={SEARCH_PATH} element={<SearchRedirect />} />,
    <Route key="directives" path={DIRECTIVES_PATH} element={<DirectivesHub />} />,
    <Route key="templates" path={TEMPLATES_PATH} element={<ToHub to="/library" tab="templates" />} />,
  ];
}
