'use strict';
// `ccQueue` on the session list row and on /screen: the messages still waiting
// in Claude Code's own input queue, replayed from the transcript's
// `queue-operation` records (lib/ccqueue.js).
//
// PORT: taken from the kernel. SAFETY: the tmux sessions live on a private `-L`
// socket and run `cat`; data, state and Claude dirs are scratch; every
// HUGINN_* variable of the calling shell is dropped and no-owner-contact blanks
// the relay, the push key and the memory host.

require('./no-owner-contact'); // before any daemon is spawned
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { untilDrawn } = require('./until-drawn');

const TMUX_SOCK = `huginn-ccq-${process.pid}`;
const QUEUED = `ccq-${process.pid}-q`;
const SHELL = `ccq-${process.pid}-s`;
const SID = '00000000-0000-4000-8000-000000000002';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let tmp, token, daemon, base, stateDir, transcript;

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.once('error', reject);
    s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
  });
}
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
function writeState(name, fields) {
  fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'running', cwd: tmp, ts: Date.now(), ...fields }));
}
const rec = (operation, content, at) => JSON.stringify({
  type: 'queue-operation', operation, timestamp: new Date(at).toISOString(), sessionId: SID,
  ...(content === undefined ? {} : { content }),
});

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-ccq-'));
  for (const d of ['state', 'data', 'claude', 'scratch']) fs.mkdirSync(path.join(tmp, d));
  stateDir = path.join(tmp, 'state');
  for (const name of [QUEUED, SHELL]) {
    tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', `sh -c 'printf "pane up\\n"; exec cat'`]);
    untilDrawn(TMUX_SOCK, name, /pane up/);
  }
  await wait(1100); // the state stamp must be after the session's creation second
  const now = Date.now();
  transcript = path.join(tmp, 'queued.jsonl');
  fs.writeFileSync(transcript, [
    JSON.stringify({ type: 'user', message: { content: 'start working' } }),
    rec('enqueue', 'please also do this', now - 2000),
    rec('enqueue', '<task-notification>\n<task-id>t1</task-id>\n</task-notification>', now - 1500),
    rec('enqueue', 'L'.repeat(5000), now - 1000),
  ].join('\n') + '\n');
  writeState(QUEUED, { state: 'running', sessionId: SID, transcript });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const port = await freePort();
  base = `http://127.0.0.1:${port}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_APPD_|TMUX)/.test(k)));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_CLAUDE_BIN: path.join(tmp, 'no-claude-binary'),
    },
    stdio: 'ignore',
  });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
});

after(async () => {
  try { tmux(['kill-server']); } catch { /* none left */ }
  if (daemon && daemon.exitCode === null) {
    const gone = new Promise((r) => daemon.once('exit', r));
    daemon.kill('SIGTERM');
    await Promise.race([gone, wait(5_000)]);
  }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

function checkQueue(q, where) {
  assert.ok(q, `${where}: ccQueue present`);
  assert.equal(q.certain, true, where);
  // The notification is the harness's, never a queued message (appd 3.29).
  assert.equal(q.items.length, 2, where);
  assert.equal(q.count, 2, where);
  const [typed, long] = q.items;
  assert.equal(typed.text, 'please also do this');
  assert.equal(typed.editable, true, `${where}: a typed message is editable`);
  assert.ok(q.items.every((i) => i.system === false), `${where}: no system item on the wire`);
  assert.equal(long.truncated, true, `${where}: over 4 KB is cut on the wire`);
  assert.ok(Buffer.byteLength(long.text) <= 4096);
  assert.equal(typed.truncated, false);
  assert.match(typed.id, /^[0-9a-f]{12}$/);
  assert.equal(typeof typed.at, 'number');
}

test('the session row and /screen carry ccQueue; a session with no transcript says null', async () => {
  const list = await api('/v1/sessions');
  assert.equal(list.status, 200);
  const row = list.body.sessions.find((r) => r.name === QUEUED);
  checkQueue(row.ccQueue, 'row');
  const shell = list.body.sessions.find((r) => r.name === SHELL);
  assert.ok(shell, 'the plain session is listed');
  assert.ok('ccQueue' in shell, 'the field is always on the row');
  assert.equal(shell.ccQueue, null);

  const scr = await api(`/v1/sessions/${QUEUED}/screen`);
  assert.equal(scr.status, 200);
  checkQueue(scr.body.ccQueue, 'screen');
  assert.deepEqual(scr.body.ccQueue.items.map((i) => i.id), row.ccQueue.items.map((i) => i.id), 'the same ids both ways');
  const plain = await api(`/v1/sessions/${SHELL}/screen`);
  assert.equal(plain.status, 200);
  assert.equal(plain.body.ccQueue, null);
});

test('new queue records are picked up on the next look; Up pulls the typed one back out', async () => {
  fs.appendFileSync(transcript, rec('popAll', 'please also do this', Date.now()) + '\n');
  const scr = await api(`/v1/sessions/${QUEUED}/screen`);
  assert.equal(scr.body.ccQueue.items.length, 1);
  assert.ok(scr.body.ccQueue.items.every((i) => i.text !== 'please also do this'));
  const row = (await api('/v1/sessions')).body.sessions.find((r) => r.name === QUEUED);
  assert.equal(row.ccQueue.items.length, 1);
});

test('idle for more than 10 s: what was queued before the idle began is not pending, and the queue is known empty', async () => {
  // Stamped now (a stamp from before the tmux session was made would read as a
  // dead session's state file), then the guard waited out: the idle state and
  // the last queue record are both more than 10 s old. Claude Code takes its
  // queue the moment a turn ends, so an item from before is not waiting
  // (appd 3.29: it used to stay listed, uncertain, for as long as it sat).
  writeState(QUEUED, { state: 'idle', sessionId: SID, transcript });
  await wait(10_500);
  const scr = await api(`/v1/sessions/${QUEUED}/screen`);
  assert.deepEqual(scr.body.ccQueue.items, []);
  assert.equal(scr.body.ccQueue.certain, true);
  const row = (await api('/v1/sessions?queue=count')).body.sessions.find((r) => r.name === QUEUED);
  assert.deepEqual(row.ccQueue, { certain: true, count: 0 });
});
