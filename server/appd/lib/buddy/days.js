'use strict';
/**
 * The days of its life: for each a few counts out of its feed, and once it is over what kind of day it was. The garden
 * grows a flower for every one of them, in the colour of its kind.
 *
 * A record: { day: 'YYYY-MM-DD' as its person has it, bed: which place of the garden's its flower stands in, kind: one
 * of KINDS, or null while the day goes on, line: what was written in the diary about it, '' for nothing, and not there while
 * the day has not been thought over (mind.js), by: the generation that wrote that, goes: { to, why } when it made up its mind
 * that evening to go on a trip (outing.js), story: what it told at home that day of the last one, and those of the COUNTS that
 * are not nothing }.
 *
 * Of a day long ago only an entry in the diary is left: { day, kind }, and what there is of line, by, goes and story.
 */

const { isLand } = require('./outing');

/** What a day can have been: a special one, or with a feast in it or a birth, one with trouble, much work, some, or next to none. */
const KINDS = Object.freeze(['special', 'stormy', 'busy', 'calm', 'quiet']);
/**
 * What is counted: turns that ended, sessions that began, projects that are over, test runs that failed, and how often some passed that had
 * failed; how often its person came by, how often of that early in the morning and in the evening, and for how many five
 * minutes at night; pets, how often they threw it the ball, found it at hide and seek, and picked it up, and treats they
 * gave it; what was made; minutes of a storm, of fog by day, of rain and of snow by day, and of sleep by day, when nothing is left on its account;
 * feasts and births. And of what they did with it out on a trip: how often they flew its kite, roasted something, skipped
 * stones and looked for treasure, how often the best of the stones hopped, and how many of the sweets were golden, and burnt.
 */
const COUNTS = Object.freeze(['turns', 'sessions', 'projects', 'reds', 'mends', 'visits', 'early', 'evening', 'late', 'pets', 'balls', 'finds', 'lifts', 'fed', 'works', 'storm', 'fog', 'rain', 'snow', 'slept', 'feasts', 'births', 'kites', 'roasts', 'stones', 'digs', 'hops', 'golden', 'burnt']);
/** Of these a day has the most there has been at once, and not all of them together. */
const MOST = Object.freeze(['hops']);
/** What there is of [what] with [n] more of it. */
const more = (what, is = 0, n = 1) => (MOST.includes(what) ? Math.max(is, n) : is + n);
/** So many days are kept. */
const KEEP = 400;
/** What is much and what is little goes by the days before it, or by this while there are not enough of them. */
const USUAL_FROM = 14;
const USUAL_LEAST = 4;
const USUAL_TURNS = 40;
const MUCH = 1.5;
const LITTLE = 0.3;
/** A long day has so many times as many turns as a usual one, and no fewer than this. */
const LONG = 2.5;
const LONG_LEAST = 60;
/** A day has so many hours in which something is done. */
const WAKING_HOURS = 16;
/** Fewer turns than this in an hour are not much anywhere. */
const BUSY_LEAST = 3;
/** So many minutes of storm make it a stormy day. */
const STORMY_MINUTES = 20;
const DAY = 24 * 3600_000;

/** Whether [v] is a day there is, such as '2026-12-23'. */
const isDay = (v) => {
  if (typeof v !== 'string' || !/^\d{4}-\d\d-\d\d$/.test(v)) return false;
  const at = Date.parse(`${v}T00:00:00Z`);
  return Number.isFinite(at) && new Date(at).toISOString().startsWith(v);
};
const isKind = (v) => v === null || KINDS.includes(v);
/** Whether [v] is a record as this file writes them. */
const sound = (v) => !!v && typeof v === 'object' && isDay(v.day) && Number.isInteger(v.bed) && v.bed >= 0 && isKind(v.kind);
/** Of a record only what this file knows. */
const clean = (v) => ({
  day: v.day, bed: v.bed, kind: v.kind, ...(typeof v.line === 'string' && { line: v.line }), ...(Number.isInteger(v.by) && { by: v.by }),
  ...(v.goes && isLand(v.goes.to) && { goes: { to: v.goes.to, why: typeof v.goes.why === 'string' ? v.goes.why : null } }), ...(typeof v.story === 'string' && v.story && { story: v.story }),
  ...Object.fromEntries(COUNTS.filter((k) => Number.isFinite(v[k]) && v[k] > 0).map((k) => [k, v[k]])),
});

/** Whether there is anything in [text] that somebody could read. */
const isSaid = (text) => typeof text === 'string' && /[\p{L}\p{N}\p{P}\p{S}]/u.test(text);
/** Whether something is written in the diary on that day: a line about it, that it goes on a trip, or the story of one. */
const isWritten = ({ line, goes, story }) => isSaid(line) || !!goes || isSaid(story);

