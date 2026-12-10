'use strict';
// The budget's walk and the live transcript page, read off the loop: the cases the first
// drafts of that move got wrong, held against the synchronous readers they replace.
//
// (1) A page whose offset is not a whole number fails, or answers, exactly as readTranscript
//     does inline, in a small file and in the last MiB of a big one.
// (2) Every live-tail poll inside the last MiB of a big file stays off the reader threads and
//     is the inline page: the drain lookback above a resumed poll (up to 256 KiB below its
//     offset) is read ahead with the page, never sent to a thread for.
// (3) A file that grows or shrinks between the pool's size check and the read is answered as
//     it is after the change: on the loop while that still reads little, on a thread once it
//     does not, the inline reader's page either way.
// (4) walkLinesAsync meets a bad sector partway through a step after the lines before it are
//     handed on, and throws there, as walkLines does: the same lines, the same clock, EIO.
// (5) A small file's history page (`until`, alone or with an offset) is answered with no
//     synchronous read of the file and no reader thread, and is the inline page: the messages
//     delivered below it, page cuts, every limit. One that grows past the inline size between
//     the size check and the read goes to a thread, as every bigger page goes, and so does an
//     `until` that is not a whole number (where readTranscript throws, or answers, as inline).
//
// Synthetic files in a scratch folder; no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `loop-reads-fix-${process.pid}-`));
const CLAUDE = path.join(ROOT, 'claude');   // a scratch Claude dir, never the real one
fs.mkdirSync(CLAUDE);
Object.assign(process.env, { HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE });
after(() => fs.rmSync(ROOT, { recursive: true, force: true }));

const { readTranscript } = require('../lib/transcript');
const { createTranscriptPool, pageOptions, INLINE_MAX_BYTES } = require('../lib/transcript-pool');
const { walkLines, walkLinesAsync } = require('../lib/sessiongraph');
const { genTranscript, textOf, rng } = require('./transcript-pool-checks-gen');

const MiB = 1024 * 1024;
const LOOKBACK = 256 * 1024;
let made = 0;
const fileIn = (name) => path.join(ROOT, `${++made}-${name}`);

function inline(file, opts) {
  try { return { ok: JSON.stringify(readTranscript(file, pageOptions(opts))) }; } catch (e) { return { err: e }; }
}
async function viaPool(p) {
  try { return { ok: JSON.stringify(await p) }; } catch (e) { return { err: e }; }
}
/** '' when the pool's outcome is the inline reader's; else what differs. */
function differs(want, got) {
  if (want.ok !== undefined) {
    if (got.err) return `inline answered, pool failed: ${got.err.status} ${got.err.message}`;
    return want.ok === got.ok ? '' : `page differs (${want.ok.length} vs ${got.ok.length} chars)`;
  }
  if (!got.err) return `inline threw ${want.err.code || want.err.name}, pool answered`;
  const word = String(want.err.code || want.err.name);
  if (got.err.status !== 500 || !got.err.message.includes(word)) return `inline threw ${word}, pool said ${got.err.status} ${got.err.message}`;
  return '';
}
/** [act] runs once, right after the first stat of [file] by its path (sync or fs.promises): the pool's size check. */
function afterSizeCheck(file, act) {
  let fired = false;
  const realStat = fs.statSync;
  const realAsync = fs.promises.stat;
  fs.statSync = function statOnce(p, ...rest) {
    const st = realStat.call(this, p, ...rest);
    if (!fired && p === file) { fired = true; act(); }
    return st;
  };
  fs.promises.stat = async function statOnceAsync(p, ...rest) {
    const st = await realAsync.call(this, p, ...rest);
    if (!fired && p === file) { fired = true; act(); }
    return st;
  };
  return { fired: () => fired, restore: () => { fs.statSync = realStat; fs.promises.stat = realAsync; } };
}

