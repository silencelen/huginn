'use strict';
// What it plays with on its trips, by itself and with its person: the ways it goes on its board and on its skis, its kite in the
// wind there is, its guitar by the fire, and where there is what to play. Then the same over the wire, and what is counted of it.
// What it does when is in buddy-outing.test.js, the other places and pictures out there are in buddy-outside.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const G = require('../lib/buddy/garden');
const MIND = require('../lib/buddy/mind');
const OUT = require('../lib/buddy/outing');
const S = require('../lib/buddy/state');
const W = require('../lib/buddy/outside');
const { camp } = require('../lib/buddy/camps');
const { CAMP, SHELTERS, TAKEN } = require('../lib/buddy/walls');
const { movingIn, movingSheet } = require('../lib/buddy/moving');
const RAMPS = require('../lib/buddy/ramps');
const { SEASONS } = require('../lib/buddy/land');
const { USAGE, DAY, GROWN, scratch, file, fakeTalker, timed, plan } = require('./fixtures/buddy-rig');

const LANDS = Object.keys(OUT.LANDS);
const { TURF } = G;
const ALL_DOES = ['fish', 'castle', 'paint', 'look', 'kite', 'surf', 'ski', 'guitar', 'fire', 'stars', 'sleep', 'inside'];
/** What it can be at in a land in some season, whatever the hour. */
const doings = (to, season) => ALL_DOES.filter((does) => OUT.thingsToDo(to, season).includes(does) || ['guitar', 'fire', 'sleep', 'inside'].includes(does) || (does === 'stars' && OUT.LANDS[to].sky));
/** Three things lie about there, to be found. */
const lie = (to) => OUT.LANDS[to].finds.slice(0, 3);
/** No client takes a sheet that is larger. */
const LARGEST = 192;

/** The columns and rows of one picture of a sheet that are not see-through, with its foot at [x, y], or the other way round. */
const filled = ({ frames, foot: [fx, fy] }, n, [x, y], right = false) => frames[n].flatMap((row, r) => [...row].flatMap((c, i) => (c === '.' ? [] : [[right ? x - i + fx : x + i - fx, y + r - fy]])));
/** The colour of the land there, and whether that is water. */
const rgbAt = (s, x, y) => { const n = s.cells[s.at(x, y)]; return [n >> 16, (n >> 8) & 255, n & 255]; };
const isWater = (s, x, y) => { const [r, , blue] = rgbAt(s, x, y); return blue > r + 14; };
/** The places of the land that look another way with [out] in it, as "x y". */
function covered(season, out) {
  const [bare, full] = [null, 4].map((castle) => G.compose({ season, out: W.inLand({ ...out, castle, snow: season === 'winter', stage: 0, lie: [] }) }).s);
  const all = new Set();
  full.cells.forEach((c, i) => { if (c !== bare.cells[i]) all.add(`${i % full.wide} ${Math.floor(i / full.wide)}`); });
  return all;
}
const length = (steps) => steps.reduce((sum, [, ms]) => sum + ms, 0);

// ---- the ways it goes -------------------------------------------------------------------------------------------------------

test('it goes to surf and to ski on a way that ends where it began, and nowhere else for anything it does', () => {
  for (const to of LANDS) for (const does of new Set(SEASONS.flatMap((season) => doings(to, season)))) {
    const { stand, way, things } = W.placeOf(to, does);
    const goes = (to === 'sea' && does === 'surf') || (to === 'mountains' && does === 'ski');
    assert.strictEqual(way.length > 0, goes, `${to} ${does}`);
    if (!goes) { assert.ok(things.every((t) => t.rides.length === 0), `${to} ${does}`); continue; }
    assert.deepStrictEqual(way[0].at, stand, 'it begins where it stands');
    // Whoever waits for it to be there again waits for no longer than this.
    assert.ok(length(way.map(({ ms }) => [0, ms])) <= 30_000 && way.slice(1).reduce((sum, { ms }) => sum + ms, 0) <= 14_000, `${does}: ${way.map(({ ms }) => ms)}`);
    way.forEach((p, k) => {
      const next = way[(k + 1) % way.length];
      const [dx, dy] = [next.at[0] - p.at[0], next.at[1] - p.at[1]];
      assert.ok(Object.keys(p).join() === 'at,ms,up,clip' && ['now', 'walk'].includes(p.clip) && p.ms >= 200 && p.up >= 0, `${does} ${k}`);
      assert.ok(Math.hypot(dx, dy) / p.ms <= 0.06, `${does} ${k}: that is too fast for it`);
      assert.ok(p.clip === 'walk' || dx * (to === 'sea' ? -1 : 1) >= 0, `${does} ${k}: on foot it goes back, and not forward`);
    });
    for (const { id, rides, held } of things) assert.ok(!held && rides.every((k, i) => k >= 0 && k < way.length && (!i || k > rides[i - 1])), `${does}: ${id} on ${rides}`);
    // What it stands on is there all the way.
    for (const id of to === 'sea' ? ['surfboard'] : ['skis', 'poles']) assert.deepStrictEqual(things.find((t) => t.id === id).rides, way.map((_, k) => k), id);
  }
  // At rest it looks the way it is about to go: down over the snow, and out of its picture by the sea.
  const { way: down } = W.placeOf('mountains', 'ski');
  assert.ok(down[0].at[0] > down.at(-1).at[0] && down[2].up > 15, 'and it hops over the mound');
});

test('its wave rises as it begins to ride, and breaks as it ends', () => {
  const { way, things } = W.placeOf('sea', 'surf');
  const { rides } = things.find((t) => t.id === 'wave');
  const sheet = W.outsideSheet('wave', { to: 'sea' });
  assert.strictEqual(length(sheet.clips.now), rides.reduce((sum, k) => sum + way[k].ms, 0), 'its clip is just as long as that');
  const high = sheet.clips.now.map(([n]) => sheet.foot[1] - sheet.frames[n].findIndex((row) => /[^.]/.test(row)));
  assert.ok(high[0] < 25 && high.at(-1) < 25 && Math.max(...high) > 40, `${high}`);
  assert.ok(high.slice(4, -4).every((h) => h > 40), 'and rolls in between');
});

