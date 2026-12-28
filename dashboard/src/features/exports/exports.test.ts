import {
  redirectReview,
  languageSummary,
  assessment,
  policyReview,
  redirectGroups,
  languageLinks,
} from './pdfEvidence';
import { auditStamp, pdfBasename } from './pdfFilename';
import { pageLabel, pdfPlan, urlReferences } from './pdfPlan';
import { expect, it } from 'vitest';
import { strFromU8, unzipSync } from 'fflate';
import { auditTables, comparisonTable, csv, type AuditExport } from './data';
import { workbook } from './workbook';
import { generate } from './generate';
import { buildProfessionalReport } from '../reports/professional';

const source = 'https://example.org/';
const urls = Array.from({ length: 1000 }, (_, i) => source + i);
const input: AuditExport = {
  format: 'json',
  priority: '',
  details: { client: 'Test', website: '' },
  dataset: 'Affected URLs',
  report: {
    schemaVersion: 1,
    startUrl: source,
    coverage: {
      discoveryTruncated: true,
      queueTruncated: false,
      discoveredUrls: urls.length,
      urls: urls.map((url) => ({
        url,
        state: 'FETCHED',
        statusCode: 200,
        html: {
          title: '=1+1',
          metaRobots: ['noindex'],
          hreflang: [{ language: 'en', target: source }],
          internalLinks: [source],
        },
      })),
    },
    findings: [
      { key: { rule: 'DUPLICATE_PAGE_TITLE', source }, evidence: { urls }, message: 'Duplicate title' },
    ],
  },
  plan: {
    limitations: [],
    issues: [
      {
        rule: 'DUPLICATE_PAGE_TITLE',
        priority: 'P3',
        baseline: 'P3',
        groupedUrls: true,
        affectedCount: urls.length,
        sampleIndex: 0,
        findingCount: 1,
        unverifiedCount: 0,
        sampleMessage: 'Duplicate title',
        severities: ['LOW'],
        limitations: [],
        population: 'pages',
        rationale: 'Test',
      },
    ],
  },
};

it('guards formula prefixes, control characters and CSV delimiters', async () => {
  const values = ['=1', '+1', '-1', '@SUM()', '  ＝1', '\u200B@x', '\tcmd', '\ncmd', ' ＋2', '－2', '＠x'];
  const result = await csv({ headers: ['Value'], rows: [...values, 'a,"b"\nc'].map((v) => [v]) }).text();
  for (const text of values) expect(result).toContain(`"'${text}"\r\n`);
  expect(result).toContain('"a,""b""\nc"\r\n');
});

it('uses inert strings, escapes XML and preserves long values split at Unicode boundaries', async () => {
  const large = 'x'.repeat(31999) + '😀' + 'a'.repeat(900);
  const bytes = await workbook({
    Test: { headers: ['Text'], rows: [['=1+1'], ['<f>&'], [large]] },
  }).arrayBuffer();
  const files = unzipSync(new Uint8Array(bytes));
  const sheet = strFromU8(files['xl/worksheets/sheet1.xml']);
  expect(sheet).not.toContain('<f>');
  expect(sheet).toContain('=1+1</t>');
  expect(sheet).toContain('&lt;f&gt;&amp;');
  expect(sheet).toContain('See Long values');
  expect(strFromU8(files['xl/worksheets/sheet2.xml'])).toContain('😀');
});

it('keeps every affected URL, current guidance, limitations and historical link evidence', async () => {
  const result = JSON.parse(await (await generate(input)).text());
  expect(result.actions[0].urls).toHaveLength(3);
  expect(result.actions[0].example.verification.length).toBeGreaterThan(0);
  expect(result.tables['Affected URLs'].rows.map((r: string[]) => r[2])).toEqual(urls);
  expect(result.tables['Internal links'].rows).toHaveLength(1000);
  expect(result.tables.Hreflang.rows[0]).toEqual([urls[0], 'en', source, null]);
  expect(result.tables.Indexability.rows[0][2]).toBe('Noindex');
  expect(result.notes.join()).toContain('truncated');
  const filtered = JSON.parse(await (await generate({ ...input, priority: 'P1' })).text());
  expect(filtered.sections).toEqual([]);
  expect(filtered.tables.Findings.rows).toEqual([]);
  expect(filtered.tables.Metadata.rows).toHaveLength(urls.length + 1); // includes the seed
});

