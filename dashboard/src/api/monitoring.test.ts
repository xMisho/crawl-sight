import { QueryClient } from '@tanstack/react-query';
import { afterEach, expect, it, vi } from 'vitest';
import { notificationsQuery, regressionQuery, unreadQuery } from './monitoring';

afterEach(() => vi.unstubAllGlobals());

it('rejects malformed monitoring payloads', async () => {
  vi.stubGlobal('fetch', async () => Response.json({ unreadCount: -1 }));
  const cache = new QueryClient();
  await expect(cache.fetchQuery(unreadQuery)).rejects.toMatchObject({ code: 'INVALID_MONITORING_RESPONSE' });

  vi.stubGlobal('fetch', async () =>
    Response.json({ items: [{ type: 'UNKNOWN' }], page: 0, size: 10, hasMore: false }),
  );
  await expect(cache.fetchQuery(notificationsQuery(new URLSearchParams()))).rejects.toMatchObject({
    code: 'INVALID_MONITORING_RESPONSE',
  });
});

it('preserves a missing regression as an actionable HTTP 404', async () => {
  vi.stubGlobal('fetch', async () =>
    Response.json(
      { code: 'REGRESSION_NOT_FOUND', message: 'No regression analysis exists for that audit.' },
      { status: 404 },
    ),
  );
  await expect(new QueryClient().fetchQuery(regressionQuery('missing'))).rejects.toMatchObject({
    status: 404,
    code: 'REGRESSION_NOT_FOUND',
  });
});
