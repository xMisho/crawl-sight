import { afterEach, describe, expect, it, vi } from 'vitest';
import { fetchStatus } from './status';

const status = { service: 'CrawlSight', status: 'ok', apiVersion: 1 };

afterEach(() => vi.unstubAllGlobals());

describe('fetchStatus', () => {
  it.each(['memory', 'postgresql'] as const)(
    'reads %s capabilities from a same-origin request',
    async (storageMode) => {
      const capabilities = { storageMode, historicalAudits: storageMode === 'postgresql' };
      const fetch = vi.fn(async () => Response.json({ ...status, capabilities }));
      vi.stubGlobal('fetch', fetch);
      const signal = new AbortController().signal;

      await expect(fetchStatus(signal)).resolves.toEqual({ ...status, capabilities });
      expect(fetch).toHaveBeenCalledWith('/api/v1/status', {
        signal: expect.any(AbortSignal),
        headers: { Accept: 'application/json' },
      });
    },
  );

  it('keeps capabilities unknown for older servers', async () => {
    vi.stubGlobal('fetch', async () => Response.json(status));
    await expect(fetchStatus()).resolves.toEqual(status);
  });

  it('decodes API errors and rejects invalid success payloads', async () => {
    const fetch = vi
      .fn()
      .mockResolvedValueOnce(Response.json({ code: 'UNAVAILABLE', message: 'Try again' }, { status: 503 }))
      .mockResolvedValueOnce(Response.json({ apiVersion: '1' }));
    vi.stubGlobal('fetch', fetch);

    await expect(fetchStatus()).rejects.toMatchObject({
      status: 503,
      code: 'UNAVAILABLE',
      message: 'Try again',
    });
    await expect(fetchStatus()).rejects.toMatchObject({ code: 'INVALID_RESPONSE' });
  });
});
