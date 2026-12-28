'use strict';
// How each of the things goes that the buddy gets up to by itself: that every picture there is to be seen has been drawn, that the way it goes
// for it ends where it begins, that nothing is further away than a client can show it, how somebody of each nature takes it to be found, and what
// lies there afterwards. When it does which of them is in buddy-doings.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const DO = require('../lib/buddy/doings');
const SC = require('../lib/buddy/scenes');
const { propSheet } = require('../lib/buddy/props');
const { buddySheet, ACTS } = require('../lib/buddy/frames');
const { Scene } = require('../lib/buddy/drawn');
const { genomeFromSeed } = require('../lib/buddy/genome');
const { LAND, TURF, POOLS, LIGHTS, garden, shiftOf } = require('../lib/buddy/garden');

const SEED = '14'.repeat(32);
const like = (more = {}) => ({ ...genomeFromSeed(SEED), personality: { 'bold-shy': 3, 'chatty-quiet': 3, 'tidy-messy': 3, 'warm-prickly': 3, 'curious-content': 3, ...more } });
/** All there are: each place, each step, by day and by night, and with none, one and more of the old ones in the oak. */
const ALL = DO.WHAT.flatMap((what) => {
  const { takes = [0], big = 0 } = DO.DOINGS[what];
  const spots = takes.map((_, spot) => ({ what, spot }));
  const steps = what === 'box' ? [{ unearths: false }, { unearths: true }] : big ? Array.from({ length: big }, (_, step) => ({ step })) : [{}];
  const also = what === 'swings' ? [0, 1, 2].map((elders) => ({ elders })) : what === 'tea' ? [{ night: true }, { night: false }] : [{}];
  return spots.flatMap((a) => steps.flatMap((b) => also.map((c) => ({ ...a, ...b, ...c }))));
});
const label = (o) => JSON.stringify(o);
const sceneOf = (o, genome = like()) => SC.sceneOf({ seq: 1, ...o, genome, seed: SEED });
/** How many pictures there are of what is called so. */
const manyOf = (name) => new Scene(0, 0).of(`own ${name}`).is.many || 1;
/** The largest picture a client takes. */
const LARGEST = 192;

test('there is a scene for each of them, and one that has a word of its own', () => {
  assert.ok(ALL.length >= 24, `${ALL.length}`);
  assert.deepStrictEqual([...new Set(ALL.map((o) => SC.doesOf({ step: 0, ...o })))].sort(),
    ['angel', 'balloon', 'boats', 'books', 'box', 'cart', 'floats', 'gazes', 'hideout', 'leaps', 'rainmusic', 'rides', 'shadow', 'swings', 'tea', 'unearths']);
});

test('the way it goes ends where it begins, on the land, and nobody is anywhere all at once but for a picture at a time', () => {
  for (const o of ALL) for (const how of [1, 3, 5]) {
    const { at, way, found, still, right } = sceneOf(o, like({ 'bold-shy': how }));
    const long = way.reduce((sum, leg) => sum + leg.ms, 0);
    assert.ok(long >= 3_000 && long <= 20_000, `${label(o)} takes ${long} ms`);
    assert.ok(still >= 0 && still < long, label(o));
    assert.deepStrictEqual([at, right], [way[0].at, way[0].right]);
    for (const leg of [...way, ...found.way]) {
      assert.ok(Number.isInteger(leg.ms) && leg.ms >= 0 && Number.isInteger(leg.up) && Number.isInteger(leg.high) && leg.high >= 0, `${label(o)} ${JSON.stringify(leg)}`);
      assert.ok(leg.at.every(Number.isInteger), `${label(o)} ${JSON.stringify(leg.at)}`);
      if (!DO.DOINGS[o.what].house) assert.ok(leg.at[0] > 20 && leg.at[0] < LAND.wide - 20 && leg.at[1] > 0 && leg.at[1] < LAND.tall, `${label(o)} ${JSON.stringify(leg.at)}`);
    }
    // From each leg to the next it goes no faster than a cart does, and from the last one it goes to where the first one begins.
    const goes = (legs, to) => legs.forEach((leg, i) => {
      const next = legs[i + 1] || to;
      const far = Math.hypot(next.at[0] - leg.at[0], next.at[1] - leg.at[1], next.high - leg.high);
      if (leg.ms) assert.ok(far / leg.ms < 0.2, `${label(o)} leg ${i}: ${far} in ${leg.ms}`); else assert.ok(far <= 12, `${label(o)} leg ${i} is a leap of ${far}`);
    });
    goes(way, way[0]);
    // Once it has been found it goes on from where it was at `rest`.
    const back = SC.isAt(way, found.rest);
    goes(found.way, back);
    assert.ok(Math.hypot(found.way[0].at[0] - back.at[0], found.way[0].at[1] - back.at[1]) <= 60, `${label(o)}: it is found beside what it is at`);
  }
});

