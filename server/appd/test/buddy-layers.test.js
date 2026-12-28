'use strict';
// The garden in layers, for a client that paints the sky and what is far off by itself: laid over each other they are the one picture there
// is without that, there is one moon and one sun wherever one goes, and nothing that is far off ends where one sees it.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const zlib = require('node:zlib');
const drawn = require('../lib/buddy/garden');
const { litIn } = require('../lib/buddy/heavens');
const inLayers = require('../lib/buddy/layers');
const { SEASONS, WEATHERS } = require('../lib/buddy/land');
const { WIDE: PART } = require('../lib/buddy/rooms');
const { meadow } = require('../lib/buddy/meadow');
const { movingIn } = require('../lib/buddy/moving');
const { laid, goesBy, reader } = require('./fixtures/buddy-layers');
const { setup } = require('./fixtures/buddy-rig');
const { sample, FILE } = require('./fixtures/garden-sample');
const festive = require('../lib/buddy/festive');

const { compose, cloudsOver, shiftOf, LAND, MOONS, SEA } = drawn;
/** Draws each of them once: several tests look at the same ones. */
const once = (draw, had = new Map()) => (o) => { const key = JSON.stringify(o); if (!had.has(key)) had.set(key, draw(o)); return had.get(key); };
const [garden, layers, behind] = [once(drawn.garden), once(inLayers.layers), once(inLayers.behind)];

const upTo = (n) => Array.from({ length: n }, (_, i) => i + 1);
const HOUSES = { library: 1, 'art-museum': 1, 'music-hall': 0, 'travel-museum': 2 };
const at = (o = {}) => ({ houses: HOUSES, tree: 3, elders: [1, 2], ...o });
/** One of each kind of light and of what can be in the air. */
const KINDS = [
  { season: 'summer' }, { season: 'summer', night: true, moon: 8 }, { season: 'autumn', dusk: true }, { season: 'spring', weather: 'shower', clouds: 2, bow: true },
  { season: 'bare', weather: 'storm', elders: upTo(8) }, { season: 'bare', weather: 'fog', night: true }, { season: 'winter', weather: 'snow', night: true, moon: 3, elders: [] },
  { season: 'winter', night: true, feast: 'christmas', moon: 11 }, { season: 'winter', feast: 'christmas' }, { season: 'spring', feast: 'patrick' }, { season: 'winter', feast: 'longest-night', night: true, lit: true },
].map(at);
const inWords = ({ houses, tree, ...o }) => JSON.stringify(o);
/** How far two colours are from each other. */
const apart = (a, b) => Math.max(...[0, 1, 2].map((k) => Math.abs(a[k] - b[k])));
/** In a scene: where one sees the sky, and what is far off. */
const [IS_SKY, IS_FAR] = [1, 2];

test('laid over each other where they were drawn they are the one picture, but for what is in the sky', () => {
  for (const o of KINDS) {
    const [one, all] = [garden(o), layers(o)];
    const { palette, rows, sky, ...rest } = one;
    const { palette: _, rows: __, sky: ___, behind: what, ...same } = all;
    assert.deepStrictEqual([same, Object.keys(what).slice(0, 1), what.far.length], [rest, ['sky'], 3], inWords(o));
    // What hangs in the air on a feast is no sky any more: that is told from the garden without one.
    const { s } = compose({ ...o, feast: null });
    const [was, near, view, far] = [reader(one), reader(all), laid(all, { rest: true }), laid(all, { rest: true, of: ['far'] })];
    const way = MOONS.at(-1)[0] + shiftOf(o.elders.length);
    const bad = { stands: 0, isFar: 0, inSky: 0 };
    for (let y = 0; y < one.tall; y++) for (let x = 0; x < one.wide; x++) {
      const n = near(x, y);
      const d = apart(was(x, y), view.at(x, y));
      const is = s.near[y * one.wide + x];
      if (n && n[3] === 255) { if (d > 0) bad.stands++; }
      else if (is === IS_SKY) { if (far.at(x, y)) bad.inSky++; }
      // The moon is on the water where that is now; and a rainbow with a foot in the grass goes along with that, before the hills.
      else if (is === IS_FAR && d > 5 && !(y >= SEA && Math.abs(x - way) < 40) && o.feast !== 'patrick') bad.isFar++;
    }
    assert.ok(bad.stands <= 20 && bad.isFar <= 80 && bad.inSky <= 20, `${inWords(o)}: ${JSON.stringify(bad)}`);
  }
});

