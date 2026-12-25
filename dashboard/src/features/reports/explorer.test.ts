import { expect, it } from 'vitest';
import { decodeReport } from '../../api/reports';
import { cleanScope } from '../crawls/AdvancedSettings';
import { coverageWarnings } from '../comparison/coverage';
import { indexability, observations } from './explorer';

const url = 'https://example.test/';
const fixture = {
  schemaVersion: 1,
  startUrl: url,
  findings: [],
  configuration: { maxPages: 1000, maxDiscoveredUrls: 10000, maxPendingUrls: 200, delayMillis: 100 },
  coverage: {
    discoveredUrls: 1,
    discoveryTruncated: false,
    queueTruncated: false,
    urls: [
      {
        url,
        state: 'FETCHED',
        statusCode: 200,
        html: { internalLinks: [url + 'next'], contentMetrics: { wordCount: 42 } },
      },
    ],
    filteredUrls: [{ url: url + 'next', reason: 'DEPTH' }],
  },
};

it('preserves overlapping discovery paths, metrics and unknown legacy depth', () => {
  const rows = observations(decodeReport(fixture).report);
  expect(rows).toHaveLength(2);
  expect(rows[0].cells).toMatchObject({ Source: 'Seed', Words: 42, Depth: '—', Indexability: 'Unknown' });
  expect(rows[1].observation.sources).toEqual(new Set(['Link', 'Filtered']));
  expect(rows[1].cells.Indexability).toBe('Unknown');
});

it('distinguishes HTTP errors, redirects, robots and header directives', () => {
  const entry = { url, state: 'FETCHED' as const, statusCode: 200, xRobotsTags: ['googlebot: noindex'] };
  expect(indexability(entry)).toBe('Noindex');
  expect(indexability({ ...entry, statusCode: 301 })).toBe('Redirect');
  expect(indexability({ ...entry, statusCode: 302 })).toBe('Redirect');
  expect(indexability({ ...entry, statusCode: 503 })).toBe('Error');
  expect(indexability({ ...entry, state: 'SKIPPED_ROBOTS' })).toBe('SKIPPED_ROBOTS');
});

it('preserves zero and false settings and trims empty list entries for both forms', () => {
  expect(cleanScope({})).toBeUndefined();
  expect(cleanScope({ maxDepth: 0, sitemaps: { enabled: false, urls: [' ', ' ' + url] } })).toEqual({
    maxDepth: 0,
    sitemaps: { enabled: false, urls: [url] },
  });
});

it('warns on incompatible scope even with identical observed URLs', () => {
  const scoped = (scope: object) =>
    decodeReport({ ...fixture, configuration: { ...fixture.configuration, scope } }).report;
  const before = scoped({ maxDepth: 4, architectureDepthThreshold: 2 });
  expect(coverageWarnings(before, scoped({ architectureDepthThreshold: 2, maxDepth: 4 }))).toEqual([]);
  expect(coverageWarnings(before, scoped({ maxDepth: 3 }))).toHaveLength(1);
});

it('uses generic and Googlebot restrictions without applying unrelated crawler scopes', () => {
  const entry = {
    url,
    state: 'FETCHED' as const,
    statusCode: 200,
    html: { internalLinks: [], metaRobots: ['index'] },
  };
  expect(indexability({ ...entry, xRobotsTags: ['bingbot: follow, noindex'] })).toBe('Eligible');
  expect(indexability({ ...entry, xRobotsTags: ['bingbot: index, googlebot: none'] })).toBe('Noindex');
  expect(
    indexability({ ...entry, html: { ...entry.html, metaRobots: ['googlebot: follow, NOINDEX'] } }),
  ).toBe('Noindex');
});

it('distinguishes absent directive evidence from explicit restrictions', () => {
  const row = fixture.coverage.urls[0];
  expect(indexability({ ...row, state: 'FETCHED' })).toBe('Unknown');
  expect(indexability({ url, state: 'FETCHED', statusCode: 200, xRobotsTags: ['noindex'] })).toBe('Noindex');
});

it('joins Unicode and escaped links to the fetched URL without changing evidence or path boundaries', () => {
  const target = url + 'caf%C3%A9';
  const links = ['café', 'caf%c3%a9', 'caf%C3%A9', 'café/', 'café//x', 'café/x', 'café%2Fx', 'café?id=1'].map(
    (path) => url + path,
  );
  const report = decodeReport({
    ...fixture,
    coverage: {
      ...fixture.coverage,
      filteredUrls: [{ url: url + 'café', reason: 'DEPTH' }],
      urls: [
        { url, state: 'FETCHED', statusCode: 200, html: { internalLinks: links } },
        { url: target, state: 'FETCHED', statusCode: 404 },
        { url: url + 'café', state: 'UNVISITED' },
      ],
    },
  }).report;
  const rows = observations(report);
  expect(rows).toHaveLength(7);
  expect(rows[1].cells).toMatchObject({ URL: target, Status: 404, Indexability: 'Error' });
  expect(rows[1].observation.sources).toEqual(new Set(['Link', 'Filtered']));
  expect(report.coverage.urls[0].html?.internalLinks).toEqual(links);
});

it('merges host casing and default ports without merging different schemes, ports or path casing', () => {
  const variants = [
    'HTTPS://EXAMPLE.TEST:443/A',
    'https://example.test/A',
    'https://example.test/a',
    'http://EXAMPLE.test:80/A',
    'http://example.test/A',
    'https://example.test:80/A',
  ];
  const report = decodeReport({
    ...fixture,
    coverage: {
      ...fixture.coverage,
      filteredUrls: [],
      urls: [{ url, state: 'FETCHED', statusCode: 200, html: { internalLinks: variants } }],
    },
  }).report;
  expect(observations(report)).toHaveLength(5);
});

it('retains disagreeing fetched aliases without selecting a winner in either order', () => {
  const a = {
    url: url + 'café',
    state: 'FETCHED',
    statusCode: 200,
    html: { metaRobots: [], xRobotsTags: [] },
  };
  const b = { url: url + 'caf%C3%A9', state: 'FETCHED', statusCode: 404 };
  for (const urls of [
    [a, b],
    [b, a],
    [a, { ...b, statusCode: 200, html: { metaRobots: ['noindex'] } }],
  ]) {
    const report = decodeReport({
      ...fixture,
      coverage: { ...fixture.coverage, filteredUrls: [], urls },
    }).report;
    const row = observations(report).find((r) => r.cells.URL !== url)!;
    expect(row.cells).toMatchObject({ Status: 'Conflicting responses', Indexability: 'Unknown' });
    expect(row.observation.coverage).toBeUndefined();
    expect(row.observation.conflicts).toEqual(urls);
  }
});

it('does not flag matching responses with reordered fields as a conflict', () => {
  const urls = [
    { url, state: 'FETCHED', statusCode: 200, html: { title: 'Home', metaRobots: [] } },
    {
      url: 'https://EXAMPLE.test:443',
      state: 'FETCHED',
      statusCode: 200,
      html: { metaRobots: [], title: 'Home' },
    },
  ];
  const rows = observations(
    decodeReport({ ...fixture, coverage: { ...fixture.coverage, filteredUrls: [], urls } }).report,
  );
  expect(rows).toHaveLength(1);
  expect(rows[0].cells.Status).toBe(200);
});
