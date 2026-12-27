'use strict';
/**
 * What is in the air in the garden and in the meadow: blossom in spring, leaves in autumn, snow in winter; rain in a
 * storm, or a great deal of snow where that is; and banks of mist in fog. And what falls in the town the garden is in (skies.js): more
 * or less of it, and none of what a season has by itself.
 *
 * It travels as a few small pictures, each of which goes on beside itself in every direction. A client fills its view
 * with one, and moves it along: { wide, tall, palette, rows, by: [columns, rows] a second, sway: [columns, ms] to
 * each side, and how long there and back takes }. A colour of mist has two more letters: how much it covers. The one
 * that has [every] is lightning: one stroke that does not move, its foot on the hills, there for a moment, about that
 * many milliseconds apart, and somewhere else each time.
 */

const { Board } = require('./land');
const { stream } = require('./rng');

/** [many] of what [draw] draws, spread over a picture that has no edges. */
function strewn(name, wide, tall, many, draw, how) {
  const b = new Board(wide, tall);
  const r = stream('weather', name);
  const put = (x, y, colour) => { b.cells[(((y % tall) + tall) % tall) * wide + (((x % wide) + wide) % wide)] = colour; };
  // One to each square of it, somewhere in that: by chance alone they would lie in heaps.
  const across = Math.ceil(Math.sqrt((many * wide) / tall));
  const down = Math.ceil(many / across);
  for (let i = 0; i < many; i++) draw(put, Math.floor(((i % across) + r.next()) * (wide / across)), Math.floor((Math.floor(i / across) + r.next()) * (tall / down)), r);
  return { wide, tall, ...how, ...b.pack() };
}

const dot = (colour, size) => (put, x, y) => { for (let j = 0; j < size; j++) for (let i = 0; i < size; i++) put(x + i, y + j, colour); };
const streak = (colour, long) => (put, x, y) => { for (let j = 0; j < long; j++) put(x - Math.floor(j / 4), y + j, colour); };
const petal = (colours) => (put, x, y, r) => { const c = r.pick(colours); put(x, y, c); if (r.chance(0.5)) put(x + 1, y, c); else put(x, y + 1, c); };
const leaf = (colours) => (put, x, y, r) => { const [c, side] = [r.pick(colours), r.chance(0.5) ? 1 : -1]; put(x, y, c); put(x + side, y, c); put(x + side, y - 1, c); put(x + 2 * side, y - 1, c); };

/** Banks of mist: thin at their edges, and [thick] in the middle. */
function mist(name, wide, tall, many, [thin, thick], how) {
  const b = new Board(wide, tall);
  const r = stream('weather', name);
  const banks = Array.from({ length: many }, (_, i) => [r.int(wide), (i + 0.5) * (tall / many), 26 + r.int(wide / 4), 5 + r.int(4)]);
  for (const [colour, share] of [[thin, 1], [thick, 0.62]]) for (const [cx, cy, rx, ry] of banks) for (let y = Math.ceil(cy - ry * share); y <= cy + ry * share; y++) {
    const half = Math.round(rx * share * Math.sqrt(1 - ((y - cy) / (ry * share)) ** 2));
    for (let x = cx - half; x < cx + half; x++) b.cells[(((y % tall) + tall) % tall) * wide + (((x % wide) + wide) % wide)] = colour;
  }
  return { wide, tall, ...how, ...b.pack() };
}

/** A stroke of lightning, from the clouds to the hills. */
function lightning() {
  const b = new Board(40, 74);
  const bends = [[24, 0], [17, 20], [25, 23], [12, 47], [20, 50], [8, 73]];
  for (let i = 1; i < bends.length; i++) {
    const [[ax, ay], [bx, by]] = [bends[i - 1], bends[i]];
    const n = Math.max(Math.abs(bx - ax), Math.abs(by - ay));
    for (let k = 0; k <= n; k++) b.box(ax + ((bx - ax) * k) / n, ay + ((by - ay) * k) / n, i < 4 ? 3 : 2, 1, k % 3 ? '#fff4bd' : '#ffffff');
  }
  return { wide: b.wide, tall: b.tall, by: [0, 0], every: 7_000, ...b.pack() };
}

