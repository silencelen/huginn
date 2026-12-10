'use strict';
// HOSTILE CHECKS OF THE /rename REGISTRY READS MOVED OFF THE MAIN THREAD (Train K).
//
// queuedRenameOvertaken now reads Claude Code's session registry on libuv's pool:
// an await between the pump's gate (checkGates: the turn, the box, a dialog) and
// the paste, up to NATIVE_REGISTRY_STUCK_MS long. queueAddressRename reads the
// same way, and with no read back in time records and queues nothing. Each test
// says whether it is a FINDING (red on the change it checks) or a GUARD (green,
// and must stay green).
//
//   1 FINDING  a draft typed into the box while the check's read is out: the
//              /rename is pasted into it, by the gate read before the await.
//   2 FINDING  a turn that starts while the check's read is out: the /rename is
//              typed into the running turn, by the same stale gate.
//   3 FINDING  a rename made while the read hangs: nothing recorded, nothing
//              queued, nothing retried, so Claude Code keeps its old name once
//              reads come back (3.30.3 read late, recorded, and typed it).
//   4 FINDING  a /rename held for want of a read, then the session renamed
//              again while reads still hang: the second rename's route answers
//              null before it lets the older /rename go, so the older name is
//              typed once reads come back, and the new one never is.
//
// Real daemon, private tmux, a fake `claude` (the harness of
// rename-offloop.test.js); HOME, state, data and CLAUDE_DIR are scratch. The
// seam, in the DAEMON only: a `--require` preload that holds every
// fs.promises.readdir of <CLAUDE_DIR>/sessions while the file `hang` exists,
// logs it ("<ms> <caller>"), and lets it go once that file is gone. A `hang`
// that names a caller (`overtaken`) holds only that caller's listings.
require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
require('./retry-fetch');
const { budget } = require('./load-budget');
const { freePortInBlock, ownDaemon } = require('./daemon-port');

