import { lazy, Suspense, useState } from 'react';
import { EvidenceValues } from './EvidencePanel';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import { ApiError, getJsonBlob, requestMessage } from '../../api/client';
import { isUnverified, reportQuery } from '../../api/reports';
import type { AuditReport } from '../../api/reports';
import { Button, Card, ErrorState, MetricCard, Skeleton } from '../../components/ui';
import { FindingsTable } from './FindingsTable';
import { categoryLabel } from './guidance';
import { coverageSnapshot, ReportCoverage } from './ReportCoverage';

const ActionPlanPage = lazy(() => import('./ActionPlanPage'));
const ProfessionalReport = lazy(() => import('./ProfessionalReport'));
const ExportPanel = lazy(() => import('../exports/ExportPanel'));
const Analysis = lazy(() => import('./Analysis'));

export function ReportPage() {
  const { jobId } = useParams();
  return jobId ? <Report key={jobId} id={jobId} /> : null;
}

function Report({ id }: { id: string }) {
  const [view, setView] = useState('Findings');
  const [details, setDetails] = useState({ client: '', website: '' });
  const [inspectUrl, setInspectUrl] = useState<string>();
  const options = reportQuery(id);
  const query = useQuery(options);
  const cache = useQueryClient();
  const download = useMutation({
    mutationFn: () => getJsonBlob(`/jobs/${encodeURIComponent(id)}/report`),
    onSuccess: blob => {
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `audit-${id}.json`;
      link.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    },
    onError: error => {
      if (error instanceof ApiError && error.status === 404) {
        void cache.invalidateQueries({ queryKey: options.queryKey });
      }
    },
  });

  if (query.isPending) return <Card><Skeleton /></Card>;
  if (query.isError) {
    const error = query.error;
    return <Card className="report-section">
      {error instanceof ApiError && (error.status === 404 || error.status === 409)
        ? <p role="status">{error.status === 404 ? 'This audit expired or was deleted.' : 'This crawl has no completed audit report.'}</p>
        : <ErrorState message={requestMessage(error)} busy={query.isFetching} retry={() => void query.refetch()} />}
      <Link className="text-link" to="/crawls">Back to crawl jobs</Link>
    </Card>;
  }

  const { report } = query.data;
  const unverified = report.findings.filter(isUnverified).length;
  const { fetched, attempted, pageLimitReached } = coverageSnapshot(report.coverage, report.configuration?.maxPages);
  const limits = [
    pageLimitReached && 'Page limit reached',
    report.coverage.discoveryTruncated && 'Discovery truncated',
    report.coverage.queueTruncated && 'Pending queue truncated',
    report.coverage.robotsError && 'Robots.txt check failed',
  ].filter(Boolean);
  return <>
    <Card className="report-section">
      <div className="report-heading">
        <div><h2 className="data-value">{report.startUrl}</h2><p className="muted">Audit schema v{report.schemaVersion}</p></div>
        <Button variant="primary" disabled={download.isPending} onClick={() => download.mutate()}>
          {download.isPending ? 'Preparing download…' : 'Download JSON report'}
        </Button>
      </div>
      {download.isError && <p className="field-error" role="alert">Download failed. {requestMessage(download.error, 'report')}</p>}
      <div className="coverage-preview">
        <p><strong>{fetched} fetched of {report.coverage.discoveredUrls} discovered</strong>
          {attempted > fetched && <span className="muted"> · {attempted - fetched} fetch failures</span>}
        </p>
        {limits.length > 0 && <p className="coverage-limit">{limits.join(' · ')}</p>}
      </div>
      {report.sitemap?.incomplete && <p className="coverage-limit">Sitemap {report.sitemap.discoveryIncomplete ? 'discovery was truncated or failed' : 'coverage is incomplete'}. Check document details.</p>}
      {(report.architecture?.truncated || report.architecture?.incomplete) && <p className="coverage-limit">
        Graph {report.architecture.truncated ? 'truncated by observation limits' : 'coverage incomplete'}. Missing links and orphan assessments may be inconclusive.</p>}
      <CrawlConfiguration report={report} />
    </Card>
    <nav className="history-actions" aria-label="Audit views">
      {['Findings', 'Action Plan', 'URL Explorer', 'Sitemaps', 'Architecture', 'Professional Report', 'Exports'].map(name =>
        <Button key={name} aria-pressed={view === name} onClick={() => { setInspectUrl(undefined); setView(name); }}>{name}</Button>)}
    </nav>
    {view !== 'Findings' ? <Suspense fallback={<Skeleton />}>
      {view === 'Exports' ? <ExportPanel id={id} report={report} details={details} update={setDetails} />
        : view === 'Professional Report' ? <ProfessionalReport id={id} report={report} details={details} update={setDetails} />
        : view === 'Action Plan' ? <ActionPlanPage id={id} report={report}
        explore={url => { setInspectUrl(url); setView('URL Explorer'); }} />
        : <Analysis report={report} id={id} view={view} inspectUrl={inspectUrl} />}
    </Suspense> : <>
    <div className="crawl-metrics">
      <MetricCard label="Total findings" value={report.findings.length} />
      <MetricCard label="Confirmed findings" value={report.findings.length - unverified} />
      <MetricCard label="Unverified checks" value={unverified} />
    </div>
    <Card className="report-distributions report-section">
      <Distribution title="Findings by severity" entries={['HIGH', 'MEDIUM', 'LOW', 'INFO', 'UNKNOWN']
        .map<[string, number]>(value => [value, report.findings.filter(finding => (finding.severity ?? 'UNKNOWN') === value).length])
        .filter(([value, count]) => value !== 'UNKNOWN' || count !== 0)} />
      <Distribution title="Findings by category" entries={Object.entries(report.findings.reduce<Record<string, number>>((counts, finding) => {
        const category = categoryLabel(finding.category ?? 'UNKNOWN');
        counts[category] = (counts[category] ?? 0) + 1;
        return counts;
      }, {})).sort(([a], [b]) => a.localeCompare(b))} />
    </Card>
    <FindingsTable report={report} />
    <ReportCoverage coverage={report.coverage} maxPages={report.configuration?.maxPages} />
    </>}
  </>;
}

