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

/**
 * How large they are, three or four of them for one sky: [wide, tall] each. So far each goes before it comes again, and in a wide window none of
 * them does so near the place where another one does, however often either is there. A client unpacks every place in all of them before anything
 * falls: there are less than 130,000 in a sky, lightning and all.
 */
const SIZES = Object.freeze({ 3: [[173, 163], [313, 131], [277, 199]], 4: [[163, 79], [229, 113], [283, 137], [257, 199]] });
/**
 * Several of them, the furthest away first, of all that comes down: { one, draw, by, sway } each, with [one] of what it draws to so many places.
 * About as many fall in each, so that nobody sees one of them come again among the others. What is drawn is not in rows either, but keeps some way
 * from what is there already.
 */
function drifting(name, layers) {
  return layers.map(({ one, draw, ...how }, n) => {
    const [wide, tall] = SIZES[layers.length][n];
    // There is next to nothing in it: what there is in each row, by its column.
    const lines = Array.from({ length: tall }, () => new Map());
    const r = stream('weather', `${name} ${n}`);
    const [mod, all] = [(a, m) => ((a % m) + m) % m, []];
    const put = (x, y, colour) => { lines[mod(y, tall)].set(mod(x, wide), colour); };
    /** How far it is from one column or row to another, over the edges as well: there are [m] of them. */
    const far = (a, b, m) => { const d = Math.abs(a - b); return Math.min(d, m - d); };
    /** How far a place is from the nearest that is taken, squared. */
    const alone = (p) => { let least = Infinity; for (const q of all) least = Math.min(least, far(p[0], q[0], wide) ** 2 + far(p[1], q[1], tall) ** 2); return least; };
    for (let i = Math.round((wide * tall) / one); i > 0; i--) {
      let [at, most] = [null, -1];
      for (let k = 0; k < TRIES; k++) { const p = [r.int(wide), r.int(tall)]; const is = alone(p); if (is > most) [at, most] = [p, is]; }
      all.push(at);
      draw(put, ...at, r);
    }
    const letters = new Map();
    const letterOf = (colour) => { if (!letters.has(colour)) letters.set(colour, String.fromCharCode(97 + letters.size)); return letters.get(colour); };
    const rows = lines.map((line) => {
      let row = '';
      for (const [x, colour] of [...line].sort(([a], [b]) => a - b)) row += '.'.repeat(x - row.length) + letterOf(colour);
      return row.padEnd(wide, '.');
    });
    return { wide, tall, ...how, palette: Object.fromEntries([...letters].map(([colour, letter]) => [letter, colour])), rows };
  });
}
/** Each has the best of so many places: with one of them they would lie in heaps, and with many stand as in rows. */
const TRIES = 3;

const streak = (colour, long) => (put, x, y) => { for (let j = 0; j < long; j++) put(x - Math.floor(j / 4), y + j, colour); };
const petal = (colours) => (put, x, y, r) => { const c = r.pick(colours); put(x, y, c); if (r.chance(0.5)) put(x + 1, y, c); else put(x, y + 1, c); };
const leaf = (colours) => (put, x, y, r) => { const [c, side] = [r.pick(colours), r.chance(0.5) ? 1 : -1]; put(x, y, c); put(x + side, y, c); put(x + side, y - 1, c); put(x + 2 * side, y - 1, c); };

/** One of these [shapes], [picture, how often] each: O in it is the colour [light], and o the colour [edge]. */
const shaped = (light, edge, shapes) => (put, x, y, r) => r.weighted(shapes).forEach((row, j) => [...row].forEach((c, i) => { if (c !== '.') put(x + i, y + j, c === 'O' ? light : edge); }));
/** Flakes are soft and round, in five sizes. None is of a kind that one would know again further on. */
const [SPECK, BIT, TUFT, PUFF, BALL] = [['o'], ['Oo', 'oo'], ['OOo', 'OOo'], ['oOo', 'OOO', 'oOo'], ['.OO.', 'OOOo', 'OOOo', '.oo.']];
/**
 * Snow: the nearer it is, the larger and the faster.
 * @param much  how much of it there is, beside what is in the air all winter
 * @param by, sway  how those go that are neither far nor near: the others by their share of that
 */
