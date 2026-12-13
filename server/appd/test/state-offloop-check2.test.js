'use strict';
// Hostile checks, second round, of the two fixes to "the daemon's own state is
// saved off the event loop": a failed save is retried, a save merges onto the
// file on disk, files edited by hand are read again (lib/statefile.js), and the
// project files are read again by a refresh and a folder watch (huginn-appd.js).
//   A. lib/statefile.js: two fresh() reads at once after an edit by hand; the
//      retrying writer (a change during the back-off, a flush during a failing
//      write, the back-off itself, the newest state last); a disk that never
//      recovers at the stop, many stores at once, no process kept alive;
//   B. the projects memo, its refresh and its folder watch, lifted out of
//      huginn-appd.js: a refresh racing the daemon's own save, delete and
//      create; a file renamed over a project file; an event storm; the folder
//      removed and made again; the watch refused at start; a symlink and a FIFO
//      named like a project file;
//   C. followCliDefaultModel (lifted) racing an app's save of the default model;
//   D. a real daemon on a slow disk: three saves of the settings at once after
//      an edit by hand; a decision on the project list past its ceiling; the
//      stop with a save that never returns.
// A test named FINDING fails against the code it was written for; a guard passes.
// Scratch folders only; the daemons get a scratch claude dir, data and state
// dirs, a scratch relay script and a private tmux socket.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, spawnSync, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process
const { stopDaemon } = require('./stop-daemon');
const { lift } = require('./ladder-lift');
const sf = require('../lib/statefile');
const headroomLib = require('../lib/headroom');

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
async function until(fn, ms, what) {
  const t0 = Date.now();
  for (;;) {
    let v;
    try { v = await fn(); } catch { v = null; }
    if (v) return v;
    if (Date.now() - t0 > ms) throw new Error(`timed out after ${ms} ms: ${what}`);
    await wait(25);
  }
}
const STATEFILE = path.join(__dirname, '..', 'lib', 'statefile.js');
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');
const jsonCopy = (o) => JSON.parse(JSON.stringify(o));

// ---- A. lib/statefile.js ---------------------------------------------------------

test('FINDING A1 (unit, data loss): two fresh() reads at once after an edit by hand: the first one answers the memory from before the edit, and a save merged onto it writes the edit over', async () => {
  const dir = scratch('soc2-a1-');
  const file = path.join(dir, 's.json');
  fs.writeFileSync(file, JSON.stringify({ a: 1 }));
  // The second read's open is a little slower: the first read lands first.
  let opens = 0;
  const fsp = { ...fs.promises, async open(...a) { if (opens++ === 1) await wait(100); return fs.promises.open(...a); } };
  const c = sf.cached({ file, parse: (t) => (t == null ? null : JSON.parse(t)), gapMs: 60_000, fsp });
  assert.deepEqual(c.get(), { a: 1 });
  fs.writeFileSync(`${file}.edit`, JSON.stringify({ a: 1, hand: true }));
  fs.renameSync(`${file}.edit`, file);
  const [first, second] = await Promise.all([c.fresh(), c.fresh()]);
  assert.deepEqual({ first, second }, { first: { a: 1, hand: true }, second: { a: 1, hand: true } },
    'fresh() is "the file as it is on disk now", but the first of two overlapping reads answered the memory from before the edit by hand');
});

