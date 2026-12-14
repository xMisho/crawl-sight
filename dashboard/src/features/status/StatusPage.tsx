import { useQuery } from '@tanstack/react-query';
import { CircleAlert, CircleCheck, LoaderCircle, ScanSearch } from 'lucide-react';
import { statusQuery } from '../../api/status';
import type { ReactNode } from 'react';

export function StatusPage() {
  const query = useQuery(statusQuery);
  const server = query.data;
  const operational = !query.isError && server?.status === 'ok';
  const capabilities = server?.capabilities;
  const storage = capabilities?.storageMode === 'postgresql' ? 'PostgreSQL'
    : capabilities?.storageMode === 'memory' ? 'Temporary (in memory)' : 'Unknown';

  return (
    <div className="mx-auto min-h-screen w-full max-w-[1360px] px-5 sm:px-8">
      <header className="flex min-h-24 items-center justify-between gap-4 border-b border-[#273245] sm:min-h-[118px]">
        <div className="flex items-center gap-3 text-2xl font-semibold tracking-tight sm:text-[34px]">
          <ScanSearch aria-hidden="true" className="size-8 text-[#2dd4bf] sm:size-10" />
          CrawlSight
        </div>
        <span className="shrink-0 text-sm text-[#aab5c6] sm:text-lg">v0.6.0-dev</span>
      </header>

      <main className="pb-12">
        <section className="flex min-h-64 flex-col items-center justify-center px-3 py-12 text-center sm:min-h-[296px]" aria-live="polite">
          {query.isPending ? <LoaderCircle aria-hidden="true" className="size-12 animate-spin text-[#2dd4bf] motion-reduce:animate-none" />
            : operational ? <CircleCheck aria-hidden="true" className="size-12 text-[#2dd4bf]" />
            : <CircleAlert aria-hidden="true" className="size-12 text-[#fbbf24]" />}
          <h1 className="mt-5 text-2xl font-semibold tracking-tight sm:text-[34px]">
            {query.isPending ? 'Connecting to backend' : operational ? 'Backend connected' : 'Backend unavailable'}
          </h1>
          <p className="mt-2 text-base text-[#b8c2d1] sm:text-xl">
            {query.isError ? query.error.message : operational ? 'Frontend foundation initialized.'
              : query.isPending ? 'Checking the local CrawlSight API.' : 'The API reported a non-operational status.'}
          </p>
          {(!query.isPending && !operational) &&
            <button type="button" onClick={() => void query.refetch()} disabled={query.isFetching}
              className="mt-4 rounded-lg border border-[#2dd4bf] px-4 py-2 text-[#2dd4bf] focus-visible:outline-2 focus-visible:outline-offset-4">
              Retry connection
            </button>}
        </section>

        <dl className="grid gap-5 rounded-[20px] bg-[#151e2d] p-5 sm:gap-6 sm:p-6 sm:text-xl">
          <StatusRow label="API status"><span className={operational ? 'text-[#2dd4bf]' : undefined}>
            {query.isPending ? 'Connecting' : operational ? 'Operational' : 'Unavailable'}
          </span></StatusRow>
          <StatusRow label="API version">{server?.apiVersion ?? '—'}</StatusRow>
          <StatusRow label="Storage mode">{storage}</StatusRow>
          <StatusRow label="Historical audits"><span className={capabilities?.historicalAudits ? 'text-[#2dd4bf]' : undefined}>
            {capabilities ? (capabilities.historicalAudits ? 'Available' : 'Unavailable') : 'Unknown'}
          </span></StatusRow>
          <StatusRow label="Environment">Local</StatusRow>
        </dl>
      </main>
    </div>
  );
}

function StatusRow({ label, children }: { label: string; children: ReactNode }) {
  return <div className="grid grid-cols-[1fr_auto] items-baseline gap-4">
    <dt className="text-[#b8c2d1]">{label}</dt>
    <dd className="text-right font-medium">{children}</dd>
  </div>;
}
