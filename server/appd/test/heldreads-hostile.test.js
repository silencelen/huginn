'use strict';
// Hostile checks of the project budget's walk and the live transcript page read off the event
// loop (readLittle in lib/transcript-pool.js, walkLinesAsync in lib/sessiongraph.js, the budget's
// stats and opens in lib/projectbudget.js). FINDING: fails on the change it checks. GUARD: passes.
//
//  1 GUARD   a small file's page is the inline reader's for every option shape and edge (offset,
//            until at 0 / inside a line / at and past the size, limit, CRLF, partial tail, empty,
//            one partial line, exactly the inline size, a reader paging up), with no thread.
//  2 GUARD   live-tail polls in the last MiB of a big file at the window's edges (the lookback
//            starting inside a multi-MB line, a line crossing the end): the inline page, no thread.
//  3 GUARD   growth, shrinking, a new inode or removal between the size check, the open, the
//            handle's stat and the read; three polls at once: a page of the file before or after.
//  4 GUARD   50 polls following nextOffset while the file is appended to (between polls, during
//            them, in halves, across the inline size): every message in exactly one poll.
//  5 GUARD   the budget under growth, truncation, EIO and EACCES during the off-loop walk: the
//            figures of one clean look of the final files, no double count, offsets forward.
//  6 GUARD   the budget with its transcript replaced (a new inode) during the walk.
//  7 GUARD   walkLinesAsync over short reads and a failure at an unaligned byte: walkLines' lines,
//            clock and error.
//  8 GUARD   slow disk armed: a live-tail poll, a small file's history page and tail read nothing
//            synchronously and hold the loop under HELD_MS.
//  9 FINDING slow disk armed: a budget look lists the agents folder with readdirSync on the loop.
// 10 GUARD   200 reads and walks with faults: no handle left open, no rejection unhandled.
//
// Synthetic files in a scratch folder; no daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');

const ROOT = fs.mkdtempSync(path.join(os.tmpdir(), `heldreads-hostile-${process.pid}-`));
const DISK = path.join(ROOT, 'disk');      // the folder the slow disk slows, only while armed
const CLAUDE = path.join(ROOT, 'claude');  // a scratch Claude dir, never the real one
fs.mkdirSync(DISK);
fs.mkdirSync(CLAUDE);
const GATE = path.join(ROOT, 'slow.gate');
const LOG = path.join(ROOT, 'slow.log');
const SLOW_MS = 800;
const HELD_MS = 300;   // a ticker gap this long: the loop was held (a slowed sync call holds it SLOW_MS)
Object.assign(process.env, {
  HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLAUDE_DIR: CLAUDE,
  SLOWDISK_ROOT: DISK, SLOWDISK_GATE: GATE, SLOWDISK_LOG: LOG, SLOWDISK_MS: String(SLOW_MS),
  // Transcripts, and the agents folder a budget look lists.
  SLOWDISK_ONLY: '(\\.jsonl|subagents)$',
});
require('./state-offloop-slowdisk');
after(() => fs.rmSync(ROOT, { recursive: true, force: true }));

// The libraries after the preload.
const { readTranscript } = require('../lib/transcript');
const { createTranscriptPool, pageOptions, PageReadError, INLINE_MAX_BYTES } = require('../lib/transcript-pool');
const { walkLines, walkLinesAsync } = require('../lib/sessiongraph');
const b = require('../lib/projectbudget');
const { genTranscript, textOf, rng } = require('./transcript-pool-checks-gen');

const MiB = 1024 * 1024;
const CHUNK = 4 * MiB;   // sessiongraph's read size
let made = 0;
const fileIn = (name) => path.join(DISK, `${++made}-${name}.jsonl`);

