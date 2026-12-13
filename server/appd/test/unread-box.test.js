'use strict';
// A box no reading can read gets no keys. Two screens, against the daemon's real send paths:
//
// 1. AN OLDER BOX ABOVE: a whole box higher up (top rule, `❯`, closing rule: a frame the renderer
//    left after a resize) over a box in SHELL MODE (`!` alone, `! ls`) under a top rule in a shape
//    lib/pane boxTopRule does not know. The scan skipped the box it could not read and took the old
//    `❯` box for THE box: no shell mode, so the pump pasted a message and pressed its Enter into
//    shell mode, the slash queue typed `/context` and its Enter, the shell path a stray `!`.
// 2. AN EMPTY `❯` BOX under such a top (and a caret row with no box at all), the shell-command
//    path: the daemon typed its own `!`, saw shell mode through unreadShellBox once the box
//    switched, and pasted the command into a box nobody can read (its Enter refused).
//
// Now a box nothing can read is no box unless a `!` box is above it (composerBox notes it and scans
// on, and past it returns only a box in shell mode, where nothing is sent), and the shell-command
// path types only into a box composerBox finds: 409, no `!`, no paste. Both screens type nothing on
// the pump, the slash queue and the shell path. GUARDS: a draft that quotes `❯ s` or `❯ /model` in
// a box the readers know reads as before; a known box with an older box above it is still the box
// read; a `!` echoed above a known box still lets a message and `/context` go; a `!` box over a box
// no reading knows keeps its shell mode (no message, no `/context`); a person's draft in a box no
// reading knows under an older `❯` box is no box, and nothing is typed over it; no prompt fixture
// holds a box no reading knows where the scan reaches, so every answer read off them is as before.
//
// Every byte typed at a pane is kept raw (`stty raw -echo; cat > file`); a marker the test types
// straight into the pane after the daemon's answer arrives after anything that answer typed, so the
// bytes in front of it are exactly what the send typed, and the bytes after it are what a queued
// send typed later. A pane for screen 2 redraws its box in shell mode on the first byte it gets, as
// Claude Code does on a `!`.
//
// SAFETY: never touches a real session. A private `-L` tmux socket, a scratch data, state and
// Claude dir, every HUGINN_* and TMUX* variable of the shell dropped, a claude binary that does not
// exist; every pane is a static screen (or one redraw of it).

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

// PORT ALLOCATION: 28740 + pid%20 -> 28740-28759, the first free one of the block (daemon-port.js).
let PORT = 28740 + (process.pid % 20);
const TMUX_SOCK = `huginn-test-${process.pid}`;
const PFX = `ub-${process.pid}`;
const MARK = 'zq';
const R = '─';
const CLEAR = `${String.fromCharCode(27)}[H${String.fromCharCode(27)}[2J`;
const CRLF = String.fromCharCode(13, 10);
const MESSAGE = 'please rewrite > notes.txt tomorrow';
const CANNOT_READ = /the prompt cannot be read, so the command was not typed/;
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
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-ub-'));
  stateDir = path.join(tmp, 'state');
  for (const d of ['state', 'data', 'claude', 'scratch', 'home']) fs.mkdirSync(path.join(tmp, d));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  logFile = path.join(tmp, 'daemon.log');
  PORT = await freePortInBlock(28740, PORT);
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

// ---- the screens --------------------------------------------------------------------------------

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
const items = (n, from = 1) => Array.from({ length: n }, (_, i) => `  - item ${i + from}: adjusted service ${i + from}`);
/** A whole older box, as a stale frame leaves it higher up the screen. */
const olderBox = (cols, text = '') => [R.repeat(cols), `❯ ${text}`, R.repeat(cols), '  ? for shortcuts'];
const SHELL_FOOT = '  ! for shell mode';
const PROMPT_FOOT = '  ? for shortcuts';

// 1. An older box above a `!` box under an unknown top.
const OLDER = [];
for (const cols of [80, 44]) {
  for (const [key, what, top] of unknownTops(cols)) {
    for (const [rk, row] of [['bare', '! '], ['ls', '! ls']]) {
      OLDER.push({
        cols, key: `${key}o`, rk, row, top, what: `${what} at ${cols}, ${row.trim()}, an older box above`,
        rows: ['● Here is what changed in the deploy:', ...items(3), ...olderBox(cols), ...items(6, 4),
          '', top, row, R.repeat(cols), SHELL_FOOT],
      });
    }
  }
}

