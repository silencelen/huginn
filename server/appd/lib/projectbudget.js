'use strict';
// A project's soft budget: what its sessions spent this week against a weekly
// figure the owner set, and the thresholds that are said once a week. The
// daemon keeps the ledger beside the project and does the saying.
//
// Owner decision 2026-11-15: a SOFT budget — a note to the lead and an alert to
// the owner at thresholds, never a hard stop. The unit (decided 2026-11-30) is
// the dashboard's own: the estimated API-price cost (lib/pricing.js) of what the
// members' transcripts record, which weights cache reads, cache writes and
// output the way the bill does. On a subscription that is a measure of how heavy
// the work is, not money owed. There is no default: a project has a budget only
// when one was set.
//
// ⚠ THE LEDGER KEEPS TOKENS, READ INCREMENTALLY, FILED BY TIMESTAMP (fix round
// 1 of G5 step 3; the first ledger kept dollars, as "whole spend when the week
// began" and "most seen since", read off the dashboard's roll-up). Per
// CONVERSATION (the Claude session id, so a re-role, a loss and a restore on
// its own conversation, or a reopen is one entry and never two) it holds, for
// its transcript and each of its agents' transcripts, how far it was read
// (`off`) and which file that was (`node`, dev:ino, and the parent's path, as
// step 2's watch tells a file); and this week's tokens by model and UTC day, in
// the units lib/pricing.js prices. What that bought:
//   • A look reads only the bytes after `off` (and an agent's after its own):
//     the first ledger walked every member through the dashboard's cache of 24
//     sessions, so past 24 budgeted members every minute re-parsed from byte 0.
//   • Every record counts in the week its TIMESTAMP falls in, judged record by
//     record. Before the week's start is history, never this week's spend: a
//     three-week gap with no look does not land on the first look after it as
//     one week's spend. At or after the week's end (written while a look read,
//     the week ending under it) is the week it falls in, kept apart (`later`)
//     until that week begins: never the old week's, never lost.
//   • The week's dollars are this week's tokens priced at READ time with the
//     table in force, all of them at one table, and each day at the rate era
//     that table gives the day, as the dashboard prices it (fix round 2: a key
//     that carried the era decided when the record was READ kept an old table's
//     era after the table changed).
// A file that is another one now (a new dev:ino or path) or that SHRANK is read
// again from byte 0, and what it holds up to the newest record already seen in
// it (`hw`) is not new: those records were counted, or were history.
//
// ⚠ UNLESS IT HOLDS THE SAME RECORDS UP TO WHERE THE ENTRY LEFT IT (fix round
// 4; round 5 made the print a chain). Each entry keeps a chain over every record
// read before its `off` (`fp` = H(fp before, H(record)), carried by the reads
// themselves: a look still reads only its new bytes). Another file (a restore
// from .gz, a copy, a move) is re-read over [0, off) once; when that gives the
// same chain, ending at `off`, it reads on from `off` and nothing of it is
// counted again. Round 4's print of the LAST record alone took a different file
// ending in the same record for a copy, and skipped the spend before it.
// The floor cannot tell what was counted: a record stamped far ahead is filed
// as of the look that read it, so a re-read from byte 0 at a later look filed
// it again past the floor, and a call with no request id is never known again.
// An `off` never passes what its `fp` covers: a file untouched since before the
// week began is read for its chain alone (nothing of it filed), not skipped.
//
// ⚠ AN ENTRY IS NEVER DROPPED BECAUSE ONE LOOK DID NOT SEE ITS FILE (fix round
// 2). A file gone for a look (the storage cleanup gzips an ended member's folder
// and may restore it, as a new file) keeps its entry, so its `hw` floor guards
// the re-read from byte 0; an entry is let go only once nothing it held is this
// week's.
//
// ⚠ AN ERROR HOLDS BACK WHAT IT STRUCK, NEVER THE WHOLE CONVERSATION (fix round
// 3; round 2 skipped the conversation whole, so an agents' folder that never
// lists kept its readable transcript out of the week for good, re-read it at
// every look, and nothing said so). The agents are listed before the transcript
// is read; a listing, a stat, an open or a read that fails with an error other
// than absence leaves that file's entry (or every agent's, for the listing) as
// it was, and everything else is read and counted. The conversation is then
// `partial` in the ledger until a look reads it whole, and the answer says the
// figure is `incomplete`.
//
// ⚠ THE LOOK'S CLOCK BOUNDS A RECORD'S (fix round 3). A record stamped more than
// a day past the look's clock (a host clock that jumped) is filed as of the
// look, and `hw` is never set past the look's time: a far stamp neither waits
// for a far week (keeping its conversation until then) nor sets a floor that
// hides what is written once the clock is back.

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const { priceTokens, bucketKey, ofPrompt } = require('./pricing');
// The walks, stats and opens below are fs.promises (P10b): a budget look reads member
// transcripts every minute, and a sync read of a file Claude appends to can wait in the kernel.
const { walkLinesAsync, usageOnce, creationSplit } = require('./sessiongraph');
const { listAgentFilesAsync, nextTurn } = require('./agents');

const WEEK_MS = 7 * 24 * 3600 * 1000;
const THRESHOLDS = [50, 80, 100];
/** Whole cents: a figure under one cent was stored as zero, and the percentage divided by it. */
const MIN_WEEKLY_USD = 0.01;
const MAX_WEEKLY_USD = 100_000;
/** What one read step parses before the event loop gets a turn (sessiongraph's STEP). */
const STEP = 2 * 1024 * 1024;
/** Request ids kept per file, so a call whose records a look cut in two is counted once. */
const RECENT = 4;
/**
 * An agent file last written this long before the week began may still be
 * growing: its place is kept. One older than that holds only history: it is
 * not kept (a stat a look), and one read to its end and that old is let go.
 */
