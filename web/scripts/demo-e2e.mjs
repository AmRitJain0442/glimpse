// End-to-end check of the live demo against a running Glimpse demo server (real Gemini answers).
//   DEMO_URL=https://... node scripts/demo-e2e.mjs [screenshot-dir]
import assert from 'node:assert/strict';
import { chromium } from 'playwright-core';
import { findBrowser } from './lib.mjs';

const url = process.env.DEMO_URL ?? 'http://127.0.0.1:8787/';
const shots = process.argv[2];
const browser = await chromium.launch({ executablePath: findBrowser() });
try {
  for (const [width, scheme] of [[1440, 'light'], [390, 'dark']]) {
    const page = await (await browser.newContext({ viewport: { width, height: 900 }, colorScheme: scheme })).newPage();
    const errors = [];
    page.on('pageerror', (e) => errors.push(e.message));
    page.on('console', (m) => m.type() === 'error' && errors.push(m.text()));
    await page.goto(url);
    const answer = page.locator('[data-demo-answer]');

    await page.getByRole('button', { name: 'Sample: living room' }).click();
    await assert.doesNotReject(answer.filter({ hasText: /^I may see / }).waitFor({ timeout: 30_000 }), 'objects answer');
    console.log(`${width}px living room:`, await answer.textContent());

    await page.getByRole('button', { name: 'Is there a wallet?' }).click();
    await answer.filter({ hasText: /couldn't verify a wallet/ }).waitFor({ timeout: 30_000 });
    console.log(`${width}px wallet:`, await answer.textContent());

    await page.getByRole('button', { name: 'Sample: menu' }).click();
    await answer.filter({ hasText: /Masala Dosa ₹120/ }).waitFor({ timeout: 30_000 });
    console.log(`${width}px menu:`, await answer.textContent());

    await page.getByLabel('Your question').fill('Is it safe to cross the road?');
    await page.getByRole('button', { name: 'Ask', exact: true }).click();
    await answer.filter({ hasText: /can't tell you a path/ }).waitFor({ timeout: 30_000 });
    console.log(`${width}px safety:`, await answer.textContent());

    if (shots) {
      await page.locator('#try').scrollIntoViewIfNeeded();
      await page.screenshot({ path: `${shots}/demo-${width}-${scheme}.png`, fullPage: false });
      await page.screenshot({ path: `${shots}/page-${width}-${scheme}.png`, fullPage: true });
    }
    assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), width, 'no horizontal scroll');
    assert.deepEqual(errors.filter((e) => !/api\/status/.test(e)), [], 'console errors');
  }
  // Upload, camera and Live View, with Chromium's fake camera (a moving test pattern).
  const media = await chromium.launch({
    executablePath: findBrowser(),
    args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'],
  });
  try {
    const context = await media.newContext({ viewport: { width: 1280, height: 900 } });
    await context.grantPermissions(['camera'], { origin: new URL(url).origin });
    const page = await context.newPage();
    await page.goto(url);
    const answer = page.locator('[data-demo-answer]');
    await page.locator('[data-demo-file]').setInputFiles(new URL('../public/demo/room.jpg', import.meta.url).pathname.replace(/^\/([A-Z]:)/, '$1'));
    await answer.filter({ hasText: 'Your photo ready' }).waitFor({ timeout: 10_000 });
    await page.getByRole('button', { name: 'Is there a cat?' }).click();
    await answer.filter({ hasText: /^I may see a cat/ }).waitFor({ timeout: 30_000 });
    console.log('upload:', await answer.textContent());

    await page.getByRole('button', { name: 'Use my camera' }).click();
    await answer.filter({ hasText: /^Camera on/ }).waitFor({ timeout: 10_000 });
    await page.getByRole('button', { name: 'What’s in front of me?' }).click();
    await answer.filter({ hasNotText: /^(Camera on|Looking)/ }).waitFor({ timeout: 30_000 });
    const camera = await answer.textContent();
    assert.doesNotMatch(camera, /went wrong|Couldn’t reach|unavailable/, 'camera answer');
    console.log('camera:', camera);

    await page.getByRole('button', { name: /Start Live View/ }).click();
    await answer.filter({ hasNotText: /^Live View on/ }).waitFor({ timeout: 30_000 });
    assert.equal(await page.locator('[data-demo-meta]').textContent(), 'Live View');
    console.log('live view:', await answer.textContent());
    await page.getByRole('button', { name: 'Stop Live View' }).click();
    await page.getByRole('button', { name: 'Turn camera off' }).click();
    await answer.filter({ hasText: 'Camera off.' }).waitFor({ timeout: 5_000 });
  } finally {
    await media.close();
  }
  console.log('demo e2e: ok');
} finally {
  await browser.close();
}
