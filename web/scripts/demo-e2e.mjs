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
  console.log('demo e2e: ok');
} finally {
  await browser.close();
}
