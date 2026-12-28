'use strict';
// The pictures the land is put together from are drawn beforehand (art/) and kept in files. These have to be the ones that folder
// draws, with all there is to be in them, and what is put together from them has to be what was put there.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { Scene, piece } = require('../lib/buddy/drawn');
const { garden, looksRight, LAND, TURF, TO_A_TREE, SUNS, GROWN } = require('../lib/buddy/garden');
const { Board, SEASONS, WEATHERS } = require('../lib/buddy/land');
const { LOOKS, WALLS, WIDE, TALL, CAMP, SHELTERS, TAKEN } = require('../lib/buddy/walls');
const { LANDS, FINDS } = require('../lib/buddy/outing');
const { CROPS, KINDS, STEPS } = require('../lib/buddy/builds');
const { MONTH } = require('../lib/buddy/heavens');
const { from } = require('../art/keep');

const FOLDER = path.join(__dirname, '..', 'lib', 'buddy', 'drawn');
const CLOTHES = ['bow', 'scarf', 'hat', 'cap', 'spectacles', 'cloak', 'heirloom', 'circlet'];
const HOUSES = ['silo', 'library', 'art-museum', 'music-hall', 'travel-museum'];
const upTo = (n) => Array.from({ length: n }, (_, i) => i + 1);
/** All there has to be: of what looks another way in each season, and of what does not, with how many pictures each has. */
const SEASONAL = Object.fromEntries([
  ...['land', 'hut', 'cabin', 'tent', ...HOUSES.flatMap((house) => [0, 1, 2].map((size) => `${house} ${size}`))],
  ...[0, ...upTo(TO_A_TREE)].flatMap((n) => [`oak ${n}`, `oak ${n} front`, ...(n > 1 ? [`oak ${n} plain`] : [])]),
  'bed dug', 'bed', ...STEPS.map((_, i) => `lookout ${i + 1}`), 'apple 0', ...upTo(GROWN).map((years) => `apple ${years}`),
].map((name) => [name, 1]));
/** What grows in the bed, in its three weeks after the first, and the little stick with a picture of it. */
const growing = (kinds) => kinds.flatMap((kind) => [...upTo(3).map((week) => `${kind} ${week}`), `stick ${kind}`]);
const GROWS = growing(KINDS);
/** In winter there is snow on that, or it is under glass. Where no snow lies, only what is under glass looks another way. */
const [IN_WINTER, BARE] = [GROWS, growing(CROPS.winter)].map((names) => Object.fromEntries(['bed warm', 'glass shut', 'glass open', ...names].map((name) => [name, 1])));
const ALWAYS = {
  nest: 1, fire: 4, sails: 8, gull: 4, 'cloud 0': 1, 'cloud 1': 1, 'cloud 2': 1, 'boat 0': 2, 'boat 1': 2, pond: 1, 'pond ice': 1,
  'castle sand': 5, 'castle snow': 5, bucket: 1, fishing: 12, 'fishing sea': 12, brush: 2, stick: 1, hearth: 1, telescope: 1, falling: 3, moon: MONTH, 'moon way': 3,
  ...Object.fromEntries(Object.keys(LANDS).map((to) => [`easel ${to}`, 6])), ...Object.fromEntries(Object.keys(FINDS).map((find) => [`find ${find}`, 1])),
  // Its toys, and what there is to play with it out there.
  guitar: 4, notes: 18, drum: 4, horn: 4, rockets: 10, kite: 8, 'flying 0': 16, 'flying 1': 16, 'flying 2': 16, surfboard: 1, wave: 10, skis: 1, poles: 1, spray: 6, mound: 1, tracks: 1, landing: 1, mallow: 5, pebble: 1, chest: 2,
  ...Object.fromEntries(['sand', 'earth', 'snow'].flatMap((ground) => [[`hole ${ground}`, 1], [`digging ${ground}`, 6]])),
  // Who brings the first egg, and in what; the same far off, and what it has with it in the evening.
  raven: 22, cloth: 5, 'raven far': 6, 'raven lantern': 1,
  // The line its clothes hang on, and each of them there.
  line: 1, 'line snow': 1, ...Object.fromEntries(CLOTHES.flatMap((id) => [[`pegs ${id}`, 1], [`hanging ${id}`, 5]])),
  // What grows in its bed, one of each to bring in, and what it has in its paws as it builds.
  ...Object.fromEntries([...GROWS, ...KINDS.map((kind) => `one ${kind}`)].map((name) => [name, 1])),
  basket: 1, 'basket front': 1, spade: 7, pit: 1, 'pit snow': 1, boards: 1, seeds: 6, can: 1, pours: 6, rail: 1,
  // What it has with it for what it gets up to by itself, and what it leaves lying there.
  ...Object.fromEntries(Object.entries({
    'ropes 0': 25, 'swing 0': 25, 'ropes 1': 25, 'swing 1': 25, 'bough 0': 1, 'bough 1': 1, 'bough 2': 1, heap: 2, leaf: 3, flurry: 18, 'boat 0': 1, 'boat 1': 1, 'boat 2': 1, 'cloud ship': 3, 'cloud self': 3, 'cloud cup': 3,
    screen: 1, lamp: 1, crown: 1, parasol: 1, pots: 1, 'drip 0': 5, 'drip 1': 5, 'drip 2': 5, 'drip 3': 5, 'drip 4': 5, angel: 6, steam: 6, dots: 3, talk: 2, table: 1, books: 18, tent: 4,
    planks: 1, wheel: 3, cart: 4, cloth: 1, needle: 2, half: 2, breath: 3, balloon: 1, basket: 1, tether: 16, mark: 1, spark: 2, dirt: 7, dust: 7, lay: 1, evening: 1, opened: 1,
  }).map(([name, many]) => [`own ${name}`, many])),
  // What there is because of the weather.
  umbrella: 4, rings: 8, splash: 7, skates: 2, snowball: 4, ...Object.fromEntries([...upTo(7).map((n) => `snowman ${n - 1}`), ...upTo(3).map((n) => `puddle ${n - 1}`)].map((name) => [name, 1])),
};
/** What is as small as that: some grains, a thin moon, or the trail of a star. */
const SMALL = { moon: 10, ...Object.fromEntries(CLOTHES.map((id) => [`pegs ${id}`, 10])), brush: 15, falling: 10, 'digging sand': 3, 'digging earth': 3, 'digging snow': 3, rings: 5, splash: 15, ...Object.fromEntries(Object.entries({ leaf: 12, needle: 13, talk: 8, dirt: 7, dust: 8, flurry: 4, steam: 4, breath: 3, spark: 3, 'drip 0': 5, 'drip 1': 5, 'drip 2': 5, 'drip 3': 5, 'drip 4': 5 }).map(([name, least]) => [`own ${name}`, least])) };
/** And of the rooms, in each of their looks: every part there is one of, and what stands on boards where no book is yet. */
const TRINKETS = upTo(17).map((n) => `thing ${n - 1}`);
/** The inside of the shelters has a file of its own, and in that what goes over whoever sleeps there, and where something was that it has with it. */
const CAMPS = Object.keys(SHELTERS).flatMap((shelter) => CAMP.parts.map((part) => `${shelter} ${part}`));
const COVERS = Object.keys(SHELTERS).map((shelter) => `${shelter} cover`);
const WITHOUT = Object.values(TAKEN).map(([shelter, part, toy]) => `${shelter} ${CAMP.parts[part]} without ${toy}`);
const partsIn = (look) => (look === 'away' ? CAMPS : look === 'attic' ? ['wall', 'shelves', 'ladder', 'a', 'b', 'c'] : Object.entries(WALLS[look]).flatMap(([house, { works, more }]) => [...Object.keys(works), ...more, ...(look === 'grand' ? ['ladder'] : [])].map((kind) => `${house} ${kind}`)));
/** The rail before the books of a palace is drawn after them. */
const over = (look) => (look === 'grand' ? ['a', 'b', 'c', 'd'].map((kind) => `library ${kind} over`) : []);
const ROOMS = Object.fromEntries(Object.keys(LOOKS).map((look) => [`rooms-${look}`, Object.fromEntries([...partsIn(look), ...over(look), ...TRINKETS].map((name) => [name, 1]))]));
const FILES = { ...Object.fromEntries(SEASONS.map((season) => [season, { ...SEASONAL, ...(season === 'winter' ? IN_WINTER : season === 'bare' && BARE) }])), things: ALWAYS, ...ROOMS, 'rooms-away': Object.fromEntries([...CAMPS, ...COVERS, ...WITHOUT].map((name) => [name, 1])) };
/** The whole land under some sky, with nothing in it. */
const land = (o) => { const s = new Scene(LAND.wide, LAND.tall, o); s.spread('land', (x) => x); return s; };
const rgb = (n) => [n >> 16, (n >> 8) & 255, n & 255];
const apart = (a, b) => Math.hypot(...rgb(a).map((v, i) => v - rgb(b)[i]));
const near = { sky: 1, here: 4 };

