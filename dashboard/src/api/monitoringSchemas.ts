import { z } from 'zod';
import { ApiError } from './client';

export const count = z.number().int().nonnegative();
export const id = z.uuid();
export const instant = z.iso.datetime({ offset: true });
export const pageSchema = <T extends z.ZodType>(schema: T) =>
  z.object({ items: z.array(schema), page: count, size: count, hasMore: z.boolean() });

export function decode<T>(schema: z.ZodType<T>, data: unknown): T {
  const result = schema.safeParse(data);
  if (!result.success)
    throw new ApiError(200, 'INVALID_MONITORING_RESPONSE', 'The server returned unexpected monitoring data.');
  return result.data;
}
