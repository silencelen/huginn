'use strict';
// The mood rules are an ordered list, most urgent first. These pin the order
// (empty usage beats everything, a waiting prompt beats work), the pop-out and
// loneliness rules, and how likes and dislikes colour a calm moment.

const { test } = require('node:test');
const assert = require('node:assert');
const F = require('../lib/buddy/feed');
const { moodOf, POP_OUT_MINUTES } = require('../lib/buddy/mood');
const { clockFacts } = require('../lib/buddy/clock');
const { newPlayed } = require('../lib/buddy/state');

const NOW = Date.UTC(2026, 11, 21, 14, 0); // 14:00 UTC, offset 0 below
const MIN = 60_000;
const at = (minAgo) => NOW - minAgo * MIN;
const DAYTIME = clockFacts(NOW, { utcOffsetMinutes: 0 });
const NIGHT = clockFacts(Date.UTC(2026, 11, 21, 2, 0), { utcOffsetMinutes: 0, abed: true });
/** As late, and it is up with somebody. */
const LATE = clockFacts(Date.UTC(2026, 11, 21, 2, 0), { utcOffsetMinutes: 0 });
const GENOME = { likes: ['clear-skies', 'green-tests'], dislike: 'red-streaks' };
const NEUTRAL = { likes: ['mornings', 'feasts'], dislike: 'compactions' };

const snap = (events, now = NOW) => F.summarize(events, now);
const room = (percent) => ({ kind: 'usage.room', at: at(1), window: 'five_hour', percent });

test('an empty account sleeps, even with a prompt waiting', () => {
  const m = moodOf(snap([room(0), { kind: 'prompt.waiting', at: at(1), count: 1, oldestMinutes: 3 }]), NEUTRAL, DAYTIME);
  assert.strictEqual(m.pose, 'asleep');
  assert.strictEqual(m.mood, 'resting');
  assert.strictEqual(m.energy, 0);
});

test('night: asleep, unless a prompt waits or it was just poked', () => {
  const night = Date.UTC(2026, 11, 21, 2, 0);
  const s = (evs) => F.summarize(evs, night);
  assert.strictEqual(moodOf(s([]), NEUTRAL, NIGHT).pose, 'asleep');
  assert.strictEqual(moodOf(s([{ kind: 'prompt.waiting', at: night - MIN, count: 1, oldestMinutes: 0 }]), NEUTRAL, NIGHT).pose, 'waiting');
  const poked = moodOf(s([{ kind: 'buddy.poked', at: night - MIN, count: 1 }]), NEUTRAL, NIGHT);
  assert.strictEqual(poked.mood, 'sleepy');
});

test('at night it does not pop out or wander, however long a prompt waits', () => {
  const night = Date.UTC(2026, 11, 21, 2, 0);
  const evs = [{ kind: 'prompt.waiting', at: night - MIN, count: 1, oldestMinutes: 45 }, { kind: 'client.opened', at: night - MIN, client: 'desktop' }];
  const m = moodOf(F.summarize(evs, night), NEUTRAL, NIGHT);
  assert.deepStrictEqual([m.pose, m.popOut, m.wander], ['waiting', false, false]);
});

test('a stroll: by day, at work or not, but not while something weighs on it or a prompt waits', () => {
  const stroll = (evs, clock = DAYTIME, now = NOW) => { const m = moodOf(F.summarize(evs, now), NEUTRAL, clock); return [m.pose, m.stroll]; };
  assert.deepStrictEqual(stroll([room(60)]), ['idle', true]);
  assert.deepStrictEqual(stroll([room(60), { kind: 'tool.used', at: at(1), tool: 'edit', count: 2 }]), ['hammering', true]);
  assert.deepStrictEqual(stroll([room(60), { kind: 'prompt.waiting', at: at(1), count: 1, oldestMinutes: 1 }]), ['waiting', false]);
  assert.deepStrictEqual(stroll([room(5)]), ['tired', false]);
  assert.deepStrictEqual(stroll([room(0)]), ['asleep', false]);
  const night = Date.UTC(2026, 11, 21, 2, 0);
  assert.deepStrictEqual(stroll([], NIGHT, night), ['asleep', false]);
  // Poked awake at night it sits up, and stays where it is.
  assert.deepStrictEqual(stroll([{ kind: 'buddy.poked', at: night - MIN, count: 1 }], NIGHT, night), ['idle', false]);
});

