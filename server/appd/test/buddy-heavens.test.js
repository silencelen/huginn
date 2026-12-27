'use strict';
// What is in the sky over the garden by night, as it is outside: the moon of that night, and on some nights shooting stars. And the
// apple tree, which was planted on the day they met and is a year older with every year.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const HV = require('../lib/buddy/heavens');
const G = require('../lib/buddy/garden');
const B = require('../lib/buddy/builds');
const S = require('../lib/buddy/state');
const { yearsSince } = require('../lib/buddy/calendar');
const { meadow } = require('../lib/buddy/meadow');
const { camp, hasMoon: moonInCamp } = require('../lib/buddy/camps');
const { ROOMS, partsOf, hasMoon, room } = require('../lib/buddy/rooms');
const { GROWN, MIN, DAY, timed, plan, fakeTalker, scratch, file } = require('./fixtures/buddy-rig');
const { works } = require('./fixtures/buddy-works');

const HOUSES = { library: 2, 'art-museum': 2, 'music-hall': 2, 'travel-museum': 2 };
const LOOKOUT = { patch: { step: 4, kinds: ['corn', 'cabbages', 'carrots'], grown: 3, glass: null }, lookout: B.STEPS.length };
const upTo = (n) => Array.from({ length: n }, (_, i) => i);
const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
const light = (c) => rgb(c).reduce((a, b) => a + b);
const colourAt = (g, x, y) => g.palette[g.rows[y][x]];
/** The colours of a round piece of such a picture. */
const round = (g, [x, y], r) => upTo(2 * r).flatMap((i) => upTo(2 * r).filter((j) => Math.hypot(i + 0.5 - r, j + 0.5 - r) < r).map((j) => colourAt(g, x - r + i, y - r + j)));

// ---- the moon ----------------------------------------------------------------------------------------------------------------

test('it is new, half and full when the almanac says so', () => {
  const at = (...day) => Date.UTC(...day);
  for (const [degrees, when] of [
    [180, at(2026, 0, 3, 10, 3)], [270, at(2026, 0, 10, 15, 48)], [0, at(2026, 0, 18, 19, 52)], [90, at(2026, 0, 26, 4, 47)],
    // With the eclipses it is certain: of the sun on 12 August 2026 and 2 August 2027, of the moon on 3 March 2026.
    [0, at(2026, 7, 12, 17, 37)], [0, at(2027, 7, 2, 10, 5)], [180, at(2026, 2, 3, 11, 38)], [0, at(2000, 0, 6, 18, 14)],
  ]) {
    const off = Math.abs(((HV.moonAt(when) - degrees + 540) % 360) - 180);
    assert.ok(off < 1.2, `${new Date(when).toISOString()}: ${off} degrees off`);
    assert.strictEqual(HV.moonSeen(when), (degrees / 360) * HV.MONTH);
  }
  assert.deepStrictEqual([0, 1, 4, 7, 8, 12, 15].map(HV.moonIn), ['no moon', 'a thin moon', 'half a moon', 'an almost full moon', 'a full moon', 'half a moon', 'a thin moon']);
});

test('it goes through all of its pictures in a month, each for about two days, and the other way round in the south', () => {
  const from = Date.UTC(2026, 11, 1);
  const seen = upTo(24 * 400).map((h) => HV.moonSeen(from + h * 3600_000));
  const runs = seen.reduce((all, n) => { if (all.length && all.at(-1)[0] === n) all.at(-1)[1]++; else all.push([n, 1]); return all; }, []).slice(1, -1);
  for (const [i, [n, hours]] of runs.entries()) {
    assert.ok(hours >= 34 && hours <= 56, `${n} for ${hours} hours`);
    if (i) assert.strictEqual(n, (runs[i - 1][0] + 1) % HV.MONTH);
  }
  for (const h of [0, 100, 333]) assert.strictEqual(HV.moonSeen(from + h * 3600_000, 'south'), (HV.MONTH - seen[h]) % HV.MONTH);
});

