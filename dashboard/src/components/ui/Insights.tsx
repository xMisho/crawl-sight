import type { LucideIcon } from 'lucide-react';
import { Card } from './index';

type Tone = 'success' | 'danger' | 'info' | 'warning' | 'accent' | 'muted';

export function Stat({
  icon: Icon,
  label,
  value,
  tone,
}: {
  icon: LucideIcon;
  label: string;
  value: number | string;
  tone: Tone;
}) {
  return (
    <Card className="insight-stat" data-tone={tone}>
      <dl>
        <dt>{label}</dt>
        <dd className="metric-value">{value}</dd>
      </dl>
      <Icon aria-hidden="true" size={18} />
    </Card>
  );
}

export function Breakdown({ title, entries }: { title: string; entries: [string, number][] }) {
  const total = entries.reduce((sum, [, count]) => sum + count, 0);
  return (
    <section className="insight-breakdown">
      <h3>{title}</h3>
      {entries.length ? (
        <dl>
          {entries.map(([label, count]) => (
            <div key={label}>
              <dt>{label}</dt>
              <dd>
                {count}
                <span aria-hidden="true" className="insight-track">
                  <span style={{ width: (total ? (count / total) * 100 : 0) + '%' }} />
                </span>
              </dd>
            </div>
          ))}
        </dl>
      ) : (
        <p className="muted">No entries recorded.</p>
      )}
    </section>
  );
}
