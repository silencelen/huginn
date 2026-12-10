'use strict';
// Cold walks (2026-12-09). After a daemon restart a project's dashboard walked a
// member with gigabytes of agent transcripts from byte zero, at the disk's full
// speed, for about two hours: every synchronous file call left on the loop waited
// behind those reads (holds of 4-66 s). And the graph cache, an LRU of 24 sessions,
// let a big session go and paid the whole walk again, a second time over when a
// caller came while the first walk still ran on the entry it had let go.
//
//   (a) two cold big sessions and a dashboard: one cold walk reads at a time, and
//       the reads stay under the byte budget (bytes counted over time);
//   (b) one cold session asked by the dashboard and by /graph, thirty other
//       sessions walked meanwhile: one walk (with the cache as it is, and with a
//       cache bounded at its old count, which lets the entry go mid-walk);
//   (c) thirty sessions walked, then the first asked again: still warm, only the
//       new bytes read;
//   (d) every answer a lone, unpaced walk's;
//   (e) a cheap route answers under 100 ms throughout (a GUARD: it was green before
//       the change too; a test box has no disk for the walks to saturate).
//
// The knobs are read once, when the library loads, so they are set first: here a
// walk is cold past 4 MB (the daemon's default is far higher) and reads 16 MB a
// second. No daemon is started: the dashboard is the daemon's own projectRollup and
// sharedOverview, lifted out of its source and run here.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const { performance } = require('node:perf_hooks');

const MB = 1024 * 1024;
const KB = 1024;
const STEP = 2 * MB;
const COLD_MIN = 4 * MB;
const BPS = 16 * MB;
process.env.HUGINN_APPD_COLDWALK_MIN = String(COLD_MIN);
process.env.HUGINN_APPD_COLDWALK_BPS = String(BPS);
delete process.env.HUGINN_APPD_GRAPH_CACHE_BYTES;

const LIB = path.join(__dirname, '..', 'lib', 'sessiongraph');
const sg = require(LIB);
const projectsLib = require('../lib/projects');
const { lift } = require('./lift-appd');

/** Another instance of the library, loaded with `env` set (its knobs are read at load). */
function freshLib(env) {
  const saved = {};
  for (const [k, v] of Object.entries(env)) { saved[k] = process.env[k]; process.env[k] = v; }
  const id = require.resolve(LIB);
  const kept = require.cache[id];
  delete require.cache[id];
  try { return require(LIB); } finally {
    require.cache[id] = kept;
    for (const [k, v] of Object.entries(saved)) { if (v === undefined) delete process.env[k]; else process.env[k] = v; }
  }
}
/** Never cold: the lone, unpaced walk every answer is held to. */
const free = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(2 ** 40) });
/** A graph cache bounded by its old count alone: past 24 sessions the least recent entry goes. */
const tight = freshLib({ HUGINN_APPD_GRAPH_CACHE_BYTES: '1' });

const scratch = [];
after(() => { for (const d of scratch) fs.rmSync(d, { recursive: true, force: true }); });
function tmp() { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'coldwalk-')); scratch.push(d); return d; }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const T0 = Date.parse('2026-12-09T10:00:00.000Z');
const NOW = T0 + 10_000_000;
const iso = (s) => new Date(T0 + s * 1000).toISOString();
const sidOf = (n) => `0a1b2c3d-0000-4000-8000-${String(n).padStart(12, '0')}`;
const aidOf = (n, k) => `a${String(n * 10 + k).padStart(16, '0')}`;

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

function agentText(tag, bytes) {
  const head = JSON.stringify({
    type: 'user', isSidechain: true, agentId: tag, timestamp: iso(0), uuid: `${tag}-task`,
    message: { role: 'user', content: `Task ${tag}` },
  });
  return head + '\n' + lines(tag, bytes, { side: true, from: 1 });
}

