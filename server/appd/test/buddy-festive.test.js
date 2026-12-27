'use strict';
// What there is in the garden and in the meadow on a special day: where it stands and hangs, that it is in
// nobody's way, that it is whole in every season and at every hour, and what all of them have on their heads.

const { test } = require('node:test');
const assert = require('node:assert');
const { IDS } = require('../lib/buddy/calendar');
const F = require('../lib/buddy/festive');
const { garden, FESTIVE, STANDS, UNDER_THE_OAK, TURF } = require('../lib/buddy/garden');
const { meadow } = require('../lib/buddy/meadow');
const { WARDROBE } = require('../lib/buddy/state');
const ART = require('../lib/buddy/art');
const FR = require('../lib/buddy/frames');
const G = require('../lib/buddy/genome');
const { SOME: skies } = require('./fixtures/buddy-skies');

/** Every dress the garden can have: a feast, and the cake, waiting or had, with a feast on the same day and without. */
const dresses = [...IDS.map((feast) => ({ feast })), { feast: 'longest-night', lit: true }, ...[1, 4, 11].flatMap((years) => [false, true].map((had) => ({ cake: { years, had } }))), { feast: 'christmas', cake: { years: 2, had: false } }];
const elders = (n) => Array.from({ length: n }, (_, i) => i + 1);
const at = (g, x, y) => g.palette[g.rows[y][x]];
/** The pixels that are not the same in [a] and [b]. */
function changed(a, b) {
  const out = [];
  for (let y = 0; y < a.tall; y++) if (a.rows[y] !== b.rows[y] || JSON.stringify(a.palette) !== JSON.stringify(b.palette)) for (let x = 0; x < a.wide; x++) if (at(a, x, y) !== at(b, x, y)) out.push([x, y]);
  return out;
}
/** What is where, but for the names, which make room for a string. */
const places = (p) => p.places.map(({ sign, ...is }) => is);
/** The garden on a day like any other: the last one of them is there to be compared with once more. */
let last = [];
function plainly(o) {
  const name = JSON.stringify(o);
  if (last[0] !== name) last = [name, garden(o)];
  return last[1];
}
const whole = (p) => p.rows.length === p.tall && p.rows.every((row) => row.length === p.wide && [...row].every((c) => p.palette[c]));
/** The pixels of a sheet's picture, from its foot. */
const pixels = ({ frames, palette, foot }, n) => frames[n].flatMap((row, y) => [...row].flatMap((c, x) => (c === '.' ? [] : [[x - foot[0], y - foot[1], palette[c]]])));
const opaque = (all) => all.filter(([, , c]) => c.length === 7);

test('the garden is whole on every special day, in every season, hour and weather, and says the same places', () => {
  // Not every number of old ones on every day: some of them each time.
  for (const sky of skies) for (const [k, many] of [0, 1, 2, 7, 12].entries()) for (const dress of dresses.filter((_, i) => (i + sky.season.length) % 5 === k)) {
    const o = { ...sky, elders: elders(many), houses: { library: 2, 'music-hall': 0 } };
    const g = garden({ ...o, ...dress });
    const plain = plainly(o);
    const is = JSON.stringify([sky, dress, many]);
    assert.ok(whole(g), is);
    assert.deepStrictEqual([places(g), g.walk, g.floor, g.stand, g.egg, g.tree, g.seen], [places(plain), plain.walk, plain.floor, plain.stand, plain.egg, plain.tree, plain.seen], is);
  }
});

test('what stands there is between the tree and the silo, under the lowest branch, and behind whoever walks before it', () => {
  for (const feast of IDS.filter((f) => F.STANDS[f])) for (const [season, night] of [['summer', false], ['winter', false], ['winter', true], ['spring', false]]) {
    const o = { season, night, elders: elders(2) };
    const g = garden({ ...o, feast });
    const [x, y] = [g.tree[0] + FESTIVE.at[0], FESTIVE.at[1]];
    // What hangs over it is on the string, and what is at the silo's door beside that.
    const diff = changed(garden(o), g).filter(([, py]) => py > y - FESTIVE.high);
    const own = diff.filter(([px]) => px <= x + FESTIVE.side + 1 && px >= x - FESTIVE.side - 1);
    const is = `${feast} ${season} ${night}`;
    assert.ok(own.length > 60, `${is}: something stands there`);
    assert.ok(Math.max(...own.filter(([, py]) => py <= g.floor[0]).map(([, py]) => py)) <= g.floor[0], is);
    assert.deepStrictEqual(feast === 'easter' ? [] : diff.filter(([, py]) => py > g.floor[0]), [], `${is}: nothing where it walks`);
    // But for a rainbow, which goes over all of it, and the eggs in the grass.
    if ((feast === 'patrick' && !night) || feast === 'easter') continue;
    const silo = g.places.find((p) => p.of === 'silo');
    assert.deepStrictEqual(diff.filter(([px, py]) => py <= g.floor[0] && (px < x - 40 || px > silo.x + silo.wide + 4)), [], `${is}: nor anywhere else`);
  }
});

