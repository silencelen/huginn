'use strict';
// A box in SHELL MODE (`!` alone, and `! ls`) under a top rule in a shape lib/pane boxTopRule does
// not know, over the box's plain closing rule, against the daemon's three paths that must not type
// into shell mode: the pump's gate (a message with its Enter), the slash-command queue
// (`/context`), and the shell-command path (`shell: true`). The tops: a label five columns in, a
// label holding a wide character (the row is as wide as the pane on screen, two characters short
// in a capture), a label followed by two rule characters, and a cut row three columns too narrow;
// at 80 and 44 columns. No reading finds the box there, so nothing may be pasted and no key may go.
//
// Every byte typed at a pane is kept raw (`stty raw -echo; cat > file`); a marker the test types
// straight into the pane after the daemon's answer arrives after anything that answer typed, so
// the bytes in front of it are exactly what the send typed, and the bytes after it are what a
// queued send typed later.
//
// SAFETY: never touches a real session. A private `-L` tmux socket, a scratch data, state and
// Claude dir, every HUGINN_* and TMUX* variable of the shell dropped, a claude binary that does not
// exist; every pane is a static screen.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
require('./retry-fetch');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const pane = require('../lib/pane');
const typing = require('../lib/typing');

// PORT ALLOCATION: 28260 + pid%20 -> 28260-28279, the first free one of the block (daemon-port.js).
let PORT = 28260 + (process.pid % 20);
const TMUX_SOCK = `huginn-test-${process.pid}`;
const PFX = `lu-${process.pid}`;
const MARK = 'zq';
const R = '─';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const readOr = (file) => (fs.existsSync(file) ? fs.readFileSync(file, 'utf8') : '');
const rec = (o) => `${JSON.stringify(o)}\n`;

