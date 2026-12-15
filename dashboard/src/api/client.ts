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
  return requestJson(path, { signal });
}

export function postJson(path: `/${string}`, payload?: unknown): Promise<unknown> {
  return requestJson(path, {
    method: 'POST',
    ...(payload === undefined ? {} : {
      body: JSON.stringify(payload),
      headers: { 'Content-Type': 'application/json' },
    }),
  });
}

export async function deleteRequest(path: `/${string}`): Promise<void> {
  await requestJson(path, { method: 'DELETE' });
}

export async function getJsonBlob(path: `/${string}`): Promise<Blob> {
  const result = await requestJson(path, {}, true);
  if (!(result instanceof Blob)) throw new ApiError(200, 'INVALID_RESPONSE', 'No report was returned.');
  return result;
}

async function requestJson(path: `/${string}`, options: RequestInit, asBlob = false): Promise<unknown> {
  const deadline = AbortSignal.timeout(20_000);
  const signal = options.signal ? AbortSignal.any([options.signal, deadline]) : deadline;
  try {
    const response = await fetch(`/api/v1${path}`, {
      ...options, signal,
      headers: { Accept: 'application/json', ...options.headers },
    });
    if (asBlob && response.ok && response.status !== 204) return await response.blob();
    if (response.status === 204) return undefined;
    let body: unknown;
    try {
      body = await response.json();
    } catch (error) {
      if (signal.aborted) throw error;
    }
    return decodeResponse(response, body);
  } catch (error) {
    if (deadline.aborted && !options.signal?.aborted) {
      throw new ApiError(0, 'REQUEST_TIMEOUT', options.method === 'POST'
        ? 'The request timed out. Check Crawl jobs before trying again, since the server may have accepted it.'
        : 'The request timed out. Try again.');
    }
    throw error;
  }
}

function decodeResponse(response: Response, body: unknown): unknown {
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
