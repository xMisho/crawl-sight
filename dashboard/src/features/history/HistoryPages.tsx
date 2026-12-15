import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams, useSearchParams } from 'react-router-dom';
import { ApiError, requestMessage } from '../../api/client';
import { deleteAudit, summaryQuery, websiteJobsQuery, websitesQuery } from '../../api/history';
import type { AuditSummary, Website } from '../../api/history';
import { jobQuery, jobsQuery } from '../../api/jobs';
import type { CrawlJob } from '../../api/jobs';
import { reportQuery } from '../../api/reports';
import { Button, Card, EmptyState, ErrorState, Modal, Pagination, Skeleton, Table } from '../../components/ui';
import { JobBadge, JobTime } from '../crawls/CrawlJobsPage';
import { categoryLabel } from '../reports/FindingsTable';
import { coverageLabels, readPage } from '../reports/ReportCoverage';
import { AuditTrends } from './AuditTrends';

function useHistoryPage() {
  const [params, setParams] = useSearchParams();
  const page = Math.min(2147483647, readPage(params.get('page')));
  return [page, (nextPage: number) => setParams(current => {
    const next = new URLSearchParams(current);
    if (nextPage) next.set('page', String(nextPage + 1));
    else next.delete('page');
    return next;
  })] as const;
}

export function WebsitesPage({ history = false }: { history?: boolean }) {
  const [page, setPage] = useHistoryPage();
  const query = useQuery(websitesQuery(page));
  if (query.isPending) return <Card><Skeleton /></Card>;
  if (query.isError) return <ErrorState message={requestMessage(query.error)} busy={query.isFetching} retry={() => void query.refetch()} />;
  const { items, hasMore } = query.data;
  return <>
    {history && <p className="muted">Choose a website to browse its crawl history.</p>}
    {items.length ? <div className="website-grid">
      {items.map(site => <WebsiteCard key={site.id} site={site} />)}
    </div> : <Card><EmptyState title={page ? 'This page is empty' : 'No audited websites yet'}>
      {page ? 'Return to the previous page.' : 'Completed audits will appear here.'}
    </EmptyState></Card>}
    {(page > 0 || hasMore) && <Pagination page={page} hasMore={hasMore} onChange={setPage} />}
  </>;
}

export function WebsiteCard({ site }: { site: Website }) {
  const latest = useQuery(summaryQuery('websites', site.id));
  return <Card className="report-section">
    <h2><Link className="crawl-link data-value" to={`/websites/${encodeURIComponent(site.id)}`}>{site.initialOrigin}</Link></h2>
    {latest.isPending ? <Skeleton /> : latest.isError
      ? <p className="muted">Latest audit summary unavailable.</p>
      : <dl className="report-counts">
        <div><dt className="muted">Latest audit</dt><dd><JobTime value={latest.data.finishedAt} /></dd></div>
        <div><dt className="muted">Findings</dt><dd>{latest.data.findings}</dd></div>
        <div><dt className="muted">Fetched URLs</dt><dd>{latest.data.byCoverageState.FETCHED ?? 0}</dd></div>
      </dl>}
    <Link className="text-link" to={`/websites/${encodeURIComponent(site.id)}`}>Browse audit history</Link>
  </Card>;
}

export function WebsiteDetailsPage() {
  const { websiteId } = useParams();
  return websiteId ? <WebsiteDetails key={websiteId} id={websiteId} /> : null;
}

