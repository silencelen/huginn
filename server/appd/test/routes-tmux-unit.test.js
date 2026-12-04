'use strict';
// The tmux server's systemd unit, end to end (2026-11-29): a held name is
// skipped, a start that fails on a systemd host is a refusal and never a server
// inside the daemon, and the unit a running server is in is read off its cgroup
// and remembered, so the swept-socket recovery reaches it.
//
// That night, after an OOM kill, processes stuck in D state kept
// huginn-tmux.service loaded with no main process for ~45 minutes. A session
// started from the app ran `systemd-run --unit=huginn-tmux`, which failed
// ("already loaded or has a fragment file"), and the daemon started the server
// inside itself — its cgroup, its read-only mount namespace. The server then
// started by hand as huginn-tmux-2.service was invisible to every unit-aware
// path: each asked about huginn-tmux.service by name.
//
// SAFETY: a PRIVATE tmux socket (`-L`); every session runs an inert `cat` and
// goes with the server, which only this file starts and kills. The tmux, the
// systemctl and the systemd-run the DAEMON runs are the stand-ins of
// test/tmux-shim.js (systemd-run refuses any command without `-L`); the /proc
// the daemon reads cgroups from is a scratch directory; the only pid ever
// written into a stand-in unit is this file's own private server's. Ports the
// kernel just handed out, scratch paths, an empty ~/.claude.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const { lyingTmux, unitStubs, REAL_TMUX } = require('./tmux-shim');
// A request that never completed on a loaded host ("fetch failed") is retried a few times,
// as every other route suite does; an HTTP answer of any status is never retried.
require('./retry-fetch');

const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const SOCK = `huginn-tunit-${process.pid}`;
const PFX = `tun-${process.pid}`;

let tmp, dataDir, stateDir, procDir, token, shim, units, recorderDir;
let daemon = null;

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const tmux = (args) => execFileSync(REAL_TMUX, ['-L', SOCK, ...args], { encoding: 'utf8' });
/** Every server pid this file has seen, so none outlives it even when a daemon strands one without a socket. */
const seenServers = new Set();
function serverPid() {
  let pid = null;
  try { pid = Number(tmux(['display-message', '-p', '#{pid}']).trim()) || null; } catch { /* none */ }
  if (pid) seenServers.add(pid);
  return pid;
}
function sessionPid(name) { return Number(tmux(['display-message', '-p', '-t', `=${name}:`, '#{pid}']).trim()); }
function socketPath() { return tmux(['display-message', '-p', '#{socket_path}']).trim(); }
function killServer() { try { tmux(['kill-server']); } catch { /* none */ } }
/** What the daemon will read as /proc/<pid>/cgroup. */
function cgroupOf(pid, text) {
  fs.mkdirSync(path.join(procDir, String(pid)), { recursive: true });
  fs.writeFileSync(path.join(procDir, String(pid), 'cgroup'), text);
}

/** A port the kernel just handed out, never a computed one (see routes-tls.test.js). */
function freePort() {
  return new Promise((resolve, reject) => {
    const srv = net.createServer();
    srv.on('error', reject);
    srv.listen(0, '127.0.0.1', () => { const { port } = srv.address(); srv.close(() => resolve(port)); });
  });
}

/**
 * A daemon on the scratch dirs. `systemd: true` (the default) gives it the
 * stand-in systemctl and systemd-run: a systemd host as far as it can tell.
 */
async function boot({ systemd = true } = {}) {
  const logFile = path.join(tmp, `daemon-${Date.now()}-${Math.random().toString(36).slice(2)}.log`);
  const fd = fs.openSync(logFile, 'a');
  const port = await freePort();
  const env = {
    ...process.env,
    ...shim.env,
    HOME: path.join(tmp, 'home'),
    HUGINN_APPD_PORT: String(port),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_DATA: dataDir,
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: stateDir,
    HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_TMUX_SOCKET: SOCK,
    HUGINN_APPD_TELEGRAM_SCRIPT: '',
    HUGINN_APPD_CGROUP_PROC: procDir,
  };
  if (systemd) Object.assign(env, units.env);
  else {
    // Today's private-socket daemon: no stand-in named at all. A `systemctl`
    // or `systemd-run` it ran anyway would be these recorders, first on PATH.
    delete env.HUGINN_APPD_SYSTEMCTL;
    delete env.HUGINN_APPD_SYSTEMD_RUN;
    env.PATH = `${recorderDir}:${env.PATH}`;
  }
  const child = spawn(process.execPath, [DAEMON], { env, stdio: ['ignore', fd, fd] });
  fs.closeSync(fd);
  const base = `http://127.0.0.1:${port}`;
  const d = {
    child,
    log: () => { try { return fs.readFileSync(logFile, 'utf8'); } catch { return ''; } },
    async api(pathname, init = {}) {
      const res = await fetch(`${base}${pathname}`, {
        ...init,
        headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
      });
      let body = null;
      try { body = await res.json(); } catch { /* no body */ }
      return { status: res.status, body };
    },
    async stop() {
      if (child.exitCode !== null) return;
      const gone = new Promise((r) => { child.on('exit', r); setTimeout(r, 5000); });
      child.kill('SIGTERM');
      await gone;
    },
  };
  for (let i = 0; i < 300; i++) {
    try {
      const r = await fetch(`${base}/v1/ping`, { headers: { authorization: `Bearer ${token}` } });
      if (r.status === 200) return d;
      if (r.status === 401) throw new Error(`port ${port} is held by another huginn-appd`);
    } catch (e) { if (/held by another/.test(e.message)) throw e; }
    if (child.exitCode !== null) break;
    await wait(100);
  }
  await d.stop();
  throw new Error(`the daemon never answered:\n${d.log()}`);
}

