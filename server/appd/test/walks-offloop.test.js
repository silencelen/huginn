'use strict';
// The request-path folder walks off the event loop (Train L, L3).
//
// Three routes walked folders and files synchronously on the daemon's main thread:
// GET /v1/sessions/recent-dirs (a stat of every candidate folder, a read of every
// archive record), GET /v1/archive (a read of every record, a transcript lookup per
// row) and the session list (a stat of active-sessions.json, twice per listing, and a
// read when it changed). On a disk that waits, the loop waited with them: about one
// delay per call. A daemon here runs with the slow-disk preload (state-offloop-slowdisk.js)
// over a scratch folder: each slowed sync call is logged with the daemon frames that
// asked for it, and a ping sent while a route walks says how long the loop was held.
//
// Also the walks' own rules (lib/walks.js): the bound on calls out at once, one walk at
// a time, the 5 s set-aside, and an ask that must wait.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { stopDaemon } = require('./stop-daemon');
const { lift } = require('./appd-lift');
const sessreg = require('../lib/session-registry');

const APPD = path.join(__dirname, '..', 'huginn-appd.js');
let PORT = 23460 + (process.pid % 20);   // the block's pick; before() moves to a free port of it (./daemon-port)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const SESS = `walks_${process.pid}`;
const TMUX_SOCK = `huginn-test-walks-${process.pid}`;
const N_ARCH = 8;      // archive records, each with a folder of its own
const SLOW_MS = 150;   // each slowed call: on the loop, a route held it about calls x this

const run = { child: null, tmp: '', disk: '', data: '', work: '', token: '', out: '', log: '', gate: '', stuck: '', reg: '' };
const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));

/** One request on its own connection, and no second try. */
function api(p) {
  return new Promise((resolve, reject) => {
    const t0 = Date.now();
    const req = http.request({
      host: '127.0.0.1', port: PORT, path: p, method: 'GET', agent: false,
      headers: { Authorization: `Bearer ${run.token}` },
    }, (res) => {
      let text = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { text += c; });
      res.on('end', () => {
        let body = text;
        try { body = JSON.parse(text); } catch { /* not JSON */ }
        resolve({ status: res.statusCode, body, ms: Date.now() - t0 });
      });
      res.on('error', reject);
    });
    req.on('error', reject);
    req.end();
  });
}

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }
/** The slowed SYNC calls logged since the last reset whose daemon frames match [re]. */
const syncCalls = (re) => fs.readFileSync(run.log, 'utf8').split('\n').filter((l) => /^sync /.test(l) && re.test(l));

/** The registry as loadRegistry reads it. */
function registryNow() {
  try {
    const o = JSON.parse(fs.readFileSync(run.reg, 'utf8'));
    return o && o.sessions && typeof o.sessions === 'object' ? o.sessions : {};
  } catch { return {}; }
}

/** The daemon's own synchronous recentDirs, lifted, over the same disk: the answer the route must equal. */
function recentDirsSync() {
  const { fns } = lift(['recentDirs'], {
    fs, path, sessreg, WORKDIR: run.work, DATA_DIR: run.data, loadRegistry: registryNow,
  });
  return [...fns.recentDirs()];   // an array of this realm: the sandbox's has its own Array prototype
}

/**
 * GET [route] with the disk slowed at [ms] a call, pinging the daemon every 30 ms while
 * it walks: its answer, how long it took, the longest ping, and the slowed sync calls.
 */
