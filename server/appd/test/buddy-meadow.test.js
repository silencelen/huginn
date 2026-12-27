'use strict';
// The picture behind the buddy on a phone: a part of its garden. A client cuts it to its own size and stands the
// buddy on it, so it has to be whole, and right for whatever is cut out of it.

const { test } = require('node:test');
const assert = require('node:assert');
const zlib = require('node:zlib');
const { meadow, indoors } = require('../lib/buddy/meadow');
const { partsOf, sitsIn, looksOut, room, WIDE } = require('../lib/buddy/rooms');
const { garden, looksRight, shiftOf, BEDS, STANDS, CORNERS, SAILS } = require('../lib/buddy/garden');
const G = require('../lib/buddy/genome');
const FR = require('../lib/buddy/frames');
const { EVERY: SKIES } = require('./fixtures/buddy-skies');
const { works } = require('./fixtures/buddy-works');

const HOUSES = ['library', 'art-museum', 'music-hall', 'travel-museum'];
const THINGS = ['lantern', 'flowerpot', 'bench', 'windmill', 'birdhouse', 'pumpkin', 'stones', 'gnome', 'mushroom'];
const upTo = (n) => Array.from({ length: n }, (_, i) => i + 1);

const [day, night] = [meadow(), meadow({ night: true })];
/** The meadow under every sky there can be. */
const EVERY = SKIES.map((sky) => meadow(sky));

test('in one of its houses it is as whole, and it stands there where it is in the room, also in the first corner of that', () => {
  for (const house of HOUSES) for (const n of [1, 4, 9, 24]) {
    const rooms = partsOf(house, works(house, n));
    for (const { at: [x, y] } of [sitsIn(rooms), ...(house === 'library' ? [looksOut(rooms)] : [])]) {
      const what = `${house} with ${n}: ${x}`;
      const m = indoors({ at: [x, y], wide: WIDE, parts: rooms[0].parts.map((p) => () => room(p, {})) });
      assert.deepStrictEqual([m.rows.length, ...new Set(m.rows.map((row) => row.length))], [m.tall, m.wide], what);
      const empty = Array.from({ length: m.wide }, (_, i) => i).filter((i) => m.rows.some((row) => !Object.hasOwn(m.palette, row[i])));
      assert.deepStrictEqual(empty, [], `${what}: these columns have nothing in them`);
      const its = room(rooms[0].parts[Math.floor(x / WIDE)], {});
      for (const up of [40, 20, 0]) assert.strictEqual(m.palette[m.rows[m.feet - up][m.stand]], its.palette[its.rows[y - up][x % WIDE]], `${what}, ${up} above its feet`);
    }
  }
});

const channel = (v) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
const luminance = (hex) => [1, 3, 5].reduce((sum, i, n) => sum + [0.2126, 0.7152, 0.0722][n] * channel(parseInt(hex.slice(i, i + 2), 16) / 255), 0);
const contrast = (a, b) => { const [hi, lo] = [luminance(a), luminance(b)].sort((x, y) => y - x); return (hi + 0.05) / (lo + 0.05); };

