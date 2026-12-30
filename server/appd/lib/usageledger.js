'use strict';
// The daemon's own token ledger: what `GET /v1/usage` serves instead of ccusage.
//
// ccusage answers "how much did today cost?" by walking EVERY transcript under
// ~/.claude/projects on every call. On a server where that tree is gigabytes it
// takes minutes, saturates the disk, and times out — which the Usage tab showed
// as an error. This module keeps a per-day ledger on disk and feeds it
// INCREMENTALLY: each transcript is read only past the byte offset it was last
// read to, and a sweep looks only at files that changed recently or grew. The
// whole tree is never walked for its contents; a sweep costs a `stat` per file
// plus the bytes that are new.
//
// Everything here is pure except the small I/O surface: `load`/`save` for the
// ledger file, `scanFile` for one transcript, `sweep` for a tree. The daemon
// owns scheduling; the tests drive these directly.
//
// SHAPES (verified against Claude Code 2.1.316):
//
//   An `assistant` record carries `message.model`, `message.id` and
//   `message.usage` {input_tokens, output_tokens, cache_creation_input_tokens,
//   cache_read_input_tokens, cache_creation: {ephemeral_5m_input_tokens,
//   ephemeral_1h_input_tokens}}. One API message is written as SEVERAL assistant
//   records — one per content block (`apiBlockIndex` 0, 1, …) — each repeating
//   the same `message.id` and the same usage. The ledger counts a message id
//   once. Subagent records (`isSidechain: true`, and the files under
//   `<session>/subagents/`) are real spend and are counted. A record with
//   `isApiErrorMessage: true` (model `<synthetic>`, zero usage) is not.
//
//   `api-request` records hold the whole outgoing request — 40–150 KB each and
//   most of a transcript's bytes. They embed earlier assistant messages, so a
//   naive substring test for `"type":"assistant"` would match them. They are
//   skipped on the raw line, before any JSON.parse, by their leading
//   `{"type":"api-request"`.
//
//   Headless chats (`claude -p`, the daemon's own Chats) write transcripts into
//   the same tree, keyed by the daemon's working directory, so their spend is
//   counted by the same sweep. The chat store's `messages.jsonl` keeps only the
//   `result` event's `costUsd`, not tokens, and ingesting it as well would count
//   the same API messages twice. So: transcripts only, one source of truth.
//
// DAYS are the host's local calendar days, the same bucketing `ccusage daily`
// uses by default, so the weekly correlation compares like with like.

const fs = require('node:fs');
const path = require('node:path');
const { priceTokens, bucketKey, ofPrompt, splitKey, matchFamily } = require('./pricing');

const LEDGER_VERSION = 1;
/** Bytes read per `readSync`; an api-request line can be 150 KB, so a chunk holds a few. */
const CHUNK = 256 * 1024;
/** Message ids remembered per file for de-duplication. Blocks of one message are consecutive. */
const SEEN_RING = 64;
/** Days kept in the ledger. The tab shows 7; the correlation compares 7; a month is slack. */
const KEEP_DAYS = 35;
/** A file entry not seen by a sweep for this long is forgotten (the transcript was deleted or archived). */
const FORGET_FILE_MS = 30 * 86_400_000;
/** The default "recently changed" window a sweep looks at. */
const DEFAULT_SINCE_MS = 10 * 60 * 1000;
/** How deep under a projects root transcripts live: <slug>/<id>.jsonl, <slug>/<id>/subagents/*.jsonl and <slug>/<id>/subagents/workflows/<wf>/*.jsonl (Claude Code 2.1.316). */
const MAX_DEPTH = 6;
/**
 * How long one listing, stat, open or read of a sweep may go unanswered (Train
 * J, J4; lib/statefile.js RETRY_AFTER_MS): past it the sweep gives that file up
 * for this pass and goes on with the rest. A disk that never answers one read
 * must not hold the sweep, nor keep every other file from being counted.
 */
const READ_STUCK_MS = require('./statefile').RETRY_AFTER_MS;
/**
 * At most this many reads given up and still out, each holding one of libuv's
 * threads: a pass ends when it reaches them and reads nothing more, and the
 * daemon starts no pass while they are out, so a disk that hangs for every file
 * cannot take every thread of the pool.
 */
