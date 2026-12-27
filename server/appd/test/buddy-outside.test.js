'use strict';
// lib/buddy/outside.js, and the garden with a trip in it: where it is out there and what there is beside it, and where what it
// brings home stands among all else.

const { test } = require('node:test');
const assert = require('node:assert');
const G = require('../lib/buddy/garden');
const OUT = require('../lib/buddy/outing');
const W = require('../lib/buddy/outside');
const { meadow } = require('../lib/buddy/meadow');
const M = require('../lib/buddy/mind');
const A = require('../lib/buddy/again');

const LANDS = Object.keys(OUT.LANDS);
const SEASONS = ['spring', 'summer', 'autumn', 'winter'];
const ALL_HOUSES = { library: 2, 'art-museum': 2, 'music-hall': 2, 'travel-museum': 2 };
const ALL_FLOWERS = G.BEDS.map((_, bed) => ({ day: `2027-0${1 + (bed % 9)}-01`, bed, kind: ['special', 'stormy', 'busy', 'calm', 'quiet'][bed % 5] }));
const ALL_FINDS = G.SHOWN.map((_, spot) => ({ n: spot + 1, find: Object.keys(OUT.FINDS)[spot % 8], spot, placed: true }));
const EVERYTHING = { houses: ALL_HOUSES, flowers: ALL_FLOWERS, finds: ALL_FINDS, home: Object.keys(G.CORNERS).map((corner, i) => ({ thing: Object.keys(M.THINGS)[i], corner, placed: true })) };
/** All it can be at in a land in some season. */
const doings = (to) => [...new Set(SEASONS.flatMap((season) => OUT.thingsToDo(to, season))), 'fire', 'guitar', ...(OUT.LANDS[to].sky ? ['stars'] : []), 'sleep', 'inside'];
const lie = (to) => OUT.LANDS[to].finds.slice(0, 3);
/** The columns and rows of a picture that are not see-through, with its foot at [x, y]. */
const filled = ({ rows, foot: [fx, fy] }, [x, y]) => rows.flatMap((row, r) => [...row].flatMap((c, i) => (c === '.' ? [] : [[x + i - fx, y + r - fy]])));

test('it stands on the grass of the land it is in, and what is with it is in the picture', () => {
  const picture = G.garden({ season: 'summer' });
  for (const to of LANDS) for (const does of doings(to)) {
    const { stand: [x, y], right, roam, things } = W.placeOf(to, does, { lie: lie(to) });
    const [, at] = G.AWAY[to];
    // Its board it has on the beach, behind the path.
    assert.ok(Math.abs(x - at) < 200 && (does === 'surf' ? y > G.TURF - 12 && y < G.TURF : y > G.TURF + 10) && y <= picture.floor[1], `${to} ${does}: ${x}, ${y}`);
    assert.ok(x >= roam[0] && x <= roam[1] && roam[0] > picture.walk[0] && roam[1] <= picture.walk[1], 'and it goes about there');
    assert.strictEqual(typeof right, 'boolean');
    // The small meadow shows as much of the land as there is to its right.
    assert.ok(W.inLand({ to, does, castle: null, lie: [] }, { small: true }).stand[0] + 150 <= G.LAND.wide, `${to} ${does}`);
    assert.strictEqual(new Set(things.map(({ id }) => id)).size, things.length);
    // What goes along with it is told from its feet.
    const [along, there] = [things.filter((t) => t.rides.length), things.filter((t) => !t.rides.length)];
    for (const t of there) assert.ok(Math.abs(t.at[0] - x) < 150 && t.at[1] > 0 && t.at[1] < picture.tall && typeof t.front === 'boolean');
    for (const t of along) assert.ok(Math.hypot(...t.at) < 20 && typeof t.front === 'boolean', `${to} ${does}: ${t.id}`);
    assert.deepStrictEqual(there.filter((t) => t.front).map((t) => [t.id, t.at]), (W.HOLDS[does] || []).map((id) => [id, [x, y]]), 'what it holds is where it is');
  }
  assert.deepStrictEqual(W.placeOf('woods', 'sleep').stand, W.placeOf('woods', 'inside').stand);
});

