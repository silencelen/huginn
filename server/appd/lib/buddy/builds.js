'use strict';
/**
 * What the buddy builds at home, a little on every day it is there: a bed for its vegetables, in which something grows from week
 * to week, and a lookout for the stars. It is the family's: it stays when the buddy grows old, and the next one goes on with it.
 *
 * What comes next goes by the day its person has, and when it is at that by their clock and its seed, so that every client sees
 * the same without a word being sent about it. What has been done is kept (state.js builds):
 *
 *   patch    null, or { by, on, step, whole, crop, basket }. The generation that began it, and on which day; 1: it has been dug over, 2: there
 *            are boards round it, and [whole] is the generation that has done the last step, or null. What grows in it: { day, kinds, season, grown }, sown on that day and in that season, and come so far
 *            (0 to RIPE). And what it has brought in, which stands beside it until it sows again: { kinds, until }, or null
 *   lookout  null, or { by, on, step, whole }: so many of its STEPS are done
 *   day      the last day on which it has come a step further with any of that, and [begun] the last one on which it was at it
 *   did      what it has done there lately, { day, what, kinds }, for what it thinks about those days (mind.js)
 *
 * Where all of that is in the garden is in garden.js, what it has with it there in outside.js, and art/builds.js has drawn it.
 *
 * ⚠ A STEP IS DONE ONCE AND FOR A DAY: it and the day it was done on are one thing in the state, saved together or not at all.
 */

const { stream } = require('./rng');
const { HOURS } = require('./clock');
const { apart, dayAfter } = require('./outing');
const { isWet } = require('./sky');

/**
 * What it can sow in each season, the tallest first: those stand at the back. Three of them at a time. What it sows in winter
 * grows under glass.
 */
const CROPS = Object.freeze({
  spring: ['peas', 'strawberries', 'lettuces', 'radishes'],
  summer: ['sunflowers', 'beans', 'tomatoes', 'peppers'],
  autumn: ['corn', 'cabbages', 'carrots', 'pumpkins'],
  winter: ['leeks', 'kale', 'turnips', 'lettuces'],
});
const KINDS = Object.freeze([...new Set(Object.values(CROPS).flat())]);
/** It looks another way with every week: sown, sprouts, half grown and ripe. */
const WEEK = 7;
const HALF = 2;
const RIPE = 3;
/** So many days after it was sown it is brought in, and so many after that day it sows again: in no hurry with either. */
const PICKED = 24;
const AGAIN = 28;
/** What the lookout is built from, a day for each. */
const STEPS = Object.freeze(['legs', 'floor', 'ladder', 'roof', 'lantern']);

/** What a client is told of each thing it is at. */
const DOES = Object.freeze({ dig: 'digs', boards: 'builds', sow: 'sows', water: 'waters', pick: 'picks', lookout: 'builds', stars: 'stars' });

/** Twice a day it is at it: in the hours from the first of these to the last, for so many minutes, at most. In minutes after midnight. */
const SPELLS = Object.freeze([[8 * 60, 12 * 60], [14 * 60, 18 * 60]]);
const LASTS = [80, 100];
/** What it has not come to by then it does in the evening. */
const EVENING = 18 * 60;
/** From here on it looks at the stars, once it is dark, and for one of two such turns. */
const STARS = 19 * 60;
const TURN = 30;
const STARRY = 2;
/** It remembers so many of the things it has done. */
const DID_MOST = 12;

/** Nothing has been built. */
const newBuilds = () => ({ patch: null, lookout: null, day: null, begun: null, did: [] });

/** What there is to be done on [today], one thing a day, the bed before the lookout: or null. */
function dueOn({ patch, lookout, day }, { today, season }) {
  // One still to come is of a clock that was wrong (rightOn).
  if (day !== null && apart(day, today) < 1) return null;
  if (!patch) return 'dig';
  if (patch.step < 2) return 'boards';
  const { crop, basket } = patch;
  if (!crop && (!basket || apart(basket.until, today) >= 0)) return 'sow';
  // Snow lies on it now, and it was not sown for that. What has hardly come up makes room for something that was.
  if (crop && season === 'winter' && crop.season !== 'winter') return crop.grown < HALF ? 'sow' : 'pick';
  if (crop && crop.grown === RIPE && apart(crop.day, today) >= PICKED) return 'pick';
  return lookout && lookout.step >= STEPS.length ? null : 'lookout';
}