const STUCK_OUT_MAX = 2;
const STUCK = 'ESWEEPSTUCK';
let stuckOut = 0;   // reads given up and not back yet: each still holds one of libuv's threads
/** The files and folders with a read given up still out (how many): a pass passes them by, no new read, no new thread. */
const stuckAt = new Map();
const isStuck = (e) => !!e && e.code === STUCK;
/** [p], or an ESWEEPSTUCK error past [ms], counted against [at] until it settles; what it answers later goes to [late] (a handle opened late is closed). */
function bounded(p, ms, late = () => { }, at = null) {
  let timer;
  const bound = new Promise((_, no) => {
    timer = setTimeout(() => {
      stuckOut += 1;
      if (at) stuckAt.set(at, (stuckAt.get(at) || 0) + 1);
      p.then(late, () => { }).catch(() => { }).finally(() => {
        stuckOut -= 1;
        if (!at) return;
        const n = stuckAt.get(at) - 1;
        if (n > 0) stuckAt.set(at, n); else stuckAt.delete(at);
      });
      no(Object.assign(new Error('a transcript read did not return in time'), { code: STUCK }));
    }, ms);
  });
  return Promise.race([p, bound]).finally(() => clearTimeout(timer));
}
/** The days one file's pass counted (scanFile), added into the ledger's. */
function addDays(ledger, found) {
  for (const [day, row] of Object.entries(found.days)) {
    const into = ledger.days[day] || (ledger.days[day] = { byModel: {} });
    for (const [key, b] of Object.entries(row.byModel)) {
      const t = into.byModel[key] || (into.byModel[key] = emptyBucket());
      for (const k of Object.keys(b)) t[k] += b[k];
    }
  }
}

const RAW_ASSISTANT = Buffer.from('"type":"assistant"');
const RAW_USAGE = Buffer.from('"usage"');
const RAW_API_REQUEST = Buffer.from('"api-request"');

function emptyLedger() {
  return { v: LEDGER_VERSION, days: {}, files: {} };
}

// The temporary files of this process's writes in flight (resolved path → count): load leaves them be.
const inFlight = new Map();

/**
 * Remove the temporary files writers of [file] left: `<ledger>.<pid>.tmp`, from
 * a stop or a kill during a write (P10b, 2026-12-09). A later process has
 * another pid, so nothing else ever writes over them, and each such stop left
 * one more ledger-sized file. Only regular files of exactly that name (digits
 * for the pid), only in the ledger's own folder; a link or a folder of that
 * name stays, and nothing is followed (unlink never follows a link either).
 * Never the file of a write this process has in flight; this pid's file is
 * otherwise a leftover too (pids are reused). Errors are ignored: a leftover
 * costs disk, never the ledger.
 */
function removeLeftovers(file) {
  const dir = path.dirname(path.resolve(file));
  const base = path.basename(file).replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const leftover = new RegExp(`^${base}\\.\\d+\\.tmp$`);
  let entries;
  try { entries = fs.readdirSync(dir, { withFileTypes: true }); } catch { return 0; }
  let n = 0;
  for (const e of entries) {
    if (!e.isFile() || !leftover.test(e.name)) continue;
    const p = path.join(dir, e.name);
    if (inFlight.has(p)) continue;
    try { fs.unlinkSync(p); n += 1; } catch { /* raced away */ }
  }
  return n;
}

/**
 * Read the ledger file; a missing or corrupt file is an empty ledger (the next
 * sweep rebuilds). The temporary files stopped writers left beside it go first.
 */
function load(file) {
  removeLeftovers(file);
  try {
    const d = JSON.parse(fs.readFileSync(file, 'utf8'));
    if (!d || typeof d !== 'object' || d.v !== LEDGER_VERSION) return emptyLedger();
    return { v: LEDGER_VERSION, days: d.days || {}, files: d.files || {}, ...(Number.isFinite(d.seq) ? { seq: d.seq } : {}) };
  } catch {
    return emptyLedger();
  }
}

/** tmp + rename: a daemon killed mid-write leaves the old ledger, never a truncated one. */
function save(file, ledger) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  const tmp = `${file}.${process.pid}.tmp`;
  fs.writeFileSync(tmp, JSON.stringify(ledger), { mode: 0o600 });
  fs.renameSync(tmp, file);
}

/**
 * The daemon's writer for one ledger file (P10b, 2026-12-09): save() did a sync
 * write + rename on every sweep, the same bytes when nothing grew, and a write
 * could hold the loop through a disk stall. This one writes the same format and
 * tmp name, through fs.promises, one write at a time, and only when the ledger's
 * text differs from the last one it wrote (or the file went). save(ledger) takes
 * the text at once (later changes to the object are the next save's) and resolves
 * true when written, false when skipped; it rejects when the write failed.
 *
 * flush(ms) is the stop's: a stop during a write held up by the disk left
 * `<file>.<pid>.tmp` behind (load removes such leftovers at the next start).
 */
