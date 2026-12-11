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
 * is written after it, so an older state never lands after a newer one.
 *
 * A failed write (EIO, ENOSPC) keeps the memory and leaves the store DIRTY: it
 * is logged once until a write lands again, and tried again at the next change
 * and by itself after a back-off (1 s, doubling, at most 60 s: a timer, never a
 * loop, never a second write in flight). `flush()` writes a dirty store at once
 * and answers true only when the newest state is on disk; `flushAll(ms)` is the
 * stop's, and names every file it leaves behind.
 *
 * Why: under a congested disk the old synchronous read and rename of
 * alerts.json on every alert tick held the event loop for seconds at a time (a
 * read that updates atime waits for the filesystem journal, a rename waits on
 * writeback), with every request and every other job queued behind it.
 */
const fs = require('node:fs');
const path = require('node:path');

const stores = new Set();

/** The first retry after a failed write, and the most a retry ever waits. */
const RETRY_FIRST_MS = 1000;
const RETRY_MAX_MS = 60_000;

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
  let dirty = false; // the memory holds a state the file does not
  let running = null; // the write in flight: resolves true when it left the file current
  let failing = false;
  let backoff = 0; // the wait before the next retry; 0 while writes land
  let retry = null;
  let gen = 0; // bumped by every change: a write carries the generation it was taken at
  let savedGen = 0; // the newest generation known to be on disk

  /** Writes until the file holds the newest state (true), or a write fails (false: still dirty). */
  async function drain() {
    while (dirty) {
      dirty = false;
      try {
        // The newest state, taken when this write begins: a change from here on
        // marks it dirty again and is written by the next turn of this loop.
        const g = gen;
        const text = JSON.stringify(state, null, pretty || undefined);
        await fsp.writeFile(tmp, text, { mode });
        await fsp.rename(tmp, file);
        if (g > savedGen) savedGen = g;
        backoff = 0;
        if (failing) { failing = false; log(`${label}: saved again`); }
      } catch (e) {
        dirty = true;
        if (!failing) { failing = true; log(`${label}: could not persist state`, e && e.message); }
        return false;
      }
    }
    return true;
  }
  function start() {
    if (running) return;
    if (retry) { clearTimeout(retry); retry = null; }
    running = drain().then((ok) => {
      running = null;
      if (!ok) later();
      // A change landing between the loop's last look and here would otherwise
      // wait for the change after it: looked at once more.
      else if (dirty) start();
      return ok;
    });
  }
  /** After a failed write: once more by itself, later each time, never in a loop. */
  function later() {
    backoff = backoff ? Math.min(backoff * 2, RETRY_MAX_MS) : RETRY_FIRST_MS;
    retry = setTimeout(() => { retry = null; if (dirty) start(); }, backoff);
    if (retry.unref) retry.unref();
  }
  function kick() { gen++; dirty = true; start(); }

  const store = {
    file,
    /** The state, in memory. Change it in place and call changed(), or set() a new one. */
    get: () => state,
    /** Replaces the state and saves it, off the loop. */
    set(next) { state = next; kick(); },
    /** The state was changed in place: saves it, off the loop. */
    changed() { kick(); },
    /** A write is in flight. (A store whose write failed is unsaved() until a retry lands.) */
    busy: () => running !== null,
    /** The memory holds a state the file does not (a write waiting, in flight, or failed). */
    unsaved: () => dirty || running !== null,
    /**
     * Writes a dirty store NOW (a failed one too, without waiting for its
     * retry) and resolves true only once the newest state is on disk: false if
     * that write fails, or `ms` passes first.
     */
    async flush(ms = 2000) {
      if (!dirty && !running) return true;
      start();
      let timer;
      const ceiling = new Promise((ok) => { timer = setTimeout(() => ok(false), ms); });
      const settled = (async () => {
        while (running) if (!(await running)) return false;
        return !dirty;
      })();
      try { return await Promise.race([settled, ceiling]); } finally { clearTimeout(timer); }
    },
    /** The generation of the state in memory now: pass it to savedThrough() right after a change. */
    generation: () => gen,
    /**
     * Resolves true once a state at least as new as generation `g` is on disk,
     * false when `ms` passes first. Unlike flush(), later changes do not hold it
     * back: a store changed every 100 ms (device beats) on a slow disk never has
     * its NEWEST state on disk, yet the write that carried `g` lands. A failed
     * write is tried again inside the wait, a quarter second apart, without
     * waiting for its back-off.
     */
    async savedThrough(g, ms = 2000) {
      const until = Date.now() + ms;
      let nextTry = 0;
      for (;;) {
        if (savedGen >= g) return true;
        const now = Date.now();
        const left = until - now;
        if (left <= 0) return false;
        if (!running && dirty && now >= nextTry) { start(); nextTry = now + 250; }
        await new Promise((resolve) => setTimeout(resolve, Math.min(50, left)));
      }
    },
    /** The stop could not save the newest state: one loud line, naming the file. */
    lost() { log(`${label}: NOT SAVED at the stop: ${file} keeps an older state, and the newest one is lost`); },
  };
  stores.add(store);
  return store;
}

