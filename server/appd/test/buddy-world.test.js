'use strict';
// The buddy lives in its garden and has never heard of anything else. These read all that a model is ever told for it, and pin that none of
// it says a word from outside; that it is said by the buddy itself; that only what somebody has seen or counted is said; and that a line which
// speaks of anything else is not its own.

const { test } = require('node:test');
const assert = require('node:assert');
const F = require('../lib/buddy/feed');
const G = require('../lib/buddy/genome');
const W = require('../lib/buddy/world');
const M = require('../lib/buddy/mind');
const S = require('../lib/buddy/state');
const SE = require('../lib/buddy/sealed');
const B = require('../lib/buddy/builds');
const D = require('../lib/buddy/days');
const H = require('../lib/buddy/huginn');
const T = require('../lib/buddy/together');
const R = require('../lib/buddy/rockets');
const OUT = require('../lib/buddy/outing');
const { NAMES } = require('../lib/buddy/calendar');
const AGAIN = require('../lib/buddy/again');
const { soulOf } = require('../lib/buddy/soul');

const NOW = Date.UTC(2026, 11, 22, 12, 0);
const MIN = 60_000;
const SEED = 'ab'.repeat(32);
const at = (minutes) => NOW - minutes * MIN;
const snap = (...events) => F.summarize(events.map((e) => ({ at: at(1), ...e })), NOW);
/** What it knows of a moment, by [o] of world.js nowOf and the [events] of the feed. */
const told = (o = {}, ...events) => W.nowLines(W.nowOf(o), snap(...events));
/** The same without the first line, which says where it is. */
const heard = (...events) => told({ to: 'sea' }, ...events).slice(1);

/** No word of these may be in anything it is told. They are more than it is held to itself (world.js isOurs): what is ours is ours to leave out. */
const FROM_OUTSIDE = new RegExp(`\\b(?:${[
  'servers?', 'sessions?', 'tokens?', 'prompts?', 'accounts?', 'usage', 'five-hour', 'context', 'compact\\w*', 'models?', 'claude', 'opus', 'sonnet', 'haiku', 'fable', 'tests?', 'tested', 'turns?', 'commands?', 'commits?', 'files?', 'folders?', 'disks?',
  'apps?', 'phones?', 'desktops?', 'android', 'terminals?', 'computers?', 'screens?', 'pixels?', 'programs?', 'software', 'projects?', 'budgets?', 'spending', 'money', 'api', 'conversations?', 'users?', 'data', 'json', 'ai', 'simulat\\w*', 'imagin\\w*',
  'pretend\\w*', 'virtual\\w*', 'digital\\w*', 'null', 'undefined', 'NaN', 'huginn server', 'soul', 'creature', 'you', 'your', 'yourself',
].join('|')})\\b`, 'i');
const isHere = (text, what) => { const word = FROM_OUTSIDE.exec(text); assert.ok(!word, `"${word && word[0]}" in: ${what || ''} ${text.slice(Math.max(0, (word || {}).index - 80), (word || {}).index + 80)}`); };

test('the place it lives in is said in its own words, whatever stands there', () => {
  const houses = Object.keys(W.SPOTS).filter((id) => !['tree', 'silo', 'meadow'].includes(id));
  let many = 0;
  for (let n = 0; n < 2 ** houses.length; n++) for (const elders of [[], ['Rasa'], ['Rasa', 'Umina'], ['A', 'B', 'C', 'D', 'E', 'F']]) for (const tree of [null, 0, 1, 12]) for (const patch of [false, true]) {
    const some = W.placeOf({ houses: houses.filter((_, i) => n >> i & 1), elders, patch, lookout: !patch && tree !== null, tree });
    assert.ok(some.length === 6 && some.every((p) => p && !/ {2}|\.\.|,,/.test(p)), some.join('\n'));
    isHere(some.join('\n').replace('back', ''));
    many++;
  }
  assert.ok(many > 500);
  const [first, oak] = W.placeOf();
  assert.strictEqual(first, 'I live in a garden in the hills. The silo is my home. Beside it there is nothing yet but grass. For each day that is over a flower comes up in the grass.');
  assert.match(oak, /Nobody sits up there yet\. I am the first of us\.$/);
  const [now, up] = W.placeOf({ houses: ['music-hall', 'library'], elders: ['A', 'B', 'C', 'D', 'E'], patch: true, lookout: true, tree: 3 });
  assert.strictEqual(now, 'I live in a garden in the hills. The silo is my home. Beside it stand the library with all we have written and the music hall with all the tunes we have found. '
    + 'Not far from there are our vegetable bed and our lookout for the stars. For each day that is over a flower comes up in the grass. Where the woods begin stands an apple tree, three years old. It was planted on the day my family and my person met.');
  assert.match(up, /Up there sit B, C, D and E, and those who came before them\.$/);
  // Of its person the old ones tell, and until there are any Huginn does, who has all that it knows of the other side as well.
  const [them, huginn] = [W.placeOf()[3], W.placeOf()[4]];
  assert.match(them, /^At the front of the garden is a great window\. Behind it lives my person.* Huginn says that my person was there before the first egg, and never grows old\.$/);
  assert.match(W.placeOf({ elders: ['A'] })[3], / The old ones tell that my person was there before the first egg, and never grows old\.$/);
  assert.match(huginn, /^Huginn is an old raven .* There is a workshop there, it says, .* I have never seen any of that myself\.$/);
});