/** A session `n` under `dir`: a parent of `parent` bytes and `agents.length` agents of the sizes given. */
function store(dir, n, parent, agents = []) {
  const sid = sidOf(n);
  const file = path.join(dir, `${sid}.jsonl`);
  fs.writeFileSync(file, lines(`p${n}`, parent));
  const sub = path.join(dir, sid, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  const agentFiles = agents.map((bytes, k) => {
    const id = aidOf(n, k);
    const f = path.join(sub, `agent-${id}.jsonl`);
    fs.writeFileSync(f, agentText(`g${n}x${k}`, bytes));
    fs.writeFileSync(path.join(sub, `agent-${id}.meta.json`), JSON.stringify({ agentType: 'general-purpose', description: `Check ${id}`, spawnDepth: 1 }));
    return f;
  });
  return { name: `m${n}`, sid, file, agentFiles, files: [file, ...agentFiles] };
}
const big = (dir, n) => store(dir, n, 6 * MB, [4 * MB, 4 * MB]);          // 14 MB: cold here
const small = (dir, n) => store(dir, n, 300 * KB, [300 * KB, 300 * KB]);  // under a megabyte
const tiny = (dir, n) => store(dir, n, 64 * KB);
const member = (s) => ({ name: s.name, sessionId: s.sid, transcript: s.file });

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

/** Grows `s`: a line on its parent and one on its first agent. The bytes added. */
function grow(s, tag) {
  const p = lines(`${tag}p`, 10 * KB, { from: 9001 });
  const a = lines(`${tag}a`, 10 * KB, { side: true, from: 9001 });
  fs.appendFileSync(s.file, p);
  fs.appendFileSync(s.agentFiles[0], a);
  return Buffer.byteLength(p) + Buffer.byteLength(a);
}

// ------------------------------------------------------------------ a + d + e

test('a + d + e: two cold big sessions and a dashboard: one cold walk reads at a time, under the byte budget; warm walks are not held; every answer a lone walk\'s; a cheap route answers throughout', { timeout: 300_000 }, async (t) => {
  const dir = tmp();
  const A = big(dir, 1);
  const B = big(dir, 2);
  const S = small(dir, 3);
  const W = small(dir, 4);
  const want = new Map();
  for (const s of [A, B, S]) want.set(s.sid, await lone(s));

  const marker = path.join(dir, 'marker');
  fs.writeFileSync(marker, 'x');
  const server = http.createServer((req, res) => { fs.statSync(marker); res.end('{"ok":true}'); });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  const { port } = server.address();
  const ask = () => new Promise((resolve, reject) => {
    const t0 = performance.now();
    http.get({ host: '127.0.0.1', port, path: '/' }, (res) => { res.resume(); res.on('end', () => resolve(performance.now() - t0)); })
      .on('error', reject);
  });
  const probe = async (until) => {
    let worst = 0;
    let n = 0;
    while (!until()) { worst = Math.max(worst, await ask()); n++; await sleep(20); }
    return { worst, n };
  };

  let base;
  let live;
  let warmMs = null;
  let warmWhileCold = false;
  const polls = [];
  const w = watchReads([...A.files, ...B.files]);
  try {
    const quietUntil = Date.now() + 500;
    base = await probe(() => Date.now() > quietUntil);   // the box's own noise, nothing walking
    sg.resetCache();
    await g(sg, W);                                      // W is warm before the restart's cold walks begin
    let done = false;
    const probing = probe(() => done);
    try {
      const poll = dashboard(sg, [A, B, S].map(member), 150);
      const t0 = performance.now();
      polls.push({ ms: 0, ...(await poll()) });
      polls[0].ms = performance.now() - t0;
      // A warm walk while the cold ones run: it reads only its new bytes, and waits for no cold walk.
      grow(W, 'w1');
      const tw = performance.now();
      await g(sg, W);
      warmMs = performance.now() - tw;
      warmWhileCold = (await poll()).pending > 0;
      for (const t1 = Date.now(); polls[polls.length - 1].pending > 0;) {
        if (Date.now() - t1 > 240_000) assert.fail('the dashboard never landed its members');
        await sleep(100);
        polls.push(await poll());
      }
    } finally { done = true; }
    live = await probing;
  } finally { w.restore(); server.close(); }

  // (a) one cold walk reads at a time: every read of one session's files ends before the other's first begins.
  const span = (s) => {
    const es = w.log.filter((e) => s.files.includes(e.file));
    return { from: Math.min(...es.map((e) => e.t0)), to: Math.max(...es.map((e) => e.t1)), n: es.length };
  };
  const a = span(A);
  const b = span(B);
  t.diagnostic(`A read from ${a.from.toFixed(0)} to ${a.to.toFixed(0)} ms (${a.n} reads), B from ${b.from.toFixed(0)} to ${b.to.toFixed(0)} ms (${b.n} reads)`);
  assert.ok(a.n > 0 && b.n > 0, 'both sessions were read');
  assert.ok(a.to <= b.from || b.to <= a.from, `the two cold walks read at the same time: A ${a.from.toFixed(0)}-${a.to.toFixed(0)} ms, B ${b.from.toFixed(0)}-${b.to.toFixed(0)} ms`);

  // (a) the read rate stays under the budget: by any moment, at most what the budget paid since the first read, and one step.
  const start = Math.min(a.from, b.from);
  let sum = 0;
  let worst = -Infinity;
  for (const e of [...w.log].sort((x, y) => x.t1 - y.t1)) {
    sum += e.bytes;
    worst = Math.max(worst, sum - (BPS * (e.t1 - start + 5)) / 1000);
  }
  const elapsed = Math.max(a.to, b.to) - start;
  t.diagnostic(`${(sum / MB).toFixed(1)} MB read in ${elapsed.toFixed(0)} ms (${(sum / MB / (elapsed / 1000)).toFixed(1)} MB/s; budget ${BPS / MB} MB/s); most ahead of the budget: ${(worst / KB).toFixed(0)} KB`);
  assert.ok(worst <= STEP + 256 * KB, `the cold walks read ${(worst / KB).toFixed(0)} KB more than the budget had paid for`);

  // The dashboard kept answering at its cap, the cold members pending; the small one landed while they still were.
  t.diagnostic(`first dashboard answer in ${polls[0].ms.toFixed(0)} ms, pending ${polls[0].pending}; ${polls.length} polls in all`);
  assert.ok(polls[0].ms < 150 + 1000, `the first dashboard answer took ${polls[0].ms.toFixed(0)} ms`);
  assert.ok(polls[0].pending >= 2, 'the cold members were pending at the cap');
  const early = polls.find((p) => p.pending > 0 && p.rows.some((r) => r.sessionId === S.sid && !r.pending && r.overview));
  assert.ok(early, 'the small member landed only once the cold ones had: it waited for a cold walk');

  // Warm walks are not held back by the cold ones.
  t.diagnostic(`a warm walk took ${warmMs.toFixed(0)} ms while the cold walks ${warmWhileCold ? 'still ran' : 'had finished'}`);
  assert.ok(warmMs < 1000, `a warm walk took ${warmMs.toFixed(0)} ms beside the cold ones`);

  // (d) every answer a lone, unpaced walk's.
  const last = polls[polls.length - 1];
  for (const s of [A, B, S]) {
    const row = last.rows.find((r) => r.sessionId === s.sid);
    assert.ok(row && row.overview && !row.pending, `${s.name} landed`);
    assert.ok(row.overview.totals && row.overview.totals.tokens, `${s.name}: the overview has its tokens`);
    assert.deepStrictEqual(row.overview.totals.tokens, want.get(s.sid).overview.totals.tokens, `${s.name}: the dashboard's tokens`);
    assert.deepStrictEqual(row.overview.cursor, want.get(s.sid).overview.cursor, `${s.name}: the dashboard's cursor`);
    assert.deepStrictEqual(await g(sg, s), want.get(s.sid).graph, `${s.name}: the graph`);
    assert.deepStrictEqual(await o(sg, s), want.get(s.sid).overview, `${s.name}: the overview`);
  }

  // (e, a guard) a cheap route answered under 100 ms throughout (beyond the box's own noise).
  t.diagnostic(`cheap route: worst ${live.worst.toFixed(1)} ms over ${live.n} asks while walking; ${base.worst.toFixed(1)} ms over ${base.n} with nothing walking`);
  assert.ok(live.n >= 5, 'the route was asked throughout');
  assert.ok(live.worst < 100 + base.worst, `a cheap route took ${live.worst.toFixed(0)} ms while the cold walks ran`);
});

// ------------------------------------------------------------------ b + d

test('b + d: one cold session asked by the dashboard and by /graph, thirty other sessions walked meanwhile: one walk, every answer a lone walk\'s', { timeout: 300_000 }, async (t) => {
  for (const [name, lib] of [['the cache as it is', sg], ['a cache bounded at its old count', tight]]) {
    const dir = tmp();
    const A = big(dir, 10);
    const others = Array.from({ length: 30 }, (_, i) => tiny(dir, 100 + i));
    const want = await lone(A);
    lib.resetCache();
    let graphAsk = null;
    let evicting = false;
    const w = watchReads(A.files, async (f, a, when) => {
      if (when !== 'after' || evicting) return;
      evicting = true;
      for (const s of others) await o(lib, s);   // the rest of the daemon's polls, while the walk runs
      graphAsk = g(lib, A);                        // then /graph asks for the same session
    });
    let res;
    let graph;
    try {
      const poll = dashboard(lib, [member(A)], 120_000);
      res = await poll();
      assert.ok(graphAsk, `${name}: /graph asked while the dashboard's walk ran`);
      graph = await graphAsk;
    } finally { w.restore(); }
    const read = w.total();
    t.diagnostic(`${name}: a lone walk reads ${want.bytes} bytes; the dashboard and /graph together read ${read}`);
    assert.ok(read <= want.bytes + A.files.length * 64 * KB, `${name}: ${read} bytes read where one walk reads ${want.bytes}: a second walk`);
    assert.deepStrictEqual(graph, want.graph, `${name}: /graph answers a lone walk's graph`);
    const row = res.rows[0];
    assert.ok(row && row.overview && !row.pending, `${name}: the dashboard landed it`);
    assert.deepStrictEqual(row.overview.totals.tokens, want.overview.totals.tokens, `${name}: the dashboard's tokens`);
    assert.deepStrictEqual(await o(lib, A), want.overview, `${name}: the overview after`);
  }
});

// ------------------------------------------------------------------ c

test('c: thirty sessions walked, then the first asked again: still warm, only the new bytes are read', { timeout: 120_000 }, async (t) => {
  const dir = tmp();
  const ss = Array.from({ length: 30 }, (_, i) => small(dir, 200 + i));
  sg.resetCache();
  for (const s of ss) await g(sg, s);
  const added = grow(ss[0], 'c');
  const w = watchReads(ss[0].files);
  let got;
  try { got = await g(sg, ss[0]); } finally { w.restore(); }
  const want = await lone(ss[0]);
  t.diagnostic(`${added} bytes added; the walk after thirty others read ${w.total()} (a cold walk reads ${want.bytes})`);
  assert.deepStrictEqual(got, want.graph, 'the answer is a lone walk\'s');
  assert.ok(w.total() <= added + 64 * KB, `the first of thirty sessions read ${w.total()} bytes for ${added} new ones: it was walked cold again`);
});

test('c (guard): the cache stays bounded: past its byte bound and its 24 sessions, the least recent entry goes', { timeout: 120_000 }, async () => {
  const dir = tmp();
  const ss = Array.from({ length: 30 }, (_, i) => small(dir, 300 + i));
  tight.resetCache();
  for (const s of ss) await g(tight, s);
  grow(ss[0], 'cg');
  const w = watchReads(ss[0].files);
  let got;
  try { got = await g(tight, ss[0]); } finally { w.restore(); }
  const want = await lone(ss[0]);
  assert.deepStrictEqual(got, want.graph);
  assert.ok(w.total() >= want.bytes - 64 * KB, `read ${w.total()} of ${want.bytes}: the entry was kept past the bound`);
});

// ------------------------------------------------------------------ the fix round
//
//   (f) the turn is a lease: while reads hang, at most one new cold walk starts per
//       lease, and a walk whose stuck read comes back reads on only once it has the
//       turn again (never beside the walk that has it);
//   (g) an agent's task head is the bytes its first step read: a first line longer
//       than a head chunk, and one past the most a head is read to, are read once,
//       and the task is the one the sync walk reads from the file;
//   (h) the dashboard asks the small and warm members first; the rows stay in
//       member order.

const agentsLib = require('../lib/agents');

test('f: the turn is a lease: one new cold walk per lease while reads hang, and a stuck walk reads on only once it has the turn again', { timeout: 120_000 }, async (t) => {
  const LEASE = 300;
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(2 * MB), HUGINN_APPD_COLDWALK_LEASE_MS: String(LEASE) });
  const dir = tmp();
  const [A, B, C] = [1101, 1102, 1103].map((n) => store(dir, n, 2 * MB, [512 * KB]));
  const want = new Map();
  for (const s of [A, B, C]) want.set(s.sid, (await lone(s)).graph);
  const gates = new Map();
  const stuckAt = new Map();
  let aStuck = null;
  const aIsStuck = new Promise((r) => { aStuck = r; });
  let cBegan = null;
  const cReads = new Promise((r) => { cBegan = r; });
  // A's and B's first reads sit in the kernel until released; C's first read releases A.
  const w = watchReads([A.file, B.file, C.file], async (file, a, when) => {
    if (file === C.file) { if (when === 'after') cBegan(); return; }
    if (when !== 'before' || stuckAt.has(file)) return;
    stuckAt.set(file, performance.now());
    if (file === A.file) aStuck();
    await new Promise((r) => gates.set(file, r));
  });
  const settle = (p) => p.then((v) => ({ v }), (e) => ({ e }));
  let pA;
  let pB;
  let pC;
  try {
    pA = settle(g(lib, A));
    await aIsStuck;
    pB = settle(g(lib, B));
    await sleep(50);
    pC = settle(g(lib, C));
    await cReads;
    gates.get(A.file)();
    const rC = await pC;
    assert.ifError(rC.e);
    assert.deepStrictEqual(rC.v, want.get(C.sid), 'C is answered while B\'s read hangs');
    const rA = await pA;
    assert.ifError(rA.e);
    assert.deepStrictEqual(rA.v, want.get(A.sid));
    gates.get(B.file)();
    const rB = await pB;
    assert.ifError(rB.e);
    assert.deepStrictEqual(rB.v, want.get(B.sid));
  } finally {
    for (const r of gates.values()) r();
    w.restore();
  }
  const t0 = stuckAt.get(A.file);
  const firstRead = (f) => Math.min(...w.log.filter((e) => e.file === f).map((e) => e.t0));
  const bAfter = stuckAt.get(B.file) - t0;
  const cAfter = firstRead(C.file) - t0;
  const cEnd = Math.max(...w.log.filter((e) => e.file === C.file).map((e) => e.t1));
  const aLater = w.log.filter((e) => e.file === A.file).slice(1);
  t.diagnostic(`B began ${Math.round(bAfter)} ms and C ${Math.round(cAfter)} ms after A's read hung (lease ${LEASE} ms); A read on ${aLater.length ? Math.round(Math.min(...aLater.map((e) => e.t0)) - cEnd) : '-'} ms after C's last read`);
  assert.ok(bAfter >= LEASE - 100, `B waits out A's lease (${Math.round(bAfter)} ms)`);
  assert.ok(cAfter >= 2 * LEASE - 100, `at most one new cold walk per lease: C waits out B's too (${Math.round(cAfter)} ms)`);
  assert.ok(aLater.length > 0, 'A read on after its read came back');
  for (const e of aLater) assert.ok(e.t0 >= cEnd, 'A reads on only once it has the turn again, never beside C');
});

