'use strict';
// The buddy's own mind. Once a day it thinks its day over and decides a few things by itself: what it may choose from
// goes by its age and by what there is, it is told no more than counts in fixed words, and nothing it answers is taken
// as it is.

const { test } = require('node:test');
const assert = require('node:assert');
const M = require('../lib/buddy/mind');
const S = require('../lib/buddy/state');
const L = require('../lib/buddy/lifebook');
const { THOUGHTS, FOUND } = require('../lib/buddy/thoughts');
const { soulOf } = require('../lib/buddy/soul');

const SEED = 'ab'.repeat(32);
const T0 = Date.UTC(2026, 11, 22, 9, 0);
const HOUSES = ['library', 'art-museum'];
const ALL = { home: true, ask: true, make: true };
const dayOf = (n) => new Date(Date.UTC(2026, 11, n)).toISOString().slice(0, 10);
/** Days that are over, from the first of December on, each with its counts, and today. */
const lived = (all) => [...all.map((d, i) => ({ day: dayOf(i + 1), bed: i, kind: 'calm', ...d })), { day: dayOf(all.length + 1), bed: 40, kind: null }];
/** A buddy of that age, with ways of its own if it has any. */
function member(stage = 'grown', ways = {}) {
  const m = structuredClone(S.living(S.hatch(S.freshState({ seed: SEED, now: T0 }), { client: 'desktop', now: T0 }).state));
  m.book = { ...L.newBook(), stage };
  Object.assign(m.ways, ways);
  return m;
}
const facts = (o = {}) => M.factsOf({ day: { day: '2026-12-22', bed: 1, kind: null, turns: 30, visits: 2 }, member: member(), houses: HOUSES, may: ALL, seed: SEED, ...o });
const read = (answer, f = facts()) => M.readThoughts(typeof answer === 'string' ? answer : JSON.stringify(answer), f);
const GOOD = { diary: 'I counted the clouds twice and got two answers.', mind: ['moon', 'cake'], wish: { kind: 'painting', about: 'our house by night' } };

test('all it can think of, find and do has a picture, and nothing has two names', () => {
  assert.deepStrictEqual(Object.keys(FOUND).sort(), Object.keys(M.THINGS).sort());
  assert.deepStrictEqual(Object.keys(M.POSES).sort(), Object.keys(M.PASTIMES).sort());
  for (const kind of ['text', 'painting', 'tune', 'postcard']) assert.ok(M.thoughtsOf({ wish: { kind }, mind: [] }).every((id) => Object.hasOwn(THOUGHTS, id)), kind);
  for (const all of [M.SPOTS, M.PASTIMES, M.THINGS, M.CORNERS]) assert.strictEqual(new Set(Object.values(all)).size, Object.keys(all).length);
});

test('it thinks each day over once, when it is in bed, or later when nobody was there to ask', () => {
  const days = lived([{ line: 'x' }, { line: '' }]);
  /** At that hour, in its bed or not. */
  const at = (hour, night, today = dayOf(3), all = days) => M.dueDay(all, { today, minuteOfDay: hour * 60, night });
  assert.deepStrictEqual([at(12, false), at(22.9, false), at(21, true), at(23.6, true)], [null, null, dayOf(3), dayOf(3)]);
  const done = days.with(2, { ...days[2], line: '' });
  assert.deepStrictEqual([at(23.6, true, dayOf(3), done), at(8, true, dayOf(4), done)], [null, null], 'also when nothing came of it');
  assert.deepStrictEqual([at(9, false, dayOf(4)), at(9, false, dayOf(5))], [dayOf(3), null], 'the day before can still be thought over, and one longer ago is gone');
  // For whoever is up with it after midnight the day goes on: it is over once both have gone to bed, or in the morning.
  assert.deepStrictEqual([at(0.5, false, dayOf(4)), at(4.9, false, dayOf(4)), at(2, true, dayOf(4)), at(5, false, dayOf(4))], [null, null, dayOf(3), dayOf(3)]);
  assert.strictEqual(M.dueDay([], { today: dayOf(1), minuteOfDay: 23 * 60, night: true }), null);
  // And not again when the record of it began anew.
  const due = (thought) => M.dueDay(days, { today: dayOf(3), minuteOfDay: 23 * 60, night: true, thought });
  assert.deepStrictEqual([due(null), due(dayOf(2)), due(dayOf(3))], [dayOf(3), dayOf(3), null]);
  // A day it has slept through, as its person was away for long, it has nothing to think of.
  const after = (hour, night, back) => M.dueDay(days, { today: dayOf(4), minuteOfDay: hour * 60, night, back });
  assert.deepStrictEqual([after(20, false, dayOf(4)), after(20, false, dayOf(3)), after(20, false, null)], [null, dayOf(3), dayOf(3)]);
  assert.strictEqual(M.dueDay(lived([{ line: 'x' }, {}, {}, {}]), { today: dayOf(4), minuteOfDay: 22 * 60, night: true, back: dayOf(4) }), dayOf(4), 'the one they came back on it has');
});