test('where it is and what it does there, by day and by night, at home and out on its trip', () => {
  const said = (o) => told(o).join(' ');
  assert.strictEqual(said({ season: 'winter', hour: 19, dark: true, white: true, moon: 8, spot: 'library', pose: 'painting' }), 'It is a winter evening, and dark. Snow lies on the meadow. There is a full moon. I am painting, by the library.');
  assert.strictEqual(said({ season: 'summer', hour: 21, dusk: true }), 'It is a summer evening, and the sky is red. I am out on the meadow.');
  assert.strictEqual(said({ season: 'autumn', hour: 9, air: 'rain', does: 'watches' }), 'It is an autumn morning. It is raining. I stand at the window of the library and watch the rain.');
  assert.strictEqual(said({ season: 'winter', hour: 23, dark: true, moon: 0, abed: true, pose: 'asleep', does: 'stars' }), 'It is night, in winter. There is no moon. I lie in my bed in the silo.');
  assert.strictEqual(said({ season: 'summer', hour: 22 }), 'It is night, in summer, and it is light still. I am out on the meadow.');
  assert.strictEqual(said({ season: 'winter', hour: 6, dark: true, pose: 'lantern' }), 'It is a winter morning, and dark still. I walk about in the garden with my lantern.');
  assert.strictEqual(said({ season: 'summer', hour: 13, white: false, ice: true, to: 'sea', does: 'castle' }), 'It is a summer afternoon. I am by the sea, on my trip. I am building a castle of sand.', 'the pond is at home');
  assert.strictEqual(said({ season: 'winter', hour: 13, to: 'mountains', does: 'castle' }), 'It is a winter afternoon. I am in the mountains, on my trip. I am building a castle of snow.');
  assert.strictEqual(said({ season: 'winter', hour: 23, dark: true, abed: true, to: 'woods', does: 'sleep' }), 'It is night, in winter. I am in the woods, on my trip. I lie in my tent.');
  assert.strictEqual(said({ hour: 12, packed: true }), 'It is an afternoon. I stand beside the silo with my bundle: I am about to leave.');
  assert.strictEqual(said({ hour: 9, pose: 'reading', egg: true }), 'It is a morning. I am reading to my egg.');
  assert.strictEqual(said({ hour: 9, sign: true, pose: 'waiting', mood: 'waiting' }), 'It is a morning. I hold up my sign, so that my person looks.');
  assert.strictEqual(said({ season: 'winter', hour: 12, far: true, air: 'rain', white: true, does: 'skates', spot: 'library' }), 'It is a winter afternoon. I am on a journey, far from home.', 'and there nobody knows how it is at home');
  // It takes no nap in a sun that is not there.
  assert.match(said({ hour: 13, pose: 'napping' }), /taking a nap in the sun, out/);
  for (const o of [{ dark: true }, { air: 'grey' }]) assert.match(said({ hour: 18, pose: 'napping', ...o }), /I am taking a nap, out/);
});

