'use strict';
// What it builds at home, over the wire: that it is at it by itself, on a server where a session is at work all the time; what
// keeps it from that; what the apps are told of it, and what its thoughts hear; and that each step is done once, over a restart,
// a trip, a server that was off, and clocks that jump. The rules are in buddy-builds.test.js, the pictures in buddy-built.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const S = require('../lib/buddy/state');
const B = require('../lib/buddy/builds');
const G = require('../lib/buddy/garden');
const MIND = require('../lib/buddy/mind');
const { placeOf } = require('../lib/buddy/outside');
const { dayAfter } = require('../lib/buddy/outing');
const { USAGE, MIN, DAY, GROWN, SLOW_DISK_MS, scratch, file, fakeTalker, timed, plan } = require('./fixtures/buddy-rig');

/** Seven in the morning of a plain day in spring. */
const START = Date.UTC(2027, 2, 2, 7);
const [DAY_1] = ['2027-03-02'];
/** The minute [minute] of the day [n] days after that. */
const at = (n, minute) => Date.UTC(2027, 2, 2 + n) + minute * MIN;
const dayOf = (n) => dayAfter(DAY_1, n);
const SEED = '14'.repeat(32);
/** Its two spells on that day, in minutes. */
const spells = (n) => B.spellsOf(SEED, dayOf(n));
/** The minute in the middle of the first of them, and of the second. */
const [inFirst, inSecond] = [0, 1].map((i) => (n) => (spells(n)[i][0] + spells(n)[i][1]) >> 1);
const thoughts = (o) => ({ ok: true, usage: USAGE, thoughts: { diary: 'A day.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null, ...o } });

/** What has been built when it was at it on each of so many days, from the one [from] on. */
function builtIn(days, from = dayAfter(DAY_1, -days)) {
  let is = B.newBuilds();
  for (let n = 0; n < days; n++) {
    const today = dayAfter(from, n);
    is = B.growsOn(is, today);
    const what = B.dueOn(is, { today, season: 'spring' });
    if (what) is = B.doneOn(is, what, { today, season: 'spring', seed: SEED, by: 1 });
  }
  return is;
}
/** One that is grown and has lived for [age] days, as its file says, whose person was there just now. */
function livedFor(start, { tokens = GROWN, age = 40, ...more } = {}) {
  const born = start - age * DAY;
  const { state } = S.hatch(S.freshState({ now: born, seed: SEED }), { client: 'desktop', now: born, tz: 'UTC', serverZone: 'UTC' });
  const own = tokens ? S.lived(state, { inputTokens: tokens, outputTokens: 0 }, born).state : state;
  return { ...own, party: null, rest: { ...own.rest, seenAt: start }, mind: { ...own.mind, madeAt: start - DAY }, ...more };
}

/** The hub at [start] with that one in it: a session is [at] work, all the time and whatever hour it is, unless a test says otherwise. */
async function atHome({ start = START, state = {}, dataDir = null, work = { state: 'running' }, thinks = {}, old = 0, ...rig } = {}) {
  const dir = dataDir || scratch();
  if (!dataDir) {
    fs.mkdirSync(path.join(dir, 'buddy'));
    fs.writeFileSync(file(dir, 'state.json'), JSON.stringify(livedFor(start, state)));
  }
  const talker = fakeTalker();
  const { say } = talker;
  talker.say = async function (input) { this.next.length = 0; if (input.task === 'day') this.next.push(thoughts(thinks)); return say.call(this, input); };
  const w = await timed({ start, talker, dataDir: dir, readPlan: () => plan(30, 40), ...rig });
  w.work = work;
  const body = async (p) => (await w.call('GET', p)).body;
  const looks = () => { if (w.work) w.look({ name: 'a', ...w.work }); };
  Object.assign(w, {
    garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy?client=desktop'), st: () => w.hub.state(), sheet: (q) => w.call('GET', `/v1/buddy/sheet?of=${q}`),
    /** On to that minute of that day, with a look at the sessions each ten minutes, or as many as [every], and each time [see] sees what there is. */
    goTo: async (n, minute, see = null, every = 10) => {
      while (w.now() < at(n, minute)) {
        w.go(Math.min(every, (at(n, minute) - w.now()) / MIN));
        looks();
        await w.tick();
        if (see) await see();
      }
    },
    /** Its person looks in, and all of that is as it is now. */
    here: async () => { looks(); await w.buddy(); await w.tick(); },
  });
  // So many old ones live there with it.
  if (old) {
    const s = w.st();
    const [m] = s.family;
    s.family = [...Array.from({ length: old }, (_, i) => ({ ...structuredClone(m), generation: i + 1, retiredAt: start - (60 - i) * DAY })), { ...m, generation: old + 1 }];
  }
  // It has been up for a while.
  await w.here();
  for (let i = 0; i < 7; i++) { w.go(10); looks(); await w.tick(); }
  return w;
}
const inShort = ({ patch, lookout }) => [patch && patch.step, patch && patch.crop && patch.crop.grown, lookout && lookout.step];
const POSES = ['reading', 'hammering', 'stirring', 'spyglass', 'sparks'];

test('with a session at work all day it builds in its two spells all the same, and the work has what its pastime leaves of the rest', async () => {
  const w = await atHome({ state: { family: livedFor(START).family.map((m) => ({ ...m, ways: { ...m.ways, pastime: 'painting' } })) } });
  try {
    const seen = [];
    for (let n = 0; n < 4; n++) {
      if (n) await w.goTo(n, 7 * 60);
      await w.goTo(n, 20 * 60, async () => {
        const { busy, buddy: { mood } } = await w.buddy();
        const minute = (w.now() - at(n, 0)) / MIN;
        seen.push({ n, minute, does: busy && busy.does, pose: mood.pose, mood: mood.mood, spell: spells(n).findIndex(([a, b]) => minute >= a && minute < b) });
      }, 20);
    }
    // The first spell of each day is for what there is to be done; and it is done as that is over.
    const doing = (n, spell) => [...new Set(seen.filter((x) => x.n === n && x.spell === spell).map((x) => x.does))];
    assert.deepStrictEqual([0, 1, 2, 3].map((n) => doing(n, 0)), [['digs'], ['builds'], ['sows'], ['builds']]);
    assert.deepStrictEqual([0, 1, 2, 3].map((n) => doing(n, 1)), [[null], [null], ['waters'], ['waters']], 'with nothing in it yet there is nothing to water');
    for (const { does, spell } of seen) assert.ok(spell >= 0 || does === null, `${does} outside of its spells`);
    // It stands there with what it has in its paws, or hammers.
    for (const { does, pose } of seen.filter((x) => x.does)) assert.strictEqual(pose, does === 'builds' ? 'hammering' : 'idle', does);
    // All the rest of the day the work has, but for what it likes best, and what else is like it.
    const rest = seen.filter((x) => !x.does && x.minute > 9 * 60);
    const [painting, work] = [rest.filter((x) => x.pose === 'painting'), rest.filter((x) => x.mood === 'busy')].map((x) => x.length / rest.length);
    assert.ok(painting > 0.2 && painting < 0.7 && work > 0.15, `${painting} and ${work} of the time`);
    for (const { pose, mood } of rest) assert.ok((mood === 'busy' ? POSES : Object.values(MIND.POSES)).includes(pose), `${mood}: ${pose}`);
    assert.deepStrictEqual(inShort(w.st().builds), [2, 0, 1]);
    assert.deepStrictEqual(w.st().builds.did.map(({ day, what }) => [day, what]), [[dayOf(0), 'dig'], [dayOf(1), 'boards'], [dayOf(2), 'sow'], [dayOf(3), 'legs']]);
  } finally { await w.close(); }
});

test('it begins when it is no hatchling any more', async () => {
  const w = await atHome({ state: { tokens: 0 } });
  try {
    for (const n of [0, 1]) { await w.goTo(n, inFirst(n)); assert.deepStrictEqual([(await w.garden()).busy, (await w.garden()).builds.map(({ id }) => id)], [null, ['tree']]); }
    assert.deepStrictEqual(w.st().builds, B.newBuilds());
  } finally { await w.close(); }
});

test('it is at it as long as nothing keeps it from that', async () => {
  const day = dayOf(0);
  const builds = builtIn(12);
  const party = { from: 'fledgling', to: 'grown', at: START - DAY, seen: 0 };
  const outing = { seq: 1, to: 'sea', phase: 'packed', at: 0, ready: null, day: null, from: 0, why: 'x', finds: [], foundOn: null, made: null, story: null };
  const story = { seq: 1, to: 'sea', day: dayAfter(DAY_1, -1), generation: 1, text: 'I was by the sea.' };
  const outings = S.freshState({ now: START }).outings;
  for (const [what, does, o] of [
    ['nothing', 'waters', {}],
    ['a prompt that waits', null, { work: { state: 'attention', stateSince: Math.floor(START / 1000) - 3600 } }],
    ['an egg', null, { state: { tokens: 1e9 } }],
    ['its party', null, { state: { party } }],
    ['one it has had', 'waters', { state: { party: { ...party, seen: START - 1 } } }],
    ['a cake', null, { state: { age: 365 } }],
    ['a story it has to tell', null, { state: { outings: { ...outings, story } } }],
    ['its bundle', null, { state: { outing, outings: { ...outings, seq: 1 } } }],
    ['a storm', null, { readHost: async () => ({ load: 'strained', space: 'plenty' }) }],
    ['fog', null, { readHost: async () => ({ load: 'normal', space: 'short' }) }],
    ['much to do on the server', 'waters', { readHost: async () => ({ load: 'busy', space: 'plenty' }) }],
    ['tests that fail', null, { readWork: async () => ({ tools: { read: 0, edit: 0, command: 0, web: 0, agent: 0 }, tests: { red: 1, green: 0, mended: 0, failing: 1, passing: 0, streak: 1 } }) }],
    ['a plan that is nearly spent', null, { readPlan: () => plan(88, 40) }],
    ['one that is spent', null, { readPlan: () => plan(100, 40) }],
  ]) {
    const w = await atHome({ ...o, state: { builds, ...o.state } });
    try {
      await w.goTo(0, inSecond(0));
      const [garden, view] = [await w.garden(), await w.buddy()];
      assert.deepStrictEqual([garden.busy && garden.busy.does, view.busy], [does, does && { does, right: true, inside: null }], `${what}: ${view.buddy.mood.pose}`);
      // What it has built is there all the same.
      assert.deepStrictEqual(garden.builds.map(({ id }) => id), ['patch', 'lookout', 'tree'], what);
      assert.strictEqual(w.st().builds.patch.crop.day <= day, true);
    } finally { await w.close(); }
  }
});

test('its person comes back: it is glad of that for a moment, and goes on', async () => {
  const w = await atHome({ state: { builds: builtIn(12) } });
  try {
    await w.goTo(0, inFirst(0));
    const { garden } = w;
    const how = async () => { const { buddy, busy } = await w.buddy(); return [buddy.mood.pose, busy && busy.does]; };
    // They have not looked in since the morning.
    const before = await garden();
    assert.strictEqual(before.busy.does, 'waters');
    assert.deepStrictEqual(await how(), ['glad', 'waters'], 'it stays where it is');
    // In its paws it has nothing then: it jumps for joy.
    assert.deepStrictEqual((await garden()).busy.things.filter((q) => q.front && !q.rides.length), []);
    w.go(4); await w.tick();
    assert.deepStrictEqual(await how(), ['idle', 'waters']);
  } finally { await w.close(); }
});

test('the apps are told where it is, what it has there, the way it goes and by which ladder it comes, with a sheet for each', async () => {
  const [begun, sown, ripe, all] = [builtIn(0), builtIn(4), builtIn(26), builtIn(12)];
  const EVENING = 23 * 60 + 5;
  /** The first day on which it is up there at that time. */
  const starry = Array.from({ length: 5 }, (_, n) => n).find((n) => B.looksUp(SEED, dayOf(n), EVENING));
  for (const [does, builds, n, minute, old] of [
    ['digs', begun, 0, inFirst(0), 0], ['builds', builtIn(1), 0, inFirst(0), 0], ['sows', builtIn(2), 0, inFirst(0), 8], ['builds', sown, 0, inFirst(0), 0],
    ['waters', all, 0, inSecond(0), 8], ['picks', ripe, 0, inFirst(0), 0], ['stars', all, starry, EVENING, 8],
  ]) {
    const w = await atHome({ state: { builds }, old });
    try {
      // Its person is up as late as that.
      await w.goTo(n, Math.min(minute, 20 * 60));
      await w.goTo(n, minute, async () => { await w.buddy(); });
      // It has been glad to see them.
      await w.here(); w.go(5); await w.here();
      const { busy, builds: cards } = await w.garden();
      const { stand, floor, places } = (await w.sheet('garden')).body;
      const what = `${does}, ${old} old ones`;
      assert.deepStrictEqual(Object.keys(busy), ['does', 'at', 'right', 'by', 'things', 'way'], what);
      assert.strictEqual(busy.does, does, what);
      const key = Object.keys(B.DOES).find((id) => B.DOES[id] === does && (does !== 'builds' || (builds.patch.step < 2 ? id === 'boards' : id === 'lookout')));
      const kinds = does === 'picks' ? builds.patch.crop.kinds : null;
      const own = placeOf('home', key, { kinds });
      const off = G.shiftOf(old);
      const moved = ([x, y]) => [x + off, y];
      assert.deepStrictEqual([busy.at, busy.right, busy.by], [moved(own.stand), true, own.by && moved(own.by)], what);
      assert.deepStrictEqual(busy.things.map(({ id, at: place, front, held, rides }) => ({ id, at: place, front, held, rides })), own.things.map((q) => ({ ...q, at: q.rides.length ? q.at : moved(q.at) })), what);
      assert.deepStrictEqual(busy.way, own.way.map((p) => ({ ...p, at: moved(p.at) })), what);
      // It is on the grass, or its ladder is.
      const [x, y] = busy.by || busy.at;
      assert.ok(y >= floor[0] && y <= floor[1] && x > stand[0], what);
      assert.strictEqual(busy.by !== null, does === 'stars');
      if (busy.by) assert.ok(busy.at[0] === busy.by[0] && busy.at[1] < busy.by[1] - 40, `${busy.at} over ${busy.by}`);
      for (const { id, sheet } of busy.things) {
        const { status, body } = await w.sheet(`outside&id=${id}`);
        assert.deepStrictEqual([status, body.key], [200, sheet], `${what}: ${id}`);
        assert.ok(body.size <= 192 && Array.isArray(body.clips.now), id);
      }
      for (const none of ['rod', 'fire', 'patch', 'nothing', '']) assert.strictEqual((await w.sheet(`outside&id=${none}`)).status, 404, none);
      assert.ok(cards.every(({ says }) => says.length > 10), what);
      // And its picture has those, for whoever touches them.
      assert.deepStrictEqual(places.filter((q) => q.of === 'build').map((q) => q.build), cards.map(({ id }) => id), what);
    } finally { await w.close(); }
  }
});

test('where somebody looks at the small meadow it is there, too: by its bed, or up on its lookout', async () => {
  const builds = builtIn(12);
  const w = await atHome({ state: { builds } });
  try {
    const small = async () => (await w.sheet('meadow')).body;
    await w.goTo(0, spells(0)[0][0] - 10);
    const free = await small();
    await w.goTo(0, inFirst(0));
    const there = await small();
    assert.strictEqual((await w.garden()).busy.does, 'waters');
    assert.notStrictEqual(there.key, free.key);
    assert.notDeepStrictEqual(there.rows, free.rows);
    // An app that has either of them knows by the key that there is another one now.
    const { sheets } = await w.buddy();
    assert.ok(Object.values(sheets).includes(there.key), JSON.stringify(sheets));
    await w.goTo(0, spells(0)[0][1] + 20);
    assert.strictEqual((await small()).key, free.key, 'and then it is back');
  } finally { await w.close(); }
});

test('a step is done once: over a restart in the middle of it, and whatever its clock says after that', async () => {
  const [[from, to]] = spells(0);
  let w = await atHome();
  const { dataDir } = w;
  await w.goTo(0, from + 30);
  assert.deepStrictEqual([(await w.garden()).busy.does, w.st().builds.patch], ['digs', null]);
  await w.close();
  // It has begun with it, and the next run knows that.
  const again = (more) => atHome({ dataDir, start: w.now(), host: 5_000_000, ...more });
  w = await again();
  try {
    assert.strictEqual(w.st().builds.begun, dayOf(0));
    await w.goTo(0, to + 90);
    assert.deepStrictEqual([inShort(w.st().builds), w.st().builds.day], [[1, null, null], dayOf(0)]);
  } finally { await w.close(); }
  w = await again();
  try {
    await w.goTo(0, 21 * 60);
    assert.deepStrictEqual(inShort(w.st().builds), [1, null, null], 'that was all for that day');
    // Somebody sets its clock on by a day, and back by three: neither is a day on which it has done something.
    w.set(24 * 60); for (let i = 0; i < 3; i++) await w.tick();
    assert.deepStrictEqual(inShort(w.st().builds), [1, null, null], 'it has done something a few hours ago');
    w.set(-3 * 24 * 60); await w.tick();
    assert.deepStrictEqual(inShort(w.st().builds), [1, null, null]);
  } finally { await w.close(); }
});

test('while the disk takes nothing it goes on in what it knows, and the next run does again what was not kept', async () => {
  const [[from, to]] = spells(0);
  const w = await atHome();
  const full = `${file(w.dataDir, 'state.json')}.tmp`;
  try {
    await w.hub.flush(SLOW_DISK_MS);
    fs.mkdirSync(full);
    await w.goTo(0, to + 20);
    assert.deepStrictEqual(inShort(w.st().builds), [1, null, null]);
    assert.deepStrictEqual(JSON.parse(fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8')).builds, B.newBuilds());
    // The machine goes down like that, and comes up with room on its disk.
    const dir = scratch();
    fs.mkdirSync(path.join(dir, 'buddy'));
    fs.copyFileSync(file(w.dataDir, 'state.json'), file(dir, 'state.json'));
    const next = await atHome({ dataDir: dir, start: at(0, to + 30) });
    try {
      await next.goTo(0, 20 * 60);
      assert.deepStrictEqual([inShort(next.st().builds), next.st().builds.did.length], [[1, null, null], 1], 'once, and not twice');
    } finally { await next.close(); }
  } finally { fs.rmSync(full, { recursive: true, force: true }); await w.close(); }
  assert.ok(from < to);
});

test('what the server slept through is done in the evening', async () => {
  const w = await atHome({ start: at(0, 18 * 60 + 40) });
  try {
    assert.deepStrictEqual([inShort(w.st().builds), w.st().builds.begun], [[1, null, null], null], 'once it has been up for a while');
    assert.strictEqual((await w.garden()).busy, null);
  } finally { await w.close(); }
  // And what is not done by the time it goes to bed is left for the next day.
  const late = await atHome({ start: at(0, 22 * 60) });
  try {
    // An hour after its person has gone, and all of the night.
    await late.goTo(1, 4 * 60);
    assert.deepStrictEqual([late.st().builds, (await late.garden()).busy], [B.newBuilds(), null]);
    await late.goTo(1, 20 * 60, async () => { if (late.now() > at(1, 7 * 60)) await late.buddy(); });
    assert.deepStrictEqual([inShort(late.st().builds), late.st().builds.day], [[1, null, null], dayOf(1)]);
  } finally { await late.close(); }
});

test('its glass stands open for as long as it waters, whatever calls it away from that for a moment', async () => {
  // In the middle of January, with something under glass that was sown a week before.
  const start = Date.UTC(2027, 0, 12, 7);
  const kinds = ['leeks', 'kale', 'turnips'];
  const patch = { by: 1, on: '2026-12-20', step: 2, crop: { day: '2027-01-05', kinds, season: 'winter', grown: 0 }, basket: null };
  const w = await atHome({ start, state: { builds: { patch, lookout: { by: 1, on: '2026-12-21', step: 5 }, day: '2027-01-05', begun: null, did: [] } } });
  try {
    const [[from, to]] = B.spellsOf(SEED, '2027-01-12');
    const key = async () => (await w.garden()).sheets.garden;
    const till = async (minute) => { while (w.now() < Date.UTC(2027, 0, 12) + minute * MIN) { w.go(Math.min(10, (Date.UTC(2027, 0, 12) + minute * MIN - w.now()) / MIN)); w.look({ name: 'a', ...w.work }); await w.tick(); } };
    await till(from - 5);
    const shut = await key();
    await till(from + 20);
    const open = await key();
    assert.deepStrictEqual([(await w.garden()).busy.does, open === shut], ['waters', false]);
    w.work = { state: 'attention', stateSince: Math.floor(w.now() / 1000) - 60 };
    await till(from + 30);
    assert.deepStrictEqual([(await w.garden()).busy, await key()], [null, open], 'it stands there with its question, and the garden is as it was');
    w.work = { state: 'running' };
    await till(from + 40);
    assert.deepStrictEqual([(await w.garden()).busy.does, await key()], ['waters', open]);
    await till(to + 5);
    assert.strictEqual(await key(), shut);
  } finally { await w.close(); }
});

test('its basket stands there from when it begins with that until it sows again, and does not go in between', async () => {
  const w = await atHome({ state: { builds: builtIn(26) } });
  try {
    const seen = async () => (await w.garden()).sheets.garden;
    await w.goTo(0, spells(0)[0][0] - 1);
    const before = await seen();
    await w.goTo(0, inFirst(0));
    const picks = await seen();
    assert.strictEqual((await w.garden()).busy.does, 'picks');
    assert.notStrictEqual(picks, before);
    // Its spell is over, and nobody has looked after it yet.
    await w.goTo(0, spells(0)[0][1] - 1);
    w.go(1.2);
    assert.deepStrictEqual([(await w.garden()).busy, w.st().builds.patch.basket], [null, null]);
    assert.strictEqual(await seen(), picks);
    await w.tick();
    const after = await seen();
    assert.ok(w.st().builds.patch.basket && after !== before && after !== picks);
  } finally { await w.close(); }
});

test('what grows does so while it is away, and it goes on with that when it is home', async () => {
  const sown = builtIn(3);
  const outing = { seq: 1, to: 'sea', phase: 'there', at: START - DAY, ready: null, day: dayAfter(DAY_1, -1), from: 600, why: 'x', finds: [], foundOn: null, made: null, story: null };
  const w = await atHome({ state: { builds: sown, outing, outings: { ...S.freshState({ now: START }).outings, seq: 1 } } });
  try {
    await w.goTo(0, inFirst(0));
    const { busy, outing: there } = await w.garden();
    assert.deepStrictEqual([busy, there.phase], [null, 'there']);
    // On a trip it does what it does there, whoever works at home.
    const poses = new Set();
    await w.goTo(1, 20 * 60, async () => { const { outing: o, buddy: { mood } } = await w.buddy(); if (o.does && !['sleep', 'inside'].includes(o.does) && !['glad', 'asleep', 'stretching'].includes(mood.pose)) poses.add(mood.pose); }, 30);
    assert.deepStrictEqual([...poses], ['idle']);
    assert.deepStrictEqual(inShort(w.st().builds), [2, 0, null], 'nothing is built meanwhile');
    // Whenever it is that it comes home, it goes on from there, a step a day. What it has sown has not waited for that.
    const steps = [];
    let home = 0;
    for (let n = 2; n < 14; n++) {
      // Its person looks in now and then by day.
      await w.goTo(n, 8 * 60);
      await w.goTo(n, 20 * 60, async () => { if ((w.now() - at(n, 0)) % (3 * 60 * MIN) === 0) await w.buddy(); });
      if (!home && !w.st().outing) home = n;
      const { patch: { crop }, lookout } = w.st().builds;
      assert.strictEqual(crop.grown, n >= 13 ? 2 : n >= 6 ? 1 : 0, `${n}`);
      steps.push(lookout ? lookout.step : 0);
    }
    assert.ok(home > 2 && home < 9, `${home}`);
    // On the day it comes home it may still have come to that, or not.
    const [first] = steps.slice(home - 2);
    assert.deepStrictEqual(steps, steps.map((_, i) => (i < home - 2 ? 0 : Math.min(5, first + i - (home - 2)))), `home on day ${home}`);
  } finally { await w.close(); }
});

test('over weeks its bed goes on as its calendar says, and it takes nothing from anybody\'s plan', async () => {
  const w = await atHome({ state: { outings: { ...S.freshState({ now: START }).outings } } });
  try {
    const sizes = [];
    for (let n = 0; n < 34; n++) {
      await w.goTo(n, 19 * 60, null);
      await w.here();
      sizes.push(inShort(w.st().builds).join());
    }
    const { did, patch, lookout } = w.st().builds;
    assert.deepStrictEqual(sizes.slice(0, 8), ['1,,', '2,,', '2,0,', '2,0,1', '2,0,2', '2,0,3', '2,0,4', '2,0,5']);
    assert.strictEqual(sizes[25], '2,3,5');
    assert.deepStrictEqual(did.filter(({ what }) => ['pick', 'sow'].includes(what)).map(({ day, what }) => [day, what]), [[dayOf(2), 'sow'], [dayOf(26), 'pick'], [dayOf(30), 'sow']]);
    assert.deepStrictEqual([patch.by, patch.on, lookout.step], [1, DAY_1, 5]);
    // Its thoughts in the evening are all the calls there were.
    assert.deepStrictEqual(w.talker.calls.map((c) => c.task).filter((task) => task !== 'day' && !['greet', 'line', 'moment'].includes(task) && /patch|build|sow|lookout/.test(task)), []);
    // Each of them has heard once what it did on that day, and nothing of the days on which it only watered.
    const heard = w.talker.calls.filter((c) => c.task === 'day').map((c) => MIND.promptLines(c.day).day.filter((l) => /sowed|brought in|my lookout|My lookout|vegetable/.test(l)));
    assert.deepStrictEqual(heard.slice(0, 3).flat().map((l) => l.replace(/sowed .*/, 'sowed')), ['I dug over a bed for my vegetables.', 'I put boards round my vegetable bed.', 'I sowed'].slice(0, heard.slice(0, 3).flat().length));
    assert.ok(heard.every((lines) => lines.length <= 1) && heard.filter((lines) => !lines.length).length > 5, JSON.stringify(heard));
  } finally { await w.close(); }
});

test('a clock that is wrong for a while takes nothing back, and one that was ahead for long does not hold it up for good', async () => {
  const w = await atHome({ state: { builds: builtIn(12) } });
  try {
    await w.goTo(0, inFirst(0));
    const { patch } = w.st().builds;
    // A hundred days ahead for an hour: one crop is ripe, and no more than one step is done.
    w.set(100 * 24 * 60);
    for (let i = 0; i < 6; i++) { w.go(10); await w.tick(); }
    const ahead = w.st().builds;
    assert.deepStrictEqual([ahead.patch.on, ahead.lookout.step], [patch.on, 5]);
    assert.ok(ahead.patch.crop ? ahead.patch.crop.grown === B.RIPE : ahead.patch.basket.kinds.join() === patch.crop.kinds.join());
    w.set(-100 * 24 * 60);
    for (let i = 0; i < 6; i++) { w.go(10); await w.tick(); }
    // Whatever it has done then is written down for a day that is still to come. After a day of the right clock it goes on.
    await w.goTo(3, 20 * 60);
    const { builds } = w.st();
    for (const day of [builds.day, builds.begun, builds.patch.crop && builds.patch.crop.day]) assert.ok(day === null || day <= dayOf(4), `${day}`);
    assert.deepStrictEqual([builds.lookout.step, builds.patch.step], [5, 2]);
  } finally { await w.close(); }
});
