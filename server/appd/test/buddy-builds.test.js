'use strict';
// What it builds at home: a bed for its vegetables, in which something grows from week to week, and a lookout for the stars. When
// what is done, by a calendar with trips in it and by clocks that jump; what is kept of it; where all of it is in the garden, in
// every light; and what the apps are told while it is at it, on a server where a session is always at work.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const B = require('../lib/buddy/builds');
const S = require('../lib/buddy/state');
const { apart, dayAfter } = require('../lib/buddy/outing');
const { seasonOf } = require('../lib/buddy/clock');

const SEEDS = Array.from({ length: 40 }, (_, i) => (i + 16).toString(16).repeat(32));
const [SEED] = SEEDS;
const seasonAt = (day) => seasonOf(Number(day.slice(5, 7)) - 1, 'north');
/** The days from [from] on, so many. */
const daysFrom = (from, many) => Array.from({ length: many }, (_, n) => dayAfter(from, n));

/**
 * What it does from the day [from] on, for so [many] days, by the rules alone: { day, what, builds } for each day on which it does
 * something. [away]: which days, counted from 0, it is not at home on.
 */
function goesOn(from, many, { away = () => false, seed = SEED, builds = B.newBuilds() } = {}) {
  const all = [];
  let is = builds;
  daysFrom(from, many).forEach((day, n) => {
    is = B.growsOn(is, day);
    const what = away(n) ? null : B.dueOn(is, { today: day, season: seasonAt(day) });
    if (!what) return;
    is = B.doneOn(is, what, { today: day, season: seasonAt(day), seed, by: 1 });
    all.push({ n, day, what, builds: is });
  });
  return { all, builds: is };
}
const inShort = ({ all }) => all.map(({ n, what }) => `${n} ${what}`);

// ---- the calendar ------------------------------------------------------------------------------------------------------------

test('a step a day: first the bed, then the lookout, and from then on the bed from week to week', () => {
  const lookout = [3, 4, 5, 6, 7].map((n) => `${n} lookout`);
  assert.deepStrictEqual(inShort(goesOn('2027-03-02', 85)), ['0 dig', '1 boards', '2 sow', ...lookout, '26 pick', '30 sow', '54 pick', '58 sow', '82 pick']);
  // Nothing is done twice on a day, whoever asks how often.
  const { builds } = goesOn('2027-03-02', 1);
  assert.strictEqual(B.dueOn(builds, { today: '2027-03-02', season: 'spring' }), null);
  assert.strictEqual(B.dueOn(builds, { today: '2027-03-03', season: 'spring' }), 'boards');
  assert.strictEqual(B.dueOn(goesOn('2027-03-02', 40).builds, { today: '2027-04-11', season: 'spring' }), null, 'when all is built and it grows there is only to be watered');
});

test('it grows by the days since it was sown, one picture a week, and what is ripe waits for it', () => {
  const sown = goesOn('2027-03-02', 3).builds;
  const grown = daysFrom('2027-03-04', 60).map((day) => B.growsOn(sown, day).patch.crop.grown);
  assert.deepStrictEqual(grown, [...Array(7).fill(0), ...Array(7).fill(1), ...Array(7).fill(2), ...Array(39).fill(3)]);
  // Also when nobody has looked for weeks.
  const crop = B.growsOn(sown, '2027-04-30').patch.crop;
  assert.deepStrictEqual([crop.grown, crop.kinds, crop.day], [B.RIPE, sown.patch.crop.kinds, '2027-03-04']);
});

test('it goes on where it was when it comes home from a trip', () => {
  // Gone from the second day on: the bed waits as it is.
  assert.deepStrictEqual(inShort(goesOn('2027-03-02', 14, { away: (n) => n >= 1 && n < 6 })), ['0 dig', '6 boards', '7 sow', '8 lookout', '9 lookout', '10 lookout', '11 lookout', '12 lookout']);
  // Away as it gets ripe: brought in on the first day at home, and sown again on the 28th, or the next day when that is over.
  const ripe = (from, to) => inShort(goesOn('2027-03-02', 45, { away: (n) => n >= from && n < to })).filter((x) => /pick|sow/.test(x));
  assert.deepStrictEqual(ripe(25, 29), ['2 sow', '29 pick', '30 sow']);
  assert.deepStrictEqual(ripe(25, 31), ['2 sow', '31 pick', '32 sow']);
  assert.deepStrictEqual(ripe(27, 33), ['2 sow', '26 pick', '33 sow']);
});