test('of all there can be at a moment nothing says a word from outside', () => {
  const home = Object.keys(W.AT_HOME), out = Object.keys(W.OUT_THERE), poses = [...Object.keys(W.AT_IT), 'lantern', 'idle', 'asleep', 'waiting'];
  const all = [
    ...W.SEASONS.flatMap((season) => [0, 5, 8, 12, 17, 21, 22, 23].flatMap((hour) => [{ season, hour }, { season, hour, dark: true }, { season, hour, dusk: true }])),
    ...Object.keys(W.AIR).flatMap((air) => [{ air, hour: 12 }, { air, hour: 20, dark: true, white: true, ice: true }]), ...Array.from({ length: 16 }, (_, moon) => ({ hour: 23, dark: true, moon, falls: true })),
    ...home.map((does) => ({ hour: 12, does })), ...Object.keys(OUT.LANDS).flatMap((to) => out.flatMap((does) => W.SEASONS.map((season) => ({ hour: 12, to, does, season })))),
    ...poses.flatMap((pose) => Object.keys(W.SPOTS).map((spot) => ({ hour: 12, pose, spot }))), ...Object.keys(W.FEELS).map((mood) => ({ hour: 12, mood })), { sign: true }, { packed: true }, { far: true, hour: 3 }, { egg: true, pose: 'reading' }, {},
  ];
  for (const o of all) { const lines = told(o); assert.ok(lines.length && lines.every((l) => /^[A-Z].*[.]$/.test(l) && !/ {2}/.test(l)), `${JSON.stringify(o)}: ${lines.join('|')}`); isHere(lines.join('\n'), JSON.stringify(o)); }
  // What it can be at is known here, whoever says it.
  assert.deepStrictEqual(home.filter((does) => !W.nowOf({ does }).does), []);
  for (const does of [...Object.keys(B.DOES), 'watches', 'splashes', 'snowman', 'skates', 'plays', 'talks']) assert.ok(home.includes(does), does);
  for (const does of ['sleep', 'inside', 'fire', 'fish', 'castle', 'paint', 'look', 'kite', 'surf', 'ski', 'guitar', 'stars']) assert.ok(out.includes(does), does);
  // And what is not is left out, not said.
  assert.deepStrictEqual(told({ hour: 12, season: 'monsoon', air: 'fog', does: 'crashes', pose: '__proto__', mood: 'constructor', spot: 'a disk', to: 'the cloud', moon: 99 }), ['It is an afternoon.', 'I am out on the meadow.']);
});

test('nobody naps in the sun in a fog, nor calls the sky clear because only the storm is over', () => {
  const nap = (o) => told({ hour: 14, pose: 'napping', ...o }).at(-1);
  assert.deepStrictEqual([nap({}), nap({ dull: true }), nap({ air: 'rain' })], ['I am taking a nap in the sun, out on the meadow.', ...Array(2).fill('I am taking a nap, out on the meadow.')]);
  // It can rain in its town all the while.
  for (const why of ['storm', 'fog']) assert.doesNotMatch(Object.values(W.BETWEEN[why]).join(' '), /clear|dry|sun|sky/i);
});

test('something small is before its nose, which fits the place and the hour, and is another one soon', () => {
  const found = new Set();
  const beside = (o) => {
    const all = new Set(Array.from({ length: 40 }, (_, chance) => W.nowOf({ ...o, chance }).beside).filter((i) => i !== null).map((i) => W.GLIMPSES[i].says));
    for (const says of all) found.add(says);
    return [...all].join(' ');
  };
  const airs = [null, ...Object.keys(W.AIR)], hours = [[8, false], [13, false], [19, false], [19, true], [23, true]];
  for (const season of W.SEASONS) for (const air of airs) for (const [hour, dark] of hours) for (const white of [false, true]) for (const ice of [false, true]) {
    const now = { season, air, hour, dark, white, ice };
    for (const more of [{}, { abed: true }, ...(air === 'rain' ? [{ does: 'watches' }] : []), { pose: 'lantern' }, ...Object.keys(W.ROOMS).map((house) => ({ house, pose: 'painting' })), { house: 'library', pose: 'spyglass' }, ...Object.keys(OUT.LANDS).flatMap((to) => [{ to }, { to, does: 'sleep' }, { to, does: 'inside' }])]) assert.ok(beside({ ...now, ...more }).length > 30, JSON.stringify({ ...now, ...more }));
  }
  assert.deepStrictEqual(W.GLIMPSES.map((g) => g.says).filter((says) => !found.has(says)), [], 'there is a time for each of them');
  for (const { says } of W.GLIMPSES) assert.match(says, /^[A-Z].*[.]$/);
  isHere([...found].join('\n'), 'beside it');
  // Nothing flowers in the snow, nothing falls off the oak on the beach, and in bed there is only what can be heard.
  assert.doesNotMatch(beside({ season: 'winter', hour: 13, white: true, ice: true, air: 'snow' }), /ant|beetle|snail|frog|cricket|bumblebee|spider|worm|acorn|warm|grass/i);
  assert.doesNotMatch(beside({ season: 'summer', hour: 13, to: 'sea', does: 'castle' }), /silo|oak|pond|mill|lookout|woodpecker|goat/i);
  assert.doesNotMatch(beside({ season: 'summer', hour: 23, dark: true, abed: true }), /ant |star|feather|dew|see/i);
  assert.doesNotMatch(beside({ season: 'summer', hour: 13, air: 'rain' }), /star|warm|dew|crumb|feather/i);
  assert.doesNotMatch(beside({ season: 'summer', hour: 13, air: 'rain', house: 'art-museum', pose: 'painting' }), /glass|ant |grass|piano|map|book/i);
  assert.match(beside({ season: 'winter', hour: 13, house: 'library', pose: 'spyglass' }), /The glass is cold/);
  // On a journey nobody knows what is beside it, nor when nobody says so.
  for (const none of [{ hour: 12, far: true, chance: 3 }, { hour: 12 }, { hour: 12, chance: null }, { hour: 12, chance: 0.5 }, { hour: 12, chance: 'ant' }]) assert.strictEqual(W.nowOf(none).beside, null);
  assert.deepStrictEqual(told({ season: 'summer', hour: 13, chance: 0 }), ['It is a summer afternoon.', 'I am out on the meadow.', W.GLIMPSES[0].says]);
  for (const chance of [-7, Number.MAX_SAFE_INTEGER]) assert.ok(W.GLIMPSES[W.nowOf({ hour: 12, chance }).beside]);
});

