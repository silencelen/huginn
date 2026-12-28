'use strict';
/**
 * What the buddy gets up to at home by itself, beside what it likes to do best (mind.js) and what it builds there (builds.js): it swings on the
 * oak, jumps into a heap of leaves, lies in the grass and looks at the clouds. Nobody can start any of that: whoever looks into the garden
 * comes upon it at it, or finds what it has left lying there.
 *
 * It chooses. What can be done at all goes by the season, the weather, the hour and what stands there; how much it feels like each of that, by
 * its nature (nature.js) and by how long ago it did it last; and then chance deals, from its seed. It never does the same twice in a row.
 * Some of it takes days: a cart, a balloon, and a box that it buries for whoever comes after it.
 *
 * What is kept of that is one record (state.js doings):
 *
 *   seq     how many there have been
 *   now     null, or { what, at, until, spot, step }: what it is at, since when and until when at most; [spot] is which of the places for that,
 *           and [step] how far it had come with something that takes days as it began
 *   over    when the last one was over, and [last] when it did each of them last, { what: at }
 *   left    what lies there still, { what, at, day, spot }, the oldest first
 *   big     how far it has come with what takes days, { cart, balloon, box }: null, or { by, on, step }, [on] the day of the last step.
 *           A box is { by, on, step, did, found }: what the one who buried it did most, and who has dug it up and when, or null
 *   often   how often the living one has done each of them, { what: n }, and [of] which generation that is
 *
 * Where each of them is, and how it goes, is in scenes.js.
 */

const { stream } = require('./rng');
const { natureOf, isShy } = require('./nature');
const { apart } = require('./outing');

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;

/** It is at one of them for so long, and then not at any for so long, at least and at most. */
const LASTS = Object.freeze([18, 32]);
const RESTS = Object.freeze([25, 75]);
/** Nothing is so little like somebody that it never comes to that. */
const LEAST = 0.3;
/** The same comes again after so long at the earliest. What it has not done for some days it feels like most, up to so much. */
const AGAIN_MS = 4 * 60 * MINUTE;
const FRESH = Object.freeze({ most: 3, day: 0.5 });
/** So many things lie about at most. */
const LEFT_MOST = 6;
/** So many days the letter lies there that was in a box, and until then nobody buries another one in its place. */
const LETTER = 3;
/** What is unfinished it goes on with rather than begin something else. */
const GOES_ON = 9;
/** So many days it waits for a still morning with a balloon that has not been up yet. After that any will do on which nothing falls. */
const PATIENT = 3;

/**
 * The columns of the garden it takes for that, from the first to the last, or the house it is in (garden.js PLACES), for each of the places there
 * are for it. What it has left of something else in the same place it clears away first.
 */
const OAK = [[196, 360]];

/**
 * Each of them: whether it can be done now ([can], told what it is like there: see env below, how far it has come with that, and how many days ago that was), how much it is like somebody of that nature
 * ([suits]), [takes] or [house], and how long what it leaves lies there ([stays], told the days since then and what it is like there now). Without
 * [stays] nothing is left of it. [big]: it takes days, so many [steps], and it has to be out of its shell for that.
 */