test('it rides on the water, and its wave goes over nothing that stands on the beach', () => {
  const { way, things } = W.placeOf('sea', 'surf');
  const { s } = G.compose({ season: 'summer' });
  const taken = covered('summer', { to: 'sea', does: 'surf' });
  assert.ok(taken.size > 1_000, 'its castle, and its bucket');
  const on = (id) => { const t = things.find((q) => q.id === id); const sheet = W.outsideSheet(id, { to: 'sea' }); return { ...t, sheet, all: [...new Set(sheet.clips.now.map(([n]) => n))] }; };
  const [wave, board] = [on('wave'), on('surfboard')];
  let lowest = 0;
  way.forEach((p, k) => {
    const next = way[(k + 1) % way.length].at;
    const right = next[0] > p.at[0];
    const many = Math.max(1, Math.abs(next[0] - p.at[0]));
    for (let i = 0; i <= many; i += 3) {
      const at = [0, 1].map((n) => Math.round(p.at[n] + ((next[n] - p.at[n]) * i) / many));
      if (k > 1 && k < way.length - 1) for (const dx of [-16, -8, 0, 8, 16]) if (at[0] + dx < G.LAND.wide) assert.ok(isWater(s, at[0] + dx, at[1] + 2), `${k}: there is no water under it at ${at[0] + dx}, ${at[1] + 2}`);
      for (const { rides, sheet, all, at: [dx, dy] } of [wave, board]) if (rides.includes(k)) for (const n of all) for (const [x, y] of filled(sheet, n, [at[0] + (right ? -dx : dx), at[1] + dy], right)) {
        assert.ok(!taken.has(`${x} ${y}`), `${k}: it goes over its castle at ${x}, ${y}`);
        lowest = Math.max(lowest, y);
      }
    }
  });
  assert.ok(lowest < TURF - 1, `nor over the path: ${lowest}`);
});

test('it skis over snow, on this side of the path and not through its castle', () => {
  const { way, things } = W.placeOf('mountains', 'ski');
  const taken = covered('winter', { to: 'mountains', does: 'ski' });
  const { s } = G.compose({ season: 'winter' });
  for (const { at: [x, y] } of way) {
    assert.ok(y > TURF + 12 && y <= G.garden({ season: 'winter' }).floor[1], `${y}`);
    const [r, g, b] = rgbAt(s, x, y + 2);
    assert.ok(Math.min(r, g, b) > 150, `there is snow at ${x}, ${y}: ${[r, g, b]}`);
  }
  // On the way back up, too, it is before the castle: its feet are lower than all of that.
  const foot = Math.max(...[...taken].map((q) => Number(q.split(' ')[1])));
  for (const id of ['tracks', 'mound', 'landing']) {
    const { at } = things.find((t) => t.id === id);
    for (const [x, y] of filled(W.outsideSheet(id, { to: 'mountains', snow: true }), 0, at)) assert.ok(!taken.has(`${x} ${y}`) && x < G.LAND.wide, `${id} at ${x}, ${y}`);
  }
  assert.ok(way.filter(({ at: [x] }) => x > G.beyond(780)).every(({ at: [, y] }) => y > foot), `${foot}`);
});

test('all there is to be seen out there is where a view goes: from one end of the land to the other, and no higher than it shows', () => {
  for (const to of LANDS) for (const season of SEASONS) for (const does of doings(to, season)) for (const wind of does === 'kite' ? [0, 1, 2] : [1]) {
    const o = { to, does, snow: season === 'winter', stage: 5, wind, castle: null, lie: lie(to) };
    const { walk: [from, end], seen: [top, low] } = G.garden({ season, out: W.inLand(o) });
    assert.deepStrictEqual(W.inLand(o), W.inLand({ ...o, wind: 0 }), 'with another wind the land is the same picture');
    const what = `${to} in ${season}: ${does}, wind ${wind}`;
    const inView = (x, half, of) => assert.ok(x - half >= from && x + half < end, `${what}: ${of} at ${x}`);
    const { stand, way, things } = W.placeOf(to, does, o);
    // It takes sixteen columns to each side, and what goes along with it is drawn for one that looks to the left.
    const places = way.length ? way.map((p, k) => ({ at: p.at, k, right: way[(k + 1) % way.length].at[0] > p.at[0] })) : [{ at: stand, k: 0, right: true }];
    for (const { at: [x] } of places) inView(x, 16, 'it');
    for (const { id, at, rides } of things) {
      const sheet = W.outsideSheet(id, o);
      for (const { at: [x, y], k, right } of places) {
        if (rides.length && !rides.includes(k)) continue;
        const foot = rides.length ? [x + (right ? -at[0] : at[0]), y + at[1]] : at;
        for (const [n, , dx = 0, dy = 0] of sheet.clips.now) for (const [px, py] of filled(sheet, n, [foot[0] + dx, foot[1] + dy], rides.length > 0 && right)) {
          // A wave comes in from the open sea, and is seen as soon as its crest is; and a star falls out of the sky.
          assert.ok(px >= from && (px < end || (id === 'wave' && x + 34 < end)) && py <= low, `${what}: ${id} is at ${px}, ${py}`);
          if (id !== 'falling') assert.ok(py >= top, `${what}: ${id} is at ${px}, ${py}, over what a view has to show`);
        }
      }
    }
    const deep = Math.max(...filled(W.outsideSheet('hole', o), 0, [0, 0]).map(([, y]) => y));
    for (const g of W.gamesOf(o)) {
      if (g.at) inView(g.at[0], 16, g.id);
      if (g.roam) g.roam.forEach((x) => inView(x, 16, 'its run'));
      if (g.area) { inView(g.area[0][0] - 24, 16, 'it digs'); g.area.forEach(([x, y]) => { inView(x, 24, 'a hole'); assert.ok(y + deep <= low, `${what}: ${y}`); }); }
      for (const [x] of g.hops || []) inView(x, 5, 'a stone');
      for (const { id, at: [x] } of g.things || []) inView(x, 15, id);
    }
  }
});

// ---- its toys ---------------------------------------------------------------------------------------------------------------