test('all the feed can say reaches it as something in its world', () => {
  const values = { pct: [0, 5, 15, 40, 70, 99, 100], count: [0, 1, 2, 13], minutes: [0, 1, 12, 30, 80, 600, 1500, 5000], seconds: [0, 90], bool: [false, true] };
  let many = 0;
  for (const [kind, spec] of Object.entries(F.KINDS)) {
    // Each field goes through all it can be, and the others stay at what is something.
    const fields = Object.entries(spec).map(([k, type]) => [k, Array.isArray(type) ? type : values[type]]);
    const base = Object.fromEntries(fields.map(([k, all]) => [k, all.at(-1)]));
    for (const [k, all] of fields.length ? fields : [[null, [null]]]) for (const v of all) {
      const e = { kind, ...base, ...(k && { [k]: v }) };
      assert.ok(F.validateEvent({ ...e, at: 1 }).ok, JSON.stringify(e));
      const lines = heard(e);
      assert.ok(lines.every((l) => /^[A-Z\d].*[.]$/.test(l)), lines.join('|'));
      isHere(lines.join('\n'), kind);
      many++;
    }
  }
  assert.ok(many > 80, `${many}`);
});

test('what goes on outside it has from Huginn, sees or feels', () => {
  /** What Huginn tells it, as the only thing there is. */
  const tells = (...events) => { const [line, ...more] = heard(...events); assert.ok(line.startsWith('Huginn tells me of the other side: ') && !more.length, `${line}, ${more}`); return line.slice(35); };
  assert.strictEqual(tells({ kind: 'work.running', count: 3 }, { kind: 'tool.used', tool: 'edit', count: 4 }), 'Three voices are at work in the workshop. They are hammering.');
  assert.strictEqual(tells({ kind: 'work.running', count: 0 }), 'All is quiet in the workshop.', 'where somebody has listened, none is none');
  assert.strictEqual(tells({ kind: 'work.running', count: 0 }, { kind: 'tests.now', failing: 2, passing: 1, streak: 1 }), 'Something they are putting up there falls down again and again.', 'which is not quiet');
  assert.strictEqual(tells({ kind: 'work.running', count: 0 }, { kind: 'prompt.waiting', count: 1, oldestMinutes: 12 }), 'One of the voices is calling for my person, for a quarter of an hour now.', 'and where one of them calls it is not quiet');
  assert.strictEqual(tells({ kind: 'tests.mended' }), 'What kept falling down in the workshop stands now.');
  assert.strictEqual(tells({ kind: 'prompt.waiting', count: 2, oldestMinutes: 14 }), 'Two of the voices are calling for my person, the first for a quarter of an hour now.');
  assert.strictEqual(tells({ kind: 'prompt.waiting', count: 1, oldestMinutes: 63 }), 'One of the voices is calling for my person, for an hour now.');
  assert.strictEqual(tells({ kind: 'context.used', percent: 95 }), 'One of the voices is nearly out of breath.');
  assert.deepStrictEqual(heard({ kind: 'context.used', percent: 89 }), []);
  assert.strictEqual(tells({ kind: 'context.compacted' }), 'One of the voices has drawn a deep breath, and has forgotten half of what it was saying.');
  const rest = (percent) => heard({ kind: 'usage.room', window: 'five_hour', percent })[0];
  assert.deepStrictEqual([100, 60, 30, 10, 0].map(rest), [undefined, undefined, 'I am getting a little tired.', 'I am tired.', 'I can hardly keep my eyes open.'], 'who is well does not think of it');
  for (const kind of ['usage.reset', 'account.switched']) assert.deepStrictEqual(heard({ kind }), ['All at once I am wide awake, as after a long sleep.']);
  const sky = (...events) => told({}, ...events)[0];
  assert.strictEqual(sky({ kind: 'server.outage' }), 'A moment ago the ground shook, and everything went dark.');
  assert.strictEqual(sky({ kind: 'server.load', level: 'strained' }), 'There is a storm over the garden.');
  assert.strictEqual(sky({ kind: 'server.space', level: 'short' }), 'There is thick fog in the garden.');
  assert.strictEqual(sky({ kind: 'server.load', level: 'busy' }), 'There are dark clouds over the hills.');
  assert.strictEqual(sky({ kind: 'server.load', level: 'normal' }), 'I am out on the meadow.', 'and nothing where nothing is wrong');
  const them = (minutes, client = 'android') => heard({ kind: 'client.opened', client, at: at(minutes) });
  assert.deepStrictEqual([2, 40, 200, 700, 1100, 2000, 3000].map((m) => them(m)[0]), ['My person is here, at the window.', 'My person was at the window a while ago.', ...['three hours', 'half a day', 'most of a day', 'a day', 'two days'].map((l) => `It is ${l} since I saw my person.`)]);
  const back = (minutes) => heard({ kind: 'person.back', awayMinutes: 5000, at: at(minutes) }, { kind: 'client.opened', client: 'android', at: at(1) });
  assert.deepStrictEqual([1, 20].map(back), [['My person has come to the window again, after three days.'], ['My person is here, at the window.']], 'after some minutes they are simply there');
  const wood = (count) => tells({ kind: 'money.over_budget', count });
  assert.deepStrictEqual(heard({ kind: 'money.over_budget', count: 0 }), []);
  assert.deepStrictEqual([1, 2].map(wood), ['One in the workshop has used up all the wood it had for this week.', 'Two in the workshop have used up all the wood they had for this week.']);
  // Nobody tells it who is at work there.
  assert.deepStrictEqual(heard({ kind: 'model.running', model: 'opus', effort: 'max', fast: true }), []);
});