const DOINGS = Object.freeze({
  swings: { can: (e) => dry(e) && !e.dark && !e.dressed, suits: ({ bold }) => 3 + bold, takes: OAK },
  leaves: { can: (e) => dry(e) && !e.dark && !e.dressed && e.look === 'autumn', suits: ({ bold }) => 5 + bold, takes: OAK, stays: (days, e) => days < 3 && !e.dressed && e.look === 'autumn' },
  boats: { can: (e) => dry(e) && !e.dark && !e.white && !e.ices, suits: ({ curious }) => 3 + curious, takes: [[1340, 1450]], stays: (days, e) => days < 1 && !e.wet && !e.white },
  clouds: { can: (e) => dry(e) && !e.dark && !e.white && !e.grey, suits: ({ bold, curious }) => 3 + curious - bold / 2, takes: [[40, 126]], stays: (days, e) => days < 1 && !e.white },
  shadow: { can: (e) => dry(e) && e.dark, suits: ({ chatty, curious }) => 3 + chatty / 2 + curious / 2, takes: [[525, 680]], stays: (days, e) => days < 2 && !e.wet },
  rainmusic: { can: (e) => e.rains && !e.dark && !e.shy && !e.dressed, suits: ({ curious, chatty }) => 4 + chatty / 2 + curious / 2, takes: [[240, 425]], stays: (days, e) => days < 2 && !e.dressed },
  angel: { can: (e) => dry(e) && !e.dark && e.white, suits: ({ bold }) => 4 + bold, takes: [[76, 170], [48, 124]], stays: (days, e) => days < 4 && e.white && !e.snows },
  tea: { can: (e) => dry(e) && !!e.snowman, suits: ({ warm }) => 4 + warm, takes: [[285, 385], [60, 165], [985, 1080]], stays: (days, e) => days < 2 && !!e.snowman },
  books: { can: (e) => e.houses.includes('library'), suits: ({ tidy, bold }, e) => 1.5 + tidy / 2 - bold / 4 + (outside(e) ? 0 : 2), house: 'library', stays: (days) => days < 2 },
  tent: { can: (e) => e.houses.includes('library') && (e.dark || !outside(e)), suits: ({ bold, curious }) => 2.5 + curious / 2 - bold / 2, house: 'library', stays: (days) => days < 2 },
  cart: { can: (e) => dry(e) && !e.dark && !e.white, suits: ({ bold, tidy }) => 1.5 + bold / 2 + tidy / 2, takes: [[530, 880]], big: 4 },
  balloon: { can: (e, step, days) => !e.dark && !e.white && (step < 3 ? dry(e) : e.minute < 11 * 60 && ((dry(e) && e.calm) || (step === 3 && days > PATIENT && !e.wet))), suits: ({ curious }) => 1.5 + curious / 2, takes: [[1080, 1205]], big: 4 },
  box: { can: (e) => dry(e) && !e.dark && !e.white, suits: ({ warm }) => 6 + warm, takes: [[132, 225]], big: 1, stays: (days) => days < LETTER },
});
const WHAT = Object.freeze(Object.keys(DOINGS));
const isWhat = (v) => typeof v === 'string' && Object.hasOwn(DOINGS, v);
const BIG = Object.freeze(WHAT.filter((what) => DOINGS[what].big));
/** Nothing falls, and there is no mist to lose oneself in. */
const dry = (e) => !e.wet && !e.hazy;
/** One can be out there without getting wet or cold. */
const outside = (e) => dry(e) && !e.white && !e.dark;

const none = () => ({ seq: 0, now: null, over: 0, last: {}, left: [], big: { cart: null, balloon: null, box: null }, often: {}, of: 0 });

/**
 * What it is like there, for all of the above.
 * @param o { look: how the land looks (skies.js lookOf), weather: as sky.js has it, dark, minute, ices, wind, snowman: { spot } of a whole one or null, houses, genome,
 *   dressed: something stands on the grass beneath the oak because of what day it is (festive.js) }
 */
function envOf({ look, weather = null, dark = false, minute = 0, ices = false, wind = 0, snowman = null, houses = [], dressed = false, genome }) {
  const rains = weather === 'rain' || weather === 'shower';
  return {
    look, dark, minute, ices, snowman, houses, dressed, rains, snows: weather === 'snow', wet: rains || weather === 'snow' || weather === 'storm', hazy: weather === 'mist' || weather === 'fog',
    grey: weather === 'grey', white: look === 'winter', calm: !wind, shy: isShy(genome),
  };
}

// ---- how it chooses --------------------------------------------------------------------------------------------------------

/** How far it has come with something that takes days: 0 before it has begun with it. */
const stepOf = ({ big }, what) => (big[what] ? big[what].step : 0);
/** Whether somebody of the family has it by now: then it is there to be used. */
const isWhole = (doings, what) => stepOf(doings, what) >= DOINGS[what].big;
/** Whether all there is still to do is to wait for the right morning: its balloon is sewn, and has not been up yet. */
const isWaiting = (doings, what) => what === 'balloon' && stepOf(doings, what) === DOINGS.balloon.big - 1;
/** One of them that is begun and not done. Nothing else that takes days is begun meanwhile, but for when that only waits. */
const unfinished = (doings) => BIG.find((what) => doings.big[what] && !isWhole(doings, what) && !isWaiting(doings, what)) || null;
/** So many days ago the last step of it was. */
const daysSince = ({ big }, what, today) => (big[what] ? apart(big[what].on, today) : 0);

