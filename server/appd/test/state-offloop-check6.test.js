'use strict';
// The sixth check of the state files kept off the loop, hostile to the sixth fix:
// lib/statefile.js cached() reads a file one read at a time during a disk stall
// (a waiting save's ceiling counts from the last time the disk answered; one
// more read once a read has been out the retry time, never a third), and the
// projects folder's birth time tells a folder made again with its inode given
// back (lib/statefile.js bornAgain, huginn-appd.js startProjectsWatch). A test
// named FINDING fails on the code it checks; a GUARD passes and must keep
// passing. Scratch folders only; the one daemon gets a scratch claude dir, data
// and state dirs and a private tmux socket.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./ladder-lift');
const { stopDaemon } = require('./stop-daemon');
const sf = require('../lib/statefile');
const projectsLib = require('../lib/projects');

// Every unhandled rejection anywhere in this file fails it (checked in after()).
const unhandled = [];
const onUnhandled = (e) => unhandled.push(String((e && e.stack) || e));
process.on('unhandledRejection', onUnhandled);

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const jsonCopy = (o) => JSON.parse(JSON.stringify(o));
const scratchDirs = [];
const daemons = [];
const scratch = (prefix, dir = os.tmpdir()) => { const d = fs.mkdtempSync(path.join(dir, prefix)); scratchDirs.push(d); return d; };
/** For a test that times answers: its own writes wait for no disk there (Linux; elsewhere the usual folder). */
const inMemory = (prefix) => scratch(prefix, fs.existsSync('/dev/shm') ? '/dev/shm' : undefined);
after(async () => {
  for (const c of daemons) await stopDaemon(c);
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
  process.off('unhandledRejection', onUnhandled);
  assert.deepEqual(unhandled, [], 'no rejection went unhandled anywhere in this file');
});
async function until(fn, ms, what) {
  const t0 = Date.now();
  for (;;) {
    if (await fn()) return;
    if (Date.now() - t0 > ms) throw new Error(`timed out after ${ms} ms: ${what}`);
    await wait(10);
  }
}
const parse = (t) => (t == null ? {} : JSON.parse(t));
function stateFile(dir, v = { n: 1 }) { const file = path.join(dir, 'state.json'); fs.writeFileSync(file, JSON.stringify(v)); return file; }
const put = (file, v) => { fs.writeFileSync(`${file}.tmp`, JSON.stringify(v)); fs.renameSync(`${file}.tmp`, file); };
const onDisk = (file) => JSON.parse(fs.readFileSync(file, 'utf8'));
/** A caller's answer: its value, 'late' (isLate) or what it threw; `ms` counted from `t0`. */
const settle = (p, t0 = Date.now()) => p.then((v) => ({ v, ms: Date.now() - t0 }),
  (e) => ({ v: sf.isLate(e) ? 'late' : `threw: ${(e && e.message) || e}`, ms: Date.now() - t0 }));
const never = () => new Promise(() => { });
/** A clock for a timeline: `at(ms)` waits until `ms` after it was made. */
const timeline = () => { const t0 = Date.now(); return async (ms) => { const left = t0 + ms - Date.now(); if (left > 0) await wait(left); }; };

/**
 * A disk whose reads (the open of the file) are held while `hold` is on: each
 * held open waits for its release(), then runs for real, or fails with `fail`
 * (EACCES, EIO) when that is set at the time.
 */
function heldDisk() {
  const d = { hold: true, fail: null, opens: [] };
  d.fsp = {
    ...fs.promises,
    open: (...a) => {
      const o = { at: Date.now(), release: null };
      d.opens.push(o);
      const go = () => (d.fail ? Promise.reject(Object.assign(new Error(`${d.fail}: injected`), { code: d.fail })) : fs.promises.open(...a));
      if (!d.hold) return go();
      return new Promise((ok, no) => { o.release = () => { o.release = null; go().then(ok, no); }; });
    },
  };
  /** Every held read let go, the newest first. */
  d.releaseAll = () => { for (const o of [...d.opens].reverse()) if (o.release) o.release(); };
  return d;
}

// --- A. cached(): one read at a time ----------------------------------------------