const SEASONS = {
  bare: () => [],
  spring: (night) => {
    const pink = night ? ['#b58aa6', '#c9adc2'] : ['#ffb3c1', '#ffd3de', '#ffffff'];
    return [strewn('spring, far', 96, 80, 5, petal(pink), { by: [6, 7], sway: [3, 4_200] }), strewn('spring, near', 120, 104, 5, petal(pink), { by: [10, 12], sway: [6, 5_300] })];
  },
  summer: () => [],
  autumn: (night) => {
    const reds = night ? ['#a0683f', '#8a4238', '#a0823f'] : ['#e07b2a', '#c2452f', '#e8b23a'];
    return [strewn('autumn, far', 104, 88, 4, petal(reds), { by: [6, 11], sway: [5, 3_600] }), strewn('autumn, near', 128, 112, 4, leaf(reds), { by: [9, 17], sway: [9, 4_400] })];
  },
  winter: (night) => {
    const [far, near] = night ? ['#a9bdd6', '#dbe6f3'] : ['#e3eef4', '#ffffff'];
    return [strewn('winter, far', 64, 72, 15, dot(far, 1), { by: [2, 9], sway: [2, 5_000] }), strewn('winter, near', 88, 96, 9, dot(near, 2), { by: [4, 16], sway: [4, 6_100] })];
  },
};
/** What falls in the town, by how hard it does: so much of it, and so fast. */
const HARD = Object.freeze([[0.5, 0.86], [1, 1], [1.7, 1.2]]);
const shares = (many, much) => Math.round(many * HARD[much][0]);
const speeds = ([x, y], much) => [Math.round(x * HARD[much][1]), Math.round(y * HARD[much][1])];
/** Rain without a storm: it falls almost straight down. */
function rain(night, much) {
  const [far, near] = night ? ['#53698c', '#7f95b5'] : ['#c3d3e0', '#e4eef6'];
  return [strewn(`drizzle, far ${much}`, 56, 72, shares(9, much), streak(far, 3), { by: speeds([-14, 120], much) }), strewn(`drizzle, near ${much}`, 88, 96, shares(7, much), streak(near, 5), { by: speeds([-22, 170], much) })];
}
const WEATHERS = {
  storm: (night, season) => {
    if (season === 'winter') {
      const [far, near] = night ? ['#a9bdd6', '#dbe6f3'] : ['#ffffff', '#ffffff'];
      return [strewn('blizzard, far', 64, 72, 34, dot(far, 1), { by: [56, 32] }), strewn('blizzard, near', 88, 96, 22, dot(near, 2), { by: [88, 46] })];
    }
    const [far, near] = night ? ['#4f6484', '#7f95b5'] : ['#a9bccf', '#d3e0ec'];
    return [strewn('rain, far', 48, 64, 14, streak(far, 3), { by: [-42, 170] }), strewn('rain, near', 72, 88, 10, streak(near, 6), { by: [-60, 240] }), lightning()];
  },
  fog: (night) => {
    const white = night ? '#9fadc6' : '#f3f5f1';
    return [mist('mist, far', 220, 96, 5, [`${white}2e`, `${white}52`], { by: [4, 0] }), mist('mist, near', 280, 120, 5, [`${white}33`, `${white}5c`], { by: [-7, 0], sway: [6, 9_000] })];
  },
  rain: (night, season, much) => rain(night, much),
  shower: (night, season, much) => rain(night, much),
  snow: (night, season, much) => {
    const [far, near] = night ? ['#a9bdd6', '#dbe6f3'] : ['#f3f8fb', '#ffffff'];
    return [strewn(`flakes, far ${much}`, 64, 72, shares(26, much), dot(far, 1), { by: speeds([4, 13], much), sway: [3, 4_200] }), strewn(`flakes, near ${much}`, 88, 96, shares(16, much), dot(near, 2), { by: speeds([7, 22], much), sway: [5, 5_100] })];
  },
  // Nothing falls out of it.
  grey: () => [],
  mist: (night) => {
    const white = night ? '#9fadc6' : '#f3f5f1';
    return [mist('haze, far', 220, 96, 4, [`${white}1c`, `${white}30`], { by: [3, 0] }), mist('haze, near', 280, 120, 3, [`${white}1f`, `${white}36`], { by: [-5, 0], sway: [6, 9_000] })];
  },
};

/**
 * What is in it, the furthest away first. [much]: how hard it rains or snows in the town, 0 to 2. [flakes]: whether a winter without any
 * other weather has some snow in the air by itself.
 */
function air({ night = false, season = 'summer', weather = null, much = 1, flakes = true } = {}) {
  if (!weather) return season === 'winter' && !flakes ? [] : SEASONS[season](!!night);
  return WEATHERS[weather](!!night, season, much);
}

module.exports = { air };
