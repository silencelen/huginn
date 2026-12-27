'use strict';
// How the garden looks in the weather of the town: the pictures themselves, pixel by pixel. What the weather is, and what the buddy does
// because of it, is in buddy-skies.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const G = require('../lib/buddy/garden');
const SK = require('../lib/buddy/skies');
const { rainbow } = require('../lib/buddy/festive');
const { REAL } = require('../lib/buddy/sky');

const HOUSES = { library: 2, 'art-museum': 2, 'music-hall': 2, 'travel-museum': 2 };
const at = (g, x, y) => g.palette[g.rows[y][x]];
const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
const light = (c) => rgb(c).reduce((a, b) => a + b);
/** Every place whose colour is another one in these two gardens. */
function changed(a, b) {
  const all = [];
  for (let y = 0; y < a.rows.length; y++) if (a.rows[y] !== b.rows[y] || a.palette !== b.palette) for (let x = 0; x < a.wide; x++) if (at(a, x, y) !== at(b, x, y)) all.push([x, y]);
  return all;
}
const within = (all) => { const [xs, ys] = [0, 1].map((i) => all.map((p) => p[i])); return [Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)]; };
const land = (o) => G.garden({ season: 'summer', houses: HOUSES, elders: [1], ...o });

test('a rainbow stands in the sky and in nothing else, red outside and violet inside', () => {
  const [none, bow] = [land({}), land({ bow: true })];
  const all = changed(none, bow);
  assert.ok(all.length > 2_000, `${all.length}`);
  // It is before no house: nothing of their walls changes.
  const walls = none.places.filter((p) => p.of === 'house' || p.of === 'silo');
  for (const { x, y, wide, tall } of walls) assert.deepStrictEqual(all.filter(([i, j]) => i > x + wide * 0.35 && i < x + wide * 0.65 && j > y + tall * 0.4 && j < y + tall), []);
  assert.ok(walls.some(({ x, wide }) => all.some(([i]) => i > x && i < x + wide)), 'and it is behind some of them');
  // Up through the top of each arc: every colour of it, one after the other.
  const tops = all.filter(([x, y]) => !all.some(([i, j]) => Math.abs(i - x) < 90 && j < y));
  assert.ok(tops.length >= 1);
  const [x, y] = tops[tops.length >> 1];
  const { colour } = rainbow(0, 0, 100);
  const bands = [...new Set(Array.from({ length: 16 }, (_, i) => colour(100, -113 + i)).filter(Boolean))];
  assert.strictEqual(bands.length, 6);
  const hues = Array.from({ length: 12 }, (_, i) => rgb(at(bow, x, y + i)).map((v, k) => v - rgb(at(none, x, y + i))[k]));
  const [first, last] = [hues[1], hues[11]];
  assert.ok(first[0] - first[2] > 30 && last[2] - last[1] > 30 && first[0] > last[0], `${hues.map(String).join('  ')}`);
});

test('it is there when the sun comes out after the rain or while it rains, by day, and else not', () => {
  const now = Date.UTC(2027, 4, 20, 12);
  const says = (more) => ({ falls: null, much: 0, thunder: false, fog: false, clouds: 1, wind: 0, lies: false, sun: true, ices: false, rained: null, ...more });
  const seen = (is, was = null, o = {}) => { const kept = [...(was ? [[now - 3_600_000, was]] : []), [now, is]].reduce((k, [t, w]) => SK.heard(k, { of: 'x', now: t, is: w }), null); return !!SK.seenIn(SK.known(kept, 'x', now), { now, ...o }).bow; };
  const rains = says({ falls: 'rain', much: 1, clouds: 3, sun: false, rained: 0 });
  assert.deepStrictEqual([
    seen(says({ rained: 15 }), rains), seen(says({ falls: 'rain', clouds: 2, rained: 0 })),
    seen(says({ rained: 15, sun: false, clouds: 3 }), rains), seen(rains), seen(says({})), seen(says({ rained: 15 }), rains, { dark: true }), seen(says({ rained: 15 }), rains, { trouble: true }), seen(says({ rained: 15, lies: true }), rains),
  ], [true, true, false, false, false, false, false, false]);
});

test('after the rain there is water in the grass, in six places, by day and by night', () => {
  for (const o of [{}, { weather: 'rain', much: 2 }, { night: true }, { season: 'bare' }]) {
    const [dry, wet] = [land(o), land({ ...o, pools: true })];
    const all = changed(dry, wet);
    const what = JSON.stringify(o);
    for (const [[x, y]] of G.POOLS) {
      const own = all.filter(([i, j]) => Math.abs(i - x) <= 24 && Math.abs(j - y) <= 12);
      assert.ok(own.length > 60, `${what}: ${own.length} at ${x}, ${y}`);
      const blue = (g) => own.reduce((sum, [i, j]) => { const [r, , b] = rgb(at(g, i, j)); return sum + b - r; }, 0) / own.length;
      assert.ok(blue(wet) > blue(dry) + 12, `${what}: it is as blue as the sky, ${blue(wet)} and ${blue(dry)}`);
    }
    assert.ok(all.every(([i, j]) => G.POOLS.some(([[x, y]]) => Math.abs(i - x) <= 24 && Math.abs(j - y) <= 12)), `${what}: and nowhere else`);
  }
});

