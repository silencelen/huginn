'use strict';
// Hostile checks of the state files kept in memory (lib/statefile.js and its
// users in huginn-appd.js). A test named FINDING proves a hole and fails until it
// is mended; a test named guard holds today and must keep holding.
//
//   FINDING (data loss) a save that failed is never tried again: flush() and the
//     stop's flushAll() answer true with the newest state only in memory, so a
//     change made while the disk was full is gone after a restart although the
//     disk was back before the stop (unit and daemon).
//   FINDING (data loss) headroom-settings.json edited by hand and then saved
//     from an app: the PATCH merges onto the copy in memory and writes it over
//     the edit.
//   FINDING (stale) the settings file's change key is mtime + size: a same-size
//     edit inside the mtime granularity (or a rename-save that keeps the mtime)
//     is never read.
//   FINDING (stale) a FIFO in place of the settings file parks the look for
//     good: the regular file put back afterwards is never read (only regular
//     files, size-capped, may be read).
//   FINDING (stale) a project file edited by hand is never read again by the
//     listing (the ceiling memo's comment still says two seconds).
//   guard: a hand edit is served within about a second of polling, and a look
//     begun before the daemon's own write does not bring the older text back.
//   guard: the slow-disk preload holds the sync calls on the thread and delays
//     the async ones on a timer, under its root only, and lib/statefile.js saves
//     through the delayed calls.
//   guard: alerts.json stays 0600 when the store writes it.
// Scratch folders only; the daemons get a scratch claude dir, data and state
// dirs and a private tmux socket.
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
const statefile = () => require('../lib/statefile');
const STATEFILE = path.join(__dirname, '..', 'lib', 'statefile.js');
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');

/** fs.promises' writeFile and rename, with a switchable failure. */
function failingFsp() {
  const f = {
    fail: null, writes: 0,
    async writeFile(p, data, opts) {
      f.writes++;
      if (f.fail) throw Object.assign(new Error(`${f.fail}: injected`), { code: f.fail });
      return fs.promises.writeFile(p, data, opts);
    },
    async rename(a, b) { return fs.promises.rename(a, b); },
  };
  return f;
}

// ---- lib/statefile.js ----------------------------------------------------------

test('FINDING attack 3 (unit, data loss): a save that failed is not tried again by flush(); the stop answers true and the newest state never reaches the disk', async () => {
  const dir = scratch('soc-u1-');
  const fsp = failingFsp();
  const logs = [];
  const store = statefile().open({ file: path.join(dir, 'state.json'), fallback: () => ({ n: 0 }), label: 'unit', fsp, log: (...a) => logs.push(a.join(' ')) });
  store.set({ n: 1 });
  assert.equal(await store.flush(2000), true);
  // The disk fills while a change is saved (the alert dedupe after a push, a switch).
  fsp.fail = 'ENOSPC';
  store.set({ n: 2 });
  await until(() => !store.busy(), 2000, 'the failing save to settle');
  // Space is freed; then the daemon is stopped (SIGTERM awaits flushAll).
  fsp.fail = null;
  const said = await statefile().flushAll(2000);
  const disk = JSON.parse(fs.readFileSync(path.join(dir, 'state.json'), 'utf8')).n;
  assert.deepEqual({ said, disk, memory: store.get().n }, { said: true, disk: 2, memory: 2 },
    `the stop said ${said} and left n=${disk} on disk with n=${store.get().n} in memory (log: ${logs.join(' | ')})`);
});

test('FINDING attack 2 (unit, stale): a same-size edit whose mtime matches (inside the mtime granularity, or a rename-save that keeps it) is never read', async () => {
  const dir = scratch('soc-u2-');
  const file = path.join(dir, 'settings.json');
  const T = 1_700_000_000; // whole seconds, so the stat gives back exactly this
  fs.writeFileSync(file, '{"threshold":95}');
  fs.utimesSync(file, T, T);
  const c = statefile().cached({ file, parse: (t) => (t == null ? null : JSON.parse(t).threshold), gapMs: 0 });
  assert.equal(c.get(), 95);
  fs.writeFileSync(`${file}.new`, '{"threshold":90}'); // the same size
  fs.utimesSync(`${file}.new`, T, T);
  fs.renameSync(`${file}.new`, file); // a new inode and a new ctime: only mtime and size are the same
  let v;
  for (let i = 0; i < 40 && (v = c.get()) !== 90; i++) await wait(25);
  assert.equal(v, 90, 'the edit was never read: the change key is mtime + size, not the inode or the ctime');
});

