import { expect, it } from 'vitest';
import { affectedUrls, defaults, type Issue, visibleIssues } from './actionPlan';

function issue(rule: string, priority: Issue['priority'], affectedCount: number, severity: string): Issue {
  return {
    groupedUrls: false,
    rule,
    priority,
    affectedCount,
    severity,
    severities: [severity],
    baseline: priority,
    category: 'ON_PAGE',
    unverifiedCount: 0,
    findingCount: 2,
    population: 'successful HTML pages',
    limitations: [],
    sampleIndex: 0,
    sampleMessage: 'Test',
    rationale: 'Test',
  };
}

const items = [
  issue('SHORT_TITLE', 'P4', 100, 'INFO'),
  issue('CONFLICTING_INDEXABILITY', 'P1', 1, 'MEDIUM'),
  {
    ...issue('HREFLANG_RECIPROCITY', 'P2', 2, 'MEDIUM'),
    category: 'INTERNATIONAL_SEO',
    severities: ['INFO', 'MEDIUM'],
  },
  issue('MISSING_PAGE_TITLE', 'P2', 5, 'MEDIUM'),
];

it('sorts priority ties by reach and supports a separate count order without mutating input', () => {
  expect(visibleIssues(items, defaults).map((i) => i.affectedCount)).toEqual([1, 5, 2, 100]);
  expect(visibleIssues(items, { ...defaults, sort: 'affected' }).map((i) => i.affectedCount)).toEqual([
    100, 5, 2, 1,
  ]);
  expect(items[0].priority).toBe('P4');
});

it('combines search, priority, category and all recorded severities', () => {
  expect(visibleIssues(items, { ...defaults, search: ' indexability directives ' })).toEqual([items[1]]);
  expect(
    visibleIssues(items, {
      ...defaults,
      search: 'hreflang_rec',
      priority: 'P2',
      severity: 'INFO',
      category: 'INTERNATIONAL_SEO',
    }),
  ).toEqual([items[2]]);
  expect(visibleIssues(items, { ...defaults, severity: 'MEDIUM', priority: 'P4' })).toEqual([]);
});

it('counts group members once and keeps link targets separate from source pages', () => {
  const rule = 'DUPLICATE_PAGE_TITLE';
  const finding = { key: { rule, source: 'origin' }, message: '', evidence: { urls: ['a', 'b'] } };
  expect(affectedUrls([finding, finding], { rule, groupedUrls: true })).toEqual(['a', 'b']);
  expect(
    affectedUrls([{ ...finding, key: { rule: 'BROKEN_INTERNAL_LINK', source: 'a', target: 'b' } }], {
      rule: 'BROKEN_INTERNAL_LINK',
      groupedUrls: false,
    }),
  ).toEqual(['a']);
});