const WARM_MS = 3600 * 1000;
/** A record stamped more than this past the look's clock is filed as of the look. */
const AHEAD_MS = 24 * 3600 * 1000;
/** The chain over no record: an entry's `fp` at byte 0 (chainOf). */
const FP0 = '0'.repeat(32);
const FP_RE = /^[0-9a-f]{32}$/;
/** The units lib/pricing.js prices, per bucket (sessiongraph's zeroModelTokens). */
const UNITS = ['input', 'output', 'cacheRead', 'cacheCreation5m', 'cacheCreation1h', 'cacheCreationUnsplit'];

function weeklyProblem(w) {
  return typeof w !== 'number' || !Number.isFinite(w) || w < MIN_WEEKLY_USD || w > MAX_WEEKLY_USD;
}

/** Why this cannot be a project's budget, or null. `null` (and `{weeklyUsd: null}`) is no budget. */
function budgetProblem(b) {
  if (b === null) return null;
  if (!b || typeof b !== 'object' || Array.isArray(b)) return 'budget is {weeklyUsd} or null';
  if (Object.keys(b).some((k) => k !== 'weeklyUsd')) return 'budget takes only weeklyUsd (estimated dollars a week), or null';
  if (!Object.prototype.hasOwnProperty.call(b, 'weeklyUsd')) return 'budget is {weeklyUsd} or null';
  if (b.weeklyUsd !== null && weeklyProblem(b.weeklyUsd)) {
    return `budget.weeklyUsd is a number of dollars from ${MIN_WEEKLY_USD} to ${MAX_WEEKLY_USD}, or null for none`;
  }
  return null;
}

/**
 * The budget as stored and used: `{weeklyUsd}` in whole cents, or null. A
 * stored figure that is no budget (a hand edit, another version) reads as
 * none, never as a zero to divide by.
 */
function cleanBudget(b) {
  if (!b || typeof b !== 'object' || Array.isArray(b) || weeklyProblem(b.weeklyUsd)) return null;
  return { weeklyUsd: Math.round(b.weeklyUsd * 100) / 100 };
}

/** The estimated dollars of a bucket -> units accumulation, at the table in force. */
function priceUsd(byModel) { return priceTokens(byModel).usd; }

// ------------------------------------------------------------------ the ledger
//
// {v: 2, start, figure, said, seq, convs: {<conversation>: {files, week, later, partial?}}}
//   start   ms the week began; figure: the weekly cents `said` was judged against
//   said    thresholds said this week; seq: one more each look (a look that
//           read against one ledger never steps another)
//   files   '.' the transcript {path, node, off, hw, recent, fp}; an agent's by
//           its name under <conversation>/subagents {node, off, hw, recent, fp}
//           (fp: the chain over every record before `off`, FP0 at byte 0, or
//           null when not known: chainOf)
//   week    '<model>[ long] <UTC day>' -> units, of records from `start` to its week's end
//   later   '<ms the next week begins>' -> the same, of records at or after the
//           week's end (a look files nothing further ahead): the rollover adopts it
//   partial true from a read of it that held part of it back (an error other
//           than absence) until a read that holds nothing back: the figure may
//           be incomplete
//
// Maps are built without a prototype: a conversation, an agent or a model is a
// name read from outside, and `__proto__` is a name.

const plain = () => Object.create(null);
const isObj = (o) => !!o && typeof o === 'object' && !Array.isArray(o);
const count = (n) => typeof n === 'number' && Number.isFinite(n) && n >= 0;

function emptyLedger(now) { return { v: 2, start: now, figure: null, said: [], seq: 0, convs: plain() }; }

// ---------------------------------------------------------------- the day keys
//
// Tokens are kept by model and UTC day, never by rate era: an era is a judgment
// of the price table, and the table at read time is the one that judges. A
// model id cannot hold a space (lib/pricing.js KEY_SEP), so the day is what
// follows the last one. Where a long prompt costs more, the model says so
// (pricing.ofPrompt): that is what the request was, and no later look can tell.

const DAY_RE = /^\d{4}-\d{2}-\d{2}$/;
const DAY_S = 24 * 3600;

/** The key a record at [ms] of [model] is kept under. */
function dayKey(model, ms) { return `${model} ${new Date(ms).toISOString().slice(0, 10)}`; }

/** `{model, sec}` (the day's first second, epoch seconds) of a day key, or null for any other key. */
function splitDay(key) {
  const at = key.lastIndexOf(' ');
  if (at <= 0 || !DAY_RE.test(key.slice(at + 1))) return null;
  const ms = Date.parse(`${key.slice(at + 1)}T00:00:00Z`);
  return Number.isFinite(ms) ? { model: key.slice(0, at), sec: ms / 1000 } : null;
}

/**
 * Day keys -> the bucket keys lib/pricing.js prices, decided NOW, by the table
 * in force: each day at the era that table gives the day (pricing.bucketKey),
 * as the dashboard keys each record. An era ends at midnight UTC (pricing.js),
 * so a day is in one era; a day an era ends inside is priced as an undated
 * record is, at the cheaper of the two (bucketKey with no timestamp). A key
 * that names no day — a ledger written before keys did — is a bucket key
 * already and is priced as it stands.
 */
