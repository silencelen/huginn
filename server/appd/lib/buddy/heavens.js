'use strict';
/**
 * What there is to be seen in the sky over the garden by night, as it is outside: the moon as it is that night, and on the nights that
 * have many of them shooting stars. All of it goes by the date alone, and nobody is asked about it.
 */

const { Board } = require('./land');
const { framed } = require('./things');
const { piece } = require('./drawn');

const DAY = 24 * 3600_000;

// ---- the moon ----------------------------------------------------------------------------------------------------------------

/** So many pictures of it there are from one new moon to the next (art/heaven.js): the first is a new one, and the one half way a full one. */
const MONTH = 16;

const turned = (degrees) => ((degrees % 360) + 360) % 360;
/**
 * How far the moon is past the sun at [nowMs], as they are seen from here, in degrees: 0 is a new moon, 180 a full one. By the largest of
 * the terms in Meeus' tables, which is right to within an hour or two.
 */
function moonAt(nowMs) {
  const T = (nowMs / DAY - 10957.5) / 36525;
  const [past, sun, moon] = [[297.8501921, 445267.1114034], [357.5291092, 35999.0502909], [134.9633964, 477198.8675055]].map(([then, each]) => turned(then + each * T));
  const sin = (degrees) => Math.sin((degrees * Math.PI) / 180);
  return turned(past + 6.289 * sin(moon) - 2.1 * sin(sun) + 1.274 * sin(2 * past - moon) + 0.658 * sin(2 * past) + 0.214 * sin(2 * moon) + 0.11 * sin(past));
}
/** Which of its pictures that is. South of the equator it is seen the other way round: as it is in the north so long before a new one. */
function moonSeen(nowMs, hemisphere = 'north') {
  const n = Math.round((moonAt(nowMs) / 360) * MONTH) % MONTH;
  return hemisphere === 'south' ? (MONTH - n) % MONTH : n;
}
/** How much of it shines in that picture, from 0 to 1. */
const litIn = (n) => (1 - Math.cos((n / MONTH) * 2 * Math.PI)) / 2;
/**
 * All of it is there, however little of it shines: there is light from the earth on the rest, so that one sees how round it is. So large it is,
 * and so much of that light is over whatever sky it is in. The brighter it is round it, the more that takes; a new one is only just to be seen.
 */
const RADIUS = 11;
const MOONLIGHT = '#8b9bd6';
const discOf = (n) => [RADIUS, n ? 0.28 + 0.26 * litIn(n) : 0.12];
/** The same light in a red sky, where it would be a dark ball in that colour, and how much less of it there is. */
const IN_RED = Object.freeze(['#ffe0c8', 0.6]);
/**
 * Picture [n] of it by itself, for any sky: a sheet with its foot in the middle, by night or while the sky is red. The rest of it lies over what
 * is behind it, and the light round it is not in it.
 */
function moonSheet(n, { dusk = false } = {}) {
  const [r, much] = discOf(n);
  const [colour, less] = dusk ? IN_RED : [MOONLIGHT, 1];
  const rest = `${colour}${Math.round(much * less * 255).toString(16).padStart(2, '0')}`;
  const b = new Board(2 * r, 2 * r);
  for (let i = 0; i < b.cells.length; i++) if (Math.hypot((i % b.wide) + 0.5 - r, Math.floor(i / b.wide) + 0.5 - r) < r) b.cells[i] = rest;
  const { wide, foot, cells } = piece('moon', { night: true, n });
  cells.forEach((c, i) => { if (c) b.put(r - foot[0] + (i % wide), r - foot[1] + Math.floor(i / wide), c); });
  return { size: 2 * r, foot: [r, r], ...framed([b]), clips: { now: [[0, 1_000]] } };
}
/** What there is of it in words. */
function moonIn(n) {
  const lit = litIn(n);
  return !n ? 'no moon' : lit < 0.25 ? 'a thin moon' : lit < 0.75 ? 'half a moon' : lit < 1 ? 'an almost full moon' : 'a full moon';
}

// ---- shooting stars ----------------------------------------------------------------------------------------------------------

