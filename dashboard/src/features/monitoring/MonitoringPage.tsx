import { UrlText } from '../reports/UrlText';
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
  PENDING: 'Pending',
  PROCESSING: 'Pending',
  COMPLETED: 'Compared',
  NO_BASELINE: 'No comparable baseline',
  FAILED: 'Analysis failed',
};
function inconclusive(row: Regression) {
  if (row.unverifiedCount == null || row.newCount == null || row.confirmedRegressionCount == null)
    return null;
  return row.unverifiedCount + Math.max(0, row.newCount - row.confirmedRegressionCount);
}

function pageTotal(rows: Regression[], count: (row: Regression) => number | null) {
  const completed = rows.filter((row) => row.state === 'COMPLETED');
  if (!completed.length) {
    if (rows.some((row) => row.state === 'PROCESSING' || row.state === 'PENDING')) return 'Pending';
    return rows.some((row) => row.state === 'FAILED') ? 'Unavailable' : '—';
  }
  let total = 0;
  for (const row of completed) {
    const value = count(row);
    if (value == null) return 'Unavailable';
    total += value;
  }
  return total;
}

export function MonitoringPage() {
  const [page, setPage] = useState(0);
  const query = useQuery(regressionsQuery(page));
  if (query.isPending)
    return (
      <Card>
        <Skeleton label="Loading monitoring evidence" />
      </Card>
    );
  if (query.isError)
    return (
      <ErrorState
        message={requestMessage(query.error)}
        retry={() => void query.refetch()}
        busy={query.isFetching}
      />
    );
  const rows = query.data.items;
  const completed = rows.filter((row) => row.state === 'COMPLETED');
  return (
    <>
      {rows.length ? (
        <>
          <section aria-label="Monitoring totals for this page" className="report-section">
            <p className="muted">
              Totals for completed comparisons on this page. A dash means there is no comparison yet.
            </p>
            <div className="insight-stats">
              <Stat
                icon={CircleCheck}
                tone="success"
                label="Completed comparisons"
                value={completed.length}
              />
              <Stat
                icon={TriangleAlert}
                tone="danger"
                label="Confirmed regressions"
                value={pageTotal(rows, (row) => row.confirmedRegressionCount)}
              />
              <Stat
                icon={CircleHelp}
                tone="warning"
                label="Inconclusive findings"
                value={pageTotal(rows, inconclusive)}
              />
            </div>
          </section>
          <section className="report-section event-stream" aria-label="Monitoring activity">
            <h2>Monitoring activity</h2>
            {rows.map((row) => (
              <Card
                key={row.auditId}
                className="report-section event-entry"
                data-tone={
                  row.state === 'FAILED' || (row.state === 'COMPLETED' && row.confirmedRegressionCount)
                    ? 'danger'
                    : row.state === 'COMPLETED' && inconclusive(row) !== null
                      ? inconclusive(row)
                        ? 'warning'
                        : 'success'
                      : 'muted'
                }
              >
                <div className="report-heading">
                  <h3 className="data-value">{row.destination ?? row.auditId}</h3>
                  <JobTime value={row.finishedAt ?? row.queuedAt} />
                </div>
                <span className="state-chip">{states[row.state]}</span>
                {row.state === 'COMPLETED' && (
                  <p>
                    <strong>{row.confirmedRegressionCount ?? 'Unavailable'}</strong> confirmed{' '}
                    {row.confirmedRegressionCount === 1 ? 'regression' : 'regressions'}
                    {' · '}
                    <strong>{inconclusive(row) ?? 'Unavailable'}</strong> inconclusive{' '}
                    {inconclusive(row) === 1 ? 'finding' : 'findings'}
                  </p>
                )}
                {row.failureReason && <p className="coverage-limit">{row.failureReason}</p>}
                <div className="history-actions">
                  <Link className="text-link" to={`/monitoring/${row.auditId}`}>
                    Analysis details
                  </Link>
                  <Link className="text-link" to={`/reports/${row.auditId}`}>
                    Audit report
                  </Link>
                  <Link className="text-link" to={'/schedules/' + row.scheduleId}>
                    View schedule
                  </Link>
                </div>
              </Card>
            ))}
          </section>
        </>
      ) : (
        <Card>
          <EmptyState title="No analyses on this page">
            Completed scheduled crawls appear here when their analysis is queued.{' '}
            <Link className="text-link" to="/schedules">
              View schedules
            </Link>
          </EmptyState>
        </Card>
      )}
      {(page > 0 || query.data.hasMore) && (
        <Pagination page={page} hasMore={query.data.hasMore} onChange={setPage} />
      )}
    </>
  );
}

