import { queryOptions } from '@tanstack/react-query';
import { z } from 'zod';
import { deleteRequest, getJson, postJson, putJson } from './client';
import { decodeJob } from './jobs';
import { decode, id, instant, pageSchema } from './monitoringSchemas';

export const recurrences = ['DAILY', 'WEEKLY', 'CUSTOM'] as const;
const schedule = z.object({
  id,
  url: z.url({ protocol: /^https?$/ }),
  maxPages: z.number().int().min(1).max(1000),
  delayMillis: z.number().int().min(100).max(10000),
  recurrence: z.enum(recurrences),
  intervalSeconds: z.number().int().min(900).max(2592000),
  enabled: z.boolean(),
  createdAt: instant,
  nextRunAt: instant,
  lastRunAt: instant.nullable(),
  scope: z.record(z.string(), z.unknown()).optional(),
  retryAfter: instant.nullable(),
  lastJobId: id.nullable(),
  lastError: z.string().nullable(),
});
export type Schedule = z.infer<typeof schedule>;
export type ScheduleInput = Pick<
  Schedule,
  'url' | 'maxPages' | 'delayMillis' | 'recurrence' | 'intervalSeconds'
> & { nextRunAt?: string; enabled?: boolean; scope?: Record<string, unknown> };

const path = (scheduleId: string) => `/schedules/${encodeURIComponent(scheduleId)}` as const;
export const schedulesQuery = (page: number) =>
  queryOptions({
    queryKey: ['schedules', 'list', page],
    queryFn: async ({ signal }) =>
      decode(pageSchema(schedule), await getJson(`/schedules?page=${page}&size=10`, signal)),
    retry: false,
    refetchInterval: 10000,
  });
export const scheduleQuery = (scheduleId: string) =>
  queryOptions({
    queryKey: ['schedules', 'detail', scheduleId],
    queryFn: async ({ signal }) => decode(schedule, await getJson(path(scheduleId), signal)),
    retry: false,
    refetchInterval: 10000,
  });
export const scheduleJobsQuery = (scheduleId: string, page: number) =>
  queryOptions({
    queryKey: ['schedules', 'jobs', scheduleId, page],
    queryFn: async ({ signal }) => {
      const result = decode(
        pageSchema(z.unknown()),
        await getJson(`${path(scheduleId)}/jobs?page=${page}&size=10`, signal),
      );
      return { ...result, items: result.items.map(decodeJob) };
    },
    retry: false,
    refetchInterval: 5000,
  });
export const addSchedule = async (input: ScheduleInput) =>
  decode(schedule, await postJson('/schedules', input));
export const editSchedule = async (scheduleId: string, input: ScheduleInput) =>
  decode(schedule, await putJson(path(scheduleId), input));
export const removeSchedule = (scheduleId: string) => deleteRequest(path(scheduleId));
export const setScheduleState = async (scheduleId: string, action: 'pause' | 'resume') =>
  decode(schedule, await postJson(`${path(scheduleId)}/${action}`));
export const runSchedule = async (scheduleId: string) => decodeJob(await postJson(`${path(scheduleId)}/run`));
