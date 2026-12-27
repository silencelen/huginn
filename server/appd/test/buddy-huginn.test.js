'use strict';
// Huginn looks in on some evenings: which ones, what it and the buddy tell each other about the day, its pictures and the places it sits,
// and what a client is told from the moment it can come until it has gone; and all that keeps it away.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const H = require('../lib/buddy/huginn');
const G = require('../lib/buddy/garden');
const S = require('../lib/buddy/state');
const B = require('../lib/buddy/builds');
const { dayAfter } = require('../lib/buddy/outing');
const { SEASONS: LOOKS } = require('../lib/buddy/land');
const { USAGE, MIN, DAY, GROWN, scratch, file, fakeTalker, timed, plan } = require('./fixtures/buddy-rig');

const SEEDS = Array.from({ length: 40 }, (_, i) => (i + 16).toString(16).repeat(32));
const daysFrom = (from, many) => Array.from({ length: many }, (_, n) => dayAfter(from, n));
const [least, most] = [(all) => all.reduce((a, b) => Math.min(a, b)), (all) => all.reduce((a, b) => Math.max(a, b))];
/** The pixels of one picture that are not see-through, from the foot of its sheet: [columns to the right, rows down, colour] each. */
const filled = ({ frames, palette, foot: [fx, fy] }, n) => frames[n].flatMap((row, y) => [...row].flatMap((c, x) => (c === '.' ? [] : [[x - fx, y - fy, palette[c]]])));
const bright = (c) => [1, 3, 5].reduce((sum, i) => sum + parseInt(c.slice(i, i + 2), 16), 0);

// ---- its evenings --------------------------------------------------------------------------------------------------------------

test('it looks in on one evening of four, never on two in a row, and on others for each family', () => {
  const days = daysFrom('2027-01-01', 800);
  const all = SEEDS.map((seed) => days.flatMap((day, n) => (H.comesOn(seed, day) ? [n] : [])));
  for (const its of all) {
    assert.ok(its.length >= 199 && its.length <= 201, `${its.length} of ${days.length}`);
    const apart = its.slice(1).map((n, i) => n - its[i]);
    assert.deepStrictEqual([...new Set(apart)].sort(), [2, 3, 4, 5, 6]);
  }
  assert.strictEqual(new Set(all.map(String)).size, SEEDS.length);
  // The same whoever asks, and how often.
  assert.deepStrictEqual(days.filter((day) => H.comesOn(SEEDS[0], day)).length, all[0].length);
});

test('its evening goes on until the morning, and it comes for the first part of that', () => {
  const minutes = Array.from({ length: 24 * 60 }, (_, n) => n);
  const from = (is) => minutes.filter((n) => is(n) && !is((n + 24 * 60 - 1) % (24 * 60)));
  const to = (is) => minutes.filter((n) => !is(n) && is((n + 24 * 60 - 1) % (24 * 60)));
  assert.deepStrictEqual([from(H.isEvening), to(H.isEvening)], [[19 * 60], [5 * 60]]);
  assert.deepStrictEqual([from(H.mayCome), to(H.mayCome)], [[19 * 60], [60]]);
  const at = 1_000 * DAY;
  assert.deepStrictEqual([-1, 0, H.STAYS_MS - 1, H.STAYS_MS].map((ms) => H.isThere({ at }, at + ms)), [false, true, true, false]);
});

// ---- what they tell each other ----------------------------------------------------------------------------------------------------

const SEASONS = ['spring', 'summer', 'autumn', 'winter'];
const USUAL = daysFrom('2027-02-01', 20).map((day) => ({ day, turns: 40 }));
const tells = (day, more = {}) => H.toldOf({ turns: 40, ...day }, { name: 'Pip', days: USUAL, season: 'spring', ...more });
const of = ({ talk }, who) => talk.filter((q) => q.who === who).map(({ id }) => id);

test('Huginn begins, they take turns, and each says a few things that have a sign, none of them twice', () => {
  const made = ['library', 'art-museum', 'music-hall', 'travel-museum'];
  const did = [...B.STEPS, 'dig', 'boards', 'sow', 'pick', 'stars'].filter((what) => B.isDid(what, null) || B.isDid(what, []));
  assert.strictEqual(did.length, 10);
  const days = [{}, { turns: 0 }, { turns: 400 }, { storm: 30 }, { mends: 2, reds: 2 }, { storm: 30, mends: 1, turns: 400 }, { balls: 1 }, { fed: 2, pets: 9 }, { balls: 3, fed: 1, pets: 1 }];
  let many = 0;
  for (const day of days) for (const season of SEASONS) for (const more of [{}, { made }, { made: made.slice(2), built: ['stars'] }, ...did.map((what) => ({ built: [what] }))]) {
    const told = tells(day, { season, ...more });
    const [its, buddys] = ['huginn', 'buddy'].map((who) => of(told, who));
    assert.ok(its.length >= 2 && its.length <= 3 && buddys.length >= 2 && buddys.length <= its.length, `${its}, ${buddys}`);
    assert.ok(told.talk.every(({ who }, i) => i === 0 ? who === 'huginn' : who !== told.talk[i - 1].who || buddys.length < its.length), JSON.stringify(told.talk));
    for (const all of [its, buddys]) assert.ok(new Set(all).size === all.length && all.every((id) => Object.hasOwn(H.SIGNS, id)), `${all}`);
    // Two sentences, with no number in them and nothing that could be anybody's own words.
    assert.match(told.says, /^It says that [a-z ,]+\. Pip tells it about [a-z ]+\.$/);
    many++;
  }
  assert.ok(many > 400);
});

