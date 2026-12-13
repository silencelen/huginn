'use strict';
// The storage cleanup routes: GET /v1/cleanup, POST /v1/cleanup/scan, POST
// /v1/cleanup/delete, POST /v1/cleanup/transcripts, PATCH /v1/cleanup/settings.
//
// THE PROMISES UNDER TEST: a scan never stalls the daemon (it runs as a child
// process in the background, one at a time); a delete re-validates and refuses a
// live session's transcript whatever the report says; an archived session goes
// through the archive's own code; the host's HUGINN_CLEANUP=off wins over the
// app; and nothing a file holds reaches the log.
//
// SAFETY: a private tmux socket, a stub `claude` that executes nothing, HOME and
// HUGINN_APPD_CLAUDE_DIR in the scratch dir (at different paths), and every root
// the cleanup CLI looks at pointed into the scratch dir by its knobs. The CLI is
// reached through a stub that can sleep first (the slow scan) and then runs the
// real in-tree CLI.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const { spawn, execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const { stopDaemon } = require('./stop-daemon');
const path = require('node:path');
const crypto = require('node:crypto');
const cleanupLib = require('../lib/cleanup');

// PORT ALLOCATION: this file owns 13650-13749 (two daemons, 50 each).
let PORT = 13650 + (process.pid % 50);
let PORT_OFF = 13700 + (process.pid % 50);
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
require('./retry-fetch');

const TMUX_SOCK = `huginn-test-cl-${process.pid}`;
const SECRET = 'SECRET-CONTENT-MARKER-7f3a';
const DAY = 24 * 60 * 60 * 1000;
const REAL_CLI = path.join(__dirname, '..', '..', 'bin', 'huginn-cleanup');

let tmp; let home; let claudeDir; let dataDir; let stateDir; let token;
const daemons = [];
const logs = { main: '', off: '' };
const LIVE_ID = crypto.randomUUID();
const LIVE_NAME = `cl${process.pid}live`;
const wait = (ms) => new Promise((r) => setTimeout(r, ms));

function sh(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }); }

function mkfile(p, bytes, ageDays = 0, text = null) {
  fs.mkdirSync(path.dirname(p), { recursive: true });
  fs.writeFileSync(p, text !== null ? text : `${SECRET}\n${'x'.repeat(bytes)}\n`);
  const t = new Date(Date.now() - ageDays * DAY);
  fs.utimesSync(p, t, t);
  return p;
}

function stubControl(o) { fs.writeFileSync(path.join(tmp, 'stub.json'), JSON.stringify(o)); }

async function startDaemon(port, extraEnv, key) {
  const d = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HOME: home,
      HUGINN_APPD_CLAUDE_DIR: claudeDir,
      HUGINN_APPD_PORT: String(port),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: extraEnv.dataDir || dataDir,
      HUGINN_APPD_TOKEN_FILE: path.join(tmp, 'token'),
      HUGINN_APPD_STATE_DIR: stateDir,
      HUGINN_APPD_WORKDIR: tmp,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_CLEANUP_BIN: path.join(tmp, 'stub-cleanup'),
      HUGINN_CLEANUP_TMP_DIRS: `${path.join(tmp, 'roots', 'tmp')}:${path.join(tmp, 'roots', 'vartmp')}`,
      HUGINN_CLEANUP_LOG_DIR: path.join(tmp, 'roots', 'log'),
      HUGINN_CLEANUP_COREDUMP_DIR: path.join(tmp, 'roots', 'coredump'),
      HUGINN_CLEANUP_PROC_DIR: path.join(tmp, 'roots', 'proc'),
      HUGINN_CLEANUP: '',
      ...extraEnv.env,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  d.stdout.on('data', (b) => { logs[key] += b; });
  d.stderr.on('data', (b) => { logs[key] += b; });
  daemons.push(d);
  for (let i = 0; i < 300; i++) {
    try { if ((await api(port, '/v1/ping')).status === 200) break; } catch { /* not up */ }
    await wait(100);
  }
  await ownDaemon(d, () => logs[key], port);   // what answered is this daemon, or the error says what it printed
  const own = await api(port, '/v1/sessions');
  if (own.status === 401) throw new Error(`port ${port} is held by another huginn-appd (ss -ltnp | grep ${port})`);
}

