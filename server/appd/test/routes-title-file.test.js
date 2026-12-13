'use strict';
// D13 re-check, daemon level: custom-title.json (renamedTitle) as a FIFO, as a
// symlink (to a large file, to /dev/zero, to a small file outside), too big,
// not JSON, and behind a symlinked folder. The list route answers promptly and
// never follows a link or blocks.
//
// SAFETY: no real `claude` is ever started (a stand-in from
// test/fixtures/fake-claude.js); HOME, the state, data and projects directories
// are scratch; tmux is PRIVATE (`-L huginn-test-<pid>`) and dies in after().

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION: 13400 + pid%20 -> 13400-13419.
let PORT = 13400 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
let saidFrom = 0;   // where the last-started daemon's lines start in its log
require('./retry-fetch');
const { budget } = require('./load-budget');
const PFX = `d13t-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const RETRY_MS = 2000;

let tmp, home, stateDir, binDir, token, daemon, logFile, daemonEnv, claudeDir;

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const tmux = (args, opts = {}) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', ...opts }).trim();
const submitted = (name) => readOr(path.join(tmp, `${name}.submitted`));
const shellRan = (name) => readOr(path.join(tmp, `${name}.submitted.shell`));
const renamesOf = (name, to) => submitted(name).split('\n').filter((l) => l.trim() === `/rename ${to}`).length;
const journal = () => readOr(logFile).split('\n').filter((l) => /dropped|rename:|typing:/.test(l)).slice(-40).join('\n');

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const rename = (from, to) => api(`/v1/sessions/${from}/rename`, { method: 'POST', body: JSON.stringify({ name: to }) });

async function until(fn, ms = 10_000, step = 100) {
  const by = Date.now() + budget(ms);
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) return v;
    await wait(step);
  }
}

const rec = (o) => `${JSON.stringify(o)}\n`;
const now = () => new Date().toISOString();
function finishedTurn(sid) {
  return rec({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid, timestamp: now() });
}
function newTranscript(sid, body) {
  const dir = path.join(home, '.claude', 'projects', tmp.replace(/\//g, '-'));
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `${sid}.jsonl`);
  fs.writeFileSync(file, body);
  return file;
}
function writeState(name, state, sid, transcript) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state, sessionId: sid, transcript, cwd: tmp, ts: Date.now() }));
}
/** Claude Code's peer-registry row for one session (a scratch file under CLAUDE_DIR). */
function nativeRow(rowPid, sid, liveName, nameSource = 'user') {
  fs.mkdirSync(path.join(claudeDir, 'sessions'), { recursive: true });
  fs.writeFileSync(path.join(claudeDir, 'sessions', `${rowPid}.json`), JSON.stringify({
    pid: rowPid, sessionId: sid, cwd: tmp, startedAt: Date.now() - 60_000, kind: 'interactive',
    entrypoint: 'cli', name: liveName, nameSource,
  }));
}
const registry = () => { try { return JSON.parse(readOr(path.join(tmp, 'data', 'active-sessions.json'))).sessions || {}; } catch { return {}; } };

async function readySession(suffix, { typed = null } = {}) {
  const name = `${PFX}-${suffix}`;
  if (typed != null) fs.writeFileSync(path.join(tmp, 'env', name), `export HG_FAKE_CLAUDE_TYPED='${typed}'\n`);
  const r = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name, cwd: tmp }) });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  const up = await until(() => /❯/.test(tmux(['capture-pane', '-p', '-t', `=${name}:`])), 8_000, 100);
  assert.ok(up, `${name}: the stand-in never drew its composer`);
  const sid = crypto.randomUUID();
  const file = newTranscript(sid, finishedTurn(sid));
  writeState(name, 'idle', sid, file);
  return { name, sid, file };
}

/** Delivery times of `/rename <to>` into the pane launched as `launched`, sampled every 50 ms for `ms`. */
async function watchRenames(launched, to, ms) {
  const times = [];
  let seen = renamesOf(launched, to);
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const n = renamesOf(launched, to);
    for (; seen < n; seen++) times.push(Date.now());
    await wait(50);
  }
  return times;
}

function startDaemon() {
  const logFd = fs.openSync(logFile, 'a');
  saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [DAEMON], { env: daemonEnv, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
}
async function daemonUp() {
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(logFile).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/sessions');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd (ss -ltnp | grep ${PORT})`);
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'd13r-title-'));
  home = path.join(tmp, 'home');
  stateDir = path.join(tmp, 'state');
  claudeDir = path.join(home, '.claude');
  for (const d of [home, path.join(tmp, 'data'), stateDir, claudeDir, path.join(tmp, 'claude'), path.join(tmp, 'env')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(tmp, 'pressure'), 'some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n');
  fs.writeFileSync(path.join(tmp, 'tg.sh'), `#!/bin/bash\nprintf '%s\\n' "$2" >> '${path.join(tmp, 'tg.log')}'\n`, { mode: 0o755 });
  fs.copyFileSync(path.join(__dirname, 'fixtures', 'fake-claude.js'), path.join(tmp, 'claude', 'cli.js'));
  binDir = path.join(tmp, 'bin');
  fs.mkdirSync(binDir);
  fs.writeFileSync(path.join(binDir, 'claude'),
    '#!/bin/sh\n'
    + 'case "$1" in --version) echo "2.1.316 (Claude Code)"; exit 0;; esac\n'
    + 'name=$(tmux display-message -p "#S" 2>/dev/null)\n'
    + `[ -f "${tmp}/env/$name" ] && . "${tmp}/env/$name"\n`
    + `export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted"\n`
    + `export HG_FAKE_CLAUDE_ARGV_OUT="${tmp}/$name.argv"\n`
    + `exec ${process.execPath} ${path.join(tmp, 'claude', 'cli.js')} "$@"\n`, { mode: 0o755 });
  fs.writeFileSync(path.join(binDir, 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: '2.1.316' }));
  PORT = await freePortInBlock(13400, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const env = daemonEnv = {
    ...process.env,
    PATH: `${binDir}:${process.env.PATH}`,
    HOME: home,
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: claudeDir,
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: path.join(tmp, 'data'),
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: stateDir,
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects'),
    HUGINN_APPD_TELEGRAM_SCRIPT: path.join(tmp, 'tg.sh'),
    HUGINN_APPD_PRESSURE_FILE: path.join(tmp, 'pressure'),
    HUGINN_APPD_CYCLE_ON_DEPLOY: '0',
    HUGINN_APPD_RECONCILE_MS: '500',
    HUGINN_APPD_ADDRESS_RETRY_MS: String(RETRY_MS),
    HG_FAKE_CLAUDE_BOOT_MS: '500',
    HG_FAKE_CLAUDE_BANNER_MS: '300',
  };
  delete env.TMUX; delete env.TMUX_PANE;
  execFileSync('tmux', ['-L', TMUX_SOCK, 'start-server', ';', 'set-option', '-g', 'exit-empty', 'off'], { env });
  logFile = path.join(tmp, 'daemon.log');
  startDaemon();
  await daemonUp();
});

