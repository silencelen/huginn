'use strict';
// The buddy's saved state: a first hatch from the server's seed, a life book that
// lays an egg when it fills, the child taking over, and a client view that never
// carries the soul.

const { test } = require('node:test');
const assert = require('node:assert');
const S = require('../lib/buddy/state');
const G = require('../lib/buddy/genome');
const L = require('../lib/buddy/lifebook');

const SEED = 'ab'.repeat(32);
const T0 = Date.UTC(2026, 11, 22, 9, 0);
const OSLO = { name: 'Oslo', area: 'Oslo', country: 'Norway', north: 59.91, east: 10.75, tz: 'Europe/Oslo' };
/** An egg laid then has rested by T0. */
const LAID = T0 - S.EGG_RESTS_MS;

function hatched(seed = SEED) {
  const r = S.hatch(S.freshState({ seed, now: T0 }), { client: 'desktop', now: T0 });
  assert.ok(r.state, r.error);
  return r.state;
}

test('a fresh state has a seed and no buddy; garbage on disk starts over', () => {
  const s = S.freshState({ seed: SEED, now: T0 });
  assert.strictEqual(s.v, S.STATE_VERSION);
  assert.strictEqual(S.living(s), null);
  assert.strictEqual(S.view(s, { now: T0 }).canHatch, true);
  for (const junk of [null, 'x', [], { v: 1 }, { v: 1, seed: 'short' }, { v: 99, seed: SEED }]) {
    const n = S.normalize(junk, { now: T0, seed: 'cd'.repeat(32) });
    assert.strictEqual(n.seed, 'cd'.repeat(32));
    assert.deepStrictEqual(n.family, []);
  }
});

test('refusal: what is damaged, and what is only not ours to touch', () => {
  const good = JSON.parse(JSON.stringify(hatched()));
  assert.strictEqual(S.refusal(good), null);
  assert.strictEqual(S.refusal(JSON.parse(JSON.stringify(S.freshState({ seed: SEED, now: T0 })))), null, 'an egg that has not hatched is whole');
  assert.deepStrictEqual(S.refusal({ ...good, v: S.STATE_VERSION + 1 }), { why: 'was written by a newer huginn', leave: true });
  for (const v of [0, -1, 0.5, '1', null]) assert.deepStrictEqual(S.refusal({ ...good, v }), { why: 'is of no version this huginn knows', leave: false }, String(v));
  // With no family it is only whole when it says so: an empty list, and no hatch.
  const gone = [{ v: 1, seed: SEED }, { ...good, family: [] }, { ...good, family: null }, { ...good, hatch: null, family: {} }, { ...good, hatch: undefined, family: [] }];
  for (const junk of [null, [], 'x', { ...good, v: undefined }, { v: 1, seed: 'ab', hatch: null, family: [] }, ...gone]) assert.strictEqual(S.refusal(junk).leave, false, JSON.stringify(junk).slice(0, 80));
});

test('a lost seed is found again in the genes that grew from it', () => {
  let s = S.writeLife(hatched(), 10_000, LAID).state;
  s = S.hatch(s, { client: 'desktop', now: T0 + 2 }).state;
  const back = (hurt) => { const raw = JSON.parse(JSON.stringify(s)); hurt(raw); const repairs = []; return { state: S.normalize(raw, { now: T0 + 3, repairs }), repairs }; };
  for (const hurt of [(r) => { r.seed = 'AB'; }, (r) => { delete r.seed; }, (r) => { r.seed = 7; r.family[0] = null; }]) {
    const { state, repairs } = back(hurt);
    assert.strictEqual(state.seed, SEED);
    assert.deepStrictEqual(state.family.map((m) => m.name), s.family.map((m) => m.name));
    assert.ok(repairs.includes('its seed was taken from its genes'));
  }
  // Whose genes they are, they say themselves: with the first one gone the second is still the second.
  assert.deepStrictEqual(back((r) => { delete r.seed; r.family.shift(); }).state.family.map((m) => m.genome), s.family.map((m) => m.genome));
  // And the copy has the seed when nobody is left who carries it.
  const three = family3();
  const { state, repairs } = reread(three, (r) => { r.seed = null; r.family.splice(0, 2); }, three);
  assert.deepStrictEqual(state, three);
  assert.strictEqual(repairs[0], 'its seed was taken from the copy');
});

test('what a damaged state has lost of its life comes from the copy, and is told', () => {
  let s = S.writeLife(hatched(), 10_000, LAID).state;
  s = S.hatch(s, { client: 'desktop', tz: 'Europe/London', now: T0 + 2 }).state;
  s = S.learn(S.addLine(S.writeLife(s, 60, T0 + 3).state, { text: 'Hello.', now: T0 + 4 }), 'Rain is company.');
  const spare = structuredClone(s);
  // The state has gone on since its copy was made.
  s = S.addLine(S.writeLife(s, 40, T0 + 5).state, { text: 'Newer.', now: T0 + 6 });
  const life = (st) => { const m = st.family[1]; return [m.book.pages, m.learned, m.memory.length, m.bornAt, m.stats.lines]; };
  const read = (hurt, from) => { const raw = JSON.parse(JSON.stringify(s)); hurt(raw); const repairs = []; return { state: S.normalize(raw, { now: T0 + 9, repairs, spare: from }), repairs }; };
  assert.deepStrictEqual(read(() => { }, spare), { state: s, repairs: [] }, 'whole, it takes nothing from an older copy');
  assert.deepStrictEqual(life(read((r) => { r.family[1] = null; }, spare).state), life(spare));
  assert.deepStrictEqual(read((r) => { r.family.pop(); }, spare).state.family[1], spare.family[1], 'a generation that is missing');
  const parts = {
    book: [(r) => { r.family[1].book = null; }, (st) => st.family[1].book.pages], pages: [(r) => { r.family[1].book.pages = '700'; }, (st) => st.family[1].book.pages],
    learned: [(r) => { r.family[1].learned = 'x'; }, (st) => st.family[1].learned], memory: [(r) => { r.family[1].memory = {}; }, (st) => st.family[1].memory],
    stats: [(r) => { r.family[1].stats.lines = null; }, (st) => st.family[1].stats], bornAt: [(r) => { r.family[1].bornAt = 'then'; }, (st) => st.family[1].bornAt],
    talk: [(r) => { r.talk = []; }, (st) => st.talk], settings: [(r) => { r.settings = 'x'; }, (st) => st.settings], touch: [(r) => { r.touch = null; }, (st) => st.touch], hatch: [(r) => { r.hatch = 1; }, (st) => st.hatch],
  };
  for (const [name, [hurt, part]] of Object.entries(parts)) {
    const { state, repairs } = read(hurt, spare);
    assert.deepStrictEqual(part(state), part(spare), name);
    assert.strictEqual(repairs.length, 1, `${name}: ${repairs}`);
    assert.strictEqual(read(hurt, null).repairs.length, 1, `${name}, without a copy, is told too`);
    assert.strictEqual(read(hurt, { ...spare, seed: 'cd'.repeat(32) }).state.family[1].name, s.family[1].name, 'another family\'s copy is not used');
  }
  // Two damaged notes among good ones: the good ones are kept.
  assert.deepStrictEqual(read((r) => { r.family[1].memory.splice(1, 0, null, 7); }, spare).state.family[1].memory, s.family[1].memory);
});

/** Three generations, each with a lesson and a note of its own, the last one an elder whose egg waits. */
function family3() {
  let s = hatched();
  for (let g = 1; g <= 3; g++) {
    s = S.learn(S.addLine(s, { text: `Line of ${g}.`, now: T0 + g * 1000 }), `Lesson of ${g}.`);
    s = S.writeLife(s, 10_000, LAID).state;
    if (g < 3) s = S.hatch(s, { client: 'desktop', now: T0 + g * 1000 + 2 }).state;
  }
  return S.patchSettings(s, { route: 'api' }).state;
}
/** [s] as it comes back from disk after [hurt], with [spare] beside it, and what was told of it. */
function reread(s, hurt = () => { }, spare = null) {
  const raw = JSON.parse(JSON.stringify(s));
  hurt(raw);
  const repairs = [];
  return { state: S.normalize(raw, { now: T0 + 99_000, repairs, spare }), repairs };
}

test('a call that it makes only so often was made when either file knows of it', () => {
  const before = hatched();
  const made = structuredClone(before);
  Object.assign(made.mind, { thought: '2026-11-03', madeAt: T0 + 5 });
  const later = structuredClone(made);
  Object.assign(later.mind, { thought: '2026-11-04', madeAt: T0 + 6 });
  const read = (s, spare) => { const { state: { mind }, repairs } = reread(s, undefined, spare); return [mind.thought, mind.madeAt, repairs.length]; };
  assert.deepStrictEqual(read(before, made), ['2026-11-03', T0 + 5, 0], 'a power cut took the last save back');
  assert.deepStrictEqual([read(made, before), read(later, made), read(made, null)], [['2026-11-03', T0 + 5, 0], ['2026-11-04', T0 + 6, 0], ['2026-11-03', T0 + 5, 0]]);
  assert.deepStrictEqual(read(before, { ...made, seed: 'cd'.repeat(32) }), [null, 0, 0], 'that is another family');
});

test('how often it has thought again is what either file knows of, and stands in its mind until two days later', () => {
  const thinks = (s, minute, why, what) => { const at = T0 + minute * 60_000; const t = S.turns(s, { at, day: '2026-12-22', why }); return what ? S.turned(t, at, what) : t; };
  const paints = { does: 'painting', spot: null, house: 'library' };
  const one = thinks(hatched(), 0, 'rain', paints);
  const two = thinks(one, 100, 'back');
  assert.deepStrictEqual(two.mind.turns, [{ at: T0, day: '2026-12-22', by: 1, why: 'rain', ...paints }, { at: T0 + 6_000_000, day: '2026-12-22', by: 1, why: 'back', does: null, spot: null, house: null }]);
  assert.deepStrictEqual(S.unturned(two, T0 + 6_000_000), one);
  const read = (s, spare, hurt, now = T0 + DAY) => S.normalize(JSON.parse(JSON.stringify({ ...s, ...(hurt !== undefined && { mind: { ...s.mind, turns: hurt } }) })), { now, spare }).mind.turns;
  assert.deepStrictEqual([read(two, null), read(one, two), read(two, one), read(hatched(), two)], Array(4).fill(two.mind.turns), 'a power cut took the last save back');
  // From another family's copy nothing is taken, and what is no such thing is left out.
  assert.deepStrictEqual(read(one, { ...two, seed: 'cd'.repeat(32) }), one.mind.turns);
  const [it] = one.mind.turns;
  for (const no of [null, 7, 'x', {}, [null], [{ ...it, at: 'now' }], [{ ...it, day: 'today' }], [{ ...it, why: 'the budget' }], [{ ...it, does: 'flying' }], [{ ...it, house: 'server' }], [{ ...it, spot: 'in library' }], [{ ...it, by: 0 }]]) assert.deepStrictEqual(read(one, null, no), [], JSON.stringify(no));
  assert.deepStrictEqual(read(one, null, [{ ...it, secret: 'x' }]), [it]);
  let s = one;
  for (let i = 1; i < 9; i++) s = thinks(s, i * 100, 'dry');
  assert.strictEqual(s.mind.turns.length, 6);
  // A clock that was ahead has written of a day still to come: that is of today, and holds no longer.
  const ahead = { ...one, mind: { ...one.mind, turns: [{ ...it, at: T0 + 9 * DAY, day: '2026-12-31' }] } };
  const right = S.daysRight(ahead, '2026-12-22', T0);
  assert.deepStrictEqual(right.mind.turns, [{ ...it, at: T0 - 1, does: null, house: null }]);
  assert.strictEqual(S.daysRight(right, '2026-12-22', T0), right);
  assert.strictEqual(S.daysRight(two, '2026-12-22', T0), two);
});