// ---- whole files saved off the loop, by path --------------------------------
//
// saveSoon(file, text) is open()'s writer for a file the daemon keeps no store
// for (the session registry, a session's notes). The text is at once the
// file's newest intended content for every reader in this process (pending),
// and is written off the loop: `<file>.tmp` (mode 0600), then a rename over the
// file, so a crash at any point leaves the previous file whole. One write per
// file is out at a time and a newer text replaces a queued older one, so an
// older text never lands after a newer one. At most SAVE_SLOTS writes are out
// across all files: a congested disk then holds a few of libuv's threads, never
// all of them, and every read waiting behind them.
//
// A write that has not returned within its bound is set aside: said ONCE, its
// waiters told no (landed() resolves false), and when it returns the newest
// text is written after it, never a second write beside it. A failed write
// keeps the text, is said once, and is tried again with the newest text after
// a back-off (as open()'s stores). flushAll() writes every queued text at the
// stop and names each file it leaves behind.

const slots = new Map();
/** Writes out at once across all files; the rest wait their turn. */
const SAVE_SLOTS = 4;
/** A write not returned within this is set aside (said once, waiters told no). */
const SAVE_BOUND_MS = 5000;
/** Each file's newest generation: one more with every saveSoon of it, kept when its slot goes (never reused). */
const fileGens = new Map();
let savesOut = 0;
const turns = [];

function slotTurn() {
  if (savesOut < SAVE_SLOTS) { savesOut++; return Promise.resolve(); }
  return new Promise((ok) => { turns.push(ok); });
}
function slotFree() {
  const next = turns.shift();
  if (next) next(); else savesOut--;
}
/** Settles waiters: those whose generation is on disk (`ok`), or every one (a write that failed or is late). */
function tell(s, ok) {
  s.waiters = s.waiters.filter((w) => {
    if (ok && w.g > s.savedGen) return true;
    w.done(ok);
    return false;
  });
}