test('GUARD A1 (unit): a hand edit made while a given-up read is out is never written over: that read comes back late with the bytes from before the edit and changes nothing in memory (after a note(), after a newer read), its step never runs, and the save that waited for it reads the file on its own once the disk answers', async () => {
  const file = stateFile(inMemory('sofc6-a1-'), { n: 1 });
  const held = [];
  let holdNext = 0;
  // The read takes its bytes now and answers when let go: a disk that answers late with what it read before.
  const fsp = { ...fs.promises, readFile: async (...a) => { const text = await fs.promises.readFile(...a); if (holdNext > 0) { holdNext--; await new Promise((ok) => held.push(ok)); } return text; } };
  const c = sf.cached({ file, parse, fsp, readMs: 300, retryMs: 60_000, gapMs: 60_000 });
  const ran = [];
  const step = (tag) => (v) => { ran.push(tag); const w = { ...v, n: v.n + 1, by: tag }; put(file, w); c.note(w); return jsonCopy(v); };
  // 1. The edit by hand while the read is out; a save comes meanwhile and waits for that read.
  holdNext = 1;
  const s1 = settle(c.update(step('s1')));
  await until(() => held.length === 1, 2000, 'the first read has its bytes');
  put(file, { n: 50, hand: true });
  c.note({ n: 50, hand: true, noted: true });
  await wait(150);
  const s2 = settle(c.update(step('s2')));
  const r1 = await s1;
  held.shift()();
  const r2 = await s2;
  // 2. A newer read (fresh) lands while a given-up read with older bytes is out.
  holdNext = 1;
  const s3 = settle(c.update(step('s3')));
  await until(() => held.length === 1, 2000, 'the third read has its bytes');
  put(file, { n: 70, hand: 2 });
  const f = await c.fresh();
  const r3 = await s3;
  held.shift()();
  await wait(100);
  const afterNewerRead = jsonCopy(c.get());
  // 3. A note() lands while a given-up read with older bytes is out.
  holdNext = 1;
  const s4 = settle(c.update(step('s4')));
  await until(() => held.length === 1, 2000, 'the fourth read has its bytes');
  c.note({ n: 80, noted: 3 });
  const r4 = await s4;
  held.shift()();
  await wait(100);
  const afterNote = jsonCopy(c.get());
  assert.deepEqual(
    { answers: [r1.v, r2.v, r3.v, r4.v], ran, fresh: f, afterNewerRead, afterNote, file: onDisk(file) },
    { answers: ['late', { n: 50, hand: true }, 'late', 'late'], ran: ['s2'], fresh: { n: 70, hand: 2 }, afterNewerRead: { n: 70, hand: 2 }, afterNote: { n: 80, noted: 3 }, file: { n: 70, hand: 2 } });
});

test('GUARD A2 (unit): saves, fresh() and get() looks mixed over a hang and a recovery (the held reads let go newest first): no save runs on bytes read before the save ahead of it wrote, the saves that run keep their order, every caller is answered (late or with its value) and none is left waiting', async () => {
  const file = stateFile(inMemory('sofc6-a2-'), { n: 0 });
  const d = heldDisk();
  const c = sf.cached({ file, parse, fsp: d.fsp, readMs: 400, retryMs: 700, gapMs: 0 });
  const ran = [];
  const answers = [];
  let k = 0;
  const save = () => {
    const i = ++k;
    answers.push(settle(c.update((v) => { ran.push({ i, read: v.n }); const w = { n: v.n + 1, by: i }; put(file, w); c.note(w); return w.n; })).then((r) => ({ i, v: r.v })));
  };
  const fresh = () => answers.push(settle(c.fresh().then((v) => `fresh ${v.n}`)).then((r) => ({ i: 'fresh', v: r.v })));
  const at = timeline();
  save(); fresh(); c.get(); save(); save();
  await at(150); c.get(); save(); fresh();
  await at(500); save(); c.get();
  await at(800); save(); fresh(); // the first read is past the retry time: one more read is out
  await at(950);
  d.hold = false;
  d.releaseAll(); // the disk answers, the newest read first
  const firstAfter = k + 1;
  save(); fresh(); save(); c.get(); save();
  await at(1300); save();
  const all = await Promise.race([Promise.all(answers), wait(5000).then(() => 'pending')]);
  assert.notEqual(all, 'pending', 'a caller was left waiting');
  const inOrder = ran.every((x, j) => x.read === j && (j === 0 || x.i > ran[j - 1].i));
  const afterRecovery = all.filter((a) => a.i !== 'fresh' && a.i >= firstAfter).map((a) => typeof a.v);
  const odd = all.filter((a) => a.v !== 'late' && !(typeof a.v === 'number') && !/^fresh \d+$/.test(String(a.v)));
  assert.deepEqual(
    { inOrder: inOrder || ran, fileIsLastSave: onDisk(file).n === ran.length, savesAfterRecovery: afterRecovery, odd },
    { inOrder: true, fileIsLastSave: true, savesAfterRecovery: ['number', 'number', 'number', 'number'], odd: [] });
});

