import { useSearchParams } from 'react-router-dom';
import type { AuditReport, CoverageEntry } from '../../api/reports';
import { Card, EmptyState, Pagination, Table } from '../../components/ui';

export const coverageLabels: Record<CoverageEntry['state'], string> = {
  FETCHED: 'Fetched', UNVISITED: 'Unvisited', FETCH_ERROR: 'Fetch failed', SKIPPED_ROBOTS: 'Blocked by robots.txt',
};

export function coverageSnapshot(coverage: AuditReport['coverage'], maxPages?: number) {
  const fetched = coverage.urls.filter(entry => entry.state === 'FETCHED').length;
  const attempted = fetched + coverage.urls.filter(entry => entry.state === 'FETCH_ERROR').length;
  const pageLimitReached = maxPages !== undefined && attempted >= maxPages
    && coverage.urls.some(entry => entry.state === 'UNVISITED');
  return { fetched, attempted, pageLimitReached };
}

export function ReportCoverage({ coverage, maxPages }: { coverage: AuditReport['coverage']; maxPages?: number }) {
  const [params, setParams] = useSearchParams();
  const state = params.get('coverage') ?? '';
  const urls = coverage.urls.filter(entry => !state || entry.state === state);
  const pageSize = 15;
  const lastPage = Math.max(0, Math.ceil(urls.length / pageSize) - 1);
  const page = Math.min(lastPage, readPage(params.get('coveragePage')));
  const { attempted, pageLimitReached } = coverageSnapshot(coverage, maxPages);

  function update(key: string, value: string) {
    setParams(current => {
      const next = new URLSearchParams(current);
      if (value) next.set(key, value);
      else next.delete(key);
      if (key === 'coverage') next.delete('coveragePage');
      return next;
    });
  }

  return <Card className="report-section" aria-labelledby="coverage-heading">
    <h2 id="coverage-heading">Crawl coverage</h2>
    <p className="muted">{coverage.discoveredUrls} URLs discovered · {attempted} attempted</p>
    <dl className="report-counts">{Object.entries(coverageLabels).map(([key, label]) => <div key={key}>
      <dt className="muted">{label}</dt><dd>{coverage.urls.filter(entry => entry.state === key).length}</dd>
    </div>)}</dl>
    {(pageLimitReached || coverage.discoveryTruncated || coverage.queueTruncated || coverage.robotsError) &&
      <div className="coverage-warning" role="status">
        {pageLimitReached && <p>The page limit was reached. Some discovered URLs were left unvisited.</p>}
        {coverage.discoveryTruncated && <p>The discovery limit was reached. Some URLs were omitted from the crawl.</p>}
        {coverage.queueTruncated && <p>The pending URL limit was reached. Some discovered URLs were left out of the queue.</p>}
        {coverage.robotsError && <p>Robots.txt could not be checked: {coverage.robotsError}</p>}
      </div>}
    <div className="field"><label htmlFor="coverage-state">Coverage state</label>
      <select id="coverage-state" className="input" value={state} onChange={event => update('coverage', event.target.value)}>
        <option value="">All states</option>
        {Object.entries(coverageLabels).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
      </select>
    </div>
    {urls.length === 0 ? <EmptyState title="No matching URLs">Choose a different coverage state.</EmptyState> :
      <Table label="Crawl coverage">
        <thead><tr><th scope="col">URL</th><th scope="col">State</th><th scope="col">HTTP status</th></tr></thead>
        <tbody>{urls.slice(page * pageSize, (page + 1) * pageSize).map(entry =>
          <tr key={entry.url}>
            <td><code>{entry.url}</code>{entry.fetchError && <div className="muted">{entry.fetchError}</div>}</td>
            <td>{coverageLabels[entry.state]}</td><td><code>{entry.statusCode ?? '—'}</code></td>
          </tr>)}</tbody>
      </Table>}
    {lastPage > 0 && <Pagination page={page} hasMore={page < lastPage}
      onChange={target => update('coveragePage', target ? String(target + 1) : '')} />}
  </Card>;
}

export function readPage(value: string | null) {
  const page = Number(value);
  return Number.isSafeInteger(page) && page >= 1 ? page - 1 : 0;
}
