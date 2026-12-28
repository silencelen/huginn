'use strict';
// What the buddy gets up to by itself: what it can do when, what it feels like, how long it is at it, what lies there afterwards, how something
// that takes days goes on, and what a damaged file or a wrong clock does to all that. How each of them looks is in buddy-scenes.test.js, and
// that it comes to a client in buddy-found.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const DO = require('../lib/buddy/doings');
const S = require('../lib/buddy/state');
const { genomeFromSeed } = require('../lib/buddy/genome');

const SEED = '14'.repeat(32);
const [MIN, HOUR] = [60_000, 3_600_000];
const DAY = 24 * HOUR;
const T0 = Date.UTC(2027, 5, 10, 10);
const dayOf = (t) => new Date(t).toISOString().slice(0, 10);
/** Somebody of that nature, from 1 for very much to 5 for the opposite; what is not said is neither the one nor the other. */
const PLAIN = { 'bold-shy': 3, 'chatty-quiet': 3, 'tidy-messy': 3, 'warm-prickly': 3, 'curious-content': 3 };
const like = (more = {}) => ({ ...genomeFromSeed(SEED), personality: { ...PLAIN, ...more } });
const who = (more = {}) => ({ genome: like(), generation: 1, stage: 'grown', days: 40, ...more });
/** A dry summer morning, with nobody's house there. */
const env = (more = {}) => DO.envOf({ look: 'summer', weather: null, dark: false, minute: 10 * 60, genome: like(), ...more });
const can = (e, w = who(), doings = DO.none(), now = T0) => DO.feelsLike(doings, e, w, { now, today: dayOf(now) }).map(([what]) => what);
/** It is at [what] for so long from [at] on, and then that is over. */
const done = (doings, what, at, { e = env(), w = who(), minutes = 20 } = {}) => DO.ends(DO.begins(SEED, doings, what, e, { now: at, generation: w.generation }), { now: at + minutes * MIN, today: dayOf(at), generation: w.generation });

test('what it can do goes by the season, the weather, the hour and what stands there', () => {
  assert.deepStrictEqual(can(env()), ['swings', 'boats', 'clouds', 'cart', 'balloon']);
  assert.deepStrictEqual(can(env({ look: 'autumn' })), ['swings', 'leaves', 'boats', 'clouds', 'cart', 'balloon']);
  assert.deepStrictEqual(can(env({ weather: 'rain' })), ['rainmusic']);
  assert.deepStrictEqual(can(env({ weather: 'grey' })), ['swings', 'boats', 'cart', 'balloon'], 'there is nothing to be seen in a grey sky');
  assert.deepStrictEqual(can(env({ dark: true })), ['shadow']);
  assert.deepStrictEqual(can(env({ look: 'winter' })), ['swings', 'angel']);
  assert.deepStrictEqual(can(env({ look: 'winter', weather: 'snow' })), []);
  assert.deepStrictEqual(can(env({ look: 'winter', snowman: { spot: 0 }, ices: true })), ['swings', 'angel', 'tea']);
  assert.deepStrictEqual(can(env({ look: 'bare', ices: true })), ['swings', 'clouds', 'cart', 'balloon'], 'no boat on the ice');
  for (const weather of ['mist', 'fog', 'storm']) assert.deepStrictEqual(can(env({ weather })), [], weather);
  // In its library it is dry whatever falls, and it reads under its blankets once one would not want to be outside.
  const houses = ['library'];
  assert.deepStrictEqual(can(env({ houses })), ['swings', 'boats', 'clouds', 'books', 'cart', 'balloon']);
  assert.deepStrictEqual(can(env({ houses, weather: 'storm' })), ['books', 'tent']);
  assert.deepStrictEqual(can(env({ houses, dark: true })), ['shadow', 'books', 'tent']);
  // A shy one stays in when it rains.
  assert.deepStrictEqual(can({ ...env({ weather: 'rain' }), shy: true }), []);
});

