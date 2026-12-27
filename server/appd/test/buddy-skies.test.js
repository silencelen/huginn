'use strict';
// The weather of the town over the garden: what is kept of it and for how long, how the land looks by that, what the buddy does because
// of it, and what of all that reaches a client. That a town is asked, and when, is in buddy-weather.test.js; the pictures are looked at
// in buddy-rains.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const SK = require('../lib/buddy/skies');
const S = require('../lib/buddy/state');
const B = require('../lib/buddy/builds');
const G = require('../lib/buddy/garden');
const OUT = require('../lib/buddy/outing');
const MIND = require('../lib/buddy/mind');
const N = require('../lib/buddy/nature');
const { genomeFromSeed } = require('../lib/buddy/genome');
const { REAL, TROUBLES } = require('../lib/buddy/sky');
const { looksOut, partsOf } = require('../lib/buddy/rooms');
const { MIN, DAY, GROWN, USAGE, scratch, file, fakeTalker, timed, plan } = require('./fixtures/buddy-rig');
const { works } = require('./fixtures/buddy-works');
const { SEED, OSLO, TEN, DAY_1, says, RAINS, WHITE, inOslo, run } = require('./fixtures/buddy-oslo');

const HOUR = 60 * MIN;
const OF = '59.91 10.75';
/** What is kept when all of this was said one after the other, each so many minutes after ten. */
const after = (...all) => all.reduce((was, [minute, is]) => SK.heard(was, { of: OF, now: TEN + minute * MIN, is }), null);
const knownAt = (kept, minute = 0) => SK.known(kept, OF, TEN + minute * MIN);
const NOBODY = SK.known(null, OF, TEN);

// ---- what is kept, and how it looks -------------------------------------------------------------------------------------------------

test('what is in the air counts for three hours, and what lies on the ground for three days', () => {
  const kept = after([0, says({ falls: 'snow', much: 2, clouds: 3, sun: false, lies: true, ices: true })]);
  const at = (hours, season) => { const over = knownAt(kept, hours * 60); return [SK.weatherOf(over), SK.lookOf(season, over), SK.hasIce(over, season)]; };
  assert.deepStrictEqual([0, 2.9, 3, 71, 72].map((h) => at(h, 'autumn')), [['snow', 'winter', true], ['snow', 'winter', true], [null, 'winter', true], [null, 'winter', true], [null, 'autumn', false]]);
  // Nothing is known of another town, nor where none is set, nor from a clock that was ahead by more than a moment.
  for (const none of [SK.known(kept, '1 2', TEN), SK.known(kept, null, TEN), SK.known(null, OF, TEN), knownAt(kept, -5)]) assert.deepStrictEqual(none, { told: null, air: null });
  assert.notStrictEqual(knownAt(kept, -4).air, null);
});

test('a winter is white while snow lies there, and brown without; and where nobody says so it is as every winter was', () => {
  const [white, dry] = [WHITE, says()].map((is) => knownAt(after([0, is])));
  const seasons = ['spring', 'summer', 'autumn', 'winter'];
  assert.deepStrictEqual(seasons.map((s) => SK.lookOf(s, dry)), ['spring', 'summer', 'autumn', 'bare']);
  assert.deepStrictEqual(seasons.map((s) => SK.lookOf(s, white)), ['winter', 'winter', 'winter', 'winter']);
  assert.deepStrictEqual(seasons.map((s) => SK.lookOf(s, NOBODY)), seasons);
});

test('whatever it is like in the town, over the garden it is never a storm with lightning, nor a fog one gets lost in: those are of the server', () => {
  const all = [null, 'rain', 'snow'].flatMap((falls) => [false, true].flatMap((thunder) => [false, true].flatMap((fog) => [false, true].flatMap((sun) => [0, 1, 2, 3].map((clouds) => says({ falls, thunder, fog, sun, clouds }))))));
  const seen = new Set(all.map((is) => SK.weatherOf(knownAt(after([0, is])))));
  assert.deepStrictEqual([...seen].sort(), [...REAL, null].sort());
  for (const trouble of TROUBLES) assert.ok(!seen.has(trouble));
  const of = (more) => SK.weatherOf(knownAt(after([0, says(more)])));
  assert.deepStrictEqual([
    of({ falls: 'rain', thunder: true, much: 2, sun: false, clouds: 3 }), of({ falls: 'rain', clouds: 2 }), of({ falls: 'snow', sun: true }), of({ fog: true, clouds: 3 }), of({ clouds: 3, sun: false }), of({ clouds: 2 }), of({}),
  ], ['rain', 'shower', 'snow', 'mist', 'grey', null, null]);
});

test('ice comes later than the cold and goes later than it: in between it is as it was', () => {
  const ices = (...all) => after(...all.map((is, i) => [i * 30, says(is)])).ices;
  assert.deepStrictEqual([ices({ ices: true }), ices({ ices: true }, { ices: null }), ices({ ices: true }, { ices: null }, { ices: false }, { ices: null })], [true, true, false]);
  // Of a town nobody knew anything about there is some if snow lies there.
  assert.deepStrictEqual([ices({ ices: null }), ices({ ices: null, lies: true })], [false, true]);
});