test('whichever generation is missing comes back in its own place, from the copy or grown again', () => {
  const s = family3();
  for (const g of [1, 2, 3]) {
    const gone = (r) => { r.family.splice(g - 1, 1); };
    const copied = reread(s, gone, s);
    assert.deepStrictEqual(copied.state, s, `${g}, with a copy`);
    assert.deepStrictEqual(copied.repairs, [`generation ${g} was missing, and is taken from the copy`]);
  }
  // Without a copy its genes are the ones it had, and it lived when its family says it did.
  for (const g of [1, 2]) {
    const { state, repairs } = reread(s, (r) => { r.family.splice(g - 1, 1); });
    const dates = (st) => st.family.map((m) => [m.generation, m.name, m.bornAt, m.retiredAt]);
    assert.deepStrictEqual([dates(state), state.family.map((m) => m.genome)], [dates(s), s.family.map((m) => m.genome)], `${g}, grown again`);
    assert.deepStrictEqual(repairs, [`generation ${g} was missing, and is grown again`]);
    assert.deepStrictEqual(state.family.filter((m) => m.generation !== g), s.family.filter((m) => m.generation !== g), 'nobody else is touched');
  }
  // A number that is damaged, and one that is there twice.
  assert.deepStrictEqual(reread(s, (r) => { r.family[1].generation = 7; r.family[2].generation = null; }).state, s);
  assert.deepStrictEqual(reread(s, (r) => { r.family.push(structuredClone(r.family[2])); }).state, s);
});

test('a stop just after a hatch: a file one generation behind its copy does not offer the same egg again', () => {
  let before = S.dress(S.play(S.writeLife(hatched(), 10_000, LAID).state, 'pet', T0 + 1).state, 'hat').state;
  before = S.patchSettings(before, { hemisphere: 'south' }).state;
  const after = S.hatch(before, { client: 'desktop', now: T0 + 2 }).state;
  const { state, repairs } = reread(before, () => { }, after);
  assert.deepStrictEqual([state.family, state.egg, state.dressed, state.touch], [after.family, null, null, after.touch]);
  assert.strictEqual(S.view(state, { now: T0 + 9 }).canHatch, false);
  assert.match(S.hatch(state, { client: 'desktop', now: T0 + 10 }).error, /already hatched/);
  assert.deepStrictEqual(repairs, ['generation 2 was missing, and is taken from the copy']);
});

test('an egg and the book that laid it speak for each other', () => {
  const elder = S.writeLife(hatched(), 10_000, T0).state;
  const { state } = reread(elder, (r) => { r.family[0].book = null; });
  assert.deepStrictEqual([state.family[0].book, state.egg], [elder.family[0].book, elder.egg], 'its egg waits, so the book was full');
  const young = reread(hatched(), (r) => { r.egg = { laidAt: T0 }; });
  assert.deepStrictEqual([young.state.egg, young.repairs], [null, ['it had an egg before its time']], 'nobody is retired by an egg nobody laid');
  // Those in the garden each laid the egg the next one came from, whatever a copy of before that day says.
  const s = family3();
  const early = structuredClone(s);
  early.family[1].book = { pages: 3, stage: 'hatchling', full: false };
  for (const copy of [null, early]) assert.deepStrictEqual(reread(s, (r) => { r.family[0].book = 'x'; r.family[1].book = null; }, copy).state.family, s.family);
});

test('whose words they were, and whose treat, is a part of them: without it they come from the copy', () => {
  let s = S.addLine(hatched(), { text: 'Mine.', now: T0 + 1 });
  s = S.startTreat(s, 'snack', T0 + 2).state;
  s = S.finishTreat(s, 1, { work: { id: 'w1', kind: 'text', title: 'Puddles', building: 'library' } }, T0 + 3);
  const hurt = (r) => { delete r.talk.lines[0].generation; r.treat.current.generation = 'x'; };
  assert.deepStrictEqual(reread(s, hurt, s), { state: s, repairs: ['talk.lines, treat.current taken from the copy'] });
  const alone = reread(s, hurt);
  assert.deepStrictEqual([alone.state.talk.lines, alone.state.treat.current, alone.repairs], [[], null, ['talk.lines, treat.current lost']], 'and it is told');
});

test('what one file has lost and the other still has is whole again, part by part', () => {
  const s = family3();
  const older = structuredClone(s);
  const m = older.family[2];
  m.learned = ['Lesson of 3.', 'Rain is company.'];
  m.memory = ['One.', 'Two.', 'Three.'];
  const main = structuredClone(older);
  main.family[2].learned.push('Quiet is a gift.');
  main.family[2].memory.push('Four.');
  const hurt = reread(main, (r) => { r.family[2].learned[1] = null; r.family[2].memory[0] = 7; }, older).state.family[2];
  assert.deepStrictEqual([hurt.learned, hurt.memory], [main.family[2].learned, main.family[2].memory], 'a lesson only the copy has, and one only the file has');
  // Damage in both, never in the same part.
  const cases = [
    [(r) => { r.talk.moments = null; }, (r) => { r.talk.lines = null; }], [(r) => { r.family[2].stats.lines = null; }, (r) => { r.family[2].stats.tokensOut = null; }],
    [(r) => { delete r.settings.route; }, (r) => { delete r.settings.tz; }], [(r) => { r.touch.pets = 'x'; }, (r) => { r.touch.day = 5; }], [(r) => { r.family[0].bornAt = null; }, (r) => { r.family[0].name = ''; }],
    [(r) => { r.family.shift(); }, (r) => { r.family.pop(); }], [(r) => { r.family[1].genome.voice = 'x'; }, (r) => { r.family[1].genome.likes = []; }],
  ];
  const lived = S.play(S.addLine(s, { text: 'Mine.', now: T0 + 9000 }), 'pet', T0 + 9000).state;
  for (const [a, b] of cases) {
    const copy = reread(lived, b).state;
    const { state, repairs } = reread(lived, a, copy);
    assert.deepStrictEqual(state, lived, `${a} | ${b}`);
    assert.strictEqual(repairs.length, 1, `${a}: ${repairs}`);
  }
});

test('a damaged copy changes nothing in a file that is whole', () => {
  const s = family3();
  const hurts = [(r) => { r.family.shift(); }, (r) => { r.family[0].genome.seed = 'x'; }, (r) => { r.family[1].genome.seed = 'x'; }, (r) => { r.family[1].genome = null; }, (r) => { r.family = [null, 7, []]; },
    (r) => { r.settings = null; r.talk = 5; r.touch = []; }, (r) => { r.family[2].generation = 1; }, (r) => { r.egg = null; }, (r) => { r.family.pop(); }];
  for (const hurt of hurts) assert.deepStrictEqual(reread(s, () => { }, reread(s, hurt).state), { state: s, repairs: [] }, String(hurt));
});

test('one damaged record is mended, and no generation is ever lost', () => {
  let s = S.writeLife(hatched(), 10_000, LAID).state;
  s = S.hatch(s, { client: 'desktop', now: T0 + 2 }).state;
  s = S.writeLife(s, 10_000, LAID).state;
  const names = s.family.map((m) => m.name);
  const after = (hurt) => {
    const raw = JSON.parse(JSON.stringify(s));
    hurt(raw);
    const repairs = [];
    const back = S.normalize(raw, { now: T0 + 9, repairs });
    assert.deepStrictEqual(back.family.map((m) => m.generation), [1, 2]);
    assert.ok(S.living(back) && back.hatch && back.egg, 'alive, hatched, and its egg waits');
    assert.strictEqual(S.view(back, { now: T0 + 9 }).canHatch, true);
    assert.strictEqual(S.hatch(back, { client: 'android', now: T0 + 10 }).state.family.length, 3, 'and the line goes on');
    assert.ok(S.familyView(back).every((m) => Number.isFinite(m.rarity.score)));
    return { back, repairs };
  };
  assert.deepStrictEqual(after(() => { }).repairs, []);
  assert.deepStrictEqual(after((r) => { r.hatch.client = 'web'; }).repairs, ['where it hatched was not known']);
  assert.deepStrictEqual(after((r) => { delete r.hatch; }).back.family.map((m) => m.name), names);
  assert.deepStrictEqual(after((r) => { delete r.egg; }).repairs, ['its egg was missing']);
  // Its genes come back as they were, from the seed alone.
  for (const hurt of [(r) => { r.family[1] = null; }, (r) => { delete r.family[1].genome; }, (r) => { r.family[1].genome.parts = []; }, (r) => { r.family[0] = 7; }]) {
    const { back, repairs } = after(hurt);
    assert.deepStrictEqual(back.family.map((m) => m.name), names);
    assert.deepStrictEqual(back.family.map((m) => m.genome.parts), s.family.map((m) => m.genome.parts));
    assert.strictEqual(repairs.length > 0, true);
  }
  assert.deepStrictEqual(after((r) => { delete r.family[0].genome.parts.tail; }).repairs, ['generation 1: tail was grown again']);
});

test('the first hatch comes from the seed: the same seed is the same buddy', () => {
  const a = hatched();
  const b = hatched();
  const m = S.living(a);
  assert.deepStrictEqual(m.genome, G.genomeFromSeed(SEED));
  assert.strictEqual(m.name, S.living(b).name);
  assert.strictEqual(m.generation, 1);
  assert.deepStrictEqual(a.hatch, { at: T0, client: 'desktop', day: '2026-12-22' });
  assert.deepStrictEqual(S.hatch(a, { client: 'android', now: T0 + 1 }), { error: 'already hatched' });
  assert.match(S.hatch(S.freshState({ seed: SEED }), { client: 'tv' }).error, /desktop or android/);
});

test('a saved state reads back the same', () => {
  let s = hatched();
  s = S.addLine(s, { text: 'Hello there.', now: T0 + 1000 });
  s = S.learn(s, 'Mornings are kind.');
  s = S.patchSettings(s, { route: 'api', tz: 'Europe/London' }).state;
  s = S.setHush(s, { minutes: 30 }, T0).state;
  const back = S.normalize(JSON.parse(JSON.stringify(s)), { now: T0 + 2000 });
  assert.deepStrictEqual(back, s);
});

test('one damaged setting does not take the others with it', () => {
  const s = hatched();
  const raw = JSON.parse(JSON.stringify(s));
  raw.settings = { route: 'api', tz: 'Not/AZone', place: OSLO };
  const back = S.normalize(raw, { now: T0 });
  assert.deepStrictEqual(back.settings, { route: 'api', tz: null, place: OSLO });
  for (const place of ['Oslo', { ...OSLO, tz: 'Not/AZone' }, { ...OSLO, north: 91 }]) assert.deepStrictEqual(S.normalize({ ...raw, settings: { route: 'api', tz: null, place } }, { now: T0 }).settings, { route: 'api', tz: null, place: null });
});

test('its garden is where the server is, or else in a place its person has set', () => {
  const { zoneBy, hemisphereOf: half } = S;
  const of = (patch) => S.patchSettings(S.freshState({ now: T0 }), patch).state;
  // Whichever client it hatched on: the server's own zone goes before that, but for one that is nowhere.
  const sydney = of({ tz: 'Australia/Sydney' });
  assert.deepStrictEqual([zoneBy(sydney, 'Europe/London'), zoneBy(sydney, 'UTC'), zoneBy(sydney, 'Etc/GMT+3'), zoneBy(sydney, null), zoneBy(of({}), 'UTC'), zoneBy(of({}))],
    ['Europe/London', 'Australia/Sydney', 'Australia/Sydney', 'Australia/Sydney', 'UTC', null]);
  assert.deepStrictEqual([half(of({}), null), half(of({}), 'Pacific/Auckland'), half(sydney, 'Europe/London'), half(sydney, 'UTC')], ['north', 'south', 'north', 'south']);
  const oslo = of({ place: OSLO, tz: 'Australia/Sydney' });
  assert.deepStrictEqual([zoneBy(oslo, 'Pacific/Auckland'), half(oslo, 'Pacific/Auckland'), S.offsetMinutes(oslo, T0, 'Pacific/Auckland')], ['Europe/Oslo', 'north', 60]);
  assert.strictEqual(half(of({ place: { ...OSLO, name: 'Quito', north: -0.23, east: -78.5, tz: 'America/Guayaquil' } }), 'Europe/Oslo'), 'south');
  assert.deepStrictEqual(S.view(oslo, { serverZone: 'Pacific/Auckland' }).settings, { route: 'plan', tz: 'Australia/Sydney', place: OSLO, zone: 'Europe/Oslo', hemisphere: 'north' });
  assert.deepStrictEqual(reread(oslo), { state: oslo, repairs: [] });
  assert.deepStrictEqual(S.patchSettings(oslo, { place: null }).state.settings.place, null);
});

