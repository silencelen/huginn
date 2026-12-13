'use strict';
// D13 re-check, daemon level: the address reconcile (reconcileAddresses). A
// `/rename` that Claude Code never took is sent again between turns, with an
// empty box, not in shell mode, at most once per retry interval, and stops once
// the live name matches; a name the person typed by hand wins; the wanted
// address survives a daemon restart.
//
// SAFETY: no real `claude` is ever started. The daemon's PATH is shadowed with
// a `claude` that runs a copy of test/fixtures/fake-claude.js from a path that
// ends in `/claude/cli.js` and records its argv and what was submitted, per
// session. HOME, the state, data and projects directories are scratch; tmux is
// PRIVATE (`-L huginn-test-<pid>`), every session is `d13r-<pid>-*` and dies with
// the server in after(). Claude Code's peer registry is a scratch
// `<CLAUDE_DIR>/sessions/<pid>.json` this file writes itself.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION: 13380 + pid%20 -> 13380-13399.
let PORT = 13380 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
let saidFrom = 0;   // where the last-started daemon's lines start in its log
require('./retry-fetch');
const { budget } = require('./load-budget');
const PFX = `d13r-${process.pid}`;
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
/** The daemon's word that the box holds its queued `/rename` back (the event, not a sleep). */
const boxHolds = (name) => readOr(logFile).includes(`typing: ${name}: holding`);
/** The daemon's word that it let its queued `/rename <to>` go untyped. */
const notTyped = (to) => readOr(logFile).includes(`rename: ${to}: the queued /rename ${to} is not typed`);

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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'd13r-rec-'));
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
  PORT = await freePortInBlock(13380, PORT);   // another run of this file may hold the block's pick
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

test('a /rename Claude Code never took is sent again, at most once per retry interval, and stops once the live name matches', async () => {
  const { name: a, sid } = await readySession('t1a');
  nativeRow(process.pid, sid, a);
  const b = `${PFX}-t1b`;
  const r = await rename(a, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  // Delivered, but the live name stays `a`: lost, as far as Claude Code is concerned.
  const times = await watchRenames(a, b, 13_000);
  assert.ok(times.length >= 2, `never sent again (${times.length} deliveries):\n${journal()}`);
  for (let i = 1; i < times.length; i++) {
    assert.ok(times[i] - times[i - 1] >= RETRY_MS - 300, `two sends ${times[i] - times[i - 1]} ms apart:\n${journal()}`);
  }
  // Claude Code takes it: the live name is the wanted one. No more sends, and the record goes.
  nativeRow(process.pid, sid, b);
  await wait(3500); // one more pass may already have queued a send before the flip
  const settled = renamesOf(a, b);
  const later = await watchRenames(a, b, 7_000);
  assert.equal(later.length, 0, `still sending after the live name matched:\n${journal()}`);
  assert.ok(settled >= 2);
  assert.ok(!(registry()[b] && registry()[b].address), `the wanted address was kept: ${JSON.stringify(registry()[b])}`);
  fs.rmSync(path.join(claudeDir, 'sessions', `${process.pid}.json`), { force: true });
});

test('a name the person typed by hand wins: no /rename after Claude Code shows it', async () => {
  const { name: a, sid } = await readySession('t2a');
  const rowPid = process.ppid; // alive for the whole test, and not the first test's row
  nativeRow(rowPid, sid, a);
  const b = `${PFX}-t2b`;
  const r = await rename(a, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => renamesOf(a, b) >= 1, 10_000), `first /rename not delivered:\n${journal()}`);
  nativeRow(rowPid, sid, 'what the person typed'); // `/rename what the person typed`, by hand
  const later = await watchRenames(a, b, 8_000);
  assert.equal(later.length, 0, `fought the person's own /rename:\n${journal()}`);
  assert.ok(!(registry()[b] && registry()[b].address), `the wanted address was kept: ${JSON.stringify(registry()[b])}`);
  fs.rmSync(path.join(claudeDir, 'sessions', `${rowPid}.json`), { force: true });
});

