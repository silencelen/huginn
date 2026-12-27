'use strict';
// The special days of a garden as its hub has them: what it is dressed for and what the buddy has on its head, the cake
// for the day they met, the lanterns it lights on the longest night, the fireworks it waits up for, and what it is told
// of all that. None of it costs a call.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const S = require('../lib/buddy/state');
const F = require('../lib/buddy/feed');
const WORLD = require('../lib/buddy/world');
const MIND = require('../lib/buddy/mind');
const { MIN, DAY, USAGE, scratch, fakeTalker, setup, timed, plan } = require('./fixtures/buddy-rig');

const HOUR = 60 * MIN;
const SEED = 'ab'.repeat(32);
/** A family of so many [generations] that met its person on [met], with all of its goodbyes said, as a folder a hub can start from. */
function family(generations, met, change = (s) => s) {
  let st = S.hatch(S.freshState({ seed: SEED, now: met - DAY }), { client: 'desktop', now: met, tz: 'UTC' }).state;
  for (let g = 1; g < generations; g++) {
    const at = met + g * 20 * DAY;
    st = S.writeLife(st, 1e9, at).state;
    st = S.climbed(S.hatch(st, { client: 'desktop', now: at + 2 * DAY }).state, g);
  }
  st.rest.seenAt = met + 300 * DAY;
  const dataDir = scratch();
  fs.mkdirSync(path.join(dataDir, 'buddy'));
  fs.writeFileSync(path.join(dataDir, 'buddy', 'state.json'), JSON.stringify(change(st) || st));
  return dataDir;
}
const sheetOf = (w, of, more = '') => w.call('GET', `/v1/buddy/sheet?of=${of}${more}`);
const garden = async (w) => (await w.call('GET', '/v1/garden')).body;
const land = async (w) => (await sheetOf(w, 'garden')).body;
const look = (w, client = 'desktop') => w.call('GET', `/v1/buddy?client=${client}`);
const memory = (w) => S.living(w.hub.state()).memory;

test('on a feast it has a hat on, the old ones too, and the garden and the meadow are dressed for it', async () => {
  const w = await timed({ dataDir: family(3, Date.UTC(2026, 5, 3, 12)), start: Date.UTC(2026, 11, 23, 12) });
  try {
    const keys = async () => { const [v, g] = [(await look(w)).body, await garden(w)]; return { buddy: v.sheets.buddy, peek: v.sheets.peek, meadow: v.sheets.meadow, garden: g.sheets.garden, elder: g.sheets.elders['1'], lifted: g.sheets.lifted, today: g.today }; };
    const before = await keys();
    w.to(Date.UTC(2026, 11, 24, 12));
    const eve = await keys();
    for (const of of ['buddy', 'peek', 'meadow', 'garden', 'elder', 'lifted']) assert.notStrictEqual(eve[of], before[of], of);
    assert.deepStrictEqual([before.today, eve.today], [{ name: null, years: 0 }, { name: 'Christmas Eve', years: 0 }]);
    w.to(Date.UTC(2026, 11, 26, 12));
    // What it does by itself is another thing every day, and there is a new flower: those say nothing here.
    const same = ({ elder, lifted }) => ({ elder, lifted });
    assert.deepStrictEqual(same(await keys()), same(eve), 'the day after Christmas is still dressed for it');
    w.to(Date.UTC(2026, 11, 27, 12));
    assert.deepStrictEqual(same(await keys()), same(before));
    assert.strictEqual(w.talker.calls.length, 0, 'none of that is a call');
  } finally { await w.close(); }
});

test('what its person puts on it that day, or takes off, it has on: no hat of the day over that', async () => {
  const w = await timed({ dataDir: family(3, Date.UTC(2026, 5, 3, 12)), start: Date.UTC(2026, 11, 25, 12) });
  try {
    // As it is in somebody's hands, which is the same on every day.
    const buddy = async () => { await look(w); return JSON.stringify((await sheetOf(w, 'lifted')).body.frames); };
    const hat = await buddy();
    const dress = (outfit) => w.call('POST', '/v1/buddy/dress', { outfit });
    assert.strictEqual((await dress('none')).status, 200);
    const bare = await buddy();
    await dress('hat');
    const own = await buddy();
    assert.strictEqual(new Set([hat, bare, own]).size, 3);
    w.to(Date.UTC(2026, 11, 26, 12));
    assert.strictEqual(await buddy(), hat, 'the next day it has the hat of the feast on, over that one');
    w.to(Date.UTC(2026, 11, 28, 12));
    assert.strictEqual(await buddy(), own, 'and then its own again');
  } finally { await w.close(); }
});