test('a place is a name, where that is and its zone, and nothing else that somebody sends', () => {
  const s = hatched();
  const place = (v) => { const { state, error } = S.patchSettings(s, { place: v }); return error ? 'refused' : state.settings.place; };
  assert.deepStrictEqual(place({ ...OSLO, population: 7, north: 59.91273, east: 10.74609 }), OSLO, 'to a hundredth of a degree');
  assert.deepStrictEqual(place({ name: ' Oslo ', north: 59.91, east: 10.75, tz: 'europe/oslo' }), { ...OSLO, area: null, country: null });
  for (const v of ['Oslo', 7, [], {}, { ...OSLO, name: '' }, { ...OSLO, name: 'x'.repeat(81) }, { ...OSLO, name: 7 }, { ...OSLO, area: '' }, { ...OSLO, country: ['Norway'] }, { ...OSLO, north: '59' }, { ...OSLO, north: 90.1 },
    { ...OSLO, east: -181 }, { ...OSLO, east: NaN }, { ...OSLO, tz: null }, { ...OSLO, tz: 'Mars/Olympus' }]) assert.strictEqual(place(v), 'refused', JSON.stringify(v));
});

test('life: stages pass, a full book lays the egg, and the egg hatches the next generation', () => {
  let s = hatched();
  s = S.learn(s, 'Rain is good company.');
  const r1 = S.writeLife(s, 60, T0 + 1);
  assert.deepStrictEqual(r1.events, ['stage:fledgling']);
  const r2 = S.writeLife(r1.state, 10_000, T0 + 2);
  assert.deepStrictEqual(r2.events, ['stage:grown', 'stage:elder', 'full', 'egg']);
  s = r2.state;
  assert.deepStrictEqual(s.egg, { laidAt: T0 + 2, told: [] });
  assert.deepStrictEqual(S.writeLife(s, 5, T0 + 3).events, [], 'a full book takes no more pages');
  // It rests before it hatches, and says for how long.
  const ready = T0 + 2 + S.EGG_RESTS_MS;
  assert.deepStrictEqual([ready - 1, ready].map((now) => S.view(s, { now })).map((v) => [v.canHatch, v.egg]), [false, true].map((can) => [can, { laidAt: T0 + 2, hatchesAt: ready }]));
  assert.deepStrictEqual(S.hatch(s, { client: 'android', now: ready - 1 }), { error: 'the egg is still resting' });
  assert.strictEqual(S.view(s, { now: T0 }).canHatch, true, 'and no clock that was put back keeps it in there');

  s = S.dress(S.patchSettings(s, {}).state, 'spectacles').state;
  const h = S.hatch(s, { client: 'android', now: ready });
  assert.deepStrictEqual(h.events, ['hatched', 'generation:2']);
  const [parent, child] = h.state.family;
  assert.strictEqual(parent.retiredAt, ready);
  assert.strictEqual(child.generation, 2);
  assert.deepStrictEqual(child.genome, G.childGenome(parent.genome));
  assert.strictEqual(child.saying, 'Rain is good company.', 'the one Learned line is the family saying');
  assert.match(child.memory.join(' '), new RegExp(`${parent.name}'s egg`));
  assert.strictEqual(h.state.egg, null);
  assert.strictEqual(h.state.dressed, null, 'the child starts in its own clothes');
  assert.strictEqual(S.living(h.state), child);
  assert.ok(S.wardrobe(h.state).includes('heirloom'));
});

test('its egg is told of what the family has made, and whoever hatches from it remembers that', () => {
  let s = S.writeLife(hatched(), 10_000, LAID).state;
  const { name } = S.living(s);
  const works = Array.from({ length: 14 }, (_, i) => ({ id: `w${i + 1}`, kind: i % 2 ? 'tune' : 'painting', title: `Pears ${i + 1}`, maker: i ? name : 'Veneiu', generation: i ? 1 : 0 }));
  s = S.tellEgg(s, works[0], T0);
  s = S.tellEgg(s, works[1], T0 + 1);
  assert.deepStrictEqual(s.egg.told, [{ id: 'w1', at: T0 }, { id: 'w2', at: T0 + 1 }]);
  assert.strictEqual(S.tellEgg(s, works[0], T0 + 2), s, 'of nothing twice');
  assert.strictEqual(S.tellEgg(hatched(), works[0], T0).egg, null);
  assert.deepStrictEqual(S.living(s).memory.slice(-2), ['I told my egg of Pears 1, a painting by Veneiu.', 'I told my egg of Pears 2, a tune I made.']);
  let much = s;
  for (const w of works) much = S.tellEgg(much, w, T0 + 3);
  assert.strictEqual(much.egg.told.length, S.TOLD_MAX);

  assert.deepStrictEqual(reread(much), { state: much, repairs: [] });
  const torn = reread(s, (r) => { r.egg.told.push(null, { id: '../x', at: 1 }, { id: 'w3', at: 'x' }); });
  assert.deepStrictEqual(torn.state.egg, s.egg);
  const early = reread(s, (r) => { delete r.egg; });
  assert.deepStrictEqual([early.state.egg.told, S.hatches(early.state, T0 + 99_000)], [[], true], 'one that was lost is not kept waiting');

  const child = S.living(S.hatch(s, { client: 'desktop', now: T0 + 5, told: works.slice(0, 2) }).state);
  assert.deepStrictEqual(child.heard, ['w1', 'w2']);
  assert.deepStrictEqual(child.memory.slice(0, 3), [`In my egg ${name} told me of Pears 1, a painting by Veneiu.`, `In my egg ${name} told me of Pears 2, a tune by ${name}.`, `I hatched from ${name}'s egg. ${name} sits up in the oak now.`]);
});

test('whoever hands over climbs the tree once, and its child remembers it', () => {
  const s = S.hatch(S.writeLife(hatched(), 10_000, LAID).state, { client: 'desktop', now: T0 }).state;
  assert.deepStrictEqual([hatched().handover, s.handover], [null, 1]);
  assert.strictEqual(S.climbed(s, 2), s);
  const up = S.climbed(s, 1);
  assert.strictEqual(up.handover, null);
  assert.match(S.living(up).memory.at(-1), new RegExp(`^${up.family[0].name} took me to the foot of the family's tree`));
  assert.strictEqual(up.family[0].memory.length, s.family[0].memory.length, 'and this is the child\'s to remember');
  assert.strictEqual(S.climbed(up, 1), up);
  assert.deepStrictEqual([reread(s), reread(up)], [{ state: s, repairs: [] }, { state: up, repairs: [] }]);
  for (const odd of ['1', 2, 7, {}]) assert.strictEqual(reread(s, (r) => { r.handover = odd; }).state.handover, null, String(odd));
});

test('its days are a part of its life, and it has the last of them in mind', () => {
  const bed = (day, taken) => [4, 5, 6].find((n) => !taken.has(n)) ?? null;
  let s = S.countDay(hatched(), '2026-12-22', { births: 1, visits: 1 }, bed);
  assert.deepStrictEqual(s.days, [{ day: '2026-12-22', bed: 4, kind: null, births: 1, visits: 1 }]);
  assert.strictEqual(S.countDay(s, '2026-12-22', {}, bed), s, 'and nothing to save');
  s = S.countDay(s, '2026-12-23', { turns: 200 }, bed);
  s = S.countDay(s, '2026-12-24', {}, bed);
  assert.deepStrictEqual(s.days.map((d) => [d.day, d.bed, d.kind]), [['2026-12-22', 4, 'special'], ['2026-12-23', 5, 'busy'], ['2026-12-24', 6, null]]);
  const last = ['Tuesday was a day to remember. A purple flower grew for it.', 'Wednesday was a busy day. A yellow flower grew for it.'];
  const by = Date.UTC(2026, 11, 24, 12);
  assert.deepStrictEqual(S.lastDays(s, by, 0), last);
  // They come every day, for months, and take the place of nothing it remembers.
  let long = s;
  for (let i = 25; i < 90; i++) long = S.countDay(long, new Date(Date.UTC(2026, 11, i)).toISOString().slice(0, 10), { storm: 900 }, bed);
  assert.deepStrictEqual([S.living(long).memory, S.lastDays(long, Date.UTC(2026, 11, 89, 12), 0).length], [S.living(s).memory, 3]);
  // What was before it hatched were its parent's days.
  const child = S.hatch({ ...S.writeLife(s, 10_000, LAID).state, days: s.days }, { client: 'desktop', now: Date.UTC(2026, 11, 23, 12) }).state;
  assert.deepStrictEqual(S.lastDays(child, by, 0), last.slice(1));
  // A day of a clock that was years ahead is not one of them.
  const wrong = S.countDay(S.countDay(S.countDay(s, '2040-05-05', { turns: 400 }, bed), '2040-05-06', {}, bed), '2026-12-24', {}, bed);
  assert.deepStrictEqual([wrong.days.at(-1).day, S.lastDays(wrong, by, 0)], ['2040-05-05', last]);
  assert.deepStrictEqual(reread(s), { state: s, repairs: [] });
  const hurt = (r) => { r.days[1] = { day: 'yesterday', bed: 5, kind: null }; r.days[2].turns = 'many'; r.days.push({ ...r.days[0] }); };
  const alone = reread(s, hurt);
  assert.deepStrictEqual([alone.state.days, alone.repairs], [[s.days[0], s.days[2]], ['days lost']]);
  assert.deepStrictEqual(reread(s, hurt, s).state.days, s.days);
  // The copy is from the evening before: what is sound here is not what it was then.
  const older = { ...s, days: [s.days[0], { ...s.days[1], kind: null, turns: 2 }], news: [{ id: 'w1', carried: false }, { id: 'w2', carried: false }] };
  const now = { ...s, news: [{ id: 'w2', carried: true }] };
  const back = reread(now, (r) => { r.days[0].bed = 'x'; r.news.push('w9'); }, older);
  assert.deepStrictEqual([back.state.days, back.state.news], [s.days, now.news], 'and what has been seen since is not new again');
  assert.deepStrictEqual(back.repairs, ['some of its news is left out', 'days taken from the copy']);
});

const DAY = 24 * 3600_000;
const dayOf = (t) => new Date(t).toISOString().slice(0, 10);
/** What it can have thought of a day (mind.js readThoughts), with this of it. */
const thought = (o) => ({ diary: null, mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null, ...o });
/** A buddy with a day it can think over, and one after that. */
function withDays(s = hatched()) {
  const bed = (day, taken) => [4, 5, 6].find((n) => !taken.has(n)) ?? null;
  return S.countDay(S.countDay(s, dayOf(T0), { turns: 3 }, bed), dayOf(T0 + DAY), {}, bed);
}