/** Every three of them there are, in the same order. */
const threes = (all) => all.flatMap((a, i) => all.slice(i + 1).flatMap((b, j) => all.slice(i + j + 2).map((c) => [a, b, c])));
/** Which three it sows on that day: not the ones it had the [last] time. */
const kindsFor = (seed, day, season, last = null) => stream(seed, 'crop', day).pick(threes(CROPS[season]).filter((kinds) => !last || kinds.join() !== last.join()));

/** It has done [what] on the day [today]: a step further with that. [by]: the generation that has. */
function doneOn(builds, what, { today, season, seed, by }) {
  const { patch, lookout } = builds;
  const is = { ...builds, day: today };
  let did = { what };
  if (what === 'dig') is.patch = { by, on: today, step: 1, whole: null, crop: null, basket: null };
  if (what === 'boards') is.patch = { ...patch, step: 2, whole: by };
  if (what === 'sow') {
    const kinds = kindsFor(seed, today, season, (patch.crop || patch.basket || { kinds: null }).kinds);
    is.patch = { ...patch, crop: { day: today, kinds, season, grown: 0 }, basket: null };
    did = { what, kinds };
  }
  if (what === 'pick') {
    const { day, kinds, season: sown } = patch.crop;
    // It was brought in from the snow: then it can sow for the winter at once.
    is.patch = { ...patch, crop: null, basket: { kinds, until: season === 'winter' && sown !== 'winter' ? today : dayAfter(day, AGAIN) } };
    did = { what, kinds };
  }
  if (what === 'lookout') {
    const step = lookout ? lookout.step + 1 : 1;
    is.lookout = { ...(lookout || { by, on: today }), step, whole: step === STEPS.length ? by : null };
    did = { what: STEPS[is.lookout.step - 1] };
  }
  return remembers(is, today, did);
}
/** It has done that on [day], which it remembers: once for that day. */
function remembers(builds, day, { what, kinds = null }) {
  if (builds.did.some((x) => x.day === day && x.what === what)) return builds;
  return { ...builds, did: [...builds.did, { day, what, kinds }].slice(-DID_MOST) };
}
/** It has begun with what there is to be done on [today]. */
const beginsOn = (builds, today) => (builds.begun === today ? builds : { ...builds, begun: today });
/** What grows there has come as far as the days since it was sown say, and never back. */
function growsOn(builds, today) {
  const { crop } = builds.patch || {};
  const grown = crop ? Math.min(RIPE, Math.max(crop.grown, Math.floor(apart(crop.day, today) / WEEK))) : 0;
  return !crop || grown === crop.grown ? builds : { ...builds, patch: { ...builds.patch, crop: { ...crop, grown } } };
}

/** The same with no day in it that is still to come: a clock that was ahead has written that, and nothing would go on until then. */
function rightOn(builds, today) {
  const right = (day, latest = today) => (day !== null && apart(latest, day) > 1 ? latest : day);
  const { patch, lookout, day, begun, did } = builds;
  return {
    patch: patch && {
      ...patch, on: right(patch.on),
      // It has come so far already.
      crop: patch.crop && { ...patch.crop, day: right(patch.crop.day) === patch.crop.day ? patch.crop.day : dayAfter(today, -WEEK * patch.crop.grown) },
      basket: patch.basket && { ...patch.basket, until: right(patch.basket.until, dayAfter(today, AGAIN - PICKED)) },
    },
    lookout: lookout && { ...lookout, on: right(lookout.on) }, day: right(day), begun: right(begun), did: did.map((x) => ({ ...x, day: right(x.day) })),
  };
}

/** When it is at it on [day]: [from, to] of each of the two. */
function spellsOf(seed, day) {
  const r = stream(seed, 'spells', day);
  return SPELLS.map(([from, to]) => { const lasts = LASTS[0] + r.int(LASTS[1] - LASTS[0] + 1); const at = from + r.int(to - from - lasts + 1); return [at, at + lasts]; });
}
const inSpell = (seed, day, minute) => spellsOf(seed, day).some(([from, to]) => minute >= from && minute < to);
/** Whether what there was to be done on [day] has been done by now: a spell in which it was at that is over, or it is evening. */
const isOver = (seed, { begun }, { day, minute }) => minute >= EVENING || (begun === day && !inSpell(seed, day, minute));

