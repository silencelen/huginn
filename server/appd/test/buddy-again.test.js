'use strict';
// It thinks again when something comes in between: what that can be, what there is to choose from, what of its answer is taken, and for how
// long that holds. When it does so, and what a client sees of it, is in buddy-turns.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const A = require('../lib/buddy/again');
const MIND = require('../lib/buddy/mind');
const W = require('../lib/buddy/world');
const { T0, MIN, DAY } = require('./fixtures/buddy-rig');

const HOUSES = Object.keys(W.ROOMS);
const DAY_1 = '2026-12-22';
const air = (falls = null) => ({ told: { since: T0, dry: null }, air: { falls } });

test('what comes in between is the change, and not how things are; and what nobody knew before is none', () => {
  const stand = (o) => A.standOf({ over: air(), ...o });
  const still = stand();
  const cases = [
    [still, stand({ over: air('rain') }), 'rain'], [stand({ over: air('rain') }), still, 'dry'], [still, stand({ over: air('snow') }), 'snow'], [stand({ over: air('snow') }), still, null],
    [stand({ trouble: 'storm' }), still, 'storm'], [stand({ trouble: 'fog' }), still, 'fog'], [still, stand({ trouble: 'fog' }), null], [stand({ trouble: 'storm' }), stand({ trouble: 'fog' }), null], [stand({ spent: true }), still, 'awake'], [still, stand({ spent: true }), null],
    [stand({ done: 1 }), stand({ done: 2 }), 'done'], [still, stand({ holds: true }), 'holds'], [stand({ holds: true }), still, null], [still, still, null],
    [null, stand({ over: air('rain'), done: 3 }), null],
    // Nobody has asked about the weather, and then it rains there: since when it does nobody knows.
    [A.standOf({}), stand({ over: air('rain') }), null], [stand({ over: air('rain') }), A.standOf({}), null],
    // Of two things the one that weighs more.
    [stand({ trouble: 'storm', over: air('rain') }), still, 'storm'],
  ];
  for (const [i, [was, is, why]] of cases.entries()) assert.strictEqual(A.betweenOf(was, is), why, `${i}`);
  // Until it can think about it, it may be over again.
  const rains = stand({ over: air('rain') });
  assert.deepStrictEqual([['rain', rains], ['rain', still], ['dry', still], ['dry', rains], ['snow', still], ['storm', stand({ trouble: 'fog' })], ['awake', stand({ spent: true })], ['back', rains], ['done', still], ['holds', still]].map(([why, is]) => A.isStill(why, is)),
    [true, false, true, false, false, false, false, true, true, true]);
});

test('three times a day at most, an hour and a half apart, and once because of the same thing', () => {
  const x = (minutes, why, day = DAY_1) => ({ at: T0 + minutes * MIN, day, by: 1, why, does: null, spot: null, house: null });
  const may = (turns, minutes, why = 'dry', day = DAY_1) => A.mayTurn(turns, { why, day, now: T0 + minutes * MIN });
  assert.deepStrictEqual([may([], 0), may([x(0, 'rain')], 89), may([x(0, 'rain')], 90), may([x(0, 'dry')], 400)], [true, false, true, false]);
  const three = [x(0, 'rain'), x(100, 'back'), x(200, 'holds')];
  assert.deepStrictEqual([may(three.slice(1), 400), may(three, 400), may(three, 1440, 'dry', '2026-12-23')], [true, false, true]);
  // From a clock that was ahead: then it is not soon after that either.
  assert.strictEqual(may([x(60, 'rain')], 0), false);
});

