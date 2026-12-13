'use strict';
// Screen shares end to end through a real daemon: the routes, the watch digest,
// the spool answered by the share tick, the requester check against REAL tmux
// (a private socket), and a restart. The asker is test/fixtures/share-asker.js,
// run in a window of a tmux session the way the MCP server runs in its pane.
// Attack list D1, D5, D8. No real `claude`, no push key, no Telegram.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { budget } = require('./load-budget');

// PORT ALLOCATION: this file owns 12240 + pid%20 -> 12240-12259.
let PORT = 12240 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
let saidFrom = 0;   // where the last-started daemon's lines start in its log
require('./retry-fetch');
require('./tmux-cleanup');
const TMUX_SOCK = `huginn-shares-test-${process.pid}`;
const ASKER = path.join(__dirname, 'fixtures', 'share-asker.js');

let tmp, stateDir, dataDir, token, daemon;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));
const sh = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, '-f', '/dev/null', ...args], { encoding: 'utf8' });

function png(w, h) {
  const b = Buffer.alloc(33 + 100, 5);
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]).copy(b, 0);
  b.writeUInt32BE(13, 8);
  b.write('IHDR', 12, 'latin1');
  b.writeUInt32BE(w, 16);
  b.writeUInt32BE(h, 20);
  return b;
}

async function api(p, { method = 'GET', client, body, headers = {} } = {}) {
  const res = await fetch(BASE + p, {
    method,
    headers: { authorization: `Bearer ${token}`, ...(client ? { 'x-huginn-client': client } : {}), ...(body && !Buffer.isBuffer(body) ? { 'content-type': 'application/json' } : {}), ...headers },
    body: body === undefined ? undefined : (Buffer.isBuffer(body) ? body : JSON.stringify(body)),
  });
  let json = null;
  try { json = await res.json(); } catch { /* not JSON */ }
  return { status: res.status, body: json };
}

let asks = 0;
/** Start an asker in a window of tmux session [from], parked under [session]'s spool; resolves with its answer. */
async function ask(session, kind, args, from = session) {
  asks += 1;
  const argsFile = path.join(tmp, `ask-${asks}.json`);
  const out = path.join(tmp, `ask-${asks}.out`);
  fs.writeFileSync(argsFile, JSON.stringify(args));
  sh(['new-window', '-d', '-t', `=${from}:`, `${process.execPath} ${ASKER} ${stateDir} ${session} ${kind} ${argsFile} ${out}`]);
  for (const end = Date.now() + budget(20_000); Date.now() < end && !fs.existsSync(out);) await wait(50);
  return JSON.parse(fs.readFileSync(out, 'utf8'));
}

function startDaemon() {
  const logFd = fs.openSync(path.join(tmp, 'daemon.log'), 'a');
  saidFrom = fs.fstatSync(logFd).size;   // this daemon's lines start here in its log
  daemon = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HOME: path.join(tmp, 'home'),
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_DATA: dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_CLAUDE_DIR: path.join(tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_SHARE_TICK_MS: '100',
    },
    stdio: ['ignore', logFd, logFd],
  });
  daemon.on('error', (e) => { throw e; });
}
async function up() {
  for (let i = 0; i < 300; i++) {
    try { if ((await api('/v1/ping')).status === 200) return; } catch { /* not up */ }
    await wait(100);
  }
  throw new Error('the daemon did not come up');
}
function reap(child, ms = 10_000) {
  if (child.exitCode !== null || child.signalCode) return Promise.resolve();
  return new Promise((resolve) => {
    const hard = setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* gone */ } }, 3_000);
    const giveUp = setTimeout(resolve, ms);
    child.once('exit', () => { clearTimeout(hard); clearTimeout(giveUp); resolve(); });
    try { child.kill('SIGTERM'); } catch { resolve(); }
  });
}

