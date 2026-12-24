import { expect, it } from 'vitest';
import type { Trend } from '../../api/history';
import { progressCounts, recurring, technicalChanges, trendPoints } from './trends';

function audit(affected: number, priority: 'P2' | 'P3' = 'P3', unverified = 0): Trend {
  return {
    jobId: String(affected),
    finishedAt: '2026-12-01T00:00:00Z',
    metrics: {
      findings: affected,
      affected,
      affectedByPriority: { [priority]: affected },
      states: { FETCHED: 8 },
      severities: { LOW: affected },
      eligible: 6,
      noindex: 1,
      unknown: 0,
      clientErrors: 1,
      serverErrors: 0,
      warnings: [],
      issues: [{ rule: 'MISSING_CANONICAL', priority, findings: affected, affected, unverified }],
    },
  };
}

it('filters the issue series without removing audits or changing technical totals', () => {
  const points = trendPoints([audit(3), audit(4, 'P2')], 'P2');
  expect(points.map((p) => [p.affected, p.findings, p.P2, p.eligible])).toEqual([
    [0, 0, 0, 6],
    [4, 4, 1, 6],
  ]);
  expect(recurring(points)).toEqual([]);
});

it('only signals growth for consecutive confirmed observations in the latest pair', () => {
  const changes = (items: Trend[]) => recurring(trendPoints(items, ''));
  expect(changes([audit(1), audit(3)])[0].increase).toBe(true);
  expect(changes([audit(1), audit(3, 'P3', 3)])).toEqual([]);
  expect(changes([audit(1), audit(2, 'P3', 2), audit(4)])[0].increase).toBe(false);
  expect(changes([audit(1), audit(3, 'P3', 1)])[0].increase).toBe(false);
});

it('uses earlier priorities for fixes and distinguishes new observations from confirmed regressions', () => {
  const counts = {
    MISSING_CANONICAL: { RESOLVED: 2, NEW: 3, STILL_PRESENT: 1, UNVERIFIED: 4, CONFIRMED_NEW: 1 },
  };
  const before = audit(3),
    after = audit(4, 'P2');
  expect(progressCounts(counts, before, after, 'P3')).toEqual({
    RESOLVED: 2,
    NEW: 0,
    STILL_PRESENT: 0,
    UNVERIFIED: 0,
    CONFIRMED_NEW: 0,
  });
  expect(progressCounts(counts, before, after, 'P2')).toEqual({ ...counts.MISSING_CANONICAL, RESOLVED: 0 });
});

it('flags observed technical deterioration independently of priority filters', () => {
  const later = audit(1);
  Object.assign(later.metrics, { eligible: 3, noindex: 2, serverErrors: 1, clientErrors: 2 });
  expect(technicalChanges(trendPoints([audit(1), later], 'P1'))).toHaveLength(4);
  expect(technicalChanges(trendPoints([later, audit(1)], ''))).toEqual([]);
});