/**
 * Whether what takes days can go on today. A step a day; the balloon is out again on a still morning; a box that one before it has buried is dug
 * up by one that has been there for a while, however old; and once there is none of those, and no letter lies there any more, one who is old buries its own, once.
 * @param who { generation, stage, days: how long it has been there }
 */
function mayGoOn(doings, what, { generation, stage, days }, today) {
  if (stage === 'hatchling') return false;
  const has = doings.big[what];
  const open = unfinished(doings);
  if (what === 'box') return isFinding(doings, generation) ? days >= UNEARTHS_AFTER : stage === 'elder' && !open && (!has || (has.by !== generation && !(has.found && apart(has.found.on, today) < LETTER)));
  if (open && open !== what && !isWaiting(doings, what)) return false;
  return !has || isWhole(doings, what) || apart(has.on, today) > 0;
}
/** So many days it has been there before it comes upon a box in the ground. */
const UNEARTHS_AFTER = 6;

/** All it could do now, with how much it feels like each, [[what, how much], ...]. */
function feelsLike(doings, env, who, { now, today }) {
  const nature = natureOf(who.genome);
  const latest = Object.entries(doings.last).sort(([, a], [, b]) => b - a)[0];
  return WHAT.flatMap((what) => {
    const { can, suits, big } = DOINGS[what];
    const begun = unfinished(doings) === what || isWaiting(doings, what);
    if (latest && latest[0] === what && !begun) return [];
    if (!can(env, stepOf(doings, what), daysSince(doings, what, today)) || (big && !mayGoOn(doings, what, who, today))) return [];
    const ago = Object.hasOwn(doings.last, what) ? Math.max(0, now - doings.last[what]) : Infinity;
    if (ago < AGAIN_MS) return [];
    const fresh = Math.min(FRESH.most, FRESH.day * (1 + ago / DAY));
    return [[what, Math.max(LEAST, suits(nature, env)) * (begun ? GOES_ON : fresh)]];
  });
}

const some = (r, [from, to]) => (from + r.int(to - from + 1)) * MINUTE;
/** When it feels like the next one, at the earliest. */
const nextAt = (seed, { seq, over }) => (over ? over + some(stream(seed, 'doing rests', seq), RESTS) : 0);
/** What it gets up to at [now], or null: not yet, or there is nothing to be done. The caller knows that it is free. */
function deals(seed, doings, env, who, { now, today }) {
  if (doings.now || now < nextAt(seed, doings)) return null;
  const all = feelsLike(doings, env, who, { now, today });
  return all.length ? stream(seed, 'doing', doings.seq + 1).weighted(all) : null;
}

// ---- what comes of it ------------------------------------------------------------------------------------------------------

/** Where it does that: the places there are for it, and which of them. Beside its snowman it is wherever that stands, and an angel is made where none is. */
const spotOf = (what, env) => (what === 'tea' ? env.snowman.spot : what === 'angel' && env.snowman && env.snowman.spot === 1 ? 1 : 0);
/** Whether two of them, { what, spot } each, are in the same place. */
function meets(a, b) {
  if (a.what === b.what) return true;
  const [p, q] = [DOINGS[a.what], DOINGS[b.what]];
  if (p.house || q.house) return p.house === q.house;
  const [[from, to], [start, end]] = [p.takes[a.spot] || p.takes[0], q.takes[b.spot] || q.takes[0]];
  return from < end && start < to;
}

/** It begins with [what] at [now]. That it has done it is written down only once that is over, and only then what it had left in that place is gone for good: until then that is out of its way ([lying]). */
function begins(seed, doings, what, env, { now }) {
  const [seq, spot] = [doings.seq + 1, spotOf(what, env)];
  return {
    ...doings, seq, now: { what, at: now, until: now + some(stream(seed, 'doing lasts', seq), LASTS), spot, step: stepOf(doings, what) },
  };
}

/** The three it has done most, for whoever digs that up. */
const mostOf = ({ often }) => Object.entries(often).filter(([what]) => !DOINGS[what].big).sort(([a, n], [b, m]) => m - n || WHAT.indexOf(a) - WHAT.indexOf(b)).slice(0, 3).map(([what]) => what);