test('a garden with as much snow as makes it just white stays so while there is some of it', () => {
  const lies = (...all) => after(...all.map((is, i) => [i * 30, says(is)])).is.lies;
  assert.deepStrictEqual([lies({ lies: true }, { lies: null }), lies({ lies: false }, { lies: null }), lies({ lies: true }, { lies: null }, { lies: false }, { lies: null }), lies({ lies: null })], [true, false, false, false]);
});

test('after the rain there is water in the grass for two hours, and a rainbow while the sun is out', () => {
  // It rains, and half an hour later that has been over for a quarter of an hour.
  const kept = after([0, RAINS], [30, says({ rained: 15 })]);
  const seen = (minute, o = {}, of = kept) => { const { pools = false, bow = false } = SK.seenIn(knownAt(of, minute), { now: TEN + minute * MIN, ...o }); return [pools, bow]; };
  assert.deepStrictEqual([30, 74, 75, 134, 135].map((m) => seen(m)), [[true, true], [true, true], [true, false], [true, false], [false, false]]);
  assert.deepStrictEqual([seen(30, { dark: true }), seen(30, { trouble: true })], [[true, false], [true, false]]);
  assert.deepStrictEqual(seen(30, {}, after([0, RAINS], [30, says({ rained: 15, sun: false, clouds: 3 })])), [true, false], 'without the sun there is none');
  assert.deepStrictEqual(seen(30, {}, after([0, RAINS], [30, says({ rained: 15, lies: true })])), [false, false], 'and on snow there is no water');
  // Out of a cloud with the sun beside it.
  assert.deepStrictEqual([seen(0, {}, after([0, RAINS])), seen(0, {}, after([0, says({ falls: 'rain', rained: 0, clouds: 2 })]))], [[true, false], [true, true]]);
  // How much falls, and how many clouds there are, is said only while somebody knows it.
  assert.deepStrictEqual(SK.seenIn(knownAt(after([0, RAINS])), { now: TEN }), { flakes: false, ices: false, clouds: 2, much: 1, pools: true });
  assert.deepStrictEqual(SK.seenIn(knownAt(kept, 240), { now: TEN + 240 * MIN }), { flakes: false, ices: false });
  assert.deepStrictEqual(SK.seenIn(NOBODY, { now: TEN }), {});
});

test('of what is kept nothing is taken from a file that makes no sense, and all else in that stays', () => {
  const st = S.hatch(S.freshState({ now: TEN, seed: SEED }), { client: 'desktop', now: TEN, tz: 'UTC', serverZone: 'UTC' }).state;
  const [weather, snowman] = [after([0, RAINS], [30, says({ rained: 15 })]), { by: 1, on: '2027-01-20', at: TEN, spot: 2, melts: null, rests: null }];
  const read = (more) => { const s = S.normalize({ ...st, ...more }, { now: TEN + DAY }); return s.state || s; };
  const both = read({ weather, snowman });
  assert.deepStrictEqual([both.weather, both.snowman, both.hatch], [weather, snowman, st.hatch]);
  const { of, ...without } = weather;
  for (const broken of [7, 'rain', [], without, { ...weather, at: 'now' }, { ...weather, is: { ...weather.is, falls: 'frogs' } }, { ...weather, is: { ...weather.is, clouds: 9 } }, { ...weather, is: null }, { ...weather, dry: -1 }]) {
    const s = read({ weather: broken, snowman });
    assert.deepStrictEqual([s.weather, s.snowman, s.family.length], [null, snowman, 1], JSON.stringify(broken));
  }
  for (const broken of [7, { ...snowman, spot: 3 }, { ...snowman, by: 'me' }, { ...snowman, on: 'today' }, { ...snowman, melts: 5 }]) assert.deepStrictEqual([read({ snowman: broken, weather }).snowman, read({ snowman: broken, weather }).weather], [null, weather], JSON.stringify(broken));
  assert.deepStrictEqual([read({}).weather, read({}).snowman], [null, null]);
});

// ---- what it does because of that ----------------------------------------------------------------------------------------------------

/** Whoever lives in Oslo is a bold one. */
const BORN = genomeFromSeed(SEED);
const SHY = { ...BORN, personality: { ...BORN.personality, 'bold-shy': 5 } };
const at = (o) => SK.isAt(SEED, { genome: BORN, now: TEN, day: DAY_1, minute: 600, look: 'bare', window: true, ...o });
/** How long it is at [what], from the first minute after ten to the last, with this kept. */
function while_(what, kept, o = {}, from = 0) {
  const all = Array.from({ length: 300 }, (_, i) => from + i).filter((m) => at({ over: knownAt(kept, m), now: TEN + m * MIN, minute: 600 + m, ...o }) === what);
  return all.length ? [all[0], all.at(-1)] : null;
}

test('once the rain is over it jumps into the puddles, for as long as they are new', () => {
  const kept = after([0, RAINS], [30, says({ rained: 15 })]);
  assert.deepStrictEqual(while_('splashes', kept, {}, 30), [30, 54]);
  assert.strictEqual(at({ over: knownAt(kept, 30), now: TEN + 30 * MIN, dark: true }), null);
  // Told once more that it is over, it is over since then all the same. After the next rain it goes on.
  assert.deepStrictEqual(while_('splashes', SK.heard(kept, { of: OF, now: TEN + 60 * MIN, is: says({ rained: 45 }) }), {}, 60), null);
  const again = [[60, RAINS], [90, says({ rained: 0 })]].reduce((was, [m, is]) => SK.heard(was, { of: OF, now: TEN + m * MIN, is }), kept);
  assert.deepStrictEqual(while_('splashes', again, {}, 90), [90, 114]);
  // Nobody has looked for hours: that it has rained is long ago, whatever was known last.
  assert.strictEqual(while_('splashes', after([0, RAINS], [200, says()]), {}, 200), null);
});

