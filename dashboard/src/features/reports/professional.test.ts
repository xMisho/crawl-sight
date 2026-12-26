import { expect, it } from 'vitest';
import type { AuditReport } from '../../api/reports';
import type { Issue } from './actionPlan';
import { buildProfessionalReport, topic } from './professional';
import registry from './recommendations.json';

const source = 'https://example.org/';
const audit: AuditReport = {
  schemaVersion: 1,
  startUrl: source,
  findings: [],
  coverage: {
    discoveryTruncated: true,
    queueTruncated: true,
    discoveredUrls: 9,
    urls: [
      { url: source, state: 'FETCHED', statusCode: 200, html: {} },
      { url: source + 'x', state: 'FETCHED', statusCode: 200, html: { metaRobots: ['noindex'] } },
      { url: source + 'r', state: 'FETCHED', statusCode: 302 },
      { url: source + 'e', state: 'FETCHED', statusCode: 404 },
      { url: source + 's', state: 'FETCHED', statusCode: 503 },
      { url: source + 'u', state: 'FETCHED', statusCode: 200 },
      { url: source + 'b', state: 'SKIPPED_ROBOTS' },
      { url: source + 'f', state: 'FETCH_ERROR' },
      { url: source + 'p', state: 'UNVISITED' },
    ],
  },
};

it('separates response and coverage states without implying missing observations are healthy', () => {
  const data = buildProfessionalReport(audit, { issues: [], limitations: [] });
  expect(data.unknownReasons).toEqual({
    'No HTML evidence recorded': 1,
    'Incomplete meta and header directives': 1,
  });
  expect(data.fetched).toBe(6);
  expect(data.health).toEqual({
    eligible: 0,
    noindex: 1,
    redirects: 1,
    clientErrors: 1,
    serverErrors: 1,
    unknown: 2,
    blocked: 1,
    failed: 1,
    unvisited: 1,
  });
  expect(data.notes.join(' ')).toMatch(/discovery was truncated.*queue was truncated.*Sitemap evidence/);
  expect(data.actions).toEqual([]);
});

it('keeps action plan ordering, verification and distinct grouped URLs in the serializable model', () => {
  const issue: Issue = {
    rule: 'HREFLANG_RECIPROCITY',
    priority: 'P4',
    baseline: 'P2',
    findingCount: 1,
    unverifiedCount: 1,
    sampleIndex: 0,
    sampleMessage: 'target not verified',
    groupedUrls: false,
    limitations: [],
    rationale: 'Unverified',
    affectedCount: 1,
    population: 'pages',
    severities: ['INFO'],
  };
  const data = buildProfessionalReport(
    {
      ...audit,
      findings: [
        { key: { rule: issue.rule, source }, message: issue.sampleMessage },
        {
          key: { rule: 'DUPLICATE_PAGE_TITLE', source },
          message: 'Duplicate',
          evidence: { urls: [source, source, source + 'x'] },
        },
      ],
    },
    {
      issues: [
        issue,
        {
          ...issue,
          rule: 'DUPLICATE_PAGE_TITLE',
          priority: 'P3',
          sampleIndex: 1,
          unverifiedCount: 0,
          groupedUrls: true,
          affectedCount: 2,
        },
      ],
      limitations: [],
    },
  );
  expect(data.actions[0].urls).toEqual([source, source + 'x']);
  expect(data.unverified).toBe(1);
  expect(data.actions[1].example?.mode).toBe('verify');
  expect(data.priorities.map((p) => p.count)).toEqual([0, 0, 1, 1]);
  expect(JSON.parse(JSON.stringify(data)).sections).toEqual([
    { name: 'Metadata and content', indexes: [0] },
    { name: 'International SEO', indexes: [1] },
  ]);
});

it('routes overlapping rule names to the relevant analysis section', () => {
  expect(new Set(Object.keys(registry).map(topic)).size).toBe(8);
  expect(topic('HREFLANG_CANONICAL_CONFLICT')).toBe('International SEO');
  expect(topic('SITEMAP_URL_CANONICAL_ELSEWHERE')).toBe('XML sitemaps');
  expect(topic('FEW_INCOMING_INTERNAL_LINKS')).toBe('Site architecture');
});

it('reconciles undetermined responses without counting explicit header exclusions', () => {
  const urls: AuditReport['coverage']['urls'] = [
    { url: source, state: 'FETCHED' },
    { url: source + 'other', state: 'FETCHED', statusCode: 304 },
    { url: source + 'header', state: 'FETCHED', statusCode: 200, html: { metaRobots: [] } },
    { url: source + 'meta', state: 'FETCHED', statusCode: 200, html: { xRobotsTags: [] } },
    { url: source + 'excluded', state: 'FETCHED', statusCode: 200, xRobotsTags: ['noindex'] },
  ];
  const data = buildProfessionalReport(
    { ...audit, coverage: { ...audit.coverage, urls, discoveredUrls: urls.length } },
    { issues: [], limitations: [] },
  );
  expect(data.health.noindex).toBe(1);
  expect(data.health.unknown).toBe(4);
  expect(Object.values(data.unknownReasons)).toEqual([1, 1, 1, 1]);
});
