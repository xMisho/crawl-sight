import { queryOptions } from '@tanstack/react-query';
import { z } from 'zod';
import { ApiError, getJson } from './client';

const catalogue = z.array(z.object({ id: z.string().min(1), category: z.string().min(1) }));

export const rulesQuery = queryOptions({
  queryKey: ['seo-rules'],
  queryFn: async ({ signal }) => {
    const result = catalogue.safeParse(await getJson('/rules', signal));
    if (!result.success)
      throw new ApiError(200, 'INVALID_RULES', 'The API returned an invalid SEO rule catalogue.');
    return result.data;
  },
  staleTime: 5 * 60_000,
  retry: false,
});
