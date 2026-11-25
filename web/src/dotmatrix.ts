// Glimpse Dot 5x7 renderer.
//
// Pure functions, no DOM and no file system: the Vite plugin calls them at
// build time to turn headings into SVG dots, and the unit tests call them
// directly. The glyphs come from brand/dotmatrix-5x7.json; nothing here
// hard-codes a letter shape.
//
// Output contract for a heading:
//   <span class="dot-text" aria-hidden="true" style="--max:…;--step:…">
//     <span class="dot-line"><span class="dot-word"><svg>…</svg></span>…</span>
//   </span>
// The heading keeps its real text in a visually hidden span, so screen
// readers, search engines, Find in page and translation all see words.

/** Radius of a lit dot as a fraction of the dot pitch. Matches brand/generate.py. */
export const DOT_RADIUS = 0.38;

/** The whole reveal must finish inside this window (brand motion token). */
export const REVEAL_BUDGET_MS = 400;
/** Preferred per-column stagger (brand motion token). */
export const REVEAL_STEP_MS = 12;
/** How long one column takes to light (emitted as --dot for dots.css). */
export const REVEAL_DOT_MS = 40;

export interface DotFont {
  name: string;
  cols: number;
  rows: number;
  letterSpacing: number;
  wordSpacing: number;
  glyphs: Record<string, readonly string[]>;
  mark: readonly string[];
}

export interface RenderedText {
  html: string;
  /** Total lit-able columns across every word, used for the reveal stagger. */
  columns: number;
  /** Widest single word in dot columns; a word never breaks across lines. */
  longestWord: number;
  /** Widest line in dot columns, including word spacing. */
  longestLine: number;
}

export interface DotTextOptions {
  /**
   * What must fit the container without wrapping: each word (default), or each
   * whole line, for short display lines such as the hero.
   */
  fit?: 'word' | 'line';
}

type Segment = { kind: 'dots'; chars: string } | { kind: 'fallback'; chars: string };

function invalid(message: string): never {
  throw new Error(`[glimpse dotmatrix] ${message}`);
}

function checkRows(label: string, rows: unknown, width: number | null, height: number | null, alphabet: RegExp): string[] {
  if (!Array.isArray(rows) || rows.some((row) => typeof row !== 'string')) invalid(`${label} must be an array of strings`);
  const list = rows as string[];
  if (height !== null && list.length !== height) invalid(`${label} has ${list.length} rows, expected ${height}`);
  const w = width ?? list[0]?.length ?? 0;
  for (const row of list) {
    if (row.length !== w) invalid(`${label} has a row of width ${row.length}, expected ${w}`);
    if (!alphabet.test(row)) invalid(`${label} has characters outside ${alphabet.source}: "${row}"`);
  }
  return list;
}