test('what it sows goes by the season, three kinds of four at least, and never the same two times running', () => {
  assert.deepStrictEqual(Object.keys(B.CROPS), ['spring', 'summer', 'autumn', 'winter']);
  for (const [season, kinds] of Object.entries(B.CROPS)) {
    assert.ok(new Set(kinds).size === kinds.length && kinds.length >= 4, season);
    const seen = new Set();
    for (const seed of SEEDS) {
      let last = null;
      for (const day of daysFrom('2027-01-05', 20)) {
        const now = B.kindsFor(seed, day, season, last);
        assert.ok(B.isKinds(now) && now.every((kind) => kinds.includes(kind)), `${season}: ${now}`);
        assert.notDeepStrictEqual(now, last);
        // Those that are tall stand behind the others.
        assert.deepStrictEqual(now, now.toSorted((a, b) => kinds.indexOf(a) - kinds.indexOf(b)));
        now.forEach((kind) => seen.add(kind));
        last = now;
      }
    }
    assert.deepStrictEqual([...seen].sort(), [...kinds].sort(), `${season}: all of them come up`);
  }
  // Over a year and longer, by its own calendar.
  for (const seed of SEEDS.slice(0, 8)) {
    const sown = goesOn('2027-01-10', 420, { seed }).all.filter(({ what }) => what === 'sow').map(({ day, builds }) => [seasonAt(day), builds.patch.crop]);
    assert.ok(sown.length >= 14, `${sown.length}`);
    sown.forEach(([season, crop], i) => {
      assert.ok(crop.season === season && crop.kinds.every((kind) => B.CROPS[season].includes(kind)), season);
      if (i) assert.notDeepStrictEqual(crop.kinds, sown[i - 1][1].kinds);
    });
  }
});

test('once there is snow what was sown before that is brought in, and what has hardly come up makes room for something under glass', () => {
  const until = (sownOn) => goesOn(dayAfter(sownOn, -2), 30).all.filter(({ what }) => ['sow', 'pick'].includes(what)).map(({ day, what, builds }) => [day, what, builds.patch.crop && builds.patch.crop.season]);
  // Half grown on the first of December, or more than that.
  assert.deepStrictEqual(until('2027-11-10'), [['2027-11-10', 'sow', 'autumn'], ['2027-12-01', 'pick', null], ['2027-12-02', 'sow', 'winter']]);
  assert.deepStrictEqual(until('2027-11-17'), [['2027-11-17', 'sow', 'autumn'], ['2027-12-01', 'pick', null], ['2027-12-02', 'sow', 'winter']]);
  // It had come up, and no more than that.
  assert.deepStrictEqual(until('2027-11-20'), [['2027-11-20', 'sow', 'autumn'], ['2027-12-01', 'sow', 'winter']]);
  // What was sown for the winter stays when that is over.
  const spring = goesOn('2027-02-10', 40).all.filter(({ what }) => ['sow', 'pick'].includes(what)).map(({ n, what }) => `${n} ${what}`);
  assert.deepStrictEqual(spring, ['2 sow', '26 pick', '30 sow']);
});

