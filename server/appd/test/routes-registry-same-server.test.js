'use strict';
// The other half of "lost with its server" (routes-registry-lost.test.js):
// everything that must stay exactly as it was while the server the sessions
// live in keeps running.
//
//   5. a row an older daemon wrote (no server recorded) is pruned as today, and
//      a malformed one does not throw;
//   7. a row lost more than 7 days ago is pruned with its own line; a 6-day one
//      is kept;
//   8. a listing that fails, or hangs past its timeout, changes nothing at all —
//      not even with a session really ending meanwhile;
//   2. a real end in the SAME server: the row pruned and the member dropped as
//      today, and the project archived when its lead ends;
//   9. the swept socket (server alive, socket recreated by SIGUSR1: same pid and
//      start time): nothing is marked lost, and a real end is still an end.
//
// SAFETY: a PRIVATE tmux socket (`-L`); every session runs an inert `cat` and
// goes with the server in after(). The tmux and the systemctl the DAEMON runs
// are the stand-ins of test/tmux-shim.js; the only pid the systemctl stand-in is
// ever given is this file's own private tmux server's. A port the kernel just
// handed out, scratch paths, an empty scratch ~/.claude, a stand-in `claude`.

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
const TMUX_SOCK = `huginn-lostsame-${process.pid}`;
const PFX = `lss-${process.pid}`;
const RECONCILE_MS = 250;
const WINDOW_MS = 4000;
const ACT_MS = 20_000;
const DAY = 24 * 60 * 60;

const KEEP = `${PFX}-keep`;
const A = `${PFX}-a`;
const B = `${PFX}-b`;
const C = `${PFX}-c`;
const SLUG = `${PFX}-p`;
const L = `${SLUG}-lead`;
const M = `${SLUG}-docs`;
// Seeded rows, none of them live.
const OLD = `${PFX}-old`;          // an older daemon's row: no server recorded
const WEIRD = `${PFX}-weird`;      // a row nobody wrote cleanly
const OLD_LIVE = `${PFX}-oldlive`; // an older daemon's row of a session that IS live
const LOST8 = `${PFX}-lost8`;
const LOST6 = `${PFX}-lost6`;

let tmp, dataDir, token, daemon, base, logFile, shim, projectFile, X;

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
const killSession = (name) => tmux(['kill-session', '-t', `=${name}`]);
const stampedWith = (r, s) => !!r && r.serverPid === s.pid && r.serverStart === s.start;
/** No row marked lost but the one seeded that way, and no line saying one was. */
function assertNoneMarkedLost() {
  const lost = Object.values(registry()).filter((r) => r && 'lostAt' in r).map((r) => r.name);
  assert.deepEqual(lost.filter((n) => n !== LOST6), [], 'a session that ended in a living server was marked lost');
  assert.doesNotMatch(daemonLog(), /was in the tmux server that stopped/);
}

function serverNow() {
  const [pid, start] = tmux(['display-message', '-p', '#{pid}\t#{start_time}']).trim().split('\t').map(Number);
  return { pid, start };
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

function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)); });
  });
}

