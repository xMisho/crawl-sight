import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { summaryQuery } from '../../api/history';
import type { Website } from '../../api/history';
import { Card, Skeleton } from '../../components/ui';
import { JobTime } from '../crawls/CrawlJobsPage';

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
