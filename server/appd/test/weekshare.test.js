'use strict';
// The share of a plan's week each conversation used (lib/weekshare): who a rise of
// the account's figure is laid on, and when nothing is said at all.

const { test } = require('node:test');
const assert = require('node:assert');
const W = require('../lib/weekshare');

const MIN = 60_000;
const HOUR = 60 * MIN;
const DAY = 24 * HOUR;
const T0 = Date.now() - 3 * DAY;                 // Date.now() decides what is old when it is saved
const ENDS = T0 + 5 * DAY;
const iso = (ms) => new Date(ms).toISOString();

/** A server with a clock: work is noted as it is done, a reading that finds a rise has the ledger read at once. */
function world({ kept = null, keepsLogin = (v) => v === 'old', at = T0 } = {}) {
  const w = {
    now: at, s: W.create(kept, { keepsLogin }), who: 'a', ends: { a: ENDS, b: ENDS }, plan: 'max',
    pass(ms) { w.now += ms; return w; },
    work(sid, usd, { ts = w.now, version = 'new' } = {}) { w.s.took(sid, [{ ts, usd, version }]); return w; },
    switchTo(who) { w.who = who; w.s.signedIn(who, w.now); return w; },
    says(percent, { of = w.who, ends = w.ends[of], sweep = true } = {}) {
      if (of === w.who) w.s.signedIn(of, w.now);
      w.s.reading(of, { percent, resetsAt: ends === null ? null : iso(ends), plan: w.plan }, w.now);
      if (sweep && w.s.owed()) w.s.swept(w.now);
      return w;
    },
    /** From [p] on, [n] stretches of one percent each, of [usd] dollars by [sid]; the rise to [p] is the first that is seen. */
    learn(p, n = 4, sid = 'warmup', usd = 10) {
      if (p) w.says(p - 1).pass(MIN);
      w.says(p);
      for (let i = 1; i <= n; i++) w.pass(10 * MIN).work(sid, usd).pass(MIN).says(p + i);
      return w;
    },
    of: (sid) => w.s.of(sid, w.now),
    percent: (sid) => w.s.of(sid, w.now).percent,
  };
  return w;
}
const near = (got, want, by = 0.02, what = '') => assert.ok(got !== null && Math.abs(got - want) <= by, `${what} ${got} is not about ${want}`);

test('a rise is shared by what the tokens cost, of those who worked since the last one', () => {
  const w = world().learn(20);
  w.pass(MIN).work('one', 6).work('two', 2).pass(MIN).work('two', 2).pass(MIN).says(25);
  near(w.percent('one'), 0.6);
  near(w.percent('two'), 0.4);
  w.pass(MIN).work('one', 10).pass(MIN).says(26);
  near(w.percent('one'), 1.6);
  near(w.percent('two'), 0.4, 0.02, 'who did nothing gets nothing');
  assert.strictEqual(w.of('one').accounts, 1);
});

test('counting begins in the middle of a week: not known at first, then since when', () => {
  const w = world().says(37);
  assert.deepStrictEqual(w.of('one'), { percent: null, accounts: 0, since: null });
  w.pass(5 * MIN).work('one', 9).pass(MIN).says(38);
  const began = Math.floor(w.now / 1000);
  assert.strictEqual(w.percent('one'), 0, 'how much of the first rise lay before nobody knows, so it is nobody\'s');
  for (const p of [39, 40]) {
    w.pass(10 * MIN).work('one', 10).pass(MIN).says(p);
    assert.strictEqual(w.percent('one'), null, 'a percent has no price yet');
  }
  w.pass(10 * MIN).work('one', 10).pass(MIN).says(41);
  near(w.percent('one'), 3, 0.02, 'the first three are laid out together');
  assert.strictEqual(w.of('one').since, began);
  assert.strictEqual(w.percent('never worked'), 0);
  assert.strictEqual(w.of('never worked').since, began);
});

test('seen from its first percent on, the whole week is counted', () => {
  const w = world().says(0).learn(0);
  assert.deepStrictEqual(w.of('warmup'), { percent: 4, accounts: 1, since: null });
});

