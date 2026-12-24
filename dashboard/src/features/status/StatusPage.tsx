import { useQuery } from '@tanstack/react-query';
import { CircleCheck } from 'lucide-react';
import type { ReactNode } from 'react';
import { statusQuery } from '../../api/status';
import { Card, ErrorState, Skeleton } from '../../components/ui';

export function StatusPage({ showAddress = false }: { showAddress?: boolean }) {
  const query = useQuery(statusQuery);
  const retry = () => void query.refetch();
  if (query.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  if (query.isError || query.data?.status !== 'ok')
    return (
      <Card>
        <h2>Backend unavailable</h2>
        <ErrorState
          message={query.error?.message ?? 'The API reported a non-operational status.'}
          busy={query.isFetching}
          retry={retry}
        />
      </Card>
    );
  const { apiVersion, capabilities } = query.data;
  const storage =
    capabilities?.storageMode === 'postgresql'
      ? 'PostgreSQL'
      : capabilities?.storageMode === 'memory'
        ? 'Temporary (in memory)'
        : 'Unknown';
  return (
    <Card>
      <h2 className="connected status-heading">
        <CircleCheck size={21} aria-hidden="true" />
        Backend connected
      </h2>
      <dl className="status-details">
        <Row label="API status">Operational</Row>
        {showAddress && (
          <Row label="Server address">
            <code>{window.location.origin}</code>
          </Row>
        )}
        <Row label="API version">
          <code>{apiVersion}</code>
        </Row>
        <Row label="Storage mode">{storage}</Row>
        <Row label="Historical audits">
          {capabilities ? (capabilities.historicalAudits ? 'Available' : 'Unavailable') : 'Unknown'}
        </Row>
        <Row label="Environment">Local</Row>
      </dl>
    </Card>
  );
}

function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div>
      <dt className="muted">{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}
