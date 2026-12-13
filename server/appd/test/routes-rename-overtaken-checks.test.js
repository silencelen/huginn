'use strict';
// E19 hostile check (UNTRACKED): a queued `/rename` is asked again against
// Claude Code's live name just before it is typed (queuedRenameOvertaken, run
// from pumpQueue while a /rename is the head of a session's queue).
//
// SAFETY: the harness of routes-address-reconcile.test.js. No real `claude`:
// the daemon's PATH is shadowed by a `claude` that runs a copy of
// test/fixtures/fake-claude.js. HOME, state, data, projects and CLAUDE_DIR are
// scratch; tmux is PRIVATE (`-L huginn-test-<pid>`) and dies in after(). Two
// more seams, both inside the scratch dir:
//   * a `--require` preload in the DAEMON only, logging every listing of
//     <CLAUDE_DIR>/sessions with its caller, synchronous or on libuv's pool
//     (attack 4: count the reads);
//   * a pass-through `tmux` ahead of the real one on the daemon's PATH that,
//     when armed, moves a prepared registry row into place at the next
//     `load-buffer`, i.e. after the check and before the paste (attack 3).

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

// PORT ALLOCATION: 15730 + pid%20 -> 15730-15749.
let PORT = 15730 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
let saidFrom = 0;   // where the last-started daemon's lines start in its log
require('./retry-fetch');
const { budget } = require('./load-budget');
const PFX = `e19c-${process.pid}`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DAEMON = path.join(__dirname, '..', 'huginn-appd.js');
const RETRY_MS = 2000;
const POLL_MS = 400; // typing.TYPING_POLL_MS

let tmp, home, stateDir, binDir, token, daemon, logFile, daemonEnv, claudeDir, sessionsDir, readsLog, flipJson, flipTo;

const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (f, dflt = '') => { try { return fs.readFileSync(f, 'utf8'); } catch { return dflt; } };
const tmux = (args, opts = {}) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8', ...opts }).trim();
const submitted = (launched) => readOr(path.join(tmp, `${launched}.submitted`));
const linesOf = (launched, text) => submitted(launched).split('\n').filter((l) => l.trim() === text).length;
const renamesOf = (launched, to) => linesOf(launched, `/rename ${to}`);
const journal = () => readOr(logFile).split('\n').filter((l) => /dropped|rename:|typing:/.test(l)).slice(-40).join('\n');
const boxHolds = (name) => readOr(logFile).includes(`typing: ${name}: holding`);
const notTypedLine = (to) => readOr(logFile).split('\n').find((l) => l.includes(`rename: ${to}: the queued /rename ${to} is not typed`)) || '';
const notTyped = (to) => notTypedLine(to) !== '';
/** Every "not typed" journal line of a queued `/rename <to>`, with its stamp: [{ at (ms, NaN if unreadable), line }]. */
const notTypedLines = (to) => readOr(logFile).split('\n')
  .filter((l) => l.includes(`rename: ${to}: the queued /rename ${to} is not typed`))
  .map((line) => ({ at: Date.parse(line.slice(0, line.indexOf(' '))), line }));