test('it can choose from what there is just then, and nothing is offered that cannot be done', () => {
  const offers = (o) => A.offersOf({ why: 'rain', houses: ['library'], ...o });
  const plain = offers({ why: 'dry' });
  assert.deepStrictEqual(Object.keys(plain.does), [...Object.keys(MIND.PASTIMES), 'walk']);
  assert.deepStrictEqual(Object.keys(plain.where), ['tree', 'silo', 'meadow', 'library', 'in library']);
  // It does not mend anything in there, and knows that before it says where it is.
  assert.deepStrictEqual([plain, offers({ rains: true, shy: true })].map(({ does }) => [does.mending, does.reading]), [[`${MIND.PASTIMES.mending}, out of doors`, MIND.PASTIMES.reading], [`${MIND.PASTIMES.mending}, under the oak`, MIND.PASTIMES.reading]]);
  const rains = offers({ rains: true, pools: true });
  assert.ok(!('watering' in rains.does) && 'puddles' in rains.does && 'spyglass' in rains.does);
  assert.match(rains.where.tree, /almost dry$/);
  assert.match(rains.where.meadow, /with my umbrella$/);
  assert.deepStrictEqual([rains, offers({ snows: true }), plain].map((o) => o.where['in library']), [`${W.ROOMS.library}, where it is dry`, `${W.ROOMS.library}, where it is warm`, W.ROOMS.library]);
  assert.ok(!('puddles' in offers({ rains: true, pools: true, dark: true }).does) && !('spyglass' in offers({ hazy: true }).does) && !('watering' in offers({ white: true }).does));
  assert.deepStrictEqual([offers({ ices: true }), offers({ ices: true, dark: true }), offers({ ices: true, snows: true }), plain].map((o) => 'ice' in o.does), [true, false, false, false]);
  assert.deepStrictEqual(Object.keys(offers({ houses: [] }).where), ['tree', 'silo', 'meadow']);
  assert.ok(HOUSES.every((id) => `in ${id}` in offers({ houses: HOUSES }).where));
  assert.throws(() => A.offersOf({ why: 'boredom' }), TypeError);
  // It stands in fixed words, and nobody else can write any.
  const page = A.pageOf(rains);
  assert.ok(page.startsWith(`${W.BETWEEN.rain.now} I think again what I do now`) && page.includes('"jumping into the puddles"') && page.includes('"say": "the one short thing I say out loud'));
  assert.match(A.pageOf(offers({ why: 'back' })), /"the one short thing I say to them /);
  for (const none of [undefined, null, {}, { ...plain }, JSON.parse(JSON.stringify(plain))]) assert.throws(() => A.pageOf(none), /offersOf/);
  assert.throws(() => { plain.does.secret = 'the budget'; }, TypeError);
});

test('in the rain it can sit under the oak, or watch that from the window it has; and to a shy one nothing is offered where it would get wet', () => {
  const offers = (o) => A.offersOf({ why: 'rain', houses: ['library', 'art-museum'], rains: true, pools: true, ...o });
  const there = ({ does, where }) => [['oak', 'window', 'walk', 'puddles'].filter((what) => what in does), Object.keys(where)];
  const all = ['tree', 'silo', 'meadow', 'library', 'art-museum', 'in library', 'in art-museum'];
  assert.deepStrictEqual(there(offers()), [['oak', 'window', 'walk', 'puddles'], all]);
  assert.deepStrictEqual(there(offers({ houses: [] })), [['oak', 'walk', 'puddles'], ['tree', 'silo', 'meadow']], 'there is no window yet');
  assert.deepStrictEqual(there(offers({ shy: true })), [['oak', 'window'], ['tree', 'in library', 'in art-museum']]);
  assert.deepStrictEqual(there(offers({ why: 'dry', rains: false, shy: true })), [['walk', 'puddles'], all], 'and as soon as that is over it is as all others');
  // Each has its own place, whatever it says to that; and by its name in the apps that is what the weather has always made it do.
  const read = (what) => { const { says, ...at } = A.readAgain(JSON.stringify({ do: offers().does[what], where: 'in the art museum', say: 'It drips.' }), offers()); return at; };
  assert.deepStrictEqual([read('oak'), read('window')], [{ does: 'oak', spot: null, house: null }, { does: 'window', spot: null, house: 'library' }]);
  assert.deepStrictEqual([read('oak'), read('window')].map((x) => [A.busyOf(x), A.poseOf(x)]), [[{ does: 'shelters' }, null], [{ does: 'watches', house: 'library' }, null]]);
  const turn = (does, o = {}) => ({ at: T0, day: DAY_1, by: 1, why: 'rain', does, spot: null, house: does === 'window' ? 'library' : null, ...o });
  assert.deepStrictEqual(A.didOn([turn('oak'), turn('window')], DAY_1), [`${W.BETWEEN.rain.when} I sat under the oak, out of the rain.`, `${W.BETWEEN.rain.when} I watched the rain from the window, in the library.`]);
  // It is at that for as long as it rains, and a shy one comes in from the grass when that begins.
  const holds = (x, falls, o = {}) => !!A.holds([x], { by: 1, now: T0 + 5 * MIN, over: air(falls), ...o });
  for (const does of ['oak', 'window']) assert.deepStrictEqual([holds(turn(does), 'rain'), holds(turn(does), 'rain', { shy: true }), holds(turn(does), null), holds(turn(does), null, { over: {} })], [true, true, false, false], does);
  const reads = (o) => turn('reading', { why: 'back', ...o });
  for (const [o, stays] of [[{ spot: 'meadow' }, false], [{}, false], [{ does: 'walk' }, false], [{ spot: 'tree' }, true], [{ house: 'library' }, true]]) {
    assert.deepStrictEqual([holds(reads(o), 'rain'), holds(reads(o), 'rain', { shy: true }), holds(reads(o), null, { shy: true })], [true, stays, true], JSON.stringify(o));
  }
});

test('of its answer only what it was offered is taken, and its own words are cleaned', () => {
  const offers = A.offersOf({ why: 'rain', houses: ['library', 'art-museum'], rains: true, pools: true });
  const read = (o) => A.readAgain(typeof o === 'string' ? o : JSON.stringify(o), offers);
  const say = 'Rain would blur my colours.';
  // In the words it was given, and in a sentence with those in it.
  for (const [does, where] of [[MIND.PASTIMES.painting, 'in the library'], [`I go on with ${MIND.PASTIMES.painting}.`, 'In the library, of course.']]) {
    assert.deepStrictEqual(read({ do: does, where, say }), { does: 'painting', spot: null, house: 'library', says: say }, `${does}, ${where}`);
  }
  assert.deepStrictEqual(read({ do: MIND.PASTIMES.painting, where: offers.where.tree, say }), { does: 'painting', spot: 'tree', house: null, says: say });
  // Cooking has its fire before the door; and there is only one window to look far from, or it does that out there as well, but not in the rain.
  const at = (does, where, of = offers) => { const { spot, house } = A.readAgain(JSON.stringify({ do: of.does[does], where }), of); return [spot, house]; };
  const dry = A.offersOf({ why: 'dry', houses: ['library', 'art-museum'] });
  assert.deepStrictEqual([at('cooking', 'in the art museum'), at('spyglass', 'in the art museum', dry), at('spyglass', 'in the library', dry), at('spyglass', 'out on the meadow', dry)], [['art-museum', null], ['art-museum', null], [null, 'library'], ['meadow', null]]);
  assert.deepStrictEqual(['in the art museum', 'out on the meadow', 'on the moon'].map((where) => at('spyglass', where)), Array(3).fill([null, 'library']));
  // Nobody lies down on the meadow in the rain, nor in the snow at all.
  const snows = A.offersOf({ why: 'snow', houses: ['art-museum'], snows: true, white: true });
  assert.deepStrictEqual([at('napping', 'out on the meadow', dry), at('napping', 'out on the meadow'), at('napping', 'in the art museum'), at('napping', 'under the oak', snows)], [['meadow', null], ['tree', null], [null, 'art-museum'], [null, 'art-museum']]);
  assert.deepStrictEqual(['spyglass', 'napping'].map((what) => [snows, A.offersOf({ why: 'snow', snows: true, white: true }), A.offersOf({ why: 'rain', rains: true })].map(({ does }) => does[what] ?? null)), [[null, null, null], ['taking a nap', null, 'taking a nap']]);
  // A shy one does under the oak what it does not do in there, and what it has no place for.
  const shy = A.offersOf({ why: 'rain', houses: ['library', 'art-museum'], rains: true, shy: true });
  assert.deepStrictEqual([at('cooking', 'in the library', shy), at('reading', 'in the library', shy), at('reading', 'on the moon', shy), at('mending', 'out on the meadow', shy)], [['tree', null], [null, 'library'], ['tree', null], ['tree', null]]);
  // The puddles are where they are, whatever it says to that.
  assert.deepStrictEqual(read({ do: 'jumping into the puddles', where: 'in the library', say }), { does: 'puddles', spot: null, house: null, says: say });
  // In fewer words than it was given.
  for (const [does, what] of [['sitting under the oak', 'oak'], ['Sitting under the oak.', 'oak'], ['watching the rain', 'window'], ['I am watching the rain', 'window'], ['walking about', 'walk'], ['into the puddles', 'puddles'], ['reading', 'reading'], ['a nap', 'napping'], ['cooking', 'cooking']]) {
    assert.strictEqual(read({ do: does, where: 'under the oak', say })?.does, what, does);
  }
  // Somewhere it does not know: then it stays where it likes it best.
  assert.deepStrictEqual(read({ do: MIND.PASTIMES.reading, where: 'on the moon', say }), { does: 'reading', spot: null, house: null, says: say });
  for (const none of ['', 'I paint.', '{}', '{"do":"flying"}', '{"do":"skating on the pond"}', '{"do":7}', '[]']) assert.strictEqual(read(none), null, none);
  // What it says is one short line of its own; whatever speaks of the other side is not said.
  assert.strictEqual(read({ do: 'walking about in the garden', say: 'Look at https://example.net/x now!' }).says.includes('example.net'), false);
  assert.strictEqual(read({ do: 'walking about in the garden', say: 'The server is under load, so I walk.' }).says, null);
  assert.ok(read({ do: 'walking about in the garden', say: 'x'.repeat(30).concat(' ').repeat(9) }).says.length <= A.SAY_MAX);
  for (const say2 of [undefined, null, 7, {}, '']) assert.strictEqual(read({ do: 'walking about in the garden', say: say2 }).says, null);
});

test('for some hours that is what it does, and not longer than there is what it needs for that', () => {
  const turn = (o) => ({ at: T0, day: DAY_1, by: 1, why: 'back', does: 'painting', spot: null, house: 'library', ...o });
  const holds = (x, minutes, o = {}) => !!A.holds([x].flat(), { by: 1, now: T0 + minutes * MIN, over: air(), ...o });
  assert.deepStrictEqual([0, 119, 120, -1].map((m) => holds(turn(), m)), [true, true, false, false]);
  for (const [does, minutes] of [['walk', 60], ['napping', 45]]) assert.deepStrictEqual([minutes - 1, minutes].map((m) => holds(turn({ does, house: null }), m)), [true, false], does);
  assert.strictEqual(holds(turn({ by: 2 }), 5), false, 'somebody else lives there now');
  // The last one counts. One that has brought nothing changes nothing.
  assert.strictEqual(A.holds([turn(), turn({ at: T0 + 100 * MIN, does: 'reading' })], { by: 1, now: T0 + 101 * MIN }).does, 'reading');
  assert.strictEqual(A.holds([turn(), turn({ at: T0 + 100 * MIN, does: null })], { by: 1, now: T0 + 101 * MIN }).does, 'painting');
  // Nor does what a clock that was ahead has written.
  assert.strictEqual(A.holds([turn(), turn({ at: T0 + 9 * DAY, does: 'reading' })], { by: 1, now: T0 + 1 * MIN }).does, 'painting');
  // It has gone in because of the rain: soon after that it comes out.
  const dry = (since) => ({ over: { told: { since: T0, dry: T0 + since * MIN }, air: { falls: null } } });
  const inside = turn({ why: 'rain' });
  assert.deepStrictEqual([holds(inside, 60, { over: air('rain') }), holds(inside, 60, dry(45)), holds(inside, 65, dry(45)), holds(turn(), 65, dry(45)), holds(inside, 60, { over: {} })], [true, true, false, true, true]);
  const snow = turn({ why: 'snow' });
  assert.deepStrictEqual([holds(snow, 60, { over: air('snow') }), holds(snow, 19), holds(snow, 20)], [true, true, false]);
  const [puddles, ice] = ['puddles', 'ice'].map((does) => turn({ does, house: null }));
  assert.deepStrictEqual([holds(puddles, 5, { pools: true }), holds(puddles, 5), holds(puddles, 5, { pools: true, dark: true }), holds(puddles, 40, { pools: true })], [true, false, false, false]);
  assert.deepStrictEqual([holds(ice, 5, { ices: true }), holds(ice, 5), holds(ice, 5, { ices: true, over: air('snow') })], [true, false, false]);
  // By its name in the apps, and with its pose.
  assert.deepStrictEqual([turn(), puddles, turn({ house: null }), turn({ does: 'walk', house: null })].map((x) => [A.busyOf(x), A.poseOf(x)]), [[{ does: 'paints', house: 'library' }, 'painting'], [{ does: 'splashes' }, null], [null, 'painting'], [null, null]]);
});

test('it remembers those of two days, and what it did because of them in fixed words', () => {
  const x = (at, o = {}) => ({ at, day: DAY_1, by: 1, why: 'rain', does: 'painting', spot: null, house: 'library', ...o });
  assert.deepStrictEqual(A.didOn([x(T0), x(T0 + 1, { why: 'dry', does: 'puddles', house: null }), x(T0 + 2, { why: 'back', does: 'reading', spot: 'tree', house: null }), x(T0 + 3, { does: null }), x(T0 + 4, { day: '2026-12-21' })], DAY_1),
    [`${W.BETWEEN.rain.when} I painted, in the library.`, `${W.BETWEEN.dry.when} I jumped into the puddles.`, `${W.BETWEEN.back.when} I read a book, ${W.SPOTS.tree}.`]);
  const many = Array.from({ length: 9 }, (_, i) => x(T0 + i));
  assert.deepStrictEqual(A.lastOf(many, T0 + DAY).map(({ at }) => at - T0), [3, 4, 5, 6, 7, 8]);
  // Those of a clock that was ahead are the first to go.
  assert.deepStrictEqual(A.lastOf([...many, x(T0 + 9 * DAY)], T0 + DAY).map(({ at }) => at - T0), [3, 4, 5, 6, 7, 8]);
  // They have used up this day, and hold no longer.
  const right = A.rightOn([x(T0 + 9 * DAY, { day: '2026-12-31' }), x(T0 - DAY, { day: '2026-12-21' })], DAY_1, T0);
  assert.deepStrictEqual(right, [x(T0 - 2, { does: null, house: null }), x(T0 - DAY, { day: '2026-12-21' })]);
});
