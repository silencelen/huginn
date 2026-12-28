'use strict';
/**
 * What the birth certificate of one of the family says: who hatched there, how rare it is, what it is made of and
 * whom in its family it has that from, and what it is like.
 *
 * It is read off somebody who has hatched, and never off an egg: what a child will be is settled by its parent's seed
 * long before it hatches, and stays a surprise until then. So whoever asks here hands over one of the family (state.js),
 * where a child is from its first moment on, and nothing here grows a genome or looks at a seed.
 *
 * The buddy itself knows none of this: that it is rare, or what it has from whom, is for its person. None of it goes
 * into its soul or into anything it is told (soul.js, feed.js).
 */

const G = require('./genome');
const { THING_WORDS } = require('./soul');

/**
 * What it loves and does not like of the work here, for its person. The buddy only hears of that from a raven, and has words of its
 * own for it, which would be a riddle on a certificate.
 */
const WORK_WORDS = Object.freeze({
  'green-tests': 'tests that pass', 'busy-days': 'busy days', 'new-sessions': 'new sessions', 'red-streaks': 'tests that fail again and again', compactions: 'conversations that grow too long',
});

/** What it is drawn to, after "drawn to ...". */
const LEANINGS = Object.freeze({
  words: 'words', pictures: 'pictures', music: 'music', journeys: 'faraway places', collecting: 'small things to keep', stories: 'stories', stars: 'the stars', tinkering: 'how things work',
});

const thing = (id) => ({ id, name: WORK_WORDS[id] || THING_WORDS[id] || id });
const leaning = (id) => ({ id, name: LEANINGS[id] || id });

/**
 * Whom in its family it has the part in [slot] from: its parent, or else the last one before that who had it, and nobody where it is new
 * among them. What each of them had is compared, and not what changed as it was laid: that is new to its parent, and an earlier one may
 * have had it.
 * @param earlier  whoever was there before it, the eldest first
 */
function fromOf(genome, earlier, slot) {
  const last = earlier.findLast((m) => m.genome.parts[slot].id === genome.parts[slot].id);
  if (!last) return { from: 'new', earlier: null };
  return last === earlier.at(-1) ? { from: 'parent', earlier: null } : { from: 'earlier', earlier: { generation: last.generation, name: last.name } };
}

const UNKNOWN = Object.freeze({ from: null, earlier: null });

/**
 * The certificate of [m], one of the family who has hatched.
 * @param o.family  all of them, the eldest first: only whoever was there before [m] matters to it
 * @param o.day     the day it hatched on, as "2026-12-27"
 * @returns {{ generation, name, day, rarity, shimmer, parts, traits, likes, dislike, leanings, parent }}
 *   parts   one for each slot: { slot, id, tier, name, from, earlier, odds }. `from` is 'parent', 'earlier' or 'new', and null for the first
 *           of a family, whose parts were rolled: only those have `odds`, the chance of that very part in a hundred. `earlier` is the
 *           { generation, name } of the last one who had it before its parent did not
 *   traits  { axis, value }: 1 leans to the first word of the axis, 5 to the second, 3 is between
 */
function birthOf(m, { family = [], day = null } = {}) {
  const { genome } = m;
  const first = m.generation === 1;
  const earlier = family.filter((o) => o.generation < m.generation);
  const parent = earlier.at(-1);
  return {
    generation: m.generation,
    name: m.name,
    day,
    rarity: G.rarityOf(genome).tier,
    shimmer: !!genome.shimmer,
    parts: G.SLOTS.map((slot) => {
      const { id, tier } = genome.parts[slot];
      return { slot, id, tier, name: G.partById(slot, id).name, ...(parent ? fromOf(genome, earlier, slot) : UNKNOWN), odds: first ? G.chanceOf(slot, tier) : null };
    }),
    traits: G.AXES.map((axis) => ({ axis, value: genome.personality[axis] })),
    likes: genome.likes.map(thing),
    dislike: thing(genome.dislike),
    leanings: { main: leaning(genome.proclivities.main), minor: leaning(genome.proclivities.minor) },
    parent: parent ? { generation: parent.generation, name: parent.name } : null,
  };
}

module.exports = { LEANINGS, WORK_WORDS, birthOf };
