'use strict';
// The session list and /screen stop carrying Claude Code's queued items where
// they are not needed (appd 3.29): a list asked with `queue=count` carries the
// count and `certain` per row, no bodies; /screen carries `ccQueueHash` on every
// frame and leaves the items out when the client echoes that hash as `qheld`.
// A request without either is answered as before (items on the row and on
// every frame), minus the phantom items. Twenty sessions with large transcripts
// shaped like a busy lead's (test/ccqueue-tail.js); the bytes and times of both
// shapes are printed as diagnostics.
//
// PORT: taken from the kernel. SAFETY: the tmux sessions live on a private `-L`
// socket and run `cat`; data, state and Claude dirs are scratch; every
// HUGINN_* variable of the calling shell is dropped and no-owner-contact blanks
// the relay, the push key and the memory host.

require('./no-owner-contact'); // before any daemon is spawned
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const net = require('node:net');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { untilDrawn } = require('./until-drawn');
const { stopDaemon } = require('./stop-daemon');
const kit = require('./ccqueue-tail');

const TMUX_SOCK = `huginn-ccqf-${process.pid}`;
const N = 20;
const names = Array.from({ length: N }, (_, i) => `ccqf-${process.pid}-${i}`);
const A = names[0];
const B = names[1];
const SID = '00000000-0000-4000-8000-0000000000f1';
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
let tmp, token, daemon, base, stateDir;
const transcripts = {};

