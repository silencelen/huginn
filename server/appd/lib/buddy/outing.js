'use strict';
/**
 * The buddy's trips: when it feels like it, it goes on foot to the woods, the mountains or the sea, with all it needs on a
 * stick, stays there for some days, and comes home with something it found, something it made and a story.
 *
 * It decides on one as it thinks a day over (mind.js), and while it is there it decides in the same way how long it stays. What
 * it does out there goes by the clock and its seed, so that every client sees the same without a word being sent about it.
 * Where that is in its land, and what it looks like, is in outside.js.
 *
 * A trip goes like this, and state.js changes it:
 *   packed  it stands at home with its bundle, by day, until its person has seen it go; the next day it leaves by itself
 *   there   it has gone, and stays for as long as it likes: two days at least, and a week at most until it is home
 *   back    it has packed there, and comes home as its person looks, or the next day if nobody has
 *
 * Not to be confused with its journey (state.js trip): that is what it does when nobody has been there for days, nobody sees
 * where, and all that comes of it is a postcard.
 */

const { stream } = require('./rng');
const { HOURS, seasonOf } = require('./clock');
const { isRain, isHazy } = require('./sky');

const HOUR = 3600_000;
const DAY = 24 * HOUR;

/**
 * Where it goes. [to] and [there] are its own words for that, [bed] where it sleeps, [finds] what lies about, [sky] whether
 * the stars are to be seen, [clouds] what is over its head as it tells of it (thoughts.js), and [toy] what there is to play with.
 */
const LANDS = Object.freeze({
  woods: { shelter: 'tent', to: 'the woods', there: 'in the woods', finds: ['cone', 'mushroom', 'acorn', 'feather'], sky: false, clouds: ['tree', 'cookie', 'moon'], toy: 'guitar' },
  mountains: { shelter: 'cabin', to: 'the mountains', there: 'in the mountains', finds: ['crystal', 'stone', 'feather'], sky: true, clouds: ['mountain', 'fish', 'star'], toy: 'game' },
  sea: { shelter: 'hut', to: 'the sea', there: 'by the sea', finds: ['shell', 'star', 'stone'], sky: true, clouds: ['ship', 'sun', 'star'], toy: 'kite' },
});
/** What it finds, in its own words. */
const FINDS = Object.freeze({ shell: 'a shell', star: 'a starfish', cone: 'a fir cone', crystal: 'a crystal', mushroom: 'a red mushroom', stone: 'a stone with a white line round it', acorn: 'an acorn', feather: 'a blue feather' });
const PHASES = Object.freeze(['packed', 'there', 'back']);

/** So many days it is at home before it goes again, and so many from its hatch to its first trip. */
const AT_HOME_DAYS = 10;
const FIRST_DAYS = 3;
/** It stays for so many days at least, and at most. */
const LEAST_DAYS = 2;
const MOST_DAYS = 6;
/**
 * What it makes there is its small thing of the week: for that it stays so many days, if it has to. When it has made one at
 * home it waits so long before it goes that the next one is due by then.
 */
const MAKES_DAYS = 4;
const RESTS_MS = 2 * DAY;
/**
 * With its bundle packed it waits for its person all of the first day, for some only come by in the evening. From the next one on,
 * and at once when it is needed at home, it waits so long, and never longer than this, whoever is looking.
 */
const WAITS_MS = 4 * HOUR;
const WAITS_MOST_MS = 8 * HOUR;
/** Its person has to have been there so lately, or it does not leave. */
const LATELY_MS = 36 * HOUR;
/** On the day they come back after a long time it stays with them, and thinks of no trip. No longer than that: whoever comes at weekends is back each time. */
const BACK_DAYS = 1;
/** It does not go when a special day is nearer than this. */
const SPECIAL_DAYS = LEAST_DAYS + 3;
/** A shelf in a shelter has room for so much, and so many of the things it brought stand at home (garden.js SHOWN). */
const SHELF_MOST = 8;
const SHOWN_MOST = 12;
const WHY_MAX = 110;
const STORY_MAX = 320;

