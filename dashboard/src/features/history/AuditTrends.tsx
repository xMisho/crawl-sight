import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import {
  Bar,
  BarChart,
  CartesianGrid,
  Legend,
  Line,
  LineChart,
  ResponsiveContainer,
  Tooltip,
  XAxis,
  YAxis,
} from 'recharts';
import { progressQuery, trendsQuery, type Trend } from '../../api/history';
import { Button, Card, ErrorState, Input, Skeleton, Table } from '../../components/ui';
import { JobTime } from '../crawls/CrawlJobsPage';
import { labels, levels } from '../reports/actionPlan';
import { ruleLabel } from '../reports/guidance';
import { progressCounts, recurring, technicalChanges, trendPoints } from './trends';

const series = {
  'Findings and affected URLs': { findings: 'Findings', affected: 'Affected URLs' },
  'Issues by priority': { P1: 'P1', P2: 'P2', P3: 'P3', P4: 'P4' },
  Indexability: { eligible: 'Eligible', noindex: 'Noindex', unknown: 'Undetermined' },
  'HTTP errors': { clientErrors: '4xx', serverErrors: '5xx' },
  'Findings by severity': { HIGH: 'High', MEDIUM: 'Medium', LOW: 'Low', INFO: 'Info', UNKNOWN: 'Unknown' },
  'Coverage by audit': {
    fetched: 'Fetched',
    unvisited: 'Unvisited',
    failed: 'Failed',
    blocked: 'Robots blocked',
  },
};
const colors: Record<string, string> = {
  P1: 'priority-p1',
  P2: 'priority-p2',
  P3: 'priority-p3',
  P4: 'priority-p4',
  HIGH: 'severity-high',
  MEDIUM: 'severity-medium',
  LOW: 'severity-low',
  INFO: 'severity-info',
  UNKNOWN: 'text',
  findings: 'accent',
  affected: 'info',
  eligible: 'success',
  noindex: 'warning',
  unknown: 'muted',
  clientErrors: 'orange',
  serverErrors: 'danger',
  fetched: 'success',
  unvisited: 'info',
  failed: 'danger',
  blocked: 'warning',
};
type ChartName = keyof typeof series;
type Points = ReturnType<typeof trendPoints>;

function Chart({ name, points }: { name: ChartName; points: Points }) {
  const bars = name === 'Issues by priority' || name === 'Findings by severity';
  const Plot = bars ? BarChart : LineChart;
  return (
    <section aria-label={name} aria-describedby="trend-guide">
      <h3>{name}</h3>
      <ResponsiveContainer width="100%" height={240} minWidth={0}>
        <Plot data={points}>
          <CartesianGrid vertical={false} strokeDasharray="3 4" stroke="var(--border)" />
          <XAxis tickLine={false} axisLine={false} dataKey="label" tick={{ fill: 'var(--muted)' }} />
          <YAxis
            width={42}
            tickLine={false}
            axisLine={false}
            allowDecimals={false}
            tick={{ fill: 'var(--muted)' }}
          />
          <Tooltip
            contentStyle={{
              background: 'var(--surface)',
              border: 'var(--line)',
              borderRadius: 'var(--radius)',
              boxShadow: 'var(--shadow)',
            }}
            cursor={bars ? { fill: 'var(--hover)' } : { stroke: 'var(--muted)' }}
            labelFormatter={(label) => {
              const audit = points.find((point) => String(point.label) === String(label));
              return audit?.finishedAt
                ? 'Audit ' + label + ' · ' + new Date(audit.finishedAt).toLocaleDateString()
                : 'Audit ' + label;
            }}
          />
          <Legend iconType={bars ? 'circle' : 'line'} iconSize={8} />
          {Object.entries(series[name]).map(([key, label], index) =>
            bars ? (
              <Bar
                maxBarSize={48}
                key={key}
                dataKey={key}
                name={label}
                stackId="issues"
                fill={`var(--${colors[key]})`}
                isAnimationActive={false}
              />
            ) : (
              <Line
                strokeDasharray={[undefined, '6 3', '2 3', '8 3 2 3'][index]}
                key={key}
                dataKey={key}
                name={label}
                stroke={`var(--${colors[key]})`}
                strokeWidth={2}
                isAnimationActive={false}
              />
            ),
          )}
        </Plot>
      </ResponsiveContainer>
    </section>
  );
}

