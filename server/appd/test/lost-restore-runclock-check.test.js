'use strict';
// Hostile checks on the run clock (lib/session-registry runClock) that orders a
// row's last write against the last listing (lib/lost-restore aliveAtLoss).
// A "guard" passed against the fix as written; a "finding" failed against it.

const { test } = require('node:test');
const assert = require('node:assert');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const { Worker } = require('node:worker_threads');
const lib = require('../lib/lost-restore');
const sessreg = require('../lib/session-registry');

const REG = path.join(__dirname, '..', 'lib', 'session-registry.js');
const S = 1_765_000_000; // a whole second
const MS = S * 1000;
const EARLIER = '6f1d2c3b-0000-4000-8000-0000000000e1'; // a run before this process

/** A row's last write at wall clock [ms], with a monotonic stamp [mono] `{ at, run }` when given. */
const rowOf = (name, ms, mono) => ({ name, updatedAt: Math.floor(ms / 1000), updatedAtMs: ms,
  ...(mono ? { updatedAtMono: mono.at, updatedRun: mono.run } : {}) });
/** A listing of [names] asked at wall clock [ms] (second [sec]), with a monotonic stamp when given. */
const watchOf = (names, ms, mono, sec = Math.floor(ms / 1000)) => ({ names, listedAt: sec, listedAtMs: ms,
  ...(mono ? { listedAtMono: mono.at, listedRun: mono.run } : {}) });
/** A clock reading strictly later than [prev]. */
function after(prev) {
  for (;;) { const r = sessreg.runClock(); if (r.at > prev.at) return r; }
}

test('guard 1a: one run per process; at is a non-decreasing safe integer, microseconds of this process', () => {
  const a = sessreg.runClock();
  const b = sessreg.runClock();
  assert.equal(a.run, b.run);
  assert.match(a.run, /^[0-9a-f-]{36}$/);
  assert.ok(Number.isSafeInteger(a.at) && a.at >= 0 && b.at >= a.at, JSON.stringify([a, b]));
  assert.ok(Math.abs(b.at / 1e6 - process.uptime()) < 5, `${b.at} us against an uptime of ${process.uptime()} s`);
});

test('guard 1b: a second copy of the module, a worker thread and a new process each get a run of their own', async () => {
  const mine = sessreg.runClock().run;
  const key = require.resolve(REG);
  const first = require.cache[key];
  delete require.cache[key];
  const copy = require(REG).runClock();
  require.cache[key] = first;
  const viaWorker = await new Promise((resolve, reject) => {
    const w = new Worker(`require('node:worker_threads').parentPort.postMessage(require(${JSON.stringify(REG)}).runClock());`,
      { eval: true });
    w.once('message', (m) => { resolve(m); w.terminate(); });
    w.once('error', reject);
  });
  const viaProcess = execFileSync(process.execPath,
    ['-e', `process.stdout.write(require(${JSON.stringify(REG)}).runClock().run)`], { encoding: 'utf8', timeout: 30_000 });
  const runs = [mine, copy.run, viaWorker.run, viaProcess];
  assert.equal(new Set(runs).size, 4, `runs: ${runs.join(' ')}`);
  // A stamp from any of them never decides against this run's listing: whole seconds do (a later second: alive),
  // however small its clock reads.
  const watch = watchOf(['a'], MS + 500, { at: 9_000_000_000, run: mine });
  for (const other of [copy, viaWorker, { at: 0, run: viaProcess }]) {
    assert.equal(lib.aliveAtLoss(rowOf('r', MS + 1200, { at: other.at, run: other.run }), watch), true, JSON.stringify(other));
  }
});

test('guard 1c: the stamp survives a JSON round trip at a 30-year uptime, ordered to the microsecond', () => {
  const run = sessreg.runClock().run;
  const L = 30 * 365 * 86_400 * 1_000_000 + 123_457;
  assert.ok(Number.isSafeInteger(L));
  const watch = JSON.parse(JSON.stringify(watchOf(['a'], MS + 500, { at: L, run })));
  for (const [d, want] of [[-1, false], [0, true], [1, true]]) {
    const row = JSON.parse(JSON.stringify(rowOf('r', MS + 400, { at: L + d, run })));
    assert.equal(lib.aliveAtLoss(row, watch), want, `${d} us from the listing`);
  }
  // Past what a number holds exactly: not believed, so whole seconds decide (the listing's own second: alive).
  const big = { at: Number.MAX_SAFE_INTEGER + 2, run };
  assert.equal(lib.aliveAtLoss(rowOf('r', MS + 400, { at: 0, run }), watchOf(['a'], MS + 500, big)), true);
});

