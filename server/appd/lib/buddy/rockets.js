'use strict';
/**
 * A small firework at home: when something large is done the buddy lights three rockets on the grass, once it is dark and its person
 * looks into the garden. Large is a project that is over, and a day on which far more got done than on others (days.js). What a rocket
 * opens into a client paints, where and when it is said here.
 *
 * What it was for is kept (state.js rockets): { day: the last day it was for, long: the last one that was long, lit: the evening on which it
 * lit them, why: 'project' or 'day', many: how many projects of that day they were for, asked: up to when projects that are over have been
 * heard of, heard: when the last of those were over, all in ms: with a clock that is behind they are asked for once more }.
 */

const { boardsOf } = require('./outside');
const { framed } = require('./things');
const { apart } = require('./outing');
const D = require('./days');
const { WORK } = require('./world');

/** On that day, or on one of so many after it: later it is an old story. */
const LASTS = 2;
/** So many days lie between two that are lit for a long day. */
const RARELY = 7;

const newRockets = () => ({ day: null, long: null, lit: null, why: null, many: 0, asked: 0, heard: [] });
/** So many of them are kept. */
const HEARD = 60;

/**
 * What there is to be lit for on [today]: { day, why, many }, the latest that nobody has seen lit yet, or null. Once in an evening is enough:
 * a project that is over only after that is for the next one.
 * @param days     records of days.js, the first first, that of today with them
 * @param rockets  what it was for so far
 */
function dueOn(days, today, { day: last, long, lit, many }) {
  if (lit === today) return null;
  for (let i = days.length - 1; i >= 0; i--) {
    const { day, projects = 0 } = days[i];
    const ago = apart(day, today);
    if (ago > LASTS || (last !== null && (day < last || (day === last && projects <= many)))) return null;
    if (ago < 0) continue;
    if (projects) return { day, why: 'project', many: projects };
    if (D.isLong(days[i], days.slice(0, i)) && (long === null || apart(long, day) >= RARELY)) return { day, why: 'day', many: 0 };
  }
  return null;
}

/** Projects were over at each of these [times], and have been counted. */
const heardOf = (rockets, times) => ({ ...rockets, asked: Math.max(...times), heard: [...new Set([...rockets.heard, ...times])].slice(-HEARD) });

/** They have been lit on the evening of [today] for that. */
const litOn = (rockets, { day, why, many }, today) => ({ ...rockets, day, long: why === 'day' ? day : rockets.long, lit: today, why, many });
/** The same with nothing in it that is still to come on the day [today]: a clock that was ahead has written that. */
function rightOn(rockets, today, now) {
  const right = (day) => (day !== null && apart(today, day) > 1 ? today : day);
  return { ...rockets, day: right(rockets.day), long: right(rockets.long), lit: right(rockets.lit), asked: Math.min(rockets.asked, now) };
}

const WHY = WORK.lit;
/** What it has to say of the evening of [day] to itself: in fixed words, or nothing. */
const didOn = ({ lit, why }, day) => (lit === day && Object.hasOwn(WHY, why) ? [`I lit three rockets on the grass this evening, because ${WHY[why]}.`] : []);

// ---- its pictures ------------------------------------------------------------------------------------------------------

/** One after the other: its fuse burns for so long, and the next one's begins so long after its own began. */
const BURNS_MS = 900;
const NEXT_MS = 2_250;
const FLICKERS_MS = 90;
/** What each of them opens into, how far beside the middle and how many rows over the grass, and in which colours. */
const OPENS = Object.freeze([
  { into: 'flower', at: [-10, -112], colours: ['#ffd35a', '#fff4bd'] }, { into: 'heart', at: [0, -122], colours: ['#ff8fc8', '#ff8468'] }, { into: 'willow', at: [10, -118], colours: ['#7acbff', '#fff4bd'] },
].map((o, n) => Object.freeze({ ...o, after: n * NEXT_MS + BURNS_MS })));

/** The rockets as a sheet like the flag's (things.js): they stand there (now), and one after the other burns and is gone (lit, once). */
function rocketsSheet(night) {
  const { size, foot, boards } = boardsOf('rockets', { night, weather: null });
  const burns = Array.from({ length: BURNS_MS / FLICKERS_MS }, (_, i) => 1 + (i % 2));
  const lit = OPENS.flatMap((_, n) => [...burns.map((k) => [3 * n + k, FLICKERS_MS]), [3 * (n + 1), NEXT_MS - BURNS_MS]]);
  return { size, foot, ...framed(boards), clips: { now: [[0, 1_000]], lit } };
}

module.exports = { LASTS, RARELY, HEARD, OPENS, newRockets, dueOn, heardOf, litOn, rightOn, didOn, rocketsSheet };
