import bidiFactory from 'bidi-js';
import { guidance } from '../reports/guidance';
import arabic from '@fontsource/ibm-plex-sans-arabic/files/ibm-plex-sans-arabic-arabic-400-normal.woff?inline';
import pdfMake from 'pdfmake/build/pdfmake';
import fonts from 'pdfmake/build/vfs_fonts';
import type { Content, ContentSection, TableCell } from 'pdfmake/interfaces';
import { pageLabel, pdfPlan, urlReferences, type PdfEntry } from './pdfPlan';
import { limitError, maxBytes, type AuditExport, type Model } from './data';
import { labels, levels } from '../reports/actionPlan';

pdfMake.addVirtualFileSystem({ ...fonts, 'Arabic.woff': arabic.split(',')[1] });
pdfMake.addFonts({ Arabic: { normal: 'Arabic.woff', bold: 'Arabic.woff' } });

const bidi = bidiFactory();
const teal = '#08766D',
  ink = '#172932',
  muted = '#486075',
  wash = '#F2F7F8',
  line = '#D9E4E7';
const amber = '#905309',
  blue = '#215BB1';
const colors = { P1: '#B42739', P2: '#AD480D', P3: blue, P4: muted };
const width = 481;
async function nameBlock(
  value: string,
  size: number,
  bold: boolean,
  link?: string,
  available = width,
): Promise<Content> {
  const margin: [number, number, number, number] = bold ? [0, 6, 0, 4] : [0, 0, 0, 0];
  // Break in logical order first. Bidi positions punctuation and numeric runs;
  // fontkit expects each Arabic word in logical order for contextual shaping.
  if (/[ء-ي]/.test(value) && !/[^\u0600-\u06ff\x20-\x7e·…–—’“”]/.test(value)) {
    const lines: string[] = [];
    let current = '',
      units = 0;
    for (const part of value.split(/(?<=[ /-])/)) {
      const cost = Array.from(part).reduce(
        (total, c) => total + (/[il .:/]/.test(c) ? 0.32 : /[mwMW]/.test(c) ? 0.96 : 0.56),
        0,
      );
      if (current && units + cost > available / size) {
        lines.push(current.trimEnd());
        current = '';
        units = 0;
      }
      current += part;
      units += cost;
    }
    lines.push(current);
    const stack = lines.map((line) => {
      const visual = bidi.getReorderedString(line, bidi.getEmbeddingLevels(line));
      const text = visual
        .split(/([ء-غف-يً-ٰٟٱ-ۓ]+(?:[ ،][ء-غف-يً-ٰٟٱ-ۓ]+)*)/)
        .filter(Boolean)
        .flatMap((run) => {
          if (/[ء-غف-يً-ٰٟٱ-ۓ]/.test(run))
            return [
              {
                text: Array.from(run).reverse().join(''),
                font: 'Arabic',
                noWrap: true, // PDFKit accepts feature maps but pdfmake's types only declare arrays.
                // Separate glyphs keep letter pairs such as في in order across readers.
                fontFeatures: { rlig: false } as unknown as [],
              },
            ];
          return run
            .split(/([\u0600-\u06ff]+)/)
            .filter(Boolean)
            .map((text) => ({ text, font: /[\u0600-\u06ff]/.test(text) ? 'Arabic' : 'Roboto' }));
        });
      return { text, fontSize: size, bold, link, color: link ? teal : ink };
    });
    return { stack, margin };
  }
  if (
    !/[^\p{Script=Greek}\p{Script=Cyrillic}\p{Script=Latin}\p{Script=Common}\p{Script=Inherited}]/u.test(
      value,
    )
  )
    return { text: value, fontSize: size, bold, margin, link, color: link ? teal : ink };
  const scale = 3;
  const canvas = new OffscreenCanvas(available * scale, 1);
  const ctx = canvas.getContext('2d');
  if (!ctx) throw Error('Use Print report to render international names in this browser.');
  const font = (bold ? 'bold ' : '') + size * scale + 'px sans-serif';
  ctx.font = font;
  const lines: string[] = [];
  let line = '';
  for (const { segment } of new Intl.Segmenter().segment(value)) {
    if (ctx.measureText(line + segment).width > canvas.width - 18 && line) {
      lines.push(line);
      line = '';
    }
    line += segment;
  }
  lines.push(line);
  const height = Math.ceil(size * scale * 1.6);
  canvas.height = lines.length * height;
  ctx.font = font;
  ctx.fillStyle = link ? teal : ink;
  ctx.textBaseline = 'middle';
  ctx.textAlign = 'left';
  ctx.direction = /^[^\p{L}]*[\p{Script=Arabic}\p{Script=Hebrew}]/u.test(value) ? 'rtl' : 'ltr';
  lines.forEach((text, i) => ctx.fillText(text, 9, height * (i + 0.5)));
  const blob = await canvas.convertToBlob();
  const image = await new Promise<string>((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => resolve(String(reader.result));
    reader.onerror = () => reject(reader.error);
    reader.readAsDataURL(blob);
  });
  return { image, width: available, margin, link };
}