test('GUARD A3 (unit): a disk that answers each read just under the ceiling, for a long run: 15 saves at once all land in their order; a disk whose stats answer but whose reads hang: saves coming every 100 ms are each answered late about one ceiling after their call, and no more than two reads are ever out', async () => {
  // 1. slow, but answering: each read 300 ms of a 500 ms ceiling
  const file = stateFile(inMemory('sofc6-a3-'), { n: 1 });
  const slow = { ...fs.promises, open: async (...a) => { await wait(300); return fs.promises.open(...a); } };
  const c = sf.cached({ file, parse, fsp: slow, readMs: 500, retryMs: 5000, gapMs: 60_000 });
  const t0 = Date.now();
  const r = await Promise.all(Array.from({ length: 15 }, (_, i) => settle(c.update((v) => { const w = { n: v.n + 1, by: i }; put(file, w); c.note(w); return w.n; }), t0)));
  // 2. stats answer (the looks come back), reads hang
  const file2 = stateFile(inMemory('sofc6-a3b-'), { n: 1 });
  let opens = 0;
  const c2 = sf.cached({ file: file2, parse, fsp: { ...fs.promises, open: () => { opens++; return never(); } }, readMs: 300, retryMs: 600, gapMs: 0 });
  const looks = setInterval(() => c2.get(), 20);
  const late = [];
  try {
    for (let i = 0; i < 15; i++) {
      late.push(settle(c2.update((v) => v.n)));
      if (i === 5) put(file2, { n: 2 }); // an edit by hand: the next look reads too
      await wait(100);
    }
  } finally { clearInterval(looks); }
  const l = await Promise.all(late);
  assert.deepEqual(
    { slow: r.map((x) => x.v), file: onDisk(file), hang: l.map((x) => x.v), aboutOneCeiling: l.every((x) => x.ms >= 290 && x.ms < 300 + 300) || l.map((x) => x.ms).join(', '), opens: opens <= 2 ? 'at most 2' : opens },
    { slow: Array.from({ length: 15 }, (_, i) => i + 2), file: { n: 16, by: 14 }, hang: Array(15).fill('late'), aboutOneCeiling: true, opens: 'at most 2' },
    `slow answered at ${r.map((x) => x.ms).join(', ')} ms`);
});

test('GUARD A4 (unit): one more read is counted from the START of the read that is out (not from its give-up), never a third while both are out, and when one of the two comes back late the save waiting then reads at once and lands', async () => {
  const file = stateFile(inMemory('sofc6-a4-'), { n: 1 });
  const d = heldDisk();
  const readMs = 400;
  const retryMs = 1000;
  const c = sf.cached({ file, parse, fsp: d.fsp, readMs, retryMs, gapMs: 60_000 });
  const save = () => settle(c.update((v) => { const w = { n: v.n + 1 }; put(file, w); c.note(w); return w.n; }));
  const at = timeline();
  const s1 = save(); // read 1 starts, and hangs; s1 is late at 400
  await at(500); const s2 = save(); // waits for read 1 (not stale yet), no read of its own; late at 900
  await at(700); const s3 = save(); // still waiting when read 1 is stale at 1000: read 2 starts for it then
  await at(950); const opensBeforeRetry = d.opens.length;
  await at(1500); const s4 = save(); // waits for read 2; late at 1900
  await at(2100); const s5 = save(); // both reads out and stale: no third
  await at(2300); const opensBothStale = d.opens.length;
  d.hold = false;
  const back = Date.now();
  d.opens[0].release(); // read 1 comes back, late
  const r5 = await s5;
  const landedIn = Date.now() - back;
  const r6 = await save();
  if (d.opens[1].release) d.opens[1].release();
  const gap = d.opens[1].at - d.opens[0].at;
  assert.deepEqual(
    { answers: [(await s1).v, (await s2).v, (await s3).v, (await s4).v, r5.v, r6.v], opensBeforeRetry, retry: gap >= retryMs - 20 && gap < retryMs + 250 ? 'from the read\'s start' : `${gap} ms after it`, opensBothStale, atOnce: landedIn < 250 || `${landedIn} ms`, opens: d.opens.length, file: onDisk(file) },
    { answers: ['late', 'late', 'late', 'late', 2, 3], opensBeforeRetry: 1, retry: 'from the read\'s start', opensBothStale: 2, atOnce: true, opens: 4, file: { n: 3 } });
});