function bucketsOf(byDay) {
  const out = plain();
  for (const [k, t] of Object.entries(byDay)) {
    const d = splitDay(k);
    let key = k;
    if (d) {
      key = bucketKey(d.model, d.sec);
      if (bucketKey(d.model, d.sec + DAY_S - 1) !== key) key = bucketKey(d.model, NaN);
    }
    addUnits(out, key, t);
  }
  return out;
}

function zeroUnits() { const t = plain(); for (const u of UNITS) t[u] = 0; return t; }

/** Adds [from]'s units (only finite, not negative) into bucket [key] of [into]. */
function addUnits(into, key, from) {
  if (!isObj(from)) return;
  let t = into[key];
  for (const u of UNITS) {
    const v = from[u];
    if (!count(v) || v === 0) continue;
    if (!t) { t = zeroUnits(); into[key] = t; }
    t[u] += v;
  }
}

/** A file entry as read back, or null when it cannot be one. */
function cleanFile(e, parent) {
  if (!isObj(e) || typeof e.node !== 'string' || !e.node || !Number.isSafeInteger(e.off) || e.off < 0) return null;
  if (e.hw !== null && e.hw !== undefined && !count(e.hw)) return null;
  if (parent && (typeof e.path !== 'string' || !e.path)) return null;
  const recent = Array.isArray(e.recent) ? e.recent.filter((r) => typeof r === 'string').slice(-RECENT) : [];
  // A chain that is not one is none: the entry stands, and another file is read from byte 0 under its floor.
  const fp = typeof e.fp === 'string' && FP_RE.test(e.fp) ? e.fp : null;
  const out = { node: e.node, off: e.off, hw: count(e.hw) ? e.hw : null, recent, fp };
  if (parent) out.path = e.path;
  return out;
}

/** Tokens as read back: only finite, not negative units, in a map with no prototype. */
function cleanTokens(t) {
  const out = plain();
  if (isObj(t)) for (const [k, u] of Object.entries(t)) addUnits(out, k, u);
  return out;
}

/**
 * Whether [ws] is the start of the week after [start]: the only later week a
 * look files into (a record more than AHEAD_MS past its clock is filed as of
 * the look, so none reaches further), and any other is junk.
 */
function laterWeek(ws, start) {
  const at = Number(ws);
  if (!Number.isFinite(at) || String(at) !== ws || !Number.isFinite(start)) return false;
  return at === start + WEEK_MS;
}

/**
 * A conversation as read back: null when any of its file entries is damaged.
 * It is then forgotten WHOLE — its week with its offsets — and read again from
 * byte 0 by timestamp, so each record counts once; keeping the week beside a
 * lost offset would count this week's records twice. [start] is the ledger's
 * week: a later week other than the next one is junk.
 */
function cleanConv(c, start) {
  if (!isObj(c) || !isObj(c.files)) return null;
  const files = plain();
  for (const [name, e] of Object.entries(c.files)) {
    const f = cleanFile(e, name === '.');
    if (!f) return null;
    files[name] = f;
  }
  const later = plain();
  if (isObj(c.later)) {
    for (const [ws, t] of Object.entries(c.later)) {
      const tok = laterWeek(ws, start) ? cleanTokens(t) : null;
      if (tok && Object.keys(tok).length) later[ws] = tok;
    }
  }
  const out = { files, week: cleanTokens(c.week), later };
  if (c.partial === true) out.partial = true;
  return out;
}

/**
 * A ledger as read back from disk, made safe to step: null when it cannot be
 * one (then the week begins at this look). Only real thresholds are kept.
 */
function readLedger(l) {
  if (!isObj(l) || l.v !== 2 || !Number.isFinite(l.start)) return null;
  const said = Array.isArray(l.said) ? THRESHOLDS.filter((t) => l.said.includes(t)) : [];
  const figure = Number.isSafeInteger(l.figure) && l.figure > 0 ? l.figure : null;
  const seq = Number.isSafeInteger(l.seq) && l.seq >= 0 ? l.seq : 0;
  const convs = plain();
  if (isObj(l.convs)) {
    for (const [k, c] of Object.entries(l.convs)) {
      const clean = cleanConv(c, l.start);
      if (clean) convs[k] = clean;
    }
  }
  return { v: 2, start: l.start, figure, said, seq, convs };
}

/** What the ledger holds for conversation [key] (files and week), or null. */
function convOf(ledger, key) {
  const l = readLedger(ledger);
  return l && typeof key === 'string' && l.convs[key] ? l.convs[key] : null;
}

/** The ledger's look count: what a look read against, so it steps that ledger and no other. */
function ledgerSeq(ledger) {
  const l = readLedger(ledger);
  return l ? `${l.start}:${l.seq}` : null;
}

/**
 * The week a look at [now] files its records against: the ledger's, moved on
 * whole weeks when one has ended (on its cadence, however long the gap), or a
 * new one beginning now. A clock that went back does not move it.
 */
function weekOf(ledger, now) {
  const l = readLedger(ledger);
  if (!l) return now;
  if (now - l.start < WEEK_MS) return l.start;
  return l.start + Math.floor((now - l.start) / WEEK_MS) * WEEK_MS;
}

// ------------------------------------------------------------------ the reader

/** A record's moment in ms, or null. */
function recordMs(d) {
  if (!d || typeof d.timestamp !== 'string') return null;
  const t = Date.parse(d.timestamp);
  return Number.isFinite(t) ? t : null;
}

/**
 * The chain one record on (fix round 5): H(the chain so far, H(the record)), of
 * the record as a read hands it on (parsed: request records are stepped over
 * and never chained). An entry's `fp` is the chain over every record before its
 * `off`, from FP0 at byte 0, or null when that is not known: an entry of a
 * ledger written before the chain, whose reads go on from a place they have no
 * chain for. A null `fp` matches nothing.
 */
