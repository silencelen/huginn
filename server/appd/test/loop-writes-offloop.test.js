'use strict';
// P10b, the daemon's every-tick file writes (rows 1-7 of the survey): a tick that
// changed nothing writes nothing, a real change is on disk and a reader sees it,
// a heartbeat stays fresh enough for its reader, and on a slow disk a tick with
// nothing changed does not hold the loop.
//
// Unit attacks on each writer first (lib/session-registry, lib/accounts,
// lib/sentinels, lib/usageledger; saveHeadroomState and saveLedger lifted out of
// the daemon; the reset times of lib/plan), then daemons under the
// slow-disk preload of state-offloop.test.js, NARROWED TO THE WRITE PATH: only
// the `.tmp` files these writers rename into place are slow, so the preload's
// log counts their writes (armed at 1 ms) and, armed at 2 s, a write the loop
// waits on shows as a hold. Reads of the same files are other pieces (rows 19-30).
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process
const { stopDaemon } = require('./stop-daemon');

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const scratchDirs = [];
const scratch = (prefix, dir = os.tmpdir()) => { const d = fs.mkdtempSync(path.join(dir, prefix)); scratchDirs.push(d); return d; };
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

/** Calls of fs[name] (fs.promises[name] with `promises`) whose argument [argIndex] passes [match], while [fn] runs. */
async function counting(name, match, fn, { promises = false, argIndex = 0 } = {}) {
  const host = promises ? fs.promises : fs;
  const real = host[name];
  let n = 0;
  host[name] = function spy(...a) { if (match(String(a[argIndex]))) n++; return real.apply(this, a); };
  try { await fn(); } finally { host[name] = real; }
  return n;
}

// ---- unit: the writers ------------------------------------------------------

test('row 1 (unit): a pass that only moved the sightings of the rows it saw is no change; any other difference is', () => {
  const sessreg = require('../lib/session-registry');
  const live = [{ name: 'a', createdAt: 100, claudeSessionId: 'id-a', cwd: '/w', serverPid: '7', serverStart: '9' }];
  // As on disk: one pass's registry, through JSON.
  const disk = JSON.parse(JSON.stringify(sessreg.mergeLive({}, live, 100, 100_000, { run: 'r1', at: 1 })));
  const next = sessreg.mergeLive(disk, live, 200, 200_400, { run: 'r1', at: 5 });
  assert.notEqual(next.a.updatedAt, disk.a.updatedAt, 'the pass moved the sighting');
  assert.equal(sessreg.onlySightingsMoved(disk, next, new Set(['a'])), true);
  // The same row with its keys in another order (another writer wrote it) is the same row.
  const shuffled = { a: Object.fromEntries(Object.entries(disk.a).reverse()) };
  assert.equal(sessreg.onlySightingsMoved(shuffled, next, ['a']), true);
  // A row the pass did not see keeps its stamps: a moved one there is a change.
  assert.equal(sessreg.onlySightingsMoved(disk, next, []), false);
  // Real changes: a field, a new row, a dropped row, lost marks cleared.
  const moved = sessreg.mergeLive(disk, [{ ...live[0], cwd: '/elsewhere' }], 200, 200_400, { run: 'r1', at: 5 });
  assert.equal(sessreg.onlySightingsMoved(disk, moved, ['a']), false);
  const more = sessreg.mergeLive(disk, [...live, { ...live[0], name: 'b' }], 200, 200_400, { run: 'r1', at: 5 });
  assert.equal(sessreg.onlySightingsMoved(disk, more, ['a', 'b']), false);
  assert.equal(sessreg.onlySightingsMoved(disk, {}, ['a']), false);
  const lost = { a: { ...disk.a, lostAt: 150, lostServer: { pid: 7, start: 9 } } };
  assert.equal(sessreg.onlySightingsMoved(lost, sessreg.mergeLive(lost, live, 200, 200_400, { run: 'r1', at: 5 }), ['a']), false);
  // The bound on a sighting's wait: longer than a pass, at most five minutes.
  assert.ok(sessreg.SIGHTING_REFRESH_S > 60 && sessreg.SIGHTING_REFRESH_S <= 300, String(sessreg.SIGHTING_REFRESH_S));
});

