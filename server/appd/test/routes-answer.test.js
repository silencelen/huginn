'use strict';
// The first route-level test for huginn-appd, and the regression test for the
// /answer fingerprint guard found in the 2026-08 audit (finding L1).
//
// THE FIRST ROUTE-LEVEL TEST FOR THE DAEMON.
//
// Everything else in test/ covers lib/*.js. Nothing loaded huginn-appd.js or
// started its server, so a guard living in the 3,200-line route file could be
// opt-in for months without a red build — which is exactly what happened to the
// one below, and to the rename route beside it.
//
// The harness is cheap because the daemon was already built to be isolated:
// HUGINN_APPD_PORT / _BIND / _DATA / _TOKEN_FILE give a throwaway instance that
// cannot touch the running one, its accounts store, or its chats. Add to it
// whenever a route grows a rule worth keeping.
//
// SAFETY: this test never touches a real session. It creates its own tmux
// session, draws a fake question into it with printf, answers THAT, and kills it.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 8788 + (process.pid % 900);          // avoid the live daemon's 8787
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const SESSION = `audit-fp-${process.pid}`;
let BASE = `http://127.0.0.1:${PORT}`;
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
// Private tmux socket shared with the daemon under test (HUGINN_APPD_TMUX_SOCKET),
// so a session leaked by a SIGKILL never surfaces in the operator's desktop.
// `-L`, not TMUX_TMPDIR: an inherited $TMUX overrides the latter but never -L.
const TMUX_SOCK = `huginn-test-${process.pid}`;

let tmp, token, daemon;

/** The pane a live single-select question actually draws: a caret-marked run of
 *  numbered options and a footer, with none of the ordinary chrome (composer,
 *  status line, mode hint, spinner) that would mark the run as history. */
const FAKE_PROMPT = [
  'Do you want to create probe.txt?',
  '',
  '❯ 1. Yes',
  '  2. Yes, and do not ask again',
  '  3. No',
  '',
  'Enter to select · Esc to cancel',
].join('\\n');

function sh(cmd, args) {
  if (cmd === 'tmux') args = ['-L', TMUX_SOCK, ...args];
  return execFileSync(cmd, args, { encoding: 'utf8' });
}

