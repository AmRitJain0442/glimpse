import assert from 'node:assert/strict';
import AxeBuilder from '@axe-core/playwright';
import { chromium } from 'playwright-core';
import { findBrowser, startPreview } from './lib.mjs';

const browser = await chromium.launch({ executablePath: findBrowser() });
const server = await startPreview();
try {
  for (const width of [390, 1440]) {
    for (const colorScheme of ['light', 'dark']) {
      const context = await browser.newContext({ viewport: { width, height: 900 }, colorScheme });
      const page = await context.newPage();
      try {
        await page.goto(server.url);
        await page.locator('[data-motion-toggle]').click();
        assert.equal(await page.locator('html').getAttribute('data-motion'), 'off');
        const links = await page.locator('a[href^="#"]').evaluateAll((anchors) => {
          return anchors.map((anchor) => anchor.hash.slice(1)).filter((id) => !document.getElementById(id));
        });
        assert.deepEqual(links, []);
        assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), width);
        const { violations } = await new AxeBuilder({ page }).analyze();
        assert.deepEqual(violations.map(({ id, nodes }) => ({
          id, targets: nodes.map((node) => node.target),
        })), [], `${width}px / ${colorScheme}`);
        const toggle = page.getByRole('button', { name: 'Dark theme' });
        await toggle.click();
        const flipped = colorScheme === 'light' ? 'dark' : 'light';
        assert.equal(await page.locator('html').getAttribute('data-theme'), flipped);
        await page.reload();
        assert.equal(await page.locator('html').getAttribute('data-theme'), flipped);
        assert.equal(await page.locator('html').getAttribute('data-motion'), 'off');
        if (width === 390) {
          const menu = page.getByRole('button', { name: 'Menu', exact: true });
          await menu.click();
          assert.equal(await menu.getAttribute('aria-expanded'), 'true');
          await page.keyboard.press('Escape');
          assert.equal(await menu.getAttribute('aria-expanded'), 'false');
        } else {
          const brand = await page.locator('.site-header .brand').boundingBox();
          const tools = await page.locator('.site-tools').boundingBox();
          assert.ok(Math.abs(brand.y + brand.height / 2 - tools.y - tools.height / 2) < 1);
        }
        console.log(`${width}px / ${colorScheme}: accessibility, navigation and display preferences passed`);
      } finally {
        await context.close();
      }
    }
  }
} finally {
  await browser.close();
  await server.close();
}
