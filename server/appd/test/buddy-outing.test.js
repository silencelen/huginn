'use strict';
// lib/buddy/outing.js, and what of it is in the state, in its thoughts and in its days: when it goes on a trip, what it does
// there, when it comes home, and with what. In the garden and for the apps: buddy-outside.test.js and buddy-trips.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const OUT = require('../lib/buddy/outing');
const S = require('../lib/buddy/state');
const D = require('../lib/buddy/days');
const MIND = require('../lib/buddy/mind');
const SE = require('../lib/buddy/sealed');
const { HOURS } = require('../lib/buddy/clock');
const { THOUGHTS } = require('../lib/buddy/thoughts');

const DAY = 24 * 3600_000;
const T = Date.UTC(2027, 5, 1, 10);
const SEASONS = ['spring', 'summer', 'autumn', 'winter'];
const SEEDS = Array.from({ length: 30 }, (_, i) => `seed ${i}`);
const LANDS = Object.keys(OUT.LANDS);
/** The day [n] days after 2027-06-10, on which the trips here begin. */
const day = (n = 0) => new Date(Date.UTC(2027, 5, 10 + n)).toISOString().slice(0, 10);
const trip = (o = {}) => ({ seq: 1, to: 'sea', phase: 'there', at: 1, ready: null, day: day(), from: 0, why: null, finds: [], foundOn: null, made: null, story: null, ...o });

/** A family with one that is grown, some days after it hatched. */
function grown(o = {}) {
  const { state } = S.hatch(S.freshState({ now: T, seed: 'ab'.repeat(32) }), { client: 'desktop', now: T, serverZone: 'UTC' });
  const s = S.lived(state, { inputTokens: 500_000, outputTokens: 0 }, T).state;
  return { ...s, party: null, ...o };
}
const memory = (s) => S.living(s).memory;
/** The state as it is read back from disk. */
const again = (s, spare = null) => { const repairs = []; return [S.normalize(JSON.parse(JSON.stringify(s)), { now: T, spare, repairs }), repairs]; };

test('each land has what a trip needs: things to find, clouds there are pictures of, and words', () => {
  for (const [to, land] of Object.entries(OUT.LANDS)) {
    assert.ok(land.finds.length >= 3 && land.finds.every((f) => OUT.FINDS[f]), to);
    assert.ok(land.clouds.length === 3 && land.clouds.every((id) => Object.hasOwn(THOUGHTS, id)), to);
    for (const w of [land.to, land.there, land.shelter, land.toy]) assert.match(w, /^[a-z ]+$/);
  }
  for (const find of Object.keys(OUT.FINDS)) assert.ok(LANDS.some((to) => OUT.LANDS[to].finds.includes(find)), `${find} is found somewhere`);
});

test('what it does there goes by the clock alone, one thing at a time, and fits the land, the season and the hour', () => {
  const seen = {};
  for (const seed of SEEDS) for (const to of LANDS) for (const season of SEASONS) {
    const o = trip({ to });
    for (let n = 1; n < 4; n++) {
      const at = (minute, more = {}) => OUT.doesAt(seed, o, { day: day(n), minute, season, ...more });
      const does = [];
      for (let m = HOURS.morning; m < OUT.EVENING; m += 20) {
        const { does: what, stage } = at(m);
        assert.deepStrictEqual(at(m), { does: what, stage }, 'whoever asks');
        assert.ok(stage >= 0 && stage <= 5 && (stage === 0 || ['paint', 'look'].includes(what)));
        if (does.at(-1) !== what) does.push(what);
      }
      // Two hours for each, all it has time for once, and then from the first on again.
      assert.strictEqual(does.length, 7, `${to} ${season}: ${does}`);
      const all = OUT.thingsToDo(to, season);
      const many = Math.min(OUT.A_DAY, all.length);
      const plan = does.slice(0, many);
      assert.ok(new Set(plan).size === many && plan.every((what) => all.includes(what)) && plan.includes('look'), `${to} ${season}: ${does}, and it looks for things every day`);
      does.slice(many).forEach((what, i) => assert.strictEqual(what, does[i]));
      // Whenever its person comes, between the hour it gets up at by itself and the evening it does all of them.
      assert.deepStrictEqual(new Set(Array.from({ length: 10 }, (_, h) => at(HOURS.up + h * 60).does)), new Set(plan));
      for (const what of does) (seen[`${to} ${season}`] ||= new Set()).add(what);
      assert.deepStrictEqual([at(OUT.EVENING - 60, { dark: true }).does, at(8 * 60, { dark: true }).does], ['fire', 'fire'], 'when it is dark early it sits by the fire');
      assert.deepStrictEqual([at(22 * 60, { dark: true, abed: true }).does, at(12 * 60, { abed: true }).does], ['sleep', 'sleep']);
      assert.deepStrictEqual([at(12 * 60, { weather: 'storm' }).does, at(22 * 60, { weather: 'storm', dark: true }).does], ['inside', 'inside']);
      for (let m = HOURS.morning; m < 24 * 60; m += 60) assert.ok(['fish', 'look', 'fire', 'guitar'].includes(at(m, { weather: 'fog', dark: m > 20 * 60 }).does), 'in a fog there is nothing to be seen');
    }
  }
  const does = (key) => [...seen[key]].sort().join(' ');
  for (const season of ['spring', 'summer', 'autumn']) assert.deepStrictEqual([does(`woods ${season}`), does(`mountains ${season}`)], ['fish look paint', 'fish kite look paint'], 'no kite flies among trees');
  assert.deepStrictEqual([does('woods winter'), does('mountains winter')], ['castle look paint', 'castle look paint ski'], 'there is ice on the pond and the lake, and snow to build with and to ski on');
  assert.deepStrictEqual(SEASONS.map((season) => does(`sea ${season}`)), ['castle fish kite look paint', 'castle fish kite look paint surf', 'castle fish kite look paint', 'castle fish kite look paint'], 'it surfs in summer');
});