async function slotDrain(s) {
  await slotTurn();
  try {
    while (s.gen > s.savedGen) {
      // The newest text, taken as this write begins: a save from here on waits
      // for this write and is written by the next turn of this loop.
      const g = s.gen;
      const text = s.text;
      const tmp = `${s.file}.tmp`;
      const bound = setTimeout(() => {
        if (!s.late) {
          s.late = true;
          s.log(`${s.label}: a save of ${path.basename(s.file)} has not returned in ${s.boundMs} ms; set aside, the newest content is written once it returns`);
        }
        tell(s, false);
      }, s.boundMs);
      if (bound.unref) bound.unref();
      try {
        try {
          await s.fsp.writeFile(tmp, text, { mode: s.mode });
        } catch (e) {
          if (!e || e.code !== 'ENOENT') throw e;
          await s.fsp.mkdir(path.dirname(s.file), { recursive: true });
          await s.fsp.writeFile(tmp, text, { mode: s.mode });
        }
        await s.fsp.rename(tmp, s.file);
      } catch (e) {
        if (!s.failing) { s.failing = true; s.log(`${s.label}: could not save ${path.basename(s.file)}`, e && e.message); }
        tell(s, false);
        return false;
      } finally { clearTimeout(bound); }
      if (g > s.savedGen) s.savedGen = g;
      s.backoff = 0;
      if (s.failing || s.late) { s.failing = false; s.late = false; s.log(`${s.label}: ${path.basename(s.file)} saved again`); }
      tell(s, true);
    }
    return true;
  } finally { slotFree(); }
}
function slotStart(s) {
  if (s.running) return;
  if (s.retry) { clearTimeout(s.retry); s.retry = null; }
  s.running = slotDrain(s).then((ok) => {
    s.running = null;
    if (!ok) slotLater(s);
    else if (s.gen > s.savedGen) slotStart(s);
    // Current on disk and nobody waiting: readers go to the file again.
    else if (!s.waiters.length && slots.get(s.file) === s) slots.delete(s.file);
    return ok;
  });
}
function slotLater(s) {
  s.backoff = s.backoff ? Math.min(s.backoff * 2, RETRY_MAX_MS) : RETRY_FIRST_MS;
  s.retry = setTimeout(() => { s.retry = null; if (s.gen > s.savedGen) slotStart(s); }, s.backoff);
  if (s.retry.unref) s.retry.unref();
}

/**
 * Saves [text] as [file]'s whole content, off the loop (see above). Returns its
 * generation, one more than the file's previous one; landed(file, ms, gen)
 * waits for it. Never throws for the disk: a write that fails is said and
 * tried again.
 * @param {object} [o]
 * @param {object} [o.fsp]  `fs.promises` (writeFile, rename, mkdir); tests pass a slow or failing one
 */
function saveSoon(file, text, { mode = 0o600, log = () => { }, label = 'file', fsp = fs.promises, boundMs = SAVE_BOUND_MS } = {}) {
  let s = slots.get(file);
  if (!s) {
    // A file with no slot is current on disk: every generation it had landed.
    s = { file, text: '', gen: 0, savedGen: fileGens.get(file) || 0, running: null, failing: false, late: false, backoff: 0, retry: null, waiters: [] };
    slots.set(file, s);
  }
  Object.assign(s, { text: String(text), mode, log, label, fsp, boundMs });
  s.gen = (fileGens.get(file) || 0) + 1;
  fileGens.set(file, s.gen);
  slotStart(s);
  return s.gen;
}

/** [file]'s newest saved text not yet known on disk, with its generation; null when the file is current. */
function pending(file) {
  const s = slots.get(file);
  return s && s.gen > s.savedGen ? { text: s.text, gen: s.gen } : null;
}

/**
 * [file]'s generations: `newest`, the one its latest saveSoon returned (0 when
 * it was never saved here), and `saved`, the newest one known on disk (a write
 * carries the newest generation it took). A request that made a save answers
 * "saved" once `saved` reaches that save's generation.
 */
function generation(file) {
  const newest = fileGens.get(file) || 0;
  const s = slots.get(file);
  return { newest, saved: s ? s.savedGen : newest };
}

/**
 * Resolves true once a write of [file] carrying generation [gen] or a newer
 * one is on disk (no [gen]: the newest as of this call); false when [ms]
 * passes first, or the write that would carry it fails or is set aside. A
 * request that answers "saved" waits for its own save's generation, off the
 * loop: a newer save still out never holds it.
 */
function landed(file, ms = SAVE_BOUND_MS, gen = 0) {
  const s = slots.get(file);
  if (!s) return Promise.resolve(true);
  const g = gen > 0 ? Math.min(gen, s.gen) : s.gen;
  if (s.savedGen >= g) return Promise.resolve(true);
  return new Promise((ok) => {
    const w = { g, done: null };
    const timer = setTimeout(() => { s.waiters = s.waiters.filter((x) => x !== w); ok(false); }, ms);
    w.done = (v) => { clearTimeout(timer); ok(v); };
    s.waiters.push(w);
  });
}

/** The stop's, for one queued file: written now (a failed one too, without its back-off). */
function slotFlush(s, ms) {
  if (s.retry) { clearTimeout(s.retry); s.retry = null; }
  slotStart(s);
  return landed(s.file, ms);
}

