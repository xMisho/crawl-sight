import { useEffect, useId, useRef, useState } from 'react';
import type { ComponentPropsWithoutRef, ComponentPropsWithRef, ReactNode } from 'react';
import { useOutletContext } from 'react-router-dom';
import { CircleAlert, FolderOpen, X } from 'lucide-react';

export function Button({
  variant = 'secondary',
  className = '',
  type = 'button',
  ...props
}: ComponentPropsWithoutRef<'button'> & { variant?: 'primary' | 'secondary' | 'icon' }) {
  return <button {...props} type={type} className={`button button-${variant} ${className}`} />;
}

export function Card({ className = '', ...props }: ComponentPropsWithRef<'section'>) {
  return <section {...props} className={`card ${className}`} />;
}

const badgeLabels = {
  severity: { high: 'High', medium: 'Medium', low: 'Low', info: 'Info' },
  job: {
    queued: 'Queued',
    running: 'Running',
    completed: 'Completed',
    cancelled: 'Cancelled',
    failed: 'Failed',
    timed_out: 'Timed out',
  },
  outcome: { new: 'New', still_present: 'Still present', resolved: 'Resolved', unverified: 'Unverified' },
};

type BadgeProps = {
  [K in keyof typeof badgeLabels]: { kind: K; value: keyof (typeof badgeLabels)[K] };
}[keyof typeof badgeLabels];

export function Badge({ kind, value }: BadgeProps) {
  const labels: Record<string, string> = badgeLabels[kind];
  return <span className={`badge ${kind}-${value}`}>{labels[value]}</span>;
}

export function Input({
  label,
  className = '',
  id,
  ...props
}: ComponentPropsWithoutRef<'input'> & { label: string }) {
  const generatedId = useId();
  return (
    <label className="field" htmlFor={id ?? generatedId}>
      {label}
      <input {...props} id={id ?? generatedId} className={`input ${className}`} />
    </label>
  );
}

export function Modal({
  open,
  title,
  onClose,
  children,
  drawer = false,
  busy = false,
}: {
  open: boolean;
  title: string;
  onClose: () => void;
  children: ReactNode;
  drawer?: boolean;
  busy?: boolean;
}) {
  const ref = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    if (open && !dialog.open) {
      dialog.showModal();
      dialog.querySelector<HTMLElement>('[data-initial-focus]')?.focus();
    }
    if (!open && dialog.open) dialog.close();
  }, [open]);
  return (
    <dialog
      ref={ref}
      aria-labelledby={titleId}
      className={drawer ? 'modal drawer' : 'modal'}
      onCancel={(event) => {
        event.preventDefault();
        if (!busy) onClose();
      }}
    >
      <header className="dialog-heading">
        <h2 id={titleId}>{title}</h2>
        <Button variant="icon" aria-label={`Close ${title.toLowerCase()}`} disabled={busy} onClick={onClose}>
          <X size={19} />
        </Button>
      </header>
      {children}
    </dialog>
  );
}

export function StartAudit({ guidance = true }: { guidance?: boolean }) {
  const { openCrawl } = useOutletContext<{ openCrawl: () => void }>();
  return (
    <div className="start-audit">
      {guidance && (
        <p>
          Enter a website address and choose a page limit. Start small, then review findings and follow the
          Action Plan to prioritize fixes.
        </p>
      )}
      <Button variant="primary" onClick={openCrawl}>
        Set up an audit
      </Button>
    </div>
  );
}

export function EmptyState({
  title,
  children,
  icon = <FolderOpen />,
}: {
  title?: string;
  children: ReactNode;
  icon?: ReactNode;
}) {
  return (
    <div className="empty-state">
      <span className="empty-icon" aria-hidden="true">
        {icon}
      </span>
      {title && <h2>{title}</h2>}
      <div>{children}</div>
    </div>
  );
}

export function ErrorState({ message, retry, busy }: { message: string; retry: () => void; busy: boolean }) {
  return (
    <div className="error-state">
      <p role="alert">
        <CircleAlert size={18} aria-hidden="true" /> {message}
      </p>
      <Button onClick={retry} disabled={busy}>
        {busy ? 'Retrying…' : 'Retry connection'}
      </Button>
    </div>
  );
}

export function Skeleton({ label = 'Loading' }: { label?: string }) {
  return (
    <div role="status" aria-label={label} className="skeleton">
      <span aria-hidden="true" />
      <span aria-hidden="true" />
      <span aria-hidden="true" />
      <small>{label}…</small>
    </div>
  );
}

export function Table({ children, label }: { children: ReactNode; label: string }) {
  return (
    <div className="table-scroll" role="region" aria-label={label} tabIndex={0}>
      <table className="data-table" aria-label={label}>
        {children}
      </table>
    </div>
  );
}

export function Pagination({
  page,
  hasMore,
  onChange,
}: {
  page: number;
  hasMore: boolean;
  onChange: (value: number) => void;
}) {
  return (
    <nav className="pagination" aria-label="Pagination">
      <Button disabled={page === 0} onClick={() => onChange(page - 1)}>
        Previous
      </Button>
      <span aria-live="polite" aria-atomic="true">
        Page {page + 1}
      </span>
      <Button disabled={!hasMore} onClick={() => onChange(page + 1)}>
        Next
      </Button>
    </nav>
  );
}

export function Tooltip({
  label,
  children,
  enabled = true,
}: {
  label: string;
  children: ReactNode;
  enabled?: boolean;
}) {
  const [dismissed, dismiss] = useState(false);
  return (
    <span
      className="tooltip"
      data-dismissed={dismissed || undefined}
      onPointerEnter={() => dismiss(false)}
      onFocus={() => dismiss(false)}
      onKeyDown={(event) => {
        if (event.key === 'Escape') dismiss(true);
      }}
    >
      {children}
      {enabled && <span role="tooltip">{label}</span>}
    </span>
  );
}

export function MetricCard({ label, value }: { label: string; value: ReactNode }) {
  return (
    <Card>
      <dl>
        <dt className="muted">{label}</dt>
        <dd className="metric-value">{value}</dd>
      </dl>
    </Card>
  );
}