test('in the evening it sits by the fire, with its stick and its guitar in turns, and at night there are stars as well', () => {
  const first = new Set();
  for (const seed of SEEDS) for (const to of LANDS) for (const seq of [1, 2]) {
    const o = trip({ to, seq });
    for (let n = 0; n < 4; n++) {
      const at = (hour, more = {}) => OUT.doesAt(seed, o, { day: day(n), minute: hour * 60 + 7, season: 'summer', ...more }).does;
      const evening = [19, 20, 21, 22].map((hour) => at(hour));
      assert.ok(evening.every((does, i) => ['fire', 'guitar'].includes(does) && does !== evening[i + 1]), `${evening}: one after the other`);
      assert.deepStrictEqual([19, 20, 21, 22].map((hour) => at(hour, { weather: 'fog' })), evening, 'a fire can be seen in a fog');
      assert.ok(evening.slice(0, 2).includes('guitar'), 'also when it goes to bed at nine');
      first.add(evening[0]);
      const night = [23, 0, 1, 2, 3, 4].map((hour) => at(hour, { dark: true }));
      if (to === 'woods') assert.ok(night.every((does) => ['fire', 'guitar'].includes(does)) && new Set(night).size === 2, `there is no sky to be seen: ${night}`);
      else assert.ok(night.every((does) => ['stars', 'guitar'].includes(does)) && night.filter((does) => does === 'stars').length >= 3 && night.includes('guitar'), `${night}`);
      assert.ok([23, 0, 1, 2].every((hour) => at(hour, { dark: true, weather: 'fog' }) !== 'stars'));
    }
  }
  assert.strictEqual(first.size, 2, 'whoever always comes at seven sees one of them on one day, and the other on the next');
});

test('two days are not the same, nor are two trips', () => {
  const order = (seq, n) => OUT.orderOf('a seed', trip({ seq }), day(n), 'summer').join();
  assert.ok(new Set(Array.from({ length: 8 }, (_, n) => order(1, n))).size > 3);
  assert.ok(new Set(Array.from({ length: 8 }, (_, n) => order(n + 1, 0))).size > 3);
});

test('it goes about looking for things while it is light all the year, and on every day', () => {
  for (const seed of SEEDS) for (const to of LANDS) for (const season of SEASONS) for (let n = 0; n < 4; n++) {
    const order = OUT.orderOf(seed, trip({ to }), day(n), season);
    const from = 5 * 60 + 120 * order.indexOf('look');
    assert.ok(from >= 9 * 60 && from + 120 <= 15 * 60, `${to} in ${season}: from ${from / 60} on`);
    assert.strictEqual(new Set(order).size, order.length);
    const does = Array.from({ length: 24 * 12 }, (_, i) => OUT.doesAt(seed, trip({ to }), { day: day(n), minute: i * 5, season, dark: i * 5 < 540 || i * 5 >= 930, abed: i * 5 < 540 })).filter((x) => x.does === 'look');
    assert.ok(does.some(({ stage }) => stage >= OUT.FOUND), 'also on the shortest day there is, when it gets up as late as it can');
  }
});

test('what it says it did ends when it gets dark, on each day by its own evening', () => {
  const at = 5 * 60;
  for (const seed of SEEDS.slice(0, 8)) for (const to of LANDS) {
    const o = trip({ to });
    const order = OUT.orderOf(seed, o, day(1), 'winter');
    for (const dark of [15 * 60 + 30, 17 * 60, 17 * 60 + 1, 23 * 60]) {
      const many = Math.ceil((Math.min(dark, 19 * 60) - at) / 120);
      assert.deepStrictEqual(OUT.doneBy(seed, o, day(1), 'winter', undefined, dark), [...new Set(Array.from({ length: many }, (_, i) => order[i % order.length]))], `${to}, dark at ${dark}`);
    }
    // Of a castle it has built by daylight nothing goes when the days get shorter.
    const darkOn = (that) => 17 * 60 + 5 - 2 * Math.round((Date.parse(that) - Date.parse(day())) / DAY);
    let last = -1;
    for (let n = 0; n < 6; n++) for (const minute of [600, 900, 1100, 1439]) {
      const is = OUT.castleOf(seed, o, { day: day(n), minute, season: 'winter', darkOn }) ?? -1;
      assert.ok(is >= last, `${to}, day ${n}`);
      last = is;
    }
  }
});

test('its castle grows by a step on each day, from the first time it builds', () => {
  for (const seed of SEEDS) {
    // It came there at three in the afternoon.
    const o = trip({ from: 15 * 60 });
    const at = (n, minute, season = 'summer') => OUT.castleOf(seed, o, { day: day(n), minute, season });
    const steps = [];
    for (let n = 0; n < 7; n++) for (let m = n ? 0 : o.from; m < 24 * 60; m += 60) steps.push([n, m, at(n, m)]);
    let last = null;
    for (const [n, m, step] of steps) {
      assert.ok(last === null || (step >= last && step <= last + 1), `${seed}: day ${n}, ${m}: ${step} after ${last}`);
      // Nothing stands there before it has built.
      if (last === null && step !== null) assert.deepStrictEqual([step, n <= 3], [0, true]);
      last = step;
    }
    assert.strictEqual(at(0, o.from), OUT.doesAt(seed, o, { day: day(), minute: o.from, season: 'summer' }).does === 'castle' ? at(0, o.from) : null, 'none as it comes there');
    // In summer there is more to do by the sea: on a day on which there was no time for it, it does not grow.
    const days = Array.from({ length: 7 }, (_, n) => OUT.doneBy(seed, o, day(n), 'summer').includes('castle'));
    days.forEach((_, n) => { const many = days.slice(0, n + 1).filter(Boolean).length; assert.strictEqual(at(n, 24 * 60 - 1), many ? Math.min(4, many - 1) : null, `${seed}: ${days}`); });
    assert.ok(last >= 2, `${seed}: ${last}`);
    assert.deepStrictEqual([0, 1, 2, 3, 4, 5].map((n) => OUT.castleOf(seed, trip({ day: '2027-04-10' }), { day: `2027-04-${10 + n}`, minute: 24 * 60 - 1, season: 'spring' })), [0, 1, 2, 3, 4, 4]);
    // While it builds there is one to build on.
    for (let n = 0; n < 7; n++) for (let m = n ? HOURS.morning + 1 : o.from + 1; m < OUT.EVENING; m += 30) if (OUT.doesAt(seed, o, { day: day(n), minute: m, season: 'summer' }).does === 'castle') assert.notStrictEqual(at(n, m), null);
    for (const to of ['woods', 'mountains']) assert.strictEqual(OUT.castleOf(seed, trip({ to }), { day: day(3), minute: 900, season: 'summer' }), null);
    assert.strictEqual(OUT.castleOf(seed, trip({ to: 'woods' }), { day: day(3), minute: 1100, season: 'winter' }), 3, 'of snow it builds one anywhere');
  }
});