test('GUARD A5 (unit): a cut-short text, EACCES, EIO, a FIFO or an oversized file put in the file\'s place while a read hangs: once the disk answers the slot is free (the next save is answered at once, not late), a file that cannot be read is said once however many saves read it, and saves land again', async () => {
  const out = {};
  for (const kind of ['parse', 'EACCES', 'EIO', 'fifo', 'oversized']) {
    const file = stateFile(inMemory(`sofc6-a5-${kind}-`), { n: 1 });
    const d = heldDisk();
    const logs = [];
    const c = sf.cached({ file, parse, fsp: d.fsp, readMs: 300, retryMs: 60_000, gapMs: 60_000, cap: 64, log: (l) => logs.push(String(l)), label: 'a5' });
    const save = () => settle(c.update((v) => { const w = { n: v.n + 1 }; put(file, w); c.note(w); return w.n; }));
    const s1 = save();
    await until(() => d.opens.length === 1, 2000, 'the read is out');
    if (kind === 'parse') fs.writeFileSync(file, '{"n": 1,');
    if (kind === 'fifo') { fs.rmSync(file); execFileSync('mkfifo', [file]); }
    if (kind === 'oversized') fs.writeFileSync(file, JSON.stringify({ n: 1, pad: 'x'.repeat(100) }));
    if (kind === 'EACCES' || kind === 'EIO') d.fail = kind;
    const r1 = await s1;
    d.hold = false;
    d.opens[0].release(); // the disk answers
    await wait(50);
    const next = [];
    for (let i = 0; i < 3; i++) next.push(await save());
    if (kind === 'parse') { put(file, { n: 5 }); next.push(await save()); }
    out[kind] = {
      first: r1.v,
      next: next.map((x) => `${/JSON/.test(String(x.v)) ? 'parse error' : x.v}${x.ms < 250 ? '' : ` after ${x.ms} ms`}`),
      said: logs.filter((l) => !/was not read within/.test(l)).length,
    };
  }
  const lands = { first: 'late', next: ['2', '3', '4'], said: 1 };
  assert.deepEqual(out, {
    parse: { first: 'late', next: ['parse error', 'parse error', 'parse error', '6'], said: 0 },
    EACCES: lands, EIO: lands, fifo: lands, oversized: lands,
  });
});

test('GUARD A6 (unit): 1000 saves and 10 fresh() nobody waits for, while a read hangs: every save is answered late about one ceiling after the burst, the late line is said once, and afterwards no timer is left (process.getActiveResourcesInfo() as before) and no rejection went unhandled', async () => {
  const file = stateFile(inMemory('sofc6-a6-'), { n: 1 });
  const logs = [];
  const timers = () => process.getActiveResourcesInfo().filter((x) => x === 'Timeout').length;
  const before = timers();
  let opens = 0;
  const c = sf.cached({ file, parse, fsp: { ...fs.promises, open: () => { opens++; return never(); } }, readMs: 300, retryMs: 600, gapMs: 60_000, log: (l) => logs.push(String(l)) });
  const t0 = Date.now();
  const saves = [];
  for (let i = 0; i < 1000; i++) saves.push(settle(c.update((v) => v.n), t0));
  for (let i = 0; i < 10; i++) c.fresh();
  const r = await Promise.all(saves);
  const worst = Math.max(...r.map((x) => x.ms));
  await wait(600 + 400); // past the retry time: that timer has run too
  assert.deepEqual(
    { late: r.filter((x) => x.v === 'late').length, aboutOneCeiling: worst < 300 + 500 || `${worst} ms`, lines: logs.filter((l) => /was not read within/.test(l)).length, timersLeft: timers() - before, reads: opens, unhandled },
    { late: 1000, aboutOneCeiling: true, lines: 1, timersLeft: 0, reads: 2, unhandled: [] }); // one for the saves, one for the fresh() slot
});

/** A seeded random stream (mulberry32): the same rounds every run. */
const seeded = (seed) => { let x = seed >>> 0; return () => { x = (x + 0x6D2B79F5) >>> 0; let t = x; t = Math.imul(t ^ (t >>> 15), t | 1); t ^= t + Math.imul(t ^ (t >>> 7), t | 61); return ((t ^ (t >>> 14)) >>> 0) / 4294967296; }; };

