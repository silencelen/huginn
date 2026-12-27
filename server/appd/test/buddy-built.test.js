'use strict';
// What it has built at home, to be seen: the bed and the lookout at each step, in every season and under every sky, in nobody's way;
// and the buddy at each of the things it does there, with what it has in its paws.

const { test } = require('node:test');
const assert = require('node:assert');
const G = require('../lib/buddy/garden');
const B = require('../lib/buddy/builds');
const W = require('../lib/buddy/outside');
const M = require('../lib/buddy/mind');
const FR = require('../lib/buddy/frames');
const { festive: HATS } = require('../lib/buddy/art');
const { genomeFromSeed } = require('../lib/buddy/genome');
const { meadow } = require('../lib/buddy/meadow');
const { FINDS } = require('../lib/buddy/outing');
const { SEASONS } = require('../lib/buddy/land');
const { SOME: SKIES, inWords } = require('./fixtures/buddy-skies');

const HOUSES = Object.fromEntries(Object.keys(G.PLACES).map((house) => [house, 2]));
const upTo = (n) => Array.from({ length: n }, (_, i) => i + 1);
const apart = (q, o) => q.x + q.wide <= o.x || o.x + o.wide <= q.x || q.y + q.tall <= o.y || o.y + o.tall <= q.y;
const [least, most] = [(all) => all.reduce((a, b) => Math.min(a, b)), (all) => all.reduce((a, b) => Math.max(a, b))];
const rgb = (n) => [n >> 16, (n >> 8) & 255, n & 255];
const isSnow = (c) => { const [r, , b] = rgb(c); return r >= 190 && b >= 229; };
/** The pixels of the picture [n] of a sheet, with its foot at [x, y]: [column, row, colour]. */
const filled = ({ frames, palette, foot: [fx, fy] }, n, [x, y], turned = false) => frames[n].flatMap((row, j) => [...row].flatMap((c, i) => (c === '.' ? [] : [[turned ? x - (i - fx) : x + i - fx, y + j - fy, parseInt(palette[c].slice(1, 7), 16)]])));

const [IN_SPRING, IN_WINTER] = [['peas', 'lettuces', 'radishes'], ['leeks', 'kale', 'turnips']];
/** All the ways its bed can look in that [season], as builds.js has them: [what, patch]. */
function beds(season) {
  // Also in a winter without snow.
  const cold = ['winter', 'bare'].includes(season);
  const kinds = cold ? IN_WINTER : B.CROPS[season].slice(0, 3);
  const is = (o) => ({ step: 2, kinds: null, grown: 0, glass: null, basket: null, ...o });
  return [
    ['dug', is({ step: 1 })], ['with boards', is({})],
    ...['sown', 'sprouts', 'half grown', 'ripe'].map((what, grown) => [what, is({ kinds, grown, glass: cold ? 'shut' : null })]),
    ['with a basket', is({ basket: kinds })],
    ...(cold ? [['open', is({ kinds, grown: 3, glass: 'open' })], ['in the snow', is({ kinds: IN_SPRING, grown: 2 })]] : []),
  ];
}
const [FULL, ALL_STEPS] = [(season) => beds(season).find(([what]) => what === 'ripe')[1], B.STEPS.length];
/** As much of the land as there is round the two of them, without the old ones and their trees. */
const here = (o) => G.compose(o, () => ({ left: 740, top: 60, wide: 270, tall: 200 }));
/** Each pixel by which two pictures of the same land are not the same: [column, row]. */
function changed(a, b) {
  const all = [];
  for (let i = 0; i < a.cells.length; i++) if (a.cells[i] !== b.cells[i]) all.push([a.left + (i % a.wide), a.top + Math.floor(i / a.wide)]);
  return all;
}

// ---- the bed and the lookout ----------------------------------------------------------------------------------------------------

