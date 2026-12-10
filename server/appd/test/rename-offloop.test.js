'use strict';
// THE /rename CHECKS' REGISTRY READS, OFF THE MAIN THREAD AND BOUNDED (Train K).
//
// queueAddressRename (the rename route) and queuedRenameOvertaken (the check
// made the moment before a queued `/rename` is typed) read Claude Code's
// session registry fresh, on libuv's pool. When no read comes back within its
// bound (a disk that hangs), nothing is typed and nothing is recorded: the
// route queues no `/rename` and records no address, and a queued `/rename` is
// held, neither typed nor let go, and asked again on the next pass.
//
// Real daemon, private tmux, a fake `claude` (the harness of
// routes-rename-overtaken-checks.test.js); HOME, state, data and CLAUDE_DIR are
// scratch. One more seam, in the DAEMON only: a `--require` preload that holds
// every fs.promises.readdir of <CLAUDE_DIR>/sessions while the file `hang`
// exists, logs it, and lets it go once that file is gone. A synchronous read is
// never held, so a check still made on the main thread does not see the hang.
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

// PORT ALLOCATION: 19460 + pid%20 -> 19460-19479, the first free one of the block (daemon-port.js).
let PORT = 19460 + (process.pid % 20);
let BASE = '';
const PFX = `rof-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
let tmp, home, stateDir, binDir, token, daemon, logFile, claudeDir, sessionsDir, hangFile, heldLog;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const tmux = (args, opts = {}) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', ...opts }).trim();
const submitted = (launched) => readOr(path.join(tmp, `${launched}.submitted`));
const renamesOf = (launched, to) => submitted(launched).split('\n').filter((l) => l.trim() === `/rename ${to}`).length;
const journal = () => readOr(logFile).split('\n').filter((l) => /dropped|rename:|typing:|registry:/.test(l)).slice(-40).join('\n');
const notTyped = (to) => readOr(logFile).includes(`rename: ${to}: the queued /rename ${to} is not typed`);
/** Registry listings the seam held, one line each: "<ms> <caller>". */
const held = () => readOr(heldLog).split('\n').filter(Boolean);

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
const queued = async (name) => { const r = await api(`/v1/sessions/${name}/typing`); return r.body ? r.body.queued : -1; };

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
const registry = () => { try { return JSON.parse(readOr(path.join(tmp, 'data', 'active-sessions.json'))).sessions || {}; } catch { return {}; } };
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
  const up = await until(() => /❯/.test(tmux(['capture-pane', '-p', '-t', `=${name}:`])), 8_000, 100);
  assert.ok(up, `${name}: the stand-in never drew its composer`);
  const sid = crypto.randomUUID();
  const file = newTranscript(sid);
  writeState(name, 'idle', sid, file);
  return { name, sid, file };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'rof-'));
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
  PORT = await freePortInBlock(19460, PORT);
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

test('the rename route with no registry read back in time: no /rename queued, no address recorded, nothing typed', async () => {
  const a = await readySession('a1');
  nativeRow('a1row', a.sid, a.name);
  const to = `${PFX}-a1x`;
  fs.writeFileSync(hangFile, '');
  let r;
  try {
    r = await rename(a.name, to);
  } finally { fs.rmSync(hangFile, { force: true }); }
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.ok(held().length >= 1, 'no registry listing was held: the seam never saw a read on the pool');
  assert.equal(r.body && r.body.addressQueued, false, `a /rename was queued with no registry read:\n${JSON.stringify(r.body)}\n${journal()}`);
  assert.match(readOr(logFile), new RegExp(`rename: ${to}: no registry read came back in time; /rename not queued, nothing recorded`), journal());
  const entry = registry()[to];
  assert.ok(!(entry && entry.address), `an address was recorded with no registry read: ${JSON.stringify(entry && entry.address)}`);
  assert.equal(await queued(to), 0, 'something is queued on the renamed session');
  assert.equal(renamesOf(a.name, to), 0, `typed /rename ${to}:\n${journal()}`);
});

test('a queued /rename whose check gets no registry read back is held, never typed nor let go, and goes once a read comes back', async () => {
  const t = await readySession('b1');
  nativeRow('b1row', t.sid, t.name);
  startTurn(t);
  writeState(t.name, 'running', t.sid, t.file);
  const b = `${PFX}-b1b`;
  const r = await rename(t.name, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.equal(await queued(b), 1, 'the /rename is not the one queued entry');
  const heldLine = `rename: ${b}: the queued /rename ${b} is held: no registry read came back in time`;
  fs.writeFileSync(hangFile, '');
  try {
    // The turn ends while no read comes back: the gate opens, the check has nothing to go on.
    endTurn(t, b);
    await until(() => readOr(logFile).includes(heldLine) || renamesOf(t.name, b) > 0 || notTyped(b), 30_000);
    assert.equal(renamesOf(t.name, b), 0, `typed with no registry read:\n${journal()}`);
    assert.ok(!notTyped(b), `let go with no registry read:\n${journal()}`);
    assert.ok(readOr(logFile).includes(heldLine), `never held for want of a read:\n${journal()}`);
    assert.ok(held().length >= 1, 'no registry listing was held: the seam never saw a read on the pool');
    await wait(3_000);   // passes with the gate open and still no read: none may type or let it go
    assert.equal(renamesOf(t.name, b), 0, `typed with no registry read:\n${journal()}`);
    assert.ok(!notTyped(b), `let go with no registry read:\n${journal()}`);
    assert.equal(await queued(b), 1, 'the held /rename left the queue');
  } finally { fs.rmSync(hangFile, { force: true }); }
  // A read comes back: asked again, Claude Code is still the old name, so it is typed, once.
  assert.ok(await until(() => renamesOf(t.name, b) >= 1, 20_000), `the held /rename never went once a read came back:\n${journal()}`);
  assert.ok(await until(async () => (await queued(b)) === 0, 10_000), 'the /rename never left the queue');
  assert.equal(renamesOf(t.name, b), 1, `/rename ${b} typed more than once:\n${journal()}`);
  assert.ok(!notTyped(b), journal());
});
