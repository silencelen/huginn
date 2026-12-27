'use strict';
// When the buddy speaks up by itself, and when it stays quiet.

const { test } = require('node:test');
const assert = require('node:assert');
const M = require('../lib/buddy/moments');
const S = require('../lib/buddy/state');
const F = require('../lib/buddy/feed');
const { moodOf } = require('../lib/buddy/mood');
const { clockFacts } = require('../lib/buddy/clock');
const { STANDS_MS } = require('../lib/buddy/work');

const SEED = 'ef'.repeat(32);
const T0 = Date.UTC(2026, 11, 22, 10, 0); // 10:00 on the client's clock (offset 0)
const MIN = 60_000;

/** One prompt that began waiting at [began], as each look tells it. */
const waitSince = (began) => (now) => [{ kind: 'prompt.waiting', at: now, count: 1, oldestMinutes: (now - began) / MIN }];

/** How things are then. It is in its bed from eleven until seven. */
function world(events = [], now = T0) {
  const snap = F.summarize(events, now);
  const hour = new Date(now).getUTCHours();
  return { snap, clock: clockFacts(now, { abed: hour >= 23 || hour < 7 }) };
}
function ask(state, events = [], now = T0, more = {}) {
  const { snap, clock } = world(events, now);
  const mood = moodOf(snap, S.living(state).genome, clock);
  return M.nextMoment({ state, snap, mood, clock, now, ...more });
}
function hatched() { return S.hatch(S.freshState({ seed: SEED, now: T0 }), { client: 'desktop', now: T0 }).state; }

test('first words after hatching, once', () => {
  let s = hatched();
  assert.deepStrictEqual(ask(s), { name: 'hatched', key: '1', task: 'line', why: 'hatched' });
  s = S.markMoment(s, 'hatched', '1');
  assert.strictEqual(ask(s), null);
});

test('a new stage is a learned line; it waits out a hush and the night, and is not lost', () => {
  let s = S.markMoment(hatched(), 'hatched', '1');
  s = S.writeLife(s, 60, T0).state;
  assert.deepStrictEqual(ask(s), { name: 'stage', key: '1:fledgling', task: 'learned', why: 'grew:fledgling' });
  const hushed = S.setHush(s, { minutes: 60 }, T0).state;
  assert.strictEqual(ask(hushed), null);
  assert.strictEqual(ask(s, [], Date.UTC(2026, 11, 22, 23, 30)), null, 'asleep at 23:30');
  assert.strictEqual(ask(hushed, [], T0 + 61 * MIN).name, 'stage');
});

test('a prompt waiting long enough to pop out is spoken about once per wait', () => {
  const s = S.markMoment(hatched(), 'hatched', '1');
  const waiting = [{ kind: 'prompt.waiting', at: T0, count: 1, oldestMinutes: 12 }];
  const c = ask(s, waiting);
  assert.deepStrictEqual([c.name, c.why], ['wait', 'long-wait']);
  const after = S.markMoment(s, 'wait', c.key);
  assert.strictEqual(ask(after, waiting, T0 + 5 * MIN), null, 'the same wait, a little later');
  assert.strictEqual(ask(after, [{ kind: 'prompt.waiting', at: T0, count: 1, oldestMinutes: 3 }]), null, 'too short to pop out');
});

/** Every moment it would speak at in [hours], looked at twice a minute from [start], each one marked and forgotten as the hub does. */
function spoken(events, hours, start = T0) {
  let s = S.markMoment(hatched(), 'hatched', '1');
  const out = [];
  for (let now = start; now <= start + hours * 60 * MIN; now += 30_000) {
    s = M.over(F.summarize(events(now), now)).reduce((st, name) => S.forgetMoment(st, name), s);
    const c = ask(s, events(now), now);
    if (c) { out.push(c.why); s = S.markMoment(s, c.name, c.key); }
  }
  return out;
}

/** How the tests of one session stand at any time, by its [runs] so many minutes after [t], as the look at its record tells it. */
const standing = (runs, t = T0) => (now) => {
  const past = runs.filter(([, m]) => now >= t + m * MIN);
  if (!past.length || now - (t + past.at(-1)[1] * MIN) > STANDS_MS) return [{ kind: 'tests.now', at: now, failing: 0, passing: 0, streak: 0 }];
  const streak = past.length - 1 - past.findLastIndex(([colour]) => colour === 'green');
  return [{ kind: 'tests.now', at: now, failing: streak ? 1 : 0, passing: streak ? 0 : 1, streak }];
};

