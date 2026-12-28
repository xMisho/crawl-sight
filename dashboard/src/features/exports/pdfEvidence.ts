import type { AuditFinding, AuditReport } from '../../api/reports';
import { observationKey } from '../reports/explorer';
import { urlPreview } from '../reports/urlDisplay';
import type { PdfEntry } from './pdfPlan';

export function policyReview(entries: PdfEntry[]) {
  const excluded = entries.find((e) => e.rule === 'NOINDEX');
  const missing = entries.find((e) => e.rule === 'MISSING_CANONICAL');
  const paths = (entry?: PdfEntry) => new Set(entry?.rows.map((row) => row.key.source));
  const noindex = paths(excluded);
  const canonical = paths(missing);
  const shared = [...noindex].filter((url) => canonical.has(url));
  const editorial = [...noindex].filter((url) =>
    /(?:^|[\/_-])(news|press|awards?|wins?|accolades?)(?:[\/_-]|$)/i.test(
      URL.canParse(url) ? new URL(url).pathname : '',
    ),
  );
  const editorialSet = new Set(editorial);
  const demos = [...noindex].filter(
    (url) =>
      URL.canParse(url) &&
      /(?:^|[\/_-])demo(?:[\/_-]|$)/i.test(new URL(url).pathname) &&
      !editorialSet.has(url),
  );
  const question = editorial.length
    ? 'Ask the client whether the news or award pages should appear in search.'
    : 'Ask the client which excluded pages should appear in search.';
  const actions = entries.filter((e) => !shared.length || e !== missing);
  if (excluded && (shared.length || editorial.length)) {
    actions.splice(actions.indexOf(excluded), 1);
    const first = actions.findIndex((e) => e.priority !== 'P1');
    actions.splice(first < 0 ? actions.length : first, 0, excluded);
  }
  return { actions, question, noindex, editorial, demos, canonical, shared, excluded, missing };
}

export function assessment(entries: PdfEntry[], measured: boolean, unverified: number, failed: number) {
  const p = policyReview(entries);
  const first = p.actions[0];
  if (!measured)
    return 'The available evidence is incomplete. Some pages or findings could not be assessed. Check crawl coverage before assigning work.';
  if (!first)
    return [
      'No issues were confirmed in the inspected sample.',
      unverified
        ? unverified === 1
          ? 'One check still needs verification.'
          : unverified + ' checks still need verification.'
        : 'This conclusion applies only to inspected pages.',
      failed
        ? 'Retry the failed requests first.'
        : unverified
          ? 'Verify the outstanding checks before changing the site.'
          : 'Repeat the audit after the next deployment.',
    ].join(' ');
  if (first === p.excluded) {
    const n = p.noindex.size;
    const problem =
      (n === 1 ? 'One URL is' : n + ' URLs are') +
      ' excluded by noindex' +
      (p.shared.length === n
        ? n === 1
          ? ' and lacks a canonical link'
          : ' and all lack canonical links'
        : p.shared.length
          ? ', with missing canonical links on ' + p.shared.length
          : '') +
      '.';
    const scope = p.editorial.length
      ? 'The excluded URLs include ' +
        p.editorial.length +
        ' news or award ' +
        (p.editorial.length === 1 ? 'path' : 'paths') +
        (p.demos.length
          ? ' and ' + p.demos.length + ' demo ' + (p.demos.length === 1 ? 'path' : 'paths')
          : '')
      : examplePaths(first);
    return [problem, scope + '.', p.question].join(' ');
  }
  const problem =
    first.title +
    ' (' +
    first.priority +
    ')' +
    (first.affected
      ? ' affects ' + first.affected + (first.affected === 1 ? ' URL.' : ' URLs.')
      : ' was observed.');
  return [problem, examplePaths(first) + '.', first.recommendation.action.split(/(?<=[.!?])\s/)[0]].join(' ');
}

