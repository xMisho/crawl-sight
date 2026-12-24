import { expect, type APIRequestContext } from '@playwright/test';

const limitReason = 'Audit report exceeds the size limit.';

export async function checkReportFailure(
  api: APIRequestContext,
  origin: string,
  id: string,
  postgres: boolean,
) {
  const job = origin + '/api/v1/jobs/' + id;
  expect(await (await api.get(job)).json()).toMatchObject({
    state: 'FAILED',
    reason: limitReason,
    errorCode: 'REPORT_SIZE_LIMIT_EXCEEDED',
  });
  for (const suffix of [
    '/report',
    '/report/action-plan',
    '/report/architecture',
    '/report/architecture/export',
  ]) {
    const missing = await api.get(job + suffix);
    expect(missing.status()).toBe(409);
    expect((await missing.json()).code).toBe('REPORT_SIZE_LIMIT_EXCEEDED');
  }
  if (postgres) {
    const saved = await api.get(origin + '/api/v1/history/reports/' + id);
    expect(saved.status()).toBe(404);
    expect((await saved.json()).code).toBe('REPORT_NOT_FOUND');
  }
}

export async function checkLimits(api: APIRequestContext, origin: string, site: string, postgres: boolean) {
  const jobs = origin + '/api/v1/jobs';
  async function crawl(maxPages: number, state: string): Promise<string> {
    const accepted = await api.post(jobs, { data: { url: site + 'dense/0', maxPages, delayMillis: 100 } });
    expect(accepted.status()).toBe(202);
    const { id } = await accepted.json();
    await expect
      .poll(async () => (await (await api.get(jobs + '/' + id)).json()).state, { timeout: 20000 })
      .toBe(state);
    return id;
  }

  const failed = await crawl(19, 'FAILED');
  await checkReportFailure(api, origin, failed, postgres);
  const good = await crawl(17, 'COMPLETED');
  const report = jobs + '/' + good + '/report';
  const bytes = (await (await api.get(report)).body()).length;
  expect(bytes).toBeGreaterThan(7 * 1024 * 1024);
  expect(bytes).toBeLessThanOrEqual(8 * 1024 * 1024);
  const summary = await api.get(report + '/action-plan');
  expect(summary.status()).toBe(200);
  expect((await summary.body()).length).toBeLessThan(128 * 1024);
  const plan = await summary.json();
  expect(plan.issues).toContainEqual(
    expect.objectContaining({
      rule: 'MISSING_PAGE_TITLE',
      findingCount: 17,
      affectedCount: 17,
      eligibleCount: 17,
    }),
  );
  if (postgres) {
    const historical = await api.get(origin + '/api/v1/history/reports/' + good + '/action-plan');
    expect(await historical.json()).toEqual(plan);
  }
  const routes = [report + '/architecture'];
  if (postgres) routes.push(origin + '/api/v1/history/reports/' + good + '/architecture');
  for (const route of routes) {
    expect((await api.get(route + '?size=51')).status()).toBe(400);
    expect((await api.get(route + '?size=1')).status()).toBe(200);
  }
  const requests = Array.from({ length: 32 }, async (_, index) => {
    const route = routes[Math.floor(index / 2) % routes.length];
    const page = index % 16;
    const analysis = index % 2 === 1;
    const response = await api.get(
      analysis
        ? route.replace(/architecture$/, 'action-plan')
        : route + '?collection=edges&size=1&page=' + page,
    );
    const body = await response.json();
    if (response.status() === 429) {
      expect(body.code).toBe('ARCHITECTURE_BUSY');
      expect(response.headers()['retry-after']).toBe('1');
      return false;
    }
    expect(response.status()).toBe(200);
    if (analysis) expect(body).toEqual(plan);
    else {
      expect(body.items).toHaveLength(1);
      expect(body.items[0].source).toBe(site + 'dense/' + page);
    }
    return true;
  });
  expect((await api.get(jobs + '/' + good)).status()).toBe(200);
  const successes = (await Promise.all(requests)).filter(Boolean).length;
  console.log({ postgres, bytes, successes, busy: requests.length - successes });
  expect(successes).toBeGreaterThan(0);
  for (const route of routes) {
    expect((await api.get(route + '?size=1')).status()).toBe(200);
    expect(await (await api.get(route.replace(/architecture$/, 'action-plan'))).json()).toEqual(plan);
  }
  return { failed, good };
}