test('nobody says twice how tired they are, and how they feel is what can be seen of them', () => {
  const says = (mood, percent) => told({ mood }, ...(percent === undefined ? [] : [{ kind: 'usage.room', window: 'five_hour', percent }])).slice(1);
  assert.deepStrictEqual(says('tired', 10), ['I am tired.']);
  assert.deepStrictEqual(says('grumpy', 70), ['I am grumpy.']);
  assert.deepStrictEqual(says('delighted'), ['I am delighted.']);
  for (const plain of ['busy', 'content']) assert.deepStrictEqual(says(plain, 70), []);
});

test('what today has brought it is counted, and nothing is said of what has not been', () => {
  assert.deepStrictEqual(heard(), [], 'all it knows is what it has seen itself');
  assert.deepStrictEqual(heard({ kind: 'buddy.petted', count: 2 }, { kind: 'buddy.poked', count: 1 }), ['Today I have been petted twice, and poked once.']);
  const none = { ball: 0, hide: 0, lift: 0, kite: 0, roast: 0, stones: 0, treasure: 0, hops: 0, golden: 0, burnt: 0 };
  assert.deepStrictEqual(heard({ kind: 'buddy.played', ...none, ball: 3, stones: 1, hops: 4 }, { kind: 'buddy.treat', size: 'feast' }),
    ['Today my person threw me the ball three times, and I brought it back.', 'Today we skipped stones, and one of them hopped four times.', 'Today my person gave me a treat.']);
  assert.deepStrictEqual(heard({ kind: 'day.special', name: NAMES[0], years: 2 }), [`Today is ${NAMES[0]}.`, 'Two years ago today my family and my person met.']);
  const born = (minutes) => heard({ kind: 'buddy.hatched', at: at(minutes) });
  assert.deepStrictEqual([0, 59, 150, 24 * 60].map((m) => born(m)[0]), ['I have only just hatched.', 'I hatched an hour ago.', 'I hatched three hours ago.', undefined]);
});