test('a time that is still to come holds nothing up', () => {
  assert.deepStrictEqual([['2026-12-20', 3], ['2026-12-19', 3], ['2026-12-25', 3], ['2041-01-01', 6]].map(([then, many]) => M.gone(then, '2026-12-22', many)), [false, true, true, true]);
  const chose = member('grown', { spot: 'tree', since: { spot: '2041-01-01', pastime: null } });
  assert.ok(Object.keys(facts({ member: chose }).offers.spots).length > 0);
});

test('what happens often is known after some days, by the last two weeks', () => {
  const late = (n, of = 14) => M.habitsOf(lived(Array.from({ length: of }, (_, i) => (i < n ? { late: 3 } : {})))).late;
  assert.deepStrictEqual([late(4, 4), late(4, 5), late(3), late(4), M.habitsOf(lived(Array(14).fill({ late: 2 }))).late], [false, true, false, true, false]);
  const often = (days) => Object.entries(M.habitsOf(lived(days))).filter(([, is]) => is).map(([k]) => k).join(' ');
  assert.strictEqual(often([...Array(10).fill({ late: 9, kind: 'busy', pets: 1, early: 1, fed: 1, balls: 2 }), ...Array(14).fill({ kind: 'quiet' })]), 'quiet', 'and forgotten when it is over');
  assert.strictEqual(often(Array(6).fill({ kind: 'busy', pets: 2 })), 'busy petted');
  assert.strictEqual(often([...Array(4).fill({}), ...Array(3).fill({ kind: 'stormy' })]), 'stormy');
  // When its person comes, and what they do with it: on many days, or on most.
  assert.deepStrictEqual([3, 4].map((n) => often([...Array(n).fill({ early: 1, fed: 1 }), ...Array(14 - n).fill({})])), ['', 'early fed']);
  assert.deepStrictEqual([6, 7].map((n) => often([...Array(n).fill({ evening: 2 }), ...Array(14 - n).fill({})])), ['', 'evening']);
  assert.strictEqual(often([{ balls: 1 }, { finds: 1 }, { lifts: 3 }, { balls: 1 }, {}, {}]), 'plays');
  assert.strictEqual(often([{ kites: 1 }, { roasts: 1 }, { stones: 3 }, { digs: 1 }, {}, {}]), 'plays');
});

test('a small one does as its parent did, and one that is older has ways of its own', () => {
  const open = (o) => Object.entries(facts(o).offers).filter(([, v]) => v && (typeof v === 'object' ? Object.keys(v).length : v)).map(([k]) => k).sort().join(' ');
  assert.strictEqual(open({ member: member('hatchling') }), 'ask mind');
  for (const stage of ['fledgling', 'grown', 'elder']) assert.strictEqual(open({ member: member(stage) }), 'ask corners make mind pastimes spots things', stage);
  assert.strictEqual(open({ may: {} }), 'mind pastimes spots');
  // What it chose itself stays for some days, and what it only has from its parent may go when it likes.
  const chose = (spot) => member('grown', { spot: 'tree', pastime: 'reading', since: { spot, pastime: null } });
  assert.deepStrictEqual(['2026-12-17', '2026-12-16', null].map((since) => open({ may: {}, member: chose(since) })), ['mind pastimes', 'mind pastimes spots', 'mind pastimes spots']);
});

