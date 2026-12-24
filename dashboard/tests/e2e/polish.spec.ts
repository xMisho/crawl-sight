import AxeBuilder from '@axe-core/playwright';
import { expect, test, type Page } from '@playwright/test';

test('first audit defers server limits, reuses fresh data and restores keyboard focus', async ({ page }) => {
  let requests = 0;
  await page.route('**/api/v1/jobs', (route) => route.fulfill({ json: [] }));
  await page.route('**/api/v1/jobs/limits', (route) => {
    requests++;
    return route.fulfill({
      json: { maxPages: 50, maxPending: 250, maxDiscovered: 1000, timeoutSeconds: 120 },
    });
  });
  await page.setViewportSize({ width: 320, height: 720 });
  await page.goto('/dashboard/');
  const start = page.getByRole('button', { name: 'Set up an audit' });
  await expect(start).toBeInViewport();
  expect(requests).toBe(0);
  await start.focus();
  await page.keyboard.press('Enter');
  const url = page.getByLabel('Website URL');
  await expect(url).toBeFocused();
  await expect(page.getByText(/Server limits · 50 pages/)).toBeVisible();
  expect(requests).toBe(1);
  await page.keyboard.press('Escape');
  await expect(start).toBeFocused();
  await page.keyboard.press('Space');
  await expect(url).toBeFocused();
  await expect(page.getByText(/Server limits · 50 pages/)).toBeVisible();
  await page.keyboard.type('https://example.test/');
  await page.keyboard.press('Tab');
  const pages = page.getByLabel('Maximum pages');
  await expect(pages).toBeFocused();
  await pages.fill('250');
  await page.keyboard.press('Enter');
  await expect(pages).toHaveAccessibleDescription(/50 or fewer/);
  await expect(pages).toHaveAttribute('aria-invalid', 'true');
  await expect(page.getByRole('button', { name: /Medium · 250/ })).toBeDisabled();
  await page.keyboard.press('Escape');
  expect(requests).toBe(1);
});

async function persistent(page: Page) {
  await page.route('**/api/v1/status', (route) =>
    route.fulfill({
      json: {
        service: 'CrawlSight',
        apiVersion: 1,
        status: 'ok',
        capabilities: { storageMode: 'postgresql', historicalAudits: true },
      },
    }),
  );
  await page.route('**/api/v1/notifications/unread-count', (route) =>
    route.fulfill({ json: { unreadCount: 0 } }),
  );
}

test('only a completed measured comparison can report zero confirmed regressions', async ({ page }) => {
  await persistent(page);
  const id = 'c6a67cc8-f22d-41de-9f09-52993c44fb50';
  const base = {
    auditId: id,
    scheduleId: id,
    baselineAuditId: null,
    queuedAt: '2026-01-01T00:00:00Z',
    startedAt: null,
    finishedAt: null,
    failureReason: null,
    newCount: null,
    unverifiedCount: null,
    stillPresentCount: null,
    resolvedCount: null,
  };
  let items: unknown[] = [];
  await page.route('**/api/v1/regressions?*', (route) =>
    route.fulfill({ json: { page: 0, size: 10, hasMore: false, items } }),
  );
  for (const [state, count, display] of [
    ['NO_BASELINE', null, '—'],
    ['PENDING', null, 'Pending'],
    ['PROCESSING', 0, 'Pending'],
    ['FAILED', 0, 'Unavailable'],
    ['COMPLETED', null, 'Unavailable'],
    ['COMPLETED', 0, '0'],
    ['COMPLETED', 3, '3'],
  ] as const) {
    items = [
      {
        ...base,
        state,
        confirmedRegressionCount: count,
        ...(state === 'COMPLETED'
          ? {
              baselineAuditId: 'ae2c3755-d7d1-4f95-ac1b-d8d58ae72587',
              newCount: count,
              unverifiedCount: 0,
              finishedAt: '2026-01-01T00:00:01Z',
              resolvedCount: 0,
              stillPresentCount: 0,
            }
          : {}),
      },
    ];
    await page.goto('/dashboard/monitoring');
    const stat = page.locator('dl').filter({ hasText: 'Confirmed regressions' }).locator('dd');
    await expect(stat).toHaveText(display);
    await expect(page.locator('.event-entry')).toHaveCount(1);
    if (state === 'NO_BASELINE')
      await expect(page.locator('.event-entry')).toContainText('No comparable baseline');
    if (display === '0') await expect(page.locator('.event-entry')).toContainText('0 confirmed regressions');
    if (display !== '0')
      await expect(page.locator('.event-entry')).not.toContainText(/\b0 confirmed regressions/);
  }
  const measured = { ...base, state: 'COMPLETED', confirmedRegressionCount: 2 };
  const other = { ...base, auditId: 'ae2c3755-d7d1-4f95-ac1b-d8d58ae72587' };
  for (const [state, expected] of [
    ['FAILED', '2'],
    ['PROCESSING', '2'],
    ['COMPLETED', 'Unavailable'],
  ]) {
    items = [measured, { ...other, state, confirmedRegressionCount: state === 'FAILED' ? 9 : null }];
    await page.goto('/dashboard/monitoring');
    await expect(page.locator('dl').filter({ hasText: 'Confirmed regressions' }).locator('dd')).toHaveText(
      expected,
    );
  }
});