test('every picture of it has been drawn, and every clip it moves in is one of its own', () => {
  const sheets = {};
  for (const stage of ['hatchling', 'fledgling', 'grown', 'elder']) sheets[stage] = buddySheet(like(), { stage, pose: 'idle', mood: 'content', outfit: null, acts: Object.keys(ACTS) }).clips;
  for (const o of ALL) for (const how of [1, 3, 5]) {
    const is = sceneOf(o, like({ 'bold-shy': how }));
    for (const { clip } of [...is.way, ...is.found.way]) for (const stage of Object.keys(sheets)) assert.ok(sheets[stage][clip] || clip === 'now' || clip === 'walk', `${label(o)}: ${clip}`);
    assert.ok(SC.clipsOf(is).every((clip) => Object.hasOwn(ACTS, clip)), label(o));
    const long = is.way.reduce((sum, leg) => sum + leg.ms, 0);
    assert.strictEqual(new Set(is.things.map((q) => q.id)).size, is.things.length, `${label(o)}: two things have the same name`);
    for (const { id, name, at, clip } of is.things) {
      assert.match(id, /^own-[a-z0-9-]+$/);
      assert.ok(at.every(Number.isInteger), `${label(o)} ${id}`);
      const all = name === null ? null : manyOf(name);
      for (const [n, ms, dx = 0, dy = 0] of clip) {
        if (all) assert.ok(n === -1 || (n >= 0 && n < all), `${label(o)} ${id}: picture ${n} of ${all}`);
        assert.ok(ms >= 30 && Math.abs(dx) <= LARGEST && Math.abs(dy) <= LARGEST, `${label(o)} ${id}: ${[n, ms, dx, dy]}`);
      }
      // What moves keeps time with it, turn after turn.
      if (clip.length > 1) assert.strictEqual(clip.reduce((sum, [, ms]) => sum + ms, 0), long, `${label(o)} ${id}`);
    }
  }
});

test('found at it a bold one shows what it can do, a shy one hides, and the others feel caught; and the quiet ones say less about that', () => {
  const how = (bold) => SC.takesIt(like({ 'bold-shy': bold }));
  assert.deepStrictEqual([1, 2, 3, 4, 5].map(how), ['shows', 'shows', 'caught', 'hides', 'hides']);
  const said = (more) => Array.from({ length: 200 }, (_, seq) => sceneOf({ what: 'swings', seq }, like(more)).found.says).filter(Boolean);
  const [chatty, quiet] = [said({ 'chatty-quiet': 1 }), said({ 'chatty-quiet': 5 })];
  assert.ok(chatty.length > 150 && quiet.length < 60, `${chatty.length} ${quiet.length}`);
  assert.ok(new Set(chatty).size >= 3, 'not the same words each time');
  for (const line of [...chatty, ...said({ 'bold-shy': 1 }), ...said({ 'bold-shy': 5 })]) assert.doesNotMatch(line, /server|session|window|app|person|screen/i);
  // The same one takes the same time the same way, whoever asks.
  assert.deepStrictEqual(sceneOf({ what: 'clouds', seq: 7 }), sceneOf({ what: 'clouds', seq: 7 }));
  // In the leaves, and under its blankets, a shy one is gone; everywhere else it puts its paws before its eyes.
  const hides = (what) => sceneOf({ what }, like({ 'bold-shy': 5 })).found.way.map((leg) => leg.clip);
  for (const what of ['leaves', 'tent']) assert.ok(hides(what).includes('gone') && !hides(what).includes('shut'), what);
  for (const what of ['swings', 'clouds', 'tea']) assert.ok(hides(what).includes('shut') && !hides(what).includes('gone'), what);
});

