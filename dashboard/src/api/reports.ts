import { queryOptions } from '@tanstack/react-query';
import { z } from 'zod';
import { ApiError, getJson } from './client';

const count = z.number().int().nonnegative();
const text = z.string().nullish();
const attributes = z.record(z.string(), z.unknown());

const findingSchema = z.object({
  key: z.object({ rule: z.string().min(1), source: z.string().min(1), target: text, qualifier: text }),
  message: z.string(),
  severity: z.enum(['HIGH', 'MEDIUM', 'LOW', 'INFO']).nullish(),
  category: z.string().nullish(),
  evidence: attributes.nullish(),
});

const reportSchema = z.object({
  schemaVersion: z.literal(1),
  startUrl: z.string().min(1),
  startedAt: text,
  finishedAt: text,
  configuration: z
    .object({
      scope: attributes.nullish(),
      maxPages: count,
      maxDiscoveredUrls: count,
      maxPendingUrls: count,
      delayMillis: count,
    })
    .nullish(),
  coverage: z.object({
    discoveredUrls: count,
    discoveryTruncated: z.boolean(),
    queueTruncated: z.boolean(),
    robotsError: text,
    filteredUrls: z.array(z.object({ url: z.string(), reason: z.string() })).nullish(),
    redirectChains: z.array(z.looseObject({ source: z.string() })).nullish(),
    urls: z.array(
      z.looseObject({
        url: z.string().min(1),
        state: z.enum(['FETCHED', 'FETCH_ERROR', 'SKIPPED_ROBOTS', 'UNVISITED']),
        statusCode: count.nullish(),
        fetchError: text,
        html: attributes.nullish(),
        redirectLocation: attributes.nullish(),
      }),
    ),
  }),
  sitemap: z
    .object({
      incomplete: z.boolean(),
      discoveryIncomplete: z.boolean(),
      sitemapsDiscovered: count,
      sitemapsProcessed: count,
      totalUrls: count,
      uniqueUrls: count,
      successfullyCrawledUrls: count,
      invalidUrls: count,
      excludedUrls: count,
      documents: z.array(z.looseObject({ url: text, state: z.string(), detail: text })),
      urls: z.array(
        z.looseObject({
          declaration: z.looseObject({ url: text, originalUrl: text, sitemap: z.string(), exclusion: text }),
          outcome: z.string(),
          statusCode: count.nullish(),
          admittedFromSitemap: z.boolean(),
          internallyLinked: z.boolean(),
        }),
      ),
      sitemapOnlyUrls: z.array(z.string()),
      linkedUrlsMissingFromSitemaps: z.array(z.string()),
      potentialOrphanCandidates: z.array(z.string()),
    })
    .nullish(),
  architecture: z
    .object({
      edges: z.array(z.looseObject({ source: z.string(), target: z.string() })).nullish(),
      truncated: z.boolean(),
      incomplete: z.boolean(),
      seeds: z.array(z.string()),
      depthDistribution: z.record(z.string(), count),
      summary: z.record(z.string(), count),
      pages: z.array(
        z.looseObject({
          url: z.string(),
          depth: count.nullish(),
          incomingPages: count,
          outgoingTargets: count,
          orphanAssessment: text,
        }),
      ),
    })
    .nullish(),
  findings: z.array(findingSchema),
});

export type AuditReport = z.infer<typeof reportSchema>;
export type AuditFinding = z.infer<typeof findingSchema>;
export type CoverageEntry = AuditReport['coverage']['urls'][number];

export function decodeReport(raw: unknown) {
  const result = reportSchema.safeParse(raw);
  if (!result.success) {
    throw new ApiError(
      200,
      'INVALID_REPORT',
      'This report is invalid or uses an unsupported schema. Expected schema v1.',
    );
  }
  return { report: result.data, raw };
}

export function isUnverified(finding: AuditFinding) {
  return (
    finding.evidence?.outcome === 'UNVERIFIED' ||
    (finding.key.rule === 'HREFLANG_RECIPROCITY' && finding.message === 'target not verified')
  );
}

export const fetchReport = async (id: string, signal?: AbortSignal) =>
  decodeReport(await getJson(`/jobs/${encodeURIComponent(id)}/report`, signal));

export const reportQuery = (id: string) =>
  queryOptions({
    queryKey: ['audit-report', id],
    queryFn: async ({ signal }) => ({ report: (await fetchReport(id, signal)).report }),
    staleTime: 60000,
    gcTime: 90000,
    structuralSharing: false,
    retry: false,
  });
