'use strict';
/**
 * The apple tree that was planted on the day the buddy's family and its person met: a picture for each of its first ten years, and
 * after that it stays as large. It blooms in spring from its third year on, and in its tenth there are apples on it.
 */
const { R, frames, board, tone, at, leaves } = require('./kit');

/** How high it is, how far its crown goes and how thick it is after each of those years. */
const HIGH = [13, 25, 33, 41, 48, 54, 60, 66, 71, 76, 80];
const WIDE = [0, 9, 12.5, 16, 19.5, 22.5, 25.5, 28, 30.5, 32.5, 34];
const THICK = [1.3, 1.8, 2.6, 3.4, 4.2, 5, 5.8, 6.6, 7.3, 8, 8.6];
const YEARS = HIGH.length - 1;
/** For so many years a stake holds it. */
const STAKED = 3;
const BLOOMS = 3;
const [X, Y] = [50, 99];
const SOIL = ['#4a2f2c', '#6b4436', '#8a5d45', '#a87a59'];

/** Places in the crown for so [many] of something, each with leaves all round it and none too near another one. */
function spread(a, [cx, cy, r], many, apart, s) {
  const out = [];
  for (let k = 0; k < 900 && out.length < many; k++) {
    const [x, y] = [Math.round(cx + (at(k, 1, s) - 0.5) * r * 2.1), Math.round(cy + (at(k, 2, s) - 0.55) * r * 1.6)];
    if ([[0, 0], [2, 2], [-2, -1], [2, -2], [-2, 2]].every(([dx, dy]) => a.has(x + dx, y + dy)) && out.every(([ox, oy]) => Math.hypot(ox - x, oy - y) >= apart)) out.push([x, y]);
  }
  return out;
}
function fruit(a, x, y) { a.disc(x + 0.5, y + 0.5, 2.1, 2.1, (px, py) => (px < x && py < y + 1 ? '#f0877a' : px > x + 1 || py > y + 1 ? '#a5302f' : '#dc4a3f')); a.set(x, y - 2, '#5b4030'); }

/** It after so many [years], in the leaves of that [season] (seasons.js inSeason). With a [bare] ramp there are twigs: lighter ones where no snow is behind them, but the woods. */
const apple = (years, season) => board(100, 104, [X, Y], (a) => {
  const [high, r, w] = [HIGH[years], WIDE[years], THICK[years]];
  a.cast(X + 2, Y, 5 + r * 0.74, 2 + Math.min(2, years * 0.4));
  if (years < 2) a.disc(X, Y - 0.5, 7, 2.4, (px, py) => tone(SOIL, 2 - (py - Y) * 0.6 + (at(px, py, 2) - 0.5)));
  if (years < STAKED) { a.way([[X + 5, Y], [X + 5, Y - Math.min(high, 26)]], 1.2, tone(R.wood, 3.4)); a.way([[X, Y - high * 0.42], [X + 5, Y - high * 0.42]], 1, tone(R.cream, 3)); }
  const bark = (lit) => (px) => tone(R.bark, lit - ((px - X) / Math.max(1, w)) * 1.3);
  a.way([[X, Y + 1], [X - (years ? 0.6 : 0), Y - high * 0.4], [X, Y - high + r]], (t) => w * (1.18 - t * 0.4), bark(3));
  // Where it goes into the ground, and its first two boughs.
  if (years > 4) for (const d of [-1, 1]) a.way([[X + d * w * 0.3, Y - 5], [X + d * w * 0.85, Y + 0.6]], w * 0.42, bark(2.6 - d * 0.4));
  if (years >= STAKED) for (const d of [-1, 1]) a.way([[X, Y - high * 0.24], [X + d * r * 0.46, Y - high * 0.46]], w * 0.52, tone(R.bark, 2.7 - d * 0.5));
  const leafless = R.leaf.bare;
  if (!years) {
    if (leafless) { a.way([[X, Y - 7], [X - 3, Y - 10]], 1, tone(R.bark, 3)); a.way([[X, Y - 9], [X + 3, Y - 12]], 1, tone(R.bark, 3)); return; }
    for (const [dx, dy] of [[-2, -7], [2, -9], [-1, -12], [1, -13]]) { a.set(X + dx, Y + dy, tone(R.leaf, 4)); a.set(X + dx + (dx < 0 ? -1 : 1), Y + dy, tone(R.leaf, 3)); }
    return;
  }
  const c = Y - high + r;
  const balls = years === 1 ? [[X, c, 8, 8], [X - 3, c + 3, 6, 5], [X + 3, c + 2, 6, 6]] : [[X, c - r * 0.34, r * 0.74, r * 0.6], [X - r * 0.54, c + r * 0.08, r * 0.6, r * 0.54], [X + r * 0.56, c + r * 0.04, r * 0.6, r * 0.56], [X, c + r * 0.3, r * 0.78, r * 0.46]];
  leaves(a, balls, R.leaf, { s: 4 + years, t: !leafless ? 3 : season === 'winter' ? 2.6 : 4, w: 3, h: 3 });
  if (leafless) return;
  if (season === 'spring' && years >= BLOOMS) for (const [x, y] of spread(a, [X, c, r], 3 + (years - BLOOMS) * 5, 4, 11)) { a.rect(x, y, 2, 2, '#ffe3ea'); a.set(x, y, '#ffffff'); a.set(x + 1, y + 1, '#f2a9bd'); }
  if (years < YEARS || season === 'spring') return;
  const ripe = season === 'autumn';
  for (const [x, y] of spread(a, [X, c, r], ripe ? 17 : 13, 8, 5)) fruit(a, x, y);
  // Some of them have come down.
  if (ripe) for (const [dx, dy] of [[-17, 1], [13, 2], [21, 0]]) fruit(a, X + dx, Y + dy);
});

module.exports = { YEARS, apple };