let tmp, stateDir, token, daemon, base, logFile;

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}
function capture(name) {
  try { return sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; }
}
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
async function until(what, fn, ms = 30_000) {
  const deadline = Date.now() + ms;
  for (;;) {
    const got = await fn();
    if (got) return got;
    if (Date.now() > deadline) throw new Error(`timed out waiting for ${what}`);
    await wait(100);
  }
}
const journal = (name) => readOr(logFile).split('\n').filter((l) => l.includes(name)).slice(-8).join('\n');

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-lu-'));
  stateDir = path.join(tmp, 'state');
  for (const d of ['state', 'data', 'claude', 'scratch', 'home']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  logFile = path.join(tmp, 'daemon.log');
  PORT = await freePortInBlock(28260, PORT);
  base = `http://127.0.0.1:${PORT}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  const logFd = fs.openSync(logFile, 'a');
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_FCM_KEY: path.join(tmp, 'no-fcm-key.json'),
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
    },
    stdio: ['ignore', logFd, logFd],
  });
  fs.closeSync(logFd);
  await ownDaemon(daemon, () => readOr(logFile), PORT);
  await until('the daemon to answer', async () => {
    try { return (await api('/v1/ping')).status === 200; } catch { return false; }
  });
});

after(async () => {
  try { sh('tmux', ['kill-server']); } catch { /* none left */ }
  if (daemon && daemon.exitCode === null) {
    await new Promise((resolve) => {
      const hard = setTimeout(() => { try { daemon.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
      daemon.once('exit', () => { clearTimeout(hard); resolve(); });
      daemon.kill('SIGTERM');
    });
  }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

/** Top rules in shapes no reading knows, each as wide as the pane on screen. */
function unknownTops(cols) {
  return [
    ['offset5', 'a label five columns in', `${R.repeat(5)} History 3/12 ${R.repeat(cols - 19)}`],
    // Two columns per character on screen: the row fills the pane, its capture is two characters short.
    ['wide', 'a wide character in a label', `${R.repeat(cols - 7)} 開発 ${R}`],
    ['tail2', 'two rule characters after the label', `${R.repeat(cols - 13)} ultracode ${R.repeat(2)}`],
    ['cut3', 'a cut row three columns too narrow', ` ${'x'.repeat(cols - 4)}`],
  ];
}
const SCREENS = [];
for (const cols of [80, 44]) {
  for (const [key, what, top] of unknownTops(cols)) {
    for (const [rk, row] of [['bare', '! '], ['ls', '! ls']]) SCREENS.push({ cols, key, what: `${what} at ${cols}, ${row.trim()}`, top, rk, row });
  }
}
const screen = (s) => [
  '● Here is what changed in the deploy:',
  ...Array.from({ length: 12 }, (_, i) => `  - item ${i + 1}: adjusted service ${i + 1}`),
  '', s.top, s.row, R.repeat(s.cols), '  ! for shell mode',
];

/**
 * An idle session with a finished turn on record, so no busy hold hides what the gates decide.
 * Written only once its tmux session exists, as the hook writes it: a stamp older than the
 * session's birth is a previous session's state, which the daemon drops. Returns the session id.
 */
function writeIdle(name) {
  const sid = crypto.randomUUID();
  const dir = path.join(tmp, 'claude', 'projects', 'unknown');
  fs.mkdirSync(dir, { recursive: true });
  const transcript = path.join(dir, `${sid}.jsonl`);
  const ts = new Date().toISOString();
  fs.writeFileSync(transcript,
    rec({ type: 'user', message: { role: 'user', content: 'hello' }, sessionId: sid, cwd: tmp, timestamp: ts })
    + rec({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: 'hi' }], stop_reason: 'end_turn' }, sessionId: sid, cwd: tmp, timestamp: ts })
    + rec({ type: 'system', subtype: 'turn_duration', durationMs: 900, sessionId: sid, timestamp: ts }));
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'idle', sessionId: sid, transcript, cwd: tmp, ts: Date.now() }));
  return sid;
}

/**
 * The pane for one screen, every byte typed at it kept raw in `out`. Ready once the screen is drawn
 * and the daemon's session list carries this session's state, so a send reaches the gate it tests.
 */
async function boxSession(tag, s) {
  const name = `${PFX}-${tag}`;
  const scr = path.join(tmp, `${tag}.screen`);
  const out = path.join(tmp, `${tag}.keys`);
  fs.writeFileSync(scr, `${(s.rows || screen(s)).join('\n')}\n`);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', String(s.cols), '-y', '30',
    `sh -c 'cat ${scr}; stty raw -echo; cat > ${out}'`]);
  const sid = writeIdle(name);
  const shown = await until(`the box in ${name}`, () => { const c = capture(name); return /for (shortcuts|shell mode)/.test(c) && fs.existsSync(out) && c; });
  await until(`the daemon to read the state of ${name}`, async () => {
    const { body } = await api('/v1/sessions');
    const listed = Array.isArray(body) ? body : (body && body.sessions) || [];
    return listed.some((r) => r.name === name && r.claudeSessionId === sid);
  });
  if (!s.rows) {
    // The pane as the daemon captures it: the top over the `!` row is in no shape boxTopRule knows.
    const rows = shown.split('\n').map((l) => l.replace(/\s+$/, ''));
    const at = rows.findIndex((l) => l === s.row.trim());
    assert.ok(at > 0, `the \`!\` row in ${name}: ${JSON.stringify(rows)}`);
    assert.equal(pane.boxTopRule(rows[at - 1], rows[at + 1]), null, `${s.what}: the captured top ${JSON.stringify(rows[at - 1])} is no box's top`);
  }
  return { name, out };
}

/** What the send typed: everything in front of a marker the test types itself after the answer. */
async function typedBefore(name, out) {
  sh('tmux', ['send-keys', '-t', `=${name}:`, '-l', MARK]);
  const all = await until(`the marker in ${name}`, () => { const a = readOr(out); return a.includes(MARK) && a; });
  return all.slice(0, all.indexOf(MARK));
}

