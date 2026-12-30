'use strict';
// A watched device is not "offline for 46 minutes" when it is the server that
// was away for 45 of them (#91). lib/devices presenceChanges with the daemon's
// own time, and lib/downtime.js, which keeps that time.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const D = require('../lib/devices.js');
const downtime = require('../lib/downtime.js');

const MIN = 60_000;
const NOW = Date.UTC(2026, 11, 20, 16, 45);
const state = (lastSeen, name = 'RIG') => ({ devices: { d1: { name, scope: 'edit', watch: true, lastSeen } } });

test('after an outage of the server a device has the whole grace from the server\'s start', () => {
  const memo = new Map();
  const st = state(NOW - 46 * MIN);
  const own = { runMs: 50_000, upMs: 50_000, awayMs: 45 * MIN };
  assert.deepEqual(D.presenceChanges(st, NOW, memo, own), { down: [], up: [] }, 'fifty seconds after the start: nothing to say');
  // It checks in a minute after the start: never reported, nor its return.
  st.devices.d1.lastSeen = NOW + 10_000;
  assert.deepEqual(D.presenceChanges(st, NOW + 20_000, memo, { ...own, runMs: 70_000, upMs: 70_000 }), { down: [], up: [] });
});

test('a device that stays away is reported once, for the time since the start, and the message says the server was down', () => {
  const memo = new Map();
  const st = state(NOW - 46 * MIN);
  const at = NOW + 10 * MIN;
  const r = D.presenceChanges(st, at, memo, { runMs: 10 * MIN, upMs: 10 * MIN, awayMs: 45 * MIN });
  assert.equal(r.down.length, 1);
  assert.equal(r.down[0].quietMs, 10 * MIN);
  assert.equal(r.down[0].awayMs, 45 * MIN);
  const text = D.watchText('down', r.down[0].device, r.down[0].quietMs, r.down[0].awayMs);
  assert.match(text, /not checked in since the server came back 10 min ago/);
  assert.match(text, /the server itself was down for 45 min/);
  assert.match(text, /last seen 2026-12-20 15:59 UTC/);
  assert.ok(!text.includes('55 min') && !text.includes('56 min'), text);
  assert.ok(!text.includes('?'));
  assert.equal(D.presenceChanges(st, at + MIN, memo, { runMs: 11 * MIN, upMs: 11 * MIN, awayMs: 45 * MIN }).down.length, 0, 'said once');
  st.devices.d1.lastSeen = at + 5 * MIN;
  const back = D.presenceChanges(st, at + 5 * MIN, memo, { runMs: 15 * MIN, upMs: 15 * MIN, awayMs: 45 * MIN });
  assert.equal(back.up.length, 1);
  assert.equal(back.up[0].downMs, 15 * MIN, 'its outage counts from the server\'s start too');
});

test('an outage told before the server went is not called over by the server\'s own restart', () => {
  const memo = new Map();
  const st = state(NOW - 60 * MIN);
  assert.equal(D.presenceChanges(st, NOW - 50 * MIN, memo, { runMs: 1e9, upMs: 1e9, awayMs: null }).down.length, 1);
  // The daemon was down and is back for a minute; the memo came with it.
  const again = new Map(JSON.parse(JSON.stringify([...memo])));
  const r = D.presenceChanges(st, NOW, again, { runMs: MIN, upMs: MIN, awayMs: 40 * MIN });
  assert.deepEqual(r, { down: [], up: [] }, 'neither "back" nor a second "offline"');
  assert.equal(D.presenceChanges(st, NOW + 20 * MIN, again, { runMs: 21 * MIN, upMs: 21 * MIN, awayMs: 40 * MIN }).down.length, 0);
  st.devices.d1.lastSeen = NOW + 21 * MIN;
  assert.equal(D.presenceChanges(st, NOW + 21 * MIN, again, { runMs: 22 * MIN, upMs: 22 * MIN, awayMs: 40 * MIN }).up.length, 1, 'its real return is said');
});

