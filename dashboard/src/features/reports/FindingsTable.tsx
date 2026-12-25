import { UrlText } from './UrlText';
import { readableUrl, urlPreview } from './urlDisplay';
import { focusOverflow } from './focusOverflow';
import type { Issue } from './actionPlan';
import { ArrowUpDown, CircleCheck, CircleHelp } from 'lucide-react';
import { categoryLabel, ruleLabel } from './guidance';
import { useEffect, useMemo, useRef } from 'react';
import { useSearchParams } from 'react-router-dom';
import {
  flexRender,
  getCoreRowModel,
  getPaginationRowModel,
  getSortedRowModel,
  useReactTable,
} from '@tanstack/react-table';
import type { ColumnDef } from '@tanstack/react-table';
import { isUnverified } from '../../api/reports';
import type { AuditFinding, AuditReport } from '../../api/reports';
import { Badge, Button, Card, EmptyState, Input, Pagination, Table } from '../../components/ui';
import { EvidencePanel } from './EvidencePanel';
import { readPage } from './ReportCoverage';

function Address({
  value,
  original = value,
  peers,
}: {
  value: string;
  original?: string;
  peers: () => string[];
}) {
  const text = readableUrl(value);
  return (
    <>
      {text.length > 80 && (
        <small className="url-ending" aria-hidden="true">
          <bdi dir="ltr">{urlPreview(value, 48, peers())}</bdi>
        </small>
      )}
      <code ref={focusOverflow} title={original}>
        <UrlText value={value} />
      </code>
    </>
  );
}

const severityOrder = { HIGH: 4, MEDIUM: 3, LOW: 2, INFO: 1 };
const pageSize = 15;
const filterNames = ['q', 'url', 'severity', 'rule', 'category', 'outcome'] as const;
type FilterName = (typeof filterNames)[number];
type Row = { finding: AuditFinding; id: string };

function matches(stored: string | null, value: string) {
  return !stored || stored === value;
}

const languages = new Intl.DisplayNames(undefined, { type: 'language', fallback: 'none' });