/** Whether there is a box in the ground that somebody before it has buried. */
const isFinding = ({ big: { box } }, generation) => !!box && !box.found && box.by !== generation;
/** What of all that takes days stands there from one day to the next, while it is not at it: { what, step, by }, and whether a box is [unopened]. */
const standing = ({ now, big }) => BIG.filter((what) => big[what] && !(now && now.what === what)).map((what) => ({ what, step: big[what].step, by: big[what].by, ...(what === 'box' && { unopened: !big.box.found }) }));
/** All that lies there, but where it is at something just now, with what stands on the letter in the box. */
const lying = ({ now, left, big: { box } }) => left.filter((x) => !now || !meets(x, now)).map((x) => (x.what === 'box' && box ? { ...x, did: box.did, by: box.by } : x));

/** That is over at [now], on [today]: it has done it, and something lies there still, or it has come a step further. A moment of it is nothing it has done: [least] is how long it has to have been at it. */
function ends(doings, { now, today, generation, least = STEP_LEAST }) {
  const { now: is } = doings;
  if (!is) return doings;
  const { what, at, spot, step } = is;
  const { big, stays } = DOINGS[what];
  if (now - at < least) return { ...doings, now: null, over: now };
  const often = doings.of === generation ? doings.often : {};
  const left = doings.left.filter((x) => !meets(x, { what, spot }));
  const out = { ...doings, now: null, over: now, left, last: { ...doings.last, [what]: at }, often: { ...often, [what]: (often[what] || 0) + 1 }, of: generation };
  const finds = what === 'box' && isFinding(doings, generation);
  if (stays && (what !== 'box' || finds)) out.left = [...left, { what, at: now, day: today, spot }].slice(-LEFT_MOST);
  if (!big || (step >= big && what !== 'box')) return out;
  const has = doings.big[what];
  if (what === 'box') out.big = { ...doings.big, box: finds ? { ...has, found: { by: generation, on: today } } : { by: generation, on: today, step: big, did: mostOf(out), found: null } };
  else out.big = { ...doings.big, [what]: { by: has ? has.by : generation, on: today, step: step + 1 } };
  return out;
}
const STEP_LEAST = 4 * MINUTE;

/** Whether what it is at goes on at [now], on [today]: until its time is over, or something has come that it cannot be done in. */
const goesOn = (doings, env, now, today) => { const { now: is } = doings; return !!is && now >= is.at - AHEAD_MS && now < is.until && DOINGS[is.what].can(env, is.step, daysSince(doings, is.what, today)); };
/** So far a clock can have been ahead. */
const AHEAD_MS = 5 * MINUTE;
/** The same with nothing lying there any more that the rain, the days or the sun have taken. */
function clears(doings, env, today) {
  const left = doings.left.filter((x) => DOINGS[x.what].stays(Math.max(0, apart(x.day, today)), env));
  return left.length === doings.left.length ? doings : { ...doings, left };
}
/** The same after a clock that was ahead: nothing in it is still to come. */
function rightOn(doings, today, now) {
  const { now: is, over, last, left, big } = doings;
  const day = (d) => (apart(today, d) > 0 ? today : d);
  const ahead = (at) => at - now > AHEAD_MS;
  if (!(is && ahead(is.at)) && !ahead(over) && !Object.values(last).some(ahead) && !left.some((x) => apart(today, x.day) > 1) && !BIG.some((w) => big[w] && apart(today, big[w].on) > 1)) return doings;
  return {
    ...doings, now: is && ahead(is.at) ? null : is, over: Math.min(over, now), last: Object.fromEntries(Object.entries(last).map(([w, at]) => [w, Math.min(at, now)])),
    left: left.map((x) => ({ ...x, day: day(x.day), at: Math.min(x.at, now) })), big: Object.fromEntries(BIG.map((w) => [w, big[w] && { ...big[w], on: day(big[w].on) }])),
  };
}

// ---- in words ----------------------------------------------------------------------------------------------------------------

