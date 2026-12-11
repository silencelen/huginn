'use strict';
// Hostile checks of "the daemon's own state is saved off the event loop":
//   1. lib/statefile.js, the one coalescing writer: read once at open; 50 changes
//      end with the newest on disk, one write in flight, never an older state
//      after a newer; EIO/ENOSPC logs once, keeps memory, does not spin, and the
//      next change writes; flush has a ceiling; 0600; a crash mid-write leaves
//      the previous file whole (tmp + rename).
//   2. a real daemon whose sync AND async fs calls under its data dir take 2 s
//      (preload state-offloop-slowdisk.js; sync: Atomics.wait): alert ticks,
//      state-dir events and the hot routes keep its loop lag under 250 ms, and
//      no sync fs call under the data dir and no sync child-process call runs
//      on its loop meanwhile;
//   3. EIO, then ENOSPC on the daemon's saves: no crash, no spin, the setting
//      holds, the next change lands;
//   4. 50 changes through POST /v1/alerts in about 200 ms: the file ends with
//      the newest (guard: the old synchronous save could not reorder);
//   5. restart: a SIGTERM right after an alert went out flushes its dedupe and
//      baseline, so the restarted daemon does not send it again (guard); a crash
//      in the middle of a write leaves the previous file whole (guard).
// Scratch folders only; the daemon gets a scratch claude dir, data and state
// dirs, a scratch relay script and a private tmux socket.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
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
const statefile = () => require('../lib/statefile');

/** fs.promises' writeFile and rename, with a delay, an injected failure, a hang and a half write. */
function fakeFsp() {
  const f = {
    calls: [], written: [], overlap: 0, open: false, delayMs: 0, fail: null, hang: false, half: false,
    async writeFile(p, data, opts) {
      if (f.open) f.overlap++;
      f.open = true;
      f.calls.push('writeFile');
      try {
        if (f.delayMs) await wait(f.delayMs);
        if (f.hang) return await new Promise(() => { });
        if (f.half) {
          await fs.promises.writeFile(p, String(data).slice(0, String(data).length >> 1), opts);
          throw Object.assign(new Error('EIO: injected after half the data'), { code: 'EIO' });
        }
        if (f.fail) throw Object.assign(new Error(`${f.fail}: injected`), { code: f.fail });
        await fs.promises.writeFile(p, data, opts);
        f.written.push(JSON.parse(String(data)));
      } catch (e) { f.open = false; throw e; }
    },
    async rename(a, b) {
      f.calls.push('rename');
      try { if (f.delayMs) await wait(f.delayMs); return await fs.promises.rename(a, b); } finally { f.open = false; }
    },
  };
  return f;
}
function openStore(dir, fsp, logs, extra = {}) {
  return statefile().open({
    file: path.join(dir, 'state.json'), fallback: () => ({ n: -1 }), label: 'unit', fsp,
    log: (...a) => logs.push(a.join(' ')), ...extra,
  });
}
const onDisk = (dir) => JSON.parse(fs.readFileSync(path.join(dir, 'state.json'), 'utf8'));

test('attack 2 (unit): 50 changes in a burst and 50 over 200 ms: one write in flight, written in order, the newest last', async () => {
  const dir = scratch('sod-u1-');
  const fsp = fakeFsp();
  fsp.delayMs = 30;
  const s = openStore(dir, fsp, []);
  for (let i = 0; i < 50; i++) s.set({ n: i });
  assert.equal(await s.flush(5000), true);
  assert.deepEqual(onDisk(dir), { n: 49 });
  assert.ok(fsp.written.length <= 3, `${fsp.written.length} writes for one burst`);
  for (let i = 50; i < 100; i++) { s.set({ n: i }); await wait(4); }
  assert.equal(await s.flush(5000), true);
  assert.deepEqual(onDisk(dir), { n: 99 });
  assert.equal(fsp.overlap, 0, 'a write began while another was in flight');
  const ns = fsp.written.map((w) => w.n);
  for (let i = 1; i < ns.length; i++) assert.ok(ns[i] > ns[i - 1], `an older state was written after a newer: ${ns.join(',')}`);
  assert.ok(ns.length < 60, `${ns.length} writes for 100 changes`);
  assert.equal(s.busy(), false);
  assert.equal(fs.statSync(path.join(dir, 'state.json')).mode & 0o777, 0o600);
});