// ---- files someone may also edit by hand -------------------------------------

/** A hand-editable file larger than this is not read (settings and project files are a few KB). */
const READ_CAP = 1024 * 1024;
// O_NOCTTY: a terminal device in a file's place never becomes this daemon's controlling terminal.
const READ_FLAGS = fs.constants.O_RDONLY | fs.constants.O_NONBLOCK | (fs.constants.O_NOCTTY || 0);
// O_NOFOLLOW: for a file that must not be a link, a link put in its place after its lstat fails the open (ELOOP).
const NO_FOLLOW = fs.constants.O_NOFOLLOW || 0;
const gone = (e) => !!e && (e.code === 'ENOENT' || e.code === 'ENOTDIR');
const LINK = 'is a symbolic link';
/**
 * How long one read of a cached() file may take before it is given up (a disk
 * that hangs), and how long a save may wait for a read that is out: counted
 * from when the save came, or from the last time a read of the file came back
 * if that is later. On a disk that says nothing, every save queued behind a
 * read is answered (late) within about this; on a slow disk that still answers,
 * the queued saves land.
 */
const READ_WITHIN_MS = 2000;
/**
 * How long a read of a cached() file that never came back holds the saves
 * after it, counted from its start: past this, ONE more read starts (never a
 * third while both are out), so a read lost for good holds nothing for good.
 */
const RETRY_AFTER_MS = 5000;
const LATE = 'EREADLATE';
/** Whether `e` is a cached() file's read given up at its ceiling (a route answers 503). */
const isLate = (e) => !!e && e.code === LATE;

/**
 * What moves when a file is changed by any means: a rename-save gives a new
 * inode, and a same-size edit inside the mtime granularity (or a save that puts
 * the mtime back) still moves the ctime.
 */
function changeKey(st) {
  return st ? `${st.dev}:${st.ino}:${st.size}:${st.mtimeMs}:${st.ctimeMs}` : 'none';
}

/** Why a file is left unread: not a regular file, or larger than the cap (null: read it). */
function refusal(st, cap = READ_CAP) {
  if (st.isSymbolicLink()) return LINK; // an lstat's (noFollow): the link itself is judged, never what it points at
  if (!st.isFile()) return 'is not a regular file';
  if (st.size > cap) return `is larger than ${cap} bytes`;
  return null;
}

/**
 * A hand-editable file's text, read so that nothing can park a thread on it:
 * opened O_NONBLOCK (a FIFO opens at once instead of waiting for a writer), the
 * DESCRIPTOR's stat decides, so what was opened is what is judged, and only a
 * regular file of at most `cap` bytes is read.
 *
 * `noFollow` (the project files): the path's own lstat judges it BEFORE any
 * open, so a symbolic link, a FIFO or a device in a file's place is never
 * opened, and the open adds O_NOFOLLOW, so a link put there after the lstat is
 * refused too. Without it (the settings file) a link is followed and its
 * target judged by the descriptor, as before.
 * @returns {Promise<{st: fs.Stats|null, text: string|null, refused?: string}>}
 *   st null: there is no file; refused: why it was left unread
 */
async function readSmall(file, { cap = READ_CAP, fsp = fs.promises, noFollow = false } = {}) {
  let lst = null;
  if (noFollow) {
    try { lst = await (fsp.lstat ? fsp.lstat(file) : fs.promises.lstat(file)); }
    catch (e) { if (gone(e)) return { st: null, text: null }; throw e; }
    const why = refusal(lst, cap);
    if (why) return { st: lst, text: null, refused: why };
  }
  const flags = noFollow ? READ_FLAGS | NO_FOLLOW : READ_FLAGS;
  let fh;
  try { fh = await (fsp.open ? fsp.open(file, flags) : fs.promises.open(file, flags)); }
  catch (e) {
    if (gone(e)) return { st: null, text: null };
    if (noFollow && e.code === 'ELOOP') return { st: lst, text: null, refused: LINK };
    throw e;
  }
  try {
    const st = await fh.stat();
    const why = refusal(st, cap);
    if (why) return { st, text: null, refused: why };
    // Node reads a regular file up to the size its own fstat gives; a file that
    // grew past the cap since this one is caught by the length.
    const text = await (fsp.readFile || fs.promises.readFile)(fh, 'utf8');
    if (Buffer.byteLength(text) > cap) return { st, text: null, refused: `is larger than ${cap} bytes` };
    return { st, text };
  } finally {
    await fh.close().catch(() => { });
  }
}