test('guard A2 (unit): a failing disk: a flush during a failing write answers false within its ceiling; retries wait 1 s then 2 s (no spin); a change during the back-off tries at once; after recovery the newest state is the last one written, never an older after a newer', async () => {
  const dir = scratch('soc2-a2-');
  const file = path.join(dir, 'st.json');
  const logs = [];
  const landed = []; // n of every state renamed into place, in order
  let fail = null;
  let slow = 0;
  let attempts = 0;
  const fsp = {
    async writeFile(p, data, o) {
      attempts++;
      if (slow) await wait(slow);
      if (fail) throw Object.assign(new Error(`${fail}: injected`), { code: fail });
      return fs.promises.writeFile(p, data, o);
    },
    async rename(a, b) { await fs.promises.rename(a, b); landed.push(JSON.parse(fs.readFileSync(b, 'utf8')).n); },
  };
  const s = sf.open({ file, fallback: () => ({ n: 0 }), fsp, log: (...a) => logs.push(a.join(' ')), label: 'a2' });
  s.set({ n: 1 });
  assert.equal(await s.flush(1000), true);
  fail = 'EIO';
  slow = 200;
  s.set({ n: 2 });
  const t0 = Date.now();
  assert.equal(await s.flush(1000), false, 'a flush during a failing write answered true');
  assert.ok(Date.now() - t0 < 900, `the flush took ${Date.now() - t0} ms`);
  slow = 0;
  const a0 = attempts;
  await wait(2500);
  const retries = attempts - a0;
  assert.ok(retries >= 1 && retries <= 2, `retries in 2.5 s after a failed write: ${retries} (1 s, then 2 s: one or two; more is a spin, none is a store left behind)`);
  const a1 = attempts;
  s.set({ n: 3 });
  await wait(50);
  assert.equal(attempts - a1, 1, 'a change during the back-off did not try once at once');
  fail = null;
  for (let n = 4; n <= 20; n++) s.set({ n });
  assert.equal(await s.flush(2000), true);
  assert.deepEqual(JSON.parse(fs.readFileSync(file, 'utf8')), { n: 20 });
  for (let i = 1; i < landed.length; i++) assert.ok(landed[i] > landed[i - 1], `an older state landed after a newer one: ${landed.join(', ')}`);
  assert.equal(logs.filter((l) => /could not persist/.test(l)).length, 1, logs.join('\n'));
  assert.ok(logs.some((l) => /saved again/.test(l)), logs.join('\n'));
});

test('guard A3 (unit): four stores failing at once and one whose write never returns: the stop ends within its ceiling, names every file it leaves behind, and the retry timers keep no process alive', () => {
  const dir = scratch('soc2-a3-');
  const code = `
    const sf = require(${JSON.stringify(STATEFILE)});
    const failing = { writeFile: async () => { throw Object.assign(new Error('EIO: injected'), { code: 'EIO' }); }, rename: async () => { } };
    const hanging = { writeFile: () => new Promise(() => { }), rename: async () => { } };
    const lines = [];
    const log = (...a) => lines.push(a.join(' '));
    const stores = [];
    for (let i = 0; i < 4; i++) stores.push(sf.open({ file: ${JSON.stringify(dir)} + '/f' + i + '.json', fallback: () => ({}), fsp: failing, log, label: 'f' + i }));
    stores.push(sf.open({ file: ${JSON.stringify(dir)} + '/hang.json', fallback: () => ({}), fsp: hanging, log, label: 'hang' }));
    for (const s of stores) s.set({ x: 1 });
    const t0 = Date.now();
    sf.flushAll(500).then((ok) => console.log(JSON.stringify({ ok, ms: Date.now() - t0, lines })));`;
  const t0 = Date.now();
  const r = spawnSync(process.execPath, ['-e', code], { encoding: 'utf8', timeout: 15_000 });
  const took = Date.now() - t0;
  assert.equal(r.signal, null, `the process was still alive after ${took} ms (a ref'd retry timer?): ${r.stderr}`);
  assert.equal(r.status, 0, r.stderr);
  assert.ok(took < 5000, `the process took ${took} ms to end`);
  const out = JSON.parse(r.stdout.trim().split('\n').pop());
  assert.equal(out.ok, false);
  assert.ok(out.ms < 900, `flushAll(500) took ${out.ms} ms`);
  for (const f of ['f0', 'f1', 'f2', 'f3', 'hang']) {
    assert.equal(out.lines.filter((l) => l.includes(`NOT SAVED at the stop: ${dir}/${f}.json`)).length, 1, `${f}: ${out.lines.join(' | ')}`);
  }
  assert.equal(out.lines.filter((l) => /could not persist/.test(l)).length, 4, out.lines.join(' | '));
});

