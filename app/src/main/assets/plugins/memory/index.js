// memory/index.js — OpenCode v2.5.1 native plugin: persistent cognitive memory + journal + NREM dream + Android reminder tool.
import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import { Schema } from "effect";

const CANON = "/data/user/0/com.zarmanah.opencode/files/server-home";
function home() {
  const h = process.env.HOME;
  if (h) {
    try {
      if (fs.existsSync(path.join(h, ".oc-dispatch.tab")) || fs.existsSync(path.join(h, "toolchain", "usr"))) {
        return h;
      }
    } catch {}
  }
  try {
    const u = typeof import.meta !== "undefined" && import.meta.url ? import.meta.url : "";
    if (u.startsWith("file://")) {
      const cand = path.resolve(path.dirname(decodeURIComponent(u.slice(7))), "../../../..");
      if (fs.existsSync(cand)) return cand;
    }
  } catch {}
  return h || CANON;
}

const cfgDir = () => path.join(home(), ".config", "opencode");
const memDir = () => path.join(cfgDir(), "memory");
const memFile = () => path.join(memDir(), "memory.json");
const bakFile = () => path.join(memDir(), "memory.json.bak");
const journalFile = () => path.join(memDir(), "journal.jsonl");
const stateFile = () => path.join(memDir(), "state.json");

const DREAM_HOUR = 3;
const DREAM_MINUTE = 30;
const DREAM_CATCHUP_MS = 26 * 3600000;
const DREAM_MIN_KEYS = 5;
const SNAPSHOTS_KEEP = 10;

function readText(f) {
  try { return fs.readFileSync(f, "utf8"); } catch { return null; }
}
function writeAtomic(f, text) {
  fs.mkdirSync(path.dirname(f), { recursive: true });
  const tmp = f + ".tmp-" + process.pid;
  fs.writeFileSync(tmp, text);
  fs.renameSync(tmp, f);
}
function validJson(s) {
  if (typeof s !== "string") return false;
  const t = s.trim();
  if (!t.startsWith("{") || !t.endsWith("}")) return false;
  try { JSON.parse(t); return true; } catch { return false; }
}
function journal(ev, extra) {
  try {
    const line = JSON.stringify(Object.assign({ ts: new Date().toISOString(), ev }, extra || {}));
    let cur = readText(journalFile()) || "";
    cur += line + "\n";
    if (cur.length > 1048576) cur = cur.slice(cur.length - 1048576);
    writeAtomic(journalFile(), cur);
  } catch {}
}
function readState() {
  try { return JSON.parse(readText(stateFile()) || "{}") || {}; } catch { return {}; }
}
function writeState(s) {
  try { writeAtomic(stateFile(), JSON.stringify(s, null, 1) + "\n"); } catch {}
}
function writeMemory(text) {
  writeAtomic(memFile(), text);
  try { writeAtomic(bakFile(), text); } catch {}
}

function ensure() {
  try {
    fs.mkdirSync(memDir(), { recursive: true });
    const cur = readText(memFile());
    if (cur === null) return { status: "absent" };
    if (validJson(cur)) {
      try {
        const bak = readText(bakFile());
        if (bak !== cur) writeAtomic(bakFile(), cur);
      } catch {}
      return { status: "ok" };
    }
    try { fs.renameSync(memFile(), path.join(memDir(), "memory.json.corrupt-" + Date.now())); } catch {}
    const bak = readText(bakFile());
    if (validJson(bak)) {
      writeMemory(bak);
      journal("repair", { from: "bak" });
      return { status: "restored-bak" };
    }
    journal("repair", { from: "none-valid" });
    return { status: "invalid-no-backup" };
  } catch (e) {
    return { status: "error", error: String((e && e.message) || e) };
  }
}

