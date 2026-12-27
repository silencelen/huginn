'use strict';
// A drawn picture is kept for whoever asks for it next, and the memory that takes has an end.

const { test } = require('node:test');
const assert = require('node:assert');
const { kept } = require('../lib/buddy/kept');

/** Something that is [size] long, for each key once and again when it is not kept any more: which were made, in order. */
function shelf(limits) {
  const made = [];
  const get = kept(limits);
  return { made, ask: (key, size = 1) => get(key, () => { made.push(key); return { key, body: { length: size } }; }) };
}

test('it is made once for all who ask', () => {
  const { made, ask } = shelf({ many: 3, bytes: 100 });
  const first = ask('a');
  assert.strictEqual(ask('a'), first);
  assert.deepStrictEqual([first.key, made], ['a', ['a']]);
});

test('the ones asked for last are kept', () => {
  const { made, ask } = shelf({ many: 3, bytes: 100 });
  for (const key of ['a', 'b', 'c', 'a', 'd', 'a', 'c', 'd']) ask(key);
  assert.deepStrictEqual(made, ['a', 'b', 'c', 'd'], 'b had to go for d');
  ask('b');
  assert.deepStrictEqual(made, ['a', 'b', 'c', 'd', 'b']);
  ask('c');
  ask('d');
  assert.deepStrictEqual(made, ['a', 'b', 'c', 'd', 'b'], 'and a for b');
});

test('large ones push out more than one, and the largest is there all the same', () => {
  const { made, ask } = shelf({ many: 10, bytes: 100 });
  for (const key of ['a', 'b', 'c', 'd']) ask(key, 25);
  ask('large', 60);
  for (const key of ['d', 'large']) ask(key);
  assert.deepStrictEqual(made, ['a', 'b', 'c', 'd', 'large'], 'there is room for d beside it');
  ask('c', 25);
  assert.deepStrictEqual(made.slice(5), ['c']);
  const huge = ask('huge', 1_000);
  assert.strictEqual(ask('huge'), huge);
  ask('a', 1);
  assert.deepStrictEqual(made.slice(6), ['huge', 'a']);
  ask('huge', 1_000);
  assert.deepStrictEqual(made.slice(8), ['huge'], 'only while nobody wants another one');
});
