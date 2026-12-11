'use strict';
// Train L, saves: the frequent synchronous saves leave the main thread. The
// session registry (written by the reconcile tick) and a session's notes
// (autosaved by clients as they are typed) are written off the loop by
// lib/statefile saveSoon: one write per file at a time, a newer text replacing a
// queued older one, readers here seeing the newest text from memory, a write not
// returned in its bound set aside and said once, tmp + rename kept.
//
// Unit attacks on saveSoon first (a fake fs.promises), then one daemon with THIS
// FILE preloaded (NODE_OPTIONS --require; with SAVES_ROOT set, only the hooks at
// the bottom run, on the main thread): while the gate file holds a number, a
// write or rename of the registry's or a notes file's `.tmp` waits that many ms
// (sync: Atomics.wait, the loop held; async: a timer, the loop free) and is
// logged (`sync|async <op> <file>`, then `done <op> <file>`) before it waits.
// The log is the record: a save made on the loop shows as `sync`.
if (process.env.SAVES_ROOT) {
  if (require('node:worker_threads').isMainThread) slowSaves();
  return;
}

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const crypto = require('node:crypto');
const { spawn, execFileSync } = require('node:child_process');
require('./no-owner-contact');
require('./tmux-cleanup');
const { stopDaemon } = require('./stop-daemon');
const { freePortInBlock, ownDaemon } = require('./daemon-port');
const statefile = require('../lib/statefile');

let PORT = 19860 + (process.pid % 20); // the block's pick; startDaemon() moves to a free port of it (./daemon-port)
const TMUX_SOCK = `huginn-test-saves-${process.pid}`;
const SID = `0f4e0c30-0000-4000-8077-${String(process.pid).padStart(12, '0')}`;
const wait = (ms) => new Promise((ok) => { setTimeout(ok, ms); });
const run = { child: null, tmp: null, token: '', out: '', log: '', gate: '', data: '' };
const tmux = (args) => execFileSync('tmux', ['-L', TMUX_SOCK, ...args], { stdio: 'ignore' });

async function until(what, fn, ms, every = 100) {
  const end = Date.now() + ms;
  for (;;) {
    if (await fn()) return;
    if (Date.now() > end) throw new Error(`gave up waiting for ${what}`);
    await wait(every);
  }
}

// ---- saveSoon, against a fake fs.promises -----------------------------------

/** A fake fs.promises: `disk` holds what landed; a write waits while `held` is true. */
function fakeDisk({ fail = 0 } = {}) {
  const d = { disk: new Map(), writes: [], out: 0, maxOut: 0, held: false, fails: fail, waiting: [] };
  const gateOpen = () => (d.held ? new Promise((ok) => { d.waiting.push(ok); }) : null);
  d.release = () => { d.held = false; for (const ok of d.waiting.splice(0)) ok(); };
  d.fsp = {
    async writeFile(p, text) {
      d.out++; d.maxOut = Math.max(d.maxOut, d.out);
      try {
        d.writes.push({ p, text: String(text) });
        await gateOpen();
        if (d.fails > 0) { d.fails--; throw Object.assign(new Error('EIO: injected'), { code: 'EIO' }); }
        d.disk.set(p, String(text));
      } finally { d.out--; }
    },
    async rename(from, to) { d.disk.set(to, d.disk.get(from)); d.disk.delete(from); },
    async mkdir() { },
  };
  return d;
}

