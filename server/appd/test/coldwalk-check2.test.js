'use strict';
// Second hostile check of the cold-walk fix (2026-12-09): the turn as a lease,
// cold decided by the bytes left to read, every read counted with an agent's
// first head kept for its task, clip copying what it keeps, and the dashboard
// asking the small members first. FINDING tests fail on the fix as it stands;
// GUARD tests pass on it.
//
//   1 FINDING  a step that reads a line longer than a step (a pasted image) reads on after its
//              lease ran out, beside the walk that has the turn
//   2 FINDING  a step that ends inside a line comes back after its lease ran out, and the walk
//              reads the agent's task head beside the walk that has the turn
//   3 GUARD    five stuck reads in a row, one failing once its lease is gone: one new cold walk per
//              lease, every answer right, one walk reads at a time once they come back, no lease
//              timer left, no unhandled rejection
//   4 FINDING  more than COLD_MIN that lands while a cold walk is paced is read unpaced at its end
//   5 GUARD    the COLD_MIN line on a walked entry: grown by just under it, a walk reads at once
//              while the turn is held; grown by just over it, it waits for the turn
//   6 GUARD    heads of every shape: the tasks are lib/agents' own, the graph the sync walk's
//   7 GUARD    clip is code-unit equal to the slice it was, for every shape
//   8 GUARD    the dashboard asks by what is left to read, equal ones in member order, only when
//              they outnumber the workers; the rows stay in member order, at the cap too
//
// No daemon is started. The knobs are read when the library loads, so each test
// loads its own instance with them set (freshLib).

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { performance } = require('node:perf_hooks');

const MB = 1024 * 1024;
const KB = 1024;
const STEP = 2 * MB;
const LEASE = 317;   // odd, so a lease timer is told from the others by its delay
delete process.env.HUGINN_APPD_GRAPH_CACHE_BYTES;

const LIB = path.join(__dirname, '..', 'lib', 'sessiongraph');
const agentsLib = require('../lib/agents');
const projectsLib = require('../lib/projects');

/** Another instance of the library, loaded with `env` set (its knobs are read at load). */
function freshLib(env) {
  const saved = {};
  for (const [k, v] of Object.entries(env)) { saved[k] = process.env[k]; process.env[k] = v; }
  const id = require.resolve(LIB);
  const kept = require.cache[id];
  delete require.cache[id];
  try { return require(LIB); } finally {
    if (kept) require.cache[id] = kept; else delete require.cache[id];
    for (const [k, v] of Object.entries(saved)) { if (v === undefined) delete process.env[k]; else process.env[k] = v; }
  }
}
const knobs = (min, bps, lease) => freshLib({
  HUGINN_APPD_COLDWALK_MIN: String(min),
  HUGINN_APPD_COLDWALK_BPS: String(bps),
  ...(lease ? { HUGINN_APPD_COLDWALK_LEASE_MS: String(lease) } : {}),
});
/** Never cold: the lone, unpaced walk every answer is held to. */
const free = freshLib({ HUGINN_APPD_COLDWALK_MIN: String(2 ** 40) });

const scratch = [];
after(() => { for (const d of scratch) fs.rmSync(d, { recursive: true, force: true }); });
function tmp() { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'coldwalk-check2-')); scratch.push(d); return d; }
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const settle = (p) => p.then((v) => ({ v }), (e) => ({ e }));
function gate() { let open; const p = new Promise((r) => { open = r; }); return { p, open }; }
async function within(p, ms) {
  let timer;
  const late = new Promise((r) => { timer = setTimeout(() => r({ late: true }), ms); });
  try { return await Promise.race([p, late]); } finally { clearTimeout(timer); }
}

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
const taskLine = (tag, content) => JSON.stringify({
  type: 'user', isSidechain: true, agentId: tag, timestamp: iso(0), uuid: `${tag}-task`,
  message: { role: 'user', content },
});
const agentText = (tag, bytes) => `${taskLine(tag, `Task ${tag}`)}\n${lines(tag, bytes, { side: true, from: 1 })}`;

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
  return { sid, file, agentFiles, files: [file, ...agentFiles] };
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

