import { queryOptions } from '@tanstack/react-query';
import { z } from 'zod';
import { getJson, postJson } from './client';
import { comparisonSchema } from './history';
import { count, decode, id, instant, pageSchema } from './monitoringSchemas';
import { decodeReport } from './reports';

export const notificationTypes = [
  'CONFIRMED_REGRESSION',
  'JOB_FAILED',
  'JOB_TIMED_OUT',
  'DESTINATION_REJECTED',
  'ADMISSION_BLOCKED',
] as const;
export const severities = ['HIGH', 'MEDIUM', 'LOW', 'INFO'] as const;
const key = z.object({ rule: z.string(), source: z.string(), target: z.string(), qualifier: z.string() });
const notification = z.object({
  id,
  type: z.enum(notificationTypes),
  severity: z.enum(severities),
  scheduleId: id,
  jobId: id.nullable(),
  createdAt: instant,
  readAt: instant.nullable(),
  details: z.object({
    destination: z.string().optional(),
    reason: z.string().nullish(),
    errorCode: z.string().nullish(),
    findings: z.array(z.object({ key, message: z.string() })).optional(),
    affectedUrls: z.array(z.string()).optional(),
  }),
});
export type Notification = z.infer<typeof notification>;

const regression = z.object({
  auditId: id,
  baselineAuditId: id.nullable(),
  scheduleId: id,
  destination: z.string().optional(),
  state: z.enum(['PENDING', 'PROCESSING', 'COMPLETED', 'NO_BASELINE', 'FAILED']),
  queuedAt: instant,
  startedAt: instant.nullable(),
  finishedAt: instant.nullable(),
  newCount: count.nullable(),
  stillPresentCount: count.nullable(),
  resolvedCount: count.nullable(),
  unverifiedCount: count.nullable(),
  confirmedRegressionCount: count.nullable(),
  failureReason: z.string().nullable(),
  evidenceUnavailable: z.string().nullish(),
});
export type Regression = z.infer<typeof regression>;
const detail = z.object({
  summary: regression,
  evidenceUnavailable: z.string().nullish(),
  evidence: z
    .object({
      analysis: z.object({ comparison: comparisonSchema, confirmedRegressionKeys: z.array(key) }),
      before: z.unknown(),
      after: z.unknown(),
    })
    .nullable(),
});

export const unreadQuery = queryOptions({
  queryKey: ['notifications', 'unread'],
  queryFn: async ({ signal }) =>
    decode(z.object({ unreadCount: count }), await getJson('/notifications/unread-count', signal)),
  retry: false,
  refetchInterval: 10000,
});
export const notificationsQuery = (filters: URLSearchParams) =>
  queryOptions({
    queryKey: ['notifications', 'list', filters.toString()],
    queryFn: async ({ signal }) =>
      decode(pageSchema(notification), await getJson(`/notifications?${filters}`, signal)),
    retry: false,
    refetchInterval: 10000,
  });
export const markRead = async (notificationId: string) =>
  decode(notification, await postJson(`/notifications/${encodeURIComponent(notificationId)}/read`));
export const markAllRead = async () =>
  decode(z.object({ markedRead: count }), await postJson('/notifications/read-all'));

export const regressionsQuery = (page: number) =>
  queryOptions({
    queryKey: ['regressions', 'list', page],
    queryFn: async ({ signal }) =>
      decode(pageSchema(regression), await getJson(`/regressions?page=${page}&size=10`, signal)),
    retry: false,
    refetchInterval: 10000,
  });
export const regressionQuery = (auditId: string) =>
  queryOptions({
    queryKey: ['regressions', 'detail', auditId],
    queryFn: async ({ signal }) => {
      const { summary, evidence, evidenceUnavailable } = decode(
        detail,
        await getJson(`/regressions/${encodeURIComponent(auditId)}`, signal),
      );
      return {
        summary,
        evidenceUnavailable,
        evidence: evidence && {
          result: evidence.analysis.comparison,
          confirmedKeys: evidence.analysis.confirmedRegressionKeys,
          before: decodeReport(evidence.before).report,
          after: decodeReport(evidence.after).report,
        },
      };
    },
    retry: false,
    refetchInterval: (query) =>
      ['PENDING', 'PROCESSING'].includes(query.state.data?.summary.state ?? '') ? 5000 : false,
  });