test('while it is found its things are as they were at one moment of it, and that takes a few seconds', () => {
  for (const o of ALL) for (const how of [1, 3, 5]) {
    const { way, found, things } = sceneOf(o, like({ 'bold-shy': how }));
    const long = way.reduce((sum, leg) => sum + leg.ms, 0);
    assert.ok(Number.isInteger(found.rest) && found.rest >= 0 && found.rest < long, `${label(o)}: ${found.rest}`);
    const total = found.way.reduce((sum, leg) => sum + leg.ms, 0);
    assert.ok(total >= 3_500 && total <= 9_500, `${label(o)}: ${total}`);
    assert.ok(things.length > 0);
  }
});

test('while the buddy is somewhere else there is nothing of what only it can do, and what is there then is there at the beginning', () => {
  const stays = (o) => sceneOf(o).things.filter((q) => !q.only && q.clip[0][0] !== SC.NOTHING).map((q) => q.id);
  assert.deepStrictEqual(stays({ what: 'swings' }), ['own-bough', 'own-ropes', 'own-swing']);
  assert.deepStrictEqual(stays({ what: 'leaves' }), ['own-heap']);
  assert.deepStrictEqual(stays({ what: 'shadow' }), ['own-screen', 'own-lamp'], 'and not its shadow');
  assert.deepStrictEqual(stays({ what: 'rainmusic' }), ['own-parasol', 'own-pots']);
  assert.deepStrictEqual(stays({ what: 'tea' }), ['own-table']);
  assert.deepStrictEqual(stays({ what: 'balloon', step: 3 }), ['own-tether', 'own-balloon', 'own-basket']);
  assert.deepStrictEqual(stays({ what: 'box', unearths: true }), ['own-mark']);
  for (const o of ALL) assert.ok(sceneOf(o).things.every((q) => !(q.only && q.plain)), label(o));
});

/** The columns and rows a thing has: those of its pictures in which there is something. */
const takes = ({ name, clip, at: [x, y] }) => {
  const { foot, frames, clips } = propSheet({ name, clip }, {});
  const all = clips.now.flatMap(([n, , dx = 0, dy = 0]) => frames[n].flatMap((row, j) => { const [a, b] = [row.search(/[^.]/), row.length - 1 - [...row].reverse().join('').search(/[^.]/)]; return a < 0 ? [] : [[x - foot[0] + a + dx, x - foot[0] + b + dx, y - foot[1] + j + dy]]; }));
  return { from: Math.min(...all.map((q) => q[0])), to: Math.max(...all.map((q) => q[1])), top: Math.min(...all.map((q) => q[2])), foot: Math.max(...all.map((q) => q[2])) };
};
const meet = (p, q) => p.from <= q.to && q.from <= p.to && p.top <= q.foot && q.top <= p.foot;

test('it swings on a bough that is there for that however many sit in the oak, and before nobody who sits there; and the tree has no other swing meanwhile', () => {
  for (const many of [0, 1, 2, 3, 4, 5, 6]) {
    const { things } = sceneOf({ what: 'swings', elders: many });
    const [bough] = things.filter((q) => q.id === 'own-bough');
    assert.ok(bough, `${many}`);
    // A client paints it over the old ones. They are where the garden says.
    const sit = garden({ elders: Array.from({ length: many }, (_, i) => i + 1) }).places.filter((q) => q.of === 'elder').map((q) => ({ from: q.x, to: q.x + q.wide - 1, top: q.y, foot: q.y + q.tall - 1 }));
    assert.strictEqual(sit.length, many);
    for (const q of sit) assert.ok(!meet(takes(bough), q), `${many}: ${JSON.stringify([takes(bough), q])}`);
    // The ropes begin at it.
    const [on, ropes] = [takes(bough), takes({ ...things.find((q) => q.id === 'own-ropes'), clip: [[12, 1_000]] })];
    assert.ok(ropes.top >= on.top && ropes.top <= on.foot + 1 && ropes.from >= on.from && ropes.to <= on.to, `${many}: ${JSON.stringify([on, ropes])}`);
  }
  // The seat of the one that hangs in a tree with more than one in it, whatever is on the grass.
  const seat = (o, many) => { const g = garden({ season: 'summer', ...o, elders: Array.from({ length: many }, (_, i) => i + 1) }); return g.palette[g.rows[TURF][shiftOf(many) + 268]]; };
  assert.deepStrictEqual([1, 2, 5, 6, 7, 8].map((many) => seat({}, many) === '#a0704d'), [false, true, true, true, false, true]);
  assert.deepStrictEqual([1, 2, 5, 6, 7, 8].map((many) => seat({ swings: true }, many) === '#a0704d'), [false, false, false, false, false, false]);
});