function writer(file) {
  const fsp = fs.promises;
  let lastText = null;
  let chain = Promise.resolve();
  let pending = 0;
  async function put(text) {
    if (text === lastText) {
      try { await fsp.stat(file); return false; } catch { /* gone: written again */ }
    }
    lastText = null;
    await fsp.mkdir(path.dirname(file), { recursive: true });
    const tmp = path.resolve(`${file}.${process.pid}.tmp`);
    inFlight.set(tmp, (inFlight.get(tmp) || 0) + 1);
    try {
      await fsp.writeFile(tmp, text, { mode: 0o600 });
      await fsp.rename(tmp, file);
    } finally {
      const n = inFlight.get(tmp) - 1;
      if (n > 0) inFlight.set(tmp, n); else inFlight.delete(tmp);
    }
    lastText = text;
    return true;
  }
  return {
    save(ledger) {
      const text = JSON.stringify(ledger);
      pending += 1;
      const p = chain.then(() => put(text));
      chain = p.catch(() => { }).then(() => { pending -= 1; });
      return p;
    },
    /**
     * Resolves true once every save made so far, and any made while it waits,
     * has settled (written, skipped or failed: a failure is the save's to
     * report), false when `ms` passes first. It starts no write of its own.
     */
    async flush(ms = 2000) {
      if (!pending) return true;
      let timer;
      const ceiling = new Promise((ok) => { timer = setTimeout(() => ok(false), ms); });
      const settled = (async () => {
        while (pending) await chain;
        return true;
      })();
      try { return await Promise.race([settled, ceiling]); } finally { clearTimeout(timer); }
    },
  };
}

/** 'YYYY-MM-DD' in the host's time zone. */
function localDay(d) {
  const t = d instanceof Date ? d : new Date(d);
  if (Number.isNaN(t.getTime())) return null;
  return `${t.getFullYear()}-${String(t.getMonth() + 1).padStart(2, '0')}-${String(t.getDate()).padStart(2, '0')}`;
}

function num(v) { return typeof v === 'number' && Number.isFinite(v) ? v : 0; }

function emptyBucket() {
  return { input: 0, output: 0, cacheCreation: 0, cacheCreation5m: 0, cacheCreation1h: 0, cacheRead: 0, messages: 0 };
}

/**
 * Count one transcript record into the ledger.
 *
 * @param ledger the ledger to mutate
 * @param rec    a parsed transcript record
 * @param day    'YYYY-MM-DD' to book it under; defaults to the record's own timestamp, local
 * @param seen   optional ring (array, mutated) of message ids already counted for this source
 * @returns true when the record added tokens, false when it was not a countable message
 */
function ingestRecord(ledger, rec, day, seen) {
  if (!rec || rec.type !== 'assistant' || rec.isApiErrorMessage) return false;
  const m = rec.message;
  if (!m || typeof m !== 'object' || !m.usage || typeof m.usage !== 'object') return false;
  const model = typeof m.model === 'string' ? m.model : '';
  if (!model || model === '<synthetic>') return false;
  const id = typeof m.id === 'string' ? m.id : null;
  if (id && Array.isArray(seen)) {
    if (seen.includes(id)) return false;
    seen.push(id);
    if (seen.length > SEEN_RING) seen.splice(0, seen.length - SEEN_RING);
  }
  const u = m.usage;
  const input = num(u.input_tokens);
  const output = num(u.output_tokens);
  const cacheCreation = num(u.cache_creation_input_tokens);
  const cacheRead = num(u.cache_read_input_tokens);
  const c5m = u.cache_creation && typeof u.cache_creation === 'object' ? num(u.cache_creation.ephemeral_5m_input_tokens) : 0;
  const c1h = u.cache_creation && typeof u.cache_creation === 'object' ? num(u.cache_creation.ephemeral_1h_input_tokens) : 0;
  if (input + output + cacheCreation + cacheRead === 0) return false;
  const when = day || localDay(rec.timestamp) || localDay(new Date());
  const tsSec = rec.timestamp ? Date.parse(rec.timestamp) / 1000 : NaN;
  const key = bucketKey(ofPrompt(model, input + cacheRead + cacheCreation), tsSec);
  const dayRow = ledger.days[when] || (ledger.days[when] = { byModel: {} });
  const b = dayRow.byModel[key] || (dayRow.byModel[key] = emptyBucket());
  b.input += input;
  b.output += output;
  b.cacheCreation += cacheCreation;
  // The split never exceeds the total it splits; a record that disagrees is read as unsplit.
  if (c5m + c1h <= cacheCreation) { b.cacheCreation5m += c5m; b.cacheCreation1h += c1h; }
  b.cacheRead += cacheRead;
  b.messages += 1;
  return true;
}

