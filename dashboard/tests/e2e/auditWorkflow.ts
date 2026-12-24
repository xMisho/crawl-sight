import { getDocument } from 'pdfjs-dist/legacy/build/pdf.mjs';
import { readFileSync } from 'node:fs';
import { expect, test, type Page } from '@playwright/test';
import { strFromU8, unzipSync } from 'fflate';

export async function download(page: Page, format: string) {
  const pending = page.waitForEvent('download', { timeout: 15000 });
  await page.getByRole('button', { name: 'Download ' + format, exact: true }).click();
  return Promise.race([
    pending,
    page
      .locator('.field-error[role=alert]')
      .first()
      .innerText({ timeout: 16000 })
      .then((message) => {
        throw Error(message);
      }),
  ]);
}

export async function pdfPages(bytes: Uint8Array, links: string[] = []) {
  const task = getDocument({ data: Uint8Array.from(bytes) });
  try {
    const document = await task.promise;
    const pages = [];
    for (let page = 1; page <= document.numPages; page++) {
      const pdfPage = await document.getPage(page);
      const content = await pdfPage.getTextContent();
      for (const annotation of await pdfPage.getAnnotations())
        if (annotation.unsafeUrl) links.push(annotation.unsafeUrl);
      pages.push(
        content.items
          .map((item) => ('str' in item ? item.str : ''))
          .join(' ')
          .replace(/\s+/g, ' '),
      );
    }
    return pages;
  } finally {
    await task.destroy();
  }
}

// Follow the same real finding through the UI and all four exports in both storage modes.
export async function verifyAuditWorkflow(page: Page, source: string) {
  const tab = (name: string) => page.getByRole('button', { name, exact: true }).click();
  await tab('Action Plan');
  const issue = page.getByRole('button', { name: /Missing page title/ });
  if ((await issue.getAttribute('aria-expanded')) !== 'true') await issue.click();
  await expect(page.locator('.plan-detail')).toContainText('Why P2?');
  await page.locator('.plan-detail .recommendation summary').click();
  const verification = 'Inspect the delivered head for a single descriptive title.';
  await expect(page.locator('.plan-detail')).toContainText(verification);
  await tab('Professional Report');
  await page.getByLabel('Client name').fill('Workflow validation');
  const report = page.getByRole('article', { name: 'Professional SEO report' });
  await expect(report).toContainText('P2 · Missing page title');
  await expect(report).toContainText(verification);
  await expect(report).toContainText(source);
  await tab('Exports');
  await expect(page.getByLabel('Client name')).toHaveValue('Workflow validation');
  for (const format of ['pdf', 'xlsx', 'csv', 'json']) {
    await page.getByLabel('Export format').selectOption(format);
    const file = await download(page, format.toUpperCase());
    const bytes = readFileSync(await file.path());
    if (format === 'pdf') {
      expect(bytes.subarray(0, 5).toString()).toBe('%PDF-');
      const links: string[] = [];
      const pages = await pdfPages(bytes, links);
      expect(pages[0]).toContain('TECHNICAL SEO');
      expect(pages.slice(1).join(' ')).not.toContain('TECHNICAL SEO');
      expect(links).toContain(source);
      for (const phrase of [
        'Workflow validation',
        'Executive assessment',
        'Detailed findings',
        'Prioritized action plan',
        'P2 Missing page title',
        'How to verify',
        verification,
      ])
        expect(pages.join(' ')).toContain(phrase);
      expect(pages.at(-1)).toContain('Verification checklist');
      await file.saveAs(test.info().outputPath('workflow.pdf'));
    } else if (format === 'xlsx') {
      const sheets = unzipSync(bytes);
      expect(strFromU8(sheets['xl/worksheets/sheet2.xml'])).toContain(verification);
      expect(strFromU8(sheets['xl/worksheets/sheet3.xml'])).toContain(source);
    } else if (format === 'csv') {
      expect(bytes.toString()).toContain('"P2","MISSING_PAGE_TITLE"');
      expect(bytes.toString()).toContain(verification);
    } else {
      const data = JSON.parse(bytes.toString());
      expect(data.actions).toContainEqual(
        expect.objectContaining({
          rule: 'MISSING_PAGE_TITLE',
          priority: 'P2',
          example: expect.objectContaining({ source, verification: [verification] }),
        }),
      );
      expect(data.tables['Affected URLs'].rows).toContainEqual(['P2', 'MISSING_PAGE_TITLE', source]);
    }
  }
}
