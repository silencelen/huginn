'use strict';
// Inside the tent, the cabin and the hut: what is found out there stands on the shelf and nowhere else, one sees the land they are
// in, and whoever sleeps there lies under the cover with their face over it.

const { test } = require('node:test');
const assert = require('node:assert');
const { camp, campOf, bedSheet, SHELTERS } = require('../lib/buddy/camps');
const { WIDE, CAMP } = require('../lib/buddy/walls');
const { Scene } = require('../lib/buddy/drawn');
const { LANDS, FINDS, SHELF_MOST } = require('../lib/buddy/outing');
const L = require('../lib/buddy/land');
const S = require('../lib/buddy/sprite');
const G = require('../lib/buddy/genome');

const PARTS = CAMP.parts.map((_, i) => i);
const ALL = Object.entries(LANDS).map(([, { shelter, finds }]) => [shelter, Array.from({ length: SHELF_MOST }, (_, i) => finds[i % finds.length])]);
const colourAt = (p, x, y) => p.palette[p.rows[y][x]];
const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
const bright = (c) => rgb(c).reduce((a, b) => a + b, 0);
/** Where two pictures of one size are not the same: [x, y] each. */
const other = (p, o) => p.rows.flatMap((row, y) => [...row].flatMap((_, x) => (colourAt(p, x, y) === colourAt(o, x, y) ? [] : [[x, y]])));
const inside = ([x, y], q, more = 0) => x >= q.x - more && x < q.x + q.wide + more && y >= q.y - more && y < q.y + q.tall + more;
/** The mean brightness of a box of it. */
function light(p, { x, y, wide, tall }) { let sum = 0; for (let py = y; py < y + tall; py++) for (let px = x; px < x + wide; px++) sum += bright(colourAt(p, px, py)); return sum / (wide * tall); }