test('what it does in the rain is dealt for that rain, by its nature, and not for the minute in which somebody looks', () => {
  const does = new Set();
  for (let i = 0; i < 60; i++) {
    const kept = after([i, RAINS], [i + 30, RAINS], [i + 60, RAINS]);
    assert.strictEqual(kept.since, TEN + i * MIN, 'that is one rain');
    for (const genome of [BORN, SHY]) for (const m of [60, 79, 90, 140]) for (const window of [true, false]) {
      const [now, dark] = [TEN + (i + m) * MIN, m > 100];
      const what = at({ genome, over: knownAt(kept, i + m), now, dark, window });
      assert.strictEqual(what, N.inRain(SEED, genome, { since: kept.since, now, dark, window }));
      does.add(what);
    }
  }
  assert.deepStrictEqual(does, new Set([null, 'watches', 'shelters', 'splashes'].filter((what) => does.has(what))));
  assert.strictEqual(does.size, 4);
  assert.strictEqual(after([0, RAINS], [120, RAINS]).since, TEN + 120 * MIN, 'two hours later it is another one');
});

test('where there is ice it skates once a day, by day, for forty minutes; without a town that is on some days of winter', () => {
  const iced = knownAt(after([0, says({ ices: true })]));
  const days = Array.from({ length: 90 }, (_, n) => OUT.dayAfter('2027-01-01', n));
  const on = (day, o) => Array.from({ length: 1440 }, (_, minute) => minute).filter((minute) => at({ day, minute, ...o }) === 'skates');
  for (const day of days.slice(0, 20)) {
    const all = on(day, { over: iced });
    assert.deepStrictEqual([all.length, all.at(-1) - all[0]], [40, 39], day);
    assert.ok(all[0] >= 9 * 60 + 30 && all.at(-1) < 15 * 60 + 40, `${day}: ${all[0]}`);
    assert.deepStrictEqual([on(day, { over: iced, dark: true }), on(day, { over: knownAt(after([0, says()])) })], [[], []]);
  }
  assert.deepStrictEqual(on(days[0], { over: knownAt(after([0, says({ falls: 'snow', ices: true, lies: true })])) }), [], 'not while it snows');
  const by = (look) => days.filter((day) => SK.skatesOn(SEED, day, 3) && on(day, { over: NOBODY, look }).length).length;
  assert.ok(by('winter') > 18 && by('winter') < 45, `${by('winter')} days of 90`);
  assert.strictEqual(by('spring') + by('autumn'), 0);
});

test('its snowman takes it three quarters of an hour, stands while the snow lies, and is gone two days after that', () => {
  const its = { by: 1, on: DAY_1, at: TEN, spot: 0, melts: null };
  const [stage, seen] = [(m) => SK.buildsSnowman(its, TEN + m * MIN), (m, day = DAY_1, melts = null) => SK.snowmanSeen({ ...its, melts }, TEN + m * MIN, day)];
  assert.deepStrictEqual([-1, 0, 10, 11, 22, 33, 43, 44].map(stage), [null, 0, 0, 1, 2, 3, 3, null]);
  assert.deepStrictEqual([0, 10, 11, 22, 33, 43, 44, 500].map((m) => seen(m)), [null, null, 1, 2, 3, 3, 4, 4]);
  const later = (n) => OUT.dayAfter(DAY_1, n);
  assert.deepStrictEqual([0, 1, 2].map((n) => [seen(9_000, later(5 + n), later(5)), SK.isGone({ ...its, melts: later(5) }, later(5 + n), TEN + 9_000 * MIN)]), [[5, false], [6, false], [null, true]]);
  assert.strictEqual(SK.snowmanSeen(null, TEN, DAY_1), null);
  // By day, with its person there: from the afternoon on without them.
  const time = (hour, minute, there) => SK.isTimeForSnowman(hour * 60 + minute, there);
  assert.deepStrictEqual([time(8, 59, true), time(9, 0, true), time(9, 0, false), time(14, 29, false), time(14, 30, false), time(15, 59, true), time(16, 0, true)], [false, true, false, false, true, true, false]);
  // Its card says whose it is where that is somebody else by now.
  const card = (m, o = {}) => SK.snowmanView(its, { now: TEN + m * MIN, today: DAY_1, living: 1, nameOf: () => 'Pip', ...o });
  assert.deepStrictEqual([card(5), card(15), card(60), card(60, { living: 2 })], [null, { id: 'snowman', name: 'Its snowman', says: 'It is still at it.' }, { id: 'snowman', name: 'Its snowman', says: 'It has stood there since 20 January.' }, { id: 'snowman', name: 'Its snowman', says: 'It has stood there since 20 January. Pip built it.' }]);
  assert.strictEqual(SK.snowmanView({ ...its, rests: TEN + 15 * MIN }, { now: TEN + DAY, today: '2027-01-21', living: 1, nameOf: String }).says, 'It is not done yet.');
  assert.strictEqual(SK.snowmanView({ ...its, melts: DAY_1 }, { now: TEN + DAY, today: DAY_1, living: 1, nameOf: String }).says, 'The snow melts, and so does this.');
});

