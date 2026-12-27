'use strict';
/**
 * The four places the buddy travels to and fro between, each in every season: what is behind the meadow, and the meadow itself.
 * What moves in them (the sails of the mill, clouds, boats) is not in the picture.
 */
const K = require('./kit');
const { R, NIGHT_SKY, mix, mod, at, rough, tone, dots, bands, finer, leaves, tufts } = K;

/** How near something is (kit.js): the sky, what is far off, what is behind the meadow, and the meadow. */
const [SKY, FAR, BEHIND, HERE] = [1, 2, 3, 4];
const TURF = 210;
const SNOW = ['#7f9bc2', '#a3bbd8', '#c3d5e7', '#deeaf3', '#f0f6fa', '#ffffff'];
const FROST = ['#6f8bad', '#8fa9c4', '#b1c8da', '#d0e0eb', '#e8f1f6', '#ffffff'];

/** What is strewn over a land, its flowers, blades and stars, is strewn anew over each stretch of so many columns: a longer one has more of them. */
const STRETCH = 880;
/** Tells [one] of each of these: which it is, and in which column. So [many] are in a stretch, and [s] says where. */
function strewn(a, many, s, one) { for (let n = 0; n * STRETCH < a.wide; n++) for (let i = 0; i < many; i++) { const k = i + n * 10_000; one(k, (n + at(k, 1, s)) * STRETCH); } }

/** The sky by day in each season, from high up to where it meets the land. */
const SKIES = {
  spring: ['#74bbe8', '#8dcaed', '#a9d9f0', '#c6e7f1', '#e0f0ea', '#f8f3dc'],
  summer: ['#5cabe4', '#79bfea', '#99d0ee', '#bae1f0', '#d9ede8', '#f7f2d6'],
  autumn: ['#7fafd6', '#99c0dc', '#b4d0df', '#d0dedd', '#ebe4cf', '#fbe5bd'],
  winter: ['#8fb4d6', '#a6c4df', '#bdd3e6', '#d2e1ec', '#e5edf1', '#f6f3ec'],
  // Winter without snow: what is brown is brown, and there is no leaf on the trees.
  bare: ['#93b0c6', '#a9c0d0', '#c0d0d8', '#d5dedd', '#e8e6da', '#f6ead2'],
};

/** It with its [sun] by day, and with its stars by night. The moon is not in it: that is another one from night to night (heaven.js). */
function sky(a, { to = TURF, day = SKIES.summer, night = NIGHT_SKY, stars = 130, sun = [512, 122] } = {}) {
  const at4 = (coarse) => { const ramp = finer(coarse); return (x, y) => bands(ramp, (y / to) * (ramp.length - 1), x, y); };
  a.layer = SKY;
  a.rect(0, 0, a.wide, to, at4(day), at4(night));
  a.shining = true;
  strewn(a, stars, 5, (i, column) => { const [x, y] = [Math.floor(column), Math.floor(at(i, 2, 5) ** 1.4 * (to - 40))]; a.set(x, y, a.get(x, y), at(i, 3, 5) < 0.25 ? '#fff4c2' : '#9fb0d8'); if (at(i, 4, 5) < 0.08) for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) a.set(x + dx, y + dy, a.get(x + dx, y + dy), '#5d6da6'); });
  if (sun) {
    const [x, y] = sun;
    // By night there is the sky as it is, with whatever star is there.
    const asItIs = (px, py) => a.dark.get(py * a.wide + px);
    for (const [r, k] of [[21, 0.22], [15, 0.4], [11, 0.75]]) a.fill(x - r, y - r, x + r, y + r, (px, py) => Math.hypot(px + 0.5 - x, py + 0.5 - y) < r, (px, py) => mix(a.get(px, py), '#fff6c9', k), asItIs);
    a.disc(x, y, 8.4, 8.4, '#fffbe6', asItIs);
  }
  a.shining = false;
}

/** Whatever is under the line [top](x), in the colour [c] says for each place and how far it is under that line. */
function under(a, top, c, foot = TURF, from = 0, to = a.wide) { for (let x = from; x < to; x++) { const y0 = Math.round(top(x)); for (let y = y0; y < foot; y++) a.set(x, y, c(x, y, y - y0)); } }
/** Woods along a line, far off: balls of leaves with a little light on them. */
function woods(a, top, colours, { every = 6, r = 4, s = 1, much = 1, from = 0, to = a.wide } = {}) {
  for (let x = from; x < to; x += every * (0.6 + at(x, 0, s) * 0.8)) {
    if (at(Math.floor(x / 60), 1, s) > much) continue;
    const q = r * (0.7 + at(x, 2, s) * 0.7); const y = top(x) - q * 0.4;
    const c = typeof colours === 'function' ? colours(x) : colours;
    a.disc(x, y, q, q * 0.95, (px, py) => (py > y + q * 0.2 ? c[0] : py < y - q * 0.25 && px < x + q * 0.3 ? c[2] : c[1]));
  }
}
/** One fir: its boughs in tiers, light on the left of each. With [snow] on them in winter. */
function fir(a, x, foot, h, ramp, { t = 2, snow = 0, wide = 0.27, s = 1 } = {}) {
  if (h > 15) a.rect(x - 1, foot - 2, 2, 3, R.bark[1]);
  const tier = h > 18 ? 5 : 4;
  for (let i = 0; i < h; i++) {
    const u = i % tier; const half = Math.max(0, (i / h) * h * wide * 0.72 + (u / tier) * h * wide * 0.42 + (at(i, x, s) - 0.5) * 1.2);
    for (let d = -Math.round(half); d <= Math.round(half); d++) {
      const edge = Math.abs(d) >= Math.round(half);
      let k = t + (d < -half * 0.2 ? 0.9 : d > half * 0.35 ? -0.9 : 0) + (u === tier - 1 ? -0.7 : u === 0 ? 0.3 : 0) + (edge ? -0.3 : 0);
      if (snow && (u >= tier - 2 ? at(x + d, i, 6) < snow * 0.9 && d < half * 0.6 : d < 0 && at(x + d, i, 7) < snow * 0.35)) { a.set(x + d, foot - h + i, d < half * 0.1 ? SNOW[5] : SNOW[3]); continue; }
      a.set(x + d, foot - h + i, tone(ramp, k));
    }
  }
}
function firs(a, top, ramp, { every = 7, high = 14, s = 1, much = 1, t = 2, snow = 0, some = null } = {}) {
  for (let x = 0; x < a.wide; x += every * (0.5 + at(x, 0, s))) {
    if (at(Math.floor(x / 44), 1, s) > much) continue;
    fir(a, Math.round(x), Math.round(top(x)) + 2, Math.round(high * (0.6 + at(x, 2, s) * 0.6)), some && at(x, 3, s) < 0.3 ? some : ramp, { t, snow, s });
  }
}

