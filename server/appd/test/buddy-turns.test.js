'use strict';
// When it thinks again what it does, because something has come in between, and what a client sees of that. What there is to choose from, and
// what is taken of its answer, is in buddy-again.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const A = require('../lib/buddy/again');
const B = require('../lib/buddy/builds');
const G = require('../lib/buddy/garden');
const MIND = require('../lib/buddy/mind');
const N = require('../lib/buddy/nature');
const S = require('../lib/buddy/state');
const { looksOut, sitsIn, partsOf } = require('../lib/buddy/rooms');
const { MIN, DAY, USAGE, SLOW_DISK_MS, file, plan, timed } = require('./fixtures/buddy-rig');
const { TEN, DAY_1, says, RAINS, WHITE, inOslo } = require('./fixtures/buddy-oslo');

const PAINTS = { does: 'painting', spot: null, house: 'library', says: 'Rain would blur my colours.' };
const again = (w) => w.talker.calls.filter(({ task }) => task === 'again');
const whys = (w) => again(w).map(({ offers }) => offers.why);
const DONE = [];
/** A garden in Oslo with this in it: its first words are said, and nothing has come in between yet. */
async function garden(o, body) {
  const w = await inOslo({ houses: ['library'], projectsDone: () => DONE, ...o });
  try {
    await w.later(30);
    assert.deepStrictEqual(whys(w), []);
    await body(w);
  } finally { DONE.length = 0; await w.close(); }
}
const its = (o, body) => () => garden(o, body);