test('g: an agent\'s task head is the bytes its first step read: a first line past a head chunk, and one past the most a head is read to, are read once; the task is the sync walk\'s', { timeout: 120_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(2 ** 40) });
  const dir = tmp();
  const L = store(dir, 1201, 64 * KB, [128 * KB, 128 * KB, 128 * KB]);
  const headLine = (tag, words) => JSON.stringify({
    type: 'user', isSidechain: true, agentId: tag, timestamp: iso(0), uuid: `${tag}-task`,
    message: { role: 'user', content: `Task ${tag} ${'word '.repeat(words)}` },
  });
  fs.writeFileSync(L.agentFiles[0], `${headLine('g1201x0', 40_000)}\n${lines('g1201x0', 128 * KB, { side: true, from: 1 })}`);    // 200 KB
  fs.writeFileSync(L.agentFiles[1], `${headLine('g1201x1', 250_000)}\n${lines('g1201x1', 128 * KB, { side: true, from: 1 })}`);   // 1.25 MB
  const files = L.files.reduce((n, f) => n + fs.statSync(f).size, 0);
  agentsLib.resetAgentCaches();
  const w = watchReads(L.files);
  let got;
  try { got = await g(lib, L); } finally { w.restore(); }
  agentsLib.resetAgentCaches();
  free.resetCache();
  const want = free.sessionGraph(L.file, L.sid, { now: NOW });
  free.resetCache();
  t.diagnostic(`files ${files} bytes, read ${w.total()} (${(w.total() / files).toFixed(2)}x)`);
  assert.deepStrictEqual(got, want, 'the async walk\'s graph is the sync walk\'s, tasks included');
  assert.ok(w.total() <= files + 64 * KB, `each agent read once (${w.total()} of ${files} bytes)`);
});