test('it is about that day: what was wrong and is over, how much got done, what it made and built, and what they did with it', () => {
  assert.deepStrictEqual(of(tells({ storm: 30, mends: 1 }), 'huginn'), ['rain', 'tick', 'hammer']);
  assert.match(tells({ storm: 30 }).says, /there was a storm today, and it is over/);
  assert.ok(!of(tells({ storm: 5 }), 'huginn').includes('rain'), 'a minute of it was none');
  assert.match(tells({ mends: 1, reds: 1 }).says, /what kept falling down in the workshop stands now/);
  assert.deepStrictEqual(of(tells({ reds: 1 }), 'huginn'), ['hammer', 'flower'], 'what is still wrong it does not tell of');
  assert.deepStrictEqual([400, 40, 2, 0].map((turns) => tells({ turns }).says.split('. ')[0]), [
    'It says that the bell in the workshop would not stop today', 'It says that it was a good day in the workshop', 'It says that it was a quiet day in the workshop', 'It says that it was a quiet day in the workshop',
  ]);
  assert.deepStrictEqual(SEASONS.map((season) => of(tells({}, { season }), 'huginn').at(-1)).sort(), ['flake', 'flower', 'leaf', 'sun']);
  // The buddy has as many as it has, and not more than it hears.
  const busy = [{ balls: 1, fed: 1, pets: 1 }, { made: ['music-hall'], built: ['sow'] }];
  assert.deepStrictEqual(of(tells({ ...busy[0], storm: 30 }, busy[1]), 'buddy'), ['note', 'carrot', 'ball']);
  assert.deepStrictEqual(of(tells(...busy), 'buddy'), ['note', 'carrot']);
  assert.match(tells({}, { made: ['library'] }).says, /Pip tells it about what it wrote\.$/);
  assert.match(tells({ fed: 1 }).says, /Pip tells it about its treat\.$/);
  assert.match(tells({}).says, /Pip tells it about its day\.$/);
  // A day of which nothing is known, on a server nobody has worked on yet.
  assert.deepStrictEqual(H.toldOf({}, { name: 'Pip', season: 'winter' }).talk.map(({ who, id }) => `${who} ${id}`), ['huginn moon', 'buddy heart', 'huginn flake', 'buddy star']);
});

// ---- its pictures --------------------------------------------------------------------------------------------------------------------

/** No client takes a sheet that is larger. */
const LARGEST = 192;

