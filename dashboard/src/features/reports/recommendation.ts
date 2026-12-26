import { isUnverified, type AuditFinding, type AuditReport } from '../../api/reports';
import { hasNoindex, indexability } from './explorer';
import { guidance, recommendation, ruleLabel } from './guidance';

const graphRules = new Set([
  'POTENTIAL_ORPHAN_PAGE',
  'EXCESSIVE_CRAWL_DEPTH',
  'FEW_INCOMING_INTERNAL_LINKS',
  'EMPTY_INTERNAL_LINK_ANCHOR',
  'INTERNAL_LINKING_OPPORTUNITY',
]);
const preview = (s: string) => (s.length > 512 ? s.slice(0, 512) + '…' : s);

// Derive one bounded recommendation on demand. Never change or serialize the source report.
export function buildRecommendation(finding: AuditFinding, report: AuditReport) {
  const { rule, source, target, qualifier } = finding.key;
  const { coverage, architecture, sitemap } = report;
  const entry = guidance(rule);
  const evidence = finding.evidence ?? {};
  const graph = graphRules.has(rule);
  const listed = rule.startsWith('SITEMAP_');
  const partial =
    coverage.discoveryTruncated ||
    coverage.queueTruncated ||
    !!coverage.robotsError ||
    coverage.urls.some((u) => u.state === 'UNVISITED' || u.state === 'FETCH_ERROR') ||
    (graph && (!architecture || architecture.incomplete || architecture.truncated)) ||
    (listed && (!sitemap || sitemap.incomplete || sitemap.discoveryIncomplete));
  const page = coverage.urls.find((u) => u.url === source);
  const destination = target ? coverage.urls.find((u) => u.url === target) : page;
  const status = typeof evidence.statusCode === 'number' ? evidence.statusCode : destination?.statusCode;
  const context: string[] = [];
  const field = rule.endsWith('_TITLE')
    ? 'title'
    : rule.endsWith('_META_DESCRIPTION')
      ? 'metaDescription'
      : undefined;
  const observed = field && page?.html?.[field];
  if (typeof observed === 'string' && observed.trim()) {
    const chars = Array.from(observed.trim().replace(/\s+/g, ' '));
    context.push(
      (field === 'title' ? 'Observed title' : 'Observed description') +
        ' · ' +
        chars.slice(0, 110).join('') +
        (chars.length > 110 ? '…' : ''),
    );
  }
  if (rule.startsWith('HREFLANG_') && target) {
    const language = page?.html?.hreflang;
    if (Array.isArray(language) && language.length)
      context.push('Source hreflang entries · ' + language.length);
    context.push(
      'Alternate evidence · ' +
        (destination?.state === 'FETCHED'
          ? indexability(destination)
          : destination?.state === 'UNVISITED'
            ? 'Unvisited'
            : destination?.state === 'FETCH_ERROR'
              ? 'Fetch failed'
              : destination?.state === 'SKIPPED_ROBOTS'
                ? 'Blocked by robots.txt'
                : 'Not recorded'),
    );
  }
  const refs = Array.isArray(evidence.urls) ? evidence.urls : [];
  const related = refs
    .slice(0, 5)
    .filter((url): url is string => typeof url === 'string')
    .map(preview);
  if (refs.length > 5) context.push('Showing a sample of ' + refs.length + ' grouped URLs.');
  if (status) context.push('HTTP ' + status + (target ? ' at the target.' : ' at the source.'));
  for (const key of ['sitemap', 'firstSitemap', 'originalUrl', 'language', 'reason', 'canonical', 'via']) {
    const value = evidence[key];
    if (typeof value === 'string' && value) context.push(key + ' · ' + preview(value));
  }
  for (const [key, label] of Object.entries({
    length: 'Character count',
    wordCount: 'Word count',
    depth: 'Crawl depth',
    threshold: 'Configured threshold',
    incomingPages: 'Linking pages',
    emptyOccurrences: 'Empty anchors',
  })) {
    if (typeof evidence[key] === 'number') context.push(label + ' · ' + evidence[key]);
  }
  const base = {
    rule,
    label: ruleLabel(rule),
    source: preview(source),
    target: target ? preview(target) : undefined,
    qualifier: qualifier ? preview(qualifier) : undefined,
    related,
    context,
  };
  const caveats = partial
    ? ['Coverage is incomplete. Confirm the affected scope before making site-wide changes.']
    : [];
  const unverified = isUnverified(finding);
  if (
    !entry ||
    unverified ||
    (!Object.keys(evidence).length && !(rule === 'MISSING_PAGE_TITLE' && page?.html)) ||
    (graph && partial)
  ) {
    return {
      ...base,
      mode: 'verify' as const,
      explanation: unverified
        ? 'The target could not be verified.'
        : 'The recorded evidence needs confirmation.',
      impact: 'The impact is uncertain until the observation is verified.',
      action: unverified ? recommendation(rule, true) : 'Confirm this observation before changing the site.',
      steps: [
        graph
          ? 'Review crawl seeds, depth and graph limits.'
          : 'Check the recorded URL, access rules and crawl scope.',
        'Repeat the audit with sufficient coverage where access is permitted.',
      ],
      verification:
        rule === 'HREFLANG_RECIPROCITY'
          ? ['Fetch both language versions and inspect the return link.']
          : (entry?.verification ?? ['Compare the new evidence with the original observation.']),
      caveats: [...caveats, 'Missing evidence alone does not justify a change.'],
    };
  }
  let { action, steps } = entry;
  if (rule === 'MISSING_CANONICAL') {
    if (indexability(page) === 'Noindex') {
      action = 'Confirm the noindex policy before choosing a preferred URL.';
      steps = [
        'Check why the page is excluded.',
        'If intentional, leave the exclusion in place. Otherwise review equivalent URLs.',
      ];
    } else if (
      report.findings.some(
        (f) =>
          f.key.rule === 'EXACT_DUPLICATE_CONTENT' &&
          (f.key.source === source || (Array.isArray(f.evidence?.urls) && f.evidence.urls.includes(source))),
      )
    ) {
      action = 'Matching text was found. Compare the copies before selecting a preferred URL.';
    }
  }
  if (
    [
      'NOINDEX',
      'CONFLICTING_INDEXABILITY',
      'SITEMAP_URL_NOINDEX',
      'HREFLANG_TARGET_NOINDEX',
      'CANONICAL_TARGET_NOINDEX',
    ].includes(rule)
  ) {
    const locations = ['metaRobots', 'xRobotsTags']
      .filter((key) => {
        const values = evidence[key];
        return Array.isArray(values) && hasNoindex(values, key === 'xRobotsTags');
      })
      .map((key) => (key === 'metaRobots' ? 'HTML robots metadata' : 'X-Robots-Tag header'));
    if (locations.length)
      steps = ['Check the exclusion recorded in ' + locations.join(' and ') + '.', ...steps];
  }
  if (status && (status === 401 || status === 403 || status === 429 || status >= 500)) {
    action =
      status === 429
        ? 'Check rate limits before treating this URL as broken.'
        : status >= 500
          ? 'Confirm the server error persists before replacing the URL.'
          : 'Confirm whether access is intentionally restricted. Keep protected content private.';
    steps = [
      status === 429
        ? 'Respect Retry-After and retry at a lower request rate.'
        : status >= 500
          ? 'Repeat the request and inspect server logs.'
          : 'Review the intended audience and access policy.',
      'If the URL should be public, resolve the response first and reassess the finding.',
    ];
  }
  return {
    ...base,
    mode: 'review' as const,
    explanation: entry.explanation,
    impact: entry.impact,
    action,
    steps,
    verification: entry.verification,
    caveats: [...entry.caveats, ...caveats],
  };
}

export type Recommendation = ReturnType<typeof buildRecommendation>;

export function recommendationText(r: Recommendation) {
  return [
    r.label + ' (' + r.rule + ')',
    'Source · ' + r.source,
    r.target && 'Target · ' + r.target,
    r.qualifier,
    ...r.related,
    ...r.context,
    r.explanation,
    r.impact,
    r.action,
    ...r.steps.map((step, i) => i + 1 + '. ' + step),
    'Verification',
    ...r.verification,
    ...r.caveats,
  ]
    .filter(Boolean)
    .join('\n');
}
