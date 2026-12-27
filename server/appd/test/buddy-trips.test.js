'use strict';
// Its trips over the wire: that it packs and goes, what the apps are told while it is out, and that it comes home with something
// it found, something it made and a story; watched or not, on two devices, over a restart, and on a disk that takes nothing.
// The rules themselves are in buddy-outing.test.js, the places and pictures in buddy-outside.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const S = require('../lib/buddy/state');
const OUT = require('../lib/buddy/outing');
const G = require('../lib/buddy/garden');
const { placeOf } = require('../lib/buddy/outside');
const { USAGE, MIN, DAY, SLOW_DISK_MS, GROWN, scratch, file, fakeTalker, timed, until, plan } = require('./fixtures/buddy-rig');

/** Noon of a plain day in summer without a special one near it. */
const START = Date.UTC(2027, 7, 2, 12);
/** The hour [h] of the day [n] days after that. */
const on = (n, h) => START + ((n * 24) + h - 12) * 60 * MIN;
const dayOf = (n) => new Date(on(n, 0)).toISOString().slice(0, 10);
/** By the sea this one looks for things from one to three on the first day of its first trip and on the fourth, from three to five on the second, and from five to seven on the third. */
const SEED = '14'.repeat(32);
/** One that is grown and has lived for [age] days, as its file says: its person was there just now. [more] of its state is as it says. */
function livedFor(age, more = {}) {
  const born = START - age * DAY;
  const { state } = S.hatch(S.freshState({ now: born, seed: SEED }), { client: 'desktop', now: born, tz: 'UTC', serverZone: 'UTC' });
  const grown = S.lived(state, { inputTokens: GROWN, outputTokens: 0 }, born).state;
  return { ...grown, party: null, rest: { ...grown.rest, seenAt: START }, ...more };
}