test('a clock that jumps lets one crop ripen at most, and takes nothing back', () => {
  const { builds } = goesOn('2027-03-02', 12);
  const { crop } = B.growsOn(builds, '2027-03-14').patch;
  assert.strictEqual(crop.grown, 1);
  // Ahead for a while, by a hundred days: that is one step, and one day.
  const ahead = B.growsOn(builds, '2027-06-20');
  assert.strictEqual(ahead.patch.crop.grown, B.RIPE);
  const picked = B.doneOn(ahead, 'pick', { today: '2027-06-20', season: 'summer', seed: SEED, by: 1 });
  assert.strictEqual(B.dueOn(picked, { today: '2027-06-20', season: 'summer' }), null);
  // And back: nothing is done before the day that is written there, and nothing has been lost.
  const back = B.growsOn(ahead, '2027-03-14');
  assert.deepStrictEqual(back.patch.crop, ahead.patch.crop, 'what has grown does not shrink');
  assert.strictEqual(B.growsOn(builds, '1970-01-01'), builds);
  assert.strictEqual(B.dueOn(picked, { today: '2027-03-15', season: 'spring' }), null);
  // Once it is certain that those days were wrong it goes on from today.
  const right = B.rightOn(picked, '2027-03-15');
  assert.deepStrictEqual([right.day, right.patch.basket.until], ['2027-03-15', '2027-03-19']);
  assert.strictEqual(B.dueOn(right, { today: '2027-03-19', season: 'spring' }), 'sow');
  const young = B.rightOn(B.doneOn(right, 'sow', { today: '2027-09-01', season: 'autumn', seed: SEED, by: 1 }), '2027-03-20').patch.crop;
  assert.deepStrictEqual([young.day, young.grown], ['2027-03-20', 0]);
  assert.strictEqual(B.rightOn(ahead, '2027-03-14').patch.crop.day, crop.day, 'a day that has been stays as it is');
  // What is ripe already is so on the day that is put there, too.
  const sprouts = { ...ahead, patch: { ...ahead.patch, crop: { ...ahead.patch.crop, day: '2027-08-01', grown: 2 } } };
  assert.deepStrictEqual([B.rightOn(sprouts, '2027-03-14').patch.crop.day, B.growsOn(B.rightOn(sprouts, '2027-03-14'), '2027-03-21').patch.crop.grown], ['2027-02-28', 3]);
  // Whoever has come from the east has a day less than was written there. That is no wrong clock.
  assert.deepStrictEqual(B.rightOn(builds, dayAfter(builds.day, -1)), builds);
});

// ---- when it is at it -----------------------------------------------------------------------------------------------------------

test('it is at it twice a day, before noon and after it, at other hours each day', () => {
  const [before, after] = [new Set(), new Set()];
  for (const seed of SEEDS.slice(0, 6)) for (const day of daysFrom('2027-05-01', 60)) {
    const [[a, b], [c, d]] = B.spellsOf(seed, day);
    assert.ok(a >= 8 * 60 && b <= 12 * 60 && c >= 14 * 60 && d <= 18 * 60, `${[a, b, c, d]}`);
    for (const lasts of [b - a, d - c]) assert.ok(lasts >= 80 && lasts <= 100, `${lasts}`);
    before.add(a); after.add(c);
    assert.deepStrictEqual(B.spellsOf(seed, day), [[a, b], [c, d]], 'the same for whoever asks');
  }
  assert.ok(before.size > 60 && after.size > 60);
});

const NOTHING = { season: 'spring', dark: false, weather: null };
/** What it is at in each minute of [day]: { what: minutes }. */
const wholeDay = (builds, day, o = {}) => { const all = {}; for (let minute = 0; minute < 24 * 60; minute++) { const at = B.isAt(SEED, builds, { ...NOTHING, day, minute, ...(typeof o === 'function' ? o(minute) : o) }); if (at) all[at] = (all[at] || 0) + 1; } return all; };

test('first it does what there is to be done that day, and then it waters what grows', () => {
  const day = '2027-03-06';
  const { builds } = goesOn('2027-03-02', 4);
  assert.deepStrictEqual(Object.keys(wholeDay(builds, day)), ['lookout']);
  const done = B.doneOn(builds, 'lookout', { today: day, season: 'spring', seed: SEED, by: 1 });
  assert.deepStrictEqual(Object.keys(wholeDay(done, day)), ['water']);
  const minutes = wholeDay(done, day).water;
  assert.ok(minutes >= 160 && minutes <= 200, `${minutes}`);
  assert.deepStrictEqual(Object.keys(wholeDay(B.newBuilds(), day)), ['dig']);
  // With nothing in it there is nothing to be watered, and in fog or a storm it stays away from it.
  const empty = goesOn('2027-03-02', 27).builds;
  assert.deepStrictEqual([empty.patch.crop, wholeDay(empty, '2027-03-28'), wholeDay(empty, '2027-03-30')], [null, {}, {}]);
  for (const weather of ['fog', 'storm']) assert.deepStrictEqual(wholeDay(done, day, { weather }), {}, weather);
});

