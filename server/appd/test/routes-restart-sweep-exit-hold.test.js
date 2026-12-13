'use strict';
// D12 K2: after Claude Code's own exit prompt said background work is
// running, appd documents that `/exit` is not tried again for EXIT_DIALOG_HOLD_MS
// (5 min) — "its count outranks ours" — and a person's restart honours it
// (rec.exitDialogAt). The sweep's early try does not: any turn since the yield
// (`moved`: a person's message, a notification, or the background work's own
// hook events) re-types `/exit` SWEEP_RETRY_MS (2 min) after the prompt. A turn
// is not evidence that the work ended.
//
// Scaled with the real ratios: base 6 s (10 min), retry 1.2 s (2 min), the
// exit-prompt hold 3 s (5 min).
//
// SAFETY: as routes-restart-sweep.test.js: a PATH-shadowed stand-in claude, a
// scratch HOME, a private tmux server named for this pid, everything gone in after().

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 16440 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const PFX = `cd2-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');

let tmp, home, stateDir, token, daemon, logFile, slug;

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const daemonLog = () => readOr(logFile);
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim();
const argvLines = (name) => readOr(path.join(tmp, `${name}.argv`)).trim().split('\n').filter(Boolean).map((l) => JSON.parse(l));

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
const status = async () => (await api('/v1/status')).body;

async function until(fn, ms = 10_000, step = 100) {
  const by = Date.now() + ms;
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > by) return v;
    await wait(step);
  }
}

function writeTranscript(sid) {
  const dir = path.join(home, '.claude', 'projects', slug);
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `${sid}.jsonl`);
  const now = new Date().toISOString();
  fs.writeFileSync(file, [
    JSON.stringify({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid, cwd: tmp, timestamp: now }),
    JSON.stringify({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: now }),
  ].join('\n') + '\n');
  return file;
}
function writeState(name, state, sid, transcript) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state, sessionId: sid, transcript, cwd: tmp, ts: Date.now() }));
}
const composerUp = (name) => until(() => /❯/.test(tmux(['capture-pane', '-p', '-t', `=${name}:`])), 8_000, 100);

async function readySession(suffix) {
  const name = `${PFX}-${suffix}`;
  const r = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name, cwd: tmp }) });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  assert.ok(await composerUp(name), `${name}: the stand-in never drew its composer`);
  const sid = crypto.randomUUID();
  writeState(name, 'idle', sid, writeTranscript(sid));
  return { name, sid };
}

async function bumpGeneration() {
  const was = (await status()).runtime.gen;
  const file = path.join(home, '.claude', 'settings.json');
  const settings = JSON.parse(fs.readFileSync(file, 'utf8'));
  settings.hooks[`Hook${crypto.randomBytes(3).toString('hex')}`] = [{ hooks: [{ type: 'command', command: '/opt/huginn-appd/hooks/x' }] }];
  fs.writeFileSync(file, JSON.stringify(settings, null, 2));
  const now = await until(async () => { const g = (await status()).runtime.gen; return g !== was ? g : null; }, 5_000, 100);
  assert.ok(now, 'the generation moved on');
}

function reap(child, ms = 10_000) {
  if (!child || child.exitCode !== null || child.signalCode) return Promise.resolve();
  return new Promise((resolve) => {
    const hard = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    const giveUp = setTimeout(resolve, ms);
    const done = () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); };
    child.once('exit', done);
    try { child.kill('SIGTERM'); } catch { done(); }
  });
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-sweephold-'));
  home = path.join(tmp, 'home');
  stateDir = path.join(tmp, 'state');
  for (const d of [home, stateDir, path.join(tmp, 'data'), path.join(home, '.claude')]) fs.mkdirSync(d, { recursive: true });
  slug = tmp.replace(/\//g, '-');
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.writeFileSync(path.join(home, '.claude', 'settings.json'), JSON.stringify({
    hooks: { Stop: [{ hooks: [{ type: 'command', command: '/opt/huginn-appd/hooks/huginn-claude-title' }] }] },
  }, null, 2));
  fs.writeFileSync(path.join(home, '.claude.json'), JSON.stringify({ mcpServers: { huginn: { type: 'stdio', command: process.execPath, args: ['x.js'] } } }));
  fs.writeFileSync(path.join(tmp, 'pressure'), 'some avg10=0.00 avg60=0.00 avg300=0.00 total=0\nfull avg10=0.00 avg60=0.00 avg300=0.00 total=0\n');
  const bin = path.join(tmp, 'bin');
  fs.mkdirSync(bin);
  const fake = path.join(__dirname, 'fixtures', 'fake-claude.js');
  fs.writeFileSync(path.join(bin, 'claude'),
    '#!/bin/sh\n'
    + 'case "$1" in --version) echo "2.1.316 (Claude Code)"; exit 0;; esac\n'
    + 'name=$(tmux display-message -p "#S" 2>/dev/null)\n'
    + `export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted"\n`
    + `export HG_FAKE_CLAUDE_ARGV_OUT="${tmp}/$name.argv"\n`
    + `export HG_FAKE_CLAUDE_EXIT_ASKS_FILE="${tmp}/$name.exit-asks"\n`
    + `exec ${process.execPath} ${fake} "$@"\n`, { mode: 0o755 });
  fs.writeFileSync(path.join(bin, 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: '2.1.316' }));
  PORT = await freePortInBlock(16440, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const env = {
    ...process.env,
    PATH: `${bin}:${process.env.PATH}`,
    HOME: home,
    HUGINN_APPD_PORT: String(PORT),
    HUGINN_APPD_BIND: '127.0.0.1',
    HUGINN_APPD_CLAUDE_DIR: path.join(home, '.claude'),
    HUGINN_USAGE_CCUSAGE: '0',
    HUGINN_APPD_DATA: path.join(tmp, 'data'),
    HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
    HUGINN_APPD_STATE_DIR: stateDir,
    HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    HUGINN_APPD_WORKDIR: tmp,
    HUGINN_APPD_PROJECTS_DIR: path.join(tmp, 'projects'),
    HUGINN_APPD_PRESSURE_FILE: path.join(tmp, 'pressure'),
    HUGINN_APPD_RUNTIME_RECHECK_MS: '400',
    HUGINN_APPD_CYCLE_GAP_MS: '600',
    HUGINN_APPD_RESTART_RETRY_MS: '800',
    HUGINN_APPD_SWEEP_BACKOFF_MS: '6000',
    HUGINN_APPD_SWEEP_RETRY_MS: '1200',
    HUGINN_APPD_QUIT_WAIT_MS: '1500',
    HUGINN_APPD_EXIT_DIALOG_HOLD_MS: '3000',
    HUGINN_APPD_SWEEP_SUMMARY_MS: '600000',
    HG_FAKE_CLAUDE_BOOT_MS: '400',
    HG_FAKE_CLAUDE_BANNER_MS: '200',
  };
  execFileSync('tmux', ['-L', TMUX_SOCK, 'start-server', ';', 'set-option', '-g', 'exit-empty', 'off'], { env });
  logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'a');
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [DAEMON], { env, stdio: ['ignore', logFd, logFd] });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(logFile).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/rounds');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
});

