'use strict';
// The hub end to end, in process: its routes behind a plain HTTP server, a fake
// talker, a scratch data folder. Asleep before the hatch, speaking at moments
// after it, treats that become works in the garden, and a state that survives a
// restart and is never replaced because one file is damaged.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const http = require('node:http');
const { execFileSync } = require('node:child_process');
const { withBuddy, floorsFor, SHELL_FOR_MS } = require('../lib/buddy/hub');
const FR = require('../lib/buddy/frames');
const G = require('../lib/buddy/genome');
const S = require('../lib/buddy/state');
const MIND = require('../lib/buddy/mind');
const { KEEP: DAYS_KEPT } = require('../lib/buddy/days');
const { awaySheet } = require('../lib/buddy/things');

const { T0, USAGE, MIN, DAY, NEXT_DAY, SLOW_DISK_MS, GROWN, scratch, seeded, listing, file, fakeTalker, setup, timed, until, plan } = require('./fixtures/buddy-rig');
/** In the south, and with the clock of UTC all year; and in the north. */
const JAMESTOWN = { name: 'Jamestown', area: null, country: null, north: -15.93, east: -5.72, tz: 'Atlantic/St_Helena' };
const CAPE_TOWN = { name: 'Cape Town', area: 'Western Cape', country: 'South Africa', north: -33.93, east: 18.42, tz: 'Africa/Johannesburg' };
const OSLO = { name: 'Oslo', area: 'Oslo', country: 'Norway', north: 59.91, east: 10.75, tz: 'Europe/Oslo' };

/** The rooms of the houses at home: those of the shelters on its trips are always there. */
const houses = ({ rooms }) => Object.fromEntries(Object.entries(rooms).filter(([name]) => !['tent', 'cabin', 'hut'].includes(name)));

test('asleep before the hatch: nothing sampled, nothing said, nothing added to the watch', async () => {
  const w = await setup();
  try {
    const v = await w.call('GET', '/v1/buddy?client=desktop');
    assert.deepStrictEqual([v.status, v.body.hatched, v.body.canHatch, v.body.buddy], [200, false, true, null]);
    await w.hub.tick();
    assert.deepStrictEqual(w.looks, [], 'no session look before a buddy exists');
    assert.strictEqual(w.talker.calls.length, 0);
    assert.strictEqual(w.hub.watchField(), null);
    const d = { hash: 'abc', sessions: {} };
    assert.strictEqual(w.hub.withBuddy(d), d, 'the digest is untouched');
    assert.strictEqual(w.hub.noteEvent('server.outage'), false);
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    const onDisk = JSON.parse(fs.readFileSync(path.join(w.dataDir, 'buddy', 'state.json'), 'utf8'));
    assert.match(onDisk.seed, /^[0-9a-f]{64}$/, 'the seed is made and kept at the first start');
  } finally { await w.close(); }
});

test('hatch, first words at the next tick, and the watch hears of the new line', async () => {
  const w = await setup();
  try {
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'tv' })).status, 400);
    const h = await w.call('POST', '/v1/buddy/hatch', { client: 'android' });
    assert.strictEqual(h.status, 200);
    assert.strictEqual(h.body.buddy.generation, 1);
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 409);
    const before = withBuddy({ hash: 'abc' }, w.hub.watchField());
    await w.hub.tick();
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, 1);
    assert.strictEqual(w.talker.calls[0].task, 'line');
    assert.strictEqual(w.talker.calls[0].route, 'plan');
    assert.match(w.talker.calls[0].soul, /^# /, 'the soul goes to the model');
    const v = await w.call('GET', '/v1/buddy');
    assert.deepStrictEqual(v.body.lines.map((l) => l.text), ['Line 1.']);
    const field = w.hub.watchField();
    assert.deepStrictEqual([field.line.seq, field.name], [1, h.body.buddy.name]);
    assert.notStrictEqual(w.hub.withBuddy({ hash: 'abc' }).hash, before.hash, 'a new line wakes a watcher');
    await w.hub.tick();
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, 1, 'first words only once');
    assert.ok(w.looks.length >= 1, 'it looks at the sessions once it is alive');
  } finally { await w.close(); }
});

test('hatched in the middle of the night, it is up with whoever is there, and sleeps an hour after they have gone', async () => {
  const w = await timed({ start: Date.UTC(2026, 11, 22, 2, 0) });
  const look = async () => { const { body } = await w.call('GET', '/v1/buddy?client=android'); await w.tick(); return body.buddy.mood; };
  try {
    const h = await w.call('POST', '/v1/buddy/hatch', { client: 'android' });
    assert.deepStrictEqual([h.body.buddy.mood.pose, h.body.buddy.mood.stroll], ['lantern', true]);
    await w.tick();
    assert.strictEqual(w.talker.calls.length, 1, 'it says hello');
    for (let i = 0; i < 10; i++) { w.go(4); assert.strictEqual((await look()).pose, 'lantern', 'they are there still'); }
    w.go(59); await w.tick();
    assert.strictEqual(w.hub.watchField().pose, 'lantern');
    w.go(1); await w.tick();
    assert.strictEqual(w.hub.watchField().pose, 'asleep');
  } finally { await w.close(); }
});

test('before the hatch there is an egg to show, and it hatches into the buddy the server then has', async () => {
  const w = await setup();
  try {
    const { sheets } = (await w.call('GET', '/v1/buddy')).body;
    assert.strictEqual(sheets.buddy, null);
    assert.match(sheets.egg, /^[0-9a-f]{16}$/);
    assert.deepStrictEqual(await w.call('GET', '/v1/buddy/sheet'), { status: 404, body: { error: 'no buddy has hatched yet' } });
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=nest')).status, 400);
    assert.strictEqual((await w.call('POST', '/v1/buddy/sheet', {})).status, 405);
    const egg = (await w.call('GET', '/v1/buddy/sheet?of=egg')).body;
    assert.strictEqual(egg.key, sheets.egg);
    assert.deepStrictEqual(Object.keys(egg.clips), ['waiting', 'hatching']);
    assert.strictEqual(w.hub.state().hatch, null, 'looking does not hatch it');
    assert.deepStrictEqual(w.looks, [], 'nor wake anything');

    const h = (await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).body;
    assert.strictEqual(h.sheets.egg, null);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=egg')).status, 404);
    const last = egg.clips.hatching.at(-1)[0];
    const born = FR.still(S.living(w.hub.state()).genome, { stage: 'hatchling', mood: 'refreshed', shell: true });
    assert.deepStrictEqual(egg.frames[last], born.rows);
  } finally { await w.close(); }
});

test('whoever waits is on its sign as soon as a digest has them', async () => {
  const w = await setup();
  const rows = (...waiting) => ['a', 'b', 'c'].map((name) => ({ name, state: waiting.includes(name) ? 'attention' : 'idle', stateSince: Math.floor(T0 / 1000) }));
  const sign = async () => (await w.call('GET', '/v1/buddy')).body.buddy.mood.sign;
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.hub.observeSessions(rows('a')); assert.strictEqual(await sign(), 1);
    // The daemon's own look at them comes some seconds later.
    w.hub.withBuddy({ hash: 'abc' }, rows('a', 'b')); assert.strictEqual(await sign(), 2);
    w.hub.withBuddy({ hash: 'abc' }, rows('b')); assert.strictEqual(await sign(), 1);
    w.hub.withBuddy({ hash: 'abc' }, rows()); assert.strictEqual(await sign(), null);
    await w.hub.settle();
  } finally { await w.close(); }
});

test('its sheet has a key, the same until what it shows changes', async () => {
  const w = await setup();
  const seen = async () => {
    const view = (await w.call('GET', '/v1/buddy')).body;
    const sheet = (await w.call('GET', '/v1/buddy/sheet')).body;
    assert.strictEqual(sheet.key, view.sheets.buddy);
    assert.deepStrictEqual(Object.keys(sheet.clips), ['now', 'walk', 'petted', 'poked']);
    return sheet;
  };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const first = await seen();
    assert.deepStrictEqual(await seen(), first);
    assert.strictEqual(w.hub.watchField().sheet, first.key, 'the watch names it too');
    const digest = { hash: 'abc' };
    const quiet = w.hub.withBuddy(digest).hash;

    w.hub.observeSessions([{ name: 'a', state: 'attention', stateSince: Math.floor(T0 / 1000) }]);
    const waiting = await seen();
    assert.notStrictEqual(waiting.key, first.key);
    await w.hub.tick();
    assert.strictEqual(w.hub.watchField().sheet, waiting.key);
    assert.strictEqual(w.hub.withBuddy(digest).hash, quiet, 'a new pose alone wakes nobody');
    await w.hub.settle();

    // The first day it wears the top of its shell; it is still a hatchling when that goes.
    const drawnNow = async (shell) => {
      const { buddy } = (await w.call('GET', '/v1/buddy')).body;
      assert.strictEqual(buddy.stage, 'hatchling');
      return FR.buddySheet(S.living(w.hub.state()).genome, { ...buddy.mood, stage: buddy.stage, dressed: buddy.dressed, shell }).frames;
    };
    w.at(T0 + SHELL_FOR_MS - 1);
    assert.deepStrictEqual((await seen()).frames, await drawnNow(true));
    w.at(T0 + SHELL_FOR_MS);
    assert.deepStrictEqual((await seen()).frames, await drawnNow(false));
    assert.notDeepStrictEqual(await drawnNow(true), await drawnNow(false));
  } finally { await w.close(); }
});

test('it looks over an edge in the same look as it stands in, under a key of its own', async () => {
  const w = await setup();
  try {
    assert.strictEqual((await w.call('GET', '/v1/buddy')).body.sheets.peek, null);
    assert.deepStrictEqual(await w.call('GET', '/v1/buddy/sheet?of=peek'), { status: 404, body: { error: 'there is no buddy to look over an edge' } });
    await w.call('POST', '/v1/buddy/hatch', { client: 'android' });
    const seen = async () => {
      const { buddy, sheets } = (await w.call('GET', '/v1/buddy')).body;
      const peek = (await w.call('GET', '/v1/buddy/sheet?of=peek')).body;
      assert.strictEqual(peek.key, sheets.peek);
      assert.notStrictEqual(peek.key, sheets.buddy);
      const { key, ...sheet } = peek;
      assert.deepStrictEqual(sheet, FR.peekSheet(S.living(w.hub.state()).genome, { ...buddy.mood, stage: buddy.stage, dressed: buddy.dressed, shell: true }));
      return key;
    };
    const calm = await seen();
    assert.strictEqual(await seen(), calm);
    w.hub.observeSessions([{ name: 'a', state: 'attention', stateSince: Math.floor(T0 / 1000) }]);
    assert.notStrictEqual(await seen(), calm, 'its sign is up there too');
    await w.hub.settle();
  } finally { await w.close(); }
});

test('its meadow is there before it is, green by day, dark at night, and dark as soon as it sleeps', async () => {
  // No special day: those have a meadow of their own. An evening on which Huginn stays away: with it the dark comes early. And one moon from the first hour to the last.
  const w = await timed({ start: Date.UTC(2026, 11, 8, 10) });
  const seen = async (of = '') => {
    const { sheets } = (await w.call('GET', `/v1/buddy${of}`)).body;
    const { status, body } = await w.call('GET', '/v1/buddy/sheet?of=meadow');
    assert.deepStrictEqual([status, body.key], [200, sheets.meadow]);
    return body;
  };
  try {
    const day = await seen();
    assert.strictEqual(day.night, false);
    assert.strictEqual((await seen()).key, day.key);
    w.at(Date.UTC(2026, 11, 8, 1, 0));
    const dark = await seen();
    assert.strictEqual(dark.night, true);
    assert.notStrictEqual(dark.key, day.key);

    // One that hatches at night is up to say hello. It is dark out all the same.
    const h = (await w.call('POST', '/v1/buddy/hatch', { client: 'android' })).body;
    assert.notStrictEqual(h.buddy.mood.pose, 'asleep');
    const at = { night: await seen() };
    assert.deepStrictEqual([at.night.night, at.night.key === dark.key], [true, false], 'there is a flower for that day');
    w.at(Date.UTC(2026, 11, 8, 12, 0));
    at.day = await seen();
    assert.strictEqual(at.day.night, false);
    // An hour after they have gone it is in its bed: in the evening, and not before.
    w.at(Date.UTC(2026, 11, 8, 18, 0)); await seen('?client=android');
    w.go(119);
    assert.strictEqual((await seen()).key, at.day.key);
    w.at(Date.UTC(2026, 11, 8, 21, 0));
    assert.strictEqual((await seen()).key, at.night.key);
    // They come back in the evening and stay: it gets up, and the sun does not.
    w.to(Date.UTC(2026, 11, 8, 21, 30)); await w.tick(); await seen('?client=android');
    for (const minutes of [3, 3, 3]) { w.go(minutes); await seen('?client=android'); await w.tick(); }
    assert.deepStrictEqual([w.hub.watchField().pose, (await seen('?client=android')).key], ['glad', at.night.key]);
    w.go(30); await w.tick();
    assert.strictEqual(w.hub.watchField().pose, 'lantern');
    await w.hub.settle();
  } finally { await w.close(); }
});

test('the family has one name through every generation, and another server\'s another', async () => {
  const names = [];
  for (let server = 0; server < 2; server++) {
    const w = await setup({ talker: fakeTalker([{ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }]) });
    try {
      const family = async () => (await w.call('GET', '/v1/buddy')).body.family;
      const egg = await family();
      assert.match(egg, /^[0-9a-f]{12}$/);
      assert.ok(!w.hub.state().seed.includes(egg), 'and it is no part of the seed');
      await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
      assert.strictEqual(await family(), egg);
      await w.tickAt(T0);
      w.at(NEXT_DAY);
      assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).body.buddy.generation, 2);
      assert.strictEqual(await family(), egg);
      names.push(egg);
    } finally { await w.close(); }
  }
  assert.notStrictEqual(names[0], names[1]);
});

test('an elder\'s egg is its child\'s, and has a sheet of its own while it waits', async () => {
  // One very long turn fills its book.
  const w = await setup({ talker: fakeTalker([{ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }]) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.hub.tick();
    await w.hub.settle();
    const v = (await w.call('GET', '/v1/buddy')).body;
    const { laidAt } = w.hub.state().egg;
    assert.deepStrictEqual([v.buddy.stage, v.canHatch, v.egg], ['elder', false, { laidAt, hatchesAt: laidAt + S.EGG_RESTS_MS }]);
    assert.ok(v.sheets.buddy && v.sheets.egg);
    const egg = (await w.call('GET', '/v1/buddy/sheet?of=egg')).body;
    const child = G.childGenome(S.living(w.hub.state()).genome);
    assert.deepStrictEqual(egg.frames, FR.eggSheet(child).frames);
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/hatch', { client: 'android' }), { status: 409, body: { error: 'the egg is still resting' } });
    const resting = withBuddy({ hash: 'x' }, w.hub.watchField());
    await w.tickAt(NEXT_DAY);
    const ready = withBuddy({ hash: 'x' }, w.hub.watchField());
    assert.deepStrictEqual([resting.buddy.canHatch, ready.buddy.canHatch], [false, true]);
    // The watch says when it is time, also when nothing else is new.
    assert.notStrictEqual(withBuddy({ hash: 'x' }, { ...ready.buddy, canHatch: false }).hash, ready.hash);
    const next = (await w.call('POST', '/v1/buddy/hatch', { client: 'android' })).body;
    assert.deepStrictEqual([next.buddy.name, next.buddy.generation, next.sheets.egg], [child.name, 2, null]);
  } finally { await w.close(); }
});

test('pets and pokes: every pet counts, a poke is answered at most once a minute', async () => {
  const w = await setup();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.call('POST', '/v1/buddy/pet');
    await w.call('POST', '/v1/buddy/pet');
    assert.strictEqual(w.hub.state().touch.pets, 2);
    const p1 = await w.call('POST', '/v1/buddy/poke');
    assert.strictEqual(p1.body.speaking, true);
    await w.hub.settle();
    w.at(T0 + 30_000);
    const p2 = await w.call('POST', '/v1/buddy/poke');
    assert.strictEqual(p2.body.speaking, false);
    const lines = w.hub.state().talk.lines;
    assert.deepStrictEqual(lines.map((l) => l.why), ['poked']);
    assert.strictEqual(w.hub.state().talk.lastUnpromptedAt, 0, 'an answer to a poke is not a line it started');
  } finally { await w.close(); }
});

test('it does not say nearly the same as it has just said, and says it again when other things have been said since', async () => {
  const w = await setup();
  const says = ['Hey! That tickles my left ear.', 'Hey, that tickles my ear!', 'Do you hear the rain on the roof?', 'Hm?', 'Hm?', 'The ducks are late today.', 'I want soup now.', 'My lantern needs oil.', 'There is a snail on the bridge.',
    'Look, a feather!', 'I think that it smells of snow.', 'Hey, that tickles my ear!'];
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const seq = w.hub.state().talk.seq;
    for (const [n, text] of says.entries()) {
      w.at(T0 + (n + 1) * 61_000);
      w.talker.next.push({ ok: true, text, usage: { inputTokens: 10, outputTokens: 5 } });
      assert.strictEqual((await w.call('POST', '/v1/buddy/poke')).body.speaking, true);
      await w.hub.settle();
    }
    assert.deepStrictEqual(w.hub.state().talk.lines.filter((l) => l.seq > seq).map((l) => l.text), says.filter((_, n) => n !== 1));
  } finally { await w.close(); }
});

test('hushed, it says nothing by itself', async () => {
  const w = await setup();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.strictEqual((await w.call('POST', '/v1/buddy/hush', { minutes: 5000 })).status, 400);
    const h = await w.call('POST', '/v1/buddy/hush', { minutes: 60 });
    assert.strictEqual(h.body.hush.until, T0 + 3600_000);
    await w.hub.tick();
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, 0);
    w.at(T0 + 61 * 60_000);
    await w.hub.tick();
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, 1);
  } finally { await w.close(); }
});

test('a treat: a warning first, then a work in the garden, and a little more life', async () => {
  const work = { kind: 'text', title: 'Puddles', body: 'One puddle, then two.', building: 'library', size: 'meal' };
  const w = await setup({
    talker: fakeTalker([{ ok: true, text: 'Hi.', usage: USAGE }, { ok: true, work, usage: { inputTokens: 3000, outputTokens: 900, thinkingTokens: 200 } }]),
    readPlan: () => ({ limits: [{ kind: 'session', percent: 70 }] }),
  });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.hub.tick();
    await w.hub.settle();
    const pagesBefore = S.living(w.hub.state()).book.pages;
    const ask = await w.call('POST', '/v1/buddy/treat', { size: 'meal' });
    assert.deepStrictEqual(ask.body, { needsConfirm: true, warning: 'This meal uses Sonnet time from the account you are signed in with (30% of its five-hour room is left).' });
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'banquet' })).status, 400);
    const go = await w.call('POST', '/v1/buddy/treat', { size: 'meal', confirm: true });
    assert.deepStrictEqual([go.status, go.body.treat.state], [202, 'cooking']);
    await w.hub.settle();
    const t = w.hub.state().treat.current;
    assert.deepStrictEqual([t.state, t.work.id, t.work.building], ['done', 'w1', 'library']);
    assert.ok(S.living(w.hub.state()).book.pages > pagesBefore);
    assert.strictEqual(w.talker.calls[1].task, 'treat:meal');
    const g = await w.call('GET', '/v1/garden');
    assert.deepStrictEqual(g.body.buildings.library, { works: 1, floors: 1 });
    assert.deepStrictEqual(g.body.buildings['art-museum'], { works: 0, floors: 0 });
    assert.deepStrictEqual(Object.keys(g.body.works[0]).sort(), ['at', 'building', 'generation', 'id', 'kind', 'maker', 'size', 'title']);
    const one = await w.call('GET', '/v1/garden/works/w1');
    assert.strictEqual(one.body.work.body, 'One puddle, then two.');
    assert.strictEqual((await w.call('GET', '/v1/garden/works/w9')).status, 404);
    assert.match(S.living(w.hub.state()).memory.join(' '), /I made a text called Puddles/);
  } finally { await w.close(); }
});

test('the garden: a house with its first work, an elder once the egg has hatched, and a picture of each', async () => {
  const work = (title) => ({ kind: 'painting', title, palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum', size: 'snack' });
  const w = await setup({
    talker: fakeTalker([{ ok: true, text: 'Hi.', usage: USAGE }, { ok: true, work: work('Pears'), usage: USAGE }, { ok: true, work: work('More pears'), usage: { inputTokens: 5_000_000, outputTokens: 0 } }]),
  });
  const seen = async () => (await w.call('GET', '/v1/garden')).body;
  const picture = async (q, status = 200) => { const r = await w.call('GET', `/v1/buddy/sheet?of=${q}`); assert.strictEqual(r.status, status, q); return r.body; };
  const treat = async () => { assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true })).status, 202); await w.hub.settle(); };
  try {
    // It is there before anybody has hatched, like the meadow.
    const first = await seen();
    assert.deepStrictEqual([first.sheets.elders, houses(first), first.family], [{}, {}, []]);
    const empty = await picture('garden');
    const there = (p) => p.places.filter((q) => q.of !== 'shelter').map((q) => q.house || q.build || q.of);
    assert.deepStrictEqual([empty.key, there(empty)], [first.sheets.garden, ['silo']]);
    for (const q of ['elder', 'elder&generation=1', 'elder&generation=constructor', 'room', 'room&house=art-museum', 'room&house=__proto__&part=0']) await picture(q, 404);
    await picture('cellar', 400);

    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    await treat();
    const one = await seen();
    assert.notStrictEqual(one.sheets.garden, first.sheets.garden);
    const land = await picture('garden');
    assert.deepStrictEqual(there(land), ['silo', 'art-museum', 'tree', 'flower']);
    const museum = one.rooms['art-museum'];
    assert.deepStrictEqual([Object.keys(houses(one)), museum.wide, museum.newest, museum.end, museum.parts.length], [['art-museum'], 144, 72, 576, 4]);
    const part = await picture('room&house=art-museum&part=0');
    const { name } = one.family[0];
    assert.deepStrictEqual([part.key, part.places.map((q) => [q.of, q.id, q.title, q.maker])], [museum.parts[0], [['work', 'w1', 'Pears', name]]]);
    assert.strictEqual((await picture('room&house=art-museum')).key, museum.parts[0]);
    assert.deepStrictEqual((await picture('room&house=art-museum&part=3')).places, []);
    for (const n of ['4', '-1', 'x', '1.5']) await picture(`room&house=art-museum&part=${n}`, 404);

    // The next one hangs beside it, and its maker's life is full.
    await treat();
    const two = await seen();
    assert.notStrictEqual(two.rooms['art-museum'].parts[0], museum.parts[0]);
    assert.deepStrictEqual(two.rooms['art-museum'].parts.slice(1), museum.parts.slice(1));
    // It has grown, and there are flags up: only the house is as it was.
    const museumIn = (p) => { const q = p.places.find((o) => o.of === 'house'); return p.rows.slice(q.y, q.y + q.tall).map((row) => [...row.slice(q.x, q.x + q.wide)].map((c) => p.palette[c])); };
    assert.deepStrictEqual(museumIn(await picture('garden')), museumIn(land), 'two are no more than one from outside');
    const works = await Promise.all(['w1', 'w2'].map(async (id) => (await w.call('GET', `/v1/garden/works/${id}`)).body));
    assert.deepStrictEqual(works.map((v) => [v.before, v.work.title, v.after, v.part]), [[null, 'Pears', 'w2', 0], ['w1', 'More pears', null, 0]]);

    w.at(NEXT_DAY);
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    const old = await seen();
    assert.deepStrictEqual(old.family.map((m) => [m.generation, m.living, m.works]), [[1, false, 2], [2, true, 0]]);
    assert.deepStrictEqual(Object.keys(old.sheets.elders), ['1']);
    const elder = await picture('elder&generation=1');
    assert.deepStrictEqual([elder.key, elder.size, Object.keys(elder.clips)], [old.sheets.elders[1], 32, ['now', 'petted']]);
    await picture('elder&generation=2', 404);
    assert.ok((await picture('garden')).places.some((q) => q.of === 'elder' && q.generation === 1));

    // At night all outside is dark and asleep, and behind the doors there is lamplight.
    w.at(Date.UTC(2026, 11, 24, 1, 0));
    const night = await seen();
    assert.notStrictEqual(night.sheets.garden, old.sheets.garden);
    assert.notStrictEqual(night.sheets.elders[1], old.sheets.elders[1]);
    night.rooms['art-museum'].parts.forEach((key, i) => assert.notStrictEqual(key, old.rooms['art-museum'].parts[i], `part ${i}`));
    assert.strictEqual((await picture('room&house=art-museum')).key, night.rooms['art-museum'].parts[0]);
    assert.strictEqual((await picture('garden')).night, true);
    await w.hub.settle();
  } finally { await w.close(); }
});

