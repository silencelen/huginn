'use strict';
/**
 * How the very first egg comes to a server: Huginn brings it, in a cloth it carries in its claws, bows, and is gone again with the
 * empty cloth. The way it flies is the client's. Here are the two sheets for it, of pictures that have been drawn beforehand
 * (art/raven.js), which there are for as long as nobody has seen it come (state.js comes).
 */

const { boardsOf } = require('./outside');
const { framed } = require('./things');

/** Its pictures (art/raven.js): one for each beat of its wings with nothing of its own in its claws, one for each with its lantern, that as it glides, and then as it stands. */
const BEATS = 6;
const BEAT_MS = 105;
const STANDS = 2 * BEATS + 1;

/**
 * Huginn by [night] or day: a sheet as the flag's (things.js), in which it heads left. It stands there, looks before it and blinks
 * (now, a loop), bows (once), and flies (a loop): there its foot is the place its claws are round, which is the knot of the cloth.
 */
function ravenSheet(night) {
  const { size, foot, boards } = boardsOf('raven', { night, weather: null });
  const [UPRIGHT, DOWN, SHUT, LOW] = [0, 1, 2, 3].map((n) => BEATS + n);
  return {
    size, foot, ...framed([...boards.slice(0, BEATS), ...boards.slice(STANDS, STANDS + 4)]),
    clips: {
      now: [[UPRIGHT, 1_600], [DOWN, 700], [UPRIGHT, 500], [SHUT, 140], [UPRIGHT, 900]],
      flies: Array.from({ length: BEATS }, (_, i) => [i, BEAT_MS]),
      bows: [[DOWN, 160], [LOW, 900], [DOWN, 160], [UPRIGHT, 280]],
    },
  };
}

/** The knot of the cloth is so many rows over its foot. */
const KNOT = 45;
const SWAY_MS = 160;

/**
 * The cloth in the same light: what of it is before the egg, with its foot under that (now, a loop), and with nothing in it, as it
 * hangs from the claws and goes to and fro (empty, a loop). The pixel [knot] is where it is held, in both.
 */
function clothSheet(night) {
  const { size, foot, boards } = boardsOf('cloth', { night, weather: null });
  return { size, foot, knot: [foot[0], foot[1] - KNOT], ...framed(boards), clips: { now: [[0, 1_000]], empty: boards.slice(1).map((_, i) => [i + 1, SWAY_MS]) } };
}

module.exports = { ravenSheet, clothSheet };
