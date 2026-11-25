// Captures the hero and a mid-page section in light and dark, at desktop
// (1440 px) and mobile (390 px) widths. Usage:
//   npm run build && npm run screenshots [-- --full] [-- --out=dir]
import { mkdirSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { chromium } from 'playwright-core';
import { findBrowser, startPreview, webRoot } from './lib.mjs';

const args = process.argv.slice(2);
const full = args.includes('--full');
const outArg = args.find((arg) => arg.startsWith('--out='));
const outDir = resolve(outArg ? outArg.slice(6) : join(webRoot, 'reports', 'screenshots'));
mkdirSync(outDir, { recursive: true });

const VIEWPORTS = [
  { name: 'desktop', width: 1440, height: 900, deviceScaleFactor: 1, isMobile: false, hasTouch: false },
  { name: 'mobile', width: 390, height: 844, deviceScaleFactor: 2, isMobile: true, hasTouch: true },
];
const SECTION = process.env.SECTION ?? '#trust';

const server = await startPreview();
const browser = await chromium.launch({ executablePath: findBrowser() });
const written = [];
try {
  for (const viewport of VIEWPORTS) {
    for (const colorScheme of ['light', 'dark']) {
      const { name, ...options } = viewport;
      const context = await browser.newContext({
        viewport: { width: options.width, height: options.height },
        deviceScaleFactor: options.deviceScaleFactor,
        isMobile: options.isMobile,
        hasTouch: options.hasTouch,
        colorScheme,
        reducedMotion: 'no-preference',
      });
      const page = await context.newPage();
      await page.goto(server.url, { waitUntil: 'networkidle' });
      await page.evaluate(() => document.fonts.ready);
      await page.waitForTimeout(900);

      const overflow = await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
      if (overflow > 0) console.warn(`! ${name}/${colorScheme}: page is ${overflow}px wider than the viewport`);

      const hero = join(outDir, `hero-${name}-${colorScheme}.png`);
      await page.screenshot({ path: hero });
      written.push(hero);

      await page.locator(SECTION).scrollIntoViewIfNeeded();
      await page.evaluate((selector) => document.querySelector(selector)?.scrollIntoView({ block: 'start' }), SECTION);
      await page.waitForTimeout(1000);
      const section = join(outDir, `section-${SECTION.replace(/\W/g, '')}-${name}-${colorScheme}.png`);
      await page.screenshot({ path: section });
      written.push(section);

      if (full) {
        await page.evaluate(() => window.scrollTo(0, 0));
        const fullPath = join(outDir, `full-${name}-${colorScheme}.png`);
        // Scroll through first so every section has revealed.
        await page.evaluate(async () => {
          for (let y = 0; y < document.documentElement.scrollHeight; y += 300) {
            window.scrollTo(0, y);
            await new Promise((r) => setTimeout(r, 40));
          }
        });
        await page.waitForTimeout(800);
        await page.screenshot({ path: fullPath, fullPage: true });
        written.push(fullPath);
      }
      await context.close();
    }
  }
} finally {
  await browser.close();
  await server.close();
}
for (const path of written) console.log(path);