test('the eldest of many works hang in the attic, which is a room of its own', async () => {
  const dataDir = scratch();
  const works = Array.from({ length: 40 }, (_, i) => ({ id: `w${i + 1}`, at: T0 + i, generation: 1, maker: 'Veneiu', kind: 'painting', title: `Pears ${i + 1}`, palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum', size: 'snack' }));
  const w0 = await setup({ dataDir });
  try { await w0.call('POST', '/v1/buddy/hatch', { client: 'desktop' }); } finally { await w0.close(); }
  for (const f of ['works.json', 'works.backup.json']) fs.writeFileSync(file(dataDir, f), JSON.stringify({ v: 1, seq: 40, works }));
  const w = await setup({ dataDir });
  const part = async (house, n, status = 200) => { const r = await w.call('GET', `/v1/buddy/sheet?of=room&house=${house}&part=${n}`); assert.strictEqual(r.status, status, `${house} ${n}`); return r.body; };
  const ids = (p) => p.places.map((q) => q.id || `${q.of} to ${q.house}`);
  try {
    const rooms = houses((await w.call('GET', '/v1/garden')).body);
    assert.deepStrictEqual(Object.entries(rooms).map(([name, r]) => [name, r.from, r.parts.length]), [['art-museum', 0, 10], ['art-museum-attic', 0, 6]]);
    for (const [name, r] of Object.entries(rooms)) for (const n of [0, 1, r.parts.length - 1]) assert.strictEqual((await part(name, n)).key, r.parts[n], `${name} ${n}`);
    assert.deepStrictEqual([ids(await part('art-museum', 0)), ids(await part('art-museum', 1))], [['ladder to art-museum-attic'], ['w7', 'w8', 'w9', 'w10', 'w11', 'w12']]);
    assert.deepStrictEqual([ids(await part('art-museum-attic', 0)), ids(await part('art-museum-attic', 1))], [['w1', 'w2', 'w3', 'w4', 'w5', 'w6'], ['ladder to art-museum']]);
    for (const name of ['library-attic', '-attic', 'art-museum-attic-attic', '__proto__-attic']) await part(name, 0, 404);
    await part('art-museum-attic', 6, 404);
    // A work says which room it is in. What comes after it may be downstairs.
    const at = async (id) => { const { room, part: n, after, before } = (await w.call('GET', `/v1/garden/works/${id}`)).body; return [room, n, before, after]; };
    assert.deepStrictEqual(await at('w6'), ['art-museum-attic', 0, 'w5', 'w7']);
    assert.deepStrictEqual(await at('w7'), ['art-museum', 1, 'w6', 'w8']);
    assert.deepStrictEqual(await at('w40'), ['art-museum', 6, 'w39', null]);
    // By night each part is another picture, and what hangs there is where it was.
    w.at(Date.UTC(2026, 11, 23, 1, 0));
    const night = houses((await w.call('GET', '/v1/garden')).body);
    for (const [name, r] of Object.entries(rooms)) {
      assert.deepStrictEqual({ ...night[name], parts: 0 }, { ...r, parts: 0 }, name);
      r.parts.forEach((key, i) => assert.notStrictEqual(night[name].parts[i], key, `${name} ${i}`));
    }
    assert.deepStrictEqual([(await part('art-museum-attic', 1)).key, ids(await part('art-museum-attic', 0))], [night['art-museum-attic'].parts[1], ['w1', 'w2', 'w3', 'w4', 'w5', 'w6']]);
  } finally { await w.close(); }
});

test('a part of a room keeps its number, however many of the walls before it have gone up into the attic', async () => {
  const work = (kind, building) => (_, i) => ({
    id: `w${i + 1}`, at: T0 + i, generation: 1, maker: 'Veneiu', title: `Work ${i + 1}`, building, size: 'snack', kind,
    ...(kind === 'painting' ? { palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101') } : { scene: 'sea', tale: 'It was windy.' }),
  });
  for (const [many, kind, house, from] of [[42, 'painting', 'art-museum', 0], [43, 'painting', 'art-museum', 1], [61, 'painting', 'art-museum', 4], [58, 'postcard', 'travel-museum', 3]]) {
    const dataDir = scratch();
    const w0 = await setup({ dataDir });
    try { await w0.call('POST', '/v1/buddy/hatch', { client: 'desktop' }); } finally { await w0.close(); }
    for (const f of ['works.json', 'works.backup.json']) fs.writeFileSync(file(dataDir, f), JSON.stringify({ v: 1, seq: many, works: Array.from({ length: many }, work(kind, house)) }));
    const w = await setup({ dataDir });
    const part = (name, n) => w.call('GET', `/v1/buddy/sheet?of=room&house=${name}&part=${n}`);
    try {
      const { rooms } = (await w.call('GET', '/v1/garden')).body;
      assert.strictEqual(rooms[house].from, from, `${many} in the ${house}`);
      for (const [name, r] of Object.entries(rooms)) {
        for (const i of r.parts.keys()) assert.strictEqual((await part(name, r.from + i)).body.key, r.parts[i], `${many}: part ${i} of ${name}`);
        assert.deepStrictEqual([(await part(name, r.from - 1)).status, (await part(name, r.from + r.parts.length)).status], [404, 404]);
      }
      for (const n of [1, Math.floor(many / 2), many]) {
        const { room, part: at } = (await w.call('GET', `/v1/garden/works/w${n}`)).body;
        assert.ok((await part(room, at)).body.places.some((p) => p.id === `w${n}`), `${many}: work ${n} is in part ${at} of ${room}`);
      }
    } finally { await w.close(); }
  }
});

test('something new is carried to its house, and its person sees it there', async () => {
  const made = [
    { kind: 'painting', title: 'Pears', palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum' },
    { kind: 'postcard', title: 'The bay', scene: 'sea', tale: 'It was windy.', building: 'travel-museum' },
  ];
  const w = await setup({ talker: fakeTalker(made.map((x) => ({ ok: true, work: { ...x, size: 'snack' }, usage: USAGE }))) });
  const news = async () => (await w.call('GET', '/v1/garden')).body.news;
  const say = (id, what, method = 'POST') => w.call(method, `/v1/garden/works/${id}/${what}`);
  try {
    assert.deepStrictEqual(await news(), []);
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let i = 0; i < 2; i++) { await w.call('POST', '/v1/buddy/treat', { size: 'snack' }); await w.hub.settle(); }
    const both = [{ id: 'w1', building: 'art-museum', carried: false }, { id: 'w2', building: 'travel-museum', carried: false }];
    assert.deepStrictEqual(await news(), both);

    // Each house there is says where its door is, and there is a flag, and a picture of what goes in there.
    const garden = (await w.call('GET', '/v1/garden')).body;
    const land = (await w.call('GET', '/v1/buddy/sheet?of=garden')).body;
    assert.ok(land.places.filter((q) => q.of === 'house').every((q) => q.door.length === 2 && q.flag.length === 2));
    const flag = (await w.call('GET', '/v1/buddy/sheet?of=flag')).body;
    assert.deepStrictEqual([flag.key, Object.keys(flag.clips), flag.foot.length], [garden.sheets.flag, ['now', 'up'], 2]);
    const [pears, bay] = await Promise.all(['w1', 'w2'].map(async (id) => (await w.call('GET', `/v1/buddy/sheet?of=work&id=${id}`)).body));
    assert.ok(pears.rows.length === pears.tall && bay.rows.length === bay.tall && pears.key !== bay.key);
    for (const q of ['work', 'work&id=w3', 'work&id=constructor']) assert.strictEqual((await w.call('GET', `/v1/buddy/sheet?of=${q}`)).status, 404, q);
    const card = (await w.call('GET', '/v1/garden/works/w2')).body.work;
    const { wide, tall, rows, palette } = card.picture;
    assert.deepStrictEqual([card.scene, wide, tall, rows.length, rows[0].length, Object.keys(palette).length > 4], ['sea', 30, 18, 18, 30, true]);
    assert.ok(!('picture' in w.hub.works().works[1]), 'which is drawn, and not kept');

    assert.deepStrictEqual((await say('w1', 'carried')).body, { news: [{ ...both[0], carried: true }, both[1]] });
    assert.strictEqual((await say('w1', 'carried')).status, 200, 'two of its person\'s devices say so');
    assert.deepStrictEqual((await say('w1', 'seen')).body, { news: [both[1]] });
    assert.deepStrictEqual((await say('w1', 'carried')).body, { news: [both[1]] }, 'one that is late changes nothing');
    assert.deepStrictEqual([(await say('w9', 'seen')).status, (await say('w2', 'seen', 'GET')).status, (await say('w2', 'eaten')).status], [404, 405, 404]);
    assert.strictEqual((await w.call('POST', '/v1/garden/works/w2')).status, 405);

    // It outlives a restart, and one whose work is gone is no news.
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    const again = await setup({ dataDir: w.dataDir, start: T0 + MIN });
    try { assert.deepStrictEqual((await again.call('GET', '/v1/garden')).body.news, [both[1]]); } finally { await again.close(); }
    for (const f of ['works.json', 'works.backup.json']) fs.rmSync(file(w.dataDir, f));
    const bare = await setup({ dataDir: w.dataDir, start: T0 + 2 * MIN });
    try { assert.deepStrictEqual((await bare.call('GET', '/v1/garden')).body.news, []); } finally { await bare.close(); }
  } finally { await w.close(); }
});

/** Replies that make its life full at its first words, and then these. */
const oldAtOnce = (...more) => fakeTalker([{ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }, ...more]);

test('its egg has a blanket and a lamp, and by day it is told of what the family has made', async () => {
  const made = ['Pears', 'Puddles', 'Frost'].map((title) => ({ ok: true, work: { kind: 'painting', title, palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum', size: 'snack' }, usage: USAGE }));
  const w = await timed({ talker: fakeTalker([{ ok: true, text: 'Hi.', usage: USAGE }, ...made, { ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }]) });
  const seen = async () => (await w.call('GET', '/v1/garden')).body;
  const picture = (q) => w.call('GET', `/v1/buddy/sheet?of=${q}`);
  try {
    // The very first one has both as well, and nobody who tells it anything.
    const first = await seen();
    assert.deepStrictEqual([first.egg, (await picture('cosy')).body.key], [null, first.sheets.cosy]);
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    assert.deepStrictEqual([(await seen()).sheets.cosy, (await picture('cosy')).status], [null, 404]);
    for (let i = 0; i < 3; i++) { await w.call('POST', '/v1/buddy/treat', { size: 'snack' }); await w.hub.settle(); }
    const stand = (await picture('garden')).body.stand;
    w.go(2);
    assert.strictEqual((await w.call('POST', '/v1/buddy/poke')).body.speaking, true);
    await w.hub.settle();
    const told = async () => (await seen()).egg.told;
    assert.deepStrictEqual(await told(), []);
    assert.notDeepStrictEqual((await picture('garden')).body.stand, stand, 'it sits by its egg now');
    assert.strictEqual((await picture('garden')).body.key, (await seen()).sheets.garden);

    await w.tick();
    const [one] = await told();
    assert.match(one, /^w[123]$/);
    const cloud = (await picture(`tale&id=${one}`)).body;
    assert.ok(cloud.key && cloud.foot.length === 2 && cloud.key !== (await picture(`work&id=${one}`)).body.key);
    assert.strictEqual((await picture('tale&id=w9')).status, 404);
    assert.strictEqual((await w.call('GET', '/v1/buddy')).body.buddy.mood.pose, 'reading');
    w.go(149); await w.tick();
    assert.strictEqual((await told()).length, 1);
    w.go(1); await w.tick();
    assert.strictEqual((await told()).length, 2);
    // At night both of them sleep: 23:30, and then the next morning.
    w.go(11 * 60); await w.tick();
    assert.strictEqual((await told()).length, 2);
    w.go(11 * 60); await w.tick();
    w.go(3 * 60); await w.tick();
    const all = await told();
    assert.deepStrictEqual([...all].sort(), ['w1', 'w2', 'w3'], 'of nothing twice, and then there is no more to tell');

    // The child remembers all of that, and thinks of it when it makes something.
    const parent = S.living(w.hub.state());
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    const child = S.living(w.hub.state());
    assert.deepStrictEqual([child.heard, child.memory.filter((x) => x.startsWith(`In my egg ${parent.name} told me of`)).length], [all, 3]);
    assert.deepStrictEqual([(await seen()).egg, (await picture('cosy')).status], [null, 404]);
    await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true });
    await w.hub.settle();
    const { memory, task } = w.talker.calls.at(-1);
    assert.strictEqual(task, 'treat:snack');
    assert.deepStrictEqual(memory.slice(-3).sort(), ['Frost', 'Pears', 'Puddles'].map((title) => `${parent.name}, who was here before me, made a painting called ${title}.`));
  } finally { await w.close(); }
});

test('it hums the last tune it wrote, and until it has one its parent\'s', async () => {
  const made = (work) => ({ ok: true, work: { ...work, size: 'snack' }, usage: USAGE });
  const tune = (title, notes) => made({ kind: 'tune', title, instrument: 'flute', notes, building: 'music-hall' });
  const poem = made({ kind: 'text', title: 'Puddles', body: 'One puddle.', building: 'library' });
  const w = await setup();
  const hums = async () => (await w.call('GET', '/v1/buddy')).body.buddy.hums;
  const makes = async (it) => { w.talker.next.unshift(it); await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true }); await w.hub.settle(); };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.strictEqual(await hums(), null);
    await makes(tune('Drip', [['rest', 2], ['C4', 2], ['E4', 4]]));
    assert.deepStrictEqual(await hums(), [['C4', 2], ['E4', 4]]);
    await makes(tune('Drop', [['G4', 2], ['E4', 2]]));
    assert.deepStrictEqual(await hums(), [['G4', 2], ['E4', 2]]);
    await makes(poem);
    assert.deepStrictEqual(await hums(), [['G4', 2], ['E4', 2]], 'a poem is no tune');
    w.talker.next.unshift({ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } });
    await w.tickAt(T0 + 5 * MIN);
    await w.call('POST', '/v1/buddy/poke');
    await w.hub.settle();
    await w.tickAt(NEXT_DAY);
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    assert.deepStrictEqual(await hums(), [['G4', 2], ['E4', 2]], 'its parent\'s');
    await makes(poem);
    assert.deepStrictEqual(await hums(), [['G4', 2], ['E4', 2]]);
    await makes(tune('Mine', [['A4', 8]]));
    assert.deepStrictEqual(await hums(), [['A4', 8]]);
  } finally { await w.close(); }
});

test('an egg that has been told all it can be told waits, and nothing is written for that', async () => {
  const made = Array.from({ length: S.TOLD_MAX + 1 }, (_, i) => ({ ok: true, work: { kind: 'painting', title: `Pears ${i}`, palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum', size: 'snack' }, usage: USAGE }));
  const w = await timed({ talker: fakeTalker([{ ok: true, text: 'Hi.', usage: USAGE }, ...made, { ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }]) });
  const written = async () => { assert.ok(await w.hub.flush(SLOW_DISK_MS)); return fs.statSync(file(w.dataDir, 'state.json'), { bigint: true }).mtimeNs; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    for (const _ of made) { await w.call('POST', '/v1/buddy/treat', { size: 'snack' }); await w.hub.settle(); }
    w.go(2);
    await w.call('POST', '/v1/buddy/poke');
    await w.hub.settle();
    for (let i = 0; i < 30; i++) { w.go(150); await w.tick(); }
    assert.strictEqual(w.hub.state().egg.told.length, S.TOLD_MAX);
    const last = await written();
    for (let i = 0; i < 3; i++) { w.go(1); await w.tick(); assert.strictEqual(await written(), last); }
  } finally { await w.close(); }
});

test('whoever hands over is down there with its child until it has been seen climbing the tree', async () => {
  const w = await setup({ talker: oldAtOnce() });
  const seen = async () => { const { handover, sheets } = (await w.call('GET', '/v1/garden')).body; return { handover, parent: sheets.parent, garden: sheets.garden, elders: Object.keys(sheets.elders) }; };
  const parent = () => w.call('GET', '/v1/buddy/sheet?of=parent');
  const home = (generation, method = 'POST') => w.call(method, `/v1/garden/elders/${generation}/home`);
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    assert.deepStrictEqual([(await seen()).handover, (await seen()).parent, (await parent()).status, (await home(1)).status], [null, null, 404, 404]);
    w.at(NEXT_DAY);
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const down = await seen();
    assert.deepStrictEqual([down.handover, down.elders], [1, ['1']]);
    const sheet = (await parent()).body;
    assert.deepStrictEqual([sheet.key, Object.keys(sheet.clips)], [down.parent, ['now', 'walk', 'petted', 'poked']]);
    // While it is down there nobody sits in its nest, also where one sees only a piece of the garden.
    const meadow = async () => { const { key, palette, rows } = (await w.call('GET', '/v1/buddy/sheet?of=meadow')).body; return { key, pixels: rows.flatMap((row) => [...row].map((c) => palette[c])) }; };
    const before = await meadow();
    // It is still so after a restart.
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    const again = await setup({ dataDir: w.dataDir, start: NEXT_DAY + MIN });
    try { assert.strictEqual((await again.call('GET', '/v1/garden')).body.handover, 1); } finally { await again.close(); }

    assert.deepStrictEqual([(await home(1, 'GET')).status, (await home(2)).status, (await home(9)).status, (await seen()).handover], [405, 404, 404, 1]);
    assert.deepStrictEqual(await home(1), { status: 200, body: { handover: null } });
    assert.deepStrictEqual(await home(1), { status: 200, body: { handover: null } }, 'two of its person\'s devices have seen it');
    const up = await seen();
    assert.deepStrictEqual([up.handover, up.parent, up.elders, up.garden === down.garden, (await parent()).status], [null, null, ['1'], true, 404]);
    const after = await meadow();
    const other = after.pixels.flatMap((c, i) => (c === before.pixels[i] ? [] : [i % 260]));
    // Leaves are before some of it, and its coat can have the colour of what is behind it.
    assert.ok(after.key !== before.key && other.length > 30 && Math.max(...other) - Math.min(...other) < 32, `it sits there now: ${other.length} pixels`);
    assert.strictEqual(S.living(w.hub.state()).memory.filter((x) => /climbed up to its nest/.test(x)).length, 1);
  } finally { await w.close(); }
});

test('it is told how many projects are over their weekly budget, for as long as any is', async () => {
  let over = 0;
  const w = await timed({ talker: fakeTalker(), budgetsOver: () => { if (over < 0) throw new Error('nobody can say'); return over; } });
  /** What a poke a few minutes on is answered with: what it was told of the budgets. */
  const told = async () => { w.go(5); await w.tick(); return /(\w+) in the workshop ha(?:s|ve) used up/.exec(await w.told())?.[1]; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    assert.strictEqual(await told(), undefined, 'none is no news');
    over = 2;
    assert.strictEqual(await told(), 'Two');
    over = -1;
    assert.strictEqual(await told(), undefined);
    over = 1;
    assert.strictEqual(await told(), 'One');
  } finally { await w.close(); }
});

test('every day has a flower, whose colour says what kind of day it was', async () => {
  let host = { load: 'normal', space: 'plenty' };
  const w = await timed({ talker: fakeTalker(), readHost: async () => host });
  const days = async () => (await w.call('GET', '/v1/garden')).body.days;
  const flowers = async () => (await w.call('GET', '/v1/buddy/sheet?of=garden')).body.places.filter((q) => q.of === 'flower');
  /** [n] turns that begin and end. */
  const turns = (n) => { for (let i = 0; i < n; i++) { w.look({ name: 'a', state: 'running' }); w.look({ name: 'a', state: 'idle' }); } };
  try {
    assert.deepStrictEqual([await days(), await flowers()], [[], []]);
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.deepStrictEqual(await days(), [{ day: '2026-12-22', kind: null, births: 1 }], 'its first day begins with it');
    const [bud] = await flowers();
    assert.deepStrictEqual([bud.day, bud.kind], ['2026-12-22', null]);

    // What happens is put down now and then, and at the latest when the server stops.
    w.look({ name: 'a', state: 'idle' });
    turns(3);
    await w.call('POST', '/v1/buddy/pet');
    await w.call('POST', '/v1/buddy/pet');
    await w.tick();
    assert.strictEqual((await days())[0].turns, undefined);
    w.go(5); await w.tick();
    assert.deepStrictEqual(await days(), [{ day: '2026-12-22', kind: null, turns: 3, visits: 1, pets: 2, births: 1 }]);
    turns(2);
    await w.hub.flush(SLOW_DISK_MS);
    assert.strictEqual((await days())[0].turns, 5);

    // The next morning it is open, in its own bed. That one is a storm's.
    w.go(24 * 60); await w.tick();
    assert.deepStrictEqual((await days()).map((d) => [d.day, d.kind]), [['2026-12-22', 'special'], ['2026-12-23', null]]);
    const open = (await flowers()).find((q) => q.day === bud.day);
    assert.deepStrictEqual([open.kind, open.x + (open.wide >> 1), open.y + open.tall], ['special', bud.x + (bud.wide >> 1), bud.y + bud.tall]);
    host = { load: 'strained', space: 'plenty' };
    await w.tick(); await new Promise((ok) => setImmediate(ok));
    for (let i = 0; i < 25; i++) { w.go(1); await w.tick(); }
    w.go(5); await w.tick();
    const { storm } = (await days())[1];
    assert.ok(storm >= 20 && storm <= 31, `${storm} minutes`);
    // One that comes late in the evening counts as being up late.
    w.go(13 * 60);
    await w.call('GET', '/v1/buddy?client=desktop');
    w.go(6); await w.tick();
    assert.strictEqual((await days())[1].late, 1);
    w.go(9 * 60); await w.tick();
    assert.deepStrictEqual((await days()).map((d) => d.kind), ['special', 'stormy', null]);
    await w.call('POST', '/v1/buddy/poke');
    await w.hub.settle();
    assert.match(w.talker.calls.at(-1).memory.join(' '), /Wednesday was a stormy day\. A red flower grew for it\./, 'and it has that in mind');
    assert.ok((await days()).every((d) => !('bed' in d)));

    const before = await days();
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    const again = await setup({ dataDir: w.dataDir, start: w.now() });
    try { assert.deepStrictEqual((await again.call('GET', '/v1/garden')).body.days, before); } finally { await again.close(); }
  } finally { await w.close(); }
});

test('it knows why it speaks, and what it has said is no part of what it has lived', async () => {
  const w = await timed();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    const lived = S.living(w.hub.state()).memory;
    assert.strictEqual(w.talker.calls.at(-1).why, 'hatched');
    for (let i = 0; i < 9; i++) { w.go(2); await w.told(); }
    const { why, memory } = w.talker.calls.at(-1);
    assert.strictEqual(why, 'poked');
    assert.deepStrictEqual(memory, lived);
    assert.deepStrictEqual([S.living(w.hub.state()).memory, w.hub.state().talk.lines.length], [lived, 10]);
    // Something small is beside it each time, and not always the same. There are eight just now, and chance has a say in which.
    const beside = w.talker.calls.map((c) => c.now.beside);
    assert.ok(beside.every(Number.isInteger) && new Set(beside).size > 1, beside.join());
    // The same sentence once more is not said. A short word is.
    const says = async (text) => { w.go(2); w.talker.next.push({ ok: true, text, usage: USAGE }); await w.told(); return w.hub.state().talk.lines.at(-1).text; };
    assert.deepStrictEqual([await says('The pond is awake already!'), await says('Hm?'), await says('The pond is awake - already?'), await says('Hm?'), await says('And the pond is awake.')],
      ['The pond is awake already!', 'Hm?', 'Hm?', 'Hm?', 'And the pond is awake.']);
    assert.strictEqual(w.hub.state().talk.lines.length, 14);
    // What it makes comes from what it has lived.
    await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true });
    await w.hub.settle();
    assert.deepStrictEqual([w.talker.calls.at(-1).task, w.talker.calls.at(-1).why], ['treat:snack', undefined]);
  } finally { await w.close(); }
});

test('weeks in which nobody comes by take nothing out of its memory', async () => {
  const w = await timed();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    const { memory } = S.living(w.hub.state());
    assert.match(memory[0], /^I hatched, and somebody very large was looking at me/);
    for (let i = 0; i < 60; i++) { w.go(24 * 60); await w.tick(); }
    assert.strictEqual(w.hub.state().days.length, 61);
    assert.deepStrictEqual(S.living(w.hub.state()).memory.slice(0, 2), memory.slice(0, 2));
    await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true });
    await w.hub.settle();
    const told = w.talker.calls.at(-1).memory;
    assert.deepStrictEqual([told[0], told.filter((x) => /flower grew/.test(x)).length], [memory[0], 0], 'and nothing is said of days like most');
  } finally { await w.close(); }
});

