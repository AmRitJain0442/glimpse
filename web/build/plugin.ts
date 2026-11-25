// Vite plugin that bakes the brand kit into index.html at build (and dev) time:
// colour tokens, dot-matrix headings, the mark, icons and the favicon. The
// result is static HTML, so headings render with no JavaScript and no layout
// shift.
import { join } from 'node:path';
import type { Plugin } from 'vite';
import { parseDotFont } from '../src/dotmatrix.ts';
import { readJsonFile, readTokens } from './brand.ts';
import { assertNoPlaceholders, faviconLink, faviconSvg, renderCustomElements, renderDotElements, type IconSet } from './html.ts';
import { tokensToCss } from './tokens-css.ts';

export interface GlimpseOptions {
  /** Absolute path to the repository's brand/ directory. */
  brandDir: string;
  /** Dot icons available to <g-icon name="…">. */
  icons?: IconSet;
}

const TOKENS_MARKER = '<!-- glimpse:tokens -->';
const FAVICON_MARKER = '<!-- glimpse:favicon -->';

export function glimpse({ brandDir, icons = {} }: GlimpseOptions): Plugin {
  const brandFiles = ['tokens.json', 'dotmatrix-5x7.json'].map((file) => join(brandDir, file));

  return {
    name: 'glimpse-brand',
    configureServer(server) {
      // Brand files live outside the Vite root, so watch them explicitly.
      server.watcher.add(brandFiles);
      server.watcher.on('change', (file) => {
        if (brandFiles.some((brandFile) => brandFile === file)) server.ws.send({ type: 'full-reload' });
      });
    },
    transformIndexHtml: {
      order: 'pre',
      handler(html) {
        for (const marker of [TOKENS_MARKER, FAVICON_MARKER]) {
          if (!html.includes(marker)) throw new Error(`[glimpse] index.html is missing ${marker}`);
        }
        const tokens = readTokens(brandDir);
        const font = parseDotFont(readJsonFile(join(brandDir, 'dotmatrix-5x7.json')));
        const { light, dark } = tokens.color;
        const head = [
          `<meta name="theme-color" content="${light.background}" media="(prefers-color-scheme: light)" />`,
          `<meta name="theme-color" content="${dark.background}" media="(prefers-color-scheme: dark)" />`,
          `<style id="glimpse-tokens">${tokensToCss(tokens)}</style>`,
        ].join('\n    ');

        let out = html
          .replace(TOKENS_MARKER, head)
          .replace(FAVICON_MARKER, faviconLink(faviconSvg(font, { light, dark })));
        out = renderDotElements(out, font);
        out = renderCustomElements(out, font, icons);
        assertNoPlaceholders(out);
        return out;
      },
    },
  };
}
