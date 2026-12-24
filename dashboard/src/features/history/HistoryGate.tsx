import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { statusQuery } from '../../api/status';
import { Card, EmptyState, ErrorState, Skeleton } from '../../components/ui';

export function HistoryGate({ children, monitoring = false }: { children: ReactNode; monitoring?: boolean }) {
  const query = useQuery(statusQuery);
  if (query.isPending) return <Skeleton />;
  if (query.isError)
    return (
      <ErrorState message={query.error.message} busy={query.isFetching} retry={() => void query.refetch()} />
    );
  if (
    query.data.status !== 'ok' ||
    (monitoring
      ? query.data.capabilities?.storageMode !== 'postgresql'
      : !query.data.capabilities?.historicalAudits)
  ) {
    return (
      <Card>
        <EmptyState title={monitoring ? 'Monitoring unavailable' : 'History unavailable'}>
          {query.data.status !== 'ok'
            ? 'The backend is unavailable.'
            : query.data.capabilities?.storageMode === 'memory'
              ? monitoring
                ? 'Scheduling and monitoring require PostgreSQL mode.'
                : 'Saved audits require PostgreSQL mode.'
              : 'This server did not advertise historical audit support.'}
          {query.data.capabilities?.storageMode === 'memory' && (
            <p>
              You can still run a crawl, export the results and compare two saved JSON files in temporary
              mode.
            </p>
          )}
          <Link className="text-link" to="/status">
            Check connection status
          </Link>
        </EmptyState>
      </Card>
    );
  }
  return children;
}
