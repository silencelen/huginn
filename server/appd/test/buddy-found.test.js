'use strict';
// What the buddy gets up to by itself, as it reaches whoever looks into the garden: that it comes to it in its own time and nobody can start it,
// how a client is told of it and what an older one sees, what goes before it, and what lies there afterwards. What it chooses is in
// buddy-doings.test.js, and how each of them goes in buddy-scenes.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const DO = require('../lib/buddy/doings');
const { TURF, shiftOf } = require('../lib/buddy/garden');
const { MIN, DAY } = require('./fixtures/buddy-rig');
const { RAINS, WHITE, inOslo, run } = require('./fixtures/buddy-oslo');

const HOUR = 60 * MIN;
/** Eleven in the morning there, of a day in summer: it is light until late. */
const SUMMER = Date.UTC(2027, 5, 16, 9);
/** It is at [what] since a minute ago. */
const at = (what, start, more = {}, now = {}) => ({ doings: { ...DO.none(), seq: 5, over: start - HOUR, last: { [what]: start - MIN }, now: { what, at: start - MIN, until: start + 25 * MIN, spot: 0, step: 0, ...now }, ...more } });
/** So many old ones sit in the oak: it is one of a later generation. */
async function withOld(w, many) {
  const m = w.st().family.at(-1);
  w.st().family = [...Array.from({ length: many }, (_, i) => ({ ...structuredClone(m), generation: i + 1, retiredAt: m.bornAt - (many - i) * DAY })), { ...m, generation: many + 1 }];
  await w.later(0);
}
const sheetsOf = async (w, g) => Promise.all(g.busy.scene.things.map(async (q) => ({ q, r: await w.sheet(`outside&id=${q.id}`) })));

test('in its own time it gets up to something, is at that for a while, and then to something else; and nothing is asked for that', async () => {
  const seen = []; const asked = {};
  for (const doings of [true, false]) await run({ start: SUMMER, doings }, async (w) => {
    for (let i = 0; i < 60; i++) {
      await w.later(5);
      const { busy } = await w.garden();
      if (busy && busy.scene && !seen.some((x) => x.seq === busy.scene.seq)) seen.push({ seq: busy.scene.seq, does: busy.does });
    }
    asked[doings] = w.talker.calls.map((c) => c.task);
  })();
  assert.ok(seen.length >= 3, JSON.stringify(seen));
  assert.deepStrictEqual(seen.map((x) => x.seq), seen.map((_, i) => i + 1));
  assert.ok(seen.every((x, i) => !i || x.does !== seen[i - 1].does), JSON.stringify(seen));
  assert.deepStrictEqual(asked.true, asked.false, 'it is asked as often as one that does nothing of that');
});

test('nobody can start one', run({ start: SUMMER, doings: true }, async (w) => {
  const was = w.st().doings;
  for (const game of ['swings', 'leaps', 'clouds', 'boats', 'cart', 'rides']) assert.strictEqual((await w.call('POST', '/v1/buddy/play', { game })).status, 400, game);
  for (const path of ['/v1/garden/doings', '/v1/buddy/doings', '/v1/buddy/does']) assert.strictEqual((await w.call('POST', path, { what: 'swings' })).status, 404, path);
  assert.deepStrictEqual(w.st().doings, was);
}));

test('a client is told how it goes: the way, each thing with a sheet that is there, and what it does once it is found', run({ start: SUMMER, doings: true, more: at('swings', SUMMER) }, async (w) => {
  const g = await w.garden();
  const { busy: { does, at: where, scene, things, way, by } } = g;
  assert.deepStrictEqual([does, by, things, way], ['swings', null, [], []]);
  assert.deepStrictEqual(Object.keys(scene).sort(), ['found', 'seq', 'still', 'things', 'way']);
  assert.strictEqual(scene.seq, 5);
  assert.deepStrictEqual(where, scene.way[0].at);
  for (const leg of [...scene.way, ...scene.found.way]) assert.deepStrictEqual(Object.keys(leg).sort(), ['at', 'clip', 'high', 'ms', 'right', 'up']);
  assert.deepStrictEqual(Object.keys(scene.found).sort(), ['how', 'rest', 'says', 'way']);
  // Its own sheet has all of the clips it needs for that, and is another one afterwards.
  const mine = (await w.sheet('buddy')).body;
  for (const { clip } of [...scene.way, ...scene.found.way]) assert.ok(mine.clips[clip], clip);
  assert.strictEqual(mine.key, (await w.buddy()).sheets.buddy);
  for (const { q, r } of await sheetsOf(w, g)) {
    assert.deepStrictEqual([r.status, r.body.key], [200, q.sheet], q.id);
    assert.ok(r.body.clips.now.length && r.body.size <= 192);
  }
  assert.strictEqual((await w.sheet('outside&id=own-lamp')).status, 404, 'what is not there has no sheet');
  assert.ok(JSON.stringify(scene).length < 16_000, `${JSON.stringify(scene).length}`);
  await w.later(30);
  assert.ok(!(await w.sheet('buddy')).body.clips.sits);
}));

