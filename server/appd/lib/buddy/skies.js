'use strict';
/**
 * The weather over the garden while a town is set (town.js): what is kept of it, how the land looks by that, and what the buddy does
 * because of it. Where no town is set, and while nobody knows what it is like there, all of this goes by the season.
 *
 * What is kept (state.js weather): null, or
 *
 *   of       the town that is of (hub.js townOf)
 *   at       when it was told
 *   is       what there is in the air, and whether snow lies: { falls, much, thunder, fog, clouds, wind, lies, sun }, as town.js has it
 *   ices     whether there is ice on a pond. In between it stays as it was: it comes later than the cold, and goes later
 *   since    since when it has been raining, or null
 *   rained   when it last did, or null
 *   dry      since when that is known to be over, or null
 *
 * And the snowman (state.js snowman): null, or { by, on, at, spot, melts, rests }. The generation that built it, on which day, since when it
 * was at that, in which place (garden.js SNOWMEN), the first day on which there was no snow any more, or null, and since when one that is not
 * done yet has been left as it is, because it is dark or something else goes on, or null.
 *
 * ⚠ WHAT IS WRONG ON THE SERVER GOES BEFORE ALL OF IT. Only that is a storm with lightning, or a thick fog (sky.js TROUBLES): a
 * thunderstorm in the town is heavy rain here.
 */

const { stream } = require('./rng');
const { inRain, skatesEvery } = require('./nature');
const { HOURS } = require('./clock');
const { apart } = require('./outing');

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
/** What was told counts for so long: what is in the air, and what lies on the ground. */
const AIR_MS = 3 * HOUR;
const GROUND_MS = 72 * HOUR;
/** A time that is further ahead than this is of a clock that was wrong. */
const AHEAD_MS = 5 * MINUTE;
/** Rain that is told of again within this time has not stopped meanwhile. */
const SAME_MS = 100 * MINUTE;
/** When the last rain was over is told to a quarter of an hour: one that ends so long after it was thought to be over is the same. */
const ABOUT_MS = 20 * MINUTE;
/** After the rain there is water in the grass for so long. It jumps into that for so long once it has stopped, and so long there can be a rainbow. */
const POOLS_MS = 2 * HOUR;
const JUMPS_MS = 25 * MINUTE;
const BOW_MS = 45 * MINUTE;

/** What is kept once it was told at [now] what it is like in the town [of]: [was] is what was kept before, and [is] of town.js. */
function heard(was, { of, now, is: { ices, rained: ago, ...told } }) {
  // Another town, or a clock that was put back: nothing of that counts.
  const last = was && was.of === of && was.at <= now ? was : null;
  const is = { ...told, lies: told.lies ?? !!(last && last.is.lies) };
  const rains = is.falls === 'rain';
  const before = last ? last.rained : null;
  const rained = rains ? now : ago === null ? before : Math.max(now - ago * MINUTE, before === null ? 0 : before);
  return {
    of, at: now, is,
    ices: ices === null ? !!(last ? last.ices : is.lies) : ices,
    since: !rains ? null : last && last.since !== null && now - last.at < SAME_MS ? last.since : now,
    rained,
    // Nobody may have looked for hours: then it was over an hour ago, or longer.
    dry: rains || rained === null ? null : last && last.dry !== null && rained - last.dry < ABOUT_MS ? last.dry : ago === null ? Math.max(rained, now - HOUR) : now,
  };
}

const isTime = (v) => Number.isFinite(v) && v >= 0;
const isWithin = (v, most) => Number.isInteger(v) && v >= 0 && v <= most;
/** Whether [v] is what heard() keeps. */
const isKept = (v) => !!v && typeof v === 'object' && typeof v.of === 'string' && isTime(v.at) && typeof v.ices === 'boolean' && [v.since, v.rained, v.dry].every((at) => at === null || isTime(at))
  && !!v.is && typeof v.is === 'object' && [null, 'rain', 'snow'].includes(v.is.falls) && isWithin(v.is.much, 2) && isWithin(v.is.clouds, 3) && isWithin(v.is.wind, 2) && ['thunder', 'fog', 'lies', 'sun'].every((k) => typeof v.is[k] === 'boolean');