test('the pond has ice where it is cold, and water where it is not, whatever the season', () => {
  for (const season of ['winter', 'bare']) for (const night of [false, true]) {
    const [water, ice] = [land({ season, night, ices: false }), land({ season, night, ices: true })];
    const all = changed(water, ice);
    const [left, right, top, foot] = within(all);
    assert.ok(all.length > 200 && left > G.POND[0] - 60 && right < G.POND[0] + 60 && top > G.POND[1] - 36 && foot < G.POND[1] + 30, `${season}: ${[all.length, left, right, top, foot]}`);
    const mean = (g) => all.reduce((sum, [x, y]) => sum + light(at(g, x, y)), 0) / all.length;
    assert.ok(mean(ice) > mean(water) + 40, `${season}, ${night ? 'night' : 'day'}: ice is lighter, ${mean(ice)} and ${mean(water)}`);
  }
});

test('where snow lies the land is white, and without it a winter has brown grass and no leaves', () => {
  const [white, bare, summer] = ['winter', 'bare', 'summer'].map((season) => land({ season }));
  /** What the grass is like in front, and the crown of the oak. */
  const mean = (g, [x0, x1, y0, y1]) => { const sum = [0, 0, 0]; let n = 0; for (let y = y0; y < y1; y++) for (let x = x0; x < x1; x++) { rgb(at(g, x, y)).forEach((v, k) => { sum[k] += v; }); n++; } return sum.map((v) => v / n); };
  const [grass, crown] = [[200, 700, 236, 250], [180, 236, 120, 140]];
  const [w, b, s] = [white, bare, summer].map((g) => mean(g, grass));
  assert.ok(Math.min(...w) > 200, `white: ${w}`);
  assert.ok(b[0] >= b[1] - 14 && b[0] > s[0] + 20 && Math.max(...b) < 200, `brown: ${b}`);
  assert.ok(s[1] > s[0] + 25, `green: ${s}`);
  const [wc, bc, sc] = [white, bare, summer].map((g) => mean(g, crown));
  assert.ok(sc[1] > sc[0] + 25 && bc[1] <= bc[0] + 10 && wc[2] >= wc[0], `white, brown and green: ${[wc, bc, sc].map(String).join('  ')}`);
});

test('under clouds the sky is grey and has no sun, and a shower leaves both as they are', () => {
  const [clear, ...all] = [null, ...REAL].map((weather) => land({ weather }));
  const [sun] = G.SUNS;
  /** How much brighter it is where the sun is than beside that. */
  const shines = (g) => light(at(g, sun, 112)) - light(at(g, sun - 46, 112));
  const blue = (g) => { const [r, , b] = rgb(at(g, sun - 46, 60)); return b - r; };
  REAL.forEach((weather, i) => {
    const g = all[i];
    if (weather === 'shower') assert.ok(shines(g) > 50 && blue(g) > 40, `${weather}: ${shines(g)}, ${blue(g)}`);
    else assert.ok(shines(g) < 30 && blue(g) < blue(clear) - 30, `${weather}: ${shines(g)}, ${blue(g)} and ${blue(clear)}`);
  });
  assert.ok(shines(clear) > 100);
});

test('its snowman grows, stands and melts in each of its three places, before what is behind it', () => {
  const none = land({ season: 'winter' });
  for (const [spot, [, [x, y]]] of G.SNOWMEN.entries()) {
    const sizes = [1, 2, 3, 4, 5, 6].map((n) => {
      const g = land({ season: 'winter', snowman: { spot, n } });
      const all = changed(none, g);
      const [left, right, top, foot] = within(all);
      const what = `place ${spot}, picture ${n}`;
      assert.ok(left > x - 26 && right < x + 26 && foot <= y + 3 && foot >= y - 6, `${what}: ${[left, right, top, foot]} at ${x}, ${y}`);
      const place = g.places.find((p) => p.build === 'snowman');
      assert.ok(place && Math.abs(place.x + place.wide / 2 - x) < 14, what);
      return y - top;
    });
    assert.ok(sizes[0] < sizes[1] && sizes[1] < sizes[2] && sizes[2] <= sizes[3] && sizes[4] < sizes[3] && sizes[5] < sizes[4], `${sizes}`);
  }
});
