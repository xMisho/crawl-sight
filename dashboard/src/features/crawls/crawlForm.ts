import type { CrawlRequest } from '../../api/jobs';

export const crawlLimits = {
  maxPages: { min: 1, max: 1000, initial: 20 },
  delayMillis: { min: 100, max: 10000, initial: 1000 },
};

export function pageLimit(serverMax: number) {
  return Math.min(serverMax, crawlLimits.maxPages.max);
}

type Fields = Record<Exclude<keyof CrawlRequest, 'scope'>, string>;
type Errors = Partial<Fields>;

export function validateCrawl(
  fields: Fields,
): { request: CrawlRequest; errors?: never } | { errors: Errors; request?: never } {
  const errors: Errors = {};
  const url = fields.url.trim();
  try {
    const parsed = new URL(url);
    if (
      !/^https?:\/\//i.test(url) ||
      !parsed.hostname ||
      /[\s\\]/.test(url) ||
      parsed.username ||
      parsed.password ||
      url.length > 4096
    )
      throw new Error();
  } catch {
    errors.url = 'Enter an absolute HTTP or HTTPS URL without credentials.';
  }
  for (const field of ['maxPages', 'delayMillis'] as const) {
    const { min, max } = crawlLimits[field];
    const value = Number(fields[field]);
    if (!/^\d+$/.test(fields[field]) || !Number.isInteger(value) || value < min || value > max) {
      errors[field] = `Enter a whole number from ${min} to ${max}.`;
    }
  }
  if (Object.keys(errors).length > 0) return { errors };
  return { request: { url, maxPages: Number(fields.maxPages), delayMillis: Number(fields.delayMillis) } };
}
