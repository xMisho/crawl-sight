import { expect, it } from 'vitest';
import { readableUrl, urlPreview } from './urlDisplay';

it('keeps delimiters, escaped controls, malformed escapes and path boundaries visible', () => {
  expect(readableUrl('/%E4%B8%AD//%C3%A7/?q=%D8%B4%26x%3Dy%2F%25#%E2%80%AE%FF')).toBe(
    '/中//ç/?q=ش%26x%3Dy%2F%25#%E2%80%AE%FF',
  );
  expect(readableUrl('/a//b/?id=1&id=2#top')).toBe('/a//b/?id=1&id=2#top');
});
it('keeps the distinguishing query value visible with long shared paths and suffixes', () => {
  const urls = ['one', 'two'].map((id) => '/docs/'.repeat(40) + '?id=' + id + '&ref=' + 'x'.repeat(100));
  expect(urlPreview(urls[0], 48, urls)).toContain('id=one');
  expect(urlPreview(urls[1], 48, urls)).toContain('id=two');
});