const g = (lib, s) => lib.sessionGraphAsync(s.file, s.sid, { now: NOW });
/** A lone, unpaced walk of the files as they are now, from empty caches. */
async function lone(s) {
  free.resetCache();
  agentsLib.resetAgentCaches();
  try { return await g(free, s); } finally { free.resetCache(); agentsLib.resetAgentCaches(); }
}
const sameAs = (a, b) => { try { assert.deepStrictEqual(a, b); return true; } catch { return false; } };

/**
 * Walk A, whose first read of `stuckFile` hangs; once it hangs, walk B, which gets
 * the turn when A's lease runs out; B's first read releases A's. Every read of
 * both is logged. What A read after its stuck read, and when B's last read ended.
 */
async function stuckBeside(lib, A, stuckFile, B) {
  const stuck = gate();
  const held = gate();
  let releasedAt = 0;
  let first = true;
  const w = watchReads([...A.files, ...B.files], async (file, a, when) => {
    if (file === stuckFile && when === 'before' && first) { first = false; stuck.open(); await held.p; return; }
    if (file === B.file && when === 'after' && !releasedAt) { releasedAt = performance.now(); held.open(); }
  });
  const fallback = setTimeout(() => held.open(), 20_000);
  let rA;
  let rB;
  try {
    const pA = settle(g(lib, A));
    await stuck.p;
    const pB = settle(g(lib, B));
    rB = await pB;
    rA = await pA;
  } finally { clearTimeout(fallback); held.open(); w.restore(); }
  const bEnd = Math.max(...w.log.filter((e) => B.files.includes(e.file)).map((e) => e.t1));
  const aLater = w.log.filter((e) => e.file === stuckFile).slice(1);
  return { rA, rB, releasedAt, bEnd, aLater, beside: aLater.filter((e) => e.t0 < bEnd) };
}

// ------------------------------------------------------------------ 1, 2, 3: the lease

test('1 FINDING: a step that reads a line longer than a step (a pasted image) reads on after its lease ran out, beside the walk that has the turn', { timeout: 120_000 }, async (t) => {
  const lib = knobs(MB, 2 * MB, LEASE);
  const dir = tmp();
  const A = store(dir, 2101, 64 * KB);
  // One 5 MB line, then half a megabyte of turns: A's first step reads three pieces.
  fs.writeFileSync(A.file, `${userLine('p2101', 0, 5 * MB)}\n${lines('p2101', 512 * KB, { from: 1 })}`);
  const B = store(dir, 2102, 2560 * KB, [256 * KB]);
  const wantA = await lone(A);
  const wantB = await lone(B);
  const r = await stuckBeside(lib, A, A.file, B);
  assert.ifError(r.rA.e);
  assert.ifError(r.rB.e);
  assert.deepStrictEqual(r.rA.v, wantA, 'the walk whose lease ran out ends with the lone walk\'s answer');
  assert.deepStrictEqual(r.rB.v, wantB);
  assert.ok(r.releasedAt > 0, 'B read while A\'s read hung: A\'s lease ran out');
  t.diagnostic(`after its stuck read came back A read ${r.aLater.length} more pieces of the same step, ${r.beside.length} of them (${r.beside.reduce((s, e) => s + e.bytes, 0)} bytes) before B's last read ended, the first ${r.aLater.length ? Math.round(r.aLater[0].t0 - r.releasedAt) : '-'} ms after the release; B ended ${Math.round(r.bEnd - r.releasedAt)} ms after it`);
  assert.ok(r.aLater.length > 0);
  assert.deepStrictEqual(r.beside.map((e) => e.bytes), [], 'A reads on only once it has the turn again, the rest of its step included, never beside B');
});

