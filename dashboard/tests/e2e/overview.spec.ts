import { checkInsightLayouts } from './insightLayouts';
import { expect, test } from '@playwright/test';

test('temporary overview presents real job state and storage mode', async ({ page }) => {
  await page.goto('/dashboard/');
  await expect(page.getByRole('heading', { name: 'Recent crawl activity' })).toBeVisible();
  await expect(page.getByText('Jobs retained in memory')).toBeVisible();
  await expect(page.getByText('Saved website history requires PostgreSQL.', { exact: false })).toBeVisible();
});

test('packaged rule catalogue and settings work at 320px', async ({ page }) => {
  await page.setViewportSize({ width: 320, height: 780 });
  await page.goto('/dashboard/rules');
  await expect(page.getByText('52 registered SEO rules')).toBeVisible();
  await expect(page.locator('.rule-card')).toHaveCount(52);
  await expect(
    page.getByText(/registered in the server|Review the recorded evidence for this check/),
  ).toHaveCount(0);
  await page.getByLabel('Search SEO rules').fill('missing page title');
  await expect(page.getByRole('heading', { name: 'Missing page title' })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Recommended action' })).toHaveCount(1);
  expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(320);

  await page.goto('/dashboard/settings');
  await expect(page.getByText('Server address')).toBeVisible();
  await page.getByRole('button', { name: 'Use light theme' }).focus();
  await page.keyboard.press('Enter');
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
  await page.reload();
  await expect(page.getByRole('button', { name: 'Use dark theme' })).toBeVisible();
});

test('job admission explains the persistent storage quota', async ({ page }) => {
  await page.route('**/api/v1/jobs', async (route) => {
    if (route.request().method() !== 'POST') return route.continue();
    await route.fulfill({
      status: 507,
      json: { code: 'JOB_STORAGE_FULL', message: 'Persistent crawl job quota exceeded.' },
    });
  });
  await page.goto('/dashboard/');
  await page.getByRole('button', { name: 'New crawl' }).click();
  await page.getByLabel('Website URL').fill('https://example.test/');
  await page.getByRole('button', { name: 'Start crawl' }).click();
  await expect(page.getByRole('alert')).toContainText('Persistent storage is at its quota.');
});

test('overview explains database downtime and retries when storage recovers', async ({ page }) => {
  let databaseAvailable = false;
  await page.route('**/api/v1/jobs', async (route) => {
    if (databaseAvailable) return route.continue();
    await route.fulfill({
      status: 503,
      json: { code: 'JOB_STORAGE_UNAVAILABLE', message: 'Database unavailable.' },
    });
  });
  await page.goto('/dashboard/');
  await expect(page.getByRole('alert')).toContainText('PostgreSQL storage is temporarily unavailable.');
  databaseAvailable = true;
  await page.getByRole('button', { name: 'Retry connection' }).click();
  await expect(page.getByRole('heading', { name: 'Recent crawl activity' })).toBeVisible();
});

test('current listing distinguishes failures and cancellations with long destinations', async ({ page }) => {
  const states = ['FAILED', 'TIMED_OUT', 'RUNNING', 'QUEUED', 'CANCELLED'];
  await page.route('**/api/v1/jobs', (route) =>
    route.fulfill({
      json: states.map((state, id) => ({
        id: String(id),
        state,
        destination: 'https://example.test/' + 'a'.repeat(260),
        submittedAt: '2026-01-01T00:00:00Z',
        startedAt: null,
        finishedAt: null,
        reason: null,
        progress: { attemptedPages: 0, discoveredUrls: 1, pendingUrls: 0, robotsSkipped: 0 },
      })),
    }),
  );
  await page.goto('/dashboard/');
  await expect(page.locator('.insight-stat dd')).toHaveText(['5', '2', '0', '2']);
  await checkInsightLayouts(page);
});