test('both have their place on the grass between the last house and the woods, and stand in nobody\'s way', () => {
  const finds = G.SHOWN.map((_, n) => ({ n: n + 1, find: Object.keys(FINDS)[n % Object.keys(FINDS).length], spot: n, placed: true }));
  const home = Object.keys(G.CORNERS).map((corner, i) => ({ thing: Object.keys(M.THINGS)[i], corner, placed: true }));
  const flowers = G.BEDS.map((_, bed) => ({ day: '2027-05-01', bed, kind: 'calm' }));
  for (const [season, elders] of [['spring', []], ['summer', upTo(3)], ['autumn', upTo(8)], ['winter', upTo(6)]]) {
    const more = { spring: { feast: 'easter' }, summer: { party: true }, autumn: { feast: 'halloween' }, winter: { feast: 'christmas' } }[season];
    const o = { season, houses: HOUSES, elders, finds, home, flowers, laid: true, clothes: ['bow', 'hat'], ...more };
    const bare = G.compose(o);
    const off = G.shiftOf(elders.length);
    for (const [what, patch] of [['nothing', null], ...beds(season)]) for (const lookout of what === 'ripe' ? [0, 1, 2, 3, 4, ALL_STEPS] : [ALL_STEPS]) {
      const g = G.compose({ ...o, builds: { patch, lookout } });
      const is = `${season}, ${elders.length} old ones, a bed: ${what}, ${lookout} steps`;
      const built = g.places.filter((q) => q.of === 'build');
      assert.deepStrictEqual(built.map((q) => q.build), [...(patch ? ['patch'] : []), ...(lookout ? ['lookout'] : [])], is);
      for (const q of built) {
        const mid = q.x + q.wide / 2 - off;
        assert.ok(q.x - off > 750 && q.x + q.wide - off < 994, `${is}: ${JSON.stringify(q)}`);
        assert.ok(Math.abs(mid - (q.build === 'patch' ? 818 : 930)) < 12, `${is}: ${q.build} at ${mid}`);
        for (const other of g.places) if (other !== q) assert.ok(apart(q, other), `${is}: ${JSON.stringify([q, other])}`);
        for (const [x, y] of [g.stand, g.egg, g.ball, g.tells.at, ...g.tells.seats, ...(g.party ? [g.party.at, ...g.party.seats] : [])]) assert.ok(apart(q, { x: x - 16, y: y - 30, wide: 32, tall: 32 }), is);
      }
      // All else is where it was.
      assert.deepStrictEqual(g.places.filter((q) => q.of !== 'build'), bare.places, is);
      for (const k of ['walk', 'floor', 'stand', 'egg', 'ball', 'tree', 'corners', 'finds', 'tells', 'party', 'lanterns', 'air', 'ground']) assert.deepStrictEqual(g[k], bare[k], `${is}: ${k}`);
      // The picture is another one where they stand, and only there; and nobody who walks by goes over the foot of it.
      const all = changed(g.s, bare.s);
      for (const [x, y] of all) assert.ok(y <= g.floor[0] + 1 && built.some((q) => x >= q.x - 4 && x < q.x + q.wide + 4 && y >= q.y && y < q.y + q.tall + 4), `${is}: ${x}, ${y}`);
      // It goes about as far as that.
      assert.strictEqual(g.roam[0], bare.roam[0]);
      assert.strictEqual(g.roam[1], most([bare.roam[1], ...built.map((q) => q.x + q.wide)]), is);
      // One has to see all of it, and no more than that.
      assert.deepStrictEqual(g.seen, [least([bare.seen[0], ...built.map((q) => q.y - 6)]), bare.seen[1]], is);
    }
  }
  // Nothing has been built yet: that is as if there were no such thing.
  const { s, ...nothing } = G.compose({ builds: B.seenAs(B.newBuilds(), { season: 'summer' }) });
  const { s: plain, ...same } = G.compose({});
  assert.deepStrictEqual([changed(s, plain), nothing], [[], same]);
});

