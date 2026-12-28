'use strict';
// The garden as a client gets it: finished pictures, and what in them is where. What is touched is
// what is seen, nothing moves that somebody has found once, and everything the family made has its place.

const { test } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
const { garden, compose, looksRight, LAND, SUNS, BOATS, TO_A_TREE, MOST_ELDERS, BEDS, STANDS, CORNERS, AWAY, bedFor, guestsOf } = require('../lib/buddy/garden');
const OUT = require('../lib/buddy/outside');
const { movingIn } = require('../lib/buddy/moving');
const { PARTS } = require('../art/walk');
const { Scene, piece } = require('../lib/buddy/drawn');
const { meadow } = require('../lib/buddy/meadow');
const L = require('../lib/buddy/land');
const { held, tale, thinks, brought, flagSheet, cosySheet, guestSheet, bundle, ROOM_IN_IT } = require('../lib/buddy/things');
const { THOUGHTS, FOUND, FOUND_FOOT, thought } = require('../lib/buddy/thoughts');
const MIND = require('../lib/buddy/mind');
const { KINDS } = require('../lib/buddy/days');
const C = require('../lib/buddy/postcards');
const { coverOf } = require('../lib/buddy/rooms');
const FR = require('../lib/buddy/frames');
const G = require('../lib/buddy/genome');
const { BUILDING_FOR, SCENES, isWhole } = require('../lib/buddy/works');
const { works } = require('./fixtures/buddy-works');
const { EVERY, SOME, inWords } = require('./fixtures/buddy-skies');

const HOUSES = Object.values(BUILDING_FOR);
const upTo = (n) => Array.from({ length: n }, (_, i) => i + 1);
const all = (size) => Object.fromEntries(HOUSES.map((h) => [h, size]));
const colourAt = (p, x, y) => p.palette[p.rows[y][x]];
/** Whether two places have no pixel in common. */
const apart = (q, o) => q.x + q.wide <= o.x || o.x + o.wide <= q.x || q.y + q.tall <= o.y || o.y + o.tall <= q.y;
/** The box round all that [p] has above row [foot], and between the columns [from] and [to], and [o], as wide, has not: [left, top, right]. */
function grown(p, o, foot, from = 0, to = p.wide) {
  let [left, top, right] = [p.wide, p.tall, 0];
  for (let y = 0; y < foot; y++) for (let x = from; x < to; x++) if (colourAt(p, x, y) !== colourAt(o, x, y)) [left, top, right] = [Math.min(left, x), Math.min(top, y), Math.max(right, x + 1)];
  return [left, top, right];
}
/** Whether a colour is as light as only snow is, by day. */
const isSnow = (c) => parseInt(c.slice(1, 3), 16) >= 190 && parseInt(c.slice(5), 16) >= 229;
/** All of a picture but the letters its colours have in it: these go by how much of each there is. */
const image = ({ rows, palette }) => rows.map((row) => [...row].map((c) => palette[c]).join());

