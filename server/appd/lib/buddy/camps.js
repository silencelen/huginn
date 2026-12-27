'use strict';
/**
 * Inside the tent, the cabin and the hut it stays in when it is away from home: one room each, in parts side by side as those of
 * the houses are (rooms.js). The walls and all that stands before them have been drawn beforehand (art/inside.js). Here what the
 * buddy has found out there is put on the shelf, the land is seen through what is open, and by night the lamps are lit. What it has
 * with it out there just now is not in its room.
 *
 * Whoever sleeps in the bed there has a sheet of its own, with the cover over them.
 */

const { Scene } = require('./drawn');
const S = require('./sprite');
const { peekSheet } = require('./frames');
const { seenAs } = require('./rooms');
const { FINDS } = require('./outing');
const { beyond, moonOver, seesMoon } = require('./garden');
const { WIDE, TALL, FLOOR, CAMP, FIND, SHELTERS, TAKEN } = require('./walls');

/** The file all three are in. */
const LOOK = 'away';
const { cut } = CAMP;
/** The column of the land that is at the left edge of the middle part of each, and the row of that part one sees the horizon in. */
const SEES = Object.freeze({ tent: [beyond(55), 164], cabin: [beyond(661), 142], hut: [beyond(1130), 160] });
const FAR = 196;
const MIDDLE = CAMP.parts.length >> 1;
/** A colour that is seen on the walls of each. */
const INKS = Object.freeze({ tent: '#4a3540', cabin: '#fbe3a0', hut: '#2b3f5c' });
/** The last row that has to be seen, and where the buddy stands in each part. */
const LOWEST = FLOOR + 44;
const STAND = [WIDE / 2, FLOOR + 27];

/** The lamps of the part [n] and of those beside it, in the columns and rows of that part. */
const lampsBy = (s, shelter, n) => CAMP.parts.flatMap((part, i) => (Math.abs(i - n) > 1 ? [] : (s.of(`${shelter} ${part}`).is.lamps || []).map(([x, y, ...more]) => [x + (i - n) * WIDE, y + cut, ...more])));

/** Which of the things in such a part it has with it while it [does] something out there, or null. */
const takenFrom = ({ shelter, part, does = null }) => { const [of, where, toy] = TAKEN[does] || []; return of === shelter && where === part ? toy : null; };
/** The first column of the land one sees in such a part. */
const seesFrom = (shelter, part) => SEES[shelter][0] + (part - MIDDLE) * WIDE;
/** Whether its picture depends on the moon. */
const hasMoon = ({ shelter, part }) => seesMoon(seesFrom(shelter, part), WIDE);
/** What the picture of such a part depends on, but for the sky. */
const campFrom = (p) => [p.shelter, p.part, SHELTERS[p.shelter].finds.map(([of], n) => (of === p.part && p.finds[n]) || null), takenFrom(p)];

/**
 * One part of such a room under this sky: { season, night, weather, dusk, moon }.
 * @param p  { shelter, part, finds, does }   which of them; the number of the part; what it has found there, the first first; and what
 *           it does out there just now, or null
 * @returns the picture and what a client needs to show it, as of a part of a house's room (rooms.js), with
 *   places  { of: 'find', n, find, title, x, y, wide, tall } for each thing on the shelf, the [n]th it has found; { of: 'toy', toy, … } for
 *           what there is to play with, while it is there; and { of: 'bed', at, … }, where the foot of the sheet goes of whoever sleeps in that
 *   fire    where one burns: the foot of its sheet
 */
