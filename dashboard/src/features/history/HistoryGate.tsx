import type { ReactNode } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { statusQuery } from '../../api/status';
import { Card, EmptyState, ErrorState, Skeleton } from '../../components/ui';

export function HistoryGate({ children }: { children: ReactNode }) {
  const query = useQuery(statusQuery);
  if (query.isPending) return <Skeleton />;
  if (query.isError) return <ErrorState message={query.error.message} busy={query.isFetching} retry={() => void query.refetch()} />;
  if (query.data.status !== 'ok' || !query.data.capabilities?.historicalAudits) {
    return <Card><EmptyState title="History unavailable">
      {query.data.status !== 'ok' ? 'The backend is unavailable.'
        : query.data.capabilities?.storageMode === 'memory' ? 'Saved audits require PostgreSQL mode.'
        : 'This server did not advertise historical audit support.'}
      <Link className="text-link" to="/status">Check connection status</Link>
    </EmptyState></Card>;
  }
  return children;
}