/** What it says to itself of what it did there. */
const DID = Object.freeze({
  swings: 'I sat on my swing in the oak, and went so high that I could see over the fence.', leaves: 'I jumped into a heap of leaves until none of them was where it had been.', boats: 'I folded paper boats, and let them go to where the sea is.',
  clouds: 'I lay in the grass and looked at the clouds. One of them looked like me.', shadow: 'I played with my shadow before a cloth, by the light of my lamp.', rainmusic: 'I put all of my pots out into the rain, and listened to what they played.',
  angel: 'I made an angel in the snow.', tea: 'I had tea with the snowman. It did not say much.', books: 'I set up all of my books in a row, and pushed the first one.', tent: 'I made a tent of my blankets, and read in there.',
});
const STEPS = Object.freeze({
  cart: ['I began to build a cart.', 'I tried my cart, and it lost a wheel.', 'I mended the wheel of my cart.', 'I went down the path in my cart, faster than I can run.', 'I went down the path in my cart.'],
  balloon: ['I began to sew something large.', 'I went on sewing. It is to be a balloon.', 'I blew into my balloon until I could not any more.', 'I went up in my balloon, at the edge of the woods.', 'I went up in my balloon.'],
});
/** So many of them it tells of a day. */
const TELLS = 4;
/** What it did by itself on [day], in fixed sentences. [dayAt] says which day a time belongs to, and [nameOf] what somebody of the family is called. */
function didOn({ last, big }, day, dayAt, nameOf) {
  const those = Object.entries(last).filter(([, at]) => dayAt(at) === day).sort(([, a], [, b]) => a - b);
  const says = ([what]) => {
    if (DID[what]) return DID[what];
    const has = big[what];
    if (!has) return null;
    if (what !== 'box') return has.on === day ? STEPS[what][has.step - 1] : isWhole({ big }, what) ? STEPS[what].at(-1) : null;
    if (has.found) return has.found.on === day ? `I found a box in the ground. ${nameOf(has.by) || 'Somebody'} had buried it for me, with a letter in it.` : null;
    return has.on === day ? 'I buried a box beside the oak, with a letter in it for whoever comes after me.' : null;
  };
  const large = those.filter(([what]) => !DID[what]);
  return [...large, ...those.filter(([what]) => DID[what]).slice(-TELLS)].map(says).filter(Boolean).slice(0, TELLS);
}

// ---- what is kept ------------------------------------------------------------------------------------------------------------

const isCount = (v) => Number.isInteger(v) && v >= 0;
const isDay = (v) => typeof v === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(v) && !Number.isNaN(Date.parse(v));
const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);
/** One line of a tally: when it did one of them last, or how often. */
const isCounted = ([what, n]) => isWhat(what) && isCount(n);
const isNow = (v) => isObj(v) && isWhat(v.what) && isCount(v.at) && isCount(v.until) && v.until - v.at <= LASTS[1] * MINUTE && isCount(v.spot) && v.spot < 3 && isCount(v.step);
const isLeft = (v) => isObj(v) && isWhat(v.what) && !!DOINGS[v.what].stays && isCount(v.at) && isDay(v.day) && isCount(v.spot) && v.spot < 3;
const isBig = (what) => (v) => isObj(v) && isCount(v.by) && isDay(v.on) && isCount(v.step) && v.step > 0 && v.step <= DOINGS[what].big
  && (what !== 'box' || (Array.isArray(v.did) && v.did.length <= 3 && v.did.every(isWhat) && (v.found === null || (isObj(v.found) && isCount(v.found.by) && isDay(v.found.on)))));
/** The parts of that record that are read whole, and each of what takes days, for state.js readParts: [whether it is sound, what it is when it is new]. */
const PARTS = Object.freeze({ seq: [isCount, 0], now: [(v) => v === null || isNow(v), null], over: [isCount, 0], of: [isCount, 0] });
const LARGE = Object.freeze(Object.fromEntries(BIG.map((what) => [what, [(v) => v === null || isBig(what)(v), null]])));

module.exports = { DOINGS, WHAT, BIG, LASTS, RESTS, LEFT_MOST, UNEARTHS_AFTER, STEP_LEAST, PARTS, LARGE, none, isWhat, isLeft, isCounted, envOf, stepOf, isWhole, feelsLike, nextAt, deals, meets, begins, ends, goesOn, clears, rightOn, isFinding, standing, lying, didOn };