/** The entry in the diary for the day [d]. */
const entryOf = ({ day, kind, line, by, goes, story }) => ({ day, kind, ...(line && { line }), ...(by && { by }), ...(goes && { goes }), ...(story && { story }) });
const isText = (v) => typeof v === 'string';
const isTrip = (v) => !!v && isLand(v.to) && (v.why === null || isText(v.why));
const orNone = (is) => (v) => v === undefined || is(v);
/** Whether [v] is one, and all of it is sound. */
const isEntry = (v) => !!v && typeof v === 'object' && isDay(v.day) && isKind(v.kind) && isWritten(v)
  && orNone(isText)(v.line) && orNone(Number.isInteger)(v.by) && orNone(isTrip)(v.goes) && orNone(isText)(v.story);
/** All of these, the first first, and each day once: where both have it, as it is in [later]. */
const joined = (days, later = []) => [...new Map([...days, ...later].map((d) => [d.day, d])).values()].sort((a, b) => (a.day < b.day ? -1 : 1));

/** Of [days] those before the last ones. */
const before = (days) => days.slice(0, -KEEP);
/** Of [days] the last ones, and of those before them the ones on which something is written: they stay until that is in a file of its own (hub.js). */
const kept = (days) => [...before(days).filter(isWritten), ...days.slice(-KEEP)];

/** How many turns are usual for a day, by those there were [before] it. */
function usualTurns(before) {
  const some = before.slice(-USUAL_FROM).map((d) => d.turns || 0).filter((n) => n > 0).sort((a, b) => a - b);
  return some.length < USUAL_LEAST ? USUAL_TURNS : some[some.length >> 1];
}

/** What kind of day [d] was, with the days [before] it. A [special] one is that whatever happened. */
function kindOf(d, before, special = false) {
  if (special || d.births || d.feasts) return 'special';
  if (d.storm >= STORMY_MINUTES) return 'stormy';
  return muchOf(d, before) || 'calm';
}

/** How much has got done on the day [d] so far, beside a usual one: 'busy', 'quiet', or like most (''). */
function muchOf(d, before) {
  const share = (d.turns || 0) / usualTurns(before);
  return share >= MUCH ? 'busy' : share <= LITTLE ? 'quiet' : '';
}

/** Whether so much more has got done on the day [d] than on a usual one that it was a long day. As long as nobody knows what is usual, none is. */
const isLong = (d, before) => before.slice(-USUAL_FROM).filter(({ turns }) => turns > 0).length >= USUAL_LEAST && (d.turns || 0) >= Math.max(LONG_LEAST, LONG * usualTurns(before));

/** Whether an hour with so many [turns] is a 'busy' one, a 'slow' one, or one like most (''), going by the days so far. */
function hourOf(turns, days) {
  const usual = usualTurns(days) / WAKING_HOURS;
  return turns >= Math.max(BUSY_LEAST, usual * MUCH) ? 'busy' : turns <= usual * LITTLE ? 'slow' : '';
}

/** Whether [d] is a day that has not come yet, nor can have come anywhere, while it is [day] here: a clock that was wrong began it. */
const ahead = (d, day) => Date.parse(d.day) - Date.parse(day) > DAY;

/**
 * Of [days] those there have been by [day]. The others are kept all the same: it may be the clock of today that is wrong,
 * and then they are all its life.
 */
const upTo = (days, day) => days.filter((d) => !ahead(d, day));

/**
 * [counts] put to the day [day], which has a record from its first moment on. Every day before it is over and gets its
 * kind. [day] itself goes on, also when it was over already: by a clock that was ahead, or before a journey west.
 * @param o.bed  (taken) => the place its flower gets, of those that are not [taken]; null: there is none left, and the
 *               flower of the longest ago gives its own up
 * @param o.special  (day) => whether that is one of the special days (calendar.js)
 * @returns a new list, or the same when that changes nothing
 */
function put(days, day, counts, { bed, special = () => false }) {
  const there = days.filter((d) => d.kind !== null || !ahead(d, day));
  const out = there.map((d, i) => {
    if (d.day === day) return d.kind === null ? d : { ...d, kind: null };
    return d.kind !== null || d.day > day ? d : { ...d, kind: kindOf(d, there.slice(0, i), special(d.day)) };
  });
  const some = Object.entries(counts).filter(([k, n]) => COUNTS.includes(k) && n > 0);
  let at = out.findIndex((d) => d.day >= day);
  if (at < 0) at = out.length;
  if (!out[at] || out[at].day !== day) {
    const shown = blooming(out);
    const free = bed(new Set(shown.map((d) => d.bed)));
    out.splice(at, 0, { day, bed: free === null ? shown[0].bed : free, kind: null });
  } else if (!some.length) return out.length === days.length && out.every((d, i) => d === days[i]) ? days : out;
  out[at] = { ...out[at] };
  for (const [k, n] of some) out[at][k] = Math.round(more(k, out[at][k], n) * 10) / 10;
  return kept(out);
}

/** Those whose flower is there still: of two in one place the later. The one of the longest ago first. */
function blooming(days) {
  const taken = new Set();
  const out = [];
  for (const d of days.toReversed()) if (!taken.has(d.bed)) { taken.add(d.bed); out.push(d); }
  return out.reverse();
}

module.exports = { KINDS, COUNTS, KEEP, STORMY_MINUTES, isDay, sound, clean, isSaid, isWritten, entryOf, isEntry, joined, before, kept, kindOf, muchOf, isLong, hourOf, more, put, upTo, blooming };
