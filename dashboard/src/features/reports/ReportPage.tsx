import { UrlText } from './UrlText';
import { lazy, Suspense, useMemo, useState } from 'react';
import { EvidenceValues } from './EvidencePanel';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import { ApiError, getJsonBlob, requestMessage } from '../../api/client';
import { reportQuery } from '../../api/reports';
import type { AuditReport } from '../../api/reports';
import { Button, Card, ErrorState, Skeleton } from '../../components/ui';
import { useReportView, views } from './views';
import { FindingsTable } from './FindingsTable';
import { AuditSummary } from './AuditSummary';
import { useActionPlan } from './actionPlan';
import { Download, FileText, Globe, ListChecks, ListFilter, Network, Workflow } from 'lucide-react';
import './audit.css';
import { coverageSnapshot, ReportCoverage } from './ReportCoverage';

const icons = {
  Findings: ListFilter,
  'Action Plan': ListChecks,
  'URL Explorer': Globe,
  Sitemaps: Workflow,
  Architecture: Network,
  'Professional Report': FileText,
  Exports: Download,
};

function timestamp(value: string) {
  const date = new Date(value);
  return Number.isNaN(date.valueOf())
    ? value
    : date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
}

const ActionPlanPage = lazy(() => import('./ActionPlanPage'));
const ProfessionalReport = lazy(() => import('./ProfessionalReport'));
const ExportPanel = lazy(() => import('../exports/ExportPanel'));
const Analysis = lazy(() => import('./Analysis'));

export function ReportPage() {
  const { jobId } = useParams();
  return jobId ? <Report key={jobId} id={jobId} /> : null;
}

