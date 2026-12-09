'use strict';
// The fifth check of the state files kept off the loop: ONE READ AT A TIME, the
// rule chosen for lib/statefile.js cached() after check 4 (FINDING 1b/1c). One
// read of the file out at a time from update(); a step that needs a read while
// one is out waits for it, its ceiling counted from when update() was called;
// when that read comes back in time the step reads the file on its own; a read
// out longer than retryMs lets ONE more read start, never a third; fresh() has a
// one-at-a-time slot of its own; the look get() starts shares the bound.
// A test named FINDING fails on the code before that change; a GUARD passes
// before and after it. Nothing here starts a daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const sf = require('../lib/statefile');

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
after(() => { for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true }); });
async function until(fn, ms, what) {
  const t0 = Date.now();
  for (;;) {
    if (fn()) return;
    if (Date.now() - t0 > ms) throw new Error(`timed out after ${ms} ms: ${what}`);
    await wait(10);
  }
}
const parse = (t) => (t == null ? {} : JSON.parse(t));
const LATE_LINE = /was not read within/;
function stateFile(dir, v = { n: 1 }) { const file = path.join(dir, 'state.json'); fs.writeFileSync(file, JSON.stringify(v)); return file; }
/** A write as this daemon makes it, or as an edit by hand lands: a tmp, then a rename. */
const put = (file, v) => { fs.writeFileSync(`${file}.tmp`, JSON.stringify(v)); fs.renameSync(`${file}.tmp`, file); };
const onDisk = (file) => JSON.parse(fs.readFileSync(file, 'utf8'));
/** A step's answer: its value, 'late' (isLate) or what it threw; `ms` counted from `t0`. */
const settle = (p, t0 = Date.now()) => p.then((v) => ({ v, ms: Date.now() - t0 }),
  (e) => ({ v: sf.isLate(e) ? 'late' : `threw: ${e.message}`, ms: Date.now() - t0 }));

/**
 * A disk that hangs while `hung` is set: every open (and every stat, with `stat`)
 * begun then waits for answer(). Counts the calls, when each open began, and the
 * most calls out at once (on a real disk that hangs, each one holds a pool thread).
 */
function hangingDisk({ stat = false } = {}) {
  const d = { hung: false, opens: 0, stats: 0, out: 0, most: 0, openedAt: [], waiting: [] };
  const call = async (real) => {
    d.out++;
    d.most = Math.max(d.most, d.out);
    try {
      if (d.hung) await new Promise((ok) => d.waiting.push(ok));
      return await real();
    } finally { d.out--; }
  };
  d.answer = () => { d.hung = false; for (const go of d.waiting.splice(0)) go(); };
  d.fsp = {
    ...fs.promises,
    open: (...a) => { d.opens++; d.openedAt.push(Date.now()); return call(() => fs.promises.open(...a)); },
    ...(stat ? { stat: (...a) => { d.stats++; return call(() => fs.promises.stat(...a)); } } : {}),
  };
  return d;
}

/**
 * Reads whose ANSWER the test holds: the next `next` reads take their bytes at
 * once (the file as it is then) and hand them back at release(). Counts the
 * opens and the closes (a read has come back once its file is closed).
 */
function heldReads() {
  const h = { next: 0, opens: 0, closed: 0, held: [] };
  h.fsp = {
    ...fs.promises,
    open: async (...a) => {
      h.opens++;
      const fh = await fs.promises.open(...a);
      const close = fh.close.bind(fh);
      fh.close = async () => { try { return await close(); } finally { h.closed++; } };
      return fh;
    },
    readFile: async (...a) => {
      const text = await fs.promises.readFile(...a);
      if (h.next > 0) { h.next--; await new Promise((ok) => h.held.push(ok)); }
      return text;
    },
  };
  h.release = () => { for (const go of h.held.splice(0)) go(); };
  return h;
}