const chainOf = (fp, d) => crypto.createHash('sha256').update(fp)
  .update(crypto.createHash('sha256').update(JSON.stringify(d)).digest('hex')).digest('hex').slice(0, 32);

/** The chain an entry carries: its own, FP0 at byte 0, or null (unknown, or not one). */
const chainIn = (e) => (typeof e.fp === 'string' && FP_RE.test(e.fp) ? e.fp : (e.off === 0 ? FP0 : null));

/**
 * The chain over the records in [from, to) of [file], on from [fp] (null stays
 * null), stepped as a read steps (STEP at a time, a line longer than a step
 * widened until it ends, [pause] between steps). Returns `{fp, at, bytes, error}`:
 * the chain to `at` (the end of the last whole line reached), the bytes read,
 * and the error that stopped it (or null): `at` and `fp` are then those of the
 * last step read through.
 */
async function chainOver(file, from, to, fp, pause) {
  let chain = fp;
  const onLine = (d) => { if (chain !== null) chain = chainOf(chain, d); };
  const clock = { firstTs: 1, lastTs: 1, settle: false };
  let off = from;
  let bytes = 0;
  while (off < to) {
    const mark = chain;
    let end = Math.min(to, off + STEP);
    let at;
    try {
      at = await walkLinesAsync(file, off, end, onLine, clock);
      while (at === off && end < to) {
        end = Math.min(to, off + (end - off) * 2);
        at = await walkLinesAsync(file, off, end, onLine, clock);
      }
    } catch (err) {
      return { fp: mark, at: off, bytes, error: err };
    }
    bytes += end - off;
    if (at <= off) break;
    off = at;
    if (end === to) break;   // reached [to]: what is left before it is half a line
    await pause();
  }
  return { fp: chain, at: off, bytes, error: null };
}

/**
 * Whether [file] (the file [node] names, another one than the entry [prev]'s
 * now) holds the same records as that entry up to its `off`: one re-read of its
 * bytes [0, off), whose chain is the entry's and whose last whole line ends at
 * `off`. Read only for a file that is another one now (a restore from .gz, a
 * copy, a move), never at a look that reads on. An entry without a chain, at
 * byte 0, or past the file's end is no match, read nothing. Returns `{copy,
 * bytes}`.
 */
async function sameChain(prev, file, node, pause) {
  const fp = typeof prev.fp === 'string' && FP_RE.test(prev.fp) ? prev.fp : null;
  if (!fp || !(prev.off > 0)) return { copy: false, bytes: 0 };
  try {
    const st = await fs.promises.stat(file);
    if (`${st.dev}:${st.ino}` !== node || st.size < prev.off) return { copy: false, bytes: 0 };
  } catch {
    return { copy: false, bytes: 0 };
  }
  const r = await chainOver(file, 0, prev.off, FP0, pause);
  return { copy: !r.error && r.at === prev.off && r.fp === fp, bytes: r.bytes };
}

/**
 * Reads one transcript file on from its entry [prev] (or from byte 0 when it
 * is new, another file, or shrank), filing this week's records into `week`
 * and the next week's into `later` under the ms that week begins.
 *
 * Returns `{entry, bytes, checked, week, later, error}`: where it got to, what
 * it read from its place (or from byte 0), what it re-read of another file to
 * tell a copy (sameChain), the tokens it filed, and the error that stopped it
 * (or null). A read that fails stops there: the steps it read through count
 * and its entry moves to their end; nothing of the step that failed is filed.
 * One that cannot keep a place answers `entry: null` and files nothing, and its
 * old entry stays: a file it could not open, or one read again from byte 0
 * (whose floor holds only for the look that reads it through).
 *
 * [now] is the look's clock: a record stamped more than AHEAD_MS past it is
 * filed as of [now], and `hw` is never set past it.
 *
 * The entry's `fp` is the chain over every record before its `off` (chainOf),
 * carried by the reads themselves: a look that reads on reads nothing more for
 * it. Another file whose bytes up to the entry's `off` give that chain (one
 * re-read, sameChain: a restore, a copy, a move) is read on from that `off` as
 * the same file under its new name: nothing before it is counted again. Any
 * other is read from byte 0 under its floor, which starts its chain again.
 *
 * A file untouched since before the week began (not the entry's file) holds
 * only history: it is read for its chain alone and nothing of it is filed, so
 * an `off` never passes what its `fp` covers (fix round 5).
 */