test('guard 2: an add during a pass, before or after the pass clock read, is never judged ended by that listing', () => {
  // The pass as appd orders it: asked (ms + mono), tmux answers, then one reading for the rows.
  const askedMs = Date.now();
  const askedMono = sessreg.runClock();
  const nowMs = Date.now();
  const nowMono = after(askedMono);
  const now = Math.floor(nowMs / 1000);
  // x's add lands while the pass awaits its probes: later than the pass's own reading.
  const addMs = Date.now();
  const addMono = after(nowMono);
  const current = {
    a: { name: 'a', createdAt: S, updatedAt: now - 5 },
    x: { name: 'x', createdAt: Math.floor(addMs / 1000), updatedAt: Math.floor(addMs / 1000), updatedAtMs: addMs,
      updatedAtMono: addMono.at, updatedRun: addMono.run },
  };
  // A: tmux was asked before x was made, so the listing has only a; the merge leaves x's add as it was.
  const watchA = watchOf(['a'], askedMs, askedMono, now);
  const mergedA = sessreg.mergeLive(current, [{ name: 'a', createdAt: S }], now, nowMs, nowMono);
  assert.equal(mergedA.x.updatedAtMono, addMono.at);
  assert.equal(lib.aliveAtLoss(mergedA.x, watchA), true, 'A: launched after the listing was asked');
  // B: x was made before tmux was asked (listed), its add landed after the pass's reading, and the merge
  // moved its stamp BACK to that reading: still alive by name in this listing.
  const watchB = watchOf(['a', 'x'], askedMs, askedMono, now);
  const mergedB = sessreg.mergeLive(current, [{ name: 'a', createdAt: S }, { name: 'x', createdAt: now }], now, nowMs, nowMono);
  assert.equal(mergedB.x.updatedAtMono, nowMono.at);
  assert.ok(mergedB.x.updatedAtMono < addMono.at);
  assert.equal(lib.aliveAtLoss(mergedB.x, watchB), true, 'B: named by the listing');
  // ...and the next listing (asked after this pass) decides it by what it names.
  const next = after(addMono);
  assert.equal(lib.aliveAtLoss(mergedB.x, watchOf(['a', 'x'], Date.now(), next)), true);
  assert.equal(lib.aliveAtLoss(mergedB.x, watchOf(['a'], Date.now(), next)), false, 'gone from a later listing: ended');
});

test('finding 3: a row THIS run wrote, against a watch an earlier run (or an older daemon) left, is dropped when the wall clock stepped back across the restart', () => {
  // The daemon restarted; the watch it seeded from disk is the earlier run's last listing (a only), asked at
  // second S. Before this run's first pass it relaunched x in that same server, after the host clock had been
  // stepped back 20 s (the step the run clock exists for); then that server is lost. Every write of this run is
  // later than every listing an earlier run took, so x was launched after the listing: alive. The fix decides
  // two runs by whole seconds, where the step reads as "last seen before the listing".
  const mine = sessreg.runClock();
  assert.notEqual(mine.run, EARLIER);
  const row = JSON.parse(JSON.stringify(rowOf('x', MS + 300 - 20_000 + 50, mine)));
  const got = {
    'earlier run stamps': lib.aliveAtLoss(row, JSON.parse(JSON.stringify(watchOf(['a'], MS + 300, { at: 86_400_000_000, run: EARLIER })))),
    'an older daemon (no stamps)': lib.aliveAtLoss(row, JSON.parse(JSON.stringify({ names: ['a'], listedAt: S }))),
  };
  assert.deepEqual(got, { 'earlier run stamps': true, 'an older daemon (no stamps)': true });
});