test('once it is dark it is up on its lookout for one of two half hours, when that is done and the sky is clear, and not before seven', () => {
  const { builds } = goesOn('2027-03-02', 12);
  assert.strictEqual(builds.lookout.step, B.STEPS.length);
  const night = (minute) => ({ dark: minute >= 21 * 60 || minute < 5 * 60 });
  let up = 0;
  for (const day of daysFrom('2027-03-14', 30)) {
    const halves = Array.from({ length: 16 }, (_, i) => { const at = 21 * 60 + i * 30; const that = at < 24 * 60 ? day : dayAfter(day, 1); return [0, 29].map((m) => B.isAt(SEED, builds, { ...NOTHING, dark: true, day: that, minute: (at + m) % (24 * 60) })); });
    assert.ok(halves.every(([a, b]) => a === b), 'for all of such a half hour');
    // The evening goes on after midnight as it began.
    halves.slice(2).forEach(([at], i) => assert.strictEqual(at, halves[i][0], day));
    assert.strictEqual(halves.slice(0, 2).filter(([at]) => at === 'stars').length, 1, day);
    up += Number(halves[0][0] === 'stars');
  }
  assert.ok(up > 5 && up < 25, `not always at the same times: ${up} of 30`);
  // In winter it is dark by five.
  const early = (minute) => ({ dark: minute >= 17 * 60 || minute < 7 * 60 });
  const from = Array.from({ length: 24 * 12 }, (_, i) => i * 5).filter((minute) => B.isAt(SEED, builds, { ...NOTHING, day: '2027-03-14', minute, ...early(minute) }) === 'stars');
  assert.ok(from.every((minute) => minute >= 19 * 60 || minute < 5 * 60) && from.some((minute) => minute < 20 * 60 && minute >= 19 * 60), `${from.slice(0, 40)}`);
  assert.deepStrictEqual(Object.keys(wholeDay(builds, '2027-03-14', night)).sort(), ['stars', 'water']);
  for (const weather of ['fog', 'storm']) assert.deepStrictEqual(wholeDay(builds, '2027-03-14', (minute) => ({ ...night(minute), weather })), {}, weather);
  // Before its telescope is there it has no use for the night.
  const { builds: roofless } = goesOn('2027-03-02', 7);
  assert.strictEqual(roofless.lookout.step, 4);
  assert.strictEqual(wholeDay(roofless, '2027-03-09', night).stars, undefined);
});

test('what there is to be done is done when it has been at it for a spell, or in the evening', () => {
  const day = '2027-03-06';
  const { builds } = goesOn('2027-03-02', 4);
  const [[a, b], [c, d]] = B.spellsOf(SEED, day);
  const over = (is, minute) => B.isOver(SEED, is, { day, minute });
  assert.deepStrictEqual([0, a, b, c, d - 1, B.EVENING - 1, B.EVENING].map((minute) => over(builds, minute)), [false, false, false, false, false, false, true], 'nobody has been at it: in the evening');
  const begun = B.beginsOn(builds, day);
  assert.deepStrictEqual([a, b - 1, b, c, d - 1, d].map((minute) => over(begun, minute)), [false, false, true, false, false, true]);
  assert.strictEqual(over(B.beginsOn(builds, '2027-03-05'), b), false, 'that was yesterday');
  assert.strictEqual(B.beginsOn(begun, day), begun);
});

