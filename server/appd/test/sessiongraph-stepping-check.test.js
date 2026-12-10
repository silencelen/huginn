'use strict';
// Hostile checks on "overlapping walks of one session read each step once"
// (lib/sessiongraph.js advance(): a walk that finds its cursor's step being read
// waits for that read, through the `stepping` WeakMap, then goes on from the
// cursor). Each test is one attack from the checker's order. A test named
// "(guard)" passed on its first run and stays as a fence; the others name the
// defect they prove.
//
// Synthetic transcripts in temp dirs and the module called directly: no daemon
// is started, nothing outside the temp dirs is read. Every step read goes
// through fs.promises.open, which the tests wrap to count the bytes read per
// file, to fail or slow a read, or to change a file right after a step read it.
// SESSIONGRAPH_LIB (tests only) points the file at another copy of the module,
// to tell a regression from an older defect.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const LIB = process.env.SESSIONGRAPH_LIB || path.join(__dirname, '..', 'lib', 'sessiongraph');
const sg = require(LIB);

// Attack 4: an unhandled rejection anywhere in this file fails the last test.
const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });
let resourcesAtStart = null;   // taken inside the first test, beside the runner's own timer

const scratch = [];
after(() => { for (const d of scratch) fs.rmSync(d, { recursive: true, force: true }); });
function tmp() { const d = fs.mkdtempSync(path.join(os.tmpdir(), 'sg-stepping-chk-')); scratch.push(d); return d; }

const MB = 1024 * 1024;
const KB = 1024;
const STEP = 2 * MB;
const T0 = Date.parse('2026-12-09T10:00:00.000Z');
const NOW = T0 + 10_000_000;
const iso = (s) => new Date(T0 + s * 1000).toISOString();
const SID = '0a1b2c3d-0000-4000-8000-00000000d001';
const SID2 = '0a1b2c3d-0000-4000-8000-00000000d002';
const AID = 'a0000000000000d01';
const AID2 = 'a0000000000000d02';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const turn = () => new Promise((r) => setImmediate(r));

function countResources() {
  const n = {};
  for (const r of process.getActiveResourcesInfo()) n[r] = (n[r] || 0) + 1;
  return n;
}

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

/** About `bytes` of whole lines of `each` bytes, user and assistant in turn: line ends fall inside every step. */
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

/** An agent transcript: its task line, then about `bytes` of records. */
function agentText(tag, bytes) {
  const head = JSON.stringify({
    type: 'user', isSidechain: true, agentId: tag, timestamp: iso(0), uuid: `${tag}-task`,
    message: { role: 'user', content: `Task ${tag}` },
  });
  return head + '\n' + lines(tag, bytes, { side: true, from: 1 });
}

function writeStore(dir, sid, parentText, agents = [], tail = '') {
  const file = path.join(dir, `${sid}.jsonl`);
  fs.writeFileSync(file, parentText + tail);
  const sub = path.join(dir, sid, 'subagents');
  fs.mkdirSync(sub, { recursive: true });
  const agentFiles = agents.map(({ id, text }) => {
    const f = path.join(sub, `agent-${id}.jsonl`);
    fs.writeFileSync(f, text);
    fs.writeFileSync(path.join(sub, `agent-${id}.meta.json`), JSON.stringify({ agentType: 'general-purpose', description: `Check ${id}`, spawnDepth: 1 }));
    return f;
  });
  return { file, agentFiles };
}

/**
 * fs.promises.open, watched for `paths`: the bytes read per file, and
 * `hook(file, args, when)` around each read of one ('before' may wait or throw;
 * 'after' runs once the bytes are in the reader's buffer, before it sees them).
 */
function watchReads(paths, hook = null) {
  const realOpen = fs.promises.open;
  const bytes = new Map();
  fs.promises.open = async function watchedOpen(p, ...rest) {
    const fh = await realOpen.call(fs.promises, p, ...rest);
    const file = String(p);
    if (!paths.includes(file)) return fh;
    const realRead = fh.read.bind(fh);
    fh.read = async (...a) => {
      if (hook) await hook(file, a, 'before');
      const r = await realRead(...a);
      bytes.set(file, (bytes.get(file) || 0) + r.bytesRead);
      if (hook) await hook(file, a, 'after');
      return r;
    };
    return fh;
  };
  return {
    bytes,
    of: (f) => bytes.get(f) || 0,
    total: () => [...bytes.values()].reduce((s, n) => s + n, 0),
    restore() { fs.promises.open = realOpen; },
  };
}