async function readFile(prev, file, st, { weekStart, now, pause, parentPath }) {
  const node = `${st.dev}:${st.ino}`;
  const same = !!prev && prev.node === node && st.size >= prev.off
    && (parentPath === undefined || prev.path === parentPath);
  const check = !same && prev ? await sameChain(prev, file, node, pause) : { copy: false, bytes: 0 };
  const { copy } = check;
  const checked = check.bytes;
  const upToNow = (t) => (count(t) ? Math.min(t, now) : null);
  // On a restart, what the file holds up to the newest record already seen is
  // not new, nor are the calls counted last (`recent`: one stamped past that
  // look's clock is past its floor too).
  const floor = !same && !copy && prev ? upToNow(prev.hw) : null;
  const known = prev && Array.isArray(prev.recent) ? prev.recent.slice() : [];
  const e = same || copy ? { ...prev, node, hw: upToNow(prev.hw), recent: known }
    : { node, off: 0, hw: floor, recent: known };
  e.fp = chainIn(e);
  if (parentPath !== undefined) e.path = parentPath;
  const week = plain();
  const later = plain();
  let fp = e.fp;        // the chain over the records before e.off (null: not known, and it stays so)
  const answer = (bytes, error = null) => {
    e.fp = fp;
    return { entry: e, bytes, checked, week, later, error };
  };
  const none = (bytes, error) => ({ entry: null, bytes, checked, week: plain(), later: plain(), error });
  const cold = !same && st.mtimeMs < weekStart;
  if (cold) e.hw = upToNow(Math.max(e.hw || 0, Math.floor(st.mtimeMs)));
  if (st.size <= e.off) return answer(0);
  // walkLinesAsync takes a file it cannot open for one with nothing more in it: opened here first, so it is said.
  try { await (await fs.promises.open(file, 'r')).close(); } catch (err) { return none(0, err); }
  if (cold) {
    // Untouched since before the week began: all of it is history, read for
    // its chain alone (nothing filed), so `off` never passes what `fp` covers.
    const r = await chainOver(file, e.off, st.size, fp, pause);
    if (r.error && !copy) return none(r.bytes, r.error);
    e.off = r.at;
    fp = r.fp;
    return answer(r.bytes, r.error);
  }
  const seen = new Set(e.recent);
  const order = e.recent.slice();
  let clockMs = e.hw;   // a record with no timestamp is filed at the last one before it
  let newest = e.hw;
  let filed = [];       // this step's records: filed once the step has read through
  // The week a record falls in, judged by the record: the look's clock was taken
  // before this read, so a record written since may be past the week's end.
  const weekFor = (at) => {
    const k = Math.floor((at - weekStart) / WEEK_MS);
    if (k === 0) return week;
    const ws = String(weekStart + k * WEEK_MS);
    return later[ws] || (later[ws] = plain());
  };
  const onLine = (d) => {
    if (fp !== null) fp = chainOf(fp, d);
    const ts = recordMs(d);
    if (ts !== null) { clockMs = ts; if (newest === null || ts > newest) newest = ts; }
    if (!d || d.type !== 'assistant') return;
    const id = d.requestId || (d.uuid ? `u:${d.uuid}` : null);
    const repeat = id !== null && seen.has(id);
    // The same dedupe as the dashboard's token totals: once per requestId.
    const tok = usageOnce(d, seen);
    if (!tok || repeat) return;
    if (id !== null) order.push(id);
    let at = ts !== null ? ts : clockMs;
    if (at === null) return;
    if (at > now + AHEAD_MS) at = now;                  // a clock that jumped: as of the look
    if (at < weekStart) return;                         // history
    if (floor !== null && at <= floor) return;          // seen before this file started again
    const n = (v) => (count(v) ? v : 0);
    const split = creationSplit(d, n(tok.cacheCreation));
    const model = d.message && typeof d.message.model === 'string' && d.message.model ? d.message.model : 'unknown';
    filed.push([at, dayKey(ofPrompt(model, n(tok.input) + n(tok.cacheRead) + n(tok.cacheCreation)), at), {
      input: n(tok.input),
      output: n(tok.output),
      cacheRead: n(tok.cacheRead),
      cacheCreation5m: n(split.c5m),
      cacheCreation1h: n(split.c1h),
      cacheCreationUnsplit: n(split.unsplit),
    }]);
  };
  // Request records are stepped over by their bytes and never read back (`settle`).
  const clock = { firstTs: 1, lastTs: 1, settle: false };
  let bytes = 0;
  while (e.off < st.size) {
    const from = e.off;
    const mark = { newest, ids: order.length, fp };
    filed = [];
    let to = Math.min(st.size, from + STEP);
    let at;
    try {
      at = await walkLinesAsync(file, from, to, onLine, clock);
      while (at === from && to < st.size) {
        // A line longer than a step: widen until it ends.
        to = Math.min(st.size, from + (to - from) * 2);
        at = await walkLinesAsync(file, from, to, onLine, clock);
      }
    } catch (err) {
      // A read that failed (a bad sector): nothing of this step is filed or remembered.
      for (const id of order.splice(mark.ids)) seen.delete(id);
      fp = mark.fp;   // the chain goes back with the place: records of the failed step were handed on
      if (!same && !copy) return none(bytes, err);
      e.hw = upToNow(mark.newest);
      e.recent = order.slice(-RECENT);
      return answer(bytes, err);
    }
    for (const [t, k, u] of filed) addUnits(weekFor(t), k, u);
    bytes += to - from;
    if (at <= from) break;   // only half a line: it waits for its end
    e.off = at;
    if (e.off < st.size) await pause();
  }
  e.hw = upToNow(newest);
  e.recent = order.slice(-RECENT);
  return answer(bytes);
}

/** A file or folder that is not there: no error, only absence. */
const gone = (e) => !!e && (e.code === 'ENOENT' || e.code === 'ENOTDIR');

/**
 * One look's read of conversation [key]: its transcript [file] and its agents'
 * (`<dir of file>/<key>/subagents`), each from where [conv] (the ledger's
 * entry, or null) left it, filed against [weekStart] by the look's clock [now]
 * (checkBudget's; without one, the host's, never past the week's last ms).
 * Never throws for a file that is gone or unreadable.
 *
 * Returns `{key, weekStart, files, week, later, bytes, checked}`: `files` the
 * entries after this read, or null when nothing of the conversation may change
 * at this look (its transcript not found, or not a file). `week` is this look's
 * tokens of the week from weekStart, `later` those of the next week, `bytes`
 * what was read from the files' places, `checked` what was re-read of files
 * that are other ones now, to tell a copy (readFile). `skipped` (the first
 * error's code) is there when an error other than absence held part of it
 * back — the agents' listing, a stat, an open, a read:
 * that part keeps its entry as it was (every agent's, when the listing failed),
 * the rest is read and counted, and budgetStep marks the conversation partial.
 * One that does not pass holds that part back at every look, and the daemon
 * says so; nothing already counted is read again meanwhile.
 *
 * ⚠ AN ENTRY STAYS when this look did not see its file (not listed, or gone
 * before its stat): its `off` and its `hw` floor are what keep a copy of it
 * that comes back (a restore from .gz is a new file, its times given back) from
 * being counted again. It is let go when nothing it held is this week's (its
 * newest record is before weekStart, or it never held a stamped record): a
 * re-read of it from byte 0 counts nothing of before the week, so there is
 * nothing left for it to guard. A listing that failed lets nothing go.
 */