test('what nobody here did is nobody\'s', () => {
  const w = world().learn(20, 6);
  w.pass(HOUR).says(31);                                                         // another computer
  near(w.percent('warmup'), 6);
  w.pass(HOUR).work('small', 0.1).pass(MIN).says(39);                            // and once more, beside a small question here
  assert.ok(w.percent('small') < 0.03, `ten cents do not buy 8 percent: ${w.percent('small')}`);
  w.pass(HOUR).work('half', 20).pass(MIN).says(49);                              // $20 are 2 percent here
  assert.ok(w.percent('half') >= 2 && w.percent('half') <= 3.01, `${w.percent('half')}`);
});

test('others work on the account too: said to whoever has a part of it, when it is more than a little', () => {
  const w = world().learn(20, 10);
  w.pass(HOUR).says(31);
  assert.ok(!('elsewhere' in w.of('warmup')), 'one percent of eleven');
  w.pass(HOUR).says(35);
  assert.deepStrictEqual(w.of('warmup'), { percent: 10, accounts: 1, since: w.of('warmup').since, elsewhere: true });
  assert.ok(!('elsewhere' in w.of('idle')), 'who has no part of it is told nothing');
  const kept = W.create(JSON.parse(JSON.stringify(w.s)), {});
  kept.swept(w.now);
  assert.strictEqual(kept.of('warmup', w.now).elsewhere, true);
  w.ends.a += 7 * DAY;
  w.now = ENDS + MIN;
  w.says(0);
  for (let p = 1; p <= 8; p++) w.pass(10 * MIN).work('warmup', 10).pass(MIN).says(p);
  assert.ok(!('elsewhere' in w.of('warmup')), 'of the week that is over');
});

test('nobody here worked when it was first counted: that is elsewhere, before a percent has a price', () => {
  const w = world().says(0);
  for (let p = 1; p <= 6; p++) w.pass(HOUR).says(p);
  for (let p = 7; p <= 9; p++) w.pass(HOUR).work('one', 10).pass(MIN).says(p);
  assert.deepStrictEqual(w.of('one'), { percent: 3, accounts: 1, since: null, elsewhere: true });
  const v = world().learn(20);
  v.pass(MIN).work('new', null).work('warmup', 1).pass(MIN).says(40);
  assert.ok(!('elsewhere' in v.of('warmup')), 'a model without a price may have done it');
});

test('readings an hour apart, with several percent between them', () => {
  const w = world().learn(20);
  w.pass(10 * MIN).work('one', 30).pass(20 * MIN).work('two', 10).pass(30 * MIN).says(28);
  near(w.percent('one'), 3);
  near(w.percent('two'), 1);
});

test('the ledger may be read late: each message counts where its own time falls', () => {
  const w = world().learn(20);
  const a = w.pass(5 * MIN).now;
  w.pass(MIN).says(25, { sweep: false });
  const b = w.pass(5 * MIN).now;
  w.pass(MIN).says(26, { sweep: false });
  const c = w.pass(5 * MIN).now;
  assert.ok(w.s.owed());
  w.work('late', 10, { ts: b }).work('early', 10, { ts: a }).work('last', 10, { ts: c });
  w.s.swept(w.now);
  assert.ok(!w.s.owed());
  near(w.percent('early'), 1);
  near(w.percent('late'), 1);
  assert.strictEqual(w.percent('last'), 0, 'since the last rise: not in it yet');
  w.work('early', 500, { ts: a });
  near(w.percent('early'), 1, 0.02, 'what is laid out stays laid out');
});

test('a pass that left a transcript out is waited for, an hour at most', () => {
  const w = world().learn(20);
  w.pass(5 * MIN).work('one', 10).pass(MIN).says(25, { sweep: false });
  w.s.swept(w.now, { whole: false });
  assert.strictEqual(w.percent('one'), 0);
  w.pass(61 * MIN);
  w.s.swept(w.now, { whole: false });
  near(w.percent('one'), 1);
});