const isStepRead = (a) => a[2] === STEP;   // a step's first read asks for a whole STEP (files here are past one)
function eio() { return Object.assign(new Error('EIO: i/o error, read'), { code: 'EIO', errno: -5, syscall: 'read' }); }

const g = (file, sid = SID, opts = {}) => sg.sessionGraphAsync(file, sid, { now: NOW, ...opts });
const o = (file, sid = SID, opts = {}) => sg.sessionOverviewAsync(file, sid, { now: NOW, ...opts });
/** A lone walk of the files as they are now, from an empty cache. */
async function cold(file, sid = SID, overview = false) { sg.resetCache(); return (overview ? o : g)(file, sid); }

// ------------------------------------------------------------------ attack 1

test('attack 1: a step read that fails after 150 ms each time: ten overlapping walks fail as one walk does, not one after another', async (t) => {
  resourcesAtStart = countResources();
  const dir = tmp();
  const { file } = writeStore(dir, SID, lines('f', 5 * MB));
  const DELAY = 150;
  const w = watchReads([file], async (f, a, when) => { if (when === 'before') { await sleep(DELAY); throw eio(); } });
  try {
    sg.resetCache();
    let t0 = Date.now();
    await assert.rejects(g(file), { code: 'EIO' });
    const lone = Date.now() - t0;
    sg.resetCache();
    t0 = Date.now();
    const settled = await Promise.allSettled(Array.from({ length: 10 }, (_, k) => (k % 3 === 2 ? o : g)(file)));
    const took = Date.now() - t0;
    t.diagnostic(`one walk failed after ${lone} ms; ten overlapping walks took ${took} ms to fail`);
    for (const s of settled) assert.ok(s.status === 'rejected' && s.reason.code === 'EIO', `every walk fails as the lone walk does: ${s.status}`);
    assert.ok(took < lone + 4 * DELAY, `ten overlapping walks took ${took} ms to fail where one walk fails in ${lone} ms: `
      + 'each waiter read the failed step again in its turn, and the last caller waited out every failed read before its own');
  } finally { w.restore(); }
});

test('attack 1 (guard): one step read fails (EIO, parent or agent) or the transcript goes mid-step (ENOENT): the walk that read fails as a lone walk does, the waiters answer as lone walks', async () => {
  const dir = tmp();
  const { file, agentFiles: [afile] } = writeStore(dir, SID, lines('e', 5 * MB), [{ id: AID, text: agentText('e', 5 * MB) }]);
  const wantG = await cold(file);
  const wantO = await cold(file, SID, true);
  for (const target of [file, afile]) {
    const who = target === file ? 'parent' : 'agent';
    let failed = 0;
    const w = watchReads([target], async (f, a, when) => {
      if (when === 'before' && !failed && isStepRead(a)) { failed++; await sleep(120); throw eio(); }
    });
    let settled;
    try {
      sg.resetCache();
      settled = await Promise.allSettled([g(file), g(file), o(file), g(file), o(file)]);
    } finally { w.restore(); }
    assert.strictEqual(failed, 1, `${who}: the failure was injected once`);
    const lost = settled.filter((s) => s.status === 'rejected');
    assert.strictEqual(lost.length, 1, `${who}: only the walk whose read failed fails (${lost.map((s) => s.reason.message)})`);
    assert.strictEqual(lost[0].reason.code, 'EIO');
    settled.forEach((s, k) => {
      if (s.status === 'fulfilled') assert.deepStrictEqual(s.value, k === 2 || k === 4 ? wantO : wantG, `${who}: walk ${k} answers as a lone walk`);
    });
  }
  // The transcript goes right after the first step's bytes were read.
  let gone = false;
  const w2 = watchReads([file], (f, a, when) => { if (when === 'after' && !gone && isStepRead(a)) { gone = true; fs.unlinkSync(file); } });
  let all;
  try { sg.resetCache(); all = await Promise.all([g(file), o(file), g(file), g(file)]); } finally { w2.restore(); }
  assert.ok(gone);
  for (const x of all) assert.strictEqual(x, null, 'a walk of a transcript that went answers null, as a lone walk does');
});

// ------------------------------------------------------------------ attack 4 (a step that parses nothing)