test('GUARD A7 (unit, fuzz): 12 seeded rounds of saves, fresh() and looks over reads that answer at once, slowly, not until the round ends, or with EIO, some answering with bytes taken before: no save runs on bytes from before the save ahead of it wrote, the saves that run keep their order, memory never goes back, and every caller is answered (the checks hold under any timing)', async (t) => {
  const bad = [];
  const seen = { late: 0, landed: 0, heldReads: 0 };
  for (let seed = 1; seed <= 12; seed++) {
    const ops = seeded(seed * 7919);
    const disk = seeded(seed * 104729);
    const file = stateFile(inMemory('sofc6-a7-'), { n: 0 });
    const held = [];
    let ending = false;
    const fsp = {
      ...fs.promises,
      open: (...a) => {
        const r = disk();
        if (ending || r < 0.4) return fs.promises.open(...a);
        if (r < 0.7) return wait(Math.floor(disk() * 250)).then(() => fs.promises.open(...a));
        if (r < 0.9) return new Promise((ok, no) => held.push(() => fs.promises.open(...a).then(ok, no)));
        return Promise.reject(Object.assign(new Error('EIO: injected'), { code: 'EIO' }));
      },
      // the bytes taken now, the answer given later
      readFile: async (...a) => { const text = await fs.promises.readFile(...a); if (!ending && disk() < 0.3) await wait(Math.floor(disk() * 250)); return text; },
    };
    const c = sf.cached({ file, parse, fsp, readMs: 150, retryMs: 300, gapMs: 0 });
    const ran = [];
    const answers = [];
    const memory = [];
    let k = 0;
    for (let op = 0; op < 40; op++) {
      const r = ops();
      if (r < 0.65) {
        const i = ++k;
        answers.push(settle(c.update((v) => { ran.push({ i, read: v.n }); const w = { n: v.n + 1 }; put(file, w); c.note(w); return w.n; })));
      } else if (r < 0.8) answers.push(settle(c.fresh()));
      else memory.push(c.get().n);
      if (ops() < 0.7) await wait(Math.floor(ops() * 30));
    }
    ending = true;
    seen.heldReads += held.length;
    for (const go of held.splice(0)) go();
    const all = await Promise.race([Promise.all(answers), wait(5000).then(() => null)]);
    if (all) for (const a of all) { if (a.v === 'late') seen.late++; else seen.landed++; }
    for (const go of held.splice(0)) go();
    const last = await settle(c.update((v) => { ran.push({ i: ++k, read: v.n }); const w = { n: v.n + 1 }; put(file, w); c.note(w); return w.n; }));
    const problems = [];
    if (!all) problems.push('a caller left waiting');
    else if (all.some((a) => /^threw/.test(String(a.v)))) problems.push(`threw: ${all.filter((a) => /^threw/.test(String(a.v))).map((a) => a.v).join('; ')}`);
    if (!ran.every((x, j) => x.read === j && (j === 0 || x.i > ran[j - 1].i))) problems.push(`saves ran ${JSON.stringify(ran)}`);
    if (!memory.every((m, j) => j === 0 || m >= memory[j - 1])) problems.push(`memory went back: ${memory.join(',')}`);
    if (last.v !== ran.length || onDisk(file).n !== ran.length) problems.push(`last save ${last.v}, file ${onDisk(file).n}, saves that ran ${ran.length}`);
    if (problems.length) bad.push(`seed ${seed}: ${problems.join(' | ')}`);
  }
  t.diagnostic(`answered late ${seen.late}, with a value ${seen.landed}; reads held to a round's end ${seen.heldReads}`);
  assert.deepEqual(bad, []);
});

// --- B. The projects folder's birth time (lifted) -----------------------------------

const PROJECT_NAMES = ['UUID_RE', 'projectPath', 'loadProject', 'projectIdOf', 'CEILING_MEMO_MS', 'projectsMemo',
  'PROJECTS_STAT_FANOUT', 'projectsById', 'projectUnread', 'projectWritten', 'refreshProjects', 'refreshProjectsAfter',
  'PROJECTS_DECIDE_MS', 'projectsDecide', 'PROJECTS_WATCH_MS', 'startProjectsWatch', 'retryProjectsWatch',
  'projectsStale', 'projectsFresh', 'saveProject', 'listProjects'];
