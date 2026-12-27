'use strict';
/**
 * What the family does together at home, beside its parties (calendar.js, state.js). On some evenings an old one comes down from its
 * nest and tells what there was in its time, out of its own diary; and on Sunday afternoons two of them play with the buddy in front
 * of the music hall. When that is, what is told and by whom, and what is in the clouds over its head meanwhile. No call is made for it.
 *
 * It goes on before the eyes of its person: an evening on which nobody looks is one like the others, and the story is told another time.
 * What has been told is kept (state.js told): { day: the last evening on which that was, by: whose
 * diary that was from, of: the days it has been about, the first first }.
 */

const H = require('./huginn');
const D = require('./days');
const { stream } = require('./rng');

const DAY = 24 * 3600_000;

// ---- a story of an evening ---------------------------------------------------------------------------------------------

/** Once it is dark, from that minute after midnight on, and until they go to bed. */
const EVENING = 19 * 60;
/** A story is told again after so many others, at the soonest. */
const AGAIN = 30;
/** So many of the days it was about are remembered. */
const TOLD_MOST = 400;

/** Whether the evening of [day] ('YYYY-MM-DD') is one on which an old one of the family with that [seed] tells something: one of four, and never the one on which Huginn looks in. */
function tellsOn(seed, day) {
  const n = Date.parse(`${day}T00:00:00Z`) / DAY;
  const four = Math.floor(n / H.EVERY);
  return n - four * H.EVERY === stream(seed, 'tells', four).pick(Array.from({ length: H.EVERY }, (_, i) => i).filter((i) => i !== H.turnOf(seed, four)));
}
/** Whether that can begin at that [minute] of the day. */
const isEvening = (minute) => minute >= EVENING;

/** What an entry of a diary has to tell: the story of a trip rather than the line of a day. */
const textOf = ({ line, story }) => [story, line].find(D.isSaid) || null;
/** Of a day on which something happened there is more to tell. */
const isMore = ({ kind, goes, story }) => ['special', 'stormy', 'busy'].includes(kind) || !!goes || !!story;

/**
 * What is told on the evening of [day], always the same for one: { by, of: the day it is about, text, clouds }, or null while there is nothing
 * to tell.
 * @param diaries  [[generation, entries]] of those who can tell something, each entry as in hub.js diariesOf
 * @param told     the days that were told about already, the first first
 */
function taleOf(seed, day, diaries, told = []) {
  const lately = new Set(told.slice(-AGAIN));
  const known = new Set(told);
  const all = (is) => diaries.map(([by, entries]) => [by, entries.filter((d) => textOf(d) && is(d.day))]).filter(([, some]) => some.length);
  // First what nobody has heard yet.
  const [fresh, old] = [all((of) => !known.has(of)), all((of) => !lately.has(of))];
  const from = fresh.length ? fresh : old;
  if (!from.length) return null;
  const r = stream(seed, 'tale', day);
  const [by, some] = r.pick(from);
  const more = some.filter(isMore);
  const d = r.pick(more.length && r.int(4) ? more : some);
  return { by, of: d.day, text: textOf(d), clouds: cloudsOf(d) };
}

/** What a word of it brings to mind (thoughts.js). */
const words = (all) => new RegExp(`\\b(${all.replaceAll(' ', '|')})\\b`);
const WORDS = Object.freeze(Object.entries({
  snowman: 'snow snowed snowy snowman snowflake snowflakes', umbrella: 'umbrella umbrellas', rain: 'rain rained rains raining rainy storm storms stormy thunder', moon: 'moon night nights asleep slept bed',
  star: 'star stars starry', sun: 'sun sunny sunshine sunlight summer warm morning', flower: 'flower flowers bloom bloomed blooms petal petals spring', tree: 'tree trees oak leaf leaves wood woods forest', egg: 'egg eggs hatched',
  heart: 'love loved hug hugs hugged friend friends pet petted pets glad happy', soup: 'soup stew supper dinner', cake: 'cake cakes party birthday', book: 'book books page pages poem poems read reading wrote write writing library',
  tune: 'tune tunes song songs sang sing singing music guitar hum hummed humming', painting: 'paint painted painting paintings picture pictures color colors colour colours drew', ship: 'ship ships boat boats sail sails sailed sea wave waves surfed',
  mountain: 'mountain mountains climb climbed hill hills ski skis skied', kite: 'kite kites wind windy', fish: 'fish fished fishing pond lake', lantern: 'lantern lanterns dark light lights', cookie: 'cookie cookies biscuit treat treats snack crumbs',
  sock: 'sock socks scarf cold', cheese: 'cheese mouse mice', home: 'home house houses roof door lookout',
}).map(([id, all]) => [id, words(all)]));
/** What there is to think of on a day of each kind, where the words say too little. */
const KINDS = Object.freeze({ special: ['cake', 'heart', 'star'], stormy: ['rain', 'umbrella', 'lantern'], busy: ['book', 'cookie', 'moon'], calm: ['sun', 'flower', 'home'], quiet: ['moon', 'soup', 'tree'] });
const CLOUDS = 3;
/** What is in the clouds over its head as it tells that: what the words name, in their order, and then what such a day was like. */
function cloudsOf(entry) {
  const text = textOf(entry).toLowerCase();
  const named = WORDS.map(([id, is]) => [id, text.search(is)]).filter(([, at]) => at >= 0).sort((a, b) => a[1] - b[1]).map(([id]) => id);
  return [...new Set([...named, ...(KINDS[entry.kind] || KINDS.calm)])].slice(0, CLOUDS);
}

/** What has been [told], with that one more on the evening of [day]: it was about the day [of], out of the diary of the generation [by]. */
const toldOn = (told, day, { by, of }) => ({ day, by, of: [...((told && told.of) || []).filter((d) => d !== of), of].slice(-TOLD_MOST) });
/** What the buddy has to say of the evening of [day] to itself: in fixed words, or nothing. */
const didOn = (told, day, nameOf) => (told && told.day === day ? [`This evening ${nameOf(told.by) || 'one of the old ones'} came down from the tree and told us a story out of its diary.`] : []);

// ---- music on Sundays --------------------------------------------------------------------------------------------------

/** In minutes after midnight, and as long as it is light. */
const MUSIC = Object.freeze([14 * 60, 17 * 60]);
/** What the old ones play, the youngest of them first. */
const PLAY = Object.freeze(['drum', 'horn']);
/** Whether they play at that hour: on a Sunday (0), by day. */
const isMusic = ({ weekday, minuteOfDay, dark }) => weekday === 0 && !dark && minuteOfDay >= MUSIC[0] && minuteOfDay < MUSIC[1];

module.exports = { EVENING, AGAIN, TOLD_MOST, MUSIC, PLAY, tellsOn, isEvening, taleOf, cloudsOf, toldOn, didOn, isMusic };
