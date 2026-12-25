import { UrlText } from './UrlText';
import { useReportView } from './views';
import { useNavigate, useSearchParams } from 'react-router-dom';
import { RecommendationPanel } from './RecommendationPanel';
import { useEffect, useMemo, useRef, useState } from 'react';
import { ChevronDown } from 'lucide-react';
import { requestMessage } from '../../api/client';
import { isUnverified, type AuditReport } from '../../api/reports';
import { Button, Card, EmptyState, ErrorState, Input, Pagination, Skeleton } from '../../components/ui';
import { EvidenceValues } from './EvidencePanel';
import { categoryLabel, ruleDescription, ruleLabel } from './guidance';
import {
  affectedUrls,
  defaults,
  labels,
  levels,
  type Issue,
  useActionPlan,
  visibleIssues,
} from './actionPlan';

type Context = { report: AuditReport; explore: (url: string) => void };
const pageSize = 10;

function Details({ issue, report, explore }: Context & { issue: Issue }) {
  const [page, setPage] = useState(0);
  const detail = useRef<HTMLDivElement>(null);
  const { selectedRule } = useReportView();
  useEffect(() => {
    if (selectedRule === issue.rule) detail.current?.focus();
  }, [selectedRule, issue.rule]);
  const [params] = useSearchParams();
  const navigate = useNavigate();
  const urls = useMemo(() => affectedUrls(report.findings, issue), [report, issue]);
  const sample = report.findings[issue.sampleIndex];
  return (
    <div ref={detail} tabIndex={-1} className="plan-detail report-section">
      <h3>Why {issue.priority}?</h3>
      <p>{issue.rationale}</p>
      <p className="muted">
        {issue.rule} · {categoryLabel(issue.category ?? 'UNKNOWN')} · Severity{' '}
        {issue.severities.join(', ') || 'unknown'}
        {' · '}
        {issue.findingCount} {issue.findingCount === 1 ? 'finding' : 'findings'} · {issue.unverifiedCount}{' '}
        unverified
      </p>
      {issue.eligibleCount != null && (
        <p>
          {issue.affectedCount} of {issue.eligibleCount} {issue.population} ({issue.affectedPercent}%)
        </p>
      )}
      {issue.limitations.map((note) => (
        <p className="coverage-limit" key={note}>
          {note}
        </p>
      ))}
      <div className="report-heading">
        <h3>Representative evidence</h3>
        <Button
          onClick={() => {
            const next = new URLSearchParams(params);
            ['q', 'url', 'category', 'severity', 'outcome', 'page', 'finding'].forEach((key) =>
              next.delete(key),
            );
            next.set('rule', issue.rule);
            void navigate({ search: next.toString(), hash: '#findings-heading' });
          }}
        >
          View matching findings
        </Button>
      </div>
      {sample && sample.key.rule === issue.rule ? (
        <>
          <p>
            {isUnverified(sample) ? 'Unverified' : 'Observed'} · {issue.sampleMessage}
          </p>
          <EvidenceValues
            values={{
              source: sample.key.source,
              ...(sample.key.target ? { target: sample.key.target } : {}),
              ...Object.fromEntries(Object.entries(sample.evidence ?? {}).filter(([key]) => key !== 'urls')),
            }}
          />
          {issue.findingCount > 1 && (
            <p className="muted">
              Guidance applies to this example. Check each URL before applying changes across the group.
            </p>
          )}
          <RecommendationPanel finding={sample} report={report} />
        </>
      ) : (
        <p>No representative evidence recorded.</p>
      )}
      <h3>Affected URLs</h3>
      {urls.length === 0 && <p>URL details were not recorded.</p>}
      {urls.slice(page * pageSize, (page + 1) * pageSize).map((url) => (
        <button className="crawl-link" key={url} onClick={() => explore(url)}>
          <UrlText value={url} /> <span>· Open in URL Explorer</span>
        </button>
      ))}
      {urls.length > pageSize && (
        <Pagination page={page} hasMore={(page + 1) * pageSize < urls.length} onChange={setPage} />
      )}
    </div>
  );
}