test('on the day they met all of them come down for a cake, once, and it is there for the rest of that day', async () => {
  const met = Date.UTC(2025, 10, 3, 15);
  const w = await timed({ dataDir: family(5, met), start: Date.UTC(2026, 10, 2, 12) });
  try {
    await look(w);
    assert.deepStrictEqual([(await garden(w)).cake, (await sheetOf(w, 'cake')).status], [null, 404], 'not the day before');
    w.to(Date.UTC(2026, 10, 3, 10));
    let v = (await look(w)).body;
    let g = await garden(w);
    assert.deepStrictEqual([g.cake, g.today, v.waits], [{ years: 1, old: [4, 3, 2, 1], now: true }, { name: null, years: 1 }, 'cake']);
    assert.deepStrictEqual(Object.keys(g.sheets.old), ['1', '2', '3', '4']);
    const cake = (await sheetOf(w, 'cake')).body;
    assert.deepStrictEqual([cake.key, Object.keys(cake.clips)], [g.sheets.cake, ['now', 'blown', 'cut']]);
    assert.strictEqual((await sheetOf(w, 'old', '&generation=2')).body.key, g.sheets.old['2']);
    const place = (await land(w)).cake;
    assert.ok(place.at && place.stand && place.seats.length >= g.cake.old.length);
    // At night it stands there and nobody comes.
    w.to(Date.UTC(2026, 10, 3, 23, 30));
    g = await garden(w);
    assert.deepStrictEqual([g.cake.now, g.sheets.old, !!g.sheets.cake, (await look(w)).body.waits], [false, {}, true, null]);
    // The next day it is there still.
    w.to(Date.UTC(2026, 10, 4, 10));
    g = await garden(w);
    assert.deepStrictEqual([g.cake.now, g.today], [true, { name: null, years: 0 }]);
    const lines = memory(w).length;
    for (let i = 0; i < 2; i++) assert.deepStrictEqual((await w.call('POST', '/v1/garden/cake/had')).body, { cake: null });
    assert.deepStrictEqual([memory(w).length, memory(w).at(-1)], [lines + 1, 'It is 1 year since my family and my person met. There was a cake in the garden for that, and my person was there.']);
    g = await garden(w);
    assert.deepStrictEqual([g.cake, g.sheets.cake, g.sheets.old, (await look(w)).body.waits, (await land(w)).cake], [null, null, {}, null, null]);
    const meadow = async () => (await look(w)).body.sheets.meadow;
    const had = await meadow();
    w.to(Date.UTC(2026, 10, 4, 18));
    assert.strictEqual(await meadow(), had);
    w.to(Date.UTC(2026, 10, 5, 12));
    assert.notStrictEqual(await meadow(), had, 'the day after it is gone');
    // And there is another one the next year, with two candles.
    w.to(Date.UTC(2027, 10, 3, 12));
    await look(w);
    assert.strictEqual((await garden(w)).cake.years, 2);
    assert.strictEqual(w.talker.calls.filter((c) => c.task !== 'day').length, 0);
  } finally { await w.close(); }
});

test('a cake nobody came for is gone after three days', async () => {
  const w = await timed({ dataDir: family(2, Date.UTC(2025, 10, 3, 15)), start: Date.UTC(2026, 10, 6, 12) });
  try {
    assert.strictEqual((await garden(w)).cake.years, 1);
    w.to(Date.UTC(2026, 10, 7, 12));
    assert.deepStrictEqual([(await garden(w)).cake, (await w.call('POST', '/v1/garden/cake/had')).body, w.hub.state().feasts.cake], [null, { cake: null }, 0]);
  } finally { await w.close(); }
});

