// mimamori-app Phase 1 relay server (Cloudflare Workers skeleton)
//
// - POST /heartbeat: app sends last_active_at + heartbeat; stored in KV
// - POST /line/webhook: LINE follow event -> remember watcher userId
// - scheduled (Cron): judge inactivity, push to LINE only when needed
// - GET /health: liveness check
//
// Secrets (wrangler secret put / dashboard, never commit):
// SHARED_SECRET app <-> server shared secret (Bearer token)
// LINE_CHANNEL_TOKEN LINE Messaging API channel access token
// LINE_CHANNEL_SECRET LINE channel secret (webhook signature check)
// Vars (wrangler.toml [vars]):
// ALERT_HOURS (default 24), STRONG_HOURS (default 48), TEST_MODE ("1" to enable)

const HOUR_MS = 60 * 60 * 1000;

export function configFromEnv(env) {
return {
alertHours: Number(env.ALERT_HOURS?? 24),
strongHours: Number(env.STRONG_HOURS?? 48),
testMode: env.TEST_MODE === "1",
};
}

// Pure judgement logic, kept separate so it can be unit-tested.
// state: stored device record. now: epoch ms. cfg: configFromEnv()
// Returns { level, shouldNotify, kind} where kind is
// "inactive" | "no_heartbeat" | "no_permission" | null.
export function decideAlert(state, now, cfg) {
if (state.snooze_until && now < Date.parse(state.snooze_until)) {
return { level: 0, shouldNotify: false, kind: null};
}
const lastActive = state.last_active_at? Date.parse(state.last_active_at): null;
const lastHeartbeat = state.last_heartbeat_at? Date.parse(state.last_heartbeat_at): null;

let level = 0;
let kind = null;
if (lastHeartbeat == null || now - lastHeartbeat >= cfg.alertHours * HOUR_MS) {
// No contact from the device itself (power off, app killed,...).
level = lastHeartbeat!= null && now - lastHeartbeat >= cfg.strongHours * HOUR_MS? 2: 1;
kind = "no_heartbeat";
} else if (state.usage_permission === false) {
level = 1;
kind = "no_permission";
} else if (lastActive == null || now - lastActive >= cfg.alertHours * HOUR_MS) {
level = lastActive!= null && now - lastActive >= cfg.strongHours * HOUR_MS? 2: 1;
kind = "inactive";
}

if (level === 0) return { level: 0, shouldNotify: false, kind: null};

const prevLevel = state.alert_level?? 0;
const lastNotified = state.last_notified_at? Date.parse(state.last_notified_at): null;
const repeatDue =
lastActive!= null &&
now - lastActive >= (cfg.strongHours + 24) * HOUR_MS &&
(lastNotified == null || now - lastNotified >= 24 * HOUR_MS);
const shouldNotify = level > prevLevel || repeatDue;
return { level, shouldNotify, kind};
}

