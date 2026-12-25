import assert from "node:assert/strict";
import { mkdir } from "node:fs/promises";
import { createRequire } from "node:module";
import { join } from "node:path";
import { after, before, test } from "node:test";
import { openDemoPage } from "./activity-log-browser-harness.mjs";

const playwright = process.env.COLLIE_TEST_PLAYWRIGHT;
const screenshots = process.env.DUOMU_TASK_DOCK_SCREENSHOTS;
let browser;

before(async () => {
  assert.ok(playwright, "Run sh scripts/check.sh --component frontend or set COLLIE_TEST_PLAYWRIGHT.");
  browser = await createRequire(import.meta.url)(playwright).chromium.launch();
  if (screenshots) await mkdir(screenshots, { recursive: true });
});
after(async () => { await browser?.close(); });

async function assertLayout(page, docked) {
  const view = page.locator("#v-duomu");
  assert.equal(await view.getAttribute("data-task-docked") !== null, docked);
  const layout = await view.evaluate((node) => {
    const chat = node.querySelector(".chatbg");
    const composer = node.querySelector(".composer");
    return {
      overflow: document.documentElement.scrollWidth > innerWidth,
      chatReserve: parseFloat(getComputedStyle(chat).marginInlineEnd),
      composerReserve: parseFloat(getComputedStyle(composer).marginInlineEnd),
    };
  });
  assert.equal(layout.overflow, false);
  if (docked) assert.ok(layout.chatReserve > 0);
  else assert.equal(layout.chatReserve, 0);
  assert.equal(layout.composerReserve, layout.chatReserve);
}

for (const [width, height] of [[1440, 900], [960, 900], [390, 844]]) {
  test(`right reader and task dock at ${width}×${height}`, async () => {
    const mobile = width === 390;
    const { context, page } = await openDemoPage(browser, { width, height, mobile });
    try {
      const errors = [];
      page.on("pageerror", (error) => errors.push(error.message));
      const panel = page.locator("#task-panel");
      const handle = page.locator("#task-dock-handle"), restore = page.locator("#task-dock-restore");
      const opener = page.locator("#task-btn"), reader = page.locator("#file-view");
      const markdown = page.locator('#super-thread a[data-path$="perf-audit-v1.4.md"]');
      const html = page.locator('#super-thread a[data-path$="bench-pagination.html"]');
      const pin = () => page.evaluate(() => localStorage.getItem("duomu.taskDockPinned"));
      const open = async (link, content) => {
        await link.click();
        await page.locator("#app.has-file").waitFor();
        await reader.locator(content).first().waitFor();
      };
      const close = async () => {
        await reader.locator("[data-fv-close]:visible").last().click();
        await reader.waitFor({ state: "hidden" });
      };
      const shot = (state) => screenshots && page.screenshot({ path: join(screenshots, `${width}-${state}.png`) });
      const visible = async () => {
        await page.locator("#task-panel[data-pinned]:not([data-obscured])").waitFor();
        assert.equal(await opener.getAttribute("aria-expanded"), "true");
        assert.equal(await pin(), "true");
        await assertLayout(page, true);
      };
      const hidden = async () => {
        await panel.waitFor({ state: "hidden" });
        assert.equal(await handle.isHidden(), true);
        assert.equal(await restore.isHidden(), true);
        assert.equal(await opener.getAttribute("aria-expanded"), "false");
        if (!mobile) assert.equal(await pin(), "true");
        await assertLayout(page, false);
      };

      if (width === 960) {
        await page.locator(".sidebar-toggle").click();
        await page.locator("#app.sidebar-collapsed").waitFor();
      }
      if (!mobile) {
        await opener.click();
        await panel.locator('[data-task-control="pin"]').click();
        await visible();
      } else {
        assert.notEqual(await pin(), "true");
        await hidden();
      }
      await shot("before");
      await open(markdown, "#fv-body table");
      await hidden();
      await shot("reader-open");
      if (width === 1440) {
        await opener.click();
        await hidden();
        await open(html, "#fv-body iframe.fv-html-sandbox");
        await hidden();
        await shot("html-open");
      }
      await close();
      if (!mobile) await visible();
      else await hidden();
      await shot("after");

      if (!mobile) {
        await page.reload();
        await visible();
        if (width === 1440) {
          await panel.locator('[data-task-control="collapse"]').click();
          await restore.waitFor();
          await open(markdown, "#fv-body table");
          await hidden();
          await close();
          await restore.waitFor();
          await restore.click();
          await visible();
        }
        await panel.locator('[data-task-control="pin"]').click();
        assert.equal(await pin(), "false");
        await open(markdown, "#fv-body table");
        await panel.waitFor({ state: "hidden" });
        await close();
        await panel.waitFor({ state: "hidden" });
        assert.equal(await pin(), "false");
        await assertLayout(page, false);
      }
      assert.deepEqual(errors, []);
    } finally {
      await context.close();
    }
  });
}
