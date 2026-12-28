'use strict';
// The birth certificate: what it says of one of the family, of whom it says nothing, and that the buddy itself hears nothing of it.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const B = require('../lib/buddy/birth');
const G = require('../lib/buddy/genome');
const S = require('../lib/buddy/state');
const FR = require('../lib/buddy/frames');
const { soulOf, THING_WORDS } = require('../lib/buddy/soul');
const { WORK } = require('../lib/buddy/world');
const { T0, DAY, MIN, NEXT_DAY, USAGE, seeded, scratch, file, setup, fakeTalker } = require('./fixtures/buddy-rig');

const SEED = '14'.repeat(32);
const born = (genome, bornAt = T0) => ({ generation: genome.generation, name: genome.name, genome, bornAt, retiredAt: null });
/** A family of so many, each the child of the one before it. */
function line(n, seed = SEED) {
  const all = [born(G.genomeFromSeed(seed))];
  while (all.length < n) all.push(born(G.childGenome(all.at(-1).genome)));
  return all;
}
/** Seeds that are the same ones each time. */
const seedOf = (i) => i.toString(16).padStart(8, '0').repeat(8);
/** The state of a family of so many, each hatched ten days after the one before, at that hour. */
function familyState(n, { at = T0 - n * 10 * DAY, seed = SEED, tz = null, change = () => {} } = {}) {
  const open = (state, now) => { const r = S.hatch(state, { client: 'desktop', now, tz }); assert.ok(r.state, r.error); return r.state; };
  let state = open(S.freshState({ seed, now: at }), at);
  for (let g = 2; g <= n; g++) {
    const then = at + (g - 1) * 10 * DAY;
    state = open(S.writeLife(state, 10_000, then - S.EGG_RESTS_MS).state, then);
  }
  change(state);
  return state;
}
/** That state in a folder of its own. */
function kept(state, dataDir = scratch()) {
  fs.mkdirSync(path.join(dataDir, 'buddy'), { recursive: true, mode: 0o700 });
  fs.writeFileSync(file(dataDir, 'state.json'), JSON.stringify(state), { mode: 0o600 });
  return dataDir;
}
const seedsOf = (genome) => [genome.seed, genome.parentSeed].filter(Boolean);
const get = (w, q = '') => w.call('GET', `/v1/garden/birth${q}`);
/** Somebody whose first words are so long that it is old after them, and has laid its egg. */
const lives = () => fakeTalker([{ ok: true, text: 'What a life.', usage: { inputTokens: 5_000_000, outputTokens: 0 } }]);
const hatch = (w) => w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
/** The parts of everybody an answer speaks of, each as { slot: id }. */
function partsIn(what, out = []) {
  if (!what || typeof what !== 'object') return out;
  const { parts } = what;
  if (Array.isArray(parts) && parts.some((p) => p.slot)) out.push(Object.fromEntries(parts.map((p) => [p.slot, p.id])));
  else if (parts && parts.body) out.push(Object.fromEntries(Object.entries(parts).map(([slot, p]) => [slot, p.id])));
  for (const v of Object.values(what)) partsIn(v, out);
  return out;
}

test('the first of a family: all of it, each part with how rare it is and the chance it had', () => {
  const [m] = line(1);
  const c = B.birthOf(m, { day: '2026-12-22' });
  assert.deepStrictEqual(Object.keys(c), ['generation', 'name', 'day', 'rarity', 'shimmer', 'parts', 'traits', 'likes', 'dislike', 'leanings', 'parent']);
  assert.deepStrictEqual([c.generation, c.name, c.day, c.rarity, c.shimmer, c.parent], [1, m.name, '2026-12-22', G.rarityOf(m.genome).tier, m.genome.shimmer, null]);
  assert.deepStrictEqual(c.parts.map((p) => p.slot), G.SLOTS);
  for (const p of c.parts) {
    assert.deepStrictEqual({ id: p.id, tier: p.tier }, m.genome.parts[p.slot]);
    assert.deepStrictEqual([p.name, p.from, p.earlier, p.odds], [G.partById(p.slot, p.id).name, null, null, G.chanceOf(p.slot, p.tier)]);
  }
  assert.deepStrictEqual(c.traits, G.AXES.map((axis) => ({ axis, value: m.genome.personality[axis] })));
  const words = { ...THING_WORDS, ...B.WORK_WORDS };
  assert.deepStrictEqual(c.likes, m.genome.likes.map((id) => ({ id, name: words[id] })));
  assert.deepStrictEqual(c.dislike, { id: m.genome.dislike, name: words[m.genome.dislike] });
  assert.deepStrictEqual([c.leanings.main.id, c.leanings.minor.id], [m.genome.proclivities.main, m.genome.proclivities.minor]);
});

