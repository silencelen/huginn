'use strict';
// A NAME TYPED BY HAND STANDS, AND A WISH NEVER REACHES A SESSION MADE AGAIN (Train K, hostile check).
//
// A rename whose registry read got nothing back in time is kept as a wish (in
// memory and, since the third /rename round, on its registry entry as
// addressWish). Asked again once reads come back, it applies the address rule
// (session-names addressStep): a name that is neither the name the session had
// at the rename, the wanted name, nor one of the daemon's own names for the
// session, typed by a person, stands. The daemon's own names include the
// session's earlier tmux names (the rename route records the old name), so a
// person who gives a session its earlier name back by hand, in Claude Code, while
// the wish waits, has that name typed over.
//
// Harness of rename-pump-confirm.test.js: real daemon, private tmux, a fake
// `claude`; HOME, state, data and CLAUDE_DIR are scratch. One seam, in the DAEMON
// only: a `--require` preload that holds every fs.promises.readdir of
// <CLAUDE_DIR>/sessions while the file `hang` exists, and lets it go once it is gone.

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

// PORT ALLOCATION: 19620 + pid%20 -> 19620-19639, the first free one of the block (daemon-port.js).
let PORT = 19620 + (process.pid % 20);
let BASE = '';
const PFX = `rfc-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
let tmp, home, stateDir, binDir, token, daemon, logFile, claudeDir, sessionsDir, hangFile, heldLog;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const tmux = (args, opts = {}) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', ...opts }).trim();
const submitted = (launched) => readOr(path.join(tmp, `${launched}.submitted`));
const typedLines = (launched) => submitted(launched).split('\n').map((l) => l.trim()).filter(Boolean);
const linesOf = (launched, text) => typedLines(launched).filter((l) => l === text).length;
const journal = () => readOr(logFile).split('\n').filter((l) => /dropped|rename:|typing:|registry:/.test(l)).slice(-40).join('\n');
/** The daemon's registry entry for a name (active-sessions.json), or null. */
function regEntry(name) {
  try {
    const o = JSON.parse(readOr(path.join(tmp, 'data', 'active-sessions.json'), '{}'));
    return (o && o.sessions && o.sessions[name]) || null;
  } catch { return null; }
}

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
/** Claude Code's peer-registry row for one session; a name typed by hand there has nameSource "user". */
function nativeRow(key, sid, liveName) {
  fs.writeFileSync(path.join(sessionsDir, `${key}.json`), JSON.stringify({
    pid: process.pid, sessionId: sid, cwd: tmp, startedAt: Date.now() - 60_000, kind: 'interactive',
    entrypoint: 'cli', name: liveName, nameSource: 'user',
  }));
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

let daemonEnv = null;
/** Starts the daemon (again, for a restart) on the same port, data and tmux server. */
async function startDaemon() {
  const since = readOr(logFile).length;
  const logFd = fs.openSync(logFile, 'a');
  // The isolating keys are named on this start itself (the isolation guard reads each start's own env), and a start
  // before the setup filled daemonEnv throws here instead of inheriting this process's environment.
  daemon = spawn(process.execPath, [DAEMON], {
    env: { ...daemonEnv, HUGINN_APPD_CLAUDE_DIR: daemonEnv.HUGINN_APPD_CLAUDE_DIR, HUGINN_USAGE_CCUSAGE: '0' },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
  await ownDaemon(daemon, () => readOr(logFile).slice(since), PORT);
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
}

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

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'rfc-'));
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
    "  try { append(OUT, Date.now() + ' held\\n'); } catch { /* best effort */ }",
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
  PORT = await freePortInBlock(19620, PORT);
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
  daemonEnv = env;
  await startDaemon();
});

after(async () => {
  if (hangFile) fs.rmSync(hangFile, { force: true });
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('1 FINDING: a rename kept as a wish, then the person gives the session its earlier name back by hand: once reads come back that name stands, the wish never types the /rename over it', async () => {
  const t = await readySession('f1');
  nativeRow('f1row', t.sid, t.name);
  const b = `${PFX}-f1b`;
  const c = `${PFX}-f1c`;
  // A first rename with reads coming back: Claude Code follows, and the address closes.
  const r1 = await rename(t.name, b);
  assert.equal(r1.status, 200, JSON.stringify(r1.body));
  assert.ok(await until(() => linesOf(t.name, `/rename ${b}`) === 1, 20_000), `the first /rename was never typed:\n${journal()}`);
  nativeRow('f1row', t.sid, b);
  assert.ok(await until(() => { const e = regEntry(b); return e && !e.address; }, 10_000),
    `the first address never closed on a read of "${b}": ${JSON.stringify(regEntry(b))}\n${journal()}`);
  const slash = `/rename ${c}`;
  fs.writeFileSync(hangFile, '');
  try {
    const r2 = await rename(b, c);
    assert.equal(r2.status, 200, JSON.stringify(r2.body));
    assert.equal(r2.body && r2.body.addressQueued, false, `a registry read came back: ${JSON.stringify(r2.body)}`);
    // Reads still stuck: the person names the session by hand, with the name it had first.
    nativeRow('f1row', t.sid, t.name);
    await wait(1_000);
    assert.equal(linesOf(t.name, slash), 0, `typed with no registry read:\n${journal()}`);
  } finally { fs.rmSync(hangFile, { force: true }); }
  await until(() => linesOf(t.name, slash) >= 1 || readOr(logFile).includes(`rename: ${c}: Claude Code was named "${t.name}" by hand`), 15_000);
  await wait(budget(1_500));
  assert.equal(linesOf(t.name, slash), 0,
    `${slash} typed over "${t.name}", the name the person gave back by hand while the wish waited (one of the daemon's own earlier names):\n${journal()}`);
  assert.equal(await queued(c), 0, `a /rename over the name typed by hand is still queued:\n${journal()}`);
});