test('it is offered what there is, and in another order every day', () => {
  const { offers } = facts({ home: [{ thing: 'bench', corner: 'tree' }, { thing: 'gnome', corner: 'library' }] });
  assert.deepStrictEqual([Object.keys(offers.spots).sort(), Object.keys(offers.corners).sort()], [['art-museum', 'library', 'meadow', 'silo', 'tree'], ['art-museum', 'door', 'meadow', 'path', 'silo']]);
  assert.ok(!('bench' in offers.things) && !('gnome' in offers.things) && Object.keys(offers.things).length === Object.keys(M.THINGS).length - 2);
  const none = facts({ home: Object.keys(M.CORNERS).slice(0, 5).map((corner, i) => ({ thing: Object.keys(M.THINGS)[i], corner })), houses: [] }).offers;
  assert.deepStrictEqual([none.things, none.corners], [{}, {}], 'without a corner that is free it brings nothing home');
  const order = (day) => Object.keys(M.factsOf({ day: { day, bed: 1, kind: null }, member: member(), houses: HOUSES, may: ALL, seed: SEED }).offers.things).join();
  assert.strictEqual(order('2026-12-22'), order('2026-12-22'));
  assert.ok(new Set([1, 2, 3, 4, 5, 6].map((n) => order(dayOf(n)))).size >= 5);
});

test('of its day it is told counts in fixed words, and nothing else gets there', () => {
  const day = { day: '2026-12-22', bed: 1, kind: null, turns: 31, sessions: 2, visits: 1, pets: 3, late: 4, works: 1, storm: 12.4, fog: 1, births: 1, secret: 'the budget', line: 'what I wrote' };
  const text = M.promptLines(facts({ day, before: lived(Array(8).fill({ late: 5, pets: 1, turns: 30 })).slice(0, -1) }));
  assert.deepStrictEqual(text.day, ['It was Tuesday, a day to remember.', 'I hatched.', 'My person came to the window once and petted me three times.', 'There was light behind the window until late.', 'Huginn told me of the other side: The bell in the workshop rang thirty-one times. Two new voices were there.', 'I made one thing.',
    'There was a storm over the garden for twelve minutes.', 'There was fog in the garden for one minute.', 'There is light behind the window until late on many days.', 'I am petted on most days.']);
  assert.ok(!/budget|what I wrote/.test(JSON.stringify([text, facts({ day })])));
  assert.deepStrictEqual(M.promptLines(facts({ day: { day: '2026-12-20', bed: 1, kind: 'quiet' } })).day, ['It was Sunday, a quiet day.', 'My person did not come to the window.']);
  assert.ok(!M.promptLines(facts({ day: { day: '2026-12-20', bed: 1, kind: 'quiet', late: 2 } })).day.join().includes('did not come'));
  const slept = (minutes) => M.promptLines(facts({ day: { day: '2026-12-20', bed: 1, kind: 'quiet', slept: minutes } })).day.at(-1);
  assert.deepStrictEqual([59, 60, 89, 700].map(slept), ['My person did not come to the window.', ...Array(2).fill('I was tired, and slept for one hour by day.'), 'I was tired, and slept for twelve hours by day.']);
  for (const made of [null, {}, { offers: {} }, JSON.parse(JSON.stringify(facts())), { ...facts() }]) assert.throws(() => M.promptLines(made), /factsOf/);
  // Nor can anything be put into what it did make.
  const f = facts();
  for (const into of [f, f.counts, f.habits, f.offers, f.offers.mind, f.offers.spots, f.offers.things]) assert.throws(() => { into.secret = 'the budget'; }, TypeError);
  // What is not open to it is not asked for.
  const { task } = M.promptLines(facts({ member: member('hatchling'), may: {} }));
  for (const what of ['spot', 'pastime', 'home', 'idea', 'make']) assert.ok(!task.includes(`\n"${what}": `) && text.task.includes(`\n"${what}": `), what);
});