test('in one of its houses it is before the door of that, for whoever has no picture of a room, and in the rain it may sit under the oak', () => {
  const picture = G.garden({ season: 'summer', houses: ALL_HOUSES });
  for (const house of Object.keys(ALL_HOUSES)) for (const does of Object.values(A.INSIDE)) {
    const { stand: [x, y], things, way } = W.placeOf('home', does, { house });
    const { door } = picture.places.find((p) => p.house === house);
    assert.ok(Math.abs(x - door[0]) < 40 && y > G.TURF + 10 && y <= picture.floor[1], `${does} ${house}: ${x}, ${y}`);
    assert.deepStrictEqual([things, way], [[], []]);
  }
  assert.deepStrictEqual(W.placeOf('home', 'shelters').stand, G.UNDER_THE_OAK);
  assert.ok(Math.abs(G.UNDER_THE_OAK[0] - picture.tree[0]) <= 10 && G.UNDER_THE_OAK[1] > picture.tree[1] + 8, 'before its trunk, and not beside its branches');
});

test('it neither stands in the shelter nor in a trunk, but in front of them', () => {
  // Whoever is behind the path is further up than the lowest row of it.
  for (const to of LANDS) for (const does of doings(to).filter((d) => d !== 'surf')) assert.ok(W.placeOf(to, does).stand[1] > G.TURF + 12, `${to} ${does}`);
  const hut = G.garden({}).places.find((p) => p.of === 'shelter' && p.shelter === 'hut');
  assert.ok(W.placeOf('sea', 'surf').stand[0] - 30 > hut.x + hut.wide, 'by the sea it is beside its hut with its board');
});

