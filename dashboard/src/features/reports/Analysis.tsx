import { useDeferredValue, useMemo, useState } from 'react';
import type { ReactNode } from 'react';
import { isUnverified, type AuditReport } from '../../api/reports';
import { Button, Card, Input, Modal, Pagination, Table } from '../../components/ui';
import { EvidenceValues } from './EvidencePanel';
import { observations } from './explorer';
import { ruleLabel, recommendation } from './guidance';
import { Architecture } from './Architecture';

type Row = { cells: Record<string, string | number>; evidence?: Record<string, unknown> };
const size = 15;
const collator = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' });

function Grid<T extends Row>({ name, rows, inspect, initial, primary = 5 }: {
  name: string; rows: T[]; initial?: T; inspect?: (row: T) => ReactNode; primary?: number;
}) {
  const [selected, select] = useState<T | undefined>(initial);
  const [search, setSearch] = useState('');
  const [field, setField] = useState('');
  const [sort, setSort] = useState('');
  const [descending, reverse] = useState(false);
  const [page, setPage] = useState(0);
  const term = useDeferredValue(search.trim().toLowerCase());
  const filtered = useMemo(() => {
    const result = rows.filter(({ cells }) => !term || (field ? [cells[field]] : Object.values(cells))
      .some(value => String(value).toLowerCase().includes(term)));
    if (sort) result.sort((a, b) => (descending ? -1 : 1) * collator.compare(String(a.cells[sort]), String(b.cells[sort])));
    return result;
  }, [rows, term, field, sort, descending]);
  if (!rows.length) return <p className="muted">No {name.toLowerCase()} recorded.</p>;
  const fields = Object.keys(rows[0].cells);
  const columns = [...new Set([...fields.slice(0, primary), field, sort].filter(Boolean))];
  const current = Math.min(page, Math.max(0, Math.ceil(filtered.length / size) - 1));
  return <>
    <div className="analysis-controls">
      <Input label={'Search ' + name} type="search" value={search} onChange={e => { setSearch(e.target.value); setPage(0); }} />
      <label className="field">Filter by<select className="input" value={field} onChange={e => { setField(e.target.value); setPage(0); }}>
        <option value="">All fields</option>{fields.map(key => <option key={key}>{key}</option>)}
      </select></label>
      <label className="field">Sort by<select className="input" value={sort} onChange={e => { setSort(e.target.value); setPage(0); }}>
        <option value="">Recorded order</option>{fields.map(key => <option key={key}>{key}</option>)}
      </select></label>
      <Button disabled={!sort} onClick={() => { reverse(!descending); setPage(0); }}>{descending ? 'Descending' : 'Ascending'}</Button>
    </div>
    <p className="muted" role="status">{filtered.length} matching rows</p>
    {!!filtered.length && <Table label={name}><thead><tr>{columns.map(key => <th key={key}>{key}</th>)}</tr></thead>
      <tbody>{filtered.slice(current * size, current * size + size).map((row, i) => <tr key={i}>
        {columns.map((key, j) => <td key={key}>{!j && (inspect || row.evidence)
          ? <button className="crawl-link" onClick={() => select(row)}>{row.cells[key] || 'Inspect'}</button>
          : <span className="analysis-cell">{row.cells[key]}</span>}</td>)}
      </tr>)}</tbody></Table>}
    {filtered.length > size && <Pagination page={current} hasMore={(current + 1) * size < filtered.length} onChange={setPage} />}
    {selected && <Modal open title={name + ' inspection'} onClose={() => select(undefined)}>
      <div className="report-section evidence-panel">{inspect ? inspect(selected) : <EvidenceValues values={selected.evidence ?? {}} />}</div>
    </Modal>}
  </>;
}