test('with nothing else to do it does what it likes best, and reads to its egg when it has one', () => {
  const pose = (evs, o, clock = DAYTIME, now = NOW) => moodOf(F.summarize(evs, now), NEUTRAL, clock, o).pose;
  assert.deepStrictEqual([pose([room(60)], { pastime: 'painting' }), pose([room(60)], { pastime: null }), pose([room(60)], { pastime: 'painting', egg: true })], ['painting', 'idle', 'reading']);
  const night = Date.UTC(2026, 11, 21, 2, 0);
  assert.strictEqual(pose([{ kind: 'buddy.poked', at: night - MIN, count: 1 }], { pastime: 'painting' }, NIGHT, night), 'idle');
  assert.strictEqual(moodOf(snap([room(60)]), NEUTRAL, DAYTIME, { pastime: 'painting' }).stroll, true);
  // It stays where it likes it best for that, and not for what it only does because there is work.
  const settled = (events, o, clock = DAYTIME, now = NOW) => moodOf(snap(events, now), NEUTRAL, clock, o).settled;
  assert.deepStrictEqual([settled([room(60)], { pastime: 'painting' }), settled([room(60)], { egg: true }), settled([room(60)], {})], [true, true, false]);
  assert.strictEqual(settled([room(60), { kind: 'tool.used', at: at(1), tool: 'read', count: 2 }], { egg: true }), false);
  assert.strictEqual(settled([room(60)], { pastime: 'painting' }, LATE, night), false);
});

test('in one of its houses it has the pose for what it does there, and as it walks about it stays in no place', () => {
  const how = (o, ...events) => { const m = moodOf(snap([room(60), ...events]), NEUTRAL, DAYTIME, o); return [m.pose, m.settled, m.keen]; };
  assert.deepStrictEqual(['reads', 'paints', 'hums', 'looks', 'naps'].map((does) => how({ does })), [['reading', true, true], ['painting', true, true], ['humming', true, true], ['spyglass', true, true], ['napping', true, false]]);
  assert.deepStrictEqual([how({ does: 'walks' }), how({ does: 'look' }), how({ does: 'shelters' })], [['idle', false, true], ['idle', false, true], ['idle', true, true]]);
  // While it naps it does not feel like playing, but for the times it gets up for that; and what weighs more wakes it.
  assert.deepStrictEqual([how({ pastime: 'napping' }), how({ pastime: 'napping', keen: true })], [['napping', true, false], ['napping', true, true]]);
  assert.deepStrictEqual(how({ pastime: 'napping' }, { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 1 }).slice(0, 1), ['waiting']);
  assert.strictEqual(how({ pastime: 'napping' }, { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 1 })[2], true);
  // Nor does it get up for a walk, or because nobody has touched it for hours.
  const goes = (o) => { const m = moodOf(snap([room(60), { kind: 'client.opened', client: 'android', at: at(1) }]), NEUTRAL, DAYTIME, o); return [m.stroll, m.wander]; };
  assert.deepStrictEqual([goes({ pastime: 'painting' }), goes({ pastime: 'napping' }), goes({ pastime: 'napping', keen: true })], [[true, true], [false, false], [true, true]]);
});