test('all its sheets are ones the apps take, by day and by night', () => {
  for (const [of1, clips] of [[H.huginnSheet, ['now', 'low', 'says', 'flies', 'glides', 'lands']], [H.farSheet, ['now']], [H.lampSheet, ['now']]]) for (const night of [false, true]) {
    const { size, foot, frames, palette, ...sheet } = of1(night);
    assert.deepStrictEqual(Object.keys(sheet.clips), clips);
    assert.ok(size <= LARGEST && foot.length === 2 && foot.every((v) => v >= 0 && v < size), `${size}, ${foot}`);
    for (const rows of frames) assert.ok(rows.length === size && rows.every((row) => row.length === size && [...row].every((c) => c === '.' || /^#[0-9a-f]{6}([0-9a-f]{2})?$/.test(palette[c]))));
    for (const steps of Object.values(sheet.clips)) for (const [n, ms] of steps) assert.ok(frames[n] && ms >= 50 && ms <= 3_000);
    assert.deepStrictEqual([...new Set(Object.values(sheet.clips).flat().map(([n]) => n))].sort((a, b) => a - b), frames.map((_, n) => n), 'every picture is in a clip');
  }
});

test('it sits on its foot, looks down at the buddy, and opens its beak for what it says', () => {
  const sheet = H.huginnSheet(true);
  const { now, low, says, flies, glides, lands } = Object.fromEntries(Object.entries(sheet.clips).map(([name, steps]) => [name, [...new Set(steps.map(([n]) => n))]]));
  for (const n of [...now, ...low, ...says]) {
    const all = filled(sheet, n);
    assert.ok(all.some(([x, y]) => x === 0 && y === 0) && most(all.map(([, y]) => y)) <= 2, `${n}: it stands there`);
    assert.ok(least(all.map(([x]) => x)) < -40, `${n}: it looks to the left`);
  }
  const beak = (n) => { const all = filled(sheet, n); const tip = least(all.map(([x]) => x)); return most(all.filter(([x]) => x < tip + 4).map(([, y]) => y)); };
  assert.ok(beak(low[0]) > beak(now[0]) + 4, 'its beak points down');
  assert.ok(says.length >= 3 && says.some((n) => now.includes(n)), 'its beak shuts again and again');
  assert.deepStrictEqual([flies.length, glides.length, lands.length], [6, 1, 6]);
  // Its lantern hangs from its claws, or is not there.
  const under = (n) => filled(sheet, n).filter(([x, y]) => Math.abs(x) < 6 && y > 6 && y < 18).length;
  assert.ok([...flies, ...glides].every((n) => under(n) > 60) && lands.some((n) => under(n) === 0), `${[...flies, ...glides].map(under)}, ${lands.map(under)}`);
});

test('its lantern shines on what is round it by night, and is a small one by day', () => {
  const [day, night] = [false, true].map(H.lampSheet);
  const glows = night.frames.map((_, n) => filled(night, n).filter(([, , c]) => c.length === 9));
  assert.ok(day.size < 24 && filled(day, 0).every(([, , c]) => c.length === 7));
  assert.ok(night.frames.length === 2 && glows.every((all) => all.length > 2_000), 'the light round it can be seen through');
  // Its claws are round the ring of it as they set it down: that is over its foot, by day as by night.
  for (const { foot, knot, frames } of [day, night]) assert.ok(knot[0] === foot[0] && foot[1] - knot[1] === 16 && frames[0][knot[1]][knot[0]] !== '.', `${knot}, ${foot}`);
  // It is round its flame, and dies away.
  const alpha = (all, r) => { const near = all.filter(([x, y]) => Math.abs(Math.hypot(x, y + 7) - r) < 2).map(([, , c]) => parseInt(c.slice(7), 16)); return near.reduce((a, b) => a + b, 0) / near.length; };
  for (const all of glows) assert.ok(alpha(all, 13) > alpha(all, 24) && alpha(all, 24) > alpha(all, 35), `${[13, 24, 35].map((r) => alpha(all, r))}`);
});

test('what they say is a sign on a small sheet of paper that points at whoever says it', () => {
  for (const id of Object.keys(H.SIGNS)) {
    const { wide, tall, foot, palette, rows } = H.said(id);
    assert.ok(rows.length === tall && rows.every((row) => row.length === wide && [...row].every((c) => c === '.' || /^#[0-9a-f]{6}$/.test(palette[c]))), id);
    const at = (x, y) => (rows[y][x] === '.' ? null : palette[rows[y][x]]);
    assert.ok(foot[1] === tall - 1 && at(...foot) && rows[tall - 1].replace(/\./g, '').length === 1, `${id}: its tip`);
    assert.ok([[0, 0], [wide - 1, 0]].every(([x, y]) => at(x, y) === null), `${id}: its corners are round`);
    // All of the sign is on the paper, as large as it was drawn, with some of that round it.
    const paper = at(3, 3);
    const inks = rows.flatMap((row, y) => [...row].flatMap((c, x) => (x > 1 && x < wide - 2 && y > 1 && y < 17 && palette[c] !== paper ? [[x, y]] : [])));
    assert.strictEqual(inks.length, H.SIGNS[id].join('').replace(/\./g, '').length, `${id}: something of it is cut off`);
    assert.ok(H.SIGNS[id].every((row) => row.length === 11) && H.SIGNS[id].length <= 10, id);
  }
});

// ---- where it sits -------------------------------------------------------------------------------------------------------------------

const HOUSES = ['library', 'art-museum', 'travel-museum'];

test('on whichever house it sits, there is roof under it and under its lantern, and sky behind it', () => {
  for (const house of HOUSES) for (const size of [0, 1, 2]) for (const season of LOOKS) {
    const houses = { 'music-hall': 1, [house]: size };
    const { at, lamp, stands, top } = G.perchOf(houses);
    const [full, bare] = [houses, { 'music-hall': 1 }].map((o) => G.compose({ season, houses: o }).s);
    /** Whether there is anything of the house there. */
    const is = (x, y) => full.cells[full.at(x, y)] !== bare.cells[bare.at(x, y)];
    const what = `${house} ${size}, ${season}`;
    for (const [x, y] of [at, lamp]) assert.ok([0, 1, 2, 3].some((dy) => [-1, 0, 1].every((dx) => is(x + dx, y + dy))), `${what}: nothing under ${x}, ${y}`);
    // Its body, from its claws up: what is behind that is mostly sky.
    const behind = Array.from({ length: 30 }, (_, i) => is(at[0], at[1] - 8 - i)).filter(Boolean).length;
    assert.ok(behind <= 6, `${what}: ${behind} rows of the house behind it`);
    assert.ok(lamp[0] < at[0] && at[0] - lamp[0] < 20 && Math.abs(lamp[1] - at[1]) < 4, `${what}: its lantern is beside it`);
    assert.deepStrictEqual([stands, top < at[1] - 70], [[at[0] - 48, G.TURF + 30], true]);
  }
});

test('it takes the first of the houses that has a place for it, and while there is none it sits on the fence', () => {
  const all = { library: 2, 'art-museum': 1, 'music-hall': 2, 'travel-museum': 0 };
  const x = (houses) => G.perchOf(houses).at[0];
  const near = (house, houses) => assert.ok(x(houses) > G.PLACES[house] - 10 && x(houses) < G.PLACES[house] + 60, `${house}: ${x(houses)}`);
  near('library', all); near('art-museum', { ...all, library: undefined }); near('travel-museum', { 'music-hall': 1, 'travel-museum': 2 });
  assert.deepStrictEqual(G.perchOf({ 'music-hall': 2 }), G.perchOf({}));
  // The upper rail of the fence, with the sky and the hills behind that; its lantern stands in the grass.
  const { at, lamp } = G.perchOf({});
  for (const season of LOOKS) {
    const { s } = G.compose({ season });
    const row = (y) => Array.from({ length: 9 }, (_, i) => s.cells[s.at(at[0] - 4 + i, y)]);
    assert.notDeepStrictEqual(row(at[1] + 1), row(at[1] - 4), season);
  }
  assert.ok(lamp[1] > G.TURF && lamp[0] < at[0]);
  // Nobody can bend what the next one is told.
  at[0] = lamp[0] = 0;
  assert.ok(G.perchOf({}).at[0] > 0 && G.perchOf({}).lamp[0] > 0);
});

test('how high it flies is said of every garden, and where the sky ends of one in the dark', () => {
  for (const houses of [{}, { library: 0 }, { library: 2 }, { 'art-museum': 1 }, { 'travel-museum': 2 }]) for (const elders of [[], [1], [1, 2, 3]]) {
    const { at, top } = G.perchOf(houses);
    const land = G.garden({ night: true, houses, elders });
    const its = H.huginnSheet(true);
    const high = -least(its.clips.now.flatMap(([n]) => filled(its, n)).map(([, y]) => y));
    assert.ok(land.flies === top && top <= at[1] - high - H.said('rain').tall && top > 40, `${JSON.stringify(houses)}: ${land.flies}, ${at[1] - high}`);
    // Far off it is behind all that stands there: a client is told where the sky ends, over the roofs and over the hills.
    assert.strictEqual(land.sky.length, land.wide);
    const [over, beside] = [G.shiftOf(elders.length) + at[0], G.shiftOf(elders.length) + 1_000].map((x) => land.sky[x]);
    assert.ok(beside > 110 && (Object.keys(houses).length ? over <= at[1] + 4 : over > 130), `${JSON.stringify(houses)}: ${over}, ${beside}`);
  }
  // Nothing of that makes a view smaller: a client has it in there where there is room.
  assert.deepStrictEqual(G.garden({ houses: { library: 0 } }).seen, G.garden({ houses: { library: 0 }, night: true }).seen);
  assert.deepStrictEqual([{}, { weather: 'storm', night: true }, { weather: 'fog', night: true }].map((o) => G.garden(o).sky), [[], [], []]);
});

test('it stays on what it has sat down on, for as long as that stands', () => {
  const all = { library: 2, 'art-museum': 1 };
  assert.deepStrictEqual([G.perchOf({}).on, G.perchOf(all).on, G.perchOf(all, 'art-museum').on, G.perchOf(all, 'fence').on, G.perchOf(all, 'travel-museum').on, G.perchOf(all, null).on],
    ['fence', 'library', 'art-museum', 'fence', 'library', 'library']);
  assert.deepStrictEqual([G.perchOf(all, 'fence').at, G.perchOf(all, 'art-museum').at], [G.perchOf({}).at, G.perchOf({ 'art-museum': 1 }).at]);
});

// ---- on a server -----------------------------------------------------------------------------------------------------------------------

/** Seven in the morning of a plain day in spring, on whose evening it looks in. */
const DAY_1 = daysFrom('2027-03-02', 9).find((day) => H.comesOn('14'.repeat(32), day) && !H.comesOn('14'.repeat(32), dayAfter(day, -1)));
const START = Date.parse(`${DAY_1}T07:00:00Z`);
const SEED = '14'.repeat(32);
const at = (n, minute) => Date.parse(`${DAY_1}T00:00:00Z`) + n * DAY + minute * MIN;
const NINETEEN = 19 * 60;
/** Its clock is that of UTC until the end of March, and it is dark there by seven. */
const LONDON = { name: 'London', area: 'England', country: 'United Kingdom', north: 51.51, east: -0.13, tz: 'Europe/London' };
const thoughts = { ok: true, usage: USAGE, thoughts: { diary: 'A day.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null } };

/** One that is grown and has lived for [age] days, as its file says, whose person was there just now. */
function livedFor(start, { tokens = GROWN, age = 40, ...more } = {}) {
  const born = start - age * DAY;
  const { state } = S.hatch(S.freshState({ now: born, seed: SEED }), { client: 'desktop', now: born, tz: 'UTC', serverZone: 'UTC' });
  const own = tokens ? S.lived(state, { inputTokens: tokens, outputTokens: 0 }, born).state : state;
  return { ...own, settings: { ...own.settings, place: LONDON }, party: null, rest: { ...own.rest, seenAt: start }, mind: { ...own.mind, madeAt: start - DAY }, ...more };
}
/** The hub at [start] with that one in it, and its person there now and then. */
async function atHome({ start = START, state = {}, dataDir = null, ...rig } = {}) {
  const dir = dataDir || scratch();
  if (!dataDir) {
    fs.mkdirSync(path.join(dir, 'buddy'));
    fs.writeFileSync(file(dir, 'state.json'), JSON.stringify(livedFor(start, state)));
  }
  const talker = fakeTalker();
  const { say } = talker;
  talker.say = async function (input) { this.next.length = 0; if (input.task === 'day') this.next.push(thoughts); return say.call(this, input); };
  const w = await timed({ start, talker, dataDir: dir, readPlan: () => plan(30, 40), ...rig });
  const body = async (p) => (await w.call('GET', p)).body;
  Object.assign(w, {
    garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy?client=desktop'), st: () => w.hub.state(),
    sheet: (q) => w.call('GET', `/v1/buddy/sheet?of=${q}`), dark: async () => (await w.sheet('garden')).body.night, weather: async () => (await w.sheet('garden')).body.weather, came: (day) => w.call('POST', '/v1/garden/huginn', { day }),
    /** On to that minute of that day. Its person is there all the way, unless they are [away]. */
    goTo: async (n, minute, { away = false, every = 20 } = {}) => {
      while (w.now() < at(n, minute)) {
        w.go(Math.min(every, (at(n, minute) - w.now()) / MIN));
        if (!away) await w.buddy();
        await w.tick();
      }
    },
  });
  await w.buddy(); await w.tick();
  return w;
}

test('it comes as soon as somebody looks, sits there and talks with the buddy for a while, and has gone', async () => {
  const w = await atHome();
  try {
    await w.goTo(0, NINETEEN - 1);
    const before = await w.garden();
    assert.deepStrictEqual([before.huginn, await w.dark(), before.busy && before.busy.does], [null, true, null]);
    for (const of1 of ['huginn', 'huginn-far', 'huginn-lamp']) assert.deepStrictEqual((await w.sheet(of1)).status, 404, of1);
    // It is dark since a while, and there it is: it comes before their eyes.
    await w.goTo(0, NINETEEN);
    const first = await w.garden();
    const { huginn } = first;
    assert.deepStrictEqual([huginn.day, huginn.now, await w.dark(), first.busy], [DAY_1, true, true, null]);
    const { at: where, lamp } = G.perchOf({});
    assert.deepStrictEqual([huginn.at, huginn.lamp.at], [where, lamp]);
    assert.ok(huginn.talk.length >= 4 && huginn.talk[0].who === 'huginn' && huginn.says.startsWith('It says that '));
    for (const [of1, key] of [['huginn', huginn.sheet], ['huginn-far', huginn.far], ['huginn-lamp', huginn.lamp.sheet]]) assert.strictEqual((await w.sheet(of1)).body.key, key, of1);
    for (const { id } of huginn.talk) assert.strictEqual((await w.sheet(`said&id=${id}`)).status, 200, id);
    const { garden: land } = first.sheets;
    assert.strictEqual(land, before.sheets.garden);
    // Until somebody has seen it come it has not: nothing is noted.
    assert.strictEqual(w.st().huginn, null);
    const small = (await w.sheet('meadow')).body;
    const calls = w.talker.calls.length;
    const { status, body } = await w.came(DAY_1);
    assert.deepStrictEqual([status, body.huginn.now, body.huginn.at], [200, false, where]);
    assert.deepStrictEqual(w.st().huginn, { day: DAY_1, at: w.now(), on: 'fence' });
    const there = await w.garden();
    assert.deepStrictEqual([there.huginn, await w.dark()], [body.huginn, true]);
    assert.strictEqual(there.sheets.garden, land, 'the land is the same with it and without it: a client paints it itself');
    assert.deepStrictEqual(there.busy, { does: 'talks', at: [where[0] - 48, 240], right: true, by: null, things: [], way: [] });
    const view = await w.buddy();
    assert.deepStrictEqual([view.busy, view.buddy.mood.pose], [{ does: 'talks', right: true, inside: null }, 'idle']);
    // Whoever has only the small picture of it sees it there, too, and that there is another one by its key.
    const with1 = (await w.sheet('meadow')).body;
    assert.ok(with1.key !== small.key && Object.values(view.sheets).includes(with1.key));
    // It is there until its time is over, and nobody is told.
    w.go(49); await w.tick();
    assert.strictEqual((await w.garden()).huginn.now, false);
    w.go(1); await w.tick();
    assert.strictEqual(w.talker.calls.length, calls, 'it takes nothing from anybody\'s plan');
    const after = await w.garden();
    assert.deepStrictEqual([after.huginn, after.busy && after.busy.does === 'talks', await w.dark()], [null, null, true]);
    assert.strictEqual(after.sheets.garden, land);
    assert.strictEqual((await w.buddy()).busy, null);
    assert.strictEqual((await w.sheet('meadow')).body.key, small.key);
    // Once an evening.
    assert.strictEqual((await w.came(DAY_1)).body.huginn, null);
    await w.goTo(0, 22 * 60);
    assert.strictEqual((await w.garden()).huginn, null);
    await w.goTo(1, 12 * 60);
    assert.deepStrictEqual([await w.dark(), (await w.garden()).huginn], [false, null]);
    await w.goTo(1, NINETEEN + 30);
    assert.deepStrictEqual([await w.dark(), (await w.garden()).huginn], [true, null], 'not on the next evening');
  } finally { await w.close(); }
});

test('it comes until one, for the evening before; and on an evening nobody looks it was not there', async () => {
  const w = await atHome();
  try {
    await w.goTo(1, 59);
    assert.deepStrictEqual([(await w.garden()).huginn.day, (await w.garden()).huginn.now], [DAY_1, true]);
    await w.goTo(1, 60);
    assert.strictEqual((await w.garden()).huginn, null);
    // They saw it come at the last moment: it is over all the same.
    assert.strictEqual((await w.came(DAY_1)).body.huginn, null);
    assert.strictEqual(w.st().huginn, null);
  } finally { await w.close(); }
  const late = await atHome();
  try {
    await late.goTo(1, 40);
    assert.strictEqual((await late.came(DAY_1)).body.huginn.now, false);
    assert.strictEqual(late.st().huginn.day, DAY_1);
    late.go(45); await late.buddy(); await late.tick();
    assert.deepStrictEqual([(await late.garden()).huginn.day, await late.dark()], [DAY_1, true], 'it stays its time');
    await late.goTo(1, 60 + 31);
    assert.strictEqual((await late.garden()).huginn, null);
  } finally { await late.close(); }
});

test('what else there is that evening keeps it away', async () => {
  const party = { from: 'fledgling', to: 'grown', at: START - DAY, seen: 0 };
  const outing = { seq: 1, to: 'sea', phase: 'packed', at: 0, ready: null, day: null, from: 0, why: 'x', finds: [], foundOn: null, made: null, story: null };
  const { outings } = S.freshState({ now: START });
  const story = { seq: 1, to: 'sea', day: dayAfter(DAY_1, -1), generation: 1, text: 'I was by the sea.' };
  for (const [what, comes, o] of [
    ['nothing', true, {}],
    ['one that is small still', true, { state: { tokens: 0 } }],
    ['one that hatched yesterday', true, { state: { age: 1 } }],
    ['one that hatched this morning', false, { state: { age: 0.3 } }],
    ['much to do on the server', true, { readHost: async () => ({ load: 'busy', space: 'plenty' }) }],
    ['a storm', false, { readHost: async () => ({ load: 'strained', space: 'plenty' }) }],
    ['fog', false, { readHost: async () => ({ load: 'normal', space: 'short' }) }],
    ['a plan that is spent', false, { readPlan: () => plan(100, 40) }],
    ['an egg', false, { state: { tokens: 1e9 } }],
    ['its party', false, { state: { party } }],
    ['the day they met', false, { state: { age: 365 } }],
    ['a story it has to tell', false, { state: { outings: { ...outings, story } } }],
    ['its bundle', false, { state: { outing, outings: { ...outings, seq: 1 } } }],
  ]) {
    const w = await atHome({ ...o, start: at(0, NINETEEN - 30) });
    try {
      w.go(60); await w.buddy(); await w.tick();
      assert.deepStrictEqual([!!(await w.garden()).huginn, await w.dark()], [comes, true], what);
      const { body } = await w.came(DAY_1);
      assert.deepStrictEqual([!!body.huginn, !!w.st().huginn], [comes, comes], what);
    } finally { await w.close(); }
  }
});

test('it comes once they have had their party, and what comes up while it is there waits until it has gone', async () => {
  const party = { from: 'fledgling', to: 'grown', at: START - DAY, seen: 0 };
  const w = await atHome({ start: at(0, NINETEEN - 30), state: { party } });
  try {
    w.go(40); await w.buddy(); await w.tick();
    const first = await w.garden();
    assert.deepStrictEqual([first.party.now, first.huginn], [true, null], 'by lamplight');
    assert.strictEqual((await w.call('POST', '/v1/garden/party/grown/seen')).status, 200);
    assert.deepStrictEqual([(await w.garden()).party, (await w.garden()).huginn.now], [null, true]);
    await w.came(DAY_1);
    w.st().party = { from: 'grown', to: 'elder', at: w.now(), seen: 0 };
    w.go(20); await w.buddy(); await w.tick();
    const there = await w.garden();
    assert.deepStrictEqual([there.party.now, there.huginn.now, there.busy.does], [false, false, 'talks']);
    w.go(31); await w.buddy(); await w.tick();
    const after = await w.garden();
    assert.deepStrictEqual([after.party.now, after.huginn], [true, null]);
    // At eleven it is late, and the rest of it is for another day.
    await w.goTo(0, 23 * 60);
    assert.deepStrictEqual([(await w.garden()).party.now, await w.dark()], [false, true]);
  } finally { await w.close(); }
});

test('it sits where it has sat down, whatever is built meanwhile, and that is what the buddy says of it', async () => {
  const w = await atHome({ start: at(0, NINETEEN - 30) });
  try {
    w.go(40); await w.buddy(); await w.tick();
    const { huginn: { at: fence } } = await w.garden();
    await w.came(DAY_1);
    w.hub.works().works.push({ id: 'w1', at: w.now(), kind: 'story', title: 'The moon', building: 'library', size: 'small', generation: 1, maker: 'x', text: 'Once.' });
    w.go(5); await w.buddy(); await w.tick();
    const { huginn, busy, sheets } = await w.garden();
    assert.deepStrictEqual([huginn.at, busy.at], [fence, [fence[0] - 48, 240]]);
    assert.ok(sheets.garden);
    assert.deepStrictEqual(H.didOn(w.st().huginn, DAY_1), ['Huginn, the old raven, looked in this evening and sat on the fence. We told each other about the day.']);
    assert.deepStrictEqual(H.didOn({ day: DAY_1, at: 1, on: 'travel-museum' }, DAY_1), ['Huginn, the old raven, looked in this evening and sat on the roof of the travel museum. We told each other about the day.']);
    assert.deepStrictEqual(H.didOn(w.st().huginn, dayAfter(DAY_1, 1)), []);
  } finally { await w.close(); }
});

test('while it is there a session\'s business goes before their talk, and a storm drives it away for as long as that lasts', async () => {
  let load = 'normal';
  const w = await atHome({ start: at(0, NINETEEN - 30), readHost: async () => ({ load, space: 'plenty' }) });
  try {
    w.go(40); await w.buddy(); await w.tick();
    await w.came(DAY_1);
    assert.strictEqual((await w.garden()).busy.does, 'talks');
    w.look({ name: 'a', state: 'attention', stateSince: Math.floor(w.now() / 1000) - 600 }); await w.tick();
    const asked = await w.garden();
    assert.deepStrictEqual([asked.busy, asked.huginn.now, (await w.buddy()).buddy.mood.pose], [null, false, 'waiting']);
    w.look({ name: 'a', state: 'running' }); await w.tick();
    assert.deepStrictEqual([(await w.garden()).busy.does, (await w.buddy()).buddy.mood.pose], ['talks', 'idle'], 'what is only at work can wait');
    load = 'strained';
    for (let i = 0; i < 6; i++) { w.go(2); await w.tick(); }
    const storm = await w.garden();
    assert.deepStrictEqual([await w.weather(), storm.huginn, storm.busy, await w.dark()], ['storm', null, null, true]);
    load = 'normal';
    for (let i = 0; i < 6; i++) { w.go(2); await w.tick(); }
    assert.deepStrictEqual([await w.weather(), (await w.garden()).huginn.now], [null, false]);
    await w.goTo(0, 21 * 60);
    assert.strictEqual((await w.garden()).huginn, null, 'its time goes on meanwhile');
  } finally { await w.close(); }
});

test('it is dark long before it is late: a phone may still be told of something, and a storm is trouble', async () => {
  let load = 'normal';
  const mind = { ...S.freshState({ now: START }).mind, madeAt: START - DAY, askedAt: START, idea: { seq: 1, text: 'May I paint the silo?', size: 'snack', generation: 1, at: START, asked: START } };
  const w = await atHome({ start: at(0, NINETEEN - 30), state: { mind }, readHost: async () => ({ load, space: 'plenty' }) });
  try {
    w.go(60); await w.tick();
    assert.deepStrictEqual([await w.dark(), w.hub.watchField().calls.quiet], [true, false]);
    load = 'strained';
    for (let i = 0; i < 8; i++) { w.go(5); await w.tick(); }
    load = 'normal';
    const { storm } = (await w.garden()).days.at(-1);
    assert.ok(storm >= 30, `${storm} minutes`);
    // It is late when it always is.
    await w.goTo(0, 23 * 60 + 5, { away: true });
    assert.strictEqual(w.hub.watchField().calls.quiet, true);
  } finally { await w.close(); }
});

test('nobody can have it come when it does not', async () => {
  const w = await atHome();
  try {
    await w.goTo(0, 12 * 60);
    assert.strictEqual((await w.came(DAY_1)).body.huginn, null);
    assert.strictEqual((await w.call('GET', '/v1/garden/huginn')).status, 405);
    await w.goTo(0, NINETEEN + 10);
    for (const day of [dayAfter(DAY_1, 1), dayAfter(DAY_1, -1), null, 7, { day: DAY_1 }]) assert.deepStrictEqual([(await w.came(day)).body.huginn.now, w.st().huginn], [true, null], `${day}`);
    assert.ok((await w.call('POST', '/v1/garden/huginn')).status < 500);
    assert.strictEqual(w.st().huginn, null);
    assert.strictEqual((await w.sheet('said&id=toString')).status, 404);
    assert.strictEqual((await w.sheet('said')).status, 404);
    // Whoever says it a second time does not make it stay for longer.
    await w.came(DAY_1);
    const { at: since } = w.st().huginn;
    w.go(20); await w.came(DAY_1);
    assert.strictEqual(w.st().huginn.at, since);
  } finally { await w.close(); }
});

test('it is still there when the server has started again, and has gone when its time is over', async () => {
  const w = await atHome();
  await w.goTo(0, NINETEEN + 5);
  const { body } = await w.came(DAY_1);
  await w.close();
  const again = await atHome({ dataDir: w.dataDir, start: w.now() + 10 * MIN });
  try {
    const { huginn } = await again.garden();
    assert.deepStrictEqual([huginn.now, huginn.at, huginn.sheet], [false, body.huginn.at, body.huginn.sheet]);
    again.go(41); await again.buddy(); await again.tick();
    assert.strictEqual((await again.garden()).huginn, null);
  } finally { await again.close(); }
});

test('it has the evening of that day in its diary, and of no other', async () => {
  const w = await atHome();
  try {
    await w.goTo(0, 20 * 60);
    await w.came(DAY_1);
    const asked = () => w.talker.calls.filter(({ task }) => task === 'day');
    await w.goTo(2, 9 * 60, { away: false });
    await w.goTo(4, 9 * 60, { away: false });
    const with1 = asked().filter(({ day }) => day.built.some((l) => l.startsWith('Huginn, the old raven, looked in this evening')));
    assert.ok(asked().length >= 3, `${asked().length} days thought over`);
    assert.strictEqual(with1.length, 1);
    assert.strictEqual(with1[0].day.day, DAY_1);
  } finally { await w.close(); }
});

test('where it sits goes with the old ones, for whom the land is moved', async () => {
  const w = await atHome({ start: at(0, NINETEEN - 30) });
  try {
    const s = w.st();
    const [m] = s.family;
    s.family = [...Array.from({ length: 12 }, (_, i) => ({ ...structuredClone(m), generation: i + 1, retiredAt: START - (60 - i) * DAY })), { ...m, generation: 13 }];
    w.go(40); await w.buddy(); await w.tick();
    const { huginn } = await w.garden();
    const off = G.shiftOf(12);
    const { at: where, lamp } = G.perchOf({});
    assert.ok(off > 0);
    assert.deepStrictEqual([huginn.at, huginn.lamp.at], [[where[0] + off, where[1]], [lamp[0] + off, lamp[1]]]);
    await w.came(DAY_1);
    assert.deepStrictEqual((await w.garden()).busy.at, [where[0] + off - 48, 240]);
  } finally { await w.close(); }
});

// ---- its file ----------------------------------------------------------------------------------------------------------------------------

test('what a file says of its last evening is an evening and an hour: anything else is lost, and the copy may know it', () => {
  const last = { day: DAY_1, at: START, on: 'library' };
  const good = JSON.parse(JSON.stringify({ ...livedFor(START), huginn: last }));
  const read = (raw, spare = null) => { const repairs = []; const { huginn } = S.normalize(structuredClone(raw), { now: START + DAY, repairs, spare }); return { huginn, repairs: repairs.filter((l) => /huginn/.test(l)).length }; };
  assert.deepStrictEqual(read(good), { huginn: last, repairs: 0 });
  for (const huginn of [{ ...last, day: 'today' }, { day: DAY_1 }, { ...last, at: -1 }, { ...last, at: 'x' }, { day: DAY_1, at: START }, { ...last, on: 7 }, 7, [], 'no']) {
    assert.deepStrictEqual([read({ ...good, huginn }), read({ ...good, huginn }, good).huginn], [{ huginn: null, repairs: 1 }, last], JSON.stringify(huginn));
  }
  // Whatever else is in it is not kept, and a file from before there was any of it is sound.
  assert.deepStrictEqual(read({ ...good, huginn: { ...last, more: 1 } }).huginn, last);
  const { huginn, ...older } = good;
  assert.deepStrictEqual(read(older), { huginn: null, repairs: 0 });
});

test('no picture of it is far brighter by night than what is round it, and none is black', () => {
  for (const night of [false, true]) for (const sheet of [H.huginnSheet(night), H.farSheet(night)]) for (const n of sheet.frames.keys()) {
    const all = filled(sheet, n).map(([, , c]) => bright(c));
    assert.ok(least(all) > 60, `${night}, ${n}: ${least(all)}`);
  }
});
