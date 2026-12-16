import { expect, test } from '@playwright/test';

test('desktop shell preserves theme, navigation history, and keyboard dialog focus', async ({ page }) => {
  const violations: string[] = [];
  page.on('console', message => {
    if (message.type() === 'error' && /content security policy/i.test(message.text())) violations.push(message.text());
  });
  await page.goto('/dashboard/');
  await page.getByRole('button', { name: 'Switch to light theme' }).click();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');
  await page.reload();
  await expect(page.locator('html')).toHaveAttribute('data-theme', 'light');

  const nav = page.getByRole('navigation', { name: 'Workspace', exact: true });
  await page.getByRole('button', { name: 'Collapse sidebar' }).click();
  await expect(page.getByRole('button', { name: 'Expand sidebar' })).toBeVisible();
  await nav.getByRole('link', { name: 'Crawl jobs' }).click();
  await expect(nav.getByRole('link', { name: 'Crawl jobs' })).toHaveAttribute('aria-current', 'page');
  await page.goBack();
  await expect(page.getByRole('heading', { name: 'Overview' })).toBeVisible();
  await page.goForward();
  await expect(page.getByRole('heading', { name: 'Crawl jobs', exact: true })).toBeVisible();

  const action = page.getByRole('button', { name: 'New crawl' });
  await action.focus();
  await page.keyboard.press('Enter');
  await expect(page.getByRole('dialog', { name: 'New crawl' })).toBeVisible();
  await page.keyboard.press('Escape');
  await expect(page.getByRole('dialog', { name: 'New crawl' })).toBeHidden();
  await expect(action).toBeFocused();
  expect(violations).toEqual([]);
});

for (const width of [320, 390, 768]) {
  test(`navigation drawer works at ${width}px`, async ({ page }) => {
    await page.setViewportSize({ width, height: 850 });
    await page.goto('/dashboard/');
    await page.getByRole('button', { name: 'Open navigation' }).click();
    const drawer = page.getByRole('dialog', { name: 'Workspace navigation' });
    await expect(drawer).toBeVisible();
    await drawer.getByRole('link', { name: 'SEO rules' }).click();
    await expect(drawer).toBeHidden();
    await expect(page.getByRole('heading', { name: 'SEO rules' })).toBeVisible();
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
  });
}

test('temporary mode guards history while compare remains reachable', async ({ page }) => {
  await page.goto('/dashboard/history');
  await expect(page.getByText('Saved audits require PostgreSQL mode.')).toBeVisible();
  await page.getByRole('link', { name: 'Compare', exact: true }).click();
  await expect(page.getByRole('heading', { name: 'Compare', exact: true })).toBeVisible();
});

test('temporary mode gates monitoring routes and hides the notification bell', async ({ page }) => {
  for (const path of ['schedules', 'monitoring', 'notifications']) {
    await page.goto(`/dashboard/${path}`);
    await expect(page.getByText('Scheduling and monitoring require PostgreSQL mode.')).toBeVisible();
    await expect(page.getByRole('link', { name: 'Notifications' })).toHaveCount(0);
  }
});
