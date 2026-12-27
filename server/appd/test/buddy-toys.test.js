'use strict';
// What it is played with: a ball that turns as it rolls, and a bush in every season that any buddy fits behind.

const { test } = require('node:test');
const assert = require('node:assert');
const T = require('../lib/buddy/toys');
const { SEASONS } = require('../lib/buddy/land');
const FR = require('../lib/buddy/frames');
const G = require('../lib/buddy/genome');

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

test('there is a bush for every season and hour, and its foot is on the grass', () => {
  const all = SEASONS.flatMap((season) => [{ season }, { season, night: true }, { season, dusk: true }]).map((sky) => [sky, T.bush(sky)]);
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
  const b = T.bush();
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
});
