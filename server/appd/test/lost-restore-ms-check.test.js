'use strict';
// Hostile checks on the millisecond loss decision (lib/lost-restore aliveAtLoss).
//
// The one rule: a session that was ALIVE when its tmux server was lost is never
// judged ended. Bringing back one that had ended is the lesser mistake. Every
// case here sets the millisecond rule beside the whole-second rule it replaced
// (copied below as it was): the new rule may be stricter only where the old one
// brought back a session that had ended.
//
// A FINDING test fails against the change it checks; a GUARD passes.

const { test } = require('node:test');
const assert = require('node:assert');
const lib = require('../lib/lost-restore');
const sessreg = require('../lib/session-registry');

const S = 1_765_000_000; // a whole second
const MS = S * 1000;

/** The rule before the milliseconds: the name in the last listing, or updatedAt >= listedAt. */
function wholeSecondRule(row, watch) {
  if (!watch || !Array.isArray(watch.names)) return true;
  if (watch.names.includes(row && row.name)) return true;
  const at = Number(watch.listedAt);
  return Number.isFinite(at) && Number(row && row.updatedAt) >= at;
}

/**
 * One listing pass as reconcileSessionRegistryPass runs it: the millisecond read
 * BEFORE tmux is asked, the listing taking [tookMs], `nowMs` read after it; the
 * live rows stamped by mergeLive with that reading; the watch as watchServerLoss
 * keeps it ({ names, listedAt: now, listedAtMs: askedMs }).
 */
function pass(reg, names, askedMs, tookMs = 5) {
  const nowMs = askedMs + tookMs;
  const now = Math.floor(nowMs / 1000);
  const live = names.map((name) => ({ name, createdAt: S - 600, claudeSessionId: null, cwd: null, serverPid: '4242', serverStart: String(S - 900) }));
  return { reg: sessreg.mergeLive(reg, live, now, nowMs), watch: { names: [...names], listedAt: now, listedAtMs: askedMs } };
}

/** A launch as registryAdd stamps it, at wall-clock [ms]: one reading, both stamps. */
function launch(reg, name, ms) {
  const prev = reg[name] || { name, createdAt: Math.floor(ms / 1000), claudeSessionId: null, cwd: null };
  return { ...reg, [name]: { ...prev, updatedAt: Math.floor(ms / 1000), updatedAtMs: ms } };
}

// ---- 2. clocks ----------------------------------------------------------------
// Date.now() is the wall clock, and NTP steps it: systemd-timesyncd steps any
// offset over 0.4 s, chrony by its makestep rule, a resumed VM by whatever it
// missed. A session launched AFTER the last listing in real time can then carry
// a stamp from BEFORE it. A step after the launch changes no stamp: only a step
// between the listing and the launch matters for a launch.

/** The last listing (a only) asked at [askedMs]; l launched [gapMs] later in real time, the clock stepped [stepMs] between. */
function stepCase(askedMs, gapMs, stepMs) {
  const { reg, watch } = pass({}, ['a'], askedMs);
  const row = launch(reg, 'l', askedMs + gapMs + stepMs).l;
  return { row, watch, ms: lib.aliveAtLoss(row, watch), whole: wholeSecondRule(row, watch) };
}

test('FINDING clocks: launched after the last listing, the clock stepped back under a second inside the listing\'s second: alive', () => {
  // The last case is an inserted leap second: the kernel repeats second S, a 1000 ms step back.
  for (const [asked, gap, step] of [[MS + 900, 50, -450], [MS + 700, 100, -500], [MS + 990, 1, -400], [MS + 500, 700, -1000]]) {
    const c = stepCase(asked, gap, step);
    assert.equal(c.whole, true, 'the whole-second rule kept it (the tie)');
    assert.equal(c.ms, true, `a live session dropped: listing asked ${asked - MS} ms into S, launch ${gap} ms later`
      + ` stamped ${c.row.updatedAtMs - MS} ms into S after a ${step} ms step`);
  }
});

test('GUARD clocks: forward steps, and steps back across a second, decide no worse than the whole-second rule', (t) => {
  const cases = [
    ['forward 0.5 s', MS + 500, 100, 500],
    ['forward 3 s', MS + 500, 100, 3000],
    ['back 0.5 s across the second boundary', MS + 200, 100, -500],
    ['back 2 s', MS + 500, 100, -2000],
    ['back 30 s', MS + 500, 100, -30000],
    ['no step, 1 ms after the ask', MS + 500, 1, 0],
    ['no step, the ask\'s own millisecond', MS + 500, 0, 0],
  ];
  for (const [what, asked, gap, step] of cases) {
    const c = stepCase(asked, gap, step);
    t.diagnostic(`${what}: ms rule ${c.ms ? 'alive' : 'DROPS'}, whole-second rule ${c.whole ? 'alive' : 'DROPS'}`);
    assert.ok(c.ms || !c.whole, `${what}: the ms rule drops a launch the whole-second rule kept`);
  }
});

// ---- 1. a live row judged ended through the new fields --------------------------