function camp({ shelter, part, finds, does = null }, { season = 'summer', night = false, weather = null, dusk = false, moon = null } = {}) {
  const is = SHELTERS[shelter];
  const s = new Scene(WIDE, TALL - cut, { season, night, weather, dusk, top: cut, look: LOOK });
  const from = seesFrom(shelter, part);
  const eyes = SEES[shelter][1];
  s.spread('land', (x) => from + x, FAR - eyes);
  if (night && moon !== null) moonOver(s, moon, -from, eyes - FAR);
  const name = `${shelter} ${CAMP.parts[part]}`;
  s.stamp(name, 0, 0);
  const taken = takenFrom({ shelter, part, does });
  if (taken) s.stamp(`${name} without ${taken}`, 0, 0);
  const places = [];
  finds.slice(0, is.finds.length).forEach((find, n) => {
    const [of, x, y] = is.finds[n];
    if (of !== part) return;
    s.stamp(`find ${find}`, x, y, { inside: true });
    places.push({ of: 'find', find, title: FINDS[find], n, x: x - FIND[0] / 2, y: y - FIND[1] + 2, wide: FIND[0], tall: FIND[1] });
  });
  if (is.toy.part === part && is.toy.id !== taken) { const [x, y, wide, tall] = is.toy.box; places.push({ of: 'toy', toy: is.toy.id, x, y, wide, tall }); }
  if (is.bed[0] === part) { const [x, y, wide, tall] = is.lies; places.push({ of: 'bed', x, y, wide, tall, at: is.bed.slice(1) }); }
  if (night) s.lamplight(lampsBy(s, shelter, part));
  const fire = is.fire && is.fire[0] === part ? is.fire.slice(1) : null;
  return seenAs(s, { cut, crown: CAMP.crown, seen: CAMP.seen, lowest: LOWEST, stand: STAND, bare: s.of(name).is.bare, ink: INKS[shelter], night, places, more: { ...(fire && { fire: [fire[0], fire[1] - cut] }) } });
}

/** So large is the sheet of whoever is in bed, and there in it is their chin. */
const BED = 100;
const CHIN = [36, 46];
/** The row of its chin in a buddy's own picture (frames.js). */
const BRIM = 30;

/**
 * The buddy in its bed there, asleep (now, a loop) and as it is petted: a sheet like the flag's (things.js), with its foot where
 * the bed says.
 * @param look  { parts, shimmer }      o  { stage, night }, and what it wears: { outfit, dressed, festive, shell }
 */
function bedSheet(look, shelter, { night = false, ...o } = {}) {
  const { palette: own, frames: all, clips: { now, petted } } = peekSheet(look, { ...o, pose: 'asleep', mood: 'sleeping' }, { petted: true });
  // It does not walk in its bed.
  const used = [...new Set([...now, ...petted].map(([i]) => i))];
  const [frames, clip] = [used.map((i) => all[i]), (steps) => steps.map(([i, ...more]) => [used.indexOf(i), ...more])];
  const [part, x, y] = SHELTERS[shelter].bed;
  const [left, top] = [x - CHIN[0], y - CHIN[1]];
  const reel = new Scene(BED, BED * frames.length);
  frames.forEach((rows, i) => {
    // As much of the room as it takes: the light there is on it as well.
    const s = new Scene(BED, BED, { night, left, top, look: LOOK });
    rows.forEach((row, py) => [...row].forEach((c, px) => { if (c !== '.') s.dot(x - S.SIZE / 2 + px, y - BRIM + py, own[c]); }));
    s.stamp(`${shelter} cover`, x, y);
    if (night) s.lamplight(lampsBy(s, shelter, part));
    reel.cells.set(s.cells, i * BED * BED);
  });
  const { palette, rows } = reel.pack();
  return { size: BED, foot: CHIN, palette, frames: frames.map((_, i) => rows.slice(i * BED, (i + 1) * BED)), clips: { now: clip(now), petted: clip(petted) } };
}

/** The room of [shelter] as those of the houses are told of (hub.js): it is entered in the middle, or where whoever is [asleep] there lies. */
const campOf = (shelter, { asleep = false } = {}) => ({ wide: WIDE, parts: CAMP.parts.length, newest: (asleep ? SHELTERS[shelter].bed[0] : MIDDLE) * WIDE + WIDE / 2, end: CAMP.parts.length * WIDE });

module.exports = { camp, campOf, campFrom, hasMoon, bedSheet, SHELTERS };