it('rejects oversized fan-out and keeps origin warnings in comparison CSV', () => {
  const model = buildProfessionalReport(input.report, input.plan);
  const report = {
    ...input.report,
    coverage: {
      ...input.report.coverage,
      urls: [{ url: source, state: 'FETCHED' as const, html: { internalLinks: Array(100001).fill(source) } }],
    },
  };
  expect(() => auditTables({ ...input, report, format: 'csv', dataset: 'Internal links' }, model)).toThrow(
    'budget',
  );
  const table = comparisonTable({
    format: 'csv',
    before: source,
    after: 'https://other.test',
    warnings: [],
    comparison: {
      originMismatch: { before: source, after: 'https://other.test' },
      changes: [
        {
          status: 'RESOLVED',
          message: 'Resolved',
          key: { rule: 'NOINDEX', source, target: '', qualifier: '' },
        },
      ],
    },
  });
  expect(table.rows[0].at(-1)).toContain('different origins');
});

it('separates mixed evidence within a rule without leaking examples between groups', () => {
  const report = {
    ...input.report,
    findings: [0, 1, 1].map((i) => ({
      key: { rule: 'DUPLICATE_PAGE_TITLE', source: urls[i] },
      message: 'Duplicate title',
      evidence: { urls: [urls[i]], outcome: i ? 'CONFIRMED' : 'UNVERIFIED' },
    })),
  };
  const plan = {
    ...input.plan,
    issues: [
      {
        ...input.plan.issues[0],
        findingCount: 3,
        unverifiedCount: 1,
        limitations: ['Coverage is partial.', '1 unverified checks included in the counts.'],
      },
    ],
  };
  const result = pdfPlan(buildProfessionalReport(report, plan), report);
  expect(result.confirmed[0].limitations).toEqual([
    'Coverage is partial.',
    '1 unverified check is reported separately under Further investigation.',
  ]);
  expect(result.investigations[0].limitations).toContain(
    'These checks are excluded from confirmed findings.',
  );
  expect(result.confirmed[0]).toMatchObject({ count: 2, affected: 1, urls: [urls[1]] });
  expect(result.investigations[0]).toMatchObject({
    count: 1,
    confirmed: 2,
    urls: [urls[0]],
    kind: 'Investigate',
  });
  expect([...result.categories.values()]).toEqual([2]);
});

it('decodes only multilingual display characters and preserves exact multilingual destinations', () => {
  const link = source + 'ar/%D8%B4%2Fabc?q=a%20b#fragment';
  expect(pageLabel(link)).toEqual({ link, label: source + 'ar/ش%2Fabc?q=a%20b#fragment' });
  const long = source + 'x'.repeat(500);
  expect(pageLabel(long)?.link).toBe(long);
  expect(pageLabel(long)?.label.length).toBeLessThan(65);
  expect(pageLabel('javascript:alert(1)')).toBeUndefined();
  expect(pageLabel('https://user:secret@example.org/')).toBeUndefined();
});