test('the garden shows how far it has come with that, and with what is to be done just now', () => {
  const seen = (n, o) => B.seenAs(goesOn('2027-03-02', n).builds, { season: 'spring', ...o });
  const nothing = { kinds: null, grown: 0, glass: null, basket: null };
  assert.deepStrictEqual([seen(0), seen(1), seen(2), seen(2, { at: 'sow' })], [{ patch: null, lookout: 0 }, { patch: { step: 1, ...nothing }, lookout: 0 }, { patch: { step: 2, ...nothing }, lookout: 0 }, { patch: { step: 2, ...nothing }, lookout: 0 }]);
  const { kinds } = goesOn('2027-03-02', 3).builds.patch.crop;
  assert.deepStrictEqual([seen(3), seen(26), seen(12)], [{ patch: { step: 2, ...nothing, kinds }, lookout: 0 }, { patch: { step: 2, ...nothing, kinds, grown: 3 }, lookout: 5 }, { patch: { step: 2, ...nothing, kinds, grown: 1 }, lookout: 5 }]);
  // Its basket stands there from when it begins to bring that in, and until it sows again.
  assert.deepStrictEqual([seen(26, { at: 'pick' }).patch, seen(27).patch, seen(30, { at: 'sow' }).patch.basket], [{ step: 2, ...nothing, kinds, grown: 3, basket: kinds }, { step: 2, ...nothing, basket: kinds }, kinds]);
  // Glass is over what was sown for the winter as long as there is snow, and open while it is at that.
  const under = (from, n, o) => { const { patch: p } = B.seenAs(goesOn(from, n).builds, o); return [p.glass, !!p.kinds]; };
  const winter = (at) => under('2027-01-10', 5, { season: 'winter', at });
  assert.deepStrictEqual([winter(null), winter('water'), winter('pick'), winter('lookout'), winter('stars')], [['shut', true], ['open', true], ['open', true], ['shut', true], ['shut', true]]);
  assert.deepStrictEqual([under('2027-01-10', 2, { season: 'winter' }), under('2027-01-10', 2, { season: 'winter', at: 'sow' })], [[null, false], ['open', false]], 'it is there before it sows');
  assert.deepStrictEqual(under('2027-01-10', 5, { season: 'spring', at: 'water' }), [null, true], 'and gone with the snow');
  assert.deepStrictEqual([under('2027-10-20', 20, { season: 'winter' }), under('2027-10-20', 20, { season: 'winter', at: 'sow' })], [[null, true], ['open', false]], 'what was sown before that has none');
});

test('what it has begun is shown until it is done, also when its spell is over', () => {
  const { builds } = goesOn('2027-03-02', 26);
  const at = (is, today, now = null) => B.shownAt(is, now, { today, season: 'spring' });
  const [day, next] = ['2027-03-28', '2027-03-29'];
  assert.strictEqual(B.dueOn(builds, { today: day, season: 'spring' }), 'pick');
  assert.deepStrictEqual([at(builds, day), at(builds, day, 'pick'), at(B.beginsOn(builds, day), day), at(B.beginsOn(builds, day), next)], [null, 'pick', 'pick', null]);
  const done = B.doneOn(B.beginsOn(builds, day), 'pick', { today: day, season: 'spring', seed: SEED, by: 1 });
  assert.deepStrictEqual([at(done, day), at(done, day, 'stars'), at(done, day, 'talks')], [null, 'stars', null], 'and not for longer');
});

// ---- in words ----------------------------------------------------------------------------------------------------------------

test('what it did there is told in one plain sentence each, on the day it did it', () => {
  const said = goesOn('2027-03-02', 28).all.map(({ day, builds }) => B.didOn(builds, day).join('|'));
  const [sown, picked] = [said[2], said[8]];
  assert.match(sown, /^I sowed [a-z]+, [a-z]+ and [a-z]+\.$/);
  assert.strictEqual(picked, sown.replace('I sowed', 'I brought in my'));
  assert.deepStrictEqual([...said.slice(0, 2), ...said.slice(3, 8)], [
    'I dug over a bed for my vegetables.', 'I put boards round my vegetable bed.', 'I began to build a lookout for the stars: its four legs stand.', 'My lookout has a floor now.',
    'My lookout has a ladder and a rail now.', 'The roof of my lookout is on.', 'My lookout is done: I hung up its lantern and put my telescope there.',
  ]);
  const up = B.remembers(goesOn('2027-03-02', 12).builds, '2027-03-14', { what: 'stars' });
  assert.deepStrictEqual(B.didOn(up, '2027-03-14'), ['I looked at the stars from my lookout.']);
  assert.strictEqual(B.remembers(up, '2027-03-14', { what: 'stars' }), up, 'once for an evening');
  assert.deepStrictEqual(B.didOn(up, '2027-03-15'), []);
  for (const line of said.flatMap((x) => x.split('|'))) assert.ok(!/\d/.test(line) && line.length < 110, line);
  // It keeps as much of it as it needs to think of those days, and no more.
  assert.ok(goesOn('2027-01-02', 400).builds.did.length <= B.DID_MOST);
});

