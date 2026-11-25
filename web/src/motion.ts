import { readPref, writePref } from './lib/storage.ts';

const KEY = 'glimpse-motion';
const reduced = window.matchMedia('(prefers-reduced-motion: reduce)');

export function initMotion(): void {
  const root = document.documentElement;
  const buttons = document.querySelectorAll<HTMLButtonElement>('[data-motion-toggle]');
  let paused = readPref(KEY) === 'off';
  const update = (): void => {
    if (paused || reduced.matches) root.dataset['motion'] = 'off';
    else delete root.dataset['motion'];

    for (const button of buttons) {
      button.hidden = reduced.matches;
      button.setAttribute('aria-pressed', String(paused));
    }
    window.dispatchEvent(new Event('glimpse:motionchange'));
  };

  for (const button of buttons) {
    button.addEventListener('click', () => {
      paused = !paused;
      writePref(KEY, paused ? 'off' : 'on');
      update();
    });
  }
  reduced.addEventListener('change', update);
  update();
}
