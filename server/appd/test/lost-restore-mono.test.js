'use strict';
// The loss decision orders a row's last write and the last listing by the
// daemon's MONOTONIC clock, within one run (lib/lost-restore aliveAtLoss).
//
// The wall clock steps (NTP, a leap second, a resumed VM). On wall-clock time
// alone "last seen before the listing, then ended" and "launched after the
// listing, the clock stepped back" look the same, and dropping the second is
// the worse mistake. Stamps of one run (updatedAtMono + updatedRun on the row,
// listedAtMono + listedRun on the watch) order them whatever the wall clock
// did; anything else is the whole-second rule, where a wall-clock millisecond
// may only keep a row alive.

const { test } = require('node:test');
const assert = require('node:assert');
const lib = require('../lib/lost-restore');
const sessreg = require('../lib/session-registry');

const S = 1_765_000_000; // a whole second
const MS = S * 1000;
const RUN = '6f1d2c3b-0000-4000-8000-000000000001';
const OTHER = '6f1d2c3b-0000-4000-8000-000000000002';

/** The last listing (a only), asked at wall clock [ms] (in second [sec]) and monotonic [mono] of [run]. */
const watchAt = (ms, mono, run = RUN, sec = Math.floor(ms / 1000)) =>
  ({ names: ['a'], listedAt: sec, listedAtMs: ms, listedAtMono: mono, listedRun: run });
/** A row's last write at wall clock [ms] and monotonic [mono] of [run], all one write. */
const rowAt = (ms, mono, run = RUN) =>
  ({ name: 'r', updatedAt: Math.floor(ms / 1000), updatedAtMs: ms, updatedAtMono: mono, updatedRun: run });

test('one run: a launch after the listing is alive whatever the wall clock stepped', () => {
  const watch = watchAt(MS + 900, 5_000_000);
  // Launched 50 ms after the listing was asked; the wall clock stepped back between them by:
  for (const step of [-450, -1000, -1500, -30_000]) {
    const row = rowAt(MS + 900 + 50 + step, 5_050_000);
    assert.equal(lib.aliveAtLoss(row, watch), true, `a ${step} ms step: ${JSON.stringify(row)}`);
  }
  assert.equal(lib.aliveAtLoss(rowAt(MS + 900, 5_000_000), watch), true, 'the same instant: the safe side');
});

test('one run: a row last seen before the listing is ended, even when a step put its wall stamp after it', () => {
  // Last seen 300 ms before the listing was asked; the wall clock stepped back between them by:
  for (const step of [0, -450, -2000]) {
    const watch = watchAt(MS + 400 + step, 5_300_000, RUN, Math.floor((MS + 400 + step + 5) / 1000));
    const row = rowAt(MS + 100, 5_000_000);
    assert.equal(lib.aliveAtLoss(row, watch), false, `a ${step} ms step: ${JSON.stringify(row)} vs ${JSON.stringify(watch)}`);
  }
});

test('two runs, or stamps without a run: whole seconds, and a wall-clock millisecond only keeps a row alive', () => {
  const other = watchAt(MS + 400, 5_000_000, OTHER);
  // Another run's monotonic stamps are never compared: the tie in the listing's second is alive.
  assert.equal(lib.aliveAtLoss(rowAt(MS + 100, 1_000), other), true, 'another run, same second, earlier wall ms: alive');
  assert.equal(lib.aliveAtLoss(rowAt(MS - 1000, 9_000_000), other), false, 'another run, a second before: ended, as whole seconds');
  const noRun = { names: ['a'], listedAt: S, listedAtMs: MS + 400, listedAtMono: 5_000_000 };
  assert.equal(lib.aliveAtLoss(rowAt(MS + 100, 1_000), noRun), true, 'a watch without a run: the tie alive');
  // A wall-clock millisecond after the listing's keeps a row of an earlier second alive (the listing took a while).
  const slow = { names: ['a'], listedAt: S, listedAtMs: MS - 300, listedAtMono: 5_000_000, listedRun: OTHER };
  assert.equal(lib.aliveAtLoss(rowAt(MS - 200, 1_000), slow), true, 'written after the listing was asked: alive');
  assert.equal(lib.aliveAtLoss(rowAt(MS - 400, 1_000), slow), false, 'written before it, a second before: ended');
});

test('a monotonic stamp is believed only as the same write as its seconds stamp, and only when it is one', () => {
  const watch = watchAt(MS + 400, 5_000_000);
  // An older daemon re-launched the row: it moved updatedAt and left this run's stamps behind.
  assert.equal(lib.aliveAtLoss({ ...rowAt(MS - 7300, 1_000), updatedAt: S }, watch), true, 'a pair left behind: the tie alive');
  assert.equal(lib.aliveAtLoss({ name: 'r', updatedAt: S, updatedAtMono: 1_000, updatedRun: RUN }, watch), true, 'no millisecond: the tie alive');
  for (const [mono, run] of [[-1, RUN], [1.5, RUN], ['1000', RUN], [NaN, RUN], [1_000, ''], [1_000, null], [1_000, 7], [1_000, 'x'.repeat(65)]]) {
    const what = `${String(mono)} / ${String(run).slice(0, 8)}`;
    assert.equal(lib.aliveAtLoss({ ...rowAt(MS + 100, 0), updatedAtMono: mono, updatedRun: run }, watch), true, `row ${what}: the tie alive`);
    assert.equal(lib.aliveAtLoss(rowAt(MS + 100, 1_000), { ...watch, listedAtMono: mono, listedRun: run }), true, `watch ${what}: the tie alive`);
  }
});

test('mergeLive stamps the run and its monotonic reading with the millisecond, never alone, never carried', () => {
  const old = { name: 'e', createdAt: S - 9, updatedAt: S - 5, updatedAtMs: (S - 5) * 1000 + 7, updatedAtMono: 77, updatedRun: OTHER };
  const reg = { e: old, gone: { ...old, name: 'gone' } };
  const live = [{ name: 'e', createdAt: S - 9 }];
  const mono = { run: RUN, at: 5_250_000 };
  const next = sessreg.mergeLive(reg, live, S, MS + 250, mono);
  assert.equal(next.e.updatedAtMs, MS + 250);
  assert.equal(next.e.updatedAtMono, 5_250_000, 'stamped with the listing\'s monotonic reading');
  assert.equal(next.e.updatedRun, RUN, 'and the run that took it');
  assert.deepStrictEqual(next.gone, reg.gone, 'a row not in the listing keeps its stamps as they were');
  for (const [what, n] of [['no millisecond', sessreg.mergeLive(reg, live, S, null, mono)],
    ['a millisecond of another second', sessreg.mergeLive(reg, live, S, MS + 1000, mono)],
    ['no monotonic reading', sessreg.mergeLive(reg, live, S, MS + 250)],
    ['a junk one', sessreg.mergeLive(reg, live, S, MS + 250, { run: '', at: -1 })]]) {
    assert.ok(!('updatedAtMono' in n.e) && !('updatedRun' in n.e), `${what}: none recorded, the old pair not carried`);
  }
  const lost = sessreg.markLost(next, 'e', { pid: 4242, start: S - 99 }, S + 3);
  assert.equal(lost.e.updatedAtMono, 5_250_000, 'marking lost leaves the last sighting, all its stamps');
  assert.equal(lost.e.updatedRun, RUN);
});