/**
 * What is known at [now] of the town [of], or null for none: { told, air }. [told] is what is kept, for as long as that counts for the
 * ground, and [air] what there is in the air. Each null while nobody knows.
 */
function known(kept, of, now) {
  const told = kept && kept.of === of && now - kept.at < GROUND_MS && kept.at - now < AHEAD_MS ? kept : null;
  return { told, air: told && now - told.at < AIR_MS ? told.is : null };
}

/** How the land looks in this [season]: white while snow lies there, and brown in a winter in which none does. */
const lookOf = (season, { told }) => (!told ? season : told.is.lies ? 'winter' : season === 'winter' ? 'bare' : season);
/** The weather that is (sky.js REAL), or null for a sky without any. */
function weatherOf({ air }) {
  if (!air) return null;
  if (air.falls === 'rain') return air.sun ? 'shower' : 'rain';
  return air.falls || (air.fog ? 'mist' : air.clouds >= 3 ? 'grey' : null);
}

/**
 * What else there is to be seen of it in the land (garden.js), beside the look of that and the weather itself:
 *   much    how hard it rains or snows, 0 to 2
 *   clouds  how many there are, 0 to 2
 *   flakes  whether it may snow a little by itself, as it does all winter where no town says anything else
 *   pools   there is water in the grass
 *   bow     there is a rainbow
 *   ices    there is ice on the pond
 * Of what goes by the season nothing is said. [trouble]: that of the server hides the sky.
 */
function seenIn({ told, air }, { now, dark = false, trouble = false }) {
  if (!told) return {};
  const wet = !told.is.lies && told.rained !== null && now - told.rained < POOLS_MS;
  const bow = !trouble && !dark && !!air && air.sun && !told.is.lies && (air.falls === 'rain' || (!air.falls && told.dry !== null && now - told.dry < BOW_MS));
  return {
    flakes: false, ices: told.ices, ...(air && !trouble && { clouds: Math.min(2, air.clouds), ...(air.falls && { much: air.much }) }),
    ...(wet && { pools: true }), ...(bow && { bow: true }),
  };
}

/** Whether there is ice on the pond, with this look of the land. */
const hasIce = ({ told }, look) => (told ? told.ices : look === 'winter');

// ---- what it does -----------------------------------------------------------------------------------------------------

/** When it goes on the ice on [day], in minutes after midnight: once, and on one day of [every]. Null on the others. */
const ON_ICE = Object.freeze({ from: [9 * 60 + 30, 15 * 60], lasts: 40, every: 3 });
function skatesOn(seed, day, every) {
  const r = stream(seed, 'skates', day);
  if (r.int(every)) return null;
  const from = ON_ICE.from[0] + r.int(ON_ICE.from[1] - ON_ICE.from[0] + 1);
  return [from, from + ON_ICE.lasts];
}