/**
 * One counted message as lib/weekshare.js wants it: when, what it cost at API
 * prices (null: a Claude model with no price here) and the Claude Code that wrote
 * it. Null for one from before [from] or without a time, and for a model that is not
 * Claude's, which uses nothing of a plan.
 */
function noteOf(rec, from) {
  const ts = Date.parse(rec.timestamp);
  const { model } = rec.message;
  if (!(ts >= from) || !(matchFamily(model) || /claude/i.test(model))) return null;
  const one = { days: {} };
  ingestRecord(one, rec, 'day');
  const { costUsd, unpricedTokens } = dayRow('day', one.days.day);
  return { ts, usd: unpricedTokens ? null : costUsd, version: rec.version };
}

/** Is this raw line worth parsing? Cheap byte tests, the api-request skip first. */
function wantLine(line) {
  if (line.length < 64) return false;
  // The record type is the first key Claude Code writes, so the skip is a test on
  // the head alone — never a scan of the 150 KB behind it.
  if (line.subarray(0, 40).indexOf(RAW_API_REQUEST) !== -1) return false;
  if (line.indexOf(RAW_ASSISTANT) === -1) return false;
  if (line.indexOf(RAW_USAGE) === -1) return false;
  return true;
}

/**
 * Read one transcript past its stored offset and count what is new.
 *
 * Only whole lines are consumed: a half-written last line (Claude Code appends
 * in pieces) is left for the next scan, and the offset stops before it. A file
 * shorter than its offset was replaced — it is re-read from the start.
 *
 * Async so a long backfill can yield between chunks, and every stat, open and
 * read is on libuv's pool, never the daemon's thread (Train J, J4): a sampler on
 * a live daemon found its main thread waiting in these reads, mostly of the
 * subagent transcripts of running sessions, and on a busy disk one such read
 * holds every request behind it. The bytes read and what is made of them are
 * the same.
 *
 * [noted] is who else wants each message counted (noteOf): `took(file, notes)` is
 * told of them, from the moment `from` (ms) on, where the pass stops and with it. Of
 * a file that is read anew because it is shorter, only what was written since it was
 * last seen.
 *
 * @returns {bytesRead, lines, counted}
 */