/** The project functions, lifted; `stat(st, p)` stands in for every stat of a path (sync and promised); `stats` counts them by path. */
function projectsBox(dir, { stat = (st) => st } = {}) {
  const logs = [];
  const live = new Set(); // the folder watches open now
  const stats = new Map();
  const count = (p) => stats.set(String(p), (stats.get(String(p)) || 0) + 1);
  const watch = (...a) => {
    const h = fs.watch(...a);
    live.add(h);
    const close = h.close.bind(h);
    h.close = () => { live.delete(h); return close(); };
    return h;
  };
  const fsBox = {
    ...fs, watch,
    statSync: (p, ...o) => { count(p); return stat(fs.statSync(p, ...o), String(p)); },
    promises: { ...fs.promises, stat: async (p, ...o) => { count(p); return stat(await fs.promises.stat(p, ...o), String(p)); } },
  };
  const b = lift(PROJECT_NAMES, {
    fs: fsBox, path, stateFileLib: sf, projectsLib, PROJECTS_DIR: dir, jsonCopy,
    log: (l) => logs.push(String(l)), forgetCeilings: () => { }, setTimeout, clearTimeout,
  });
  b.logs = logs;
  b.live = live;
  b.stats = stats;
  b.names = () => [...b.projectsMemo.byId.values()].map((p) => p.name).sort();
  b.close = () => {
    for (const h of [...live]) h.close();
    const w = b.projectsMemo.watch;
    for (const tm of [w.kick, w.retry]) if (tm) clearTimeout(tm);
  };
  return b;
}
const proj = (id, name) => ({ id, name, slug: name.toLowerCase().replace(/[^a-z0-9]+/g, '-'), kind: 'software', status: 'drafting', cwd: os.tmpdir(), members: [], createdAt: 1, updatedAt: 1, rev: 1 });
function byHand(dir, p) {
  const f = path.join(dir, `${p.id}.json`);
  fs.writeFileSync(`${f}.edit`, JSON.stringify(p, null, 2), { mode: 0o600 });
  fs.renameSync(`${f}.edit`, f);
}
const restarts = (b) => b.logs.filter((l) => /was (replaced|removed)|watching .* again|could not watch|watch died/.test(l));
/** How a process's stats give the folder's and its parent's birth times. */
const BIRTHS = {
  real: () => undefined,
  ctime: (dir, parent) => (st, p) => (st && (p === dir || p === parent) ? { ...st, birthtimeMs: st.ctimeMs } : st),
  none: (dir, parent) => (st, p) => (st && (p === dir || p === parent) ? { ...st, birthtimeMs: 0 } : st),
  ctimeParentNone: (dir, parent) => (st, p) => (!st ? st : p === dir ? { ...st, birthtimeMs: st.ctimeMs } : p === parent ? { ...st, birthtimeMs: 0 } : st),
};
/** 30 of the daemon's own saves in three bursts, then an edit by hand; what the watch did. */
async function ownSaves(b, dir, real = dir) {
  const handle = b.projectsMemo.watch.handle;
  for (let k = 0; k < 3; k++) {
    for (let i = 0; i < 10; i++) b.saveProject(proj(crypto.randomUUID(), `Own ${k}-${i}`));
    await wait(300); // the watch's refresh of this burst has run; the folder's ctime moves on
  }
  byHand(real, proj(crypto.randomUUID(), 'By hand'));
  let seen = true;
  try { await until(() => b.names().includes('By hand'), 3000, 'the edit by hand read through the watch'); } catch { seen = false; }
  await wait(300);
  return { same: !!handle && b.projectsMemo.watch.handle === handle, said: restarts(b), open: b.live.size, seen, listed: b.names().length };
}

test('GUARD B1 (lifted): the daemon\'s own saves (30 tmp+renames of <uuid>.json in three bursts) and an edit by hand never restart the watch nor say anything, with real births, births that follow ctime (no statx: the parent-stat path), no births (0), and births that follow ctime under a parent with none', async () => {
  const out = {};
  for (const mode of Object.keys(BIRTHS)) {
    const root = scratch('sofc6-b1-');
    const dir = path.join(root, 'projects');
    fs.mkdirSync(dir);
    const b = projectsBox(dir, { stat: BIRTHS[mode](dir, root) });
    b.projectsById();
    try { out[mode] = await ownSaves(b, dir); } finally { b.close(); }
  }
  const quiet = { same: true, said: [], open: 1, seen: true, listed: 31 };
  assert.deepEqual(out, { real: quiet, ctime: quiet, none: quiet, ctimeParentNone: quiet });
});

