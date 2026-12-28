'use strict';
/**
 * The moon as it is after each sixteenth of its month, and the way it lays on the water under it. Where it is in the sky, and which of
 * these it is tonight, the garden says (lib/buddy/garden.js). What of it has no sun is painted there too, in a faint light over whatever sky it
 * is in (lib/buddy/heavens.js discOf): here there is nothing of that, and nothing at all in the first picture.
 */
const { frames, tone, at } = require('./kit');

/** So many pictures there are from one new moon to the next: the first is a new one, and the one half way a full one. */
const MONTH = 16;
/** So far it goes to each side. */
const R = 11;
/** Light on dust, from the edge of its seas to where the sun is right above it. */
const PALE = ['#7f88a8', '#b1b6c6', '#d6d8da', '#efece0', '#fdf7df', '#ffffff'];
/** Where its seas are, and how large, as parts of its own size. */
const SEAS = [[-0.32, -0.36, 0.3], [0.3, -0.24, 0.24], [0.06, 0.08, 0.2], [-0.42, 0.18, 0.18], [0.34, 0.34, 0.16], [-0.08, 0.52, 0.14]];

/** It as one sees it in the northern half of the world: the light comes in from the right, and goes to the left. */
const moons = () => frames(MONTH, 2 * R + 4, 2 * R + 4, [R + 2, R + 2], (a, t, i) => {
  const c = R + 2;
  const from = (x, y) => [(x + 0.5 - c) / R, (y + 0.5 - c) / R];
  const isLit = (x, y) => {
    const [u, v] = from(x, y);
    const edge = Math.cos((i / MONTH) * 2 * Math.PI) * Math.sqrt(Math.max(0, 1 - v * v));
    return i > 0 && Math.hypot(u, v) <= 1 && (i < MONTH / 2 ? u > edge : u < -edge);
  };
  a.layer = 1;
  a.fill(c - R - 1, c - R - 1, c + R + 1, c + R + 1, isLit, ...Array(2).fill((x, y) => {
    const [u, v] = from(x, y);
    const sea = SEAS.reduce((most, [sx, sy, r]) => Math.max(most, 1 - Math.hypot(u - sx, v - sy) / r), 0);
    return tone(PALE, 4.3 - Math.min(1, sea * 2.4) * 1.5 - Math.hypot(u, v) ** 4 * 0.7);
  }));
}, false);

/** How much of the water shines under a thin one, half of one and a full one: so many of its small waves. */
const SHINES = [0.9, 0.78, 0.66];
/** It goes on for so many rows, and is wider with every one of them: that is what is wet of the land under it, and more. */
const LONG = 28;
const ways = () => frames(SHINES.length, 2 * (LONG + 10), LONG, [LONG + 10, 0], (a, t, i) => {
  a.layer = 2;
  for (let y = 0; y < LONG; y++) for (let x = LONG + 10 - 10 - y; x < LONG + 10 + 10 + y; x++) if (at(Math.floor((x + 1) / 3), y + 181, 6) > SHINES[i]) a.set(x, y, '#9db4e0', '#9db4e0');
}, false);

module.exports = { MONTH, moons, ways };