/** The meadow: light and shade lie on it in patches, and their edges are blades of grass. */
function meadow(a, ramp, { s = 1, t = 3, much = 2.1, edge = 5, from = TURF, also = null, blades = null, few = 1, rise = () => 0 } = {}) {
  a.layer = HERE;
  const patch = (x, y) => {
    const row = Math.floor(y / 2); const col = Math.floor((x + mod(row, 2) * 2 + at(0, row, s) * 3) / 4);
    const [mx, my] = [col * 4 + 2, row * 2 + 1];
    return t + (rough(mx / 64, (my - from) / 12, s) - 0.5) * much + (at(col, row, s + 2) - 0.5) * 0.42 - ((y - from) / 90) * 0.5;
  };
  // Where it rises, the side of that which looks to the light has more of it.
  const lit = (x, y) => (rise(x - 4) || rise(x + 4) ? (rise(x + 4) - rise(x - 4)) * 0.16 * Math.max(0, 1 - (y - from) / 14) : 0);
  under(a, (x) => from - rise(x), (x, y, d) => (also && also(x, y)) || tone(ramp, Math.max(1, Math.min(4, patch(x, y) + lit(x, y))) + (d ? 0 : 0.8)), a.tall);
  // Blades where it is lighter than what is before it.
  const own = blades || ramp;
  strewn(a, ((STRETCH * (a.tall - from)) / 90) * few, s + 5, (i, column) => {
    const [x, y] = [Math.floor(column), from + 4 + Math.floor(at(i, 2, s + 5) * (a.tall - from - 5))];
    if (also && also(x, y)) return;
    const k = blades ? 2.4 : patch(x, y);
    const c = tone(own, k + 1.1); const d = tone(own, k - 1.1);
    a.set(x, y, d); a.set(x, y - 1, c); a.set(x + 2, y, d); a.set(x + 2, y - 1, c); a.set(x + 2, y - 2, c); a.set(x + 4, y, d); a.set(x + 1, y, d);
    if (at(i, 3, s) < 0.4) a.set(x - 1, y - 2, c);
  });
  tufts(a, 0, a.wide, (x) => from - Math.round(rise(x)), own, { s: s + 8, high: edge, much: 0.42 * few, t: blades ? 2 : t - 0.4 });
}
/** Flowers in groups: each [kind] of them one that paints itself at a place. */
function flowers(a, kinds, { many = 26, s = 1, from = TURF + 6, to = 262, free = () => true, wide = 21 } = {}) {
  strewn(a, many, s, (g, gx) => {
    const gy = from + at(g, 2, s) * (to - from);
    const kind = kinds[Math.floor(at(g, 3, s) * kinds.length)];
    const n = 4 + Math.floor(at(g, 4, s) * 8);
    const some = Array.from({ length: n }, (_, i) => { const w = at(g, i, s + 1) * Math.PI * 2; const d = Math.sqrt(at(g, i, s + 2)); return [Math.round(gx + Math.cos(w) * d * wide), Math.round(gy + Math.sin(w) * d * 6)]; }).sort((p, q) => p[1] - q[1]);
    for (const [x, y] of some) if (y > from && y < a.tall - 2 && free(x, y)) kind(a, x, y, at(x, y, s));
  });
}
const GREEN = '#3d7a4a';
const stem = (a, x, y, h, c = GREEN) => { for (let i = 0; i < h; i++) a.set(x, y - i, c); };
const daisy = (a, x, y) => { stem(a, x, y, 2); for (const [dx, dy] of [[-1, -3], [1, -3], [0, -4], [0, -2]]) a.set(x + dx, y + dy, '#fffdf2'); a.set(x, y - 3, '#f2b63d'); };
const dot = (light, dark) => (a, x, y) => { stem(a, x, y, 2); a.set(x, y - 3, light); a.set(x + 1, y - 3, dark); a.set(x, y - 4, light); a.set(x - 1, y - 3, dark); };
const bell = (light, dark) => (a, x, y, n) => { const h = 4 + Math.floor(n * 3); stem(a, x, y, h); for (let i = 2; i < h + 1; i += 1) a.set(x + (i % 2 ? 1 : -1), y - i, i % 3 ? light : dark); a.set(x, y - h, light); };
const poppy = (a, x, y) => { stem(a, x, y, 3); a.rect(x - 1, y - 5, 3, 2, '#e8543f'); a.set(x - 1, y - 5, '#ff8c66'); a.set(x, y - 4, '#6b2338'); };
const tulip = (light, dark) => (a, x, y) => { stem(a, x, y, 3); a.set(x + 1, y - 1, GREEN); a.rect(x - 1, y - 5, 3, 2, light); a.set(x - 1, y - 6, light); a.set(x + 1, y - 6, light); a.set(x + 1, y - 4, dark); a.set(x, y - 4, dark); };
const crocus = (light, dark) => (a, x, y) => { a.set(x, y, '#dff0e0'); a.set(x - 1, y - 1, dark); a.set(x, y - 1, light); a.set(x + 1, y - 1, dark); a.set(x - 1, y - 2, light); a.set(x, y - 2, '#ffd76a'); a.set(x + 1, y - 2, light); };
/** A leaf that has fallen. */
const fallen = (...colours) => (a, x, y, n) => { const c = colours[Math.floor(n * colours.length)]; a.set(x, y, c); a.set(x + 1, y, mix(c, '#5a2c2a', 0.3)); if (n > 0.5) a.set(x, y - 1, c); };
const straws = (a, x, y, n) => { const c = R.thatch; a.set(x, y, c[2]); a.set(x, y - 1, c[3]); a.set(x - 1, y - 2, c[4]); a.set(x + 1, y - 2, c[4]); if (n > 0.4) a.set(x + 2, y - 3, c[4]); };

/** So far along the garden is trodden: from the buddy's own house to the last one. */
const trodden = (x) => TURF + 9 + 2 * Math.sin(x / 31);
const onPath = (x, y, half = 5, way = trodden) => Math.abs(y - way(x)) < half;
/** From 0 at [a] to 1 at [b], and slowly at both ends. */
const gently = (x, a, b) => { const t = Math.max(0, Math.min(1, (x - a) / (b - a))); return t * t * (3 - 2 * t); };
/** Beyond the last of the houses the hills rise a little, and there is room for a bed (builds.js): the way goes round that and what stands beside it, below them. */
const rise = (x) => 12 * gently(x, 742, 774) * gently(x, 910, 876);
const roundIt = (x) => trodden(x) + (TURF + 20 - trodden(x)) * gently(x, 744, 770) * gently(x, 1000, 966);
/** A stone with moss on it, or snow. */
function stone(a, x, y, w, h, on, foot) {
  a.disc(x + 2, y, w + 2, 2, foot);
  a.fill(x - w, y - h * 1.2, x + w, y, (px, py) => ((px + 0.5 - x) / w) ** 2 + ((py + 0.5 - y) / h) ** 2 < 1 + (at(Math.floor(px / 3), Math.floor(py / 3), 6) - 0.5) * 0.3, (px, py) => { const k = 3.4 - ((px - x) / w) * 1.3 - ((py - y + h) / h) * 1.7; return py < y - h * 0.72 && at(Math.floor(px / 2), 0, 5) > 0.3 ? on : tone(R.rock, k + (at(Math.floor(px / 4), Math.floor(py / 3), 2) - 0.5)); });
}

// ---- rolling hills -------------------------------------------------------------------------------------------------

