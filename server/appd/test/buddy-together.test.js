'use strict';
// What the family does together at home: a story an old one tells of an evening, music on Sundays, and the rockets for something large.
// When each of them is, what is told and shown of it, and what keeps it away.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const T = require('../lib/buddy/together');
const R = require('../lib/buddy/rockets');
const H = require('../lib/buddy/huginn');
const G = require('../lib/buddy/garden');
const S = require('../lib/buddy/state');
const D = require('../lib/buddy/days');
const MIND = require('../lib/buddy/mind');
const FR = require('../lib/buddy/frames');
const { genomeFromSeed } = require('../lib/buddy/genome');
const { BAND, outsideSheet, placeOf } = require('../lib/buddy/outside');
const { THOUGHTS } = require('../lib/buddy/thoughts');
const { dayAfter } = require('../lib/buddy/outing');
const { USAGE, MIN, DAY, GROWN, scratch, file, fakeTalker, timed, plan } = require('./fixtures/buddy-rig');
const { works } = require('./fixtures/buddy-works');

const SEEDS = Array.from({ length: 40 }, (_, i) => (i + 16).toString(16).repeat(32));
const daysFrom = (from, many) => Array.from({ length: many }, (_, n) => dayAfter(from, n));

// ---- a story of an evening -----------------------------------------------------------------------------------------------------

test('an old one tells something on one evening of four, never on one on which Huginn looks in, and on others for each family', () => {
  const days = daysFrom('2027-01-01', 800);
  const all = SEEDS.map((seed) => days.flatMap((day, n) => (T.tellsOn(seed, day) ? [n] : [])));
  for (const [i, its] of all.entries()) {
    assert.ok(its.length >= 199 && its.length <= 201, `${its.length} of ${days.length}`);
    assert.deepStrictEqual(its.filter((n) => H.comesOn(SEEDS[i], days[n])), []);
  }
  // Each of the four has its turn.
  assert.strictEqual(new Set(all[0].map((n) => (Date.parse(`${days[n]}T00:00:00Z`) / DAY) % 4)).size, 4);
  assert.strictEqual(new Set(all.map(String)).size, SEEDS.length);
  assert.deepStrictEqual([0, 19 * 60 - 1, 19 * 60, 23 * 60 + 59].map(T.isEvening), [false, false, true, true]);
});

const entry = (day, more = {}) => ({ day, kind: 'calm', line: `It was ${day}.`, goes: null, story: null, ...more });
const EVENINGS = daysFrom('2027-01-01', 120);

test('it tells what nobody has heard yet, out of the diary of one of those who are there', () => {
  const diaries = [[1, daysFrom('2026-03-01', 20).map((d) => entry(d))], [2, daysFrom('2026-06-01', 30).map((d) => entry(d))], [3, []], [4, [entry('2026-09-01', { line: null }), entry('2026-09-02', { line: ' ' })]]];
  let told = null;
  const heard = [];
  for (const day of EVENINGS.slice(0, 50)) {
    const tale = T.taleOf(SEEDS[0], day, diaries, told ? told.of : []);
    assert.deepStrictEqual(T.taleOf(SEEDS[0], day, diaries, told ? told.of : []), tale, 'the same for whoever asks');
    const its = diaries.find(([by]) => by === tale.by)[1].find((d) => d.day === tale.of);
    assert.strictEqual(tale.text, its.line);
    heard.push(tale.of);
    told = T.toldOn(told, day, tale);
    assert.deepStrictEqual([told.day, told.by, told.of], [day, tale.by, heard]);
  }
  // All fifty of them, each once. From then on one that was told long ago.
  assert.strictEqual(new Set(heard).size, 50);
  for (const day of EVENINGS.slice(50)) {
    const tale = T.taleOf(SEEDS[0], day, diaries, told.of);
    assert.ok(!told.of.slice(-T.AGAIN).includes(tale.of), day);
    told = T.toldOn(told, day, tale);
    assert.strictEqual(told.of.length, 50);
  }
});

test('with next to nothing in their diaries they tell it once, and not again and again', () => {
  const few = [[1, daysFrom('2026-03-01', 3).map((d) => entry(d))]];
  let told = null;
  for (const day of EVENINGS.slice(0, 3)) told = T.toldOn(told, day, T.taleOf(SEEDS[1], day, few, told ? told.of : []));
  assert.strictEqual(T.taleOf(SEEDS[1], EVENINGS[3], few, told.of), null);
  for (const none of [[], [[1, []]], [[1, [entry('2026-03-01', { line: '' })]]]]) assert.strictEqual(T.taleOf(SEEDS[1], EVENINGS[0], none), null);
});

test('the story of a trip is told rather than the line of that day, and a day on which something happened more often', () => {
  const tale = T.taleOf(SEEDS[2], EVENINGS[0], [[1, [entry('2026-03-01', { story: 'I walked up to the snow.' })]]]);
  assert.deepStrictEqual([tale.text, tale.of, tale.by, tale.clouds[0]], ['I walked up to the snow.', '2026-03-01', 1, 'snowman']);
  const diary = [[1, daysFrom('2026-03-01', 40).map((d, i) => entry(d, { kind: i % 10 ? 'calm' : 'stormy' }))]];
  const stormy = daysFrom('2027-01-01', 400).filter((day) => { const { of } = T.taleOf(SEEDS[3], day, diary); return diary[0][1].find((d) => d.day === of).kind === 'stormy'; }).length;
  assert.ok(stormy > 250 && stormy < 370, `${stormy} of 400, where one day of ten was one`);
});

