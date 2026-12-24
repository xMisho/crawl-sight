import { z } from 'zod';
import { recurrences } from '../../api/schedules';
import type { Schedule, ScheduleInput } from '../../api/schedules';

const fieldsSchema = z.object({
  url: z
    .url({ protocol: /^https?$/ })
    .max(4096)
    .refine((value) => {
      const url = new URL(value);
      return (
        !!url.hostname &&
        !url.username &&
        !url.password &&
        /^https?:\/\//i.test(value) &&
        !/[\s\\]/.test(value)
      );
    }, 'Enter an HTTP or HTTPS URL without credentials.'),
  maxPages: z.coerce.number().int().min(1).max(1000),
  delayMillis: z.coerce.number().int().min(100).max(10000),
  recurrence: z.enum(recurrences),
});
export const localValue = (date: Date) =>
  new Date(date.getTime() - date.getTimezoneOffset() * 60000).toISOString().slice(0, 16);

export function initialFields(schedule?: Schedule) {
  return {
    url: schedule?.url ?? '',
    maxPages: String(schedule?.maxPages ?? 20),
    delayMillis: String(schedule?.delayMillis ?? 1000),
    recurrence: schedule?.recurrence ?? 'DAILY',
    intervalMinutes: String((schedule?.intervalSeconds ?? 900) / 60),
    next: schedule ? localValue(new Date(schedule.nextRunAt)) : '',
  };
}

export function scheduleInput(fields: ReturnType<typeof initialFields>, existing?: Schedule): ScheduleInput {
  const parsed = fieldsSchema.safeParse({ ...fields, url: fields.url.trim() });
  if (!parsed.success)
    throw new Error('Enter an HTTP(S) URL without credentials, 1–1000 pages, and a delay of 100–10000 ms.');
  const requestedSeconds =
    parsed.data.recurrence === 'DAILY'
      ? 86400
      : parsed.data.recurrence === 'WEEKLY'
        ? 604800
        : Number(fields.intervalMinutes) * 60;
  const intervalSeconds = Math.round(requestedSeconds);
  if (
    !Number.isFinite(requestedSeconds) ||
    Math.abs(requestedSeconds - intervalSeconds) > 0.000001 ||
    intervalSeconds < 900 ||
    intervalSeconds > 2592000
  ) {
    throw new Error('Enter a custom interval between 15 minutes and 30 days, in whole seconds.');
  }
  const recurrenceChanged =
    existing &&
    (parsed.data.recurrence !== existing.recurrence || intervalSeconds !== existing.intervalSeconds);
  const changedTime = fields.next !== initialFields(existing).next;
  let nextRunAt: string | undefined;
  if (recurrenceChanged || changedTime) {
    const date = new Date(fields.next);
    if (!Number.isFinite(date.getTime()) || localValue(date) !== fields.next) {
      throw new Error('Enter a valid local date and time.');
    }
    nextRunAt = date.toISOString();
  }
  return {
    ...parsed.data,
    intervalSeconds,
    nextRunAt,
    ...(existing?.scope ? { scope: existing.scope } : {}),
  };
}