/** Validates the brand JSON so a malformed glyph fails the build, not the page. */
export function parseDotFont(raw: unknown): DotFont {
  if (typeof raw !== 'object' || raw === null) invalid('font JSON must be an object');
  const data = raw as Record<string, unknown>;
  const cols = data['cols'];
  const rows = data['rows'];
  const letterSpacing = data['letterSpacing'];
  const wordSpacing = data['wordSpacing'];
  for (const [key, value] of Object.entries({ cols, rows, letterSpacing, wordSpacing })) {
    if (!Number.isInteger(value) || (value as number) < 0) invalid(`"${key}" must be a non-negative integer`);
  }
  const glyphsRaw = data['glyphs'];
  if (typeof glyphsRaw !== 'object' || glyphsRaw === null) invalid('"glyphs" must be an object');
  const glyphs: Record<string, string[]> = {};
  for (const [char, glyphRows] of Object.entries(glyphsRaw)) {
    if ([...char].length !== 1) invalid(`glyph key "${char}" must be a single character`);
    glyphs[char] = checkRows(`glyph "${char}"`, glyphRows, cols as number, rows as number, /^[.#]+$/);
  }
  const markRaw = (data['mark'] as { rows?: unknown } | undefined)?.rows;
  const mark = checkRows('mark', markRaw, null, null, /^[.#*]+$/);
  return {
    name: typeof data['name'] === 'string' ? data['name'] : 'Glimpse Dot 5x7',
    cols: cols as number,
    rows: rows as number,
    letterSpacing: letterSpacing as number,
    wordSpacing: wordSpacing as number,
    glyphs,
    mark,
  };
}

const num = (n: number): string => {
  const s = (Math.round(n * 1000) / 1000).toString();
  return s.startsWith('0.') ? s.slice(1) : s.startsWith('-0.') ? `-${s.slice(2)}` : s;
};

/**
 * SVG path data for a set of dots, one zero-length segment per dot. Drawn with
 * a round line cap (see DOT_STROKE) each segment renders as a circle of
 * diameter 2 × DOT_RADIUS, about a quarter of the bytes of arc-drawn circles.
 * Dot (x, y) is centred in grid cell (x, y).
 */
export function dotsPath(dots: ReadonlyArray<readonly [number, number]>, offset: readonly [number, number] = [0, 0]): string {
  let path = '';
  let prev: readonly [number, number] | null = null;
  for (const [gx, gy] of dots) {
    const x = gx + 0.5 + offset[0];
    const y = gy + 0.5 + offset[1];
    path += prev ? `m${num(x - prev[0])} ${num(y - prev[1])}h0` : `M${num(x)} ${num(y)}h0`;
    prev = [x, y];
  }
  return path;
}

/** Presentation attributes that turn dotsPath() segments into round dots. */
export function dotStroke(radius = DOT_RADIUS): string {
  return `fill="none" stroke="currentColor" stroke-width="${num(radius * 2)}" stroke-linecap="round"`;
}

export const DOT_STROKE = dotStroke();

export function escapeHtml(text: string): string {
  return text.replace(/[&<>"']/g, (c) => `&${{ '&': 'amp', '<': 'lt', '>': 'gt', '"': 'quot', "'": '#39' }[c]};`);
}

function segmentsOf(font: DotFont, word: string): Segment[] {
  const segments: Segment[] = [];
  for (const char of word) {
    const kind = font.glyphs[char] ? 'dots' : 'fallback';
    const last = segments.at(-1);
    if (last && last.kind === kind) last.chars += char;
    else segments.push({ kind, chars: char });
  }
  return segments;
}

/** Width in dot columns of a run of glyphs, excluding trailing letter spacing. */
export function runWidth(font: DotFont, length: number): number {
  return length === 0 ? 0 : length * font.cols + (length - 1) * font.letterSpacing;
}

/**
 * Renders display text as dot-matrix SVG. Lowercase renders as uppercase.
 * Characters missing from the font fall back to the body font (never to blank
 * dots), so Hindi or a rupee sign still reads correctly.
 * Lines are separated by "\n"; words by whitespace.
 */
export function renderDotText(font: DotFont, text: string, options: DotTextOptions = {}): RenderedText {
  let column = 0;
  let longestWord = 0;
  let longestLine = 0;
  const lines = text
    .toUpperCase()
    .split('\n')
    .map((line) => line.trim().split(/\s+/).filter(Boolean))
    .filter((words) => words.length > 0);
  if (lines.length === 0) invalid('display text is empty');

  const linesHtml = lines.map((words) => {
    let lineWidth = (words.length - 1) * font.wordSpacing;
    const wordsHtml = words.map((word) => {
      let wordWidth = 0;
      const segmentsHtml = segmentsOf(font, word).map((segment, index) => {
        if (index > 0) wordWidth += font.letterSpacing;
        const chars = [...segment.chars];
        if (segment.kind === 'fallback') {
          wordWidth += runWidth(font, chars.length);
          return `<span class="dot-fallback">${escapeHtml(segment.chars)}</span>`;
        }
        const width = runWidth(font, chars.length);
        wordWidth += width;
        const byColumn = new Map<number, Array<[number, number]>>();
        chars.forEach((char, charIndex) => {
          const glyph = font.glyphs[char] ?? [];
          const x0 = charIndex * (font.cols + font.letterSpacing);
          glyph.forEach((row, y) => {
            [...row].forEach((cell, x) => {
              if (cell !== '#') return;
              const list = byColumn.get(x0 + x) ?? [];
              list.push([x0 + x, y]);
              byColumn.set(x0 + x, list);
            });
          });
        });
        const paths = [...byColumn.keys()]
          .sort((a, b) => a - b)
          .map((x) => `<path style="--c:${column + x}" d="${dotsPath(byColumn.get(x) ?? [])}"/>`)
          .join('');
        column += width + font.letterSpacing;
        return `<svg class="dot-svg" viewBox="0 0 ${width} ${font.rows}" style="--w:${width}" ${DOT_STROKE}>${paths}</svg>`;
      });
      longestWord = Math.max(longestWord, wordWidth);
      lineWidth += wordWidth;
      return `<span class="dot-word">${segmentsHtml.join('')}</span>`;
    });
    longestLine = Math.max(longestLine, lineWidth);
    return `<span class="dot-line">${wordsHtml.join('')}</span>`;
  });

  const columns = Math.max(column - font.letterSpacing, 1);
  const step = Math.min(REVEAL_STEP_MS, (REVEAL_BUDGET_MS - REVEAL_DOT_MS) / Math.max(columns - 1, 1));
  const fit = options.fit === 'line' ? longestLine : longestWord;
  const style = `--max:${fit};--rows:${font.rows};--ls:${font.letterSpacing};--ws:${font.wordSpacing};--step:${num(step)}ms;--dot:${REVEAL_DOT_MS}ms`;
  return {
    html: `<span class="dot-text" aria-hidden="true" style="${style}">${linesHtml.join('')}</span>`,
    columns,
    longestWord,
    longestLine,
  };
}

export interface GridOptions {
  /** Class on the <svg>. */
  className: string;
  /** Draw unlit cells ('.') as dim dots, like an LED panel. */
  showOff?: boolean;
  /** Accessible label. Without one the SVG is decorative and aria-hidden. */
  label?: string;
}

/**
 * Renders a small dot grid (the mark, icons). '#' is an ink dot, '*' an accent
 * dot, '.' an unlit dot. Each kind is one <path> so CSS can colour its stroke.
 */
export function renderGrid(rows: readonly string[], options: GridOptions): string {
  const width = Math.max(...rows.map((row) => row.length));
  const groups: Record<'off' | 'on' | 'accent', Array<[number, number]>> = { off: [], on: [], accent: [] };
  rows.forEach((row, y) => {
    [...row].forEach((cell, x) => {
      if (cell === '#') groups.on.push([x, y]);
      else if (cell === '*') groups.accent.push([x, y]);
      else if (cell === '.' && options.showOff) groups.off.push([x, y]);
      else if (cell !== '.') invalid(`grid cell "${cell}" is not one of . # *`);
    });
  });
  const paths = (['off', 'on', 'accent'] as const)
    .filter((kind) => groups[kind].length > 0)
    .map((kind) => `<path class="dot-${kind}" d="${dotsPath(groups[kind])}"/>`)
    .join('');
  const a11y = options.label
    ? `role="img" aria-label="${escapeHtml(options.label)}"`
    : 'aria-hidden="true" focusable="false"';
  return `<svg class="${escapeHtml(options.className)}" viewBox="0 0 ${width} ${rows.length}" style="--w:${width};--h:${rows.length}" ${DOT_STROKE} ${a11y}>${paths}</svg>`;
}