function inline(file, opts) {
  try { return { ok: JSON.stringify(readTranscript(file, pageOptions(opts))) }; } catch (e) { return { err: e }; }
}
async function viaPool(p) {
  try { return { ok: JSON.stringify(await p) }; } catch (e) { return { err: e }; }
}
/** '' when the pool's outcome is the inline reader's; else what differs (never a megabyte diff). */
function differs(want, got) {
  if (got.err && !(got.err instanceof PageReadError)) return `a throw of another kind: ${got.err.name} ${got.err.message}`;
  if (want.ok !== undefined) {
    if (got.err) return `inline answered, pool failed: ${got.err.status} ${got.err.message}`;
    if (want.ok === got.ok) return '';
    let i = 0;
    while (i < want.ok.length && want.ok[i] === got.ok[i]) i++;
    return `page differs at char ${i} (${want.ok.length} vs ${got.ok.length}): ${want.ok.slice(Math.max(0, i - 60), i + 60)} <> ${got.ok.slice(Math.max(0, i - 60), i + 60)}`;
  }
  if (!got.err) return `inline threw ${want.err.code || want.err.name}, pool answered`;
  const word = String(want.err.code || want.err.name);
  if (got.err.status !== 500 || !got.err.message.includes(word)) return `inline threw ${word}, pool said ${got.err.status} ${got.err.message}`;
  return '';
}
const fault = (code, syscall) => Object.assign(new Error(`${code}: injected fault, ${syscall}`), { code, syscall, errno: code === 'EIO' ? -5 : -13 });
const once = (fn) => { let done = false; return async (...a) => { if (!done) { done = true; await fn(...a); } }; };
const startsOf = (buf) => {
  const s = [0];
  for (let i = buf.indexOf(0x0a); i !== -1; i = buf.indexOf(0x0a, i + 1)) if (i + 1 < buf.length) s.push(i + 1);
  return s;
};

/**
 * Until the returned function is called, every fs.promises.open of [file] runs hooks.open(n)
 * first and hands back the real handle with hooks.stat(n) / hooks.read(n, args) run before each
 * stat / read made on it (args may be changed in place: a smaller length is a short read).
 */
function hookHandles(file, hooks) {
  const realOpen = fs.promises.open;
  const n = { open: 0, stat: 0, read: 0 };
  fs.promises.open = async function hookedOpen(p, ...a) {
    const mine = String(p) === file;
    if (mine && hooks.open) await hooks.open(++n.open);
    const fh = await realOpen.call(this, p, ...a);
    if (!mine) return fh;
    return new Proxy(fh, {
      get(t, k) {
        if (k === 'read') return async (...args) => { if (hooks.read) await hooks.read(++n.read, args); return t.read(...args); };
        if (k === 'stat') return async (...args) => { if (hooks.stat) await hooks.stat(++n.stat); return t.stat(...args); };
        const v = Reflect.get(t, k, t);
        return typeof v === 'function' ? v.bind(t) : v;
      },
    });
  };
  return () => { fs.promises.open = realOpen; };
}

/** fn() with the slow disk armed: its value, the longest gap of a 10 ms ticker, the sync calls logged. */
async function slowly(fn) {
  const logged = () => { try { return fs.readFileSync(LOG, 'utf8'); } catch { return ''; } };
  const from = logged().length;
  // Armed before the clock begins, and disarmed after it has ended: both wait for the real disk.
  fs.writeFileSync(GATE, String(SLOW_MS));
  let last = Date.now();
  let gap = 0;
  const tick = setInterval(() => { const t = Date.now(); gap = Math.max(gap, t - last); last = t; }, 10);
  let value;
  try { value = await fn(); } finally {
    gap = Math.max(gap, Date.now() - last);
    clearInterval(tick);
    fs.rmSync(GATE, { force: true });
  }
  return { value, gap, sync: logged().slice(from).split('\n').filter((l) => l.startsWith('sync ')).map((l) => l.split(' :: ')[0]) };
}

// ---------------------------------------------------------------- budget fixtures
const T0 = 1_760_000_000_000;
// One output token is one cent: a call of 100 output tokens is a dollar.
const cents = (byModel) => Object.values(byModel).reduce((a, t) => a + (t.output || 0), 0) / 100;
let calls = 0;
function call(at, text = 'x') {
  calls += 1;
  return `${JSON.stringify({
    type: 'assistant', requestId: `q${calls}`, uuid: `v-${calls}`, timestamp: new Date(at).toISOString(),
    message: {
      role: 'assistant', model: 'claude-haiku-4-5', content: [{ type: 'text', text }],
      usage: { input_tokens: 0, output_tokens: 100, cache_read_input_tokens: 0, cache_creation_input_tokens: 0 },
    },
  })}\n`;
}
const callsText = (count, at, kb) => { let s = ''; for (let i = 0; i < count; i++) s += call(at + i, 'x'.repeat(kb * 1024)); return s; };
let convs = 0;
function conv(name) {
  const dir = path.join(DISK, `b${++convs}-${name}`);
  fs.mkdirSync(dir, { recursive: true });
  return { key: `sid-${name}`, file: path.join(dir, `sid-${name}.jsonl`) };
}
function agentFile(c, name = 'agent-a1.jsonl') {
  const dir = path.join(path.dirname(c.file), c.key, 'subagents');
  fs.mkdirSync(dir, { recursive: true });
  return path.join(dir, name);
}
/** [c]'s folder (transcript and agents) copied as it is now: the same key, the same names. */
function copyConv(c) {
  const dir = path.join(DISK, `b${++convs}-copy`);
  fs.cpSync(path.dirname(c.file), dir, { recursive: true });
  return { key: c.key, file: path.join(dir, path.basename(c.file)) };
}
async function lookAt(ledger, members, now) {
  const carried = ledger === null ? null : JSON.parse(JSON.stringify(ledger));
  const weekStart = b.weekOf(carried, now);
  const reads = [];
  for (const m of members) {
    reads.push(await b.readConversation(b.convOf(carried, m.key), { key: m.key, file: m.file, weekStart }, { pause: async () => {} }));
  }
  return { ...b.budgetStep(carried, reads, { now, weeklyUsd: 1000, price: cents }), reads };
}
/** Where the look left [c]'s transcript (its entry is '.'; its agents' are their names). */
const offOf = (s, c) => { const cv = b.convOf(s.ledger, c.key); const e = cv && cv.files['.']; return e ? e.off : null; };