test('FINDING attack 2 (unit, stale): a FIFO in place of the settings file parks the look for good; the regular file put back is never read', async (t) => {
  const dir = scratch('soc-u3-');
  const file = path.join(dir, 'settings.json');
  fs.writeFileSync(file, '{"v":"a"}');
  const c = statefile().cached({ file, parse: (s) => (s == null ? null : JSON.parse(s).v), gapMs: 0 });
  assert.equal(c.get(), 'a');
  await wait(20);
  fs.unlinkSync(file);
  execFileSync('mkfifo', [file]);
  const keep = path.join(dir, 'fifo.keep'); // a second name, so the end of the test can let a parked reader go
  fs.linkSync(file, keep);
  t.after(() => {
    try { const fd = fs.openSync(keep, fs.constants.O_WRONLY | fs.constants.O_NONBLOCK); fs.closeSync(fd); } catch { /* nobody parked */ }
  });
  c.get(); // a look: a FIFO stats as size 0, and a read of it waits for a writer
  await wait(200);
  fs.writeFileSync(path.join(dir, 'back.json'), '{"v":"b"}');
  fs.renameSync(path.join(dir, 'back.json'), file);
  const seen = new Set();
  let v;
  const t0 = Date.now();
  while ((v = c.get()) !== 'b' && Date.now() - t0 < 2000) { seen.add(String(v)); await wait(25); }
  assert.equal(v, 'b', `2 s after the regular file came back the value is still ${[...seen].join(',')}: the look on the FIFO never ended`);
});

test('guard attack 2 (unit): a hand edit is served within about a second of polling; a look begun before the daemon\'s own write does not bring the older text back', async () => {
  const dir = scratch('soc-u4-');
  const file = path.join(dir, 'settings.json');
  fs.writeFileSync(file, '{"v":"a"}');
  const c = statefile().cached({ file, parse: (s) => (s == null ? null : JSON.parse(s).v) });
  assert.equal(c.get(), 'a');
  fs.writeFileSync(file, '{"v":"bb"}');
  const t0 = Date.now();
  let v;
  while ((v = c.get()) !== 'bb' && Date.now() - t0 < 3000) await wait(20);
  assert.equal(v, 'bb');
  assert.ok(Date.now() - t0 <= 1300, `the edit took ${Date.now() - t0} ms to be served`);
  // A slow look reads the text from before the daemon's own save; the save lands meanwhile.
  const file2 = path.join(dir, 'settings2.json');
  fs.writeFileSync(file2, '{"v":"c"}');
  const slow = { stat: (f) => fs.promises.stat(f), readFile: async (f, e) => { const s = await fs.promises.readFile(f, e); await wait(200); return s; } };
  const c2 = statefile().cached({ file: file2, parse: (s) => (s == null ? null : JSON.parse(s).v), gapMs: 0, fsp: slow });
  fs.writeFileSync(file2, '{"v":"cc"}');
  c2.get(); // the look reads "cc" now and hands it back 200 ms later
  await wait(50);
  fs.writeFileSync(file2, '{"v":"ddd"}');
  c2.note('ddd'); // the daemon's own save
  await wait(300);
  const after1 = c2.get();
  await wait(300);
  assert.deepEqual([after1, c2.get()], ['ddd', 'ddd']);
});

test('FINDING attack 2 (unit, hardening): a 24 MB settings file is read whole and parsed (no size cap)', async () => {
  const dir = scratch('soc-u5-');
  const file = path.join(dir, 'settings.json');
  fs.writeFileSync(file, '{"v":"a"}');
  const c = statefile().cached({ file, parse: (s) => (s == null ? null : JSON.parse(s).v), gapMs: 0 });
  assert.equal(c.get(), 'a');
  fs.writeFileSync(file, `{"v":"huge","pad":"${'x'.repeat(24 * 1024 * 1024)}"}`);
  let v;
  for (let i = 0; i < 80 && (v = c.get()) === 'a'; i++) await wait(25);
  assert.notEqual(v, 'huge', 'a 24 MB file was read into memory and parsed on the loop');
});

