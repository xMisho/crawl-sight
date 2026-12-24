import { useQuery } from '@tanstack/react-query';
import { z } from 'zod';
import { getJson } from '../../api/client';
import { Button, Input } from '../../components/ui';

type Scope = Record<string, unknown>;
const limits = z.object({
  maxPages: z.number(),
  maxPending: z.number(),
  maxDiscovered: z.number(),
  timeoutSeconds: z.number(),
});

export function useCrawlLimits(enabled = true) {
  return useQuery({
    enabled,
    queryKey: ['crawl-limits'],
    staleTime: 60000,
    retry: false,
    queryFn: async ({ signal }) => limits.parse(await getJson('/jobs/limits', signal)),
  });
}

export function AdvancedSettings({
  pages,
  delay,
  select,
  scope,
  update,
  limitsQuery,
}: {
  limitsQuery: ReturnType<typeof useCrawlLimits>;
  pages: string;
  delay: string;
  select: (pages: string) => void;
  scope: Scope;
  update: (scope: Scope) => void;
}) {
  const { data } = limitsQuery;
  function field(path: string) {
    const keys = path.split('.');
    const key = keys.pop()!;
    const group = keys[0];
    const parent = group ? ((scope[group] ?? {}) as Scope) : scope;
    return {
      value: parent[key],
      set(value: unknown) {
        const changed = { ...parent, [key]: value };
        update(group ? { ...scope, [group]: changed } : changed);
      },
    };
  }
  function list(path: string, label: string) {
    const { value, set } = field(path);
    return (
      <label className="field">
        {label}
        <textarea
          className="input"
          rows={2}
          placeholder="One per line"
          value={Array.isArray(value) ? value.join('\n') : ''}
          onChange={(event) => set(event.target.value.split('\n'))}
        />
      </label>
    );
  }
  function number(path: string, label: string, min: number, max: number, placeholder: string) {
    const { value, set } = field(path);
    return (
      <Input
        label={label}
        type="number"
        min={min}
        max={max}
        placeholder={placeholder}
        value={String(value ?? '')}
        onChange={(event) => set(event.target.value === '' ? undefined : Number(event.target.value))}
      />
    );
  }
  function toggle(path: string, label: string) {
    const { value, set } = field(path);
    return (
      <label>
        <input type="checkbox" checked={Boolean(value)} onChange={(event) => set(event.target.checked)} />{' '}
        {label}
      </label>
    );
  }
  return (
    <div className="advanced">
      {Number(pages) >= 500 && (
        <p className="coverage-limit">
          Dense sites can exceed the 8 MiB report limit. Narrow the scope if needed.
        </p>
      )}
      <div className="presets" role="group" aria-label="Page presets">
        {[50, 250, 1000].map((n, i) => (
          <Button
            key={n}
            disabled={!!data && n > data.maxPages}
            aria-pressed={Number(pages) === n}
            onClick={() => select(String(n))}
          >
            {['Small', 'Medium', 'Large'][i]} · {n}
          </Button>
        ))}
      </div>
      {data ? (
        <p className="muted">
          Server limits · {data.maxPages} pages · {data.maxDiscovered} discovered · {data.maxPending} pending
          · {data.timeoutSeconds}s
        </p>
      ) : limitsQuery.isFetching ? (
        <p role="status">Checking server limits…</p>
      ) : (
        <p className="coverage-limit">
          Limits unavailable. The server will check on submission.{' '}
          <Button onClick={() => void limitsQuery.refetch()}>Retry limits</Button>
        </p>
      )}
      {data && (Number(pages) - 1) * Number(delay) >= data.timeoutSeconds * 1000 && (
        <p className="coverage-limit">
          Request delays alone could exhaust the timeout. Reduce the page limit or narrow the scope.
        </p>
      )}
      <details>
        <summary>Crawl scope and depth</summary>
        <p className="muted">
          Depth counts links from a starting URL. Depth 0 checks only the starting URLs.
        </p>
        <Input
          label="Subdirectory"
          placeholder="/docs"
          value={String(scope.subdirectory ?? '')}
          onChange={(event) => update({ ...scope, subdirectory: event.target.value || undefined })}
        />
        {number('maxDepth', 'Maximum depth', 0, 100, 'Unlimited')}
        {list('additionalSeeds', 'Additional seed URLs')}
      </details>
      <details>
        <summary>URL inclusion and exclusion</summary>
        {list('includePaths', 'Include paths')}
        {list('excludePaths', 'Exclude paths')}
        {list('includeRegex', 'Include expressions (RE2)')}
        {list('excludeRegex', 'Exclude expressions (RE2)')}
      </details>
      <details>
        <summary>Query parameters</summary>
        {toggle('removeTrackingParameters', 'Remove tracking parameters')}
        {list('excludeParameters', 'Excluded parameter names')}
        {number('maxQueryVariantsPerPath', 'Variants per path', 1, 1000, 'Unlimited')}
      </details>
      <details>
        <summary>Redirects</summary>
        {number('maxRedirectHops', 'Maximum hops (0 to record only)', 0, 10, '0')}
      </details>
      <details>
        <summary>XML sitemap discovery</summary>
        {toggle('sitemaps.enabled', 'Discover sitemaps')}
        {list('sitemaps.urls', 'Additional same-origin sitemap URLs (up to 8)')}
        {!field('sitemaps.enabled').value &&
          (field('sitemaps.urls').value as string[] | undefined)?.some(Boolean) && (
            <p className="coverage-limit">Enable discovery to include these URLs.</p>
          )}
      </details>
      <details>
        <summary>Metadata and architecture thresholds</summary>
        {number('metadataThresholds.minTitle', 'Minimum title length', 0, 1000, '30')}
        {number('metadataThresholds.maxTitle', 'Maximum title length', 0, 1000, '60')}
        {number('metadataThresholds.minDescription', 'Minimum description length', 0, 1000, '70')}
        {number('metadataThresholds.maxDescription', 'Maximum description length', 0, 1000, '160')}
        {number('architectureDepthThreshold', 'Flag depths above', 1, 100, '3')}
      </details>
    </div>
  );
}

export function validAdvancedSettings(form: HTMLFormElement) {
  const invalid = form.querySelector<HTMLInputElement>('.advanced input:invalid');
  if (!invalid) return true;
  const section = invalid.closest('details');
  if (section) section.open = true;
  invalid.reportValidity();
  return false;
}

export function cleanScope(scope: Scope): Scope | undefined {
  if (!Object.keys(scope).length) return undefined;
  const result = { ...scope };
  for (const [key, value] of Object.entries(scope)) {
    if (Array.isArray(value))
      result[key] = value
        .map((item) => (typeof item === 'string' ? item.trim() : item))
        .filter((item) => item !== '');
    else if (value && typeof value === 'object') result[key] = cleanScope(value as Scope);
  }
  return result;
}