test('only what the feed and the hub have made is said at all', () => {
  const forged = JSON.parse(JSON.stringify(snap()));
  for (const no of [undefined, null, {}, forged, { usage: {}, work: {} }]) assert.throws(() => W.nowLines(W.nowOf(), no), TypeError);
  for (const no of [undefined, null, {}, { ...W.nowOf() }, JSON.parse(JSON.stringify(W.nowOf()))]) assert.throws(() => W.nowLines(no, snap()), /nowOf/);
  const now = W.nowOf({ hour: 12 });
  assert.throws(() => { now.does = 'the budget'; }, TypeError, 'nor can anything be put into it');
});

const member = (stage, more = {}) => { const m = structuredClone(S.living(S.hatch(S.freshState({ seed: SEED, now: NOW }), { client: 'desktop', now: NOW }).state)); m.book.stage = stage; return Object.assign(m, more); };
const HOUSES = Object.keys(W.SPOTS).filter((id) => !['tree', 'silo', 'meadow'].includes(id));

test('nor does anything it is told of a day that is over, or asked in the evening', () => {
  const ALL = { home: true, ask: true, make: true, letter: true, name: true };
  const page = (day, more = {}) => M.promptLines(M.factsOf({ day: { day: '2026-12-22', bed: 1, kind: null, ...day }, member: member('elder'), houses: HOUSES, may: ALL, names: ['Rasa', 'Umina'], seed: SEED, ...more }));
  const read = (o, what) => { isHere(o.day.join('\n'), what); isHere(o.task, what); assert.ok(o.day.every((l) => /^[A-Z\d].*[.]$/.test(l)), o.day.join('|')); };
  for (const what of ['turns', 'sessions', 'projects', 'reds', 'mends', 'visits', 'early', 'evening', 'late', 'pets', 'balls', 'finds', 'lifts', 'kites', 'roasts', 'stones', 'digs', 'hops', 'golden', 'burnt', 'fed', 'works', 'storm', 'fog', 'rain', 'snow', 'slept', 'births']) {
    for (const n of [1, 2, 13, 100]) read(page({ [what]: n, ...(what === 'sessions' && { turns: 3 }), ...(what === 'mends' && { reds: 3 }), ...(/golden|burnt/.test(what) && { roasts: 3 }), ...(what === 'hops' && { stones: 1 }) }), `${what} ${n}`);
  }
  for (const kind of ['special', 'stormy', 'busy', 'calm', 'quiet']) read(page({ kind }), kind);
  for (const name of NAMES) read(page({}, { today: { name, years: 3 } }), name);
  // What happens often is told as well.
  const often = Array.from({ length: 10 }, (_, i) => ({ day: `2026-12-${String(10 + i)}`, bed: i % 7, kind: 'busy', late: 5, early: 1, evening: 1, pets: 1, balls: 1, fed: 1, visits: 1 }));
  const habits = page({ visits: 1 }, { before: often });
  assert.ok(Object.values(W.PERSON.often).every((l) => habits.day.includes(l)), habits.day.join('|'));
  for (const kind of ['quiet', 'stormy']) read(page({}, { before: often.map((d) => ({ ...d, kind })) }), kind);
  // Of its person's name for them, and of a trip.
  read(page({ visits: 1 }, { before: often, member: member('elder', { calls: { name: 'Night Owl', since: null } }) }), 'call');
  for (const to of Object.keys(OUT.LANDS)) for (const at of [0, 1, 2]) {
    const out = { seq: 1, to, phase: 'there', day: '2026-12-20', from: 600, days: 4, seed: 7, finds: ['shell'], foundOn: '2026-12-22', at: 0, ready: null, why: null };
    for (const season of W.SEASONS) read(page({ day: `2026-12-2${at}`, storm: at * 100, rain: at * 200 }, { trip: { out, season, dark: 1000, may: at === 1, must: at === 2, takes: 'shell' } }), `${to} ${season}`);
  }
  read(page({}, { trip: { may: true, last: { to: 'sea', days: 12 } }, built: Object.keys(B.STEPS || {}).map(String) .filter(() => false) }), 'at home');
  // And what each task asks it for.
  for (const [task, t] of Object.entries(SE.TASKS)) if (!['day', 'again'].includes(task)) isHere(t.text(), task);
});

