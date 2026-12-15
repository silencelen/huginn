'use strict';
// POST /v1/sessions/<name>/queued/<id>/delete when the message has left Claude
// Code's queue, through the real daemon. The answer is `gone` only on what the
// pane shows: Up recalled a line of history into the empty prompt (Claude Code
// does that only when nothing typed is queued), no pop arrived, and the prompt
// was cleared again. Then the ccQueue that rides on the answer no longer lists
// the stale message (QueueTracker.emptied). When Up shows nothing, nothing is
// proven: `unknown`, and the queue is left as it was. The pane script itself is
// driven in queueedit-gone.test.js; this is the route's answer.
//
// Two stand-ins: fixtures/fake-cc-history.js recalls a history line on Up;
// the other draws a bare prompt once and ignores every key. Each keeps every
// byte typed at it. Each transcript lists one typed message that Claude Code no
// longer holds (taken with no record the replay could pair).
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
const SID = '00000000-0000-4000-8000-0000000000ca';
const RULE = '─'.repeat(60);
const HISTORY = 'a prompt from an hour ago';
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
let tmp, token, daemon, base;
let saidByDaemon = '';   // what this daemon prints, for ownDaemon
const panes = {};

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

/** A session `name` whose pane runs `cmd`, and whose transcript lists `stale`, a message Claude Code no longer holds. */
function session(suffix, cmd, stale) {
  const name = `qg-${suffix}-${process.pid}`;
  const keys = path.join(tmp, `${suffix}.keys`);
  tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '100', '-y', '30', cmd(keys)]);
  untilDrawn(TMUX_SOCK, name, /Fable 5\.2/);
  const transcript = path.join(tmp, `${suffix}.jsonl`);
  const at = Date.now() - 5000;
  fs.writeFileSync(transcript, [
    JSON.stringify({ type: 'user', message: { content: 'start working' }, timestamp: new Date(at).toISOString(), sessionId: SID }),
    JSON.stringify({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date(at + 1000).toISOString(), sessionId: SID, content: stale }),
  ].join('\n') + '\n');
  return { name, keys, transcript, stale };
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-qgone-'));
  for (const d of ['state', 'data', 'claude', 'scratch', 'shim']) fs.mkdirSync(path.join(tmp, d));
  const shim = path.join(tmp, 'shim', 'claude');
  fs.writeFileSync(shim, '#!/bin/sh\nexit 0\n', { mode: 0o755 });

  // Up recalls a line of history; C-u clears it.
  panes.recall = session('recall', (keys) => `env HG_CCH_KEYS=${q(keys)} HG_CCH_HISTORY=${q(HISTORY)} `
    + `${q(process.execPath)} ${q(path.join(__dirname, 'fixtures', 'fake-cc-history.js'))}`, 'also run the linter');
  // A bare prompt drawn once: Up shows nothing.
  const frame = path.join(tmp, 'silent.frame');
  fs.writeFileSync(frame, `${['● working on it', '', RULE, '❯ ', RULE, '  [x] Fable 5.2 · ctx 5%'].join('\n')}\n`);
  panes.silent = session('silent', (keys) => `sh -c 'cat ${q(frame)}; stty raw -echo; exec cat > ${q(keys)}'`,
    'and update the docs');
  await wait(1100); // a state stamp must be after the sessions' creation second
  for (const p of Object.values(panes)) {
    fs.writeFileSync(path.join(tmp, 'state', p.name), JSON.stringify({
      state: 'running', sessionId: SID, transcript: p.transcript, cwd: tmp, ts: Date.now(),
    }));
  }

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

/** The stale message as the session lists it before the edit: certain, offered for editing. */
async function listedStale(p) {
  const scr = await api(`/v1/sessions/${p.name}/screen`);
  assert.equal(scr.status, 200);
  assert.ok(scr.body.ccQueue, 'ccQueue present');
  assert.deepEqual(scr.body.ccQueue.items.map((i) => [i.text, i.editable]), [[p.stale, true]], 'listed, and offered for editing');
  return scr.body.ccQueue.items[0];
}
/** What reached the pane, once the clear's C-u has: one Up, no text, no Enter. */
async function onlyUpAndClear(p) {
  await until(() => codes(readOr(p.keys)).includes(0x15), 10_000, 'the clear to reach the pane');
  const keys = readOr(p.keys);
  assert.ok(!keys.includes(p.stale), 'the message was never typed');
  assert.ok(!codes(keys).includes(13) && !codes(keys).includes(10), 'nothing was submitted');
  assert.match(keys.replace(/[^ -~]/g, ''), /^(\[A|OA)$/, 'one Up, and nothing printable besides');
}
/** What reached the pane when Up showed nothing: one Up, no clear key. A marker typed now proves nothing else is on its way. */
async function onlyUp(p) {
  tmux(['send-keys', '-t', `=${p.name}:`, '-l', 'Z']);
  await until(() => readOr(p.keys).includes('Z'), 10_000, 'the marker to reach the pane');
  const keys = readOr(p.keys);
  assert.match(keys.slice(0, keys.indexOf('Z')), /^\x1b(\[A|OA)$/, 'one Up, and no key into a prompt that showed nothing');
}

test('Up recalls history, the prompt is cleared: gone, and the answer\'s ccQueue without the stale message', async () => {
  const p = panes.recall;
  const stale = await listedStale(p);
  const del = await api(`/v1/sessions/${p.name}/queued/${stale.id}/delete`, { method: 'POST', body: '{}' });
  assert.equal(del.status, 200);
  assert.deepEqual([del.body.ok, del.body.result, del.body.error], [false, 'gone', 'This message isn\'t queued any more'],
    JSON.stringify(del.body));
  assert.ok(del.body.ccQueue, 'the fresh queue rides on the answer');
  assert.deepEqual(del.body.ccQueue.items, [], 'the stale message is not listed any more');
  assert.deepEqual([del.body.ccQueue.count, del.body.ccQueue.certain], [0, true]);
  await onlyUpAndClear(p);
  const again = await api(`/v1/sessions/${p.name}/screen`);
  assert.deepEqual(again.body.ccQueue.items, [], 'the next look agrees');
});

test('Up shows nothing in the prompt: unknown, no key after Up, and the queue is left as it was', async () => {
  const p = panes.silent;
  const stale = await listedStale(p);
  const del = await api(`/v1/sessions/${p.name}/queued/${stale.id}/delete`, { method: 'POST', body: '{}' });
  assert.equal(del.status, 200);
  assert.deepEqual([del.body.ok, del.body.result], [false, 'unknown'], JSON.stringify(del.body));
  assert.ok(del.body.error && !/isn't queued/.test(del.body.error), `says it is not known: ${del.body.error}`);
  assert.deepEqual(del.body.ccQueue.items.map((i) => [i.text, i.editable]), [[p.stale, true]], 'still listed, as before');
  assert.equal(del.body.ccQueue.certain, true);
  await onlyUp(p);
});
