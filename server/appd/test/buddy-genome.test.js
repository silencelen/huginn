'use strict';
// A buddy's genes: the same seed must always grow the same buddy, every slot must
// be able to land on every tier, the overall rarity must split like the per-part
// odds, and a child must differ from its parent only a little.

const { test } = require('node:test');
const assert = require('node:assert');
const G = require('../lib/buddy/genome');
const { stream, childSeed } = require('../lib/buddy/rng');

const SEED = 'a'.repeat(64);
const seeds = (n) => Array.from({ length: n }, (_, i) => `seed-${i}`);

test('the catalogue is usable: every slot offers every tier, no duplicate ids', () => {
  assert.deepStrictEqual(G.catalogueProblems(), []);
});

test('catalogueProblems names a slot that lacks a tier', () => {
  const cat = JSON.parse(JSON.stringify(G.CATALOGUE));
  cat.slots.tail = cat.slots.tail.filter((p) => p.tier !== 'legendary');
  assert.ok(G.catalogueProblems(cat).includes('tail: no legendary part'));
});

test('the same seed grows the same buddy; different seeds differ', () => {
  assert.deepStrictEqual(G.genomeFromSeed(SEED), G.genomeFromSeed(SEED));
  const a = G.genomeFromSeed('one'), b = G.genomeFromSeed('two');
  assert.notDeepStrictEqual(a, b);
});

test('a random stream is deterministic per seed and label, and labels are independent', () => {
  const x = stream('s', 'genome'), y = stream('s', 'genome'), z = stream('s', 'soul');
  const xs = [x.next(), x.next(), x.next()];
  assert.deepStrictEqual(xs, [y.next(), y.next(), y.next()]);
  assert.notDeepStrictEqual(xs, [z.next(), z.next(), z.next()]);
  for (const v of xs) assert.ok(v >= 0 && v < 1);
});

test('a genome has every slot, five axes in 1-5, two distinct likes and a separate dislike', () => {
  for (const s of seeds(200)) {
    const g = G.genomeFromSeed(s);
    assert.deepStrictEqual(Object.keys(g.parts), G.SLOTS);
    for (const slot of G.SLOTS) assert.ok(G.partById(slot, g.parts[slot].id), `${slot} part exists`);
    for (const axis of G.AXES) assert.ok(g.personality[axis] >= 1 && g.personality[axis] <= 5);
    assert.notStrictEqual(g.likes[0], g.likes[1]);
    assert.ok(!g.likes.includes(g.dislike));
    assert.notStrictEqual(g.proclivities.main, g.proclivities.minor);
    assert.match(g.name, /^[A-Z][a-z]{2,13}$/);
    assert.strictEqual(g.generation, 1);
  }
});

test('part tiers come up roughly at the catalogue odds', () => {
  const counts = Object.fromEntries(G.TIERS.map((t) => [t, 0]));
  let n = 0;
  for (const s of seeds(3000)) {
    const g = G.genomeFromSeed(s);
    for (const slot of G.SLOTS) { counts[g.parts[slot].tier]++; n++; }
  }
  const share = (t) => counts[t] / n;
  assert.ok(Math.abs(share('common') - 0.60) < 0.03, `common ${share('common')}`);
  assert.ok(Math.abs(share('uncommon') - 0.25) < 0.03, `uncommon ${share('uncommon')}`);
  assert.ok(Math.abs(share('rare') - 0.10) < 0.02, `rare ${share('rare')}`);
  assert.ok(counts.legendary > 0, 'legendary parts do appear');
});

test('overall cut-offs: the exact chance of each overall tier is at most its share', () => {
  const dist = G.scoreDistribution();
  const cut = G.overallCutoffs();
  assert.strictEqual(cut.length, 4);
  for (let i = 1; i < cut.length; i++) assert.ok(cut[i] > cut[i - 1], 'cut-offs rise');
  const tail = (s) => [...dist].filter(([x]) => x >= s).reduce((a, [, p]) => a + p, 0);
  const shares = [0.40, 0.15, 0.05, 0.01];
  cut.forEach((c, i) => {
    assert.ok(tail(c) <= shares[i] + 1e-9, `tier ${i + 1} chance ${tail(c)} <= ${shares[i]}`);
    assert.ok(tail(c) > shares[i] / 4, `tier ${i + 1} is not vanishingly rare (${tail(c)})`);
  });
});

test('rarityOf: all-common is common; all-legendary is legendary', () => {
  const g = G.genomeFromSeed(SEED);
  const set = (tier) => ({ ...g, parts: Object.fromEntries(G.SLOTS.map((s) => [s, { id: G.partsAt(s, tier)[0].id, tier }])) });
  assert.deepStrictEqual(G.rarityOf(set('common')), { score: G.SLOTS.length, tier: 'common' });
  assert.strictEqual(G.rarityOf(set('legendary')).tier, 'legendary');
});