export function RegressionPage() {
  const { auditId } = useParams();
  if (!auditId) return null;
  return <RegressionDetail key={auditId} id={auditId} />;
}

function RegressionDetail({ id }: { id: string }) {
  const [page, setPage] = useState(0);
  const query = useQuery(regressionQuery(id));
  if (query.isPending)
    return (
      <Card>
        <Skeleton label="Loading monitoring evidence" />
      </Card>
    );
  if (query.isError)
    return query.error instanceof ApiError && query.error.status === 404 ? (
      <Card>
        <EmptyState title="Regression evidence unavailable">
          The audit report or its analysis may have been deleted.
          <div className="history-actions">
            <Link className="text-link" to="/notifications">
              Notifications
            </Link>
            <Link className="text-link" to="/monitoring">
              Monitoring
            </Link>
          </div>
        </EmptyState>
      </Card>
    ) : (
      <ErrorState
        message={requestMessage(query.error)}
        retry={() => void query.refetch()}
        busy={query.isFetching}
      />
    );
  const { summary, evidence, evidenceUnavailable } = query.data;
  return (
    <>
      <Card className="report-section">
        <div className="report-heading">
          <h2>{states[summary.state]}</h2>
          <Link className="text-link" to="/monitoring">
            All analyses
          </Link>
        </div>
        <p>
          Confirmed regressions ·{' '}
          <strong>{pageTotal([summary], (row) => row.confirmedRegressionCount)}</strong>
        </p>
        {summary.destination && (
          <code>
            <UrlText value={summary.destination} />
          </code>
        )}
        {summary.state === 'NO_BASELINE' && (
          <p>No earlier retained audit matches this schedule’s destination and configuration.</p>
        )}
        {evidenceUnavailable && <p className="coverage-limit">{evidenceUnavailable}</p>}
        {summary.failureReason && <p className="coverage-limit">{summary.failureReason}</p>}
        <p>
          Queued <JobTime value={summary.queuedAt} /> · Finished <JobTime value={summary.finishedAt} />
        </p>
        <div className="history-actions">
          <Link className="text-link" to={`/reports/${id}`}>
            Current audit
          </Link>
          {summary.baselineAuditId && (
            <Link className="text-link" to={`/reports/${summary.baselineAuditId}`}>
              Baseline audit
            </Link>
          )}
          <Link className="text-link" to={`/schedules/${summary.scheduleId}`}>
            Schedule
          </Link>
        </div>
      </Card>
      {evidence && summary.state === 'COMPLETED' && (
        <>
          <Card className="report-section">
            <h2>Confirmed regressions</h2>
            <p>{inconclusive(summary) ?? 'Unavailable'} inconclusive findings</p>
            {evidence.confirmedKeys.length > 0 ? (
              <ul className="comparison-warning-list">
                {evidence.confirmedKeys.slice(page * 15, page * 15 + 15).map((key) => (
                  <li key={JSON.stringify(key)}>
                    {ruleLabel(key.rule)} ·{' '}
                    <code>
                      <UrlText value={key.source} />
                    </code>
                    {key.target && (
                      <>
                        {' '}
                        →{' '}
                        <code>
                          <UrlText value={key.target} />
                        </code>
                      </>
                    )}
                  </li>
                ))}
              </ul>
            ) : (
              <p>
                {summary.confirmedRegressionCount === 0 && summary.state === 'COMPLETED'
                  ? 'No confirmed regressions in this comparison.'
                  : 'Regression details unavailable.'}
              </p>
            )}
            {evidence.confirmedKeys.length > 15 && (
              <Pagination
                page={page}
                onChange={setPage}
                hasMore={(page + 1) * 15 < evidence.confirmedKeys.length}
              />
            )}
          </Card>
          <ComparisonResults result={evidence.result} before={evidence.before} after={evidence.after} />
        </>
      )}
    </>
  );
}