test('one event is spoken about once, whichever second it starts and however long it lasts', () => {
  for (const sec of [0, 7, 19.5, 29, 31, 44, 59.9]) {
    const t = T0 + sec * 1000;
    const from = (kind, more, minute) => (now) => (now >= t + minute * MIN ? [{ kind, at: t + minute * MIN, ...more }] : []);
    assert.deepStrictEqual(spoken(waitSince(t), 3), ['long-wait'], `a wait of three hours, from second ${sec}`);
    // At any minute, so that some lie across a quarter, a half and a whole hour.
    for (const minute of [1, 14, 29, 44, 58]) {
      assert.deepStrictEqual(spoken(from('usage.reset', {}, minute), 2), ['fresh-room'], `a reset at ${minute}:${sec}`);
      assert.deepStrictEqual(spoken(from('account.switched', {}, minute), 2), ['account-switched']);
      assert.deepStrictEqual(spoken(from('person.back', { awayMinutes: 300 }, minute), 2), ['person-back']);
    }
    const low = (now) => (now < t + 280 * MIN ? [{ kind: 'usage.room', at: now, window: 'five_hour', percent: 8 }] : []);
    assert.deepStrictEqual(spoken(low, 6), ['usage-low'], `a low spell of nearly five hours, from second ${sec}`);
  }
});

test('a low account is news again once that has been over', () => {
  const room = (now, percent) => [{ kind: 'usage.room', at: now, window: 'five_hour', percent }];
  const lowTwice = (now) => { const m = (now - T0) / MIN; return room(now, m < 20 || (m >= 210 && m < 250) ? 8 : 90); };
  assert.deepStrictEqual(spoken(lowTwice, 6), ['usage-low', 'usage-low']);
  // Nobody knows the room for a while: that is not the end of it.
  const gap = (now) => { const m = (now - T0) / MIN; return m > 30 && m < 90 ? [] : room(now, 8); };
  assert.deepStrictEqual(spoken(gap, 3), ['usage-low']);
});

test('what it has said is over with what it was about, and all else stays as it is', () => {
  const of = (events, now) => F.summarize(events, now);
  const works = (at) => ({ kind: 'work.running', at, count: 1 });
  const waited = S.markMoment(hatched(), 'wait', `${of(waitSince(T0)(T0 + 11 * MIN), T0 + 11 * MIN).waiting.since}`);
  const wait = { why: 'long-wait', at: T0 + 10 * MIN };
  for (const m of [11, 40, 300]) assert.strictEqual(M.isOver(waited, wait, of([works(T0 + m * MIN), ...waitSince(T0)(T0 + m * MIN)], T0 + m * MIN)), false, `${m} minutes`);
  assert.strictEqual(M.isOver(waited, wait, of([works(T0 + 12 * MIN)], T0 + 12 * MIN)), true, 'nobody waits');
  assert.strictEqual(M.isOver(waited, wait, of([], T0 + 12 * MIN)), false, 'nobody has looked after them');
  assert.strictEqual(M.isOver(waited, wait, of([works(T0 + 31 * MIN), ...waitSince(T0 + 20 * MIN)(T0 + 31 * MIN)], T0 + 31 * MIN)), true, 'somebody else does');
  assert.strictEqual(M.isOver(waited, wait, of([works(T0 + 31 * MIN), ...waitSince(T0 + 5 * MIN)(T0 + 31 * MIN)], T0 + 31 * MIN)), false, 'one of those it spoke of still does');
  const room = (percent) => of([{ kind: 'usage.room', at: T0, window: 'five_hour', percent }], T0);
  const low = { why: 'usage-low' };
  const ranLow = S.markMoment(waited, 'low', '1');
  assert.deepStrictEqual([M.isOver(ranLow, low, room(8)), M.isOver(ranLow, low, room(90))], [false, true]);
  assert.strictEqual(M.isOver(ranLow, low, of([], T0)), false, 'nobody knows how much there is');
  assert.strictEqual(M.isOver(waited, low, of([], T0)), true, 'nor that, but there was more in between');
  for (const why of ['person-back', 'poked', 'hatched', 'idea', 'said']) assert.strictEqual(M.isOver(waited, { why }, room(90)), false, why);
});

test('failing tests it worries about, and says nothing of: that would be a call for every few of them', () => {
  const every = Array.from({ length: 48 }, (_, i) => ['red', i * 15]).flatMap((run) => [run, ['red', run[1] + 1], ['red', run[1] + 2], ['green', run[1] + 9]]);
  assert.deepStrictEqual(spoken(standing(every), 12), []);
});