const number = (n: number) => n.toLocaleString('en-US');
const note = (text: string): Content => ({ text, color: muted, fontSize: 9, margin: [0, 4, 0, 3] });
const kicker = (text: string, color = teal): Content => ({
  text: text.toUpperCase(),
  bold: true,
  color,
  fontSize: 9,
  margin: [0, 0, 0, 8],
});
const heading = (text: string): Content => ({ text, bold: true, fontSize: 22, margin: [0, 0, 0, 12] });
const sub = (text: string): Content => ({ text, bold: true, fontSize: 12, margin: [0, 10, 0, 4] });
const rule = (): Content => ({
  canvas: [{ type: 'line', x1: 0, y1: 0, x2: width, y2: 0, lineWidth: 0.7, lineColor: line }],
});
const block = (...stack: Content[]): Content => ({ unbreakable: true, stack });
const metrics = (items: [string, string | number][]): Content => ({
  margin: [0, 10, 0, 0],
  columnGap: 8,
  columns: items.map(([label, value]) => ({
    table: {
      widths: ['*'],
      body: [
        [
          {
            fillColor: wash,
            margin: [8, 6, 8, 7],
            stack: [
              { text: label, fontSize: 9, color: muted, margin: [0, 0, 0, 3] },
              { text: typeof value === 'number' ? number(value) : value, fontSize: 16, bold: true },
            ],
          },
        ],
      ],
    },
    layout: 'noBorders',
  })),
});
type Bar = [string, number, string?];
function bars(rows: Bar[]): Content {
  const max = Math.max(1, ...rows.map((row) => row[1]));
  return rows.map(([label, value, color = teal]) =>
    block({
      margin: [0, 6, 0, 0],
      columns: [
        { text: label, width: 171, fontSize: 9.5 },
        {
          width: 249,
          margin: [0, 3, 0, 0],
          canvas: [
            { type: 'rect', x: 0, y: 0, w: 249, h: 6, color: wash },
            { type: 'rect', x: 0, y: 0, w: (249 * value) / max, h: 6, color },
          ],
        },
        { text: number(value), bold: true, alignment: 'right', fontSize: 10 },
      ],
    }),
  );
}

function grid(headers: string[], widths: (number | '*')[], rows: TableCell[][]): Content {
  return {
    margin: [0, 10, 0, 4],
    table: {
      headerRows: 1,
      dontBreakRows: true,
      keepWithHeaderRows: 1,
      widths,
      body: [headers.map((text) => ({ text, color: '#FFFFFF', bold: true, fontSize: 9 })), ...rows],
    },
    layout: {
      hLineWidth: () => 0,
      vLineWidth: () => 0,
      paddingTop: () => (rows.length > 12 ? 4 : 7),
      paddingBottom: () => (rows.length > 12 ? 4 : 7),
      paddingLeft: () => 6,
      paddingRight: () => 6,
      fillColor: (i) => (i === 0 ? '#085C57' : i % 2 ? wash : '#FFFFFF'),
    },
  };
}

