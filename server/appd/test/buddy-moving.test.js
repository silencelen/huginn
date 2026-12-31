'use strict';
/** What moves in the buddy's land by itself: the mill, boats, gulls, fireflies and smoke. */
const test = require('node:test');
const assert = require('node:assert');
const { movingIn, movingSheet, movingFrom, byTheMill, MOVES, SAILING, GULLS } = require('../lib/buddy/moving');
const { inLand } = require('../lib/buddy/outside');
const { THINGS } = require('../lib/buddy/mind');
const { garden, PLACES, SAILS, LAND } = require('../lib/buddy/garden');
const { meadow } = require('../lib/buddy/meadow');
const { Scene } = require('../lib/buddy/drawn');
const { SEASONS, DAY } = require('../lib/buddy/land');
const { thought, found } = require('../lib/buddy/thoughts');
const { EVERY, SOME } = require('./fixtures/buddy-skies');

const FULL = { library: 2, 'art-museum': 2, 'music-hall': 2, 'travel-museum': 2 };
/** Every place one of them comes to: { x, y } of the pixels it has there, once for each step that is another one. */
function* paths({ id, clip, at }, sheet) {
  const seen = new Set();
  for (const [n, , dx = 0, dy = 0] of sheet.clips[clip]) {
    if (seen.has(`${n} ${dx} ${dy}`)) continue;
    seen.add(`${n} ${dx} ${dy}`);
    const all = [];
    sheet.frames[n].forEach((row, j) => [...row].forEach((l, i) => { if (sheet.palette[l]) all.push([at[0] - sheet.foot[0] + i + dx, at[1] - sheet.foot[1] + j + dy]); }));
    yield { id, all };
  }
}

