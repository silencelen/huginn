'use strict';
// The small pictures in the bubbles round the buddy: one for everything one can do with it, small enough for a bubble, and all of
// them in one answer, which a client that does not know them never gets to see.

const { test } = require('node:test');
const assert = require('node:assert');
const { bubbleSheet } = require('../lib/buddy/bubbles');
const { WARDROBE } = require('../lib/buddy/state');
const { setup } = require('./fixtures/buddy-rig');

/** What the apps ask for by name (BubblePictures in the apps' shared code). */
const NAMES = [
  'ball', 'tree', 'hand', 'finger', 'kite', 'fire', 'stones', 'chest', 'cookie', 'soup', 'cake', 'hanger', 'line', 'picture', 'painting', 'postcard', 'page', 'birth', 'letter', 'tune', 'book', 'story', 'egg', 'heart',
  'dots', 'back', 'next', 'away', 'hush', 'moon', 'talk', 'home', 'camera', 'map', 'idea', 'listen', 'stop', 'save', 'share', 'gear', 'flower', 'star', ...WARDROBE.map(({ id }) => `wear ${id}`),
];

test('there is a picture for each thing one can do, and no bubble is too small for it', () => {
  const { key, pictures } = bubbleSheet();
  assert.match(key, /^[0-9a-f]{16}$/);
  assert.deepStrictEqual(NAMES.filter((id) => !Object.hasOwn(pictures, id)), []);
  for (const [id, p] of Object.entries(pictures)) {
    assert.deepStrictEqual([p.rows.length, new Set(p.rows.map((row) => [...row].length))], [p.tall, new Set([p.wide])], id);
    // At two pixels of a screen for each of its own no corner of it comes out of the bubble, which is 56 across.
    const far = Math.max(...p.rows.flatMap((row, y) => [...row].map((c, x) => (c === '.' ? 0 : Math.hypot(x - (p.wide - 1) / 2, y - (p.tall - 1) / 2) + 0.5))));
    assert.ok(far * 2 <= 28.1, `${id}: ${p.wide} by ${p.tall}, ${far}`);
    assert.ok(p.rows.every((row) => [...row].every((c) => c === '.' || /^#[0-9a-f]{6}$/.test(p.palette[c]))), id);
    // Nothing is empty round it, so that whoever puts it in the middle of something has it there.
    const full = (cells) => [...cells].some((c) => c !== '.');
    const [first, last] = [(row) => row[0], (row) => row.at(-1)].map((of) => p.rows.map((row) => of([...row])));
    assert.ok([p.rows[0], p.rows.at(-1), first, last].every(full), id);
  }
  // No two of them are the same picture.
  assert.strictEqual(new Set(Object.values(pictures).map(({ palette, rows }) => JSON.stringify([palette, rows]))).size, Object.keys(pictures).length);
});

test('they come in one small answer, the same by day and by night, also before anybody has hatched', async () => {
  const w = await setup();
  const ask = () => w.call('GET', '/v1/buddy/sheet?of=bubbles');
  const { status, body } = await ask();
  assert.deepStrictEqual([status, body], [200, JSON.parse(JSON.stringify(bubbleSheet()))]);
  assert.ok(JSON.stringify(body).length < 32_000, `${JSON.stringify(body).length} bytes`);
  w.at(w.now() + 12 * 3600_000);
  assert.deepStrictEqual((await ask()).body.key, body.key);
  await w.close();
});

test('nothing a client was told before says anything of them', async () => {
  const w = await setup();
  const said = async (p) => JSON.stringify((await w.call('GET', p)).body);
  for (const p of ['/v1/buddy', '/v1/garden']) assert.ok(!(await said(p)).includes('bubble') && !(await said(p)).includes(bubbleSheet().key), p);
  await w.close();
});
