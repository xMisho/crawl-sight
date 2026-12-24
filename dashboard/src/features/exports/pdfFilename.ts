export function auditStamp(...dates: (string | null | undefined)[]) {
  for (const value of dates) {
    if (!value || !/^\d{4}-\d{2}-\d{2}T.*(?:Z|[+-]\d{2}:?\d{2})$/i.test(value)) continue;
    const date = new Date(value);
    if (Number.isFinite(date.getTime()))
      return date.toISOString().slice(0, 19).replace('T', '_').replaceAll(':', '-') + 'Z';
  }
  return '';
}

// Download adds the format extension after the worker finishes.
export function pdfBasename(website: string, startUrl: string, stamp = '') {
  const clean = (text: string) =>
    text
      .normalize('NFC')
      .replace(/[^\p{L}\p{M}\p{N}.-]+/gu, '_')
      .replace(/^[._-]+|[._-]+$/g, '');
  let name = clean(website);
  if (!name && URL.canParse(startUrl)) name = clean(new URL(startUrl).hostname.replace(/^www\./i, ''));
  // Leave room for the suffix on filesystems with a 255-byte filename limit.
  const suffix = stamp ? '_audit_' + stamp : '_audit';
  const encoder = new TextEncoder();
  while (encoder.encode(name).length > 255 - suffix.length - 4) name = Array.from(name).slice(0, -1).join('');
  return (name || 'Website') + suffix;
}