test('while it swings there is no other swing in the oak, and then the tree has its own again; in the small meadow, where nobody sees it swing, that is there all the time', run({ start: SUMMER, doings: true, more: at('swings', SUMMER) }, async (w) => {
  await withOld(w, 3);
  // Where the seat is of the one that hangs in that tree: under the bough of it, and in the small one from where it stands.
  const colour = ({ rows, palette }, [x, y]) => palette[rows[y][x]];
  const seats = async () => { const [g, m] = [(await w.sheet('garden')).body, (await w.sheet('meadow')).body]; return [colour(g, [shiftOf(3) + 268, TURF]), colour(m, [m.stand + 1, m.turf])].map((c) => c === '#a0704d'); };
  const [g, small] = [await w.garden(), await w.sheet('meadow')];
  assert.deepStrictEqual([g.busy.does, await seats()], ['swings', [false, true]]);
  // It is over, and it stands in the same place, for whoever draws that anew.
  await w.later(26);
  const after = await w.garden();
  assert.ok(!after.busy || after.busy.does !== 'swings');
  assert.strictEqual((await seats())[0], true);
  assert.notStrictEqual(after.sheets.garden, g.sheets.garden);
  assert.notStrictEqual((await w.sheet('meadow')).body.key, small.body.key);
}));

test('with seven old ones it swings on the last of their trees, which has one nest, on the bough there is for that', run({ start: SUMMER, doings: true, more: at('swings', SUMMER) }, async (w) => {
  const boughs = {};
  for (const many of [1, 2, 7, 8]) {
    await withOld(w, many);
    const { busy: { does, scene } } = await w.garden();
    assert.strictEqual(does, 'swings');
    const { at: [x, y] } = scene.things.find((q) => q.id === 'own-bough');
    boughs[many] = [x - shiftOf(many), y];
  }
  assert.deepStrictEqual([boughs[7], boughs[8]], [boughs[1], boughs[2]]);
  assert.notDeepStrictEqual(boughs[1], boughs[2]);
}));

test('on a day when something stands there it does not swing, and the leaves are gone; and so it is while there is a cake', async () => {
  const autumn = (d, h = 11) => Date.UTC(2027, 9, d, h);
  const heap = (start) => ({ left: [{ what: 'leaves', at: start - HOUR, day: new Date(start).toISOString().slice(0, 10), spot: 0 }] });
  for (const [name, start, there] of [['a plain day', autumn(20), true], ['Halloween', autumn(31), false]]) await run({ start, doings: true, more: at('swings', start, heap(start)) }, async (w) => {
    const g = await w.garden();
    // Where it swings just now nobody sees them, and they are there still.
    assert.deepStrictEqual([!!g.busy && g.busy.does === 'swings', g.left, w.st().doings.left.map((x) => x.what)], there ? [true, [], ['leaves']] : [false, [], []], name);
  })();
  // They met a year ago to the day.
  const start = autumn(20);
  await run({ start, doings: true, more: at('swings', start, heap(start)) }, async (w) => {
    w.st().hatch.day = '2026-10-20';
    await w.later(5);
    const g = await w.garden();
    assert.ok(g.cake, 'there is a cake');
    assert.deepStrictEqual([!!g.busy && g.busy.does === 'swings', g.left.map((x) => x.id)], [false, []]);
  })();
});