test('what it does of its own goes before what the sessions do, and only what matters more before that', () => {
  const works = { kind: 'work.running', at: at(0), count: 1 };
  const how = (o, ...events) => { const m = moodOf(snap([room(60), works, ...events]), NEUTRAL, DAYTIME, o); return [m.pose, m.mood, m.settled]; };
  // On a trip, and at what it builds at home: with what it holds, or its hammer.
  for (const does of ['fish', 'surf', 'waits', 'digs', 'waters', 'stars']) assert.deepStrictEqual(how({ does }), ['idle', 'content', true], does);
  assert.deepStrictEqual([how({ does: 'builds' }), how({ does: 'builds', pastime: 'painting' })], [['hammering', 'content', true], ['hammering', 'content', true]]);
  // Its pastime has its share of the time, and its egg the same share. All the rest the work has.
  assert.deepStrictEqual([how({ pastime: 'painting' }), how({ pastime: 'painting', egg: true }), how({ egg: true }), how({})], [['painting', 'content', true], ['reading', 'content', true], ['hammering', 'busy', false], ['hammering', 'busy', false]]);
  const trouble = [
    ['waiting', { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 1 }], ['worried', { kind: 'tests.now', at: at(0), failing: 1, passing: 0, streak: 1 }], ['huddled', { kind: 'server.outage', at: at(0) }],
    ['tired', { kind: 'usage.room', at: at(0), window: 'five_hour', percent: 12 }], ['asleep', { kind: 'usage.room', at: at(0), window: 'five_hour', percent: 0 }], ['glad', { kind: 'tests.mended', at: at(1) }], ['stretching', { kind: 'usage.reset', at: at(1) }],
  ];
  for (const o of [{ does: 'fish' }, { does: 'builds' }, { pastime: 'painting' }]) for (const [pose, e] of trouble) assert.strictEqual(how(o, e)[0], pose, `${JSON.stringify(o)}: ${e.kind}`);
  // Up on its lookout in the night it does the same; and in its bed it does nothing.
  const [late, abed] = [LATE, NIGHT].map((clock) => (o) => moodOf(F.summarize([{ kind: 'work.running', at: Date.UTC(2026, 11, 21, 2, 0), count: 1 }], Date.UTC(2026, 11, 21, 2, 0)), NEUTRAL, clock, o).pose);
  assert.deepStrictEqual([late({ does: 'stars' }), late({ pastime: 'painting' }), late({}), abed({ does: 'stars' })], ['idle', 'hammering', 'hammering', 'asleep']);
});

test('when its person comes back it is glad of that first, and then goes on with what it was at', () => {
  const back = { kind: 'person.back', at: at(1), awayMinutes: 300 };
  const how = (o, ...events) => moodOf(snap([room(60), back, ...events]), NEUTRAL, DAYTIME, o).pose;
  const works = { kind: 'work.running', at: at(0), count: 1 };
  for (const o of [{ does: 'fish' }, { does: 'builds' }, { pastime: 'painting' }, {}]) assert.strictEqual(how({ ...o, greets: true }, works), 'glad', JSON.stringify(o));
  assert.deepStrictEqual([how({ does: 'fish' }, works), how({ does: 'builds' }, works), how({ pastime: 'painting' }, works), how({}, works)], ['idle', 'hammering', 'painting', 'hammering']);
  assert.strictEqual(how({}), 'glad', 'and with nothing else to do it stays so for a while');
});

test('for a while after a game it is happy, and then nobody has let it alone', () => {
  const played = (minutes) => ({ kind: 'buddy.played', at: at(minutes), ...newPlayed(), ball: 1 });
  const how = (...events) => { const m = moodOf(snap([room(60), ...events]), NEUTRAL, DAYTIME); return [m.pose, m.mood, m.stroll]; };
  assert.deepStrictEqual([how(played(1)), how(played(9)), how(played(11))], [['idle', 'delighted', true], ['idle', 'delighted', true], ['idle', 'content', true]]);
  assert.strictEqual(how(played(1), { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 1 })[1], 'waiting');
  const there = { kind: 'client.opened', at: at(1), client: 'desktop' };
  assert.deepStrictEqual([[there], [there, played(200)]].map((evs) => moodOf(snap([room(60), ...evs]), NEUTRAL, DAYTIME).wander), [true, false]);
});