test('its pictures show so much of it as there is, from the right while there is more of it every night', () => {
  // How bright each half of it is, as the garden paints it.
  const halves = upTo(HV.MONTH).map((n) => {
    const g = G.garden({ season: 'summer', night: true, moon: n });
    const [x, y] = G.MOONS[0];
    const bright = (dx) => upTo(20).filter((i) => light(colourAt(g, x + dx, y - 10 + i)) > 500).length;
    return [bright(-5), bright(4)];
  });
  const shares = halves.map(([l, r]) => l + r);
  assert.deepStrictEqual([shares[0], shares[8] >= 34], [0, true], `${shares}`);
  for (let n = 1; n < 8; n++) {
    assert.ok(shares[n] >= shares[n - 1] && shares[16 - n] === shares[n], `${shares}`);
    assert.deepStrictEqual(halves[16 - n], [halves[n][1], halves[n][0]], `${n}: seen in a mirror`);
    assert.ok(halves[n][1] >= halves[n][0], `${n}: ${halves[n]}`);
  }
});

test('by night it is over home, beside the lookout, over the mountains and over the sea, and no cloud is before it', () => {
  for (const season of ['summer', 'winter']) for (const elders of [[], upTo(9).map((n) => n + 1)]) for (const much of [0, 1]) {
    const o = { season, houses: HOUSES, elders, builds: LOOKOUT, tree: 10, much };
    const [none, fresh, full] = [null, 0, 8].map((moon) => G.garden({ ...o, night: true, moon }));
    const off = full.stand[0] - G.garden({ ...o, elders: [], night: true }).stand[0];
    for (const [x, y] of G.MOONS) {
      const place = [x + off, y];
      const mean = (g) => round(g, place, 9).reduce((all, c) => all + light(c), 0) / round(g, place, 9).length;
      assert.ok(mean(full) > 600, `${season}, ${elders.length} old ones, at ${x}: ${mean(full)}`);
      // A new one is only just to be seen, and there is no light round it.
      assert.ok(mean(fresh) > mean(none) + 10 && mean(fresh) < mean(none) + 45, `${x}: ${mean(fresh)} beside ${mean(none)}`);
      // No star shines through what of it is dark.
      assert.ok(round(fresh, place, 11).every((c) => light(c) < mean(fresh) + 60), `${season}, at ${x}`);
      const ring = (g) => light(colourAt(g, place[0], place[1] - 14));
      assert.ok(ring(full) > ring(none) + 25 && ring(fresh) === ring(none), `${x}: ${[none, fresh, full].map(ring)}`);
    }
    // It is nowhere else, and it changes nothing that stands there.
    const [ends] = [full.sky];
    for (let x = 0; x < full.wide; x += 3) if (Math.min(...G.MOONS.map(([mx]) => Math.abs(mx + off - x))) > 34) for (let row = 0; row < full.rows.length; row += 5) assert.strictEqual(colourAt(full, x, row), colourAt(none, x, row), `${x}, ${row}`);
    for (const [x] of G.MOONS.slice(0, 3)) for (let row = ends[x + off]; row < full.rows.length; row += 3) assert.strictEqual(colourAt(full, x + off, row), colourAt(none, x + off, row), `${x}, ${row}`);
  }
  assert.deepStrictEqual(G.garden({ moon: 8 }).rows, G.garden({}).rows, 'by day there is none');
});

test('it lies on the sea as far as there is light in it, and on nothing else', () => {
  const [none, thin, full] = [0, 2, 8].map((moon) => G.garden({ season: 'summer', night: true, moon }));
  const [x] = G.MOONS.at(-1);
  const changed = (g) => { const all = []; for (let row = g.sky[x]; row < g.rows.length; row++) for (let dx = -60; dx < 60; dx++) if (colourAt(g, x + dx, row) !== colourAt(none, x + dx, row)) all.push([x + dx, row]); return all; };
  const [a, b] = [thin, full].map(changed);
  assert.ok(a.length > 15 && b.length > a.length * 2, `${a.length}, ${b.length}`);
  for (const [, row] of b) assert.ok(row >= G.TURF - 30 && row < G.TURF - 2, `row ${row}`);
});

