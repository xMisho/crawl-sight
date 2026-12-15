import type { AuditReport } from '../../api/reports';

export function comparableUrl(value: string) {
  try {
    const url = new URL(value);
    url.hash = '';
    return url.href;
  } catch {
    return value;
  }
}

export function coverageWarnings(before: AuditReport, after: AuditReport) {
  const warnings: string[] = [];
  if (!before.configuration || !after.configuration) {
    warnings.push('At least one audit did not record its crawl configuration.');
  } else if (before.configuration.maxPages !== after.configuration.maxPages
      || before.configuration.maxDiscoveredUrls !== after.configuration.maxDiscoveredUrls
      || before.configuration.maxPendingUrls !== after.configuration.maxPendingUrls) {
    warnings.push('The audits used different crawl budgets.');
  }
  const earlier = new Map(before.coverage.urls.map(entry => [comparableUrl(entry.url), entry.state]));
  const later = new Map(after.coverage.urls.map(entry => [comparableUrl(entry.url), entry.state]));
  if (earlier.size !== later.size || [...earlier].some(([url, state]) => later.get(url) !== state)
      || before.coverage.discoveredUrls !== after.coverage.discoveredUrls) {
    warnings.push('The audits observed different URLs or coverage states.');
  }
  if ([before, after].some(report => report.coverage.discoveryTruncated || report.coverage.queueTruncated || report.coverage.robotsError)) {
    warnings.push('At least one audit recorded truncated discovery or a robots.txt error.');
  }
  return warnings;
}