test('guard attack 3+4 (unit): a leftover .tmp is never read at open, is replaced by the next save, and no second tmp appears; the file is 0600', async () => {
  const dir = scratch('soc-u6-');
  const file = path.join(dir, 'state.json');
  fs.writeFileSync(file, JSON.stringify({ n: 1 }), { mode: 0o600 });
  fs.writeFileSync(`${file}.tmp`, '{"n":99', { mode: 0o600 }); // a crash in the middle of a write
  const store = statefile().open({ file, fallback: () => ({ n: 0 }) });
  assert.equal(store.get().n, 1);
  store.set({ n: 2 });
  assert.equal(await store.flush(2000), true);
  assert.deepEqual(fs.readdirSync(dir).sort(), ['state.json']);
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).n, 2);
  assert.equal(fs.statSync(file).mode & 0o777, 0o600);
});

/** Runs in a child with the slow-disk preload: times sync and async calls under and outside its root. */
function preloadProbe(a) {
  const fs = require('node:fs');
  const path = require('node:path');
  const out = { sync: {}, async: {}, outside: {}, loop: {}, samePromises: require('node:fs/promises') === fs.promises };
  const p = (n) => path.join(a.root, n);
  const time = (fn) => { const t0 = performance.now(); fn(); return Math.round(performance.now() - t0); };
  const timeA = async (fn) => { const t0 = performance.now(); await fn(); return Math.round(performance.now() - t0); };
  (async () => {
    out.outside.writeFileSync = time(() => fs.writeFileSync(a.outside, '{}'));
    out.outside.readFileSync = time(() => fs.readFileSync(a.outside));
    out.sync.writeFileSync = time(() => fs.writeFileSync(p('s.json'), '{}'));
    out.sync.readFileSync = time(() => fs.readFileSync(p('s.json')));
    out.sync.statSync = time(() => fs.statSync(p('s.json')));
    out.sync.existsSync = time(() => fs.existsSync(p('s.json')));
    out.sync.readdirSync = time(() => fs.readdirSync(a.root));
    out.sync.renameSync = time(() => fs.renameSync(p('s.json'), p('s2.json')));
    let ticks = 0;
    const iv = setInterval(() => { ticks++; }, 10);
    out.async.writeFile = await timeA(() => fs.promises.writeFile(p('a.json'), '{}'));
    out.async.readFile = await timeA(() => require('node:fs/promises').readFile(p('a.json')));
    out.async.stat = await timeA(() => fs.promises.stat(p('a.json')));
    out.async.readdir = await timeA(() => fs.promises.readdir(a.root));
    out.async.rename = await timeA(() => fs.promises.rename(p('a.json'), p('a2.json')));
    out.loop.ticksDuringAsync = ticks;
    const sf = require(a.statefile);
    const store = sf.open({ file: p('store.json'), fallback: () => ({ n: 0 }) });
    ticks = 0;
    const t0 = performance.now();
    store.set({ n: 1 });
    await store.flush(10_000);
    out.async.storeSave = Math.round(performance.now() - t0);
    out.loop.ticksDuringStoreSave = ticks;
    out.storeOnDisk = JSON.parse(fs.readFileSync(p('store.json'), 'utf8')).n;
    clearInterval(iv);
    process.stdout.write(JSON.stringify(out));
  })();
}