async function scanFile(ledger, file, { now = Date.now(), yieldEvery = 4, readMs = READ_STUCK_MS, noted = null } = {}) {
  const out = { bytesRead: 0, lines: 0, counted: 0 };
  // Every read below is bounded; one given up counts against this file until it answers (sweep passes the file by meanwhile).
  const within = (p, ms, late) => bounded(p, ms, late, file);
  const givenUp = () => { out.stuck = true; return out; };
  let st;
  try { st = await within(fs.promises.stat(file), readMs); } catch (e) { return isStuck(e) ? givenUp() : out; }
  // What this pass learns is kept aside and put into the ledger only where the
  // pass stops (Train J, J4): a pass given up at a read the disk never answered
  // leaves the file's offset, its seen ring and the days as they were, so the
  // pass after it counts nothing twice.
  const known = ledger.files[file];
  const entry = { ...(known || { offset: 0 }), seen: known && Array.isArray(known.seen) ? known.seen.slice() : [] };
  entry.seenAt = now;
  entry.mtimeMs = st.mtimeMs;
  let noteFrom = noted ? noted.from : Infinity;
  if (st.size < entry.offset) { entry.offset = 0; entry.seen = []; noteFrom = Math.max(noteFrom, known.seenAt || 0); }
  const found = { days: {} };
  const notes = [];
  const commit = () => {
    if (known) Object.assign(known, entry); else ledger.files[file] = entry;
    addDays(ledger, found);
    if (notes.length) noted.took(file, notes);
    return out;
  };
  if (st.size === entry.offset) return commit();

  let fh;
  try { fh = await within(fs.promises.open(file, 'r'), readMs, (late) => late.close().catch(() => { })); } catch (e) { return isStuck(e) ? givenUp() : commit(); }
  let failed = null;
  let stuck = false;
  try {
    let pos = entry.offset;
    let carry = Buffer.alloc(0);
    let chunks = 0;
    const end = st.size;
    while (pos < end) {
      const buf = Buffer.alloc(Math.min(CHUNK, end - pos));
      const { bytesRead: n } = await within(fh.read(buf, 0, buf.length, pos), readMs);
      if (n <= 0) break;
      pos += n;
      out.bytesRead += n;
      const chunk = carry.length ? Buffer.concat([carry, buf.subarray(0, n)]) : buf.subarray(0, n);
      let at = 0;
      for (;;) {
        const nl = chunk.indexOf(0x0a, at);
        if (nl === -1) break;
        const line = chunk.subarray(at, nl);
        at = nl + 1;
        out.lines += 1;
        // Consumed up to and including this newline.
        entry.offset = pos - chunk.length + at;
        if (!wantLine(line)) continue;
        let d;
        try { d = JSON.parse(line.toString('utf8')); } catch { continue; }
        if (!ingestRecord(found, d, null, entry.seen)) continue;
        out.counted += 1;
        const note = noteFrom < Infinity ? noteOf(d, noteFrom) : null;
        if (note) notes.push(note);
      }
      carry = Buffer.from(chunk.subarray(at));
      if (++chunks % yieldEvery === 0) await new Promise((r) => setImmediate(r));
    }
  } catch (e) {
    if (isStuck(e)) stuck = true; else failed = e;
  }
  // Nor is a close waited on past the bound: the bytes are read by then.
  if (stuck) fh.close().catch(() => { }); else await within(fh.close(), readMs).catch(() => { });
  if (stuck) return givenUp();
  // A read that failed keeps what came before it, as it always did.
  commit();
  if (failed) throw failed;
  return out;
}

/** Every *.jsonl under a projects root, with its stat, to a bounded depth. */
function listTranscripts(root, depth = 0, out = []) {
  let names;
  try { names = fs.readdirSync(root, { withFileTypes: true }); } catch { return out; }
  for (const e of names) {
    const p = path.join(root, e.name);
    if (e.isDirectory()) {
      if (depth < MAX_DEPTH) listTranscripts(p, depth + 1, out);
    } else if (e.isFile() && e.name.endsWith('.jsonl')) {
      try { out.push({ file: p, st: fs.statSync(p) }); } catch { /* raced away */ }
    }
  }
  return out;
}

/**
 * listTranscripts with the listings and stats on libuv's pool (sweep): the same
 * files, in the same order. Not read (Train J, J4), and listed without a stat: a
 * file or folder with a read given up earlier still out ({ skipped }), one whose
 * read is given up here ({ stuck }, and the listing goes on), and, once
 * STUCK_OUT_MAX given-up reads are out, the next one ({ stuck }): the listing
 * ends there (out.ended).
 */
async function listTranscriptsAsync(root, depth = 0, out = [], readMs = READ_STUCK_MS) {
  const passBy = (p, dir) => {
    if (stuckAt.has(p)) out.push({ file: p, dir, skipped: true });
    else if (stuckOut >= STUCK_OUT_MAX) { out.push({ file: p, dir, stuck: true }); out.ended = true; } else return false;
    return true;
  };
  if (out.ended || passBy(root, true)) return out;
  let names;
  try { names = await bounded(fs.promises.readdir(root, { withFileTypes: true }), readMs, undefined, root); } catch (e) { if (isStuck(e)) out.push({ file: root, dir: true, stuck: true }); return out; }
  for (const e of names) {
    if (out.ended) return out;
    const p = path.join(root, e.name);
    if (e.isDirectory()) {
      if (depth < MAX_DEPTH) await listTranscriptsAsync(p, depth + 1, out, readMs);
    } else if (e.isFile() && e.name.endsWith('.jsonl') && !passBy(p, false)) {
      try { out.push({ file: p, st: await bounded(fs.promises.stat(p), readMs, undefined, p) }); } catch (err) { if (isStuck(err)) out.push({ file: p, stuck: true }); /* else raced away */ }
    }
  }
  return out;
}