/** What it can answer when it thinks its day over (mind.js readThoughts), with this of it. */
const thoughts = (o) => ({ ok: true, usage: USAGE, thoughts: { diary: null, mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null, ...o } });
/** One that is grown after its first words, with room on its plan, at half past ten in the evening: its person has gone half an hour ago, and in another half it goes to bed. */
async function evening({ replies = [], ...more } = {}) {
  let room = 30;
  const talker = fakeTalker([{ ok: true, text: 'Hello.', usage: { inputTokens: GROWN, outputTokens: 0 } }, { ok: true, text: 'I grew.', usage: USAGE }, ...replies]);
  const w = await timed({ talker, readPlan: () => plan(room, 40), ...more });
  await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
  await w.tick();
  w.go(30); await w.tick();
  await w.call('GET', '/v1/buddy?client=desktop');
  // Never gone so long that it would be glad to see them again, nor in the evening so long that it goes to bed.
  for (const minutes of [114, 114, 114, 114, 114, 58, 57]) { w.go(minutes); await w.call('GET', '/v1/buddy?client=desktop'); }
  w.go(35); await w.tick();
  assert.deepStrictEqual([S.living(w.hub.state()).book.stage, talker.calls.length], ['grown', 2]);
  const days = () => talker.calls.filter((c) => c.task === 'day');
  /** On to [hour] of the next day, with its person there or not. */
  const morning = async (hour = 9, there = true) => { w.to(NEXT_DAY + (hour - 10) * 60 * MIN); if (there) await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); };
  return Object.assign(w, { days, morning, used: (percent) => { room = percent; }, body: async (p) => (await w.call('GET', p)).body });
}

test('once a day, at its bedtime, it thinks its day over, and what came of that is seen', async () => {
  const all = { diary: 'I counted the clouds.', mind: ['moon', 'cake'], wish: { kind: 'tune', about: 'rain' }, spot: 'tree', pastime: 'reading', home: { thing: 'bench', corner: 'tree' } };
  const w = await evening({ dataDir: seeded(), replies: [thoughts(all)] });
  try {
    const before = await w.body('/v1/garden');
    assert.deepStrictEqual([before.home, before.thoughts, before.days[0].line], [[], [], undefined]);
    w.go(30); await w.tick();
    const [call, ...others] = w.days();
    assert.deepStrictEqual([others, call.route, call.day.day], [[], 'plan', '2026-12-22']);
    const told = MIND.promptLines(call.day);
    assert.deepStrictEqual(told.day, ['It was Tuesday, a day to remember.', 'I hatched.', 'I dug over a bed for my vegetables.', 'My person came to the window nine times.', 'They were here in the evening.']);
    assert.deepStrictEqual([call.day.offers.make, Object.keys(call.day.offers.corners).sort()], [true, ['door', 'meadow', 'path', 'silo', 'tree']]);
    const g = await w.body('/v1/garden');
    const { name } = S.living(w.hub.state());
    assert.deepStrictEqual([g.days[0].line, g.thoughts, g.home], ['I counted the clouds.', ['tune', 'moon', 'cake'], [{ thing: 'bench', day: '2026-12-22', generation: 1, placed: false, name: 'a small bench', by: name }]]);
    // Not twice, whatever comes, and nobody is woken for it.
    for (const minutes of [1, 20, 60, 10 * 60]) { w.go(minutes); await w.tick(); }
    assert.strictEqual(w.days().length, 1);
    // It carries the thing to its corner, and it stands there from then on.
    const picture = () => w.body('/v1/buddy/sheet?of=garden');
    const p = await picture();
    assert.deepStrictEqual([p.places.some((q) => q.of === 'thing'), p.corners.bench.length], [false, 2]);
    assert.deepStrictEqual(await w.call('POST', '/v1/garden/things/bench/placed'), { status: 200, body: { thing: 'bench', placed: true } });
    const q = await picture();
    assert.deepStrictEqual([q.places.filter((x) => x.of === 'thing').map((x) => x.thing), q.corners, q.key !== p.key, (await w.body('/v1/garden')).home[0].placed], [['bench'], {}, true, true]);
    assert.deepStrictEqual([(await w.call('POST', '/v1/garden/things/gnome/placed')).status, (await w.call('GET', '/v1/garden/things/bench/placed')).status], [404, 405]);
    // By day it is found at the place it likes best, and for most of the time at what it likes to do.
    assert.notDeepStrictEqual(q.stand, before.stand);
    const poses = [];
    for (let i = 0; i < 12; i++) { w.go(20); await w.tick(); poses.push(w.hub.watchField().pose); }
    const of = (pose) => poses.filter((x) => x === pose).length;
    assert.ok(of('reading') >= 5 && of('idle') >= 1 && of('reading') < 12, poses.join());
    // What it says next it says as the one it is by now.
    await w.call('POST', '/v1/buddy/poke'); await w.hub.settle();
    const { soul, memory } = w.talker.calls.at(-1);
    assert.match(soul, /## My ways\n\n- The place I like best is under the family's tree\.\n- What I like to do best is reading a book\./);
    assert.ok(memory.some((m) => /^On \w+day I wrote in my diary: I counted the clouds\.$/.test(m)), memory.join('\n'));
  } finally { await w.close(); }
});

test('all it thinks of and finds has a picture, and nothing else is one', async () => {
  const w = await setup();
  try {
    for (const [of, id, none] of [['thought', 'moon', 'there is no such thought'], ['thing', 'gnome', 'there is no such thing']]) {
      const s = await w.call('GET', `/v1/buddy/sheet?of=${of}&id=${id}`);
      assert.deepStrictEqual([s.status, s.body.rows.length, typeof s.body.key], [200, s.body.tall, 'string'], of);
      for (const no of ['', 'constructor', '__proto__', 'w1', '../x']) assert.deepStrictEqual(await w.call('GET', `/v1/buddy/sheet?of=${of}&id=${encodeURIComponent(no)}`), { status: 404, body: { error: none } }, `${of} ${no}`);
    }
  } finally { await w.close(); }
});

test('it does not think a day over while nobody has been there for days, on a plan that runs low, or again when nothing came of it', async () => {
  const alone = await timed({ readPlan: () => plan(30, 40) });
  try {
    await alone.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let i = 0; i < 40; i++) { alone.go(6 * 60); await alone.tick(); }
    const asked = alone.talker.calls.filter((c) => c.task === 'day').map((c) => c.day.day);
    assert.deepStrictEqual(asked, ['2026-12-22', '2026-12-23', '2026-12-24']);
  } finally { await alone.close(); }
  const low = await evening();
  try {
    low.used(95);
    low.go(30); await low.tick(); low.go(60); await low.tick();
    assert.deepStrictEqual([low.days().length, low.hub.state().days[0].line], [0, undefined]);
  } finally { await low.close(); }
  const no = { ok: false, error: 'nothing left after cleaning', usage: USAGE };
  const w = await evening({ replies: [no, no, no] });
  try {
    for (let i = 0; i < 16; i++) { w.go(30); await w.tick(); }
    assert.deepStrictEqual([w.days().length, w.hub.state().days[0].line, w.logs.filter((l) => /its day: no thoughts/.test(l)).length], [1, '', 1]);
    assert.deepStrictEqual((await w.body('/v1/garden')).days[0].line, undefined, 'and a day without a line has none');
  } finally { await w.close(); }
});

test('one call a day is one, however often the server stops while it thinks', async () => {
  const w = await evening();
  const onDisk = () => JSON.parse(fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8')).mind.thought;
  let release = () => { };
  const { say } = w.talker;
  const saved = [];
  w.talker.say = function (input) { if (input.task === 'day') saved.push(onDisk()); return say.call(this, input); };
  try {
    w.talker.hold = new Promise((ok) => { release = ok; });
    w.go(30); await w.hub.tick();
    await until(() => w.days().length === 1);
    assert.deepStrictEqual(saved, ['2026-12-22'], 'that this day has had its call is on the disk before it goes out');
    // It is killed there, and starts again five times that night and the next morning.
    for (let i = 0; i < 6; i++) {
      const again = await timed({ dataDir: w.dataDir, start: w.now() + (i * 2 + 1) * 60 * MIN, readPlan: () => plan(30, 40) });
      try {
        await again.call('GET', '/v1/buddy?client=desktop');
        for (let n = 0; n < 3; n++) { again.go(5); await again.tick(); }
        assert.deepStrictEqual(again.talker.calls.filter((c) => c.task === 'day'), [], `start ${i + 1}`);
      } finally { await again.close(); }
    }
  } finally { release(); await w.close(); }
});

for (const [how, spoil] of Object.entries({ 'is damaged': () => '{', 'is the one from before, after a power cut': (before) => before })) {
  test(`nor is there another when its file ${how}: the copy beside it knows of the call`, async () => {
    const w = await evening({ replies: [thoughts({ diary: 'x', make: true })] });
    const calls = (x, task) => x.talker.calls.filter((c) => c.task === task).length;
    const saved = async (x) => { await x.hub.flush(); return fs.readFileSync(file(x.dataDir, 'state.json'), 'utf8'); };
    const lose = async (x, before, minutes) => {
      await x.hub.flush();
      fs.writeFileSync(file(x.dataDir, 'state.json'), spoil(before));
      return timed({ dataDir: x.dataDir, start: x.now() + minutes * MIN, readPlan: () => plan(30, 40) });
    };
    try {
      const evenings = await saved(w);
      w.go(30); await w.tick();
      assert.strictEqual(calls(w, 'day'), 1);
      const night = await lose(w, evenings, 20);
      try {
        await night.call('GET', '/v1/buddy?client=desktop');
        for (let i = 0; i < 3; i++) { night.go(5); await night.tick(); }
        assert.strictEqual(calls(night, 'day'), 0);
      } finally { await night.close(); }
      await w.morning(11);
      const mornings = await saved(w);
      w.go(1); await w.tick();
      assert.strictEqual(calls(w, 'own:snack'), 1);
      const noon = await lose(w, mornings, 90);
      try {
        await noon.call('GET', '/v1/buddy?client=desktop');
        for (let i = 0; i < 3; i++) { noon.go(5); await noon.tick(); }
        assert.deepStrictEqual([calls(noon, 'own:snack'), noon.hub.state().mind.madeAt > 0], [0, true]);
      } finally { await noon.close(); }
    } finally { await w.close(); }
  });
}

test('a day for which no call could go out is still to be thought over', async () => {
  const w = await evening({ replies: [{ ok: false, error: 'busy' }, thoughts({ diary: 'I counted the clouds.' })] });
  try {
    w.go(30); await w.tick();
    assert.deepStrictEqual([w.hub.state().days[0].line, w.hub.state().mind.thought], [undefined, null]);
    w.go(1); await w.tick();
    assert.deepStrictEqual([w.days().length, w.hub.state().days[0].line], [2, 'I counted the clouds.']);
  } finally { await w.close(); }
});

test('while nobody knows how much is left of the plan it does not think, and does so in the morning', async () => {
  const w = await evening({ replies: [thoughts({ diary: 'x' })] });
  try {
    w.used(null);
    for (let i = 0; i < 6; i++) { w.go(20); await w.tick(); }
    assert.deepStrictEqual([w.days().length, w.hub.state().mind.thought], [0, null]);
    w.used(30);
    await w.morning(9);
    w.go(20); await w.tick();
    assert.deepStrictEqual(w.days().map((c) => c.day.day), ['2026-12-22']);
  } finally { await w.close(); }
});

test('whoever is there before the morning is up early, and not late', async () => {
  const w = await evening();
  const day = (n) => { const { late, visits } = w.hub.state().days[n]; return [late, visits]; };
  try {
    w.go(8 * 60 + 25);
    await w.call('GET', '/v1/buddy?client=desktop');
    w.go(6); await w.tick();
    assert.deepStrictEqual([new Date(w.now()).toISOString().slice(11, 16), day(1)], ['07:01', [undefined, 1]]);
    w.go(19 * 60);
    await w.call('GET', '/v1/buddy?client=desktop');
    w.go(6); await w.tick();
    assert.deepStrictEqual(day(2), [1, 1], 'an hour after midnight they are up late');
  } finally { await w.close(); }
});

test('what a parent wrote in the diary carries its name', async () => {
  const w = await evening({ replies: [thoughts({ diary: 'I counted the clouds.' }), { ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }] });
  const written = async () => (await w.body('/v1/garden')).days.map(({ line, by }) => [line, by]);
  try {
    w.go(30); await w.tick();
    assert.deepStrictEqual(await written(), [['I counted the clouds.', undefined]]);
    await w.morning(11);
    await w.call('POST', '/v1/buddy/poke'); await w.hub.settle();
    const { name } = S.living(w.hub.state());
    w.go(21 * 60); await w.call('GET', '/v1/buddy?client=desktop');
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    assert.deepStrictEqual((await written())[0], ['I counted the clouds.', name]);
  } finally { await w.close(); }
});

test('who is old writes a letter in the same call, and its child begins its life with that', async () => {
  const letter = 'Count the ducks every morning. I wish you warm soup.';
  const w = await evening({ replies: [thoughts({ diary: 'x' }), { ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }] });
  const letters = async () => (await w.body('/v1/garden')).family.map((m) => m.letter);
  try {
    w.go(30); await w.tick();
    await w.morning(11);
    await w.call('POST', '/v1/buddy/poke'); await w.hub.settle();
    assert.strictEqual(S.living(w.hub.state()).book.stage, 'elder');
    w.talker.next.length = 0; w.talker.next.push(thoughts({ diary: 'y', letter }));
    w.to(NEXT_DAY + 12.5 * 60 * MIN); await w.tick();
    assert.deepStrictEqual(w.days().map((c) => c.day.offers.letter), [false, true]);
    assert.deepStrictEqual([S.living(w.hub.state()).wrote, await letters()], [letter, [null]], 'nobody else reads it yet');
    w.go(21 * 60); await w.call('GET', '/v1/buddy?client=desktop');
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    assert.deepStrictEqual(await letters(), [letter, null]);
    await w.call('POST', '/v1/buddy/poke'); await w.hub.settle();
    assert.match(w.talker.calls.at(-1).soul, /## The letter my parent wrote to me\n\nCount the ducks every morning\./);
    assert.ok(!w.days()[1].soul.includes('Count the ducks'), 'and whoever wrote it is not told of it as if it were its parent\'s');
  } finally { await w.close(); }
});

test('who is old names its child in that call, and the child hears its name as the first words of the letter', async () => {
  const w = await evening({ replies: [thoughts({ diary: 'x' }), { ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }] });
  try {
    w.go(30); await w.tick();
    await w.morning(11);
    await w.call('POST', '/v1/buddy/poke'); await w.hub.settle();
    const { name } = S.living(w.hub.state());
    w.talker.next.length = 0; w.talker.next.push(thoughts({ diary: 'y', letter: 'Count the ducks.', name: 'Pilo' }));
    w.to(NEXT_DAY + 12.5 * 60 * MIN); await w.tick();
    assert.deepStrictEqual(w.days().map((c) => c.day.offers.names), [null, [name]]);
    assert.ok(!JSON.stringify([await w.body('/v1/buddy'), await w.body('/v1/garden')]).includes('Pilo'), 'nobody else hears of it yet');
    w.go(21 * 60); await w.call('GET', '/v1/buddy?client=desktop');
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).body.buddy.name, 'Pilo');
    assert.deepStrictEqual((await w.body('/v1/garden')).family.map((m) => [m.name, m.heir, m.letter]), [[name, 'Pilo', 'Count the ducks.'], ['Pilo', null, null]]);
    assert.match(w.logs.at(-1), /: Pilo hatched \(generation 2\)/);
    await w.call('POST', '/v1/buddy/poke'); await w.hub.settle();
    assert.match(w.talker.calls.at(-1).soul, /^# Pilo\n[^]*## The letter my parent wrote to me\n\nI call you Pilo\. Count the ducks\.\n/);
  } finally { await w.close(); }
});

test('it finds a name for its person after some days with them, greets them by it, and its child has that from it', async () => {
  const w = await evening();
  const found = thoughts({ diary: 'x', calls: 'Night Owl' });
  try {
    // Each evening they look in at seven, and at eleven it thinks its day over.
    for (let d = 0; d < 6; d++) {
      w.to(NEXT_DAY + (d * 24 + 9) * 60 * MIN); await w.call('GET', '/v1/buddy?client=desktop');
      w.talker.next.length = 0;
      if (d === 3) w.talker.next.push(found);
      w.to(NEXT_DAY + (d * 24 + 13) * 60 * MIN); await w.tick();
    }
    assert.deepStrictEqual(w.days().map((c) => !!c.day.offers.calls), [false, false, false, true, false, false], 'after five days with them, and then not again for a month');
    assert.strictEqual((await w.body('/v1/buddy')).buddy.calls, 'Night Owl');
    // The next morning it says good morning to them, and knows what it calls them.
    w.talker.calls.length = 0;
    w.to(NEXT_DAY + 5 * 24 * 60 * MIN + 23 * 60 * MIN); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick();
    assert.deepStrictEqual(w.talker.calls.map((c) => [c.task, /\n- My own name for my person is Night Owl\./.test(c.soul)]), [['greet', true]]);
  } finally { await w.close(); }
});

test('what its person plays with it makes it happy, is told to it, and is in its day', async () => {
  const w = await timed({ readPlan: () => plan(30, 40) });
  const play = (body) => w.call('POST', '/v1/buddy/play', body);
  try {
    assert.strictEqual((await play({ game: 'ball' })).status, 409);
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    w.go(30); await w.tick();
    assert.deepStrictEqual([await play({ game: 'chess' }), await play({}), (await w.call('GET', '/v1/buddy/play')).status], [...Array(2).fill({ status: 400, body: { error: 'game is one of ball, hide, lift, kite, roast, stones, treasure' } }), 405]);
    const calls = w.talker.calls.length;
    const { status, body } = await play({ game: 'ball' });
    assert.deepStrictEqual([status, body.buddy.mood.pose, body.buddy.mood.mood], [200, 'idle', 'delighted']);
    await play({ game: 'ball' }); await play({ game: 'hide' }); await play({ game: 'lift' });
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, calls, 'none of it is a call');
    assert.ok((await w.told()).includes('Today my person threw me the ball twice, and I brought it back.\nToday we played hide and seek, and they found me once.\nToday my person picked me up and put me down somewhere else once.'));
    w.go(11); await w.tick();
    assert.notStrictEqual((await w.call('GET', '/v1/buddy')).body.buddy.mood.mood, 'delighted');
    const [{ balls, finds, lifts }] = w.hub.state().days;
    assert.deepStrictEqual([balls, finds, lifts], [2, 1, 1]);
  } finally { await w.close(); }
});