test('h: the dashboard asks the small and warm members first; the rows stay in member order', async () => {
  const sizes = { b1: 900, b2: 800, w: 1000, s: 50, b3: 700 };
  const members = Object.keys(sizes).map((k) => ({ name: k, sessionId: `sid-${k}`, transcript: `/t/${k}.jsonl` }));
  const cache = new Map([['sid-w', { size: 990, agentBytes: 0, file: '/t/w.jsonl', overview: null }]]);
  const asked = [];
  const { rows, pending } = await projectsLib.rollupMembersConcurrent(members, {
    cache: { get: (k) => cache.get(k), set: (k, v) => cache.set(k, v) },
    sizeOf: (f) => sizes[path.basename(f, '.jsonl')],
    agentBytesOf: () => 0,
    overview: async (file, id) => { asked.push(id); return { id }; },
    limit: 1,
  });
  assert.deepStrictEqual(asked, ['sid-w', 'sid-s', 'sid-b3', 'sid-b2', 'sid-b1'], 'by what each has left to read');
  assert.deepStrictEqual(rows.map((r) => [r.name, r.overview && r.overview.id]), Object.keys(sizes).map((k) => [k, `sid-${k}`]));
  assert.strictEqual(pending, 0);
});

// ------------------------------------------------------------------ i, j: inside a long line

