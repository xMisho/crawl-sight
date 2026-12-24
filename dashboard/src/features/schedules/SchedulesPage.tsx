import { JobFailure } from '../crawls/JobFailure';
import {
  AdvancedSettings,
  cleanScope,
  useCrawlLimits,
  validAdvancedSettings,
} from '../crawls/AdvancedSettings';
import { useState } from 'react';
import type { FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useNavigate, useParams } from 'react-router-dom';
import { ApiError, requestMessage } from '../../api/client';
import { jobsQuery } from '../../api/jobs';
import {
  addSchedule,
  editSchedule,
  removeSchedule,
  runSchedule,
  scheduleJobsQuery,
  scheduleQuery,
  schedulesQuery,
  setScheduleState,
} from '../../api/schedules';
import type { Schedule } from '../../api/schedules';
import {
  Button,
  Card,
  EmptyState,
  ErrorState,
  Input,
  Modal,
  Pagination,
  Skeleton,
  Table,
} from '../../components/ui';
import { JobBadge, JobTime } from '../crawls/CrawlJobsPage';
import { initialFields, scheduleInput } from './scheduleForm';

const cadence = (schedule: Schedule) =>
  schedule.recurrence === 'CUSTOM'
    ? `Every ${(schedule.intervalSeconds / 60).toLocaleString()} minutes`
    : schedule.recurrence === 'DAILY'
      ? 'Daily'
      : 'Weekly';

export function SchedulesPage() {
  const [page, setPage] = useState(0);
  const [creating, setCreating] = useState(false);
  const query = useQuery(schedulesQuery(page));
  return (
    <>
      <div className="page-actions">
        <Button variant="primary" onClick={() => setCreating(true)}>
          New schedule
        </Button>
      </div>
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
        <Card className="report-section">
          {query.data.items.length ? (
            <Table label="Schedules">
              <thead>
                <tr>
                  <th>Website</th>
                  <th>State</th>
                  <th>Configuration</th>
                  <th>Next execution</th>
                  <th>Last admission</th>
                </tr>
              </thead>
              <tbody>
                {query.data.items.map((schedule) => (
                  <tr key={schedule.id}>
                    <td>
                      <Link className="text-link data-value" to={`/schedules/${schedule.id}`}>
                        {schedule.url}
                      </Link>
                    </td>
                    <td>
                      <ScheduleState enabled={schedule.enabled} />
                    </td>
                    <td>
                      <strong>{cadence(schedule)}</strong>
                      <div className="muted">
                        {schedule.maxPages} pages · {schedule.delayMillis} ms
                      </div>
                    </td>
                    <td>{schedule.enabled ? <JobTime value={schedule.nextRunAt} /> : '—'}</td>
                    <td>
                      <JobTime value={schedule.lastRunAt} />
                      {schedule.lastError && <p className="coverage-limit">{schedule.lastError}</p>}
                    </td>
                  </tr>
                ))}
              </tbody>
            </Table>
          ) : (
            <EmptyState title="No schedules on this page">
              Create a schedule to run recurring audits.
            </EmptyState>
          )}
          {(page > 0 || query.data.hasMore) && (
            <Pagination page={page} hasMore={query.data.hasMore} onChange={setPage} />
          )}
        </Card>
      )}
      {creating && <ScheduleDialog close={() => setCreating(false)} />}
    </>
  );
}

export function SchedulePage() {
  const { scheduleId } = useParams();
  return scheduleId ? <ScheduleDetail key={scheduleId} id={scheduleId} /> : null;
}

