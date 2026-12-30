'use strict';
// The art and the engine that draws it. A buddy is any mix of parts on any body at
// any age, far more pictures than anyone can look at, so these hold for all of them
// what a person would check by eye: nothing is cut off, nothing hides the face, and
// every part the catalogue can roll has a picture.

const { test } = require('node:test');
const assert = require('node:assert');
const ART = require('../lib/buddy/art');
const S = require('../lib/buddy/sprite');
const G = require('../lib/buddy/genome');
const { WARDROBE } = require('../lib/buddy/state');
const land = require('../lib/buddy/land');
const { LAND, TURF, beyond } = require('../lib/buddy/garden');
const { Scene } = require('../lib/buddy/drawn');

const { SIZE } = S;
const AGES = Object.keys(S.STAGE_SCALE);
const BODIES = Object.keys(ART.parts.body);
const PLAIN = { body: 'round', head: 'plain', ears: 'none', eyes: 'button', tail: 'stub', wings: 'none', feet: 'stubby', pattern: 'plain', palette: 'slate' };
const look = (over = {}, shimmer = false) => ({ parts: Object.fromEntries(Object.entries({ ...PLAIN, ...over }).map(([slot, id]) => [slot, { id }])), shimmer });
// Drawn parts are shared, or this file would draw the same feet thousands of times.
const memo = S.newMemo();
const draw = (l, o) => S.roles(l, o, memo);

/** Every op list in the art, functions called with typical values, as [where, ops]. */
function everyDrawing() {
  const out = [];
  const add = (where, ops, arg) => { if (ops) out.push([where, typeof ops === 'function' ? ops(arg) : ops]); };
  for (const [slot, parts] of Object.entries(ART.parts)) for (const [id, p] of Object.entries(parts)) {
    for (const key of ['ops', 'marks', 'ground']) add(`${slot} ${id} ${key}`, p[key]);
    for (const ops of p.over || []) add(`${slot} ${id} over`, ops);
  }
  const fit = { neck: 8, brow: 7, below: 4 };
  for (const [id, w] of Object.entries(ART.wardrobe)) { add(`clothes ${id}`, w.behind, fit); add(`clothes ${id}`, w.front, fit); }
  for (const [id, p] of Object.entries(ART.props)) for (const ops of p.beats || [p.ops]) for (const sign of [1, 9, 10]) add(`prop ${id}`, ops, { sign });
  add('beard', ART.extras.beard);
  add('shell cap', ART.extras.shell.front);
  for (const ops of [ART.egg.shell, ...Object.values(ART.egg.marks), ...ART.egg.cracks]) add('egg', ops);
  return out;
}

test('every part the catalogue can roll has art, and no art is left without a part', () => {
  for (const [slot, parts] of Object.entries(G.CATALOGUE.slots)) {
    const drawn = Object.keys(slot === 'palette' ? ART.palettes : ART.parts[slot]);
    assert.deepStrictEqual(drawn.sort(), parts.map((p) => p.id).sort(), slot);
  }
});

