'use strict';
// What drifts down over the garden and the meadow: that nobody sees how a client fills its view with the same few pictures of it, that
// snow is snow and no field of squares, and that the apps can paint all of it.

const { test } = require('node:test');
const assert = require('node:assert');
const { air } = require('../lib/buddy/weather');

/** Windows as wide as that, in pixels of the land, and as high as all of it. */
const [WINDOWS, TALL] = [[600, 850, 1280], 300];
/** The apps paint so many of them, and none that is larger (AirMoves.kt); and they unpack every place of all of them before anything falls. */
const [LAYERS, LARGEST, PLACES] = [4, 512, 130_000];
const SKIES = [
  ...['winter', 'spring', 'autumn'].map((season) => ({ season })), { season: 'winter', weather: 'storm' }, ...[0, 1, 2].map((much) => ({ season: 'winter', weather: 'snow', much })),
  { season: 'summer', weather: 'storm' }, ...[0, 1, 2].map((much) => ({ season: 'summer', weather: 'rain', much })),
].flatMap((sky) => [sky, { ...sky, night: true }]);
const words = (sky) => Object.values(sky).join(' ');
/** All that falls there. Lightning does not, and is no part of a pattern. */
const falling = (sky) => air(sky).filter((a) => !a.every);

/** All that is one piece in one of the pictures, over its edges as well: the places of each, the first of them first. */
function pieces({ wide, tall, rows }) {
  const seen = new Set();
  const all = [];
  for (let y = 0; y < tall; y++) for (let x = 0; x < wide; x++) {
    if (rows[y][x] === '.' || seen.has(y * wide + x)) continue;
    const [one, todo] = [[], [[x, y]]];
    seen.add(y * wide + x);
    while (todo.length) {
      const [px, py] = todo.pop();
      one.push([px, py]);
      for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1], [1, 1], [-1, 1], [1, -1], [-1, -1]]) {
        const [qx, qy] = [(px + dx + wide) % wide, (py + dy + tall) % tall];
        if (rows[qy][qx] !== '.' && !seen.has(qy * wide + qx)) { seen.add(qy * wide + qx); todo.push([qx, qy]); }
      }
    }
    all.push(one);
  }
  return all;
}

test('in a window, narrow or wide, nobody sees that it goes on beside itself: nowhere else is most of it there once more', () => {
  for (const WIDE of WINDOWS) for (const sky of SKIES) {
    // Where each of them is in the window, when it begins.
    const there = falling(sky).flatMap((a) => pieces(a).flatMap(([[x, y]]) => {
      const all = [];
      for (let py = y; py < TALL; py += a.tall) for (let px = x; px < WIDE; px += a.wide) all.push([px, py]);
      return all;
    }));
    /** How many of them have another so far to the right of them, and so far down or up. */
    const again = new Uint16Array(WIDE * 2 * TALL);
    for (const [ax, ay] of there) for (const [bx, by] of there) if (bx >= ax) again[(by - ay + TALL) * WIDE + bx - ax]++;
    let [most, where] = [0, null];
    again.forEach((many, i) => {
      const [dx, dy] = [i % WIDE, Math.floor(i / WIDE) - TALL];
      // Of the part of the window that is in it twice then, unless that is only a corner of it.
      const share = (1 - dx / WIDE) * (1 - Math.abs(dy) / TALL);
      if (share < 0.25 || Math.hypot(dx, dy) < 24) return;
      if (many / (there.length * share) > most) [most, where] = [many / (there.length * share), [dx, dy]];
    });
    assert.ok(there.length > 100 && most < 0.5, `${words(sky)}, ${WIDE} wide: ${Math.round(most * 100)} of a hundred are there again ${where} further on`);
  }
});

test('flakes of snow are of many sizes, and the near ones are round and soft: no square of one colour', () => {
  for (const sky of SKIES.filter((o) => o.season === 'winter')) {
    const layers = air(sky);
    const large = layers.map((a) => Math.max(...pieces(a).map((one) => one.length)));
    assert.ok(new Set(layers.flatMap((a) => pieces(a).map((one) => one.length))).size >= 5, `${words(sky)}: ${large}`);
    assert.ok(large.at(-1) >= 9 && large.every((n, i) => !i || n > large[i - 1]) && layers.every((a, i) => !i || a.by[1] > layers[i - 1].by[1]), `${words(sky)}: the nearer, the larger and the faster: ${large}`);
    const near = layers.at(-1);
    for (const one of pieces(near)) assert.ok(new Set(one.map(([x, y]) => near.rows[y][x])).size > 1, `${words(sky)}: ${one.length} places of one colour at ${one[0]}`);
  }
});

test('the apps can paint all of it', () => {
  for (const sky of SKIES) {
    const all = air(sky);
    assert.ok(all.length >= 2 && all.length <= LAYERS && all.every((a) => a.wide <= LARGEST && a.tall <= LARGEST), words(sky));
    const places = all.reduce((n, a) => n + a.wide * a.tall, 0);
    assert.ok(places <= PLACES, `${words(sky)}: ${places} places to unpack`);
    assert.deepStrictEqual(air(sky), all, `${words(sky)}: the same each time`);
  }
});