async function create(d, suffix) {
  return d.api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name: `${PFX}-${suffix}`, cwd: tmp }) });
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-tmux-unit-'));
  dataDir = path.join(tmp, 'data');
  stateDir = path.join(tmp, 'state');
  procDir = path.join(tmp, 'proc');
  recorderDir = path.join(tmp, 'recorders');
  for (const d of [dataDir, stateDir, procDir, recorderDir, path.join(tmp, 'claude'), path.join(tmp, 'home')]) fs.mkdirSync(d);
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  shim = lyingTmux(path.join(tmp, 'shim'), { sock: SOCK });
  units = unitStubs(path.join(tmp, 'shim'));
  for (const tool of ['systemctl', 'systemd-run']) {
    fs.writeFileSync(path.join(recorderDir, tool),
      `#!/bin/sh\nprintf '%s\\n' "$*" >> '${path.join(recorderDir, `${tool}.calls`)}'\nexit 1\n`, { mode: 0o755 });
  }
  // The daemon's own cgroup, as the scratch /proc reports it.
  cgroupOf('self', '0::/system.slice/huginn-appd.service\n');
  daemon = await boot();
});

after(async () => {
  shim.clear('list-noserver');
  if (daemon) await daemon.stop();
  killServer();
  // A server left without its socket (a daemon that started a second one) is
  // this file's own: stopped by pid, once /proc says it is still a tmux.
  for (const pid of seenServers) {
    let comm = '';
    try { comm = fs.readFileSync(`/proc/${pid}/comm`, 'utf8'); } catch { continue; }
    if (/^tmux/.test(comm)) { try { process.kill(pid, 'SIGTERM'); } catch { /* gone */ } }
  }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('attack 1: huginn-tmux.service held (loaded, inactive, no main process) — the server starts as huginn-tmux-2, never inside the daemon', async () => {
  killServer();
  units.reset();
  units.unit('huginn-tmux.service', 'loaded', 'inactive', 0);
  units.clearCalls();
  const r = await create(daemon, 'a1');
  assert.equal(r.status, 201, `${JSON.stringify(r.body)}\n${daemon.log()}`);
  const runs = units.runCalls();
  assert.equal(runs.length, 1, runs.join('\n'));
  assert.match(runs[0], /(^| )--unit=huginn-tmux-2( |$)/, 'the first free name');
  assert.equal(runs.some((c) => / ?--unit=huginn-tmux( |$)/.test(c)), false, 'the held name is not tried');
  // The session is on the server the stand-in systemd started, not one
  // `new-session` started inside the daemon.
  const started = units.state('huginn-tmux-2.service');
  assert.match(started || '', /^loaded active [1-9]\d*$/, started);
  assert.equal(sessionPid(`${PFX}-a1`), Number(started.split(' ')[2]));
  assert.doesNotMatch(daemon.log(), /inside this daemon/);
  const st = (await daemon.api('/v1/status')).body.tmux;
  assert.equal(st.unit, 'huginn-tmux-2.service', JSON.stringify(st));
  assert.equal(st.error, null);
});

test('attack 2: huginn-tmux and huginn-tmux-2 both held — huginn-tmux-3', async () => {
  killServer();
  units.reset();
  units.unit('huginn-tmux.service', 'loaded', 'inactive', 0);
  units.unit('huginn-tmux-2.service', 'loaded', 'failed', 0);
  units.clearCalls();
  const r = await create(daemon, 'a2');
  assert.equal(r.status, 201, `${JSON.stringify(r.body)}\n${daemon.log()}`);
  const runs = units.runCalls();
  assert.equal(runs.length, 1, runs.join('\n'));
  assert.match(runs[0], /(^| )--unit=huginn-tmux-3( |$)/);
  assert.equal((await daemon.api('/v1/status')).body.tmux.unit, 'huginn-tmux-3.service');
});

test('attack 3: systemd-run failing for another reason is a refusal — 503 naming it, no new-session, /v1/status says why', async () => {
  killServer();
  units.reset();
  units.failRun('Failed to connect to bus: No such file or directory\n');
  units.clearCalls();
  const r = await create(daemon, 'a3');
  assert.equal(r.status, 503, `${JSON.stringify(r.body)}\n${daemon.log()}`);
  assert.match(r.body.error, /Failed to connect to bus: No such file or directory/);
  assert.equal(units.runCalls().length, 1);
  assert.equal(serverPid(), null, '`tmux new-session` ran: it starts a server wherever none answers — inside the daemon');
  assert.match(daemon.log(), /tmux: could not start the server as huginn-tmux\.service \(Failed to connect to bus: No such file or directory\) — not starting it inside this daemon/);
  assert.doesNotMatch(daemon.log(), /it will run inside this daemon/);
  const st = (await daemon.api('/v1/status')).body.tmux;
  assert.match(st.error || '', /Failed to connect to bus/, JSON.stringify(st));

  // The control: once systemd-run works, the same create goes through and the reason clears.
  units.runWorks();
  const again = await create(daemon, 'a3');
  assert.equal(again.status, 201, `${JSON.stringify(again.body)}\n${daemon.log()}`);
  assert.equal((await daemon.api('/v1/status')).body.tmux.error, null);
});

test('attack 4: a server whose cgroup says huginn-tmux-2.service — that is the unit systemd is asked about', async () => {
  const pid = serverPid();
  assert.ok(pid, 'the server attack 3 started is up');
  units.reset();
  units.unit('huginn-tmux-2.service', 'loaded', 'active', pid);
  cgroupOf(pid, '0::/system.slice/huginn-tmux-2.service\n');
  // A create reads the server's unit off its cgroup on the way in.
  const r = await create(daemon, 'a4');
  assert.equal(r.status, 201, `${JSON.stringify(r.body)}\n${daemon.log()}`);
  const st = (await daemon.api('/v1/status')).body.tmux;
  assert.equal(st.unit, 'huginn-tmux-2.service', daemon.log());
  assert.equal(st.inDaemon, false, 'its own unit, not the daemon\'s cgroup');

  units.clearCalls();
  shim.set('list-noserver');
  try {
    const list = await daemon.api('/v1/sessions');
    assert.equal(list.status, 503, JSON.stringify(list.body));
  } finally {
    shim.clear('list-noserver');
  }
  const asked = units.systemctlCalls();
  assert.ok(asked.includes('show huginn-tmux-2.service -p MainPID --value'), asked.join('\n'));
  assert.equal(asked.some((c) => /huginn-tmux\.service/.test(c)), false, `the hard-coded name was asked:\n${asked.join('\n')}`);
});

test('attack 5: socket gone, server alive in huginn-tmux-2 — the SIGUSR1 goes to its main pid and the create lands on that server', async () => {
  const pid = serverPid();
  const sock = socketPath();
  units.clearCalls();
  // huginn-tmux.service has no main process: a daemon that asked IT would call
  // the host empty and start a second server beside this one.
  fs.unlinkSync(sock);
  try {
    const first = await create(daemon, 'a5');
    assert.equal(first.status, 503, `${JSON.stringify(first.body)}\n${daemon.log()}`);
    // The daemon signals at most once per 5 s, and attack 4 may just have:
    // ask again until the server has answered.
    let again = first;
    for (let i = 0; i < 40 && again.status !== 201; i++) {
      await wait(300);
      again = await create(daemon, 'a5');
    }
    assert.ok(fs.existsSync(sock), `the server in huginn-tmux-2 was not asked to recreate its socket:\n${daemon.log()}`);
    assert.equal(again.status, 201, JSON.stringify(again.body));
    assert.equal(sessionPid(`${PFX}-a5`), pid, 'the session is on the server that was there all along');
  } finally {
    if (!fs.existsSync(sock)) { try { process.kill(pid, 'SIGUSR1'); } catch { /* gone */ } await wait(500); }
  }
  assert.deepEqual(units.runCalls(), [], 'no second server was started');
  assert.ok(units.systemctlCalls().includes('show huginn-tmux-2.service -p MainPID --value'));
  assert.match(daemon.log(), new RegExp(`huginn-tmux-2\\.service \\(pid ${pid}\\) is alive`));
});

test('attack 6: a daemon restarted while the socket is gone uses the remembered unit — huginn-tmux-3', async () => {
  await daemon.stop();
  daemon = null;
  const pid = serverPid();
  assert.ok(pid);
  units.reset();
  units.unit('huginn-tmux-3.service', 'loaded', 'active', pid);
  cgroupOf(pid, '0::/system.slice/huginn-tmux-3.service\n');
  // One daemon learns it while the socket is there…
  const first = await boot();
  try {
    assert.equal((await first.api('/v1/status')).body.tmux.unit, 'huginn-tmux-3.service', first.log());
  } finally { await first.stop(); }

  // …and the next starts with the socket gone, its memory empty, the file its only source.
  const sock = socketPath();
  units.clearCalls();
  fs.unlinkSync(sock);
  let second = null;
  try {
    second = await boot();
    for (let i = 0; i < 50 && !fs.existsSync(sock); i++) await wait(100);
    assert.ok(fs.existsSync(sock), `the remembered unit's server was not asked to recreate its socket:\n${second.log()}`);
    const asked = units.systemctlCalls();
    assert.ok(asked.includes('show huginn-tmux-3.service -p MainPID --value'), asked.join('\n'));
    assert.equal(asked.some((c) => /show huginn-tmux\.service/.test(c)), false, asked.join('\n'));
    assert.match(second.log(), new RegExp(`huginn-tmux-3\\.service \\(pid ${pid}\\) is alive`));
    assert.deepEqual(units.runCalls(), [], 'no second server');
  } finally {
    if (!fs.existsSync(sock)) { try { process.kill(pid, 'SIGUSR1'); } catch { /* gone */ } await wait(500); }
    if (second) await second.stop();
  }
});

test('attack 7: hostile unit names — a cgroup naming --foo.service, a remembered ../x.service — never reach an argv', async () => {
  const pid = serverPid();
  assert.ok(pid);
  units.reset();
  units.unit('huginn-tmux.service', 'loaded', 'active', pid);
  cgroupOf(pid, '0::/system.slice/--foo.service\n');
  const file = path.join(dataDir, 'tmux-unit.json');
  fs.writeFileSync(file, JSON.stringify({ unit: '../x.service', pid }));
  units.clearCalls();
  const d = await boot();
  try {
    assert.equal((await d.api('/v1/status')).body.tmux.unit, null, d.log());
    shim.set('list-noserver');
    try { await d.api('/v1/sessions'); } finally { shim.clear('list-noserver'); }
    const asked = units.systemctlCalls();
    assert.equal(asked.some((c) => c.includes('foo') || c.includes('../') || /(^| )x\.service/.test(c)), false,
      `a hostile name reached systemctl:\n${asked.join('\n')}`);
    assert.ok(asked.includes('show huginn-tmux.service -p MainPID --value'), `not the default either:\n${asked.join('\n')}`);
  } finally { await d.stop(); }

  // Spaces and a newline, the same way: the default is what is asked.
  for (const text of ['0::/system.slice/evil name.service\n', '0::/system.slice/evil\nname.service\n']) {
    cgroupOf(pid, text);
    fs.rmSync(file, { force: true });
    units.clearCalls();
    const h = await boot();
    try {
      shim.set('list-noserver');
      try { await h.api('/v1/sessions'); } finally { shim.clear('list-noserver'); }
      const asked = units.systemctlCalls();
      assert.equal(asked.some((c) => /evil|name\.service/.test(c)), false, `${JSON.stringify(text)} reached systemctl:\n${asked.join('\n')}`);
      assert.ok(asked.includes('show huginn-tmux.service -p MainPID --value'), asked.join('\n'));
    } finally { await h.stop(); }
  }
});

test('attack 8: a private test socket with no stand-ins named — a plain private server, and neither systemctl nor systemd-run runs', async () => {
  killServer();
  fs.rmSync(path.join(dataDir, 'tmux-unit.json'), { force: true });
  const d = await boot({ systemd: false });
  try {
    const r = await create(d, 'a8');
    assert.equal(r.status, 201, `${JSON.stringify(r.body)}\n${d.log()}`);
    assert.ok(serverPid(), 'the plain private server');
    const st = (await d.api('/v1/status')).body.tmux;
    assert.equal(st.unit, null, JSON.stringify(st));
    assert.equal(st.error, null);
    // The plain server shares the daemon's cgroup, and the next look says so — once, in the journal too.
    cgroupOf(serverPid(), '0::/system.slice/huginn-appd.service\n');
    assert.equal((await create(d, 'a8b')).status, 201);
    assert.equal((await d.api('/v1/status')).body.tmux.inDaemon, true, d.log());
    assert.match(d.log(), /tmux: the server shares this daemon's cgroup \(huginn-appd\.service\)/);
  } finally { await d.stop(); }
  for (const tool of ['systemctl', 'systemd-run']) {
    assert.equal(fs.existsSync(path.join(recorderDir, `${tool}.calls`)), false, `${tool} was run by a private-socket daemon`);
  }
});