test('each of them is a sheet like the flag, whole in every light', () => {
  for (const sky of [...EVERY.filter((q) => q.season === 'summer'), { season: 'winter' }]) for (const id of MOVES) {
    const { size, foot, palette, frames, clips } = movingSheet(id, { ...sky, houses: FULL });
    assert.ok(size <= 64 && foot.every((v) => Number.isInteger(v) && v >= 0 && v < size), `${id}: ${size} ${foot}`);
    assert.ok(frames.every((rows) => rows.length === size && rows.every((row) => [...row].length === size && [...row].every((l) => l === '.' || palette[l]))), id);
    assert.ok(Object.values(palette).every((c) => /^#[0-9a-f]{6}([0-9a-f]{2})?$/.test(c)), id);
    assert.ok(clips.now.length > 0);
    for (const steps of Object.values(clips)) for (const [n, ms, ...by] of steps) assert.ok(frames[n] && ms >= 80 && by.every(Number.isInteger), `${id}: ${n} ${ms} ${by}`);
    assert.ok(JSON.stringify(clips).length < 24_000, `${id} is not a long read`);
  }
});

test('it is asked for by a clip its sheet has, at a place in the land', () => {
  for (const sky of EVERY) for (const smokes of [false, true]) for (const pools of [false, true]) {
    const all = movingIn({ ...sky, smokes, pools });
    for (const { id, clip, at: [x, y] } of all) {
      assert.ok(Object.hasOwn(movingSheet(id, sky).clips, clip), `${id} ${clip}`);
      assert.ok(x > 0 && x < LAND.wide && y > 0 && y < LAND.tall, `${id} ${x} ${y}`);
    }
    assert.strictEqual(new Set(all.map(({ id, clip }) => `${id} ${clip}`)).size, all.length, 'no two go the same way');
  }
});

test('by day in fair weather a boat sails and gulls fly, and in a summer night there are fireflies', () => {
  const ids = (o) => [...new Set(movingIn(o).map(({ id, clip }) => (id.startsWith('boat') ? `${id} ${clip}` : id)))];
  assert.deepStrictEqual(ids({ season: 'autumn' }), ['sails', 'boat-1 now', 'boat-0 sails', 'gull']);
  assert.deepStrictEqual(ids({ season: 'summer', night: true }), ['sails', 'boat-1 now', 'boat-0 now', 'firefly']);
  assert.deepStrictEqual(ids({ season: 'winter', night: true }), ['sails', 'boat-1 now', 'boat-0 now']);
  assert.deepStrictEqual(ids({ season: 'summer', night: true, weather: 'storm' }), ['sails', 'boat-1 now', 'boat-0 now']);
  assert.deepStrictEqual(ids({ season: 'spring', weather: 'fog', smokes: true }), ['sails', 'boat-1 now', 'boat-0 now', 'smoke']);
  // In a storm the mill turns faster, and in fog there is no wind.
  const turns = (weather) => movingSheet('sails', { weather }).clips.now;
  assert.ok(turns('storm')[0][1] < turns(null)[0][1] && turns('storm').length === 8);
  assert.strictEqual(turns('fog').length, 1);
});

test('nothing of the land stands before a boat, wherever it is, not even its castle', () => {
  for (const season of SEASONS) for (const castle of [null, 0, 4]) {
    const sheet = movingSheet('boat-0', { season });
    const picture = garden({ season, houses: FULL, out: inLand({ to: 'sea', does: 'castle', stage: 0, snow: season === 'winter', castle, lie: [] }) });
    const bare = new Scene(LAND.wide, LAND.tall, { season });
    bare.spread('land', (x) => x);
    const plain = bare.pack();
    const rows = Array.from({ length: LAND.tall }, (_, y) => [[...picture.rows[y]], [...plain.rows[y]]]);
    const { from, is } = bare.of('land');
    let far = 0;
    // By night the one that sails lies at anchor, somewhere on its way.
    const boats = [false, true].flatMap((night) => movingIn({ season, night })).filter(({ id }) => id.startsWith('boat'));
    for (const m of boats) for (const { all } of paths(m, m.id === 'boat-0' ? sheet : movingSheet(m.id, { season }))) for (const [x, y] of all) {
      assert.strictEqual(picture.palette[rows[y][0][x]], plain.palette[rows[y][1][x]], `${season}: something stands at ${x}, ${y}`);
      assert.ok(from.near[from.cells[is.at + y * is.wide + x]] <= 2, `${season}: ${x}, ${y} is nearer than the water`);
      far = Math.max(far, x);
    }
    assert.ok(far > SAILING.to && far < LAND.wide, `${far}`);
    const [anchor] = boats.findLast(({ id }) => id === 'boat-0').at;
    assert.ok(anchor >= SAILING.from && anchor <= SAILING.to);
  }
});

test('a house is before the mill, and not behind its sails', () => {
  const at = (sheet, x, y) => sheet.frames.map((rows) => sheet.palette[[...(rows[y - SAILS[1] + sheet.foot[1]] || '')][x - SAILS[0] + sheet.foot[0]]] || null);
  const whole = movingSheet('sails', {});
  const window = [];
  for (let y = SAILS[1] - 13; y < SAILS[1] + 13; y++) for (let x = SAILS[0] - 13; x < SAILS[0] + 13; x++) window.push([x, y]);
  const none = garden({});
  for (const houses of [{ library: 0 }, { library: 2 }, { 'art-museum': 0 }, { 'art-museum': 1 }, FULL]) {
    const sheet = movingSheet('sails', { houses });
    const picture = garden({ houses });
    let covered = 0;
    for (const [x, y] of window) {
      const [is, was] = [picture, none].map(({ rows, palette }) => palette[[...rows[y]][x]]);
      // Where the picture is another one there is a house, or its shade on the ground under the mill.
      const [now, before] = [at(sheet, x, y), at(whole, x, y)];
      if (now.every((c, n) => c === before[n])) continue;
      assert.ok(now.every((c) => c === null) && is !== was, `${JSON.stringify(houses)}: ${x}, ${y}`);
      covered++;
    }
    for (const [x, y] of window) if (at(sheet, x, y).some(Boolean) && y < SAILS[1]) {
      const [is, was] = [picture, none].map(({ rows, palette }) => palette[[...rows[y]][x]]);
      assert.strictEqual(is, was, `${JSON.stringify(houses)}: the sails go over a house at ${x}, ${y}`);
    }
    if (houses === FULL) assert.ok(covered > 60, `${covered}`);
  }
  assert.ok(Object.values(PLACES).length === 4);
});

test('what stands in the corner by the mill is before its sails, whatever that is', () => {
  const houses = { library: 2 };
  let covered = 0;
  for (const season of ['summer', 'winter']) for (const night of [false, true]) {
    const none = garden({ houses, season, night });
    const whole = movingSheet('sails', { houses, season, night });
    const colours = (sheet, x, y) => sheet.frames.map((rows) => sheet.palette[[...rows[y]][x]] || null);
    for (const thing of Object.keys(THINGS)) {
      const home = [{ thing, corner: 'library', placed: true }];
      assert.strictEqual(byTheMill(home), thing);
      const picture = garden({ houses, season, night, home });
      const sheet = movingSheet('sails', { houses, season, night, beside: thing });
      for (let y = 0; y < sheet.size; y++) for (let x = 0; x < sheet.size; x++) {
        const [i, j] = [SAILS[0] - sheet.foot[0] + x, SAILS[1] - sheet.foot[1] + y];
        const [is, was] = [picture, none].map(({ rows, palette }) => palette[[...rows[j]][i]]);
        const [now, before] = [colours(sheet, x, y), colours(whole, x, y)];
        if (is !== was) { assert.ok(now.every((c) => c === null), `${thing}, ${season}, ${night}: the sails go over it at ${i}, ${j}`); covered += Number(before.some(Boolean)); } else if (now.some(Boolean)) assert.deepStrictEqual(now, before);
      }
    }
  }
  assert.ok(covered > 200, `${covered}`);
  // What is still in its paws, or somewhere else, covers nothing.
  assert.deepStrictEqual([byTheMill([]), byTheMill([{ thing: 'bench', corner: 'library', placed: false }]), byTheMill([{ thing: 'bench', corner: 'tree', placed: true }])], [null, null, null]);
});

test('each gull comes in at one end, goes out at the other, and comes back the other way round', () => {
  const { clips, frames } = movingSheet('gull', {});
  GULLS.forEach(({ from, to, right }, n) => {
    const steps = clips[n ? String(n) : 'now'];
    const gone = steps.flatMap(([picture], i) => (frames[picture].every((row) => /^\.+$/.test(row)) ? [i] : []));
    assert.strictEqual(gone.length, 2);
    const ways = [steps.slice(0, gone[0]), steps.slice(gone[0] + 1, gone[1])];
    ways.forEach((way, k) => {
      const east = right === (k === 0);
      assert.ok(way.every(([, , dx], i) => !i || (dx - way[i - 1][2]) * (east ? 1 : -1) === 2), 'without a jump');
      assert.ok(Math.min(...way.map((s) => s[2])) === 0 && Math.max(...way.map((s) => s[2])) >= to - from - 2);
      // Drawn it heads to the right.
      assert.ok(way.every(([picture]) => (picture < 4) === east));
    });
  });
});

test('its name says all that it looks like', () => {
  const names = new Map();
  for (const sky of SOME) for (const [houses, beside] of [[{}], [{ library: 0 }], [FULL], [FULL, 'gnome'], [FULL, 'bench']]) for (const id of MOVES) {
    const name = JSON.stringify(movingFrom(id, { ...sky, houses, beside }));
    const is = JSON.stringify(movingSheet(id, { ...sky, houses, beside }));
    if (names.has(name)) assert.strictEqual(is, names.get(name), name); else names.set(name, is);
  }
});

test('in a still picture of that the mill has its sails and the boats are on the sea', () => {
  const has = (p, name, x, y) => {
    const { from, is, rgb } = new Scene(0, 0, {}).of(name);
    const wants = [];
    for (let j = 0; j < is.tall; j++) for (let i = 0; i < is.wide; i++) { const c = from.cells[is.at + j * is.wide + i]; if (c) wants.push([x - is.foot[0] + i, y - is.foot[1] + j, `#${rgb[c].toString(16).padStart(6, '0')}`]); }
    return wants.every(([a, b, c]) => p.palette[[...p.rows[b]][a]] === c);
  };
  // The meadow has its place in column [stand], and the first row of grass in row [turf].
  const p = meadow({ spot: 'library' });
  assert.ok(has(p, 'sails', p.stand + SAILS[0] - 430, p.turf + SAILS[1] - 210));
  const land = garden({});
  assert.ok(!has(land, 'sails', ...SAILS), 'where it moves it is not in the picture as well');
});

test('a name every object answers to is no picture', () => {
  for (const id of ['constructor', 'toString', '__proto__', 'hasOwnProperty', '', 'nothing']) {
    assert.throws(() => movingSheet(id), { name: 'TypeError', message: `nothing that moves is called ${id}` });
    assert.throws(() => thought(id), { name: 'TypeError', message: `there is no picture called ${id}` });
    assert.throws(() => found(id, DAY, false), { name: 'TypeError', message: `there is no picture called ${id}` });
  }
});