test('it begins to rain, and it thinks again in one small call, of which its state knows before that goes out: it paints in its library then', its({}, async (w) => {
  w.talker.turn = PAINTS;
  const kept = [];
  const { say } = w.talker;
  w.talker.say = function (input) { if (input.task === 'again') kept.push(JSON.parse(fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8')).mind.turns); return say.call(this, input); };
  await w.turns(RAINS); await w.later(15);
  const [{ route, offers }] = again(w);
  assert.deepStrictEqual([whys(w), route, 'puddles' in offers.does, 'watering' in offers.does, 'in library' in offers.where, 'in art-museum' in offers.where], [['rain'], 'plan', true, false, true, false]);
  const [[{ at, ...was }]] = kept;
  assert.deepStrictEqual(was, { day: DAY_1, by: 1, why: 'rain', does: null, spot: null, house: null });
  assert.deepStrictEqual(w.st().mind.turns, [{ at, ...was, does: 'painting', house: 'library' }]);
  // Everybody sees it in there, dry, and there is no cloud over its head.
  const [g, v] = [await w.garden(), await w.buddy()];
  const { room, at: place } = sitsIn(partsOf('library', w.hub.works().works.filter(({ building }) => building === 'library')));
  assert.deepStrictEqual([g.busy.does, g.busy.inside, g.over, (await w.sheet('over')).status], ['paints', { room, at: place, thinks: null }, null, 404]);
  assert.deepStrictEqual([v.busy, v.buddy.mood.pose, v.buddy.mood.settled], [{ does: 'paints', right: false, inside: 'library' }, 'painting', true]);
  assert.deepStrictEqual((await w.sheet('meadow')).body.air, [], 'the small picture is the room');
  const [door] = (await w.sheet('garden')).body.places.find((q) => q.house === 'library').door;
  assert.ok(Math.abs(g.busy.at[0] - door) < 40, 'and whoever has no picture of a room has it before the door');
  // It has said why, and what it says next knows where it is.
  assert.deepStrictEqual(w.st().talk.lines.at(-1).text, PAINTS.says);
  assert.match(await w.told(), /I am painting, in the library\./);
  // That holds, and nothing is asked again because of the same rain.
  await w.later(60);
  assert.deepStrictEqual([whys(w), (await w.garden()).busy.does], [['rain'], 'paints']);
  // Soon after the rain is over it comes out, also where nothing comes of thinking about that.
  w.talker.turn = null;
  await w.turns({}); await w.later(25);
  assert.notStrictEqual(((await w.garden()).busy || {}).does, 'paints');
  // In the evening it knows of that, in fixed words, and once.
  const built = w.st().builds.did.filter(({ what }) => ['watches', 'shelters'].includes(what));
  assert.deepStrictEqual(built, []);
  assert.deepStrictEqual(A.didOn(w.st().mind.turns, DAY_1).slice(0, 1), ['When it began to rain I painted, in the library.']);
}));

test('a shy one sits under the oak in the rain, or stands at the window of its library, and has nothing to do out there', async () => {
  const o = { nature: { 'bold-shy': 5 } };
  await garden(o, async (w) => {
    w.talker.turn = { does: 'window', spot: null, house: 'library', says: 'The gutter tells the same story twice.' };
    await w.turns(RAINS); await w.later(15);
    const [{ offers }] = again(w);
    assert.deepStrictEqual([whys(w), Object.keys(offers.where), 'walk' in offers.does, 'oak' in offers.does, 'window' in offers.does], [['rain'], ['tree', 'in library'], false, true, true]);
    const { room, at: place } = looksOut(partsOf('library', w.hub.works().works.filter(({ building }) => building === 'library')));
    const [g, v] = [await w.garden(), await w.buddy()];
    assert.deepStrictEqual([g.busy.does, g.busy.inside, g.over, v.busy], ['watches', { room, at: place, thinks: 'sun' }, null, { does: 'watches', right: v.busy.right, inside: 'library' }]);
    assert.match(await w.told(), /I stand at the window of the library and watch the rain\./);
    // What it was at for a minute before it thought of that is nothing that it did that day.
    await w.later(20);
    assert.deepStrictEqual([w.st().builds.did.filter(({ what }) => ['watches', 'shelters'].includes(what)), A.didOn(w.st().mind.turns, DAY_1)], [[], ['When it began to rain I watched the rain from the window, in the library.']]);
    // There is nothing to watch when that is over.
    w.talker.turn = null;
    await w.turns({});
    assert.notStrictEqual(((await w.garden()).busy || {}).does, 'watches');
  });
  await garden(o, async (w) => {
    w.talker.turn = { does: 'oak', spot: null, house: null, says: 'The oak is larger than I thought.' };
    await w.turns(RAINS); await w.later(15);
    const { busy, over } = await w.garden();
    const { wide, tree } = (await w.sheet('garden')).body;
    assert.deepStrictEqual([busy.does, busy.at, over], ['shelters', [G.UNDER_THE_OAK[0] + wide - G.LAND.wide, G.UNDER_THE_OAK[1]], null]);
    assert.ok(Math.abs(busy.at[0] - tree[0]) <= 10, 'its branches go out for 26 to each side, and it is 32 wide');
  });
  // What it does out there is done under its branches as well, and dry, and not beside them.
  await garden(o, async (w) => {
    w.talker.turn = { does: 'cooking', spot: 'tree', house: null, says: 'Soup tastes best with rain around it.' };
    await w.turns(RAINS); await w.later(15);
    const under = async () => { const { stand: [x, y], wide } = (await w.sheet('garden')).body; return [x - (wide - G.LAND.wide), y]; };
    const [{ busy, over }, { buddy: { mood } }] = [await w.garden(), await w.buddy()];
    assert.deepStrictEqual([whys(w), busy, mood.pose, await under(), over, (await w.sheet('over')).status], [['rain'], null, 'stirring', G.UNDER_THE_OAK, null, 404]);
    // Once the rain is over it is where it always is under the oak, and has no need of any of that.
    await w.turns({}); await w.later(5);
    assert.deepStrictEqual([(await w.buddy()).buddy.mood.pose, await under()], ['stirring', G.STANDS.tree]);
  });
  // It was out on the meadow when that began: it does not stay there.
  await garden(o, async (w) => {
    w.talker.turn = { does: 'reading', spot: 'meadow', house: null, says: 'The grass is soft here.' };
    DONE.push(w.now()); await w.later(15);
    assert.deepStrictEqual([whys(w), S.living(w.st()).generation, A.holds(w.st().mind.turns, { by: 1, now: w.now() })?.spot], [['done'], 1, 'meadow']);
    await w.turns(RAINS);
    const dry = async () => ['shelters', 'watches'].includes(((await w.garden()).busy || {}).does);
    assert.strictEqual(await dry(), true);
  });
});

test('out of doors it stays where it has thought of, or walks about, and then goes by its nature again', its({}, async (w) => {
  const stand = async () => { const { stand: [x, y], wide } = (await w.sheet('garden')).body; return [x - (wide - G.LAND.wide), y]; };
  w.talker.turn = { does: 'reading', spot: 'tree', house: null, says: 'I shall read a little.' };
  DONE.push(w.now()); await w.later(15);
  assert.deepStrictEqual([whys(w), await stand(), (await w.garden()).busy, (await w.buddy()).buddy.mood.pose], [['done'], G.STANDS.tree, null, 'reading']);
  await w.later(125);
  assert.notDeepStrictEqual(await stand(), G.STANDS.tree);
  w.talker.turn = { does: 'walk', spot: null, house: null, says: 'I need to stretch my legs.' };
  await w.turns(RAINS); await w.later(15);
  const { mood } = (await w.buddy()).buddy;
  assert.deepStrictEqual([whys(w), mood.pose, mood.settled, (await w.garden()).busy], [['done', 'rain'], 'idle', false, null]);
  assert.notStrictEqual((await w.garden()).over, null, 'under its umbrella');
}));

test('three times a day at most, an hour and a half apart, and once because of the same thing', its({}, async (w) => {
  w.talker.turn = PAINTS;
  await w.turns(RAINS); await w.later(15);
  assert.deepStrictEqual(whys(w), ['rain']);
  // Half an hour later it is dry, and that is too soon.
  await w.turns({}); await w.later(15);
  assert.deepStrictEqual(whys(w), ['rain']);
  await w.later(60); DONE.push(w.now()); await w.later(15);
  assert.deepStrictEqual(whys(w), ['rain', 'done']);
  await w.later(95); DONE.push(w.now()); await w.later(15);
  await w.turns(RAINS); await w.later(15);
  assert.deepStrictEqual(whys(w), ['rain', 'done'], 'more of the same');
  await w.turns({}); await w.later(15);
  assert.deepStrictEqual(whys(w), ['rain', 'done', 'dry']);
  // Its person has been gone for some hours: that would be the fourth.
  w.go(5 * 60 - 15); await w.tick(); await w.buddy(); await w.tick();
  assert.deepStrictEqual([whys(w).length, w.st().mind.turns.length, w.talker.calls.at(-1).task], [3, 3, 'greet']);
  // The next day it can do so again: first of all because they are back.
  w.to(TEN + DAY); await w.later(110);
  await w.turns(RAINS); await w.later(15);
  assert.deepStrictEqual(whys(w).slice(3), ['back', 'rain']);
}));

for (const [how, spoil] of Object.entries({ 'is damaged': () => '{', 'is the one from before, after a power cut': (before) => before })) {
  test(`nor are there more of them when its file ${how}: the copy beside it knows of each`, its({}, async (w) => {
    w.talker.turn = PAINTS;
    const saved = async () => { await w.hub.flush(); return fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8'); };
    await w.turns(RAINS); await w.later(15);
    const before = await saved();
    await w.later(95); DONE.push(w.now()); await w.later(15);
    assert.deepStrictEqual(whys(w), ['rain', 'done']);
    await saved();
    fs.writeFileSync(file(w.dataDir, 'state.json'), spoil(before));
    const next = await timed({ dataDir: w.dataDir, start: w.now() + 5 * MIN, readPlan: () => plan(30, 40) });
    try { assert.deepStrictEqual(next.hub.state().mind.turns.map(({ why }) => why), ['rain', 'done']); } finally { await next.close(); }
  }));
}

test('what is not on the disk in time is not asked, and does not count', its({ saveWaitMs: 100 }, async (w) => {
  w.talker.turn = PAINTS;
  await w.hub.flush(SLOW_DISK_MS);
  const { rename } = fs.promises;
  let open; const slow = new Promise((ok) => { open = ok; });
  fs.promises.rename = async (from, to) => { if (to.endsWith('state.json')) await slow; return rename.call(fs.promises, from, to); };
  try {
    await w.turns(RAINS); await w.later(15);
    assert.deepStrictEqual([whys(w), w.st().mind.turns], [[], []]);
  } finally { open(); fs.promises.rename = rename; }
  await w.hub.flush(SLOW_DISK_MS);
  await w.turns({}); await w.later(15);
  assert.deepStrictEqual(whys(w), ['dry'], 'there is no gap to wait for');
}));

test('when a storm of the server is over it knows that, and does not call the sky clear while it rains in its town', async () => {
  let host = { load: 'strained', space: 'plenty' };
  const w = await inOslo({ houses: ['library'], is: RAINS, readHost: async () => host });
  try {
    w.talker.turn = PAINTS;
    await w.later(60);
    assert.deepStrictEqual(whys(w), []);
    host = { load: 'normal', space: 'plenty' };
    await w.later(30);
    assert.deepStrictEqual(whys(w), ['storm']);
    const [{ offers, now }] = again(w);
    assert.deepStrictEqual([A.pageOf(offers).split(' I think')[0], now.air], ['The storm is over.', 'rain']);
    assert.deepStrictEqual(A.didOn(w.st().mind.turns, DAY_1), ['When the storm was over I painted, in the library.']);
  } finally { await w.close(); }
});

test('while nobody has been there for some hours it does not think again: there is nobody to see what comes of that', async () => {
  const [calm, storm] = ['normal', 'strained'].map((load) => ({ load, space: 'plenty' }));
  let host = calm;
  await garden({ readHost: async () => host }, async (w) => {
    w.talker.turn = PAINTS;
    const alone = async (minutes) => { for (let i = 0; i < minutes / 10; i++) { w.go(10); await w.tick(); } };
    await alone(100); DONE.push(w.now()); await alone(10);
    assert.deepStrictEqual(whys(w), ['done'], 'they may still come by');
    await alone(140); host = storm; await alone(20); host = calm; await alone(20);
    assert.deepStrictEqual(whys(w), ['done']);
    await w.buddy(); await w.tick();
    assert.deepStrictEqual(whys(w), ['done', 'back']);
  });
});

test('their first look after some hours is one of those things, and what it says then is its greeting', its({}, async (w) => {
  w.talker.turn = { does: 'humming', spot: 'silo', house: null, says: 'There you are, and I have a tune.' };
  for (let i = 0; i < 30; i++) { w.go(10); await w.tick(); }
  const before = w.talker.calls.length;
  await w.buddy(); await w.tick();
  assert.deepStrictEqual(w.talker.calls.slice(before).map(({ task, offers }) => [task, offers.why]), [['again', 'back']]);
  assert.deepStrictEqual([w.st().talk.lines.at(-1).text, w.st().talk.lines.at(-1).why], [w.talker.turn.says, 'person-back']);
  await w.later(40);
  assert.deepStrictEqual(w.talker.calls.slice(before + 1).filter(({ task }) => task === 'greet'), [], 'and it does not greet them twice');
  // An hour or two is no reason for it.
  for (let i = 0; i < 13; i++) { w.go(10); await w.tick(); }
  await w.buddy(); await w.tick();
  assert.deepStrictEqual([whys(w), w.talker.calls.at(-1).task], [['back'], 'greet']);
}));

test('they are greeted all the same when no line comes of that, and never twice', async () => {
  const away = async (w) => { for (let i = 0; i < 30; i++) { w.go(10); await w.tick(); } return w.talker.calls.length; };
  const HUMS = { does: 'humming', spot: 'silo', house: null, says: 'There you are, and I have a tune.' };
  const since = (w, n) => w.talker.calls.slice(n).map(({ task }) => task);
  // It spoke of the other side, which is not said.
  await garden({}, async (w) => {
    w.talker.turn = { ...HUMS, says: null };
    const before = await away(w);
    await w.buddy(); await w.tick(); await w.tick(); await w.later(20);
    assert.deepStrictEqual(since(w, before), ['again', 'greet']);
  });
  // The call could not go out, as the disk was busy.
  await garden({}, async (w) => {
    const { say } = w.talker;
    const before = await away(w);
    let tries = 0;
    w.talker.say = async function (input) { if (input.task === 'again') { tries++; return { ok: false, error: 'busy' }; } return say.call(this, input); };
    await w.buddy(); await w.tick(); await w.tick();
    assert.deepStrictEqual([tries, since(w, before), w.st().mind.turns.filter(({ day }) => day === DAY_1).length], [1, ['greet'], 0]);
  });
  // While that is on its way to the disk nobody else says it either.
  await garden({}, async (w) => {
    w.talker.turn = HUMS;
    const before = await away(w);
    await w.hub.flush();
    const { rename } = fs.promises;
    let open; const slow = new Promise((ok) => { open = ok; });
    fs.promises.rename = async (from, to) => { if (to.endsWith('state.json')) await slow; return rename.call(fs.promises, from, to); };
    try {
      await w.buddy(); await w.hub.tick();
      for (let i = 0; i < 3; i++) await w.hub.tick();
      assert.deepStrictEqual(since(w, before), []);
    } finally { open(); fs.promises.rename = rename; }
    await w.hub.settle(); await w.later(20);
    assert.deepStrictEqual(since(w, before), ['again']);
  });
});

test('whoever comes back to a prompt that has waited long is greeted at once, and not once more when that is answered', its({}, async (w) => {
  w.talker.turn = { does: 'humming', spot: 'silo', house: null, says: 'There you are, and I have a tune.' };
  let row = { name: 'a', state: 'running' };
  const on = async (minutes, here = false) => { for (let i = 0; i < minutes; i++) { w.go(1); w.look(row); if (here) await w.buddy(); await w.tick(); } };
  await on(230);
  row = { name: 'a', state: 'attention', stateSince: Math.floor(w.now() / 1000) };
  // It has called for them meanwhile.
  await on(80);
  const before = w.talker.calls.length;
  const since = () => w.talker.calls.slice(before).filter(({ task }) => ['again', 'greet'].includes(task)).map(({ task }) => task);
  await on(4, true);
  assert.deepStrictEqual(since(), ['greet']);
  row = { name: 'a', state: 'running' };
  await on(20, true);
  assert.deepStrictEqual(since(), ['greet']);
}));

test('whatever keeps it from speaking keeps it from that as well; and it is always on the plan', async () => {
  const look = (state) => [{ name: 'a', state, stateSince: Math.floor(TEN / 1000) - 60 }];
  for (const [what, o, change = async () => { }] of [
    ['nothing', {}],
    ['nothing: an API key pays for its words', {}, (w) => w.call('POST', '/v1/buddy/settings', { route: 'api' })],
    ['it is to be quiet', {}, (w) => w.call('POST', '/v1/buddy/hush', { minutes: 240 })],
    ['there is little left of the plan', { readPlan: () => plan(93, 40) }],
    ['nobody knows how much there is left', { readPlan: () => null }],
    ['a prompt waits', { listSessions: async () => look('attention') }],
    ['a storm of the server', { readHost: async () => ({ load: 'strained', space: 'plenty' }) }],
  ]) {
    await garden(o, async (w) => {
      const r = await change(w);
      if (r) assert.strictEqual(r.status, 200, `${what}: ${JSON.stringify(r.body)}`);
      w.talker.turn = PAINTS;
      await w.turns(RAINS); await w.later(20);
      assert.deepStrictEqual(again(w).map(({ offers, route }) => [offers.why, route]), what.startsWith('nothing') ? [['rain', 'plan']] : [], what);
    });
  }
});

test('nor does it do so late in the evening', async () => {
  // Huginn does not look in on that one, which would keep it from it as well.
  const rainsAt = async (hour) => {
    const w = await inOslo({ start: Date.UTC(2027, 0, 21, hour - 1, 0), houses: ['library'] });
    try { w.talker.turn = PAINTS; await w.later(20); assert.strictEqual((await w.garden()).huginn?.now ?? false, false); await w.turns(RAINS); await w.later(15); return whys(w); } finally { await w.close(); }
  };
  assert.deepStrictEqual([await rainsAt(20), await rainsAt(23)], [['rain'], []]);
});

test('the sky is not red while it rains', async () => {
  // The sun goes down in Oslo at a quarter past four on that day.
  const says4 = async (is) => { const w = await inOslo({ start: Date.UTC(2027, 0, 20, 14, 55), is }); try { assert.strictEqual(!!(await w.sheet('garden')).body.dusk, is !== RAINS); return (await w.told()).split('\n')[0]; } finally { await w.close(); } };
  assert.match(await says4(says()), /the sky is red/);
  const wet = await says4(RAINS);
  assert.ok(/It is raining/.test(wet) && !/red/.test(wet), wet);
});

test('a call that fails counts, and nothing is said for a while; one that never went out does not', its({}, async (w) => {
  await w.turns(RAINS); await w.later(15);
  assert.deepStrictEqual([whys(w), w.st().mind.turns.map(({ why, does }) => [why, does])], [['rain'], [['rain', null]]]);
  assert.ok(w.logs.some((l) => /did not think again/.test(l)));
  assert.strictEqual((await w.buddy()).busy?.inside ?? false, false);
  await w.later(80);
  const { say } = w.talker;
  w.talker.say = async (input) => (input.task === 'again' ? { ok: false, error: 'busy' } : say.call(w.talker, input));
  const lines = w.st().talk.lines.length;
  DONE.push(w.now()); await w.later(15);
  assert.deepStrictEqual([w.st().mind.turns.length, w.st().talk.lines.length], [1, lines]);
  w.talker.say = say; w.talker.turn = PAINTS;
  DONE.push(w.now()); await w.later(15);
  assert.deepStrictEqual(whys(w), ['rain', 'done']);
}));

test('it says nothing that it has said already, and what speaks of the other side is not said; it does it all the same', its({}, async (w) => {
  w.talker.turn = { ...PAINTS, says: null };
  const lines = w.st().talk.lines.length;
  await w.turns(RAINS); await w.later(15);
  assert.deepStrictEqual([(await w.garden()).busy.does, w.st().talk.lines.length], ['paints', lines]);
}));

test('what it has begun with its person goes on: its snowman comes first', async () => {
  const w = await inOslo({ is: WHITE, houses: ['library'], projectsDone: () => DONE });
  try {
    w.talker.turn = PAINTS;
    assert.strictEqual((await w.garden()).busy.does, 'snowman');
    DONE.push(w.now()); await w.later(15);
    assert.deepStrictEqual([whys(w), (await w.garden()).busy.does], [[], 'snowman']);
  } finally { DONE.length = 0; await w.close(); }
});

test('and it remembers its snowman also on a day on which it had thought of something else', async () => {
  const w = await inOslo({ start: TEN + DAY / 2 - 9 * 60 * MIN, houses: ['library'], projectsDone: () => DONE });
  try {
    w.talker.turn = { does: 'reading', spot: 'tree', house: null, says: 'I shall read a little.' };
    await w.later(30); DONE.push(w.now()); await w.later(15);
    assert.deepStrictEqual(whys(w), ['done']);
    await w.turns(WHITE); await w.later(15);
    assert.strictEqual((await w.garden()).busy.does, 'snowman');
    assert.ok(A.holds(w.st().mind.turns, { by: 1, now: w.now() }), 'it would be at that else');
    assert.deepStrictEqual(w.st().builds.did.filter(({ what }) => what === 'snowman').length, 1);
  } finally { DONE.length = 0; await w.close(); }
});

/** The day after that: on the first one it has done what there is to be built. */
const DAY_2 = '2027-01-21';
const minuteOf = (w) => Math.round((w.now() - Date.parse(`${DAY_2}T00:00:00Z`)) / MIN) + 60;
const at = async (w) => ((await w.garden()).busy || {}).does;

test('what it builds has its hours, and goes before what it has thought of since', async () => {
  const w = await inOslo({ start: TEN + DAY - 40 * MIN, houses: ['library'], projectsDone: () => DONE });
  try {
    const [[from, to]] = B.spellsOf(w.st().seed, DAY_2);
    await w.later(15);
    w.talker.turn = PAINTS;
    DONE.push(w.now()); await w.later(15);
    assert.deepStrictEqual([whys(w), await at(w)], [['done'], 'paints']);
    await w.later(from - 5 - minuteOf(w));
    assert.strictEqual(await at(w), 'paints');
    await w.later(10);
    assert.strictEqual(await at(w), 'digs');
    // It has done that as its hours are over, and what it had thought of is over by now as well.
    await w.later(to + 5 - minuteOf(w));
    assert.deepStrictEqual([await at(w), w.st().builds.did.at(-1)], [undefined, { day: DAY_2, what: 'dig', kinds: null }]);
  } finally { DONE.length = 0; await w.close(); }
});

test('and while it is at that it thinks of nothing else', async () => {
  const w = await inOslo({ start: TEN + DAY, houses: ['library'], projectsDone: () => DONE });
  try {
    const [[from, to]] = B.spellsOf(w.st().seed, DAY_2);
    w.talker.turn = PAINTS;
    await w.later(from + 5 - minuteOf(w));
    assert.strictEqual(await at(w), 'digs');
    DONE.push(w.now()); await w.later(20);
    assert.deepStrictEqual([whys(w), await at(w)], [[], 'digs']);
    // Once it has its paws free again it does.
    await w.later(to + 5 - minuteOf(w));
    DONE.push(w.now()); await w.later(15);
    assert.deepStrictEqual([whys(w), await at(w)], [['done'], 'paints']);
  } finally { DONE.length = 0; await w.close(); }
});

test('after noon it naps, and then it does not feel like playing', async () => {
  // Somebody content, on the first day on which it lies down there.
  const nature = { 'curious-content': 5 };
  const w = await inOslo({ nature, ways: { pastime: 'watering' }, is: says() });
  try {
    const m = S.living(w.st());
    const day = Array.from({ length: 30 }, (_, i) => new Date(TEN + i * DAY).toISOString().slice(0, 10)).find((d) => N.napOn(w.st().seed, m, d));
    const [from, to] = N.napOn(w.st().seed, m, day);
    const at = (minute) => Date.parse(`${day}T00:00:00Z`) + (minute - 60) * MIN;
    const mood = async () => (await w.buddy()).buddy.mood;
    w.to(at(from - 30)); await w.buddy(); await w.garden(); await w.tick(); await w.later(28);
    assert.strictEqual((await mood()).keen, true);
    await w.later(4);
    const { pose, keen, settled } = await mood();
    assert.deepStrictEqual([pose, keen, settled], ['napping', false, true]);
    const { clips, frames } = (await w.sheet('buddy')).body;
    assert.ok(clips.peeks.length === 5 && clips.peeks.every(([n]) => frames[n]), 'it opens its eyes, and looks');
    await w.later(to - from);
    assert.strictEqual((await mood()).keen, true);
  } finally { await w.close(); }
});

test('where nobody can ask it what it likes best, its nature says so', async () => {
  const poses = async (o) => {
    const w = await inOslo({ ...o });
    const all = new Set();
    try { for (let i = 0; i < 18; i++) { await w.later(20); all.add((await w.buddy()).buddy.mood.pose); } return all; } finally { await w.close(); }
  };
  const [asked, never] = await Promise.all([poses({}), poses({ planReady: () => false })]);
  const own = (all) => [...all].filter((pose) => Object.values(MIND.POSES).includes(pose)).length;
  assert.deepStrictEqual([own(asked), own(never) > 0], [0, true], `${[...asked]} / ${[...never]}`);
});
