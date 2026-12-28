import bidiFactory from 'bidi-js';
import type { Content } from 'pdfmake/interfaces';

const bidi = bidiFactory();

// Keep an RTL phrase in one text object, including embedded numbers, punctuation
// and Latin abbreviations. Splitting by script makes readers copy in paint order.
export function arabicLines(
  value: string,
  size: number,
  bold: boolean,
  available: number,
  link?: string,
): Content[] {
  const lines: Content[] = [];
  function append(line: string) {
    const prefix = line.match(/^Observed (?:title|description) · /)?.[0] ?? '';
    const body = line.slice(prefix.length);
    const phrase = body.replace(/…$/, '');
    const visual =
      prefix +
      bidi.getReorderedString(phrase, bidi.getEmbeddingLevels(phrase, link ? 'ltr' : undefined)) +
      body.slice(phrase.length);
    const text = visual
      .split(/([\u0600-\u06ff].*[\u0600-\u06ff]|[\u0600-\u06ff])/)
      .filter(Boolean)
      .map((run) => {
        if (!/[\u0600-\u06ff]/.test(run)) return { text: run };
        // Fontkit reverses the run and mirrors brackets when shaping Arabic.
        const logical = Array.from(run)
          .reverse()
          .map((c) => bidi.getMirroredCharacter(c) ?? c)
          .join('');
        return {
          text: logical,
          font: 'Arabic',
          noWrap: true,
          fontFeatures: { rlig: false } as unknown as [],
        };
      });
    lines.push({ text, link, bold, fontSize: size });
  }
  let line = '',
    units = 0;
  // Keep slashes with their segment and avoid separating words of one RTL slug.
  // For long links prefer a line break between the origin and the path.
  const tokens = link ? (value.match(/[^/]+\/*|\/+/g) ?? [value]) : value.split(/(?<=[ /-])/);
  // An uninterrupted slug or metadata token may be wider than a whole row.
  const maxToken = Math.max(1, Math.floor(available / size));
  for (const part of tokens.flatMap((token) =>
    token.length <= maxToken ? [token] : (token.match(new RegExp('.{1,' + maxToken + '}', 'gu')) ?? []),
  )) {
    const cost = Array.from(part).reduce(
      (n, c) => n + (/[il .:/]/.test(c) ? 0.32 : /[mwMW]/.test(c) ? 0.96 : 0.56),
      0,
    );
    if (line && units + cost > available / size) {
      append(line.trimEnd());
      line = '';
      units = 0;
    }
    line += part;
    units += cost;
  }
  if (line) append(line);
  return lines;
}
