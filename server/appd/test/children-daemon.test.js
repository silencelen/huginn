'use strict';
// #43 end to end, through a real daemon: what huginn-appd starts dies with its
// job and with the daemon.
//
//   * the weekly ccusage's timeout ends flock, nice, ionice, ccusage and what
//     ccusage forked — not just flock — and the host lock is free after;
//   * a SIGTERMed daemon takes its jobs with it; a SIGKILLed one cannot, so the
//     next start with the same data dir ends the jobs it recorded — and never a
//     process that merely got one of their pids;
//   * the cleanup CLI's timeout ends the CLI and the tools it started;
//   * a correlation that failed is tried twice per Sunday, two hours apart, and a
//     restart does not reset that; exit 75 (the lock is held) is not a try.
//
// SAFETY:
//   * NO REAL ccusage. A STUB first on PATH (checked before any daemon starts),
//     under a PRIVATE lock file (HUGINN_APPD_CCUSAGE_LOCK_FILE), so a test never
//     holds, or waits on, the host's lock. The weekly job is switched ON for
//     these daemons only (HUGINN_USAGE_CCUSAGE=1) and its clock moved to a Sunday
//     morning (HUGINN_APPD_USAGE_CLOCK_OFFSET_MS), with a scratch HOME and
//     HUGINN_APPD_CLAUDE_DIR.
//   * NO REAL claude: a stub that executes nothing. NO real cleanup: a stub CLI.
//   * A PRIVATE tmux socket and no sessions.
//   * The only pids this file kills are ones its own stubs wrote down or it
//     started itself, each checked against the /proc start time read with it.
//
// PORT ALLOCATION (the table lives in routes-lifecycle.test.js):
//   children-daemon     13450 + pid%50   -> 13450-13499

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, spawnSync, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 13450 + (process.pid % 50);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const TMUX_SOCK = `huginn-test-kids-${process.pid}`;
const APPD = path.join(__dirname, '..', 'huginn-appd.js');
const HOUR = 3_600_000;

const has = (cmd) => { try { execFileSync('sh', ['-c', `command -v ${cmd}`], { stdio: 'ignore' }); return true; } catch { return false; } };
const HOST_TOOLS = has('flock') && has('nice') && has('ionice');
const SKIP = !HOST_TOOLS && 'flock/nice/ionice not installed';

// The ccusage stub. `ok` answers like ccusage, `fail` exits 3, anything else
// hangs the way a stuck ccusage does: a wrapper waiting on a child of its own.
const CCUSAGE_STUB = `#!/bin/sh
d="$HUGINN_TEST_DIR"
echo "$$ $*" >> "$d/ccusage-calls.log"
mode=$(cat "$d/mode" 2>/dev/null)
case "$mode" in
  ok) echo '{"daily":[],"totals":{}}'; exit 0 ;;
  fail) echo 'the stub failed on purpose' >&2; exit 3 ;;
esac
echo $$ > "$d/ccusage.pid"
sleep 600 &
echo $! > "$d/grandchild.pid"
wait
`;
// The claude stub. A CHAT run (stream-json) is logged, and hangs with a child of
// its own while the case's claude-hang file exists; everything else (the
// daemon's probes, polish, keep-awake) reads stdin and executes nothing.
const CLAUDE_STUB = `#!/bin/sh
d="$HUGINN_TEST_DIR"
case " $* " in
  *" --output-format stream-json "*)
    echo "chat" >> "$d/claude-calls.log"
    if [ -f "$d/claude-hang" ]; then
      echo $$ > "$d/claude.pid"
      sleep 600 &
      echo $! > "$d/claude-gc.pid"
      wait
    fi ;;
esac
exec cat >/dev/null
`;
// The cleanup CLI stub: starts a tool (a grandchild) and never finishes.
const CLEANUP_STUB = `'use strict';
const fs = require('fs'); const { spawn } = require('child_process');
const d = process.env.HUGINN_TEST_DIR;
fs.writeFileSync(d + '/cleanup.pid', String(process.pid));
const g = spawn('sleep', ['600'], { stdio: 'ignore' });
fs.writeFileSync(d + '/cleanup-gc.pid', String(g.pid));
setInterval(() => {}, 1000);
`;

