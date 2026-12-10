'use strict';
// Hostile checks of the cold walks (one cold walk at a time across the daemon,
// paced; a second caller joins the walk in flight; the graph cache kept by its
// estimated weight past 24 entries). FINDING = fails on the commit that brought
// them, GUARD = passes there. 8 and 9 measure the heap (after a full gc) against
// a stated line.
//
//   1 FINDING  a cold walk stuck in a read keeps the turn for good: a big session
//              asked behind it is never answered (the dashboard shows it pending);
//              the proposed bound is a lease on the turn (HUGINN_APPD_COLDWALK_LEASE_MS
//              here, a name for the fix to take or change).
//   2 FINDING  a dashboard whose first four members are big and cold: its four
//              workers sit on them (one walking, three waiting for the turn), and a
//              small member after them is pending until a whole paced walk ends.
//   3 GUARD    a cold walk that fails (EIO mid-read, its transcript removed, its
//              agents folder removed) gives the turn up at once.
//   4 GUARD    the entry let go by the cache, and resetCache, while cold walks hold
//              and wait for the turn.
//   5 GUARD    two cold sessions with warm walks beside them: one cold walk reads at
//              a time, under the budget; warm and small walks never wait.
//   6 FINDING  a session of many small agents: each agent is read twice (task head,
//              then steps) and the budget counts the steps only.
//   7 GUARD    ten callers of one cold session: one walk, every answer a lone walk's.
//   8 FINDING  sixty sessions in a cache bounded by its estimate: the real heap
//              (measured) is about twice the bound; the line is 1.5x.
//   9 GUARD    the shape of a 7.5 GB history (3,149 agents): estimate against heap
//              (measured, line 2x), and that entry alone does not push the others out.
//
// No daemon is started: the walks are lib/sessiongraph's, the dashboard is the
// daemon's own projectRollup and sharedOverview, lifted out of its source. Each
// test loads its own instance of the library with its own knobs.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const v8 = require('node:v8');
const vm = require('node:vm');
const { performance } = require('node:perf_hooks');

const MB = 1024 * 1024;
const KB = 1024;
const STEP = 2 * MB;

const LIB = path.join(__dirname, '..', 'lib', 'sessiongraph');
const projectsLib = require('../lib/projects');
const agentsLib = require('../lib/agents');
const agentdir = require('../lib/agentdir');
const { lift } = require('./lift-appd');

const KNOBS = ['HUGINN_APPD_COLDWALK_MIN', 'HUGINN_APPD_COLDWALK_BPS', 'HUGINN_APPD_GRAPH_CACHE_BYTES', 'HUGINN_APPD_COLDWALK_LEASE_MS'];

/** Another instance of the library, loaded with only `env`'s knobs set (they are read at load). */
function freshLib(env) {
  const saved = {};
  for (const k of KNOBS) { saved[k] = process.env[k]; delete process.env[k]; }
  for (const [k, v] of Object.entries(env)) process.env[k] = v;
  const id = require.resolve(LIB);
  const kept = require.cache[id];
  delete require.cache[id];
  try { return require(LIB); } finally {
    if (kept) require.cache[id] = kept; else delete require.cache[id];
    for (const k of KNOBS) { if (saved[k] === undefined) delete process.env[k]; else process.env[k] = saved[k]; }
  }
}
/** Never cold: the lone, unpaced walk every answer is held to. */
const free = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(2 ** 40) });

const scratch = [];
after(() => { for (const d of scratch) fs.rmSync(d, { recursive: true, force: true }); });
function tmp() { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'coldwalk-check-')); scratch.push(d); return d; }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const mb = (n) => (n / MB).toFixed(2);

v8.setFlagsFromString('--expose-gc');
const collect = vm.runInNewContext('gc');
function heapNow() { collect(); collect(); return process.memoryUsage().heapUsed; }

const T0 = Date.parse('2026-12-09T10:00:00.000Z');
const NOW = T0 + 10_000_000;
const iso = (s) => new Date(T0 + s * 1000).toISOString();
const sidOf = (n) => `0c0c0c0c-0000-4000-8000-${String(n).padStart(12, '0')}`;
const aidOf = (n, k) => `b${String(n * 10000 + k).padStart(16, '0')}`;

