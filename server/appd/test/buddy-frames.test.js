'use strict';
// The clips a client plays. The server decides what the buddy is doing (mood.js) and
// draws it here, so every pose and mood it can be in needs a loop and a face, and a
// sheet has to be complete on its own: a client has no art to fall back on.

const { test } = require('node:test');
const assert = require('node:assert');
const ART = require('../lib/buddy/art');
const FR = require('../lib/buddy/frames');
const { awaySheet } = require('../lib/buddy/things');
const G = require('../lib/buddy/genome');
const F = require('../lib/buddy/feed');
const { moodOf } = require('../lib/buddy/mood');
const { clockFacts } = require('../lib/buddy/clock');
const { POSES } = require('../lib/buddy/mind');
const { WARDROBE } = require('../lib/buddy/state');

const NOON = Date.UTC(2026, 11, 21, 14, 0);
const NIGHT = Date.UTC(2026, 11, 21, 2, 0);
const buddy = G.genomeFromSeed('frames');
const seeds = (n) => Array.from({ length: n }, (_, i) => G.genomeFromSeed(`sheet ${i}`));

/** The mood engine's own answer to some events. */
function moodFrom(events, now = NOON, genome = { likes: ['mornings', 'feasts'], dislike: 'compactions' }, ways = {}) {
  const at = (minAgo) => now - minAgo * 60_000;
  const dated = events.map(({ ago = 1, ...e }) => ({ ...e, at: at(ago) }));
  return moodOf(F.summarize([{ kind: 'usage.room', at: at(1), window: 'five_hour', percent: 60 }, ...dated], now), genome, clockFacts(now, { utcOffsetMinutes: 0, abed: now === NIGHT && !ways.late }), ways);
}
const tool = (name) => [{ kind: 'tool.used', tool: name, count: 2 }];
const turns = [{ kind: 'turn.finished', ago: 60, count: 20 }];
const clear = { kind: 'server.alerts', count: 0, severity: 'none' };
/** One way into every state the mood engine has. */
const STATES = [
  moodFrom([]), moodFrom([clear], NOON, { likes: ['clear-skies', 'feasts'], dislike: 'compactions' }), moodFrom([{ kind: 'work.running', count: 0 }], NOON, { likes: ['mornings', 'feasts'], dislike: 'quiet-days' }),
  moodFrom([], NIGHT), moodFrom([{ kind: 'buddy.poked', count: 1 }], NIGHT), moodFrom([{ kind: 'usage.room', window: 'five_hour', percent: 0, ago: 0 }]),
  moodFrom([{ kind: 'server.outage' }]), moodFrom([{ kind: 'prompt.waiting', count: 2, oldestMinutes: 1 }]), moodFrom([{ kind: 'context.used', percent: 95 }]),
  moodFrom([{ kind: 'tests.now', failing: 1, passing: 0, streak: 1 }]), moodFrom([{ kind: 'usage.reset' }]), moodFrom([{ kind: 'person.back', awayMinutes: 300 }]),
  moodFrom([{ kind: 'usage.room', window: 'five_hour', percent: 12, ago: 0 }]), moodFrom(turns),
  ...['read', 'edit', 'command', 'web', 'agent'].map((t) => moodFrom(tool(t))),
  ...Object.values(POSES).map((pastime) => moodFrom([], NOON, undefined, { pastime })), moodFrom([], NIGHT, undefined, { late: true }),
];

test('every pose and every mood it can be in has a loop and a face, and none is left over', () => {
  assert.deepStrictEqual([...new Set(STATES.map((m) => m.pose))].sort(), Object.keys(FR.NOW).sort());
  const faces = Object.keys(ART.moods).filter((m) => m !== 'petted' && m !== 'poked' && !Object.values(ART.faces).includes(m));
  assert.deepStrictEqual([...new Set(STATES.map((m) => m.mood))].sort(), faces.sort());
});