const dayNumber = (day) => Date.parse(`${day}T00:00:00Z`) / DAY;
/** How many days there are from [a] to [b]. */
const apart = (a, b) => dayNumber(b) - dayNumber(a);
/** The first day of a trip there is number 0. A clock that was put back makes it no less than that. */
const daysOf = (outing, day) => Math.max(0, apart(outing.day, day));
/** Whether it is away from home: not while it still stands there with its bundle. */
const isOut = (outing) => !!outing && outing.phase !== 'packed';

/** What there has been of all that so far: nothing. [last]: { to, day } where it was last, and when it came home; null when it has never been out. */
const newOutings = () => ({ seq: 0, last: null, shelves: Object.fromEntries(Object.keys(LANDS).map((to) => [to, []])), finds: [], story: null });

// ---- what it does there ------------------------------------------------------------------------------------------------

/** One thing at a time, for so long, from the morning on. When the evening comes it sits by the fire, and later on it looks at the stars. In minutes after midnight. */
const AT_IT = 120;
const EVENING = 19 * 60;
const STARS = 20 * 60;
/** So many things there is time for on a day, between getting up and the evening. */
const A_DAY = (EVENING - HOURS.up) / AT_IT;
/** By the fire it takes its stick and its guitar in turns, each for so long. While there are stars to look at, one turn in so many is for the guitar. */
const TURN = 60;
const STARRY = 3;
/** It has come a step further with what it is at this often: with its picture, and as it looks for things. */
const STEP = 20;
/** By that step it has found something. */
const FOUND = 3;
/** So it goes about looking as one of these of the day's things: that is from nine to three, and light all the year. */
const SEES = Object.freeze([2, A_DAY - 1]);
/** Nobody sees what to paint in a fog, nor how the castle gets on, where the kite is, or what is in one's way. */
const IN_FOG = Object.freeze(['fish', 'look']);
/** Rain keeps it from all but these: under an umbrella it goes on with the first two, and out on the water one gets wet anyway. */
const IN_RAIN = Object.freeze(['fish', 'look', 'surf']);

/** Whether there is snow in the land [to] while home looks as in this [season], or as in winter without any ('bare'): up in the mountains it stays. */
const hasSnow = (to, season) => season === 'winter' || (season === 'bare' && to === 'mountains');
/**
 * What there is to do in a land by day. Lakes and ponds have ice on them in winter, and nobody builds with needles and leaves.
 * There is wind for a kite where no trees are, waves are warm enough in summer only, and for skis there has to be snow.
 */
function thingsToDo(to, season) {
  const [cold, sea, high] = [hasSnow(to, season), to === 'sea', to === 'mountains'];
  return [
    ...(sea || cold ? ['castle'] : []), ...(sea || !cold ? ['fish'] : []), 'look', 'paint',
    ...(sea || (high && !cold) ? ['kite'] : []), ...(sea && season === 'summer' ? ['surf'] : []), ...(high && cold ? ['ski'] : []),
  ];
}
/**
 * The same in the order of that [day]: from the first to the last, and then again. Of more than there is time for one has to
 * wait for another day, but looking for things never does, nor is it ever so early or late that it might be dark: it would find none.
 */
function orderOf(seed, { seq, to }, day, season) {
  const r = stream(seed, 'outing', seq, day);
  const all = thingsToDo(to, season).map((what) => [r.next(), what]).sort(([a], [b]) => a - b).map(([, what]) => what);
  const looks = all.indexOf('look');
  const [first, last] = [SEES[0], Math.min(SEES[1], all.length - 1)];
  const then = first + r.int(last - first + 1);
  if (looks < first || looks > last) [all[then], all[looks]] = [all[looks], all[then]];
  return all.slice(0, A_DAY);
}
/** Whether it has its guitar in its hands in that hour of the evening or the night, and not something else. Which of them it begins with differs by the day. */
function playsAt(seed, { seq }, day, minute, { stars = false } = {}) {
  const turn = Math.floor(((minute - EVENING + 24 * 60) % (24 * 60)) / TURN) + stream(seed, 'evening', seq, day).int(stars ? STARRY : 2);
  return turn % (stars ? STARRY : 2) === 0;
}