test('it goes on with its snowman only while it is at it, and what it has only begun with is gone with the snow', () => {
  const its = { by: 1, on: DAY_1, at: TEN, spot: 0, melts: null, rests: null };
  const m = (minutes) => TEN + minutes * MIN;
  // After a quarter of an hour something else comes up, for three hours.
  const left = SK.keepsSnowman(its, false, m(15));
  assert.deepStrictEqual([left.rests, SK.keepsSnowman(left, false, m(100))], [m(15), left]);
  assert.deepStrictEqual([20, 200].map((at) => [SK.buildsSnowman(left, m(at)), SK.snowmanSeen(left, m(at), DAY_1)]), [[1, 1], [1, 1]]);
  const on = SK.keepsSnowman(left, true, m(195));
  assert.deepStrictEqual([on.rests, SK.keepsSnowman(on, true, m(200)), SK.buildsSnowman(on, m(195)), SK.buildsSnowman(on, m(195 + 28)), SK.buildsSnowman(on, m(195 + 29))], [null, on, 1, 3, null]);
  // One that is done stands there, whatever it does.
  assert.strictEqual(SK.keepsSnowman(its, false, m(60)), its);
  // With new snow it melts no more. One that was hardly begun is gone at once.
  assert.deepStrictEqual(SK.keepsSnowman({ ...its, melts: DAY_1 }, false, m(600)), its);
  const none = { ...left, melts: DAY_1 };
  assert.deepStrictEqual([SK.snowmanSeen(none, m(300), DAY_1), SK.isGone(none, DAY_1, m(300)), SK.isGone({ ...its, melts: DAY_1 }, DAY_1, m(300))], [null, true, false]);
  assert.strictEqual(at({ over: knownAt(after([0, says()])), snowman: none, now: m(16) }), null);
});

test('what a clock that was ahead has written of its snowman and of its rockets is put right', () => {
  const st = S.hatch(S.freshState({ now: TEN, seed: SEED }), { client: 'desktop', now: TEN, tz: 'UTC', serverZone: 'UTC' }).state;
  const [ahead, then] = ['2027-03-21', TEN + 60 * DAY];
  const wrong = { ...st, snowman: { by: 1, on: ahead, at: then, spot: 0, melts: null, rests: null }, rockets: { day: ahead, long: ahead, lit: ahead, why: 'day', many: 0, asked: then } };
  const right = S.daysRight(wrong, DAY_1, TEN);
  assert.deepStrictEqual(right.rockets, { day: DAY_1, long: DAY_1, lit: DAY_1, why: 'day', many: 0, asked: TEN });
  assert.deepStrictEqual([right.snowman.on, SK.snowmanSeen(right.snowman, TEN, DAY_1), right.snowman.at < TEN], [DAY_1, 4, true]);
  assert.strictEqual(S.daysRight(right, DAY_1, TEN), right, 'and that once');
  // Where its person has just come from it can be a day later.
  const tomorrow = { ...wrong, snowman: null, rockets: { ...right.rockets, day: '2027-01-21' } };
  assert.strictEqual(S.daysRight(tomorrow, DAY_1, TEN), tomorrow);
});

// ---- on a server --------------------------------------------------------------------------------------------------------------------


test('the garden looks as it does in the town, by day and by night, and as it always did where none is set', async () => {
  const w = await inOslo();
  try {
    const looks = async () => { const [{ season, weather, night, key }, g, small] = [(await w.sheet('garden')).body, await w.garden(), (await w.sheet('meadow')).body]; assert.deepStrictEqual([g.sheets.garden, small.season, small.weather], [key, season, weather]); return [season, weather, night]; };
    assert.deepStrictEqual(await looks(), ['bare', null, false]);
    await w.turns({ falls: 'rain', much: 2, sun: false, clouds: 3, rained: 0 }); assert.deepStrictEqual(await looks(), ['bare', 'rain', false]);
    await w.turns({ falls: 'rain', much: 0, clouds: 2, rained: 0 }); assert.deepStrictEqual(await looks(), ['bare', 'shower', false]);
    await w.turns({ falls: 'snow', much: 1, sun: false, clouds: 3, lies: true, ices: true }); assert.deepStrictEqual(await looks(), ['winter', 'snow', false]);
    await w.turns({ fog: true, lies: true, ices: true, sun: false, clouds: 3 }); assert.deepStrictEqual(await looks(), ['winter', 'mist', false]);
    await w.turns({ clouds: 3, sun: false }); assert.deepStrictEqual(await looks(), ['bare', 'grey', false]);
    w.to(Date.UTC(2027, 0, 20, 17)); await w.buddy(); await w.hub.settle(); assert.deepStrictEqual(await looks(), ['bare', 'grey', true]);
    await w.call('POST', '/v1/buddy/settings', { place: null }); assert.deepStrictEqual((await looks()).slice(0, 2), ['winter', null]);
  } finally { await w.close(); }
});

