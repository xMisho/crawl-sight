import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ApiError, requestMessage } from '../../api/client';
import { websitesQuery } from '../../api/history';
import { isActive, jobsQuery } from '../../api/jobs';
import { isUnverified, reportQuery } from '../../api/reports';
import type { AuditReport } from '../../api/reports';
import { statusQuery } from '../../api/status';
import { Card, EmptyState, ErrorState, MetricCard, Skeleton, Table } from '../../components/ui';
import { JobBadge, JobTime } from '../crawls/CrawlJobsPage';
import { WebsiteCard } from '../history/HistoryPages';
import { categoryLabel } from '../reports/FindingsTable';
import { coverageLabels } from '../reports/ReportCoverage';

export function OverviewPage() {
  const jobs = useQuery(jobsQuery);
  const status = useQuery(statusQuery);
  const persistent = status.data?.capabilities?.historicalAudits === true;
  const sites = useQuery({ ...websitesQuery(0, 3), enabled: persistent });
  const { recent, active, latest } = useMemo(() => {
    const ordered = [...(jobs.data ?? [])].sort((a, b) => b.submittedAt.localeCompare(a.submittedAt));
    return {
      recent: ordered.slice(0, 5),
      active: ordered.filter(isActive).length,
      latest: ordered.filter(job => job.state === 'COMPLETED')
        .sort((a, b) => (b.finishedAt ?? b.submittedAt).localeCompare(a.finishedAt ?? a.submittedAt))[0],
    };
  }, [jobs.data]);

  return <>
    {jobs.isPending ? <Card><Skeleton /></Card> : jobs.isError
      ? <ErrorState message={requestMessage(jobs.error)} busy={jobs.isFetching} retry={() => void jobs.refetch()} />
      : <>
        <div className="crawl-metrics">
          <MetricCard label="Queued or running" value={active} />
          <MetricCard label={persistent ? 'Jobs in current listing' : 'Jobs retained in memory'} value={jobs.data.length} />
        </div>
        <Card className="report-section">
          <div className="report-heading"><h2>Recent crawl activity</h2><Link className="text-link" to="/crawls">View crawl jobs</Link></div>
          {recent.length ? <Table label="Recent crawl activity">
            <thead><tr><th scope="col">Website</th><th scope="col">Status</th><th scope="col">Submitted</th><th scope="col">Report</th></tr></thead>
            <tbody>{recent.map(job => <tr key={job.id}>
              <td><Link className="crawl-link data-value" to={`/crawls/${encodeURIComponent(job.id)}`}>{job.destination}</Link></td>
              <td><JobBadge state={job.state} /></td><td><JobTime value={job.submittedAt} /></td>
              <td>{job.state === 'COMPLETED' && <Link className="text-link" to={`/reports/${encodeURIComponent(job.id)}`}>Open report</Link>}</td>
            </tr>)}</tbody>
          </Table> : <EmptyState title="No crawl activity yet">Use New crawl to audit a website.</EmptyState>}
        </Card>
        {latest && <LatestAudit key={latest.id} id={latest.id} />}
      </>}
    {persistent && <section className="report-section">
      <div className="report-heading"><h2>Saved websites</h2><Link className="text-link" to="/websites">View all websites</Link></div>
      {sites.isPending ? <Card><Skeleton /></Card> : sites.isError
        ? <ErrorState message={requestMessage(sites.error)} busy={sites.isFetching} retry={() => void sites.refetch()} />
        : sites.data.items.length ? <div className="website-grid">{sites.data.items.map(site => <WebsiteCard key={site.id} site={site} />)}</div>
          : <Card><EmptyState title="No saved websites yet">Completed audits will appear here.</EmptyState></Card>}
    </section>}
    {status.data?.capabilities?.storageMode === 'memory' && <p className="muted">Temporary mode keeps recent jobs and reports in memory. Saved website history requires PostgreSQL.</p>}
  </>;
}

function LatestAudit({ id }: { id: string }) {
  const query = useQuery(reportQuery(id));
  if (query.isPending) return <Card><Skeleton /></Card>;
  if (query.isError) return query.error instanceof ApiError && [404, 409].includes(query.error.status)
    ? <Card><EmptyState title="Latest report unavailable">{requestMessage(query.error, 'report')}</EmptyState></Card>
    : <ErrorState message={requestMessage(query.error)} busy={query.isFetching} retry={() => void query.refetch()} />;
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

  return <Card className="report-section">
    <div className="report-heading">
      <div><h2>Latest completed audit</h2><p className="muted data-value">{report.startUrl}</p><JobTime value={report.finishedAt ?? null} /></div>
      <Link className="text-link" to={`/reports/${encodeURIComponent(id)}`}>Inspect findings</Link>
    </div>
    <p><strong>{counts.coverage.get(coverageLabels.FETCHED) ?? 0} fetched of {report.coverage.discoveredUrls} discovered</strong>
      {report.configuration && <> · Page limit {report.configuration.maxPages}</>}</p>
    {(report.coverage.discoveryTruncated || report.coverage.queueTruncated) && <p className="coverage-limit">Crawl discovery was truncated.</p>}
    <div className="crawl-metrics">
      <MetricCard label="Confirmed findings" value={report.findings.length - counts.unverified} />
      <MetricCard label="Unverified checks" value={counts.unverified} />
    </div>
    <div className="report-distributions">
      <Distribution title="Finding severity" counts={counts.severity} />
      <Distribution title="Finding categories" counts={counts.category} />
      <Distribution title="Crawl coverage" counts={counts.coverage} />
    </div>
  </Card>;
}

function Distribution({ title, counts }: { title: string; counts: Map<string, number> }) {
  return <section><h3>{title}</h3>
    {counts.size ? <dl className="report-counts">{[...counts].map(([label, count]) =>
      <div key={label}><dt className="muted">{label}</dt><dd>{count}</dd></div>)}</dl>
      : <p className="muted">No entries recorded.</p>}
  </section>;
}