const userLine = (tag, s, pad, side) => JSON.stringify({
  type: 'user', timestamp: iso(s), uuid: `${tag}-u${s}`, ...(side ? { isSidechain: true } : {}),
  message: { role: 'user', content: `ask ${tag} ${s} ${'u'.repeat(pad)}` },
});
const asstLine = (tag, s, pad, side) => JSON.stringify({
  type: 'assistant', timestamp: iso(s), uuid: `${tag}-a${s}`, requestId: `req-${tag}-${s}`,
  ...(side ? { isSidechain: true } : {}),
  message: {
    id: `msg-${tag}-${s}`, role: 'assistant', model: 'claude-opus-4-1',
    content: s % 4 === 1
      ? [{ type: 'tool_use', id: `toolu-${tag}-${s}`, name: 'Read', input: { file_path: `/w/f${s}.txt` } }, { type: 'text', text: 'a'.repeat(pad) }]
      : [{ type: 'text', text: 'a'.repeat(pad) }],
    usage: { input_tokens: 10 + s, output_tokens: 5 + (s % 7), cache_read_input_tokens: s, cache_creation_input_tokens: 2 },
  },
});

/** About `bytes` of whole lines of `each` bytes, user and assistant in turn. */
function lines(tag, bytes, { each = 100 * KB, side = false, from = 0 } = {}) {
  const out = [];
  let n = 0;
  for (let s = from; n < bytes; s++) {
    const l = s % 2 ? asstLine(tag, s, each, side) : userLine(tag, s, each, side);
    out.push(l);
    n += l.length + 1;
  }
  return out.join('\n') + '\n';
}

function agentText(tag, bytes, each) {
  const head = JSON.stringify({
    type: 'user', isSidechain: true, agentId: tag, timestamp: iso(0), uuid: `${tag}-task`,
    message: { role: 'user', content: `Task ${tag}` },
  });
  return head + '\n' + lines(tag, bytes, { side: true, from: 1, each });
}