test('they have had it, and have seen the lanterns lit, also when a storm has come up over that, or it has got dark', async () => {
  const met = Date.UTC(2025, 10, 3, 15);
  for (const change of [(w) => w.hub.noteEvent('server.outage'), (w) => w.to(Date.UTC(2026, 10, 3, 23, 1))]) {
    const w = await timed({ dataDir: family(3, met), start: Date.UTC(2026, 10, 3, 18) });
    try {
      await look(w);
      assert.strictEqual((await garden(w)).cake.now, true);
      change(w);
      assert.strictEqual((await garden(w)).cake.now, false);
      assert.deepStrictEqual([(await w.call('POST', '/v1/garden/cake/had')).body, w.hub.state().feasts.cake], [{ cake: null }, 1]);
    } finally { await w.close(); }
  }
  const w = await timed({ dataDir: family(2, Date.UTC(2026, 5, 3, 12)), start: Date.UTC(2026, 11, 21, 16, 30) });
  try {
    await look(w);
    await w.call('POST', '/v1/garden/lanterns/lit');
    assert.strictEqual(w.hub.state().feasts.lanterns, null, 'by day there is nothing to light');
    w.to(Date.UTC(2026, 11, 21, 18));
    w.hub.noteEvent('server.outage');
    assert.strictEqual((await garden(w)).lights, false);
    await w.call('POST', '/v1/garden/lanterns/lit');
    assert.strictEqual(w.hub.state().feasts.lanterns, '2026-12-21');
  } finally { await w.close(); }
});

test('the day they met is the one it was there and then, wherever they are in the years after that', async () => {
  // At eight in the evening of the third in Los Angeles, which is the fourth already in Berlin.
  const met = Date.UTC(2025, 10, 4, 4);
  const dataDir = family(1, met, (s) => { s.settings.tz = 'America/Los_Angeles'; s.hatch.day = '2025-11-03'; });
  const years = async (tz, now) => {
    const w = await timed({ dataDir, start: now });
    try { await w.call('POST', '/v1/buddy/settings', { tz }); return (await garden(w)).today.years; } finally { await w.close(); }
  };
  const noon = (day) => Date.UTC(2026, 10, day, 12);
  assert.deepStrictEqual([await years('Europe/Berlin', noon(3)), await years('Europe/Berlin', noon(4))], [1, 0]);
  // A state from before that goes by the hour.
  const older = family(1, met, (s) => { delete s.hatch.day; });
  const w = await timed({ dataDir: older, start: noon(4) });
  try { assert.strictEqual((await garden(w)).today.years, 1); } finally { await w.close(); }
  const s = S.hatch(S.freshState({ seed: SEED, now: met }), { client: 'desktop', now: met, tz: 'America/Los_Angeles' }).state;
  assert.strictEqual(s.hatch.day, '2025-11-03');
});

test('the lanterns wait while it sleeps, or is on its journey, whatever a garden says that has been open for a while', async () => {
  for (const change of [(s) => { s.trip = { at: Date.UTC(2026, 11, 20, 12), work: null }; s.rest.seenAt = Date.UTC(2026, 11, 14); }, (s) => { s.rest.seenAt = Date.UTC(2026, 11, 18); }]) {
    const w = await timed({ dataDir: family(2, Date.UTC(2026, 5, 3, 12), change), start: Date.UTC(2026, 11, 21, 22) });
    try {
      await w.tick();
      assert.deepStrictEqual([(await w.call('POST', '/v1/garden/lanterns/lit')).body, w.hub.state().feasts.lanterns], [{ lights: false }, null]);
    } finally { await w.close(); }
  }
});