function Progress({ site, audits, priority }: { site: string; audits: Trend[]; priority: string }) {
  const [end, setEnd] = useState(audits.length - 1);
  const before = audits[end - 1],
    after = audits[end];
  const query = useQuery(progressQuery(before.jobId, after.jobId));
  const counts = progressCounts(query.data ?? {}, before, after, priority);
  const params = new URLSearchParams({
    beforeSite: site,
    afterSite: site,
    before: before.jobId,
    after: after.jobId,
  });
  return (
    <section className="report-section">
      <h3>Remediation progress</h3>
      <div className="history-actions">
        <label className="field">
          Comparison interval
          <select className="input" value={end} onChange={(e) => setEnd(Number(e.target.value))}>
            {audits.slice(1).map((a, i) => (
              <option key={a.jobId} value={i + 1}>
                Audit {i + 1} → {i + 2}
              </option>
            ))}
          </select>
        </label>
        <Link className="text-link" to={'/compare?' + params}>
          Inspect comparison evidence
        </Link>
      </div>
      {query.isPending ? (
        <Skeleton label="Checking evidence" />
      ) : query.isError ? (
        <ErrorState
          message="Comparison evidence unavailable."
          busy={query.isFetching}
          retry={() => void query.refetch()}
        />
      ) : (
        <>
          <dl className="report-counts progress-totals">
            <div data-tone="success">
              <dt>Verified fixes</dt>
              <dd>{counts.RESOLVED}</dd>
            </div>
            <div data-tone="warning">
              <dt>Persistent findings</dt>
              <dd>{counts.STILL_PRESENT}</dd>
            </div>
            <div data-tone="danger">
              <dt>Newly observed</dt>
              <dd>{counts.NEW}</dd>
            </div>
            <div data-tone="muted">
              <dt>Unverified</dt>
              <dd>{counts.UNVERIFIED}</dd>
            </div>
          </dl>
          <p>
            {counts.CONFIRMED_NEW} of {counts.NEW} newly observed findings have earlier evidence confirming a
            regression.
          </p>
          <p className="muted">
            Missing evidence cannot confirm a fix. Resolved findings use their earlier priority. Other
            findings use the latest available priority.
          </p>
        </>
      )}
    </section>
  );
}