// ---- B. the projects memo, lifted ----------------------------------------------------

const PROJECT_NAMES = ['UUID_RE', 'projectPath', 'loadProject', 'projectIdOf', 'CEILING_MEMO_MS', 'projectsMemo',
  'PROJECTS_STAT_FANOUT', 'projectsById', 'projectUnread', 'projectWritten', 'refreshProjects', 'refreshProjectsAfter',
  'PROJECTS_DECIDE_MS', 'projectsDecide', 'PROJECTS_WATCH_MS', 'startProjectsWatch', 'retryProjectsWatch',
  'projectsStale', 'projectsFresh', 'saveProject'];

/**
 * The memo's code from huginn-appd.js over `dir`. `readSmall`/`readdir` wrap the
 * real reads (a test holds one there); `watch` replaces fs.watch; `retryScale`
 * shortens the 30 s watch retry.
 */
function projectsBox(dir, { readSmall = null, readdir = null, watch = null, noWatch = false, retryScale = 1 } = {}) {
  const logs = [];
  const counts = { readdir: 0, read: 0, forget: 0 };
  const promises = {
    ...fs.promises,
    async readdir(...a) { counts.readdir++; const r = await fs.promises.readdir(...a); if (readdir) await readdir(); return r; },
  };
  const realWatch = (...a) => fs.watch(...a);
  const fsBox = {
    ...fs,
    promises,
    watch: noWatch ? () => { throw Object.assign(new Error('no watch in this test'), { code: 'ENOSYS' }); } : (watch || realWatch),
  };
  const stateFileLib = { ...sf, async readSmall(f, o) { counts.read++; return readSmall ? readSmall(f, o) : sf.readSmall(f, o); } };
  const box = lift(PROJECT_NAMES, {
    fs: fsBox, path, stateFileLib, PROJECTS_DIR: dir, jsonCopy, log: (l) => logs.push(String(l)),
    forgetCeilings: () => { counts.forget++; },
    setTimeout: (fn, ms, ...a) => setTimeout(fn, ms >= 30_000 ? ms * retryScale : ms, ...a),
    clearTimeout,
  });
  box.logs = logs;
  box.counts = counts;
  box.names = () => [...box.projectsMemo.byId.values()].map((p) => p.name).sort();
  box.close = () => {
    const w = box.projectsMemo.watch;
    if (w.handle) w.handle.close();
    for (const t of [w.kick, w.retry]) if (t) clearTimeout(t);
  };
  return box;
}
const proj = (id, name) => ({ id, name, slug: name.toLowerCase().replace(/[^a-z0-9]+/g, '-'), kind: 'software', status: 'drafting', cwd: os.tmpdir(), members: [], createdAt: 1, updatedAt: 1, rev: 1 });
/** Written the way an editor saves: a new file renamed over the old one. */
function byHand(dir, p) {
  const f = path.join(dir, `${p.id}.json`);
  fs.writeFileSync(`${f}.edit`, JSON.stringify(p, null, 2), { mode: 0o600 });
  fs.renameSync(`${f}.edit`, f);
}
/** A read held after it has read: what it answers is the file from before whatever happens meanwhile. */
function heldRead() {
  const h = { on: false, release: null };
  const gate = new Promise((ok) => { h.release = ok; });
  h.readSmall = async (f, o) => { const r = await sf.readSmall(f, o); if (h.on) await gate; return r; };
  h.after = async () => { if (h.on) await gate; };
  return h;
}