test('in the rain it has its umbrella over it, on the grass and in the small picture; when that is over it has none', run({ is: RAINS }, async (w) => {
  const { over, busy } = await w.garden();
  const { status, body } = await w.sheet('over');
  assert.deepStrictEqual([status, over.sheet, busy], [200, body.key, null]);
  assert.ok(over.at.every(Number.isInteger) && body.clips.now.length > 0 && body.clips.walk.length > 1);
  // In the small one it is painted behind it: those are its colours, over where its head is.
  const colours = new Set(Object.values(body.palette));
  const seen = async () => { const { palette, rows, stand, feet } = (await w.sheet('meadow')).body; let n = 0; for (let y = feet - 34; y < feet - 12; y++) for (let x = stand - 14; x < stand + 14; x++) if (colours.has(palette[rows[y][x]])) n++; return n; };
  assert.ok(await seen() > 80, `${await seen()}`);
  await w.turns({});
  assert.deepStrictEqual([(await w.garden()).over, (await w.sheet('over')).status], [null, 404]);
  assert.ok(await seen() < 10, `${await seen()}`);
}));

/** The first minute from ten on at which a rain begins in which it does this at first. */
const rainFrom = (what, genome = BORN) => { for (let m = 0; ; m++) if (at({ genome, over: knownAt(after([m, RAINS]), m), now: TEN + m * MIN }) === what) return TEN + m * MIN; };

test('some rains it watches from a window of the library: dry, and with a cloud over its head', run({ start: rainFrom('watches'), is: RAINS, houses: ['library'] }, async (w) => {
  const { busy, over } = await w.garden();
  const { room, at: [x, y] } = looksOut(partsOf('library', w.hub.works().works.filter(({ building }) => building === 'library')));
  assert.deepStrictEqual([busy.does, busy.inside, over, (await w.sheet('over')).status, (await w.buddy()).busy.does], ['watches', { room, at: [x, y], thinks: 'sun' }, null, 404, 'watches']);
  assert.strictEqual((await w.sheet(`thought&id=${busy.inside.thinks}`)).status, 200);
  // Its place on the grass is before that house, for whoever has no picture of a room.
  const door = (await w.sheet('garden')).body.places.find((q) => q.house === 'library').door;
  assert.ok(Math.abs(busy.at[0] - door[0]) < 40, `${busy.at} and ${door}`);
  // The small picture is the room.
  const inside = (await w.sheet('meadow')).body;
  assert.deepStrictEqual(inside.air, []);
  const did = () => w.st().builds.did.some(({ what, day }) => what === 'watches' && day === DAY_1);
  await w.later(4);
  assert.ok(!did(), 'what it has been at for a minute or two is nothing to tell of');
  await w.later(6);
  assert.ok(did(), 'and after some more it remembers that');
  // Somebody waits for an answer: then it is out there, with its umbrella.
  w.look({ name: 'a', state: 'attention', stateSince: Math.floor(w.now() / 1000) - 5 });
  const [waits, small] = [await w.garden(), (await w.sheet('meadow')).body];
  assert.ok(waits.busy === null && waits.over !== null && small.air.length > 0);
}));

test('in other rains it is outside with its umbrella, or without one in the puddles; and a shy one sits under the oak', async () => {
  const seen = async (what, o = {}, genome = BORN) => {
    const w = await inOslo({ start: rainFrom(what, genome), is: RAINS, houses: ['library'], ...o });
    try {
      const { busy, over, stand } = await w.garden();
      const { mood } = (await w.buddy()).buddy;
      const land = (await w.sheet('garden')).body;
      const small = (await w.sheet('meadow')).body;
      await w.later(10);
      return { busy, over, stand, mood, small, off: land.wide - G.LAND.wide, did: w.st().builds.did.map(({ what: did }) => did) };
    } finally { await w.close(); }
  };
  const out = await seen(null);
  assert.ok(out.busy === null && out.over !== null);
  const wet = await seen('splashes');
  assert.deepStrictEqual([wet.busy.does, wet.over, wet.busy.inside], ['splashes', null, undefined]);
  const shy = await seen('shelters', { nature: { 'bold-shy': 5 } }, SHY);
  assert.deepStrictEqual([shy.busy.does, shy.over, shy.busy.inside, shy.mood.pose, shy.did], ['shelters', null, undefined, 'idle', ['shelters']]);
  assert.deepStrictEqual(shy.busy.at, [G.UNDER_THE_OAK[0] + shy.off, G.UNDER_THE_OAK[1]]);
  assert.ok(shy.small.air.length > 0, 'it is no room it is in');
});

test('as soon as it has stopped it jumps into the puddles, and there is a rainbow; the drops that fell into them are gone', run({ start: rainFrom(null), is: RAINS, houses: ['library'] }, async (w) => {
  const moves = async () => (await w.garden()).moving.filter(({ id }) => id === 'rings').length;
  assert.ok(await moves() > 3, 'drops fall into them');
  const wet = (await w.sheet('garden')).body;
  await w.turns({});
  const { busy, over } = await w.garden();
  assert.deepStrictEqual([busy.does, over, await moves()], ['splashes', null, 0]);
  const [splash] = busy.things.filter(({ id }) => id === 'splash');
  assert.ok(splash.rides.length > 2 && busy.way.length > 6);
  assert.deepStrictEqual([(await w.sheet('outside&id=splash')).status, (await w.sheet('outside&id=umbrella')).status], [200, 404]);
  const dry = (await w.sheet('garden')).body;
  assert.ok(wet.weather === 'rain' && dry.weather === null && wet.key !== dry.key);
  await w.later(30);
  assert.notStrictEqual(((await w.garden()).busy || {}).does, 'splashes');
  assert.deepStrictEqual(w.st().builds.did.filter(({ what }) => what === 'splashes').length, 1);
}));

