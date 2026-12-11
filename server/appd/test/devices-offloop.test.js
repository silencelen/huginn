'use strict';
// Hostile checks of "the device registry (devices.json) and the device watch
// memo (device-watch.json) are saved off the event loop":
//   A. two devices beating every 100 ms for 5 s, an enrol, a watch and a removal,
//      while every call on those two files takes 1 s (preload
//      state-offloop-slowdisk.js; sync: Atomics.wait), then 5 s more of beats
//      while every call takes 6 s: the loop stays under 250 ms, no sync fs call
//      on them runs on the loop, a beat of the second window is answered within
//      3 s (one that waits for its save takes 6 s or more), and the newest beats land;
//   B. a beat during ENOSPC is answered and served from memory, written once
//      space is back with no beat after it; an enrol, a removal and a last beat
//      followed at once by a SIGTERM survive the restart;
//   C. 50 beats in about 200 ms: the file ends with the state the daemon holds,
//      and never shows an older one after a newer (guard: the old synchronous
//      save could not reorder);
//   D. the devices tick's watch memo (a watched device gone quiet) is saved off
//      the loop.
// Scratch folders only; the daemon gets a scratch claude dir, data and state
// dirs, a scratch relay script and a private tmux socket.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup'); // its scratch tmux server and socket go with the process
const { stopDaemon } = require('./stop-daemon');
const { cpuMeter, holdsWithCpu, CPU_CEILING_MS } = require('./mainthread-cpu');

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

let PORT = 13760 + (process.pid % 20);   // the block's pick; startDaemon() moves to a free port of it (./daemon-port)
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const TMUX_SOCK = `huginn-test-${process.pid}`;
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');
const daemons = [];