test('guard B1 (lifted): a refresh that read a project file before the daemon\'s own save and ends after it does not put the older copy back', async () => {
  const dir = scratch('soc2-b1-');
  const id = crypto.randomUUID();
  byHand(dir, proj(id, 'One'));
  const h = heldRead();
  const b = projectsBox(dir, { noWatch: true, readSmall: h.readSmall });
  b.projectsById();
  byHand(dir, proj(id, 'Hand'));
  h.on = true;
  const r = b.refreshProjects();
  await until(() => b.counts.read >= 1, 2000, 'the refresh reading the file');
  await wait(50);
  b.saveProject(proj(id, 'Own'));
  h.on = false;
  h.release();
  await r;
  assert.deepEqual(b.names(), ['Own']);
  await b.refreshProjects();
  assert.deepEqual(b.names(), ['Own'], 'the next refresh');
  b.close();
});

test('guard B2 (lifted): a project deleted by the route while a refresh is reading it, and one created while a refresh lists the folder: the deleted one stays gone, the created one stays', async () => {
  const dir = scratch('soc2-b2-');
  const doomed = crypto.randomUUID();
  byHand(dir, proj(doomed, 'Doomed'));
  const h = heldRead();
  const b = projectsBox(dir, { noWatch: true, readSmall: h.readSmall });
  b.projectsById();
  byHand(dir, proj(doomed, 'Doomed Again'));
  h.on = true;
  let r = b.refreshProjects();
  await until(() => b.counts.read >= 1, 2000, 'the refresh reading the file');
  await wait(50);
  fs.unlinkSync(b.projectPath(doomed)); // the DELETE route: the file, then memory
  b.projectWritten(doomed, null);
  h.on = false;
  h.release();
  await r;
  assert.deepEqual(b.names(), [], 'the deleted project came back');
  // A create while a refresh holds an older listing of the folder.
  const d = heldRead();
  const c = projectsBox(dir, { noWatch: true, readdir: d.after });
  c.projectsById();
  d.on = true;
  r = c.refreshProjects();
  await until(() => c.counts.readdir >= 1, 2000, 'the refresh listing the folder');
  const born = crypto.randomUUID();
  c.saveProject(proj(born, 'Born'));
  d.on = false;
  d.release();
  await r;
  assert.deepEqual(c.names(), ['Born'], 'the project created during the refresh was dropped');
  await c.refreshProjects();
  assert.deepEqual(c.names(), ['Born']);
  b.close();
  c.close();
});

test('guard B3 (lifted): a file renamed over a project file (same size), and one renamed in under a new project\'s name, are read by the next refresh', async () => {
  const dir = scratch('soc2-b3-');
  const id = crypto.randomUUID();
  byHand(dir, proj(id, 'Before'));
  const b = projectsBox(dir, { noWatch: true });
  b.projectsById();
  assert.deepEqual(b.names(), ['Before']);
  fs.writeFileSync(path.join(dir, 'other.tmp'), JSON.stringify(proj(id, 'After!'), null, 2));
  fs.renameSync(path.join(dir, 'other.tmp'), b.projectPath(id));
  const id2 = crypto.randomUUID();
  fs.writeFileSync(path.join(dir, 'new.tmp'), JSON.stringify(proj(id2, 'Moved In'), null, 2));
  fs.renameSync(path.join(dir, 'new.tmp'), b.projectPath(id2));
  await b.refreshProjects();
  assert.deepEqual(b.names(), ['After!', 'Moved In']);
  b.close();
});

test('guard B4 (lifted): an event storm (200 project files written by hand at once, then one rewritten every 10 ms for 1.5 s): folder reads stay coalesced and bounded, and the memo ends current', async (t) => {
  const dir = scratch('soc2-b4-');
  const b = projectsBox(dir);
  b.projectsById();
  const t0 = Date.now();
  const ids = Array.from({ length: 200 }, () => crypto.randomUUID());
  for (const id of ids) byHand(dir, proj(id, `P ${id.slice(0, 8)}`));
  let k = 0;
  const end = Date.now() + 1500;
  while (Date.now() < end) { byHand(dir, proj(ids[0], `Spin ${k++}`)); await wait(10); }
  const span = Date.now() - t0;
  await until(() => !b.projectsMemo.refreshing && !b.projectsMemo.next && b.projectsMemo.byId.size === 200
    && b.projectsMemo.byId.get(ids[0]).name === `Spin ${k - 1}`, 10_000, `the memo catching up (${b.projectsMemo.byId.size} read)`);
  const most = Math.ceil(span / 150) + 3;
  b.close();
  t.diagnostic(`${b.counts.readdir} folder reads, ${b.counts.read} file reads for a ${span} ms storm`);
  assert.ok(b.counts.readdir <= most, `${b.counts.readdir} folder reads for a ${span} ms storm (at most ${most})`);
});