test('whoever has grown has its party first, and an old one its goodbye', async () => {
  const met = Date.UTC(2025, 10, 3, 15);
  const grown = family(3, met, (s) => { s.party = { from: 'fledgling', to: 'grown', at: met + 300 * DAY, seen: 0 }; });
  const w = await timed({ dataDir: grown, start: Date.UTC(2026, 10, 3, 12) });
  try {
    let g = await garden(w);
    assert.deepStrictEqual([g.party.now, g.cake.now, (await look(w)).body.waits], [true, false, 'party']);
    await w.call('POST', '/v1/garden/party/grown/seen');
    g = await garden(w);
    assert.deepStrictEqual([g.party, g.cake.now, (await look(w)).body.waits, Object.keys(g.sheets.old)], [null, true, 'cake', ['1', '2']]);
  } finally { await w.close(); }
  const leaves = await timed({ dataDir: family(3, met, (s) => { s.handover = 2; }), start: Date.UTC(2026, 10, 3, 12) });
  try { assert.deepStrictEqual([(await look(leaves)).body.waits, (await garden(leaves)).cake.now], ['goodbye', false]); } finally { await leaves.close(); }
});

test('on the longest night it is dark at five, and it lights its lanterns once somebody is there to see that', async () => {
  const w = await timed({ dataDir: family(2, Date.UTC(2026, 5, 3, 12)), start: Date.UTC(2026, 11, 21, 16) });
  try {
    await look(w);
    let [g, l] = [await garden(w), await land(w)];
    assert.deepStrictEqual([g.lights, l.night, l.lanterns.length >= 6, (await sheetOf(w, 'lantern')).status, g.today.name], [false, false, true, 404, 'the longest night of the year']);
    w.to(Date.UTC(2026, 11, 21, 17, 30));
    await look(w);
    [g, l] = [await garden(w), await land(w)];
    assert.deepStrictEqual([g.lights, l.night, (await look(w)).body.waits, (await look(w)).body.buddy.mood.pose], [true, true, 'lanterns', 'lantern']);
    const lit = (await sheetOf(w, 'lantern')).body;
    assert.deepStrictEqual([lit.key, l.lanterns.every(({ colour }) => lit.clips[colour])], [g.sheets.lantern, true]);
    for (let i = 0; i < 2; i++) assert.deepStrictEqual((await w.call('POST', '/v1/garden/lanterns/lit')).body, { lights: false });
    assert.strictEqual(memory(w).filter((m) => m.includes('lanterns')).length, 1);
    [g, l] = [await garden(w), await land(w)];
    assert.deepStrictEqual([g.lights, l.lanterns, g.sheets.lantern, (await look(w)).body.waits], [false, [], null, null]);
    const key = g.sheets.garden;
    w.to(Date.UTC(2026, 11, 22, 4));
    assert.strictEqual((await garden(w)).sheets.garden, key, 'they burn until the morning');
    // By the next year they have gone out.
    w.to(Date.UTC(2027, 11, 21, 18));
    await look(w);
    w.go(6);
    await look(w);
    assert.strictEqual((await garden(w)).lights, true);
  } finally { await w.close(); }
});

test('at midnight on New Year\'s Eve there are fireworks: it waits up for them, and jumps', async () => {
  const dataDir = family(2, Date.UTC(2026, 5, 3, 12));
  const w = await timed({ dataDir, start: Date.UTC(2026, 11, 31, 18, 30) });
  try {
    const pose = async () => (await w.call('GET', '/v1/buddy')).body.buddy.mood.pose;
    await look(w);
    await w.tick();
    w.to(Date.UTC(2026, 11, 31, 23, 50));
    await w.tick();
    assert.notStrictEqual(await pose(), 'asleep', 'they went at half past six, and it is up still');
    const g = await garden(w);
    assert.deepStrictEqual([g.fireworks, g.today.name], [[10 * MIN, 50 * MIN], "New Year's Eve"]);
    w.to(Date.UTC(2027, 0, 1, 0, 5));
    await w.tick();
    assert.deepStrictEqual([await pose(), (await garden(w)).fireworks, memory(w).filter((m) => m.includes('fireworks')).length], ['glad', [-5 * MIN, 35 * MIN], 0], 'nobody was there to watch them with');
    await look(w, 'android');
    for (let i = 0; i < 3; i++) { w.go(1); await w.tick(); }
    assert.deepStrictEqual(memory(w).filter((m) => m.includes('fireworks')), ['There were fireworks over the garden. My person and I watched them.']);
    w.to(Date.UTC(2027, 0, 1, 0, 41));
    await w.tick();
    assert.deepStrictEqual([(await garden(w)).fireworks, await pose()], [null, 'lantern'], 'they are over, and it is up with them');
    w.to(Date.UTC(2027, 0, 1, 1, 30));
    await w.tick();
    assert.strictEqual(await pose(), 'asleep');
  } finally { await w.close(); }
  // On any other evening it is in bed by then, and on this one too when its person has been away for days.
  for (const [start, away] of [[Date.UTC(2026, 11, 29, 18, 30), 0], [Date.UTC(2026, 11, 31, 18, 30), 4 * DAY]]) {
    const o = await timed({ dataDir: family(2, Date.UTC(2026, 5, 3, 12), (s) => { s.rest.seenAt = start - away; }), start });
    try {
      if (!away) await look(o);
      o.to(start + 5 * HOUR + 20 * MIN);
      await o.tick();
      assert.strictEqual((await o.call('GET', '/v1/buddy')).body.buddy.mood.pose, 'asleep', `${new Date(start).toISOString()} ${away}`);
    } finally { await o.close(); }
  }
});