test('what it answers is used as far as it was offered that', () => {
  const nothing = { diary: null, mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null };
  const all = { ...GOOD, spot: M.SPOTS.library, pastime: M.PASTIMES.humming, home: { thing: M.THINGS.bench, place: M.CORNERS.tree }, idea: null, make: true };
  assert.deepStrictEqual(read(all), { ...GOOD, spot: 'library', pastime: 'humming', home: { thing: 'bench', corner: 'tree' }, idea: null, make: true, calls: null, letter: null, name: null });
  assert.deepStrictEqual(read(`Here is my day:\n\`\`\`json\n${JSON.stringify(all)}\n\`\`\`\nGood night!`), read(all));
  assert.deepStrictEqual(read({ ...GOOD, spot: 'The Library', pastime: ' Humming a tune. ', home: { thing: 'bench', place: 'the tree' } }), { ...read(all), make: false }, 'said a little otherwise');
  // One thing that is odd takes nothing else with it.
  for (const [odd, left] of [[{ diary: 7 }, { diary: null }], [{ diary: '' }, { diary: null }], [{ mind: 'moon' }, { mind: ['moon'] }], [{ mind: ['the sea', 'moon', 'moon', 'cake', 'star', 'fish'] }, { mind: ['moon', 'cake', 'star'] }], [{ mind: { a: 1 } }, { mind: [] }],
    [{ wish: 'a painting' }, { wish: null }], [{ wish: { kind: 'film', about: 'x' } }, { wish: null }], [{ wish: { kind: 'tune', about: '' } }, { wish: null }],
    [{ spot: 'by the music hall' }, {}], [{ spot: 'constructor' }, {}], [{ pastime: ['napping'] }, {}], [{ home: { thing: 'a bench' } }, {}], [{ home: { thing: '__proto__', place: 'tree' } }, {}], [{ home: 'a bench' }, {}], [{ make: 'yes' }, {}]]) {
    assert.deepStrictEqual(read({ ...GOOD, ...odd }), { ...nothing, ...GOOD, ...left }, JSON.stringify(odd));
  }
  assert.deepStrictEqual(read(all, facts({ member: member('hatchling'), may: {} })), { ...nothing, ...GOOD }, 'what was not open to it that day is not taken');
  for (const no of ['', 'It was a nice day.', '{}', '[]', '{"diary": ', '{"spot": "beside the silo"}', '{"diary": null, "mind": [], "wish": null}']) assert.strictEqual(read(no), null, no);
});