test('guard B9 (lifted): the daemon\'s own saves fire the folder watch: at most one coalesced refresh for a burst, and no refresh loop after it', async (t) => {
  const dir = scratch('soc2-b9-');
  const b = projectsBox(dir);
  b.projectsById();
  for (let i = 0; i < 5; i++) b.saveProject(proj(crypto.randomUUID(), `Own ${i}`));
  await wait(1000);
  const burst = b.counts.readdir;
  await wait(1500);
  const later = b.counts.readdir;
  b.close();
  t.diagnostic(`folder reads: ${burst} for a burst of five saves, ${later - burst} in the 1.5 s after it`);
  assert.ok(burst <= 2, `${burst} folder reads for one burst of five saves`);
  assert.equal(later, burst, 'the refresh after the daemon\'s own saves set off more refreshes (a loop)');
  assert.equal(b.names().length, 5);
});

test('FINDING B5 (lifted, stale): the projects folder removed and made again (a restore): the watch dies without an error, is never tried again, and a project added by hand afterwards is never read by the watch', async () => {
  const dir = path.join(scratch('soc2-b5-'), 'projects');
  fs.mkdirSync(dir);
  const b = projectsBox(dir, { retryScale: 0.01 }); // its 30 s retry: 300 ms here
  b.projectsById();
  const a = crypto.randomUUID();
  byHand(dir, proj(a, 'Before'));
  await until(() => b.projectsMemo.byId.has(a), 3000, 'the watch reading a project added by hand');
  fs.rmSync(dir, { recursive: true, force: true });
  fs.mkdirSync(dir);
  byHand(dir, proj(a, 'Before'));
  await wait(1500); // five (shortened) retries
  const z = crypto.randomUUID();
  byHand(dir, proj(z, 'After'));
  const reads = b.counts.readdir;
  let seen = false;
  try { await until(() => b.projectsMemo.byId.has(z), 3000, 'the new project'); seen = true; } catch { /* not seen */ }
  const handle = !!b.projectsMemo.watch.handle;
  const retry = !!b.projectsMemo.watch.retry;
  b.close();
  assert.ok(seen, `a project added by hand after the folder came back was not read within 3 s: folder reads since ${b.counts.readdir - reads}, `
    + `watch handle kept ${handle}, retry pending ${retry}, log: ${b.logs.join(' | ') || 'nothing'}`);
});

test('guard B6 (lifted): the watch refused at start (inotify\'s limit, ENOSPC) is had again within its retry and then reads a project added by hand; nothing throws', async () => {
  const dir = scratch('soc2-b6-');
  let calls = 0;
  const watch = (...a) => {
    if (calls++ === 0) throw Object.assign(new Error('ENOSPC: System limit for number of file watchers reached'), { code: 'ENOSPC' });
    return fs.watch(...a);
  };
  const b = projectsBox(dir, { watch, retryScale: 0.01 });
  b.projectsById();
  assert.equal(b.projectsMemo.watch.handle, null);
  await until(() => !!b.projectsMemo.watch.handle, 3000, 'the watch had again');
  const id = crypto.randomUUID();
  byHand(dir, proj(id, 'Late'));
  await until(() => b.projectsMemo.byId.has(id), 3000, 'the watch reading a project added by hand');
  b.close();
  assert.ok(b.logs.some((l) => /could not watch .*ENOSPC/.test(l)), b.logs.join(' | '));
});