test('i: a cold walk reads a line longer than a step (a big tool result) at its budget, piece by piece, and answers as a lone walk', { timeout: 120_000 }, async (t) => {
  const rate = 4 * MB;
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(rate) });
  const dir = tmp();
  const L = store(dir, 9101, 64 * KB);
  // One line of 12 MB (seven pieces of a step), then a few turns.
  fs.writeFileSync(L.file, `${userLine('p9101', 0, 12 * MB)}\n${lines('p9101', 256 * KB, { from: 1 })}`);
  const want = await lone(L);
  const w = watchReads(L.files);
  let got;
  try { got = await g(lib, L); } finally { w.restore(); lib.resetCache(); }
  const bytes = w.total();
  const span = Math.max(...w.log.map((e) => e.t1)) - Math.min(...w.log.map((e) => e.t0));
  t.diagnostic(`read ${bytes} bytes in ${w.log.length} reads over ${Math.round(span)} ms (the budget pays ${Math.round((rate * span) / 1000)})`);
  assert.deepStrictEqual(got, want.graph, 'the lone walk\'s graph');
  assert.ok(bytes <= (rate * span) / 1000 + 2 * STEP, `read ${bytes} bytes in ${Math.round(span)} ms at a budget of ${rate} a second: the pieces of one line are paced as steps are`);
});