test('2 FINDING: a step that ends inside a line comes back after its lease ran out, and the walk reads the agent\'s task head beside the walk that has the turn', { timeout: 120_000 }, async (t) => {
  const lib = knobs(MB, 2 * MB, LEASE);
  const dir = tmp();
  const A = store(dir, 2201, 1200 * KB, [64 * KB]);
  const X = A.agentFiles[0];
  // An agent whose first record, its task, is still being written: 600 KB and no newline yet.
  fs.writeFileSync(X, taskLine('g2201x0', `Task g2201x0 ${'t'.repeat(700 * KB)}`).slice(0, 600 * KB));
  const B = store(dir, 2202, 2560 * KB, [256 * KB]);
  const wantA = await lone(A);
  const wantB = await lone(B);
  const r = await stuckBeside(lib, A, X, B);
  assert.ifError(r.rA.e);
  assert.ifError(r.rB.e);
  assert.deepStrictEqual(r.rA.v, wantA);
  assert.deepStrictEqual(r.rB.v, wantB);
  assert.ok(r.releasedAt > 0, 'B read while the agent\'s read hung: A\'s lease ran out');
  t.diagnostic(`after the agent's stuck step came back (no whole line), A read it ${r.aLater.length} more times, ${r.beside.length} of them (${r.beside.reduce((s, e) => s + e.bytes, 0)} bytes) before B's last read ended`);
  assert.deepStrictEqual(r.beside.map((e) => e.bytes), [], 'the agent\'s task head is read only once A has the turn again, never beside B');
});

test('3 GUARD: five stuck reads in a row, the third failing once its lease is gone: one new cold walk per lease, every answer right, one walk reads at a time once they come back, no lease timer left, no unhandled rejection', { timeout: 180_000 }, async (t) => {
  const lib = knobs(MB, 64 * MB, LEASE);
  const dir = tmp();
  const S = [1, 2, 3, 4, 5, 6].map((k) => store(dir, 2300 + k, 1200 * KB, [3 * MB]));
  const want = [];
  for (const s of S) want.push(await lone(s));
  const walkOf = new Map();
  S.forEach((s, k) => s.files.forEach((f) => walkOf.set(f, k)));
  const gates = S.map(() => gate());
  const stuck = S.map(() => gate());
  const began = new Map();
  const realST = global.setTimeout;
  const realCT = global.clearTimeout;
  const leases = new Set();
  global.setTimeout = (fn, ms, ...a) => {
    if (ms !== LEASE) return realST(fn, ms, ...a);
    const h = realST((...b) => { leases.delete(h); fn(...b); }, ms, ...a);
    leases.add(h);
    return h;
  };
  global.clearTimeout = (h) => { leases.delete(h); return realCT(h); };
  const unhandled = [];
  const onUnhandled = (e) => { unhandled.push(e); };
  process.on('unhandledRejection', onUnhandled);
  const w = watchReads(S.flatMap((s) => s.files), async (file, a, when) => {
    const k = walkOf.get(file);
    if (when !== 'before' || file !== S[k].file || began.has(file)) return;
    began.set(file, performance.now());
    if (k === 5) return;   // the sixth reads
    stuck[k].open();
    await gates[k].p;
    if (k === 2) throw Object.assign(new Error('EIO: i/o error, read'), { code: 'EIO', errno: -5, syscall: 'read' });
  });
  let rs;
  let releasedAt = 0;
  let leftAtEnd = -1;
  try {
    const ps = [settle(g(lib, S[0]))];
    await stuck[0].p;
    for (let k = 1; k < 6; k++) { await sleep(30); ps.push(settle(g(lib, S[k]))); }
    await ps[5];   // the sixth is answered while five reads hang
    releasedAt = performance.now();
    for (const x of gates) x.open();
    rs = await Promise.all(ps);
    leftAtEnd = leases.size;
    await sleep(100);
  } finally {
    for (const x of gates) x.open();
    w.restore();
    global.setTimeout = realST;
    global.clearTimeout = realCT;
    process.removeListener('unhandledRejection', onUnhandled);
  }
  for (const k of [0, 1, 3, 4, 5]) {
    assert.ifError(rs[k].e);
    assert.deepStrictEqual(rs[k].v, want[k], `walk ${k + 1} ends with the lone walk's answer`);
  }
  assert.ok(rs[2].e && rs[2].e.code === 'EIO', 'the walk whose read failed fails its caller');
  const t0 = began.get(S[0].file);
  const starts = S.slice(1).map((s) => began.get(s.file) - t0).sort((a, b) => a - b);
  t.diagnostic(`walks 2-6 began ${starts.map((d) => Math.round(d)).join(', ')} ms after the first read hung (lease ${LEASE} ms)`);
  starts.forEach((d, i) => assert.ok(d >= (i + 1) * LEASE - 100, `walk ${i + 2} began ${Math.round(d)} ms after the first hung: at most one new cold walk per lease`));
  // The parents were each one stuck read; once they came back, the agents are read one walk at a time.
  const later = w.log.filter((e) => e.t0 >= releasedAt && !S.some((s) => s.file === e.file)).sort((a, b) => a.t0 - b.t0);
  const seq = later.map((e) => walkOf.get(e.file));
  t.diagnostic(`after the release, agent reads by walk: ${seq.map((k) => k + 1).join(' ')}`);
  assert.deepStrictEqual([...new Set(seq)].sort(), [0, 1, 3, 4], 'the walks that came back read on; the failed one does not');
  const runs = seq.filter((k, i) => i === 0 || k !== seq[i - 1]);
  assert.strictEqual(new Set(runs).size, runs.length, `one walk reads at a time once they come back: ${seq.join(',')}`);
  for (let i = 1; i < later.length; i++) {
    if (seq[i] !== seq[i - 1]) assert.ok(later[i].t0 >= later[i - 1].t1, 'no two walks read at once');
  }
  assert.strictEqual(leftAtEnd, 0, 'no lease timer is left once every walk has ended or failed');
  assert.deepStrictEqual(unhandled, [], 'no unhandled rejection');
});

