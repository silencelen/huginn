'use strict';
// Hostile checks on how the device code uses its stores (devices.json and
// device-watch.json, held in memory by lib/statefile.js and saved off the loop).
// Each test says whether it is a GUARD (it passes: the behaviour holds) or a
// FINDING (it fails, and its message says what a client is told and what a
// restart then shows):
//   E1 the disk refuses writes (ENOSPC) past the 5 s wait of an enrol and a removal;
//   E2 a beat held mid-body across a DELETE, beats racing it and beats after it;
//   E3 a removal, an enrol and a beat that arrive while the daemon stops;
//   E4 a /work poll's change to the row (lock state, lastSeen) as the last change before a stop;
//   E5 a watched row leaving the watch memo is a memo change too;
//   E6 devices.json missing, an empty object, or cut short at the start;
//   E7 a registry whose `devices` is an array.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process
const { stopDaemon } = require('./stop-daemon');

const wait = (ms) => new Promise((ok) => setTimeout(ok, ms));
const scratchDirs = [];
const scratch = (prefix) => { const d = fs.mkdtempSync(path.join(os.tmpdir(), prefix)); scratchDirs.push(d); return d; };
async function until(fn, ms, what) {
  const t0 = Date.now();
  for (;;) {
    let v;
    try { v = await fn(); } catch { v = null; }
    if (v) return v;
    if (Date.now() - t0 > ms) throw new Error(`timed out after ${ms} ms: ${what}`);
    await wait(25);
  }
}

let PORT = 13780 + (process.pid % 20);
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');   // the start moves PORT to a free port of its block
const TMUX_SOCK = `huginn-test-${process.pid}`;
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');
const daemons = [];

