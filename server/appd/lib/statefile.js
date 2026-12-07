'use strict';
/**
 * ─── THE DAEMON'S OWN STATE FILES, KEPT IN MEMORY AND SAVED OFF THE LOOP ────
 *
 * A small JSON file that only this daemon writes (alerts.json, clients.json) is
 * read ONCE, when it is opened at start-up, where a synchronous read is fine.
 * From then on the state lives in memory and every read is the memory.
 *
 * Saving goes through one coalescing writer per file: `fs.promises` writes the
 * newest state to `<file>.tmp` (mode 0600) and renames it over the file, so a
 * crash at any point leaves the previous file whole. At most one write is in
 * flight; a change while it is out marks the state dirty and the newest state
 * is written after it, so an older state never lands after a newer one. A
 * failed write (EIO, ENOSPC) keeps the memory, is logged once until a write
 * succeeds again, and is retried on the next change, never in a loop.
 * `flushAll(ms)` lets a stop await what is still being written, with a ceiling.
 *
 * Why: under a congested disk the old synchronous read and rename of
 * alerts.json on every alert tick held the event loop for seconds at a time (a
 * read that updates atime waits for the filesystem journal, a rename waits on
 * writeback), with every request and every other job queued behind it.
 */
const fs = require('node:fs');

const stores = new Set();

/**
 * @param {object} o
 * @param {string} o.file          the JSON file
 * @param {() => object} o.fallback  the state when the file is missing or unreadable (a new object per call)
 * @param {number} [o.mode]        the mode a new file gets (0600)
 * @param {(...a: any[]) => void} [o.log]
 * @param {string} [o.label]       how the log names this file
 * @param {object} [o.fsp]         `fs.promises` (writeFile, rename); tests pass a slow or failing one
 * @param {Function} [o.readFileSync]  the one read at open; tests count it
 */
function open({ file, fallback, mode = 0o600, pretty = 0, log = () => { }, label = 'state', fsp = fs.promises, readFileSync = fs.readFileSync }) {
  let state;
  try { state = JSON.parse(readFileSync(file, 'utf8')); } catch { state = null; }
  if (!state || typeof state !== 'object') state = fallback();
  const tmp = `${file}.tmp`;
  let dirty = false;
  let running = null;
  let failing = false;

  async function drain() {
    while (dirty) {
      dirty = false;
      try {
        // The newest state, taken when this write begins: a change from here on
        // marks it dirty again and is written by the next turn of this loop.
        const text = JSON.stringify(state, null, pretty || undefined);
        await fsp.writeFile(tmp, text, { mode });
        await fsp.rename(tmp, file);
        if (failing) { failing = false; log(`${label}: saved again`); }
      } catch (e) {
        if (!failing) { failing = true; log(`${label}: could not persist state`, e && e.message); }
      }
    }
  }
  function kick() {
    dirty = true;
    if (running) return;
    // A change landing between the loop's last look and this `finally` would
    // otherwise wait for the change after it: looked at once more here.
    running = drain().finally(() => { running = null; if (dirty) kick(); });
  }

  const store = {
    /** The state, in memory. Change it in place and call changed(), or set() a new one. */
    get: () => state,
    /** Replaces the state and saves it, off the loop. */
    set(next) { state = next; kick(); },
    /** The state was changed in place: saves it, off the loop. */
    changed() { kick(); },
    /** A write is in flight or waiting. */
    busy: () => running !== null || dirty,
    /** Resolves true once nothing is left to write, false if `ms` passed first. */
    async flush(ms = 2000) {
      if (!running) return true;
      let timer;
      const ceiling = new Promise((ok) => { timer = setTimeout(() => ok(false), ms); });
      const settled = (async () => { while (running) await running; return true; })();
      try { return await Promise.race([settled, ceiling]); } finally { clearTimeout(timer); }
    },
  };
  stores.add(store);
  return store;
}

/**
 * A file this daemon reads on every tick but someone may also edit by hand: read
 * once at the first get(), then served from memory. Its stat is looked at through
 * `fs.promises` at most every `gapMs` (kicked by a get, never on a timer), and a
 * file whose mtime or size moved is re-read then; until it lands, get() answers
 * the value before. `note(value)` puts what this daemon has just written into
 * memory at once, and a look that began before it is not kept.
 *
 * @param {object} o
 * @param {string} o.file
 * @param {(text: string|null) => any} o.parse  the value of the file's text (null: no file)
 */
function cached({ file, parse, gapMs = 1000, fsp = fs.promises, statSync = fs.statSync, readFileSync = fs.readFileSync, now = Date.now }) {
  const keyOf = (st) => (st ? `${st.mtimeMs}:${st.size}` : 'none');
  let key;
  let value;
  try { const st = statSync(file); key = keyOf(st); value = parse(readFileSync(file, 'utf8')); }
  catch { key = 'none'; value = parse(null); }
  let lookedAt = now();
  let looking = false;
  let gen = 0;
  async function look() {
    looking = true;
    const g = gen;
    try {
      let st = null;
      try { st = await fsp.stat(file); } catch { st = null; }
      const k = keyOf(st);
      if (k === key) return;
      let text = null;
      if (st) text = await fsp.readFile(file, 'utf8');
      if (g !== gen) return;
      key = k;
      value = parse(text);
    } catch { /* unreadable now: the value before stands, and the next look tries again */ }
    finally { looking = false; lookedAt = now(); }
  }
  return {
    get() {
      if (!looking && now() - lookedAt >= gapMs) look();
      return value;
    },
    note(v) { value = v; key = null; gen++; },
  };
}

/** Every open file's pending write, awaited together for at most `ms`: true if all landed. */
async function flushAll(ms = 2000) {
  const r = await Promise.all([...stores].map((s) => s.flush(ms)));
  return r.every(Boolean);
}

module.exports = { open, cached, flushAll };