function examplePaths(entry: PdfEntry) {
  const paths = entry.urls
    .slice(0, 2)
    .map((u) => urlPreview(u.replace(/^https?:\/\/[^/?#]+/i, '') || '/', 54));
  return paths.length ? 'Review ' + paths.join(' and ') : 'No affected page was recorded';
}

export function redirectGroups(rows: AuditFinding[], report: AuditReport) {
  const observed = new Map<string, AuditReport['coverage']['urls'][number]>();
  const conflicts = new Set<string>();
  for (const row of report.coverage.urls) {
    if (row.state !== 'FETCHED') continue;
    const key = observationKey(row.url);
    const previous = observed.get(key);
    if (
      previous &&
      (previous.statusCode !== row.statusCode ||
        (previous.effectiveRedirectTarget ?? previous.redirectLocation?.resolvedUrl) !==
          (row.effectiveRedirectTarget ?? row.redirectLocation?.resolvedUrl))
    )
      conflicts.add(key);
    observed.set(key, row);
  }
  const groups = new Map<string, Set<string>>();
  for (const row of rows) {
    const target = row.key.target || '';
    if (!groups.has(target)) groups.set(target, new Set());
    groups.get(target)!.add(row.key.source);
  }
  return [...groups]
    .map(([target, sources]) => {
      const seen = new Set<string>();
      let url = target;
      while (url) {
        const key = observationKey(url);
        if (seen.has(key)) return { target, sources, url, status: 'Loop · no final URL' };
        seen.add(key);
        if (conflicts.has(key))
          return { target, sources, url, status: 'Conflicting responses · final unverified' };
        const response = observed.get(key);
        if (response?.state !== 'FETCHED' || !response.statusCode) break;
        const code = response.statusCode;
        if (url === target && (code < 300 || code >= 400)) break;
        if (![300, 301, 302, 303, 307, 308].includes(code))
          return { target, sources, url, status: 'Final · HTTP ' + code };
        const next = response.effectiveRedirectTarget ?? response.redirectLocation?.resolvedUrl;
        if (typeof next !== 'string' || !next) break;
        url = next;
      }
      return { target, sources, url: url === target ? '' : url, status: 'Last known · final unverified' };
    })
    .sort((a, b) => b.sources.size - a.sources.size);
}

export function languageLinks(rows: AuditFinding[]) {
  return rows.flatMap(({ key, evidence }) => {
    const links = Array.isArray(evidence?.hreflang) && evidence.hreflang.length ? evidence.hreflang : [null];
    return links.map((link) => ({
      source: key.source,
      language: String(link?.language ?? evidence?.language ?? key.qualifier ?? '') || 'Not recorded',
      target: String(link?.target ?? key.target ?? '') || String(evidence?.href ?? ''),
    }));
  });
}

// Use inspected HTML pages as the denominator, never all discovered URLs.
export function redirectReview(rows: AuditFinding[], report: AuditReport) {
  if (!rows.length) return { groups: [], headline: '', summary: '' };
  const groups = redirectGroups(rows, report);
  const pages = new Map<string, Set<string>>();
  const targets = new Set(groups.map((g) => g.target));
  for (const page of report.coverage.urls) {
    if (
      page.state !== 'FETCHED' ||
      !page.html ||
      !page.statusCode ||
      page.statusCode < 200 ||
      page.statusCode >= 300
    )
      continue;
    const links = page.html.internalLinks;
    pages.set(page.url, new Set(Array.isArray(links) ? links.filter((link) => targets.has(link)) : []));
  }
  const compact = groups.map((group) => {
    const sources = [...group.sources];
    const widespread =
      pages.size >= 5 && sources.length >= pages.size * 0.9 && sources.every((source) => pages.has(source));
    const doubleSlash =
      widespread &&
      URL.canParse(group.target) &&
      new URL(group.target).pathname.startsWith('//') &&
      sources.every((source) => pages.get(source)?.has(group.target));
    const reach = sources.length + (sources.length === 1 ? ' page' : ' pages');
    return {
      ...group,
      doubleSlash,
      examples: sources.slice(0, 3),
      reach: widespread
        ? (sources.length === pages.size ? 'All ' : 'Near-sitewide · ') +
          sources.length +
          (sources.length === pages.size ? ' inspected pages' : ' of ' + pages.size + ' pages')
        : reach,
    };
  });
  const repeated = compact.filter((g) => g.doubleSlash);
  const count = repeated.reduce((sum, g) => sum + g.sources.size, 0);
  const headline =
    repeated.length > 1
      ? 'Fix double slashes in the navigation template'
      : repeated.length
        ? 'Check the shared template for a double slash'
        : '';
  const summary = headline
    ? headline +
      ' — ' +
      repeated.length +
      (repeated.length === 1 ? ' repeated target accounts' : ' repeated targets account') +
      ' for ' +
      count +
      ' of ' +
      rows.length +
      ' redirect findings.'
    : rows.length
      ? 'Review ' +
        rows.length +
        (rows.length === 1 ? ' internal link' : ' internal links') +
        ' pointing to ' +
        groups.length +
        (groups.length === 1 ? ' redirect target' : ' redirect targets') +
        ' and update links with verified destinations.'
      : '';
  return { groups: compact, headline, summary };
}

export function languageSummary(confirmed: PdfEntry[], investigations: PdfEntry[]) {
  const total = (entries: PdfEntry[]) =>
    entries.filter((e) => e.rule.includes('HREFLANG')).reduce((n, e) => n + e.count, 0);
  const count = total(confirmed);
  const pending = total(investigations);
  if (!count)
    return pending
      ? 'Verify the ' +
          pending +
          ' outstanding hreflang ' +
          (pending === 1 ? 'check' : 'checks') +
          ' before editing language links.'
      : '';
  const tasks = confirmed
    .filter((e) => e.rule.includes('HREFLANG'))
    .map(
      (e) =>
        ({
          HREFLANG_RECIPROCITY: 'check return links',
          HREFLANG_TARGET_NOINDEX: 'review excluded language targets',
          INVALID_HREFLANG: 'correct invalid declarations',
          MISSING_HREFLANG_SELF_REFERENCE: 'check self-references',
        })[e.rule] ?? 'review alternate URLs',
    );
  return (
    'For ' +
    count +
    ' confirmed hreflang ' +
    (count === 1 ? 'finding' : 'findings') +
    ', ' +
    new Intl.ListFormat('en').format([...new Set(tasks)]) +
    (pending
      ? ' (' + pending + ' additional ' + (pending === 1 ? 'check remains' : 'checks remain') + ' unverified)'
      : '') +
    '.'
  );
}