async function drive(t, prefix, send, screens = SCREENS) {
  const seen = [];
  for (const s of screens) {
    const tag = `${prefix}-${s.key}${s.cols}-${s.rk}`;
    const { name, out } = await boxSession(tag, s);
    const r = await send(name);
    const typed = await typedBefore(name, out);
    seen.push({ tag, s, name, out, status: r.status, body: r.body, typed });
  }
  // Whatever stayed queued has had every later screen's time to go: it must not have typed since.
  for (const x of seen) x.later = readOr(x.out).slice(x.typed.length + MARK.length);
  for (const x of seen) t.diagnostic(`${x.tag} ${x.s.what}: ${x.status} ${JSON.stringify(x.body)} typed=${JSON.stringify(x.typed)} later=${JSON.stringify(x.later)}`);
  return seen;
}
const why = (x) => `${x.s.what}: ${x.status} ${JSON.stringify(x.body)} typed=${JSON.stringify(x.typed)} later=${JSON.stringify(x.later)}\n${journal(x.name)}`;
const nothingTyped = (seen) => {
  for (const x of seen) {
    assert.equal(x.typed, '', `typed into a box no reading finds: ${why(x)}`);
    assert.equal(x.later, '', `typed into a box no reading finds, later: ${why(x)}`);
  }
};

test('the screens cover every unknown top, `!` alone and `! ls`, at 80 and 44 columns', () => {
  assert.equal(SCREENS.length, 16);
  for (const s of SCREENS) assert.equal(pane.boxTopRule(s.top, R.repeat(s.cols)), null, s.what);
});

test('a message with its Enter: the pump types nothing into a `!` box under an unknown top', async (t) => {
  nothingTyped(await drive(t, 'msg', (name) => api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'please rewrite > notes.txt tomorrow', keys: ['Enter'] }),
  })));
});

test('a slash command (/context): the queue types nothing into a `!` box under an unknown top', async (t) => {
  nothingTyped(await drive(t, 'ctx', (name) => api(`/v1/sessions/${name}/context/refresh`, { method: 'POST', body: '{}' })));
});

test('a shell command (shell: true): no `!`, no command and no key into a `!` box under an unknown top', async (t) => {
  nothingTyped(await drive(t, 'cmd', (name) => api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'ls -la', shell: true, keys: ['Enter'] }),
  })));
});

// ---- GUARD: a `!` echoed in the history above a box the readers DO find is no shell mode ---------

const message = (name) => api(`/v1/sessions/${name}/keys`, {
  method: 'POST', body: JSON.stringify({ text: 'please rewrite > notes.txt tomorrow', keys: ['Enter'] }),
});
const GUARD_SCREENS = [];
for (const cols of [80, 44]) {
  for (const [key, top] of [['plain', R.repeat(cols)], ['labelled', `${R.repeat(cols - 12)} ultracode ${R}`]]) {
    GUARD_SCREENS.push({
      cols, key: `echo${key}`, rk: 'empty', what: `a \`!\` echo above an empty box under a ${key} top at ${cols}`, top,
      rows: ['● Here is what changed in the deploy:', ...Array.from({ length: 6 }, (_, i) => `  - item ${i + 1}: adjusted service ${i + 1}`),
        '', '! ls -la', '  ⎿  total 8', '     notes.txt', '', top, '❯ ', R.repeat(cols), '  ? for shortcuts'],
    });
  }
}

test('the readers: a `!` box under an unknown top is shell mode and lends no prompt; a `!` echo above a found box is neither', () => {
  for (const s of SCREENS) {
    assert.equal(typing.composerShellMode(screen(s)), true, s.what);
    assert.equal(typing.composerDrawn(screen(s)), false, `${s.what}: the shell-command path finds no prompt`);
    assert.equal((typing.enterRefusal(screen(s), 'please rewrite > notes.txt tomorrow') || {}).blockedBy, 'shell', `${s.what}: the look before a message's Enter`);
  }
  for (const s of GUARD_SCREENS) {
    assert.equal(pane.boxTopRule(s.top, R.repeat(s.cols)) !== null, true, s.what);
    assert.equal(typing.composerShellMode(s.rows), false, s.what);
    assert.equal(typing.composerDrawn(s.rows), true, s.what);
    assert.equal(typing.composerText(s.rows, { dropGhost: true }), '', s.what);
  }
});

test('GUARD: a `!` echo in the history above a box the readers find does not refuse: the pump and the slash queue type', async (t) => {
  for (const [prefix, send, want] of [
    ['gmsg', message, 'please rewrite > notes.txt tomorrow\r'],
    ['gctx', (name) => api(`/v1/sessions/${name}/context/refresh`, { method: 'POST', body: '{}' }), '/context\r'],
  ]) {
    for (const x of await drive(t, prefix, send, GUARD_SCREENS)) {
      assert.ok(x.status === 200 || x.status === 202, why(x));
      assert.equal(x.typed + x.later, want, why(x));
    }
  }
});

