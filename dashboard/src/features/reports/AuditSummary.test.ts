import { expect, it } from 'vitest';
import type { AuditReport } from '../../api/reports';
import { summarizeFindings } from './AuditSummary';

const source = 'https://example.test/';
const audit: AuditReport = {
  schemaVersion: 1,
  startUrl: source,
  coverage: {
    discoveryTruncated: true,
    queueTruncated: false,
    discoveredUrls: 4,
    urls: [
      { url: source, state: 'FETCHED', statusCode: 200, html: { metaRobots: [], xRobotsTags: [] } },
      { url: source + 'x', state: 'FETCHED', statusCode: 200 },
      { url: source + 'y', state: 'UNVISITED' },
    ],
  },
  findings: [
    { key: { rule: 'BROKEN_INTERNAL_LINK', source, target: source + 'missing' }, message: '' },
    {
      key: { rule: 'DUPLICATE_PAGE_TITLE', source },
      message: '',
      evidence: { urls: [source, source + 'x', source] },
    },
  ],
};

it('deduplicates grouped URLs without counting link targets as additional affected pages', () => {
  const summary = summarizeFindings(audit);
  expect(summary.urls).toBe(2);
  expect(summary.severity.UNKNOWN).toBe(2);
  expect(summary.incomplete).toBe(false);
});

it('shows missing indexability evidence separately and never extrapolates to undisclosed URLs', () => {
  const result = summarizeFindings(audit);
  expect(result.states).toEqual([
    ['Eligible', 1],
    ['Unknown', 1],
    ['Unvisited', 1],
  ]);
  expect(summarizeFindings({ ...audit, findings: [] }).urls).toBe(0);
});
