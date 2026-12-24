import pkg from '../../package.json' with { type: 'json' };
import { checkInsightLayouts } from './insightLayouts';
import { verifyAuditWorkflow } from './auditWorkflow';
import { checkLimits, checkReportFailure } from './reportLimits';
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
  const server = spawn(
    'java',
    [
      '-Dloader.path=../backend/target/test-classes',
      '-Dloader.main=com.crawlsight.api.jobs.BrowserCrawlFixture',
      '-Dfixture.api.port=8772',
      '-Dfixture.site.port=8773',
      '-Dfixture.postgres=true',
      `-Dfixture.fixed=${fixed}`,
      '-cp',
      `../backend/target/crawl-sight-${pkg.version}.jar`,
      'org.springframework.boot.loader.launch.PropertiesLauncher',
    ],
    {
      env: {
        ...process.env,
        SPRING_DATASOURCE_URL: `jdbc:postgresql://127.0.0.1:${dbPort}/postgres`,
        SPRING_DATASOURCE_USERNAME: 'postgres',
        SPRING_DATASOURCE_PASSWORD: password,
      },
    },
  );
  let output = '';
  server.stdout.on('data', (chunk) => {
    output += chunk;
  });
  server.stderr.on('data', (chunk) => {
    output += chunk;
  });
  try {
    await expect
      .poll(
        async () => {
          if (server.exitCode !== null) throw new Error(output);
          try {
            return (await fetch(origin + '/api/v1/status')).ok;
          } catch {
            return false;
          }
        },
        { timeout: 25000 },
      )
      .toBe(true);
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
    try {
      server.kill();
      await exited;
    } finally {
      clearTimeout(force);
    }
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

test('PostgreSQL history survives restart, shows trends, compares evidence, and deletes an audit', async ({
  page,
}) => {
  test.setTimeout(120000);
  const password = randomUUID();
  const { stdout } = await docker(
    'docker',
    [
      'run',
      '--rm',
      '-d',
      '-p',
      '127.0.0.1::5432',
      '-e',
      `POSTGRES_PASSWORD=${password}`,
      'postgres:17-alpine',
    ],
    { timeout: 30000 },
  );
  const container = stdout.trim();
  let server: ChildProcess | undefined;
  const violations: string[] = [];
  page.on('console', (message) => {
    if (message.type() === 'error' && /content.security.policy/i.test(message.text()))
      violations.push(message.text());
  });
  try {
    const port = (await docker('docker', ['port', container, '5432/tcp'])).stdout.trim().split(':').at(-1)!;
    await expect
      .poll(
        async () => {
          try {
            await docker('docker', ['exec', container, 'pg_isready', '-h', '127.0.0.1'], { timeout: 3000 });
            return true;
          } catch {
            return false;
          }
        },
        { timeout: 15000 },
      )
      .toBe(true);

    server = await startServer(port, password, false);
    await page.goto(origin + '/dashboard/');
    const first = await crawl(page, '2');
    await stopServer(server);
    server = await startServer(port, password, true);
    await page.goto(origin + '/dashboard/');
    await expect(page.getByRole('heading', { name: 'Latest completed audit' })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Inspect findings' })).toHaveAttribute(
      'href',
      `/dashboard/reports/${first}`,
    );
    await expect(page.getByRole('heading', { name: 'Saved websites' })).toBeVisible();
    await expect(page.getByText('Confirmed findings')).toBeVisible();
    await page.getByRole('link', { name: 'View all websites' }).click();
    await expect(page).toHaveURL(origin + '/dashboard/websites');
    await expect(page.getByRole('link', { name: fixtureSite.replace(/\/$/, ''), exact: true })).toBeVisible();
    await page.getByRole('link', { name: 'Browse audit history' }).click();
    await expect(page).toHaveURL(/\/dashboard\/websites\/[a-f0-9-]+$/);
    const websitePath = new URL(page.url()).pathname;
    await expect(page.getByRole('link', { name: 'Open latest report' })).toHaveAttribute(
      'href',
      `/dashboard/reports/${first}`,
    );
    await page.getByRole('link', { name: 'Open latest report' }).click();
    await expect(page.getByRole('button', { name: 'Missing page title', exact: true })).toBeVisible();

    await page.getByRole('button', { name: 'Action Plan', exact: true }).click();
    await expect(page.getByRole('button', { name: /Missing page title/ })).toBeVisible();
    const savedPlan = await page.request.get(origin + '/api/v1/history/reports/' + first + '/action-plan');
    expect((await savedPlan.json()).issues).toContainEqual(
      expect.objectContaining({ rule: 'MISSING_PAGE_TITLE', priority: 'P2' }),
    );
    await verifyAuditWorkflow(page, fixtureSite);
    await page.getByRole('button', { name: 'Architecture', exact: true }).click();
    await expect(page.getByRole('table', { name: 'Internal links' })).toContainText('Private');
    await page.getByRole('button', { name: 'URL Explorer' }).click();
    await expect(page.getByRole('table', { name: 'URLs' })).toContainText('private');
    const overview = page
      .getByRole('navigation', { name: 'Workspace', exact: true })
      .getByRole('link', { name: 'Overview' });
    await overview.click();
    await expect(page.getByRole('link', { name: 'Inspect findings' })).toHaveAttribute(
      'href',
      `/dashboard/reports/${first}`,
    );
    const newSummary = page.waitForResponse(
      async (response) =>
        response.ok() &&
        /\/api\/v1\/history\/websites\/[^/]+\/summary$/.test(response.url()) &&
        (await response.json()).jobId !== first,
    );
    const second = await crawl(page, '3');
    await overview.click();
    await expect(page.getByRole('link', { name: 'Inspect findings' })).toHaveAttribute(
      'href',
      `/dashboard/reports/${second}`,
    );
    expect((await (await newSummary).json()).jobId).toBe(second);
    await page.goto(origin + websitePath);
    await expect(page.getByRole('table', { name: 'Audit trend values' }).locator('tbody tr')).toHaveCount(2);
    await expect(
      page.getByText('Crawl budgets or coverage counts differ across these audits.'),
    ).toBeVisible();
    await expect(page.locator('.trend-charts .recharts-cartesian-grid')).toHaveCount(2);
    const trendTable = page.getByRole('table', { name: 'Audit trend values' });
    await expect(trendTable.getByRole('link', { name: 'Audit 1' })).toHaveAttribute(
      'href',
      '/dashboard/reports/' + first,
    );
    await expect(page.getByText('Verified fixes', { exact: true })).toBeVisible();
    await expect(page.getByText('Verified fixes', { exact: true }).locator('..').locator('dd')).toHaveText(
      /^[1-9]/,
    );
    await page.getByLabel('Trend priority').selectOption('P2');
    await expect(trendTable.locator('tbody tr').first().locator('td').nth(6)).toHaveText(/^[1-9]/);
    await page.getByLabel('Chart view').selectOption('Technical');
    await expect(trendTable.getByRole('columnheader', { name: '4xx' })).toBeVisible();
    await page.getByLabel('From date').fill('2099-01-01');
    await expect(page.getByText('No completed audits in this date range.')).toBeVisible();
    await page.getByLabel('Through date').fill('2000-01-01');
    await expect(page.getByText('Choose an end date on or after the start date.')).toBeVisible();
    await page.getByRole('button', { name: 'Clear dates' }).click();
    await expect(page.getByLabel('From date')).toHaveValue('');
    await expect(page.getByLabel('Through date')).toHaveValue('');
    await page.getByLabel('Chart view').selectOption('Severity and coverage');
    await expect(trendTable.locator('tbody tr')).toHaveCount(2);
    await checkInsightLayouts(page);
    const desktop = page.viewportSize()!;
    await page.setViewportSize({ width: 320, height: 780 });
    await expect(page.locator('.trend-charts .recharts-cartesian-grid')).toHaveCount(2);
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
    await page.setViewportSize(desktop);
    expect(violations).toEqual([]);

    const table = page.getByRole('table', { name: 'Website audit history' });
    await table
      .getByRole('row')
      .filter({ hasText: 'Page limit 3' })
      .getByRole('link', { name: 'Compare', exact: true })
      .click();
    await page.getByLabel('Before report').selectOption(first);
    await expect(page.getByLabel('After report')).toHaveValue(second);
    await expect(page.getByText('The audits used different crawl budgets.')).toBeVisible();
    await page.getByLabel('Outcome', { exact: true }).selectOption('RESOLVED');
    const changes = page.getByRole('table', { name: 'Audit comparison changes' });
    await changes.getByRole('button', { name: 'Missing page title', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Before and after evidence' })).toBeVisible();
    await expect(
      page.getByRole('region', { name: 'After evidence' }).getByText('Fixture', { exact: true }),
    ).toBeVisible();

    await page.goto(origin + websitePath);
    await table
      .getByRole('row')
      .filter({ hasText: 'Page limit 2' })
      .getByRole('button', { name: 'Delete audit' })
      .click();
    await page.getByRole('button', { name: 'Confirm deletion' }).click();
    await expect(table.getByRole('row').filter({ hasText: 'Page limit 2' })).toHaveCount(0);
    await page.goto(origin + `/dashboard/reports/${first}`);
    await expect(page.getByText('This audit expired or was deleted.')).toBeVisible();
  } finally {
    await stopServer(server);
    await docker('docker', ['rm', '-f', container]).catch(() => undefined);
  }
});

test('PostgreSQL dashboard schedules crawls, shows regressions, and keeps notifications after resource deletion', async ({
  page,
}) => {
  test.setTimeout(130000);
  const password = randomUUID();
  const { stdout } = await docker(
    'docker',
    [
      'run',
      '--rm',
      '-d',
      '-p',
      '127.0.0.1::5432',
      '-e',
      `POSTGRES_PASSWORD=${password}`,
      'postgres:17-alpine',
    ],
    { timeout: 30000 },
  );
  const container = stdout.trim();
  let server: ChildProcess | undefined;
  const violations: string[] = [];
  page.on('console', (message) => {
    if (message.type() === 'error' && /content.security.policy/i.test(message.text()))
      violations.push(message.text());
  });
  try {
    const port = (await docker('docker', ['port', container, '5432/tcp'])).stdout.trim().split(':').at(-1)!;
    await expect
      .poll(
        async () => {
          try {
            await docker('docker', ['exec', container, 'pg_isready', '-h', '127.0.0.1'], { timeout: 3000 });
            return true;
          } catch {
            return false;
          }
        },
        { timeout: 15000 },
      )
      .toBe(true);

    server = await startServer(port, password, true);
    await page.goto(origin + '/dashboard/schedules');
    const workspaceNav = page.getByRole('navigation', { name: 'Workspace', exact: true });
    await expect(workspaceNav.getByRole('link', { name: 'Schedules' })).toHaveAttribute(
      'aria-current',
      'page',
    );
    await expect(workspaceNav.getByRole('link', { name: 'Notifications' })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Connected · PostgreSQL' })).toBeVisible();
    await page.setViewportSize({ width: 320, height: 720 });
    await page.getByRole('button', { name: 'Open navigation' }).click();
    await expect(workspaceNav.getByRole('link', { name: 'Monitoring' })).toBeVisible();
    await page.keyboard.press('Escape');
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.getByRole('button', { name: 'New schedule' }).click();
    const dialog = page.getByRole('dialog', { name: 'New schedule' });
    await dialog.getByLabel('Website URL').fill(fixtureSite);
    await dialog.getByLabel('Maximum pages').fill('3');
    await dialog.getByLabel('Request delay (ms)').fill('8000');
    await dialog.getByText('Crawl scope and depth').click();
    await dialog.getByLabel('Maximum depth').fill('4');
    await dialog.getByRole('button', { name: 'Save schedule' }).click();
    await expect(page).toHaveURL(/\/dashboard\/schedules\/[a-f0-9-]+$/);
    const scheduleUrl = page.url();
    const executions = page.getByRole('table', { name: 'Schedule execution history' });
    await expect(executions.getByText(/^(Queued|Running)$/)).toBeVisible({ timeout: 20000 });
    await page.getByRole('button', { name: 'Pause schedule' }).click();
    await page.getByRole('button', { name: 'Confirm pause' }).click();
    await expect(page.getByRole('button', { name: 'Resume schedule' })).toBeVisible();
    await expect(page.getByRole('link', { name: 'Open report' })).toBeVisible({ timeout: 20000 });
    await page.goto(origin + '/dashboard/monitoring');
    await expect(page.locator('.event-entry')).toContainText('No comparable baseline', { timeout: 20000 });
    await expect(page.locator('dl').filter({ hasText: 'Confirmed regressions' }).locator('dd')).toHaveText(
      '—',
    );
    await stopServer(server);

    server = await startServer(port, password, false);
    await page.goto(scheduleUrl);
    await page.getByRole('button', { name: 'Edit schedule' }).click();
    const editor = page.getByRole('dialog', { name: 'Edit schedule' });
    await editor.getByText('Crawl scope and depth').click();
    await expect(editor.getByLabel('Maximum depth')).toHaveValue('4');
    await page.getByRole('button', { name: 'Save schedule' }).click();
    await expect(page.getByRole('dialog', { name: 'Edit schedule' })).toBeHidden();
    await checkInsightLayouts(page);
    await page.getByRole('button', { name: 'Resume schedule' }).click();
    await expect(page.getByRole('button', { name: 'Pause schedule' })).toBeVisible();
    await page.getByRole('button', { name: 'Run now' }).click();
    await expect(page.getByRole('link', { name: 'Open audit report' })).toBeVisible({ timeout: 20000 });
    const reportHref = await page.getByRole('link', { name: 'Open audit report' }).getAttribute('href');
    const auditId = reportHref?.split('/').at(-1);
    expect(auditId).toBeTruthy();
    await page.getByRole('link', { name: 'Notifications, 1 unread', exact: true }).click({ timeout: 20000 });
    await expect(page.getByRole('heading', { name: 'Confirmed regression', exact: true })).toBeVisible();
    await expect(page.locator('.inbox-item[data-unread="true"]')).toHaveCount(1);
    await checkInsightLayouts(page);
    await page.getByLabel('Read state').selectOption('true');
    await page.getByText('Related records').click();
    await page.getByRole('link', { name: 'View regression evidence' }).click();
    await expect(page.getByRole('heading', { name: 'Confirmed regressions' })).toBeVisible();
    const changes = page.getByRole('table', { name: 'Audit comparison changes' });
    await changes.getByRole('button', { name: 'Missing page title', exact: true }).click();
    await expect(
      page.getByRole('region', { name: 'Before evidence' }).getByText('Fixture', { exact: true }),
    ).toBeVisible();

    await page.goto(origin + '/dashboard/monitoring');
    const event = page
      .locator('.event-entry')
      .filter({ has: page.locator('a[href="/dashboard/monitoring/' + auditId + '"]') });
    await expect(event).toContainText(/[1-9]\d* confirmed regressions?/);
    await expect(event.getByRole('link', { name: 'View schedule' })).toHaveAttribute(
      'href',
      new URL(scheduleUrl).pathname,
    );
    await checkInsightLayouts(page);
    await event.getByRole('link', { name: 'Analysis details' }).click();
    await expect(page.getByRole('heading', { name: 'Confirmed regressions' })).toBeVisible();

    const evidenceMessage = 'Full evidence exceeded the configured retention limit.';
    await docker('docker', [
      'exec',
      container,
      'psql',
      '-U',
      'postgres',
      '-v',
      'ON_ERROR_STOP=1',
      '-c',
      `BEGIN;
        UPDATE audit_regressions SET result_gzip = NULL, evidence_unavailable = '${evidenceMessage}'
          WHERE audit_id = '${auditId}';
        WITH original AS (
          DELETE FROM crawl_notifications WHERE job_id = '${auditId}' RETURNING *
        )
        INSERT INTO crawl_notifications (id, event_key, type, severity, schedule_id, job_id, created_at, details)
        SELECT id, event_key, type, severity, schedule_id, job_id, created_at,
               details || jsonb_build_object('findings', jsonb_build_array(repeat('x', 9000)))
          FROM original;
        COMMIT;`,
    ]);
    await page.reload();
    await expect(page.getByText(evidenceMessage)).toBeVisible();
    await expect(changes).toHaveCount(0);
    const alerts = await page.request.get(origin + '/api/v1/notifications?unread=true');
    expect((await alerts.json()).items[0].details).toMatchObject({ previewOmitted: true });
    await page.getByRole('link', { name: 'Notifications, 1 unread', exact: true }).click();
    await expect(page.getByRole('heading', { name: 'Confirmed regression', exact: true })).toBeVisible();
    await page.getByText('Related records').click();
    await expect(page.getByRole('link', { name: 'View regression evidence' })).toBeVisible();

    await page.goto(scheduleUrl);
    await page.getByRole('button', { name: 'Run now' }).click();
    await expect(page).toHaveURL(/\/dashboard\/crawls\/[a-f0-9-]+$/);
    const admittedJobUrl = page.url();
    await expect(page.getByText(/^(Queued|Running)$/)).toBeVisible();
    await page.goto(scheduleUrl);
    await page.getByRole('button', { name: 'Delete schedule' }).click();
    await page.getByRole('button', { name: 'Confirm deletion' }).click();
    await expect(page.getByRole('heading', { name: 'Schedules', exact: true })).toBeVisible();
    await page.goto(admittedJobUrl);
    const admittedReport = page.getByRole('link', { name: 'Open audit report' });
    await expect(admittedReport).toBeVisible({ timeout: 20000 });
    const admittedAuditId = (await admittedReport.getAttribute('href'))?.split('/').at(-1);
    // Keep the latest baseline available until the background comparison has finished.
    await expect
      .poll(
        async () => {
          const response = await page.request.get(origin + `/api/v1/regressions/${admittedAuditId}`);
          if (!response.ok()) return null;
          const { summary } = await response.json();
          return { state: summary.state, confirmed: summary.confirmedRegressionCount };
        },
        { timeout: 20000 },
      )
      .toEqual({ state: 'COMPLETED', confirmed: 0 });
    await page.goto(origin + '/dashboard/monitoring');
    const unchanged = page
      .locator('.event-entry')
      .filter({ has: page.locator('a[href="/dashboard/monitoring/' + admittedAuditId + '"]') });
    await expect(unchanged).toContainText('0 confirmed regressions');
    expect((await page.request.get(origin + `/api/v1/history/reports/${auditId}`)).status()).toBe(200);
    expect((await page.request.delete(origin + `/api/v1/history/reports/${auditId}`)).status()).toBe(204);

    await page.setViewportSize({ width: 320, height: 780 });
    await page.getByRole('link', { name: 'Notifications, 1 unread', exact: true }).click();
    await page.getByText('Related records').click();
    await expect(page.getByText('Schedule was deleted or is no longer available.')).toBeVisible();
    await expect(
      page.getByText('The linked audit report or its analysis was deleted or has expired.'),
    ).toBeVisible();
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);
    await page.getByRole('button', { name: 'Mark as read', exact: true }).press('Enter');
    await expect(page.getByRole('link', { name: 'Notifications, 0 unread', exact: true })).toBeVisible();
    await page.reload();
    await page.getByLabel('Read state').selectOption('false');
    await expect(page.getByRole('heading', { name: 'Confirmed regression', exact: true })).toBeVisible();
    await page.getByRole('button', { name: 'Switch to light theme' }).click();
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
    expect(violations).toEqual([]);
  } finally {
    await stopServer(server);
    await docker('docker', ['rm', '-f', container]).catch(() => undefined);
  }
});

test('PostgreSQL persists oversize failure without partial reports and bounds paging', async ({
  request,
  page,
}) => {
  test.setTimeout(120000);
  const password = randomUUID();
  const { stdout } = await docker(
    'docker',
    [
      'run',
      '--rm',
      '-d',
      '-p',
      '127.0.0.1::5432',
      '-e',
      `POSTGRES_PASSWORD=${password}`,
      'postgres:17-alpine',
    ],
    { timeout: 30000 },
  );
  const container = stdout.trim();
  let server: ChildProcess | undefined;
  try {
    const port = (await docker('docker', ['port', container, '5432/tcp'])).stdout.trim().split(':').at(-1)!;
    await expect
      .poll(
        async () => {
          try {
            await docker('docker', ['exec', container, 'pg_isready', '-h', '127.0.0.1'], { timeout: 3000 });
            return true;
          } catch {
            return false;
          }
        },
        { timeout: 15000 },
      )
      .toBe(true);

    server = await startServer(port, password, false);
    const { failed, good } = await checkLimits(request, origin, fixtureSite, true);
    await stopServer(server);
    server = await startServer(port, password, false);
    await checkReportFailure(request, origin, failed, true);
    const schedules = origin + '/api/v1/schedules';
    const schedule = await request.post(schedules, {
      data: {
        url: fixtureSite + 'dense/0',
        maxPages: 19,
        delayMillis: 100,
        recurrence: 'DAILY',
        enabled: false,
      },
    });
    expect(schedule.status()).toBe(201);
    const run = await request.post(schedules + '/' + (await schedule.json()).id + '/run');
    expect(run.status()).toBe(202);
    const scheduledId = (await run.json()).id;
    await expect
      .poll(
        async () => {
          const notifications = await request.get(origin + '/api/v1/notifications');
          return (await notifications.json()).items[0];
        },
        { timeout: 20000 },
      )
      .toMatchObject({
        type: 'JOB_FAILED',
        jobId: scheduledId,
        details: { errorCode: 'REPORT_SIZE_LIMIT_EXCEEDED' },
      });
    await page.goto(origin + '/dashboard/notifications');
    await expect(page.getByRole('heading', { name: 'Report size limit exceeded' })).toBeVisible();
    const result = await docker('docker', [
      'exec',
      container,
      'psql',
      '-U',
      'postgres',
      '-At',
      '-c',
      'SELECT count(*) FROM audit_reports',
    ]);
    expect(result.stdout.trim()).toBe('1');
    expect((await request.get(origin + '/api/v1/history/reports/' + good + '/architecture')).status()).toBe(
      200,
    );
  } finally {
    await stopServer(server);
    await docker('docker', ['rm', '-f', container]).catch(() => undefined);
  }
});
