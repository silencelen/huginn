'use strict';
// A buddy's genes: what it is made of, grown deterministically from a seed.
//
// Every server gets one seed when it is set up; the first buddy's genome is read
// off that seed, and each child's genome is read off a seed derived from its
// parent's (rng.childSeed), so a whole family can be replayed from one value.
//
// Looks are built from parts, not species: each slot (body, head, ears, ...)
// rolls a rarity tier and then a part of that tier from parts.json. A buddy's
// overall rarity is computed from all of its parts together: each tier is worth
// points, the points are summed, and the cut-offs between overall tiers are
// worked out exactly from the catalogue's own odds (see overallCutoffs) so that
// the overall tiers land near the same split as a single part's.
//
// The rest of the genome is character: five personality axes, a voice, two likes
// and a dislike (all things the buddy's feed can show it), and a main and minor
// proclivity. The soul (soul.js) turns these into words; nothing here is shown
// to a model directly.
//
// A part in parts.json has its `words`, with which the buddy tells of it in its
// soul, and a short `name` for its birth certificate (birth.js).

const crypto = require('node:crypto');
const CATALOGUE = require('./parts.json');
const { stream, childSeed, isSeed } = require('./rng');

const GENOME_VERSION = 1;
const SLOTS = Object.keys(CATALOGUE.slots);
const TIERS = CATALOGUE.tiers;

/** Personality axes: value 1 leans to the first word, 5 to the second, 3 is between. */
const AXES = ['bold-shy', 'chatty-quiet', 'tidy-messy', 'warm-prickly', 'curious-content'];
const AXIS_WEIGHTS = [[1, 1], [2, 2], [3, 3], [4, 2], [5, 1]];

const VOICES = ['plain', 'poetic', 'old-fashioned', 'terse', 'bubbly'];

/** Things a buddy can like or dislike. Each is something its feed or clock can show it. */
const LIKES = ['mornings', 'evenings', 'clear-skies', 'storms', 'green-tests', 'busy-days',
  'quiet-days', 'feasts', 'fresh-room', 'being-petted', 'new-sessions'];
// Long waits stand here twice: the second is in the place of what a buddy no longer minds, so that every other egg stays as it was.
const DISLIKES = ['storms', 'red-streaks', 'long-waits', 'long-waits', 'busy-days',
  'quiet-days', 'mornings', 'evenings', 'being-poked'];

/** Leanings, written loosely into the soul; the buddy decides what they mean for its works. */
const PROCLIVITIES = ['words', 'pictures', 'music', 'journeys', 'collecting', 'stories', 'stars', 'tinkering'];

const SHIMMER_ODDS = 0.01;
const SHIMMER_ODDS_FROM_SHIMMERING_PARENT = 0.1;

// --- catalogue -----------------------------------------------------------------

/** The parts of one slot at one tier. */
function partsAt(slot, tier) {
  return CATALOGUE.slots[slot].filter((p) => p.tier === tier);
}

/** A catalogue entry by slot and id, or null. */
function partById(slot, id) {
  return (CATALOGUE.slots[slot] || []).find((p) => p.id === id) || null;
}

/**
 * Problems with a catalogue, as strings (empty when it is usable). Every slot must
 * offer every tier, or a roll could land on a tier with nothing in it.
 */
function catalogueProblems(cat = CATALOGUE) {
  const out = [];
  if (cat.tiers.length !== cat.tierWeights.length || cat.tiers.length !== cat.tierPoints.length) {
    out.push('tiers, tierWeights and tierPoints differ in length');
  }
  for (const [slot, parts] of Object.entries(cat.slots)) {
    const ids = new Set();
    for (const p of parts) {
      if (ids.has(p.id)) out.push(`${slot}: duplicate id ${p.id}`);
      ids.add(p.id);
      if (!cat.tiers.includes(p.tier)) out.push(`${slot}/${p.id}: unknown tier ${p.tier}`);
      if (typeof p.words !== 'string') out.push(`${slot}/${p.id}: words must be a string`);
      if (typeof p.name !== 'string' || !p.name) out.push(`${slot}/${p.id}: a part needs a name`);
    }
    for (const t of cat.tiers) {
      if (!parts.some((p) => p.tier === t)) out.push(`${slot}: no ${t} part`);
    }
  }
  return out;
}

// --- rarity ----------------------------------------------------------------------

/**
 * The exact distribution of a buddy's total points, from the catalogue's odds:
 * a map from score to probability. Every slot rolls its tier independently with
 * tierWeights, so the total is a sum of identical independent draws.
 */