test('nor what it is told when something comes in between, whatever that is and whatever there is to do then', () => {
  const both = [false, true];
  for (const why of Object.keys(W.BETWEEN)) {
    for (const houses of [[], ['library'], Object.keys(W.ROOMS)]) for (const wet of [{}, { rains: true }, { snows: true }]) for (const hazy of both) for (const white of both) for (const dark of both) for (const pools of both) for (const ices of both) {
      isHere(AGAIN.pageOf(AGAIN.offersOf({ why, houses, ...wet, hazy, white, dark, pools, ices })), why);
    }
    const did = Object.keys(require('../lib/buddy/mind').PASTIMES).concat('walk', 'puddles', 'ice').flatMap((does) => [{ does, spot: null, house: null }, { does, spot: 'tree', house: null }, { does, spot: null, house: 'music-hall' }]);
    for (const line of AGAIN.didOn(did.map((x) => ({ ...x, at: NOW, day: '2026-12-22', by: 1, why })), '2026-12-22')) { isHere(line, why); assert.match(line, /^When [^.]+ I [a-z][^.]+\.$/); }
  }
});

test('nor its soul, whoever it is, nor what it keeps in its memory', () => {
  for (let n = 0; n < 400; n++) {
    const g = G.genomeFromSeed(`w${n}`);
    const soul = soulOf(n % 2 ? g : G.childGenome(g), { ways: [W.PERSON.late], place: W.placeOf() });
    assert.ok(soul.startsWith('# ') && soul.includes('\n## Where I live\n'), soul);
    isHere(soul.replace(new RegExp(g.name, 'g'), ''), g.name);
  }
  const ways = M.waysOf(member('elder', { ways: { spot: 'tree', pastime: 'napping', since: {} }, wish: { kind: 'tune', about: 'rain' }, calls: { name: 'Night Owl', since: null } }), null, { late: true }, M.whereIs({ to: 'sea', phase: 'packed', why: null }, '2026-12-22'));
  isHere(ways.join('\n'), 'ways');
  // What its first days, and those of a child, begin with.
  const first = S.hatch(S.freshState({ seed: SEED, now: NOW }), { client: 'android', now: NOW }).state;
  assert.deepStrictEqual(S.living(first).memory, [W.PERSON.hatched]);
  isHere(S.living(first).memory.join('\n'), 'memory');
});

test('nor what it and the others tell of an evening', () => {
  const days = Array.from({ length: 8 }, (_, i) => ({ day: `2026-12-1${i}`, bed: i % 7, kind: 'calm', turns: 5 }));
  for (const more of [{ storm: 900 }, { projects: 1 }, { reds: 3, mends: 2 }, { turns: 400 }, { turns: 0 }, {}]) for (const season of W.SEASONS) {
    isHere(H.toldOf({ day: '2026-12-22', bed: 1, kind: null, turns: 5, ...more }, { name: 'Pilo', days, season, made: [], built: [] }).says, JSON.stringify(more));
  }
  for (const on of ['library', 'art-museum', 'travel-museum', 'fence']) isHere(H.didOn({ day: '2026-12-22', on }, '2026-12-22').join(), on);
  isHere(T.didOn({ day: '2026-12-22', by: 1 }, '2026-12-22', () => 'Rasa').join(), 'told');
  for (const why of ['project', 'day']) { const [line] = R.didOn({ lit: '2026-12-22', why }, '2026-12-22'); isHere(line, why); assert.match(line, /^I lit three rockets/); }
});

test('it is told what has just happened that it speaks at all', () => {
  const asked = (task, why) => SE.buildPrompt({ soul: 'I am Pilo.', now: W.nowOf({ hour: 12 }), snapshot: F.summarize([], NOW), task, why }).user.split('## So\n')[1];
  for (const why of Object.keys(W.WHY)) for (const task of ['line', 'greet', 'learned']) { const text = asked(task, why); assert.ok(text.startsWith(`${W.WHY[why]} I `), text); isHere(text, why); }
  for (const task of ['line', 'greet', 'learned']) isHere(asked(task), task);
  assert.throws(() => asked('line', 'a server crashed'), /unknown reason/);
  assert.throws(() => asked('line', 'constructor'), /unknown reason/);
  // And there are words for every one of them.
  const reasons = [...require('node:fs').readFileSync(require.resolve('../lib/buddy/moments'), 'utf8').matchAll(/why: '([a-z-]+)'/g)].map((m) => m[1]).filter((why) => why !== 'idea');
  assert.deepStrictEqual([...new Set([...reasons, 'poked', ...['fledgling', 'grown', 'elder'].map((s) => `grew:${s}`)])].sort(), Object.keys(W.WHY).sort());
});