test('the chance a part had is its own, as the parts of a first one are drawn', () => {
  // The chance of its class is for all the parts of that class together.
  const hundred = (slot, tier) => [G.chanceOf(slot, tier), G.partsAt(slot, tier).length];
  assert.deepStrictEqual([hundred('ears', 'common'), hundred('ears', 'uncommon'), hundred('body', 'rare'), hundred('palette', 'uncommon'), hundred('wings', 'legendary')], [[30, 2], [12.5, 2], [5, 2], [8.33, 3], [1, 1]]);
  for (const slot of G.SLOTS) {
    const all = G.CATALOGUE.slots[slot].reduce((sum, p) => sum + G.chanceOf(slot, p.tier), 0);
    assert.ok(Math.abs(all - 100) < 0.05, `${slot}: ${all}`);
  }
  // And that is how often they come. The draws are the same ones each time.
  const MANY = 20_000;
  const seen = new Map();
  for (let i = 0; i < MANY; i++) for (const [slot, { id }] of Object.entries(G.genomeFromSeed(seedOf(i)).parts)) seen.set(`${slot}/${id}`, (seen.get(`${slot}/${id}`) || 0) + 1);
  for (const [slot, parts] of Object.entries(G.CATALOGUE.slots)) {
    for (const { id, tier } of parts) {
      const chance = G.chanceOf(slot, tier) / 100;
      const off = Math.abs((seen.get(`${slot}/${id}`) || 0) - MANY * chance) / Math.sqrt(MANY * chance * (1 - chance));
      assert.ok(off < 4.5, `${slot}/${id}: ${seen.get(`${slot}/${id}`)} of ${MANY}, not about ${MANY * chance}`);
    }
  }
});

test('a child: each part is its parent\'s, or an earlier one\'s that skipped somebody, or new, and has no odds, for it was not rolled', () => {
  const back = new Set();
  const news = new Set();
  let lines = 0;
  for (let i = 0; i < 40; i++) {
    const family = line(8, seedOf(i));
    for (const m of family.slice(1)) {
      const c = B.birthOf(m, { family });
      const [parent, ...others] = family.slice(0, m.generation - 1).reverse();
      assert.deepStrictEqual(c.parent, { generation: parent.generation, name: parent.name });
      const has = (one, p) => one.genome.parts[p.slot].id === p.id;
      for (const p of c.parts) {
        // Word for word: whoever had it last, and nobody before says so of one that is called new.
        const last = others.find((o) => has(o, p));
        const said = has(parent, p) ? ['parent', null] : last ? ['earlier', { generation: last.generation, name: last.name }] : ['new', null];
        assert.deepStrictEqual([p.from, p.earlier, p.odds], [...said, null], `${i}, generation ${m.generation}, ${p.slot}`);
        if (p.from === 'earlier') back.add(p.slot);
      }
      const changed = c.parts.filter((p) => p.from !== 'parent').length;
      assert.ok(changed === 1 || changed === 2);
      news.add(changed);
      lines++;
    }
  }
  assert.strictEqual(lines, 280);
  assert.deepStrictEqual([...news].sort(), [1, 2]);
  assert.deepStrictEqual([...back].sort(), [...G.SLOTS].sort(), 'its pattern and its colour come back as well');
});

test('of a child nobody is said to have had what it has where that is not known', () => {
  const [parent, child] = line(2);
  const c = B.birthOf(child);
  assert.strictEqual(c.parent, null);
  assert.ok(c.parts.every((p) => p.from === null && p.earlier === null && p.odds === null));
  // Later ones do not matter to it.
  assert.deepStrictEqual(B.birthOf(parent, { family: [parent, child] }), B.birthOf(parent));
});