function scoreDistribution(cat = CATALOGUE) {
  const total = cat.tierWeights.reduce((a, b) => a + b, 0);
  const one = cat.tierPoints.map((pts, i) => [pts, cat.tierWeights[i] / total]);
  let dist = new Map([[0, 1]]);
  for (let s = 0; s < Object.keys(cat.slots).length; s++) {
    const nextDist = new Map();
    for (const [score, p] of dist) {
      for (const [pts, q] of one) nextDist.set(score + pts, (nextDist.get(score + pts) || 0) + p * q);
    }
    dist = nextDist;
  }
  return dist;
}

/**
 * Cut-off scores for the overall tiers above common: [uncommon, rare, epic, legendary].
 * Each is the lowest score whose chance of being reached or beaten is no more than
 * that tier's share counted from the top (legendary 1%, epic and up 5%, ...).
 */
function overallCutoffs(cat = CATALOGUE) {
  const dist = scoreDistribution(cat);
  const total = cat.tierWeights.reduce((a, b) => a + b, 0);
  const scores = [...dist.keys()].sort((a, b) => a - b);
  const tailAt = (s) => scores.filter((x) => x >= s).reduce((acc, x) => acc + dist.get(x), 0);
  const cutoffs = [];
  for (let t = 1; t < cat.tiers.length; t++) {
    // Share of buddies that should be tier t or better.
    const share = cat.tierWeights.slice(t).reduce((a, b) => a + b, 0) / total;
    const s = scores.find((x) => tailAt(x) <= share + 1e-12);
    cutoffs.push(s === undefined ? Infinity : s);
  }
  return cutoffs;
}

const CUTOFFS = overallCutoffs();

/** A genome's total points and overall tier. */
function rarityOf(genome) {
  let score = 0;
  for (const slot of SLOTS) score += CATALOGUE.tierPoints[TIERS.indexOf(genome.parts[slot].tier)];
  let tier = TIERS[0];
  CUTOFFS.forEach((cut, i) => { if (score >= cut) tier = TIERS[i + 1]; });
  return { score, tier };
}

// --- names -----------------------------------------------------------------------

const ONSETS = ['b', 'br', 'd', 'f', 'fl', 'g', 'gr', 'h', 'k', 'l', 'm', 'n', 'p', 'r', 's', 'sk', 't', 'th', 'v', 'w'];
const VOWELS = ['a', 'e', 'i', 'o', 'u', 'ai', 'ei', 'au', 'y'];
const CODAS = ['', '', '', 'n', 'r', 'l', 's', 'm', 'k', 'th', 'nd', 'rn'];

/**
 * Words the syllables can happen to make that nobody's buddy should be called, as the
 * first ten digits of their SHA-1, so that they are not spelt out in this file.
 */
const UNFIT = new Set([
  '035217a2f5 0355aef412 0dfd8fb5f3 123bd60a9c 1c4385eb3b 1f956b5138 201d12fe92 20ec32d6b4',
  '22bf5d4a65 24920ee62c 24e63e929e 274f009ae5 2871591e64 2b9662b25c 2f95e91737 3009203a1f',
  '33f48d5a98 36a6aa02ce 3844f1150f 3b1c693933 3e83b13d99 418b1746c7 442ed28540 4443941bb2',
  '4d6bc77ca3 513d749463 5310cd7fe2 543f1c2dfe 55d3893c8c 5a6b3a57b2 5cac0fab0b 63aef6ff8e',
  '63fc039f39 663f24f08f 6a3578663c 71bcdde688 737de76734 7ca27eed38 7fd86b25e0 84346135c7',
  '867268472c 86ab75245d 890a4f0ecc 8d20fe7a98 8f595011a3 91c10614a3 921f208a40 931b7ce154',
  '93b91a0107 93e01ce99d 96fa6f5afa 9712514327 a21d36450a a37eb9bc99 a82b1fcf48 aebfb28cff',
  'b2175f52a8 b568f93c7d becb7b3fbe c22d4a0c96 c71230fc13 c73277bb8a c976720ffb cee2f0490b',
  'cffc644bc5 d4c6243db8 d64a57b064 d64c7a3ac9 d76b1635e1 da9a291851 dae5f466fe dcb19ff840',
  'dd48bac63c e06ac922fa e25c8f72bd e7ded91986 e8adcbdfd9 ebbe2e8ed1 f0b5bcedce f1358a0772',
  'f548f002d7 f7e79ca8eb',
].join(' ').split(' '));

