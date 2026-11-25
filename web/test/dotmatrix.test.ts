import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { describe, expect, it } from 'vitest';
import { REVEAL_BUDGET_MS, REVEAL_DOT_MS, dotsPath, parseDotFont, renderDotText, renderGrid, runWidth } from '../src/dotmatrix.ts';
import { assertNoPlaceholders, renderCustomElements, renderDotElements } from '../build/html.ts';

const brandFont = JSON.parse(readFileSync(fileURLToPath(new URL('../../brand/dotmatrix-5x7.json', import.meta.url)), 'utf8'));
const font = parseDotFont(brandFont);

/** Number of dots in a rendered string: every dot is one "h0" segment. */
const dotCount = (html: string): number => html.match(/h0/g)?.length ?? 0;
const inkIn = (rows: readonly string[]): number => rows.join('').split('#').length - 1;

describe('parseDotFont', () => {
  it('reads the brand alphabet straight from brand/dotmatrix-5x7.json', () => {
    expect(font.cols).toBe(5);
    expect(font.rows).toBe(7);
    for (const char of 'ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789') expect(font.glyphs[char]).toBeDefined();
    expect(font.glyphs).toEqual(brandFont.glyphs);
    expect(font.mark).toEqual(brandFont.mark.rows);
  });

  it('rejects a glyph with the wrong shape', () => {
    const broken = structuredClone(brandFont);
    broken.glyphs.A = broken.glyphs.A.slice(1);
    expect(() => parseDotFont(broken)).toThrow(/glyph "A" has 6 rows/);
  });

  it('rejects a glyph with stray characters', () => {
    const broken = structuredClone(brandFont);
    broken.glyphs.B[0] = '##x##';
    expect(() => parseDotFont(broken)).toThrow(/glyph "B"/);
  });
});

describe('dotsPath', () => {
  it('centres each dot in its cell and chains with relative moves', () => {
    expect(dotsPath([[0, 0], [0, 2], [3, 2]])).toBe('M.5 .5h0m0 2h0m3 0h0');
  });
});

describe('renderDotText', () => {
  it('draws exactly the ink dots of each glyph', () => {
    const { html } = renderDotText(font, 'GLIMPSE');
    const expected = [...'GLIMPSE'].reduce((sum, char) => sum + inkIn(font.glyphs[char] ?? []), 0);
    expect(dotCount(html)).toBe(expected);
  });

  it('renders lowercase as uppercase', () => {
    expect(renderDotText(font, 'say it').html).toBe(renderDotText(font, 'SAY IT').html);
  });

  it('keeps words whole and reports the widest one', () => {
    const result = renderDotText(font, 'HI COMMUNITY');
    expect(result.html.match(/class="dot-word"/g)).toHaveLength(2);
    expect(result.longestWord).toBe(runWidth(font, 'COMMUNITY'.length));
    expect(result.html).toContain(`--max:${runWidth(font, 9)}`);
  });

  it('can fit whole lines instead of words', () => {
    const result = renderDotText(font, 'HEAR IT.\nDONE.', { fit: 'line' });
    const expected = runWidth(font, 4) + font.wordSpacing + runWidth(font, 3);
    expect(result.longestLine).toBe(expected);
    expect(result.html).toContain(`--max:${expected}`);
  });

  it('splits lines on newlines', () => {
    const { html } = renderDotText(font, 'SAY IT.\nHEAR IT.\nDONE.');
    expect(html.match(/class="dot-line"/g)).toHaveLength(3);
  });

  it('falls back to the body font for characters it lacks, never blank dots', () => {
    const { html } = renderDotText(font, '₹500 नमस्ते');
    expect(html).toContain('<span class="dot-fallback">₹</span>');
    expect(html).toContain('<span class="dot-fallback">नमस्ते</span>');
    expect(dotCount(html)).toBe(inkIn(font.glyphs['5'] ?? []) + 2 * inkIn(font.glyphs['0'] ?? []));
  });

  it('finishes the column reveal inside the 400 ms budget', () => {
    for (const text of ['A', 'DONE.', 'BUILT WITH THE COMMUNITY', 'THE ASSISTANT THAT SEES AND DOES FOR PEOPLE']) {
      const { html, columns } = renderDotText(font, text);
      const step = Number(/--step:([\d.]+)ms/.exec(html)?.[1]);
      expect(step).toBeLessThanOrEqual(12);
      expect((columns - 1) * step + REVEAL_DOT_MS).toBeLessThanOrEqual(REVEAL_BUDGET_MS + 0.5);
    }
  });

  it('hides the dots from assistive technology', () => {
    expect(renderDotText(font, 'HELLO').html).toMatch(/^<span class="dot-text" aria-hidden="true"/);
  });

  it('escapes fallback text', () => {
    expect(renderDotText(font, '<b>').html).toContain('&lt;');
  });
});

