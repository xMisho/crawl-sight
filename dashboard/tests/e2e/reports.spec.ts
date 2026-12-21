import { unzipSync, strFromU8 } from 'fflate';
import { checkLimits } from './reportLimits';
import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';

const registry = JSON.parse(readFileSync(new URL('../../src/features/reports/recommendations.json', import.meta.url), 'utf8'));
const job = 'c6a67cc8-f22d-41de-9f09-52993c44fb50';
const sample = JSON.parse(readFileSync(new URL('../../../demo/reports/full/before.json', import.meta.url), 'utf8'));
const path = `/dashboard/reports/${job}`;
const endpoint = `**/api/v1/jobs/${job}/report`;

test('real browser submits a crawl to the test-only backend and inspects its saved report', async ({ page }) => {
  await page.goto('http://127.0.0.1:8770/dashboard/');
  await page.getByRole('button', { name: 'New crawl' }).click();
  await page.getByLabel('Website URL').fill('http://127.0.0.1:8769/');
  await page.getByLabel('Maximum pages').fill('3');
  await page.getByLabel('Request delay (ms)').fill('100');
  await page.getByText('XML sitemap discovery').click();
  await page.getByLabel('Discover sitemaps').check();
  await page.getByRole('button', { name: 'Start crawl' }).click();
  const report = page.getByRole('link', { name: 'Open audit report' });
  await expect(report).toBeVisible({ timeout: 15000 });
  await expect(page.getByRole('region', { name: 'Crawl progress' })).toContainText('1 · limit 3');
  await report.click();
  await expect(page.getByRole('heading', { name: 'Audit report', exact: true })).toBeVisible();
  const finding = page.getByRole('button', { name: 'Missing page title', exact: true });
  await expect(finding).toBeVisible();
  await finding.click();
  await expect(page.getByText('Add a descriptive, nonblank title', { exact: false })).toBeVisible();
  await page.getByText('Remediation steps and verification').click();
  await expect(page.locator('.recommendation ol')).toContainText('title template');
  await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
  await page.getByRole('button', { name: 'Copy recommendation' }).click();
  await expect(page.getByText('Copied', { exact: true })).toBeVisible();
  expect(await page.evaluate(() => navigator.clipboard.readText())).toContain('MISSING_PAGE_TITLE');
  const coverage = page.getByRole('table', { name: 'Crawl coverage' });
  await expect(coverage.getByText('Blocked by robots.txt')).toBeVisible();
  const download = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download JSON report' }).click();
  const file = await download;
  expect(file.suggestedFilename()).toMatch(/^audit-.*\.json$/);
  const reportUrl = new URL(page.url());
  reportUrl.pathname = reportUrl.pathname.replace('/dashboard/reports/', '/api/v1/jobs/') + '/report';
  reportUrl.search = '';
  const response = await page.request.get(reportUrl.href);
  expect(response.ok()).toBe(true);
  expect(readFileSync(await file.path())).toEqual(await response.body());
  await page.getByRole('button', { name: 'Action Plan', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'SEO Action Plan' })).toBeVisible();
  const catalogue = await (await page.request.get('/api/v1/rules')).json();
  expect(catalogue.map((r: { id: string }) => r.id).sort()).toEqual(Object.keys(registry).sort());
  await page.getByLabel('Search issues').fill('MISSING_CANONICAL');
  await page.locator('.plan-row').click();
  await expect(page.locator('.plan-detail')).toContainText('Why P3?');
  await expect(page.locator('.plan-detail')).toContainText('No canonical declarations found.');
  await page.getByText('Remediation steps and verification').click();
  await expect(page.locator('.recommendation')).toContainText('unique page');
  await page.evaluate(() => Object.defineProperty(navigator, 'clipboard', { value: undefined }));
  await page.getByRole('button', { name: 'Copy recommendation' }).click();
  await expect(page.locator('.recommendation textarea')).toHaveValue(/MISSING_CANONICAL/);
  await page.getByLabel('Search issues').fill('MISSING_PAGE_TITLE');
  await page.getByRole('button', { name: 'P4', exact: true }).click();
  await expect(page.getByText('No matching issues')).toBeVisible();
  await page.getByRole('button', { name: 'P2', exact: true }).click();
  await page.getByRole('combobox', { name: 'Severity', exact: true }).selectOption('MEDIUM');
  await page.getByRole('combobox', { name: 'SEO category' }).selectOption('ON_PAGE');
  await page.getByRole('combobox', { name: 'Sort issues' }).selectOption('affected');
  await page.getByRole('button', { name: /Missing page title/ }).click();
  await expect(page.getByText('Why P2?')).toBeVisible();
  await expect(page.getByText('Representative evidence')).toBeVisible();
  await page.getByRole('button', { name: /Open in URL Explorer/ }).click();
  await expect(page.getByRole('dialog')).toContainText('http://127.0.0.1:8769/');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'URL Explorer' }).click();
  await page.getByLabel('Search URLs').fill('private');
  await page.getByRole('button', { name: /8769.*private/ }).click();
  await expect(page.getByRole('dialog')).toContainText('SKIPPED_ROBOTS');
  await page.keyboard.press('Escape');
  await page.getByRole('button', { name: 'Sitemaps', exact: true }).click();
  await expect(page.getByRole('table', { name: 'Documents' })).toContainText('sitemap.xml');
  await page.getByRole('button', { name: 'Architecture', exact: true }).click();
  await expect(page.getByRole('table', { name: 'Internal links' })).toContainText('Private');
  await page.getByRole('button', { name: /Center .*private/ }).click();
  await page.getByRole('button', { name: 'Incoming' }).click();
  await expect(page.getByRole('table', { name: 'Internal links' })).toContainText('Private');
  await page.reload();
  await expect(finding).toBeVisible();
});

