import type { ReactElement } from 'react';
import { Route } from 'react-router';
import { ToHub } from '../hubs/hubs';
import { ArchiveSettingsPage } from './ArchiveSettingsPage';
import { ResponsivenessPage } from './ResponsivenessPage';

export const JUDGMENTS_PATH = '/judgments';
export const ARCHIVE_SETTINGS_PATH = '/admin/archive';
export const WORDING_PATH = '/defense-wording';
export const RESPONSIVENESS_PATH = '/info-requests/report';

/** The routes that close the gaps of the requirements matrix. Call it, do not render it. */
export function gapRoutes(): ReactElement[] {
  return [
    <Route key="judgments" path={JUDGMENTS_PATH} element={<ToHub to="/library" tab="judgments" />} />,
    <Route key="archive-settings" path={ARCHIVE_SETTINGS_PATH} element={<ArchiveSettingsPage />} />,
    <Route key="wording" path={WORDING_PATH} element={<ToHub to="/library" tab="wording" />} />,
    <Route key="responsiveness" path={RESPONSIVENESS_PATH} element={<ResponsivenessPage />} />,
  ];
}