test('on a day when something stands on the grass beneath the oak it neither swings there nor has a heap of leaves, and one that lay there is gone', () => {
  const e = env({ look: 'autumn', dressed: true });
  assert.deepStrictEqual(can(e), ['boats', 'clouds', 'cart', 'balloon']);
  // Nor does it put its pots and its umbrella before that.
  const wet = (dressed) => env({ weather: 'rain', dressed });
  assert.deepStrictEqual([can(wet(true)), can(wet(false))], [[], ['rainmusic']]);
  const pots = done(DO.none(), 'rainmusic', T0, { e: wet(false) });
  assert.deepStrictEqual([wet(false), wet(true)].map((now) => DO.clears(pots, now, dayOf(T0)).left.length), [1, 0]);
  const is = done(done(DO.none(), 'leaves', T0, { e: env({ look: 'autumn' }) }), 'clouds', T0 + HOUR);
  assert.deepStrictEqual(DO.clears(is, e, dayOf(T0)).left.map(({ what }) => what), ['clouds']);
  // What it was at there is over, too.
  const at = DO.begins(SEED, DO.none(), 'swings', env(), { now: T0, generation: 1 });
  assert.ok(DO.goesOn(at, env(), T0 + MIN, dayOf(T0)) && !DO.goesOn(at, env({ dressed: true }), T0 + MIN, dayOf(T0)));
});

test('one that is just out of its egg does all of the small ones, and none of what takes days', () => {
  const all = new Set();
  for (const e of [env({ look: 'autumn' }), env({ weather: 'shower' }), env({ dark: true, houses: ['library'] }), env({ look: 'winter', snowman: { spot: 1 } })]) for (const what of can(e, who({ stage: 'hatchling' }))) all.add(what);
  assert.deepStrictEqual([...all].sort(), DO.WHAT.filter((what) => !DO.BIG.includes(what)).sort());
  assert.strictEqual(all.size, 10);
});

test('it never does the same twice in a row, nor again within four hours, and most of all what it has not done for long', () => {
  const doings = done(DO.none(), 'swings', T0);
  assert.ok(!can(env(), who(), doings, T0 + 30 * HOUR).includes('swings'), 'it was the last one it did');
  const later = done(doings, 'clouds', T0 + HOUR);
  assert.ok(!can(env(), who(), later, T0 + 4 * HOUR - 1).includes('swings'));
  const much = (now) => Object.fromEntries(DO.feelsLike(later, env(), who(), { now, today: dayOf(now) })).swings;
  const [soon, after, long, longer] = [4 * HOUR, 2 * DAY, 5 * DAY, 50 * DAY].map((ago) => much(T0 + ago));
  assert.ok(soon < after && after < long && long === longer, `${[soon, after, long, longer]}`);
  // And in three weeks of a summer, whatever is dealt.
  let is = DO.none(); let last = null; const seen = {};
  for (let t = T0; t < T0 + 21 * DAY; t += 5 * MIN) {
    const hour = new Date(t).getUTCHours();
    const e = env({ dark: hour >= 21, minute: hour * 60, houses: ['library'] });
    if (is.now) { if (!DO.goesOn(is, e, t)) is = DO.ends(is, { now: t, today: dayOf(t), generation: 1 }); continue; }
    if (hour < 7 || hour > 22) continue;
    const what = DO.deals(SEED, is, e, who(), { now: t, today: dayOf(t) });
    if (!what) continue;
    assert.ok(what !== last || DO.BIG.includes(what), `${what} twice`);
    assert.ok(t - is.over >= DO.RESTS[0] * MIN || !is.over);
    is = DO.begins(SEED, is, what, e, { now: t, generation: 1 });
    assert.ok(is.now.until - t >= DO.LASTS[0] * MIN && is.now.until - t <= DO.LASTS[1] * MIN);
    seen[what] = (seen[what] || 0) + 1; last = what;
  }
  for (const what of ['swings', 'boats', 'clouds', 'shadow', 'books', 'tent', 'cart', 'balloon']) assert.ok(seen[what] >= 3, `${what}: ${JSON.stringify(seen)}`);
  assert.ok(Math.max(...Object.values(seen)) <= 3 * 21, JSON.stringify(seen));
});