function Inspector({ report, row }: { report: AuditReport; row: ReturnType<typeof observations>[number] }) {
  const { url, coverage, graph, exclusions, declarations } = row.observation;
  const findings = report.findings.filter(({ key, evidence }) => key.source === url || key.target === url
    || (Array.isArray(evidence?.urls) && evidence.urls.includes(url)));
  return <>
    <h3>{url}</h3>
    <p>{row.cells.Indexability} · {row.cells.Source}</p>
    <h3>Associated findings ({findings.length})</h3>
    <Grid name="Findings" rows={findings.map(f => ({ cells: { Rule: ruleLabel(f.key.rule), Severity: f.severity ?? '—',
      Verification: isUnverified(f) ? 'Unverified' : 'Confirmed' }, evidence: { ...f, guidance: recommendation(f.key.rule, isUnverified(f)) } }))} />
    <h3>Recorded evidence</h3>
    <EvidenceValues values={{ ...coverage, graph, exclusions, declarations,
      redirects: report.coverage.redirectChains?.filter(chain => chain.source === url) }} />
  </>;
}

function Explorer({ report, inspectUrl }: { report: AuditReport; inspectUrl?: string }) {
  const rows = useMemo(() => observations(report), [report]);
  return <><h2>URL Explorer</h2>
    <p className="muted">Select a URL for evidence. Sources show observed discovery paths. Eligible means no blocking directive was observed in successful HTML.</p>
    {inspectUrl && !rows.some(row => row.cells.URL === inspectUrl) &&
      <p className="coverage-limit">No URL observation was recorded for {inspectUrl}.</p>}
    <Grid name="URLs" rows={rows} initial={inspectUrl ? rows.find(row => row.cells.URL === inspectUrl) : undefined}
      inspect={row => <Inspector report={report} row={row} />} />
  </>;
}

function Sitemaps({ report }: { report: AuditReport }) {
  const s = report.sitemap;
  const [view, setView] = useState('Documents');
  if (!s) return <p>This audit did not record sitemap discovery.</p>;
  const lists: Record<string, string[]> = { 'Sitemap only': s.sitemapOnlyUrls, 'Missing from sitemaps': s.linkedUrlsMissingFromSitemaps,
    'Potential orphans': s.potentialOrphanCandidates };
  const conflicts = report.findings.filter(f => f.key.rule.startsWith('SITEMAP_'));
  return <>
    <h2>Sitemaps</h2>
    <p>{s.sitemapsProcessed} of {s.sitemapsDiscovered} documents processed · {s.totalUrls} declarations · {s.uniqueUrls} unique · {s.successfullyCrawledUrls} successful · {s.invalidUrls} invalid · {s.excludedUrls} excluded</p>
    <div className="history-actions">{['Documents', 'Declarations', 'Conflicts', ...Object.keys(lists)].map(key =>
      <Button key={key} aria-pressed={view === key} onClick={() => setView(key)}>{key}</Button>)}</div>
    <Grid<Row> key={view} name={view} rows={view === 'Documents' ? s.documents.map(d => ({
      cells: { Document: d.url ?? "Invalid location", State: d.state, Detail: d.detail ?? '—', Source: String(d.source ?? '') }, evidence: d,
    })) : view === 'Declarations' ? s.urls.map(d => ({
      cells: { URL: d.declaration.url ?? d.declaration.originalUrl ?? 'Invalid', Outcome: d.outcome, Status: d.statusCode ?? '—',
        Exclusion: d.declaration.exclusion ?? '—', Sitemap: d.declaration.sitemap }, evidence: d,
    })) : view === 'Conflicts' ? conflicts.map(f => ({
      cells: { URL: f.key.source, Rule: ruleLabel(f.key.rule), Action: f.message }, evidence: f,
    })) : lists[view].map(url => ({ cells: { URL: url } }))} />
  </>;
}

export default function Analysis({ report, id, view, inspectUrl }: { inspectUrl?: string; report: AuditReport; id: string; view: string }) {
  return <Card className="report-section">{view === 'URL Explorer' ? <Explorer report={report} inspectUrl={inspectUrl} />
    : view === 'Sitemaps' ? <Sitemaps report={report} /> : <Architecture report={report} id={id} />}</Card>;
}