// ------------------------------------------------------------------ 4, 5: cold by bytes left

test('4 FINDING: more than COLD_MIN that lands while a cold walk is paced is read unpaced at its end: the walk was cold and finishes warm', { timeout: 120_000 }, async (t) => {
  const BPS = MB;
  const lib = knobs(MB, BPS);
  const dir = tmp();
  const S = store(dir, 2401, 1536 * KB, [64 * KB, 64 * KB]);
  const Z = S.agentFiles[1];
  const wantBefore = await lone(S);
  // A fan-out writing while the walk is paced: 12 MB lands on an agent right after the walk's first read.
  const more = lines('g2401x1', 12 * MB, { side: true, from: 5001 });
  let grown = false;
  const w = watchReads(S.files, async (file, a, when) => {
    if (file === S.file && when === 'after' && !grown) { grown = true; fs.appendFileSync(Z, more); }
  });
  let got;
  try { got = await g(lib, S); } finally { w.restore(); }
  const wantAfter = await lone(S);
  assert.ok(grown);
  const bytes = w.total();
  const t0 = Math.min(...w.log.map((e) => e.t0));
  const t1 = Math.max(...w.log.map((e) => e.t1));
  const zLate = w.log.filter((e) => e.file === Z && e.bytes > 64 * KB);
  const zSpan = zLate.length ? Math.max(...zLate.map((e) => e.t1)) - Math.min(...zLate.map((e) => e.t0)) : 0;
  t.diagnostic(`read ${bytes} bytes in ${Math.round(t1 - t0)} ms (the budget pays ${Math.round((BPS * (t1 - t0)) / 1000)}); the ${zLate.reduce((s, e) => s + e.bytes, 0)} bytes that landed meanwhile in ${Math.round(zSpan)} ms`);
  assert.ok(bytes <= (BPS * (t1 - t0)) / 1000 + 2 * STEP,
    `read ${bytes} bytes in ${Math.round(t1 - t0)} ms at a budget of ${BPS} a second: what landed during the paced walk, past COLD_MIN, is read at the disk's speed`);
  assert.ok(sameAs(got, wantAfter) || sameAs(got, wantBefore), 'the answer is a lone walk\'s of the files before or after they grew');
});