// PORT ALLOCATION: 19500 + pid%20 -> 19500-19519, the first free one of the block (daemon-port.js).
let PORT = 19500 + (process.pid % 20);
let BASE = '';
const PFX = `rofc-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const DRAFT = 'half a thought about the par';
let tmp, home, stateDir, binDir, token, daemon, logFile, claudeDir, sessionsDir, hangFile, heldLog;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const tmux = (args, opts = {}) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', ...opts }).trim();
const paneText = (name) => { try { return tmux(['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; } };
const submitted = (launched) => readOr(path.join(tmp, `${launched}.submitted`));
const renamesOf = (launched, to) => submitted(launched).split('\n').filter((l) => l.trim() === `/rename ${to}`).length;
const renameLines = (launched) => submitted(launched).split('\n').map((l) => l.trim()).filter((l) => l.includes('/rename '));
const journal = () => readOr(logFile).split('\n').filter((l) => /dropped|rename:|typing:|registry:/.test(l)).slice(-40).join('\n');
/** Registry listings the seam held, one line each: "<ms> <caller>". */
const held = () => readOr(heldLog).split('\n').filter(Boolean);
const heldSince = (mark, who) => held().slice(mark).some((l) => l.endsWith(` ${who}`));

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
function newTranscript(sid) {
  const dir = path.join(home, '.claude', 'projects', tmp.replace(/\//g, '-'));
  fs.mkdirSync(dir, { recursive: true });
  const file = path.join(dir, `${sid}.jsonl`);
  fs.writeFileSync(file, rec({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid, timestamp: now() }));
  return file;
}
function writeState(name, state, sid, transcript) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state, sessionId: sid, transcript, cwd: tmp, ts: Date.now() }));
}
/** Claude Code's peer-registry row for one session (the pid in it is this live process). */
function nativeRow(key, sid, liveName) {
  fs.writeFileSync(path.join(sessionsDir, `${key}.json`), JSON.stringify({
    pid: process.pid, sessionId: sid, cwd: tmp, startedAt: Date.now() - 60_000, kind: 'interactive',
    entrypoint: 'cli', name: liveName, nameSource: 'user',
  }));
}
function startTurn(t) {
  fs.appendFileSync(t.file, rec({ type: 'user', message: { role: 'user', content: 'refactor the parser' }, sessionId: t.sid, cwd: tmp, timestamp: now() }));
}
function endTurn(t, name) {
  fs.appendFileSync(t.file, rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' }, sessionId: t.sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 4000, sessionId: t.sid, timestamp: now() }));
  writeState(name, 'idle', t.sid, t.file);
}

async function readySession(suffix) {
  const name = `${PFX}-${suffix}`;
  const r = await api('/v1/sessions', { method: 'POST', body: JSON.stringify({ name, cwd: tmp }) });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  const up = await until(() => /❯/.test(paneText(name)), 8_000, 100);
  assert.ok(up, `${name}: the stand-in never drew its composer`);
  const sid = crypto.randomUUID();
  const file = newTranscript(sid);
  writeState(name, 'idle', sid, file);
  return { name, sid, file };
}

/**
 * An idle session with a bare box is renamed while only the pump's own check
 * reads are held (the route's read goes through): the /rename is queued, and
 * its first pass reads the gate (the turn over, the box bare) and then waits in
 * its registry read. Returns once the seam holds that read. The caller removes
 * `hang` (in a finally) well inside that read's own bound (5 s).
 */
async function inTheRead(suffix) {
  const t = await readySession(suffix);
  nativeRow(`${suffix}row`, t.sid, t.name);
  const b = `${PFX}-${suffix}b`;
  const mark = held().length;
  fs.writeFileSync(hangFile, 'overtaken');
  const r = await rename(t.name, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  await until(() => heldSince(mark, 'overtaken') || renameLines(t.name).length > 0, 15_000);
  assert.equal(renameLines(t.name).length, 0, `typed before its check's read was held:\n${journal()}`);
  assert.ok(heldSince(mark, 'overtaken'), `the pump's check never reached its registry read:\n${journal()}`);
  return { t, b, heldAt: Date.now() };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'rofc-'));
  home = path.join(tmp, 'home');
  stateDir = path.join(tmp, 'state');
  claudeDir = path.join(home, '.claude');
  sessionsDir = path.join(claudeDir, 'sessions');
  for (const d of [home, path.join(tmp, 'data'), stateDir, claudeDir, sessionsDir, path.join(tmp, 'claude')]) fs.mkdirSync(d, { recursive: true });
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
  fs.writeFileSync(path.join(binDir, 'package.json'), JSON.stringify({ name: '@anthropic-ai/claude-code', version: '2.1.316' }));
  // The seam: a registry listing on libuv's pool waits while `hang` exists.
  hangFile = path.join(tmp, 'hang');
  heldLog = path.join(tmp, 'held.log');
  fs.writeFileSync(path.join(tmp, 'hang-reads.js'), [
    "'use strict';",
    "const fs = require('node:fs');",
    `const DIR = ${JSON.stringify(sessionsDir)};`,
    `const GATE = ${JSON.stringify(hangFile)};`,
    `const OUT = ${JSON.stringify(heldLog)};`,
    'const orig = fs.promises.readdir;',
    'const exists = fs.existsSync;',
    'const append = fs.appendFileSync;',
    'fs.promises.readdir = function readdirHeld(p, ...rest) {',
    '  if (String(p) !== DIR || !exists(GATE)) return orig.call(this, p, ...rest);',
    '  const limit = Error.stackTraceLimit;',
    '  Error.stackTraceLimit = 50;',
    "  const st = String(new Error().stack || '');",
    '  Error.stackTraceLimit = limit;',
    "  const who = st.includes('queuedRenameOvertaken') ? 'overtaken' : st.includes('queueAddressRename') ? 'queue' : 'other';",
    "  let only = '';",
    "  try { only = fs.readFileSync(GATE, 'utf8').trim(); } catch { /* gone meanwhile */ }",
    '  if (only && only !== who) return orig.call(this, p, ...rest);',
    "  try { append(OUT, Date.now() + ' ' + who + '\\n'); } catch { /* best effort */ }",
    '  return new Promise((resolve, reject) => {',
    '    const poll = setInterval(() => {',
    '      if (exists(GATE)) return;',
    '      clearInterval(poll);',
    '      orig.call(fs.promises, p, ...rest).then(resolve, reject);',
    '    }, 50);',
    '  });',
    '};',
    '',
  ].join('\n'));
  PORT = await freePortInBlock(19500, PORT);
  BASE = `http://127.0.0.1:${PORT}`;
  const env = {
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
    HG_FAKE_CLAUDE_BOOT_MS: '500',
    HG_FAKE_CLAUDE_BANNER_MS: '300',
  };
  delete env.TMUX; delete env.TMUX_PANE;
  const serverEnv = { ...env };
  delete serverEnv.NODE_OPTIONS;
  env.NODE_OPTIONS = `--require ${path.join(tmp, 'hang-reads.js')}`;
  execFileSync('tmux', ['-L', TMUX_SOCK, 'start-server', ';', 'set-option', '-g', 'exit-empty', 'off'], { env: serverEnv });
  logFile = path.join(tmp, 'daemon.log');
  const logFd = fs.openSync(logFile, 'a');
  daemon = spawn(process.execPath, [DAEMON], { env, stdio: ['ignore', logFd, logFd] });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(logFile), PORT);
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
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
  if (hangFile) fs.rmSync(hangFile, { force: true });
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('1 FINDING: a draft typed into the box while the queued /rename\'s registry read is out is not pasted into or submitted', async (tt) => {
  let s;
  try {
    s = await inTheRead('d1');
    tmux(['send-keys', '-t', `=${s.b}:`, '-l', DRAFT]);
    assert.ok(await until(() => paneText(s.b).includes(DRAFT), 5_000), `the draft never showed in the pane:\n${paneText(s.b)}`);
  } finally { fs.rmSync(hangFile, { force: true }); }
  tt.diagnostic(`read let go ${Date.now() - s.heldAt} ms after it was seen held`);
  const merged = () => submitted(s.t.name).includes(DRAFT) || paneText(s.b).includes(`${DRAFT}/rename`);
  await until(merged, 8_000);
  assert.ok(!merged(), `the /rename went into the person's draft: submitted ${JSON.stringify(renameLines(s.t.name))}\npane:\n${paneText(s.b)}\n${journal()}`);
  // The draft is the person's: once it is gone, the /rename goes, once.
  tmux(['send-keys', '-t', `=${s.b}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(s.t.name, s.b) >= 1, 20_000), `the /rename never went once the box was bare:\n${journal()}`);
  assert.equal(renamesOf(s.t.name, s.b), 1, journal());
});

test('2 FINDING: a turn that starts while the queued /rename\'s registry read is out holds it: never typed into that turn', async (tt) => {
  let s;
  try {
    s = await inTheRead('f1');
    startTurn(s.t);
    writeState(s.b, 'running', s.t.sid, s.t.file);
  } finally { fs.rmSync(hangFile, { force: true }); }
  tt.diagnostic(`read let go ${Date.now() - s.heldAt} ms after it was seen held`);
  await until(() => renamesOf(s.t.name, s.b) > 0, 6_000);
  assert.equal(renamesOf(s.t.name, s.b), 0, `typed into the turn that started during its registry read:\n${journal()}`);
  endTurn(s.t, s.b);
  assert.ok(await until(() => renamesOf(s.t.name, s.b) >= 1, 20_000), `never typed after the turn ended:\n${journal()}`);
  assert.equal(renamesOf(s.t.name, s.b), 1, journal());
});

test('3 FINDING: a rename made while the registry read hangs: Claude Code\'s own name follows once reads come back', async () => {
  const t = await readySession('e1');
  nativeRow('e1row', t.sid, t.name);
  const to = `${PFX}-e1x`;
  fs.writeFileSync(hangFile, '');
  let r;
  try { r = await rename(t.name, to); } finally { fs.rmSync(hangFile, { force: true }); }
  assert.equal(r.status, 200, JSON.stringify(r.body));
  // 3.30.3 read synchronously: late on a slow disk, but it recorded the name and queued the /rename.
  await until(() => renamesOf(t.name, to) >= 1, 15_000);
  assert.equal(renamesOf(t.name, to), 1,
    `Claude Code kept its old name (addressQueued ${r.body && r.body.addressQueued}; nothing recorded, nothing retried):\n${journal()}`);
});

test('4 FINDING: a /rename held for want of a read, then the session renamed again: the newer name is the one typed last', async () => {
  const t = await readySession('g1');
  nativeRow('g1row', t.sid, t.name);
  startTurn(t);
  writeState(t.name, 'running', t.sid, t.file);
  const b = `${PFX}-g1b`;
  const c = `${PFX}-g1c`;
  const r1 = await rename(t.name, b);
  assert.equal(r1.body && r1.body.addressQueued, true, JSON.stringify(r1.body));
  const heldLine = `rename: ${b}: the queued /rename ${b} is held: no registry read came back in time`;
  let r2;
  fs.writeFileSync(hangFile, '');
  try {
    endTurn(t, b);
    assert.ok(await until(() => readOr(logFile).includes(heldLine), 30_000), `never held for want of a read:\n${journal()}`);
    r2 = await rename(b, c);
  } finally { fs.rmSync(hangFile, { force: true }); }
  assert.equal(r2.status, 200, JSON.stringify(r2.body));
  const last = () => renameLines(t.name).pop();
  await until(() => last() === `/rename ${c}`, 15_000);
  assert.equal(last(), `/rename ${c}`,
    `the session is ${c}; typed into it: ${JSON.stringify(renameLines(t.name))} (second rename addressQueued ${r2.body && r2.body.addressQueued}):\n${journal()}`);
});