before(async () => {
  tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-shares-'));
  stateDir = path.join(tmp, 'state');
  dataDir = path.join(tmp, 'data');
  for (const d of [stateDir, dataDir, path.join(tmp, 'claude'), path.join(tmp, 'home')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  for (const n of ['alpha', 'beta']) sh(['new-session', '-d', '-s', n, '-c', tmp, 'sleep 600']);
  PORT = await freePortInBlock(12240, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  startDaemon();
  await up();
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  if ((await api('/v1/shares')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
});

after(async () => {
  try { sh(['kill-server']); } catch { /* no server */ }
  if (daemon) await reap(daemon);
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('D1 against real tmux, D8 on the digest: only the session itself asks, sees and stops its share', async () => {
  const forged = await ask('alpha', 'ask', { kind: 'watch', reason: 'parked under alpha by beta' }, 'beta');
  assert.equal(forged.state, null);
  assert.match(forged.error, /did not come from inside the session|not written by the process/);
  assert.deepEqual((await api('/v1/shares')).body.shares, [], 'nothing offered for a forged request');

  const asking = ask('alpha', 'ask', { kind: 'watch', reason: 'see the failing test' });
  let offered = null;
  for (let i = 0; i < 200 && !offered; i++) {
    await wait(50);
    const w = await api('/v1/watch', { client: 'phone-1' });
    offered = (w.body.shares || [])[0] || null;
  }
  assert.ok(offered, 'the offer is on the watch digest');
  assert.deepEqual([offered.session, offered.state, offered.reason], ['alpha', 'offered', 'see the failing test']);
  const acc = await api(`/v1/shares/${offered.id}/accept`, { method: 'POST', client: 'phone-1', body: { target: 'screen' } });
  assert.equal(acc.status, 200);
  assert.deepEqual(await asking, { state: 'accepted', shareId: offered.id });

  const bytes = png(100, 50);
  const f = await api(`/v1/shares/${offered.id}/frames`, {
    method: 'POST', client: 'phone-1', body: bytes,
    headers: { 'content-type': 'image/png', 'x-huginn-share-seq': '1', 'x-huginn-share-at': String(Date.now()), 'x-huginn-share-size': '100x50' },
  });
  assert.equal(f.status, 201);
  const mine = await ask('alpha', 'shot', { shareId: offered.id });
  assert.equal(Buffer.from(mine.data, 'base64').equals(bytes), true);
  for (const kind of ['shot', 'stop']) {
    const theirs = await ask('beta', kind, { shareId: offered.id });
    assert.equal(theirs.ok, false, kind);
    assert.equal(theirs.data, undefined);
  }
  const stolen = await ask('alpha', 'shot', { shareId: offered.id }, 'beta');
  assert.equal(stolen.ok, false, 'parked under alpha from beta');
  assert.equal(stolen.data, undefined);
  assert.equal((await api('/v1/shares')).body.shares[0].state, 'live');
});

test('D5: a daemon restart ends the open share as "daemon"; its folder stays for the 24 h clock', async () => {
  const before = (await api('/v1/shares')).body.shares.find((s) => s.state === 'live');
  assert.ok(before, 'the share of the test above is live');
  await reap(daemon);
  PORT = await freePortInBlock(12240, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  const restartedAt = Date.now();
  startDaemon();
  await up();
  await ownDaemon(daemon, () => fs.readFileSync(path.join(tmp, 'daemon.log')).subarray(saidFrom).toString(), PORT);   // what answered is this daemon, or the error says what it printed
  const after = (await api('/v1/shares')).body.shares.find((s) => s.id === before.id);
  assert.deepEqual([after.state, after.endedBy], ['ended', 'daemon']);
  assert.ok(after.endedAt >= restartedAt, 'the clock runs from the restart');
  assert.ok(fs.existsSync(path.join(dataDir, 'shares', before.id, '1.png')));
  const w = await api('/v1/watch', { client: 'phone-1' });
  assert.deepEqual(w.body.shares, [], 'an ended share is off the digest');
  const f = await api(`/v1/shares/${before.id}/frames`, {
    method: 'POST', client: 'phone-1', body: png(100, 50),
    headers: { 'content-type': 'image/png', 'x-huginn-share-seq': '2', 'x-huginn-share-at': String(Date.now()), 'x-huginn-share-size': '100x50' },
  });
  assert.equal(f.status, 409);
});