test('the pictures are the ones art/ draws: whoever changes that draws them again', () => {
  assert.deepStrictEqual(fs.readdirSync(FOLDER).sort(), Object.keys(FILES).map((name) => `${name}.json`).sort());
  for (const f of fs.readdirSync(FOLDER)) assert.strictEqual(JSON.parse(fs.readFileSync(path.join(FOLDER, f), 'utf8')).from, from(), `${f}: node art/draw.js`);
});

test('there is a picture of all there is to be, whole and in its colours', () => {
  for (const [file, all] of Object.entries(FILES)) {
    const look = file.startsWith('rooms-') ? file.slice(6) : null;
    const { colours, pictures } = JSON.parse(fs.readFileSync(path.join(FOLDER, `${file}.json`), 'utf8'));
    assert.deepStrictEqual(Object.keys(pictures).sort(), Object.keys(all).sort(), file);
    // By day, by night, how near it is, and the first two once more where there is something else under a clouded sky.
    for (const c of colours) assert.match(c, look ? /^[0-9a-f]{6} [0-9a-f]{6} [56]( [0-9a-f]{6} [0-9a-f]{6})?$/ : /^[0-9a-f]{6} [0-9a-f]{6} [0-4]( [0-9a-f]{6} [0-9a-f]{6})?$/, file);
    const s = new Scene(0, 0, { season: SEASONS.includes(file) ? file : 'summer', look });
    let end = 0;
    for (const [name, many] of Object.entries(all)) {
      const { from: { cells }, is } = s.of(name);
      const what = `${file}: ${name}`;
      assert.deepStrictEqual([is.many || 1, is.foot.every(Number.isInteger)], [many, true], what);
      const size = is.wide * is.tall;
      for (let n = 0; n < many; n++) {
        const own = cells.subarray(is.at + n * size, is.at + (n + 1) * size);
        const filled = own.reduce((sum, c) => sum + (c ? 1 : 0), 0);
        // In the last picture of the rockets all of them are gone, and in its first one nothing of the moon shines.
        const least = name === 'land' ? size : (name === 'rockets' && n === many - 1) || (name === 'moon' && !n) ? 0 : SMALL[name] || 20;
        assert.ok(own.length === size && own.every((c) => c <= colours.length) && (least ? filled >= least : !filled), `${what} ${n}: ${filled} of ${size}`);
      }
      // A part of a room is as large as the room is, and has a lamp in it; a house has a door, near its middle.
      const { cut } = look === 'away' ? CAMP : LOOKS[look] || {};
      if (look && partsIn(look).includes(name)) assert.deepStrictEqual([is.wide, is.tall, is.foot, look === 'away' || is.lamps.length > 0, is.bare >= 0 && is.bare < WIDE], [WIDE, TALL - cut, [0, 0 - cut], true, true], what);
      if (HOUSES.some((house) => name.startsWith(`${house} `)) || ['hut', 'cabin', 'tent'].includes(name)) assert.ok(!look ? Math.abs(is.door[0]) < 10 && is.door[1] <= 0 && is.door[1] > -8 : !is.door, `${what}: ${is.door}`);
      end = Math.max(end, is.at + size * many);
    }
    assert.strictEqual(s.of(Object.keys(all)[0]).from.cells.length, end, `${file}: nothing else is in it`);
  }
  assert.throws(() => new Scene(10, 10).stamp('a castle', 5, 5), /no picture of a castle/);
});