test('the certificate says what came back in a family of six, and who had it last', async () => {
  // The first of these families in which somebody has something that its parent does not have, and one before that had.
  const has = ({ family }) => family.some((m, i) => i > 1 && G.SLOTS.some((slot) => { const id = (g) => family[g].genome.parts[slot].id; return id(i) !== id(i - 1) && family.slice(0, i - 1).some((_, g) => id(g) === id(i)); }));
  let state;
  for (let i = 0; !state; i++) { const s = familyState(6, { seed: seedOf(i) }); if (has(s)) state = s; }
  const w = await setup({ dataDir: kept(state) });
  try {
    let back = 0;
    for (const m of state.family) {
      const { body } = await get(w, `?generation=${m.generation}`);
      for (const p of body.parts) {
        const had = state.family.filter((o) => o.generation < m.generation && o.genome.parts[p.slot].id === p.id).at(-1);
        if (m.generation === 1) assert.strictEqual(p.from, null);
        else assert.strictEqual(p.from, !had ? 'new' : had.generation === m.generation - 1 ? 'parent' : 'earlier');
        assert.deepStrictEqual(p.earlier, p.from === 'earlier' ? { generation: had.generation, name: had.name } : null);
        back += p.from === 'earlier' ? 1 : 0;
      }
    }
    assert.ok(back > 0);
  } finally { await w.close(); }
});

/** What says on which day somebody hatched: their certificate, by its generation. */
const daysOn = async (w, n) => { const out = []; for (let g = 1; g <= n; g++) out.push((await get(w, `?generation=${g}`)).body.day); return out; };

test('the day somebody hatched on is the one it was there and then, wherever its person moves to', async () => {
  // Half past eleven in the evening, which is the next morning already in Tokyo.
  const late = Date.UTC(2026, 11, 22, 23, 30);
  const w = await setup({ dataDir: seeded(SEED, late), talker: lives(), start: late });
  try {
    await hatch(w);
    await w.tickAt(late);
    w.at(late + DAY);
    assert.strictEqual((await hatch(w)).status, 200);
    assert.deepStrictEqual(await daysOn(w, 2), ['2026-12-22', '2026-12-23']);
    for (const tz of ['Asia/Tokyo', 'America/Los_Angeles']) {
      assert.strictEqual((await w.call('POST', '/v1/buddy/settings', { tz })).status, 200);
      assert.deepStrictEqual(await daysOn(w, 2), ['2026-12-22', '2026-12-23'], tz);
    }
  } finally { await w.close(); }
});

test('of those from before the day was kept it is worked out once, and stays', async () => {
  const late = Date.UTC(2025, 10, 4, 23, 30);
  const older = familyState(3, { at: late, tz: 'UTC', change: (s) => { delete s.hatch.day; for (const m of s.family) delete m.bornOn; } });
  const dataDir = kept(older);
  const said = ['2025-11-04', '2025-11-14', '2025-11-24'];
  const start = late + 30 * DAY;
  for (const tz of ['Asia/Tokyo', 'UTC']) {
    const w = await setup({ dataDir, start });
    try {
      assert.deepStrictEqual(await daysOn(w, 3), said);
      assert.strictEqual((await w.call('POST', '/v1/buddy/settings', { tz })).status, 200);
      assert.deepStrictEqual(await daysOn(w, 3), said, `moved to ${tz}`);
      // The garden has its cake on the day the paper says.
      w.at(Date.parse('2026-11-04T12:00:00Z') - 5 * 60 * MIN);
      assert.deepStrictEqual((({ years }) => years)((await w.call('GET', '/v1/garden')).body.today), 1);
    } finally { await w.close(); }
  }
  // It was no damage: nothing of it is put aside as such.
  assert.ok(!fs.readdirSync(path.join(dataDir, 'buddy')).some((f) => f.includes('.kept-')));
});

test('every part has a short name, and none that could stand in for another of its slot', () => {
  assert.deepStrictEqual(G.catalogueProblems(), []);
  for (const [slot, parts] of Object.entries(G.CATALOGUE.slots)) {
    assert.strictEqual(new Set(parts.map((p) => p.name)).size, parts.length, slot);
    for (const p of parts) {
      assert.ok(p.name.length <= 24, `${slot}/${p.id}: "${p.name}" is long`);
      assert.ok(!/\b(my|me|i)\b/i.test(p.name), `${slot}/${p.id}: "${p.name}" is in its own voice`);
    }
  }
  const nameless = structuredClone(G.CATALOGUE);
  delete nameless.slots.body[0].name;
  assert.deepStrictEqual(G.catalogueProblems(nameless), ['body/round: a part needs a name']);
  assert.deepStrictEqual(Object.keys(B.LEANINGS), G.PROCLIVITIES);
  // Of the work its person reads what it is, and the buddy goes on hearing of that from its raven.
  assert.deepStrictEqual(Object.keys(B.WORK_WORDS).sort(), Object.keys(WORK.loves).sort());
  for (const id of Object.keys(B.WORK_WORDS)) assert.notStrictEqual(THING_WORDS[id], B.WORK_WORDS[id]);
});

