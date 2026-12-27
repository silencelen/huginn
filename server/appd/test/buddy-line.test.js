'use strict';
// Its clothes on the line at the end of the garden: where that is, and that nothing is in its way there, how each of them hangs
// on it, and what a client is told of them.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const G = require('../lib/buddy/garden');
const S = require('../lib/buddy/state');
const { THINGS } = require('../lib/buddy/mind');
const { FINDS } = require('../lib/buddy/outing');
const { Scene } = require('../lib/buddy/drawn');
const { SEASONS } = require('../lib/buddy/land');
const { hangingSheet } = require('../lib/buddy/clothes');
const { meadow } = require('../lib/buddy/meadow');
const { DAY, scratch, file, timed } = require('./fixtures/buddy-rig');
const { EVERY, SOME } = require('./fixtures/buddy-skies');

/** All there is to pick from, as it hangs there from the left to the right. */
const ALL = ['bow', 'scarf', 'hat', 'cap', 'spectacles', 'cloak', 'heirloom', 'circlet'];
const HOUSES = Object.fromEntries(Object.keys(G.PLACES).map((house) => [house, 2]));
const upTo = (n) => Array.from({ length: n }, (_, i) => i + 1);
const lineIn = (season) => (season === 'winter' ? 'line snow' : 'line');
const rgb = (n) => [n >> 16, (n >> 8) & 255, n & 255];
const number = (c) => parseInt(c.slice(1), 16);
const apart = (a, b) => Math.hypot(...rgb(a).map((v, i) => v - rgb(b)[i]));
/** The place in the land of each filled pixel of a drawn picture that has its foot at ([x], [y]), and its colour in that light. */
function pixels(s, name, [x, y]) {
  const { from, is, rgb: colours } = s.of(name);
  return Array.from({ length: is.wide * is.tall }, (_, i) => [x - is.foot[0] + (i % is.wide), y - is.foot[1] + Math.floor(i / is.wide), from.cells[is.at + i]]).filter(([, , c]) => c).map(([px, py, c]) => [px, py, colours[c]]);
}
/** The same of one picture of a sheet. */
const filled = ({ frames, palette, foot: [fx, fy] }, n, [x, y] = [0, 0]) => frames[n].flatMap((row, j) => [...row].flatMap((c, i) => (c === '.' ? [] : [[x + i - fx, y + j - fy, number(palette[c])]])));
const [least, most] = [(all) => all.reduce((a, b) => Math.min(a, b)), (all) => all.reduce((a, b) => Math.max(a, b))];
/** The box all of its pictures are in, as it hangs in the garden. */
function box(id, o = { night: false, weather: null }) {
  const sheet = hangingSheet(id, 0, o);
  const all = [...new Set(sheet.clips.now.map(([n]) => n))].flatMap((n) => filled(sheet, n, G.hangsAt(id)));
  const [xs, ys] = [all.map(([x]) => x), all.map(([, y]) => y)];
  return { x: least(xs), y: least(ys), wide: most(xs) - least(xs) + 1, tall: most(ys) - least(ys) + 1 };
}
const cross = (a, b) => a.x < b.x + b.wide && b.x < a.x + a.wide && a.y < b.y + b.tall && b.y < a.y + a.tall;

test('the line is at the beginning of the land in every light, and nothing that stands at home is in its way', () => {
  for (const light of SOME) for (const many of light.weather ? [0] : [0, 3, 7, 40]) {
    const what = `${JSON.stringify(light)}, ${many} elders`;
    const o = { ...light, houses: HOUSES, elders: upTo(many) };
    const { s, walk, seen, ...rest } = G.compose({ ...o, clothes: ALL });
    // Its first post stands at the beginning, on the grass, and no pixel of it is under anything.
    const its = pixels(s, lineIn(light.season), [4, G.TURF + 3]);
    const over = new Set(ALL.flatMap((id) => pixels(s, `pegs ${id}`, G.hangsAt(id)).map(([x, y]) => `${x} ${y}`)));
    assert.ok(its.length > 400 && its.every(([x, y, c]) => s.cells[s.at(x, y)] === c || over.has(`${x} ${y}`)), what);
    assert.ok(its.every(([x, y]) => x >= walk[0] && x < walk[1] && y >= seen[0] && y <= seen[1]), what);
    // Without it all is as it was, but for that place: also where a view goes, and what of it has to be seen.
    const bare = G.compose(o);
    const { s: b, walk: bw, seen: bs, ...others } = bare;
    // In the dark the sky ends at its posts and at what hangs on it.
    const beyond = ({ sky, ...more }) => ({ ...more, sky: sky.slice(140) });
    assert.deepStrictEqual([walk, seen, beyond(rest)], [bw, bs, beyond(others)], what);
    let [left, right, changed] = [s.wide, 0, 0];
    for (let i = 0; i < s.cells.length; i++) if (s.cells[i] !== b.cells[i]) { changed++; left = Math.min(left, i % s.wide); right = Math.max(right, i % s.wide); }
    assert.ok(changed > 300 && left >= 0 && right < 140, `${what}: ${changed} pixels from ${left} to ${right}`);
  }
});