function reap(child, ms = 10_000) {
  if (child.exitCode !== null || child.signalCode) return Promise.resolve();
  return new Promise((resolve) => {
    const hard = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    const giveUp = setTimeout(resolve, ms);
    const done = () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); };
    child.once('exit', done);
    try { child.kill('SIGTERM'); } catch { done(); }
  });
}

after(async () => {
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});


/** The session's row as the list route gives it, and how long the route took. */
async function rowOf(name) {
  const t0 = Date.now();
  const r = await api('/v1/sessions?preview=1');
  const ms = Date.now() - t0;
  const row = ((r.body && r.body.sessions) || []).find((x) => x.name === name) || null;
  return { row, ms, status: r.status };
}
function titleSession(sid, file) {
  fs.appendFileSync(file, rec({ type: 'ai-title', aiTitle: 'Fix the login page', sessionId: sid }));
  const side = file.slice(0, -'.jsonl'.length);
  fs.mkdirSync(side, { recursive: true });
  return path.join(side, 'custom-title.json');
}
const fresh = (f) => { try { fs.rmSync(f, { force: true, recursive: true }); } catch { /* gone */ } };

test('control: a small regular custom-title.json is the description', async () => {
  const { name, sid, file } = await readySession('c0');
  const ct = titleSession(sid, file);
  fs.writeFileSync(ct, JSON.stringify({ customTitle: 'Payments rewrite' }));
  const got = await until(async () => { const o = await rowOf(name); return o.row && o.row.title === 'Payments rewrite' ? o : null; }, 8_000);
  assert.ok(got, 'the /rename title is the description');
});

test('custom-title.json as a FIFO: the list route answers at once and the description is the ai-title', async () => {
  const { name, sid, file } = await readySession('c1');
  const ct = titleSession(sid, file);
  execFileSync('mkfifo', [ct]);
  const o = await rowOf(name);
  assert.equal(o.status, 200);
  assert.ok(o.ms < 3000, `the list took ${o.ms} ms`);
  assert.ok(o.row, 'the row');
  assert.equal(o.row.title, 'Fix the login page');
  const again = await rowOf(name); // and the daemon is still answering
  assert.ok(again.ms < 3000 && again.row, `second list ${again.ms} ms`);
  fresh(ct);
});