// Reproduce the Clinicana acceptance counts without committing client URLs or report data.
it('keeps 884 unverified checks out of the 153 confirmed observations and priority chart', () => {
  const groups: [string, number, number][] = [
    ['IMAGE_MISSING_ALT', 28, 28],
    ['MISSING_CANONICAL', 4, 4],
    ['NOINDEX', 4, 4],
    ['EMPTY_INTERNAL_LINK_ANCHOR', 7, 3],
    ['MISSING_META_DESCRIPTION', 3, 3],
    ['HREFLANG_RECIPROCITY', 884, 222],
    ['LONG_TITLE', 52, 52],
    ['LONG_META_DESCRIPTION', 37, 37],
    ['SHORT_META_DESCRIPTION', 9, 9],
    ['SHORT_TITLE', 9, 9],
  ];
  const findings: AuditExport['report']['findings'] = [];
  const issues = groups.map(([rule, findingCount, affectedCount], index) => {
    const sampleIndex = findings.length;
    const verify = rule === 'HREFLANG_RECIPROCITY';
    for (let i = 0; i < findingCount; i++)
      findings.push({
        key: { rule, source: urls[i % affectedCount], target: urls[i] },
        message: verify ? 'target not verified' : rule,
      });
    return {
      ...input.plan.issues[0],
      rule,
      findingCount,
      affectedCount,
      groupedUrls: false,
      sampleIndex,
      priority: index < 5 ? ('P3' as const) : ('P4' as const),
      unverifiedCount: verify ? findingCount : 0,
    };
  });
  const report = { ...input.report, findings };
  const model = buildProfessionalReport(report, { issues, limitations: [] });
  const result = pdfPlan(model, report);
  expect(model.unverified).toBe(884);
  expect(result.confirmed.reduce((n, e) => n + e.count, 0)).toBe(153);
  expect(result.confirmed.map((e) => e.priority)).toEqual([
    'P3',
    'P3',
    'P3',
    'P3',
    'P3',
    'P4',
    'P4',
    'P4',
    'P4',
  ]);
  expect(result.investigations).toHaveLength(1);
  expect(result.investigations[0]).toMatchObject({ affected: 222, count: 884, confirmed: 0 });
});

it('names PDF downloads after the website with a safe domain fallback', () => {
  expect(pdfBasename('Clinicana', source)).toBe('Clinicana_audit');
  expect(pdfBasename('  ', 'https://www.example.co.uk/blog?q=1')).toBe('example.co.uk_audit');
  expect(pdfBasename('../Test: Site/', source)).toBe('Test_Site_audit');
  expect(pdfBasename('عيادة', source)).toBe('عيادة_audit');
  expect(pdfBasename('', 'invalid')).toBe('Website_audit');
  expect(new TextEncoder().encode(pdfBasename('站'.repeat(120), source) + '.pdf').length).toBeLessThan(256);
});

it('uses the recorded UTC audit time and reserves filename space for the optional stamp', () => {
  const stamp = auditStamp('2026-12-24T01:03:25.123+03:00', '2026-12-23T20:00:00Z');
  expect(pdfBasename('Clinicana', source, stamp)).toBe('Clinicana_audit_2026-12-23_22-03-25Z');
  expect(auditStamp(null, '2026-12-23T22:03:25Z')).toBe(stamp);
  expect(auditStamp('invalid', undefined)).toBe('');
  expect(new TextEncoder().encode(pdfBasename('站'.repeat(120), source, stamp) + '.pdf').length).toBeLessThan(
    256,
  );
});

it('preserves conflicting fetched evidence in URL tables without exporting an arbitrary status', () => {
  const entries = [
    { url: source, state: 'FETCHED' as const, statusCode: 200 },
    { url: 'https://EXAMPLE.ORG:443/', state: 'FETCHED' as const, statusCode: 404 },
  ];
  const report = { ...input.report, coverage: { ...input.report.coverage, urls: entries } };
  const tables = auditTables({ ...input, report }, buildProfessionalReport(report, input.plan));
  for (const name of ['URL evidence', 'Metadata', 'Indexability']) {
    expect(tables[name].rows).toHaveLength(1);
    expect(tables[name].rows[0].at(-1)).toEqual(entries);
  }
  expect(tables.Indexability.rows[0].slice(0, 3)).toEqual([source, 'Conflicting responses', 'Unknown']);
});