/**
 * Bring the ledger up to date from the transcript trees.
 *
 * A file is read when it changed within `sinceMs`, when it is known and grew past
 * its stored offset, or — for a file this ledger has never seen — when it
 * changed within `backfillMs` (the daemon's first sweep after a start, so the
 * week fills in; 0 otherwise). Nothing else is opened. Entries for files that
 * are gone or unseen for a month, and days older than KEEP_DAYS, are dropped.
 * [noted]: see scanFile.
 *
 * @returns {files: stat'ed, candidates: opened, scanned: read (had new bytes), bytesRead, counted, ms}, and
 *   what it left out (Train J, J4), each only when there is one: gaveUp (every file or folder given up: a read
 *   unanswered past [readMs], or none started once STUCK_OUT_MAX given-up reads were out), stuck (the first of
 *   them), skipped (passed by while a read of it given up earlier is still out), folders (those of gaveUp and
 *   skipped that are folders: every transcript under one is out), ended (stopped at the limit), unlisted (what
 *   a listing cut at the limit, or a root after the stop, held was not looked at: no number for it)
 */
async function sweep(ledger, roots, { sinceMs = DEFAULT_SINCE_MS, backfillMs = 0, now = Date.now(), readMs = READ_STUCK_MS, noted = null } = {}) {
  const t0 = Date.now();
  const stats = { files: 0, candidates: 0, scanned: 0, bytesRead: 0, counted: 0, ms: 0 };
  const present = new Set();
  // A file left out keeps its offset and seen ring, and the pass goes on with
  // the rest until STUCK_OUT_MAX given-up reads are out: then it reads nothing
  // more and ends. Nothing is forgotten on a listing it did not finish.
  let whole = true;
  // At the limit no read starts, and every listed file the pass would have read
  // is named as given up: what is left out is never counted short.
  let full = false;
  const leftOut = ({ file, dir, skipped }) => {
    if (dir) { whole = false; (stats.folders || (stats.folders = [])).push(file); }
    if (skipped) { (stats.skipped || (stats.skipped = [])).push(file); return; }
    if (stats.stuck === undefined) stats.stuck = file;
    (stats.gaveUp || (stats.gaveUp = [])).push(file);
  };
  const stop = () => { stats.ended = true; stats.ms = Date.now() - t0; return stats; };
  for (const root of roots) {
    const listed = await listTranscriptsAsync(root, 0, [], readMs);
    for (const it of listed) {
      const { file, st } = it;
      if (!it.dir) present.add(file);
      if (!st) { leftOut(it); continue; }
      stats.files += 1;
      const entry = ledger.files[file];
      const age = now - st.mtimeMs;
      const recent = age <= sinceMs;
      const grew = entry ? st.size !== entry.offset : false;
      const backfill = !entry && backfillMs > 0 && age <= backfillMs;
      if (!recent && !grew && !backfill) {
        if (entry) entry.seenAt = now;
        continue;
      }
      if (full || stuckOut >= STUCK_OUT_MAX) { full = true; leftOut({ file }); continue; }
      const r = await scanFile(ledger, file, { now, readMs, noted });
      if (r.stuck) { leftOut({ file }); continue; }
      stats.candidates += 1;
      if (r.bytesRead) stats.scanned += 1;
      stats.bytesRead += r.bytesRead;
      stats.counted += r.counted;
    }
    if (listed.ended || (full && roots.indexOf(root) < roots.length - 1)) stats.unlisted = true;
    if (listed.ended || full) return stop();
  }
  if (whole) {
    for (const [file, entry] of Object.entries(ledger.files)) {
      if (!present.has(file) && now - (entry.seenAt || 0) > FORGET_FILE_MS) delete ledger.files[file];
    }
  }
  const cutoff = localDay(new Date(now - KEEP_DAYS * 86_400_000));
  for (const day of Object.keys(ledger.days)) if (day < cutoff) delete ledger.days[day];
  stats.ms = Date.now() - t0;
  return stats;
}

/** One day's totals plus its priced cost, in the row shape the apps decode (lib/usage normalizeDay). */
function dayRow(date, row) {
  const byModel = (row && row.byModel) || {};
  let input = 0; let output = 0; let cacheCreate = 0; let cacheRead = 0; let messages = 0;
  const priced = {};
  for (const [key, b] of Object.entries(byModel)) {
    input += b.input || 0;
    output += b.output || 0;
    cacheCreate += b.cacheCreation || 0;
    cacheRead += b.cacheRead || 0;
    messages += b.messages || 0;
    const c5m = b.cacheCreation5m || 0;
    const c1h = b.cacheCreation1h || 0;
    priced[key] = {
      input: b.input || 0,
      output: b.output || 0,
      cacheRead: b.cacheRead || 0,
      cacheCreation5m: c5m,
      cacheCreation1h: c1h,
      cacheCreationUnsplit: Math.max(0, (b.cacheCreation || 0) - c5m - c1h),
    };
  }
  const cost = priceTokens(priced);
  return {
    date,
    inputTokens: input,
    outputTokens: output,
    cacheCreationTokens: cacheCreate,
    cacheReadTokens: cacheRead,
    totalTokens: input + output + cacheCreate + cacheRead,
    costUsd: cost.usd,
    messages,
    models: cost.byModel.map((r) => r.model),
    unpricedTokens: cost.unpricedTokens,
  };
}

