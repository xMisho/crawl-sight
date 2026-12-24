import { queryOptions } from '@tanstack/react-query';
import { ApiError, asRecord, getJson } from './client';

export interface ServerStatus {
  service: string;
  status: string;
  apiVersion: number;
  capabilities?: {
    storageMode: 'memory' | 'postgresql';
    historicalAudits: boolean;
  };
}

export async function fetchStatus(signal?: AbortSignal): Promise<ServerStatus> {
  const body = asRecord(await getJson('/status', signal));
  if (
    typeof body?.service !== 'string' ||
    typeof body.status !== 'string' ||
    typeof body.apiVersion !== 'number' ||
    !Number.isInteger(body.apiVersion)
  ) {
    throw new ApiError(200, 'INVALID_RESPONSE', 'The API returned an invalid status response.');
  }
  const capabilities = asRecord(body.capabilities);
  const mode = capabilities?.storageMode;
  return {
    service: body.service,
    status: body.status,
    apiVersion: body.apiVersion,
    capabilities:
      (mode === 'memory' || mode === 'postgresql') && typeof capabilities?.historicalAudits === 'boolean'
        ? { storageMode: mode, historicalAudits: capabilities.historicalAudits }
        : undefined,
  };
}

export const statusQuery = queryOptions({
  queryKey: ['server-status'],
  queryFn: ({ signal }) => fetchStatus(signal),
  retry: false,
  staleTime: 4000,
  refetchInterval: 5000,
});
