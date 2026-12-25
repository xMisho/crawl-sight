import { readableUrl } from './urlDisplay';

// Keep original spelling accessible even when a visible label contains decoded characters.
export function UrlText({ value }: { value: string }) {
  return (
    <bdi dir="ltr" className="report-url" title={value}>
      {readableUrl(value)}
    </bdi>
  );
}

export function urlCell(value: string | number | undefined) {
  return typeof value === 'string' && /^https?:\/\//i.test(value) ? <UrlText value={value} /> : value;
}