test('its nature has a say in it', () => {
  const much = (what, more, e = env({ houses: ['library'], dark: false })) => Object.fromEntries(DO.feelsLike(DO.none(), e, who({ genome: like(more) }), { now: T0, today: dayOf(T0) }))[what];
  assert.ok(much('swings', { 'bold-shy': 1 }) > much('swings', { 'bold-shy': 5 }));
  assert.ok(much('clouds', { 'bold-shy': 5 }) > much('clouds', { 'bold-shy': 1 }));
  assert.ok(much('books', { 'tidy-messy': 1 }) > much('books', { 'tidy-messy': 5 }));
  assert.ok(much('tea', { 'warm-prickly': 1 }, env({ look: 'winter', snowman: { spot: 0 } })) > much('tea', { 'warm-prickly': 5 }, env({ look: 'winter', snowman: { spot: 0 } })));
  // Nothing is so little like somebody that it never comes to that.
  for (const more of [{ 'curious-content': 5, 'bold-shy': 1 }, { 'tidy-messy': 5, 'bold-shy': 1, 'curious-content': 5 }]) for (const [, n] of DO.feelsLike(DO.none(), env({ houses: ['library'] }), who({ genome: like(more) }), { now: T0, today: dayOf(T0) })) assert.ok(n > 0);
});

test('it goes on until its time is over, or until something has come that it cannot be done in', () => {
  const { now } = DO.begins(SEED, DO.none(), 'swings', env(), { now: T0, generation: 1 });
  const is = { ...DO.none(), now };
  assert.ok(DO.goesOn(is, env(), T0) && DO.goesOn(is, env(), now.until - 1));
  assert.ok(!DO.goesOn(is, env(), now.until));
  assert.ok(!DO.goesOn(is, env({ weather: 'rain' }), T0 + MIN));
  assert.ok(!DO.goesOn(is, env({ dark: true }), T0 + MIN));
  // A clock that has been put back by a moment changes nothing, and by an hour it is over.
  assert.ok(DO.goesOn(is, env(), T0 - 4 * MIN) && !DO.goesOn(is, env(), T0 - HOUR));
});

test('what lies there afterwards stays for as long as that would, and goes where something else is begun', () => {
  const e = env({ look: 'autumn' });
  const is = ['leaves', 'boats', 'clouds'].reduce((was, what, n) => done(was, what, T0 + n * HOUR, { e }), DO.none());
  assert.deepStrictEqual(is.left.map(({ what }) => what), ['leaves', 'boats', 'clouds']);
  const lies = (days, now = e) => DO.clears(is, now, dayOf(T0 + days * DAY)).left.map(({ what }) => what);
  assert.deepStrictEqual([lies(0), lies(1), lies(2), lies(3)], [['leaves', 'boats', 'clouds'], ['leaves'], ['leaves'], []]);
  assert.deepStrictEqual(lies(0, env({ look: 'autumn', weather: 'rain' })), ['leaves', 'clouds'], 'paper does not like rain');
  assert.deepStrictEqual(lies(1, env({ look: 'winter' })), [], 'the snow lies over it');
  assert.strictEqual(DO.clears(is, e, dayOf(T0)), is, 'nothing has changed, and nothing is to be written');
  // It swings where the heap is, and does not lie down in another one's place. Was that only for a moment, the heap is there again.
  assert.deepStrictEqual(DO.lying(DO.begins(SEED, is, 'swings', e, { now: T0 + 9 * HOUR, generation: 1 })).map(({ what }) => what), ['boats', 'clouds']);
  const swung = (minutes) => DO.lying(done(is, 'swings', T0 + 9 * HOUR, { e, minutes })).map(({ what }) => what);
  assert.deepStrictEqual([swung(3), swung(20)], [['leaves', 'boats', 'clouds'], ['boats', 'clouds']]);
  // An angel is there for as long as the snow is, and not under new one.
  const white = env({ look: 'winter' });
  const angel = done(DO.none(), 'angel', T0, { e: white });
  assert.strictEqual(DO.clears(angel, white, dayOf(T0 + DAY)).left.length, 1);
  assert.strictEqual(DO.clears(angel, env({ look: 'winter', weather: 'snow' }), dayOf(T0)).left.length, 0);
  // Of a moment nothing is left.
  assert.deepStrictEqual(done(DO.none(), 'clouds', T0, { minutes: 3 }).left, []);
});