test('GUARD B2 (lifted): the folder, holding a stray entry named like it, removed and made again from a backup with its inode given back, is watched anew on both paths: real births (it changed after it was made: no parent stat), and births equal to the ctimes the folders had when made, under a parent whose birth is real (the parent asked); said once, the next edit by hand seen', async () => {
  const out = {};
  for (const mode of ['apart', 'equal']) {
    const root = scratch('sofc6-b2-');
    const dir = path.join(root, 'projects');
    await wait(50); // the parent's ctime moves past its birth when the folder is made in it
    fs.mkdirSync(path.join(dir, 'projects'), { recursive: true }); // the stray entry, there before the watch
    if (mode === 'apart') { await wait(50); byHand(dir, proj(crypto.randomUUID(), 'Before')); }
    const was = fs.statSync(dir);
    const firstCtime = new Map(); // a folder's real birth -> its ctime when first seen: a birth equal to the ctime it had then
    const b = projectsBox(dir, {
      stat: (st, p) => {
        if (!st || p !== dir) return st;
        const v = { ...st, dev: was.dev, ino: was.ino }; // the inode given back
        if (mode === 'equal') {
          if (!firstCtime.has(st.birthtimeMs)) firstCtime.set(st.birthtimeMs, st.ctimeMs);
          v.birthtimeMs = firstCtime.get(st.birthtimeMs);
        }
        return v;
      },
    });
    b.projectsById();
    try {
      await until(() => b.projectsMemo.watch.inner === true, 2000, 'the stray entry known');
      await wait(200);
      const parentBefore = b.stats.get(root) || 0;
      fs.rmSync(dir, { recursive: true }); // the restore: the folder removed...
      fs.mkdirSync(path.join(dir, 'projects'), { recursive: true }); // ...and made again, stray entry and all
      await wait(500);
      byHand(dir, proj(crypto.randomUUID(), 'After'));
      let seen = true;
      try { await until(() => b.names().includes('After'), 3000, 'a project added by hand after the restore'); } catch { seen = false; }
      await wait(300);
      out[mode] = { seen, said: restarts(b).length, open: b.live.size, parentAsked: (b.stats.get(root) || 0) > parentBefore };
    } finally { b.close(); }
  }
  assert.deepEqual(out, { apart: { seen: true, said: 1, open: 1, parentAsked: false }, equal: { seen: true, said: 1, open: 1, parentAsked: true } });
});

test('FINDING B4 (lifted): where births follow ctime (a stat made without statx), once the daemon has saved one project EVERY refresh stats the parent folder again in steady state, nothing changing (20 refreshes: 20 parent stats), though the answer can never change; with real births none (lib/statefile.js bornAgain: "the extra stat only in that last case" is every refresh here)', async () => {
  const out = {};
  for (const mode of ['real', 'ctime']) {
    const root = scratch('sofc6-b4-');
    const dir = path.join(root, 'projects');
    fs.mkdirSync(dir);
    const b = projectsBox(dir, { stat: BIRTHS[mode](dir, root) });
    b.projectsById();
    try {
      b.saveProject(proj(crypto.randomUUID(), 'One'));
      await wait(400); // the watch's refresh of that save has run
      await b.refreshProjects();
      const from = b.stats.get(root) || 0;
      for (let i = 0; i < 20; i++) await b.refreshProjects();
      const n = (b.stats.get(root) || 0) - from;
      out[mode] = { parentStats: n <= 2 ? 'at most 2' : n, said: restarts(b).length };
    } finally { b.close(); }
  }
  assert.deepEqual(out, { real: { parentStats: 'at most 2', said: 0 }, ctime: { parentStats: 'at most 2', said: 0 } });
});

test('GUARD B5 (lifted): the projects folder itself a link to a folder on another disk (check 3\'s D1 layout): 30 own saves and an edit by hand never restart the watch (no restart loop), with real births, births that follow ctime and no births on every stat', async () => {
  const out = {};
  for (const mode of ['real', 'ctime', 'none']) {
    const root = scratch('sofc6-b5-');
    const real = path.join(root, 'disk2', 'huginn-projects');
    fs.mkdirSync(real, { recursive: true });
    fs.mkdirSync(path.join(root, 'data1'));
    await wait(50); // the data folder's ctime moves past its birth when the link is made in it
    const dir = path.join(root, 'data1', 'projects');
    fs.symlinkSync(real, dir);
    const b = projectsBox(dir, { stat: BIRTHS[mode](dir, path.dirname(dir)) });
    b.projectsById();
    try { out[mode] = await ownSaves(b, dir, real); } finally { b.close(); }
  }
  const quiet = { same: true, said: [], open: 1, seen: true, listed: 31 };
  assert.deepEqual(out, { real: quiet, ctime: quiet, none: quiet });
});