test('where snow lies it builds a snowman while its person is there, which stands until that melts, and with new snow another one', run({ is: WHITE }, async (w) => {
  const first = await w.garden();
  assert.deepStrictEqual([first.busy.does, first.builds.filter(({ id }) => id === 'snowman')], ['snowman', []]);
  const { spot, on } = w.st().snowman;
  assert.deepStrictEqual([spot, on], [0, DAY_1], 'in the first place, with nothing brought home there');
  // One sees it grow, and the buddy with a ball of snow that it rolls to that.
  const stages = new Set();
  const placesOf = async () => (await w.sheet('garden')).body.places.filter((q) => q.build === 'snowman');
  for (let i = 0; i < 4; i++) {
    const { busy } = await w.garden();
    assert.strictEqual(busy.does, 'snowman');
    if (i < 3) assert.ok(busy.things.some(({ id }) => id === 'snowball'), `${i}`);
    stages.add((await placesOf()).map((q) => q.tall).join());
    await w.later(11);
  }
  assert.strictEqual(stages.size, 4);
  const [snowman] = await placesOf();
  assert.ok(snowman.tall > 24);
  const { busy, builds } = await w.garden();
  assert.notStrictEqual((busy || {}).does, 'snowman');
  assert.deepStrictEqual(builds.filter(({ id }) => id === 'snowman'), [{ id: 'snowman', name: 'Its snowman', says: 'It has stood there since 20 January.' }]);
  assert.ok(w.st().builds.did.some(({ what }) => what === 'snowman'));
  // Rain and warmth: it gets smaller, and is gone in the end.
  const tall = async () => ((await placesOf())[0] || { tall: 0 }).tall;
  await w.turns({});
  const melts = [await tall()];
  for (let n = 0; n < 2; n++) { w.to(TEN + (n + 1) * DAY); await w.buddy(); await w.hub.settle(); await w.garden(); await w.tick(); melts.push(await tall()); }
  assert.ok(melts[0] < snowman.tall && melts[1] < melts[0] && melts[2] === 0, `${snowman.tall}: ${melts}`);
  assert.strictEqual(w.st().snowman, null);
  // As soon as it has done what it builds that morning.
  await w.turns(WHITE); for (let i = 0; i < 30 && !w.st().snowman; i++) await w.later(5);
  assert.strictEqual(w.st().snowman.on, '2027-01-22');
}));

test('it waits for its person with that until the afternoon, and begins neither in the dark nor while something keeps it from it', async () => {
  const w = await inOslo({ start: TEN - 2 * HOUR, is: WHITE });
  try {
    assert.strictEqual(w.st().snowman, null, 'eight in the morning');
    // Nobody looks: only the daemon goes on.
    const alone = async (until) => { while (w.now() < until) { w.go(10); await w.tick(); } };
    await alone(TEN + 4 * HOUR + 20 * MIN); assert.strictEqual(w.st().snowman, null, 'at twenty past two');
    await alone(TEN + 4 * HOUR + 40 * MIN); assert.strictEqual(w.st().snowman.on, DAY_1);
  } finally { await w.close(); }
  for (const [what, o] of [
    ['nothing', {}],
    ['somebody waits', { listSessions: async () => [{ name: 'a', state: 'attention', stateSince: Math.floor(TEN / 1000) - 7200 }] }],
    ['a storm', { readHost: async () => ({ load: 'strained', space: 'plenty' }) }],
    ['no snow', { is: says({ ices: true }) }],
  ]) {
    const x = await inOslo({ start: TEN - 65 * MIN, is: WHITE, ...o });
    try { await x.later(30); assert.strictEqual(x.st().snowman === null, what !== 'nothing', what); } finally { await x.close(); }
  }
});

test('a prompt that waits keeps it from its snowman, which stays as it is until then; and what it brings home goes elsewhere', async () => {
  let state = 'working';
  const w = await inOslo({ is: WHITE, listSessions: async () => [{ name: 'a', state, stateSince: Math.floor(TEN / 1000) - 3600 }] });
  const seen = async () => ((await w.sheet('garden')).body.places.find((q) => q.build === 'snowman') || { tall: 0 }).tall;
  try {
    await w.later(15);
    assert.strictEqual((await w.garden()).busy.does, 'snowman');
    state = 'attention'; await w.later(10);
    const [{ busy }, tall] = [await w.garden(), await seen()];
    assert.ok(busy === null && tall > 0, `${busy && busy.does}, ${tall}`);
    await w.later(60);
    assert.strictEqual(await seen(), tall, 'an hour later nothing more of it is there');
    state = 'working'; await w.later(15);
    assert.strictEqual((await w.garden()).busy.does, 'snowman');
    await w.later(40);
    assert.ok(await seen() > tall);
    // It stands before the path: that is no place for a lantern.
    const { corners } = MIND.factsOf({ day: { day: DAY_1, turns: 3, visits: 2 }, member: S.living(w.st()), may: { home: true }, taken: G.SNOWMEN[w.st().snowman.spot][0], seed: SEED }).offers;
    assert.ok(Object.keys(corners).length > 0 && !Object.hasOwn(corners, 'path'), JSON.stringify(corners));
    w.to(Date.UTC(2027, 0, 21, 2)); await w.tick(); await w.tick();
    const asked = w.talker.calls.filter((c) => c.task === 'day').at(-1);
    assert.ok(asked && !Object.hasOwn(asked.day.offers.corners || {}, 'path'), 'nor is it told of it');
  } finally { await w.close(); }
});