test('nothing that is far off ends or has a gap in any view, however wide it is and wherever one is', () => {
  for (const elders of [0, 2, 8].map(upTo)) for (const season of elders.length === 2 ? ['summer', 'bare'] : ['winter']) {
    const all = layers(at({ season, elders }));
    const near = reader(all);
    const under = Int32Array.from({ length: all.wide }, (_, x) => { let y = 0; while (y < LAND.tall && !near(x, y)) y++; return y; });
    for (const wide of [160, 206, 412, 640, 960, 1280]) for (let x = 0; x <= all.wide - wide; x++) {
      for (const p of all.behind.far) {
        const [first, end] = [Math.max(x, p.covers[0]), Math.min(x + wide, p.covers[1])];
        const from = p.from + goesBy(p, x, wide);
        if (first < end) assert.ok(from <= first && from + p.wide >= end, `${elders.length}, ${wide} from ${x} on: a piece from ${from} to ${from + p.wide} is to be there from ${first} to ${end}`);
      }
      if (x % (wide < 400 ? 97 : 211)) continue;
      const far = laid(all, { x, wide, of: ['far'] });
      // How high it goes in each column, or how high what stands before it does; and no sky below that.
      let before = null;
      for (let i = 0; i < wide; i++) {
        const ground = under[x + i];
        let top = 0;
        while (top < ground && !far.at(i, top)) top++;
        const where = `${elders.length} ${season}, ${wide} from ${x} on, column ${x + i}`;
        const seen = top < ground;
        // The lighthouse is steep, and so is what is on it; its light stays below the woods.
        const tower = all.behind.far[2];
        const steep = Math.abs(x + i - (tower.from + goesBy(tower, x, wide) + 165)) < 40;
        if (seen && !steep) for (let y = top; y < ground; y++) assert.ok(far.at(i, y), `${where}: one sees the sky under what is far off, in row ${y}`);
        if (before && !steep && (seen || before.seen) && Math.abs(ground - before.ground) < 4) assert.ok(Math.abs(top - before.top) <= 10, `${where}: it goes from row ${before.top} to ${top}`);
        before = { top, ground, seen };
      }
    }
  }
});

test('what is far off goes along about a third less, and home, the mountains and the sea lie as they were drawn in the middle of a view', () => {
  const all = layers(at());
  for (const p of all.behind.far) {
    assert.strictEqual(goesBy(p, p.rests - 200, 400), 0);
    assert.deepStrictEqual([p.lags >= 0.25 && p.lags <= 0.4, goesBy(p, p.rests - 170, 400), goesBy(p, p.rests - 230, 400)], [true, Math.round(30 * p.lags), -Math.round(30 * p.lags)]);
  }
});

test('there is one moon by night and one sun by day, and neither is anywhere in the land', () => {
  for (const season of SEASONS) for (const weather of [null, 'snow']) for (let moon = 0; moon < 16; moon += season === 'winter' && !weather ? 1 : 5) {
    const o = at({ season, weather, night: true, moon });
    const [{ behind: { moon: is, way, sun, ...rest }, ...land }, { behind: { moon: none, ...others }, ...bare }] = [layers(o), layers({ ...o, moon: null })];
    assert.deepStrictEqual([land, rest, none, sun], [bare, others, undefined, undefined], `${season} ${weather} ${moon}: nothing else tells that there is one`);
    assert.deepStrictEqual([is.rows.length, is.rows[0].length, is.foot], [is.tall, is.wide, [is.wide / 2, is.tall / 2]]);
    assert.strictEqual(!!way, litIn(moon) > 0.1, `${moon}: it is on the water once it is bright enough`);
  }
  for (const o of KINDS) {
    const { sun, moon } = behind(o);
    assert.deepStrictEqual([!!sun, !!moon], [!o.night && !o.dusk && [undefined, 'shower', 'mist'].includes(o.weather), !!o.night && o.moon !== undefined], inWords(o));
  }
});