test('row 2 (unit): ten saves of the same login write its record once; new tokens are written at once', async () => {
  const { AccountStore } = require('../lib/accounts');
  const root = scratch('lw-acct-');
  const dir = path.join(root, 'accounts');
  const credsPath = path.join(root, '.credentials.json');
  const cfg = path.join(root, '.claude.json');
  const expiresAt = Date.now() + 3_600_000; // one credentials file: its expiry does not move between reads
  const creds = (access) => ({ claudeAiOauth: { accessToken: access, refreshToken: 'rt-lw-1', expiresAt, scopes: ['user:inference'], subscriptionType: 'max' } });
  fs.writeFileSync(credsPath, JSON.stringify(creds('at-1')));
  fs.writeFileSync(cfg, '{}');
  const store = new AccountStore(dir, credsPath, cfg);
  const intoDir = (p) => path.dirname(p) === dir && p.endsWith('.json');
  let slug = null;
  const n = await counting('renameSync', intoDir, async () => {
    for (let i = 0; i < 10; i++) slug = store.save('user@example.com', creds('at-1'), { orgName: 'Example' });
  }, { argIndex: 1 });
  assert.ok(slug, 'saved');
  assert.ok(n <= 1, `${n} writes for ten saves of the same login`);
  const before = store.readProfile(slug);
  const m = await counting('renameSync', intoDir, async () => { store.save('user@example.com', creds('at-2'), { orgName: 'Example' }); }, { argIndex: 1 });
  assert.equal(m, 1, 'a new access token is a change');
  const now = store.readProfile(slug);
  assert.equal(now.credentials.claudeAiOauth.accessToken, 'at-2');
  assert.ok(now.savedAt >= before.savedAt, 'savedAt is the last real write');
  assert.equal(now.firstSeen, before.firstSeen);
});

test('row 4 (unit): ten ticks with the same fable sessions write the list once; a change is written; a list that went missing is written again', async () => {
  const sentinels = require('../lib/sentinels');
  const dir = path.join(scratch('lw-fable-'), 'headroom');
  const file = path.join(dir, 'fable-sessions');
  const n = await counting('renameSync', (p) => p === file, async () => {
    for (let i = 0; i < 10; i++) sentinels.writeFableSessions(dir, ['s-1', 's-2']);
  }, { argIndex: 1 });
  assert.ok(n <= 1, `${n} writes for ten ticks of the same list`);
  assert.equal(fs.readFileSync(file, 'utf8'), 's-1\ns-2\n');
  sentinels.writeFableSessions(dir, ['s-1', 's-3']);
  assert.equal(fs.readFileSync(file, 'utf8'), 's-1\ns-3\n', 'a change is on disk at once (the gate reads it)');
  fs.unlinkSync(file);
  sentinels.writeFableSessions(dir, ['s-1', 's-3']);
  assert.equal(fs.readFileSync(file, 'utf8'), 's-1\ns-3\n', 'a list that went missing is written again by the next tick');
  sentinels.writeFableSessions(dir, []);
  assert.equal(fs.readFileSync(file, 'utf8'), '');
});

test('row 6 (unit): the heartbeat touch is kept, off the loop: touchAsync moves the mtime with no sync call; false when not armed', async () => {
  const sentinels = require('../lib/sentinels');
  const dir = path.join(scratch('lw-touch-'), 'headroom');
  sentinels.arm(dir, 'STOP', 'test hold', Date.now());
  const file = path.join(dir, 'STOP');
  const old = new Date(Date.now() - 3_600_000);
  fs.utimesSync(file, old, old);
  const at = Date.now();
  let r = null;
  let none = null;
  const sync = await counting('utimesSync', () => true, async () => {
    r = await sentinels.touchAsync(dir, 'STOP', at);
    none = await sentinels.touchAsync(dir, 'STOP-FABLE', at);
  });
  assert.equal(sync, 0, 'no utimesSync on the loop');
  assert.equal(r, true);
  assert.equal(none, false);
  assert.ok(Math.abs(fs.statSync(file).mtimeMs - at) < 1000, 'the gate reads a fresh mtime');
});