test('FINDING B7 (lifted, hardening): a symlink named <uuid>.json is followed: the file it points at, outside the projects folder, is read and listed as a project (first read, refresh and loadProject)', async () => {
  const root = scratch('soc2-b7-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(dir);
  const id = crypto.randomUUID();
  const outside = path.join(root, 'elsewhere.json');
  fs.writeFileSync(outside, JSON.stringify(proj(id, 'Elsewhere')));
  fs.symlinkSync(outside, path.join(dir, `${id}.json`));
  const b = projectsBox(dir, { noWatch: true });
  b.projectsById();
  const first = b.names();
  fs.writeFileSync(outside, JSON.stringify(proj(id, 'Elsewhere Changed')));
  await b.refreshProjects();
  const refreshed = b.names();
  const loaded = b.loadProject(id);
  b.close();
  assert.deepEqual({ first, refreshed, loaded: loaded && loaded.name }, { first: [], refreshed: [], loaded: null },
    'a symlink in the projects folder was followed to a file outside it');
});

test('guard B8 (lifted): a FIFO named <uuid>.json (no writer), and a symlink to one, never park the first read, a refresh or loadProject, and are never listed', async () => {
  const root = scratch('soc2-b8-');
  const dir = path.join(root, 'projects');
  fs.mkdirSync(dir);
  const fifo = crypto.randomUUID();
  const viaLink = crypto.randomUUID();
  assert.equal(spawnSync('mkfifo', [path.join(dir, `${fifo}.json`)]).status, 0);
  assert.equal(spawnSync('mkfifo', [path.join(root, 'pipe')]).status, 0);
  fs.symlinkSync(path.join(root, 'pipe'), path.join(dir, `${viaLink}.json`));
  const ok = crypto.randomUUID();
  byHand(dir, proj(ok, 'Plain'));
  const b = projectsBox(dir, { noWatch: true });
  const t0 = Date.now();
  b.projectsById();
  await b.refreshProjects();
  const loaded = [b.loadProject(fifo), b.loadProject(viaLink)];
  const took = Date.now() - t0;
  b.close();
  assert.ok(took < 2000, `${took} ms`);
  assert.deepEqual(b.names(), ['Plain']);
  assert.deepEqual(loaded, [null, null]);
});

// ---- C. followCliDefaultModel, lifted --------------------------------------------------

test('FINDING C1 (lifted, wrong state; new in the fix): an app saves a new default model while the follow of Claude Code\'s default is reading the settings file: the follow writes the model it read before its read over the app\'s pick', async () => {
  const dir = scratch('soc2-c1-');
  const file = path.join(dir, 'headroom-settings.json');
  fs.writeFileSync(file, `${JSON.stringify({ ...headroomLib.defaults(), defaultModel: 'claude-fable-5-1' }, null, 2)}\n`, { mode: 0o600 });
  let cli = 'opus'; // a /model typed in a pane: Claude Code's settings now say opus
  let hold = null;
  const fsp = { ...fs.promises, async open(...a) { if (hold) await hold; return fs.promises.open(...a); } };
  const box = lift(['followCliDefaultModel', 'loadHeadroomSettings', 'freshHeadroomSettings', 'saveHeadroomSettings',
    'headroomSettingsFile', 'parseHeadroomSettings'], {
    fs, headroomLib, jsonCopy, log: () => { },
    stateFileLib: { ...sf, cached: (o) => sf.cached({ ...o, fsp }) },
    HEADROOM_SETTINGS_FILE: file, DATA_DIR: dir,
    readClaudeSettings: () => ({ settings: { model: cli } }),
  }, { extra: 'let followRefused = null; let followPending = null; let modelDefaultWatches = 0;' });
  const onDisk = () => JSON.parse(fs.readFileSync(file, 'utf8')).defaultModel;
  assert.equal(await box.followCliDefaultModel({}), false, 'the first tick that sees it waits');
  let release;
  hold = new Promise((ok) => { release = ok; });
  const second = box.followCliDefaultModel({});
  await wait(50);
  // The app's PATCH, as the route runs it once its own read is in: the pick
  // goes to Claude Code's settings first (writeCliDefaultModel), then here.
  const v = headroomLib.validateSettings({ defaultModel: 'sonnet' }, box.loadHeadroomSettings());
  assert.equal(v.ok, true, v.error);
  cli = 'sonnet';
  box.saveHeadroomSettings(v.settings);
  hold = null;
  release();
  await second;
  assert.deepEqual({ settings: onDisk(), claudeCode: cli }, { settings: 'sonnet', claudeCode: 'sonnet' },
    'the follow put back the model Claude Code\'s settings held before the app\'s save');
});

// ---- D. a real daemon on a slow disk ---------------------------------------------------

let PORT = 12180 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const SESS = `soc2_${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const daemons = [];

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }

function makeRoot() {
  const root = scratch('soc2-d-');
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(root, d));
  fs.writeFileSync(path.join(root, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  try { tmux(['has-session', '-t', `=${SESS}`]); } catch {
    tmux(['new-session', '-d', '-s', SESS, '-c', root, '-x', '80', '-y', '24', 'cat >/dev/null']);
  }
  return root;
}

async function startDaemon(root, only = '^alerts\\.json(\\.tmp)?$') {
  for (const c of daemons) if (c.exitCode === null && c.signalCode === null) await stopDaemon(c);
  const run = { root, child: null, out: '', err: '', token: fs.readFileSync(path.join(root, 'token'), 'utf8') };
  const data = path.join(root, 'data');
  PORT = await freePortInBlock(12180, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  run.child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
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
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(root, 'no-relay.sh'),
      NODE_OPTIONS: `--require ${PRELOAD}`,
      SLOWDISK_ROOT: data,
      SLOWDISK_GATE: path.join(root, 'slow.gate'),
      SLOWDISK_FAIL: path.join(root, 'slow.fail'),
      SLOWDISK_HALF: path.join(root, 'slow.half'),
      SLOWDISK_LOG: path.join(root, 'slow.log'),
      SLOWDISK_ONLY: only,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemons.push(run.child);
  run.child.stdout.on('data', (b) => { run.out += b; });
  run.child.stderr.on('data', (b) => { run.err += b; });
  run.api = async (p, init = {}) => {
    const r = await fetch(BASE + p, { ...init, headers: { Authorization: `Bearer ${run.token}`, 'Content-Type': 'application/json', ...(init.headers || {}) } });
    const text = await r.text();
    let body = text;
    try { body = JSON.parse(text); } catch { /* not JSON */ }
    return { status: r.status, body };
  };
  await until(async () => (await run.api('/v1/ping')).status === 200, 30_000, `the daemon answering (${run.err.slice(-400)})`);
  await ownDaemon(run.child, () => run.out + run.err, PORT);   // what answered is this daemon, or the error says what it printed
  if ((await run.api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
  return run;
}
const post = (body, method = 'POST') => ({ method, body: JSON.stringify(body) });

after(async () => {
  for (const c of daemons) await stopDaemon(c);
  try { tmux(['kill-server']); } catch { /* no server */ }
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('FINDING D1 (daemon, data loss): an edit by hand, then three saves from the apps at once (two PATCH /v1/headroom/settings with different fields and POST /v1/autoswitch) on a slow disk: every app change lands, but the edit by hand is written over', async () => {
  const root = makeRoot();
  const file = path.join(root, 'data', 'headroom-settings.json');
  fs.writeFileSync(file, `${JSON.stringify({ autoResume: true, resumePhrase: 'Carry on with the task.' }, null, 2)}\n`, { mode: 0o600 });
  const run = await startDaemon(root, '^headroom-settings\\.json(\\.tmp)?$');
  const warm = await run.api('/v1/headroom/settings', post({ resumePhrase: 'Carry on with the task.' }, 'PATCH'));
  assert.equal(warm.status, 200, JSON.stringify(warm.body));
  await wait(1500);
  fs.writeFileSync(path.join(root, 'slow.gate'), '300');
  const cur = JSON.parse(fs.readFileSync(file, 'utf8'));
  cur.autoResume = false;
  fs.writeFileSync(`${file}.edit`, `${JSON.stringify(cur, null, 2)}\n`, { mode: 0o600 });
  fs.renameSync(`${file}.edit`, file);
  const answers = await Promise.all([
    run.api('/v1/headroom/settings', post({ resumePhrase: 'Keep going with the work.' }, 'PATCH')),
    run.api('/v1/headroom/settings', post({ headsUpPct: 80 }, 'PATCH')),
    run.api('/v1/autoswitch', post({ enabled: false, threshold: 90 })),
  ]);
  fs.unlinkSync(path.join(root, 'slow.gate'));
  const disk = JSON.parse(fs.readFileSync(file, 'utf8'));
  await stopDaemon(run.child);
  assert.deepEqual(answers.map((a) => a.status), [200, 200, 200], JSON.stringify(answers.map((a) => a.body)).slice(0, 400));
  const got = { resumePhrase: disk.resumePhrase, headsUpPct: disk.headsUpPct, threshold: disk.accountSwitch && disk.accountSwitch.threshold, autoResume: disk.autoResume };
  assert.deepEqual(got, { resumePhrase: 'Keep going with the work.', headsUpPct: 80, threshold: 90, autoResume: false },
    'what is on disk after an edit by hand (autoResume: false) and three app saves at once');
});

test('FINDING D2 (daemon, wrong decision, worse than before P10): a project added by hand, then a create with its name while the project folder is congested: the refresh misses its 500 ms ceiling and the name is not refused', async () => {
  const root = makeRoot();
  const dir = path.join(root, 'data', 'projects');
  fs.mkdirSync(dir, { recursive: true });
  const run = await startDaemon(root, '^projects(/[0-9a-f-]+\\.json)?$');
  assert.equal((await run.api('/v1/projects')).status, 200);
  fs.writeFileSync(path.join(root, 'slow.gate'), '1500');
  const now = Math.floor(Date.now() / 1000);
  byHand(dir, { ...proj(crypto.randomUUID(), 'Taken'), cwd: root, createdAt: now, updatedAt: now });
  // An invalid kind: a create that gets past the name is refused right after
  // it, so nothing is made either way.
  const r = await run.api('/v1/projects', post({ name: 'Taken', kind: 'not-a-kind', brief: 'Check the name rule.', cwd: root }));
  fs.unlinkSync(path.join(root, 'slow.gate'));
  const ceilingSaid = /a create: the folder was not read again within 500 ms/.test(run.out + run.err);
  await stopDaemon(run.child);
  assert.deepEqual({ status: r.status, error: r.body && r.body.error }, { status: 400, error: 'there is already a project with that name' },
    `before P10 the folder was read for this decision; now (ceiling line logged: ${ceilingSaid}) it answered ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
});

test('guard D3 (daemon): a save that never returns (the disk hangs mid-write) at the stop: SIGTERM ends the daemon within its ceiling, and the log names the file it lost', async () => {
  const root = makeRoot();
  const run = await startDaemon(root);
  fs.writeFileSync(path.join(root, 'slow.half'), '1');
  const r = await run.api('/v1/alerts', post({ enabled: true, mode: 'always' }));
  assert.equal(r.status, 200, JSON.stringify(r.body));
  const exited = new Promise((ok) => run.child.once('exit', (code, sig) => ok({ code, sig })));
  const t0 = Date.now();
  run.child.kill('SIGTERM');
  const end = await Promise.race([exited, wait(15_000).then(() => null)]);
  const took = Date.now() - t0;
  assert.ok(end, `the daemon was still running ${took} ms after SIGTERM`);
  assert.ok(took < 6000, `the stop took ${took} ms`);
  assert.match(run.out + run.err, /NOT SAVED at the stop: \S*alerts\.json keeps an older state/);
});