/** The evening goes on after midnight: the day it began on. */
const eveningOf = (day, minute) => (minute < HOURS.morning ? dayAfter(day, -1) : day);
/** Whether it is up there in that half hour of the evening. With which of them it begins differs by the day. */
const looksUp = (seed, day, minute) => (Math.floor(((minute - EVENING + 24 * 60) % (24 * 60)) / TURN) + stream(seed, 'lookout', eveningOf(day, minute)).int(STARRY)) % STARRY !== 0;

/**
 * What it is at just now, by its person's clock, while nothing keeps it from that: a key of DOES, or null while it is free.
 * @param o  { day: 'YYYY-MM-DD', minute: of that, season, dark: the sky is, weather: one of sky.js, or null }
 */
function isAt(seed, builds, { day, minute, season, dark = false, weather = null }) {
  // Nobody digs in the wet, nor looks at stars behind clouds. A mist is no thick fog.
  if (isWet(weather) || (weather && dark) || weather === 'fog') return null;
  if (dark) return builds.lookout && builds.lookout.step >= STEPS.length && (minute >= STARS || minute < HOURS.morning) && looksUp(seed, day, minute) ? 'stars' : null;
  if (!inSpell(seed, day, minute)) return null;
  return dueOn(builds, { today: day, season }) || (builds.patch && builds.patch.crop ? 'water' : null);
}

/** What all of that is shown with (seenAs): what it is [at] there now, or else what it has begun on [today] and not done yet. */
const shownAt = (builds, at, { today, season }) => (at && Object.hasOwn(DOES, at) ? at : builds.begun === today ? dueOn(builds, { today, season }) : null);

/**
 * How all of that looks while it is [at] something there, for garden.js: { patch, lookout }, that a number of STEPS. The patch is
 * null, or { step, kinds, grown, glass, basket }: which three grow there, or null; whether there is glass over it, 'shut' or 'open'
 * for as long as it is at that, or null; and what is in the basket beside it, or null.
 */
function seenAs({ patch, lookout }, { season, at = null }) {
  const { step, crop, basket } = patch || {};
  // What is to make room for something else does so as it begins with that.
  const grows = at === 'sow' ? null : crop;
  // What it brings in is in the basket from the start: its front hides how much of it.
  const brought = at === 'pick' ? crop : basket;
  const warm = season === 'winter' && (at === 'sow' || (!!grows && grows.season === 'winter'));
  return {
    patch: patch && {
      step, kinds: grows && grows.kinds, grown: grows ? grows.grown : 0,
      glass: warm ? (['sow', 'water', 'pick'].includes(at) ? 'open' : 'shut') : null,
      basket: brought && brought.kinds,
    },
    lookout: lookout ? lookout.step : 0,
  };
}

// ---- in words ----------------------------------------------------------------------------------------------------------

const list = (all) => (all.length > 1 ? `${all.slice(0, -1).join(', ')} and ${all.at(-1)}` : all.join(''));
const capital = (s) => s[0].toUpperCase() + s.slice(1);
const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
const monthOf = (day) => MONTHS[Number(day.slice(5, 7)) - 1];

/** What it says to itself of what it did there. */
const DID = Object.freeze({
  dig: () => 'I dug over a bed for my vegetables.',
  boards: () => 'I put boards round my vegetable bed.',
  sow: (kinds) => `I sowed ${list(kinds)}.`,
  pick: (kinds) => `I brought in my ${list(kinds)}.`,
  legs: () => 'I began to build a lookout for the stars: its four legs stand.',
  floor: () => 'My lookout has a floor now.',
  ladder: () => 'My lookout has a ladder and a rail now.',
  roof: () => 'The roof of my lookout is on.',
  lantern: () => 'My lookout is done: I hung up its lantern and put my telescope there.',
  stars: () => 'I looked at the stars from my lookout.',
  falls: () => 'I counted shooting stars from my lookout.',
  // Because of the weather (skies.js).
  watches: () => 'It rained, and for a while I watched that from the window of the library.',
  shelters: () => 'It rained, and for a while I sat under the oak.',
  splashes: () => 'I jumped into every puddle there was, and back again.',
  snowman: () => 'There was snow, and I built a snowman.',
  skates: () => 'I skated on the pond, round and round.',
});
/** Whether [what] is one of them, and [kinds] what goes with that. */
const isDid = (what, kinds) => typeof what === 'string' && Object.hasOwn(DID, what) && (kinds !== null) === ['sow', 'pick'].includes(what);
/** What it did there on [day], in fixed sentences. */
const didOn = ({ did }, day) => did.filter((x) => x.day === day).map(({ what, kinds }) => DID[what](kinds));