test('who is old is asked for a letter to the child that comes next', () => {
  const old = facts({ member: member('elder'), may: { ...ALL, letter: true } });
  assert.match(M.promptLines(old).task, /\n"letter": "two or three sentences, at most 280 characters\. I am old now/);
  assert.ok(!M.promptLines(facts()).task.includes('letter'), 'and nobody else is');
  const letter = 'Count the ducks every morning. They change their number to see whether you notice. I wish you warm soup.';
  assert.deepStrictEqual([read({ ...GOOD, letter }, old).letter, read({ ...GOOD, letter }).letter], [letter, null]);
  const long = read({ ...GOOD, letter: `Dear child, see https://example.net/x\n${'and so on '.repeat(200)}` }, old).letter;
  assert.ok(long.length <= M.LETTER_MAX && long.length > M.LETTER_MAX - 20 && !/https|\n/.test(long), long);
  for (const none of [7, null, '', {}, ['x']]) assert.deepStrictEqual([read({ ...GOOD, letter: none }, old).letter, read({ ...GOOD, letter: none }, old).diary], [null, GOOD.diary], JSON.stringify(none));
});

test('and it gives that child a name', () => {
  const old = facts({ member: member('elder'), may: { letter: true, name: true }, names: ['Rasa', 'Umina'] });
  assert.match(M.promptLines(old).task, /\n"name": "the name I give that child: one word of 3 to 10 letters.*In my family there have been Rasa, Umina"$/m);
  assert.ok(!M.promptLines(facts({ names: ['Rasa'] })).task.includes('"name"'), 'and nobody else is asked for one');
  const name = (v, f = old) => read({ ...GOOD, name: v }, f).name;
  assert.deepStrictEqual(['Pilo', 'pilo', ' "PILO". ', 'L\u00f6wi'].map((v) => name(v)), ['Pilo', 'Pilo', 'Pilo', 'L\u00f6wi']);
  for (const no of ['umina', 'Pilo the Second', 'Bo', 'Pilopilopilo', 'Xqr', 'R2D2', 'null', '', 7, null, {}, ['Pilo'], 'https://pilo.example', 'person']) assert.strictEqual(name(no), null, JSON.stringify(no));
  assert.strictEqual(name('Pilo', facts()), null, 'nor is one taken that was not asked for');
  // A letter to somebody of a name that cannot be is not kept: both are asked for once more.
  const to = (said, letter) => { const t = read({ ...GOOD, name: said, letter }, old); return [t.name, t.letter]; };
  assert.deepStrictEqual(to('Pilo', 'Dear Pilo, count the ducks.'), ['Pilo', 'Dear Pilo, count the ducks.']);
  assert.deepStrictEqual(to('Umina', 'Dear Umina, count the ducks.'), [null, null]);
  assert.deepStrictEqual([to('Umina', 'Count the ducks.'), to('', 'Count the ducks.'), to(null, 'Count the ducks.')], Array(3).fill([null, 'Count the ducks.']));
  // Where only one of the two is still to be had, only that is asked for.
  const only = facts({ member: member('elder'), may: { name: true }, names: ['Rasa'] });
  assert.ok(M.promptLines(only).task.includes('\n"name": ') && !M.promptLines(only).task.includes('"letter"'));
});

test('once it knows its person a little it finds a name for them, and keeps that for a month', () => {
  const been = (n) => lived(Array(n).fill({ visits: 1 })).slice(0, -1);
  const day = { day: '2026-12-22', bed: 1, kind: null, visits: 1 };
  const asks = (o) => facts({ day, before: been(8), ...o }).offers.calls;
  const as = (stage, calls) => Object.assign(member(stage), { calls });
  assert.deepStrictEqual([3, 4].map((n) => asks({ before: been(n) })), [null, { now: null }], 'after five days with them');
  assert.strictEqual(asks({ before: lived(Array(20).fill({})).slice(0, -1) }), null, 'and not of somebody who never comes');
  assert.deepStrictEqual(['hatchling', 'fledgling', 'elder'].map((stage) => asks({ member: as(stage, null) })), [null, { now: null }, { now: null }]);
  // What its parent called them it may change whenever it likes, and its own when that is a month old.
  const own = (since) => asks({ member: as('grown', { name: 'Night Owl', since }) });
  assert.deepStrictEqual([null, '2026-11-22', '2026-11-23', '2041-01-01'].map(own), [{ now: 'Night Owl' }, { now: 'Night Owl' }, null, { now: 'Night Owl' }]);
  const task = (o) => M.promptLines(facts({ day, before: been(8), ...o })).task;
  assert.match(task(), /\n"call": "a nickname for my person, of one to three words/);
  assert.match(task({ member: as('grown', { name: 'Night Owl', since: null }) }), /\n"call": "a better nickname for my person than Night Owl, which is what I call them.*" if I have found one,/);
  assert.ok(!task({ before: [] }).includes('"call"'));

  const f = facts({ day, before: been(8) });
  const said = (v, of = f) => read({ ...GOOD, call: v }, of).calls;
  assert.deepStrictEqual(['night owl', '"Warm Hand"', 'my lamp keeper.', 'Keeper Of The Lamp', 'Early-Bird'].map((v) => said(v)), ['Night Owl', 'Warm Hand', 'Lamp Keeper', 'Keeper of the Lamp', 'Early-Bird']);
  for (const no of ['person', 'My person', 'the user', 'null', '', 'A', 'The One Who Comes So Late at Night', 'Owl 7', 'Somebody Extraordinarily Kind', 'see https://example.net/x', 7, null, {}, ['Owl']]) assert.strictEqual(said(no), null, JSON.stringify(no));
  assert.strictEqual(said('Night Owl', facts()), null, 'nor is one taken that was not asked for');
});

test('a name for them is never about their work, never one they have, and nothing anybody would mind being called', () => {
  const been = lived(Array(8).fill({ visits: 1 })).slice(0, -1);
  const of = (calls) => facts({ day: { day: '2026-12-22', bed: 1, kind: null, visits: 1 }, before: been, member: Object.assign(member('elder'), { calls }), may: { letter: true, name: true }, names: ['Rasa'] });
  for (const calls of [null, { name: 'Night Owl', since: null }]) assert.match(M.promptLines(of(calls)).task, /\n"call": .*, and never for their work[."]/);
  const read_ = (o, address) => M.readThoughts(JSON.stringify({ ...GOOD, ...o }), of(null), { theirs: M.wordsOfAddress(address) });
  const call = (v, address = 'jane.doe77@example.net') => read_({ call: v }, address).calls;
  for (const no of ['Test Mender', 'Tester of Snacks', 'Bug Hunter', 'Code Owl', 'Night Coder', 'Session Keeper', 'Test-Mender', 'Hard Worker', 'Claude Friend', 'Turn Finisher', 'Red Mender', 'Fixer', 'Homework Friend']) assert.strictEqual(call(no), null, no);
  for (const no of ['Jane', 'Dear Jane', 'Jane-Bird', 'Janey', 'J\u00e4ne', 'Friend Doe', 'Dumb One', 'Big-Idiot', '\u0421\u043e\u0432\u0430', 'Owl\u0334', '\uff2f\uff57\uff4c']) assert.strictEqual(call(no), null, no);
  assert.deepStrictEqual(['Lantern Keeper', 'Ball Bringer', 'Warm Hands', 'Keeper of Storms', 'Raccoon', 'Grass Whisperer', 'Zoe\u0308 Bird'].map((v) => call(v)), ['Lantern Keeper', 'Ball Bringer', 'Warm Hands', 'Keeper of Storms', 'Raccoon', 'Grass Whisperer', 'Zo\u00eb Bird']);
  assert.deepStrictEqual([call('Dear Jane', 'owner@example.net'), call('Dear Jane', null)], ['Dear Jane', 'Dear Jane'], 'where nothing says that this is who they are');
  assert.deepStrictEqual(['jane.doe77@example.net', 'JaneDoe@example.net', 'j.d@example.net', 'Zo\u00eb_M\u00fcller-1@example.net', '', null, undefined].map(M.wordsOfAddress), [['jane', 'doe'], ['janedoe'], [], ['zoe', 'muller'], [], [], []]);
  assert.deepStrictEqual(['me@janedoe.com', 'a@mail.jane-doe.co.uk', 'hello@gmail.com', 'kim.and.the.owl@example.net'].map(M.wordsOfAddress), [['janedoe'], ['jane', 'doe'], [], ['kim', 'owl']], 'behind the @, too, where that is their own, and not what a box is called');
  assert.strictEqual(call('Jane Doe', 'me@janedoe.com'), null);
  // So few letters are in many a good word by chance.
  assert.deepStrictEqual([call('Guardian', 'ian@example.net'), call('Big Heart', 'art@example.net'), call('Quiet One', 'jones@example.net'), call('Dear Ian', 'ian@example.net'), call('Robby', 'rob@example.net'), call('Friend Doe', 'janedoe@example.net')],
    ['Guardian', 'Big Heart', 'Quiet One', null, null, null]);
  const blind = M.readThoughts(JSON.stringify({ ...GOOD, call: 'Night Owl', name: 'Pilo' }), of(null), { theirs: null });
  assert.deepStrictEqual([blind.calls, blind.name, blind.diary !== null], [null, null, true], 'nobody can say whose name that is');
  // Nor does its child get their name, or one like that.
  const name = (v, address = 'janedoe@example.net') => read_({ name: v }, address).name;
  assert.deepStrictEqual(['Jane', 'Doe', 'Idiot', '\u0417\u043e\u044f', 'Pilo', 'L\u00f6wi'].map((v) => name(v)), [null, null, null, null, 'Pilo', 'L\u00f6wi']);
});

test('what its person plays with it, and when they come, is told of the day as counts', () => {
  const told = (o, before = []) => M.promptLines(facts({ day: { day: '2026-12-22', bed: 1, kind: 'calm', visits: 3, ...o }, before })).day.slice(1).filter((l) => l !== 'My person came to the window three times.');
  assert.deepStrictEqual(told({ early: 1, evening: 2, balls: 2, finds: 1, lifts: 4, fed: 1 }), ['My person threw me the ball twice, and I brought it back.', 'We played hide and seek, and they found me once.',
    'My person picked me up and put me down somewhere else four times.', 'My person gave me a treat.', 'They were here early in the morning.', 'They were here in the evening.']);
  assert.deepStrictEqual(told({ fed: 2 }), ['My person gave me two treats.']);
  // Out on its trip there are other games, and how they went.
  assert.deepStrictEqual(told({ kites: 1, roasts: 3, golden: 2, burnt: 1, stones: 4, hops: 6, digs: 2 }), ['My person flew my kite with me once, and I ran along underneath.',
    'We held something sweet over the fire three times. It came out golden twice. It burned once.', 'We skipped stones, and one of them hopped six times.', 'We looked for treasure twice: they pointed, and I dug.']);
  assert.deepStrictEqual(told({ roasts: 1, stones: 1 }), ['We held something sweet over the fire once.', 'We skipped stones.']);
  assert.deepStrictEqual(told({}, lived(Array(8).fill({ early: 1, evening: 1, balls: 1, fed: 1 })).slice(0, -1)),
    ['My person comes early in the morning on many days.', 'My person comes in the evening on most days.', 'My person plays with me on many days.', 'My person gives me treats on many days.']);
});

test('its own words are cleaned and cut, as all it says is', () => {
  const { diary, wish, idea } = read({ diary: `See [here](https://example.net/x) now\nand ${'on '.repeat(200)}`, mind: [], wish: { kind: 'text', about: 'w'.repeat(500) }, idea: { text: `I would like ${'to '.repeat(200)}`, size: 'meal' } });
  assert.ok(diary.length <= M.DIARY_MAX && !/https|\n|\]\(/.test(diary), diary);
  assert.ok(wish.about.length <= M.ABOUT_MAX && idea.text.length <= M.ASKS_MAX);
});

test('nothing it writes down speaks of what there is outside its garden', () => {
  const old = facts({ member: member('elder'), may: { ...ALL, letter: true, name: true }, names: ['Rasa'] });
  const said = read({ diary: 'The server hummed, and I am only a program.', mind: ['moon'], wish: { kind: 'text', about: 'my last session' }, idea: { text: 'I would like to paint a screen.', size: 'meal' }, letter: 'You are an AI, like me.', name: 'Pilo' }, old);
  assert.deepStrictEqual([said.diary, said.wish, said.idea, said.letter, said.mind, said.name], [null, null, null, null, ['moon'], 'Pilo'], 'it would know of that from then on');
  assert.strictEqual(read({ ...GOOD, diary: 'The bell in the workshop rang nine times, and I counted along.' }).diary, 'The bell in the workshop rang nine times, and I counted along.');
});

test('one that asks does not begin by itself as well', () => {
  const idea = { text: 'I would like to paint our house by night.', size: 'meal' };
  assert.deepStrictEqual([read({ ...GOOD, idea, make: true }).idea, read({ ...GOOD, idea, make: true }).make], [idea, false]);
  assert.strictEqual(read({ ...GOOD, idea: { ...idea, size: 'banquet' } }).idea.size, 'snack', 'and it asks for no more than it said');
  for (const none of [null, 'x', {}, { text: '' }, { size: 'feast' }]) assert.deepStrictEqual([read({ ...GOOD, idea: none, make: true }).idea, read({ ...GOOD, idea: none, make: true }).make], [null, true], JSON.stringify(none));
});

test('for some of the time it does what it likes best, the older it is the more, and for some more what is like it', () => {
  const share = (stage, pastime = 'painting') => { const m = member(stage, { pastime }); return Array.from({ length: 2000 }, (_, i) => M.poseAt(SEED, m, T0 + i * 20 * 60_000)).filter((p) => p === 'painting').length / 2000; };
  const [small, , grown, old] = ['hatchling', 'fledgling', 'grown', 'elder'].map((s) => share(s));
  assert.ok(small > 0.2 && small < grown && grown < old && old < 0.85, `${small} ${grown} ${old}`);
  // Nobody does something all the time, and everybody does other things as well. A new one, which likes nothing best yet, only looks about.
  const all = (m) => new Set(Array.from({ length: 2000 }, (_, i) => M.poseAt(SEED, m, T0 + i * 20 * 60_000)));
  for (const m of [member('elder', { pastime: 'watering' }), member('grown', { pastime: 'painting' })]) assert.ok(all(m).has(null) && all(m).size > 5, [...all(m)].join());
  assert.deepStrictEqual([...all(member('hatchling'))], [null]);
  const m = member('elder', { pastime: 'cooking' });
  const poses = Array.from({ length: 20 }, (_, i) => M.poseAt(SEED, m, T0 + i * 60_000));
  assert.ok(new Set(poses).size <= 2, 'and it stays at it for a while');
  assert.ok(Array.from({ length: 500 }, (_, i) => M.poseAt(SEED, m, T0 + i * 20 * 60_000, ['cooking', 'napping'])).every((p) => p !== 'stirring' && p !== 'napping'), 'nor does it what cannot be done just now');
});

test('its soul knows its ways, and from whom it has them', () => {
  const m = member('grown', { spot: 'tree', pastime: 'watering' });
  m.wish = { kind: 'tune', about: 'rain on the silo' };
  const parent = { name: 'Rasa', ways: { spot: 'tree', pastime: 'reading' } };
  const ways = M.waysOf(m, parent, { late: true });
  assert.deepStrictEqual(ways, ["The place I like best is under the family's tree, as Rasa did.", 'What I like to do best is watering the flowers.', 'I would like to make a tune about rain on the silo.',
    'There is often light behind the window until late. Then I take a walk with my lantern, to keep my person company.']);
  assert.deepStrictEqual(M.waysOf(member(), null, M.habitsOf([])), []);
  const calls = { name: 'Night Owl', since: null };
  const them = (p) => M.waysOf(Object.assign(member(), { calls }), p, {});
  assert.deepStrictEqual([them(null), them({ ...parent, calls })], [['My own name for my person is Night Owl. I use it when I greet them, or write of them.'], ['My own name for my person is Night Owl, as Rasa called them. I use it when I greet them, or write of them.']]);
  assert.ok(soulOf(m.genome, { ways }).includes(`## My ways\n\n- ${ways[0]}\n`) && !soulOf(m.genome).includes('My ways'));
});

test('what is on its mind is seen as pictures, what it would like to make first', () => {
  const m = { wish: { kind: 'postcard', about: 'x' }, mind: ['moon', 'ship', 'cake'] };
  assert.deepStrictEqual(M.thoughtsOf(m), ['ship', 'moon', 'cake']);
  assert.deepStrictEqual(M.thoughtsOf({ wish: null, mind: [] }), []);
});