test('eggs lie in the grass at Easter where there is no flower, and nowhere else is anything new', () => {
  const o = { season: 'spring', elders: [1] };
  const flowers = Array.from({ length: 30 }, (_, bed) => ({ day: `day ${bed}`, bed, kind: 'busy' }));
  const [plain, g] = [garden({ ...o, flowers }), garden({ ...o, flowers, feast: 'easter' })];
  assert.deepStrictEqual(g.places, plain.places);
  const flowersAt = g.places.filter((p) => p.of === 'flower');
  const eggs = changed(plain, g).filter(([, y]) => y > g.floor[0]);
  assert.ok(eggs.length > 5 * 40, `${eggs.length}`);
  const over = eggs.filter(([x, y]) => flowersAt.some((p) => x >= p.x && x < p.x + p.wide && y >= p.y && y < p.y + p.tall));
  assert.ok(over.length < eggs.length / 20, `${over.length} of ${eggs.length} are on a flower`);
});

test('under the tree it would stand before what there is: then it is beside the silo', () => {
  const stand = (o) => garden({ spot: 'tree', ...o }).stand;
  assert.deepStrictEqual([stand({}), stand({ feast: 'christmas' }), stand({ cake: { years: 1, had: true } }), garden({ spot: 'library', feast: 'easter' }).stand], [STANDS.tree, STANDS.silo, STANDS.silo, STANDS.library]);
});

test('nor does it sit before that when it waits under the oak until the rain is over', () => {
  const [x, y] = UNDER_THE_OAK;
  // Where it has gone there because of the rain that is where it stands, whatever day it is.
  for (const o of [{}, { feast: 'christmas' }, { cake: { years: 1, had: true } }]) assert.deepStrictEqual(garden({ season: 'winter', weather: 'rain', spot: 'oak', ...o }).stand, [x, y], JSON.stringify(o));
  // At Easter one of the eggs in the grass is behind it.
  for (const o of [{ feast: 'christmas' }, { feast: 'halloween' }, { cake: { years: 1, had: true } }]) {
    const [plain, all] = [garden({ season: 'winter' }), garden({ season: 'winter', ...o })];
    const hidden = changed(plain, all).filter(([px, py]) => Math.abs(px - x) < 13 && py > y - 24 && py <= y);
    assert.ok(hidden.length < 12, `${JSON.stringify(o)}: ${hidden.length}`);
  }
});

test('the lanterns hang where the garden says, and one that is lit covers the one that is not', () => {
  const sheet = F.lanternSheet();
  assert.deepStrictEqual([Object.keys(sheet.clips), sheet.frames.every((f) => f.length === sheet.size && f.every((row) => row.length === sheet.size))], [F.LANTERN_COLOURS, true]);
  for (const many of [0, 1, 8]) {
    const o = { season: 'winter', night: true, elders: elders(many) };
    const [plain, dark, lit] = [garden(o), garden({ ...o, feast: 'longest-night' }), garden({ ...o, feast: 'longest-night', lit: true })];
    assert.ok(dark.lanterns.length >= 5 && dark.lanterns.every(({ x }, i) => !i || x - dark.lanterns[i - 1].x === 11), `${many}: they go from the left to the right`);
    assert.deepStrictEqual([lit.lanterns, plain.lanterns, garden({ ...o, feast: 'christmas' }).lanterns], [[], [], []]);
    for (const { x, y, colour } of dark.lanterns) for (const [n] of sheet.clips[colour]) {
      const all = pixels(sheet, n).map(([dx, dy, c]) => [x + dx, y + dy, c]);
      const solid = new Set(opaque(all).map(([px, py]) => `${px} ${py}`));
      // Every pixel of the dark one, but for the string it hangs on, which is the first there is in each column.
      const its = changed(plain, dark).filter(([px, py], _, there) => Math.abs(px - x) <= 3 && py >= y && py < y + 9 && there.some(([a, b]) => a === px && b < py));
      assert.ok(its.length > 30 && its.every(([px, py]) => solid.has(`${px} ${py}`)), `${many} ${colour}`);
      // And the picture they are lit in has the very same.
      assert.deepStrictEqual(opaque(all).filter(([px, py, c]) => at(lit, px, py) !== c), [], `${many} ${colour}`);
    }
  }
});