test('each step of either is another picture, in every season and under every sky', () => {
  for (const sky of SKIES) {
    const looks = new Set([JSON.stringify([...here(sky).s.cells])]);
    const tall = [];
    for (let lookout = 1; lookout <= ALL_STEPS; lookout++) {
      const { s, places } = here({ ...sky, builds: { patch: null, lookout } });
      looks.add(JSON.stringify([...s.cells]));
      tall.push(places.find((q) => q.of === 'build').tall);
    }
    assert.ok(tall.every((n, i) => !i || n >= tall[i - 1]) && tall[3] > tall[2] + 30, `${inWords(sky)}: ${tall}`);
    for (const [, patch] of beds(sky.season)) looks.add(JSON.stringify([...here({ ...sky, builds: { patch, lookout: 0 } }).s.cells]));
    assert.strictEqual(looks.size, 1 + ALL_STEPS + beds(sky.season).length, inWords(sky));
  }
});

test('whatever it can sow looks like itself from week to week, and one can tell from its little stick what it will be', () => {
  for (const season of SEASONS) for (const night of [false, true]) {
    const looks = (patch) => { const { s } = here({ season, night, builds: { patch: { step: 2, kinds: null, grown: 0, glass: null, basket: null, ...patch }, lookout: 0 } }); return s; };
    const empty = looks({});
    for (let grown = 0; grown <= B.RIPE; grown++) {
      const all = new Map();
      for (const kind of B.KINDS) {
        // It alone in the row in front, whatever else is there.
        const others = B.KINDS.filter((k) => k !== kind).slice(0, 2);
        const s = looks({ kinds: [...others, kind], grown });
        const own = changed(s, empty).filter(([, y]) => y > G.BUILDS.patch[1] - 24).map(([x, y]) => `${x} ${y} ${s.cells[s.at(x, y)]}`).join();
        all.set(kind, own);
      }
      assert.strictEqual(new Set(all.values()).size, B.KINDS.length, `${season}, ${grown}`);
    }
  }
});

test('in winter it grows under glass, with a light there by night; and snow lies on what has nothing over it', () => {
  const at = (season, night, builds) => here({ season, night, builds });
  const count = (g, bare, is) => changed(g.s, bare.s).filter(([x, y]) => is(g.s.cells[g.s.at(x, y)])).length;
  for (const season of SEASONS) {
    const bare = at(season, false, {});
    // The glass there is in a winter without snow is as light as that.
    const full = at(season, false, { patch: season === 'bare' ? null : FULL(season), lookout: ALL_STEPS });
    assert.strictEqual(count(full, bare, isSnow) > 60, season === 'winter', `${season}: ${count(full, bare, isSnow)}`);
  }
  const winter = beds('winter');
  const patch = (what) => ({ patch: winter.find(([is]) => is === what)[1], lookout: 0 });
  const [warm, lamp] = [([r, , b]) => r > b + 40 && r > 150, ([r, g, b]) => r > 235 && g > 200 && b < 200].map((is) => (c) => is(rgb(c)));
  const dark = at('winter', true, {});
  assert.ok(count(at('winter', true, patch('ripe')), dark, lamp) > 5, 'a lamp is lit in there');
  assert.strictEqual(count(at('winter', true, patch('in the snow')), dark, lamp), 0, 'and none over what was not sown for the winter');
  // Up on the lookout there is one, too, once that is finished, and its star is golden then as well.
  const lit = (lookout) => count(at('summer', true, { patch: null, lookout }), at('summer', true, {}), warm);
  assert.ok(lit(5) > 60 && lit(4) < lit(5) - 40, `${[1, 2, 3, 4, 5].map(lit)}`);
  assert.deepStrictEqual([1, 2, 3].map(lit), [0, 0, 0]);
});

// ---- the buddy at it ---------------------------------------------------------------------------------------------------------------

const AT_IT = Object.keys(B.DOES);
const placeOf = (does) => W.placeOf('home', does, { kinds: IN_SPRING });
const sheetOf = (id, does, o = {}) => W.outsideSheet(id, { to: 'home', does, snow: o.season === 'winter', stage: 0, kinds: IN_SPRING, night: false, weather: null, ...o });