/** A session `n` under `dir`: a parent of `parent` bytes and `agents.length` agents of the sizes given. */
function store(dir, n, parent, agents = [], each = 100 * KB) {
  const sid = sidOf(n);
  const file = path.join(dir, `${sid}.jsonl`);
  fs.writeFileSync(file, lines(`p${n}`, parent, { each }));
  const sub = path.join(dir, sid, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  const agentFiles = agents.map((bytes, k) => {
    const id = aidOf(n, k);
    const f = path.join(sub, `agent-${id}.jsonl`);
    fs.writeFileSync(f, agentText(`g${n}x${k}`, bytes, each));
    fs.writeFileSync(path.join(sub, `agent-${id}.meta.json`), JSON.stringify({ agentType: 'general-purpose', description: `Check ${id}`, spawnDepth: 1 }));
    return f;
  });
  return { name: `m${n}`, sid, file, sub, agentFiles, files: [file, ...agentFiles] };
}
const sizeOfAll = (s) => s.files.reduce((n, f) => { try { return n + fs.statSync(f).size; } catch { return n; } }, 0);
const member = (s) => ({ name: s.name, sessionId: s.sid, transcript: s.file });

/** Grows `s`: lines on its parent and on its first agent. The bytes added. */
function grow(s, tag) {
  const p = lines(`${tag}p`, 8 * KB, { from: 9001, each: 4 * KB });
  const a = lines(`${tag}a`, 8 * KB, { side: true, from: 9001, each: 4 * KB });
  fs.appendFileSync(s.file, p);
  if (s.agentFiles.length) fs.appendFileSync(s.agentFiles[0], a);
  return Buffer.byteLength(p) + (s.agentFiles.length ? Buffer.byteLength(a) : 0);
}

/** fs.promises.open, watched for `paths`: each read's file, bytes and time; `hook(file, args, when)` around it. */
function watchReads(paths, hook = null) {
  const realOpen = fs.promises.open;
  const log = [];
  fs.promises.open = async function watchedOpen(p, ...rest) {
    const fh = await realOpen.call(fs.promises, p, ...rest);
    const file = String(p);
    if (!paths.includes(file)) return fh;
    const realRead = fh.read.bind(fh);
    fh.read = async (...a) => {
      if (hook) await hook(file, a, 'before');
      const t0 = performance.now();
      const r = await realRead(...a);
      log.push({ file, bytes: r.bytesRead, t0, t1: performance.now() });
      if (hook) await hook(file, a, 'after');
      return r;
    };
    return fh;
  };
  return {
    log,
    of: (files) => log.filter((e) => files.includes(e.file)).reduce((s, e) => s + e.bytes, 0),
    total: () => log.reduce((s, e) => s + e.bytes, 0),
    restore() { fs.promises.open = realOpen; },
  };
}

/** Whether `p` settles within `ms`. */
async function within(p, ms) {
  let timer = null;
  const late = new Promise((r) => { timer = setTimeout(() => r(false), ms); });
  const r = await Promise.race([p.then(() => true, () => true), late]);
  clearTimeout(timer);
  return r;
}
const settle = (p) => p.then((v) => ({ v }), (e) => ({ e }));

const g = (lib, s) => lib.sessionGraphAsync(s.file, s.sid, { now: NOW });
const o = (lib, s) => lib.sessionOverviewAsync(s.file, s.sid, { now: NOW });

/** A lone, unpaced walk of the files as they are now, from an empty cache: its graph, its overview, its bytes. */
async function lone(s) {
  free.resetCache();
  const w = watchReads(s.files);
  let graph;
  try { graph = await g(free, s); } finally { w.restore(); }
  free.resetCache();
  const overview = await o(free, s);
  free.resetCache();
  return { graph, overview, bytes: w.total() };
}

/** The daemon's dashboard (projectRollup and sharedOverview, lifted) over `members`, walking with `lib`. */
function dashboard(lib, members, capMs) {
  const remembered = new Map();
  const box = lift(['sharedOverview', 'projectRollup'], {
    sessionOverviewAsync: lib.sessionOverviewAsync,
    agentBytesOf: lib.agentBytesOf,
    projectsLib,
    fs,
    memberTranscripts: async () => ({ joined: members, withFiles: members }),
    projectOverviewCache: remembered,
    rememberOverview: (k, v) => { remembered.set(k, v); },
    DASHBOARD_WALKS_AT_ONCE: 4,
    DASHBOARD_CAP_MS: capMs,
  }, 'const overviewWalks = new Map();');
  return () => box.projectRollup({ id: 'p1', members });
}

// ------------------------------------------------------------------ 1

test('1 FINDING: a cold walk stuck in a read keeps the turn for good: a big session asked behind it is never answered (the dashboard shows it pending)', { timeout: 120_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(64 * MB), HUGINN_APPD_COLDWALK_LEASE_MS: '500' });
  const dir = tmp();
  const A = store(dir, 101, 2 * MB, [512 * KB]);
  const B = store(dir, 102, 2 * MB, [512 * KB]);
  const wantA = await lone(A);
  const wantB = await lone(B);
  let release = null;
  const gate = new Promise((r) => { release = r; });
  let stuck = null;
  const isStuck = new Promise((r) => { stuck = r; });
  let first = true;
  // A's first read sits in the kernel (as a read of a file being journalled can) until released.
  const w = watchReads([A.file], async (file, a, when) => {
    if (when === 'before' && first) { first = false; stuck(); await gate; }
  });
  const pA = settle(g(lib, A));
  let pB = null;
  try {
    await isStuck;
    const dash = dashboard(lib, [member(B)], 300);
    const t0 = performance.now();
    const { rows } = await dash();
    const took = performance.now() - t0;
    assert.ok(took < 5000, `the dashboard answers at its cap beside the stuck walk (${Math.round(took)} ms)`);
    assert.strictEqual(rows[0].pending, true, 'B is shown pending');
    pB = settle(g(lib, B));
    const answered = await within(pB, 4000);
    t.diagnostic(`/graph of B with A's read stuck: ${answered ? 'answered' : 'no answer after 4 s'}`);
    assert.ok(answered, 'a big cold session behind a cold walk stuck in a read is answered within 4 s (proposed bound: the turn is a lease)');
  } finally {
    release();
    w.restore();
  }
  const rA = await pA;
  const rB = await pB;
  assert.ifError(rA.e);
  assert.ifError(rB.e);
  assert.deepStrictEqual(rA.v, wantA.graph);
  assert.deepStrictEqual(rB.v, wantB.graph);
});