function Report({ id }: { id: string }) {
  const { view, inspectUrl, switchView } = useReportView();
  const [details, setDetails] = useState({ client: '', website: '' });
  const options = reportQuery(id);
  const query = useQuery(options);
  const plan = useActionPlan(id, query.isSuccess && view === 'Findings');
  const current = query.data?.report;
  const snapshot = useMemo(
    () => current && coverageSnapshot(current.coverage, current.configuration?.maxPages),
    [current],
  );
  const cache = useQueryClient();
  const download = useMutation({
    mutationFn: () => getJsonBlob(`/jobs/${encodeURIComponent(id)}/report`),
    onSuccess: (blob) => {
      const url = URL.createObjectURL(blob);
      const link = document.createElement('a');
      link.href = url;
      link.download = `audit-${id}.json`;
      link.click();
      window.setTimeout(() => URL.revokeObjectURL(url), 1000);
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 404) {
        void cache.invalidateQueries({ queryKey: options.queryKey });
      }
    },
  });

  if (query.isPending)
    return (
      <Card>
        <Skeleton label="Loading audit report" />
      </Card>
    );
  if (query.isError) {
    const error = query.error;
    return (
      <Card className="report-section">
        {error instanceof ApiError && (error.status === 404 || error.status === 409) ? (
          <p role="status">
            {error.status === 404
              ? 'This audit expired or was deleted.'
              : 'This crawl has no completed audit report.'}
          </p>
        ) : (
          <ErrorState
            message={requestMessage(error)}
            busy={query.isFetching}
            retry={() => void query.refetch()}
          />
        )}
        <Link className="text-link" to="/crawls">
          Back to crawl jobs
        </Link>
      </Card>
    );
  }

  const { report } = query.data;

  const { fetched, attempted, pageLimitReached } = snapshot!;
  const limits = [
    pageLimitReached && 'Page limit reached',
    report.coverage.discoveryTruncated && 'Discovery truncated',
    report.coverage.queueTruncated && 'Pending queue truncated',
    report.coverage.robotsError && 'Robots.txt check failed',
  ].filter(Boolean);
  return (
    <>
      <div className="page-actions">
        <Button variant="primary" disabled={download.isPending} onClick={() => download.mutate()}>
          {download.isPending ? 'Preparing download…' : 'Download JSON report'}
        </Button>
      </div>
      <Card className="report-section audit-identity">
        <div className="report-heading">
          <div>
            <h2 className="data-value">
              <UrlText value={report.startUrl} />
            </h2>
            <p className="muted">
              Audit schema v{report.schemaVersion}
              {report.finishedAt && (
                <>
                  {' '}
                  · Finished <time dateTime={report.finishedAt}>{timestamp(report.finishedAt)}</time>
                </>
              )}
            </p>
          </div>
        </div>
        {download.isError && (
          <p className="field-error" role="alert">
            Download failed. {requestMessage(download.error, 'report')}
          </p>
        )}
        <div className="coverage-preview">
          <p>
            <strong>
              {fetched} fetched of {report.coverage.discoveredUrls} discovered
            </strong>
            {attempted > fetched && <span className="muted"> · {attempted - fetched} fetch failures</span>}
          </p>
          {limits.length > 0 && <p className="coverage-limit">{limits.join(' · ')}</p>}
        </div>
        <CrawlConfiguration report={report} />
        {(report.sitemap?.incomplete || report.sitemap?.discoveryIncomplete) && (
          <p className="coverage-limit">
            Sitemap{' '}
            {report.sitemap.discoveryIncomplete
              ? 'discovery was truncated or failed'
              : 'coverage is incomplete'}
            . Check document details.
          </p>
        )}
        {(report.architecture?.truncated || report.architecture?.incomplete) && (
          <p className="coverage-limit">
            Graph {report.architecture.truncated ? 'truncated by observation limits' : 'coverage incomplete'}.
            Missing links and orphan assessments may be inconclusive.
          </p>
        )}
        {fetched < report.coverage.discoveredUrls && (
          <p className="coverage-limit">
            Some discovered URLs were not fetched. Findings reflect observed evidence only.
          </p>
        )}
      </Card>
      {!fetched && (
        <p className="coverage-limit" role="status">
          No pages were fetched. Missing findings cannot confirm that the site passed. Check crawl coverage
          and access before retrying.
        </p>
      )}
      <nav className="history-actions audit-tabs" aria-label="Audit views">
        {views.map((name) => {
          const Icon = icons[name];
          return (
            <Button key={name} aria-pressed={view === name} onClick={() => switchView(name)}>
              <Icon aria-hidden="true" />
              {name}
            </Button>
          );
        })}
      </nav>
      {view !== 'Findings' ? (
        <Suspense fallback={<Skeleton label={'Loading ' + view} />}>
          {view === 'Exports' ? (
            <ExportPanel id={id} report={report} details={details} update={setDetails} />
          ) : view === 'Professional Report' ? (
            <ProfessionalReport id={id} report={report} details={details} update={setDetails} />
          ) : view === 'Action Plan' ? (
            <ActionPlanPage id={id} report={report} explore={(url) => switchView('URL Explorer', url)} />
          ) : (
            <Analysis report={report} id={id} view={view} inspectUrl={inspectUrl} />
          )}
        </Suspense>
      ) : (
        <>
          <AuditSummary
            report={report}
            fetched={fetched}
            issues={plan.data?.issues}
            pending={plan.isPending}
            retry={() => void plan.refetch()}
          />
          <FindingsTable report={report} issues={plan.data?.issues} />
          <ReportCoverage coverage={report.coverage} snapshot={snapshot!} />
        </>
      )}
    </>
  );
}

function CrawlConfiguration({ report }: { report: AuditReport }) {
  const config = report.configuration;
  return (
    <details className="report-configuration">
      <summary>Crawl configuration</summary>
      <dl className="report-counts">
        <div>
          <dt className="muted">Started</dt>
          <dd>{report.startedAt ? <time dateTime={report.startedAt}>{report.startedAt}</time> : '—'}</dd>
        </div>
        <div>
          <dt className="muted">Finished</dt>
          <dd>{report.finishedAt ? <time dateTime={report.finishedAt}>{report.finishedAt}</time> : '—'}</dd>
        </div>
        {config && (
          <>
            <div>
              <dt className="muted">Maximum pages</dt>
              <dd>{config.maxPages}</dd>
            </div>
            <div>
              <dt className="muted">Discovery limit</dt>
              <dd>{config.maxDiscoveredUrls}</dd>
            </div>
            <div>
              <dt className="muted">Pending URL limit</dt>
              <dd>{config.maxPendingUrls}</dd>
            </div>
            <div>
              <dt className="muted">Request delay</dt>
              <dd>{config.delayMillis} ms</dd>
            </div>
          </>
        )}
      </dl>
      {config?.scope && <EvidenceValues values={config.scope} />}
      {!config && <p className="muted">This report did not record crawl limits.</p>}
    </details>
  );
}