test('what was over after a moment it has not done: it is as long ago, and as often, as it was before, and nothing is told of it', () => {
  const short = (doings, what, at, o) => done(doings, what, at, { minutes: 3, ...o });
  const told = (is, t) => DO.didOn(is, dayOf(t), dayOf, () => null);
  const first = short(DO.none(), 'clouds', T0);
  assert.deepStrictEqual([first.last, first.often, told(first, T0)], [{}, {}, []]);
  const was = done(done(DO.none(), 'clouds', T0), 'swings', T0 + HOUR);
  const is = short(was, 'clouds', T0 + 2 * DAY);
  assert.deepStrictEqual([is.last, is.often, is.of, told(is, T0 + 2 * DAY)], [was.last, was.often, was.of, []]);
  assert.strictEqual(is.last.clouds, T0);
  // Neither is what takes days, nor what the first one of another generation does.
  assert.deepStrictEqual(told(short(was, 'cart', T0 + DAY), T0 + DAY), []);
  const next = short(was, 'clouds', T0 + 2 * DAY, { w: who({ generation: 2 }) });
  assert.deepStrictEqual([next.often, next.of], [was.often, 1]);
  assert.deepStrictEqual([done(was, 'boats', T0 + DAY, { w: who({ generation: 2 }) })].map((x) => [x.often, x.of]), [[{ boats: 1 }, 2]]);
});

test('no more than six things lie about', () => {
  const all = ['leaves', 'boats', 'clouds', 'shadow', 'angel', 'books', 'tent', 'rainmusic'];
  // Those of one house, or of one place, are never there together.
  const is = all.reduce((was, what, n) => done(was, what, T0 + n * HOUR), DO.none());
  assert.ok(is.left.length <= DO.LEFT_MOST);
  assert.deepStrictEqual(is.left.map(({ what }) => what), ['boats', 'shadow', 'angel', 'tent', 'rainmusic']);
});

test('it makes its angel beside its snowman and not in it, and drinks its tea where that stands', () => {
  const spot = (what, snowman) => DO.begins(SEED, DO.none(), what, env({ look: 'winter', snowman }), { now: T0, generation: 1 }).now.spot;
  assert.deepStrictEqual([spot('angel', null), spot('angel', { spot: 0 }), spot('angel', { spot: 1 }), spot('angel', { spot: 2 })], [0, 0, 1, 0]);
  assert.deepStrictEqual([0, 1, 2].map((n) => spot('tea', { spot: n })), [0, 1, 2]);
});

test('a cart takes it four days, a step on each of them, and then it is there to go in', () => {
  let is = DO.none();
  const steps = [];
  for (let day = 0; day < 4; day++) {
    const at = T0 + day * DAY;
    assert.ok(can(env(), who(), is, at).includes('cart'), `day ${day}`);
    // Nothing else that takes days is begun meanwhile, and it goes on with this rather than do anything else.
    if (day) { assert.ok(!can(env(), who(), is, at).includes('balloon')); const all = DO.feelsLike(is, env(), who(), { now: at, today: dayOf(at) }); assert.strictEqual(all.toSorted((a, b) => b[1] - a[1])[0][0], 'cart'); }
    is = DO.begins(SEED, is, 'cart', env(), { now: at, generation: 1 });
    steps.push(is.now.step);
    is = DO.ends(is, { now: at + 20 * MIN, today: dayOf(at), generation: 1 });
    assert.ok(!can(env(), who(), is, at + 6 * HOUR).includes('cart'), 'a step a day');
  }
  assert.deepStrictEqual(steps, [0, 1, 2, 3]);
  assert.deepStrictEqual(is.big.cart, { by: 1, on: dayOf(T0 + 3 * DAY), step: 4 });
  // Whoever comes after it has that, too, and drives in it without another step.
  const w = who({ generation: 2 });
  is = done(is, 'clouds', T0 + 4 * DAY, { w });
  assert.ok(can(env(), w, is, T0 + 5 * DAY).includes('cart'));
  assert.deepStrictEqual(done(is, 'cart', T0 + 5 * DAY, { w }).big.cart, is.big.cart);
  assert.ok(can(env(), w, is, T0 + 5 * DAY).includes('balloon'), 'and now there is time for another one');
  // Not a step for a moment of it.
  assert.strictEqual(done(DO.none(), 'cart', T0, { minutes: 3 }).big.cart, null);
});

