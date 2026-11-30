// Fills in the APK's size and SHA-256 from the demo server, so the page never goes stale.
type Status = { apk: boolean; apkBytes: number; apkSha256?: string };

export function initDownload(): void {
  const link = document.querySelector<HTMLAnchorElement>('[data-apk-link]');
  if (!link) return;
  fetch('/api/status')
    .then((r) => (r.ok ? (r.json() as Promise<Status>) : null))
    .then((s) => {
      if (!s) return;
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
    .catch(() => {});
}
