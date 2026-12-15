import { useQueries } from '@tanstack/react-query';
import { Bar, BarChart, CartesianGrid, Legend, Line, LineChart, ResponsiveContainer, XAxis, YAxis } from 'recharts';
import { summaryQuery } from '../../api/history';
import type { CrawlJob } from '../../api/jobs';
import { Button, Card, Table } from '../../components/ui';
import { JobTime } from '../crawls/CrawlJobsPage';

const severitySeries = [
  { key: 'HIGH', label: 'High', color: 'var(--severity-high)' },
  { key: 'MEDIUM', label: 'Medium', color: 'var(--severity-medium)' },
  { key: 'LOW', label: 'Low', color: 'var(--severity-low)' },
  { key: 'INFO', label: 'Info', color: 'var(--severity-info)' },
  { key: 'UNKNOWN', label: 'Unknown', color: 'var(--text)' },
] as const;

export function AuditTrends({ jobs }: { jobs: CrawlJob[] }) {
  const selected = jobs.filter(job => job.state === 'COMPLETED' && job.finishedAt)
    .sort((a, b) => (b.finishedAt ?? '').localeCompare(a.finishedAt ?? '')).slice(0, 8).reverse();
  const summaries = useQueries({ queries: selected.map(job => summaryQuery('reports', job.id)) });
  const points = selected.flatMap((job, index) => {
    const summary = summaries[index]?.data;
    if (!summary) return [];
    const states = summary.byCoverageState;
    const severities = summary.bySeverity;
    return [{ label: String(index + 1), job, HIGH: severities.HIGH ?? 0, MEDIUM: severities.MEDIUM ?? 0,
      LOW: severities.LOW ?? 0, INFO: severities.INFO ?? 0, UNKNOWN: severities.UNKNOWN ?? 0,
      fetched: states.FETCHED ?? 0, unvisited: states.UNVISITED ?? 0,
      failed: states.FETCH_ERROR ?? 0, blocked: states.SKIPPED_ROBOTS ?? 0 }];
  });
  const changed = new Set(points.map(point => [point.job.maxPages, point.fetched, point.unvisited, point.failed, point.blocked].join(':'))).size > 1;

  return <Card className="report-section" aria-labelledby="trend-title">
    <h2 id="trend-title">Audit trends</h2>
    <p className="muted">Up to eight completed audits from the latest 20 jobs. Finding counts can change when different pages are crawled.</p>
    {changed && <p className="coverage-limit" role="status">Crawl budgets or coverage counts differ across these audits.</p>}
    {summaries.some(query => query.isPending) ? <p role="status">Loading audit trends…</p>
      : points.length < 2 && <p className="muted">At least two available audit summaries are needed for a trend.</p>}
    {summaries.some(query => query.isError) && <div role="status">
      Some audit summaries could not be loaded. <Button onClick={() => summaries.forEach(query => {
        if (query.isError) void query.refetch();
      })}>Retry missing summaries</Button>
    </div>}
    {points.length >= 2 && <div className="trend-charts">
      <section aria-label="Findings by severity">
        <h3>Findings by severity</h3>
        <ResponsiveContainer width="100%" height={240} minWidth={0}>
          <BarChart data={points}>
            <CartesianGrid vertical={false} stroke="var(--border)" />
            <XAxis dataKey="label" tick={{ fill: 'var(--muted)' }} />
            <YAxis allowDecimals={false} tick={{ fill: 'var(--muted)' }} />
            <Legend />
            {severitySeries.map(({ key, label, color }) =>
              <Bar key={key} dataKey={key} name={label} stackId="findings" fill={color} isAnimationActive={false} />)}
          </BarChart>
        </ResponsiveContainer>
      </section>
      <section aria-label="Coverage by audit">
        <h3>Coverage by audit</h3>
        <ResponsiveContainer width="100%" height={240} minWidth={0}>
          <LineChart data={points}>
            <CartesianGrid vertical={false} stroke="var(--border)" />
            <XAxis dataKey="label" tick={{ fill: 'var(--muted)' }} />
            <YAxis allowDecimals={false} tick={{ fill: 'var(--muted)' }} />
            <Legend />
            <Line dataKey="fetched" name="Fetched" stroke="var(--success)" isAnimationActive={false} />
            <Line dataKey="unvisited" name="Unvisited" stroke="var(--warning)" isAnimationActive={false} />
            <Line dataKey="failed" name="Failed" stroke="var(--danger)" isAnimationActive={false} />
            <Line dataKey="blocked" name="Robots blocked" stroke="var(--info)" isAnimationActive={false} />
          </LineChart>
        </ResponsiveContainer>
      </section>
    </div>}
    {points.length > 0 && <Table label="Audit trend values">
      <thead><tr><th scope="col">Audit</th><th scope="col">Completed</th><th scope="col">Page limit</th>
        {severitySeries.map(({ key, label }) => <th key={key} scope="col">{label}</th>)}
        <th scope="col">Fetched</th><th scope="col">Unvisited</th><th scope="col">Failed</th><th scope="col">Robots blocked</th></tr></thead>
      <tbody>{points.map(point => <tr key={point.job.id}>
        <td>{point.label}</td><td><JobTime value={point.job.finishedAt} /></td>
        <td>{point.job.maxPages ?? 'Unknown'}</td>
        {severitySeries.map(({ key }) => <td key={key}>{point[key]}</td>)}
        <td>{point.fetched}</td><td>{point.unvisited}</td><td>{point.failed}</td><td>{point.blocked}</td>
      </tr>)}</tbody>
    </Table>}
  </Card>;
}