test('(1) a page whose offset is not a whole number fails, or answers, as the inline reader does, in a small file and a big one', async () => {
  const small = fileIn('small.jsonl');
  const { size: s } = genTranscript(small, { blocks: 6, seed: 4, bigEvery: 0, apiBytes: 20_000, resultBytes: 10_000 });
  const big = fileIn('big.jsonl');
  const { size: S } = genTranscript(big, { blocks: 40, seed: 5 });
  assert.ok(s < INLINE_MAX_BYTES && S > 3 * MiB, `${s} / ${S}`);
  const cases = [
    [small, { offset: 0.5 }], [small, { offset: 1.25 }], [small, { offset: Math.floor(s / 2) + 0.5 }],
    [small, { offset: s - 0.5 }], [small, { offset: 1e-7 }], [small, { offset: 0.5, limit: 1 }], [small, { offset: Number.NaN }],
    [big, { offset: S - 1000.5 }], [big, { offset: S - 300_000.5 }], [big, { offset: S - 0.25 }], [big, { offset: S - INLINE_MAX_BYTES + 0.5 }],
  ];
  const pool = createTranscriptPool({ size: 1 });
  const bad = [];
  try {
    for (const [file, o] of cases) {
      const d = differs(inline(file, o), await viaPool(pool.readPage(file, o)));
      if (d) bad.push(`${path.basename(file)} ${JSON.stringify(o)}: ${d}`);
    }
  } finally { await pool.close(); }
  assert.deepEqual(bad, []);
});

test('(2) every live-tail poll inside the last MiB of a big file stays off the reader threads and is the inline page', async () => {
  const big = fileIn('tail.jsonl');
  const { size: S, starts } = genTranscript(big, { blocks: 40, seed: 11 });
  // The same records cut just past 1 MiB: polls there look back past byte 0.
  const edge = fileIn('edge.jsonl');
  fs.copyFileSync(big, edge);
  const cut = starts.find((x) => x > INLINE_MAX_BYTES + 4096);
  fs.truncateSync(edge, cut);
  const polls = [];
  for (const [file, size, all] of [[big, S, starts], [edge, cut, starts.filter((x) => x <= cut)]]) {
    const near = all.filter((x) => size - x <= INLINE_MAX_BYTES);       // record starts: real nextOffsets
    const every = Math.max(1, Math.ceil(near.length / 30));
    const picked = near.filter((_, i) => i % every === 0);
    const fixed = [size, size - 1, size - 1000, size - LOOKBACK, size - LOOKBACK - 1, size - 300_000, size - 600_000, size - INLINE_MAX_BYTES];
    for (const offset of new Set([...fixed, ...picked])) polls.push([file, size, offset]);
  }
  const pool = createTranscriptPool({ size: 1 });
  const bad = [];
  try {
    for (const [file, size, offset] of polls) {
      const o = { offset, limit: 400 };
      const d = differs(inline(file, o), await viaPool(pool.readPage(file, o)));
      if (d) bad.push(`${path.basename(file)} offset ${offset} (${size - offset} from the end): ${d}`);
      if (pool.stats().threads > 0) { bad.push(`${path.basename(file)} offset ${offset} (${size - offset} from the end): sent to a thread`); break; }
    }
  } finally { await pool.close(); }
  assert.ok(polls.length > 20, `${polls.length} polls`);
  assert.deepEqual(bad, []);
});