/** Whether a name is one of those words, or holds one of four letters or more. */
function unfit(name) {
  const s = name.toLowerCase();
  const bad = (w) => UNFIT.has(crypto.createHash('sha1').update(w).digest('hex').slice(0, 10));
  if (bad(s)) return true;
  for (let from = 0; from + 4 <= s.length; from++) for (let to = from + 4; to <= s.length; to++) if (bad(s.slice(from, to))) return true;
  return false;
}

/** A pronounceable name, rolled again while it is an unfit one. */
function nameFrom(r) {
  let name = rollName(r);
  while (unfit(name)) name = rollName(r);
  return name;
}

/** Two syllables, sometimes three. */
function rollName(r) {
  const syllables = r.chance(0.2) ? 3 : 2;
  let name = '';
  for (let i = 0; i < syllables; i++) {
    name += (i === 0 || r.chance(0.7) ? r.pick(ONSETS) : '') + r.pick(VOWELS) + (i === syllables - 1 ? r.pick(CODAS) : '');
  }
  return name.charAt(0).toUpperCase() + name.slice(1);
}

// --- rolling ---------------------------------------------------------------------

function rollTier(r) {
  return r.weighted(TIERS.map((t, i) => [t, CATALOGUE.tierWeights[i]]));
}

function rollPart(r, slot, tier) {
  const p = r.pick(partsAt(slot, tier));
  return { id: p.id, tier: p.tier };
}

/**
 * In how many of a hundred first ones that very part of [slot] is the one that is rolled, for a part of that [tier]: its tier has to be
 * rolled, and then it among the others of that tier there, as rollPart does it. With two decimals.
 */
function chanceOf(slot, tier) {
  const { tierWeights } = CATALOGUE;
  const share = tierWeights[TIERS.indexOf(tier)] / tierWeights.reduce((a, b) => a + b, 0);
  return Math.round((10_000 * share) / partsAt(slot, tier).length) / 100;
}

function rollAxis(r) { return r.weighted(AXIS_WEIGHTS); }

function pickDistinct(r, list, exclude) {
  const options = list.filter((x) => !exclude.includes(x));
  return r.pick(options);
}

/** The genome of a first-generation buddy, read off its server's seed. */
function genomeFromSeed(seed) {
  const r = stream(seed, 'genome', GENOME_VERSION);
  const parts = {};
  for (const slot of SLOTS) parts[slot] = rollPart(r, slot, rollTier(r));
  const personality = {};
  for (const axis of AXES) personality[axis] = rollAxis(r);
  const voice = r.pick(VOICES);
  const like1 = r.pick(LIKES);
  const like2 = pickDistinct(r, LIKES, [like1]);
  const dislike = pickDistinct(r, DISLIKES, [like1, like2]);
  const main = r.pick(PROCLIVITIES);
  const minor = pickDistinct(r, PROCLIVITIES, [main]);
  const shimmer = r.chance(SHIMMER_ODDS);
  const name = nameFrom(stream(seed, 'name', GENOME_VERSION));
  return {
    version: GENOME_VERSION, catalogueVersion: CATALOGUE.version,
    seed, generation: 1, parentSeed: null,
    name, parts, personality, voice, likes: [like1, like2], dislike,
    proclivities: { main, minor }, shimmer,
  };
}

/**
 * The genome of a buddy's child. It keeps its parent's parts except one or two
 * that mutate (a different part, sometimes a tier up or down), drifts each
 * personality axis by at most one, and usually keeps the voice, one like and the
 * main leaning. It gets a name of its own.
 */