async function api(port, pathname, init = {}) {
  const res = await fetch(`http://127.0.0.1:${port}${pathname}`, {
    ...init,
    headers: { authorization: `Bearer ${token}`, 'content-type': 'application/json', ...(init.headers || {}) },
  });
  let body = null;
  try { body = await res.json(); } catch { /* none */ }
  return { status: res.status, body };
}
const main = (p, init) => api(PORT, p, init);
const post = (p, body) => main(p, { method: 'POST', body: JSON.stringify(body || {}) });

async function scanned(port = PORT) {
  const until = Date.now() + 120_000;
  while (Date.now() < until) {
    const r = await api(port, '/v1/cleanup');
    if (r.body && r.body.scanning === false && r.status === 200) return r.body;
    await wait(200);
  }
  throw new Error('the scan never finished');
}

async function scanNow() {
  stubControl({ sleepMs: 0 });
  const r = await post('/v1/cleanup/scan');
  assert.equal(r.status, 202, JSON.stringify(r.body));
  return scanned();
}

/** Rewrites the stored report with these items added (a forged report). */
function forge(items) {
  const f = path.join(dataDir, 'cleanup', 'report.json');
  const r = JSON.parse(fs.readFileSync(f, 'utf8'));
  r.items.push(...items);
  fs.writeFileSync(f, JSON.stringify(r));
}

before(async () => {
  tmp = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'appd-cleanup-')));
  home = path.join(tmp, 'home');
  claudeDir = path.join(tmp, 'claude');
  dataDir = path.join(tmp, 'data');
  stateDir = path.join(tmp, 'state');
  for (const d of [home, claudeDir, dataDir, stateDir, path.join(tmp, 'roots', 'tmp'), path.join(tmp, 'roots', 'vartmp'),
    path.join(tmp, 'roots', 'log'), path.join(tmp, 'roots', 'coredump'), path.join(tmp, 'roots', 'proc')]) fs.mkdirSync(d, { recursive: true });
  token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), token, { mode: 0o600 });
  const bin = path.join(tmp, 'bin');
  fs.mkdirSync(bin);
  fs.writeFileSync(path.join(bin, 'claude'), '#!/bin/sh\nexec cat >/dev/null\n', { mode: 0o755 });
  process.env.PATH = `${bin}:${process.env.PATH}`;
  // The CLI stub: sleeps when told to, then runs the real in-tree CLI.
  fs.writeFileSync(path.join(tmp, 'stub-cleanup'), `'use strict';
const fs = require('fs'); const { spawnSync } = require('child_process');
let o = {}; try { o = JSON.parse(fs.readFileSync(${JSON.stringify(path.join(tmp, 'stub.json'))}, 'utf8')); } catch {}
if (o.sleepMs) Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, o.sleepMs);
const r = spawnSync(process.execPath, [${JSON.stringify(REAL_CLI)}, ...process.argv.slice(2)], { stdio: 'inherit' });
process.exit(r.status === null ? 1 : r.status);
`);
  // A live session: a pane on the private socket and the state file its hook writes.
  sh(['new-session', '-d', '-s', LIVE_NAME, '-c', tmp, 'cat >/dev/null']);
  const liveTr = mkfile(path.join(claudeDir, 'projects', '-live', `${LIVE_ID}.jsonl`), 2000, 40);
  fs.writeFileSync(path.join(stateDir, LIVE_NAME), JSON.stringify({ state: 'idle', sessionId: LIVE_ID, transcript: liveTr, cwd: tmp, ts: Date.now() }));
  PORT = await freePortInBlock(13650, PORT, 50);   // another run of this file may hold the block's pick
  await startDaemon(PORT, { env: {} }, 'main');
});

