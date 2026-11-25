// Lights dot-matrix headings as they scroll into view. CSS does the animation
// (dots.css); this only adds .is-lit once per heading. If anything goes wrong
// (no IntersectionObserver, motion off) every heading is lit at once, so text
// can never be left dim.

const reduceQuery = window.matchMedia('(prefers-reduced-motion: reduce)');

export function motionAllowed(): boolean {
  return !reduceQuery.matches && document.documentElement.dataset['motion'] !== 'off';
}

export function initDotReveal(): void {
  const headings = [...document.querySelectorAll<HTMLElement>('.dot-reveal')];
  const lightAll = (): void => {
    for (const heading of headings) heading.classList.add('is-lit');
  };

  if (!motionAllowed() || !('IntersectionObserver' in window)) {
    lightAll();
    return;
  }

  const observer = new IntersectionObserver(
    (entries) => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue;
        entry.target.classList.add('is-lit');
        observer.unobserve(entry.target);
      }
    },
    { rootMargin: '0px 0px -12% 0px', threshold: 0.2 },
  );
  for (const heading of headings) observer.observe(heading);

  window.addEventListener('glimpse:motionchange', () => {
    if (!motionAllowed()) {
      observer.disconnect();
      lightAll();
    }
  });

  // Before printing, light everything that hasn't been scrolled to yet.
  window.addEventListener('beforeprint', lightAll);
}
