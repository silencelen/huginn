'use strict';
// What it is played with: a ball that turns as it rolls, and a bush in every season that any buddy fits behind.

const { test } = require('node:test');
const assert = require('node:assert');
const T = require('../lib/buddy/toys');
const { SEASONS, WEATHERS } = require('../lib/buddy/land');
const FR = require('../lib/buddy/frames');
const G = require('../lib/buddy/genome');
const { moonlight, inAir, piece } = require('../lib/buddy/drawn');
const { garden } = require('../lib/buddy/garden');
const { moonlit } = require('../art/kit');

/** The head of whoever hides is so far over the foot of the bush, and so many rows over that the ground begins: the apps put it there (GardenPlay.kt). */
const DOWN = 16;
const GROUND = 5;
const drawn = (rows) => rows.flatMap((row, y) => [...row].flatMap((c, x) => (c === '.' ? [] : [[x, y]])));

test('the ball lies there, and turns on its way, by day and by night', () => {
  const [day, night] = [false, true].map(T.ballSheet);
  for (const s of [day, night]) {
    assert.ok(s.frames.every((f) => f.length === s.size && f.every((row) => row.length === s.size && [...row].every((c) => c === '.' || s.palette[c]))));
    assert.deepStrictEqual([new Set(s.frames.map((f) => f.join())).size, s.clips.rolls.map(([n]) => n)], [4, [0, 1, 2, 3]]);
    // It is round, and lies on its foot: nothing of it is under the grass.
    assert.ok(s.frames.every((f) => drawn(f).length === drawn(s.frames[0]).length && f[s.foot[1]][s.foot[0]] !== '.' && s.foot[1] === s.size - 1));
  }
  assert.notDeepStrictEqual(day.palette, night.palette);
});

/** Each of those that come up side by side, as the client puts it together. */
const each = (sky) => { const { more, ...first } = T.bush(sky); return [first, ...more.map((it) => ({ ...first, ...it }))]; };

test('those that come up side by side are four, and no two of them are the same', () => {
  for (const season of SEASONS) {
    const all = each({ season });
    assert.deepStrictEqual([all.length, new Set(all.map((b) => b.rows.join('/'))).size], [4, 4], season);
    // Each turns to a colour of its own once the leaves turn.
    if (season === 'autumn') assert.strictEqual(new Set(all.map((b) => b.leaves[0])).size, 4);
  }
});