const HILLS = {
  spring: { far: ['#8bbcd1', '#95c5d4', '#a1ced7', '#aed7d9', '#bcdfdb'], next: ['#84c49a', '#90cd9e', '#9dd6a3', '#abdea9', '#bae6b0'], wood: (x) => (at(Math.floor(x / 9), 4, 2) < 0.45 ? ['#c98aa4', '#eeb1c2', '#ffd9de'] : ['#69ad8f', '#82c29a', '#a5d8a8']), near: (x) => (at(Math.floor(x / 11), 5, 2) < 0.4 ? ['#c77f9b', '#efa9bd', '#ffd6db'] : ['#4c9660', '#68ae66', '#93cd79']),
    fields: [['#86cc72', '#99d87b'], ['#ecdc6a', '#f5e98b'], ['#74bd68', '#84ca70'], ['#b5dc78', '#c4e688'], ['#9cd673', '#acdf80']], hedge: '#5a9f62', top: '#c6ea96', grass: ['#3d7d52', '#549a55', '#70b45c', '#8ecb66', '#b0dd7b', '#d3ee9e'], blooms: [tulip('#ff8fa3', '#d9597a'), tulip('#ffd76a', '#e0a23c'), daisy, daisy, dot('#ffe06a', '#e9ad35')], many: 40 },
  summer: { far: ['#8bb8cf', '#93bfd1', '#9cc6d4', '#a6cdd6', '#b1d5d8'], next: ['#7cb899', '#85bf9c', '#8ec6a0', '#99cda3', '#a5d5a6'], wood: ['#5d9b90', '#71ae98', '#8ec3a3'], near: ['#3f7f5a', '#549660', '#79b56c'],
    fields: [['#79bd6c', '#8bcb74'], ['#d9cf7c', '#e9e094'], ['#68ab63', '#77b96b'], ['#a7cd70', '#b8da7e'], ['#8fc56c', '#9fd278']], hedge: '#4f8f5e', top: '#b7dc8c', grass: R.grass, blooms: [daisy, daisy, poppy, bell('#a88be0', '#7a5fc0'), dot('#ffe06a', '#e9ad35')], many: 34 },
  autumn: { far: ['#93a9c0', '#a0b3c3', '#aebdc6', '#bfc9c8', '#d0d4c9'], next: ['#a4a986', '#b2b489', '#c0bf8d', '#cecb94', '#dcd69e'], wood: (x) => [['#a3654f', '#c4805a', '#dfa06a'], ['#a8804a', '#cba258', '#e6c372'], ['#8a5048', '#ad6550', '#cc845e']][Math.floor(at(Math.floor(x / 8), 4, 2) * 3)], near: (x) => [['#96483b', '#c0643f', '#e08a4c'], ['#a06f34', '#cf9a41', '#eec35c'], ['#7a3a3a', '#a44a40', '#ca6a4c']][Math.floor(at(Math.floor(x / 9), 5, 2) * 3)],
    fields: [['#c7a35f', '#d5b470'], ['#a5835a', '#b39367'], ['#a3b062', '#b1bd6e'], ['#dcc06f', '#e7cf85'], ['#b98f58', '#c69e67']], hedge: '#8a6a45', top: '#ddd28c', grass: ['#4d6a45', '#69854b', '#8a9d52', '#a9b45e', '#c6c874', '#e2de9a'], blooms: [fallen('#e08a3c', '#c8553c', '#eebb55'), fallen('#e08a3c', '#c8553c', '#eebb55'), dot('#d98ad0', '#a85fae'), straws], many: 46 },
  bare: { far: ['#94a7b6', '#a1b2be', '#aebcc5', '#bdc8cc', '#ccd3d1'], next: ['#9a9d86', '#a7a98e', '#b3b497', '#c0bfa1', '#ccc9ac'], wood: ['#7d6d69', '#96847d', '#ad9b91'], near: ['#68554f', '#836d64', '#a0897c'],
    fields: [['#b8a27c', '#c4af88'], ['#93806a', '#a08c74'], ['#a5a87b', '#b1b386'], ['#c6b98f', '#d0c49c'], ['#a08e6c', '#ad9a77']], hedge: '#7a685c', top: '#cbc49f', grass: ['#4d5b49', '#667257', '#828962', '#9c9e6e', '#b7b384', '#d2cb9f'], blades: R.thatch, blooms: [straws, straws, fallen('#8d6249', '#73503f', '#a97e58')], many: 20 },
  winter: { far: ['#a3bdd8', '#b3cbe0', '#c4d8e8', '#d6e5ef', '#e7f0f5'], next: ['#bcd1e4', '#c9dbea', '#d6e4ef', '#e3edf4', '#f0f6f9'], wood: ['#8da6bf', '#a9bfd2', '#d3e1ea'], near: ['#6c87a4', '#93acc3', '#e4edf3'],
    fields: [['#dce8f1', '#e5eef5'], ['#d0dfec', '#dae6f0'], ['#e4edf4', '#edf4f8'], ['#cbdbe9', '#d5e2ed'], ['#e0eaf2', '#e9f1f6']], hedge: '#93a9bf', top: '#f6fafc', grass: SNOW, blades: R.thatch, blooms: [straws], many: 12 },
};
const MILL = [452, 0];
const nearHill = (x) => 194 - 6 * Math.sin(x / 35 + 4.2) - 2 * Math.sin(x / 12);
MILL[1] = Math.round(nearHill(MILL[0]));

function hills(a, season = 'summer') {
  const P = HILLS[season]; const cold = season === 'winter';
  sky(a, { day: SKIES[season], sun: [348, cold ? 118 : 112] });
  a.layer = FAR;
  const far = (x) => 172 - 9 * Math.sin(x / 52 + 0.6) - 4 * Math.sin(x / 19);
  under(a, far, (x, y, d) => bands(P.far, 3.4 - d / 8 + (rough(x / 34, y / 9, 3) - 0.5) * 1.6, x, y));
  const next = (x) => 184 - 8 * Math.sin(x / 41 + 2.4) - 3 * Math.sin(x / 13 + 1);
  woods(a, next, P.wood, { r: 3.4, s: 4, much: 0.7 });
  // The shade of a cloud lies on them here and there.
  const cloudy = (x, y) => rough(x / 46, y / 10, 31) > 0.62;
  under(a, next, (x, y, d) => bands(P.next, 3.6 - d / 6 + (rough(x / 30, y / 8, 6) - 0.5) * 2 - (cloudy(x, y) ? 1 : 0), x, y));
  // A village in the distance, with its church.
  const [vx, vy] = [574, Math.round(next(574)) + 3];
  const cot = (x, y, w, c) => { a.rect(x, y - 3, w, 4, cold ? '#e9e4dc' : '#f3ead9'); a.rect(x + w - 2, y - 3, 2, 4, '#cfc3b8'); for (let i = 0; i < 3; i++) a.rect(x - 1 + i, y - 4 - i, w + 2 - i * 2, 1, cold ? SNOW[4 - i % 2] : i ? c : mix(c, '#5a2c39', 0.3)); a.set(x + 2, y - 2, '#5a6a80', '#ffd67a'); };
  cot(vx - 20, vy + 1, 8, '#b9634f'); cot(vx - 9, vy + 3, 9, '#a5574c'); cot(vx + 8, vy + 1, 8, '#c0705a'); cot(vx + 18, vy + 3, 7, '#a5574c');
  a.rect(vx + 1, vy - 10, 5, 12, (x) => (x < vx + 4 ? '#f6eedf' : '#cdbfb4')); for (let i = 0; i < 9; i++) a.rect(vx + 1 + Math.ceil(i / 3.6), vy - 11 - i, Math.max(1, 5 - 2 * Math.ceil(i / 3.6)), 1, (x) => (x < vx + 4 ? '#6f8fae' : '#4f6c8e')); a.set(vx + 3, vy - 8, '#5a6a80', '#ffd67a');
  woods(a, (x) => next(x) + 3, P.wood, { r: 2.4, s: 14, from: vx - 34, to: vx - 22, every: 5 }); woods(a, (x) => next(x) + 3, P.wood, { r: 2.4, s: 15, from: vx + 27, to: vx + 40, every: 5 });
  a.layer = BEHIND;
  // Fields, each worked in its own direction, and a way through them up to the mill.
  under(a, nearHill, (x, y, d) => {
    const field = Math.floor((x + d * 1.6) / 36); const u = mod(x + d * 1.6, 36);
    const kind = P.fields[Math.floor(at(field, 0, 8) * P.fields.length)];
    const way = MILL[0] + 7 + (d - 6) * 1.5 + Math.sin(d / 3.4) * 5;
    if (d > 3 && Math.abs(x - way) < 0.9 + d * 0.07) return cold ? '#c9d8e6' : '#ead9ae';
    if (u < 1.5 && d > 1) return P.hedge;
    if (d === 0) return P.top;
    return kind[mod(Math.floor((x * (at(field, 1, 8) < 0.5 ? 1 : -1) + d * 2.4) / 3), 2)];
  });
  woods(a, nearHill, P.near, { r: 3.6, s: 9, much: 0.42, every: 7 });
  // Sheep, where the grass is for them.
  for (const [x, y] of [[212, 5], [221, 8], [231, 6], [640, 6], [650, 9], [663, 5]]) { const g = Math.round(nearHill(x)) + y; a.rect(x - 2, g - 2, 5, 3, '#fffaf0'); a.set(x - 2, g - 2, '#e6ddd6'); a.rect(x + 3, g - 2, 1, 2, '#4a3f4c'); a.set(x - 1, g + 1, '#4a3f4c'); a.set(x + 2, g + 1, '#4a3f4c'); }
  const [mx, my] = MILL;
  a.poly([[mx - 5, my + 4], [mx - 3.4, my - 13], [mx + 3.4, my - 13], [mx + 5, my + 4]], (x) => (x < mx - 1 ? '#fdf6e4' : x < mx + 2 ? '#e8d9c4' : '#c3b0ab'));
  a.poly([[mx - 5, my - 12], [mx, my - 19], [mx + 5, my - 12]], (x) => (cold ? (x < mx ? SNOW[5] : SNOW[2]) : x < mx ? '#c56a55' : '#93463f'));
  a.rect(mx - 1, my - 5, 2, 3, '#5a4650', '#ffd67a');
  // Stooks in autumn.
  if (season === 'autumn') for (const x of [286, 298, 380, 548, 560, 716]) { const g = Math.round(nearHill(x)) + 9; a.poly([[x - 4, g + 1], [x, g - 7], [x + 4, g + 1]], (px) => tone(R.thatch, px < x ? 4 : 2.4)); a.rect(x - 2, g - 3, 4, 1, R.thatch[1]); }
  meadow(a, P.grass, { s: 2, blades: P.blades, few: cold ? 0.35 : 1, rise });
  // A fence along it, open where it is gone through, and closed from the last house on.
  const open = (x) => x < 780 && mod(Math.floor(x / 130), 3) === 1;
  for (let x = 6; x < a.wide; x += 11) { if (open(x)) continue; const g = TURF + 1 - Math.round(rise(x + 5)); a.rect(x, g - 8, 2, 9, (px) => (px === x ? '#d9b98d' : '#a07a58')); a.set(x, g - 9, cold ? SNOW[5] : '#e9d0a6'); a.set(x + 1, g - 9, cold ? SNOW[4] : '#c49d74'); if (!open(x + 11)) for (const dy of [-6, -3]) a.rect(x + 2, g + dy, 9, 1, dy < -4 ? '#cfa97e' : '#b08a63'); }
  flowers(a, P.blooms, { s: 3, many: P.many, free: (x, y) => !onPath(x, y, 6, roundIt) });
}

