'use strict';
// The sixth fix of the state files kept off the loop, beyond check 4, check 5
// and fix 4: lib/statefile.js cached() reads a file one read at a time (a
// waiting save's ceiling counts from the last time the disk answered; one more
// read once a read has been out the retry time), and the projects folder's
// birth time tells a folder made again with its inode given back. A test named
// FINDING fails on the code before this fix; a GUARD passes before and after it.
// Nothing here starts a daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
require('./no-owner-contact');
require('./tmux-cleanup');
const { lift } = require('./ladder-lift');
const sf = require('../lib/statefile');
const projectsLib = require('../lib/projects');

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const jsonCopy = (o) => JSON.parse(JSON.stringify(o));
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
function stateFile(dir, v = { n: 1 }) { const file = path.join(dir, 'state.json'); fs.writeFileSync(file, JSON.stringify(v)); return file; }
const put = (file, v) => { fs.writeFileSync(`${file}.tmp`, JSON.stringify(v)); fs.renameSync(`${file}.tmp`, file); };
const onDisk = (file) => JSON.parse(fs.readFileSync(file, 'utf8'));
/** A step's answer: its value, 'late' (isLate) or what it threw; `ms` counted from `t0`. */
const settle = (p, t0 = Date.now()) => p.then((v) => ({ v, ms: Date.now() - t0 }),
  (e) => ({ v: sf.isLate(e) ? 'late' : `threw: ${e.message}`, ms: Date.now() - t0 }));
const never = () => new Promise(() => { });

// --- 1. cached(): one read at a time ------------------------------------------

test('GUARD 1 (unit): on a slow disk that answers, each read taking half a ceiling, five saves at once all land in their order: a waiting save\'s ceiling counts from the last time the disk answered, not from its call', async () => {
  const file = stateFile(scratch('sof6-1-'));
  const readMs = 400;
  const fsp = { ...fs.promises, readFile: async (...a) => { const text = await fs.promises.readFile(...a); await wait(200); return text; } };
  const c = sf.cached({ file, parse, fsp, readMs, retryMs: 5000, gapMs: 60_000 });
  const t0 = Date.now();
  const r = await Promise.all([1, 2, 3, 4, 5].map((i) => settle(c.update((v) => { const w = { n: v.n + 1, by: i }; put(file, w); c.note(w); return w.n; }), t0)));
  assert.deepEqual({ answers: r.map((x) => x.v), file: onDisk(file) }, { answers: [2, 3, 4, 5, 6], file: { n: 6, by: 5 } },
    `answered at ${r.map((x) => x.ms).join(', ')} ms`);
});

test('FINDING 2 (unit): a disk whose reads hang while its stats answer: the looks get() starts keep coming back, and that does not keep the saves waiting behind the read that hangs: each is answered late about one ceiling after its call, and only that one read is out', async () => {
  const file = stateFile(scratch('sof6-2-'));
  let opens = 0;
  const readMs = 300;
  const c = sf.cached({ file, parse, fsp: { ...fs.promises, open: () => { opens++; return never(); } }, readMs, retryMs: 5000, gapMs: 0 });
  const looks = (async () => { for (let i = 0; i < 60; i++) { c.get(); await wait(20); } })(); // about 1.2 s of looks
  const first = settle(c.update((v) => v.n));
  await wait(100);
  const t1 = Date.now();
  const r = await Promise.all([settle(c.update((v) => v.n), t1), settle(c.update((v) => v.n), t1)]);
  await looks;
  assert.deepEqual(
    { answers: [(await first).v, ...r.map((x) => x.v)], aboutOneCeiling: r.every((x) => x.ms < readMs + 250) ? true : r.map((x) => `${x.ms} ms`).join(', '), opens },
    { answers: ['late', 'late', 'late'], aboutOneCeiling: true, opens: 1 });
});

test('FINDING 3 (unit): the late line says what happens now: later saves wait for that read, and one more read starts if it is still out after the retry time (no more "the next save reads it again")', async () => {
  const file = stateFile(scratch('sof6-3-'));
  const logs = [];
  const c = sf.cached({ file, parse, fsp: { ...fs.promises, open: never }, readMs: 100, retryMs: 900, gapMs: 60_000, log: (l) => logs.push(String(l)), label: 'fix6' });
  const r = await settle(c.update((v) => v.n));
  const late = logs.filter((l) => /was not read within/.test(l));
  assert.deepEqual({ answer: r.v, lines: late.length }, { answer: 'late', lines: 1 }, logs.join('\n'));
  assert.match(late[0], /^fix6: \S+state\.json was not read within 100 ms \(a disk that hangs\?\)/);
  assert.match(late[0], /later saves wait for that read/);
  assert.match(late[0], /one more read starts if it is still out after 900 ms/);
  assert.doesNotMatch(late[0], /the next save reads it again/);
});

