import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useParams } from 'react-router-dom';
import { cancelCrawl, isActive, jobQuery, jobsQuery } from '../../api/jobs';
import { Button, Card, ErrorState, MetricCard, Modal, Skeleton } from '../../components/ui';
import { JobBadge, JobTime } from './CrawlJobsPage';

export function CrawlJobPage() {
  const { jobId } = useParams();
  return jobId ? <JobDetails key={jobId} id={jobId} /> : null;
}

function JobDetails({ id }: { id: string }) {
  const options = jobQuery(id);
  const query = useQuery(options);
  const cache = useQueryClient();
  const [confirm, setConfirm] = useState(false);
  const [stillActive, setStillActive] = useState(false);
  const cancel = useMutation({
    mutationFn: () => cancelCrawl(id),
    onSuccess: async job => {
      await cache.cancelQueries({ queryKey: options.queryKey });
      cache.setQueryData(options.queryKey, job);
      if (isActive(job)) void cache.invalidateQueries({ queryKey: options.queryKey });
      void cache.invalidateQueries({ queryKey: jobsQuery.queryKey });
      setStillActive(isActive(job));
      setConfirm(false);
    },
  });
  const job = query.data;
  if (query.isPending) return <Card><Skeleton /></Card>;
  const error = query.isError
    ? <ErrorState message={query.error.message} busy={query.isFetching} retry={() => void query.refetch()} /> : null;
  if (!job) return <Card>{error}</Card>;

  const active = isActive(job);
  const href = `/reports/${encodeURIComponent(id)}`;
  return <>
    <Card className="job-summary">
      {error}
      <header className="job-heading">
        <div><h2 className="data-value">{job.destination}</h2><p className="muted data-value">Job {job.id}</p></div>
        <JobBadge state={job.state} />
      </header>
      <dl className="job-times">
        <div><dt className="muted">Submitted</dt><dd><JobTime value={job.submittedAt} /></dd></div>
        <div><dt className="muted">Started</dt><dd><JobTime value={job.startedAt} /></dd></div>
        <div><dt className="muted">Finished</dt><dd><JobTime value={job.finishedAt} /></dd></div>
      </dl>
      {job.reason && <p role="status">{job.reason}</p>}
      {active && stillActive && <p role="status">The crawl is still active. Waiting for its final state.</p>}
      {active && !query.isError && <Button onClick={() => { cancel.reset(); setConfirm(true); }}>Cancel crawl</Button>}
      {job.state === 'COMPLETED' && <Link className="button button-primary" to={href}>Open audit report</Link>}
    </Card>
    <section className="crawl-metrics" aria-label="Crawl progress">
      <MetricCard label="Pages attempted" value={<>{job.progress.attemptedPages}
        {job.maxPages && <small className="crawl-limit"> · limit {job.maxPages}</small>}</>} />
      <MetricCard label="Discovered URLs" value={job.progress.discoveredUrls} />
      <MetricCard label="Pending URLs" value={job.progress.pendingUrls} />
      <MetricCard label="Robots.txt skips" value={job.progress.robotsSkipped} />
    </section>
    <Modal open={confirm} onClose={() => setConfirm(false)} title="Cancel crawl" busy={cancel.isPending}>
      <p className="muted">{active ? 'Request cancellation for this crawl?' : 'This crawl has already ended.'}</p>
      {cancel.isError && <p role="alert" className="field-error">{cancel.error.message}</p>}
      <div className="dialog-actions">
        <Button disabled={cancel.isPending} onClick={() => setConfirm(false)}>Close</Button>
        {active && <Button variant="primary" disabled={cancel.isPending}
          onClick={() => cancel.mutate()}>{cancel.isPending ? 'Cancelling…' : 'Confirm cancellation'}</Button>}
      </div>
    </Modal>
  </>;
}

export function ReportRoute() {
  const { jobId } = useParams();
  const query = useQuery({ ...jobQuery(jobId ?? ''), enabled: !!jobId });
  if (query.isPending) return <Card><Skeleton /></Card>;
  if (query.isError) return <Card><ErrorState message={query.error.message} busy={query.isFetching} retry={() => void query.refetch()} /></Card>;
  const job = query.data;
  return <Card className="job-summary">
    <h2 className="data-value">{job.destination}</h2>
    <JobBadge state={job.state} />
    {job.state === 'COMPLETED' ? <>
      <p className="muted">The JSON report is ready. Findings and evidence will be displayed here in the audit investigation phase.</p>
      <a className="button button-primary" download={`audit-${job.id}.json`}
        href={`/api/v1/jobs/${encodeURIComponent(job.id)}/report`}>Download JSON report</a>
    </> : <p>{job.reason ?? 'A report is available only after the crawl completes.'}</p>}
    <Link className="text-link" to={`/crawls/${encodeURIComponent(job.id)}`}>Back to job details</Link>
  </Card>;
}