test('5 GUARD: the COLD_MIN line on a walked entry: grown by just under it, a walk reads at once while a cold walk holds the turn; grown by just over it, the walk waits for the turn', { timeout: 120_000 }, async (t) => {
  const MIN = 2 * MB;
  const lib = knobs(MIN, 8 * MB, 600_000);
  const dir = tmp();
  const H = store(dir, 2501, 2560 * KB);
  const U = store(dir, 2502, 256 * KB, [64 * KB]);
  const O = store(dir, 2503, 256 * KB, [64 * KB]);
  await g(lib, U);
  await g(lib, O);
  fs.appendFileSync(U.agentFiles[0], lines('g2502x0', MIN - 256 * KB, { side: true, from: 7001 }));
  fs.appendFileSync(O.agentFiles[0], lines('g2503x0', MIN + 256 * KB, { side: true, from: 7001 }));
  const grewU = fs.statSync(U.agentFiles[0]).size;
  const grewO = fs.statSync(O.agentFiles[0]).size;
  const wantU = await lone(U);
  const wantO = await lone(O);
  const wantH = await lone(H);
  const stuck = gate();
  const held = gate();
  let first = true;
  const w = watchReads([...H.files, ...U.files, ...O.files], async (file, a, when) => {
    if (file === H.file && when === 'before' && first) { first = false; stuck.open(); await held.p; }
  });
  let rU;
  let rO;
  let rH;
  let oEarly = -1;
  let releasedAt = 0;
  try {
    const pH = settle(g(lib, H));
    await stuck.p;
    rU = await within(settle(g(lib, U)), 30_000);
    const pO = settle(g(lib, O));
    await sleep(500);
    oEarly = w.log.filter((e) => O.files.includes(e.file)).length;
    releasedAt = performance.now();
    held.open();
    rO = await pO;
    rH = await pH;
  } finally { held.open(); w.restore(); }
  t.diagnostic(`agent sizes after growth: U ${grewU}, O ${grewO}; O read ${oEarly} times while the turn was held`);
  assert.ok(!rU.late, 'a walk with less than COLD_MIN left is not held behind the turn');
  assert.ifError(rU.e);
  assert.deepStrictEqual(rU.v, wantU);
  assert.strictEqual(oEarly, 0, 'a walk with more than COLD_MIN left waits for the turn');
  assert.ifError(rO.e);
  assert.deepStrictEqual(rO.v, wantO);
  assert.ifError(rH.e);
  assert.deepStrictEqual(rH.v, wantH);
  assert.ok(w.log.filter((e) => O.files.includes(e.file)).every((e) => e.t0 >= releasedAt));
});

// ------------------------------------------------------------------ 6: the head kept for the task