// ---- rows 3 and 5, lifted out of the daemon as the existing tests lift them --
//
// ⚠ THE SAME SANDBOXES AS THOSE TESTS. sentinel-account.test.js lifts
// saveHeadroomState with fs, path, two lib modules and its data paths, and
// projectbudget-appd.test.js lifts saveLedger with its own short list. A writer
// that leaned on a new name of the daemon's module scope would throw there,
// inside its own try, and write nothing at all: a restart would read back
// nothing (GUARDS: red before this piece's fix as sentinel-account test 40 and
// projectbudget-appd tests 211-216, green here).
const { lift: liftLadder } = require('./ladder-lift');
const stateFileLib = require('../lib/statefile');
const { lift: liftAppd } = require('./lift-appd');
const planLib = require('../lib/plan');
const headroomLib = require('../lib/headroom');
const budgetLib = require('../lib/projectbudget');

function headroomBox(dataDir, clock) {
  const lines = [];
  // The daemon's clock, moved by the test (the five-minute bound on the stamps).
  const FakeDate = class extends Date { static now() { return clock.now; } };
  const box = liftLadder(['hstate', 'saveHeadroomState', 'normalizeHeadroomState'], {
    fs, path, stateFileLib, sentinelsLib: require('../lib/sentinels'), keepAwakeLib: require('../lib/keepawake'),
    DATA_DIR: dataDir,
    HEADROOM_DIR: path.join(dataDir, 'headroom'),
    HEADROOM_STATE_FILE: path.join(dataDir, 'headroom.json'),
    log: (...a) => lines.push(a.join(' ')),
    Date: FakeDate,
  }, { extra: 'let headroomStateCache = null;' });
  // Written off the loop (lib/statefile saveSoon): each save is waited for until it is on disk.
  const file = path.join(dataDir, 'headroom.json');
  const saveHeadroomState = async (st) => { box.saveHeadroomState(st); assert.equal(await stateFileLib.landed(file), true, 'the save has not landed'); };
  return { hstate: box.hstate, saveHeadroomState, lines, file };
}

/** The endpoint's three rows as captured (test/plan.test.js), the reading's own sub-second part [frac]. */
const usageBody = (frac, pct = 50) => ({
  limits: [
    { kind: 'session', group: 'session', percent: 17, severity: 'normal', resets_at: `2026-08-27T07:50:00.${frac}+00:00`, scope: null },
    { kind: 'weekly_all', group: 'weekly', percent: pct, severity: 'normal', resets_at: `2026-08-31T17:00:00.${frac}+00:00`, scope: null },
    { kind: 'weekly_scoped', group: 'weekly', percent: 50, severity: 'normal', resets_at: `2026-08-31T17:00:00.${frac}+00:00`, scope: { model: { id: null, display_name: 'Fable' } } },
  ],
});

/** One headroom tick's account row and keep-awake verdict, stamped now. */
function stampTick(st, clock, windows) {
  st.accounts['acct-a'] = { email: null, readAt: clock.now, live: true, windows, red: { session: null, weekly_all: null, weekly_fable: null } };
  st.keepAwake = { ...st.keepAwake, why: 'a 5-hour window is already running', evaluatedAt: clock.now };
}

