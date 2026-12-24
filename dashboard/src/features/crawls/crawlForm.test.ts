import { expect, it } from 'vitest';
import { validateCrawl } from './crawlForm';

const values = { url: ' https://example.test/ ', maxPages: '50', delayMillis: '100' };

it('normalizes whitespace and accepts the configured boundaries', () => {
  expect(validateCrawl(values)).toEqual({
    request: { url: 'https://example.test/', maxPages: 50, delayMillis: 100 },
  });
});

it.each(['example.test', 'https:example.test', 'ftp://example.test', 'https://a:b@example.test'])(
  'rejects malformed or unsupported URLs (%s)',
  (url) => expect(validateCrawl({ ...values, url }).errors?.url).toBeDefined(),
);

it.each([
  ['0', '99'],
  ['1001', '10001'],
  ['3.5', '1e3'],
  ['', ''],
])('rejects invalid crawl limits', (maxPages, delayMillis) => {
  expect(validateCrawl({ ...values, maxPages, delayMillis }).errors).toMatchObject({
    maxPages: expect.any(String),
    delayMillis: expect.any(String),
  });
});
