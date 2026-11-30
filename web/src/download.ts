// Fills in the APK's size and SHA-256 from the demo server, so the page never goes stale. Where the
// page is served without the demo server (the Docker build, a static host), the demo and download
// point to the live demo instead.
type Status = { apk: boolean; apkBytes: number; apkSha256?: string };

export const LIVE_DEMO = 'https://glimpse-demo-939419364980.asia-south1.run.app';

function pointToLiveDemo(link: HTMLAnchorElement): void {
  link.href = `${LIVE_DEMO}/download/glimpse-demo.apk`;
  const demo = document.querySelector<HTMLElement>('[data-demo]');
  if (!demo) return;
  const note = document.createElement('p');
  note.className = 'section__lede';
  note.append('The live demo needs the Glimpse demo server. ');
  const a = document.createElement('a');
  a.className = 'prose-link';
  a.href = `${LIVE_DEMO}/#try`;
  a.textContent = 'Try it on the live site';
  note.append(a, '.');
  demo.replaceWith(note);
}

export function initDownload(): void {
  const link = document.querySelector<HTMLAnchorElement>('[data-apk-link]');
  if (!link) return;
  fetch('/api/status')
    .then((r) => (r.ok ? (r.json() as Promise<Status>) : null))
    .then((s) => {
      if (!s) { pointToLiveDemo(link); return; }
      const size = document.querySelector('[data-apk-size]');
      const sha = document.querySelector('[data-apk-sha]');
      if (!s.apk) {
        link.setAttribute('aria-disabled', 'true');
        link.removeAttribute('href');
        if (size) size.textContent = 'The build is being published; check back soon.';
        return;
      }
      if (size) size.textContent = `${(s.apkBytes / 1_048_576).toFixed(0)} MB.`;
      if (sha && s.apkSha256) sha.textContent = s.apkSha256;
    })
    .catch(() => pointToLiveDemo(link));
}