test('6 GUARD: heads of every shape (characters split across head chunks, a head cut inside a character, a newline right past the cut, CRLF, no text, an empty first line, a meta changed after the step, an agent rewritten): the tasks are lib/agents\' own and the graph is the sync walk\'s', { timeout: 120_000 }, async (t) => {
  const lib = knobs(MB, 256 * MB);
  const dir = tmp();
  const S = store(dir, 2601, 64 * KB, Array(8).fill(32 * KB));
  const X = S.agentFiles;
  const tag = (k) => `g2601x${k}`;
  const rest = (k) => lines(tag(k), 64 * KB, { side: true, from: 1 });
  const chars = `${String.fromCodePoint(0xe9, 0x4e2d, 0x1f600)}x`;   // 2, 3 and 4 bytes, then 1
  const han = String.fromCodePoint(0x4e2d);
  // x0: a first line of about 200 KB whose characters straddle the 64 KB head chunks.
  fs.writeFileSync(X[0], `${taskLine(tag(0), `Task x0 ${chars.repeat(20_000)}`)}\n${rest(0)}`);
  // x1: a first line past the 1 MB head, the cut inside a three-byte character.
  const line1 = (pad) => taskLine(tag(1), `Task x1 ${'a'.repeat(pad)}${han.repeat(64)}${'z'.repeat(64 * KB)}`);
  const pad1 = MB - 1 - Buffer.from(line1(0)).indexOf(Buffer.from(han));
  assert.strictEqual(Buffer.from(line1(pad1)).indexOf(Buffer.from(han)), MB - 1);
  fs.writeFileSync(X[1], `${line1(pad1)}\n${rest(1)}`);
  // x2: a first line of exactly 1 MB: its newline is the first byte past the head.
  const line2 = taskLine(tag(2), `Task x2 ${'b'.repeat(MB - Buffer.byteLength(taskLine(tag(2), 'Task x2 ')))}`);
  assert.strictEqual(Buffer.byteLength(line2), MB);
  fs.writeFileSync(X[2], `${line2}\n${rest(2)}`);
  // x3: CRLF line ends. x4: a first record with no text. x5: an empty first line.
  fs.writeFileSync(X[3], `${taskLine(tag(3), 'Task x3 with CRLF ends')}\r\n${rest(3).replace(/\n/g, '\r\n')}`);
  fs.writeFileSync(X[4], `${taskLine(tag(4), [{ type: 'tool_result', tool_use_id: 'toolu-x4', content: 'done' }])}\n${rest(4)}`);
  fs.writeFileSync(X[5], `\n${taskLine(tag(5), 'Task x5 after an empty line')}\n${rest(5)}`);
  // x6: its meta is rewritten right after its first step's read; x7: rewritten between the walks.
  const meta6 = X[6].replace(/\.jsonl$/, '.meta.json');
  const sizes = X.reduce((n, f) => n + fs.statSync(f).size, 0);
  agentsLib.resetAgentCaches();
  let metaChanged = false;
  const w = watchReads(X, async (file, a, when) => {
    if (file === X[6] && when === 'after' && !metaChanged) {
      metaChanged = true;
      fs.writeFileSync(meta6, JSON.stringify({ agentType: 'Explore', description: 'Changed after the first step', spawnDepth: 2 }));
    }
  });
  let got1;
  try { got1 = await g(lib, S); } finally { w.restore(); }
  assert.ok(metaChanged);
  const walked1 = X.map((f) => agentsLib.agentTaskCached(f, fs.statSync(f)));
  const fresh1 = X.map((f) => agentsLib.agentTask(f));
  t.diagnostic(`agents ${sizes} bytes, read ${w.total()}; tasks: ${fresh1.map((s) => (s == null ? 'null' : s.length)).join(', ')}`);
  assert.deepStrictEqual(walked1, fresh1, 'every task the walk kept is lib/agents\' own read of the file');
  agentsLib.resetAgentCaches();
  free.resetCache();
  const want1 = free.sessionGraph(S.file, S.sid, { now: NOW });
  free.resetCache();
  assert.deepStrictEqual(got1, want1, 'the graph is the sync walk\'s, tasks and metas included');
  assert.ok(w.total() <= sizes + 64 * KB, `each agent read once (${w.total()} of ${sizes} bytes)`);
  // x7 replaced by another file (a new inode) with another task.
  const swap = path.join(dir, 'x7-next.jsonl');
  fs.writeFileSync(swap, `${taskLine(tag(7), 'Task x7, rewritten')}\n${lines(tag(7), 96 * KB, { side: true, from: 1 })}`);
  fs.renameSync(swap, X[7]);
  agentsLib.resetAgentCaches();
  const got2 = await g(lib, S);
  assert.strictEqual(agentsLib.agentTaskCached(X[7], fs.statSync(X[7])), agentsLib.agentTask(X[7]));
  assert.strictEqual(agentsLib.agentTask(X[7]), 'Task x7, rewritten');
  agentsLib.resetAgentCaches();
  free.resetCache();
  const want2 = free.sessionGraph(S.file, S.sid, { now: NOW });
  free.resetCache();
  assert.deepStrictEqual(got2, want2, 'after the rewrite, the graph is the sync walk\'s');
});

// ------------------------------------------------------------------ 7: clip

test('7 GUARD: clip is code-unit equal to the slice it was, for every shape: astral characters and lone surrogates at the cut, combining marks, whitespace runs, short strings and non-strings', () => {
  const ell = String.fromCharCode(0x2026);
  const was = (s, n) => {
    const t = String(s == null ? '' : s).replace(/\s+/g, ' ').trim();
    return t.length > n ? `${t.slice(0, n - 1)}${ell}` : t;
  };
  const cp = (...c) => String.fromCodePoint(...c);
  const hi = String.fromCharCode(0xd83d);
  const lo = String.fromCharCode(0xde00);
  const shapes = [
    '', 'a', 'a'.repeat(12), 'a'.repeat(13), ' \t\n a \r\n b  ', null, undefined, 0, 1234567890123456,
    { toString: () => 'an object that says thirty-odd characters' },
    `${'x'.repeat(78)}${cp(0x1f600)}y`, `${'x'.repeat(79)}${cp(0x1f600)}`, cp(0x1f600).repeat(300),
    hi, lo, `a${lo}b${hi}`, `${'x'.repeat(78)}${hi}`, `${'x'.repeat(79)}${lo}${hi}tail`, hi.repeat(500), lo.repeat(500),
    `e${cp(0x301)}`.repeat(300), `${'x'.repeat(78)}e${cp(0x301, 0x308)}z`,
    `${cp(0x4e2d)}${cp(0x1f468, 0x200d, 0x1f469)}`.repeat(200), 'word '.repeat(10_000),
  ];
  let n0 = 0;
  for (const n of [1, 2, 12, 13, 79, 80, 81, 160, 400]) {
    for (const s of shapes) {
      const got = free.clip(s, n);
      const exp = was(s, n);
      assert.strictEqual(got, exp, `clip(${JSON.stringify(String(s).slice(0, 20))}..., ${n})`);
      assert.ok(Buffer.from(got, 'utf16le').equals(Buffer.from(exp, 'utf16le')));
      n0++;
    }
  }
  assert.ok(n0 > 200);
});