// 2. An empty `❯` box under an unknown top, and a caret row with no box at all. `then` is the same
// screen once the box is in shell mode, which the pane draws on the first byte it is sent.
const EMPTY = [];
for (const cols of [80, 44]) {
  const head = ['● Here is what changed in the deploy:', ...items(12), ''];
  for (const [key, what, top] of unknownTops(cols)) {
    EMPTY.push({
      cols, key: `${key}e`, rk: 'empty', row: '❯ ', top, what: `an empty \`❯\` box under ${what} at ${cols}`,
      rows: [...head, top, '❯ ', R.repeat(cols), PROMPT_FOOT],
      then: [...head, top, '! ', R.repeat(cols), SHELL_FOOT],
    });
  }
  EMPTY.push({
    cols, key: 'nobox', rk: 'empty', row: '❯ ', top: null, what: `a caret row with no box at ${cols}`,
    rows: [...head, '❯ ', PROMPT_FOOT],
    then: [...head, '! ', SHELL_FOOT],
  });
}

// GUARD: a box the readers know (plain, labelled) with an older box above it holding words.
const knownTops = (cols) => [['plain', R.repeat(cols)], ['labelled', `${R.repeat(cols - 12)} ultracode ${R}`]];
const KNOWN_UNDER_OLDER = [];
for (const cols of [80, 44]) {
  for (const [key, top] of knownTops(cols)) {
    KNOWN_UNDER_OLDER.push({
      cols, key: `k${key}`, rk: 'empty', row: '❯ ', top: null, what: `an empty box under a ${key} top at ${cols}, an older box with words above`,
      rows: ['● Here is what changed in the deploy:', ...items(3), ...olderBox(cols, 'old words'), ...items(6, 4),
        '', top, '❯ ', R.repeat(cols), PROMPT_FOOT],
    });
  }
}

// GUARD: a `!` echoed in the history above a box the readers know.
const ECHO = [];
for (const cols of [80, 44]) {
  for (const [key, top] of knownTops(cols)) {
    ECHO.push({
      cols, key: `echo${key}`, rk: 'empty', row: '❯ ', top: null, what: `a \`!\` echo above an empty box under a ${key} top at ${cols}`,
      rows: ['● Here is what changed in the deploy:', ...items(6), '', '! ls -la', '  ⎿  total 8', '     notes.txt', '',
        top, '❯ ', R.repeat(cols), PROMPT_FOOT],
    });
  }
}

// GUARD: a `!` box, bare or holding a command, over a box no reading knows (an unknown top over a
// menu's `❯ /model` and a plain rule): the `!` box is still the box, in shell mode.
const SHELL_OVER = [];
for (const cols of [80, 44]) {
  for (const [key, what, top] of unknownTops(cols)) {
    for (const [rk, bang] of [['bare', '! '], ['rm', '! rm -rf build']]) {
      SHELL_OVER.push({
        cols, key: `${key}s`, rk, row: '❯ /model', top, bang, what: `a \`${bang.trim()}\` box over ${what} at ${cols}`,
        rows: ['● Here is what changed in the deploy:', ...items(3), '', R.repeat(cols), bang, R.repeat(cols),
          top, '❯ /model', R.repeat(cols), SHELL_FOOT],
      });
    }
  }
}

// GUARD: a person's draft in a box no reading knows, an older empty `❯` box above it.
const DRAFT = 'my half-written question';
const DRAFT_UNDER = [];
for (const cols of [80, 44]) {
  for (const [key, what, top] of unknownTops(cols)) {
    DRAFT_UNDER.push({
      cols, key: `${key}d`, rk: 'draft', row: `❯ ${DRAFT}`, top, what: `a draft in a box under ${what} at ${cols}, an older \`❯\` box above`,
      rows: ['● Here is what changed in the deploy:', ...items(3), ...olderBox(cols), ...items(6, 4), '',
        top, `❯ ${DRAFT}`, R.repeat(cols), PROMPT_FOOT],
    });
  }
}

// ---- the panes ----------------------------------------------------------------------------------

/**
 * An idle session with a finished turn on record, so no busy hold hides what the gates decide.
 * Written only once its tmux session exists, as the hook writes it: a stamp older than the
 * session's birth is a previous session's state, which the daemon drops. Returns the session id.
 */