test('a /rename still queued when the person names the session by hand is never typed after their name is on record', async () => {
  // The person's own `/rename` sits in the box, so the daemon's queued one waits
  // behind it (it goes only into an empty box). They press Enter: Claude Code
  // shows their name first, and only then is the box empty.
  const { name: a, sid } = await readySession('t6a', { typed: '/rename what the person typed' });
  const rowPid = process.pid;
  nativeRow(rowPid, sid, a);
  const b = `${PFX}-t6b`;
  const r = await rename(a, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(b), 10_000), `the box never held the queued /rename:\n${journal()}`);
  assert.equal(renamesOf(a, b), 0, `typed over the person's box:\n${journal()}`);
  nativeRow(rowPid, sid, 'what the person typed');
  tmux(['send-keys', '-t', `=${b}:`, 'Enter']);
  assert.ok(await until(() => submitted(a).includes('/rename what the person typed'), 8_000), `the person's /rename never went in:\n${journal()}`);
  // The daemon's answer: its own /rename is let go (and it says so), or typed.
  await until(() => renamesOf(a, b) > 0 || notTyped(b), 15_000);
  assert.equal(renamesOf(a, b), 0, `typed /rename ${b} after the person's own name was on record:\n${journal()}`);
  assert.ok(notTyped(b), `never said what became of its queued /rename:\n${journal()}`);
  assert.ok(await until(() => !(registry()[b] && registry()[b].address), 10_000), `the wanted address was kept: ${JSON.stringify(registry()[b])}`);
  const later = await watchRenames(a, b, 2 * RETRY_MS + 1000);
  assert.equal(later.length, 0, `fought the person's own /rename:\n${journal()}`);
  fs.rmSync(path.join(claudeDir, 'sessions', `${rowPid}.json`), { force: true });
});

test('a /rename still queued when Claude Code already has that name is not typed', async () => {
  // As in the first test: a /rename taken late, while a re-send waits in the queue.
  const { name: a, sid } = await readySession('t7a', { typed: 'half a thought' });
  const rowPid = process.pid;
  nativeRow(rowPid, sid, a);
  const b = `${PFX}-t7b`;
  const r = await rename(a, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(b), 10_000), `the box never held the queued /rename:\n${journal()}`);
  nativeRow(rowPid, sid, b);
  tmux(['send-keys', '-t', `=${b}:`, 'C-u']);
  await until(() => renamesOf(a, b) > 0 || notTyped(b), 15_000);
  assert.equal(renamesOf(a, b), 0, `typed /rename ${b} into a Claude Code already called that:\n${journal()}`);
  assert.ok(notTyped(b), `never said what became of its queued /rename:\n${journal()}`);
  assert.ok(await until(() => !(registry()[b] && registry()[b].address), 10_000), `the wanted address was kept: ${JSON.stringify(registry()[b])}`);
  fs.rmSync(path.join(claudeDir, 'sessions', `${rowPid}.json`), { force: true });
});