function seedProject() {
  const now = Math.floor(Date.now() / 1000);
  const id = crypto.randomUUID();
  const record = {
    id, name: 'Same server', slug: SLUG, kind: 'infra', status: 'active', brief: 'a seeded record', cwd: tmp,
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

/** The registry as an older daemon and a past loss left it, before this daemon starts. */
function seedRegistry() {
  const now = Math.floor(Date.now() / 1000);
  const base = (name) => ({ name, createdAt: now - 3 * DAY, claudeSessionId: null, cwd: tmp, restoredAt: null, updatedAt: now - 9 * DAY });
  const sessions = {
    [OLD]: base(OLD),
    [OLD_LIVE]: base(OLD_LIVE),
    [WEIRD]: { ...base(WEIRD), serverPid: 'abc', serverStart: -1, lostAt: 'soon', lostServer: 'x' },
    [LOST8]: { ...base(LOST8), serverPid: 1, serverStart: now - 20 * DAY, lostAt: now - 8 * DAY, lostServer: { pid: 1, start: now - 20 * DAY } },
    [LOST6]: { ...base(LOST6), serverPid: 1, serverStart: now - 20 * DAY, lostAt: now - 6 * DAY, lostServer: { pid: 1, start: now - 20 * DAY } },
  };
  fs.writeFileSync(regFile(), JSON.stringify({ version: 1, sessions }, null, 2));
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-lostsame-'));
  dataDir = path.join(tmp, 'data');
  for (const d of ['state', 'data', 'claude', 'home']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  shim = lyingTmux(path.join(tmp, 'shim'), { sock: TMUX_SOCK });
  shim.set('unit', ['fail']);
  for (const name of [KEEP, A, B, C, L, M, OLD_LIVE]) newSession(name);
  X = serverNow();
  seedProject();
  seedRegistry();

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
  if (daemon && daemon.exitCode === null) {
    const gone = new Promise((r) => { daemon.on('exit', r); setTimeout(r, 5000); });
    daemon.kill('SIGTERM');
    await gone;
  }
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('ATTACK 5 + 7: older rows are pruned as today; a row lost 8 days ago goes with its own line, a 6-day one stays', async () => {
  await until(() => !registry()[OLD] && !registry()[WEIRD], ACT_MS, 'the older daemon\'s rows of ended sessions to be pruned');
  assert.match(daemonLog(), new RegExp(`session registry: dropped [0-9]+ ended session\\(s\\): [^\\n]*${esc(OLD)}`));
  assert.match(daemonLog(), new RegExp(`session registry: dropped [0-9]+ ended session\\(s\\): [^\\n]*${esc(WEIRD)}`));
  assert.doesNotMatch(daemonLog(), /TypeError|ReferenceError|reconcile failed/, 'and nothing threw');

  await until(() => !registry()[LOST8], ACT_MS, 'the row lost 8 days ago to be pruned');
  assert.equal(count(new RegExp(`session registry: ${esc(LOST8)} was lost with its tmux server on \\d{4}-\\d\\d-\\d\\d `
    + '\\d\\d:\\d\\d:\\d\\d and never came back \\(kept 7 days\\) — dropped')), 1);
  assert.doesNotMatch(daemonLog(), new RegExp(`dropped [0-9]+ ended session\\(s\\): [^\\n]*${esc(LOST8)}`),
    'a lost row is not an ended one');
  await wait(WINDOW_MS + 8 * RECONCILE_MS);
  const six = registry()[LOST6];
  assert.ok(six, 'the row lost 6 days ago was pruned');
  assert.equal(six.lostAt > 0 && six.lostServer.pid, 1, 'and it keeps its marks');
  await until(() => stampedWith(registry()[OLD_LIVE], X), ACT_MS, 'the older row of a live session to be stamped');
  assertNoneMarkedLost();
});

test('ATTACK 8: a listing that fails or hangs changes NOTHING — not even with a session really ending meanwhile', async () => {
  await until(() => [KEEP, A, B, C, L, M].every((n) => registry()[n]), ACT_MS, 'every live session recorded');
  const proj0 = projectBytes();
  // Every good pass rewrites the registry (updatedAt), so the snapshot is
  // taken after the lie is on and a pass that listed before it has written.
  shim.set('list-noserver');
  try {
    // On a busy machine such a pass writes seconds later: the snapshot is one that stood for four looks in a row.
    let reg0 = registryBytes();
    for (let same = 0, by = Date.now() + ACT_MS; same < 4 && Date.now() < by;) {
      await wait(3 * RECONCILE_MS);
      const now = registryBytes();
      same = now === reg0 ? same + 1 : 0;
      reg0 = now;
    }
    killSession(C);
    await wait(WINDOW_MS + 8 * RECONCILE_MS);
    assert.equal(registryBytes(), reg0, 'the registry was rewritten on listings that failed');
    assert.equal(projectBytes(), proj0);
  } finally {
    shim.clear('list-noserver');
  }
  // ...and one that hangs until the daemon's own timeout kills it.
  const hung = path.join(tmp, 'shim', 'ctl', 'list-hung');
  shim.set('list-hang');
  try {
    await until(() => fs.existsSync(hung), ACT_MS, 'a listing to hang');
    await wait(3 * RECONCILE_MS);
    const reg1 = registryBytes();
    await wait(10_500);   // run()'s 10 s timeout, and a little
    assert.equal(registryBytes(), reg1, 'the registry was rewritten on a listing that timed out');
    assert.equal(projectBytes(), proj0);
  } finally {
    shim.clear('list-hang');
  }
  // tmux answers again: C ended in this very server, and goes as it always did.
  await until(() => !registry()[C], 60_000, 'C to be pruned once tmux answers');
  assert.match(daemonLog(), new RegExp(`session registry: dropped [0-9]+ ended session\\(s\\): [^\\n]*${esc(C)}`));
  assertNoneMarkedLost();
});

test('ATTACK 2: a real end in the SAME server: pruned and dropped as today; the lead\'s end archives', async () => {
  killSession(B);
  killSession(M);
  const p = await until(() => {
    const r = project();
    return !r.members.some((m) => m.role === 'docs') && !registry()[B] && !registry()[M] && r;
  }, ACT_MS, 'B pruned, and docs dropped');
  assert.equal(p.status, 'active');
  assert.match(daemonLog(), new RegExp(`session registry: dropped [0-9]+ ended session\\(s\\): [^\\n]*${esc(B)}`));
  assert.match(daemonLog(), new RegExp(`project ${esc(SLUG)}: dropped docs \\(session gone: missing from the session list `
    + `for at least ${+(WINDOW_MS / 1000).toFixed(1)} s, and tmux has no such session\\)`));

  killSession(L);
  const archived = await until(() => { const r = project(); return r.status === 'archived' && r; }, ACT_MS, 'the project to be archived');
  assert.equal(archived.endedReason, 'the lead session is gone');
  await until(() => !registry()[L], ACT_MS, 'the lead\'s row to be pruned');
  assertNoneMarkedLost();
});

test('ATTACK 9: the swept socket (same pid, same start time after SIGUSR1): nothing marked lost; an end is still an end', async () => {
  const sockPath = tmux(['display-message', '-p', '#{socket_path}']).trim();
  assert.ok(X.pid > 0 && fs.existsSync(sockPath), `${X.pid} ${sockPath}`);
  // A real end, and then the socket swept before the daemon could see it.
  killSession(A);
  // ⚠ This file's own private server, and nothing else, is ever named here.
  shim.set('unit', [String(X.pid)]);
  fs.unlinkSync(sockPath);
  try {
    await until(() => fs.existsSync(sockPath), ACT_MS, 'the daemon to have the socket recreated');
    // The daemon signals first and writes its line after that: the socket may be there before the line.
    await until(() => /asked it to recreate the socket/.test(daemonLog()), ACT_MS, 'the daemon to say what it did');
    assert.match(daemonLog(), /asked it to recreate the socket \(SIGUSR1\)/);
    assert.deepEqual(serverNow(), X, 'the same server: same pid, same start time');
    await until(() => !registry()[A], ACT_MS, 'A, which ended in this server, to be pruned');
    assert.match(daemonLog(), new RegExp(`session registry: dropped [0-9]+ ended session\\(s\\): [^\\n]*${esc(A)}`));
    assert.ok(stampedWith(registry()[KEEP], X), 'the living session is still recorded in the same server');
    assertNoneMarkedLost();
  } finally {
    shim.set('unit', ['fail']);
    if (!fs.existsSync(sockPath)) {
      try { process.kill(X.pid, 'SIGUSR1'); } catch { /* gone */ }
      await wait(500);
    }
  }
});

test('the LAST session in the same server ends: confirmed gone ("no current target" from that server) and pruned, not held', async () => {
  // The daemon's own server runs with exit-empty off (ensureTmuxServer), so it
  // outlives its last session; this file's private one must too, or it would
  // exit with that session and there would be no server left to ask.
  tmux(['set-option', '-g', 'exit-empty', 'off']);
  newSession('last-one');
  await until(() => stampedWith(registry()['last-one'], X), ACT_MS, 'last-one recorded in this server');
  const names = tmux(['list-sessions', '-F', '#{session_name}']).trim().split('\n').filter(Boolean);
  for (const n of names) killSession(n);
  assert.strictEqual(tmux(['list-sessions', '-F', '#{session_name}']).trim(), '', 'the server is empty');
  assert.deepEqual(serverNow(), X, 'and it is still the same server');
  await until(() => names.every((n) => !registry()[n]), ACT_MS, 'every ended row pruned');
  assertNoneMarkedLost();
});