test('a figure that falls: once is a slip, twice every part falls with it, far down it begins anew', () => {
  const w = world().learn(20, 10);                                               // 30 of 100, ten of them told
  w.pass(MIN).says(3);
  assert.ok(w.percent('warmup') <= 3 * (10 / 30) + 0.01, 'never more than the account says, not for a minute');
  w.pass(MIN).says(30);
  near(w.percent('warmup'), 10, 0.02, 'a slip cost nothing');
  w.pass(MIN).says(24).pass(MIN).says(24);
  near(w.percent('warmup'), 8, 0.02, 'put right');
  w.pass(MIN).says(2);
  w.pass(MIN).work('after', 20).pass(MIN).says(2);
  assert.strictEqual(w.percent('warmup'), 0, 'the week was given back');
  near(w.percent('after'), 2);
});

test('a week ends while a session works: the new one begins with what came after the end', () => {
  const w = world({ at: ENDS - 2 * HOUR }).learn(80, 5);
  near(w.percent('warmup'), 5);
  w.now = ENDS - 10 * MIN;
  w.work('one', 10);                                                             // the old week's, which never said it
  w.now = ENDS + 10 * MIN;
  assert.strictEqual(w.percent('warmup'), null, 'its week is over, and of the new one nobody has said anything');
  w.work('one', 10);
  w.pass(MIN).says(1, { ends: ENDS + 7 * DAY });
  w.ends.a = ENDS + 7 * DAY;
  assert.deepStrictEqual(w.of('one'), { percent: 1, accounts: 1, since: null });
  w.pass(10 * MIN).work('one', 10).pass(MIN).says(2);
  near(w.percent('one'), 2);
});

test('the old week is still named after its end, and the new one a minute before it by the clock here', () => {
  const w = world({ at: ENDS - 2 * HOUR }).learn(80, 5);
  w.now = ENDS + MIN;
  w.says(85);                                                                    // Claude is a minute behind
  w.pass(MIN).says(0, { ends: ENDS + 7 * DAY });
  assert.strictEqual(w.percent('warmup'), 0);
  const v = world({ at: ENDS - 2 * HOUR }).learn(80, 5);
  v.now = ENDS - 5 * MIN;                                                        // the clock here is slow
  v.says(1, { ends: ENDS + 7 * DAY });
  assert.strictEqual(v.percent('warmup'), 0);
});

test('an account nobody asked for days: its new week is laid on who worked in it, or on nobody', () => {
  const w = world({ at: ENDS - 6 * HOUR }).learn(80, 5).switchTo('b');
  w.says(0);
  w.now = ENDS + 2 * DAY;
  w.switchTo('a').ends.a = ENDS + 7 * DAY;
  w.pass(MIN).work('one', 10).pass(MIN).says(12);
  assert.ok(w.percent('one') <= 1.51, `eleven of the twelve were used elsewhere: ${w.percent('one')}`);
});

test('two accounts: the parts are of one week each, and add up', () => {
  const w = world().learn(20).switchTo('b').learn(5);
  w.switchTo('a').pass(MIN).work('one', 20).pass(MIN).says(26);
  w.pass(MIN).work('one', 5).switchTo('b').pass(MIN).work('one', 10).pass(MIN).says(10);
  near(w.percent('one'), 3);
  assert.strictEqual(w.of('one').accounts, 2);
  w.pass(MIN).switchTo('a').pass(MIN).says(27);
  assert.ok(w.percent('one') > 3.4 && w.percent('one') < 4, 'what it did before the switch is the first account\'s');
  // Signed out for good, an account is asked no more, and its week ends some day.
  w.now = ENDS + HOUR;
  assert.strictEqual(w.percent('one'), null, 'both weeks are over');
  w.ends.a = ENDS + 7 * DAY;
  w.switchTo('a').says(0);
  assert.deepStrictEqual(w.of('one'), { percent: 0, accounts: 0, since: null });
});

test('a session with no work here: nothing of the week, but not before the account it would work on is counted', () => {
  const w = world().learn(20);
  const { since } = w.of('idle');
  assert.deepStrictEqual(w.of('idle'), { percent: 0, accounts: 0, since });
  assert.ok(since > T0 / 1000);
  w.pass(MIN).switchTo('b').says(40);
  assert.strictEqual(w.percent('idle'), null, 'what it did on that one before today nobody knows');
  w.pass(MIN).says(41);
  assert.deepStrictEqual(w.of('idle'), { percent: 0, accounts: 0, since: Math.floor(w.now / 1000) });
});

