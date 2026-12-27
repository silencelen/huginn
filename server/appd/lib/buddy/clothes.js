'use strict';
/**
 * Its clothes on the line at the end of the garden (garden.js LINE): each as it hangs there, from pictures that have been drawn
 * beforehand with the line itself (art/line.js). The one that it wears does not hang there, and its pegs are still on the rope:
 * these are in the picture of the garden.
 */

const { boardsOf } = require('./outside');
const { framed } = require('./things');

/**
 * To and fro: which of its pictures, and for how long. The one in the middle hangs straight down, and those beside it are the
 * further to a side the nearer they are to the end. In a storm it goes all the way, and faster.
 */
const [STILL, UNIT] = [2, { calm: 110, storm: 65 }];
const SWINGS = {
  calm: [[STILL, 5], [STILL + 1, 10], [STILL, 5], [STILL - 1, 10]],
  storm: [[STILL, 2], [STILL + 1, 2], [STILL + 2, 4], [STILL + 1, 2], [STILL, 2], [STILL - 1, 2], [STILL - 2, 4], [STILL - 1, 2]],
};
/** Each is so much later than the one before it: the wind goes along the line. */
const LATER = 2;
/** The same round, begun [n] units later in it. */
function begun(steps, n) {
  const all = steps.flatMap(([frame, long]) => Array(long).fill(frame));
  return all.map((_, i) => all[(i + n) % all.length]).reduce((out, frame) => { if (out.length && out.at(-1)[0] === frame) out.at(-1)[1]++; else out.push([frame, 1]); return out; }, []);
}

/** One of its clothes, the [n]th on the line, in the light of the hour: a sheet as the flag's (things.js), with its foot on the rope. */
function hangingSheet(id, n, { night, weather, dusk }) {
  const { size, foot, boards } = boardsOf(`hanging ${id}`, { night, weather, dusk });
  const how = weather === 'storm' ? 'storm' : 'calm';
  return { size, foot, ...framed(boards), clips: { now: begun(SWINGS[how], n * LATER).map(([frame, long]) => [frame, long * UNIT[how]]) } };
}

module.exports = { hangingSheet };