test('the re-send waits for an empty box, for shell mode to end and for the turn to end, and never reaches a shell', async () => {
  const { name: a, sid, file } = await readySession('t3a', { typed: 'half a thought' });
  nativeRow(process.pid, sid, a);
  const b = `${PFX}-t3b`;
  const r = await rename(a, b);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  // A draft: nothing is typed over it.
  let got = await watchRenames(a, b, 5_000);
  assert.equal(got.length, 0, `typed over the draft:\n${journal()}`);
  tmux(['send-keys', '-t', `=${b}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(a, b) >= 1, 12_000), `never sent once the box was empty:\n${journal()}`);
  // Shell mode: `!` into the empty box.
  await wait(300);
  tmux(['send-keys', '-t', `=${b}:`, '!']);
  assert.ok(await until(() => /!\u00a0|! for shell mode/.test(tmux(['capture-pane', '-p', '-t', `=${b}:`])), 5_000), 'the stand-in is in shell mode');
  const before = renamesOf(a, b);
  got = await watchRenames(a, b, 7_000);
  assert.equal(got.length, 0, `typed in shell mode:\n${journal()}`);
  assert.ok(!/rename/.test(shellRan(a)), `ran as a shell command: ${shellRan(a)}`);
  tmux(['send-keys', '-t', `=${b}:`, 'BSpace']);
  assert.ok(await until(() => renamesOf(a, b) > before, 12_000), `never sent after shell mode ended:\n${journal()}`);
  // A running turn: the transcript's last word is a prompt, the state file says running.
  fs.appendFileSync(file, rec({ type: 'user', message: { role: 'user', content: 'refactor the parser' }, sessionId: sid, cwd: tmp, timestamp: now() }));
  writeState(b, 'running', sid, file);
  await wait(1500);
  const busyFrom = renamesOf(a, b);
  got = await watchRenames(a, b, 7_000);
  assert.equal(got.length, 0, `typed into a running turn:\n${journal()}`);
  fs.appendFileSync(file, rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 4000, sessionId: sid, timestamp: now() }));
  writeState(b, 'idle', sid, file);
  assert.ok(await until(() => renamesOf(a, b) > busyFrom, 15_000), `never sent after the turn ended:\n${journal()}`);
  nativeRow(process.pid, sid, b);
  fs.rmSync(path.join(claudeDir, 'sessions', `${process.pid}.json`), { force: true });
});

test('the wanted address survives a daemon restart: sent again after it', async () => {
  const { name: a, sid } = await readySession('t4a', { typed: 'held over' });
  nativeRow(process.pid, sid, a);
  const b = `${PFX}-t4b`;
  const r = await rename(a, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  await wait(1000);
  assert.equal(renamesOf(a, b), 0, 'held by the draft');
  await reap(daemon);
  PORT = await freePortInBlock(13380, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemonEnv.HUGINN_APPD_PORT = String(PORT);   // the env is built once: each start takes the port picked for it
  startDaemon();
  await daemonUp();
  tmux(['send-keys', '-t', `=${b}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(a, b) >= 1, 15_000), `the restart lost the wanted address: ${JSON.stringify(registry()[b])}\n${journal()}`);
  nativeRow(process.pid, sid, b);
  await wait(1500);
  fs.rmSync(path.join(claudeDir, 'sessions', `${process.pid}.json`), { force: true });
});

test('a restart whose Claude Code version is not known yet keeps the wanted address until it is', async () => {
  // The version is read off the install beside the binary; where there is none
  // (a wrapper script, a local install) it is known only once a client asks for
  // status. A reconcile pass in between must not throw the record away.
  const { name: a, sid } = await readySession('t5a', { typed: 'held over' });
  nativeRow(process.pid, sid, a);
  const b = `${PFX}-t5b`;
  const r = await rename(a, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  await wait(1000);
  assert.ok(registry()[b] && registry()[b].address, 'recorded before the restart');
  await reap(daemon);
  fs.rmSync(path.join(binDir, 'package.json'), { force: true });
  const rtFile = path.join(tmp, 'data', 'runtime.json');
  const rt = JSON.parse(readOr(rtFile, '{}'));
  rt.claude = null;
  fs.writeFileSync(rtFile, JSON.stringify(rt));
  PORT = await freePortInBlock(13380, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemonEnv.HUGINN_APPD_PORT = String(PORT);   // the env is built once: each start takes the port picked for it
  startDaemon();
  await daemonUp();
  await wait(2500); // a few reconcile passes before any client asks for status
  await api('/v1/status'); // the version is learned here (`claude --version`)
  tmux(['send-keys', '-t', `=${b}:`, 'C-u']);
  const got = await until(() => renamesOf(a, b) >= 1, 15_000);
  assert.ok(got, `the wanted address was dropped while the version was unknown: entry ${JSON.stringify(registry()[b] && registry()[b].address)}\n${journal()}`);
});
