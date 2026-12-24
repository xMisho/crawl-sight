import { expect, it } from 'vitest';
import { initialFields, localValue, scheduleInput } from './scheduleForm';
import type { Schedule } from '../../api/schedules';

const initial = { ...initialFields(), url: 'https://example.test/' };

it('converts local schedule input to the corresponding UTC instant', () => {
  const date = new Date(2027, 0, 10, 9, 30);
  expect(scheduleInput({ ...initial, next: localValue(date) }).nextRunAt).toBe(date.toISOString());
  expect(scheduleInput(initial).nextRunAt).toBeUndefined();
});

it('rejects unsupported destinations, limits and impossible local times', () => {
  for (const invalid of [
    { url: 'https://user:password@example.test/' },
    { url: 'ftp://example.test/' },
    { maxPages: '1001' },
    { delayMillis: '99' },
    { recurrence: 'CUSTOM', intervalMinutes: '14' },
    { next: '2027-02-30T09:30' },
  ] as const) {
    expect(() => scheduleInput({ ...initial, ...invalid })).toThrow();
  }
});

it('preserves an unedited execution instant and custom intervals defined in seconds', () => {
  const schedule: Schedule = {
    id: '62b5e34d-b721-4289-81f1-2b3bb6a33249',
    url: initial.url,
    enabled: true,
    recurrence: 'CUSTOM',
    intervalSeconds: 901,
    maxPages: 20,
    delayMillis: 1000,
    createdAt: '2027-01-01T09:00:00Z',
    nextRunAt: '2027-01-01T09:20:31.432Z',
    retryAfter: null,
    lastRunAt: null,
    lastJobId: null,
    lastError: null,
  };
  const fields = initialFields(schedule);
  expect(scheduleInput(fields, schedule)).toMatchObject({ nextRunAt: undefined, intervalSeconds: 901 });
  expect(scheduleInput({ ...fields, recurrence: 'WEEKLY' }, schedule)).toMatchObject({
    intervalSeconds: 604800,
  });
});