test('on a night with fireworks it says where its sky ends, so that they are behind all that stands there', () => {
  for (const [feast, season] of [['new-year', 'winter'], ['fourth', 'summer']]) for (const many of [1, 8]) {
    const o = { season, night: true, elders: elders(many), houses: { library: 2 } };
    const g = garden({ ...o, feast });
    assert.deepStrictEqual([g.sky.length, garden({ ...o, feast, night: false }).sky, garden({ ...o, feast, weather: 'storm' }).sky], [g.wide, [], []]);
    const top = ({ x, wide }) => Math.min(...g.sky.slice(x, x + wide));
    for (const of of ['silo', 'house']) { const p = g.places.find((q) => q.of === of); assert.ok(Math.abs(top(p) - p.y) <= 1, `${of}: ${top(p)}, ${p.y}`); }
    // The crown of the tree, which is as large as there are old ones in it; and neither the moon nor a star or a cloud.
    const [crown, beside] = [g.sky[g.tree[0]], g.sky[g.places.find((q) => q.of === 'silo').x + 44]];
    assert.ok(crown < 125 && beside > 140, `${many}: ${crown}, ${beside}`);
    assert.ok(g.sky.every((y) => y >= 0 && y < TURF));
  }
});

test('no name is written over the string, over a nest, or over another name', () => {
  for (const many of [1, 2, 3, 6, 7, 8, 13]) for (const dress of [{ party: true }, { feast: 'longest-night' }, { cake: { years: 1, had: false } }]) {
    const o = { season: 'winter', elders: elders(many) };
    const [plain, g] = [garden(o), garden({ ...o, ...dress })];
    const nests = (p) => p.places.filter((q) => q.of === 'elder');
    for (const { sign, x, y, wide, tall } of nests(plain)) assert.deepStrictEqual(sign, [x + wide / 2, y + tall + 2], 'on any other day it is under the nest');
    // About as large as the apps write one.
    const signs = nests(g).map(({ sign: [x, y], generation }) => ({ generation, from: x - 14, to: x + 14, top: y, foot: y + 8 }));
    const hangs = changed(plain, g).filter(([x, y]) => y < TURF);
    assert.ok(hangs.length > 100);
    for (const s of signs) {
      assert.ok(!hangs.some(([x, y]) => x >= s.from && x < s.to && y >= s.top && y < s.foot), `${many}: the string is under the name of ${s.generation}`);
      const meets = (a, b, c, d) => s.from < c && a < s.to && s.top < d && b < s.foot;
      assert.ok(!signs.some((q) => q !== s && meets(q.from, q.top, q.to, q.foot)), `${many}: ${s.generation}`);
      // Nobody has a name over their face: a nest is in the lower part of its picture.
      assert.ok(!nests(g).some((n) => meets(n.x, n.y + 6, n.x + n.wide, n.y + n.tall - 6)), `${many}: ${s.generation}`);
    }
  }
});

test('there is a place round the cake for each of them, and none of them hides it', () => {
  for (const many of [0, 1, 3, 8, 14]) {
    const g = garden({ elders: elders(many), cake: { years: 1, had: false } });
    const { at: [cx, cy], stand, seats } = g.cake;
    assert.strictEqual(seats.length, 8);
    const all = [stand, ...seats];
    assert.ok(all.every(([x, y]) => y >= g.floor[0] && y <= g.floor[1] && x > 40 && x < g.wide - 40), `${many}: on the grass it walks on`);
    assert.ok(all.every(([x, y], i) => all.every(([a, b], j) => i === j || Math.hypot(x - a, 2 * (y - b)) >= 22)), 'nobody sits on anybody');
    // Whoever is before the cake has all of its picture under the cake's plate.
    assert.ok(all.every(([x, y]) => Math.abs(x - cx) >= 27 || y - 30 >= cy - 1), 'one sees the cake');
    assert.ok(Math.abs(stand[0] - cx) < 34 && stand[0] < cx, 'the buddy is beside it');
  }
  assert.strictEqual(garden({}).cake, null);
  assert.strictEqual(garden({ cake: { years: 1, had: true } }).cake, null, 'they have had it');
});

