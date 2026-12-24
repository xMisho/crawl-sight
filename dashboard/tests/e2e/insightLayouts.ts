import { expect, test, type Page } from '@playwright/test';

export async function checkInsightLayouts(page: Page) {
  const original = page.viewportSize()!;
  const toggle = page.getByRole('button', { name: /Switch to .* theme/ });
  for (const theme of ['dark', 'light']) {
    await expect(page.locator('html')).toHaveAttribute('data-theme', theme);
    for (const width of [1280, 768, 320]) {
      await page.setViewportSize({ width, height: 800 });
      await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBe(width);
    }
    await page.setViewportSize(original);
    const charts = page.locator('.trend-charts');
    if (await charts.count()) {
      await expect(charts.locator('.recharts-cartesian-grid')).toHaveCount(2);
      await expect(charts.locator('.recharts-legend-wrapper').first()).toBeVisible();
    }
    await page.screenshot({
      path: test
        .info()
        .outputPath((new URL(page.url()).pathname.split('/')[2] || 'overview') + '-' + theme + '.png'),
      fullPage: true,
    });
    await toggle.click();
  }
}