test('filters, sorts, paginates, and preserves inspection through refresh', async ({ page }) => {
  await page.route(endpoint, route => route.fulfill({ json: sample }));
  await page.goto(path);
  const findings = page.getByRole('table', { name: 'Audit findings' });
  await page.getByRole('navigation', { name: 'Pagination' }).first().getByRole('button', { name: 'Next' }).click();
  await expect(page).toHaveURL(/page=2/);
  await findings.getByRole('button', { name: 'Severity' }).click();
  await expect(page).toHaveURL(/sort=severity%3Aasc/);
  await page.getByLabel('Verification', { exact: true }).selectOption('unverified');
  await expect(findings.getByRole('row')).toHaveCount(2);
  await findings.getByRole('button', { name: 'Hreflang reciprocity', exact: true }).first().click();
  await expect(page.getByRole('heading', { name: 'How to verify' })).toBeVisible();
  await page.reload();
  await expect(page.getByLabel('Verification', { exact: true })).toHaveValue('unverified');
  await expect(page.getByRole('heading', { name: 'How to verify' })).toBeVisible();
  await page.getByLabel('Filter by URL').fill('not-in-report');
  await expect(page.getByRole('heading', { name: 'No matching findings' })).toBeVisible();
});

test('reports schema errors and exposes failed downloads and removed reports', async ({ page }) => {
  let mode: 'invalid' | 'valid' | 'outage' | 'expired' = 'invalid';
  await page.route(endpoint, route => {
    if (mode === 'outage') return route.fulfill({ status: 503, json: { code: 'OFFLINE', message: 'Storage is offline.' } });
    if (mode === 'expired') return route.fulfill({ status: 404, json: { code: 'JOB_NOT_FOUND', message: 'Missing audit.' } });
    return route.fulfill({ json: mode === 'invalid' ? { schemaVersion: 9 } : sample });
  });
  await page.goto(path);
  await expect(page.getByRole('alert')).toContainText('Expected schema v1');
  mode = 'valid';
  await page.getByRole('button', { name: 'Retry connection' }).click();
  const download = page.getByRole('button', { name: 'Download JSON report' });
  await expect(download).toBeVisible();
  mode = 'outage';
  await download.click();
  await expect(page.getByRole('alert')).toContainText('Download failed. Storage is offline.');
  mode = 'expired';
  await download.click();
  await expect(page.getByText('This audit expired or was deleted.')).toBeVisible();
  await expect(download).toHaveCount(0);
});

test('on a narrow viewport selecting a finding moves focus to the evidence', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 780 });
  await page.route(endpoint, route => route.fulfill({ json: sample }));
  await page.goto(path + '?outcome=unverified');
  await page.getByRole('button', { name: 'Hreflang reciprocity', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Finding evidence' })).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
});

