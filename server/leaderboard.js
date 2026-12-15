/*
 * Box leaderboard.
 *
 *   POST /api/plugin/box-stats  the Box plugin sends every player's stats once a minute (PLUGIN_API_KEY, see account-routes.js)
 *   GET  /api/leaderboard       public: the top players on each board, for /leaderboard
 *
 * Each push is a full snapshot, so the table always mirrors the Box server's players.yml.
 */
"use strict";

const { db, nowIso, transaction } = require("./db");
const accounts = require("./accounts");
const { sendJson, jsonBodyOrError, cleanText } = require("./http");
const { MC_NAME } = require("./forms");

const MAX_PLAYERS = 5000;
const TOP = 10;
const STALE_MS = 5 * 60 * 1000;

/** The boards: id, title, what's ranked (SQL over box_stats), and a tie-breaker. Values only count above zero. */
const BOARDS = [
  { id: "richest", title: "Richest", note: "Money in hand + Gen Bank", score: "money", unit: "money" },
  { id: "earned", title: "Top earners", note: "All-time money earned", score: "earned", unit: "money" },
  { id: "rank", title: "Highest rank", note: "Rebirths, then rank", score: "rebirths * 100000 + rank", unit: "rank" },
  { id: "gens", title: "Most gens", note: "Gens placed on their plot", score: "gens", unit: "count", label: "gens" },
  { id: "bosses", title: "Boss slayers", note: "Box bosses + Wither Storms beaten", score: "boss_kills + storm_kills", unit: "count", label: "bosses" },
  { id: "pvp", title: "PvP kills", note: "Knockouts in the Battle Pit and PvP", score: "kills", unit: "count", label: "kills" },
  { id: "mobs", title: "Mob hunters", note: "Mobs and [BOT] fighters beaten", score: "mob_kills", unit: "count", label: "kills" },
  { id: "playtime", title: "Most playtime", note: "Time played on Box", score: "play_minutes", unit: "minutes" },
  { id: "blocks", title: "Blocks mined", note: "By the player, their workers and powers", score: "blocks", unit: "count", label: "blocks" },
  { id: "tokens", title: "Token collectors", note: "All-time tokens earned", score: "tokens_earned", unit: "count", label: "tokens" },
];

const FIELDS = {
  money: "money", earned: "earned", rank: "rank", rebirths: "rebirths", gens: "gens", kills: "kills",
  bossKills: "boss_kills", stormKills: "storm_kills", mobKills: "mob_kills", playMinutes: "play_minutes",
  blocks: "blocks", tokensEarned: "tokens_earned", lastSeen: "last_seen",
};

const q = {
  clear: db.prepare("DELETE FROM box_stats"),
  insert: db.prepare(`INSERT INTO box_stats (uuid, name, ${Object.values(FIELDS).join(", ")}, online, updated_at)
    VALUES (?, ?, ${Object.values(FIELDS).map(() => "?").join(", ")}, ?, ?)`),
  setMeta: db.prepare(`INSERT INTO stat_pushes (server, pushed_at, players, online) VALUES (?, ?, ?, ?)
    ON CONFLICT(server) DO UPDATE SET pushed_at = excluded.pushed_at, players = excluded.players, online = excluded.online`),
  meta: db.prepare("SELECT pushed_at, players, online FROM stat_pushes WHERE server = ?"),
  boards: BOARDS.map((b) =>
    db.prepare(`SELECT uuid, name, rank, rebirths, online, (${b.score}) AS score FROM box_stats
      WHERE (${b.score}) > 0 ORDER BY score DESC, name COLLATE NOCASE LIMIT ${TOP}`)
  ),
};

function finite(v, max = 1e300) {
  const n = Number(v);
  return Number.isFinite(n) ? Math.min(Math.max(n, 0), max) : 0;
}

function cleanStats(p) {
  if (!p || typeof p !== "object") return null;
  const uuid = String(p.uuid || "").toLowerCase();
  const name = cleanText(p.name);
  if (!accounts.MC_UUID.test(uuid) || !MC_NAME.test(name)) return null;
  const row = { uuid, name, online: p.online === true ? 1 : 0 };
  for (const [key, col] of Object.entries(FIELDS)) {
    const v = finite(p[key]);
    row[col] = col === "money" || col === "earned" || col === "tokens_earned" ? v : Math.floor(Math.min(v, Number.MAX_SAFE_INTEGER));
  }
  return row;
}

async function pluginBoxStats(req, res) {
  const body = await jsonBodyOrError(req, res, 4 * 1024 * 1024);
  if (!body) return;
  if (!Array.isArray(body.players)) return sendJson(res, 400, { ok: false, message: "players must be a list." });
  const seen = new Set();
  const rows = [];
  for (const p of body.players.slice(0, MAX_PLAYERS)) {
    const row = cleanStats(p);
    if (row && !seen.has(row.uuid)) {
      seen.add(row.uuid);
      rows.push(row);
    }
  }
  const now = nowIso();
  const online = Math.floor(finite(body.online, 100000));
  transaction(() => {
    q.clear.run();
    for (const r of rows) q.insert.run(r.uuid, r.name, ...Object.values(FIELDS).map((c) => r[c]), r.online, now);
    q.setMeta.run("box", now, rows.length, online);
  });
  sendJson(res, 200, { ok: true, received: rows.length });
}

/** Java players get their skin; Bedrock (Floodgate) UUIDs start with zeros and have no Java skin. */
function headId(uuid) {
  return uuid.startsWith("00000000-0000-0000-") ? null : uuid.replace(/-/g, "");
}

function getLeaderboard(req, res) {
  const meta = q.meta.get("box") || null;
  // Box stops sending while it's down: then nobody shows as online.
  const fresh = Boolean(meta && Date.now() - Date.parse(meta.pushed_at) < STALE_MS);
  const boards = BOARDS.map((b, i) => ({
    id: b.id,
    title: b.title,
    note: b.note,
    unit: b.unit,
    label: b.label || null,
    rows: q.boards[i].all().map((r) => ({
      name: r.name,
      head: headId(r.uuid),
      value: r.score,
      rank: r.rank,
      rebirths: r.rebirths,
      online: fresh && Boolean(r.online),
    })),
  }));
  res.setHeader("Cache-Control", "public, max-age=20");
  sendJson(res, 200, {
    ok: true,
    updatedAt: meta ? meta.pushed_at : null,
    players: meta ? meta.players : 0,
    online: fresh ? meta.online : 0,
    live: fresh,
    boards,
  });
}

module.exports = { pluginBoxStats, getLeaderboard };
