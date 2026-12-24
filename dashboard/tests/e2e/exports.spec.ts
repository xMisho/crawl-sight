import { download } from './auditWorkflow';
import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';
import { strFromU8, unzipSync } from 'fflate';

test('historical audit downloads four local formats with shared names and filtered data', async ({
  page,
}, info) => {
  const report = JSON.parse(
    readFileSync(new URL('../../../backend/src/test/resources/audit-v0.8.0.json', import.meta.url), 'utf8'),
  );
  const endpoint = '**/api/v1/jobs/*/report';
  const issues = report.findings.map(
    (finding: { key: { rule: string }; message: string }, sampleIndex: number) => ({
      rule: finding.key.rule,
      priority: sampleIndex ? 'P3' : 'P2',
      baseline: 'P3',
      sampleIndex,
      sampleMessage: finding.message,
      affectedCount: 1,
      findingCount: 1,
      groupedUrls: false,
      unverifiedCount: 0,
      population: 'pages',
      limitations: [],
      rationale: 'Example rationale',
      severities: ['LOW'],
    }),
  );
  await page.route(endpoint, (route) => route.fulfill({ json: report }));
  await page.route(endpoint + '/action-plan', (route) =>
    route.fulfill({ json: { issues, limitations: [] } }),
  );
  await page.goto('/dashboard/reports/c6a67cc8-f22d-41de-9f09-52993c44fb50');
  await page.getByRole('button', { name: 'Professional Report' }).click();
  await page.getByLabel('Client name').fill('Example Client');
  await page.getByLabel('Website name').fill('Example Store');
  const exportsTab = page.getByRole('button', { name: 'Exports', exact: true });
  await exportsTab.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('combobox', { name: 'Export format' })).toHaveCount(1);
  await expect(page.locator('.audit-export button[aria-pressed]')).toHaveCount(0);
  await expect(page.getByLabel('Client name')).toHaveValue('Example Client');
  for (const format of ['pdf', 'xlsx', 'csv', 'json']) {
    await page.getByLabel('Export format').selectOption(format);
    if (format === 'csv') await page.getByLabel('Issue priority').selectOption('P2');
    const file = await download(page, format.toUpperCase());
    await file.saveAs(info.outputPath('audit.' + format));
    const bytes = readFileSync(await file.path());
    if (format === 'pdf') {
      expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');
      expect(bytes.toString('latin1').trimEnd().endsWith('%%EOF')).toBe(true);
    } else if (format === 'xlsx') {
      const entries = unzipSync(bytes);
      expect(strFromU8(entries['xl/worksheets/sheet1.xml'])).toContain('Example Store');
      expect(Object.keys(entries).filter((k) => k.startsWith('xl/worksheets/'))).toHaveLength(10);
    } else if (format === 'csv') {
      expect(bytes.toString()).toContain('"P2"');
      expect(bytes.toString()).not.toContain('"P3"');
    } else {
      const data = JSON.parse(bytes.toString());
      expect(data.actions).toHaveLength(1);
      expect(data.actions[0].example.verification.length).toBeGreaterThan(0);
    }
  }
});