test('row 3 (lifted, GUARD): ten ticks that move only the stamps write headroom.json once; a real change is on disk at once and a restart reads it back; the stamps reach disk within five minutes', async () => {
  const dataDir = scratch('lw-hr-');
  const clock = { now: Date.parse('2026-12-09T02:10:00Z') };
  const d = headroomBox(dataDir, clock);
  const st = d.hstate();
  const windows = headroomLib.windowsOf(planLib.normalizePlan(usageBody('296172')).limits);
  const n = await counting('rename', (p) => p === d.file, async () => {
    for (let i = 0; i < 10; i++) { clock.now += 20_000; stampTick(st, clock, windows); await d.saveHeadroomState(st); }
  }, { promises: true, argIndex: 1 });
  assert.equal(n, 1, `${n} writes for ten ticks that moved only the stamps (${d.lines.join('; ')})`);
  assert.ok(!('__onDisk' in JSON.parse(fs.readFileSync(d.file, 'utf8'))), 'the memory of what is on disk is not in the file');

  // A real change: on disk at once, and a restart (a new process) reads it back.
  st.sentinels.STOP = { account: 'acct-a', reason: 'weekly_all 99%' };
  clock.now += 20_000;
  stampTick(st, clock, windows);
  await d.saveHeadroomState(st);
  const again = headroomBox(dataDir, clock).hstate();
  assert.deepEqual(again.sentinels.STOP, { account: 'acct-a', reason: 'weekly_all 99%' });
  assert.equal(again.accounts['acct-a'].readAt, clock.now, 'a write carries the stamps of its tick');

  // The heartbeat bound: stamps alone wait at most five minutes.
  const m = await counting('rename', (p) => p === d.file, async () => {
    for (let i = 0; i < 15; i++) { clock.now += 20_000; stampTick(st, clock, windows); await d.saveHeadroomState(st); }
  }, { promises: true, argIndex: 1 });
  assert.equal(m, 1, `${m} writes in five minutes of ticks that moved only the stamps`);
  const disk = JSON.parse(fs.readFileSync(d.file, 'utf8'));
  assert.ok(clock.now - disk.accounts['acct-a'].readAt <= 5 * 60_000, 'the stamps on disk are at most five minutes old');
  // A file that went is written by the next tick.
  fs.unlinkSync(d.file);
  await d.saveHeadroomState(st);
  assert.ok(fs.existsSync(d.file));
});

test('row 3 (lifted, live shape): ticks whose readings differ only in the reading\'s own sub-second jitter write headroom.json once', async () => {
  const dataDir = scratch('lw-hr-live-');
  const clock = { now: Date.parse('2026-12-09T02:10:00Z') };
  const d = headroomBox(dataDir, clock);
  const st = d.hstate();
  const n = await counting('rename', (p) => p === d.file, async () => {
    for (let i = 0; i < 10; i++) {
      clock.now += 7_500;
      const frac = String(100_000 + i * 87_731).padStart(6, '0');
      stampTick(st, clock, headroomLib.windowsOf(planLib.normalizePlan(usageBody(frac)).limits));
      await d.saveHeadroomState(st);
    }
  }, { promises: true, argIndex: 1 });
  assert.ok(n <= 1, `${n} writes for ten readings of the same windows`);
  // A real move of a window is a change.
  stampTick(st, clock, headroomLib.windowsOf(planLib.normalizePlan(usageBody('512345', 51)).limits));
  await d.saveHeadroomState(st);
  assert.equal(JSON.parse(fs.readFileSync(d.file, 'utf8')).accounts['acct-a'].windows.weekly_all.percent, 51);
});

test('resetsAt (unit): the reading\'s own sub-second part is steadied where it is read, never earlier than the endpoint said', () => {
  const read = (frac) => planLib.normalizePlan(usageBody(frac)).limits.map((l) => l.resetsAt);
  const a = read('296153');
  assert.deepEqual(read('871402'), a, 'the same resets read a minute apart are the same values');
  assert.deepEqual(read('000004'), a);
  const raw = usageBody('296153').limits.map((l) => l.resets_at);
  a.forEach((v, i) => {
    const lag = Date.parse(v) - Date.parse(raw[i]);
    assert.ok(lag >= 0 && lag < 1000, `${v} for ${raw[i]}: never earlier, under a second later`);
  });
  // A whole second passes as it came; nothing stays nothing.
  const one = (resetsAt) => planLib.normalizePlan({ limits: [{ kind: 'weekly_all', percent: 5, resets_at: resetsAt }] }).limits[0].resetsAt;
  assert.equal(one('2026-08-31T17:00:00Z'), '2026-08-31T17:00:00Z');
  assert.equal(one('2026-08-31T17:00:00.000+00:00'), '2026-08-31T17:00:00.000+00:00');
  assert.equal(one(null), null);
  assert.equal(one(undefined), null);
  assert.equal(one('soon'), 'soon', 'what does not parse is passed on as it came');
  // The older top-level shape too.
  const old = (frac) => planLib.normalizePlan({ seven_day: { utilization: 50, resets_at: `2026-08-31T17:00:00.${frac}+00:00` } }).limits[0].resetsAt;
  assert.equal(old('296172'), old('999999'));
});