function writeIdle(name) {
  const sid = crypto.randomUUID();
  const dir = path.join(tmp, 'claude', 'projects', 'unread');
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

/** The input row under a top no reading knows, as the daemon captures the pane. */
function assertUnknownTop(name, s) {
  const rows = capture(name).split('\n').map((l) => l.replace(/\s+$/, ''));
  const at = rows.lastIndexOf(s.row.trim());
  assert.ok(at > 0, `the input row in ${name}: ${JSON.stringify(rows)}`);
  assert.equal(pane.boxTopRule(rows[at - 1], rows[at + 1]), null, `${s.what}: the captured top ${JSON.stringify(rows[at - 1])} is no box's top`);
}

/**
 * The pane for one screen, every byte typed at it kept raw in `out`; a screen with `then` draws it
 * on the first byte. Ready once the screen is drawn and the daemon's session list carries this
 * session's state, so a send reaches the gate it tests.
 */
async function boxSession(tag, s) {
  const name = `${PFX}-${tag}`;
  const scr = path.join(tmp, `${tag}.screen`);
  const out = path.join(tmp, `${tag}.keys`);
  fs.writeFileSync(scr, `${s.rows.join('\n')}\n`);
  let cmd = `cat ${scr}; stty raw -echo; cat > ${out}`;
  if (s.then) {
    const then = path.join(tmp, `${tag}.then`);
    // Raw output draws no carriage return of its own: the redraw spells it.
    fs.writeFileSync(then, `${CLEAR}${s.then.join(CRLF)}${CRLF}`);
    cmd = `cat ${scr}; stty raw -echo; dd bs=1 count=1 2>/dev/null >> ${out}; cat ${then}; cat >> ${out}`;
  }
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', String(s.cols), '-y', '30', `sh -c '${cmd}'`]);
  const sid = writeIdle(name);
  await until(`the box in ${name}`, () => { const c = capture(name); return /for (shortcuts|shell mode)/.test(c) && fs.existsSync(out) && c; });
  await until(`the daemon to read the state of ${name}`, async () => {
    const { body } = await api('/v1/sessions');
    const listed = Array.isArray(body) ? body : (body && body.sessions) || [];
    return listed.some((r) => r.name === name && r.claudeSessionId === sid);
  });
  if (s.top) assertUnknownTop(name, s);
  return { name, out };
}

/** What the send typed: everything in front of a marker the test types itself after the answer. */
async function typedBefore(name, out) {
  sh('tmux', ['send-keys', '-t', `=${name}:`, '-l', MARK]);
  const all = await until(`the marker in ${name}`, () => { const a = readOr(out); return a.includes(MARK) && a; });
  return all.slice(0, all.indexOf(MARK));
}

async function drive(t, prefix, send, screens) {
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
    assert.equal(x.typed, '', `typed into a box no reading can read: ${why(x)}`);
    assert.equal(x.later, '', `typed into a box no reading can read, later: ${why(x)}`);
  }
};
const cannotRead = (seen) => {
  for (const x of seen) {
    assert.equal(x.status, 409, why(x));
    assert.match(JSON.stringify(x.body), CANNOT_READ, why(x));
  }
};
const message = (name) => api(`/v1/sessions/${name}/keys`, {
  method: 'POST', body: JSON.stringify({ text: MESSAGE, keys: ['Enter'] }),
});
const slash = (name) => api(`/v1/sessions/${name}/context/refresh`, { method: 'POST', body: '{}' });
const command = (name) => api(`/v1/sessions/${name}/keys`, {
  method: 'POST', body: JSON.stringify({ text: 'ls -la', shell: true, keys: ['Enter'] }),
});

// ---- the readers --------------------------------------------------------------------------------

test('the screens cover every unknown top, `!` alone and `! ls`, at 80 and 44 columns', () => {
  assert.equal(OLDER.length, 16);
  assert.equal(EMPTY.length, 10);
  for (const s of [...OLDER, ...EMPTY]) if (s.top) assert.equal(pane.boxTopRule(s.top, R.repeat(s.cols)), null, s.what);
  for (const s of [...KNOWN_UNDER_OLDER, ...ECHO]) assert.ok(pane.boxTopRule(s.rows[s.rows.length - 4], R.repeat(s.cols)), s.what);
});

test('the readers: a box no reading can read is no box, and an older box above it is never read for it', () => {
  for (const s of OLDER) {
    assert.equal(typing.composerShellMode(s.rows), true, `${s.what}: shell mode`);
    assert.equal(typing.unreadShellBox(s.rows), true, s.what);
    assert.equal(typing.composerText(s.rows, { dropGhost: true, drawnOnly: true }), null, `${s.what}: no drawn box`);
    assert.equal(typing.composerText(s.rows, { dropGhost: true, boxless: true }), null, `${s.what}: no boxless caret`);
    assert.equal(typing.workingRowShows(s.rows), true, `${s.what}: no box says no turn runs`);
    assert.equal((typing.enterRefusal(s.rows, MESSAGE) || {}).blockedBy, 'shell', `${s.what}: the look before a message's Enter`);
  }
  for (const s of EMPTY) {
    assert.equal(typing.composerText(s.rows, { dropGhost: true, drawnOnly: true }), null, `${s.what}: no drawn box`);
    assert.equal(typing.composerShellMode(s.rows), false, `${s.what}: a \`❯\` box is no shell mode`);
    assert.equal(typing.composerDrawn(s.rows), true, `${s.what}: the caret row says Claude is up`);
  }
});