after(async () => {
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('K2: a turn after the exit prompt does not bring /exit back before the exit-prompt hold has passed', async () => {
  const s = await readySession('reprobe');
  const flag = path.join(tmp, `${s.name}.exit-asks`);
  fs.writeFileSync(flag, '1');
  const exits = () => readOr(path.join(tmp, `${s.name}.argv.exit`)).split('\n').filter(Boolean).length;
  const logBefore = daemonLog().length;
  const mine = () => daemonLog().slice(logBefore).split('\n').filter((l) => l.includes(s.name)).join('\n');

  await bumpGeneration();
  const first = await until(() => (exits() >= 1 ? Date.now() : null), 20_000, 25);
  assert.ok(first, `the first try typed /exit:\n${mine()}`);
  assert.ok(await until(() => (/claude asked before exiting[^\n]*backed off 6 s/.test(mine()) ? true : null), 5_000, 50),
    `and met the exit prompt:\n${mine()}`);

  // Something runs a turn (here the state file says so, as every hook event of the
  // session does), while the work the prompt named is still running.
  writeState(s.name, 'running', s.sid, null);
  await wait(700);
  writeState(s.name, 'idle', s.sid, writeTranscript(s.sid));

  const HOLD = 3_000;
  while (Date.now() - first < HOLD) {
    assert.equal(exits(), 1,
      `/exit typed again ${Date.now() - first} ms after Claude Code said work is running (hold ${HOLD} ms):\n${mine()}`);
    await wait(50);
  }
});