test('what it thinks of a day becomes a part of it', () => {
  const s = withDays();
  const all = thought({ diary: 'I counted the clouds.', mind: ['moon', 'cake'], wish: { kind: 'tune', about: 'rain' }, spot: 'tree', pastime: 'reading', home: { thing: 'bench', corner: 'tree' }, make: true });
  const t = S.think(s, dayOf(T0), all, T0 + 9);
  const m = S.living(t);
  assert.deepStrictEqual([t.days[0].line, t.days[0].by, t.days[1].line], ['I counted the clouds.', 1, undefined]);
  assert.deepStrictEqual([m.mind, m.wish, m.ways], [['moon', 'cake'], { kind: 'tune', about: 'rain' }, { spot: 'tree', pastime: 'reading', since: { spot: dayOf(T0), pastime: dayOf(T0) } }]);
  assert.deepStrictEqual(t.home, [{ thing: 'bench', corner: 'tree', day: dayOf(T0), generation: 1, placed: false }]);
  assert.deepStrictEqual(t.mind, { seq: 0, idea: null, askedAt: 0, make: T0 + 9, madeAt: 0, thought: dayOf(T0), ahead: 0, turns: [] });
  assert.deepStrictEqual(m.memory.slice(S.living(s).memory.length), ['I found a small bench and brought it home. Its place is at the foot of the tree.']);
  const told = ['On Tuesday I wrote in my diary: I counted the clouds.'];
  assert.deepStrictEqual(S.lastDays(t, T0 + DAY, 0), told);
  assert.deepStrictEqual(S.lastDays(t, T0 + DAY, 0, { before: dayOf(T0) }), []);
  // Whoever hatches on that day has seen it too, and has written nothing about it.
  const child = S.hatch(S.writeLife(t, 10_000, LAID).state, { client: 'desktop', now: T0 + 5 }).state;
  assert.deepStrictEqual(S.lastDays(child, T0 + DAY, 0), [], 'and of a day like most there is nothing to say');
  assert.deepStrictEqual(reread(t), { state: t, repairs: [] });
  // A day of which it has nothing to say keeps the ways it has, and is over with that as well.
  const dull = S.think(t, dayOf(T0 + DAY), thought({ mind: ['sun'] }), T0 + DAY);
  assert.deepStrictEqual([dull.days[1].line, S.living(dull).mind, S.living(dull).ways, S.living(dull).wish, dull.mind.make], ['', ['sun'], m.ways, m.wish, T0 + 9]);
  const none = S.think(t, dayOf(T0 + DAY), null);
  assert.deepStrictEqual(none, { ...t, days: [t.days[0], { ...t.days[1], line: '' }], mind: { ...t.mind, thought: dayOf(T0 + DAY) } });
  assert.strictEqual(S.think(t, '2020-01-01', all), t);
  // Where it could not even be asked, that day is still to be thought over.
  assert.deepStrictEqual(S.unthink(none, dayOf(T0 + DAY)), { ...t, mind: { ...t.mind, thought: null } });
  assert.strictEqual(S.unthink(none, dayOf(T0)), none);
});

test('now and then it may bring something home, ask, or make something: one thing at a time', () => {
  const s = withDays();
  const may = (st, n = 0) => S.mayDecide(st, dayOf(T0 + n * DAY), T0 + n * DAY);
  assert.deepStrictEqual(may(s), { home: true, ask: true, make: true, letter: false, name: false });
  const t = S.think(s, dayOf(T0), thought({ home: { thing: 'bench', corner: 'tree' }, idea: { text: 'May I paint?', size: 'meal' } }), T0);
  assert.deepStrictEqual(may(t, 9), { home: false, ask: false, make: false, letter: false, name: false }, 'nobody has seen the last one yet, nor answered');
  assert.deepStrictEqual(may({ ...s, mind: { ...s.mind, make: T0 } }), { home: true, ask: false, make: false, letter: false, name: false });
  const there = S.placed(t, 'bench');
  assert.deepStrictEqual([there.home[0].placed, S.placed(there, 'bench'), S.placed(there, 'gnome')], [true, there, there]);
  assert.deepStrictEqual([2, 3].map((n) => may(there, n).home), [false, true]);
  const made = { ...s, mind: { ...s.mind, madeAt: T0 } };
  assert.deepStrictEqual([may(made, 6).make, may(made, 7).make], [false, true]);
});

test('who is old writes one letter to its child, and nobody reads that before the child has hatched', () => {
  let s = withDays();
  const may = (st) => S.mayDecide(st, dayOf(T0), T0).letter;
  while (S.living(s).book.stage !== 'elder') { assert.strictEqual(may(s), false, S.living(s).book.stage); s = S.writeLife(s, 40, T0).state; }
  assert.strictEqual(may(s), true, 'as soon as it is old: its egg may hatch before the next evening');
  const letter = 'Count the ducks every morning. I wish you warm soup.';
  s = S.think(s, dayOf(T0), thought({ letter, home: { thing: 'bench', corner: 'tree' } }), T0);
  assert.deepStrictEqual([S.living(s).wrote, may(s), S.living(s).memory.slice(-2).map((l) => l.slice(0, 16))], [letter, false, ['I wrote a letter', 'I found a small ']]);
  assert.strictEqual(S.living(S.think(s, dayOf(T0 + DAY), thought({ letter: 'Another one.' }), T0)).wrote, letter);
  assert.deepStrictEqual(reread(s), { state: s, repairs: [] });
  s = S.writeLife(s, 10_000, LAID).state;
  assert.ok(![S.view(s), S.familyView(s)].some((v) => JSON.stringify(v).includes('ducks')));
  const { state: next } = S.hatch(s, { client: 'desktop', now: LAID + S.EGG_RESTS_MS });
  assert.deepStrictEqual(S.familyView(next).map((m) => m.letter), [letter, null]);
  const child = S.living(next);
  assert.deepStrictEqual([child.wrote, child.memory.filter((l) => /letter/.test(l))], [null, [`A letter from ${next.family[0].name} lay beside me in the egg. I know it by heart.`]]);
  assert.deepStrictEqual(reread(next), { state: next, repairs: [] });
  // Whoever did not come to write one leaves none, and one from before there were any has lost nothing.
  const none = S.hatch(S.writeLife(withDays(), 10_000, LAID).state, { client: 'desktop', now: LAID + S.EGG_RESTS_MS }).state;
  assert.ok(S.familyView(none).every((m) => m.letter === null) && !S.living(none).memory.some((l) => /letter/.test(l)));
  const before = structuredClone(none);
  for (const m of before.family) for (const later of ['wrote', 'heir', 'calls']) delete m[later];
  assert.deepStrictEqual(reread(before), { state: none, repairs: [] });
});

test('who is old names its child, and that hatches with this name', () => {
  let s = withDays();
  const may = (st) => S.mayDecide(st, dayOf(T0), T0).name;
  const rolled = G.childGenome(S.living(s).genome).name;
  while (S.living(s).book.stage !== 'elder') { assert.strictEqual(may(s), false, S.living(s).book.stage); s = S.writeLife(s, 40, T0).state; }
  assert.strictEqual(may(s), true);
  s = S.think(s, dayOf(T0), thought({ name: 'Pilo' }), T0);
  assert.deepStrictEqual([S.living(s).heir, may(s), S.living(s).memory.at(-1)], ['Pilo', false, 'I have a name for that child: Pilo.']);
  assert.strictEqual(S.living(S.think(s, dayOf(T0 + DAY), thought({ name: 'Taro' }), T0)).heir, 'Pilo', 'it does not name it twice');
  assert.deepStrictEqual(reread(s), { state: s, repairs: [] });
  s = S.writeLife(s, 10_000, LAID).state;
  assert.ok(![S.view(s), S.familyView(s)].some((v) => JSON.stringify(v).includes('Pilo')), 'nobody hears of it before that');
  const { state: next } = S.hatch(s, { client: 'desktop', now: LAID + S.EGG_RESTS_MS });
  const child = S.living(next);
  assert.deepStrictEqual([child.name, child.genome.name, S.view(next).buddy.name, child.heir], ['Pilo', 'Pilo', 'Pilo', null]);
  assert.deepStrictEqual(S.familyView(next).map((m) => [m.name, m.heir]), [[next.family[0].name, 'Pilo'], ['Pilo', null]]);
  assert.ok(child.memory.includes(`${next.family[0].name} gave me my name.`));
  assert.deepStrictEqual(reread(next), { state: next, repairs: [] });
  // Its name is not lost with its genes.
  assert.strictEqual(S.living(reread(next, (r) => { delete r.family[1].genome; delete r.family[1].name; }).state).name, 'Pilo');
  const none = S.hatch(S.writeLife(withDays(), 10_000, LAID).state, { client: 'desktop', now: LAID + S.EGG_RESTS_MS }).state;
  assert.deepStrictEqual([S.living(none).name, S.living(none).memory.some((l) => /my name/.test(l))], [rolled, false], 'and one that nobody has named has the name it grew with');
});

test('what it calls its person stays in the family', () => {
  const s = S.think(withDays(), dayOf(T0), thought({ calls: 'Night Owl' }), T0);
  const m = S.living(s);
  assert.deepStrictEqual([m.calls, m.memory.at(-1), S.view(s).buddy.calls], [{ name: 'Night Owl', since: dayOf(T0) }, 'I have found a name for my person: Night Owl. That is what I call them now.', 'Night Owl']);
  assert.strictEqual(S.view(hatched()).buddy.calls, null);
  assert.deepStrictEqual(reread(s), { state: s, repairs: [] });
  // Found again it stays for another month, and is no news.
  const again = S.living(S.think(s, dayOf(T0 + DAY), thought({ calls: 'Night Owl' }), T0));
  assert.deepStrictEqual([again.calls.since, again.memory], [dayOf(T0 + DAY), m.memory]);
  const { state: next } = S.hatch(S.writeLife(s, 10_000, LAID).state, { client: 'desktop', now: LAID + S.EGG_RESTS_MS });
  const child = S.living(next);
  assert.deepStrictEqual([child.calls, child.memory.at(-1)], [{ name: 'Night Owl', since: null }, `${m.name} called my person Night Owl. I call them that, too.`]);
  assert.deepStrictEqual(reread(next), { state: next, repairs: [] });
  for (const bad of ['Night Owl', { name: '' }, { name: 'Owl', since: 'x' }]) {
    const r = reread(s, (raw) => { raw.family[0].calls = bad; });
    assert.deepStrictEqual([S.living(r.state).calls, r.repairs], [null, ['generation 1: calls lost']], JSON.stringify(bad));
  }
});

/** A day on which nobody has played with it. */
const NONE = Object.freeze({ ball: 0, hide: 0, lift: 0, kite: 0, roast: 0, stones: 0, treasure: 0, hops: 0, golden: 0, burnt: 0 });

test('a game is a little life, at most once a minute, and every one of them is counted for that day', () => {
  let s = hatched();
  const { pages } = S.living(s).book;
  const game = (what, t) => { const r = S.play(s, 'game', t, 0, { game: what }); if (r.state) s = r.state; return r.error; };
  assert.deepStrictEqual([game('chess', T0), game(undefined, T0)], Array(2).fill('game is one of ball, hide, lift, kite, roast, stones, treasure'));
  for (const [what, t] of [['ball', T0], ['ball', T0 + 9_000], ['lift', T0 + 20_000]]) assert.strictEqual(game(what, t), undefined);
  assert.deepStrictEqual([s.touch.played, s.touch.lastPlayedAt], [{ ...NONE, ball: 2, lift: 1 }, T0 + 20_000]);
  const once = S.living(s).book.pages;
  assert.ok(once > pages);
  game('hide', T0 + 61_000);
  assert.ok(S.living(s).book.pages > once);
  assert.deepStrictEqual(reread(s), { state: s, repairs: [] });
  game('hide', T0 + DAY);
  assert.deepStrictEqual(s.touch.played, { ...NONE, hide: 1 }, 'the next day begins with none');
  assert.strictEqual(S.play(S.freshState({ seed: SEED, now: T0 }), 'game', T0, 0, { game: 'ball' }).error, 'not hatched');
});

test('a clock that was wrong makes it neither do things twice nor wait for years', () => {
  const s = withDays();
  const with_ = (o) => ({ ...s, mind: { ...s.mind, ...o } });
  const may = (st) => S.mayDecide(st, dayOf(T0), T0);
  // By a clock that is behind, all it has done is still to come: it did that just now, for all that is known.
  for (const days of [2, 6, 800]) {
    const ahead = with_({ madeAt: T0 + days * DAY, askedAt: T0 + days * DAY });
    assert.deepStrictEqual([may(ahead).make, may(ahead).ask], [false, false], `${days} days`);
    // Once it is certain that this clock is right, that is written down.
    const right = S.setRight(ahead, { seenAt: ahead.rest.seenAt, madeAt: T0, askedAt: T0 });
    const later = S.mayDecide(right, dayOf(T0 + 7 * DAY), T0 + 7 * DAY);
    assert.deepStrictEqual([right.mind.madeAt, right.mind.askedAt, later.make, later.ask], [T0, T0, true, true]);
  }
  // And what it brought home on a day that is years away does not keep it from bringing something else.
  const bench = { thing: 'bench', corner: 'tree', day: '2041-01-01', generation: 1, placed: true };
  assert.strictEqual(may({ ...s, home: [bench] }).home, true);
  // Nothing it planned is lost to a clock that is behind for a while.
  const plans = with_({ idea: { seq: 1, at: T0, text: 'May I?', size: 'snack', generation: 1, asked: 0 }, make: T0 });
  assert.strictEqual(S.letGo(plans, T0 - 800 * DAY), plans);
});