test('it stands beside that on the grass, before it, and looks at it; and up there by its ladder', () => {
  const { places, floor, s } = here({ builds: { patch: FULL('summer'), lookout: ALL_STEPS } });
  const [patch, lookout] = ['patch', 'lookout'].map((build) => places.find((q) => q.build === build));
  for (const does of AT_IT) {
    const { stand: [x, y], right, by, roam, things } = placeOf(does);
    assert.deepStrictEqual([right, roam], [true, null], does);
    const [fx, fy] = by || [x, y];
    assert.ok(fy >= floor[0] && fy <= floor[1], `${does}: ${fy}`);
    const its = ['lookout', 'stars'].includes(does) ? lookout : patch;
    // It looks to the right, and there it is.
    assert.ok(fx > its.x - 14 && fx < its.x + its.wide, `${does}: ${fx} beside ${JSON.stringify(its)}`);
    assert.ok(fy >= its.y + its.tall - 1, `${does}: it is before that`);
    // What it holds is where it is, and all of it is in the picture.
    for (const q of things.filter((t) => t.front && !t.rides.length)) assert.deepStrictEqual(q.at, [x, y], q.id);
    for (const q of things.filter((t) => !t.rides.length)) assert.ok(q.at[0] > 700 && q.at[0] < 1_000 && q.at[1] > 60 && q.at[1] <= floor[1], q.id);
  }
  // Up on its floor: there is the ladder all the way down from there.
  const { stand: [x, y], by } = placeOf('stars');
  assert.ok(by[0] === x && y < by[1] - 60 && y > lookout.y + 50, `${y}`);
  const bare = here({ builds: { patch: FULL('summer'), lookout: 0 } }).s;
  for (let row = y + 12; row < by[1] - 3; row += 1) assert.ok([-6, 6].some((dx) => [0, 1].some((k) => s.cells[s.at(x + dx + k, row)] !== bare.cells[bare.at(x + dx + k, row)])), `the ladder at ${row}`);
});

test('the smallest and the tallest of them can look over the rail, with the tallest hat there is', () => {
  const { stand: [x, y] } = placeOf('stars');
  const rail = filled(sheetOf('rail', 'stars'), 0, [x, y]);
  const top = least(rail.map(([, row]) => row));
  const [s, roofless] = [ALL_STEPS, 3].map((lookout) => here({ builds: { patch: null, lookout } }).s);
  // The first row of the roof over where its head is.
  let roof = 0;
  for (let row = s.top; row < y - 20; row++) if (s.cells[s.at(x, row)] !== roofless.cells[roofless.at(x, row)]) roof = row;
  let [tallest, smallest] = [0, 32];
  for (const seed of ['30', '14', '7c', 'e1', '40']) for (const stage of ['fledgling', 'grown', 'elder']) for (const festive of [null, ...new Set(Object.values(HATS))]) {
    const { parts, shimmer } = genomeFromSeed(seed.repeat(32));
    const { frames, clips } = FR.buddySheet({ parts, shimmer }, { stage, pose: 'idle', mood: 'content', dressed: null, festive });
    const tall = most(clips.now.map(([n, , , dy = 0]) => 30 - dy - frames[n].findIndex((row) => /[^.]/.test(row))));
    [tallest, smallest] = [Math.max(tallest, tall), Math.min(smallest, tall)];
    // At least half of what there is of it is over the rail: its eyes are.
    assert.ok(y - tall > roof, `${seed}, ${stage}, ${festive}: its head at ${y - tall}, the roof down to ${roof}`);
    assert.ok(top - (y - tall) >= tall / 2, `${seed}, ${stage}: ${top - y + tall} of ${tall} rows over the rail`);
  }
  assert.ok(tallest >= 29 && smallest <= 16, `${smallest} to ${tallest} rows`);
});

