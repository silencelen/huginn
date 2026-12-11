'use strict';
// The session list's background-task scan runs off the event loop (Train K, K3a).
//
// A daemon was held 15.7 s with the session list in flight: backgroundWork read a
// session's tasks directory with readdirSync, then lib/tasks scanTasks read it again
// and stat'ed each entry with statSync, all on the loop, while a busy disk kept each
// stat waiting in the kernel. A long-running session keeps hundreds of task files.
//
// A test daemon here holds a session whose tasks directory has N agent links, under a
// preload (tasks-offloop-slowfs.js) that makes each stat of them slow, or stuck, and
// logs each with the daemon frames that made it. Checked by what answered and what the
// log holds, never by a clock:
//   - a ping answers while the list's N slow stats run; no stat is made on the loop,
//     and the directory is read once;
//   - the row's count is the synchronous scanTasks' for the same directory, and in
//     process scanTasksOffLoop answers as scanTasks over agents and shells alike;
//   - a stuck scan leaves the row its last count, marked stale, with one scan out, and
//     /v1/status answers beside it; the restart sweep (lifted with restartHold and the
//     scan) picks nothing, so types no /exit, while the count cannot be read.
//
// Claude Code's tasks directory lives under /tmp/claude-<uid>/<slug>/: this test makes
// one under a slug of its own and removes it after, as routes-restart.test.js does.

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
const tasksLib = require('../lib/tasks');
const runtimeLib = require('../lib/runtime');

const APPD = path.join(__dirname, '..', 'huginn-appd.js');
let PORT = 17600 + (process.pid % 20);   // the block's pick; before() moves to a free port of it (./daemon-port)
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const SESS = `tkoff_${process.pid}`;
const HEX = String(process.pid).padStart(12, '0');
const CLAUDE_ID = `7a5c0000-0000-4000-8000-${HEX}`;
const SLUG = `-tmp-tasks-offloop-${process.pid}`;
const TMUX_SOCK = `huginn-test-tkoff-${process.pid}`;
const N = 10;          // agent links in the session's tasks directory
const SLOW_MS = 800;   // each slowed stat: on the loop, N of them held it N x this

const run = { child: null, tmp: null, token: '', out: '', log: '', gate: '', stuck: '', tasksRoot: '', tasks: '' };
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
const logLines = () => fs.readFileSync(run.log, 'utf8').split('\n').filter(Boolean);
const stats = () => logLines().filter((l) => /^(statSync|async stat) /.test(l));
const reads = () => logLines().filter((l) => /^(readdirSync|async readdir) /.test(l));
const list = () => api('/v1/sessions?preview=1');
const rowOf = (r) => (r && r.body && Array.isArray(r.body.sessions) ? r.body.sessions.find((s) => s.name === SESS) : undefined);
const stuckSaid = () => run.out.split('\n').filter((l) => l.includes('tasks directory scan has not returned')).length;

async function logShows(re, ms = 60_000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (logLines().some((l) => re.test(l))) return true;
    await wait(25);
  }
  return false;
}