export function alertMessage(state, decision, cfg) {
const prefix = cfg.testMode? "": "";
const fmt = (iso) =>
iso
? new Date(iso).toLocaleString("ja-JP", { timeZone: "Asia/Tokyo", month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit"})
: "不明";
if (decision.kind === "no_heartbeat") {
const battery = state.battery_percent!= null? `（電池残量 ${state.battery_percent}%）`: "";
return `${prefix}${cfg.alertHours}時間、端末からの連絡がありません。最終連絡: ${fmt(state.last_heartbeat_at)}${battery}`;
}
if (decision.kind === "no_permission") {
return `${prefix}使用状況アクセスの許可が外れているため、見守りができていません。端末の設定を確認してください。`;
}
if (decision.level >= 2) {
return `${prefix}${cfg.strongHours}時間、対象アプリの利用が確認できていません。最終利用: ${fmt(state.last_active_at)}。連絡を試みてください。`;
}
return `${prefix}${cfg.alertHours}時間、対象アプリの利用が確認できていません。最終利用: ${fmt(state.last_active_at)}`;
}

async function sendLinePush(env, userId, text) {
if (!env.LINE_CHANNEL_TOKEN ||!userId) {
console.log("[dry-run] LINE push skipped:", text);
return false;
}
const res = await fetch("https://api.line.me/v2/bot/message/push", {
method: "POST",
headers: {
"Content-Type": "application/json",
Authorization: `Bearer ${env.LINE_CHANNEL_TOKEN}`,
},
body: JSON.stringify({ to: userId, messages: [{ type: "text", text}]}),
});
if (!res.ok) console.log("LINE push failed:", res.status, await res.text());
return res.ok;
}

function json(body, status = 200) {
return new Response(JSON.stringify(body), {
status,
headers: { "Content-Type": "application/json"},
});
}

async function handleHeartbeat(request, env) {
if (!env.SHARED_SECRET) return json({ error: "server not configured"}, 500);
const auth = request.headers.get("Authorization")?? "";
if (auth!== `Bearer ${env.SHARED_SECRET}`) return json({ error: "unauthorized"}, 401);

let body;
try {
body = await request.json();
} catch {
return json({ error: "invalid json"}, 400);
}
if (!body.device_id || typeof body.device_id!== "string") {
return json({ error: "device_id required"}, 400);
}
const key = `device:${body.device_id}`;
const prev = (await env.MIMAMORI_KV.get(key, "json"))?? {};
const nowIso = new Date().toISOString();
const state = {
...prev,
device_id: body.device_id,
last_active_at: body.last_active_at?? prev.last_active_at?? null,
last_heartbeat_at: nowIso,
usage_permission: body.usage_permission?? prev.usage_permission?? null,
battery_percent: body.battery_percent?? prev.battery_percent?? null,
snooze_until: body.snooze_until?? prev.snooze_until?? null,
app_version: body.app_version?? prev.app_version?? null,
};
// Recovery: fresh activity clears the alert level (no recovery message,
// to save LINE message quota).
const cfg = configFromEnv(env);
if (state.last_active_at && Date.now() - Date.parse(state.last_active_at) < cfg.alertHours * HOUR_MS) {
state.alert_level = 0;
state.last_notified_at = null;
}
await env.MIMAMORI_KV.put(key, JSON.stringify(state));
return json({ ok: true});
}

async function verifyLineSignature(request, env, rawBody) {
if (!env.LINE_CHANNEL_SECRET) return true; // skeleton: allow until configured
const signature = request.headers.get("x-line-signature");
if (!signature) return false;
const key = await crypto.subtle.importKey(
"raw",
new TextEncoder().encode(env.LINE_CHANNEL_SECRET),
{ name: "HMAC", hash: "SHA-256"},
false,
["sign"],
);
const mac = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(rawBody));
const expected = btoa(String.fromCharCode(...new Uint8Array(mac)));
return expected === signature;
}

async function handleLineWebhook(request, env) {
const rawBody = await request.text();
if (!(await verifyLineSignature(request, env, rawBody))) {
return json({ error: "bad signature"}, 401);
}
let body;
try {
body = JSON.parse(rawBody);
} catch {
return json({ error: "invalid json"}, 400);
}
for (const event of body.events?? []) {
if (event.type === "follow" && event.source?.userId) {
// Phase 1 is single-watcher (trying it on yourself first).
await env.MIMAMORI_KV.put("watcher:line_user_id", event.source.userId);
console.log("watcher registered");
}
}
return json({ ok: true});
}

export async function runJudgement(env, now = Date.now()) {
const cfg = configFromEnv(env);
const watcher = await env.MIMAMORI_KV.get("watcher:line_user_id");
const list = await env.MIMAMORI_KV.list({ prefix: "device:"});
const results = [];
for (const { name} of list.keys) {
const state = await env.MIMAMORI_KV.get(name, "json");
if (!state) continue;
const decision = decideAlert(state, now, cfg);
let notified = false;
if (decision.shouldNotify) {
notified = await sendLinePush(env, watcher, alertMessage(state, decision, cfg));
if (notified ||!env.LINE_CHANNEL_TOKEN) {
state.last_notified_at = new Date(now).toISOString();
}
}
if (decision.level!== (state.alert_level?? 0) || notified) {
state.alert_level = decision.level;
await env.MIMAMORI_KV.put(name, JSON.stringify(state));
}
results.push({ device_id: state.device_id,...decision, notified});
}
return results;
}

export default {
async fetch(request, env) {
const url = new URL(request.url);
if (url.pathname === "/health") return json({ ok: true});
if (url.pathname === "/heartbeat" && request.method === "POST") {
return handleHeartbeat(request, env);
}
if (url.pathname === "/line/webhook" && request.method === "POST") {
return handleLineWebhook(request, env);
}
return json({ error: "not found"}, 404);
},
async scheduled(_event, env, ctx) {
ctx.waitUntil(runJudgement(env));
},
};
