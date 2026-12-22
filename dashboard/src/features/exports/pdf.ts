import pdfMake from 'pdfmake/build/pdfmake';
import fonts from 'pdfmake/build/vfs_fonts';
import type { Content } from 'pdfmake/interfaces';
import type { ReportDetails } from '../reports/professional';
import type { Model } from './data';
import { labels } from '../reports/actionPlan';

pdfMake.addVirtualFileSystem(fonts);

// Roboto lacks Arabic shaping and CJK glyphs. Let the browser shape these short
// user-provided fields with its installed fonts, leaving Latin text selectable.
async function nameBlock(value: string, size: number, bold: boolean): Promise<Content> {
  const margin: [number, number, number, number] = bold ? [0, 6, 0, 4] : [0, 0, 0, 0];
  if (!/[^\p{Script=Latin}\p{Script=Common}\p{Script=Inherited}]/u.test(value))
    return { text: value, fontSize: size, bold, margin };
  const width = 504, scale = 3;
  const canvas = new OffscreenCanvas(width * scale, 1);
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
  ctx.fillStyle = '#172639';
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
  return { image, width, margin };
}

export async function pdf(model: Model, details: ReportDetails) {
  const teal = '#0f766e';
  const muted = '#475569';
  const heading = (text: string): Content => ({ text, bold: true, fontSize: 19, margin: [0, 0, 0, 14] });
  const sub = (text: string): Content => ({ text, bold: true, color: teal, fontSize: 12, margin: [0, 13, 0, 5] });
  const note = (text: string): Content => ({ text, color: muted, fontSize: 9, margin: [0, 4, 0, 4] });
  const short = (s: string) => s.length > 220 ? s.slice(0, 219) + '…' : s;
  const content: Content[] = [
    { text: 'TECHNICAL SEO AUDIT', color: teal, bold: true, characterSpacing: 2 },
    await nameBlock(details.website || short(model.startUrl), 25, true),
    details.client ? await nameBlock('Prepared for ' + details.client, 10, false) : '',
    note([details.website && short(model.startUrl), model.finishedAt || model.startedAt].filter(Boolean).join('   •   ')),
    sub('01   Executive summary'),
    `${model.fetched} of ${model.discovered} discovered URLs fetched   •   ${model.findings} findings   •   ${model.unverified} unverified`,
    ...model.boundaries.map(s => note(short(s))),
    sub('Issues by priority'),
    { table: { widths: ['*','*','*','*'], body: [model.priorities.map(({ level, count }) => ({
      stack: [{ text: String(count), bold: true, fontSize: 19 }, level + ' · ' + labels[level]],
      fillColor: '#edf6f5', margin: [7, 6, 7, 6],
    }))] }, layout: 'noBorders' },
    sub('Key findings'),
    ...model.actions.slice(0,3).map(a => a.priority + '    ' + a.title + '    ·    Affected URLs ' + a.affectedCount),
    model.actions.length ? '' : 'No prioritized issues recorded within the observed scope.',
    sub('Indexability and technical status'),
    { columns: Object.entries(model.health).reduce<Content[][]>((cols, [label, value], i) => {
      cols[Math.floor(i/3)].push(label.replace(/([A-Z])/g, ' $1').toUpperCase() + '   ' + value);
      return cols;
    }, [[],[],[]]) },
    note('Eligibility reflects observed HTML and directives. Actual search engine indexing is unknown.'),
    ...(model.notes.length ? [sub('Evidence limitations'), { ul: model.notes }] : []),
  ];
  if (model.actions.length) {
    content.push({ text: '02   Detailed SEO analysis', pageBreak: 'before', bold: true, fontSize: 19 });
    for (const section of model.sections) {
      content.push(sub(section.name));
      for (const i of section.indexes) {
        const a = model.actions[i];
        content.push({ unbreakable: true, stack: [
          { text: '#' + (i+1) + '   ' + a.priority + '   ' + a.title, bold: true, margin: [0,8,0,2] },
          note(`Findings ${a.findingCount}   •   Unverified ${a.unverifiedCount}   •   Affected URLs ${a.affectedCount}`),
          a.unverifiedCount === a.findingCount ? 'Verification is required.' : a.explanation,
          note([a.rationale, ...a.limitations].join(' ')),
        ] });
      }
    }
    content.push({ pageBreak: 'before', stack: [heading('03   Remediation roadmap'),
      note('Current guidance for representative findings. Verify each URL. Up to three URLs are shown per issue. Use the workbook for complete lists.')] });
    const roadmap = model.actions.map((a, i) => {
      const r = a.example;
      return { unbreakable: true, stack: [
        sub('#' + (i+1) + '   ' + a.priority + '   ' + a.title),
        ...a.urls.map(url => note(short(url))),
        ...(r ? [{ text: r.action, bold: true }, ...(r.target ? [note('Target · ' + short(r.target))] : []),
          { ol: r.steps, margin: [0,5,0,5] as [number,number,number,number] },
          'Verification · ' + r.verification.join(' '), note(r.caveats.join(' '))]
          : ['Verify the original evidence before making changes.']),
      ] };
    });
    // Keep the final pair together when both have short, single-URL examples.
    const pair = roadmap.length > 1 && model.actions.slice(-2).every(a =>
      a.urls.length <= 1 && (a.urls[0]?.length ?? 0) < 100 && (a.example?.target?.length ?? 0) < 100);
    if (pair) {
      const last = roadmap.splice(-2);
      content.push(...roadmap, { unbreakable: true, stack: last.flatMap(block => block.stack) });
    } else content.push(...roadmap);
  }
  const bytes = await pdfMake.createPdf({
    info: { title: 'Technical SEO audit', author: 'CrawlSight' },
    pageSize: 'A4', pageMargins: [44,60,44,52], defaultStyle: { fontSize: 10, lineHeight: 1.28, color: '#172639' },
    header: { text: 'CrawlSight     /     AUDIT REPORT', color: teal, fontSize: 9, bold: true, margin: [44,24] },
    footer: (page, total) => ({ text: page + '   /   ' + total, alignment: 'right', color: muted, margin: [44,16] }),
    content,
  }).getBuffer();
  return new Blob([Uint8Array.from(bytes)], { type: 'application/pdf' });
}