test('the next wait is news again', () => {
  const first = T0;
  const second = T0 + 40 * MIN;
  const events = (now) => (now < T0 + 30 * MIN ? waitSince(first)(now) : now < second ? [] : waitSince(second)(now));
  assert.deepStrictEqual(spoken(events, 2), ['long-wait', 'long-wait']);
});

test('low room: only the moment of running low, then quiet', () => {
  const s = S.markMoment(hatched(), 'hatched', '1');
  const low = [{ kind: 'usage.room', at: T0, window: 'five_hour', percent: 12 }, { kind: 'prompt.waiting', at: T0, count: 1, oldestMinutes: 20 }];
  const c = ask(s, low);
  assert.deepStrictEqual([c.name, c.why], ['low', 'usage-low']);
  assert.strictEqual(ask(S.markMoment(s, 'low', c.key), low), null, 'a long wait is not spoken about while low');
});

test('lines it starts itself are spaced out and capped per day; life moments are not', () => {
  let s = S.markMoment(hatched(), 'hatched', '1');
  s = S.addLine(s, { text: 'Hello.', now: T0 - 2 * MIN });
  const waits = waitSince(T0 - 15 * MIN);
  const waiting = waits(T0);
  assert.strictEqual(ask(s, waiting), null, 'too soon after its last line');
  assert.strictEqual(ask(s, waits(T0 + 8 * MIN - 1), T0 + 8 * MIN - 1), null, 'the gap ends ten minutes after the line');
  assert.strictEqual(ask(s, waits(T0 + 8 * MIN), T0 + 8 * MIN).name, 'wait');
  let busy = S.markMoment(hatched(), 'hatched', '1');
  for (let i = 0; i < M.DAILY_MAX; i++) busy = S.addLine(busy, { text: `l${i}`, now: T0 - 3 * 3600_000 + i * MIN });
  assert.strictEqual(ask(busy, waiting), null, 'the daily cap');
  let poked = S.markMoment(hatched(), 'hatched', '1');
  for (let i = 0; i < 30; i++) poked = S.addLine(poked, { text: `l${i}`, prompted: true, now: T0 - 3 * 3600_000 + i * MIN });
  assert.strictEqual(ask(poked, waiting).name, 'wait', 'answers to pokes do not use up its day');
  const grown = S.writeLife(busy, 60, T0).state;
  assert.strictEqual(ask(grown, waiting).name, 'stage', 'a life moment passes the cap');
});

test('nothing while its route cannot be used, or for a while after a failed call', () => {
  const s = hatched();
  assert.strictEqual(ask(s, [], T0, { ready: false }), null);
  assert.strictEqual(ask(s, [], T0, { failedAt: T0 - 10 * MIN }), null);
  assert.strictEqual(ask(s, [], T0, { failedAt: T0 - M.FAIL_HOLD_MS }).name, 'hatched');
});

test('a clock put back does not silence it until the old time comes round again', () => {
  const ahead = T0 + 48 * 3600_000;
  let s = S.markMoment(hatched(), 'hatched', '1');
  s = S.addLine(s, { text: 'From the future.', now: ahead });
  s = S.markMoment(s, 'wait', String(ahead - 20 * MIN));
  assert.strictEqual(ask(s, waitSince(T0 - 15 * MIN)(T0), T0, { failedAt: ahead }).name, 'wait');
  assert.strictEqual(M.answersPoke({ state: s, pokes: { day: '2026-12-22', count: 1, lastAt: ahead }, now: T0 }), true);
});

test('a fresh window, an account switch, coming back, a morning visit', () => {
  const s = S.markMoment(hatched(), 'hatched', '1');
  assert.strictEqual(ask(s, [{ kind: 'usage.reset', at: T0 - MIN }]).why, 'fresh-room');
  assert.strictEqual(ask(s, [{ kind: 'account.switched', at: T0 - MIN }]).why, 'account-switched');
  assert.strictEqual(ask(s, [{ kind: 'person.back', at: T0 - MIN, awayMinutes: 300 }]).why, 'person-back');
  assert.strictEqual(ask(s, [{ kind: 'client.opened', at: T0 - MIN, client: 'android' }]).why, 'morning');
  // After the night they come back, and it is a morning visit too: with the one greeting the other is said.
  const both = [{ kind: 'person.back', at: T0 - MIN, awayMinutes: 600 }, { kind: 'client.opened', at: T0 - MIN, client: 'android' }];
  const { why, also } = ask(s, both);
  assert.deepStrictEqual([why, also], ['person-back', [['morning', '2026-12-22']]]);
  const later = [{ kind: 'client.opened', at: T0 + 19 * MIN, client: 'android' }];
  assert.strictEqual(ask(S.markMoment(s, ...also[0]), later, T0 + 20 * MIN), null);
  const noon = Date.UTC(2026, 11, 22, 15, 0);
  assert.strictEqual('also' in ask(s, [{ kind: 'person.back', at: noon - MIN, awayMinutes: 300 }], noon), false, 'and in the afternoon there is nothing else to say');
  assert.strictEqual(ask(s, [{ kind: 'client.opened', at: Date.UTC(2026, 11, 22, 15, 0) - MIN, client: 'android' }], Date.UTC(2026, 11, 22, 15, 0)), null, 'not a morning at 15:00');
});