test('snow lies on its posts and its rope in winter, and only then', () => {
  const white = (c) => rgb(c).every((v) => v > 225);
  for (const season of SEASONS) {
    const s = new Scene(0, 0, { season });
    const all = pixels(s, lineIn(season), [0, 0]);
    const top = least(all.map(([, y]) => y));
    const snow = all.filter(([, y, c]) => y <= top + 1 && white(c)).length;
    assert.strictEqual(snow > 6, season === 'winter', `${season}: ${snow} on its posts`);
    assert.strictEqual(all.filter(([x, y, c]) => x > 6 && x < 122 && y < -30 && white(c)).length > 20, season === 'winter', `${season}: on its rope`);
  }
});

test('there is a peg for each that has a place there, and for no other', () => {
  assert.deepStrictEqual(S.WARDROBE.map(({ id }) => id), ALL, 'whatever it can wear has one');
  const [none, two, all] = [[], ALL.slice(0, 2), ALL].map((clothes) => G.compose({ clothes }).s);
  const at = (s, id) => { const [x, y] = G.hangsAt(id); return s.cells[s.at(x, y)]; };
  for (const id of ALL) {
    const [x, y] = G.hangsAt(id);
    const pegs = pixels(all, `pegs ${id}`, [x, y]);
    assert.ok(pegs.length >= 10 && pegs.every(([px, py, c]) => all.cells[all.at(px, py)] === c), id);
    assert.strictEqual(pegs.every(([px, py, c]) => two.cells[two.at(px, py)] === c), ALL.indexOf(id) < 2, id);
    // The rope goes through its place, a little lower the nearer it is to the middle.
    assert.notStrictEqual(at(two, id), at(none, id), id);
  }
  const [xs, ys] = [0, 1].map((i) => ALL.map((id) => G.hangsAt(id)[i]));
  assert.deepStrictEqual(xs, xs.toSorted((a, b) => a - b), 'in the order of the wardrobe');
  assert.ok(most(ys) - ys[0] >= 3 && most(ys) - ys.at(-1) >= 3 && [3, 4].includes(ys.indexOf(most(ys))), `${ys}`);
});

test('each has its place for itself, over all that stands along the path before it', () => {
  const boxes = ALL.map((id) => [id, box(id)]);
  for (const [id, b] of boxes) assert.ok(b.wide >= 11 && b.wide <= 20 && b.tall >= 10 && b.tall <= 24, `${id}: ${b.wide} by ${b.tall}`);
  const gcd = (a, b) => (b ? gcd(b, a % b) : a);
  // As the wind goes along the line they come near each other. None is ever over the next one, but for a pixel or two in a storm.
  for (const weather of [null, 'storm']) {
    const sheets = ALL.map((id, n) => hangingSheet(id, n, { night: false, weather }));
    const step = sheets.flatMap(({ clips: { now } }) => now.map(([, ms]) => ms)).reduce((a, b) => gcd(a, b));
    const round = sheets.map(({ clips: { now } }) => now.flatMap(([i, ms]) => Array(ms / step).fill(i)));
    assert.strictEqual(new Set(round.map((r) => r.length)).size, 1, 'they go at the same pace');
    for (let t = 0; t < round[0].length; t++) {
      const its = sheets.map((sheet, n) => new Set(filled(sheet, round[n][t], G.hangsAt(ALL[n])).map(([x, y]) => `${x} ${y}`)));
      for (let n = 1; n < ALL.length; n++) {
        const both = [...its[n]].filter((p) => its[n - 1].has(p)).length;
        assert.ok(both <= (weather ? 2 : 0), `${ALL[n - 1]} and ${ALL[n]}, ${weather}: ${both}`);
      }
    }
  }
  // Whatever it brought, in whichever place, and whatever stands in the corner next to it.
  for (const find of Object.keys(FINDS)) {
    const { places } = G.compose({ finds: G.SHOWN.map((_, n) => ({ n, find, spot: n, placed: true })), clothes: ALL });
    for (const [id, b] of boxes) for (const q of places) assert.ok(!cross(b, q), `${id} before ${find}: ${JSON.stringify([b, q])}`);
  }
  for (const thing of Object.keys(THINGS)) {
    const { places } = G.compose({ home: [{ thing, corner: 'meadow', placed: true }], clothes: ALL });
    for (const [id, b] of boxes) for (const q of places) assert.ok(!cross(b, q), `${id} before ${thing}: ${JSON.stringify([b, q])}`);
  }
});

