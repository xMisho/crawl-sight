import type { AuditReport, CoverageEntry } from '../../api/reports';

type GraphPage = NonNullable<AuditReport['architecture']>['pages'][number];
type Declaration = NonNullable<AuditReport['sitemap']>['urls'][number];
type Observation = {
  url: string;
  sources: Set<string>;
  coverage?: CoverageEntry;
  graph?: GraphPage;
  declarations: Declaration[];
  exclusions: string[];
};

// Keep Google Search eligibility aligned with the backend Indexability rule.
export function hasNoindex(values: unknown, headers: boolean) {
  return (
    Array.isArray(values) &&
    values.some((value) => {
      if (typeof value !== 'string') return false;
      let applies = true;
      const content = value.trim().toLowerCase();
      return (headers ? content : content.replace(/^googlebot:/, '')).split(',').some((part) => {
        let token = part.trim();
        if (headers && token.includes(':')) {
          const prefix = token.slice(0, token.indexOf(':')).trim();
          if (
            !/^[a-z0-9_-]+$/.test(prefix) ||
            ['max-snippet', 'max-image-preview', 'max-video-preview', 'unavailable_after'].includes(prefix)
          )
            return false;
          applies = prefix === 'googlebot';
          token = token.slice(token.indexOf(':') + 1).trim();
        }
        return applies && (token === 'noindex' || token === 'none');
      });
    })
  );
}

export function indexability(entry?: CoverageEntry) {
  if (!entry || entry.state !== 'FETCHED') return entry?.state ?? 'Unknown';
  const code = entry.statusCode ?? 0;
  if (code >= 400) return 'Error';
  if ([300, 301, 302, 303, 307, 308].includes(code)) return 'Redirect';
  if (code < 200 || code >= 300) return 'Unknown';
  if (
    hasNoindex(entry.html?.metaRobots ?? [], false) ||
    hasNoindex([entry.html?.xRobotsTags, entry.xRobotsTags].flat(), true)
  )
    return 'Noindex';
  const meta = entry.html?.metaRobots;
  const headers = entry.html?.xRobotsTags ?? entry.xRobotsTags;
  const complete = (values: unknown) => Array.isArray(values) && values.every((v) => typeof v === 'string');
  return complete(meta) && complete(headers) ? 'Eligible' : 'Unknown';
}

// Only encode Unicode and fold escape case. Decoding reserved escapes would merge distinct paths.
export function observationKey(url: string) {
  if (!/[%\u0080-\uFFFF]/.test(url)) return url;
  try {
    return url
      .normalize('NFC')
      .replace(/[^\x00-\x7F]+/g, encodeURIComponent)
      .replace(/%[\da-f]{2}/gi, (escape) => escape.toUpperCase());
  } catch {
    // Malformed surrogate in imported evidence.
    return url;
  }
}

export function observations(report: AuditReport) {
  const rows = new Map<string, Observation>();
  function get(url: string) {
    const key = observationKey(url);
    if (!rows.has(key)) rows.set(key, { url, sources: new Set(), declarations: [], exclusions: [] });
    return rows.get(key)!;
  }
  for (const entry of report.coverage.urls) {
    const row = get(entry.url);
    if (!row.coverage || (row.coverage.state !== 'FETCHED' && entry.state === 'FETCHED')) {
      row.url = entry.url;
      row.coverage = entry;
    }
    if (typeof entry.effectiveRedirectTarget === 'string')
      get(entry.effectiveRedirectTarget).sources.add('Redirect');
  }
  for (const seed of report.architecture?.seeds ?? [report.startUrl]) get(seed).sources.add('Seed');
  for (const page of report.architecture?.pages ?? []) {
    const row = get(page.url);
    row.graph = page;
    if (page.incomingPages) row.sources.add('Link');
  }
  for (const item of report.coverage.filteredUrls ?? []) {
    const row = get(item.url);
    row.sources.add('Filtered');
    row.exclusions.push(item.reason);
  }
  for (const doc of report.sitemap?.documents ?? []) {
    if (doc.url) get(doc.url).sources.add('Sitemap document');
  }
  for (const item of report.sitemap?.urls ?? []) {
    if (!item.declaration.url) continue;
    const row = get(item.declaration.url);
    row.declarations.push(item);
    row.sources.add(item.admittedFromSitemap ? 'Sitemap seed' : 'Sitemap');
    if (item.internallyLinked) row.sources.add('Link');
  }
  for (const entry of report.coverage.urls) {
    if (Array.isArray(entry.html?.internalLinks)) {
      for (const url of entry.html.internalLinks) if (typeof url === 'string') get(url).sources.add('Link');
    }
  }
  return [...rows.values()].map((row) => {
    const { coverage, graph, url } = row;
    const html = coverage?.html;
    const metrics = html?.contentMetrics as Record<string, unknown> | undefined;
    return {
      observation: row,
      cells: {
        URL: url,
        Status: coverage?.statusCode ?? coverage?.state ?? '—',
        Depth: graph?.depth ?? '—',
        Indexability: indexability(coverage),
        Source: [...row.sources].join(', ') || 'Unknown',
        Title: String(html?.title ?? ''),
        Description: String(html?.metaDescription ?? ''),
        Canonical: JSON.stringify(html?.canonicalDeclarations ?? html?.canonicalDestinations ?? []),
        Hreflang: JSON.stringify(html?.hreflang ?? []),
        Directives: [html?.metaRobots, html?.xRobotsTags, coverage?.xRobotsTags]
          .flat()
          .filter(Boolean)
          .join(', '),
        Words: typeof metrics?.wordCount === 'number' ? metrics.wordCount : '—',
        Language: String(metrics?.language ?? ''),
        'Missing alt': typeof metrics?.missingAltCount === 'number' ? metrics.missingAltCount : '—',
        'Content metrics': JSON.stringify(metrics ?? {}),
        'Invalid hreflang': JSON.stringify(html?.invalidHreflang ?? []),
        Incoming: graph?.incomingPages ?? '—',
        Outgoing: graph?.outgoingTargets ?? '—',
        Orphan: graph?.orphanAssessment ?? '—',
      },
    };
  });
}