test('a line from outside its garden is not its own', () => {
  for (const no of ['I am only a program.', 'The server hums tonight.', 'Three sessions are waiting!', 'As an AI I cannot sleep.', 'My tokens are nearly gone.', 'I live on a screen.', 'Is this a simulation?', 'I am a language model.', 'claude, are you there?', 'Your code is done.', 'I am made of pixels.', 'My A.I. heart']) {
    assert.ok(W.isOurs(no), no);
  }
  for (const own of ['The bell rang nine times.', 'My soup is nearly done.', 'Somebody is calling for you!', 'I said it in the rain.', 'Snow on the silo.', 'I am tired, and glad.', 'The old ones play tonight.', 'Le ciel, j\'ai froid.', 'It fits.', 'A codfish! No, a carp.']) assert.ok(!W.isOurs(own), own);
});

test('only what it says is said, and not what it does meanwhile', () => {
  const cases = [['*tilts head* Is it you?', 'Is it you?'], ['*Tilts head* Is it you?', 'Is it you?'], ['Good evening. *waves a paw*.', 'Good evening.'], ['*yawns*', ''], ['*yawns* *stretches* Morning.', 'Morning.'], ['*yawns*, what a day', 'what a day'],
    ['Look! *points at the oak* There.', 'Look!  There.'], ['*Smiling a little.* The bell!', 'The bell!'], ['Pilo: The soup is done.', 'The soup is done.'], ['**Pilo:** *hums* The soup is done.', 'The soup is done.'], ['Pilot whales: large.', 'Pilot whales: large.'],
    // Somebody tells of it.
    ['*Pilo tips its crest, eyes bright.*\n\nYou came back!', 'You came back!'], ["*Pilo's wings flutter.* Oh!", 'Oh!'], ['*A small voice in the grass:*\n\n"The storm is loud."', 'The storm is loud.'],
    ['Pilo, lying in the silo, the book closed: \u201cA small step brings more home.\u201d', 'A small step brings more home.'], ['*Pilo. That is a good name.*', '*Pilo. That is a good name.*'],
    ['*Rain taps the glass. Somewhere a pot is bubbling.*\n\n"Soup again, I think."', 'Soup again, I think.'],
    // There is nothing else, and nobody does "the moon".
    ['*the moon is so round tonight, like a bowl of milk*', '*the moon is so round tonight, like a bowl of milk*'], ['*yawns* *the moon is round*', '*the moon is round*'], ['*tilts its head*', ''],
    ['I read "Rain" again: a fine book.', 'I read "Rain" again: a fine book.'], ['The old one said: "Mind the pond", and I did.', 'The old one said: "Mind the pond", and I did.'],
    // What is said stays, all of it in stars too, and with more weight.
    ['*Snow on the meadow. Cold, clear, and I am content.*', '*Snow on the meadow. Cold, clear, and I am content.*'], ['*Evening. The bell rang.*', '*Evening. The bell rang.*'], ['*Stars over the silo!* Come and look.', '*Stars over the silo!* Come and look.'],
    ['I *love* this rain.', 'I *love* this rain.'], ['I am so *happy*', 'I am so *happy*'], ['It was *the best soup*.', 'It was *the best soup*.'], ['*Snow* on the silo!', '*Snow* on the silo!'], ['It was, *really*, a pike.', 'It was, *really*, a pike.'],
    ['7*9 is a lot, and 3*3 is less', '7*9 is a lot, and 3*3 is less'], ['* a star', '* a star']];
  for (const [reply, said] of cases) assert.strictEqual(W.spoken(reply, 'Pilo'), said, reply);
  assert.strictEqual(W.spoken('Pilo: hm'), 'Pilo: hm', 'nobody has said whose name that is');
  assert.strictEqual(W.spoken('Rain again.\n\n  *yawns*\n\n\t*stretches a little*\nCome in.', 'Pilo').replace(/\s+/g, ' '), 'Rain again. Come in.');
  // Whatever comes is read in no time.
  const t0 = process.hrtime.bigint();
  W.spoken('*a '.repeat(7000), 'Pilo'); W.isOurs('serve '.repeat(4000));
  for (const end of ['\n', '\r', '\u2028', '\n ', '.\n']) W.spoken(end.repeat(20_000 / end.length), 'Pilo');
  assert.ok(Number(process.hrtime.bigint() - t0) / 1e6 < 500);
});

void D;
