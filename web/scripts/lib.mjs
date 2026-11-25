// Shared helpers for the browser-based checks (axe, Lighthouse, screenshots).
// They run against the production build in dist/, served by `vite preview`.
import { existsSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { preview } from 'vite';

export const webRoot = fileURLToPath(new URL('..', import.meta.url));

const BROWSER_CANDIDATES = [
  process.env.CHROME_PATH,
  'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
  'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
  'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
  '/usr/bin/google-chrome',
  '/usr/bin/google-chrome-stable',
  '/usr/bin/chromium',
  '/usr/bin/chromium-browser',
  '/usr/bin/microsoft-edge',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome',
  '/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge',
];

/** A locally installed Chromium-family browser. Set CHROME_PATH to override. */
export function findBrowser() {
  const found = BROWSER_CANDIDATES.find((path) => path && existsSync(path));
  if (!found) {
    throw new Error('No Chrome, Edge or Chromium found. Set CHROME_PATH to a Chromium-based browser executable.');
  }
  return found;
}

/** Serves dist/ on a free local port. Call close() when done. */
export async function startPreview() {
  if (!existsSync(new URL('../dist/index.html', import.meta.url))) {
    throw new Error('dist/ is missing. Run `npm run build` first.');
  }
  const server = await preview({
    root: webRoot,
    logLevel: 'warn',
    preview: { port: 4180, strictPort: false, open: false },
  });
  const url = server.resolvedUrls?.local[0];
  if (!url) throw new Error('vite preview did not report a URL');
  return { url, close: () => server.close() };
}

/** Scrolls through the page so every scroll-triggered reveal has fired. */
export async function revealAll(page) {
  await page.evaluate(async () => {
    const step = Math.max(200, Math.floor(window.innerHeight * 0.6));
    for (let y = 0; y < document.documentElement.scrollHeight; y += step) {
      window.scrollTo(0, y);
      await new Promise((resolve) => setTimeout(resolve, 60));
    }
    window.scrollTo(0, 0);
  });
  await page.waitForTimeout(700);
}
