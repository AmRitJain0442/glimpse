// HTML transforms for index.html. Kept separate from the Vite plugin so the
// unit tests can run them on small snippets.
//
// Authoring syntax (only ever used in our own index.html):
//   <h2 data-dot>How it works</h2>    → dot-matrix heading, real text kept for AT
//   <h1 data-dot="line">Say it.<br>Hear it.</h1>
//                                     → <br> forces a dot line break; "line"
//                                       shrinks dots so no line ever wraps
//   <g-mark class="…" off></g-mark>   → the Glimpse eye mark ("off" draws unlit dots)
//   <g-icon name="mic" class="…" off></g-icon>
//   <!-- glimpse:favicon -->          → inline SVG favicon built from the mark
import { dotStroke, dotsPath, escapeHtml, renderDotText, renderGrid, type DotFont } from '../src/dotmatrix.ts';

export type IconSet = Readonly<Record<string, readonly string[]>>;

const DOT_ELEMENT = /<(h[1-6]|p|span|div|strong)(\s[^>]*?)?\sdata-dot(?:="(word|line)?")?(\s[^>]*)?>([\s\S]*?)<\/\1>/g;
const CUSTOM = /<g-(mark|icon)(\s[^>]*)?>\s*<\/g-\1>/g;
const ATTR = /([a-zA-Z][\w-]*)(?:="([^"]*)")?/g;
const ENTITIES: Record<string, string> = {
  amp: '&',
  apos: "'",
  '#39': "'",
  quot: '"',
  rsquo: '’',
  lsquo: '‘',
  nbsp: ' ',
  ndash: '–',
  mdash: '—',
};

function fail(message: string): never {
  throw new Error(`[glimpse html] ${message}`);
}

function decodeEntities(text: string): string {
  return text.replace(/&([#\w]+);/g, (whole, name: string) => {
    const value = ENTITIES[name];
    if (value === undefined) fail(`unsupported entity ${whole} in dot text`);
    return value;
  });
}

function parseAttrs(source: string): Map<string, string> {
  const attrs = new Map<string, string>();
  for (const match of source.matchAll(ATTR)) attrs.set(match[1] ?? '', match[2] ?? '');
  return attrs;
}

function withClass(attrs: string, extra: string): string {
  if (/\sclass="/.test(attrs)) return attrs.replace(/\sclass="([^"]*)"/, (_, existing: string) => ` class="${existing} ${extra}"`);
  return `${attrs} class="${extra}"`;
}

/** Replaces every data-dot element with real text plus aria-hidden dot SVG. */
export function renderDotElements(html: string, font: DotFont): string {
  return html.replace(DOT_ELEMENT, (_whole, tag: string, before = '', fit = 'word', after = '', inner: string) => {
    const lines = inner.split(/<br\s*\/?>/i).map((line) => {
      if (/[<>]/.test(line)) fail(`data-dot <${tag}> may only contain text and <br>: ${inner.trim()}`);
      return decodeEntities(line).replace(/\s+/g, ' ').trim();
    });
    const spoken = lines.filter(Boolean).join(' ');
    const { html: dots } = renderDotText(font, lines.join('\n'), { fit: fit === 'line' ? 'line' : 'word' });
    const attrs = withClass(`${before}${after}`, 'dot-reveal');
    return `<${tag}${attrs}><span class="visually-hidden">${escapeHtml(spoken)}</span>${dots}</${tag}>`;
  });
}

/** Replaces <g-mark> and <g-icon> placeholders with inline SVG. */
export function renderCustomElements(html: string, font: DotFont, icons: IconSet): string {
  return html.replace(CUSTOM, (_whole, kind: 'mark' | 'icon', rawAttrs = '') => {
    const attrs = parseAttrs(rawAttrs);
    const extraClass = attrs.get('class') ?? '';
    const showOff = attrs.has('off');
    const label = attrs.get('label');
    const base = { showOff, ...(label ? { label } : {}) };
    if (kind === 'mark') {
      return renderGrid(font.mark, { ...base, className: `g-mark ${extraClass}`.trim() });
    }
    const name = attrs.get('name') ?? fail('<g-icon> needs a name');
    const rows = icons[name] ?? fail(`unknown icon "${name}"`);
    return renderGrid(rows, { ...base, className: `g-icon ${extraClass}`.trim() });
  });
}

/** An SVG favicon of the mark that follows the system colour scheme. */
export function faviconSvg(font: DotFont, colors: { light: Record<string, string>; dark: Record<string, string> }): string {
  const width = Math.max(...font.mark.map((row) => row.length));
  const size = width + 2;
  const top = (size - font.mark.length) / 2;
  const on: Array<[number, number]> = [];
  const accent: Array<[number, number]> = [];
  font.mark.forEach((row, y) => {
    [...row].forEach((cell, x) => {
      if (cell === '#') on.push([x, y]);
      if (cell === '*') accent.push([x, y]);
    });
  });
  const { light, dark } = colors;
  const style =
    `rect{fill:${light['background']}}.i{stroke:${light['onBackground']}}.a{stroke:${light['primary']}}` +
    `@media(prefers-color-scheme:dark){rect{fill:${dark['background']}}.i{stroke:${dark['onBackground']}}.a{stroke:${dark['primary']}}}`;
  const offset = [1, top] as const;
  return (
    `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${size} ${size}"><style>${style}</style>` +
    `<rect width="${size}" height="${size}" rx="2"/><g ${dotStroke(0.42)}>` +
    `<path class="i" d="${dotsPath(on, offset)}"/><path class="a" d="${dotsPath(accent, offset)}"/></g></svg>`
  );
}

export function faviconLink(svg: string): string {
  return `<link rel="icon" type="image/svg+xml" href="data:image/svg+xml,${encodeURIComponent(svg)}" />`;
}

/** Throws if any placeholder survived, so a typo can never ship. */
export function assertNoPlaceholders(html: string): void {
  const leftover = /data-dot\b|<g-(mark|icon)\b|<!-- glimpse:/.exec(html);
  if (leftover) fail(`unprocessed placeholder near: ${html.slice(leftover.index, leftover.index + 80)}`);
}