// ---- by the sea ----------------------------------------------------------------------------------------------------

const LEVEL = 180;
const COAST = {
  spring: { sky: ['#6bb6ea', '#86c6ee', '#a4d6f1', '#c2e4f2', '#ddf0ec', '#f6f5e0'], sea: R.sea, far: ['#7fb5b5', '#95c9b5', '#b0dcb9'], grass: ['#3f8562', '#56a36c', '#74bb74', '#93cf7f', '#b7e192', '#daf0b2'], blooms: [dot('#ffa9c0', '#e0708f'), dot('#ffa9c0', '#e0708f'), daisy, dot('#ffe06a', '#e9ad35')], many: 34 },
  summer: { sky: ['#58abe6', '#74bdec', '#94cff0', '#b5e0f2', '#d4eeef', '#f3f6e2'], sea: R.sea, far: ['#7fb0bd', '#92c3bd', '#a9d5c1'], grass: ['#3b7a63', '#4f9670', '#69ae78', '#87c383', '#aad694', '#d2eab0'], blooms: [dot('#ffa9c0', '#e0708f'), dot('#ffa9c0', '#e0708f'), daisy, bell('#8fb6f0', '#5d82cc')], many: 24 },
  autumn: { sky: ['#7b9fc4', '#93b1cd', '#adc3d3', '#c9d4d3', '#e5dcc6', '#f8debb'], sea: ['#24506f', '#33688a', '#4b87a2', '#71a7b5', '#9fc7c6', '#dcebdf'], far: ['#94a3ab', '#aab3aa', '#c3c4ab'], grass: ['#55684f', '#728458', '#949c62', '#b3b36f', '#cfca85', '#e8e0a8'], blooms: [straws, straws, dot('#d98ad0', '#a85fae')], many: 34 },
  bare: { sky: ['#8aaac2', '#a0bacc', '#b8cad4', '#d0dad9', '#e6e4d8', '#f5ead4'], sea: ['#2b4a63', '#3d6079', '#577d92', '#7ea0ad', '#adc5c8', '#e2ebe4'], far: ['#97a5ac', '#aab3ae', '#bfc3b3'], grass: ['#56604b', '#6f7657', '#8d8f66', '#aba578', '#c8bf92', '#e2d9b2'], blades: R.thatch, blooms: [straws, straws, straws], many: 34 },
  winter: { sky: ['#8fb0cf', '#a5c0d9', '#bccfe1', '#d1dee8', '#e3eaee', '#f4f1ea'], sea: ['#33567c', '#466f94', '#628eac', '#88b0c4', '#b2cfd9', '#e6f1f1'], far: ['#a9bfd2', '#c3d4e1', '#e2ebf1'], grass: SNOW, blades: R.thatch, blooms: [straws, straws], many: 26 },
};
const LIGHT = [449, LEVEL + 3];