test('without a town there is one snowman in a winter, and the pond has ice as it always had', run({ place: null }, async (w) => {
  assert.strictEqual(w.town.asked, 0);
  await w.later(60);
  assert.strictEqual(w.st().snowman.on, DAY_1);
  for (let n = 1; n < 6; n++) { w.to(TEN + n * DAY); await w.buddy(); await w.garden(); await w.tick(); }
  assert.deepStrictEqual([w.st().snowman.on, w.st().snowman.melts], [DAY_1, null]);
}));

test('on the ice of the pond it skates, there and back, with what it needs for that', async () => {
  const w = await inOslo({ is: WHITE, more: { snowman: { by: 1, on: '2027-01-19', at: TEN - DAY, spot: 1, melts: null } } });
  try {
    const [from] = SK.skatesOn(SEED, DAY_1, 1);
    await w.later(from - 600 + 5);
    const { busy } = await w.garden();
    const land = (await w.sheet('garden')).body;
    const off = land.wide - G.LAND.wide;
    assert.strictEqual(busy.does, 'skates');
    assert.ok(Math.abs(busy.at[0] - off - G.POND[0]) < 40 && busy.way.length > 20 && busy.things.some(({ id, rides }) => id === 'skates' && rides.length > 20), JSON.stringify(busy.at));
    assert.strictEqual((await w.sheet('outside&id=skates')).status, 200);
    await w.later(45);
    assert.notStrictEqual(((await w.garden()).busy || {}).does, 'skates');
    assert.ok(w.st().builds.did.some(({ what }) => what === 'skates'));
  } finally { await w.close(); }
});

test('what is wrong on the server goes before the weather, and hides the rain', run({ is: RAINS, readHost: async () => ({ load: 'strained', space: 'plenty' }) }, async (w) => {
  await w.later(5);
  const [land, g, { buddy: { mood } }] = [(await w.sheet('garden')).body, await w.garden(), await w.buddy()];
  assert.deepStrictEqual([land.weather, g.over, g.busy, mood.outfit], ['storm', null, null, 'helmet']);
  assert.deepStrictEqual([(await w.buddy()).town.weather.falls, (await w.sheet('over')).status], ['rain', 404], 'what it is like in the town is told all the same');
}));

// ---- a trip, and the day in its thoughts ---------------------------------------------------------------------------------------------------

test('out on a trip it fishes and looks for things in the rain, under its umbrella, and else sits in its tent', async () => {
  const trip = { seq: 1, to: 'woods', phase: 'there', at: TEN - DAY, ready: null, day: '2027-01-19', from: 600, why: 'I want to.', finds: [], foundOn: null, made: null, story: null };
  const w = await inOslo({ start: Date.UTC(2027, 4, 20, 6), is: { ...RAINS }, more: { outing: { ...trip, at: Date.UTC(2027, 4, 19, 6), day: '2027-05-19' }, outings: { ...S.freshState({ now: TEN, seed: SEED }).outings, seq: 1 } } });
  try {
    const seen = new Map();
    for (let i = 0; i < 40; i++) {
      const { outing, over } = await w.garden();
      const { does } = outing;
      if (does) { assert.ok(!seen.has(does) || seen.get(does) === !!over, does); seen.set(does, !!over); }
      await w.later(20);
      if (!(await w.garden()).outing) break;
    }
    assert.deepStrictEqual([...seen].filter(([does]) => !['inside', 'sleep', 'fish', 'look'].includes(does)), []);
    assert.ok(seen.get('inside') === false && (seen.get('fish') || seen.get('look')), JSON.stringify([...seen]));
  } finally { await w.close(); }
});

test('as it comes home in the rain it has its umbrella over it again', async () => {
  // Whatever it would be at out there at that hour: some of them it spends in its tent.
  for (const hour of [6, 8, 10, 12, 14, 16]) {
    const start = Date.UTC(2027, 4, 20, hour);
    const outing = { seq: 1, to: 'woods', phase: 'back', at: start, ready: '2027-05-20', day: '2027-05-15', from: 600, why: 'I want to.', finds: [], foundOn: null, made: null, story: null };
    const w = await inOslo({ start, is: { ...RAINS }, more: { outing, outings: { ...S.freshState({ now: TEN, seed: SEED }).outings, seq: 1 } } });
    try {
      const [g, { waits }] = [await w.garden(), await w.buddy()];
      assert.deepStrictEqual([g.outing.phase, g.outing.now, waits], ['back', true, 'coming'], `${hour}`);
      assert.ok(g.over && (await w.sheet('over')).status === 200, `${hour}: ${JSON.stringify(g.over)}`);
    } finally { await w.close(); }
  }
});