test('what it has got out for its balloon lies where no water stands, and neither in the way of the rockets nor of its pots', () => {
  const still = (name, at, n = 0) => takes({ name, clip: [[n, 1_000]], at });
  const pots = SC.leftBy({ left: [{ what: 'rainmusic', spot: 0 }], standing: [] }, () => null).map((q) => still(q.name, q.at, q.n));
  const water = POOLS.map(([[x, y]]) => ({ from: x - 19, to: x + 18, top: y - 4, foot: y + 4 }));
  // From the first of the three to where it stands and looks up.
  const rockets = { from: LIGHTS.at[0] - 16, to: LIGHTS.stand[0] + 16, top: LIGHTS.at[1] - 24, foot: LIGHTS.at[1] };
  const stands = [1, 2, 3, 4].flatMap((step) => SC.leftBy({ left: [], standing: [{ what: 'balloon', step, by: 1 }] }, () => null).map((q) => [`${q.name} after step ${step}`, still(q.name, q.at, q.n)]));
  const scenes = [0, 1, 2, 3].flatMap((step) => sceneOf({ what: 'balloon', step }).things.map((q) => [`${q.id} at step ${step}`, takes(q)]));
  for (const [name, is] of [...stands, ...scenes]) for (const [what, all] of Object.entries({ water, rockets: [rockets], pots })) assert.ok(!all.some((q) => meet(is, q)), `${name}: ${what} ${JSON.stringify(is)}`);
  // It has all of it where it says it is, and nothing else that stays there for days does.
  const [[from, to]] = DO.DOINGS.balloon.takes;
  for (const [name, is] of [...stands, ...scenes]) assert.ok(is.from >= from && is.to <= to, `${name} ${JSON.stringify(is)}`);
  for (const what of DO.WHAT.filter((w) => w !== 'balloon' && DO.DOINGS[w].takes)) for (const [a, b] of DO.DOINGS[what].takes) assert.ok(b <= from || a >= to, what);
});

test('in the small meadow there is what stands there as it begins, and nothing that is only still to come', () => {
  const still = (o) => SC.stillOf(sceneOf(o)).still.map(({ name, n }) => [name, n]);
  assert.deepStrictEqual(still({ what: 'box', unearths: false }), []);
  assert.deepStrictEqual(still({ what: 'box', unearths: true }), [['own mark', 0]]);
  for (const o of ALL) assert.ok(still(o).every(([, n]) => n >= 0), `${label(o)} ${JSON.stringify(still(o))}`);
});

test('whoever knows no scenes sees what simply stands there, and nothing of what hangs in the air', () => {
  const plain = Object.fromEntries(ALL.map((o) => [label(o), sceneOf(o).things.filter((q) => q.plain).map((q) => q.id)]));
  assert.deepStrictEqual(plain[label({ what: 'swings', spot: 0, elders: 0 })], []);
  assert.deepStrictEqual(plain[label({ what: 'leaves', spot: 0 })], ['own-heap']);
  assert.deepStrictEqual(plain[label({ what: 'rainmusic', spot: 0 })], ['own-parasol', 'own-pots']);
  assert.deepStrictEqual(plain[label({ what: 'tea', spot: 0, night: true })], ['own-table', 'own-lamp']);
});

