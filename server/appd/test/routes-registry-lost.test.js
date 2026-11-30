'use strict';
// A session lost WITH its tmux server is kept for a restore, never ended.
//
// ⚠ THE INCIDENT (2026-11-29). The tmux server was OOM-killed and every
// session died with it. The next server that answered was a NEW one, and to it
// every recorded name was "no such session" — tmux's own words, from a living
// server, after the confirm window: the rule every destructive reconcile write
// waits on. Within a minute the registry had pruned every row (a reboot restore
// would have had nothing to bring back) and the projects reconcile had
// archived two projects for "the lead session is gone". `archived` is
// terminal; the records were rebuilt by hand.
//
// What this file holds, against a real daemon on a private tmux server, in
// order (each test starts where the last one left the server):
//   1. the 11-29 shape: sessions and a project live, `kill-server`, a NEW empty
//      server on the same socket: every row kept and marked lost, the project
//      held with the reason, nothing dropped or archived — and still nothing
//      once the new server has a session of its own;
//   6. a lost name recreated in the new server is live again, marks cleared;
//   3. a new server that reports the old one's start time with another pid is
//      another server;
//   4. a long gap with no server at all changes nothing, and the empty server
//      after it finds the rows lost.
// The same-server half (real ends, old rows, expiry, failures, the swept
// socket) is routes-registry-same-server.test.js.
//
// SAFETY: a PRIVATE tmux socket (`-L`); every session runs an inert `cat` and
// goes with the server in after(). The tmux and the systemctl the DAEMON runs
// are the stand-ins of test/tmux-shim.js; the only pid the systemctl stand-in
// is ever given is 0. A port the kernel just handed out, scratch paths, an
// empty scratch ~/.claude, a stand-in `claude`.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { lyingTmux, REAL_TMUX } = require('./tmux-shim');

const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const TMUX_SOCK = `huginn-lost-${process.pid}`;
const PFX = `lst-${process.pid}`;
// The test knobs: a reconcile every quarter second, written off after 1.5 s.
const RECONCILE_MS = 250;
const WINDOW_MS = 1500;
/** Long enough for anything the daemon does within a few ticks of the window. */
const ACT_MS = 20_000;

const A = `${PFX}-a`;
const B = `${PFX}-b`;
const D = `${PFX}-d`;
const E = `${PFX}-e`;
const OTHER = `${PFX}-other`;
const SLUG = `${PFX}-p`;
const L = `${SLUG}-lead`;
const M = `${SLUG}-docs`;

let tmp, dataDir, token, daemon, base, logFile, shim, projectFile;

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const tmux = (args) => execFileSync(REAL_TMUX, ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const daemonLog = () => { try { return fs.readFileSync(logFile, 'utf8'); } catch { return ''; } };
const count = (re) => (daemonLog().match(new RegExp(re.source, 'g')) || []).length;
const esc = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const regFile = () => path.join(dataDir, 'active-sessions.json');
const registry = () => { try { return JSON.parse(fs.readFileSync(regFile(), 'utf8')).sessions || {}; } catch { return {}; } };
const registryBytes = () => { try { return fs.readFileSync(regFile(), 'utf8'); } catch { return ''; } };
const projectBytes = () => fs.readFileSync(projectFile, 'utf8');
const project = () => JSON.parse(projectBytes());
const newSession = (name) => tmux(['new-session', '-d', '-s', name, '-c', tmp, 'cat >/dev/null']);
const killServer = () => { try { tmux(['kill-server']); } catch { /* none */ } };

/** The private server's identity, as tmux states it. */
function serverNow() {
  const [pid, start] = tmux(['display-message', '-p', '#{pid}\t#{start_time}']).trim().split('\t').map(Number);
  return { pid, start };
}
/** A NEW, EMPTY server on the same socket — what answered on 2026-11-29. */
function emptyServer() {
  // Right after a kill-server the old server can still be exiting, and the client
  // starting the next one then hears "server exited unexpectedly" (seen under a
  // loaded full run). Only that answer is retried, briefly; anything else throws.
  for (let i = 0; ; i++) {
    try { tmux(['start-server', ';', 'set-option', '-g', 'exit-empty', 'off']); break; } catch (e) {
      if (i >= 20 || !/server exited unexpectedly/.test(`${e.stderr || ''}${e.message || ''}`)) throw e;
      Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 100);
    }
  }
  return serverNow();
}
const stampedWith = (r, s) => !!r && r.serverPid === s.pid && r.serverStart === s.start;
const lostWith = (r, s) => !!r && Number.isInteger(r.lostAt) && r.lostAt > 0
  && !!r.lostServer && r.lostServer.pid === s.pid && r.lostServer.start === s.start;