test('its balloon goes up on a still morning only, and can be sewn at any hour', () => {
  let is = DO.none();
  for (let day = 0; day < 3; day++) is = done(is, 'balloon', T0 + day * DAY);
  const ups = (more) => can(env(more), who(), is, T0 + 4 * DAY).includes('balloon');
  assert.deepStrictEqual([ups({}), ups({ wind: 1 }), ups({ minute: 14 * 60 })], [true, false, false]);
  assert.ok(can(env({ wind: 1, minute: 14 * 60 }), who()).includes('balloon'));
});

test('a balloon that waits for a still morning keeps nothing else from being begun, and goes up as soon as there is one', () => {
  let is = DO.none();
  for (let day = 0; day < 3; day++) is = done(is, 'balloon', T0 + day * DAY);
  const [windy, still] = [env({ wind: 1 }), env()];
  const t = T0 + 3 * DAY;
  assert.ok(can(windy, who(), is, t).includes('cart'));
  assert.ok(can(windy, who({ stage: 'elder' }), is, t).includes('box'));
  // With its cart begun it is still what it feels like most, beside that; and with the balloon not yet sewn nothing else is begun.
  const both = done(is, 'cart', t, { e: windy });
  const much = Object.fromEntries(DO.feelsLike(both, still, who(), { now: t + DAY, today: dayOf(t + DAY) }));
  assert.ok(much.balloon && much.cart && Object.entries(much).every(([what, n]) => ['balloon', 'cart'].includes(what) || n < Math.min(much.balloon, much.cart)), JSON.stringify(much));
  assert.ok(!can(windy, who(), done(DO.none(), 'balloon', T0), T0 + DAY).includes('cart'));
  assert.deepStrictEqual(done(both, 'balloon', t + DAY).big, { ...both.big, balloon: { by: 1, on: dayOf(t + DAY), step: 4 } });
});

test('after three days on which it could not go up it does so on any morning on which nothing falls', () => {
  let is = DO.none();
  for (let day = 0; day < 3; day++) is = done(is, 'balloon', T0 + day * DAY);
  const ready = T0 + 2 * DAY;
  const ups = (days, more, doings = is) => can(env({ wind: 2, ...more }), who(), doings, ready + days * DAY).includes('balloon');
  assert.deepStrictEqual([1, 2, 3, 4, 5].map((days) => ups(days)), [false, false, false, true, true]);
  assert.deepStrictEqual(['grey', 'mist', 'fog', 'rain', 'shower', 'snow', 'storm'].map((weather) => ups(4, { weather })), [true, true, true, false, false, false, false]);
  assert.deepStrictEqual([{ minute: 14 * 60 }, { dark: true }, { look: 'winter' }].map((more) => ups(4, more)), [false, false, false]);
  // It stays up there in that wind, and on the day before it would not have.
  const [t, e] = [ready + 4 * DAY, env({ wind: 2 })];
  const up = DO.begins(SEED, is, 'balloon', e, { now: t, generation: 1 });
  assert.ok(DO.goesOn(up, e, t + MIN, dayOf(t)));
  assert.ok(!DO.goesOn(DO.begins(SEED, is, 'balloon', e, { now: t - DAY, generation: 1 }), e, t - DAY + MIN, dayOf(t - DAY)));
  // From then on it waits for a still morning again, for as long as that takes.
  const flown = done(is, 'balloon', t, { e });
  assert.deepStrictEqual([flown.big.balloon.step, ups(20, {}, done(flown, 'clouds', t + HOUR)), ups(20, { wind: 0 }, done(flown, 'clouds', t + HOUR))], [4, false, true]);
});