const taskNames: Record<string, string> = {
  IMAGE_MISSING_ALT: 'Supply appropriate text alternatives for images',
  MISSING_CANONICAL: 'Check which duplicate URLs need a preferred version',
  NOINDEX: 'Confirm which pages should stay out of search',
  EMPTY_INTERNAL_LINK_ANCHOR: 'Inspect link names and label any unnamed links',
  MISSING_META_DESCRIPTION: 'Write summaries for pages missing descriptions',
  LONG_TITLE: 'Move distinctive wording earlier in long titles',
  SHORT_TITLE: 'Check whether short titles identify the page',
  LONG_META_DESCRIPTION: 'Lead long descriptions with the main benefit',
  SHORT_META_DESCRIPTION: 'Check short summaries for missing context',
  HREFLANG_RECIPROCITY: 'Check return links between language versions',
};

function task(entry: PdfEntry) {
  return taskNames[entry.rule] ?? entry.title;
}

type References = ReturnType<typeof urlReferences>;
async function examples(entry: PdfEntry, refs: References): Promise<Content> {
  const links: Content[] = [];
  const sources = [...entry.urls];
  if (entry.target && !sources.includes(entry.target)) sources.push(entry.target);
  for (const [i, source] of sources.entries()) {
    const page = refs.describe(source, sources);
    const label =
      (source === entry.target
        ? i === 0
          ? 'Source and target'
          : 'Sample target'
        : i === 0 && source === entry.recommendation.source
          ? 'Sample source'
          : 'Page ' + (i + 1)) + '   ·   ';
    links.push(
      page
        ? ({
            columns: [
              { text: label, width: 86, fontSize: 9, color: muted },
              { stack: [await nameBlock(page.label, 10, false, page.link, width - 90)], width: '*' },
            ],
            columnGap: 4,
          } as Content)
        : note(label + 'See original evidence in the audit.'),
    );
  }
  return links.length
    ? block(
        sub('Representative pages'),
        ...links.map((item) => ({ stack: [item], margin: [0, 3, 0, 3] }) as Content),
      )
    : note('Page examples were not recorded.');
}

function sampleEvidence(entry: PdfEntry) {
  const e = entry.evidence;
  const facts = entry.recommendation.context.filter((t) =>
    /^(Source hreflang|Alternate evidence|Character count|Word count|Crawl depth|Configured threshold|Linking pages|Empty anchors)/.test(
      t,
    ),
  );
  if (entry.rule === 'IMAGE_MISSING_ALT' && typeof e.count === 'number')
    facts.push('Images missing an alt attribute on this page: ' + e.count);
  if (Array.isArray(e.canonicalDeclarations) && !e.canonicalDeclarations.length)
    facts.push('No canonical declarations found.');
  if (e.metaDescription === '') facts.push('No description text was recorded.');
  if (typeof e.occurrences === 'number') facts.push('Link occurrences: ' + e.occurrences);
  for (const [key, label] of [
    ['metaRobots', 'Meta robots'],
    ['xRobotsTags', 'X-Robots-Tag'],
  ]) {
    const values = e[key];
    if (Array.isArray(values) && values.length)
      facts.push(label + ': ' + values.slice(0, 2).join(', ').slice(0, 90));
  }
  if (typeof e.language === 'string') facts.push('Language code: ' + e.language.slice(0, 32));
  const status = entry.recommendation.context.find((t) => t.startsWith('HTTP '));
  if (status && !status.startsWith('HTTP 200 ')) facts.push(status);
  return facts;
}