// ---------------------------------------------------------------- 1, 2: pages equal
function shapes(size, starts) {
  const pick = starts.filter((_, i) => i % 6 === 1);
  const out = [{}, { limit: 1 }, { limit: 7 }, { peerIds: ['alpha'], limit: 9 }];
  for (const s of [0, ...pick, size - 1, size, size + 10, -1]) {
    out.push({ offset: s });
    if (s > 0 && s < size) out.push({ offset: s + 7, limit: 4 });
  }
  for (const u of [0, ...pick, size - 1, size, size + 100, -3]) {
    out.push({ until: u }, { until: u, limit: 5 });
    if (u > 0 && u < size) out.push({ until: u + 9, limit: 3 });
  }
  if (pick.length > 3) out.push({ offset: pick[1], until: pick[3] }, { offset: pick[3], until: pick[1], limit: 2 });
  out.push({ offset: size, until: size }, { offset: 0, until: 0 });
  return out;
}

test('GUARD 1: a small file\'s page is the inline reader\'s for every option shape and edge, and no reader thread reads it', async () => {
  const pool = createTranscriptPool({ size: 2 });
  try {
    const files = [];
    const gen = (name, o) => {
      const f = fileIn(name);
      const g = genTranscript(f, { blocks: 20, bigEvery: 0, resultBytes: 5000, apiBytes: 3000, ...o });
      files.push({ name, f, size: g.size, starts: g.starts });
    };
    gen('plain', { seed: 11 });
    gen('crlf', { seed: 12, crlf: true });
    gen('partial', { seed: 13, partialTail: true });
    {
      // Exactly the inline size, its last line partial: still small, read whole.
      const f = fileIn('edge');
      let g;
      for (let blocks = 90; ; blocks -= 5) {
        g = genTranscript(f, { blocks, seed: 14, bigEvery: 0, resultBytes: 5000, apiBytes: 3000 });
        if (g.size < INLINE_MAX_BYTES - 64) break;
      }
      const head = '{"type":"user","message":{"role":"user","content":"';
      fs.appendFileSync(f, head + 'x'.repeat(INLINE_MAX_BYTES - g.size - head.length));
      assert.equal(fs.statSync(f).size, INLINE_MAX_BYTES);
      files.push({ name: 'edge', f, size: INLINE_MAX_BYTES, starts: [...g.starts, g.size] });
    }
    const line = (content) => JSON.stringify({ type: 'user', uuid: 'u1', timestamp: '2026-11-20T10:00:00.000Z', message: { role: 'user', content } });
    for (const [name, text] of [['empty', ''], ['half', '{"type":"user","message":{"role":"user","content":"half'],
      ['one', `${line('only line')}\n`], ['one-crlf-half', `${line('one')}\r\n{"type":"assistant","mess`]]) {
      const f = fileIn(name);
      fs.writeFileSync(f, text);
      const buf = Buffer.from(text);
      files.push({ name, f, size: buf.length, starts: startsOf(buf) });
    }
    const bad = [];
    let n = 0;
    for (const { name, f, size, starts } of files) {
      const opts = shapes(size, starts);
      // A reader paging up from the tail: each page's windowStart is the next page's until.
      for (let until = null, i = 0; i < 80; i++) {
        const o = until == null ? { limit: 6 } : { until, limit: 6 };
        opts.push(o);
        let page;
        try { page = readTranscript(f, pageOptions(o)); } catch { break; }
        if (!page.truncated || !(page.windowStart > 0) || page.windowStart === until) break;
        until = page.windowStart;
      }
      for (const o of opts) {
        n += 1;
        const d = differs(inline(f, o), await viaPool(pool.readPage(f, o)));
        if (d) bad.push(`${name} ${JSON.stringify(o)}: ${d}`);
      }
    }
    assert.deepEqual(bad.slice(0, 6), [], `${bad.length} of ${n} pages differ`);
    assert.equal(pool.stats().threads, 0, 'a little read went to a reader thread');
  } finally { await pool.close(); }
});