/** The last `days` local days ending at `today`, oldest first. */
function dayWindow(today, days) {
  const [y, m, d] = String(today).split('-').map(Number);
  const out = [];
  for (let i = days - 1; i >= 0; i--) out.push(localDay(new Date(y, m - 1, d - i)));
  return out;
}

/**
 * The summary `GET /v1/usage` serves: the SAME shape lib/usage's summarizeUsage
 * built from ccusage — {today, week:{days, totalTokens, inputTokens, outputTokens,
 * cacheReadTokens, cacheCreationTokens, costUsd}, daily:[rows]} — so the apps
 * need no change. `daily` holds only days with spend, like ccusage's output;
 * `week.days` is their count.
 */
function summarize(ledger, today = localDay(new Date()), days = 7) {
  const rows = [];
  for (const date of dayWindow(today, days)) {
    const row = ledger.days[date];
    if (!row || !Object.keys(row.byModel || {}).length) continue;
    rows.push(dayRow(date, row));
  }
  const sum = (k) => rows.reduce((a, r) => a + (r[k] || 0), 0);
  return {
    today: rows.find((r) => r.date === today) ?? null,
    week: {
      days: rows.length,
      totalTokens: sum('totalTokens'),
      inputTokens: sum('inputTokens'),
      outputTokens: sum('outputTokens'),
      cacheReadTokens: sum('cacheReadTokens'),
      cacheCreationTokens: sum('cacheCreationTokens'),
      costUsd: Math.round(sum('costUsd') * 1e6) / 1e6,
    },
    daily: rows,
  };
}

/** The conversation a transcript belongs to: a helper's is under the folder of the one it works for. */
function conversationOf(file) {
  const at = file.indexOf(`${path.sep}subagents${path.sep}`);
  return path.basename(at < 0 ? file : file.slice(0, at)).replace(/\.jsonl$/, '');
}

/** Plain per-day totals of the ledger (unpriced), for the correlation file. */
function dayTotals(ledger, date) {
  const row = ledger.days[date];
  if (!row) return null;
  const r = dayRow(date, row);
  return {
    inputTokens: r.inputTokens,
    outputTokens: r.outputTokens,
    cacheCreationTokens: r.cacheCreationTokens,
    cacheReadTokens: r.cacheReadTokens,
    totalTokens: r.totalTokens,
    costUsd: r.costUsd,
    messages: r.messages,
  };
}

/**
 * Compare `ccusage daily --json` with the ledger for the same days.
 *
 * @returns {at, days: {date: ccusage totals}, ledger: {date: our totals}, driftPercent: {date: pct}}
 *   driftPercent = (ledger - ccusage) / ccusage * 100 on totalTokens, 1 decimal;
 *   null when ccusage has no tokens for the day.
 */
function correlate(ledger, parsed, dates, at = Date.now()) {
  const cc = {};
  for (const d of Array.isArray(parsed && parsed.daily) ? parsed.daily : []) {
    const date = String(d.period ?? d.date ?? '');
    if (!date) continue;
    const input = d.inputTokens ?? 0; const output = d.outputTokens ?? 0;
    const cr = d.cacheCreationTokens ?? 0; const rd = d.cacheReadTokens ?? 0;
    cc[date] = {
      inputTokens: input, outputTokens: output, cacheCreationTokens: cr, cacheReadTokens: rd,
      totalTokens: d.totalTokens ?? (input + output + cr + rd),
      costUsd: d.totalCost ?? d.cost ?? null,
    };
  }
  const out = { at, days: {}, ledger: {}, driftPercent: {} };
  for (const date of dates) {
    const a = cc[date] || null;
    const b = dayTotals(ledger, date);
    out.days[date] = a;
    out.ledger[date] = b;
    const base = a ? a.totalTokens : 0;
    out.driftPercent[date] = base > 0
      ? Math.round(((b ? b.totalTokens : 0) - base) / base * 1000) / 10
      : null;
  }
  return out;
}

