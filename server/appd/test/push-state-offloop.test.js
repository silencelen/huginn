'use strict';
// push.json in memory, saved off the loop (lib/statefile.js), as alerts.json and
// clients.json are.
//
// A 5.4 s loop hold with the alert tick in flight had the main thread in an
// open that writes. push.json was re-read on every touch and saved with a
// synchronous write and rename, and the alert tick did both for every push it
// sent. Checked here against a test daemon with the slow-disk preload
// (state-offloop-slowdisk.js):
//   (a) a tick that sends a push makes no synchronous write (the record of every
//       synchronous call it makes under the data dir is printed), and with
//       every push.json call taking 2 s none of them is on the loop: pings
//       answer, no loop hold as long as the slowdown, and the main-thread CPU
//       bound the other off-loop checks use;
//   (b) the request paths that read push.json read no file;
//   (c) a token registered, then SIGTERM while its save is out: push.json on disk
//       holds it (the stop's flush includes push.json);
//   (d) a dead token: the client row leaves clients.json on disk before the token
//       leaves push.json, and a crash between the two writes keeps the token,
//       never the row alone;
//   (e) a corrupt push.json at start: its line, and the counters restart under a
//       new epoch.
//
// HOW A PUSH IS SENT WITHOUT GOOGLE (as push-retire.test.js): a throwaway RSA key
// in HUGINN_FCM_KEY, and a preload in the daemon's process that answers the OAuth
// exchange and messages:send: a token named `live-...` is delivered, any other is
// UNREGISTERED. The alert tick's push is a chat's finished run: an ask chat (no
// claude runs, the binary named does not exist) whose meta.json is given the
// shape of a finished run (as routes-alert-hold.test.js).
//
// PORT: the block 26600-26619 (port-blocks.test.js), a free port of it for each
// start (daemon-port.js). SAFETY: scratch data, state and Claude dirs, a private
// tmux socket that after() kills, no claude binary, the caller's HUGINN_* dropped.
require('./no-owner-contact');
require('./tmux-cleanup');
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
require('./retry-fetch');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const { stopDaemon } = require('./stop-daemon');
const { cpuMeter, holdsWithCpu, CPU_CEILING_MS } = require('./mainthread-cpu');

const PORT = 26600 + (process.pid % 20);
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');
const TMUX_SOCK = `huginn-test-pushsave-${process.pid}`;
const SESS = `ps-${process.pid}`;
const LIVE = `live-inst-${process.pid}`;
const LIVE_TOKEN = `live-tok-${process.pid}`;
const DEAD = `dead-inst-${process.pid}`;
const DEAD_TOKEN = `dead-tok-${process.pid}`;
/** Each slowed call's delay in the slow window of (a). */
const SLOW_MS = 2000;
const PUSH_ONLY = '^push\\.json(\\.tmp)?$';
const BOTH_ONLY = '^(clients|push)\\.json(\\.tmp)?$';
const WRITE_CALL = /^sync (writeFileSync|renameSync|appendFileSync|copyFileSync|unlinkSync|rmSync|rmdirSync|mkdirSync|truncateSync|utimesSync|chmodSync|symlinkSync|linkSync|cpSync) /;
const wait = (ms) => new Promise((r) => { setTimeout(r, ms); });
const scratchDirs = [];
const daemons = [];
let keyFile;
let shimFile;

/** Google, as far as the daemon is concerned (see push-retire.test.js). */
const FETCH_SHIM = `'use strict';
const real = globalThis.fetch;
globalThis.fetch = async (input, init) => {
  const url = String(input && input.url ? input.url : input);
  const json = (status, obj) => new Response(JSON.stringify(obj), {
    status, headers: { 'content-type': 'application/json' },
  });
  if (url.includes('oauth2.googleapis.com')) return json(200, { access_token: 'stub-access', expires_in: 3600 });
  if (url.includes('fcm.googleapis.com')) {
    let token = '';
    try { token = JSON.parse(String((init && init.body) || '{}')).message.token || ''; } catch {}
    if (token.startsWith('live-')) return json(200, { name: 'projects/huginn-test/messages/1' });
    return json(404, { error: { status: 'NOT_FOUND', message: 'requested entity was not found',
      details: [{ errorCode: 'UNREGISTERED' }] } });
  }
  return real(input, init);
};
`;

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }); }

