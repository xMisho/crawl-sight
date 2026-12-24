import { auditStamp, pdfBasename } from './pdfFilename';
import { useEffect, useRef, useState } from 'react';
import { Link } from 'react-router-dom';
import { Button, Card, ErrorState, Input, Skeleton } from '../../components/ui';
import { requestMessage } from '../../api/client';
import { levels, useActionPlan } from '../reports/actionPlan';
import { datasets, type AuditExport, type ComparisonExport, type Dataset, type ExportRequest } from './data';

function Download({ request, name }: { request: ExportRequest; name: string }) {
  const worker = useRef<Worker | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  useEffect(() => () => worker.current?.terminate(), []);
  function finish(message = '') {
    worker.current?.terminate();
    worker.current = null;
    setBusy(false);
    setError(message);
  }
  function start() {
    if (worker.current) return;
    setBusy(true);
    setError('');
    try {
      const task = new Worker(new URL('./exportWorker.ts', import.meta.url), { type: 'module' });
      worker.current = task;
      task.onerror = () => finish('Export failed. Retry with a smaller dataset.');
      task.onmessage = ({ data }) => {
        if (data.error) return finish(data.error);
        const url = URL.createObjectURL(data.file);
        const link = document.createElement('a');
        link.href = url;
        link.download = name + '.' + request.format;
        link.click();
        setTimeout(() => URL.revokeObjectURL(url), 1000);
        finish();
      };
      task.postMessage(request);
    } catch {
      finish('Unable to start the export worker.');
    }
  }
  return (
    <div aria-live="polite">
      <Button variant="primary" onClick={start} disabled={busy}>
        {busy ? 'Generating…' : 'Download ' + request.format.toUpperCase()}
      </Button>
      {busy && <Button onClick={() => finish()}>Cancel export</Button>}
      {error && (
        <p role="alert" className="field-error">
          {error}
        </p>
      )}
    </div>
  );
}

export function ComparisonDownload(props: Omit<ComparisonExport, 'format'>) {
  const [format, setFormat] = useState<'csv' | 'json'>('csv');
  return (
    <div className="history-actions">
      <label className="field">
        Comparison export
        <select className="input" value={format} onChange={(e) => setFormat(e.target.value as typeof format)}>
          <option value="csv">CSV</option>
          <option value="json">JSON</option>
        </select>
      </label>
      <Download request={{ ...props, format }} name="audit-comparison" />
      <span className="muted">All {props.comparison.changes.length} matching changes</span>
    </div>
  );
}

export default function ExportPanel({
  report,
  id,
  details,
  update,
}: Pick<AuditExport, 'report' | 'details'> & {
  id: string;
  update: (details: AuditExport['details']) => void;
}) {
  const query = useActionPlan(id);
  const [format, setFormat] = useState<AuditExport['format']>('pdf');
  const [includeStamp, setIncludeStamp] = useState(false);
  const [dataset, setDataset] = useState<Dataset>('Prioritized issues');
  const [priority, setPriority] = useState('');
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
  const stamp = auditStamp(report.finishedAt, report.startedAt);
  const name =
    format === 'pdf'
      ? pdfBasename(details.website, report.startUrl, includeStamp ? stamp : '')
      : 'audit-' + id + '-advanced';
  const filter = format !== 'pdf' && (format !== 'csv' || datasets.slice(0, 3).includes(dataset));
  return (
    <Card className="report-section audit-export">
      <h2>Export audit</h2>
      <div className="report-filters">
        <label className="field">
          Export format
          <select
            className="input"
            value={format}
            onChange={(e) => setFormat(e.target.value as typeof format)}
          >
            <option value="pdf">PDF · Professional report</option>
            <option value="xlsx">Excel · Workbook</option>
            <option value="csv">CSV · Single dataset</option>
            <option value="json">JSON · Enriched audit</option>
          </select>
        </label>
        {format === 'csv' && (
          <label className="field">
            Dataset
            <select className="input" value={dataset} onChange={(e) => setDataset(e.target.value as Dataset)}>
              {datasets.map((d) => (
                <option key={d}>{d}</option>
              ))}
            </select>
          </label>
        )}
        {filter && (
          <label className="field">
            Issue priority
            <select className="input" value={priority} onChange={(e) => setPriority(e.target.value)}>
              <option value="">All priorities</option>
              {levels.map((p) => (
                <option key={p}>{p}</option>
              ))}
            </select>
          </label>
        )}
      </div>
      {format !== 'csv' && (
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
        </div>
      )}
      {format === 'pdf' && (
        <div className="pdf-filename">
          <label>
            <input
              type="checkbox"
              checked={includeStamp && !!stamp}
              disabled={!stamp}
              aria-describedby="audit-time-help"
              onChange={(e) => setIncludeStamp(e.target.checked)}
            />
            Include audit timestamp in filename
          </label>
          <span id="audit-time-help" className="muted">
            {stamp
              ? 'Use the recorded audit time (UTC) to distinguish recurring audits.'
              : 'No timestamp was recorded for this audit.'}
          </span>
          <span className="muted">Filename preview</span>
          <output aria-label="Filename preview">{name}.pdf</output>
        </div>
      )}
      <p>
        {format === 'pdf'
          ? 'Full report with up to three example URLs per issue. Names stay in this open audit.'
          : filter
            ? 'Priority filters apply to issues, affected URLs and findings. Other datasets and summary counts cover the whole audit.'
            : 'Includes all recorded rows in the selected dataset.'}
      </p>
      {query.data.limitations.map((note) => (
        <p key={note} className="coverage-limit">
          {note}
        </p>
      ))}
      <Download
        name={name}
        request={{ format, report, details, plan: query.data, dataset, priority: filter ? priority : '' }}
      />
      <p className="muted">Files may contain sensitive URLs and audit evidence. Review before sharing.</p>
      <Link className="text-link" to="/compare">
        Compare audits and export matching changes
      </Link>
    </Card>
  );
}
