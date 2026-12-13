'use strict';
// D13 hostile check, daemon level: the create route's command and the rename
// route's queued `/rename`. The first test is a control; the others are RED on
// a defect at a9a3265f.
//
// SAFETY: no real `claude` is ever started. The daemon's PATH is shadowed with
// a `claude` that runs a copy of test/fixtures/fake-claude.js from a path that
// ends in `/claude/cli.js` (so the rename route's looksLikeClaude takes it for
// Claude Code) and records its argv and what was submitted, per session. HOME,
// the state, data and projects directories are scratch; tmux is PRIVATE
// (`-L huginn-test-<pid>`), every session is `d13c-<pid>-*` and dies with the
// server in after(). The Telegram relay is a stand-in that appends to a file.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION: 13300 + pid%25 -> 13300-13324 (free in port-blocks at a9a3265f).
let PORT = 13300 + (process.pid % 25);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { budget } = require('./load-budget');
const PFX = `d13c-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');

let tmp, home, stateDir, binDir, token, daemon, logFile, daemonEnv;

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const tmux = (args, opts = {}) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', ...opts }).trim();
const outFor = (name) => path.join(tmp, `${name}.submitted`);
const argvLines = (name) => readOr(path.join(tmp, `${name}.argv`)).trim().split('\n').filter(Boolean).map((l) => JSON.parse(l));
const submitted = (name) => readOr(outFor(name));
const drops = () => readOr(logFile).split('\n').filter((l) => /dropped|rename:/.test(l)).join('\n');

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
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid, timestamp: now() })
    + rec({ type: 'ai-title', aiTitle: 'Fix the login page', sessionId: sid });
}
/** What Claude Code 2.1.322 appends for `/rename <name>` (measured live on a private tmux server, 12-02). */
function renameRecords(sid, name) {
  return rec({ type: 'custom-title', customTitle: name, sessionId: sid })
    + rec({ type: 'agent-name', agentName: name, sessionId: sid })
    + rec({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid, timestamp: now(),
      content: `<command-name>/rename</command-name>\n            <command-message>rename</command-message>\n            <command-args>${name}</command-args>` })
    + rec({ type: 'system', subtype: 'local_command', level: 'info', isMeta: false, sessionId: sid, timestamp: now(),
      content: `<local-command-stdout>Session renamed to: ${name}</local-command-stdout>`, commandRun: { command: 'rename', args: name } })
    + rec({ type: 'user', isMeta: true, promptId: crypto.randomUUID(), sessionId: sid, timestamp: now(),
      message: { role: 'user', content: `<system-reminder>\nThe user named this session "${name}". This may indicate the session's focus or intent.\n</system-reminder>` } });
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

async function createViaRoute(suffix) {
  const name = `${PFX}-${suffix}`;
  const r = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name, cwd: tmp }) });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  return name;
}
const composerUp = (name) => until(() => /❯/.test(tmux(['capture-pane', '-p', '-t', `=${name}:`])), 8_000, 100);
async function readySession(suffix, { busy = false } = {}) {
  const name = await createViaRoute(suffix);
  assert.ok(await composerUp(name), `${name}: the stand-in never drew its composer`);
  const sid = crypto.randomUUID();
  const file = newTranscript(sid, busy
    ? rec({ type: 'user', message: { role: 'user', content: 'refactor the parser' }, sessionId: sid, cwd: tmp, timestamp: now() })
    : finishedTurn(sid));
  writeState(name, busy ? 'running' : 'idle', sid, file);
  return { name, sid, file };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'd13c-routes-'));
  home = path.join(tmp, 'home');
  stateDir = path.join(tmp, 'state');
  for (const d of [home, path.join(tmp, 'data'), stateDir, path.join(home, '.claude'), path.join(tmp, 'claude')]) fs.mkdirSync(d, { recursive: true });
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
    + `export HG_FAKE_CLAUDE_OUT="${tmp}/$name.submitted"\n`
    + `export HG_FAKE_CLAUDE_ARGV_OUT="${tmp}/$name.argv"\n`
    + `exec ${process.execPath} ${path.join(tmp, 'claude', 'cli.js')} "$@"\n`, { mode: 0o755 });
  // The daemon reads the Claude Code version off the install beside the binary.
  fs.writeFileSync(path.join(binDir, 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: '2.1.316' }));
  PORT = await freePortInBlock(13300, PORT, 25);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const env = daemonEnv = {
    ...process.env,
    PATH: `${binDir}:${process.env.PATH}`,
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
    HUGINN_APPD_TELEGRAM_SCRIPT: path.join(tmp, 'tg.sh'),
    HUGINN_APPD_PRESSURE_FILE: path.join(tmp, 'pressure'),
    HUGINN_APPD_CYCLE_ON_DEPLOY: '0',
    HG_FAKE_CLAUDE_BOOT_MS: '500',
    HG_FAKE_CLAUDE_BANNER_MS: '300',
  };
  delete env.TMUX; delete env.TMUX_PANE;
  execFileSync('tmux', ['-L', TMUX_SOCK, 'start-server', ';', 'set-option', '-g', 'exit-empty', 'off'], { env });
  logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'a');
  const saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [DAEMON], { env, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => fs.readFileSync(logFile).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const own = await api('/v1/sessions');
  if (own.status === 401) throw new Error(`port ${PORT} is held by another huginn-appd (ss -ltnp | grep ${PORT})`);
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

test('control: the create route launches exactly one --name, the session name; an idle rename is typed as /rename <new>', async () => {
  const { name } = await readySession('ok');
  assert.deepEqual(argvLines(name)[0], ['--name', name]);
  const to = `${PFX}-ok2`;
  const r = await rename(name, to);
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.addressQueued, true);
  assert.ok(await until(() => submitted(name).includes(`/rename ${to}`), 10_000), `not delivered:\n${drops()}`);
});

