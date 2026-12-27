'use strict';
// soul.md is a madlib filled from the genes: deterministic, written in the first
// person, with a Learned section that is cleaned and capped, and a family saying
// that a child takes from its parent's Learned lines.

const { test } = require('node:test');
const assert = require('node:assert');
const G = require('../lib/buddy/genome');
const S = require('../lib/buddy/soul');

const g1 = G.genomeFromSeed('soul-seed');

test('the same genome always gives the same soul', () => {
  assert.strictEqual(S.soulOf(g1), S.soulOf(g1));
});

test('the soul names the buddy and is written from its genes', () => {
  const soul = S.soulOf(g1);
  assert.match(soul, new RegExp(`^# ${g1.name}\\n`));
  assert.match(soul, new RegExp(`I am ${g1.name}, the first of my line\\.`));
  assert.match(soul, new RegExp(S.THING_WORDS[g1.likes[0]].replace(/[.*+?^${}()|[\]\\]/g, '\\$&')));
  for (const slot of ['body', 'palette']) {
    const words = G.partById(slot, g1.parts[slot].id).words;
    assert.ok(soul.includes(words), `${slot} words in the soul`);
  }
});

test('every personality value and every leaning has words', () => {
  for (const s of Array.from({ length: 300 }, (_, i) => `s${i}`)) {
    const soul = S.soulOf(G.genomeFromSeed(s));
    assert.doesNotMatch(soul, /undefined|null|NaN/, s);
  }
});

test('leanings are written loosely: the soul never assigns a building', () => {
  for (const s of Array.from({ length: 100 }, (_, i) => `b${i}`)) {
    assert.doesNotMatch(S.soulOf(G.genomeFromSeed(s)), /library|museum|music hall|travel/i);
  }
});

test('a later generation says so, with an ordinal', () => {
  const child = G.childGenome(G.childGenome(g1));
  assert.match(S.soulOf(child), /of the third generation of my family/);
  assert.strictEqual(S.ordinal(11), '11th');
  assert.strictEqual(S.ordinal(22), '22nd');
});

test('Learned lines are cleaned, de-duplicated and capped, newest kept', () => {
  let learned = [];
  learned = S.appendLearned(learned, '  # Winter mornings are quiet here. https://example.net  ');
  learned = S.appendLearned(learned, 'winter mornings are quiet here.');
  assert.deepStrictEqual(learned, ['winter mornings are quiet here.']);
  for (let i = 0; i < 20; i++) learned = S.appendLearned(learned, `Lesson ${i}`);
  assert.strictEqual(learned.length, S.LEARNED_MAX);
  assert.strictEqual(learned[learned.length - 1], 'Lesson 19');
  assert.deepStrictEqual(S.appendLearned(learned, '   '), learned, 'an empty line adds nothing');
});

test('the soul shows Learned and the family saying in their own sections', () => {
  const soul = S.soulOf(g1, { learned: ['Feasts make me brave.'], saying: 'Storms pass.' });
  assert.match(soul, /## What we say in my family\n\nStorms pass\./);
  assert.match(soul, /## What I have learned\n\n- Feasts make me brave\.\n$/);
  // And where it lives comes at the end.
  assert.match(S.soulOf(g1, { learned: ['Feasts make me brave.'], place: ['I live here.', 'There is a path.'] }), /brave\.\n\n## Where I live\n\nI live here\.\n\nThere is a path\.\n$/);
});

test('the letter its parent wrote to it is a part of its soul for good', () => {
  const soul = S.soulOf(g1, { saying: 'Storms pass.', letter: 'Count the ducks. I wish you warm soup.', ways: ['I like the pond.'] });
  assert.match(soul, /Storms pass\.\n\n## The letter my parent wrote to me\n\nCount the ducks\. I wish you warm soup\.\n\n## My ways/);
  for (const none of [undefined, null, '']) assert.ok(!S.soulOf(g1, { letter: none }).includes('letter'));
});

test('a family saying is one of the parent\'s lines, the same one every time', () => {
  const parent = ['Storms pass.', 'Feasts make me brave.', 'Mornings are for listening.'];
  const a = S.familySaying(parent, 'child-seed');
  assert.ok(parent.includes(a));
  assert.strictEqual(S.familySaying(parent, 'child-seed'), a);
  assert.strictEqual(S.familySaying([], 'child-seed'), null);
});
