import { describe, expect, it } from 'vitest';
import { serve } from '../pleadings/testSupport';
import { listChangeLog, listChangeRequests, mayRequestChange, supportingDocumentUrl } from './api';

describe('the change request client', () => {
  it('sends the filters it was given and none it was not', async () => {
    const backend = serve({ 'GET /api/v1/change-requests': { items: [], page: 0, size: 25, totalItems: 0, totalPages: 0 } });
    await listChangeRequests({});
    await listChangeRequests({ status: '', page: 2 });
    await listChangeRequests({ status: 'PENDING', caseId: 'c1', mine: true });
    expect(backend.sent.map((s) => s.query)).toEqual(['?page=0', '?page=2', '?status=PENDING&caseId=c1&mine=true&page=0']);
  });

  it('reads the log page and the eligibility, and names the supporting document', async () => {
    const backend = serve({
      'GET /api/v1/change-requests-log': { items: [], totalItems: 0, totalPages: 0 },
      'GET /api/v1/change-requests/eligibility': { mayRequest: true },
    });
    const controller = new AbortController();
    await listChangeLog(1, controller.signal);
    await listChangeLog(0);
    expect(await mayRequestChange('c1', controller.signal)).toEqual({ mayRequest: true });
    expect(await mayRequestChange('c1')).toEqual({ mayRequest: true });
    expect(backend.to('GET', '/api/v1/change-requests-log').map((s) => s.query)).toEqual(['?page=1', '?page=0']);
    expect(supportingDocumentUrl('a b')).toBe('/api/v1/change-requests/a%20b/supporting-document');
  });
});