test('there is a bush for every season and hour, and its foot is on the grass', () => {
  const all = SEASONS.flatMap((season) => [{ season }, { season, night: true }, { season, dusk: true }]).flatMap((sky) => each(sky).map((b) => [sky, b]));
  for (const [sky, b] of all) {
    const is = JSON.stringify(sky);
    assert.deepStrictEqual([b.rows.length, new Set(b.rows.map((r) => r.length))], [b.tall, new Set([b.wide])], is);
    assert.ok(b.rows.every((row) => [...row].every((c) => c === '.' || b.palette[c])) && /[^.]/.test(b.rows[b.foot[1]]) && b.foot[1] === b.tall - 1, is);
    assert.ok(b.leaves.length === 2 && b.leaves.every((c) => /^#[0-9a-f]{6}$/.test(c)) && b.leaves[0] !== b.leaves[1], is);
  }
  const of = (season, night = false) => T.bush({ season, night });
  assert.strictEqual(new Set(SEASONS.map((s) => JSON.stringify(of(s)))).size, SEASONS.length);
  assert.notDeepStrictEqual(of('summer'), of('summer', true));
  const snow = (b) => Object.values(b.palette).includes('#ffffff');
  assert.deepStrictEqual(SEASONS.map((s) => snow(of(s))), SEASONS.map((s) => s === 'winter'));
});

test('any buddy fits behind a bush: whoever is down there cannot be seen, and whoever looks over it can', () => {
  for (const b of each()) fits(b);
});

function fits(b) {
  const covers = (x, y) => { const row = b.rows[y + b.foot[1]]; return !!row && row[x + b.foot[0]] !== undefined && row[x + b.foot[0]] !== '.'; };
  /** Whether anything can be seen of one whose head is [high] over the foot of the bush. What is under the ground behind it is not there. */
  const seen = (rows, high) => {
    const all = drawn(rows);
    const top = Math.min(...all.map(([, y]) => y));
    return all.map(([x, y]) => [x - 16, y - top - high]).some(([x, y]) => y <= -GROUND && !covers(x, y));
  };
  for (let i = 0; i < 60; i++) {
    const genome = G.genomeFromSeed(i.toString(16).padStart(2, '0').repeat(32));
    for (const [stage, outfit] of [['hatchling', null], ['grown', 'hat'], ['elder', null], ['grown', 'helmet']]) {
      const { frames, clips } = FR.buddySheet(genome, { stage, pose: 'idle', mood: 'content', outfit });
      const first = frames[clips.now[0][0]];
      assert.deepStrictEqual([seen(first, DOWN), seen(first, b.tall + 9)], [false, true], `${i} ${stage} ${outfit}`);
    }
  }
}

test('by night a bush is in the same light as the land it comes up out of, and shows only a little of its colours, but for the snow on it', () => {
  const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
  const apart = (a, b) => Math.hypot(...rgb(a).map((v, i) => v - rgb(b)[i]));
  for (const season of SEASONS) for (const n of each().keys()) {
    const [day, night] = [false, true].map((is) => each({ season, night: is })[n]);
    const pairs = [...day.leaves.map((c, i) => [c, night.leaves[i]]), ...drawn(day.rows).map(([x, y]) => [day.palette[day.rows[y][x]], night.palette[night.rows[y][x]]])];
    for (const [by, is] of pairs) {
      // What the pictures of the land were given for such a colour, when they were drawn.
      const there = moonlit(by);
      const snow = season === 'winter' && ['#ffffff', '#e3eef4'].includes(by);
      assert.ok(apart(is, there) < (snow ? 0.6 : 0.14) * apart(by, there) + 1, `${season}: ${by} is ${is} by night, and ${there} on the land`);
    }
  }
});

test('what is painted by the daemon has the moonlight of what was drawn beforehand', () => {
  for (let r = 0; r < 256; r += 17) for (let g = 0; g < 256; g += 17) for (let b = 0; b < 256; b += 17) {
    const c = `#${[r, g, b].map((v) => v.toString(16).padStart(2, '0')).join('')}`;
    assert.strictEqual(moonlight(c), moonlit(c), c);
  }
});

test('a bush is in the same air as what stands on the land all the time', () => {
  for (const season of SEASONS) for (const weather of WEATHERS) for (const night of [false, true]) {
    for (const n of each().keys()) {
      const [is, clear] = [weather, null].map((over) => each({ season, night, weather: over })[n]);
      assert.deepStrictEqual(Object.values(is.palette), [...new Set(Object.values(clear.palette).map((c) => inAir(c, weather, night)))], `${season} ${weather}: bush ${n}`);
      assert.notDeepStrictEqual(is.palette, clear.palette);
    }
    // A house has some light on it that is only there while it is clear.
    const [there, before] = [weather, null].map((over) => piece('library 0', { season, night, weather: over }).cells);
    const as = before.filter((c, i) => c && inAir(c, weather, night) === there[i]).length;
    assert.ok(as > 0.8 * before.filter((c) => c).length, `${season} ${weather}: the library, ${as}`);
  }
});

test('whoever looks for a bush by night can tell it from the grass, in every weather', () => {
  const light = (c) => [1, 3, 5].reduce((sum, i, n) => { const v = parseInt(c.slice(i, i + 2), 16) / 255; return sum + [0.2126, 0.7152, 0.0722][n] * (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4); }, 0.05);
  const contrast = (a, b) => { const [p, q] = [light(a), light(b)]; return Math.max(p, q) / Math.min(p, q); };
  for (const season of SEASONS) for (const weather of [null, ...WEATHERS]) {
    const { ground } = garden({ season, night: true, weather });
    for (const [n, { rows, palette }] of each({ season, night: true, weather }).entries()) {
      const on = (x, y) => palette[rows[y]?.[x]];
      // All that has grass beside it.
      const edge = drawn(rows).flatMap(([x, y]) => [[1, 0], [-1, 0], [0, 1], [0, -1]].filter(([dx, dy]) => !on(x + dx, y + dy)).map(() => contrast(on(x, y), ground)));
      const mean = edge.reduce((sum, n) => sum + n, 0) / edge.length;
      assert.ok(mean >= (season === 'winter' ? 2.4 : 1.17), `${season} ${weather || 'clear'}, bush ${n}: ${mean.toFixed(2)}`);
    }
  }
});