test('FINDING a (unit): two reads that never return: no third read ever starts; every step is answered late at about its own ceiling, whether it came with the first read, while that read was out, once it was past the retry time (one more read starts, and never returns either) or once both were; the streak is said once; when the disk answers, the next save reads and lands', async () => {
  const file = stateFile(scratch('sof-c5-a-'));
  const d = hangingDisk();
  const logs = [];
  const readMs = 300;
  const retryMs = 900;
  const c = sf.cached({ file, parse, fsp: d.fsp, readMs, retryMs, gapMs: 60_000, log: (l) => logs.push(String(l)), label: 'c5' });
  const ran = [];
  const burst = async (k) => {
    const t0 = Date.now();
    const r = await Promise.all(Array.from({ length: k }, () => settle(c.update((v) => { ran.push(v); return v.n; }), t0)));
    const slowest = Math.max(...r.map((x) => x.ms));
    return { answers: r.map((x) => x.v), aboutOneCeiling: slowest < readMs + 300 ? true : `the slowest answered after ${slowest} ms`, opens: d.opens };
  };
  d.hung = true;
  const start = Date.now();
  const first = await burst(4); // the first read starts and never returns; three steps came with it
  await wait(Math.max(0, 450 - (Date.now() - start)));
  const whileOut = await burst(2); // it is out and not past the retry time
  // Past the retry time however it is counted (from the read's start, or from when it was given up).
  await wait(Math.max(0, start + retryMs + readMs + 150 - Date.now()));
  const oneMore = await burst(3); // one more read starts; it never returns either
  await wait(Math.max(0, (d.openedAt[1] || Date.now()) + retryMs + readMs + 150 - Date.now()));
  const bothPast = await burst(3); // both reads past the retry time: no third read
  const most = d.most;
  d.answer(); // the disk answers: both reads come back, late
  await until(() => d.out === 0, 3000, 'both reads have come back');
  const next = await c.update((v) => { const w = { n: v.n + 1 }; put(file, w); c.note(w); return w.n; });
  const late = (k) => Array.from({ length: k }, () => 'late');
  assert.deepEqual(
    { first, whileOut, oneMore, bothPast, most, ran, said: logs.filter((l) => LATE_LINE.test(l)).length, next, file: onDisk(file) },
    {
      first: { answers: late(4), aboutOneCeiling: true, opens: 1 },
      whileOut: { answers: late(2), aboutOneCeiling: true, opens: 1 },
      oneMore: { answers: late(3), aboutOneCeiling: true, opens: 2 },
      bothPast: { answers: late(3), aboutOneCeiling: true, opens: 2 },
      most: 2, ran: [], said: 1, next: 2, file: { n: 2 },
    }, logs.join('\n'));
});

test('FINDING b (unit): a step that came while a read was out and whose wait ended before the disk answered is answered late at its own ceiling (not before it), never runs and never starts a read, even when the disk answers a moment later; the step after it reads and lands', async () => {
  const file = stateFile(scratch('sof-c5-b-'));
  const h = heldReads();
  const readMs = 300;
  const c = sf.cached({ file, parse, fsp: h.fsp, readMs, gapMs: 60_000 });
  const ran = [];
  const step = (tag) => (v) => { ran.push(tag); const w = { n: v.n + 1, by: tag }; put(file, w); c.note(w); return w.n; };
  h.next = 1;
  const first = settle(c.update(step('first'))); // its read takes the bytes now; their answer is held
  await until(() => h.held.length === 1, 2000, 'the first step has read');
  await wait(150);
  const second = await settle(c.update(step('second'))); // its ceiling ends about 150 ms after the first one's
  const opensWhenAnswered = h.opens;
  h.release(); // the disk answers a moment after
  await until(() => h.closed >= h.opens, 2000, 'every read has come back');
  await wait(100);
  const afterIt = { opens: h.opens, ran: [...ran], file: onDisk(file) };
  const next = await c.update(step('next'));
  assert.deepEqual(
    { first: (await first).v, second: second.v, atItsCeiling: second.ms >= readMs - 50 && second.ms < readMs + 300 ? true : `${second.ms} ms`, opensWhenAnswered, afterIt, next, file: onDisk(file) },
    { first: 'late', second: 'late', atItsCeiling: true, opensWhenAnswered: 1, afterIt: { opens: 1, ran: [], file: { n: 1 } }, next: 2, file: { n: 2, by: 'next' } });
});