test('(3) a file that grows or shrinks between the size check and the read is answered as it is after: on the loop while that reads little', async () => {
  const r = rng(21);
  const grow = (file, bytes) => () => {
    fs.appendFileSync(file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ tool_use_id: 'g', type: 'tool_result', content: textOf(bytes, r) }] } })}\n`);
    fs.appendFileSync(file, `${JSON.stringify({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'after the change' }] } })}\n`);
  };
  const smallOf = (name) => {
    const file = fileIn(name);
    const { size, starts } = genTranscript(file, { blocks: 6, seed: 6, bigEvery: 0, apiBytes: 30_000, resultBytes: 20_000 });
    assert.ok(size < INLINE_MAX_BYTES - 200_000, `starts small: ${size}`);
    return { file, size, starts };
  };
  const bigOf = (name) => {
    const file = fileIn(name);
    const { size, starts } = genTranscript(file, { blocks: 40, seed: 12 });
    return { file, size, starts };
  };
  const cases = [];
  { const f = smallOf('cold-grows.jsonl'); cases.push(['a cold open of a small file that grows a little', f.file, {}, grow(f.file, 50_000), false]); }
  { const f = smallOf('poll-grows.jsonl'); cases.push(['a poll of a small file that grows a little', f.file, { offset: f.size - 2000 }, grow(f.file, 50_000), false]); }
  { const f = bigOf('big-grows.jsonl'); cases.push(['a poll 300 KB from the end of a big file that grows 100 KB', f.file, { offset: f.size - 300_000 }, grow(f.file, 100_000), false]); }
  { const f = bigOf('big-grows-past.jsonl'); cases.push(['a poll 900 KB from the end of a big file that grows past 1 MiB from it', f.file, { offset: f.size - 900_000 }, grow(f.file, 300_000), true]); }
  {
    const f = smallOf('cold-shrinks.jsonl');
    const to = f.starts[Math.floor(f.starts.length / 2)];
    cases.push(['a cold open of a small file cut short', f.file, {}, () => fs.truncateSync(f.file, to), false]);
  }
  {
    const f = bigOf('big-shrinks.jsonl');
    const at = f.size - 500_000;
    const to = f.starts.find((x) => x > at + 100_000);
    cases.push(['a poll 500 KB from the end of a big file cut short above it', f.file, { offset: at }, () => fs.truncateSync(f.file, to), false]);
  }
  const bad = [];
  for (const [label, file, o, act, onThread] of cases) {
    const pool = createTranscriptPool({ size: 1 });
    const hook = afterSizeCheck(file, act);
    let got;
    let threaded;
    try {
      got = await viaPool(pool.readPage(file, o));
      threaded = pool.stats().threads > 0;
    } finally {
      hook.restore();
      await pool.close();
    }
    if (!hook.fired()) { bad.push(`${label}: the change did not happen between the check and the read`); continue; }
    const d = differs(inline(file, o), got);
    if (d) bad.push(`${label}: ${d}`);
    if (threaded !== onThread) bad.push(`${label}: on a thread is ${threaded}, wanted ${onThread}`);
  }
  assert.deepEqual(bad, []);
});

// ------------------------------------------------------------------ the budget's walk
const fdPath = (fd) => { try { return fs.readlinkSync(`/proc/self/fd/${fd}`); } catch { return null; } };
const hasProc = fdPath(0) !== null || fs.existsSync('/proc/self/fd');
const eio = () => Object.assign(new Error('EIO: injected, read'), { code: 'EIO' });

/** Runs [run] with every positioned read of [file] whose span covers byte [sector] failing with EIO: readSync, and read() on a handle. */
async function withBadSector(file, sector, run) {
  const target = fs.realpathSync(file);
  const covers = (fd, len, pos) => typeof pos === 'number' && fdPath(fd) === target && pos <= sector && sector < pos + len;
  const probe = await fs.promises.open(file, 'r');
  const FH = Object.getPrototypeOf(probe);
  await probe.close();
  const realSync = fs.readSync;
  const realRead = FH.read;
  fs.readSync = function readSync(fd, buf, off, len, pos) {
    if (covers(fd, len, pos)) throw eio();
    return realSync.apply(this, arguments);
  };
  FH.read = function read(buf, off, len, pos) {
    if (covers(this.fd, len, pos)) return Promise.reject(eio());
    return realRead.apply(this, arguments);
  };
  try { return await run(); } finally { fs.readSync = realSync; FH.read = realRead; }
}

test('(4) walkLinesAsync meets a bad sector partway through a step after handing on the lines before it, as walkLines does', { skip: !hasProc && 'needs /proc/self/fd' }, async () => {
  const file = fileIn('walk.jsonl');
  const lines = [];
  let ts = Date.UTC(2026, 0, 5, 12);
  const at = () => new Date((ts += 1000)).toISOString();
  const put = (n, body) => { for (let i = 0; i < n; i++) lines.push(JSON.stringify({ type: 'assistant', id: `r${lines.length}`, timestamp: at(), text: body })); };
  const request = () => lines.push(`{"type":"api-request","timestamp":"${at()}","body":"${'q'.repeat(40_000)}"}`);
  put(40, 'a'.repeat(30_000));                  // ~1.2 MB of records
  request();
  put(1, 'b'.repeat(5 * MiB));                   // one line past a chunk
  put(30, 'c'.repeat(20_000));
  request(); request();
  put(1, 'd'.repeat(4 * MiB));
  put(30, 'e'.repeat(20_000));
  request();
  fs.writeFileSync(file, `${lines.join('\n')}\n`);
  const size = fs.statSync(file).size;
  assert.ok(size > 11 * MiB, `${size}`);
  const from = Buffer.byteLength(`${lines.slice(0, 3).join('\n')}\n`);   // a walk that does not start at byte 0
  const clocks = () => [null, { firstTs: 1, lastTs: 1, settle: false }, { firstTs: null, lastTs: null }];
  const walkWith = async (walk, sector, clock) => {
    const seen = [];
    let out;
    let err = null;
    await withBadSector(file, sector, async () => {
      try { out = await walk(file, from, size, (d) => seen.push(d.id || d.type), clock); } catch (e) { err = e; }
    });
    return { seen, out, err: err && (err.code || err.name), clock: clock && { ...clock } };
  };
  const bad = [];
  for (const [where, sector] of [['in its last chunk', size - 1024], ['in its first chunk', from + 1000], ['past its end', size + 10]]) {
    const syncClocks = clocks();
    const asyncClocks = clocks();
    for (const [i, kind] of ['no clock', 'the budget\'s clock', 'a settling clock'].entries()) {
      const want = await walkWith((...a) => walkLines(...a), sector, syncClocks[i]);
      const got = await walkWith(walkLinesAsync, sector, asyncClocks[i]);
      const name = `a sector ${where}, ${kind}`;
      if (JSON.stringify(got) !== JSON.stringify(want)) {
        bad.push(`${name}: walkLines handed on ${want.seen.length} then ${want.err || want.out}; walkLinesAsync ${got.seen.length} then ${got.err || got.out}`
          + `${JSON.stringify(got.clock) === JSON.stringify(want.clock) ? '' : `; clocks ${JSON.stringify(want.clock)} / ${JSON.stringify(got.clock)}`}`);
      }
      if (where === 'in its last chunk' && !(want.err === 'EIO' && want.seen.length > 40)) bad.push(`${name}: the case is not a hand-on-then-fail (${want.seen.length}, ${want.err})`);
    }
  }
  assert.deepEqual(bad, []);
});

// ------------------------------------------------------------------ a small file's history page

/** fn() with the synchronous fs calls on [file] noted, by name: { value, sync }. */
async function syncCallsOn(file, fn) {
  const real = { statSync: fs.statSync, openSync: fs.openSync, readSync: fs.readSync, readFileSync: fs.readFileSync };
  const fds = new Set();
  const sync = [];
  fs.statSync = function statSeen(p, ...rest) { if (p === file) sync.push('statSync'); return real.statSync.call(this, p, ...rest); };
  fs.openSync = function openSeen(p, ...rest) {
    const fd = real.openSync.call(this, p, ...rest);
    if (p === file) { sync.push('openSync'); fds.add(fd); }
    return fd;
  };
  fs.readSync = function readSeen(fd, ...rest) { if (fds.has(fd)) sync.push('readSync'); return real.readSync.call(this, fd, ...rest); };
  fs.readFileSync = function readFileSeen(p, ...rest) { if (p === file) sync.push('readFileSync'); return real.readFileSync.call(this, p, ...rest); };
  try {
    return { value: await fn(), sync: [...new Set(sync)] };
  } finally { Object.assign(fs, real); }
}

test('(5) a small file\'s history page is answered with no synchronous read and no reader thread, and is the inline page', async () => {
  const smallOf = (name, gen) => {
    const file = fileIn(name);
    const { size, starts } = genTranscript(file, gen);
    assert.ok(size < INLINE_MAX_BYTES - 400_000, `${name} starts small: ${size}`);
    // The record after each enqueue: a page that ends there holds the enqueue, and its
    // delivery (a remove or a dequeue two blocks on) is below it.
    const text = fs.readFileSync(file, 'utf8');
    const waits = starts.filter((s, i) => i > 0 && text.slice(starts[i - 1], s).includes('"operation":"enqueue"'));
    return { file, size, starts, waits };
  };
  const files = [
    smallOf('history.jsonl', { blocks: 16, seed: 31, bigEvery: 0, apiBytes: 9000, resultBytes: 14_000 }),
    smallOf('history-crlf.jsonl', { blocks: 11, seed: 32, bigEvery: 0, apiBytes: 7000, resultBytes: 30_000, crlf: true, partialTail: true }),
  ];
  const cases = [];
  for (const f of files) {
    assert.ok(f.waits.length >= 2, `${path.basename(f.file)}: pages with a message delivered below`);
    const every = Math.max(1, Math.ceil(f.starts.length / 24));
    const untils = new Set([...f.waits, ...f.waits.map((s) => s + 9), ...f.starts.filter((_, i) => i % every === 0),
      0, 1, f.size, f.size - 1, f.size + 10, -5, Math.floor(f.size / 2)]);
    for (const until of untils) for (const limit of [undefined, 20, 6, 1]) cases.push([f.file, limit == null ? { until } : { until, limit }]);
    const mid = f.starts[Math.floor(f.starts.length / 2)];
    for (const o of [{ offset: f.starts[3], until: mid }, { offset: f.starts[3], until: mid + 7 }, { offset: mid, until: f.size },
      { offset: mid, until: mid + 50_000, limit: 5 }, { offset: -1, until: mid }, { offset: f.size + 1, until: f.waits[0] }]) cases.push([f.file, o]);
  }
  const pool = createTranscriptPool({ size: 1 });
  const bad = [];
  try {
    for (const [file, o] of cases) {
      const what = `${path.basename(file)} ${JSON.stringify(o)}`;
      const want = inline(file, o);
      const { value: got, sync } = await syncCallsOn(file, () => viaPool(pool.readPage(file, o)));
      const d = differs(want, got);
      if (d) bad.push(`${what}: ${d}`);
      if (sync.length) bad.push(`${what}: read on the loop (${sync.join(', ')})`);
      if (pool.stats().threads > 0) { bad.push(`${what}: sent to a thread`); break; }
      if (bad.length > 12) break;
    }
    // An `until` that is not a whole number goes where it went before (a reader thread runs the
    // same readTranscript), so it fails, or answers, exactly as the inline reader does.
    const f0 = files[0];
    for (const until of [f0.waits[0] + 0.5, 12345.5, f0.size - 0.25, NaN, Infinity, '9000']) {
      const o = { until, limit: 20 };
      const d = differs(inline(f0.file, o), await viaPool(pool.readPage(f0.file, o)));
      if (d) bad.push(`${path.basename(f0.file)} until ${typeof until === 'string' ? `'${until}'` : until}: ${d}`);
    }
  } finally { await pool.close(); }
  assert.ok(cases.length > 150, `${cases.length} pages`);
  assert.deepEqual(bad, []);

  // The file changes between the size check and the read: the page of the file as it is after,
  // off the threads while that still reads little, on one once it does not.
  const r = rng(33);
  const grow = (file, bytes) => () => {
    fs.appendFileSync(file, `${JSON.stringify({ type: 'queue-operation', operation: 'dequeue', timestamp: '2026-11-21T10:00:00.000Z' })}\n`);
    fs.appendFileSync(file, `${JSON.stringify({ type: 'user', message: { role: 'user', content: [{ tool_use_id: 'g', type: 'tool_result', content: textOf(bytes, r) }] } })}\n`);
  };
  const changes = [];
  { const f = smallOf('history-grows.jsonl', { blocks: 12, seed: 34, bigEvery: 0, apiBytes: 9000, resultBytes: 14_000 }); changes.push(['grows a little', f.file, { until: f.waits[1] }, grow(f.file, 60_000), false]); }
  { const f = smallOf('history-grows-past.jsonl', { blocks: 12, seed: 35, bigEvery: 0, apiBytes: 9000, resultBytes: 14_000 }); changes.push(['grows past the inline size', f.file, { until: f.waits[1], limit: 30 }, grow(f.file, INLINE_MAX_BYTES), true]); }
  { const f = smallOf('history-shrinks.jsonl', { blocks: 12, seed: 36, bigEvery: 0, apiBytes: 9000, resultBytes: 14_000 }); changes.push(['is cut short below the page', f.file, { until: f.waits[1] }, () => fs.truncateSync(f.file, f.waits[0]), false]); }
  for (const [label, file, o, act, onThread] of changes) {
    const p = createTranscriptPool({ size: 1 });
    const hook = afterSizeCheck(file, act);
    let got;
    let threaded;
    try {
      got = await viaPool(p.readPage(file, o));
      threaded = p.stats().threads > 0;
    } finally {
      hook.restore();
      await p.close();
    }
    if (!hook.fired()) { bad.push(`a history page of a small file that ${label}: the change did not happen between the check and the read`); continue; }
    const d = differs(inline(file, o), got);
    if (d) bad.push(`a history page of a small file that ${label}: ${d}`);
    if (threaded !== onThread) bad.push(`a history page of a small file that ${label}: on a thread is ${threaded}, wanted ${onThread}`);
  }
  assert.deepEqual(bad, []);
});

// ------------------------------------------------------------------ from the poll's place; the agents off the loop
// (6) A resumed live-tail poll reads what the synchronous reader read: from its place (and the byte above it), and
//     the drain lookback above it only when its page asks for that (drainAbove), in a small file as in a big one. An
//     idle poll at the end reads a few bytes, not the whole small file. Every page is the inline reader's.
// (7) A budget look of a member with an agents folder lists that folder off the loop: on a slowed disk it makes no
//     synchronous call and holds the loop under the margin, and its figures are a look's on a quick disk. The listing
//     off the loop is the synchronous one, entry for entry and in order, and fails (strict) or reads as none exactly
//     where that one does.

/** [fn]'s value, and the bytes read through the handles fs.promises.open gave for [file]. */
async function bytesReadOf(file, fn) {
  const probe = await fs.promises.open(file, 'r');
  const FH = Object.getPrototypeOf(probe);
  await probe.close();
  const realOpen = fs.promises.open;
  const realRead = FH.read;
  const mine = new WeakSet();
  let bytes = 0;
  fs.promises.open = async function open(p, ...rest) {
    const fh = await realOpen.call(this, p, ...rest);
    if (String(p) === file) mine.add(fh);
    return fh;
  };
  FH.read = async function read(...args) {
    const r = await realRead.apply(this, args);
    if (mine.has(this)) bytes += r.bytesRead;
    return r;
  };
  try { return { value: await fn(), bytes }; } finally { fs.promises.open = realOpen; FH.read = realRead; }
}

test('(6) a resumed live-tail poll reads from its place, in a small file as in a big one: an idle one at the end reads a few bytes', async () => {
  const small = fileIn('poll-small.jsonl');
  const gs = genTranscript(small, { blocks: 16, seed: 61, bigEvery: 0, resultBytes: 9000, apiBytes: 9000 });
  const big = fileIn('poll-big.jsonl');
  const gb = genTranscript(big, { blocks: 40, seed: 62 });
  assert.ok(gs.size > LOOKBACK + 65_536 && gs.size <= INLINE_MAX_BYTES, `the small file: ${gs.size} bytes`);
  assert.ok(gb.size > INLINE_MAX_BYTES, `the big file: ${gb.size} bytes`);
  const polls = [];
  for (const [file, size, starts] of [[small, gs.size, gs.starts], [big, gb.size, gb.starts]]) {
    // The end (an idle poll) and every record start within the inline size of it: real nextOffsets.
    for (const offset of new Set([size, ...starts.filter((s) => size - s <= INLINE_MAX_BYTES)])) polls.push([file, size, offset]);
  }
  const pool = createTranscriptPool({ size: 1 });
  const bad = [];
  let fromPlace = 0;
  let lookedBack = 0;
  try {
    for (const [file, size, offset] of polls) {
      const what = `${path.basename(file)} offset ${offset} (${size - offset} from the end)`;
      const o = { offset, limit: 400 };
      const want = inline(file, o);
      const { value: got, bytes } = await bytesReadOf(file, () => viaPool(pool.readPage(file, o)));
      const d = differs(want, got);
      if (d) bad.push(`${what}: ${d}`);
      if (pool.stats().threads > 0) { bad.push(`${what}: sent to a thread`); break; }
      const page = size - Math.max(0, offset - 1);   // from the byte above its place to the end
      if (offset === size && bytes > 4096) bad.push(`${what}: an idle poll read ${bytes} bytes`);
      if (bytes > page + LOOKBACK) bad.push(`${what}: read ${bytes} bytes, past its page and the drain lookback (${page + LOOKBACK})`);
      if (bytes > page) lookedBack += 1; else fromPlace += 1;
      if (bad.length > 12) break;
    }
  } finally { await pool.close(); }
  assert.ok(polls.length > 40, `${polls.length} polls`);
  assert.deepEqual(bad, []);
  // Both kinds were met: polls that read only from their place, and polls whose page asked for the drain above it.
  assert.ok(fromPlace > 0 && lookedBack > 0, `${fromPlace} polls read from their place, ${lookedBack} looked back`);
});

/**
 * [fn] on a slow disk under [root]: a synchronous fs call on a path there (or on a descriptor opened there) holds the
 * loop [ms] and is logged; an fs.promises call there waits [ms] on a timer first. [fn]'s value, the synchronous
 * calls, and the longest gap a 10 ms ticker saw.
 */
async function onSlowDisk(root, ms, fn) {
  const under = (p) => { const s = String(p); return s === root || s.startsWith(root + path.sep); };
  const hold = new Int32Array(new SharedArrayBuffer(4));
  const sync = [];
  const fds = new Set();
  const realSync = {};
  for (const name of ['readdirSync', 'statSync', 'lstatSync', 'openSync', 'readFileSync', 'existsSync', 'opendirSync', 'accessSync']) {
    realSync[name] = fs[name];
    fs[name] = function slowSync(p, ...rest) {
      if (!under(p)) return realSync[name].call(this, p, ...rest);
      sync.push(`${name} ${path.basename(String(p))}`);
      Atomics.wait(hold, 0, 0, ms);
      const r = realSync[name].call(this, p, ...rest);
      if (name === 'openSync') fds.add(r);
      return r;
    };
  }
  for (const name of ['readSync', 'fstatSync', 'closeSync']) {
    realSync[name] = fs[name];
    fs[name] = function slowFd(fd, ...rest) {
      if (fds.has(fd)) {
        if (name === 'closeSync') fds.delete(fd);
        else { sync.push(name); Atomics.wait(hold, 0, 0, ms); }
      }
      return realSync[name].call(this, fd, ...rest);
    };
  }
  const realAsync = {};
  for (const name of ['readdir', 'stat', 'lstat', 'open', 'readFile', 'opendir']) {
    realAsync[name] = fs.promises[name];
    fs.promises[name] = async function slowAsync(p, ...rest) {
      if (under(p)) await new Promise((ok) => setTimeout(ok, ms));
      return realAsync[name].call(this, p, ...rest);
    };
  }
  let last = Date.now();
  let gap = 0;
  const tick = setInterval(() => { const t = Date.now(); gap = Math.max(gap, t - last); last = t; }, 10);
  try {
    const value = await fn();
    gap = Math.max(gap, Date.now() - last);
    return { value, sync, gap };
  } finally {
    clearInterval(tick);
    Object.assign(fs, realSync);
    Object.assign(fs.promises, realAsync);
  }
}

/** [run] with every readdir of [target] (fs.readdirSync and fs.promises.readdir) failing with [code]. */
async function withReaddirFault(target, code, run) {
  const fail = () => Object.assign(new Error(`${code}: injected, readdir`), { code });
  const realSync = fs.readdirSync;
  const realAsync = fs.promises.readdir;
  fs.readdirSync = function readdirSync(p, ...rest) { if (String(p) === target) throw fail(); return realSync.call(this, p, ...rest); };
  fs.promises.readdir = function readdir(p, ...rest) { if (String(p) === target) return Promise.reject(fail()); return realAsync.call(this, p, ...rest); };
  try { return await run(); } finally { fs.readdirSync = realSync; fs.promises.readdir = realAsync; }
}

test('(7) a budget look of a member with an agents folder lists it off the loop, and that listing is the synchronous one, errors and all', async () => {
  const b = require('../lib/projectbudget');
  const agents = require('../lib/agents');
  const T0 = 1_760_000_000_000;
  let calls = 0;
  const call = (at) => `${JSON.stringify({
    type: 'assistant', requestId: `q${++calls}`, uuid: `v-${calls}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model: 'claude-haiku-4-5', content: [{ type: 'text', text: 'x'.repeat(2048) }],
      usage: { input_tokens: 0, output_tokens: 100, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`;
  const dir = fileIn('budget');
  const key = 'sid-budget';
  const file = path.join(dir, `${key}.jsonl`);
  const sub = path.join(dir, key, 'subagents');
  const put = (rel, text) => { const p = path.join(dir, key, rel); fs.mkdirSync(path.dirname(p), { recursive: true }); fs.writeFileSync(p, text); };
  fs.mkdirSync(dir);
  fs.writeFileSync(file, call(T0 + 1000) + call(T0 + 1001));
  put('subagents/agent-a1.jsonl', call(T0 + 1100));
  put('subagents/agent-b2.jsonl', call(T0 + 1101));
  put('subagents/notes.txt', 'not an agent');
  fs.mkdirSync(path.join(sub, 'agent-dir.jsonl'));            // a folder by an agent's name
  put('subagents/workflows/run1/agent-w1.jsonl', call(T0 + 1200));
  put('subagents/workflows/run1/other.jsonl', call(T0 + 1201));
  put('subagents/workflows/stray.jsonl', call(T0 + 1202));    // a file where a run's folder goes
  put('workflows/run1/agent-w1.jsonl', call(T0 + 1300));      // the same run's agent by the other root: listed once
  put('workflows/run2/agent-w2.jsonl', call(T0 + 1301));
  const weekStart = b.weekOf(null, T0);
  const look = () => b.readConversation(null, { key, file, weekStart });
  const quick = JSON.stringify(await look());
  const r = await onSlowDisk(dir, 400, look);
  assert.deepEqual(r.sync, [], 'a synchronous call on the slowed disk during the budget look');
  assert.ok(r.gap < 250, `the budget look held the loop ${r.gap} ms`);
  assert.equal(JSON.stringify(r.value), quick, 'the look on the slowed disk is the look on a quick one');
  assert.deepEqual(Object.keys(r.value.files).sort(), ['.', 'agent-a1.jsonl', 'agent-b2.jsonl', 'run1/agent-w1.jsonl', 'run2/agent-w2.jsonl']);

  // The listing off the loop is the synchronous one: entry for entry, in order; strict or not; absent or unreadable.
  const outcome = async (f) => { try { return { ok: await f() }; } catch (e) { return { code: (e && e.code) || String(e) }; } };
  const both = async (at, strict) => [
    await outcome(async () => agents.listAgentFiles(at, fs, { strict })),
    await outcome(() => agents.listAgentFilesAsync(at, { strict })),
  ];
  for (const strict of [false, true]) {
    for (const at of [sub, path.join(dir, 'nowhere', 'subagents'), file]) {
      const [want, got] = await both(at, strict);
      assert.deepEqual(got, want, `${path.relative(dir, at)}, strict ${strict}`);
    }
    for (const target of [sub, path.join(sub, 'workflows'), path.join(sub, 'workflows', 'run1'), path.join(dir, key, 'workflows')]) {
      const [want, got] = await withReaddirFault(target, 'EACCES', () => both(sub, strict));
      assert.deepEqual(got, want, `EACCES listing ${path.relative(dir, target)}, strict ${strict}`);
      if (strict) assert.equal(got.code, 'EACCES', `strict: EACCES listing ${path.relative(dir, target)} is thrown`);
    }
  }
});
