'use strict';
// The rooms behind the garden's doors, as a client gets them: small at first and larger with what is made, and in each of them
// everything has its place, keeps it, and is seen there by day and by night.

const { test } = require('node:test');
const assert = require('node:assert');
const { partsOf, pictureOf, drawnFrom, room, seesFrom, height, ROOMS, ATTIC, MOST, WIDE } = require('../lib/buddy/rooms');
const { Scene } = require('../lib/buddy/drawn');
const W = require('../lib/buddy/walls');
const C = require('../lib/buddy/postcards');
const { SEASONS, WEATHERS } = require('../lib/buddy/land');
const { LAND } = require('../lib/buddy/garden');
const { isWhole, BUILDING_FOR, INSTRUMENTS, SCENES } = require('../lib/buddy/works');
const { works } = require('./fixtures/buddy-works');

const HOUSES = Object.keys(ROOMS);
/** Some numbers of works, with the look a room has with so many. */
const LOOKS = { cosy: [1, 4], bright: [5, 9], grand: [10, 17] };
/** With so many works each house has an attic. */
const MANY = { library: 280, 'art-museum': 50, 'music-hall': 44, 'travel-museum': 50 };
const NIGHT = { night: true };
const colourAt = (p, x, y) => p.palette[p.rows[y][x]];
const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
/** How light each pixel of a picture is. */
const lights = (p) => { const of = Object.fromEntries(Object.entries(p.palette).map(([letter, c]) => [letter, rgb(c).reduce((a, b) => a + b)])); return p.rows.map((row) => Array.from(row, (c) => of[c])); };
const apart = (q, o) => q.x + q.wide <= o.x || o.x + o.wide <= q.x || q.y + q.tall <= o.y || o.y + o.tall <= q.y;
const withWorks = (r) => r.parts.filter((p) => p.items.length);
const lookIn = (p) => (p.up ? 'attic' : p.look);
/** Of each pixel of a part whether one looks out through it, and whether the sun shines on it: neither is of the room itself. */
function ways(p) {
  const { cut } = W.LOOKS[lookIn(p)];
  const [clear, clouded] = [null, 'fog'].map((weather) => { const s = new Scene(WIDE, W.TALL - cut, { look: lookIn(p), top: cut, weather }); s.stamp(pictureOf(p), 0, 0); return s.cells; });
  return { out: (x, y) => clear[y * WIDE + x] < 0, sunny: (x, y) => clear[y * WIDE + x] !== clouded[y * WIDE + x] };
}
/** The mean of [of](column, row) over a box. */
function mean({ x, y, wide, tall }, of) { let sum = 0; for (let j = y; j < y + tall; j++) for (let i = x; i < x + wide; i++) sum += of(i, j); return sum / (wide * tall); }