test('up late with somebody it walks by the light of its lantern, and is there for them as by day', () => {
  const night = Date.UTC(2026, 11, 21, 2, 0);
  const is = (evs, o = {}, clock = LATE) => { const m = moodOf(F.summarize(evs, night), NEUTRAL, clock, o); return [m.pose, m.popOut, m.stroll].join(' '); };
  const there = { kind: 'client.opened', at: night - MIN, client: 'desktop' };
  assert.strictEqual(is([there]), 'lantern false true');
  assert.strictEqual(is([there], { pastime: 'painting', egg: true }), 'lantern false true');
  assert.strictEqual(is([there], {}, NIGHT), 'asleep false false', 'whoever only looks in finds it asleep');
  assert.strictEqual(is([there, { kind: 'prompt.waiting', at: night - MIN, count: 1, oldestMinutes: 20 }]), 'waiting true false');
  assert.strictEqual(is([there, { kind: 'usage.room', at: night - MIN, window: 'five_hour', percent: 0 }]), 'asleep false false');
  assert.strictEqual(is([there, { kind: 'usage.room', at: night - MIN, window: 'five_hour', percent: 70 }, { kind: 'tool.used', at: night - MIN, tool: 'edit', count: 2 }]), 'hammering false true');
});

test('it stretches when it has got up, jumps for joy when its person is back at last, and is gone while it travels', () => {
  const how = (o, ...events) => { const m = moodOf(snap([room(60), ...events]), NEUTRAL, DAYTIME, o); return [m.pose, m.mood, m.stroll, m.popOut, m.sign, m.outfit]; };
  const waits = { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 60 };
  const outage = { kind: 'server.outage', at: at(0) };
  assert.deepStrictEqual(how({ risen: true }), ['stretching', 'refreshed', true, false, null, null]);
  assert.deepStrictEqual(how({ risen: true }, waits), ['waiting', 'waiting', false, true, 1, null]);
  assert.deepStrictEqual(how({ joy: true }, waits), ['glad', 'glad', true, false, null, null], 'whatever else there is');
  assert.deepStrictEqual(how({ joy: true }, outage), ['glad', 'glad', true, false, null, 'helmet']);
  assert.deepStrictEqual(how({ joy: true, away: true }, waits, outage), ['away', 'travelling', false, false, null, null]);
  const there = { kind: 'client.opened', at: at(1), client: 'desktop' };
  assert.deepStrictEqual([{}, { away: true }].map((o) => moodOf(snap([room(60), there]), NEUTRAL, DAYTIME, o).wander), [true, false], 'who is not there does not come out either');
});

test('a waiting prompt beats being busy; it pops out after a while', () => {
  const busy = { kind: 'tool.used', at: at(1), tool: 'edit', count: 3 };
  const fresh = moodOf(snap([room(60), busy, { kind: 'prompt.waiting', at: at(1), count: 2, oldestMinutes: 1 }]), NEUTRAL, DAYTIME);
  assert.strictEqual(fresh.pose, 'waiting');
  assert.strictEqual(fresh.sign, 2);
  assert.strictEqual(fresh.popOut, false);
  const old = moodOf(snap([room(60), { kind: 'prompt.waiting', at: at(1), count: 1, oldestMinutes: POP_OUT_MINUTES }]), NEUTRAL, DAYTIME);
  assert.strictEqual(old.popOut, true);
  assert.strictEqual(old.wander, true);
});

test('work poses follow the kind of work most done in the last minutes', () => {
  const pose = (tool) => moodOf(snap([room(60), { kind: 'tool.used', at: at(1), tool, count: 2 }]), NEUTRAL, DAYTIME).pose;
  assert.strictEqual(pose('read'), 'reading');
  assert.strictEqual(pose('edit'), 'hammering');
  assert.strictEqual(pose('command'), 'stirring');
  assert.strictEqual(pose('web'), 'spyglass');
  assert.strictEqual(pose('agent'), 'sparks');
});

test('stress: a nearly full context, a compaction or tests that fail worry it', () => {
  assert.strictEqual(moodOf(snap([room(60), { kind: 'context.used', at: at(1), percent: 93 }]), NEUTRAL, DAYTIME).mood, 'worried');
  assert.strictEqual(moodOf(snap([room(60), { kind: 'context.compacted', at: at(5) }]), NEUTRAL, DAYTIME).pose, 'worried');
});