test('report headline shows coverage and desktop navigation stays visible with evidence', async ({ page }) => {
  await page.setViewportSize({ width: 1280, height: 760 });
  await page.route(endpoint, route => route.fulfill({ json: sample }));
  await page.goto(path + '?outcome=unverified');
  const fetched = sample.coverage.urls.filter((entry: { state: string }) => entry.state === 'FETCHED').length;
  await expect(page.getByText(`${fetched} fetched of ${sample.coverage.discoveredUrls} discovered`)).toBeVisible();

  const search = page.getByLabel('Search findings');
  const select = page.getByLabel('Verification', { exact: true });
  expect((await search.boundingBox())?.height).toBe((await select.boundingBox())?.height);
  const table = page.getByRole('table', { name: 'Audit findings' });
  await expect(table.getByRole('columnheader', { name: 'Target / qualifier' })).toBeVisible();
  const finding = sample.findings.find((entry: { evidence?: { outcome?: string } }) => entry.evidence?.outcome === 'UNVERIFIED');
  const target = new URL(finding.key.target);
  await expect(table.getByText(target.pathname, { exact: true })).toBeVisible();
  await expect(table.getByText(finding.evidence.language, { exact: true })).toBeVisible();
  await select.selectOption('');
  await table.locator('tbody').getByRole('button').first().click();

  const investigation = page.getByRole('heading', { name: 'Findings', exact: true });
  await investigation.evaluate(element => window.scrollTo(0, window.scrollY + element.getBoundingClientRect().top + 100));
  const header = page.getByRole('banner');
  const nav = page.getByRole('navigation', { name: 'Workspace', exact: true });
  const evidence = page.getByRole('region', { name: 'Finding evidence' });
  await expect.poll(async () => (await header.boundingBox())?.y).toBe(0);
  expect((await nav.boundingBox())?.y).toBeGreaterThanOrEqual((await header.boundingBox())!.height);
  expect((await evidence.boundingBox())?.y).toBeGreaterThanOrEqual((await header.boundingBox())!.height);
});

test('large legacy URL lists stay paged and switching sections reuses one report', async ({ page }) => {
  let requests = 0;
  const urls = Array.from({ length: 10000 }, (_, i) => ({
    url: 'https://example.test/product/' + i, state: 'FETCHED', statusCode: i === 9999 ? 404 : 200,
    html: { title: 'Product ' + i, metaDescription: 'A'.repeat(400) },
  }));
  await page.route(endpoint, route => {
    requests++;
    return route.fulfill({ json: { ...sample, findings: [], coverage: { ...sample.coverage, discoveredUrls: urls.length, urls } } });
  });
  await page.goto(path);
  await page.getByRole('button', { name: 'URL Explorer' }).click();
  const table = page.getByRole('table', { name: 'URLs' });
  await expect(table.locator('tbody tr')).toHaveCount(15);
  await page.getByLabel('Sort by').selectOption('Status');
  await page.getByRole('button', { name: 'Ascending' }).click();
  await expect(table.locator('tbody tr').first()).toContainText('9999');
  await page.getByLabel('Filter by').selectOption('Title');
  await page.getByLabel('Search URLs').fill('Product 9999');
  await expect(table.locator('tbody tr')).toHaveCount(1);
  await page.getByRole('button', { name: 'Architecture', exact: true }).click();
  await expect(page.getByText('This audit did not record link architecture.')).toBeVisible();
  expect(requests).toBe(1);
});

test('packaged memory API rejects oversize output and recovers under graph load', async ({ request, page }) => {
  test.setTimeout(60000);
  const { failed, good } = await checkLimits(request, 'http://127.0.0.1:8770', 'http://127.0.0.1:8769/', false);
  await page.goto('http://127.0.0.1:8770/dashboard/crawls/' + failed);
  const alert = page.getByRole('alert');
  await expect(alert.getByRole('heading', { name: 'Report size limit exceeded' })).toBeVisible();
  await expect(alert).toContainText('8 MiB');
  await expect(alert).toContainText('Reduce the page budget or narrow the crawl scope');
  await expect(page.getByRole('link', { name: 'Open audit report' })).toHaveCount(0);
  await page.goto('http://127.0.0.1:8770/dashboard/reports/' + good);
  await page.getByRole('button', { name: 'Professional Report' }).click();
  const report = page.getByRole('article', { name: 'Professional SEO report' });
  await expect(report).toContainText('Affected URLs · 3 of 17 shown');
  await expect(report).toContainText('Remediation roadmap');
  expect(await report.locator('.pro-item').count()).toBeLessThanOrEqual(104);
  await page.getByRole('button', { name: 'Exports', exact: true }).click();
  await page.getByLabel('Export format').selectOption('xlsx');
  const file = page.waitForEvent('download', { timeout: 15000 });
  await page.getByRole('button', { name: 'Download XLSX' }).click();
  const workbook = unzipSync(readFileSync(await (await file).path()));
  expect(strFromU8(workbook['xl/workbook.xml'])).toContain('Long values');
  expect(strFromU8(workbook['xl/worksheets/sheet11.xml']).match(/x{32000}/g)?.length).toBeGreaterThan(200);
  expect(strFromU8(workbook['xl/worksheets/sheet2.xml'])).toContain('MISSING_PAGE_TITLE');
});

