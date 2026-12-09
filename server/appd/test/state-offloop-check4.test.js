'use strict';
// The fourth check of the state files kept off the loop: ONLY what the fourth
// fix added. A read of a cached() file given up at its ceiling (readMs,
// EREADLATE), fresh() outside the save queue, the folder watch's look at a
// rename under its own name, and project files left out of the list (D2).
// A test named FINDING fails on the fix it checks; a GUARD passes. Nothing
// here starts a daemon.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { execFileSync } = require('node:child_process');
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
    await wait(25);
  }
}
const parse = (t) => (t == null ? {} : JSON.parse(t));

// --- 1. Steps given up at the ceiling ---------------------------------------

// RESTATED 2026-12-09 for ONE READ AT A TIME (the rule FINDING 1b/1c ask for, chosen over this guard's
// first form): this guard used to pin reads 2 and 3 STARTING while the given-up read 1 was still out,
// the very pile-up 1c calls the bug. Its guarantees and its expected values are unchanged; only the
// setup is: one read hangs (not three), the saves that come with it wait for it and are answered late
// without a read of their own, and saves 4 and 5 come once that read has been out past the retry time
// (cached() retryMs), so they start one more read. The given-up read still comes back AFTER them.
test('GUARD 1a (unit, restated for one read at a time): a burst of saves while a read hangs: each one given up answers late and never runs or writes, the ones that came with it without a read of their own, even when that read (of the bytes before every save) comes back after the later saves; saves that come once it has been out past the retry time start one more read and run in their order; the next save lands the newest values', async () => {
  const dir = scratch('sof-c4-1a-');
  const file = path.join(dir, 'state.json');
  fs.writeFileSync(file, JSON.stringify({ n: 1, by: 'start' }));
  let holdNext = 0;
  let reads = 0;
  let closed = 0; // file handles closed: a read is over (its caller then sees it or drops it) once its handle closes
  const held = [];
  // The read itself happens at once (it holds the bytes before the saves below); only its answer is held.
  const fsp = {
    ...fs.promises,
    open: async (...a) => { const fh = await fs.promises.open(...a); const close = fh.close.bind(fh); fh.close = async () => { try { return await close(); } finally { closed++; } }; return fh; },
    readFile: async (...a) => { reads++; const text = await fs.promises.readFile(...a); if (holdNext > 0) { holdNext--; await new Promise((ok) => held.push(ok)); } return text; },
  };
  const readMs = 300;
  const retryMs = 1200;
  const c = sf.cached({ file, parse, fsp, readMs, retryMs });
  const save = (v) => { fs.writeFileSync(`${file}.tmp`, JSON.stringify(v)); fs.renameSync(`${file}.tmp`, file); c.note(v); return v; };
  const ran = [];
  const settled = [];
  const one = (i) => c.update((v) => { ran.push(i); return save({ n: v.n + 1, by: `save ${i}` }).n; })
    .then((x) => { settled.push(i); return x; }, (e) => { settled.push(i); return sf.isLate(e) ? 'late' : `threw: ${e.message}`; });
  holdNext = 1;
  const t0 = Date.now();
  const first = await Promise.all([1, 2, 3].map(one)); // save 1's read hangs; 2 and 3 came with it
  const firstMs = Date.now() - t0;
  const readsWhileItHung = reads;
  await wait(Math.max(0, retryMs + 300 - (Date.now() - t0))); // that read has been out past the retry time (counted from its start)
  const second = await Promise.all([4, 5].map(one)); // one more read each, in their order
  const answers = [...first, ...second];
  const afterBurst = JSON.parse(fs.readFileSync(file, 'utf8'));
  for (const go of held.splice(0)) go(); // the disk answers: the given-up read comes back, holding n: 1
  await until(() => closed === reads, 5000, 'the given-up read is over');
  const memoryAfterLate = c.get();
  const next = await c.update((v) => save({ n: v.n + 1, by: 'next' }).n);
  assert.deepEqual(
    { answers, settled, ran, readsWhileItHung, firstAnsweredWithinTwoCeilings: firstMs < 2 * readMs, afterBurst, memoryAfterLate, next, file: JSON.parse(fs.readFileSync(file, 'utf8')), memory: c.get() },
    { answers: ['late', 'late', 'late', 2, 3], settled: [1, 2, 3, 4, 5], ran: [4, 5], readsWhileItHung: 1, firstAnsweredWithinTwoCeilings: true, afterBurst: { n: 3, by: 'save 5' },
      memoryAfterLate: { n: 3, by: 'save 5' }, next: 4, file: { n: 4, by: 'next' }, memory: { n: 4, by: 'next' } });
});