export function AuditTrends({ site }: { site: string }) {
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [priority, setPriority] = useState('');
  const [view, setView] = useState('Impact');
  const invalid = !!from && !!to && from > to;
  const query = useQuery({ ...trendsQuery(site, from, to), enabled: !invalid });
  const audits = query.data ?? [];
  const { points, patterns, changes } = useMemo(() => {
    const points = trendPoints(query.data ?? [], priority);
    return { points, patterns: recurring(points), changes: technicalChanges(points) };
  }, [query.data, priority]);
  const changed =
    new Set(points.map((p) => [p.maxPages, p.fetched, p.unvisited, p.failed, p.blocked].join(':'))).size > 1;
  const charts: ChartName[] =
    view === 'Impact'
      ? ['Findings and affected URLs', 'Issues by priority']
      : view === 'Technical'
        ? ['Indexability', 'HTTP errors']
        : ['Findings by severity', 'Coverage by audit'];
  const columns = charts.flatMap((name) => Object.entries(series[name]));
  const warnings = new Map<string, number[]>();
  audits.forEach((a, i) =>
    a.metrics.warnings.forEach((w) => warnings.set(w, [...(warnings.get(w) ?? []), i + 1])),
  );
  return (
    <Card className="report-section trend-panel" aria-labelledby="trend-title">
      <div className="report-heading">
        <h2 id="trend-title">Audit trends</h2>
        <Button
          disabled={!from && !to}
          onClick={() => {
            setFrom('');
            setTo('');
          }}
        >
          Clear dates
        </Button>
      </div>
      <p className="muted">Latest eight completed audits in the selected UTC date range, oldest first.</p>
      <div className="report-filters">
        <Input label="From date" type="date" value={from} onChange={(e) => setFrom(e.target.value)} />
        <Input label="Through date" type="date" value={to} onChange={(e) => setTo(e.target.value)} />
        <label className="field">
          Trend priority
          <select className="input" value={priority} onChange={(e) => setPriority(e.target.value)}>
            <option value="">All priorities</option>
            {levels.map((p) => (
              <option key={p} value={p}>
                {p} · {labels[p]}
              </option>
            ))}
          </select>
        </label>
        <label className="field">
          Chart view
          <select className="input" value={view} onChange={(e) => setView(e.target.value)}>
            <option>Impact</option>
            <option>Technical</option>
            <option>Severity and coverage</option>
          </select>
        </label>
      </div>
      {invalid ? (
        <p role="alert">Choose an end date on or after the start date.</p>
      ) : query.isPending ? (
        <Skeleton label="Loading audit trends" />
      ) : query.isError ? (
        <ErrorState
          message="Audit trends unavailable."
          busy={query.isFetching}
          retry={() => void query.refetch()}
        />
      ) : !points.length ? (
        <p>No completed audits in this date range.</p>
      ) : (
        <>
          <p className="muted">
            {view === 'Impact'
              ? 'Priority counts group findings by rule. Affected URLs are counted once across selected rules, including unverified checks.'
              : 'Technical, severity and coverage metrics always cover the full audit. Eligibility is not proof of indexing.'}
          </p>
          {changed && (
            <p className="coverage-limit" role="status">
              Crawl budgets or coverage counts differ across these audits.
            </p>
          )}
          {warnings.size > 0 && (
            <div className="coverage-limit">
              {[...warnings].map(([w, ids]) => (
                <p key={w}>
                  Audits {ids.join(', ')} · {w}
                </p>
              ))}
            </div>
          )}
          {points.length < 2 ? (
            <p>At least two completed audits are needed for a trend.</p>
          ) : (
            <div className="trend-charts">
              {charts.map((name) => (
                <Chart key={name} name={name} points={points} />
              ))}
            </div>
          )}
          <p id="trend-guide" className="muted">
            Audit numbers run from oldest to newest. The table lists exact values for each series.
          </p>
          <Table label="Audit trend values">
            <thead>
              <tr>
                <th>Audit</th>
                <th>Completed</th>
                <th>Page limit</th>
                {columns.map(([key, label]) => (
                  <th key={key}>{label}</th>
                ))}
              </tr>
            </thead>
            <tbody>
              {points.map((point) => (
                <tr key={point.jobId}>
                  <td>
                    <Link className="text-link" to={'/reports/' + point.jobId}>
                      Audit {point.label}
                    </Link>
                  </td>
                  <td>
                    <JobTime value={point.finishedAt} />
                  </td>
                  <td>{point.maxPages ?? 'Unknown'}</td>
                  {columns.map(([key]) => (
                    <td key={key}>{String(point[key as keyof typeof point])}</td>
                  ))}
                </tr>
              ))}
            </tbody>
          </Table>
          {points.length >= 2 && (
            <>
              <Progress
                key={audits.map((a) => a.jobId).join()}
                site={site}
                audits={audits}
                priority={priority}
              />
              {changes.length > 0 && (
                <section className="report-section">
                  <h3>
                    Technical changes to review · audits {points.length - 1} → {points.length}
                  </h3>
                  <p className="muted">
                    Full audit counts across all priorities. Check coverage and settings before attributing
                    changes to the site.
                  </p>
                  {changes.map((change) => (
                    <p key={change}>{change}</p>
                  ))}
                </section>
              )}
              <h3 className="insight-divider">Recurring issues</h3>
              <p className="muted">
                Rules observed in at least two audits. Repeated rules can involve different URLs. Increases
                compare the last two audits and can reflect coverage changes.
              </p>
              {!patterns.length ? (
                <p>No recurring confirmed rules in this selection.</p>
              ) : (
                <Table label="Recurring issues">
                  <thead>
                    <tr>
                      <th>Issue</th>
                      <th>Audits</th>
                      <th>Affected URLs in order</th>
                      <th>Latest change</th>
                    </tr>
                  </thead>
                  <tbody>
                    {patterns.map(({ rule, hits, increase }) => (
                      <tr key={rule}>
                        <td>{ruleLabel(rule)}</td>
                        <td>{hits.map((h) => h.audit).join(', ')}</td>
                        <td>{hits.map((h) => h.affected).join(' → ')}</td>
                        <td>{increase ? 'More affected URLs' : '—'}</td>
                      </tr>
                    ))}
                  </tbody>
                </Table>
              )}
            </>
          )}
        </>
      )}
    </Card>
  );
}