test('its castle is as high as the days it built on made it, also when the season has changed since', () => {
  const at = (seed, from, that, season) => OUT.castleOf(seed, trip({ to: 'woods', day: from }), { day: that, minute: 24 * 60 - 1, season });
  for (const seed of SEEDS) {
    // Of snow: there was none before December, and none is left in March.
    assert.deepStrictEqual([at(seed, '2027-11-28', '2027-11-30', 'autumn'), at(seed, '2027-11-28', '2027-12-01', 'winter'), at(seed, '2027-11-28', '2027-12-02', 'winter')], [null, 0, 1]);
    assert.deepStrictEqual([at(seed, '2027-02-26', '2027-02-28', 'winter'), at(seed, '2027-02-26', '2027-03-01', 'spring')], [2, null]);
    // On the other half of the world that is in June.
    assert.deepStrictEqual([at(seed, '2027-05-30', '2027-06-02', 'winter'), at(seed, '2027-06-01', '2027-06-03', 'winter')], [1, 2]);
    // By the sea it never gets lower: in spring it builds every day, in summer on most of them.
    const sea = (that, season) => OUT.castleOf(seed, trip({ day: '2027-05-29' }), { day: that, minute: 0, season });
    assert.ok(sea('2027-06-01', 'summer') === 2 && sea('2027-05-31', 'spring') === 1, seed);
  }
  // A clock that is far ahead makes it wait for nothing.
  assert.strictEqual(OUT.castleOf('a', trip({ day: '1970-01-01' }), { day: '9999-01-01', minute: 0, season: 'winter' }), 4);
});

test('what lies about differs by the day, and each land has its own', () => {
  for (const to of LANDS) {
    const lies = Array.from({ length: 30 }, (_, n) => OUT.liesAbout('a seed', trip({ to }), day(n), 'summer'));
    for (const three of lies) assert.ok(new Set(three).size === 3 && three.every((f) => OUT.LANDS[to].finds.includes(f)));
    const firsts = new Set(Array.from({ length: 30 }, (_, n) => OUT.findOf('a seed', trip({ to }), day(n), 'summer')));
    assert.deepStrictEqual([...firsts].sort(), [...OUT.LANDS[to].finds].sort(), 'and it finds all there is, one day or another');
    for (let n = 0; n < 30; n++) assert.ok(!OUT.liesAbout('a seed', trip({ to }), day(n), 'winter').includes('mushroom'));
  }
});

test('what it says it did there is what was to be seen', () => {
  for (const seed of SEEDS) for (const to of LANDS) for (const from of [9 * 60, 13 * 60 + 10, 16 * 60, 18 * 60 + 50]) {
    const o = trip({ to, from });
    for (const n of [0, 1]) {
      const did = new Set();
      for (let m = n ? HOURS.morning : from; m < OUT.EVENING; m += 5) did.add(OUT.doesAt(seed, o, { day: day(n), minute: m, season: 'summer' }).does);
      assert.deepStrictEqual(new Set(OUT.doneBy(seed, o, day(n), 'summer')), did, `${to}, from ${from}, day ${n}`);
      const lines = OUT.didOn(seed, o, day(n), 'summer');
      assert.strictEqual(lines.length, Math.min(2, did.size) + 1);
      const told = { fish: /fishing/, castle: /castle/, paint: /easel/, look: /looking for things/, kite: /kite/, surf: /my board/, ski: /skis/ };
      for (const [what, words] of Object.entries(told)) if (lines.some((l) => words.test(l))) assert.ok(did.has(what), `${what}: ${lines}`);
      // Of the evening it tells what it did first: its stick, or its guitar.
      assert.match(lines.at(-1), OUT.doesAt(seed, o, { day: day(n), minute: OUT.EVENING, season: 'summer' }).does === 'guitar' ? /guitar/ : /on a stick/);
      // The story of a longer trip is of the first whole day there.
      if (n) { const story = OUT.plainStory(seed, o, 3); for (const [what, words] of Object.entries(told)) if (words.test(story)) assert.ok(did.has(what), `${what}: ${story}`); }
    }
  }
  const o = trip({ finds: ['stone', 'shell'], foundOn: day(1) });
  assert.ok(OUT.didOn('a', o, day(1), 'summer').includes('I found a shell, and put it on the shelf in my hut.'));
  assert.ok(!OUT.didOn('a', o, day(2), 'summer').some((l) => /I found/.test(l)));
  assert.match(OUT.didOn('a', o, day(2), 'summer', { late: true }).at(-1), /stars/);
  assert.match(OUT.didOn('a', trip({ to: 'woods' }), day(2), 'summer', { late: true }).at(-1), /fire/, 'the leaves are over it');
  const all = new Set(SEEDS.flatMap((seed) => SEASONS.flatMap((season) => LANDS.flatMap((to) => OUT.didOn(seed, trip({ to }), day(1), season)))));
  for (const words of [/flew my kite/, /on my board/, /on my skis/, /played my guitar/]) assert.ok([...all].some((l) => words.test(l)), `${words}`);
});

test('a storm is what a day out there was like, and all there was to it when it went on for long', () => {
  const told = (storm, o = {}) => OUT.didOn('a', trip(o), day(2), 'summer', { storm });
  const plain = told(0);
  assert.deepStrictEqual([told(59), told(60), told(299)], [plain, ...Array(2).fill([plain[0], 'There was a storm, and I sat in my hut and listened to it.', plain[2]])]);
  assert.deepStrictEqual(told(300, { to: 'woods' }), ['There was a storm, and I sat in my tent and listened to it.', plain[2]]);
  // A file that is damaged can say that it has found something, and not what.
  assert.ok(!OUT.didOn('a', trip({ foundOn: day(2) }), day(2), 'summer').some((l) => /undefined|I found/.test(l)));
});

test('of a day of fog it tells only what there was to be seen in that', () => {
  const HIDDEN = /castle|easel|kite|my board|skis/;
  for (const seed of SEEDS) for (const to of LANDS) for (const season of SEASONS) {
    const o = trip({ to });
    const [plain, some, all] = [0, 299, 300].map((fog) => OUT.didOn(seed, o, day(2), season, { fog }));
    assert.deepStrictEqual(some, plain, 'one that has gone by soon is no more than a word of its day');
    const did = new Set();
    for (let m = HOURS.morning; m < OUT.EVENING; m += 20) did.add(OUT.doesAt(seed, o, { day: day(2), minute: m, season, weather: 'fog' }).does);
    assert.ok(!all.some((l) => HIDDEN.test(l)), `${to} in ${season}: ${all}`);
    for (const [what, words] of [['fish', /fishing/], ['look', /looking for things/]]) assert.strictEqual(all.some((l) => words.test(l)), did.has(what), `${what}, ${to} in ${season}: ${all}`);
    assert.strictEqual(all.at(-1), plain.at(-1), 'its fire can be seen in a fog');
  }
  // What it found it has found, and a storm on the same day is told of as well.
  const both = OUT.didOn('a', trip({ finds: ['shell'], foundOn: day(2) }), day(2), 'summer', { fog: 700, storm: 60 });
  assert.ok(both.some((l) => /I found a shell/.test(l)) && both.some((l) => /There was a storm/.test(l)) && !both.some((l) => HIDDEN.test(l)), `${both}`);
});