test('one who is old buries a box, once, and somebody of a later generation comes upon it', () => {
  const old = who({ stage: 'elder' });
  assert.ok(!can(env(), who()).includes('box'), 'one that is not old has nothing to bury yet');
  let is = ['clouds', 'swings', 'clouds', 'boats', 'swings', 'clouds', 'shadow', 'cart'].reduce((was, what, n) => done(was, what, T0 - 40 * DAY + n * DAY), DO.none());
  // It finishes its cart first.
  assert.ok(!can(env(), old, is).includes('box'));
  is = [1, 2, 3].reduce((was, n) => done(was, 'cart', T0 - 20 * DAY + n * DAY), is);
  assert.ok(can(env(), old, is).includes('box'));
  is = done(is, 'box', T0, { w: old });
  assert.deepStrictEqual(is.big.box, { by: 1, on: dayOf(T0), step: 1, did: ['clouds', 'swings', 'boats'], found: null });
  assert.deepStrictEqual(is.left.filter(({ what }) => what === 'box'), [], 'one sees where it is, and not what is in it');
  assert.ok(!can(env(), old, is, T0 + 9 * DAY).includes('box'), 'one box is enough');
  assert.deepStrictEqual(DO.standing(is).find(({ what }) => what === 'box'), { what: 'box', step: 1, by: 1, unopened: true });
  // The next one has to have been there for some days, and be out of its shell.
  const young = { generation: 2, days: 6, stage: 'fledgling' };
  is = done(is, 'clouds', T0 + 48 * DAY, { w: young });
  assert.ok(!can(env(), who({ ...young, days: 5 }), is, T0 + 50 * DAY).includes('box'));
  assert.ok(!can(env(), who({ ...young, stage: 'hatchling' }), is, T0 + 50 * DAY).includes('box'));
  assert.ok(can(env(), who(young), is, T0 + 50 * DAY).includes('box'));
  assert.ok(DO.isFinding(is, 2) && !DO.isFinding(is, 1));
  const found = done(is, 'box', T0 + 50 * DAY, { w: young });
  assert.deepStrictEqual(found.big.box, { ...is.big.box, found: { by: 2, on: dayOf(T0 + 50 * DAY) } });
  assert.deepStrictEqual(DO.lying(found).at(-1), { what: 'box', at: T0 + 50 * DAY + 20 * MIN, day: dayOf(T0 + 50 * DAY), spot: 0, did: ['clouds', 'swings', 'boats'], by: 1 });
  assert.ok(!can(env(), who({ ...young, days: 60 }), found, T0 + 60 * DAY).includes('box'), 'there is nothing more to be found');
  // And once it is old itself it buries one, too: what it has done, and not what the one before it did.
  const third = done(done(found, 'tea', T0 + 70 * DAY, { w: young, e: env({ look: 'winter', snowman: { spot: 0 } }) }), 'box', T0 + 90 * DAY, { w: { generation: 2, stage: 'elder', days: 80 } });
  assert.deepStrictEqual([third.big.box.by, third.big.box.did, third.big.box.found], [2, ['clouds', 'tea'], null]);
});