test('no fireworks come before a prompt that waits or a server that is down, and nobody remembers any they were not shown', async () => {
  const start = Date.UTC(2026, 11, 31, 23, 40);
  const at = async (change, more) => {
    const w = await timed({ dataDir: family(2, Date.UTC(2026, 5, 3, 12), (s) => { s.rest.seenAt = start - 10 * MIN; }), start, ...more });
    try {
      await look(w);
      w.go(25);
      change(w);
      await look(w); await w.tick();
      w.go(1); change(w); await look(w); await w.tick();
      return [(await w.call('GET', '/v1/buddy')).body.buddy.mood.pose, memory(w).filter((m) => m.includes('fireworks')).length];
    } finally { await w.close(); }
  };
  const waits = (w) => w.look({ name: 'a', state: 'attention', stateSince: Math.floor((start - 20 * MIN) / 1000) });
  // Those over a prompt that waits are in the garden all the same; over a server that is down there are none.
  assert.deepStrictEqual([await at(() => { }), await at(waits), await at((w) => w.hub.noteEvent('server.outage'))], [['glad', 1], ['waiting', 1], ['huddled', 0]]);
  // Nor are there any in fog, or over a server at its limit: it is not glad of what nobody is shown.
  for (const host of [{ load: null, space: 'short' }, { load: 'strained', space: null }]) {
    const [pose, seen] = await at(() => { }, { readHost: async () => host });
    assert.deepStrictEqual([pose === 'glad', seen], [false, 0], JSON.stringify(host));
  }
});

test('over a storm there are no fireworks, and the feasts of the United States are only there', async () => {
  const start = Date.UTC(2027, 6, 5, 3, 30);
  for (const [tz, name, lit] of [['America/Denver', 'the Fourth of July', true], ['America/Toronto', null, false]]) {
    const w = await timed({ dataDir: family(2, Date.UTC(2026, 5, 3, 12), (s) => { s.settings.tz = tz; }), start });
    try {
      await look(w);
      const g = await garden(w);
      assert.deepStrictEqual([g.today.name, !!g.fireworks], [name, lit], tz);
      assert.strictEqual(w.hub.noteEvent('server.outage'), true);
      assert.strictEqual((await garden(w)).fireworks, null);
    } finally { await w.close(); }
  }
});

