import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';

test('temporary mode compares two uploaded reports through the real API', async ({ page }) => {
  const before = readFileSync(new URL('../../../demo/reports/before.json', import.meta.url));
  const after = JSON.parse(readFileSync(new URL('../../../demo/reports/after.json', import.meta.url), 'utf8'));
  after.startUrl = 'https://different.example.test/';
  await page.goto('/dashboard/compare');
  await page.getByLabel('Before JSON report').setInputFiles({ name: 'before.json', mimeType: 'application/json', buffer: before });
  await page.getByLabel('After JSON report').setInputFiles({
    name: 'after.json', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify(after)),
  });
  await page.getByRole('button', { name: 'Compare reports' }).click();
  await expect(page.getByText('These reports are from different origins:', { exact: false })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Crawl coverage differs' })).toBeVisible();
  await expect(page.getByText('Later evidence verifies the fix.')).toBeVisible();
  const changes = page.getByRole('table', { name: 'Audit comparison changes' });
  await expect(changes.getByText('Resolved', { exact: true })).toBeVisible();
  await page.getByLabel('Outcome', { exact: true }).selectOption('UNVERIFIED');
  await expect(changes.getByText('Unverified', { exact: true })).toBeVisible();
});
