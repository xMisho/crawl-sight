import { getDocument } from 'pdfjs-dist/legacy/build/pdf.mjs';
import { download, pdfPages, verifyAuditWorkflow } from './auditWorkflow';
import { strFromU8, unzipSync } from 'fflate';
import { checkLimits } from './reportLimits';
import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';

const registry = JSON.parse(
  readFileSync(new URL('../../src/features/reports/recommendations.json', import.meta.url), 'utf8'),
);
const job = 'c6a67cc8-f22d-41de-9f09-52993c44fb50';
const sample = JSON.parse(
  readFileSync(new URL('../../../demo/reports/full/before.json', import.meta.url), 'utf8'),
);
const path = `/dashboard/reports/${job}`;
const endpoint = `**/api/v1/jobs/${job}/report`;

test('real browser submits a crawl to the test-only backend and inspects its saved report', async ({
  page,
}) => {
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
  await verifyAuditWorkflow(page, 'http://127.0.0.1:8769/');
  await page.getByRole('button', { name: 'Architecture', exact: true }).click();
  await expect(page.getByRole('table', { name: 'Internal links' })).toContainText('Private');
  await page.getByRole('button', { name: /Center .*private/ }).click();
  await page.getByRole('button', { name: 'Incoming' }).click();
  await expect(page.getByRole('table', { name: 'Internal links' })).toContainText('Private');
  await page.reload();
  await expect(finding).toBeVisible();
});