test('a card says of each what there is of it, and who began it once another one lives there', () => {
  const nameOf = (generation) => ({ 1: 'Pip', 2: 'Wren' })[generation] || null;
  const says = (n, living = 1) => B.buildsView(goesOn('2027-03-02', n).builds, { living, nameOf });
  assert.deepStrictEqual(says(0), []);
  assert.deepStrictEqual(says(1), [{ id: 'patch', name: 'Its vegetable patch', says: 'The bed has been dug over. Next come the boards round it.' }]);
  assert.deepStrictEqual(says(2)[0].says, 'The boards are round it. Next it sows.');
  assert.match(says(3)[0].says, /^[A-Z][a-z]+, [a-z]+ and [a-z]+\. It sowed them on 4 March\.$/);
  assert.match(says(28)[0].says, /^Its [a-z]+, [a-z]+ and [a-z]+ are in the basket\. Soon it sows again\.$/);
  assert.match(says(12, 2)[0].says, /^[A-Z][a-z]+, [a-z]+ and [a-z]+, sown on 4 March\. Pip built it in March 2027\.$/);
  assert.deepStrictEqual([4, 5, 6, 7, 8].map((n) => says(n)[1].says), [
    'Its four legs stand. Next comes the floor.', 'It has a floor now. Next come the ladder and the rail.', 'It has a ladder and a rail now. Next comes the roof.',
    'It has a roof now. A lantern and a telescope are still to come.', 'On clear evenings all the stars can be seen from up there.',
  ]);
  assert.deepStrictEqual([says(5, 2)[1].says, says(9, 2)[1].says], ['It has a floor now. Pip began it in March 2027.', 'On clear evenings all the stars can be seen from up there. Pip built it in March 2027.']);
  // One that another one has gone on with it has only begun, however old both of them are by then.
  const shared = (first, n) => {
    let is = B.newBuilds();
    daysFrom('2027-03-02', n).forEach((day, i) => { is = B.growsOn(is, day); const due = B.dueOn(is, { today: day, season: 'spring' }); if (due) is = B.doneOn(is, due, { today: day, season: 'spring', seed: SEED, by: i < first ? 1 : 2 }); });
    return B.buildsView(is, { living: 3, nameOf }).map(({ says: s }) => s.split('. ').at(-1));
  };
  assert.deepStrictEqual(shared(1, 1), ['Pip began it in March 2027.']);
  assert.deepStrictEqual([shared(1, 12), shared(5, 12), shared(7, 12), shared(8, 12)], [
    ['Pip began it in March 2027.', 'Wren built it in March 2027.'], ['Pip built it in March 2027.', 'Pip began it in March 2027.'],
    ['Pip built it in March 2027.', 'Pip began it in March 2027.'], ['Pip built it in March 2027.', 'Pip built it in March 2027.'],
  ]);
  for (let n = 1; n < 40; n++) for (const living of [1, 2]) for (const { says: s } of says(n, living)) assert.ok(s.length <= 110 && s.match(/\./g).length <= 2, s);
});

// ---- what is kept of it ---------------------------------------------------------------------------------------------------------

const NOW = Date.UTC(2027, 2, 14, 12);
/** A sound state with a grown one in it, and these [builds]. */
function withBuilds(builds = goesOn('2027-03-02', 12).builds) {
  const born = NOW - 30 * 24 * 3600_000;
  const { state } = S.hatch(S.freshState({ now: born, seed: SEED }), { client: 'desktop', now: born, tz: 'UTC' });
  return { ...state, builds };
}
const read = (raw, spare = null) => { const repairs = []; const s = S.normalize(structuredClone(raw), { now: NOW, repairs, spare }); return { builds: s.builds, repairs, s }; };