test('attack 2 (unit): EIO then ENOSPC: logged once, memory kept, no spin (a retry waits for its back-off), the next change writes', async () => {
  const dir = scratch('sod-u2-');
  const fsp = fakeFsp();
  const logs = [];
  const s = openStore(dir, fsp, logs);
  s.set({ n: 1 });
  await s.flush(2000);
  fsp.fail = 'EIO';
  s.set({ n: 2 });
  await s.flush(2000);
  fsp.fail = 'ENOSPC';
  s.get().n = 3;
  s.changed();
  await s.flush(2000);
  assert.deepEqual(s.get(), { n: 3 }, 'the in-memory state was lost');
  assert.deepEqual(onDisk(dir), { n: 1 }, 'the file is not the last good one');
  assert.equal(logs.filter((l) => /could not persist/.test(l)).length, 1, logs.join('\n'));
  const calls = fsp.calls.length;
  await wait(300);
  assert.equal(fsp.calls.length, calls, 'it retried without a change (a spin)');
  fsp.fail = null;
  s.set({ n: 4 });
  await s.flush(2000);
  assert.deepEqual(onDisk(dir), { n: 4 });
  assert.ok(logs.some((l) => /saved again/.test(l)), logs.join('\n'));
});

test('attack 3 (unit): flush has a ceiling; a crash mid-write leaves the previous file whole; read once at open', async () => {
  const dir = scratch('sod-u3-');
  const fsp = fakeFsp();
  const logs = [];
  let reads = 0;
  const readFileSync = (...a) => { reads++; return fs.readFileSync(...a); };
  fs.writeFileSync(path.join(dir, 'state.json'), JSON.stringify({ n: 7 }));
  const s = openStore(dir, fsp, logs, { readFileSync });
  for (let i = 0; i < 100; i++) assert.equal(s.get().n, 7);
  assert.equal(reads, 1, 'the file was read more than once');
  fsp.half = true;
  s.set({ n: 8, pad: 'x'.repeat(4000) });
  await s.flush(2000);
  assert.deepEqual(onDisk(dir), { n: 7 }, 'a half-written save reached the file');
  assert.ok(fs.statSync(path.join(dir, 'state.json.tmp')).size > 0, 'the half write never happened');
  fsp.half = false;
  fsp.hang = true;
  s.set({ n: 9 });
  const t0 = Date.now();
  assert.equal(await s.flush(150), false, 'a hung write reported flushed');
  const took = Date.now() - t0;
  assert.ok(took >= 140 && took < 1500, `flush(150) took ${took} ms`);
  assert.equal(s.busy(), true);
  const t1 = Date.now();
  assert.equal(await statefile().flushAll(150), false);
  assert.ok(Date.now() - t1 < 1500, 'flushAll ignored its ceiling');
  fs.writeFileSync(path.join(dir, 'bad.json'), '{"n": 1');
  const bad = statefile().open({ file: path.join(dir, 'bad.json'), fallback: () => ({ n: -1 }), label: 'bad', fsp: fakeFsp() });
  assert.deepEqual(bad.get(), { n: -1 });
  const none = statefile().open({ file: path.join(dir, 'none.json'), fallback: () => ({ n: -2 }), label: 'none', fsp: fakeFsp() });
  assert.deepEqual(none.get(), { n: -2 });
});

// ------------------------------------------------------------------ a real daemon
let PORT = 15800 + (process.pid % 20);   // the block's pick; startDaemon() moves to a free port of it (./daemon-port)
let BASE = `http://127.0.0.1:${PORT}`;
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const SESS = `sod_${process.pid}`;
const CLAUDE_ID = `sod-${process.pid}-0000`;
const TMUX_SOCK = `huginn-test-${process.pid}`;
const DEVICE = '0f0e0d0c-0b0a-4908-8706-050403020100';
const PRELOAD = path.join(__dirname, 'state-offloop-slowdisk.js');
const daemons = [];

function tmux(args) { return execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { encoding: 'utf8' }).trim(); }

/** A scratch root that keeps its data dir across restarts of the daemon. */
function makeRoot() {
  const root = scratch('sod-d-');
  for (const d of ['data', 'state', 'claude']) fs.mkdirSync(path.join(root, d));
  fs.writeFileSync(path.join(root, 'token'), crypto.randomBytes(32).toString('hex'), { mode: 0o600 });
  // The relay is sourced by the daemon's shim: one line per delivery.
  fs.writeFileSync(path.join(root, 'relay.sh'), `printf 'sent\\n' >> '${path.join(root, 'relay.log')}'\n`, { mode: 0o700 });
  fs.writeFileSync(path.join(root, 'relay.log'), '');
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  try { tmux(['has-session', '-t', `=${SESS}`]); } catch {
    tmux(['new-session', '-d', '-s', SESS, '-c', root, '-x', '80', '-y', '24', 'cat >/dev/null']);
  }
  return root;
}