test('guard attack 6: the slow-disk preload holds sync calls on the thread, delays async calls on a timer with the loop free, only under its root; lib/statefile.js saves through the delayed calls', () => {
  const dir = scratch('soc-pre-');
  const root = path.join(dir, 'data');
  fs.mkdirSync(root);
  fs.writeFileSync(path.join(dir, 'gate'), '300');
  const env = { ...process.env, SLOWDISK_ROOT: root, SLOWDISK_GATE: path.join(dir, 'gate'), SLOWDISK_MS: '300' };
  delete env.NODE_OPTIONS;
  delete env.NODE_TEST_CONTEXT;
  const args = { root, outside: path.join(dir, 'outside.json'), statefile: STATEFILE };
  const r = spawnSync(process.execPath, ['--require', PRELOAD, '-e', `(${preloadProbe.toString()})(${JSON.stringify(args)})`],
    { env, encoding: 'utf8', timeout: 60_000 });
  assert.equal(r.status, 0, r.stderr);
  const out = JSON.parse(r.stdout);
  assert.equal(out.samePromises, true, 'node:fs/promises is not the object the preload patched');
  for (const [k, ms] of Object.entries(out.sync)) assert.ok(ms >= 280, `sync ${k} under the root took ${ms} ms (not held): ${r.stdout}`);
  for (const [k, ms] of Object.entries(out.async)) assert.ok(ms >= 280, `async ${k} under the root took ${ms} ms (not delayed): ${r.stdout}`);
  for (const [k, ms] of Object.entries(out.outside)) assert.ok(ms < 100, `${k} outside the root took ${ms} ms: ${r.stdout}`);
  assert.ok(out.async.storeSave >= 560, `the store's save (writeFile + rename) took ${out.async.storeSave} ms: ${r.stdout}`);
  assert.ok(out.loop.ticksDuringAsync >= 50 && out.loop.ticksDuringStoreSave >= 20, `the loop was held during the async calls: ${r.stdout}`);
  assert.equal(out.storeOnDisk, 1);
});

// ---- a daemon ------------------------------------------------------------------

