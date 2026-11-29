'use strict';
// The auto-compact window a session's settings configure, when there is no
// `/context` reading to say what the running session actually uses.
//
// Claude Code (verified 2.1.322, 2026-11-28) compacts at `autoCompactWindow`
// rather than at the model window when one is set, and its own `/context`
// counts against it. It is set, strongest first, by:
//
//   env CLAUDE_CODE_AUTO_COMPACT_WINDOW            the process env, then the
//                                                  `env` blocks of the files below
//   modelSettings["<model id>"].autoCompactWindow  per model, the status line's model.id
//   autoCompactWindow                              top level
//
// across the user file (~/.claude/settings.json), then the session cwd's
// `.claude/settings.json`, then `.claude/settings.local.json` — a later file
// wins, as Claude Code merges them.
//
// ⚠ A FALLBACK, NOTHING MORE. A running session keeps the window it started
// with; one started before the setting was added runs past it (seen live at
// 882k of a 500k setting). statusline.effectiveContext applies this only while
// the session's usage is still under it.
//
// [resolveWindow] is pure; [settingsWindowFor] reads the files through a cache
// keyed by mtime and size, so a poll costs a stat per file. Nothing here throws.

const fs = require('node:fs');
const path = require('node:path');

const ENV_VAR = 'CLAUDE_CODE_AUTO_COMPACT_WINDOW';

function obj(v) { return v && typeof v === 'object' && !Array.isArray(v) ? v : null; }

/** A window from a settings file: a positive whole number of tokens, nothing else. */
function positiveCount(v) {
  return typeof v === 'number' && Number.isSafeInteger(v) && v > 0 ? v : null;
}

/** A window from the environment: digits only, positive. */
function envCount(v) {
  if (typeof v !== 'string' || !/^\d{1,15}$/.test(v.trim())) return null;
  return positiveCount(Number(v.trim()));
}

/** `claude-opus-5-5[1m]` → `claude-opus-5-5`: the base id the window suffix decorates. */
function baseModelId(id) {
  return typeof id === 'string' ? id.replace(/\[[^\]]*\]$/, '') : null;
}

/** The modelSettings entry for `modelId` (own keys only), by the exact id, then its base id. */
function modelEntry(layer, modelId) {
  const ms = obj(layer && layer.modelSettings);
  if (!ms || typeof modelId !== 'string' || !modelId) return null;
  for (const id of [modelId, baseModelId(modelId)]) {
    if (id && Object.prototype.hasOwnProperty.call(ms, id)) {
      const e = obj(ms[id]);
      if (e) return e;
    }
  }
  return null;
}

/**
 * The configured window, or null.
 *
 * @param {object} o
 * @param {object} [o.env] the process environment (only ENV_VAR is read)
 * @param {object} [o.user] parsed ~/.claude/settings.json
 * @param {object} [o.project] parsed <cwd>/.claude/settings.json
 * @param {object} [o.local] parsed <cwd>/.claude/settings.local.json
 * @param {string} [o.modelId] the status line's model.id
 */
function resolveWindow({ env = null, user = null, project = null, local = null, modelId = null } = {}) {
  const layers = [user, project, local].map(obj).filter(Boolean);   // weakest first
  const lastOf = (pick) => {
    let out = null;
    for (const l of layers) { const v = pick(l); if (v !== null) out = v; }
    return out;
  };
  const e = obj(env);
  const fromEnv = (e ? envCount(e[ENV_VAR]) : null)
    ?? lastOf((l) => { const le = obj(l.env); return le ? envCount(le[ENV_VAR]) : null; });
  if (fromEnv !== null) return fromEnv;
  const fromModel = lastOf((l) => { const m = modelEntry(l, modelId); return m ? positiveCount(m.autoCompactWindow) : null; });
  if (fromModel !== null) return fromModel;
  return lastOf((l) => positiveCount(l.autoCompactWindow));
}

// ---- the files, cached by mtime -------------------------------------------------

const cache = new Map();   // file -> { mtimeMs, size, json }
const stats = { reads: 0 };
const CACHE_MAX = 512;

/** A JSON object from `file`, or null (missing, unreadable, not JSON, not an object). A stat when unchanged. */
function readJsonCached(file) {
  if (typeof file !== 'string' || !file) return null;
  let st;
  try { st = fs.statSync(file); } catch { cache.delete(file); return null; }
  if (!st.isFile()) { cache.delete(file); return null; }
  const hit = cache.get(file);
  if (hit && hit.mtimeMs === st.mtimeMs && hit.size === st.size) return hit.json;
  let json = null;
  try {
    stats.reads += 1;
    json = obj(JSON.parse(fs.readFileSync(file, 'utf8')));
  } catch { json = null; }
  if (cache.size >= CACHE_MAX && !cache.has(file)) cache.delete(cache.keys().next().value);
  cache.set(file, { mtimeMs: st.mtimeMs, size: st.size, json });
  return json;
}

function cacheStats() { return { reads: stats.reads, entries: cache.size }; }

/**
 * The window a session's settings configure, or null.
 *
 * @param {object} o
 * @param {string} o.userFile the user settings file Claude Code reads
 * @param {string} [o.cwd] the session's working directory (project files under its `.claude/`)
 * @param {string} [o.modelId]
 * @param {object} [o.env] defaults to process.env
 */
function settingsWindowFor({ userFile = null, cwd = null, modelId = null, env = process.env } = {}) {
  try {
    const dir = typeof cwd === 'string' && path.isAbsolute(cwd) ? path.join(cwd, '.claude') : null;
    return resolveWindow({
      env,
      user: readJsonCached(userFile),
      project: dir ? readJsonCached(path.join(dir, 'settings.json')) : null,
      local: dir ? readJsonCached(path.join(dir, 'settings.local.json')) : null,
      modelId,
    });
  } catch { return null; }
}

module.exports = {
  ENV_VAR, resolveWindow, readJsonCached, settingsWindowFor, cacheStats, baseModelId,
};