test('of a day it has slept through it tells that, and nothing that nobody can have seen', () => {
  const told = (o, more = {}, to = 'sea') => OUT.didOn('a', trip({ to, ...more }), day(2), 'summer', o);
  const plain = told({});
  assert.deepStrictEqual([told({ slept: 59 }), told({ slept: 60 }), told({ slept: 299 })], [plain, ...Array(2).fill([plain[0], 'I was tired, and lay down in my hut for a while.', plain[2]])]);
  const ALL_DAY = 'I was so tired that I slept in my tent for half the day.';
  assert.deepStrictEqual(told({ slept: 300 }, {}, 'woods'), [ALL_DAY], 'nor whether it was up again in the evening');
  assert.deepStrictEqual(told({ slept: 840, late: true }, { to: 'woods' }, 'woods'), [ALL_DAY]);
  // With a storm on the same day there is no room for anything else, and none too little.
  for (const storm of [60, 300]) for (const slept of [60, 300]) {
    const both = told({ storm, slept });
    assert.deepStrictEqual([both.length, both[0]], [slept < 300 ? 3 : 2, 'There was a storm, and I sat in my hut and listened to it.'], `${both}`);
  }
  assert.ok(told({ slept: 400 }, { finds: ['shell'], foundOn: day(2) }).some((l) => /I found a shell/.test(l)), 'what it found it has found');
});

test('for how long it was away it has words, and for what a wrong clock says of that as well', () => {
  assert.deepStrictEqual([0, 1, 7, 10, 11, 40, 4000].map(OUT.howLong), ['less than a day', 'one day', 'seven days', 'ten days', 'many days', 'many days', 'many days']);
  assert.match(OUT.plainStory('a', trip(), 40), /^I was by the sea for many days\. /);
});

test('it goes when nothing keeps it at home', () => {
  const s = grown();
  const born = '2027-06-01';
  const may = (state = {}, o = {}) => OUT.mayGo({ state: { ...s, ...state }, member: S.living(s), born, day: day(), ...o });
  assert.strictEqual(may(), true);
  assert.deepStrictEqual([may({ outing: trip() }), may({ trip: { at: 1, work: 'w1' } }), may({ egg: { laidAt: T, told: [] } }), may({ handover: 1 }), may({ party: { from: 'grown', to: 'elder', at: 1, seen: 0 } })], [false, false, false, false, false]);
  assert.strictEqual(may({ party: { from: 'grown', to: 'elder', at: 1, seen: 2 } }), true, 'a party they have had is over');
  assert.deepStrictEqual([may({}, { open: true }), may({}, { weather: 'storm' }), may({}, { weather: 'fog' }), may({}, { gone: OUT.LATELY_MS })], [false, false, false, false]);
  assert.strictEqual(may({}, { gone: OUT.LATELY_MS - 1 }), true);
  for (let soon = 1; soon < 9; soon++) assert.strictEqual(may({}, { soon }), soon >= OUT.SPECIAL_DAYS, `a special day in ${soon}`);
  // It has to have been at home for a while, whatever an older file of its state says of that: nothing.
  const last = (n) => may({ outings: { ...s.outings, last: { to: 'sea', day: day(-n) } } });
  assert.deepStrictEqual([last(0), last(9), last(10), last(40), last(-9)], [false, false, true, true, true]);
  // Nor on the day they are back from far away, or in the night on which they are: then it thinks the day before over.
  assert.deepStrictEqual([may({}, { back: day(1) }), may({}, { back: day() }), may({}, { back: day(-1) }), may({}, { back: day(-300) })], [false, false, true, true]);
  assert.deepStrictEqual([may({}, { born: day() }), may({}, { born: day(-2) }), may({}, { born: day(-3) })], [false, false, true]);
  // What it makes there has to be due while it is there.
  assert.deepStrictEqual([may({}, { made: DAY }), may({}, { made: 2 * DAY }), 7 * DAY - OUT.RESTS_MS <= (OUT.MAKES_DAYS + 1) * DAY], [false, true, true]);
  const small = structuredClone(s);
  S.living(small).book.stage = 'hatchling';
  assert.strictEqual(OUT.mayGo({ state: small, member: S.living(small), born, day: day() }), false);
});

test('it stays for two days at least and six at most, and is home before a special day and for its egg', () => {
  const s = (o = {}) => ({ egg: null, handover: null, outing: trip(), ...o });
  const may = (o, more) => [0, 1, 2, 3, 4, 6].map((n) => OUT.mayComeHome(trip(o), day(n), more));
  assert.deepStrictEqual(may({ made: 'w1' }), [false, true, true, true, true, true], 'on the evening before the second day it can say so');
  assert.deepStrictEqual(may({}), [false, false, false, false, true, true], 'while it has nothing to bring it stays for longer');
  assert.deepStrictEqual(may({}, { makes: false }), [false, true, true, true, true, true]);
  assert.deepStrictEqual([0, 5, 6, 9].map((n) => OUT.mustComeHome(s(), { day: day(n) })), [false, false, true, true]);
  assert.deepStrictEqual([0, 1, 2].map((soon) => OUT.mustComeHome(s(), { day: day(1), soon })), [true, true, false]);
  assert.deepStrictEqual([OUT.mustComeHome(s({ egg: { laidAt: T, told: [] } }), { day: day(1) }), OUT.mustComeHome(s({ handover: 1 }), { day: day(1) })], [true, true]);
  const needed = (o, soon = null) => OUT.isNeeded(s(o), { soon });
  assert.deepStrictEqual([needed(), needed({}, 2), needed({}, 1), needed({}, 0), needed({ egg: { laidAt: T, told: [] } }), needed({ handover: 1 }), needed({ outing: trip({ day: day(-20) }) })], [false, false, true, true, true, true, false]);
  const off = (o, soon = null) => OUT.isOff({ egg: null, handover: null, party: null, ...o }, { soon });
  assert.deepStrictEqual([off({}), off({}, 3), off({}, 2), off({ egg: { laidAt: T, told: [] } }), off({ party: { seen: 0 } }), off({ party: { seen: 1 } })], [false, false, true, true, true, false]);
});