test('the cake has a candle for every year while there is room, and one that is cut is the one in the garden', () => {
  const flames = (years) => { const s = F.cakeSheet({ years }); return new Set(pixels(s, s.clips.now[0][0]).filter(([, , c]) => c === '#ffd84a').map(([x]) => x)).size; };
  assert.deepStrictEqual([1, 2, 3, 7, 8, 30].map(flames), [1, 2, 3, 7, 7, 7]);
  const s = F.cakeSheet({ years: 3 });
  assert.deepStrictEqual(Object.keys(s.clips), ['now', 'blown', 'cut']);
  const burns = (n) => pixels(s, n).some(([, , c]) => c === '#ffd84a');
  assert.deepStrictEqual([s.clips.now, s.clips.blown, s.clips.cut].map((clip) => clip.some(([n]) => burns(n))), [true, false, false]);
  for (const [season, night, weather] of [['summer', false], ['summer', true], ['winter', false], ['winter', true], ['autumn', false, 'fog'], ['winter', true, 'storm']]) {
    const o = { season, night, weather, elders: [1] };
    const waits = garden({ ...o, cake: { years: 3, had: false } });
    const had = garden({ ...o, cake: { years: 3, had: true } });
    const sheet = F.cakeSheet({ years: 3, night, season, weather });
    const cut = pixels(sheet, sheet.clips.cut[0][0]).map(([dx, dy, c]) => [waits.cake.at[0] + dx, waits.cake.at[1] + dy, c]);
    assert.ok(cut.length > 250);
    assert.deepStrictEqual(cut.filter(([x, y, c]) => at(had, x, y) !== c), [], 'nothing jumps when the picture with it comes');
    assert.strictEqual(changed(waits, had).every(([x, y]) => cut.some(([a, b]) => a === x && b === y)), true);
  }
});

test('the meadow is dressed for the same days, and has its buddy where it was', () => {
  for (const sky of skies) {
    const plain = meadow(sky);
    for (const dress of dresses) {
      const m = meadow({ ...sky, ...dress });
      const is = JSON.stringify([sky, dress]);
      assert.ok(whole(m) && changed(plain, m).length > 60, is);
      assert.deepStrictEqual([m.stand, m.turf, m.wide, m.tall, m.ground, m.air], [plain.stand, plain.turf, plain.wide, plain.tall, plain.ground, plain.air], is);
    }
  }
  const phone = (m) => m.rows.map((row) => row.slice(62, 197));
  for (const feast of IDS) assert.notDeepStrictEqual(phone(meadow({ feast })), phone(meadow()), `${feast} is seen on a phone`);
});

test('there is a hat for every feast but the longest night and the days with a flag, and nobody has it in the wardrobe', () => {
  assert.deepStrictEqual(IDS.filter((id) => !ART.festive[id]).sort(), ['flag', 'longest-night']);
  const own = new Set(WARDROBE.map((w) => w.id));
  for (const hat of Object.values(ART.festive)) assert.ok(ART.wardrobe[hat] && ART.wardrobe[hat].spot === 'top' && !own.has(hat), hat);
});

test('it is on the head of whoever wears it, over what its person has put there, and under a helmet', () => {
  for (let i = 0; i < 24; i++) {
    const genome = G.genomeFromSeed(i.toString(16).padStart(2, '0').repeat(32));
    const [stage, hat] = [['hatchling', 'fledgling', 'grown', 'elder'][i % 4], Object.values(ART.festive)[i % 8]];
    const first = (o) => { const s = FR.buddySheet(genome, { stage, pose: 'idle', mood: 'content', ...o }); return JSON.stringify([s.palette, s.frames[s.clips.now[0][0]]]); };
    const is = `${i} ${stage} ${hat}`;
    assert.notStrictEqual(first({ festive: hat }), first({}), is);
    // It has one hat on, and what it wears elsewhere stays. A circlet may be under the brim.
    for (const { id: dressed } of WARDROBE) {
      const top = ['hat', 'cap'].includes(dressed);
      if (dressed !== 'circlet') assert.strictEqual(first({ festive: hat, dressed }) === first({ festive: hat }), top, `${is}: ${dressed} under it`);
      assert.strictEqual(first({ outfit: 'helmet', dressed }) === first({ outfit: 'helmet' }), top || ['bow', 'circlet'].includes(dressed), `${is}: ${dressed} under a helmet`);
    }
    assert.strictEqual(first({ festive: hat, outfit: 'helmet' }), first({ outfit: 'helmet' }), `${is}: a helmet is worn alone`);
    const elder = (o) => FR.elderSheet(genome, { right: true, ...o });
    assert.notDeepStrictEqual(elder({ festive: hat }).frames, elder({}).frames, is);
    assert.notDeepStrictEqual(elder({ festive: hat, night: true }).frames, elder({ night: true }).frames, is);
  }
});