function freePort() {
  return new Promise((resolve, reject) => {
    const s = net.createServer();
    s.once('error', reject);
    s.listen(0, '127.0.0.1', () => { const { port } = s.address(); s.close(() => resolve(port)); });
  });
}
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' });
async function raw(pathname) {
  const t0 = process.hrtime.bigint();
  const res = await fetch(base + pathname, { headers: { authorization: `Bearer ${token}` } });
  const text = await res.text();
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  let body = null;
  try { body = JSON.parse(text); } catch { /* no body */ }
  return { status: res.status, body, bytes: Buffer.byteLength(text), ms };
}
const median = (xs) => [...xs].sort((a, b) => a - b)[Math.floor(xs.length / 2)];
const enqueueLine = (content, at) => JSON.stringify({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date(at).toISOString(), sessionId: SID, content }) + '\n';

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-ccqf-'));
  for (const d of ['state', 'data', 'claude', 'scratch', 'tx']) fs.mkdirSync(path.join(tmp, d));
  stateDir = path.join(tmp, 'state');
  for (const name of names) {
    tmux(['new-session', '-d', '-s', name, '-c', tmp, '-x', '80', '-y', '24', `sh -c 'printf "pane up\\n"; exec cat'`]);
  }
  for (const name of names) untilDrawn(TMUX_SOCK, name, /pane up/);
  await wait(1100); // the state stamp must be after the sessions' creation second
  const t0 = Date.now() - 3600_000;
  names.forEach((name, i) => {
    // A busy lead's last ~1.4 MB: 250 rounds, Claude Code's queue empty after
    // each, then what is really still waiting.
    const t = kit.busyRounds(kit.tail({ sid: SID, t0, step: 3 }).prompt('run the rounds'), 250);
    kit.typedAheadRound(t, 1, 'also run the linter');
    // Notifications whose leaving was never written, the shape that piled up
    // live (317 system items on 21 rows): queued, then nothing.
    for (let k = 0; k < 16; k++) t.toolRound(400).enqueue(kit.note(`gone-${i}-${k}`));
    if (name === A) t.toolRound().enqueue('for A only');
    if (name === B) t.toolRound().enqueue('for B first').enqueue('for B second');
    const file = path.join(tmp, 'tx', `${i}.jsonl`);
    kit.write(file, t);
    transcripts[name] = file;
    fs.writeFileSync(path.join(stateDir, name), JSON.stringify({ state: 'running', cwd: tmp, ts: Date.now(), sessionId: SID, transcript: file }));
  });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const port = await freePort();
  base = `http://127.0.0.1:${port}`;
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX)/.test(k)));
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
    try { if ((await raw('/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
});

after(async () => {
  try { tmux(['kill-server']); } catch { /* none left */ }
  await stopDaemon(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('twenty busy sessions: the list\'s bytes and time, both shapes (diagnostics), and no phantoms either way', async (t) => {
  const cold = await raw('/v1/sessions?preview=1');
  assert.equal(cold.status, 200);
  const runs = { full: [], count: [] };
  for (let i = 0; i < 3; i++) {
    runs.full.push(await raw('/v1/sessions?preview=1'));
    runs.count.push(await raw('/v1/sessions?preview=1&queue=count'));
  }
  const full = runs.full[0].body.sessions.filter((r) => names.includes(r.name));
  const queueBytes = full.reduce((n, r) => n + Buffer.byteLength(JSON.stringify(r.ccQueue)), 0);
  t.diagnostic(`first list after start (cold reads): ${cold.bytes} B, ${cold.ms.toFixed(0)} ms`);
  t.diagnostic(`list ?preview=1 (an older client): ${runs.full[0].bytes} B, median ${median(runs.full.map((r) => r.ms)).toFixed(0)} ms; ccQueue ${queueBytes} B`);
  t.diagnostic(`list ?preview=1&queue=count: ${runs.count[0].bytes} B, median ${median(runs.count.map((r) => r.ms)).toFixed(0)} ms`);

  // An older client's answer: the bodies, minus the phantoms.
  for (const r of full) {
    const want = r.name === A ? ['for A only'] : r.name === B ? ['for B first', 'for B second'] : [];
    assert.deepEqual(r.ccQueue.items.map((i) => i.text), want, `${r.name}: only what is still waiting`);
    assert.equal(r.ccQueue.certain, true, `${r.name}: read from the start, every round consistent`);
  }
  // A new client's: the count and certain, no bodies.
  const counted = runs.count[0].body.sessions.filter((r) => names.includes(r.name));
  assert.equal(counted.length, N);
  for (const r of counted) {
    assert.deepEqual(Object.keys(r.ccQueue).sort(), ['certain', 'count'], `${r.name}: no item bodies on the row`);
    assert.equal(r.ccQueue.count, r.name === A ? 1 : r.name === B ? 2 : 0);
  }
  assert.ok(runs.count[0].bytes < runs.full[0].bytes, 'the count shape is the smaller one');
});

async function screen(name, qheld) {
  return raw(`/v1/sessions/${name}/screen${qheld === undefined ? '' : `?qheld=${encodeURIComponent(qheld)}`}`);
}

test('/screen: one hash per queue, no churn; the items only when the echoed hash is not the current one', async (t) => {
  const first = await screen(B);
  assert.equal(first.status, 200);
  t.diagnostic(`/screen bytes per frame, no hash echoed: ${first.bytes} B (ccQueue ${Buffer.byteLength(JSON.stringify(first.body.ccQueue))} B)`);
  assert.match(first.body.ccQueueHash, /^[0-9a-f]{16}$/);
  assert.deepEqual(first.body.ccQueue.items.map((i) => i.text), ['for B first', 'for B second'], 'no hash echoed: today\'s answer');
  const h = first.body.ccQueueHash;
  const again = await screen(B);
  assert.equal(again.body.ccQueueHash, h, 'the same queue, the same hash, frame after frame');

  const same = await screen(B, h);
  assert.equal(same.status, 200);
  assert.equal(same.body.ccQueueHash, h);
  assert.ok(!('ccQueue' in same.body), 'the client has these items: only the hash');
  t.diagnostic(`/screen bytes per frame, queue unchanged: ${same.bytes} B with the hash echoed vs ${first.bytes} B without`);
  assert.ok(same.bytes < first.bytes);

  for (const [why, q] of [['stale', '0123456789abcdef'], ['unknown', 'not-a-hash'], ['none held', '']]) {
    const r = await screen(B, q);
    assert.deepEqual(r.body.ccQueue.items.map((i) => i.text), ['for B first', 'for B second'], `${why}: the items`);
    assert.equal(r.body.ccQueueHash, h);
  }

  // The text changes: a new hash and the items, to a client that echoes the old one.
  fs.appendFileSync(transcripts[B], enqueueLine('for B third', Date.now()));
  const changed = await screen(B, h);
  assert.notEqual(changed.body.ccQueueHash, h);
  assert.deepEqual(changed.body.ccQueue.items.map((i) => i.text), ['for B first', 'for B second', 'for B third']);
  // The order changes (Up pulled the first back; it was typed in again last).
  const h2 = changed.body.ccQueueHash;
  fs.appendFileSync(transcripts[B], [
    JSON.stringify({ type: 'queue-operation', operation: 'popAll', timestamp: new Date().toISOString(), sessionId: SID, content: 'for B first' }),
  ].join('\n') + '\n' + enqueueLine('for B first', Date.now() + 1));
  const reordered = await screen(B, h2);
  assert.notEqual(reordered.body.ccQueueHash, h2);
  assert.deepEqual(reordered.body.ccQueue.items.map((i) => i.text), ['for B second', 'for B third', 'for B first']);
});

test('one session\'s queue never leaks into another\'s, by item or by hash', async () => {
  const a = await screen(A);
  const b = await screen(B);
  assert.deepEqual(a.body.ccQueue.items.map((i) => i.text), ['for A only']);
  assert.ok(b.body.ccQueue.items.every((i) => !i.text.includes('for A')));
  assert.notEqual(a.body.ccQueueHash, b.body.ccQueueHash);
  // A client that wrongly echoes A's hash to B gets B's items, never "unchanged".
  const crossed = await screen(B, a.body.ccQueueHash);
  assert.ok(crossed.body.ccQueue.items.length >= 2);
  assert.ok(crossed.body.ccQueue.items.every((i) => !i.text.includes('for A')));
  const plain = (await raw('/v1/sessions?queue=count')).body.sessions;
  assert.equal(plain.find((r) => r.name === A).ccQueue.count, 1);
});
