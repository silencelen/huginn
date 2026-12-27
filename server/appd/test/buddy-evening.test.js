'use strict';
// The garden's evening: the sky turns red as the sun goes down where the garden is, and then it is dark, long before it is
// late. What a client is told of that, and that all of the land is in the same light.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const G = require('../lib/buddy/garden');
const D = require('../lib/buddy/drawn');
const S = require('../lib/buddy/state');
const { meadow } = require('../lib/buddy/meadow');
const { hangingSheet } = require('../lib/buddy/clothes');
const { bush } = require('../lib/buddy/toys');
const { camp } = require('../lib/buddy/camps');
const { movingIn, movingSheet } = require('../lib/buddy/moving');
const { outsideSheet } = require('../lib/buddy/outside');
const { GROWN, MIN, DAY, timed, plan, fakeTalker, scratch, file } = require('./fixtures/buddy-rig');

const SEASONS = ['spring', 'summer', 'autumn', 'winter'];
const HOUSES = { library: 2, 'art-museum': 2, 'music-hall': 2, 'travel-museum': 2 };
const lum = (c) => { const [r, g, b] = [1, 3, 5].map((i) => { const v = parseInt(c.slice(i, i + 2), 16) / 255; return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4; }); return 0.2126 * r + 0.7152 * g + 0.0722 * b; };
const ratio = (a, b) => { const [x, y] = [lum(a), lum(b)].sort((p, q) => q - p); return (x + 0.05) / (y + 0.05); };
/** How much redder than blue the pixels of these rows are, taken together. */
const warmth = ({ palette, rows }, from = 0, to = rows.length) => {
  let [sum, n] = [0, 0];
  for (let y = from; y < to; y++) for (const c of rows[y]) { const hex = palette[c]; if (hex) { sum += parseInt(hex.slice(1, 3), 16) - parseInt(hex.slice(5, 7), 16); n++; } }
  return sum / n;
};
const most = (picture) => { const n = new Map(); for (const row of picture.rows) for (const c of row) n.set(c, (n.get(c) || 0) + 1); return [...n].sort((a, b) => b[1] - a[1]).map(([c]) => picture.palette[c]); };