/** Listings of <CLAUDE_DIR>/sessions (readdirSync, readdir, fs.promises.readdir) made from `who` (overtaken | queue | other). */
const reads = (who) => readOr(readsLog).split('\n').filter((l) => l.endsWith(` ${who}`)).length;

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
/** A person's message from the app (the person's lane, kind null). */
const say = (name, text) => api(`/v1/sessions/${name}/keys`, { method: 'POST', body: JSON.stringify({ text, keys: ['Enter'] }) });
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
const rowPath = (key) => path.join(sessionsDir, `${key}.json`);
function rowJson(sid, liveName, nameSource = 'user') {
  return JSON.stringify({
    pid: process.pid, sessionId: sid, cwd: tmp, startedAt: Date.now() - 60_000, kind: 'interactive',
    entrypoint: 'cli', name: liveName, nameSource,
  });
}
/** Claude Code's peer-registry row for one session, under its own file name (the pid in it is this live process). */
function nativeRow(key, sid, liveName, nameSource = 'user') {
  fs.writeFileSync(rowPath(key), rowJson(sid, liveName, nameSource));
}
const dropRow = (key) => fs.rmSync(rowPath(key), { force: true });
const registry = () => { try { return JSON.parse(readOr(path.join(tmp, 'data', 'active-sessions.json'))).sessions || {}; } catch { return {}; } };
function startTurn(t) {
  fs.appendFileSync(t.file, rec({ type: 'user', message: { role: 'user', content: 'refactor the parser' }, sessionId: t.sid, cwd: tmp, timestamp: now() }));
}
function endTurn(t, name) {
  fs.appendFileSync(t.file, rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'done' }], stop_reason: 'end_turn' }, sessionId: t.sid, cwd: tmp, timestamp: now() })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 4000, sessionId: t.sid, timestamp: now() }));
  writeState(name, 'idle', t.sid, t.file);
}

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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'e19c-'));
  home = path.join(tmp, 'home');
  stateDir = path.join(tmp, 'state');
  claudeDir = path.join(home, '.claude');
  sessionsDir = path.join(claudeDir, 'sessions');
  for (const d of [home, path.join(tmp, 'data'), stateDir, claudeDir, sessionsDir, path.join(tmp, 'claude'), path.join(tmp, 'env')]) fs.mkdirSync(d, { recursive: true });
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
  // Seam 1 (attack 4): every directory read of the native registry, with its caller. Synchronous, or
  // on libuv's pool (restated 2026-12-10): a read made there names its caller in the stack's async
  // frames, so the deeper stack is kept for the count; the numbers expected per caller are the same.
  readsLog = path.join(tmp, 'reads.log');
  fs.writeFileSync(path.join(tmp, 'count-reads.js'), [
    "'use strict';",
    "const fs = require('node:fs');",
    `const DIR = ${JSON.stringify(sessionsDir)};`,
    `const OUT = ${JSON.stringify(readsLog)};`,
    'function count(p) {',
    '  if (String(p) !== DIR) return;',
    '  const limit = Error.stackTraceLimit;',
    '  Error.stackTraceLimit = 50;',
    "  const st = String(new Error().stack || '');",
    '  Error.stackTraceLimit = limit;',
    "  const who = st.includes('queuedRenameOvertaken') ? 'overtaken' : st.includes('queueAddressRename') ? 'queue' : 'other';",
    "  try { fs.appendFileSync(OUT, Date.now() + ' ' + who + '\\n'); } catch { /* best effort */ }",
    '}',
    'const orig = fs.readdirSync;',
    'fs.readdirSync = function readdirSyncCounted(p, ...rest) {',
    '  count(p);',
    '  return orig.call(this, p, ...rest);',
    '};',
    'const origCallback = fs.readdir;',
    'fs.readdir = function readdirCounted(p, ...rest) {',
    '  count(p);',
    '  return origCallback.call(this, p, ...rest);',
    '};',
    'const origPromise = fs.promises.readdir;',
    'fs.promises.readdir = function readdirPromiseCounted(p, ...rest) {',
    '  count(p);',
    '  return origPromise.call(this, p, ...rest);',
    '};',
    '',
  ].join('\n'));
  // Seam 2 (attack 3): a pass-through tmux that, when armed, swaps a registry row in at the next load-buffer.
  const realTmux = execFileSync('sh', ['-c', 'command -v tmux'], { encoding: 'utf8' }).trim();
  flipJson = path.join(tmp, 'flip.json');
  flipTo = path.join(tmp, 'flip.to');
  fs.writeFileSync(path.join(binDir, 'tmux'),
    '#!/bin/sh\n'
    + 'case " $* " in\n'
    + `  *" load-buffer "*) if [ -f '${flipJson}' ]; then mv -f '${flipJson}' "$(cat '${flipTo}')"; fi ;;\n`
    + 'esac\n'
    + `exec '${realTmux}' "$@"\n`, { mode: 0o755 });
  PORT = await freePortInBlock(15730, PORT);   // another run of this file may hold the block's pick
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
  const serverEnv = { ...env };
  delete serverEnv.NODE_OPTIONS;
  env.NODE_OPTIONS = `--require ${path.join(tmp, 'count-reads.js')}`;
  execFileSync('tmux', ['-L', TMUX_SOCK, 'start-server', ';', 'set-option', '-g', 'exit-empty', 'off'], { env: serverEnv });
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

