'use strict';
// Checks of the wait in tmux-cleanup.js: once the watchdog is done, the tmux
// server of the file that ended is gone, whichever way the file ended. Here the
// server is held up by a second client of its own that is stopped, as a slow or
// starved client holds a real one: tmux ends a server told to stop only once
// every client has gone, while the client that sent kill-server is answered at
// once. A server so held runs on after `tmux kill-server` returns.
//
// SAFETY: every process signalled here is one this file or its stand-in started
// (a `sleep`, a private tmux server on a scratch socket, a tmux client of that
// server), by exact pid, with its start time checked first. The stand-in runs
// with TMUX_TMPDIR on a scratch directory, so its watchdog never reads the
// user's own tmux directory.

const { test } = require('node:test');
const assert = require('node:assert');
const { spawn } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const HELPER = require.resolve('./tmux-cleanup');
const NO_TMUX = { ...process.env };
delete NO_TMUX.TMUX;
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });

/** [pid]'s start time, or null once it is gone or a zombie. */
function startOf(pid) {
  try {
    const f = fs.readFileSync(`/proc/${pid}/stat`, 'utf8').replace(/^.*\) /, '').split(' ');
    return f[0] === 'Z' || f[0] === 'X' ? null : f[19] || null;
  } catch { return null; }
}
const alive = (p) => Boolean(p && p.pid > 1 && p.start && startOf(p.pid) === p.start);
function signal(p, sig) { if (alive(p)) { try { process.kill(p.pid, sig); } catch { /* gone */ } } }
async function until(cond, ms) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    if (cond()) return true;
    await wait(50);
  }
  return cond();
}

/** A scratch root; its tmux-<uid> directory stands in for the user's tmux directory. */
function scratch() {
  const base = os.tmpdir().length > 40 ? '/tmp' : os.tmpdir(); // socket paths must stay short
  const root = fs.mkdtempSync(path.join(base, 'appd-wwck-'));
  fs.mkdirSync(path.join(root, `tmux-${process.getuid()}`), { mode: 0o700 });
  return { root };
}

// The stand-in test file: hands a child to the watchdog, starts a private tmux
// server on a socket named for its pid, attaches a second (control mode) client
// to it and stops that client, reports, then exits or waits to be killed.
function standIn() {
  const fs = require('node:fs');
  const cp = require('node:child_process');
  const plan = JSON.parse(process.env.WC_PLAN);
  const startOf = (pid) => {
    try { return fs.readFileSync(`/proc/${pid}/stat`, 'utf8').replace(/^.*\) /, '').split(' ')[19] || null; } catch { return null; }
  };
  const rec = (pid) => ({ pid, start: startOf(pid) });
  const out = { pid: process.pid, wd: null, kid: null, server: null, holder: null, held: false };
  const realSpawn = cp.spawn;
  cp.spawn = function () {
    const c = realSpawn.apply(this, arguments);
    const opts = arguments[2];
    if (!out.wd && opts && opts.detached) out.wd = rec(c.pid);
    return c;
  };
  const { endWithThisProcess, socketDir } = require(plan.helper);
  const env = { ...process.env };
  delete env.TMUX;
  (async () => {
    const kid = cp.spawn('sleep', ['600'], { stdio: 'ignore' });
    endWithThisProcess(kid);
    out.kid = rec(kid.pid);
    const sock = `${socketDir()}/huginn-wait-${process.pid}`;
    cp.spawnSync('tmux', ['-f', '/dev/null', '-S', sock, 'new-session', '-d', '-s', 'w', 'sleep 600'],
      { env, stdio: 'ignore', timeout: 10000 });
    const r = cp.spawnSync('tmux', ['-S', sock, 'display-message', '-p', '#{pid}'], { env, encoding: 'utf8', timeout: 10000 });
    out.server = { ...rec(Number(String(r.stdout).trim())), sock };
    const holder = cp.spawn('tmux', ['-S', sock, '-C', 'attach-session', '-t', 'w'], { env, stdio: ['pipe', 'ignore', 'ignore'] });
    out.holder = rec(holder.pid);
    for (let i = 0; i < 100 && !out.held; i++) {
      const l = cp.spawnSync('tmux', ['-S', sock, 'list-clients', '-F', '#{client_pid}'], { env, encoding: 'utf8', timeout: 10000 });
      if (String(l.stdout).split('\n').includes(String(holder.pid))) out.held = true;
      else await new Promise((res) => { setTimeout(res, 50); });
    }
    if (out.held) process.kill(holder.pid, 'SIGSTOP');
    process.stdout.write(`${JSON.stringify(out)}\n`);
    if (plan.end === 'exit') process.exit(0);
    // Waits to be killed, but never outlives the test file that started it.
    process.stdin.on('end', () => process.exit(0));
    process.stdin.resume();
  })();
}