test('two renames in a row: after the first /rename lands, the second is delivered too, so the final name wins', async () => {
  const { name: a, sid, file } = await readySession('r3a');
  const b = `${PFX}-r3b`;
  const c = `${PFX}-r3c`;
  const r1 = await rename(a, b);
  assert.equal(r1.body && r1.body.addressQueued, true, JSON.stringify(r1.body));
  assert.ok(await until(() => submitted(a).includes(`/rename ${b}`), 10_000), `first not delivered:\n${drops()}`);
  // Claude Code records it as 2.1.322 does; no turn runs, no Stop hook fires.
  fs.appendFileSync(file, renameRecords(sid, b));
  const r2 = await rename(b, c);
  assert.equal(r2.body && r2.body.addressQueued, true, JSON.stringify(r2.body));
  const got = await until(() => submitted(a).includes(`/rename ${c}`), 15_000);
  const ty = await api(`/v1/sessions/${c}/typing`);
  assert.ok(got, `the session is idle and /rename ${c} is still held: ${JSON.stringify(ty.body)}\n${drops()}`);
});

test('a /rename held behind a busy turn is still delivered when the person also speaks in that turn', async () => {
  const { name: a, sid, file } = await readySession('r4a', { busy: true });
  const b = `${PFX}-r4b`;
  const r = await rename(a, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  await wait(1500);
  assert.ok(!submitted(a).includes('/rename'), 'held while the turn runs (never typed mid-turn)');
  // The person types a follow-up into the running turn; then the turn ends.
  fs.appendFileSync(file, rec({ type: 'user', message: { role: 'user', content: 'and keep the old API' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 4000, sessionId: sid, timestamp: now() }));
  writeState(b, 'idle', sid, file);
  const got = await until(() => submitted(a).includes(`/rename ${b}`), 15_000);
  assert.ok(got, `the address never followed the rename:\n${drops()}`);
});

test('an old huginn name of the session is never its description', async () => {
  // alpha -> beta while Claude runs: the queued `/rename beta` lands and Claude
  // Code writes custom-title.json beside the transcript. Claude then quits; beta
  // -> gamma is not queued (a shell in the pane). The next huginn launch,
  // `--resume <id> --name gamma`, records custom-title gamma and leaves
  // custom-title.json saying beta (measured, 2.1.322). beta was never a title
  // anybody gave the session: it was its own name.
  const { name: a, sid, file } = await readySession('r5a');
  const b = `${PFX}-r5b`;
  const c = `${PFX}-r5c`;
  const r1 = await rename(a, b);
  assert.equal(r1.body && r1.body.addressQueued, true, JSON.stringify(r1.body));
  assert.ok(await until(() => submitted(a).includes(`/rename ${b}`), 10_000), `not delivered:\n${drops()}`);
  const side = file.slice(0, -'.jsonl'.length);
  fs.mkdirSync(side, { recursive: true });
  fs.writeFileSync(path.join(side, 'custom-title.json'), JSON.stringify({ customTitle: b }));
  fs.appendFileSync(file, rec({ type: 'custom-title', customTitle: b, sessionId: sid }) + rec({ type: 'agent-name', agentName: b, sessionId: sid }));
  tmux(['send-keys', '-t', `=${b}:`, '/exit', 'Enter']);
  const shell = await until(() => /^(ba|da)?sh$/.test(tmux(['display-message', '-p', '-t', `=${b}:`, '#{pane_current_command}'])), 8_000);
  assert.ok(shell, 'the stand-in quit to the shell');
  const r2 = await rename(b, c);
  assert.equal(r2.status, 200, JSON.stringify(r2.body));
  assert.equal(r2.body.addressQueued, false, 'nothing typed into a shell');
  fs.appendFileSync(file, rec({ type: 'custom-title', customTitle: c, sessionId: sid }) + rec({ type: 'agent-name', agentName: c, sessionId: sid }));
  writeState(c, 'idle', sid, file);
  const row = await until(async () => ((await api('/v1/sessions?preview=1')).body.sessions || []).find((x) => x.name === c && x.title), 8_000);
  assert.ok(row, 'the row and its title');
  assert.notEqual(row.title, b, `the description is the session's own former name: ${JSON.stringify({ title: row.title, peerName: row.peerName })}`);
});