test('it is whole: every pixel has a colour, by day and by night, in every season and weather', () => {
  assert.strictEqual(EVERY.length, 80);
  for (const m of EVERY) {
    assert.strictEqual(m.rows.length, m.tall);
    const used = new Set();
    for (const row of m.rows) { assert.strictEqual(row.length, m.wide); for (const c of row) used.add(c); }
    assert.deepStrictEqual([...used].sort(), Object.keys(m.palette).sort());
    for (const [letter, colour] of Object.entries(m.palette)) {
      assert.match(colour, /^#[0-9a-f]{6}$/);
      assert.ok(letter.length === 1 && letter !== '.' && JSON.stringify(letter).length === 3 && !/[\ud800-\udfff]/.test(letter), `${letter} travels as it is`);
    }
    // It is sent packed: a phone does not mind this much.
    assert.ok(zlib.gzipSync(JSON.stringify(m)).length < 24_000, `${zlib.gzipSync(JSON.stringify(m)).length}`);
  }
});

test('it is the same meadow each time, and another by night', () => {
  assert.deepStrictEqual(meadow(), day);
  assert.deepStrictEqual(meadow({ night: true }), night);
  assert.deepStrictEqual([day.night, night.night], [false, true]);
  for (const m of EVERY) assert.deepStrictEqual([day.wide, day.tall, day.turf, day.stand], [m.wide, m.tall, m.turf, m.stand], 'the buddy does not move at bedtime');
  assert.strictEqual(new Set(EVERY.map((m) => JSON.stringify([m.palette, m.rows]))).size, EVERY.length, 'and no two are alike');
});

test('the buddy has grass under its feet, and can be cut out with sky over it', () => {
  const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
  const near = (p, q) => Math.hypot(...rgb(p).map((v, i) => v - rgb(q)[i])) < 60;
  // Its feet stand 12 rows under the turf in a widget, and 23 in a sheet: 32 columns of its picture, and room beside it.
  const about = (m) => m.rows.slice(m.turf + 14, m.turf + 25).map((row) => [...row.slice(m.stand - 11, m.stand + 11)].map((c) => m.palette[c]));
  const full = { houses: Object.fromEntries(HOUSES.map((house) => [house, 2])), elders: upTo(12), flowers: BEDS.map((_, bed) => ({ day: `day ${bed}`, bed, kind: 'busy' })), home: THINGS.map((thing, i) => ({ thing, corner: Object.keys(CORNERS)[i], placed: true })) };
  for (const m of EVERY) {
    assert.ok(m.turf + 23 < m.tall && m.turf >= 40);
    assert.ok(m.stand >= 28 && m.stand + 100 <= m.wide);
    const grass = about(m).flat();
    assert.ok(grass.filter((c) => near(c, m.ground)).length / grass.length > 0.7, `${m.season}, ${m.weather}, ${m.night}`);
    assert.ok(grass.includes(m.ground));
  }
  // Nothing that stands in the garden is where it stands, wherever that is and whatever there is.
  for (const spot of Object.keys(STANDS)) {
    const [bare, m] = [meadow({ spot }), meadow({ ...full, spot })];
    assert.notDeepStrictEqual([m.palette, m.rows], [bare.palette, bare.rows]);
    assert.deepStrictEqual(about(m), about(bare), spot);
  }
});

test('it is so much of the garden as there is round the buddy, to the pixel, and the old ones sit in their nests', () => {
  const sits = (generation) => FR.elderSheet(G.genomeFromSeed(`${generation}`.repeat(8)), { right: looksRight(generation - 1) });
  for (const [spot, many] of [['silo', 3], ['tree', 6], ['library', 8]]) {
    const what = { spot, elders: upTo(many), houses: { library: 1, 'art-museum': 0 }, flowers: BEDS.flatMap(([x], bed) => (Math.abs(x - STANDS[spot][0]) >= 18 && !(bed % 3) ? [{ day: `day ${bed}`, bed, kind: 'calm' }] : [])) };
    const [g, m, empty] = [garden(what), meadow({ ...what, sits: (n) => { const { palette, frames } = sits(n); return { palette, rows: frames[0] }; } }), meadow(what)];
    const [left, top] = [g.stand[0] - m.stand, g.line - m.turf];
    // In the garden the sails of the mill turn, and are not in the picture (moving.js).
    const [mx, my] = [shiftOf(many) + SAILS[0] - left, SAILS[1] - top];
    let seen = 0;
    for (let y = 0; y < m.tall; y++) for (let x = 0; x < m.wide; x++) {
      if (Math.abs(x - mx) <= 13 && Math.abs(y - my) <= 13) continue;
      const there = g.palette[g.rows[top + y][left + x]];
      assert.strictEqual(empty.palette[empty.rows[y][x]], there, `${spot}: ${x}, ${y}`);
      const elder = g.places.find((q) => q.of === 'elder' && left + x >= q.x && left + x < q.x + q.wide && top + y >= q.y && top + y < q.y + q.tall);
      if (m.palette[m.rows[y][x]] === there) continue;
      seen++;
      assert.ok(elder, `${spot}: there is nobody at ${x}, ${y}`);
      const { palette, frames } = sits(elder.generation);
      assert.strictEqual(m.palette[m.rows[y][x]], palette[frames[0][top + y - elder.y][left + x - elder.x]]);
    }
    assert.strictEqual(seen > 500, spot !== 'library', `${spot}: ${seen}`);
  }
});

test('words on its grass can be read', () => {
  for (const m of EVERY) assert.ok(contrast(m.ink, m.ground) >= 4.5, `${m.season}, ${m.weather}, ${m.night}: ${contrast(m.ink, m.ground)}`);
});