test('GUARD 2: a live-tail poll in the last MiB of a big file is the inline page at every window edge, off the threads', async () => {
  const pool = createTranscriptPool({ size: 1 });
  try {
    const f = fileIn('big');
    const g = genTranscript(f, { blocks: 30, seed: 21, bigEvery: 0, resultBytes: 12000, apiBytes: 9000, hugeAt: 25, hugeBytes: 3_200_000, partialTail: true });
    assert.ok(g.size > 3 * MiB);
    const edge = g.size - INLINE_MAX_BYTES;
    const inWin = g.starts.filter((s) => s >= edge);
    const huge = g.starts.findIndex((s, i) => i + 1 < g.starts.length && g.starts[i + 1] - s > 3_000_000);
    const afterHuge = g.starts[huge + 1];
    assert.ok(afterHuge >= edge && afterHuge - 256 * 1024 > g.starts[huge], 'the lookback above it starts inside the multi-MB line');
    const offs = [edge, edge + 1, afterHuge, afterHuge + 3, ...inWin, ...inWin.filter((_, i) => i % 3 === 0).map((s) => s + 11), g.size - 1, g.size];
    const bad = [];
    for (const off of offs) {
      for (const o of [{ offset: off }, { offset: off, limit: 2 }]) {
        const d = differs(inline(f, o), await viaPool(pool.readPage(f, o)));
        if (d) bad.push(`${JSON.stringify(o)} (size ${g.size}): ${d}`);
      }
    }
    assert.deepEqual(bad.slice(0, 6), [], `${bad.length} of ${offs.length * 2} polls differ`);
    assert.equal(pool.stats().threads, 0, 'a live-tail poll inside the last MiB went to a reader thread');
    const o = { offset: edge - 1 };   // just outside: a thread, the same page
    assert.equal(differs(inline(f, o), await viaPool(pool.readPage(f, o))), '');
  } finally { await pool.close(); }
});

// ---------------------------------------------------------------- 3, 4: races and following
test('GUARD 3: the file grows, shrinks, is replaced or removed between the size check, the open, the stat and the read; three polls at once', async () => {
  const pool = createTranscriptPool({ size: 1 });
  try {
    const small = fileIn('race-small');
    const gs = genTranscript(small, { blocks: 14, seed: 31, bigEvery: 0, resultBytes: 5000, apiBytes: 3000 });
    const big = fileIn('race-big');
    const gb = genTranscript(big, { blocks: 16, seed: 32, bigEvery: 0, resultBytes: 9000, apiBytes: 9000, hugeAt: 8, hugeBytes: 1_500_000 });
    const other = fileIn('race-other');
    genTranscript(other, { blocks: 6, seed: 33, bigEvery: 0, resultBytes: 2000, apiBytes: 2000 });
    const said = (k, kb) => `${JSON.stringify({ type: 'user', uuid: `g${k}`, timestamp: '2026-11-21T10:00:00.000Z', message: { role: 'user', content: `grown ${k} ${'z'.repeat(kb * 1024)}` } })}\n`;
    const smallMid = gs.starts[Math.floor(gs.starts.length / 2)];
    const bigNear = gb.starts.filter((s) => gb.size - s <= INLINE_MAX_BYTES)[3];
    const mutations = {
      grow: (f) => fs.appendFileSync(f, said(1, 2) + said(2, 3)),
      'grow past the inline size': (f) => fs.appendFileSync(f, said(3, 1200)),
      shrink: (f) => fs.truncateSync(f, Math.floor(fs.statSync(f).size * 0.55)),
      replace: (f) => { fs.copyFileSync(other, `${f}.new`); fs.renameSync(`${f}.new`, f); },
      remove: (f) => fs.unlinkSync(f),
    };
    const cases = [[small, {}], [small, { offset: smallMid }], [small, { until: smallMid, limit: 5 }], [big, { offset: bigNear }]];
    const bad = [];
    let k = 0;
    for (const [base, o] of cases) {
      for (const [what, mutate] of Object.entries(mutations)) {
        for (const at of ['open', 'stat', 'read']) {
          const f = fileIn(`race-${++k}`);
          fs.copyFileSync(base, f);
          const before = inline(f, o);
          const restore = hookHandles(f, { [at]: once(() => mutate(f)) });
          let got;
          try { got = await viaPool(pool.readPage(f, o)); } finally { restore(); }
          const now = inline(f, o);
          const d1 = differs(before, got);
          const d2 = differs(now, got);
          if (d1 && d2) bad.push(`${path.basename(base)} ${JSON.stringify(o)}, ${what} before the handle's ${at}: ${d1} / ${d2}`);
        }
      }
    }
    for (const [base, os3] of [[big, [{ offset: bigNear }, { offset: bigNear }, { offset: gb.size - 5 }]],
      [small, [{}, { until: smallMid, limit: 5 }, { offset: smallMid }]]]) {
      const f = fileIn('race-together');
      fs.copyFileSync(base, f);
      const want = os3.map((o) => inline(f, o));
      const got = await Promise.all(os3.map((o) => viaPool(pool.readPage(f, o))));
      os3.forEach((o, i) => { const d = differs(want[i], got[i]); if (d) bad.push(`at once ${JSON.stringify(o)}: ${d}`); });
    }
    assert.deepEqual(bad.slice(0, 6), [], `${bad.length} raced pages are neither the file's page before nor after`);
  } finally { await pool.close(); }
});