test('there is a picture of all it can have on: what its person picks, its helmet, and the hats of the special days', () => {
  assert.deepStrictEqual(Object.keys(ART.wardrobe).sort(), [...WARDROBE.map((w) => w.id), 'helmet', ...new Set(Object.values(ART.festive))].sort());
});

function assertWhole(sheet, what) {
  assert.strictEqual(sheet.size, 32);
  const used = new Set();
  for (const [name, clip] of Object.entries(sheet.clips)) {
    assert.ok(clip.length > 1, `${what} ${name} moves`);
    for (const step of clip) {
      const [picture, ms, dx, dy] = step;
      assert.ok(sheet.frames[picture], `${what} ${name}: no picture ${picture}`);
      assert.ok(Number.isInteger(ms) && ms >= 40 && ms <= 2000, `${what} ${name}: ${ms} ms`);
      assert.ok(step.length === 2 || (step.length === 4 && (dx || dy) && Math.abs(dx) <= 1 && dy <= 0 && dy >= -4), `${what} ${name}: moved ${dx},${dy}`);
      used.add(picture);
    }
  }
  assert.strictEqual(used.size, sheet.frames.length, `${what}: every picture is used`);
  assert.strictEqual(new Set(sheet.frames.map((f) => f.join())).size, sheet.frames.length, `${what}: no picture twice`);
  for (const f of sheet.frames) {
    assert.strictEqual(f.length, 32);
    for (const row of f) { assert.strictEqual(row.length, 32); for (const c of row) assert.ok(c === '.' || /^#[0-9a-f]{6}$/.test(sheet.palette[c]), `${what}: ${c}`); }
  }
}

test('while it is on a journey a sign stands at its place, by day and by night', () => {
  const { pose, mood } = moodFrom([], NOON, undefined, { away: true });
  assert.deepStrictEqual([pose, mood, pose in FR.NOW, mood in ART.moods], ['away', 'travelling', false, false], 'there is nobody to draw');
  const sheets = [false, true].map(awaySheet);
  for (const s of sheets) {
    assertWhole(s, 'the sign');
    assert.deepStrictEqual(Object.keys(s.clips), ['now', 'walk', 'petted', 'poked']);
    // Its post stands where a buddy stands, and only the board on it moves, at times before the edge of that.
    const post = (rows) => rows.map((row) => row.slice(4, 7)).join();
    assert.ok(s.frames.every((rows) => rows[30].replaceAll('.', '').length === 4 && !rows[31].replaceAll('.', '') && post(rows) === post(s.frames[0])));
    const swings = (clip) => new Set(clip.map(([i]) => i)).size;
    assert.ok(swings(s.clips.petted) > swings(s.clips.now), 'more so when somebody touches it');
  }
  assert.notDeepStrictEqual(...sheets.map((s) => s.palette));
});

test('a sheet is whole for every state it can be in, at every age', () => {
  for (const [i, m] of STATES.entries()) for (const stage of ['hatchling', 'fledgling', 'grown', 'elder']) {
    const sheet = FR.buddySheet(G.genomeFromSeed(`state ${i}`), { stage, ...m, dressed: 'bow' });
    // One that naps opens its eyes when somebody wants to play.
    assert.deepStrictEqual(Object.keys(sheet.clips), ['now', 'walk', 'petted', 'poked', ...(m.pose === 'napping' ? ['peeks'] : [])]);
    assertWhole(sheet, `${stage} ${m.pose} ${m.mood}`);
  }
});

test('a sheet stays small enough to send whenever its mood turns', () => {
  for (const g of seeds(40)) {
    const sheet = FR.buddySheet(g, { stage: 'grown', pose: 'idle', mood: 'content', outfit: 'scarf' });
    assert.ok(sheet.frames.length <= 40, `${sheet.frames.length} pictures`);
    assert.ok(JSON.stringify(sheet).length < 60_000);
  }
  const shimmering = FR.buddySheet({ ...buddy, shimmer: true }, { stage: 'grown', pose: 'idle', mood: 'content' });
  assertWhole(shimmering, 'shimmering');
  assert.ok(JSON.stringify(shimmering).length < 120_000);
});

test('a stretch takes nothing off the top: the tallest ears on every body, at every age', () => {
  const plain = { head: 'plain', ears: 'none', eyes: 'button', tail: 'stub', wings: 'none', feet: 'stubby', pattern: 'plain', palette: 'slate' };
  const drawn = (rows) => rows.filter((r) => /[^.]/.test(r));
  for (const body of Object.keys(ART.parts.body)) for (const ears of Object.keys(ART.parts.ears)) for (const head of Object.keys(ART.parts.head)) for (const stage of ['hatchling', 'fledgling', 'grown', 'elder']) {
    const look = { parts: Object.fromEntries(Object.entries({ ...plain, body, ears, head }).map(([slot, id]) => [slot, { id }])), shimmer: false };
    const o = { stage, pose: 'stretching', mood: 'refreshed', beat: 0, ears: 1 };
    // Stretched, it is the same buddy with one more row at its waist (or none, with no room above), never one with its top row gone.
    const [before, after] = [drawn(FR.still(look, o).rows), drawn(FR.still(look, { ...o, tall: true }).rows)];
    assert.strictEqual(after[0], before[0], `${stage} ${body}, ${ears} ears, ${head} head`);
    assert.ok(after.length === before.length || after.length === before.length + 1);
  }
});

test('it puts its tool down to be petted or to walk, but keeps hold of its sign', () => {
  const has = (sheet, clip, letter) => sheet.clips[clip].some(([i]) => sheet.frames[i].join('').includes(letter));
  const slate = { parts: { ...buddy.parts, palette: { id: 'slate' }, body: { id: 'round' }, head: { id: 'plain' }, tail: { id: 'stub' }, feet: { id: 'stubby' }, ears: { id: 'none' } }, shimmer: false };
  const cooking = FR.buddySheet(slate, { stage: 'grown', pose: 'stirring', mood: 'busy' });
  assert.ok(has(cooking, 'now', '1'), 'the pot is out');
  for (const clip of ['walk', 'petted', 'poked']) assert.ok(!has(cooking, clip, '1'), `no pot in ${clip}`);
  const waiting = FR.buddySheet(slate, { stage: 'grown', pose: 'waiting', mood: 'waiting', sign: 2 });
  for (const clip of ['now', 'walk']) assert.ok(has(waiting, clip, 'M'), `the sign is up in ${clip}`);
  assert.ok(!has(waiting, 'petted', 'M'));
});

test('it hops when a prompt has waited long, and hurries in fast mode', () => {
  const o = { stage: 'grown', pose: 'waiting', mood: 'waiting', sign: 1 };
  const hops = (sheet) => sheet.clips.now.some(([, , , dy]) => dy < 0);
  assert.ok(!hops(FR.buddySheet(buddy, o)));
  assert.ok(hops(FR.buddySheet(buddy, { ...o, popOut: true })));
  const long = (sheet) => sheet.clips.walk.reduce((ms, [, t]) => ms + t, 0);
  assert.ok(long(FR.buddySheet(buddy, { zoomies: true })) < long(FR.buddySheet(buddy, {})));
});

test('an old buddy takes its time to walk, and only that', () => {
  const [grown, elder] = ['grown', 'elder'].map((stage) => FR.buddySheet(buddy, { stage, pose: 'idle', mood: 'content' }).clips);
  const times = (clip) => clip.map(([, ms]) => ms);
  assert.deepStrictEqual(times(elder.walk), times(grown.walk).map((ms) => ms * 1.5));
  for (const clip of ['now', 'petted', 'poked']) assert.deepStrictEqual(times(elder[clip]), times(grown[clip]), clip);
});

test('looking over an edge it has a whole sheet of its own, and nothing under the edge', () => {
  for (const [i, m] of STATES.entries()) for (const stage of ['hatchling', 'fledgling', 'grown', 'elder']) {
    const [look, o] = [G.genomeFromSeed(`state ${i}`), { stage, ...m, dressed: 'bow' }];
    const sheet = FR.peekSheet(look, o);
    const what = `${stage} ${m.pose} ${m.mood}, looking over`;
    assertWhole(sheet, what);
    const stands = FR.buddySheet(look, o);
    assert.deepStrictEqual(Object.keys(sheet.clips), ['now', 'walk']);
    for (const clip of ['now', 'walk']) assert.deepStrictEqual(sheet.clips[clip].map(([, ms]) => ms), stands.clips[clip].map(([, ms]) => ms), `${what}: ${clip} in its own time`);
    assert.deepStrictEqual(sheet.palette, stands.palette);
    for (const rows of sheet.frames) assert.ok(/[^.]/.test(rows[30]) && !/[^.]/.test(rows[31]), `${what}: it ends on the edge`);
    // The edge covers what is under it, and a client that moved the picture up would show that there is nothing.
    for (const clip of Object.values(sheet.clips)) for (const [, , , dy = 0] of clip) assert.strictEqual(dy, 0, what);
  }
});

test('over an edge both its eyes are in sight, on any body at any age, and a paw on either side of them', () => {
  const plain = { head: 'plain', ears: 'none', eyes: 'button', tail: 'stub', wings: 'none', feet: 'stubby', pattern: 'plain', palette: 'slate' };
  const eyes = (rows) => [...rows.join('').matchAll(/k/g)].length;
  // Also one that floats, or sits on a cloud, has something to hold on with.
  for (const body of Object.keys(ART.parts.body)) for (const feet of Object.keys(ART.parts.feet)) for (const stage of ['hatchling', 'fledgling', 'grown', 'elder']) {
    const look = { parts: Object.fromEntries(Object.entries({ ...plain, body, feet }).map(([slot, id]) => [slot, { id }])), shimmer: false };
    const over = (step) => FR.still(look, { stage, mood: 'content', over: true, step }).rows;
    const [both, left, right] = [0, 1, 2].map(over);
    const what = `${stage} ${body} on ${feet}`;
    assert.strictEqual(eyes(both), 2 * eyes(ART.stamps.eyeButton), what);
    // Lifting one changes something on its own side, low down, and nothing else (a cloud goes up as one, with the left).
    for (const [lifted, side] of [[left, (x) => x < 16 || feet === 'cloud'], [right, (x) => x >= 16]]) {
      const moved = both.flatMap((row, y) => [...row].flatMap((c, x) => (c === lifted[y][x] ? [] : [[x, y]])));
      assert.ok(moved.length > 0 && moved.every(([x, y]) => side(x) && y >= 26), `${what}: ${JSON.stringify(moved)}`);
    }
  }
});

test('it hops up behind the edge, and keeps its paws on it', () => {
  const o = { stage: 'grown', pose: 'waiting', mood: 'waiting', sign: 1, popOut: true };
  for (const g of seeds(12)) {
    const { frames, clips } = FR.peekSheet(g, o);
    const top = (i) => frames[i].findIndex((row) => /[^.]/.test(row));
    const tops = clips.now.map(([i]) => top(i));
    assert.ok(Math.max(...tops) - Math.min(...tops) >= 3, `${g.name}: more of it to see`);
    const low = clips.now.map(([i]) => frames[i][30]);
    const still = [...low[0]].filter((c, x) => c !== '.' && low.every((row) => row[x] === c));
    assert.ok(still.length >= 6, `${g.name}: a paw let go`);
  }
});

test('an egg waits, then cracks open to its hatchling', () => {
  for (const g of seeds(12)) {
    const sheet = FR.eggSheet(g);
    assertWhole(sheet, g.name);
    const last = sheet.clips.hatching[sheet.clips.hatching.length - 1][0];
    assert.ok(!sheet.clips.waiting.some(([i]) => i === last));
    const hatchling = FR.still(g, { stage: 'hatchling', mood: 'refreshed', shell: true });
    assert.deepStrictEqual(sheet.frames[last], hatchling.rows);
    assert.deepStrictEqual(sheet.palette, hatchling.palette);
  }
});