test('the more wind there is the higher its kite flies, on a string that is in its paw', () => {
  const kites = [0, 1, 2].map((wind) => W.outsideSheet('flying', { to: 'sea', wind }));
  const tops = kites.map(({ frames, foot }) => Math.max(...frames.map((rows) => foot[1] - rows.findIndex((row) => /[^.]/.test(row)))));
  assert.ok(tops[0] < tops[1] && tops[1] < tops[2], `${tops}`);
  const round = kites.map(({ clips }) => length(clips.now));
  assert.ok(round[0] > round[1] && round[1] > round[2], `and the faster it goes about: ${round}`);
  kites.forEach((sheet, wind) => sheet.frames.forEach((_, n) => {
    // For one that looks to the right, whose paw is there.
    const all = filled(sheet, n, [0, 0]);
    assert.ok(all.some(([x, y]) => Math.abs(x - 9) <= 2 && Math.abs(y + 13) <= 2), `${wind}, ${n}: the string ends in the air`);
    for (const to of ['mountains', 'sea']) { const { stand: [x, y] } = W.placeOf(to, 'kite'); assert.ok(all.every(([dx, dy]) => y + dy > 0 && x + dx < G.LAND.wide), `${to}, ${wind}: it is out of the picture`); }
  }));
  for (const to of ['mountains', 'sea']) assert.deepStrictEqual(W.placeOf(to, 'kite').things.map(({ id, held, front }) => [id, held, front]), [['flying', true, false]], 'it is there for as long as it stands there');
});

test('it plays its guitar beside its face and not before it, in the light of its fire', () => {
  for (const to of LANDS) {
    const { stand, right, things } = W.placeOf(to, 'guitar');
    assert.strictEqual(right, true);
    assert.deepStrictEqual(things.filter((t) => t.front).map((t) => [t.id, t.at]), [['notes', stand], ['guitar', stand]]);
    const fire = things.find((t) => t.id === 'fire');
    assert.ok(stand[0] - fire.at[0] > 25 && stand[0] - fire.at[0] < 60, `${to}: it sits by it`);
    assert.deepStrictEqual(W.placeOf(to, 'fire').things.find((t) => t.id === 'fire').at, fire.at, 'which is the one it roasts something over');
  }
  for (const night of [false, true]) {
    const sheet = W.outsideSheet('guitar', { to: 'woods', night });
    // Its eyes are in the columns to the left of that, and higher than what is left of it there.
    sheet.frames.forEach((_, n) => { for (const [x, y] of filled(sheet, n, [0, 0])) assert.ok(x > 3 && (x > 6 || y > -10), `${n}: ${x}, ${y}`); });
  }
  assert.deepStrictEqual(...[false, true].map((night) => W.outsideSheet('guitar', { to: 'woods', night }).palette), 'by night the fire shines on it');
});

test('every sheet of what is out there is one the apps take', () => {
  const ids = new Set();
  for (const to of LANDS) for (const season of SEASONS) for (const does of doings(to, season)) for (const night of [false, true]) {
    const out = { to, does, snow: season === 'winter', stage: 2, night, weather: null, lie: lie(to) };
    for (const id of [...W.placeOf(to, does, out).things.map((t) => t.id), ...W.gamesOf(out).flatMap((g) => [...g.sheets, ...(g.things || []).map((t) => t.id)])]) {
      assert.strictEqual(W.isThere(id, out), true, id);
      for (const wind of id === 'flying' ? [0, 1, 2] : [1]) {
        const key = [id, night, out.snow, to, wind].join();
        if (ids.has(key)) continue;
        ids.add(key);
        const { size, foot, frames, palette, clips } = W.outsideSheet(id, { ...out, wind });
        assert.ok(size <= LARGEST && foot.every((v) => v >= 0 && v < size) && frames.every((rows) => rows.length === size), `${key}: ${size}`);
        assert.ok(frames.every((rows) => rows.every((row) => [...row].every((c) => c === '.' || palette[c]))), key);
        for (const steps of Object.values(clips)) for (const [n, ms] of steps) assert.ok(frames[n] && ms >= 50, key);
        assert.ok(clips.now.length > 0 && JSON.stringify(clips).length < 24_000, key);
      }
    }
  }
  for (const id of ['flying', 'guitar', 'notes', 'surfboard', 'wave', 'skis', 'poles', 'spray', 'tracks', 'mallow', 'pebble', 'hole', 'chest', 'digging', 'kite']) assert.ok([...ids].some((key) => key.startsWith(`${id},`)), id);
  const clips = (id) => Object.keys(W.outsideSheet(id, { to: 'sea' }).clips).sort();
  assert.deepStrictEqual([clips('mallow'), clips('chest'), clips('kite')], [['brown', 'burnt', 'golden', 'now', 'white'], ['now', 'open', 'shut'], ['now']]);
  for (const id of ['wave', 'kite', 'hole', 'telescope', '', '__proto__', undefined]) assert.strictEqual(W.isThere(id, { to: 'woods', does: 'sleep', night: true }), false, `${id}`);
});

test('its toys are not in their room while it has them with it, and nothing else is another picture', () => {
  const at = (p, x, y) => p.palette[p.rows[y][x]];
  for (const night of [false, true]) for (const [shelter] of Object.entries(SHELTERS)) for (const [part] of CAMP.parts.entries()) {
    const finds = OUT.LANDS[LANDS.find((to) => OUT.LANDS[to].shelter === shelter)].finds;
    const full = camp({ shelter, part, finds }, { night });
    for (const does of [null, ...ALL_DOES]) {
      const now = camp({ shelter, part, finds, does }, { night });
      const [of, where, toy] = TAKEN[does] || [];
      if (of !== shelter || where !== part) { assert.deepStrictEqual(now, full, `${shelter} ${part}, ${does}`); continue; }
      const other = full.rows.flatMap((row, y) => [...row].flatMap((_, x) => (at(full, x, y) === at(now, x, y) ? [] : [[x, y]])));
      assert.ok(other.length > 500, `${shelter}: ${toy}, ${other.length} pixels`);
      const is = full.places.find((q) => q.of === 'toy' && q.toy === toy);
      assert.deepStrictEqual(now.places, full.places.filter((q) => q !== is), 'there is nothing to press where it was');
      // The rest of the wall is as it was, and so is what stands there.
      const [left, right] = [Math.min(...other.map(([x]) => x)), Math.max(...other.map(([x]) => x))];
      assert.ok(right - left < 40, `${toy}: ${left} to ${right}`);
      if (is) assert.ok(left >= is.x - 6 && right <= is.x + is.wide + 6, `${toy}: ${left} to ${right}`);
    }
  }
  assert.deepStrictEqual(Object.values(TAKEN).map(([, , toy]) => toy).sort(), ['guitar', 'kite', 'skis', 'surfboard']);
});