test('row 5 (lifted, GUARD): ten looks with the same ledger write it once; a change at once; a ledger that went is written again', async () => {
  const store = path.join(scratch('lw-budget-'), 'budget');
  const box = liftAppd(['loadLedger', 'saveLedger', 'budgetView'], {
    budgetLib, reportsLib: require('../lib/projectreports'), fs, path, crypto, process, Buffer,
    BUDGET_STORE: store,
    BUDGET_LEDGER_MAX_BYTES: 8 * 1024 * 1024,
    budgetPath: (id) => path.join(store, `${id}.json`),
    log: () => { },
  }, 'const budgetReadSaid = new Set();\nconst budgetUnsaved = new Set();\nconst budgetTooBigSaid = new Set();');
  const file = path.join(store, 'p1.json');
  const ledger = budgetLib.emptyLedger(Date.parse('2026-12-07T00:00:00Z'));
  const results = [];
  const n = await counting('renameSync', (p) => p === file, async () => {
    for (let i = 0; i < 10; i++) results.push(box.saveLedger('p1', ledger));
  }, { argIndex: 1 });
  assert.equal(n, 1, `${n} writes for ten looks that counted nothing new`);
  assert.deepEqual(results, Array(10).fill(true), 'a skipped write is a saved ledger to its callers');
  ledger.seq = 1;
  assert.equal(box.saveLedger('p1', ledger), true);
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).seq, 1, 'a change is on disk at once');
  fs.unlinkSync(file);
  assert.equal(box.saveLedger('p1', ledger), true);
  assert.equal(JSON.parse(fs.readFileSync(file, 'utf8')).seq, 1, 'a ledger that went is written again');
});

test('row 7 (unit): the usage ledger is written off the loop, and only when it changed', async () => {
  const ul = require('../lib/usageledger');
  const file = path.join(scratch('lw-usage-'), 'usage', 'ledger.json');
  const w = ul.writer(file);
  const ledger = ul.load(file);
  ledger.files['/t/x.jsonl'] = { size: 10 };
  let sync = 0;
  const renames = await counting('rename', (p) => p === file, async () => {
    sync += await counting('writeFileSync', () => true, async () => {
      sync += await counting('renameSync', () => true, async () => {
        for (let i = 0; i < 10; i++) await w.save(ledger);
      });
    });
  }, { promises: true, argIndex: 1 });
  assert.equal(sync, 0, 'no sync write on the loop');
  assert.ok(renames <= 1, `${renames} writes for ten sweeps of the same ledger`);
  ledger.files['/t/y.jsonl'] = { size: 20 };
  assert.equal(await w.save(ledger), true);
  assert.deepEqual(ul.load(file).files, ledger.files, 'a change is on disk when the save resolves');
});

// ---- daemon ------------------------------------------------------------------

