'use strict';
// POST /v1/sessions/<name>/queued/<id>/delete when Claude Code's queue has
// emptied, through the real daemon: Up pulls nothing back, the recalled line is
// cleared, the answer is `gone` ("This message isn't queued any more"), and the
// ccQueue that rides on it no longer lists the stale message
// (QueueTracker.emptied). The pane script itself is driven in
// queueedit-gone.test.js; this is the route's answer.
//
// The pane is a stand-in that draws a bare prompt once and keeps every byte
// typed at it: nothing is queued in it, so Up writes no `popAll` record. The
// transcript lists one typed message that Claude Code no longer holds (taken
// with no record the replay could pair).
//
// SAFETY: tmux on a private `-L` socket; data, state and Claude dirs scratch;
// every HUGINN_* variable of the calling shell dropped; no-owner-contact blanks
// the relay, the push key and the memory host; the port comes out of this
// file's own block and the daemon answering on it is proven to be this one.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { untilDrawn } = require('./until-drawn');
const { freePortInBlock, ownDaemon } = require('./daemon-port');

let PORT = 29620 + (process.pid % 20);
const TMUX_SOCK = `huginn-qgone-${process.pid}`;
const NAME = `qg-${process.pid}`;
const SID = '00000000-0000-4000-8000-0000000000ca';
const RULE = '─'.repeat(60);
const STALE = 'also run the linter';
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
let tmp, token, daemon, base, keysFile;
let saidByDaemon = '';   // what this daemon prints, for ownDaemon

const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
const readOr = (f) => { try { return fs.readFileSync(f, 'latin1'); } catch { return ''; } };
const q = (s) => `'${String(s).replace(/'/g, "'\\''")}'`;
async function api(pathname, init = {}) {
  const res = await fetch(base + pathname, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* no body */ }
  return { status: res.status, body };
}
async function until(fn, ms, what) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    if (await fn()) return;
    await wait(50);
  }
  throw new Error(`timed out waiting for ${what}\n--- daemon ---\n${saidByDaemon.slice(-2000)}`);
}
const codes = (s) => [...s].map((c) => c.charCodeAt(0));

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-qgone-'));
  for (const d of ['state', 'data', 'claude', 'scratch', 'shim']) fs.mkdirSync(path.join(tmp, d));
  const shim = path.join(tmp, 'shim', 'claude');
  fs.writeFileSync(shim, '#!/bin/sh\nexit 0\n', { mode: 0o755 });

  // A bare prompt mid-turn, drawn once; every byte typed at it is kept.
  keysFile = path.join(tmp, 'pane.keys');
  const frame = path.join(tmp, 'pane.frame');
  fs.writeFileSync(frame, `${['● working on it', '', RULE, '❯ ', RULE, '  [x] Fable 5.2 · ctx 5%'].join('\n')}\n`);
  tmux(['new-session', '-d', '-s', NAME, '-c', tmp, '-x', '100', '-y', '30',
    `sh -c 'cat ${q(frame)}; stty raw -echo; exec cat > ${q(keysFile)}'`]);
  untilDrawn(TMUX_SOCK, NAME, /Fable 5\.2/);
  await wait(1100); // a state stamp must be after the session's creation second

  // The transcript lists a typed message Claude Code no longer holds.
  const transcript = path.join(tmp, 'cc.jsonl');
  const at = Date.now() - 5000;
  fs.writeFileSync(transcript, [
    JSON.stringify({ type: 'user', message: { content: 'start working' }, timestamp: new Date(at).toISOString(), sessionId: SID }),
    JSON.stringify({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date(at + 1000).toISOString(), sessionId: SID, content: STALE }),
  ].join('\n') + '\n');
  fs.writeFileSync(path.join(tmp, 'state', NAME), JSON.stringify({
    state: 'running', sessionId: SID, transcript, cwd: tmp, ts: Date.now(),
  }));

  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  PORT = await freePortInBlock(29620, PORT);   // another run of this file may hold the block's pick
  base = `http://127.0.0.1:${PORT}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      PATH: `${path.join(tmp, 'shim')}:${process.env.PATH}`,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: path.join(tmp, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(tmp, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(tmp, 'scratch'),
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_STARTUP_GRACE_MS: '0',
      HUGINN_APPD_QUEUE_EDIT_WAIT_MS: '8000',
      HUGINN_CLAUDE_BIN: shim,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemon.stdout.on('data', (b) => { saidByDaemon += b; });
  daemon.stderr.on('data', (b) => { saidByDaemon += b; });
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(daemon, () => saidByDaemon, PORT);   // what answered is this daemon, or the error says what it printed
});

after(async () => {
  if (daemon && daemon.exitCode === null && daemon.signalCode === null) {
    const gone = new Promise((r) => { daemon.once('exit', r); });
    daemon.kill('SIGTERM');
    await Promise.race([gone, wait(5_000)]);
  }
  try { tmux(['kill-server']); } catch { /* none left */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('delete on a message Claude Code no longer holds: gone, nothing typed, and the answer\'s ccQueue without it', async () => {
  const scr = await api(`/v1/sessions/${NAME}/screen`);
  assert.equal(scr.status, 200);
  assert.ok(scr.body.ccQueue, 'ccQueue present');
  assert.deepEqual(scr.body.ccQueue.items.map((i) => [i.text, i.editable]), [[STALE, true]], 'listed, and offered for editing');
  const [stale] = scr.body.ccQueue.items;

  const del = await api(`/v1/sessions/${NAME}/queued/${stale.id}/delete`, { method: 'POST', body: '{}' });
  assert.equal(del.status, 200);
  assert.deepEqual([del.body.ok, del.body.result, del.body.error], [false, 'gone', 'This message isn\'t queued any more'],
    JSON.stringify(del.body));
  assert.ok(del.body.ccQueue, 'the fresh queue rides on the answer');
  assert.deepEqual(del.body.ccQueue.items, [], 'the stale message is not listed any more');
  assert.deepEqual([del.body.ccQueue.count, del.body.ccQueue.certain], [0, true]);

  // What reached the pane: Up, then the clear's C-u; no text, no Enter.
  await until(() => codes(readOr(keysFile)).includes(0x15), 10_000, 'the clear to reach the pane');
  const keys = readOr(keysFile);
  assert.ok(!keys.includes(STALE), 'the message was never typed');
  assert.ok(!codes(keys).includes(13) && !codes(keys).includes(10), 'nothing was submitted');
  assert.match(keys.replace(/[^ -~]/g, ''), /^(\[A|OA)$/, 'one Up, and nothing printable besides');

  const again = await api(`/v1/sessions/${NAME}/screen`);
  assert.deepEqual(again.body.ccQueue.items, [], 'the next look agrees');
});
