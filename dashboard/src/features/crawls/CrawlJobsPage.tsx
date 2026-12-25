import { UrlText } from '../reports/UrlText';
import { requestMessage } from '../../api/client';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { jobsQuery } from '../../api/jobs';
import type { CrawlJob } from '../../api/jobs';
import { Badge, Card, EmptyState, ErrorState, Skeleton, StartAudit, Table } from '../../components/ui';

export function JobBadge({ state }: { state: CrawlJob['state'] }) {
  return <Badge kind="job" value={state.toLowerCase() as Lowercase<CrawlJob['state']>} />;
}

const dateFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'medium', timeStyle: 'short' });

export function JobTime({ value }: { value: string | null }) {
  if (!value) return <span className="muted">—</span>;
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? (
    <span>Unknown</span>
  ) : (
    <time dateTime={value}>{dateFormat.format(date)}</time>
  );
}

export function CrawlJobsPage() {
  const query = useQuery(jobsQuery);
  if (query.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  const jobs = [...(query.data ?? [])].sort((a, b) => b.submittedAt.localeCompare(a.submittedAt));
  return (
    <Card>
      {query.isError && (
        <ErrorState
          message={requestMessage(query.error)}
          busy={query.isFetching}
          retry={() => void query.refetch()}
        />
      )}
      {!query.isError && jobs.length === 0 && (
        <EmptyState title="No crawl jobs yet">
          <StartAudit />
        </EmptyState>
      )}
      {jobs.length > 0 && (
        <Table label="Crawl jobs">
          <thead>
            <tr>
              <th scope="col">Website</th>
              <th scope="col">Status</th>
              <th scope="col">Submitted</th>
              <th scope="col">Started</th>
              <th scope="col">Finished</th>
            </tr>
          </thead>
          <tbody>
            {jobs.map((job) => (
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
                  <JobTime value={job.startedAt} />
                </td>
                <td>
                  <JobTime value={job.finishedAt} />
                </td>
              </tr>
            ))}
          </tbody>
        </Table>
      )}
    </Card>
  );
}
