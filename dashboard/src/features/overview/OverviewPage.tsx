import { UrlText } from '../reports/UrlText';
import { Activity, CircleCheck, CircleX, Layers } from 'lucide-react';
import { Breakdown, Stat } from '../../components/ui/Insights';
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ApiError, requestMessage } from '../../api/client';
import { websitesQuery } from '../../api/history';
import { isActive, jobsQuery } from '../../api/jobs';
import { isUnverified, reportQuery } from '../../api/reports';
import type { AuditReport } from '../../api/reports';
import { statusQuery } from '../../api/status';
import { Card, EmptyState, ErrorState, MetricCard, Skeleton, StartAudit, Table } from '../../components/ui';
import { JobBadge, JobTime } from '../crawls/CrawlJobsPage';
import { WebsiteCard } from '../history/WebsiteCard';
import { categoryLabel } from '../reports/guidance';
import { coverageLabels } from '../reports/ReportCoverage';

export function OverviewPage() {
  const jobs = useQuery(jobsQuery);
  const status = useQuery(statusQuery);
  const mode = status.isSuccess ? status.data.capabilities?.storageMode : undefined;
  const persistent = mode === 'postgresql' && status.data?.capabilities?.historicalAudits === true;
  const sites = useQuery({ ...websitesQuery(0, 3), enabled: persistent });
  const { recent, active, completed, failed, latest } = useMemo(() => {
    const ordered = [...(jobs.data ?? [])].sort((a, b) => b.submittedAt.localeCompare(a.submittedAt));
    return {
      recent: ordered.slice(0, 5),
      completed: ordered.filter((job) => job.state === 'COMPLETED').length,
      failed: ordered.filter((job) => job.state === 'FAILED' || job.state === 'TIMED_OUT').length,
      active: ordered.filter(isActive).length,
      latest: ordered
        .filter((job) => job.state === 'COMPLETED')
        .sort((a, b) => (b.finishedAt ?? b.submittedAt).localeCompare(a.finishedAt ?? a.submittedAt))[0],
    };
  }, [jobs.data]);

  return (
    <>
      {jobs.isPending ? (
        <Card>
          <Skeleton />
        </Card>
      ) : jobs.isError ? (
        <ErrorState
          message={requestMessage(jobs.error)}
          busy={jobs.isFetching}
          retry={() => void jobs.refetch()}
        />
      ) : (
        <>
          {recent.length > 0 && (
            <section aria-label="Current crawl listing" className="report-section">
              <div className="report-heading">
                <h2>Crawl activity</h2>
                <span className="muted">
                  {persistent
                    ? 'Current listing · PostgreSQL'
                    : mode === 'memory'
                      ? 'Current session · Temporary storage'
                      : 'Current listing'}
                </span>
              </div>
              <div className="insight-stats">
                <Stat
                  icon={Layers}
                  tone="accent"
                  label={mode === 'memory' ? 'Jobs retained in memory' : 'Jobs in current listing'}
                  value={jobs.data.length}
                />
                <Stat icon={Activity} tone="info" label="Queued or running" value={active} />
                <Stat icon={CircleCheck} tone="success" label="Completed" value={completed} />
                <Stat icon={CircleX} tone="danger" label="Failed or timed out" value={failed} />
              </div>
            </section>
          )}
          <Card className="report-section">
            <div className="report-heading">
              <h2>Recent crawl activity</h2>
              {recent.length > 0 && (
                <Link className="text-link" to="/crawls">
                  View crawl jobs
                </Link>
              )}
            </div>
            {recent.length ? (
              <Table label="Recent crawl activity">
                <thead>
                  <tr>
                    <th scope="col">Website</th>
                    <th scope="col">Status</th>
                    <th scope="col">Submitted</th>
                    <th scope="col">Report</th>
                  </tr>
                </thead>
                <tbody>
                  {recent.map((job) => (
                    <tr key={job.id}>
                      <td>
                        <Link className="crawl-link data-value" to={`/crawls/${encodeURIComponent(job.id)}`}>
                          <UrlText value={job.destination} />
                        </Link>
                      </td>
                      <td>
                        <JobBadge state={job.state} />
                      </td>
                      <td>
                        <JobTime value={job.submittedAt} />
                      </td>
                      <td>
                        {job.state === 'COMPLETED' && (
                          <Link className="text-link" to={`/reports/${encodeURIComponent(job.id)}`}>
                            Open report
                          </Link>
                        )}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            ) : (
              <EmptyState title="No crawl activity yet">
                <StartAudit />
              </EmptyState>
            )}
          </Card>
          {latest && <LatestAudit key={latest.id} id={latest.id} />}
        </>
      )}
      {persistent && jobs.data?.length === 0 && (
        <p className="storage-note">
          <strong>PostgreSQL connected.</strong> Completed audits are saved for comparison. Use Schedules to
          repeat an audit automatically.
        </p>
      )}
      {persistent && (
        <section className="report-section">
          <div className="report-heading">
            <h2>Saved websites</h2>
            <Link className="text-link" to="/websites">
              View all websites
            </Link>
          </div>
          {sites.isPending ? (
            <Card>
              <Skeleton />
            </Card>
          ) : sites.isError ? (
            <ErrorState
              message={requestMessage(sites.error)}
              busy={sites.isFetching}
              retry={() => void sites.refetch()}
            />
          ) : sites.data.items.length ? (
            <div className="website-grid">
              {sites.data.items.map((site) => (
                <WebsiteCard key={site.id} site={site} />
              ))}
            </div>
          ) : (
            <Card>
              <EmptyState title="No saved websites yet">Completed audits will appear here.</EmptyState>
            </Card>
          )}
        </section>
      )}
      {mode === 'memory' && (
        <p className="storage-note">
          <strong>Temporary mode</strong> ·{' '}
          {jobs.data?.length === 0
            ? 'Jobs retained in memory are cleared on restart.'
            : 'Restarting clears recent jobs.'}{' '}
          Export reports first. Saved website history requires PostgreSQL.{' '}
          <Link className="text-link" to="/status">
            Check connection
          </Link>
        </p>
      )}
    </>
  );
}

function LatestAudit({ id }: { id: string }) {
  const query = useQuery(reportQuery(id));
  if (query.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  if (query.isError)
    return query.error instanceof ApiError && [404, 409].includes(query.error.status) ? (
      <Card>
        <EmptyState title="Latest report unavailable">{requestMessage(query.error, 'report')}</EmptyState>
      </Card>
    ) : (
      <ErrorState
        message={requestMessage(query.error)}
        busy={query.isFetching}
        retry={() => void query.refetch()}
      />
    );
  return <AuditSnapshot id={id} report={query.data.report} />;
}

function AuditSnapshot({ id, report }: { id: string; report: AuditReport }) {
  const counts = useMemo(() => {
    const severity = new Map<string, number>();
    const category = new Map<string, number>();
    const coverage = new Map<string, number>();
    let unverified = 0;
    for (const finding of report.findings) {
      const level = finding.severity ?? 'UNKNOWN';
      const group = categoryLabel(finding.category ?? 'UNKNOWN');
      severity.set(level, (severity.get(level) ?? 0) + 1);
      category.set(group, (category.get(group) ?? 0) + 1);
      if (isUnverified(finding)) unverified++;
    }
    for (const url of report.coverage.urls) {
      const state = coverageLabels[url.state];
      coverage.set(state, (coverage.get(state) ?? 0) + 1);
    }
    return { severity, category, coverage, unverified };
  }, [report]);

  return (
    <Card className="report-section">
      <div className="report-heading">
        <div>
          <h2>Latest completed audit</h2>
          <p className="muted data-value">
            <UrlText value={report.startUrl} />
          </p>
          <JobTime value={report.finishedAt ?? null} />
        </div>
        <Link className="text-link" to={`/reports/${encodeURIComponent(id)}`}>
          Inspect findings
        </Link>
      </div>
      <p>
        <strong>
          {counts.coverage.get(coverageLabels.FETCHED) ?? 0} fetched of {report.coverage.discoveredUrls}{' '}
          discovered
        </strong>
        {report.configuration && <> · Page limit {report.configuration.maxPages}</>}
      </p>
      {(report.coverage.discoveryTruncated || report.coverage.queueTruncated) && (
        <p className="coverage-limit">Crawl discovery was truncated.</p>
      )}
      {!report.findings.length && !counts.coverage.get(coverageLabels.FETCHED) ? (
        <p className="coverage-limit">No pages fetched. Page checks are unavailable.</p>
      ) : (
        <div className="crawl-metrics">
          <MetricCard label="Confirmed findings" value={report.findings.length - counts.unverified} />
          <MetricCard label="Unverified checks" value={counts.unverified} />
        </div>
      )}
      <div className="report-distributions insight-distributions">
        <Breakdown title="Finding severity" entries={[...counts.severity]} />
        <Breakdown title="Finding categories" entries={[...counts.category]} />
        <Breakdown title="Crawl coverage" entries={[...counts.coverage]} />
      </div>
    </Card>
  );
}