function ScheduleDetail({ id }: { id: string }) {
  const [page, setPage] = useState(0);
  const [editing, setEditing] = useState(false);
  const [confirmation, confirm] = useState<'pause' | 'delete' | null>(null);
  const cache = useQueryClient();
  const navigate = useNavigate();
  const query = useQuery(scheduleQuery(id));
  const history = useQuery({ ...scheduleJobsQuery(id, page), enabled: query.isSuccess });
  const latest = useQuery({ ...scheduleJobsQuery(id, 0), enabled: query.isSuccess && page !== 0 });
  const action = useMutation({
    mutationFn: async (operation: 'pause' | 'resume' | 'delete' | 'run') => {
      if (operation === 'delete') await removeSchedule(id);
      else if (operation === 'run') return runSchedule(id);
      else await setScheduleState(id, operation);
    },
    onSuccess: (job, operation) => {
      confirm(null);
      void cache.invalidateQueries({ queryKey: ['schedules'] });
      void cache.invalidateQueries({ queryKey: jobsQuery.queryKey });
      if (operation === 'delete') void navigate('/schedules');
      if (job) void navigate(`/crawls/${job.id}`);
    },
  });
  if (query.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  if (query.isError)
    return query.error instanceof ApiError && query.error.status === 404 ? (
      <Card>
        <EmptyState title="Schedule unavailable">
          This schedule may have been deleted.{' '}
          <Link className="text-link" to="/schedules">
            Back to schedules
          </Link>
        </EmptyState>
      </Card>
    ) : (
      <ErrorState
        message={requestMessage(query.error)}
        busy={query.isFetching}
        retry={() => void query.refetch()}
      />
    );
  const schedule = query.data;
  const last = (page === 0 ? history.data : latest.data)?.items.find((job) => job.id === schedule.lastJobId);
  return (
    <>
      <Card className="report-section">
        <h2 className="data-value">{schedule.url}</h2>
        <p>
          <ScheduleState enabled={schedule.enabled} /> {cadence(schedule)} · {schedule.maxPages} pages ·{' '}
          {schedule.delayMillis} ms request delay
        </p>
        <dl className="report-counts schedule-times">
          <div>
            <dt>Next execution</dt>
            <dd>
              <JobTime value={schedule.nextRunAt} />
            </dd>
          </div>
          <div>
            <dt>Last admission</dt>
            <dd>
              <JobTime value={schedule.lastRunAt} />
            </dd>
          </div>
          <div>
            <dt>Last job</dt>
            <dd>
              {schedule.lastJobId ? (
                <>
                  <Link className="text-link" to={`/crawls/${schedule.lastJobId}`}>
                    Open job
                  </Link>
                  {last && (
                    <>
                      {' '}
                      · <JobBadge state={last.state} />
                    </>
                  )}
                </>
              ) : (
                '—'
              )}
            </dd>
          </div>
          <div>
            <dt>Retry after</dt>
            <dd>
              <JobTime value={schedule.retryAfter} />
            </dd>
          </div>
        </dl>
        {schedule.lastError && <p className="coverage-limit">{schedule.lastError}</p>}
        {last && <JobFailure {...last} />}
        <div className="history-actions">
          <Button variant="primary" disabled={action.isPending} onClick={() => action.mutate('run')}>
            Run now
          </Button>
          <Button
            disabled={action.isPending}
            onClick={() => {
              action.reset();
              setEditing(true);
            }}
          >
            Edit schedule
          </Button>
          <Button
            disabled={action.isPending}
            onClick={() => {
              action.reset();
              if (schedule.enabled) confirm('pause');
              else action.mutate('resume');
            }}
          >
            {schedule.enabled ? 'Pause schedule' : 'Resume schedule'}
          </Button>
          <Button
            disabled={action.isPending}
            onClick={() => {
              action.reset();
              confirm('delete');
            }}
          >
            Delete schedule
          </Button>
        </div>
        {!confirmation && action.isError && (
          <p role="alert" className="field-error">
            {requestMessage(action.error)}
          </p>
        )}
      </Card>
      <Card className="report-section">
        <div className="report-heading">
          <h2>Execution history</h2>
          <Link className="text-link" to="/monitoring">
            All monitoring activity
          </Link>
        </div>
        {history.isPending ? (
          <Skeleton />
        ) : history.isError ? (
          <ErrorState
            message={requestMessage(history.error)}
            busy={history.isFetching}
            retry={() => void history.refetch()}
          />
        ) : (
          <>
            {history.data.items.length ? (
              <Table label="Schedule execution history">
                <thead>
                  <tr>
                    <th>Admitted</th>
                    <th>State</th>
                    <th>Details</th>
                  </tr>
                </thead>
                <tbody>
                  {history.data.items.map((job) => (
                    <tr key={job.id}>
                      <td>
                        <JobTime value={job.submittedAt} />
                      </td>
                      <td>
                        <JobBadge state={job.state} />
                        <JobFailure {...job} />
                      </td>
                      <td>
                        <div className="history-actions">
                          <Link className="text-link" to={`/crawls/${job.id}`}>
                            Job details
                          </Link>
                          {job.state === 'COMPLETED' && (
                            <Link className="text-link" to={`/reports/${job.id}`}>
                              Open report
                            </Link>
                          )}
                        </div>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </Table>
            ) : (
              <p>No executions on this page.</p>
            )}
            {(page > 0 || history.data.hasMore) && (
              <Pagination page={page} hasMore={history.data.hasMore} onChange={setPage} />
            )}
          </>
        )}
      </Card>
      {editing && <ScheduleDialog schedule={schedule} close={() => setEditing(false)} />}
      <Modal
        open={!!confirmation}
        title={confirmation === 'delete' ? 'Delete schedule' : 'Pause schedule'}
        onClose={() => confirm(null)}
        busy={action.isPending}
      >
        <p>
          {confirmation === 'delete'
            ? 'Delete this recurring schedule? Existing job and audit records will remain available.'
            : 'Pause automatic runs for this schedule?'}{' '}
          Queued and running jobs will continue.
        </p>
        {action.isError && <p role="alert">{requestMessage(action.error)}</p>}
        <div className="dialog-actions">
          <Button disabled={action.isPending} onClick={() => confirm(null)}>
            Cancel
          </Button>
          <Button
            variant="primary"
            disabled={action.isPending}
            onClick={() => {
              if (confirmation) action.mutate(confirmation);
            }}
          >
            {confirmation === 'delete' ? 'Confirm deletion' : 'Confirm pause'}
          </Button>
        </div>
      </Modal>
    </>
  );
}

function ScheduleDialog({ schedule, close }: { schedule?: Schedule; close: () => void }) {
  const limits = useCrawlLimits();
  const [scope, setScope] = useState<Record<string, unknown>>(schedule?.scope ?? {});
  const [fields, setFields] = useState(() => initialFields(schedule));
  const pageCap = Math.min(1000, limits.data?.maxPages ?? 1000);
  const cache = useQueryClient();
  const navigate = useNavigate();
  const save = useMutation({
    mutationFn: async () => {
      const input = { ...scheduleInput(fields, schedule), scope: cleanScope(scope) };
      return schedule ? editSchedule(schedule.id, input) : addSchedule(input);
    },
    onSuccess: (saved) => {
      void cache.invalidateQueries({ queryKey: ['schedules'] });
      close();
      if (!schedule) void navigate(`/schedules/${saved.id}`);
    },
  });
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!validAdvancedSettings(event.currentTarget)) return;
    if (Number(fields.maxPages) > pageCap) {
      event.currentTarget.querySelector<HTMLInputElement>('#schedule-pages')?.focus();
      return;
    }
    if (!save.isPending) save.mutate();
  }
  const change = (name: keyof typeof fields, value: string) =>
    setFields((previous) => ({ ...previous, [name]: value }));
  return (
    <Modal open title={schedule ? 'Edit schedule' : 'New schedule'} onClose={close} busy={save.isPending}>
      <form className="report-section" onSubmit={submit} noValidate>
        <fieldset disabled={save.isPending} className="report-section">
          <Input
            label="Website URL"
            type="url"
            value={fields.url}
            onChange={(event) => change('url', event.target.value)}
          />
          <div className="schedule-fields">
            <Input
              id="schedule-pages"
              label="Maximum pages"
              type="number"
              min="1"
              max={pageCap}
              aria-invalid={Number(fields.maxPages) > pageCap}
              aria-describedby="schedule-limit"
              value={fields.maxPages}
              onChange={(event) => change('maxPages', event.target.value)}
            />
            <Input
              label="Request delay (ms)"
              type="number"
              min="100"
              max="10000"
              value={fields.delayMillis}
              onChange={(event) => change('delayMillis', event.target.value)}
            />
          </div>
          <p id="schedule-limit" className={Number(fields.maxPages) > pageCap ? 'field-error' : 'muted'}>
            Choose 1 to {pageCap} pages per run.
          </p>
          <AdvancedSettings
            limitsQuery={limits}
            pages={fields.maxPages}
            delay={fields.delayMillis}
            scope={scope}
            update={setScope}
            select={(maxPages) => setFields((previous) => ({ ...previous, maxPages }))}
          />
          <h3 className="insight-divider">Run timing</h3>
          <label className="field">
            Recurrence
            <select
              className="input"
              value={fields.recurrence}
              onChange={(event) => change('recurrence', event.target.value)}
            >
              <option value="DAILY">Daily</option>
              <option value="WEEKLY">Weekly</option>
              <option value="CUSTOM">Custom</option>
            </select>
          </label>
          {fields.recurrence === 'CUSTOM' && (
            <Input
              label="Interval (minutes)"
              type="number"
              min="15"
              max="43200"
              step="any"
              value={fields.intervalMinutes}
              onChange={(event) => change('intervalMinutes', event.target.value)}
            />
          )}
          <Input
            label="Next execution (local time)"
            type="datetime-local"
            value={fields.next}
            onChange={(event) => change('next', event.target.value)}
          />
          <p className="muted">
            {schedule
              ? 'Changing recurrence uses the displayed local time as the new starting point.'
              : 'Leave the date empty to make the schedule due immediately.'}
          </p>
        </fieldset>
        {save.isError && (
          <p role="alert" className="field-error">
            {requestMessage(save.error)}
          </p>
        )}
        <Button variant="primary" type="submit" disabled={save.isPending}>
          {save.isPending ? 'Saving…' : 'Save schedule'}
        </Button>
      </form>
    </Modal>
  );
}

function ScheduleState({ enabled }: { enabled: boolean }) {
  return (
    <span className="state-chip" data-tone={enabled ? 'success' : 'muted'}>
      {enabled ? 'Enabled' : 'Paused'}
    </span>
  );
}