test('a drawing goes out as a sheet of what its clip has, with nothing where there is nothing; and by night its lamp has a glow', () => {
  const who = { genome: like(), look: { stage: 'grown', pose: 'idle', mood: 'content', outfit: null } };
  for (const o of ALL) for (const q of sceneOf(o).things) for (const light of [{}, { night: true }, { weather: 'rain' }]) {
    const s = propSheet(q, { ...light, inside: !!DO.DOINGS[o.what].house }, who);
    assert.ok(s.size > 0 && s.size <= LARGEST, `${label(o)} ${q.id}: ${s.size}`);
    assert.ok(s.foot.every((v) => v >= 0 && v <= s.size), `${label(o)} ${q.id}: ${s.foot}`);
    assert.ok(s.clips.now.every(([n]) => n >= 0 && n < s.frames.length));
    for (const rows of s.frames) { assert.strictEqual(rows.length, s.size); assert.ok(rows.every((row) => row.length === s.size)); }
    // One that has something to be seen has something in it.
    assert.ok(s.frames.some((rows) => rows.some((row) => /[^.]/.test(row))), `${label(o)} ${q.id} is empty`);
    if (q.clip.some(([n]) => n === SC.NOTHING)) assert.ok(s.frames.at(-1).every((row) => /^[.]+$/.test(row)), `${label(o)} ${q.id}`);
  }
  const lamp = sceneOf({ what: 'shadow' }).things.find((q) => q.id === 'own-lamp');
  const [day, night] = [propSheet(lamp, {}), propSheet(lamp, { night: true })];
  assert.ok(night.size > day.size && night.frames.length === 2 && day.frames.length === 1);
  // Its shadow is its own: another one has another.
  const shade = sceneOf({ what: 'shadow' }).things.find((q) => q.id === 'own-shade');
  const of = (seed) => propSheet(shade, { night: true }, { ...who, genome: genomeFromSeed(seed) }).frames[0].join();
  assert.notStrictEqual(of('14'.repeat(32)), of('77'.repeat(32)));
});

test('what lies there afterwards has a drawing, a place and words; and what takes days stands there as far as it has come', () => {
  const names = (n) => ({ 1: 'Pip' })[n] || null;
  const stays = DO.WHAT.filter((what) => DO.DOINGS[what].stays && what !== 'box');
  const left = DO.DOINGS;
  for (const what of stays) for (const spot of (left[what].takes || [0]).keys()) {
    const [it] = SC.leftBy({ left: [{ what, spot }], standing: [] }, names);
    assert.match(it.id, /^own-left-[a-z0-9-]+$/);
    assert.ok(it.says.length > 10 && it.n < manyOf(it.name), what);
    assert.strictEqual(it.house, left[what].house || null);
    // It lies where that was, or right beside it.
    if (!it.house) { const [from, to] = left[what].takes[spot]; assert.ok(it.at[0] >= from - 20 && it.at[0] <= to + 20, `${what} ${it.at}`); }
  }
  const stands = (what, step) => SC.leftBy({ left: [], standing: [{ what, step, by: 1, unopened: true }] }, names);
  for (const what of ['cart', 'balloon']) {
    const words = [1, 2, 3, 4].map((step) => { const all = stands(what, step); assert.ok(all.length); for (const q of all) assert.ok(q.n < manyOf(q.name)); return all[0].says; });
    assert.strictEqual(new Set(words).size, 4, what);
  }
  assert.deepStrictEqual(stands('box', 1).map((q) => q.says), ['Pip has buried something here, for somebody who is still to come.']);
  const letter = SC.leftBy({ left: [{ what: 'box', spot: 0, did: ['clouds', 'swings', 'tent'], by: 1 }], standing: [] }, names)[0].says;
  assert.strictEqual(letter, 'A letter from Pip: "Dear you, whoever you are. I liked best to look at the clouds, to swing until I could see over the fence and to read under the blankets. Now it is your turn."');
  assert.deepStrictEqual(SC.leftBy({ left: [{ what: 'box', spot: 0, did: [], by: 9 }], standing: [] }, names)[0].says, 'A letter from long ago: "Dear you, whoever you are. I liked best to be here. Now it is your turn."');
});
