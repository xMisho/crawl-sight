import { expect, it } from 'vitest';
import { strFromU8, unzipSync } from 'fflate';
import { auditTables, comparisonTable, csv, type AuditExport } from './data';
import { workbook } from './workbook';
import { generate } from './generate';
import { buildProfessionalReport } from '../reports/professional';

const source = 'https://example.org/';
const urls = Array.from({ length: 1000 }, (_, i) => source + i);
const input: AuditExport = {
  format: 'json', priority: '', details: { client: 'Test', website: '' }, dataset: 'Affected URLs',
  report: { schemaVersion: 1, startUrl: source,
    coverage: { discoveryTruncated: true, queueTruncated: false, discoveredUrls: urls.length,
      urls: urls.map(url => ({ url, state: 'FETCHED', statusCode: 200,
        html: { title: '=1+1', metaRobots: ['noindex'], hreflang: [{ language: 'en', target: source }], internalLinks: [source] } })) },
    findings: [{ key: { rule: 'DUPLICATE_PAGE_TITLE', source }, evidence: { urls }, message: 'Duplicate title' }] },
  plan: { limitations: [], issues: [{
    rule: 'DUPLICATE_PAGE_TITLE', priority: 'P3', baseline: 'P3', groupedUrls: true, affectedCount: urls.length,
    sampleIndex: 0, findingCount: 1, unverifiedCount: 0, sampleMessage: 'Duplicate title', severities: ['LOW'],
    limitations: [], population: 'pages', rationale: 'Test',
  }] },
};

it('guards formula prefixes, control characters and CSV delimiters', async () => {
  const values = ['=1', '+1', '-1', '@SUM()', '  ＝1', '\u200B@x', '\tcmd', '\ncmd', ' ＋2', '－2', '＠x'];
  const result = await csv({ headers: ['Value'], rows: [...values, 'a,"b"\nc'].map(v => [v]) }).text();
  for (const text of values) expect(result).toContain(`"'${text}"\r\n`);
  expect(result).toContain('"a,""b""\nc"\r\n');
});

it('uses inert strings, escapes XML and preserves long values split at Unicode boundaries', async () => {
  const large = 'x'.repeat(31999) + '😀' + 'a'.repeat(900);
  const bytes = await workbook({ Test: { headers: ['Text'], rows: [['=1+1'], ['<f>&'], [large]] } }).arrayBuffer();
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
  const report = { ...input.report, coverage: { ...input.report.coverage, urls: [
    { url: source, state: 'FETCHED' as const, html: { internalLinks: Array(100001).fill(source) } },
  ] } };
  expect(() => auditTables({ ...input, report, format: 'csv', dataset: 'Internal links' }, model)).toThrow('budget');
  const table = comparisonTable({ format: 'csv', before: source, after: 'https://other.test', warnings: [],
    comparison: { originMismatch: { before: source, after: 'https://other.test' },
      changes: [{ status: 'RESOLVED', message: 'Resolved', key: { rule: 'NOINDEX', source, target: '', qualifier: '' } }] } });
  expect(table.rows[0].at(-1)).toContain('different origins');
});
