import { expect, test } from '@playwright/test';

test('packaged dashboard displays the live API status and storage mode', async ({ page }) => {
  await page.goto('/dashboard/status');
  await expect(page.getByRole('heading', { name: 'Backend connected' })).toBeVisible();
  await expect(page.getByRole('main').getByText('Temporary (in memory)')).toBeVisible();
  await expect(page.getByText('Operational', { exact: true })).toBeVisible();
});

test('dashboard deep links refresh and missing assets return 404', async ({ page, request }) => {
  const navigation = await page.goto('/dashboard/reports/example');
  expect(navigation?.status()).toBe(200);
  await expect(page.getByRole('heading', { name: 'Audit report' })).toBeVisible();
  expect((await page.reload())?.status()).toBe(200);
  await page.goto('/dashboard/unknown');
  await expect(page.getByRole('heading', { name: 'Page not found' })).toBeVisible();
  expect((await request.get('/dashboard/assets/missing.js')).status()).toBe(404);
  const api = await request.get('/api/v1/missing');
  expect(api.status()).toBe(404);
  expect(await api.json()).toMatchObject({ code: 'NOT_FOUND' });
});

test('failed status requests show an error and allow retry', async ({ page }) => {
  await page.route('**/api/v1/status', async (route) => {
    await route.fulfill({ status: 503, json: { code: 'UNAVAILABLE', message: 'Try again in a moment.' } });
  });
  await page.goto('/dashboard/status');
  await expect(page.getByRole('heading', { name: 'Backend unavailable' })).toBeVisible();
  await expect(page.getByText('Try again in a moment.')).toBeVisible();
  await page.unroute('**/api/v1/status');
  await page.getByRole('button', { name: 'Retry connection' }).click();
  await expect(page.getByRole('heading', { name: 'Backend connected' })).toBeVisible();
});