test('it is read back as it was written, and a file from before there was any of it is sound', () => {
  for (const n of [0, 1, 2, 3, 6, 12, 27, 60]) {
    const { builds } = goesOn('2027-03-02', n);
    assert.deepStrictEqual(read(withBuilds(builds)), { ...read(withBuilds(builds)), builds, repairs: [] }, `${n} days`);
  }
  const { builds: _, ...before } = withBuilds();
  assert.deepStrictEqual([read(before).builds, read(before).repairs], [B.newBuilds(), []]);
  assert.strictEqual(S.freshState().v, S.STATE_VERSION);
  // An older build has written the file since, and knows nothing of it: the copy does.
  const copy = read(withBuilds()).s;
  assert.deepStrictEqual(read(before, copy).builds, copy.builds);
});

test('what is damaged of it takes nothing else with it, and never the buddy', () => {
  const good = withBuilds(B.remembers(goesOn('2027-03-02', 12).builds, '2027-03-13', { what: 'stars' }));
  const { builds } = good;
  const harm = (change) => { const raw = structuredClone(good); change(raw.builds, raw); return raw; };
  const crops = [{ day: '2027-02-31' }, { kinds: ['peas', 'peas', 'radishes'] }, { kinds: ['peas', 'gold', 'radishes'] }, { kinds: 'peas' }, { season: 'soon' }, { season: 'toString' }, { grown: 4 }, { grown: 0.5 }, { grown: -1 }];
  for (const change of crops) {
    const { builds: is, repairs } = read(harm((b) => Object.assign(b.patch.crop, change)));
    assert.deepStrictEqual([is.patch, is.lookout, repairs.length], [{ ...builds.patch, crop: null }, builds.lookout, 1], JSON.stringify(change));
  }
  for (const patch of ['a bed', [], { by: 1 }, { by: 1, on: '2027-03-02', step: 3 }, { by: 0, on: '2027-03-02', step: 2 }, { by: 1, on: 'spring', step: 2 }]) {
    const { builds: is, repairs } = read(harm((b) => { b.patch = patch; }));
    assert.deepStrictEqual([is.patch, is.lookout, is.did, repairs.length], [null, builds.lookout, builds.did, 1], JSON.stringify(patch));
  }
  for (const lookout of [6, { ...builds.lookout, step: 6 }, { ...builds.lookout, step: '5' }, { step: 5 }]) assert.deepStrictEqual([read(harm((b) => { b.lookout = lookout; })).builds.lookout, read(harm((b) => { b.lookout = lookout; })).builds.patch], [null, builds.patch]);
  for (const did of [[{ day: '2027-03-13', what: 'swims', kinds: null }], [{ day: '2027-03-13', what: 'sow', kinds: null }], [{ day: '2027-03-13', what: 'stars', kinds: ['peas', 'lettuces', 'radishes'] }], 'much', [null]]) assert.deepStrictEqual(read(harm((b) => { b.did = did; })).builds.did, [], JSON.stringify(did));
  for (const [k, v] of [['day', 7], ['day', 'today'], ['begun', {}]]) assert.strictEqual(read(harm((b) => { b[k] = v; })).builds[k], null);
  for (const all of ['nonsense', 7, [], null, { patch: undefined }, { __proto__: { patch: 1 } }]) {
    const { s } = read({ ...good, builds: all });
    assert.deepStrictEqual([s.builds, s.family.length, s.family[0].name, s.seed], [B.newBuilds(), 1, good.family[0].name, good.seed], JSON.stringify(all));
  }
  // What the copy still has is put back, each part by itself.
  const copy = read(good).s;
  assert.deepStrictEqual(read(harm((b) => { b.patch.crop.kinds = 'peas'; b.lookout = 3; b.did = 0; }), copy).builds, builds);
  // Nothing grows before there are boards, and what is in the basket is not in the ground as well.
  const odd = read(harm((b) => { b.patch.basket = { kinds: ['peas', 'lettuces', 'radishes'], until: '2027-04-01' }; })).builds.patch;
  assert.deepStrictEqual([odd.basket, odd.crop], [null, builds.patch.crop]);
  assert.strictEqual(read(harm((b) => { b.patch.step = 1; })).builds.patch.crop, null);
  // Whatever it reads it can go on from.
  for (const change of crops) { const is = read(harm((b) => Object.assign(b.patch.crop, change))).builds; assert.strictEqual(B.dueOn(is, { today: '2027-03-14', season: 'spring' }), 'sow'); }
});
