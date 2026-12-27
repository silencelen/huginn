'use strict';
// How the very first egg comes to a server: Huginn brings it in a cloth, once, as far as anybody there has seen. The two sheets
// a client shows that with, what it is told of it and for how long, and that nobody hears of a raven where a buddy has hatched.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { ravenSheet, clothSheet } = require('../lib/buddy/raven');
const S = require('../lib/buddy/state');
const FR = require('../lib/buddy/frames');
const G = require('../lib/buddy/genome');
const { T0, DAY, NEXT_DAY, SLOW_DISK_MS, scratch, file, setup } = require('./fixtures/buddy-rig');

/** No client takes a sheet that is larger. */
const LARGEST = 192;
const SEED = 'ab'.repeat(32);
/** The pixels of one picture that are not see-through, from the foot of its sheet: [columns to the right, rows down, colour] each. */
const filled = ({ frames, palette, foot: [fx, fy] }, n) => frames[n].flatMap((row, y) => [...row].flatMap((c, x) => (c === '.' ? [] : [[x - fx, y - fy, palette[c]]])));
const picturesOf = (sheet, clip) => [...new Set(sheet.clips[clip].map(([n]) => n))];
const bright = (c) => [1, 3, 5].reduce((sum, i) => sum + parseInt(c.slice(i, i + 2), 16), 0);
const [least, most] = [(all) => all.reduce((a, b) => Math.min(a, b)), (all) => all.reduce((a, b) => Math.max(a, b))];

// ---- its two sheets ---------------------------------------------------------------------------------------------------------

