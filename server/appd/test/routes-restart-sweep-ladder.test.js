'use strict';
// D12 R1: an early try that yields again is counted as a full rung of
// the backoff ladder. Three early tries that meet the same work put the session
// on the fourth rung (2 h with the real base) within minutes of the first yield,
// and the cap then stops any early try — so work that ends ten minutes after the
// first yield is noticed after two hours, where the code before this change
// would have tried again at forty minutes. R1: "retried within minutes after
// that work ends, not hours".
//
// Scaled here: the base is 6 s (rungs 6 s, 18 s, 36 s, 72 s), the early retry
// 0.6 s. The work (the stand-in's exit prompt) holds through three early tries,
// then ends, and the session moves once more. Expected: cycled within seconds.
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

let PORT = 16420 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const PFX = `cd1-${process.pid}`;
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-sweepladder-'));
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
  PORT = await freePortInBlock(16420, PORT);   // another run of this file may hold the block's pick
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
    HUGINN_APPD_SWEEP_RETRY_MS: '600',
    HUGINN_APPD_QUIT_WAIT_MS: '1500',
    HUGINN_APPD_EXIT_DIALOG_HOLD_MS: '500',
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

test('R1: early tries that meet the work again do not push the session onto a rung of hours; once the work ends it is cycled within minutes', async () => {
  const s = await readySession('ladder');
  const flag = path.join(tmp, `${s.name}.exit-asks`);
  fs.writeFileSync(flag, '1');
  const logBefore = daemonLog().length;
  const mine = () => daemonLog().slice(logBefore).split('\n').filter((l) => l.includes(s.name)).join('\n');
  const yields = () => (mine().match(/restart sweep: \S+: claude asked before exiting[^\n]*backed off/g) || []).length;
  const earlies = () => (mine().match(/has cleared; trying again before its backoff ends/g) || []).length;

  await bumpGeneration();
  assert.ok(await until(() => (yields() >= 1 ? true : null), 20_000, 100), `the first try met the exit prompt:\n${mine()}`);

  // A turn runs (the person, or the work's own events), three times: each time
  // the sweep tries early, meets the same prompt, and yields again.
  for (let i = 1; i <= 3; i++) {
    writeState(s.name, 'running', s.sid, null);
    await wait(1_400);
    writeState(s.name, 'idle', s.sid, writeTranscript(s.sid));
    assert.ok(await until(() => (earlies() >= i && yields() >= i + 1 ? true : null), 30_000, 100),
      `early try ${i} ran and yielded:\n${mine()}`);
  }
  const ladder = (mine().match(/backed off (\S+ \S+)/g) || []).join(' | ');

  // The work ends ~10 s (scaled: minutes) after the first yield, and a turn runs.
  fs.unlinkSync(flag);
  writeState(s.name, 'running', s.sid, null);
  await wait(1_400);
  writeState(s.name, 'idle', s.sid, writeTranscript(s.sid));
  const ended = Date.now();
  const cycled = await until(() => (argvLines(s.name).length >= 2 ? true : null), 12_000, 100);
  assert.ok(cycled,
    `the work ended and the session moved, yet it was not cycled within 12 s (the first rung is 6 s): `
    + `the early failures climbed the ladder (${ladder}) and the cap stops any further early try\n${mine()}`);
  assert.ok(Date.now() - ended < 12_000);
});