/** readSmall's twin, for a first read on the loop: the same rules, and no FIFO holds the thread. */
function readSmallSync(file, { cap = READ_CAP, noFollow = false } = {}) {
  let lst = null;
  if (noFollow) {
    try { lst = fs.lstatSync(file); } catch (e) { if (gone(e)) return { st: null, text: null }; throw e; }
    const why = refusal(lst, cap);
    if (why) return { st: lst, text: null, refused: why };
  }
  let fd;
  try { fd = fs.openSync(file, noFollow ? READ_FLAGS | NO_FOLLOW : READ_FLAGS); }
  catch (e) {
    if (gone(e)) return { st: null, text: null };
    if (noFollow && e.code === 'ELOOP') return { st: lst, text: null, refused: LINK };
    throw e;
  }
  try {
    const st = fs.fstatSync(fd);
    const why = refusal(st, cap);
    if (why) return { st, text: null, refused: why };
    let buf = Buffer.allocUnsafe(Math.min(st.size, cap) + 1);
    let n = 0;
    for (;;) {
      if (n === buf.length) {
        if (n > cap) return { st, text: null, refused: `is larger than ${cap} bytes` };
        const more = Buffer.allocUnsafe(Math.min(n * 2, cap + 1));
        buf.copy(more, 0, 0, n);
        buf = more;
      }
      const got = fs.readSync(fd, buf, n, buf.length - n, n);
      if (!got) break;
      n += got;
    }
    return { st, text: buf.toString('utf8', 0, n) };
  } finally {
    try { fs.closeSync(fd); } catch { /* closed */ }
  }
}

/**
 * A file this daemon reads on every tick but someone may also edit by hand: read
 * once at the first get(), then served from memory. Its stat is looked at through
 * `fs.promises` at most every `gapMs` (kicked by a get, never on a timer), and a
 * file whose change key moved (changeKey: inode, size, mtime, ctime) is re-read
 * then; until it lands, get() answers the value before. Only a regular file of
 * at most `cap` bytes is ever read (readSmall): a FIFO, a device or an oversized
 * file keeps the last good value and is said once. `note(value)` puts what this
 * daemon has just written into memory at once, and a look that began before it
 * is not kept.
 *
 * A save merges its change onto the file as it is on disk NOW, so a hand edit
 * made a moment ago is not written over, and it does so ONE AT A TIME per file:
 * `update(step)` queues one read-merge-write with its OWN read of the file;
 * `step` gets the value read, makes its change and its save before it returns,
 * and the next step reads the file again after that save. Two saves at once
 * each merge onto the file, never onto a copy from before the other's save or
 * before a hand edit. A step and fresh() get what they read from the file; only
 * a file that could not be read (refused, EIO, EACCES) gives the value before,
 * said once. A step waits on nothing but its read.
 *
 * ⚠ A DISK THAT HANGS: ONE READ OF THE FILE AT A TIME, AND EVERY SAVE ANSWERED.
 * A read that never returns held every later save for good; giving each read
 * up at a ceiling and letting the next save read on its own then piled up one
 * read per save, each holding a thread of the pool every other file call of
 * the process waits for, and the n-th save waited n ceilings. So:
 * - A read has a ceiling, `readMs`: past it its step is answered with an error
 *   (isLate: a route answers 503) and never runs, so never writes, even when
 *   the read comes back later; that read changes nothing in memory.
 * - Only one read of the file from the steps is out at a time (out: started
 *   and not come back, whether or not its step was given up). A step that comes
 *   while one is out WAITS for it, with no read of its own, for `readMs`
 *   counted from when it came or from the last time a read of the file came
 *   back (in time or late: the disk answered), whichever is later: on a disk
 *   that says nothing every waiting step is answered late within about one
 *   ceiling, even before a step ahead of it; on a slow disk that answers, they
 *   land. When the read comes back, the next step reads the file ON ITS OWN,
 *   with a ceiling of its own; the steps that run keep their order.
 * - A read out longer than `retryMs` (from its start) holds no step any more:
 *   ONE more read starts. With two out, steps wait and are answered late until
 *   one comes back: never a third thread.
 * - The look get() starts is one at a time and none starts while two reads
 *   are out; a step starts no read that would make a third thread beside the
 *   look. The daemon's own calls hold at most two threads of the file.
 * A streak of steps answered late is said once; a read in time ends it.
 *
 * `fresh()` is one read of the file as it is on disk now, with the same
 * ceiling, retry and one-at-a-time rule in a slot of ITS OWN: it waits for
 * another fresh()'s read, never for a step's, and no step waits for it (a read
 * alone writes nothing).
 *
 * @param {object} o
 * @param {string} o.file
 * @param {(text: string|null) => any} o.parse  the value of the file's text (null: no file)
 */