test('what is in the clouds is what its words name, in their order, and else what such a day is like', () => {
  const of = (line, kind = 'calm') => T.cloudsOf(entry('2026-03-01', { line, kind }));
  assert.deepStrictEqual(of('I sat by the pond, hummed a tune, and then it snowed.'), ['fish', 'tune', 'snowman']);
  assert.deepStrictEqual(of('A kite!'), ['kite', 'sun', 'flower']);
  // A word is a word of its own.
  assert.deepStrictEqual(of('The season wore on; I started late, and the scold went home.'), ['home', 'sun', 'flower']);
  const some = ['Rain, and my umbrella.', 'The moon and the stars.', 'An egg, a hug, soup and cake.', 'I read, sang, painted, sailed, climbed.', 'A lantern, a cookie, a sock, some cheese.', 'Mm.'];
  for (const kind of [...D.KINDS, null]) for (const line of some) {
    const clouds = of(line, kind);
    assert.ok(clouds.length === 3 && new Set(clouds).size === 3 && clouds.every((id) => Object.hasOwn(THOUGHTS, id)), `${kind} ${line}: ${clouds}`);
  }
});

test('so many of the days it was about are remembered, each once', () => {
  let told = null;
  const days = daysFrom('2020-01-01', T.TOLD_MOST + 20);
  for (const of of days) told = T.toldOn(told, '2027-01-01', { by: 1, of });
  assert.deepStrictEqual(told.of, days.slice(20));
  assert.deepStrictEqual(T.toldOn(told, '2027-01-02', { by: 2, of: days[40] }).of.slice(-2), [days.at(-1), days[40]]);
  assert.strictEqual(T.toldOn(told, '2027-01-02', { by: 2, of: days[40] }).of.length, T.TOLD_MOST);
  assert.deepStrictEqual(T.didOn(told, '2027-01-01', () => 'Moss'), ['This evening Moss came down from the tree and told us a story out of its diary.']);
  assert.deepStrictEqual([T.didOn(told, '2027-01-02', () => 'Moss'), T.didOn(null, '2027-01-01', () => 'Moss')], [[], []]);
  assert.ok(T.didOn(told, '2027-01-01', () => null)[0].startsWith('This evening one of the old ones came'));
});

test('they sit by the silo for that, each with a place of its own, and what they need is on the grass', () => {
  for (const elders of [[1], Array.from({ length: 12 }, (_, i) => i + 1)]) {
    const land = G.garden({ night: true, elders });
    const { at, seats } = land.hears;
    const all = [at, ...seats];
    for (const [x, y] of all) assert.ok(x > land.roam[0] && x < land.roam[1] && y >= land.floor[0] && y <= land.floor[1], `${x}, ${y}`);
    for (const [i, a] of all.entries()) for (const b of all.slice(i + 1)) assert.ok(Math.abs(a[0] - b[0]) >= 30, `${a} and ${b}`);
    // It sits left of the buddy, and the others on the other side.
    assert.ok(seats[0][0] < at[0] && seats.slice(1).every(([x]) => x > at[0]));
  }
});

// ---- music on Sundays ------------------------------------------------------------------------------------------------------------

test('they play on Sunday afternoons, as long as it is light', () => {
  const on = (weekday, minuteOfDay, dark = false) => T.isMusic({ weekday, minuteOfDay, dark });
  assert.deepStrictEqual([on(0, 14 * 60 - 1), on(0, 14 * 60), on(0, 17 * 60 - 1), on(0, 17 * 60), on(0, 15 * 60, true)], [false, true, true, false, false]);
  for (const weekday of [1, 2, 3, 4, 5, 6]) assert.strictEqual(on(weekday, 15 * 60), false);
});

test('each has its place before the music hall, with what it plays before it', () => {
  const { stand, right, things, way } = placeOf('home', 'plays', { folk: [7, 3] });
  assert.deepStrictEqual([right, way, things.map((q) => q.id)], [true, [], ['old-7', 'drum', 'old-3', 'horn', 'notes-2', 'notes', 'guitar']]);
  assert.deepStrictEqual(things.filter((q) => q.front).map((q) => q.id), ['notes', 'guitar']);
  assert.deepStrictEqual(placeOf('home', 'plays', { folk: [3] }).things.map((q) => q.id), ['old-3', 'drum', 'notes', 'guitar']);
  const hall = G.PLACES['music-hall'];
  const feet = [stand, ...BAND.map((one) => one.at)];
  for (const [x, y] of feet) assert.ok(Math.abs(x - hall) < 80 && y > G.TURF + 16 && y <= G.TURF + 42);
  for (const [i, a] of feet.entries()) for (const b of feet.slice(i + 1)) assert.ok(Math.abs(a[0] - b[0]) >= 32);
  for (const night of [false, true]) for (const id of ['drum', 'horn', 'notes-2']) {
    const { size, foot, frames, clips } = outsideSheet(id, { to: 'home', night });
    assert.ok(size <= 192 && foot.every((n) => n >= 0 && n < size) && frames.every((f) => f.length === size) && clips.now.every(([n, ms]) => frames[n] && ms > 0), id);
  }
});

test('a nest whose old one is down on the grass is the same nest, with nobody in it', () => {
  const look = genomeFromSeed(SEEDS[4]);
  for (const o of [{}, { night: true, asleep: false }, { dusk: true }, { weather: 'storm' }]) {
    const [there, gone] = [FR.elderSheet(look, o), FR.elderSheet(look, { ...o, gone: true })];
    assert.deepStrictEqual([gone.size, gone.frames.length, Object.keys(gone.clips)], [there.size, 1, Object.keys(there.clips)]);
    let same = 0;
    gone.frames[0].forEach((row, y) => [...row].forEach((c, x) => { if (c !== '.') { same += 1; assert.strictEqual(gone.palette[c], there.palette[there.frames[0][y][x]], `${x}, ${y}`); } }));
    assert.ok(same > 40, `${same}`);
    assert.ok(there.frames[0].join('').replaceAll('.', '').length > same + 100);
  }
});

