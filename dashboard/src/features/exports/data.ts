import type { Comparison } from '../../api/history';
import { isUnverified, type AuditReport } from '../../api/reports';
import { affectedUrls, type Issue } from '../reports/actionPlan';
import { observationKey, observations } from '../reports/explorer';
import { buildProfessionalReport, type ReportDetails } from '../reports/professional';

export type Table = { headers: string[]; rows: unknown[][] };
export const datasets = [
  'Prioritized issues',
  'Affected URLs',
  'Findings',
  'URL evidence',
  'Metadata',
  'Indexability',
  'Hreflang',
  'Sitemaps',
  'Internal links',
] as const;
export type Dataset = (typeof datasets)[number];
export type AuditExport = {
  format: 'pdf' | 'xlsx' | 'csv' | 'json';
  report: AuditReport;
  details: ReportDetails;
  plan: { issues: Issue[]; limitations: string[] };
  dataset: Dataset;
  priority: string;
};
export type ComparisonExport = {
  format: 'csv' | 'json';
  comparison: Comparison;
  before: string;
  after: string;
  warnings: string[];
};
export type ExportRequest = AuditExport | ComparisonExport;
export type Model = ReturnType<typeof buildProfessionalReport>;
export const maxBytes = 32 * 1024 * 1024;
export const limitError =
  'Export exceeds the file budget. Choose a smaller dataset, filter issues or reduce crawl scope.';

export function auditTables(request: AuditExport, model: Model) {
  const { report, priority, dataset, format, details } = request;
  const actions = model.actions.filter((a) => !priority || a.priority === priority);
  const selected = new Map(actions.map((a) => [a.rule, a]));
  const tables: Record<string, Table> = {};
  let remainingRows = 100_000;
  function add(name: string, headers: string[], rows: unknown[][]) {
    remainingRows -= rows.length;
    if (remainingRows < 0) throw Error(limitError);
    tables[name] = { headers, rows };
  }
  const wants = (name: Dataset) => format !== 'csv' || dataset === name;
  if (format !== 'csv')
    add(
      'Summary',
      ['Metric', 'Value'],
      [
        ['Website', details.website],
        ['Client', details.client],
        ['Start URL', model.startUrl],
        ['Started', model.startedAt],
        ['Finished', model.finishedAt],
        ['Discovered', model.discovered],
        ['Fetched', model.fetched],
        ['Findings', model.findings],
        ['Unverified', model.unverified],
        ['Issue filter', priority || 'All priorities'],
        ...model.priorities.map((p) => [p.level + ' issues (all)', p.count]),
        ...Object.entries(model.health),
        ...Object.entries(model.unknownReasons).map(([reason, count]) => ['Undetermined · ' + reason, count]),
        ...model.insights.map((line) => ['Assessment', line]),
        ...model.boundaries.map((note) => ['Scope', note]),
        ...model.notes.map((note) => ['Limitation', note]),
        [
          'Guidance',
          'Current registry, based on one representative finding per rule. Verify individual URLs.',
        ],
      ],
    );
  if (wants('Prioritized issues'))
    add(
      'Prioritized issues',
      [
        'Priority',
        'Rule',
        'Issue',
        'Findings',
        'Unverified',
        'Affected',
        'Rationale',
        'Example source',
        'Recommended action',
        'Steps',
        'Verification',
        'Caveats',
      ],
      actions.map((a) => [
        a.priority,
        a.rule,
        a.title,
        a.findingCount,
        a.unverifiedCount,
        a.affectedCount,
        a.rationale,
        a.example?.source,
        a.example?.action,
        a.example?.steps.join('\n'),
        a.example?.verification.join('\n'),
        a.example?.caveats.join('\n'),
      ]),
    );
  if (wants('Affected URLs'))
    add(
      'Affected URLs',
      ['Priority', 'Rule', 'URL'],
      actions.flatMap((a) => affectedUrls(report.findings, a).map((url) => [a.priority, a.rule, url])),
    );
  if (wants('Findings'))
    add(
      'Findings',
      [
        'Priority',
        'Rule',
        'Source',
        'Target',
        'Qualifier',
        'Severity',
        'Verification',
        'Message',
        'Evidence',
      ],
      report.findings
        .filter((f) => !priority || selected.has(f.key.rule))
        .map((f) => [
          selected.get(f.key.rule)?.priority,
          f.key.rule,
          f.key.source,
          f.key.target,
          f.key.qualifier,
          f.severity,
          isUnverified(f) ? 'Unverified' : 'Observed',
          f.message,
          f.evidence,
        ]),
    );
  if (wants('URL evidence') || wants('Metadata') || wants('Indexability')) {
    const references = new Set<string>();
    if (wants('URL evidence')) {
      for (const { html } of report.coverage.urls) {
        if (!Array.isArray(html?.hreflang)) continue;
        for (const link of html.hreflang)
          if (typeof link?.target === 'string') references.add(observationKey(link.target));
      }
    }
    const cells = observations(report).map(({ cells, observation }) => ({
      ...cells,
      Population: observation.coverage || observation.conflicts ? 'Crawl coverage' : 'Reference only',
      'Hreflang destination': references.has(observationKey(cells.URL)) ? 'Yes' : '—',
      H1: observation.coverage?.html?.h1Headings,
      'Fetch error': observation.coverage?.fetchError,
      'Redirect target': observation.coverage?.effectiveRedirectTarget,
      Exclusions: observation.exclusions,
      'Conflicting responses': observation.conflicts,
    }));
    if (format !== 'csv') {
      const extra = cells.filter((row) => row.Population === 'Reference only').length;
      tables.Summary.rows.push(
        ['URL evidence · distinct URLs', cells.length],
        ['URL evidence · crawl coverage', cells.length - extra],
        ['URL evidence · reference only', extra],
        [
          'URL evidence scope',
          'Coverage includes unvisited URLs. Reference-only URLs have no crawl coverage record and do not increase the discovered or fetched totals. Evidence rows merge equivalent URL spellings.',
        ],
      );
    }
    const hasConflicts = cells.some((row) => row['Conflicting responses']);
    const columns = (name: Dataset, names: (keyof (typeof cells)[number])[]) => {
      if (hasConflicts) names.push('Conflicting responses');
      if (wants(name))
        add(
          name,
          names,
          cells.map((row) => names.map((key) => row[key])),
        );
    };
    columns('URL evidence', [
      'URL',
      'Status',
      'Source',
      'Depth',
      'Indexability',
      'Incoming',
      'Outgoing',
      'Orphan',
      'Content metrics',
      'Fetch error',
      'Redirect target',
      'Exclusions',
      'Population',
      'Hreflang destination',
    ]);
    columns('Metadata', [
      'URL',
      'Title',
      'Description',
      'H1',
      'Canonical',
      'Language',
      'Words',
      'Missing alt',
    ]);
    columns('Indexability', ['URL', 'Status', 'Indexability', 'Directives', 'Canonical']);
  }
  if (wants('Hreflang')) {
    const rows: unknown[][] = [];
    for (const { url, html } of report.coverage.urls) {
      for (const key of ['hreflang', 'invalidHreflang']) {
        const items = html?.[key];
        if (Array.isArray(items) && items.length + rows.length > remainingRows) throw Error(limitError);
        if (Array.isArray(items))
          for (const item of items)
            rows.push([url, item?.language, item?.target ?? item?.href, item?.reason]);
      }
    }
    add('Hreflang', ['Source', 'Language', 'Target', 'Problem'], rows);
  }
  if (wants('Sitemaps'))
    add(
      'Sitemaps',
      ['Document', 'URL', 'State', 'Status', 'Detail', 'Internally linked'],
      [
        ...(report.sitemap?.documents.map((d) => [d.url, null, d.state, null, d.detail]) ?? []),
        ...(report.sitemap?.urls.map((u) => [
          u.declaration.sitemap,
          u.declaration.url ?? u.declaration.originalUrl,
          u.outcome,
          u.statusCode,
          u.declaration.exclusion,
          u.internallyLinked,
        ]) ?? []),
      ],
    );
  if (wants('Internal links')) {
    const rows: unknown[][] = [];
    if (report.architecture?.edges) {
      for (const e of report.architecture.edges)
        rows.push([e.source, e.target, e.occurrences, e.emptyOccurrences, e.anchors]);
    } else
      for (const u of report.coverage.urls) {
        const links = u.html?.internalLinks;
        if (Array.isArray(links) && links.length + rows.length > remainingRows) throw Error(limitError);
        if (Array.isArray(links)) for (const target of links) rows.push([u.url, target]);
      }
    add('Internal links', ['Source', 'Target', 'Occurrences', 'Empty anchors', 'Anchors'], rows);
  }
  return tables;
}