test('FINDING 4 (unit): RETRY_AFTER_MS is exported beside READ_WITHIN_MS (5000 and 2000 ms) and is the default: without retryMs, a read that never returns still holds later saves 1.2 s after it began (no read of their own)', async () => {
  assert.deepEqual({ retry: sf.RETRY_AFTER_MS, read: sf.READ_WITHIN_MS }, { retry: 5000, read: 2000 });
  const file = stateFile(scratch('sof6-4-'));
  let opens = 0;
  const c = sf.cached({ file, parse, fsp: { ...fs.promises, open: () => { opens++; return never(); } }, readMs: 100, gapMs: 60_000 });
  const answers = [];
  for (let i = 0; i < 4; i++) { answers.push((await settle(c.update((v) => v.n))).v); await wait(300); }
  assert.deepEqual({ answers, opens }, { answers: ['late', 'late', 'late', 'late'], opens: 1 });
});

test('FINDING 8 (unit): a save and a fresh() that nobody waits for, answered late while the disk hangs, leave no unhandled rejection (the save queue\'s chain never did; a fresh() did); a caller that waits still gets the late error', async () => {
  const file = stateFile(scratch('sof6-8-'));
  const c = sf.cached({ file, parse, fsp: { ...fs.promises, open: never }, readMs: 100, retryMs: 5000, gapMs: 60_000 });
  const unhandled = [];
  const seen = (e) => unhandled.push(String((e && e.message) || e));
  process.on('unhandledRejection', seen);
  try {
    c.update((v) => v); // nobody waits for these two
    c.update((v) => v);
    c.fresh();
    const waited = await settle(c.update((v) => v));
    await wait(300);
    assert.deepEqual({ waited: waited.v, unhandled }, { waited: 'late', unhandled: [] });
  } finally { process.off('unhandledRejection', seen); }
});

test('GUARD 9 (unit): a read whose parse throws (a hand edit cut short) answers its caller with that error at once, not late, and holds nothing: after two of them in a row, the next save reads and lands at once', async () => {
  const file = stateFile(scratch('sof6-9-'));
  const c = sf.cached({ file, parse, readMs: 2000, gapMs: 60_000 });
  fs.writeFileSync(file, '{"n": 1,'); // cut short
  const bad = [];
  for (let i = 0; i < 2; i++) {
    const r = await settle(c.update((v) => v.n));
    bad.push({ v: /JSON/.test(r.v) ? 'parse error' : r.v, quick: r.ms < 1000 ? true : `${r.ms} ms` });
  }
  put(file, { n: 5 });
  const good = await settle(c.update((v) => { const w = { n: v.n + 1 }; put(file, w); c.note(w); return w.n; }));
  assert.deepEqual({ bad, good: good.v, quick: good.ms < 1000 ? true : `${good.ms} ms`, file: onDisk(file) },
    { bad: [{ v: 'parse error', quick: true }, { v: 'parse error', quick: true }], good: 6, quick: true, file: { n: 6 } });
});

// --- 2. The projects folder's birth time (lifted) ------------------------------

test('FINDING 5 (unit): bornAgain tells another folder by its birth time only where that is real: equal or missing births never; one apart from its ctime always, the parent unasked; two that equal their ctimes only when the parent folder\'s stat shows a birth apart from its ctime', async () => {
  const at = (b, c) => ({ birthtimeMs: b, ctimeMs: c });
  let asked = 0;
  const parent = (p) => () => { asked++; return p instanceof Error ? Promise.reject(p) : Promise.resolve(p); };
  const real = parent(at(100, 900));
  const told = {
    same: await sf.bornAgain(at(100, 500), at(100, 700), real),
    noneBefore: await sf.bornAgain(at(0, 500), at(200, 700), real),
    noneNow: await sf.bornAgain(at(100, 500), at(0, 700), real),
    noStatBefore: await sf.bornAgain(null, at(200, 700), real),
    apartBefore: await sf.bornAgain(at(100, 500), at(700, 700), real),
    apartNow: await sf.bornAgain(at(100, 100), at(700, 800), real),
  };
  const askedSoFar = asked;
  Object.assign(told, {
    bothFollowParentReal: await sf.bornAgain(at(100, 100), at(700, 700), real),
    bothFollowParentFollows: await sf.bornAgain(at(100, 100), at(700, 700), parent(at(900, 900))),
    bothFollowParentNone: await sf.bornAgain(at(100, 100), at(700, 700), parent(at(0, 900))),
    bothFollowParentGone: await sf.bornAgain(at(100, 100), at(700, 700), parent(Object.assign(new Error('ENOENT: gone'), { code: 'ENOENT' }))),
  });
  assert.deepEqual({ told, askedSoFar, asked }, {
    told: { same: false, noneBefore: false, noneNow: false, noStatBefore: false, apartBefore: true, apartNow: true,
      bothFollowParentReal: true, bothFollowParentFollows: false, bothFollowParentNone: false, bothFollowParentGone: false },
    askedSoFar: 0, asked: 4,
  });
});