/** The agents' transcripts grown just now: each link counts as a working agent. */
function freshen() {
  const now = new Date();
  for (let i = 1; i <= N; i++) fs.utimesSync(path.join(run.tmp, 'agents', `agent-a${i}.jsonl`), now, now);
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'tasks-offloop-'));
  run.tmp = tmp;
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['data', 'state', 'claude', 'agents']) fs.mkdirSync(path.join(tmp, d));
  const proj = path.join(tmp, 'claude', 'projects', SLUG);
  fs.mkdirSync(proj, { recursive: true });
  const transcript = path.join(proj, `${CLAUDE_ID}.jsonl`);
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'user', timestamp: new Date().toISOString(), message: { role: 'user', content: 'Start the agents.' } })}\n`);
  run.tasksRoot = path.join('/tmp', `claude-${process.getuid()}`, SLUG);
  run.tasks = path.join(run.tasksRoot, CLAUDE_ID, 'tasks');
  fs.mkdirSync(run.tasks, { recursive: true });
  for (let i = 1; i <= N; i++) {
    const target = path.join(tmp, 'agents', `agent-a${i}.jsonl`);
    fs.writeFileSync(target, '{}\n');
    fs.symlinkSync(target, path.join(run.tasks, `a${i}.output`));
  }
  tmux(['new-session', '-d', '-s', SESS, '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  // Stamped after its tmux session exists: an older stamp is dropped as a previous session's.
  fs.writeFileSync(path.join(tmp, 'state', SESS), JSON.stringify({
    state: 'idle', sessionId: CLAUDE_ID, transcript, cwd: tmp, ts: Math.floor(Date.now() / 1000),
  }));
  run.log = path.join(tmp, 'slow.log');
  run.gate = path.join(tmp, 'slow.gate');
  run.stuck = path.join(tmp, 'stuck.gate');
  fs.writeFileSync(run.log, '');
  PORT = await freePortInBlock(17600, PORT);
  const child = spawn(process.execPath, [APPD], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CYCLE_ON_DEPLOY: '0',
      NODE_OPTIONS: `--require ${path.join(__dirname, 'tasks-offloop-slowfs.js')}`,
      TKS_SLOW_DIR: run.tasks,
      TKS_SLOW_MS: String(SLOW_MS),
      TKS_SLOW_LOG: run.log,
      TKS_SLOW_GATE: run.gate,
      TKS_STUCK_GATE: run.stuck,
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
});

after(async () => {
  for (const f of [run.gate, run.stuck]) if (f) fs.rmSync(f, { force: true });
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
  if (run.tasksRoot) fs.rmSync(run.tasksRoot, { recursive: true, force: true });
});

test('a ping answers while the list\'s tasks scan waits on N slow stats: none on the loop, one directory read', async () => {
  freshen();
  const warm = rowOf(await list());
  assert.ok(warm, `the session is listed: ${run.out.slice(-600)}`);
  fs.writeFileSync(run.log, '');
  fs.writeFileSync(run.gate, '');
  let listed, ping, atPing;
  try {
    const listing = list();
    assert.ok(await logShows(/^(statSync|async stat) /), 'the scan reached its stats');
    ping = await api('/v1/ping');
    atPing = stats().length;
    listed = await listing;
  } finally { fs.rmSync(run.gate, { force: true }); }
  const made = stats();
  const onLoop = made.filter((l) => l.startsWith('statSync '));
  const said = `list ${listed.ms} ms, ping ${ping.ms} ms; ${onLoop.length} of ${made.length} stats on the loop; first: ${made[0]}`;
  assert.equal(ping.status, 200);
  assert.equal(onLoop.length, 0, `no stat of the tasks directory on the main thread (${said})`);
  assert.ok(atPing < N, `the ping answered while the scan's stats still ran: ${atPing} of ${N} begun (${said})`);
  assert.equal(made.length, N, `each link stat'ed once (${said})`);
  assert.deepStrictEqual(reads().map((l) => l.split(' :: ')[0]), ['async readdir tasks'], `one read of the directory, off the loop (${said})`);
  const row = rowOf(listed);
  const sync = tasksLib.scanTasks(run.tasks, new Map(), process.pid, Math.floor(Date.now() / 1000));
  assert.equal(sync.agents, N);
  assert.equal(row.bgAgents, sync.agents, 'the synchronous scan\'s count for the same directory');
  assert.equal(row.bgShells, sync.shells.length);
  assert.equal(row.bgStale, undefined, 'a scan back within its bound is not stale');
});

test('a scan the disk holds past the bound is set aside: the list and /v1/status answer, the row keeps its last count marked stale, one scan out', async () => {
  freshen();
  const was = rowOf(await list());
  assert.equal(was.bgAgents, N);
  assert.equal(was.bgStale, undefined);
  fs.writeFileSync(run.log, '');
  const saidBefore = stuckSaid();
  fs.writeFileSync(run.stuck, '');
  let first, second, ping, status;
  try {
    // A held loop answers nothing: give up after 30 s, so a held daemon fails this instead of hanging it.
    first = await Promise.race([list(), wait(30_000).then(() => null)]);
    assert.ok(first, `the list answered while its tasks scan was stuck (${stats().length} stats begun; first: ${stats()[0]})`);
    ping = await api('/v1/ping');
    status = await api('/v1/status');
    second = await list();
  } finally { fs.rmSync(run.stuck, { force: true }); }
  assert.equal(ping.status, 200);
  assert.equal(status.status, 200, '/v1/status answered beside the stuck scan');
  for (const r of [first, second]) {
    const row = rowOf(r);
    assert.equal(row.bgStale, true, 'past the bound the row is marked stale');
    assert.equal(row.bgAgents, N, 'and keeps the last count read');
  }
  assert.equal(reads().length, 1, `one scan out for the session: the second list started none (${reads().join(' | ')})`);
  assert.equal(stuckSaid() - saidBefore, 1, 'the stuck scan is said once');
  // The disk answers: the stuck scan returns, and a later list reads afresh.
  freshen();
  let row;
  for (let i = 0; i < 300; i++) {
    row = rowOf(await list());
    if (row && row.bgStale === undefined) break;
    await wait(100);
  }
  assert.equal(row.bgStale, undefined, 'once the disk answers, a fresh count');
  assert.equal(row.bgAgents, N);
});