async function finding(entry: PdfEntry, index: number, refs: References): Promise<Content[]> {
  const r = entry.recommendation;
  const roomy =
    entry.limitations.join(' ').length +
      entry.rationale.length +
      r.steps.join(' ').length +
      r.verification.join(' ').length <
    500;
  const findingHeading = (text: string): Content =>
    roomy ? { text, bold: true, fontSize: 12, margin: [0, 17, 0, 6] } : sub(text);
  const hreflang = entry.rule === 'HREFLANG_RECIPROCITY';
  const id = String(index + 1).padStart(2, '0');
  const evidence = sampleEvidence(entry);
  const impact = guidance(entry.rule)?.impact ?? r.impact;
  const reasoning = entry.verify ? entry.rationale : entry.rationale.replace(impact, '').trim();
  const excerpt = r.context.find((t) => /^Observed (title|description) · /.test(t));
  const details = [
    ...(excerpt ? [await nameBlock(excerpt, 10, false)] : []),
    ...(evidence.length ? [note('Sample evidence   /   ' + evidence.join('   ·   '))] : []),
    ...(reasoning
      ? [note((entry.verify ? 'Original rule assessment' : 'Priority reasoning') + '   /   ' + reasoning)]
      : []),
    ...(entry.limitations.length ? [note('Evidence limits   /   ' + entry.limitations.join(' '))] : []),
  ];
  const top: Content[] = [
    kicker(
      (entry.verify ? 'Verification required' : 'Finding ' + id) + '   /   ' + entry.topic,
      entry.verify ? amber : teal,
    ),
    {
      text: 'Return to action plan',
      linkToDestination: 'plan',
      color: teal,
      fontSize: 9,
      alignment: 'right',
      margin: [0, -21, 0, 9],
    },
    ...(entry.verify ? [heading('Further investigation required')] : []),
    { text: entry.verify ? entry.title : entry.priority + '   ' + entry.title, fontSize: 16, bold: true },
    metrics(
      entry.verify
        ? [
            ['Unverified checks', entry.count],
            ['Affected URLs', entry.affected || '—'],
            ['Confirmed for this rule', entry.confirmed],
          ]
        : [
            ['Affected URLs', entry.affected || '—'],
            ['Confirmed findings', entry.count],
            ['Priority', labels[entry.priority]],
          ],
    ),
  ];
  if (entry.verify)
    return [
      ...top,
      findingHeading('Why verification is incomplete'),
      hreflang
        ? 'The crawl could not verify both sides of every language relationship. A missing observation does not establish a missing return link.'
        : 'The audit lacks the evidence needed to confirm these observations. Inspect the source and any referenced target before changing the site.',
      ...details,
      await examples(entry, refs),
      findingHeading('Next action'),
      hreflang
        ? 'Expand coverage where permitted. Fetch both language versions and check that each points back to the other using the intended language and region codes.'
        : r.action,
      block(findingHeading('What to verify'), ...r.verification),
      {
        text: hreflang
          ? 'Do not remove or change hreflang declarations solely because these checks are unverified.'
          : 'Leave these checks open until a follow-up audit or direct inspection supplies the missing evidence.',
        color: amber,
        bold: true,
        margin: [0, 16, 0, 0],
      },
    ];
  const review = r.mode === 'verify' ? guidance(entry.rule) : undefined;
  return [
    ...top,
    findingHeading('What was found'),
    review?.explanation ?? r.explanation,
    ...details,
    block(findingHeading('Why it matters'), impact),
    await examples(entry, refs),
    block(findingHeading(entry.kind === 'Fix' ? 'Recommended fix' : 'Decision to review'), {
      text: r.action,
      bold: true,
      color: teal,
    }),
    ...r.steps.map((step, i) =>
      block({
        margin: [0, 6, 0, 0],
        columns: [
          { text: String(i + 1).padStart(2, '0'), width: 26, bold: true, color: teal },
          { text: step },
        ],
      }),
    ),
    ...(review ? [note('If confirmed in the rendered page, follow this guidance. ' + review.action)] : []),
    { margin: [0, 16, 0, 0], stack: [rule()] },
    block(
      findingHeading('How to verify'),
      ...r.verification,
      ...r.caveats.filter((c) => !c.startsWith('Coverage is incomplete.')).map(note),
    ),
  ];
}