function targetContext(finding: AuditFinding) {
  const { source, target, qualifier, rule } = finding.key;
  let destination = target ?? '';
  if (target) {
    try {
      const parsed = new URL(target);
      if (parsed.origin === new URL(source).origin) {
        destination = target.replace(/^https?:\/\/[^/?#]+/i, '') || '/';
      }
    } catch {
      // Keep the observed value if it is not an absolute URL.
    }
  }
  const declared = finding.evidence?.language;
  const code = typeof declared === 'string' && declared ? declared : qualifier;
  let language: string | undefined;
  if (code && rule.includes('HREFLANG')) {
    try {
      language = code.toLowerCase() === 'x-default' ? 'Default language' : languages.of(code);
    } catch {
      // Invalid declarations still show the original code.
    }
  }
  return { destination, qualifier: code, language };
}

const columns: ColumnDef<Row>[] = [
  { id: 'rule', accessorFn: (row) => ruleLabel(row.finding.key.rule), header: 'Finding' },
  {
    id: 'url',
    accessorFn: (row) => row.finding.key.source,
    header: 'Source URL',
    cell: (info) => (
      <Address
        value={String(info.getValue())}
        peers={() => info.table.getRowModel().rows.map((r) => r.original.finding.key.source)}
      />
    ),
  },
  {
    id: 'target',
    header: 'Target / qualifier',
    accessorFn: ({ finding }) => {
      const context = targetContext(finding);
      return [context.destination, context.qualifier].filter(Boolean).join(' ');
    },
    cell: ({ row, table }) => {
      const { finding } = row.original;
      const { destination, qualifier, language } = targetContext(finding);
      if (!destination && !qualifier) return <span className="muted">—</span>;
      return (
        <div className="finding-target">
          {destination && (
            <Address
              value={destination}
              peers={() => table.getRowModel().rows.map((r) => targetContext(r.original.finding).destination)}
              original={finding.key.target ?? undefined}
            />
          )}
          {qualifier && (
            <span className="muted">
              {language && <>{language} · </>}
              <code ref={focusOverflow}>{qualifier}</code>
            </span>
          )}
        </div>
      );
    },
  },
  {
    id: 'severity',
    accessorFn: (row) => (row.finding.severity ? severityOrder[row.finding.severity] : 0),
    header: 'Severity',
    cell: ({ row }) =>
      row.original.finding.severity ? (
        <Badge
          kind="severity"
          value={row.original.finding.severity.toLowerCase() as Lowercase<keyof typeof severityOrder>}
        />
      ) : (
        <span className="muted">Unknown</span>
      ),
  },
  {
    id: 'outcome',
    accessorFn: (row) => (isUnverified(row.finding) ? 'Unverified' : 'Confirmed'),
    header: 'Verification',
    cell: ({ row }) =>
      isUnverified(row.original.finding) ? (
        <span className="check-state pending">
          <CircleHelp size={14} />
          Unverified
        </span>
      ) : (
        <span className="check-state">
          <CircleCheck size={14} />
          Confirmed
        </span>
      ),
  },
];

export function FindingsTable({ report, issues }: { report: AuditReport; issues?: Issue[] }) {
  const priorities = useMemo(() => new Map(issues?.map((issue) => [issue.rule, issue.priority])), [issues]);
  const [params, setParams] = useSearchParams();
  const requestedFocus = useRef(false);
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    if (location.hash === '#findings-heading') {
      heading.current?.focus();
      heading.current?.scrollIntoView();
    }
  }, []);
  const panel = useRef<HTMLElement>(null);
  const selectedId = params.get('finding');
  const rows = useMemo(
    () => report.findings.map((finding, index) => ({ finding, id: String(index + 1) })),
    [report],
  );
  const observations = useMemo(
    () => new Map(report.coverage.urls.map((entry) => [entry.url, entry])),
    [report],
  );
  const terms = (params.get('q') ?? '').trim().toLowerCase();
  const url = (params.get('url') ?? '').trim().toLowerCase();
  const filtered = useMemo(
    () =>
      rows.filter(({ finding }) => {
        const { key } = finding;
        const affected = Array.isArray(finding.evidence?.urls) ? finding.evidence.urls : [];
        const urls = [
          key.source,
          key.target,
          ...affected.filter((value): value is string => typeof value === 'string'),
        ]
          .map((value) => ((terms || url) && value?.includes('%') ? value + ' ' + readableUrl(value) : value))
          .join(' ')
          .toLowerCase();
        const { destination, qualifier, language } = targetContext(finding);
        return (
          (!terms ||
            [ruleLabel(key.rule), key.rule, finding.message, qualifier, language, destination, urls]
              .join(' ')
              .toLowerCase()
              .includes(terms)) &&
          (!url || urls.includes(url)) &&
          matches(params.get('severity'), finding.severity ?? 'UNKNOWN') &&
          matches(params.get('rule'), key.rule) &&
          matches(params.get('category'), finding.category ?? 'UNKNOWN') &&
          matches(params.get('outcome'), isUnverified(finding) ? 'unverified' : 'confirmed')
        );
      }),
    [rows, params, terms, url],
  );

  function update(key: string, value: string) {
    setParams(
      (current) => {
        const next = new URLSearchParams(current);
        if (value) next.set(key, value);
        else next.delete(key);
        if (key === 'sort' || filterNames.includes(key as FilterName)) {
          next.delete('page');
          next.delete('finding');
        }
        return next;
      },
      { replace: key === 'q' || key === 'url' },
    );
  }

  const [sortId, direction] = (params.get('sort') ?? 'severity:desc').split(':');
  const sorting = columns.some((column) => column.id === sortId)
    ? [{ id: sortId, desc: direction === 'desc' }]
    : [];
  const lastPage = Math.max(0, Math.ceil(filtered.length / pageSize) - 1);
  const pageIndex = Math.min(lastPage, readPage(params.get('page')));
  const table = useReactTable({
    data: filtered,
    columns,
    autoResetPageIndex: false,
    getRowId: (row) => row.id,
    state: { sorting, pagination: { pageIndex, pageSize } },
    getCoreRowModel: getCoreRowModel(),
    getSortedRowModel: getSortedRowModel(),
    getPaginationRowModel: getPaginationRowModel(),
  });
  const options = {
    severity: [
      'HIGH',
      'MEDIUM',
      'LOW',
      'INFO',
      ...(rows.some(({ finding }) => !finding.severity) ? ['UNKNOWN'] : []),
    ],
    rule: [...new Set(rows.map(({ finding }) => finding.key.rule))].sort(),
    category: [...new Set(rows.map(({ finding }) => finding.category ?? 'UNKNOWN'))].sort(),
    outcome: ['confirmed', 'unverified'],
  };
  const optionLabel = {
    severity: (value: string) => value[0] + value.slice(1).toLowerCase(),
    rule: ruleLabel,
    category: categoryLabel,
    outcome: (value: string) => (value === 'confirmed' ? 'Confirmed findings' : 'Unverified checks'),
  };
  const selected = filtered.find((row) => row.id === selectedId)?.finding;

  useEffect(() => {
    if (requestedFocus.current) {
      requestedFocus.current = false;
      panel.current?.focus();
    }
  }, [selectedId]);

  return (
    <div className="investigation">
      <Card className="report-section findings-card" aria-labelledby="findings-heading">
        <div className="report-heading">
          <h2 ref={heading} tabIndex={-1} id="findings-heading">
            Findings
          </h2>
          {filterNames.some((key) => params.get(key)) && (
            <Button
              onClick={() => {
                const next = new URLSearchParams(params);
                [...filterNames, 'finding', 'page'].forEach((key) => next.delete(key));
                setParams(next);
              }}
            >
              Clear filters
            </Button>
          )}
        </div>
        <div className="report-filters">
          <Input
            label="Search findings"
            placeholder="Rule, text or URL"
            type="search"
            value={params.get('q') ?? ''}
            onChange={(event) => update('q', event.target.value)}
          />
          <Input
            label="Filter by URL"
            placeholder="Path or domain"
            type="search"
            value={params.get('url') ?? ''}
            onChange={(event) => update('url', event.target.value)}
          />
          {(['severity', 'rule', 'category', 'outcome'] as const).map((key) => (
            <div key={key} className="field">
              <label htmlFor={`findings-${key}`}>
                {key === 'outcome' ? 'Verification' : key[0].toUpperCase() + key.slice(1)}
              </label>
              <select
                id={`findings-${key}`}
                className="input"
                value={params.get(key) ?? ''}
                onChange={(event) => update(key, event.target.value)}
              >
                <option value="">All</option>
                {options[key].map((value) => (
                  <option value={value} key={value}>
                    {optionLabel[key](value)}
                  </option>
                ))}
              </select>
            </div>
          ))}
        </div>
        <p className="muted" aria-live="polite">
          {filtered.length} of {rows.length} findings · Page {pageIndex + 1} of {lastPage + 1}
        </p>
        {table.getRowModel().rows.length === 0 ? (
          <EmptyState title="No matching findings">
            {rows.length
              ? 'Adjust your filters to see more findings.'
              : 'No findings were recorded in the available evidence. Review coverage before drawing conclusions.'}
          </EmptyState>
        ) : (
          <Table label="Audit findings">
            <thead>
              {table.getHeaderGroups().map((group) => (
                <tr key={group.id}>
                  {group.headers.map((header) => {
                    const sorted = header.column.getIsSorted();
                    return (
                      <th
                        key={header.id}
                        scope="col"
                        aria-sort={sorted ? (sorted === 'asc' ? 'ascending' : 'descending') : undefined}
                      >
                        <Button
                          variant="icon"
                          onClick={() => update('sort', `${header.id}:${sorted === 'asc' ? 'desc' : 'asc'}`)}
                        >
                          {flexRender(header.column.columnDef.header, header.getContext())}
                          {!sorted && <ArrowUpDown size={12} aria-hidden="true" />}
                          {sorted && <span aria-hidden="true">{sorted === 'asc' ? '↑' : '↓'}</span>}
                        </Button>
                      </th>
                    );
                  })}
                </tr>
              ))}
            </thead>
            <tbody>
              {table.getRowModel().rows.map((row) => (
                <tr key={row.id} className={row.id === selectedId ? 'selected-finding' : undefined}>
                  {row.getVisibleCells().map((cell) => (
                    <td key={cell.id}>
                      {cell.column.id === 'rule' ? (
                        <div className="finding-name">
                          {priorities.has(row.original.finding.key.rule) && (
                            <span
                              className="plan-badge"
                              data-priority={priorities.get(row.original.finding.key.rule)}
                            >
                              {priorities.get(row.original.finding.key.rule)}
                            </span>
                          )}
                          <Button
                            className="finding-select"
                            aria-pressed={row.id === selectedId}
                            onClick={() => {
                              if (window.matchMedia('(max-width: 1000px)').matches) {
                                if (selectedId === row.id) panel.current?.focus();
                                else requestedFocus.current = true;
                              }
                              update('finding', row.id);
                            }}
                          >
                            {ruleLabel(row.original.finding.key.rule)}
                          </Button>
                        </div>
                      ) : (
                        flexRender(cell.column.columnDef.cell, cell.getContext())
                      )}
                    </td>
                  ))}
                </tr>
              ))}
            </tbody>
          </Table>
        )}
        {lastPage > 0 && (
          <Pagination
            page={pageIndex}
            hasMore={pageIndex < lastPage}
            onChange={(page) => update('page', page ? String(page + 1) : '')}
          />
        )}
      </Card>
      <EvidencePanel
        priority={selected && priorities.get(selected.key.rule)}
        key={selectedId}
        report={report}
        finding={selected}
        coverage={observations}
        panelRef={panel}
      />
    </div>
  );
}