// ------------------------------------------------------------------ 2

test('2 FINDING: a dashboard whose first four members are big and cold leaves a small member pending until a whole paced walk has ended', { timeout: 180_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(MB) });
  const dir = tmp();
  const bigs = [201, 202, 203, 204].map((n) => store(dir, n, 1536 * KB, [512 * KB, 512 * KB]));   // 2.5 MB each: 2.5 s or more paced
  const S = store(dir, 205, 200 * KB, [100 * KB], 10 * KB);                                        // under COLD_MIN
  const dash = dashboard(lib, [...bigs, S].map(member), 300);
  const t0 = performance.now();
  let landed = null;
  let all = null;
  while (performance.now() - t0 < 120_000) {
    const { rows } = await dash();
    const at = performance.now() - t0;
    const row = rows.find((r) => r.sessionId === S.sid);
    if (landed === null && row && !row.pending && row.overview) landed = at;
    if (rows.every((r) => !r.pending && r.overview)) { all = at; break; }
    await sleep(100);
  }
  t.diagnostic(`small member landed after ${landed === null ? 'never' : `${Math.round(landed)} ms`}; all big members after ${all === null ? 'never' : `${Math.round(all)} ms`}`);
  assert.ok(all !== null, 'every member lands in the end');
  assert.ok(landed !== null && landed <= 1500, `a small member lands within 1.5 s of polls while big cold members queue for the turn (landed after ${Math.round(landed)} ms)`);
});

// ------------------------------------------------------------------ 3

test('3 GUARD: a cold walk that fails (EIO mid-read, its transcript removed, its agents folder removed) gives the turn up at once: the next cold walk starts, and the failed session asked again settles', { timeout: 240_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(8 * MB) });
  const dir = tmp();
  const [A, B, C, D, E, F] = [301, 302, 303, 304, 305, 306].map((n) => store(dir, n, 2 * MB, [512 * KB, 512 * KB]));
  const want = new Map();
  for (const s of [A, B, E, F]) want.set(s.sid, await lone(s));
  let aReads = 0;
  let aBegan = null;
  const aFirst = new Promise((r) => { aBegan = r; });
  let cBegan = null;
  const cFirst = new Promise((r) => { cBegan = r; });
  const w = watchReads([A.file, C.file, D.file], async (file, a, when) => {
    if (file === A.file && when === 'before') {
      aReads += 1;
      if (aReads === 1) aBegan();
      if (aReads === 2) throw Object.assign(new Error('EIO: i/o error, read'), { code: 'EIO', errno: -5 });
    }
    if (file === C.file && when === 'after' && fs.existsSync(C.file)) { fs.unlinkSync(C.file); cBegan(); }
    if (file === D.file && when === 'after' && fs.existsSync(D.sub)) fs.rmSync(D.sub, { recursive: true, force: true });
  });
  try {
    // (a) EIO on A's second read; B waits for the turn behind it.
    const pA = settle(g(lib, A));
    await aFirst;
    const pB = settle(g(lib, B));
    const rA = await pA;
    const failedAt = performance.now();
    assert.strictEqual(rA.e && rA.e.code, 'EIO', 'the failure is the caller\'s');
    assert.ok(await within(pB, 20_000), 'B, which waited for the turn, is answered');
    t.diagnostic(`B answered ${Math.round(performance.now() - failedAt)} ms after A failed`);
    assert.deepStrictEqual((await pB).v, want.get(B.sid).graph);
    const pA2 = settle(g(lib, A));
    assert.ok(await within(pA2, 20_000), 'A asked again is answered: nothing was left marked as walking');
    assert.deepStrictEqual((await pA2).v, want.get(A.sid).graph);
    // (b) C's transcript removed mid-walk, (c) D's agents folder removed mid-walk; E and D queue behind C.
    const pC = settle(g(lib, C));
    await cFirst;
    const pE = settle(g(lib, E));
    const pD = settle(g(lib, D));
    for (const [name, p] of [['C', pC], ['E', pE], ['D', pD]]) assert.ok(await within(p, 30_000), `${name} settles`);
    const rC = await pC;
    const rD = await pD;
    t.diagnostic(`C (transcript removed mid-walk): ${rC.e ? `error ${rC.e.code}` : JSON.stringify(rC.v)}; D (agents folder removed mid-walk): ${rD.e ? `error ${rD.e.code}` : 'answered'}`);
    assert.strictEqual(rC.v, null, 'a transcript removed mid-walk answers null');
    assert.deepStrictEqual((await pE).v, want.get(E.sid).graph);
    // The turn is free again: F, cold, is answered; D asked again settles.
    const pF = settle(g(lib, F));
    assert.ok(await within(pF, 30_000), 'F, cold after them all, is answered');
    assert.deepStrictEqual((await pF).v, want.get(F.sid).graph);
    assert.ok(await within(settle(g(lib, D)), 30_000), 'D asked again settles');
  } finally { w.restore(); }
});

