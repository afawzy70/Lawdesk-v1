import type { ReactElement } from 'react';
import { Route } from 'react-router';
import { ComplaintPage } from './ComplaintPage';
import { ComplaintsPage } from './ComplaintsPage';

/** The routes of the prosecution complaints (LD-064). Call it, do not render it. */
export function complaintRoutes(): ReactElement[] {
  return [
    <Route key="complaints" path="/complaints" element={<ComplaintsPage />} />,
    <Route key="complaint" path="/complaints/:id" element={<ComplaintPage />} />,
  ];
}