test('GUARD rename: renamed after the last listing (the watch has the old name): alive on the stamps of the pass that listed it', () => {
  // registryRename moves the row whole ({ ...row, name }): neither stamp moves.
  const { reg, watch } = pass({}, ['x'], MS + 400);
  const y = { ...reg.x, name: 'y' };
  assert.ok(y.updatedAtMs >= watch.listedAtMs, `stamped no earlier than the ask: ${y.updatedAtMs} vs ${watch.listedAtMs}`);
  assert.equal(lib.aliveAtLoss(y, watch), true, 'the ms rule');
  assert.equal(wholeSecondRule(y, watch), true, 'the whole-second rule');
});

test('GUARD believable: a millisecond that is not the same write as its second, or a junk one, leaves the whole-second rule', () => {
  const watch = { names: ['a'], listedAt: S, listedAtMs: MS + 400 };
  const rows = [
    { name: 'r', updatedAt: S, updatedAtMs: MS - 5000 },   // an older daemon moved updatedAt only
    { name: 'r', updatedAt: S, updatedAtMs: MS + 1100 },   // a later second
    { name: 'r', updatedAt: S, updatedAtMs: (MS + 100) / 1000 },
    { name: 'r', updatedAt: S, updatedAtMs: String(MS + 100) },
    { name: 'r', updatedAt: S, updatedAtMs: -1 },
    { name: 'r', updatedAt: S - 1, updatedAtMs: MS + 100 },
  ];
  for (const row of rows) assert.equal(lib.aliveAtLoss(row, watch), wholeSecondRule(row, watch), JSON.stringify(row));
  // A listing millisecond in a later second than its own listedAt is not believed either.
  const late = { names: ['a'], listedAt: S, listedAtMs: MS + 1400 };
  assert.equal(lib.aliveAtLoss({ name: 'r', updatedAt: S, updatedAtMs: MS + 100 }, late), true, 'tie alive, as the whole-second rule');
});

// ---- 3. mixed files ------------------------------------------------------------

test('GUARD mixed files: 3.29.0 and 3.29.1 stamps in any mix decide as the whole-second rule, or safer', () => {
  const oldWatch = { names: ['a'], listedAt: S };                      // 3.29.0 watch, or a 3.29.0 incident put back
  const newWatch = { names: ['a'], listedAt: S, listedAtMs: MS + 400 }; // 3.29.1 watch
  const newRows = [MS - 1000, MS + 100, MS + 400, MS + 700, MS + 1000].map((ms) => ({ name: 'r', updatedAt: Math.floor(ms / 1000), updatedAtMs: ms }));
  const oldRows = [S - 1, S, S + 1].map((sec) => ({ name: 'r', updatedAt: sec }));
  for (const row of newRows) assert.equal(lib.aliveAtLoss(row, oldWatch), wholeSecondRule(row, oldWatch), `3.29.0 watch, ${JSON.stringify(row)}`);
  for (const row of oldRows) assert.equal(lib.aliveAtLoss(row, newWatch), wholeSecondRule(row, newWatch), `3.29.1 watch, ${JSON.stringify(row)}`);
  // Downgrade then upgrade: 3.29.0's registryAdd moved updatedAt with Object.assign and left
  // 3.29.1's millisecond behind; a restart lies between them, so it is an earlier second.
  const stale = { name: 'r', updatedAt: S, updatedAtMs: MS - 7300 };
  assert.equal(lib.aliveAtLoss(stale, newWatch), true, 'the stale millisecond is ignored: the tie alive');
  // 3.29.0's mergeLive rebuilt the row without it.
  assert.equal(lib.aliveAtLoss({ name: 'r', updatedAt: S }, newWatch), true);
});

// ---- 4. the persisted watch ------------------------------------------------------

test('GUARD persisted watch: the last CHANGE\'s listing (earlier, same names) never counts fewer rows alive than the last listing', () => {
  // The file keeps the listing of the last change; later listings had the same names.
  const fileWatches = [
    { names: ['a'], listedAt: S - 40, listedAtMs: MS - 39_600 },
    { names: ['a'], listedAt: S, listedAtMs: MS + 100 },
    { names: ['a'], listedAt: S - 40 },                                   // written by 3.29.0
  ];
  const lastListings = [
    { names: ['a'], listedAt: S, listedAtMs: MS + 400 },
    { names: ['a'], listedAt: S + 1, listedAtMs: MS + 1003 },
  ];
  const rows = [];
  for (const ms of [MS - 40_000, MS - 1000, MS + 50, MS + 100, MS + 399, MS + 400, MS + 401, MS + 999, MS + 1002, MS + 1500]) {
    rows.push({ name: 'r', updatedAt: Math.floor(ms / 1000), updatedAtMs: ms });
    rows.push({ name: 'r', updatedAt: Math.floor(ms / 1000) });
  }
  for (const last of lastListings) {
    for (const file of fileWatches) {
      if (file.listedAt > last.listedAt) continue;
      for (const row of rows) {
        if (lib.aliveAtLoss(row, last)) {
          assert.equal(lib.aliveAtLoss(row, file), true, `alive by the last listing ${JSON.stringify(last)}, ended by the file's ${JSON.stringify(file)}: ${JSON.stringify(row)}`);
        }
      }
    }
  }
});
