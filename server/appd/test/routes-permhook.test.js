'use strict';
// /answer through a waiting PermissionRequest hook (lib/permhook.js), against a
// throwaway daemon and a private tmux socket — same isolation as routes-answer.
// A simulated hook claims the decision the way hooks/huginn-permission-hook does
// (rename <id>.ans -> <id>.taken); the pane runs `cat`, so a typed digit would be
// echoed onto it and is detectable.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

let PORT = 12500 + (process.pid % 300); // 12500-12799 (port-blocks.test.js checks for overlaps)
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');
const { stopDaemon } = require('./stop-daemon');
const TMUX_SOCK = `huginn-test-ph-${process.pid}`;
let tmp, token, daemon, stateDir;

// The live Claude Code 2.1.296 Bash dialog shape: a top rule, the command between
// two dashed rules, then the selector.
const RULE = '─'.repeat(60);
const DASH = '╌'.repeat(60);
const PROMPT = [
  RULE,
  ' Bash command',
  DASH,
  ' touch probe.txt',
  DASH,
  ' Do you want to proceed?',
  ' ❯ 1. Yes',
  '   2. Yes, and do not ask again',
  '   3. No',
  '',
  ' Esc to cancel',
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
  try { body = await res.json(); } catch { /* none */ }
  return { status: res.status, body };
}
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
/**
 * Waits for what a test expects to see instead of a fixed time: fn is asked every 50 ms until it
 * returns something truthy (returned), and the test fails with `what` after `ms`. A fixed wait
 * lost on a loaded host: the trust dialog's stub is a node process, and on a starved CPU it had
 * not drawn its dialog 600 ms after tmux started it (reproduced with CPUQuota=10%, three of three).
 */