async function readConversation(conv, { key, file, weekStart, now }, { pause = nextTurn } = {}) {
  const out = { key, weekStart, files: null, week: plain(), later: plain(), bytes: 0, checked: 0 };
  if (typeof key !== 'string' || !key || typeof file !== 'string' || !file) return out;
  const lookNow = Number.isFinite(now) ? now
    : Math.min(Date.now(), Number.isFinite(weekStart) ? weekStart + WEEK_MS - 1 : Infinity);
  let skipped = null;
  const fail = (err) => { if (!skipped) skipped = (err && typeof err.code === 'string' && err.code) || 'error'; };
  let st = null;
  try { st = await fs.promises.stat(file); } catch (err) { if (gone(err)) return out; fail(err); }
  if (st && !st.isFile()) return out;
  const prev = conv && isObj(conv.files) ? conv.files : plain();
  const files = plain();
  for (const [name, e] of Object.entries(prev)) files[name] = e;
  // Listed BEFORE the transcript is read: a listing that fails holds back the agents alone.
  // Off the loop, as the reads are: a slow disk holds the look, never the daemon.
  let listed = null;
  try {
    listed = await listAgentFilesAsync(path.join(path.dirname(file), key, 'subagents'), { strict: true });
  } catch (err) { fail(err); }
  const week = plain();
  const later = plain();
  let bytes = 0;
  let checked = 0;
  /** One file's read, kept: an entry it could not move keeps the one it had. */
  const keep = (name, r) => {
    bytes += r.bytes;
    checked += r.checked;
    if (r.error && !gone(r.error)) fail(r.error);
    if (!r.entry) return;
    files[name] = r.entry;
    addTokens(week, r.week);
    for (const [ws, t] of Object.entries(r.later)) addTokens(later[ws] || (later[ws] = plain()), t);
  };
  const opts = { weekStart, now: lookNow, pause };
  if (st) keep('.', await readFile(prev['.'], file, st, { ...opts, parentPath: file }));
  if (listed) {
    // The parent moved: its agents are other files too, each read again by its own floor.
    const moved = !!prev['.'] && prev['.'].path !== file;
    const seen = new Set();
    for (const f of listed) {
      const name = f.workflow ? `${f.workflow}/${path.basename(f.file)}` : path.basename(f.file);
      let ast;
      try {
        ast = await fs.promises.stat(f.file);
      } catch (err) {
        if (gone(err)) continue;   // gone since the listing: as if not listed
        fail(err);
        seen.add(name);            // held back: its entry stays as it was
        continue;
      }
      if (!ast.isFile()) continue;
      seen.add(name);
      const had = prev[name] && !moved ? prev[name] : (prev[name] ? { ...prev[name], node: '' } : null);
      const cold = ast.mtimeMs < weekStart - WARM_MS;
      if (cold && (!had || (had.node === `${ast.dev}:${ast.ino}` && had.off >= ast.size))) {
        delete files[name];   // history only, and read to its end: let go
        continue;
      }
      keep(name, await readFile(had, f.file, ast, opts));
    }
    for (const [name, e] of Object.entries(files)) {
      if (name !== '.' && !seen.has(name) && (!count(e.hw) || e.hw < weekStart)) delete files[name];
    }
  }
  out.files = files;
  out.week = week;
  out.later = later;
  out.bytes = bytes;
  out.checked = checked;
  if (skipped) out.skipped = skipped;
  return out;
}

// -------------------------------------------------------------------- the look

/**
 * This week's spend in whole cents: every conversation's tokens, each day keyed
 * by the era the table gives it now (bucketsOf), priced at once with [price].
 * `unpriced` when the table could not price some of them (a model it does not
 * know: those cost $0 in the figure, and the dashboard says so). [price] answers
 * dollars, or lib/pricing.js's `{usd, unpricedTokens}`.
 */
function weekCost(l, price) {
  const all = plain();
  for (const c of Object.values(l.convs)) for (const [k, t] of Object.entries(c.week)) addUnits(all, k, t);
  let got = 0;
  try { got = price(bucketsOf(all)); } catch { got = 0; }
  const usd = isObj(got) ? got.usd : got;
  return {
    cents: typeof usd === 'number' && Number.isFinite(usd) && usd > 0 ? Math.round(usd * 100) : 0,
    unpriced: isObj(got) && count(got.unpricedTokens) && got.unpricedTokens > 0,
  };
}

/** Folds the tokens [from] into [into]. */
function addTokens(into, from) { for (const [k, t] of Object.entries(from)) addUnits(into, k, t); }

/** Whether a conversation holds tokens of this week or a later one. */
const spends = (c) => Object.keys(c.week).length > 0 || Object.keys(c.later).length > 0;

