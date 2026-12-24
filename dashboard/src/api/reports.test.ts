import { readFileSync } from 'node:fs';
import { expect, it } from 'vitest';
import { decodeReport, isUnverified } from './reports';

const current = JSON.parse(
  readFileSync(new URL('../../../demo/reports/full/before.json', import.meta.url), 'utf8'),
);
const legacy = JSON.parse(
  readFileSync(new URL('../../../demo/reports/before.json', import.meta.url), 'utf8'),
);

it('validates both current and legacy schema-v1 reports', () => {
  expect(decodeReport(current).report.findings.length).toBeGreaterThan(0);
  expect(decodeReport(legacy).report.schemaVersion).toBe(1);
});

it('rejects unsupported versions, malformed findings, and invalid coverage', () => {
  for (const malformed of [
    { ...current, schemaVersion: 2 },
    { ...current, findings: [{ key: { rule: 'MISSING_H1' } }] },
    { ...current, coverage: { ...current.coverage, urls: [{ url: '/', state: 'INVALID' }] } },
  ])
    expect(() => decodeReport(malformed)).toThrow(/expected schema v1/i);
});

it('keeps explicit and legacy unverified hreflang separate from informational findings', () => {
  const report = decodeReport(current).report;
  const unverified = report.findings.find(isUnverified);
  expect(unverified?.evidence?.outcome).toBe('UNVERIFIED');
  if (!unverified) throw new Error('Expected an unverified finding');
  expect(isUnverified({ ...unverified, evidence: undefined })).toBe(true);
  expect(
    isUnverified({ ...unverified, key: { ...unverified.key, rule: 'NOINDEX' }, evidence: undefined }),
  ).toBe(false);
});