const marks = (names) => Object.fromEntries(names.map((n) => {
  const r = registry()[n] || {};
  return [n, { lostAt: r.lostAt, lostServer: r.lostServer }];
}));
/** Nothing ended anywhere: no registry drop, no member dropped, no project archived. */
function assertNothingEnded() {
  assert.doesNotMatch(daemonLog(), /session registry: dropped|project [^:\n]+: dropped|project [^:\n]+: archived/,
    'something was written off on a server the sessions never lived in');
  const p = project();
  assert.equal(p.status, 'active');
  assert.equal(p.lead.name, L);
  assert.deepEqual(p.members.map((m) => m.name), [M]);
}

async function until(fn, ms, what) {
  const deadline = Date.now() + ms;
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > deadline) {
      throw new Error(`timed out waiting for ${what}\n--- registry ---\n${registryBytes().slice(0, 3000)}`
        + `\n--- daemon log (tail) ---\n${daemonLog().slice(-4000)}`);
    }
    await wait(50);
  }
}

/** A port the kernel just handed out, never a computed one (see routes-tls.test.js). */
function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)); });
  });
}

/** The project record, seeded on disk the way routes-reconcile-confirm.test.js does it. */
function seedProject() {
  const now = Math.floor(Date.now() / 1000);
  const id = crypto.randomUUID();
  const record = {
    id, name: 'Lost with its server', slug: SLUG, kind: 'infra', status: 'active', brief: 'a seeded record', cwd: tmp,
    lead: { role: 'lead', name: L, claudeName: `${SLUG}/lead`, sessionId: null, spawnedAt: now, endedAt: null },
    members: [{
      role: 'docs', name: M, claudeName: `${SLUG}/docs`, sessionId: null, cwd: tmp,
      model: null, effort: null, mode: null, firstPrompt: null, spawnedAt: now, endedAt: null,
    }],
    manifest: {
      tag: 'seeded', rev: 1, receivedAt: now, type: 'cluster', scope: '',
      summary: null, sessions: [], untaggedSeen: false, spawnedRev: 1,
    },
    endedReason: null, endedAt: null, createdAt: now, updatedAt: now, rev: 1,
  };
  projectFile = path.join(dataDir, 'projects', `${id}.json`);
  fs.mkdirSync(path.dirname(projectFile), { recursive: true });
  fs.writeFileSync(projectFile, JSON.stringify(record));
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-lost-'));
  dataDir = path.join(tmp, 'data');
  for (const d of ['state', 'data', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  shim = lyingTmux(path.join(tmp, 'shim'), { sock: TMUX_SOCK });
  shim.set('unit', ['fail']);
  // The server and its sessions are up before the daemon, as on a host that
  // has run for days: the startup restore leaves a living server alone.
  for (const name of [A, B, L, M]) newSession(name);
  seedProject();

  logFile = path.join(tmp, 'daemon.log');
  const fd = fs.openSync(logFile, 'a');
  const port = await freePort();
  base = `http://127.0.0.1:${port}`;
  daemon = spawn(process.execPath, [DAEMON], {
    env: {
      ...process.env,
      ...shim.env,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_TELEGRAM_SCRIPT: '',
      HUGINN_APPD_RECONCILE_MS: String(RECONCILE_MS),
      HUGINN_APPD_ABSENT_CONFIRM_MS: String(WINDOW_MS),
    },
    stdio: ['ignore', fd, fd],
  });
  fs.closeSync(fd);
  for (let i = 0; i < 300; i++) {
    try {
      const r = await fetch(`${base}/v1/ping`, { headers: { authorization: `Bearer ${token}` } });
      if (r.status === 200) break;
      if (r.status === 401) throw new Error(`port ${port} is held by another huginn-appd`);
    } catch (e) { if (/held by another/.test(e.message)) throw e; }
    await wait(100);
  }
});

after(async () => {
  // Waited for: its reconcile writes the registry every quarter second, and a
  // write landing mid-rmSync leaves the scratch dir behind.
  if (daemon && daemon.exitCode === null) {
    const gone = new Promise((r) => { daemon.on('exit', r); setTimeout(r, 5000); });
    daemon.kill('SIGTERM');
    await gone;
  }
  killServer();
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

let firstMarks = null;   // the marks test 1 made, which no later test may move

test('ATTACK 1 + 10: the server dies and a NEW EMPTY one answers: every row kept, marked lost; the project held', async () => {
  const X = serverNow();
  const names = [A, B, L, M];
  await until(() => names.every((n) => registry()[n]), ACT_MS, 'every live session to be recorded');
  await wait(3 * RECONCILE_MS);   // and a pass or two more, each of which notes the server they are in

  killServer();
  const Y = emptyServer();
  assert.notEqual(Y.pid, X.pid, 'a new server');
  await wait(WINDOW_MS + 8 * RECONCILE_MS);
  assertNothingEnded();

  // The 11-29 server was not empty for long: something started a session in
  // it, and from then on has-session said "can't find session" for every name
  // — the answer that ended them all.
  newSession(OTHER);
  await wait(WINDOW_MS + 8 * RECONCILE_MS);
  assertNothingEnded();

  await until(() => names.every((n) => lostWith(registry()[n], X)), ACT_MS, 'every row to be marked lost with its server');
  assert.ok(stampedWith(registry()[OTHER], Y), 'the new server\'s own session is recorded in it');
  for (const n of names) {
    assert.equal(count(new RegExp(`session registry: ${esc(n)} was in the tmux server that stopped `
      + `\\(pid ${X.pid}, started \\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\) — kept for restore`)), 1, `said once for ${n}`);
  }
  // ATTACK 10: the projects reconcile probed both, read the reason, and held.
  const held = (who) => new RegExp(`project ${esc(SLUG)}: ${esc(who)} has been missing for [0-9]+ s, but tmux would not `
    + 'confirm it is gone \\(it was in a tmux server that is gone \\(last seen [0-9: -]+\\) — kept for restore\\) — holding');
  await until(() => count(held(`the lead (${L})`)) && count(held(`docs (${M})`)), ACT_MS, 'the project to hold both');
  await wait(4 * RECONCILE_MS);
  assertNothingEnded();
  assert.equal(count(held(`the lead (${L})`)), 1, 'held, and said once');
  assert.equal(count(held(`docs (${M})`)), 1);
  firstMarks = marks(names);
});

test('ATTACK 6: a lost name recreated in the new server is live again: marks cleared, one row, the new server', async () => {
  const Y = serverNow();
  newSession(A);
  const r = await until(() => {
    const row = registry()[A];
    return row && !('lostAt' in row) && !('lostServer' in row) && stampedWith(row, Y) && row;
  }, ACT_MS, 'A to be live again');
  assert.equal(r.name, A);
  assert.equal(Object.values(registry()).filter((x) => x && x.name === A).length, 1, 'one row');
  assert.equal(count(new RegExp(`session registry: ${esc(A)} is in the session list again — no longer marked lost`)), 1);
  assert.deepEqual(marks([B, L, M]), { [B]: firstMarks[B], [L]: firstMarks[L], [M]: firstMarks[M] }, 'the others untouched');
  assertNothingEnded();
});

test('ATTACK 3: a new server reporting the old one\'s start time, with another pid, is another server: lost, not ended', async () => {
  const Y = serverNow();
  // Every server the daemon asks now reports Y's start time: the next one
  // differs from Y in its pid alone.
  shim.set('start-time', [String(Y.start)]);
  try {
    newSession(D);
    await until(() => [A, D, OTHER].every((n) => stampedWith(registry()[n], Y)), ACT_MS, 'A, D and the other recorded in Y');
    killServer();
    const Z = emptyServer();
    assert.notEqual(Z.pid, Y.pid);
    await until(() => [A, D, OTHER].every((n) => lostWith(registry()[n], Y)), ACT_MS,
      'A, D and the other to be lost with Y, though the new server claims the same start time');
  } finally {
    shim.clear('start-time');
  }
  assertNothingEnded();
  assert.deepEqual(marks([B, L, M]), { [B]: firstMarks[B], [L]: firstMarks[L], [M]: firstMarks[M] },
    'a row lost once keeps its first mark');
});

test('ATTACK 4: a long gap with NO server, then an empty one: nothing changes in the gap; lost, not ended, after', async () => {
  const Z = serverNow();
  newSession(E);
  await until(() => stampedWith(registry()[E], Z), ACT_MS, 'E recorded in Z');
  const before4 = marks([A, B, D, L, M, OTHER]);
  killServer();
  // systemd says the unit has no main process: the session list reads as an
  // OBSERVED empty host, the hardest case — the projects reconcile then sees
  // every member missing, and only the probe stands between it and a write.
  shim.set('unit', ['0']);
  try {
    await wait(3 * RECONCILE_MS);   // a pass that listed before the kill has written by now
    const reg0 = registryBytes();
    const proj0 = projectBytes();
    await wait(WINDOW_MS + 8 * RECONCILE_MS);
    assert.equal(registryBytes(), reg0, 'the registry was rewritten while no server answered');
    assert.equal(projectBytes(), proj0, 'the project was rewritten while no server answered');
  } finally {
    shim.set('unit', ['fail']);
  }
  const W = emptyServer();
  assert.notEqual(W.pid, Z.pid);
  await until(() => lostWith(registry()[E], Z), ACT_MS, 'E to be lost with Z');
  assert.deepEqual(marks([A, B, D, L, M, OTHER]), before4, 'the rows lost before keep their marks');
  assertNothingEnded();
});