async function until(what, fn, ms = 30_000, every = 50) {
  const end = Date.now() + ms;
  for (;;) {
    const v = await fn();
    if (v) return v;
    if (Date.now() > end) throw new Error(`timed out waiting for ${what}`);
    await wait(every);
  }
}

function makeRoot(tag) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), `appd-pushsave-${tag}-`));
  scratchDirs.push(root);
  for (const d of ['data', 'state', 'claude', 'scratch', 'work']) fs.mkdirSync(path.join(root, d));
  fs.writeFileSync(path.join(root, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  fs.writeFileSync(path.join(root, 'relay.sh'), '#!/usr/bin/env bash\nexit 0\n', { mode: 0o755 });
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  // Every slowed call is recorded from the start, at 1 ms each.
  fs.writeFileSync(path.join(root, 'slow.gate'), '1');
  return root;
}

/**
 * A daemon over [root] with the slow-disk preload: [slowRoot] is the part of the
 * disk it slows and records (the data dir unless given), [only] narrows that.
 */
async function startDaemon(root, { slowRoot = path.join(root, 'data'), only = '' } = {}) {
  for (const c of daemons) if (c.exitCode === null && c.signalCode === null) await stopDaemon(c);
  const port = await freePortInBlock(26600, PORT);
  const run = { root, port, out: '', token: fs.readFileSync(path.join(root, 'token'), 'utf8') };
  const env = Object.fromEntries(Object.entries(process.env).filter(([k]) => !/^(HUGINN_|TMUX|SLOWDISK_)/.test(k)));
  run.child = spawn(process.execPath, ['--require', PRELOAD, '--require', shimFile, path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...env,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_CLAUDE_DIR: path.join(root, 'claude'),
      HUGINN_APPD_DATA: path.join(root, 'data'),
      HUGINN_APPD_TOKEN_FILE: path.join(root, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(root, 'state'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLAUDE_SCRATCH: path.join(root, 'scratch'),
      HUGINN_APPD_WORKDIR: path.join(root, 'work'),
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(root, 'relay.sh'),
      HUGINN_APPD_MEMPALACE_HOST: '',
      HUGINN_CLAUDE_BIN: path.join(root, 'no-claude-binary'),
      HUGINN_FCM_KEY: keyFile,
      HUGINN_APPD_LOOP_LAG_MS: '100',
      SLOWDISK_ROOT: slowRoot,
      SLOWDISK_GATE: path.join(root, 'slow.gate'),
      SLOWDISK_LOG: path.join(root, 'slow.log'),
      SLOWDISK_ASYNC: '1',
      SLOWDISK_MS: String(SLOW_MS),
      SLOWDISK_ONLY: only,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemons.push(run.child);
  run.child.stdout.on('data', (b) => { run.out += b; });
  run.child.stderr.on('data', (b) => { run.out += b; });
  await ownDaemon(run.child, () => run.out, port);
  run.api = async (p, init = {}) => {
    const r = await fetch(`http://127.0.0.1:${port}${p}`, {
      ...init,
      headers: { authorization: `Bearer ${run.token}`, 'content-type': 'application/json', ...(init.headers || {}) },
    });
    const text = await r.text();
    let body = text;
    try { body = JSON.parse(text); } catch { /* not JSON */ }
    return { status: r.status, body };
  };
  await until('the daemon answering', async () => (await run.api('/v1/ping').catch(() => ({ status: 0 }))).status === 200);
  return run;
}

const dataFile = (root, name) => path.join(root, 'data', name);
const readJson = (file) => { try { return JSON.parse(fs.readFileSync(file, 'utf8')); } catch { return null; } };
const slowLines = (root) => fs.readFileSync(path.join(root, 'slow.log'), 'utf8').split('\n').filter(Boolean);
const clearLog = (root) => fs.writeFileSync(path.join(root, 'slow.log'), '');
const setGate = (root, v) => fs.writeFileSync(path.join(root, 'slow.gate'), String(v));
const exited = (child) => (child.exitCode !== null || child.signalCode !== null
  ? Promise.resolve({ code: child.exitCode, signal: child.signalCode })
  : new Promise((ok) => child.once('exit', (code, signal) => ok({ code, signal }))));
const register = (run, installId, token) => run.api('/v1/push/register', {
  method: 'POST', body: JSON.stringify({ installId, token, model: 'test phone' }),
});
/** The tokens push.json on disk holds, or null while it cannot be read. */
const diskTokens = (root) => { const s = readJson(dataFile(root, 'push.json')); return s && s.tokens ? s.tokens : null; };
const delivered = (root, id) => { const t = (diskTokens(root) || {})[id]; return !!t && ((t.pushes || 0) >= 1 || (t.lastPushAt || 0) > 0); };
const hold = (run) => run.api('/v1/alerts/hold', { method: 'POST', body: JSON.stringify({ seconds: 5, by: 'test display' }) });
const unhold = (run) => run.api('/v1/alerts/hold', { method: 'DELETE' });

async function makeChat(run) {
  const made = await run.api('/v1/chats', { method: 'POST', body: JSON.stringify({ mode: 'ask', title: 'the chat whose finish is pushed' }) });
  assert.equal(made.status, 201, JSON.stringify(made.body));
  return made.body.id;
}
/** Gives a chat the on-disk shape of one whose run has finished, as settleRun leaves it. */
function finishARun(root, id, snippet) {
  const file = path.join(root, 'data', 'chats', id, 'meta.json');
  const m = JSON.parse(fs.readFileSync(file, 'utf8'));
  m.finishedRuns = (m.finishedRuns || 0) + 1;
  m.turns = (m.turns || 0) + 1;
  m.lastSnippet = snippet;
  m.updatedAt = Math.floor(Date.now() / 1000);
  fs.writeFileSync(file, JSON.stringify(m));
}
/** The alert tick's push of the finish, in what the daemon said since [from]; what it said when it never comes. */
async function pushedBy(run, from) {
  try {
    await until('the alert tick pushing the finish', () => run.out.slice(from).includes(`push: delivered chat_finished to ${LIVE}`), 40_000);
  } catch (e) {
    throw new Error(`${e.message}; the daemon said:\n${run.out.slice(from).slice(-2000)}`);
  }
}
/** A tick now (a hold begun and ended) and its baseline on disk: a finish after this is news to the watcher. */
async function firstLook(run) {
  assert.equal((await hold(run)).status, 200);
  assert.equal((await unhold(run)).status, 200);
  const a = await until('the watcher\'s first look on disk', () => { const s = readJson(dataFile(run.root, 'alerts.json')); return s && s.prev ? s : null; });
  // A chat's updatedAt counts whole seconds: a finish stamped in the second of the look is not news to it.
  const sec = Math.floor((a.prevAt || Date.now()) / 1000);
  await until('a second past the look', () => Math.floor(Date.now() / 1000) > sec, 3_000, 20);
}
/** The first `event: state` frame of the watch stream, as [install] sees it. */
async function firstStreamFrame(run, install) {
  const ac = new AbortController();
  const res = await fetch(`http://127.0.0.1:${run.port}/v1/watch?stream=1`, {
    headers: { authorization: `Bearer ${run.token}`, 'x-huginn-client': install }, signal: ac.signal,
  });
  assert.equal(res.status, 200);
  const dec = new TextDecoder();
  let buf = '';
  try {
    for await (const chunk of res.body) {
      buf += dec.decode(chunk, { stream: true });
      const m = /event: state\ndata: (.*)\n\n/.exec(buf);
      if (m) return JSON.parse(m[1]);
    }
  } catch (e) {
    if (!ac.signal.aborted) throw e;
  } finally {
    ac.abort();
  }
  throw new Error('the stream ended before its first frame');
}
/** Pings back to back; each one's wall time and the daemon main thread's CPU across it (mainthread-cpu.js). */
function pinger(run, cpu) {
  const p = { worst: 0, worstCpu: 0, pings: 0, failed: [], done: false };
  p.running = (async () => {
    while (!p.done) {
      const t0 = Date.now();
      const c0 = cpu.sample();
      const r = await run.api('/v1/ping').catch((e) => ({ status: 0, body: String((e && e.cause && e.cause.code) || (e && e.message) || e) }));
      const took = Date.now() - t0;
      p.worstCpu = Math.max(p.worstCpu, cpu.sample() - c0);
      p.worst = Math.max(p.worst, took);
      p.pings++;
      if (r.status !== 200) p.failed.push(`${r.status} after ${took} ms: ${JSON.stringify(r.body).slice(0, 80)}`);
      await wait(20);
    }
  })();
  p.stop = async () => { p.done = true; await p.running; cpu.sample(); return p; };
  return p;
}

before(() => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pushsave-key-'));
  scratchDirs.push(dir);
  shimFile = path.join(dir, 'fetch-shim.js');
  fs.writeFileSync(shimFile, FETCH_SHIM);
  // A real key, because the sender signs a real JWT with it first. It never leaves this directory.
  const { privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  keyFile = path.join(dir, 'fcm-service-account.json');
  fs.writeFileSync(keyFile, JSON.stringify({
    type: 'service_account',
    project_id: 'huginn-test',
    client_email: 'user@example.com',
    private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }).toString(),
    token_uri: 'https://oauth2.googleapis.com/token',
  }), { mode: 0o600 });
  // One inert session, so tmux answers: the alert tick skips a look it cannot take, and the watch route says 503.
  tmux(['new-session', '-d', '-s', SESS, '-c', dir, '-x', '80', '-y', '24', 'cat']);
});

after(async () => {
  for (const c of daemons) if (c.exitCode === null && c.signalCode === null) await stopDaemon(c);
  try { tmux(['kill-server']); } catch { /* none left */ }
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('(a) a tick that sends a push makes no synchronous write under the data dir (its record of synchronous calls is printed)', async (t) => {
  const root = makeRoot('a');
  // Every call under the data dir is recorded, at 1 ms each. (The preload over the whole scratch tree aborted
  // the daemon at start; the data dir is what the other off-loop checks record too.)
  const run = await startDaemon(root);
  assert.equal((await register(run, LIVE, LIVE_TOKEN)).status, 200);
  const chat = await makeChat(run);
  await firstLook(run);
  await until('push.json on disk', () => diskTokens(root));
  clearLog(root);
  const from = run.out.length;
  finishARun(root, chat, 'the answer, pushed');
  await pushedBy(run, from);
  await until('the delivery counted in push.json on disk', () => delivered(root, LIVE), 20_000);
  const tick = slowLines(root).filter((l) => l.startsWith('sync ') && /alertTick|deliverPush/.test(l));
  t.diagnostic(`synchronous calls under the data dir from the alert tick that pushed (${tick.length}):\n${[...new Set(tick)].join('\n') || 'none'}`);
  assert.deepEqual(tick.filter((l) => WRITE_CALL.test(l)), [], 'the alert tick wrote on the loop');
  await stopDaemon(run.child);
});

test('push.json on a slow disk: (b) request paths, (a) the alert tick\'s push, (c) the stop', async (t) => {
  const root = makeRoot('b');
  const run = await startDaemon(root, { only: PUSH_ONLY });
  assert.equal((await register(run, LIVE, LIVE_TOKEN)).status, 200);
  await until('push.json on disk', () => diskTokens(root) && diskTokens(root)[LIVE]);
  const chat = await makeChat(run);
  await firstLook(run);

  await t.test('(b) the request paths that read push.json read no file', async (tt) => {
    clearLog(root);
    const asPhone = { headers: { 'x-huginn-client': LIVE } };
    for (const [what, p, init] of [
      ['GET /v1/alerts', '/v1/alerts', {}],
      ['GET /v1/push', '/v1/push', {}],
      ['POST /v1/push/register, nothing new', '/v1/push/register', { method: 'POST', body: JSON.stringify({ installId: LIVE, token: LIVE_TOKEN, model: 'test phone' }) }],
      ['POST /v1/push/register, a new phone', '/v1/push/register', { method: 'POST', body: JSON.stringify({ installId: `other-${process.pid}`, token: `other-tok-${process.pid}` }) }],
      ['POST /v1/alerts/hold', '/v1/alerts/hold', { method: 'POST', body: JSON.stringify({ seconds: 5, by: 'test display' }) }],
      ['DELETE /v1/alerts/hold', '/v1/alerts/hold', { method: 'DELETE' }],
      ['GET /v1/watch as a phone', '/v1/watch', asPhone],
    ]) {
      const r = await run.api(p, init);
      assert.equal(r.status, 200, `${what}: ${JSON.stringify(r.body).slice(0, 200)}`);
    }
    const frame = await firstStreamFrame(run, LIVE);
    assert.equal(typeof frame.pushEpoch, 'string', 'the stream frame carries the epoch, read from memory');
    assert.ok(diskTokens(root)[`other-${process.pid}`], 'the new phone is on disk when its registration is answered');
    const reads = slowLines(root).filter((l) => l.startsWith('sync '));
    tt.diagnostic(`synchronous push.json calls made by those requests: ${reads.length}${reads.length ? `\n${reads.join('\n')}` : ''}`);
    assert.deepEqual(reads, [], 'a request read or wrote push.json on the loop');
  });

  await t.test(`(a) with every push.json call taking ${SLOW_MS} ms, the alert tick's push holds no loop turn and pings answer`, async (tt) => {
    clearLog(root);
    const cpu = cpuMeter(run.child.pid);
    // The first sample before anything whose hold could land in the output read below (mainthread-cpu.js).
    cpu.sample();
    await wait(150);
    const from = run.out.length;
    setGate(root, SLOW_MS);
    const p = pinger(run, cpu);
    finishARun(root, chat, 'the answer, pushed on a slow disk');
    try {
      await pushedBy(run, from);
      await until('the delivery counted in push.json on disk', () => delivered(root, LIVE), 30_000);
    } finally {
      await p.stop();
      setGate(root, 1);
    }
    const lag = holdsWithCpu(run.out.slice(from), cpu.series);
    const sync = slowLines(root).filter((l) => l.startsWith('sync '));
    tt.diagnostic(`slowest ping ${p.worst} ms (most main-thread CPU in one ping ${Math.round(p.worstCpu)} ms) of ${p.pings}; `
      + `loop holds: ${lag.map((h) => `${h.ms} (cpu ${h.cpu}; ${h.jobs})`).join('; ') || 'none'}; synchronous push.json calls: ${sync.length}`
      + `${sync.length ? `\n${sync.join('\n')}` : ''}`);
    assert.deepEqual(sync, [], 'push.json was read or written on the loop while the alert tick pushed');
    assert.deepEqual(p.failed, [], 'pings that failed');
    assert.ok(p.pings > 20, `only ${p.pings} pings answered`);
    assert.ok(p.worst < SLOW_MS, `a ping waited ${p.worst} ms, as long as a slowed push.json call`);
    assert.deepEqual(lag.filter((h) => h.ms >= SLOW_MS), [], 'a loop hold as long as a slowed push.json call');
    cpu.check();
    assert.ok(p.worstCpu < CPU_CEILING_MS, `/v1/ping used ${Math.round(p.worstCpu)} ms of the main thread's CPU`);
    assert.deepEqual(lag.filter((h) => h.cpu >= CPU_CEILING_MS), [], `a loop hold with ${CPU_CEILING_MS} ms or more of the main thread's CPU`);
  });

  await t.test('(c) a token registered, then SIGTERM while its save is out: push.json on disk holds it', async (tt) => {
    const keep = `keep-inst-${process.pid}`;
    const keepToken = `keep-tok-${process.pid}`;
    clearLog(root);
    // Each push.json call takes 700 ms: the write and rename (1.4 s) are still out when the stop's flush begins,
    // and land inside its 2 s. A stop that did not flush push.json exits before the rename.
    setGate(root, 700);
    const reg = register(run, keep, keepToken).catch((e) => ({ status: 0, body: String(e && e.message) }));
    await until('the save of push.json under way', () => slowLines(root).some((l) => /^(async writeFile|sync writeFileSync) push\.json\.tmp/.test(l)), 20_000, 10);
    const gone = exited(run.child);
    run.child.kill('SIGTERM');
    const how = await Promise.race([gone, wait(20_000).then(() => null)]);
    setGate(root, 1);
    assert.ok(how, 'the daemon did not stop within 20 s of SIGTERM');
    const answered = await reg;
    const t0 = (diskTokens(root) || {})[keep];
    tt.diagnostic(`register answered ${answered.status}; stopped with ${JSON.stringify(how)}; on disk: ${t0 ? 'the token' : 'no token'}`);
    assert.equal(t0 && t0.token, keepToken, 'the token registered before the stop is in push.json on disk');
    assert.ok(!run.out.includes('push: NOT SAVED at the stop'), 'the stop named push.json as lost');
  });
});

test('push.json at start and a dead token: (e) a corrupt file, (d) the row lands before the token leaves', async (t) => {
  const root = makeRoot('d');
  let chat;

  await t.test('(e) a corrupt push.json at start: its line, and the counters restart under a new epoch', async () => {
    fs.writeFileSync(dataFile(root, 'push.json'),
      `{"tokens":{"${DEAD}":{"token":"${DEAD_TOKEN}","pushEpoch":"old-epoch-${process.pid}","pushes":7`, { mode: 0o600 });
    const run = await startDaemon(root, { only: BOTH_ONLY });
    const listed = await run.api('/v1/push');
    assert.equal(listed.status, 200);
    assert.deepEqual(listed.body.devices, [], 'nothing of an unreadable store is served');
    assert.ok(run.out.includes('push: state corrupt, counters restart under a new epoch'), 'the corrupt store gets its line');
    assert.equal((await register(run, DEAD, DEAD_TOKEN)).status, 200);
    const row = (await run.api('/v1/push')).body.devices.find((d) => d.installId === DEAD);
    assert.ok(row, 'the phone registered again');
    assert.equal(row.pushes, 0, 'the tally restarts');
    assert.equal(typeof row.pushEpoch, 'string');
    assert.notEqual(row.pushEpoch, `old-epoch-${process.pid}`, 'under a new epoch, so the phone rebaselines');
    assert.equal((diskTokens(root)[DEAD] || {}).pushEpoch, row.pushEpoch, 'and push.json on disk holds the new epoch');
    // For (d): a chat the watcher has looked at once; the stop saves it all.
    chat = await makeChat(run);
    await firstLook(run);
    await stopDaemon(run.child);
  });

  await t.test('(d) a dead token: the row leaves clients.json on disk first; a crash between the two writes keeps the token', async (tt) => {
    assert.ok(chat, 'needs (e) first');
    const now = Date.now();
    // The phone's row on disk, as a check-in a minute ago left it (clients.json is flushed on a timer).
    fs.writeFileSync(dataFile(root, 'clients.json'), JSON.stringify({
      clients: { [DEAD]: { firstAt: now - 60_000, lastAt: now - 60_000, count: 3, kind: null, ua: null, notify: true } },
    }), { mode: 0o600 });
    const run = await startDaemon(root, { only: BOTH_ONLY });
    const tokenOnDisk = () => { const s = diskTokens(root); return s ? !!(s[DEAD] && s[DEAD].token === DEAD_TOKEN) : null; };
    const rowOnDisk = () => { const c = readJson(dataFile(root, 'clients.json')); return c && c.clients ? Object.prototype.hasOwnProperty.call(c.clients, DEAD) : null; };
    assert.equal(tokenOnDisk(), true);
    assert.equal(rowOnDisk(), true);
    // Every clients.json and push.json call takes 700 ms: each save is out for 1.4 s.
    setGate(root, 700);
    finishARun(root, chat, 'pushed to a phone that is gone');
    assert.equal((await hold(run)).status, 200);
    assert.equal((await unhold(run)).status, 200);
    const samples = [];
    let rowAlone = null;
    let crashPoint = false;
    const end = Date.now() + 40_000;
    while (Date.now() < end) {
      const token = tokenOnDisk();
      const row = rowOnDisk();
      if (token !== null && row !== null) {
        if (!samples.length || samples[samples.length - 1] !== `${row}/${token}`) samples.push(`${row}/${token}`);
        if (row && !token) { rowAlone = rowAlone || `row kept, token gone after ${samples.join(' ')}`; }
        if (!row && token) {
          // Between the two writes: a crash here.
          run.child.kill('SIGKILL');
          crashPoint = true;
          break;
        }
        if (!row && !token) break;
      }
      await wait(10);
    }
    await exited(run.child);
    setGate(root, 1);
    tt.diagnostic(`row/token on disk as sampled: ${samples.join(' -> ')}; after the crash: row ${rowOnDisk()}, token ${tokenOnDisk()}`);
    assert.equal(rowAlone, null, 'clients.json kept the row while push.json had lost the token');
    assert.ok(crashPoint, 'the row never left clients.json while push.json still held the token');
    assert.equal(tokenOnDisk(), true, 'a crash between the two writes keeps the token');
    assert.equal(rowOnDisk(), false, 'and the row is gone');
  });
});