test('while it sleeps there is no game, whatever an open garden says', async () => {
  const w = await timed({ readPlan: () => plan(30, 40) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    for (let h = 0; h < 16; h++) { w.go(60); await w.tick(); }
    assert.strictEqual(w.hub.watchField().pose, 'asleep');
    for (const game of S.GAMES) {
      const { status, body } = await w.call('POST', '/v1/buddy/play', { game });
      assert.deepStrictEqual([status, body.buddy.mood.pose], [200, 'asleep']);
    }
    assert.deepStrictEqual(w.hub.state().touch.played, S.newPlayed(), 'it has heard of none, and will write of none');
  } finally { await w.close(); }
});

test('its days know when its person came, and what they gave it', async () => {
  const w = await timed({ start: Date.UTC(2026, 11, 22, 6, 0), readPlan: () => plan(30, 40) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (const hour of [12, 17.9, 19, 23.5]) { w.to(Date.UTC(2026, 11, 22) + hour * 60 * MIN); await w.call('GET', '/v1/buddy?client=desktop'); }
    await w.call('POST', '/v1/buddy/treat', { size: 'snack' }); await w.hub.settle();
    await w.hub.flush(SLOW_DISK_MS);
    const [{ visits, early, evening, late, fed }] = w.hub.state().days;
    assert.deepStrictEqual([visits, early, evening, late, fed], [5, 1, 1, 1, 1]);
  } finally { await w.close(); }
});

test('there is a ball and a bush for it, and a picture of it for whoever picks it up while it is awake', async () => {
  const w = await timed({ readPlan: () => plan(30, 40) });
  const get = (of) => w.call('GET', `/v1/buddy/sheet?of=${of}`);
  const keys = async () => { const { ball, bush, lifted } = (await w.call('GET', '/v1/garden')).body.sheets; return { ball, bush, lifted }; };
  try {
    assert.deepStrictEqual([(await keys()).lifted, (await get('lifted')).status], [null, 404], 'before it has hatched there is nobody to pick up');
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const day = await keys();
    for (const of of ['ball', 'bush', 'lifted']) assert.deepStrictEqual([(await get(of)).body.key, /^[0-9a-f]{16}$/.test(day[of])], [day[of], true], of);
    const { body: lifted } = await get('lifted');
    assert.ok(lifted.clips.now.length > 1 && lifted.frames.length > 1 && lifted.key !== (await w.call('GET', '/v1/buddy')).body.sheets.buddy);
    // It keeps no sign in its hands up there.
    w.look({ name: 'a', state: 'attention', stateSince: Math.floor(w.now() / 1000) });
    const { body: waits } = await w.call('GET', '/v1/buddy');
    assert.deepStrictEqual([waits.buddy.mood.sign, waits.sheets.buddy !== day.lifted, (await keys()).lifted], [1, true, day.lifted]);
    w.look({ name: 'a', state: 'idle', stateSince: Math.floor(w.now() / 1000) });
    // At night all of it is dark, and nobody picks it up in its sleep.
    w.to(NEXT_DAY - 9 * 60 * MIN); await w.tick();
    const night = await keys();
    assert.deepStrictEqual([night.lifted, night.ball !== day.ball, night.bush !== day.bush, (await get('lifted')).body.error], [null, true, true, 'there is nobody to pick up just now']);
  } finally { await w.close(); }
});

test('what it thought while its egg hatched is not its child\'s', async () => {
  const w = await evening({ replies: [{ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }, thoughts({ diary: 'Mine.', spot: 'tree', home: { thing: 'bench', corner: 'tree' } })] });
  let release = () => { };
  try {
    await w.call('POST', '/v1/buddy/poke'); await w.hub.settle();
    w.talker.hold = new Promise((ok) => { release = ok; });
    w.to(NEXT_DAY + 12.5 * 60 * MIN); await w.hub.tick();
    await until(() => w.days().length === 1);
    assert.ok(w.hub.state().egg);
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    release();
    await w.hub.settle();
    const st = w.hub.state();
    assert.deepStrictEqual([st.days.find((d) => d.day === w.days()[0].day.day).line, S.living(st).ways.spot, st.home], ['', null, []]);
  } finally { release(); await w.close(); }
});

test('its idea is put to its person by day, and they say go on or not now', async () => {
  const text = 'I would like to paint our house by night.';
  const idea = { diary: 'x', idea: { text, size: 'meal' } };
  const work = { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall', size: 'meal' };
  const w = await evening({ replies: [thoughts(idea)] });
  const answer = (body) => w.call('POST', '/v1/buddy/idea', body);
  try {
    w.go(30); await w.tick();
    assert.deepStrictEqual([(await w.body('/v1/buddy')).idea, w.hub.watchField().idea], [null, null], 'nobody is asked at night');
    assert.strictEqual((await answer({ seq: 1, go: true })).status, 409);
    const { hash } = w.hub.withBuddy({ hash: 'abc' });
    const calls = w.talker.calls.length;
    await w.morning(11);
    assert.deepStrictEqual([w.hub.watchField().idea, w.lines().at(-1), (await w.body('/v1/buddy')).idea.text, w.talker.calls.length], [1, 'idea', text, calls], 'which takes no call');
    assert.notStrictEqual(w.hub.withBuddy({ hash: 'abc' }).hash, hash, 'and an app that waits hears of it');
    for (const no of [{}, { seq: 1 }, { go: true }, { seq: '1', go: true }, { seq: 1, go: 'yes' }]) assert.strictEqual((await answer(no)).status, 400, JSON.stringify(no));
    assert.deepStrictEqual(await answer({ seq: 2, go: true }), { status: 409, body: { error: 'that idea is over' } });
    // A meal says first what it costs, as always, and until then the question stands.
    const asked = await answer({ seq: 1, go: true });
    assert.deepStrictEqual([asked.status, asked.body.needsConfirm, /This meal uses Sonnet time/.test(asked.body.warning), w.hub.watchField().idea], [200, true, true, 1]);
    w.talker.next.push({ ok: true, work, usage: USAGE });
    const go = await answer({ seq: 1, go: true, confirm: true });
    assert.strictEqual(go.status, 202);
    await w.hub.settle();
    const { task, memory } = w.talker.calls.at(-1);
    assert.deepStrictEqual([task, memory.at(-1)], ['treat:meal', `I asked my person: ${text} They said go on, so I make that now.`]);
    assert.deepStrictEqual([w.hub.watchField().idea, w.hub.works().works.map((x) => [x.title, x.own]), S.living(w.hub.state()).stats.treats.meal], [null, [['Drip', undefined]], 1]);
    assert.strictEqual((await answer({ seq: 1, go: true, confirm: true })).status, 409, 'and it is asked once');
  } finally { await w.close(); }
  const other = await evening({ replies: [thoughts(idea)] });
  try {
    other.go(30); await other.tick(); await other.morning(11);
    const no = await other.call('POST', '/v1/buddy/idea', { seq: 1, go: false });
    assert.deepStrictEqual([no.status, no.body.idea, other.hub.works().works.length, S.living(other.hub.state()).memory.at(-1)], [200, null, 0, `I asked my person: ${text} They said not now.`]);
  } finally { await other.close(); }
});

test('once a week it makes something small by itself, by day, on a plan with room, and never for money', async () => {
  const work = { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall', size: 'snack' };
  const w = await evening({ replies: [thoughts({ diary: 'x', make: true })] });
  try {
    w.go(30); await w.tick(); w.go(5); await w.tick();
    assert.deepStrictEqual([w.hub.state().mind.make !== null, w.talker.calls.at(-1).task], [true, 'day'], 'not at night');
    await w.morning(11);
    w.talker.next.push({ ok: true, work, usage: USAGE });
    w.go(1); await w.tick();
    assert.deepStrictEqual([w.talker.calls.at(-1).task, w.hub.works().works.map((x) => [x.title, x.own]), S.living(w.hub.state()).stats.treats.snack], ['own:snack', [['Drip', true]], 0]);
    assert.strictEqual(S.living(w.hub.state()).memory.at(-1), 'I made a tune called Drip, without being asked. It is in the music hall.');
    assert.deepStrictEqual((await w.body('/v1/garden')).news.map((n) => n.carried), [false], 'and it is carried to its house');
    // The next six evenings that is not open to it.
    const open = [];
    for (let i = 0; i < 8; i++) { w.talker.next.push(thoughts({ diary: 'y' })); await w.call('GET', '/v1/buddy?client=desktop'); w.go(i ? 24 * 60 : 12.5 * 60); await w.tick(); open.push(w.days().at(-1).day.offers.make); }
    assert.deepStrictEqual(open, [false, false, false, false, false, false, false, true]);
  } finally { await w.close(); }
  const api = { enabled: true, spentUsd: 0, capUsd: 5 };
  const paid = await evening({ apiStatus: () => api, replies: [thoughts({ diary: 'x', idea: { text: 'May I?', size: 'snack' } })] });
  try {
    await paid.call('POST', '/v1/buddy/settings', { route: 'api' });
    paid.go(30); await paid.tick();
    const [call] = paid.days();
    assert.deepStrictEqual([call.route, call.day.offers.make, call.day.offers.ask], ['plan', false, true]);
    // What it wanted before its words were paid for that way it leaves.
    const wants = { ...paid.hub.state().mind };
    await paid.morning(11); paid.go(1); await paid.tick();
    assert.deepStrictEqual([wants.make, paid.talker.calls.some((c) => c.task.startsWith('treat'))], [null, false]);
  } finally { await paid.close(); }
});

test('once a week is once, however often the server stops while it makes that', async () => {
  const w = await evening({ replies: [thoughts({ diary: 'x', make: true })] });
  const snacks = (x) => x.talker.calls.filter((c) => c.task === 'own:snack').length;
  const saved = [];
  let release = () => { };
  const { say } = w.talker;
  w.talker.say = function (input) {
    if (input.task === 'own:snack') { const { make, madeAt } = JSON.parse(fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8')).mind; saved.push([make, madeAt]); }
    return say.call(this, input);
  };
  try {
    w.go(30); await w.tick(); await w.morning(11);
    w.talker.hold = new Promise((ok) => { release = ok; });
    w.go(1); await w.hub.tick();
    await until(() => snacks(w) === 1);
    assert.deepStrictEqual(saved, [[null, w.now()]], 'that it has made something is on the disk before the call goes out');
    // It is killed there, and starts again.
    for (let i = 0; i < 4; i++) {
      const again = await timed({ dataDir: w.dataDir, start: w.now() + (i + 1) * 45 * MIN, readPlan: () => plan(30, 40) });
      try {
        await again.call('GET', '/v1/buddy?client=desktop');
        for (let n = 0; n < 3; n++) { again.go(2); await again.tick(); }
        assert.strictEqual(snacks(again), 0, `start ${i + 1}`);
      } finally { await again.close(); }
    }
  } finally { release(); await w.close(); }
});

test('on a disk that takes no more it makes nothing by itself, and does so when there is room again', async () => {
  const w = await evening({ replies: [thoughts({ diary: 'x', make: true })] });
  const full = `${file(w.dataDir, 'state.json')}.tmp`;
  const made = () => w.talker.calls.filter((c) => c.task === 'own:snack').length;
  try {
    w.go(30); await w.tick(); await w.morning(11); await w.hub.flush();
    fs.mkdirSync(full);
    w.go(1); await w.tick();
    const { mind, treat } = w.hub.state();
    assert.deepStrictEqual([made(), mind.make !== null, mind.madeAt, treat.current], [0, true, 0, null]);
    fs.rmdirSync(full);
    w.talker.next.push({ ok: true, work: { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall', size: 'snack' }, usage: USAGE });
    w.go(1); await w.tick();
    assert.deepStrictEqual([made(), w.hub.works().works.map((x) => x.title), w.hub.state().mind.make], [1, ['Drip'], null]);
  } finally { fs.rmSync(full, { recursive: true, force: true }); await w.close(); }
});

test('its day is thought over on the plan, whatever pays for its words, and not where there is no room on that', async () => {
  const api = { enabled: true, spentUsd: 5, capUsd: 5 };
  const over = async (more, used, route = 'api') => {
    const w = await evening({ apiStatus: () => api, ...more });
    try {
      assert.strictEqual((await w.call('POST', '/v1/buddy/settings', { route })).status, 200);
      // Its lane has nothing left for a word, or all it has: that is not asked.
      w.talker.mostUsd = (input) => { assert.notStrictEqual(input.task, 'day'); return 0.001; };
      w.used(used);
      w.go(30); await w.tick();
      return w.days().map((c) => c.route);
    } finally { await w.close(); }
  };
  assert.deepStrictEqual([await over({}, 30), await over({}, 30, 'plan'), await over({}, 100)], [['plan'], ['plan'], []]);
  // And where nobody is signed in with a plan there is nothing that could pay for it.
  let signedIn = true;
  const w = await evening({ apiStatus: () => ({ ...api, spentUsd: 0 }), planReady: () => signedIn });
  try {
    await w.call('POST', '/v1/buddy/settings', { route: 'api' });
    signedIn = false;
    w.go(30); await w.tick();
    assert.strictEqual(w.days().length, 0);
    signedIn = true;
    w.go(1); await w.tick();
    assert.deepStrictEqual(w.days().map((c) => c.route), ['plan']);
  } finally { await w.close(); }
});

test('for whoever stays at night it gets up and lights its lantern, and for whoever does so often at once', async () => {
  const w = await timed({ readPlan: () => plan(30, 40) });
  const look = async () => { await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); return w.hub.watchField().pose; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const nights = [];
    for (let i = 0; i < 8; i++) {
      // They were there in the evening, so that it is not glad to have them back.
      w.to(T0 + (i * 24 + 11.9) * 60 * MIN); await look();
      w.to(T0 + (i * 24 + 13.6) * 60 * MIN);
      const poses = [];
      for (const minutes of [0, 3, 3, 6, 6]) { w.go(minutes); poses.push(await look()); }
      nights.push(poses.join(' '));
    }
    assert.deepStrictEqual([nights[0], nights.at(-1)], ['asleep asleep stretching lantern lantern', 'stretching lantern lantern lantern lantern'], nights.join('\n'));
    w.go(59); await w.tick();
    assert.strictEqual(w.hub.watchField().pose, 'lantern');
    w.go(1); await w.tick();
    assert.strictEqual(w.hub.watchField().pose, 'asleep', 'and once they have gone to bed it sleeps');
  } finally { await w.close(); }
});

test('when it has grown there is a party for that, and the old ones come', async () => {
  const w = await evening();
  const party = async () => { const { party: p, sheets } = await w.body('/v1/garden'); return [p, sheets.before, sheets.old]; };
  const flags = async () => (await w.body('/v1/buddy/sheet?of=garden')).party !== null;
  const seen = (to = 'grown', method = 'POST') => w.call(method, `/v1/garden/party/${to}/seen`);
  const waits = async () => (await w.body('/v1/buddy')).waits;
  try {
    const genome = () => S.living(w.hub.state()).genome;
    // At night the flags are up, and nobody comes yet. It sleeps, as small as it was.
    w.go(35); await w.tick();
    const [later, asleep, nobody] = await party();
    assert.deepStrictEqual([later, nobody, await flags(), await waits()], [{ from: 'hatchling', to: 'grown', old: [], now: false }, {}, true, null]);
    const sleeps = await w.body('/v1/buddy/sheet?of=before');
    assert.deepStrictEqual([sleeps.key, sleeps.frames], [asleep, FR.buddySheet(genome(), { stage: 'hatchling', pose: 'asleep', mood: 'sleeping', dressed: null, shell: true }).frames]);
    await w.morning(10);
    const [now, before, old] = await party();
    assert.deepStrictEqual([now, old, await waits()], [{ from: 'hatchling', to: 'grown', old: [], now: true }, {}, 'party']);
    const was = await w.body('/v1/buddy/sheet?of=before');
    assert.deepStrictEqual([was.key, Object.keys(was.clips)], [before, ['now', 'walk', 'petted', 'poked']]);
    const small = FR.buddySheet(genome(), { stage: 'hatchling', pose: 'glad', mood: 'glad', dressed: null, shell: true });
    assert.deepStrictEqual(was.frames, small.frames, 'as it was when it grew: with the top of its shell');
    assert.deepStrictEqual([(await seen('grown', 'GET')).status, await seen('elder'), await seen('Grown')], [405, { status: 200, body: { party: now } }, { status: 404, body: { error: 'not found' } }]);
    assert.deepStrictEqual([await seen(), await seen()], [{ status: 200, body: { party: null } }, { status: 200, body: { party: null } }]);
    assert.deepStrictEqual([await party(), await flags(), await waits(), (await w.call('GET', '/v1/buddy/sheet?of=before')).status], [[null, null, {}], true, null, 404], 'the flags stay for that day');
    w.to(onDay(2, 0)); await w.tick();
    assert.strictEqual(await flags(), false);

    // Its child grows as well. While its parent waits to say goodbye there is no party.
    w.talker.next.push({ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } });
    w.to(onDay(2, 11)); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick();
    if (!w.hub.state().egg) { w.go(11); await w.call('POST', '/v1/buddy/poke'); await w.hub.settle(); }
    w.to(onDay(3, 11)); await w.call('GET', '/v1/buddy?client=desktop');
    w.talker.next.length = 0;
    w.talker.next.push({ ok: true, text: 'Hi.', usage: { inputTokens: GROWN, outputTokens: 0 } });
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    assert.strictEqual(w.hub.state().party, null);
    w.go(1); await w.tick();
    assert.deepStrictEqual([S.living(w.hub.state()).book.stage, (await party())[0], await waits()], ['grown', { from: 'hatchling', to: 'grown', old: [1], now: false }, 'goodbye']);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=old&generation=1')).status, 404);
    await w.call('POST', '/v1/garden/elders/1/home');
    const [then, , sheets] = await party();
    assert.deepStrictEqual([then.old, then.now, Object.keys(sheets)], [[1], true, ['1']]);
    assert.strictEqual((await w.body('/v1/buddy/sheet?of=old&generation=1')).key, sheets[1]);
    for (const q of ['old', 'old&generation=2', 'old&generation=9']) assert.strictEqual((await w.call('GET', `/v1/buddy/sheet?of=${q}`)).status, 404, q);
  } finally { await w.close(); }
});

/** What it brings back from a journey. */
const POSTCARD = { ok: true, work: { kind: 'postcard', title: 'The bay', scene: 'sea', tale: 'It was windy.', building: 'travel-museum', size: 'snack' }, usage: USAGE };
/** The hour [h] of the day [n] days after the one it hatched on. */
const onDay = (n, h) => T0 + ((n * 24) + h - 10) * 60 * MIN;
/** Days go by, from the [from]th to the [to]th after it hatched, with a tick by night, in the morning, at noon and in the evening: how it is at each noon. */
async function daysGoBy(w, from, to) {
  const noons = [];
  for (let n = from; n <= to; n++) for (const h of [3, 9, 12, 20]) { w.to(onDay(n, h)); await w.tick(); if (h === 12) noons.push(w.hub.watchField().pose); }
  return noons;
}
const callsOf = (w) => w.talker.calls.map((c) => c.task).slice(2);

test('while its person is away for long it sleeps by day as well, then it goes on a journey, and it is home when they are back', async () => {
  const thinks = thoughts({ diary: 'x' });
  const w = await evening({ replies: [thinks, thinks, thinks, POSTCARD] });
  const saved = [];
  const { say } = w.talker;
  w.talker.say = function (input) {
    if (input.task === 'trip:snack') saved.push(JSON.parse(fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8')).mind.madeAt);
    return say.call(this, input);
  };
  const garden = () => w.body('/v1/garden');
  try {
    assert.deepStrictEqual(await daysGoBy(w, 1, 5), ['idle', 'idle', 'idle', 'asleep', 'asleep']);
    assert.deepStrictEqual(callsOf(w), ['day', 'day', 'day'], 'it thinks no more days over by itself');
    assert.strictEqual((await w.body('/v1/buddy/sheet?of=meadow')).night, false, 'the sun is out all the same');
    assert.deepStrictEqual([await daysGoBy(w, 6, 6), saved], [['away'], [onDay(6, 9)]]);

    // A sign stands at its place. What it has made nobody hears of yet.
    const told = async (x) => {
      const { buddy, sheets, treat } = await x.body('/v1/buddy');
      const { key, ...sheet } = await x.body('/v1/buddy/sheet');
      assert.deepStrictEqual([buddy.mood.pose, buddy.mood.mood, sheets.peek, sheets.buddy, treat], ['away', 'travelling', null, key, null]);
      assert.deepStrictEqual(sheet, awaySheet(false));
      assert.deepStrictEqual([buddy.mood.popOut, buddy.mood.wander, buddy.mood.stroll], [false, false, false]);
      const g = await x.body('/v1/garden');
      assert.deepStrictEqual([g.works, g.news, g.sheets.bundle, g.buildings['travel-museum'].works, x.hub.watchField().calls, x.hub.watchField().treat], [[], [], null, 0, null, null]);
      for (const p of ['/v1/garden/works/w1', '/v1/buddy/sheet?of=work&id=w1', '/v1/buddy/sheet?of=bundle', '/v1/buddy/sheet?of=peek']) assert.strictEqual((await x.call('GET', p)).status, 404, p);
    };
    await told(w);
    assert.deepStrictEqual([...new Set(await daysGoBy(w, 7, 20))], ['away'], 'it stays away for as long as they do');
    assert.deepStrictEqual(callsOf(w), ['day', 'day', 'day', 'trip:snack']);
    const worksOf = (n) => (w.hub.state().days.find((d) => d.day === new Date(onDay(n, 0)).toISOString().slice(0, 10)) || {}).works;
    assert.strictEqual(worksOf(6), undefined, 'nor does the day it set out say so');
    // Also when the server starts again meanwhile.
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    const again = Object.assign(await timed({ dataDir: w.dataDir, start: onDay(21, 9), readPlan: () => plan(30, 40) }), { body: w.body });
    again.body = async (p) => (await again.call('GET', p)).body;
    try { await again.tick(); await told(again); assert.deepStrictEqual(again.talker.calls, []); } finally { await again.close(); }

    // They are back.
    w.to(onDay(21, 14));
    const { buddy, treat } = await w.body('/v1/buddy?client=android');
    assert.deepStrictEqual([buddy.mood.pose, buddy.mood.mood, treat.work.title, treat.own], ['glad', 'glad', 'The bay', true]);
    const { news, sheets, works } = await garden();
    assert.deepStrictEqual([news, works.map((x) => x.id)], [[{ id: 'w1', building: 'travel-museum', carried: false, trip: true }], ['w1']]);
    const bundle = await w.body('/v1/buddy/sheet?of=bundle');
    assert.deepStrictEqual([bundle.key, bundle.foot.length], [sheets.bundle, 2]);
    await w.call('POST', '/v1/garden/works/w1/carried');
    assert.deepStrictEqual([(await garden()).sheets.bundle, (await w.call('GET', '/v1/buddy/sheet?of=bundle')).status], [null, 404]);
    // Whatever else there is just then.
    const since = Math.floor(w.now() / 1000) - 3600;
    const next = async (minutes) => { w.go(minutes); w.look({ name: 'a', state: 'attention', stateSince: since }); return (await w.body('/v1/buddy?client=android')).buddy.mood.pose; };
    assert.deepStrictEqual([await next(4), await next(5), await next(2)], ['glad', 'glad', 'waiting']);
    await w.tick();
    assert.strictEqual(worksOf(21), 1, 'it is of the day it came home');
    assert.ok(S.living(w.hub.state()).memory.includes('My person was away for so long that I went on a journey. I came home when they were back, with a postcard called The bay.'));
  } finally { await w.close(); }
});

test('it stays at home while there is no room for that on the plan, for money, in a storm, and in a week in which it has made something', async () => {
  const thinks = thoughts({ diary: 'x' });
  const goes = async (more, prepare = async () => { }) => {
    const w = await evening({ replies: [thinks, thinks, thinks, POSTCARD], ...more });
    try { await prepare(w); const noons = await daysGoBy(w, 1, 7); return [noons.at(-1), callsOf(w).filter((c) => /trip|treat/.test(c)).join()]; } finally { await w.close(); }
  };
  assert.deepStrictEqual(await goes({}), ['away', 'trip:snack']);
  assert.deepStrictEqual(await goes({}, async (w) => w.used(95)), ['asleep', '']);
  assert.deepStrictEqual(await goes({}, async (w) => w.used(null)), ['asleep', '']);
  assert.deepStrictEqual(await goes({ apiStatus: () => ({ enabled: true, spentUsd: 0, capUsd: 5 }) }, (w) => w.call('POST', '/v1/buddy/settings', { route: 'api' })), ['asleep', '']);
  assert.deepStrictEqual(await goes({ readHost: async () => ({ load: 'strained', space: 'plenty' }) }), ['asleep', '']);
  // It had made something by itself the day after they were last there: the week is over on the eighth day.
  const w = await evening({ replies: [thoughts({ diary: 'x', make: true }), { ...POSTCARD, work: { ...POSTCARD.work, title: 'The hill' } }, thinks, thinks, POSTCARD] });
  try {
    const noons = await daysGoBy(w, 1, 9);
    assert.deepStrictEqual([noons.slice(-4), callsOf(w)], [['asleep', 'asleep', 'away', 'away'], ['day', 'own:snack', 'day', 'day', 'trip:snack']]);
    assert.deepStrictEqual((await w.body('/v1/garden')).works.map((x) => x.title), ['The hill'], 'and that one is there to be seen');
  } finally { await w.close(); }
  // One that has just hatched has never been out of its garden.
  const small = await timed({ readPlan: () => plan(30, 40) });
  try {
    await small.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.deepStrictEqual([(await daysGoBy(small, 1, 9)).at(-1), small.talker.calls.some((c) => c.task === 'trip:snack')], ['asleep', false]);
  } finally { await small.close(); }
});

test('a journey is one call, whatever comes of it, and none because somebody has set the clock', async () => {
  const thinks = thoughts({ diary: 'x' });
  const w = await evening({ replies: [thinks, thinks, thinks, { ok: false, error: 'nothing left after cleaning', usage: USAGE }] });
  const trips = () => w.talker.calls.filter((c) => c.task === 'trip:snack').length;
  try {
    assert.deepStrictEqual([(await daysGoBy(w, 1, 12)).at(-1), trips(), (await w.body('/v1/buddy')).treat], ['asleep', 1, null], 'nothing came of it, and nobody is told');
    w.talker.next.push(POSTCARD);
    assert.deepStrictEqual([await daysGoBy(w, 13, 13), trips()], [['away'], 2], 'a week later it may set out again');
  } finally { await w.close(); }
  const set = await evening({ replies: [thinks, thinks] });
  try {
    await set.morning(11);
    const poses = [];
    set.set(8 * 24 * 60);
    for (let i = 0; i < 3; i++) { set.go(25); await set.tick(); poses.push(set.hub.watchField().pose); }
    assert.deepStrictEqual([poses, callsOf(set).includes('trip:snack')], [['glad', 'idle', 'idle'], false], 'they were there an hour ago');
  } finally { await set.close(); }
});

/** What a file of the buddy's says after [change], between two runs. */
function rewrite(dataDir, name, change) {
  const raw = JSON.parse(fs.readFileSync(file(dataDir, name), 'utf8'));
  change(raw);
  fs.writeFileSync(file(dataDir, name), JSON.stringify(raw));
}
const BOTH = ['state.json', 'state.backup.json'];

test('a file that does not say when its person was there sends it nowhere, and nobody is told that they were away', async () => {
  const w = await evening();
  await w.morning(11); await w.close();
  for (const name of BOTH) rewrite(w.dataDir, name, (s) => { s.hatch.at -= 9 * DAY; s.family[0].bornAt -= 9 * DAY; for (const k of ['rest', 'trip', 'party']) delete s[k]; });
  const next = await timed({ dataDir: w.dataDir, start: w.now() + 3 * MIN, readPlan: () => plan(30, 40) });
  try {
    const poses = [];
    for (let i = 0; i < 6; i++) { next.go(15); await next.tick(); poses.push(next.hub.watchField().pose); }
    assert.ok(!poses.some((p) => p === 'asleep' || p === 'away'), poses.join());
    assert.ok(!next.talker.calls.some((c) => c.task === 'trip:snack'));
    const { buddy } = (await next.call('GET', '/v1/buddy?client=desktop')).body;
    assert.ok(buddy.mood.pose !== 'glad' && !S.living(next.hub.state()).memory.some((m) => /was away for/.test(m)));
  } finally { await next.close(); }
});

test('a clock that is days wrong when the server starts sends it nowhere, and has it make nothing twice', async () => {
  const w = await evening();
  await w.morning(11); await w.close();
  const own = (x) => x.talker.calls.filter((c) => /snack/.test(c.task)).length;
  const run = async (dataDir, start, test) => {
    const x = await timed({ dataDir, start, readPlan: () => plan(30, 40), talker: fakeTalker(Array.from({ length: 4 }, () => POSTCARD)) });
    try { await test(x); } finally { await x.close(); }
  };
  const copyOf = (change = () => { }) => { const to = scratch(); fs.cpSync(path.join(w.dataDir, 'buddy'), path.join(to, 'buddy'), { recursive: true }); for (const name of BOTH) rewrite(to, name, change); return to; };
  // Ten days ahead, and set right after half an hour: they were there an hour ago.
  await run(copyOf(), w.now() + 60 * MIN + 10 * DAY, async (x) => {
    for (let i = 0; i < 6; i++) { x.go(5); await x.tick(); }
    assert.strictEqual(own(x), 0);
    x.set(-10 * 24 * 60); x.go(5); await x.tick();
    assert.deepStrictEqual([own(x), x.hub.watchField().pose === 'asleep', x.hub.state().trip], [0, false, null]);
  });
  // Eight days behind: what it made the day before is still to come by that, and was made all the same.
  const wants = (s) => { Object.assign(s.mind, { make: w.now(), madeAt: w.now() - DAY }); };
  await run(copyOf(wants), w.now() - 8 * DAY, async (x) => {
    for (let i = 0; i < 6; i++) { x.go(5); await x.call('GET', '/v1/buddy?client=desktop'); await x.tick(); }
    x.set(8 * 24 * 60);
    for (let i = 0; i < 6; i++) { x.go(5); await x.call('GET', '/v1/buddy?client=desktop'); await x.tick(); }
    assert.deepStrictEqual([own(x), x.hub.state().mind.make !== null], [0, true]);
  });
  // What it makes while the clock is wrong it has made then: how long ago that is is known when the clock is right.
  await run(copyOf((s) => { s.mind.make = w.now(); }), w.now() - 8 * DAY, async (x) => {
    for (let i = 0; i < 12 && !own(x); i++) { x.go(5); await x.tick(); }
    const at = x.now();
    x.set(8 * 24 * 60); x.go(5); await x.tick();
    assert.deepStrictEqual([own(x), x.hub.state().mind.madeAt], [1, at + 8 * DAY]);
  });
  // They were there while it was a year ahead. After an hour that is not taken for a time to come any more, and it goes to bed.
  await run(copyOf((s) => { s.rest.seenAt = w.now() + 365 * DAY; }), w.now() + 6 * 60 * MIN, async (x) => {
    x.go(30); await x.tick();
    assert.ok(x.hub.state().rest.seenAt > x.now());
    x.go(31); await x.tick();
    assert.strictEqual(x.hub.state().rest.seenAt, x.now());
    x.to(onDay(1, 23)); await x.tick();
    assert.strictEqual(x.hub.watchField().pose, 'asleep');
  });
});

test('a clock that is behind for hours after a start makes nothing long ago that has just been', async () => {
  const w = await evening();
  await w.morning(11); await w.close();
  const lives = async ({ behind, hours, looks }) => {
    const dataDir = scratch();
    fs.cpSync(path.join(w.dataDir, 'buddy'), path.join(dataDir, 'buddy'), { recursive: true });
    for (const name of BOTH) rewrite(dataDir, name, (s) => { Object.assign(s.mind, { make: w.now(), madeAt: w.now() - DAY }); });
    const x = await timed({ dataDir, start: w.now() + 60 * MIN - behind * DAY, readPlan: () => plan(30, 40), talker: fakeTalker(Array.from({ length: 4 }, () => POSTCARD)) });
    const on = async (steps) => { for (let i = 0; i < steps; i++) { x.go(5); if (looks) await x.call('GET', '/v1/buddy?client=desktop'); await x.tick(); } };
    try {
      await on(hours * 12);
      x.set(behind * 24 * 60);
      await on(12);
      return [x.talker.calls.filter((c) => /snack/.test(c.task)).length, x.hub.state().trip, S.living(x.hub.state()).memory.filter((m) => /away/.test(m)).length];
    } finally { await x.close(); }
  };
  for (const how of [{ behind: 400, hours: 3 }, { behind: 6, hours: 3 }, { behind: 8, hours: 2, looks: true }, { behind: 400, hours: 2, looks: true }]) assert.deepStrictEqual(await lives(how), [0, null, 0], JSON.stringify(how));
});

test('what it makes by itself is never paid for in money, also when its person has just chosen that for its words', async () => {
  const w = await evening({ replies: [thoughts({ diary: 'x', make: true }), POSTCARD], apiStatus: () => ({ enabled: true, spentUsd: 0, capUsd: 5 }) });
  const held = `${file(w.dataDir, 'state.json')}.tmp`;
  try {
    w.go(30); await w.tick(); await w.morning(11); await w.hub.flush();
    // It waits for the disk before it begins, and meanwhile they choose.
    fs.mkdirSync(held);
    w.go(1); await w.hub.tick();
    assert.strictEqual(w.hub.state().treat.current.own, true);
    assert.strictEqual((await w.call('POST', '/v1/buddy/settings', { route: 'api' })).status, 200);
    fs.rmdirSync(held);
    await w.hub.settle();
    assert.deepStrictEqual(w.talker.calls.filter((c) => c.task === 'own:snack').map((c) => c.route), ['plan']);
  } finally { fs.rmSync(held, { recursive: true, force: true }); await w.close(); }
});

test('when its person is back after a long time it thinks that day over, and none it has slept through', async () => {
  const thinks = thoughts({ diary: 'x' });
  const w = await evening({ replies: [thinks, thinks, thinks, thinks] });
  try {
    await daysGoBy(w, 1, 4);
    w.to(onDay(5, 20.5)); await w.call('GET', '/v1/buddy?client=desktop');
    for (const minutes of [1, 20, 30]) { w.go(minutes); await w.tick(); }
    assert.strictEqual(w.days().length, 3);
    for (const minutes of [30, 60, 600]) { w.go(minutes); await w.tick(); }
    assert.deepStrictEqual(w.days().map((c) => c.day.day), ['2026-12-22', '2026-12-23', '2026-12-24', '2026-12-27']);
  } finally { await w.close(); }
});

test('whoever looks in at night a second time after a start of the server does not get it up', async () => {
  const w = await evening();
  w.to(onDay(1, 2)); await w.tick();
  assert.strictEqual((await w.body('/v1/buddy?client=android')).buddy.mood.pose, 'asleep');
  await w.close();
  const next = await timed({ dataDir: w.dataDir, start: w.now() + 2 * MIN, readPlan: () => plan(30, 40) });
  try {
    await next.tick();
    const look = async () => (await next.call('GET', '/v1/buddy?client=android')).body.buddy.mood.pose;
    assert.strictEqual(await look(), 'asleep');
    next.go(4); assert.strictEqual(await look(), 'asleep');
    next.go(1); assert.notStrictEqual(await look(), 'asleep', 'for whoever stays it does');
  } finally { await next.close(); }
});

test('a power cut that takes back the last save of its state leaves it on its journey, with what it has made there', async () => {
  const thinks = thoughts({ diary: 'x' });
  const w = await evening({ replies: [thinks, thinks, thinks, POSTCARD] });
  await daysGoBy(w, 1, 5);
  assert.ok(await w.hub.flush(SLOW_DISK_MS));
  const before = fs.readFileSync(file(w.dataDir, 'state.json'), 'utf8');
  // Its copy is of the moment it set out, as that is on the disk itself.
  const copy = file(w.dataDir, 'state.backup.json');
  let began = null;
  const { say } = w.talker;
  w.talker.say = async function (input) {
    if (input.task === 'trip:snack') { await until(() => JSON.parse(fs.readFileSync(copy, 'utf8')).mind.madeAt > 0); began = fs.readFileSync(copy, 'utf8'); }
    return say.call(this, input);
  };
  assert.deepStrictEqual(await daysGoBy(w, 6, 6), ['away']);
  await w.close();
  fs.writeFileSync(file(w.dataDir, 'state.json'), before);
  fs.writeFileSync(copy, began);
  const next = await timed({ dataDir: w.dataDir, start: onDay(7, 11), readPlan: () => plan(30, 40) });
  try {
    next.go(5); await next.tick();
    const { works, news } = (await next.call('GET', '/v1/garden')).body;
    assert.deepStrictEqual([next.hub.watchField().pose, works, news], ['away', [], []]);
    assert.deepStrictEqual((await next.call('GET', '/v1/buddy?client=desktop')).body.buddy.mood.pose, 'glad');
    assert.deepStrictEqual((await next.call('GET', '/v1/garden')).body.news, [{ id: 'w1', building: 'travel-museum', carried: false, trip: true }]);
  } finally { await next.close(); }
});

test('a phone is told what it would call its person for, and whether this is a time for that', async () => {
  const calls = (w) => w.hub.watchField().calls;
  const hash = (w) => w.hub.withBuddy({ hash: 'abc' }).hash;
  const text = 'May I paint the silo?';
  const w = await evening({ replies: [thoughts({ diary: 'x', idea: { text, size: 'snack' } })] });
  const idea = { egg: false, made: null, idea: { seq: 1, text } };
  try {
    w.go(30); await w.tick();
    assert.strictEqual(calls(w), null, 'it has had an idea, and does not say so at night');
    await w.morning(11, false);
    assert.deepStrictEqual(calls(w), { ...idea, quiet: false }, 'nobody needs to be there for it to ask');
    const asked = hash(w);
    await w.call('GET', '/v1/buddy?client=desktop');
    assert.deepStrictEqual(calls(w), { ...idea, quiet: true }, 'they are here');
    // They come and go all day, and no phone that waits for something new is woken for that.
    assert.strictEqual(hash(w), asked);
    w.go(5); await w.tick();
    assert.deepStrictEqual([calls(w).quiet, hash(w)], [false, asked]);
    await w.call('POST', '/v1/buddy/hush', { minutes: 30 });
    w.go(6); await w.tick();
    assert.strictEqual(calls(w).quiet, true);
    w.go(30); await w.tick();
    assert.strictEqual(calls(w).quiet, false);
    w.to(onDay(1, 21.5)); await w.tick();
    assert.strictEqual(calls(w).quiet, true, 'it is asleep');
    assert.strictEqual(hash(w), asked);
    assert.strictEqual((await w.call('POST', '/v1/buddy/idea', { seq: 1, go: false })).status, 200);
    assert.deepStrictEqual([calls(w), hash(w) === asked], [null, false], 'that it is over is news, at whatever hour');
  } finally { await w.close(); }
  // Something it has made without being asked, until that has been seen.
  const tune = { ok: true, work: { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall', size: 'snack' }, usage: USAGE };
  const m = await evening({ replies: [thoughts({ diary: 'x', make: true }), { ok: true, text: 'Good morning.', usage: USAGE }, tune] });
  try {
    m.go(30); await m.tick(); await m.morning(11); m.go(1); await m.tick();
    const made = { egg: false, made: { id: 'w1', kind: 'tune', title: 'Drip' }, idea: null };
    assert.deepStrictEqual(calls(m), { ...made, quiet: true }, 'they are here while it makes that');
    const here = hash(m);
    m.go(5); await m.tick();
    assert.deepStrictEqual([calls(m), hash(m) === here], [{ ...made, quiet: false }, false], 'and once they have gone a phone hears of it');
    await m.call('POST', '/v1/garden/works/w1/seen');
    assert.strictEqual(calls(m), null);
    m.talker.next.push(tune);
    await m.call('POST', '/v1/buddy/treat', { size: 'snack' }); await m.hub.settle();
    assert.strictEqual(calls(m), null, 'of what it was given a treat for they know');
  } finally { await m.close(); }
  // Its egg, once that can hatch.
  const old = await timed({ talker: oldAtOnce() });
  try {
    await old.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await old.tick();
    assert.ok(old.hub.state().egg);
    old.to(onDay(1, 5.9)); await old.tick();
    assert.strictEqual(calls(old), null);
    old.to(onDay(1, 6)); await old.tick();
    assert.deepStrictEqual(calls(old), { egg: true, made: null, idea: null, quiet: true });
    old.to(onDay(1, 9)); await old.tick();
    assert.strictEqual(calls(old).quiet, false);
    await old.call('POST', '/v1/buddy/hatch', { client: 'android' });
    assert.strictEqual(calls(old), null);
  } finally { await old.close(); }
});

test('its egg is told of nothing at night, also not while it walks by the light of its lantern', async () => {
  const dataDir = scratch();
  let s = S.hatch(S.freshState({ seed: 'ab'.repeat(32), now: T0 - 9 * 24 * 60 * MIN }), { client: 'desktop', now: T0 - 9 * 24 * 60 * MIN }).state;
  s = S.writeLife(s, 10_000, T0).state;
  s.days = Array.from({ length: 8 }, (_, i) => ({ day: new Date(T0 - (8 - i) * 24 * 60 * MIN).toISOString().slice(0, 10), bed: i, kind: 'calm', visits: 1, late: 4 }));
  const works = Array.from({ length: 9 }, (_, i) => ({ id: `w${i + 1}`, at: T0 + i, generation: 1, maker: 'Veneiu', kind: 'painting', title: `Pears ${i + 1}`, palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum', size: 'snack' }));
  fs.mkdirSync(path.join(dataDir, 'buddy'), { recursive: true });
  for (const [name, value] of [['state.json', s], ['works.json', { v: 1, seq: 9, works }]]) fs.writeFileSync(file(dataDir, name), JSON.stringify(value));
  const w = await timed({ dataDir, readPlan: () => plan(30, 40) });
  const told = () => w.hub.state().egg.told.length;
  try {
    await w.call('GET', '/v1/buddy?client=desktop');
    await w.tick();
    assert.strictEqual(told(), 1);
    const poses = [];
    w.to(T0 + 13.5 * 60 * MIN);
    for (let i = 0; i < 12; i++) { w.go(5); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); poses.push(w.hub.watchField().pose); }
    assert.ok(poses.includes('lantern'), `${poses}`);
    assert.strictEqual(told(), 1);
    w.to(NEXT_DAY); await w.tick();
    assert.strictEqual(told(), 2);
  } finally { await w.close(); }
});

test('a clock that is wrong for a moment leaves no day behind that never was', async () => {
  const w = await timed();
  const days = () => w.hub.state().days.map((d) => [d.day, d.kind]);
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (const wrong of [Date.UTC(1970, 0, 1), Date.UTC(2040, 4, 5), T0 - 30 * 60 * MIN]) {
      w.at(wrong); await w.tick(); await w.call('GET', '/v1/buddy?client=desktop'); await w.hub.flush(SLOW_DISK_MS);
      w.at(T0 + MIN); await w.tick(); await w.hub.flush(SLOW_DISK_MS);
      assert.deepStrictEqual(days(), [['2026-12-22', null]], new Date(wrong).toISOString());
    }
    // A day ahead: today is no day that is over.
    w.at(NEXT_DAY); await w.tick();
    w.at(T0 + MIN); await w.tick();
    assert.deepStrictEqual(days(), [['2026-12-22', null], ['2026-12-23', null]]);
    w.at(NEXT_DAY); await w.tick(); w.go(5); await w.tick();
    assert.deepStrictEqual(days(), [['2026-12-22', 'special'], ['2026-12-23', null]]);
  } finally { await w.close(); }
});

test('what keeps the server busy at night makes no stormy day of it, and an alert does', async () => {
  for (const [severity, storm] of [['none', false], ['critical', true]]) {
    const w = await timed({ readHost: async () => ({ load: 'strained', space: 'plenty' }) });
    try {
      await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
      w.to(Date.UTC(2026, 11, 23, 2));
      for (let i = 0; i < 40; i++) { w.hub.noteEvent('server.alerts', { count: 1, severity }); w.go(1); await w.tick(); await new Promise((ok) => setImmediate(ok)); }
      assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=garden')).body.weather, 'storm', 'there is one, for whoever looks');
      w.go(30 * 60); await w.tick();
      const { kind } = w.hub.state().days.find((d) => d.day === '2026-12-23');
      assert.strictEqual(kind, storm ? 'stormy' : 'quiet', severity);
    } finally { await w.close(); }
  }
});

test('a fog that nobody can have seen, in the night, is no part of its day', async () => {
  const w = await timed({ readHost: async () => ({ load: 'calm', space: 'short' }) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const passes = async (minutes) => { for (let i = 0; i < minutes; i++) { w.go(1); await w.tick(); await new Promise((ok) => setImmediate(ok)); } };
    const fog = () => { w.hub.flush(1); const d = w.hub.state().days.find((x) => x.day === '2026-12-23'); return (d && d.fog) || 0; };
    w.to(Date.UTC(2026, 11, 23, 2));
    await passes(40);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=garden')).body.weather, 'fog', 'there is one, for whoever looks');
    assert.strictEqual(fog(), 0);
    w.to(Date.UTC(2026, 11, 23, 12));
    await passes(40);
    assert.ok(fog() >= 30 && fog() <= 60, `${fog()} minutes`);
  } finally { await w.close(); }
});

test('it has the seasons of where its server is, or of where it hatched if that is nowhere, until it is given a place', async () => {
  const season = async (w) => (await w.call('GET', '/v1/buddy/sheet?of=garden')).body.season;
  for (const [serverZone, tz, is] of [['UTC', 'Australia/Sydney', 'summer'], ['Australia/Sydney', undefined, 'summer'], ['Australia/Sydney', 'Europe/Berlin', 'summer'], ['Europe/Berlin', 'Australia/Sydney', 'winter']]) {
    const w = await setup({ serverZone });
    try {
      await w.call('POST', '/v1/buddy/hatch', { client: 'android', tz });
      assert.deepStrictEqual([await season(w), (await w.call('GET', '/v1/buddy')).body.settings.hemisphere], [is, is === 'summer' ? 'south' : 'north'], `${tz} on a server in ${serverZone}`);
      const { settings } = (await w.call('POST', '/v1/buddy/settings', { place: is === 'summer' ? OSLO : JAMESTOWN })).body;
      assert.deepStrictEqual([await season(w), settings.hemisphere, settings.zone], is === 'summer' ? ['winter', 'north', 'Europe/Oslo'] : ['summer', 'south', 'Atlantic/St_Helena']);
      assert.strictEqual((await w.call('POST', '/v1/buddy/settings', { place: null })).body.settings.place, null);
      assert.strictEqual(await season(w), is);
    } finally { await w.close(); }
  }
});

test('a work is nowhere to be seen before it is news', async () => {
  const w = await setup({ talker: fakeTalker([{ ok: true, work: { kind: 'painting', title: 'Pears', palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum', size: 'snack' }, usage: USAGE }]) });
  const { rename } = fs.promises;
  let open;
  const slow = new Promise((ok) => { open = ok; });
  const seen = async () => { const g = (await w.call('GET', '/v1/garden')).body; return [g.works.length, Object.keys(houses(g)).length, g.buildings['art-museum'].works, g.news.length, g.family[0].works]; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    let writing;
    const begun = new Promise((ok) => { writing = ok; });
    fs.promises.rename = async (from, to) => { if (to.endsWith('works.json')) { writing(); await slow; } return rename.call(fs.promises, from, to); };
    await w.call('POST', '/v1/buddy/treat', { size: 'snack' });
    await begun;
    assert.deepStrictEqual([await seen(), (await w.call('GET', '/v1/garden/works/w1')).status, (await w.call('GET', '/v1/buddy')).body.treat.state], [[0, 0, 0, 0, 0], 404, 'cooking']);
    open();
    await w.hub.settle();
    assert.deepStrictEqual([await seen(), (await w.call('GET', '/v1/garden/works/w1')).status], [[1, 1, 1, 1, 1], 200]);
  } finally { open(); fs.promises.rename = rename; await w.close(); }
});

test('bees come by in a busy hour and a snail in a slow one, by day and not in a storm', async () => {
  let host = { load: 'normal', space: 'plenty' };
  const w = await timed({ talker: fakeTalker(), readHost: async () => host });
  const guests = async () => { const g = (await w.call('GET', '/v1/garden')).body; return [[...new Set(g.guests.map((x) => x.kind))].sort().join(' '), g.sheets.guests]; };
  try {
    assert.deepStrictEqual(await guests(), ['', null], 'in winter there are only robins');
    await w.call('POST', '/v1/buddy/settings', { place: JAMESTOWN });
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.call('POST', '/v1/buddy/settings', { place: JAMESTOWN });
    w.look({ name: 'a', state: 'idle' });
    await w.tick();
    const [most, key] = await guests();
    assert.strictEqual(most, 'butterfly');
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=guests')).body.key, key);
    for (let i = 0; i < 5; i++) { w.look({ name: 'a', state: 'running' }); w.look({ name: 'a', state: 'idle' }); }
    w.go(1); w.look({ name: 'a', state: 'idle' }); await w.tick();
    assert.strictEqual((await guests())[0], 'bee');
    // They do not leave as soon as it is a little quieter, and an hour later they have.
    for (let i = 0; i < 61; i++) { w.go(1); w.look({ name: 'a', state: 'idle' }); }
    await w.tick();
    assert.strictEqual((await guests())[0], 'butterfly snail');
    host = { load: 'strained', space: 'plenty' };
    await w.tick(); await new Promise((ok) => setImmediate(ok)); await w.tick();
    assert.deepStrictEqual(await guests(), ['', null]);
    host = { load: 'normal', space: 'plenty' };
    await w.tick(); await new Promise((ok) => setImmediate(ok)); await w.tick();
    assert.strictEqual((await guests())[0], 'butterfly snail');
    w.go(13 * 60);
    assert.deepStrictEqual(await guests(), ['', null], 'and at night they are all at home');
  } finally { await w.close(); }
});

test('the garden has the season its person has, and a storm or fog only while the server is in trouble', async () => {
  let host = { load: 'normal', space: 'plenty' };
  let asked = 0;
  const w = await timed({ readHost: async () => { asked++; if (host instanceof Error) throw host; return host; } });
  const sky = async () => {
    const [garden, meadow] = await Promise.all(['garden', 'meadow'].map(async (of) => (await w.call('GET', `/v1/buddy/sheet?of=${of}`)).body));
    assert.strictEqual((await w.call('GET', '/v1/garden')).body.sheets.garden, garden.key);
    assert.deepStrictEqual([garden.season, garden.weather, garden.air], [meadow.season, meadow.weather, meadow.air]);
    return [garden.season, garden.weather];
  };
  const settled = async () => { await w.tick(); await new Promise((r) => setTimeout(r, 5)); await w.tick(); };
  try {
    host = { load: 'strained', space: 'short' };
    await settled();
    assert.deepStrictEqual([await sky(), asked], [['winter', null], 0], 'before it hatches nobody looks');
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    host = { load: 'normal', space: 'plenty' };
    await settled();
    assert.ok(asked > 0);
    assert.deepStrictEqual(await sky(), ['winter', null]);
    for (const [now, weather] of [[{ load: 'strained', space: 'plenty' }, 'storm'], [{ load: 'busy', space: 'short' }, 'fog'], [{ load: 'strained', space: 'short' }, 'storm'], [{ load: 'busy', space: 'plenty' }, null]]) {
      host = now;
      await settled();
      assert.deepStrictEqual(await sky(), ['winter', weather], JSON.stringify(now));
    }
    // What nobody can measure any more is over after a while, and a look that fails is said and not repeated in a row.
    host = { load: 'strained', space: 'plenty' };
    await settled();
    host = new Error('no such file');
    await settled();
    assert.deepStrictEqual(await sky(), ['winter', 'storm']);
    w.go(6);
    await settled();
    assert.deepStrictEqual(await sky(), ['winter', null]);
    assert.ok(w.logs.some((l) => l.includes('could not look at the server: no such file')));

    await w.call('POST', '/v1/buddy/settings', { place: CAPE_TOWN });
    assert.deepStrictEqual(await sky(), ['summer', null], 'where it is summer now');
    w.go(100 * 24 * 60);
    assert.deepStrictEqual(await sky(), ['autumn', null]);
    // Near the equator no tree loses its leaves.
    await w.call('POST', '/v1/buddy/settings', { place: JAMESTOWN });
    assert.deepStrictEqual(await sky(), ['summer', null]);
  } finally { await w.close(); }
});

test('a look at a disk that does not answer is not asked again, and holds nothing up', async () => {
  let asked = 0;
  const w = await timed({ readHost: () => { asked++; return new Promise(() => { }); } });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let i = 0; i < 3; i++) { w.go(1); await w.tick(); }
    assert.strictEqual(asked, 1);
    assert.strictEqual(w.lines()[0], 'hatched', 'it has said its first words all the same');
  } finally { await w.close(); }
});

test('a house has another floor with its fifth work and with its tenth, and that is seen from outside', async () => {
  assert.deepStrictEqual([0, 1, 4, 5, 9, 10, 2000].map(floorsFor), [0, 1, 1, 2, 2, 3, 3]);
  const [dataDir, a] = [scratch(), await setup()];
  let bare;
  try { bare = JSON.parse(JSON.stringify(a.hub.works())); } finally { await a.close(); }
  const made = (n) => Array.from({ length: n }, (_, i) => ({ id: `w${i + 1}`, at: T0 + i, startedAt: T0, generation: 1, maker: 'Veneiu', kind: 'text', title: `Work ${i + 1}`, body: 'One.', building: 'library', size: 'snack' }));
  const keys = [];
  for (const [n, floors, newKey] of [[4, 1, true], [5, 2, true], [9, 2, false], [10, 3, true], [2000, 3, false]]) {
    fs.mkdirSync(path.join(dataDir, 'buddy'), { recursive: true });
    for (const f of ['works.json', 'works.backup.json']) fs.writeFileSync(file(dataDir, f), JSON.stringify({ ...bare, seq: n, works: made(n) }));
    const w = await setup({ dataDir });
    try {
      const { body } = await w.call('GET', '/v1/garden');
      assert.deepStrictEqual(body.buildings.library, { works: n, floors });
      assert.strictEqual(body.sheets.garden !== keys.at(-1), newKey, `${n} works`);
      keys.push(body.sheets.garden);
      // What it says about all of it is packed as well, for whoever can unpack it.
      if (n === 2000) {
        const long = (headers) => new Promise((ok, no) => { http.get(`${w.base}/v1/garden`, { headers }, (res) => { let sum = 0; res.on('data', (d) => { sum += d.length; }).on('end', () => ok([res.headers['content-encoding'], sum])); }).on('error', no); });
        const [plain, packed] = [await long({}), await long({ 'accept-encoding': 'gzip' })];
        assert.deepStrictEqual([plain[0], packed[0]], [undefined, 'gzip']);
        assert.ok(packed[1] * 3 < plain[1], `${packed[1]} of ${plain[1]}`);
      }
    } finally { await w.close(); }
  }
});

test('without its pictures it cannot be drawn, and everything else goes on', () => {
  const at = scratch();
  fs.cpSync(path.join(__dirname, '..', 'lib'), at, { recursive: true });
  const hub = path.join(at, 'buddy', 'hub.js');
  const start = () => execFileSync(process.execPath, ['-e', `process.stdout.write(typeof require(${JSON.stringify(hub)}).createHub)`], { encoding: 'utf8' });
  fs.mkdirSync(path.join(at, 'buddy', 'drawn', 'older'));
  assert.strictEqual(start(), 'function', 'with something else among them');
  fs.rmSync(path.join(at, 'buddy', 'drawn'), { recursive: true });
  assert.strictEqual(start(), 'function', 'without them');
});

test('a part of a room has a name of its own, also after an older copy was put back, and on another server', async () => {
  const painting = (title) => ({ ok: true, work: { kind: 'painting', title, palette: ['#bfe3f2', '#9fc646'], rows: Array(8).fill('01010101'), building: 'art-museum', size: 'snack' }, usage: USAGE });
  const hang = async (w, title) => {
    w.talker.next.push(painting(title));
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 202);
    await w.hub.settle();
    const { key, places } = (await w.call('GET', '/v1/buddy/sheet?of=room&house=art-museum&part=0')).body;
    assert.deepStrictEqual(places.map((q) => [q.id, q.title]), [['w1', title]]);
    return key;
  };
  const [dataDir, older] = [scratch(), scratch()];
  const keys = [];
  const a = await setup({ dataDir });
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.ok(await a.hub.flush(SLOW_DISK_MS));
    fs.cpSync(dataDir, older, { recursive: true });
    keys.push(await hang(a, 'Monday'));
  } finally { await a.close(); }
  const b = await setup({ dataDir: older, start: T0 + MIN });
  try {
    assert.strictEqual(b.hub.state().seed, a.hub.state().seed);
    keys.push(await hang(b, 'Tuesday'));
  } finally { await b.close(); }
  const c = await setup();
  try { await c.call('POST', '/v1/buddy/hatch', { client: 'desktop' }); keys.push(await hang(c, 'Monday')); } finally { await c.close(); }
  assert.strictEqual(new Set(keys).size, 3, `${keys}`);
  // Changed by hand in its file, with its number and its hour left as they were, it is another picture as well.
  for (const f of ['works.json', 'works.backup.json']) if (fs.existsSync(file(dataDir, f))) fs.writeFileSync(file(dataDir, f), fs.readFileSync(file(dataDir, f), 'utf8').replace('#9fc646', '#9fc647'));
  const d = await setup({ dataDir, start: T0 + 2 * MIN });
  try {
    const { key, places } = (await d.call('GET', '/v1/buddy/sheet?of=room&house=art-museum&part=0')).body;
    assert.deepStrictEqual(places.map((q) => [q.id, q.title]), [['w1', 'Monday']]);
    assert.ok(!keys.includes(key), key);
    assert.strictEqual((await d.call('GET', '/v1/garden')).body.rooms['art-museum'].parts[0], key, 'the same in the list');
  } finally { await d.close(); }
});

test('a big picture travels packed to whoever can unpack it', async () => {
  const w = await setup();
  const raw = (encoding, of = 'garden') => new Promise((ok, no) => {
    http.get(`${w.base}/v1/buddy/sheet?of=${of}`, { headers: encoding ? { 'accept-encoding': encoding } : {} }, (res) => {
      const got = [];
      res.on('data', (d) => got.push(d)).on('end', () => ok({ as: res.headers['content-encoding'], long: Number(res.headers['content-length']), body: Buffer.concat(got) })).on('error', no);
    }).on('error', no);
  });
  try {
    const plain = await raw();
    assert.deepStrictEqual([plain.as, plain.long], [undefined, plain.body.length]);
    assert.ok(plain.body.length > 500_000);
    for (const can of ['gzip', 'gzip, deflate', 'br;q=1.0, GZIP;q=0.5']) {
      const packed = await raw(can);
      assert.deepStrictEqual([packed.as, packed.long], ['gzip', packed.body.length], can);
      assert.ok(packed.body.length < 130_000, `${packed.body.length}`);
      assert.ok(require('node:zlib').gunzipSync(packed.body).equals(plain.body));
    }
    for (const cannot of ['identity', 'br', 'gzip;q=0', 'gzip;q=0.0, br', 'x-gzipped']) assert.strictEqual((await raw(cannot)).as, undefined, cannot);
  } finally { await w.close(); }
});

test('a snack needs no warning while there is room; a failed treat says why, in words for a person', async () => {
  const why = [
    ['work refused: no JSON object', 'what came back was of no use'], ['refused', 'what came back was of no use'],
    ['it took too long', 'it took too long'], ['stopping', 'the server was stopping'],
  ];
  const w = await setup({ talker: fakeTalker([{ ok: true, text: 'Hi.', usage: USAGE }, ...why.map(([error]) => ({ ok: false, error }))]) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.hub.tick();
    await w.hub.settle();
    for (const [error, said] of why) {
      const go = await w.call('POST', '/v1/buddy/treat', { size: 'snack' });
      assert.strictEqual(go.status, 202);
      await w.hub.settle();
      const t = w.hub.state().treat.current;
      assert.deepStrictEqual([t.state, t.error], ['failed', said], error);
    }
    assert.strictEqual(w.hub.works().works.length, 0);
  } finally { await w.close(); }
});

test('the API route: refused without a lane, warned with its spend when there is one', async () => {
  let api = { enabled: false };
  const w = await setup({ apiStatus: () => api });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const s = await w.call('POST', '/v1/buddy/settings', { route: 'api' });
    assert.deepStrictEqual([s.body.settings.route, s.body.ready, s.body.routes.api], ['api', false, false]);
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 409);
    await w.hub.tick();
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, 0, 'no lane, no words');
    api = { enabled: true, spentUsd: 0.42, capUsd: 5 };
    const ask = await w.call('POST', '/v1/buddy/treat', { size: 'feast' });
    assert.strictEqual(ask.body.warning, 'This feast is paid from the API lane: $0.42 of $5.00 used this month.');
    assert.strictEqual((await w.call('POST', '/v1/buddy/settings', { route: 'moon' })).status, 400);
  } finally { await w.close(); }
});

test('a treat that could go past the API lane\'s ceiling is not offered as one that can be made', async () => {
  const api = { enabled: true, spentUsd: 4.4, capUsd: 5 };
  const talker = Object.assign(fakeTalker(), { mostUsd: ({ task, memory }) => { assert.ok(memory.length); return { 'treat:snack': 0.01, 'treat:meal': 0.3, 'treat:feast': 0.72 }[task]; } });
  const w = await setup({ apiStatus: () => api, talker });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.call('POST', '/v1/buddy/settings', { route: 'api' });
    const no = 'This feast could cost more than the API lane has left: $4.40 of $5.00 used this month.';
    const { warnings } = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([warnings.meal, warnings.feast], ['This meal is paid from the API lane: $4.40 of $5.00 used this month.', no]);
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/treat', { size: 'feast', confirm: true }), { status: 409, body: { error: no } });
    assert.strictEqual(w.talker.calls.length, 0);
  } finally { await w.close(); }
});

test('at the ceiling it keeps its first words until there is room again, and says that it cannot speak', async () => {
  let api = { enabled: true, spentUsd: 5, capUsd: 5 };
  const w = await setup({ apiStatus: () => api, talker: Object.assign(fakeTalker(), { mostUsd: ({ task }) => (task === 'learned' ? 0.0004 : 0.0003) }) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.call('POST', '/v1/buddy/settings', { route: 'api' });
    assert.strictEqual((await w.call('GET', '/v1/buddy')).body.ready, false);
    assert.strictEqual((await w.call('POST', '/v1/buddy/poke')).body.speaking, false);
    for (let i = 0; i < 4; i++) await w.tickAt(T0 + i * 31 * MIN);
    assert.deepStrictEqual([w.talker.calls.length, w.hub.state().talk.moments], [0, {}]);
    // Room for a line but not for the longer kind is no room yet, and what cannot be read is none at all.
    for (const spentUsd of [4.99965, null]) { api = { ...api, spentUsd }; await w.tickAt(T0 + 130 * MIN); }
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/treat', { size: 'snack' }), { status: 409, body: { error: 'the API lane is not ready on this server' } });
    assert.strictEqual(w.talker.calls.length, 0);
    api = { ...api, spentUsd: 0 };
    assert.strictEqual((await w.call('GET', '/v1/buddy')).body.ready, true);
    await w.tickAt(T0 + 140 * MIN);
    assert.deepStrictEqual(w.lines(), ['hatched']);
  } finally { await w.close(); }
});

test('while it makes something the next treat is told so, not that there is no money for it', async () => {
  const api = { enabled: true, spentUsd: 0, capUsd: 1 };
  const talker = Object.assign(fakeTalker(), { mostUsd: () => 0.72 });
  const w = await setup({ apiStatus: () => api, talker });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.call('POST', '/v1/buddy/settings', { route: 'api' });
    let go;
    talker.hold = new Promise((ok) => { go = ok; });
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'feast', confirm: true })).status, 202);
    api.spentUsd = 0.72;   // booked at the most it can cost
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/treat', { size: 'feast', confirm: true }), { status: 409, body: { error: 'it is busy just now; try again in a moment' } });
    go();
    await w.hub.settle();
  } finally { await w.close(); }
});

test('without a Claude plan to pay for its words it says nothing on that route, and says why', async () => {
  const w = await setup({ planReady: () => false });
  try {
    const h = await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.deepStrictEqual([h.body.ready, h.body.routes.plan], [false, false]);
    await w.tickAt(T0);
    await w.call('POST', '/v1/buddy/poke');
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/treat', { size: 'snack' }), { status: 409, body: { error: 'this server is not signed in with a Claude plan' } });
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, 0);
  } finally { await w.close(); }
});

test('no route answer carries the soul: what it learned is only ever heard as the line it said', async () => {
  const w = await setup({ talker: fakeTalker([{ ok: true, text: 'Hi.', usage: { inputTokens: 200_000, outputTokens: 0 } }, { ok: true, text: 'Rain is company.', usage: USAGE }]) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    await w.tickAt(T0 + 11 * MIN);
    assert.deepStrictEqual(S.living(w.hub.state()).learned, ['Rain is company.']);
    assert.deepStrictEqual((await w.call('GET', '/v1/buddy')).body.lines.map((l) => l.text), ['Hi.', 'Rain is company.']);
    const answers = [await w.call('GET', '/v1/buddy'), await w.call('GET', '/v1/garden'), await w.call('POST', '/v1/buddy/pet'), await w.call('GET', '/v1/buddy/sheet')];
    const text = JSON.stringify(answers);
    assert.ok(!/Where I live|"learned"|"personality"|"voice"|"likes"|"seed"|"memory"/.test(text), text.slice(0, 300));
  } finally { await w.close(); }
});

test('it would like to come out to somebody who is there and has let it alone for hours, and wakes nobody for it', async () => {
  const w = await setup();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.strictEqual(w.hub.watchField().wander, false, 'it has only just met them');
    const { hash } = w.hub.withBuddy({ hash: 'abc' });
    w.at(T0 + 239 * MIN);
    await w.call('GET', '/v1/buddy?client=desktop');
    assert.strictEqual(w.hub.watchField().wander, false);
    w.at(T0 + 245 * MIN);
    await w.call('GET', '/v1/buddy?client=desktop');
    assert.strictEqual(w.hub.watchField().wander, true);
    assert.strictEqual(w.hub.withBuddy({ hash: 'abc' }).hash, hash);
    w.at(T0 + 251 * MIN);
    await w.hub.tick();
    assert.strictEqual(w.hub.watchField().wander, false, 'nobody has looked for a while');
    await w.hub.settle();
  } finally { await w.close(); }
});

test('somebody who stays is still there hours later, and only an absence makes a return', async () => {
  const w = await timed();
  const said = async () => (await w.told()).split('\n').filter((l) => /My person/.test(l));
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let m = 0; m < 300; m++) { w.go(1); await w.call('GET', '/v1/buddy?client=desktop'); }
    assert.deepStrictEqual(await said(), ['My person is here, at the window.']);
    // Its window stays open, but nobody is there: it is read without a name.
    for (let m = 0; m < 180; m++) { w.go(1); await w.call('GET', '/v1/buddy'); }
    await w.call('GET', '/v1/buddy?client=android');
    const back = ['My person has come to the window again, after three hours.'];
    assert.deepStrictEqual(await said(), back, 'on whichever client');
    // The clock is set six hours on: nobody went anywhere.
    w.set(360);
    await w.call('GET', '/v1/buddy?client=android');
    assert.deepStrictEqual(await said(), back);
  } finally { await w.close(); }
});

test('setting the clock makes nothing older, nothing news again, and wakes nobody', async () => {
  const row = (state, more = {}) => ({ name: 'a', state, stateSince: Math.floor(w.now() / 1000), ...more });
  let room;
  const w = await timed({ readPlan: () => room });
  const read = (five) => { room = { ...plan(five, 10), fetchedAt: w.now() }; };
  try {
    read(95);
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.look(row('running'));
    await w.tick();
    for (let m = 0; m < 20; m++) { w.go(1); w.look(row('running')); read(95); await w.tick(); }
    read(3);
    for (let i = 0; i < 3; i++) await w.call('POST', '/v1/buddy/pet');
    const asking = row('attention');
    w.look(asking);
    await w.tick();
    w.go(1);
    w.look(asking);
    await w.tick();
    const before = await w.told();
    for (const l of ['All at once I am wide awake, as after a long sleep.', 'Huginn tells me of the other side: One of the voices is calling for my person, for a few minutes now.', 'I hatched a quarter of an hour ago.', 'Today I have been petted three times, and poked once.']) assert.ok(before.includes(l), `${l}\n${before}`);
    const itself = () => w.lines().filter((l) => l !== 'poked');
    const said = itself();
    // The light and the hour go by the clock, and it has been poked again.
    const facts = (told) => told.split('\n').filter((l) => /^(?:All at once|Huginn tells me|My person|I hatched|Today)/.test(l)).join('\n').replace(/, and poked .*/, '');
    for (const minutes of [360, -420, 60]) {
      const { hash } = w.hub.withBuddy({ hash: 'abc' });
      w.set(minutes);
      w.look(asking);
      await w.tick();
      assert.strictEqual(w.hub.withBuddy({ hash: 'abc' }).hash, hash, 'nobody is woken');
      assert.strictEqual(w.hub.watchField().wander, false, 'it has not been left alone for hours');
      assert.strictEqual(facts(await w.told()), facts(before), `set by ${minutes} minutes`);
      assert.deepStrictEqual(itself(), said, 'it says nothing of it either');
    }
    // The wait is still the same one, however the clock stands, and is spoken of once.
    for (let m = 0; m < 30; m++) { if (m === 15) w.set(-90); w.go(1); w.look(asking); read(3); await w.tick(); }
    assert.strictEqual(w.lines().filter((l) => l === 'long-wait').length, 1);
  } finally { await w.close(); }
});

test('a clock that is set does not wake a spent account\'s buddy, and time that passes does', async () => {
  const spent = { ...plan(100, 40), fetchedAt: T0 };
  const w = await timed({ readPlan: () => spent });
  const asking = { name: 'a', state: 'attention', stateSince: Math.floor((T0 - 30 * MIN) / 1000) };
  const tick = async () => { w.look(asking); await w.tick(); return w.hub.withBuddy({ hash: 'abc' }).hash; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const asleep = await tick();
    assert.strictEqual(w.hub.watchField().pose, 'asleep');
    for (const minutes of [20, 360]) {
      w.set(minutes);
      w.go(1);
      assert.strictEqual(await tick(), asleep, `set by ${minutes} minutes`);
    }
    assert.deepStrictEqual(w.lines(), []);
    w.go(14);
    await tick();
    assert.strictEqual(w.hub.watchField().pose, 'waiting', 'a quarter of an hour without a reading: nobody knows any more');
  } finally { await w.close(); }
});

test('a reset nobody watched is not told as one that has just been', async () => {
  // The host slept through it, or no reading came for three hours (a login that had run out, say).
  for (const awake of [false, true]) {
    let room;
    const w = await timed({ readPlan: () => room });
    const read = (five) => { room = { ...plan(five, 10), fetchedAt: w.now() }; };
    try {
      read(95);
      await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
      await w.tick();
      if (awake) for (let m = 0; m < 180; m += 5) { w.go(5); await w.tick(); } else w.go(180);
      read(3);
      await w.tick();
      assert.deepStrictEqual([w.hub.watchField().pose, w.lines().includes('fresh-room')], ['idle', false]);
      assert.doesNotMatch(await w.told(), /wide awake/);
    } finally { await w.close(); }
  }
});

test('what it spoke of before the host started again does not keep it from the next time', async () => {
  const dataDir = scratch();
  // Each time a reset some five hours after the host's start.
  const run = async (start, host) => {
    let room = plan(40, 10);
    const w = await timed({ dataDir, start, host, readPlan: () => room });
    try {
      if (!w.hub.state().hatch) await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
      await w.tick();
      for (const five of [95, 95, 2]) { room = plan(five, 10); w.go(11); await w.tick(); }
      return w.lines().filter((l) => l === 'fresh-room').length;
    } finally { await w.close(); }
  };
  assert.strictEqual(await run(T0, 300 * MIN), 1);
  // The daemon starts with the host, and it is hours before there is anything to say.
  const w = await timed({ dataDir, start: T0 + 24 * 60 * MIN, host: MIN });
  await w.tick();
  await w.close();
  assert.strictEqual(await run(T0 + 29 * 60 * MIN, 300 * MIN), 2);
});

test('the first digest after a start already knows of a prompt that has waited long', async () => {
  const dataDir = scratch();
  const row = { name: 'a', state: 'attention', stateSince: Math.floor((T0 - 40 * MIN) / 1000) };
  const a = await timed({ dataDir, listSessions: async () => [row] });
  let hash;
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let i = 0; i < 2; i++) { a.go(11); await a.tick(); }
    ({ hash } = a.hub.withBuddy({ hash: 'abc' }));
    assert.strictEqual(a.hub.watchField().popOut, true);
  } finally { await a.close(); }
  let answer;
  const b = await timed({ dataDir, start: T0 + 23 * MIN, listSessions: () => new Promise((ok) => { answer = ok; }) });
  try {
    const tick = b.hub.tick();
    await new Promise((r) => setImmediate(r));
    // Its own look is still out when a client asks, and the daemon has a list of its own for that.
    assert.strictEqual(b.hub.withBuddy({ hash: 'abc' }, [row]).hash, hash, 'the client is not woken');
    b.look({ name: 'a', state: 'idle' });
    answer([{ name: 'a', state: 'running' }]); // as it was some seconds ago
    await tick;
    b.look({ name: 'a', state: 'idle' });
    await b.hub.settle();
    const { work } = await b.knows();
    assert.deepStrictEqual([work.known, work.turnsDay], [true, 0], 'an older look does not come after a newer one');
  } finally { await b.close(); }
});

test('a host that slept, or looks that failed for hours, are not told as quiet hours', async () => {
  let ill = null;
  const w = await timed({ listSessions: async () => { if (ill) throw new Error(ill); return []; } });
  /** For how many minutes it has watched, the turns of the last hour and of the last day, and what sessions have begun and ended. */
  const work = async () => { const { watchedMinutes, work: { known, turnsHour, turnsDay }, sessions: { startedDay, endedDay } } = await w.knows(); return known && [watchedMinutes, turnsHour, turnsDay, startedDay, endedDay]; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.look();
    for (let i = 0; i < 90; i++) { w.look({ name: 'a', state: i % 10 < 8 ? 'running' : 'idle' }); w.go(1); }
    assert.deepStrictEqual(await work(), [90, 6, 9, 1, 0]);
    w.go(600);
    assert.strictEqual(await work(), false, 'nobody has looked since');
    w.look({ name: 'a', state: 'idle' });
    w.go(2);
    assert.deepStrictEqual(await work(), [2, 0, 0, 0, 0], 'and what it was doing before it slept is not the present\'s');
    // A look that fails is told to the log once, and everything else goes on.
    ill = 'EAGAIN';
    for (let m = 0; m < 60; m += 2) { w.go(2); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); }
    assert.strictEqual(await work(), false);
    assert.deepStrictEqual(w.logs.filter((l) => /EAGAIN/.test(l)), ['buddy: could not look at the sessions: EAGAIN']);
    assert.deepStrictEqual(w.lines().includes('hatched'), true);
    ill = null;
    w.go(2);
    await w.tick();
    w.go(1);
    assert.deepStrictEqual(await work(), [1, 0, 0, 0, 0]);
  } finally { await w.close(); }
});

test('a week that is spent counts like five hours that are: it sleeps, says so once, and asks before a treat', async () => {
  let room = plan(30, 40);
  const w = await timed({ readPlan: () => room });
  const now = async () => { const { buddy, warnings } = (await w.call('GET', '/v1/buddy')).body; return [buddy.mood.pose, buddy.mood.energy, warnings.snack, warnings.meal]; };
  const uses = (treat, model, left) => `This ${treat} uses ${model} time from the account you are signed in with (${left} is left).`;
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    assert.deepStrictEqual(await now(), ['idle', 70, null, uses('meal', 'Sonnet', '70% of its five-hour room')]);
    room = plan(30, 97);
    w.go(15);
    await w.tick();
    assert.deepStrictEqual(await now(), ['tired', 3, uses('snack', 'Haiku', '3% of its week'), uses('meal', 'Sonnet', '3% of its week')]);
    w.go(15);
    await w.tick();
    assert.deepStrictEqual(w.lines(), ['hatched', 'usage-low'], 'said once');
    room = plan(30, 100);
    w.look({ name: 'a', state: 'attention', stateSince: Math.floor(w.now() / 1000) - 1800 });
    await w.tick();
    assert.deepStrictEqual((await now()).slice(0, 2), ['asleep', 0]);
    // Nothing could answer it, or only for money. So it is not asked, by its person either.
    assert.deepStrictEqual([(await w.call('GET', '/v1/buddy')).body.ready, (await w.call('POST', '/v1/buddy/poke')).body.speaking], [false, false]);
    assert.deepStrictEqual(await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true }), { status: 409, body: { error: 'the account you are signed in with has nothing left of its week' } });
    assert.strictEqual(w.talker.calls.length, 2);
  } finally { await w.close(); }
});