async function run(s, end) {
  const env = { ...NO_TMUX, TMUX_TMPDIR: s.root, WC_PLAN: JSON.stringify({ helper: HELPER, end }) };
  const child = spawn(process.execPath, ['-e', `(${standIn})()`], { env, stdio: ['pipe', 'pipe', 'pipe'] });
  let text = '';
  let errText = '';
  child.stderr.on('data', (d) => { errText += d; });
  const info = await new Promise((resolve) => {
    child.stdout.on('data', (d) => {
      text += d;
      if (text.includes('\n')) resolve(JSON.parse(text.slice(0, text.indexOf('\n'))));
    });
    child.on('close', () => resolve(null));
  });
  assert.ok(info, `the stand-in reported nothing: ${errText}`);
  const r = { child, info };
  assert.ok(info.wd && info.wd.start, `the stand-in never saw the watchdog start: ${errText}`);
  assert.ok(info.kid && info.kid.start, 'the handed-over child was running when handed over');
  assert.ok(info.server && info.server.start, 'the private tmux server started');
  assert.ok(info.held, 'a second client was attached to the server, and stopped');
  return r;
}

/** Stop what a run left (only what it started, by exact pid) and remove the scratch root. */
async function tidy(s, r) {
  if (r) {
    if (r.child.exitCode === null && r.child.signalCode === null) r.child.kill('SIGKILL');
    const { kid, server, holder, wd } = r.info;
    signal(holder, 'SIGCONT');
    if (!(await until(() => !alive(server), 5000))) signal(server, 'SIGKILL');
    signal(holder, 'SIGKILL');
    signal(kid, 'SIGKILL');
    if (wd && !(await until(() => !alive(wd), 10000))) signal(wd, 'SIGKILL');
  }
  fs.rmSync(s.root, { recursive: true, force: true });
}

test('GUARD: a file that is killed: the server the watchdog stopped, which outlives its kill-server, is gone once the watchdog ends', async () => {
  const s = scratch();
  let r = null;
  try {
    r = await run(s, 'wait');
    const { kid, server, holder, wd } = r.info;
    r.child.kill('SIGKILL');
    const cont = setTimeout(() => signal(holder, 'SIGCONT'), 400); // the held client runs again
    try {
      assert.ok(await until(() => !alive(wd), 20000), 'the watchdog finished');
      assert.ok(!alive(kid), 'the handed-over child is gone');
      assert.ok(!alive(server), 'the tmux server is gone');
      assert.ok(!fs.existsSync(server.sock), 'its socket file is gone');
    } finally { clearTimeout(cont); }
  } finally { await tidy(s, r); }
});

test('FINDING: a file that exits: the server its exit cleanup stopped, which outlives that kill-server, is gone once the watchdog ends', async () => {
  const s = scratch();
  let r = null;
  try {
    r = await run(s, 'exit'); // the stand-in exits on its own: cleanup() stops the server and removes the socket
    const { kid, server, holder, wd } = r.info;
    const cont = setTimeout(() => signal(holder, 'SIGCONT'), 1000); // the held client runs again
    try {
      assert.ok(await until(() => !alive(wd), 20000), 'the watchdog finished');
      assert.ok(!alive(kid), 'the handed-over child is gone');
      assert.ok(!alive(server), 'the tmux server is gone');
      assert.ok(!fs.existsSync(server.sock), 'its socket file is gone');
    } finally { clearTimeout(cont); }
  } finally { await tidy(s, r); }
});