function cached({ file, parse, gapMs = 1000, cap = READ_CAP, fsp = fs.promises, now = Date.now, log = () => { }, label = 'file', readMs = READ_WITHIN_MS, retryMs = RETRY_AFTER_MS }) {
  let key = null;
  let value;
  let said = null;
  /** A file left unread is said once for each change of it. */
  const leftUnread = (r) => {
    const k = changeKey(r.st);
    if (said !== k) { said = k; log(`${label}: ${file} ${r.refused}; not read, the value before stands`); }
    return k;
  };
  try {
    const r = readSmallSync(file, { cap });
    if (r.refused) { key = leftUnread(r); value = parse(null); } else { key = changeKey(r.st); value = parse(r.text); }
  } catch { key = null; value = parse(null); }
  let lookedAt = now();
  let looking = false;
  let gen = 0;
  async function look() {
    looking = true;
    const g = gen;
    try {
      let st = null;
      try { st = await fsp.stat(file); } catch (e) { if (!gone(e)) throw e; }
      if (changeKey(st) === key) return;
      // Judged on this stat first: a FIFO or a device is never even opened.
      const why = st && refusal(st, cap);
      const r = why ? { st, text: null, refused: why } : await readSmall(file, { cap, fsp });
      if (g !== gen) return;
      if (r.refused) { key = leftUnread(r); return; }
      key = changeKey(r.st);
      value = parse(r.text);
      said = null;
    } catch { /* unreadable now: the value before stands, and the next look tries again */ }
    finally { looking = false; lookedAt = now(); pump(steps); } // a step may have waited for this thread
  }
  /** A file that could not be read (EACCES, EIO): said once for each reason, until a read lands again. */
  const unreadable = (e) => {
    const k = `error:${(e && e.code) || 'unknown'}`;
    if (said !== k) { said = k; log(`${label}: ${file} could not be read (${(e && e.message) || e}); the value before stands`); }
  };
  /**
   * One read of the file as it is on disk now (off the loop): answers what IT
   * read. It is the memory from here on unless a look or a note newer than this
   * read came meanwhile (that one stands; this read is still what is answered).
   */
  async function readNow(givenUp = () => false) {
    const g = ++gen;
    let r;
    try { r = await readSmall(file, { cap, fsp }); } catch (e) { if (!givenUp()) unreadable(e); return value; }
    if (givenUp()) return value; // came back past its ceiling: nobody waits for it, and it changes nothing
    if (r.refused) { const k = leftUnread(r); if (g === gen) key = k; return value; }
    const v = parse(r.text);
    if (g === gen) { key = changeKey(r.st); value = v; said = null; }
    return v;
  }
  let lateSaid = false;
  /** The error of a caller answered past its ceiling (isLate); a streak of them is said once. */
  function lateError() {
    if (!lateSaid) {
      lateSaid = true;
      log(`${label}: ${file} was not read within ${readMs} ms (a disk that hangs?); what waited on it is answered with an error; later saves wait for that read, and one more read starts if it is still out after ${retryMs} ms`);
    }
    return Object.assign(new Error(`${label}: ${file} could not be read in time`), { code: LATE });
  }
  /**
   * A one-at-a-time slot (see above): `out` its reads started and not come
   * back, `queue` its callers waiting, `turn` the one reading (or running its
   * step) now. Every ceiling is a `readMs` timer, so callers whose ceilings end
   * together are answered in their order.
   */
  const slot = () => ({ out: [], queue: [], turn: null });
  const steps = slot();
  const fresher = slot();
  /** Past its ceiling: answered late, never runs; a read it started stays out. */
  function giveUp(s, e) {
    if (e.late || e.back) return;
    e.late = true;
    if (s.turn === e) s.turn = null; else s.queue.splice(s.queue.indexOf(e), 1);
    e.no(lateError());
    pump(s);
  }
  const ceiling = (s, e) => { clearTimeout(e.timer); e.timer = setTimeout(() => giveUp(s, e), readMs); };
  /** The next caller reads when no read holds it: none out, or one out past retryMs; never a third thread (for steps the look counts). */
  function pump(s) {
    if (s.turn || !s.queue.length) return;
    if (s.out.some((r) => !r.stale) || s.out.length + (s === steps && looking ? 1 : 0) >= 2) return;
    const e = s.queue.shift();
    s.turn = e;
    ceiling(s, e); // a ceiling of its own for its read
    const r = { stale: false, timer: setTimeout(() => { r.stale = true; pump(s); }, retryMs) };
    r.timer.unref();
    s.out.push(r);
    // Back, in time or late (a parse that throws is back too: its caller gets that error, as before).
    const back = (failed, v) => {
      clearTimeout(r.timer);
      s.out.splice(s.out.indexOf(r), 1);
      if (!e.late) {
        e.back = true;
        clearTimeout(e.timer);
        if (!failed) lateSaid = false;
        new Promise((ok) => ok(failed ? Promise.reject(v) : e.step(v))).then(e.ok, e.no).then(() => { s.turn = null; pump(s); });
      }
      pump(s);
      for (const w of s.queue) ceiling(s, w); // the disk answered: a waiting caller's ceiling counts from now
    };
    readNow(() => e.late).then((v) => back(false, v), (err) => back(true, err));
  }
  /** One caller in the slot's line: what `step` returns on its own read of the file, or an isLate error. */
  function enter(s, step) {
    const answer = new Promise((ok, no) => {
      const e = { step, ok, no, late: false, back: false, timer: null };
      s.queue.push(e);
      pump(s);
      if (s.turn !== e) ceiling(s, e);
    });
    answer.catch(() => { }); // a caller that never waits for it leaves no unhandled rejection (the save queue's chain never did)
    return answer;
  }
  return {
    get() {
      if (!looking && now() - lookedAt >= gapMs && steps.out.length < 2) look();
      return value;
    },
    note(v) { value = v; key = null; gen++; },
    /** One read-merge-write, one at a time per file, on its own read of the file (see above). */
    update: (step) => enter(steps, step),
    /** The value of the file as it is on disk NOW: a read alone, in a one-at-a-time slot of its own (see above). */
    fresh: () => enter(fresher, (v) => v),
  };
}

