import { useState } from 'react';
import type { AuditFinding, AuditReport } from '../../api/reports';
import { Button } from '../../components/ui';
import { buildRecommendation, recommendationText, type Recommendation } from './recommendation';

export function RecommendationPanel({ finding, report }: { finding: AuditFinding; report: AuditReport }) {
  const r = buildRecommendation(finding, report);
  return (
    <section className="recommendation">
      <h3>{r.mode === 'verify' ? 'How to verify' : 'Recommended action'}</h3>
      <p>{r.action}</p>
      <details>
        <summary>{r.mode === 'verify' ? 'Evidence checks' : 'Remediation steps'} and verification</summary>
        <p>
          {r.explanation} {r.impact}
        </p>
        {r.context.map((line) => (
          <p className="muted" key={line}>
            {line}
          </p>
        ))}
        <ol>
          {r.steps.map((step) => (
            <li key={step}>{step}</li>
          ))}
        </ol>
        <h4>Verification</h4>
        {r.verification.map((step) => (
          <p key={step}>{step}</p>
        ))}
        {r.caveats.map((note) => (
          <p key={note} className="muted">
            {note}
          </p>
        ))}
      </details>
      <CopyRecommendation key={JSON.stringify(finding.key)} value={r} />
    </section>
  );
}

function CopyRecommendation({ value }: { value: Recommendation }) {
  const [state, setState] = useState<'ready' | 'copied' | 'manual'>('ready');
  async function copy() {
    try {
      await navigator.clipboard.writeText(recommendationText(value));
      setState('copied');
    } catch {
      setState('manual');
    }
  }
  return (
    <div>
      <Button onClick={() => void copy()}>Copy recommendation</Button>
      <span role="status">{state === 'copied' && ' Copied'}</span>
      {state === 'manual' && (
        <label className="field">
          Clipboard unavailable. Select and copy the recommendation below.
          <textarea
            className="input"
            rows={6}
            readOnly
            onFocus={(e) => e.target.select()}
            value={recommendationText(value)}
          />
        </label>
      )}
    </div>
  );
}
