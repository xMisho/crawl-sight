import { CircleCheck, CircleHelp, TriangleAlert } from 'lucide-react';
import { Stat } from '../../components/ui/Insights';
import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import { ApiError, requestMessage } from '../../api/client';
import { regressionQuery, regressionsQuery } from '../../api/monitoring';
import type { Regression } from '../../api/monitoring';
import { Card, EmptyState, ErrorState, Pagination, Skeleton } from '../../components/ui';
import { ComparisonResults } from '../comparison/ComparePage';
import { JobTime } from '../crawls/CrawlJobsPage';
import { ruleLabel } from '../reports/guidance';

const states: Record<Regression['state'], string> = {
  PENDING: 'Pending', PROCESSING: 'Processing', COMPLETED: 'Compared', NO_BASELINE: 'No comparable baseline', FAILED: 'Analysis failed',
};
const inconclusive = (row: Regression) => (row.unverifiedCount ?? 0)
  + Math.max(0, (row.newCount ?? 0) - (row.confirmedRegressionCount ?? 0));

export function MonitoringPage() {
  const [page, setPage] = useState(0);
  const query = useQuery(regressionsQuery(page));
  if (query.isPending) return <Card><Skeleton /></Card>;
  if (query.isError) return <ErrorState message={requestMessage(query.error)} retry={() => void query.refetch()} busy={query.isFetching} />;
  const rows = query.data.items;
  return <>
    {rows.length ? <>
      <section aria-label="Monitoring totals for this page" className="report-section">
        <p className="muted">Totals for the audits on this page</p>
        <div className="insight-stats">
          <Stat icon={CircleCheck} tone="success" label="Completed comparisons" value={rows.filter(row => row.state === 'COMPLETED').length} />
          <Stat icon={TriangleAlert} tone="danger" label="Confirmed regressions" value={rows.reduce((sum, row) => sum + (row.confirmedRegressionCount ?? 0), 0)} />
          <Stat icon={CircleHelp} tone="warning" label="Inconclusive findings" value={rows.reduce((sum, row) => sum + inconclusive(row), 0)} />
        </div>
      </section>
      <section className="report-section event-stream" aria-label="Monitoring activity">
        <h2>Monitoring activity</h2>
        {rows.map(row => <Card key={row.auditId} className="report-section event-entry"
          data-tone={row.state === 'FAILED' || row.confirmedRegressionCount ? 'danger'
            : row.state === 'COMPLETED' ? inconclusive(row) ? 'warning' : 'success' : 'muted'}>
          <div className="report-heading"><h3 className="data-value">{row.destination ?? row.auditId}</h3><JobTime value={row.finishedAt ?? row.queuedAt} /></div>
          <span className="state-chip">{states[row.state]}</span>
          {row.state === 'COMPLETED' && <p><strong>{row.confirmedRegressionCount ?? 0}</strong> confirmed {row.confirmedRegressionCount === 1 ? 'regression' : 'regressions'}
            {' · '}<strong>{inconclusive(row)}</strong> inconclusive {inconclusive(row) === 1 ? 'finding' : 'findings'}</p>}
          {row.failureReason && <p className="coverage-limit">{row.failureReason}</p>}
          <div className="history-actions">
            <Link className="text-link" to={`/monitoring/${row.auditId}`}>Analysis details</Link>
            <Link className="text-link" to={`/reports/${row.auditId}`}>Audit report</Link>
            <Link className="text-link" to={'/schedules/' + row.scheduleId}>View schedule</Link>
          </div>
        </Card>)}
      </section>
    </> : <Card><EmptyState title="No analyses on this page">Completed scheduled crawls appear here when their analysis is queued.</EmptyState></Card>}
    {(page > 0 || query.data.hasMore) && <Pagination page={page} hasMore={query.data.hasMore} onChange={setPage} />}
  </>;
}

export function RegressionPage() {
  const { auditId } = useParams();
  if (!auditId) return null;
  return <RegressionDetail key={auditId} id={auditId} />;
}

function RegressionDetail({ id }: { id: string }) {
  const [page, setPage] = useState(0);
  const query = useQuery(regressionQuery(id));
  if (query.isPending) return <Card><Skeleton /></Card>;
  if (query.isError) return query.error instanceof ApiError && query.error.status === 404
    ? <Card><EmptyState title="Regression evidence unavailable">The audit report or its analysis may have been deleted.
      <div className="history-actions"><Link className="text-link" to="/notifications">Notifications</Link>
        <Link className="text-link" to="/monitoring">Monitoring</Link></div>
    </EmptyState></Card>
    : <ErrorState message={requestMessage(query.error)} retry={() => void query.refetch()} busy={query.isFetching} />;
  const { summary, evidence, evidenceUnavailable } = query.data;
  return <>
    <Card className="report-section">
      <div className="report-heading"><h2>{states[summary.state]}</h2>
        <Link className="text-link" to="/monitoring">All analyses</Link></div>
      {summary.destination && <code>{summary.destination}</code>}
      {summary.state === 'NO_BASELINE' && <p>No earlier retained audit matches this schedule’s destination and configuration.</p>}
      {evidenceUnavailable && <p className="coverage-limit">{evidenceUnavailable}</p>}
      {summary.failureReason && <p className="coverage-limit">{summary.failureReason}</p>}
      <p>Queued <JobTime value={summary.queuedAt} /> · Finished <JobTime value={summary.finishedAt} /></p>
      <div className="history-actions">
        <Link className="text-link" to={`/reports/${id}`}>Current audit</Link>
        {summary.baselineAuditId && <Link className="text-link" to={`/reports/${summary.baselineAuditId}`}>Baseline audit</Link>}
        <Link className="text-link" to={`/schedules/${summary.scheduleId}`}>Schedule</Link>
      </div>
    </Card>
    {evidence && <>
      <Card className="report-section">
        <h2>Confirmed regressions</h2>
        <p>{inconclusive(summary)} inconclusive findings</p>
        {evidence.confirmedKeys.length > 0 ? <ul className="comparison-warning-list">
          {evidence.confirmedKeys.slice(page * 15, page * 15 + 15).map(key => <li key={JSON.stringify(key)}>
            {ruleLabel(key.rule)} · <code>{key.source}</code>{key.target && <> → <code>{key.target}</code></>}
          </li>)}
        </ul> : <p>No confirmed regressions in this comparison.</p>}
        {evidence.confirmedKeys.length > 15 && <Pagination page={page} onChange={setPage}
          hasMore={(page + 1) * 15 < evidence.confirmedKeys.length} />}
      </Card>
      <ComparisonResults result={evidence.result} before={evidence.before} after={evidence.after} />
    </>}
  </>;
}