export function comparisonTable(input: ComparisonExport): Table {
  const warnings = [
    ...input.warnings,
    ...(input.comparison.originMismatch ? ['Audits cover different origins.'] : []),
  ].join(' ');
  return {
    headers: [
      'Status',
      'Rule',
      'Source',
      'Target',
      'Qualifier',
      'Severity',
      'Category',
      'Message',
      'Before',
      'After',
      'Warnings',
    ],
    rows: input.comparison.changes.map((c) => [
      c.status,
      c.key.rule,
      c.key.source,
      c.key.target,
      c.key.qualifier,
      c.severity,
      c.category,
      c.message,
      input.before,
      input.after,
      warnings,
    ]),
  };
}

export function cell(value: unknown): string {
  return value == null ? '' : typeof value === 'object' ? JSON.stringify(value) : String(value);
}

export function csv(table: Table) {
  const chunks = ['\uFEFF'];
  let size = 3;
  const encoder = new TextEncoder();
  for (const row of [table.headers, ...table.rows]) {
    const line =
      row
        .map((value) => {
          const text = cell(value);
          const unsafe = /^[\s\p{Cc}\p{Cf}]*[=+@＝＋－＠-]|^[\t\r\n]/u.test(text);
          return '"' + (unsafe ? "'" : '') + text.replaceAll('"', '""') + '"';
        })
        .join(',') + '\r\n';
    size += encoder.encode(line).length;
    if (size > maxBytes) throw Error(limitError);
    chunks.push(line);
  }
  return new Blob(chunks, { type: 'text/csv;charset=utf-8' });
}