test('after a start it says nothing before it is known what room there is, and a spent account wakes nobody', async () => {
  const dataDir = scratch();
  const row = { name: 'a', state: 'attention', stateSince: Math.floor((T0 - 30 * MIN) / 1000) };
  const spent = plan(100, 40);
  const a = await timed({ dataDir, readPlan: () => spent, listSessions: async () => [row] });
  let hash;
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    a.go(20);
    await a.tick();
    hash = a.hub.withBuddy({ hash: 'abc' }).hash;
    assert.deepStrictEqual([a.hub.watchField().pose, a.talker.calls.length], ['asleep', 0]);
    assert.ok(await a.hub.flush(SLOW_DISK_MS));
  } finally { await a.close(); }
  // The daemon hands it the reading it kept until it has one of its own.
  const b = await timed({ dataDir, start: T0 + 21 * MIN, readPlan: () => spent, planLooked: () => false, listSessions: async () => [row] });
  try {
    await b.tick();
    assert.deepStrictEqual([b.hub.withBuddy({ hash: 'abc' }).hash, b.talker.calls.length], [hash, 0]);
  } finally { await b.close(); }
  // With none kept it waits for the first answer, also when that is a failure. Its person need not: poked, it answers.
  let looked = false;
  const c = await timed({ dataDir, start: T0 + 21 * MIN, planLooked: () => looked });
  try {
    await c.tick();
    assert.deepStrictEqual([c.talker.calls.length, (await c.call('GET', '/v1/buddy')).body.ready, (await c.call('POST', '/v1/buddy/poke')).body.speaking], [0, true, true]);
    await c.hub.settle();
    looked = true;
    await c.tick();
    assert.deepStrictEqual(c.lines(), ['poked', 'hatched']);
  } finally { await c.close(); }
});