test('the wind is seen where its kite flies: nothing of it, a little, or more', () => {
  const gusts = (flies, o = {}) => movingIn({ season: 'summer', ...o, flies }).filter((m) => m.id === 'gust');
  assert.deepStrictEqual([gusts(null).length, ...[0, 1, 2].map((wind) => gusts({ to: 'sea', wind }).length)], [0, 0, 2, 3]);
  const around = [1, 2].map((wind) => { const { clips } = movingSheet('gust', { wind }); return Object.values(clips).map(length).reduce((a, b) => a + b) / Object.keys(clips).length; });
  assert.ok(around[1] < around[0], `they come more often: ${around}`);
  for (const to of ['mountains', 'sea']) for (const wind of [1, 2]) {
    const { stand: [x] } = W.placeOf(to, 'kite');
    const sheet = movingSheet('gust', { wind });
    for (const { clip, at } of gusts({ to, wind })) {
      const steps = sheet.clips[clip];
      assert.ok(steps && Math.abs(at[0] - x) < 100, `${to} ${wind} ${clip}`);
      assert.ok(steps.some(([n]) => sheet.frames[n].every((row) => /^\.+$/.test(row))), 'between two of them there is none');
      for (const [n, , dx = 0, dy = 0] of steps) for (const [px, py] of filled(sheet, n, [at[0] + dx, at[1] + dy])) assert.ok(px < G.LAND.wide && py > 0 && py < TURF + 48, `${to} ${wind}: ${px}, ${py}`);
    }
  }
});

// ---- with its person --------------------------------------------------------------------------------------------------------

test('what there is to play goes by the land, the season, the hour and the weather', () => {
  const games = (to, o = {}) => W.gamesOf({ to, does: 'look', ...o }).map((g) => g.id).join(' ');
  assert.deepStrictEqual(LANDS.map((to) => games(to)), ['roast stones treasure', 'kite roast stones treasure', 'kite roast stones treasure'], 'no kite among trees');
  assert.deepStrictEqual(LANDS.map((to) => games(to, { snow: true })), ['roast treasure', 'kite roast treasure', 'kite roast stones treasure'], 'only the sea has no ice');
  assert.deepStrictEqual(LANDS.map((to) => games(to, { night: true, does: 'guitar' })), ['roast stones treasure', 'roast stones treasure', 'roast stones treasure'], 'nobody sees a kite in the dark');
  assert.strictEqual(games('sea', { weather: 'fog' }), 'roast stones treasure');
  for (const to of LANDS) for (const does of ['sleep', 'inside']) assert.strictEqual(games(to, { does }), '');
  // It does not matter what it is at by itself.
  for (const does of ALL_DOES.slice(0, -2)) assert.deepStrictEqual(W.gamesOf({ to: 'sea', does }), W.gamesOf({ to: 'sea', does: 'look' }), does);
});

test('a stone hops on water, away from it, and less far each time', () => {
  const HOPS = { woods: [3, 4], mountains: [5, 5], sea: [7, 7] };
  for (const to of LANDS) for (const season of to === 'sea' ? SEASONS : ['spring', 'summer', 'autumn']) {
    const { s } = G.compose({ season });
    const { at, right, hops } = W.gamesOf({ to, does: 'look' }).find((g) => g.id === 'stones');
    const [least, most] = HOPS[to];
    assert.ok(right && hops.length >= least && hops.length <= most, `${to}: ${hops.length}`);
    assert.ok(at[1] > TURF + 12 && hops[0][0] > at[0] + 12, 'it stands on the shore');
    const far = hops.map(([x, y], i) => { const [px, py] = i ? hops[i - 1] : at; return Math.hypot(x - px, y - py); });
    assert.ok(hops.every(([x], i) => !i || x > hops[i - 1][0]) && far.every((d, i) => !i || d <= far[i - 1]), `${to}: ${far.map(Math.round)}`);
    for (const [x, y] of hops) {
      const round = Array.from({ length: 5 * 3 }, (_, i) => [x - 2 + (i % 5), y - 1 + Math.floor(i / 5)]);
      assert.ok(round.filter(([cx, cy]) => isWater(s, cx, cy)).length >= 12, `${to} in ${season}: there is no water at ${x}, ${y}`);
    }
  }
});

test('where it digs there is ground and nothing else, in every season', () => {
  const hard = new Set(['stone', 'rock', 'bark'].flatMap((ramp) => RAMPS[ramp]).map((c) => parseInt(c.slice(1), 16)));
  for (const to of LANDS) for (const season of SEASONS) {
    const out = { to, does: 'look', snow: season === 'winter' };
    const { area: [[x0, y0], [x1, y1]] } = W.gamesOf(out).find((g) => g.id === 'treasure');
    const { floor, walk } = G.garden({ season });
    assert.ok(x1 - x0 >= 200 && x0 - 24 > walk[0] && x1 < walk[1] && y0 >= floor[0] && y1 <= floor[1] && y1 - y0 >= 8, `${to}: ${[x0, y0, x1, y1]}`);
    const hole = W.outsideSheet('hole', { ...out });
    const [left, top, right, foot] = filled(hole, 0, [0, 0]).reduce(([a, b, c, d], [x, y]) => [Math.min(a, x), Math.min(b, y), Math.max(c, x), Math.max(d, y)], [0, 0, 0, 0]);
    // Neither a rock nor a trunk has a hole in it.
    const { s } = G.compose({ season });
    for (let x = x0 + left; x < x1 + right - 12; x += 2) for (let y = y0 + top; y < y1 + foot - 8; y += 2) {
      let many = 0;
      for (let i = 0; i < 12; i++) for (let j = 0; j < 8; j++) many += Number(hard.has(s.cells[s.at(x + i, y + j)]));
      assert.ok(many < 20, `${to} in ${season}: something hard is in the ground at ${x}, ${y}`);
    }
    // Nor its castle, nor its fire.
    for (const q of covered(season, out)) { const [x, y] = q.split(' ').map(Number); assert.ok(x < x0 + left || x > x1 + right || y < y0 + top, `${to} in ${season}: its castle is at ${q}`); }
    const { at: [fx, fy] } = W.placeOf(to, 'fire').things.find((t) => t.id === 'fire');
    assert.ok(fx < x0 + left || fx > x1 + right || fy < y0 + top, `${to}: its fire is at ${fx}, ${fy}`);
  }
});

