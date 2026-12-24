import { queryOptions } from '@tanstack/react-query';
import { ApiError, asRecord, getJson, postJson } from './client';

const states = ['QUEUED', 'RUNNING', 'COMPLETED', 'CANCELLED', 'FAILED', 'TIMED_OUT'] as const;
export type JobState = (typeof states)[number];
export interface CrawlJob {
  id: string;
  destination: string;
  state: JobState;
  submittedAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  reason: string | null;
  errorCode?: string;
  maxPages?: number;
  progress: { attemptedPages: number; discoveredUrls: number; pendingUrls: number; robotsSkipped: number };
}
export interface CrawlRequest {
  url: string;
  maxPages: number;
  delayMillis: number;
  scope?: Record<string, unknown>;
}

export function isActive(job?: CrawlJob) {
  return job?.state === 'QUEUED' || job?.state === 'RUNNING';
}

const invalidResponse = () => new ApiError(200, 'INVALID_JOB', 'The API returned invalid crawl job data.');
const nullableString = (value: unknown): value is string | null =>
  value === null || typeof value === 'string';
const count = (value: unknown): value is number =>
  typeof value === 'number' && Number.isSafeInteger(value) && value >= 0;

export function decodeJob(value: unknown): CrawlJob {
  const job = asRecord(value);
  const progress = asRecord(job?.progress);
  const state = states.find((candidate) => candidate === job?.state);
  if (
    !job ||
    !state ||
    typeof job.id !== 'string' ||
    typeof job.destination !== 'string' ||
    typeof job.submittedAt !== 'string' ||
    !nullableString(job.startedAt) ||
    !nullableString(job.finishedAt) ||
    !nullableString(job.reason) ||
    !progress ||
    !count(progress.attemptedPages) ||
    !count(progress.discoveredUrls) ||
    !count(progress.pendingUrls) ||
    !count(progress.robotsSkipped)
  )
    throw invalidResponse();

  return {
    id: job.id,
    destination: job.destination,
    state,
    submittedAt: job.submittedAt,
    startedAt: job.startedAt,
    finishedAt: job.finishedAt,
    reason: job.reason,
    errorCode: typeof job.errorCode === 'string' ? job.errorCode : undefined,
    maxPages: count(job.maxPages) && job.maxPages > 0 ? job.maxPages : undefined,
    progress: {
      attemptedPages: progress.attemptedPages,
      discoveredUrls: progress.discoveredUrls,
      pendingUrls: progress.pendingUrls,
      robotsSkipped: progress.robotsSkipped,
    },
  };
}

export const submitCrawl = async (request: CrawlRequest) => decodeJob(await postJson('/jobs', request));
export const cancelCrawl = async (id: string) =>
  decodeJob(await postJson(`/jobs/${encodeURIComponent(id)}/cancel`));

export const jobsQuery = queryOptions({
  queryKey: ['crawl-jobs'],
  queryFn: async ({ signal }) => {
    const body = await getJson('/jobs', signal);
    if (!Array.isArray(body)) throw invalidResponse();
    return body.map(decodeJob);
  },
  refetchInterval: (query) => (query.state.data?.some(isActive) ? 1000 : 10_000),
  retry: false,
});

export const jobQuery = (id: string) =>
  queryOptions({
    queryKey: ['crawl-job', id],
    queryFn: async ({ signal }) => decodeJob(await getJson(`/jobs/${encodeURIComponent(id)}`, signal)),
    refetchInterval: (query) => {
      const error = query.state.error;
      if (error instanceof ApiError && [400, 404].includes(error.status)) return false;
      return isActive(query.state.data) ? 1000 : false;
    },
    retry: false,
  });