let PORT = 17700 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const SESS = `lw_${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');
const daemons = [];

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }

/** A daemon's folders. In memory (Linux; elsewhere the usual folder): slow is what a test makes slow, and not the disk below that. */
function makeRoot() {
  const root = scratch('lw-d-', fs.existsSync('/dev/shm') ? '/dev/shm' : undefined);
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(root, d));
  fs.writeFileSync(path.join(root, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  fs.writeFileSync(path.join(root, 'relay.sh'), `printf 'sent\\n' >> '${path.join(root, 'relay.log')}'\n`, { mode: 0o700 });
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  // Counting from the start: every slowed call is logged, at 1 ms each.
  fs.writeFileSync(path.join(root, 'slow.gate'), '1');
  try { tmux(['has-session', '-t', `=${SESS}`]); } catch {
    tmux(['new-session', '-d', '-s', SESS, '-c', root, '-x', '80', '-y', '24', 'cat >/dev/null']);
  }
  return root;
}

async function startDaemon(root, extra = {}) {
  for (const c of daemons) if (c.exitCode === null && c.signalCode === null) await stopDaemon(c);
  const run = { root, child: null, out: '', err: '', token: fs.readFileSync(path.join(root, 'token'), 'utf8') };
  const data = path.join(root, 'data');
  PORT = await freePortInBlock(17700, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  run.child = spawn(process.execPath, ['--require', PRELOAD, path.join(__dirname, '..', 'huginn-appd.js')], {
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
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(root, 'relay.sh'),
      HUGINN_APPD_LOOP_LAG_MS: '100',
      HUGINN_APPD_RECONCILE_MS: '200',
      SLOWDISK_ROOT: data,
      SLOWDISK_GATE: path.join(root, 'slow.gate'),
      SLOWDISK_LOG: path.join(root, 'slow.log'),
      SLOWDISK_ASYNC: '1',
      SLOWDISK_MS: '2000',
      // The write path only: the tmp files the row 1, 3 and 4 writers rename into place.
      SLOWDISK_ONLY: '^(active-sessions\\.json\\.tmp|headroom(-settings)?\\.json\\.tmp|headroom/fable-sessions\\.tmp)$',
      ...extra,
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

const registry = (root) => { try { return JSON.parse(fs.readFileSync(path.join(root, 'data', 'active-sessions.json'), 'utf8')).sessions; } catch { return null; } };
const slowLines = (root) => fs.readFileSync(path.join(root, 'slow.log'), 'utf8').split('\n');
// One write of the tmp per save, made on the main thread (sync) or off it (fs.promises).
const writesOf = (root, base) => slowLines(root).filter((l) => l.startsWith(`sync writeFileSync ${base} `) || l.startsWith(`async writeFile ${base} `)).length;
const holds = (out) => [...out.matchAll(/loop: held (\d+) ms; in flight: ([^\n]*)/g)].map((m) => ({ ms: Number(m[1]), jobs: m[2] }));
const tick = (run) => run.api('/v1/headroom/settings', { method: 'PATCH', body: '{}' });

after(async () => {
  for (const c of daemons) await stopDaemon(c);
  try { tmux(['kill-server']); } catch { /* no server */ }
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('rows 1, 3, 4 (daemon): passes and ticks that change nothing write nothing; a new session is on disk; with those writes at 2 s the loop is not held', async (t) => {
  const root = makeRoot();
  // The sighting's heartbeat (every fifth pass by default, 1 s at this test's 200 ms passes; its own tests below)
  // is set long here, so this window shows only what passes that change nothing write.
  const run = await startDaemon(root, { HUGINN_APPD_SIGHTING_MS: '60000' });
  await until(() => registry(root) && registry(root)[SESS], 15_000, 'the first pass recording the session');
  await wait(6_000); // the headroom tick 5 s after start has run
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  await wait(2_500); // twelve passes at 200 ms, nothing changed
  const regWrites = writesOf(root, 'active-sessions.json.tmp');
  for (let i = 0; i < 10; i++) {
    assert.equal((await tick(run)).status, 200);
    await wait(250);
  }
  const hr = writesOf(root, 'headroom.json.tmp');
  const fable = writesOf(root, 'fable-sessions.tmp');
  t.diagnostic(`writes with nothing changed: registry ${regWrites} in ~12 passes, headroom.json ${hr} and fable-sessions ${fable} in 10 ticks`);
  assert.ok(regWrites <= 1, `the registry was written ${regWrites} times by passes that changed nothing`);
  assert.ok(hr <= 1, `headroom.json was written ${hr} times by ticks that changed nothing`);
  assert.ok(fable <= 1, `fable-sessions was written ${fable} times by ticks that changed nothing`);

  // A real change is on disk within a pass or two, where a reader looks.
  tmux(['new-session', '-d', '-s', `${SESS}b`, '-c', root, '-x', '80', '-y', '24', 'cat >/dev/null']);
  try {
    await until(() => registry(root) && registry(root)[`${SESS}b`], 10_000, 'the new session in active-sessions.json');
    await wait(600);
    // Every write of those files now takes 2 s: passes and ticks with nothing changed must not wait on one.
    fs.writeFileSync(path.join(root, 'slow.gate'), '2000');
    const from = run.out.length;
    await wait(3_000);
    for (let i = 0; i < 3; i++) { await tick(run); await wait(300); }
    fs.writeFileSync(path.join(root, 'slow.gate'), '1');
    const big = holds(run.out.slice(from)).filter((h) => h.ms >= 250);
    t.diagnostic(`loop holds >= 250 ms with the writes at 2 s: ${big.map((h) => `${h.ms} (${h.jobs})`).join('; ') || 'none'}`);
    assert.deepEqual(big, [], 'a pass or tick with nothing changed held the loop on a slow write');
  } finally {
    try { tmux(['kill-session', '-t', `=${SESS}b`]); } catch { /* gone */ }
  }
});

test('row 1 (daemon): the sighting is a heartbeat kept fresh within its bound (HUGINN_APPD_SIGHTING_MS), not written every pass', async (t) => {
  const root = makeRoot();
  await startDaemon(root, { HUGINN_APPD_SIGHTING_MS: '1000' });
  await until(() => registry(root) && registry(root)[SESS], 15_000, 'the first pass recording the session');
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  let worst = 0;
  for (let i = 0; i < 16; i++) {
    await wait(250);
    const row = registry(root)[SESS];
    worst = Math.max(worst, Date.now() / 1000 - Number(row.updatedAt));
  }
  const n = writesOf(root, 'active-sessions.json.tmp');
  t.diagnostic(`oldest sighting on disk ${worst.toFixed(2)} s; ${n} registry writes in 4 s of passes at 200 ms`);
  // 1 s bound + a pass + the whole-second stamp, with margin for a loaded box.
  assert.ok(worst <= 3.5, `the sighting on disk was ${worst.toFixed(2)} s old`);
  assert.ok(n >= 1 && n <= 8, `${n} writes in 4 s: the bound is not being kept`);
});

test('row 1 (unit): without HUGINN_APPD_SIGHTING_MS the heartbeat is five reconcile passes, read as the daemon reads its pass, and never more than 5 minutes', () => {
  const lib = path.join(__dirname, '..', 'lib', 'session-registry.js');
  const boundWith = (env) => {
    const clean = { ...process.env };
    delete clean.HUGINN_APPD_SIGHTING_MS;
    delete clean.HUGINN_APPD_RECONCILE_MS;
    const out = require('node:child_process').execFileSync(process.execPath,
      ['-e', `process.stdout.write(String(require(${JSON.stringify(lib)}).SIGHTING_REFRESH_MS))`],
      { env: { ...clean, ...env }, encoding: 'utf8' });
    return Number(out);
  };
  assert.deepEqual({
    production: boundWith({}),
    shortPass: boundWith({ HUGINN_APPD_RECONCILE_MS: '250' }),
    setOutright: boundWith({ HUGINN_APPD_RECONCILE_MS: '250', HUGINN_APPD_SIGHTING_MS: '60000' }),
    passPastItsCap: boundWith({ HUGINN_APPD_RECONCILE_MS: '600000' }),
    garbage: boundWith({ HUGINN_APPD_RECONCILE_MS: 'soon' }),
  }, { production: 300000, shortPass: 1250, setOutright: 60000, passPastItsCap: 300000, garbage: 300000 });
});