function makeRoot() {
  const root = scratch('dsc-');
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(root, d));
  fs.writeFileSync(path.join(root, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  fs.writeFileSync(path.join(root, 'relay.sh'), `printf 'sent\\n' >> '${path.join(root, 'relay.log')}'\n`, { mode: 0o700 });
  fs.writeFileSync(path.join(root, 'relay.log'), '');
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  return root;
}

async function startDaemon(root, extraEnv = {}) {
  for (const c of daemons) if (c.exitCode === null && c.signalCode === null) await stopDaemon(c);
  const run = { root, child: null, out: '', err: '', token: fs.readFileSync(path.join(root, 'token'), 'utf8') };
  const data = path.join(root, 'data');
  PORT = await freePortInBlock(13780, PORT);   // another run of this file may hold the block's pick
  BASE = `http://127.0.0.1:${PORT}`;
  run.child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(root, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: data,
      HUGINN_APPD_TOKEN_FILE: path.join(root, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(root, 'state'),
      HUGINN_APPD_WORKDIR: root,
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(root, 'relay.sh'),
      HUGINN_APPD_LOOP_LAG_MS: '100',
      NODE_OPTIONS: `--require ${PRELOAD}`,
      SLOWDISK_ROOT: data,
      SLOWDISK_GATE: path.join(root, 'slow.gate'),
      SLOWDISK_FAIL: path.join(root, 'slow.fail'),
      SLOWDISK_HALF: path.join(root, 'slow.half'),
      SLOWDISK_LOG: path.join(root, 'slow.log'),
      SLOWDISK_MS: '1000',
      SLOWDISK_ONLY: '^(devices|device-watch)\\.json(\\.tmp)?$',
      ...extraEnv,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  daemons.push(run.child);
  run.child.stdout.on('data', (b) => { run.out += b; });
  run.child.stderr.on('data', (b) => { run.err += b; });
  run.api = async (p, init = {}) => {
    const r = await fetch(BASE + p, { ...init, headers: { Authorization: `Bearer ${run.token}`, 'Content-Type': 'application/json', ...(init.headers || {}) } });
    const text = await r.text();
    let body = text;
    try { body = JSON.parse(text); } catch { /* not JSON */ }
    return { status: r.status, body };
  };
  await until(async () => (await run.api('/v1/ping')).status === 200, 30_000, `the daemon answering (${run.err.slice(-400)})`);
  await ownDaemon(run.child, () => run.out + run.err, PORT);   // what answered is this daemon, or the error says what it printed
  if ((await run.api('/v1/scratchpads')).status === 401) throw new Error(`port ${PORT} is held by another huginn-appd`);
  return run;
}

after(async () => {
  for (const c of daemons) await stopDaemon(c);
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

const gate = (root, ms) => (ms ? fs.writeFileSync(path.join(root, 'slow.gate'), String(ms)) : fs.rmSync(path.join(root, 'slow.gate'), { force: true }));
const diskFull = (root, on) => (on ? fs.writeFileSync(path.join(root, 'slow.fail'), 'ENOSPC') : fs.rmSync(path.join(root, 'slow.fail'), { force: true }));
const readJson = (f) => { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch { return null; } };
const onDisk = (root) => readJson(path.join(root, 'data', 'devices.json'));
const diskDevice = (root, id) => ((onDisk(root) || {}).devices || {})[id] || null;
const exited = (child) => (child.exitCode !== null || child.signalCode !== null
  ? Promise.resolve({ code: child.exitCode, signal: child.signalCode })
  : new Promise((ok) => child.once('exit', (code, signal) => ok({ code, signal }))));
const notSaved = (out) => (out.match(/[^\n]*NOT SAVED[^\n]*/) || ['(no NOT SAVED line)'])[0].trim();
const failed = (e) => ({ status: `error ${(e.cause && e.cause.code) || e.message}`, body: null });

const enrolBody = (name) => JSON.stringify({ name, platform: 'windows', scope: 'work' });
async function enrol(run, name) {
  const r = await run.api('/v1/devices', { method: 'POST', body: enrolBody(name) });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  return r.body;
}
const beat = (run, id, version) => run.api(`/v1/devices/${id}/beat`, { method: 'POST', body: JSON.stringify({ version }) });

/** A beat whose headers are sent now and whose body is sent by finish(): the route is past its lookup, waiting. */
function heldBeat(run, id, body) {
  const data = Buffer.from(JSON.stringify(body));
  const req = http.request({
    host: '127.0.0.1', port: PORT, method: 'POST', path: `/v1/devices/${id}/beat`,
    headers: { Authorization: `Bearer ${run.token}`, 'Content-Type': 'application/json', 'Content-Length': data.length },
  });
  const answered = new Promise((ok) => {
    req.on('response', (res) => { let t = ''; res.on('data', (c) => { t += c; }); res.on('end', () => ok({ status: res.statusCode, text: t })); });
    req.on('error', (e) => ok({ status: `error ${e.code || e.message}`, text: '' }));
  });
  req.write(data.subarray(0, 3));
  return { finish: () => { req.end(data.subarray(3)); return answered; } };
}

test('E1 (daemon, FINDING when red): the disk refuses writes past the 5 s wait; a removal answered 200 must not be back and an enrol answered 201 must not be gone after a restart', async (t) => {
  const root = makeRoot();
  let run = await startDaemon(root);
  const gone = await enrol(run, 'GONE');
  await until(() => diskDevice(root, gone.id), 10_000, 'the first enrolment on disk');
  diskFull(root, true);
  let t0 = Date.now();
  const del = await run.api(`/v1/devices/${gone.id}`, { method: 'DELETE' });
  const delMs = Date.now() - t0;
  const stillInFile = !!diskDevice(root, gone.id);
  t0 = Date.now();
  const add = await run.api('/v1/devices', { method: 'POST', body: enrolBody('FRESH') });
  const addMs = Date.now() - t0;
  const freshId = add.body && add.body.id;
  const freshInFile = !!(freshId && diskDevice(root, freshId));
  // The disk is still full at the stop, so the stop's flush cannot write either;
  // space is freed after the exit and the daemon started again.
  run.child.kill('SIGTERM');
  const ex = await exited(run.child);
  const stopLine = notSaved(run.out);
  diskFull(root, false);
  run = await startDaemon(root);
  const delAfter = (await run.api(`/v1/devices/${gone.id}`)).status;
  const addAfter = freshId ? (await run.api(`/v1/devices/${freshId}`)).status : null;
  const facts = `DELETE answered ${del.status} after ${delMs} ms (the file still held the row: ${stillInFile}); `
    + `enrol answered ${add.status} after ${addMs} ms (in the file: ${freshInFile}); stop exit ${ex.code}: ${stopLine}; `
    + `after the restart GET removed row = ${delAfter}, enrolled row = ${addAfter}`;
  t.diagnostic(facts);
  const broken = [];
  if (del.status === 200 && delAfter !== 404) broken.push('a removal answered 200 is back after the restart');
  if (add.status === 201 && addAfter !== 200) broken.push('an enrol answered 201 is gone after the restart');
  assert.deepEqual(broken, [], facts);
});

test('E2 (daemon, GUARD): a beat held mid-body across a DELETE, beats racing it and beats after it: the row stays removed, in the file and after a restart', async (t) => {
  const root = makeRoot();
  let run = await startDaemon(root);
  const d = await enrol(run, 'RACER');
  const other = await enrol(run, 'BYSTANDER');
  assert.ok(diskDevice(root, d.id) && diskDevice(root, other.id), 'an enrol answered 201 is not in the file at its answer');
  gate(root, 40); // every devices.json call takes 40 ms: the removal's save overlaps the beats' saves
  const held = heldBeat(run, d.id, { version: 'held' });
  await wait(200);
  const burst = [];
  for (let i = 0; i < 20; i++) { burst.push(beat(run, d.id, `b${i}`).catch(failed)); burst.push(beat(run, other.id, `o${i}`).catch(failed)); await wait(5); }
  const del = await run.api(`/v1/devices/${d.id}`, { method: 'DELETE' });
  assert.equal(del.status, 200, JSON.stringify(del.body));
  assert.equal(diskDevice(root, d.id), null, 'a removal answered 200 is still in the file');
  const late = await held.finish();
  const raced = await Promise.all(burst);
  const afterDel = [];
  for (let i = 0; i < 5; i++) afterDel.push((await beat(run, d.id, `late${i}`)).status);
  t.diagnostic(`held beat answered ${late.status} ${late.text.slice(0, 80)}; racing beats: ${raced.map((r) => r.status).join(',')}`);
  assert.deepEqual(afterDel, [404, 404, 404, 404, 404], 'a beat after the removal was accepted');
  assert.equal((await run.api(`/v1/devices/${d.id}`)).status, 404, 'the held beat brought the row back in memory');
  assert.equal((await beat(run, other.id, 'last')).status, 200);
  await until(() => (diskDevice(root, other.id) || {}).version === 'last', 10_000, 'the bystander\'s last beat in the file');
  assert.equal(diskDevice(root, d.id), null, 'the removed row is back in the file');
  gate(root, 0);
  run.child.kill('SIGTERM');
  assert.equal((await exited(run.child)).code, 0);
  run = await startDaemon(root);
  assert.equal((await run.api(`/v1/devices/${d.id}`)).status, 404, 'a removed row came back after the restart');
  assert.equal((await run.api(`/v1/devices/${other.id}`)).body.version, 'last');
});

test('E3 (daemon, GUARD): SIGTERM, then a removal, an enrol and a beat that arrive while the daemon stops: each one answered is what the restart shows', async (t) => {
  const root = makeRoot();
  let run = await startDaemon(root);
  const x = await enrol(run, 'XRAY');
  const y = await enrol(run, 'YANKEE');
  gate(root, 50);
  for (let i = 0; i < 5; i++) assert.equal((await beat(run, y.id, `pre${i}`)).status, 200);
  run.child.kill('SIGTERM');
  const [del, add, bt] = await Promise.all([
    run.api(`/v1/devices/${x.id}`, { method: 'DELETE' }).catch(failed),
    run.api('/v1/devices', { method: 'POST', body: enrolBody('ZULU') }).catch(failed),
    beat(run, y.id, 'during-stop').catch(failed),
  ]);
  const ex = await exited(run.child);
  gate(root, 0);
  const said = `during the stop: DELETE ${del.status}, enrol ${add.status}, beat ${bt.status}; exit ${ex.code}; ${notSaved(run.out)}`;
  t.diagnostic(said);
  run = await startDaemon(root);
  const broken = [];
  if (del.status === 200 && (await run.api(`/v1/devices/${x.id}`)).status !== 404) broken.push('a removal answered 200 during the stop is back');
  if (add.status === 201 && (await run.api(`/v1/devices/${add.body.id}`)).status !== 200) broken.push('an enrol answered 201 during the stop is gone');
  if (bt.status === 200 && (await run.api(`/v1/devices/${y.id}`)).body.version !== 'during-stop') broken.push('a beat answered 200 during the stop is lost');
  assert.deepEqual(broken, [], said);
});

test('E4 (daemon, FINDING when red): a /work poll changes the row (lock state, lastSeen) like a beat does; as the last change before a stop it must survive the restart', async () => {
  const root = makeRoot();
  let run = await startDaemon(root);
  const d = await enrol(run, 'LOCKER');
  assert.equal((await beat(run, d.id, 'v1')).status, 200);
  await until(() => (diskDevice(root, d.id) || {}).version === 'v1', 10_000, 'the beat in the file');
  await wait(50);
  const w = await run.api(`/v1/devices/${d.id}/work?wait=1&locked=1`);
  assert.equal(w.status, 200, JSON.stringify(w.body));
  const held = (await run.api(`/v1/devices/${d.id}`)).body;
  assert.equal(held.locked, true, 'the poll did not change the row');
  await wait(500);
  run.child.kill('SIGTERM');
  assert.equal((await exited(run.child)).code, 0);
  const file = diskDevice(root, d.id) || {};
  run = await startDaemon(root);
  const back = (await run.api(`/v1/devices/${d.id}`)).body;
  assert.deepEqual({ locked: back.locked, lastSeen: back.lastSeen }, { locked: true, lastSeen: held.lastSeen },
    `served before the stop: locked ${held.locked}, lastSeen ${held.lastSeen}; the file at the stop: locked ${file.locked}, lastSeen ${file.lastSeen}`);
});

test('E5 (daemon, FINDING when red): a watched row that leaves the watch memo (unwatched after its outage was told) is a memo change; a restart must not announce that closed outage as a recovery', async () => {
  const root = makeRoot();
  const id = '1a2b3c4d-0000-4000-8000-0000000000e5';
  const now = Date.now();
  // The files as the daemon leaves them once it has said this row went quiet 2 h ago.
  fs.writeFileSync(path.join(root, 'data', 'devices.json'), JSON.stringify({
    devices: { [id]: { name: 'WATCHED', platform: 'windows', scope: 'work', registeredAt: now - 3 * 3600_000, lastSeen: now - 2 * 3600_000, watch: true } },
  }), { mode: 0o600 });
  fs.writeFileSync(path.join(root, 'data', 'device-watch.json'), JSON.stringify({
    [id]: { down: now - 2 * 3600_000, told: true, toldAt: now - 2 * 3600_000 + 600_000 },
  }), { mode: 0o600 });
  const memoFile = path.join(root, 'data', 'device-watch.json');
  const recoveries = (out) => out.match(/devices: WATCHED back after[^\n]*/g) || [];
  let t0 = Date.now();
  let run = await startDaemon(root);
  // Unwatched, then back: the first tick (30 s after the start) drops the row from the memo.
  assert.equal((await run.api(`/v1/devices/${id}`, { method: 'PATCH', body: JSON.stringify({ watch: false }) })).status, 200);
  assert.equal((await beat(run, id, 'back')).status, 200);
  await wait(Math.max(0, t0 + 34_000 - Date.now()));
  // Watched again while it is up; the second tick: nothing is owed.
  assert.equal((await run.api(`/v1/devices/${id}`, { method: 'PATCH', body: JSON.stringify({ watch: true }) })).status, 200);
  await wait(Math.max(0, t0 + 64_000 - Date.now()));
  const withoutRestart = recoveries(run.out);
  const memoAtStop = JSON.stringify(readJson(memoFile));
  run.child.kill('SIGTERM');
  assert.equal((await exited(run.child)).code, 0);
  assert.deepEqual(withoutRestart, [], 'the daemon announced a recovery without a restart');
  t0 = Date.now();
  run = await startDaemon(root);
  await wait(Math.max(0, t0 + 35_000 - Date.now()));
  const relayCalls = fs.readFileSync(path.join(root, 'relay.log'), 'utf8').split('\n').filter(Boolean).length;
  assert.deepEqual(recoveries(run.out), [], `no recovery before the restart; device-watch.json at the stop: ${memoAtStop}; relay calls: ${relayCalls}`);
});

test('E6 (daemon, GUARD): devices.json missing, an empty object, or cut short: the store starts empty and the first enrol is in the file when it is answered', async () => {
  const cases = [
    ['missing', null],
    ['an empty object', '{}'],
    ['cut short', '{"devices": {"1a2b3c4d-0000-4000-8000-0000000000aa": {"name": "HALF'],
  ];
  for (const [label, content] of cases) {
    const root = makeRoot();
    if (content !== null) fs.writeFileSync(path.join(root, 'data', 'devices.json'), content, { mode: 0o600 });
    const run = await startDaemon(root);
    const d = await enrol(run, 'FIRST');
    const file = onDisk(root);
    assert.ok(file && file.devices && file.devices[d.id], `${label}: the enrol answered 201 is not in the file: ${JSON.stringify(file)}`);
    assert.deepEqual(Object.keys(file.devices), [d.id], `${label}: ${JSON.stringify(file)}`);
    assert.equal(fs.statSync(path.join(root, 'data', 'devices.json')).mode & 0o777, 0o600, label);
  }
});

test('E7 (daemon, FINDING when red): a registry whose `devices` is an array passes the start-up shape check; an enrol is answered 201 and served, and must be in the file', async () => {
  const root = makeRoot();
  fs.writeFileSync(path.join(root, 'data', 'devices.json'), '{"devices": []}', { mode: 0o600 });
  let run = await startDaemon(root);
  const d = await enrol(run, 'LISTED');
  const served = (await run.api(`/v1/devices/${d.id}`)).status;
  const fileText = fs.readFileSync(path.join(root, 'data', 'devices.json'), 'utf8').replace(/\s+/g, '');
  run.child.kill('SIGTERM');
  await exited(run.child);
  run = await startDaemon(root);
  const afterRestart = (await run.api(`/v1/devices/${d.id}`)).status;
  assert.equal(afterRestart, 200, `enrol answered 201, GET ${served} before the stop; the file held ${fileText}; GET after the restart ${afterRestart}`);
});

test('E8 (daemon, GUARD): with every file in the data dir watched, 20 beats and 3 /work polls reach no synchronous file call or child process from a request', async (t) => {
  const root = makeRoot();
  const run = await startDaemon(root, { SLOWDISK_ONLY: '.*' });
  const d = await enrol(run, 'POLLER');
  await wait(300);
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  gate(root, 5);
  const calls = [];
  for (let i = 0; i < 3; i++) calls.push(run.api(`/v1/devices/${d.id}/work?wait=1&locked=${i % 2}`));
  for (let i = 0; i < 20; i++) { calls.push(beat(run, d.id, `p${i}`)); await wait(20); }
  const rs = await Promise.all(calls);
  gate(root, 0);
  assert.deepEqual(rs.filter((r) => r.status !== 200).map((r) => r.status), []);
  const lines = fs.readFileSync(path.join(root, 'slow.log'), 'utf8').split('\n').filter((l) => /^(sync|child) /.test(l));
  t.diagnostic(`sync/child lines in the window, any cause: ${lines.length}${lines.length ? `; first: ${lines[0].slice(0, 160)}` : ''}`);
  assert.deepEqual(lines.filter((l) => /handleRequest/.test(l)), [], 'a beat or a /work poll reached a synchronous call');
});