test('the stars are as in the picture, by night and only where one sees the sky', () => {
  for (const o of KINDS) {
    const { stars } = behind(o);
    assert.strictEqual(!!stars, !!o.night && !o.weather, inWords(o));
    if (!stars) continue;
    const all = Object.values(stars.at).flatMap((l) => l.flatMap((x, i) => (i % 2 ? [] : [[x, l[i + 1]]])));
    assert.ok(all.length > 150 && all.every(([x, y]) => x >= 0 && x < stars.wide && y >= 0 && y < LAND.tall) && stars.wide > 1280, `${all.length} in ${stars.wide}`);
  }
});

test('one does not look through the woods, and only what shines is half see-through', () => {
  for (const o of KINDS) {
    const all = layers(o);
    const off = shiftOf(o.elders.length);
    for (let y = 0; y < all.tall; y++) assert.ok(!all.rows[y].slice(1150 + off, 1440 + off).includes('.'), `${inWords(o)}: row ${y}`);
    const thin = Object.values(all.palette).some((c) => c.length > 7);
    assert.strictEqual(thin, !!o.night || !!o.dusk || !!o.feast, inWords(o));
    assert.ok(Object.values(all.behind.sky.palette).every((c) => c.length === 7));
  }
});

test('the light of the lighthouse goes along with that, and the light of a lamp with the lamp', () => {
  const all = layers(at({ season: 'summer', night: true }));
  const [home, mountains, sea] = all.behind.far;
  const see = (p) => Object.values(p.palette).some((c) => c.length > 7);
  assert.deepStrictEqual([see(home), see(mountains), see(sea), see(all)], [false, false, true, true]);
  assert.deepStrictEqual([sea.wide, sea.rows[0].length, sea.water.length], [sea.wide, sea.wide, sea.wide]);
  // The way of the moon belongs on the water, and there is water before the lighthouse as well as before the white rock.
  assert.ok(sea.water.filter((y) => y >= SEA && y < SEA + 8).length > sea.wide * 0.8);
});

test('the clouds are those of the picture, and go on in a round that no view is longer than', () => {
  for (const o of KINDS) {
    const { clouds } = behind(o);
    const all = cloudsOver(LAND.wide + shiftOf(o.elders.length), { ...o, trees: 1 + shiftOf(o.elders.length) / 150 });
    assert.deepStrictEqual(clouds ? clouds.at : [], all.map(({ which, x, y }) => [which, x, y]), inWords(o));
    if (!clouds) continue;
    assert.ok(clouds.wide >= LAND.wide && clouds.pictures.length === 3 && clouds.goes > 0 && clouds.goes < 3 && clouds.lags > 0.9 && clouds.lags < 1);
    for (const p of clouds.pictures) assert.deepStrictEqual([p.rows.length, p.rows.every((r) => r.length === p.wide), p.foot[0] < p.wide], [p.tall, true, true]);
  }
});

test('it is not much more to fetch than the one picture', () => {
  const packed = (what) => zlib.gzipSync(JSON.stringify(what)).length;
  for (const o of KINDS) assert.ok(packed(layers(o)) < 1.1 * packed(garden(o)), `${inWords(o)}: ${packed(layers(o))} against ${packed(garden(o))}`);
});

test('no small picture is so wide that two moons are in it', () => {
  const near = Math.min(...MOONS.slice(1).map(([x], i) => x - MOONS[i][0]));
  assert.ok(Math.max(meadow(at({ night: true, moon: 8 })).wide, PART) < near - 100, `they are ${near} from each other`);
});