test('from the evening it decides on that to the day it is home: each step once, and only in its turn', () => {
  const s0 = { ...grown(), news: [{ id: 'w1', carried: false, trip: true }], home: [{ thing: 'bench', corner: 'tree', day: day(-3), generation: 1, placed: false }] };
  s0.mind = { ...s0.mind, make: 5 };
  const s1 = S.packs(s0, { to: 'sea', why: 'The sea calls.' });
  assert.strictEqual(s1.mind.make, null, 'what it wanted to make at home it makes there');
  assert.deepStrictEqual([s1.outing, s1.outings.seq], [{ seq: 1, to: 'sea', phase: 'packed', at: 0, ready: null, day: null, from: 0, why: 'The sea calls.', finds: [], foundOn: null, made: null, story: null }, 1]);
  assert.deepStrictEqual([S.packs(s1, { to: 'woods' }), S.packs(s0, { to: 'moon' }).outing], [s1, null]);
  assert.strictEqual(S.leaves(s1, 1, day(), 600, T), s1, 'not before it stands there ready');
  const s2 = S.readySince(s1, T, day());
  // At night it is not ready, and the first of the days it was is kept.
  const night = S.readySince(s2, 0);
  assert.deepStrictEqual([s2.outing.ready, night.outing.at, night.outing.ready, S.readySince(night, T + DAY, day(1)).outing.ready], [day(), 0, day(), day()]);
  assert.deepStrictEqual([S.leaves(s2, 2, day(), 600, T), S.comesHome(s2, 1, day())], [s2, s2]);
  const s3 = S.leaves(s2, 1, day(), 600, T + 5);
  assert.deepStrictEqual([s3.outing.phase, s3.outing.at, s3.outing.ready, s3.outing.day, s3.outing.from], ['there', T + 5, null, day(), 600]);
  assert.strictEqual(memory(s3).at(-1), 'I packed my bundle and went to the sea, on foot.');
  // What it had still to do at home is done with that.
  assert.deepStrictEqual([s3.news, s3.home[0].placed], [[{ id: 'w1', carried: true }], true]);
  assert.deepStrictEqual([S.leaves(s3, 1, day(), 700, T + 9), S.unpacks(s3), S.readySince(s3, 7), S.comesHome(s3, 1, day())], [s3, s3, s3, s3]);
  assert.strictEqual(S.unpacks(s2).outing, null);

  const s4 = S.findsThere(s3, day(), 'shell');
  assert.deepStrictEqual([S.findsThere(s4, day(), 'star'), s4.outing.finds, s4.outings.shelves.sea], [s4, ['shell'], ['shell']], 'once a day');
  const s5 = S.findsThere(S.findsThere(s4, day(1), 'star'), day(2), 'shell');
  assert.deepStrictEqual([s5.outings.shelves, memory(s5).length], [{ woods: [], mountains: [], sea: ['shell', 'star', 'shell'] }, memory(s3).length], 'which is no news every day');
  const s6 = S.turnsBack(s5, 'A crab looked at me.');
  assert.deepStrictEqual([s6.outing.phase, s6.outing.at, s6.outing.story, S.turnsBack(s6, 'x')], ['back', 0, 'A crab looked at me.', s6]);
  assert.strictEqual(S.comesHome(s6, 1, day(3)), s6, 'not in the dark');
  const s7 = S.readySince(s6, T + 3 * DAY, day(3));
  assert.deepStrictEqual([s6.outing.ready, s7.outing.ready], [null, day(3)]);
  assert.deepStrictEqual([S.comesHome(s7, 2, day(3)), S.leaves(s7, 1, day(3), 5, T)], [s7, s7]);
  // What it has thought of itself it tells, and else what there is to say anyway.
  const told = (x, ...plain) => S.comesHome(x, 1, day(3), null, ...plain).outings.story.text;
  assert.deepStrictEqual([told(s7, 'Plain.'), told({ ...s7, outing: { ...s7.outing, story: null } }, 'Plain.')], ['A crab looked at me.', 'Plain.']);
  const s8 = S.comesHome(s7, 1, day(3));
  assert.strictEqual(s8.outing, null);
  assert.deepStrictEqual(s8.outings, {
    seq: 1, last: { to: 'sea', day: day(3) }, shelves: { woods: [], mountains: [], sea: ['shell', 'star'] },
    finds: [{ n: 1, find: 'shell', to: 'sea', day: day(3), spot: 0, generation: 1, placed: false }],
    story: { seq: 1, to: 'sea', day: day(3), generation: 1, text: 'A crab looked at me.' },
  });
  assert.strictEqual(memory(s8).at(-1), 'I was by the sea for three days, and slept in my hut. I walked home with a shell.');
  assert.deepStrictEqual([S.comesHome(s8, 1, day(3)), S.stands(s8, 2)], [s8, s8]);
  const s9 = S.stands(s8, 1);
  assert.deepStrictEqual([s9.outings.finds[0].placed, S.stands(s9, 1)], [true, s9]);
});

