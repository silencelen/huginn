'use strict';
// The part of a plan's week, attacked: what is said against what is true
// (week-simulator.js), and the moments at which a figure is said that is none.

const { test } = require('node:test');
const assert = require('node:assert');
const W = require('../lib/weekshare');
const { errorOf, MIN, HOUR, DAY } = require('./week-simulator');

const T0 = Date.now() - 3 * DAY;
const iso = (ms) => new Date(ms).toISOString();
/** One server with a clock, as in weekshare.test.js: [n] percent of ten dollars each are learned by `did`. */
function world(ends) {
  const w = {
    now: T0, s: W.create(null, {}), who: 'a',
    pass(ms) { w.now += ms; return w; },
    work(sid, usd) { w.s.took(sid, [{ ts: w.now, usd, version: '2.1.400' }]); return w; },
    signIn(who) { w.who = who; w.s.signedIn(who, w.now); return w; },
    says(percent, of = w.who) {
      if (of === w.who) w.s.signedIn(of, w.now);
      w.s.reading(of, { percent, resetsAt: iso(ends[of]), plan: 'max' }, w.now);
      if (w.s.owed()) w.s.swept(w.now);
      return w;
    },
    does(sid, n, from = 0) { for (let i = 1; i <= n; i++) w.pass(10 * MIN).work(sid, 10).pass(MIN).says(from + i); return w; },
    of: (sid) => w.s.of(sid, w.now),
  };
  return w;
}

test('all of an account\'s work done here, at API prices: within one point in 99 of 100, and never above the account', () => {
  for (const o of [{}, { sessions: 3, perHour: 15 }, { sessions: 40, accounts: 6, perHour: 140, gapsPerDay: 1 }]) {
    const e = errorOf(o, 3);
    const what = `${JSON.stringify(o)}: ${JSON.stringify(e)}`;
    assert.ok(e.n > 1000 && e.p95 <= 0.6 && e.p99 <= 1.2, what);
    assert.ok(e.lean <= 0.02 && e.lean > -0.2, what);
    assert.equal(e.over, 0, what);
  }
});

test('work on the same account elsewhere: how far above the truth it is said (a measurement; nothing in the answer tells of it)', () => {
  const always = errorOf({ other: 1, perHour: 12 }, 4);
  assert.ok(always.big.p50 > 0.8 && always.big.p50 < 1.2, `as much elsewhere, always: twice the truth: ${JSON.stringify(always)}`);
  const spells = errorOf({ otherBurst: 1, perHour: 15 }, 4);
  assert.ok(spells.big.p50 > 0.2 && spells.big.p50 < 0.6, `as much elsewhere, half of the time: a third too much: ${JSON.stringify(spells)}`);
});

test('a figure that nobody could ask for in five hours of work is not said as if it were of now', () => {
  const w = world({ a: T0 + 6 * DAY }).says(0).does('one', 10);
  for (let i = 0; i < 30; i++) w.pass(10 * MIN).work('one', 10);              // thirty percent more, and no reading
  const { percent } = w.of('one');
  assert.ok(percent === null || Math.abs(percent - 40) <= 3, `it used 40 percent, and is told ${percent}`);
});

test('the new week of an account that nobody could ask since: the part of another account is not all of it', () => {
  const w = world({ a: T0 + 4 * HOUR, b: T0 + 6 * DAY }).says(0).does('one', 5);
  w.signIn('b').says(0).does('one', 6);
  w.signIn('a').now = T0 + 4 * HOUR + MIN;                                    // the week of a is over
  for (let i = 0; i < 30; i++) w.pass(10 * MIN).work('one', 10);              // thirty percent of its next one
  w.signIn('b').says(6);
  const { percent } = w.of('one');
  assert.ok(percent === null || Math.abs(percent - 36) <= 3, `it used 36 percent of one week, and is told ${percent}`);
});

test('a login known by its token for a minute, which was counted under its name before: what it did stays known', () => {
  const w = world({ a: T0 + 6 * DAY, token: T0 + 6 * DAY }).says(0).does('one', 10);
  w.pass(MIN).signIn('token').says(10).work('one', 5).pass(MIN);              // the token is new, and nobody can say whose it is
  w.s.renamed('token', 'a');
  w.signIn('a').pass(MIN).work('one', 5).pass(MIN).says(11);
  const { percent } = w.of('one');
  assert.ok(percent !== null && Math.abs(percent - 11) <= 1, `it used 11 percent, and is told ${percent}`);
});

test('a copy of a conversation holds the same messages: the two are not more than the account, and the first loses no more than the stretch', () => {
  const w = world({ a: T0 + 6 * DAY }).says(0).does('one', 10);
  w.pass(MIN).work('one', 10).work('copy', 10).pass(MIN).says(11);
  assert.ok(w.of('one').percent + w.of('copy').percent <= 11);
  assert.ok(w.of('one').percent >= 10);
});