test('saveSoon: one write per file at a time, a newer text replaces a queued older one, readers see the newest at once', async () => {
  const d = fakeDisk();
  const f = path.join(os.tmpdir(), `saves-unit-a-${process.pid}.json`);
  d.held = true;
  statefile.saveSoon(f, 'a', { fsp: d.fsp });
  await until('the first write to be out', () => d.out === 1, 5000, 5);
  statefile.saveSoon(f, 'b', { fsp: d.fsp });
  statefile.saveSoon(f, 'c', { fsp: d.fsp });
  assert.strictEqual(statefile.pending(f).text, 'c', 'a reader here sees the newest text before any write returned');
  const landed = statefile.landed(f, 5000);
  d.release();
  assert.strictEqual(await landed, true);
  assert.strictEqual(d.disk.get(f), 'c', 'the newest text is the file');
  assert.deepStrictEqual(d.writes.map((w) => w.text), ['a', 'c'], 'b was replaced while a was out');
  assert.strictEqual(d.maxOut, 1, 'never two writes of one file at once');
  assert.strictEqual(statefile.pending(f), null, 'once current, readers go to the file');
  assert.ok(d.writes.every((w) => w.p === `${f}.tmp`), 'every write goes to the .tmp and is renamed over the file');
});

test('saveSoon: a write not returned in its bound is set aside, said once, and the newest text follows it', async () => {
  const d = fakeDisk();
  const logs = [];
  const f = path.join(os.tmpdir(), `saves-unit-b-${process.pid}.json`);
  const o = { fsp: d.fsp, boundMs: 300, log: (...a) => logs.push(a.join(' ')), label: 'unit' };
  d.held = true;
  statefile.saveSoon(f, 'x', o);
  const t0 = Date.now();
  assert.strictEqual(await statefile.landed(f, 10_000), false, 'a waiter is told no at the bound');
  assert.ok(Date.now() - t0 < 5000, 'told at the bound, not at the waiter\'s own ceiling');
  statefile.saveSoon(f, 'y', o);
  statefile.saveSoon(f, 'z', o);
  await wait(500);
  assert.strictEqual(d.writes.length, 1, 'no second write beside the one set aside');
  assert.strictEqual(logs.filter((l) => l.includes('has not returned')).length, 1, `said once: ${logs.join(' | ')}`);
  assert.strictEqual(statefile.pending(f).text, 'z');
  const landed = statefile.landed(f, 5000);
  d.release();
  assert.strictEqual(await landed, true, 'never silently lost: the newest text is written once the stuck write returns');
  assert.strictEqual(d.disk.get(f), 'z');
  assert.deepStrictEqual(d.writes.map((w) => w.text), ['x', 'z']);
  assert.ok(logs.some((l) => l.includes('saved again')), logs.join(' | '));
});

test('saveSoon: a failed write is said once and tried again with the newest text', async () => {
  const d = fakeDisk({ fail: 2 });
  const logs = [];
  const f = path.join(os.tmpdir(), `saves-unit-c-${process.pid}.json`);
  const o = { fsp: d.fsp, log: (...a) => logs.push(a.join(' ')), label: 'unit' };
  statefile.saveSoon(f, 'one', o);
  await until('the first write to fail', () => d.fails === 1, 5000, 20);
  statefile.saveSoon(f, 'two', o);
  await until('the newest text to land after the back-off', () => d.disk.get(f) === 'two', 15_000, 50);
  assert.strictEqual(logs.filter((l) => l.includes('could not save')).length, 1, logs.join(' | '));
  assert.strictEqual(statefile.pending(f), null);
});

test('saveSoon: at most SAVE_SLOTS writes are out across all files', async () => {
  const d = fakeDisk();
  d.held = true;
  const files = Array.from({ length: statefile.SAVE_SLOTS + 3 }, (_, i) => path.join(os.tmpdir(), `saves-unit-d${i}-${process.pid}.json`));
  for (const f of files) statefile.saveSoon(f, f, { fsp: d.fsp });
  await wait(100);
  assert.strictEqual(d.out, statefile.SAVE_SLOTS, 'the rest wait their turn');
  const all = Promise.all(files.map((f) => statefile.landed(f, 5000)));
  d.release();
  await until('every file to land', () => files.every((f) => d.disk.get(f) === f), 5000, 20);
  assert.ok((await all).every(Boolean));
  assert.ok(d.maxOut <= statefile.SAVE_SLOTS);
});

// ---- one daemon, slowed saves -------------------------------------------------