test('attack 4: a session that ends inside a line: ten overlapping walks read its unfinished tail ten times over, one after another', async (t) => {
  const dir = tmp();
  const tail = JSON.stringify({ type: 'user', timestamp: iso(9999), uuid: 'tail', message: { role: 'user', content: 't'.repeat(3 * MB) } }).slice(0, 3 * MB);
  const { file } = writeStore(dir, SID, lines('s', 1 * MB), [], tail);
  const w = watchReads([file]);
  try {
    sg.resetCache();
    const want = await g(file);
    const lone = w.of(file);
    w.bytes.clear();
    sg.resetCache();
    const t0 = Date.now();
    const all = await Promise.all(Array.from({ length: 10 }, () => g(file)));
    const took = Date.now() - t0;
    const read = w.of(file);
    t.diagnostic(`one walk read ${lone} bytes; ten overlapping walks read ${read} in ${took} ms (unfinished tail ${tail.length})`);
    all.forEach((x, k) => assert.deepStrictEqual(x, want, `walk ${k} answers as a lone walk`));
    assert.ok(read <= lone + STEP, `ten overlapping walks read ${read} bytes where one walk reads ${lone}: `
      + `the step that parses nothing (an unfinished ${tail.length}-byte line) is read again by every waiter, in turn`);
  } finally { w.restore(); }
});

test('attack 5: a session being written ends inside a line and its reads are slow (100 ms each): ten overlapping walks answer in about one walk\'s time, not one after another', async (t) => {
  // The live shape: a transcript Claude is appending a long line to, read
  // while the disk is slow (the step's reads sat 7.6 s in the kernel on this
  // kind of file). A step that parses nothing is not shared, so the polls that
  // pile up behind a cold walk each wait for every read before their own.
  const dir = tmp();
  const tail = JSON.stringify({ type: 'user', timestamp: iso(9999), uuid: 'tail', message: { role: 'user', content: 't'.repeat(3 * MB) } }).slice(0, 3 * MB);
  const { file } = writeStore(dir, SID, lines('w', 1 * MB), [], tail);
  const DELAY = 100;
  const w = watchReads([file], async (f, a, when) => { if (when === 'before') await sleep(DELAY); });
  try {
    sg.resetCache();
    let t0 = Date.now();
    const want = await g(file);
    const lone = Date.now() - t0;
    sg.resetCache();
    t0 = Date.now();
    const all = await Promise.all(Array.from({ length: 10 }, (_, k) => (k % 3 === 2 ? o : g)(file)));
    const took = Date.now() - t0;
    t.diagnostic(`one walk took ${lone} ms; ten overlapping walks ${took} ms`);
    all.forEach((x, k) => { if (k % 3 !== 2) assert.deepStrictEqual(x, want, `walk ${k} answers as a lone walk`); });
    assert.ok(took < 2 * lone, `ten overlapping walks took ${took} ms where one walk takes ${lone} ms: `
      + 'each waiter read the unfinished tail again in its turn, after every read before its own');
  } finally { w.restore(); }
});

// ------------------------------------------------------------------ attack 2 + 6