function snowing(name, night, much, by, sway = null) {
  const [light, edge, far, dust] = night ? ['#e6eefa', '#a3b5d8', '#93a7d0', '#768cbc'] : ['#ffffff', '#e2edf5', '#f0f6fa', '#e3eef4'];
  const layer = (one, share, draw) => ({ one: one / much, draw, by: by.map((n) => Math.round(n * share)), ...(sway && { sway: [Math.max(1, Math.round(sway[0] * share)), Math.round(sway[1] * (0.7 + 0.3 * share))] }) });
  return drifting(name, [
    layer(800, 0.5, shaped(dust, dust, [[SPECK, 1]])),
    layer(1_000, 0.7, shaped(far, dust, [[SPECK, 2], [BIT, 3]])),
    layer(1_500, 1, shaped(light, edge, [[BIT, 2], [TUFT, 2], [PUFF, 1]])),
    layer(3_000, 1.4, shaped(light, edge, [[PUFF, 1], [BALL, 1]])),
  ]);
}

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
    const [deep, pale] = pink;
    return drifting('spring', [
      { one: 2_800, draw: petal(pink), by: [6, 7], sway: [3, 4_200] },
      { one: 2_900, draw: petal(pink), by: [8, 10], sway: [5, 4_800] },
      { one: 3_000, draw: shaped(pale, deep, [[['OO.', '.Oo'], 1], [['.OO', 'oO.'], 1], [['O.', 'Oo'], 1]]), by: [11, 13], sway: [7, 5_500] },
    ]);
  },
  summer: () => [],
  autumn: (night) => {
    const reds = night ? ['#a0683f', '#8a4238', '#a0823f'] : ['#e07b2a', '#c2452f', '#e8b23a'];
    return drifting('autumn', [
      { one: 3_600, draw: petal(reds), by: [6, 11], sway: [5, 3_600] },
      { one: 4_200, draw: leaf(reds), by: [8, 14], sway: [7, 4_000] },
      { one: 5_000, draw: leaf(reds), by: [10, 18], sway: [10, 4_500] },
    ]);
  },
  winter: (night) => {
    return snowing('winter', night, 1, [4, 14], [4, 6_100]);
  },
};
/** What falls in the town, by how hard it does: so much of it, and so fast. */
const HARD = Object.freeze([[0.5, 0.86], [1, 1], [1.7, 1.2]]);
const speeds = ([x, y], much) => [Math.round(x * HARD[much][1]), Math.round(y * HARD[much][1])];
/** Rain without a storm: it falls almost straight down. */
function rain(night, much) {
  const [far, near] = night ? ['#53698c', '#7f95b5'] : ['#c3d3e0', '#e4eef6'];
  const layer = (one, long, colour, by) => ({ one: one / HARD[much][0], draw: streak(colour, long), by: speeds(by, much) });
  return drifting(`drizzle ${much}`, [layer(770, 3, far, [-14, 120]), layer(1_050, 4, far, [-18, 145]), layer(1_200, 5, near, [-22, 170])]);
}
const WEATHERS = {
  storm: (night, season) => {
    if (season === 'winter') return snowing('blizzard', night, 2.6, [72, 40]);
    const [far, near] = night ? ['#4f6484', '#7f95b5'] : ['#a9bccf', '#d3e0ec'];
    return [...drifting('rain', [
      { one: 390, draw: streak(far, 3), by: [-42, 170] },
      { one: 540, draw: streak(far, 6), by: [-51, 205] },
      { one: 640, draw: streak(near, 7), by: [-60, 240] },
    ]), lightning()];
  },
  fog: (night) => {
    const white = night ? '#9fadc6' : '#f3f5f1';
    return [mist('mist, far', 220, 96, 5, [`${white}2e`, `${white}52`], { by: [4, 0] }), mist('mist, near', 280, 120, 5, [`${white}33`, `${white}5c`], { by: [-7, 0], sway: [6, 9_000] })];
  },
  rain: (night, season, much) => rain(night, much),
  shower: (night, season, much) => rain(night, much),
  snow: (night, season, much) => snowing(`flakes ${much}`, night, 1.75 * HARD[much][0], speeds([6, 18], much), [4, 5_100]),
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
