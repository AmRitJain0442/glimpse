// Turns brand/tokens.json into CSS custom properties.
//
// Theme resolution, with no flash of the wrong theme:
//   1. :root holds the light theme.
//   2. With no stored choice, prefers-color-scheme: dark swaps in the dark theme.
//   3. An inline <head> script sets data-theme="light|dark" from localStorage
//      before first paint, and that attribute always wins.
import { THEME_KEYS, type BrandTokens, type ThemeColors } from './brand.ts';

const kebab = (key: string): string => key.replace(/[A-Z]/g, (c) => `-${c.toLowerCase()}`);

function themeBlock(theme: ThemeColors, scheme: 'light' | 'dark'): string {
  const lines = THEME_KEYS.map((key) => `--color-${kebab(key)}:${theme[key]};`);
  return `color-scheme:${scheme};${lines.join('')}`;
}

/** Extracts the cubic-bezier() from the human-readable easing token. */
export function parseEasing(easing: string): string {
  const match = /cubic-bezier\(\s*[-\d.]+\s*,\s*[-\d.]+\s*,\s*[-\d.]+\s*,\s*[-\d.]+\s*\)/.exec(easing);
  if (!match) throw new Error(`[glimpse brand] motion.easing has no cubic-bezier(): ${easing}`);
  return match[0].replace(/\s+/g, '');
}

export function tokensToCss(tokens: BrandTokens): string {
  const { color, motion } = tokens;
  const durations = Object.entries(motion.durationsMs)
    .map(([name, ms]) => `--dur-${name}:${ms}ms;`)
    .join('');
  const shared =
    `--brand-forest:${color.forest};--brand-green:${color.green};--brand-mint:${color.mint};` +
    `--ease-emphasized:${parseEasing(motion.easing)};${durations}`;
  const light = themeBlock(color.light, 'light');
  const dark = themeBlock(color.dark, 'dark');
  return [
    `:root{${shared}${light}}`,
    `@media (prefers-color-scheme:dark){:root:not([data-theme="light"]){${dark}}}`,
    `:root[data-theme="dark"]{${dark}}`,
  ].join('\n');
}
