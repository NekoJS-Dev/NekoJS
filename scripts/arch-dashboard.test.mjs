import assert from 'node:assert/strict';
import { existsSync } from 'node:fs';
import { createRequire } from 'node:module';
import test from 'node:test';

// Optional local browser checks for the exported offline dashboard.
const require = createRequire(import.meta.url);
let chromium;
try {
  ({ chromium } = require('playwright'));
} catch (error) {
  if (error.code !== 'MODULE_NOT_FOUND') throw error;
}
const executablePath = process.env.CHROMIUM_EXECUTABLE_PATH || chromium?.executablePath();
const skip = !chromium || !existsSync(executablePath)
  ? 'Install Playwright and Chromium or point CHROMIUM_EXECUTABLE_PATH at a local browser' : false;
const dashboard = new URL('../.arch/dashboard.html', import.meta.url).href;

test('offline dashboard navigation', { skip }, async t => {
  const browser = await chromium.launch({ executablePath, headless: true });
  t.after(() => browser.close());
  const page = await browser.newPage({ viewport: { width: 1600, height: 1000 } });
  page.setDefaultTimeout(5000);
  const errors = [];
  page.on('pageerror', error => errors.push(error.message));
  const hash = () => new URL(page.url()).hash;
  await t.test('leaving a deep link clears its fragment across reloads', async () => {
    await page.goto(dashboard + '#core_hub_in');
    assert.equal(await page.locator('.badge.crumb').count(), 2);
    await page.locator('.badge.crumb').first().click();
    assert.equal(hash(), '');
    await page.reload();
    assert.equal(await page.locator('.badge.crumb').count(), 0);
    assert.equal(await page.locator('.node.selected').count(), 0);
  });
  await t.test('a cleared search never intercepts Escape', async () => {
    await page.goto(dashboard);
    await page.locator('#search').fill('core');
    assert.notEqual(await page.locator('#searchCount').textContent(), '');
    await page.locator('#btnLang').click();
    assert.equal(await page.locator('#search').inputValue(), '');
    assert.equal(await page.locator('#searchCount').textContent(), '');
    await page.locator('[data-id="core_hub"]').click();
    assert.equal(hash(), '#core_hub');
    await page.keyboard.press('Escape');
    assert.equal(hash(), '');
    assert.equal(await page.locator('.node.selected').count(), 0);
  });
  await t.test('arrow keys and detail links agree on bidirectional edges', async () => {
    const leaf = dashboard + '#client_ui_rendering';
    for (const key of ['ArrowLeft', 'ArrowRight']) {
      await page.goto(leaf);
      await page.locator('[data-id="client_ui_rendering"].selected').waitFor();
      await page.keyboard.press(key);
      assert.equal(hash(), '#core_hub');
    }
    for (const index of [0, 1]) {
      await page.goto(leaf);
      await page.locator('.crow').filter({ hasText: '[bidirectional]' }).nth(index).click();
      assert.equal(hash(), '#core_hub');
    }
    await page.goto(dashboard + '#nekujs_addon');
    await page.locator('[data-id="nekujs_addon"].selected').waitFor();
    await page.keyboard.press('ArrowLeft');
    assert.equal(hash(), '#nekujs_addon');
    await page.keyboard.press('ArrowRight');
    assert.notEqual(hash(), '#nekujs_addon');
  });
  assert.deepEqual(errors, []);
});