const PROJECT_NAMES = ['UUID_RE', 'projectPath', 'loadProject', 'projectIdOf', 'CEILING_MEMO_MS', 'projectsMemo',
  'PROJECTS_STAT_FANOUT', 'projectsById', 'projectUnread', 'projectWritten', 'refreshProjects', 'refreshProjectsAfter',
  'PROJECTS_DECIDE_MS', 'projectsDecide', 'PROJECTS_WATCH_MS', 'startProjectsWatch', 'retryProjectsWatch',
  'projectsStale', 'projectsFresh', 'saveProject', 'listProjects'];
/** The project functions, lifted; `stat(st, p)` stands in for every stat of a path (sync and promised). */
function projectsBox(dir, { stat = (st) => st } = {}) {
  const logs = [];
  const live = new Set(); // the folder watches open now
  const watch = (...a) => {
    const h = fs.watch(...a);
    live.add(h);
    const close = h.close.bind(h);
    h.close = () => { live.delete(h); return close(); };
    return h;
  };
  const fsBox = {
    ...fs, watch,
    statSync: (p, ...o) => stat(fs.statSync(p, ...o), p),
    promises: { ...fs.promises, stat: async (p, ...o) => stat(await fs.promises.stat(p, ...o), p) },
  };
  const b = lift(PROJECT_NAMES, {
    fs: fsBox, path, stateFileLib: sf, projectsLib, PROJECTS_DIR: dir, jsonCopy,
    log: (l) => logs.push(String(l)), forgetCeilings: () => { }, setTimeout, clearTimeout,
  });
  b.logs = logs;
  b.live = live;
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

for (const [mode, birthOf] of [['a stat made without statx gives the ctime for it', (st) => st.ctimeMs], ['the filesystem gives none (0)', () => 0]]) {
  test(`GUARD 6 (lifted): where there is no real birth time (${mode}), the daemon's own saves, an edit by hand and an entry named like the folder removed and made again never restart the watch nor say anything`, async () => {
    const root = scratch('sof6-6-');
    const dir = path.join(root, 'projects');
    fs.mkdirSync(path.join(dir, 'projects'), { recursive: true }); // a stray one, there before the watch
    const births = new Set(); // the folder's birth times its stats gave
    const b = projectsBox(dir, {
      stat: (st, p) => {
        if (!st || (p !== dir && p !== root)) return st;
        const v = { ...st, birthtimeMs: birthOf(st) };
        if (p === dir) births.add(v.birthtimeMs);
        return v;
      },
    });
    b.projectsById();
    await until(() => b.projectsMemo.watch.inner === true, 2000, 'the stray entry known');
    const handle = b.projectsMemo.watch.handle;
    await wait(50); // the folder's ctime moves on from here
    for (let i = 0; i < 10; i++) b.saveProject(proj(crypto.randomUUID(), `Own ${i}`));
    await wait(300);
    fs.rmdirSync(path.join(dir, 'projects'));
    await wait(300);
    byHand(dir, proj(crypto.randomUUID(), 'By hand'));
    fs.mkdirSync(path.join(dir, 'projects'));
    let seen = true;
    try { await until(() => b.names().includes('By hand'), 3000, 'the edit by hand read through the watch'); } catch { seen = false; }
    await wait(400);
    const state = { same: b.projectsMemo.watch.handle === handle, said: restarts(b), open: b.live.size, seen, listed: b.names().length, birthMoved: births.size > 1 };
    b.close();
    assert.deepEqual(state, { same: true, said: [], open: 1, seen: true, listed: 11, birthMoved: birthOf({ ctimeMs: 1 }) !== 0 }, b.logs.join(' | '));
  });
}

test('FINDING 7 (lifted): a folder that changed after it was made (its birth time apart from its ctime), holding a stray entry named like it, removed and made again from a backup with its inode given back: watched anew, said once, and a project added by hand is seen', async (t) => {
  const root = scratch('sof6-7-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true });
  await wait(50);
  byHand(dir, proj(crypto.randomUUID(), 'Before')); // its ctime moves past its birth
  const was = fs.statSync(dir);
  let parentStats = 0;
  const b = projectsBox(dir, {
    stat: (st, p) => {
      if (p === root) parentStats++;
      return st && p === dir ? { ...st, dev: was.dev, ino: was.ino } : st; // the inode given back
    },
  });
  b.projectsById();
  await until(() => b.projectsMemo.watch.inner === true, 2000, 'the stray entry known');
  await wait(200);
  fs.rmSync(dir, { recursive: true }); // the restore: the folder removed...
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true }); // ...and made again from the backup, stray entry and all
  await wait(500);
  byHand(dir, proj(crypto.randomUUID(), 'After'));
  let seen = true;
  try { await until(() => b.names().includes('After'), 3000, 'a project added by hand after the restore'); } catch { seen = false; }
  const said = restarts(b);
  b.close();
  t.diagnostic(`the parent folder was looked at ${parentStats} times`);
  assert.deepEqual({ apart: was.birthtimeMs !== was.ctimeMs, seen, said: said.length }, { apart: true, seen: true, said: 1 }, b.logs.join(' | '));
});