/** What there is to say of each, on a card: [how it is, what comes next or when that was]. Of the lookout by how far it has come. */
const ROUND = ['The bed has been dug over.', 'Next come the boards round it.'];
const READY = ['The boards are round it.', 'Next it sows.'];
const UP = Object.freeze([
  ['Its four legs stand.', 'Next comes the floor.'], ['It has a floor now.', 'Next come the ladder and the rail.'], ['It has a ladder and a rail now.', 'Next comes the roof.'],
  ['It has a roof now.', 'A lantern and a telescope are still to come.'], ['On clear evenings all the stars can be seen from up there.'],
]);
function saysOf(patch, by) {
  const { step, crop, basket } = patch;
  if (step < 2) return ROUND;
  if (crop) {
    const [what, when] = [capital(list(crop.kinds)), `${Number(crop.day.slice(8))} ${monthOf(crop.day)}`];
    return by ? [`${what}, sown on ${when}.`] : [`${what}.`, `It sowed them on ${when}.`];
  }
  return basket ? [`Its ${list(basket.kinds)} are in the basket.`, 'Soon it sows again.'] : READY;
}
/**
 * What there is of that for a client, as far as it has been begun: { id, name, says } each.
 * @param nameOf   who that was, of the [living] one and those before it
 * @param tonight  what is to be seen from the lookout tonight, in a sentence (heavens.js), or null
 */
function buildsView({ patch, lookout }, { living, nameOf, tonight = null }) {
  const one = (id, name, it, says) => {
    const [now, next] = says;
    const by = it.by !== living && nameOf(it.by);
    return { id, name, says: [now, by ? `${by} ${it.whole === it.by ? 'built' : 'began'} it in ${monthOf(it.on)} ${it.on.slice(0, 4)}.` : next].filter(Boolean).join(' ') };
  };
  return [
    ...(patch ? [one('patch', 'Its vegetable patch', patch, saysOf(patch, patch.by !== living))] : []),
    ...(lookout ? [one('lookout', 'Its lookout', lookout, lookout.step === STEPS.length && tonight ? [`${UP.at(-1)[0]} ${tonight}`] : UP[lookout.step - 1])] : []),
  ];
}
/** From that spring on the apple tree is in bloom every year, and from that summer on there are apples on it (art/apple.js). */
const BLOOMS = 3;
const BEARS = 10;
/** The apple tree in the same way: planted on the day [met], 'YYYY-MM-DD', and by now so many [years] old. */
function treeView(met, years, season) {
  const now = [
    `Planted on ${Number(met.slice(8))} ${monthOf(met)} ${met.slice(0, 4)}, the day you met.`,
    ...(years ? [`It is ${years} ${years === 1 ? 'year' : 'years'} old.`] : []),
    ...(season === 'spring' && years >= BLOOMS ? ['It is in bloom.'] : []),
    ...((season === 'summer' || season === 'autumn') && years >= BEARS ? ['There are apples on it.'] : []),
  ];
  return { id: 'tree', name: 'Your apple tree', says: now.join(' ') };
}

const isKinds = (v) => Array.isArray(v) && v.length === 3 && new Set(v).size === 3 && v.every((kind) => KINDS.includes(kind));

module.exports = {
  CROPS, KINDS, WEEK, RIPE, PICKED, AGAIN, STEPS, DOES, DID_MOST, SPELLS, EVENING,
  newBuilds, dueOn, kindsFor, doneOn, remembers, beginsOn, growsOn, rightOn, spellsOf, isOver, eveningOf, looksUp, isAt, shownAt, seenAs, didOn, isDid, isKinds, buildsView, treeView,
};