/**
 * Whether the folder a stat `st` gave is ANOTHER folder than the one `was` was
 * taken of, though both have one dev:ino (a folder removed and made again can
 * get its inode back): told by the birth time (birthtimeMs; a `{ ...stats }`
 * copy keeps it), where the filesystem gives a real one. None on either side
 * (0): not told. A birth time equal to the ctime may be the ctime itself (a
 * stat made without statx gives it in the birth time's place, and it moves at
 * every entry made in the folder), so two births that each equal their ctime
 * tell another folder only when `parent()`, a stat of the folder it is in,
 * shows a birth apart from its ctime: then this process's stats give real ones.
 * @param {fs.Stats|null} was
 * @param {fs.Stats|null} st
 * @param {() => Promise<fs.Stats>} parent
 * @returns {Promise<boolean>}
 */
async function bornAgain(was, st, parent) {
  const a = (was && was.birthtimeMs) || 0;
  const b = (st && st.birthtimeMs) || 0;
  if (!a || !b || a === b) return false;
  if (a !== was.ctimeMs || b !== st.ctimeMs) return true;
  const p = await Promise.resolve().then(parent).catch(() => null);
  return !!(p && p.birthtimeMs && p.birthtimeMs !== p.ctimeMs);
}

/**
 * The stop's: every store with a state not yet on disk is written now, all
 * together, for at most `ms`, and so is every queued save, also one made while
 * the stop flushes (the daemon's timers and requests still run then): saves are
 * written until no file has a newer text than it saved, the stores have
 * answered and `also` (the stop's other waits) has settled, or `ms` passes. A
 * file whose write fails here is tried once per text. True only if every
 * newest state landed; each file left behind is named in one loud line. Nothing
 * is awaited between that count and the answer: a save made before the caller
 * goes on is in it.
 * @param {number} [ms]
 * @param {Promise<unknown>|null} [also]  answered no sooner than this settles (within `ms`)
 * @param {object} [o]
 * @param {number} [o.savesMs]  the ceiling for the queued saves (saveSoon's: the session registry, a
 *   session's notes), `ms` by default; the stop gives them longer than the stores
 * @param {boolean} [o.last]  the stop's: each request still waiting on a save (landed) is told at the
 *   end whether its generation is on disk, so the process never exits with one unanswered
 */