test('both sheets are ones the apps take, by day and by night', () => {
  for (const [of, clips] of [[ravenSheet, ['now', 'flies', 'bows']], [clothSheet, ['now', 'empty']]]) {
    const [day, night] = [false, true].map(of);
    for (const sheet of [day, night]) {
      const { size, foot, frames, palette } = sheet;
      assert.deepStrictEqual(Object.keys(sheet.clips), clips);
      assert.ok(size <= LARGEST && foot.length === 2 && foot.every((v) => v >= 0 && v < size), `${size}, ${foot}`);
      for (const rows of frames) assert.ok(rows.length === size && rows.every((row) => row.length === size && [...row].every((c) => c === '.' || /^#[0-9a-f]{6}$/.test(palette[c]))));
      for (const steps of Object.values(sheet.clips)) for (const [n, ms] of steps) assert.ok(frames[n] && ms >= 50 && ms <= 2_000);
      assert.deepStrictEqual([...new Set(clips.flatMap((clip) => picturesOf(sheet, clip)))].sort((a, b) => a - b), frames.map((_, n) => n), 'every picture is in a clip');
    }
    // By night it is the same picture, darker, and still to be seen: nothing of it is black.
    assert.deepStrictEqual(day.frames.map((rows) => rows.map((row) => row.replace(/[^.]/g, 'x'))), night.frames.map((rows) => rows.map((row) => row.replace(/[^.]/g, 'x'))));
    const light = (sheet) => { const all = sheet.frames.flatMap((_, n) => filled(sheet, n)); return all.reduce((sum, [, , c]) => sum + bright(c), 0) / all.length; };
    assert.ok(light(night) < light(day) * 0.9 && light(night) > light(day) * 0.55, `${light(day)} by day, ${light(night)} by night`);
  }
});

test('there is no black line round either of them', () => {
  for (const sheet of [ravenSheet(false), clothSheet(false)]) sheet.frames.forEach((rows, n) => {
    const at = (x, y) => rows[y]?.[x] ?? '.';
    rows.forEach((row, y) => [...row].forEach((c, x) => {
      if (c === '.' || ![[1, 0], [-1, 0], [0, 1], [0, -1]].some(([dx, dy]) => at(x + dx, y + dy) === '.')) return;
      assert.ok(bright(sheet.palette[c]) > 90, `${n}: ${x}, ${y} is ${sheet.palette[c]}`);
    }));
  });
});

test('the raven heads to the left, stands on its foot, and bows lower than it looks down', () => {
  const raven = ravenSheet(false);
  const [[upright], [down], , [shut]] = raven.clips.now;
  const bowed = picturesOf(raven, 'bows').find((n) => !picturesOf(raven, 'now').includes(n));
  /** The end of its beak: nothing goes further to the left than that. */
  const beak = (n) => { const all = filled(raven, n); const tip = least(all.map(([x]) => x)); return all.filter(([x]) => x < tip + 4); };
  for (const n of raven.frames.keys()) {
    // Its cheek is in its face, and that is before its feet, or before what it holds.
    const cheek = filled(raven, n).filter(([, , c]) => c === '#e58a9a');
    assert.ok(cheek.length >= 4 && most(cheek.map(([x]) => x)) < -5, `${n}`);
    // Its beak is long and thin. As it bows that points at the ground.
    if (n !== bowed) assert.ok(beak(n).length < 16, `${n}: ${beak(n)}`);
  }
  for (const n of [...picturesOf(raven, 'now'), ...picturesOf(raven, 'bows')]) {
    const lowest = most(filled(raven, n).map(([, y]) => y));
    assert.ok(lowest >= 0 && lowest <= 2, `${n}: there is nothing under its feet but its toes, ${lowest}`);
    assert.ok(filled(raven, n).some(([x, y]) => x === 0 && y === 0), `${n}: it stands there`);
  }
  const low = (n) => most(beak(n).map(([, y]) => y));
  assert.ok(low(upright) < low(down) && low(down) < low(bowed) - 8 && low(bowed) < 0, `${[upright, down, bowed].map(low)}`);
  assert.strictEqual(raven.clips.bows.at(-1)[0], upright, 'and it stands up again');
  assert.ok(![upright, down].includes(shut) && raven.clips.now[3][1] < 200, 'it blinks');
});

test('whatever its wings do, its claws stay round the knot of the cloth', () => {
  const [raven, cloth] = [ravenSheet(false), clothSheet(false)];
  const flies = picturesOf(raven, 'flies');
  assert.ok(flies.length >= 4 && flies.every((n) => !picturesOf(raven, 'now').includes(n)));
  /** What is round a place of a picture: so many columns to each side, and so many rows up and down. */
  const round = (sheet, n, [cx, cy], w, h) => filled(sheet, n).filter(([x, y]) => Math.abs(x - cx) <= w && Math.abs(y - cy) <= h).map(String);
  const claws = round(raven, flies[0], [0, 0], 3, 2);
  assert.ok(claws.length >= 12, `${claws.length}`);
  // The tip of a wing may go over them.
  assert.ok(flies.filter((n) => String(round(raven, n, [0, 0], 3, 2)) === String(claws)).length >= flies.length - 1);
  // The knot is straight over the foot of the cloth, and the same with an egg in it as with none.
  const [dx, dy] = cloth.knot.map((v, i) => v - cloth.foot[i]);
  assert.ok(dx === 0 && dy < -FR.eggSheet(G.genomeFromSeed(SEED)).size, `${dx}, ${dy}`);
  const knots = cloth.frames.map((_, n) => round(cloth, n, [dx, dy], 4, 1));
  assert.deepStrictEqual([new Set(knots.map(String)).size, knots[0].length], [1, 27]);
});

test('the egg lies in the cloth and looks out of it, and an empty cloth is a small one', () => {
  const cloth = clothSheet(false);
  const egg = FR.eggSheet(G.genomeFromSeed(SEED));
  // The last row of an egg is the one before the last of its picture (frames.js), and is one over the foot of the cloth.
  const rows = egg.frames[egg.clips.waiting[0][0]];
  const its = rows.flatMap((row, y) => [...row].flatMap((c, x) => (c === '.' ? [] : [`${x - egg.size / 2} ${y - (egg.size - 2) - 1}`])));
  const [[full], empty] = ['now', 'empty'].map((clip) => picturesOf(cloth, clip).map((n) => new Set(filled(cloth, n).map(([x, y]) => `${x} ${y}`))));
  const over = its.filter((at) => full.has(at)).length;
  assert.ok(over > its.length * 0.4 && over < its.length * 0.75, `${over} of ${its.length} pixels are behind the cloth`);
  assert.ok(its.filter((at) => Number(at.split(' ')[1]) > -8).every((at) => full.has(at)), 'it lies in it');
  const wide = (all) => { const xs = [...all].map((at) => Number(at.split(' ')[0])); return most(xs) - least(xs); };
  assert.ok(empty.length > 1 && empty.every((all) => wide(all) < wide(full) * 0.8), `${empty.map(wide)} of ${wide(full)}`);
});

// ---- what a client is told ----------------------------------------------------------------------------------------------------

const BOTH = ['raven', 'cloth'];
const NONE = { raven: 'there is no raven on its way', cloth: 'there is no raven on its way' };
const viewOf = async (w) => (await w.call('GET', '/v1/buddy')).body;
const sheetsOf = (w) => Promise.all(BOTH.map((of) => w.call('GET', `/v1/buddy/sheet?of=${of}`)));
const gone = async (w) => {
  const v = await viewOf(w);
  assert.deepStrictEqual([v.comes, BOTH.filter((of) => of in v.sheets)], [null, []]);
  assert.deepStrictEqual(await sheetsOf(w), BOTH.map((of) => ({ status: 404, body: { error: NONE[of] } })));
};

test('Huginn is on its way with the first egg until somebody has seen it come, and all else is as it is without it', async () => {
  const w = await setup();
  try {
    const first = await viewOf(w);
    assert.deepStrictEqual([first.comes, first.hatched, first.canHatch], [{ seq: 1 }, false, true]);
    const sheets = await sheetsOf(w);
    assert.deepStrictEqual(sheets.map(({ status, body }) => [status, body.key]), BOTH.map((of) => [200, first.sheets[of]]));
    assert.notStrictEqual(first.sheets.raven, first.sheets.cloth);
    // To look is not to have seen it: another device asks just then.
    assert.deepStrictEqual(await viewOf(w), first);
    const { comes, sheets: { raven, cloth, ...others }, ...rest } = first;
    const came = await w.call('POST', '/v1/buddy/came');
    assert.deepStrictEqual(came, { status: 200, body: { ...rest, comes: null, sheets: others } });
    await gone(w);
    // The other one has seen it as well, and says so.
    const was = structuredClone(w.hub.state());
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/came', { client: 'android' }), came);
    assert.deepStrictEqual(w.hub.state(), was);
    assert.strictEqual((await w.call('GET', '/v1/buddy/came')).status, 405);
    // It hatches as it always did.
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    await gone(w);
  } finally { await w.close(); }
});

test('a hatch ends it too, and where there is a buddy nobody has seen a raven come', async () => {
  const w = await setup();
  try {
    assert.ok((await viewOf(w)).comes);
    const h = await w.call('POST', '/v1/buddy/hatch', { client: 'android' });
    assert.deepStrictEqual([h.status, h.body.comes, BOTH.filter((of) => of in h.body.sheets)], [200, null, []]);
    const was = structuredClone(w.hub.state());
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/came'), { status: 409, body: { error: 'the first egg has hatched' } });
    assert.deepStrictEqual(w.hub.state(), was);
    await gone(w);
  } finally { await w.close(); }
});

test('the watch hears nothing of it', async () => {
  const w = await setup();
  try {
    const digest = { hash: 'abc', sessions: {} };
    assert.strictEqual(w.hub.withBuddy(digest), digest);
    assert.strictEqual((await w.call('POST', '/v1/buddy/came')).status, 200);
    await w.tickAt(T0 + 60_000);
    assert.deepStrictEqual([w.hub.withBuddy(digest) === digest, w.hub.watchField(), w.looks, w.talker.calls], [true, null, [], []], 'and nothing is awake for that');
  } finally { await w.close(); }
});

test('it has come for good, also after the server has started again, and until it has it comes', async () => {
  const dataDir = scratch();
  const run = async (what) => { const w = await setup({ dataDir }); try { return await what(w); } finally { await w.close(); } };
  const [before, after] = [await run(async (w) => { await viewOf(w); return (await viewOf(w)).comes; }), await run(async (w) => (await w.call('POST', '/v1/buddy/came')).body.comes)];
  assert.deepStrictEqual([before, after], [{ seq: 1 }, null]);
  await run(gone);
});

test('an egg that has waited since before there was a raven has it come once, and one that hatched then never', async () => {
  const start = async (state) => {
    const dataDir = scratch();
    fs.mkdirSync(path.join(dataDir, 'buddy'));
    for (const name of ['state.json', 'state.backup.json']) fs.writeFileSync(file(dataDir, name), JSON.stringify(state));
    return setup({ dataDir });
  };
  const { came: _, ...waits } = S.freshState({ seed: SEED, now: T0 - 40 * DAY });
  const w = await start(waits);
  try {
    const v = await viewOf(w);
    assert.deepStrictEqual([v.comes, v.hatched], [{ seq: 1 }, false]);
    await w.call('POST', '/v1/buddy/came');
    await gone(w);
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    assert.strictEqual(w.logs.filter((l) => /mended|lost|damaged/.test(l)).length, 0, `${w.logs}`);
  } finally { await w.close(); }
  const { came: __, ...lives } = S.hatch(waits, { client: 'desktop', now: T0 - 30 * DAY }).state;
  const o = await start(lives);
  try { await gone(o); } finally { await o.close(); }
});

test('no later egg of the family is brought by anybody', async () => {
  let st = S.hatch(S.freshState({ seed: SEED, now: T0 - DAY }), { client: 'desktop', now: T0 - DAY }).state;
  st = S.writeLife(st, 1e9, T0).state;
  assert.deepStrictEqual([S.view(st, { now: NEXT_DAY }).canHatch, S.view(st, { now: NEXT_DAY }).comes], [true, null]);
  st = S.hatch(st, { client: 'desktop', now: NEXT_DAY }).state;
  assert.deepStrictEqual([S.view(st, { now: NEXT_DAY }).comes, S.came(st)], [null, st]);
});

test('what a file says of it is a yes or a no: anything else is lost, and the copy may know it', () => {
  const s = S.came(S.freshState({ seed: SEED, now: T0 }));
  assert.deepStrictEqual([s.came, S.view(s, { now: T0 }).comes, S.came(s)], [true, null, s]);
  const read = (raw, spare = null) => { const repairs = []; return [S.normalize(JSON.parse(JSON.stringify(raw)), { now: T0, repairs, spare }).came, repairs]; };
  assert.deepStrictEqual([read(s), read({ ...s, came: false })], [[true, []], [false, []]]);
  for (const bad of [1, 'yes', null, {}, 0]) assert.deepStrictEqual([read({ ...s, came: bad }), read({ ...s, came: bad }, s)], [[false, ['came lost']], [true, ['came taken from the copy']]], JSON.stringify(bad));
});