test('what it has made there it brings home, and until then nobody hears of it', () => {
  const at = S.leaves(S.readySince(S.packs(grown(), { to: 'woods' }), T), 1, day(), 600, T);
  assert.deepStrictEqual([S.mayMakeThere(at, day(), T), S.mayMakeThere(at, day(1), T + DAY)], [false, true], 'after its first night there');
  assert.strictEqual(S.mayMakeThere({ ...at, mind: { ...at.mind, madeAt: T - 5 * DAY } }, day(1), T + DAY), false, 'once a week');
  const { state: making, treat } = S.startTreat(at, 'snack', T + DAY, { own: true, out: 'woods' });
  assert.deepStrictEqual([treat.out, S.treatView(making), S.mayMakeThere(making, day(1), T + DAY)], ['woods', null, false]);
  const work = { id: 'w3', kind: 'painting', title: 'The pond', building: 'art-museum' };
  const made = S.finishTreat(making, treat.seq, { work, generation: 1 }, T + DAY + 9);
  assert.deepStrictEqual([made.outing.made, made.news, S.treatView(made), memory(made).at(-1)], ['w3', [], null, 'I made a painting called The pond in the woods. I bring it home with me.']);
  assert.strictEqual(S.mayMakeThere({ ...made, mind: { ...made.mind, madeAt: 0 } }, day(2), T + 2 * DAY), false);
  const home = S.comesHome(S.readySince(S.turnsBack(made), T + 3 * DAY), 1, day(3), work);
  assert.deepStrictEqual([home.news, S.treatView(home).work.title, home.outings.finds], [[{ id: 'w3', carried: false }], 'The pond', []]);
  assert.strictEqual(memory(home).at(-1), 'I was in the woods for three days, and slept in my tent. I walked home with a painting called The pond.');
  // It came home while that was made still: then it is news like all other.
  const late = S.finishTreat(S.comesHome(S.readySince(S.turnsBack(making), T + 3 * DAY), 1, day(3)), treat.seq, { work, generation: 1 }, T + 3 * DAY);
  assert.deepStrictEqual([late.news, S.treatView(late).state], [[{ id: 'w3', carried: false }], 'done']);
  // Nothing came of it.
  assert.strictEqual(S.treatView(S.comesHome(S.readySince(S.turnsBack(S.finishTreat(making, treat.seq, { error: 'x' }, T)), 1), 1, day(3))), null);
  // Somebody has asked for something while it is out: the flag is up on its house at once.
  const asked = S.startTreat(made, 'meal', T + 2 * DAY);
  assert.strictEqual(S.treatView(asked.state).state, 'cooking');
  const got = S.finishTreat(asked.state, asked.treat.seq, { work: { ...work, id: 'w4' }, generation: 1 }, T + 2 * DAY);
  assert.deepStrictEqual([got.news, got.outing.made], [[{ id: 'w4', carried: true }], 'w3']);
});

test('after a stop in the middle of making that it is on its trip with what came of it', () => {
  const at = S.leaves(S.readySince(S.packs(grown(), { to: 'sea' }), T), 1, day(), 600, T);
  const { state } = S.startTreat(at, 'snack', T + DAY, { own: true, out: 'sea' });
  const [read] = again(state);
  assert.strictEqual(read.treat.current.out, 'sea');
  const work = { id: 'w1', at: T + DAY + 9, startedAt: T + DAY, generation: 1, maker: 'x', own: true, size: 'snack', kind: 'tune', title: 'Waves', building: 'music-hall' };
  const ended = S.endTreat(read, { works: [work], now: T + DAY + 99 });
  assert.deepStrictEqual([ended.outing.made, ended.news], ['w1', []]);
  assert.deepStrictEqual([S.endTreat(read, { works: [], now: T + DAY + 99 }).outing.made, S.endTreat(read, { works: [], now: T + DAY + 99 }).treat.current.state], [null, 'failed']);
});

test('one of the things it found stands at home from then on, and there is something more on the shelf', () => {
  let s = grown();
  const shelf = [];
  for (let n = 0; n < 15; n++) {
    s = S.leaves(S.readySince(S.packs(s, { to: 'mountains' }), 1), n + 1, day(n * 9), 600, T);
    s = S.findsThere(S.findsThere(s, day(n * 9), ['crystal', 'stone', 'feather'][n % 3]), day(n * 9 + 1), 'crystal');
    s = S.comesHome(S.readySince(S.turnsBack(s), 1), n + 1, day(n * 9 + 3));
    s = S.stands(s, n + 1);
    shelf.push(s.outings.shelves.mountains.length);
  }
  assert.deepStrictEqual(shelf, [1, 2, 3, 4, 5, 6, 7, 7, 7, 7, 7, 7, 7, 7, 7], 'as much as there is room for');
  const { finds } = s.outings;
  assert.deepStrictEqual([finds.length, new Set(finds.map((x) => x.spot)).size, finds.at(0).n, finds.at(-1).n], [OUT.SHOWN_MOST, OUT.SHOWN_MOST, 4, 15], 'the eldest gives up its place');
  assert.deepStrictEqual(finds.slice(-3).map((x) => x.spot), [0, 1, 2]);
  // Rather something there is none of yet.
  assert.deepStrictEqual([OUT.keepsakeOf(['shell', 'stone'], [{ find: 'shell' }]), OUT.keepsakeOf(['shell'], [{ find: 'shell' }]), OUT.keepsakeOf([], [])], ['stone', 'shell', null]);
});

test('a clock that was ahead does not keep it out there, nor at home', () => {
  const s = { ...grown(), outing: trip({ day: day(40) }) };
  s.outings = { ...s.outings, last: { to: 'woods', day: day(33) } };
  const now = { seenAt: s.rest.seenAt, madeAt: 0, askedAt: 0 };
  const right = S.setRight(s, { ...now, today: day() });
  assert.deepStrictEqual([right.outing, right.outings.last], [trip(), { to: 'woods', day: day() }]);
  // Until it is certain what day it is nothing changes, and nor does it for one day more: their zone may be another one now.
  assert.strictEqual(S.setRight(s, now), s);
  const zone = { ...s, outing: trip({ day: day(1) }), outings: { ...s.outings, last: { to: 'woods', day: day(1) } } };
  assert.strictEqual(S.setRight(zone, { ...now, today: day() }), zone);
  const packed = S.packs(grown(), { to: 'sea' });
  assert.strictEqual(S.setRight(packed, { ...now, today: day() }), packed);
});

test('the story is told once, and is in its diary after that, heard or not', () => {
  let s = { ...grown(), days: [-1, 0, 2, 3].map((n, bed) => D.clean({ day: day(n), bed, kind: 'calm', line: 'x' })) };
  const goes = (n, seq, story) => { s = S.comesHome(S.readySince(S.turnsBack(S.leaves(S.readySince(S.packs(s, { to: 'woods' }), 1), seq, day(n), 0, T), story), 1), seq, day(n + 2)); };
  goes(0, 1, 'An owl asked who I was.');
  assert.deepStrictEqual([S.heardStory(s, 2, day(3)), s.days.some((d) => d.story)], [s, false]);
  const heard = S.heardStory(s, 1, day(3));
  assert.deepStrictEqual([heard.outings.story, heard.days.map((d) => d.story), S.heardStory(heard, 1, day(3))], [null, [undefined, undefined, undefined, 'An owl asked who I was.'], heard]);
  assert.strictEqual(memory(heard).at(-1), 'I told my person how it was in the woods.');
  // Nobody came to hear it before it went again: it is with the day on which it came home.
  goes(8, 2, null);
  assert.deepStrictEqual([s.days.map((d) => d.story), s.outings.story.seq], [[undefined, undefined, 'An owl asked who I was.', undefined], 2]);
  assert.match(s.outings.story.text, /^I was in the woods for two days\. I .+\. I .+\.$/, 'and what it has not thought of is told in fixed words');
  const [read, repairs] = again(heard);
  assert.deepStrictEqual([read.days.at(-1).story, repairs], ['An owl asked who I was.', []]);
});