it('assigns stable full-address references when both ends of PDF labels coincide', () => {
  const refs = urlReferences();
  const url = (id: string) => source + 'category/'.repeat(24) + id + '?variant=' + 'z'.repeat(90);
  const peers = [url('red'), url('blue')];
  expect(pageLabel(peers[0], peers)?.label).toContain('red');
  expect(pageLabel(peers[1], peers)?.label).toContain('blue');
  const first = refs.describe(url('red'));
  expect(first?.label).not.toBe(refs.describe(url('blue'))?.label);
  expect(refs.describe(url('red'))).toEqual(first);
  expect([...refs.entries.keys()]).toEqual([url('red'), url('blue')]);
});

it('keeps exact URL spellings in CSV, JSON and workbook evidence', async () => {
  const addresses = ['red', 'blue'].map(
    (id) => source + 'folder/'.repeat(32) + '%D8%B4//?id=' + id + '%2Fdetail#part',
  );
  const report = {
    ...input.report,
    coverage: {
      ...input.report.coverage,
      urls: addresses.map((url) => ({ url, state: 'FETCHED' as const, statusCode: 200 })),
    },
  };
  const request = { ...input, report, dataset: 'URL evidence' as const };
  const csvText = await (await generate({ ...request, format: 'csv' })).text();
  const jsonText = await (await generate({ ...request, format: 'json' })).text();
  const xlsx = await generate({ ...request, format: 'xlsx' });
  const xml = Object.values(unzipSync(new Uint8Array(await xlsx.arrayBuffer())))
    .map((bytes) => strFromU8(bytes))
    .join('');
  for (const address of addresses) {
    expect(csvText).toContain(address);
    expect(jsonText).toContain(address);
    expect(xml).toContain(address);
  }
});

it('separates reference-only URLs from unvisited crawl records', () => {
  const report = {
    ...input.report,
    coverage: {
      ...input.report.coverage,
      discoveredUrls: 2,
      urls: [input.report.coverage.urls[0], { url: urls[1], state: 'UNVISITED' as const }],
    },
  };
  const tables = auditTables({ ...input, report }, buildProfessionalReport(report, input.plan));
  const rows = tables['URL evidence'].rows;
  expect(rows.find((r) => r[0] === source)?.slice(-2)).toEqual(['Reference only', 'Yes']);
  expect(rows.find((r) => r[0] === urls[1])?.slice(-2)).toEqual(['Crawl coverage', '—']);
  expect(tables.Summary.rows).toContainEqual(['URL evidence · reference only', 1]);
  expect(tables.Summary.rows).toContainEqual(['Discovered', 2]);
});

it('distinguishes file-like paths from failed requests and missing HTML evidence', () => {
  const report = {
    ...input.report,
    coverage: {
      ...input.report.coverage,
      urls: [
        { url: source + 'a.XLS?download', state: 'FETCHED' as const, statusCode: 200 },
        { url: source + 'a.pdf', state: 'FETCH_ERROR' as const },
        { url: source + 'page', state: 'FETCHED' as const, statusCode: 200 },
      ],
    },
  };
  const model = buildProfessionalReport(report, input.plan);
  expect(model.unknownReasons).toEqual({
    'Fetched without HTML · .xls path': 1,
    'No HTML evidence recorded': 1,
  });
  expect(model.health.failed).toBe(1);
});

it('joins only overlapping policy decisions and keeps audit counts and P1 precedence', () => {
  const rules = ['MISSING_CANONICAL', 'NOINDEX', 'CANONICAL_LOOP'];
  const findings = rules.map((rule) => ({ key: { rule, source: source + 'awards/winner' }, message: rule }));
  const report = { ...input.report, findings };
  const issues = rules.map((rule, sampleIndex) => ({
    ...input.plan.issues[0],
    rule,
    sampleIndex,
    groupedUrls: false,
    priority: sampleIndex === 2 ? ('P1' as const) : ('P3' as const),
  }));
  const { confirmed } = pdfPlan(buildProfessionalReport(report, { issues, limitations: [] }), report);
  expect(confirmed).toHaveLength(3);
  expect(policyReview(confirmed).actions.map((e) => e.rule)).toEqual(['CANONICAL_LOOP', 'NOINDEX']);
  expect(
    assessment(
      confirmed.filter((e) => e.priority !== 'P1'),
      true,
      0,
      0,
    ),
  ).toContain('Ask the client');
  findings[0].key.source = source + 'other';
  expect(policyReview(confirmed).actions).toHaveLength(3);
});