function dreamWindow(now) {
  const w = new Date(now);
  w.setHours(DREAM_HOUR, DREAM_MINUTE, 0, 0);
  return w.getTime();
}
function dreamDue(now) {
  const last = Number(readState().lastDream || 0);
  const win = dreamWindow(now);
  if (now >= win && last < win) return true;
  if (now - last > DREAM_CATCHUP_MS) return true;
  return false;
}
function pruneSnapshots() {
  try {
    const dir = memDir();
    const snaps = fs.readdirSync(dir).filter((f) => f.startsWith("memory.json.snap-")).sort();
    for (const f of snaps.slice(0, Math.max(0, snaps.length - SNAPSHOTS_KEEP))) {
      try { fs.unlinkSync(path.join(dir, f)); } catch {}
    }
  } catch {}
}
function runDream(force) {
  ensure();
  const raw = readText(memFile());
  if (!validJson(raw)) return "sueño abortado: memoria inválida";
  const d = JSON.parse(raw);
  const keys = Object.keys(d);
  if (!force && keys.length < DREAM_MIN_KEYS) return null;
  let snap = null;
  try {
    snap = "memory.json.snap-" + Date.now();
    fs.copyFileSync(memFile(), path.join(memDir(), snap));
  } catch { snap = null; }
  const seen = new Map();
  const pruned = [];
  for (const k of keys) {
    let sig;
    try { sig = JSON.stringify(d[k]); } catch { sig = "s:" + String(d[k]); }
    if (seen.has(sig)) { delete d[k]; pruned.push(k); }
    else seen.set(sig, k);
  }
  const alive = Object.keys(d).length;
  writeMemory(JSON.stringify(d, null, 2) + "\n");
  pruneSnapshots();
  const st = readState();
  st.lastDream = Date.now();
  st.dreams = (Number(st.dreams) || 0) + 1;
  writeState(st);
  const note = "Sueño NREM: " + alive + " claves vivas (podadas " + pruned.length + " redundantes).";
  journal("dream", { before: keys.length, alive, pruned, snap, note });
  return note;
}
function checkDream() {
  try {
    if (dreamDue(Date.now())) runDream(false);
  } catch {}
}

async function cmdMemory(action, a) {
  a = a || {};
  const ensureRes = ensure();
  if (action === "get") {
    const d = JSON.parse(readText(memFile()) || "{}");
    const k = a.key;
    if (k === undefined || k === null || k === "") return JSON.stringify(d, null, 2).slice(0, 8000);
    const v = d[String(k)];
    return v === undefined ? "(sin clave " + k + ")" : (typeof v === "string" ? v : JSON.stringify(v, null, 2).slice(0, 8000));
  }
  if (action === "set") {
    if (!a.key) return "error: falta key";
    const raw = readText(memFile());
    const d = validJson(raw) ? JSON.parse(raw) : {};
    d[String(a.key)] = a.value;
    writeMemory(JSON.stringify(d, null, 2) + "\n");
    journal("set", { key: String(a.key) });
    return "ok";
  }
  if (action === "del") {
    if (!a.key) return "error: falta key";
    const raw = readText(memFile());
    const d = validJson(raw) ? JSON.parse(raw) : {};
    delete d[String(a.key)];
    writeMemory(JSON.stringify(d, null, 2) + "\n");
    journal("del", { key: String(a.key) });
    return "ok";
  }
  if (action === "list") {
    const d = JSON.parse(readText(memFile()) || "{}");
    return Object.keys(d).join("\n") + "\n(" + Object.keys(d).length + " claves)";
  }
  if (action === "validate") {
    return ensureRes.status === "ok" ? "VALID" : "REPARADO:" + ensureRes.status;
  }
  if (action === "snapshot") {
    const snap = path.join(memDir(), "memory.json.snap-" + Date.now());
    fs.copyFileSync(memFile(), snap);
    return snap;
  }
  if (action === "journal") {
    const all = (readText(journalFile()) || "").split("\n").filter(Boolean);
    return all.slice(-(a.n || 20)).join("\n") || "(vacío)";
  }
  if (action === "dream") {
    const note = runDream(true);
    return note || "sueño: nada que consolidar";
  }
  return "acciones: get|set|del|list|validate|snapshot|journal|dream";
}

function readBridgeToken() {
  const envTok = process.env.OPENCODE_BRIDGE_TOKEN;
  if (envTok && envTok.trim()) return envTok.trim();
  const tokPath = path.join(home(), ".bridge-token");
  return (readText(tokPath) || "").trim();
}