// ---- the rockets -------------------------------------------------------------------------------------------------------------------

const PLAIN = daysFrom('2027-02-01', 20).map((day) => ({ day, kind: 'calm', turns: 40 }));
const TODAY = '2027-02-21';
const due = (today, more = {}, on = TODAY, days = PLAIN) => R.dueOn([...days, { day: TODAY, kind: null, ...today }], on, { ...R.newRockets(), ...more });

test('it lights them for a project that is done and for a very long day, on that evening or one of the two after it', () => {
  const [project, long] = [{ day: TODAY, why: 'project', many: 1 }, { day: TODAY, why: 'day', many: 0 }];
  assert.deepStrictEqual(due({ projects: 1 }), project);
  assert.deepStrictEqual([99, 100].map((turns) => due({ turns })), [null, long]);
  assert.strictEqual(due({ turns: 60 }), null);
  assert.deepStrictEqual([1, 2, 3].map((n) => due({ projects: 1 }, {}, dayAfter(TODAY, n))), [project, project, null]);
  // Once, and whatever was before that is over.
  assert.strictEqual(due({ projects: 1 }, { day: TODAY, many: 1 }), null);
  assert.strictEqual(R.dueOn([...PLAIN, { day: '2027-02-21', projects: 1 }, { day: '2027-02-22', turns: 3 }], '2027-02-22', { ...R.newRockets(), day: '2027-02-21', many: 1 }), null);
  assert.strictEqual(R.dueOn([], TODAY, R.newRockets()), null);
  // One still to come is of a clock that was wrong.
  assert.strictEqual(R.dueOn([...PLAIN, { day: '2027-03-21', projects: 1 }], TODAY, R.newRockets()), null);
});

test('one that is over only after they were lit has its rockets on the next evening', () => {
  const lit = R.litOn(R.newRockets(), due({ projects: 1 }), TODAY);
  assert.deepStrictEqual([due({ projects: 1 }, lit), due({ projects: 2 }, lit)], [null, null], 'once in an evening is enough');
  const next = (n) => [due({ projects: 1 }, lit, dayAfter(TODAY, n)), due({ projects: 2 }, lit, dayAfter(TODAY, n))];
  assert.deepStrictEqual([next(1), next(2), next(3)], [[null, { day: TODAY, why: 'project', many: 2 }], [null, { day: TODAY, why: 'project', many: 2 }], [null, null]]);
  // After those for a long day, too.
  const long = R.litOn(R.newRockets(), due({ turns: 200 }), TODAY);
  assert.deepStrictEqual([due({ turns: 200 }, long, dayAfter(TODAY, 1)), due({ turns: 200, projects: 1 }, long, dayAfter(TODAY, 1))], [null, { day: TODAY, why: 'project', many: 1 }]);
});

test('long days are rare: none while nobody knows what is usual, and one in a week', () => {
  assert.strictEqual(due({ turns: 5_000 }, {}, TODAY, PLAIN.slice(-3)), null);
  // Where next to nothing is done on other days a little more is not a long day.
  assert.strictEqual(due({ turns: 50 }, {}, TODAY, PLAIN.map((d) => ({ ...d, turns: 5 }))), null);
  assert.deepStrictEqual([6, 7].map((n) => due({ turns: 200 }, { long: dayAfter(TODAY, -n), day: dayAfter(TODAY, -n) })), [null, { day: TODAY, why: 'day', many: 0 }]);
  // A project is not kept waiting by that.
  assert.deepStrictEqual(due({ turns: 200, projects: 2 }, { long: dayAfter(TODAY, -1), day: dayAfter(TODAY, -1) }), { day: TODAY, why: 'project', many: 2 });
  const lit = R.litOn({ ...R.newRockets(), long: '2027-02-01', asked: 5 }, { day: TODAY, why: 'project', many: 1 }, dayAfter(TODAY, 1));
  assert.deepStrictEqual(lit, { day: TODAY, long: '2027-02-01', lit: dayAfter(TODAY, 1), why: 'project', many: 1, asked: 5, heard: [] });
  assert.strictEqual(R.litOn(lit, { day: TODAY, why: 'day', many: 0 }, TODAY).long, TODAY);
  assert.deepStrictEqual([R.didOn(lit, dayAfter(TODAY, 1)).length, R.didOn(lit, TODAY).length, R.didOn(R.newRockets(), TODAY).length], [1, 0, 0]);
});

