'use strict';
/**
 * What it is played with out in the garden: a ball it brings back, and the bushes that come up out of the grass for hide
 * and seek. How it runs after the one and hides behind the others is the client's: none of that is known here before it is
 * over (POST /v1/buddy/play).
 */

const L = require('./land');
const { framed } = require('./things');
const { redLight } = require('./drawn');

/** The ball, and the pixel of its picture it lies on. */
const BALL = 9;
const BALL_FOOT = [4, 8];
/** The light band on it, by how far it has turned. */
const TURNS = [[[-2, -1], [-1, -1], [0, -1], [1, -1]], [[-1, -2], [-1, -1], [-1, 0], [-1, 1]], [[-2, 1], [-1, 1], [0, 1], [1, 1]], [[1, -2], [1, -1], [1, 0], [1, 1]]];
const TURN_MS = 90;

/** The ball by [night] or day: a sheet as the flag's (things.js), in which it lies there (now, a loop) and turns on its way (rolls, a loop). */
function ballSheet(night) {
  const T = L.colours({ night });
  const boards = TURNS.map((band) => {
    const b = new L.Board(BALL, BALL);
    const disc = (r, colour) => { for (let j = -4; j <= 4; j++) { const t = r - j * j; if (t >= 0) { const half = Math.round(Math.sqrt(t)); b.box(4 - half, 4 + j, half * 2 + 1, 1, colour); } } };
    disc(20, T.line);
    disc(11.5, T.red[1]);
    for (const [i, j] of band) b.put(4 + i, 4 + j, T.wall[0]);
    b.box(3, 1, 2, 1, T.red[0]);
    return b;
  });
  return { size: BALL, foot: BALL_FOOT, ...framed(boards), clips: { now: [[0, 1_000]], rolls: TURNS.map((_, i) => [i, TURN_MS]) } };
}

/** A bush, large enough for any buddy to be behind, and the pixel its foot is on. */
const BUSH = { wide: 48, tall: 29, foot: [24, 28] };
/** Its tufts, from its foot: how far, and how large. */
const TUFTS = [[-12, -9, 10, 9], [12, -10, 10, 9], [0, -14, 12, 11]];
const LIT = [[-4, -21, 4, 2], [-15, -14, 3, 2], [9, -15, 3, 1]];
const BERRIES = [[-13, -5], [-3, -8], [8, -6], [14, -11], [2, -17]];

/**
 * A bush in this season, by [night] or day, or in red light.
 * @returns { wide, tall, foot, palette, rows, leaves }  leaves: the light and the dark colour of those that fly out of it when it is shaken
 */
function bush({ night = false, season = 'summer', dusk = false } = {}) {
  const T = L.colours({ night, season });
  const leaf = T.leaves ? T.leaves[1] : T.leaf;
  const b = new L.Board(BUSH.wide, BUSH.tall);
  const [fx, fy] = BUSH.foot;
  /** One round tuft: nothing of it is under the ground. */
  const tuft = ([x, y, rx, ry], colour) => { for (let j = -ry; j <= ry; j++) { const half = Math.round(rx * Math.sqrt(1 - (j / (ry + 0.5)) ** 2)); if (y + j <= 0) b.box(fx + x - half, fy + y + j, half * 2, 1, colour); } };
  for (const [x, y, rx, ry] of TUFTS) tuft([x, y, rx + 1, ry + 1], T.line);
  for (const it of TUFTS) tuft(it, leaf[1]);
  for (const [x, y, rx, ry] of TUFTS) tuft([x - 2, y - 2, rx - 4, ry - 4], L.mix(leaf[1], leaf[0], 0.45));
  for (const it of LIT) tuft(it, leaf[0]);
  const [light, dark] = T.bloom ? [T.bloom[2], T.bloom[1]] : [T.red[0], T.red[2]];
  for (const [x, y] of BERRIES) { b.box(fx + x, fy + y, 3, 3, dark); b.box(fx + x, fy + y, 2, 2, light); }
  if (T.snow) L.snow(b, T);
  const lit = dusk ? redLight : (c) => c;
  return { wide: b.wide, tall: b.tall, foot: BUSH.foot, leaves: [lit(leaf[0]), lit(leaf[2])], ...b.soften().turn(lit).pack() };
}

module.exports = { ballSheet, bush };