test('GUARD c (unit): a read that never returns, then one more read once it is past the retry time: after that read comes back, each step reads the file on its own and lands in its order while the first read is still out, and so does a later burst', async () => {
  const file = stateFile(scratch('sof-c5-c-'));
  const d = hangingDisk();
  const readMs = 400;
  const retryMs = 600;
  const c = sf.cached({ file, parse, fsp: d.fsp, readMs, retryMs, gapMs: 60_000 });
  const save = (v) => { put(file, v); c.note(v); return v.n; };
  d.hung = true;
  const t0 = Date.now();
  const lost = await settle(c.update((v) => save({ n: v.n + 100 })));
  d.hung = false; // new reads are answered; the first one stays out
  await wait(Math.max(0, t0 + retryMs + readMs + 150 - Date.now()));
  const burst1 = (await Promise.all([1, 2, 3].map(() => settle(c.update((v) => save({ n: v.n + 1 })))))).map((x) => x.v);
  await wait(retryMs);
  const burst2 = (await Promise.all([1, 2].map(() => settle(c.update((v) => save({ n: v.n + 1 })))))).map((x) => x.v);
  const stillOut = d.out;
  const opens = d.opens;
  d.answer();
  await until(() => d.out === 0, 2000, 'the first read has come back');
  assert.deepEqual({ lost: lost.v, burst1, burst2, stillOut, opens, file: onDisk(file), memory: c.get() },
    { lost: 'late', burst1: [2, 3, 4], burst2: [5, 6], stillOut: 1, opens: 6, file: { n: 6 }, memory: { n: 6 } });
});

test('FINDING d (unit): fresh() has a one-at-a-time slot of its own: a second fresh() while the first one\'s read is out starts no read, waits for it, then reads the file on its own (an edit by hand and a save made meanwhile, never the first one\'s bytes); a step reads and lands while a fresh() read is out, and a fresh() answers while a step\'s read is out', async () => {
  const file = stateFile(scratch('sof-c5-d-'));
  const h = heldReads();
  const c = sf.cached({ file, parse, fsp: h.fsp, readMs: 1500, gapMs: 60_000 });
  const save = (v) => { put(file, v); c.note(v); return v.n; };
  h.next = 1;
  const f1 = c.fresh(); // takes { n: 1 } now; its answer is held
  await until(() => h.held.length === 1, 2000, 'the first fresh() has read');
  put(file, { n: 1, hand: true }); // an edit by hand after that read
  const f2 = c.fresh();
  await wait(150);
  const opensWhileFirstOut = h.opens;
  const s1 = await Promise.race([c.update((v) => save({ ...v, n: v.n + 1 })), wait(1000).then(() => 'still waiting after 1 s')]);
  h.release();
  const [r1, r2] = await Promise.all([f1, f2]);
  h.next = 1;
  const s2 = c.update((v) => save({ ...v, n: v.n + 1 }));
  await until(() => h.held.length === 1, 2000, 'the step has read');
  const f3 = await Promise.race([c.fresh(), wait(1000).then(() => 'still waiting after 1 s')]);
  h.release();
  assert.deepEqual({ opensWhileFirstOut, s1, r1, r2, f3, s2: await s2, memory: c.get(), file: onDisk(file) },
    { opensWhileFirstOut: 1, s1: 2, r1: { n: 1 }, r2: { n: 2, hand: true }, f3: { n: 2, hand: true }, s2: 3, memory: { n: 3, hand: true }, file: { n: 3, hand: true } });
});