test('its parent\'s words stay its parent\'s, also those said while the hatch was on its way', async () => {
  const talker = fakeTalker([{ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }, { ok: true, text: 'My knees creak.', usage: USAGE }]);
  const w = await setup({ talker });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    w.at(NEXT_DAY);
    let release;
    talker.hold = new Promise((ok) => { release = ok; });
    assert.strictEqual((await w.call('POST', '/v1/buddy/poke')).body.speaking, true);
    const body = JSON.stringify({ client: 'desktop' });
    const hatched = new Promise((ok, no) => {
      const req = http.request(`${w.base}/v1/buddy/hatch`, { method: 'POST', headers: { 'content-length': body.length } }, (res) => { res.resume(); res.on('end', () => ok(res.statusCode)); });
      req.on('error', no);
      req.flushHeaders();
      (async () => {
        // The server has the request, and only its body is still on the way.
        while (w.requests.filter((p) => p === '/v1/buddy/hatch').length < 2) await new Promise((r) => setTimeout(r, 5));
        release();
        await w.hub.settle();
        w.at(NEXT_DAY + MIN);
        req.end(body);
      })().catch(no);
    });
    assert.strictEqual(await hatched, 200);
    const view = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([view.buddy.generation, view.buddy.bornAt, view.lines], [2, NEXT_DAY + MIN, []]);
    assert.strictEqual(w.hub.state().talk.lines.at(-1).text, 'My knees creak.');
    assert.strictEqual(w.hub.watchField().line, null);
  } finally { await w.close(); }
});

test('after a switch of accounts nothing is told of the one before', async () => {
  let plan = { limits: [{ kind: 'session', percent: 100 }, { kind: 'weekly_all', percent: 40 }], account: { accountUuid: 'u1' } };
  const w = await setup({ readPlan: () => plan });
  const mood = async () => { const { pose, energy } = (await w.call('GET', '/v1/buddy')).body.buddy.mood; return [pose, energy]; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0 + 60 * MIN);
    assert.deepStrictEqual(await mood(), ['asleep', 0]);
    plan = null; // as the daemon leaves it in the middle of a switch
    await w.tickAt(T0 + 61 * MIN);
    assert.deepStrictEqual(await mood(), ['idle', null]);
    plan = { limits: [{ kind: 'weekly_all', percent: 10 }], account: { accountUuid: 'u2' } }; // no five-hour row yet
    await w.tickAt(T0 + 62 * MIN);
    assert.deepStrictEqual(await mood(), ['stretching', null], 'fresh room, and how much is not known');
  } finally { await w.close(); }
});

test('the reset of the account before is not told of the one after it', async () => {
  let room = plan(97, 10, 'u1');
  const w = await timed({ readPlan: () => room });
  /** Whether it takes a window for one that has just reset, and the account for another one. */
  const news = async () => { const { usage } = await w.knows(); return [usage.resetRecently, usage.switchedRecently, usage.fiveHour]; };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    room = plan(1, 10, 'u1');
    w.go(2);
    await w.tick();
    assert.match(await w.told(), /wide awake/);
    w.go(1);
    assert.deepStrictEqual(await news(), [true, false, 99]);
    room = null; // as the daemon leaves it in the middle of a switch
    w.go(2);
    await w.tick();
    assert.deepStrictEqual(await news(), [false, false, null]);
    w.go(1);
    assert.doesNotMatch(await w.told(), /wide awake|rested|I feel well|tired/, 'and it does not say how it is while nobody knows');
    room = plan(70, 10, 'u2');
    w.go(2);
    await w.tick();
    assert.deepStrictEqual(await news(), [false, true, 30]);
  } finally { await w.close(); }
});

