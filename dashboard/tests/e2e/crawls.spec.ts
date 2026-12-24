import { expect, test } from '@playwright/test';

const id = 'cfcbbe05-b55f-4779-a0c1-c167112ec801';
const destination = 'https://example.test/';
const submittedAt = '2026-12-15T10:00:00Z';

function snapshot(state: string, attemptedPages = 0) {
  return {
    id,
    destination,
    state,
    submittedAt,
    maxPages: 20,
    startedAt: state === 'QUEUED' ? null : submittedAt,
    finishedAt: ['QUEUED', 'RUNNING'].includes(state) ? null : '2026-12-15T10:00:05Z',
    reason: state === 'TIMED_OUT' ? 'Execution deadline exceeded.' : null,
    progress: { attemptedPages, discoveredUrls: attemptedPages + 3, pendingUrls: 2, robotsSkipped: 1 },
  };
}

test('validates, submits, observes progress, stops polling, and opens the completed report', async ({
  page,
}) => {
  let requests = 0;
  let completed = false;
  await page.clock.install();
  await page.route('**/api/v1/jobs', (route) => {
    if (route.request().method() === 'GET') return route.fulfill({ json: [] });
    expect(route.request().method()).toBe('POST');
    expect(route.request().postDataJSON()).toEqual({ url: destination, maxPages: 20, delayMillis: 1000 });
    return route.fulfill({ status: 202, json: snapshot('QUEUED') });
  });
  await page.route(`**/api/v1/jobs/${id}`, (route) => {
    requests++;
    return route.fulfill({ json: completed ? snapshot('COMPLETED', 4) : snapshot('RUNNING', 3) });
  });
  await page.route(`**/api/v1/jobs/${id}/report`, (route) =>
    route.fulfill({
      json: {
        schemaVersion: 1,
        startUrl: destination,
        findings: [],
        coverage: { discoveredUrls: 0, discoveryTruncated: false, queueTruncated: false, urls: [] },
      },
    }),
  );
  await page.goto('/dashboard/');
  await page.getByRole('button', { name: 'New crawl' }).click();
  await page.getByRole('button', { name: 'Start crawl' }).click();
  await expect(page.getByText('Enter an absolute HTTP or HTTPS URL without credentials.')).toBeVisible();
  await page.getByLabel('Website URL').fill(destination);
  await page.getByRole('button', { name: 'Start crawl' }).click();
  await expect(page).toHaveURL(new RegExp(`/dashboard/crawls/${id}$`));
  await expect(page.getByText('Running', { exact: true })).toBeVisible();
  await expect(page.getByRole('region', { name: 'Crawl progress' })).toContainText('3 · limit 20');
  for (const counter of ['Discovered URLs', 'Pending URLs', 'Robots.txt skips']) {
    await expect(page.getByText(counter, { exact: true })).toBeVisible();
  }
  completed = true;
  await page.clock.runFor(1100);
  await expect(page.getByText('Completed', { exact: true })).toBeVisible();
  const terminalRequests = requests;
  await page.clock.runFor(2200);
  expect(requests).toBe(terminalRequests);
  await page.getByRole('link', { name: 'Open audit report' }).click();
  await expect(page.getByRole('heading', { name: 'Audit report' })).toBeVisible();
  await expect(page.getByRole('button', { name: 'Download JSON report' })).toBeVisible();
});

for (const terminal of ['CANCELLED', 'COMPLETED']) {
  test(`cancellation confirmation follows the server result ${terminal}`, async ({ page }) => {
    let calls = 0;
    await page.route(`**/api/v1/jobs/${id}`, (route) => route.fulfill({ json: snapshot('RUNNING', 2) }));
    await page.route(`**/api/v1/jobs/${id}/cancel`, (route) => {
      expect(route.request().method()).toBe('POST');
      calls++;
      return route.fulfill({ json: snapshot(terminal, 2) });
    });
    await page.goto(`/dashboard/crawls/${id}`);
    await page.getByRole('button', { name: 'Cancel crawl' }).click();
    const dialog = page.getByRole('dialog', { name: 'Cancel crawl' });
    await expect(dialog).toBeVisible();
    expect(calls).toBe(0);
    await dialog.getByRole('button', { name: 'Confirm cancellation' }).click();
    await expect(dialog).toBeHidden();
    await expect(
      page.getByText(terminal === 'COMPLETED' ? 'Completed' : 'Cancelled', { exact: true }),
    ).toBeVisible();
    expect(calls).toBe(1);
    await expect(page.getByRole('button', { name: 'Cancel crawl' })).toHaveCount(0);
  });
}

test('lists crawl states and timestamps and displays a timeout reason', async ({ page }) => {
  await page.route('**/api/v1/jobs', (route) => route.fulfill({ json: [snapshot('TIMED_OUT', 2)] }));
  await page.route(`**/api/v1/jobs/${id}`, (route) => route.fulfill({ json: snapshot('TIMED_OUT', 2) }));
  await page.goto('/dashboard/crawls');
  const table = page.getByRole('table', { name: 'Crawl jobs' });
  await expect(table.getByText('Timed out', { exact: true })).toBeVisible();
  await expect(table.locator('time')).toHaveCount(3);
  await table.getByRole('link', { name: destination }).click();
  await expect(page.getByText('Execution deadline exceeded.')).toBeVisible();
});

test('renders a real backend destination rejection inside the dialog', async ({ page }) => {
  await page.goto('/dashboard/');
  await page.getByRole('button', { name: 'New crawl' }).click();
  await page.getByLabel('Website URL').fill('http://127.0.0.1:8080/');
  await page.getByRole('button', { name: 'Start crawl' }).click();
  await expect(page.getByRole('alert')).toHaveText('The crawl destination is not permitted.');
  await expect(page.getByRole('dialog', { name: 'New crawl' })).toBeVisible();
});

test('an expired cached job stops displaying its outdated controls', async ({ page }) => {
  let expired = false;
  await page.route(`**/api/v1/jobs/${id}`, (route) =>
    expired
      ? route.fulfill({ status: 404, json: { code: 'JOB_NOT_FOUND', message: 'No retained job.' } })
      : route.fulfill({ json: snapshot('RUNNING') }),
  );
  await page.goto(`/dashboard/crawls/${id}`);
  await expect(page.getByRole('button', { name: 'Cancel crawl' })).toBeVisible();
  expired = true;
  await expect(page.getByText('This crawl job expired or was deleted.')).toBeVisible();
  await expect(page.getByRole('button', { name: 'Cancel crawl' })).toHaveCount(0);
});