test('for its egg it is home, whoever comes first', () => {
  const s = S.findsThere(S.leaves(S.readySince(S.packs(grown(), { to: 'sea', why: 'x' }), 1), 1, day(), 0, T), day(), 'shell');
  const out = { ...s, days: [D.clean({ day: day(), bed: 0, kind: 'calm' })], egg: { laidAt: T, told: [] }, outing: { ...s.outing, made: 'w1' } };
  const { state } = S.hatch(out, { client: 'desktop', now: T + 12 * DAY, serverZone: 'UTC', brought: { id: 'w1', kind: 'tune', title: 'Waves' } });
  assert.deepStrictEqual([state.outing, state.outings.story, state.outings.finds.map((x) => [x.find, x.generation]), state.news], [null, null, [['shell', 1]], [{ id: 'w1', carried: false }]]);
  assert.match(state.days[0].story, /^I was by the sea/);
  assert.ok(memory(state).every((l) => !/by the sea/.test(l)), 'its child has not been there');
  assert.match(state.family[0].memory.at(-1), /^I was by the sea for .+ with a shell and a tune called Waves\.$/);
});

test('a file that knows of no trips says it has never been on one, and nothing else changes', () => {
  const s = grown({ handover: null });
  const { outing, outings, ...old } = s;
  const [read, repairs] = again(old);
  assert.deepStrictEqual([read, repairs], [s, []]);
  assert.deepStrictEqual([read.outing, read.outings], [null, OUT.newOutings()]);
  assert.strictEqual(OUT.mayGo({ state: read, member: S.living(read), born: '2027-06-01', day: day() }), true);
});

test('a trip in a file that does not say whether it has waited yet goes on', () => {
  const s = S.leaves(S.readySince(S.packs(grown({ handover: null }), { to: 'sea', why: 'x' }), 1), 1, day(), 0, T);
  for (const out of [s, S.turnsBack(s), S.packs(grown({ handover: null }), { to: 'woods' })]) {
    const old = structuredClone(out);
    delete old.outing.ready;
    assert.deepStrictEqual(again(old), [out, []]);
  }
});

test('what is damaged of its trips is taken from the copy, part by part, and what makes no sense is left out', () => {
  const s = S.stands(S.comesHome(S.readySince(S.turnsBack(S.findsThere(S.leaves(S.readySince(S.packs(grown(), { to: 'sea', why: 'x' }), 1), 1, day(), 0, T), day(), 'shell'), 'A story.'), 1), 1, day(3)), 1);
  const out = S.leaves(S.readySince(S.packs(s, { to: 'woods' }), 1), 2, day(9), 77, T);
  assert.deepStrictEqual(again(out), [out, []], 'as it was written it is read');
  const torn = (change, spare = out) => { const x = structuredClone(out); change(x); return again(x, spare); };
  for (const [what, change, name] of [
    ['its trip', (x) => { x.outing.phase = 'gone'; }, 'outing'], ['where to', (x) => { x.outing.to = 'moon'; }, 'outing'], ['since when', (x) => { x.outing.day = null; }, 'outing'], ['at what hour', (x) => { delete x.outing.from; }, 'outing'],
    ['how many', (x) => { x.outings.seq = -1; }, 'outings.seq'], ['the last', (x) => { x.outings.last = day(3); }, 'outings.last'], ['a shelf', (x) => { x.outings.shelves.sea = 'shell'; }, 'outings.shelves.sea'],
    ['a find', (x) => { x.outings.finds[0].spot = 12; }, 'outings.finds'], ['the story', (x) => { x.outings.story.text = 7; }, 'outings.story'],
  ]) assert.deepStrictEqual(torn(change), [out, [`${name} taken from the copy`]], what);
  // With no copy beside it that is lost, and what depends on it holds together.
  const [alone] = torn((x) => { x.outing = 'x'; x.outings = { seq: 'x', finds: [{ n: 4, find: 'shell', to: 'sea', day: day(), spot: 1, generation: 1, placed: true, more: 1 }, { n: 5, find: 'star', to: 'sea', day: day(), spot: 1, generation: 1, placed: true }], shelves: { sea: Array(20).fill('star'), woods: ['shoe'] } }; }, null);
  assert.deepStrictEqual([alone.outing, alone.outings.seq, alone.outings.finds.map((x) => [x.n, Object.keys(x).length]), alone.outings.shelves], [null, 5, [[5, 7]], { woods: [], mountains: [], sea: Array(OUT.SHELF_MOST).fill('star') }]);
  // The number of a trip is never given twice.
  assert.strictEqual(torn((x) => { x.outings.seq = 0; }, null)[0].outings.seq, 2);
});

/** What it is told of a day and may choose from (mind.js), with [t] of its trips. */
const facts = (t, o = {}) => MIND.factsOf({ day: { day: day(1), bed: 0, kind: 'calm', visits: 2, ...o }, member: S.living(grown()), houses: ['library'], may: {}, seed: 'ab', trip: t });

test('it decides on that in its one thought a day, and only when it can', () => {
  const said = (f) => { const { day: lines, task } = MIND.promptLines(f); return [lines.join('\n'), task]; };
  const home = facts({ may: true, last: { to: 'woods', days: 9 } });
  const [lines, task] = said(home);
  assert.match(lines, /I was last on a trip nine days ago, in the woods\./);
  assert.match(said(facts({ may: true, last: null }))[0], /I have never been on a trip yet/);
  assert.match(task, /\n"go": \{"to": one of .*"the sea".*\} if I want to set out on a trip tomorrow/);
  assert.deepStrictEqual([Object.keys(home.offers.go).sort(), Object.keys(facts({ may: true, last: null }).offers.go).length], [['mountains', 'sea'], 3], 'not where it was last');
  assert.deepStrictEqual(said(facts({ may: false, last: { to: 'woods', days: 0 } }))[0].split('\n')[1], 'I came home from my trip. I had been in the woods.');
  assert.ok(!/"stay"|"story"/.test(task));
  for (const f of [facts({ may: false, last: null }), facts(null)]) { const [l, t] = said(f); assert.ok(!/trip/.test(l) && !/"go"|"stay"|"story"/.test(t)); }
  const say = (f, o) => MIND.readThoughts(JSON.stringify({ diary: 'x', ...o }), f);
  assert.deepStrictEqual(say(home, { go: { to: 'The Sea', why: 'I want to hear the waves.' } }).go, { to: 'sea', why: 'I want to hear the waves.' });
  assert.deepStrictEqual([say(home, { go: null }).go, say(home, { go: { to: 'the moon' } }).go, say(home, { go: 'the sea' }).go, say(home, {}).go, say(home, { go: { to: 'the woods' } }).go], [null, null, null, null, null]);
  assert.deepStrictEqual([say(home, { go: { to: 'the mountains' } }).go, say(home, { go: { to: 'the mountains', why: 'y'.repeat(500) } }).go.why.length <= OUT.WHY_MAX], [{ to: 'mountains', why: null }, true]);
  assert.ok(!('go' in say(facts({ may: false, last: null }), { go: { to: 'the sea' } })) && !('goesHome' in say(home, { stay: false })), 'nobody goes who was not asked');
});