test('it begins with something only when it is at nothing: neither from the puddles nor from the ice, nor from where it waits for the rain to be over', async () => {
  const from = {};
  for (const [name, o] of Object.entries({
    rain: { start: SUMMER, is: RAINS, nature: { 'bold-shy': 1 }, houses: ['library'] }, shy: { start: SUMMER, is: RAINS, nature: { 'bold-shy': 5 }, houses: ['library'] }, ice: { is: WHITE, nature: { 'bold-shy': 1 } },
  })) await run({ doings: true, ...o }, async (w) => {
    from[name] = { from: {}, busy: new Set() };
    for (let i = 0; i < 120; i++) {
      // What it is at just before the moment at which it may begin with something.
      w.go(5); await w.buddy();
      const [{ busy }, { seq }] = [await w.garden(), w.st().doings];
      const was = busy && !busy.scene ? busy.does : null;
      if (was) from[name].busy.add(was);
      await w.tick();
      if (w.st().doings.seq !== seq) from[name].from[was || 'nothing'] = (from[name].from[was || 'nothing'] || 0) + 1;
    }
  })();
  const said = JSON.stringify(from, (k, v) => (v instanceof Set ? [...v] : v));
  assert.ok(from.rain.busy.has('splashes') && from.shy.busy.has('shelters') && from.ice.busy.has('skates'), said);
  for (const { from: all } of Object.values(from)) assert.deepStrictEqual(Object.keys(all), ['nothing'], said);
});

test('one that rides takes its cart with it', run({ start: SUMMER, doings: true, more: at('cart', SUMMER, { big: { ...DO.none().big, cart: { by: 1, on: '2027-06-10', step: 4 } } }, { step: 4 }) }, async (w) => {
  const { busy } = await w.garden();
  assert.strictEqual(busy.does, 'rides');
  const [cart] = busy.scene.things;
  assert.deepStrictEqual([cart.id, cart.goes, cart.at], ['own-cart', true, [2, 0]], 'where it is on the grass, and not a place in the garden');
  assert.deepStrictEqual(busy.things, [], 'an older client cannot tell');
}));

test('in its library it is there, and whoever stands outside sees it nowhere on the grass', run({ start: SUMMER, doings: true, houses: ['library'], more: at('books', SUMMER) }, async (w) => {
  const { busy, rooms, left } = await w.garden();
  assert.deepStrictEqual([busy.does, busy.inside.room, busy.scene.room], ['books', 'library', 'library']);
  assert.ok(busy.scene.way.every((leg) => leg.at[1] > 100 && leg.at[0] >= -20), 'columns and rows of that room');
  assert.ok(rooms.library && !left.length);
  for (const { q, r } of await sheetsOf(w, { busy })) assert.strictEqual(r.status, 200, q.id);
  await w.later(30);
  const after = await w.garden();
  assert.deepStrictEqual(after.left.map((x) => [x.id, x.room, x.says]), [['own-left-books', 'library', 'All of its books, one on the other.']]);
}));

test('when that is over something lies there, for whoever comes too late, until the rain has it', run({ start: SUMMER, doings: true, more: at('boats', SUMMER) }, async (w) => {
  assert.deepStrictEqual((await w.garden()).left, []);
  await w.later(30);
  const { left, busy } = await w.garden();
  assert.ok(!busy || !busy.scene || busy.scene.seq > 5);
  assert.deepStrictEqual(left.map(({ id, room, says }) => ({ id, room, says })), [{ id: 'own-left-boat-1', room: null, says: 'A paper boat that did not want to go.' }]);
  const r = await w.sheet('outside&id=own-left-boat-1');
  assert.deepStrictEqual([r.status, r.body.key], [200, left[0].sheet]);
  await w.turns(RAINS); await w.tick();
  assert.deepStrictEqual((await w.garden()).left.filter((x) => x.id === 'own-left-boat-1'), []);
}));