test('a switch of accounts while a look at the sessions is out is seen by that look', async () => {
  let room = plan(40, 10, 'u1');
  let answer = null;
  const rows = [{ name: 'a', state: 'attention', stateSince: Math.floor((T0 - 30 * MIN) / 1000) }];
  const w = await timed({ readPlan: () => room, listSessions: () => new Promise((ok) => { answer = () => ok(rows); }) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.go(20);
    const tick = w.hub.tick();
    await new Promise((ok) => setImmediate(ok));
    // The daemon asks for a look at once, twice: when nothing is known of the new one yet, and when that has nothing left.
    room = null;
    await w.hub.tick();
    room = plan(100, 10, 'u2');
    await w.hub.tick();
    answer();
    await tick;
    await w.hub.settle();
    const { buddy } = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([buddy.mood.pose, buddy.mood.energy, w.talker.calls.length], ['asleep', 0, 0]);
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true })).status, 409);
  } finally { await w.close(); }
});

test('a spent account is known of while the first look at the sessions is still out', async () => {
  let answer = null;
  const w = await timed({ readPlan: () => plan(100, 10), listSessions: () => new Promise((ok) => { answer = () => ok([]); }) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.go(20);
    const tick = w.hub.tick();
    await new Promise((ok) => setImmediate(ok));
    const { buddy } = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([typeof answer, buddy.mood.pose, buddy.mood.energy], ['function', 'asleep', 0]);
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true })).status, 409);
    answer();
    await tick;
    await w.hub.settle();
    assert.strictEqual(w.talker.calls.length, 0);
  } finally { await w.close(); }
});

test('a switch to a spent account is seen while a look at the sessions is still out, and told once', async () => {
  let slow = false;
  let answer = null;
  let says = plan(40, 10);
  const w = await timed({ readPlan: () => says, listSessions: () => (slow ? new Promise((ok) => { answer = () => ok([]); }) : []) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.go(20);
    await w.tick();
    const energy = async () => (await w.call('GET', '/v1/buddy')).body.buddy.mood.energy;
    assert.strictEqual(await energy(), 60);
    slow = true;
    w.go(5);
    const tick = w.hub.tick();
    await new Promise((ok) => setImmediate(ok));
    assert.strictEqual(typeof answer, 'function', 'it waits for the sessions');
    slow = false;
    says = null;
    await w.hub.tick();
    assert.strictEqual(await energy(), null);
    says = plan(100, 10, 'u2');
    await w.hub.tick();
    assert.strictEqual(await energy(), 0);
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true })).status, 409);
    answer();
    await tick;
    await w.hub.settle();
    assert.strictEqual(await energy(), 0);
    says = plan(20, 10, 'u2');
    w.go(1);
    await w.tick();
    assert.strictEqual((await w.knows()).usage.switchedRecently, true);
  } finally { await w.close(); }
});

test('a look that never comes back does not stop its clock', async () => {
  let looks = 0;
  const w = await setup({ listSessions: () => { looks++; return new Promise(() => { }); }, lookMaxMs: 20 });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    assert.deepStrictEqual(w.lines(), ['hatched']);
    await w.tickAt(T0 + 5 * MIN);
    assert.strictEqual(looks, 1, 'nor is it asked again while the first is out');
  } finally { await w.close(); }
});

test('the buddy survives a restart; a damaged file is kept, and the copy beside it is used', async () => {
  const dataDir = scratch();
  const a = await setup({ dataDir });
  let name;
  try {
    name = (await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).body.buddy.name;
    assert.ok(await a.hub.flush(SLOW_DISK_MS));
  } finally { await a.close(); }
  const b = await setup({ dataDir });
  try {
    assert.strictEqual((await b.call('GET', '/v1/buddy')).body.buddy.name, name);
    // Its own save has landed before the file is damaged by hand.
    assert.ok(await b.hub.flush(SLOW_DISK_MS));
  } finally { await b.close(); }
  for (const [i, hurt] of ['{"v":1,"seed":', 'null', '[]', '{"v":1}', '{"v":1,"seed":"AB"}'].entries()) {
    fs.writeFileSync(file(dataDir, 'state.json'), hurt);
    const c = await setup({ dataDir, start: T0 + i });
    try {
      assert.strictEqual((await c.call('GET', '/v1/buddy')).body.buddy.name, name, hurt);
      assert.strictEqual(fs.readFileSync(file(dataDir, `state.json.kept-${T0 + i}`), 'utf8'), hurt, 'as it was');
      assert.ok(await c.hub.flush(SLOW_DISK_MS));
    } finally { await c.close(); }
  }
  // With both damaged it starts over, but what was there is still kept.
  fs.writeFileSync(file(dataDir, 'state.backup.json'), '{"v":');
  fs.writeFileSync(file(dataDir, 'state.json'), '{"v":1,');
  const d = await setup({ dataDir, start: T0 + 99 });
  try {
    assert.strictEqual((await d.call('GET', '/v1/buddy')).body.hatched, false);
    assert.strictEqual(fs.readFileSync(file(dataDir, `state.json.kept-${T0 + 99}`), 'utf8'), '{"v":1,');
    assert.strictEqual(fs.readFileSync(file(dataDir, `state.backup.json.kept-${T0 + 99}`), 'utf8'), '{"v":');
  } finally { await d.close(); }
});

test('damage that still reads as JSON is seen, and neither the life it took nor the copy that has it is lost', async () => {
  const dataDir = scratch();
  const grown = [{ ok: true, text: 'Hi.', usage: { inputTokens: 200_000, outputTokens: 0 } }, { ok: true, text: 'Rain is company.', usage: USAGE }];
  const a = await setup({ dataDir, talker: fakeTalker(grown) });
  try { await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' }); await a.tickAt(T0); await a.tickAt(T0 + 11 * MIN); assert.ok(await a.hub.flush(SLOW_DISK_MS)); } finally { await a.close(); }
  const life = (st) => { const m = S.living(st); return [m.name, m.book.pages, m.learned, m.memory, m.bornAt, m.stats.lines]; };
  const whole = fs.readFileSync(file(dataDir, 'state.json'), 'utf8');
  const had = life(JSON.parse(whole));
  assert.ok(had[1] > 50 && had[2].length === 1, 'a life worth keeping');
  const hurts = {
    'its seed alone is left': (s) => ({ v: 1, seed: s.seed }),
    'it says it never hatched': (s) => ({ ...s, hatch: null, family: {} }),
    'its one generation is null': (s) => ({ ...s, family: [null] }),
    'its book is gone': (s) => { s.family[0].book = null; return s; },
    'what it learned is a word': (s) => { s.family[0].learned = 'x'; return s; },
    'its memory and its birth are gone': (s) => { delete s.family[0].memory; delete s.family[0].bornAt; return s; },
  };
  let start = T0 + 3600_000;
  for (const [what, hurt] of Object.entries(hurts)) {
    const text = JSON.stringify(hurt(JSON.parse(whole)));
    fs.writeFileSync(file(dataDir, 'state.json'), text);
    fs.writeFileSync(file(dataDir, 'state.backup.json'), whole);
    const w = await setup({ dataDir, start: start += 1000 });
    try {
      assert.deepStrictEqual(life(w.hub.state()), had, what);
      assert.strictEqual(fs.readFileSync(file(dataDir, `state.json.kept-${start}`), 'utf8'), text, what);
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      for (const f of ['state.json', 'state.backup.json']) assert.deepStrictEqual(life(JSON.parse(fs.readFileSync(file(dataDir, f), 'utf8'))), had, `${what}: ${f}`);
    } finally { await w.close(); }
  }
});

test('what the garden holds outlives its file, and no number is given twice', async () => {
  const dataDir = scratch();
  const snack = (title) => ({ ok: true, work: { kind: 'text', title, body: 'One.', building: 'library', size: 'snack' }, usage: USAGE });
  const feed = async (w, title) => { w.talker.next.push(snack(title)); assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 202); await w.hub.settle(); assert.ok(await w.hub.flush(SLOW_DISK_MS)); };
  const ids = (w) => w.hub.works().works.map((x) => [x.id, x.title]);
  const a = await setup({ dataDir });
  try { await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' }); await feed(a, 'One'); await feed(a, 'Two'); } finally { await a.close(); }
  const whole = fs.readFileSync(file(dataDir, 'works.json'), 'utf8');
  const all = [['w1', 'One'], ['w2', 'Two']];
  let start = T0 + 60_000;
  const hurts = {
    gone: () => fs.rmSync(file(dataDir, 'works.json')),
    'cut short': () => fs.writeFileSync(file(dataDir, 'works.json'), whole.slice(0, 40)),
    'one of them lost': () => fs.writeFileSync(file(dataDir, 'works.json'), JSON.stringify({ v: 1, seq: 1, works: JSON.parse(whole).works.slice(0, 1) })),
    'a count beyond all numbers': () => fs.writeFileSync(file(dataDir, 'works.json'), whole.replace(/"seq":2/, '"seq":12345678901')),
  };
  for (const [what, hurt] of Object.entries(hurts)) {
    hurt();
    const w = await setup({ dataDir, start: start += 1000 });
    try {
      assert.deepStrictEqual([ids(w), w.hub.works().seq], [all, 2], what);
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      assert.strictEqual(fs.readFileSync(file(dataDir, 'works.json'), 'utf8'), whole, what);
    } finally { await w.close(); }
  }
  // With both files gone the garden is empty, but the last treat still knows its work's number.
  for (const f of ['works.json', 'works.backup.json']) fs.rmSync(file(dataDir, f));
  const b = await setup({ dataDir, start: start += 1000 });
  try { await feed(b, 'Three'); assert.deepStrictEqual(ids(b), [['w3', 'Three']]); } finally { await b.close(); }
});

test('a work that is damaged in one of its files is taken from the other, and both files are kept as they were', async () => {
  const made = [
    { kind: 'text', title: 'Puddles', body: 'One puddle, then two.', building: 'library' }, { kind: 'painting', title: 'Dusk', palette: ['#aabbcc'], rows: ['0.', '.0'], building: 'art-museum' },
    { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall' }, { kind: 'postcard', title: 'The bay', scene: 'sea', tale: 'From the sea.', building: 'travel-museum' },
  ];
  const dataDir = scratch();
  const a = await setup({ dataDir, talker: fakeTalker(made.map((x) => ({ ok: true, work: { ...x, size: 'snack' }, usage: USAGE }))) });
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let i = 0; i < made.length; i++) { await a.call('POST', '/v1/buddy/treat', { size: 'snack' }); await a.hub.settle(); }
    assert.ok(await a.hub.flush(SLOW_DISK_MS));
  } finally { await a.close(); }
  const files = ['works.json', 'works.backup.json'];
  const whole = fs.readFileSync(file(dataDir, files[0]), 'utf8');
  let start = T0 + 60_000;
  const start1 = async (texts) => {
    files.forEach((f, i) => fs.writeFileSync(file(dataDir, f), texts[i]));
    const w = await setup({ dataDir, start: start += 1000 });
    try { assert.ok(await w.hub.flush(SLOW_DISK_MS)); } finally { await w.close(); }
    return { left: files.map((f) => fs.readFileSync(file(dataDir, f), 'utf8')), kept: files.map((f) => { try { return fs.readFileSync(file(dataDir, `${f}.kept-${start}`), 'utf8'); } catch { return null; } }) };
  };
  for (const [i, field] of [[0, 'body'], [1, 'rows'], [2, 'notes'], [2, 'instrument'], [3, 'tale'], [3, 'scene'], [0, 'building']]) {
    const v = JSON.parse(whole);
    v.works[i][field] = null;
    const hurt = JSON.stringify(v);
    assert.deepStrictEqual(await start1([hurt, whole]), { left: [whole, whole], kept: [hurt, whole] }, `${field} in the file`);
    assert.deepStrictEqual(await start1([whole, hurt]), { left: [whole, whole], kept: [null, hurt] }, `${field} in the copy`);
  }
  // Damage that nobody can see is still two files that do not agree: its own stays, and neither is lost.
  const changed = whole.replace('One puddle', 'Ome puddle');
  assert.deepStrictEqual(await start1([changed, whole]), { left: [changed, changed], kept: [changed, whole] });
});

test('a stop after the work was saved and before its treat was: the next start ends the treat with it', async () => {
  const dataDir = scratch();
  const work = { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall', size: 'feast' };
  const a = await setup({ dataDir, talker: fakeTalker([{ ok: true, work, usage: USAGE }]) });
  let cooking;
  let before;
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    before = JSON.stringify(a.hub.state());
    assert.strictEqual((await a.call('POST', '/v1/buddy/treat', { size: 'feast', confirm: true })).status, 202);
    cooking = JSON.stringify(a.hub.state());
    await a.hub.settle();
    assert.ok(await a.hub.flush(SLOW_DISK_MS));
  } finally { await a.close(); }
  assert.strictEqual(JSON.parse(cooking).treat.current.state, 'cooking');
  // On a slow disk not even the start of the treat may have been saved: the work is counted as its maker's all the same.
  for (const [saved, shown] of [[cooking, ['done', 'Drip']], [before, null]]) {
    fs.writeFileSync(file(dataDir, 'state.json'), saved);
    const b = await setup({ dataDir, start: T0 + MIN });
    try {
      const { treat, buddy } = (await b.call('GET', '/v1/buddy')).body;
      assert.deepStrictEqual([treat && [treat.state, treat.work.title], buddy.stats.treats], [shown, { snack: 0, meal: 0, feast: 1 }]);
    } finally { await b.close(); }
  }
});

test('a stop between the writing of a file and of the copy beside it is no damage: nothing is mended, or put aside', async () => {
  const [young, first] = [S.hatch(S.freshState({ now: T0 - 9 * DAY }), { client: 'desktop', now: T0 - 9 * DAY, serverZone: 'UTC' }).state, Date.parse('2025-01-01')];
  const old = S.writeLife(young, 1e9, T0 - 3 * DAY).state;
  // The next day is one more than are kept.
  const wrote = { ...young, days: Array.from({ length: DAYS_KEPT }, (_, i) => ({ day: S.dayKey(first + i * DAY), bed: i % 72, kind: 'calm', line: `Day ${i + 1}.`, by: 1 })) };
  const hatches = async (w) => assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
  const makes = async (w) => {
    w.talker.next.push({ ok: true, work: { kind: 'text', title: 'Rain', body: 'One.', building: 'library', size: 'snack' }, usage: USAGE });
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 202);
  };
  const { rename, writeFile } = fs.promises;
  for (const [name, state, does, what] of [['state', null, hatches, 'the first egg'], ['state', old, hatches, 'the egg of an old one'], ['works', young, makes, 'a work'], ['diary', wrote, (w) => w.tickAt(T0), 'a day']]) {
    for (const held of ['', '.backup']) {
      const [dataDir, stopped] = [scratch(), scratch()];
      fs.mkdirSync(path.join(dataDir, 'buddy'));
      if (state) fs.writeFileSync(file(dataDir, 'state.json'), JSON.stringify(state));
      const w = await setup({ dataDir });
      const [slow, other] = [held, held ? '' : '.backup'].map((x) => file(dataDir, `${name}${x}.json`));
      let open;
      const later = new Promise((ok) => { open = ok; });
      let written = false;
      let landed = null;
      try {
        assert.ok(await w.hub.flush(SLOW_DISK_MS));
        fs.promises.writeFile = async (f, ...more) => { await writeFile.call(fs.promises, f, ...more); if (f === `${other}.tmp`) written = true; };
        fs.promises.rename = async (from, to) => { if (to === slow) await later; const done = rename.call(fs.promises, from, to); if (to === other) landed = done; return done; };
        await does(w);
        // The one is held up, and the other has all the time it needs.
        await until(() => written);
        await new Promise((ok) => setImmediate(ok));
        await landed;
        fs.cpSync(dataDir, stopped, { recursive: true });
        open();
        await w.hub.settle();
      } finally { open(); Object.assign(fs.promises, { rename, writeFile }); await w.close(); }
      const next = await setup({ dataDir: stopped, start: T0 + MIN });
      try {
        assert.deepStrictEqual([listing(stopped).filter((f) => f.includes('.kept-')), next.logs.filter((l) => /mended|copy/.test(l))], [[], []], `${what}, and ${path.basename(slow)} is not there yet`);
      } finally { await next.close(); }
    }
  }
});

test('a work that cannot be saved in its file is in the copy, and after a stop it is there', async () => {
  const [dataDir, stopped] = [scratch(), scratch()];
  const w = await setup({ dataDir, talker: fakeTalker([{ ok: true, work: { kind: 'text', title: 'Rain', body: 'One.', building: 'library', size: 'snack' }, usage: USAGE }]) });
  const full = `${file(dataDir, 'works.json')}.tmp`;
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    fs.mkdirSync(full);
    await w.call('POST', '/v1/buddy/treat', { size: 'snack' });
    await until(() => w.hub.works().works.length === 1);
    assert.strictEqual(await w.hub.flush(SLOW_DISK_MS), false);
    fs.rmdirSync(full);
    fs.cpSync(dataDir, stopped, { recursive: true });
    await w.hub.settle();
  } finally { fs.rmSync(full, { recursive: true, force: true }); await w.close(); }
  const next = await setup({ dataDir: stopped, start: T0 + MIN });
  try { assert.deepStrictEqual(next.hub.works().works.map((x) => x.title), ['Rain']); } finally { await next.close(); }
});

test('a treat that a stop cut short is counted once, also when the count comes from a copy that had it too', async () => {
  const work = (n, startedAt) => ({ id: `w${n}`, at: startedAt, startedAt, generation: 1, maker: 'x', kind: 'text', title: `Title ${n}`, body: 'One.', building: 'library', size: 'snack' });
  let st = S.hatch(S.freshState({ now: T0 }), { client: 'desktop', now: T0 }).state;
  st = S.finishTreat(S.startTreat(st, 'snack', T0 + 1).state, 1, { work: work(1, T0 + 1) }, T0 + 2);
  st = S.startTreat(st, 'snack', T0 + 3).state;
  for (const hurt of [() => { }, (r) => { r.family[0].stats.treats.snack = null; }, (r) => { r.family[0].memory = null; }]) {
    const dataDir = scratch();
    fs.mkdirSync(path.join(dataDir, 'buddy'));
    const main = structuredClone(st);
    hurt(main);
    for (const [name, value] of [['state.json', main], ['state.backup.json', st], ['works.json', { v: 1, seq: 2, works: [work(1, T0 + 1), work(2, T0 + 3)] }]]) fs.writeFileSync(file(dataDir, name), JSON.stringify(value));
    const w = await setup({ dataDir, start: T0 + MIN });
    try {
      const { buddy, treat } = (await w.call('GET', '/v1/buddy')).body;
      assert.deepStrictEqual([buddy.stats.treats.snack, treat.state, treat.work.title], [2, 'done', 'Title 2'], String(hurt));
      assert.deepStrictEqual(S.living(w.hub.state()).memory.flatMap((l) => l.match(/Title \d/) || []), ['Title 1', 'Title 2'], String(hurt));
    } finally { await w.close(); }
  }
});

test('a copy that cannot be read does not stop a buddy whose own file is whole, and is left as it is', async () => {
  const dataDir = scratch();
  const a = await setup({ dataDir });
  let name;
  try { name = (await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).body.buddy.name; assert.ok(await a.hub.flush(SLOW_DISK_MS)); } finally { await a.close(); }
  fs.rmSync(file(dataDir, 'state.backup.json'));
  fs.mkdirSync(file(dataDir, 'state.backup.json'));
  const files = listing(dataDir);
  for (let i = 1; i < 4; i++) {
    const w = await setup({ dataDir, start: T0 + i });
    try {
      assert.strictEqual((await w.call('GET', '/v1/buddy')).body.buddy.name, name);
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      assert.deepStrictEqual(listing(dataDir), files, 'no file is added at any start');
      assert.match(w.logs.join('\n'), /state\.backup\.json could not be read \(EISDIR\) and could not be put aside/);
    } finally { await w.close(); }
  }
});

test('a file that is not its to touch leaves the buddy off, and the file exactly as it was', async () => {
  const dataDir = scratch();
  const a = await setup({ dataDir });
  try { await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' }); assert.ok(await a.hub.flush(SLOW_DISK_MS)); } finally { await a.close(); }
  const newer = JSON.stringify({ ...JSON.parse(fs.readFileSync(file(dataDir, 'state.json'), 'utf8')), v: 2 });
  const cases = {
    'a newer huginn wrote it': () => fs.writeFileSync(file(dataDir, 'state.json'), newer),
    'it cannot be read': () => { fs.rmSync(file(dataDir, 'state.json')); fs.mkdirSync(file(dataDir, 'state.json')); },
    'it is gone, and a newer huginn wrote its copy': () => { fs.rmdirSync(file(dataDir, 'state.json')); fs.renameSync(file(dataDir, 'state.backup.json'), file(dataDir, 'kept')); fs.writeFileSync(file(dataDir, 'state.backup.json'), newer); },
    'it is damaged, and its copy cannot be read': () => { fs.writeFileSync(file(dataDir, 'state.json'), '{"v":'); fs.rmSync(file(dataDir, 'state.backup.json')); fs.mkdirSync(file(dataDir, 'state.backup.json')); },
    'its works cannot be read, and its state is damaged': () => {
      fs.rmdirSync(file(dataDir, 'state.backup.json'));
      const st = JSON.parse(fs.readFileSync(file(dataDir, 'kept'), 'utf8'));
      delete st.family[0].genome.likes;
      fs.writeFileSync(file(dataDir, 'state.json'), JSON.stringify(st));
      fs.rmSync(file(dataDir, 'works.json'));
      fs.mkdirSync(file(dataDir, 'works.json'));
    },
    'a newer huginn wrote its works': () => { fs.rmdirSync(file(dataDir, 'works.json')); fs.writeFileSync(file(dataDir, 'works.json'), '{"v":2,"shelves":{}}'); },
  };
  for (const [what, make] of Object.entries(cases)) {
    make();
    const before = listing(dataDir);
    const w = await setup({ dataDir });
    try {
      const r = await w.call('GET', '/v1/buddy');
      assert.deepStrictEqual([r.status, r.body.error], [503, 'the buddy is off: its files could not be read; the server log says which'], what);
      assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 503);
      await w.hub.tick();
      assert.strictEqual(w.hub.watchField(), null);
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      assert.deepStrictEqual(listing(dataDir), before, what);
      assert.match(w.logs.join('\n'), /The buddy stays off, and its files are left as they are/);
    } finally { await w.close(); }
    if (what === 'a newer huginn wrote it') assert.strictEqual(fs.readFileSync(file(dataDir, 'state.json'), 'utf8'), newer);
  }
  assert.strictEqual(fs.readFileSync(file(dataDir, 'works.json'), 'utf8'), '{"v":2,"shelves":{}}');
});

test('a damaged record is mended with the file as it was kept, and one bad work does not take the garden with it', async () => {
  const dataDir = scratch();
  const work = { kind: 'text', title: 'Puddles', body: 'One.', building: 'library', size: 'snack' };
  const a = await setup({ dataDir, talker: fakeTalker([{ ok: true, work, usage: USAGE }, { ok: true, work: { ...work, title: 'Two' }, usage: USAGE }]) });
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let i = 0; i < 2; i++) { assert.strictEqual((await a.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 202); await a.hub.settle(); }
    assert.ok(await a.hub.flush(SLOW_DISK_MS));
  } finally { await a.close(); }
  const st = JSON.parse(fs.readFileSync(file(dataDir, 'state.json'), 'utf8'));
  const name = st.family[0].name;
  const genome = structuredClone(st.family[0].genome);
  delete st.family[0].genome.likes;
  delete st.family[0].genome.parts.tail;
  fs.writeFileSync(file(dataDir, 'state.json'), JSON.stringify(st));
  const works = JSON.parse(fs.readFileSync(file(dataDir, 'works.json'), 'utf8'));
  fs.writeFileSync(file(dataDir, 'works.json'), JSON.stringify({ ...works, seq: 'x', works: [works.works[0], null, { id: 'w7' }, works.works[1]] }));
  const b = await setup({ dataDir, start: T0 + 5, talker: fakeTalker([{ ok: true, work: { ...work, title: 'Three' }, usage: USAGE }]) });
  try {
    assert.strictEqual((await b.call('GET', '/v1/buddy')).body.buddy.name, name);
    for (const p of ['/v1/buddy/sheet', '/v1/garden']) assert.strictEqual((await b.call('GET', p)).status, 200, p);
    await b.hub.tick();
    await b.hub.settle();
    assert.strictEqual((await b.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 202);
    await b.hub.settle();
    assert.deepStrictEqual(b.hub.works().works.map((w) => [w.id, w.title]).slice(0, 2), [['w1', 'Puddles'], ['w2', 'Two']]);
    for (const f of ['state.json', 'works.json']) assert.ok(listing(dataDir).includes(`${f}.kept-${T0 + 5}`), `${f} as it was`);
    assert.ok(await b.hub.flush(SLOW_DISK_MS));
    for (const f of ['state.json', 'state.backup.json']) assert.deepStrictEqual(JSON.parse(fs.readFileSync(file(dataDir, f), 'utf8')).family[0].genome, genome, `${f} is whole again`);
  } finally { await b.close(); }
});