test('one who is old already may come upon a box as well, and then bury one, whoever has buried the last', () => {
  const box = { by: 1, on: dayOf(T0 - 100 * DAY), step: 1, did: ['clouds'], found: null };
  const is = { ...DO.none(), big: { ...DO.none().big, box } };
  const old = (days, generation = 3) => who({ generation, stage: 'elder', days });
  assert.ok(!can(env(), old(5), is).includes('box'), 'not before it has been there for some days');
  assert.ok(can(env(), old(6), is).includes('box'));
  assert.ok(DO.isFinding(is, 3));
  const found = done(is, 'box', T0, { w: old(6) });
  assert.deepStrictEqual(found.big.box, { ...box, found: { by: 3, on: dayOf(T0) } });
  // What it has found it has found: now it is its turn, and only once. First of all the letter lies there for as long as such a thing does.
  const later = done(found, 'clouds', T0 + DAY, { w: old(7) });
  for (const [days, may] of [[0, false], [2, false], [3, true]]) {
    assert.strictEqual(can(env(), old(6 + days), later, T0 + days * DAY + 3 * HOUR).includes('box'), may, `${days}`);
    assert.strictEqual(DO.clears(later, env(), dayOf(T0 + days * DAY)).left.some(({ what }) => what === 'box'), !may, `${days}`);
  }
  const own = done(later, 'box', T0 + 3 * DAY, { w: old(9) });
  assert.deepStrictEqual([own.big.box.by, own.big.box.found], [3, null]);
  assert.ok(!can(env(), old(30), done(own, 'clouds', T0 + 4 * DAY, { w: old(10) }), T0 + 20 * DAY).includes('box'));
  // One that a later one has found is no reason for it not to bury its own.
  const by = done({ ...is, big: { ...is.big, box: { ...box, by: 2, found: { by: 2, on: dayOf(T0) } } } }, 'clouds', T0, { w: old(6) });
  assert.ok(can(env(), old(9), by, T0 + 3 * DAY).includes('box'));
});

test('what it did on a day it writes down in words of its own', () => {
  const name = (n) => ({ 1: 'Pip' })[n] || null;
  const says = (is, t) => DO.didOn(is, dayOf(t), dayOf, name);
  let is = ['clouds', 'swings', 'boats', 'shadow', 'books'].reduce((was, what, n) => done(was, what, T0 + n * HOUR), DO.none());
  is = done(is, 'cart', T0 + 6 * HOUR);
  const said = says(is, T0);
  assert.strictEqual(said.length, 4);
  assert.strictEqual(said[0], 'I began to build a cart.');
  assert.deepStrictEqual(says(is, T0 + DAY), []);
  is = done(is, 'cart', T0 + DAY);
  assert.deepStrictEqual(says(is, T0 + DAY), ['I tried my cart, and it lost a wheel.']);
  const boxed = done(is, 'box', T0 + 2 * DAY);
  assert.deepStrictEqual(says(boxed, T0 + 2 * DAY), ['I buried a box beside the oak, with a letter in it for whoever comes after me.']);
  assert.deepStrictEqual(says(done(boxed, 'box', T0 + 9 * DAY, { w: who({ generation: 2 }) }), T0 + 9 * DAY), ['I found a box in the ground. Pip had buried it for me, with a letter in it.']);
  // Nothing of ours is in what it says: it lives there.
  const all = DO.WHAT.flatMap((what) => says(done(DO.none(), what, T0, { e: env({ snowman: { spot: 0 } }) }), T0));
  assert.strictEqual(all.length, DO.WHAT.length);
  for (const line of all) assert.doesNotMatch(line, /server|session|window|app|person|screen|pixel|buddy/i);
});

test('what it has done is kept, and of a file that makes no sense only that is new which does not', () => {
  const now = Date.UTC(2027, 5, 12, 10);
  const hatched = S.hatch(S.freshState({ now: T0 - 40 * DAY, seed: SEED }), { client: 'desktop', now: T0 - 40 * DAY, tz: 'UTC', serverZone: 'UTC' }).state;
  const doings = DO.begins(SEED, done(done(DO.none(), 'cart', T0), 'clouds', T0 + DAY), 'boats', env(), { now, generation: 1 });
  const back = (raw) => { const repairs = []; const { doings: is } = S.normalize(JSON.parse(JSON.stringify({ ...hatched, doings: raw })), { now, repairs }); return [is, repairs.join()]; };
  assert.deepStrictEqual(back(doings), [doings, '']);
  // Of before there was any of that.
  assert.deepStrictEqual(back(undefined), [DO.none(), '']);
  const bad = { now: { what: 'flies' }, last: { swings: 'x' }, left: [{ what: 'swings', at: 1, day: '2027-06-01', spot: 0 }], big: { cart: { by: 1, on: '2027-06-01', step: 9 }, balloon: null, box: null }, often: [], of: -1, seq: 1.5, over: null };
  for (const [part, value] of Object.entries(bad)) {
    const [is, lost] = back({ ...doings, [part]: value });
    assert.deepStrictEqual(is, { ...doings, [part]: DO.none()[part] }, part);
    assert.match(lost, new RegExp(`doings\\.${part}`));
  }
});

