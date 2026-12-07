'use strict';
// A row that ENDED in the listing's own second is an end, not a loss.
//
// aliveAtLoss counted a row alive when its updatedAt (whole seconds) was at or
// after the lost server's last listing (listedAt, whole seconds). The `>=` keeps
// a launch right after the listing, but a row last seen by a listing EARLIER in
// that same second read as "launched after" the listing that no longer had it,
// and a session a person had ended came back after the server was lost. Both
// stamps now also carry milliseconds (updatedAtMs, listedAtMs) and the daemon's
// monotonic clock with the id of its run (updatedAtMono + updatedRun,
// listedAtMono + listedRun): stamps of one run decide (lost-restore-mono).
// Anything else keeps the whole-second rule, the tie alive, where a millisecond
// that is the same write as its seconds stamp may only keep a row alive.

const { test } = require('node:test');
const assert = require('node:assert');
const lib = require('../lib/lost-restore');
const sessreg = require('../lib/session-registry');

const S = 1_765_000_000; // a whole second
const MS = S * 1000;
/** The last listing: `a` only, asked 400 ms into second S. */
const WATCH = Object.freeze({ names: ['a'], listedAt: S, listedAtMs: MS + 400 });

test('RED: a row last seen by a listing earlier in the same second is ended, not alive', () => {
  // Restated with the stamps the daemon writes: its monotonic clock (µs since the run started) and the run's id.
  // Wall-clock milliseconds alone cannot tell this end from a launch after the listing whose stamp a clock step
  // moved back (lost-restore-ms-check.test.js), so on their own they no longer drop a row.
  const watch = { ...WATCH, listedAtMono: 400_000, listedRun: 'run-1' };
  const e = (ms) => ({ name: 'e', updatedAt: S, updatedAtMs: ms, updatedAtMono: (ms - MS) * 1000, updatedRun: 'run-1' });
  assert.equal(lib.aliveAtLoss(e(MS + 100), watch), false, '300 ms before the listing');
  assert.equal(lib.aliveAtLoss(e(MS), watch), false, 'the first millisecond of the second');
  assert.equal(lib.aliveAtLoss(e(MS + 399), watch), false, 'one millisecond before');
});

test('mirror: a row launched after the listing in the same second is alive, the same millisecond too', () => {
  assert.equal(lib.aliveAtLoss({ name: 'l', updatedAt: S, updatedAtMs: MS + 700 }, WATCH), true, 'launched 300 ms after');
  assert.equal(lib.aliveAtLoss({ name: 'l', updatedAt: S, updatedAtMs: MS + 401 }, WATCH), true, 'one millisecond after');
  assert.equal(lib.aliveAtLoss({ name: 'l', updatedAt: S, updatedAtMs: MS + 400 }, WATCH), true, 'the same millisecond: the safe side');
  assert.equal(lib.aliveAtLoss({ name: 'l', updatedAt: S + 1, updatedAtMs: MS + 1000 }, WATCH), true, 'the next second');
  assert.equal(lib.aliveAtLoss({ name: 'a', updatedAt: S - 9, updatedAtMs: MS - 9000 }, WATCH), true, 'in the listing: alive whatever its stamps');
});

test('stamps written before the milliseconds keep the whole-second rule, the tie alive', () => {
  // A 3.29.0 row (no updatedAtMs) against a new watch.
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S }, WATCH), true, 'old row, same second: alive');
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S - 1 }, WATCH), false, 'old row, a second before: ended');
  // A new row against a 3.29.0 watch (no listedAtMs).
  const old = { names: ['a'], listedAt: S };
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S, updatedAtMs: MS + 100 }, old), true, 'old watch, same second: alive');
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S - 1, updatedAtMs: MS - 1 }, old), false, 'old watch, a second before: ended');
  // No listing known: every row, as before.
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S, updatedAtMs: MS }, { names: null, listedAt: S, listedAtMs: MS + 1 }), true);
});

test('GUARD: a millisecond stamp that is not the same write as its seconds stamp is not believed', () => {
  // An older daemon moved updatedAt after the ms stamp (a downgrade and back): the seconds decide.
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S, updatedAtMs: (S - 3) * 1000 + 900 }, WATCH), true, 'stale ms, a live row');
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S - 1, updatedAtMs: MS + 900 }, WATCH), false, 'ms of another second: the seconds rule');
  for (const ms of ['x', String(MS + 100), null, -5, 0, NaN, Infinity, MS + 100.5, true, {}]) {
    assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S, updatedAtMs: ms }, WATCH), true, `row ms ${String(ms)}: the tie, alive`);
    assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S, updatedAtMs: MS + 100 }, { ...WATCH, listedAtMs: ms }), true,
      `watch ms ${String(ms)}: the tie, alive`);
  }
  // A listing's ms is read before the listing is asked, never after its seconds stamp: one that is, is not believed.
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S, updatedAtMs: MS + 999 }, { ...WATCH, listedAtMs: MS + 1000 }), true);
  // One read in an earlier second (the listing took a while) is believed: a write after it is alive.
  assert.equal(lib.aliveAtLoss({ name: 'x', updatedAt: S - 1, updatedAtMs: MS - 200 }, { ...WATCH, listedAtMs: MS - 300 }), true,
    'written while the listing was being taken: alive');
});

test('mergeLive stamps a live row with the listing\'s millisecond, the same write as its second; never carries an old one', () => {
  const reg = { e: { name: 'e', createdAt: S - 9, updatedAt: S - 5, updatedAtMs: (S - 5) * 1000 + 7 },
    gone: { name: 'gone', createdAt: S - 9, updatedAt: S - 5, updatedAtMs: (S - 5) * 1000 + 7 } };
  const live = [{ name: 'e', createdAt: S - 9 }];
  const next = sessreg.mergeLive(reg, live, S, MS + 250);
  assert.equal(next.e.updatedAt, S);
  assert.equal(next.e.updatedAtMs, MS + 250, 'stamped with the listing\'s millisecond');
  assert.deepStrictEqual(next.gone, reg.gone, 'a row not in the listing keeps its stamps as they were');
  const noMs = sessreg.mergeLive(reg, live, S);
  assert.equal(noMs.e.updatedAt, S);
  assert.ok(!('updatedAtMs' in noMs.e), 'no millisecond given: none recorded, the old one not carried');
  const off = sessreg.mergeLive(reg, live, S, MS + 1000);
  assert.ok(!('updatedAtMs' in off.e), 'a millisecond of another second: none recorded');
  const lost = sessreg.markLost(next, 'e', { pid: 4242, start: S - 99 }, S + 3);
  assert.equal(lost.e.updatedAt, S);
  assert.equal(lost.e.updatedAtMs, MS + 250, 'marking lost leaves the last sighting, both stamps');
});
