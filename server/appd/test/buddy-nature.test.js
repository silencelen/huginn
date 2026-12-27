'use strict';
// What its nature has to say in what it does all day: in the rain, on the ice, in its free hours, and when it naps.

const { test } = require('node:test');
const assert = require('node:assert');
const N = require('../lib/buddy/nature');
const MIND = require('../lib/buddy/mind');
const { AXES, genomeFromSeed } = require('../lib/buddy/genome');
const { MIN } = require('./fixtures/buddy-rig');

const SEED = '14'.repeat(32);
/** Somebody of this [nature], each axis from 1 (its first word) to 5 (its second), and in the middle of those that are not said. */
const being = (nature = {}, easily = ['collecting', 'collecting']) => ({
  ...genomeFromSeed(SEED), personality: { ...Object.fromEntries(AXES.map((axis) => [axis, 3])), ...nature }, proclivities: { main: easily[0], minor: easily[1] },
});
const member = (nature, { pastime = 'watering', stage = 'grown', easily } = {}) => ({ generation: 1, genome: being(nature, easily), ways: { pastime }, book: { stage } });
/** In how much of all it is that. */
const shares = (all) => (what) => all.filter((x) => x === what).length / all.length;

test('in the rain a shy one stays under the oak, and a brave one is out and jumps into the puddles', () => {
  const rains = (bold, o) => shares(Array.from({ length: 800 }, (_, i) => { const since = i * 400 * MIN; return N.inRain(SEED, being({ 'bold-shy': bold }), { since, now: since, window: true, ...o }); }));
  const [brave, , plain, , shy] = [1, 2, 3, 4, 5].map((b) => rains(b));
  assert.ok(brave('splashes') > 0.35 && brave(null) > 0.35 && brave('shelters') === 0, `${brave('splashes')} ${brave(null)}`);
  assert.ok(shy('shelters') > 0.4 && shy('watches') > 0.3 && shy(null) < 0.2 && shy('splashes') === 0, `${shy('shelters')} ${shy('watches')} ${shy(null)}`);
  for (const what of ['shelters', 'splashes', 'watches', null]) assert.ok(plain(what) > 0.05, `${what}: ${plain(what)}`);
  // Nobody sees where it jumps by night, and without a library there is no window.
  for (const bold of [1, 3, 5]) assert.deepStrictEqual([rains(bold, { dark: true })('splashes'), rains(bold, { window: false })('watches')], [0, 0]);
  // It stays at one thing for a while. In a long rain it does more than one.
  const long = Array.from({ length: 400 }, (_, m) => N.inRain(SEED, being(), { since: 0, now: m * MIN, window: true }));
  for (let from = 0; from < 400; from += 40) assert.strictEqual(new Set(long.slice(from, from + 40)).size, 1, `${from}`);
  assert.ok(new Set(long).size > 1);
});

test('the shy ones are on the ice on fewer days', () => {
  assert.deepStrictEqual([1, 2, 3, 4, 5].map((bold) => N.skatesEvery(being({ 'bold-shy': bold }), 3)), [3, 3, 3, 4, 5]);
});

test('in its free hours it does what is like it: a tidy one mends, a quiet one reads, a curious one looks far away', () => {
  const does = (nature, o) => { const m = member(nature, o); return shares(Array.from({ length: 4000 }, (_, n) => N.atLeisure(SEED, m, n))); };
  for (const [axis, first, second] of [['tidy-messy', 'mending', 'painting'], ['chatty-quiet', 'humming', 'reading'], ['curious-content', 'spyglass', 'napping']]) {
    const [one, other] = [1, 5].map((v) => does({ [axis]: v }));
    assert.ok(one(first) > 2 * other(first) && other(second) > 2 * one(second), `${axis}: ${[one(first), other(first), one(second), other(second)]}`);
  }
  assert.ok(does({ 'warm-prickly': 1 })('cooking') > 2 * does({ 'warm-prickly': 5 })('cooking'));
  // And what comes easily to it.
  assert.ok(does({}, { easily: ['music', 'words'] })('humming') > 1.3 * does({})('humming'), 'music');
  // Nothing is so little like somebody that it never does it, and now and then everybody just walks about.
  for (const nature of [{}, ...AXES.flatMap((axis) => [1, 5].map((v) => ({ [axis]: v })))]) for (const what of [...Object.keys(MIND.PASTIMES), null]) assert.ok(does(nature)(what) > 0, `${JSON.stringify(nature)}: ${what}`);
});