for (const theme of ['dark', 'light']) {
  test(theme + ' workspace routes remain accessible at compact widths', async ({ page }) => {
    test.setTimeout(90000);
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.goto('/dashboard/');
    if (theme === 'light') await page.getByRole('button', { name: 'Switch to light theme' }).click();
    for (const path of [
      '',
      'crawls',
      'websites',
      'history',
      'monitoring',
      'notifications',
      'schedules',
      'compare',
      'settings',
      'status',
      'rules',
      'not-found',
    ]) {
      await page.goto('/dashboard/' + path);
      await expect(page.getByRole('main').getByRole('heading', { level: 1 })).toBeVisible();
      await expect(page.locator('main .skeleton')).toHaveCount(0);
      await expect(page.locator('html')).toHaveAttribute('data-theme', theme);
      for (const width of [1280, 768, 320]) {
        await page.setViewportSize({ width, height: 800 });
        await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
      }
      const { violations } = await new AxeBuilder({ page })
        .withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa', 'wcag22aa'])
        .analyze();
      expect
        .soft(
          violations.map((v) => [v.id, v.nodes[0].target]),
          path,
        )
        .toEqual([]);
    }
  });
}

test('empty crawl evidence cannot imply a clean audit', async ({ page }) => {
  await page.route('**/api/v1/jobs/*/report', (route) =>
    route.fulfill({
      json: {
        schemaVersion: 1,
        startUrl: 'https://example.test/',
        findings: [],
        coverage: { discoveredUrls: 0, discoveryTruncated: true, queueTruncated: false, urls: [] },
      },
    }),
  );
  await page.route('**/api/v1/jobs/*/report/action-plan', (route) =>
    route.fulfill({ json: { issues: [], limitations: [] } }),
  );
  await page.goto('/dashboard/reports/c6a67cc8-f22d-41de-9f09-52993c44fb50');
  await expect(page.getByText(/No pages were fetched/)).toBeVisible();
  await expect(page.getByText('Total findings')).toHaveCount(0);
  await expect(page.getByText(/Review coverage before drawing conclusions/)).toBeVisible();
  await page.getByRole('button', { name: 'Action Plan', exact: true }).press('Enter');
  await expect(page.getByText('No issues recorded')).toBeVisible();
  await expect(page.locator('.plan-counts')).toHaveCount(0);
});

test('failed limits lookup leaves server validation available and recovers without losing input', async ({
  page,
}) => {
  let attempts = 0;
  await page.route('**/api/v1/jobs/limits', (route) => {
    attempts++;
    if (attempts === 1) return route.abort('failed');
    if (attempts === 2) return route.fulfill({ status: 503, json: { message: 'Unavailable' } });
    return route.continue();
  });
  await page.goto('/dashboard/');
  await page.getByRole('button', { name: 'New crawl' }).click();
  const retry = page.getByRole('button', { name: 'Retry limits' });
  await expect(retry).toBeVisible();
  await page.getByLabel('Website URL').fill('https://example.test/');
  const pages = page.getByLabel('Maximum pages');
  await pages.fill('51');
  await retry.click();
  await expect(retry).toBeVisible();
  await expect.poll(() => attempts).toBe(2);
  const response = page.waitForResponse(
    (r) => r.url().endsWith('/api/v1/jobs') && r.request().method() === 'POST',
  );
  await page.getByRole('button', { name: 'Start crawl' }).click();
  expect((await response).ok()).toBe(false);
  await expect(page.getByRole('alert')).toContainText('50');
  await retry.click();
  await expect(page.getByText(/Server limits · 50 pages/)).toBeVisible();
  await expect(pages).toHaveValue('51');
  await expect(pages).toHaveAccessibleDescription(/50 or fewer/);
  await expect(retry).toHaveCount(0);
  expect(attempts).toBe(3);
});

test('Settings reports the effective page cap and recovers from missing limits', async ({ page }) => {
  let attempts = 0;
  await page.route('**/api/v1/jobs/limits', (route) =>
    ++attempts === 1
      ? route.fulfill({ status: 503, json: { message: 'Unavailable' } })
      : route.fulfill({ json: { maxPages: 137, maxPending: 250, maxDiscovered: 1000, timeoutSeconds: 900 } }),
  );
  await page.goto('/dashboard/settings');
  const limit = page.getByText('Page budget per crawl').locator('..').locator('dd');
  await expect(limit).toContainText('Unavailable');
  await limit.getByRole('button', { name: 'Retry' }).click();
  await expect(limit).toHaveText('1–137 pages');
  await page.getByRole('button', { name: 'New crawl' }).click();
  await expect(page.getByLabel('Maximum pages')).toHaveAttribute('max', '137');
  expect(attempts).toBe(2);
});