let tmp; let bin; let home; let claudeDir; let stateDir; let token;
const daemons = [];
/** [pid, start] of every process a stub wrote down or this file started. */
const mine = [];
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const BOOT = (() => { try { return fs.readFileSync('/proc/sys/kernel/random/boot_id', 'utf8').trim(); } catch { return ''; } })();

function stat(pid) {
  try {
    const s = fs.readFileSync(`/proc/${pid}/stat`, 'utf8');
    const f = s.slice(s.lastIndexOf(')') + 2).split(' ');
    return { state: f[0], pgrp: Number(f[2]), start: f[19] };
  } catch { return null; }
}
/** Dead: no such process, an unreaped zombie, or another process on the number. */
function gone(p) {
  const s = stat(p.pid);
  return !s || s.state === 'Z' || s.start !== p.start;
}
/** The daemon a wait's failure quotes the log of: the last one started. */
let current = null;
async function until(fn, ms, what) {
  const end = Date.now() + ms;
  while (Date.now() < end) { if (await fn()) return; await wait(50); }
  const tail = current ? `\n--- the daemon's log, last 3000 characters ---\n${current.logs().slice(-3000)}` : '';
  throw new Error(`timed out after ${ms} ms waiting for ${what}${tail}`);
}
function note(pid) {
  const s = stat(pid);
  if (!s) return { pid, start: null };
  mine.push([pid, s.start]);
  return { pid, start: s.start };
}
async function pidFrom(t, name, ms) {
  const f = path.join(t.dir, name);
  await until(() => fs.existsSync(f) && /^\d+\s*$/.test(fs.readFileSync(f, 'utf8')), ms, name);
  return note(Number(fs.readFileSync(f, 'utf8').trim()));
}

/** The weekly job's clock, moved to this week's Sunday 05:00:30 (plus extra). */
function sundayOffset(extraMs = 0) {
  const now = new Date();
  const t = new Date(now.getFullYear(), now.getMonth(), now.getDate() - now.getDay(), 5, 0, 30);
  return t.getTime() - now.getTime() + extraMs;
}

let cases = 0;
function caseDir(name) {
  cases += 1;
  const dir = path.join(tmp, `${cases}-${name}`);
  fs.mkdirSync(dir, { recursive: true });
  return { dir, data: path.join(dir, 'data'), lock: path.join(dir, 'ccusage.lock') };
}
const setMode = (t, m) => fs.writeFileSync(path.join(t.dir, 'mode'), m);
const calls = (t) => { try { return fs.readFileSync(path.join(t.dir, 'ccusage-calls.log'), 'utf8').split('\n').filter(Boolean); } catch { return []; } };
const childrenFile = (t) => path.join(t.data, 'children.json');
function recorded(t) {
  try { return JSON.parse(fs.readFileSync(childrenFile(t), 'utf8')).children || []; } catch { return []; }
}
function attempts(t) {
  try { return JSON.parse(fs.readFileSync(path.join(t.data, 'usage', 'correlation-attempts.json'), 'utf8')).attempts || []; } catch { return []; }
}
const lockFree = (t) => spawnSync('flock', ['-n', t.lock, 'true']).status === 0;

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* not json */ }
  return { status: res.status, body };
}

function envFor(t, extra) {
  return {
    ...process.env,
    PATH: `${bin}:${process.env.PATH}`,
    HOME: home,
    HUGINN_TEST_DIR: t.dir,
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_DATA: t.data,
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: stateDir,
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_CLAUDE_DIR: claudeDir,
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    HUGINN_APPD_CLEANUP_BIN: path.join(bin, 'stub-cleanup.js'),
    HUGINN_CLEANUP: '',
    HUGINN_USAGE_CCUSAGE: '1',
    // Never a real systemd scope from a test: the weekly job runs bare here.
    HUGINN_CCUSAGE_MEMORY_MAX: 'off',
    HUGINN_APPD_USAGE_TICK_MS: '300',
    HUGINN_APPD_USAGE_CLOCK_OFFSET_MS: String(sundayOffset()),
    HUGINN_APPD_CCUSAGE_LOCK_FILE: t.lock,
    ...extra,
  };
}

