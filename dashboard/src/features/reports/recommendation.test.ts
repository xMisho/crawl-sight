import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { decodeReport, type AuditFinding, type AuditReport } from '../../api/reports';
import { buildRecommendation, recommendationText } from './recommendation';
import registry from './recommendations.json';

const source = 'https://example.org/';
const report: AuditReport = {
  schemaVersion: 1,
  startUrl: source,
  findings: [],
  coverage: {
    discoveryTruncated: false,
    queueTruncated: false,
    discoveredUrls: 1,
    urls: [{ url: source, state: 'FETCHED', statusCode: 200, html: {} }],
  },
};
function finding(rule: string, evidence?: Record<string, unknown>): AuditFinding {
  return { key: { source, rule }, message: rule, evidence };
}

describe('recommendations', () => {
  it('provides complete structured guidance for every rule', () => {
    expect(Object.keys(registry)).toHaveLength(52);
    for (const item of Object.values(registry)) {
      expect(item.steps.length).toBeGreaterThanOrEqual(2);
      expect(item.verification.length).toBeGreaterThan(0);
      expect(item.caveats.length).toBeGreaterThan(0);
      for (const text of Object.values(item).flat()) expect(text.trim()).not.toBe('');
    }
  });

  it('derives stable recommendations from a published legacy audit without modifying it', () => {
    const raw = readFileSync(
      new URL('../../../../backend/src/test/resources/audit-v0.8.0.json', import.meta.url),
      'utf8',
    );
    const audit = decodeReport(JSON.parse(raw)).report;
    const before = JSON.stringify(audit);
    const derive = () => audit.findings.map((f) => buildRecommendation(f, audit));
    const results = derive();
    expect(results).toEqual(derive());
    expect(JSON.stringify(audit)).toBe(before);
    expect(results.find((r) => r.rule === 'SHORT_TITLE')?.context).toContain('Character count · 4');
    expect(results.find((r) => r.rule === 'NOINDEX')?.steps[0]).toContain('HTML robots metadata');
  });

  it('distinguishes unique, duplicated and excluded pages', () => {
    const f = finding('MISSING_CANONICAL', { canonicalDeclarations: [] });
    expect(buildRecommendation(f, report).caveats.join()).toContain('unique page');
    expect(
      buildRecommendation(f, {
        ...report,
        findings: [finding('EXACT_DUPLICATE_CONTENT', { urls: [source] })],
      }).action,
    ).toContain('Matching text');
    expect(
      buildRecommendation(f, {
        ...report,
        coverage: {
          ...report.coverage,
          urls: [{ url: source, state: 'FETCHED', statusCode: 200, xRobotsTags: ['noindex'] }],
        },
      }).action,
    ).toContain('noindex');
  });

  it('checks access intent, throttling and transient errors separately', () => {
    const action = (statusCode: number) =>
      buildRecommendation(finding('BROKEN_INTERNAL_LINK', { statusCode }), report).action;
    expect(action(403)).toContain('private');
    expect(action(429)).toContain('rate limits');
    expect(action(503)).toContain('persists');
    expect(action(404)).toContain('restore');
  });

  it('defers changes for uncertain, unobserved and unknown findings', () => {
    for (const f of [
      finding('HREFLANG_RECIPROCITY', { outcome: 'UNVERIFIED' }),
      { ...finding('HREFLANG_RECIPROCITY'), message: 'target not verified' },
      finding('POTENTIAL_ORPHAN_PAGE', { incomingPages: 0 }),
      finding('NOINDEX'),
      finding('constructor', { count: 2 }),
    ]) {
      expect(buildRecommendation(f, report).mode).toBe('verify');
    }
  });

  it('bounds grouped URL previews and clipboard size', () => {
    const urls = Array.from({ length: 10000 }, (_, i) => source + 'x'.repeat(600) + i);
    const r = buildRecommendation(finding('DUPLICATE_PAGE_TITLE', { urls }), report);
    expect(r.related).toHaveLength(5);
    expect(recommendationText(r).length).toBeLessThan(4096);
    expect(recommendationText(r)).toContain('10000 grouped URLs');
  });
});

it('uses source metadata and distinguishes unvisited alternates from confirmed exclusions', () => {
  const target = source + 'tr';
  const sample: AuditReport = {
    ...report,
    coverage: {
      ...report.coverage,
      urls: [
        {
          url: source,
          state: 'FETCHED',
          statusCode: 200,
          html: { title: 'İstanbul   Clinic', hreflang: [{}] },
        },
        { url: target, state: 'UNVISITED' },
      ],
    },
  };
  expect(buildRecommendation(finding('SHORT_TITLE'), sample).context).toContain(
    'Observed title · İstanbul Clinic',
  );
  const alternate = finding('HREFLANG_RECIPROCITY', { outcome: 'UNVERIFIED' });
  alternate.key.target = target;
  expect(buildRecommendation(alternate, sample).context).toContain('Alternate evidence · Unvisited');
});