test('each thing out there is a sheet like all others, by day and by night, in each season', () => {
  const keys = new Set();
  for (const to of LANDS) for (const does of doings(to)) for (const { id } of W.placeOf(to, does, { lie: lie(to) }).things) for (const night of [false, true]) for (const snow of [false, true]) {
    if (keys.has([to, id, night, snow].join())) continue;
    keys.add([to, id, night, snow].join());
    const s = W.outsideSheet(id, { to, snow, stage: 5, night, weather: null });
    assert.deepStrictEqual(Object.keys(s), ['size', 'foot', 'palette', 'frames', 'clips'], id);
    assert.ok(s.foot.every((v) => Number.isInteger(v) && v >= 0 && v <= s.size), `${id}: ${s.foot}`);
    for (const f of s.frames) assert.ok(f.length === s.size && f.every((row) => row.length === s.size && [...row].every((c) => c === '.' || s.palette[c])), id);
    assert.ok(Object.values(s.palette).every((c) => /^#[0-9a-f]{6}([0-9a-f]{2})?$/.test(c)));
    for (const [n, ms, dx = 0, dy = 0] of s.clips.now) assert.ok(n < s.frames.length && ms >= 50 && Number.isInteger(dx) && Number.isInteger(dy), id);
    assert.ok(s.size <= 160, `${id} is ${s.size} wide`);
  }
  const all = (id, o) => JSON.stringify(W.outsideSheet(id, { to: 'sea', ...o }));
  assert.ok(all('fire', { night: true }).length > all('fire', {}).length, 'a fire gives light by night');
  assert.notStrictEqual(all('digging', { snow: true }), all('digging', {}));
  const easels = LANDS.flatMap((to) => [0, 1, 2, 3, 5].map((stage) => JSON.stringify(W.outsideSheet('easel', { to, stage }))));
  // An empty canvas is the same everywhere.
  assert.strictEqual(new Set(easels).size, 3 * 4 + 1, 'its picture comes on by steps, and it paints what it sees');
});

test('it fishes in water, and what it catches jumps out of that', () => {
  const water = { woods: 'summer', mountains: 'summer', sea: 'winter' };
  for (const [to, season] of Object.entries(water)) {
    const { s } = G.compose({ season });
    const { stand: [x, y] } = W.placeOf(to, 'fish');
    const sheet = W.outsideSheet('rod', { to });
    // The float is what is furthest to the right while nothing bites.
    const [float] = filled({ rows: sheet.frames[0], foot: sheet.foot }, [x, y]).sort((a, b) => b[0] - a[0]);
    const round = Array.from({ length: 11 * 7 }, (_, i) => [float[0] - 6 + (i % 11), float[1] - 3 + Math.floor(i / 11)]);
    const wet = round.filter(([cx, cy]) => { const [r, , blue] = rgbAt(s, cx, cy); return blue > r + 20; }).length;
    assert.ok(wet >= round.length * 0.8, `${to}: ${wet} of ${round.length} round the float are water`);
    // The fish is above that, for some of the time.
    assert.ok(sheet.frames.length > 10 && sheet.clips.now.some(([n]) => filled({ rows: sheet.frames[n], foot: sheet.foot }, [x, y]).some(([cx, cy]) => Math.abs(cx - float[0]) < 12 && cy < float[1] - 8 && cy > float[1] - 26)));
  }
});
/** The colour of the land there. */
function rgbAt(s, x, y) {
  const n = s.cells[s.at(x, y)];
  return [n >> 16, (n >> 8) & 255, n & 255];
}

test('while it is out the picture has its place there, and home is as it was', () => {
  for (const elders of [[], [1], [1, 2, 3, 4, 5]]) {
    const off = G.shiftOf(elders.length);
    const home = G.garden({ ...EVERYTHING, elders });
    for (const to of LANDS) {
      const { stand, roam } = W.placeOf(to, 'look');
      const out = G.garden({ ...EVERYTHING, elders, out: { stand, roam, still: [] } });
      const { stand: at, roam: about, shade, ...rest } = out;
      const { stand: own, roam: where, shade: _, ...same } = home;
      assert.deepStrictEqual([at, about], [[off + stand[0], stand[1]], roam.map((x) => off + x)]);
      assert.deepStrictEqual(rest, same, 'the ball, the egg, the corners and the picture are the same');
      assert.ok(own[0] < at[0] && where[0] < about[0]);
    }
  }
});

test('its castle is in the land, as large as it is by then', () => {
  const land = (castle, snow) => G.garden({ out: W.inLand({ to: 'sea', does: 'castle', snow, castle, lie: [] }) });
  const all = [null, 0, 1, 2, 3, 4].flatMap((castle) => [false, true].map((snow) => JSON.stringify(land(castle, snow).rows)));
  assert.deepStrictEqual([new Set(all).size, all[0] === all[1]], [11, true], 'of sand or of snow, and none before it has built');
  // It hides neither the door of the hut nor the buddy.
  const { places } = land(4, false);
  const { door } = places.find((p) => p.of === 'shelter' && p.shelter === 'hut');
  assert.ok(W.DOES.sea.castleAt[0] - 30 > door[0]);
  for (const to of LANDS) assert.ok(W.DOES[to].castleAt[1] < W.DOES[to].castle.at[1], 'it stands before it');
});

/** A door is so many columns wide to either side. */
const DOOR = 6;

test('there is a place at home for each thing it brings, where it covers nothing and nothing covers it', () => {
  assert.strictEqual(G.SHOWN.length, OUT.SHOWN_MOST);
  const box = ({ x, y, wide, tall }) => [x, y, x + wide, y + tall];
  const share = ([a, b, c, d], [e, f, g, h]) => Math.max(0, Math.min(c, g) - Math.max(a, e)) * Math.max(0, Math.min(d, h) - Math.max(b, f));
  for (const elders of [[], [1, 2, 3], [1, 2, 3, 4, 5, 6, 7, 8]]) for (const laid of [false, true]) for (const [season, more] of [['summer', {}], ['spring', { feast: 'easter' }], ['winter', { feast: 'christmas' }], ['autumn', { feast: 'halloween' }], ['summer', { cake: { years: 1, had: false }, party: true }]]) {
    const g = G.garden({ ...EVERYTHING, elders, laid, season, ...more });
    const finds = g.places.filter((p) => p.of === 'find');
    assert.strictEqual(finds.length, 12);
    const others = g.places.filter((p) => ['flower', 'thing', 'find', 'egg', 'cake', 'festive'].includes(p.of));
    for (const f of finds) {
      for (const o of others) if (o !== f) assert.strictEqual(share(box(f), box(o)), 0, `${f.n} ${f.find} and ${JSON.stringify(o)} (${season}, egg ${laid}, ${elders.length} old ones)`);
      assert.ok(f.y + f.tall <= g.floor[0] + 1, 'whoever walks by is before it');
    }
  }
  // Whatever it is, it is in nobody's door.
  const doors = G.garden(EVERYTHING).places.filter((p) => p.door).map((p) => p.door[0]);
  for (const find of Object.keys(OUT.FINDS)) for (const at of G.SHOWN) {
    const columns = filled(W.foundOut(find, false), at).map(([x]) => x);
    for (const door of doors) assert.ok(Math.min(...columns) > door + DOOR || Math.max(...columns) < door - DOOR, `${find} at ${at} is in the door at ${door}`);
  }
  // Until it is placed it is not there, and the picture says where it goes.
  const one = G.garden({ finds: [{ n: 7, find: 'shell', spot: 2, placed: false }], elders: [1, 2] });
  assert.deepStrictEqual([one.places.some((p) => p.of === 'find'), one.finds], [false, { 7: [G.shiftOf(2) + G.SHOWN[2][0], G.SHOWN[2][1]] }]);
  const put = G.garden({ finds: [{ n: 7, find: 'shell', spot: 2, placed: true }], elders: [1, 2] });
  assert.deepStrictEqual([put.finds, put.places.filter((p) => p.of === 'find').map(({ n, find }) => [n, find])], [{}, [[7, 'shell']]]);
  assert.notDeepStrictEqual(one.rows, put.rows);
});

test('what it brings is in its hands as it lies in the grass', () => {
  for (const find of Object.keys(OUT.FINDS)) for (const night of [false, true]) {
    const p = W.foundOut(find, night);
    assert.deepStrictEqual(Object.keys(p).sort(), ['foot', 'palette', 'rows', 'tall', 'wide'], find);
    assert.ok(p.rows.length === p.tall && p.rows.every((r) => r.length === p.wide) && p.wide <= 32 && filled(p, [0, 0]).length > 40, find);
  }
});

test('it tells of it at the foot of the tree, and the old ones sit round it', () => {
  for (const elders of [[], [1], [1, 2, 3]]) {
    const { tells: { at, seats }, floor, tree, places } = G.garden({ ...EVERYTHING, elders });
    assert.ok(Math.abs(at[0] - tree[0]) < 60 && seats.length === 3);
    for (const [x, y] of [at, ...seats]) assert.ok(y >= floor[0] && y <= floor[1] && Math.abs(x - at[0]) <= 60, `${x}, ${y}`);
    const all = [at, ...seats];
    all.forEach(([x, y], i) => all.slice(i + 1).forEach(([u, v]) => assert.ok(Math.abs(x - u) >= 20 || Math.abs(y - v) >= 14, 'nobody sits in anybody\'s lap')));
    assert.ok(places.every((p) => p.of !== 'thing' || Math.abs(p.x + p.wide / 2 - at[0]) > 14 || p.y + p.tall < at[1]));
  }
});

test('the small meadow is where it is, with what there is', () => {
  /** What is there only as something moves. */
  const MOVES = ['digging', 'falling'];
  for (const to of LANDS) for (const does of doings(to)) for (const night of [false, true]) {
    const out = { to, does, stage: 3, snow: false, castle: null, lie: lie(to) };
    const { stand, right, things } = W.placeOf(to, does, out);
    const small = W.inLand(out, { small: true });
    const [bare, all] = [W.inLand(out), small].map((where) => meadow({ night, out: where }));
    const what = `${to} ${does}`;
    assert.deepStrictEqual([bare.wide, bare.tall, bare.night], [260, 164, night]);
    assert.strictEqual(JSON.stringify(bare.rows) === JSON.stringify(all.rows), things.every(({ id }) => MOVES.includes(id)), what);
    assert.notDeepStrictEqual(bare.rows, meadow({ night }).rows, 'and not at home');
    // Its feet are where they are in the garden, as far as there is room for that. Out on the water all of the picture is further back.
    const under = (y) => (y < G.TURF ? G.UNDER : Math.min(y - G.TURF, G.UNDER));
    assert.deepStrictEqual([bare, all].map((m) => m.feet - m.turf), [stand, small.stand].map(([, y]) => under(y)), what);
    // Where it goes about it is where one sees it best, and what goes along with it there is with it.
    const { way } = W.placeOf(to, does);
    const [x0, y0] = small.stand;
    if (!way.length) assert.deepStrictEqual(small.stand, stand, what);
    else assert.ok(Math.min(...way.map((p) => p.at[0])) - 14 <= x0 && x0 <= Math.max(...way.map((p) => p.at[0])) && way.some((p) => Math.abs(p.at[1] - y0) < 8), `${what}: ${small.stand}`);
    const there = things.filter(({ id, rides }) => !MOVES.includes(id) && !rides.length);
    const along = small.still.length - there.length;
    assert.ok(way.length ? along >= 2 && small.still.some((q) => q.at[0] === x0 && q.at[1] === y0 - Math.max(0, y0 - G.TURF - G.UNDER) && q.turned === right) : along === 0, `${what}: ${along}`);
    const still = small.still.map(({ at }) => String(at));
    for (const { id, at: [x, y], front } of there) if (front) assert.ok(still.includes(String([x, G.TURF + under(stand[1])])), id); else if (id.startsWith('find-')) assert.ok(still.includes(String([x, y - stand[1] + G.TURF + under(stand[1])])), id);
    // With work to do it has put down what it holds, but not what it stands on.
    const busy = W.inLand(out, { small: true, free: false }).still;
    assert.deepStrictEqual(busy, small.still.slice(0, small.still.length - there.filter(({ front }) => front).length), what);
  }
  assert.strictEqual(meadow({}).feet - meadow({}).turf, G.UNDER);
  assert.notDeepStrictEqual(meadow({ pack: true }).rows, meadow({}).rows, 'with its bundle packed that is there as well');
});
