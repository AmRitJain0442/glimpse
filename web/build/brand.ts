// Loads Glimpse's brand kit (../brand) at build time. The website never keeps
// its own copy of colours or glyphs: everything is read from these files so the
// site cannot drift from the brand.
import { readFileSync } from 'node:fs';
import { join } from 'node:path';

export const THEME_KEYS = [
  'background',
  'surface',
  'surfaceVariant',
  'outline',
  'onBackground',
  'onSurfaceVariant',
  'primary',
  'onPrimary',
  'accent',
  'dotOff',
  'error',
] as const;

export type ThemeKey = (typeof THEME_KEYS)[number];
export type ThemeColors = Record<ThemeKey, string>;

export interface BrandTokens {
  color: {
    forest: string;
    green: string;
    mint: string;
    light: ThemeColors;
    dark: ThemeColors;
  };
  motion: {
    easing: string;
    durationsMs: Record<'micro' | 'short' | 'medium' | 'long', number>;
  };
}

const HEX = /^#[0-9A-F]{6}$/i;

function fail(message: string): never {
  throw new Error(`[glimpse brand] ${message}`);
}

function readJson(path: string): unknown {
  try {
    return JSON.parse(readFileSync(path, 'utf8'));
  } catch (error) {
    fail(`could not read ${path}: ${(error as Error).message}`);
  }
}

function checkTheme(name: string, value: unknown): ThemeColors {
  if (typeof value !== 'object' || value === null) fail(`color.${name} is missing`);
  const theme = value as Record<string, unknown>;
  for (const key of THEME_KEYS) {
    const colour = theme[key];
    if (typeof colour !== 'string' || !HEX.test(colour)) {
      fail(`color.${name}.${key} must be a #RRGGBB hex colour, got ${String(colour)}`);
    }
  }
  return theme as ThemeColors;
}

export function readTokens(brandDir: string): BrandTokens {
  const raw = readJson(join(brandDir, 'tokens.json')) as Partial<BrandTokens> | null;
  if (!raw?.color || !raw.motion) fail('tokens.json needs "color" and "motion"');
  for (const key of ['forest', 'green', 'mint'] as const) {
    if (!HEX.test(raw.color[key] ?? '')) fail(`color.${key} must be a hex colour`);
  }
  checkTheme('light', raw.color.light);
  checkTheme('dark', raw.color.dark);
  return raw as BrandTokens;
}

export function readJsonFile(path: string): unknown {
  return readJson(path);
}