function api(p, { method = 'GET', body = null, ms = 30_000 } = {}) {
  return new Promise((ok) => {
    const t0 = Date.now();
    const req = http.request({
      host: '127.0.0.1', port: PORT, path: p, method, agent: false,
      headers: { Authorization: `Bearer ${run.token}`, 'Content-Type': 'application/json' },
    }, (res) => {
      let b = '';
      res.setEncoding('utf8');
      res.on('data', (c) => { b += c; });
      res.on('end', () => { let parsed = null; try { parsed = JSON.parse(b); } catch { /* not json */ } ok({ status: res.statusCode, body: parsed, ms: Date.now() - t0 }); });
    });
    req.setTimeout(ms, () => req.destroy(new Error('no answer')));
    req.on('error', (e) => ok({ status: 0, error: e.message, ms: Date.now() - t0 }));
    req.end(body === null ? undefined : JSON.stringify(body));
  });
}
const notes = (text) => api('/v1/sessions/alpha/meta', { method: 'POST', body: text === null ? {} : { notes: text } });
const logLines = (from = 0) => fs.readFileSync(run.log, 'utf8').split('\n').slice(from).filter(Boolean);
const mark = () => logLines().length;
const REG = 'active-sessions.json.tmp';
const META = `session-meta/${SID}.json.tmp`;
const slow = (ms) => fs.writeFileSync(run.gate, String(ms));
const diskJson = (rel) => JSON.parse(fs.readFileSync(path.join(run.data, rel), 'utf8'));

