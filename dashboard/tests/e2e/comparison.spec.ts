import { checkInsightLayouts } from './insightLayouts';
import { readFileSync } from 'node:fs';
import { expect, test } from '@playwright/test';

test('temporary mode compares two uploaded reports through the real API', async ({ page }) => {
  const before = readFileSync(new URL('../../../demo/reports/before.json', import.meta.url));
  const after = JSON.parse(
    readFileSync(new URL('../../../demo/reports/after.json', import.meta.url), 'utf8'),
  );
  after.startUrl = 'https://different.example.test/';
  await page.goto('/dashboard/compare');
  await page
    .getByLabel('Before JSON report')
    .setInputFiles({ name: 'before.json', mimeType: 'application/json', buffer: before });
  await page.getByLabel('After JSON report').setInputFiles({
    name: 'after.json',
    mimeType: 'application/json',
    buffer: Buffer.from(JSON.stringify(after)),
  });
  await page.getByRole('button', { name: 'Compare reports' }).click();
  await expect(page.getByText('These reports are from different origins:', { exact: false })).toBeVisible();
  await expect(page.getByRole('heading', { name: 'Crawl coverage differs' })).toBeVisible();
  await expect(page.getByText('Later evidence verifies the fix.')).toBeVisible();
  const changes = page.getByRole('table', { name: 'Audit comparison changes' });
  for (const [value, label] of [
    ['NEW', 'New'],
    ['STILL_PRESENT', 'Still present'],
    ['RESOLVED', 'Resolved'],
    ['UNVERIFIED', 'Unverified'],
  ]) {
    await page.getByLabel('Outcome', { exact: true }).selectOption(value);
    await expect(changes.getByText(label, { exact: true }).first()).toBeVisible();
  }
  await expect(page.locator('.summary-strip')).toHaveCount(2);
  await changes.getByRole('button').first().click();
  await expect(page.locator('#comparison-evidence')).toBeFocused();
  await checkInsightLayouts(page);
  await page.getByLabel('Comparison export').selectOption('json');
  const file = page.waitForEvent('download');
  await page.getByRole('button', { name: 'Download JSON', exact: true }).click();
  const data = JSON.parse(readFileSync(await (await file).path(), 'utf8'));
  expect(data.comparison.changes.length).toBeGreaterThan(0);
  expect(data.comparison.changes.every((c: { status: string }) => c.status === 'UNVERIFIED')).toBe(true);
  expect(data.comparison.originMismatch).toBeTruthy();
});