test('each part is whole under every sky, and says of itself what a client has to know', () => {
  const [one] = [camp({ shelter: 'hut', part: 0, finds: [] })];
  for (const season of L.SEASONS) for (const weather of [null, ...L.WEATHERS]) for (const night of [false, true]) for (const [shelter, finds] of ALL) for (const part of PARTS) {
    const what = `${shelter} ${part}, ${season}, ${weather}, ${night ? 'night' : 'day'}`;
    const p = camp({ shelter, part, finds }, { season, weather, night });
    assert.deepStrictEqual([p.wide, p.tall, p.line, p.crown, p.seen, p.stand], [WIDE, one.tall, one.line, one.crown, one.seen, one.stand], what);
    assert.ok(p.rows.length === p.tall && p.rows.every((row) => row.length === p.wide && [...row].every((c) => p.palette[c])), what);
    assert.ok(p.crown < p.seen[0] && p.seen[0] < p.line && p.line < p.stand[1] && p.stand[1] <= p.seen[1] && p.seen[1] < p.tall, what);
    for (const q of p.places) assert.ok(q.x >= 0 && q.x + q.wide <= p.wide && q.y >= p.seen[0] && q.y + q.tall <= p.seen[1] + 1, `${what}: ${JSON.stringify(q)}`);
    assert.match(`${p.ground} ${p.ink} ${p.shade}`, /^#[0-9a-f]{6} #[0-9a-f]{6} #[0-9a-f]{8}$/, what);
  }
});

test('each has a bed, something to play with, and room for all that is found there', () => {
  for (const [shelter, finds] of ALL) {
    const all = PARTS.flatMap((part) => camp({ shelter, part, finds }).places.map((q) => ({ ...q, part })));
    assert.deepStrictEqual(all.map((q) => q.of).sort(), ['bed', ...finds.map(() => 'find'), 'toy'], shelter);
    assert.strictEqual(all.find((q) => q.of === 'toy').toy, Object.values(LANDS).find((land) => land.shelter === shelter).toy);
    assert.deepStrictEqual(all.filter((q) => q.of === 'find').map((q) => [q.n, q.find]), finds.map((find, n) => [n, find]));
    // Nothing is in the place of anything else.
    for (const q of all) for (const o of all) assert.ok(q === o || q.part !== o.part || q.x + q.wide <= o.x || o.x + o.wide <= q.x || q.y + q.tall <= o.y || o.y + o.tall <= q.y, `${shelter}: ${JSON.stringify([q, o])}`);
    const bed = all.find((q) => q.of === 'bed');
    assert.ok(inside(bed.at, bed) && bed.part === SHELTERS[shelter].bed[0], shelter);
    assert.strictEqual(campOf(shelter, { asleep: true }).newest, bed.part * WIDE + WIDE / 2);
    assert.ok(campOf(shelter).newest < campOf(shelter).end && campOf(shelter).end === campOf(shelter).parts * WIDE, shelter);
  }
});

test('one thing more on the shelf each time, and all else stays as it is', () => {
  for (const [shelter, finds] of ALL) for (const night of [false, true]) {
    for (const part of PARTS) {
      let before = camp({ shelter, part, finds: [] }, { night });
      for (let n = 1; n <= finds.length; n++) {
        const now = camp({ shelter, part, finds: finds.slice(0, n) }, { night });
        const q = now.places.find((o) => o.of === 'find' && o.n === n - 1);
        const changed = other(now, before);
        assert.strictEqual(changed.length > 0, !!q, `${shelter} ${part}, ${n}`);
        assert.ok(changed.every((at) => inside(at, q)), `${shelter}: the find ${n} is in its place`);
        if (q) assert.ok(changed.length > 40, `${shelter}: ${finds[n - 1]}, ${changed.length} pixels`);
        before = now;
      }
      // There is no room for more of them.
      assert.deepStrictEqual(camp({ shelter, part, finds: [...finds, ...finds] }, { night }), before);
    }
  }
  // All there is to be found can stand there.
  for (const find of Object.keys(FINDS)) assert.ok(new Scene(0, 0).has(`find ${find}`), find);
});

test('one sees the land it is in, as it is just now', () => {
  for (const [shelter] of ALL) {
    const open = (o) => camp({ shelter, part: 1, finds: [] }, o);
    const [summer, winter, storm, night] = [{}, { season: 'winter' }, { weather: 'storm' }, { night: true }].map(open);
    if (shelter === 'cabin') {
      // Its window is beside the bed.
      const [a, b] = [{}, { season: 'winter' }].map((o) => camp({ shelter, part: 0, finds: [] }, o));
      assert.ok(other(a, b).length > 300);
      continue;
    }
    for (const [what, p] of [['winter', winter], ['a storm', storm], ['night', night]]) assert.ok(other(summer, p).length > 3_000, `${shelter}: ${what}`);
    // The walls are the same in every season.
    assert.ok(other(summer, winter).every(([x, y]) => x > 8 && x < WIDE - 8 && y < summer.line + 10), shelter);
  }
});

test('by night the lamps are lit: what stands there is to be seen, the corners are dark, and no light ends at the edge of a part', () => {
  for (const [shelter, finds] of ALL) {
    const [day, dark] = [false, true].map((night) => PARTS.map((part) => camp({ shelter, part, finds }, { night })));
    day.forEach((p, part) => {
      for (const q of p.places) if (q.of !== 'bed') assert.ok(light(dark[part], q) > 0.66 * light(p, q), `${shelter}: ${q.find || q.toy}, ${(light(dark[part], q) / light(p, q)).toFixed(2)}`);
      const corner = { x: 0, y: p.tall - 20, wide: 20, tall: 20 };
      assert.ok(light(dark[part], corner) < 0.75 * light(p, corner), `${shelter} ${part}`);
      // The same share of the light on both sides of an edge, over all of its rows.
      if (part) for (let y = p.crown; y + 12 < p.line; y += 12) {
        const [here, there] = [[part, 0], [part - 1, WIDE - 4]].map(([n, x]) => { const box = { x, y, wide: 4, tall: 12 }; return light(dark[n], box) / light(day[n], box); });
        assert.ok(Math.abs(here - there) < 0.2, `${shelter}: from ${part - 1} to ${part}, row ${y}: ${there.toFixed(2)} and ${here.toFixed(2)}`);
      }
    });
  }
});

/** One buddy of each stage, and some that look as different from one another as can be. */
const BUDDIES = Object.keys(S.STAGE_SCALE).flatMap((stage) => ['bf', '56', 'a3', '1c'].map((seed) => [stage, G.genomeFromSeed(seed.repeat(32))]));

test('whoever sleeps there has their face over the cover, breathes, and is glad when petted', () => {
  for (const [shelter] of ALL) for (const night of [false, true]) {
    const room = camp({ shelter, part: SHELTERS[shelter].bed[0], finds: [] }, { night });
    const bed = room.places.find((q) => q.of === 'bed');
    for (const [stage, { parts, shimmer }] of BUDDIES) {
      const what = `${shelter}, ${stage}, ${night ? 'night' : 'day'}`;
      const s = bedSheet({ parts, shimmer }, shelter, { stage, night });
      assert.deepStrictEqual(Object.keys(s.clips), ['now', 'petted'], what);
      const used = new Set(Object.values(s.clips).flat().map(([i]) => i));
      assert.deepStrictEqual([...used].sort((a, b) => a - b), s.frames.map((_, i) => i), `${what}: every picture is in a clip`);
      assert.ok(new Set(s.clips.now.map(([i]) => i)).size > 1, `${what}: it breathes`);
      for (const rows of s.frames) assert.ok(rows.length === s.size && rows.every((row) => row.length === s.size && [...row].every((c) => c === '.' || s.palette[c])), what);
      // Over its chin there is a face, and under that the cover as it is drawn, with nothing of the buddy over it.
      const [cx, cy] = s.foot;
      const [asleep] = s.clips.now[0];
      const at = (x, y) => s.palette[s.frames[asleep][y][x]];
      const face = Array.from({ length: 12 }, (_, i) => Array.from({ length: 16 }, (__, j) => at(cx - 8 + j, cy - 13 + i))).flat().filter(Boolean);
      assert.ok(face.length > (stage === 'hatchling' ? 60 : 90) && new Set(face).size > 2, `${what}: ${face.length} pixels of ${new Set(face).size} colours`);
      const bare = bedSheet({ parts: BUDDIES[0][1].parts }, shelter, { stage: 'hatchling', night });
      for (let y = cy + 6; y < s.size; y++) for (let x = 0; x < s.size; x++) assert.strictEqual(at(x, y), bare.palette[bare.frames[0][y][x]], `${what}: ${x - cx}, ${y - cy}`);
      // It lies where its bed is.
      s.frames.forEach((rows) => rows.forEach((row, y) => [...row].forEach((c, x) => {
        if (c !== '.' && y > cy + 2) assert.ok(inside([bed.at[0] - cx + x, bed.at[1] - cy + y], bed, 3), `${what}: ${x - cx}, ${y - cy}`);
      })));
    }
  }
});