test('what it was about to make and could not begin it still wants to make, and is not known to have made', () => {
  const s = { ...withDays(), treat: { seq: 4, current: { seq: 4, size: 'meal', state: 'failed', at: T0 - DAY, generation: 1, error: 'x' } } };
  const wants = { ...s, mind: { ...s.mind, make: T0 - 1, madeAt: T0 - 9 * DAY } };
  assert.deepStrictEqual([S.wantsToMake(s, T0), S.wantsToMake(wants, T0), S.wantsToMake({ ...wants, mind: { ...wants.mind, madeAt: T0 - 2 * DAY } }, T0)], [false, true, false]);
  const { state, treat } = S.startTreat(wants, 'snack', T0, { own: true });
  assert.deepStrictEqual([state.mind.make, state.mind.madeAt, S.wantsToMake(state, T0)], [null, T0, false]);
  const back = S.unstart(state, treat, wants);
  assert.deepStrictEqual(back, { ...wants, treat: { ...wants.treat, seq: 5 } });
  assert.strictEqual(S.unstart(back, treat, wants), back);
  assert.deepStrictEqual(reread(back), { state: back, repairs: [] });
});

test('an idea is told once it has been asked, and it remembers the answer', () => {
  const s = S.think(withDays(), dayOf(T0), thought({ idea: { text: 'I would like to paint our house by night.', size: 'meal' } }), T0);
  assert.deepStrictEqual([s.mind.idea, S.view(s).idea], [{ seq: 1, at: T0, text: 'I would like to paint our house by night.', size: 'meal', generation: 1, asked: 0 }, null]);
  const asked = S.askedIdea(s, T0 + 5);
  assert.deepStrictEqual(S.view(asked).idea, { seq: 1, at: T0 + 5, text: 'I would like to paint our house by night.', size: 'meal' });
  assert.deepStrictEqual(reread(asked), { state: asked, repairs: [] });
  for (const [go, says] of [[true, 'They said go on.'], [false, 'They said not now.'], [null, 'They did not say.']]) {
    const over = S.endIdea(asked, go, T0 + 9);
    assert.deepStrictEqual([over.mind.idea, over.mind.askedAt, S.living(over).memory.at(-1)], [null, T0 + 9, `I asked my person: I would like to paint our house by night. ${says}`]);
    assert.strictEqual(S.endIdea(over, go), over);
  }
  assert.deepStrictEqual([2, 3].map((n) => S.mayDecide(S.endIdea(asked, false, T0), dayOf(T0), T0 + n * DAY).ask), [false, true]);
  // Nobody has to answer. One that never came to be asked is just forgotten.
  assert.deepStrictEqual([S.letGo(asked, T0 + 2 * DAY), S.letGo(asked, T0 + 4 * DAY).mind.idea, S.living(S.letGo(asked, T0 + 4 * DAY)).memory.at(-1).endsWith('They did not say.')], [asked, null, true]);
  assert.deepStrictEqual([S.letGo(s, T0 + 4 * DAY).mind, S.living(S.letGo(s, T0 + 4 * DAY)).memory], [{ ...s.mind, idea: null }, S.living(s).memory]);
  const wants = { ...s, mind: { ...s.mind, idea: null, make: T0 } };
  assert.deepStrictEqual([S.letGo(wants, T0 + 2 * DAY), S.letGo(wants, T0 + 3 * DAY).mind.make], [wants, null]);
});

test('its child does as it did, and is not asked what it asked', () => {
  let s = S.think(withDays(), dayOf(T0), thought({ spot: 'tree', pastime: 'napping', idea: { text: 'May I?', size: 'snack' }, home: { thing: 'bench', corner: 'tree' } }), T0);
  s = { ...s, mind: { ...s.mind, madeAt: T0 } };
  const child = S.hatch(S.writeLife(s, 10_000, LAID).state, { client: 'desktop', now: T0 + 5 }).state;
  const { name } = child.family[0];
  assert.deepStrictEqual(S.living(child).ways, { spot: 'tree', pastime: 'napping', since: { spot: null, pastime: null } });
  assert.ok(S.living(child).memory.includes(`${name} was always under the family's tree, taking a nap in the sun. I do the same.`), S.living(child).memory.join('\n'));
  assert.deepStrictEqual([child.mind, child.home], [{ seq: 1, idea: null, askedAt: 0, make: null, madeAt: T0, thought: dayOf(T0), ahead: 0, turns: [] }, s.home]);
  assert.deepStrictEqual(reread(child), { state: child, repairs: [] });
  const plain = S.living(S.hatch(S.writeLife(hatched(), 10_000, LAID).state, { client: 'desktop', now: T0 + 5 }).state);
  assert.ok(!plain.memory.some((x) => x.includes('was always')));
});

test('what it makes by itself is no treat somebody has given', () => {
  const s = { ...withDays(), mind: { seq: 0, idea: null, askedAt: 0, make: T0, madeAt: 0, thought: null, ahead: 0, turns: [] } };
  const { state, treat } = S.startTreat(s, 'snack', T0 + 5, { own: true });
  assert.deepStrictEqual([treat.own, state.mind.make, state.mind.madeAt], [true, null, T0 + 5]);
  assert.deepStrictEqual(S.view(state).treat, { seq: 1, size: 'snack', state: 'cooking', at: T0 + 5, own: true });
  const work = { id: 'w1', kind: 'tune', title: 'Rain', building: 'music-hall', size: 'snack', generation: 1, startedAt: treat.at, own: true };
  S.living(state).wish = { kind: 'tune', about: 'rain' };
  const done = S.finishTreat(state, treat.seq, { work, generation: 1 }, T0 + 9);
  assert.deepStrictEqual([S.living(done).stats.treats.snack, S.living(done).memory.at(-1), S.living(done).wish], [0, 'I made a tune called Rain, without being asked. It is in the music hall.', null], 'and that was what it wanted to make');
  assert.strictEqual(S.living(S.endTreat(reread(done).state, { works: [work] })).stats.treats.snack, 0);
  assert.deepStrictEqual(reread(done), { state: done, repairs: [] });
  // One its person has said go on to is theirs.
  const asked = S.startTreat(s, 'meal', T0 + 5, { idea: 'May I paint?' });
  assert.deepStrictEqual([asked.treat.idea, asked.treat.own, asked.state.mind.make], ['May I paint?', undefined, T0]);
  assert.deepStrictEqual(S.view(asked.state).treat, { seq: 1, size: 'meal', state: 'cooking', at: T0 + 5 });
  assert.strictEqual(S.living(S.finishTreat(asked.state, 1, { work: { ...work, own: undefined, size: 'meal' }, generation: 1 }, T0 + 9)).stats.treats.meal, 1);
});

test('one damaged thing of its mind takes nothing else with it', () => {
  let s = S.think(withDays(), dayOf(T0), thought({ diary: 'x', mind: ['moon'], wish: { kind: 'tune', about: 'rain' }, spot: 'tree', home: { thing: 'bench', corner: 'tree' }, idea: { text: 'May I?', size: 'snack' } }), T0);
  s = S.think(S.placed(s, 'bench'), dayOf(T0 + DAY), thought({ home: { thing: 'gnome', corner: 'path' } }), T0);
  for (const [hurt, lost, as] of [
    [(r) => { r.family[0].mind = ['moon', 'constructor']; }, 'mind', (st) => [S.living(st).mind, S.living(st).wish.about]],
    [(r) => { r.family[0].wish.kind = 'film'; }, 'wish', (st) => [S.living(st).wish, S.living(st).mind]],
    [(r) => { r.family[0].ways.spot = 'moon'; }, 'ways', (st) => [S.living(st).ways.spot, S.living(st).mind]],
    [(r) => { r.mind.idea.size = 'all'; }, 'mind.idea', (st) => [st.mind.idea, st.mind.seq]],
    [(r) => { r.home[0].corner = '__proto__'; }, 'home', (st) => [st.home.find((h) => h.thing === 'bench') || null, st.home.find((h) => h.thing === 'gnome').corner]],
  ]) {
    const alone = reread(s, hurt);
    assert.ok(alone.repairs.join().includes(lost), `${lost}: ${alone.repairs}`);
    assert.ok([null, 0].includes(as(alone.state)[0]) || as(alone.state)[0].length === 0, `${lost}: ${JSON.stringify(as(alone.state))}`);
    assert.deepStrictEqual(as(alone.state)[1], as(s)[1], lost);
    assert.deepStrictEqual(reread(s, hurt, s).state, s, `${lost}, with the copy`);
  }
  // Two things in one corner, or one thing twice, would be drawn over each other.
  const twice = reread(s, (r) => { r.home.push({ ...r.home[0], thing: 'gnome' }, { ...r.home[0], thing: 'shell' }, r.home[1]); });
  assert.deepStrictEqual(twice.state.home, s.home);
  assert.strictEqual(reread(s, (r) => { r.mind.idea.generation = 7; }).state.mind.idea, null);
});

test('a time no calendar has, or words as long as a book, are nothing it has written, and stop it nowhere', () => {
  const s = S.think(withDays(), dayOf(T0), thought({ diary: 'x', mind: ['moon'], wish: { kind: 'tune', about: 'rain' }, idea: { text: 'May I?', size: 'snack' }, calls: 'Night Owl' }), T0);
  const far = 9e15;
  const book = 'W'.repeat(9_000);
  const hurt = {
    dressedAt: (r) => { r.dressedAt = far; }, cakeAt: (r) => { r.feasts.cakeAt = far; }, party: (r) => { r.party = { from: 'fledgling', to: 'grown', at: far, seen: far }; },
    seenAt: (r) => { r.rest.seenAt = far; }, joyAt: (r) => { r.rest.joyAt = far; }, bornAt: (r) => { r.family[0].bornAt = far; }, hatched: (r) => { r.hatch.at = -far; },
    created: (r) => { r.createdAt = far; }, idea: (r) => { r.mind.idea.at = far; }, madeAt: (r) => { r.mind.madeAt = far; }, line: (r) => { r.talk.lines = [{ seq: 1, at: far, text: 'Hi.', why: 'x', prompted: false }]; }, lastAt: (r) => { r.talk.lastAt = far; },
    calls: (r) => { r.family[0].calls.name = book; }, heir: (r) => { r.family[0].heir = book; }, name: (r) => { r.family[0].name = book; }, letter: (r) => { r.family[0].wrote = book; }, saying: (r) => { r.family[0].saying = book; },
    wish: (r) => { r.family[0].wish.about = book; }, asks: (r) => { r.mind.idea.text = book; }, learned: (r) => { r.family[0].learned = [book]; }, memory: (r) => { r.family[0].memory.push(book); },
  };
  for (const [what, change] of Object.entries(hurt)) {
    const { state } = reread(s, change);
    assert.ok(!JSON.stringify(state).includes(book) && !/[89]0{15}/.test(JSON.stringify(state)), what);
    for (const now of [T0, T0 + 40 * DAY]) {
      const look = S.view(state, { now });
      assert.strictEqual(typeof look.buddy.name, 'string', what);
      S.dayKey(state.dressedAt, 840); S.dayKey(state.feasts.cakeAt, -720); S.dayKey(state.rest.seenAt, 840); S.dayKey(state.hatch.at, -720);
    }
    assert.deepStrictEqual(reread(s, change, s).state, s, `${what}, with the copy`);
  }
});

test('how often it has tried to find words for a moment of its life is kept until it has them', () => {
  let s = hatched();
  assert.strictEqual(S.triesOf(s, 'hatched', '1'), 0);
  s = S.tried(S.tried(s, 'hatched', '1', 1), 'hatched', '1', 2);
  assert.deepStrictEqual([S.triesOf(s, 'hatched', '1'), S.triesOf(s, 'hatched', '2'), S.triesOf(s, 'stage', '1'), s.talk.moments.hatched], [2, 0, 0, undefined]);
  assert.deepStrictEqual(reread(s), { state: s, repairs: [] });
  assert.deepStrictEqual(S.tried(s, 'hatched', '1', 0).talk.moments, {});
  assert.deepStrictEqual(S.markMoment(s, 'hatched', '1').talk.moments, { hatched: '1' });
  // A stage has a key with more than one word in it.
  assert.strictEqual(S.triesOf(S.tried(s, 'stage', '1:grown up', 2), 'stage', '1:grown up'), 2);
});

