'use strict';
// A junk version is unknown, and a description stays with its conversation
// (D13 fix d): the version learned at start and from the status route when
// `claude --version` prints a junk first line (a wrapper's banner); the kept
// description across a /clear; renamedTitle under a symlinked CLAUDE_DIR and
// projects dir. Harness copied from routes-title-file.test.js.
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

// PORT ALLOCATION: 13580 + pid%20 -> 13580-13599.
let PORT = 13580 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
let saidFrom = 0;   // where the last-started daemon's lines start in its log
require('./retry-fetch');
const { budget } = require('./load-budget');
const PFX = `d13s-${process.pid}`;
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'd13s-ver-'));
  home = path.join(tmp, 'home');
  stateDir = path.join(tmp, 'state');
  claudeDir = path.join(home, '.claude');
  // CLAUDE_DIR a symlink to a real folder, and its projects dir a symlink too.
  for (const d of [home, path.join(tmp, 'real-claude'), path.join(tmp, 'real-projects')]) fs.mkdirSync(d, { recursive: true });
  fs.symlinkSync(path.join(tmp, 'real-claude'), claudeDir);
  fs.symlinkSync(path.join(tmp, 'real-projects'), path.join(tmp, 'real-claude', 'projects'));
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
    + 'case "$1" in --version) printf "Running node v20.11.0 (npm v10.2.4)\\n"; exit 0;; esac\n'
    + 'name=$(tmux display-message -p "#S" 2>/dev/null)\n'
    + `[ -f "${tmp}/env/$name" ] && . "${tmp}/env/$name"\n`
    + `export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted"\n`
    + `export HG_FAKE_CLAUDE_ARGV_OUT="${tmp}/$name.argv"\n`
    + `exec ${process.execPath} ${path.join(tmp, 'claude', 'cli.js')} "$@"\n`, { mode: 0o755 });
  PORT = await freePortInBlock(13580, PORT);   // another run of this file may hold the block's pick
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


// ---------------------------------------------------------------- D13 review c

test('item 4 (expected OK): CLAUDE_DIR and its projects dir are both symlinks, spelled through them as Claude Code does', async () => {
  assert.ok(fs.lstatSync(claudeDir).isSymbolicLink() && fs.lstatSync(path.join(claudeDir, 'projects')).isSymbolicLink(), 'setup');
  const s = await readySession('t');
  const f = titleSession(s.sid, s.file);
  fs.writeFileSync(f, JSON.stringify({ customTitle: 'Refactor the billing API' }));
  const got = await until(async () => { const o = await rowOf(s.name); return o.row && o.row.title === 'Refactor the billing API' ? o : null; }, 6_000);
  assert.ok(got, `custom-title.json was not read through the symlinked dirs: ${JSON.stringify((await rowOf(s.name)).row)}`);
});

test('item 3: a kept description belongs to its conversation; after /clear (new id, new transcript) the new ai-title shows', async () => {
  const s = await readySession('c');
  fs.appendFileSync(s.file, rec({ type: 'custom-title', customTitle: 'Fix the login bug', sessionId: s.sid }));
  const first = await until(async () => { const o = await rowOf(s.name); return o.row && o.row.title === 'Fix the login bug' ? o : null; }, 6_000);
  assert.ok(first, 'control: the person title is the description');
  assert.equal((registry()[s.name] || {}).description, 'Fix the login bug', 'control: kept on the registry entry');
  // /clear in the pane: Claude Code goes on in the same tmux session under a new
  // session id and a new transcript, about something else.
  const sid2 = crypto.randomUUID();
  const file2 = newTranscript(sid2, finishedTurn(sid2) + rec({ type: 'ai-title', aiTitle: 'Plan the database migration', sessionId: sid2 }));
  writeState(s.name, 'idle', sid2, file2);
  await wait(1_000);
  const { row } = await rowOf(s.name);
  assert.equal(row && row.title, 'Plan the database migration',
    `the previous conversation's /rename title still describes the new one: ${JSON.stringify(row && row.title)}`);
});

test('item 2 control: while the version is UNKNOWN a rename in the app records the address it must still reach', async () => {
  assert.match(readOr(logFile), /claude --version gave no version at start/, 'the start question read junk and said so');
  const a = await readySession('a');
  const r = await rename(a.name, `${PFX}-a2`);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  const ok = await until(() => { const e = registry()[`${PFX}-a2`]; return !!(e && e.address && e.address.want === `${PFX}-a2`); }, 6_000);
  assert.ok(ok, `nothing recorded: ${JSON.stringify(registry()[`${PFX}-a2`])}`);
});