test('GUARD 4: 50 live-tail polls following nextOffset while the file is appended to, mid-poll and in halves, across the inline size: every message once', async () => {
  const pool = createTranscriptPool({ size: 1 });
  try {
    const f = fileIn('follow');
    genTranscript(f, { blocks: 36, seed: 41, bigEvery: 0, resultBytes: 6000, apiBytes: 6000 });
    const startSize = fs.statSync(f).size;
    assert.ok(startSize < INLINE_MAX_BYTES - 200 * 1024, `starts small (${startSize})`);
    const r = rng(42);
    const T1 = Date.parse('2026-11-21T10:00:00Z');
    const said = (k) => Buffer.from(`${JSON.stringify({ type: 'user', uuid: `w${k}`, timestamp: new Date(T1 + k * 2000).toISOString(), message: { role: 'user', content: `follow <<m${k}>> ${textOf(120, r)}` } })}\n`);
    const reply = (k) => Buffer.from(`${JSON.stringify({ type: 'assistant', uuid: `x${k}`, timestamp: new Date(T1 + k * 2000 + 1000).toISOString(), message: { id: `mx${k}`, role: 'assistant', model: 'claude-opus-4-1', content: [{ type: 'text', text: `reply <<a${k}>> ${textOf(14000 + Math.floor(r() * 9000), r)}` }] } })}\n`);
    const markers = [];
    const seenIn = new Map();
    const note = (page, k) => {
      const s = JSON.stringify(page.events);
      for (const m of markers) if (s.includes(m)) seenIn.set(m, [...(seenIn.get(m) || []), k]);
    };
    const first = await pool.readPage(f, {});
    const start0 = first.nextOffset;
    let next = start0;
    const bad = [];
    for (let k = 0; k < 50; k++) {
      markers.push(`<<m${k}>>`, `<<a${k}>>`);
      const a = said(k);
      const c = reply(k);
      let rest = null;
      let restore = () => { };
      if (k % 4 === 0) fs.appendFileSync(f, Buffer.concat([a, c]));
      else if (k % 4 === 1) { fs.appendFileSync(f, Buffer.concat([a, c.subarray(0, c.length >> 1)])); rest = c.subarray(c.length >> 1); }
      else if (k % 4 === 2) { fs.appendFileSync(f, a); restore = hookHandles(f, { read: once(() => fs.appendFileSync(f, c)) }); }
      else { fs.appendFileSync(f, a); restore = hookHandles(f, { stat: once(() => fs.appendFileSync(f, c)) }); }
      let page;
      try { page = await pool.readPage(f, { offset: next }); } finally { restore(); }
      if (rest) fs.appendFileSync(f, rest);
      if (!(page.nextOffset >= next)) bad.push(`poll ${k}: nextOffset went back from ${next} to ${page.nextOffset}`);
      next = page.nextOffset;
      note(page, k);
    }
    for (let k = 50; k < 52; k++) { const page = await pool.readPage(f, { offset: next }); next = page.nextOffset; note(page, k); }
    assert.ok(fs.statSync(f).size > INLINE_MAX_BYTES + 200 * 1024, 'the file crossed the inline size');
    const ref = JSON.stringify(readTranscript(f, { offset: start0, limit: 100000 }).events);
    for (const m of markers) {
      const polls = seenIn.get(m) || [];
      const want = ref.includes(m) ? 1 : 0;
      if (polls.length !== want) bad.push(`${m} in ${polls.length} polls (${polls.join(',')}), the reader's one page has it ${want} time(s)`);
    }
    assert.deepEqual(bad.slice(0, 8), [], `${bad.length} messages lost, doubled or out of place`);
    assert.equal(markers.filter((m) => !ref.includes(m)).length, 0, 'every message is in the reader\'s page');
    assert.equal(pool.stats().threads, 0, 'a live-tail poll went to a reader thread');
  } finally { await pool.close(); }
});

