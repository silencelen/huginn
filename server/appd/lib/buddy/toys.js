'use strict';
/**
 * What it is played with out in the garden: a ball it brings back, and the bushes that come up out of the grass for hide
 * and seek. How it runs after the one and hides behind the others is the client's: none of that is known here before it is
 * over (POST /v1/buddy/play).
 */

const L = require('./land');
const { framed } = require('./things');
const { redLight, moonlight, inAir } = require('./drawn');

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
/**
 * The ones that come up side by side, each with its tufts from its foot: how far, and how large; what of them is lit, and where its
 * berries are. [stars] are small flowers instead of those, [deep] is how much darker its leaves are, and [turns] which of
 * the colours of autumn they turn to.
 */
const KINDS = [
  { tufts: [[-12, -9, 10, 9], [12, -10, 10, 9], [0, -14, 12, 11]], lit: [[-4, -21, 4, 2], [-15, -14, 3, 2], [9, -15, 3, 1]], berries: [[-13, -5], [-3, -8], [8, -6], [14, -11], [2, -17]] },
  // One round one, with flowers all over it.
  { turns: 2, deep: 0.3, tufts: [[0, -13, 17, 13], [-14, -7, 9, 7], [15, -8, 8, 7]], lit: [[-6, -20, 6, 2], [-13, -14, 3, 1]], stars: [[-12, -13], [-5, -18], [4, -20], [12, -14], [-1, -11], [7, -7], [-15, -5], [15, -4], [-7, -5]] },
  // A low one with a head on each side, dark, and without anything on it.
  { deep: 0.5, tufts: [[0, -11, 13, 11], [-12, -13, 9, 9], [11, -14, 10, 10], [18, -6, 5, 5], [-18, -5, 5, 5]], lit: [[-14, -19, 4, 2], [8, -21, 5, 2], [-2, -17, 3, 1], [16, -9, 2, 1], [-20, -8, 2, 1]] },
  // One that goes up in steps, with berries on each.
  { turns: 2, deep: 0.25, tufts: [[0, -6, 20, 6], [0, -12, 16, 8], [1, -19, 9, 8]], lit: [[-3, -25, 3, 1], [-9, -17, 3, 1], [-14, -9, 3, 1]], berries: [[2, -21], [-9, -11], [-1, -13], [8, -10], [-15, -3], [-5, -4], [4, -3], [13, -5]] },
];
/** By night it is in the light of the moon like all that is round it, but for so much of the colour it has by day: somebody has to find it. */
const OWN = 0.12;
/** Snow on it has more of that: it is all that stands out from the snow the bush comes up out of. */
const OWN_SNOW = 0.58;

/**
 * A bush in this season, by [night] or day, or in red light, and in that [weather]: as what stands on the land all the time looks then.
 * @returns { wide, tall, foot, palette, rows, leaves, more }  leaves: the light and the dark colour of those that fly out of it when it is
 *   shaken; more: those that stand beside it, each { palette, rows, leaves }, as large as it is and with their foot on the same pixel
 */
function bush(sky = {}) {
  const [first, ...more] = KINDS.map((kind) => oneBush(kind, sky));
  return { ...first, more: more.map(({ palette, rows, leaves }) => ({ palette, rows, leaves })) };
}

function oneBush({ tufts, lit: bright, berries = [], stars = [], deep = 0, turns = 1 }, { night = false, season = 'summer', dusk = false, weather = null }) {
  const T = L.colours({ season });
  const own = T.leaves ? T.leaves[turns] : T.leaf;
  const leaf = own.map((c) => L.mix(c, own[2], deep));
  const b = new L.Board(BUSH.wide, BUSH.tall);
  const [fx, fy] = BUSH.foot;
  /** One round tuft: nothing of it is under the ground. */
  const tuft = ([x, y, rx, ry], colour) => { for (let j = -ry; j <= ry; j++) { const half = Math.round(rx * Math.sqrt(1 - (j / (ry + 0.5)) ** 2)); if (y + j <= 0) b.box(fx + x - half, fy + y + j, half * 2, 1, colour); } };
  for (const [x, y, rx, ry] of tufts) tuft([x, y, rx + 1, ry + 1], T.line);
  for (const it of tufts) tuft(it, leaf[1]);
  for (const [x, y, rx, ry] of tufts) tuft([x - 2, y - 2, rx - 4, ry - 4], L.mix(leaf[1], leaf[0], 0.45));
  for (const it of bright) tuft(it, leaf[0]);
  const [light, dark] = T.bloom ? [T.bloom[2], T.bloom[1]] : [T.red[0], T.red[2]];
  if (['spring', 'summer'].includes(season)) for (const [x, y] of stars) { b.box(fx + x - 1, fy + y, 3, 1, T.wall[0]); b.box(fx + x, fy + y - 1, 1, 3, T.wall[0]); b.put(fx + x, fy + y, T.gold[1]); }
  for (const [x, y] of berries) { b.box(fx + x, fy + y, 3, 3, dark); b.box(fx + x, fy + y, 2, 2, light); }
  if (T.snow) L.snow(b, T);
  const by = night ? (c) => L.mix(moonlight(c), c, T.snow?.includes(c) ? OWN_SNOW : OWN) : dusk && !weather ? redLight : (c) => c;
  const lit = (c) => inAir(by(c), weather, night);
  return { wide: b.wide, tall: b.tall, foot: BUSH.foot, leaves: [lit(leaf[0]), lit(leaf[2])], ...b.soften().turn(lit).pack() };
}

module.exports = { ballSheet, bush };
