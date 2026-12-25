import { UrlText } from '../reports/UrlText';
import { JobFailure } from '../crawls/JobFailure';
import { useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ApiError, requestMessage } from '../../api/client';
import { jobQuery } from '../../api/jobs';
import {
  markAllRead,
  markRead,
  notificationsQuery,
  notificationTypes,
  regressionQuery,
  severities,
  unreadQuery,
} from '../../api/monitoring';
import type { Notification } from '../../api/monitoring';
import { scheduleQuery } from '../../api/schedules';
import { Badge, Button, Card, EmptyState, ErrorState, Pagination, Skeleton } from '../../components/ui';
import { JobTime } from '../crawls/CrawlJobsPage';
import { ruleLabel } from '../reports/guidance';

const labels: Record<Notification['type'], string> = {
  CONFIRMED_REGRESSION: 'Confirmed regression',
  JOB_FAILED: 'Scheduled crawl failed',
  JOB_TIMED_OUT: 'Scheduled crawl timed out',
  DESTINATION_REJECTED: 'Destination rejected',
  ADMISSION_BLOCKED: 'Scheduled crawl blocked',
};

export function NotificationsPage() {
  const [page, setPage] = useState(0);
  const [unread, setUnread] = useState('');
  const [type, setType] = useState('');
  const [severity, setSeverity] = useState('');
  const params = new URLSearchParams({ page: String(page), size: '10' });
  if (unread) params.set('unread', unread);
  if (type) params.set('type', type);
  if (severity) params.set('severity', severity);
  const query = useQuery(notificationsQuery(params));
  const count = useQuery(unreadQuery);
  const cache = useQueryClient();
  const read = useMutation({
    mutationFn: async (id: string | null) => {
      if (id === null) await markAllRead();
      else await markRead(id);
    },
    onSuccess: () => cache.invalidateQueries({ queryKey: ['notifications'] }),
  });
  return (
    <>
      <Card className="report-section inbox-controls">
        <div className="report-heading">
          <p className="inbox-count">
            {count.isSuccess ? `${count.data.unreadCount} unread` : 'Notifications'}
          </p>
          <Button
            disabled={read.isPending || count.data?.unreadCount === 0}
            onClick={() => read.mutate(null)}
          >
            Mark all as read
          </Button>
        </div>
        <div className="report-filters">
          <label className="field">
            Read state
            <select
              className="input"
              value={unread}
              onChange={(event) => {
                setUnread(event.target.value);
                setPage(0);
              }}
            >
              <option value="">All</option>
              <option value="true">Unread</option>
              <option value="false">Read</option>
            </select>
          </label>
          <label className="field">
            Type
            <select
              className="input"
              value={type}
              onChange={(event) => {
                setType(event.target.value);
                setPage(0);
              }}
            >
              <option value="">All types</option>
              {notificationTypes.map((value) => (
                <option key={value} value={value}>
                  {labels[value]}
                </option>
              ))}
            </select>
          </label>
          <label className="field">
            Severity
            <select
              className="input"
              value={severity}
              onChange={(event) => {
                setSeverity(event.target.value);
                setPage(0);
              }}
            >
              <option value="">All severities</option>
              {severities.map((value) => (
                <option key={value} value={value}>
                  {value}
                </option>
              ))}
            </select>
          </label>
        </div>
        {read.isError && (
          <p className="field-error" role="alert">
            {requestMessage(read.error)}
          </p>
        )}
      </Card>
      {query.isPending ? (
        <Card>
          <Skeleton />
        </Card>
      ) : query.isError ? (
        <ErrorState
          message={requestMessage(query.error)}
          busy={query.isFetching}
          retry={() => void query.refetch()}
        />
      ) : (
        <>
          {query.data.items.length ? (
            query.data.items.map((item) => (
              <NotificationCard
                key={item.id}
                item={item}
                reading={read.isPending}
                mark={() => read.mutate(item.id)}
              />
            ))
          ) : (
            <Card>
              <EmptyState title="No matching notifications">
                Notifications appear here when monitoring detects an issue. Check the filters or{' '}
                <Link className="text-link" to="/monitoring">
                  Review monitoring activity
                </Link>
              </EmptyState>
            </Card>
          )}
          {(page > 0 || query.data.hasMore) && (
            <Pagination page={page} hasMore={query.data.hasMore} onChange={setPage} />
          )}
        </>
      )}
    </>
  );
}