test('it is told what day it is, and never which model is at work', async () => {
  const w = await timed({ dataDir: family(2, Date.UTC(2025, 11, 24, 12)), start: Date.UTC(2026, 11, 24, 12), readPlan: () => plan(30, 40) });
  try {
    await look(w);
    await w.tick();
    const told = await w.told();
    assert.match(told, /^Today is Christmas Eve\.$/m);
    assert.match(told, /^One year ago today my family and my person met\.$/m);
    w.to(Date.UTC(2026, 11, 28, 12));
    await look(w);
    assert.doesNotMatch(await w.told(), /Christmas|ago today/);
  } finally { await w.close(); }
  const at = Date.UTC(2026, 11, 21, 18);
  const snap = F.summarize([{ kind: 'model.running', at, model: 'opus', effort: 'max', fast: true }, { kind: 'day.special', at, name: 'the longest night of the year', years: 0 }], at);
  assert.deepStrictEqual(snap.model, { model: 'opus', effort: 'max', fast: true }, 'what it wears still goes by that');
  const lines = WORLD.nowLines(WORLD.nowOf({ season: 'winter', hour: 18 }), snap).join('\n');
  assert.doesNotMatch(lines, /opus|model|effort|fast mode/i);
  assert.match(lines, /^Tonight is the longest night of the year\.$/m);
  for (const bad of [{ name: 'my birthday', years: 0 }, { name: 'Easter Sunday', years: -1 }, { name: 'Easter Sunday' }]) assert.strictEqual(F.validateEvent({ kind: 'day.special', at, ...bad }).ok, false, JSON.stringify(bad));
});

test('a special day has a flower of its own, its name in the garden, and is thought over as what it was', async () => {
  const thoughts = { ok: true, usage: USAGE, thoughts: { diary: 'Christmas!', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null } };
  const w = await timed({ dataDir: family(2, Date.UTC(2025, 11, 25, 12)), start: Date.UTC(2026, 11, 25, 12), readPlan: () => plan(30, 40), talker: fakeTalker(Array(8).fill(thoughts)) });
  try {
    await look(w);
    await w.tick();
    w.to(Date.UTC(2026, 11, 25, 22));
    await w.tick();
    const day = w.talker.calls.find((c) => c.task === 'day');
    const { day: told } = MIND.promptLines(day.day);
    assert.deepStrictEqual(told.slice(0, 3), ['It was Friday, a day to remember.', 'It was Christmas Day.', 'One year before, my family and my person had met on that day.']);
    for (const d of [26, 27, 28]) { w.to(Date.UTC(2026, 11, d, 12)); await look(w); await w.tick(); }
    const days = Object.fromEntries((await garden(w)).days.map((d) => [d.day, [d.kind, d.name, d.years]]));
    assert.deepStrictEqual(days, { '2026-12-25': ['special', 'Christmas Day', 1], '2026-12-26': ['quiet', undefined, undefined], '2026-12-27': ['quiet', undefined, undefined], '2026-12-28': [null, undefined, undefined] });
  } finally { await w.close(); }
});

test('a state from before all that is read as it is, and one with nonsense in it is made whole', async () => {
  const at = Date.UTC(2026, 5, 3, 12);
  const old = JSON.parse(fs.readFileSync(path.join(family(2, at), 'buddy', 'state.json'), 'utf8'));
  delete old.feasts;
  delete old.dressedAt;
  const repairs = [];
  const s = S.normalize(old, { now: at + 40 * DAY, repairs });
  assert.deepStrictEqual([s.feasts, s.dressedAt, repairs], [{ cake: 0, cakeAt: 0, lanterns: null, fireworks: null }, 0, []]);
  const bad = S.normalize({ ...old, feasts: { cake: -1, cakeAt: 'x', lanterns: 'soon', fireworks: '2026-12-31', more: 1 }, dressedAt: null }, { now: at + 40 * DAY, repairs: [] });
  assert.deepStrictEqual([bad.feasts, bad.dressedAt], [{ cake: 0, cakeAt: 0, lanterns: null, fireworks: '2026-12-31' }, 0]);
});

test('the routes take only what they are there for', async () => {
  const w = await setup({ start: Date.UTC(2026, 11, 21, 18) });
  try {
    assert.deepStrictEqual([(await w.call('GET', '/v1/garden/cake/had')).status, (await w.call('GET', '/v1/garden/lanterns/lit')).status], [405, 405]);
    // Nothing has hatched, and there is nobody who could light them.
    assert.deepStrictEqual([(await w.call('POST', '/v1/garden/lanterns/lit')).body, (await w.call('POST', '/v1/garden/cake/had')).body], [{ lights: false }, { cake: null }]);
    const v = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([v.hatched, v.waits, (await garden(w)).today], [false, null, { name: 'the longest night of the year', years: 0 }]);
  } finally { await w.close(); }
});