function coast(a, season = 'summer') {
  const P = COAST[season]; const cold = season === 'winter';
  sky(a, { to: LEVEL, day: P.sky, sun: [548, cold ? 132 : 122] });
  a.layer = FAR;
  a.rect(0, LEVEL, a.wide, TURF - LEVEL, (x, y) => {
    const d = (y - LEVEL) / (TURF - LEVEL);
    const wave = at(Math.floor((x + mod(y, 3) * 5) / 9), y, 4);
    return dots(P.sea, 3.6 - d * 2.4 + (wave > 0.86 ? 1.4 : wave < 0.12 ? -0.6 : 0), x, y, 0.5);
  });
  a.rect(0, LEVEL, a.wide, 1, mix(P.sea[5], P.sky[4], 0.4));
  // The way of the sun on it.
  a.shining = true;
  for (let y = LEVEL + 1; y < TURF - 8; y++) for (let x = 548 - 9 - (y - LEVEL); x < 548 + 9 + (y - LEVEL); x++) if (at(Math.floor(x / 3), y, 6) > 0.66) a.set(x, y, '#e9f8ee', a.dark.get(y * a.wide + x) || K.moonlit(a.get(x, y)));
  a.shining = false;
  const isle = (cx, half, high, c) => a.fill(cx - half, LEVEL - high - 2, cx + half, LEVEL, (x, y) => y >= LEVEL - high * (1 - ((x - cx) / half) ** 2) - 2 * Math.sin(x / 5), (x, y) => (y > LEVEL - 2 ? c[0] : x < cx - half * 0.2 ? c[2] : c[1]));
  isle(238, 44, 9, P.far);
  // White cliffs, one behind the other.
  const cliffs = (x0, x1, high, d, s) => a.fill(Math.min(x0, x1), LEVEL - high - 5, Math.max(x0, x1), LEVEL + 3, (x, y) => { const u = (x - x0) / (x1 - x0); return y >= LEVEL + 3 - (high + 3) * Math.min(1, (1 - u) * 5) ** 0.7 - rough(x / 11, 1, s) * 5 * (u < 0.8 ? 1 : 0); }, (x, y) => {
    const u = (x - x0) / (x1 - x0); const top = LEVEL + 3 - (high + 3) * Math.min(1, (1 - u) * 5) ** 0.7 - rough(x / 11, 1, s) * 5 * (u < 0.8 ? 1 : 0);
    if (y < top + 3.5) return cold ? SNOW[y < top + 1.5 ? 5 : 3] : tone(P.grass, y < top + 1.5 ? 4 : 2.6);
    const k = rough(x / 3.2, y / 13, s + 2); return ['#a9adc0', '#c6c6cc', '#e2ded6', '#f6f1e4'][Math.max(0, Math.min(3, Math.floor(k * 5.4 - 0.7 - (y > LEVEL ? 1 : 0) + (d > 0 ? 0.3 : -0.2))))];
  });
  cliffs(880, 690, 24, 1, 3); cliffs(880, 748, 34, 1, 8);
  for (let x = 688; x < a.wide; x++) if (at(x, 0, 12) > 0.35) a.set(x, LEVEL + 3 + (at(x, 1, 12) > 0.6 ? 1 : 0), P.sea[5]);
  // A rock with a lighthouse on it.
  const [lx, ly] = LIGHT;
  a.fill(lx - 26, ly - 14, lx + 28, ly + 2, (x, y) => y > ly - 11 * (1 - Math.abs((x - lx) / 26) ** 2.2) - rough(x / 5, 0, 7) * 4, (x, y) => { const k = rough(x / 5, y / 4, 8) * 3 + (x < lx ? 1.6 : 0.4); return y < ly - 9 ? (cold ? SNOW[4] : tone(P.grass, 3)) : tone(R.rock, k); });
  a.rect(lx - 28, ly + 1, 58, 1, '#eafaf4');
  a.rect(lx + 6, ly - 15, 11, 6, (x) => (x < lx + 13 ? '#fffaf0' : '#d6cdd0')); for (let i = 0; i < 4; i++) a.rect(lx + 5 + i, ly - 16 - i, 13 - i * 2, 1, cold ? SNOW[5] : i ? '#c05a4c' : '#93423f'); a.rect(lx + 9, ly - 13, 2, 2, '#5a6a80', '#ffd67a');
  a.poly([[lx - 5, ly - 9], [lx - 3, ly - 39], [lx + 3, ly - 39], [lx + 5, ly - 9]], (x, y) => { const red = mod(Math.floor((y - ly) / 6), 2); return red ? (x < lx - 1 ? '#ef7059' : x < lx + 2 ? '#d9523f' : '#a83c3c') : x < lx - 1 ? '#ffffff' : x < lx + 2 ? '#f1e9e2' : '#c9c1c9'; });
  a.rect(lx - 6, ly - 41, 12, 2, (x, y) => (y === ly - 41 ? '#6c6f85' : '#33384d')); for (const x of [-6, -3, 2, 5]) a.set(lx + x, ly - 42, '#4b4d63');
  a.rect(lx - 3, ly - 46, 6, 5, (x) => (x === lx - 1 ? '#fffbe0' : '#ffe9a0'), '#fff6cf');
  a.poly([[lx - 5, ly - 46], [lx, ly - 52], [lx + 5, ly - 46]], (x) => (x < lx ? '#cf5546' : '#93383c')); a.set(lx, ly - 53, '#4b4d63');
  a.glow(lx, ly - 43, 46, 0.5, '#ffe9a0');
  a.layer = HERE;
  // Surf, and the strand.
  const strand = (x) => TURF - 11 + Math.sin(x / 23) * 2 + Math.sin(x / 7.3) * 0.8;
  under(a, strand, (x, y, d) => (d === 0 ? '#f4fdfa' : d === 1 ? mix(P.sea[4], '#ffffff', 0.35) : d === 2 ? R.sand[2] : d < 5 ? tone(R.sand, 2.8 + (at(x, y, 3) - 0.5) * 0.8) : cold && at(Math.floor(x / 3), y, 9) > 0.5 ? SNOW[4] : tone(R.sand, 3.5 + (at(x, y, 3) - 0.5) * 0.9)), TURF);
  const bare = (x, y) => { const k = rough(x / 34, (y - TURF) / 10, 12) + Math.max(0, (TURF + 5 - y) / 5) * 0.12; return k > 0.63 ? (cold && k < 0.68 ? SNOW[3] : tone(R.sand, 2.6 + (k - 0.63) * 9 + (at(x, y, 4) > 0.9 ? -1 : 0))) : null; };
  meadow(a, P.grass, { s: 6, edge: 7, also: bare, blades: P.blades, few: cold ? 0.6 : 1 });
  // Drift wood, shells, a star.
  for (const [x, w] of [[118, 15], [588, 18], [704, 13]]) { const g = Math.round(strand(x)) + 7; a.way([[x, g], [x + w * 0.5, g - 1.4], [x + w, g + 1]], 2.4, (px, py) => tone(['#8a7168', '#ab8f7e', '#cdb399', '#e8d5b8'], 1.5 + at(px, py, 5) * 2)); a.set(x + w * 0.4, g - 3, '#cdb399'); a.set(x + w * 0.4 + 1, g - 4, '#cdb399'); }
  flowers(a, P.blooms, { s: 8, many: P.many, free: (x, y) => !onPath(x, y, 7) && !bare(x, y) });
  for (let i = 0; i < 26; i++) { const [x, y] = [Math.round(at(i, 1, 30) * a.wide), TURF - 5 + Math.round(at(i, 2, 30) * 52)]; if (y > TURF && !bare(x, y)) continue; const c = at(i, 3, 30); if (c < 0.25) { for (const [dx, dy] of [[0, 0], [-1, 0], [1, 0], [0, -1], [-1, 1], [1, 1]]) a.set(x + dx, y + dy, '#ee8a62'); a.set(x, y, '#ffc49a'); } else { a.set(x, y, '#ffe9df'); a.set(x + 1, y, '#f0b6a4'); a.set(x, y - 1, '#fffaf4'); } }
}

// ---- under the mountains -------------------------------------------------------------------------------------------

const ALPS = {
  spring: { sky: ['#66afe4', '#81c0ea', '#9fd0ee', '#bfe2f1', '#daeeec', '#f0f4e2'], rock: R.rock, snow: 34, pines: ['#4f938b', '#60a594', '#78b79e', '#93caaa'], near: R.pine, lake: ['#3f8fae', '#5da9be', '#83c5ce', '#b0dfdc'], grass: ['#39794f', '#4e9354', '#6aad59', '#8bc463', '#aed777', '#d5eb98'], bank: '#73ae96', blooms: [crocus('#b48af0', '#8458cc'), crocus('#fffdf6', '#c9b8ee'), crocus('#b48af0', '#8458cc'), dot('#ffe06a', '#e9ad35')], many: 44, patches: true },
  summer: { sky: ['#5aa5e0', '#76b9e8', '#96cbee', '#b9def1', '#d8ecee', '#eef3e2'], rock: R.rock, snow: 18, pines: ['#4f8a8d', '#5f9b97', '#74ada0', '#8dc0aa'], near: R.pine, lake: ['#3f86a8', '#5a9fba', '#7fbccb', '#aad9da'], grass: ['#33704f', '#468853', '#60a056', '#7eb75e', '#a2cc70', '#cde28f'], bank: '#6fa79a', blooms: [bell('#6f8ff0', '#4560c4'), bell('#6f8ff0', '#4560c4'), daisy, dot('#f59ad0', '#c866a8'), dot('#ffe06a', '#e9ad35')], many: 28 },
  autumn: { sky: ['#78a8d2', '#92badb', '#adcbe0', '#c9dadd', '#e4e2d2', '#f7e2bf'], rock: ['#464358', '#625f78', '#858097', '#aaa4b3', '#cfc8cb', '#efe9e4'], snow: 13, pines: ['#7a7f6a', '#98885f', '#b89b63', '#d3b374'], near: R.pine, larch: ['#6f3f2c', '#a3642f', '#cf8f39', '#ecb84e', '#f8da80', '#fff0b0'], lake: ['#3d7793', '#5b92a5', '#85b0b5', '#b6d0c8'], grass: ['#4f6340', '#6c7e47', '#8f974f', '#b0ae5b', '#cdc473', '#e8dc9a'], bank: '#a59768', blooms: [fallen('#ecb84e', '#cf8f39', '#c8553c'), straws, bell('#b48af0', '#8458cc')], many: 38 },
  winter: { sky: ['#7faed8', '#99c0e1', '#b4d1e9', '#cfe1ef', '#e4edf2', '#f7f1e8'], rock: ['#4a5677', '#677694', '#8b9ab3', '#aebbcd', '#d0d9e3', '#eef2f5'], snow: 90, pines: ['#7d9db5', '#93b0c4', '#adc6d5', '#c9dce6'], near: ['#1d3d4a', '#2a5258', '#3f6b68', '#5f8a80', '#8aad9e', '#bcd3c4'], lake: ['#9fc0d8', '#b6d2e4', '#cde2ee', '#e6f1f6'], grass: SNOW, blades: R.thatch, bank: '#a9c4d6', blooms: [straws], many: 10, white: true },
};
// Up there snow lies in every winter; only the grass comes through it here and there.
ALPS.bare = { ...ALPS.winter, sky: ['#84a8c4', '#9cb9cf', '#b5cad8', '#cfdbde', '#e5e5dc', '#f5ecd8'], thaw: ['#8f8a6b', '#a9a17a'], many: 24 };
/** Where the hut on the far shore stands. */
const HUT = [468, 192];