test('Action Plan bounds issues and affected URLs on a narrow screen and handles empty data', async ({ page }) => {
  const rules = ['MISSING_PAGE_TITLE', 'MISSING_H1', 'MISSING_CANONICAL', 'SHORT_TITLE', 'MULTIPLE_H1',
    'LONG_TITLE', 'MULTIPLE_TITLES', 'MISSING_HTML_LANGUAGE', 'IMAGE_MISSING_ALT', 'MISSING_META_DESCRIPTION', 'NOINDEX'];
  const urls = Array.from({ length: 21 }, (_, i) => ({ url: 'https://example.test/article/' + i, state: 'FETCHED', statusCode: 200 }));
  const findings = rules.flatMap(rule => urls.map(({ url }) => ({
    key: { rule, source: url }, category: 'ON_PAGE', severity: 'MEDIUM', message: 'Test observation',
  })));
  const issues = rules.map((rule, i) => ({ rule, category: 'ON_PAGE', severity: 'MEDIUM', severities: ['MEDIUM'],
    groupedUrls: false, baseline: 'P2', priority: 'P2', findingCount: 21, unverifiedCount: 0, affectedCount: 21, eligibleCount: 21,
    affectedPercent: 100, population: 'pages', sampleIndex: i * 21, sampleMessage: 'Test observation', rationale: 'Test', limitations: [] }));
  let empty = false;
  await page.route(endpoint, route => route.fulfill({ json: { ...sample, findings: empty ? [] : findings,
    coverage: { ...sample.coverage, urls, discoveredUrls: urls.length } } }));
  await page.route(endpoint + '/action-plan', route => route.fulfill({ json: {
    issues: empty ? [] : issues, limitations: ['Crawl coverage is incomplete.'],
  } }));
  await page.setViewportSize({ width: 320, height: 780 });
  await page.goto(path);
  const button = page.getByRole('button', { name: 'Action Plan', exact: true });
  await button.click();
  await expect(page.locator('.plan-row')).toHaveCount(10);
  await expect(page.getByText('Crawl coverage is incomplete.')).toBeVisible();
  await page.getByRole('button', { name: 'Next' }).click();
  await expect(page.locator('.plan-row')).toHaveCount(1);
  await page.locator('.plan-row').click();
  await expect(page.getByRole('button', { name: /Open in URL Explorer/ })).toHaveCount(10);
  await page.locator('.plan-detail').getByRole('button', { name: 'Next' }).click();
  await expect(page.getByRole('button', { name: /article\/10 / })).toBeVisible();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
  empty = true;
  await page.reload();
  await button.click();
  await expect(page.getByText('No issues recorded')).toBeVisible();
});

test('professional report preserves historical evidence, shares the plan and prints only the report', async ({ page }) => {
  let downloads = 0;
  let plans = 0;
  const legacy = JSON.parse(readFileSync(new URL('../../../backend/src/test/resources/audit-v0.8.0.json', import.meta.url), 'utf8'));
  const index = legacy.findings.findIndex((f: { key: { rule: string } }) => f.key.rule === 'SHORT_TITLE');
  const finding = legacy.findings[index];
  await page.route(endpoint, route => {
    downloads++;
    return route.fulfill({ json: { ...legacy, findings: [finding], architecture: null } });
  });
  await page.route(endpoint + '/action-plan', route => {
    plans++;
    return route.fulfill({ json: { issues: [{
      rule: 'SHORT_TITLE', priority: 'P4', baseline: 'P4', sampleIndex: 0, sampleMessage: finding.message,
      affectedCount: 1, findingCount: 1, groupedUrls: false, unverifiedCount: 0, population: 'pages with a title',
      limitations: [], rationale: 'Length alone is advisory.', severities: ['INFO'],
    }], limitations: [] } });
  });
  await page.setViewportSize({ width: 360, height: 760 });
  await page.goto(path);
  const tab = page.getByRole('button', { name: 'Professional Report' });
  await tab.click();
  await page.getByLabel('Client name').fill('Example Client');
  await page.getByLabel('Website name').fill('Example Store');
  const report = page.getByRole('article', { name: 'Professional SEO report' });
  await expect(report).toContainText('Link architecture was not recorded.');
  await expect(report).toContainText('Character count · 4');
  await expect(report).toContainText('1 of 1 discovered URLs fetched');
  expect(await report.evaluate(el => el.scrollWidth <= el.clientWidth)).toBe(true);
  await page.getByRole('button', { name: 'Action Plan', exact: true }).click();
  await expect(page.locator('.plan-row')).toHaveCount(1);
  await tab.click();
  await page.emulateMedia({ media: 'print' });
  await expect(report).toBeVisible();
  await expect(report).toContainText('Prepared for Example Client');
  await expect(report).toContainText('Example Store');
  await expect(page.locator('nav:visible, button:visible, input:visible')).toHaveCount(0);
  expect([downloads, plans]).toEqual([1, 1]);
});