function Distribution({ title, entries }: { title: string; entries: [string, number][] }) {
  return <div><h2>{title}</h2><dl className="report-counts">
    {entries.map(([label, value]) => <div key={label}><dt className="muted">{label}</dt><dd>{value}</dd></div>)}
  </dl>{entries.length === 0 && <p className="muted">No categories recorded.</p>}</div>;
}

function CrawlConfiguration({ report }: { report: AuditReport }) {
  const config = report.configuration;
  return <details className="report-configuration">
    <summary>Crawl configuration</summary>
    <dl className="report-counts">
      <div><dt className="muted">Started</dt><dd>{report.startedAt ? <time dateTime={report.startedAt}>{report.startedAt}</time> : '—'}</dd></div>
      <div><dt className="muted">Finished</dt><dd>{report.finishedAt ? <time dateTime={report.finishedAt}>{report.finishedAt}</time> : '—'}</dd></div>
      {config && <>
        <div><dt className="muted">Maximum pages</dt><dd>{config.maxPages}</dd></div>
        <div><dt className="muted">Discovery limit</dt><dd>{config.maxDiscoveredUrls}</dd></div>
        <div><dt className="muted">Pending URL limit</dt><dd>{config.maxPendingUrls}</dd></div>
        <div><dt className="muted">Request delay</dt><dd>{config.delayMillis} ms</dd></div>
      </>}
    </dl>
    {config?.scope && <EvidenceValues values={config.scope} />}
    {!config && <p className="muted">This report did not record crawl limits.</p>}
  </details>;
}