test('three stand on the grass, burn one after the other and are gone, and each opens as it goes', () => {
  for (const night of [false, true]) {
    const { size, foot, frames, clips, palette } = R.rocketsSheet(night);
    assert.ok(size <= 64 && foot[1] < size && Object.keys(clips).join() === 'now,lit');
    const many = (n) => frames[n].join('').replaceAll('.', '').length;
    const [all, none] = [many(clips.now[0][0]), many(clips.lit.at(-1)[0])];
    assert.ok(all > 150 && none === 0, `${all}, ${none}`);
    // As each of them goes there is one less, at the moment it is said to open into something.
    let ms = 0;
    const goes = [];
    clips.lit.forEach(([n, long], i) => { if (i && many(n) < many(clips.lit[i - 1][0]) - 40) goes.push(ms); ms += long; });
    assert.deepStrictEqual(goes, R.OPENS.map((o) => o.after));
    assert.ok(Object.keys(palette).length < 60);
  }
  for (const { into, at: [x, y], colours } of R.OPENS) assert.ok(['flower', 'rings', 'willow', 'heart'].includes(into) && Math.abs(x) <= 12 && y < -90 && colours.length === 2 && colours.every((c) => /^#[0-9a-f]{6}$/.test(c)));
});

// ---- on a server ---------------------------------------------------------------------------------------------------------------------

const SEED = '14'.repeat(32);
/** Seven in the morning of a Sunday in spring, and the evening of a day after it on which there is something told. */
const SUNDAY = '2027-03-07';
const TELLS = daysFrom(dayAfter(SUNDAY, 1), 12).find((day) => T.tellsOn(SEED, day));
const start = (day, minute = 7 * 60) => Date.parse(`${day}T00:00:00Z`) + minute * MIN;
/** Its clock is that of UTC until the end of March, and it is dark there by seven. */
const LONDON = { name: 'London', area: 'England', country: 'United Kingdom', north: 51.51, east: -0.13, tz: 'Europe/London' };
const thoughts = { ok: true, usage: USAGE, thoughts: { diary: 'A day.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null } };

/** A family of so many generations, the last of which is grown and lives: at home, in the morning of [day], each with what is [written] of its days. */
async function family(day, { generations = 3, written = true, tunes = 1, place = LONDON, more = {}, ...rig } = {}) {
  const from = start(day);
  const born = from - 120 * DAY;
  let st = S.hatch(S.freshState({ seed: SEED, now: born }), { client: 'desktop', now: born, tz: 'UTC' }).state;
  for (let g = 1; g < generations; g++) st = S.climbed(S.hatch(S.writeLife(st, 1e9, born + g * 20 * DAY).state, { client: 'desktop', now: born + (g * 20 + 2) * DAY }).state, g);
  st = S.lived(st, { inputTokens: GROWN, outputTokens: 0 }, from - 5 * DAY).state;
  const days = daysFrom(dayAfter(day, -118), 110).map((d, i) => {
    const by = Math.min(generations, 1 + Math.floor((i + 2) / 21));
    return { day: d, bed: i % 60, kind: 'calm', turns: 30, ...(written && { line: `Day ${i} of generation ${by}.`, by }) };
  });
  const dir = scratch();
  fs.mkdirSync(path.join(dir, 'buddy'));
  fs.writeFileSync(file(dir, 'state.json'), JSON.stringify({
    ...st, settings: { ...st.settings, place }, party: null, news: [], days, rest: { ...st.rest, seenAt: from }, mind: { ...st.mind, madeAt: from - DAY }, ...more,
  }));
  const all = tunes ? works('music-hall', tunes) : [];
  for (const f of ['works.json', 'works.backup.json']) fs.writeFileSync(file(dir, f), JSON.stringify({ v: 1, seq: 40, works: all }));
  const talker = fakeTalker();
  const { say } = talker;
  talker.say = async function (input) { this.next.length = 0; if (input.task === 'day') this.next.push(thoughts); return say.call(this, input); };
  const w = await timed({ start: from, talker, dataDir: dir, readPlan: () => plan(30, 40), ...rig });
  const body = async (p) => (await w.call('GET', p)).body;
  Object.assign(w, {
    garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy?client=desktop'), st: () => w.hub.state(), sheet: (q) => w.call('GET', `/v1/buddy/sheet?of=${q}`),
    /** On to that minute of that day, with its person there all the way. */
    goTo: async (on, minute, every = 20) => {
      while (w.now() < start(on, minute)) { w.go(Math.min(every, (start(on, minute) - w.now()) / MIN)); await w.buddy(); await w.tick(); }
    },
  });
  await w.buddy(); await w.tick();
  return w;
}
const HOUR = 60;

test('on a Sunday afternoon two of the old ones play with it before the music hall, and their nests are empty', async () => {
  const w = await family(SUNDAY);
  try {
    await w.goTo(SUNDAY, 14 * HOUR - 1);
    const before = await w.garden();
    assert.notStrictEqual(before.busy && before.busy.does, 'plays');
    const small = (await w.sheet('meadow')).body.key;
    await w.goTo(SUNDAY, 14 * HOUR);
    const { busy, sheets, waits } = await w.garden();
    assert.strictEqual(waits, undefined);
    assert.deepStrictEqual([busy.does, busy.right, busy.by, busy.way, busy.tune, busy.things.map((q) => q.id)], ['plays', true, null, [], 'w3', ['old-2', 'drum', 'old-1', 'horn', 'notes-2', 'notes', 'guitar']]);
    for (const { id, at, sheet } of busy.things) {
      const { status, body } = await w.sheet(`outside&id=${id}`);
      assert.deepStrictEqual([status, body.key, at.length, Array.isArray(body.clips.now)], [200, sheet, 2, true], id);
    }
    assert.notStrictEqual(busy.things[0].sheet, busy.things[2].sheet);
    // They are down there, and not in their nests; and they have come before nobody's eyes.
    for (const n of [1, 2]) {
      const { body } = await w.sheet(`elder&generation=${n}`);
      assert.deepStrictEqual([body.key === sheets.elders[n], sheets.elders[n] !== before.sheets.elders[n], body.frames.length], [true, true, 1], `${n}`);
    }
    const view = await w.buddy();
    assert.deepStrictEqual([view.busy, view.buddy.mood.pose, view.waits], [{ does: 'plays', right: true, inside: null }, 'humming', null]);
    // Whoever has only the small picture sees them there, too.
    const { body } = await w.sheet('meadow');
    assert.ok(body.key !== small && body.rows.length === body.tall);
    await w.goTo(SUNDAY, 17 * HOUR);
    const after = await w.garden();
    assert.notStrictEqual(after.busy && after.busy.does, 'plays');
    assert.deepStrictEqual(after.sheets.elders, before.sheets.elders);
    assert.strictEqual((await w.sheet('outside&id=drum')).status, 404);
    // Not on the next day.
    await w.goTo(dayAfter(SUNDAY, 1), 15 * HOUR);
    const monday = await w.garden();
    assert.ok(!monday.busy || monday.busy.does !== 'plays');
  } finally { await w.close(); }
});

test('there is no music without an old one, without a tune of theirs, and while a prompt waits', async () => {
  for (const [name, o, does] of [['a first one', { generations: 1 }, null], ['no music hall', { tunes: 0 }, null], ['one old one', { generations: 2 }, 'plays']]) {
    const w = await family(SUNDAY, o);
    try {
      await w.goTo(SUNDAY, 15 * HOUR);
      const { busy } = await w.garden();
      assert.strictEqual(busy && busy.does === 'plays' ? 'plays' : null, does, name);
      if (does) {
        assert.deepStrictEqual(busy.things.map((q) => q.id), ['old-1', 'drum', 'notes', 'guitar']);
        // Its person is needed: it stops, and the old one is in its nest again.
        const nest = (await w.garden()).sheets.elders[1];
        w.look({ name: 'a', state: 'attention', stateSince: Math.floor(w.now() / 1000) });
        await w.tick();
        const { busy: now, sheets } = await w.garden();
        const { buddy } = await w.buddy();
        assert.deepStrictEqual([buddy.mood.pose, now, sheets.elders[1] !== nest], ['waiting', null, true]);
      }
    } finally { await w.close(); }
  }
});

test('of an evening one of them comes down and tells what is in its diary, before the eyes of its person, and once', async () => {
  const w = await family(dayAfter(TELLS, -1));
  try {
    await w.goTo(TELLS, 19 * HOUR - 1);
    assert.deepStrictEqual([(await w.garden()).telling, (await w.buddy()).waits], [null, null]);
    await w.goTo(TELLS, 19 * HOUR);
    const { telling, sheets, busy } = await w.garden();
    assert.deepStrictEqual([telling.day, telling.old.length, telling.old[0], busy], [TELLS, 2, telling.by, null]);
    const { family: all } = await w.garden();
    assert.strictEqual(telling.name, all.find((m) => m.generation === telling.by).name);
    assert.deepStrictEqual([telling.text, telling.clouds.length], [w.st().days.find((d) => d.day === telling.of).line, 3]);
    assert.ok(telling.text.endsWith(`of generation ${telling.by}.`), telling.text);
    assert.strictEqual((await w.buddy()).waits, 'telling');
    // It reads; the others listen.
    for (const n of telling.old) { const { status, body } = await w.sheet(`old&generation=${n}`); assert.deepStrictEqual([status, body.key], [200, sheets.old[n]]); }
    for (const id of telling.clouds) assert.strictEqual((await w.sheet(`thought&id=${id}`)).status, 200);
    assert.strictEqual(Object.keys(sheets.old).length, 2);
    // It waits for somebody who looks, and is the same meanwhile.
    await w.goTo(TELLS, 20 * HOUR);
    assert.deepStrictEqual((await w.garden()).telling, telling);
    const calls = w.talker.calls.length;
    assert.deepStrictEqual((await w.call('POST', '/v1/garden/telling', { day: dayAfter(TELLS, -1) })).body.telling, telling);
    assert.strictEqual(w.st().told, null);
    const { status, body } = await w.call('POST', '/v1/garden/telling', { day: TELLS });
    assert.deepStrictEqual([status, body, w.st().told], [200, { telling: null }, { day: TELLS, by: telling.by, of: [telling.of] }]);
    const after = await w.garden();
    assert.deepStrictEqual([after.telling, after.sheets.old, (await w.buddy()).waits, w.talker.calls.length], [null, {}, null, calls]);
    assert.strictEqual((await w.sheet(`old&generation=${telling.by}`)).status, 404);
    // Said again it changes nothing.
    await w.call('POST', '/v1/garden/telling', { day: TELLS });
    assert.strictEqual(w.st().told.of.length, 1);
    // It is something to write about.
    await w.goTo(dayAfter(TELLS, 1), 12 * HOUR);
    const day = w.talker.calls.filter((c) => c.task === 'day').at(-1);
    assert.ok(JSON.stringify(day).includes('came down from the tree and told us a story out of its diary'), 'its thoughts about that day are told of it');
  } finally { await w.close(); }
});

test('nobody tells anything when they have gone to bed, on a trip, beside an egg, in a storm, or with nothing in their diaries', async () => {
  const w = await family(TELLS);
  try {
    await w.goTo(TELLS, 23 * HOUR - 1);
    assert.strictEqual((await w.garden()).telling.day, TELLS);
    await w.goTo(TELLS, 23 * HOUR);
    assert.strictEqual((await w.garden()).telling, null);
  } finally { await w.close(); }
  const far = { seq: 1, to: 'woods', phase: 'there', at: start(TELLS) - DAY, ready: null, day: dayAfter(TELLS, -1), from: 600, why: 'I want to.', finds: [], foundOn: null, made: null, story: null };
  for (const [name, o] of [['a first one', { generations: 1 }], ['nothing written', { written: false }], ['on a trip', { more: { outing: far } }]]) {
    const v = await family(TELLS, o);
    try {
      if (name === 'on a trip') assert.strictEqual(v.st().outing.phase, 'there');
      await v.goTo(TELLS, 20 * HOUR);
      assert.deepStrictEqual([(await v.garden()).telling, (await v.buddy()).waits], [null, null], name);
      assert.deepStrictEqual((await v.call('POST', '/v1/garden/telling', { day: TELLS })).body, { telling: null });
      assert.strictEqual(v.st().told, null);
    } finally { await v.close(); }
  }
});

/** Projects that were over at these times, for whoever asks since when. */
const doneAt = (...times) => (since) => times.filter((at) => at > since);
/** A plain day with neither Huginn nor a story, nor a Sunday, on the evening of it or on the next two. */
const PLAIN_DAY = daysFrom('2027-03-01', 24).find((day) => [0, 1, 2].every((n) => !T.tellsOn(SEED, dayAfter(day, n))));

test('for a project that is done it lights three rockets as soon as it is dark, once', async () => {
  let done = [];
  const asked = [];
  const w = await family(PLAIN_DAY, { projectsDone: (since) => { asked.push(since); return doneAt(...done)(since); } });
  try {
    await w.goTo(PLAIN_DAY, 12 * HOUR);
    assert.deepStrictEqual([(await w.garden()).rockets, w.st().rockets.asked], [null, 0]);
    assert.strictEqual(asked[0], w.st().hatch.at, 'those that were over before they met are nothing to it');
    done = [w.now() - 3 * MIN, w.now() - MIN];
    await w.goTo(PLAIN_DAY, 13 * HOUR);
    assert.deepStrictEqual([w.st().rockets.asked, w.st().rockets.heard, w.st().days.at(-1).projects], [done[1], done, 2]);
    const waits = await w.garden();
    assert.deepStrictEqual([waits.rockets.day, waits.rockets.why, waits.rockets.now, waits.sheets.rockets, (await w.buddy()).waits], [PLAIN_DAY, 'project', false, null, null]);
    assert.strictEqual((await w.sheet('rockets')).status, 404);
    // Not by day, whoever says so.
    assert.strictEqual((await w.call('POST', '/v1/garden/rockets', { day: PLAIN_DAY })).body.rockets.now, false);
    assert.strictEqual(w.st().rockets.day, null);
    await w.goTo(PLAIN_DAY, 18 * HOUR + 30);
    const { rockets, sheets, busy } = await w.garden();
    assert.deepStrictEqual([rockets.now, busy, (await w.buddy()).waits], [true, null, 'rockets']);
    const { status, body } = await w.sheet('rockets');
    assert.deepStrictEqual([status, body.key], [200, sheets.rockets]);
    const land = (await w.sheet('garden')).body;
    for (const [x, y] of [rockets.at, rockets.from, rockets.stand]) assert.ok(x > land.roam[0] - 400 && x < land.wide && y >= land.floor[0] && y <= land.floor[1]);
    for (const { at: [x, y] } of rockets.opens) assert.ok(Math.abs(x - rockets.at[0]) <= 12 && y > 80 && y < land.sky[x] + 40, `${x}, ${y}, ${land.sky[x]}`);
    assert.deepStrictEqual((await w.call('POST', '/v1/garden/rockets', { day: PLAIN_DAY })).body, { rockets: null });
    assert.deepStrictEqual({ ...w.st().rockets, asked: 0, heard: [] }, { day: PLAIN_DAY, long: null, lit: PLAIN_DAY, why: 'project', many: 2, asked: 0, heard: [] });
    assert.deepStrictEqual([(await w.garden()).rockets, (await w.buddy()).waits], [null, null]);
    await w.goTo(dayAfter(PLAIN_DAY, 1), 20 * HOUR);
    assert.strictEqual((await w.garden()).rockets, null);
    const day = w.talker.calls.filter((c) => c.task === 'day').at(-1);
    const lines = MIND.promptLines(day.day).day;
    for (const line of ['Two large things were finished, and they cheered.', 'I lit three rockets on the grass this evening']) assert.ok(lines.some((l) => l.includes(line)), `${line} ${lines}`);
  } finally { await w.close(); }
});

test('a project is done once: when its person puts it away for the first time, whatever is written of it after that', () => {
  const { lift } = require('./lift-appd');
  const NOW = Date.UTC(2027, 2, 9, 12);
  const at = (minutes) => NOW / 1000 - minutes * 60;
  const done = { status: 'archived', endedReason: null, members: [{ role: 'roof' }], formerMembers: [], archivedAt: at(60), updatedAt: at(1) };
  const { projectsDone } = lift(['projectsDone'], {
    Date: { now: () => NOW },
    projectsById: () => new Map(Object.entries({
      done, former: { ...done, members: [], formerMembers: [{ role: 'roof' }], archivedAt: at(50) },
      // Taken up again; put away by the daemon, as its lead was gone; never begun; put away before that was written down; and by a clock that was ahead.
      again: { ...done, status: 'active' }, gone: { ...done, endedReason: 'the lead session is gone' }, never: { ...done, members: [] }, old: { ...done, archivedAt: undefined }, ahead: { ...done, archivedAt: at(-600) },
    })),
  });
  // They come out of another realm: compared by what is in them.
  const since = (minutes) => [...projectsDone(at(minutes) * 1000)];
  assert.deepStrictEqual([since(90), since(55), since(50), since(5)], [[at(60) * 1000, at(50) * 1000], [at(50) * 1000], [], []]);
});

test('Huginn comes on an evening with rockets once they are lit, and while the great fireworks are on nobody lights any', async () => {
  const visited = daysFrom('2027-03-01', 24).find((day) => H.comesOn(SEED, day) && new Date(`${day}T00:00:00Z`).getUTCDay() !== 0);
  const at = start(visited, 9 * HOUR);
  const w = await family(visited, { projectsDone: doneAt(at) });
  try {
    await w.goTo(visited, 19 * HOUR + 30);
    const { huginn, rockets } = await w.garden();
    assert.deepStrictEqual([huginn, rockets.now], [null, true]);
    await w.call('POST', '/v1/garden/rockets', { day: visited });
    const after = await w.garden();
    assert.deepStrictEqual([after.huginn.now, after.rockets], [true, null]);
    // While it is there nothing else begins: something is done meanwhile, and that waits.
    await w.call('POST', '/v1/garden/huginn', { day: visited });
    assert.strictEqual((await w.buddy()).waits, null);
  } finally { await w.close(); }
  // On the Fourth of July the sky is full of others from the moment it is dark: they are for the next evening.
  const done = start('2027-07-04', 15 * HOUR);
  const v = await family('2027-07-04', { place: { name: 'New York', area: 'New York', country: 'United States', north: 40.71, east: -74.01, tz: 'America/New_York' }, projectsDone: doneAt(done) });
  try {
    const four = 4 * HOUR;   // behind London's
    for (const [minute, night, now] of [[20 * HOUR + 45, false, false], [20 * HOUR + 55, true, false], [21 * HOUR + 5, true, false], [22 * HOUR + 50, true, false], [24 * HOUR + 22 * HOUR, true, true]]) {
      await v.goTo('2027-07-04', minute + four);
      const { rockets, telling, fireworks } = await v.garden();
      assert.deepStrictEqual([(await v.sheet('garden')).body.night, rockets.now, telling, (await v.buddy()).waits, !!fireworks], [night, now, null, now ? 'rockets' : null, minute < 24 * HOUR], `${minute}`);
    }
  } finally { await v.close(); }
});

test('of an evening it lights them, not on a dark morning, nor while nobody could see them in a fog', async () => {
  // It gets light at eight in London, and dark at four.
  const day = daysFrom('2027-01-04', 24).find((d) => [0, 1, 2].every((n) => !T.tellsOn(SEED, dayAfter(d, n))));
  const at = start(day, 20 * HOUR);
  const o = { projectsDone: doneAt(at) };
  const w = await family(day, o);
  try {
    await w.goTo(day, 23 * HOUR + 10);
    const next = dayAfter(day, 1);
    for (const [minute, night, now] of [[6 * HOUR + 32, true, false], [12 * HOUR, false, false], [17 * HOUR, true, true]]) {
      await w.goTo(next, minute);
      assert.deepStrictEqual([(await w.sheet('garden')).body.night, (await w.garden()).rockets.now], [night, now], `${minute}`);
    }
  } finally { await w.close(); }
  let space = 'plenty';
  const v = await family(day, { ...o, readHost: async () => ({ load: 'normal', space }) });
  try {
    await v.goTo(day, 21 * HOUR);
    assert.strictEqual((await v.garden()).rockets.now, true);
    space = 'short';
    await v.goTo(day, 21 * HOUR + 30);
    assert.deepStrictEqual([(await v.sheet('garden')).body.weather, (await v.garden()).rockets.now, (await v.buddy()).waits], ['fog', false, null]);
  } finally { await v.close(); }
});

test('while it sleeps because nothing is left on its account nothing in the garden begins, and all of it waits', async () => {
  const at = start(PLAIN_DAY, 9 * HOUR);
  let five = 30;
  const w = await family(PLAIN_DAY, { readPlan: () => plan(five, 40), projectsDone: doneAt(at) });
  try {
    await w.goTo(PLAIN_DAY, 18 * HOUR);
    five = 100;
    await w.goTo(PLAIN_DAY, 19 * HOUR);
    const [asleep, { buddy, waits }] = [await w.garden(), await w.buddy()];
    assert.deepStrictEqual([buddy.mood.pose, asleep.rockets.now, waits], ['asleep', false, null]);
    five = 5;
    await w.goTo(PLAIN_DAY, 20 * HOUR);
    assert.deepStrictEqual([(await w.garden()).rockets.now, (await w.buddy()).waits], [true, 'rockets']);
  } finally { await w.close(); }
});

test('nobody has looked for two evenings: then it is an old story, and the project is not counted again after a start', async () => {
  const at = start(PLAIN_DAY, 9 * HOUR);
  const projectsDone = doneAt(at);
  const w = await family(PLAIN_DAY, { projectsDone });
  await w.goTo(PLAIN_DAY, 10 * HOUR);
  assert.strictEqual(w.st().days.at(-1).projects, 1);
  await w.goTo(dayAfter(PLAIN_DAY, 1), 12 * HOUR);
  await w.close();
  const v = await timed({ start: w.now(), talker: fakeTalker(), dataDir: w.dataDir, readPlan: () => plan(30, 40), projectsDone });
  try {
    await v.tick();
    assert.deepStrictEqual(v.hub.state().days.filter((d) => d.projects).map((d) => [d.day, d.projects]), [[PLAIN_DAY, 1]]);
    v.to(start(dayAfter(PLAIN_DAY, 2), 20 * HOUR));
    await v.call('GET', '/v1/buddy?client=desktop'); await v.tick();
    assert.strictEqual((await v.call('GET', '/v1/garden')).body.rockets.now, true);
    v.to(start(dayAfter(PLAIN_DAY, 3), 20 * HOUR));
    await v.call('GET', '/v1/buddy?client=desktop'); await v.tick();
    assert.strictEqual((await v.call('GET', '/v1/garden')).body.rockets, null);
  } finally { await v.close(); }
});

test('a state file from before, and one that is damaged there, are read as one with nothing told and nothing lit', () => {
  const now = start(SUNDAY);
  const { told, rockets, ...before } = S.hatch(S.freshState({ seed: SEED, now }), { client: 'desktop', now }).state;
  assert.deepStrictEqual([told, rockets], [null, R.newRockets()]);
  const read = (more) => { const state = S.normalize({ ...before, ...more }, { now }); return [state.told, state.rockets]; };
  assert.deepStrictEqual(read({}), [null, R.newRockets()]);
  const [good, lit] = [{ day: SUNDAY, by: 1, of: ['2027-01-01'] }, { day: SUNDAY, long: null, lit: SUNDAY, why: 'project', many: 1, asked: 7, heard: [5, 7] }];
  assert.deepStrictEqual(read({ told: good, rockets: lit }), [good, lit]);
  const { heard, ...older } = lit;
  assert.deepStrictEqual([heard, read({ rockets: older })[1]], [[5, 7], { ...lit, heard: [] }]);
  for (const bad of [7, 'x', [], {}, { ...good, by: '1' }, { ...good, of: [] }, { ...good, of: ['x'] }, { ...good, day: 'today' }, { ...good, of: Array(T.TOLD_MOST + 1).fill('2027-01-01') }]) assert.strictEqual(read({ told: bad })[0], null, JSON.stringify(bad).slice(0, 80));
  for (const bad of [7, 'x', [], { day: 3, long: {}, lit: 'x', why: 'fun', many: 'two', asked: -1, heard: ['x'] }, { heard: 7 }, { heard: Array(R.HEARD + 1).fill(1) }]) assert.deepStrictEqual(read({ rockets: bad })[1], R.newRockets());
});

test('while it sleeps because nothing is left on its account it lights no lanterns on the longest night either', async () => {
  let five = 30;
  const w = await family('2026-12-21', { readPlan: () => plan(five, 40) });
  try {
    for (const [hour, left, pose, waits] of [[18, 30, null, 'lanterns'], [19, 100, 'asleep', null], [20, 5, null, 'lanterns']]) {
      five = left;
      await w.goTo('2026-12-21', hour * HOUR);
      const b = await w.buddy();
      assert.deepStrictEqual([b.buddy.mood.pose === 'asleep', b.waits], [pose === 'asleep', waits], `at ${hour}`);
    }
  } finally { await w.close(); }
});

// ---- with a clock that is wrong for a while ----------------------------------------------------------------------------------

/** Its person is there for so many hours, whatever the clock says meanwhile. */
const looksIn = async (w, hours) => { for (let i = 0; i < hours * 3; i++) { w.go(20); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); } };
const counted = (w) => w.hub.state().days.filter((d) => d.projects).map((d) => [d.day, d.projects]);

test('a project counts once, also when the clock has been behind for more than a day after that', async () => {
  const over = [8, 9, 10].map((hour) => start(PLAIN_DAY, hour * HOUR));
  let now = () => Infinity;
  const w = await family(PLAIN_DAY, { projectsDone: (since) => doneAt(...over)(since).filter((at) => at <= now()) });
  now = w.now;
  try {
    await w.goTo(PLAIN_DAY, 12 * HOUR);
    assert.deepStrictEqual(counted(w), [[PLAIN_DAY, 3]]);
    w.set(-10 * 24 * HOUR);
    await looksIn(w, 30);
    assert.ok(w.hub.state().rockets.asked <= w.now(), 'from here on it is taken for right');
    w.set(10 * 24 * HOUR);
    await looksIn(w, 3);
    assert.deepStrictEqual([counted(w), w.st().rockets.asked], [[], over[2]], 'the day they were counted on is gone by now, and none of them is counted anew');
    over.push(w.now());
    await looksIn(w, 1);
    assert.deepStrictEqual(counted(w), [[dayAfter(PLAIN_DAY, 1), 1]]);
  } finally { await w.close(); }
});

test('what an evening with a clock far ahead has written is put right within days where the server is on for some hours of each day', async () => {
  const over = [];
  let now = () => Infinity;
  const projectsDone = (since) => doneAt(...over)(since).filter((at) => at <= now());
  let w = await family(PLAIN_DAY, { projectsDone });
  now = w.now;
  w.set(60 * 24 * HOUR);
  over.push(w.now());
  await looksIn(w, 3);
  assert.deepStrictEqual(counted(w).map(([, many]) => many), [1]);
  const { dataDir } = w;
  for (let n = 1; n <= 5; n++) {
    await w.close();
    w = await timed({ start: start(dayAfter(PLAIN_DAY, n), 9 * HOUR), talker: fakeTalker(), dataDir, readPlan: () => plan(30, 40), projectsDone });
    now = w.now;
    over.push(w.now() + 30 * MIN);
    await looksIn(w, 3);
  }
  try {
    const days = Object.fromEntries(counted(w));
    assert.deepStrictEqual([4, 5].map((n) => days[dayAfter(PLAIN_DAY, n)]), [1, 1]);
    assert.strictEqual(w.hub.state().odd, null);
  } finally { await w.close(); }
});

test('a clock that is behind for some hours takes nothing from what it has lit', async () => {
  const w = await family(PLAIN_DAY, { projectsDone: doneAt(start(PLAIN_DAY, 9 * HOUR)) });
  try {
    await w.goTo(PLAIN_DAY, 19 * HOUR);
    await w.call('POST', '/v1/garden/rockets', { day: PLAIN_DAY });
    const lit = structuredClone(w.st().rockets);
    assert.strictEqual(lit.lit, PLAIN_DAY);
    w.set(-9 * 24 * HOUR);
    await looksIn(w, 5);
    assert.deepStrictEqual([w.st().rockets, w.st().odd], [lit, dayAfter(PLAIN_DAY, -9)]);
    w.set(9 * 24 * HOUR);
    await looksIn(w, 1);
    assert.deepStrictEqual([w.st().rockets, w.st().odd], [lit, null]);
  } finally { await w.close(); }
});