test('every letter the art uses has a colour, every stamp exists and is even, every shaded colour has a ramp', () => {
  const own = Object.keys(ART.palettes.slate).sort();
  for (const [id, p] of Object.entries(ART.palettes)) {
    assert.deepStrictEqual(Object.keys(p).sort(), own, id);
    for (const c of Object.values(p)) assert.match(c, /^#[0-9a-f]{6}$/, id);
  }
  const roles = new Set(Object.keys(S.paletteOf(look())));
  assert.strictEqual(roles.size, own.length + Object.keys(ART.fixed).length + 1, 'a letter means one thing; the one more is the deep shade');
  const known = (r, where) => assert.ok(roles.has(r), `${where}: no colour for ${r}`);
  for (const [name, rows] of Object.entries(ART.stamps)) {
    assert.ok(rows.every((r) => r.length === rows[0].length), `${name} is ragged`);
    // In a brow, "_" stands for whatever colour the face behind it has.
    for (const r of rows.join('')) if (r !== '.' && !(r === '_' && name.startsWith('brow'))) known(r, name);
  }
  for (const ramp of Object.values(ART.ramps)) ramp.forEach((r) => known(r, 'ramp'));
  for (const map of ['brighter', 'shadows']) for (const [from, to] of Object.entries(ART[map])) { known(from, map); known(to, map); }
  for (const [where, ops] of everyDrawing()) for (const op of ops) {
    if (op[0] === 's') { assert.ok(ART.stamps[op[1]], `${where}: no stamp ${op[1]}`); continue; }
    if (op[1] !== 'x') known(op[1], where);
    if (op[0] !== op[0].toLowerCase()) assert.ok(ART.ramps[op[1]], `${where}: ${op[1]} has no ramp`);
  }
  for (const m of Object.values(ART.moods)) {
    for (const s of [m.eyes === 'own' ? 'eyeDot' : m.eyes, `mouth_${m.mouth}`, ...(m.brow ? [`${m.brow}4`, `${m.brow}5`] : [])]) assert.ok(ART.stamps[s], s);
    for (const p of m.props) assert.ok(ART.props[p], p);
  }
  for (const p of Object.values(ART.poses)) assert.ok(ART.props[p], p);
  for (const e of Object.values(ART.parts.eyes)) assert.ok(ART.stamps[e.stamp], e.stamp);
});

test('the clothes a person can unlock all have art', () => {
  for (const w of WARDROBE) assert.ok(ART.wardrobe[w.id], w.id);
});

/** What touches the edge of the canvas: a part that got there may have lost something over it. */
const onEdge = (canvas) => canvas.flatMap((r, i) => (r && (i < SIZE || i >= SIZE * (SIZE - 1) || i % SIZE === 0 || i % SIZE === SIZE - 1) ? [`${r}@${i % SIZE},${Math.floor(i / SIZE)}`] : []));

test('nothing is cut off at the canvas edge: any part, clothes, tool or mood, on any body at any age', () => {
  for (const body of BODIES) for (const stage of AGES) {
    const whole = (what, l, o) => assert.deepStrictEqual(onEdge(draw(l, { stage, ...o })), [], `${what} on a ${stage} ${body}`);
    for (const [slot, parts] of Object.entries(ART.parts)) if (slot !== 'body') {
      for (const id of Object.keys(parts)) whole(`${slot} ${id}`, look({ body, [slot]: id }), {});
    }
    for (const head of Object.keys(ART.parts.head)) {
      for (const dressed of Object.keys(ART.wardrobe)) whole(`${dressed} over ${head}`, look({ body, head }), { dressed });
      if (stage === 'hatchling') whole(`its shell over ${head}`, look({ body, head }), { shell: true });
    }
    for (const beat of [0, 1]) {
      for (const mood of Object.keys(ART.moods)) for (const sign of [1, 12]) whole(mood, look({ body }), { mood, beat, sign });
      for (const pose of Object.keys(ART.poses)) whole(pose, look({ body }), { pose, beat });
      whole('a wave', look({ body }), { wave: true, beat });
    }
  }
});

/** Where the eyes and the mouth are on this buddy, bare. */
function faceOf(body, stage) {
  const bare = draw(look({ body }), { stage });
  const at = (role) => bare.flatMap((r, i) => (r === role ? [i] : []));
  return { bare, eyes: at('k'), mouth: at('m') };
}

test('nothing it wears or grows covers its eyes or its mouth', () => {
  for (const body of BODIES) for (const stage of AGES) {
    const { bare, eyes, mouth } = faceOf(body, stage);
    assert.ok(eyes.length >= 20, `two whole eyes on a ${stage} ${body}`);
    assert.ok(mouth.length >= 4, `a whole mouth on a ${stage} ${body}`);
    const clear = (what, canvas) => assert.deepStrictEqual([...eyes, ...mouth].filter((i) => canvas[i] !== bare[i]), [], `${what} on a ${stage} ${body}`);
    for (const slot of ['head', 'ears', 'tail', 'wings', 'pattern']) for (const id of Object.keys(ART.parts[slot])) clear(`${slot} ${id}`, draw(look({ body, [slot]: id }), { stage }));
    for (const head of Object.keys(ART.parts.head)) {
      for (const dressed of Object.keys(ART.wardrobe)) clear(`${dressed} over ${head}`, draw(look({ body, head }), { stage, dressed }));
      if (stage === 'hatchling') clear(`its shell over ${head}`, draw(look({ body, head }), { stage, shell: true }));
    }
  }
});

test('a helmet has all of its head in it: nothing that grows there is over it, or beside it', () => {
  for (const body of Object.keys(ART.parts.body)) for (const stage of ['hatchling', 'fledgling', 'grown', 'elder']) {
    const wearing = (head) => draw(look({ body, head }), { stage, outfit: 'helmet' });
    const plain = wearing('plain');
    for (const head of Object.keys(ART.parts.head)) assert.deepStrictEqual(wearing(head), plain, `${head} on ${body}, ${stage}`);
    assert.notDeepStrictEqual(plain, draw(look({ body, head: 'plain' }), { stage }));
  }
});

test('the sign with a server on it is seen beside anybody, held up or behind it, with all else it has there', () => {
  const edge = (cells) => cells.some((c, i) => c && (i < SIZE || i % SIZE === 0 || i % SIZE === SIZE - 1));
  for (const body of BODIES) for (const stage of AGES) for (const outfit of [null, 'helmet']) for (const [warns, pose, sign] of [['hand', 'idle', null], ['hand', 'huddled', null], ['back', 'waiting', 3], ['back', 'waiting', 12], ['back', 'hammering', null], ['back', 'reading', null]]) {
    const [plain, its] = [undefined, warns].map((w) => draw(look({ body }), { stage, outfit, pose, sign, warns: w }));
    const what = `${body}, ${stage}, ${outfit}, ${pose} ${sign || ''}`;
    const own = its.filter((c, i) => c !== plain[i]).length;
    assert.ok(own >= 24, `${what}: ${own} pixels of it`);
    // One behind it covers nothing of it but its tail.
    if (warns === 'back') {
      const tails = Object.keys(ART.parts.tail).map((tail) => draw(look({ body, tail }), { stage, outfit, pose, sign }));
      assert.ok(plain.every((c, i) => !c || c === its[i] || tails.some((other) => other[i] !== c)), what);
    }
    assert.ok(!edge(its) || edge(plain), `${what}: it is cut off`);
  }
});

test('a cross or a worried brow can be seen under anything on its head, over any eyes', () => {
  const light = (hex) => [1, 3, 5].reduce((sum, i, n) => {
    const v = parseInt(hex.slice(i, i + 2), 16) / 255;
    return sum + [0.2126, 0.7152, 0.0722][n] * (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
  }, 0.05);
  const palette = S.paletteOf(look());
  const differs = (a, b) => { const [x, y] = [light(palette[a]), light(palette[b])]; return Math.max(x, y) / Math.min(x, y) >= 2; };
  for (const mood of ['grumpy', 'anxious']) for (const body of BODIES) for (const head of Object.keys(ART.parts.head)) for (const eyes of Object.keys(ART.parts.eyes)) for (const stage of ['hatchling', 'grown']) {
    const l = look({ body, head, eyes });
    const { brow } = ART.moods[mood];
    const with_ = draw(l, { stage, mood });
    ART.moods[mood].brow = null;
    let without;
    try { without = draw(l, { stage, mood }); } finally { ART.moods[mood].brow = brow; }
    const seen = with_.filter((r, i) => r !== without[i] && r && without[i] && differs(r, without[i])).length;
    assert.ok(seen >= 3, `${mood} on a ${stage} ${body} with ${head} and ${eyes} eyes: ${seen} pixels`);
  }
});

test('a tool leaves it eyes to see with: most of each, or one whole eye behind a spyglass', () => {
  // One that hums or takes a nap has them closed.
  for (const body of BODIES) for (const stage of AGES) for (const pose of [...Object.keys(ART.poses).filter((p) => !ART.faces[p]), 'waiting']) for (const beat of [0, 1]) {
    const { eyes } = faceOf(body, stage);
    const canvas = draw(look({ body }), { stage, pose, mood: pose === 'waiting' ? 'waiting' : 'busy', beat, sign: 4 });
    const kept = [eyes.filter((i) => i % SIZE < SIZE / 2), eyes.filter((i) => i % SIZE >= SIZE / 2)].map((eye) => eye.filter((i) => canvas[i] === 'k').length / eye.length);
    const where = `${pose} ${beat} on a ${stage} ${body}: ${kept}`;
    if (pose === 'spyglass') assert.strictEqual(kept[1], 1, where);
    else assert.ok(Math.min(...kept) >= 0.75, where);
  }
});

test('its face stands out on every colouring, at every age', () => {
  const light = (hex) => [1, 3, 5].reduce((sum, i, n) => {
    const c = parseInt(hex.slice(i, i + 2), 16) / 255;
    return sum + [0.2126, 0.7152, 0.0722][n] * (c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
  }, 0);
  const contrast = (a, b) => (Math.max(light(a), light(b)) + 0.05) / (Math.min(light(a), light(b)) + 0.05);
  for (const palette of Object.keys(ART.palettes)) for (const stage of AGES) {
    const p = S.paletteOf(look({ palette }), stage);
    for (const ground of ['b', 'h', 'l']) {
      assert.ok(contrast(p.k, p[ground]) >= 3, `eyes on ${stage} ${palette} ${ground}`);
      assert.ok(contrast(p.m, p[ground]) >= 2.5, `mouth on ${stage} ${palette} ${ground}`);
    }
    assert.ok(contrast(p.o, p.b) >= 3, `brows on ${stage} ${palette}`);
    assert.ok(contrast(p.o, p.M) >= 3, `the number on the sign of a ${stage} ${palette}`);
  }
});

/** How far apart two colours are, light to dark (1 is the same). */
const apart = (a, b) => {
  const light = (hex) => [1, 3, 5].reduce((sum, i, n) => {
    const v = parseInt(hex.slice(i, i + 2), 16) / 255;
    return sum + [0.2126, 0.7152, 0.0722][n] * (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
  }, 0.05);
  return light(a) / light(b);
};
/** The pixels with nothing beside them on at least one side. */
const rimOf = (canvas) => canvas.flatMap((r, i) => {
  const x = i % SIZE;
  const open = x === 0 || x === SIZE - 1 || i < SIZE || i >= SIZE * (SIZE - 1) || [1, -1, SIZE, -SIZE].some((d) => canvas[i + d] === null);
  return r && open ? [i] : [];
});

test('nothing has an outline: its ink is for brows, cracks and the number on its sign', () => {
  const inked = (what, canvas) => assert.ok(!canvas.includes('o'), `${what} is drawn round`);
  for (const stage of AGES) {
    for (const [slot, parts] of Object.entries(ART.parts)) for (const id of Object.keys(parts)) inked(`${slot} ${id}`, draw(look({ [slot]: id }), { stage }));
    for (const dressed of Object.keys(ART.wardrobe)) inked(dressed, draw(look(), { stage, dressed }));
    for (const pose of Object.keys(ART.poses)) for (const beat of [0, 1]) inked(pose, draw(look(), { stage, pose, beat }));
    for (const [mood, m] of Object.entries(ART.moods)) if (!m.brow && !m.props.includes('sign')) for (const beat of [0, 1]) inked(mood, draw(look(), { stage, mood, beat }));
  }
  inked('its shell', draw(look(), { stage: 'hatchling', shell: true }));
  inked('an egg', S.eggRoles(look(), {}));
});

test('a part in front casts a shadow on the one behind, so two of one colour stay apart', () => {
  const cast = new Set(Object.values(ART.shadows));
  let met = 0;
  for (const body of BODIES) for (const stage of AGES) {
    // Every buddy has some tail, so its body is what stays the same whichever tail it has.
    const tails = Object.keys(ART.parts.tail).map((tail) => draw(look({ body, tail }), { stage }));
    const bare = tails[0].map((r, i) => (tails.every((c) => c[i] === r) ? r : null));
    for (const [slot, ids] of [['ears', ['round', 'long']], ['tail', ['curl', 'plume']], ['wings', ['nubs']]]) for (const id of ids) {
      const canvas = draw(look({ body, [slot]: id }), { stage });
      const part = canvas.flatMap((r, i) => (r && bare[i] === null ? [i] : []));
      const meets = part.filter((i) => [1, -1, SIZE, -SIZE].some((d) => 'hbs'.includes(bare[i + d] || '-') && bare[i + d] === canvas[i + d] && Math.abs(((i + d) % SIZE) - (i % SIZE)) <= 1));
      const flat = meets.filter((i) => !cast.has(canvas[i]));
      // Some ears grow out of an acorn's cup or a lantern's roof, and never touch its own colour.
      if (meets.length >= 3) met++;
      assert.ok(flat.length <= meets.length * 0.2, `${id} runs into a ${stage} ${body} at ${flat.map((i) => `${i % SIZE},${Math.floor(i / SIZE)}`).join(' ')}`);
    }
  }
  assert.ok(met >= 120, `only ${met} of 180 mixes touch at all`);
  for (const palette of Object.keys(ART.palettes)) for (const stage of AGES) {
    const p = S.paletteOf(look({ palette }), stage);
    for (const [from, to] of Object.entries(ART.shadows)) assert.ok(apart(p[from], p[to]) >= 1.08, `the shadow on ${from}, a ${stage} ${palette}: ${apart(p[from], p[to]).toFixed(2)}`);
  }
});

/** The backgrounds of both apps, dark and light: page, row and card (Theme.kt). */
const PAGES = ['#141615', '#1c1f1d', '#242826', '#f4f6f3', '#edf0ec', '#e6eae6'];
/** The least of its edge that stands out from any of them. */
const shows = (canvas, palette) => Math.min(...PAGES.map((page) => {
  const rim = rimOf(canvas);
  return rim.filter((i) => { const d = apart(palette[canvas[i]], page); return Math.max(d, 1 / d) >= 1.2; }).length / rim.length;
}));

test('it shows on a dark page and on a light one, whatever its colouring, and so does its egg', () => {
  for (const palette of Object.keys(ART.palettes)) {
    const l = look({ palette });
    for (const stage of AGES) assert.ok(shows(draw(l, { stage }), S.paletteOf(l, stage)) >= 0.95, `a ${stage} ${palette}`);
    // A pale shell melts into a light page on its lit side; its far side has to hold it.
    for (const lean of [-1, 0, 1]) assert.ok(shows(S.eggRoles(l, { lean }), S.paletteOf(l)) >= 0.5, `the egg of a ${palette}`);
  }
  for (let i = 0; i < 120; i++) {
    const g = G.genomeFromSeed(`on a page ${i}`);
    assert.ok(shows(draw(g, {}), S.paletteOf(g)) >= 0.45, `${i}: ${Object.values(g.parts).map((part) => part.id).join(' ')}`);
  }
  // The measure itself: the snow white first tried for frost would have been lost on a light page.
  const frost = look({ palette: 'frost' });
  assert.ok(shows(draw(frost, {}), { ...S.paletteOf(frost), b: '#dbe8f5', h: '#f6fbff', s: '#b0c6de' }) < 0.75);
});

test('it stands on the same ground at every age, and so does its egg', () => {
  const lowest = (canvas) => Math.floor(canvas.findLastIndex((r) => r) / SIZE);
  for (const body of BODIES) for (const [feet, p] of Object.entries(ART.parts.feet)) if (!p.ground) for (const stage of AGES) {
    assert.strictEqual(lowest(draw(look({ body, feet }), { stage })), 30, `${feet} on a ${stage} ${body}`);
  }
  for (const lean of [-1, 0, 1]) assert.strictEqual(lowest(S.eggRoles(look(), { lean })), 30);
});

test('it grows up: taller at each stage, with the same eyes, so a hatchling is the big-eyed one', () => {
  for (const body of BODIES) {
    const height = (stage) => { const c = draw(look({ body }), { stage }); return SIZE - Math.floor(c.findIndex((r) => r) / SIZE); };
    assert.ok(height('hatchling') < height('fledgling') && height('fledgling') < height('grown'), body);
    assert.strictEqual(faceOf(body, 'hatchling').eyes.length, faceOf(body, 'grown').eyes.length, body);
  }
});

test('an elder has weathered: its own colours fade, but not its ink or anything fixed', () => {
  const young = S.paletteOf(look({ palette: 'ember' }), 'grown');
  const old = S.paletteOf(look({ palette: 'ember' }), 'elder');
  for (const role of ['b', 's', 'h', 'l', 'a']) assert.notStrictEqual(old[role], young[role], role);
  for (const role of ['o', ...Object.keys(ART.fixed)]) assert.strictEqual(old[role], young[role], role);
});

test('ears match left and right, whatever they are', () => {
  for (const ears of Object.keys(ART.parts.ears)) for (const stage of AGES) {
    const c = draw(look({ ears }), { stage });
    const face = Math.floor(c.findIndex((r) => r === 'k') / SIZE);
    for (let y = 0; y < face; y++) for (let x = 0; x < SIZE / 2; x++) {
      assert.strictEqual(c[y * SIZE + x] === null, c[y * SIZE + SIZE - 1 - x] === null, `${ears} on a ${stage} at ${x},${y}`);
    }
  }
});

test('sharing drawn parts between pictures changes none of them', () => {
  const shared = S.newMemo();
  const g = G.genomeFromSeed('shared parts');
  const steps = [{}, { breath: true }, { step: 1 }, { step: 2 }, { tail: 1, ears: -1, wings: 1 }, { beat: 1 }, { tall: true }, { blink: true }, {}];
  for (const stage of AGES) for (const step of steps) {
    const o = { stage, mood: 'busy', pose: 'hammering', outfit: 'cloak', dressed: 'hat', ...step };
    assert.deepStrictEqual(S.roles(g, o, shared), S.roles(g, o), `${stage} ${JSON.stringify(step)}`);
  }
});

test('a buddy from another version still draws: an unknown part shows as the plainest of its kind', () => {
  const odd = look();
  for (const slot of Object.keys(odd.parts)) odd.parts[slot] = { id: 'from-the-future' };
  const plainest = look({ eyes: 'dot' });
  assert.deepStrictEqual(draw(odd, {}), draw(plainest, {}));
  assert.deepStrictEqual(S.paletteOf(odd), S.paletteOf(plainest));
  assert.deepStrictEqual(draw({ parts: {}, shimmer: false }, {}), draw(plainest, {}));
  assert.deepStrictEqual(draw(look(), { stage: 'ancient', mood: 'smug', pose: 'juggling', dressed: 'monocle' }), draw(look(), {}));
});

test('a shimmer lights the buddy up without changing its shape', () => {
  const plain = draw(look(), {});
  const changed = new Set();
  for (let gleam = 0; gleam < 72; gleam += 4) {
    const c = draw(look({}, true), { gleam });
    c.forEach((r, i) => {
      if (r === plain[i]) return;
      changed.add(i);
      assert.ok(r === ART.brighter[plain[i]] || r === 'w' || r === 'f', `${plain[i]} became ${r}`);
    });
  }
  assert.ok(changed.size > 100, 'the light crosses the whole buddy');
});

test('an egg shows only its buddy\'s colours and markings', () => {
  const egg = (over) => S.eggRoles(look(over), {});
  assert.deepStrictEqual(egg({ pattern: 'moss' }), egg({ pattern: 'moss', body: 'teacup', head: 'halo', ears: 'antlers', eyes: 'aurora', tail: 'comet', wings: 'moth', feet: 'cloud' }));
  const kinds = Object.keys(ART.parts.pattern).map((pattern) => egg({ pattern }).join());
  assert.strictEqual(new Set(kinds).size, kinds.length, 'every marking has an egg of its own');
  // Rocking moves it about; nothing falls off.
  const count = (lean) => S.eggRoles(look({ pattern: 'spots' }), { lean, crack: 3 }).filter(Boolean).length;
  assert.strictEqual(count(-1), count(0));
  assert.strictEqual(count(1), count(0));
  const cracked = [0, 1, 2, 3].map((crack) => S.eggRoles(look(), { crack }).filter((r) => r === 'o').length);
  assert.deepStrictEqual(cracked, [...cracked].sort((a, b) => a - b), 'cracks only spread');
  assert.strictEqual(new Set(cracked).size, 4);
});

test('a picture travels as 32 rows of 32 letters, all of them in the palette', () => {
  const g = G.genomeFromSeed('on its way');
  const rows = S.rows(S.roles(g, { mood: 'waiting', pose: 'waiting', sign: 3 }));
  assert.strictEqual(rows.length, SIZE);
  const palette = S.paletteOf(g);
  for (const r of rows) { assert.strictEqual(r.length, SIZE); for (const c of r) assert.ok(c === '.' || palette[c], c); }
});

test('nothing of it has the colour of what it stands on: no leaf and no moss looks like a hole, and nobody is lost in snow, fog or a storm', () => {
  const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
  const apart = (a, b) => Math.hypot(...rgb(a).map((v, i) => v - rgb(b)[i]));
  /** How much of a picture each colour is. */
  const shares = (cells) => {
    const all = cells.filter(Boolean);
    return [...new Set(all)].map((r) => [r, all.filter((x) => x === r).length / all.length]);
  };
  const memo = S.newMemo();
  const drawn = AGES.flatMap((stage) => Object.entries(ART.parts).flatMap(([slot, parts]) => Object.keys(parts)
    .map((id) => [`${slot} ${id}`, stage, shares(S.roles(look({ [slot]: id }), { stage }, memo))])));
  for (const pattern of Object.keys(ART.parts.pattern)) drawn.push([`with ${pattern}`, null, shares(S.eggRoles(look({ pattern }), {}))]);
  // Each of its lands from where to where, and what it walks on there: the colours of that, with how much of it each is.
  const lands = { home: [130, beyond(-30)], woods: [beyond(20), beyond(440)], mountains: [beyond(500), beyond(980)], sea: [beyond(1_050), LAND.wide - 85] };
  for (const season of land.SEASONS) for (const night of [false, true]) for (const weather of [null, ...land.WEATHERS]) for (const [where, [from, to]] of Object.entries(lands)) {
    const s = new Scene(to - from, 40, { season, night, weather, left: from, top: TURF + 6 });
    s.spread('land', (x) => x);
    const many = new Map();
    for (const c of s.cells) many.set(c, (many.get(c) || 0) + 1);
    const ground = [...many].map(([c, n]) => [`#${c.toString(16).padStart(6, '0')}`, n / s.cells.length]);
    // On snow by day a pale shell is told from it by the shade on its far side.
    const pale = !night && (season === 'winter' || (season === 'bare' && where === 'mountains'));
    const known = new Map();
    const gone = (c) => { if (!known.has(c)) known.set(c, ground.reduce((sum, [g, share]) => (apart(c, g) < (pale ? 14 : 28) ? sum + share : sum), 0)); return known.get(c); };
    for (const palette of Object.keys(ART.palettes)) for (const [what, stage, of] of drawn) {
      const colours = S.paletteOf(look({ palette }), stage);
      const lost = of.reduce((sum, [r, share]) => sum + share * gone(colours[r]), 0);
      // One thing it has may be like the ground here or there, but not where and when it is seen most.
      const most = where !== 'home' || weather || stage === 'elder' || stage === 'hatchling' ? 0.25 : 0.15;
      assert.ok(lost < most, `${stage || 'an egg'} ${what}, ${palette}, ${where}, in ${season}${night ? ' by night' : ''}${weather ? `, ${weather}` : ''}: ${Math.round(lost * 100)} % of it`);
    }
  }
});