test('the certificate of the living one and of each old one, with their pictures as they were that day', async () => {
  const w = await setup({ dataDir: seeded(), talker: lives() });
  try {
    await hatch(w);
    const first = await get(w);
    assert.strictEqual(first.status, 200);
    assert.deepStrictEqual(first.body, B.birthOf(S.living(w.hub.state()), { day: '2026-12-22' }));
    assert.deepStrictEqual((await get(w, '?generation=1')).body, first.body);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=newborn-parent&generation=1')).status, 404, 'the first has no parent');

    await w.tickAt(T0);
    const young = (await w.call('GET', '/v1/buddy/sheet?of=newborn&generation=1')).body.key;
    const { wardrobe } = (await w.call('GET', '/v1/buddy')).body.buddy;
    assert.strictEqual((await w.call('POST', '/v1/buddy/dress', { outfit: wardrobe[0] })).status, 200);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=newborn&generation=1')).body.key, young, 'nothing it wears later gets into the picture of its first day');
    w.at(NEXT_DAY);
    assert.strictEqual((await hatch(w)).status, 200);
    const [parent, child] = w.hub.state().family;
    const now = await get(w);
    assert.deepStrictEqual(now.body, B.birthOf(child, { family: [parent, child], day: '2026-12-23' }));
    assert.deepStrictEqual([now.body.generation, now.body.parent], [2, { generation: 1, name: parent.name }]);
    assert.deepStrictEqual((await get(w, '?generation=1')).body, first.body, 'what is on one does not change');

    const own = (await w.call('GET', '/v1/buddy/sheet?of=newborn&generation=2')).body;
    const old = (await w.call('GET', '/v1/buddy/sheet?of=newborn-parent&generation=2')).body;
    const drawn = (genome, stage) => FR.buddySheet(genome, { stage, pose: 'idle', mood: 'content' });
    const { key, ...pictures } = own;
    assert.match(key, /^[0-9a-f]{16}$/);
    assert.deepStrictEqual(pictures, JSON.parse(JSON.stringify(drawn(child.genome, 'hatchling'))));
    assert.deepStrictEqual(old.frames, drawn(parent.genome, 'elder').frames);
    assert.notStrictEqual(old.key, key);
  } finally { await w.close(); }
});

test('whoever has not hatched is a surprise: no answer says anything of it, and there is no certificate of it to ask for', async () => {
  const w = await setup({ dataDir: seeded(), talker: lives() });
  const asks = ['', '?generation=1', '?generation=2', '?generation=3', '?generation=02', '?generation=2.0', '?generation=%202', '?generation=', '?generation=-1', '?generation=egg', '?generation=2&generation=1'];
  const all = async () => {
    const out = [];
    for (const q of asks) {
      out.push(await get(w, q));
      if (q) for (const of of ['newborn', 'newborn-parent']) out.push(await w.call('GET', `/v1/buddy/sheet${q}&of=${of}`));
    }
    return [...out, await w.call('GET', '/v1/buddy'), await w.call('GET', '/v1/garden')];
  };
  try {
    // Before the very first one there is nobody at all.
    const coming = G.genomeFromSeed(w.hub.state().seed);
    const before = await all();
    assert.ok(before.slice(0, -2).every((r) => r.status === 404), JSON.stringify(before.slice(0, -2).map((r) => r.status)));
    assert.ok(!JSON.stringify(before).includes(coming.name));
    assert.ok(!JSON.stringify(before).includes('"rarity"') && !JSON.stringify(before).includes('"tier"'));

    await hatch(w);
    const alone = (await get(w)).body;
    await w.tickAt(T0);
    assert.ok(w.hub.state().egg, 'its egg is there');
    const parent = S.living(w.hub.state());
    const child = G.childGenome(parent.genome);
    const waiting = await all();
    const say = JSON.stringify(waiting);
    assert.ok(!say.includes(child.name));
    assert.ok(!say.includes('"generation":2'));
    assert.strictEqual((await get(w, '?generation=2')).status, 404);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=newborn&generation=2')).status, 404);
    assert.strictEqual((await w.call('GET', '/v1/buddy/sheet?of=newborn-parent&generation=2')).status, 404);
    assert.deepStrictEqual((await get(w)).body, alone, 'and that of its parent is as it was before there was an egg');
    const its = Object.fromEntries(G.SLOTS.map((slot) => [slot, parent.genome.parts[slot].id]));
    const told = partsIn(waiting);
    assert.ok(told.length >= 3);
    for (const parts of told) assert.deepStrictEqual(parts, its, 'whoever has parts in an answer is its parent');

    w.at(NEXT_DAY);
    await hatch(w);
    assert.deepStrictEqual([(await get(w)).body.name, (await get(w, '?generation=2')).status], [child.name, 200], 'and once it has hatched it is there');
    assert.strictEqual((await get(w, '?generation=3')).status, 404);
  } finally { await w.close(); }
});