test('custom-title.json as a symlink (a large file, /dev/zero, a small file outside): never followed, never blocks', async () => {
  const { name, sid, file } = await readySession('c2');
  const ct = titleSession(sid, file);
  const outside = path.join(tmp, 'outside');
  fs.mkdirSync(outside, { recursive: true });
  const big = path.join(outside, 'big.json');
  fs.writeFileSync(big, JSON.stringify({ customTitle: 'from a big file', pad: 'x'.repeat(8 * 1024 * 1024) }));
  const small = path.join(outside, 'small.json');
  fs.writeFileSync(small, JSON.stringify({ customTitle: 'outside secret' }));
  for (const target of [big, '/dev/zero', small]) {
    fresh(ct);
    fs.symlinkSync(target, ct);
    const o = await rowOf(name);
    assert.equal(o.status, 200, target);
    assert.ok(o.ms < 3000, `${target}: the list took ${o.ms} ms`);
    assert.ok(o.row, `${target}: the row`);
    assert.equal(o.row.title, 'Fix the login page', `${target} was followed`);
  }
  fresh(ct);
});

test('custom-title.json too big, or not JSON: the ai-title', async () => {
  const { name, sid, file } = await readySession('c3');
  const ct = titleSession(sid, file);
  fs.writeFileSync(ct, JSON.stringify({ customTitle: 'too big', pad: 'x'.repeat(5000) }));
  let o = await rowOf(name);
  assert.equal(o.row && o.row.title, 'Fix the login page');
  fs.writeFileSync(ct, '{"customTitle": ');
  o = await rowOf(name);
  assert.equal(o.row && o.row.title, 'Fix the login page');
  fresh(ct);
});

test('the folder beside the transcript as a symlink to a folder outside: its custom-title.json is not read', async () => {
  const { name, sid, file } = await readySession('c4');
  fs.appendFileSync(file, rec({ type: 'ai-title', aiTitle: 'Fix the login page', sessionId: sid }));
  const elsewhere = path.join(tmp, 'elsewhere');
  fs.mkdirSync(elsewhere, { recursive: true });
  fs.writeFileSync(path.join(elsewhere, 'custom-title.json'), JSON.stringify({ customTitle: 'via a linked folder' }));
  fs.symlinkSync(elsewhere, file.slice(0, -'.jsonl'.length));
  const o = await rowOf(name);
  assert.ok(o.row, 'the row');
  assert.equal(o.row.title, 'Fix the login page', 'read through a symlinked folder');
});

test('a title the person gave with /rename stays the description after the session is renamed in the app', async () => {
  // The person typed `/rename Payments rewrite` (2.1.322 writes custom-title +
  // agent-name records and custom-title.json). Then the app renames the session
  // a -> b, and the daemon's queued `/rename b` lands: Claude Code writes the
  // same three for b. b is the session's own name, never a description; the
  // person's title is still their last one.
  const { name: a, sid, file } = await readySession('c5');
  const ct = titleSession(sid, file);
  fs.appendFileSync(file, rec({ type: 'custom-title', customTitle: 'Payments rewrite', sessionId: sid })
    + rec({ type: 'agent-name', agentName: 'Payments rewrite', sessionId: sid }));
  fs.writeFileSync(ct, JSON.stringify({ customTitle: 'Payments rewrite' }));
  const before = await until(async () => { const o = await rowOf(a); return o.row && o.row.title === 'Payments rewrite' ? o : null; }, 8_000);
  assert.ok(before, 'the person\'s title is the description');
  const b = `${PFX}-c5b`;
  const r = await rename(a, b);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.ok(await until(() => submitted(a).includes(`/rename ${b}`), 10_000), 'the address /rename was typed');
  fs.appendFileSync(file, rec({ type: 'custom-title', customTitle: b, sessionId: sid }) + rec({ type: 'agent-name', agentName: b, sessionId: sid }));
  fs.writeFileSync(ct, JSON.stringify({ customTitle: b }));
  writeState(b, 'idle', sid, file);
  await wait(1500);
  const o = await rowOf(b);
  assert.ok(o.row, 'the row');
  assert.equal(o.row.title, 'Payments rewrite', `the person's /rename title was replaced by ${JSON.stringify(o.row.title)}`);
});