test('what it says as it thinks again because they are back, or because it has room again, it does not say once more', () => {
  const s = S.markMoment(hatched(), 'hatched', '1');
  const [back, awake] = [[{ kind: 'person.back', at: T0, awayMinutes: 600 }, { kind: 'client.opened', client: 'android', at: T0 }], [{ kind: 'usage.reset', at: T0 }]];
  const then = (why, events, now = T0) => M.saidWith(why, { ...world(events, now), now }).reduce((x, [name, key]) => S.markMoment(x, name, key), s);
  assert.deepStrictEqual([ask(s, back).name, ask(s, awake).name], ['back', 'fresh']);
  assert.deepStrictEqual([ask(then('back', back), back), ask(then('awake', awake), awake)], [null, null]);
  // Nor good morning, later that morning. In the afternoon it has said nothing of that.
  const later = [{ kind: 'client.opened', client: 'android', at: T0 + 90 * MIN }];
  assert.deepStrictEqual([ask(s, later, T0 + 90 * MIN).name, ask(then('back', back), later, T0 + 90 * MIN)], ['morning', null]);
  assert.deepStrictEqual(M.saidWith('back', { ...world(back, T0 + 5 * 60 * MIN), now: T0 + 5 * 60 * MIN }).map(([name]) => name), ['back']);
  for (const why of ['rain', 'dry', 'snow', 'storm', 'fog', 'done', 'holds']) assert.deepStrictEqual(M.saidWith(why, { ...world(), now: T0 }), [], why);
});

test('an idea of its own is put to its person by day, whether they are there or not, once, and needs no call', () => {
  const idea = { seq: 3, at: T0, text: 'May I paint?', size: 'meal', generation: 1, asked: 0 };
  let s = S.markMoment(hatched(), 'hatched', '1');
  s = { ...s, mind: { ...s.mind, seq: 3, idea } };
  const there = (now) => [{ kind: 'client.opened', at: now - MIN, client: 'android' }];
  const c = ask(s, there(T0));
  assert.deepStrictEqual(c, { name: 'idea', key: '3', said: 'May I paint?', why: 'idea' });
  assert.deepStrictEqual(ask(s), c, 'their phone tells them');
  const night = Date.UTC(2026, 11, 22, 23, 30);
  assert.deepStrictEqual([ask(s, there(night), night), ask(S.setHush(s, { minutes: 60 }, T0).state, there(T0))], [null, null]);
  assert.strictEqual(ask(S.askedIdea(s, T0), there(T0)).name, 'morning', 'before it says good morning, and then not again');
  assert.strictEqual(ask(s, [...there(T0), { kind: 'usage.room', at: T0 - MIN, window: 'five_hour', percent: 5 }]).name, 'low', 'nor while its account runs low');
});

test('pokes: answered at most once a minute and thirty times a day', () => {
  const s = hatched();
  assert.strictEqual(M.answersPoke({ state: s, pokes: null, now: T0 }), true);
  assert.strictEqual(M.answersPoke({ state: s, pokes: { day: '2026-12-22', count: 1, lastAt: T0 - 30_000 }, now: T0 }), false);
  assert.strictEqual(M.answersPoke({ state: s, pokes: { day: '2026-12-22', count: 1, lastAt: T0 - 61_000 }, now: T0 }), true);
  assert.strictEqual(M.answersPoke({ state: s, pokes: { day: '2026-12-22', count: 30, lastAt: 0 }, now: T0 }), false);
  assert.strictEqual(M.answersPoke({ state: s, pokes: { day: '2026-12-21', count: 30, lastAt: 0 }, now: T0 }), true, 'a new day');
  assert.strictEqual(M.answersPoke({ state: S.freshState({ seed: SEED }), pokes: null, now: T0 }), false);
});