test('the restart sweep picks nothing on a count it could not read: restartHold holds while the scan is stuck, and picks once a fresh scan reads no work', async (t) => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tasks-offloop-sweep-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));   // also when the lift throws
  const tasks = path.join(dir, 'tasks');
  fs.mkdirSync(tasks);
  const target = path.join(dir, 'agent-old.jsonl');
  fs.writeFileSync(target, '{}\n');
  const old = new Date(Date.now() - 3_600_000);
  fs.utimesSync(target, old, old);   // an agent that ended an hour ago: no work running
  fs.symlinkSync(target, path.join(tasks, 'old.output'));
  let stuck = true;
  let statsMade = 0;
  const gated = {
    readdirSync: fs.readdirSync, readlinkSync: fs.readlinkSync, statSync: fs.statSync,
    promises: {
      readdir: (...a) => fs.promises.readdir(...a),
      stat: async (p) => { statsMade += 1; while (stuck) await wait(20); return fs.promises.stat(p); },
    },
  };
  const picks = [];
  const logs = [];
  const row = { name: 'tk', panePid: 4242, runtime: { stale: true, gen: 'g1' }, state: 'idle', claudeSessionId: 'c1', attachedClients: 0, createdAt: 1 };
  const { fns } = lift(['cycleSweepTick', 'restartHold', 'backgroundCount', 'backgroundWorkBounded', 'startBackgroundScan', 'backgroundWork'], {
    // The sweep, with one stale session in line.
    CYCLE_ON_DEPLOY: true, runtimeNow: { gen: 'g2' }, sweepBusy: false, cycleBusy: null, sweepNextAt: 0,
    listSessions: async () => [row],
    sweepStats: { since: Date.now(), stale: 0, cycled: 0, backedOff: 0, reasons: '' },
    restartGaveUp: new Map(), restarts: new Map(), restartBackoff: new Map(), sweepTried: new Map(),
    runtimeLib, SWEEP_RETRY_MS: 60_000, EXIT_DIALOG_HOLD_MS: 60_000, SWEEP_EARLY_MAX: 2, SWEEP_LOOK_MAX: 12, CYCLE_GAP_MS: 60_000,
    loadLull: () => true, sweepLullSaid: false, sweepNoneSaid: false, PRESSURE_FILE: '/nowhere',
    holdCounts: (s) => s.map((x) => x.hold).join(', '),
    sweepSummaryMaybe: () => {},
    // The pick: the step that leads to /exit being typed.
    queueRestart: (name, opts) => { picks.push(name); opts.onDone(true); return Promise.resolve(); },
    log: (m) => logs.push(String(m)),
    // The hold: everything but the background count says go.
    HOLD_RECHECK_MS: 3000,
    checkGates: async () => ({ sessionState: { state: 'idle' }, lines: null, paneWhy: null, composerHolds: '', idle: true, noTurnYet: false }),
    typing: { paneBlocks: () => false, jobHold: () => false },
    attachedCount: async () => 0,
    parseBackgroundHint: () => null,
    // The scan: the real lib/tasks, its stats waiting while `stuck`; the bound is 1 s here.
    stateFileLib: { RETRY_AFTER_MS: 1000 },
    fs,
    process: { getuid: () => 0 },
    readSessionState: () => ({ transcript: '/nowhere/t.jsonl', sessionId: 's1' }),
    taskDirFor: () => tasks,
    scanTasks: Object.assign((...a) => tasksLib.scanTasks(...a), {
      offLoop: (d, procs, pid, now, o) => tasksLib.scanTasksOffLoop(d, procs, pid, now, { ...o, fsImpl: gated }),
    }),
    psSnapshot: async () => new Map(),
    knownBackgroundIdsAsync: async () => new Set(),
  }, { constants: ['BG_SCAN_STUCK_MS', 'bgScans'], extra: 'let bgScanSeq = 0;', exports: ['bgScans'] });
  try {
    await fns.cycleSweepTick();
    assert.deepStrictEqual(picks, [], 'nothing picked, so no /exit typed, while the count could not be read');
    assert.equal(statsMade, 1, 'the scan reached its stat');
    assert.ok(logs.some((l) => /none at a safe point now \(background/.test(l)), `held as background work: ${logs.join(' | ')}`);
    assert.equal(logs.filter((l) => l.includes('has not returned')).length, 1, 'the stuck scan is said once');
    await fns.cycleSweepTick();
    assert.deepStrictEqual(picks, [], 'still stuck: still nothing picked');
    assert.equal(statsMade, 1, 'one scan per session at a time: none beside the stuck one');
    stuck = false;
    for (let i = 0; i < 250 && fns.bgScans.has('tk'); i++) await wait(20);
    assert.equal(fns.bgScans.has('tk'), false, 'the stuck scan came back with no work');
    await fns.cycleSweepTick();
    assert.deepStrictEqual(picks, ['tk'], 'read afresh, no work: the sweep picks it');
    assert.equal(statsMade, 2, 'by a scan begun after the hold asked');
  } finally {
    stuck = false;
    fs.rmSync(dir, { recursive: true, force: true });
  }
});

