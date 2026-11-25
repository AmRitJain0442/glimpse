// Light/dark theme toggle.
//
// The inline script in index.html applies a stored choice before first paint.
// This module wires up the toggle button, persists the choice, and keeps the
// button state and <meta name="theme-color"> in sync with the system setting
// while the visitor hasn't made a choice.
import { readPref, writePref } from './lib/storage.ts';

export type Theme = 'light' | 'dark';
export const THEME_KEY = 'glimpse-theme';
export const THEME_EVENT = 'glimpse:themechange';

const root = document.documentElement;
const darkQuery = window.matchMedia('(prefers-color-scheme: dark)');

function storedTheme(): Theme | null {
  const value = readPref(THEME_KEY);
  return value === 'light' || value === 'dark' ? value : null;
}

export function currentTheme(): Theme {
  const explicit = root.dataset['theme'];
  if (explicit === 'light' || explicit === 'dark') return explicit;
  return darkQuery.matches ? 'dark' : 'light';
}

function syncThemeColor(): void {
  const background = getComputedStyle(root).getPropertyValue('--color-background').trim();
  if (!background) return;
  for (const meta of document.querySelectorAll<HTMLMetaElement>('meta[name="theme-color"]')) {
    meta.content = background;
  }
}

function applyTheme(theme: Theme | null): void {
  if (theme) root.dataset['theme'] = theme;
  else delete root.dataset['theme'];
}

export function initTheme(): void {
  const buttons = document.querySelectorAll<HTMLButtonElement>('[data-theme-toggle]');

  const render = (): void => {
    const dark = currentTheme() === 'dark';
    for (const button of buttons) button.setAttribute('aria-pressed', String(dark));
    syncThemeColor();
    window.dispatchEvent(new CustomEvent<Theme>(THEME_EVENT, { detail: currentTheme() }));
  };

  // The inline head script may have been blocked; re-apply defensively.
  applyTheme(storedTheme());

  for (const button of buttons) {
    button.hidden = false;
    button.addEventListener('click', () => {
      const next: Theme = currentTheme() === 'dark' ? 'light' : 'dark';
      applyTheme(next);
      writePref(THEME_KEY, next);
      render();
    });
  }

  darkQuery.addEventListener('change', () => {
    if (!storedTheme()) render();
  });

  render();
}
