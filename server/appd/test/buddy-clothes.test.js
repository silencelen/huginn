'use strict';
// What the buddy wears is what its person has picked, one thing at a time. It is in every picture there is of it, at home and
// on a trip, and in none of anybody else. What goes over it on the same spot is in buddy-festive.test.js.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const FR = require('../lib/buddy/frames');
const SE = require('../lib/buddy/sealed');
const S = require('../lib/buddy/state');
const G = require('../lib/buddy/genome');
const { bedSheet, SHELTERS } = require('../lib/buddy/camps');
const { DAY, USAGE, scratch, file, fakeTalker, timed, plan } = require('./fixtures/buddy-rig');

/** All there is to pick from. */
const ALL = ['bow', 'scarf', 'hat', 'cap', 'spectacles', 'cloak', 'heirloom', 'circlet'];
/** Noon of a plain day in summer without a special one near it. */
const NOON = Date.UTC(2027, 7, 3, 12);
/** The third of a family, who has grown and whose person has not seen that yet: all there is hangs in its wardrobe. [more] of its state is as it says. */
async function third(more = {}, rig = {}) {
  const born = NOON - 90 * DAY;
  let st = S.hatch(S.freshState({ seed: '14'.repeat(32), now: born }), { client: 'desktop', now: born, tz: 'UTC' }).state;
  for (const g of [1, 2]) st = S.climbed(S.hatch(S.writeLife(st, 1e9, born + g * 20 * DAY).state, { client: 'desktop', now: born + (g * 20 + 2) * DAY }).state, g);
  st = S.writeLife(st, 500, NOON - DAY).state;
  assert.deepStrictEqual([S.living(st).generation, S.living(st).book.stage, S.wardrobe(st)], [3, 'grown', ALL]);
  const dataDir = scratch();
  fs.mkdirSync(path.join(dataDir, 'buddy'));
  fs.writeFileSync(file(dataDir, 'state.json'), JSON.stringify({ ...st, rest: { ...st.rest, seenAt: NOON }, party: { from: 'fledgling', to: 'grown', at: NOON - DAY, seen: 0 }, ...more }));
  const w = await timed({ start: NOON, dataDir, talker: fakeTalker([{ ok: true, text: 'Hello.', usage: USAGE }]), readPlan: () => plan(30, 40), ...rig });
  const body = async (p) => (await w.call('GET', p)).body;
  return Object.assign(w, {
    body, sheet: (of) => body(`/v1/buddy/sheet?of=${of}`), garden: () => body('/v1/garden'),
    wears: async (outfit) => { const r = await w.call('POST', '/v1/buddy/dress', { outfit: outfit || 'none' }); assert.strictEqual(r.status, 200, r.body.error); return r.body; },
    genome: () => S.living(w.hub.state()).genome,
  });
}
const same = (sheet) => { const { key, ...rest } = sheet; return rest; };

test('what it wears is in every picture there is of it, and in none of the others', async () => {
  const w = await third();
  try {
    const its = ['buddy', 'peek', 'lifted', 'before'];
    /** Every picture of it, and those of all the others, or what they are called. */
    const seen = async () => {
      const [sheets, { sheets: { buddy, peek } }, { sheets: { lifted, before, elders, garden } }] = [await Promise.all(its.map(w.sheet)), await w.body('/v1/buddy'), await w.garden()];
      assert.deepStrictEqual(sheets.map((s) => s.key), [buddy, peek, lifted, before]);
      return [sheets, JSON.stringify([garden, elders, same(await w.sheet('meadow'))])];
    };
    await w.wears(null);
    const bare = await seen();
    for (const id of ALL) {
      const { buddy } = await w.wears(id);
      assert.deepStrictEqual([buddy.dressed, buddy.mood.outfit, buddy.wardrobe], [id, null, ALL]);
      const [sheets, others] = await seen();
      sheets.forEach((s, i) => assert.ok(s.key !== bare[0][i].key && s.frames.join() !== bare[0][i].frames.join(), `${id} is in ${its[i]}`));
      const o = { ...buddy.mood, stage: buddy.stage, dressed: id };
      assert.deepStrictEqual(same(sheets[0]), FR.buddySheet(w.genome(), o), `${id}, and nothing else`);
      assert.deepStrictEqual(same(sheets[1]), FR.peekSheet(w.genome(), o), id);
      assert.deepStrictEqual(others, bare[1], `${id} is on nobody else`);
    }
    await w.wears(null);
    assert.deepStrictEqual(await seen(), bare);
  } finally { await w.close(); }
});

test('whatever model is at work, it wears what its person has picked, and none of that is told to a model', async () => {
  const w = await third();
  try {
    for (const [model, id] of [['claude-opus-5-6', null], ['claude-sonnet-5-6', 'cap'], ['claude-haiku-5-5', 'cloak'], ['claude-fable-5-2', 'scarf']]) {
      w.look({ name: 'a', state: 'running', model, effort: 'max' });
      const { buddy, sheets } = await w.wears(id);
      assert.deepStrictEqual([buddy.dressed, buddy.mood.outfit], [id, null], model);
      w.look({ name: 'a', state: 'running', model: 'claude-opus-5-6', effort: 'max' });
      assert.strictEqual((await w.body('/v1/buddy')).sheets.buddy, sheets.buddy, `${model}: another one changes nothing`);
      w.go(3);
      await w.told();
      const { soul, memory, now, snapshot, task } = w.talker.calls.at(-1);
      const { system, user } = SE.buildPrompt({ soul, memory, now, snapshot, task });
      assert.doesNotMatch(`${system}\n${user}`, /\b(opus|sonnet|haiku|fable|cloak|scarf|cap|circlet|helmet|spectacles|heirloom)\b/i, `${model}, ${id}`);
    }
  } finally { await w.close(); }
});