test('j (guard): a parent and an agent that end inside an unfinished record longer than COLD_MIN: the cold walk ends, reads no more than a lone walk, and answers as one', { timeout: 120_000 }, async (t) => {
  const lib = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(MB), HUGINN_APPD_COLDWALK_BPS: String(64 * MB) });
  const dir = tmp();
  const U = store(dir, 9201, 512 * KB, [256 * KB]);
  // Both end inside a 3 MB record still being written: no newline after it.
  const open = (tag) => userLine(tag, 9999, 3 * MB).slice(0, 3 * MB);
  fs.appendFileSync(U.file, open('p9201'));
  fs.appendFileSync(U.agentFiles[0], open('g9201x0'));
  const want = await lone(U);
  const w = watchReads(U.files);
  let timer;
  let got;
  try {
    const late = new Promise((r) => { timer = setTimeout(() => r('late'), 60_000); });
    got = await Promise.race([g(lib, U), late]);
  } finally { clearTimeout(timer); w.restore(); lib.resetCache(); }
  t.diagnostic(`read ${w.total()} bytes, a lone walk ${want.bytes}`);
  assert.notStrictEqual(got, 'late', 'the walk ends: bytes it cannot parse yet are not caught up again and again');
  assert.deepStrictEqual(got, want.graph, 'the lone walk\'s graph');
  assert.ok(w.total() <= want.bytes + 64 * KB, `no more than a lone walk reads (${w.total()} of ${want.bytes})`);
});
