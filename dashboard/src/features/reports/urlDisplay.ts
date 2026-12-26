// Decode only non-ASCII UTF-8 for display. Keep escapes such as %2F, %26 and %25 literal.
export function readableUrl(value: string) {
  return value.replace(
    /(?:%[c-d][0-9a-f]%[89ab][0-9a-f]|%e[0-9a-f](?:%[89ab][0-9a-f]){2}|%f[0-4](?:%[89ab][0-9a-f]){3})/gi,
    (bytes) => {
      try {
        const char = decodeURIComponent(bytes);
        return /[\p{C}\p{Z}]/u.test(char) ? bytes : char;
      } catch {
        return bytes;
      }
    },
  );
}

export function urlPreview(value: string, limit: number, peers: readonly string[] = []) {
  const chars = Array.from(readableUrl(value));
  if (chars.length <= limit) return chars.join('');
  const head = Math.floor(limit / 3);
  const tail = chars.length - (limit - head - 1);
  // Keep the first differing characters visible even when both ends match.
  let focus = -1;
  let earliest = tail;
  for (const peer of peers) {
    if (peer === value) continue;
    const other = Array.from(readableUrl(peer));
    let i = 0;
    while (i < chars.length && chars[i] === other[i]) i++;
    if (i >= head && i < tail) {
      earliest = Math.min(earliest, i);
      focus = Math.max(focus, i);
    }
  }
  if (focus >= 0) {
    const size = limit - head - 2;
    // A third peer can differ in the path while another differs only in the query.
    if (size >= 20 && focus - earliest >= Math.floor(size / 2)) {
      const half = Math.floor((size - 1) / 2);
      const windowAt = (i: number) => chars.slice(i - 4, i - 4 + half).join('');
      return chars.slice(0, head).join('') + '…' + windowAt(earliest) + '…' + windowAt(focus) + '…';
    }
    const start = Math.min(chars.length - size, Math.max(head, focus - Math.floor(size / 3)));
    return (
      chars.slice(0, head).join('') +
      '…' +
      chars.slice(start, start + size).join('') +
      (start + size < chars.length ? '…' : '')
    );
  }
  return chars.slice(0, head).join('') + '…' + chars.slice(tail).join('');
}