function bridgeGet(routePath) {
  return new Promise((resolve, reject) => {
    const tok = readBridgeToken();
    const req = http.request(
      {
        hostname: "127.0.0.1",
        port: 4399,
        path: routePath,
        method: "GET",
        headers: { "X-Bridge-Token": tok },
        timeout: 10000,
      },
      (res) => {
        const chunks = [];
        res.on("data", (c) => chunks.push(c));
        res.on("end", () => {
          const text = Buffer.concat(chunks).toString("utf8");
          if (res.statusCode && res.statusCode >= 400) {
            reject(new Error("HTTP " + res.statusCode + ": " + text));
          } else {
            resolve(text);
          }
        });
      }
    );
    req.on("timeout", () => req.destroy(new Error("bridge timeout")));
    req.on("error", reject);
    req.end();
  });
}

let dreamTimerArmed = false;
function armDreamClock() {
  if (dreamTimerArmed) return;
  dreamTimerArmed = true;
  try {
    const t = setTimeout(checkDream, 45000);
    if (t && typeof t.unref === "function") t.unref();
    const iv = setInterval(checkDream, 20 * 60 * 1000);
    if (iv && typeof iv.unref === "function") iv.unref();
  } catch {}
}

export default {
  id: "opencode.android.memory",
  async setup(plugin) {
    const st = ensure();
    journal("boot", { status: st.status });
    armDreamClock();

    await plugin.tool.transform((tools) => {
      tools.add({
        name: "memory",
        description:
          "Memoria persistente del dispositivo en ~/.config/opencode/memory/memory.json (.bak, snapshots y journal). Acciones: get (key opcional), set (key y value), del (key), list, validate, snapshot, journal (n opcional), dream.",
        input: Schema.Struct({
          action: Schema.optional(Schema.String),
          key: Schema.optional(Schema.String),
          value: Schema.optional(Schema.Unknown),
          n: Schema.optional(Schema.Number),
        }),
        output: Schema.Struct({
          ok: Schema.Boolean,
          result: Schema.String,
        }),
        async execute(args) {
          try {
            const out = await cmdMemory((args && args.action) || "list", args || {});
            return { output: { ok: true, result: String(out) } };
          } catch (e) {
            return { output: { ok: false, result: "error: " + String((e && e.message) || e) } };
          }
        },
      });

      tools.add({
        name: "remind",
        description:
          "Crea, lista, pospone, completa o elimina recordatorios locales persistentes en Android (AlarmManager + notificación con acciones Hecho y Posponer). Para crear: action='add', title='...', delay='10m' o '600' (en segundos/minutos/horas como 600, 15m, 2h) o epochMs.",
        input: Schema.Struct({
          action: Schema.optional(Schema.String),
          title: Schema.optional(Schema.String),
          note: Schema.optional(Schema.String),
          delay: Schema.optional(Schema.String),
          epochMs: Schema.optional(Schema.Number),
          id: Schema.optional(Schema.String),
        }),
        output: Schema.Struct({
          ok: Schema.Boolean,
          result: Schema.String,
        }),
        async execute(args) {
          try {
            const a = ((args && args.action) || "list").toLowerCase();
            const q = (k, v) => encodeURIComponent(k) + "=" + encodeURIComponent(v == null ? "" : String(v));
            let route = "/remind?" + q("a", a);
            if (a === "add") {
              route += "&" + q("t", args.title || "");
              route += "&" + q("n", args.note || "");
              if (args.epochMs && Number.isFinite(args.epochMs)) {
                route += "&" + q("at", Math.round(args.epochMs));
              } else {
                route += "&" + q("in", args.delay || "60");
              }
            } else if (a === "done" || a === "del" || a === "delete") {
              route += "&" + q("id", args.id || "");
            } else if (a === "snooze") {
              route += "&" + q("id", args.id || "") + "&" + q("in", args.delay || "600");
            }
            const resText = await bridgeGet(route);
            return { output: { ok: true, result: resText } };
          } catch (e) {
            return { output: { ok: false, result: "error: " + String((e && e.message) || e) } };
          }
        },
      });
    });

    await plugin.event.subscribe(async ({ event }) => {
      try {
        const type = String((event && event.type) || "");
        const props = (event && event.properties) || {};
        const id = props.sessionID || (props.info && props.info.id) || null;
        if (type === "session.idle" || type === "session.error" || type === "session.deleted") {
          journal(type, { id });
        }
        if (type === "session.idle") checkDream();
      } catch {}
    });

    await plugin.tool.hook("execute.after", async (ctx) => {
      try {
        journal("tool", { tool: ctx && ctx.tool, status: ctx && ctx.status });
      } catch {}
    });
  },
};