test('attack 2 + 6 (guard): the file changes between a step\'s read and the waiters\' turn (appended, cut below or above the cursor, an agent replaced by a new inode, the conversation rotated to a new id): every answer is a lone cold walk\'s of the files as they end', async () => {
  const cases = [
    ['parent', 'append'], ['parent', 'cut-below'], ['parent', 'cut-above'],
    ['agent', 'append'], ['agent', 'cut-below'], ['agent', 'cut-above'], ['agent', 'replace'],
  ];
  for (const [who, how] of cases) {
    const dir = tmp();
    const ptext = lines(`p${how}`, 5 * MB);
    const atext = agentText(`a${how}`, 5 * MB);
    const { file, agentFiles: [afile] } = writeStore(dir, SID, ptext, [{ id: AID, text: atext }]);
    const target = who === 'parent' ? file : afile;
    const text = who === 'parent' ? ptext : atext;
    let changed = false;
    const w = watchReads([target], (f, a, when) => {
      if (when !== 'after' || changed || !isStepRead(a)) return;
      changed = true;
      if (how === 'append') fs.appendFileSync(target, lines(`more${how}`, 1 * MB, { side: who === 'agent', from: 500 }));
      else if (how === 'cut-below') fs.truncateSync(target, text.lastIndexOf('\n', 1 * MB) + 1);
      else if (how === 'cut-above') fs.truncateSync(target, text.lastIndexOf('\n', 3.5 * MB) + 1);
      else {
        const other = path.join(dir, 'replacement.tmp');
        fs.writeFileSync(other, agentText('swapped', 6 * MB));
        fs.renameSync(other, target);
      }
    });
    let got;
    try { sg.resetCache(); got = await Promise.all([g(file), o(file), g(file), g(file), o(file)]); } finally { w.restore(); }
    assert.ok(changed, `${who} ${how}: the change came between a step and the waiters' turn`);
    const wantG = await cold(file);
    const wantO = await cold(file, SID, true);
    got.forEach((x, k) => assert.deepStrictEqual(x, k === 1 || k === 4 ? wantO : wantG, `${who} ${how}: walk ${k}`));
  }
  // Rotated: the pane's conversation moves to a new id while walks of the old one wait on its step.
  const dir = tmp();
  const { file } = writeStore(dir, SID, lines('old-id', 5 * MB));
  const file2 = path.join(dir, `${SID2}.jsonl`);
  let rotated = null;
  const w = watchReads([file], (f, a, when) => {
    if (when !== 'after' || rotated || !isStepRead(a)) return;
    fs.writeFileSync(file2, lines('new-id', 3 * MB));
    rotated = [g(file2, SID2), o(file2, SID2)];
  });
  let got;
  try {
    sg.resetCache();
    got = await Promise.all([g(file), o(file), g(file)]);
    got.push(...await Promise.all(rotated));
  } finally { w.restore(); }
  const want = [await cold(file), await cold(file, SID, true)];
  const want2 = [await cold(file2, SID2), await cold(file2, SID2, true)];
  assert.deepStrictEqual(got, [want[0], want[1], want[0], want2[0], want2[1]], 'each id answers for its own file');
});

// ------------------------------------------------------------------ attack 4 + 6

test('attack 4 + 6 (guard): twenty overlapping walks of one cold session with agents: every answer a lone walk\'s, each file\'s steps read once', async (t) => {
  const dir = tmp();
  const { file, agentFiles } = writeStore(dir, SID, lines('m', 6 * MB),
    [{ id: AID, text: agentText('m1', 5 * MB) }, { id: AID2, text: agentText('m2', 4 * MB) }]);
  const files = [file, ...agentFiles];
  const w = watchReads(files);
  let lone;
  try {
    sg.resetCache();
    const wantG = await g(file);
    lone = new Map(files.map((f) => [f, w.of(f)]));
    const wantO = await cold(file, SID, true);
    w.bytes.clear();
    sg.resetCache();
    const all = await Promise.all(Array.from({ length: 20 }, (_, k) => (k % 4 === 3 ? o : g)(file)));
    all.forEach((x, k) => assert.deepStrictEqual(x, k % 4 === 3 ? wantO : wantG, `walk ${k}`));
  } finally { w.restore(); }
  for (const f of files) {
    t.diagnostic(`${path.basename(f)}: one walk read ${lone.get(f)} bytes, twenty overlapping walks ${w.of(f)}`);
    assert.ok(w.of(f) <= lone.get(f) + 64 * KB, `${path.basename(f)}: twenty walks read ${w.of(f)} bytes where one reads ${lone.get(f)}`);
  }
});

// ------------------------------------------------------------------ attack 3 + 4

test('attack 3 + 4 (guard): two walks each of 30 cold sessions at once, past the cache\'s cap: every answer a lone walk\'s, each session read once, the entries left behind trusted rightly', async (t) => {
  assert.ok(sg.CACHE_MAX < 30, `the cap is ${sg.CACHE_MAX}`);
  const dir = tmp();
  const sids = Array.from({ length: 30 }, (_, i) => `0a1b2c3d-0000-4000-8000-${String(100 + i).padStart(12, '0')}`);
  const files = sids.map((sid, i) => writeStore(dir, sid, lines(`s${i}`, 2.5 * MB)).file);
  const w = watchReads(files);
  try {
    const want = [];
    for (let i = 0; i < 30; i++) want.push(await cold(files[i], sids[i]));
    const lone = w.total();
    w.bytes.clear();
    sg.resetCache();
    const walks = [];
    for (let i = 0; i < 30; i++) walks.push(g(files[i], sids[i]), g(files[i], sids[i]));
    const all = await Promise.all(walks);
    const read = w.total();
    t.diagnostic(`30 lone walks read ${lone} bytes; 60 overlapping walks read ${read}`);
    for (let i = 0; i < 30; i++) {
      assert.deepStrictEqual(all[2 * i], want[i], `session ${i}, walk a`);
      assert.deepStrictEqual(all[2 * i + 1], want[i], `session ${i}, walk b`);
    }
    assert.ok(read <= lone + 30 * 64 * KB, `60 overlapping walks of 30 sessions read ${read} bytes where 30 lone walks read ${lone}`);
    // A later walk trusts what the walks left in the cache, evicted or not.
    for (let i = 0; i < 30; i++) assert.deepStrictEqual(await g(files[i], sids[i]), want[i], `session ${i}, a later walk`);
  } finally { w.restore(); }
});