test('in its bed out there it has on what it wears, as much of that as is over the cover', () => {
  const inked = (s, n) => s.frames[n].map((row) => [...row].map((c) => (c === '.' ? null : s.palette[c])));
  for (const shelter of Object.keys(SHELTERS)) for (const [i, stage] of ['fledgling', 'grown', 'elder'].entries()) for (const night of [false, true]) {
    const look = G.genomeFromSeed(['bf', '56', 'a3'][i].repeat(32));
    const bed = (o) => bedSheet(look, shelter, { stage, night, ...o });
    const [bare, chin] = [bed({}), bed({}).foot[1]];
    const was = inked(bare, bare.clips.now[0][0]);
    const changed = (o) => { const s = bed(o); return inked(s, s.clips.now[0][0]).flatMap((row, y) => row.flatMap((c, x) => (c === was[y][x] ? [] : [y]))); };
    for (const id of ALL) {
      const rows = changed({ dressed: id });
      assert.ok(rows.every((y) => y < chin + 6), `${id}, ${stage}, ${shelter}: nothing of it is over the cover`);
      if (['bow', 'hat', 'cap', 'circlet', 'spectacles'].includes(id)) assert.ok(rows.length > 5, `${id}, ${stage}, ${shelter}: ${rows.length} pixels`);
    }
    for (const over of [{ outfit: 'helmet' }, { festive: 'santa' }]) {
      assert.ok(changed(over).length > 20, `${JSON.stringify(over)}, ${stage}, ${shelter}`);
      for (const id of ['hat', 'cap']) assert.deepStrictEqual(bed({ ...over, dressed: id }), bed(over), `${id} is not over it either`);
    }
  }
});

test('asleep on a trip it has on what it wears, and its person can pick something else for it there', async () => {
  const day = new Date(NOON - DAY).toISOString().slice(0, 10);
  const w = await third({ party: null, outing: { seq: 1, to: 'mountains', phase: 'there', at: NOON - DAY, ready: null, day, from: 600, why: 'I want to.', finds: [], foundOn: null, made: null, story: null } });
  try {
    w.go(14 * 60); await w.tick();
    const { outing, sheets } = await w.garden();
    assert.deepStrictEqual([outing.does, sheets.lifted], ['sleep', null]);
    const [bare, keys] = [await w.sheet('bed'), new Set([sheets.bed])];
    for (const id of ALL) {
      await w.wears(id);
      const [bed, { sheets: { bed: key } }] = [await w.sheet('bed'), await w.garden()];
      assert.strictEqual(bed.key, key, id);
      keys.add(key);
      assert.deepStrictEqual(same(bed), bedSheet(w.genome(), 'cabin', { stage: 'grown', dressed: id, night: true }), id);
    }
    assert.strictEqual(keys.size, ALL.length + 1);
    await w.wears(null);
    assert.deepStrictEqual(await w.sheet('bed'), bare);
  } finally { await w.close(); }
});

test('while the server is in trouble it sleeps in its helmet by day, and by night without, at home as in its bed out there', async () => {
  const day = new Date(NOON - DAY).toISOString().slice(0, 10);
  const outing = { seq: 1, to: 'mountains', phase: 'there', at: NOON - DAY, ready: null, day, from: 600, why: 'I want to.', finds: [], foundOn: null, made: null, story: null };
  for (const out of [false, true]) {
    let host = { load: 'normal', space: 'plenty' };
    // Its account has nothing left: so it is in bed by day.
    const w = await third({ party: null, ...(out && { outing }) }, { readPlan: () => plan(100, 40), readHost: async () => host });
    /** Once the server is as it is said to be: whether it is asleep, what it has on by itself, and that this is in the picture of it asleep. */
    const seen = async (load, night) => {
      host = { load, space: 'plenty' };
      for (let i = 0; i < 1000; i++) {
        await w.tick();
        const { stage, mood } = (await w.body('/v1/buddy')).buddy;
        if ((mood.weather === 'storm') !== (load === 'strained')) continue;
        const o = { ...mood, stage, dressed: 'cap' };
        const [is, bare] = [mood.outfit, null].map((outfit) => (out ? bedSheet(w.genome(), 'cabin', { ...o, outfit, night }) : FR.buddySheet(w.genome(), { ...o, outfit })));
        assert.deepStrictEqual(same(await w.sheet(out ? 'bed' : 'buddy')), is);
        assert.strictEqual(is.frames.join() !== bare.frames.join(), mood.outfit !== null);
        return [mood.pose, mood.outfit];
      }
      throw new Error(`the server is never ${load}`);
    };
    try {
      await w.wears('cap');
      const where = out ? 'out there' : 'at home';
      assert.deepStrictEqual([await seen('normal', false), await seen('strained', false)], [['asleep', null], ['asleep', 'helmet']], where);
      w.go(14 * 60);
      assert.deepStrictEqual([await seen('strained', true), await seen('normal', true)], [['asleep', null], ['asleep', null]], where);
    } finally { await w.close(); }
  }
});
