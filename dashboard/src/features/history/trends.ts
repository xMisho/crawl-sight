import type { Trend } from '../../api/history';

export function trendPoints(audits: Trend[], priority: string) {
  return audits.map(({ jobId, finishedAt, metrics: m, maxPages }, i) => {
    const issues = m.issues.filter((issue) => !priority || issue.priority === priority);
    const count = (level: string) => issues.filter((issue) => issue.priority === level).length;
    return {
      jobId,
      finishedAt,
      maxPages,
      label: String(i + 1),
      issues,
      findings: priority ? issues.reduce((sum, issue) => sum + issue.findings, 0) : m.findings,
      affected: priority ? (m.affectedByPriority[priority] ?? 0) : m.affected,
      P1: count('P1'),
      P2: count('P2'),
      P3: count('P3'),
      P4: count('P4'),
      eligible: m.eligible,
      noindex: m.noindex,
      unknown: m.unknown,
      clientErrors: m.clientErrors,
      serverErrors: m.serverErrors,
      fetched: m.states.FETCHED ?? 0,
      unvisited: m.states.UNVISITED ?? 0,
      failed: m.states.FETCH_ERROR ?? 0,
      blocked: m.states.SKIPPED_ROBOTS ?? 0,
      HIGH: m.severities.HIGH ?? 0,
      MEDIUM: m.severities.MEDIUM ?? 0,
      LOW: m.severities.LOW ?? 0,
      INFO: m.severities.INFO ?? 0,
      UNKNOWN: m.severities.UNKNOWN ?? 0,
    };
  });
}

export function recurring(points: ReturnType<typeof trendPoints>) {
  const seen = new Map<string, { audit: number; affected: number; unverified: number }[]>();
  points.forEach((point, index) => {
    for (const issue of point.issues) {
      if (issue.findings <= issue.unverified) continue;
      if (!seen.has(issue.rule)) seen.set(issue.rule, []);
      seen
        .get(issue.rule)!
        .push({ audit: index + 1, affected: issue.affected, unverified: issue.unverified });
    }
  });
  return Array.from(seen)
    .filter(([, hits]) => hits.length >= 2)
    .map(([rule, hits]) => {
      const [previous, latest] = hits.slice(-2);
      const increase =
        latest.audit === points.length &&
        previous.audit === latest.audit - 1 &&
        !previous.unverified &&
        !latest.unverified &&
        latest.affected > previous.affected;
      return { rule, hits, increase };
    })
    .sort(
      (a, b) =>
        Number(b.increase) - Number(a.increase) ||
        b.hits.length - a.hits.length ||
        a.rule.localeCompare(b.rule),
    );
}

// A resolved rule has no later priority. Use its earlier level. Other changes follow the later assessment.
export function progressCounts(
  byRule: Record<string, Record<string, number>>,
  before: Trend,
  after: Trend,
  priority: string,
) {
  const totals = { RESOLVED: 0, STILL_PRESENT: 0, NEW: 0, UNVERIFIED: 0, CONFIRMED_NEW: 0 };
  for (const [rule, counts] of Object.entries(byRule)) {
    const earlier = before.metrics.issues.find((i) => i.rule === rule)?.priority;
    const later = after.metrics.issues.find((i) => i.rule === rule)?.priority;
    for (const key of Object.keys(totals) as (keyof typeof totals)[]) {
      const level = key === 'RESOLVED' ? earlier : (later ?? earlier);
      if (!priority || priority === level) totals[key] += counts[key] ?? 0;
    }
  }
  return totals;
}

export function technicalChanges(points: ReturnType<typeof trendPoints>) {
  if (points.length < 2) return [];
  const [before, after] = points.slice(-2);
  const changes: string[] = [];
  if (after.clientErrors > before.clientErrors)
    changes.push(
      `HTTP 4xx responses rose from ${before.clientErrors} to ${after.clientErrors}. Check broken destinations and access restrictions.`,
    );
  if (after.serverErrors > before.serverErrors)
    changes.push(
      `HTTP 5xx responses rose from ${before.serverErrors} to ${after.serverErrors}. Retest failing endpoints and check server logs.`,
    );
  if (after.eligible < before.eligible)
    changes.push(
      `Observed eligible pages fell from ${before.eligible} to ${after.eligible}. Compare fetched URLs and indexability directives.`,
    );
  if (after.noindex > before.noindex)
    changes.push(
      `Noindex pages rose from ${before.noindex} to ${after.noindex}. Confirm the exclusions are intentional.`,
    );
  return changes;
}