/**
 * One look: the ledger carried forward, the week's spend, its share of the
 * budget, and the thresholds crossed for the first time this week under the
 * figure in force.
 *
 * `reads` are readConversation's answers for the conversations this look saw
 * (`{key}` alone is one present but not read); `null` is no look at all: the
 * week as it stands now, for the dashboard, with nothing updated or said. A
 * read filed against another week than the ledger's adds nothing (it is read
 * again at the next look); a conversation read twice in one look counts once.
 *
 * A new week starts WEEK_MS after the last one began (on that cadence, however
 * long the gap); each conversation this look still sees keeps its offsets and
 * starts with what was filed ahead for that week (`later`: records past the
 * old week's end), and one it no longer sees is let go unless it holds tokens
 * of this week or a later one, marked `partial` or not (below). What was filed
 * for a week now past is history.
 *
 * A read's tokens are taken only with the offsets they were read to: a read
 * with no `files` (nothing of the conversation may change at this look) adds
 * nothing, and the conversation keeps what it had. A read with `skipped` (part
 * of it held back by an error) marks the conversation `partial` until a read of
 * it holds nothing back, through a restart and the week's turn (fix round 4: a
 * turn that began the week unmarked cleared the mark of a conversation the look
 * did not read, its problem untold): a conversation the look lists but does not
 * read, or reads against another week, keeps its mark. At the turn, one the
 * look no longer lists (its member removed, its folder gone: no look reads it
 * again) and one whose transcript the look finds gone (no `files`, nothing
 * skipped: nothing of it can be read, nor held back) leave the mark with the
 * week it was made in (fix round 5: an unlisted one held it for good); the
 * unlisted one is kept only for tokens of the week that begins or a later one.
 * A view (no look) lists nothing and lets nothing go. `incomplete` is true
 * while any conversation of the ledger is partial.
 *
 * ⚠ THE FIGURE IN FORCE. `said` is judged against the figure it was said of.
 * When the weekly figure is another one, every threshold the spend (as it stood
 * before this look's reads) has not crossed under the NEW figure is armed again;
 * one it has crossed stays as it was. So a raise after the 100% alert is said
 * again at the new 100%, and a cut past thresholds not yet said says them at
 * this look — the daemon says one line and one push a look, with the highest.
 *
 * `spentUsd` is in whole cents; `percent` is whole percent ROUNDED DOWN, and a
 * threshold is crossed only when the cents reach it: 49.9% is not 50%.
 * `unpriced` is true when some of the week's tokens have no price (weekCost);
 * `incomplete` when some conversation is partial (above).
 * `price` (bucket -> units => dollars, or lib/pricing.js's `{usd,
 * unpricedTokens}`) is the table in force; lib/pricing.js's unless a test gives
 * another.
 */
function budgetStep(ledger, reads, { now, weeklyUsd, price = priceTokens }) {
  const looked = Array.isArray(reads);
  const list = looked ? reads.filter((r) => r && typeof r.key === 'string' && r.key) : [];
  let l = readLedger(ledger);
  let turned = false;
  if (!l) {
    l = emptyLedger(now);
  } else if (now - l.start >= WEEK_MS) {
    turned = true;
    const next = emptyLedger(weekOf(l, now));
    next.figure = l.figure;
    next.seq = l.seq;
    const present = new Set(list.map((r) => r.key));
    for (const [k, c] of Object.entries(l.convs)) {
      const week = c.later[next.start] || plain();
      const later = plain();
      for (const [ws, t] of Object.entries(c.later)) if (Number(ws) > next.start) later[ws] = t;
      const carried = { files: c.files, week, later };
      // A view (no look) lists nothing: it lets nothing go.
      const listed = !looked || present.has(k);
      // While the look lists it, the mark goes only with a read that holds nothing back (below): a look that did
      // not read it cannot tell its problem passed. One no longer listed (its member removed, its folder gone) is
      // read by no look again: its mark stays with the week it was made in (fix round 5: it held `incomplete` for good).
      if (c.partial && listed) carried.partial = true;
      if (!listed && !spends(carried)) continue;
      next.convs[k] = carried;
    }
    l = next;
  }
  const weeklyCents = weeklyProblem(weeklyUsd) ? 0 : Math.round(weeklyUsd * 100);
  if (looked) {
    if (weeklyCents && l.figure !== weeklyCents) {
      const before = weekCost(l, price).cents;
      l.said = l.said.filter((t) => before * 100 >= t * weeklyCents);
      l.figure = weeklyCents;
    }
    const done = new Set();
    for (const r of list) {
      if (done.has(r.key) || r.weekStart !== l.start) continue;
      done.add(r.key);
      const read = isObj(r.files) ? cleanConv({ files: r.files, week: r.week, later: r.later }, l.start) : null;
      if (!read) {
        // Found gone at the week's turn: nothing of it can be read, nor held back, in the week that begins.
        if (turned && r.files === null && !r.skipped && l.convs[r.key]) delete l.convs[r.key].partial;
        continue;
      }
      const c = l.convs[r.key] || (l.convs[r.key] = { files: plain(), week: plain(), later: plain() });
      c.files = read.files;
      if (r.skipped) c.partial = true; else delete c.partial;
      addTokens(c.week, read.week);
      for (const [ws, t] of Object.entries(read.later)) addTokens(c.later[ws] || (c.later[ws] = plain()), t);
    }
    l.seq += 1;
  }
  const { cents, unpriced } = weekCost(l, price);
  const percent = weeklyCents ? Math.floor((cents * 100) / weeklyCents) : null;
  const crossed = [];
  if (looked && weeklyCents) {
    for (const t of THRESHOLDS) {
      if (cents * 100 >= t * weeklyCents && !l.said.includes(t)) { l.said.push(t); crossed.push(t); }
    }
    l.said.sort((a, b) => a - b);
  }
  const incomplete = Object.values(l.convs).some((c) => c.partial === true);
  return { ledger: l, spentUsd: cents / 100, percent, crossed, weekStart: l.start, unpriced, incomplete };
}