export default function ActionPlanPage({ id, report, explore }: Context & { id: string }) {
  const query = useActionPlan(id);
  const { selectedRule } = useReportView();
  const [filters, setFilters] = useState({ ...defaults, search: selectedRule ?? '' });
  const [page, setPage] = useState(0);
  const [open, expand] = useState(selectedRule ?? '');
  function change(key: keyof typeof defaults, value: string) {
    setFilters((previous) => ({ ...previous, [key]: value }));
    setPage(0);
    expand('');
  }
  if (query.isPending)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  if (query.isError)
    return (
      <Card>
        <ErrorState
          message={requestMessage(query.error, 'report')}
          busy={query.isFetching}
          retry={() => void query.refetch()}
        />
      </Card>
    );
  const { issues, limitations } = query.data;
  const rows = visibleIssues(issues, filters);
  const categories = [...new Set(issues.map((i) => i.category ?? 'UNKNOWN'))].sort();
  const severities = [...new Set(issues.flatMap((i) => (i.severities.length ? i.severities : ['UNKNOWN'])))];
  return (
    <Card className="report-section action-plan">
      <h2>SEO Action Plan</h2>
      <p className="muted">
        Counts show issues by priority. Expand an issue to see its evidence and affected URLs.
      </p>
      {issues.length > 0 && (
        <div className="plan-counts">
          {levels.map((level) => (
            <div key={level} data-priority={level}>
              <span className="plan-badge">{level}</span> <span>{labels[level]}</span>
              <strong>{issues.filter((i) => i.priority === level).length}</strong>
            </div>
          ))}
        </div>
      )}
      {limitations.length > 0 && <p className="coverage-limit">{limitations.join(' ')}</p>}
      {issues.length === 0 ? (
        <EmptyState title="No issues recorded">
          Only observed findings can be prioritized. Missing evidence leaves checks unresolved.
        </EmptyState>
      ) : (
        <>
          <div className="history-actions" role="group" aria-label="Priority">
            {['', ...levels].map((level) => (
              <Button
                key={level}
                aria-pressed={filters.priority === level}
                onClick={() => change('priority', level)}
              >
                {level || 'All'}
              </Button>
            ))}
          </div>
          <div className="analysis-controls">
            <Input
              label="Search issues"
              type="search"
              placeholder="Issue name or rule ID"
              value={filters.search}
              onChange={(e) => change('search', e.target.value)}
            />
            <label className="field">
              Severity
              <select
                className="input"
                value={filters.severity}
                onChange={(e) => change('severity', e.target.value)}
              >
                <option value="">All severities</option>
                {severities.map((value) => (
                  <option key={value}>{value}</option>
                ))}
              </select>
            </label>
            <label className="field">
              SEO category
              <select
                className="input"
                value={filters.category}
                onChange={(e) => change('category', e.target.value)}
              >
                <option value="">All categories</option>
                {categories.map((value) => (
                  <option key={value} value={value}>
                    {categoryLabel(value)}
                  </option>
                ))}
              </select>
            </label>
            <label className="field">
              Sort issues
              <select className="input" value={filters.sort} onChange={(e) => change('sort', e.target.value)}>
                <option value="priority">Priority first</option>
                <option value="affected">Most affected URLs</option>
              </select>
            </label>
          </div>
          <div className="report-heading">
            <p className="muted" role="status">
              {rows.length} of {issues.length} issues
            </p>
            {!!rows.length && filters.search && (
              <Button
                onClick={() => {
                  setFilters(defaults);
                  setPage(0);
                  expand('');
                }}
              >
                Clear filters
              </Button>
            )}
          </div>
          {!rows.length && (
            <EmptyState title="No matching issues">
              <Button onClick={() => setFilters(defaults)}>Clear filters</Button>
            </EmptyState>
          )}
          <div className="issue-list">
            {rows.slice(page * pageSize, (page + 1) * pageSize).map((issue) => (
              <div className="plan-item" key={issue.rule} data-priority={issue.priority}>
                <button
                  className="plan-row"
                  aria-expanded={open === issue.rule}
                  onClick={() => expand(open === issue.rule ? '' : issue.rule)}
                >
                  <strong className="plan-badge">{issue.priority}</strong>
                  <span>
                    <strong>{ruleLabel(issue.rule)}</strong>
                    <span className="muted">{ruleDescription(issue.rule)}</span>
                    {issue.unverifiedCount > 0 && (
                      <span className="coverage-limit">{issue.unverifiedCount} unverified</span>
                    )}
                  </span>
                  <span>
                    <strong>{issue.affectedCount || '—'}</strong>
                    <span className="muted">{issue.affectedCount === 1 ? 'URL' : 'URLs'}</span>
                  </span>
                  <ChevronDown size={17} aria-hidden="true" />
                </button>
                {open === issue.rule && <Details issue={issue} report={report} explore={explore} />}
              </div>
            ))}
          </div>
          {rows.length > pageSize && (
            <Pagination
              page={page}
              hasMore={(page + 1) * pageSize < rows.length}
              onChange={(target) => {
                setPage(target);
                expand('');
              }}
            />
          )}
        </>
      )}
    </Card>
  );
}