// ------------------------------------------------------------------ 4

test('4 GUARD: the cache lets entries go (24 by count) and resetCache runs while cold walks hold and wait for the turn: joiners join, answers right, the turn passes on, the entry kept is the one walked after the reset', { timeout: 240_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(2 * MB), HUGINN_APPD_GRAPH_CACHE_BYTES: '1' });
  const dir = tmp();
  const A = store(dir, 401, 2 * MB, [512 * KB]);
  const B = store(dir, 402, 2 * MB, [512 * KB]);
  const C = store(dir, 403, 2 * MB, [512 * KB]);
  const tinies = Array.from({ length: 30 }, (_, i) => store(dir, 410 + i, 64 * KB, [], 4 * KB));
  const wantA = await lone(A);
  const wantB = await lone(B);
  const wantC = await lone(C);
  let began = null;
  const first = new Promise((r) => { began = r; });
  const w = watchReads([...A.files, ...B.files], async (file, a, when) => { if (when === 'before' && file === A.file) began(); });
  let got;
  try {
    const pA1 = g(lib, A);
    await first;                                   // A holds the turn
    const pB1 = o(lib, B);                         // B waits for it
    for (const s of tinies) await o(lib, s);       // A's and B's entries leave the cache
    const pA2 = o(lib, A);                         // joined through the walks under way
    const pB2 = g(lib, B);
    lib.resetCache();
    const pA3 = g(lib, A);                         // after the reset: a walk of its own
    got = await Promise.all([pA1, pB1, pA2, pB2, pA3]);
  } finally { w.restore(); }
  assert.deepStrictEqual(got, [wantA.graph, wantB.overview, wantA.overview, wantB.graph, wantA.graph]);
  const fa = sizeOfAll(A);
  const fb = sizeOfAll(B);
  t.diagnostic(`read A ${mb(w.of(A.files))} MB (files ${mb(fa)} MB), B ${mb(w.of(B.files))} MB (files ${mb(fb)} MB)`);
  assert.ok(w.of(B.files) <= 1.1 * fb + 64 * KB, 'B, let go by the cache mid-walk and asked again, is walked once');
  assert.ok(w.of(A.files) <= 2.2 * fa + 128 * KB, 'A: once before the reset and once after, no more');
  const pC = g(lib, C);
  assert.ok(await within(pC, 30_000), 'the turn passes on: C, cold, is answered');
  assert.deepStrictEqual(await pC, wantC.graph);
  const added = grow(A, 'x4');
  const w2 = watchReads(A.files);
  let a4;
  try { a4 = await g(lib, A); } finally { w2.restore(); }
  t.diagnostic(`A grown by ${added} bytes: read ${w2.total()} bytes`);
  assert.ok(w2.total() <= added + 16 * KB, 'A is warm: only the new bytes are read');
  assert.deepStrictEqual(a4, (await lone(A)).graph);
});

// ------------------------------------------------------------------ 5

