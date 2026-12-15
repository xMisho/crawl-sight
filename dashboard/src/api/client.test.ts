import { afterEach, expect, it, vi } from 'vitest';
import { postJson } from './client';

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it('releases a stalled submission and warns that the server may have accepted it', async () => {
  const deadline = new AbortController();
  vi.spyOn(AbortSignal, 'timeout').mockReturnValue(deadline.signal);
  vi.stubGlobal('fetch', (_path: string, options: RequestInit) => new Promise((_resolve, reject) => {
    options.signal?.addEventListener('abort', () => reject(options.signal?.reason), { once: true });
  }));
  const pending = postJson('/jobs', { url: 'https://example.test/' });
  deadline.abort(new DOMException('Exceeded deadline', 'TimeoutError'));
  await expect(pending).rejects.toMatchObject({ code: 'REQUEST_TIMEOUT', message: expect.stringContaining('may have accepted') });
});

it('accepts an empty successful response', async () => {
  vi.stubGlobal('fetch', async () => new Response(null, { status: 204 }));
  await expect(postJson('/jobs/example/cancel')).resolves.toBeUndefined();
});