describe('renderGrid', () => {
  it('draws the mark with ink, glint and unlit dots in separate paths', () => {
    const svg = renderGrid(font.mark, { className: 'g-mark', showOff: true });
    const off = font.mark.join('').split('.').length - 1;
    const glint = font.mark.join('').split('*').length - 1;
    expect(glint).toBe(1);
    expect(dotCount(/class="dot-off" d="([^"]*)"/.exec(svg)?.[1] ?? '')).toBe(off);
    expect(dotCount(/class="dot-on" d="([^"]*)"/.exec(svg)?.[1] ?? '')).toBe(inkIn(font.mark));
    expect(dotCount(/class="dot-accent" d="([^"]*)"/.exec(svg)?.[1] ?? '')).toBe(1);
    expect(svg).toContain('aria-hidden="true"');
  });

  it('labels the grid when asked', () => {
    expect(renderGrid(['#'], { className: 'x', label: 'Glimpse' })).toContain('role="img" aria-label="Glimpse"');
  });
});

describe('HTML transforms', () => {
  it('keeps the real heading text for screen readers and hides the dots', () => {
    const out = renderDotElements('<h2 id="faq" data-dot>Questions &amp; answers</h2>', font);
    expect(out).toMatch(/^<h2 id="faq" class="dot-reveal"><span class="visually-hidden">Questions &amp; answers<\/span><span class="dot-text" aria-hidden="true"/);
    expect(out).toMatch(/<\/h2>$/);
  });

  it('turns <br> into dot lines and a space for screen readers', () => {
    const out = renderDotElements('<h1 class="t" data-dot="line">Say it.<br>Done.</h1>', font);
    expect(out).toContain(`--max:${runWidth(font, 3) + font.wordSpacing + runWidth(font, 3)}`);
    expect(out).toContain('class="t dot-reveal"');
    expect(out).toContain('<span class="visually-hidden">Say it. Done.</span>');
    expect(out.match(/class="dot-line"/g)).toHaveLength(2);
  });

  it('refuses markup inside dot text', () => {
    expect(() => renderDotElements('<h2 data-dot>Hi <em>there</em></h2>', font)).toThrow(/may only contain text/);
  });

  it('renders icons and fails on unknown ones', () => {
    const icons = { dot: ['#'] };
    expect(renderCustomElements('<g-icon name="dot" class="a"></g-icon>', font, icons)).toContain('class="g-icon a"');
    expect(() => renderCustomElements('<g-icon name="nope"></g-icon>', font, icons)).toThrow(/unknown icon/);
  });

  it('catches leftover placeholders', () => {
    expect(() => assertNoPlaceholders('<p data-dot>x</p>')).toThrow();
    expect(() => assertNoPlaceholders('<p>fine</p>')).not.toThrow();
  });
});

describe('icons', () => {
  it('are rectangular grids of . # * only', async () => {
    const { ICONS } = await import('../src/icons.ts');
    for (const [name, rows] of Object.entries(ICONS)) {
      const width = rows[0]?.length;
      for (const row of rows) {
        expect(row, `icon "${name}"`).toMatch(/^[.#*]+$/);
        expect(row.length, `icon "${name}" row "${row}"`).toBe(width);
      }
    }
  });
});
