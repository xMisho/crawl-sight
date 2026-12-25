import { UrlText } from './UrlText';
import { urlPreview, readableUrl } from './urlDisplay';
import { focusOverflow } from './focusOverflow';
import { useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { getJson, requestMessage } from '../../api/client';
import type { AuditReport } from '../../api/reports';
import { Button, ErrorState, Input, Pagination, Skeleton, Table } from '../../components/ui';

const edgePage = z.object({
  total: z.number(),
  hasMore: z.boolean(),
  items: z.array(
    z.object({
      source: z.string(),
      target: z.string(),
      occurrences: z.number(),
      emptyOccurrences: z.number(),
      anchors: z.array(z.object({ text: z.string().nullish(), accessibleName: z.string().nullish() })),
    }),
  ),
});

function short(url: string) {
  const path = url.replace(/^https?:\/\/[^/]+/, '') || '/';
  return urlPreview(path, 14);
}

export function Architecture({ report, id }: { report: AuditReport; id: string }) {
  const graph = report.architecture;
  const [focus, setFocus] = useState(report.startUrl);
  const [search, setSearch] = useState('');
  const [direction, setDirection] = useState('outgoing');
  const [order, setOrder] = useState('recorded');
  const [page, setPage] = useState(0);
  const path = `/jobs/${encodeURIComponent(id)}/report/architecture` as const;
  const query = useQuery({
    queryKey: ['audit-report', id, 'links', focus, direction, order, page],
    enabled: !!graph,
    retry: false,
    staleTime: 60000,
    gcTime: 90000,
    queryFn: async ({ signal }) => {
      const params = new URLSearchParams({ collection: direction, order, page: String(page), size: '8' });
      if (direction !== 'edges') params.set('url', focus);
      return edgePage.parse(await getJson(`${path}?${params}`, signal));
    },
  });
  if (!graph) return <p>This audit did not record link architecture.</p>;
  const { summary, depthDistribution, pages } = graph;
  const current = pages.find((p) => p.url === focus);
  function choose(url: string) {
    setFocus(url);
    setSearch('');
    setPage(0);
    if (direction === 'edges') setDirection('outgoing');
  }
  const maximum = Math.max(1, ...Object.values(depthDistribution));
  const incoming = direction === 'incoming';
  const result = query.data;
  return (
    <>
      <div className="report-heading">
        <h2>Link architecture</h2>
        <a className="crawl-link" href={'/api/v1' + path + '/export'} download>
          Export graph JSON
        </a>
      </div>
      <dl className="report-counts">
        {Object.entries(summary).map(([label, count]) => (
          <div key={label}>
            <dt className="muted">{label.replace(/[A-Z]/g, (c) => ' ' + c.toLowerCase())}</dt>
            <dd>{count}</dd>
          </div>
        ))}
      </dl>
      <h3 id="depth-heading">Crawl depth distribution</h3>
      <div className="depth-chart" role="region" aria-labelledby="depth-heading" ref={focusOverflow}>
        {Object.entries(depthDistribution).map(([depth, count]) => (
          <div key={depth}>
            <strong>{count}</strong>
            <div style={{ height: Math.max(2, (count / maximum) * 104) }} />
            Depth {depth}
          </div>
        ))}
      </div>
      {!Object.keys(depthDistribution).length && <p>No reachable pages recorded.</p>}
      <h3>Explore internal links</h3>
      <Input
        label="Find a graph URL"
        type="search"
        value={search}
        onChange={(e) => setSearch(e.target.value)}
      />
      {search &&
        !pages.some((p) =>
          (p.url + ' ' + readableUrl(p.url)).toLowerCase().includes(search.toLowerCase()),
        ) && <p>No graph URLs match.</p>}
      {search && (
        <div className="node-results">
          {pages
            .filter((p) => (p.url + ' ' + readableUrl(p.url)).toLowerCase().includes(search.toLowerCase()))
            .slice(0, 10)
            .map((p) => (
              <button className="crawl-link" key={p.url} onClick={() => choose(p.url)}>
                <UrlText value={p.url} />
              </button>
            ))}
        </div>
      )}
      <strong className="data-value">
        <UrlText value={focus} />
      </strong>
      <p>
        Depth {current?.depth ?? 'unknown'} · {current?.incomingPages ?? '—'} linking pages ·{' '}
        {current?.outgoingTargets ?? '—'} destinations ·{' '}
        {current?.orphanAssessment?.replaceAll('_', ' ') ?? 'No orphan flag'}
      </p>
      <div className="history-actions">
        {['incoming', 'outgoing', 'edges'].map((mode, i) => (
          <Button
            key={mode}
            aria-pressed={direction === mode}
            onClick={() => {
              setDirection(mode);
              setPage(0);
            }}
          >
            {['Incoming', 'Outgoing', 'All edges'][i]}
          </Button>
        ))}
        <Button onClick={() => choose(report.startUrl)}>Back to seed</Button>
        <select
          className="input"
          aria-label="Link order"
          value={order}
          onChange={(e) => {
            setOrder(e.target.value);
            setPage(0);
          }}
        >
          <option value="recorded">Recorded order</option>
          <option value="occurrences">Most occurrences</option>
          <option value="source">Source URL</option>
          <option value="target">Target URL</option>
        </select>
      </div>
      {query.isPending ? (
        <Skeleton />
      ) : query.isError ? (
        <ErrorState
          message={requestMessage(query.error)}
          busy={query.isFetching}
          retry={() => void query.refetch()}
        />
      ) : (
        result &&
        (result.total === 0 ? (
          <p>No matching links recorded.</p>
        ) : (
          <>
            <p className="muted">
              Showing {result.items.length} of {result.total} links. Select a URL to center it.
            </p>
            {direction !== 'edges' && (
              <svg className="neighborhood" viewBox="0 0 640 380" aria-label="Internal link graph">
                <defs>
                  <marker id="arrow" markerWidth="8" markerHeight="8" refX="7" refY="4" orient="auto">
                    <path d="M0 0L8 4L0 8Z" fill="currentColor" />
                  </marker>
                </defs>
                {result.items.map((edge, i) => {
                  const url = incoming ? edge.source : edge.target;
                  const label = i + 1 + ' · ' + short(url);
                  const angle = (i * Math.PI * 2) / result.items.length;
                  const x = 320 + 230 * Math.cos(angle);
                  const y = 190 + 155 * Math.sin(angle);
                  const offset = Math.min(77 / Math.abs(x - 320), 19 / Math.abs(y - 190));
                  const dx = (x - 320) * offset;
                  const dy = (y - 190) * offset;
                  return (
                    <g
                      key={url}
                      role="button"
                      tabIndex={0}
                      aria-label={'Center ' + label}
                      aria-description={url}
                      onClick={() => choose(url)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault();
                          choose(url);
                        }
                      }}
                    >
                      <title>
                        {url} · {edge.occurrences} occurrences
                      </title>
                      <line
                        x1={incoming ? x - dx : 320 + dx}
                        y1={incoming ? y - dy : 190 + dy}
                        x2={incoming ? 320 + dx : x - dx}
                        y2={incoming ? 190 + dy : y - dy}
                        markerEnd="url(#arrow)"
                        stroke="currentColor"
                      />
                      <rect x={x - 76} y={y - 18} rx="9" width="152" height="36" />
                      <text x={x} y={y + 5}>
                        {label}
                      </text>
                    </g>
                  );
                })}
                <rect x="244" y="172" width="152" height="36" rx="9" />
                <text x="320" y="195">
                  {short(focus)}
                </text>
              </svg>
            )}
            <Table label="Internal links">
              <thead>
                <tr>
                  <th>Source</th>
                  <th>Target</th>
                  <th>Occurrences</th>
                  <th>Anchors and labels</th>
                </tr>
              </thead>
              <tbody>
                {result.items.map((edge, i) => (
                  <tr key={i}>
                    {[edge.source, edge.target].map((url, j) => (
                      <td key={j}>
                        {j === 0 && direction !== 'edges' && <strong>{i + 1} · </strong>}
                        <button className="crawl-link" onClick={() => choose(url)}>
                          <UrlText value={url} />
                        </button>
                      </td>
                    ))}
                    <td>
                      {edge.occurrences} · {edge.emptyOccurrences} empty
                    </td>
                    <td>
                      {edge.anchors
                        .map((a) => [a.text, a.accessibleName].filter(Boolean).join(' / '))
                        .join(' · ') || '—'}
                    </td>
                  </tr>
                ))}
              </tbody>
            </Table>
            {(page > 0 || result.hasMore) && (
              <Pagination page={page} hasMore={result.hasMore} onChange={setPage} />
            )}
          </>
        ))
      )}
    </>
  );
}
