'use strict';
/**
 * It thinks again when something comes in between: it begins to rain, its person is back, or Huginn has news for it. In one small call
 * (sealed.js, the task "again") it says what it does now and where, out of what there is to do in the garden just then, and one line to
 * that, which it says out loud. For some hours that is what it does. After that it goes by chance and by its nature again (nature.js).
 *
 * ⚠ THREE SUCH CALLS A DAY AT MOST, ON THE PLAN, IS WHAT ITS PERSON WAS TOLD. Each is on the disk before it goes out (hub.js thinkAgain).
 *
 * ⚠ NOTHING IT ANSWERS IS TAKEN AS IT IS. What it does has to be one of the things it was offered, or nothing comes of it; its own words go
 * through text.cleanLine, and one that speaks of anything from outside is not said (world.js isOurs).
 */

const MIND = require('./mind');
const { notNow } = require('./nature');
const { SPOTS, ROOMS, BETWEEN, isOurs } = require('./world');
const { jsonObjects, named } = require('./works');
const { cleanLine } = require('./text');
const { deepFreeze } = require('./feed');
const { apart } = require('./outing');

const MINUTE = 60_000;
/** So often a day at most, and so long after the last time. */
const MOST = 3;
const EVERY_MS = 90 * MINUTE;
/** What it has decided holds for so long, and some of it for less. Where that was because of the rain or the snow, no longer than so long after that is over. */
const HOLDS_MS = 120 * MINUTE;
const FOR_MS = Object.freeze({ walk: 60 * MINUTE, oak: 60 * MINUTE, window: 60 * MINUTE, napping: 45 * MINUTE, puddles: 40 * MINUTE, ice: 40 * MINUTE });
const AFTER_MS = 20 * MINUTE;
/** What has come in between is news for so long. */
const NEWS_MS = 12 * MINUTE;
/** So many of the times it did are remembered: those of a day, and of the one before that. */
const KEPT = 2 * MOST;
const SAY_MAX = 110;

/** What it can do beside its pastimes (mind.js), where there is what that needs. Each of these has its own place. */
const MORE = Object.freeze({
  walk: 'walking about in the garden', puddles: 'jumping into the puddles', ice: 'skating on the pond',
  oak: 'sitting under the oak until the rain stops', window: 'watching the rain from the window of the library',
});
/** What is enough to know which of them it means, where it says less than it was given. */
const SHORT = Object.freeze({
  reading: 'reading', spyglass: 'spyglass', cooking: 'cooking', mending: 'mending', humming: 'humming', painting: 'painting', watering: 'watering', napping: 'nap',
  walk: 'walking', puddles: 'puddles', ice: 'skating', oak: 'sitting under the oak', window: 'watching the rain',
});
/** What it is at in a house, by the word an app has for that. For its other pastimes it stands before the door; and only the library has a window to look far from (rooms.js looksOut). */
const INSIDE = Object.freeze({ reading: 'reads', painting: 'paints', humming: 'hums', napping: 'naps', spyglass: 'looks' });
const isInside = (does, room) => Object.hasOwn(INSIDE, does) && (does !== 'spyglass' || room === 'library');
/** What it is at because of the weather, by the same (skies.js). */
const IN_WEATHER = Object.freeze({ puddles: 'splashes', ice: 'skates', oak: 'shelters', window: 'watches' });
/** For as long as it rains, and no longer. */
const WHILE_IT_RAINS = Object.freeze(['oak', 'window']);
/** Where it stays dry: under the oak, in one of its houses, or at the window. */
const isDry = ({ does, spot, house }) => !!house || spot === 'tree' || does === 'oak';
/** What it says to itself of it. */
const DID = Object.freeze({
  reading: 'read a book', spyglass: 'looked far through my spyglass', cooking: 'cooked soup', mending: 'mended things', humming: 'hummed a tune', painting: 'painted', watering: 'watered the flowers', napping: 'took a nap',
  walk: 'walked about in the garden', puddles: 'jumped into the puddles', ice: 'skated on the pond', oak: 'sat under the oak, out of the rain', window: 'watched the rain from the window',
});
const isDoing = (v) => typeof v === 'string' && Object.hasOwn(DID, v);
const isReason = (v) => typeof v === 'string' && Object.hasOwn(BETWEEN, v);

// ---- what comes in between ---------------------------------------------------------------------------------------------

/**
 * How things stand, as far as something can come in between. What nobody knows is undefined.
 * @param o.over     what is known of the weather in its town (skies.js known)      o.trouble  something is wrong on the server: 'storm' or 'fog', or null
 * @param o.spent    nothing is left on its account, and it sleeps      o.done  how many large things are done      o.holds  what kept falling down stands now
 */
