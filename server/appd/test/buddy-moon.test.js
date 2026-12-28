'use strict';
// That one sees all of the moon, whatever of it shines: a round one, with a faint rest. In the garden, and by itself over any sky.

const { test } = require('node:test');
const assert = require('node:assert');
const HV = require('../lib/buddy/heavens');
const { garden, MOONS } = require('../lib/buddy/garden');

const upTo = (n) => Array.from({ length: n }, (_, i) => i);
const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
const light = (c) => rgb(c).reduce((a, b) => a + b);
/** Nothing of it that shines is darker than this, and nothing of the sky is as light. */
const SHINES = 500;
const R = 11;
const SHOWN = upTo(HV.MONTH).slice(1);
/** All the places of something so large that are in it, told from its left upper corner. */
const disc = upTo(2 * R).flatMap((y) => upTo(2 * R).map((x) => [x, y])).filter(([x, y]) => Math.hypot(x + 0.5 - R, y + 0.5 - R) < R);

test('what of it has no sun is told from the sky beside it, so that it is round on every night', () => {
  for (const n of SHOWN) {
    const g = garden({ season: 'winter', night: true, moon: n });
    const at = (x, y) => light(g.palette[g.rows[y][x]]);
    for (const [mx, my] of MOONS) {
      const lights = disc.map(([x, y]) => at(mx - R + x, my - R + y));
      const rest = disc.filter((_, i) => lights[i] <= SHINES);
      assert.strictEqual(rest.length === 0, n === HV.MONTH / 2, `${n}: only a full one has none`);
      if (!rest.length) continue;
      const mean = (all) => all.reduce((a, b) => a + b, 0) / all.length;
      // Beside it in the same row is where the sky begins on that side.
      const beside = rest.map(([x, y]) => { const half = Math.ceil(Math.sqrt(R * R - (y + 0.5 - R) ** 2)) + 1; return at(mx + (x < R ? -half : half), my - R + y); });
      const [is, sky] = [mean(rest.map(([x, y]) => at(mx - R + x, my - R + y))), mean(beside)];
      assert.ok(is > sky + 45, `${n}, at ${mx}: the rest of it is ${Math.round(is)}, and the sky beside that ${Math.round(sky)}`);
    }
  }
});

test('by itself it is a round picture that lies over any sky: what shines, and a faint rest', () => {
  const see = (c) => (c.length > 7 ? parseInt(c.slice(7), 16) / 255 : 1);
  for (const dusk of [false, true]) for (const n of upTo(HV.MONTH)) {
    const { size, foot, palette, frames: [rows], clips } = HV.moonSheet(n, { dusk });
    const what = `${n}${dusk ? ' in a red sky' : ''}`;
    assert.deepStrictEqual([size, foot, rows.length, clips.now], [2 * R, [R, R], size, [[0, 1_000]]], what);
    assert.deepStrictEqual(rows.flatMap((row, y) => [...row].flatMap((c, x) => (c === '.' ? [] : [[x, y]]))), disc, `${what}: it is round`);
    const all = disc.map(([x, y]) => palette[rows[y][x]]);
    const rest = all.filter((c) => see(c) < 1);
    assert.ok(all.filter((c) => see(c) === 1).every((c) => light(c) > SHINES), what);
    // Of a new one there is less to be seen, and it does not shine.
    assert.strictEqual(new Set(rest).size, n === HV.MONTH / 2 ? 0 : 1, what);
    if (rest.length) assert.ok(n ? see(rest[0]) > 0.15 && see(rest[0]) < 0.6 : rest.length === all.length && see(rest[0]) < 0.15 && see(rest[0]) > 0.05, `${what}: ${rest[0]}`);
    // The red sky is lighter than the night: what is over it must not be a dark ball.
    if (rest.length && dusk) assert.ok(light(rest[0]) > 600, `${what}: ${rest[0]}`);
  }
  // What shines of it is what does in the garden.
  const [x, y] = MOONS[0];
  for (const n of SHOWN) {
    const [g, { palette, frames: [rows] }] = [garden({ season: 'winter', night: true, moon: n }), HV.moonSheet(n)];
    for (const [i, j] of disc) { const c = palette[rows[j][i]]; if (see(c) === 1) assert.strictEqual(g.palette[g.rows[y - R + j][x - R + i]], c, `${n}: ${i}, ${j}`); }
  }
});
