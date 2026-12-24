import { expect, it } from 'vitest';
import type { AuditReport, CoverageEntry } from '../../api/reports';
import { coverageWarnings } from './coverage';

function report(url: string, state: CoverageEntry['state'] = 'FETCHED'): AuditReport {
  return {
    schemaVersion: 1,
    startUrl: 'https://example.test/',
    findings: [],
    configuration: { maxPages: 20, maxDiscoveredUrls: 100, maxPendingUrls: 80, delayMillis: 1000 },
    coverage: { discoveredUrls: 1, discoveryTruncated: false, queueTruncated: false, urls: [{ url, state }] },
  };
}

it('accepts equivalent coverage and detects differing URL sets even with equal totals', () => {
  const before = report('https://example.test/one');
  expect(coverageWarnings(before, report('https://example.test/one#heading'))).toEqual([]);
  expect(coverageWarnings(before, report('https://example.test/two'))).toContain(
    'The audits observed different URLs or coverage states.',
  );
  expect(coverageWarnings(before, report('https://example.test/one', 'UNVISITED'))).toHaveLength(1);
});

it('warns when budgets differ, configuration is unknown, or discovery is limited', () => {
  const before = report('https://example.test/');
  const after = report('https://example.test/');
  after.configuration!.maxPages = 5;
  after.coverage.queueTruncated = true;
  expect(coverageWarnings(before, after)).toHaveLength(2);
  after.configuration = null;
  expect(coverageWarnings(before, after)).toContain(
    'At least one audit did not record its crawl configuration.',
  );
});