/**
 * What it does there now, by its person's clock.
 * @param o  { day: 'YYYY-MM-DD', minute: of that, season: as it looks there, or 'bare', dark: the sky is, abed: it is in its bed,
 *             weather: one of sky.js, or null, ices: there is ice on the pond in the woods }
 * @returns { does, stage }  'sleep' in its bed, 'inside' while a storm goes over or it rains, 'fire', 'fish', 'castle', 'paint', 'look',
 *   'kite', 'surf', 'ski', 'stars' or 'guitar'; and how far it has come with its picture, or with looking for things, 0 to 5
 */
function doesAt(seed, outing, { day, minute, season, dark = false, abed = false, weather = null, ices = false }) {
  const is = (does, stage = 0) => ({ does, stage });
  if (abed) return is('sleep');
  if (weather === 'storm') return is('inside');
  if (dark || minute >= EVENING) {
    // No fire burns in the rain.
    if (isRain(weather)) return is('inside');
    const stars = dark && LANDS[outing.to].sky && !weather && (minute >= STARS || minute < HOURS.morning);
    const late = minute >= EVENING || minute < HOURS.morning;
    return is(late && playsAt(seed, outing, day, minute, { stars }) ? 'guitar' : stars ? 'stars' : 'fire');
  }
  const order = orderOf(seed, outing, day, season);
  const since = Math.max(0, minute - HOURS.morning);
  const what = order[Math.floor(since / AT_IT) % order.length];
  if (isRain(weather) && !IN_RAIN.includes(what)) return is('inside');
  if ((isHazy(weather) && !IN_FOG.includes(what)) || (what === 'fish' && ices && outing.to === 'woods')) return is('fire');
  return is(what, ['paint', 'look'].includes(what) ? Math.floor((since % AT_IT) / STEP) : 0);
}

/** What it has been at on that [day] by the [minute], one after the other: on the first one not before it came there. When it gets [dark] it sits down by its fire. */
function doneBy(seed, outing, day, season, by = EVENING, dark = EVENING) {
  const minute = Math.min(by, dark);
  const order = orderOf(seed, outing, day, season);
  const came = outing.day === day ? outing.from : 0;
  const done = Array.from({ length: (EVENING - HOURS.morning) / AT_IT }, (_, i) => HOURS.morning + i * AT_IT).map((from, i) => (from < minute && from + AT_IT > came ? order[i % order.length] : null));
  return [...new Set(done.filter(Boolean))];
}

/** The day [n] days after [day]. */
const dayAfter = (day, n) => new Date((dayNumber(day) + n) * DAY).toISOString().slice(0, 10);
/** What the season was on [that] day when it is this one on [day], in whichever half of the world that is. */
function seasonOn(that, day, season) {
  const month = (d) => Number(d.slice(5, 7)) - 1;
  const half = ['north', 'south'].find((h) => seasonOf(month(day), h) === season);
  return half && month(that) !== month(day) ? seasonOf(month(that), half) : season;
}
/** Its castle as high as it gets. */
const CASTLE = 4;
/** How far it has come with that, from 0 on: a step for each day on which it has built. Null: there is none, or none yet. */
function castleOf(seed, outing, { day, minute, season, darkOn = () => EVENING }) {
  if (!thingsToDo(outing.to, season).includes('castle')) return null;
  const built = (that, by) => doneBy(seed, outing, that, seasonOn(that, day, season), by, darkOn(that)).includes('castle');
  let many = Number(built(day, minute));
  // The latest first: nobody has to look back further than to the day it was as high as it gets.
  for (let n = daysOf(outing, day) - 1; n >= 0 && many <= CASTLE; n--) many += Number(built(dayAfter(outing.day, n)));
  return many ? Math.min(CASTLE, many - 1) : null;
}

/** What lies about there on that [day]: three of the things one can find, a different one first each day. Mushrooms do not grow in winter. */
function liesAbout(seed, { seq, to }, day, season) {
  const all = LANDS[to].finds.filter((find) => season !== 'winter' || find !== 'mushroom');
  const r = stream(seed, 'lies', seq, day);
  const out = all.map((find) => [r.next(), find]).sort(([a], [b]) => a - b).map(([, find]) => find);
  return Array.from({ length: 3 }, (_, i) => out[i % out.length]);
}
/** And what it takes with it of that: the first. */
const findOf = (seed, outing, day, season) => liesAbout(seed, outing, day, season)[0];