let PORT = 15840 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const SESS = `soc_${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const daemons = [];

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }

/** A scratch root that keeps its data dir across restarts of the daemon. */
function makeRoot() {
  const root = scratch('soc-d-');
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
  PORT = await freePortInBlock(15840, PORT);   // another run of this file may hold the block's pick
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
const alertsOnDisk = (root) => { try { return JSON.parse(fs.readFileSync(path.join(root, 'data', 'alerts.json'), 'utf8')); } catch { return null; } };

after(async () => {
  for (const c of daemons) await stopDaemon(c);
  try { tmux(['kill-server']); } catch { /* no server */ }
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('FINDING attack 3 (daemon, data loss): alerts switched off while the disk is full answer 200 and read back off; space is freed, SIGTERM, and the restarted daemon has alerts on', async () => {
  const root = makeRoot();
  let run = await startDaemon(root);
  assert.equal((await run.api('/v1/alerts', post({ mode: 'fallback' }))).status, 200);
  await until(() => (alertsOnDisk(root) || {}).mode === 'fallback', 10_000, 'mode fallback on disk');
  // guard: the store's file keeps 0600
  assert.equal(fs.statSync(path.join(root, 'data', 'alerts.json')).mode & 0o777, 0o600, 'alerts.json is not 0600');
  // No tick in flight (they run every 10 s from the start): a tick that began
  // before the switch and ended after the disk came back would save the live
  // state by chance; with alerts off no tick runs after it.
  await wait(3000);
  fs.writeFileSync(path.join(root, 'slow.fail'), 'ENOSPC');
  const answered = await run.api('/v1/alerts', post({ enabled: false }));
  const inMemory = (await run.api('/v1/alerts')).body.enabled;
  fs.rmSync(path.join(root, 'slow.fail')); // space freed: every write from here on lands
  await wait(1500);
  await stopDaemon(run.child); // SIGTERM: the stop awaits flushAll(2000)
  const diskAfterStop = (alertsOnDisk(root) || {}).enabled;
  run = await startDaemon(root);
  const afterRestart = (await run.api('/v1/alerts')).body.enabled;
  await stopDaemon(run.child);
  assert.deepEqual({ answered: answered.status, inMemory, diskAfterStop, afterRestart },
    { answered: 200, inMemory: false, diskAfterStop: false, afterRestart: false },
    'the switch-off was answered and served, then lost: the failed save was never tried again, not even by the stop');
});

test('FINDING attack 3 (daemon, data loss): alerts off, the relay mode changed while the disk is full: answered 200 and served; space freed, SIGTERM, and the restart has the old mode', async () => {
  const root = makeRoot();
  // Off from the start: no watcher, no tick, nothing else saves this file.
  fs.writeFileSync(path.join(root, 'data', 'alerts.json'), JSON.stringify({ enabled: false, mode: 'fallback', sent: {}, prev: null, delivered: 0, lastAt: null }), { mode: 0o600 });
  let run = await startDaemon(root);
  fs.writeFileSync(path.join(root, 'slow.fail'), 'ENOSPC');
  const answered = await run.api('/v1/alerts', post({ mode: 'always' }));
  const inMemory = (await run.api('/v1/alerts')).body.mode;
  fs.rmSync(path.join(root, 'slow.fail'));
  await wait(1500);
  await stopDaemon(run.child);
  const diskAfterStop = (alertsOnDisk(root) || {}).mode;
  run = await startDaemon(root);
  const afterRestart = (await run.api('/v1/alerts')).body.mode;
  await stopDaemon(run.child);
  assert.deepEqual({ answered: answered.status, inMemory, diskAfterStop, afterRestart },
    { answered: 200, inMemory: 'always', diskAfterStop: 'always', afterRestart: 'always' },
    'the change was answered and served, then lost: the failed save was never tried again, not even by the stop');
});

test('FINDING attack 2 (daemon, data loss): headroom-settings.json edited by hand, then saved from an app: the edit is written over with the copy from before it', async () => {
  const root = makeRoot();
  const file = path.join(root, 'data', 'headroom-settings.json');
  fs.writeFileSync(file, `${JSON.stringify({ autoResume: true, resumePhrase: 'Carry on with the task.' }, null, 2)}\n`, { mode: 0o600 });
  const run = await startDaemon(root, '^$');
  // The app's form loads and saves once: the daemon has the file in memory.
  const warm = await run.api('/v1/headroom/settings', post({ resumePhrase: 'Carry on with the task.' }, 'PATCH'));
  assert.equal(warm.status, 200, JSON.stringify(warm.body));
  await wait(1500);
  // An edit by hand, saved the way an editor saves (a new file renamed over it).
  const cur = JSON.parse(fs.readFileSync(file, 'utf8'));
  cur.autoResume = false;
  fs.writeFileSync(`${file}.edit`, `${JSON.stringify(cur, null, 2)}\n`, { mode: 0o600 });
  fs.renameSync(`${file}.edit`, file);
  // The app saves a different field.
  const r = await run.api('/v1/headroom/settings', post({ resumePhrase: 'Keep going with the work.' }, 'PATCH'));
  const disk = JSON.parse(fs.readFileSync(file, 'utf8'));
  await stopDaemon(run.child);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual({ resumePhrase: disk.resumePhrase, autoResume: disk.autoResume },
    { resumePhrase: 'Keep going with the work.', autoResume: false },
    'the hand edit (autoResume: false) was written over by the daemon\'s copy from before it');
});

test('FINDING attack 7 (daemon, stale): a project file edited by hand is never read again; GET /v1/projects keeps the old copy', async () => {
  const root = makeRoot();
  const dir = path.join(root, 'data', 'projects');
  fs.mkdirSync(dir);
  const id = crypto.randomUUID();
  const file = path.join(dir, `${id}.json`);
  const now = Math.floor(Date.now() / 1000);
  const proj = { id, name: 'Alpha', slug: 'alpha', kind: 'software', status: 'drafting', cwd: root, members: [], createdAt: now, updatedAt: now, rev: 1 };
  fs.writeFileSync(file, JSON.stringify(proj, null, 2), { mode: 0o600 });
  const run = await startDaemon(root, '^$');
  const names = async () => {
    const r = await run.api('/v1/projects');
    return r.status === 200 ? r.body.projects.map((p) => p.name) : [`status ${r.status}`];
  };
  assert.deepEqual(await names(), ['Alpha']);
  fs.writeFileSync(`${file}.edit`, JSON.stringify({ ...proj, name: 'Beta' }, null, 2), { mode: 0o600 });
  fs.renameSync(`${file}.edit`, file);
  await wait(2500);
  const seen = await names();
  await stopDaemon(run.child);
  assert.deepEqual(seen, ['Beta'], 'the listing still serves the copy read at the first listing');
});