function WebsiteDetails({ id }: { id: string }) {
  const [page, setPage] = useHistoryPage();
  const [selected, setSelected] = useState<CrawlJob>();
  const cache = useQueryClient();
  const latest = useQuery(summaryQuery('websites', id));
  const jobs = useQuery(websiteJobsQuery(id, page));
  const recent = useQuery(websiteJobsQuery(id, 0, 20));
  const removal = useMutation({
    mutationFn: deleteAudit,
    onSuccess: async (_, auditId) => {
      await Promise.all([
        cache.invalidateQueries({ queryKey: ['history'] }),
        cache.invalidateQueries({ queryKey: reportQuery(auditId).queryKey }),
        cache.invalidateQueries({ queryKey: jobQuery(auditId).queryKey }),
        cache.invalidateQueries({ queryKey: jobsQuery.queryKey }),
      ]);
      setSelected(undefined);
    },
  });
  if (latest.error instanceof ApiError && latest.error.status === 404) {
    return <Card><EmptyState title="Website history unavailable">This website has no saved audits.
      <Link className="text-link" to="/websites">Back to websites</Link>
    </EmptyState></Card>;
  }

  return <>
    {latest.isPending ? <Card><Skeleton /></Card> : latest.isError
      ? <ErrorState message={requestMessage(latest.error)} busy={latest.isFetching} retry={() => void latest.refetch()} />
      : <LatestSummary summary={latest.data} />}
    {recent.isPending ? <Card><Skeleton /></Card> : recent.isError
      ? <ErrorState message={requestMessage(recent.error)} busy={recent.isFetching} retry={() => void recent.refetch()} />
      : <AuditTrends jobs={recent.data.items} />}
    <Card className="report-section">
      <h2>Audit history</h2>
      {jobs.isPending ? <Skeleton /> : jobs.isError
        ? <ErrorState message={requestMessage(jobs.error)} busy={jobs.isFetching} retry={() => void jobs.refetch()} />
        : <>
          {jobs.data.items.length > 0 ? <Table label="Website audit history">
            <thead><tr><th scope="col">Crawl</th><th scope="col">Status</th><th scope="col">Submitted</th>
              <th scope="col">Started</th><th scope="col">Finished</th><th scope="col">Actions</th></tr></thead>
            <tbody>{jobs.data.items.map(job => <tr key={job.id}>
              <td><Link className="crawl-link data-value" to={`/crawls/${encodeURIComponent(job.id)}`}>{job.destination}</Link>
                {job.maxPages && <div className="muted">Page limit {job.maxPages}</div>}</td>
              <td><JobBadge state={job.state} /></td>
              <td><JobTime value={job.submittedAt} /></td><td><JobTime value={job.startedAt} /></td><td><JobTime value={job.finishedAt} /></td>
              <td>{job.state === 'COMPLETED' && <div className="history-actions">
                <Link className="crawl-link" to={`/reports/${encodeURIComponent(job.id)}`}>Open report</Link>
                <Link className="crawl-link" to={`/compare?${new URLSearchParams({ afterSite: id, after: job.id, beforeSite: id })}`}>Compare</Link>
                <Button onClick={() => { removal.reset(); setSelected(job); }}>Delete audit</Button>
              </div>}</td>
            </tr>)}</tbody>
          </Table> : <EmptyState title="No jobs on this page">Go back to see earlier results.</EmptyState>}
          {(page > 0 || jobs.data.hasMore) && <Pagination page={page} hasMore={jobs.data.hasMore} onChange={setPage} />}
        </>}
    </Card>
    <Modal open={!!selected} onClose={() => setSelected(undefined)} title="Delete audit" busy={removal.isPending}>
      {selected && <>
        <p>Delete the saved report and crawl record for <code>{selected.destination}</code>, submitted <JobTime value={selected.submittedAt} />?</p>
        <p className="muted data-value">{selected.id}</p>
        <p>This cannot be undone.</p>
        {removal.isError && <p role="alert" className="field-error">{requestMessage(removal.error, 'report')}</p>}
        <div className="dialog-actions">
          <Button disabled={removal.isPending} onClick={() => setSelected(undefined)}>Keep audit</Button>
          <Button disabled={removal.isPending} onClick={() => removal.mutate(selected.id)}>
            {removal.isPending ? 'Deleting…' : 'Confirm deletion'}
          </Button>
        </div>
      </>}
    </Modal>
  </>;
}

function LatestSummary({ summary }: { summary: AuditSummary }) {
  return <Card className="report-section">
    <div className="report-heading"><div>
      <h2 className="data-value">{summary.startUrl ?? 'Latest audit'}</h2>
      <p className="muted">Latest audit · <JobTime value={summary.finishedAt} /></p>
    </div><Link className="button button-primary" to={`/reports/${encodeURIComponent(summary.jobId)}`}>Open latest report</Link></div>
    <p><strong>{summary.findings}</strong> findings</p>
    <div className="report-distributions">
      {([
        ['Severity', summary.bySeverity, (value: string) => value[0] + value.slice(1).toLowerCase()],
        ['Category', summary.byCategory, categoryLabel],
        ['Coverage', summary.byCoverageState, (value: string) => coverageLabels[value as keyof typeof coverageLabels] ?? value],
      ] as const).map(([title, counts, label]) => <section key={title}>
        <h3>{title}</h3>
        <dl className="report-counts">{Object.entries(counts).map(([key, count]) =>
          <div key={key}><dt className="muted">{label(key)}</dt><dd>{count}</dd></div>)}</dl>
      </section>)}
    </div>
  </Card>;
}