async function flushAll(ms = 2000, also = null, { savesMs = ms, last = false } = {}) {
  const t0 = Date.now();
  const until = t0 + ms;
  const savesUntil = t0 + savesMs;
  const all = [...stores];
  let storesOk = null;
  let alsoDone = !also;
  // Each store keeps its own ceiling of `ms`; one that throws did not land.
  const storesDone = Promise.all(all.map((s) => Promise.resolve().then(() => s.flush(ms)).catch(() => false)))
    .then((r) => { storesOk = r; });
  const alsoSettled = Promise.resolve(also).then(() => { alsoDone = true; }, () => { alsoDone = true; });
  const failedAt = new Map(); // a file whose write failed in this flush -> the generation it failed at
  for (;;) {
    const now = Date.now();
    const left = until - now;
    const savesLeft = savesUntil - now;
    const queued = savesLeft > 0 ? [...slots.values()].filter((s) => s.gen > s.savedGen && failedAt.get(s) !== s.gen) : [];
    if (queued.length) {
      const r = await Promise.all(queued.map((s) => slotFlush(s, savesLeft)));
      // False with the write still out (set aside past its bound) is waited for again; a failed one is not.
      r.forEach((ok, i) => { if (!ok && queued[i].failing) failedAt.set(queued[i], queued[i].gen); });
      continue;
    }
    if (storesOk && (alsoDone || left <= 0)) break;
    // Nothing to write now and the stop still waits: a save may come meanwhile.
    const wake = [storesOk ? null : storesDone, alsoDone || left <= 0 ? null : alsoSettled].filter(Boolean);
    const nap = Math.min(50, Math.max(left, savesLeft));
    if (nap > 0) wake.push(new Promise((ok) => { setTimeout(ok, nap); }));
    await Promise.race(wake);
  }
  let ok = true;
  storesOk.forEach((done, i) => { if (!done) { ok = false; all[i].lost(); } });
  for (const s of slots.values()) {
    if (last) { for (const w of s.waiters) w.done(s.savedGen >= w.g); s.waiters = []; }
    if (s.gen <= s.savedGen) continue;
    ok = false;
    s.log(`${s.label}: NOT SAVED at the stop: ${s.file} keeps an older content, and the newest one is lost`);
  }
  return ok;
}

module.exports = {
  open, cached, flushAll, readSmall, readSmallSync, changeKey, bornAgain, isLate, READ_CAP, READ_WITHIN_MS, RETRY_AFTER_MS,
  saveSoon, pending, generation, landed, SAVE_SLOTS, SAVE_BOUND_MS,
};