test('5 GUARD: two cold sessions with warm walks beside them: one cold walk reads at a time, the reads stay under the budget, warm walks are never held behind the turn, a small cold session never waits', { timeout: 240_000 }, async (t) => {
  const BPS = 2 * MB;
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(BPS) });
  const dir = tmp();
  const A = store(dir, 501, 4 * MB, [2 * MB, 2 * MB]);
  const B = store(dir, 502, 4 * MB, [2 * MB, 2 * MB]);
  const W = store(dir, 503, 2 * MB, [512 * KB]);
  const S = store(dir, 504, 400 * KB, [200 * KB], 10 * KB);
  const wantA = await lone(A);
  const wantB = await lone(B);
  const wantS = await lone(S);
  await g(lib, W);                                 // walked once (cold, paced): warm from here on
  const coldFiles = [...A.files, ...B.files];
  let began = null;
  const first = new Promise((r) => { began = r; });
  const w = watchReads([...coldFiles, ...W.files], async (file, a, when) => { if (when === 'before' && coldFiles.includes(file)) began(); });
  const warm = [];
  let sTook = -1;
  let both;
  try {
    both = Promise.all([g(lib, A), g(lib, B)]);
    let done = false;
    both.then(() => { done = true; }, () => { done = true; });
    await first;
    const ts = performance.now();
    const s = await o(lib, S);
    sTook = performance.now() - ts;
    assert.deepStrictEqual(s, wantS.overview);
    for (let i = 0; !done; i++) {
      grow(W, `w5n${i}`);
      const tw = performance.now();
      await g(lib, W);
      warm.push(performance.now() - tw);
      await sleep(150);
    }
    assert.deepStrictEqual(await both, [wantA.graph, wantB.graph]);
  } finally { w.restore(); }
  t.diagnostic(`small cold session answered in ${Math.round(sTook)} ms; ${warm.length} warm walks, slowest ${Math.round(Math.max(...warm))} ms`);
  assert.ok(sTook < 2000, 'a session under COLD_MIN never waits for the turn');
  assert.ok(warm.length >= 3 && Math.max(...warm) < 2000, 'warm walks are never held behind the turn');
  const span = (files) => {
    const r = w.log.filter((e) => files.includes(e.file));
    return [Math.min(...r.map((e) => e.t0)), Math.max(...r.map((e) => e.t1))];
  };
  const [a0, a1] = span(A.files);
  const [b0, b1] = span(B.files);
  assert.ok(a1 <= b0 || b1 <= a0, 'the two cold walks never read at the same time');
  const t0 = Math.min(a0, b0);
  const t1 = Math.max(a1, b1);
  const read = w.log.filter((e) => e.t0 >= t0 && e.t1 <= t1).reduce((n, e) => n + e.bytes, 0);
  const allowed = ((BPS * (t1 - t0)) / 1000) * 1.1 + 2 * STEP;
  t.diagnostic(`read ${mb(read)} MB (warm included) in ${Math.round(t1 - t0)} ms: ${mb(read / ((t1 - t0) / 1000))} MB/s against ${mb(BPS)} MB/s`);
  assert.ok(read <= allowed, `the reads stay under the budget (${mb(read)} MB, allowed ${mb(allowed)} MB)`);
});

// ------------------------------------------------------------------ 6

test('6 FINDING: a cold session of many small agents reads each agent twice (its task head, then its steps) and the budget counts the steps only: it reads about twice what the budget pays for', { timeout: 180_000 }, async (t) => {
  const BPS = MB;
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(BPS) });
  const dir = tmp();
  const X = store(dir, 601, 64 * KB, Array.from({ length: 40 }, () => 56 * KB), 8 * KB);
  const want = await lone(X);
  agentsLib.resetAgentCaches();                     // as after a restart: no task head remembered
  const files = sizeOfAll(X);
  const w = watchReads(X.files);
  const t0 = performance.now();
  let got;
  try { got = await g(lib, X); } finally { w.restore(); }
  const secs = (performance.now() - t0) / 1000;
  const read = w.total();
  t.diagnostic(`files ${mb(files)} MB, read ${mb(read)} MB (${(read / files).toFixed(2)}x) in ${secs.toFixed(2)} s: ${mb(read / secs)} MB/s against a budget of ${mb(BPS)} MB/s`);
  assert.deepStrictEqual(got, want.graph);
  assert.ok(read <= 1.15 * files + 64 * KB, `a cold walk reads what its budget pays for (it read ${(read / files).toFixed(2)}x the bytes its budget counts)`);
});

// ------------------------------------------------------------------ 7