async function during(route, ms, frames) {
  fs.writeFileSync(run.log, '');
  fs.writeFileSync(run.gate, String(ms));
  const t0 = Date.now();
  let done = false;
  const answer = api(route).finally(() => { done = true; });
  await wait(40);
  let maxPing = 0;
  let pings = 0;
  while (!done) {
    const p = await api('/v1/ping');
    pings++;
    maxPing = Math.max(maxPing, p.ms);
    if (!done) await wait(30);
  }
  const r = await answer;
  const took = Date.now() - t0;
  fs.rmSync(run.gate, { force: true });
  return { r, took, maxPing, pings, sync: syncCalls(frames) };
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'walks-offloop-'));
  run.tmp = tmp;
  run.disk = path.join(tmp, 'disk');
  run.data = path.join(run.disk, 'data');
  run.work = path.join(run.disk, 'work');
  run.reg = path.join(run.data, 'active-sessions.json');
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['state', 'claude', path.join('disk', 'data', 'archive'), path.join('disk', 'work')]) {
    fs.mkdirSync(path.join(tmp, d), { recursive: true });
  }
  // The archive: N_ARCH records in folders of their own, one in a folder that is gone,
  // one sharing another's folder; half with their transcript copy, one found only in
  // Claude Code's own store (findTranscriptFile), the rest with none.
  const now = Math.floor(Date.now() / 1000);
  const ids = [];
  for (let i = 1; i <= N_ARCH; i++) {
    const id = crypto.randomUUID();
    ids.push(id);
    const cwd = i === 7 ? path.join(run.disk, 'dirs', 'gone') : i === 8 ? path.join(run.disk, 'dirs', 'a1')
      : path.join(run.disk, 'dirs', `a${i}`);
    if (i < 7) fs.mkdirSync(cwd, { recursive: true });
    const dir = path.join(run.data, 'archive', id);
    fs.mkdirSync(dir);
    fs.writeFileSync(path.join(dir, 'record.json'), JSON.stringify({
      id, tmuxName: `old${i}`, cwd, title: `t${i}`, archivedAt: now - 100 * i, endedAt: now - 100 * i,
    }));
    if (i % 2 === 0) fs.writeFileSync(path.join(dir, 'transcript.jsonl'), '{}\n');
  }
  const store = path.join(tmp, 'claude', 'projects', '-elsewhere');
  fs.mkdirSync(store, { recursive: true });
  fs.writeFileSync(path.join(store, `${ids[2]}.jsonl`), '{}\n');
  fs.mkdirSync(path.join(run.disk, 'dirs', 'r1'), { recursive: true });
  tmux(['new-session', '-d', '-s', SESS, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  run.log = path.join(tmp, 'slow.log');
  run.gate = path.join(tmp, 'slow.gate');
  run.stuck = path.join(tmp, 'stuck.gate');
  fs.writeFileSync(run.log, '');
  PORT = await freePortInBlock(23460, PORT);
  const child = spawn(process.execPath, [APPD], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: run.data,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: run.work,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CYCLE_ON_DEPLOY: '0',
      NODE_OPTIONS: `--require ${path.join(__dirname, 'state-offloop-slowdisk.js')} --require ${path.join(__dirname, 'walks-offloop-stuck.js')}`,
      WALKS_STUCK_ROOT: run.disk,
      WALKS_STUCK_GATE: run.stuck,
      WALKS_STUCK_ONLY: '^(work$|dirs/|data/archive)',
      SLOWDISK_ROOT: run.disk,
      SLOWDISK_GATE: run.gate,
      SLOWDISK_LOG: run.log,
      SLOWDISK_MS: String(SLOW_MS),
      // Only what the three walks touch: the folders, the archive, the registry.
      SLOWDISK_ONLY: '^(work$|dirs/|data/archive|data/active-sessions\\.json$)',
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  const from = run.out.length;   // nothing of this child is read yet: what it prints starts here
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up yet */ }
    await wait(100);
  }
  await ownDaemon(child, () => run.out.slice(from), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
  // The live session's row, written once the daemon is up (a restore at start never sees it).
  fs.writeFileSync(run.reg, JSON.stringify({ version: 1, sessions: {
    [SESS]: { name: SESS, cwd: path.join(run.disk, 'dirs', 'r1'), createdAt: now, updatedAt: now },
  } }, null, 2));
});