test('every sky has its layers', () => {
  for (const season of SEASONS) for (const weather of [null, ...WEATHERS]) for (const night of [false, true]) {
    const what = `${season}, ${weather}, ${night ? 'night' : 'day'}`;
    const b = behind(at({ season, weather, night, moon: night ? 8 : null }));
    assert.deepStrictEqual([b.sky.rows.length, b.sky.rows.every((r) => r.length === b.sky.wide && !r.includes('.')), b.far.map((p) => p.rows.length === p.tall)], [b.sky.tall, true, [true, true, true]], what);
  }
});

test('whoever does not ask for layers gets the one picture, whatever others ask for', async () => {
  const w = await setup();
  const sheet = async (more = '') => { const r = await fetch(`${w.base}/v1/buddy/sheet?of=garden${more}`); return { status: r.status, text: await r.text() }; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const before = await sheet();
    const asked = await sheet('&layers=1');
    const after = await sheet();
    assert.deepStrictEqual([before.status, asked.status, after.text === before.text], [200, 200, true]);
    for (const other of ['&layers=0', '&layers=', '&layers=yes']) assert.ok((await sheet(other)).text === before.text, other);
    const [one, all] = [before, asked].map(({ text }) => JSON.parse(text));
    assert.deepStrictEqual([one.behind, one.rows.some((row) => row.includes('.')), Object.values(one.palette).filter((c) => c.length !== 7)], [undefined, false, []]);
    // They show the same, and so they go by the same key: that of the garden.
    const { sheets } = (await w.call('GET', '/v1/garden')).body;
    assert.deepStrictEqual([one.key, all.key, all.behind.far.length], [sheets.garden, sheets.garden, 3]);
    assert.ok((await sheet('&layers=1')).text === asked.text);
  } finally { await w.close(); }
});

test('each picture behind the land has a size and is no larger than a client paints', () => {
  for (const o of [{}, { bow: true }, { night: true, moon: 8 }, { night: true, moon: 8, elders: Array.from({ length: 14 }, (_, i) => i + 1) }]) {
    const { sky, moon, sun, bow, way, clouds, far } = behind(at(o));
    assert.strictEqual(!!bow, !!o.bow);
    for (const p of [sky, moon, sun, bow, way, ...clouds.pictures, ...far].filter(Boolean)) {
      assert.ok(p.wide > 0 && p.wide <= 4096 && p.tall > 0 && p.tall <= 1024 && p.rows.length === p.tall && p.rows.every((r) => r.length === p.wide), `${p.wide} by ${p.tall}, ${p.rows.length} rows`);
    }
  }
});

/** Does [what], and tells of each time that one of these is called on the way: [[object, name, what to say of it], …]. */
async function toldOf(calls, say, what) {
  const were = calls.map(([on, name]) => on[name]);
  calls.forEach(([on, name, words], i) => { on[name] = (...a) => { say(words); return were[i](...a); }; });
  try { return await what(); } finally { calls.forEach(([on, name], i) => { on[name] = were[i]; }); }
}

test('what hangs on a string is drawn once, and its light in the air is half see-through', async () => {
  const drew = [];
  const all = await toldOf([[festive, 'string', 'a string']], (it) => drew.push(it), () => inLayers.layers(at({ season: 'winter', night: true, feast: 'christmas', moon: 4 })));
  assert.deepStrictEqual(drew, ['a string']);
  assert.ok(Object.values(all.palette).filter((c) => c.length === 9).length > 3);
});

test('others have their turn between the land and what is behind it, and it is drawn once for two who ask at once', async () => {
  const w = await setup();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const order = [];
    let over = false;
    const turn = () => { if (order.at(-1) !== 'others') order.push('others'); if (!over) setImmediate(turn); };
    const sheet = async () => { const r = await fetch(`${w.base}/v1/buddy/sheet?of=garden&layers=1`); return [r.status, await r.text()]; };
    const got = await toldOf([[drawn, 'compose', 'the land'], [drawn, 'cloudsOver', 'behind it']], (it) => order.push(it), () => { turn(); return Promise.all([sheet(), sheet()]); });
    over = true;
    const drew = order.join(', ');
    assert.ok(drew.includes('the land, others, behind it'), drew);
    assert.strictEqual(order.filter((it) => it === 'the land').length, 1, drew);
    assert.deepStrictEqual([got[0][0], got[1]], [200, got[0]]);
    assert.strictEqual(JSON.parse(got[0][1]).behind.far.length, 3);
  } finally { await w.close(); }
});