test('it runs along under its kite where it can walk, and sits by its fire with something sweet as it does by itself', () => {
  for (const to of LANDS) {
    const { walk } = G.garden({});
    const games = W.gamesOf({ to, does: 'look' });
    const kite = games.find((g) => g.id === 'kite');
    if (kite) assert.ok(kite.roam[0] >= W.DOES[to].roam[0] && kite.roam[1] <= W.DOES[to].roam[1] && kite.roam[1] < walk[1] && kite.roam[0] <= kite.at[0] && kite.at[0] <= kite.roam[1], `${to}: ${kite.roam}`);
    const { stand, right, things } = W.placeOf(to, 'fire');
    const { at, right: looks, things: there } = games.find((g) => g.id === 'roast');
    assert.deepStrictEqual([at, looks, there], [stand, right, things.filter((t) => !t.front).map(({ id, at: foot }) => ({ id, at: foot }))]);
    // What it holds is right over the tip of the flames, so that both are seen, and it is what it holds by itself as well.
    const [mallow, stick, fire] = ['mallow', 'stick', 'fire'].map((id) => W.outsideSheet(id, { to }));
    const [fx, fy] = there.find((t) => t.id === 'fire').at;
    mallow.frames.forEach((_, n) => {
      const held = filled(mallow, n, at);
      const left = Math.min(...held.map(([x]) => x));
      const sweet = held.filter(([x]) => x < left + 7).map(([, y]) => y);
      assert.ok(Math.abs(left + 3.5 - fx) < 3 && fy - Math.max(...sweet) >= 15 && fy - Math.max(...sweet) <= 19, `${to}: ${left - fx}, ${fy - Math.max(...sweet)}`);
      const before = new Set(held.map(String));
      fire.frames.forEach((__, k) => { const flame = filled(fire, k, [fx, fy]); assert.ok(flame.filter((p) => before.has(String(p))).length < flame.length / 10, `${to}: it is before the flame`); });
    });
    assert.deepStrictEqual(filled(stick, 0, at), filled(mallow, 1, at));
  }
});

// ---- what is counted --------------------------------------------------------------------------------------------------------

const T0 = Date.UTC(2027, 7, 2, 12);
function grown(o = {}) {
  const { state } = S.hatch(S.freshState({ now: T0, seed: '14'.repeat(32) }), { client: 'desktop', now: T0, tz: 'UTC', serverZone: 'UTC' });
  return { ...S.lived(state, { inputTokens: GROWN, outputTokens: 0 }, T0).state, party: null, ...o };
}

test('how it went is counted with it, of one day: the most hops, and what was golden or burnt', () => {
  let s = grown();
  const played = (...all) => { for (const [game, went, t = T0] of all) s = S.play(s, 'game', t, 0, { game, went }).state; return Object.fromEntries(Object.entries(s.touch.played).filter(([, n]) => n)); };
  assert.deepStrictEqual(played(['stones', 3], ['stones', 6], ['stones', 5]), { stones: 3, hops: 6 });
  assert.deepStrictEqual(played(['roast', 'golden'], ['roast', 'burnt'], ['roast', 'white'], ['roast', 'brown'], ['roast', 'golden']), { stones: 3, roast: 5, hops: 6, golden: 2, burnt: 1 });
  assert.deepStrictEqual(played(['kite', 7], ['treasure', 'golden']), { kite: 1, roast: 5, stones: 3, treasure: 1, hops: 6, golden: 2, burnt: 1 }, 'the others went as they went');
  // What nobody can have thrown is as if it had not been said.
  const before = structuredClone(s.touch.played);
  for (const went of [0, 10, -1, 2.5, '7', null, undefined, {}, [7], NaN, Infinity]) assert.deepStrictEqual(S.wentOf('stones', went), {}, `${went}`);
  for (const went of ['Golden', 'raw', 5, null, undefined, {}, 'constructor', '__proto__']) assert.deepStrictEqual(S.wentOf('roast', went), {}, `${went}`);
  assert.deepStrictEqual([S.wentOf('stones', 1), S.wentOf('stones', 9), S.wentOf('ball', 5)], [{ hops: 1 }, { hops: 9 }, {}]);
  assert.deepStrictEqual(s.touch.played, before);
  assert.deepStrictEqual(played(['stones', 2, T0 + DAY]), { stones: 1, hops: 2 }, 'and the next day begins with none');
  const repairs = [];
  assert.deepStrictEqual([S.normalize(JSON.parse(JSON.stringify(s)), { now: T0, repairs }), repairs], [s, []]);
});

test('a file that knows of three games is sound, and has played none of the others', () => {
  const s = grown();
  const read = (played) => { const raw = JSON.parse(JSON.stringify(s)); raw.touch.played = played; const repairs = []; return [S.normalize(raw, { now: T0, repairs }).touch.played, repairs]; };
  assert.deepStrictEqual(read({ ball: 2, hide: 1, lift: 0 }), [{ ...S.newPlayed(), ball: 2, hide: 1 }, []]);
  assert.deepStrictEqual(read({ ...S.newPlayed(), stones: 4, hops: 7 })[1], []);
  for (const bad of [{ ball: 2 }, { ball: 1, hide: 0, lift: 0, kite: -1 }, { ball: 1, hide: 0, lift: 0, hops: 'x' }, null, 5]) assert.deepStrictEqual(read(bad)[0], S.newPlayed(), JSON.stringify(bad));
});

// ---- over the wire ----------------------------------------------------------------------------------------------------------