/** A picture with a colour in every pixel, and places that lie in it. */
function assertWhole(p, what) {
  assert.strictEqual(p.rows.length, p.tall, what);
  const used = new Set();
  for (const row of p.rows) { assert.strictEqual(row.length, p.wide, what); for (const c of row) used.add(c); }
  assert.deepStrictEqual([...used].sort(), Object.keys(p.palette).sort(), what);
  for (const colour of Object.values(p.palette)) assert.match(colour, /^#[0-9a-f]{6}$/, what);
  assert.ok([p.ground, p.ink].every((c) => /^#[0-9a-f]{6}$/.test(c)) && /^#[0-9a-f]{8}$/.test(p.shade), what);
  assert.ok(p.crown > 0 && p.crown < p.seen[0] && p.seen[0] < p.line && p.line + 40 < p.seen[1] && p.seen[1] < p.tall, `${what}: ${[p.crown, p.seen, p.line, p.tall]}`);
  // The buddy is on the floor, in the middle, before something there: a rug, or a runner.
  assert.deepStrictEqual([p.stand[0], p.stand[1] > p.line && p.stand[1] < p.seen[1]], [WIDE / 2, true], what);
  assert.notStrictEqual(colourAt(p, p.stand[0], p.stand[1] - 1), p.ground, what);
  for (const q of p.places) assert.ok(q.x >= 0 && q.y >= p.seen[0] && q.wide > 0 && q.tall > 0 && q.x + q.wide <= p.wide && q.y + q.tall <= p.seen[1], `${what}: ${JSON.stringify(q)}`);
}

test('everything the family made has a place of its own in its house\'s room, from the left to the right', () => {
  for (const house of HOUSES) for (const n of [1, 2, 4, 5, 6, 9, 10, 40, 130]) {
    const its = works(house, n);
    const rooms = partsOf(house, its);
    const [{ parts, newest, end }] = rooms;
    const found = [];
    // The eldest are in the attic, if there is one.
    for (const { name, parts: all } of rooms.toReversed()) all.forEach((part, at) => {
      const p = room(part);
      const what = `${name}, part ${at} of ${all.length}, ${n} works`;
      assertWhole(p, what);
      assert.deepStrictEqual([p.wide, part.up], [WIDE, name !== house], what);
      p.places.forEach((q, i) => {
        if (part.ladder) return assert.deepStrictEqual([q.of, i, part.items], ['ladder', 0, []], what);
        found.push(q.id);
        assert.deepStrictEqual([q.of, q.title, q.maker], ['work', its.find((w) => w.id === q.id).title, 'Veneiu'], what);
        assert.ok(q.y + q.tall <= p.line, `${what}: on the wall ${JSON.stringify(q)}`);
        for (const o of p.places.slice(i + 1)) assert.ok(apart(q, o), `${what}: ${JSON.stringify([q, o])}`);
        return undefined;
      });
    });
    assert.deepStrictEqual(found, its.map((w) => w.id), house);
    // The last one is where the room says it is, and there are some parts after it to live in.
    const last = parts.findLastIndex((p) => p.items.length);
    const q = room(parts[last]).places.at(-1);
    assert.ok(newest >= last * WIDE + q.x - 1 && newest <= last * WIDE + q.x + q.wide, `${house}: ${newest}`);
    assert.deepStrictEqual([end, parts.length - last > 3], [parts.length * WIDE, true], `${house}, ${n}`);
  }
});

test('a house begins small and cosy, is open to the garden after a few works, and like a palace after ten', () => {
  assert.deepStrictEqual([1, 4, 5, 9, 10, 900].map(W.lookOf), ['cosy', 'cosy', 'bright', 'bright', 'grand', 'grand']);
  const sky = {};
  for (const [look, numbers] of Object.entries(LOOKS)) for (const house of HOUSES) for (const n of numbers) {
    const [{ parts }] = partsOf(house, works(house, n));
    assert.ok(parts.every((p) => p.look === look && !p.up), `${house} with ${n}`);
    // Each is larger than the one before: longer, and higher.
    const { cut, parts: least } = W.LOOKS[look];
    assert.ok(parts.length >= least && room(parts[0]).tall === W.TALL - cut, `${house} with ${n}: ${parts.length}`);
    for (const p of parts) { const { out } = ways(p); sky[look] = (sky[look] || 0) + mean({ x: 0, y: 0, wide: WIDE, tall: W.FLOOR - cut }, (x, y) => (out(x, y) ? 1 : 0)) / parts.length; }
  }
  const { cosy, bright, grand } = W.LOOKS;
  assert.ok(cosy.parts < bright.parts && bright.parts < grand.parts && cosy.cut > bright.cut && bright.cut > grand.cut, 'longer and higher');
  assert.ok(sky.bright > sky.cosy * 3 && sky.bright > sky.grand * 2, `${JSON.stringify(sky)}: that one is the most open`);
});


test('nothing hangs or stands where its wall has not kept a place for it', () => {
  // Each place is as large as the largest that could go there (art/rooms.js lets nothing else be in it).
  for (const house of HOUSES) for (const n of [4, 9, 17]) for (const size of ['snack', 'feast']) for (const p of withWorks(partsOf(house, works(house, n, size))[0])) {
    const { cut } = W.LOOKS[p.look];
    const kept = W.largest(p.look, house, W.WALLS[p.look][house].works[p.kind]);
    for (const q of room(p).places) for (const [x, y] of [[q.x, q.y], [q.x + q.wide - 2, q.y], [q.x, q.y + q.tall - 1], [q.x + q.wide - 2, q.y + q.tall - 1]]) {
      const [x0, x1, y0, y1] = [Math.min(...kept.map((k) => k[0])), Math.max(...kept.map((k) => k[2])), Math.min(...kept.map((k) => k[1])), Math.max(...kept.map((k) => k[3]))];
      assert.ok(x >= x0 && x < x1 && y + cut >= y0 - 1 && y + cut < y1, `${p.look} ${house}, ${n} ${size}s: ${JSON.stringify(q)}`);
      const own = kept.filter((k) => k[0] < q.x + q.wide && k[2] > q.x && k[1] - cut < q.y + q.tall && k[3] - cut > q.y);
      assert.ok(own.length > 0, `${p.look} ${house}: ${JSON.stringify(q)}`);
    }
  }
});

test('through its windows one sees what it is like outside, and nothing else in a room goes by that', () => {
  const summer = { season: 'summer' };
  const others = [...SEASONS.filter((s) => s !== 'summer').map((season) => ({ season })), ...WEATHERS.map((weather) => ({ season: 'summer', weather }))];
  for (const [house, n] of [['library', 4], ['art-museum', 9], ['music-hall', 9], ['travel-museum', 17], ['library', 17], ['art-museum', MANY['art-museum']]]) for (const { name, parts } of partsOf(house, works(house, n))) {
    let seen = 0;
    for (const p of parts) {
      const { out: through, sunny } = ways(p);
      const was = room(p, summer);
      for (const sky of others) {
        const now = room(p, sky);
        let [out, all] = [0, 0];
        for (let y = 0; y < was.tall; y++) for (let x = 0; x < WIDE; x++) {
          const other = colourAt(was, x, y) !== colourAt(now, x, y);
          if (through(x, y)) { all++; if (other) out++; } else if (other && !(sky.weather && sunny(x, y))) assert.fail(`${name}, ${pictureOf(p)}, ${JSON.stringify(sky)}: ${x}, ${y} is not outside`);
        }
        // Where the windows are large, tunes hang before them.
        if (all) assert.ok(out > all * 0.4, `${name}, ${pictureOf(p)}, ${JSON.stringify(sky)}: ${out} of ${all}`);
        seen += all;
      }
    }
    assert.ok(seen > 1000, `${name} with ${n}: there is a window somewhere`);
  }
});

test('however long a room gets, there is land behind all of its windows', () => {
  for (const house of HOUSES) for (let n = 0; n < 400; n++) {
    const [here, next] = [n, n + 1].map((part) => seesFrom(house, part, LAND.wide));
    assert.ok(here >= 0 && here + WIDE <= LAND.wide, `${house}, part ${n}: ${here}`);
    assert.ok(here !== next && Math.abs(next - here) <= 40, `${house}, part ${n}: ${here} and then ${next}`);
  }
});

test('by night there is lamplight in a room: all that was made is seen, and it goes on from one part into the next', () => {
  for (const house of HOUSES) for (const n of [4, 9, 17, MANY[house]]) for (const { name, parts } of partsOf(house, works(house, n))) {
    const [day, night] = [parts.map((p) => room(p)), parts.map((p) => room(p, NIGHT))];
    const [byDay, byNight] = [day.map(lights), night.map(lights)];
    const share = (i, box) => mean(box, (x, y) => byNight[i][y][x]) / mean(box, (x, y) => byDay[i][y][x]);
    parts.forEach((p, i) => {
      const what = `${name} with ${n}, part ${i}`;
      const { tall, places, stand, seen, crown } = day[i];
      assert.deepStrictEqual(night[i].places, places, what);
      for (const q of places) assert.ok(share(i, q) > 0.7, `${what}: ${JSON.stringify(q)} is at ${share(i, q)}`);
      assert.ok(share(i, { x: 0, y: tall - 30, wide: WIDE, tall: 30 }) < 0.68, `${what}: it is dark in the corners`);
      assert.ok(share(i, { x: stand[0] - 16, y: stand[1] - 16, wide: 32, tall: 18 }) > 0.9, `${what}: and light where the buddy stands`);
      if (i) assert.ok(Math.abs(share(i - 1, { x: WIDE - 1, y: crown, wide: 1, tall: seen[1] - crown }) - share(i, { x: 0, y: crown, wide: 1, tall: seen[1] - crown })) < 0.06, `${what}: there is an edge in the light`);
    });
  }
});

test('of every part a client knows a column of its wall and its floor with nothing before them', () => {
  for (const house of HOUSES) for (const n of [1, 4, 9, 17, MANY[house]]) for (const { name, parts } of partsOf(house, works(house, n))) for (const p of parts) {
    const what = `${name} with ${n}, ${pictureOf(p)}`;
    const it = room(p);
    const column = (q) => Array.from({ length: q.tall }, (_, y) => colourAt(q, it.bare, y));
    assert.ok(it.bare >= 0 && it.bare < WIDE && it.places.every((q) => it.bare < q.x || it.bare >= q.x + q.wide), `${what}: ${it.bare}`);
    assert.ok(new Set(column(it).slice(it.crown)).size > 3 && colourAt(it, it.bare, it.line - 1) !== colourAt(it, it.bare, it.line + 6), what);
    // Whatever is made there, that stays as it is.
    if (p.items.length) assert.deepStrictEqual(column(room({ ...p, items: [] })), column(it), what);
  }
});

test('a part has another name only when it is another picture', () => {
  // From one work on, past all three looks, and up to where the attic begins.
  const numbers = [...Array.from({ length: 20 }, (_, i) => i + 1), ...Array.from({ length: 13 }, (_, i) => i + 27)];
  for (const [sky, houses] of [[{}, HOUSES], [NIGHT, ['music-hall']]]) {
    const prints = new Map();
    const print = (p) => { const name = JSON.stringify([drawnFrom(p, sky), p.items.map(({ work }) => work.id)]); if (!prints.has(name)) prints.set(name, JSON.stringify(room(p, sky))); return [name, prints.get(name)]; };
    for (const house of houses) {
      const all = works(house, 45);
      let before = new Map();
      for (const n of numbers) {
        const now = new Map(partsOf(house, all.slice(0, n)).flatMap(({ name, from, parts }) => parts.map((p, i) => [p.ladder ? `${name} ladder` : `${name} ${from + i}`, print(p)])));
        // By night the light of the parts beside it counts, whether or not that is another than before.
        for (const [at, [name, picture]] of now) if (before.has(at)) { const [same, alike] = [before.get(at)[0] === name, before.get(at)[1] === picture]; assert.ok(sky.night ? !same || alike : same === alike, `${at} with ${n} works: ${[same, alike]}`); }
        before = now;
      }
      // Nor does one name stand for two: each is drawn anew from a part that has it.
      for (const { parts } of partsOf(house, all)) for (const p of parts) assert.strictEqual(JSON.stringify(room(p, sky)), print(p)[1], house);
    }
  }
});

test('something new is put after what is there, and moves none of it while the room has the same look', () => {
  for (const house of HOUSES) for (const [from, to] of Object.values(LOOKS)) {
    const [[few], [more]] = [partsOf(house, works(house, from)), partsOf(house, works(house, to))];
    const places = (r) => r.parts.flatMap((part, i) => room(part).places.map((q) => [i, q]));
    assert.deepStrictEqual(places(more).slice(0, from), places(few), `${house}, ${from} and ${to}`);
    const full = few.parts.findLastIndex((p) => p.items.length);
    for (let i = 0; i < full; i++) assert.deepStrictEqual(room(more.parts[i]).rows, room(few.parts[i]).rows, `${house}: part ${i} is as it was`);
    assert.deepStrictEqual(room(few.parts[0]), room(few.parts[0]), 'the same each time');
  }
});

test('a room has a greatest length: with one wall more the eldest goes up to the attic, and hangs there as it did', () => {
  for (const house of HOUSES) {
    const all = works(house, 900);
    const at = (n) => partsOf(house, all.slice(0, n));
    // The first work there is no room for downstairs.
    let [few, many] = [1, 900];
    while (many - few > 1) { const n = (few + many) >> 1; if (at(n).length > 1) many = n; else few = n; }
    const [before, ...none] = at(many - 1);
    assert.deepStrictEqual([none, before.name, before.from, withWorks(before).length, before.parts.some((p) => p.ladder)], [[], house, 0, MOST, false], house);

    const [down, up, ...more] = at(many);
    assert.deepStrictEqual([more, down.name, up.name], [[], house, house + ATTIC]);
    assert.deepStrictEqual([withWorks(down).length, withWorks(up).length], [MOST, 1], `${house}: one of them is up there`);
    // What hung on that wall is where it was, on other planks. All the others stay as they are.
    const inHouse = (p) => { const { cut } = W.LOOKS[lookIn(p)]; return room(p).places.map((q) => [q.id, q.x + q.wide / 2, Math.round(q.y + q.tall / 2) + cut]); };
    inHouse(up.parts[0]).forEach(([id, x, y], i) => { const [was, x0, y0] = inHouse(before.parts[0])[i]; assert.ok(id === was && Math.abs(x - x0) < 3 && Math.abs(y - y0) < 4, `${house}: ${[id, x, y]} was ${[was, x0, y0]}`); });
    for (const p of withWorks(down).slice(0, -2)) assert.deepStrictEqual(room(p), room(before.parts[p.part]), `${house}: wall ${p.part}`);

    // A ladder at the room's left end leads there, and one after the last wall up there leads down again.
    assert.deepStrictEqual([down.parts.findIndex((p) => p.ladder), up.parts.findIndex((p) => p.ladder)], [0, 1]);
    for (const [r, i, to] of [[down, 0, up.name], [up, 1, house]]) {
      const p = room(r.parts[i]);
      const [q, ...rest] = p.places;
      assert.deepStrictEqual([q.of, q.house, rest], ['ladder', to, []], r.name);
      assert.ok(q.wide >= 16 && q.tall >= 24, `${r.name}: ${JSON.stringify(q)}`);
      assert.ok(q.x > 16 && Math.abs(q.x + q.wide / 2 - p.stand[0]) > 16, `${r.name}: the buddy does not stand before it`);
    }
    const ladder = room(up.parts[1]).places[0];
    assert.ok(up.newest >= WIDE + ladder.x && up.newest <= WIDE + ladder.x + ladder.wide && up.end === up.parts.length * WIDE, `${house}: one comes in where the ladder is`);
    assert.ok(down.newest > WIDE * MOST && down.newest < WIDE * (MOST + 1), `${house}: ${down.newest}`);

    // However much a family makes, downstairs there is never more.
    const [long, old] = at(900);
    assert.ok(long.parts.length === down.parts.length && withWorks(long).length === MOST, house);
    // By its number each of them is found again.
    for (const r of [before, down, up, long, old]) r.parts.forEach((p, i) => { if (p.items.length) assert.strictEqual(r.from + i, p.part, `${r.name} of ${r.parts.length}`); });
    assert.deepStrictEqual([...withWorks(old), ...withWorks(long)].flatMap((p) => p.items.map((i) => i.work.id)), all.map((w) => w.id));
  }
});

/** Works of [house] with [last] after them, in each of the looks: the part that one is in, and its place there. */
const inEach = (house, last) => [0, 4, 9].map((n) => { const p = withWorks(partsOf(house, [...works(house, n), last])[0]).at(-1); const it = room(p); return { p, it, q: it.places.at(-1) }; });

test('works of every shape hang whole', () => {
  const base = { at: 1, generation: 1, maker: 'Veneiu', title: 'It', size: 'feast' };
  const odd = [
    { kind: 'painting', palette: ['#010203'], rows: ['0'.repeat(24)] },
    { kind: 'painting', palette: ['#010203'], rows: Array(24).fill('0') },
    { kind: 'painting', palette: ['#010203'], rows: ['0'] },
    { kind: 'painting', palette: Array.from({ length: 8 }, (_, i) => `#0${i}0${i}0${i}`), rows: ['01234567', '........'] },
    { kind: 'tune', instrument: 'flute', notes: [['A4', 1]] },
    { kind: 'tune', instrument: 'console', notes: [['rest', 8], ['Cb3', 1], ['rest', 8]] },
    { kind: 'tune', instrument: 'music box', notes: Array.from({ length: 64 }, (_, i) => [i % 2 ? 'B#6' : 'Cb3', 1]) },
    { kind: 'text', body: 'x' },
    { kind: 'text', body: 'x'.repeat(3000), size: 'something new' },
    ...['constructor', 'toString', '__proto__'].flatMap((size) => [{ kind: 'text', body: 'x', size }, { kind: 'tune', instrument: 'flute', notes: [['A4', 1]], size }, { kind: 'postcard', scene: 'moon', tale: 'x', size }]),
    ...SCENES.map((scene) => ({ kind: 'postcard', scene, tale: 'x' })),
  ].map((w, i) => ({ ...base, ...w, building: BUILDING_FOR[w.kind], id: `w${1000 + i}` }));
  for (const w of odd) {
    assert.ok(isWhole(w), JSON.stringify(w).slice(0, 90));
    for (const { p, it, q } of inEach(w.building, w)) { assertWhole(it, `${w.id}, ${p.look}`); assert.strictEqual(q.id, w.id); }
  }
  // Each colour of a painting is in the picture, where its frame is.
  for (const { p, it, q } of inEach('art-museum', odd[3])) {
    const seen = new Set();
    for (let y = q.y; y < q.y + q.tall; y++) for (let x = q.x; x < q.x + q.wide; x++) seen.add(colourAt(it, x, y));
    for (const colour of odd[3].palette) assert.ok(seen.has(colour), `${p.look}: ${colour}`);
  }
  assert.deepStrictEqual(['C4', 'A4', 'B3', 'C#4', 'Db4', 'Cb4'].map(height), [60, 69, 59, 61, 61, 59]);
});

test('a tune says where each of its notes hangs, in the order they are heard', () => {
  const notes = [['C4', 2], ['rest', 4], ['G#5', 1], ['Bb3', 8], ['C4', 2]];
  for (const size of ['snack', 'meal', 'feast']) for (const { p, it, q } of inEach('music-hall', { id: 'w1000', at: 1, kind: 'tune', title: 'It', maker: 'Veneiu', building: 'music-hall', size, instrument: 'console', notes })) {
    const what = `${p.look}, ${size}`;
    assert.strictEqual(q.notes.length, 4, what);
    assert.deepStrictEqual(q.notes.map(([x]) => x), q.notes.map(([x]) => x).toSorted((a, b) => a - b));
    for (const [i, [x, y, wide]] of q.notes.entries()) {
      assert.ok(x > q.x && x + wide < q.x + q.wide && y > q.y && y + 2 < q.y + q.tall, `${what}: ${[x, y, wide]}`);
      // The whole of the note is there, in one colour, and nothing of it is beside that.
      const seen = new Set([...it.rows[y].slice(x, x + wide), ...it.rows[y + 1].slice(x, x + wide)]);
      assert.strictEqual(seen.size, 1, `${what}, note ${i}`);
      const [ink] = seen;
      assert.ok(![it.rows[y][x - 1], it.rows[y][x + wide]].includes(ink), `${what}, note ${i}`);
    }
    // The higher, the higher up, and the same note is at the same height.
    const [c, g, b, again] = q.notes.map(([, y]) => y);
    assert.ok(g < c && c < b && again === c, `${what}: ${[c, g, b, again]}`);
  }
  assert.deepStrictEqual(room(partsOf('library', works('library', 3))[0].parts[0]).places.map((q) => 'notes' in q), [false, false, false]);
});

test('a book says where it is on its shelf, and how it is bound: large as well, for whoever takes it out', () => {
  for (const [look, some] of Object.entries({ ...LOOKS, attic: [MANY.library] })) for (const n of some) {
    const rooms = partsOf('library', works('library', n));
    for (const sky of [{}, NIGHT]) for (const p of withWorks(rooms.at(-1))) {
      const it = room(p, sky);
      const what = `${look}, ${n} books`;
      for (const q of it.places.filter((o) => o.of === 'work')) {
        const [x, y, wide, tall] = q.book;
        assert.ok(x >= q.x && y >= q.y && x + wide <= q.x + q.wide && y + tall <= q.y + q.tall && wide >= 4 && tall >= 11, `${what}: ${JSON.stringify(q)}`);
        assert.ok(['story', 'poem'].includes(q.form), what);
        const large = it.covers[q.cover];
        assert.deepStrictEqual([large.wide, large.tall, large.rows.length, large.rows.every((row) => row.length === large.wide)], [34, 44, 44, true], what);
        // Every pixel of it has a colour: there is no hole in a book.
        assert.ok(large.rows.every((row) => [...row].every((c) => /^#[0-9a-f]{6}$/.test(large.palette[c]))), what);
      }
      // And no other: a shelf does not say how the books of another one are bound.
      assert.deepStrictEqual(Object.keys(it.covers).sort(), [...new Set(it.places.filter((q) => q.cover).map((q) => q.cover))].sort(), what);
    }
  }
  // What hangs on a wall is large enough as it is.
  for (const house of HOUSES.filter((h) => h !== 'library')) {
    const it = room(partsOf(house, works(house, 3))[0].parts[0]);
    assert.deepStrictEqual([it.covers, it.places.some((q) => q.book || q.cover || q.form)], [undefined, false], house);
  }
});

test('a poem is told from a story by its lines', () => {
  const [one] = works('library', 1);
  const form = (body) => room(partsOf('library', [{ ...one, body }])[0].parts.find((p) => p.items.length)).places.find((q) => q.of === 'work').form;
  assert.strictEqual(form('Rain on the roof,\nrain on the pond,\nand under the leaf\na snail counts on.'), 'poem');
  assert.strictEqual(form('Rain on the roof,\nrain on the pond,\n\nand under the leaf\nof the old round lily that nobody but the frog has ever sat upon in the morning\na snail\ncounts on.'), 'poem', 'one long line does not make a story of it');
  assert.strictEqual(form('Today I went as far as the pond, and there was a leaf on it that looked like a boat.\nI sat down.\nIt did not come to me, however long I waited there with my feet in the water.'), 'story');
  assert.strictEqual(form('There was a fox.\nIt asked twice.'), 'story', 'two lines are no poem yet');
  assert.strictEqual(form('A long day.'), 'story');
});

test('under a tune hangs what it is played on', () => {
  const signs = INSTRUMENTS.map((instrument) => inEach('music-hall', { ...works('music-hall', 1)[0], id: 'w1000', instrument }).map(({ it, q }) => Array.from({ length: 6 }, (_, y) => Array.from({ length: 15 }, (_x, x) => colourAt(it, q.x + Math.round(q.wide / 2) - 7 + x, q.y + q.tall - 6 + y)).join()).join('\n')));
  for (const look of [0, 1, 2]) assert.strictEqual(new Set(signs.map((s) => s[look])).size, INSTRUMENTS.length);
});

test('the postcards hang on one map of the world, and the way goes on from one to the next', () => {
  for (const [n, look] of [[1, 'cosy'], [4, 'cosy'], [5, 'bright'], [9, 'bright'], [11, 'grand'], [18, 'grand']]) {
    const full = withWorks(partsOf('travel-museum', works('travel-museum', n))[0]);
    const rooms = full.map((p) => room(p));
    const { cut } = W.LOOKS[look];
    const { map: [left, top, wide, tall], pins } = W.WALLS[look]['travel-museum'].works.a;
    const what = `${n} cards`;
    assert.strictEqual(full.length, Math.ceil(n / pins.length), what);
    // Beside each other they show one stretch of the world after the next: where its sea is, and its land, is told by how blue that is by turns.
    const edge = (p, x) => Array.from({ length: tall }, (_, y) => colourAt(p, left + x, top - cut + y));
    const own = (i, x) => Array.from({ length: tall }, (_, y) => C.isLand(i * wide + x, y));
    const colours = { true: new Map(), false: new Map() };
    rooms.forEach((p, i) => { for (const x of [0, 1, wide - 2, wide - 1]) edge(p, x).forEach((c, y) => { const m = colours[own(i, x)[y]]; m.set(c, (m.get(c) || 0) + 1); }); });
    const land = [...colours.true].filter(([c, much]) => much > 8 && !colours.false.has(c));
    assert.ok(land.length >= 2 && [...colours.false].filter(([c, much]) => much > 8 && !colours.true.has(c)).length >= 2, `${what}: ${JSON.stringify([[...colours.true], [...colours.false]])}`);
    // The way there is dotted, so it is looked for in the first and the last few columns of the map.
    const RED = { cosy: '#c93f33', bright: '#d9483b', grand: '#a5303b' }[look];
    const near = (p, from) => [0, 1, 2, 3].flatMap((x) => edge(p, from + x).flatMap((c, y) => (c === RED ? [y] : [])));
    rooms.forEach((p, i) => {
      const [comes, goes] = [near(p, 0), near(p, wide - 4)];
      assert.deepStrictEqual([comes.length > 0, goes.length > 0], [i > 0, i < rooms.length - 1], `${what}: part ${i}`);
      if (i < rooms.length - 1) assert.ok(goes.some((y) => near(rooms[i + 1], 0).some((at) => Math.abs(at - y) < 4)), `${what}: the way out of part ${i} is the way into the next`);
    });
    for (const p of rooms) for (const q of p.places) assert.ok(q.wide >= W.CARD[0] && q.tall >= W.CARD[1], 'the card, and its pin');
  }
});