test('a figure with decimals is a whole one: a rise of a hundredth is no news', () => {
  const w = world().learn(20);
  w.pass(MIN).work('one', 5).pass(MIN);
  w.s.reading('a', { percent: 24.4, resetsAt: iso(ENDS), plan: 'max' }, w.now);
  assert.ok(!w.s.owed());
  w.pass(MIN).work('one', 5).pass(MIN).says(25.01);
  near(w.percent('one'), 1);
});

test('one of its accounts is not known yet: then the sum is not either', () => {
  const w = world().learn(20);
  w.pass(MIN).work('one', 10).pass(MIN).says(25);
  near(w.percent('one'), 1);
  w.switchTo('b').says(40).pass(MIN).work('one', 1);
  assert.strictEqual(w.percent('one'), null);
  near(w.percent('warmup'), 4);
  w.says(41).learn(41);
  assert.strictEqual(w.percent('one'), 1, 'and what it did before the first rise is before `since`');
  assert.ok(w.of('one').since * 1000 > T0);
});

test('an account that is asked although nobody is signed in with it lays nothing on who works on the other', () => {
  const w = world().learn(20).switchTo('b').learn(5).switchTo('a');
  w.pass(MIN).work('one', 10).pass(MIN).says(12, { of: 'b' });
  assert.strictEqual(w.percent('one'), 0);
});

test('not known: a model without a price, for its session; the others of that stretch get what theirs explain', () => {
  const w = world().learn(20);
  w.pass(MIN).work('new', null).work('one', 5).pass(MIN).says(25);
  assert.deepStrictEqual(w.of('new'), { percent: null, accounts: 0, since: null });
  near(w.percent('one'), 0.5, 0.02, 'five of the ten dollars a percent costs');
  w.now += 8 * DAY;
  w.ends.a += 7 * DAY;
  assert.strictEqual(w.says(0).percent('new'), 0, 'a week later it is over');
});

test('not known: an old Claude Code after the login changed', () => {
  const w = world().learn(20);
  w.pass(MIN).work('stays', 10, { version: 'old' }).pass(MIN).says(25);
  near(w.percent('stays'), 1, 0.02, 'one login, so it is that');
  w.switchTo('b').learn(5).pass(MIN).work('stays', 10, { version: 'old' });
  assert.strictEqual(w.percent('stays'), null);
});

test('a restart loses nothing, and two of them neither', () => {
  const w = world().learn(20);
  w.pass(MIN).work('one', 5);
  const again = (s) => W.create(JSON.parse(JSON.stringify(s)), {});
  w.s = again(again(w.s));
  w.pass(MIN).says(25);
  near(w.percent('one'), 0.5 * 1.5, 0.3);
  near(w.percent('warmup'), 4);
});

test('a login that changed while nobody was looking: what was done meanwhile is not known', () => {
  const w = world({ at: Date.now() - HOUR }).learn(20);
  w.s = W.create(JSON.parse(JSON.stringify(w.s)), {});                            // stopped now
  w.now = Date.now() + 2 * HOUR;
  w.switchTo('b');
  w.work('between', 10, { ts: w.now - HOUR });
  assert.strictEqual(w.percent('between'), null);
  const v = world({ at: Date.now() - HOUR }).learn(20);
  v.s = W.create(JSON.parse(JSON.stringify(v.s)), {});
  v.now = Date.now() + 2 * HOUR;
  v.switchTo('a').work('between', 10, { ts: v.now - HOUR }).says(25);
  near(v.percent('between'), 1, 0.02, 'the same login before and after');
});

test('another ledger than the one it was saved with: the open stretch is nobody\'s, the rest stands', () => {
  const w = world().learn(20);
  w.pass(MIN).work('one', 5);
  w.s.swept(w.now, { ledger: 7 });
  const kept = JSON.parse(JSON.stringify(w.s));
  const same = world({ kept, at: w.now });
  same.s.meets(7);
  same.pass(MIN).says(25);
  assert.ok(same.percent('one') > 0.4);
  // Stopped between a message read and the ledger's save: the ledger will read it again.
  const torn = world({ kept, at: w.now });
  torn.s.meets(7);
  torn.work('one', 5);
  const t = world({ kept: JSON.parse(JSON.stringify(torn.s)), at: w.now });
  t.s.meets(7);
  t.work('one', 5).pass(MIN).says(25);
  assert.strictEqual(t.percent('one'), 0);
  for (const other of [8, 6, null]) {
    const x = world({ kept, at: w.now });
    x.s.meets(other);
    x.work('one', 5).pass(MIN).says(25);
    assert.strictEqual(x.percent('one'), 0, `${other}`);
    near(x.percent('warmup'), 4);
    x.pass(MIN).work('one', 10).pass(MIN).says(26);
    near(x.percent('one'), 1);
  }
});

