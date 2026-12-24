import { useQuery } from '@tanstack/react-query';
import { getJson } from '../../api/client';
import { z } from 'zod';
import type { AuditFinding } from '../../api/reports';
import { ruleLabel } from './guidance';

export const levels = ['P1', 'P2', 'P3', 'P4'] as const;
export const labels = { P1: 'Critical', P2: 'High', P3: 'Medium', P4: 'Low' };
const count = z.number().int().nonnegative();
const issue = z.object({
  rule: z.string(),
  category: z.string().nullish(),
  severity: z.string().nullish(),
  severities: z.array(z.string()),
  baseline: z.enum(levels),
  priority: z.enum(levels),
  findingCount: count,
  unverifiedCount: count,
  affectedCount: count,
  eligibleCount: count.nullish(),
  affectedPercent: z.number().min(0).max(100).nullish(),
  groupedUrls: z.boolean(),
  population: z.string(),
  sampleIndex: count,
  sampleMessage: z.string(),
  limitations: z.array(z.string()),
  rationale: z.string(),
});
export const planSchema = z.object({ issues: z.array(issue).max(52), limitations: z.array(z.string()) });
export type Issue = z.infer<typeof issue>;
export const defaults = { search: '', priority: '', severity: '', category: '', sort: 'priority' };

export function visibleIssues(issues: Issue[], filters: typeof defaults) {
  const term = filters.search.trim().toLowerCase();
  return issues
    .filter(
      (item) =>
        (!filters.priority || item.priority === filters.priority) &&
        (!filters.category || (item.category ?? 'UNKNOWN') === filters.category) &&
        (!filters.severity ||
          (item.severities.length ? item.severities : ['UNKNOWN']).includes(filters.severity)) &&
        [item.rule, ruleLabel(item.rule)].some((value) => value.toLowerCase().includes(term)),
    )
    .sort((a, b) => {
      const priority = a.priority.localeCompare(b.priority);
      const affected = b.affectedCount - a.affectedCount;
      return (
        (filters.sort === 'priority' ? priority || affected : affected || priority) ||
        a.rule.localeCompare(b.rule)
      );
    });
}

export function affectedUrls(findings: AuditFinding[], issue: Pick<Issue, 'rule' | 'groupedUrls'>) {
  const urls = new Set<string>();
  const { rule, groupedUrls } = issue;
  for (const finding of findings) {
    if (finding.key.rule !== rule) continue;
    if (!groupedUrls) urls.add(finding.key.source);
    else if (Array.isArray(finding.evidence?.urls)) {
      for (const url of finding.evidence.urls) if (typeof url === 'string') urls.add(url);
    }
  }
  return [...urls];
}

export function useActionPlan(id: string, enabled = true) {
  return useQuery({
    enabled,
    queryKey: ['audit-report', id, 'action-plan'],
    staleTime: 60000,
    gcTime: 90000,
    retry: false,
    queryFn: async ({ signal }) =>
      planSchema.parse(await getJson(`/jobs/${encodeURIComponent(id)}/report/action-plan`, signal)),
  });
}