test('2 GUARD: a rename kept as a wish on its registry entry, the daemon stops, the session ends and one is made again under its name by hand: after the restart the wish is let go and no /rename reaches the new session', async () => {
  const t = await readySession('f2');
  nativeRow('f2row', t.sid, t.name);
  const b = `${PFX}-f2b`;
  const slash = `/rename ${b}`;
  fs.writeFileSync(hangFile, '');
  try {
    const r = await rename(t.name, b);
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.equal(r.body && r.body.addressQueued, false, `a registry read came back: ${JSON.stringify(r.body)}`);
    assert.ok(await until(() => { const e = regEntry(b); return e && e.addressWish; }, 5_000),
      `the wish was not kept on its registry entry: ${JSON.stringify(regEntry(b))}`);
    await reap(daemon);
  } finally { fs.rmSync(hangFile, { force: true }); }
  // While the daemon is down the session ends, and one is made again under its name by hand.
  tmux(['kill-session', '-t', `=${b}`]);
  await wait(1_200); // tmux births are whole seconds
  // The tests' stand-in by its path: the shell tmux starts this command in does not keep the
  // stand-in's directory first on PATH, so a bare `claude` ran whatever claude was installed (on a
  // machine with none, the session ended at once), and only the stand-in records what is typed.
  tmux(['new-session', '-d', '-s', b, '-c', tmp, path.join(binDir, 'claude')]);
  assert.ok(await until(() => /❯/.test(tmux(['capture-pane', '-p', '-t', `=${b}:`])), 8_000, 100), 'the new session never drew its composer');
  await startDaemon();
  assert.ok(await until(() => { const e = regEntry(b); return !e || !e.addressWish; }, 15_000),
    `the ended session's wish is still on the registry entry of the one made again: ${JSON.stringify(regEntry(b))}\n${journal()}`);
  await wait(budget(2_000));
  assert.equal(linesOf(b, slash), 0, `${slash} typed into the session made again under the name:\n${journal()}`);
  assert.equal(await queued(b), 0, `a /rename for the ended session is queued in the new one:\n${journal()}`);
});

function startTurn(t, text = 'refactor the parser') {
  fs.appendFileSync(t.file, rec({ type: 'user', message: { role: 'user', content: text }, sessionId: t.sid, cwd: tmp, timestamp: now() }));
}
function endTurn(t, name) {
  fs.appendFileSync(t.file, rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' }, sessionId: t.sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 4000, sessionId: t.sid, timestamp: now() }));
  writeState(name, 'idle', t.sid, t.file);
}

test('3 GUARD: a wish asked again and queued behind a turn, then a name typed by hand between its read and its paste: that name stands, the /rename is never typed', async () => {
  const t = await readySession('f3');
  nativeRow('f3row', t.sid, t.name);
  const b = `${PFX}-f3b`;
  const slash = `/rename ${b}`;
  const mine = `${PFX}-f3-mine`;
  fs.writeFileSync(hangFile, '');
  try {
    const r = await rename(t.name, b);
    assert.equal(r.status, 200, JSON.stringify(r.body));
    assert.equal(r.body && r.body.addressQueued, false, `a registry read came back: ${JSON.stringify(r.body)}`);
    // A turn starts: what is queued from here waits for its end.
    startTurn(t);
    writeState(b, 'running', t.sid, t.file);
  } finally { fs.rmSync(hangFile, { force: true }); }
  // Reads are back: the wish is asked again, its read sees the name it had, and its /rename waits behind the turn.
  assert.ok(await until(() => readOr(logFile).includes(`rename: ${b}: ${slash} queued`), 15_000), `the wish was never asked again and queued:\n${journal()}`);
  assert.equal(linesOf(t.name, slash), 0, `typed during the turn:\n${journal()}`);
  // Between that read and the paste, the person names the session by hand.
  nativeRow('f3row', t.sid, mine);
  await wait(budget(1_000));
  endTurn(t, b);
  const stands = `rename: ${b}: the queued ${slash} is not typed: Claude Code was named "${mine}" by hand; that name stands`;
  await until(() => linesOf(t.name, slash) >= 1 || readOr(logFile).includes(stands), 15_000);
  await wait(budget(1_500));
  assert.equal(linesOf(t.name, slash), 0, `${slash} typed over "${mine}", typed by hand between the wish's read and its paste:\n${journal()}`);
  assert.ok(readOr(logFile).includes(stands), `the paste never checked the name typed by hand:\n${journal()}`);
  assert.equal(await queued(b), 0, `a /rename over the name typed by hand is still queued:\n${journal()}`);
});