test('the clock is set back an hour, and forward a day and back', () => {
  const w = world().learn(20);
  w.pass(-HOUR).says(24);
  w.pass(MIN).work('one', 10).pass(MIN).says(25);
  near(w.percent('one'), 1);
  w.pass(DAY).says(25).pass(-DAY).says(25).pass(MIN).work('one', 10).pass(MIN).says(26);
  near(w.percent('one'), 2);
  near(w.percent('warmup'), 4);
});

test('another plan has another size: a percent gets a new price', () => {
  const w = world().learn(20, 10);
  w.plan = 'pro';
  for (let p = 31; p < 35; p++) w.pass(MIN).work('one', 0.5).pass(MIN).says(p);
  near(w.percent('one'), 4, 0.02, 'by the old price it would be a quarter of one');
});

test('readings that say nothing', () => {
  const w = world().learn(20);
  const was = JSON.stringify({ ...w.s.toJSON(), at: 0 });
  for (const r of [{ percent: null, resetsAt: iso(ENDS) }, { percent: NaN, resetsAt: iso(ENDS) }, { percent: -1, resetsAt: iso(ENDS) },
    { percent: 50, resetsAt: null }, { percent: 50, resetsAt: 'soon' }, { percent: '50', resetsAt: iso(ENDS) }, {}]) w.s.reading('a', r, w.now);
  w.s.reading(null, { percent: 50, resetsAt: iso(ENDS) }, w.now);
  w.s.took('', [{ ts: w.now, usd: 1 }]);
  w.s.took('x', [{ ts: NaN, usd: 1 }, { ts: w.now, usd: NaN }, { ts: w.now, usd: -5 }]);
  assert.strictEqual(JSON.stringify({ ...w.s.toJSON(), at: 0 }), was);
});

test('a week nobody has begun has no end; its first use begins it', () => {
  const w = world().says(0, { ends: null });
  w.pass(HOUR).work('one', 10).pass(MIN).says(1);
  for (const p of [2, 3]) w.pass(HOUR).work('one', 10).pass(MIN).says(p);
  assert.deepStrictEqual(w.of('one'), { percent: 3, accounts: 1, since: null });
  w.pass(MIN).says(0, { ends: null }).pass(MIN).says(0, { ends: null });
  assert.strictEqual(w.percent('one'), 0);
});

test('a token gets its name', () => {
  const w = world().learn(20);
  w.s.renamed('a', 'alex');
  w.who = 'alex';
  w.ends.alex = ENDS;
  w.pass(MIN).work('one', 10).pass(MIN).says(25);
  near(w.percent('one'), 1);
  near(w.percent('warmup'), 4);
});