test('7 GUARD: ten callers of one cold session (/graph, /overview, the dashboard) during its paced walk: one walk, every answer a lone walk\'s; a caller after it reads only the new bytes', { timeout: 180_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(4 * MB) });
  const dir = tmp();
  const J = store(dir, 701, 3 * MB, [MB, MB]);
  const want = await lone(J);
  const files = sizeOfAll(J);
  let began = null;
  const first = new Promise((r) => { began = r; });
  const w = watchReads(J.files, async (file, a, when) => { if (when === 'before') began(); });
  const dash = dashboard(lib, [member(J)], 200);
  const answers = [];
  try {
    answers.push(['graph', g(lib, J)]);
    await first;
    for (const k of ['overview', 'dashboard', 'graph', 'overview', 'graph', 'dashboard', 'overview', 'graph', 'overview']) {
      await sleep(50);
      if (k === 'graph') answers.push([k, g(lib, J)]);
      else if (k === 'overview') answers.push([k, o(lib, J)]);
      else await dash();
    }
    for (const [k, p] of answers) assert.deepStrictEqual(await p, k === 'graph' ? want.graph : want.overview, `a ${k} caller's answer`);
    let landed = false;
    for (let i = 0; i < 100 && !landed; i++) {
      const { rows } = await dash();
      landed = !rows[0].pending && !!rows[0].overview;
      if (!landed) await sleep(100);
    }
    assert.ok(landed, 'the dashboard\'s member lands');
  } finally { w.restore(); }
  t.diagnostic(`ten callers: read ${mb(w.total())} MB of ${mb(files)} MB`);
  assert.ok(w.total() <= 1.1 * files + 64 * KB, 'one walk');
  const added = grow(J, 'x7');
  const w2 = watchReads(J.files);
  let late;
  try { late = await g(lib, J); } finally { w2.restore(); }
  t.diagnostic(`grown by ${added} bytes: the caller after the walk read ${w2.total()} bytes`);
  assert.ok(w2.total() <= added + 16 * KB, 'a caller after the walk reads only the new bytes');
  assert.deepStrictEqual(late, (await lone(J)).graph);
});

// ------------------------------------------------------------------ 8

test('8 FINDING (measured): sixty sessions walked into a cache bounded at 2 MB by its estimate: the heap the kept entries really hold stays within half again of the bound', { timeout: 300_000 }, async (t) => {
  const BOUND = 2 * MB;
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(2 ** 40), HUGINN_APPD_GRAPH_CACHE_BYTES: String(BOUND) });
  const dir = tmp();
  const ss = Array.from({ length: 60 }, (_, i) => store(dir, 800 + i, 60 * KB, Array.from({ length: 10 }, () => 10 * KB), KB));
  const h0 = heapNow();
  for (const s of ss) await o(lib, s);
  // The entries kept are the newest: asked again newest first, they read nothing, and the first let go reads its all.
  let kept = 0;
  let firstGone = 0;
  for (let i = ss.length - 1; i >= 0; i--) {
    const w = watchReads(ss[i].files);
    try { await o(lib, ss[i]); } finally { w.restore(); }
    if (w.total() > 0) { firstGone = w.total(); break; }
    kept += 1;
  }
  const h1 = heapNow();
  agentdir.resetAgentDirs();
  const h2 = heapNow();
  lib.resetCache();
  const h3 = heapNow();
  const real = h2 - h3;
  t.diagnostic(`kept ${kept} of 60 under a ${mb(BOUND)} MB estimate (${(BOUND / Math.max(kept, 1) / KB).toFixed(1)} KB each by the estimate); the first let go read ${firstGone} bytes again; heap held by the kept entries ${mb(real)} MB (${(real / Math.max(kept, 1) / KB).toFixed(1)} KB each, ${(real / BOUND).toFixed(2)}x the bound); agent listings ${mb(h1 - h2)} MB; growth from the walks ${mb(h1 - h0)} MB`);
  assert.ok(kept > 24 && kept < 60, `the weight bound decides what is kept (kept ${kept})`);
  // 1.5x, not 2x: measured 1.87x at first, and a 2x line sat inside the heap's noise.
  assert.ok(real <= 1.5 * BOUND, `the heap held stays near the bound (${mb(real)} MB for a ${mb(BOUND)} MB bound)`);
});

