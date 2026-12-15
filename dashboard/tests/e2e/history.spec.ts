import { execFile, spawn } from 'node:child_process';
import type { ChildProcess } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { once } from 'node:events';
import { promisify } from 'node:util';
import { expect, test } from '@playwright/test';
import type { Page } from '@playwright/test';

const docker = promisify(execFile);
const origin = 'http://127.0.0.1:8772';
const fixtureSite = 'http://127.0.0.1:8773/';

async function startServer(dbPort: string, password: string, fixed: boolean) {
  const server = spawn('java', [
    '-Dloader.path=../backend/target/test-classes',
    '-Dloader.main=com.crawlsight.api.jobs.BrowserCrawlFixture',
    '-Dfixture.api.port=8772', '-Dfixture.site.port=8773', '-Dfixture.postgres=true',
    `-Dfixture.fixed=${fixed}`,
    '-cp', '../backend/target/crawl-sight-0.6.0.jar', 'org.springframework.boot.loader.launch.PropertiesLauncher',
  ], { env: { ...process.env, SPRING_DATASOURCE_URL: `jdbc:postgresql://127.0.0.1:${dbPort}/postgres`,
    SPRING_DATASOURCE_USERNAME: 'postgres', SPRING_DATASOURCE_PASSWORD: password } });
  let output = '';
  server.stdout.on('data', chunk => { output += chunk; });
  server.stderr.on('data', chunk => { output += chunk; });
  try {
    await expect.poll(async () => {
      if (server.exitCode !== null) throw new Error(output);
      try { return (await fetch(origin + '/api/v1/status')).ok; } catch { return false; }
    }, { timeout: 25000 }).toBe(true);
    return server;
  } catch (error) {
    await stopServer(server);
    throw error;
  }
}

async function stopServer(server?: ChildProcess) {
  if (server && server.exitCode === null && server.signalCode === null) {
    const exited = once(server, 'exit');
    const force = setTimeout(() => server.kill('SIGKILL'), 6000);
    try { server.kill(); await exited; } finally { clearTimeout(force); }
  }
}

async function crawl(page: Page, pageLimit: string) {
  await page.getByRole('button', { name: 'New crawl' }).click();
  await page.getByLabel('Website URL').fill(fixtureSite);
  await page.getByLabel('Maximum pages').fill(pageLimit);
  await page.getByLabel('Request delay (ms)').fill('100');
  await page.getByRole('button', { name: 'Start crawl' }).click();
  const report = page.getByRole('link', { name: 'Open audit report' });
  await expect(report).toBeVisible({ timeout: 15000 });
  const href = await report.getAttribute('href');
  if (!href) throw new Error('Expected saved report link.');
  return href.split('/').at(-1)!;
}