// ---- AN EMPTY `❯` ROW IN THE LOOKBACK ABOVE a `!` box under an unknown top ------------------------
// Here an empty `❯` row over a plain rule, its top gone (a cut box in the history). composerDrawn's
// caret-row fallback finds that row, so the shell-command path finds a prompt there and composerText an
// empty box; the box's own `!` row is shell mode (unreadShellBox), so no `!` went first and the command
// was pasted into the box no reading finds (a person's `! ls` included), with only the look before its
// Enter left to refuse. Now that path answers 409 and types nothing.

const ESC = String.fromCharCode(27);
const CARET_SCREENS = SCREENS.map((s) => ({
  ...s, key: `${s.key}c`, what: `${s.what}, an empty \`❯\` row in the history above`,
  rows: [
    '● Here is what changed in the deploy:',
    ...Array.from({ length: 4 }, (_, i) => `  - item ${i + 1}: adjusted service ${i + 1}`),
    '❯ ', R.repeat(s.cols),
    ...Array.from({ length: 8 }, (_, i) => `  - item ${i + 5}: adjusted service ${i + 5}`),
    '', s.top, s.row, R.repeat(s.cols), '  ! for shell mode',
  ],
}));

test('the readers: an empty `❯` row above a `!` box under an unknown top lends a prompt and an empty box; unreadShellBox reads a capture', () => {
  assert.equal(CARET_SCREENS.length, 16);
  for (const s of CARET_SCREENS) {
    assert.equal(typing.composerDrawn(s.rows), true, `${s.what}: the caret row above lends a prompt`);
    assert.equal(typing.composerText(s.rows, { dropGhost: true }), '', `${s.what}: and an empty box`);
    assert.equal(typing.composerShellMode(s.rows), true, s.what);
    assert.equal(typing.unreadShellBox(s.rows), true, s.what);
    assert.equal(typing.unreadShellBox(s.rows.join('\n')), true, `${s.what}, as one string`);
    assert.equal(typing.unreadShellBox(s.rows.map((l) => `${ESC}[39m${l}${ESC}[0m`)), true, `${s.what}, painted`);
  }
  for (const s of SCREENS) assert.equal(typing.unreadShellBox(screen(s)), true, s.what);
  // Never where composerBox reads the box: a `!` box under a plain top, a `!` echo above a found box.
  for (const cols of [80, 44]) {
    const found = ['', R.repeat(cols), '! ', R.repeat(cols), '  ! for shell mode'];
    assert.equal(typing.composerShellMode(found), true, `a found \`!\` box at ${cols}`);
    assert.equal(typing.unreadShellBox(found), false, `a found \`!\` box at ${cols}`);
  }
  for (const s of GUARD_SCREENS) assert.equal(typing.unreadShellBox(s.rows), false, s.what);
  assert.equal(typing.unreadShellBox([]), false, 'an empty pane');
});

test('a shell command (shell: true) with an empty `❯` row above a `!` box under an unknown top: 409, and nothing is typed', async (t) => {
  const seen = await drive(t, 'gap', (name) => api(`/v1/sessions/${name}/keys`, {
    method: 'POST', body: JSON.stringify({ text: 'ls -la', shell: true, keys: ['Enter'] }),
  }), CARET_SCREENS);
  nothingTyped(seen);
  for (const x of seen) {
    assert.equal(x.status, 409, why(x));
    assert.match(JSON.stringify(x.body), /the prompt cannot be read, so the command was not typed/, why(x));
    // The pane as the daemon captures it: the top over the `!` row is in no shape boxTopRule knows.
    const rows = capture(x.name).split('\n').map((l) => l.replace(/\s+$/, ''));
    const at = rows.findIndex((l) => l === x.s.row.trim());
    assert.ok(at > 0, `the \`!\` row in ${x.name}: ${JSON.stringify(rows)}`);
    assert.equal(pane.boxTopRule(rows[at - 1], rows[at + 1]), null, `${x.s.what}: the captured top ${JSON.stringify(rows[at - 1])} is no box's top`);
  }
});