// ------------------------------------------------------------------ 9

test('9 GUARD (measured): the shape of a 7.5 GB history (3,149 agents): its entry\'s estimate against the heap it holds, and whether it alone pushes the other entries out', { timeout: 600_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(2 ** 40) });   // the default bound, 256 MB
  const dir = tmp();
  const AGENTS = 3149;
  const tinies = Array.from({ length: 30 }, (_, i) => store(dir, 910 + i, 16 * KB, [], 4 * KB));
  const G = store(dir, 900, 256 * KB, Array.from({ length: AGENTS }, () => 3 * KB), KB);   // two requests per agent
  for (const s of tinies) await o(lib, s);
  agentsLib.resetAgentCaches();
  const hA = heapNow();
  const t0 = performance.now();
  const ov = await o(lib, G);
  const secs = (performance.now() - t0) / 1000;
  assert.ok(ov, 'G answers');
  const hB = heapNow();
  agentdir.resetAgentDirs();
  const hC = heapNow();
  agentsLib.resetAgentCaches();
  const hD = heapNow();
  // weightOf's own figures for an agent: AGENT_BYTES (1024) and a key (96) per request seen.
  const estAgent = 1024 + 2 * 96;
  const realAgent = (hD - hA) / AGENTS;   // G's cache entry, its parent's few hundred lines included
  let readAgain = 0;
  for (const s of tinies) {
    const w = watchReads(s.files);
    try { await o(lib, s); } finally { w.restore(); }
    readAgain += w.total();
  }
  t.diagnostic(`walked in ${secs.toFixed(1)} s; heap growth ${mb(hB - hA)} MB: agent listing ${mb(hB - hC)} MB, remembered agent facts ${mb(hC - hD)} MB, the cache entry ${mb(hD - hA)} MB = ${realAgent.toFixed(0)} bytes an agent against ${estAgent} estimated (${(realAgent / estAgent).toFixed(2)}x); SNAP_MAX ${agentdir.SNAP_MAX}`);
  assert.strictEqual(readAgain, 0, 'G alone does not push the thirty other entries out');
  assert.ok(realAgent <= 2 * estAgent, `an agent's heap stays within twice its estimate (${realAgent.toFixed(0)} bytes against ${estAgent})`);
});

// ------------------------------------------------------------------ 10

test('10 FINDING: an entry walked once, then grown by more than COLD_MIN while no one asked (a fan-out nobody watched): its next walk reads it all unpaced, with no turn and no budget', { timeout: 180_000 }, async (t) => {
  const BPS = MB;
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(BPS) });
  const dir = tmp();
  const H = store(dir, 1001, 256 * KB, [128 * KB], 8 * KB);   // under COLD_MIN: walked at once, warm from then on
  await g(lib, H);
  const more = [];
  for (let k = 0; k < 8; k++) {
    const f = path.join(H.sub, `agent-${aidOf(1001, 100 + k)}.jsonl`);
    fs.writeFileSync(f, agentText(`h1001x${k}`, 512 * KB, 8 * KB));
    more.push(f);
  }
  fs.appendFileSync(H.file, lines('p1001more', MB, { from: 5001, each: 8 * KB }));
  const grown = { ...H, agentFiles: [...H.agentFiles, ...more], files: [...H.files, ...more] };
  const want = await lone(grown);
  const w = watchReads(grown.files);
  const t0 = performance.now();
  let got;
  try { got = await g(lib, grown); } finally { w.restore(); }
  const secs = (performance.now() - t0) / 1000;
  const read = w.total();
  t.diagnostic(`the warm entry's next walk read ${mb(read)} MB in ${secs.toFixed(2)} s: ${mb(read / secs)} MB/s against a cold budget of ${mb(BPS)} MB/s`);
  assert.deepStrictEqual(got, want.graph);
  assert.ok(read > 4 * MB, 'the new bytes were read');
  assert.ok(secs >= (0.8 * read) / BPS, `more than COLD_MIN to read is paced, warm entry or not (${mb(read)} MB took ${secs.toFixed(2)} s; the budget asks ${((0.8 * read) / BPS).toFixed(2)} s or more)`);
});