test('it is in the small meadow and in the windows of rooms and shelters as well', () => {
  const differs = (paint) => JSON.stringify(paint(8)) !== JSON.stringify(paint(0));
  assert.ok(differs((moon) => meadow({ season: 'summer', night: true, houses: { library: 1 }, elders: [1], moon })));
  const hut = (o) => differs((moon) => camp({ shelter: 'hut', part: 1, finds: [] }, { season: 'summer', ...o, moon }));
  assert.deepStrictEqual([hut({ night: true }), hut({})], [true, false], 'and not by day');
  const parts = Object.keys(ROOMS).flatMap((house) => partsOf(house, works(house, 6)).flatMap(({ parts: its }) => its));
  assert.ok(parts.some((p) => differs((moon) => room(p, { season: 'summer', night: true, moon }))));
});

// ---- shooting stars ----------------------------------------------------------------------------------------------------------

test('they fall on the same nights every year, on others in the south, and more of them on some', () => {
  const year = upTo(365).map((n) => new Date(Date.UTC(2027, 0, 1) + n * DAY).toISOString().slice(0, 10));
  const [north, south] = ['north', 'south'].map((half) => year.filter((day) => HV.fallsOn(day, half)));
  assert.deepStrictEqual([north.length, south.length], [17, 16]);
  assert.deepStrictEqual(['2026-08-12', '2031-08-12', '2026-08-15', '2026-12-13', '2027-01-03'].map((day) => (HV.fallsOn(day) || {}).name), ['Perseids', 'Perseids', undefined, 'Geminids', 'Quadrantids']);
  assert.deepStrictEqual([HV.fallsOn('2026-08-12', 'south'), HV.fallsOn('2026-07-30', 'north')], [null, null]);
  const [many, some] = [HV.fallsOn('2026-08-12'), HV.fallsOn('2026-10-21')].map(({ every }) => every);
  assert.ok(many[0] < many[1] && many[1] < some[1] && many[0] < some[0], `${many}, ${some}`);
  assert.strictEqual(HV.tonight(8, HV.fallsOn('2026-08-12')), 'Tonight there is a full moon, and there are shooting stars: the Perseids.');
  assert.strictEqual(HV.tonight(0, null), 'Tonight there is no moon.');
});