test('PostgreSQL history survives restart, shows trends, compares evidence, and deletes an audit', async ({ page }) => {
  test.setTimeout(120000);
  const password = randomUUID();
  const { stdout } = await docker('docker', ['run', '--rm', '-d', '-p', '127.0.0.1::5432',
    '-e', `POSTGRES_PASSWORD=${password}`, 'postgres:17-alpine'], { timeout: 30000 });
  const container = stdout.trim();
  let server: ChildProcess | undefined;
  const violations: string[] = [];
  page.on('console', message => {
    if (message.type() === 'error' && /content.security.policy/i.test(message.text())) violations.push(message.text());
  });
  try {
    const port = (await docker('docker', ['port', container, '5432/tcp'])).stdout.trim().split(':').at(-1)!;
    await expect.poll(async () => {
      try {
        await docker('docker', ['exec', container, 'pg_isready', '-h', '127.0.0.1'], { timeout: 3000 });
        return true;
      } catch { return false; }
    }, { timeout: 15000 }).toBe(true);

    server = await startServer(port, password, false);
    await page.goto(origin + '/dashboard/');
    const first = await crawl(page, '2');
    await stopServer(server);
    server = await startServer(port, password, true);
    await page.goto(origin + '/dashboard/');
    await expect(page.getByRole('heading', { name: 'Latest completed audit' })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Inspect findings' })).toHaveAttribute('href', `/dashboard/reports/${first}`);
    await expect(page.getByRole('heading', { name: 'Saved websites' })).toBeVisible();
    await expect(page.getByText('Confirmed findings')).toBeVisible();
    await page.getByRole('link', { name: 'View all websites' }).click();
    await expect(page).toHaveURL(origin + '/dashboard/websites');
    await expect(page.getByRole('link', { name: fixtureSite.replace(/\/$/, ''), exact: true })).toBeVisible();
    await page.getByRole('link', { name: 'Browse audit history' }).click();
    await expect(page).toHaveURL(/\/dashboard\/websites\/[a-f0-9-]+$/);
    const websitePath = new URL(page.url()).pathname;
    await expect(page.getByRole('link', { name: 'Open latest report' })).toHaveAttribute('href', `/dashboard/reports/${first}`);
    await page.getByRole('link', { name: 'Open latest report' }).click();
    await expect(page.getByRole('button', { name: 'Missing page title', exact: true })).toBeVisible();

    const overview = page.getByRole('navigation', { name: 'Workspace', exact: true }).getByRole('link', { name: 'Overview' });
    await overview.click();
    await expect(page.getByRole('link', { name: 'Inspect findings' })).toHaveAttribute('href', `/dashboard/reports/${first}`);
    const newSummary = page.waitForResponse(async response => response.ok()
      && /\/api\/v1\/history\/websites\/[^/]+\/summary$/.test(response.url())
      && (await response.json()).jobId !== first);
    const second = await crawl(page, '3');
    await overview.click();
    await expect(page.getByRole('link', { name: 'Inspect findings' })).toHaveAttribute('href', `/dashboard/reports/${second}`);
    expect((await (await newSummary).json()).jobId).toBe(second);
    await page.goto(origin + websitePath);
    await expect(page.getByRole('table', { name: 'Audit trend values' }).locator('tbody tr')).toHaveCount(2);
    await expect(page.getByText('Crawl budgets or coverage counts differ across these audits.')).toBeVisible();
    await expect(page.locator('.trend-charts .recharts-cartesian-grid')).toHaveCount(2);
    const desktop = page.viewportSize()!;
    await page.setViewportSize({ width: 320, height: 780 });
    await expect(page.locator('.trend-charts .recharts-cartesian-grid')).toHaveCount(2);
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
    await page.setViewportSize(desktop);
    expect(violations).toEqual([]);

    const table = page.getByRole('table', { name: 'Website audit history' });
    await table.getByRole('row').filter({ hasText: 'Page limit 3' }).getByRole('link', { name: 'Compare', exact: true }).click();
    await page.getByLabel('Before report').selectOption(first);
    await expect(page.getByLabel('After report')).toHaveValue(second);
    await expect(page.getByText('The audits used different crawl budgets.')).toBeVisible();
    await page.getByLabel('Outcome', { exact: true }).selectOption('RESOLVED');
    const changes = page.getByRole('table', { name: 'Audit comparison changes' });
    await changes.getByRole('button', { name: 'Missing page title', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Before and after evidence' })).toBeVisible();
    await expect(page.getByRole('region', { name: 'After evidence' }).getByText('Fixture', { exact: true })).toBeVisible();

    await page.goto(origin + websitePath);
    await table.getByRole('row').filter({ hasText: 'Page limit 2' }).getByRole('button', { name: 'Delete audit' }).click();
    await page.getByRole('button', { name: 'Confirm deletion' }).click();
    await expect(table.getByRole('row').filter({ hasText: 'Page limit 2' })).toHaveCount(0);
    await page.goto(origin + `/dashboard/reports/${first}`);
    await expect(page.getByText('This audit expired or was deleted.')).toBeVisible();
  } finally {
    await stopServer(server);
    await docker('docker', ['rm', '-f', container]).catch(() => undefined);
  }
});
