import { strToU8, zipSync } from 'fflate';
import { cell, limitError, maxBytes, type Table } from './data';

const main = 'http://schemas.openxmlformats.org/spreadsheetml/2006/main';
const office = 'http://schemas.openxmlformats.org/officeDocument/2006/relationships';
const types = 'application/vnd.openxmlformats-officedocument.spreadsheetml.';
const mime = types + 'sheet';
const styles = `<styleSheet xmlns="${main}">
<fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><color rgb="FFFFFFFF"/><sz val="11"/><name val="Calibri"/></font></fonts>
<fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill><fill><patternFill patternType="solid"><fgColor rgb="FF115E59"/></patternFill></fill></fills>
<borders count="1"><border/></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
<cellXfs count="2"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment wrapText="1" vertical="top"/></xf>
<xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFill="1" applyFont="1"/></cellXfs>
<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>`;

function xml(s: string) {
  return s
    .replace(/[\uD800-\uDFFF]/gu, '�')
    .replace(/_x[0-9a-f]{4}_/gi, (match) => '_x005F_' + match.slice(1))
    .replace(/[\x00-\x08\x0b\x0c\x0e-\x1f\ufffe\uffff]/g, '�')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;');
}

function relationships(entries: string[][]) {
  return strToU8(
    '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">' +
      entries
        .map(
          ([type, path], i) => `<Relationship Id="rId${i + 1}" Type="${office}/${type}" Target="${path}"/>`,
        )
        .join('') +
      '</Relationships>',
  );
}

// Only fixed sheet names and typed scalar cells. Audit text never becomes a formula or a relationship.
export function workbook(tables: Record<string, Table>) {
  const sheets: [string, Table][] = Object.entries(tables).map(([name, table]) => [name, { ...table }]);
  // Excel caps a cell at 32,767 characters. Preserve long evidence in ordered, addressable parts.
  const overflow: unknown[][] = [];
  let remaining = maxBytes;
  for (const [name, table] of sheets) {
    table.rows = table.rows.map((row, index) =>
      row.map((value, column) => {
        if (value == null || typeof value === 'number') return value;
        const text = cell(value);
        remaining -= text.length;
        if (remaining < 0) throw Error(limitError);
        if (text.length <= 32767) return text;
        const first = overflow.length + 2;
        for (let offset = 0, part = 1; offset < text.length; part++) {
          let end = Math.min(offset + 32000, text.length);
          if (end < text.length && /[\uD800-\uDBFF]/.test(text[end - 1])) end--;
          overflow.push([name, index + 2, table.headers[column], part, text.slice(offset, end)]);
          offset = end;
        }
        return 'See Long values, rows ' + first + '–' + (overflow.length + 1);
      }),
    );
  }
  if (overflow.length)
    sheets.push(['Long values', { headers: ['Sheet', 'Row', 'Column', 'Part', 'Value'], rows: overflow }]);
  const paths = sheets.map((_, i) => 'worksheets/sheet' + (i + 1) + '.xml');
  const files: Record<string, Uint8Array> = {
    '_rels/.rels': relationships([['officeDocument', 'xl/workbook.xml']]),
    'xl/_rels/workbook.xml.rels': relationships([
      ...paths.map((p) => ['worksheet', p]),
      ['styles', 'styles.xml'],
    ]),
    'xl/styles.xml': strToU8(styles),
    'xl/workbook.xml': strToU8(
      `<workbook xmlns="${main}" xmlns:r="${office}"><sheets>` +
        sheets
          .map(([name], i) => `<sheet name="${xml(name)}" sheetId="${i + 1}" r:id="rId${i + 1}"/>`)
          .join('') +
        '</sheets></workbook>',
    ),
    '[Content_Types].xml': strToU8(
      `<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
      <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
      <Default Extension="xml" ContentType="application/xml"/>
      <Override PartName="/xl/workbook.xml" ContentType="${types}sheet.main+xml"/>
      <Override PartName="/xl/styles.xml" ContentType="${types}styles+xml"/>` +
        paths.map((p) => `<Override PartName="/xl/${p}" ContentType="${types}worksheet+xml"/>`).join('') +
        '</Types>',
    ),
  };
  let bytes = 0;
  sheets.forEach(([, { headers, rows }], i) => {
    const cols = headers.map((name, j) => {
      const width =
        /URL|evidence|action|steps|verification|value|target|source|message|rationale|caveats/i.test(name)
          ? 54
          : 26;
      return `<col min="${j + 1}" max="${j + 1}" width="${width}" customWidth="1"/>`;
    });
    const parts = [
      `<worksheet xmlns="${main}"><sheetViews><sheetView workbookViewId="0"><pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/></sheetView></sheetViews><cols>${cols.join('')}</cols><sheetData>`,
    ];
    for (const [index, row] of [headers, ...rows].entries()) {
      const line =
        '<row r="' +
        (index + 1) +
        '">' +
        row
          .map((value) => {
            if (typeof value === 'number') return '<c t="n"><v>' + value + '</v></c>';
            const text = cell(value);
            if (text.length > 32767)
              throw Error(
                'A cell exceeds Excel’s 32,767 character limit. Use JSON to preserve all evidence.',
              );
            return (
              '<c t="inlineStr" s="' +
              (index ? 0 : 1) +
              '"><is><t xml:space="preserve">' +
              xml(text) +
              '</t></is></c>'
            );
          })
          .join('') +
        '</row>';
      bytes += strToU8(line).length;
      if (bytes > maxBytes) throw Error(limitError);
      parts.push(line);
    }
    parts.push(
      `</sheetData><autoFilter ref="A1:${String.fromCharCode(64 + headers.length)}${rows.length + 1}"/></worksheet>`,
    );
    files['xl/' + paths[i]] = strToU8(parts.join(''));
  });
  return new Blob([Uint8Array.from(zipSync(files, { level: 4 }))], { type: mime });
}