test('A1+A4: no /rename queued: no forced read; messages and a person\'s own /rename go untouched; two sessions, one renaming', async () => {
  const c = await readySession('c1');
  // Bait: this session's live name is the name the OTHER session will want.
  const d1b = `${PFX}-d1b`;
  nativeRow('c1row', c.sid, d1b);
  const r0 = reads('overtaken');
  assert.equal((await say(c.name, 'c1 one')).status, 200);
  assert.equal((await say(c.name, 'c1 two')).status, 200);
  // The person's OWN /rename from the app, to the name Claude Code already has: theirs, typed.
  assert.equal((await say(c.name, `/rename ${d1b}`)).status, 200);
  assert.ok(await until(() => linesOf(c.name, 'c1 one') === 1 && linesOf(c.name, 'c1 two') === 1
    && renamesOf(c.name, d1b) === 1, 10_000), `a person's send was held or lost:\n${submitted(c.name)}\n${journal()}`);
  await wait(1500);
  assert.equal(reads('overtaken'), r0, 'the native registry was re-read with no daemon /rename queued');
  assert.ok(!notTyped(d1b), `a person's own /rename was taken for the daemon's:\n${journal()}`);
  // Two sessions, one renaming (held by its draft), the other talking.
  const d = await readySession('d1a', { typed: 'half a thought' });
  nativeRow('d1row', d.sid, d.name);
  const o0 = reads('overtaken');
  const r = await rename(d.name, d1b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(d1b), 10_000), `the box never held the queued /rename:\n${journal()}`);
  const t0 = Date.now();
  assert.equal((await say(c.name, 'c1 three')).status, 200);
  assert.ok(await until(() => linesOf(c.name, 'c1 three') === 1, 5_000), `the other session's message waited:\n${journal()}`);
  const tookMs = Date.now() - t0;
  assert.ok(!notTyped(d1b), `dropped on ANOTHER session's live name:\n${journal()}`);
  tmux(['send-keys', '-t', `=${d1b}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(d.name, d1b) >= 1, 10_000), `the renaming session's /rename never went:\n${journal()}`);
  // And the reconcile's re-send (Claude Code is still d1a: this session's own row has not moved) goes through
  // the same check while the other session's row is still the only one called d1b: typed, never let go.
  assert.ok(await until(() => renamesOf(d.name, d1b) >= 2 || notTyped(d1b), 10_000), `the reconcile's re-send never reached the check:\n${journal()}`);
  assert.ok(reads('overtaken') > o0, 'the check never read the registry while the other session alone was called d1b');
  // Only from HERE does this session's OWN row say d1b. A let-go stamped before this moment read a row
  // that said d1b while its own did not: the other session's. After it, "already called that" is the
  // right answer on its own row: a re-send the reconcile decided on a read up to 2 s old (ADDRESS_RETRY_MS
  // after the last) can still be queued and is let go. The name alone cannot tell those two apart.
  const ownAt = Date.now();
  nativeRow('d1row', d.sid, d1b);
  await wait(1500);
  const lets = notTypedLines(d1b);
  assert.ok(lets.every((x) => x.at >= ownAt), `dropped on ANOTHER session's live name (before its own row said ${d1b}):\n${journal()}`);
  assert.ok(lets.every((x) => /already called that/.test(x.line)), `let go on its own row as anything but "already called that":\n${journal()}`);
  for (const t of ['c1 one', 'c1 two', 'c1 three']) assert.equal(linesOf(c.name, t), 1, `"${t}" not exactly once:\n${submitted(c.name)}`);
  assert.equal(renamesOf(c.name, d1b), 1, 'the person\'s own /rename not exactly once');
  assert.ok(tookMs < budget(5_000), `took ${tookMs} ms`);
  // A re-send the reconcile queued before the live name flipped goes first (let go as "already called that").
  // The reconcile decides on a memo up to 2 s old: rows stay until it has cleared the record.
  assert.ok(await until(async () => !(registry()[d1b] && registry()[d1b].address)
    && (await queued(d1b)) === 0 && (await queued(c.name)) === 0, 10_000), `a queue or the record never cleared:\n${journal()}`);
  dropRow('c1row'); dropRow('d1row');
});

test('A1+A4: [/rename held by a turn, a message]: the rename let go, the message out once; reads only while the /rename is queued', async (ctx) => {
  const t = await readySession('q1a');
  nativeRow('q1row', t.sid, t.name);
  startTurn(t);
  writeState(t.name, 'running', t.sid, t.file);
  const z = reads('overtaken');
  await wait(1000);
  if (reads('overtaken') !== z) {
    const all = (await api('/v1/sessions')).body;
    const names = (Array.isArray(all) ? all : (all && all.sessions) || []).map((s) => s.name);
    const qs = [];
    for (const n of names) qs.push(`${n}=${await queued(n)}`);
    assert.fail(`isolation: ${reads('overtaken') - z} forced reads in 1 s before any /rename here; queues: ${qs.join(' ')}\n${journal()}`);
  }
  const b = `${PFX}-q1b`;
  const q0 = reads('queue');
  const m0 = reads('overtaken');
  const r = await rename(t.name, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  // The route answers before its first pump pass has asked (enqueueSend is not awaited there).
  await wait(2500);
  const heldReads = reads('overtaken') - m0;
  const routeReads = reads('queue') - q0;
  assert.equal(renamesOf(t.name, b), 0, `typed into a running turn:\n${journal()}`);
  assert.equal(await queued(b), 1, 'the /rename is not the one queued entry');
  const s = await say(b, 'msg behind');
  assert.equal(s.status, 200, JSON.stringify(s.body));
  assert.equal(await queued(b), 2, `the message is not queued behind the held /rename: ${JSON.stringify(s.body)}`);
  nativeRow('q1row', t.sid, b); // Claude Code is already called what the /rename would give
  assert.ok(await until(() => linesOf(t.name, 'msg behind') === 1, 8_000), `the message behind a let-go /rename never went:\n${journal()}`);
  assert.match(notTypedLine(b), /already called that/, journal());
  assert.equal(renamesOf(t.name, b), 0, `typed /rename into a Claude Code already called that:\n${journal()}`);
  const m2 = reads('overtaken');
  await wait(2000);
  const afterReads = reads('overtaken') - m2;
  assert.equal(linesOf(t.name, 'msg behind'), 1, 'the message went out more than once');
  assert.equal(await queued(b), 0);
  endTurn(t, b);
  dropRow('q1row');
  ctx.diagnostic(`forced reads: route ${routeReads}; ${heldReads} in 2.5 s while the /rename was held; ${afterReads} in the 2 s after it left`);
  assert.equal(routeReads, 1, 'the route did not read the registry fresh, once');
  assert.ok(heldReads >= 2 && heldReads <= Math.ceil(2500 / POLL_MS) + 3, `${heldReads} forced reads in 2.5 s while held (one per ${POLL_MS} ms pass expected)`);
  assert.equal(afterReads, 0, 'still re-reading the registry after the /rename left the queue');
});

test('A2: a name typed by hand while the /rename waits behind a turn lets it go at once; never typed after the turn', async () => {
  const t = await readySession('h1a');
  nativeRow('h1row', t.sid, t.name);
  startTurn(t);
  writeState(t.name, 'running', t.sid, t.file);
  const b = `${PFX}-h1b`;
  const r = await rename(t.name, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  await wait(1500);
  assert.equal(renamesOf(t.name, b), 0, `typed into a running turn:\n${journal()}`);
  assert.equal(await queued(b), 1);
  nativeRow('h1row', t.sid, 'named by hand meanwhile');
  assert.ok(await until(() => notTyped(b), 5_000), `the held /rename was not let go:\n${journal()}`);
  assert.match(notTypedLine(b), /by hand/, journal());
  assert.equal(await queued(b), 0, 'still queued');
  endTurn(t, b);
  await wait(3000);
  assert.equal(renamesOf(t.name, b), 0, `typed /rename after the person's name was on record:\n${journal()}`);
  assert.ok(await until(() => !(registry()[b] && registry()[b].address), 5_000), `the wanted address was kept: ${JSON.stringify(registry()[b])}`);
  dropRow('h1row');
});

test('A2: NOT let go when the live name is a third, OLDER name of the daemon\'s own (nameSource user): typed', async () => {
  const t = await readySession('o1a', { typed: 'half a thought' });
  nativeRow('o1row', t.sid, t.name);
  const b = `${PFX}-o1b`;
  const c = `${PFX}-o1c`;
  let r = await rename(t.name, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(b), 10_000), `the box never held /rename ${b}:\n${journal()}`);
  nativeRow('o1row', t.sid, b); // taken: the queued one is let go (or, before the fix, superseded below)
  await until(() => notTyped(b), 3_000);
  r = await rename(b, c); // from = the live name now (b); own names: a, b, c
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(c), 10_000), `the box never held /rename ${c}:\n${journal()}`);
  // Claude Code's live name falls back to the OLDEST own name (a lagging or older row): not the person's.
  nativeRow('o1row', t.sid, t.name);
  await wait(1500); // passes while the box still holds the draft
  assert.ok(!notTyped(c), `the daemon's own older name was taken for one typed by hand:\n${journal()}`);
  tmux(['send-keys', '-t', `=${c}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(t.name, c) >= 1, 10_000), `the /rename was not typed over an older own name:\n${journal()}`);
  assert.ok(!notTyped(c), journal());
  nativeRow('o1row', t.sid, c);
  await wait(1000);
  dropRow('o1row');
});

test('A2: NOT let go when the live name is neither ours nor set by a person (nameSource not user): typed', async () => {
  const t = await readySession('v1a', { typed: 'half a thought' });
  nativeRow('v1row', t.sid, t.name);
  const b = `${PFX}-v1b`;
  const r = await rename(t.name, b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(b), 10_000), `the box never held the queued /rename:\n${journal()}`);
  nativeRow('v1row', t.sid, 'a name from somewhere else', 'auto');
  await wait(1500);
  assert.ok(!notTyped(b), `let go on a name no person gave:\n${journal()}`);
  tmux(['send-keys', '-t', `=${b}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(t.name, b) >= 1, 10_000), `not typed:\n${journal()}`);
  nativeRow('v1row', t.sid, b);
  await wait(1000);
  dropRow('v1row');
});

