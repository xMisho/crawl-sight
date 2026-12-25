import { UrlText } from '../reports/UrlText';
import { JobFailure } from '../crawls/JobFailure';
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { ApiError, requestMessage } from '../../api/client';
import { Link, useParams } from 'react-router-dom';
import { cancelCrawl, isActive, jobQuery, jobsQuery } from '../../api/jobs';
import { Button, Card, ErrorState, MetricCard, Modal, Skeleton, StartAudit } from '../../components/ui';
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
    onSuccess: async (job) => {
      await cache.cancelQueries({ queryKey: options.queryKey });
      cache.setQueryData(options.queryKey, job);
      if (isActive(job)) void cache.invalidateQueries({ queryKey: options.queryKey });
      void cache.invalidateQueries({ queryKey: jobsQuery.queryKey });
      setStillActive(isActive(job));
      setConfirm(false);
    },
  });
  const job = query.data;
  if (query.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  const error = query.isError ? (
    <ErrorState
      message={requestMessage(query.error)}
      busy={query.isFetching}
      retry={() => void query.refetch()}
    />
  ) : null;
  if (query.error instanceof ApiError && query.error.status === 404) {
    return (
      <Card>
        <p role="status">This crawl job expired or was deleted.</p>
        <Link className="text-link" to="/crawls">
          Back to crawl jobs
        </Link>
      </Card>
    );
  }
  if (!job) return <Card>{error}</Card>;

  const active = isActive(job);
  const href = `/reports/${encodeURIComponent(id)}`;
  return (
    <>
      <Card className="job-summary">
        {error}
        <header className="job-heading">
          <div>
            <h2 className="data-value">
              <UrlText value={job.destination} />
            </h2>
            <p className="muted data-value">Job {job.id}</p>
          </div>
          <span role="status">
            <JobBadge state={job.state} />
          </span>
        </header>
        <dl className="job-times">
          <div>
            <dt className="muted">Submitted</dt>
            <dd>
              <JobTime value={job.submittedAt} />
            </dd>
          </div>
          <div>
            <dt className="muted">Started</dt>
            <dd>
              <JobTime value={job.startedAt} />
            </dd>
          </div>
          <div>
            <dt className="muted">Finished</dt>
            <dd>
              <JobTime value={job.finishedAt} />
            </dd>
          </div>
        </dl>
        <JobFailure {...job} />
        {(job.state === 'FAILED' || job.state === 'TIMED_OUT') && (
          <div className="job-recovery">
            <p>
              {job.state === 'TIMED_OUT'
                ? 'The crawl ran out of time. Try fewer pages or narrow the crawl scope.'
                : 'Check the starting URL and crawl settings before trying again.'}
            </p>
            <StartAudit guidance={false} />
          </div>
        )}
        {active && stillActive && (
          <p role="status">The crawl is still active. Waiting for its final state.</p>
        )}
        {active && !query.isError && (
          <Button
            onClick={() => {
              cancel.reset();
              setConfirm(true);
            }}
          >
            Cancel crawl
          </Button>
        )}
        {job.state === 'COMPLETED' && (
          <Link className="button button-primary" to={href}>
            Open audit report
          </Link>
        )}
      </Card>
      <section className="crawl-metrics" aria-label="Crawl progress">
        <MetricCard
          label="Pages attempted"
          value={
            <>
              {job.progress.attemptedPages}
              {job.maxPages && <small className="crawl-limit"> · limit {job.maxPages}</small>}
            </>
          }
        />
        <MetricCard label="Discovered URLs" value={job.progress.discoveredUrls} />
        <MetricCard label="Pending URLs" value={job.progress.pendingUrls} />
        <MetricCard label="Robots.txt skips" value={job.progress.robotsSkipped} />
      </section>
      <Modal open={confirm} onClose={() => setConfirm(false)} title="Cancel crawl" busy={cancel.isPending}>
        <p className="muted">
          {active ? 'Request cancellation for this crawl?' : 'This crawl has already ended.'}
        </p>
        {cancel.isError && (
          <p role="alert" className="field-error">
            {requestMessage(cancel.error)}
          </p>
        )}
        <div className="dialog-actions">
          <Button disabled={cancel.isPending} onClick={() => setConfirm(false)}>
            Close
          </Button>
          {active && (
            <Button variant="primary" disabled={cancel.isPending} onClick={() => cancel.mutate()}>
              {cancel.isPending ? 'Cancelling…' : 'Confirm cancellation'}
            </Button>
          )}
        </div>
      </Modal>
    </>
  );
}