after(async () => {
  for (const d of daemons) await stopDaemon(d);
  try { sh(['kill-server']); } catch { /* none */ }
  if (tmp) fs.rmSync(tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('GET before any report: 404 no_report, with the settings and scanning:false', async () => {
  const r = await main('/v1/cleanup');
  assert.equal(r.status, 404);
  assert.equal(r.body.error, 'no_report');
  assert.equal(r.body.scanning, false);
  assert.deepEqual(Object.keys(r.body.settings).sort(),
    ['autoDisabledByEnv', 'autoEnabled', 'compressTranscripts', 'notifyPercent', 'notifyReclaimableBytes']);
  assert.equal(r.body.settings.autoEnabled, true);
  assert.equal(r.body.settings.notifyPercent, 85);
  assert.equal(r.body.settings.notifyReclaimableBytes, 10737418240);
});

test('a scan runs in the background: 202, a second is 409, ping answers meanwhile, then the report', async () => {
  stubControl({ sleepMs: 2500 });
  const a = await post('/v1/cleanup/scan');
  assert.equal(a.status, 202, JSON.stringify(a.body));
  assert.equal(a.body.scanning, true);
  assert.equal(typeof a.body.startedAt, 'number');
  const b = await post('/v1/cleanup/scan');
  assert.equal(b.status, 409);
  assert.equal(b.body.error, 'scan_running');
  const t0 = Date.now();
  const ping = await main('/v1/ping');
  assert.equal(ping.status, 200);
  assert.ok(Date.now() - t0 < 1500, `ping took ${Date.now() - t0} ms during a scan`);
  const mid = await main('/v1/cleanup');
  assert.equal(mid.body.scanning, true);
  assert.equal(mid.body.scanStartedAt, a.body.startedAt);
  const rep = await scanned();
  assert.equal(rep.v, 1);
  assert.ok(Array.isArray(rep.items));
  assert.deepEqual(rep.transcripts.byAge.map((x) => x.olderThanDays), [7, 14, 30, 60, 90]);
  assert.ok(rep.settings && typeof rep.settings.autoEnabled === 'boolean');
  assert.equal(rep.scanError, null);
});

test('delete: a live transcript forged into the report is refused with its reason; an ok item is freed', async () => {
  const big = mkfile(path.join(home, 'old.iso'), 2 * 1024 * 1024, 30);
  fs.mkdirSync(path.join(dataDir, 'cleanup'), { recursive: true });
  fs.writeFileSync(path.join(dataDir, 'cleanup', 'settings.json'), JSON.stringify({ bigFileBytes: 1024 * 1024 }));
  const rep = await scanNow();
  const it = rep.items.find((i) => i.path === big);
  assert.ok(it, JSON.stringify(rep.items));
  const liveTr = path.join(claudeDir, 'projects', '-live', `${LIVE_ID}.jsonl`);
  const forged = { id: cleanupLib.itemId('big_file', liveTr), kind: 'big_file', title: 'x', path: liveTr, bytes: 1e9, ageDays: 40, detail: 'x', canCompress: false };
  forge([forged]);
  const r = await post('/v1/cleanup/delete', { ids: [forged.id, it.id, 'abcdefabcdef'] });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.deepEqual(r.body.results.map((x) => x.id), [forged.id, it.id, 'abcdefabcdef']);
  const [bad, ok, missing] = r.body.results;
  assert.equal(bad.ok, false);
  assert.match(bad.error, /live session/);
  assert.equal(ok.ok, true, JSON.stringify(ok));
  assert.ok(ok.freedBytes > 0);
  assert.equal(missing.ok, false);
  assert.ok(fs.existsSync(liveTr));
  assert.ok(!fs.existsSync(big));
  assert.ok(r.body.report && !r.body.report.items.find((i) => i.id === it.id));
});

test('delete validates its body', async () => {
  for (const body of [{}, { ids: [] }, { ids: ['nothex'] }, { ids: 'abcdefabcdef' }]) {
    const r = await post('/v1/cleanup/delete', body);
    assert.equal(r.status, 400, JSON.stringify(body));
  }
});

test('transcripts older-than with a live one inside: skippedLive counted, the live one kept', async () => {
  const ended = mkfile(path.join(claudeDir, 'projects', '-old', `${crypto.randomUUID()}.jsonl`), 3000, 45);
  const r = await post('/v1/cleanup/transcripts', { olderThanDays: 30, action: 'delete' });
  assert.equal(r.status, 200, JSON.stringify(r.body));
  assert.equal(r.body.ok, true);
  assert.ok(r.body.skippedLive >= 1, JSON.stringify(r.body));
  assert.ok(r.body.count >= 1);
  assert.ok(r.body.freedBytes > 0);
  assert.ok('report' in r.body);
  assert.ok(!fs.existsSync(ended));
  assert.ok(fs.existsSync(path.join(claudeDir, 'projects', '-live', `${LIVE_ID}.jsonl`)));
  await scanned();
  for (const body of [{ olderThanDays: 45, action: 'delete' }, { olderThanDays: 30, action: 'shred' }, { olderThanDays: '30', action: 'delete' }]) {
    assert.equal((await post('/v1/cleanup/transcripts', body)).status, 400, JSON.stringify(body));
  }
});

test('an archive item is deleted through the archive: the archive list no longer has it, its files are gone', async () => {
  const id = crypto.randomUUID();
  const d = path.join(dataDir, 'archive', id);
  fs.mkdirSync(d, { recursive: true });
  fs.writeFileSync(path.join(d, 'record.json'), JSON.stringify({ id, tmuxName: 'oldwork', title: 'Old work', cwd: tmp, endedAt: Math.floor(Date.now() / 1000) - 5 * 86400 }));
  mkfile(path.join(d, 'transcript.jsonl'), 4000, 5);
  assert.ok((await main('/v1/archive')).body.archives.find((a) => a.id === id), 'the archive route lists the fixture');
  const rep = await scanNow();
  const it = rep.items.find((i) => i.kind === 'archive' && i.path === d);
  assert.ok(it, JSON.stringify(rep.items.map((i) => i.kind)));
  assert.equal(it.title, 'Old work');
  const r = await post('/v1/cleanup/delete', { ids: [it.id] });
  assert.equal(r.status, 200);
  assert.equal(r.body.results[0].ok, true, JSON.stringify(r.body.results));
  assert.ok(!(await main('/v1/archive')).body.archives.find((a) => a.id === id));
  assert.ok(!fs.existsSync(d));
  assert.match(logs.main, new RegExp(`archive: ${id} deleted`));
});

test('PATCH settings: booleans only, kept across reads', async () => {
  const a = await main('/v1/cleanup/settings', { method: 'PATCH', body: JSON.stringify({ autoEnabled: false, compressTranscripts: true }) });
  assert.equal(a.status, 200, JSON.stringify(a.body));
  assert.equal(a.body.settings.autoEnabled, false);
  assert.equal(a.body.settings.compressTranscripts, true);
  const g = await main('/v1/cleanup');
  assert.equal(g.body.settings.autoEnabled, false);
  // The thresholds a person wrote by hand survive a PATCH.
  const onDisk = JSON.parse(fs.readFileSync(path.join(dataDir, 'cleanup', 'settings.json'), 'utf8'));
  assert.equal(onDisk.bigFileBytes, 1024 * 1024);
  for (const body of [{ autoEnabled: 'yes' }, { notifyPercent: 10 }, {}]) {
    assert.equal((await main('/v1/cleanup/settings', { method: 'PATCH', body: JSON.stringify(body) })).status, 400, JSON.stringify(body));
  }
  await main('/v1/cleanup/settings', { method: 'PATCH', body: JSON.stringify({ autoEnabled: true }) });
});

test('HUGINN_CLEANUP=off: autoEnabled reported false, and PATCH cannot turn it on (and says why)', async () => {
  const offData = path.join(tmp, 'data-off');
  fs.mkdirSync(offData);
  PORT_OFF = await freePortInBlock(13700, PORT_OFF, 50);   // another run of this file may hold the block's pick
  await startDaemon(PORT_OFF, { dataDir: offData, env: { HUGINN_CLEANUP: 'off' } }, 'off');
  const g = await api(PORT_OFF, '/v1/cleanup');
  assert.equal(g.body.settings.autoEnabled, false);
  assert.equal(g.body.settings.autoDisabledByEnv, true);
  const p = await api(PORT_OFF, '/v1/cleanup/settings', { method: 'PATCH', body: JSON.stringify({ autoEnabled: true }) });
  assert.equal(p.status, 409);
  assert.match(p.body.error, /HUGINN_CLEANUP=off/);
  const g2 = await api(PORT_OFF, '/v1/cleanup');
  assert.equal(g2.body.settings.autoEnabled, false);
  const ok = await api(PORT_OFF, '/v1/cleanup/settings', { method: 'PATCH', body: JSON.stringify({ compressTranscripts: true }) });
  assert.equal(ok.status, 200);
});

test('no file contents in any log line', async () => {
  assert.ok(logs.main.includes('cleanup:'), 'the cleanup logs what it does');
  assert.ok(!logs.main.includes(SECRET), 'a file content marker reached the log');
  assert.ok(!logs.off.includes(SECRET));
});