function childGenome(parent) {
  const generation = parent.generation + 1;
  const seed = childSeed(parent.seed, generation);
  const r = stream(seed, 'mutate', GENOME_VERSION);

  const parts = {};
  for (const slot of SLOTS) parts[slot] = { ...parent.parts[slot] };
  const mutating = [];
  const count = r.chance(0.5) ? 1 : 2;
  while (mutating.length < count) {
    const slot = r.pick(SLOTS);
    if (!mutating.includes(slot)) mutating.push(slot);
  }
  for (const slot of mutating) {
    const was = parts[slot];
    const delta = r.weighted([[-1, 0.3], [0, 0.4], [1, 0.3]]);
    const tierIdx = Math.max(0, Math.min(TIERS.length - 1, TIERS.indexOf(was.tier) + delta));
    // Another part of that tier, or of the nearest tier that has another.
    const others = CATALOGUE.slots[slot].filter((p) => p.id !== was.id);
    const far = (p) => Math.abs(TIERS.indexOf(p.tier) - tierIdx);
    const nearest = Math.min(...others.map(far));
    const chosen = r.pick(others.filter((p) => far(p) === nearest));
    parts[slot] = { id: chosen.id, tier: chosen.tier };
  }

  const personality = {};
  for (const axis of AXES) {
    const drift = r.weighted([[-1, 0.25], [0, 0.5], [1, 0.25]]);
    personality[axis] = Math.max(1, Math.min(5, parent.personality[axis] + drift));
  }
  const voice = r.chance(0.8) ? parent.voice : r.pick(VOICES);
  const keptLike = parent.likes[r.int(2)];
  const newLike = pickDistinct(r, LIKES, [keptLike]);
  const likes = [keptLike, newLike];
  const dislike = r.chance(0.5) && !likes.includes(parent.dislike)
    ? parent.dislike
    : pickDistinct(r, DISLIKES, likes);
  let main;
  if (r.chance(0.6)) main = parent.proclivities.main;
  else if (r.chance(0.5)) main = parent.proclivities.minor;
  else main = r.pick(PROCLIVITIES);
  const minor = r.chance(0.5) && parent.proclivities.minor !== main
    ? parent.proclivities.minor
    : pickDistinct(r, PROCLIVITIES, [main]);
  const shimmer = r.chance(parent.shimmer ? SHIMMER_ODDS_FROM_SHIMMERING_PARENT : SHIMMER_ODDS);

  return {
    version: GENOME_VERSION, catalogueVersion: CATALOGUE.version,
    seed, generation, parentSeed: parent.seed,
    name: nameFrom(stream(seed, 'name', GENOME_VERSION)),
    parts, personality, voice, likes, dislike,
    proclivities: { main, minor }, shimmer,
    mutated: mutating,
  };
}

const isObj = (v) => !!v && typeof v === 'object' && !Array.isArray(v);

/**
 * A genome read back from disk, made whole. Each part that is missing, or that the
 * catalogue does not have (any more), and each trait that is not one, is taken from
 * [grown], the same buddy grown again from its seed. What is sound stays as it was.
 * @returns {{ genome, mended: string[] }}
 */
function mend(genome, grown) {
  const g = isObj(genome) ? genome : {};
  const mended = [];
  const keep = (name, ok) => { if (ok) return g[name]; mended.push(name); return grown[name]; };
  const parts = {};
  for (const slot of SLOTS) {
    const p = partById(slot, isObj(g.parts) && isObj(g.parts[slot]) ? g.parts[slot].id : null);
    if (p) parts[slot] = { id: p.id, tier: p.tier };
    else { parts[slot] = { ...grown.parts[slot] }; mended.push(slot); }
  }
  const all = (list, from) => Array.isArray(list) && list.every((x) => from.includes(x));
  return {
    mended,
    genome: {
      ...grown,
      ...(all(g.mutated, SLOTS) ? { mutated: g.mutated } : {}),
      seed: keep('seed', isSeed(g.seed)),
      parentSeed: isSeed(g.parentSeed) ? g.parentSeed : grown.parentSeed,
      name: keep('name', typeof g.name === 'string' && !!g.name),
      parts,
      personality: keep('personality', isObj(g.personality) && AXES.every((a) => Number.isInteger(g.personality[a]) && g.personality[a] >= 1 && g.personality[a] <= 5)),
      voice: keep('voice', VOICES.includes(g.voice)),
      likes: keep('likes', all(g.likes, LIKES) && g.likes.length === 2),
      dislike: keep('dislike', DISLIKES.includes(g.dislike)),
      proclivities: keep('proclivities', isObj(g.proclivities) && all([g.proclivities.main, g.proclivities.minor], PROCLIVITIES)),
      shimmer: typeof g.shimmer === 'boolean' ? g.shimmer : grown.shimmer,
    },
  };
}

module.exports = {
  GENOME_VERSION, SLOTS, TIERS, AXES, VOICES, LIKES, DISLIKES, PROCLIVITIES,
  SHIMMER_ODDS, SHIMMER_ODDS_FROM_SHIMMERING_PARENT,
  CATALOGUE, partById, partsAt, catalogueProblems,
  scoreDistribution, overallCutoffs, rarityOf, chanceOf,
  genomeFromSeed, childGenome, nameFrom, unfit, mend,
};