/** What it says to itself of what it did. */
const DID = Object.freeze({
  fire: () => 'I sat by the fire with something sweet on a stick.',
  fish: () => 'I went fishing, and let every one of them go again.',
  castle: (season, to) => `I built my castle of ${hasSnow(to, season) ? 'snow' : 'sand'} a little higher.`,
  paint: () => 'I stood at my easel and painted what I saw.',
  look: () => 'I went about looking for things that shine.',
  kite: () => 'I flew my kite, and held on to it with both paws.',
  surf: () => 'I went out on my board and let the waves bring me back.',
  ski: () => 'I went down the snow on my skis, with a hop in the middle.',
  guitar: () => 'In the evening I sat by the fire and played my guitar.',
});
/** So many of the things it did on a day are told of. A storm of so many minutes is one of them, and one of so many is all there was. */
const TOLD = 2;
const STORMY = [60, 300];
/** In a fog of so many minutes nobody has seen the rest of it, and in rain of so many it has not done the rest. */
const FOGGY = 300;
/**
 * What it did on that [day] there, in fixed sentences. [late]: its person was up at night, and it with them. [storm], [fog] and [rain]:
 * so many minutes there was one, or it rained. [slept]: for so many it was in its bed by day. That is as with a storm: one of the things it
 * did, or all there was, and then nobody knows either whether it was up again in the evening. [dark]: from which minute on it was that.
 */
function didOn(seed, outing, day, season, { late = false, storm = 0, fog = 0, rain = 0, slept = 0, dark = EVENING } = {}) {
  const { sky, shelter } = LANDS[outing.to];
  const [stormy, abed, wet] = [storm, slept, rain].map((minutes) => STORMY.filter((least) => minutes >= least).length);
  const inside = Math.max(stormy, wet);
  return [
    ...doneBy(seed, outing, day, season, EVENING, dark).filter((what) => (fog < FOGGY || IN_FOG.includes(what)) && (rain < FOGGY || IN_RAIN.includes(what))).slice(0, Math.max(0, TOLD - inside - abed)).map((what) => DID[what](season, outing.to)),
    ...(stormy ? [`There was a storm, and I sat in my ${shelter} and listened to it.`] : wet ? [`It rained, and I sat in my ${shelter} and listened to it.`] : []),
    ...(abed ? [abed < TOLD ? `I was tired, and lay down in my ${shelter} for a while.` : `I was so tired that I slept in my ${shelter} for half the day.`] : []),
    ...(outing.foundOn === day && outing.finds.length ? [`I found ${FINDS[outing.finds.at(-1)]}, and put it on the shelf in my ${shelter}.`] : []),
    ...(abed < TOLD ? [late && sky ? 'At night I looked at the stars, and I saw one fall.' : DID[playsAt(seed, outing, day, EVENING) ? 'guitar' : 'fire']()] : []),
  ];
}

/** The words for how long it was: "for one day", "for four days". So many as there are no words for are of a clock that was wrong. */
const NUMBERS = ['less than a day', 'one day', 'two days', 'three days', 'four days', 'five days', 'six days', 'seven days', 'eight days', 'nine days', 'ten days'];
const howLong = (days) => NUMBERS[days] || 'many days';

/** What it tells at home, after so many [days], when it has not thought of anything itself: what it did, in fixed sentences. */
function plainStory(seed, outing, days, season = 'summer', darkOn = () => EVENING) {
  // The day after the one it came on is a whole one, if it has been there for that long.
  const day = dayAfter(outing.day, days > 1 ? 1 : 0);
  const did = doneBy(seed, outing, day, season, EVENING, darkOn(day)).slice(0, TOLD);
  const found = outing.finds.length ? ` One day I found ${FINDS[outing.finds[0]]}.` : '';
  return `I was ${LANDS[outing.to].there} for ${howLong(days)}. ${(did.length ? did : ['fire']).map((what) => DID[what](season, outing.to)).join(' ')}${found}`;
}

// ---- when it goes, and when it comes home --------------------------------------------------------------------------------

