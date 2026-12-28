import { isUnverified, type AuditFinding, type AuditReport } from '../../api/reports';
import { affectedUrls, defaults, levels, type Issue, visibleIssues } from './actionPlan';
import { indexability } from './explorer';
import { ruleDescription, ruleLabel } from './guidance';
import { buildRecommendation } from './recommendation';
import { coverageSnapshot } from './ReportCoverage';

export type ReportDetails = { client: string; website: string };

export function topic(rule: string) {
  if (rule.startsWith('SITEMAP_')) return 'XML sitemaps';
  if (rule.includes('HREFLANG')) return 'International SEO';
  if (rule.includes('CANONICAL')) return 'Canonicalization';
  if (['NOINDEX', 'CONFLICTING_INDEXABILITY'].includes(rule)) return 'Indexability';
  if (rule.startsWith('REDIRECT_') || rule === 'POTENTIAL_SOFT_404') return 'HTTP responses and redirects';
  if (['POTENTIAL_ORPHAN_PAGE', 'FEW_INCOMING_INTERNAL_LINKS', 'EXCESSIVE_CRAWL_DEPTH'].includes(rule))
    return 'Site architecture';
  if (rule.includes('INTERNAL_LINK')) return 'Internal linking';
  return 'Metadata and content';
}

function unknownReason(url: AuditReport['coverage']['urls'][number]) {
  if (!url.statusCode) return 'No HTTP status recorded';
  if (url.statusCode < 200 || url.statusCode >= 300) return 'Other HTTP response';
  if (!url.html) {
    const ext = url.url.split(/[?#]/)[0].match(/\.(xlsx?|pdf|docx?|pptx?|zip|csv|png|jpe?g|webp|mp4)$/i)?.[1];
    return ext ? 'Fetched without HTML · .' + ext.toLowerCase() + ' path' : 'No HTML evidence recorded';
  }
  const complete = (value: unknown) => Array.isArray(value) && value.every((v) => typeof v === 'string');
  const meta = complete(url.html.metaRobots);
  const headers = complete(url.html.xRobotsTags ?? url.xRobotsTags);
  if (!meta && !headers) return 'Incomplete meta and header directives';
  return meta ? 'Incomplete X-Robots-Tag evidence' : 'Incomplete meta robots evidence';
}

function summarize(report: AuditReport, limits: string[]) {
  const { configuration, coverage, architecture, sitemap } = report;
  const { attempted, fetched, pageLimitReached } = coverageSnapshot(coverage, configuration?.maxPages);
  const unknownReasons: Record<string, number> = {};
  const health = {
    eligible: 0,
    noindex: 0,
    redirects: 0,
    clientErrors: 0,
    serverErrors: 0,
    unknown: 0,
    blocked: 0,
    unvisited: 0,
    failed: attempted - fetched,
  };
  for (const url of coverage.urls) {
    if (url.state === 'FETCH_ERROR') continue;
    if (url.state === 'SKIPPED_ROBOTS') health.blocked++;
    else if (url.state === 'UNVISITED') health.unvisited++;
    else if ((url.statusCode ?? 0) >= 500) health.serverErrors++;
    else if ((url.statusCode ?? 0) >= 400) health.clientErrors++;
    else {
      switch (indexability(url)) {
        case 'Eligible':
          health.eligible++;
          break;
        case 'Noindex':
          health.noindex++;
          break;
        case 'Redirect':
          health.redirects++;
          break;
        default:
          health.unknown++;
          const reason = unknownReason(url);
          unknownReasons[reason] = (unknownReasons[reason] ?? 0) + 1;
      }
    }
  }
  const notes = new Set(limits);
  const oversized = coverage.urls.filter(
    (url) =>
      url.state === 'FETCH_ERROR' && /^HTTP response body exceeds \d+ bytes\.$/.test(url.fetchError ?? ''),
  ).length;
  if (oversized)
    notes.add(
      `Response body limit exceeded on ${oversized} of ${health.failed} failed fetches. Check resource size before retrying. This alone does not establish a broken link.`,
    );
  if (!configuration) notes.add('Crawl configuration was not recorded.');
  if (pageLimitReached) notes.add('The crawl reached its page budget.');
  if (coverage.discoveryTruncated) notes.add('URL discovery was truncated.');
  if (coverage.queueTruncated) notes.add('The pending URL queue was truncated.');
  if (coverage.robotsError) notes.add('The robots.txt check failed.');
  if (health.failed || health.blocked || health.unvisited || fetched < coverage.discoveredUrls)
    notes.add('Some discovered URLs could not be assessed. Counts reflect observed responses only.');
  if (health.unknown)
    notes.add('Some responses lacked sufficient HTML or status evidence to assess eligibility.');
  if (!architecture) notes.add('Link architecture was not recorded.');
  else if (architecture.truncated || architecture.incomplete) notes.add('Link evidence is incomplete.');
  if (!sitemap) notes.add('Sitemap evidence was not recorded.');
  else if (sitemap.incomplete || sitemap.discoveryIncomplete) notes.add('Sitemap coverage is incomplete.');
  else if (!sitemap.sitemapsProcessed) notes.add('No sitemap documents were processed.');
  if (sitemap?.documents.some((d) => d.state === 'FAILED'))
    notes.add('Some sitemap documents could not be processed.');
  const scope = configuration?.scope;
  const boundaries: string[] = [];
  if (configuration) boundaries.push('Page budget ' + configuration.maxPages);
  if (typeof scope?.maxDepth === 'number') boundaries.push('Maximum depth ' + scope.maxDepth);
  for (const [key, label] of Object.entries({
    additionalSeeds: 'Additional seeds',
    includePaths: 'Included paths',
    excludePaths: 'Excluded paths',
    includeRegex: 'Include patterns',
    excludeRegex: 'Exclude patterns',
    excludeParameters: 'Excluded parameters',
  })) {
    const values = scope?.[key];
    if (Array.isArray(values) && values.length)
      boundaries.push(
        label +
          ' · ' +
          values.slice(0, 3).join(', ') +
          (values.length > 3 ? ' and ' + (values.length - 3) + ' more' : ''),
      );
  }
  if (sitemap)
    boundaries.push(
      'Sitemap documents processed ' +
        sitemap.sitemapsProcessed +
        ' · Unique listed URLs ' +
        sitemap.uniqueUrls,
    );
  if (architecture) boundaries.push('Architecture · ' + architecture.pages.length + ' observed URLs');
  return {
    fetched,
    discovered: coverage.discoveredUrls,
    health,
    unknownReasons,
    boundaries,
    notes: [...notes],
  };
}

export function buildProfessionalReport(
  report: AuditReport,
  plan: { issues: Issue[]; limitations: string[] },
) {
  const summary = summarize(report, plan.limitations);
  const unverified = report.findings.filter(isUnverified).length;
  if (unverified) summary.notes.push('Unverified checks require further evidence before remediation.');
  const byRule = new Map<string, AuditFinding[]>();
  for (const finding of report.findings) {
    const { rule } = finding.key;
    if (!byRule.has(rule)) byRule.set(rule, []);
    byRule.get(rule)!.push(finding);
  }
  const actions = visibleIssues(plan.issues, defaults).map((issue) => {
    const sample = report.findings[issue.sampleIndex];
    const match = sample?.key.rule === issue.rule;
    const urls = affectedUrls(byRule.get(issue.rule) ?? [], issue).slice(0, 3);
    return {
      ...issue,
      urls,
      title: ruleLabel(issue.rule),
      explanation: ruleDescription(issue.rule),
      example: match ? buildRecommendation(sample, report) : undefined,
    };
  });
  const insights: string[] = [];
  const ranked = actions
    .map((a) => ({
      title: a.title,
      priority: a.priority,
      rows: (byRule.get(a.rule) ?? []).filter((f) => !isUnverified(f)),
    }))
    .filter((a) => a.rows.length);
  const lead = ranked[0];
  if (lead) {
    const largest = ranked.reduce((a, b) => (a.rows.length >= b.rows.length ? a : b));
    insights.push(
      `First review (${lead.priority}) — ${lead.title} · ${lead.rows.length} confirmed observation${lead.rows.length === 1 ? '' : 's'}.`,
    );
    if (largest !== lead)
      insights.push(
        `Most frequent — ${largest.title} accounts for ${largest.rows.length} of ${report.findings.length - unverified} confirmed findings. Check shared templates before editing individual pages.`,
      );
  }
  const { failed, clientErrors, serverErrors } = summary.health;
  if (failed + clientErrors + serverErrors)
    insights.push(
      `Check reachability before reassessing eligibility. Fetch failures · ${failed}, HTTP 4xx · ${clientErrors}, HTTP 5xx or above · ${serverErrors}.`,
    );
  const grouped = new Map<string, number[]>();
  actions.forEach((action, index) => {
    const name = topic(action.rule);
    if (!grouped.has(name)) grouped.set(name, []);
    grouped.get(name)!.push(index);
  });
  if (actions.reduce((sum, item) => sum + item.findingCount, 0) !== report.findings.length)
    summary.notes.push(
      'Some findings could not be mapped to the current priority catalogue. Review Findings for the full audit.',
    );
  return {
    ...summary,
    insights,
    startUrl: report.startUrl,
    startedAt: report.startedAt,
    finishedAt: report.finishedAt,
    findings: report.findings.length,
    unverified,
    priorities: levels.map((level) => ({ level, count: actions.filter((a) => a.priority === level).length })),
    sections: Array.from(grouped, ([name, indexes]) => ({ name, indexes })),
    actions,
  };
}