test('a device that went while the server ran is reported as before, and a short restart is not worth a word', () => {
  const memo = new Map();
  const st = state(NOW - 11 * MIN);
  const r = D.presenceChanges(st, NOW, memo, { runMs: 600 * MIN, upMs: 600 * MIN, awayMs: 45 * MIN });
  assert.equal(r.down[0].quietMs, 11 * MIN);
  assert.equal(r.down[0].awayMs, null, 'heard since the start: the server\'s outage is no part of this silence');
  assert.equal(D.watchText('down', r.down[0].device, r.down[0].quietMs, r.down[0].awayMs),
    D.watchText('down', r.down[0].device, 11 * MIN));
  // Thirteen seconds of a deploy.
  const st2 = state(NOW - 10 * MIN - 13_000);
  const s = D.presenceChanges(st2, NOW, new Map(), { runMs: 10 * MIN, upMs: 10 * MIN, awayMs: 13_000 });
  assert.equal(s.down[0].awayMs, null);
  // Not known how long (the first start with this version): said without it.
  const u = D.presenceChanges(st2, NOW, new Map(), { runMs: 10 * MIN, upMs: 10 * MIN, awayMs: null });
  assert.equal(u.down[0].awayMs, null);
});

test('without the server\'s own time everything is as it was', () => {
  const st = state(NOW - 46 * MIN);
  const r = D.presenceChanges(st, NOW, new Map());
  assert.equal(r.down[0].quietMs, 46 * MIN);
});

test('a clock that jumps after the start makes no device offline', () => {
  let wall = Date.UTC(2026, 0, 1); let mono = 5_000;
  const step = (ms) => { wall += ms; mono += ms; };
  const c = downtime.upClock({ wall: () => wall, mono: () => mono });
  assert.equal(c.upMs(), 0, 'not listening yet');
  c.begin();
  step(20 * MIN);
  assert.equal(c.upMs(), 20 * MIN);
  const st = state(wall);          // heard just now, by the wrong clock
  step(30_000);
  wall += 300 * 24 * 60 * MIN;     // the network's time arrives
  const own = () => ({ runMs: c.runMs(), upMs: c.upMs(), awayMs: null });
  const memo = new Map();
  assert.deepEqual(D.presenceChanges(st, wall, memo, own()), { down: [], up: [] });
  assert.equal(c.runMs(), 20 * MIN + 30_000, 'how long it has run is not touched by the jump');
  step(10 * MIN);
  assert.equal(D.presenceChanges(st, wall, memo, own()).down.length, 1, 'a device that is really gone is still reported');
  // Backwards: a stamp from the future is no reason to be quiet about it for ever.
  const st2 = state(wall);
  wall -= 5 * 60 * MIN;
  const memo2 = new Map();
  assert.deepEqual(D.presenceChanges(st2, wall, memo2, own()), { down: [], up: [] });
  step(10 * MIN);
  assert.equal(D.presenceChanges(st2, wall, memo2, own()).down.length, 1);
});

test('how long the server was away: from its last life sign, and unknown rather than wrong', async (t) => {
  assert.equal(downtime.awayMs({ stoppedAt: NOW - 50 * MIN, now: NOW, runMs: 5 * MIN }), 45 * MIN);
  assert.equal(downtime.awayMs({ stoppedAt: null, now: NOW, runMs: 5 * MIN }), null);
  assert.equal(downtime.awayMs({ stoppedAt: NOW + MIN, now: NOW, runMs: 5 * MIN }), null, 'a clock behind the last run\'s');
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'downtime-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const file = path.join(dir, 'alive');
  const first = downtime.aliveMark(file);
  assert.equal(first.stoppedAt, null);
  await first.touch();
  const old = new Date(NOW);
  fs.utimesSync(file, old, old);
  const second = downtime.aliveMark(file);
  assert.equal(second.stoppedAt, NOW);
  await Promise.all([second.touch(), second.touch()]);
  assert.ok(fs.statSync(file).mtimeMs > NOW);
  assert.equal(second.stoppedAt, NOW, 'read once, at the start');
  // A folder that cannot be written: said once, never thrown.
  const lines = [];
  const bad = downtime.aliveMark(path.join(dir, 'none', 'alive'), { log: (l) => lines.push(l) });
  await bad.touch(); await bad.touch();
  assert.equal(lines.length, 1);
});