test('item 2: a client status call caches the junk first line as "the version": the pending address must survive', async () => {
  const st = await api('/v1/status');
  assert.equal(st.status, 200);
  await wait(2_500); // five reconcile passes (HUGINN_APPD_RECONCILE_MS=500)
  const e = registry()[`${PFX}-a2`] || {};
  assert.ok(e.address && e.address.want === `${PFX}-a2`,
    `an unreadable version counted as KNOWN (too old) and deleted the pending address: ${JSON.stringify(e.address || null)}`);
});

test('item 2: a rename while the version reads as junk still records the address', async () => {
  const b = await readySession('b');
  const r = await rename(b.name, `${PFX}-b2`);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  await wait(1_000);
  const e = registry()[`${PFX}-b2`] || {};
  assert.ok(e.address && e.address.want === `${PFX}-b2`, `nothing recorded: ${JSON.stringify(e.address || null)}`);
});

// ---------------------------------------------------------------- D13 fix d

test('item 3: only a version-shaped string is a version, read from a package.json or a versions/ path too', () => {
  const rtl = require('../lib/runtime');
  for (const v of ['2.1.316', '2.1.316-beta.1', '10.0.0+build.7']) assert.equal(rtl.cliVersion(v), v, v);
  for (const v of ['Running node v20.11.0 (npm v10.2.4)', 'unknown', '', null, undefined, 'v2.1.316', '2.1', '2.1.316 (Claude Code)',
    '2.1.316 extra', 'x2.1.316', '2.1.316\nmore']) {
    assert.equal(rtl.cliVersion(v), null, JSON.stringify(v));
  }
  const pkg = (version) => () => JSON.stringify({ name: '@anthropic-ai/claude-code', version });
  const none = () => { throw new Error('no such file'); };
  assert.equal(rtl.claudeVersionFromPath('/opt/cc/bin/claude', pkg('2.1.316')), '2.1.316');
  assert.equal(rtl.claudeVersionFromPath('/opt/cc/bin/claude', pkg('see the docs')), null);
  assert.equal(rtl.claudeVersionFromPath('/home/a/.local/share/claude/versions/2.1.320/claude', none), '2.1.320');
  assert.equal(rtl.claudeVersionFromPath('/home/a/.local/share/claude/versions/2.1.320 (old)/claude', none), null);
});

test('item 3: the status route answers "unknown" for the junk, the runtime file never holds it, and a saved junk is not reloaded', async () => {
  const st = await api('/v1/status');
  assert.equal(st.status, 200);
  assert.equal(st.body.claude, 'unknown', `the status route calls ${JSON.stringify(st.body.claude)} the version`);
  const file = path.join(tmp, 'data', 'runtime.json');
  const saved = JSON.parse(readOr(file, '{}'));
  assert.ok(saved.gen, 'setup: the runtime file is there');
  assert.equal(saved.claude || null, null, `saved as the version: ${JSON.stringify(saved.claude)}`);
  // A runtime file that already holds the junk (an older daemon saved it), under
  // the same generation: the next start must not take it for the version.
  fs.writeFileSync(file, JSON.stringify({ ...saved, claude: 'Running node v20.11.0 (npm v10.2.4)' }));
  await reap(daemon);
  const mark = readOr(logFile).length;
  PORT = await freePortInBlock(13580, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemonEnv.HUGINN_APPD_PORT = String(PORT);   // the env is built once: each start takes the port picked for it
  startDaemon();
  await daemonUp();
  const said = readOr(logFile).slice(mark).split('\n').filter((l) => /runtime:/.test(l)).join('\n');
  assert.match(said, /runtime: generation [0-9a-f]+ \(start; claude version pending/, said);
  await wait(1_500); // three reconcile passes (HUGINN_APPD_RECONCILE_MS=500)
  for (const n of [`${PFX}-a2`, `${PFX}-b2`]) {
    const e = registry()[n] || {};
    assert.ok(e.address && e.address.want === n, `${n}: the reloaded junk deleted the pending address: ${JSON.stringify(e.address || null)}`);
  }
});