// ------------------------------------------------------------------ 8: the dashboard's order

test('8 GUARD: the dashboard asks by what each member has left to read, equal ones in member order, only when they outnumber the workers; the rows stay in member order, at the cap too', { timeout: 30_000 }, async () => {
  const run = async (sizes, cache, limit, { agentBytes = {}, slow = new Set(), capMs = Infinity } = {}) => {
    const members = Object.keys(sizes).map((k) => ({ name: k, sessionId: `sid-${k}`, transcript: `/t/${k}.jsonl` }));
    const asked = [];
    const late = [];
    const out = await projectsLib.rollupMembersConcurrent(members, {
      cache: { get: (k) => cache.get(k), set: (k, v) => cache.set(k, v) },
      sizeOf: (f) => sizes[path.basename(f, '.jsonl')],
      agentBytesOf: (f) => agentBytes[path.basename(f, '.jsonl')] || 0,
      overview: async (file, id) => {
        asked.push(id);
        if (slow.has(id)) { const p = sleep(400); late.push(p); await p; }
        return { id };
      },
      limit,
      capMs,
    });
    await Promise.all(late);
    return { ...out, asked, members };
  };
  const sizes = { m1: 500, m2: 100, m3: 500, m4: 100, m5: 700, m6: 500, m7: 100 };
  const warm = () => new Map([
    ['sid-m5', { size: 650, agentBytes: 0, file: '/t/m5.jsonl', overview: { id: 'old-m5' } }],         // 50 left
    ['sid-m6', { size: 500, agentBytes: 100, file: '/t/m6.jsonl', overview: { id: 'old-m6' } }],       // its agents grew 100
    ['sid-m3', { size: 400, agentBytes: 0, file: '/t/moved/m3.jsonl', overview: { id: 'old-m3' } }],   // another file: all of it
  ]);
  const inOrder = (r) => r.rows.map((x) => [x.name, x.overview && x.overview.id]);
  const all = Object.keys(sizes).map((k) => [k, `sid-${k}`]);

  const a = await run(sizes, warm(), 2, { agentBytes: { m6: 200 } });
  assert.deepStrictEqual(a.asked, ['sid-m5', 'sid-m2', 'sid-m4', 'sid-m6', 'sid-m7', 'sid-m1', 'sid-m3'], 'by what is left, equal ones in member order');
  assert.deepStrictEqual(inOrder(a), all, 'the rows stay in member order');
  assert.strictEqual(a.pending, 0);

  const b = await run(sizes, warm(), 7, { agentBytes: { m6: 200 } });
  assert.deepStrictEqual(b.asked, all.map((x) => x[1]), 'as many workers as asks: every ask starts at once, in member order');
  assert.deepStrictEqual(inOrder(b), all);

  const c = await run(sizes, warm(), 2, { agentBytes: { m6: 200 }, slow: new Set(['sid-m1', 'sid-m3']), capMs: 150 });
  assert.deepStrictEqual(c.rows.map((x) => x.name), Object.keys(sizes), 'at the cap the rows are still in member order');
  assert.deepStrictEqual(c.rows.filter((x) => x.pending).map((x) => x.name), ['m1', 'm3']);
  assert.strictEqual(c.pending, 2);
  assert.deepStrictEqual(c.rows.filter((x) => !x.pending).map((x) => [x.name, x.overview.id]), [['m2', 'sid-m2'], ['m4', 'sid-m4'], ['m5', 'sid-m5'], ['m6', 'sid-m6'], ['m7', 'sid-m7']]);
});