test('on its trip it says whether it stays, and what it will tell at home', () => {
  const say = (f, o) => MIND.readThoughts(JSON.stringify({ diary: 'x', ...o }), f);
  const out = (o) => facts({ out: trip({ from: 600 }), season: 'summer', may: false, must: false, ...o });
  const { day: lines, task } = MIND.promptLines(out());
  assert.match(lines.join('\n'), /I was by the sea, on my trip\. It was day 2 of it\./);
  for (const line of OUT.didOn('ab', trip({ from: 600 }), day(1), 'summer')) assert.ok(lines.includes(line), line);
  // A day of fog, one of storm, and one it has slept through are told as they were.
  for (const o of [{ fog: 700 }, { storm: 400 }, { slept: 400 }]) {
    const { day: said } = MIND.promptLines(facts({ out: trip({ from: 600 }), season: 'summer', may: false, must: false }, o));
    const did = OUT.didOn('ab', trip({ from: 600 }), day(1), 'summer', o);
    assert.notDeepStrictEqual(did, OUT.didOn('ab', trip({ from: 600 }), day(1), 'summer'));
    for (const line of did) assert.ok(said.includes(line), line);
  }
  assert.ok(!/^"(?:go|stay|story|spot|pastime|home)"/m.test(task), 'after its first day it is not asked');
  assert.match(MIND.promptLines(facts({ out: trip({ day: day(1), from: 600 }), season: 'summer' })).day.join('\n'), /It was the day I came there\./);
  const may = out({ may: true });
  assert.match(MIND.promptLines(may).task, /\n"stay": true .*\n"story": "what I tell at home .*" if I walk home tomorrow\n/);
  assert.deepStrictEqual([say(may, { stay: true, story: 'x' }), say(may, { story: 'x' }), say(may, { stay: 'no' })].map((x) => [x.goesHome, x.story]), [[false, null], [false, null], [false, null]]);
  assert.deepStrictEqual([say(may, { stay: false, story: 'I met a crab.' }), say(may, { stay: false })].map((x) => [x.goesHome, x.story]), [[true, 'I met a crab.'], [true, null]]);
  const must = out({ may: true, must: true, takes: 'shell' });
  assert.ok(MIND.promptLines(must).day.includes('I have found a shell there that I take home with me.'));
  assert.ok(!MIND.promptLines(out({ takes: 'shell' })).day.some((l) => /take home/.test(l)));
  assert.ok(!/"stay"/.test(MIND.promptLines(must).task));
  assert.match(MIND.promptLines(must).task, /\n"story": "tomorrow I walk home\. /);
  const long = say(must, { stay: true, story: 'word '.repeat(200) });
  assert.deepStrictEqual([long.goesHome, long.story.length <= OUT.STORY_MAX && long.story.length > 250], [true, true]);
});

test('its thoughts change its state: it packs, or it turns back', () => {
  const s = { ...grown(), days: [D.clean({ day: day(), bed: 0, kind: 'calm' })] };
  const base = { diary: 'I look at the map.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: true, calls: null, letter: null, name: null };
  const packed = S.think(s, day(), { ...base, go: { to: 'sea', why: 'The sea calls.' } }, T);
  assert.deepStrictEqual([packed.outing.phase, packed.outing.to, packed.days[0].goes, packed.mind.make], ['packed', 'sea', { to: 'sea', why: 'The sea calls.' }, null]);
  assert.deepStrictEqual(again(packed)[0].days[0].goes, { to: 'sea', why: 'The sea calls.' });
  const out = S.leaves(S.readySince(packed, 1), 1, day(), 0, T);
  const { home, ask, make } = S.mayDecide(out, day(3), T);
  assert.deepStrictEqual([home, ask, make], [false, true, false], 'what it makes there it makes anyway');
  const back = S.think(out, day(), { ...base, make: false, goesHome: true, story: 'A crab.' }, T);
  assert.deepStrictEqual([back.outing.phase, back.outing.story], ['back', 'A crab.']);
  assert.strictEqual(S.think(out, day(), { ...base, make: false, goesHome: false, story: null }, T).outing.phase, 'there');
});

test('for itself it knows where it is, and since when', () => {
  const at = (o, n) => MIND.whereIs(trip(o), day(n));
  assert.strictEqual(MIND.whereIs(null, day()), null);
  assert.strictEqual(at({ phase: 'packed', day: null, why: 'The sea calls.' }, 0), 'My bundle is packed: I am about to go to the sea on foot, for some days. The sea calls.');
  assert.match(at({}, 0), /by the sea since today, and I sleep in my hut\.$/);
  assert.match(at({ to: 'woods' }, 1), /in the woods since yesterday, and I sleep in my tent\.$/);
  assert.match(at({ to: 'mountains', phase: 'back' }, 4), /in the mountains for four days, and I sleep in my cabin\. I have packed, and walk home as soon as it is light\.$/);
  assert.strictEqual(MIND.waysOf(S.living(grown()), null, {}, 'Here I am.')[0], 'Here I am.');
});

test('what it makes there is a small thing, and never a text', () => {
  for (const to of LANDS) {
    const t = SE.TASKS[`${to}:snack`];
    const { text, ...rest } = t;
    const { text: _, ...snack } = SE.TASKS['treat:snack'];
    assert.deepStrictEqual(rest, snack, 'on the same model, and within the same room');
    const words = text();
    assert.ok(words.includes(OUT.LANDS[to].there) && words.includes(OUT.LANDS[to].shelter));
    assert.match(words, /"kind":\s*"painting"/);
    assert.match(words, /"kind":\s*"postcard"/);
    assert.match(words, /"kind":\s*"tune"/);
    assert.ok(!/"kind":\s*"text"|imagined/.test(words));
  }
});