/**
 * Whether it may leave on the day after [day], as it thinks that over.
 * @param o.state   the state: at home and with nothing that keeps it there
 * @param o.member  the living one      o.born  the day it hatched
 * @param o.soon    in how many days from [day] on the next special day is, or null when there is none for long
 * @param o.gone    ms since its person was last there       o.open  something waits for them in the garden
 * @param o.made    ms since it last made something by itself     o.back  the day they last came back on after a long time, or null
 * @param o.weather that of the server's trouble, or null
 */
function mayGo({ state, member, born, day, soon = null, gone = 0, made = Infinity, back = null, open = false, weather = null }) {
  const { outing, outings, trip, egg, handover, party } = state;
  if (!member || member.book.stage === 'hatchling' || outing || trip || egg || handover !== null || (party && !party.seen)) return false;
  if (open || weather || gone >= LATELY_MS || made < RESTS_MS || (soon !== null && soon < SPECIAL_DAYS)) return false;
  // Who comes back in the night does that on the day after the one it thinks over.
  if (back !== null && apart(back, day) < BACK_DAYS) return false;
  // One that is still to come is of a clock that was wrong: that is long ago.
  const long = (then, many) => apart(then, day) < 0 || apart(then, day) >= many;
  return long(born, FIRST_DAYS) && (outings.last === null || long(outings.last.day, AT_HOME_DAYS));
}

/** Whether it is needed at home: for its egg, for whoever has handed over to it, or because tomorrow is a special day. [soon] as above, from that day on. */
const isNeeded = ({ egg, handover }, { soon = null }) => !!egg || handover !== null || (soon !== null && soon <= 1);
/** Whether it has to be on its way home on the day [day]: it is needed there, or has been out for long. */
const mustComeHome = (state, { day, soon = null }) => isNeeded(state, { soon }) || daysOf(state.outing, day) >= MOST_DAYS;
/** Whether it can say on the evening of [day] that it goes home tomorrow. [makes]: it is going to make something there, or has. */
const mayComeHome = (outing, day, { makes = true } = {}) => daysOf(outing, day) + 1 >= (makes && !outing.made ? MAKES_DAYS + 1 : LEAST_DAYS);
/** Where it can go next: not where it was last. */
const landsFor = (last) => Object.keys(LANDS).filter((to) => !last || to !== last.to);
/** Whether what it has packed for is off: it has an egg now, or somebody waits for it, or a special day is near after all. */
const isOff = ({ egg, handover, party }, { soon = null }) => !!egg || handover !== null || !!(party && !party.seen) || (soon !== null && soon <= LEAST_DAYS);

// ---- what it brings home -------------------------------------------------------------------------------------------------

/** Which of the things it [found] on a trip it takes home with it: rather one there is none of among what stands there already ([shown]). Or null. */
const keepsakeOf = (found, shown) => found.find((find) => !shown.some((x) => x.find === find)) || found[0] || null;
/**
 * The place at home for the next one, and what of those [shown] is left: when there is something in every place, the one of
 * the longest ago gives up its own.
 */
function placeFor(shown) {
  const left = shown.length < SHOWN_MOST ? shown : shown.slice(1 - SHOWN_MOST);
  const taken = new Set(left.map((x) => x.spot));
  return { left, spot: Array.from({ length: SHOWN_MOST }, (_, i) => i).find((i) => !taken.has(i)) };
}

const isLand = (v) => typeof v === 'string' && Object.hasOwn(LANDS, v);
const isFind = (v) => typeof v === 'string' && Object.hasOwn(FINDS, v);

module.exports = {
  LANDS, FINDS, PHASES, AT_HOME_DAYS, FIRST_DAYS, LEAST_DAYS, MOST_DAYS, MAKES_DAYS, RESTS_MS, SPECIAL_DAYS, WAITS_MS, WAITS_MOST_MS, LATELY_MS, BACK_DAYS, SHELF_MOST, SHOWN_MOST, WHY_MAX, STORY_MAX, AT_IT, EVENING, STARS, A_DAY, TURN, FOUND,
  apart, dayAfter, daysOf, hasSnow, isOut, newOutings, thingsToDo, orderOf, playsAt, doesAt, doneBy, castleOf, liesAbout, findOf, didOn, howLong, plainStory, mayGo, landsFor, isNeeded, mustComeHome, mayComeHome, isOff, keepsakeOf, placeFor, isLand, isFind,
};