test('what a state does not have yet is new, and nothing of it is lost', () => {
  const s = hatched();
  const early = (r) => {
    for (const k of ['days', 'home', 'mind', 'news', 'handover']) delete r[k];
    for (const k of ['ways', 'wish', 'mind', 'heard']) delete r.family[0][k];
    delete r.settings.hemisphere;
    delete r.talk.moments;
  };
  const older = structuredClone(s);
  early(older);
  for (const spare of [null, S.normalize(older, { now: T0 })]) assert.deepStrictEqual(reread(s, early, spare), { state: s, repairs: [] });
  // What its copy has was there, and was lost.
  const full = S.think(withDays(), dayOf(T0), thought({ mind: ['moon'], home: { thing: 'bench', corner: 'tree' } }), T0);
  const back = reread(full, early, full);
  assert.deepStrictEqual([back.state.days, back.state.home, back.state.family[0].mind], [full.days, full.home, ['moon']]);
  assert.match(back.repairs.join('; '), /days, home/);
  // And something that is there and is none of it has been damaged.
  for (const no of [null, 'x', 7, []]) assert.deepStrictEqual(reread(s, (r) => { r.mind = no; }).repairs, ['mind.seq, mind.idea, mind.askedAt, mind.make, mind.madeAt, mind.thought, mind.ahead lost'], String(no));
});

test('its own calls age it by what it wrote, not by what it thought', () => {
  const s = hatched();
  const usage = { inputTokens: 700, outputTokens: 50, thinkingTokens: 5000 };
  const r = S.lived(s, usage, T0);
  const expected = L.write(L.newBook(), L.turnPages(usage)).book.pages;
  assert.strictEqual(S.living(r.state).book.pages, expected);
  assert.deepStrictEqual([S.living(r.state).stats.tokensIn, S.living(r.state).stats.tokensOut], [700, 50]);
  assert.strictEqual(S.lived(s, null, T0).state, s);
});

test('what a call made for one generation counts for that one, though its egg hatched meanwhile', () => {
  let s = S.writeLife(hatched(), 10_000, LAID).state;
  s = S.startTreat(s, 'feast', T0 + 1).state;
  s = S.hatch(s, { client: 'desktop', now: T0 + 2 }).state;
  const usage = { inputTokens: 9000, outputTokens: 4000, thinkingTokens: 0 };
  s = S.lived(s, usage, T0 + 3, 1).state;
  s = S.finishTreat(s, 1, { work: { id: 'w1', kind: 'tune', title: 'Drip', building: 'music-hall' }, generation: 1 }, T0 + 3);
  const [parent, child] = s.family;
  assert.deepStrictEqual([parent.stats.tokensOut, parent.stats.treats.feast, parent.memory.at(-1)], [4000, 1, 'I made a tune called Drip. It is in the music hall.']);
  assert.deepStrictEqual([child.stats.tokensOut, child.stats.treats.feast, child.book.pages], [0, 0, 0]);
  assert.doesNotMatch(child.memory.join(' '), /Drip/);
  assert.strictEqual(s.treat.current.state, 'done');
  // Nor is it shown under the child's name: it is in the garden, under its parent's.
  assert.strictEqual(S.view(s, { now: T0 + 4 }).treat, null);
  assert.strictEqual(S.view(S.startTreat(s, 'snack', T0 + 5).state, { now: T0 + 6 }).treat.state, 'cooking');
});

test('a clock put back: play counts again, and an old hush does not last for days', () => {
  const ahead = T0 + 48 * 3600_000;
  let s = S.play(hatched(), 'pet', ahead).state;
  s = S.setHush(s, { minutes: 60 }, ahead).state;
  const before = S.living(s).book.pages;
  s = S.play(s, 'pet', T0).state;
  assert.ok(S.living(s).book.pages > before);
  assert.strictEqual(S.hushed(s, T0), false);
  const day = S.setHush(s, { minutes: 24 * 60 }, T0).state;
  assert.strictEqual(S.hushed(day, T0 - 2000), true, 'a clock put right by two seconds ends no hush');
});

test('a new generation starts its own days: its parent\'s pets were its parent\'s, and it keeps the zone of a client that says one', () => {
  let s = hatched();
  for (const kind of ['pet', 'pet', 'poke']) s = S.play(s, kind, T0 + 1000).state;
  s = S.writeLife(s, 10_000, LAID).state;
  s = S.hatch(s, { client: 'desktop', tz: 'Asia/Tokyo', now: T0 + 3000 }).state;
  assert.deepStrictEqual([s.touch.petsToday, s.touch.pokesToday, s.touch.lastPetAt, s.touch.lastPokeAt], [0, 0, 0, 0]);
  assert.deepStrictEqual([s.touch.pets, s.touch.pokes], [2, 1], 'the family\'s own count goes on');
  assert.strictEqual(s.settings.tz, 'Asia/Tokyo');
});

test('pets and pokes are counted by its person\'s own day', () => {
  let s = hatched();
  const evening = Date.UTC(2026, 11, 23, 7, 30); // 23:30 in Los Angeles
  for (const t of [evening, evening + 60_000]) s = S.play(s, 'pet', t, -480).state;
  s = S.play(s, 'poke', evening + 120_000, -480).state;
  assert.deepStrictEqual([s.touch.day, s.touch.petsToday, s.touch.pokesToday], ['2026-12-22', 2, 1]);
  s = S.play(s, 'pet', evening + 40 * 60_000, -480).state;
  assert.deepStrictEqual([s.touch.day, s.touch.petsToday, s.touch.pokesToday, s.touch.pets], ['2026-12-23', 1, 0, 3]);
});

test('play counts every pet, but adds life at most once a minute per kind', () => {
  let s = hatched();
  s = S.play(s, 'pet', T0).state;
  const once = S.living(s).book.pages;
  s = S.play(s, 'pet', T0 + 5_000).state;
  assert.strictEqual(S.living(s).book.pages, once);
  assert.strictEqual(s.touch.pets, 2);
  s = S.play(s, 'pet', T0 + S.PLAY_EVERY_MS).state;
  assert.ok(S.living(s).book.pages > once);
  assert.match(S.play(s, 'tickle', T0).error, /unknown play/);
  assert.match(S.play(S.freshState({ seed: SEED }), 'pet', T0).error, /not hatched/);
});

test('lines: numbered, kept short, counted per day; a poke answer is prompted', () => {
  let s = hatched();
  s = S.addLine(s, { text: 'One.', now: T0 });
  s = S.addLine(s, { text: 'Two.', prompted: true, now: T0 + 60_000 });
  assert.deepStrictEqual(s.talk.lines.map((l) => [l.seq, l.text]), [[1, 'One.'], [2, 'Two.']]);
  assert.strictEqual(s.talk.today, 1);
  assert.strictEqual(s.talk.lastUnpromptedAt, T0, 'a poke answer is not a line it started');
  s = S.addLine(s, { text: 'Next day.', now: T0 + 24 * 3600_000 });
  assert.strictEqual(s.talk.today, 1);
  for (let i = 0; i < 40; i++) s = S.addLine(s, { text: `n${i}`, now: T0 + i });
  assert.strictEqual(s.talk.lines.length, S.LINES_KEEP);
  assert.deepStrictEqual([S.living(s).memory, S.living(s).stats.lines], [S.living(hatched()).memory, 43], 'its memory is of what it has lived');
  assert.strictEqual(S.addLine(s, { text: '   ', now: T0 }), s, 'nothing to say is not a line');
});

test('hush: for a while, until a time, or off; never longer than a day', () => {
  const s = hatched();
  const h = S.setHush(s, { minutes: 60 }, T0).state;
  assert.strictEqual(S.hushed(h, T0 + 59 * 60_000), true);
  assert.strictEqual(S.hushed(h, T0 + 61 * 60_000), false);
  assert.strictEqual(S.setHush(h, { off: true }, T0).state.hush, null);
  assert.match(S.setHush(s, { minutes: 3000 }, T0).error, /a day/);
  assert.match(S.setHush(s, {}, T0).error, /minutes, until, or off/);
  assert.strictEqual(S.setHush(s, { until: T0 + 3600_000 }, T0).state.hush.until, T0 + 3600_000);
  assert.ok(Number.isInteger(S.setHush(s, { minutes: 61.123456789 }, T0).state.hush.until), 'a client reads it as a whole number');
});

test('the older it gets, the more there is in its wardrobe', () => {
  let s = hatched();
  const has = [];
  const seen = () => has.push([S.living(s).generation, S.living(s).book.stage, S.wardrobe(s).join(' ')]);
  seen();
  for (const { end, speed } of L.STAGES.slice(0, -1)) { s = S.writeLife(s, (end - S.living(s).book.pages) / speed + 0.01, T0).state; seen(); }
  // Whoever comes after has all that its family has had.
  for (let now = T0; S.living(s).generation < 3;) { s = S.writeLife(s, 1e9, now).state; now += S.EGG_RESTS_MS; s = S.hatch(s, { client: 'desktop', now }).state; seen(); }
  const [fledgling, grown, elder] = ['bow scarf', 'bow scarf hat cap', 'bow scarf hat cap spectacles cloak'];
  assert.deepStrictEqual(has, [[1, 'hatchling', ''], [1, 'fledgling', fledgling], [1, 'grown', grown], [1, 'elder', elder], [2, 'hatchling', `${elder} heirloom`], [3, 'hatchling', `${elder} heirloom circlet`]]);
});

test('it wears one of its clothes at a time, or none, and nothing it does not have yet', () => {
  let s = hatched();
  assert.deepStrictEqual(S.dress(s, 'scarf'), { error: 'not unlocked' });
  s = S.writeLife(s, 60, T0).state;
  for (const id of ['bow', 'scarf', null]) { s = S.dress(s, id, T0).state; assert.strictEqual(S.view(s, { now: T0 }).buddy.dressed, id); }
  for (const id of ['hat', 'cap', 'cloak', 'circlet', 'helmet', 'santa', 'constructor']) assert.deepStrictEqual(S.dress(s, id), { error: 'not unlocked' }, id);
});

test('a file that says what it wears is sound with each of its clothes, whatever huginn wrote it', () => {
  const s = S.writeLife(hatched(), 60, T0).state;
  const read = (dressed) => { const repairs = []; const at = S.normalize(JSON.parse(JSON.stringify({ ...s, dressed })), { now: T0, repairs }); return [at.dressed, repairs]; };
  for (const id of [null, 'bow', 'hat', 'spectacles', 'heirloom', 'scarf', 'cap', 'cloak', 'circlet']) assert.deepStrictEqual(read(id), [id, []], id);
  for (const id of ['helmet', 'monocle', 'constructor', 7]) assert.deepStrictEqual(read(id), [null, ['dressed lost']], id);
});

test('a zone is kept as it is called, however somebody writes it', () => {
  const zone = (tz) => S.patchSettings(hatched(), { tz }).state;
  assert.strictEqual(zone('australia/sydney').settings.tz, 'Australia/Sydney');
  assert.strictEqual(S.hemisphereOf(zone('australia/sydney')), S.hemisphereOf(zone('Australia/Sydney')));
  assert.notStrictEqual(S.hemisphereOf(zone('australia/sydney')), S.hemisphereOf(zone('Europe/London')));
  assert.strictEqual(S.hatch(S.freshState({ seed: SEED, now: T0 }), { client: 'desktop', now: T0, tz: 'australia/sydney' }).state.settings.tz, 'Australia/Sydney');
});