async function startDaemon(root) {
  // A test that failed left its daemon on the port: stopped here, so the next test still runs.
  for (const c of daemons) if (c.exitCode === null && c.signalCode === null) await stopDaemon(c);
  const run = { root, child: null, out: '', err: '', token: fs.readFileSync(path.join(root, 'token'), 'utf8') };
  const data = path.join(root, 'data');
  // Another run of this file (another clone, on the same box) may hold this
  // port: the daemon could not listen, and the setup read another's answers.
  PORT = await freePortInBlock(15800, PORT);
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
      SLOWDISK_MS: '2000',
      // The files this change keeps in memory or reads off the loop; the rest of
      // the data dir (the session registry, accounts, rounds, usage, headroom.json,
      // devices) is listed, not yet moved.
      SLOWDISK_ONLY: '^(alerts\\.json|clients\\.json|headroom-settings\\.json|session-meta|chats|projects)(\\.tmp)?(/|$)',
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

function setState(root, word) {
  const tmp = path.join(root, `state-${word}.w`);
  fs.writeFileSync(tmp, JSON.stringify({ state: word, sessionId: CLAUDE_ID, cwd: root, ts: Math.floor(Date.now() / 1000) }));
  fs.renameSync(tmp, path.join(root, 'state', SESS));
}
const alertsOnDisk = (root) => { try { return JSON.parse(fs.readFileSync(path.join(root, 'data', 'alerts.json'), 'utf8')); } catch { return null; } };
const prevOnDisk = (root) => ((alertsOnDisk(root) || {}).prev || {}).sessions?.[SESS];
const slowLog = (root) => fs.readFileSync(path.join(root, 'slow.log'), 'utf8').trim();
const relayed = (root) => fs.readFileSync(path.join(root, 'relay.log'), 'utf8').split('\n').filter(Boolean).length;
const holds = (out) => [...out.matchAll(/loop: held (\d+) ms; in flight: ([^\n]*)/g)].map((m) => ({ ms: Number(m[1]), jobs: m[2] }));
const exited = (child) => (child.exitCode !== null || child.signalCode !== null
  ? Promise.resolve({ code: child.exitCode, signal: child.signalCode })
  : new Promise((ok) => child.once('exit', (code, signal) => ok({ code, signal }))));

after(async () => {
  for (const c of daemons) await stopDaemon(c);
  try { tmux(['kill-server']); } catch { /* no server */ }
  for (const d of scratchDirs) fs.rmSync(d, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('attack 1+4 (daemon): with every data-dir call taking 2 s, alert ticks, state events and the hot routes keep the loop under 250 ms; no sync fs or child call on the loop (main-thread CPU)', async (t) => {
  const root = makeRoot();
  setState(root, 'idle');
  const run = await startDaemon(root);
  setState(root, 'running');
  await until(() => prevOnDisk(root) === 'running', 20_000, 'the first tick\'s baseline on disk');
  // Each ping and each logged hold is bounded by the CPU time the daemon's main thread
  // used across it (on a starved box both wait for the CPU, not for the loop); the
  // slow.log record still names every sync call on the loop. The first sample comes
  // before the quiet wait, so a hold whose line lands after `from` began after a sample.
  const cpu = cpuMeter(run.child.pid);
  cpu.sample();
  await wait(1500);
  fs.writeFileSync(path.join(root, 'slow.log'), '');
  cpu.sample();
  const from = run.out.length;
  fs.writeFileSync(path.join(root, 'slow.gate'), '2000');
  let worst = 0;
  let worstCpu = 0;
  let pings = 0;
  const failed = [];
  let done = false;
  // A ping that fails (a reset while the loop is held) measured a hold too: its
  // time is counted and reported by the assertions below, never thrown first.
  const pinger = (async () => {
    while (!done) {
      const t0 = Date.now();
      const c0 = cpu.sample();
      const r = await run.api('/v1/ping').catch((e) => ({ status: 0, body: String((e && e.cause && e.cause.code) || (e && e.message) || e) }));
      const took = Date.now() - t0;
      worstCpu = Math.max(worstCpu, cpu.sample() - c0);
      worst = Math.max(worst, took);
      if (r.status === 200) pings++;
      else failed.push(`${took} ms (${r.status || r.body})`);
      await wait(50);
    }
  })();
  const routes = (async () => {
    while (!done) {
      for (const p of ['/v1/sessions', `/v1/sessions/${SESS}/screen`, `/v1/devices/${DEVICE}/work`, '/v1/alerts']) {
        await run.api(p).catch(() => null);
      }
      await wait(400);
    }
  })();
  let word = 'running';
  const t0 = Date.now();
  while (Date.now() - t0 < 12_000) {
    word = word === 'running' ? 'idle' : 'running';
    setState(root, word);
    await wait(700);
  }
  done = true;
  await pinger;
  await routes;
  fs.rmSync(path.join(root, 'slow.gate'));
  cpu.sample();
  const lagLines = holdsWithCpu(run.out.slice(from), cpu.series);
  const slow = slowLog(root);
  const failures = failed.length ? `; ${failed.length} failed after ${failed.slice(0, 8).join(', ')}` : '';
  t.diagnostic(`slowest ping ${worst} ms (most daemon main-thread CPU in one ping ${Math.round(worstCpu)} ms) of ${pings} answered${failures}; loop holds >= 100 ms: ${lagLines.map((h) => `${h.ms} (cpu ${h.cpu}; ${h.jobs})`).join('; ') || 'none'}`);
  assert.equal(slow, '', `sync fs calls under the data dir or sync child calls on the loop (slowest ping ${worst} ms${failures}):\n${slow.split('\n').slice(0, 40).join('\n')}`);
  assert.ok(pings > 50, `only ${pings} pings answered${failures}`);
  assert.deepEqual(failed, [], `pings that failed (slowest ping ${worst} ms)`);
  cpu.check();
  assert.ok(worstCpu < CPU_CEILING_MS, `/v1/ping used ${Math.round(worstCpu)} ms of the daemon main thread's CPU (it waited ${worst} ms)${failures}`);
  const big = lagLines.filter((h) => h.cpu >= CPU_CEILING_MS);
  assert.deepEqual(big, [], `the loop was held with ${CPU_CEILING_MS} ms or more of the main thread's CPU`);
  await until(() => prevOnDisk(root) === word, 20_000, `the last state (${word}) on disk once the disk is quick again`);
  await stopDaemon(run.child);
});

test('attack 2 (daemon): EIO then ENOSPC on the saves: no crash, no spin, the setting holds, logged once, the next change lands', async () => {
  const root = makeRoot();
  setState(root, 'idle');
  const run = await startDaemon(root);
  await until(() => alertsOnDisk(root) || run.api('/v1/alerts').then((r) => r.status === 200), 10_000, 'alerts');
  assert.equal((await run.api('/v1/alerts', { method: 'POST', body: JSON.stringify({ mode: 'fallback' }) })).status, 200);
  await until(() => (alertsOnDisk(root) || {}).mode === 'fallback', 10_000, 'mode fallback on disk');
  fs.writeFileSync(path.join(root, 'slow.fail'), 'EIO');
  assert.equal((await run.api('/v1/alerts', { method: 'POST', body: JSON.stringify({ mode: 'always' }) })).status, 200);
  await wait(300);
  assert.equal((await run.api('/v1/alerts')).body.mode, 'always', 'the setting did not hold while the disk failed');
  fs.writeFileSync(path.join(root, 'slow.fail'), 'ENOSPC');
  setState(root, 'running');
  await wait(800);
  const fails = slowLog(root).split('\n').filter((l) => l.startsWith('fail')).length;
  await wait(1500);
  const fails2 = slowLog(root).split('\n').filter((l) => l.startsWith('fail')).length;
  assert.ok(fails2 - fails <= 2, `${fails2 - fails} failed writes in 1.5 s without a change (a spin)`);
  assert.equal(run.child.exitCode, null, `the daemon died: ${run.err.slice(-600)}`);
  assert.equal((await run.api('/v1/ping')).status, 200);
  assert.equal((await run.api('/v1/alerts')).body.mode, 'always');
  assert.equal((alertsOnDisk(root) || {}).mode, 'fallback', 'a failed write changed the file');
  const said = run.out.split('\n').filter((l) => /alerts: could not persist/.test(l));
  assert.equal(said.length, 1, said.join('\n'));
  fs.rmSync(path.join(root, 'slow.fail'));
  setState(root, 'idle');
  await until(() => (alertsOnDisk(root) || {}).mode === 'always' && prevOnDisk(root) === 'idle', 15_000, 'the next change writing the kept state');
  assert.doesNotMatch(run.err, /Unhandled|TypeError|ReferenceError/);
  await stopDaemon(run.child);
});

test('attack 2 (daemon, guard): 50 changes through POST /v1/alerts on a slow disk: the file ends with the newest', async () => {
  const root = makeRoot();
  setState(root, 'idle');
  const run = await startDaemon(root);
  fs.writeFileSync(path.join(root, 'slow.gate'), '150');
  let last = '';
  const t0 = Date.now();
  for (let i = 0; i < 50; i++) {
    last = i % 2 ? 'always' : 'fallback';
    const r = await run.api('/v1/alerts', { method: 'POST', body: JSON.stringify({ mode: last }) });
    assert.equal(r.status, 200);
  }
  const took = Date.now() - t0;
  await until(() => (alertsOnDisk(root) || {}).mode === last, 20_000, `mode ${last} on disk`);
  fs.rmSync(path.join(root, 'slow.gate'));
  await wait(1200);
  assert.equal(alertsOnDisk(root).mode, last, 'an older state landed after the newest');
  assert.equal((await run.api('/v1/alerts')).body.mode, last);
  test.diagnostic?.(`50 changes in ${took} ms`);
  await stopDaemon(run.child);
});

test('attack 3 (daemon, guard): SIGTERM right after an alert went out flushes its dedupe; the restarted daemon does not send it again', async () => {
  const root = makeRoot();
  setState(root, 'idle');
  let run = await startDaemon(root);
  setState(root, 'running');
  await until(() => prevOnDisk(root) === 'running', 20_000, 'the baseline on disk');
  fs.writeFileSync(path.join(root, 'slow.gate'), '600');
  setState(root, 'attention');
  await until(() => relayed(root) === 1, 20_000, 'the alert relayed');
  run.child.kill('SIGTERM');
  const r = await Promise.race([exited(run.child), wait(15_000).then(() => null)]);
  assert.ok(r, 'still running 15 s after SIGTERM');
  assert.equal(r.code, 0, `exit ${JSON.stringify(r)}: ${run.err.slice(-600)}`);
  fs.rmSync(path.join(root, 'slow.gate'));
  const st = alertsOnDisk(root);
  assert.equal(st.prev.sessions[SESS], 'attention', 'the baseline was lost at SIGTERM');
  assert.equal(typeof st.sent[`session:${SESS}`], 'number', 'the dedupe was lost at SIGTERM');
  const before = st.prevAt || 0;
  run = await startDaemon(root);
  // The same attention, still waiting: the first tick after the restart must find
  // it already said. (Resolving it resets the dedupe and says "resolved", by design.)
  setState(root, 'attention');
  await until(() => ((alertsOnDisk(root) || {}).prevAt || 0) > before, 20_000, 'a tick after the restart');
  await wait(500);
  assert.equal(relayed(root), 1, 'the alert was sent again after the restart');
  assert.equal(prevOnDisk(root), 'attention');
  await stopDaemon(run.child);
});

test('attack 3 (daemon, guard): a crash in the middle of a write leaves the previous file whole; the next start reads it', async () => {
  const root = makeRoot();
  setState(root, 'idle');
  let run = await startDaemon(root);
  setState(root, 'running');
  await until(() => prevOnDisk(root) === 'running', 20_000, 'the baseline on disk');
  await wait(300);
  const before = fs.readFileSync(path.join(root, 'data', 'alerts.json'), 'utf8');
  fs.writeFileSync(path.join(root, 'slow.half'), '');
  setState(root, 'idle');
  const tmp = path.join(root, 'data', 'alerts.json.tmp');
  await until(() => fs.existsSync(tmp) && fs.statSync(tmp).size > 0, 20_000, 'the half-written tmp');
  run.child.kill('SIGKILL');
  await exited(run.child);
  fs.rmSync(path.join(root, 'slow.half'));
  assert.equal(fs.readFileSync(path.join(root, 'data', 'alerts.json'), 'utf8'), before, 'the file changed under a crashed write');
  JSON.parse(before);
  run = await startDaemon(root);
  assert.equal((await run.api('/v1/alerts')).status, 200);
  setState(root, 'attention');
  await until(() => prevOnDisk(root) === 'attention', 20_000, 'a write after the crash');
  await stopDaemon(run.child);
});
