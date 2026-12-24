import AxeBuilder from '@axe-core/playwright';
import { expect, test } from '@playwright/test';
import { readFileSync } from 'node:fs';

const sample = JSON.parse(
  readFileSync(new URL('../../../demo/reports/full/before.json', import.meta.url), 'utf8'),
);
const id = 'c6a67cc8-f22d-41de-9f09-52993c44fb50';

for (const theme of ['dark', 'light']) {
  test(`${theme} controls and report remain readable on desktop and mobile`, async ({ page }) => {
    await page.emulateMedia({ reducedMotion: 'reduce' });
    await page.goto('/dashboard/');
    const toggle = page.getByRole('button', { name: /Switch to .* theme/ });
    if (theme === 'light') await toggle.click();
    await toggle.focus();
    await expect(page.getByRole('tooltip')).toBeVisible();
    await page.keyboard.press('Escape');
    await expect(page.getByRole('tooltip')).toBeHidden();
    const check = async () => {
      expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true);
      const { violations } = await new AxeBuilder({ page })
        .withRules(['color-contrast', 'button-name', 'label', 'link-name'])
        .analyze();
      expect(violations.flatMap((v) => v.nodes.map((n) => [n.target, n.failureSummary]))).toEqual([]);
    };
    await expect
      .poll(() =>
        page.evaluate(() =>
          Array.from(document.fonts).some((f) => f.family.includes('Inter') && f.status === 'loaded'),
        ),
      )
      .toBe(true);
    await page.getByRole('button', { name: 'New crawl' }).click();
    await expect(page.getByLabel('Website URL')).toBeVisible();
    await check();
    await page.keyboard.press('Escape');
    await page.route(`**/api/v1/jobs/${id}/report`, (route) => route.fulfill({ json: sample }));
    await page.goto(`/dashboard/reports/${id}`);
    await expect(page.locator('.data-table').first()).toBeVisible();
    await expect(page.locator('html')).toHaveAttribute('data-theme', theme);
    await check();
    await page.setViewportSize({ width: 375, height: 812 });
    await check();
  });
}