/**
 * Nothing of this week or a later one in it, nothing in its files read since
 * the week began (or ever stamped), and nothing of it held back.
 */
function endedBefore(c, start) {
  if (!isObj(c) || c.partial === true) return !isObj(c);
  if ((isObj(c.week) && Object.keys(c.week).length) || (isObj(c.later) && Object.keys(c.later).length)) return false;
  return Object.values(isObj(c.files) ? c.files : {}).every((e) => isObj(e) && (!count(e.hw) || e.hw < start));
}

/**
 * The text this process last wrote to each ledger file (P10b, 2026-12-09).
 *
 * ⚠ A LOOK THAT COUNTED NOTHING NEW wrote the same ledger again, every minute
 * per budgeted project, and the write and rename could hold the daemon's loop
 * through a disk stall. Only the daemon writes a ledger, so while the file is
 * there it holds the text last written to it, and saveLedger skips writing
 * that text again. Kept here and not in huginn-appd.js: the tests lift
 * saveLedger out of the daemon with this module and none of the daemon's own
 * scope. A failed write leaves the file, and so this memory, as they were.
 */
const ledgerTexts = new Map();
/** Is [text] what this process last wrote to [file]? (The caller checks the file is still there.) */
function ledgerOnDisk(file, text) { return typeof text === 'string' && ledgerTexts.get(file) === text; }
/** [text] is now on disk at [file]. */
function ledgerWritten(file, text) { ledgerTexts.set(file, text); }

/**
 * The ledger as the daemon writes it, never past [maxBytes] (what it reads
 * back: one past that would be refused, and every later look of the project
 * skipped): the conversations that ended before the week began go first (no
 * tokens of this week or after, nothing read in it since it began; one that
 * comes back is read again by timestamp, which counts nothing of before the
 * week). null when it is still too big: the daemon keeps the last one.
 */
function ledgerText(ledger, maxBytes) {
  const text = JSON.stringify(ledger);
  if (Buffer.byteLength(text) <= maxBytes) return text;
  if (!isObj(ledger) || !isObj(ledger.convs)) return null;
  const convs = plain();
  for (const [k, c] of Object.entries(ledger.convs)) if (!endedBefore(c, ledger.start)) convs[k] = c;
  const pruned = JSON.stringify({ ...ledger, convs });
  return Buffer.byteLength(pruned) <= maxBytes ? pruned : null;
}

const usdText = (n) => `$${n.toFixed(2)}`;

/**
 * What the lead is told when a threshold is crossed: the daemon's words, built
 * from the numbers every time (a notice is read back from disk, and a stored
 * sentence would be typed as it stands). [name] arrives disarmed (peerText).
 */
function budgetLine(name, { percent, spentUsd, weeklyUsd } = {}) {
  const project = `Project "${String(name || '').replace(/"/g, "'")}"`;
  const tail = 'Keep messages few and contexts small; the budget is soft and nothing is stopped.';
  if (![percent, spentUsd, weeklyUsd].every((n) => typeof n === 'number' && Number.isFinite(n))) {
    return `${project} has crossed a threshold of its weekly budget (estimated). ${tail}`;
  }
  return `${project} has used ${Math.floor(percent)}% of its weekly budget `
    + `(about ${usdText(spentUsd)} of ${usdText(weeklyUsd)}, estimated). ${tail}`;
}

/** The highest threshold [percent] has reached (the fingerprint's step), or the first. */
function stepOf(percent) {
  let top = THRESHOLDS[0];
  for (const t of THRESHOLDS) if (percent >= t) top = t;
  return top;
}

/**
 * What the push says of the lead, which is only what is true: a digest goes to
 * the lead of an active or paused project; a drafting or proposed one's lead
 * gets the line once the project runs; with no lead, or an archived project,
 * nobody will, so nothing is said of one.
 */
function leadWords(project) {
  if (!project || !project.lead) return '';
  if (project.status === 'active' || project.status === 'paused') return 'The lead hears it in its next digest; nothing is stopped.';
  if (project.status === 'drafting' || project.status === 'proposed') return 'The lead hears it once the project runs; nothing is stopped.';
  return '';
}

/**
 * The owner's alert: no buttons (`options` empty), and nothing in it but the
 * project's name and id and the numbers — no directory, brief or session.
 */
function budgetPush(project, { percent, spentUsd, weeklyUsd, weekStart }) {
  return {
    kind: 'project_budget',
    key: `project:${project.id}:budget`,
    subject: project.id,
    title: `${project.name} — ${percent}% of its weekly budget`,
    text: `About ${usdText(spentUsd)} of ${usdText(weeklyUsd)} this week (estimated). ${leadWords(project) || 'Nothing is stopped.'}`,
    options: [],
    payload: { projectId: project.id, percent, spentUsd, weeklyUsd },
    fingerprint: `${project.id}:budget:${weekStart}:${stepOf(percent)}`,
  };
}

module.exports = {
  WEEK_MS, THRESHOLDS, MIN_WEEKLY_USD, MAX_WEEKLY_USD,
  budgetProblem, cleanBudget, emptyLedger, readLedger, convOf, ledgerSeq, weekOf, readConversation,
  budgetStep, ledgerText, ledgerOnDisk, ledgerWritten, budgetLine, budgetPush, priceUsd,
};