test('a child: new seed and name, generation + 1, one or two parts mutated by at most one tier', () => {
  for (const s of seeds(300)) {
    const p = G.genomeFromSeed(s);
    const c = G.childGenome(p);
    assert.strictEqual(c.generation, 2);
    assert.strictEqual(c.parentSeed, p.seed);
    assert.strictEqual(c.seed, childSeed(p.seed, 2));
    assert.ok(c.mutated.length === 1 || c.mutated.length === 2);
    for (const slot of G.SLOTS) {
      if (!c.mutated.includes(slot)) { assert.deepStrictEqual(c.parts[slot], p.parts[slot]); continue; }
      assert.notStrictEqual(c.parts[slot].id, p.parts[slot].id, `${slot} is said to have mutated, so it has`);
      assert.deepStrictEqual(c.parts[slot], (({ id, tier }) => ({ id, tier }))(G.partById(slot, c.parts[slot].id)));
      const d = Math.abs(G.TIERS.indexOf(c.parts[slot].tier) - G.TIERS.indexOf(p.parts[slot].tier));
      // One tier at most, or one more where the tier it landed on has no other part.
      const alone = G.TIERS.some((t) => G.partsAt(slot, t).every((x) => x.id === p.parts[slot].id));
      assert.ok(d <= (alone ? 2 : 1), `${slot} moved ${d} tiers`);
    }
    for (const axis of G.AXES) assert.ok(Math.abs(c.personality[axis] - p.personality[axis]) <= 1);
    assert.ok(c.likes.includes(p.likes[0]) || c.likes.includes(p.likes[1]), 'keeps one of its parent\'s likes');
    assert.ok(!c.likes.includes(c.dislike));
    assert.notStrictEqual(c.proclivities.main, c.proclivities.minor);
  }
});

test('no roll gives a name that is an insult, and the check looks inside a name too', () => {
  for (let i = 0; i < 20_000; i++) { const name = G.nameFrom(stream(`n${i}`, 'name', 1)); assert.ok(!G.unfit(name), name); }
  // Two mild ones the syllables can make, alone and inside a longer name.
  for (const bad of ['Poo', 'Homo', 'Rahomon']) assert.ok(G.unfit(bad), bad);
  for (const good of ['Nive', 'Skaii', 'Brin', 'Poon', 'Thomir']) assert.ok(!G.unfit(good), good);
});

test('mend: what is sound stays, what is damaged is grown again from the seed', () => {
  const grown = G.genomeFromSeed(SEED);
  const other = G.genomeFromSeed('ee'.repeat(32));
  assert.deepStrictEqual(G.mend(structuredClone(other), grown), { genome: { ...other, generation: 1, parentSeed: null }, mended: [] });
  assert.deepStrictEqual(G.mend(null, grown).genome, grown);
  const hurt = structuredClone(other);
  delete hurt.parts.tail;
  hurt.parts.ears = { id: 'antennae of a kind that is gone', tier: 'rare' };
  hurt.parts.head.tier = 'mythic';
  delete hurt.likes;
  hurt.voice = 'loud';
  const r = G.mend(hurt, grown);
  assert.deepStrictEqual(r.mended.sort(), ['ears', 'likes', 'tail', 'voice']);
  assert.deepStrictEqual([r.genome.parts.tail, r.genome.parts.ears, r.genome.likes, r.genome.voice], [grown.parts.tail, grown.parts.ears, grown.likes, grown.voice]);
  assert.deepStrictEqual([r.genome.parts.head, r.genome.parts.body, r.genome.name], [other.parts.head, other.parts.body, other.name]);
  assert.ok(Number.isFinite(G.rarityOf(r.genome).score));
});

test('a family replays: the same parent always has the same child', () => {
  const p = G.genomeFromSeed(SEED);
  assert.deepStrictEqual(G.childGenome(p), G.childGenome(p));
  assert.deepStrictEqual(G.childGenome(G.childGenome(p)), G.childGenome(G.childGenome(p)));
});

test('shimmer: rare at hatching, and passed on more often by a shimmering parent', () => {
  let shimmering = 0;
  for (const s of seeds(4000)) if (G.genomeFromSeed(s).shimmer) shimmering++;
  assert.ok(shimmering > 10 && shimmering < 90, `about 1 in 100 shimmer (${shimmering} of 4000)`);
  let inherited = 0;
  for (const s of seeds(2000)) {
    const p = { ...G.genomeFromSeed(s), shimmer: true };
    if (G.childGenome(p).shimmer) inherited++;
  }
  assert.ok(inherited > 100 && inherited < 320, `about 1 in 10 from a shimmering parent (${inherited} of 2000)`);
});
