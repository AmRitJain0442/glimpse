// Narrow-screen navigation disclosure. Without JavaScript the list is simply
// always visible. The toggle is a real <button> with aria-expanded; Escape
// closes the menu and returns focus to the toggle.

const WIDE = window.matchMedia('(width >= 75rem)');

export function initNav(): void {
  const toggle = document.querySelector<HTMLButtonElement>('.site-nav__toggle');
  const list = document.getElementById('site-nav');
  if (!toggle || !list) return;

  const setOpen = (open: boolean): void => {
    toggle.setAttribute('aria-expanded', String(open));
    list.classList.toggle('is-open', open);
  };

  toggle.hidden = false;
  setOpen(false);

  toggle.addEventListener('click', () => setOpen(toggle.getAttribute('aria-expanded') !== 'true'));

  list.addEventListener('click', (event) => {
    if ((event.target as Element | null)?.closest('a')) setOpen(false);
  });

  document.addEventListener('keydown', (event) => {
    if (event.key !== 'Escape' || toggle.getAttribute('aria-expanded') !== 'true') return;
    setOpen(false);
    toggle.focus();
  });

  WIDE.addEventListener('change', () => setOpen(false));
}
