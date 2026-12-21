import { test } from "node:test";
import assert from "node:assert/strict";
import worker, { decideAlert, alertMessage, runJudgement } from "../src/worker.js";

const H = 60 * 60 * 1000;
const now = Date.parse("2026-12-21T12:00:00+09:00");
const cfg = { alertHours: 24, strongHours: 48, testMode: false };
const iso = (ms) => new Date(ms).toISOString();

function state(overrides = {}) {
  return {
    device_id: "dev-1",
    last_active_at: iso(now - 1 * H),
    last_heartbeat_at: iso(now - 0.5 * H),
    usage_permission: true,
    battery_percent: 80,
    snooze_until: null,
    alert_level: 0,
    last_notified_at: null,
    ...overrides,
  };
}

test("recent activity -> no alert", () => {
  assert.deepEqual(decideAlert(state(), now, cfg), { level: 0, shouldNotify: false, kind: null });
});

test("24h inactive -> level 1 notify", () => {
  const d = decideAlert(state({ last_active_at: iso(now - 25 * H) }), now, cfg);
  assert.equal(d.level, 1);
  assert.equal(d.kind, "inactive");
  assert.equal(d.shouldNotify, true);
});

test("48h inactive -> level 2", () => {
  const d = decideAlert(state({ last_active_at: iso(now - 49 * H), alert_level: 1 }), now, cfg);
  assert.equal(d.level, 2);
  assert.equal(d.shouldNotify, true);
});

test("same level does not re-notify immediately", () => {
  const d = decideAlert(
    state({ last_active_at: iso(now - 30 * H), alert_level: 1, last_notified_at: iso(now - 6 * H) }),
    now,
    cfg,
  );
  assert.equal(d.shouldNotify, false);
});

test("after 72h, repeats once a day", () => {
  const d = decideAlert(
    state({ last_active_at: iso(now - 80 * H), alert_level: 2, last_notified_at: iso(now - 25 * H) }),
    now,
    cfg,
  );
  assert.equal(d.shouldNotify, true);
});

test("snooze suppresses alerts", () => {
  const d = decideAlert(
    state({ last_active_at: iso(now - 100 * H), snooze_until: iso(now + 24 * H) }),
    now,
    cfg,
  );
  assert.equal(d.level, 0);
});

test("heartbeat lost -> no_heartbeat", () => {
  const d = decideAlert(state({ last_heartbeat_at: iso(now - 30 * H) }), now, cfg);
  assert.equal(d.kind, "no_heartbeat");
  assert.equal(d.level, 1);
});

test("permission off -> no_permission", () => {
  const d = decideAlert(state({ usage_permission: false }), now, cfg);
  assert.equal(d.kind, "no_permission");
});

test("alert message states facts only", () => {
  const s = state({ last_active_at: iso(now - 25 * H) });
  const msg = alertMessage(s, { level: 1, kind: "inactive" }, cfg);
  assert.match(msg, /24時間、対象アプリの利用が確認できていません/);
});

function fakeEnv() {
  const store = new Map();
  return {
    SHARED_SECRET: "test-secret",
    MIMAMORI_KV: {
      async get(key, type) {
        const v = store.get(key);
        if (v == null) return null;
        return type === "json" ? JSON.parse(v) : v;
      },
      async put(key, value) {
        store.set(key, value);
      },
      async list({ prefix }) {
        return { keys: [...store.keys()].filter((k) => k.startsWith(prefix)).map((name) => ({ name })) };
      },
    },
    _store: store,
  };
}

test("heartbeat requires auth and stores state", async () => {
  const env = fakeEnv();
  const bad = await worker.fetch(
    new Request("https://example.com/heartbeat", { method: "POST", body: "{}" }),
    env,
  );
  assert.equal(bad.status, 401);

  const ok = await worker.fetch(
    new Request("https://example.com/heartbeat", {
      method: "POST",
      headers: { Authorization: "Bearer test-secret", "Content-Type": "application/json" },
      body: JSON.stringify({
        device_id: "dev-1",
        last_active_at: iso(now - 1 * H),
        usage_permission: true,
        battery_percent: 90,
      }),
    }),
    env,
  );
  assert.equal(ok.status, 200);
  const saved = JSON.parse(env._store.get("device:dev-1"));
  assert.equal(saved.battery_percent, 90);
  assert.equal(saved.alert_level, 0);
});

test("line webhook follow registers watcher", async () => {
  const env = fakeEnv();
  const res = await worker.fetch(
    new Request("https://example.com/line/webhook", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ events: [{ type: "follow", source: { userId: "U123" } }] }),
    }),
    env,
  );
  assert.equal(res.status, 200);
  assert.equal(env._store.get("watcher:line_user_id"), "U123");
});

test("judgement dry-runs without LINE token and records notification", async () => {
  const env = fakeEnv();
  env._store.set(
    "device:dev-1",
    JSON.stringify(state({ last_active_at: iso(now - 30 * H), last_heartbeat_at: iso(now - 0.5 * H) })),
  );
  const results = await runJudgement(env, now);
  assert.equal(results[0].level, 1);
  assert.equal(results[0].shouldNotify, true);
  const saved = JSON.parse(env._store.get("device:dev-1"));
  assert.equal(saved.alert_level, 1);
  assert.ok(saved.last_notified_at);
});