/** It is at its snowman for so long: with each of the three balls, and with all that belongs to it. */
const STEP_MS = 11 * MINUTE;
const STEPS = 4;
/** What there is of it while no snow lies any more: a day for each. */
const MELTS = Object.freeze([5, 6]);
/** It begins between these hours, as soon as its person looks. From the last of them on it does not wait for that. */
const SNOWMAN = Object.freeze({ from: HOURS.up, to: 16 * 60, waits: 14 * 60 + 30 });
const isTimeForSnowman = (minute, seen) => minute >= SNOWMAN.from && minute < SNOWMAN.to && (seen || minute >= SNOWMAN.waits);
/** How far it has come with it at [now], 0 to 3, or null when there is none, or when that is done. */
function buildsSnowman(snowman, now) {
  const spent = snowman ? (snowman.rests ?? now) - snowman.at : -1;
  return spent >= 0 && spent < STEPS * STEP_MS ? Math.floor(spent / STEP_MS) : null;
}
/** The same one while snow lies at [now]: it does not melt, and one that is not done yet goes on only while it [isAtIt]. */
function keepsSnowman(snowman, isAtIt, now) {
  const { at, rests = null } = snowman;
  const is = snowman.melts === null ? snowman : { ...snowman, melts: null };
  if (buildsSnowman(is, now) === null || isAtIt === (rests === null)) return is;
  return isAtIt ? { ...is, at: at + now - rests, rests: null } : { ...is, rests: now };
}
/** The same with nothing in it that is still to come on the day [today]. */
function rightOn(snowman, today, now) {
  if (!snowman || (apart(today, snowman.on) <= 1 && snowman.at <= now)) return snowman;
  return { ...snowman, on: apart(today, snowman.on) > 1 ? today : snowman.on, at: Math.min(snowman.at, now - STEPS * STEP_MS), rests: null };
}
/** Which of its pictures (art/weather.js snowman) stands there on [today]: as far as it has come with it, the whole one, or what the sun has left of it. Null: none yet, or none any more. */
function snowmanSeen(snowman, now, today) {
  if (!snowman) return null;
  const step = buildsSnowman(snowman, now);
  // What it has only begun with is gone with the snow.
  if (step !== null) return (snowman.melts === null && step) || null;
  const left = snowman.melts === null ? -1 : Math.max(0, apart(snowman.melts, today));
  return left < 0 ? STEPS : MELTS[left] ?? null;
}
/** Whether it is done, and stands as it was built. */
const isWhole = (snowman, now, today) => snowmanSeen(snowman, now, today) === STEPS;
/** Whether nothing of it is left. */
const isGone = (snowman, today, now) => snowman.melts !== null && (buildsSnowman(snowman, now) !== null || apart(snowman.melts, today) >= MELTS.length);

/**
 * What it does at home because of the weather, while nothing keeps it from that. While it rains that goes by its nature (nature.js inRain): it
 * 'watches' at a window, 'shelters' under the oak, or 'splashes'. After that it 'splashes' into the water there is, whoever it is; where snow
 * lies it builds its 'snowman', and on the ice it 'skates'. Or null.
 * @param o  { genome: whose nature, over: what is known of the town, now, day: 'YYYY-MM-DD', minute: of that, dark, look, window: whether it has one to look out of, snowman }
 */
function isAt(seed, { genome, over, now, day, minute, dark = false, look, window = false, snowman = null }) {
  const { told, air } = over;
  if (air && air.falls === 'rain') return inRain(seed, genome, { since: told.since, now, window, dark });
  if (dark) return null;
  if (air && !air.falls && told.dry !== null && !told.is.lies && now - told.dry < JUMPS_MS && now - told.rained < POOLS_MS) return 'splashes';
  if (snowman && snowman.melts === null && buildsSnowman(snowman, now) !== null) return 'snowman';
  const when = hasIce(over, look) && !(air && air.falls) ? skatesOn(seed, day, skatesEvery(genome, told ? 1 : ON_ICE.every)) : null;
  return when && minute >= when[0] && minute < when[1] ? 'skates' : null;
}
/** What it says to itself of that, each once for a day (builds.js DID). */
const DOES = Object.freeze(['watches', 'shelters', 'splashes', 'snowman', 'skates']);

/** The snowman for a client, with a card like those of what it builds (builds.js buildsView), or null while there is none to be seen. */
function snowmanView(snowman, { now, today, living, nameOf }) {
  const is = snowmanSeen(snowman, now, today);
  if (is === null) return null;
  const { by, on } = snowman;
  const who = by === living ? null : nameOf(by);
  return { id: 'snowman', name: 'Its snowman', says: [is < STEPS ? (snowman.rests ? 'It is not done yet.' : 'It is still at it.') : is === STEPS ? `It has stood there since ${dated(on)}.` : 'The snow melts, and so does this.', ...(who ? [`${who} built it.`] : [])].join(' ') };
}
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const dated = (day) => `${Number(day.slice(8))} ${MONTHS[Number(day.slice(5, 7)) - 1]}`;

module.exports = {
  AIR_MS, GROUND_MS, POOLS_MS, JUMPS_MS, BOW_MS, STEP_MS, STEPS, SNOWMAN, DOES,
  heard, isKept, known, lookOf, weatherOf, seenIn, hasIce, skatesOn, isTimeForSnowman, buildsSnowman, keepsSnowman, rightOn, snowmanSeen, isWhole, isGone, isAt, snowmanView,
};