test('settings are checked, and the zone gives the local offset', () => {
  const s = hatched();
  assert.match(S.patchSettings(s, { route: 'cloud' }).error, /plan or api/);
  assert.match(S.patchSettings(s, { tz: 'Mars/Olympus' }).error, /time zone/);
  const tokyo = S.patchSettings(s, { tz: 'Asia/Tokyo' }).state;
  assert.strictEqual(S.offsetMinutes(tokyo, T0), 540);
  const la = S.patchSettings(s, { tz: 'America/Los_Angeles' }).state;
  assert.strictEqual(S.offsetMinutes(la, T0), -480, 'Pacific time in December');
  assert.strictEqual(S.offsetMinutes(s, T0), 0);
  assert.strictEqual(S.offsetMinutes(s, T0, 'America/Los_Angeles'), -480, 'with none set, the server\'s own');
  assert.strictEqual(S.offsetMinutes(tokyo, T0, 'America/Los_Angeles'), -480, 'and before that of a client');
  assert.strictEqual(S.offsetMinutes(tokyo, T0, 'UTC'), 540, 'but for one that is nowhere');
  const met = S.hatch(S.freshState({ seed: SEED }), { client: 'android', tz: 'Asia/Tokyo', now: T0 }).state;
  assert.strictEqual(met.settings.tz, 'Asia/Tokyo', 'the zone of the client it hatched on');
  assert.strictEqual(S.hatch(S.freshState({ seed: SEED }), { client: 'android', tz: 'nowhere', now: T0 }).state.settings.tz, null);
});

const [MINUTE, HOUR] = [60_000, 3600_000];
/** One that hatched ten days ago, and its person was last there so many ms before [now]. */
const left = (now, gone, rest = {}) => ({ ...S.hatch(S.freshState({ seed: SEED, now: T0 - 240 * HOUR }), { client: 'desktop', now: T0 - 240 * HOUR }).state, rest: { seenAt: now - gone, abedAt: 0, upAt: 0, joyAt: 0, ahead: 0, ...rest } });
/** The hour [h] of the day of T0, or of one after it. */
const o = (h) => Date.UTC(2026, 11, 22) + h * HOUR;
const WORK = { id: 'w1', kind: 'postcard', title: 'The bay', building: 'travel-museum' };

test('it goes to bed an hour after its person has gone, in the evening at the earliest, and sleeps until the morning', () => {
  const abed = (h, gone, rest) => S.inBed(left(o(h), gone, rest), o(h), 0);
  const cases = [
    [20.9, 5 * HOUR, false], [21, 59 * MINUTE, false], [21, HOUR, true], [23.5, 0, false], [26, 10 * MINUTE, false], [26, HOUR, true],
    [30, 3 * HOUR, true], [32.9, 3 * HOUR, true], [33, 3 * HOUR, false], [12, 70 * HOUR, false], [12, 72 * HOUR, true],
  ];
  for (const [h, gone, is] of cases) assert.strictEqual(abed(h, gone), is, `at ${h % 24}, gone for ${gone / MINUTE} minutes`);
  // Once it lies there it stays, also while somebody looks in. In the morning it has got up for good, and in the evening that is over.
  assert.deepStrictEqual([abed(26, 0, { abedAt: o(23) }), abed(33, 0, { abedAt: o(23) }), abed(36, 0, { abedAt: o(23) })], [true, false, false]);
  assert.deepStrictEqual([[31.5, 29.5], [28.9, 23], [46, 29.5]].map(([h, up]) => abed(h, 2 * HOUR, { upAt: o(up) })), [false, true, true]);
  // Its night is that of its person.
  assert.deepStrictEqual([-480, 0, 540].map((offset) => S.inBed(left(o(12), 2 * HOUR), o(12), offset)), [true, false, true]);
  // And whoever has hatched it was there.
  const fresh = S.hatch(S.freshState({ seed: SEED, now: o(26) }), { client: 'desktop', now: o(26) }).state;
  assert.deepStrictEqual([S.inBed(fresh, o(26), 0), S.inBed(fresh, o(26.9), 0), S.inBed(fresh, o(27), 0)], [false, false, true]);
});

test('for whoever looks in at night it sleeps on; for whoever stays it gets up, and in the morning at once', () => {
  const come = (h, how, rest = { abedAt: o(23) }) => S.comesBy(left(o(h), 3 * HOUR, rest), o(h), 0, how).rest;
  assert.deepStrictEqual(come(26), { seenAt: o(26), abedAt: o(23), upAt: 0, joyAt: 0, ahead: 0 });
  assert.deepStrictEqual(come(26, { stay: true }), { seenAt: o(26), abedAt: 0, upAt: o(26), joyAt: 0, ahead: 0 });
  assert.deepStrictEqual([come(28.9).upAt, come(29).upAt, come(32.9).upAt], [0, o(29), o(32.9)]);
  // One nobody has seen go to bed is asleep all the same, and it is written down that it is.
  assert.strictEqual(come(26, {}, {}).abedAt, o(26));
  // By day there is nothing to get up from, and while they stay that is written down now and then.
  const day = S.comesBy(left(o(12), 30 * MINUTE), o(12), 0);
  assert.deepStrictEqual(day.rest, { seenAt: o(12), abedAt: 0, upAt: 0, joyAt: 0, ahead: 0 });
  assert.deepStrictEqual([4, 5].map((m) => S.comesBy(day, o(12) + m * MINUTE, 0) === day), [true, false]);
  // By itself it goes to bed, and gets up again.
  const evening = left(o(21), HOUR);
  const night = S.nightGoesOn(evening, o(21), 0);
  assert.deepStrictEqual([night.rest.abedAt, S.nightGoesOn(night, o(32), 0) === night], [o(21), true]);
  const up = S.nightGoesOn(night, o(33), 0);
  assert.deepStrictEqual([up.rest, S.nightGoesOn(up, o(34), 0) === up], [{ ...night.rest, abedAt: 0, upAt: o(33) }, true]);
});

test('when its person was last there and what it made are written anew when a clock has told something else', () => {
  const s = left(o(12), HOUR);
  const is = { seenAt: s.rest.seenAt, madeAt: 0, askedAt: 0 };
  assert.strictEqual(S.setRight(s, is), s);
  assert.strictEqual(S.setRight(s, { ...is, seenAt: is.seenAt + 9 * MINUTE }), s, 'while they are there that is only written down now and then');
  const other = S.setRight(s, { seenAt: o(1), madeAt: o(2), askedAt: o(3) });
  assert.deepStrictEqual([other.rest, other.mind], [{ ...s.rest, seenAt: o(1), ahead: o(11) }, { ...s.mind, madeAt: o(2), askedAt: o(3) }]);
});

test('what was taken for a time to come is right again once the clock has got there', () => {
  // A clock nine days behind: when they were there, and when it made something, lies far ahead of it.
  const real = T0 + 9 * DAY;
  const s = { ...left(real, 0), mind: { ...withDays().mind, madeAt: real - 2 * DAY } };
  const behind = S.setRight(s, { seenAt: T0 + 5, madeAt: T0 + 6, askedAt: 0 });
  assert.deepStrictEqual([behind.rest.seenAt, behind.mind.madeAt], [T0 + 5, T0 + 6]);
  const at = (now, state = behind, spare = null) => { const { rest, mind } = S.normalize(JSON.parse(JSON.stringify(state)), { now, spare }); return [rest.seenAt, mind.madeAt, rest.ahead, mind.ahead]; };
  assert.deepStrictEqual(at(T0 + HOUR), [T0 + 5, T0 + 6, real, real - 2 * DAY], 'still behind');
  assert.deepStrictEqual(at(real + HOUR), [real, real - 2 * DAY, 0, 0]);
  // They came by meanwhile, and once more after that: the last time counts.
  const seen = S.comesBy(behind, T0 + HOUR, 0, { stay: true, gone: 0, card: null, up: false });
  assert.deepStrictEqual(at(real + HOUR, seen).slice(0, 1), [real]);
  assert.deepStrictEqual(at(real + HOUR, { ...behind, rest: { ...behind.rest, seenAt: real + 9 } }).slice(0, 1), [real + 9]);
  assert.deepStrictEqual(at(real + HOUR, s, behind).slice(1, 2), [real - 2 * DAY], 'the copy knows, too');
});

test('neither a name as long as a book nor news that are none keep it from living on', () => {
  const s = hatched();
  const long = reread(s, (r) => { r.family[0].genome.name = 'a'.repeat(9_000); });
  assert.deepStrictEqual([S.living(long.state).genome.name, long.repairs], [s.family[0].genome.name, ['generation 1: its name was grown again']]);
  for (const no of [null, 7, {}, 'x']) {
    const { state, repairs } = reread(s, (r) => { r.news = no; });
    assert.deepStrictEqual([state.news, repairs], [[], ['some of its news is left out']], JSON.stringify(no));
  }
  assert.deepStrictEqual(reread(s, (r) => { delete r.news; }).repairs, [], 'a file of before there were any');
  assert.strictEqual(reread(s, (r) => { r.hatch.day = 'soon'; }, s).state.hatch.day, s.hatch.day, 'the day they met is in the copy, too');
});

test('one whose file does not say when its person was there has not been left alone', () => {
  const s = left(T0, HOUR, { upAt: T0 - 90 * MINUTE });
  for (const hurt of [(r) => { delete r.rest; delete r.trip; }, (r) => { r.rest = 7; }, (r) => { r.rest.seenAt = 'x'; }, (r) => { r.rest.seenAt = 0; }]) {
    const { state } = reread(s, hurt);
    assert.deepStrictEqual([state.rest.seenAt, S.goneFor(state, T0 + 99_000)], [T0 + 99_000, 0], String(hurt));
  }
  assert.strictEqual(reread(s, (r) => { delete r.rest; }, s).state.rest.seenAt, s.rest.seenAt, 'the copy knows');
  assert.strictEqual(reread(S.freshState({ seed: SEED, now: T0 })).state.rest.seenAt, 0, 'and before its hatch there is nobody to come');
});

test('for whoever gets it up again in the evening the night goes on', () => {
  const up = (at, now) => S.upAgain(left(o(now), 0, { upAt: at && o(at) }), o(now), 0);
  assert.deepStrictEqual([[21.5, 21.5], [21.5, 23.9], [9, 21.5], [20.9, 21.5], [21.5, 24.5], [0, 21.5]].map(([at, now]) => up(at, now)), [true, true, false, false, false, false]);
});

test('whoever was away for days finds it full of joy, at whatever hour, and it remembers that', () => {
  const back = (days, h) => S.comesBy(left(o(h), days * 24 * HOUR, { abedAt: o(h - 5) }), o(h), 0);
  for (const h of [26, 36]) {
    const s = back(4.5, h);
    assert.deepStrictEqual(s.rest, { seenAt: o(h), abedAt: 0, upAt: o(h), joyAt: o(h), ahead: 0 }, `at ${h % 24}`);
    assert.strictEqual(S.living(s).memory.at(-1), 'My person was away for 4 days, and I slept. When they were back I jumped for joy.');
    assert.deepStrictEqual([s.trip, s.news], [null, []]);
  }
  const s = back(2.9, 26);
  assert.deepStrictEqual([s.rest.joyAt, S.living(s).memory.at(-1).startsWith('My person was away')], [0, false], 'two days are not that long');
});

