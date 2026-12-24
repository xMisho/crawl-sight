import { QueryClient } from '@tanstack/react-query';
import { afterEach, expect, it, vi } from 'vitest';
import { comparisonQuery, summaryQuery, websitesQuery } from './history';
import { rulesQuery } from './rules';

afterEach(() => vi.unstubAllGlobals());

it('validates websites, summaries and comparison outcomes at the API boundary', async () => {
  vi.stubGlobal('fetch', async (path: string) => {
    if (path.includes('/compare')) return Response.json({ changes: [{ status: 'ASSUMED_FIXED' }] });
    if (path.endsWith('/summary')) return Response.json({ findings: -1 });
    return Response.json({
      items: [{ id: 'site', initialOrigin: 'https://example.test' }],
      page: 0,
      size: 10,
      hasMore: false,
    });
  });
  const query = new QueryClient();
  await expect(query.fetchQuery(websitesQuery(0))).resolves.toMatchObject({ items: [{ id: 'site' }] });
  await expect(query.fetchQuery(summaryQuery('websites', 'site'))).rejects.toMatchObject({
    code: 'INVALID_HISTORY',
  });
  await expect(query.fetchQuery(comparisonQuery('a', 'b'))).rejects.toMatchObject({
    code: 'INVALID_HISTORY',
  });
});

it('accepts registered rule descriptors and rejects malformed catalogue entries', async () => {
  const good = [{ id: 'MISSING_H1', category: 'ON_PAGE' }];
  vi.stubGlobal(
    'fetch',
    vi
      .fn()
      .mockResolvedValueOnce(Response.json(good))
      .mockResolvedValueOnce(Response.json([{ id: '', category: 42 }])),
  );
  await expect(new QueryClient().fetchQuery(rulesQuery)).resolves.toEqual(good);
  await expect(new QueryClient().fetchQuery(rulesQuery)).rejects.toMatchObject({ code: 'INVALID_RULES' });
});