test('a token gets a name that was counted before: at once, after two rises, in a new week, and never read', () => {
  const begun = (more = {}) => { const w = world(more).says(0).learn(0, 10); w.pass(MIN).work('one', 5).ends.tok = w.ends.a; return w.pass(MIN).switchTo('tok'); };
  const named = (w) => { w.s.renamed('tok', 'a'); w.who = 'a'; return w; };
  let w = named(begun().says(10).work('one', 5)).pass(MIN).says(11);
  near(w.percent('one'), 1, 0.02, 'nothing rose under the token');
  near(w.percent('warmup'), 10);
  w = named(begun().says(11).pass(MIN).work('one', 10)).pass(MIN).says(12);
  near(w.percent('one'), 0.5 * 1.5 + 1, 0.3, 'it had risen when the token was read first');
  w = begun().says(10);
  for (const p of [11, 12, 13]) w.pass(10 * MIN).work('one', 10).pass(MIN).says(p);
  named(w).pass(10 * MIN).work('one', 10).pass(MIN).says(14);
  near(w.percent('one'), 3, 0.02, 'of three rises under the token the first is nobody\'s');
  assert.deepStrictEqual(w.of('warmup'), { ...w.of('warmup'), accounts: 1, since: null });
  assert.strictEqual(w.s.toJSON().live.length, 1, 'one login all the time');
  w = named(begun().work('one', 5)).pass(MIN).says(11);
  near(w.percent('one'), 1, 0.02, 'never read under the token');
  // The week ends under the token, before its first reading and between two.
  for (const before of [false, true]) {
    w = begun({ at: ENDS - 3 * HOUR });
    if (before) w.says(10);
    w.now = ENDS + MIN;
    w.ends.tok = w.ends.a = ENDS + 7 * DAY;
    w.says(0).pass(10 * MIN).work('one', 10).pass(MIN).says(1);
    named(w).pass(10 * MIN).work('one', 10).pass(MIN).says(2);
    assert.strictEqual(w.percent('warmup'), 0, 'the old week is over');
    near(w.percent('one'), 2);
  }
  // Given back under the token.
  w = named(begun().says(1).pass(MIN).says(1).pass(MIN).work('one', 10).pass(MIN).says(2)).pass(MIN).says(2);
  assert.ok(w.percent('one') + w.percent('warmup') <= 2, JSON.stringify([w.of('one'), w.of('warmup')]));
  // Kept on the disk between.
  w = begun().says(10).work('one', 5);
  w.s = W.create(JSON.parse(JSON.stringify(w.s)), {});
  near(named(w).pass(MIN).says(11).percent('one'), 1);
});

test('an account that was signed in with and never read: nobody knows what its sessions used of it', () => {
  const w = world().learn(20).switchTo('b');
  w.pass(MIN).work('one', 10).work('warmup', 10);
  assert.strictEqual(w.percent('warmup'), null);
  assert.strictEqual(w.percent('one'), null);
  w.pass(MIN).says(0);
  near(w.percent('warmup'), 4, 0.02, 'read at last: it had used nothing');
});

test('Claude cannot be asked for an hour: who worked since is not known, who did not is; a reading later both are', () => {
  const w = world().learn(20);
  w.work('one', 10).pass(MIN).says(25);
  w.pass(20 * MIN).work('one', 10).pass(5 * MIN);
  near(w.percent('one'), 1, 0.02, 'half an hour is no time');
  assert.ok(!w.s.owed(w.now));
  w.pass(40 * MIN);
  assert.deepStrictEqual([w.percent('one'), w.percent('warmup')], [null, null], 'nobody has looked at who worked meanwhile');
  assert.ok(w.s.owed(w.now), 'so the ledger is to be read');
  w.s.swept(w.now);
  assert.strictEqual(w.percent('one'), null);
  near(w.percent('warmup'), 4);
  assert.ok(!w.s.owed(w.now));
  const again = W.create(JSON.parse(JSON.stringify(w.s)), {});
  assert.strictEqual(again.of('one', w.now).percent, null, 'after a restart too');
  w.pass(MIN).says(26);
  near(w.percent('one'), 2);
  // Signed in with another meanwhile, it cannot have been used.
  w.pass(MIN).switchTo('b').says(0).pass(5 * HOUR).says(0);
  near(w.percent('one'), 2);
});

test('whatever stands in the file, it begins', () => {
  const good = JSON.parse(JSON.stringify(world().learn(20).s));
  const odd = [null, 1, 'x', [], {}, -1, NaN, '__proto__', [[]], [['a', null]], { v: 1 }, [null, 7]];
  for (const o of odd) W.create(o, {}).of('one');
  for (const key of Object.keys(good)) for (const o of odd) W.create({ ...good, [key]: o }, {}).of('warmup');
  const [, a] = good.accounts[0];
  for (const key of Object.keys(a)) {
    for (const o of odd) {
      const s = W.create({ ...good, accounts: [['a', { ...a, [key]: o }]] }, {});
      const got = s.of('warmup', T0 + DAY).percent;
      assert.ok(got === null || (got >= 0 && got <= 24), `${key}: ${o}: ${got}`);
      s.signedIn('a', T0 + DAY); s.reading('a', { percent: 30, resetsAt: iso(ENDS) }, T0 + DAY); s.swept(T0 + DAY);
      JSON.stringify(s);
    }
  }
  const s = W.create(null, {});
  s.signedIn('__proto__', T0); s.reading('constructor', { percent: 1, resetsAt: iso(ENDS) }, T0); s.took('__proto__', [{ ts: T0, usd: 1 }]);
  assert.strictEqual(s.of('constructor', T0).percent, null);
});