it('groups every redirect source and distinguishes verified ends, missing hops and loops', () => {
  const rows = [source, urls[2]].map((u) => ({
    key: { source: u, target: urls[0], rule: 'INTERNAL_LINK_REDIRECT' },
    message: '',
  }));
  const report = {
    ...input.report,
    coverage: {
      ...input.report.coverage,
      urls: [
        { url: urls[0], state: 'FETCHED' as const, statusCode: 301, effectiveRedirectTarget: urls[1] },
        { url: urls[1], state: 'FETCHED' as const, statusCode: 302, effectiveRedirectTarget: urls[3] },
      ],
    },
  };
  expect(redirectGroups(rows, report)).toEqual([
    {
      sources: new Set([source, urls[2]]),
      target: urls[0],
      url: urls[3],
      status: 'Last known · final unverified',
    },
  ]);
  report.coverage.urls[1].effectiveRedirectTarget = urls[0];
  expect(redirectGroups(rows, report)[0].status).toContain('Loop');
  report.coverage.urls[1].statusCode = 200;
  expect(redirectGroups(rows, report)[0]).toMatchObject({ url: urls[1], status: 'Final · HTTP 200' });
});

it('keeps paired language evidence and strips only the exact report origin', () => {
  const refs = urlReferences(source);
  const target = source + '/fr/?a=%2F';
  expect(refs.describe(target)).toEqual({ label: '//fr/?a=%2F', link: target });
  expect(refs.describe('https://fr.example.org/')?.label).toBe('https://fr.example.org/');
  expect(
    languageLinks([{ key: { source, rule: 'HREFLANG_RECIPROCITY', qualifier: 'fr', target }, message: '' }]),
  ).toEqual([{ source, target, language: 'fr' }]);
});

it('shows three redirect examples and requires repeated observed paths for navigation guidance', () => {
  const targets = [source + '/news/', source + '/products/'];
  const pages = urls
    .slice(0, 10)
    .map((url) => ({ url, state: 'FETCHED' as const, statusCode: 200, html: { internalLinks: targets } }));
  const report = { ...input.report, coverage: { ...input.report.coverage, urls: pages } };
  const rows = pages.slice(0, 9).flatMap((page) =>
    targets.map((target) => ({
      key: { source: page.url, target, rule: 'INTERNAL_LINK_REDIRECT' },
      message: '',
    })),
  );
  const review = redirectReview(rows, report);
  expect(review.groups[0].examples).toEqual(urls.slice(0, 3));
  expect(review.groups[0].reach).toContain('9 of 10 pages');
  expect(review.summary).toContain('18 of 18');
  expect(review.headline).toContain('navigation template');
  expect(redirectReview(rows.slice(0, 6), report).headline).toBe('');
  pages[0].html.internalLinks = [];
  expect(redirectReview(rows, report).headline).toBe('');
});

it('separates pending hreflang checks in the PDF overview', () => {
  const { confirmed } = pdfPlan(buildProfessionalReport(input.report, input.plan), input.report);
  const entry = { ...confirmed[0], rule: 'HREFLANG_RECIPROCITY', count: 2 };
  expect(languageSummary([entry], [{ ...entry, count: 1 }])).toContain(
    '2 confirmed hreflang findings, check return links (1 additional check remains unverified)',
  );
  expect(languageSummary([], [entry])).not.toContain('confirmed');
  expect(languageSummary([], [])).toBe('');
});