test('what it likes best it does most of the time, the older the more, and the curious a little less; and nothing that cannot be done just now', () => {
  const best = (nature, stage) => shares(Array.from({ length: 4000 }, (_, n) => N.atLeisure(SEED, member(nature, { pastime: 'cooking', stage }), n)))('cooking');
  const by = ['hatchling', 'fledgling', 'grown', 'elder'].map((stage) => best({}, stage));
  assert.ok(by.every((v, i) => !i || v > by[i - 1]) && by[0] > 0.2 && by[3] < 0.85, `${by}`);
  assert.ok(best({ 'curious-content': 1 }, 'grown') < best({ 'curious-content': 5 }, 'grown') - 0.1);
  const m = member({}, { pastime: 'watering' });
  const wet = N.notNow({ wet: true });
  const all = shares(Array.from({ length: 2000 }, (_, n) => N.atLeisure(SEED, m, n, { not: wet })));
  assert.deepStrictEqual(wet.map(all), [0, 0, 0]);
  assert.ok(all('reading') > 0.05, 'it does something else then');
  assert.deepStrictEqual([{}, { wet: true }, { white: true }, { dark: true }, { hazy: true }].map((o) => N.notNow(o)), [[], ['watering', 'spyglass', 'napping'], ['watering'], ['watering'], ['spyglass']]);
});

test('after noon it lies down for a while on some days: the content ones on most, the curious ones on few, the small ones on more', () => {
  const days = Array.from({ length: 1000 }, (_, i) => new Date(Date.UTC(2027, 0, 1 + i)).toISOString().slice(0, 10));
  const naps = (m) => days.map((day) => N.napOn(SEED, m, day)).filter(Boolean);
  const on = (nature, stage) => naps(member(nature, { stage })).length / days.length;
  const [curious, plain, content] = [1, 3, 5].map((v) => on({ 'curious-content': v }));
  assert.ok(curious > 0.1 && curious < 0.25 && plain > 0.33 && plain < 0.47 && content > 0.55 && content < 0.75, `${curious} ${plain} ${content}`);
  assert.ok(on({}, 'hatchling') > plain + 0.2);
  for (const [from, to] of naps(member({}))) assert.ok(from >= 12 * 60 + 30 && from <= 14 * 60 + 30 && to - from >= 35 && to - from <= 70, `${from}-${to}`);
  // Minute by minute it is the same nap.
  const m = member({});
  const day = days.find((d) => N.napOn(SEED, m, d));
  const minutes = Array.from({ length: 1440 }, (_, minute) => minute).filter((minute) => N.naps(SEED, m, { day, minute }));
  const [from, to] = N.napOn(SEED, m, day);
  assert.deepStrictEqual([minutes[0], minutes.at(-1), minutes.length], [from, to - 1, to - from]);
});

test('one that likes nothing better than a nap gets up from most of them to play, and nobody else does', () => {
  const keen = (pastime) => shares(Array.from({ length: 2000 }, (_, n) => N.isKeen(SEED, member({}, { pastime }), n)))(true);
  assert.ok(keen('napping') > 0.7 && keen('napping') < 0.8, `${keen('napping')}`);
  assert.deepStrictEqual([keen('reading'), keen(null)], [0, 0]);
});

test('what would be like it best is the same for all its life, and goes by its nature', () => {
  const best = (nature, n) => N.bestOf(String(10 + n).repeat(32), member(nature, { pastime: null }));
  const often = (nature) => shares(Array.from({ length: 90 }, (_, n) => best(nature, n)));
  assert.ok(often({ 'tidy-messy': 1 })('mending') > 1.5 * often({ 'tidy-messy': 5 })('mending'));
  assert.deepStrictEqual([1, 2, 3].map(() => best({}, 7)), Array(3).fill(best({}, 7)));
  assert.ok(Object.hasOwn(MIND.PASTIMES, best({}, 7)));
});

test('until it knows what it likes best it looks at everything, and is at nothing for long', () => {
  for (const stage of ['hatchling', 'grown']) {
    const m = member({}, { pastime: null, stage });
    assert.deepStrictEqual([...new Set(Array.from({ length: 300 }, (_, n) => N.atLeisure(SEED, m, n)))], [null], stage);
    assert.ok(Array.from({ length: 60 }, (_, i) => new Date(Date.UTC(2027, 0, 1 + i)).toISOString().slice(0, 10)).every((day) => N.napOn(SEED, m, day) === null), stage);
  }
});