test('rain ends what cannot be done in it, and it has its pots out then, without its umbrella', run({ start: SUMMER, doings: true, nature: { 'bold-shy': 1 }, more: at('clouds', SUMMER) }, async (w) => {
  assert.strictEqual((await w.garden()).busy.does, 'gazes');
  await w.turns(RAINS); await w.tick();
  const { busy } = await w.garden();
  assert.ok(!busy || busy.does !== 'gazes');
  let is = null;
  for (let i = 0; i < 40 && !is; i++) { await w.later(5); const g = await w.garden(); if (g.busy && g.busy.does === 'rainmusic') is = g; }
  assert.ok(is, 'it does come to that');
  assert.strictEqual(is.over, null);
  assert.deepStrictEqual(is.busy.things.map((q) => q.id), ['own-parasol', 'own-pots']);
}));

test('at something in its library while it rains, it has its umbrella for whoever has it come out to play, and in the small meadow it has none', async () => {
  for (const what of ['books', 'tent']) await run({ start: SUMMER, doings: true, is: RAINS, houses: ['library'], more: at(what, SUMMER) }, async (w) => {
    const g = await w.garden();
    assert.strictEqual(g.busy.inside.room, 'library');
    const { status, body } = await w.sheet('over');
    assert.deepStrictEqual([status, g.over.sheet], [200, body.key]);
    // There it stands before the door, and nothing in the colours of its umbrella is over its head.
    const colours = new Set(Object.values(body.palette));
    const { palette, rows, stand, feet } = (await w.sheet('meadow')).body;
    let n = 0;
    for (let y = feet - 34; y < feet - 12; y++) for (let x = stand - 14; x < stand + 14; x++) if (colours.has(palette[rows[y][x]])) n++;
    assert.ok(n < 40, `${n}`);
  })();
});

test('trouble, a prompt that waits, its egg and a trip go before all of that', async () => {
  for (const [name, o] of Object.entries({
    trouble: { readHost: async () => ({ load: 'strained', space: 'plenty' }) },
    waits: { listSessions: async () => [{ name: 'orchard', state: 'attention', stateSince: Math.floor((SUMMER - HOUR) / 1000) }] },
    egg: { tokens: 50_000_000, more: { egg: { laidAt: SUMMER - HOUR } } },
  })) {
    const own = at('swings', SUMMER);
    await run({ start: SUMMER, doings: true, ...o, more: { ...own, ...o.more } }, async (w) => {
      await w.later(10);
      const { busy } = await w.garden();
      assert.ok(!busy || !busy.scene, `${name}: ${JSON.stringify(busy && busy.does)}`);
      // Once the prompt is answered it goes on with that, if there is still time for it.
      assert.strictEqual(!!w.st().doings.now, name === 'waits', name);
    })();
  }
});

test('one that has just come out of its egg gets up to something, too', async () => {
  await run({ start: SUMMER, doings: true, tokens: 0 }, async (w) => {
    assert.strictEqual(w.st().family[0].book.stage, 'hatchling');
    let is = null;
    for (let i = 0; i < 40 && !is; i++) { await w.later(5); const g = await w.garden(); if (g.busy && g.busy.scene) is = g.busy; }
    assert.ok(is && ['swings', 'boats', 'gazes'].includes(is.does), JSON.stringify(is && is.does));
  })();
});

test('at bedtime it is over, and in the night, as it thinks that day over, it is told what it did', run({ start: SUMMER, doings: true, more: at('swings', SUMMER) }, async (w) => {
  await w.later(30);
  assert.ok(w.st().doings.last.swings);
  // Nobody is there any more, and it is half past two in the night.
  w.to(Date.UTC(2027, 5, 17, 0, 30)); await w.tick(); await w.tick();
  assert.strictEqual((await w.buddy()).buddy.mood.pose, 'asleep');
  assert.strictEqual(w.st().doings.now, null);
  const day = w.talker.calls.find((c) => c.task === 'day');
  assert.match(JSON.stringify(day.day), /I sat on my swing in the oak/);
}));

test('in its first hour it stays with whoever has woken it', async () => {
  const w = await inOslo({ start: SUMMER, doings: true, fresh: true });
  try {
    let first = null;
    for (let i = 0; i < 40 && first === null; i++) { await w.later(5); if ((await w.garden()).busy?.scene) first = (w.now() - w.st().family[0].bornAt) / MIN; }
    assert.ok(first !== null && first >= 60, `${first}`);
  } finally { await w.close(); }
});
