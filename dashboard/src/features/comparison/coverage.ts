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
  } else if (
    before.configuration.maxPages !== after.configuration.maxPages ||
    before.configuration.maxDiscoveredUrls !== after.configuration.maxDiscoveredUrls ||
    before.configuration.maxPendingUrls !== after.configuration.maxPendingUrls
  ) {
    warnings.push('The audits used different crawl budgets.');
  }
  if (before.configuration && after.configuration) {
    if (before.configuration.delayMillis !== after.configuration.delayMillis)
      warnings.push('Request delays differ.');
    const scope = (report: AuditReport) =>
      JSON.stringify(report.configuration?.scope ?? null, (_, value) =>
        value && typeof value === 'object' && !Array.isArray(value)
          ? Object.fromEntries(Object.entries(value).sort(([a], [b]) => a.localeCompare(b)))
          : value,
      );
    if (scope(before) !== scope(after))
      warnings.push(
        'Crawl scope, discovery settings or thresholds differ. Review the recorded configurations.',
      );
  }
  if ([before, after].some((report) => report.sitemap?.incomplete))
    warnings.push('Sitemap coverage is incomplete.');
  if ([before, after].some((report) => report.architecture?.incomplete || report.architecture?.truncated))
    warnings.push('Link architecture is incomplete.');
  if (!!before.architecture !== !!after.architecture || !!before.sitemap !== !!after.sitemap)
    warnings.push('The audits recorded different analysis sections.');
  const earlier = new Map(before.coverage.urls.map((entry) => [comparableUrl(entry.url), entry.state]));
  const later = new Map(after.coverage.urls.map((entry) => [comparableUrl(entry.url), entry.state]));
  if (
    earlier.size !== later.size ||
    [...earlier].some(([url, state]) => later.get(url) !== state) ||
    before.coverage.discoveredUrls !== after.coverage.discoveredUrls
  ) {
    warnings.push('The audits observed different URLs or coverage states.');
  }
  if (
    [before, after].some(
      (report) =>
        report.coverage.discoveryTruncated || report.coverage.queueTruncated || report.coverage.robotsError,
    )
  ) {
    warnings.push('At least one audit recorded truncated discovery or a robots.txt error.');
  }
  return warnings;
}