// ---------------------------------------------------------------- 5, 6, 7: the budget's walk
test('GUARD 5: the budget\'s walk under growth, truncation, a bad read and an unopenable agent: one clean look\'s figures, nothing counted twice', async () => {
  // (a) Grows during the walk: the look reads what it stat'd, the next the rest.
  {
    const c = conv('grow');
    fs.writeFileSync(c.file, callsText(50, T0 + 1000, 100));   // about 5 MiB: three steps
    const restore = hookHandles(c.file, { read: once(() => fs.appendFileSync(c.file, callsText(3, T0 + 2000, 1))) });
    let s;
    try { s = await lookAt(null, [c], T0); } finally { restore(); }
    assert.deepEqual([s.spentUsd, s.incomplete], [50, false], 'grown during the walk: what was stat\'d');
    const off1 = offOf(s, c);
    s = await lookAt(s.ledger, [c], T0 + 3000);
    const clean = await lookAt(null, [copyConv(c)], T0);
    assert.deepEqual([s.spentUsd, s.incomplete], [clean.spentUsd, false], 'grown: the clean look\'s figure');
    assert.equal(clean.spentUsd, 53);
    assert.ok(off1 > 0 && offOf(s, c) >= off1, `the offset moved forward (${off1} then ${offOf(s, c)})`);
  }
  // (b) A bad read in the second step: taken back, counted once by the next look.
  {
    const c = conv('eio');
    fs.writeFileSync(c.file, callsText(50, T0 + 1000, 100));
    const restore = hookHandles(c.file, { read: async (n) => { if (n === 2) throw fault('EIO', 'read'); } });
    let s;
    try { s = await lookAt(null, [c], T0); } finally { restore(); }
    assert.deepEqual([s.incomplete, s.reads[0].skipped], [true, 'EIO']);
    const spent1 = s.spentUsd;
    s = await lookAt(s.ledger, [c], T0 + 3000);
    assert.deepEqual([s.spentUsd, s.incomplete], [50, false], `after the take-back (the failed look said ${spent1})`);
    s = await lookAt(s.ledger, [c], T0 + 4000);
    assert.deepEqual([s.spentUsd, s.incomplete], [50, false], 'a third look adds nothing');
  }
  // (c) Truncated mid-record during the walk: the short read is the end, as it is in walkLines.
  {
    const c = conv('cut');
    fs.writeFileSync(c.file, callsText(50, T0 + 1000, 100));
    const restore = hookHandles(c.file, { read: async (n) => { if (n === 2) fs.truncateSync(c.file, 3 * MiB + 777); } });
    let s;
    try { s = await lookAt(null, [c], T0); } finally { restore(); }
    const off1 = offOf(s, c);
    s = await lookAt(s.ledger, [c], T0 + 3000);
    const clean = await lookAt(null, [copyConv(c)], T0);
    assert.deepEqual([s.spentUsd, s.incomplete], [clean.spentUsd, false], 'truncated: the clean look\'s figure');
    assert.ok(off1 !== null && offOf(s, c) >= off1 && offOf(s, c) <= 3 * MiB + 777, `offsets ${off1} then ${offOf(s, c)}`);
  }
  // (d) An agent file that cannot be opened (EACCES): said, then counted once.
  {
    const c = conv('agent');
    fs.writeFileSync(c.file, callsText(3, T0 + 1000, 1));
    const a = agentFile(c);
    fs.writeFileSync(a, callsText(4, T0 + 1100, 1));
    const restore = hookHandles(a, { open: async () => { throw fault('EACCES', 'open'); } });
    let s;
    try { s = await lookAt(null, [c], T0); } finally { restore(); }
    assert.deepEqual([s.spentUsd, s.incomplete, s.reads[0].skipped], [3, true, 'EACCES']);
    fs.appendFileSync(a, callsText(1, T0 + 1200, 1));
    s = await lookAt(s.ledger, [c], T0 + 3000);
    assert.deepEqual([s.spentUsd, s.incomplete], [8, false]);
    s = await lookAt(s.ledger, [c], T0 + 4000);
    assert.deepEqual([s.spentUsd, s.incomplete], [8, false]);
  }
});