async function api(pathname, init = {}) {
  const res = await fetch(BASE + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* some responses have no body */ }
  return { status: res.status, body };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-it-'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  fs.mkdirSync(path.join(tmp, 'data'));

  PORT = await freePortInBlock(8788, PORT, 900);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let saidByDaemon = '';   // what this daemon prints, for ownDaemon
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  // An unresolvable binary or a bad env would otherwise hang the whole suite on
  // the readiness loop instead of saying what went wrong.
  daemon.on('error', (e) => { throw e; });

  for (let i = 0; i < 300; i++) { // 30s cap: parallel gradle load on this host has pushed daemon start past 10s
    try {
      const r = await api('/v1/ping');
      if (r.status === 200) break;
    } catch { /* not listening yet */ }
    await new Promise((r) => setTimeout(r, 100));
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);   // what answered is this daemon, or the error says what it printed
  // ⚠ IS THE DAEMON ON THIS PORT ACTUALLY OURS? The formula above gives few
  // slots, and a daemon leaked by an earlier run — a test process killed before
  // after() could fire — sits on one, answers /v1/ping happily because ping
  // needs no token, and rejects OURS. That surfaced once as twelve tests failing
  // with `401 unauthorized`, which reads like a code bug and is not one. So ask
  // an AUTHENTICATED question before trusting the port, and say plainly what is
  // wrong: `ss -ltnp | grep <port>` then kill it.
  const own = await api('/v1/rounds');
  if (own.status === 401) {
    throw new Error(`port ${PORT} is held by another huginn-appd, probably one leaked by an earlier `
      + `test run — it refuses our token. Find it with: ss -ltnp | grep ${PORT}`);
  }

  // A pane of our own, holding a question that is ours to answer. `cat` keeps
  // the shell from drawing a prompt underneath, which would read as chrome and
  // (correctly) make detectPrompt call the run history.
  sh('tmux', ['new-session', '-d', '-s', SESSION, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'printf "${FAKE_PROMPT}\\n"; cat'`]);
  await new Promise((r) => setTimeout(r, 700));
});

after(async () => {
  try { sh('tmux', ['kill-session', '-t', `=${SESSION}`]); } catch { /* already gone */ }
  // Reap the private server outright (-L targets only OUR socket, never default).
  try { sh('tmux', ['kill-server']); } catch { /* no server */ }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('the fixture pane is seen as a live question, with a fingerprint', async () => {
  const { status, body } = await api(`/v1/sessions/${SESSION}/screen`);
  assert.equal(status, 200);
  assert.ok(body.prompt, 'detectPrompt found no question in the fixture pane');
  assert.equal(body.prompt.question, 'Do you want to create probe.txt?');
  assert.deepEqual(body.prompt.options.map((o) => o.number), [1, 2, 3]);
  assert.match(body.prompt.fingerprint, /^[0-9a-f]{12}$/,
    'the prompt must ship with the fingerprint, so the client never computes one');
});

test('a stale fingerprint is refused — the guard is correct when it runs', async () => {
  const { status, body } = await api(`/v1/sessions/${SESSION}/answer`, {
    method: 'POST',
    body: JSON.stringify({ option: 3, fingerprint: 'deadbeef0000' }),
  });
  assert.equal(status, 409);
  assert.equal(body.reason, 'changed');
  assert.equal(body.ok, false);
});

test('an answer with no prompt on screen is refused as gone', async () => {
  const other = `${SESSION}-idle`;
  sh('tmux', ['new-session', '-d', '-s', other, '-c', tmp, 'cat']);
  try {
    const { status, body } = await api(`/v1/sessions/${other}/answer`, {
      method: 'POST',
      body: JSON.stringify({ option: 1, fingerprint: 'deadbeef0000' }),
    });
    assert.equal(status, 409);
    assert.equal(body.reason, 'gone');
  } finally {
    try { sh('tmux', ['kill-session', '-t', `=${other}`]); } catch { /* fine */ }
  }
});

// ---------------------------------------------------------------------------
// FINDING L1 (2026-08 audit): the guard is opt-in.
//
//     if (body.fingerprint && body.fingerprint !== live) { ...409... }
//
// An absent field and an empty string are both falsy, so both skip the check
// entirely and the digit is typed into whatever question is on the pane NOW.
// Both are producible by the shipping clients: HuginnClient omits the key for a
// null fingerprint, AnswerReceiver turns a blank extra into null via
// `ifBlank { null }`, and lib/fcm.js sends `String(fingerprint ?? '')`.
//
// The route's own comment says the host is where this guarantee lives. These
// two assertions are that comment, executable. Un-skip with the fix.
// ---------------------------------------------------------------------------

test('an answer with NO fingerprint is refused', async () => {
  const { status } = await api(`/v1/sessions/${SESSION}/answer`, {
    method: 'POST',
    body: JSON.stringify({ option: 3 }),
  });
  assert.equal(status, 400, 'the host must require the fingerprint, not trust the client to send one');
});

test('an answer with an EMPTY fingerprint is refused', async () => {
  // Kept separate from the case above on purpose: `''` is the value FCM puts on
  // the wire when an alert has no fingerprint, and it fails a truthiness check
  // rather than a presence check. Anyone rewriting the guard as
  // `if (!body.fingerprint) ...` will pass the first test and fail this one.
  const { status } = await api(`/v1/sessions/${SESSION}/answer`, {
    method: 'POST',
    body: JSON.stringify({ option: 3, fingerprint: '' }),
  });
  assert.equal(status, 400);
});

// ---------------------------------------------------------------------------
// The dialog's BODY is part of what a tap answers. Every Bash prompt asks "Do
// you want to proceed?" over the same rows, so the fingerprint of the question
// and the labels alone was one identity for every command: a Yes offered for
// one command was typed into the dialog for another. Dialogs drawn the 2.1.296
// way — the rules at the dialog's edge, every content row one column in.
// ---------------------------------------------------------------------------

const bashDialog = (cmd) => [
  '─'.repeat(80), ' Bash command', '╌'.repeat(80), ` ${cmd}`, '╌'.repeat(80),
  ' Do you want to proceed?', ' ❯ 1. Yes', '   2. Yes, and do not ask again', '   3. No', '',
  ' Esc to cancel',
].join('\\n');

/**
 * A pane showing the dialog for `first`, which becomes the dialog for `second`
 * when the trigger file appears — a parallel subagent's prompt taking the
 * screen once the first was answered elsewhere. Keystrokes land in `out`.
 */
function swappingDialog(suffix, first, second) {
  const name = `${SESSION}-${suffix}`;
  const trigger = path.join(tmp, `${suffix}.swap`);
  const out = path.join(tmp, `${suffix}.keys`);
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'printf "${bashDialog(first)}\\n"; while [ ! -f ${trigger} ]; do sleep 0.05; done; `
    + `printf "\\033[2J\\033[H${bashDialog(second)}\\n"; stty -echo; cat > ${out}'`]);
  return { name, trigger, out };
}
const paneOf = (name) => { try { return sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`]); } catch { return ''; } };

test('a tap for one command is refused when the pane now asks about ANOTHER (same words, same rows)', async () => {
  const { name, trigger, out } = swappingDialog('swap', 'rm -rf /tmp/scratch', 'rm -rf ~');
  try {
    let first = null;
    for (let i = 0; i < 50 && !(first && first.prompt); i++) {
      first = (await api(`/v1/sessions/${name}/screen`)).body;
      if (!(first && first.prompt)) await new Promise((r) => setTimeout(r, 100));
    }
    assert.ok(first && first.prompt, 'the first dialog is a live question');
    fs.writeFileSync(trigger, '');
    for (let i = 0; i < 50 && !paneOf(name).includes('rm -rf ~'); i++) await new Promise((r) => setTimeout(r, 100));
    assert.match(paneOf(name), /rm -rf ~/, 'precondition: the second dialog took the screen');
    const second = (await api(`/v1/sessions/${name}/screen`)).body;
    assert.deepEqual(second.prompt.options.map((o) => o.label), first.prompt.options.map((o) => o.label),
      'the rows a person taps are identical');
    assert.notEqual(second.prompt.fingerprint, first.prompt.fingerprint, 'but it is not the same question');

    const { status, body } = await api(`/v1/sessions/${name}/answer`, {
      method: 'POST', body: JSON.stringify({ option: 1, fingerprint: first.prompt.fingerprint }),
    });
    assert.equal(status, 409, JSON.stringify(body));
    assert.equal(body.reason, 'changed');
    await new Promise((r) => setTimeout(r, 400));
    assert.equal(fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '', '', 'nothing was typed at the other command');
  } finally {
    try { sh('tmux', ['kill-session', '-t', `=${name}`]); } catch { /* fine */ }
  }
});