test('after a restart the watch carries the buddy from the first moment', async () => {
  const dataDir = scratch();
  const a = await setup({ dataDir });
  let hash;
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    hash = a.hub.withBuddy({ hash: 'abc' }).hash;
    assert.ok(await a.hub.flush(SLOW_DISK_MS));
  } finally { await a.close(); }
  const b = await setup({ dataDir });
  try { assert.strictEqual(b.hub.withBuddy({ hash: 'abc' }).hash, hash, 'nobody is woken by a restart'); } finally { await b.close(); }
  // Nor with a prompt that has been waiting: from its first look on it says what it said before.
  const rows = [{ name: 'a', state: 'attention', stateSince: Math.floor((T0 - 30 * MIN) / 1000) }];
  const c = await setup({ dataDir, listSessions: async () => rows });
  try {
    await c.tickAt(T0);
    assert.strictEqual(c.hub.watchField().popOut, true);
    hash = c.hub.withBuddy({ hash: 'abc' }).hash;
    assert.ok(await c.hub.flush(SLOW_DISK_MS));
  } finally { await c.close(); }
  const d = await setup({ dataDir });
  try { d.hub.observeSessions(rows); assert.strictEqual(d.hub.withBuddy({ hash: 'abc' }).hash, hash); } finally { await d.close(); }
});

test('its first words outlive a failed call and a hush that came meanwhile, but not three failures', async () => {
  const no = { ok: false, error: 'it took too long' };
  const hour = (n) => T0 + n * 60 * MIN;
  const a = await setup({ talker: fakeTalker([no, no, { ok: true, text: 'Hello at last.', usage: USAGE }]) });
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (const t of [T0, T0 + MIN, hour(1), hour(2)]) await a.tickAt(t);
    assert.deepStrictEqual([a.talker.calls.length, a.lines()], [3, ['hatched']], 'held back for half an hour after each failure');
  } finally { await a.close(); }

  const b = await setup({ talker: fakeTalker([no, no, no, no]) });
  try {
    await b.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let h = 0; h < 8; h++) await b.tickAt(hour(h));
    assert.strictEqual(b.talker.calls.length, 3, 'let go after three');
  } finally { await b.close(); }

  const c = await setup();
  try {
    await c.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    let release;
    c.talker.hold = new Promise((ok) => { release = ok; });
    await c.hub.tick();
    assert.strictEqual((await c.call('POST', '/v1/buddy/hush', { minutes: 60 })).status, 200);
    release();
    await c.hub.settle();
    assert.deepStrictEqual(c.lines(), [], 'nothing is said into a hush');
    c.talker.hold = null;
    await c.tickAt(hour(1) + MIN);
    assert.deepStrictEqual(c.lines(), ['hatched'], 'it says it afterwards');
  } finally { await c.close(); }
});

test('however often the server is killed while it looks for its first words, that is three calls and no more', async () => {
  const dataDir = scratch();
  const first = await setup({ dataDir });
  await first.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
  await first.close();
  let calls = 0;
  for (let i = 0; i < 6; i++) {
    // The call goes out and no answer comes any more: the power is gone.
    const talker = fakeTalker();
    talker.hold = new Promise(() => { });
    const w = await setup({ dataDir, talker, start: T0 + (i + 1) * 2 * MIN });
    w.hub.tick();
    await until(() => talker.calls.length === 1 || 'hatched' in w.hub.state().talk.moments);
    calls += talker.calls.length;
    await w.close();
  }
  assert.strictEqual(calls, 3);
});

test('no call for a moment of its life goes out before it is on the disk that it has been tried', async () => {
  const w = await setup();
  const held = `${file(w.dataDir, 'state.json')}.tmp`;
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.hub.flush(SLOW_DISK_MS);
    fs.mkdirSync(held);
    w.at(T0 + MIN);
    await w.hub.tick();
    await w.hub.tick();
    assert.strictEqual(w.talker.calls.length, 0, 'the disk takes nothing yet, and nothing else begins');
    fs.rmdirSync(held);
    await w.hub.settle();
    await w.tickAt(T0 + 2 * MIN);
    assert.deepStrictEqual([w.talker.calls.length, w.lines()], [1, ['hatched']]);
  } finally { fs.rmSync(held, { recursive: true, force: true }); await w.close(); }
});

/** One whose first words, whose last save is out, are held back by the disk while [meanwhile] happens; then it goes on for some minutes. */
async function whileItSaves(meanwhile, { before = async () => { }, ...more } = {}) {
  const w = await setup({ readPlan: () => plan(30, 40), ...more });
  const held = `${file(w.dataDir, 'state.json')}.tmp`;
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await before(w);
    await w.hub.flush(SLOW_DISK_MS);
    fs.mkdirSync(held);
    w.at(T0 + MIN);
    await w.hub.tick();
    await meanwhile(w);
    assert.strictEqual(w.talker.calls.length, 0);
    fs.rmdirSync(held);
    await w.hub.settle();
    return { calls: w.talker.calls.map((c) => [c.task, c.route]), state: w.hub.state(), lines: w.lines() };
  } finally { fs.rmSync(held, { recursive: true, force: true }); await w.close(); }
}

test('what is decided before its try is on the disk is looked at once more after it', async () => {
  const api = { apiStatus: () => ({ enabled: true, spentUsd: 0, capUsd: 5 }) };
  assert.deepStrictEqual((await whileItSaves(async () => { })).calls, [['line', 'plan']]);
  const hushed = await whileItSaves((w) => w.call('POST', '/v1/buddy/hush', { minutes: 60 }));
  assert.deepStrictEqual([hushed.calls, S.triesOf(hushed.state, 'hatched', '1'), hushed.lines], [[], 0, []], 'it is hushed: no call, and no try is lost');
  const paid = await whileItSaves((w) => w.call('POST', '/v1/buddy/settings', { route: 'plan' }), { ...api, before: (w) => w.call('POST', '/v1/buddy/settings', { route: 'api' }) });
  assert.deepStrictEqual([paid.calls, S.triesOf(paid.state, 'hatched', '1')], [[], 0], 'they do not want it paid for by the key any more');
});

test('a poke on its way does not cost it the snack of the week', async () => {
  const w = await evening({ replies: [thoughts({ diary: 'x', make: true })] });
  const held = `${file(w.dataDir, 'state.json')}.tmp`;
  const made = () => w.talker.calls.filter((c) => c.task === 'own:snack').length;
  let release;
  try {
    w.go(30); await w.tick(); await w.morning(11); await w.hub.flush(SLOW_DISK_MS);
    fs.mkdirSync(held);
    w.go(1); await w.hub.tick();
    w.talker.hold = new Promise((ok) => { release = ok; });
    assert.strictEqual((await w.call('POST', '/v1/buddy/poke')).body.speaking, true);
    // Its save lands while the poke's words are still on their way.
    const { say } = w.talker;
    w.talker.say = async function (input) { return this.busy() ? { ok: false, error: 'busy', route: input.route, task: input.task } : say.call(this, input); };
    fs.rmdirSync(held);
    await until(() => !w.hub.state().treat.current);
    const { mind, treat } = w.hub.state();
    assert.deepStrictEqual([made(), mind.make !== null, mind.madeAt, treat.current], [0, true, 0, null]);
    release(); w.talker.hold = null; await w.hub.settle();
    w.talker.next.push({ ok: true, work: { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall', size: 'snack' }, usage: USAGE });
    w.go(1); await w.tick();
    assert.deepStrictEqual([made(), w.hub.works().works.map((x) => x.title)], [1, ['Drip']], 'a minute later it makes it');
  } finally { if (release) release(); fs.rmSync(held, { recursive: true, force: true }); await w.close(); }
});

test('what it wanted to make, or to think of its day, is not done by its child', async () => {
  const noon = async (w) => { await w.morning(11); w.go(1); };
  const night = async (w) => { w.go(30); };
  for (const [make, begins] of [[true, noon], [false, night]]) {
    const w = await evening({ replies: [thoughts({ diary: 'x', make: true })] });
    const held = `${file(w.dataDir, 'state.json')}.tmp`;
    try {
      if (make) { w.go(30); await w.tick(); }
      // Its book is full, and its egg has rested.
      const s = w.hub.state();
      Object.assign(S.living(s).book, { pages: 1000, stage: 'elder', full: true });
      s.egg = { laidAt: w.now() - DAY, told: [] };
      s.talk.moments = { ...s.talk.moments, stage: '1:elder', egg: '1:egg' };
      await w.hub.flush(SLOW_DISK_MS);
      w.talker.calls.length = 0;
      if (make) { w.talker.next.push({ ok: true, text: 'Good morning.', usage: USAGE }); await begins(w); await w.hub.flush(SLOW_DISK_MS); w.talker.calls.length = 0; } else await begins(w);
      fs.mkdirSync(held);
      await w.hub.tick();
      assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
      fs.rmdirSync(held);
      await w.hub.settle();
      const { mind, treat } = w.hub.state();
      assert.deepStrictEqual([S.living(w.hub.state()).generation, w.talker.calls.map((c) => c.task).filter((t) => t !== 'line'), mind.make, mind.madeAt, treat.current, w.hub.works().works], [2, [], null, 0, null, []], make ? 'made' : 'thought');
    } finally { fs.rmSync(held, { recursive: true, force: true }); await w.close(); }
  }
});

test('a disk that takes no more keeps the moments of its life waiting, and nothing else', async () => {
  const w = await evening();
  const full = `${file(w.dataDir, 'state.json')}.tmp`;
  try {
    // It has just grown.
    w.hub.state().talk.moments.stage = '1:fledgling';
    await w.hub.flush(SLOW_DISK_MS);
    fs.mkdirSync(full);
    w.talker.calls.length = 0;
    await w.morning(9);
    w.go(1); await w.tick();
    assert.deepStrictEqual(w.talker.calls.map((c) => c.task), ['greet'], 'its greeting comes');
    fs.rmdirSync(full);
    for (let i = 0; i < 7; i++) { w.go(5); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); }
    assert.strictEqual(w.talker.calls.filter((c) => c.task === 'learned').length, 1, 'and what it has to say of its life once the disk is well');
  } finally { fs.rmSync(full, { recursive: true, force: true }); await w.close(); }
});

test('after a night it greets them once', async () => {
  const w = await evening();
  try {
    await w.morning(9);
    for (let i = 0; i < 8; i++) { w.go(5); await w.call('GET', '/v1/buddy?client=desktop'); await w.tick(); }
    assert.deepStrictEqual(w.talker.calls.filter((c) => c.task === 'greet').length, 1, w.lines().join());
  } finally { await w.close(); }
});

test('a prompt left for three hours is spoken of once, through all the looks of the daemon', async () => {
  for (const sec of [3, 17, 31, 47]) {
    const w = await setup({ start: T0 + sec * 1000 });
    try {
      await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
      const row = [{ name: 'a', state: 'attention', stateSince: Math.floor(T0 / 1000) + sec }];
      for (let t = T0 + sec * 1000; t < T0 + 180 * MIN; t += 30_000) { w.at(t); w.hub.observeSessions(row); await w.hub.tick(); await w.hub.settle(); }
      assert.deepStrictEqual(w.lines(), ['hatched', 'long-wait'], `from second ${sec}`);
    } finally { await w.close(); }
  }
});

test('what it says of somebody who waits has no words any more once nobody does', async () => {
  const w = await setup({ start: T0 });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const last = async () => (await w.call('GET', '/v1/buddy?client=desktop')).body.lines.at(-1);
    let t = T0;
    const look = async (minutes, state, since) => {
      for (let n = 0; n < minutes * 2; n++) { w.at(t += 30_000); w.hub.observeSessions([{ name: 'a', state, stateSince: Math.floor(since / 1000) }]); await w.hub.tick(); await w.hub.settle(); }
    };
    await look(14, 'attention', T0);
    assert.deepStrictEqual(w.lines(), ['hatched', 'long-wait']);
    const said = await last();
    assert.ok(said.text.length > 0);
    await look(3, 'attention', T0);
    assert.deepStrictEqual(await last(), said, 'as long as they wait it stands there');
    // They have an answer.
    await look(1, 'running', T0 + 17 * MIN);
    assert.deepStrictEqual(await last(), { ...said, text: '' }, 'it is the same line still: no client takes the one before it for news');
    assert.deepStrictEqual([w.hub.watchField().line.seq, w.hub.watchField().line.text], [said.seq, '']);
    // Somebody else waits by now, and it has not said anything about that yet.
    await look(4, 'attention', T0 + 18 * MIN);
    assert.strictEqual((await last()).text, '');
    // What it remembers of what it has said is as it was.
    assert.strictEqual(w.hub.state().talk.lines.at(-1).text, said.text);
    await look(12, 'attention', T0 + 18 * MIN);
    assert.deepStrictEqual(w.lines().filter((l) => l !== 'morning'), ['hatched', 'long-wait', 'long-wait']);
    assert.ok((await last()).seq > said.seq && (await last()).text.length > 0, 'and that it says for as long as those wait');
  } finally { await w.close(); }
});

test('what it says of those who wait stands there until the last of them has an answer', async () => {
  const w = await setup({ start: T0 });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    const last = async () => (await w.call('GET', '/v1/buddy?client=desktop')).body.lines.at(-1);
    let t = T0;
    const look = async (minutes, ...waiting) => {
      for (let n = 0; n < minutes * 2; n++) {
        w.at(t += 30_000);
        w.hub.observeSessions(['a', 'b'].map((name) => { const [, since] = waiting.find(([who]) => who === name) || []; return since === undefined ? { name, state: 'running', stateSince: Math.floor(T0 / 1000) } : { name, state: 'attention', stateSince: Math.floor(since / 1000) }; }));
        await w.hub.tick(); await w.hub.settle();
      }
    };
    const [a, b] = [['a', T0], ['b', T0 + 5 * MIN]];
    await look(5, a);
    await look(9, a, b);
    const said = await last();
    assert.deepStrictEqual([w.lines().at(-1), said.text.length > 0], ['long-wait', true]);
    // The one who has waited for longer has an answer. The other one waited as well when it said so.
    await look(3, b);
    assert.deepStrictEqual(await last(), said);
    await look(1);
    assert.deepStrictEqual(await last(), { ...said, text: '' });
    // Somebody else begins to wait. What it is about to say of them brings no old words back.
    const c = ['a', T0 + 19 * MIN];
    for (let m = 0; m < 16; m++) {
      await look(1, c);
      const { lines } = (await w.call('GET', '/v1/buddy?client=desktop')).body;
      assert.deepStrictEqual(lines.find(({ seq }) => seq === said.seq), { ...said, text: '' }, `minute ${m}`);
    }
    assert.strictEqual(w.lines().filter((why) => why === 'long-wait').length, 2, 'of them it has spoken by now');
  } finally { await w.close(); }
});

test('a treat that is ready after the egg has hatched is its maker\'s, and the child gets none of it', async () => {
  const work = { kind: 'tune', title: 'Drip', instrument: 'flute', notes: [['C4', 2]], building: 'music-hall', size: 'feast' };
  const talker = fakeTalker([{ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }, { ok: true, work, usage: { inputTokens: 9000, outputTokens: 6000 } }]);
  const w = await setup({ talker });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    let release;
    talker.hold = new Promise((ok) => { release = ok; });
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'feast', confirm: true })).status, 202);
    w.at(NEXT_DAY);
    const next = await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    assert.strictEqual(next.body.buddy.generation, 2);
    const { pages } = S.living(w.hub.state()).book;
    release();
    await w.hub.settle();
    const [parent, child] = w.hub.state().family;
    assert.deepStrictEqual([child.book.pages, child.stats.treats.feast, child.stats.tokensOut], [pages, 0, 0]);
    assert.doesNotMatch(child.memory.join(' '), /Drip/);
    assert.deepStrictEqual([parent.stats.treats.feast, w.hub.works().works[0].maker], [1, parent.name]);
    assert.strictEqual(w.hub.state().treat.current.state, 'done');
    // Nor is it shown under the child's name, by the view or by the watch.
    assert.deepStrictEqual([(await w.call('GET', '/v1/buddy')).body.treat, w.hub.watchField().treat], [null, null]);
  } finally { await w.close(); }
});

test('something that breaks while it makes a treat ends that treat, and the next one can be given', async () => {
  const w = await setup({ talker: fakeTalker([{ ok: true, text: 'Hi.', usage: USAGE }, { ok: true, usage: USAGE, get work() { throw new Error('/srv/example broke'); } }]) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    await w.call('POST', '/v1/buddy/treat', { size: 'snack' });
    await w.hub.settle();
    const { treat } = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([treat.state, treat.error], ['failed', 'it could not be made']);
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 202);
    await w.hub.settle();
  } finally { await w.close(); }
});

test('it worries with its person as soon as tests fail, hops when they pass, and has it all in its day', async () => {
  const none = { read: 0, edit: 0, command: 0, web: 0, agent: 0 };
  let work = { tools: none, tests: { red: 0, green: 0, mended: 0, failing: 0, passing: 0, streak: 0 } };
  const asked = [];
  const w = await timed({ readWork: async (sessions, up) => { asked.push([sessions, up]); if (work instanceof Error) throw work; return work; } });
  const look = async (tools, tests) => {
    work = tools instanceof Error ? tools : { tools: { ...none, ...tools }, tests: { red: 0, green: 0, mended: 0, failing: 0, passing: 0, streak: 0, ...tests } };
    w.go(0.5); w.look({ name: 'a', state: 'running' }, { name: 'b', state: null });
    await w.hub.tick(); await new Promise((ok) => setImmediate(ok));
    const told = w.hub.watchField();
    const { buddy, sheets } = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([told.sheet, told.pose], [sheets.buddy, buddy.mood.pose], 'who watches hears of it by itself');
    return buddy.mood.pose;
  };
  try {
    w.look({ name: 'a', state: 'running' });
    await w.tick();
    assert.deepStrictEqual(asked, [], 'before it hatches nobody looks');
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.look({ name: 'a', state: 'running' });
    const poses = [await look({}), await look({ command: 2 }), await look({ command: 1 }, { red: 1, failing: 1, streak: 1 }), await look({ edit: 1 }, { red: 1, failing: 1, streak: 2 }),
      await look({}, { failing: 1, streak: 2 }), await look({}, { green: 1, mended: 1, passing: 1 })];
    assert.deepStrictEqual(poses, ['hammering', 'stirring', 'worried', 'worried', 'worried', 'glad']);
    assert.deepStrictEqual([asked.length, asked.at(-1)], [6, [['a', 'b'], 1_000_000 + 3 * MIN]]);
    w.go(1);
    assert.strictEqual(await look({}, { passing: 1 }), 'stirring', 'and is back at work a moment later');
    // A look that fails says so, and what it knew goes on until the next one.
    assert.strictEqual(await look(new Error('no such file')), 'stirring');
    assert.deepStrictEqual(w.logs.filter((l) => l.includes('at the work')), ['buddy: could not look at the work: no such file']);
    w.go(24 * 60); await w.tick();
    const [day] = w.hub.state().days;
    assert.deepStrictEqual([day.reds, day.mends], [2, 1]);
  } finally { await w.close(); }
});

test('a look at the work that never ends is waited for by nobody, and not begun again', async () => {
  let asked = 0;
  const w = await timed({ readWork: () => { asked++; return new Promise(() => { }); } });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (let i = 0; i < 3; i++) { w.go(0.5); w.look({ name: 'a', state: 'running' }); await w.tick(); }
    assert.deepStrictEqual([asked, (await w.call('GET', '/v1/buddy')).body.buddy.mood.pose], [1, 'hammering']);
  } finally { await w.close(); }
});

test('its helmet is in every picture of it, over what its person chose, until all is well again', async () => {
  let host = { load: 'normal', space: 'plenty' };
  const w = await timed({ readHost: async () => host });
  const settled = async (now) => { host = now; await w.tick(); await new Promise((ok) => setImmediate(ok)); await w.tick(); };
  const YELLOW = '#f3c548';
  const helmets = async () => {
    const out = {};
    for (const of of ['', '?of=peek']) {
      const { frames, palette } = (await w.call('GET', `/v1/buddy/sheet${of}`)).body;
      out[of || 'itself'] = [...frames[0].join('')].map((letter) => palette[letter] || null);
    }
    return out;
  };
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.go(24 * 60);
    await settled(host);
    const { buddy: bare } = (await w.call('GET', '/v1/buddy')).body.sheets;
    const before = await helmets();
    await settled({ load: 'normal', space: 'short' });
    const { buddy, sheets } = (await w.call('GET', '/v1/buddy')).body;
    assert.deepStrictEqual([buddy.mood.outfit, buddy.mood.weather], ['helmet', 'fog']);
    assert.notStrictEqual(sheets.buddy, bare);
    assert.strictEqual(w.hub.watchField().sheet, sheets.buddy);
    const on = await helmets();
    for (const [of, now] of Object.entries(on)) {
      // It may have something yellow of its own up there, which is under it now; and the sign it holds up can be before a corner of it.
      const [is, new_] = [now.filter((c) => c === YELLOW).length, now.filter((c, i) => c !== before[of][i]).length];
      assert.ok(is >= 15 && new_ >= 40, `${of}: ${is} of its colour, ${new_} that were not so before`);
    }
    await settled({ load: 'busy', space: 'plenty' });
    assert.deepStrictEqual([await helmets(), (await w.call('GET', '/v1/buddy')).body.sheets.buddy], [before, bare]);
  } finally { await w.close(); }
});

test('undressing is said, never guessed: a misspelt field changes nothing', async () => {
  const w = await setup({ talker: fakeTalker([{ ok: true, text: 'Hi.', usage: { inputTokens: 200_000, outputTokens: 0 } }]) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tickAt(T0);
    const key = w.hub.watchField().sheet;
    assert.strictEqual((await w.call('POST', '/v1/buddy/dress', { outfit: 'bow' })).body.buddy.dressed, 'bow');
    assert.notStrictEqual(w.hub.watchField().sheet, key, 'the watch names the new pictures at once');
    assert.strictEqual((await w.call('POST', '/v1/buddy/dress', { outfitt: 'bow' })).status, 400);
    assert.strictEqual(w.hub.state().dressed, 'bow');
    assert.strictEqual((await w.call('POST', '/v1/buddy/dress', { outfit: 'none' })).body.buddy.dressed, null);
  } finally { await w.close(); }
});

test('with no zone set it keeps this server\'s hours, and a client may say its own as it hatches', async () => {
  const eveningInLA = Date.UTC(2026, 11, 21, 4, 0); // 20:00 there on a day on which Huginn never comes, and dark since three hours; 04:00 UTC
  const pose = async (w) => (await w.call('GET', '/v1/buddy')).body.buddy.mood.pose;
  const a = await setup({ start: eveningInLA, serverZone: 'America/Los_Angeles' });
  try {
    await a.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    a.at(eveningInLA + 30 * MIN);
    assert.strictEqual(await pose(a), 'lantern');
    a.at(eveningInLA + 4 * 60 * MIN);
    assert.strictEqual(await pose(a), 'asleep');
  } finally { await a.close(); }
  const b = await setup({ start: eveningInLA, serverZone: 'UTC' });
  try {
    await b.call('POST', '/v1/buddy/hatch', { client: 'desktop', tz: 'America/Los_Angeles' });
    b.at(eveningInLA + 30 * MIN);
    assert.strictEqual(await pose(b), 'lantern');
  } finally { await b.close(); }
});

test('once the daemon is stopping, a tick, a poke or a treat starts no call', async () => {
  const w = await setup();
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.hub.stop();
    await w.tickAt(T0 + MIN);
    assert.strictEqual((await w.call('POST', '/v1/buddy/poke')).body.speaking, false);
    assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack' })).status, 503);
    await w.hub.settle();
    assert.deepStrictEqual([w.talker.calls.length, w.lines()], [0, []]);
  } finally { await w.close(); }
});

test('turned off, every route is a 404 and nothing runs', async () => {
  const w = await setup({ enabled: false });
  try {
    assert.strictEqual((await w.call('GET', '/v1/buddy')).status, 404);
    assert.strictEqual((await w.call('GET', '/v1/garden')).status, 404);
    await w.hub.tick();
    assert.strictEqual(fs.existsSync(path.join(w.dataDir, 'buddy')), false);
  } finally { await w.close(); }
});

test('sessions seen by the daemon feed its mood: a waiting prompt shows as a sign', async () => {
  const w = await setup();
  try {
    w.hub.observeSessions([{ name: 'a', state: 'attention', stateSince: Math.floor(T0 / 1000) }]);
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    w.hub.observeSessions([{ name: 'a', state: 'attention', stateSince: Math.floor(T0 / 1000) }]);
    const v = await w.call('GET', '/v1/buddy');
    assert.deepStrictEqual([v.body.buddy.mood.pose, v.body.buddy.mood.sign], ['waiting', 1]);
    assert.strictEqual(w.hub.noteEvent('server.outage'), true);
    assert.strictEqual(w.hub.noteEvent('server.outage', { text: 'hello' }), false, 'free text is refused');
  } finally { await w.close(); }
});