test('where it puts something on it stands on the grass it walks on, under the middle of the rope, and before nothing', () => {
  const [x, y] = G.DRESSES;
  for (const many of [0, 7]) {
    const { floor, walk, places } = G.compose({ elders: upTo(many), clothes: ALL, finds: G.SHOWN.map((_, n) => ({ n, find: 'crystal', spot: n, placed: true })), home: [{ thing: 'bench', corner: 'meadow', placed: true }] });
    assert.ok(y >= floor[0] && y <= floor[1] && x > walk[0] + 16, `${x}, ${y}`);
    const before = places.filter((q) => x + 10 >= q.x && x - 10 < q.x + q.wide);
    assert.deepStrictEqual(before.map(({ of, find, thing }) => find ?? thing ?? of), [], `${many} elders`);
  }
  const xs = ALL.map((id) => G.hangsAt(id)[0]);
  assert.ok(Math.abs(x - (xs[0] + xs.at(-1)) / 2) <= 4, `${x} under ${xs}`);
  // Its picture is 32 pixels high, with its feet on the last row but one: what hangs there is over its head.
  for (const id of ALL) { const b = box(id); assert.ok(b.y + b.tall <= y - 30 + 1, `${id}: ${JSON.stringify(b)}`); }
});

test('each is a sheet the apps take, hangs from its peg, and goes to and fro: further in a storm, and faster', () => {
  const long = (sheet) => sheet.clips.now.reduce((sum, [, ms]) => sum + ms, 0);
  for (const [n, id] of ALL.entries()) for (const { night, weather } of EVERY.filter((sky) => sky.season === 'spring')) {
    const what = `${id}, ${JSON.stringify({ night, weather })}`;
    const sheet = hangingSheet(id, n, { night, weather });
    const { size, foot: [fx, fy], frames, palette, clips: { now, ...others } } = sheet;
    assert.ok(size <= 64 && fx >= 0 && fx < size && fy >= 0 && fy < size && !Object.keys(others).length, what);
    for (const rows of frames) assert.ok(rows.length === size && rows.every((row) => row.length === size && [...row].every((c) => c === '.' || /^#[0-9a-f]{6}$/.test(palette[c]))), what);
    assert.ok(now.length > 3 && now.every(([i, ms]) => frames[i] && ms >= 50 && ms <= 2_000), `${what}: ${now}`);
    // What is on the rope stays there, and its lower end goes along.
    const shown = [...new Set(now.map(([i]) => i))].map((i) => filled(sheet, i));
    const held = shown.map((all) => String(all.filter(([, y]) => y >= -2 && y <= 0)));
    assert.strictEqual(new Set(held).size, 1, `${what}: its pegs hold it`);
    const end = shown.map((all) => { const last = most(all.map(([, y]) => y)); return least(all.filter(([, y]) => y === last).map(([x]) => x)); });
    const goes = most(end) - least(end);
    assert.strictEqual(goes, weather === 'storm' ? 4 : 2, `${what}: ${end}`);
    if (weather !== 'storm') assert.ok(long(sheet) > 2 * long(hangingSheet(id, n, { night, weather: 'storm' })), what);
  }
  // One after the other, as the wind goes along the line.
  assert.strictEqual(new Set(ALL.map((id, n) => String(hangingSheet(id, n, { night: false, weather: null }).clips.now))).size, ALL.length);
});

test('each is told from the land behind it, in every season and weather, by day and by night', () => {
  // From how many columns, or rows, to how many.
  const span = (all, i) => most(all.map((p) => p[i])) - least(all.map((p) => p[i])) + 1;
  // The first tree is a small one, or full: then the land behind the line is another part of it.
  for (const light of EVERY) for (const many of [1, 8]) {
    const { s } = G.compose({ ...light, houses: HOUSES, elders: upTo(many), clothes: ALL });
    for (const [n, id] of ALL.entries()) {
      const its = filled(hangingSheet(id, n, light), 2, G.hangsAt(id));
      // A dark hat by night has light on its edges only: enough of it, and all over its shape.
      const out = its.filter(([x, y, c]) => apart(c, s.cells[s.at(x, y)]) > 40);
      const is = [out.length / its.length, ...[0, 1].map((i) => (out.length ? span(out, i) / span(its, i) : 0))];
      assert.ok(is[0] > 0.3 && is[1] >= 0.8 && is[2] > 0.6, `${id}, ${JSON.stringify(light)}, ${many} elders: ${is.map((v) => v.toFixed(2))}`);
    }
  }
});

// ---- what a client is told ----------------------------------------------------------------------------------------------------

/** Noon of a plain day in summer. */
const NOON = Date.UTC(2027, 7, 3, 12);
/** One that has lived through so many [pages], of the [generation]th of its family, with [more] in its state. */
async function lives(pages, generation = 1, ways = {}, more = {}) {
  const born = NOON - 90 * DAY;
  let st = S.hatch(S.freshState({ seed: '14'.repeat(32), now: born }), { client: 'desktop', now: born, tz: 'UTC' }).state;
  for (let g = 1; g < generation; g++) st = S.climbed(S.hatch(S.writeLife(st, 1e9, born + g * 20 * DAY).state, { client: 'desktop', now: born + (g * 20 + 2) * DAY }).state, g);
  if (pages) st = S.writeLife(st, pages, NOON - DAY).state;
  st = { ...st, family: st.family.map((m) => ({ ...m, ways: { ...m.ways, ...ways } })) };
  const dataDir = scratch();
  fs.mkdirSync(path.join(dataDir, 'buddy'));
  fs.writeFileSync(file(dataDir, 'state.json'), JSON.stringify({ ...st, party: null, rest: { ...st.rest, seenAt: NOON }, ...more }));
  const w = await timed({ start: NOON, dataDir });
  const get = async (p) => (await w.call('GET', p)).body;
  return Object.assign(w, { garden: () => get('/v1/garden'), view: () => get('/v1/buddy'), hanging: (id) => w.call('GET', `/v1/buddy/sheet?of=hanging&id=${id}`), wear: (outfit) => w.call('POST', '/v1/buddy/dress', { outfit }) });
}
const NOT_THERE = { status: 404, body: { error: 'there is no such thing on its line' } };

test('there is no line before it has something to wear: not for an egg, and not for a hatchling', async () => {
  // Nor for a hatchling whose family has handed clothes down to it.
  for (const [open, stage] of [[() => timed({ start: NOON }), null], [() => lives(0), 'hatchling'], [() => lives(0, 2), 'hatchling']]) {
    const w = await open();
    try {
      const { body } = await w.call('GET', '/v1/garden');
      assert.deepStrictEqual([body.clothes, (await w.call('GET', '/v1/buddy')).body.buddy?.stage ?? null], [null, stage]);
      for (const id of ['bow', 'circlet']) assert.deepStrictEqual(await w.call('GET', `/v1/buddy/sheet?of=hanging&id=${id}`), NOT_THERE);
      // And in its picture there is no post and no rope, only the land.
      const { palette, rows } = (await w.call('GET', '/v1/buddy/sheet?of=garden')).body;
      const [plain, [, y]] = [G.garden(), G.hangsAt('scarf')];
      for (let x = 0; x < 134; x++) assert.strictEqual(palette[rows[y][x]], plain.palette[plain.rows[y][x]], `column ${x}`);
    } finally { await w.close(); }
  }
});

test('the line comes once somebody has seen that it is no hatchling any more, and stays through all that follows', async () => {
  const party = (from, to) => ({ party: { from, to, at: NOON - DAY, seen: 0 } });
  const w = await lives(60, 1, {}, party('hatchling', 'fledgling'));
  try {
    const { party: waits, clothes, sheets } = await w.garden();
    assert.deepStrictEqual([waits.to, clothes, (await w.hanging('bow')).status], ['fledgling', null, 404]);
    assert.strictEqual((await w.call('POST', '/v1/garden/party/fledgling/seen')).status, 200);
    const after = await w.garden();
    assert.deepStrictEqual([after.party, after.clothes.pieces.map((q) => q.id), (await w.hanging('bow')).status], [null, ['bow', 'scarf'], 200]);
    assert.notStrictEqual(after.sheets.garden, sheets.garden, 'its picture is another one');
  } finally { await w.close(); }
  const older = await lives(500, 1, {}, party('fledgling', 'grown'));
  try { assert.strictEqual((await older.garden()).clothes.pieces.length, 4); } finally { await older.close(); }
});

test('the garden says what hangs there and where, and which of them it wears', async () => {
  // The last of them is old, with an egg beside it: what hangs there is still its own.
  for (const [pages, generation, has, egg = false] of [[60, 1, 2], [500, 1, 4], [500, 2, 7], [500, 3, 8], [1e9, 1, 6, true]]) {
    const w = await lives(pages, generation);
    try {
      const names = ALL.slice(0, has);
      const { clothes, egg: lies } = await w.garden();
      assert.strictEqual(!!lies, egg);
      assert.deepStrictEqual([clothes.at, clothes.pieces.map((q) => [q.id, q.at, q.worn])], [G.DRESSES, names.map((id) => [id, G.hangsAt(id), false])]);
      for (const { id, sheet } of clothes.pieces) {
        const { status, body: { key, ...is } } = await w.hanging(id);
        assert.deepStrictEqual([status, key, is], [200, sheet, JSON.parse(JSON.stringify(hangingSheet(id, ALL.indexOf(id), { night: false, weather: null })))], id);
      }
      for (const id of [...ALL.slice(has), 'helmet', 'santa', 'constructor', '']) assert.deepStrictEqual(await w.hanging(id), NOT_THERE, id);
      assert.deepStrictEqual(await w.call('GET', '/v1/buddy/sheet?of=hanging'), NOT_THERE);
      // Its picture has the pegs of those, and of no more.
      const { palette, rows } = (await w.call('GET', '/v1/buddy/sheet?of=garden')).body;
      const plain = G.garden({ clothes: names });
      for (const id of ALL) { const [x, y] = G.hangsAt(id); for (let dx = -6; dx < 7; dx++) assert.strictEqual(palette[rows[y - 2][x + dx]], plain.palette[plain.rows[y - 2][x + dx]], id); }
    } finally { await w.close(); }
  }
});

test('nothing of it is in the small picture of where the buddy is, not even its last post beside the tree', async () => {
  const w = await lives(500, 1, { spot: 'tree' });
  try {
    const [{ clothes }, small] = [await w.garden(), (await w.call('GET', '/v1/buddy/sheet?of=meadow')).body];
    assert.strictEqual(clothes.pieces.length, 4);
    const o = { spot: 'tree', sits: () => null };
    const [bare, post] = [meadow(o), meadow({ ...o, clothes: ALL })];
    const left = ({ palette, rows }) => rows.slice(0, bare.turf).map((row) => [...row.slice(0, 12)].map((c) => palette[c]).join());
    assert.notDeepStrictEqual(left(post), left(bare), 'that is where it would be');
    assert.deepStrictEqual(left(small), left(bare));
  } finally { await w.close(); }
});

test('when it wears something else an app reads the garden again, and what is drawn there is what it was', async () => {
  const w = await lives(500);
  try {
    const now = async () => { const [{ clothes, sheets }, v] = [await w.garden(), await w.view()]; return { worn: clothes.pieces.filter((q) => q.worn).map((q) => q.id), hang: clothes.pieces.map((q) => q.sheet), garden: sheets.garden, meadow: v.sheets.meadow, small: (await w.call('GET', '/v1/buddy/sheet?of=meadow')).body }; };
    const first = await now();
    assert.deepStrictEqual(first.worn, []);
    const meadows = new Set([first.meadow]);
    for (const id of ['scarf', 'cap', 'none']) {
      assert.strictEqual((await w.wear(id)).status, 200);
      const is = await now();
      assert.deepStrictEqual([is.worn, is.hang, is.garden], [id === 'none' ? [] : [id], first.hang, first.garden], id);
      assert.deepStrictEqual({ ...is.small, key: null }, { ...first.small, key: null });
      assert.strictEqual(is.small.key, is.meadow);
      // An app has it hang there again as soon as something else is picked: it can be had for as long as it is worn, too.
      if (id !== 'none') assert.strictEqual((await w.hanging(id)).status, 200);
      meadows.add(is.meadow);
    }
    // By this key the apps know that something in the garden is new (GardenKeeper.inGarden).
    assert.strictEqual(meadows.size, 3, 'and with nothing on it is the first again');
  } finally { await w.close(); }
});
