import { describe, expect, it, vi } from 'vitest';
import { jsonResponse } from '../../test/http';
import { caseQuery, createCase, getCase, searchCases, updateCase } from './api';

function stubFetch(body: unknown = {}, status = 200) {
  const fetchMock = vi.fn().mockResolvedValue(jsonResponse(body, status));
  vi.stubGlobal('fetch', fetchMock);
  return fetchMock;
}

function call(fetchMock: ReturnType<typeof vi.fn>) {
  const [url, init] = fetchMock.mock.calls[0] as [string, RequestInit];
  return { url, init, body: typeof init.body === 'string' ? (JSON.parse(init.body) as unknown) : null };
}

describe('caseQuery', () => {
  it('sends only the filters that are set, and page only after the first', () => {
    expect(caseQuery({})).toBe('');
    expect(caseQuery({ q: '  ', page: 0 })).toBe('');
    expect(caseQuery({ q: ' nile ', status: 'OPEN', caseType: 'CIVIL', page: 2 })).toBe(
      '?q=nile&status=OPEN&caseType=CIVIL&page=2',
    );
    expect(caseQuery({ q: '100% & co' })).toBe('?q=100%25+%26+co');
  });
});

describe('case API calls', () => {
  it('searches the case list with the query string', async () => {
    const page = { items: [], page: 0, size: 20, totalItems: 0, totalPages: 0 };
    const fetchMock = stubFetch(page);

    await expect(searchCases({ q: 'delta' })).resolves.toEqual(page);

    expect(call(fetchMock).url).toBe('/api/v1/cases?q=delta');
    expect(call(fetchMock).init.method).toBe('GET');
  });

  it('reads one case by id, escaping the path segment', async () => {
    const fetchMock = stubFetch({ id: 'a/b' });

    await getCase('a/b');

    expect(call(fetchMock).url).toBe('/api/v1/cases/a%2Fb');
  });

  it('creates a case, sending empty choices as null so the server reports them as required', async () => {
    const fetchMock = stubFetch({ id: '1' }, 201);

    await createCase({ referenceNo: '', title: 'T', caseType: '', subject: '', openedOn: '' });

    const { url, init, body } = call(fetchMock);
    expect(url).toBe('/api/v1/cases');
    expect(init.method).toBe('POST');
    expect(body).toEqual({ referenceNo: null, title: 'T', caseType: null, subject: null, openedOn: null });
  });

  it('updates a case with the version it was read at', async () => {
    const fetchMock = stubFetch({ id: '1' });

    await updateCase('1', { title: 'T', caseType: 'LABOR', subject: 'S', openedOn: '2026-01-05' }, 3);

    const { url, init, body } = call(fetchMock);
    expect(url).toBe('/api/v1/cases/1');
    expect(init.method).toBe('PUT');
    expect(body).toEqual({ title: 'T', caseType: 'LABOR', subject: 'S', openedOn: '2026-01-05', version: 3 });
  });
});

describe('the readers pass an abort signal on when they are given one (LD-073 coverage)', () => {
  it('sends the signal with every read, and nothing extra without it', async () => {
    const api = await import('./api');
    const signal = new AbortController().signal;
    const readers: [string, (s?: AbortSignal) => Promise<unknown>][] = [
      ['parties', (s) => api.getCaseParties('c1', s)],
      ['former', (s) => api.getFormerParties('c1', s)],
      ['involvements', (s) => api.listInvolvements('c1', s)],
      ['counsel', (s) => api.listCounsel('c1', s)],
      ['party cases', (s) => api.listPartyCases('p1', s)],
      ['litigation reference', (s) => api.getLitigationReference(s)],
      ['litigation history', (s) => api.getLitigationHistory('c1', s)],
    ];
    for (const [, read] of readers) {
      const withSignal = stubFetch([]);
      await read(signal);
      expect(call(withSignal).init.signal).toBeDefined();
      const without = stubFetch([]);
      await read();
      expect(without).toHaveBeenCalledTimes(1);
    }
  });
});

describe('registerCase, changeStatus and assignCase turn empty choices into nulls (LD-073 coverage)', () => {
  it('sends an empty case type, position, impact and circuit as nothing, and a filled one as it is', async () => {
    const api = await import('./api');
    const blank = {
      automatedNo: '', title: 'T', caseType: '', subject: '', openedOn: '', courtId: '', courtCaseNumber: '', courtCaseYear: '',
      filingDate: '', authorityPosition: '', parties: [], primaryMemberId: 'm1', alternateMemberId: '', financialImpact: '',
      financialAmount: '', details: api.EMPTY_DETAILS,
    } as unknown as Parameters<typeof api.registerCase>[0];
    const first = stubFetch({});
    await api.registerCase(blank);
    const empty = call(first).body as Record<string, unknown>;
    expect(empty.caseType).toBeNull();
    expect(empty.authorityPosition).toBeNull();
    expect(empty.financialImpact).toBeNull();
    const second = stubFetch({});
    await api.registerCase({ ...blank, caseType: 'CIVIL', authorityPosition: 'PLAINTIFF', financialImpact: 'NO', courtCaseYear: '2026',
      circuitId: 'c9', confirmDistinct: true, distinctNote: ' other ' } as never);
    const filled = call(second).body as Record<string, unknown>;
    expect(filled.caseType).toBe('CIVIL');
    expect(filled.authorityPosition).toBe('PLAINTIFF');
    expect(JSON.stringify(filled)).toContain('"circuitId":"c9"');
    expect(JSON.stringify(filled)).toContain('"confirmDistinct":true');
    const third = stubFetch({});
    await api.changeStatus('c1', '', ' ', 3, true);
    expect(call(third).body).toEqual({ status: null, reason: null, version: 3, acknowledgeOpenItems: true });
    const fourth = stubFetch({});
    await api.assignCase('c1', 'm1', '', 2);
    expect((call(fourth).body as { alternateMemberId: unknown }).alternateMemberId).toBeNull();
    const fifth = stubFetch({});
    await api.assignCase('c1', 'm1', 'm2', 2);
    expect((call(fifth).body as { alternateMemberId: unknown }).alternateMemberId).toBe('m2');
  });
});