test('what it makes on a journey nobody hears of before its person is back', () => {
  const gone = 5 * 24 * HOUR;
  const out = (s, now) => S.finishTreat(S.startTreat(s, 'snack', now, { own: true, trip: true }).state, 1, { work: WORK, generation: 1 }, now);
  const away = out(left(o(12), gone), o(12));
  assert.deepStrictEqual([away.trip, away.news, S.treatView(away), S.living(away).memory.at(-1).includes('The bay')], [{ at: o(12), work: 'w1' }, [], null, false]);
  assert.deepStrictEqual([S.mayTravel(away, o(12)), S.mayDecide(away, '2026-12-22', o(12)).make], [false, false], 'and it was its snack of that week');
  const home = S.comesBy(away, o(100), 0, { gone: gone + 88 * HOUR, card: WORK });
  assert.deepStrictEqual([home.trip, home.news, home.rest.joyAt, S.treatView(home).work.title], [null, [{ id: 'w1', carried: false, trip: true }], o(100), 'The bay']);
  assert.strictEqual(S.living(home).memory.at(-1), 'My person was away for so long that I went on a journey. I came home when they were back, with a postcard called The bay.');
  assert.deepStrictEqual(S.noteNews(home, WORK, 'carried').news, [{ id: 'w1', carried: true, trip: true }]);
  const read = (s) => S.normalize(JSON.parse(JSON.stringify(s)), { now: o(100) });
  assert.deepStrictEqual([read(away), read(home)], [away, home], 'a restart changes none of that');
  // Its postcard is gone: it comes home without one.
  assert.deepStrictEqual([S.comesBy(away, o(100), 0, { gone: gone + 88 * HOUR }).news, S.comesBy(away, o(100), 0, { gone: gone + 88 * HOUR }).trip], [[], null]);
  // They were back before it was done: then it is a work like any other.
  const early = S.finishTreat(S.comesBy(S.startTreat(left(o(12), gone), 'snack', o(12), { own: true, trip: true }).state, o(12) + 1000, 0), 1, { work: WORK, generation: 1 }, o(12) + 5000);
  assert.deepStrictEqual([early.trip, early.news], [null, [{ id: 'w1', carried: false }]]);
  assert.strictEqual(S.living(early).memory.at(-1), 'I made a postcard called The bay, without being asked. It is in the travel museum.');
  // How long they have been away is known by more than the clock.
  const known = (wasGone) => S.finishTreat(S.startTreat(left(o(12), 0), 'snack', o(12), { own: true, trip: true }).state, 1, { work: WORK, generation: 1, gone: wasGone }, o(12));
  assert.deepStrictEqual([known(gone).trip, known(MINUTE).trip], [{ at: o(12), work: 'w1' }, null]);
  // Nothing came of it: that is not said to anybody.
  const none = S.finishTreat(S.startTreat(left(o(12), gone), 'snack', o(12), { own: true, trip: true }).state, 1, { error: 'no' }, o(12));
  assert.deepStrictEqual([none.trip, none.news, S.treatView(none)], [null, [], null]);
  // With that its life was full: it has an egg, and stays with it.
  const laid = S.writeLife(S.startTreat(left(o(12), gone), 'snack', o(12), { own: true, trip: true }).state, 10_000, o(12)).state;
  const stayed = S.finishTreat(laid, 1, { work: WORK, generation: 1 }, o(12));
  assert.deepStrictEqual([!!stayed.egg, stayed.trip, stayed.news], [true, null, [{ id: 'w1', carried: false }]]);
  // One that has just hatched stays at home, and so does one that has an egg.
  const grown = S.writeLife(left(o(12), gone), 60, o(12)).state;
  assert.deepStrictEqual([S.mayTravel(left(o(12), gone), o(12)), S.living(grown).book.stage, S.mayTravel(grown, o(12)), S.mayTravel(S.writeLife(grown, 10_000, o(12)).state, o(12))], [false, 'fledgling', true, false]);
});

test('what it was making when the power went is not lost with the last save', () => {
  const before = left(o(12), 5 * 24 * HOUR);
  const began = S.startTreat(before, 'snack', o(12), { own: true, trip: true }).state;
  // The state is from before that, and its copy from when it set out.
  const { state, repairs } = reread(before, undefined, began);
  assert.deepStrictEqual([state.treat, state.mind.madeAt, repairs], [began.treat, o(12), []]);
  const work = { ...WORK, startedAt: o(12), generation: 1, size: 'snack', own: true };
  const ended = S.endTreat(state, { works: [work], now: o(12) + MINUTE });
  assert.deepStrictEqual([ended.trip, ended.news], [{ at: o(12) + MINUTE, work: 'w1' }, []], 'it is on its journey with that');
  assert.deepStrictEqual([S.endTreat(state, { now: o(12) }).treat.current.state, S.endTreat(state, { now: o(12) }).trip], ['failed', null]);
  // What it was given is in no copy for that, and what the state itself knows more of stays as it is.
  const given = S.startTreat(before, 'meal', o(12)).state;
  assert.strictEqual(reread(before, undefined, given).state.treat.current, null);
  const next = S.startTreat(S.finishTreat(began, 1, { error: 'no' }, o(12)), 'meal', o(13)).state;
  assert.deepStrictEqual(reread(next, undefined, began).state.treat, next.treat);
});

test('that it has grown is a party until its person has seen it, and for the rest of that day', () => {
  const s = hatched();
  assert.deepStrictEqual([s.party, S.partyNow(s, T0)], [null, null]);
  const small = S.writeLife(s, 60, T0).state;
  assert.deepStrictEqual(small.party, { from: 'hatchling', to: 'fledgling', at: T0, seen: 0 });
  assert.deepStrictEqual(S.writeLife(small, 10, T0 + 1000).state.party, small.party, 'a page more is no party');
  // Nobody came to that one: they see all of it at the next.
  const big = S.writeLife(small, 400, o(60)).state;
  assert.deepStrictEqual([big.party, S.partyNow(big, o(900))], [{ from: 'hatchling', to: 'grown', at: o(60), seen: 0 }, big.party]);
  assert.strictEqual(S.partied(big, 'fledgling', o(130)), big, 'that was another one');
  const seen = S.partied(big, 'grown', o(130));
  assert.deepStrictEqual([seen.party.seen, S.living(seen).memory.at(-1)], [o(130), 'I have grown, and there was a party for that in the garden. My person was there.']);
  assert.deepStrictEqual([S.partied(seen, 'grown', o(131)) === seen, S.partied(s, 'grown', T0) === s], [true, true]);
  // 130 is ten in the morning. The day they saw it on is over at midnight where they are.
  assert.deepStrictEqual([[143.9, 0], [144, 0], [144, -480]].map(([h, offset]) => !!S.partyNow(seen, o(h), offset)), [true, false, true]);
  const old = S.writeLife(seen, 10_000, o(200)).state;
  assert.deepStrictEqual([old.party.from, old.party.to, S.living(old).book.stage], ['grown', 'elder', 'elder']);
  for (const x of [big, seen, old]) assert.deepStrictEqual(S.normalize(JSON.parse(JSON.stringify(x)), { now: o(200) }), x);
  for (const party of [{ from: 'x', to: 'elder', at: 1, seen: 0 }, { from: 'grown' }, 'yes', { ...big.party, seen: -1 }]) assert.strictEqual(S.normalize({ ...JSON.parse(JSON.stringify(big)), party }, { now: o(200) }).party, null, JSON.stringify(party));
  // Its child has not grown yet.
  assert.strictEqual(S.hatch(old, { client: 'desktop', now: o(400) }).state.party, null);
});

test('one treat at a time; a treat cooking at a restart comes back failed', () => {
  let s = hatched();
  const a = S.startTreat(s, 'feast', T0);
  assert.deepStrictEqual(a.treat, { seq: 1, size: 'feast', state: 'cooking', at: T0, generation: 1 });
  assert.match(S.startTreat(a.state, 'snack', T0).error, /already being made/);
  assert.match(S.startTreat(s, 'banquet', T0).error, /snack, meal or feast/);
  const restarted = (o) => S.endTreat(S.normalize(JSON.parse(JSON.stringify(a.state)), { now: T0 + 5 }), { now: T0 + 5, ...o });
  const back = restarted();
  assert.deepStrictEqual([back.treat.current.state, back.treat.current.error], ['failed', 'the server restarted']);
  const saved = { id: 'w4', kind: 'text', title: 'Late', building: 'library', generation: 1, startedAt: T0 };
  const found = restarted({ works: [{ ...saved, id: 'w3', startedAt: T0 - 1 }, saved] });
  assert.deepStrictEqual([found.treat.current.state, found.treat.current.work.id, S.living(found).stats.treats.feast], ['done', 'w4', 1], 'its work had been saved');
  assert.match(S.living(found).memory.at(-1), /called Late/);
  const work = { id: 'w1', kind: 'tune', title: 'Drip', building: 'music-hall', notes: [] };
  s = S.finishTreat(a.state, 1, { work }, T0 + 9);
  assert.deepStrictEqual(s.treat.current.work, { id: 'w1', kind: 'tune', title: 'Drip', building: 'music-hall' });
  assert.strictEqual(S.living(s).stats.treats.feast, 1);
  assert.strictEqual(S.finishTreat(s, 1, { error: 'late' }, T0 + 10), s, 'a finished treat does not finish twice');
});

test('what it made is news until its person has seen it, and is carried to its house once', () => {
  const work = (id) => ({ id, kind: 'text', title: 'Puddles', building: 'library', generation: 1 });
  const cooked = (s, id) => {
    const r = S.startTreat(s, 'snack', T0);
    return S.finishTreat(r.state, r.treat.seq, { work: work(id), generation: 1 }, T0);
  };
  let s = cooked(cooked(hatched(), 'w1'), 'w2');
  assert.deepStrictEqual(s.news, [{ id: 'w1', carried: false }, { id: 'w2', carried: false }]);
  const failed = S.startTreat(s, 'snack', T0);
  assert.deepStrictEqual(S.finishTreat(failed.state, failed.treat.seq, { error: 'nothing' }, T0).news, s.news, 'what came to nothing is no news');

  s = S.noteNews(s, work('w1'), 'carried');
  assert.deepStrictEqual(s.news, [{ id: 'w1', carried: true }, { id: 'w2', carried: false }]);
  assert.strictEqual(S.noteNews(s, work('w1'), 'carried'), s, 'said twice, and nothing to save');
  assert.strictEqual(S.noteNews(s, work('w9'), 'seen'), s);
  const before = S.living(s).memory.length;
  s = S.noteNews(S.noteNews(s, work('w2'), 'seen'), work('w1'), 'seen');
  assert.deepStrictEqual(s.news, [], 'seen before it was carried anywhere');
  assert.deepStrictEqual(S.living(s).memory.slice(before), Array(2).fill('My person came to look at Puddles, the text I made.'));
  assert.strictEqual(S.noteNews(s, work('w1'), 'carried'), s, 'and it stays seen');

  // A number that is given again, after an older copy of the works was put back, is news again.
  assert.deepStrictEqual(cooked(S.noteNews(cooked(s, 'w3'), work('w3'), 'carried'), 'w3').news, [{ id: 'w3', carried: false }]);
  let many = s;
  for (let i = 1; i <= 50; i++) many = cooked(many, `w${i}`);
  assert.deepStrictEqual([many.news.length, many.news[0].id, many.news.at(-1).id], [40, 'w11', 'w50']);

  const repairs = [];
  assert.deepStrictEqual(S.normalize(JSON.parse(JSON.stringify(many)), { now: T0, repairs }), many);
  assert.deepStrictEqual(repairs, []);
  const torn = { ...many, news: [{ id: 'w11', carried: 'yes' }, null, { id: '../x', carried: true }, { id: 'w50', carried: true }] };
  assert.deepStrictEqual(S.normalize(torn, { now: T0, repairs }).news, [{ id: 'w50', carried: true }]);
  assert.deepStrictEqual(repairs, ['some of its news is left out']);
  assert.deepStrictEqual(S.normalize({ ...many, news: undefined }, { now: T0, spare: many }).news, [], 'the copy does not know what has been seen since');
});

test('the view and the garden never carry the soul, its makings or the seed', () => {
  let s = hatched();
  s = S.learn(s, 'A secret lesson.');
  s = S.addLine(s, { text: 'Visible words.', now: T0 });
  s = S.writeLife(s, 10_000, T0).state;
  s = S.hatch(s, { client: 'desktop', now: T0 - 3600_000 }).state;
  assert.deepStrictEqual(S.view(s, { now: T0 + 1 }).lines, [], 'its parent\'s last words are not the child\'s, whatever the clock said');
  s = S.addLine(s, { text: 'My own words.', now: T0 + 2 });
  const v = S.view(s, { now: T0 + 2, apiEnabled: true });
  const g = S.familyView(s);
  const text = JSON.stringify([v, g]);
  for (const key of ['personality', 'voice', 'likes', 'dislike', 'proclivities', 'learned', 'saying', 'memory', 'seed', 'soul']) {
    assert.ok(!text.includes(`"${key}"`), `${key} leaked into what a client sees`);
  }
  assert.ok(!text.includes('A secret lesson'));
  assert.ok(!text.includes(SEED));
  assert.deepStrictEqual(v.lines.map((l) => l.text), ['My own words.']);
  assert.strictEqual(v.buddy.generation, 2);
  assert.deepStrictEqual(g.map((m) => [m.generation, m.living]), [[1, false], [2, true]]);
  assert.deepStrictEqual(Object.keys(v.buddy.parts).sort(), [...G.SLOTS].sort());
  assert.deepStrictEqual(v.routes, { plan: true, api: true });
});