test('the rail before it is the one in the land, pixel for pixel, in every light', () => {
  const { stand: [x, y] } = placeOf('stars');
  for (const sky of SKIES) {
    const { s } = here({ ...sky, builds: { patch: null, lookout: ALL_STEPS } });
    const rail = filled(sheetOf('rail', 'stars', sky), 0, [x, y]);
    assert.ok(rail.length > 200, inWords(sky));
    for (const [px, py, c] of rail) assert.strictEqual(c, s.cells[s.at(px, py)], `${inWords(sky)}: at ${px}, ${py}`);
  }
});

test('each thing it has there is a sheet like all others, by day and by night, in each season', () => {
  for (const does of AT_IT) for (const { id } of placeOf(does).things) for (const sky of SKIES) {
    const s = sheetOf(id, does, sky);
    const what = `${id}, ${inWords(sky)}`;
    assert.deepStrictEqual(Object.keys(s), ['size', 'foot', 'palette', 'frames', 'clips'], what);
    assert.ok(s.size <= 160 && s.foot.every((v) => Number.isInteger(v) && v >= 0 && v < s.size), `${what}: ${s.foot} of ${s.size}`);
    for (const f of s.frames) assert.ok(f.length === s.size && f.every((row) => row.length === s.size && [...row].every((c) => c === '.' || s.palette[c])), what);
    assert.ok(Object.values(s.palette).every((c) => /^#[0-9a-f]{6}([0-9a-f]{2})?$/.test(c)), what);
    for (const [n, ms, dx = 0, dy = 0] of s.clips.now) assert.ok(n < s.frames.length && ms >= 50 && Number.isInteger(dx) && Number.isInteger(dy), what);
    assert.ok(JSON.stringify(s.clips).length < 24_000, what);
  }
  assert.ok(W.isThere('pit', { to: 'home', does: 'dig' }) && !W.isThere('spade', { to: 'home', does: 'sow' }) && !W.isThere('kite', { to: 'home', does: 'dig' }));
  assert.deepStrictEqual(W.gamesOf({ to: 'home', does: 'dig' }), []);
  // One basket is not like another.
  assert.notDeepStrictEqual(W.outsideSheet('picks', { to: 'home', kinds: IN_WINTER }), W.outsideSheet('picks', { to: 'home', kinds: IN_SPRING }));
  assert.notDeepStrictEqual(W.drawnAs('picks', { to: 'home', kinds: ['leeks', 'kale', 'lettuces'] }), W.drawnAs('picks', { to: 'home', kinds: IN_WINTER }), 'nor taken for one');
});

test('it goes along its bed with its can, and back, and what it pours falls on what grows there', () => {
  const { stand, way, things } = placeOf('water');
  const { places } = here({ builds: { patch: FULL('summer'), lookout: 0 } });
  const bed = places.find((q) => q.build === 'patch');
  assert.deepStrictEqual(way[0].at, stand, 'it begins where it stands');
  const all = way.reduce((sum, { ms }) => sum + ms, 0);
  assert.ok(all <= 30_000 && all - way[0].ms <= 14_000, `${all}, ${all - way[0].ms} of that back to where it began`);
  way.forEach((p, i) => {
    const { at: [nx, ny] } = way[(i + 1) % way.length];
    assert.deepStrictEqual(Object.keys(p), ['at', 'ms', 'up', 'clip']);
    const goes = Math.hypot(nx - p.at[0], ny - p.at[1]);
    assert.ok(p.ms >= 200 && goes / p.ms <= 0.06 && p.up === 0 && p.clip === (goes ? 'walk' : i === 1 || p.ms > 1_500 ? 'now' : 'walk'), `${i}: ${JSON.stringify(p)}`);
    assert.ok(p.at[0] > bed.x - 10 && p.at[0] < bed.x + bed.wide && p.at[1] === stand[1], `${i}`);
  });
  // On each of them it has either a can that pours, where it stands, or one that does not.
  const on = (id) => things.find((q) => q.id === id).rides;
  assert.deepStrictEqual([...on('pours'), ...on('can')].sort(), way.map((_, i) => i));
  for (const i of on('pours')) assert.deepStrictEqual(way[i].at, way[i + 1].at, 'it stands still as it pours');
  // It looks the way it last went: to the right on the way there, for which its sheet is turned round (outside.js), and at the end to the
  // left. What falls ends in the earth of the bed.
  const sheet = sheetOf('pours', 'water');
  const right = (i) => { const from = way.slice(0, i).findLast(({ at: [col] }) => col !== way[i].at[0]); return !from || from.at[0] < way[i].at[0]; };
  assert.deepStrictEqual(on('pours').map(right), [true, true, false]);
  for (const i of on('pours')) {
    const wet = sheet.clips.now.flatMap(([n]) => filled(sheet, n, way[i].at, right(i))).filter(([, , c]) => { const [r, , b] = rgb(c); return b > 190 && b > r + 60; });
    assert.ok(wet.length > 20, `${wet.length}`);
    for (const [x, y] of wet) assert.ok(x > bed.x && x < bed.x + bed.wide && y > bed.y && y < bed.y + bed.tall - 8, `${i}: ${x}, ${y}`);
  }
});

test('what it brings in goes into its basket, one of each kind after the other', () => {
  const { stand: [x, y] } = placeOf('pick');
  const [there, none] = [IN_SPRING, null].map((basket) => here({ builds: { patch: { step: 2, kinds: IN_SPRING, grown: 3, glass: null, basket }, lookout: 0 } }).s);
  const its = changed(there, none);
  const basket = [least(its.map(([col]) => col)), most(its.map(([col]) => col))];
  assert.ok(basket[1] - basket[0] > 18 && basket[0] > x + 8, `it stands beside it: ${basket}`);
  const { clips: { now } } = sheetOf('picks', 'pick');
  const kinds = [...new Set(now.map(([n]) => n))];
  assert.deepStrictEqual(kinds, [0, 3, 1, 2].sort((a, b) => kinds.indexOf(a) - kinds.indexOf(b)));
  for (const kind of [0, 1, 2]) {
    const steps = now.filter(([n]) => n === kind);
    // Held up for a moment, and then up in the air and down.
    assert.ok(steps.some(([, ms]) => ms > 600));
    const [, , dx, dy] = steps.at(-1);
    assert.ok(x + dx > basket[0] + 4 && x + dx < basket[1] - 4 && y + dy > least(its.map(([, row]) => row)) - 8 && dy < -10, `${kind}: at ${[x + dx, y + dy]} into ${basket}`);
    assert.ok(least(steps.map(([, , , up]) => up)) < dy - 4);
  }
});

test('the small meadow is where it is, with all that is there, and is whole', () => {
  for (const does of AT_IT) for (const sky of SKIES.filter((q) => !q.weather && q.night === (does === 'stars'))) {
    const out = { to: 'home', does, snow: sky.season === 'winter', stage: 0, castle: null, kinds: IN_SPRING, lie: [], wind: 0 };
    const builds = { patch: FULL(sky.season), lookout: ALL_STEPS };
    const [there, free] = [true, false].map((held) => meadow({ ...sky, houses: HOUSES, elders: [1, 2], builds, out: W.inLand(out, { small: true, free: held }) }));
    const what = `${does}, ${inWords(sky)}`;
    for (const p of [there, free]) assert.ok(p.rows.length === p.tall && p.rows.every((row) => row.length === p.wide && [...row].every((c) => p.palette[c])), what);
    assert.ok(there.feet > there.turf && there.feet <= there.turf + G.UNDER, what);
    // What it has in its paws is there only while it has it.
    const holds = placeOf(does).things.some((q) => q.front && !q.held && !['picks'].includes(q.id) && !q.rides.length);
    assert.strictEqual(JSON.stringify([there.rows, there.palette]) === JSON.stringify([free.rows, free.palette]), !holds, what);
    const home = meadow({ ...sky, houses: HOUSES, elders: [1, 2], builds });
    assert.notDeepStrictEqual(there.rows, home.rows, what);
  }
});