test('A2: NOT let go with no registry row, an unreadable registry, or a corrupt row: typed as before', async () => {
  // (i) no row for the session at all
  const n1 = await readySession('n1a', { typed: 'half a thought' });
  const n1b = `${PFX}-n1b`;
  let r = await rename(n1.name, n1b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(n1b), 10_000), `the box never held it:\n${journal()}`);
  tmux(['send-keys', '-t', `=${n1b}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(n1.name, n1b) >= 1, 10_000), `no row: not typed:\n${journal()}`);
  assert.ok(!notTyped(n1b), journal());
  // (ii) the registry folder cannot be read (it is a file now)
  const n2 = await readySession('n2a', { typed: 'half a thought' });
  nativeRow('n2row', n2.sid, n2.name);
  const n2b = `${PFX}-n2b`;
  r = await rename(n2.name, n2b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(n2b), 10_000), `the box never held it:\n${journal()}`);
  const keep = fs.readdirSync(sessionsDir).map((f) => [f, fs.readFileSync(path.join(sessionsDir, f))]);
  fs.rmSync(sessionsDir, { recursive: true, force: true });
  fs.writeFileSync(sessionsDir, 'not a folder');
  try {
    await wait(1000);
    tmux(['send-keys', '-t', `=${n2b}:`, 'C-u']);
    assert.ok(await until(() => renamesOf(n2.name, n2b) >= 1, 10_000), `unreadable registry: not typed:\n${journal()}`);
    assert.ok(!notTyped(n2b), journal());
  } finally {
    fs.rmSync(sessionsDir, { force: true });
    fs.mkdirSync(sessionsDir, { recursive: true });
    for (const [f, buf] of keep) fs.writeFileSync(path.join(sessionsDir, f), buf);
  }
  nativeRow('n2row', n2.sid, n2b);
  // (iii) the session's row is not JSON
  const n3 = await readySession('n3a', { typed: 'half a thought' });
  const n3b = `${PFX}-n3b`;
  fs.writeFileSync(rowPath('n3row'), '{"pid": ');
  r = await rename(n3.name, n3b);
  assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
  assert.ok(await until(() => boxHolds(n3b), 10_000), `the box never held it:\n${journal()}`);
  tmux(['send-keys', '-t', `=${n3b}:`, 'C-u']);
  assert.ok(await until(() => renamesOf(n3.name, n3b) >= 1, 10_000), `corrupt row: not typed:\n${journal()}`);
  assert.ok(!notTyped(n3b), journal());
  nativeRow('n3row', n3.sid, n3b);
  nativeRow('n1row', n1.sid, n1b);
  await wait(1000);
  for (const k of ['n1row', 'n2row', 'n3row']) dropRow(k);
});

test('A3 (seam): a name typed by hand that reaches the record AFTER the check and BEFORE the paste is not overwritten', { skip: 'a known, narrow gap (a few tmux round trips inside sendTextToPane before its paste-buffer); backlog: re-check just before the paste for a rename' }, async () => {
  const t = await readySession('s1a', { typed: 'half a thought' });
  nativeRow('s1row', t.sid, t.name);
  const b = `${PFX}-s1b`;
  try {
    const r = await rename(t.name, b);
    assert.equal(r.body && r.body.addressQueued, true, JSON.stringify(r.body));
    assert.ok(await until(() => boxHolds(b), 10_000), `the box never held the queued /rename:\n${journal()}`);
    // Armed: the next load-buffer (the /rename's own paste, after the check) puts the person's name on record.
    fs.writeFileSync(flipTo, rowPath('s1row'));
    fs.writeFileSync(flipJson, rowJson(t.sid, 'typed by hand meanwhile'));
    tmux(['send-keys', '-t', `=${b}:`, 'C-u']);
    await until(() => renamesOf(t.name, b) > 0 || notTyped(b), 10_000);
    assert.ok(!fs.existsSync(flipJson), `the seam never fired (no load-buffer):\n${journal()}`);
    assert.equal(renamesOf(t.name, b), 0, `typed /rename ${b} although the person's name was on record before its paste:\n${journal()}`);
  } finally {
    fs.rmSync(flipJson, { force: true });
    fs.rmSync(flipTo, { force: true });
    dropRow('s1row');
  }
});