test('it worries with its person from the first run that fails, and hops when they pass', () => {
  const working = { kind: 'work.running', at: at(0), count: 1 };
  const stand = (failing, passing) => ({ kind: 'tests.now', at: at(0), failing, passing, streak: failing });
  const how = (...events) => { const m = moodOf(snap([room(60), working, ...events]), NEUTRAL, DAYTIME); return [m.pose, m.mood]; };
  assert.deepStrictEqual(how(stand(1, 0)), ['worried', 'anxious']);
  assert.deepStrictEqual(how(stand(0, 1), { kind: 'tests.mended', at: at(1) }), ['glad', 'glad']);
  assert.deepStrictEqual(how(stand(0, 1)), ['hammering', 'busy'], 'and after a moment it is as before');
  assert.deepStrictEqual(how(stand(1, 0), { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 1 }), ['waiting', 'waiting'], 'who is waited for is told first');
});

test('it gets tired as the plan runs out, also while it is worked with', () => {
  const working = { kind: 'work.running', at: at(0), count: 1 };
  const back = { kind: 'person.back', at: at(1), awayMinutes: 300 };
  const poses = (percent, ...more) => moodOf(snap([room(percent), working, ...more]), NEUTRAL, DAYTIME).pose;
  assert.deepStrictEqual([60, 21, 20, 1, 0].map((p) => poses(p)), ['hammering', 'hammering', 'tired', 'tired', 'asleep']);
  assert.strictEqual(poses(12, back), 'tired');
  assert.strictEqual(poses(100, { kind: 'usage.reset', at: at(1) }), 'stretching', 'and then they begin anew');
  // It still says what its person is needed for.
  assert.strictEqual(poses(12, { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 1 }), 'waiting');
  assert.strictEqual(poses(12, { kind: 'tests.now', at: at(0), failing: 1, passing: 0, streak: 1 }), 'worried');
});

test('it wears a helmet for as long as something is wrong on the server, whatever it does', () => {
  const opus = { kind: 'model.running', at: at(1), model: 'opus', effort: 'high', fast: false };
  const wears = (events, clock = DAYTIME) => moodOf(snap([room(60), opus, ...events]), NEUTRAL, clock).outfit;
  const load = (level, ago = 1) => ({ kind: 'server.load', at: at(ago), level });
  const space = (level) => ({ kind: 'server.space', at: at(1), level });
  assert.deepStrictEqual([load('strained'), space('short'), { kind: 'server.outage', at: at(1) }].map((e) => wears([e])), ['helmet', 'helmet', 'helmet']);
  assert.deepStrictEqual([load('busy'), load('normal'), space('plenty'), load('strained', 9)].map((e) => wears([e])), [null, null, null, null], 'much to do is no trouble, and all is well again');
  // Asleep at night it goes without: that is when backups are made. Not when it is up.
  assert.deepStrictEqual([wears([load('strained')], NIGHT), wears([load('strained'), { kind: 'prompt.waiting', at: at(0), count: 1, oldestMinutes: 3 }], NIGHT)], [null, 'helmet']);
});

test('while something is wrong on the server it holds up a sign that says so, or has that behind it when its paws are full', () => {
  const strained = { kind: 'server.load', at: at(1), level: 'strained' };
  const is = (events, clock = DAYTIME, more = {}) => { const { pose, warns } = moodOf(snap([room(60), ...events]), NEUTRAL, clock, more); return [pose, warns]; };
  assert.deepStrictEqual([is([]), is([strained]), is([{ kind: 'server.space', at: at(1), level: 'short' }]), is([{ kind: 'server.outage', at: at(1) }])], [['idle', null], ['idle', 'hand'], ['idle', 'hand'], ['huddled', 'hand']]);
  // How many prompts wait it has on another one, and its hammer in the other paw.
  assert.deepStrictEqual([is([strained, { kind: 'prompt.waiting', at: at(0), count: 2, oldestMinutes: 3 }]), is([strained, { kind: 'work.running', at: at(0), count: 1 }])], [['waiting', 'back'], ['hammering', 'back']]);
  assert.deepStrictEqual(is([strained], NIGHT), ['asleep', null], 'asleep it has none');
});