function alps(a, season = 'summer', { ends = false } = {}) {
  const P = ALPS[season]; const cold = !!P.white;
  sky(a, { day: P.sky, sun: [300, cold ? 112 : 118] });
  a.layer = FAR;
  const HAZE = ['#cfe4ee', '#d5e3ea'][cold ? 1 : 0];
  const hazy = new Map();
  const far = (c, k, x = 0, y = 0) => { const n = Math.floor(Math.min(0.75, k) * 6 + 0.5 + K.BAYER[mod(y, 4) * 4 + mod(x, 4)] * 0.9); const key = `${c}${n}`; if (!hazy.has(key)) hazy.set(key, mix(c, HAZE, n / 6)); return hazy.get(key); };
  const range = (peaks, s, ramp, snow, depth) => {
    for (let x = 0; x < a.wide; x++) {
      let [top, side, px] = [TURF, 0, 0];
      for (const [cx, y, steep] of peaks) { const jag = (rough(x / 9, cx, s) - 0.5) * 9 + (rough(x / 3.4, cx, s + 1) - 0.5) * 4; const h = y + Math.abs(x - cx) * steep + jag * Math.min(1, Math.abs(x - cx) / 6); if (h < top) [top, side, px] = [h, x - cx, y]; }
      for (let y = Math.round(top); y < TURF; y++) {
        const ridge = side + (rough(x / 5, y / 7, s + 2) - 0.5) * 16 + (y - px) * 0.12;
        const light = ridge < 0;
        const white = y < px + snow + (rough(x / 4, y / 9, s + 3) - 0.5) * 22 - Math.abs(side) * 0.16;
        const gully = rough((side + (y - px) * (light ? 0.55 : -0.5)) / 4.6, y / 21, s + 6); const deep = gully > 0.6 ? 1 : gully < 0.36 ? -1 : 0;
        // A second ridge runs down the lit side of the large ones.
        const spur = light && Math.abs(side + (y - px) * 0.42 + 3) < 1.6 + (y - px) * 0.05 ? -0.9 : 0;
        const k = (light ? 3.1 : 1.5) - deep * 0.9 + spur + (rough(x / 6, y / 5, s + 4) - 0.5) * 1.1;
        const c = white ? (light ? (deep > 0 || spur ? '#d3e1f1' : '#ffffff') : deep < 0 ? '#d3dff0' : '#aec3e2') : tone(ramp, k);
        a.set(x, y, far(c, depth + Math.max(0, (y - 150) / 90), x, y));
      }
    }
  };
  // Where they come to an end they are lower, one after the other.
  range([[60, 142, 0.7], [176, 124, 0.75], [262, 146, 0.7], [382, 114, 0.72], [520, 134, 0.66], ...(ends ? [[618, 156, 0.62], [682, 178, 0.5]] : [[642, 112, 0.78], [774, 132, 0.7]])], 3, P.rock, P.snow, 0.34);
  range([[110, 160, 0.62], [324, 154, 0.66], [452, 150, 0.7], [578, 158, 0.6], ends ? [652, 176, 0.5] : [716, 150, 0.7]], 13, P.rock, Math.round(P.snow / 2), 0.12);
  // Alms on the slopes, up to where nothing grows any more.
  if (!cold) under(a, (x) => 186 - 7 * Math.max(0, Math.sin(x / 47 + 1)), (x, y, d) => (rough(x / 9, y / 4, 51) > 0.42 - d * 0.02 ? far(tone(P.grass, 3 + (d < 2 ? 0.8 : 0)), 0.42) : null), 198);
  firs(a, (x) => 190 - 4 * Math.sin(x / 37), P.pines, { every: 5, high: 13, s: 5, t: 1.6, snow: cold ? 0.5 : 0 });
  a.layer = BEHIND;
  a.rect(0, 190, a.wide, 12, P.bank);
  a.rect(0, 196, a.wide, 14, (x, y) => {
    // What stands behind it stands in it as well, upside down.
    const up = a.get(x, 190 - Math.floor((y - 196) * 2.2)); const n = at(Math.floor((x + y * 7) / 11), y, 3);
    if (!cold && n < 0.34 && up) return mix(up, P.lake[1], 0.5) && dots(P.lake, 0.6, x, y, 0.5);
    return dots(P.lake, 1.3 + (n > 0.7 ? 1.4 : 0) + (y === 196 ? 1.6 : 0), x, y, 0.6);
  });
  // A hut over there, and what it sees of itself in the water.
  const [hx, hy] = HUT;
  a.rect(hx - 8, hy - 5, 16, 7, (x, y) => (mod(y, 2) ? '#8a5a45' : x < hx ? '#b07a55' : '#96664b')); a.rect(hx - 8, hy + 1, 16, 2, '#b7b8bf'); for (let i = 0; i < 6; i++) a.rect(hx - 11 + i * 1.8, hy - 6 - i, 22 - i * 3.6, 1, cold ? SNOW[i % 2 ? 4 : 5] : i ? '#7a4a44' : '#4f3038'); a.rect(hx + 3, hy - 13, 2, 4, '#9295a6'); for (const x of [-5, 1]) a.rect(hx + x, hy - 3, 3, 3, '#ffe0a0', '#ffd67a'); a.glow(hx, hy - 2, 13, 0.4); a.rect(hx - 8, hy + 5, 16, 1, mix('#8a5a45', P.lake[1], 0.5)); a.rect(hx - 6, hy + 7, 11, 1, mix('#8a5a45', P.lake[1], 0.6));
  firs(a, (x) => 208 + 2 * Math.sin(x / 19), P.near, { every: 9, high: 27, s: 11, much: 0.55, t: 2.2, snow: cold ? 0.95 : 0, some: P.larch || null });
  const also = P.patches || P.thaw ? (x, y) => { const k = rough(x / 26, (y - TURF) / 8, 71); return k > 0.68 ? (P.thaw || [SNOW[3], SNOW[5]])[k > 0.71 ? 1 : 0] : null; } : null;
  meadow(a, P.grass, { s: 14, blades: P.blades, few: cold ? 0.3 : 1, also });
  for (const [x, y, w, h] of [[180, 236, 9, 8], [192, 239, 5, 4], [372, 244, 8, 6], [556, 222, 6, 5], [318, 250, 10, 8], [329, 253, 5, 4], [98, 246, 8, 7], [800, 240, 9, 7]]) stone(a, x, y, w, h, cold ? SNOW[5] : R.moss[3], P.grass[1]);
  flowers(a, P.blooms, { s: 15, many: P.many, free: (x, y) => !onPath(x, y, 6) && !(also && also(x, y)) });
}

// ---- a clearing in the woods ---------------------------------------------------------------------------------------

