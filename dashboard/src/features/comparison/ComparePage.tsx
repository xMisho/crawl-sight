import { readableUrl } from '../reports/urlDisplay';
import { UrlText } from '../reports/UrlText';
import { ComparisonDownload } from '../exports/ExportPanel';
import { comparableUrl, coverageWarnings } from './coverage';
import { useEffect, useMemo, useRef, useState } from 'react';
import { useMutation, useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { ApiError, requestMessage } from '../../api/client';
import {
  compareUploads,
  comparisonQuery,
  savedReportQuery,
  websiteJobsQuery,
  websitesQuery,
} from '../../api/history';
import type { Comparison, ComparisonChange } from '../../api/history';
import { decodeReport } from '../../api/reports';
import type { AuditFinding, AuditReport } from '../../api/reports';
import { statusQuery } from '../../api/status';
import {
  Badge,
  Button,
  Card,
  EmptyState,
  ErrorState,
  Input,
  MetricCard,
  Pagination,
  Skeleton,
  Table,
} from '../../components/ui';
import { JobTime } from '../crawls/CrawlJobsPage';
import { EvidenceValues } from '../reports/EvidencePanel';
import { coverageLabels, readPage } from '../reports/ReportCoverage';
import { ruleLabel } from '../reports/guidance';

const outcomes = {
  NEW: 'New',
  STILL_PRESENT: 'Still present',
  RESOLVED: 'Resolved',
  UNVERIFIED: 'Unverified',
} as const;

const outcomeDetails = {
  NEW: 'Observed in the later audit.',
  STILL_PRESENT: 'Observed in both audits.',
  RESOLVED: 'Later evidence verifies the fix.',
  UNVERIFIED: 'Available evidence could not verify the outcome.',
} as const;

export function ComparePage() {
  const status = useQuery(statusQuery);
  const [params, setParams] = useSearchParams();
  const saved = status.data?.status === 'ok' && status.data.capabilities?.historicalAudits === true;
  const prefersSaved = params.get('mode') !== 'upload';
  if (prefersSaved && status.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  if (
    prefersSaved &&
    (status.isError || status.data?.status !== 'ok') &&
    (params.has('before') || params.has('after'))
  ) {
    return (
      <ErrorState
        message={status.error?.message ?? 'The server is unavailable.'}
        busy={status.isFetching}
        retry={() => void status.refetch()}
      />
    );
  }
  const mode = saved && params.get('mode') !== 'upload' ? 'saved' : 'upload';
  return (
    <>
      {saved && (
        <nav className="history-actions source-switch" aria-label="Comparison source">
          {(['saved', 'upload'] as const).map((value) => (
            <Button
              key={value}
              aria-pressed={mode === value}
              onClick={() =>
                setParams((current) => {
                  const next = new URLSearchParams(current);
                  next.set('mode', value);
                  return next;
                })
              }
            >
              {value === 'saved' ? 'Saved audits' : 'Upload JSON reports'}
            </Button>
          ))}
        </nav>
      )}
      {mode === 'saved' ? <SavedComparison /> : <UploadComparison />}
    </>
  );
}

function SavedComparison() {
  const [params] = useSearchParams();
  const before = params.get('before') ?? '';
  const after = params.get('after') ?? '';
  const ready = !!before && !!after && before !== after;
  const result = useQuery({ ...comparisonQuery(before, after), enabled: ready });
  const earlier = useQuery({ ...savedReportQuery(before), enabled: ready });
  const later = useQuery({ ...savedReportQuery(after), enabled: ready });
  const error = [result.error, earlier.error, later.error].find((value) => value !== null);

  return (
    <>
      <Card className="comparison-grid audit-picker">
        <AuditPicker slot="before" />
        <AuditPicker slot="after" />
      </Card>
      {before && before === after && <p role="alert">Choose two different audits.</p>}
      {ready &&
        (error instanceof ApiError && error.status === 404 ? (
          <Card>
            <EmptyState title="Saved comparison unavailable">{requestMessage(error, 'report')}</EmptyState>
          </Card>
        ) : error ? (
          <ErrorState
            message={requestMessage(error, 'report')}
            busy={result.isFetching || earlier.isFetching || later.isFetching}
            retry={() => {
              void result.refetch();
              void earlier.refetch();
              void later.refetch();
            }}
          />
        ) : result.data && earlier.data && later.data ? (
          <ComparisonResults
            key={`${before}:${after}`}
            result={result.data}
            before={earlier.data}
            after={later.data}
          />
        ) : (
          <Card>
            <Skeleton />
          </Card>
        ))}
    </>
  );
}

function AuditPicker({ slot }: { slot: 'before' | 'after' }) {
  const [params, setParams] = useSearchParams();
  const siteKey = `${slot}Site`;
  const site = params.get(siteKey) ?? '';
  const id = params.get(slot) ?? '';
  const [sitePage, setSitePage] = useState(0);
  const [auditPage, setAuditPage] = useState(0);
  const sites = useQuery(websitesQuery(sitePage));
  const jobs = useQuery({ ...websiteJobsQuery(site, auditPage), enabled: !!site });
  const completed = (jobs.data?.items ?? []).filter((job) => job.state === 'COMPLETED');
  const label = slot === 'before' ? 'Before' : 'After';

  function select(key: string, value: string) {
    setParams((current) => {
      const next = new URLSearchParams(current);
      if (value) next.set(key, value);
      else next.delete(key);
      if (key === siteKey) next.delete(slot);
      next.delete('change');
      next.delete('changePage');
      return next;
    });
  }

  return (
    <section className="report-section">
      <h2>{label} audit</h2>
      <div className="field">
        <label htmlFor={siteKey}>{label} website</label>
        <select
          id={siteKey}
          className="input"
          value={site}
          onChange={(event) => {
            setAuditPage(0);
            select(siteKey, event.target.value);
          }}
        >
          <option value="">Choose website</option>
          {site && !sites.data?.items.some((item) => item.id === site) && (
            <option value={site}>Selected website</option>
          )}
          {sites.data?.items.map((item) => (
            <option key={item.id} value={item.id}>
              {item.initialOrigin}
            </option>
          ))}
        </select>
      </div>
      {sites.isPending && (
        <p role="status" className="muted">
          Loading websites…
        </p>
      )}
      {sites.isError && (
        <ErrorState
          message={sites.error.message}
          busy={sites.isFetching}
          retry={() => void sites.refetch()}
        />
      )}
      {(sitePage > 0 || sites.data?.hasMore) && (
        <Pagination page={sitePage} hasMore={!!sites.data?.hasMore} onChange={setSitePage} />
      )}
      <div className="field">
        <label htmlFor={slot}>{label} report</label>
        <select
          id={slot}
          className="input"
          value={id}
          disabled={!site}
          onChange={(event) => select(slot, event.target.value)}
        >
          <option value="">Choose completed audit</option>
          {id && !completed.some((job) => job.id === id) && (
            <option value={id}>Selected audit · {id.slice(0, 8)}</option>
          )}
          {completed.map((job) => (
            <option key={job.id} value={job.id}>
              {new Date(job.finishedAt ?? job.submittedAt).toLocaleString()} · {job.id.slice(0, 8)}
            </option>
          ))}
        </select>
      </div>
      {site && jobs.isError && (
        <ErrorState message={jobs.error.message} busy={jobs.isFetching} retry={() => void jobs.refetch()} />
      )}
      {site && jobs.isSuccess && !completed.length && (
        <p className="muted">No completed audits on this page.</p>
      )}
      {(auditPage > 0 || jobs.data?.hasMore) && (
        <Pagination page={auditPage} hasMore={!!jobs.data?.hasMore} onChange={setAuditPage} />
      )}
    </section>
  );
}

function UploadComparison() {
  const [before, setBefore] = useState<File>();
  const [after, setAfter] = useState<File>();
  const compare = useMutation({
    mutationFn: async ({ first, second }: { first: File; second: File }) => {
      if (first.size + second.size > 20 * 1024 * 1024)
        throw new Error('The two reports exceed the 20 MiB comparison limit.');
      const parse = async (file: File) => {
        let raw: unknown;
        try {
          raw = JSON.parse(await file.text());
        } catch {
          throw new Error(`${file.name} is not valid JSON.`);
        }
        return decodeReport(raw);
      };
      const [earlier, later] = await Promise.all([parse(first), parse(second)]);
      return {
        result: await compareUploads(earlier.raw, later.raw),
        before: earlier.report,
        after: later.report,
      };
    },
  });

  return (
    <>
      <Card className="report-section">
        <h2>Compare JSON reports</h2>
        <p className="muted">
          Choose the earlier audit first. Use the same website and similar crawl settings for a reliable
          comparison.
        </p>
        <div className="comparison-grid report-upload">
          <Input
            label="Before JSON report"
            type="file"
            accept=".json,application/json"
            disabled={compare.isPending}
            onChange={(event) => {
              setBefore(event.target.files?.[0]);
              compare.reset();
            }}
          />
          <Input
            label="After JSON report"
            type="file"
            accept=".json,application/json"
            disabled={compare.isPending}
            onChange={(event) => {
              setAfter(event.target.files?.[0]);
              compare.reset();
            }}
          />
        </div>
        <Button
          variant="primary"
          disabled={!before || !after || compare.isPending}
          onClick={() => {
            if (before && after) compare.mutate({ first: before, second: after });
          }}
        >
          {compare.isPending ? 'Comparing…' : 'Compare reports'}
        </Button>
        {compare.isError && (
          <p role="alert" className="field-error">
            {requestMessage(compare.error)}
          </p>
        )}
      </Card>
      {compare.data && <ComparisonResults {...compare.data} />}
    </>
  );
}

export function ComparisonResults({
  result,
  before,
  after,
}: {
  result: Comparison;
  before: AuditReport;
  after: AuditReport;
}) {
  const [params, setParams] = useSearchParams();
  const filter = params.get('changeStatus') ?? '';
  const rule = params.get('changeRule') ?? '';
  const terms = (params.get('changeSearch') ?? '').trim().toLowerCase();
  const selected = params.get('change') ?? '';
  const { indexed, counts, rules } = useMemo(() => {
    const counts = { NEW: 0, STILL_PRESENT: 0, RESOLVED: 0, UNVERIFIED: 0 };
    const rules = new Set<string>();
    const indexed = result.changes.map((change, index) => {
      counts[change.status]++;
      rules.add(change.key.rule);
      return {
        change,
        id: String(index + 1),
        searchText: [
          change.key.source,
          change.key.target,
          readableUrl(change.key.source),
          readableUrl(change.key.target || ''),
          change.key.qualifier,
          ruleLabel(change.key.rule),
          change.message,
        ]
          .join(' ')
          .toLowerCase(),
      };
    });
    return { indexed, counts, rules: [...rules].sort() };
  }, [result.changes]);
  const warnings = useMemo(() => coverageWarnings(before, after), [before, after]);
  const rows = useMemo(
    () =>
      indexed.filter(
        ({ change, searchText }) =>
          (!filter || change.status === filter) &&
          (!rule || change.key.rule === rule) &&
          (!terms || searchText.includes(terms)),
      ),
    [indexed, filter, rule, terms],
  );
  const pageSize = 15;
  const lastPage = Math.max(0, Math.ceil(rows.length / pageSize) - 1);
  const page = Math.min(lastPage, readPage(params.get('changePage')));
  const active = rows.find((row) => row.id === selected)?.change;
  const evidencePanel = useRef<HTMLElement>(null);
  const focusRequested = useRef(false);
  useEffect(() => {
    if (active && focusRequested.current) {
      evidencePanel.current?.focus();
      focusRequested.current = false;
    }
  }, [active, selected]);
  const beforeFinding = active && matchingFinding(before, active);
  const afterFinding = active && matchingFinding(after, active);
  const affected = new Set(active ? [active.key.source, active.key.target] : []);
  for (const finding of [beforeFinding, afterFinding]) {
    const urls = finding?.evidence?.urls;
    if (Array.isArray(urls)) for (const url of urls) if (typeof url === 'string') affected.add(url);
  }
  affected.delete('');

  function update(key: string, value: string) {
    setParams(
      (current) => {
        const next = new URLSearchParams(current);
        if (value) next.set(key, value);
        else next.delete(key);
        if (key !== 'changePage' && key !== 'change') {
          next.delete('change');
          next.delete('changePage');
        }
        return next;
      },
      { replace: key === 'changeSearch' },
    );
  }

  return (
    <>
      {result.originMismatch && (
        <Card className="coverage-warning">
          <p role="status">
            These reports are from different origins: <code>{result.originMismatch.before}</code> and{' '}
            <code>{result.originMismatch.after}</code>.
          </p>
        </Card>
      )}
      <div className="comparison-grid">
        <ReportContext label="Before" report={before} />
        <ReportContext label="After" report={after} />
      </div>
      {warnings.length > 0 && (
        <Card className="report-section coverage-warning">
          <h2>Crawl coverage differs</h2>
          <ul className="comparison-warning-list">
            {warnings.map((warning) => (
              <li key={warning}>{warning}</li>
            ))}
          </ul>
          <p>
            Review the affected URLs before treating a change in finding counts as a site-wide improvement.
          </p>
        </Card>
      )}
      <div className="insight-stats comparison-totals">
        {(Object.keys(outcomes) as ComparisonChange['status'][]).map((key) => (
          <MetricCard
            key={key}
            label={outcomes[key]}
            value={
              <>
                <span className={`outcome-${key.toLowerCase()}`}>{counts[key]}</span>
                <span className="outcome-explanation">{outcomeDetails[key]}</span>
              </>
            }
          />
        ))}
      </div>
      <Card className="report-section change-list" id="change-list" tabIndex={-1}>
        <div className="report-heading">
          <h2>Changes</h2>
          <span className="muted" role="status">
            {rows.length} of {indexed.length} changes
          </span>
        </div>
        <ComparisonDownload
          comparison={{ ...result, changes: rows.map((row) => row.change) }}
          before={before.startUrl}
          after={after.startUrl}
          warnings={warnings}
        />
        <div className="report-filters">
          <Input
            label="Search changes"
            value={params.get('changeSearch') ?? ''}
            onChange={(event) => update('changeSearch', event.target.value)}
          />
          <div className="field">
            <label htmlFor="change-status">Outcome</label>
            <select
              id="change-status"
              className="input"
              value={filter}
              onChange={(event) => update('changeStatus', event.target.value)}
            >
              <option value="">All outcomes</option>
              {Object.entries(outcomes).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </div>
          <div className="field">
            <label htmlFor="change-rule">Rule</label>
            <select
              id="change-rule"
              className="input"
              value={rule}
              onChange={(event) => update('changeRule', event.target.value)}
            >
              <option value="">All rules</option>
              {rules.map((value) => (
                <option key={value} value={value}>
                  {ruleLabel(value)}
                </option>
              ))}
            </select>
          </div>
        </div>
        {rows.length ? (
          <Table label="Audit comparison changes">
            <thead>
              <tr>
                <th scope="col">Finding</th>
                <th scope="col">Source / target</th>
                <th scope="col">Outcome</th>
              </tr>
            </thead>
            <tbody>
              {rows.slice(page * pageSize, (page + 1) * pageSize).map(({ change, id }) => (
                <tr key={id} data-selected={id === selected}>
                  <ButtonCell
                    label={ruleLabel(change.key.rule)}
                    selected={id === selected}
                    onClick={() => {
                      if (id === selected) return evidencePanel.current?.focus();
                      focusRequested.current = true;
                      update('change', id);
                    }}
                  />
                  <td>
                    <code>
                      <UrlText value={change.key.source} />
                    </code>
                    {change.key.target && (
                      <div>
                        <code>
                          <UrlText value={change.key.target} />
                        </code>
                      </div>
                    )}
                    {change.key.qualifier && (
                      <div>
                        <code>{change.key.qualifier}</code>
                      </div>
                    )}
                  </td>
                  <td>
                    <Badge
                      kind="outcome"
                      value={change.status.toLowerCase() as Lowercase<ComparisonChange['status']>}
                    />
                  </td>
                </tr>
              ))}
            </tbody>
          </Table>
        ) : (
          <EmptyState title="No matching changes">
            Adjust the filters or choose another pair of audits.
          </EmptyState>
        )}
        {lastPage > 0 && (
          <Pagination
            page={page}
            hasMore={page < lastPage}
            onChange={(target) => update('changePage', target ? String(target + 1) : '')}
          />
        )}
      </Card>
      {active && (
        <Card
          className="report-section change-evidence"
          id="comparison-evidence"
          ref={evidencePanel}
          tabIndex={-1}
        >
          <div className="report-heading">
            <h2>Before and after evidence</h2>
            <a className="text-link" href="#change-list">
              Back to changes
            </a>
          </div>
          <div className="history-actions">
            <strong>{ruleLabel(active.key.rule)}</strong>
            <Badge
              kind="outcome"
              value={active.status.toLowerCase() as Lowercase<ComparisonChange['status']>}
            />
            {active.severity && <span className="muted">{active.severity.toLowerCase()} severity</span>}
          </div>
          <p>{active.message}</p>
          <p className="muted">{outcomeDetails[active.status]}</p>
          <div className="comparison-grid">
            <EvidenceSide label="Before" report={before} finding={beforeFinding} urls={affected} />
            <EvidenceSide label="After" report={after} finding={afterFinding} urls={affected} />
          </div>
        </Card>
      )}
    </>
  );
}

function ButtonCell({ label, selected, onClick }: { label: string; selected: boolean; onClick: () => void }) {
  return (
    <td>
      <Button className="finding-select" aria-pressed={selected} onClick={onClick}>
        {label}
      </Button>
    </td>
  );
}

function ReportContext({ label, report }: { label: string; report: AuditReport }) {
  return (
    <Card className="report-section report-side">
      <div className="report-heading">
        <h2>{label}</h2>
        <JobTime value={report.finishedAt ?? null} />
      </div>
      <code>
        <UrlText value={report.startUrl} />
      </code>
      <dl className="report-counts summary-strip">
        <div>
          <dt>Findings</dt>
          <dd>{report.findings.length}</dd>
        </div>
        <div>
          <dt>Fetched</dt>
          <dd>{report.coverage.urls.filter((url) => url.state === 'FETCHED').length}</dd>
        </div>
        <div>
          <dt>Discovered</dt>
          <dd>{report.coverage.discoveredUrls}</dd>
        </div>
        <div>
          <dt>Page limit</dt>
          <dd>{report.configuration?.maxPages ?? 'unknown'}</dd>
        </div>
      </dl>
      {report.configuration && (
        <details>
          <summary>Recorded settings</summary>
          <EvidenceValues values={report.configuration} />
        </details>
      )}
    </Card>
  );
}

function matchingFinding(report: AuditReport, { key }: ComparisonChange) {
  return report.findings.find(
    ({ key: candidate }) =>
      candidate.rule === key.rule &&
      comparableUrl(candidate.source) === comparableUrl(key.source) &&
      (candidate.target ?? '') === key.target &&
      (candidate.qualifier ?? '') === key.qualifier,
  );
}

function EvidenceSide({
  label,
  report,
  finding,
  urls,
}: {
  label: string;
  report: AuditReport;
  finding?: AuditFinding;
  urls: Set<string>;
}) {
  const observations = useMemo(
    () => new Map(report.coverage.urls.map((url) => [comparableUrl(url.url), url])),
    [report.coverage.urls],
  );
  return (
    <section className="report-section" aria-label={`${label} evidence`}>
      <h3>{label}</h3>
      <p>{finding?.message ?? 'No matching finding recorded.'}</p>
      {finding?.evidence && <EvidenceValues values={finding.evidence} />}
      {[...urls].map((url, index) => {
        const observation = observations.get(comparableUrl(url));
        return (
          <details key={url} className="observation" open={index < 2}>
            <summary>
              <code>
                <UrlText value={url} />
              </code>
            </summary>
            <p>
              {observation ? coverageLabels[observation.state] : 'Outside observed coverage'}
              {observation?.statusCode != null && (
                <>
                  {' '}
                  · <code>HTTP {observation.statusCode}</code>
                </>
              )}
            </p>
            {observation?.fetchError && <p>{observation.fetchError}</p>}
            {observation?.redirectLocation && <EvidenceValues values={observation.redirectLocation} />}
            {observation?.html && <EvidenceValues values={observation.html} />}
          </details>
        );
      })}
    </section>
  );
}