test('FINDING 1b (unit): saves queued while the disk hangs are answered one ceiling after another: the n-th waits n ceilings, not "within about" one (statefile.js READ_WITHIN_MS doc); at 2 s the tenth PATCH answers its 503 at about 20 s, the desktop console\'s whole timeout', async (t) => {
  const dir = scratch('sof-c4-1b-');
  const file = path.join(dir, 'state.json');
  fs.writeFileSync(file, '{"n":1}');
  const readMs = 100;
  const c = sf.cached({ file, parse, fsp: { ...fs.promises, open: () => new Promise(() => { }) }, readMs });
  const t0 = Date.now();
  const at = await Promise.all(Array.from({ length: 10 }, () => c.update((v) => v)
    .then(() => 'ran', (e) => (sf.isLate(e) ? Date.now() - t0 : `threw: ${e.message}`))));
  t.diagnostic(`ten saves at once, the disk hanging, readMs ${readMs}: answered late at ${at.join(', ')} ms`);
  assert.ok(at.every((x) => typeof x === 'number'), at.join(', '));
  const last = Math.max(...at);
  assert.ok(last <= 3 * readMs, `the last of ten saves queued behind a hung read answered after ${last} ms = ${Math.round(last / readMs)} ceilings (answered at ${at.join(', ')} ms)`);
});

test('FINDING 1c (unit, real threads): every save while the disk hangs starts a read of its own while the given-up ones are still out: nothing bounds them, each holds a libuv thread, and once the 4 are held every other async read of the process (a transcript page) waits for the disk', async (t) => {
  const dir = scratch('sof-c4-1c-');
  const file = path.join(dir, 'state.json');
  fs.writeFileSync(file, '{"n":1}');
  const page = path.join(dir, 'transcript.jsonl');
  fs.writeFileSync(page, '{"type":"user"}\n');
  // A read of a disk that hangs blocks a threadpool thread in read(2); an open of
  // a FIFO with no writer blocks one in open(2) the same way, until a writer comes.
  const fifo = path.join(dir, 'disk-that-hangs');
  execFileSync('mkfifo', [fifo]);
  let out = 0;
  let most = 0;
  const fsp = { ...fs.promises, open: async () => { out++; most = Math.max(most, out); try { return await fs.promises.open(fifo, fs.constants.O_RDONLY); } finally { out--; } } };
  const readMs = 100; // ten saves at 100 ms = a 20 s hang at the real 2 s ceiling, scaled down 20 times
  const n = Math.max(10, (Number(process.env.UV_THREADPOOL_SIZE) || 4) + 6);
  const c = sf.cached({ file, parse, fsp, readMs });
  let writer = null;
  let pageRead = null;
  let answers;
  let outstanding;
  let pageAnswer;
  try {
    answers = await Promise.all(Array.from({ length: n }, () => c.update((v) => v).then(() => 'ran', (e) => (sf.isLate(e) ? 'late' : `threw: ${e.message}`))));
    outstanding = out;
    const t0 = Date.now();
    pageRead = fs.promises.readFile(page, 'utf8');
    pageAnswer = await Promise.race([pageRead.then(() => `read in ${Date.now() - t0} ms`), wait(1500).then(() => 'still waiting after 1.5 s')]);
  } finally {
    writer = fs.openSync(fifo, fs.constants.O_RDWR); // the disk answers: every held and queued open returns
  }
  await until(() => out === 0, 5000, 'every read given up has come back');
  if (pageRead) await pageRead;
  fs.closeSync(writer);
  t.diagnostic(`${n} saves during the hang: all ${answers.every((a) => a === 'late') ? 'answered late' : answers.join(',')}; reads of the file out at once: ${outstanding} (most ${most}); an unrelated fs.promises read meanwhile: ${pageAnswer}`);
  assert.deepEqual({ late: answers.every((a) => a === 'late'), outstanding, page: pageAnswer.startsWith('read in') ? 'read' : pageAnswer },
    { late: true, outstanding: 1, page: 'read' });
});

// --- 2. fresh() outside the queue --------------------------------------------