test('the minutes of a rainy day are counted while it is light, and it hears of them as it thinks that day over', run({ is: RAINS }, async (w) => {
  await w.later(125);
  const day = (await w.garden()).days.at(-1);
  assert.ok(day.rain >= 115 && day.rain <= 130 && !day.snow && !day.storm, `${day.rain}, ${day.snow}, ${day.storm}`);
  const facts = MIND.factsOf({ day: { day: DAY_1, turns: 3, visits: 2, rain: 125, snow: 5 }, before: [], member: S.living(w.st()), seed: SEED });
  const { day: lines } = MIND.promptLines(facts);
  const said = [lines].flat().join('\n');
  assert.match(said, /It rained for two hours\./);
  assert.ok(!/snow/i.test(said), said);
  assert.ok(!/Oslo|59\.9|10\.7/.test(said), 'the town is nobody\'s business');
  // Whose data that is stands beside the town. Once there is none nobody says so, and nothing of it is told either.
  const rained = async (place) => { await w.call('POST', '/v1/buddy/settings', { place }); const { rain, snow } = (await w.garden()).days.at(-1); return [rain > 100, !!snow]; };
  assert.deepStrictEqual([await rained(null), await rained(OSLO)], [[false, false], [true, false]]);
}));

test('what it did in that weather it tells its diary, and Huginn, in words of its own', () => {
  const did = (what) => B.didOn({ ...B.newBuilds(), did: [{ day: DAY_1, what, kinds: null }] }, DAY_1);
  const all = SK.DOES.map((what) => did(what));
  assert.ok(all.every((lines) => lines.length === 1 && /^[A-Z].*\.$/.test(lines[0])) && new Set(all.map(String)).size === SK.DOES.length, JSON.stringify(all));
  // On one afternoon it can do both, and something else because it has thought of that: none of it lasts to the end of the rain.
  for (const what of ['watches', 'shelters']) assert.match(did(what)[0], /for a while/);
});

test('a town that is taken away is forgotten, with the weather there', run({ is: RAINS }, async (w) => {
  const kept = () => fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8');
  assert.strictEqual(w.st().weather.of, OF);
  // One that is asked about just then, and answers when it is no longer set.
  let tell; const answer = new Promise((ok) => { tell = ok; });
  w.town.weather = async () => { await answer; return says(); };
  w.go(31); await w.buddy();
  await w.call('POST', '/v1/buddy/settings', { place: null });
  tell(); await w.hub.settle(); await w.tick();
  assert.strictEqual(w.st().weather, null);
  await w.call('POST', '/v1/buddy/settings', { place: null }); await w.hub.flush(60_000);
  assert.ok(!kept().includes('59.91'), kept().slice(0, 300));
}));

test('in falling snow no butterfly is out', async () => {
  const w = await inOslo({ start: Date.UTC(2027, 3, 20, 8), is: says({ falls: 'snow', much: 1, clouds: 3, sun: false }) });
  try {
    const { guests } = await w.garden();
    assert.deepStrictEqual([(await w.sheet('garden')).body.weather, guests.filter(({ kind }) => kind !== 'robin')], ['snow', []]);
  } finally { await w.close(); }
});

test('on the longest night it does not go up to its telescope while its lanterns wait', async () => {
  const lookout = { by: 1, on: '2027-12-01', step: B.STEPS.length, whole: 1 };
  const w = await inOslo({ start: Date.UTC(2027, 11, 21, 17), builds: { ...B.newBuilds(), lookout } });
  try {
    for (let i = 0; i < 12; i++) {
      const [{ busy, lights }, { waits }] = [await w.garden(), await w.buddy()];
      assert.deepStrictEqual([busy, lights, waits], [null, true, 'lanterns'], new Date(w.now()).toISOString());
      await w.later(20);
    }
    await w.call('POST', '/v1/garden/lanterns/lit');
    assert.strictEqual((await w.buddy()).waits, null);
  } finally { await w.close(); }
});

// ---- who comes by -----------------------------------------------------------------------------------------------------------------------

test('whoever is there late with two screens open is there late once', async () => {
  const late = async (kinds) => {
    const w = await timed({ start: Date.UTC(2027, 2, 3, 23, 30) });
    try {
      await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
      for (let m = 0; m < 60; m++) { for (const kind of kinds) await w.call('GET', `/v1/buddy?client=${kind}`); w.go(1); }
      await w.tick();
      return (await w.call('GET', '/v1/garden')).body.days.reduce((sum, d) => sum + (d.late || 0), 0);
    } finally { await w.close(); }
  };
  const one = await late(['desktop']);
  assert.ok(one >= 4 && Math.abs(await late(['desktop', 'android']) - one) <= 1, `${one}`);
});

test('whoever has it open on two screens at once has come by once, and it hears of each of them', async () => {
  const w = await timed();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.go(30);
    for (let m = 0; m < 60; m++) { for (const kind of ['android', 'desktop']) await w.call('GET', `/v1/buddy?client=${kind}`); w.go(1); }
    const visits = async () => { await w.tick(); return (await w.call('GET', '/v1/garden')).body.days.at(-1).visits; };
    assert.strictEqual(await visits(), 2, 'as it hatched, and half an hour later');
    // The phone stays open, and every eight minutes somebody looks at the desktop, too.
    for (let m = 0; m < 80; m++) { await w.call('GET', '/v1/buddy?client=android'); if (m % 8 === 0) await w.call('GET', '/v1/buddy?client=desktop'); w.go(1); }
    assert.strictEqual(await visits(), 2);
    w.go(10); await w.call('GET', '/v1/buddy?client=desktop');
    assert.strictEqual(await visits(), 3);
  } finally { await w.close(); }
});