const WOODS = {
  spring: { haze: ['#b5dcbc', '#c8e8bf', '#daf1c4', '#ebf8cd', '#f8fcdd'], back: ['#a5cdb2', '#b2d6b8', '#c1e0c0'], mid: ['#86b295', '#96bf9f', '#a9cdab'], big: ['#5f7a68', '#738d78', '#90a78d'], high: ['#8cc493', '#9fd19a', '#b2dda2', '#c6e8ad', '#daf1bd', '#edf9d2'], crown: ['#4f8d5c', '#64a361', '#7eb869', '#9bcb76', '#badd8b', '#dcefab'], bush: ['#4a8a63', '#5fa26a', '#79b873', '#98cb80', '#b8dd94', '#daeeb2'], ground: ['#2f5a42', '#42744a', '#5b8f52', '#7aaa5c', '#a0c56f', '#c9de90'], beam: '#fffde0', blooms: [bell('#9f9cff', '#6f68dc'), bell('#9f9cff', '#6f68dc'), bell('#b8a4ff', '#7f6ae0'), dot('#ffffff', '#d5dfe4')], many: 74, spots: '#f3f3a4', wide: 34 },
  summer: { haze: ['#9fd0c0', '#b4dcc2', '#cbe8c6', '#e0f1cc', '#f1f7d8'], back: ['#93c4b3', '#9fcdb8', '#aed8bf'], mid: ['#6fa899', '#7eb5a0', '#93c5aa'], big: ['#4c6f6a', '#5f847a', '#7c9f8c'], high: ['#6fae98', '#80bc9f', '#95cba7', '#afd9b0', '#c9e6bb', '#e2f2cb'], crown: ['#33695f', '#418069', '#549873', '#70b07d', '#96c98a', '#c2e2a0'], bush: ['#3a7365', '#498a6e', '#5da077', '#7bb683', '#a0cd92', '#cbe5a8'], ground: R.moss, beam: '#fffbd9', blooms: [bell('#a9b8ff', '#7685e0'), daisy, dot('#ffffff', '#d5dfe4')], many: 18, spots: '#f3f3a4' },
  autumn: { haze: ['#e2c08e', '#ecd09b', '#f4dfac', '#faecc2', '#fef6da'], back: ['#d3b18a', '#dcbe95', '#e7cca2'], mid: ['#ad8568', '#bd9675', '#cfab86'], big: ['#6d4d45', '#856053', '#a37d68'], high: ['#d79a58', '#e2ac62', '#ecbf70', '#f3d084', '#f9e19e', '#fdf0bf'], crown: ['#8a3f35', '#ad5439', '#cb7040', '#e2934c', '#f0b763', '#f9d98d'], bush: ['#8a4a37', '#a9643c', '#c58345', '#dba656', '#ecc873', '#f8e4a0'], ground: ['#4a4336', '#65593d', '#847246', '#a38c53', '#bfa969', '#dccb90'], beam: '#fff3c4', blooms: [fallen('#e08a3c', '#c8553c', '#f0bd55'), fallen('#e08a3c', '#c8553c', '#f0bd55'), fallen('#d9693f', '#a9413b', '#f0bd55')], many: 120, spots: '#ffe59a', wide: 40, fern: ['#6a3f2f', '#8f5a35', '#b57a3e', '#d39c4e', '#e8be6c', '#f6dd9a'] },
  bare: { haze: ['#b9bcc4', '#c6c7ca', '#d3d2cd', '#e1dcd0', '#eee6d6'], back: ['#aaa9ad', '#b6b3b2', '#c4bfb9'], mid: ['#8c827f', '#9c918b', '#aea298'], big: ['#4f4344', '#645553', '#83726b'],
    high: Object.assign(['#7d7070', '#8d7f7c', '#9f908a', '#b1a298', '#c2b3a7', '#d3c5b6'], { bare: true }), crown: Object.assign(['#453a3d', '#594a49', '#705d58', '#8a746a', '#a38c7e', '#bca594'], { bare: true }),
    bush: Object.assign(['#4a3d3d', '#5f4d48', '#786155', '#937966', '#ae937b', '#c8af94'], { bare: true, mass: ['#4e4440', '#635650', '#7b6a5e', '#93806f', '#ab9782', '#c4b098'] }),
    // Where the woods come to an end they stand close together: nobody sees through all those twigs.
    edge: { high: ['#6d6263', '#7f7270', '#92837d', '#a5958b', '#b8a799', '#cbbaa9'], crown: ['#4b4043', '#5e504f', '#74625d', '#8b766c', '#a28b7e', '#b9a191'] },
    ground: ['#4c4038', '#645344', '#7f6a54', '#9a8367', '#b59d7d', '#d0ba98'], blades: R.thatch, beam: '#fff4dc', blooms: [fallen('#8d6249', '#73503f', '#a97e58'), fallen('#a97b52', '#8a5f45', '#c29a6c'), straws], many: 90, spots: '#f6e3b4', wide: 40, fern: ['#5a4236', '#765540', '#946c4c', '#b0875e', '#c9a579', '#e0c59c'] },
  winter: { haze: ['#b3cbe0', '#c3d7e7', '#d3e2ed', '#e3edf2', '#f3f5f3'], back: ['#a9c0d6', '#b7ccde', '#c8d9e6'], mid: ['#8ba3bf', '#9bb2ca', '#b0c4d6'], big: ['#4f6080', '#657795', '#8597af'], high: ['#a5bed5', '#b7cddf', '#c9dbe8', '#dae7ef', '#eaf2f6', '#f8fbfc'], crown: FROST, bush: ['#7f99b8', '#9db5cc', '#bbcedd', '#d6e3ec', '#ebf2f6', '#ffffff'], ground: SNOW, blades: R.thatch, beam: '#ffffff', blooms: [straws], many: 8, spots: '#ffffff', fern: null },
};
const DEEP = ['#111b3c', '#152349', '#1b2f54', '#223c5e', '#2a4966'];