test('what is painted there has the colours of that', () => {
  /** The share of a box of the land, or of a picture, that is like this. */
  const share = (cells, wide, [x0, y0, x1, y1], like) => { let [n, all] = [0, 0]; for (let y = y0; y < y1; y++) for (let x = x0; x < x1; x++) { const c = cells[y * wide + x]; if (c < 0) continue; all++; if (like(...rgb(c))) n++; } return n / all; };
  const s = land({});
  const blue = (r, g, b) => b > r * 1.25 && b >= g * 0.95;
  const green = (r, g, b) => g > r * 1.08 && g > b * 1.15;
  assert.ok(share(s.cells, s.wide, [LAND.wide - 135, 190, LAND.wide, 206], blue) > 0.5, 'the sea is at the end of the land');
  for (const x of [60, 500, 900, LAND.home + 200, LAND.home + 700]) assert.ok(share(s.cells, s.wide, [x - 40, TURF + 8, x + 40, TURF + 40], green) > 0.7, `there is grass at ${x}`);
  for (const size of [0, 1, 2]) {
    const { wide, tall, cells } = piece(`silo ${size}`);
    const it = Int32Array.from(cells, (c) => (c ? parseInt(c.slice(1), 16) : -1));
    assert.ok(share(it, wide, [0, 0, wide, tall >> 2], (r, g, b) => r > g * 1.3 && r > b * 1.3) > 0.3, `silo ${size} has its red roof`);
  }
  for (const n of [0, 1, 2]) {
    const { wide, tall, cells } = piece(`cloud ${n}`);
    const across = (y) => cells.slice(y * wide, (y + 1) * wide).filter(Boolean).length;
    assert.ok(across(tall - 2) > across(1) * 1.5, `cloud ${n} is flat below`);
  }
});