export async function pdf(model: Model, { details, report }: AuditExport) {
  const { confirmed, investigations, categories, mapped } = pdfPlan(model, report);
  const refs = urlReferences();
  const site = pageLabel(model.startUrl) ? new URL(model.startUrl).host : 'Website not recorded';
  const date = new Date(model.finishedAt || model.startedAt || '');
  const stamp = Number.isFinite(date.valueOf())
    ? date.toLocaleDateString('en-GB', {
        year: 'numeric',
        month: 'long',
        day: 'numeric',
        timeZone: 'UTC',
      })
    : 'Not recorded';
  const partial =
    model.fetched < model.discovered || report.coverage.discoveryTruncated || report.coverage.queueTruncated;
  const scope = !model.fetched ? 'No pages fetched' : partial ? 'Partial crawl' : 'Observed URLs';
  const content: ContentSection[] = [];
  const section = (name: string, stack: Content[]) =>
    content.push({
      section: stack.map((node, i) => {
        const detail = name === 'Detailed findings' || name === 'Further investigation';
        if (i !== (name === 'Technical SEO audit' ? 1 : 0) || typeof node !== 'object') return node;
        if (detail) return node;
        return Object.assign(node, {
          outline: true,
          outlineText: name,
          ...(name === 'Prioritized action plan' ? { id: 'plan' } : {}),
        });
      }),
      footer: (page, total) => ({
        margin: [57, 12, 57, 0],
        stack: [
          rule(),
          {
            margin: [0, 8, 0, 0],
            fontSize: 9,
            color: muted,
            columns: [
              { text: site.length > 38 ? site.slice(0, 35) + '…' : site, width: 205 },
              { text: name },
              { text: page + '   /   ' + total, width: 60, alignment: 'right' },
            ],
          },
        ],
      }),
    });
  const total = model.findings - model.unverified;
  const urgent = confirmed.filter((e) => e.priority === 'P1' || e.priority === 'P2').length;
  const first = confirmed[0];
  const measured = mapped && (model.fetched > 0 || total > 0);
  const counts = levels.map((level) => confirmed.filter((e) => e.priority === level).length);
  const h = model.health;
  section('Technical SEO audit', [
    { canvas: [{ type: 'rect', x: 0, y: 0, w: 48, h: 4, color: teal }], margin: [0, 68, 0, 21] },
    {
      text: 'Technical SEO\nAudit Report',
      fontSize: 34,
      bold: true,
      lineHeight: 1.08,
      margin: [0, 0, 0, 18],
    },
    await nameBlock(details.website.trim() || site, 19, true),
    ...(details.website.trim() && details.website.trim().toLowerCase() !== site.toLowerCase()
      ? [note(site)]
      : []),
    ...(details.client.trim()
      ? [note('Prepared for'), await nameBlock(details.client.trim(), 12, false)]
      : []),
    { margin: [0, 78, 0, 6], stack: [rule()] },
    metrics([
      ['Audit date (UTC)', stamp],
      ['Audit scope', scope],
    ]),
    metrics([
      ['URLs fetched', model.fetched],
      ['Discovered URLs', model.discovered],
    ]),
    {
      text: 'CrawlSight    /    Technical SEO auditing and monitoring',
      margin: [0, 34, 0, 0],
      fontSize: 10,
      color: teal,
    },
  ]);
  const assessment = !measured
    ? 'Evidence is limited. Check the audit scope and original findings before deciding what to change.'
    : urgent
      ? number(urgent) +
        (urgent === 1
          ? ' confirmed issue type needs priority review.'
          : ' confirmed issue types need priority review.')
      : 'No critical or high-priority issues were confirmed in the inspected sample.';
  section('Executive assessment', [
    kicker('01   /   Executive assessment'),
    heading('Technical SEO overview'),
    { text: assessment, fontSize: 13, lineHeight: 1.3, bold: true },
    ...model.insights.map((line) => note(line)),
    ...(first ? [{ text: first.recommendation.impact, margin: [0, 8, 0, 3] } as Content] : []),
    ...(model.unverified
      ? [
          note(
            'The checks awaiting verification are excluded from confirmed totals. Investigate them before assigning fixes.',
          ),
        ]
      : []),
    metrics([
      ['Confirmed findings', measured ? total : '—'],
      ['Confirmed issue types', measured ? confirmed.length : '—'],
    ]),
    metrics([
      ['Critical or high-priority types', measured ? urgent : '—'],
      ['Unverified checks', model.unverified],
    ]),
    ...(measured
      ? [
          sub('Confirmed issue types by priority'),
          bars(levels.map((level, i) => [level + '   /   ' + labels[level], counts[i], colors[level]])),
        ]
      : []),
    ...(categories.size
      ? [sub('Confirmed findings by category'), bars([...categories].sort((a, b) => b[1] - a[1]))]
      : []),
    block(
      sub('Scope of this assessment'),
      number(model.fetched) +
        ' of ' +
        number(model.discovered) +
        ' discovered URLs were fetched. Conclusions apply only to the observed sample.',
    ),
  ]);
  const coverage: Bar[] = [
    ['Eligible', h.eligible],
    ['Noindex', h.noindex, amber],
    ['Undetermined', h.unknown, muted],
    ['Redirects', h.redirects, blue],
    ['HTTP 4xx', h.clientErrors, colors.P1],
    ['HTTP 5xx', h.serverErrors, colors.P1],
    ['Fetch failed', h.failed, colors.P1],
    ['Blocked by robots.txt', h.blocked, muted],
    ['Unvisited', h.unvisited, '#8297AA'],
  ];
  const notes = model.notes.filter(
    (n) =>
      !n.startsWith('Crawl coverage is incomplete') &&
      !n.startsWith('Some discovered URLs') &&
      !n.startsWith('Unverified checks require'),
  );
  section('Scope and coverage', [
    kicker('02   /   Scope and coverage'),
    heading('What the crawl could assess'),
    metrics([
      ['Discovered', model.discovered],
      ['Fetched', model.fetched],
      ['Unvisited', h.unvisited],
    ]),
    ...(h.failed
      ? [
          note(
            model.fetched +
              h.failed +
              ' attempts include ' +
              h.failed +
              ' failed fetches. HTTP error responses count as fetched. Unvisited URLs were never attempted.',
          ),
        ]
      : []),
    sub('Indexability and fetch results'),
    bars(coverage.filter((row) => row[1] > 0)),
    ...Object.entries(model.unknownReasons).map(([reason, count]) =>
      note('Undetermined   /   ' + reason + '   ·   ' + number(count)),
    ),
    note(
      'Eligibility reflects the response and directives observed during this crawl. Only a search engine can confirm indexing.',
    ),
    sub('How to use the evidence'),
    'A confirmed observation describes what the crawler found. Review intent before changing canonical URLs, indexing policies or editorial content.',
    ...(notes.length
      ? [sub('Assessment limitations'), ...notes.map((n) => block({ text: n, margin: [0, 3, 0, 2] }))]
      : []),
    block(
      sub('Follow-up coverage'),
      partial || !model.fetched
        ? 'Check access and crawl limits. If authorized, inspect omitted URLs in a separate, broader crawl. Keep the original scope for before-and-after comparisons.'
        : 'Use the same starting URL, access rules and page budget when checking changes.',
    ),
  ]);
  section('Prioritized action plan', [
    kicker('03   /   Prioritized action plan'),
    heading('What to do first'),
    'Work from the top down. Fix clear defects after inspecting the examples. Review items require a decision about intent or implementation.',
    ...(confirmed.length
      ? [
          grid(
            ['Priority', 'Decision', 'Recommended action', 'URLs'],
            [44, 53, '*', 36],
            confirmed.map((e, i) => [
              { text: e.priority, color: colors[e.priority], bold: true },
              e.kind,
              {
                text: String(i + 1).padStart(2, '0') + '   ' + task(e),
                linkToDestination: 'issue' + i,
                color: teal,
              },
              e.affected ? number(e.affected) : '—',
            ]),
          ),
          note('Select an action to open its instructions. URL counts can overlap between rows.'),
        ]
      : ['No confirmed actions were mapped. Review the available evidence before drawing conclusions.']),
    ...(investigations.length
      ? [
          sub('Investigate separately'),
          grid(
            ['Check', 'Unverified', 'URLs'],
            ['*', 65, 40],
            investigations.map((e, i) => [
              { text: task(e), color: amber, linkToDestination: 'verify' + i },
              number(e.count),
              e.affected ? number(e.affected) : '—',
            ]),
          ),
        ]
      : []),
  ]);
  for (const [i, entry] of [...confirmed, ...investigations].entries()) {
    const stack = await finding(entry, i, refs);
    const firstInSection = entry.verify ? i === confirmed.length : i === 0;
    Object.assign(stack[0] as object, {
      id: entry.verify ? 'verify' + (i - confirmed.length) : 'issue' + i,
      outline: firstInSection,
      outlineText: entry.verify ? 'Further investigation required' : 'Detailed findings',
    });
    section(entry.verify ? 'Further investigation' : 'Detailed findings', stack);
  }
  const startingPage = refs.describe(model.startUrl);
  const addresses: Content[] = [];
  if (refs.entries.size) {
    addresses.push(
      sub('Full URL references'),
      note(
        'Match the U numbers on finding pages to these original addresses. Each line links to the full destination.',
      ),
    );
    for (const [address, id] of refs.entries) {
      // Bound line width even for unbroken tokens. Keep every line independently clickable.
      const parts: string[] = [];
      let chunk = '',
        units = 0;
      for (const token of address.match(/%[0-9a-f]{2}|./gisu) ?? []) {
        const cost = /^[a-ln-vx-z0-9./_-]$/.test(token) ? 0.56 : token.length;
        if (units + cost > 52) {
          parts.push(chunk);
          chunk = '';
          units = 0;
        }
        chunk += token;
        units += cost;
      }
      if (chunk) parts.push(chunk);
      for (let i = 0; i < parts.length; i++) {
        const part = await nameBlock(parts[i], 9, false, address);
        addresses.push(
          i === 0
            ? block({ text: id, bold: true, color: teal, fontSize: 10, margin: [0, 7, 0, 2] }, part)
            : part,
        );
      }
    }
  }
  section('Technical appendix', [
    kicker('Technical appendix'),
    heading('Audit reference'),
    sub('Starting URL'),
    await nameBlock(startingPage?.label ?? site, 11, false, startingPage?.link),
    sub('Recorded settings and data sources'),
    ...model.boundaries.map((value) => ({ text: value, margin: [0, 3, 0, 3] }) as Content),
    note('Report schema ' + report.schemaVersion + '   /   Audit date ' + stamp),
    sub('How counts are calculated'),
    'A finding is one observation. An issue type groups observations under one rule. The same page can appear in several groups. Unverified checks are counted separately, even if a rule also has confirmed findings.',
    sub('How to trace a finding'),
    'The examples link to original addresses. Labels may be shortened for readability. Export the Excel workbook with all priorities selected for full recorded URLs and matching evidence.',
    ...addresses,
    sub('How to interpret priorities'),
    'P1 and P2 identify critical and high priorities. P3 and P4 identify medium and low priorities. Priorities guide review order. Implementation effort depends on the site templates and publishing process.',
  ]);
  const checks = [...new Set(confirmed.map((e) => e.recommendation.verification[0]).filter(Boolean))];
  if (investigations.some((e) => e.rule === 'HREFLANG_RECIPROCITY'))
    checks.push(
      'Inspect both language versions and confirm that their hreflang links point back to each other.',
    );
  if (investigations.length)
    checks.push('Repeat unresolved checks with sufficient evidence. Keep any remaining unknowns open.');
  checks.push(
    'Recrawl with comparable scope, access rules and page limits.',
    'Compare before-and-after reports. Mark a finding resolved only when later evidence verifies the fix.',
  );
  section('Verification checklist', [
    kicker('Post-remediation checklist'),
    heading('Verify the changes'),
    'Run a comparable audit after the approved changes have been deployed. Record any intentional exceptions.',
    ...checks.map((text) =>
      block({
        margin: [0, checks.length > 14 ? 9 : 13, 0, 0],
        columns: [
          { width: 23, canvas: [{ type: 'rect', x: 0, y: 2, w: 10, h: 10, lineWidth: 1, lineColor: teal }] },
          { text },
        ],
      }),
    ),
  ]);
  const output = pdfMake.createPdf({
    info: { title: 'Technical SEO audit', author: 'CrawlSight' },
    pageSize: 'A4',
    pageMargins: [57, 61, 57, 55],
    defaultStyle: { fontSize: 10.5, lineHeight: 1.15, color: ink },
    header: (page) => ({
      margin: [57, 26, 57, 0],
      columns: [
        {
          width: 24,
          svg: '<svg xmlns="http://www.w3.org/2000/svg" width="24" height="18"><g stroke="#08766D" stroke-width="1.8" stroke-linecap="round" fill="none"><path d="M1 5V1H5 M13 1H17V5 M17 13V17H13 M5 17H1V13 M11.5 11.5L14 14"/><circle cx="8.5" cy="8.5" r="3.5"/></g></svg>',
        },
        { text: 'CrawlSight', fontSize: 14, bold: true, color: teal },
        { text: page === 1 ? 'TECHNICAL SEO' : '', fontSize: 9, alignment: 'right', color: muted },
      ],
    }),
    content,
  });
  const bytes = await output.getBuffer();
  if (bytes.length > maxBytes) throw Error(limitError);
  return new Blob([Uint8Array.from(bytes)], { type: 'application/pdf' });
}