test('GUARD e (unit): a get() whose look hangs (the disk hangs) never starts a second look however often get() is called, keeps answering the value before, and a save meanwhile is answered late within about one ceiling; once the disk answers, a look serves the edit', async () => {
  const file = stateFile(scratch('sof-c5-e-'));
  const d = hangingDisk({ stat: true });
  const readMs = 300;
  const c = sf.cached({ file, parse, fsp: d.fsp, readMs, gapMs: 0 });
  put(file, { n: 1, hand: true }); // an edit by hand the look would read
  d.hung = true;
  const seen = new Set([JSON.stringify(c.get())]); // a look begins: its stat hangs
  const save = settle(c.update((v) => v.n));
  for (let i = 0; i < 10; i++) { await wait(30); seen.add(JSON.stringify(c.get())); }
  const s = await save;
  const stats = d.stats;
  d.answer();
  await until(() => c.get().hand === true, 3000, 'a look serves the edit once the disk answers');
  assert.deepEqual({ stats, seen: [...seen], save: s.v, aboutOneCeiling: s.ms < readMs + 300 ? true : `${s.ms} ms` },
    { stats: 1, seen: ['{"n":1}'], save: 'late', aboutOneCeiling: true });
});

test('FINDING f (unit): three saves that come while a given-up read is out wait for it; the disk answers well within their ceilings: each reads the file on its own, one after another, and lands in its order, and an edit by hand made after that read took its bytes is kept (nothing is merged onto the given-up read\'s bytes)', async () => {
  const file = stateFile(scratch('sof-c5-f-'));
  const h = heldReads();
  const readMs = 1000;
  const c = sf.cached({ file, parse, fsp: h.fsp, readMs, gapMs: 60_000 });
  const save = (v) => { put(file, v); c.note(v); return v.n; };
  let ran = 0;
  h.next = 1;
  const given = await settle(c.update((v) => { ran++; return save({ ...v, n: v.n + 100 }); })); // took { n: 1 }; held past its ceiling
  const waiters = [1, 2, 3].map(() => settle(c.update((v) => save({ ...v, n: v.n + 1 }))));
  put(file, { n: 1, hand: true }); // an edit by hand while that read is out
  await wait(100);
  const opensWhileOut = h.opens;
  h.release(); // the disk answers, about 900 ms before the waiters' ceilings
  const answers = (await Promise.all(waiters)).map((x) => x.v);
  assert.deepEqual({ given: given.v, ran, opensWhileOut, answers, opens: h.opens, file: onDisk(file), memory: c.get() },
    { given: 'late', ran: 0, opensWhileOut: 1, answers: [2, 3, 4], opens: 4, file: { n: 4, hand: true }, memory: { n: 4, hand: true } });
});

test('FINDING g (unit): the look get() starts shares the bound: on a disk that hangs, the daemon\'s own calls on the file (its saves and the look) never hold more than two threads at once, whether the look hangs first and saves come across the retry time, or the saves hold their two reads first and get() is called after; every save is answered late', async () => {
  const readMs = 150;
  const retryMs = 400;
  const run = async (lookFirst) => {
    const file = stateFile(scratch('sof-c5-g-'));
    const d = hangingDisk({ stat: true });
    const c = sf.cached({ file, parse, fsp: d.fsp, readMs, retryMs, gapMs: 0 });
    put(file, { n: 1, hand: true }); // a look that gets its stat reads the file too
    d.hung = true;
    const answers = [];
    if (lookFirst) c.get();
    for (let i = 0; i < 3; i++) {
      if (i) await wait(retryMs + readMs + 150);
      answers.push((await settle(c.update((v) => v.n))).v);
    }
    for (let i = 0; i < 5; i++) { c.get(); await wait(30); }
    const most = d.most;
    const calls = `${d.opens} opens, ${d.stats} stats`;
    d.answer();
    await until(() => d.out === 0, 3000, 'every held call has come back');
    return { atMostTwo: most <= 2 ? true : `${most} out at once (${calls} while the disk hung)`, answers };
  };
  const late3 = ['late', 'late', 'late'];
  assert.deepEqual({ lookFirst: await run(true), savesFirst: await run(false) },
    { lookFirst: { atMostTwo: true, answers: late3 }, savesFirst: { atMostTwo: true, answers: late3 } });
});