/** A picture with a colour in every pixel, and [places] that lie in it. */
function assertWhole(p, what) {
  assert.strictEqual(p.rows.length, p.tall, what);
  const used = new Set();
  for (const row of p.rows) { assert.strictEqual(row.length, p.wide, what); for (const c of row) used.add(c); }
  assert.deepStrictEqual([...used].sort(), Object.keys(p.palette).sort(), what);
  for (const [letter, colour] of Object.entries(p.palette)) {
    assert.match(colour, /^#[0-9a-f]{6}$/, what);
    assert.ok(letter.length === 1 && letter !== '.' && JSON.stringify(letter).length === 3 && !/[\ud800-\udfff]/.test(letter), `${what}: ${letter} travels as it is`);
  }
  for (const q of p.places) assert.ok(q.x >= 0 && q.y >= 0 && q.wide > 0 && q.tall > 0 && q.x + q.wide <= p.wide && q.y + q.tall <= p.tall, `${what}: ${JSON.stringify(q)}`);
  assert.ok(p.seen[0] >= 0 && p.seen[0] < p.line && p.line + 40 < p.seen[1] && p.seen[1] < p.tall, what);
}

test('the garden is whole, whatever stands in it, by day and by night', () => {
  for (const night of [false, true]) for (const size of [undefined, 0, 1, 2]) for (const many of [0, 1, 3, 6, 7, 13]) {
    const what = `${night ? 'night' : 'day'}, houses of size ${size}, ${many} elders`;
    const p = garden({ night, houses: size === undefined ? {} : all(size), elders: upTo(many) });
    assertWhole(p, what);
    assert.strictEqual(p.night, night);
    assert.deepStrictEqual(p.places.filter((q) => q.of === 'house').map((q) => q.house), size === undefined ? [] : HOUSES);
    assert.deepStrictEqual(p.places.filter((q) => q.of === 'elder').map((q) => q.generation), upTo(many));
    assert.deepStrictEqual(p.places.filter((q) => q.of === 'shelter').map((q) => q.shelter), ['tent', 'cabin', 'hut']);
    // All that stands is in what has to be seen, and where the view goes.
    for (const q of p.places) assert.ok(q.y >= p.seen[0] && q.y + q.tall <= p.seen[1] && q.x >= p.walk[0] && q.x + q.wide <= p.walk[1], `${what}: ${JSON.stringify(q)}`);
    p.places.forEach((q, i) => { for (const o of p.places.slice(i + 1)) assert.ok(apart(q, o), `${what}: ${JSON.stringify([q, o])}`); });
    // The buddy, and an egg, are on the grass and before nothing.
    for (const [x, y] of [p.stand, p.egg]) {
      assert.ok(y > p.line + 8 && y < p.seen[1] && x > p.walk[0] + 16 && x + 16 < p.walk[1], what);
      assert.ok(p.places.every((q) => x < q.x || x >= q.x + q.wide || y < q.y || y >= q.y + q.tall), `${what}: something stands at ${x}, ${y}`);
    }
    assert.ok(p.floor[0] <= p.stand[1] && p.stand[1] <= p.floor[1] && p.floor[1] < p.seen[1], what);
    // One goes as far as the land does, by the sea. And no client takes a picture that is wider than this.
    assert.ok(p.walk[0] === 0 && p.walk[1] === p.wide && p.wide <= 4096, what);
  }
});

test('home goes on past the last of its houses, and nothing there tells where the hills begin again', () => {
  for (const season of L.SEASONS) {
    // Where the sky ends goes up and down like the hills, and nowhere by a step.
    const { sky } = compose({ season, night: true, feast: 'new-year' });
    const [from, to] = [790, 985];
    for (let x = from; x < to; x++) assert.ok(Math.abs(sky[x + 1] - sky[x]) <= 2, `${season}: from ${sky[x]} to ${sky[x + 1]} at ${x}`);
    // Nor are two columns beside each other more different there than others are.
    const { s } = compose({ season });
    const step = (x) => Array.from({ length: 45 }, (_, i) => 130 + i).filter((y) => s.cells[s.at(x, y)] !== s.cells[s.at(x + 1, y)]).length;
    const others = Array.from({ length: to - from }, (_, i) => from + i).filter((x) => Math.abs(x - 879) > 2).map(step);
    for (const x of [878, 879, 880]) assert.ok(step(x) <= Math.max(...others), `${season}: ${step(x)} at ${x}, and ${Math.max(...others)} elsewhere`);
  }
});

test('all that is further out is where it is from the end of home', () => {
  const from = (x) => x - LAND.home;
  assert.deepStrictEqual([LAND.home, LAND.wide, PARTS.map((p) => [p.land, from(p.from), from(p.to)]).slice(1)], [1060, 2645, [['clearing', 0, 475], ['alps', 475, 1010], ['coast', 1010, 1585]]]);
  const stands = (to) => Object.fromEntries(Object.entries(OUT.DOES[to]).filter(([, v]) => Array.isArray(v.at)).map(([does, { at }]) => [does, from(at[0])]));
  assert.deepStrictEqual(Object.keys(OUT.DOES).map(stands), [
    { fire: 278, fish: 301, castle: 390, paint: 318, look: 316, guitar: 286 },
    { fire: 802, fish: 698, castle: 798, paint: 812, look: 804, stars: 770, guitar: 810, kite: 812, ski: 720 },
    { fire: 1245, fish: 1158, castle: 1326, paint: 1415, look: 1350, stars: 1300, guitar: 1253, kite: 1318, surf: 1442 },
  ]);
  const of = { woods: 'clearing', mountains: 'alps', sea: 'coast' };
  for (const [to, all] of Object.entries(OUT.DOES)) {
    const { from: first, to: last } = PARTS.find((p) => p.land === of[to]);
    const inside = (x, what) => assert.ok(x > first && x < last, `${to}: ${what} at ${x}`);
    inside(AWAY[to][1], 'its shelter');
    for (const x of all.roam) inside(x, 'as far as it goes about');
    for (const k of ['castleAt', 'bucketAt']) if (all[k]) inside(all[k][0], k);
    for (const does of Object.keys(stands(to))) {
      const { stand, things, way } = OUT.placeOf(to, does);
      inside(stand[0], does);
      for (const p of way) inside(p.at[0], `${does}, on its way`);
      for (const q of things) if (!q.rides.length && q.id !== 'falling') inside(q.at[0], `${does}: ${q.id}`);
    }
    const { runs = [], stones = null, digs } = OUT.PLAYS[to];
    for (const x of [...runs, ...(stones ? [stones.at[0], ...stones.hops.map(([hop]) => hop)] : []), ...digs.map(([dig]) => dig)]) inside(x, 'a game');
  }
  // One sun over home, and one over each of the lands that have a sky. The boats are on the sea.
  const over = (x) => PARTS.find((p) => x >= p.from && x < p.to).land;
  assert.deepStrictEqual([SUNS.map(over), BOATS.map(([x]) => over(x))], [['hills', 'alps', 'coast'], BOATS.map(() => 'coast')]);
  // And what moves by itself is where that is drawn: none of it stands in the grass that is new.
  for (const { id, at: [x] } of movingIn({ season: 'summer', night: false, weather: null, smokes: true, flies: null })) assert.ok(x < 780 || x > LAND.home, `${id} at ${x}`);
});

test('for another tree the land goes on to the left, and looks the same from there on', () => {
  const [one, two, many] = [1, 2, 7].map((trees) => garden({ elders: upTo(trees * TO_A_TREE) }));
  assert.strictEqual(one.wide, LAND.wide);
  const by = two.wide - one.wide;
  assert.ok(by >= 120 && many.wide === one.wide + 6 * by);
  const column = (p, x) => p.rows.map((_, y) => colourAt(p, x, y)).slice(p.line, p.line + 80).join();
  for (const x of [700, 1_100, 1_700, 2_300]) assert.strictEqual(column(two, x + by), column(one, x), `${x}`);
  // There are as many of them as an app takes a picture of.
  assert.ok(garden({ elders: upTo(MOST_ELDERS) }).wide <= 4096 && garden({ elders: upTo(MOST_ELDERS + 1) }).wide > 4096);
  // As in a mirror: what is beside the place where it began is there twice.
  for (const x of [0, 5, 18]) assert.strictEqual(column(two, by - 1 - x), column(two, by + x), `${x}`);
});

test('the sky and the season change its colours, and nothing in it moves', () => {
  // Snow lies on top of something, and is a part of it then.
  const place = ({ y, tall, flag, ...q }) => ({ ...q, foot: y + tall, ...(flag && { flag: flag[0] }) });
  const shape = (p) => [p.wide, p.tall, p.line, p.walk, p.floor, p.stand, p.egg, p.places.map(place)];
  // A bush beside a house without its leaves is not as wide: that house is the same, to two pixels.
  const near = (p, q) => ['x', 'wide', 'foot'].every((k) => Math.abs(p[k] - q[k]) <= 2);
  const but = ({ x, wide, foot, ...q }) => q;
  const seen = new Map();
  const is = garden({ houses: all(1), elders: upTo(3) });
  assert.strictEqual(EVERY.length, 80);
  for (const sky of EVERY) {
    const p = garden({ ...sky, houses: all(1), elders: upTo(3) });
    assertWhole(p, inWords(sky));
    assert.deepStrictEqual([p.season, p.weather, p.night], [sky.season, sky.weather, sky.night]);
    if (sky.season === 'bare') {
      const [[its, ...at], [others, ...there]] = [p, is].map((q) => shape(q).reverse());
      assert.deepStrictEqual([at, its.map(but)], [there, others.map(but)], inWords(sky));
      its.forEach((q, i) => assert.ok(near(q, others[i]), `${inWords(sky)}: ${JSON.stringify([q, others[i]])}`));
    } else assert.deepStrictEqual(shape(p), shape(is), inWords(sky));
    p.places.forEach((q, i) => assert.ok(is.places[i].y - q.y >= 0 && is.places[i].y - q.y <= (sky.season === 'winter' ? 1 : 0), `${inWords(sky)}: ${JSON.stringify(q)}`));
    seen.set(JSON.stringify([p.palette, p.rows]), sky);
  }
  assert.strictEqual(seen.size, EVERY.length, 'no two are alike');
  assert.deepStrictEqual(garden({ season: 'summer', weather: null, night: false }), garden());
});

test('in winter there is snow on whatever has nothing over it, and at no other time: without any at home there is some in the mountains', () => {
  for (const season of L.SEASONS) {
    const p = garden({ season, houses: all(1), elders: upTo(2) });
    // On the first row there is of each of them that has a roof.
    const top = (q) => { for (let y = q.y; y < p.line; y++) { const x = q.x + (q.wide >> 1); if (colourAt(p, x, y) !== colourAt(p, x, q.y - 2)) return [x, y]; } return null; };
    for (const what of ['cabin', 'tent', 'hut']) {
      const q = p.places.find((o) => o.shelter === what);
      const at = top(q);
      assert.strictEqual(isSnow(colourAt(p, ...at)), season === 'winter' || (season === 'bare' && what === 'cabin'), `${season}: on the ${what}, ${at} is ${colourAt(p, ...at)}`);
    }
    // Between the crown of the family's tree and its foot, the trunk is dry.
    const nest = p.places.find((q) => q.of === 'elder');
    for (let row = nest.y + nest.tall; row < p.line; row++) assert.ok(!isSnow(colourAt(p, nest.tree[0], row)), `${season}: the trunk at ${row}`);
    // And the grass is white, or it is not.
    const ground = [];
    for (let x = 140; x < 780; x++) ground.push(isSnow(colourAt(p, x, p.line + 30)));
    assert.strictEqual(ground.filter(Boolean).length > 400, season === 'winter', season);
  }
});

test('what is in the air goes on beside itself, and comes with its season or with a weather', () => {
  for (const sky of EVERY) {
    const what = inWords(sky);
    const { air } = garden(sky);
    const veiled = ['fog', 'mist'].includes(sky.weather);
    assert.deepStrictEqual(meadow(sky).air, air, `${what}: the same in the meadow`);
    // Under a grey sky nothing falls, and in a winter without snow no flakes do.
    assert.strictEqual(air.length > 0, sky.weather ? sky.weather !== 'grey' : !['summer', 'bare'].includes(sky.season), what);
    for (const a of air) {
      assert.ok(a.rows.length === a.tall && a.rows.every((row) => row.length === a.wide && [...row].every((c) => c === '.' || a.palette[c])), what);
      assert.ok(Object.values(a.palette).every((c) => (veiled ? /^#[0-9a-f]{8}$/ : /^#[0-9a-f]{6}$/).test(c)), what);
      const drawn = a.rows.join('').replaceAll('.', '').length / (a.wide * a.tall);
      assert.ok(drawn > 0 && drawn < (veiled ? 0.8 : 0.08), `${what}: ${drawn}`);
      assert.strictEqual(a.by.length, 2);
      // Lightning is there for a moment and then not for a long while. All else moves, and never stands in the way.
      if (a.every) assert.ok(a.every >= 5_000 && a.by.every((n) => n === 0), what);
      else assert.ok(a.by.some((n) => n !== 0), what);
      if (a.sway) assert.ok(a.sway[0] > 0 && a.sway[1] >= 2_000, what);
    }
    assert.strictEqual(air.filter((a) => a.every).length, sky.weather === 'storm' && sky.season !== 'winter' ? 1 : 0, what);
  }
  // Nothing in it is cut off at an edge: put beside itself, every drop is as long as the others, or two of them have met.
  const { wide, tall, rows } = garden({ weather: 'storm' }).air[1];
  const wet = (x, y) => rows[(y + tall) % tall][(x + wide) % wide] !== '.';
  let drops = 0;
  for (let y = 0; y < tall; y++) for (let x = 0; x < wide; x++) {
    if (!wet(x, y) || wet(x, y - 1) || wet(x + 1, y - 1)) continue;
    let [at, long] = [x, 0];
    while (wet(at, y + long) || wet(at - 1, y + long)) { if (!wet(at, y + long)) at--; long++; }
    assert.ok(long >= 6, `a drop at ${x}, ${y} is ${long} long`);
    drops++;
  }
  assert.ok(drops >= 8, `${drops} drops`);
});

test('a house says where its door is, and where on its roof a flag is put up', () => {
  for (const size of [0, 1, 2]) {
    const p = garden({ houses: all(size) });
    const bare = garden();
    for (const q of p.places.filter((o) => o.of === 'house')) {
      const what = `${q.house}, size ${size}`;
      const [[dx, dy], [fx, fy]] = [q.door, q.flag];
      assert.ok(dx > q.x + 6 && dx < q.x + q.wide - 6 && dy >= q.y + q.tall - 5 && dy <= p.floor[0], `${what}: ${q.door}`);
      // That is where its picture has one.
      const { foot, door } = new Scene(0, 0).of(`${q.house} ${size}`).is;
      assert.strictEqual(dx, q.x + foot[0] + door[0], what);
      // There is roof at the flag's foot and only sky over it, as far as a flag is high.
      assert.notStrictEqual(colourAt(p, fx, fy), colourAt(bare, fx, fy), what);
      for (let y = fy - 1; y >= fy - 16; y--) assert.strictEqual(colourAt(p, fx, y), colourAt(bare, fx, y), `${what}: ${fx}, ${y}`);
      assert.ok(fy - 16 >= p.seen[0], `${what}: all of it is seen`);
      // Nor is there anything where it blows.
      for (let y = fy - 15; y < fy - 6; y++) for (let x = fx; x < fx + 12; x++) assert.strictEqual(colourAt(p, x, y), colourAt(bare, x, y), `${what}: ${x}, ${y}`);
    }
    assert.ok(p.places.filter((q) => q.of !== 'house').every((q) => 'door' in q === (q.of === 'shelter') && !('flag' in q)));
  }
});

test('and all of that door is known, for whoever comes so close that it opens', () => {
  for (const size of [0, 1, 2]) for (const night of [false, true]) {
    const p = garden({ houses: all(size), night });
    for (const q of p.places.filter((o) => ['house', 'shelter'].includes(o.of))) {
      const what = `${q.house || q.shelter}, size ${size}`;
      // A tent has only a flap of cloth, and in the music hall they play with the doors open.
      if (q.shelter === 'tent' || q.house === 'music-hall') { assert.ok(!('opens' in q), what); continue; }
      const [x, y, wide, tall, round] = q.opens;
      assert.ok(q.opens.every(Number.isInteger), `${what}: ${q.opens}`);
      assert.ok(wide >= 9 && wide <= 12 && tall >= 13 && tall <= 21 && round >= 0 && round <= tall / 2, `${what}: ${q.opens}`);
      assert.ok(Math.abs(x + wide / 2 - q.door[0]) <= 1 && y > q.y && y + tall <= q.door[1] && y + tall >= q.door[1] - (q.shelter === 'hut' ? 8 : 5), `${what}: ${q.opens} at ${q.door}`);
      // The hut stands a little over the ground. Something else is all round it: a frame, and nothing of the door goes on over that.
      const [left, right] = [x - 1, x + wide].map((at) => colourAt(p, at, y + tall - 4));
      assert.ok(![left, right].includes(colourAt(p, x + 1, y + tall - 4)), `${what}: ${[left, right]}`);
    }
  }
});

/** A flower in every bed: of each kind some, and now and then a bud. */
const inEveryBed = BEDS.map((_, bed) => ({ day: `day ${bed}`, bed, kind: [...KINDS, null][bed % 6] }));
/** Something brought home in every corner, all of it in its place: another thing there with every [turn]. */
const inEveryCorner = (turn = 0, placed = true) => Object.keys(CORNERS).map((corner, i, { length }) => ({ thing: Object.keys(FOUND)[(i + turn) % Object.keys(FOUND).length], corner, placed }));

test('where it stays when it is away is on its own land, and has a door on the way there', () => {
  const p = garden({ houses: all(2), elders: upTo(8) });
  const off = p.wide - LAND.wide;
  assert.deepStrictEqual([Object.keys(AWAY), Object.values(AWAY).map(([what]) => what)], [['woods', 'mountains', 'sea'], ['tent', 'cabin', 'hut']]);
  let before = off + LAND.home;
  for (const [what, x] of Object.values(AWAY)) {
    const q = p.places.find((o) => o.shelter === what);
    const { foot, door } = new Scene(0, 0).of(what).is;
    assert.deepStrictEqual([q.x + foot[0], q.door], [off + x, [off + x + door[0], p.places.find((o) => o.house === 'library').door[1]]], what);
    assert.ok(q.x > before + 100 && q.door[0] > q.x + 6 && q.door[0] < q.x + q.wide - 6, `${what}: ${JSON.stringify(q)}`);
    before = q.x + q.wide;
  }
});

test('wherever it likes it best there is room for it, and what it has brought home stands in its own corner', () => {
  assert.deepStrictEqual([Object.keys(STANDS).sort(), Object.keys(CORNERS).sort()], [Object.keys(MIND.SPOTS).sort(), Object.keys(MIND.CORNERS).sort()]);
  for (const [i, sky] of SOME.entries()) for (const elders of [0, 3, 9]) {
    const what = `${inWords(sky)}, ${elders} elders`;
    const o = { ...sky, houses: all(i % 3), elders: upTo(elders), flowers: inEveryBed };
    const [p, bare] = [garden({ ...o, home: inEveryCorner(i) }), garden(o)];
    assertWhole(p, what);
    const things = p.places.filter((q) => q.of === 'thing');
    assert.deepStrictEqual(things.map((q) => q.thing), inEveryCorner(i).map((h) => h.thing), what);
    assert.deepStrictEqual(p.places.filter((q) => q.of !== 'thing'), bare.places, `${what}: it moves nothing`);
    things.forEach((q, n) => {
      assert.ok(q.x >= p.walk[0] && q.x + q.wide <= p.walk[1] && q.y >= p.seen[0] && q.y + q.tall > p.line && q.y + q.tall <= p.seen[1], `${what}: ${JSON.stringify(q)}`);
      assert.ok(q.y + q.tall - 2 <= p.floor[0], `${what}: ${q.thing} stands behind whoever walks by, as it is painted`);
      const inTheWay = [...things.slice(n + 1), ...p.places.filter((x) => x.of === 'flower' || x.of === 'elder')].find((x) => !apart(q, x));
      assert.strictEqual(inTheWay, undefined, `${what}: ${JSON.stringify([q, inTheWay])}`);
      for (const { house, door } of p.places.filter((x) => x.of === 'house')) assert.ok(door[0] < q.x - 4 || door[0] > q.x + q.wide + 4, `${what}: ${q.thing} is before the door of ${house}`);
      // All of it is there, and it is painted where it says it is.
      const own = [];
      for (let y = q.y; y < q.y + q.tall; y++) for (let x = q.x; x < q.x + q.wide; x++) if (colourAt(p, x, y) !== colourAt(bare, x, y)) own.push([x, y]);
      assert.ok(own.length > 90, `${what}: ${q.thing}`);
    });
    // Nothing else in the picture is another. Snow lies on top of them.
    const cap = sky.season === 'winter' ? 1 : 0;
    const beside = [];
    for (let y = 0; y < p.tall; y++) for (let x = y % 3; x < p.wide; x += 3) if (colourAt(p, x, y) !== colourAt(bare, x, y) && !things.some((q) => x >= q.x && x < q.x + q.wide && y >= q.y - cap && y < q.y + q.tall)) beside.push([x, y]);
    assert.deepStrictEqual(beside, [], what);
  }
  // Each of its favourite places is on the grass, a way from every flower, and none is another's.
  const seen = Object.keys(STANDS).map((spot) => { const p = garden({ houses: all(1), elders: [1], flowers: inEveryBed, spot }); return [spot, p]; });
  for (const [spot, p] of seen) {
    const [x, y] = p.stand;
    assert.ok(x > p.walk[0] + 16 && x < p.walk[1] - 16 && y >= p.floor[0] && y <= p.floor[1], `${spot}: ${p.stand}`);
    assert.ok(p.places.filter((q) => q.of === 'flower').every((q) => q.x > x + 10 || q.x + q.wide < x - 10 || q.y > y || q.y + q.tall < y - 4), spot);
  }
  assert.strictEqual(new Set(seen.map(([, p]) => p.stand.join())).size, seen.length);
  const laid = Object.keys(STANDS).map((spot) => garden({ laid: true, spot }).stand.join());
  assert.strictEqual(new Set(laid).size, 1, 'with an egg it sits by that');
  assert.deepStrictEqual([garden({ spot: undefined }).stand, garden({ spot: 'the moon' }).stand], [STANDS.silo, STANDS.silo]);
});

test('what is on its way is not there yet, and the garden says where it goes', () => {
  for (const elders of [0, 9]) {
    const o = { houses: all(0), elders: upTo(elders) };
    const [there, coming, bare] = [garden({ ...o, home: inEveryCorner() }), garden({ ...o, home: inEveryCorner(0, false) }), garden(o)];
    assert.deepStrictEqual([coming.rows, coming.places, there.corners, bare.corners], [bare.rows, bare.places, {}, {}]);
    for (const q of there.places.filter((x) => x.of === 'thing')) {
      const [x, y] = coming.corners[q.thing];
      assert.ok(x >= q.x && x < q.x + q.wide && y === q.y + q.tall - 2, `${q.thing}: ${[x, y]} in ${JSON.stringify(q)}`);
    }
  }
});

test('a flower for every day stands in its own bed, on the grass and in nobody\'s way', () => {
  const PETALS = { special: '#c79bff', stormy: '#f4604f', busy: '#ffd23c', calm: '#7cc4ff', quiet: '#ffffff' };
  for (const sky of SOME) for (const elders of [0, 2, 7]) for (const laid of [false, true]) {
    const what = `${inWords(sky)}, ${elders} elders${laid ? ', an egg' : ''}`;
    const o = { ...sky, houses: all(1), elders: upTo(elders), laid };
    const [p, bare] = [garden({ ...o, flowers: inEveryBed }), garden(o)];
    assertWhole(p, what);
    const flowers = p.places.filter((q) => q.of === 'flower');
    assert.deepStrictEqual(flowers.map((q) => [q.day, q.kind]).sort(), inEveryBed.map((f) => [f.day, f.kind]).sort(), what);
    // They change nothing else in it. Its ball makes way for them.
    const { places, rows, palette, ball, ...rest } = p;
    const { places: others, rows: _, palette: __, ball: ___, ...same } = bare;
    assert.ok(flowers.every((q) => ball[0] < q.x - 3 || ball[0] > q.x + q.wide + 3 || ball[1] < q.y || ball[1] - 8 > q.y + q.tall), `${what}: the ball ${ball}`);
    assert.deepStrictEqual([rest, places.filter((q) => q.of !== 'flower')], [same, others], what);
    flowers.forEach((q, i) => {
      assert.ok(q.y >= p.line + 8 && q.y + q.tall <= p.seen[1] && q.x >= p.walk[0] && q.x + q.wide <= p.walk[1], `${what}: ${JSON.stringify(q)}`);
      for (const o2 of [...flowers.slice(i + 1), ...others]) assert.ok(apart(q, o2), `${what}: ${JSON.stringify([q, o2])}`);
      const colours = new Set();
      for (let y = q.y; y < q.y + q.tall; y++) for (let x = q.x; x < q.x + q.wide; x++) if (colourAt(p, x, y) !== colourAt(bare, x, y)) colours.add(colourAt(p, x, y));
      // By day it is open in the colour of its day, and at night all of them are closed.
      assert.strictEqual(colours.has(PETALS[q.kind]), !sky.night && q.kind !== null, `${what}: ${q.day}`);
    });
    // An egg, and whoever sits there, has the grass to itself.
    for (const [x, y] of [p.stand, p.egg]) assert.ok(flowers.every((q) => q.x > x + 10 || q.x + q.wide < x - 10 || q.y > y || q.y + q.tall < y - 4), `${what}: ${[x, y]}`);
  }
});

test('a new flower is put where somebody comes by, and never on another', () => {
  const none = new Set();
  const near = Array.from({ length: 60 }, (_, i) => bedFor(`day ${i}`, none, []));
  const end = garden().stand[0] + 140;
  assert.ok(near.every((n) => BEDS[n][0] < end), 'before there is a house, near the silo');
  assert.ok(new Set(near).size > 12, 'and not always in one place');
  assert.strictEqual(bedFor('day 1', none, []), near[1]);
  assert.ok(Array.from({ length: 60 }, (_, i) => bedFor(`day ${i}`, none, HOUSES)).some((n) => BEDS[n][0] > end + 200));
  const taken = new Set();
  for (let n = bedFor('x', taken, HOUSES); n !== null; n = bedFor('x', taken, HOUSES)) { assert.ok(!taken.has(n)); taken.add(n); }
  assert.strictEqual(taken.size, BEDS.length);
  assert.strictEqual(bedFor('x', new Set(BEDS.keys()), HOUSES), null);
});

test('its ball lies beside it on the grass, on no flower and not before its egg', () => {
  const near = ([x, y], [ox, oy], side, high) => Math.abs(x - ox) < side && Math.abs(y - oy) < high;
  for (const spot of Object.keys(STANDS)) for (const laid of [false, true]) for (let seed = 0; seed <= 40; seed += 4) {
    // From no flower to one in every bed.
    const flowers = BEDS.map((_, bed) => bed).filter((bed) => (bed * 7 + seed * 13) % 40 < seed).map((bed) => ({ day: `day ${bed}`, bed, kind: 'calm' }));
    const g = garden({ spot, laid, flowers, elders: upTo(seed % 9), houses: all(1) });
    const is = `${spot} ${laid} ${flowers.length}`;
    const off = g.stand[0] - (laid ? garden({ laid }).stand[0] : STANDS[spot][0]);
    assert.ok(g.ball[1] > g.stand[1] && g.ball[1] < g.seen[1] && Math.abs(g.ball[0] - g.stand[0]) >= 20 && Math.abs(g.ball[0] - g.stand[0]) <= 60, is);
    assert.ok(flowers.every(({ bed: n }) => !near(g.ball, [BEDS[n][0] + off, BEDS[n][1]], 9, 9)), is);
    if (laid) assert.ok(!near(g.ball, g.egg, 24, 14), is);
  }
});

test('beside its egg there is room for it to sit', () => {
  const [p, q] = [garden({ laid: true }), garden()];
  assert.deepStrictEqual([p.egg, p.places, p.rows], [q.egg, q.places, q.rows]);
  assert.ok(p.egg[0] - p.stand[0] >= 26 && p.egg[0] - p.stand[0] < 40 && Math.abs(p.egg[1] - p.stand[1]) < 5, `${p.stand}`);
});

test('who comes by goes with the hour and the season, and stays where one goes', () => {
  const kinds = (o) => [...new Set(guestsOf(o).map((g) => g.kind))].sort();
  assert.deepStrictEqual(['busy', '', 'slow'].map((hour) => kinds({ hour })), [['bee'], ['butterfly'], ['butterfly', 'snail']]);
  assert.deepStrictEqual(['busy', '', 'slow'].map((hour) => kinds({ hour, season: 'winter' })), [['robin'], [], ['robin']]);
  const sheet = guestSheet();
  for (const hour of ['busy', '', 'slow']) for (const season of L.SEASONS) for (const houses of [[], ['library'], HOUSES]) for (const elders of [0, 7]) for (const day of ['a', 'b', 'c']) {
    const o = { hour, season, day, houses, elders };
    const p = garden({ houses: Object.fromEntries(houses.map((h) => [h, 0])), elders: upTo(elders) });
    const guests = guestsOf(o);
    assert.deepStrictEqual(guestsOf(o), guests);
    for (const g of guests) {
      assert.ok(sheet.clips[g.kind], g.kind);
      assert.ok(g.x >= p.walk[0] && g.x <= p.walk[1] && g.y > p.line - 10 && g.y <= p.seen[1], `${JSON.stringify(o)}: ${JSON.stringify(g)}`);
    }
  }
  assert.notDeepStrictEqual(guestsOf({ hour: 'busy', day: 'a' }), guestsOf({ hour: 'busy', day: 'b' }));
});

test('what can be touched is where it is painted, and nothing is painted out of the view', () => {
  for (const night of [false, true]) {
    const bare = garden({ night });
    const [silo] = bare.places;
    // Below that there is its shade, on the grass and on the way that goes by there.
    const foot = bare.line - 2;
    for (const house of HOUSES) for (const size of [0, 1, 2]) {
      const what = `${house}, size ${size}, ${night ? 'night' : 'day'}`;
      const p = garden({ night, houses: { [house]: size } });
      const q = p.places.find((o) => o.house === house);
      const [left, top, right] = grown(p, bare, foot, silo.x + silo.wide + 12);
      if (night) assert.ok(left <= q.x + 2 && top <= q.y + 1 && right >= q.x + q.wide - 2, `${what}: its light goes further`);
      else assert.ok(left >= q.x && left <= q.x + 5 && Math.abs(top - q.y) <= 1 && right <= q.x + q.wide && right >= q.x + q.wide - 5, `${what}: ${[left, top, right]} in ${JSON.stringify(q)}`);
      assert.ok(q.y + q.tall >= bare.line + 5, `${what}: it stands on the ground`);
    }
    // The crown of the family's tree is wider and higher than its nests.
    for (const many of upTo(6)) {
      const p = garden({ night, elders: upTo(many) });
      const [left, top, right] = grown(p, bare, foot);
      assert.ok(left > p.walk[0] && right < p.walk[1] && top > p.seen[0] && top < Math.min(...p.places.filter((o) => o.of === 'elder').map((o) => o.y)), `${many} elders: ${[left, top, right]} in ${p.walk} and ${p.seen}`);
    }
  }
});

test('the silo is as large as the largest of the houses', () => {
  const silo = (houses) => { const p = garden({ houses }); const q = p.places.find((o) => o.of === 'silo'); return image(p).slice(q.y, p.line).map((row) => row.split(',').slice(q.x, q.x + q.wide).join()).join(); };
  assert.strictEqual(silo({}), silo({ library: 0 }));
  assert.strictEqual(silo({ library: 0, 'music-hall': 1 }), silo({ 'travel-museum': 1 }));
  assert.strictEqual(new Set([0, 1, 2].map((n) => silo({ library: n, 'art-museum': 0 }))).size, 3);
});

test('it starts with the silo and a young tree, and every house comes to its own place', () => {
  const first = garden();
  assert.deepStrictEqual(first.places.map((q) => q.of), ['silo', 'shelter', 'shelter', 'shelter']);
  assert.deepStrictEqual(garden(), first, 'the same each time');
  const middle = (p, house) => p.places.find((o) => o.house === house).door[0];
  const full = garden({ houses: all(0) });
  for (const house of HOUSES) {
    const alone = garden({ houses: { [house]: 0 } });
    assert.strictEqual(middle(alone, house), middle(full, house), house);
    assert.deepStrictEqual(alone.places[0], first.places[0], 'and the silo stays');
    assert.deepStrictEqual([alone.stand, alone.wide, alone.walk], [first.stand, first.wide, first.walk]);
  }
  assert.notDeepStrictEqual(garden({ houses: all(1) }).rows, full.rows);
  assert.notDeepStrictEqual(garden({ houses: all(2) }).rows, garden({ houses: all(1) }).rows);
});

test('the tree grows a branch with every generation, and none of its nests moves', () => {
  let before = [];
  for (const many of upTo(6)) {
    const nests = garden({ elders: upTo(many) }).places.filter((q) => q.of === 'elder');
    assert.deepStrictEqual(nests.slice(0, -1), before);
    assert.ok(nests.at(-1).y < (before.at(-1) || { y: 999 }).y, 'the youngest is the highest');
    before = nests;
  }
  // The seventh begins a tree of its own, beside the first, and all else goes along together.
  const [six, seven] = [garden({ elders: upTo(6), houses: all(0) }), garden({ elders: upTo(7), houses: all(0) })];
  // Up the trunk that has the youngest's nest.
  const isBark = (c) => { const [r, g, b] = [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16)); return r > g && r > b; };
  for (const p of [six, seven]) {
    const [x, y] = p.tree;
    const nest = p.places.findLast((q) => q.of === 'elder');
    assert.ok(Math.abs(nest.x + nest.wide / 2 - x) <= 40 && nest.y + nest.tall < y, `${x}, ${y} of ${JSON.stringify(nest)}`);
    for (let row = y - 30; row < y - 4; row++) assert.ok(isBark(colourAt(p, x, row)), `${x}, ${row}: ${colourAt(p, x, row)}`);
    assert.strictEqual(nest.x + 16 < x, looksRight(p === six ? 5 : 6), 'it looks at the trunk');
  }
  const by = seven.wide - six.wide;
  assert.deepStrictEqual(seven.places.filter((q) => q.of === 'elder').slice(0, 6), before);
  const on = ([x, y]) => [x + by, y];
  const along = (q) => ({ ...q, x: q.x + by, ...(q.door && { door: on(q.door) }), ...(q.opens && { opens: [q.opens[0] + by, ...q.opens.slice(1)] }), ...(q.flag && { flag: on(q.flag) }) });
  assert.deepStrictEqual(seven.places.filter((q) => q.of !== 'elder'), six.places.filter((q) => q.of !== 'elder').map(along));
  assert.deepStrictEqual([seven.stand[0], seven.walk[1]], [six.stand[0] + by, six.walk[1] + by]);
});

test('when it has grown there are flags up between the tree and the silo, and there is room for all who come', () => {
  for (const night of [false, true]) for (const n of [0, 1, 3, 4, 9]) {
    const what = `${n} old ones, ${night ? 'night' : 'day'}`;
    const [plain, p] = [false, true].map((party) => garden({ night, elders: upTo(n), party, houses: all(2) }));
    assertWhole(p, what);
    // The names make room for the string.
    const [was, is] = [plain, p].map(({ places }) => places.map(({ sign, ...it }) => it));
    assert.deepStrictEqual([plain.party, was, plain.seen, plain.stand], [null, is, p.seen, p.stand], what);
    // The flags are over the grass, right of the trunk and left of the silo, and nowhere else.
    const silo = p.places.find((q) => q.of === 'silo');
    const other = p.rows.flatMap((row, y) => [...row].flatMap((c, x) => (p.palette[c] === plain.palette[plain.rows[y][x]] ? [] : [[x, y]])));
    const [xs, ys] = [0, 1].map((i) => other.map((at) => at[i]));
    assert.ok(other.length > 200 && Math.min(...xs) >= p.tree[0] && Math.max(...xs) <= silo.x + 12 && Math.min(...ys) >= p.seen[0] && Math.max(...ys) < p.line, `${what}: ${[Math.min(...xs), Math.max(...xs), Math.min(...ys), Math.max(...ys)]}`);
    // Whoever is there stands on the grass, and before nobody else.
    const all4 = [p.party.at, ...p.party.seats];
    assert.strictEqual(all4.length, 4, what);
    for (const [x, y] of all4) assert.ok(y >= p.floor[0] && y <= p.floor[1] && x >= p.walk[0] + 16 && x <= silo.x + 16, `${what}: ${[x, y]}`);
    assert.ok(all4.every(([x, y], i) => all4.every(([ox, oy], j) => i === j || Math.abs(x - ox) >= 18)), what);
    // All of them are seen on a narrow phone.
    assert.ok(Math.max(...all4.map(([x]) => x)) - Math.min(...all4.map(([x]) => x)) <= 100, what);
    // And each of the old ones knows its own tree.
    for (const q of p.places.filter((e) => e.of === 'elder')) assert.ok(Math.abs(q.tree[0] - (q.x + 16)) < 60 && q.tree[1] === p.tree[1], `${what}: ${q.generation}`);
    if (n) assert.strictEqual(p.places.findLast((q) => q.of === 'elder').tree[0], p.tree[0], what);
  }
});

test('an elder sits in its nest to the pixel, by day and asleep by night', () => {
  const look = (i) => G.genomeFromSeed(crypto.createHash('sha256').update(`elder ${i}`).digest('hex'));
  for (const sky of SOME) {
    const { night, weather } = sky;
    const p = garden({ ...sky, elders: upTo(6) });
    const nest = piece('nest', sky);
    const [left, top] = [16 - nest.foot[0], FR.BRIM - nest.foot[1]];
    p.places.filter((q) => q.of === 'elder').forEach((q, n) => {
      const sheet = FR.elderSheet(look(n), { night, weather, right: looksRight(n) });
      const what = `${inWords(sky)}, nest ${n}`;
      assert.deepStrictEqual([sheet.size, Object.keys(sheet.clips)], [q.wide, ['now', 'petted']], what);
      for (const step of [...sheet.clips.now, ...sheet.clips.petted]) assert.ok(step.length === 2, `${what}: it stays in its nest`);
      const brim = [];
      for (const rows of sheet.frames) {
        assert.ok(rows.length === 32 && rows.every((r) => r.length === 32 && [...r].every((c) => c === '.' || sheet.palette[c])), what);
        assert.ok(rows.slice(0, FR.BRIM - 1).join('').replaceAll('.', '').length > 100, `${what}: somebody is in it`);
        brim.push(rows.slice(FR.BRIM - 1).join(''));
        // What is before it is the nest that is there already.
        rows.forEach((row, y) => [...row].forEach((c, x) => {
          const twig = x >= left && x < left + nest.wide && y >= top && y < top + nest.tall ? nest.cells[(y - top) * nest.wide + x - left] : null;
          assert.ok(twig || y < FR.BRIM || c === '.', `${what}: something hangs out of it at ${x}, ${y}`);
          if (twig) assert.deepStrictEqual([sheet.palette[c], colourAt(p, q.x + x, q.y + y)], [twig, twig], `${what}: ${x}, ${y}`);
        }));
      }
      assert.strictEqual(new Set(brim).size, 1, `${what}: and it never moves`);
    });
  }
  const right = FR.elderSheet(look(1), { right: true }).frames[0].slice(0, 23);
  assert.deepStrictEqual(right, FR.elderSheet(look(1)).frames[0].slice(0, 23).map((r) => [...r].reverse().join('')));
});

// ---- what is made --------------------------------------------------------------------------------------------------

test('the picture on a postcard is its own, and shows what it says', () => {
  const cards = SCENES.flatMap((scene) => upTo(12).map((i) => ({ scene, title: `Place ${i}`, tale: `Tale ${i}` })));
  const seen = new Map();
  for (const card of cards) {
    const { palette, rows } = C.picture(card);
    assert.ok(rows.length === C.TALL && rows.every((row) => row.length === C.WIDE && [...row].every((c) => palette[c])), card.scene);
    assert.ok(new Set(rows.join('')).size > 4, card.scene);
    assert.deepStrictEqual(C.picture(card), { palette, rows }, 'the same each time');
    seen.set(JSON.stringify([palette, rows]), card.scene);
  }
  for (const scene of SCENES) assert.ok([...seen.values()].filter((s) => s === scene).length > 5, `${scene}: they are not all alike`);
});

test('whatever is made can be carried, and a flag goes up', () => {
  for (const house of HOUSES) for (const w of works(house, 12)) {
    const it = held(w, coverOf(w));
    assert.ok(it.rows.length === it.tall && it.rows.every((row) => row.length === it.wide), `${w.kind} ${w.size}`);
    assert.ok(it.wide >= 12 && it.wide <= 26 && it.tall >= 5 && it.tall <= 26, `${w.kind} ${w.size}: ${[it.wide, it.tall]}`);
    assert.ok([...it.rows.join('')].every((c) => c === '.' || /^#[0-9a-f]{6}$/.test(it.palette[c])), w.kind);
    assert.ok(it.rows[0].replaceAll('.', '') && it.rows.at(-1).replaceAll('.', ''), 'it fills its picture');
  }
  const painting = (rows) => held({ kind: 'painting', palette: ['#010203', '#040506'], rows }, null);
  assert.deepStrictEqual([painting(['0'.repeat(24)]).wide, painting(Array(24).fill('0')).tall, painting(['0']).wide], [18, 18, 8], 'a strip, a column, a dot');
  for (const night of [false, true]) {
    const f = flagSheet(night);
    const [x, y] = f.foot;
    assert.deepStrictEqual(Object.keys(f.clips), ['now', 'up']);
    for (const [i] of [...f.clips.now, ...f.clips.up]) {
      const rows = f.frames[i];
      assert.ok(rows.length === f.size && rows.every((row) => row.length === f.size && [...row].every((c) => c === '.' || f.palette[c])));
      assert.notStrictEqual(rows[y][x], '.', 'its pole stands on the roof');
    }
    const high = ([i]) => f.frames[i].findIndex((row) => row[x] !== '.');
    assert.ok(f.clips.up.every((step, i) => !i || high(step) < high(f.clips.up[i - 1])), 'step by step');
    assert.strictEqual(new Set(f.clips.now.map(high)).size, 1);
    assert.ok(high(f.clips.now[0]) < high(f.clips.up.at(-1)));
  }
});

test('what it comes home with hangs over its shoulder, behind it', () => {
  const b = bundle();
  assert.ok(b.rows.length === b.tall && b.rows.every((row) => row.length === b.wide && [...row].every((c) => c === '.' || b.palette[c])));
  // A buddy is no wider than 16 to each side of where it stands, and most of that is itself: the cloth is up there beside its head.
  const [x, y] = b.foot;
  const reds = b.rows.flatMap((row, j) => [...row].flatMap((c, i) => (c !== '.' && b.palette[c] === '#e2544c' ? [[i - x, y - j]] : [])));
  assert.ok(reds.length > 40 && reds.every(([dx, up]) => dx >= 7 && dx <= 20 && up >= 10 && up <= 28), JSON.stringify(reds.filter(([dx, up]) => dx < 7 || dx > 20 || up < 10 || up > 28)));
});

/** [s] is a sheet: frames of one size, every colour known, every step a frame there is. */
function assertSheet(s, what) {
  assert.ok(s.frames.every((rows) => rows.length === s.size && rows.every((row) => row.length === s.size && [...row].every((c) => c === '.' || s.palette[c]))), what);
  for (const [name, steps] of Object.entries(s.clips)) assert.ok(steps.length && steps.every(([i, ms]) => s.frames[i] && ms > 0), `${what}, ${name}`);
}

test('an egg has a blanket and a lamp, which can be lit', () => {
  for (const night of [false, true]) {
    const s = cosySheet(night);
    const what = night ? 'night' : 'day';
    assertSheet(s, what);
    assert.deepStrictEqual(Object.keys(s.clips), ['now', 'lit']);
    const [fx, fy] = s.foot;
    /** How many pixels light is on. Only light lets through what is behind it. */
    const light = ([i]) => s.frames[i].join('').split('').filter((c) => c !== '.' && s.palette[c].length === 9).length;
    assert.strictEqual(s.clips.now.every((step) => light(step) > 500), night, `${what}: by itself it burns at night`);
    const lit = s.clips.lit.map(light);
    assert.ok(Math.max(...lit) > 1_500 && s.clips.lit.reduce((ms, step) => ms + step[1], 0) > 3_000, what);
    assert.ok(Object.values(s.palette).every((c) => /^#[0-9a-f]{6}([0-9a-f]{2})?$/.test(c)), what);
    for (const [i] of [...s.clips.now, ...s.clips.lit]) {
      const { rows } = { rows: s.frames[i] };
      assert.strictEqual(s.palette[rows[fy - 4][fx]].length, 7, 'the blanket is round the egg');
      assert.ok(rows.slice(0, fy - 8).every((row) => row[fx] === '.' || s.palette[row[fx]].length === 9), 'and not over it');
    }
  }
});

test('all it can think of has a picture that fits into its cloud, and all it can find one for its hands', () => {
  const clouds = Object.keys(THOUGHTS).map((id) => {
    const [t, it] = [thinks(id), thought(id)];
    assert.ok(it.wide <= ROOM_IN_IT && it.tall <= ROOM_IN_IT && it.cells.some((c) => c) && it.cells.every((c) => !c || /^#[0-9a-f]{6}$/.test(c)), id);
    assert.ok(t.rows.length === t.tall && t.rows.every((row) => row.length === t.wide && [...row].every((c) => c === '.' || t.palette[c])), id);
    assert.notStrictEqual(t.rows[t.foot[1] - 3][t.foot[0]], '.', `${id}: its end is over somebody's head`);
    return JSON.stringify(t);
  });
  assert.strictEqual(new Set(clouds).size, clouds.length);
  for (const id of Object.keys(FOUND)) for (const night of [false, true]) {
    const b = brought(id, night);
    assert.ok(b.rows.length === b.tall && b.rows.every((row) => row.length === b.wide && [...row].every((c) => c === '.' || /^#[0-9a-f]{6}$/.test(b.palette[c]))), id);
    assert.deepStrictEqual(b.foot, FOUND_FOOT);
    // It stands on its foot, and is no larger than the one who carries it.
    const rows = b.rows.map((row, y) => (row.replaceAll('.', '') ? y : -1)).filter((y) => y >= 0);
    assert.ok(rows.at(-1) === b.foot[1] + 1 && rows.length >= 14 && rows.length <= 36, `${id}: rows ${rows[0]} to ${rows.at(-1)}`);
  }
});

test('who comes by has a sheet, and what is told of is seen in a cloud', () => {
  const s = guestSheet();
  assertSheet(s, 'guests');
  assert.deepStrictEqual(Object.keys(s.clips), ['bee', 'butterfly', 'snail', 'robin']);
  for (const [name, steps] of Object.entries(s.clips)) assert.ok(new Set(steps.map(([i]) => i)).size === 2, `${name} moves`);
  for (const house of HOUSES) for (const w of works(house, 12)) {
    const t = tale(w, coverOf(w));
    assert.ok(t.rows.length === t.tall && t.rows.every((row) => row.length === t.wide && [...row].every((c) => c === '.' || t.palette[c])), w.kind);
    assert.notStrictEqual(t.rows[t.foot[1] - 3][t.foot[0]], '.', 'its end is over somebody\'s head');
    // All of what it is about is in it, with some of the cloud around.
    const it = held(w, coverOf(w));
    const [x, y] = [29 - (it.wide >> 1), 24 - (it.tall >> 1)];
    it.rows.forEach((row, j) => [...row].forEach((c, i) => { if (c !== '.') assert.strictEqual(t.palette[t.rows[y + j][x + i]], it.palette[c], `${w.kind} at ${[i, j]}`); }));
    for (const [i, j] of [[-1, 0], [it.wide, 0], [-1, it.tall - 1], [it.wide, it.tall - 1]]) assert.strictEqual(t.palette[t.rows[y + j][x + i]], '#ffffff', `${w.kind} ${[it.wide, it.tall]}`);
  }
});

test('a work that could not be drawn is no whole work', () => {
  const base = { id: 'w1', at: 1, generation: 1, maker: 'Veneiu', title: 'It', size: 'meal' };
  const tune = (notes, instrument = 'flute') => isWhole({ ...base, kind: 'tune', building: 'music-hall', instrument, notes });
  assert.ok(tune([['C4', 2], ['rest', 4]]));
  for (const notes of [[], [['rest', 4]], [['H4', 2]], [['C4', 5]], [['C4', NaN]], [['C4']], ['C4'], [['C9', 2]]]) assert.ok(!tune(notes), JSON.stringify(notes));
  for (const instrument of ['violin', '', null, 3, 'toString']) assert.ok(!tune([['C4', 2]], instrument), `${instrument}`);
  const postcard = (scene, tale = 'x') => isWhole({ ...base, kind: 'postcard', building: 'travel-museum', scene, tale });
  assert.ok(SCENES.every((scene) => postcard(scene)));
  assert.ok(!postcard('kitchen') && !postcard(null) && !postcard('constructor') && !postcard('sea', ''));
  const painting = (rows, palette = ['#010203']) => isWhole({ ...base, kind: 'painting', building: 'art-museum', rows, palette });
  assert.ok(painting(['0'.repeat(24)]));
  for (const rows of [[], [''], ['0'.repeat(25)], Array(25).fill('0'), ['0', '00'], ['x']]) assert.ok(!painting(rows), JSON.stringify(rows).slice(0, 60));
});