/** Numbers that are the same on every run. */
function dice(seed) { let x = seed; return () => { x = (x * 1103515245 + 12345) % 2147483648; return x / 2147483648; }; }

test('ten sessions at once on two accounts, another computer, slips, restarts: never more than the account says, and near the truth', () => {
  for (let seed = 1; seed <= 16; seed++) {
    const roll = dice(seed);
    const w = world({ at: T0 });
    const price = { a: 40, b: 15 };                // dollars a percent, which nobody tells it
    const used = { a: roll() < 0.5 ? 0 : 30 * roll(), b: 0 };
    const elsewhere = { a: 0, b: 0 };
    const truth = new Map();
    const sids = Array.from({ length: 10 }, (_, i) => `s${i}`);
    const away = seed % 2 ? 0 : 0.15;              // how often another computer works
    let shown = { ...used };
    w.says(Math.floor(used.a));
    let begun = { a: used.a === 0, b: false };
    for (let i = 0; i < 1500 && w.now < ENDS - HOUR; i++) {
      w.pass(MIN * (1 + Math.floor(roll() * 3)));
      if (roll() < 0.004) { w.switchTo(w.who === 'a' ? 'b' : 'a'); w.says(Math.floor(used[w.who])); }
      const who = w.who;
      for (const sid of sids) {
        if (roll() > 0.3) continue;
        const usd = roll() * (sid === 's0' ? 6 : 1.5);
        w.work(sid, usd);
        used[who] += usd / price[who];
        if (begun[who]) truth.set(sid, (truth.get(sid) || 0) + usd / price[who]);
      }
      if (roll() < away) { const p = roll() * 0.4; used[who] += p; elsewhere[who] += p; }
      if (roll() < 0.01) w.s = W.create(JSON.parse(JSON.stringify(w.s)), {});
      const slip = roll() < 0.01 ? -1 : 0;
      const said = Math.max(0, Math.floor(used[who]) + slip);
      const rose = said > shown[who];
      w.says(said, { sweep: roll() < 0.7 });
      if (rose) begun = { ...begun, [who]: true };
      shown = { ...shown, [who]: said };
      const sum = sids.reduce((n, sid) => n + (w.percent(sid) || 0), 0);
      assert.ok(sum <= Math.floor(used.a) + Math.floor(used.b) + 1e-6, `seed ${seed}: ${sum} of ${used.a} and ${used.b}`);
    }
    w.s.swept(w.now);
    const told = sids.reduce((n, sid) => n + (w.percent(sid) || 0), 0);
    const all = [...truth.values()].reduce((n, x) => n + x, 0);
    assert.ok(told > all * (away ? 0.8 : 0.9) - 3 && told < all * (away ? 1.35 : 1.02) + 1, `seed ${seed}: told ${told} of ${all}`);
    if (!away) for (const sid of sids) near(w.percent(sid), truth.get(sid), 1 + truth.get(sid) * 0.12, `seed ${seed} ${sid}`);
  }
});

test('it stays small: six accounts, a whole week, forty sessions an hour that are never the same', () => {
  const w = world().learn(0, 4);
  let n = 0;
  for (const who of ['a', 'b', 'c', 'd', 'e', 'f']) {
    w.ends[who] = T0 + 7 * DAY;
    w.switchTo(who);
    for (let p = 0; p < 95; p++) {
      for (let i = 0; i < 40; i++) w.work(`${String(n += 1).padStart(8, '0')}-aaaa-4bbb-8ccc-dddddddddddd`, 1);
      w.pass(10 * MIN).says(p + (who === 'a' ? 4 : 0));
    }
  }
  const bytes = JSON.stringify(w.s).length;
  assert.ok(bytes < 250_000, `${bytes} bytes`);
});