function makeRoot() {
  const root = scratch('dvo-');
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(root, d));
  fs.writeFileSync(path.join(root, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  fs.writeFileSync(path.join(root, 'relay.sh'), `printf 'sent\\n' >> '${path.join(root, 'relay.log')}'\n`, { mode: 0o700 });
  fs.writeFileSync(path.join(root, 'relay.log'), '');
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  return root;
}

async function startDaemon(root) {
  for (const c of daemons) if (c.exitCode === null && c.signalCode === null) await stopDaemon(c);
  const run = { root, child: null, out: '', err: '', token: fs.readFileSync(path.join(root, 'token'), 'utf8') };
  const data = path.join(root, 'data');
  // Another run of this file (another clone, on the same box) may hold this
  // port: the daemon could not listen, and the setup read another's answers.
  PORT = await freePortInBlock(13760, PORT);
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
      // The two files this change keeps in memory; the rest of the data dir is
      // another piece's.
      SLOWDISK_ONLY: '^(devices|device-watch)\\.json(\\.tmp)?$',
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

const gate = (root, ms) => (ms ? fs.writeFileSync(path.join(root, 'slow.gate'), String(ms)) : fs.rmSync(path.join(root, 'slow.gate'), { force: true }));
const readJson = (f) => { try { return JSON.parse(fs.readFileSync(f, 'utf8')); } catch { return null; } };
const onDisk = (root) => readJson(path.join(root, 'data', 'devices.json'));
const diskDevice = (root, id) => ((onDisk(root) || {}).devices || {})[id] || null;
const slowLog = (root) => fs.readFileSync(path.join(root, 'slow.log'), 'utf8').trim();
const syncHits = (root) => slowLog(root).split('\n').filter((l) => /^(sync|child) /.test(l));
const holds = (out) => [...out.matchAll(/loop: held (\d+) ms; in flight: ([^\n]*)/g)].map((m) => ({ ms: Number(m[1]), jobs: m[2] }));
const exited = (child) => (child.exitCode !== null || child.signalCode !== null
  ? Promise.resolve({ code: child.exitCode, signal: child.signalCode })
  : new Promise((ok) => child.once('exit', (code, signal) => ok({ code, signal }))));

async function enrol(run, name) {
  const r = await run.api('/v1/devices', { method: 'POST', body: JSON.stringify({ name, platform: 'windows', scope: 'work' }) });
  assert.equal(r.status, 201, JSON.stringify(r.body));
  return r.body;
}
const beat = (run, id, version) => run.api(`/v1/devices/${id}/beat`, { method: 'POST', body: JSON.stringify({ version }) });

/**
 * Pings the daemon until stopped; the worst answer time is the loop's worst hold. `worstCpu` is the most CPU time
 * the daemon's main thread used during one ping (on a starved box a ping waits for the CPU, not for the loop), and
 * `cpu.series` bounds the CPU of each hold the daemon logs meanwhile. A check passes the meter it sampled before
 * the request ahead of its mark in the output, so a hold whose line lands after the mark began after a sample.
 */
function pinger(run, cpu = cpuMeter(run.child.pid)) {
  const p = { worst: 0, worstCpu: 0, pings: 0, failed: [], done: false, cpu };
  p.cpu.sample();
  p.running = (async () => {
    while (!p.done) {
      const t0 = Date.now();
      const c0 = p.cpu.sample();
      const r = await run.api('/v1/ping').catch((e) => ({ status: 0, body: String((e && e.cause && e.cause.code) || (e && e.message) || e) }));
      const took = Date.now() - t0;
      p.worstCpu = Math.max(p.worstCpu, p.cpu.sample() - c0);
      p.worst = Math.max(p.worst, took);
      p.pings++;
      if (r.status !== 200) p.failed.push(`${r.status} after ${took} ms: ${JSON.stringify(r.body).slice(0, 80)}`);
      await wait(20);
    }
  })();
  p.stop = async () => { p.done = true; await p.running; p.cpu.sample(); return p; };
  return p;
}

after(async () => {
  for (const c of daemons) await stopDaemon(c);
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('A (daemon): two devices beating every 100 ms for 5 s, an enrol, a watch and a removal, every devices.json call taking 1 s, then 5 s more of beats with every call taking 6 s: loop under 250 ms, no sync call on the file, beats under 3 s, the newest beats land (main-thread CPU)', async () => {
  const root = makeRoot();
  const run = await startDaemon(root);
  const cpu = cpuMeter(run.child.pid);
  // The first CPU sample, 150 ms before the enrols ahead of `from` (see pinger): a logged hold's stretch starts up
  // to 100 ms before the hold, so a hold the enrols cause still starts its stretch after this sample.
  cpu.sample();
  await wait(150);
  const a = await enrol(run, 'ALPHA');
  const b = await enrol(run, 'BETA');
  await until(() => diskDevice(root, a.id) && diskDevice(root, b.id), 10_000, 'both enrolments on disk');
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  const from = run.out.length;
  gate(root, 1000);
  const p = pinger(run, cpu);
  const sent = { [a.id]: [], [b.id]: [] };
  // Each beat gets a version newer than every one before it, in both windows.
  const beater = async (id, window, t0) => {
    while (Date.now() - t0 < 5000) {
      const v = `v${sent[id].length}`;
      const s = Date.now();
      const r = await beat(run, id, v).catch((e) => ({ status: 0, body: String(e) }));
      sent[id].push({ v, window, status: r.status, ms: Date.now() - s });
      await wait(100);
    }
  };
  let acted;
  try {
    // Window 1, every devices.json call taking 1 s: the beats, an enrol, a watch and a removal.
    const t0 = Date.now();
    const actions = (async () => {
      const c = await enrol(run, 'GAMMA');
      const w = await run.api(`/v1/devices/${c.id}`, { method: 'PATCH', body: JSON.stringify({ watch: true }) });
      const g = await run.api(`/v1/devices/${c.id}`, { method: 'DELETE' });
      return { id: c.id, statuses: [w.status, g.status] };
    })();
    await Promise.all([beater(a.id, 1, t0), beater(b.id, 1, t0)]);
    acted = await actions;
    // Window 2, the beats alone, every devices.json call taking 6 s: a beat that waits for its save takes
    // 6 s or more; a beat on a starved box waits only for the CPU.
    gate(root, 6000);
    const t1 = Date.now();
    await Promise.all([beater(a.id, 2, t1), beater(b.id, 2, t1)]);
  } finally { await p.stop(); }
  const beats = [...sent[a.id], ...sent[b.id]];
  const second = beats.filter((x) => x.window === 2);
  const slowest = Math.max(...second.map((x) => x.ms));
  const hits = syncHits(root);
  const held = holdsWithCpu(run.out.slice(from), p.cpu.series).filter((h) => h.cpu >= CPU_CEILING_MS);
  assert.deepEqual(p.failed, [], `pings that failed (worst ${p.worst} ms; sync calls: ${hits.slice(0, 2).join(' | ')})`);
  p.cpu.check();
  assert.ok(p.worstCpu < CPU_CEILING_MS, `a ping used ${Math.round(p.worstCpu)} ms of the daemon main thread's CPU (it waited ${p.worst} ms; ${p.pings} pings); sync calls: ${hits.slice(0, 2).join(' | ')}`);
  assert.ok(slowest < 3000, `a beat of the second window (every devices.json call taking 6 s) was answered after ${slowest} ms`);
  assert.ok(second.length >= 6, `only ${second.length} beats in the second window's 5 s`);
  assert.deepEqual(beats.filter((x) => x.status !== 200), [], 'beats not answered 200');
  assert.deepEqual(acted.statuses, [200, 200]);
  assert.deepEqual(hits, [], 'a sync fs call on devices.json / device-watch.json ran on the loop');
  assert.deepEqual(held, [], `the daemon logged holds that used ${CPU_CEILING_MS} ms or more of its main thread's CPU`);
  gate(root, 0);
  const lastA = sent[a.id].at(-1).v;
  const lastB = sent[b.id].at(-1).v;
  await until(() => (diskDevice(root, a.id) || {}).version === lastA && (diskDevice(root, b.id) || {}).version === lastB
    && onDisk(root) && !diskDevice(root, acted.id), 15_000, `the newest beats (${lastA}, ${lastB}) and the removal on disk`);
  assert.equal(fs.statSync(path.join(root, 'data', 'devices.json')).mode & 0o777, 0o600);
});

test('B (daemon): a beat during ENOSPC is answered and served from memory, written once space is back; an enrol, a removal and a last beat survive an immediate SIGTERM', async () => {
  const root = makeRoot();
  let run = await startDaemon(root);
  const d = await enrol(run, 'DELTA');
  await until(() => diskDevice(root, d.id), 10_000, 'the enrolment on disk');
  fs.writeFileSync(path.join(root, 'slow.fail'), 'ENOSPC');
  const r = await beat(run, d.id, 'during-enospc');
  assert.equal(r.status, 200, JSON.stringify(r.body));
  const seen = await run.api(`/v1/devices/${d.id}`);
  assert.equal(seen.status, 200);
  assert.equal(seen.body.version, 'during-enospc', 'the beat is not served from memory');
  assert.equal(seen.body.online, true);
  await until(() => /^fail .*devices\.json/m.test(slowLog(root)), 5000, 'the save tried and failed');
  assert.equal(diskDevice(root, d.id).version ?? null, null, 'the file changed during ENOSPC');
  fs.rmSync(path.join(root, 'slow.fail'));
  await until(() => (diskDevice(root, d.id) || {}).version === 'during-enospc', 10_000,
    'the beat written once space is back, with no change after it');
  assert.equal([...run.out.matchAll(/devices: could not persist/g)].length, 1, run.out.slice(-600));

  gate(root, 500);
  const keep = await enrol(run, 'KEEP');
  const drop = await enrol(run, 'DROP');
  assert.equal((await run.api(`/v1/devices/${drop.id}`, { method: 'DELETE' })).status, 200);
  assert.equal((await beat(run, d.id, 'last')).status, 200);
  const before = (await run.api(`/v1/devices/${d.id}`)).body;
  run.child.kill('SIGTERM');
  const ex = await exited(run.child);
  gate(root, 0);
  assert.equal(ex.code, 0, `the stop: ${JSON.stringify(ex)} ${run.out.slice(-400)}`);
  assert.doesNotMatch(run.out, /NOT SAVED at the stop/);
  run = await startDaemon(root);
  const back = await run.api(`/v1/devices/${d.id}`);
  assert.equal(back.status, 200, 'the device is not enrolled after the restart');
  assert.equal(back.body.version, 'last');
  assert.equal(back.body.lastSeen, before.lastSeen, 'the last presence was lost');
  const kept = await run.api(`/v1/devices/${keep.id}`);
  assert.equal(kept.status, 200);
  assert.equal(kept.body.registeredAt, keep.registeredAt);
  assert.equal((await run.api(`/v1/devices/${drop.id}`)).status, 404, 'a removed device came back');
});

test('C (daemon, guard: the old synchronous save could not reorder): 50 beats in about 200 ms, each write taking 30 ms a call: the file ends with the state the daemon holds, never an older one after a newer', async () => {
  const root = makeRoot();
  const run = await startDaemon(root);
  const d = await enrol(run, 'EPSILON');
  await until(() => diskDevice(root, d.id), 10_000, 'the enrolment on disk');
  gate(root, 30);
  const seen = [];
  let watching = true;
  const watcher = (async () => {
    while (watching) {
      const x = diskDevice(root, d.id);
      if (x && x.lastSeen !== (seen.at(-1) || {}).lastSeen) seen.push({ lastSeen: x.lastSeen, version: x.version });
      await wait(3);
    }
  })();
  const t0 = Date.now();
  const sends = [];
  for (let i = 0; i < 50; i++) { sends.push(beat(run, d.id, `n${String(i).padStart(2, '0')}`)); await wait(4); }
  const rs = await Promise.all(sends);
  const took = Date.now() - t0;
  assert.deepEqual(rs.filter((x) => x.status !== 200), []);
  const held = (await run.api(`/v1/devices/${d.id}`)).body;
  await until(() => (diskDevice(root, d.id) || {}).lastSeen === held.lastSeen, 10_000, `the newest state (${held.version}) on disk`);
  await wait(300);
  watching = false;
  await watcher;
  gate(root, 0);
  assert.equal(diskDevice(root, d.id).version, held.version, `sent in ${took} ms`);
  for (let i = 1; i < seen.length; i++) {
    assert.ok(seen[i].lastSeen >= seen[i - 1].lastSeen, `an older state landed after a newer: ${JSON.stringify(seen)}`);
  }
});

test('D (daemon): the devices tick says a watched device went quiet and saves its watch memo off the loop (main-thread CPU)', async () => {
  const root = makeRoot();
  const id = '1a2b3c4d-0000-4000-8000-00000000000d';
  const now = Date.now();
  fs.writeFileSync(path.join(root, 'data', 'devices.json'), JSON.stringify({
    devices: { [id]: { name: 'QUIET', platform: 'windows', scope: 'work', registeredAt: now - 3 * 3600_000, lastSeen: now - 2 * 3600_000, watch: true } },
  }), { mode: 0o600 });
  const run = await startDaemon(root);
  const cpu = cpuMeter(run.child.pid);
  // The first CPU sample, 150 ms before the GET ahead of `from` (see pinger): a logged hold's stretch starts up
  // to 100 ms before the hold, so a hold the GET causes still starts its stretch after this sample.
  cpu.sample();
  await wait(150);
  assert.equal((await run.api(`/v1/devices/${id}`)).status, 200, 'the seeded registry was not loaded');
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  const from = run.out.length;
  gate(root, 1000);
  const p = pinger(run, cpu);
  const memo = path.join(root, 'data', 'device-watch.json');
  try {
    await until(() => (readJson(memo) || {})[id], 45_000, 'the watch memo on disk (the first devices tick is 30 s after the start)');
  } finally { await p.stop(); gate(root, 0); }
  assert.equal(readJson(memo)[id].told, true);
  const hits = syncHits(root);
  assert.deepEqual(p.failed, [], `pings that failed (worst ${p.worst} ms)`);
  p.cpu.check();
  assert.ok(p.worstCpu < CPU_CEILING_MS, `a ping used ${Math.round(p.worstCpu)} ms of the daemon main thread's CPU (it waited ${p.worst} ms); sync calls: ${hits.slice(0, 2).join(' | ')}`);
  assert.deepEqual(hits, [], 'a sync fs call on the device files ran on the loop');
  assert.deepEqual(holdsWithCpu(run.out.slice(from), p.cpu.series).filter((h) => h.cpu >= CPU_CEILING_MS), []);
  assert.equal(fs.statSync(memo).mode & 0o777, 0o600);
});
