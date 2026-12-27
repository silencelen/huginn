'use strict';
/**
 * What its nature has to say in what it does all day. Chance deals, as everywhere (rng.js), and its nature (genome.js personality) lays its
 * weight on that: a bold one is out in the rain and jumps into the puddles, and a shy one stays under the oak; a curious one looks far, and a
 * content one takes a nap. What it has decided itself goes before all of that (mind.js, again.js).
 */

const { stream } = require('./rng');

const MINUTE = 60_000;

/** How much of each it has, from -2 to 2. */
const natureOf = ({ personality: p }) => ({ bold: 3 - p['bold-shy'], chatty: 3 - p['chatty-quiet'], tidy: 3 - p['tidy-messy'], warm: 3 - p['warm-prickly'], curious: 3 - p['curious-content'] });
const within = (least, v, most) => Math.min(most, Math.max(least, v));

// ---- in the rain ---------------------------------------------------------------------------------------------------------

/** It is at one thing for so long there. */
const SPELL_MS = 40 * MINUTE;
/** What that is, from the shyest to the boldest. With its umbrella it goes on with whatever it was at. */
const IN_RAIN = Object.freeze({ umbrella: [1, 2, 4, 5, 5], watches: [4, 4, 4, 2, 1], shelters: [5, 3, 1, 0, 0], splashes: [0, 0, 1, 3, 5] });

/**
 * What it does at [now] in a rain that began at [since]: 'splashes' in the puddles, by day, 'watches' at a window, for which there has to be
 * one, 'shelters' under the oak, or null: it is out with its umbrella.
 */
function inRain(seed, genome, { since, now, window = false, dark = false }) {
  const at = natureOf(genome).bold + 2;
  const all = Object.entries(IN_RAIN).filter(([what]) => (what === 'watches' ? window : what !== 'splashes' || !dark)).map(([what, by]) => [what, by[at]]);
  const what = stream(seed, 'rain', Math.floor(since / MINUTE), Math.floor((now - since) / SPELL_MS)).weighted(all);
  return what === 'umbrella' ? null : what;
}

/** Whether it would rather not be out in the rain at all. */
const isShy = (genome) => natureOf(genome).bold < 0;

/** It goes on the ice on one day of so many: the shy ones on fewer. [every]: how often there is any. */
const skatesEvery = (genome, every = 1) => every + Math.max(0, -natureOf(genome).bold);

// ---- in its free hours -----------------------------------------------------------------------------------------------------

/** For so much of its free time it does what it likes best (mind.js ways), and for so much of the rest something else. The curious stay with one thing for less of it. */
const SHARE = Object.freeze({ hatchling: 0.3, fledgling: 0.4, grown: 0.6, elder: 0.75 });
const ELSE = Object.freeze({ hatchling: 0.15, fledgling: 0.4, grown: 0.4, elder: 0.4 });
const CURIOUS = 0.06;
/** How much each pastime is like somebody of that nature. */
const SUITS = Object.freeze({
  reading: ({ chatty }) => 2 - chatty, spyglass: ({ curious, bold }) => 2 + curious + bold / 2, cooking: ({ warm }) => 2 + warm, mending: ({ tidy }) => 2 + tidy,
  humming: ({ chatty }) => 2 + chatty, painting: ({ tidy }) => 2 - tidy, watering: ({ tidy, warm }) => 1 + (tidy + warm) / 2, napping: ({ curious }) => 1.5 - curious * 0.6,
});
/** And which of them goes with what comes easily to it (genome.js proclivities): with most of all, and with now and then. */
const EASILY = Object.freeze({ words: 'reading', stories: 'reading', pictures: 'painting', music: 'humming', journeys: 'spyglass', stars: 'spyglass', collecting: 'watering', tinkering: 'mending' });
const [MAIN, MINOR] = [2, 1];
/** Nothing is so little like somebody that it never comes to that. */
const LEAST = 0.2;

/** How likely each pastime is for somebody with these genes, beside the others. */
function suits(genome) {
  const nature = natureOf(genome);
  const { main, minor } = genome.proclivities;
  return Object.fromEntries(Object.entries(SUITS).map(([what, by]) => [what, Math.max(LEAST, by(nature)) + (EASILY[main] === what ? MAIN : 0) + (EASILY[minor] === what ? MINOR : 0)]));
}

/** What cannot be done out there: nobody waters flowers in the rain, in the snow or in the dark, and there is nothing to be seen far away through any of it. [wet]: something falls. */
const notNow = ({ wet = false, white = false, dark = false, hazy = false }) => [...(wet || white || dark ? ['watering'] : []), ...(wet || hazy ? ['spyglass'] : []), ...(wet ? ['napping'] : [])];

/**
 * What it does in its free time, in the spell number [n] of that, or null: nothing, and it walks about. So it does until it knows what it likes
 * best (mind.js): a new one looks at everything.
 * @param m    who it is (state.js), with what it likes best
 * @param not  what cannot be done just now (notNow)
 */
function atLeisure(seed, m, n, { not = [] } = {}) {
  const best = m.ways.pastime;
  if (!best) return null;
  const r = stream(seed, 'pastime', m.generation, n);
  const { curious } = natureOf(m.genome);
  const { stage } = m.book;
  if (r.chance(SHARE[stage] - CURIOUS * curious) && !not.includes(best)) return best;
  if (!r.chance(ELSE[stage] + CURIOUS * curious)) return null;
  return r.weighted(Object.entries(suits(m.genome)).filter(([what]) => what !== best && !not.includes(what)));
}

/** What would be like it best, for all its life: for one that nobody can ask what it likes best (hub.js freeAt). */
const bestOf = (seed, m) => stream(seed, 'best', m.generation).weighted(Object.entries(suits(m.genome)));

/** After noon it lies down for a while on some days: how often says its nature, and the small ones do it more. */
const NAP = Object.freeze({ from: [12 * 60 + 30, 14 * 60 + 30], lasts: [35, 70], chance: 0.4, curious: -0.12, bold: -0.05, small: 0.3, within: [0.1, 0.9] });
function napOn(seed, m, day) {
  if (!m.ways.pastime) return null;
  const { curious, bold } = natureOf(m.genome);
  const r = stream(seed, 'nap', m.generation, day);
  if (!r.chance(within(NAP.within[0], NAP.chance + NAP.curious * curious + NAP.bold * bold + (m.book.stage === 'hatchling' ? NAP.small : 0), NAP.within[1]))) return null;
  const some = ([from, to]) => from + r.int(to - from + 1);
  const from = some(NAP.from);
  return [from, from + some(NAP.lasts)];
}
/** Whether it is at that in the [minute] of that day. */
const naps = (seed, m, { day, minute }) => { const nap = napOn(seed, m, day); return !!nap && minute >= nap[0] && minute < nap[1]; };

/** One that naps does not feel like playing. Where that is what it likes best it gets up for it all the same in so many of its naps: else it would hardly ever play. */
const UP_ANYWAY = 0.75;
const isKeen = (seed, m, n) => m.ways.pastime === 'napping' && stream(seed, 'keen', m.generation, n).chance(UP_ANYWAY);

module.exports = { SPELL_MS, SHARE, NAP, natureOf, inRain, isShy, skatesEvery, suits, notNow, atLeisure, bestOf, napOn, naps, isKeen };
