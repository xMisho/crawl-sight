import { CircleAlert } from 'lucide-react';

export function JobFailure({ errorCode, reason }: { errorCode?: string | null; reason?: string | null }) {
  if (errorCode !== 'REPORT_SIZE_LIMIT_EXCEEDED') return reason ? <p role="status">{reason}</p> : null;
  return (
    <div role="alert" className="report-size-error">
      <CircleAlert aria-hidden="true" size={20} />
      <div>
        <h3>Report size limit exceeded</h3>
        <p>
          The audit report exceeded the 8 MiB storage limit. Reduce the page budget or narrow the crawl scope
          and try again.
        </p>
      </div>
    </div>
  );
}