async function startDaemon(t, extra = {}) {
  fs.mkdirSync(t.data, { recursive: true });
  let logs = '';
  PORT = await freePortInBlock(13450, PORT, 50);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const proc = spawn(process.execPath, [APPD], { env: envFor(t, extra), stdio: ['ignore', 'pipe', 'pipe'] });
  proc.stdout.on('data', (b) => { logs += b; });
  proc.stderr.on('data', (b) => { logs += b; });
  const exit = new Promise((r) => proc.on('exit', (code, signal) => r({ code, signal })));
  const d = { proc, exit, logs: () => logs, done: false };
  exit.then(() => { d.done = true; });
  daemons.push(d);
  current = d;
  for (let i = 0; i < 300 && !d.done; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(proc, () => logs, PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/scratchpads');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd — find it with: ss -ltnp | grep ${PORT}`);
  }
  return d;
}
async function stopDaemon(d, sig = 'SIGTERM') {
  if (d.done) return d.exit;
  d.proc.kill(sig);
  return d.exit;
}

before(() => {
  tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'appd-kids-')));
  bin = path.join(tmp, 'bin');
  home = path.join(tmp, 'home');
  claudeDir = path.join(tmp, 'claude');
  stateDir = path.join(tmp, 'state');
  for (const d of [bin, home, path.join(claudeDir, 'projects'), stateDir]) fs.mkdirSync(d, { recursive: true });
  fs.writeFileSync(path.join(bin, 'ccusage'), CCUSAGE_STUB, { mode: 0o755 });
  fs.writeFileSync(path.join(bin, 'claude'), CLAUDE_STUB, { mode: 0o755 });
  fs.writeFileSync(path.join(bin, 'stub-cleanup.js'), CLEANUP_STUB);
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  // ⚠ The whole file rests on this: the daemon's `ccusage` IS the stub.
  if (HOST_TOOLS) {
    const found = execFileSync('sh', ['-c', 'command -v ccusage'], { env: { ...process.env, PATH: `${bin}:${process.env.PATH}` }, encoding: 'utf8' }).trim();
    assert.equal(found, path.join(bin, 'ccusage'), 'a daemon here would reach a real ccusage');
  }
});