test('the land is as long as the garden says, with grass where one walks', () => {
  for (const season of SEASONS) {
    const s = land({ season });
    assert.deepStrictEqual([s.of('land').is.wide, s.of('land').is.tall], [LAND.wide, LAND.tall], season);
    for (let x = 0; x < s.wide; x++) {
      for (let y = TURF + 8; y < s.tall; y += 4) assert.strictEqual(s.near[s.at(x, y)], near.here, `${season}: ${x}, ${y}`);
    }
  }
});

test('the sun is where the garden keeps the sky clear: a shower leaves it there, and in any other weather nobody sees it', () => {
  const [clear, shower, ...clouded] = [null, 'shower', ...WEATHERS.filter((w) => w !== 'shower')].map((weather) => land({ weather }));
  for (const x of SUNS) {
    // It is the lightest there is over that part of the land.
    const lightest = (s) => { let [best, at] = [-1, 0]; for (let y = 40; y < 150; y++) for (let i = x - 50; i < x + 50; i++) { const all = rgb(s.cells[s.at(i, y)]).reduce((a, b) => a + b); if (all > best) [best, at] = [all, [i, y]]; } return at; };
    const [sx, sy] = lightest(clear);
    assert.ok(Math.abs(sx - x) < 24, `the sun of ${x} is at ${sx}`);
    const other = [...Array(60).keys()].flatMap((i) => [sx - 50 - i, sx + 50 + i]).find((i) => clear.near[clear.at(i, sy)] === near.sky);
    const beside = (s) => apart(s.cells[s.at(sx, sy)], s.cells[s.at(other, sy)]);
    assert.ok(beside(clear) > 60 && beside(shower) > 35 && clouded.every((s) => beside(s) < 20), `${x}: ${[clear, shower, ...clouded].map(beside)}`);
    // And no cloud is before it.
    const g = garden({});
    for (let dy = -10; dy <= 10; dy++) for (let dx = -10; dx <= 10; dx++) assert.strictEqual(g.palette[g.rows[sy + dy][sx + dx]], `#${clear.cells[clear.at(sx + dx, sy + dy)].toString(16).padStart(6, '0')}`, `${x}: ${dx}, ${dy}`);
  }
  });