test('GUARD, the readers: a draft quoting `❯ s` or `❯ /model` in a known box reads as before', () => {
  const drafts = ['my terminal shows\n❯ s', 'switch with\n❯ /model', 'compare a---b first\n❯ s', 'the diff:\n--- old\n❯ /model'];
  for (const cols of [80, 44]) {
    for (const [key, top] of knownTops(cols)) {
      for (const draft of drafts) {
        const [first, ...rest] = draft.split('\n');
        const rows = ['● Here is what changed in the deploy:', ...items(4), '', top, `❯ ${first}`, ...rest.map((l) => `  ${l}`), R.repeat(cols), PROMPT_FOOT];
        const want = [first, ...rest.map((l) => `  ${l}`)].join('\n');
        const what = `${JSON.stringify(draft)} under a ${key} top at ${cols}`;
        assert.equal(typing.composerText(rows, { dropGhost: true }), want, what);
        assert.equal(typing.composerText(rows, { dropGhost: true, drawnOnly: true }), want, what);
        assert.equal(typing.composerText(rows), want, what);
        assert.equal(typing.composerShellMode(rows), false, what);
        assert.equal(typing.composerDrawn(rows), true, what);
        assert.equal(typing.workingRowShows(rows), false, what);
        // And under an older box: the draft's own box is still the one read.
        const under = ['● Here is what changed in the deploy:', ...olderBox(cols, 'old words'), '', top, `❯ ${first}`, ...rest.map((l) => `  ${l}`), R.repeat(cols), PROMPT_FOOT];
        assert.equal(typing.composerText(under, { dropGhost: true, drawnOnly: true }), want, `${what}, an older box above`);
      }
    }
  }
  for (const s of KNOWN_UNDER_OLDER) {
    assert.equal(typing.composerText(s.rows, { dropGhost: true, drawnOnly: true }), '', `${s.what}: the box at the bottom is read`);
    const holding = s.rows.map((l, i) => (i === s.rows.length - 3 ? '❯ current words' : l));
    assert.equal(typing.composerText(holding, { dropGhost: true, drawnOnly: true }), 'current words', `${s.what}, holding words`);
  }
  for (const s of ECHO) {
    assert.equal(typing.composerShellMode(s.rows), false, s.what);
    assert.equal(typing.composerText(s.rows, { dropGhost: true, drawnOnly: true }), '', s.what);
  }
});

test('GUARD, the readers: a `!` box over a box no reading knows is the box, in shell mode; a draft in a box no reading knows under an older `❯` box is no box', () => {
  assert.equal(SHELL_OVER.length, 16);
  assert.equal(DRAFT_UNDER.length, 8);
  for (const s of SHELL_OVER) {
    const text = s.bang.replace(/^!\s?/, '').trim();
    assert.equal(typing.composerShellMode(s.rows), true, `${s.what}: shell mode`);
    assert.equal(typing.composerText(s.rows, { dropGhost: true, drawnOnly: true }), text, `${s.what}: the \`!\` box is the box read`);
    assert.equal(typing.composerText(s.rows, { dropGhost: true }), text, `${s.what}: the draft read is the \`!\` box's`);
    assert.equal((typing.enterRefusal(s.rows, MESSAGE) || {}).blockedBy, 'shell', `${s.what}: the look before a message's Enter`);
  }
  for (const s of DRAFT_UNDER) {
    assert.equal(typing.composerText(s.rows, { dropGhost: true, drawnOnly: true }), null, `${s.what}: no drawn box`);
    assert.equal(typing.composerShellMode(s.rows), false, `${s.what}: no shell mode`);
    assert.equal(typing.workingRowShows(s.rows), true, `${s.what}: no box says no turn runs`);
    assert.notEqual(typing.composerText(s.rows, { dropGhost: true }), '', `${s.what}: the draft is never read as an empty box`);
  }
});

test('the restart\'s hint (lib/pane boxBottomRow keeps its scan): under a box no reading knows with an older box above, a footer that counts work still holds the first /exit', () => {
  const work = '  ⏵⏵ auto mode on (shift+tab to cycle) · 1 shell, 1 monitor · ↓ to manage';
  for (const s of OLDER) {
    const hint = pane.parseBackgroundHint([...s.rows.slice(0, -1), work]);
    assert.ok(hint && hint.total === 2, `${s.what}: ${JSON.stringify(hint)}`);
  }
});