/**
 * The nights that have many of them, the same ones every year, each by the evening it begins on; and what is to be seen of that in either
 * half of the world: a great many (2), some (1), or no more than on any other night (0).
 */
const SHOWERS = Object.freeze([
  { name: 'Quadrantids', evenings: ['01-03'], north: 2, south: 0 },
  { name: 'Lyrids', evenings: ['04-21', '04-22'], north: 1, south: 1 },
  { name: 'Eta Aquariids', evenings: ['05-04', '05-05', '05-06'], north: 1, south: 2 },
  { name: 'Delta Aquariids', evenings: ['07-29', '07-30', '07-31'], north: 0, south: 1 },
  { name: 'Perseids', evenings: ['08-11', '08-12', '08-13'], north: 2, south: 0 },
  { name: 'Orionids', evenings: ['10-20', '10-21', '10-22'], north: 1, south: 1 },
  { name: 'Leonids', evenings: ['11-16', '11-17'], north: 1, south: 1 },
  { name: 'Geminids', evenings: ['12-12', '12-13', '12-14'], north: 2, south: 1 },
]);
/** One falls after so many milliseconds, at least and at most: when there are some, and when there are a great many. */
const EVERY = Object.freeze({ 1: [9_000, 30_000], 2: [3_000, 11_000] });
/** Those of the night that begins with [evening], 'YYYY-MM-DD', in that half of the world: { name, every }, or null. */
function fallsOn(evening, hemisphere = 'north') {
  const is = SHOWERS.find(({ evenings }) => evenings.includes(evening.slice(5)));
  const much = is ? is[hemisphere === 'south' ? 'south' : 'north'] : 0;
  return much ? { name: is.name, every: EVERY[much].slice() } : null;
}

/** Its picture is so large, and so long is what it draws behind it. */
const STAR = 48;
const TAIL = 40;
/** It goes so many pixels to the left with every step, and half as many down, and a step takes so long. */
const PACE = 4;
const STEP_MS = 36;
/** How far each of them goes, how much of the tail it has, and over how many steps it burns out. */
const FALLS = Object.freeze({ now: [2 * STAR, TAIL, 6], faint: [STAR + 8, TAIL / 2, 4] });

/**
 * A shooting star, as a sheet: one that falls from the right to the left (now, once), and a smaller one (faint, once). Its foot is the head
 * of it, half way.
 */
function fallingSheet() {
  const foot = [4, STAR - 14];
  const boards = [];
  const drawn = new Map();
  /** The picture with so much of the tail, [bright] or already going out. */
  const picture = (tail, bright, small) => {
    const as = `${tail} ${bright} ${small}`;
    if (!drawn.has(as)) {
      const b = new Board(STAR, STAR);
      for (let i = tail - 1; i >= 0; i--) {
        const much = Math.round((1 - i / (small ? TAIL / 2 : TAIL)) ** 1.4 * bright * (small ? 0.7 : 1) * 14) / 14;
        if (much) b.box(foot[0] + i, foot[1] - Math.ceil(i / 2), !small && i < 12 ? 2 : 1, !small && i < 5 ? 2 : 1, `#f0f6ff${Math.round(much * 255).toString(16).padStart(2, '0')}`);
      }
      drawn.set(as, boards.push(b) - 1);
    }
    return drawn.get(as);
  };
  const clip = ([far, tail, dies], small) => {
    const steps = far / PACE;
    return Array.from({ length: steps }, (_, i) => [picture(Math.min(tail, (i + 1) * PACE), Math.min(1, (steps - i) / (dies + 1)), small), STEP_MS, far / 2 - i * PACE, (i * PACE - far / 2) / 2]);
  };
  const clips = { now: clip(FALLS.now, false), faint: clip(FALLS.faint, true) };
  return { size: STAR, foot, ...framed(boards), clips };
}

/** What there is to be seen of all that tonight, in a sentence: with picture [n] of the moon, and what [falls]. */
const tonight = (n, falls) => `Tonight there is ${moonIn(n)}${falls ? `, and there are shooting stars: the ${falls.name}` : ''}.`;

module.exports = { MONTH, MOONLIGHT, moonAt, moonSeen, litIn, discOf, moonSheet, moonIn, SHOWERS, fallsOn, fallingSheet, tonight };