after(async () => {
  for (const f of [run.gate, run.stuck]) if (f) fs.rmSync(f, { force: true });
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('lib/walks: at most WALK_CALLS_AT_ONCE calls out, one walk at a time, the set-aside, and an ask that waits', async () => {
  let walksLib = null;
  try { walksLib = require('../lib/walks'); } catch { /* not built yet */ }
  assert.ok(walksLib, 'lib/walks.js: no off-loop walks in this daemon');
  let out = 0;
  let most = 0;
  const call = () => walksLib.onPlace(async () => { out++; most = Math.max(most, out); await wait(30); out--; });
  await Promise.all(Array.from({ length: 6 }, call));
  assert.strictEqual(most, walksLib.WALK_CALLS_AT_ONCE, 'the walks\' calls out at once');
  assert.ok(walksLib.WALK_CALLS_AT_ONCE <= 4, 'the bound leaves the pool\'s sixteen threads to everything else');

  let walks = 0;
  const release = [];
  const said = [];
  const w = walksLib.walker('t', () => { walks++; const n = walks; return new Promise((ok) => release.push(() => ok(n))); },
    { stuckMs: 200, log: (m) => said.push(m) });
  const a = w.ask();
  const b = w.ask();   // joins a's walk
  await wait(10);
  assert.strictEqual(walks, 1, 'two asks while a walk is out share it');
  const c = w.ask({ fresh: true });   // only a walk begun after it answers
  release.shift()();
  assert.deepStrictEqual(await a, { value: 1, stale: false });
  assert.deepStrictEqual(await b, { value: 1, stale: false });
  await wait(10);
  assert.strictEqual(walks, 2, '[fresh]: a second walk, begun after the ask');
  release.shift()();
  assert.deepStrictEqual(await c, { value: 2, stale: false });

  const t0 = Date.now();
  const d = await w.ask();   // walk 3 never returns in time
  assert.ok(Date.now() - t0 >= 190, `set aside after its bound, not before (${Date.now() - t0} ms)`);
  assert.deepStrictEqual(d, { value: 2, stale: true }, 'past the set-aside: the last result, marked stale');
  const t1 = Date.now();
  const e = await w.ask({ fresh: true });
  assert.ok(Date.now() - t1 < 100, 'a walk already set aside answers the next ask at once');
  assert.deepStrictEqual(e, { value: 2, stale: true });
  assert.strictEqual(walks, 3, 'no other walk starts while the stuck one is out');
  assert.strictEqual(said.filter((m) => /has not returned/.test(m)).length, 1, 'the stuck walk is said once');
  const f = w.ask({ wait: true });   // an answer that must be read: waits however long
  await wait(250);
  release.shift()();
  assert.deepStrictEqual(await f, { value: 3, stale: false }, '[wait]: never set aside');
  const g = await w.ask();
  assert.strictEqual(walks, 4, 'the walk back, the next ask walks again');
  release.shift()();
  void g;
});

test('recent-dirs: a ping answers while the walk waits on slowed stats and reads; the dirs equal the synchronous walk', async (t) => {
  const base = await api('/v1/sessions/recent-dirs');
  assert.strictEqual(base.status, 200);
  const m = await during('/v1/sessions/recent-dirs', SLOW_MS, /recentDirs/);
  t.diagnostic(`recent-dirs on a disk slowed ${SLOW_MS} ms a call: answered in ${m.took} ms, longest ping ${m.maxPing} ms (${m.pings} pings), ${m.sync.length} slowed sync calls on the loop`);
  assert.strictEqual(m.r.status, 200);
  assert.strictEqual(m.sync.length, 0, `the walk's calls on the loop:\n${m.sync.slice(0, 5).join('\n')}`);
  assert.ok(m.maxPing < 3 * SLOW_MS, `a ping waited ${m.maxPing} ms behind the walk (${m.took} ms)`);
  // Against the synchronous walk over the disk as it is now (the daemon's own reconcile may
  // have rewritten the registry since the unslowed ask).
  const want = recentDirsSync();
  assert.deepStrictEqual(m.r.body.dirs, want, 'the same folders, in the same order, as the synchronous walk');
  assert.ok(!m.r.body.stale, 'a walk back within the set-aside is not stale');
  assert.ok(want.includes(path.join(run.disk, 'dirs', 'a1')) && !want.includes(path.join(run.disk, 'dirs', 'gone')),
    `the archive's folders, the gone one left out: ${JSON.stringify(want)}`);
});

test('archive list: a ping answers while the records and transcripts are read slowly; the rows equal the unslowed ones', async (t) => {
  const base = await api('/v1/archive');
  assert.strictEqual(base.status, 200);
  assert.strictEqual(base.body.archives.length, N_ARCH);
  const m = await during('/v1/archive', SLOW_MS, /listArchives|loadArchive|findTranscriptFile|v1\/archive/);
  t.diagnostic(`archive list on a disk slowed ${SLOW_MS} ms a call: answered in ${m.took} ms, longest ping ${m.maxPing} ms (${m.pings} pings), ${m.sync.length} slowed sync calls on the loop`);
  assert.strictEqual(m.r.status, 200);
  assert.ok(m.maxPing < 3 * SLOW_MS, `a ping waited ${m.maxPing} ms behind the walk (${m.took} ms)`);
  assert.deepStrictEqual(m.r.body, base.body, 'the same rows, order and fields');
  const present = Object.fromEntries(m.r.body.archives.map((r) => [r.tmuxName, r.transcriptPresent]));
  assert.deepStrictEqual(present, { old1: false, old2: true, old3: true, old4: true, old5: false, old6: true, old7: false, old8: true },
    'a copy, or Claude Code\'s own transcript found elsewhere, says present');
  assert.ok(!m.r.body.stale);
});

test('session list: the registry\'s stat and read leave the loop, and a change is still read', async (t) => {
  // A new size and mtime: the listing must read the registry again.
  const now = Math.floor(Date.now() / 1000);
  fs.writeFileSync(run.reg, JSON.stringify({ version: 1, sessions: {
    [SESS]: { name: SESS, cwd: path.join(run.disk, 'dirs', 'r1'), createdAt: now, updatedAt: now, note: 'changed' },
  } }, null, 2));
  const m = await during('/v1/sessions', 2 * SLOW_MS, /registryCached/);
  t.diagnostic(`session list on a registry slowed ${2 * SLOW_MS} ms a call: answered in ${m.took} ms, longest ping ${m.maxPing} ms, ${m.sync.length} slowed registry calls on the loop`);
  assert.strictEqual(m.r.status, 200);
  assert.ok(m.r.body.sessions.some((s) => s.name === SESS), 'the session is listed');
  assert.strictEqual(m.sync.length, 0, `the registry's calls on the loop:\n${m.sync.slice(0, 4).join('\n')}`);
  assert.ok(m.maxPing < 3 * SLOW_MS, `a ping waited ${m.maxPing} ms behind the listing (${m.took} ms)`);
});

test('a stuck walk: recent-dirs and the archive list answer their last result, marked stale, after the set-aside', async (t) => {
  const lastDirs = (await api('/v1/sessions/recent-dirs')).body.dirs;
  const lastRows = (await api('/v1/archive')).body.archives;
  fs.writeFileSync(run.stuck, '');   // the walks' calls hang until it goes (walks-offloop-stuck.js)
  const [dirs, rows] = await Promise.all([api('/v1/sessions/recent-dirs'), api('/v1/archive')]);
  const ping = await api('/v1/ping');
  t.diagnostic(`stuck: recent-dirs answered in ${dirs.ms} ms, the archive list in ${rows.ms} ms, a ping in ${ping.ms} ms`);
  assert.strictEqual(dirs.status, 200);
  assert.strictEqual(dirs.body.stale, true, 'recent-dirs past the set-aside is marked stale');
  assert.deepStrictEqual(dirs.body.dirs, lastDirs, 'and answers the last walk\'s folders');
  assert.strictEqual(rows.status, 200);
  assert.strictEqual(rows.body.stale, true, 'the archive list past the set-aside is marked stale');
  assert.deepStrictEqual(rows.body.archives, lastRows, 'and answers the last walk\'s rows');
  for (const r of [dirs, rows]) assert.ok(r.ms >= 4500 && r.ms < 8000, `answered at the set-aside (${r.ms} ms)`);
  const again = await api('/v1/sessions/recent-dirs');
  assert.ok(again.body.stale && again.ms < 1000, `the walk still out: the next ask answers stale at once (${again.ms} ms)`);
  assert.ok(ping.ms < 1000, `the loop is free (${ping.ms} ms)`);
  assert.ok(/recent folders: the walk has not returned in 5 s/.test(run.out), 'the stuck walk is said in the log');
  // The disk answers again: the stuck walk returns, and the next ask walks afresh.
  fs.rmSync(run.stuck, { force: true });
  let back = await api('/v1/sessions/recent-dirs');
  for (let i = 0; i < 50 && back.body.stale; i++) { await wait(100); back = await api('/v1/sessions/recent-dirs'); }
  assert.ok(!back.body.stale, 'a walk back: no longer stale');
  assert.deepStrictEqual(back.body.dirs, recentDirsSync());
});