test('filters, sorts, paginates, and preserves inspection through refresh', async ({ page }) => {
  await page.route(endpoint, (route) => route.fulfill({ json: sample }));
  await page.goto(path);
  const findings = page.getByRole('table', { name: 'Audit findings' });
  await page
    .getByRole('navigation', { name: 'Pagination' })
    .first()
    .getByRole('button', { name: 'Next' })
    .click();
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
  await page.route(endpoint, (route) => {
    if (mode === 'outage')
      return route.fulfill({ status: 503, json: { code: 'OFFLINE', message: 'Storage is offline.' } });
    if (mode === 'expired')
      return route.fulfill({ status: 404, json: { code: 'JOB_NOT_FOUND', message: 'Missing audit.' } });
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
  await page.route(endpoint, (route) => route.fulfill({ json: sample }));
  await page.goto(path + '?outcome=unverified');
  await page.getByRole('button', { name: 'Hreflang reciprocity', exact: true }).click();
  await expect(page.getByRole('region', { name: 'Finding evidence' })).toBeFocused();
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
});

test('report headline shows coverage and desktop navigation stays visible with evidence', async ({
  page,
}) => {
  await page.setViewportSize({ width: 1280, height: 760 });
  await page.route(endpoint, (route) => route.fulfill({ json: sample }));
  await page.goto(path + '?outcome=unverified');
  const fetched = sample.coverage.urls.filter((entry: { state: string }) => entry.state === 'FETCHED').length;
  await expect(
    page.getByText(`${fetched} fetched of ${sample.coverage.discoveredUrls} discovered`),
  ).toBeVisible();

  const search = page.getByLabel('Search findings');
  const select = page.getByLabel('Verification', { exact: true });
  expect((await search.boundingBox())?.height).toBe((await select.boundingBox())?.height);
  const table = page.getByRole('table', { name: 'Audit findings' });
  await expect(table.getByRole('columnheader', { name: 'Target / qualifier' })).toBeVisible();
  const finding = sample.findings.find(
    (entry: { evidence?: { outcome?: string } }) => entry.evidence?.outcome === 'UNVERIFIED',
  );
  const target = new URL(finding.key.target);
  await expect(table.getByText(target.pathname, { exact: true })).toBeVisible();
  await expect(table.getByText(finding.evidence.language, { exact: true })).toBeVisible();
  await select.selectOption('');
  await table.locator('tbody').getByRole('button').first().click();

  const investigation = page.getByRole('heading', { name: 'Findings', exact: true });
  await investigation.evaluate((element) =>
    window.scrollTo(0, window.scrollY + element.getBoundingClientRect().top + 100),
  );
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
    url: 'https://example.test/product/' + i,
    state: 'FETCHED',
    statusCode: i === 9999 ? 404 : 200,
    html: { title: 'Product ' + i, metaDescription: 'A'.repeat(400) },
  }));
  await page.route(endpoint, (route) => {
    requests++;
    return route.fulfill({
      json: { ...sample, findings: [], coverage: { ...sample.coverage, discoveredUrls: urls.length, urls } },
    });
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

test('packaged memory API rejects oversize output and recovers under graph load', async ({
  request,
  page,
}) => {
  test.setTimeout(60000);
  const { failed, good } = await checkLimits(
    request,
    'http://127.0.0.1:8770',
    'http://127.0.0.1:8769/',
    false,
  );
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
  let downloads = 0;
  page.on('download', () => downloads++);
  const started = page.waitForEvent('worker');
  await page.getByRole('button', { name: 'Download XLSX' }).click();
  const worker = await started;
  const stopped = new Promise<void>((resolve) => worker.once('close', () => resolve()));
  await page.getByRole('button', { name: 'Cancel export' }).click();
  await stopped;
  expect(downloads).toBe(0);

  const restart = performance.now();
  const file = page.waitForEvent('download', { timeout: 15000 });
  await page.getByRole('button', { name: 'Download XLSX' }).click();
  const exported = readFileSync(await (await file).path());
  console.log({ xlsxBytes: exported.length, restartToDownloadMs: Math.round(performance.now() - restart) });
  expect(downloads).toBe(1);
  const workbook = unzipSync(exported);
  expect(strFromU8(workbook['xl/workbook.xml'])).toContain('Long values');
  // Reassemble the continuation cells in sheet order, including the short final fragment.
  const longValues = strFromU8(workbook['xl/worksheets/sheet11.xml']);
  const headings = await page.evaluate((xml) => {
    const sheet = new DOMParser().parseFromString(xml, 'application/xml');
    const cells = new Map<string, string>();
    for (const row of Array.from(sheet.querySelectorAll('row')).slice(1)) {
      const [name, index, column, part, value] = Array.from(row.children, (cell) => cell.textContent ?? '');
      if (name !== 'Metadata' || column !== 'H1') continue;
      const key = name + index + column;
      cells.set(key, (part === '1' ? '' : cells.get(key)) + value);
    }
    return Array.from(cells.values(), (value) => JSON.parse(value)[0] === 'x'.repeat(480000));
  }, longValues);
  expect(headings).toEqual(Array(17).fill(true));
  expect(strFromU8(workbook['xl/worksheets/sheet2.xml'])).toContain('MISSING_PAGE_TITLE');
  for (const format of ['csv', 'json']) {
    await page.getByLabel('Export format').selectOption(format);
    if (format === 'csv')
      await page.getByRole('combobox', { name: 'Dataset', exact: true }).selectOption('Metadata');
    const start = performance.now();
    const result = readFileSync(await (await download(page, format.toUpperCase())).path());
    console.log({ format, bytes: result.length, elapsedMs: Math.round(performance.now() - start) });
    const text = result.toString();
    expect(text.split('x'.repeat(480000))).toHaveLength(18);
    if (format === 'json') expect(JSON.parse(text).tables.Metadata.rows.length).toBeGreaterThanOrEqual(17);
  }
});

test('Action Plan bounds issues and affected URLs on a narrow screen and handles empty data', async ({
  page,
}) => {
  const rules = [
    'MISSING_PAGE_TITLE',
    'MISSING_H1',
    'MISSING_CANONICAL',
    'SHORT_TITLE',
    'MULTIPLE_H1',
    'LONG_TITLE',
    'MULTIPLE_TITLES',
    'MISSING_HTML_LANGUAGE',
    'IMAGE_MISSING_ALT',
    'MISSING_META_DESCRIPTION',
    'NOINDEX',
  ];
  const urls = Array.from({ length: 21 }, (_, i) => ({
    url: 'https://example.test/article/' + i,
    state: 'FETCHED',
    statusCode: 200,
  }));
  const findings = rules.flatMap((rule) =>
    urls.map(({ url }) => ({
      key: { rule, source: url },
      category: 'ON_PAGE',
      severity: 'MEDIUM',
      message: 'Test observation',
    })),
  );
  const issues = rules.map((rule, i) => ({
    rule,
    category: 'ON_PAGE',
    severity: 'MEDIUM',
    severities: ['MEDIUM'],
    groupedUrls: false,
    baseline: 'P2',
    priority: 'P2',
    findingCount: 21,
    unverifiedCount: 0,
    affectedCount: 21,
    eligibleCount: 21,
    affectedPercent: 100,
    population: 'pages',
    sampleIndex: i * 21,
    sampleMessage: 'Test observation',
    rationale: 'Test',
    limitations: [],
  }));
  let empty = false;
  await page.route(endpoint, (route) =>
    route.fulfill({
      json: {
        ...sample,
        findings: empty ? [] : findings,
        coverage: { ...sample.coverage, urls, discoveredUrls: urls.length },
      },
    }),
  );
  await page.route(endpoint + '/action-plan', (route) =>
    route.fulfill({
      json: {
        issues: empty ? [] : issues,
        limitations: ['Crawl coverage is incomplete.'],
      },
    }),
  );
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

test('professional report preserves historical evidence, shares the plan and prints only the report', async ({
  page,
}) => {
  let downloads = 0;
  let plans = 0;
  const legacy = JSON.parse(
    readFileSync(new URL('../../../backend/src/test/resources/audit-v0.8.0.json', import.meta.url), 'utf8'),
  );
  const index = legacy.findings.findIndex((f: { key: { rule: string } }) => f.key.rule === 'SHORT_TITLE');
  const finding = legacy.findings[index];
  await page.route(endpoint, (route) => {
    downloads++;
    return route.fulfill({ json: { ...legacy, findings: [finding], architecture: null } });
  });
  await page.route(endpoint + '/action-plan', (route) => {
    plans++;
    return route.fulfill({
      json: {
        issues: [
          {
            rule: 'SHORT_TITLE',
            priority: 'P4',
            baseline: 'P4',
            sampleIndex: 0,
            sampleMessage: finding.message,
            affectedCount: 1,
            findingCount: 1,
            groupedUrls: false,
            unverifiedCount: 0,
            population: 'pages with a title',
            limitations: [],
            rationale: 'Length alone is advisory.',
            severities: ['INFO'],
          },
        ],
        limitations: [],
      },
    });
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
  await expect(report).toContainText('1 confirmed finding · 0 unverified checks');
  expect(await report.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true);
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

test('catalog audit exports every prioritized issue and multilingual client details', async ({
  page,
  request,
}, info) => {
  test.setTimeout(120000);
  const origin = 'http://127.0.0.1:8770';
  const jobs = origin + '/api/v1/jobs';
  const accepted = await request.post(jobs, {
    data: { url: 'http://127.0.0.1:8769/catalog/', maxPages: 350, delayMillis: 100 },
  });
  expect(accepted.status()).toBe(202);
  const { id } = await accepted.json();
  const job = jobs + '/' + id;
  await expect
    .poll(async () => (await (await request.get(job)).json()).state, { timeout: 80000 })
    .toBe('COMPLETED');
  const raw = await (await request.get(job + '/report')).body();
  const report = JSON.parse(raw.toString());
  const plan = await (await request.get(job + '/report/action-plan')).json();
  console.log({
    urls: report.coverage.urls.length,
    rules: plan.issues.length,
    findings: report.findings.length,
    bytes: raw.length,
  });
  expect(report.coverage.urls.length).toBeGreaterThanOrEqual(310);
  expect(plan.issues.length).toBeGreaterThanOrEqual(24);
  await page.goto(origin + '/dashboard/reports/' + id);
  await page.getByRole('button', { name: 'Exports', exact: true }).click();
  await page.getByLabel('Client name').fill('التدقيق الفني · 网站审计');
  await page.getByLabel('Website name').fill('İstanbul Şişli Çığ Özgür');
  const file = await download(page, 'PDF');
  expect(file.suggestedFilename()).toBe('İstanbul_Şişli_Çığ_Özgür_audit.pdf');
  await file.saveAs(info.outputPath('catalog.pdf'));
  const bytes = readFileSync(await file.path());
  const pages = await pdfPages(bytes);
  const text = pages.join(' ');
  expect(text).toContain('İstanbul Şişli Çığ Özgür');
  expect(bytes.toString('latin1')).toContain('/Subtype /Image');
  let confirmed = 0,
    investigations = 0;
  for (const issue of plan.issues) {
    const title = issue.priority + ' ' + registry[issue.rule].label;
    if (issue.findingCount > issue.unverifiedCount) {
      confirmed++;
      expect(text).toContain(title);
    } else expect(text).not.toContain(title);
    if (issue.unverifiedCount) investigations++;
  }
  expect(text.match(/How to verify/g) ?? []).toHaveLength(confirmed);
  expect(text.match(/Further investigation required/g) ?? []).toHaveLength(investigations);
  await page.getByLabel('Export format').selectOption('xlsx');
  const book = await download(page, 'XLSX');
  await book.saveAs(info.outputPath('catalog.xlsx'));
  const sheets = unzipSync(readFileSync(await book.path()));
  expect(strFromU8(sheets['xl/worksheets/sheet1.xml'])).toContain('التدقيق الفني · 网站审计');
  expect(strFromU8(sheets['xl/worksheets/sheet4.xml']).match(/<row /g)).toHaveLength(
    report.findings.length + 1,
  );
});

test('cancel a running catalog crawl without exposing a partial report', async ({ request, page }) => {
  const origin = 'http://127.0.0.1:8770';
  const jobs = origin + '/api/v1/jobs';
  const accepted = await request.post(jobs, {
    data: { url: 'http://127.0.0.1:8769/catalog/', maxPages: 350, delayMillis: 200 },
  });
  expect(accepted.status()).toBe(202);
  const { id } = await accepted.json();
  const job = jobs + '/' + id;
  await expect
    .poll(async () => (await (await request.get(job)).json()).progress.attemptedPages)
    .toBeGreaterThan(1);
  await page.goto(origin + '/dashboard/crawls/' + id);
  await page.getByRole('button', { name: 'Cancel crawl' }).click();
  const start = performance.now();
  await page.getByRole('button', { name: 'Confirm cancellation' }).click();
  await expect.poll(async () => (await (await request.get(job)).json()).state).toBe('CANCELLED');
  console.log({ cancellationObservedMs: Math.round(performance.now() - start) });
  for (const path of ['/report', '/report/action-plan', '/report/architecture']) {
    expect((await request.get(job + path)).status()).toBe(409);
  }
  await page.reload();
  await expect(page.getByRole('link', { name: 'Open audit report' })).toHaveCount(0);
});

test('audit section history preserves deep-linked finding filters', async ({ page }) => {
  await page.route(endpoint, (route) => route.fulfill({ json: sample }));
  await page.goto(path + '?outcome=unverified');
  const views = page.getByRole('navigation', { name: 'Audit views' });
  const crumbs = page.getByRole('navigation', { name: 'Breadcrumb' });
  await views.getByRole('button', { name: 'Action Plan' }).click();
  await expect(crumbs.locator('[aria-current]')).toHaveText('Action Plan');
  await views.getByRole('button', { name: 'URL Explorer' }).click();
  await expect(views.getByRole('button', { name: 'URL Explorer' })).toHaveAttribute('aria-pressed', 'true');
  await expect(crumbs.locator('[aria-current]')).toHaveText('URL Explorer');
  await page.goBack();
  await expect(crumbs.locator('[aria-current]')).toHaveText('Action Plan');
  await page.goForward();
  await expect(crumbs.locator('[aria-current]')).toHaveText('URL Explorer');
  await crumbs.getByRole('link', { name: 'Audit report' }).click();
  await expect(page.getByLabel('Verification', { exact: true })).toHaveValue('unverified');
});

test('review an issue, investigate matching findings and inspect the source URL', async ({
  page,
  request,
}) => {
  const origin = 'http://127.0.0.1:8770';
  const jobs = origin + '/api/v1/jobs';
  const source = 'http://127.0.0.1:8769/';
  const { id } = await (
    await request.post(jobs, { data: { url: source, maxPages: 3, delayMillis: 100 } })
  ).json();
  await expect
    .poll(async () => (await (await request.get(jobs + '/' + id)).json()).state, { timeout: 15000 })
    .toBe('COMPLETED');
  await page.goto(origin + '/dashboard/reports/' + id);
  await page.getByRole('button', { name: 'Review issue', exact: true }).click();
  await expect(page.locator('.plan-detail')).toBeFocused();
  await page.getByRole('button', { name: 'View matching findings' }).click();
  await expect(page.getByRole('heading', { name: 'Findings', exact: true })).toBeFocused();
  await page.locator('.finding-select').first().click();
  await page.getByRole('button', { name: 'Inspect source URL' }).click();
  await expect(page.getByRole('dialog')).toContainText(source);
  await page.keyboard.press('Escape');
  await page.goBack();
  await expect(page.getByRole('button', { name: 'Inspect source URL' })).toBeVisible();
});

test('all seven views fit desktop, tablet and phone widths in both themes', async ({ page }) => {
  test.setTimeout(60000);
  await page.emulateMedia({ reducedMotion: 'reduce' });
  const long = 'https://example.test/' + 'x'.repeat(500);
  await page.route(endpoint, (route) => route.fulfill({ json: { ...sample, startUrl: long } }));
  await page.route(endpoint + '/action-plan', (route) =>
    route.fulfill({ json: { issues: [], limitations: [] } }),
  );
  await page.goto(path);
  const tabs = page.getByRole('navigation', { name: 'Audit views' });
  for (const theme of ['dark', 'light']) {
    if (theme === 'light') await page.getByRole('button', { name: 'Switch to light theme' }).click();
    for (const name of [
      'Findings',
      'Action Plan',
      'URL Explorer',
      'Sitemaps',
      'Architecture',
      'Professional Report',
      'Exports',
    ]) {
      await tabs.getByRole('button', { name, exact: true }).click();
      await expect(page.locator('main .skeleton')).toHaveCount(0);
      for (const width of [1440, 768, 320]) {
        await page.setViewportSize({ width, height: 820 });
        expect(await page.evaluate(() => document.documentElement.scrollWidth), theme + ' ' + name).toBe(
          width,
        );
      }
    }
  }
});

test('server page boundary blocks one over before submission and admits the exact cap', async ({ page }) => {
  const base = 'http://127.0.0.1:8770';
  const url = 'http://127.0.0.1:8769/';
  const { maxPages } = await (await page.request.get(base + '/api/v1/jobs/limits')).json();
  const submissions: number[] = [];
  page.on('request', (request) => {
    if (request.method() === 'POST' && request.url() === base + '/api/v1/jobs')
      submissions.push(request.postDataJSON().maxPages);
  });
  await page.goto(base + '/dashboard/');
  await page.getByRole('button', { name: 'New crawl' }).click();
  await expect(page.getByText(/Server limits ·/)).toBeVisible();
  await page.getByLabel('Website URL').fill(url);
  await page.getByLabel('Request delay (ms)').fill('100');
  const pages = page.getByLabel('Maximum pages');
  const submit = page.getByRole('button', { name: 'Start crawl' });
  await pages.fill(String(maxPages + 1));
  await submit.click();
  await expect(pages).toBeFocused();
  await expect(pages).toHaveAccessibleDescription(new RegExp(maxPages + ' or fewer'));
  expect(submissions).toEqual([]);
  const rejected = await page.request.post(base + '/api/v1/jobs', {
    data: { url, delayMillis: 100, maxPages: maxPages + 1 },
  });
  expect(rejected.status()).toBe(400);
  expect(await rejected.json()).toMatchObject({
    code: 'INVALID_CRAWL_CONFIGURATION',
    message: expect.stringContaining('up to ' + maxPages + ' pages'),
  });
  await pages.fill(String(maxPages));
  await expect(pages).toHaveAttribute('aria-invalid', 'false');
  await submit.click();
  await expect(page.getByRole('link', { name: 'Open audit report' })).toBeVisible({ timeout: 15000 });
  expect(submissions).toEqual([maxPages]);
});

for (const count of [30, 52])
  test('PDF pagination and two-way navigation for ' + count + ' issue groups', async ({ page }) => {
    const rules = Object.keys(registry).slice(0, count);
    expect(rules).toHaveLength(count);
    const source = 'https://example.test/ar/' + encodeURIComponent('زراعة-الشعر') + '?ref=a%2Fb#test';
    const findings = rules.map((rule) => ({
      key: { rule, source },
      message: 'Observation',
      severity: 'MEDIUM',
      category: 'ON_PAGE',
      evidence: { length: 71, threshold: 60 },
    }));
    const issues = rules.map((rule, sampleIndex) => ({
      rule,
      sampleIndex,
      sampleMessage: 'Observation',
      baseline: 'P3',
      priority: 'P3',
      severities: ['MEDIUM'],
      groupedUrls: false,
      population: 'pages',
      affectedCount: 1,
      findingCount: 1,
      unverifiedCount: 0,
      rationale: 'Review the observed condition on this page.',
      limitations: ['Only one URL was inspected.'],
    }));
    await page.route(endpoint, (r) => r.fulfill({ json: { ...sample, findings } }));
    await page.route(endpoint + '/action-plan', (r) => r.fulfill({ json: { issues, limitations: [] } }));
    await page.goto(path);
    await page.getByRole('button', { name: 'Exports', exact: true }).click();
    const file = await download(page, 'PDF');
    const task = getDocument({ data: new Uint8Array(readFileSync(await file.path())) });
    try {
      const doc = await task.promise;
      const outline = await doc.getOutline();
      expect(outline.map((item) => item.title)).toEqual([
        'Technical SEO audit',
        'Executive assessment',
        'Scope and coverage',
        'Prioritized action plan',
        'Detailed findings',
        'Technical appendix',
        'Verification checklist',
      ]);
      const plan = (await doc.getDestination('plan'))!;
      const start = (await doc.getPageIndex(plan[0])) + 1;
      const destinations = new Set<string>();
      let tables = 0,
        details = 0;
      for (let index = start; index <= doc.numPages; index++) {
        const pdfPage = await doc.getPage(index);
        const text = (await pdfPage.getTextContent()).items
          .map((item) => ('str' in item ? item.str : ''))
          .join(' ')
          .replace(/\s+/g, ' ');
        const links = await pdfPage.getAnnotations();
        if (links.some((link) => link.dest?.startsWith('issue'))) {
          tables++;
          expect(text).toContain('Priority Decision Recommended action URLs');
          for (const link of links) if (link.dest) destinations.add(link.dest);
        }
        if (text.includes('Return to action plan')) {
          const dest = (await doc.getDestination('issue' + details++))!;
          expect((await doc.getPageIndex(dest[0])) + 1).toBe(index);
          expect(links.some((link) => link.dest === 'plan')).toBe(true);
          expect(links.some((link) => link.unsafeUrl === source)).toBe(true);
          for (const phrase of [
            'زراعة',
            'الشعر',
            'How to verify',
            issues[0].rationale,
            issues[0].limitations[0],
            'Character count',
            'Configured threshold',
          ])
            expect(text).toContain(phrase);
        }
      }
      expect(tables).toBeGreaterThan(1);
      // The same URL has both signals in this fixture, so one decision covers both rules.
      const paired = rules.includes('NOINDEX') && rules.includes('MISSING_CANONICAL');
      expect(destinations.size).toBe(count - Number(paired));
      expect(details).toBe(count - Number(paired));
    } finally {
      await task.destroy();
    }
  });

test('overflowing evidence and depth bars support keyboard scrolling and graph labels include visible text', async ({
  page,
}) => {
  const source = sample.startUrl + 'source/'.repeat(50);
  const target = sample.startUrl + 'destination/'.repeat(35);
  const finding = { ...sample.findings[0], key: { ...sample.findings[0].key, source, target } };
  await page.route(endpoint, (route) =>
    route.fulfill({
      json: {
        ...sample,
        findings: [finding],
        architecture: {
          incomplete: false,
          truncated: false,
          seeds: [sample.startUrl],
          pages: [],
          summary: {},
          depthDistribution: { 0: 1, 1: 3, 2: 8, 3: 4, 4: 2 },
        },
      },
    }),
  );
  await page.route(endpoint + '/architecture?*', (route) =>
    route.fulfill({
      json: {
        total: 1,
        hasMore: false,
        items: [{ source: sample.startUrl, target, occurrences: 1, emptyOccurrences: 0, anchors: [] }],
      },
    }),
  );
  await page.setViewportSize({ width: 320, height: 800 });
  await page.goto(path);
  for (const column of [2, 3]) {
    const url = page.locator('.findings-card tbody td:nth-child(' + column + ') code').first();
    await expect(url).toHaveAttribute('tabindex', '0');
    await url.focus();
    await page.keyboard.press('ArrowDown');
    await expect.poll(() => url.evaluate((el) => el.scrollTop)).toBeGreaterThan(0);
  }
  await page.getByRole('button', { name: 'Architecture', exact: true }).click();
  const chart = page.getByRole('region', { name: 'Crawl depth distribution' });
  await expect(chart).toHaveAttribute('tabindex', '0');
  await chart.focus();
  await page.keyboard.press('ArrowRight');
  await expect.poll(() => chart.evaluate((el) => el.scrollLeft)).toBeGreaterThan(0);
  const node = page.locator('.neighborhood g[role=button]').first();
  await expect(node).toHaveAccessibleName('Center ' + (await node.locator('text').textContent()));
  await expect(node).toHaveAccessibleDescription(target);
  await page.setViewportSize({ width: 1440, height: 900 });
  await expect(chart).not.toHaveAttribute('tabindex', '0');
});

test('long page references preserve distinct paths, query values and exact PDF destinations', async ({
  page,
}, info) => {
  const urls = ['red', 'blue'].map(
    (color) =>
      'https://example.test/' +
      'collection/'.repeat(8) +
      color +
      '//item/?variant=' +
      'x'.repeat(48) +
      '&ref=a%2Fb',
  );
  const rule = 'LONG_TITLE';
  const title = 'تقنية السفير لزراعة الشعر في تركيا 2026: شفرات (أقلام) السفير والتكلفة';
  const findings = urls.map((source) => ({
    key: { rule, source },
    message: 'Long title',
    severity: 'MEDIUM',
    category: 'ON_PAGE',
  }));
  const issues = [
    {
      rule,
      sampleIndex: 0,
      sampleMessage: 'Long title',
      baseline: 'P2',
      priority: 'P2',
      severities: ['MEDIUM'],
      groupedUrls: false,
      population: 'pages',
      affectedCount: 2,
      findingCount: 2,
      unverifiedCount: 0,
      rationale: 'Review these two pages.',
      limitations: [],
    },
  ];
  await page.route(endpoint, (r) =>
    r.fulfill({
      json: {
        ...sample,
        findings,
        coverage: {
          ...sample.coverage,
          discoveredUrls: 2,
          urls: urls.map((url) => ({ url, state: 'FETCHED', statusCode: 200, html: { title } })),
        },
      },
    }),
  );
  await page.route(endpoint + '/action-plan', (r) => r.fulfill({ json: { issues, limitations: [] } }));
  await page.goto(path);
  await expect(page.locator('.url-ending')).toHaveCount(2);
  await expect(page.locator('.url-ending').filter({ hasText: 'red//item' })).toHaveCount(1);
  await expect(page.locator('.url-ending').filter({ hasText: 'blue//item' })).toHaveCount(1);
  await page.getByRole('button', { name: 'Exports', exact: true }).click();
  const file = await download(page, 'PDF');
  await file.saveAs(info.outputPath('url-examples.pdf'));
  const task = getDocument({ data: new Uint8Array(readFileSync(await file.path())) });
  const doc = await task.promise;
  try {
    const links = new Set<string>();
    let text = '';
    for (let i = 1; i <= doc.numPages; i++) {
      const pdfPage = await doc.getPage(i);
      for (const a of await pdfPage.getAnnotations()) links.add(a.unsafeUrl);
      text += (await pdfPage.getTextContent()).items.map((item) => ('str' in item ? item.str : '')).join('');
    }
    expect(text.replace(/\s+/g, ' ')).toContain(title);

    expect(text).not.toContain('\u0000');
    for (const url of urls) {
      expect(links.has(url)).toBe(true);
      expect(text.replace(/\s/g, '')).toContain(url);
    }
    for (const id of ['U01', 'U02']) expect(text.split(id).length).toBeGreaterThanOrEqual(3);
  } finally {
    await task.destroy();
  }
});