test('no certificate carries a seed, its voice or its soul, and it can only be read', async () => {
  const w = await setup({ dataDir: seeded(), talker: lives() });
  try {
    await hatch(w);
    await w.tickAt(T0);
    w.at(NEXT_DAY);
    await hatch(w);
    assert.strictEqual(w.hub.state().family.length, 2);
    const text = JSON.stringify([await get(w), await get(w, '?generation=1'), await w.call('GET', '/v1/buddy/sheet?of=newborn&generation=2')]);
    for (const seed of w.hub.state().family.flatMap((m) => seedsOf(m.genome))) assert.ok(!text.includes(seed) && !text.includes(seed.slice(0, 12)));
    assert.ok(!/"(seed|parentSeed|voice|personality|learned|saying|memory|soul|mutated|wish|letter)"|What a life/.test(text));
    const before = JSON.stringify(w.hub.state().family);
    for (const method of ['POST', 'PUT', 'DELETE']) assert.strictEqual((await w.call(method, '/v1/garden/birth?generation=1', method === 'DELETE' ? undefined : {})).status, 405);
    assert.strictEqual(JSON.stringify(w.hub.state().family), before);
  } finally { await w.close(); }
});

test('the buddy hears nothing of it, and the answers there were before are as they were', async () => {
  // Every short name is one that cannot be there by chance: wherever it turns up it was put there.
  const parts = Object.values(G.CATALOGUE.slots).flat();
  const names = parts.map((p) => p.name);
  const w = await setup({ dataDir: seeded(), talker: fakeTalker(Array.from({ length: 4 }, (_, i) => ({ ok: true, text: `Hello ${i}.`, usage: USAGE }))) });
  try {
    for (const p of parts) p.name = `Qx${p.id}`;
    await hatch(w);
    assert.match(JSON.stringify((await get(w)).body), /"Qx/, 'they are on its certificate');
    // It says nothing before that is saved, and leaves it out where the disk takes too long: then it is asked once more, an hour later.
    for (let hour = 0; hour < 12 && w.talker.calls.length < 2; hour++) {
      await w.tickAt(T0 + hour * 60 * MIN);
      await w.call('POST', '/v1/buddy/poke');
      await w.hub.settle();
    }
    assert.ok(w.talker.calls.length >= 2);
    const told = JSON.stringify(w.talker.calls);
    assert.ok(told.includes('# '), 'its soul is in there');
    assert.ok(!told.includes('Qx'));
    assert.ok(!/legendary|uncommon|\brarity\b|mutat|\bgenes?\b|birth certificate/i.test(told));
    const answers = JSON.stringify([await w.call('GET', '/v1/buddy'), await w.call('GET', '/v1/garden')]);
    assert.ok(!answers.includes('Qx') && !answers.includes('"traits"') && !answers.includes('"odds"') && !answers.includes('"likes"'));
  } finally {
    parts.forEach((p, i) => { p.name = names[i]; });
    await w.close();
  }
  assert.ok(!soulOf(G.genomeFromSeed(SEED)).includes('Qx'));
  // Only the hub, which answers a client, knows of the certificate at all.
  const lib = path.join(__dirname, '..', 'lib', 'buddy');
  const knows = fs.readdirSync(lib).filter((f) => f.endsWith('.js') && /require\('\.\/birth'\)/.test(fs.readFileSync(path.join(lib, f), 'utf8')));
  assert.deepStrictEqual(knows, ['hub.js']);
});