test('each of the old ones has a seat of its own in the oak, and keeps it when there are more of them', () => {
  for (const season of SEASONS) {
    const s = new Scene(0, 0, { season });
    const all = s.of(`oak ${TO_A_TREE}`).is.seats;
    assert.strictEqual(all.length, TO_A_TREE);
    for (const n of upTo(TO_A_TREE)) for (const name of [`oak ${n}`, ...(n > 1 ? [`oak ${n} plain`] : [])]) assert.deepStrictEqual(s.of(name).is.seats, all.slice(0, n), `${season}: ${name}`);
    all.forEach(([x, y], i) => {
      assert.strictEqual(x < 0, looksRight(i), `${i}: it looks at the trunk`);
      for (const [ox, oy] of all.slice(i + 1)) assert.ok(Math.abs(x - ox) >= 28 || Math.abs(y - oy) >= 28, `${season}: ${[x, y]} and ${[ox, oy]}`);
    });
  }
});

test('a picture is put there with its foot on its place, and what is beyond the edge is not there', () => {
  const [wide, tall] = [60, 50];
  const it = piece('silo 0');
  const [fx, fy] = it.foot;
  for (const [x, y] of [[30, 48], [0, 48], [59, 48], [30, 5], [-200, 20], [30, 400]]) {
    const s = new Scene(wide, tall);
    assert.deepStrictEqual(s.stamp('silo 0', x, y), { x: x - fx, y: y - fy, wide: it.wide, tall: it.tall });
    for (let py = 0; py < tall; py++) for (let px = 0; px < wide; px++) {
      const [ix, iy] = [px - x + fx, py - y + fy];
      const c = ix >= 0 && ix < it.wide && iy >= 0 && iy < it.tall ? it.cells[iy * it.wide + ix] : null;
      assert.strictEqual(s.cells[s.at(px, py)], c ? parseInt(c.slice(1), 16) : -1, `${[x, y]}: ${px}, ${py}`);
    }
  }
});

test('a part of it is the same as that part of all of it', () => {
  const o = { season: 'autumn', night: true };
  const build = (s) => { s.spread('land', (x) => x); s.stamp('cloud 1', 640, 60, { sky: true }); s.stamp('library 2', 700, 215); s.stamp('silo 1', 640, 215); s.shine(); s.lay(new Board(20, 20, '#ff00ff'), 660, 210); return s; };
  const all = build(new Scene(LAND.wide, LAND.tall, o));
  const part = build(new Scene(150, 120, { ...o, left: 600, top: 110 }));
  for (let y = 110; y < 230; y++) for (let x = 600; x < 750; x++) assert.strictEqual(part.cells[part.at(x, y)], all.cells[all.at(x, y)], `${x}, ${y}`);
  const some = new Map();
  for (let y = 212; y < 226; y++) for (let x = 600; x < 750; x++) { const c = part.cells[part.at(x, y)]; some.set(c, (some.get(c) || 0) + 1); }
  assert.strictEqual(some.get(parseInt(part.most(212, 226).slice(1), 16)), Math.max(...some.values()));
  assert.strictEqual(part.most(212, 1_000), part.most(212, 230), 'beyond its edge there is nothing to count');
  assert.deepStrictEqual(part.cut(590, 100, 40, 40).cells.map((c, i) => (i % 40 >= 10 && i >= 400 ? c : null)), part.cut(590, 100, 40, 40).cells, 'there is nothing beyond it');
});

