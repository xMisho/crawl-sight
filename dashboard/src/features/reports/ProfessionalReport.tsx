import { UrlText } from './UrlText';
import { useMemo } from 'react';
import type { AuditReport } from '../../api/reports';
import { requestMessage } from '../../api/client';
import { Button, Card, ErrorState, Input, Skeleton } from '../../components/ui';
import { labels, useActionPlan } from './actionPlan';
import { buildProfessionalReport, type ReportDetails } from './professional';
import './professional.css';

const metrics = {
  eligible: 'Eligible',
  noindex: 'Noindex',
  redirects: 'Redirects',
  clientErrors: 'HTTP 4xx',
  serverErrors: 'HTTP 5xx',
  unknown: 'Undetermined',
  blocked: 'Robots blocked',
  unvisited: 'Unvisited',
  failed: 'Fetch failures',
};

function countText(count: number, label: string) {
  return count + ' ' + label + (count === 1 ? '' : 's');
}

function date(value?: string | null) {
  return value && Number.isFinite(Date.parse(value))
    ? new Date(value).toISOString().slice(0, 19).replace('T', ' ') + ' UTC'
    : 'Not recorded';
}

export default function ProfessionalReport({
  id,
  report,
  details,
  update,
}: {
  id: string;
  report: AuditReport;
  details: ReportDetails;
  update: (next: ReportDetails) => void;
}) {
  const query = useActionPlan(id);
  const model = useMemo(
    () => query.data && buildProfessionalReport(report, query.data),
    [report, query.data],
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
  if (!model)
    return (
      <Card>
        <Skeleton />
      </Card>
    );
  const data = { ...model, client: details.client.trim(), website: details.website.trim() };
  const first = data.actions[0];
  return (
    <>
      <Card className="report-section report-options">
        <h2>Report details</h2>
        <div className="report-filters">
          <Input
            label="Client name"
            maxLength={120}
            value={details.client}
            onChange={(e) => update({ ...details, client: e.target.value })}
          />
          <Input
            label="Website name"
            maxLength={120}
            value={details.website}
            onChange={(e) => update({ ...details, website: e.target.value })}
          />
          <Button variant="primary" onClick={() => window.print()}>
            Print report
          </Button>
        </div>
        <p className="muted">
          Names stay in this open audit only. Check URLs for sensitive information before sharing.
        </p>
      </Card>
      <article className="professional" aria-label="Professional SEO report">
        <header>
          <p className="pro-label">CrawlSight · Technical SEO audit</p>
          <h2>{data.website || <UrlText value={data.startUrl} />}</h2>
          {data.client && (
            <p>
              Prepared for <strong>{data.client}</strong>
            </p>
          )}
          {data.website && (
            <p>
              <UrlText value={data.startUrl} />
            </p>
          )}
          <p className="muted">
            Started {date(data.startedAt)} · Finished {date(data.finishedAt)}
          </p>
        </header>
        <section>
          <h3>01 / Executive summary</h3>
          <p>
            <strong>
              {data.fetched} of {data.discovered} discovered URLs fetched
            </strong>{' '}
            · {countText(data.findings - data.unverified, 'confirmed finding')}
            {' · '}
            {countText(data.unverified, 'unverified check')}.
          </p>
          {data.insights.map((line) => (
            <p key={line}>{line}</p>
          ))}
          {data.boundaries.map((line) => (
            <p className="muted" key={line}>
              {line}
            </p>
          ))}
          <h4>Priority distribution · {countText(data.actions.length, 'distinct issue')}</h4>
          <div className="pro-grid">
            {data.priorities.map(({ level, count }) => (
              <div key={level} data-level={level}>
                <strong>{count}</strong>
                {level} · {labels[level]}
              </div>
            ))}
          </div>
          {first ? (
            <>
              <h4>Key findings in priority order</h4>
              <ol>
                {data.actions.slice(0, 3).map((a) => (
                  <li key={a.rule}>
                    <strong>{a.title}</strong> · {a.priority}
                    {' · '}
                    {countText(a.affectedCount, 'affected URL')}
                    {a.unverifiedCount > 0 && ' · verification required'}
                  </li>
                ))}
              </ol>
            </>
          ) : (
            <p>
              {data.findings
                ? 'No priority assignments available.'
                : 'No findings recorded within the observed scope.'}
            </p>
          )}
          <h4>Indexability and technical status</h4>
          <dl className="pro-status">
            {Object.entries(data.health).map(([key, count]) => (
              <div key={key}>
                <dt>{metrics[key as keyof typeof metrics]}</dt>
                <dd>{count}</dd>
              </div>
            ))}
          </dl>
          {Object.entries(data.unknownReasons).map(([reason, count]) => (
            <p key={reason}>
              Undetermined · {reason} · {count}
            </p>
          ))}
          <p className="muted">
            Eligibility reflects observed HTML and directives. Actual search engine indexing is unknown.
          </p>
          {data.notes.length > 0 && (
            <aside>
              <h4>Evidence limitations</h4>
              <ul>
                {data.notes.map((note) => (
                  <li key={note}>{note}</li>
                ))}
              </ul>
            </aside>
          )}
        </section>
        {first && (
          <>
            <section>
              <h3>02 / Detailed SEO analysis</h3>
              {data.sections.map((section) => (
                <div key={section.name}>
                  <h4>{section.name}</h4>
                  {section.indexes.map((index) => {
                    const a = data.actions[index];
                    return (
                      <div className="pro-item" key={a.rule}>
                        <strong>
                          #{index + 1} · {a.title}
                        </strong>
                        <p className="muted">
                          {countText(a.findingCount, 'finding')} · {a.unverifiedCount} unverified ·{' '}
                          {countText(a.affectedCount, 'affected URL')}
                        </p>
                        <p>
                          {a.unverifiedCount === a.findingCount
                            ? 'This check remains unverified.'
                            : a.explanation}
                        </p>
                        <p>{a.rationale}</p>
                        {a.limitations.map((note) => (
                          <p key={note}>{note}</p>
                        ))}
                      </div>
                    );
                  })}
                </div>
              ))}
            </section>
            <section>
              <h3>03 / Remediation roadmap</h3>
              <p>
                Guidance uses the current recommendation registry and one representative finding per issue.
                Check each URL before applying changes. The Action Plan contains the full recorded URL lists.
              </p>
              {data.actions.map(({ rule, title, priority, urls, affectedCount, example: r }, index) => (
                <div className="pro-item" key={rule}>
                  <h4>
                    #{index + 1} · {priority} · {title}
                  </h4>
                  <p className="muted">
                    Affected URLs · {urls.length} of {affectedCount} shown
                  </p>
                  {urls.map((url) => (
                    <div className="pro-url" key={url}>
                      <UrlText value={url} />
                    </div>
                  ))}
                  {r ? (
                    <>
                      <p>
                        <strong>{r.mode === 'verify' ? 'Evidence check' : 'Recommended action'}</strong> ·{' '}
                        {r.action}
                      </p>
                      <p className="pro-url">
                        Example · <UrlText value={r.source} />
                        {r.target && (
                          <>
                            {' '}
                            → <UrlText value={r.target} />
                          </>
                        )}
                      </p>
                      {r.context.length > 0 && <p className="muted">{r.context.join(' · ')}</p>}
                      <ol>
                        {r.steps.map((step) => (
                          <li key={step}>{step}</li>
                        ))}
                      </ol>
                      <p>
                        <strong>Verification</strong> · {r.verification.join(' ')}
                      </p>
                      <p className="muted">{r.caveats.join(' ')}</p>
                    </>
                  ) : (
                    <p>Representative evidence unavailable. Verify the finding before making changes.</p>
                  )}
                </div>
              ))}
            </section>
          </>
        )}
      </article>
    </>
  );
}