async function until(fn, what, ms = 20_000) {
  const end = Date.now() + ms;
  for (;;) {
    const got = await fn();
    if (got) return got;
    if (Date.now() > end) assert.fail(`${typeof what === 'function' ? what() : what} (waited ${ms} ms)`);
    await wait(50);
  }
}
const screenWithPrompt = async (name) => {
  const { body } = await api(`/v1/sessions/${name}/screen`);
  return body && body.prompt ? body : null;
};

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-ph-'));
  stateDir = path.join(tmp, 'state');
  fs.mkdirSync(stateDir);
  fs.mkdirSync(path.join(tmp, 'data'));
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  PORT = await freePortInBlock(12500, PORT, 300);   // another run of this file may hold the block's pick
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
      HUGINN_APPD_STATE_DIR: stateDir,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let saidByDaemon = '';   // what this daemon prints, for ownDaemon
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  daemon.on('error', (e) => { throw e; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not yet */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/rounds')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
});
after(async () => {
  try { sh('tmux', ['kill-server']); } catch { /* none */ }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

let n = 0;
async function questionSession() {
  const name = `ph-${process.pid}-${n++}`;
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30', `sh -c 'printf "${PROMPT}\\n"; cat'`]);
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'attention', sessionId: `sid-${name}`, ts: Date.now() }));
  const body = await until(() => screenWithPrompt(name), 'the fake question is on screen');
  return { name, fingerprint: body.prompt.fingerprint };
}
function writeReq(name, fields) {
  const dir = path.join(stateDir, '.perm', name);
  fs.mkdirSync(dir, { recursive: true });
  const id = `${Date.now()}000000-${process.pid}`;
  fs.writeFileSync(path.join(dir, `${id}.json`), JSON.stringify({
    v: 1, id, pid: process.pid, sessionId: `sid-${name}`, ts: Date.now(), ...fields,
  }));
  return { dir, id };
}
/** A hook that claims whatever answer appears. Resolves the decision it got. */
function fakeHook(dir, id) {
  return new Promise((resolve) => {
    const iv = setInterval(() => {
      try {
        fs.renameSync(path.join(dir, `${id}.ans`), path.join(dir, `${id}.taken`));
        clearInterval(iv);
        resolve(JSON.parse(fs.readFileSync(path.join(dir, `${id}.taken`), 'utf8')));
      } catch { /* not yet */ }
    }, 20);
    setTimeout(() => { clearInterval(iv); resolve(null); }, 8000);
  });
}
const typedOnPane = (name) => sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`])
  .split('\n').some((l) => /^\s*[0-9]\s*$/.test(l));

test('a tap with a matching hook waiting is delivered THROUGH the hook, and nothing is typed', async () => {
  const { name, fingerprint } = await questionSession();
  const { dir, id } = writeReq(name, { tool: 'Bash', input: { command: 'touch probe.txt' } });
  const got = fakeHook(dir, id);
  const r = await api(`/v1/sessions/${name}/answer`, { method: 'POST', body: JSON.stringify({ option: 1, fingerprint }) });
  assert.equal(r.status, 200);
  assert.equal(r.body.via, 'hook');
  assert.deepEqual(await got, { hookSpecificOutput: { hookEventName: 'PermissionRequest', decision: { behavior: 'allow' } } });
  await wait(300);
  assert.equal(typedOnPane(name), false, 'no digit reached the pane');
});

test('"No" through the hook is a deny that interrupts, like the TUI', async () => {
  const { name, fingerprint } = await questionSession();
  const { dir, id } = writeReq(name, { tool: 'Bash', input: { command: 'touch probe.txt' } });
  const got = fakeHook(dir, id);
  const r = await api(`/v1/sessions/${name}/answer`, { method: 'POST', body: JSON.stringify({ option: 3, fingerprint }) });
  assert.equal(r.body.via, 'hook');
  assert.equal((await got).hookSpecificOutput.decision.interrupt, true);
});

test('a hook that never claims the answer: it is withdrawn and the digit is typed as before', async () => {
  const { name, fingerprint } = await questionSession();
  const { dir } = writeReq(name, { tool: 'Bash', input: { command: 'touch probe.txt' } });
  const r = await api(`/v1/sessions/${name}/answer`, { method: 'POST', body: JSON.stringify({ option: 1, fingerprint }) });
  assert.equal(r.status, 200);
  assert.equal(r.body.via, undefined);
  await until(() => typedOnPane(name), 'the keystroke path answered it');
  assert.deepEqual(fs.readdirSync(dir).filter((f) => !f.endsWith('.json')), [], 'no answer left for a late hook');
});

test('a request for a DIFFERENT prompt is ignored: keys, and the stale hook gets nothing', async () => {
  const { name, fingerprint } = await questionSession();
  const { dir, id } = writeReq(name, { tool: 'Bash', input: { command: 'rm -rf /srv/other' } });
  const r = await api(`/v1/sessions/${name}/answer`, { method: 'POST', body: JSON.stringify({ option: 1, fingerprint }) });
  assert.equal(r.body.via, undefined);
  assert.equal(fs.existsSync(path.join(dir, `${id}.ans`)), false);
});

test('"Yes, and do not ask again" changes standing permissions, so it always goes to the keys', async () => {
  const { name, fingerprint } = await questionSession();
  writeReq(name, { tool: 'Bash', input: { command: 'touch probe.txt' } });
  const r = await api(`/v1/sessions/${name}/answer`, { method: 'POST', body: JSON.stringify({ option: 2, fingerprint }) });
  assert.equal(r.body.via, undefined);
});

test('a request from a previous claude in the same tmux name (other session id) is ignored', async () => {
  const { name, fingerprint } = await questionSession();
  const { dir, id } = writeReq(name, { tool: 'Bash', input: { command: 'touch probe.txt' }, sessionId: 'sid-old' });
  const r = await api(`/v1/sessions/${name}/answer`, { method: 'POST', body: JSON.stringify({ option: 1, fingerprint }) });
  assert.equal(r.body.via, undefined);
  assert.equal(fs.existsSync(path.join(dir, `${id}.ans`)), false);
});

test('two live requests matching the same dialog: neither gets it, the keys answer', async () => {
  const { name, fingerprint } = await questionSession();
  const a = writeReq(name, { tool: 'Bash', input: { command: 'touch probe.txt' } });
  await wait(5);
  const dir = a.dir;
  const id2 = `${Date.now()}000001-${process.pid}`;
  fs.writeFileSync(path.join(dir, `${id2}.json`), JSON.stringify({
    v: 1, id: id2, pid: process.pid, sessionId: `sid-${name}`, ts: Date.now(), tool: 'Bash', input: { command: 'touch probe.txt' },
  }));
  const r = await api(`/v1/sessions/${name}/answer`, { method: 'POST', body: JSON.stringify({ option: 1, fingerprint }) });
  assert.equal(r.body.via, undefined);
  assert.deepEqual(fs.readdirSync(dir).filter((f) => f.endsWith('.ans')), []);
});

// ---- the unnumbered trust dialog (Claude Code 2.1.296) -------------------------

test('the unnumbered trust dialog is carded, and a tap moves the caret with arrows and presses Enter', async () => {
  const name = `trust-${process.pid}`;
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `${process.execPath} ${path.join(__dirname, 'fixtures', 'stub-trust.js')}`]);
  const body = await until(() => screenWithPrompt(name), 'the trust dialog is a card now');
  assert.equal(body.prompt.unnumbered, true);
  assert.deepEqual(body.prompt.options.map((o) => o.label), ['No, exit', 'Yes, I trust this folder']);
  const r = await api(`/v1/sessions/${name}/answer`, {
    method: 'POST', body: JSON.stringify({ option: 2, fingerprint: body.prompt.fingerprint }),
  });
  assert.equal(r.status, 200);
  assert.equal(r.body.via, 'arrows');
  let pane = '';
  await until(() => /chose: Yes, I trust this folder/.test(pane = sh('tmux', ['capture-pane', '-p', '-t', `=${name}:`])),
    () => `the stub did not report "chose: Yes, I trust this folder"; the pane shows ${JSON.stringify(pane)}`);
});

// ---- the second look before the keystroke --------------------------------------

test('a dialog that changes while the hook attempt waits gets no digit: the tap is refused', async () => {
  // The hand-off waits up to 2.5 s for a hook to claim the answer, and only then
  // does the keystroke path type — into whatever the pane shows by then. Here a
  // different command's prompt (same words, same rows) takes the screen during
  // that wait; the digit meant for the first must not land on it.
  const name = `ph-${process.pid}-swap`;
  const trigger = path.join(tmp, `${name}.swap`);
  const out = path.join(tmp, `${name}.keys`);
  const other = PROMPT.replace('touch probe.txt', 'rm -rf ~');
  sh('tmux', ['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'printf "${PROMPT}\\n"; while [ ! -f ${trigger} ]; do sleep 0.05; done; `
    + `printf "\\033[2J\\033[H${other}\\n"; stty -echo; cat > ${out}'`]);
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'attention', sessionId: `sid-${name}`, ts: Date.now() }));
  const body = await until(() => screenWithPrompt(name), 'the first dialog is on screen');
  // A live hook for the first command that never claims anything.
  writeReq(name, { tool: 'Bash', input: { command: 'touch probe.txt' } });
  const answering = api(`/v1/sessions/${name}/answer`, {
    method: 'POST', body: JSON.stringify({ option: 1, fingerprint: body.prompt.fingerprint }),
  });
  await wait(500);
  fs.writeFileSync(trigger, '');
  const r = await answering;
  assert.equal(r.status, 409, JSON.stringify(r.body));
  assert.equal(r.body.reason, 'changed');
  await wait(400);
  assert.equal(fs.existsSync(out) ? fs.readFileSync(out, 'utf8') : '', '', 'no digit reached the second dialog');
});