test('there is no hole in the clouds where their round begins anew', () => {
  for (const elders of [2, 5, 8, 14].map(upTo)) for (const weather of ['storm', 'rain', 'snow'].filter((it) => WEATHERS.includes(it))) {
    const { clouds } = behind(at({ season: 'bare', weather, elders }));
    const all = clouds.at.map(([n, x]) => [x - clouds.pictures[n].foot[0], x - clouds.pictures[n].foot[0] + clouds.pictures[n].wide]);
    // How far it is from the right end of each to the next: from the last one it is the first of the next round.
    const holes = all.map(([, end], i) => (i + 1 < all.length ? all[i + 1][0] : all[0][0] + clouds.wide) - end);
    assert.ok(holes.at(-1) <= 16, `${elders.length} ${weather}: ${holes.at(-1)} columns, and ${Math.max(...holes.slice(0, -1))} elsewhere`);
  }
});

test('the boats lie on the sea, and it is said that they go along with that', () => {
  for (const o of [{}, { night: true, elders: upTo(5) }]) {
    const { far } = behind(at(o));
    assert.deepStrictEqual(far.map((p) => p.carries), [undefined, undefined, ['boat-0', 'boat-1']]);
    const off = shiftOf((o.elders || at().elders).length);
    for (const { id, at: [x, y] } of movingIn(o).filter((it) => far[2].carries.includes(it.id))) {
      assert.ok(far[2].water[x + off - far[2].from] > 0 && y > SEA && x + off < far[2].seen[1], `${id} at ${x}, ${y}`);
    }
  }
});

test('in a window that is very wide and low nothing that is far off ends or has a gap either', () => {
  const all = layers(at({ season: 'autumn', elders: upTo(3) }));
  const near = reader(all);
  const under = Int32Array.from({ length: all.wide }, (_, x) => { let y = 0; while (y < LAND.tall && !near(x, y)) y++; return y; });
  // 3840 by 460 pixels are so many columns, at two or three of them each.
  for (const wide of [1280, 1920, 2560]) for (let x = 0; x <= all.wide - wide; x++) {
    for (const p of all.behind.far) {
      const by = goesBy(p, x, wide);
      const [first, end] = [Math.max(x, p.covers[0]), Math.min(x + wide, p.covers[1])];
      if (first < end) assert.ok(p.from + by <= first && p.from + by + p.wide >= end, `${wide} from ${x} on: from ${p.from + by} to ${p.from + by + p.wide}`);
      if (x) assert.ok(Math.abs(by - goesBy(p, x - 1, wide)) <= 1, `${wide}: a jump at ${x}`);
    }
    if (x % 97) continue;
    const far = laid(all, { x, wide, of: ['far'] });
    const [tower] = all.behind.far.slice(-1);
    const lighthouse = tower.from + goesBy(tower, x, wide) + 165;
    let before = null;
    for (let i = 0; i < wide; i++) {
      if (Math.abs(x + i - lighthouse) < 40) { before = null; continue; }
      const ground = under[x + i];
      let top = 0;
      while (top < ground && !far.at(i, top)) top++;
      for (let y = top; y < ground; y++) assert.ok(far.at(i, y), `${wide} from ${x} on, column ${x + i}: a hole in row ${y}`);
      if (before && Math.abs(ground - before.ground) < 4) assert.ok(Math.abs(top - before.top) <= 10, `${wide} from ${x} on, column ${x + i}: from row ${before.top} to ${top}`);
      before = { top, ground };
    }
  }
});

test("what the apps' tests go by is what the server says", () => {
  // After a change that is meant: node server/appd/test/fixtures/garden-sample.js
  assert.ok(fs.readFileSync(FILE, 'utf8') === sample(), `${FILE} says something else`);
});