const thoughts = (o) => ({ ok: true, usage: USAGE, thoughts: { diary: 'A day.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null, ...o } });
const PAINTING = { ok: true, usage: USAGE, work: { kind: 'painting', title: 'What I saw', palette: ['#112233'], rows: ['00', '00'], building: 'art-museum', size: 'snack' } };
const GOES = { go: { to: 'sea', why: 'I want to hear the waves.' } };
/** It has made something by itself at home more than two days ago: until the fifth day it does not do so again. */
const MADE_LATELY = { mind: { ...livedFor(0).mind, madeAt: on(-2, 10) } };

/** The hub with that one in it at [start]. What it thinks each evening, [thinks] says: { [n]: … }. */
async function rig({ thinks = {}, state = {}, dataDir = null, start = START, ...more } = {}) {
  const dir = dataDir || scratch();
  if (!dataDir) {
    fs.mkdirSync(path.join(dir, 'buddy'));
    fs.writeFileSync(file(dir, 'state.json'), JSON.stringify(livedFor(6, state)));
  }
  const talker = fakeTalker();
  const { say } = talker;
  const w = await timed({ start, talker, dataDir: dir, readPlan: () => plan(30, 40), ...more });
  /** What it makes there waits for this, while there is something. */
  w.slow = null;
  talker.say = async function (input) {
    talker.next.length = 0;
    if (input.task === 'day') {
      const it = thinks[Math.round((Date.parse(`${input.day.day}T12:00:00Z`) - START) / DAY)] || {};
      talker.next.push(typeof it === 'function' ? it(w, input.day) : thoughts(it));
    } else if (input.task.includes(':')) {
      if (w.slow) talker.hold = w.slow;
      talker.next.push(structuredClone(PAINTING));
    }
    try { return await say.call(this, input); } finally { talker.hold = null; }
  };
  const body = async (p) => (await w.call('GET', p)).body;
  const look = () => w.call('GET', '/v1/buddy?client=desktop');
  /** On to an hour of a day, with its person looking in from nine to ten in the evening while they are [there]. */
  const goTo = async (n, h, { there = true, every = 30, late = 22 } = {}) => {
    while (w.now() < on(n, h)) {
      w.go(Math.min(every - ((w.now() / MIN) % every), (on(n, h) - w.now()) / MIN));
      const hour = new Date(w.now()).getUTCHours();
      if (there && hour >= 9 && hour < late) await look();
      await w.tick();
    }
  };
  return Object.assign(w, {
    body, look, goTo, garden: () => body('/v1/garden'), buddy: () => body('/v1/buddy'), land: () => body('/v1/buddy/sheet?of=garden'),
    post: async (p, o) => w.call('POST', p, o), st: () => w.hub.state(), life: () => S.living(w.hub.state()),
    days: () => talker.calls.filter((c) => c.task === 'day').map((c) => c.day), makes: () => talker.calls.map((c) => c.task).filter((t) => t.includes(':')),
  });
}
/** The same by the sea: it has left on the morning of day 1. */
async function bySea({ thinks = {}, ...more } = {}) {
  const w = await rig({ thinks: { 0: GOES, ...thinks }, ...more });
  try {
    await w.goTo(1, 9.5);
    assert.strictEqual((await w.post('/v1/garden/outing/1/left')).body.outing.phase, 'there');
    return w;
  } catch (e) { await w.close(); throw e; }
}

test('it says in the evening where it goes, stands there with its bundle in the morning, and is seen leaving', async () => {
  const w = await rig({ thinks: { 0: GOES } });
  try {
    await w.tick();
    const home = await w.garden();
    assert.deepStrictEqual([home.outing, home.finds, home.story, home.sheets.bundle, (await w.buddy()).outing], [null, [], null, null, null]);
    const { stand } = await w.land();
    await w.goTo(0, 23.9);
    assert.deepStrictEqual(w.days().map((d) => [d.day, Object.keys(d.offers.go).sort()]), [[dayOf(0), ['mountains', 'sea', 'woods']]]);
    const night = await w.garden();
    assert.deepStrictEqual(night.outing, { seq: 1, to: 'sea', shelter: 'hut', phase: 'packed', why: 'I want to hear the waves.', day: 0, now: false, does: null, inside: false, at: null, right: false, wind: 0, tune: null, things: [], way: [], games: [] });
    assert.deepStrictEqual([typeof night.sheets.bundle, night.days.at(-1).goes], ['string', { to: 'sea', why: 'I want to hear the waves.' }]);
    assert.strictEqual((await w.buddy()).waits, null);
    assert.strictEqual((await w.post('/v1/garden/outing/1/left')).body.outing.phase, 'packed', 'nobody leaves at night');

    await w.goTo(1, 11);
    const now = await w.garden();
    const small = await w.buddy();
    assert.deepStrictEqual([now.outing.phase, now.outing.now, small.waits, small.outing], ['packed', true, 'leaving', { seq: 1, to: 'sea', phase: 'packed', does: null, right: false, plays: [] }]);
    assert.deepStrictEqual((await w.land()).stand, stand, 'it is where it always is');
    assert.deepStrictEqual([small.buddy.mood.pose, small.buddy.mood.settled, small.buddy.mood.wander], ['idle', true, false], 'and waits there');
    assert.strictEqual((await w.body('/v1/buddy/sheet?of=bundle')).key, now.sheets.bundle);

    for (const [method, p, status] of [
      ['GET', '/v1/garden/outing/1/left', 405], ['POST', '/v1/garden/outing/2/left', 404], ['POST', '/v1/garden/outing/0/left', 404], ['POST', '/v1/garden/outing/1/gone', 404],
      ['POST', '/v1/garden/outing/x/left', 404], ['POST', '/v1/garden/finds/1/placed', 404], ['POST', '/v1/garden/finds/1/left', 404],
    ]) assert.strictEqual((await w.call(method, p)).status, status, `${method} ${p}`);
    assert.strictEqual((await w.post('/v1/garden/outing/1/home')).body.outing.phase, 'packed', 'who has not left does not come home');
    const left = await w.post('/v1/garden/outing/1/left');
    assert.deepStrictEqual([left.status, left.body.outing.phase, left.body.outing.day, left.body.outing.now, Object.keys(left.body)], [200, 'there', 1, false, ['outing']]);
    // The other device has shown the same.
    assert.deepStrictEqual((await w.post('/v1/garden/outing/1/left')).body, left.body);
    assert.deepStrictEqual([w.st().outing.day, w.st().outing.from], [dayOf(1), 11 * 60]);
    assert.strictEqual(w.life().memory.filter((l) => /packed my bundle/.test(l)).length, 1);
    const gone = await w.garden();
    assert.deepStrictEqual([gone.outing, gone.sheets.bundle, (await w.buddy()).waits], [left.body.outing, null, null]);
    assert.notStrictEqual(gone.sheets.garden, now.sheets.garden);
    assert.ok((await w.land()).stand[0] > G.beyond(1100), 'and whoever opens the garden comes in by the sea');
  } finally { await w.close(); }
});

test('while it is out the apps are told where it is and what it does there, and each thing has its sheet', async () => {
  const w = await bySea();
  try {
    const seen = new Set();
    const meadows = new Set();
    for (const [n, h] of [[1, 10], [1, 12], [1, 14], [1, 16], [1, 18], [1, 19.5], [1, 20.5], [1, 23.5], [2, 9.75], [2, 14], [2, 16], [2, 18]]) {
      await w.goTo(n, h, { late: n === 1 ? 24 : 22 });
      const { outing: { does, at, right, things, way, games, phase, now, day } } = await w.garden();
      const picture = await w.land();
      const { outing, sheets, buddy } = await w.buddy();
      seen.add(does);
      meadows.add(sheets.meadow);
      const is = placeOf('sea', does);
      assert.deepStrictEqual([phase, now, day, picture.stand, at, right], ['there', false, n, at, is.stand, is.right], `${n}, ${h}: ${does}`);
      assert.deepStrictEqual([outing, buddy.mood.wander], [{ seq: 1, to: 'sea', phase: 'there', does, right, plays: games.map((g) => g.id) }, false]);
      assert.deepStrictEqual(way, is.way);
      for (const { id, sheet, front, rides, at: [dx, dy] } of things) {
        const [x, y] = rides.length ? [at[0] + dx, at[1] + dy] : [dx, dy];
        const s = await w.body(`/v1/buddy/sheet?of=outside&id=${id}`);
        assert.deepStrictEqual([s.key, Object.keys(s.clips)], [sheet, ['now']], id);
        assert.ok(Math.abs(x - at[0]) < 160 && y <= picture.floor[1] && (!front || (x === at[0] && y === at[1])));
      }
      assert.ok(things.length > 0, does);
    }
    assert.deepStrictEqual([...seen].sort(), ['castle', 'fire', 'fish', 'guitar', 'kite', 'look', 'paint', 'stars', 'surf']);
    assert.ok(meadows.size > 6, 'the small meadow shows it as well');
    for (const q of ['outside', 'outside&id=x', 'outside&id=telescope', 'find', 'find&id=shoe', 'find&id=constructor']) assert.strictEqual((await w.call('GET', `/v1/buddy/sheet?of=${q}`)).status, 404, q);
    assert.ok((await w.body('/v1/buddy/sheet?of=find&id=shell')).rows.length > 8);
    // Nobody plays with it there, whatever a garden says that has been open for a while.
    const { sheets } = await w.garden();
    assert.deepStrictEqual([sheets.lifted, sheets.bush, typeof sheets.ball], [null, null, 'string'], 'its ball lies at home');
    for (const of of ['lifted', 'bush']) assert.strictEqual((await w.call('GET', `/v1/buddy/sheet?of=${of}`)).status, 404);
    for (const game of S.AT_HOME) assert.strictEqual((await w.post('/v1/buddy/play', { game })).status, 200);
    assert.deepStrictEqual(w.st().touch.played, S.newPlayed());
    // Its bed at night is there, too, and what it holds it puts down when there is something else to do.
    await w.goTo(3, 2);
    const { outing: { does, things } } = await w.garden();
    assert.deepStrictEqual([does, things, (await w.buddy()).buddy.mood.pose], ['sleep', [], 'asleep']);
    await w.goTo(3, 10);
    const held = async () => (await w.garden()).outing.things.filter((x) => x.front).length;
    assert.strictEqual(await held(), 1);
    w.hub.observeSessions([{ name: 'a', state: 'attention', stateSince: Math.floor(w.now() / 1000) }]);
    assert.deepStrictEqual([(await w.buddy()).buddy.mood.pose, await held()], ['waiting', 0]);
  } finally { await w.close(); }
});

/** The three rooms of its shelters, as the garden says they are. */
const camps = ({ rooms }) => Object.fromEntries(['tent', 'cabin', 'hut'].map((shelter) => [shelter, rooms[shelter]]));

test('one can look into its tent, its cabin and its hut at any time, and on the shelf is what it has found there', async () => {
  const w = await rig({ thinks: { 0: GOES } });
  const part = (shelter, n) => w.call('GET', `/v1/buddy/sheet?of=room&house=${shelter}&part=${n}`);
  try {
    // It has never been anywhere yet.
    const home = await w.garden();
    for (const [shelter, { parts, ...is }] of Object.entries(camps(home))) {
      assert.deepStrictEqual([is, parts.length], [{ wide: 144, newest: 216, end: 432, from: 0 }, 3], shelter);
      for (const n of parts.keys()) {
        const { status, body } = await part(shelter, n);
        assert.deepStrictEqual([status, body.key, body.places.some((q) => q.of === 'find')], [200, parts[n], false], `${shelter} ${n}`);
      }
      for (const n of ['3', '-1', 'x', '00', '1e0']) assert.strictEqual((await part(shelter, n)).status, 404, `${shelter} ${n}`);
    }
    assert.deepStrictEqual([home.sheets.bed, (await w.call('GET', '/v1/buddy/sheet?of=bed')).status], [null, 404], 'nobody lies there');
    assert.strictEqual((await w.body('/v1/buddy/sheet?of=fire')).key, home.sheets.fire);
    assert.deepStrictEqual((await part('cabin', 1)).body.fire.length, 2, 'under the chimney of the cabin');

    await w.goTo(1, 9.5);
    await w.post('/v1/garden/outing/1/left');
    const first = camps(await w.garden());
    await w.goTo(3, 15);
    const now = camps(await w.garden());
    const { finds } = w.st().outing;
    assert.deepStrictEqual([now.tent, now.cabin, now.hut.parts.slice(0, 2)], [first.tent, first.cabin, first.hut.parts.slice(0, 2)], 'nothing else is another picture');
    assert.ok(finds.length > 1 && now.hut.parts[2] !== first.hut.parts[2]);
    const shelf = (await part('hut', 2)).body;
    assert.deepStrictEqual([shelf.key, shelf.places.filter((q) => q.of === 'find').map((q) => [q.n, q.find])], [now.hut.parts[2], finds.map((find, n) => [n, find])]);
  } finally { await w.close(); }
});

test('at night it lies in its bed there, and in a storm it is inside as well', async () => {
  let load = 'calm';
  const w = await bySea({ readHost: async () => ({ load, space: 'plenty' }) });
  try {
    await w.goTo(1, 14);
    const day = await w.garden();
    assert.deepStrictEqual([day.outing.inside, day.sheets.bed, day.rooms.hut.newest], [false, null, 216]);
    load = 'strained';
    await w.goTo(1, 16.5);
    const storm = await w.garden();
    assert.deepStrictEqual([storm.outing.does, storm.outing.inside, storm.outing.things, storm.sheets.bed, storm.rooms.hut.newest], ['inside', true, [], null, 216], 'it is awake');
    load = 'calm';
    await w.goTo(2, 2);
    const night = await w.garden();
    assert.deepStrictEqual([night.outing.does, night.outing.inside, night.rooms.hut.newest, night.rooms.tent.newest], ['sleep', true, 72, 216]);
    const bed = await w.body('/v1/buddy/sheet?of=bed');
    assert.deepStrictEqual([bed.key, Object.keys(bed.clips)], [night.sheets.bed, ['now', 'petted']]);
    const { places } = await w.body('/v1/buddy/sheet?of=room&house=hut&part=0');
    const its = places.find((q) => q.of === 'bed');
    assert.ok(its.at[0] > its.x && its.at[0] < its.x + its.wide && its.at[1] > its.y && its.at[1] < its.y + its.tall, 'and that is where its foot goes');
    // Up again.
    await w.goTo(2, 11);
    assert.deepStrictEqual([(await w.garden()).sheets.bed, (await w.call('GET', '/v1/buddy/sheet?of=bed')).status], [null, 404]);
  } finally { await w.close(); }
});

test('it makes its small thing of the week there and no other, finds something each day, and comes home with all of it', async () => {
  // Three days ago it has made something at home, and so it can do so on its fourth day there.
  const story = 'A crab looked at me, and I looked at it.';
  const w = await bySea({ thinks: { 5: { goesHome: true, story } }, state: { mind: { ...MADE_LATELY.mind, madeAt: on(-3, 11) } } });
  try {
    await w.goTo(4, 10.9);
    assert.deepStrictEqual([w.makes(), w.days().map((d) => d.offers.make)], [[], [false, false, false, false]], 'the week is not over');
    await w.goTo(4, 13);
    assert.deepStrictEqual(w.makes(), ['sea:snack']);
    const [own] = w.hub.works().works;
    assert.ok(own.at - on(-3, 11) >= 7 * DAY && own.own === true);
    const { soul } = w.talker.calls.findLast((c) => c.task === 'sea:snack');
    assert.match(soul, /I have been by the sea for three days, and I sleep in my hut\./);
    // Nobody hears of it yet.
    const out = await w.garden();
    assert.deepStrictEqual([out.works, out.news, out.buildings['art-museum'].works, (await w.buddy()).treat, w.hub.watchField().calls, w.hub.watchField().treat], [[], [], 0, null, null, null]);
    for (const p of [`/v1/garden/works/${own.id}`, `/v1/buddy/sheet?of=work&id=${own.id}`]) assert.strictEqual((await w.call('GET', p)).status, 404, p);
    await w.goTo(4, 15.5);
    const { finds } = w.st().outing;
    assert.deepStrictEqual([finds.length, w.st().outings.shelves.sea], [4, finds], 'one a day, from the first on');
    assert.ok(!w.life().memory.some((l) => /found|fishing|castle/.test(l)), 'which is not noted every day');

    await w.goTo(5, 23.9);
    const last = w.days().at(-1);
    assert.deepStrictEqual([w.st().outing.phase, last.offers.back, last.offers.go, last.trip.nth], ['back', 'may', {}, 5]);
    assert.strictEqual((await w.garden()).outing.does, 'sleep');
    await w.goTo(6, 9.5);
    const coming = await w.garden();
    const { waits, outing } = await w.buddy();
    assert.deepStrictEqual([waits, outing.phase, coming.outing.now, coming.outing.things, coming.outing.at], ['coming', 'back', true, [], null]);
    assert.ok((await w.land()).stand[0] < G.LAND.home && coming.sheets.bundle, 'home is where it goes now');

    const had = w.st().outing.finds;
    const home = await w.post('/v1/garden/outing/1/home');
    assert.deepStrictEqual(Object.keys(home.body), ['outing', 'news', 'finds', 'story']);
    const [find] = home.body.finds;
    assert.deepStrictEqual([home.body.outing, home.body.news], [null, [{ id: own.id, building: 'art-museum', carried: false }]]);
    assert.deepStrictEqual(home.body.finds, [{ n: 1, find: find.find, to: 'sea', day: dayOf(6), placed: false, name: OUT.FINDS[find.find], generation: 1, by: w.life().name }]);
    assert.deepStrictEqual(home.body.story, { seq: 1, to: 'sea', text: story, clouds: OUT.LANDS.sea.clouds, old: [], now: true });
    // The other device, a little later.
    assert.deepStrictEqual((await w.post('/v1/garden/outing/1/home')).body, home.body);
    assert.deepStrictEqual((await w.post('/v1/garden/outing/1/left')).body, { outing: null });
    assert.strictEqual(w.life().memory.filter((l) => /^I was by the sea/.test(l)).length, 1);
    assert.deepStrictEqual(w.st().outings.shelves.sea, had.filter((_, i) => i !== had.lastIndexOf(find.find)), 'the rest is on the shelf in its hut');
    assert.strictEqual((await w.buddy()).treat.work.id, own.id);
    assert.ok(w.life().memory.includes(`I made a painting called ${own.title} by the sea. I bring it home with me.`));
    const works = (n) => (w.st().days.find((d) => d.day === dayOf(n)) || {}).works;
    await w.goTo(6, 10);
    assert.deepStrictEqual([works(4), works(6)], [undefined, 1], 'it is of the day it came home');

    // What it found goes to its place, where the picture says.
    const land = await w.land();
    assert.deepStrictEqual([land.finds, land.places.some((p) => p.of === 'find')], [{ 1: G.SHOWN[0].slice() }, false]);
    assert.deepStrictEqual([(await w.post('/v1/garden/finds/1/placed')).body, (await w.post('/v1/garden/finds/1/placed')).body], [{ n: 1, placed: true }, { n: 1, placed: true }]);
    const put = await w.land();
    assert.deepStrictEqual([put.finds, put.places.find((p) => p.of === 'find').n], [{}, 1]);
    // What it made goes to its house as all else does.
    assert.deepStrictEqual((await w.post(`/v1/garden/works/${own.id}/carried`)).body.news, [{ id: own.id, building: 'art-museum', carried: true }]);

    assert.strictEqual((await w.buddy()).waits, 'story');
    assert.deepStrictEqual([(await w.call('GET', '/v1/garden/stories/1/heard')).status, (await w.post('/v1/garden/stories/2/heard')).status], [405, 404]);
    assert.deepStrictEqual([(await w.post('/v1/garden/stories/1/heard')).body, (await w.post('/v1/garden/stories/1/heard')).body], [{ story: null }, { story: null }]);
    const g = await w.garden();
    assert.deepStrictEqual([g.story, g.days.at(-1).story, (await w.buddy()).waits], [null, story, null], 'from then on it is in its diary');
    // And for some days it stays at home.
    await w.goTo(17, 0.5);
    assert.deepStrictEqual(w.days().slice(-11).map((d) => [d.day, Object.keys(d.offers.go).sort()]), Array.from({ length: 11 }, (_, i) => [dayOf(6 + i), i === OUT.AT_HOME_DAYS ? ['mountains', 'woods'] : []]));
  } finally { await w.close(); }
});

test('when nobody comes to see it, it leaves by itself on the next day, and is home by itself in the same way', async () => {
  const w = await rig({ thinks: { 0: GOES, 4: { goesHome: true } } });
  try {
    // They look in on their phone, and never at the garden.
    await w.goTo(1, 21.9);
    assert.deepStrictEqual([w.st().outing.phase, w.st().outing.ready, (await w.buddy()).waits], ['packed', dayOf(1), 'leaving'], 'all of the first day it waits for them');
    await w.goTo(2, 12.9);
    assert.strictEqual(w.st().outing.phase, 'packed');
    await w.goTo(2, 13.5);
    assert.deepStrictEqual([w.st().outing.phase, w.st().outing.day], ['there', dayOf(2)]);
    await w.goTo(5, 21.9);
    assert.deepStrictEqual([w.st().outing.phase, (await w.buddy()).waits], ['back', 'coming']);
    await w.goTo(6, 12.9);
    assert.strictEqual(w.st().outing.phase, 'back');
    await w.goTo(6, 13.5);
    const g = await w.garden();
    assert.deepStrictEqual([g.outing, g.news.length, g.finds.length, g.story.now], [null, 1, 1, true]);
    assert.match(g.story.text, /^I was by the sea for four days\. /, 'it has a story all the same');
    assert.strictEqual(w.hub.watchField().calls.made.kind, 'painting', 'and calls them for what it has made');
  } finally { await w.close(); }
});

test('whoever comes by only in the evening sees it leave, and sees it come home', async () => {
  const w = await rig({ thinks: { 0: GOES, 3: { goesHome: true } } });
  const sees = [];
  try {
    for (let n = 1; n < 7; n++) {
      await w.goTo(n, 19, { there: false });
      const { waits, outing } = (await w.look()).body;
      if (waits === 'leaving') { sees.push(`leaves on ${n}`); await w.post(`/v1/garden/outing/${outing.seq}/left`); }
      if (waits === 'coming') { sees.push(`comes on ${n}`); await w.post(`/v1/garden/outing/${outing.seq}/home`); }
      await w.goTo(n, 22);
    }
    assert.deepStrictEqual(sees, ['leaves on 1', 'comes on 4']);
  } finally { await w.close(); }
});

test('when it is needed at home it does not wait there for somebody to look', async () => {
  const w = await bySea();
  try {
    await w.goTo(2, 10);
    w.hub.state().egg = { laidAt: w.now(), told: [] };
    await w.goTo(2, 13.9);
    assert.strictEqual(w.st().outing.phase, 'back');
    await w.goTo(2, 14.6);
    assert.strictEqual(w.st().outing, null);
  } finally { await w.close(); }
});

test('it does not leave under the eyes of somebody whose app shows nothing of that, nor wait for them for days', async () => {
  const w = await rig({ thinks: { 0: GOES } });
  try {
    await w.goTo(2, 9);
    const phases = [];
    for (let m = 5; m <= 10 * 60; m += 5) { w.go(5); await w.garden(); await w.tick(); if (m % 60 === 0) phases.push(w.st().outing.phase); }
    assert.deepStrictEqual(phases, [...Array(7).fill('packed'), 'there', 'there', 'there']);
  } finally { await w.close(); }
});

test('while it sleeps by day because its account has nothing left it goes nowhere, nor while its person is away for long and something waits', async () => {
  let used = 30;
  const w = await rig({ thinks: { 0: GOES }, readPlan: () => plan(used, 40) });
  const waits = async () => { const { outing } = await w.garden(); return [w.st().outing.phase, outing.now, w.hub.watchField().pose]; };
  try {
    await w.goTo(1, 11);
    assert.deepStrictEqual((await waits()).slice(0, 2), ['packed', true]);
    used = 100;
    await w.goTo(1, 19);
    assert.deepStrictEqual(await waits(), ['packed', false, 'asleep']);
    used = 30;
    await w.goTo(1, 20);
    assert.deepStrictEqual((await waits()).slice(0, 2), ['packed', true]);
    // The server was off for three days and more, with nobody there, and a prompt has waited since.
    for (let h = 8; h < 20; h++) { w.to(on(5, h)); w.hub.observeSessions([{ name: 'a', state: 'attention', stateSince: Math.floor(on(4, 23) / 1000) }]); await w.tick(); }
    assert.deepStrictEqual(await waits(), ['packed', false, 'waiting']);
  } finally { await w.close(); }
});

test('it waits by day, not by night: when it gets dark first there is another day for that', async () => {
  let load = 'calm';
  const w = await rig({ thinks: { 0: GOES }, readHost: async () => ({ load, space: 'plenty' }) });
  try {
    await w.goTo(1, 8);
    // A storm over the server until the evening.
    load = 'strained';
    await w.goTo(1, 19);
    assert.deepStrictEqual([w.st().outing.phase, w.st().outing.at, (await w.buddy()).waits], ['packed', 0, null], 'nor does it leave in a storm');
    load = 'calm';
    await w.goTo(1, 21.9);
    assert.ok(w.st().outing.at > on(1, 19));
    await w.goTo(2, 4);
    assert.deepStrictEqual([w.st().outing.phase, w.st().outing.at], ['packed', 0]);
    await w.goTo(2, 12.4);
    assert.strictEqual(w.st().outing.phase, 'packed');
    await w.goTo(2, 14);
    assert.strictEqual(w.st().outing.phase, 'there');
  } finally { await w.close(); }
});

test('it is home after a week at the latest', async () => {
  const w = await bySea();
  try {
    await w.goTo(7, 8.5);
    assert.deepStrictEqual(w.days().map((d) => d.offers.back), [null, null, 'may', 'may', 'may', 'may', 'must'], 'once it has made something, and its last evening there it knows');
    assert.deepStrictEqual(w.makes(), ['sea:snack']);
    await w.goTo(7, 9.5);
    assert.deepStrictEqual([w.st().outing.phase, (await w.buddy()).waits], ['back', 'coming']);
    // Nobody looks at the garden for two days.
    await w.goTo(8, 13.5);
    assert.deepStrictEqual([w.st().outing, w.st().outings.story.text.startsWith('I was by the sea for seven days.')], [null, true]);
  } finally { await w.close(); }
});

test('a clock that was ahead as it left does not keep it there for weeks, nor does one that was behind make up a story', async () => {
  const w = await bySea({ state: MADE_LATELY, start: START });
  try {
    // It has written down a day that is still to come.
    w.st().outing.day = dayOf(41);
    await w.goTo(2, 9.5);
    assert.deepStrictEqual([w.st().outing.phase, w.st().outing.day], ['there', dayOf(1)], 'that was seen on the same day');
    await w.goTo(9, 13.5);
    assert.strictEqual(w.st().outing, null);
  } finally { await w.close(); }
  const x = await bySea({ state: MADE_LATELY });
  try {
    x.st().outing.day = dayOf(-40);
    await x.goTo(3, 13.5);
    assert.strictEqual(x.st().outing, null);
    assert.match(x.st().outings.story.text, /^I was by the sea for many days\./);
  } finally { await x.close(); }
});

test('a clock that is days behind for a while in the middle of a trip does not make that any shorter', async () => {
  for (const [behind, day] of [[5, 2], [30, 4], [3, 1]]) {
    const w = await bySea({ state: MADE_LATELY });
    const slips = (days) => w.set(days * 24 * 60);
    try {
      await w.goTo(day, 15);
      slips(-behind);
      for (let i = 0; i < 4; i++) { w.go(5); await w.tick(); }
      assert.ok(w.st().outing.day <= dayOf(day - behind), 'by that clock it began no later than today');
      slips(behind);
      for (let i = 0; i < 2; i++) { w.go(5); await w.tick(); }
      assert.deepStrictEqual([w.st().outing.phase, w.st().outing.day], ['there', dayOf(1)], `${behind} days behind on day ${day}`);
    } finally { await w.close(); }
  }
  // One that was ahead as it left, and is right now: the days go by as they do, and that one never comes.
  const x = await bySea({ state: MADE_LATELY });
  try {
    x.st().outing.day = dayOf(5);
    await x.goTo(6, 9);
    assert.strictEqual(x.st().outing.day, dayOf(1));
  } finally { await x.close(); }
});

/** It says that it goes whenever it may, to wherever that is, and that it comes home as soon as it can. */
const EAGER = Object.fromEntries(Array.from({ length: 60 }, (_, n) => [n, (_, { offers: { go, back } }) =>
  thoughts({ go: Object.keys(go).length ? { to: Object.keys(go)[0], why: 'I want to.' } : null, ...(back && { goesHome: true }) })]));

test('it stays with its person on the day they are back after a long time, and for one more', async () => {
  const w = await rig({ thinks: EAGER, state: { rest: { ...livedFor(6).rest, seenAt: on(0, 12) - 40 * 60 * MIN } } });
  try {
    await w.goTo(2, 12, { there: false });
    await w.look();
    assert.strictEqual(w.st().rest.joyAt, w.now());
    await w.goTo(3, 20.9);
    assert.deepStrictEqual([w.st().outing, w.days().at(-1).day, w.days().at(-1).offers.go], [null, dayOf(2), {}], 'not on that day');
    await w.goTo(4, 8);
    assert.strictEqual(w.st().outing.phase, 'packed', 'on the evening of the next one it may');
  } finally { await w.close(); }
});

test('whoever comes only at weekends, or once a week, has it go on trips too', async () => {
  // It begins on a Monday.
  for (const [who, comes] of [['at weekends', [5, 6]], ['once a week', [6]]]) {
    const w = await rig({ thinks: EAGER });
    const left = new Set();
    try {
      for (let n = 1; n < 43; n++) {
        await w.goTo(n, 23, { there: comes.includes(n % 7), every: 60 });
        if (OUT.isOut(w.st().outing)) left.add(w.st().outing.seq);
      }
      // After one it is at home for ten days, and by then they are gone again: every third week.
      assert.ok(left.size >= 2, `${who}: ${left.size} trips in six weeks`);
    } finally { await w.close(); }
  }
});

test('a clock that was ahead when they came back keeps it at home no longer', async () => {
  const w = await rig({ thinks: EAGER });
  try {
    w.st().rest.joyAt = on(200, 12);
    await w.goTo(1, 9.5);
    assert.strictEqual(w.st().outing.phase, 'packed');
  } finally { await w.close(); }
});

test('it is home before a special day', async () => {
  // On the fifth day it is a year since they met.
  const w = await bySea({ state: { hatch: { ...livedFor(6).hatch, at: on(-360, 12), day: `2026${dayOf(5).slice(4)}` } } });
  try {
    await w.goTo(3, 22.9);
    assert.strictEqual(w.st().outing.phase, 'there');
    await w.goTo(4, 9.5);
    assert.deepStrictEqual([w.days().at(-1).offers.back, w.st().outing.phase, (await w.buddy()).waits], ['must', 'back', 'coming']);
    // Nobody looks at the garden that day.
    await w.goTo(5, 10);
    assert.deepStrictEqual([w.st().outing, (await w.buddy()).waits], [null, 'cake'], 'and the story comes after that');
    const { story, cake } = await w.garden();
    assert.deepStrictEqual([story.now, cake.now], [false, true]);
    await w.post('/v1/garden/cake/had');
    assert.deepStrictEqual([(await w.garden()).story.now, (await w.buddy()).waits], [true, 'story']);
  } finally { await w.close(); }
});

test('it comes home for its egg, and is there when that hatches', async () => {
  const w = await bySea();
  const lay = (at) => { w.hub.state().egg = { laidAt: at, told: [] }; };
  try {
    await w.goTo(1, 15);
    assert.strictEqual(w.st().outing.finds.length, 1);
    lay(w.now());
    await w.goTo(1, 15.5);
    assert.deepStrictEqual([w.st().outing.phase, (await w.garden()).outing.now, w.st().egg.told], ['back', true, []], 'it tells it no tales from out there');
    // The egg hatches before anybody has seen it come.
    lay(w.now() - 9 * DAY);
    assert.strictEqual((await w.post('/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    const g = await w.garden();
    assert.deepStrictEqual([g.outing, g.story, g.finds.map((x) => x.generation), g.handover, (await w.buddy()).waits], [null, null, [1], 1, 'goodbye']);
    assert.match(g.days.findLast((d) => d.story).story, /^I was by the sea/);
  } finally { await w.close(); }
});

test('an egg that hatches while it is still out there brings it home at once: its story is of that place in that season, and is with the day', async () => {
  const w = await rig({ thinks: { 0: { go: { to: 'mountains', why: 'I want to see far.' } } }, state: { settings: { ...livedFor(0).settings, place: { name: 'Tristan da Cunha', area: null, country: null, north: -37.07, east: -12.31, tz: 'Atlantic/St_Helena' } } } });
  try {
    await w.goTo(1, 9.5);
    await w.post('/v1/garden/outing/1/left');
    await w.goTo(2, 23.9);
    w.to(on(3, 0.01));
    const { outing } = w.st();
    const story = (season) => OUT.plainStory(SEED, outing, OUT.daysOf(outing, dayOf(3)), season);
    assert.deepStrictEqual([outing.phase, w.st().days.at(-1).day, story('winter') === story('summer')], ['there', dayOf(2), false], 'nothing has been counted of this day yet');
    w.hub.state().egg = { laidAt: w.now() - 9 * DAY, told: [] };
    assert.strictEqual((await w.post('/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    const { outing: now, days, finds } = await w.garden();
    assert.deepStrictEqual([now, finds.map((x) => x.generation), days.filter((d) => d.story).map((d) => [d.day, d.story])], [null, [1], [[dayOf(3), story('winter')]]]);
  } finally { await w.close(); }
});

test('before the first hatch there is no trip, no find and no story to say anything of', async () => {
  const w = await timed({ start: START, dataDir: scratch() });
  try {
    for (const p of ['outing/1/left', 'outing/1/home', 'finds/1/placed', 'stories/1/heard', 'outing/0/left', 'stories/0/heard']) assert.strictEqual((await w.call('POST', `/v1/garden/${p}`)).status, 404, p);
    const { body } = await w.call('GET', '/v1/garden');
    assert.deepStrictEqual([body.outing, body.finds, body.story, (await w.call('GET', '/v1/buddy')).body.outing], [null, [], null, null]);
  } finally { await w.close(); }
});

test('it stays at home when it has got an egg overnight, and nothing is said of a trip', async () => {
  const w = await rig({ thinks: { 0: GOES } });
  try {
    await w.goTo(1, 8.5);
    assert.strictEqual(w.st().outing.phase, 'packed');
    w.hub.state().egg = { laidAt: w.now(), told: [] };
    await w.goTo(1, 9.5);
    assert.deepStrictEqual([w.st().outing, (await w.garden()).sheets.bundle, w.life().memory.some((l) => /bundle/.test(l))], [null, null, false]);
    assert.deepStrictEqual((await w.post('/v1/garden/outing/1/left')).body, { outing: null }, 'whatever an app shows that has been open for a while');
  } finally { await w.close(); }
});

test('what it has decided is looked at again when the answer is there', async () => {
  // An egg was laid meanwhile.
  const w = await rig({ thinks: { 0: (x) => { x.hub.state().egg = { laidAt: x.now(), told: [] }; return thoughts(GOES); } } });
  try {
    await w.goTo(1, 0.5);
    assert.deepStrictEqual([w.days().length, w.st().outing, w.st().days.find((d) => d.day === dayOf(0)).goes], [1, null, undefined]);
  } finally { await w.close(); }
  // It had set out for home for another reason, and has a story already.
  const x = await bySea({ thinks: { 3: (y) => { Object.assign(y.hub.state().outing, { phase: 'back', at: 0, story: 'The first.' }); return thoughts({ goesHome: true, story: 'The second.' }); } } });
  try {
    await x.goTo(4, 0.5);
    assert.deepStrictEqual([x.days().length, x.st().outing.phase, x.st().outing.story], [4, 'back', 'The first.']);
  } finally { await x.close(); }
});

test('while its person is away for long it waits there, goes on no other journey, and comes home when they are back', async () => {
  const w = await bySea();
  try {
    await w.goTo(12, 12, { there: false, every: 60 });
    const { phase, day } = w.st().outing;
    assert.deepStrictEqual([phase, day, w.st().trip, (await w.garden()).outing.does, w.hub.watchField().pose], ['there', dayOf(1), null, 'sleep', 'asleep']);
    assert.ok(!w.makes().includes('trip:snack'));
    await w.look(); w.go(1); await w.tick();
    const { waits, buddy } = await w.buddy();
    assert.deepStrictEqual([buddy.mood.mood, waits, (await w.garden()).outing.now], ['glad', 'coming', true]);
    const { story, news } = (await w.post('/v1/garden/outing/1/home')).body;
    assert.match(story.text, /for many days/);
    assert.strictEqual(news.length, 1);
  } finally { await w.close(); }
});

test('a treat they give it while it is out is made as always, and its flag is up at once', async () => {
  const w = await bySea({ state: MADE_LATELY });
  try {
    const given = await w.post('/v1/buddy/treat', { size: 'snack' });
    assert.deepStrictEqual([given.status, given.body.treat.state], [202, 'cooking']);
    await w.hub.settle();
    const { treat } = await w.buddy();
    const { news } = await w.garden();
    assert.deepStrictEqual([treat.state, w.makes(), news], ['done', ['treat:snack'], [{ id: treat.work.id, building: 'art-museum', carried: true }]]);
    assert.deepStrictEqual([w.life().stats.treats.snack, w.st().outing.made], [1, null]);
  } finally { await w.close(); }
});

test('its small thing of the week is one call, however often the server stops while it makes that out there', async () => {
  const w = await bySea();
  let release = () => { };
  try {
    await w.goTo(2, 8.5);
    w.slow = new Promise((ok) => { release = ok; });
    w.to(on(2, 10)); await w.look();
    await until(() => { if (!w.talker.busy() && !w.makes().length) { w.go(1); w.hub.tick(); } return w.makes().length === 1; });
    const raw = JSON.parse(fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8'));
    assert.deepStrictEqual([raw.treat.current.out, raw.mind.madeAt > on(2, 9), raw.outing.phase], ['sea', true, 'there'], 'that it has made something is on the disk before the call goes out');
    // It is killed there, and starts again.
    for (let i = 0; i < 2; i++) {
      const again = await rig({ dataDir: w.dataDir, start: w.now() + (i + 1) * 45 * MIN });
      try {
        await again.look();
        for (let n = 0; n < 3; n++) { again.go(2); await again.tick(); }
        const { outing } = await again.garden();
        assert.deepStrictEqual([again.makes(), outing.phase, outing.to], [[], 'there', 'sea'], `start ${i + 1}`);
      } finally { await again.close(); }
    }
  } finally { release(); await w.close(); }
});

test('on a disk that takes no more it makes nothing out there, and does so when there is room again', async () => {
  const w = await rig({ thinks: { 0: GOES } });
  const full = `${file(w.dataDir, 'state.json')}.tmp`;
  try {
    await w.goTo(1, 9.5);
    await w.hub.flush(SLOW_DISK_MS);
    fs.mkdirSync(full);
    // That it left is known all the same, for as long as the server runs.
    assert.strictEqual((await w.post('/v1/garden/outing/1/left')).body.outing.phase, 'there');
    w.to(on(2, 10)); await w.look(); w.go(5); await w.tick();
    assert.deepStrictEqual([w.makes(), w.st().outing.made, w.st().mind.madeAt], [[], null, 0]);
    fs.rmdirSync(full);
    for (let i = 0; i < 5; i++) { w.go(5); await w.tick(); }
    assert.deepStrictEqual([w.makes(), w.st().outing.made], [['sea:snack'], 'w1']);
  } finally { fs.rmSync(full, { recursive: true, force: true }); await w.close(); }
});

test('a server that starts again in the middle of a trip goes on with it', async () => {
  const w = await rig({ thinks: { 0: GOES }, state: MADE_LATELY });
  await w.goTo(1, 9.5);
  await w.close();
  const next = async (start, act) => {
    const x = await rig({ dataDir: w.dataDir, start });
    try { await x.look(); await x.tick(); return await act(x); } finally { await x.close(); }
  };
  assert.deepStrictEqual(await next(on(1, 11), async (x) => [x.st().outing.at, (await x.garden()).outing.now]), [w.st().outing.at, true], 'it has waited since before that');
  assert.deepStrictEqual(await next(on(1, 20), async (x) => [x.st().outing.phase, x.st().outing.ready]), ['packed', dayOf(1)], 'and does so for all of that day');
  await next(on(2, 9), async (x) => { await x.goTo(2, 13.5); assert.strictEqual(x.st().outing.phase, 'there'); });
  const finds = await next(on(4, 9), async (x) => { await x.goTo(4, 15); return x.st().outing.finds; });
  assert.strictEqual(finds.length, 2, 'one on each of the days the server was there');
  assert.deepStrictEqual(await next(on(4, 20), async (x) => [x.st().outings.shelves.sea, x.st().outing.day]), [finds, dayOf(2)]);
});

test('a clock that is wrong for a while after the start sends it nowhere', async () => {
  const w = await bySea({ state: MADE_LATELY });
  await w.close();
  const x = await rig({ dataDir: w.dataDir, start: on(40, 12) });
  try {
    await x.look();
    for (let i = 0; i < 3; i++) { x.go(5); await x.tick(); }
    assert.strictEqual(x.st().outing.phase, 'there');
    x.set(-38 * 24 * 60);
    for (let i = 0; i < 10; i++) { x.go(10); await x.look(); await x.tick(); }
    assert.strictEqual(x.st().outing.phase, 'there');
  } finally { await x.close(); }
});

test('the old ones come down to hear the story, and only when nothing else is on', async () => {
  const w = await bySea({ thinks: { 2: { goesHome: true, story: 'The waves said my name.' } }, state: MADE_LATELY });
  try {
    await w.goTo(3, 9.5);
    // Four have lived here before it.
    const st = w.st();
    const [m] = st.family;
    st.family = [1, 2, 3, 4].map((generation) => ({ ...structuredClone(m), generation, retiredAt: w.now() - (9 - generation) * DAY })).concat({ ...m, generation: 5 });
    await w.post('/v1/garden/outing/1/home');
    const g = await w.garden();
    assert.deepStrictEqual([g.story.old, g.story.now, Object.keys(g.sheets.old)], [[4, 3, 2], true, ['2', '3', '4']]);
    assert.strictEqual((await w.body('/v1/buddy/sheet?of=old&generation=4')).key, g.sheets.old[4]);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=old&generation=1')).status, 404);
    assert.strictEqual((await w.land()).tells.seats.length, 3);
    // A party comes first.
    w.st().party = { from: 'grown', to: 'elder', at: w.now(), seen: 0 };
    assert.deepStrictEqual([(await w.garden()).story.now, (await w.buddy()).waits], [false, 'party']);
    await w.post('/v1/garden/party/elder/seen');
    assert.deepStrictEqual([(await w.garden()).story.now, (await w.buddy()).waits], [true, 'story']);
    // And at night they sleep.
    await w.goTo(3, 23.5);
    const night = await w.garden();
    assert.deepStrictEqual([night.story.now, night.sheets.old], [false, {}]);
    await w.goTo(4, 10);
    await w.post('/v1/garden/stories/1/heard');
    assert.ok(w.life().memory.includes('I told the old ones under the tree how it was by the sea, and my person listened.'));
  } finally { await w.close(); }
});

test('a party waits until it is home, and it plays its part in nothing that is on there', async () => {
  const w = await bySea({ state: MADE_LATELY });
  try {
    w.st().party = { from: 'grown', to: 'elder', at: w.now(), seen: 0 };
    const g = await w.garden();
    assert.deepStrictEqual([g.party, (await w.buddy()).waits, g.sheets.old], [{ from: 'grown', to: 'elder', old: [], now: false }, null, {}]);
  } finally { await w.close(); }
});

test('one call a day, on a trip as at home, and one small thing in the week', async () => {
  const w = await bySea({ thinks: { 4: { goesHome: true } } });
  try {
    await w.goTo(7, 12);
    assert.deepStrictEqual(w.days().map((d) => d.day), [0, 1, 2, 3, 4, 5, 6].map(dayOf));
    assert.deepStrictEqual(w.makes(), ['sea:snack']);
    assert.ok(w.talker.calls.every((c) => c.route === 'plan'));
  } finally { await w.close(); }
});

test('what moves out there by itself has its pictures too, and the chimney smokes only while it lives under that', async () => {
  const w = await rig({ thinks: { 0: { go: { to: 'mountains', why: 'I want to see far.' } } } });
  try {
    const has = async (ids) => {
      const { moving } = await w.garden();
      assert.deepStrictEqual([...new Set(moving.map((m) => m.id))], ids);
      for (const id of ids) {
        const sheet = await w.body(`/v1/buddy/sheet?of=moving&id=${id}`);
        for (const m of moving.filter((q) => q.id === id)) assert.deepStrictEqual([m.sheet, sheet.clips[m.clip].length > 0], [sheet.key, true], `${id} ${m.clip}`);
      }
      return moving;
    };
    await w.tick();
    const home = await has(['sails', 'boat-1', 'boat-0', 'gull']);
    // Where they are in the land, that is with the youngest of its trees.
    assert.deepStrictEqual(home[0].at, [G.SAILS[0] + G.shiftOf(w.st().family.filter((m) => m.retiredAt).length), G.SAILS[1]]);
    for (const id of ['smoke', 'firefly', 'kite', '', '__proto__']) assert.strictEqual((await w.call('GET', `/v1/buddy/sheet?of=moving&id=${id}`)).status, 404, id);
    await w.goTo(1, 9.5);
    await has(['sails', 'boat-1', 'boat-0', 'gull']);
    assert.strictEqual((await w.post('/v1/garden/outing/1/left')).body.outing.phase, 'there');
    // The wind is seen while a kite flies in it.
    await has(['sails', 'boat-1', 'boat-0', 'gull', 'smoke', ...((await w.garden()).outing.does === 'kite' ? ['gust'] : [])]);
    await w.goTo(1, 23.9);
    await has(['sails', 'boat-1', 'boat-0', 'smoke', 'firefly']);
  } finally { await w.close(); }
});