after(async () => {
  for (const d of daemons) if (!d.done) { d.proc.kill('SIGKILL'); await d.exit; }
  for (const [pid, start] of mine) {
    const s = stat(pid);
    if (s && s.start === start) { try { process.kill(pid, 'SIGKILL'); } catch { /* gone */ } }
  }
  // And any stub a daemon started that no test got to write down (a red run):
  // only a process whose own environment names this file's case dir.
  for (const name of fs.existsSync(tmp) ? fs.readdirSync(tmp) : []) {
    const dir = path.join(tmp, name);
    for (const f of ['ccusage.pid', 'grandchild.pid', 'cleanup.pid', 'cleanup-gc.pid', 'claude.pid', 'claude-gc.pid']) {
      let pid; try { pid = Number(fs.readFileSync(path.join(dir, f), 'utf8').trim()); } catch { continue; }
      let env = ''; try { env = fs.readFileSync(`/proc/${pid}/environ`, 'utf8'); } catch { continue; }
      if (env.split('\0').includes(`HUGINN_TEST_DIR=${dir}`)) { try { process.kill(pid, 'SIGKILL'); } catch { /* gone */ } }
    }
  }
  try { execFileSync('tmux', ['-L', TMUX_SOCK, 'kill-server'], { stdio: 'ignore' }); } catch { /* none */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** The running ccusage job: its recorded leader (flock), the stub, the stub's child. */
async function runningJob(t) {
  const c = await pidFrom(t, 'ccusage.pid', 20_000);
  const g = await pidFrom(t, 'grandchild.pid', 5_000);
  await until(() => recorded(t).length === 1, 3000, 'the job to be recorded');
  const rec = recorded(t)[0];
  const leader = note(rec.pid);
  return { c, g, leader, rec };
}

test('the ccusage timeout ends the whole job — flock, the stub and its grandchild — and frees the lock', { skip: SKIP }, async () => {
  const t = caseDir('timeout');
  setMode(t, 'hang');
  const d = await startDaemon(t, { HUGINN_APPD_USAGE_CCUSAGE_TIMEOUT_MS: '5000' });
  try {
    const { c, g, leader, rec } = await runningJob(t);
    assert.equal(rec.what, 'ccusage');
    assert.equal(rec.procStart, leader.start, 'the record names the live leader by its start time');
    assert.equal(rec.boot, BOOT);
    assert.equal(stat(c.pid).pgrp, rec.pid, 'the stub runs in the recorded group');
    assert.equal(stat(g.pid).pgrp, rec.pid, 'so does what it forked');
    assert.equal(lockFree(t), false, 'precondition: the job holds its lock');
    await until(() => gone(c) && gone(g) && gone(leader), 5000 + 5000 + 3000, 'the whole job to end at its timeout');
    await until(() => lockFree(t), 3000, 'the lock to be free');
    await until(() => recorded(t).length === 0, 3000, 'the record to be cleared');
    await until(() => attempts(t).length === 1 && attempts(t)[0].outcome === 'timeout', 3000, 'the try to be recorded as a timeout');
    await wait(1500); // five ticks
    assert.equal(calls(t).length, 1, 'a timed-out correlation is not started again on the next ticks');
  } finally { await stopDaemon(d); }
});

test('SIGTERM to the daemon while ccusage runs: the whole job is gone within 6 s of the exit', { skip: SKIP }, async () => {
  const t = caseDir('sigterm');
  setMode(t, 'hang');
  const d = await startDaemon(t);
  try {
    const { c, g, leader } = await runningJob(t);
    const ex = await stopDaemon(d, 'SIGTERM');
    assert.equal(ex.code, 0, d.logs().slice(-2000));
    const exitedAt = Date.now();
    await until(() => gone(c) && gone(g) && gone(leader), 6000, 'the job to die with the daemon');
    assert.ok(Date.now() - exitedAt <= 6000);
    assert.equal(lockFree(t), true);
    assert.deepEqual(recorded(t), [], 'a clean shutdown leaves nothing recorded');
  } finally { await stopDaemon(d); }
});

test('SIGKILL to the daemon while ccusage runs: the next start with the same data dir ends the recorded job', { skip: SKIP }, async () => {
  const t = caseDir('sigkill');
  setMode(t, 'hang');
  const d = await startDaemon(t);
  let job;
  try { job = await runningJob(t); } finally { await stopDaemon(d, 'SIGKILL'); }
  const { c, g, leader } = job;
  await wait(500);
  assert.ok(!gone(c) && !gone(g) && !gone(leader), 'precondition: a SIGKILLed daemon cleans up nothing');
  assert.equal(lockFree(t), false, 'precondition: the orphans still hold the lock');
  const d2 = await startDaemon(t, { HUGINN_USAGE_CCUSAGE: '0' });
  try {
    await until(() => gone(c) && gone(g) && gone(leader), 8000, 'the next start to end the orphaned job');
    assert.equal(lockFree(t), true);
    await until(() => recorded(t).length === 0, 3000, 'the record to be cleared');
    assert.match(d2.logs(), /ccusage/, 'the stop is logged with what the job was');
  } finally { await stopDaemon(d2); }
});

test('at start, a recorded pid whose start time does not match — an unrelated process now — is NOT killed', { skip: SKIP }, async () => {
  const t = caseDir('forged');
  const own = () => { const p = spawn('sleep', ['600'], { detached: true, stdio: 'ignore' }); return note(p.pid); };
  const control = own();   // matches: a job the previous run really left
  const reused = own();    // the pid is right, the start time is not
  const otherBoot = own(); // right pid and start time, recorded in another boot
  fs.mkdirSync(t.data, { recursive: true });
  fs.writeFileSync(childrenFile(t), JSON.stringify({
    v: 1,
    daemon: { pid: 2147483646, procStart: '1' },
    children: [
      { pid: control.pid, procStart: control.start, boot: BOOT, what: 'ccusage', startedAt: Date.now() - 60_000 },
      { pid: reused.pid, procStart: String(Number(reused.start) + 7), boot: BOOT, what: 'ccusage', startedAt: 1 },
      { pid: otherBoot.pid, procStart: otherBoot.start, boot: '00000000-0000-4000-8000-000000000000', what: 'chat', startedAt: 1 },
    ],
  }));
  const d = await startDaemon(t, { HUGINN_USAGE_CCUSAGE: '0' });
  try {
    await until(() => gone(control), 8000, 'the matching record\'s group to be stopped (positive control)');
    await wait(500);
    assert.ok(!gone(reused), 'a pid whose start time does not match was signalled');
    assert.ok(!gone(otherBoot), 'a record from another boot was signalled');
  } finally { await stopDaemon(d); }
  assert.ok(!gone(reused) && !gone(otherBoot), 'nor at shutdown');
});

test('the cleanup CLI\'s timeout ends its whole group: the CLI and the tool it started', { skip: SKIP }, async () => {
  const t = caseDir('cleanup');
  const d = await startDaemon(t, { HUGINN_USAGE_CCUSAGE: '0', HUGINN_APPD_CLEANUP_TIMEOUT_MS: '4000' });
  try {
    const r = await api('/v1/cleanup/scan', { method: 'POST', body: '{}' });
    assert.equal(r.status, 202, JSON.stringify(r.body));
    const c = await pidFrom(t, 'cleanup.pid', 10_000);
    const g = await pidFrom(t, 'cleanup-gc.pid', 5_000);
    assert.equal(stat(c.pid).pgrp, c.pid, 'the CLI leads a process group of its own');
    assert.equal(stat(g.pid).pgrp, c.pid, 'its tool is in it');
    await until(() => gone(c) && gone(g), 4000 + 5000 + 3000, 'the CLI and its tool to end at the timeout');
    await until(async () => (await api('/v1/cleanup')).body.scanning === false, 5000, 'the scan to be over');
    await until(() => recorded(t).length === 0, 3000, 'the record to be cleared');
  } finally { await stopDaemon(d); }
});

test('a failed correlation is tried twice per Sunday, two hours apart, and a restart does not reset the count', { skip: SKIP }, async () => {
  const t = caseDir('retry');
  setMode(t, 'fail');
  let d = await startDaemon(t);
  try {
    await until(() => calls(t).length === 1, 20_000, 'the first try');
    await until(() => attempts(t).length === 1 && attempts(t)[0].outcome === 'failed', 3000, 'the try to be recorded');
    await wait(1500);
    assert.equal(calls(t).length, 1, 'retried on the following ticks');
    await stopDaemon(d);
    d = await startDaemon(t); // a restart, the same Sunday morning
    await wait(1500);
    assert.equal(calls(t).length, 1, 'a restart reset the count');
    await stopDaemon(d);
    d = await startDaemon(t, { HUGINN_APPD_USAGE_CLOCK_OFFSET_MS: String(sundayOffset(2 * HOUR + 60_000)) });
    await until(() => calls(t).length === 2, 20_000, 'the second try, two hours after the first');
    await until(() => attempts(t).length === 2, 3000, 'both tries recorded');
    await wait(1500);
    assert.equal(calls(t).length, 2);
    await stopDaemon(d);
    d = await startDaemon(t, { HUGINN_APPD_USAGE_CLOCK_OFFSET_MS: String(sundayOffset(5 * HOUR)) });
    await wait(1500);
    assert.equal(calls(t).length, 2, 'a third try on the same Sunday');
  } finally { await stopDaemon(d); }
});

test('exit 75 (another ccusage holds the lock) is not a try: tried again on the next tick; the run that writes ends the day', { skip: SKIP }, async () => {
  const t = caseDir('busy');
  setMode(t, 'ok');
  // Hold the lock the way another daemon's ccusage would: a real flock, and a child that inherits it.
  const holder = spawn('flock', [t.lock, 'sleep', '600'], { detached: true, stdio: 'ignore' });
  const h = note(holder.pid);
  await until(() => !lockFree(t), 3000, 'the lock to be held');
  const d = await startDaemon(t);
  try {
    await until(() => (d.logs().match(/holds the lock/g) || []).length >= 3, 20_000, 'three skipped ticks in a row');
    assert.equal(calls(t).length, 0, 'flock refused at once: the stub never ran');
    assert.deepEqual(attempts(t), [], 'a skipped run is not recorded as a try');
    // Our own holder's group: flock and the sleep it started.
    if (stat(h.pid) && stat(h.pid).start === h.start) process.kill(-h.pid, 'SIGKILL');
    await until(() => calls(t).length === 1, 20_000, 'the run once the lock is free');
    await until(() => fs.readdirSync(path.join(t.data, 'usage')).some((n) => /^ccusage-\d{4}-\d{2}-\d{2}\.json$/.test(n)), 5000, 'the correlation file');
    await wait(1000);
    assert.equal(calls(t).length, 1, 'a written correlation ends the day');
    assert.deepEqual(recorded(t), [], 'a job that exited normally leaves nothing recorded');
  } finally { await stopDaemon(d); }
});

test('SIGTERM while a chat run works: its whole group goes, nothing is settled on the way out, and the next start records it as interrupted and delivers the queue', { skip: SKIP }, async () => {
  const t = caseDir('chat');
  fs.writeFileSync(path.join(t.dir, 'claude-hang'), '');
  const chatCalls = () => { try { return fs.readFileSync(path.join(t.dir, 'claude-calls.log'), 'utf8').split('\n').filter(Boolean); } catch { return []; } };
  const post = (p, body) => api(p, { method: 'POST', body: JSON.stringify(body) });
  const d = await startDaemon(t, { HUGINN_USAGE_CCUSAGE: '0' });
  let id;
  try {
    const made = await post('/v1/chats', { title: 'kids' });
    assert.equal(made.status, 201, JSON.stringify(made.body));
    id = made.body.id;
    const first = await post(`/v1/chats/${id}/messages`, { text: 'start the run' });
    assert.ok([200, 202].includes(first.status), JSON.stringify(first.body));
    const c = await pidFrom(t, 'claude.pid', 10_000);
    const g = await pidFrom(t, 'claude-gc.pid', 5_000);
    const queued = await post(`/v1/chats/${id}/messages`, { text: 'queued while it runs' });
    assert.equal(queued.status, 202, JSON.stringify(queued.body));
    assert.ok(recorded(t).some((r) => r.what === `chat ${id}` && r.pid === c.pid), 'the run is a recorded job');
    assert.equal(stat(g.pid).pgrp, c.pid, 'what the run started is in its group');
    const ex = await stopDaemon(d, 'SIGTERM');
    assert.equal(ex.code, 0);
    const exitedAt = Date.now();
    await until(() => gone(c) && gone(g), 6000, 'the run and its child to die with the daemon');
    assert.ok(Date.now() - exitedAt <= 6000);
    const meta = JSON.parse(fs.readFileSync(path.join(t.data, 'chats', id, 'meta.json'), 'utf8'));
    assert.ok(meta.runStartedAt, 'the stopping daemon settled the run: runStartedAt is gone');
    assert.equal((meta.pending || []).length, 1, 'the stopping daemon drained the queue');
    assert.equal(chatCalls().length, 1, 'the stopping daemon started a new run');
  } finally { await stopDaemon(d); }
  fs.unlinkSync(path.join(t.dir, 'claude-hang'));
  const d2 = await startDaemon(t, { HUGINN_USAGE_CCUSAGE: '0' });
  try {
    const msgs = () => fs.readFileSync(path.join(t.data, 'chats', id, 'messages.jsonl'), 'utf8');
    await until(() => /interrupted: huginn-appd restarted/.test(msgs()), 8000, 'the run to be recorded as interrupted');
    await until(() => chatCalls().length === 2, 10_000, 'the queued message to be delivered by the next start');
  } finally { await stopDaemon(d2); }
});