function clearing(a, season = 'summer') {
  const P = WOODS[season]; const cold = season === 'winter';
  a.layer = SKY;
  a.rect(0, 0, a.wide, TURF, (x, y) => bands(finer(P.haze), 2 + (y / TURF) * 4.8 + Math.sin(x / 130 + 1) * 1.6, x, y), (x, y) => bands(finer(DEEP), 1.2 + (y / TURF) * 5.2 + Math.sin(x / 130 + 1) * 1.2, x, y));
  // Where no leaves hide it one sees how each of them ends: in boughs, from well over the heads of all up into the sky.
  const crowned = (n, x0, wide, colours, bend, s) => {
    const many = wide > 9 ? 9 : wide > 5 ? 6 : 3;
    for (let i = 0; i < many; i++) {
      const y = 132 - (i / many) * 118 - at(n, i + 3, s) * 10; const side = (i + n) % 2 ? 1 : -1;
      K.bough(a, x0 + Math.sin(y / 60 + n) * bend, y, side * (0.62 + at(n, i + 5, s) * 0.42), (wide > 9 ? 34 : wide > 5 ? 25 : 15) * (0.75 + at(n, i + 7, s) * 0.5), Math.max(1, wide * 0.36), [colours[0], colours[1], colours[2]], { s: s + i, t: 0.9 });
    }
  };
  const trunks = (s, every, w, colours, bend) => {
    for (let n = 0; n * every < a.wide + 20; n++) {
      const x0 = n * every + (at(n, 0, s) - 0.5) * every * 0.9; const wide = w * (0.6 + at(n, 1, s) * 0.9);
      for (let y = 0; y < TURF; y++) { const x = x0 + Math.sin(y / 60 + n) * bend; const more = Math.max(0, (y - TURF + 16) / 16) ** 2 * wide * 0.7; for (let d = -wide / 2 - more; d < wide / 2 + more; d++) a.set(x + d, y, cold && d < -wide * 0.3 && wide > 6 && at(Math.floor(y / 5), n, s) > 0.4 ? SNOW[4] : d < -wide * 0.18 ? colours[2] : d > wide * 0.2 ? colours[0] : colours[at(Math.floor((x + d) / 2), Math.floor(y / 9), s) > 0.75 ? 0 : 1]); }
      if (P.crown.bare) { crowned(n, x0, wide, colours, bend, s); continue; }
      // A branch or two, high up.
      for (let i = 0; i < 2; i++) { const y = 60 + at(n, i + 3, s) * 80; const side = at(n, i + 5, s) < 0.5 ? -1 : 1; a.way([[x0, y], [x0 + side * 12, y - 9], [x0 + side * 24, y - 13]], (t) => wide * 0.3 * (1 - t) + 0.6, colours[1]); }
    }
  };
  a.layer = FAR;
  trunks(3, 15, 4, P.back, 2);
  a.layer = BEHIND;
  trunks(5, 34, 7, P.mid, 3);
  // What light comes through falls slantwise, while there is any.
  a.shining = true;
  const beamed = new Map();
  const lit = (c, k) => { const key = `${c}${k}`; if (!beamed.has(key)) beamed.set(key, mix(c, P.beam, k)); return beamed.get(key); };
  for (const [x, w, k] of [[150, 26, 0.2], [214, 12, 0.16], [372, 34, 0.24], [430, 10, 0.16], [560, 24, 0.2], [676, 38, 0.2]]) a.fill(0, 0, a.wide - 1, TURF - 1, (px, py) => px > x + (TURF - py) * 0.42 && px < x + (TURF - py) * 0.42 + w, (px, py) => lit(a.get(px, py), k), (px, py) => { const c = a.dark.get(py * a.wide + px) || K.moonlit(a.get(px, py)); return mix(c, '#8fa3e0', k * 0.35); });
  a.shining = false;
  const row = (y, r, every, s) => Array.from({ length: Math.ceil(a.wide / every) + 1 }, (_, i) => [i * every + (at(i, 0, s) - 0.5) * every, y + (at(i, 1, s) - 0.5) * r * 1.1, r * (0.75 + at(i, 2, s) * 0.6), r * (0.6 + at(i, 2, s) * 0.45)]);
  if (!P.crown.bare) leaves(a, row(86, 26, 30, 4), P.high, { s: 3, much: 1.5, t: 2.2, w: 5, h: 3 });
  trunks(8, 118, 12, P.big, 3);
  if (!P.crown.bare) leaves(a, row(70, 25, 38, 7), P.crown, { s: 5, much: 1.7, t: 2 });
  // Somebody sits up there, and by night their eyes are open.
  const owl = (x, y) => { a.disc(x, y - 5, 3.6, 5, (px, py) => (py > y - 5 && Math.abs(px + 0.5 - x) < 2 ? '#e9d3b0' : px < x ? '#a8815f' : '#86634c')); a.set(x - 3, y - 11, '#86634c'); a.set(x + 2, y - 11, '#86634c'); for (const d of [-2, 1]) { a.rect(x + d, y - 9, 2, 2, '#4a3540', '#ffe06a'); } a.set(x, y - 7, '#e0a23c'); };
  owl(432, 125);
  leaves(a, row(TURF - 2, 11, 17, 9), P.bush, { s: 6, much: 1.4, t: 2, w: 4 });
  meadow(a, P.ground, { s: 22, t: 2.7, edge: 5, blades: P.blades, few: cold ? 0.35 : 1 });
  // Spots of sun on the ground.
  a.shining = true;
  const spotted = new Map();
  if (!cold) for (let i = 0; i < 17; i++) { const [x, y, w] = [at(i, 1, 40) * a.wide, TURF + 12 + at(i, 2, 40) * 42, 9 + at(i, 3, 40) * 16]; a.fill(x - w, y - 4, x + w, y + 4, (px, py) => ((px - x) / w) ** 2 + ((py - y) / (w * 0.22)) ** 2 < 0.7 + at(Math.floor(px / 3), Math.floor(py / 2), 4) * 0.5, (px, py) => { const c = a.get(px, py); if ([...spotted.values()].includes(c)) return c; if (!spotted.has(c)) spotted.set(c, mix(c, P.spots, 0.26)); return spotted.get(c); }); }
  a.shining = false;
  // A trunk that has come down, with moss on it and mushrooms on that.
  const log = (x, y, w) => { a.disc(x + w / 2 + 2, y + 1, w / 2 + 6, 2.4, P.ground[1]); a.rect(x, y - 8, w, 9, (px, py) => { const d = py - y + 8; return d < 2 && at(Math.floor(px / 3), 0, 8) > 0.35 ? (cold ? SNOW[5] : tone(P.ground, 4)) : tone(R.bark, 3.6 - d * 0.36 + (at(Math.floor(px / 7), d, 5) > 0.7 ? -0.8 : 0)); }); a.disc(x + w, y - 3.5, 3.4, 4.6, (px, py) => tone(R.thatch, 3.6 - (Math.hypot((px + 0.5 - x - w) / 3.4, (py + 0.5 - y + 3.5) / 4.6) > 0.72 ? 1.8 : mod(Math.floor(Math.hypot(px + 0.5 - x - w, py + 0.5 - y + 3.5)), 2) * 0.8))); a.way([[x + w * 0.3, y - 7], [x + w * 0.24, y - 13]], 2.4, R.bark[2]); };
  log(700, 246, 34); log(116, 250, 28);
  // Ferns, and mushrooms under them.
  const F = P.fern === undefined ? R.leaf : P.fern;
  const fern = (x, y, s) => { for (const w of [-1.15, -0.62, -0.2, 0.28, 0.74, 1.2]) for (let k = 0; k < 9 * s; k++) { const [px, py] = [x + Math.sin(w) * k * 1.1, y - Math.cos(w) * k + (k * k) / (16 * s)]; a.set(px, py, tone(F, 1.6 + k / (4 * s))); if (k % 2) { a.set(px + 1, py + 1, tone(F, 1.2 + k / (5 * s))); a.set(px - 1, py + 1, tone(F, 1 + k / (5 * s))); } } };
  if (F) for (const [x, y, s] of [[172, 233, 1.1], [205, 246, 0.9], [452, 240, 1.2], [470, 247, 0.8], [560, 226, 0.8], [648, 249, 1.1], [92, 238, 1.2], [742, 240, 1.1], [812, 246, 1]]) fern(x, y, s);
  const cap = (x, y, s) => { a.rect(x - 1, y - 2 * s, 2, 2 * s, '#f3e6d0'); a.disc(x, y - 2 * s - 1, 2.4 * s, 1.7 * s, (px, py) => (py > y - 2 * s ? '#9c3038' : px < x ? '#ef6a55' : '#c9453f')); a.set(x - 1, y - 2 * s - 2, '#fff3e4'); a.set(x + 1, y - 2 * s - 1, '#fff3e4'); };
  if (!cold && season !== 'bare') for (const [x, y, s] of [[180, 236, 2], [186, 238, 1], [444, 243, 2], [440, 246, 1], [655, 252, 2], [566, 229, 1], [712, 239, 1], [719, 239, 1], [128, 243, 1]]) cap(x, y, s);
  flowers(a, P.blooms, { s: 25, many: P.many, wide: P.wide || 21, free: (x, y) => !onPath(x, y, season === 'autumn' ? 2 : 6) });
}

/** What leads along the doors in each of them, from [x0] to [x1]. */
const PATHS = {
  // Flat stones.
  hills(a, x0, x1, season = 'summer') {
    for (let x = x0 + 8, i = 0; x < x1 - 4; i++) {
      const w = 4 + at(i, 0, 21) * 2.4; const y = roundIt(x) + (i % 2 ? 1.4 : -1.2);
      a.disc(x + 0.5, y + 1.3, w + 0.6, 2.4, HILLS[season].grass[1]);
      a.disc(x, y, w, 2.2, (px, py) => (py < y - 0.8 ? '#f3ead4' : px > x + w * 0.5 ? '#b9a893' : '#dccdb2'));
      x += w * 2 + 2.6;
    }
  },
  // Boards.
  coast(a, x0, x1) { for (let x = x0; x < x1; x++) { const y = Math.round(trodden(x)) - 3; const n = Math.floor(x / 5); const u = mod(x, 5); for (let k = 0; k < 7; k++) a.set(x, y + k, u === 4 ? '#8a6a55' : k === 6 ? '#7a5a4a' : tone(R.wood, 4 + (at(n, 0, 3) - 0.5) * 1.6 + (k === 0 ? 0.7 : 0) - (k === 5 ? 1 : 0))); } },
  // Gravel.
  alps(a, x0, x1) { for (let x = x0; x < x1; x++) { const y = trodden(x); for (let k = -3; k <= 3; k++) { const n = at(x, Math.round(y) + k, 9); if (Math.abs(k) === 3 && n < 0.5) continue; a.set(x, Math.round(y) + k, n > 0.86 ? '#f1ece0' : n < 0.14 ? '#8e8f9d' : k > 1 ? '#aeaaa6' : '#cbc5ba'); } } },
  // Bare earth.
  clearing(a, x0, x1) { for (let x = x0; x < x1; x++) { const y = trodden(x); for (let k = -3; k <= 3; k++) { const n = rough(x / 7, k / 2, 9); if (Math.abs(k) === 3 && n < 0.5) continue; a.set(x, Math.round(y) + k, tone(['#6d5348', '#86685a', '#a08069', '#b99a7c'], 1.8 + (n - 0.5) * 2.6 - k * 0.25)); } } },
};

const LANDS = { hills, coast, alps, clearing };
module.exports = { SKY, FAR, BEHIND, HERE, TURF, LANDS, PATHS, SNOW, HILLS, COAST, ALPS, WOODS, MILL, fir, trodden };