/** At most this many ccusage runs per Sunday that did not write a result (#43). */
const CORRELATION_TRIES = 2;
/** And the second no sooner than this after the first one started. */
const CORRELATION_RETRY_MS = 2 * 3_600_000;
/** Attempts older than this are dropped when a new one is noted. */
const CORRELATION_ATTEMPTS_KEEP_MS = 8 * 86_400_000;

/** The start times of [attempts] (a list of {at, outcome}) inside [from, to); anything malformed is ignored. */
function attemptTimes(attempts, from, to) {
  if (!Array.isArray(attempts)) return [];
  return attempts
    .map((a) => (a && typeof a === 'object' ? Number(a.at) : NaN))
    .filter((at) => Number.isFinite(at) && at >= from && at < to);
}

/**
 * Is the weekly ccusage correlation due? Sunday at or after 05:00 host time, not
 * already written since the start of that Sunday (so a restart later in the day
 * does not run it twice, and a missed Sunday catches up as soon as the daemon is
 * up on one), and fewer than CORRELATION_TRIES tries made that Sunday, the next
 * one CORRELATION_RETRY_MS after the last.
 *
 * ⚠ A FAILED RUN IS A TRY (#43). It writes no file, so lastAt alone said "due"
 * again on every ten-minute tick all Sunday — each tick another ccusage reading
 * the whole transcript tree. [attempts] is the list kept beside the ledger
 * (beginCorrelationAttempt / settleCorrelationAttempt), so a restart does not
 * reset it; a run the daemon died in is still in it, as 'running'.
 */
function correlationDue(now, lastAt, attempts = []) {
  const t = new Date(now);
  if (t.getDay() !== 0 || t.getHours() < 5) return false;
  const sundayStart = new Date(t.getFullYear(), t.getMonth(), t.getDate()).getTime();
  if (lastAt >= sundayStart) return false;
  const sundayEnd = new Date(t.getFullYear(), t.getMonth(), t.getDate() + 1).getTime();
  const tries = attemptTimes(attempts, sundayStart, sundayEnd);
  if (tries.length >= CORRELATION_TRIES) return false;
  return !tries.length || now - Math.max(...tries) >= CORRELATION_RETRY_MS;
}

/**
 * The attempt list with a run that starts at [at] added, as 'running' — written
 * BEFORE ccusage starts, so a daemon killed mid-run (the OOM case) has still
 * spent the try. Entries older than eight days go.
 */
function beginCorrelationAttempt(attempts, at) {
  const kept = (Array.isArray(attempts) ? attempts : [])
    .filter((a) => a && typeof a === 'object' && Number.isFinite(Number(a.at)) && at - Number(a.at) < CORRELATION_ATTEMPTS_KEEP_MS);
  return [...kept, { at, outcome: 'running' }];
}

/**
 * The attempt list once the run that started at [at] has ended: 'ok', 'failed',
 * 'timeout', 'killed' — or 'busy', another ccusage held the host lock (flock's
 * exit 75), which never started, so it is taken back out: not a try.
 */
function settleCorrelationAttempt(attempts, at, outcome) {
  const list = Array.isArray(attempts) ? attempts : [];
  if (outcome === 'busy') return list.filter((a) => !(a && Number(a.at) === at));
  return list.map((a) => (a && Number(a.at) === at ? { ...a, outcome } : a));
}

/** Model ids present in a ledger day, era keys folded back to the id (for the tests and the correlation). */
function modelsOf(ledger, date) {
  const row = ledger.days[date];
  return row ? [...new Set(Object.keys(row.byModel).map((k) => splitKey(k).model))] : [];
}

module.exports = {
  emptyLedger, load, save, writer, localDay, ingestRecord, wantLine, scanFile, listTranscripts, sweep,
  stuckReads: () => stuckOut, READ_STUCK_MS, STUCK_OUT_MAX,
  summarize, dayRow, conversationOf, dayWindow, dayTotals, correlate, correlationDue, modelsOf,
  beginCorrelationAttempt, settleCorrelationAttempt, CORRELATION_TRIES, CORRELATION_RETRY_MS,
  LEDGER_VERSION, SEEN_RING, KEEP_DAYS, DEFAULT_SINCE_MS, MAX_DEPTH,
};
