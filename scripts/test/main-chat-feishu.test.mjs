import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import vm from "node:vm";

const source = readFileSync(new URL("../../web/app-main-chat-pagination.js", import.meta.url), "utf8");

test("Feishu rows use their original time and appear once across history and live frames", () => {
  const first = { id: "e60", at: "2026-01-01T00:00:00.000000001Z", channel: "lark-bot" };
  const second = { id: "e8", at: "2026-01-01T08:00:00.000000002+08:00" };
  const last = { id: "e61", at: "2026-01-01T00:00:01Z", channel: "lark-bot" };
  const shared = { sup: { entries: [first, last] }, pendingSays: [] };
  let pagination;
  vm.runInNewContext(source, { duomuApp: { register(init) {
    const module = init(shared);
    pagination = module.next().value;
    module.next();
  } } });
  pagination.older = [first, second];
  const rows = pagination.chatEntries();
  assert.deepEqual(Array.from(rows, row => row.id), ["e60", "e8", "e61"]);
  assert.equal(rows[0], first);
});
