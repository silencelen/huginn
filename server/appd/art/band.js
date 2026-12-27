'use strict';
/**
 * What the family has with it when it does something together at home: the drum and the horn two of the old ones play while the
 * buddy plays its guitar, and three rockets it lights. Each is as many boards as it has pictures.
 *
 * The horn has its foot where the mouth is of whoever blows it, and is for one that looks to the left.
 */
const { R, mix, mod, tone, frames } = require('./kit');

/** A drum on the grass, and the two sticks over it: one after the other comes down. */
const drum = () => frames(4, 32, 28, [16, 25], (a, t, i) => {
  const [x, y] = [16, 25];
  a.cast(x + 2, y, 12, 3);
  // Its body, with a zigzag of cord between two hoops.
  a.fill(x - 10, y - 10, x + 10, y, (px, py) => Math.abs(px + 0.5 - x) <= 9.6 && py + 0.5 <= y + 1.1 - 2 * ((px + 0.5 - x) / 9.6) ** 2, (px) => tone(R.red, 3.6 - Math.abs((px + 3 - x) / 9.6) * 2.4));
  for (let px = -9; px <= 9; px++) { const u = mod(px + 9, 6); a.set(x + px, y - 7 + (u < 3 ? u * 2 : (6 - u) * 2), tone(R.cream, 3.2 - Math.abs(px) / 8)); }
  for (const [dy, s] of [[-9, 0], [-1, -0.6]]) for (let px = -10; px <= 10; px++) {
    const sag = -2 * (px / 10) ** 2;
    for (const k of [0, 1]) a.set(x + px, y + dy + sag + 1 + k, tone(R.gold, 3.6 + s - Math.abs((px + 4) / 10) * 1.8 - k));
  }
  // Its skin.
  a.disc(x + 0.5, y - 10, 10, 2.8, (px, py) => tone(R.cream, 3.6 - (px - x) / 14 - (py - y + 10) * 0.2));
  a.fill(x - 11, y - 14, x + 11, y - 6, (px, py) => { const d = ((px - x) / 10.4) ** 2 + ((py + 10.5 - y) / 3.2) ** 2; return d <= 1 && d > 0.74 && py > y - 10; }, (px) => tone(R.gold, 3.4 - Math.abs((px + 4 - x) / 10) * 1.6));
  // The sticks.
  for (const [side, down] of [[-1, i === 0], [1, i === 2]]) {
    const [tx, ty] = [x + side * 4, y - (down ? 11 : 16)];
    a.way([[x + side * 13, y - (down ? 16 : 19)], [tx, ty]], 1.4, tone(R.wood, 3.6));
    a.disc(tx + 0.5, ty + 0.5, 1.5, 1.5, tone(R.cream, 4));
  }
});

/** A horn that somebody to its right blows, its bell up to the left: that is wider while there is a tone in it. */
const horn = () => frames(4, 40, 40, [33, 22], (a, t, i) => {
  const [x, y] = [33, 22];
  const big = i === 1 || i === 2 ? 1 : 0;
  a.way([[x, y], [x - 6, y + 3], [x - 12, y + 3], [x - 17, y - 2], [x - 20, y - 8]], (u) => 2.2 + u * 4.6, (px, py) => tone(R.gold, 3.2 + (y - py) * 0.12 - (px - x + 12) * 0.05));
  a.way([[x, y - 0.5], [x - 6, y + 2], [x - 12, y + 2], [x - 16, y - 2.5]], 1, tone(R.gold, 4.8));
  // Its bell.
  a.fill(x - 34, y - 24, x - 8, y, (px, py) => {
    const [u, v] = [px + 0.5 - (x - 21), py + 0.5 - (y - 11)];
    return ((u * 0.94 + v * 0.34) / (9 + big)) ** 2 + ((v * 0.94 - u * 0.34) / (3.6 + big * 0.4)) ** 2 <= 1;
  }, (px, py) => {
    const [u, v] = [px + 0.5 - (x - 21), py + 0.5 - (y - 11)];
    const [p, q] = [u * 0.94 + v * 0.34, v * 0.94 - u * 0.34];
    return (p / (6.6 + big)) ** 2 + (q / 2.2) ** 2 <= 1 ? tone(R.gold, 1.2 - q * 0.3) : tone(R.gold, 4.2 - q * 0.35 - p * 0.05);
  });
  for (const k of [0, 1, 2]) a.rect(x - 9 - k * 3, y - 1 - (big && k === i - 1 ? 0 : 1), 2, 3, tone(R.gold, 4.4));
  a.rect(x, y - 1, 2, 3, tone(R.iron, 4));
});

/** The rockets, from the left to the right: each has its colour, and stands so far from the middle. */
const ROCKETS = [[-10, '#ff8468'], [0, '#ff8fc8'], [10, '#ffd35a']];
/** So much of the colour of the day they keep by night: whoever lights them stands there with a lantern. */
const NEAR_A_LIGHT = 0.45;
const NIGHT = '#141c40';
/** They stand there, one after the other burns at its foot and is gone: of each three pictures, and then there is none. */
const rockets = () => frames(3 * ROCKETS.length + 1, 32, 30, [16, 26], (a, t, i) => {
  const [x, y] = [16, 26];
  const [gone, burns] = [Math.floor(i / 3), i % 3];
  const by = (c) => [c, mix(c, NIGHT, NEAR_A_LIGHT)];
  ROCKETS.forEach(([dx, colour], n) => {
    if (n < gone) return;
    const at = x + dx;
    // Its stick in the grass, its body with a white band, two fins and a cone on it.
    a.cast(at + 1, y, 3, 1);
    a.rect(at, y - 9, 1, 10, ...by(R.wood[4]));
    for (let k = 0; k < 9; k++) for (let q = -2; q <= 2; q++) a.set(at + q, y - 18 + k, ...by(mix(k === 3 || k === 4 ? '#fffdf4' : colour, '#3a2048', [0, 0, 0.06, 0.16, 0.34][q + 2])));
    for (const [q, k] of [[-3, 8], [3, 8], [-3, 7], [3, 7]]) a.set(at + q, y - 18 + k, ...by(mix(colour, '#3a2048', 0.4)));
    for (let k = 0; k < 4; k++) for (let q = -Math.min(2, k); q <= Math.min(2, k); q++) a.set(at + q, y - 22 + k, ...by(mix('#fff4ba', '#c78a39', q > 0 ? 0.5 : 0.08)));
    if (n > gone || !burns) return;
    // Its fuse: sparks that are not the same twice.
    const sparks = burns === 1 ? [[0, 0], [-1, 1], [2, 2], [-2, 3]] : [[0, 0], [1, 1], [-2, 1], [1, 3], [-1, 4]];
    sparks.forEach(([q, k], m) => a.set(at + q, y - 8 + k, ...(m < 2 ? ['#fff4bd', '#fff4bd'] : ['#f2a33a', '#ffb84d'])));
  });
});

/** All of it, by its name. */
const band = () => ({ drum: drum(), horn: horn(), rockets: rockets() });

module.exports = { band };