test('of each of the large things, and of each line of what it has done and left, only that is lost which makes no sense', () => {
  const now = Date.UTC(2027, 5, 12, 10);
  const hatched = S.hatch(S.freshState({ now: T0 - 40 * DAY, seed: SEED }), { client: 'desktop', now: T0 - 40 * DAY, tz: 'UTC', serverZone: 'UTC' }).state;
  const [cart, balloon] = [{ by: 1, on: '2027-06-01', step: 4 }, { by: 1, on: '2027-06-08', step: 2 }];
  const [heap, lay] = [{ what: 'leaves', at: T0, day: dayOf(T0), spot: 0 }, { what: 'clouds', at: T0 + HOUR, day: dayOf(T0), spot: 0 }];
  const doings = { ...DO.none(), seq: 9, over: T0, of: 1, big: { cart, balloon, box: null }, last: { swings: T0, clouds: T0 + HOUR }, often: { swings: 3, clouds: 1 }, left: [heap, lay] };
  const file = (is) => JSON.parse(JSON.stringify({ ...hatched, doings: is }));
  const read = (is, copy) => { const repairs = []; const out = S.normalize(file(is), { now, repairs, spare: copy ? S.normalize(file(copy), { now }) : null }); return [out.doings, repairs.join().match(/doings\.[\w.]+/g)]; };
  for (const [name, bad, is] of [
    ['big.cart', { big: { ...doings.big, cart: { ...cart, step: 9 } } }, { big: { ...doings.big, cart: null } }],
    ['big.box', { big: { ...doings.big, box: { by: 1 } } }, {}],
    ['last', { last: { ...doings.last, swings: 'x' } }, { last: { clouds: T0 + HOUR } }],
    ['last', { last: { ...doings.last, flies: T0 } }, {}],
    ['often', { often: { ...doings.often, clouds: -1 } }, { often: { swings: 3 } }],
    ['left', { left: [heap, { ...lay, spot: 7 }] }, { left: [heap] }],
  ]) {
    const [got, lost] = read({ ...doings, ...bad });
    assert.deepStrictEqual(got, { ...doings, ...is }, name);
    assert.deepStrictEqual(lost, [`doings.${name}`]);
  }
  // What the copy has of that is put back, and all else is as it is here and not as it was there.
  const copy = { ...doings, big: { ...doings.big, balloon: { ...balloon, step: 1 } }, last: { swings: T0 - DAY, clouds: T0 - DAY } };
  const [back] = read({ ...doings, big: { ...doings.big, cart: 7 }, last: { ...doings.last, swings: 'x' } }, copy);
  assert.deepStrictEqual([back.big, back.last], [doings.big, { swings: T0 - DAY, clouds: T0 + HOUR }]);
});

test('a clock that was ahead has it do nothing that is still to come', () => {
  const ahead = T0 + 300 * DAY;
  const is = DO.begins(SEED, done(done(DO.none(), 'cart', ahead), 'clouds', ahead + HOUR), 'boats', env(), { now: ahead + 2 * HOUR, generation: 1 });
  const right = DO.rightOn(is, dayOf(T0), T0);
  assert.strictEqual(right.now, null);
  assert.ok([right.over, ...Object.values(right.last), ...right.left.map((x) => x.at)].every((at) => at <= T0));
  assert.deepStrictEqual([right.left.map((x) => x.day), right.big.cart.on], [[dayOf(T0)], dayOf(T0)]);
  assert.ok(can(env(), who(), right, T0 + DAY).includes('cart'), 'tomorrow it goes on with its cart');
  const fine = done(DO.none(), 'clouds', T0 - HOUR);
  assert.strictEqual(DO.rightOn(fine, dayOf(T0), T0), fine);
});