test('scanTasksOffLoop answers as scanTasks for the same directory: agents fresh, old and gone; shells held, finished and foreground', async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'tasks-offloop-same-'));
  const tasks = path.join(dir, 'tasks');
  fs.mkdirSync(tasks);
  const kids = [];
  try {
    const link = (name, target, ageS) => {
      if (target) {
        fs.writeFileSync(target, '{}\n');
        const at = new Date(Date.now() - ageS * 1000);
        fs.utimesSync(target, at, at);
      }
      fs.symlinkSync(target || path.join(dir, 'gone.jsonl'), path.join(tasks, name));
    };
    link('fresh.output', path.join(dir, 'agent-fresh.jsonl'), 5);
    link('old.output', path.join(dir, 'agent-old.jsonl'), 3600);
    link('gone.output', null, 0);
    // A shell's output file, held open by a live child of this process.
    const hold = (id) => {
      const fd = fs.openSync(path.join(tasks, `${id}.output`), 'a');
      const c = spawn('sleep', ['60'], { stdio: ['ignore', fd, 'ignore'] });
      fs.closeSync(fd);
      kids.push(c);
      return c.pid;
    };
    const p1 = hold('b1');
    const p2 = hold('b2');
    const p3 = hold('fg1');
    fs.writeFileSync(path.join(tasks, 'done1.output'), 'finished\n');
    fs.writeFileSync(path.join(tasks, 'notes.txt'), 'not a task\n');
    const procs = new Map([
      [p1, { ppid: process.pid, etimes: 9, args: "/bin/bash -c source /x/shell-snapshots/s.sh && eval 'make build' < /dev/null" }],
      [p2, { ppid: process.pid, etimes: 9, args: 'sleep 60' }],
      [p3, { ppid: process.pid, etimes: 9, args: 'sleep 60' }],
    ]);
    const now = Math.floor(Date.now() / 1000);
    const json = (x) => JSON.parse(JSON.stringify(x));
    for (const ids of [new Set(['b1', 'b2', 'done1']), null]) {
      const sync = tasksLib.scanTasks(tasks, procs, process.pid, now, fs, ids);
      const off = await tasksLib.scanTasksOffLoop(tasks, procs, process.pid, now, { knownBgIds: ids });
      const entries = await fs.promises.readdir(tasks, { withFileTypes: true });
      const given = await tasksLib.scanTasksOffLoop(tasks, procs, process.pid, now, { knownBgIds: ids, entries });
      const which = ids ? 'the transcript\'s ids' : 'no ids';
      assert.deepStrictEqual(json(off), json(sync), `the same answer (${which})`);
      assert.deepStrictEqual(json(given), json(sync), `the same answer from a directory the caller read (${which})`);
      assert.equal(sync.agents, 1, 'only the fresh agent counts');
      assert.equal(sync.shells.length, ids ? 2 : 3, 'the held shells, the foreground one only without ids');
      assert.equal(sync.shells.find((s) => s.id === 'b1').command, 'make build');
    }
    assert.deepStrictEqual(json(await tasksLib.scanTasksOffLoop(path.join(dir, 'none'), procs, process.pid, now)), { shells: [], agents: 0 });
  } finally {
    for (const c of kids) { try { process.kill(c.pid); } catch { /* gone */ } }
    fs.rmSync(dir, { recursive: true, force: true });
  }
});
