// Packaged dashboards serve only JS and CSS. Register local font bytes so the
// same bundle works offline without a font URL or a change to the server CSP.
import latin from '@fontsource-variable/inter/files/inter-latin-wght-normal.woff2?inline';
import extended from '@fontsource-variable/inter/files/inter-latin-ext-wght-normal.woff2?inline';

for (const source of [extended, latin]) {
  const bytes = Uint8Array.from(atob(source.split(',')[1]), (char) => char.charCodeAt(0));
  document.fonts.add(new FontFace('Inter Variable', bytes, { weight: '100 900' }));
}
