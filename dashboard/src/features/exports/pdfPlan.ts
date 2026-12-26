import { readableUrl, urlPreview } from '../reports/urlDisplay';
import { isUnverified, type AuditFinding, type AuditReport } from '../../api/reports';
import { affectedUrls, type Issue } from '../reports/actionPlan';
import { topic } from '../reports/professional';
import { buildRecommendation } from '../reports/recommendation';
import type { Model } from './data';

// A rule can have both confirmed and unverified observations. The subsets may
// share URLs, so calculate distinct examples independently and never add reach.
export function pdfPlan(model: Model, report: AuditReport) {
  const groups = new Map<string, AuditFinding[]>();
  for (const finding of report.findings) {
    const key = finding.key.rule;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(finding);
  }
  function group(issue: Issue, rows: AuditFinding[], verify: boolean) {
    const sample = report.findings[issue.sampleIndex];
    const first = rows.includes(sample) ? sample : rows[0];
    const urls = affectedUrls([first, ...rows.filter((row) => row !== first)], issue);
    const recommendation = buildRecommendation(first, report);
    return {
      count: rows.length,
      affected: urls.length,
      urls: urls.slice(0, 3),
      target: first.key.target,
      recommendation,
      evidence: first.evidence ?? {},
      rationale: issue.rationale,
      limitations: issue.limitations,
      verify,
      topic: topic(issue.rule),
    };
  }
  const seen = new Set<string>();
  const entries = model.actions.flatMap((issue) => {
    if (seen.has(issue.rule)) return [];
    seen.add(issue.rule);
    const rows = groups.get(issue.rule) ?? [];
    return [false, true].flatMap((verify) => {
      const subset = rows.filter((row) => isUnverified(row) === verify);
      if (!subset.length) return [];
      const data = group(issue, subset, verify);
      const fix = [
        'MISSING_PAGE_TITLE',
        'MISSING_META_DESCRIPTION',
        'IMAGE_MISSING_ALT',
        'EMPTY_INTERNAL_LINK_ANCHOR',
        'BROKEN_INTERNAL_LINK',
      ].includes(issue.rule);
      const kind = verify ? 'Investigate' : fix && data.recommendation.mode !== 'verify' ? 'Fix' : 'Review';
      return [
        {
          ...data,
          kind,
          title: issue.title,
          rule: issue.rule,
          priority: issue.priority,
          confirmed: rows.filter((row) => !isUnverified(row)).length,
        },
      ];
    });
  });
  const confirmed = entries.filter((e) => !e.verify);
  const investigations = entries.filter((e) => e.verify);
  const categories = new Map<string, number>();
  for (const f of report.findings)
    if (!isUnverified(f)) {
      const name = topic(f.key.rule);
      categories.set(name, (categories.get(name) ?? 0) + 1);
    }
  const mapped = entries.reduce((sum, e) => sum + e.count, 0) === report.findings.length;
  return { confirmed, investigations, categories, mapped };
}

export type PdfEntry = ReturnType<typeof pdfPlan>['confirmed'][number];

export function pageLabel(source: string, peers: readonly string[] = []) {
  try {
    const url = new URL(source);
    if (
      !['https:', 'http:'].includes(url.protocol) ||
      url.username ||
      url.password ||
      /[\x00-\x20]/.test(source)
    )
      return;
    // Keep the recorded path and query verbatim except for display-only UTF-8 decoding.
    const label = urlPreview(source, 60, peers);
    return { link: source, label };
  } catch {
    return;
  }
}

// References are scoped to one export. Long addresses can share both ends.
export function urlReferences() {
  const entries = new Map<string, string>();
  function describe(source: string, peers: readonly string[] = []) {
    const page = pageLabel(source, peers);
    // Keep an exact, selectable encoded address when readers reorder RTL path segments.
    if (!page || (page.label === readableUrl(source) && !(/[ء-ي]/.test(page.label) && source.includes('%'))))
      return page;
    if (!entries.has(source)) entries.set(source, 'U' + String(entries.size + 1).padStart(2, '0'));
    return { ...page, label: entries.get(source) + ' · ' + page.label };
  }
  return { entries, describe };
}