function NotificationCard({
  item,
  mark,
  reading,
}: {
  item: Notification;
  mark: () => void;
  reading: boolean;
}) {
  const [open, setOpen] = useState(false);
  return (
    <Card className="report-section inbox-item" data-unread={!item.readAt}>
      <div className="report-heading">
        <div>
          <h2>{labels[item.type]}</h2>
          <JobTime value={item.createdAt} />
        </div>
        <div className="history-actions">
          <Badge kind="severity" value={item.severity.toLowerCase() as Lowercase<Notification['severity']>} />
          {!item.readAt ? (
            <Button disabled={reading} onClick={mark}>
              Mark as read
            </Button>
          ) : (
            <span className="muted">Read</span>
          )}
        </div>
      </div>
      {item.details.destination && (
        <code>
          <UrlText value={item.details.destination} />
        </code>
      )}
      <JobFailure {...item.details} />
      {!!item.details.findings?.length && (
        <ul className="comparison-warning-list">
          {item.details.findings.map((finding) => (
            <li key={JSON.stringify(finding.key)}>
              {ruleLabel(finding.key.rule)} ·{' '}
              <code>
                <UrlText value={finding.key.source} />
              </code>
              {finding.key.target && (
                <>
                  {' '}
                  →{' '}
                  <code>
                    <UrlText value={finding.key.target} />
                  </code>
                </>
              )}
            </li>
          ))}
        </ul>
      )}
      <details onToggle={(event) => setOpen(event.currentTarget.open)}>
        <summary>Related records</summary>
        {open && <RelatedRecords item={item} />}
      </details>
    </Card>
  );
}

function RelatedRecords({ item }: { item: Notification }) {
  const schedule = useQuery({ ...scheduleQuery(item.scheduleId), refetchInterval: false });
  const evidence = useQuery({
    ...regressionQuery(item.jobId ?? ''),
    enabled: !!item.jobId && item.type === 'CONFIRMED_REGRESSION',
  });
  const job = useQuery({
    ...jobQuery(item.jobId ?? ''),
    enabled: !!item.jobId && item.type !== 'CONFIRMED_REGRESSION',
    refetchInterval: false,
  });
  return (
    <div className="report-section">
      <RelatedLink
        query={schedule}
        path={`/schedules/${item.scheduleId}`}
        label="Open schedule"
        missing="Schedule was deleted or is no longer available."
      />
      {item.jobId &&
        (item.type === 'CONFIRMED_REGRESSION' ? (
          <RelatedLink
            query={evidence}
            path={`/monitoring/${item.jobId}`}
            label="View regression evidence"
            missing="The linked audit report or its analysis was deleted or has expired."
          />
        ) : (
          <RelatedLink
            query={job}
            path={`/crawls/${item.jobId}`}
            label="Open crawl job"
            missing="The linked crawl job was deleted or has expired."
          />
        ))}
    </div>
  );
}

function RelatedLink({
  query,
  path,
  label,
  missing,
}: {
  query: {
    isPending: boolean;
    isError: boolean;
    error: Error | null;
    isFetching: boolean;
    refetch: () => unknown;
  };
  path: string;
  label: string;
  missing: string;
}) {
  if (query.isPending) return <Skeleton />;
  if (query.error instanceof ApiError && query.error.status === 404)
    return <p className="muted">{missing}</p>;
  if (query.isError && query.error)
    return (
      <ErrorState
        message={requestMessage(query.error)}
        busy={query.isFetching}
        retry={() => void query.refetch()}
      />
    );
  return (
    <Link className="text-link" to={path}>
      {label}
    </Link>
  );
}