function standOf({ over: { air = null } = {}, trouble = null, spent = false, done = 0, holds = false }) {
  return { rain: air ? air.falls === 'rain' : undefined, snow: air ? air.falls === 'snow' : undefined, trouble: trouble || null, spent: !!spent, done, holds: !!holds };
}
/** What has come in between [was] and [is], by its name in world.js BETWEEN, or null. The first of several is what weighs most. */
function betweenOf(was, is) {
  if (!was) return null;
  if (was.spent && !is.spent) return 'awake';
  if (was.trouble && !is.trouble) return was.trouble;
  if (is.done > was.done) return 'done';
  if (is.holds && !was.holds) return 'holds';
  if (is.rain && was.rain === false) return 'rain';
  if (is.snow && was.snow === false) return 'snow';
  return was.rain && is.rain === false ? 'dry' : null;
}
/** Whether that is so still, as things stand by now. */
const isStill = (why, { rain, snow, trouble, spent }) => ({ rain: rain === true, snow: snow === true, dry: rain === false, storm: !trouble, fog: !trouble, awake: !spent }[why] ?? true);

/** Whether it can think again on the [day], at [now]: so often, not so soon after the last time, and once a day because of the same thing. */
function mayTurn(turns, { why, day, now }) {
  const those = turns.filter((x) => x.day === day);
  return those.length < MOST && !those.some((x) => x.why === why) && !turns.some((x) => Math.abs(now - x.at) < EVERY_MS);
}

// ---- what it can do ----------------------------------------------------------------------------------------------------

const OFFERS = Symbol('buddy.again.offers');

/**
 * What it can choose from just now.
 * @param o.why  what has come in between      o.houses  those that stand
 * @param o.rains, o.snows, o.hazy  what the weather is      o.white  snow lies      o.dark, o.pools, o.ices  it is dark, there is water in the grass, there is ice on the pond
 * @param o.shy  it does not like to be out in the rain (nature.js isShy): then nothing is offered where it would get wet
 */
function offersOf({ why, houses = [], rains = false, snows = false, hazy = false, white = false, dark = false, pools = false, ices = false, shy = false }) {
  if (!isReason(why)) throw new TypeError('nothing that comes in between');
  const wet = rains || snows;
  // It can look out of the window then, and lie down in there; and what it cannot do anywhere it is not offered.
  const indoors = [...(wet ? ['spyglass'] : []), ...(snows || white ? ['napping'] : [])];
  const not = notNow({ wet, white, dark, hazy }).filter((what) => what === 'watering' || (hazy && what === 'spyglass')).concat(indoors.filter((what) => !houses.some((id) => isInside(what, id))));
  const pastimes = Object.fromEntries(Object.entries(MIND.PASTIMES).filter(([what]) => !not.includes(what)));
  if (pastimes.napping && (wet || white || dark || hazy)) pastimes.napping = 'taking a nap';
  const there = (id) => (rains ? (id === 'tree' ? ', where it is almost dry' : ', with my umbrella') : '');
  const inside = rains ? ', where it is dry' : snows ? ', where it is warm' : '';
  const stands = (id) => !Object.hasOwn(ROOMS, id) || houses.includes(id);
  const stays = rains && shy;
  // What it does not do in there says so: it would tell of a room, and stand before the door.
  for (const what of Object.keys(pastimes)) if (!Object.hasOwn(INSIDE, what)) pastimes[what] += stays ? ', under the oak' : ', out of doors';
  const out = {
    why,
    does: {
      ...pastimes, ...(!stays && { walk: MORE.walk }), ...(pools && !dark && !stays && { puddles: MORE.puddles }), ...(ices && !dark && !wet && { ice: MORE.ice }),
      ...(rains && { oak: MORE.oak }), ...(rains && houses.includes('library') && { window: MORE.window }),
    },
    where: { ...Object.fromEntries(Object.entries(SPOTS).filter(([id]) => stands(id) && (!stays || id === 'tree')).map(([id, words]) => [id, `${words}${there(id)}`])), ...Object.fromEntries(Object.entries(ROOMS).filter(([id]) => stands(id)).map(([id, words]) => [`in ${id}`, `${words}${inside}`])) },
  };
  Object.defineProperty(out, OFFERS, { value: deepFreeze({ indoors, dry: stays ? Object.keys(MIND.PASTIMES) : rains ? ['napping'] : [] }) });
  return deepFreeze(out);
}

/** What stands on that page of its diary, with what it can choose from. Throws for anything offersOf() did not make. */
function pageOf(offers) {
  if (!offers || !offers[OFFERS]) throw new TypeError('pageOf takes what offersOf() made');
  const one = (of) => Object.values(of).map((w) => `"${w}"`).join(', ');
  const them = offers.why === 'back';
  return [
    `${BETWEEN[offers.why].now} I think again what I do now: I go on with what I am at, or I do something else. I choose what is like me, and what I really want just now, and not what comes first in a list.`,
    'I put it on a page of my diary that has these lines and nothing else on it.',
    '{',
    [
      `"do": what I do now, one of ${one(offers.does)}`,
      `"where": one of ${one(offers.where)}`,
      `"say": "the one short thing I say ${them ? 'to them' : 'out loud'} as I begin with that, as only I would say it, at most 90 characters"`,
    ].join(',\n'),
    '}',
  ].join('\n');
}