test('outage huddles; alerts and load set the weather', () => {
  assert.strictEqual(moodOf(snap([room(60), { kind: 'server.outage', at: at(1) }]), NEUTRAL, DAYTIME).pose, 'huddled');
  assert.strictEqual(moodOf(snap([room(60), { kind: 'server.alerts', at: at(1), count: 1, severity: 'critical' }]), NEUTRAL, DAYTIME).weather, 'storm');
  assert.strictEqual(moodOf(snap([room(60), { kind: 'server.load', at: at(1), level: 'busy' }]), NEUTRAL, DAYTIME).weather, 'cloudy');
  assert.strictEqual(moodOf(snap([room(60)]), NEUTRAL, DAYTIME).weather, 'clear');
  const [strained, short] = [{ kind: 'server.load', at: at(1), level: 'strained' }, { kind: 'server.space', at: at(1), level: 'short' }];
  assert.strictEqual(moodOf(snap([room(60), strained]), NEUTRAL, DAYTIME).weather, 'storm');
  assert.strictEqual(moodOf(snap([room(60), short]), NEUTRAL, DAYTIME).weather, 'fog');
  assert.strictEqual(moodOf(snap([room(60), short, strained]), NEUTRAL, DAYTIME).weather, 'storm', 'the worse of the two');
  assert.strictEqual(moodOf(snap([room(60), { ...strained, at: at(9) }]), NEUTRAL, DAYTIME).weather, 'clear', 'and one nobody has seen for a while is over');
  assert.strictEqual(moodOf(snap([room(60), { kind: 'server.load', at: at(1), level: 'normal' }]), GENOME, DAYTIME).mood, 'content', 'that nothing is wrong is no feast day');
});

test('fresh room after a reset or switch, tired when low, glad when the person is back', () => {
  assert.strictEqual(moodOf(snap([room(100), { kind: 'usage.reset', at: at(2) }]), NEUTRAL, DAYTIME).mood, 'refreshed');
  assert.strictEqual(moodOf(snap([room(15)]), NEUTRAL, DAYTIME).mood, 'tired');
  assert.strictEqual(moodOf(snap([room(60), { kind: 'person.back', at: at(1), awayMinutes: 300 }]), NEUTRAL, DAYTIME).mood, 'glad');
});

test('likes turn calm into delight; a dislike turns it grumpy and wins', () => {
  const clear = { kind: 'server.alerts', at: at(1), count: 0, severity: 'none' };
  assert.strictEqual(moodOf(snap([room(60)]), GENOME, DAYTIME).mood, 'content', 'skies nobody has looked at are not clear');
  const calm = moodOf(snap([room(60), clear]), GENOME, DAYTIME); // clear skies are liked
  assert.strictEqual(calm.mood, 'delighted');
  assert.deepStrictEqual(calm.liked, ['clear-skies']);
  const reds = [{ kind: 'tests.now', at: at(1), failing: 1, passing: 2, streak: 2 }];
  const grumpy = moodOf(snap([room(60), clear, ...reds]), GENOME, DAYTIME);
  assert.strictEqual(grumpy.mood, 'grumpy');
  assert.deepStrictEqual(grumpy.disliked, ['red-streaks']);
  assert.strictEqual(grumpy.intensity, 3);
});

test('lonely: the person is around but has not touched it for hours, so it wanders', () => {
  const around = { kind: 'client.opened', at: at(2), client: 'desktop' };
  assert.strictEqual(moodOf(snap([room(60), around]), NEUTRAL, DAYTIME).wander, true);
  const petted = { kind: 'buddy.petted', at: at(30), count: 1 };
  assert.strictEqual(moodOf(snap([room(60), around, petted]), NEUTRAL, DAYTIME).wander, false);
  assert.strictEqual(moodOf(snap([room(60)]), NEUTRAL, DAYTIME).wander, false, 'nobody around, nobody to chase');
  const since = (minutes) => moodOf(snap([room(60), around, { kind: 'buddy.hatched', at: at(minutes) }]), NEUTRAL, DAYTIME).wander;
  assert.deepStrictEqual([since(1), since(239), since(240)], [false, false, true], 'a new one has not been left alone yet');
  // Its work comes and goes with every turn; that alone changes nothing here.
  for (const e of [{ kind: 'work.running', at: at(1), count: 1 }, { kind: 'prompt.waiting', at: at(1), count: 1, oldestMinutes: 1 }, { kind: 'context.used', at: at(1), percent: 95 }]) {
    assert.strictEqual(moodOf(snap([room(60), around, e]), NEUTRAL, DAYTIME).wander, true, e.kind);
  }
});