const thoughts = (o) => ({ ok: true, usage: USAGE, thoughts: { diary: 'A day.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null, ...o } });
/** The hub at [start], with one that has been out in the land [to] since the day before that, and so many [old] ones before it. */
async function outIn(to, start, { old = 0, more = {}, ...rig } = {}) {
  const born = start - 40 * DAY;
  const { state } = S.hatch(S.freshState({ now: born, seed: '14'.repeat(32) }), { client: 'desktop', now: born, tz: 'UTC', serverZone: 'UTC' });
  const own = S.lived(state, { inputTokens: GROWN, outputTokens: 0 }, born).state;
  const day = new Date(start - DAY).toISOString().slice(0, 10);
  const dir = scratch();
  fs.mkdirSync(path.join(dir, 'buddy'));
  fs.writeFileSync(file(dir, 'state.json'), JSON.stringify({
    ...own, party: null, rest: { ...own.rest, seenAt: start }, mind: { ...own.mind, madeAt: start - DAY }, outings: { ...own.outings, seq: 1 },
    outing: { seq: 1, to, phase: 'there', at: start - DAY, ready: null, day, from: 600, why: 'I want to.', finds: [], foundOn: null, made: null, story: null }, ...more,
  }));
  const talker = fakeTalker(Array.from({ length: 5 }, () => thoughts({})));
  const w = await timed({ start, talker, dataDir: dir, readPlan: () => plan(30, 40), ...rig });
  const body = async (p) => (await w.call('GET', p)).body;
  Object.assign(w, {
    garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy'), sheet: (q) => w.call('GET', `/v1/buddy/sheet?of=${q}`), st: () => w.hub.state(),
    play: (o) => w.call('POST', '/v1/buddy/play', o),
    /** Half an hour later its person looks in again. */
    later: async (minutes = 30) => { w.go(minutes); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); },
    /** On to the next time it does this. */
    until: async (does) => {
      for (let i = 0; i < 100; i++) { if ((await w.garden()).outing.does === does) return; await w.later(); }
      throw new Error(`it does not ${does}`);
    },
  });
  const s = w.st();
  const [m] = s.family;
  s.family = [...Array.from({ length: old }, (_, i) => ({ ...structuredClone(m), generation: i + 1, retiredAt: born - (old - i) * DAY })), { ...m, generation: old + 1 }];
  await w.later(0);
  assert.strictEqual((await w.garden()).outing.phase, 'there');
  return w;
}
const NOON = { summer: Date.UTC(2027, 7, 3, 12), winter: Date.UTC(2027, 0, 12, 12) };

test('the apps are told of its way and of what goes along, and of what there is to play, with a sheet for each', async () => {
  for (const [to, season, does, old] of [['sea', 'summer', 'surf', 8], ['mountains', 'winter', 'ski', 0]]) {
    const w = await outIn(to, NOON[season], { old });
    try {
      await w.until(does);
      const { outing } = await w.garden();
      const out = { to, does, snow: season === 'winter' };
      const is = W.placeOf(to, does);
      // The trees of those before it move all of the land.
      const off = G.shiftOf(old);
      const here = ([x, y]) => [off + x, y];
      assert.ok(old === 0 || off > 0);
      assert.deepStrictEqual([outing.at, outing.way], [here(is.stand), is.way.map((p) => ({ ...p, at: here(p.at) }))]);
      assert.deepStrictEqual(outing.things.map(({ sheet, ...t }) => t), is.things.map((t) => (t.rides.length ? t : { ...t, at: here(t.at) })), 'from its feet, what goes along');
      for (const { id, sheet } of outing.things) { const s = await w.sheet(`outside&id=${id}`); assert.deepStrictEqual([s.status, s.body.key], [200, sheet], id); }
      const games = W.gamesOf(out);
      assert.deepStrictEqual([outing.games.map((g) => g.id), (await w.buddy()).outing.plays], Array(2).fill(games.map((g) => g.id)));
      for (const g of outing.games) for (const [id, sheet] of [...Object.entries(g.sheets), ...(g.things || []).map((t) => [t.id, t.sheet])]) {
        const s = await w.sheet(`outside&id=${id}`);
        assert.deepStrictEqual([s.status, s.body.key], [200, sheet], `${g.id}: ${id}`);
      }
      const of = (id) => outing.games.find((g) => g.id === id);
      const own = (id) => games.find((g) => g.id === id);
      assert.deepStrictEqual([of('kite').at, of('kite').roam, of('treasure').area, of('roast').things.map((t) => t.at)], [here(own('kite').at), own('kite').roam.map((x) => off + x), own('treasure').area.map(here), own('roast').things.map((t) => here(t.at))]);
      assert.deepStrictEqual(of('stones')?.hops, own('stones')?.hops.map(here));
      for (const q of ['outside&id=telescope', 'outside&id=flying', 'outside', 'outside&id=__proto__']) assert.strictEqual((await w.sheet(q)).status, 404, q);
    } finally { await w.close(); }
  }
});

test('while a session is at work all the time it does out there what it does there, with what it holds for that', async () => {
  const w = await outIn('sea', NOON.summer);
  const works = (state = 'running') => w.look({ name: 'a', state, stateSince: Math.floor(w.now() / 1000) - 60 });
  try {
    const seen = new Map();
    // From noon until its person has gone to bed, a look every ten minutes, and they are there.
    for (let i = 0; i < 11 * 6; i++) {
      w.go(10); works(); await w.tick();
      const [{ outing }, { buddy }] = [await w.garden(), await w.buddy()];
      if (['sleep', 'inside'].includes(outing.does) || buddy.mood.pose === 'glad') continue;
      assert.deepStrictEqual([buddy.mood.pose, buddy.mood.mood, buddy.mood.settled], ['idle', 'content', outing.does !== 'look'], outing.does);
      // Nothing of what it needs for that is left out.
      const all = W.placeOf('sea', outing.does, { lie: outing.things.filter((q) => q.id.startsWith('find-')).map((q) => q.id.slice(5)) }).things.map((q) => q.id);
      assert.deepStrictEqual(outing.things.map((q) => q.id), all, outing.does);
      seen.set(outing.does, (seen.get(outing.does) || 0) + 1);
    }
    assert.ok(seen.size >= 3, JSON.stringify([...seen]));
    // A question it holds up, whatever it was at.
    works('attention'); await w.tick();
    assert.strictEqual((await w.buddy()).buddy.mood.pose, 'waiting');
  } finally { await w.close(); }
});

test('by night there is no kite to be had, and asleep nothing at all', async () => {
  const w = await outIn('sea', NOON.summer);
  const offers = async () => { const g = await w.garden(); const b = await w.buddy(); assert.deepStrictEqual(b.outing.plays, g.outing.games.map((x) => x.id)); return b.outing.plays.join(' '); };
  try {
    assert.strictEqual(await offers(), 'kite roast stones treasure');
    while (new Date(w.now()).getUTCHours() !== 23) await w.later();
    await w.later();
    assert.strictEqual(await offers(), 'roast stones treasure');
    assert.deepStrictEqual([(await w.sheet('outside&id=mallow')).status, (await w.sheet('outside&id=kite')).status], [200, 404]);
    // Its person is gone, and it goes to bed.
    w.go(5 * 60); await w.tick();
    assert.deepStrictEqual([(await w.garden()).outing.does, await offers()], ['sleep', '']);
    assert.strictEqual((await w.sheet('outside&id=mallow')).status, 404);
  } finally { await w.close(); }
});

test('while its account has nothing left it lies in its bed there by day as well, and there is nothing to play', async () => {
  for (const [to, noon, does, thing] of [['sea', NOON.summer, 'surf', 'surfboard'], ['mountains', NOON.winter, 'ski', 'skis'], ['woods', NOON.summer, 'paint', 'easel']]) {
    let left = plan(30, 40);
    const w = await outIn(to, noon, { readPlan: () => left });
    const bed = `sheet?of=bed`;
    const is = async () => { const g = await w.garden(); const b = await w.buddy(); return [b.buddy.mood.pose === 'asleep', b.outing.does, g.outing.does, g.outing.inside, g.outing.way.length, g.outing.things.length, g.sheets.bed !== null, b.outing.plays.join(), g.outing.games.map((x) => x.id).join()]; };
    const asleep = [true, 'sleep', 'sleep', true, 0, 0, true, '', ''];
    try {
      await w.until(does);
      const [, , , , , things, , plays] = await is();
      assert.ok(things > 0 && plays, to);
      const small = (await w.buddy()).sheets.meadow;
      left = plan(100, 40);
      w.go(1); await w.tick();
      assert.deepStrictEqual(await is(), asleep, to);
      assert.notStrictEqual((await w.buddy()).sheets.meadow, small, 'nor is it out there in the small picture');
      const { outing: { at }, sheets } = await w.garden();
      const { body } = await w.call('GET', `/v1/buddy/${bed}`);
      assert.ok(body.key === sheets.bed && at.length === 2);
      assert.strictEqual((await w.sheet(`outside&id=${thing}`)).status, 404);
      const { played } = w.st().touch;
      for (const game of S.OUT_THERE) assert.strictEqual((await w.play({ game })).status, 200);
      assert.deepStrictEqual(w.st().touch.played, played, 'it has slept through that');
      // There is something again, and it gets up.
      left = plan(10, 41);
      w.go(1); await w.tick();
      const [slept, , now] = await is();
      assert.deepStrictEqual([slept, now], [false, does], to);
    } finally { await w.close(); }
  }
});

test('the wind is that of the last hour on the server, and its kite and the gusts go by it', async () => {
  const w = await outIn('sea', NOON.summer);
  const sees = (...states) => { for (const state of states) w.look({ name: 'a', state }); };
  const now = async () => {
    const { outing, moving } = await w.garden();
    const flying = outing.things.find((t) => t.id === 'flying');
    const gusts = moving.filter((m) => m.id === 'gust');
    for (const { sheet, clip } of gusts) { const s = await w.sheet('moving&id=gust'); assert.ok(s.body.key === sheet && s.body.clips[clip]); }
    assert.strictEqual((await w.sheet('outside&id=flying')).body.key, flying.sheet);
    return [outing.does, outing.wind, gusts.length, flying.sheet];
  };
  try {
    sees('idle');
    await w.until('kite');
    // For an hour nothing is done.
    for (let i = 0; i < 61; i++) { w.go(1); sees('idle'); }
    await w.tick();
    const [none, less, few, low] = await now();
    assert.deepStrictEqual([none, less, few], ['kite', 0, 0]);
    // And then a lot. It does not turn within a quarter of an hour.
    for (let i = 0; i < 6; i++) sees('running', 'idle');
    w.go(1); sees('idle'); await w.tick();
    assert.strictEqual((await now())[1], 0);
    for (let i = 0; i < 16; i++) { w.go(1); sees('idle'); }
    await w.tick();
    const [still, more, many, high] = await now();
    assert.deepStrictEqual([still, more, many, high === low], ['kite', 2, 3, false]);
  } finally { await w.close(); }
});

test('what is played with it out there is counted for its day, and what cannot be is not', async () => {
  const w = await outIn('sea', NOON.summer);
  const COUNTS = ['balls', 'finds', 'lifts', 'kites', 'roasts', 'stones', 'digs', 'hops', 'golden', 'burnt'];
  const that = () => Object.fromEntries(Object.entries(w.st().days.find((d) => d.day === '2027-08-03')).filter(([k]) => COUNTS.includes(k)));
  const GONE = ['kite', 'roast', 'stones', 'treasure', 'hops', 'golden', 'burnt'];
  try {
    const calls = w.talker.calls.length;
    for (const [o, status] of [
      [{ game: 'kite' }, 200], [{ game: 'stones', went: 4 }, 200], [{ game: 'stones', went: 6 }, 200], [{ game: 'stones', went: 99 }, 200], [{ game: 'roast', went: 'golden' }, 200], [{ game: 'roast', went: 'burnt' }, 200],
      [{ game: 'roast', went: { golden: 1 } }, 200], [{ game: 'treasure', went: 3 }, 200], [{ game: 'chess' }, 400], [{ went: 3 }, 400], [{ game: 'played' }, 400], [{ game: ['kite'] }, 400],
    ]) assert.strictEqual((await w.play(o)).status, status, JSON.stringify(o));
    // Its ball lies at home.
    for (const game of S.AT_HOME) assert.strictEqual((await w.play({ game })).status, 200);
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, calls, 'none of it is a call');
    await w.later(11);
    assert.deepStrictEqual(that(), { kites: 1, stones: 3, roasts: 3, digs: 1, hops: 6, golden: 1, burnt: 1 });
    assert.strictEqual((await w.garden()).days.at(-1).hops, 6);
    assert.ok((await w.told()).includes(['Today my person flew my kite with me once, and I ran along underneath.', 'Today we held something sweet over the fire three times. It came out golden once. It burned once.',
      'Today we skipped stones, and one of them hopped six times.', 'Today we looked for treasure once: they pointed, and I dug.'].join('\n')));
    // Asleep it plays nothing, and at home nothing of that.
    w.go(16 * 60); await w.tick();
    assert.strictEqual((await w.garden()).outing.does, 'sleep');
    for (const game of S.OUT_THERE) assert.strictEqual((await w.play({ game, went: 5 })).status, 200);
    assert.deepStrictEqual(that(), { kites: 1, stones: 3, roasts: 3, digs: 1, hops: 6, golden: 1, burnt: 1 });
    w.st().outing = null;
    await w.later(8 * 60);
    assert.strictEqual((await w.garden()).outing, null);
    assert.strictEqual((await w.play({ game: 'ball' })).status, 200);
    for (const game of S.OUT_THERE) assert.strictEqual((await w.play({ game, went: 5 })).status, 200);
    assert.ok(GONE.every((k) => !w.st().touch.played[k]) && w.st().touch.played.ball === 1, JSON.stringify(w.st().touch.played));
  } finally { await w.close(); }
});
test('whoever is back after days finds it up and glad, with nothing left on the account too, until it lies down again', async () => {
  const w = await outIn('sea', NOON.summer, { readPlan: () => plan(100, 40), more: { rest: { seenAt: NOON.summer - 4 * DAY, abedAt: 0, upAt: 0, joyAt: 0, ahead: 0 } } });
  const is = async () => {
    const [g, b] = [await w.garden(), await w.buddy()];
    return [b.buddy.mood.pose, b.outing.does === 'sleep', g.outing.does === 'sleep', g.outing.inside, g.sheets.bed !== null, b.outing.plays.length > 0, b.outing.plays.join() === g.outing.games.map((x) => x.id).join()];
  };
  try {
    assert.deepStrictEqual(await is(), ['glad', false, false, false, false, true, true]);
    const { played } = w.st().touch;
    await w.play({ game: 'stones', went: 3 });
    assert.strictEqual(w.st().touch.played.stones, played.stones + 1);
    w.go(11); await w.tick();
    assert.deepStrictEqual(await is(), ['asleep', true, true, true, true, false, true], 'and it has nothing left still');
  } finally { await w.close(); }
});

test('only what there is in that land in that season is counted, be it over by now, and no stone hops further than there is water', async () => {
  const played = async (to, noon, ...of) => {
    const w = await outIn(to, noon);
    try {
      for (const o of of) assert.strictEqual((await w.play(o)).status, 200, JSON.stringify(o));
      const { kite, roast, stones, treasure, hops } = w.st().touch.played;
      return [kite, roast, stones, treasure, hops];
    } finally { await w.close(); }
  };
  const all = [{ game: 'kite' }, { game: 'roast', went: 'golden' }, { game: 'stones', went: 3 }, { game: 'treasure' }];
  assert.deepStrictEqual(await played('sea', NOON.winter, ...all), [1, 1, 1, 1, 3]);
  assert.deepStrictEqual(await played('mountains', NOON.summer, ...all), [1, 1, 1, 1, 3]);
  assert.deepStrictEqual(await played('mountains', NOON.winter, ...all), [1, 1, 0, 1, 0], 'its lake has ice on it');
  assert.deepStrictEqual(await played('woods', NOON.summer, ...all), [0, 1, 1, 1, 3], 'no kite flies under the trees');
  assert.deepStrictEqual(await played('woods', NOON.winter, ...all), [0, 1, 0, 1, 0]);
  // They had its kite when it got dark over that.
  assert.deepStrictEqual(await played('sea', Date.UTC(2027, 7, 3, 21, 30), { game: 'kite' }), [1, 0, 0, 0, 0]);
  for (const [to, most] of [['woods', 4], ['mountains', 5], ['sea', 7]]) {
    assert.strictEqual(W.PLAYS[to].stones.hops.length, most);
    assert.deepStrictEqual(await played(to, NOON.summer, { game: 'stones', went: most }), [0, 0, 1, 0, most]);
    assert.deepStrictEqual(await played(to, NOON.summer, { game: 'stones', went: most + 1 }), [0, 0, 1, 0, 0], to);
  }
});

test('whatever a client says of how a game went, it is a game that has been played', async () => {
  const w = await outIn('sea', NOON.summer);
  try {
    const odd = [{ toString: 1 }, { valueOf: null, toString: null }, [], [3], '3', '__proto__', true, null, -1, 2.5, 1e9];
    for (const [i, went] of odd.entries()) {
      assert.strictEqual((await w.play({ game: 'stones', went })).status, 200, JSON.stringify(went));
      assert.deepStrictEqual([w.st().touch.played.stones, w.st().touch.played.hops], [i + 1, 0], JSON.stringify(went));
    }
  } finally { await w.close(); }
});

test('a day it has slept through out there is not told as one on its board', async () => {
  let left = plan(100, 40);
  const noon = NOON.summer;
  const w = await outIn('sea', noon, { readPlan: () => left });
  try {
    const slept = async () => { await w.hub.flush(); return w.st().days.find((d) => d.day === '2027-08-03').slept; };
    const passes = async (hours, there) => { for (let n = 0; n < hours * 12; n++) { if (there) await w.later(5); else { w.go(5); await w.tick(); } } };
    await passes(8, true);
    const byDay = await slept();
    assert.ok(byDay >= 460 && byDay <= 480, `${byDay} minutes`);
    // From eleven on it sleeps because it is night, whoever is up with it, and that is no part of this.
    await passes(4, true);
    assert.ok(await slept() <= byDay + 180, `${byDay}, and then ${await slept()}`);
    await passes(6, false);
    // As soon as there is something on the account again it thinks that day over.
    left = plan(10, 41);
    await passes(4, true);
    const { day: lines } = MIND.promptLines(w.talker.calls.find((c) => c.task === 'day').day);
    assert.ok(lines.includes('I was so tired that I slept in my hut for half the day.'), lines.join('\n'));
    assert.ok(!lines.some((l) => /my board|castle|easel|kite|fishing|looking for|guitar|on a stick/.test(l)), lines.join('\n'));
  } finally { await w.close(); }
});