test('one falls from the right to the left in less than a second, with what an app can show', () => {
  const { size, foot, palette, frames, clips } = HV.fallingSheet();
  assert.ok(size <= 192 && foot.every((v) => v >= 0 && v < size));
  assert.ok(frames.every((rows) => rows.length === size && rows.every((row) => row.length === size && [...row].every((c) => c === '.' || /^#[0-9a-f]{8}$|^#[0-9a-f]{6}$/.test(palette[c])))));
  assert.deepStrictEqual(Object.keys(clips), ['now', 'faint']);
  for (const [name, clip] of Object.entries(clips)) {
    assert.ok(clip.reduce((all, [, ms]) => all + ms, 0) < 1_000, name);
    for (const [i, [n, ms, dx, dy]] of clip.entries()) {
      assert.ok(frames[n] && ms >= 30 && [dx, dy].every((v) => Number.isInteger(v) && Math.abs(v) <= size), `${name} ${i}`);
      if (i) assert.deepStrictEqual([dx - clip[i - 1][2], dy - clip[i - 1][3]], [-4, 2], `${name} ${i}`);
    }
    // It draws its tail behind it, and burns out.
    const seen = clip.map(([n]) => frames[n].join('').replace(/\./g, '').length);
    assert.ok(seen[0] < Math.max(...seen) / 3 && seen.every((many) => many > 0), `${name}: ${seen}`);
  }
});

// ---- the apple tree ----------------------------------------------------------------------------------------------------------

test('it is a year older on every day they met, also when that was the 29th of February', () => {
  const at = (day) => Date.parse(`${day}T00:00:00Z`);
  const met = at('2026-12-22');
  assert.deepStrictEqual(['2026-12-22', '2026-12-31', '2027-12-21', '2027-12-22', '2036-12-22', '2026-12-01'].map((day) => yearsSince(at(day), met)), [0, 0, 0, 1, 10, 0]);
  const leap = at('2028-02-29');
  assert.deepStrictEqual(['2029-02-27', '2029-02-28', '2032-02-28', '2032-02-29'].map((day) => yearsSince(at(day), leap)), [0, 1, 3, 4]);
});

const red = (c) => { const [r, g, b] = rgb(c); return r > 190 && g < 90 && b < 90; };
const treeIn = (g) => g.places.find((p) => p.build === 'tree');
/** How many red pixels there are in its place. */
const apples = (g) => { const { x, y, wide, tall } = treeIn(g); let n = 0; for (let j = y; j < y + tall; j++) for (let i = x; i < x + wide; i++) if (red(colourAt(g, i, j))) n++; return n; };

test('it stands beside the lookout, is larger every year until it is grown, and has apples on it from the tenth on', () => {
  for (const season of ['spring', 'summer', 'autumn', 'bare', 'winter']) {
    const all = upTo(13).map((tree) => G.garden({ season, houses: HOUSES, builds: LOOKOUT, tree }));
    const its = all.map(treeIn);
    for (let n = 1; n <= G.GROWN; n++) assert.ok(its[n].wide >= its[n - 1].wide && its[n].tall > its[n - 1].tall, `${season}, ${n} years: ${JSON.stringify(its[n])}`);
    for (const n of [11, 12]) assert.deepStrictEqual([its[n], all[n].rows], [its[10], all[10].rows], `${season}, ${n} years`);
    const lookout = all[10].places.find((p) => p.build === 'lookout');
    assert.ok(its[10].x >= lookout.x + lookout.wide - 4, `${season}: it does not reach the lookout, ${its[10].x} and ${lookout.x + lookout.wide}`);
    // It takes nothing from where the buddy goes about, nor does it make a view smaller.
    const without = G.garden({ season, houses: HOUSES, builds: LOOKOUT });
    assert.deepStrictEqual([all[10].roam, all[10].seen, all[10].stand, treeIn(without)], [without.roam, without.seen, without.stand, undefined], season);
    if (season === 'summer' || season === 'autumn') assert.ok(apples(all[10]) > 60 && apples(all[9]) < 8, `${season}: ${[9, 10].map((n) => apples(all[n]))}`);
  }
});

test('its card says since when it is there, how old it is, and what is on it', () => {
  const says = (years, season) => B.treeView('2026-12-22', years, season).says;
  assert.deepStrictEqual(B.treeView('2026-12-22', 0, 'winter'), { id: 'tree', name: 'Your apple tree', says: 'Planted on 22 December 2026, the day you met.' });
  assert.strictEqual(says(1, 'summer'), 'Planted on 22 December 2026, the day you met. It is 1 year old.');
  assert.strictEqual(says(2, 'spring'), 'Planted on 22 December 2026, the day you met. It is 2 years old.');
  assert.strictEqual(says(3, 'spring'), 'Planted on 22 December 2026, the day you met. It is 3 years old. It is in bloom.');
  assert.strictEqual(says(10, 'autumn'), 'Planted on 22 December 2026, the day you met. It is 10 years old. There are apples on it.');
  assert.strictEqual(says(12, 'winter'), 'Planted on 22 December 2026, the day you met. It is 12 years old.');
});

// ---- on a server -------------------------------------------------------------------------------------------------------------

const LONDON = { name: 'London', area: 'England', country: 'United Kingdom', north: 51.51, east: -0.13, tz: 'Europe/London' };
const SYDNEY = { name: 'Sydney', area: 'New South Wales', country: 'Australia', north: -33.87, east: 151.21, tz: 'Australia/Sydney' };

/** The hub with one that is grown and at home in such a [town], whose person looks in now and then; its [builds] as they are given. */
async function inTown(c, { town = LONDON, start, since = 40 * DAY, builds = {}, ...rig }) {
  const dir = scratch();
  const born = start - since;
  const { state } = S.hatch(S.freshState({ now: born, seed: '14'.repeat(32) }), { client: 'desktop', now: born, tz: 'UTC', serverZone: 'UTC' });
  const s = S.lived(state, { inputTokens: GROWN, outputTokens: 0 }, born).state;
  Object.assign(s, { settings: { ...s.settings, place: town }, party: null, rest: { ...s.rest, seenAt: start }, mind: { ...s.mind, madeAt: start - DAY }, builds: { ...s.builds, ...builds } });
  fs.mkdirSync(path.join(dir, 'buddy'));
  fs.writeFileSync(file(dir, 'state.json'), JSON.stringify(s));
  const w = await timed({ start, talker: fakeTalker(), dataDir: dir, readPlan: () => plan(30, 40), ...rig });
  c.after(() => w.close());
  const body = async (p) => (await w.call('GET', p)).body;
  Object.assign(w, {
    garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy?client=desktop'), sheet: (of) => w.call('GET', `/v1/buddy/sheet?of=${of}`),
    until: async (then) => { while (w.now() < then) { w.go(Math.min(20, (then - w.now()) / MIN)); await w.buddy(); await w.tick(); } },
  });
  await w.buddy(); await w.tick();
  return w;
}

test('a client is told of what falls while it is dark, by the evening a night belongs to', async (c) => {
  const w = await inTown(c, { start: Date.UTC(2027, 7, 13, 18) });
  assert.deepStrictEqual([(await w.garden()).falling, (await w.sheet('falling')).status], [null, 404], 'by day');
  await w.until(Date.UTC(2027, 7, 13, 21));
  const { falling } = await w.garden();
  assert.deepStrictEqual([falling.name, falling.every], ['Perseids', HV.fallsOn('2027-08-13').every]);
  const { status, body } = await w.sheet('falling');
  assert.deepStrictEqual([status, body.key, Object.keys(body.clips)], [200, falling.sheet, ['now', 'faint']]);
  // It is the 14th by now, and still that night.
  await w.until(Date.UTC(2027, 7, 14, 1));
  assert.strictEqual((await w.garden()).falling.name, 'Perseids');
  await w.until(Date.UTC(2027, 7, 14, 21));
  assert.deepStrictEqual([(await w.garden()).falling, (await w.sheet('garden')).body.night], [null, true], 'and that is another one');
});

test('in winter they fall until it gets light, and not on the morning before their first night', async (c) => {
  const w = await inTown(c, { start: Date.UTC(2027, 0, 4, 4) });
  const seen = async (hour, minute) => { await w.until(Date.UTC(2027, 0, 4, hour, minute)); const { falling } = await w.garden(); return [(await w.sheet('garden')).body.night, falling && falling.name]; };
  assert.deepStrictEqual([await seen(4, 30), await seen(6, 0), await seen(7, 20), await seen(9, 0), await seen(18, 0)], [[true, 'Quadrantids'], [true, 'Quadrantids'], [true, 'Quadrantids'], [false, null], [true, null]]);
  const v = await inTown(c, { start: Date.UTC(2026, 11, 12, 6) });
  assert.deepStrictEqual([(await v.sheet('garden')).body.night, (await v.garden()).falling], [true, null]);
  await v.until(Date.UTC(2026, 11, 12, 18));
  assert.strictEqual((await v.garden()).falling.name, 'Geminids');
});

test('by the half of the world the garden is in, and not while something is before the sky', async (c) => {
  const w = await inTown(c, { town: SYDNEY, start: Date.UTC(2027, 7, 12, 12) });
  assert.deepStrictEqual([(await w.garden()).falling, (await w.sheet('garden')).body.night], [null, true]);
  const night = Date.UTC(2027, 4, 5, 21);
  const south = await inTown(c, { town: SYDNEY, start: Date.UTC(2027, 4, 5, 12) });
  assert.deepStrictEqual((await south.garden()).falling.every, HV.fallsOn('2027-05-05', 'south').every);
  const storm = await inTown(c, { start: night, readHost: async () => ({ load: 'strained', space: 'plenty' }) });
  await storm.until(night + 40 * MIN);
  const { night: dark, weather } = (await storm.sheet('garden')).body;
  assert.deepStrictEqual([dark, weather, (await storm.garden()).falling], [true, 'storm', null]);
});

test('the garden is another picture when the moon is another one, and says of it what there is to be seen', async (c) => {
  const START = Date.UTC(2026, 11, 23, 22);
  const lookout = { lookout: { by: 1, on: '2026-12-10', step: B.STEPS.length, whole: 1 } };
  const w = await inTown(c, { start: START, builds: lookout });
  const keys = new Set();
  const says = [];
  for (let n = 0; n < 6; n++) {
    await w.until(START + n * DAY);
    const g = await w.garden();
    keys.add(g.sheets.garden);
    says.push(g.builds.find((b) => b.id === 'lookout').says);
    assert.strictEqual((await w.garden()).sheets.garden, g.sheets.garden, 'the same for whoever asks');
  }
  assert.ok(keys.size >= 3, `${keys.size} pictures`);
  assert.match(says[0], /^On clear evenings all the stars can be seen from up there\. Tonight there is a full moon\.$/);
  assert.match(says[5], /Tonight there is (an almost full|half a) moon\.$/);
});

test('while it goes on in the middle of a night only what shows it is another picture', async (c) => {
  // Where it is not to be seen the picture is the same with any of them, and somewhere it is to be seen.
  const parts = Object.keys(ROOMS).flatMap((house) => partsOf(house, works(house, 30)).flatMap(({ parts: its }) => its));
  const sky = { season: 'summer', night: true };
  const same = (paint) => new Set([2, 8, 13].map((moon) => JSON.stringify(paint(moon)))).size === 1;
  const [without, before] = [parts.filter((p) => !hasMoon(p)), parts.filter(hasMoon)];
  assert.ok(without.length > parts.length / 2 && before.length > 0, `${before.length} of ${parts.length}`);
  for (const p of without) assert.ok(same((moon) => room(p, { ...sky, moon })), `${p.house} ${p.part}`);
  assert.ok(before.some((p) => !same((moon) => room(p, { ...sky, moon }))));
  const camps = ['tent', 'cabin', 'hut'].flatMap((shelter) => [0, 1, 2].map((part) => ({ shelter, part, finds: [] })));
  for (const p of camps.filter((q) => !moonInCamp(q))) assert.ok(same((moon) => camp(p, { ...sky, moon })), `${p.shelter} ${p.part}`);
  assert.ok(camps.some((p) => moonInCamp(p) && !same((moon) => camp(p, { ...sky, moon }))));

  // An evening on which that happens between nine and three.
  let start = Date.UTC(2027, 1, 8, 21);
  while (HV.moonSeen(start) === HV.moonSeen(start + 6 * 60 * MIN)) start += DAY;
  const w = await inTown(c, { start });
  const keys = async () => { const { sheets } = await w.garden(); return [sheets.garden, sheets.bush]; };
  const [garden, bush] = await keys();
  assert.ok(garden && bush);
  await w.until(start + 6 * 60 * MIN);
  const after = await keys();
  assert.deepStrictEqual([after[0] === garden, after[1] === bush, (await w.sheet('garden')).body.night], [false, true, true]);
});

test('it writes down that it counted them, on such a night', () => {
  const s = S.freshState({ now: 0, seed: '14'.repeat(32) });
  const [stars, falls] = ['stars', 'falls'].map((what) => B.didOn(S.looksUp(s, '2027-08-12', what).builds, '2027-08-12'));
  assert.deepStrictEqual([stars, falls], [['I looked at the stars from my lookout.'], ['I counted shooting stars from my lookout.']]);
});

test('its tree is as old as the time since they met, and there is none before that', async (c) => {
  const start = Date.UTC(2029, 9, 3, 12);
  const w = await inTown(c, { start, since: 1_100 * DAY });
  const { builds } = await w.garden();
  const met = new Date(start - 1_100 * DAY).toISOString().slice(0, 10);
  assert.deepStrictEqual(builds.find((b) => b.id === 'tree'), B.treeView(met, 3, 'autumn'));
  assert.strictEqual((await w.sheet('garden')).body.places.filter((p) => p.build === 'tree').length, 1);
  const fresh = await timed({ start, talker: fakeTalker() });
  c.after(() => fresh.close());
  const its = async (p) => (await fresh.call('GET', p)).body;
  assert.deepStrictEqual([(await its('/v1/garden')).builds, (await its('/v1/buddy/sheet?of=garden')).places.filter((p) => p.build)], [[], []]);
});
