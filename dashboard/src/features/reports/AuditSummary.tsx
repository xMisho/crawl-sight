import { useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';
import { ArrowUpRight, Files, Flag, ListChecks, ScanSearch, type LucideIcon } from 'lucide-react';
import { isUnverified, type AuditReport } from '../../api/reports';
import { Button, Card } from '../../components/ui';
import { defaults, levels, type Issue, visibleIssues } from './actionPlan';
import { categoryLabel, ruleLabel } from './guidance';
import { indexability } from './explorer';
import { buildRecommendation } from './recommendation';
import { useReportView } from './views';
import { coverageLabels } from './ReportCoverage';

export function summarizeFindings(report: AuditReport, issues?: Issue[]) {
  const byRule = new Map(issues?.map((issue) => [issue.rule, issue]));
  const urls = new Set<string>();
  const categories = new Map<string, number>();
  const severity = { HIGH: 0, MEDIUM: 0, LOW: 0, INFO: 0, UNKNOWN: 0 };
  let unverified = 0;
  let incomplete = false;
  for (const finding of report.findings) {
    const issue = byRule.get(finding.key.rule);
    const group = finding.evidence?.urls;
    if (issue?.groupedUrls || (!issue && Array.isArray(group))) {
      if (!Array.isArray(group) || !group.length) incomplete = true;
      if (Array.isArray(group))
        for (const url of group) {
          if (typeof url === 'string' && url) urls.add(url);
          else incomplete = true;
        }
    } else if (finding.key.source) urls.add(finding.key.source);
    else incomplete = true;
    const key = categoryLabel(finding.category ?? 'UNKNOWN');
    categories.set(key, (categories.get(key) ?? 0) + 1);
    severity[finding.severity ?? 'UNKNOWN']++;
    if (isUnverified(finding)) unverified++;
  }
  const states = new Map<string, number>();
  for (const entry of report.coverage.urls) {
    const label = entry.state === 'FETCHED' ? indexability(entry) : coverageLabels[entry.state];
    states.set(label, (states.get(label) ?? 0) + 1);
  }
  return {
    urls: urls.size,
    incomplete,
    unverified,
    severity,
    states: [...states],
    categories: [...categories].sort((a, b) => b[1] - a[1]),
  };
}

function Metric({
  label,
  value,
  hint,
  icon: Icon,
}: {
  label: string;
  value: string | number;
  hint: string;
  icon: LucideIcon;
}) {
  return (
    <Card className="audit-metric">
      <div>
        <Icon aria-hidden="true" size={16} />
        {label}
      </div>
      <strong>{value}</strong>
      <small>{hint}</small>
    </Card>
  );
}

function Bars({ title, entries, note }: { title: string; entries: [string, number][]; note?: string }) {
  const total = entries.reduce((n, [, count]) => n + count, 0);
  return (
    <Card className="audit-chart">
      <h2>{title}</h2>
      {total ? (
        <dl>
          {entries.map(([label, count]) => (
            <div key={label} data-state={label}>
              <dt>{label}</dt>
              <dd>
                <span aria-hidden="true">
                  <i style={{ width: (count / total) * 100 + '%' }} />
                </span>
                {count}
              </dd>
            </div>
          ))}
        </dl>
      ) : (
        <p className="muted">No observations recorded.</p>
      )}
      {note && <small>{note}</small>}
    </Card>
  );
}

export function AuditSummary({
  report,
  issues,
  fetched,
  pending,
  retry,
}: {
  report: AuditReport;
  issues?: Issue[];
  fetched: number;
  pending: boolean;
  retry: () => void;
}) {
  const [params] = useSearchParams();
  const { switchView } = useReportView();
  const data = useMemo(() => summarizeFindings(report, issues), [report, issues]);
  const total = report.findings.length;
  const discovered = report.coverage.discoveredUrls;
  const first = useMemo(() => issues && visibleIssues(issues, defaults)[0], [issues]);
  const sample = first && report.findings[first.sampleIndex];
  const recommendation = useMemo(
    () => (sample && sample.key.rule === first?.rule ? buildRecommendation(sample, report) : undefined),
    [sample, first, report],
  );
  const segments = Object.entries(data.severity).filter(([, n]) => n > 0);
  if (!fetched && !total)
    return (
      <Card>
        <p>
          There is no page evidence to summarize. Review the URL Explorer for fetch errors and blocked
          requests.
        </p>
      </Card>
    );
  return (
    <>
      <div className="audit-metrics">
        <Metric
          label="Crawl coverage"
          icon={ScanSearch}
          value={fetched + ' / ' + discovered}
          hint="Fetched / discovered URLs"
        />
        <Metric
          label="Total findings"
          icon={ListChecks}
          value={total}
          hint={total - data.unverified + ' confirmed · ' + data.unverified + ' unverified'}
        />
        <Metric
          label="Affected URLs"
          icon={Files}
          value={data.urls || (data.incomplete ? '—' : 0)}
          hint={data.incomplete ? 'Partial URL evidence' : 'Distinct URLs in findings'}
        />
        <Card className="audit-metric">
          <div>
            <Flag aria-hidden="true" size={16} />
            Issues by priority
          </div>
          {issues ? (
            <dl className="priority-mini">
              {levels.map((level) => (
                <div key={level} data-priority={level}>
                  <dt>{level}</dt>
                  <dd>{issues.filter((i) => i.priority === level).length}</dd>
                </div>
              ))}
            </dl>
          ) : pending ? (
            <small>Loading priorities…</small>
          ) : (
            <Button onClick={retry}>Retry priorities</Button>
          )}
        </Card>
      </div>
      {first && (
        <section className="next-action" data-priority={first.priority} aria-label="First issue to review">
          <span className="plan-badge">{first.priority}</span>
          <div>
            <h2>{ruleLabel(first.rule)}</h2>
            <p>
              {first.unverifiedCount > 0 ? 'Verify incomplete evidence before making changes. ' : ''}
              {params.has('finding') ? first.rationale : (recommendation?.action ?? first.rationale)}
            </p>
          </div>
          <Button onClick={() => switchView('Action Plan', undefined, first.rule)}>
            Review issue <ArrowUpRight />
          </Button>
        </section>
      )}
      {issues && total > 0 && !issues.length && (
        <p className="coverage-limit">No priorities recorded for these findings.</p>
      )}
      <details className="evidence-guide">
        <summary>How to read these results</summary>
        <p>
          Severity describes potential impact. Priority combines evidence and scope to help you decide what to
          fix first, from P1 to P4. Check unverified findings before acting.
        </p>
        <p>
          Indexability describes whether a URL appears eligible for search results. A canonical identifies the
          preferred URL. Hreflang links language or regional alternatives.
        </p>
        <p>
          Inspect a finding for evidence, use the Action Plan for repair steps, then choose Exports for a
          client report.
        </p>
      </details>
      <div className="audit-charts">
        <Card className="audit-chart">
          <h2>Findings by severity</h2>
          <div className="severity-summary">
            <svg viewBox="0 0 100 100" aria-hidden="true">
              <circle cx="50" cy="50" r="41" stroke="var(--border)" />
              {segments.map(([key, n], i) => (
                <circle
                  key={key}
                  cx="50"
                  cy="50"
                  r="41"
                  pathLength="100"
                  stroke={key === 'UNKNOWN' ? 'var(--text)' : 'var(--severity-' + key.toLowerCase() + ')'}
                  strokeDasharray={(n / total) * 100 + ' 100'}
                  transform="rotate(-90 50 50)"
                  strokeDashoffset={(-segments.slice(0, i).reduce((sum, [, v]) => sum + v, 0) / total) * 100}
                />
              ))}
              <text x="50" y="55" textAnchor="middle">
                {total}
              </text>
            </svg>
            <dl>
              {Object.entries(data.severity)
                .filter(([key, n]) => key !== 'UNKNOWN' || n)
                .map(([key, n]) => (
                  <div key={key}>
                    <dt>
                      <i className={'severity-' + key.toLowerCase()} />
                      {key[0] + key.slice(1).toLowerCase()}
                    </dt>
                    <dd>{n}</dd>
                  </div>
                ))}
            </dl>
          </div>
        </Card>
        <Bars title="Findings by category" entries={data.categories} />
        <Bars
          title="Indexability & fetch status"
          entries={data.states}
          note="Eligibility reflects crawl evidence only."
        />
      </div>
    </>
  );
}