// --- C. A real daemon -------------------------------------------------------------

let PORT = 11180 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block

test('GUARD C (daemon): the headroom settings file\'s reads held by a slow disk under the data dir: 5 PATCHes at once are each answered (503 or 200) within about 3 s, GET /v1/sessions answers meanwhile, once the disk answers the next PATCH lands, and the daemon logs no "loop: held"', async (t) => {
  const root = inMemory('sofc6-c-');
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(root, d));
  const token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(root, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(root, 'relay.sh'), `printf 'sent\\n' >> '${path.join(root, 'relay.log')}'\n`, { mode: 0o700 });
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  const data = path.join(root, 'data');
  const gate = path.join(root, 'slow.gate');
  const settingsFile = path.join(data, 'headroom-settings.json');
  PORT = await freePortInBlock(11180, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(root, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: data,
      HUGINN_APPD_TOKEN_FILE: path.join(root, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(root, 'state'),
      HUGINN_APPD_WORKDIR: root,
      HUGINN_APPD_TMUX_SOCKET: `huginn-sofc6-${process.pid}`,
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(root, 'relay.sh'),
      HUGINN_APPD_LOOP_LAG_MS: '250',
      NODE_OPTIONS: `--require ${path.join(__dirname, 'state-offloop-slowdisk.js')}`,
      SLOWDISK_ROOT: data,
      SLOWDISK_GATE: gate,
      SLOWDISK_LOG: path.join(root, 'slow.log'),
      SLOWDISK_MS: '4000',
      SLOWDISK_ONLY: '^headroom-settings\\.json(\\.tmp)?$',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemons.push(child);
  let out = '';
  child.stdout.on('data', (b) => { out += b; });
  child.stderr.on('data', (b) => { out += b; });
  const api = async (p, init = {}) => {
    const t0 = Date.now();
    const r = await fetch(BASE + p, { ...init, headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json', ...(init.headers || {}) } })
      .then(async (res) => ({ status: res.status, text: await res.text() }), (e) => ({ status: 0, text: String((e && e.cause && e.cause.code) || e) }));
    return { ...r, ms: Date.now() - t0 };
  };
  const patch = (cooldownMs) => api('/v1/headroom/settings', { method: 'PATCH', body: JSON.stringify({ cooldownMs }) });
  try {
    await until(async () => (await api('/v1/ping')).status === 200, 30_000, `the daemon answering (${out.slice(-400)})`);
    await ownDaemon(child, () => out, PORT);   // what answered is this daemon, or the error says what it printed
    if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
    const first = await patch(1000); // the file is made, the disk still quick
    await wait(1200);
    const from = out.length;
    fs.writeFileSync(gate, '4000'); // from here every read of the settings file waits 4 s
    const t0 = Date.now();
    const five = [2001, 2002, 2003, 2004, 2005].map((v) => patch(v));
    await wait(300);
    const sessions = await api('/v1/sessions');
    const answers = await Promise.all(five);
    fs.rmSync(gate); // the disk answers again; the read still out comes back at about 4 s
    const left = t0 + 4600 - Date.now();
    if (left > 0) await wait(left);
    const next = await patch(3333);
    await wait(300);
    const holds = [...out.slice(from).matchAll(/loop: held (\d+) ms/g)].map((m) => Number(m[1]));
    let onFile = null;
    try { onFile = JSON.parse(fs.readFileSync(settingsFile, 'utf8')).cooldownMs; } catch { /* none */ }
    t.diagnostic(`the five: ${answers.map((a) => `${a.status} in ${a.ms} ms`).join(', ')}; sessions ${sessions.status} in ${sessions.ms} ms; next ${next.status} in ${next.ms} ms`);
    assert.deepEqual(
      { first: first.status, five: answers.map((a) => (a.status === 503 || a.status === 200) && a.ms < 3000 ? 'answered' : `${a.status} after ${a.ms} ms`), sessions: sessions.status === 200 && sessions.ms < 1500 ? 'answered' : `${sessions.status} after ${sessions.ms} ms`, next: next.status === 200 && next.ms < 1500 ? 'landed' : `${next.status} after ${next.ms} ms: ${next.text.slice(0, 200)}`, onFile, holds, hangSaid: /headroom: \S+ was not read within 2000 ms/.test(out.slice(from)) },
      { first: 200, five: Array(5).fill('answered'), sessions: 'answered', next: 'landed', onFile: 3333, holds: [], hangSaid: true },
      out.slice(-2000));
  } finally {
    await stopDaemon(child);
  }
});
