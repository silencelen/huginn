'use strict';
// lib/looplag: when the daemon's event loop is held past a threshold, ONE line
// says for how long and which jobs and routes were in flight; normal running
// says nothing, the timer never holds shutdown, and the check costs nothing.
//
// The timing tests run on a fake clock (check() called by hand); one test holds
// a real loop for real, and one child process proves the timer is unref()'d.
// No daemon is started.

const { test } = require('node:test');
const assert = require('node:assert');
const { spawnSync } = require('node:child_process');
const path = require('node:path');

const { createLoopLag } = require('../lib/looplag');

/** A logger on a hand-driven clock: `at(ms)` moves the clock, then checks. */
function fakeLag(opts = {}) {
  let mono = 0;
  let wall = 1_700_000_000_000;
  const lines = [];
  const lag = createLoopLag({
    thresholdMs: 1000, intervalMs: 100, log: (s) => lines.push(s),
    now: () => mono, wallNow: () => wall, ...opts,
  });
  const advance = (ms) => { mono += ms; wall += ms; };
  return { lag, lines, advance, tick: (ms) => { advance(ms); return lag.check(); } };
}

test('normal running logs nothing: ticks on time, late by less than the threshold', () => {
  const f = fakeLag();
  f.lag.check();                                          // the first check only sets the baseline
  for (let i = 0; i < 500; i++) f.tick(100 + (i % 7) * 30);  // up to 280 ms late, never 1 s
  f.tick(1099);                                           // held 999 ms: just under the threshold
  assert.deepEqual(f.lines, []);
});

test('one held stretch over the threshold is ONE line with the held time, then quiet again', () => {
  const f = fakeLag();
  f.lag.check();
  f.tick(100);
  const r = f.tick(2600);                                 // the loop was held ~2.5 s
  assert.ok(r && r.heldMs === 2500, `held ${r && r.heldMs}`);
  for (let i = 0; i < 50; i++) f.tick(100);
  assert.equal(f.lines.length, 1, f.lines.join('\n'));
  assert.match(f.lines[0], /^loop: held 2500 ms/);
  f.tick(1600);                                           // a second, separate stretch
  assert.equal(f.lines.length, 2);
  assert.match(f.lines[1], /^loop: held 1500 ms/);
});

test('the line names the jobs in flight during the stretch, and only those', () => {
  const f = fakeLag();
  f.lag.check();
  const doneBefore = f.lag.begin('restart sweep');
  f.advance(10); doneBefore();                            // ended before the stretch: not named
  f.tick(100);
  const live = f.lag.begin('rounds');                     // still running when the check sees the stretch
  const held = f.lag.begin('GET /v1/sessions');           // ran across the stretch, ended at its end
  f.advance(3000); held();
  f.tick(100);
  assert.equal(f.lines.length, 1);
  assert.match(f.lines[0], /rounds/);
  assert.match(f.lines[0], /GET \/v1\/sessions/);
  assert.doesNotMatch(f.lines[0], /restart sweep/);
  live();
  // A done() called twice is harmless and names nothing later.
  live();
  f.tick(1500);
  assert.equal(f.lines.length, 2);
  assert.doesNotMatch(f.lines[1], /rounds|sessions/);
});

test('run() marks an async job for its whole span and passes its result and errors through', async () => {
  const f = fakeLag();
  assert.equal(await f.lag.run('usage sweep', async () => 42), 42);
  await assert.rejects(f.lag.run('usage sweep', async () => { throw new Error('boom'); }), /boom/);
  assert.equal(f.lag.inFlight().length, 0);
});

test('a long list of jobs is capped, so one held stretch is still one short line', () => {
  const f = fakeLag();
  f.lag.check();
  for (let i = 0; i < 300; i++) f.lag.begin(`GET /v1/r${i}`);
  f.tick(5000);
  assert.equal(f.lines.length, 1);
  assert.ok(f.lines[0].length < 600, `line is ${f.lines[0].length} chars`);
  assert.match(f.lines[0], /and \d+ more/);
});

test('jobs that end while the timer is off are not kept (no growth without a tick)', () => {
  const f = fakeLag();
  for (let i = 0; i < 20_000; i++) f.lag.begin('GET /v1/sessions')();
  assert.ok(f.lag.endedCount() <= 256, `kept ${f.lag.endedCount()}`);
});

test('the check costs nothing measurable: 20,000 checks well under 100 ms', () => {
  const f = fakeLag();
  for (let i = 0; i < 20; i++) f.lag.begin(`job ${i}`);
  const t0 = process.hrtime.bigint();
  for (let i = 0; i < 20_000; i++) f.tick(100);
  const ms = Number(process.hrtime.bigint() - t0) / 1e6;
  // 20,000 checks = 33 minutes of 100 ms ticks; under 100 ms is < 0.01 % of one core.
  assert.ok(ms < 100, `20,000 checks took ${ms.toFixed(1)} ms`);
  assert.deepEqual(f.lines, []);
});

test('on a real loop: a 1.5 s synchronous hold is logged once, and the timer is unref()d', async () => {
  const lines = [];
  const lag = createLoopLag({ thresholdMs: 1000, intervalMs: 100, log: (s) => lines.push(s) });
  lag.start();
  try {
    assert.equal(lag.timer().hasRef(), false, 'the lag timer must not hold the process open');
    await new Promise((r) => setTimeout(r, 250));
    const end = Date.now() + 1500;
    while (Date.now() < end) { /* hold the loop */ }
    await new Promise((r) => setTimeout(r, 400));
    assert.equal(lines.length, 1, lines.join('\n'));
    const held = Number(/held (\d+) ms/.exec(lines[0])[1]);
    assert.ok(held >= 1300 && held < 3000, `held ${held}`);
  } finally { lag.stop(); }
});

test('a process that only runs the lag timer exits on its own (shutdown is never held)', () => {
  const lib = path.join(__dirname, '..', 'lib', 'looplag.js');
  const code = `const { createLoopLag } = require(${JSON.stringify(lib)});
    const lag = createLoopLag({ log: () => {} }); lag.start(); setTimeout(() => {}, 300);`;
  const r = spawnSync(process.execPath, ['-e', code], { timeout: 10_000, encoding: 'utf8' });
  assert.equal(r.error, undefined, String(r.error));
  assert.equal(r.status, 0, r.stderr);
});

test('stop() ends the timer and start() twice keeps one timer', () => {
  const f = fakeLag();
  f.lag.start();
  const t = f.lag.timer();
  f.lag.start();
  assert.equal(f.lag.timer(), t);
  f.lag.stop();
  assert.equal(f.lag.timer(), null);
});
