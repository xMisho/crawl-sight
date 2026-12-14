export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

export async function getJson(path: `/${string}`, signal?: AbortSignal): Promise<unknown> {
  const response = await fetch(`/api/v1${path}`, {
    signal,
    headers: { Accept: 'application/json' },
  });

  const body: unknown = await response.json().catch(() => undefined);
  if (!response.ok) {
    const error = asRecord(body);
    throw new ApiError(
      response.status,
      typeof error?.code === 'string' ? error.code : 'HTTP_ERROR',
      typeof error?.message === 'string' ? error.message : `Request failed (HTTP ${response.status}).`,
    );
  }
  if (body === undefined) {
    throw new ApiError(response.status, 'INVALID_RESPONSE', 'The API returned an invalid JSON response.');
  }
  return body;
}

export function asRecord(value: unknown): Record<string, unknown> | undefined {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
    ? value as Record<string, unknown>
    : undefined;
}
