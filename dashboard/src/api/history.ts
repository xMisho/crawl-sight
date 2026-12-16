import { queryOptions } from '@tanstack/react-query';
import { z } from 'zod';
import { ApiError, deleteRequest, getJson, postJson } from './client';
import { decodeJob } from './jobs';
import { decodeReport } from './reports';

const count = z.number().int().nonnegative();
const websiteSchema = z.object({ id: z.string(), initialOrigin: z.string() });
const pageSchema = z.object({ items: z.array(z.unknown()), page: count, size: count, hasMore: z.boolean() });
const counts = z.record(z.string(), count);
const summarySchema = z.object({
  jobId: z.string(), startUrl: z.string().nullable(), finishedAt: z.string().nullable(), findings: count,
  bySeverity: counts, byCategory: counts, byCoverageState: counts,
});
export const comparisonSchema = z.object({
  changes: z.array(z.object({
    status: z.enum(['NEW', 'STILL_PRESENT', 'RESOLVED', 'UNVERIFIED']),
    key: z.object({ rule: z.string(), source: z.string(), target: z.string(), qualifier: z.string() }),
    message: z.string(), severity: z.string().nullish(), category: z.string().nullish(),
  })),
  originMismatch: z.object({ before: z.string(), after: z.string() }).nullish(),
});

export type Website = z.infer<typeof websiteSchema>;
export type AuditSummary = z.infer<typeof summarySchema>;
export type Comparison = z.infer<typeof comparisonSchema>;
export type ComparisonChange = Comparison['changes'][number];

function validate<T>(schema: z.ZodType<T>, body: unknown): T {
  const result = schema.safeParse(body);
  if (!result.success) throw new ApiError(200, 'INVALID_HISTORY', 'The API returned invalid historical audit data.');
  return result.data;
}

export const websitesQuery = (page: number, size = 10) => queryOptions({
  queryKey: ['history', 'websites', page, size],
  queryFn: async ({ signal }) => {
    const response = validate(pageSchema, await getJson(`/history/websites?page=${page}&size=${size}`, signal));
    return { ...response, items: response.items.map(item => validate(websiteSchema, item)) };
  },
  retry: false,
});

export const websiteJobsQuery = (id: string, page: number, size = 10) => queryOptions({
  queryKey: ['history', 'jobs', id, page, size],
  queryFn: async ({ signal }) => {
    const response = validate(pageSchema, await getJson(`/history/websites/${encodeURIComponent(id)}/jobs?page=${page}&size=${size}`, signal));
    return { ...response, items: response.items.map(decodeJob) };
  },
  retry: false,
});

export const summaryQuery = (kind: 'websites' | 'reports', id: string) => queryOptions({
  queryKey: ['history', 'summary', kind, id],
  staleTime: kind === 'websites' ? 0 : 30_000,
  queryFn: async ({ signal }) => validate(summarySchema,
    await getJson(`/history/${kind}/${encodeURIComponent(id)}/summary`, signal)),
  retry: false,
});

export const savedReportQuery = (id: string) => queryOptions({
  queryKey: ['history', 'report', id],
  queryFn: async ({ signal }) => decodeReport(await getJson(`/history/reports/${encodeURIComponent(id)}`, signal)).report,
  retry: false,
});

export const comparisonQuery = (before: string, after: string) => queryOptions({
  queryKey: ['history', 'comparison', before, after],
  queryFn: async ({ signal }) => validate(comparisonSchema,
    await getJson(`/history/compare?${new URLSearchParams({ before, after })}`, signal)),
  retry: false,
});

export const compareUploads = async (before: unknown, after: unknown) =>
  validate(comparisonSchema, await postJson('/compare', { before, after }));

export const deleteAudit = (id: string) => deleteRequest(`/history/reports/${encodeURIComponent(id)}`);
