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
 * that hangs): a save queued behind such a read is answered within about this.
 */
const READ_WITHIN_MS = 2000;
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
 * ⚠ A READ THAT NEVER RETURNS (a disk that hangs) HELD EVERY LATER SAVE OF THE
 * FILE FOR GOOD. So each read has a ceiling, `readMs`: past it the read is
 * given up, its caller gets an error (isLate: a route answers 503), its step
 * never runs, so never writes, even when the read comes back later, and the
 * queue moves on to the next step, which reads the file on its own. A streak
 * of reads given up is said once; a read in time ends it.
 *
 * `fresh()` is one read of the file as it is on disk now, with the same
 * ceiling, and NOT in the queue: a read alone writes nothing, so it waits for
 * no step (a fresh() behind a read that hangs answered nothing for good).
 *
 * @param {object} o
 * @param {string} o.file
 * @param {(text: string|null) => any} o.parse  the value of the file's text (null: no file)
 */
function cached({ file, parse, gapMs = 1000, cap = READ_CAP, fsp = fs.promises, now = Date.now, log = () => { }, label = 'file', readMs = READ_WITHIN_MS }) {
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
    finally { looking = false; lookedAt = now(); }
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
  /** readNow within `readMs`, or given up (see above): rejects with an isLate error. */
  function readWithin() {
    let late = false;
    let timer;
    const ceiling = new Promise((ok, no) => {
      timer = setTimeout(() => {
        late = true;
        if (!lateSaid) {
          lateSaid = true;
          log(`${label}: ${file} was not read within ${readMs} ms (a disk that hangs?); what waited on it is answered with an error, and the next save reads it again`);
        }
        no(Object.assign(new Error(`${label}: ${file} could not be read in time`), { code: LATE }));
      }, readMs);
    });
    const read = readNow(() => late).then((v) => { if (!late) lateSaid = false; return v; });
    return Promise.race([read, ceiling]).finally(() => clearTimeout(timer));
  }
  let queue = Promise.resolve(); // this file's steps, one at a time
  function update(step) {
    const run = queue.then(async () => step(await readWithin()));
    queue = run.then(() => { }, () => { });
    return run;
  }
  return {
    get() {
      if (!looking && now() - lookedAt >= gapMs) look();
      return value;
    },
    note(v) { value = v; key = null; gen++; },
    /** One read-merge-write, one at a time per file, on its own read of the file (see above). */
    update,
    /** The value of the file as it is on disk NOW: a read alone, with the same ceiling, outside the queue. */
    fresh: readWithin,
  };
}

/**
 * The stop's: every store with a state not yet on disk is written now, all
 * together, for at most `ms`. True only if every newest state landed; each file
 * left behind is named in one loud line.
 */
async function flushAll(ms = 2000) {
  const all = [...stores];
  const r = await Promise.all(all.map((s) => s.flush(ms)));
  r.forEach((ok, i) => { if (!ok) all[i].lost(); });
  return r.every(Boolean);
}

module.exports = { open, cached, flushAll, readSmall, readSmallSync, changeKey, isLate, READ_CAP, READ_WITHIN_MS };