test('in every season and all along the land the sky is red over a land that is darker than by day and lighter than by night', () => {
  for (const season of SEASONS) {
    const [day, dusk, night] = [{}, { dusk: true }, { night: true }].map((o) => G.garden({ season, houses: HOUSES, elders: [1, 2], ...o }));
    assert.deepStrictEqual([day.dusk, dusk.dusk, dusk.night, night.dusk], [undefined, true, false, undefined]);
    assert.deepStrictEqual([dusk.wide, dusk.seen, dusk.places, dusk.walk, dusk.stand, dusk.flies], [day.wide, day.seen, day.places, day.walk, day.stand, day.flies], 'it is the same land');
    assert.ok(Object.values(dusk.palette).every((c) => /^#[0-9a-f]{6}$/.test(c)) && Object.keys(dusk.palette).length < 4_000, `${Object.keys(dusk.palette).length} colours`);
    // Every stretch of it, but for the woods, where one does not see the sky.
    for (let x = 0; x + 220 <= 1_040; x += 220) assert.ok(warmth({ palette: dusk.palette, rows: dusk.rows.map((r) => [...r].slice(x, x + 220).join('')) }, 90, 130) > 90, `${season}, from ${x}`);
    assert.ok(warmth(dusk, 60, 130) > warmth(day, 60, 130) + 60, season);
    const grass = (g) => lum(most({ palette: g.palette, rows: g.rows.slice(235, 250) })[0]);
    assert.ok(grass(day) > grass(dusk) * 1.2 && grass(dusk) > grass(night) * 1.4, `${season}: ${[day, dusk, night].map(grass)}`);
    assert.ok(ratio(dusk.ink, dusk.ground) >= 4.5 && ratio(night.ink, night.ground) >= 4.5, `${season}: words on it can be read`);
  }
});

test('between the trees of the woods the light is never as yellow as the sky over the hills', () => {
  for (const season of SEASONS) {
    const { palette, rows } = G.garden({ season, dusk: true });
    const yellow = new Set(Object.keys(palette).filter((c) => { const [r, g, b] = [1, 3, 5].map((i) => parseInt(palette[c].slice(i, i + 2), 16)); return r > 245 && g > 200 && b < 170; }));
    const [first, last] = D.WOODS.map((x, n) => x + (n ? -15 : 45));
    const many = rows.slice(60, G.TURF).reduce((sum, row) => sum + [...row.slice(first, last)].filter((c) => yellow.has(c)).length, 0);
    assert.ok(many < 20, `${season}: ${many}`);
  }
});

test('the small meadow, the shelters and all small things are in the red light, too', () => {
  for (const season of SEASONS) {
    const [day, dusk] = [{}, { dusk: true }].map((o) => meadow({ season, houses: { library: 1 }, elders: [1], ...o }));
    assert.ok(dusk.dusk === true && !('dusk' in day) && warmth(dusk, 0, 60) > 90 && warmth(day, 0, 60) < 40, season);
    assert.ok(ratio(dusk.ink, dusk.ground) >= 4.5, season);
  }
  const lights = [{ night: false, weather: null }, { night: false, weather: null, dusk: true }, { night: true, weather: null }];
  /** Each thing in the three lights is another picture of the same size. */
  const three = (what, of) => {
    const all = lights.map(of);
    assert.strictEqual(new Set(all.map((p) => JSON.stringify([p.palette, p.rows || p.frames]))).size, 3, what);
    assert.strictEqual(new Set(all.map((p) => JSON.stringify(p.size || [p.wide, p.tall]))).size, 1, what);
  };
  three('the bush', (o) => bush({ season: 'summer', ...o }));
  three('the rope with a scarf on it', (o) => hangingSheet('scarf', 1, o));
  three('the inside of the hut', (o) => camp({ shelter: 'hut', part: 0, finds: [] }, { season: 'summer', ...o }));
  three('the sails of the mill', (o) => movingSheet('sails', { season: 'summer', houses: HOUSES, ...o }));
  three('a kite', (o) => outsideSheet('kite', { to: 'sea', wind: 1, ...o }));
  assert.ok(movingIn({ season: 'summer', night: false, weather: null, dusk: true }).length > 0, 'the land does not stand still');
  // A colour that lies over others stays as it is.
  assert.deepStrictEqual([D.redLight('#1d4a4558'), /^#[0-9a-f]{6}$/.test(D.redLight('#437f3b'))], ['#1d4a4558', true]);
});

test('the sun goes down over home, the mountains and the sea: it is seen when the sky turns red, and hidden when it is dark', () => {
  const sun = G.sunsetSheet();
  const [r, core] = [sun.size / 2, 9];
  assert.ok(sun.size <= 192 && sun.foot[0] === r && sun.foot[1] === r && sun.clips.now.length === 1);
  assert.ok(sun.frames[0].every((row) => row.length === sun.size && [...row].every((c) => c === '.' || /^#[0-9a-f]{6}([0-9a-f]{2})?$/.test(sun.palette[c]))));
  for (const season of SEASONS) for (const houses of [{}, { library: 0 }, { library: 1 }, HOUSES]) for (const elders of [[], [1], Array.from({ length: 12 }, (_, i) => i + 1)]) {
    const { sky, wide } = G.garden({ season, dusk: true, houses, elders });
    const suns = G.sunsIn(elders.length);
    assert.strictEqual(suns.length, 3);
    suns.forEach(({ at: [x, y], down }, i) => {
      const what = `${season}, ${JSON.stringify(houses)}, ${elders.length} old ones, the ${i + 1}th`;
      assert.ok(x > r && x < wide - r && down > 40, what);
      const free = (row) => { let n = 0; for (let dx = -core; dx < core; dx++) for (let dy = -core; dy < core; dy++) if (Math.hypot(dx + 0.5, dy + 0.5) < core && row + dy < sky[x + dx]) n++; return n / (Math.PI * core * core); };
      assert.ok(free(y) > 0.95, `${what}: all of it is in the sky at first, ${free(y)}`);
      assert.ok(free(y + down / 2) > 0.3, `${what}: half way down it is seen still, ${free(y + down / 2)}`);
      assert.strictEqual(free(y + down), 0, `${what}: and then it has gone`);
    });
  }
});

test('nobody sees that in a storm or in a fog, nor is there a skyline then', () => {
  for (const weather of ['storm', 'fog']) assert.deepStrictEqual([G.garden({ weather }).sky, G.garden({ weather, night: true }).sky], [[], []]);
  assert.deepStrictEqual(G.garden({}).sky, []);
});

// ---- on a server ---------------------------------------------------------------------------------------------------------------------

const LONDON = { name: 'London', area: 'England', country: 'United Kingdom', north: 51.51, east: -0.13, tz: 'Europe/London' };
/** Noon of a Sunday in March on which nothing is to be celebrated: the sun goes down at ten to six. */
const NOON = Date.UTC(2027, 2, 7, 12);
const at = (hour, minute = 0) => NOON + ((hour - 12) * 60 + minute) * MIN;

/** The hub with one that is grown and at home, in London, whose person looks in now and then. */
async function inLondon({ change = () => { }, start = NOON, ...rig } = {}) {
  const dir = scratch();
  const born = start - 40 * DAY;
  const { state } = S.hatch(S.freshState({ now: born, seed: '14'.repeat(32) }), { client: 'desktop', now: born, tz: 'UTC', serverZone: 'UTC' });
  const s = S.lived(state, { inputTokens: GROWN, outputTokens: 0 }, born).state;
  Object.assign(s, { settings: { ...s.settings, place: LONDON }, party: null, rest: { ...s.rest, seenAt: start }, mind: { ...s.mind, madeAt: start - DAY } });
  change(s);
  fs.mkdirSync(path.join(dir, 'buddy'));
  fs.writeFileSync(file(dir, 'state.json'), JSON.stringify(s));
  const w = await timed({ start, talker: fakeTalker(), dataDir: dir, readPlan: () => plan(30, 40), ...rig });
  const body = async (p) => (await w.call('GET', p)).body;
  Object.assign(w, {
    garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy?client=desktop'), sheet: (of) => w.call('GET', `/v1/buddy/sheet?of=${of}`),
    goTo: async (hour, minute = 0) => { while (w.now() < at(hour, minute)) { w.go(Math.min(20, (at(hour, minute) - w.now()) / MIN)); await w.buddy(); await w.tick(); } },
  });
  await w.buddy(); await w.tick();
  return w;
}

test('a client is told when the sky has turned red and when it is dark, and has other pictures for each of them', async () => {
  const w = await inLondon();
  try {
    const looks = async () => { const [g, land, small] = [await w.garden(), (await w.sheet('garden')).body, (await w.sheet('meadow')).body]; assert.strictEqual(g.sheets.garden, land.key); return { g, land, small }; };
    const day = await looks();
    assert.deepStrictEqual([day.g.sunset, day.land.night, 'dusk' in day.land, day.land.sky, (await w.sheet('sunset')).status], [null, false, false, [], 404]);
    await w.goTo(17, 39);
    assert.strictEqual((await w.garden()).sunset, null);
    await w.goTo(17, 45);
    const red = await looks();
    const { from, to, suns, sheet } = red.g.sunset;
    assert.deepStrictEqual([to - from, from <= 0 && from >= -6 * MIN, suns], [30 * MIN, true, G.sunsIn(0)]);
    assert.strictEqual((await w.sheet('sunset')).body.key, sheet);
    assert.deepStrictEqual([red.land.dusk, red.land.night, red.small.dusk, red.small.night, red.land.sky.length], [true, false, true, false, red.land.wide]);
    // By the minute it is the same evening, and nothing has to be fetched anew.
    w.go(10); const later = await looks();
    assert.deepStrictEqual([later.g.sunset.from, later.g.sunset.to, later.land.key, later.small.key], [from - 10 * MIN, to - 10 * MIN, red.land.key, red.small.key]);
    await w.goTo(18, 15);
    const dark = await looks();
    assert.deepStrictEqual([dark.g.sunset, dark.land.night, 'dusk' in dark.land, (await w.sheet('sunset')).status], [null, true, false, 404]);
    assert.strictEqual(new Set([day, red, dark].flatMap(({ land, small }) => [land.key, small.key])).size, 6);
    // It is dark, and not late: it goes about with its lantern, and nobody sleeps.
    const poses = [];
    for (let i = 0; i < 9; i++) { poses.push((await w.buddy()).buddy.mood.pose); w.go(20); await w.tick(); }
    assert.deepStrictEqual([poses.includes('lantern'), poses.includes('asleep')], [true, false], `${poses}`);
    await w.goTo(23);
    assert.strictEqual((await w.garden()).sunset, null);
  } finally { await w.close(); }
});

/** The hours of a day, by the clock of the garden, in which a phone may ring for an idea that waits. */
async function rings(tz) {
  const w = await inLondon({ change: (s) => {
    s.settings.tz = tz;
    s.mind = { ...s.mind, seq: 1, idea: { seq: 1, at: NOON, text: 'May I paint the sea?', size: 'snack', generation: S.living(s).generation, asked: NOON }, askedAt: NOON };
  } });
  const all = [];
  try {
    for (let i = 0; i < 24; i++) { w.go(60); await w.tick(); const { calls } = w.hub.watchField(); if (!calls.quiet) all.push(new Date(w.now()).getUTCHours()); }
  } finally { await w.close(); }
  return all.sort((a, b) => a - b);
}

test('no phone rings at night, neither by the clock of the garden nor by that of whoever it belongs to', async () => {
  const here = await rings('Europe/London');
  assert.deepStrictEqual(here, [9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20]);
  assert.deepStrictEqual(await rings('Etc/UTC'), here, 'a zone that is nowhere says nothing');
  // In Los Angeles it is eight hours earlier, and in Tokyo nine hours later.
  assert.deepStrictEqual(await rings('America/Los_Angeles'), [13, 14, 15, 16, 17, 18, 19, 20]);
  assert.deepStrictEqual(await rings('Asia/Tokyo'), [9, 10, 11, 12, 13, 20]);
});

test('when somebody comes by goes by their own clock', async () => {
  // From one to six in the afternoon there, which is from nine in the evening on in London.
  const w = await inLondon({ start: at(21), change: (s) => { s.settings.tz = 'America/Los_Angeles'; } });
  try {
    for (let i = 0; i < 24; i++) { w.go(30); const hour = (new Date(w.now()).getUTCHours() + 16) % 24; if (hour >= 13 && hour < 18) await w.buddy(); await w.tick(); }
    const days = w.hub.state().days.filter((d) => d.visits);
    assert.ok(days.reduce((sum, d) => sum + d.visits, 0) > 5);
    assert.deepStrictEqual(days.flatMap((d) => [d.late || 0, d.early || 0, d.evening || 0]).filter(Boolean), [], 'an afternoon is none of those');
  } finally { await w.close(); }
});

test('a garden that is moved to where it is day has nobody on its roof any more, and what waited goes on', async () => {
  const party = { from: 'fledgling', to: 'grown', at: NOON - DAY, seen: 0 };
  const w = await inLondon();
  try {
    await w.goTo(21);
    const s = w.hub.state();
    s.huginn = { day: '2027-03-07', at: w.now(), on: 'fence' }; s.party = party;
    assert.deepStrictEqual([(await w.garden()).party.now, (await w.buddy()).waits], [false, null]);
    s.settings.place = { ...LONDON, name: 'Los Angeles', north: 34.05, east: -118.24, tz: 'America/Los_Angeles' };
    assert.deepStrictEqual([(await w.garden()).huginn, (await w.garden()).party.now, (await w.buddy()).waits], [null, true, 'party']);
  } finally { await w.close(); }
});

test('wherever Huginn sits on the houses there are, a view has to show that', () => {
  for (const houses of [{}, { library: 0 }, { 'art-museum': 2, 'music-hall': 1 }, { library: 2, 'art-museum': 2, 'music-hall': 2, 'travel-museum': 2 }]) {
    const { flies } = G.garden({ houses });
    const tops = ['fence', ...Object.keys(houses)].map((on) => G.perchOf(houses, on).top);
    assert.strictEqual(flies, Math.min(...tops));
  }
});

test('in a storm it gets dark without a red sky', async () => {
  let load = 'normal';
  const w = await inLondon({ readHost: async () => ({ load, space: 'plenty' }) });
  try {
    await w.goTo(17, 45);
    assert.ok((await w.garden()).sunset);
    load = 'strained';
    for (let i = 0; i < 6; i++) { w.go(1); await w.tick(); }
    const land = (await w.sheet('garden')).body;
    assert.deepStrictEqual([land.weather, 'dusk' in land, (await w.garden()).sunset, (await w.sheet('sunset')).status], ['storm', false, null, 404]);
  } finally { await w.close(); }
});

test('what waits for its person in the garden does so on a dark evening, too, until it is late', async () => {
  const party = { from: 'fledgling', to: 'grown', at: NOON - DAY, seen: 0 };
  const w = await inLondon({ change: (s) => { s.party = party; } });
  try {
    for (const [hour, minute, now] of [[14, 0, true], [17, 50, true], [20, 0, true], [22, 55, true], [23, 5, false]]) {
      await w.goTo(hour, minute);
      const { party: is } = await w.garden();
      const { waits } = await w.buddy();
      assert.deepStrictEqual([is.now, waits], [now, now ? 'party' : null], `at ${hour}:${minute}`);
    }
    // In the morning after, as early as the first light, and again while it naps by day because nobody came.
    w.to(at(24 + 5, 5)); await w.buddy(); await w.tick();
    w.to(at(24 + 12));
    assert.strictEqual((await w.garden()).party.now, true, 'a nap by day is no night');
  } finally { await w.close(); }
});

test('the old ones are up while it is dark and early, and asleep when it is late', async () => {
  const w = await inLondon();
  try {
    const s = w.hub.state();
    const [m] = s.family;
    s.family = [{ ...structuredClone(m), generation: 1, retiredAt: NOON - 30 * DAY }, { ...m, generation: 2 }];
    const elder = async () => (await w.garden()).sheets.elders[1];
    const up = await elder();
    await w.goTo(17, 50); const red = await elder();
    await w.goTo(21); const evening = await elder();
    const { clips } = (await w.sheet('elder&generation=1')).body;
    await w.goTo(23, 10); const late = await elder();
    assert.strictEqual(new Set([up, red, evening, late]).size, 4, `${[up, red, evening, late]}`);
    assert.ok(clips.petted && clips.now.length > (await w.sheet('elder&generation=1')).body.clips.now.length, 'awake it blinks and looks about');
  } finally { await w.close(); }
});