test('the prompt fixtures: none holds a box no reading knows where composerBox\'s scan reaches, so every answer read off them is as before', () => {
  const files = [];
  (function walk(d) {
    for (const n of fs.readdirSync(d).sort()) {
      const p = path.join(d, n);
      if (fs.statSync(p).isDirectory()) walk(p);
      else if (n.endsWith('.txt')) files.push(p);
    }
  })(path.join(__dirname, 'fixtures'));
  assert.ok(files.length >= 50, `the fixtures: ${files.length}`);
  const RULE = /^[─━—–_=-]{3,}$/;
  for (const f of files) {
    const rows = fs.readFileSync(f, 'utf8').split('\n').map((l) => pane.stripAnsi(l).replace(/\s+$/, ''));
    let last = rows.length - 1;
    while (last >= 0 && !rows[last].trim()) last -= 1;
    // composerBox's own walk, up to the box it returns: an unread box met on the way would change it.
    for (let i = last; i >= Math.max(1, last - 20); i--) {
      const shellMode = /^!(?:\s|$)/.test(rows[i]);
      if (!(shellMode || /^\s*❯/.test(rows[i]))) continue;
      let bottom = -1;
      for (let j = i + 1; j <= last; j++) { if (RULE.test(rows[j])) { bottom = j; break; } }
      if (!pane.boxTopRule(rows[i - 1], bottom >= 0 ? rows[bottom] : undefined)) {
        assert.ok(!(bottom >= 0 && typing.unreadTop(rows[i - 1], rows[bottom])), `${path.relative(__dirname, f)}: row ${i - 1} ${JSON.stringify(rows[i - 1])} is a top no reading knows`);
        continue;
      }
      if (shellMode && bottom < 0) continue;
      break;
    }
  }
});

// ---- 1. an older box above a `!` box under an unknown top: the daemon's three paths ------------

test('1, a message with its Enter: the pump types nothing into a `!` box under an unknown top with an older box above', async (t) => {
  nothingTyped(await drive(t, 'msg', message, OLDER));
});

test('1, a slash command (/context): the queue types nothing into a `!` box under an unknown top with an older box above', async (t) => {
  nothingTyped(await drive(t, 'ctx', slash, OLDER));
});

test('1, a shell command (shell: true): 409, no `!` and no command into a `!` box under an unknown top with an older box above', async (t) => {
  const seen = await drive(t, 'cmd', command, OLDER);
  nothingTyped(seen);
  cannotRead(seen);
});

// ---- 2. an empty `❯` box under an unknown top, or no box: the shell-command path ---------------

test('2, a shell command (shell: true): 409, no `!` and no paste into an empty `❯` box under an unknown top, or a caret row with no box', async (t) => {
  const seen = await drive(t, 'gap', command, EMPTY);
  nothingTyped(seen);
  cannotRead(seen);
});

// ---- GUARDS: a box the readers know still takes what it took ------------------------------------

test('GUARD: a known box with an older box above it is the box: the pump and the slash queue type into it', async (t) => {
  for (const [prefix, send, want] of [['kmsg', message, `${MESSAGE}\r`], ['kctx', slash, '/context\r']]) {
    for (const x of await drive(t, prefix, send, KNOWN_UNDER_OLDER)) {
      assert.ok(x.status === 200 || x.status === 202, why(x));
      assert.equal(x.typed + x.later, want, why(x));
    }
  }
});

test('GUARD: a `!` echo in the history above a known box does not refuse: the pump and the slash queue type', async (t) => {
  for (const [prefix, send, want] of [['emsg', message, `${MESSAGE}\r`], ['ectx', slash, '/context\r']]) {
    for (const x of await drive(t, prefix, send, ECHO)) {
      assert.ok(x.status === 200 || x.status === 202, why(x));
      assert.equal(x.typed + x.later, want, why(x));
    }
  }
});

test('GUARD: a `!` box over a box no reading knows keeps its shell mode: the pump and the slash queue type nothing', async (t) => {
  nothingTyped(await drive(t, 'smsg', message, SHELL_OVER));
  nothingTyped(await drive(t, 'sctx', slash, SHELL_OVER));
});

test('GUARD: a person\'s draft in a box no reading knows under an older `❯` box: the slash queue types nothing over it, the shell path answers 409 and types nothing', async (t) => {
  nothingTyped(await drive(t, 'dctx', slash, DRAFT_UNDER));
  const seen = await drive(t, 'dcmd', command, DRAFT_UNDER);
  nothingTyped(seen);
  cannotRead(seen);
});
