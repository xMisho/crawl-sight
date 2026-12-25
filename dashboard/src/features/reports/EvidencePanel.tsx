import { UrlText } from './UrlText';
import { useReportView } from './views';
import { FileSearch } from 'lucide-react';
import type { Ref } from 'react';
import { RecommendationPanel } from './RecommendationPanel';
import type { AuditFinding, AuditReport, CoverageEntry } from '../../api/reports';
import { Button, Card } from '../../components/ui';
import { ruleLabel } from './guidance';
import { coverageLabels } from './ReportCoverage';

export function EvidenceValues({ values }: { values: Record<string, unknown> }) {
  return (
    <dl className="evidence-values">
      {Object.entries(values).map(([label, value]) => (
        <div key={label}>
          <dt className="muted">{label.replace(/([a-z])([A-Z])/g, '$1 $2').replaceAll('_', ' ')}</dt>
          <dd>
            {label === 'canonicalDeclarations' && Array.isArray(value) && !value.length ? (
              'No canonical declarations found.'
            ) : typeof value === 'object' && value !== null ? (
              <pre>{JSON.stringify(value, null, 2)}</pre>
            ) : value === '' ? (
              'Blank'
            ) : value === null || value === undefined ? (
              'Not recorded'
            ) : (
              <code>{String(value)}</code>
            )}
          </dd>
        </div>
      ))}
    </dl>
  );
}

export function EvidencePanel({
  finding,
  coverage,
  report,
  panelRef,
  priority,
}: {
  priority?: string;
  finding?: AuditFinding;
  report: AuditReport;
  coverage: Map<string, CoverageEntry>;
  panelRef: Ref<HTMLElement>;
}) {
  const { switchView } = useReportView();
  const affected = new Set<string>();
  if (finding) {
    affected.add(finding.key.source);
    if (finding.key.target) affected.add(finding.key.target);
    const urls = finding.evidence?.urls;
    if (Array.isArray(urls)) {
      for (const url of urls) if (typeof url === 'string') affected.add(url);
    }
  }

  return (
    <Card
      ref={panelRef}
      className="report-section evidence-panel"
      aria-labelledby="evidence-heading"
      tabIndex={-1}
    >
      <h2 id="evidence-heading">Finding evidence</h2>
      {!finding ? (
        <div className="evidence-placeholder">
          <FileSearch size={28} />
          <p>Select a matching finding to inspect its evidence.</p>
        </div>
      ) : (
        <>
          <h3>{ruleLabel(finding.key.rule)}</h3>
          <p>{finding.message}</p>
          <div className="history-actions">
            {priority && (
              <Button onClick={() => switchView('Action Plan', undefined, finding.key.rule)}>
                Review {priority} issue
              </Button>
            )}
            <Button onClick={() => switchView('URL Explorer', finding.key.source)}>Inspect source URL</Button>
          </div>
          {finding.key.qualifier && (
            <p className="muted">
              Qualifier <code>{finding.key.qualifier}</code>
            </p>
          )}
          <RecommendationPanel finding={finding} report={report} />
          <h3>URL observations</h3>
          {affected.size > 15 && (
            <p>Showing the first 15 affected URLs. The complete list appears in the evidence below.</p>
          )}
          {[...affected].slice(0, 15).map((url) => {
            const observation = coverage.get(url);
            return (
              <details key={url} className="observation" open={url === finding.key.source}>
                <summary>
                  <code>
                    <UrlText value={url} />
                  </code>
                </summary>
                <p>
                  Recorded URL · <code dir="ltr">{url}</code>
                </p>
                <p>
                  {observation ? coverageLabels[observation.state] : 'Outside observed crawl coverage'}
                  {observation?.statusCode != null && (
                    <>
                      {' '}
                      · <code>HTTP {observation.statusCode}</code>
                    </>
                  )}
                </p>
                {observation?.fetchError && <p>{observation.fetchError}</p>}
                {observation?.xRobotsTags != null && (
                  <EvidenceValues values={{ xRobotsTags: observation.xRobotsTags }} />
                )}
                {observation?.redirectLocation && <EvidenceValues values={observation.redirectLocation} />}
                {observation?.html && <EvidenceValues values={observation.html} />}
              </details>
            );
          })}
          {finding.evidence && Object.keys(finding.evidence).length > 0 && (
            <EvidenceValues values={finding.evidence} />
          )}
        </>
      )}
    </Card>
  );
}