test('clouds are in the sky and before nothing', () => {
  const s = land({});
  const was = s.cells.slice();
  for (let x = 0; x < s.wide; x += 60) s.stamp('cloud 0', x, TURF, { sky: true });
  let there = 0;
  for (let i = 0; i < was.length; i++) if (s.cells[i] !== was[i]) { there++; assert.strictEqual(s.near[i], near.sky); }
  assert.ok(there > 500, `${there}`);
});

test('by night the windows of a house light up what is round it, and by day they do not', () => {
  for (const night of [false, true]) {
    const s = land({ night });
    s.stamp('library 2', 396, TURF + 5);
    const was = s.cells.slice();
    s.shine();
    const lit = [...was.keys()].filter((i) => s.cells[i] !== was[i]);
    assert.strictEqual(lit.length > 800, night, `${lit.length}`);
    const light = (c) => rgb(c).reduce((a, b) => a + b);
    assert.ok(lit.filter((i) => light(s.cells[i]) >= light(was[i]) - 9).length >= lit.length * 0.99, 'nothing is darker for it');
    s.shine();
    assert.ok(s.glows.length === 0, 'and only once');
  }
});

test('what is packed is what was there, in letters that need no more room than they have to', () => {
  const s = land({ night: true });
  for (const [house, x] of [['silo 2', 320], ['library 2', 396], ['music-hall 1', 602]]) s.stamp(house, x, TURF + 5);
  s.shine();
  const { palette, rows } = s.pack();
  const letters = Object.keys(palette);
  assert.ok(letters.length > 700, `${letters.length} colours`);
  assert.strictEqual(new Set(Object.values(palette)).size, letters.length, 'each colour has one letter');
  for (const letter of letters) assert.ok(letter.length === 1 && letter !== '.' && JSON.stringify(letter).length === 3 && !/[\ud800-\udfff]/.test(letter), letter);
  const many = new Map();
  rows.forEach((row, y) => {
    assert.strictEqual(row.length, s.wide);
    for (let x = 0; x < s.wide; x++) {
      if (parseInt(palette[row[x]].slice(1), 16) !== s.cells[s.at(x, y)]) assert.fail(`${x}, ${y}`);
      many.set(row[x], (many.get(row[x]) || 0) + 1);
    }
  });
  // The colours there are most of have the shortest ones.
  const bytes = letters.map((letter) => [many.get(letter), Buffer.byteLength(letter)]);
  assert.deepStrictEqual(bytes.map(([, b]) => b), bytes.toSorted((a, b) => b[0] - a[0] || a[1] - b[1]).map(([, b]) => b));
  assert.strictEqual(bytes.filter(([, b]) => b === 1).length, 91);
  // Where there is nothing it says so.
  const empty = new Scene(3, 2);
  assert.deepStrictEqual(empty.pack(), { palette: {}, rows: ['...', '...'] });
});

test('what is cut out as a board and laid back is as it was, and only what is on it is laid', () => {
  const s = land({ season: 'spring' });
  const was = s.cells.slice();
  const b = s.cut(100, 150, 80, 60);
  s.lay(b, 100, 150);
  assert.deepStrictEqual(s.cells, was);
  const dot = new Board(5, 5);
  dot.box(2, 2, 1, 1, '#123456');
  s.lay(dot, 300, 200);
  assert.deepStrictEqual([...was.keys()].filter((i) => s.cells[i] !== was[i]), [s.at(302, 202)]);
  assert.strictEqual(s.cells[s.at(302, 202)], 0x123456);
  // Half of it is beyond the edge.
  s.lay(new Board(5, 5, '#654321'), -3, -3);
  assert.deepStrictEqual([0, 1, 2].map((x) => s.cells[s.at(x, 0)] === 0x654321), [true, true, false]);
});