/** Which of [all], { id: words }, it [said]: in those words, or else in the ones that each of [others] has for that. */
const meant = (all, said, ...others) => others.reduce((id, words) => id || named(Object.fromEntries(Object.keys(all).map((one) => [one, words(one)])), said), named(all, said));

/** What it answered, as far as it was offered that: { does, spot, house, says }, or null. [spot] is where it is out of doors, [house] in which of its houses; [says] what it says to that, or null. */
function readAgain(reply, offers) {
  const o = jsonObjects(reply).find((x) => 'do' in x);
  const does = o && meant(offers.does, o.do, (id) => MIND.PASTIMES[id] || MORE[id], (id) => SHORT[id]);
  if (!does) return null;
  const at = Object.hasOwn(MORE, does) ? null : meant(offers.where, o.where, (id) => (id.startsWith('in ') ? ROOMS[id.slice(3)] : SPOTS[id]));
  const { indoors, dry } = offers[OFFERS];
  const named = at && at.startsWith('in ') ? at.slice(3) : null;
  // What can only be done in there is done in there, whatever it says to that.
  const room = indoors.includes(does) && !(named && isInside(does, named)) ? Object.keys(ROOMS).find((id) => `in ${id}` in offers.where && isInside(does, id)) : named;
  const inside = !!room && isInside(does, room);
  // What it does not do in there it does before the door, or under the oak where it has to be dry.
  const spot = inside ? null : dry.includes(does) ? 'tree' : room || at;
  const says = typeof o.say === 'string' ? cleanLine(o.say, SAY_MAX, { spoken: true }) : '';
  return { does, spot, house: does === 'window' ? 'library' : inside ? room : null, says: says && !isOurs(says) ? says : null };
}

// ---- what comes of it --------------------------------------------------------------------------------------------------

/** The last of them, as many as are remembered. What a clock that was ahead has written comes before all others: they have been since. */
const lastOf = (turns, now) => [...turns].sort((a, b) => (b.at > now) - (a.at > now) || a.at - b.at).slice(-KEPT);
/** The same with none of them on a day still to come on [today], from such a clock: those are of today, and nothing has come of them. */
function rightOn(turns, today, now) {
  return turns.map((x, i) => (apart(today, x.day) > 1 ? { ...x, day: today, at: now - turns.length + i, does: null, spot: null, house: null } : x));
}

/**
 * What it has decided last ([turns], state.js), as far as that holds at [now], or null.
 * @param o  { by: who lives there now, over: as above, dark, pools, ices, shy }
 */
function holds(turns, { by, now, over: { told = null, air = null } = {}, dark = false, pools = false, ices = false, shy = false }) {
  // What has not been answered yet, or not at all, changes nothing in what went before it.
  const last = turns.findLast((x) => x.does && x.at <= now);
  if (!last || last.by !== by || now - last.at >= (FOR_MS[last.does] || HOLDS_MS)) return null;
  const falls = air ? air.falls : null;
  // It has gone in because of that, and that is long over.
  if (last.why === 'rain' && air && falls !== 'rain' && told.dry !== null && now - told.dry >= AFTER_MS) return null;
  if (last.why === 'snow' && air && falls !== 'snow' && now - last.at >= AFTER_MS) return null;
  if (last.does === 'puddles' && (dark || !pools)) return null;
  if (last.does === 'ice' && (dark || !ices || falls)) return null;
  if (WHILE_IT_RAINS.includes(last.does) && falls !== 'rain') return null;
  if (shy && falls === 'rain' && !isDry(last)) return null;
  return last;
}

/** What it is at then, as hub.js homeAt has it: { does, house }, or null: it is out there with one of its pastimes, or walks about. */
const busyOf = ({ does, house }) => (Object.hasOwn(IN_WEATHER, does) ? { does: IN_WEATHER[does], ...(house && { house }) } : house ? { does: INSIDE[does], house } : null);
/** The pose it has for that (mood.js), or null: that is what its place there says, or none. */
const poseOf = ({ does }) => MIND.POSES[does] || null;

/** What it says to itself of a [day] on which it did, in fixed sentences. */
const didOn = (turns, day) => turns.filter((x) => x.day === day && x.does).map(({ why, does, spot, house }) => `${BETWEEN[why].when} I ${DID[does]}${house ? `, ${ROOMS[house]}` : spot ? `, ${SPOTS[spot]}` : ''}.`);

module.exports = { MOST, EVERY_MS, HOLDS_MS, NEWS_MS, KEPT, SAY_MAX, INSIDE, isDoing, isReason, standOf, betweenOf, isStill, mayTurn, offersOf, pageOf, readAgain, lastOf, rightOn, holds, busyOf, poseOf, didOn };