async function startDaemon() {
  PORT = await freePortInBlock(19860, PORT);
  const from = run.out.length; // what this daemon prints, from its own spawn on
  const child = spawn(process.execPath, [path.join(__dirname, '..', 'huginn-appd.js')], {
    env: {
      ...process.env,
      HUGINN_APPD_PORT: String(PORT),
      HUGINN_APPD_BIND: '127.0.0.1',
      HUGINN_APPD_CLAUDE_DIR: path.join(run.tmp, 'claude'),
      HUGINN_USAGE_CCUSAGE: '0',
      HUGINN_APPD_DATA: run.data,
      HUGINN_APPD_TOKEN_FILE: path.join(run.tmp, 'token'),
      HUGINN_APPD_STATE_DIR: path.join(run.tmp, 'state'),
      HUGINN_APPD_WORKDIR: run.tmp,
      HUGINN_APPD_PROJECTS_DIR: path.join(run.tmp, 'projects-home'),
      HUGINN_APPD_TMUX_SOCKET: TMUX_SOCK,
      HUGINN_APPD_TELEGRAM_SCRIPT: path.join(run.tmp, 'relay.sh'),
      HUGINN_APPD_RECONCILE_MS: '1000',
      HUGINN_APPD_LOOP_LAG_MS: '400',
      NODE_OPTIONS: `--require ${__filename}`,
      SAVES_ROOT: run.data,
      SAVES_GATE: run.gate,
      SAVES_LOG: run.log,
    },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  run.child = child;
  child.stdout.on('data', (b) => { run.out += b; });
  child.stderr.on('data', (b) => { run.out += b; });
  await ownDaemon(child, () => run.out.slice(from), PORT, 120_000);
}

before(async () => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'saves-offloop-'));
  run.tmp = tmp;
  run.data = path.join(tmp, 'data');
  run.gate = path.join(tmp, 'slow.gate');
  run.log = path.join(tmp, 'saves.log');
  run.token = crypto.randomBytes(32).toString('hex');
  fs.writeFileSync(path.join(tmp, 'token'), run.token, { mode: 0o600 });
  for (const d of ['state', 'data', 'projects-home', 'claude/sessions', 'claude/projects/-w']) fs.mkdirSync(path.join(tmp, d), { recursive: true });
  fs.writeFileSync(path.join(tmp, 'relay.sh'), '#!/bin/sh\nexit 0\n', { mode: 0o755 });
  fs.writeFileSync(run.log, '');
  const transcript = path.join(tmp, 'claude', 'projects', '-w', `${SID}.jsonl`);
  fs.writeFileSync(transcript, `${JSON.stringify({ type: 'system', subtype: 'turn_duration', durationMs: 9 })}\n`);
  tmux(['new-session', '-d', '-s', 'alpha', '-c', tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  // Stamped after its session exists, as the hook does.
  fs.writeFileSync(path.join(tmp, 'state', 'alpha'), JSON.stringify({ state: 'idle', sessionId: SID, transcript, cwd: tmp, ts: Math.floor(Date.now() / 1000) }));
  await startDaemon();
  await until('the first registry save to land', () => {
    try { return !!diskJson('active-sessions.json').sessions.alpha; } catch { return false; }
  }, 120_000, 250);
});

after(async () => {
  try { fs.rmSync(run.gate, { force: true }); } catch { /* gone */ }
  await stopDaemon(run.child);
  try { tmux(['kill-server']); } catch { /* no server */ }
  if (run.tmp) fs.rmSync(run.tmp, { recursive: true, force: true, maxRetries: 20, retryDelay: 100 });
});

test('pings answer while slowed registry and notes saves run (the loop is not held)', async (t) => {
  // Per write and per rename: a save the loop waits on holds it 2 x this. The
  // first notes save also makes their folder, a second write: 3 x this stays
  // inside the 5 s the route waits for the disk.
  const HOLD = 1000;
  const from = mark();
  slow(HOLD);
  tmux(['new-session', '-d', '-s', 'gamma', '-c', run.tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  const posted = notes('n1');
  const pings = [];
  let answer = null;
  posted.then((r) => { answer = r; });
  await until('a registry save and a notes save to run and land', async () => {
    pings.push((await api('/v1/ping', { ms: 15_000 })).ms);
    const l = logLines(from);
    return answer && l.some((x) => x.endsWith(`rename ${REG}`) && x.startsWith('done')) && l.some((x) => x.startsWith('done') && x.endsWith(`rename ${META}`));
  }, 60_000);
  slow(0);
  const saves = logLines(from).filter((x) => !x.startsWith('done'));
  const worst = Math.max(...pings);
  t.diagnostic(`pings ${pings.length}, slowest ${worst} ms; notes answered ${answer.status} after ${answer.ms} ms; saves: ${saves.join(' | ')}`);
  assert.deepStrictEqual(saves.filter((x) => x.startsWith('sync')), [], 'no registry or notes save on the loop');
  assert.ok(worst < 1000, `a ping waited ${worst} ms behind a save`);
  assert.strictEqual(answer.status, 200, JSON.stringify(answer.body));
  assert.strictEqual(answer.body.meta.notes, 'n1');
  assert.ok(answer.ms >= HOLD, `answered as saved only once on disk (${answer.ms} ms)`);
  assert.strictEqual(diskJson(`session-meta/${SID}.json`).notes, 'n1');
  assert.ok(diskJson('active-sessions.json').sessions.gamma, 'the registry on disk has the new session');
});

test('the newest notes land, a newer save replacing a queued older one', async (t) => {
  slow(700);
  const from = mark();
  const first = notes('c1');
  await until('the first notes write to be out', () => logLines(from).some((x) => x === `async writeFile ${META}`), 30_000, 20);
  const rest = await Promise.all([notes('c2'), notes('c3'), notes('c4')]);
  const r1 = await first;
  const writes = logLines(from).filter((x) => x === `async writeFile ${META}`).length;
  slow(0);
  const now = await notes(null);
  t.diagnostic(`writes ${writes} for 4 saves; answers ${[r1, ...rest].map((r) => `${r.status}:${r.body && r.body.meta && r.body.meta.notes}`).join(' ')}; newest ${now.body.meta.notes}`);
  for (const r of [r1, ...rest]) assert.strictEqual(r.status, 200, JSON.stringify(r.body));
  assert.ok(['c2', 'c3', 'c4'].includes(now.body.meta.notes), now.body.meta.notes);
  assert.strictEqual(diskJson(`session-meta/${SID}.json`).notes, now.body.meta.notes, 'the file is the newest notes, whole');
  assert.ok(writes < 4, `${writes} writes: a newer save replaces a queued older one`);
});

test('a restart during queued saves loses nothing that was answered as saved', async (t) => {
  slow(600);
  const kept = await notes('kept');
  assert.strictEqual(kept.status, 200, JSON.stringify(kept.body));
  const from = mark();
  tmux(['new-session', '-d', '-s', 'delta', '-c', run.tmp, '-x', '80', '-y', '24', 'cat >/dev/null']);
  let inflight = null;
  notes('inflight').then((r) => { inflight = r; });
  await until('a registry save and a notes save to be out together', () => {
    const l = logLines(from);
    return l.includes(`async writeFile ${REG}`) && l.includes(`async writeFile ${META}`);
  }, 30_000, 20);
  await stopDaemon(run.child); // SIGTERM: the stop writes what is queued
  const said = run.out;
  slow(0);
  const reg = diskJson('active-sessions.json');
  const meta = diskJson(`session-meta/${SID}.json`);
  t.diagnostic(`inflight answered ${inflight ? inflight.status : 'never'}; on disk: notes ${meta.notes}, registry ${Object.keys(reg.sessions).join(',')}`);
  assert.ok(!/NOT SAVED/.test(said), said.slice(-2000));
  assert.ok(reg.sessions.delta, 'the registry save queued at the stop landed');
  if (inflight && inflight.status === 200) assert.strictEqual(meta.notes, 'inflight');
  else assert.ok(['kept', 'inflight'].includes(meta.notes), meta.notes);
  assert.strictEqual(meta.notes, 'inflight', 'the stop wrote the queued notes');
  await startDaemon();
  const back = await notes(null);
  assert.strictEqual(back.status, 200, JSON.stringify(back.body));
  assert.strictEqual(back.body.meta.notes, 'inflight', 'the restarted daemon reads back the newest notes');
});

// The daemon side of this file (see the top): installed only when SAVES_ROOT is set.
function slowSaves() {
  const fsx = require('node:fs');
  const px = require('node:path');
  const root = process.env.SAVES_ROOT;
  const watched = (p) => {
    const s = typeof p === 'string' ? p : Buffer.isBuffer(p) ? p.toString() : null;
    if (!s || !s.startsWith(root + px.sep)) return null;
    const rel = s.slice(root.length + 1);
    return /^(active-sessions\.json|session-meta\/[^/]+\.json)\.tmp$/.test(rel) ? rel : null;
  };
  const real = { writeFileSync: fsx.writeFileSync, renameSync: fsx.renameSync, appendFileSync: fsx.appendFileSync, readFileSync: fsx.readFileSync };
  const realP = { writeFile: fsx.promises.writeFile, rename: fsx.promises.rename };
  const armed = () => { try { return Number(real.readFileSync(process.env.SAVES_GATE, 'utf8').trim()) || 0; } catch { return 0; } };
  const note = (line) => { try { real.appendFileSync(process.env.SAVES_LOG, `${line}\n`); } catch { /* best effort */ } };
  const hold = new Int32Array(new SharedArrayBuffer(4));
  for (const op of ['writeFile', 'rename']) {
    fsx[`${op}Sync`] = function slowSync(p, ...a) {
      const rel = watched(p);
      if (!rel) return real[`${op}Sync`].call(this, p, ...a);
      note(`sync ${op} ${rel}`);
      const ms = armed();
      if (ms) Atomics.wait(hold, 0, 0, ms);
      const r = real[`${op}Sync`].call(this, p, ...a);
      note(`done ${op} ${rel}`);
      return r;
    };
    fsx.promises[op] = async function slowAsync(p, ...a) {
      const rel = watched(p);
      if (!rel) return realP[op].call(this, p, ...a);
      note(`async ${op} ${rel}`);
      const ms = armed();
      if (ms) await new Promise((ok) => { setTimeout(ok, ms); });
      const r = await realP[op].call(this, p, ...a);
      note(`done ${op} ${rel}`);
      return r;
    };
  }
}