test('GUARD 6: the budget\'s transcript replaced by a longer copy (a new inode) during the walk: one clean look\'s figures', async () => {
  const run = async (during) => {
    const c = conv(during ? 'replace-during' : 'replace-between');
    const text = callsText(50, T0 + 1000, 100);
    fs.writeFileSync(c.file, text);
    const extra = callsText(2, T0 + 2000, 1);
    const swap = () => { fs.writeFileSync(`${c.file}.new`, text + extra); fs.renameSync(`${c.file}.new`, c.file); };
    const restore = during ? hookHandles(c.file, { read: once(swap) }) : () => { };
    let s;
    try { s = await lookAt(null, [c], T0); } finally { restore(); }
    if (!during) swap();
    s = await lookAt(s.ledger, [c], T0 + 3000);
    const clean = await lookAt(null, [copyConv(c)], T0);
    return [s.spentUsd, clean.spentUsd, s.incomplete];
  };
  const between = await run(false);
  const during = await run(true);
  assert.deepEqual(during, [52, 52, false], `replaced during the walk (between two looks: ${JSON.stringify(between)})`);
});

test('GUARD 7: walkLinesAsync over short reads and a failure at an unaligned byte hands on walkLines\' lines and clock, then the same error', async () => {
  const f = fileIn('walk');
  let text = '';
  for (let i = 0; i < 120; i++) {
    text += call(T0 + i, 'y'.repeat((i * 7919) % 90000));
    // Request lines: the clock holds them pending and reads them back when a stamped record comes.
    if (i % 3 === 1) text += `${JSON.stringify({ type: 'api-request', timestamp: new Date(T0 + i).toISOString(), body: 'q'.repeat((i * 104729) % 70000) })}\n`;
  }
  text += '{"type":"assistant","partial":';
  fs.writeFileSync(f, text);
  const size = Buffer.byteLength(text);
  assert.ok(size > CHUNK + 20000);
  const bad = [];
  for (const P of [1, 5000, CHUNK - 3, CHUNK + 12345, size - 10, size + 5]) {
    const sync = { lines: [], clock: { firstTs: 1, lastTs: 1, settle: false } };
    const realReadSync = fs.readSync;
    fs.readSync = function cappedRead(fd, buf, off, len, pos) {
      if (typeof pos === 'number') {
        if (pos >= P) throw fault('EIO', 'read');
        if (pos + len > P) len = P - pos;
      }
      return realReadSync.call(this, fd, buf, off, len, pos);
    };
    try { sync.out = { at: walkLines(f, 0, size, (d) => sync.lines.push(JSON.stringify(d)), sync.clock) }; } catch (e) { sync.out = { err: e.code }; } finally { fs.readSync = realReadSync; }
    const off = { lines: [], clock: { firstTs: 1, lastTs: 1, settle: false } };
    const restore = hookHandles(f, {
      read: async (n, args) => {
        const pos = args[3];
        if (pos >= P) throw fault('EIO', 'read');
        args[2] = Math.min(args[2], MiB + 7, P - pos);   // short reads, never on a chunk's edge
      },
    });
    try { off.out = { at: await walkLinesAsync(f, 0, size, (d) => off.lines.push(JSON.stringify(d)), off.clock) }; } catch (e) { off.out = { err: e.code }; } finally { restore(); }
    const a = JSON.stringify([sync.out, sync.lines.length, sync.clock]);
    const z = JSON.stringify([off.out, off.lines.length, off.clock]);
    if (a !== z || sync.lines.join('\n') !== off.lines.join('\n')) bad.push(`failing at ${P}: walkLines ${a}, walkLinesAsync ${z}`);
  }
  assert.deepEqual(bad, []);
});