test('GUARD 2 (unit): fresh() racing a save never puts an older value in memory, whichever read comes back first; nothing in the daemon calls fresh()', async () => {
  const dir = scratch('sof-c4-2-');
  const file = path.join(dir, 'state.json');
  fs.writeFileSync(file, '{"n":1}');
  let holdNext = 0;
  const held = [];
  const fsp = { ...fs.promises, readFile: async (...a) => { const text = await fs.promises.readFile(...a); if (holdNext > 0) { holdNext--; await new Promise((ok) => held.push(ok)); } return text; } };
  const c = sf.cached({ file, parse, fsp, readMs: 2000 });
  const save = (v) => { fs.writeFileSync(`${file}.tmp`, JSON.stringify(v)); fs.renameSync(`${file}.tmp`, file); c.note(v); return v; };
  // A fresh() reads n: 1 and is held; a save reads n: 1 and saves n: 2; the fresh() comes back after it.
  holdNext = 1;
  const f1 = c.fresh();
  await until(() => held.length === 1, 2000, 'the fresh() has read');
  const s1 = await c.update((v) => save({ n: v.n + 1 }).n);
  held.shift()();
  const r1 = await f1;
  const m1 = c.get();
  // A save's read is held (it read n: 2); a fresh() reads n: 2 and answers first; the save saves n: 3.
  holdNext = 1;
  const s2 = c.update((v) => save({ n: v.n + 1 }).n);
  await until(() => held.length === 1, 2000, 'the save has read');
  const f2 = await c.fresh();
  held.shift()();
  const r2 = await s2;
  const m2 = c.get();
  const src = fs.readFileSync(path.join(__dirname, '..', 'huginn-appd.js'), 'utf8');
  assert.deepEqual({ s1, r1, m1, f2, r2, m2, daemonCalls: (src.match(/\.fresh\(/g) || []).length },
    { s1: 2, r1: { n: 1 }, m1: { n: 2 }, f2: { n: 2 }, r2: 3, m2: { n: 3 }, daemonCalls: 0 });
});

// --- 3 and 4. The project folder (lifted) ------------------------------------

const PROJECT_NAMES = ['UUID_RE', 'projectPath', 'loadProject', 'projectIdOf', 'CEILING_MEMO_MS', 'projectsMemo',
  'PROJECTS_STAT_FANOUT', 'projectsById', 'projectUnread', 'projectWritten', 'refreshProjects', 'refreshProjectsAfter',
  'PROJECTS_DECIDE_MS', 'projectsDecide', 'PROJECTS_WATCH_MS', 'startProjectsWatch', 'retryProjectsWatch',
  'projectsStale', 'projectsFresh', 'saveProject', 'listProjects'];
function projectsBox(dir, { stateFileLib = sf, noWatch = false, promises = {} } = {}) {
  const logs = [];
  const live = new Set(); // the folder watches open now
  const watch = (...a) => {
    if (noWatch) throw Object.assign(new Error('no watch in this test'), { code: 'ENOSYS' });
    const h = fs.watch(...a);
    live.add(h);
    const close = h.close.bind(h);
    h.close = () => { live.delete(h); return close(); };
    return h;
  };
  const b = lift(PROJECT_NAMES, {
    fs: { ...fs, watch, promises: { ...fs.promises, ...promises } }, path, stateFileLib, projectsLib, PROJECTS_DIR: dir, jsonCopy,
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
const identOf = (d) => { const st = fs.statSync(d); return `${st.dev}:${st.ino}`; };
const restarts = (b) => b.logs.filter((l) => /was (replaced|removed)/.test(l)).length;

test('GUARD 3a (lifted): two renames in a row, the inner `projects` entry removed and the folder replaced while the check of the first is out: the watch ends on the folder there now, one watch open, and a file added there by hand is seen', async (t) => {
  const root = scratch('sof-c4-3a-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true });
  let hold = null;
  let heldOne = false;
  // The check's stat of the folder answers (the folder before), then is held.
  const stat = async (p, ...o) => { const st = await fs.promises.stat(p, ...o); if (hold && p === dir) { const h = hold; hold = null; heldOne = true; await h; } return st; };
  const b = projectsBox(dir, { promises: { stat } });
  b.projectsById();
  await until(() => b.projectsMemo.watch.inner === true, 2000, 'the inner entry known');
  await wait(200);
  let release;
  hold = new Promise((ok) => { release = ok; });
  fs.rmdirSync(path.join(dir, 'projects')); // rename 1: the inner entry
  await until(() => heldOne, 2000, 'the check of rename 1 has looked at the folder');
  fs.renameSync(dir, path.join(root, 'moved-away')); // rename 2: the folder itself...
  fs.mkdirSync(dir); // ...and a new one in its place
  const now = identOf(dir);
  let ended = true;
  try { await until(() => b.projectsMemo.watch.ident === now, 3000, 'watching the new folder'); } catch { ended = false; }
  release();
  await wait(300);
  byHand(dir, proj(crypto.randomUUID(), 'After'));
  let seen = true;
  try { await until(() => b.names().includes('After'), 3000, 'a file added by hand to the new folder'); } catch { seen = false; }
  const state = { ended, ident: b.projectsMemo.watch.ident === now, open: b.live.size, seen };
  t.diagnostic(`restarts said: ${restarts(b)}; ${b.logs.join(' | ')}`);
  b.close();
  assert.deepEqual(state, { ended: true, ident: true, open: 1, seen: true }, b.logs.join(' | '));
});

test('GUARD 3b (lifted): a rename under the folder\'s own name while a refresh is out (its stat saw the folder before): the watch ends on the folder there now, one watch open, and a file added there by hand is seen', async (t) => {
  const root = scratch('sof-c4-3b-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(dir);
  let gate = null;
  let gated = false;
  const readdir = async (...a) => { if (gate) { const g = gate; gate = null; gated = true; await g; } return fs.promises.readdir(...a); };
  const b = projectsBox(dir, { promises: { readdir } });
  b.projectsById();
  await wait(200);
  let open;
  gate = new Promise((ok) => { open = ok; });
  const r = b.refreshProjects();
  await until(() => gated, 2000, 'the refresh is out');
  await wait(50);
  fs.renameSync(dir, path.join(root, 'moved-away'));
  fs.mkdirSync(dir);
  const now = identOf(dir);
  await wait(400); // the watch's check has looked; its refresh waits behind the one out
  open();
  await r;
  let ended = true;
  try { await until(() => b.projectsMemo.watch.ident === now, 3000, 'watching the new folder'); } catch { ended = false; }
  await wait(300);
  byHand(dir, proj(crypto.randomUUID(), 'After'));
  let seen = true;
  try { await until(() => b.names().includes('After'), 3000, 'a file added by hand to the new folder'); } catch { seen = false; }
  const state = { ended, ident: b.projectsMemo.watch.ident === now, open: b.live.size, seen };
  t.diagnostic(`restarts said: ${restarts(b)}; ${b.logs.join(' | ')}`);
  b.close();
  assert.deepEqual(state, { ended: true, ident: true, open: 1, seen: true }, b.logs.join(' | '));
});

test('FINDING 3c (lifted): the folder, holding a stray entry named like it, removed and made again from a backup (a restore) with its inode given back: C2 takes both renames for the inner entry, so the watch stays on the dead folder for good and a project added by hand is never seen (FIX 3 restarted on any rename under the folder\'s own name)', async (t) => {
  const root = scratch('sof-c4-3c-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true }); // the stray entry, there before the watch
  const was = fs.statSync(dir);
  // The inode given back to the folder made again (B5's case): its stat answers the identity before.
  const stat = async (p, ...o) => { const st = await fs.promises.stat(p, ...o); return p === dir ? { ...st, dev: was.dev, ino: was.ino } : st; };
  const b = projectsBox(dir, { promises: { stat } });
  b.projectsById();
  await until(() => b.projectsMemo.watch.inner === true, 2000, 'the stray entry known');
  await wait(200);
  fs.rmSync(dir, { recursive: true }); // the restore: the folder removed...
  fs.mkdirSync(path.join(dir, 'projects'), { recursive: true }); // ...and made again from the backup, stray entry and all
  const givenBack = identOf(dir) === `${was.dev}:${was.ino}`;
  await wait(500); // the checks of both renames have looked
  byHand(dir, proj(crypto.randomUUID(), 'After'));
  let seen = true;
  try { await until(() => b.names().includes('After'), 3000, 'a project added by hand after the restore'); } catch { seen = false; }
  const said = restarts(b);
  b.close();
  t.diagnostic(`this filesystem gave the inode back by itself: ${givenBack}; restarts said: ${said}; inner: ${b.projectsMemo.watch.inner}`);
  assert.deepEqual({ seen, restarted: said > 0 }, { seen: true, restarted: true },
    `${givenBack ? 'the inode given back by the filesystem itself' : 'the inode given back by the stat'}; nothing said, the watch kept on the removed folder (inner ${b.projectsMemo.watch.inner}); ${b.logs.join(' | ')}`);
});

test('GUARD 4a (lifted): a project file whose error flips between EACCES and EIO: EACCES leaves the list and is read again next refresh, EIO keeps only a copy that is there, each comes back once it reads; meanwhile loadProject (the first line of every project route: 404) answers null and nothing is written', async () => {
  const dir = path.join(scratch('sof-c4-4a-'), 'projects');
  fs.mkdirSync(dir);
  const [a, be, other] = [crypto.randomUUID(), crypto.randomUUID(), crypto.randomUUID()];
  byHand(dir, proj(a, 'Alpha'));
  byHand(dir, proj(be, 'Beta'));
  byHand(dir, proj(other, 'Other'));
  const fail = new Map(); // id -> code
  const failing = (f) => { for (const [id, code] of fail) if (f.includes(id)) throw Object.assign(new Error(`${code}: injected`), { code }); };
  const lib = { ...sf, async readSmall(f, o) { failing(f); return sf.readSmall(f, o); }, readSmallSync(f, o) { failing(f); return sf.readSmallSync(f, o); } };
  const b = projectsBox(dir, { stateFileLib: lib, noWatch: true });
  b.projectsById();
  const touch = (id) => byHand(dir, { ...JSON.parse(fs.readFileSync(path.join(dir, `${id}.json`), 'utf8')), updatedAt: 2 });
  touch(a);
  touch(be);
  const bytes = () => fs.readdirSync(dir).sort().map((f) => `${f}:${fs.readFileSync(path.join(dir, f), 'utf8')}`).join('\n');
  const before = bytes();
  const steps = [];
  for (const [ca, cb] of [['EACCES', 'EIO'], ['EIO', 'EACCES'], [null, 'EIO'], [null, null]]) {
    fail.clear();
    if (ca) fail.set(a, ca);
    if (cb) fail.set(be, cb);
    await b.refreshProjects();
    steps.push({ listed: b.names().join(','), load: [a, be].map((id) => (b.loadProject(id) ? 'read' : 'null')).join(',') });
  }
  b.close();
  assert.deepEqual({ steps, unwritten: bytes() === before }, { steps: [
    { listed: 'Beta,Other', load: 'null,null' },
    { listed: 'Other', load: 'null,null' },
    { listed: 'Alpha,Other', load: 'read,null' },
    { listed: 'Alpha,Beta,Other', load: 'read,read' },
  ], unwritten: true }, b.logs.join(' | '));
});

test('GUARD 4b (lifted): a project left out because a link or a FIFO stood in its file\'s place comes back at the next refresh once a regular file is there again; while it is out loadProject answers null (every project route: 404) and the link\'s target is untouched', async () => {
  const root = scratch('sof-c4-4b-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(dir);
  const [l, f, o] = [crypto.randomUUID(), crypto.randomUUID(), crypto.randomUUID()];
  const pl = proj(l, 'Linked');
  const pf = proj(f, 'Piped');
  byHand(dir, pl);
  byHand(dir, pf);
  byHand(dir, proj(o, 'Other'));
  const b = projectsBox(dir, { noWatch: true });
  b.projectsById();
  const outside = path.join(root, 'elsewhere.json');
  fs.writeFileSync(outside, JSON.stringify(pl));
  fs.symlinkSync(outside, path.join(dir, `${l}.json.new`));
  fs.renameSync(path.join(dir, `${l}.json.new`), path.join(dir, `${l}.json`));
  execFileSync('mkfifo', [path.join(dir, `${f}.json.new`)]);
  fs.renameSync(path.join(dir, `${f}.json.new`), path.join(dir, `${f}.json`));
  await b.refreshProjects();
  const out = { listed: b.names().join(','), load: [l, f].map((id) => (b.loadProject(id) ? 'read' : 'null')).join(',') };
  byHand(dir, pl);
  byHand(dir, pf);
  await b.refreshProjects();
  const back = { listed: b.names().join(','), load: [l, f].map((id) => (b.loadProject(id) ? 'read' : 'null')).join(',') };
  b.close();
  assert.deepEqual({ out, back, target: fs.readFileSync(outside, 'utf8') === JSON.stringify(pl) },
    { out: { listed: 'Other', load: 'null,null' }, back: { listed: 'Linked,Other,Piped', load: 'read,read' }, target: true }, b.logs.join(' | '));
});