// ------------------------------------------------------------------ attack 3

test('attack 3 (guard): the cache reset while walks wait on a step, of the parent or of an agent: every answer a lone walk\'s, and the entry a later walk trusts is whole', async () => {
  for (const at of ['parent', 'agent']) {
    const dir = tmp();
    const { file, agentFiles: [afile] } = writeStore(dir, SID, lines(`r${at}`, 5 * MB), [{ id: AID, text: agentText(`r${at}`, 5 * MB) }]);
    const wantG = await cold(file);
    const wantO = await cold(file, SID, true);
    const target = at === 'parent' ? file : afile;
    let late = null;
    const w = watchReads([target], (f, a, when) => {
      if (when !== 'after' || late || !isStepRead(a)) return;
      sg.resetCache();
      late = [g(file), o(file)];
    });
    let first;
    try { sg.resetCache(); first = await Promise.all([g(file), g(file), o(file)]); } finally { w.restore(); }
    assert.ok(late, `${at}: the reset came while walks waited on a step`);
    const second = await Promise.all(late);
    assert.deepStrictEqual([...first, ...second], [wantG, wantG, wantO, wantG, wantO], `${at}: every answer a lone walk's`);
    const w2 = watchReads([file, afile]);
    let warm;
    try { warm = await g(file); } finally { w2.restore(); }
    assert.deepStrictEqual(warm, wantG, `${at}: the entry a later walk trusts is whole`);
    assert.ok(w2.total() <= 64 * KB, `${at}: a later walk read ${w2.total()} bytes: the entry left in the cache was not whole`);
  }
});

// ------------------------------------------------------------------ attack 5

test('attack 5 (guard): walks whose callers left and that never take another turn, one frozen after a parent step and one after an agent step, hold up no other walk', async () => {
  const dir = tmp();
  const { file, agentFiles: [afile] } = writeStore(dir, SID, lines('h', 5 * MB), [{ id: AID, text: agentText('h', 5 * MB) }]);
  const wantG = await cold(file);
  const wantO = await cold(file, SID, true);
  let agentStepped = false;
  const w = watchReads([afile], (f, a, when) => { if (when === 'after' && isStepRead(a)) agentStepped = true; });
  const frozen = new Set();
  const freezeWhen = (name, now) => () => { if (!now()) return turn(); frozen.add(name); return new Promise(() => { }); };
  const until = async (name) => {
    for (const t0 = Date.now(); !frozen.has(name);) {
      if (Date.now() - t0 > 20_000) assert.fail(`the walk to freeze (${name}) never got there`);
      await sleep(5);
    }
  };
  let timer;
  try {
    sg.resetCache();
    g(file, SID, { pause: freezeWhen('parent', () => true) });
    await until('parent');
    g(file, SID, { pause: freezeWhen('agent', () => agentStepped) });
    await until('agent');
    const cap = new Promise((r) => { timer = setTimeout(() => r('waited for good'), 30_000); });
    const got = await Promise.race([Promise.all([g(file), o(file), g(file)]), cap]);
    assert.notStrictEqual(got, 'waited for good', 'the other walks waited for good on a frozen one');
    assert.deepStrictEqual(got, [wantG, wantO, wantG]);
  } finally { clearTimeout(timer); w.restore(); }
});

// ------------------------------------------------------------------ attack 4 (leftovers)

test('attack 4 (guard): no unhandled rejection in this file, and no timer, watch or handle left once the cache is reset', async () => {
  sg.resetCache();
  await sleep(150);
  assert.deepStrictEqual(unhandled.map(String), [], 'unhandled rejections');
  const now = countResources();
  for (const kind of new Set([...Object.keys(now), ...Object.keys(resourcesAtStart || {})])) {
    assert.ok((now[kind] || 0) <= ((resourcesAtStart || {})[kind] || 0), `${kind}: ${now[kind] || 0} left, ${(resourcesAtStart || {})[kind] || 0} at the start`);
  }
});