// ---------------------------------------------------------------- 8, 9: the loop
test('GUARD 8: with the slow disk armed, a live-tail poll, a small file\'s history page and its tail read nothing synchronously and keep the loop free', async () => {
  const pool = createTranscriptPool({ size: 1 });
  try {
    const small = fileIn('loop-small');
    const gs = genTranscript(small, { blocks: 16, seed: 51, bigEvery: 0, resultBytes: 5000, apiBytes: 3000 });
    const big = fileIn('loop-big');
    const gb = genTranscript(big, { blocks: 12, seed: 52, bigEvery: 0, resultBytes: 9000, apiBytes: 9000, hugeAt: 4, hugeBytes: 1_400_000 });
    const near = gb.starts.filter((s) => gb.size - s <= INLINE_MAX_BYTES)[2];
    const mid = gs.starts[Math.floor(gs.starts.length / 2)];
    for (const [f, o] of [[big, { offset: near }], [small, { until: mid, limit: 8 }], [small, {}], [small, { offset: mid }]]) {
      const what = `${path.basename(f)} ${JSON.stringify(o)}`;
      const want = inline(f, o);
      const r = await slowly(() => viaPool(pool.readPage(f, o)));
      assert.deepEqual(r.sync, [], `${what}: a synchronous call on the slowed disk`);
      assert.ok(r.gap < HELD_MS, `${what}: the loop was held ${r.gap} ms`);
      assert.equal(differs(want, r.value), '', what);
    }
    assert.equal(pool.stats().threads, 0, 'a little read went to a reader thread');
  } finally { await pool.close(); }
});

test('FINDING 9: with the slow disk armed, a budget look lists the member\'s agents folder with readdirSync on the loop', async () => {
  const c = conv('slow-look');
  fs.writeFileSync(c.file, callsText(20, T0 + 1000, 4));
  fs.writeFileSync(agentFile(c), callsText(3, T0 + 1100, 1));
  const weekStart = b.weekOf(null, T0);
  const r = await slowly(() => b.readConversation(null, { key: c.key, file: c.file, weekStart }));
  assert.ok(r.value && r.value.files, 'the look read the conversation');
  assert.deepEqual(r.sync, [], 'a synchronous call on the slowed disk during the budget look');
  assert.ok(r.gap < HELD_MS, `the budget look held the loop ${r.gap} ms`);
});

// ---------------------------------------------------------------- 10: leaks
test('GUARD 10: 200 page reads, walks and looks with faults leave no handle open and no rejection unhandled', async () => {
  const fds = () => fs.readdirSync('/proc/self/fd').length;
  const unhandled = [];
  const warned = [];
  const onU = (e) => unhandled.push(String(e && e.message));
  const onW = (w) => warned.push(String(w && w.message));
  process.on('unhandledRejection', onU);
  process.on('warning', onW);
  const pool = createTranscriptPool({ size: 1, log: () => { } });
  try {
    const small = fileIn('leak-small');
    const gs = genTranscript(small, { blocks: 10, seed: 61, bigEvery: 0, resultBytes: 3000, apiBytes: 2000 });
    const big = fileIn('leak-big');
    const gb = genTranscript(big, { blocks: 10, seed: 62, bigEvery: 0, resultBytes: 9000, apiBytes: 9000, hugeAt: 3, hugeBytes: 1_200_000 });
    const near = gb.starts.filter((s) => gb.size - s <= INLINE_MAX_BYTES)[1];
    const mid = gs.starts[Math.floor(gs.starts.length / 2)];
    const c = conv('leak');
    fs.writeFileSync(c.file, callsText(30, T0 + 1000, 100));
    await pool.readPage(small, {});
    await walkLinesAsync(small, 0, 10, () => { });
    const before = fds();
    let failed = 0;
    for (let i = 0; i < 200; i++) {
      const kind = i % 6;
      const file = kind >= 4 ? c.file : (i % 2 ? small : big);
      const hooks = kind === 0 ? { read: async () => { throw fault('EIO', 'read'); } }
        : kind === 1 ? { stat: async () => { throw fault('EACCES', 'fstat'); } }
          : kind === 2 ? { open: async () => { throw fault('EMFILE', 'open'); } }
            : kind === 4 ? { read: async (n) => { if (n === 2) throw fault('EIO', 'read'); } }
              : kind === 5 ? { read: async (n) => { if (n === 1) throw fault('EIO', 'read'); } } : {};
      const restore = hookHandles(file, hooks);
      try {
        if (kind === 4) await lookAt(null, [c], T0);
        else if (kind === 5) await walkLinesAsync(file, 0, 5 * MiB, () => { });
        else await pool.readPage(file, file === big ? { offset: near } : (i % 3 ? { until: mid, limit: 4 } : { offset: mid }));
      } catch { failed += 1; } finally { restore(); }
    }
    await new Promise((res) => setTimeout(res, 100));
    assert.ok(failed >= 100, `the faults were met (${failed})`);
    const left = fds() - before;
    assert.ok(left <= 0, `${left} handles left open`);
    assert.deepEqual(unhandled, []);
    assert.deepEqual(warned.filter((m) => /descriptor|FileHandle/i.test(m)), []);
    assert.equal(pool.stats().threads, 0);
  } finally {
    process.off('unhandledRejection', onU);
    process.off('warning', onW);
    await pool.close();
  }
});