test('it works while a session works, from the first minute to the last, and stops with it', () => {
  const pose = (count) => moodOf(snap([room(60), { kind: 'work.running', at: at(0), count }, { kind: 'turn.finished', at: at(1), count: 1 }]), NEUTRAL, DAYTIME).pose;
  assert.deepStrictEqual([pose(1), pose(0)], ['hammering', 'idle']);
});

test('a switch to an account that is nearly spent too is not fresh room', () => {
  const switched = { kind: 'account.switched', at: at(1) };
  assert.strictEqual(moodOf(snap([room(80), switched]), NEUTRAL, DAYTIME).mood, 'refreshed');
  assert.strictEqual(moodOf(snap([room(4), switched]), NEUTRAL, DAYTIME).mood, 'tired');
});

test('a day is only quiet once it has been watched for some hours', () => {
  const quiet = { likes: ['quiet-days', 'feasts'], dislike: 'compactions' };
  const looked = { kind: 'work.running', at: at(0), count: 0 };
  const after = (minutes, events = [room(60), looked]) => moodOf(F.summarize(events, NOW, { since: at(minutes) }), quiet, DAYTIME).mood;
  assert.deepStrictEqual([after(10), after(400)], ['content', 'delighted']);
  assert.strictEqual(after(400, [room(60)]), 'content', 'nor when no look at the sessions ever came in');
});

test('it has nothing on by itself, whatever model is at work; fast mode gives it the zoomies', () => {
  const wears = (events) => { const { outfit, zoomies } = moodOf(snap([room(60), ...events]), NEUTRAL, DAYTIME); return [outfit, zoomies]; };
  for (const model of F.MODELS) for (const fast of [false, true]) assert.deepStrictEqual(wears([{ kind: 'model.running', at: at(1), model, effort: 'high', fast }]), [null, fast], model);
  assert.deepStrictEqual(wears([]), [null, false]);
});

test('moodOf refuses anything that is not a feed snapshot', () => {
  assert.throws(() => moodOf({ usage: { fiveHour: 50 } }, NEUTRAL, DAYTIME), TypeError);
});

test('it is said why it feels as it does: by what its mood comes from, and never that it is lonely', () => {
  const why = (events, genome = NEUTRAL, clock = DAYTIME, o = {}) => moodOf(snap([room(60), ...events]), genome, clock, o).why;
  assert.strictEqual(why([]), 'calm');
  assert.strictEqual(why([{ kind: 'context.used', at: at(1), percent: 93 }]), 'context-full');
  assert.strictEqual(why([{ kind: 'context.compacted', at: at(5) }]), 'compactions', 'one that has been made smaller is not full any more');
  assert.strictEqual(why([{ kind: 'prompt.waiting', at: at(1), count: 1, oldestMinutes: 3 }]), 'prompt-waiting');
  assert.strictEqual(why([{ kind: 'work.running', at: at(0), count: 1 }]), 'working-turns');
  const clear = { kind: 'server.alerts', at: at(1), count: 0, severity: 'none' };
  assert.strictEqual(why([clear], GENOME), 'liked-clear-skies');
  assert.strictEqual(why([clear, { kind: 'tests.now', at: at(1), failing: 1, passing: 2, streak: 2 }], GENOME), 'disliked-red-streaks');
  // Something it likes does not make it any less worried, and is not why it is.
  assert.strictEqual(why([clear, { kind: 'context.used', at: at(1), percent: 93 }], GENOME), 'context-full');
  const lonely = moodOf(snap([room(60), { kind: 'client.opened', client: 'android', at: at(1) }]), NEUTRAL, DAYTIME);
  assert.deepStrictEqual([lonely.reasons, lonely.why], [['calm', 'lonely'], 'calm']);
});
