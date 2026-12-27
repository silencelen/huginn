'use strict';
/**
 * What the buddy builds at home beyond the last of the houses: a bed for its vegetables, all that grows in it from week to week,
 * and a lookout for the stars. And what it has in its paws while it is at that.
 */
const { R, mix, mod, at, rough, tone, moonlit, board, frames } = require('./kit');
const { SNOW } = require('./lands');
const { snowed } = require('./seasons');
const { turned } = require('./toys');

const EARTH = ['#3f2a2c', '#573a34', '#71503f', '#8d694c', '#a9865f'];
const ORANGE = ['#a8472f', '#d96a35', '#f29a45', '#ffc063', '#ffe0a0'];
const GREENS = ['#2f7a56', '#4d9c66', '#76bb7c', '#a6d899', '#d5f0bd', '#f0fbdc'];
/** Boards with the grain along them: [k] is how light they are, [along] how long the grain is. */
const wood = (k = 3, along = 9) => (x, y) => tone(R.wood, k + (rough(x / along, y / 2.2, 4) - 0.5) * 1.7);

// ---- the bed ---------------------------------------------------------------------------------------------------------

/**
 * The bed: how wide it is, how far its three rows are over the foot of its front board, the one at the back first, and how far
 * its earth goes from there.
 */
const BED = { wide: 120, rows: [26, 18, 10], earth: [33, 7] };
/** Its board, and the foot of its front board there. */
const [WIDE, TALL, MID, FOOT] = [140, 56, 70, 50];
const LEFT = MID - BED.wide / 2;
const RIGHT = MID + BED.wide / 2;

/** Earth in three ridges, with a furrow between each two of them. */
const ridges = (x, y) => {
  const n = BED.rows.findIndex((r) => y > FOOT - r - 6 && y <= FOOT - r + 2);
  const lies = n < 0 ? 0 : 1 - Math.abs(y - (FOOT - BED.rows[n] - 1)) / 4;
  return tone(EARTH, 1 + lies * 1.7 + (rough(x / 5, y / 3, 5) - 0.5) * 1.5);
};
/** Dug over, and not more than that: clods, and the grass that was there in a heap beside it. */
const dug = (cold) => board(WIDE, TALL, [MID, FOOT], (a) => {
  const [cx, cy] = [MID, FOOT - 14];
  const edge = (x, y) => (Math.abs(x + 0.5 - cx) / 57) ** 4 + (Math.abs(y + 0.5 - cy) / 13) ** 4 + (rough(x / 6, y / 4, 11) - 0.5) * 0.7;
  a.fill(LEFT - 4, FOOT - 32, RIGHT + 4, FOOT + 2, (x, y) => edge(x, y) < 1, (x, y) => tone(EARTH, 2 + (rough(x / 4, y / 2.6, 5) - 0.5) * 3.6 - (edge(x, y) > 0.72 && y < cy ? 1 : 0)));
  for (let i = 0; i < 26; i++) { const [x, y] = [LEFT + 6 + at(i, 1, 6) * (BED.wide - 14), FOOT - 25 + at(i, 2, 6) * 22]; const r = 1.6 + at(i, 3, 6) * 1.8; a.disc(x + 1, y + 1, r + 0.6, r * 0.7, EARTH[0]); a.disc(x, y, r, r * 0.72, (px, py) => tone(EARTH, 3.4 - (py - y) * 0.7 - (px - x) * 0.3)); if (cold) a.rect(x - r * 0.6, y - r * 0.72, r * 1.3, 1, SNOW[5]); }
  if (cold) a.fill(LEFT, FOOT - 30, RIGHT, FOOT, (x, y) => a.has(x, y) && rough(x / 8, y / 3, 21) > 0.62, SNOW[4]);
}, false);
/** With boards round it, and its earth raked. The one in front is before all that grows, and lower than that; at the back it is a little narrower, being further off. */
const bed = (cold, bare = false) => board(WIDE, TALL, [MID, FOOT], (a) => {
  a.cast(MID + 2, FOOT, BED.wide / 2 + 2, 3);
  const [top, low] = BED.earth.map((r) => FOOT - r);
  const [NARROW, SIDE] = [4, 4];
  const inner = (y) => Math.round((NARROW * (low - y)) / (low - top));
  for (let y = top - 1; y < low; y++) {
    const [x0, x1] = [LEFT + inner(y), RIGHT - inner(y)];
    a.rect(x0, y, x1 - x0, 1, (x) => (x < x0 + SIDE ? tone(R.wood, [4.4, 3.6, 3, 2.2][x - x0]) : x >= x1 - SIDE ? tone(R.wood, [3.4, 2.8, 2.2, 1.6][x - x1 + SIDE]) : x === x0 + SIDE || y < top + 1 ? EARTH[0] : cold && !bare && rough(x / 7, y / 3, 21) > 0.4 - (y < top + 4 ? 0.1 : 0) ? SNOW[rough(x / 7, y / 3, 21) > 0.5 ? 5 : 4] : ridges(x, y)));
  }
  a.rect(LEFT + NARROW - 1, top - 4, BED.wide - 2 * NARROW + 2, 4, wood(3)); a.rect(LEFT + NARROW - 1, top - 4, BED.wide - 2 * NARROW + 2, 1, R.wood[5]);
  a.rect(LEFT, low, BED.wide, FOOT - low, wood(3.5)); a.rect(LEFT, low, BED.wide, 1, R.wood[5]); a.rect(LEFT, FOOT - 1, BED.wide, 1, R.wood[1]);
  for (const x of [LEFT - 1, MID - 22, MID + 18, RIGHT - 4]) { a.rect(x, low - 3, 5, FOOT - low + 3, (px, py) => tone(R.wood, [4.4, 3.8, 3.4, 2.6, 1.8][px - x] + (at(px, py >> 2, 3) - 0.5) * 0.8)); a.rect(x, low - 4, 5, 1, R.wood[5]); }
  if (cold) for (let x = LEFT - 1; x <= RIGHT; x++) { const n = rough(x / 5, 2, 5); if (n > 0.36) a.rect(x, low - (a.has(x, low - 4) && a.get(x, low - 4) === R.wood[5] ? 5 : 1), 1, n > 0.56 ? 3 : 2, SNOW[5]); if (x > LEFT + NARROW - 2 && x < RIGHT - NARROW + 1 && n > 0.3) a.rect(x, top - 5, 1, n > 0.5 ? 3 : 2, SNOW[5]); }
});

/** Panes in a frame: so many side by side and one over the other, between the row [y0], where it goes from [l0] to [r0], and the row [y1], where it goes from [l1] to [r1]. */
function panes(a, [y0, l0, r0], [y1, l1, r1], many, high, { snow = 0 } = {}) {
  const FRAME = ['#1d565d', '#2c7975', '#499e8f', '#7cc3a8', '#bbe4c9'];
  a.fill(Math.min(l0, l1), y0, Math.max(r0, r1), y1, null, (x, y) => {
    const v = (y - y0) / (y1 - y0); const [l, r] = [l0 + (l1 - l0) * v, r0 + (r1 - r0) * v];
    if (x < l || x >= r) return null;
    const [u, w] = [((x + 0.5 - l) / (r - l)) * many, (r - l) / many]; const by = (u - Math.floor(u)) * w; const up = (v * high - Math.floor(v * high)) * ((y1 - y0) / high);
    if (y < y0 + 2 || y > y1 - 2) return FRAME[y === y0 || y === y1 - 1 ? 4 : 2];
    if (x < l + 2 || x >= r - 2) return FRAME[x < l + 1 ? 4 : 1];
    if (by < 1 || by > w - 1) return FRAME[by < 1 ? 3 : 1];
    if (up < 1 && v * high > 0.5) return FRAME[3];
    // Snow in the lower corners, and light that lies across each of them.
    const [n, low] = [Math.floor(u) * 7 + Math.floor(v * high) * 3, (y1 - y0) / high - 1 - up];
    if (snow && low + Math.min(by, w - by) * (0.5 + at(n, by < w / 2 ? 1 : 2, 5) * 0.9) < 3.6) return SNOW[low < 1 ? 5 : 4];
    const across = by + up * 0.9 - w * 0.62 - (n % 5);
    return (Math.abs(across) < 0.8 || Math.abs(across - 4) < 1.1) && mod(x + y, 2) === 0 ? '#ffffff' : null;
  });
}
/** So far over the foot of the bed is the ridge of its glass: over all that grows under it. */
const RIDGE = 49;
/** Over the bed in winter: glass from its back down to its front, with snow on it if that is [white], and a small light under it by night. */
const glass = (white) => board(WIDE, TALL + 24, [MID, FOOT + 24], (a) => {
  const F = FOOT + 24; const [x0, y0] = [MID + 21, F - RIDGE];
  for (const x of [LEFT + 5, RIGHT - 8]) a.rect(x, y0, 3, RIDGE - BED.earth[0], (px) => ['#7cc3a8', '#499e8f', '#1d565d'][px - x]);
  a.rect(x0 + 2, y0, 1, 5, R.iron[1]); a.rect(x0, y0 + 5, 5, 1, R.iron[2]); a.rect(x0, y0 + 12, 5, 1, R.iron[1]); a.rect(x0, y0 + 6, 5, 6, (x) => (x === x0 || x === x0 + 4 ? R.iron[2] : '#ffe3a0'), (x) => (x === x0 || x === x0 + 4 ? R.iron[2] : '#ffedb0'));
  panes(a, [y0, LEFT + 5, RIGHT - 5], [F - BED.earth[1] + 1, LEFT + 1, RIGHT - 1], 5, 2, { snow: white ? 1 : 0 });
  if (white) for (let x = LEFT + 4; x < RIGHT - 4; x++) { const n = rough(x / 6, 4, 5); a.rect(x, y0 - (n > 0.5 ? 2 : 1), 1, n > 0.3 ? 2 : 1, SNOW[5]); }
  a.glow(x0 + 2, y0 + 10, 24, 0.4, '#ffc46b');
}, false);
/** What is under the glass, as far down as the row [low], has the light of that lamp by night, those next to it the most. [dx] is how far beside the middle of the bed it stands. */
function warm(a, low = a.tall, dx = 0) {
  a.cells.forEach((c, i) => { if (c && !a.dark.has(i) && i < low * a.wide) a.dark.set(i, mix(moonlit(c), mix(c, '#ffb85c', 0.3), 0.66 - Math.min(0.3, Math.abs((i % a.wide) - a.foot[0] + dx - 23) / 260))); });
  return a;
}
/** The same while somebody is at the bed: its lids stand open behind it. */
const lids = () => board(WIDE, TALL + 24, [MID, FOOT + 24], (a) => {
  const F = FOOT + 24;
  for (const [l, r] of [[LEFT + 5, MID - 19], [MID - 18, MID + 18], [MID + 19, RIGHT - 5]]) panes(a, [F - BED.earth[0] - 30, l + 2, r - 2], [F - BED.earth[0] - 3, l, r], 2, 2);
}, false);

// ---- what grows ------------------------------------------------------------------------------------------------------

/** What is written there in [rows] of letters, each a colour of [of], and by night one of [dark], with its left upper corner at ([x], [y]). */
const letters = (a, x, y, rows, of, dark = {}) => rows.forEach((row, j) => [...row].forEach((c, i) => a.set(Math.round(x) + i, Math.round(y) + j, of[c] || null, dark[c] || null)));
const BERRY = { g: '#4a9c49', G: '#2f7d43', r: '#ff7a68', R: '#e8413f', D: '#b02a3a', y: '#ffe08a' };

const leaf = (a, x, y, r, k = 3, ramp = R.leaf) => a.disc(x, y, r, r * 0.75, (px, py) => tone(ramp, k - (py - y) * 0.5 - (px - x) * 0.18));
const ball = (a, x, y, r, ramp, k = 3) => { a.disc(x, y, r, r * 0.95, (px, py) => tone(ramp, k - (py - y) * (1.5 / r) - (px - x) * (0.9 / r))); a.set(x - r * 0.45, y - r * 0.5, ramp.at(-1)); };
/** Two leaves of something that has just come up. */
const sprout = (a, x, y, high = 3, ramp = R.leaf) => { a.rect(x, y - high, 1, high + 1, ramp[2]); a.disc(x - 1.4, y - high, 1.9, 1.3, ramp[4]); a.disc(x + 2.2, y - high - 0.6, 1.9, 1.3, ramp[3]); };
/** Leaves that stand up from one place, each [x, height] of them. */
const blades = (a, x, y, all, ramp, w = 1.6) => all.forEach(([dx, h], i) => a.way([[x + dx * 0.2, y], [x + dx * 0.55, y - h * 0.6], [x + dx, y - h]], (t) => w * (1.1 - t * 0.5), tone(ramp, 2.4 + (i % 3) * 0.9)));

/**
 * What can grow there, each as it is one, two and three weeks after it was sown ([when] 1, 2 and 3): how far apart one stands
 * from the next, and how it is drawn with its foot at ([x], [y]). [n] is another number for each of them.
 */
const PLANTS = {
  peas: { apart: 15, draw(a, x, y, when, n) {
    if (when === 1) { a.way([[x - 3, y], [x, y - 12]], 1, R.wood[4]); a.way([[x + 3, y], [x, y - 12]], 1, R.wood[3]); sprout(a, x, y, 3); return; }
    const high = when === 2 ? 13 : 18;
    a.way([[x - 5, y], [x + 1, y - high - 2]], 1.2, R.wood[4]); a.way([[x + 5, y], [x - 1, y - high - 2]], 1.2, R.wood[3]);
    for (let k = 0; k < high / 2.6; k++) leaf(a, x + (k % 2 ? 2.8 : -2.8) * (1.2 - k / high) + at(n, k) - 0.5, y - 2 - k * 2.6, 2.7, 2.6 + (k % 3) * 0.6);
    if (when === 2) { for (const [dx, dy] of [[-3, -7], [3, -10], [-1, -13]]) { a.rect(x + dx, y + dy, 2, 2, '#fff4fb'); a.set(x + dx + 1, y + dy + 1, '#f2b6d8'); } return; }
    for (const [dx, dy] of [[-5, -5], [2, -8], [-4, -13], [4, -14], [4, -3]]) { a.way([[x + dx, y + dy - 2], [x + dx + 0.6, y + dy + 1], [x + dx + 2, y + dy + 3]], 2, GREENS[4]); a.set(x + dx, y + dy - 2, R.leaf[1]); a.set(x + dx + 1, y + dy + 2, GREENS[2]); }
  } },
  radishes: { apart: 9, draw(a, x, y, when, n) {
    if (when === 1) { sprout(a, x, y, 2); return; }
    blades(a, x, y - (when === 3 ? 3 : 0), when === 2 ? [[-3, 5], [3, 5], [0, 6]] : [[-4, 5], [4, 5], [-1.5, 6], [2, 6]], R.leaf, 2.4);
    if (when === 3) { ball(a, x + 0.5, y - 1.4, 3.1, ['#8e2a4c', '#c43c63', '#ea5a7d', '#ff8ea6', '#ffd3dc'], 2.6); a.set(x, y + 1, '#fff2f4'); }
  } },
  lettuces: { apart: 15, draw(a, x, y, when, n) {
    const ramp = ['#2f7d43', '#4a9c49', '#74bf55', '#a0d868', '#c9ec8c', '#eaf8bd'];
    if (when === 1) { sprout(a, x, y, 2, ramp); return; }
    const r = when === 2 ? 4 : 6.2;
    // Its leaves lie round its heart, those at the back first, and are ruffled at their edges.
    const wave = (px, py) => mod(px + py * 2 + n, 3) * 0.55;
    for (const [dx, dy, q, k] of [[-0.5, -0.95, 0.5, 2], [0.5, -0.95, 0.5, 1.6], [-0.85, -0.5, 0.52, 2.6], [0.85, -0.5, 0.52, 1.8], [-0.45, -0.2, 0.5, 3], [0.45, -0.2, 0.5, 2.4]]) { const [cx, cy, e] = [x + dx * r, y + dy * r, q * r]; a.fill(cx - e - 1, cy - e - 1, cx + e + 1, cy + e + 1, (px, py) => Math.hypot(px + 0.5 - cx, (py + 0.5 - cy) * 1.25) < e - 0.6 + wave(px, py), (px, py) => tone(ramp, k + (Math.hypot(px + 0.5 - cx, (py + 0.5 - cy) * 1.25) > e - 1 ? 1.2 : 0) - (py - cy) * 0.18)); }
    a.disc(x, y - r * 0.62, r * 0.5, r * 0.44, (px, py) => tone(ramp, 4.2 - (py - y + r * 0.62) * 0.5 - (px - x) * 0.2)); a.set(x, y - r * 0.5, ramp[2]); a.set(x + 1, y - r * 0.7, ramp[3]);
  } },
  strawberries: { apart: 14, draw(a, x, y, when, n) {
    if (when === 1) { sprout(a, x, y, 2); return; }
    for (const [dx, dy, r] of when === 2 ? [[-3, -2, 2.4], [3, -2, 2.4], [0, -4, 2.6]] : [[-4.6, -5, 3], [4.6, -5, 3], [-2, -8, 3], [2.6, -8, 3], [0, -4, 3]]) leaf(a, x + dx, y + dy, r, 2.2 + at(n, dx + 9));
    if (when === 2) { for (const [dx, dy] of [[-2, -5], [3, -3]]) { a.disc(x + dx, y + dy, 1.6, 1.6, '#fffdf4'); a.set(x + dx, y + dy, R.gold[3]); } return; }
    for (const [dx, dy] of [[-5, -3], [2, -5], ...(n % 2 ? [[-2, 0]] : [[5, 0]])]) letters(a, x + dx, y + dy, ['.gGg.', 'rRrRD', 'RyRrD', '.RRy.', '..D..'], BERRY);
  } },
  sunflowers: { apart: 16, draw(a, x, y, when, n) {
    if (when === 1) { sprout(a, x, y, 5); return; }
    const high = (when === 2 ? 14 : 23) + Math.round((at(n, 3) - 0.5) * 5);
    a.way([[x, y], [x + 0.6, y - high * 0.6], [x, y - high]], 1.8, R.leaf[2]);
    for (const [dx, dy] of [[-3.4, -5], [3.6, -8], ...(when === 3 ? [[-3.4, -12], [3.4, -15]] : [])]) leaf(a, x + dx, y + dy, 3, 3);
    if (when === 2) { ball(a, x, y - high, 2.8, R.leaf, 3); a.rect(x - 1, y - high - 2, 2, 1, R.gold[4]); return; }
    const c = y - high - 1;
    for (let k = 0; k < 11; k++) { const q = (k / 11) * Math.PI * 2; a.disc(x + Math.cos(q) * 4.4, c + Math.sin(q) * 4.2, 1.9, 1.9, tone(R.gold, 3.8 - Math.sin(q) * 0.8 - Math.cos(q) * 0.4)); }
    a.disc(x, c, 3, 2.9, (px, py) => tone(R.bark, 2.4 - (py - c) * 0.3 + (mod(px + py, 2) ? 0.7 : 0)));
  } },
  beans: { apart: 17, draw(a, x, y, when, n) {
    for (const [d, k] of [[-5, 4], [5, 3], [0, 2]]) a.way([[x + d, y], [x - d * 0.12, y - 23]], 1.1, R.wood[k]);
    if (when === 1) { sprout(a, x - 4, y, 3); sprout(a, x + 4, y, 3); return; }
    const high = when === 2 ? 14 : 22;
    for (let k = 0; k < high / 2.2; k++) { const w = 5 * (1 - (k * 2.2) / 26); leaf(a, x + Math.sin(k * 2.1 + n) * w, y - 2 - k * 2.2, 2.6, 2.4 + (k % 3) * 0.7); }
    for (const [dx, dy] of when === 2 ? [[-3, -5], [2, -9], [-1, -13]] : [[0, -20], [3, -16]]) a.rect(x + dx, y + dy, 2, 2, (px) => (px === Math.round(x + dx) ? '#ff7a5c' : '#d8433f'));
    if (when === 3) for (const [dx, dy, l] of [[-5, -10, 6], [-2, -6, 6], [2, -11, 7], [5, -6, 6], [0, -15, 6]]) { a.rect(x + dx, y + dy, 1, l, GREENS[4]); a.rect(x + dx + 1, y + dy + 1, 1, l - 1, GREENS[2]); }
  } },
  tomatoes: { apart: 14, draw(a, x, y, when, n) {
    a.rect(x, y - [0, 10, 14, 17][when], 1, [0, 10, 14, 17][when], R.wood[4]);
    if (when === 1) { sprout(a, x - 1, y, 3); return; }
    for (let k = 0; k < (when === 2 ? 5 : 7); k++) leaf(a, x + (k % 2 ? 3 : -2.6) + at(n, k) - 0.5, y - 2 - k * 2.2, 3, 2.6 + (k % 3) * 0.6);
    if (when === 2) { for (const [dx, dy] of [[-3, -5], [3, -8]]) a.rect(x + dx, y + dy, 2, 2, '#ffe06a'); return; }
    for (const [dx, dy, r] of [[-4, -3, 2.3], [3, -5, 2.5], [-3, -9, 2.3], [3, -12, 2], [-1, -14, 1.8]]) ball(a, x + dx, y + dy, r, n % 4 === 3 && dx > 0 ? ORANGE : ['#8e2632', '#c93a3a', '#ec5a48', '#f4775f', '#ffb59a'], 2.4);
  } },
  peppers: { apart: 14, draw(a, x, y, when, n) {
    if (when === 1) { sprout(a, x, y, 3); return; }
    for (const [dx, dy, r] of when === 2 ? [[-2.4, -4, 2.6], [2.6, -4, 2.6], [0, -7, 2.8]] : [[-4, -4, 3], [4, -4, 3], [-2.6, -8, 3], [2.8, -8, 3], [0, -11, 2.8]]) leaf(a, x + dx, y + dy, r, 2.4 + at(n, dx + 9) * 1.4);
    if (when === 2) { a.rect(x - 2, y - 6, 2, 2, '#fffdf4'); a.rect(x + 2, y - 4, 2, 2, '#fffdf4'); return; }
    for (const [dx, dy, k] of [[-4, -3, 0], [1, -4, 1], [5, -7, 2], [-2, -9, 1]]) { const ramp = [['#9c2a34', '#d8433f', '#f87a5c'], ['#c07a1e', '#f0b32e', '#ffe07a'], ['#3f8f4c', '#72bd5a', '#b9e488']][(k + n) % 3]; a.rect(x + dx - 1, y + dy - 2, 4, 5, (px) => ramp[px < x + dx ? 2 : px < x + dx + 2 ? 1 : 0]); a.rect(x + dx, y + dy + 3, 2, 1, ramp[0]); a.rect(x + dx, y + dy - 3, 1, 1, R.leaf[1]); }
  } },
  corn: { apart: 13, draw(a, x, y, when, n) {
    if (when === 1) { blades(a, x, y, [[-2, 5], [2, 5], [0, 7]], R.leaf, 1.6); return; }
    const high = (when === 2 ? 14 : 23) + Math.round((at(n, 2) - 0.5) * 4);
    a.rect(x, y - high, 2, high, (px) => R.leaf[px === x ? 4 : 2]);
    for (let k = 0; k < (when === 2 ? 4 : 6); k++) { const s = k % 2 ? 1 : -1; const h = y - 2 - k * 3.4; a.way([[x + 0.5, h], [x + s * 4, h - 4], [x + s * 7.5, h - 1.5]], (t) => 2 * (1.1 - t), tone(R.leaf, 2.6 + (k % 3) * 0.8)); }
    if (when === 2) return;
    for (const d of [-2, 0, 2, 3.4]) a.way([[x + 0.6, y - high], [x + 0.6 + d, y - high - 4]], 1, R.thatch[4]);
    for (const [dx, dy] of [[-3, -9], [3, -13]]) { a.disc(x + dx + 0.5, y + dy, 1.9, 3.6, (px, py) => tone(R.gold, 4.2 - (px - x - dx) * 0.8 + (mod(py, 2) ? -0.5 : 0.3))); a.way([[x + dx + 1.8, y + dy + 4], [x + dx + 2.2, y + dy]], 1.6, GREENS[2]); a.way([[x + dx - 1, y + dy + 4], [x + dx - 1.4, y + dy + 1]], 1.4, GREENS[3]); }
  } },
  pumpkins: { apart: 21, draw(a, x, y, when, n) {
    if (when === 1) { sprout(a, x, y, 2); return; }
    a.way([[x - 8, y], [x - 3, y - 3], [x + 9, y - 1]], 1.2, R.leaf[2]);
    for (const [dx, dy, r] of [[-8, -3, 3], [8, -3, 3.2], [2, -4, 2.8], ...(when === 2 ? [[-3, -5, 3]] : [])]) leaf(a, x + dx, y + dy, r, 3.2);
    if (when === 2) { a.disc(x - 3, y - 6, 2, 1.8, R.gold[4]); a.set(x - 3, y - 6, R.gold[2]); ball(a, x + 3, y - 2, 2.2, GREENS, 2); return; }
    a.disc(x, y - 4.4, 7.4, 5.4, (px, py) => tone(ORANGE, 2.7 - Math.abs(Math.sin((px + 0.5 - x) * 0.86)) * 1.1 - (px - x) * 0.09 - (py - y + 4.4) * 0.16)); a.rect(x - 4, y - 8, 2, 1, ORANGE[4]); a.rect(x - 1, y - 12, 2, 3, R.leaf[1]); a.set(x + 1, y - 12, R.leaf[2]);
  } },
  cabbages: { apart: 15, draw(a, x, y, when, n) {
    if (when === 1) { sprout(a, x, y, 2, GREENS); return; }
    const r = when === 2 ? 4.2 : 6.4;
    for (let k = 0; k < 7; k++) { const q = (k / 7) * Math.PI * 2 + n; a.disc(x + Math.cos(q) * r * 0.55, y - r * 0.55 + Math.sin(q) * r * 0.34, r * 0.6, r * 0.5, (px, py) => tone(GREENS, 1.6 + (k % 3) * 0.6 - (py - y + r * 0.5) * 0.16)); }
    a.disc(x, y - r * 0.62, r * 0.52, r * 0.44, (px, py) => tone(GREENS, 4 - (py - y + r * 0.62) * 0.4 - (px - x) * 0.16)); a.rect(x, y - r * 0.95, 1, r * 0.6, GREENS[5]);
  } },
  carrots: { apart: 9, draw(a, x, y, when, n) {
    if (when === 1) { blades(a, x, y, [[-1.6, 3], [1.6, 3]], R.leaf, 1); return; }
    const high = when === 2 ? 7 : 9; const from = y - (when === 3 ? 3 : 0);
    for (const d of [-3.4, -1.6, 0, 1.6, 3.4]) { a.way([[x, from], [x + d * 0.6, from - high * 0.6], [x + d * 1.2, from - high + Math.abs(d)]], 1.1, tone(R.leaf, 2.6 + at(n, d + 4) * 1.8)); a.set(x + d * 1.2 + 1, from - high + Math.abs(d) + 2, R.leaf[4]); }
    if (when === 3) { a.disc(x + 0.5, y - 1, 2.6, 2.6, (px, py) => tone(ORANGE, 2.8 - (py - y + 1) * 0.5 - (px - x) * 0.4)); a.set(x - 1, y - 2, ORANGE[4]); }
  } },
  leeks: { apart: 9, draw(a, x, y, when, n) {
    if (when === 1) { a.rect(x, y - 5, 1, 6, GREENS[3]); a.set(x + 1, y - 4, GREENS[2]); return; }
    const high = when === 2 ? 9 : 15; const ramp = ['#2c6a5a', '#3f8a6c', '#62ab82', '#93cda0', '#c6ebc4'];
    blades(a, x + 0.5, y - high * 0.42, [[-4.6, high * 0.42], [4.6, high * 0.42], [-2.4, high * 0.56], [2.6, high * 0.56], [0, high * 0.6]], ramp, 2);
    a.rect(x - 1, y - high * 0.45, 3, high * 0.45 + 1, (px, py) => (py > y - high * 0.26 ? ['#ffffff', '#f3f6e4', '#cfdcc4'] : ['#d9f0c8', '#b4dcae', '#86bd90'])[px - Math.round(x - 1)] || '#cfdcc4');
  } },
  kale: { apart: 14, draw(a, x, y, when, n) {
    const ramp = n % 2 ? ['#3c2f5a', '#5a4680', '#7d62a4', '#a386c4', '#cdb4e2'] : ['#1f5b4c', '#2f7a5a', '#4a9a68', '#74ba7c', '#aad89a'];
    if (when === 1) { sprout(a, x, y, 3, ramp); return; }
    const high = when === 2 ? 6 : 11;
    a.rect(x, y - high * 0.6, 2, high * 0.6 + 1, GREENS[3]);
    // Its leaves are curled at their edges.
    for (const [dx, h] of when === 2 ? [[-2.6, 0.5], [3, 0.5], [0, 0.9]] : [[-5, 0.34], [5.4, 0.34], [-3.6, 0.72], [4, 0.72], [0.4, 1]]) { const [cx, cy] = [x + dx, y - high * h]; const r = when === 2 ? 2.8 : 3.4; a.fill(cx - r - 1, cy - r - 1, cx + r + 1, cy + r + 1, (px, py) => Math.hypot(px + 0.5 - cx, (py + 0.5 - cy) * 1.15) < r - 0.4 + mod(px + py + n, 2) * 0.9, (px, py) => tone(ramp, 2.6 - (py - cy) * 0.45 - (px - cx) * 0.2 + (mod(px * 2 + py, 3) === 0 ? 0.9 : 0))); }
  } },
  turnips: { apart: 11, draw(a, x, y, when, n) {
    if (when === 1) { sprout(a, x, y, 2); return; }
    blades(a, x, y - (when === 3 ? 5 : 0), when === 2 ? [[-3.4, 5], [3.4, 5], [0, 7]] : [[-4, 5], [4, 5], [-1.6, 7], [2, 7]], R.leaf, 2.2);
    if (when === 3) { a.disc(x + 0.5, y - 2.6, 3.9, 3.4, (px, py) => (py < y - 3 ? tone(['#7c4a8c', '#a566b0', '#cf94d2', '#ecc6ec'], 2 - (px - x) * 0.35 - (py - y + 5) * 0.2) : tone(['#c9b6c4', '#efe4ea', '#ffffff'], 1.8 - (px - x) * 0.4))); }
  } },
};

/** How long a row of them is, and how high its board. */
const ROW = { wide: 116, tall: 36, foot: [58, 32] };
/** A whole row of [kind], [when] weeks after it was sown. */
const row = (kind, when) => board(ROW.wide, ROW.tall, ROW.foot, (a) => {
  // All of the row is full, however far apart they would like to be.
  const { apart, draw } = PLANTS[kind]; const long = ROW.wide - 6 - apart; const many = Math.round(long / apart) + 1; const by = long / (many - 1);
  for (let n = 0; n < many; n++) draw(a, Math.round(3 + apart / 2 + n * by + (at(n, 1, 9) - 0.5) * 2), ROW.foot[1], when, n);
}, false);

/** One of each kind by itself, as it is on its stick, in the basket and in the paws of whoever brings it in: what is a letter of it is of what colour. */
const GREEN = { g: '#62a553', G: '#2f7d43', l: '#94c662', L: '#c9ec8c', w: '#f4fbe0' };
const ONES = {
  peas: [{ ...GREEN, d: '#3d8a48', P: '#e4f8b8' }, ['......dd.', '....dgld.', '..dglPLg.', '.dglPLgd.', 'dgPLlgd..', 'dgLlgd...', '.dddd....']],
  radishes: [{ ...GREEN, p: '#ffa0b4', P: '#ea5a7d', r: '#b83560', w: '#fff2f4' }, ['.l..g.l..', '.gG.Ggl..', '..gGGg...', '..pPPr...', '.pwPPPr..', '.pPPPPr..', '..PPPr...', '...Pr....', '...w.....']],
  lettuces: [{ ...GREEN }, ['...lLl...', '.glLwLlg.', 'glLlwlLlg', 'gLlLwLlLG', 'GlLlwlLlG', '.GgLwLgG.', '..GGgGG..']],
  strawberries: [BERRY, ['..gGg....', '.GgGgG...', '.rRGRRD..', 'rRyRRyRD.', 'rRRRyRRD.', '.RyRRRD..', '.DRRyRD..', '..DRRD...', '...DD....']],
  sunflowers: [{ y: '#ffe071', Y: '#f3c548', o: '#d9942c', b: '#7a4f41', B: '#553538' }, ['..y.y.y..', '.yYyYyYy.', 'yYbBbBbYy', '.yBbBbBY.', 'yYbBbBbYo', '.YBbBbBY.', 'oYbBbBbYo', '.oYoYoYo.', '..o.o.o..']],
  beans: [{ ...GREEN }, ['......lg.', '.L...lg..', '.Lg.lgG..', '..LglG...', '..LlG....', '..lGLg...', '.lG.Lg...', 'lG...Lg..', 'G.....G..']],
  tomatoes: [{ ...GREEN, r: '#ff8a6a', R: '#e8473f', D: '#ab2c38', w: '#ffd9c0' }, ['....G....', '..GgGgG..', '.rRGgGRD.', 'rwRRGRRRD', 'rwRRRRRRD', 'rRRRRRRRD', '.RRRRRRD.', '..DDDDD..']],
  peppers: [{ ...GREEN, r: '#ffe07a', R: '#f0b32e', D: '#bf7a1e', w: '#fff6cf' }, ['....GG...', '...Gg....', '.rRGGRR..', 'rwRRRRRD.', 'rwRRRRRD.', 'rRRDRRRD.', '.RRDRRD..', '.RRDRRD..', '..D.DD...']],
  corn: [{ ...GREEN, y: '#fff0a0', Y: '#f6cf52', o: '#dba02f' }, ['...yY....', '..yYyo...', '.lYyYol..', '.lyYyYlg.', 'llYyYogG.', 'lgyYyYgG.', '.lgYygG..', '.lggGG...', '..lGG....']],
  pumpkins: [{ G: '#2f7d43', g: '#62a553', l: ORANGE[4], o: ORANGE[3], O: ORANGE[2], D: ORANGE[1], d: ORANGE[0] }, ['....G....', '...Gg....', '.olGOODo.', 'olODOODOD', 'olODOODOD', 'oOODOODOD', '.OODOODd.', '..dddddd.']],
  cabbages: [{ g: GREENS[1], G: GREENS[0], l: GREENS[2], L: GREENS[3], w: GREENS[5] }, ['..lLLl...', '.lLwLLlg.', 'gLwLLwLlg', 'gLLLwLLlG', 'glLwLLLgG', '.glLLlgG.', '..gGGGG..']],
  carrots: [{ ...GREEN, l: '#94c662', o: ORANGE[3], O: ORANGE[2], D: ORANGE[1] }, ['..l.g.l..', '..gGgGg..', '...GgG...', '..oOOOD..', '..oOoOD..', '..oOOOD..', '...oOD...', '...OOD...', '....D....']],
  leeks: [{ g: '#62ab82', G: '#3f8a6c', l: '#b4dcae', L: '#d9f0c8', w: '#ffffff', c: '#dbe4cf' }, ['g.g...g..', 'gGg..gG..', '.gGg.gG..', '..gGgG...', '..lgGg...', '..Llg....', '..wLl....', '..wwc....', '..wwc....']],
  kale: [{ g: '#4a9a68', G: '#2f7a5a', L: '#8fd094', w: '#d5f0bd' }, ['..gLg.gL.', '.gLgLgLg.', 'gLgGgGgLg', '.gGgwgGg.', 'gLgGwGgLg', '.gGgwgGG.', '..GGwGG..', '....w....', '....w....']],
  turnips: [{ ...GREEN, p: '#e2b4e6', P: '#a566b0', q: '#7c4a8c', w: '#ffffff', c: '#d8c8d6' }, ['.l..g.l..', '.gG.Ggl..', '..gGG....', '..pPPq...', '.pPPPPq..', '.wwwwwc..', '..wwwc...', '...wc....', '...c.....']],
};
/** It by itself, its middle at the column [x] and its last row at [y]. */
const single = (a, kind, x, y) => { const [of, rows] = ONES[kind]; letters(a, x - 4, y - rows.length + 1, rows, of); };
/** A stick with a picture of what comes there. */
const stick = (kind) => board(17, 24, [8, 22], (a) => {
  a.rect(7, 12, 3, 11, (x) => R.wood[[4, 3, 2][x - 7]]);
  a.rect(1, 1, 15, 13, (x, y) => tone(R.cream, 4.4 - (y - 1) * 0.06 - (x - 1) * 0.03)); for (const [x, y] of [[1, 1], [15, 1], [1, 13], [15, 13]]) a.cells[y * a.wide + x] = null;
  single(a, kind, 8, 7 + Math.ceil(ONES[kind][1].length / 2));
});

// ---- the basket ------------------------------------------------------------------------------------------------------

/** What it has brought in, all of it in one basket: the three [kinds], and before them the basket itself. */
const wicker = (x, y) => tone(R.thatch, (mod(Math.floor(x / 2) + Math.floor(y / 2), 2) ? 3.6 : 2.4) + (mod(y, 2) ? -0.3 : 0.3));
const basket = () => board(30, 26, [15, 23], (a) => {
  a.way([[4, 13], [7, 4], [15, 1], [23, 4], [26, 13]], 2, (x) => tone(R.thatch, 3.4 - (x - 4) * 0.05));
  a.rect(5, 11, 20, 4, R.bark[1]);
});
const basketfront = () => board(30, 26, [15, 23], (a) => {
  a.cast(16, 23, 13, 2);
  a.poly([[3, 14], [27, 14], [24, 24], [6, 24]], (x, y) => { const c = wicker(x, y); return x > 21 ? mix(c, R.bark[1], 0.3) : c; });
  a.rect(2, 12, 26, 3, (x, y) => tone(R.thatch, 4.4 - (y - 12) * 0.9 - (mod(x, 4) === 3 ? 0.8 : 0)));
});

// ---- the lookout -----------------------------------------------------------------------------------------------------

/**
 * The lookout: how far the front edge of its floor is over the grass, and how far behind that whoever is up there stands: at the
 * head of the ladder, which goes up beside its middle. Its telescope is on the other side of that. Under its roof there is room for
 * the buddy with a hat on, and for a hop of that.
 */
const LOOKOUT = { floor: 62, behind: 7, ladder: -11, telescope: 9 };
/** Its board, and the middle of that on the grass. */
const [HIGH, BROAD, CX, GROUND] = [140, 88, 44, 134];
/** The first row of the front edge of its floor. */
const EDGE = GROUND - LOOKOUT.floor + 1;
/** So much of its floor is to be seen from above. */
const DEEP = 8;
/** Where its two posts are beside its middle, and from which row to which it has a roof. */
const POST = 25;
const [PEAK, EAVE] = [EDGE - 65, EDGE - 43];

const pole = (a, [x0, y0], [x1, y1], w, k) => a.way([[x0, y0], [x1, y1]], w, wood(k, 3));
/** Its rail, along the front of the floor, and the ladder that comes up there. It is so low that the smallest of them looks over it. */
const RAIL = 9;
function rail(a) {
  const [x0, x1, top] = [CX - POST - 2, CX + POST + 3, EDGE - RAIL];
  for (let x = x0 + 3; x < x1 - 2; x += 6) a.rect(x, top + 2, 2, RAIL - 2, (px) => tone(R.wood, px === x ? 3.6 : 2.4));
  a.rect(x0, top, x1 - x0, 3, wood(4)); a.rect(x0, top, x1 - x0, 1, R.wood[5]);
  for (const d of [-7, 6]) { const x = CX + LOOKOUT.ladder + d; a.rect(x, top - 2, 2, RAIL + 4, (px) => R.wood[px === x ? 4 : 2]); a.rect(x, top - 3, 2, 1, R.wood[5]); }
}
/** It with so many of its five steps done: its four legs; the floor; ladder and rail; the roof; its lantern and the telescope. */
const tower = (step) => board(BROAD, HIGH, [CX, GROUND], (a) => {
  a.cast(CX + 2, GROUND - 1, 34, 4);
  // The legs at the back, and what holds the four of them together.
  for (const d of [-1, 1]) pole(a, [CX + d * 20, EDGE - (step > 1 ? 0 : 3)], [CX + d * 23, GROUND - 5], 3, 1.5);
  if (step > 3) for (const d of [-1, 1]) a.rect(CX + d * 20 - 1, EAVE, 3, EDGE - EAVE, wood(1.7, 3));
  if (step > 2) { a.rect(CX - 20, EDGE - DEEP - 9, 40, 2, R.wood[2]); for (let x = CX - 16; x < CX + 18; x += 7) a.rect(x, EDGE - DEEP - 7, 1, 7, R.wood[1]); }
  if (step > 1) for (const [y0, y1] of [[EDGE + 8, EDGE + 32], [EDGE + 34, EDGE + 57]]) { a.way([[CX - 26, y0], [CX + 27, y1]], 1.8, R.wood[2]); a.way([[CX + 26, y0], [CX - 27, y1]], 1.8, R.wood[1]); }
  else a.way([[CX - 27, EDGE + 30], [CX + 27, EDGE + 28]], 2.2, wood(2.4, 6));
  for (const [d, k] of [[-1, 3.6], [1, 2.9]]) { pole(a, [CX + d * 25, EDGE - (step > 1 ? 0 : 3)], [CX + d * 30, GROUND], 4.4, k); if (step < 2) a.disc(CX + d * 25, EDGE - 3.5, 2.6, 1.4, R.wood[5]); }
  if (step < 2) return;
  // The floor: some of it from above, and its edge.
  a.rect(CX - 30, EDGE - DEEP, 60, DEEP, (x, y) => (mod(x - CX + Math.round((x - CX) * (EDGE - y) * 0.02), 6) === 0 ? R.wood[2] : tone(R.wood, 3.6 + (at(Math.floor((x - CX) / 6), 1, 6) - 0.5) * 0.9 - (y < EDGE - DEEP + 1 ? 0.8 : 0))));
  a.rect(CX - 32, EDGE, 64, 6, wood(3.4)); a.rect(CX - 32, EDGE, 64, 1, R.wood[5]); a.rect(CX - 32, EDGE + 5, 64, 1, R.wood[1]); a.rect(CX - 28, EDGE + 6, 56, 2, (x, y) => mix(a.get(x, y), '#2a1d3a', 0.35));
  if (step < 3) return;
  const at0 = CX + LOOKOUT.ladder;
  for (let y = EDGE + 9; y < GROUND - 2; y += 6) a.rect(at0 - 5, y, 11, 2, (x, py) => tone(R.wood, py === y ? 4.6 : 3));
  for (const x of [at0 - 7, at0 + 6]) a.rect(x, EDGE, 2, GROUND - EDGE, (px, y) => tone(R.wood, (px === x ? 4.3 : 2.6) + (at(px, y >> 2, 3) - 0.5) * 0.8));
  if (step > 4) telescope(a, CX + LOOKOUT.telescope, EDGE - 4);
  rail(a);
  if (step < 4) return;
  for (const [d, k] of [[-1, 3.6], [1, 2.8]]) a.rect(CX + d * POST - 1, EAVE, 3, EDGE - EAVE, wood(k, 3));
  // The roof: out in a bow to its eaves, with a star on top of it.
  const half = (y) => 2 + 36 * ((y - PEAK) / (EAVE - PEAK)) ** 1.35;
  a.fill(0, PEAK, BROAD, EAVE, (x, y) => Math.abs(x + 0.5 - CX) < half(y + 1), (x, y) => { const row = Math.floor((y - PEAK) / 4); const v = mod(y - PEAK, 4); const u = mod(x - CX + (row % 2) * 3, 6); return v === 3 || (v === 2 && (u === 0 || u === 5)) ? R.teal[1] : tone(R.teal, 3.5 - (x - CX + 10) * 0.032 + (at(Math.floor((x - CX + (row % 2) * 3) / 6), row, 4) - 0.5) * 1.1 + (v === 0 ? 0.6 : 0)); });
  a.rect(CX - 37, EAVE, 75, 2, (x, y) => R.teal[y === EAVE ? 2 : 0]); a.rect(CX - POST, EAVE + 2, 2 * POST, 2, R.wood[1]);
  if (step > 4) lantern(a, CX - 34, EAVE + 2);
});
/** Whether [x, y] is on its floor under the roof. */
const inside = (x, y) => y > EAVE + 1 && y < EDGE && Math.abs(x - CX) < POST + 4;
/** The same in its season. On its roof is a star, which no snow lies on, and there is none under that roof. */
const lookout = (step, cold) => {
  const a = tower(step);
  if (cold) snowed(a, (x, y) => step < 4 || !inside(x, y));
  return step < 4 ? a : a.stamp(board(9, 9, [4, 4], (b) => star(b, 4, 4)), CX - 4, PEAK - 8);
};
/** By night it is as golden as by day, and shines a little. */
function star(a, x, y) {
  letters(a, x - 3, y - 3, ['...g...', '...g...', 'yyggggo', '.yyggo.', '.yygoo.', '.y...o.'], { y: '#fff0a0', g: '#ffd25a', o: '#dd9a2c' }, { y: '#fff3b8', g: '#ffd873', o: '#e0a544' });
  a.glow(x + 0.5, y + 0.5, 15, 0.5, '#ffe08a');
}
/** Its foot is where the middle one of its three legs stands. It looks up to the right, and its gold has some light in it by night. */
function telescope(a, x, y) {
  const along = (px, py) => py - y + 23 + (px - x) * 0.7;
  const gold = (k, much) => (px, py) => tone(R.gold, k - along(px, py) * much); const dusk = (f) => (px, py) => mix(moonlit(f(px, py)), f(px, py), 0.34);
  for (const [d, k] of [[-7, 3], [7, 1], [1, 2]]) a.way([[x, y - 19], [x + d, y]], 2, R.iron[k]);
  a.way([[x - 11, y - 15], [x - 4, y - 20]], 3.4, (px, py) => tone(R.iron, 3.6 - along(px, py) * 0.8));
  a.way([[x - 4, y - 20], [x + 8, y - 28.4]], 6.4, gold(3.7, 0.62), dusk(gold(3.7, 0.62)));
  a.way([[x + 8, y - 28.4], [x + 12.4, y - 31.4]], 8.6, gold(4.4, 0.5), dusk(gold(4.4, 0.5)));
  for (const [dx, half, c] of [[-3.8, 3.2, R.bark[1]], [7, 4.2, R.bark[1]], [13.2, 4, R.iron[1]], [14.4, 3, R.sea[4]]]) a.way([[x + dx - half * 0.57, y - 23 - dx * 0.7 - half * 0.82], [x + dx + half * 0.57, y - 23 - dx * 0.7 + half * 0.82]], 1.3, c);
  a.disc(x, y - 20, 2.4, 2.4, R.iron[3]); a.set(x - 1, y - 21, R.iron[5]);
}
/** A lantern that hangs from ([x], [y]). */
function lantern(a, x, y) {
  a.rect(x, y, 1, 4, R.iron[1]); a.rect(x - 3, y + 4, 7, 2, (px, py) => R.iron[py === y + 4 ? 3 : 1]); a.rect(x - 3, y + 6, 7, 7, (px) => (px === x - 3 || px === x + 3 ? R.iron[2] : '#ffe3a0'), (px) => (px === x - 3 || px === x + 3 ? R.iron[2] : '#ffedb0')); a.rect(x - 3, y + 13, 7, 2, (px, py) => R.iron[py === y + 13 ? 2 : 1]);
  a.glow(x + 0.5, y + 9.5, ...LIGHT);
}
/** How far its light goes, how much of it there is, and its colour. */
const LIGHT = [27, 0.5, '#ffc46b'];

// ---- what it has in its paws ------------------------------------------------------------------------------------------
// Each for one that looks to the right, but what goes along the bed with it: that is for one that looks to the left (toys.js).

/** Its can, held by the middle of its handle at ([x], [y]) and leaning over by [lean]. */
function canAt(a, x, y, lean) {
  const [c, s] = [Math.cos(lean), Math.sin(lean)];
  const to = (p, q) => [x + p * c - q * s, y + p * s + q * c];
  a.way([to(5, 10), to(11, 4), to(14, -2)], 2.2, R.teal[2]); a.way([to(12.4, -4), to(16.4, -0.4)], 2, R.teal[4]);
  a.way([to(-4, 6), to(-3.4, 1), to(0, 0), to(3.4, 1.6), to(4, 5)], 1.4, R.teal[1]);
  a.poly([to(-5, 4.6), to(5, 4.6), to(6, 13), to(-6, 13)], (px, py) => { const p = (px + 0.5 - x) * c + (py + 0.5 - y) * s; const q = -(px + 0.5 - x) * s + (py + 0.5 - y) * c; return tone(R.teal, q < 6 ? 5 : q > 12 ? 1.4 : 3.9 - (p + 5) * 0.19 - (q > 8.4 && q < 9.8 ? 0.8 : 0)); });
}
const FEET = [36, 40];
/** As it goes along, the can hangs down. */
const can = () => turned(board(82, 48, FEET, (a) => canAt(a, FEET[0] + 17, FEET[1] - 15, 0.06)));
/** Over the bed, and the water falls in drops: from where that comes out of it to where it falls, so many pictures of that. */
const POURS = 6;
const pours = () => frames(POURS, 82, 48, FEET, (a, t, i) => canAt(a, FEET[0] + 18, FEET[1] - 22 - (i % 3 === 1 ? 1 : 0), 0.34)).map((a, i) => {
  const [x, y] = [FEET[0] + 32, FEET[1] - 19];
  // Onto the first row of what grows there: it goes no further down than that.
  for (let k = 0; k < 18; k++) { const u = mod(i / POURS + at(k, 3), 1); const c = k % 3 ? ['#78c8ec', '#8fc4e8'] : ['#ffffff', '#ffffff']; a.rect(x + (k % 4) - 1 + (1 + (k % 5) * 2.1) * u, y - 4 + (k % 3) - 2 * u + 8.4 * u * u, 1, u > 0.4 ? 3 : 2, ...c); }
  // Where it comes down it splashes.
  for (let k = 0; k < 5; k++) if ((i + k) % 3 === 0) a.set(x + 1 + k * 2.6, y + 5 - (k % 2), '#d5eee8', '#b9d6f0');
  return turned(a);
});
/** Its spade: down into the ground, deeper, up with some of that, and that flies off beside it. How far it leans, how far down it is, and what is on it. */
const DIGS = [[0.3, 0, 0], [0.3, 2, 0], [0.3, 3, 0], [0.75, -5, 1], [1.3, -8, 1], [1.6, -9, 2], [1, -6, 0]];
const spade = () => frames(DIGS.length, 66, 56, [18, 48], (a, t, i) => {
  const [lean, down, load] = DIGS[i]; const [hx, hy] = [18 + 13, 48 - 17 + down];
  const [c, s] = [Math.sin(lean), Math.cos(lean)]; const on = (k, side = 0) => [hx + c * k - s * side, hy + s * k + c * side];
  // What is in the ground is not to be seen.
  const seen = (x, y) => i > 2 || y < 48;
  a.way([on(-2), on(13)], 2, (x, y) => (seen(x, y) ? tone(R.wood, 4.2 - at(x, y >> 1, 3) * 1.2) : null)); a.way([on(-3, -2.4), on(-3, 2.4)], 2, R.wood[2]);
  a.poly([on(12, -3.4), on(12, 3.4), on(18, 3.2), on(20.5, 0), on(18, -3.2)], (x, y) => (seen(x, y) ? tone(R.iron, 4.3 - (x - hx - c * 16) * 0.35) : null));
  if (load === 1) { const [x, y] = on(16, -3.5); a.disc(x, y, 4.4, 2.8, (px, py) => tone(EARTH, 3.2 - (py - y) * 0.7)); }
  if (load === 2) for (const [dx, dy, r] of [[8, -9, 2.2], [12, -5, 1.6], [4, -12, 1.5], [14, -11, 1.3], [10, -14, 1]]) { const [x, y] = on(16); a.disc(x + dx - 4, y + dy + 3, r, r * 0.85, (px, py) => tone(EARTH, 3.4 - (py - y - dy) * 0.5)); }
});
/** Where its spade goes in: a hole, and what came out of that in a heap beside it. */
const pit = (cold) => board(48, 20, [16, 13], (a) => {
  a.disc(16, 12, 13, 4.6, (x, y) => tone(cold && at(x >> 1, y, 4) > 0.72 ? SNOW : EARTH, 1.4 + (rough(x / 4, y / 2, 5) - 0.5) * 2)); a.disc(15, 12.6, 8, 2.6, EARTH[0]);
  a.fill(24, 2, 46, 15, (x, y) => ((x + 0.5 - 35) / 10.5) ** 2 + ((y + 0.5 - 14) / 9.6) ** 2 < 1 + (at(x >> 1, y >> 1, 3) - 0.5) * 0.3 && y < 15, (x, y) => tone(EARTH, 3.6 - (y - 6) * 0.24 - (x - 32) * 0.07 + (at(x >> 1, y >> 1, 5) - 0.5) * 1.8));
  if (cold) a.rect(31, 4, 7, 1, SNOW[5]);
}, false);
/** Seeds out of their bag, a few at a time. */
const SOWS = 6;
const seeds = () => frames(SOWS, 60, 48, [18, 40], (a, t, i) => {
  const [x, y] = [18 + 13, 40 - 19 - (i % 3 === 1 ? 1 : 0)]; const [c, s] = [Math.cos(1.95), Math.sin(1.95)]; const to = (p, q) => [x + p * c - q * s, y + p * s + q * c];
  a.poly([to(-3.6, -5), to(3.6, -5), to(4, 5), to(-4, 5)], (px, py) => tone(R.cream, 4.6 - (py - y + 4) * 0.16)); a.poly([to(-3.6, -7), to(3.6, -7), to(3.6, -4.6), to(-3.6, -4.6)], R.red[3]);
  a.disc(x - 1.4, y - 1, 1.5, 1.2, R.leaf[4]); a.disc(x + 1.2, y - 1.4, 1.5, 1.2, R.leaf[3]); a.rect(x - 0.4, y - 0.4, 1, 3, R.leaf[2]);
}).map((a, i) => {
  const [x, y] = [18 + 21, 40 - 17]; for (let k = 0; k < 13; k++) { const u = mod(i / SOWS + at(k, 5), 1); a.rect(x + (k % 3) + (1 + (k % 5) * 2) * u, y + (k % 3) - 1 + 7 * u * u, 1 + (k % 4 === 0), 1, ...(k % 2 ? ['#fbe6b4', '#d8c69a'] : ['#e2b878', '#b99a72'])); }
  return a;
});
/** Boards in the grass before it, and what holds them together: the uppermost is being nailed. */
const boards = () => board(60, 14, [6, 11], (a) => {
  a.cast(38, 11, 20, 2);
  for (const [x, y, w, k] of [[19, 7, 36, 2.7], [16, 3, 39, 3.8]]) { a.rect(x, y, w, 4, wood(k)); a.rect(x, y, w, 1, tone(R.wood, k + 1.2)); a.rect(x, y + 3, w, 1, tone(R.wood, k - 1.6)); a.rect(x + w - 2, y, 2, 4, (px, py) => R.wood[py % 2 ? 5 : 3]); }
  for (const x of [33, 47]) a.rect(x, 1, 2, 3, (px, py) => R.iron[py < 2 ? 4 : 2]);
});
/** What is before the buddy while it is up there: the rail with the head of the ladder, cut out of the lookout, and the light of its lantern. No snow lies on it: there is a roof over that. */
const before = () => {
  const [a, all] = [board(BROAD, HIGH, [CX + LOOKOUT.ladder, EDGE - LOOKOUT.behind], rail, false), tower(5)];
  a.cells.forEach((c, i) => { if (c) a.cells[i] = all.cells[i]; });
  a.glows.push(...all.glows);
  return a;
};

/** The kinds that grow under glass, and where the three sticks are, from the middle of the bed: each in one of the panes. */
const HARDY = ['leeks', 'kale', 'lettuces', 'turnips'];
const STICKS = [-46, 0, 46];

/**
 * What looks another way in each season: the bed and the lookout, with snow on them in winter; and what there is only then: the
 * glass, all that is under that, and what was sown before the snow came and has that on it now. In a winter without snow that is
 * as it always is.
 */
const inSeason = (season) => {
  const cold = season === 'winter';
  const [rows, sticks] = [(kinds, as) => kinds.flatMap((kind) => [1, 2, 3].map((when) => [`${kind} ${when}`, as(row(kind, when))])), (kinds, as) => kinds.map((kind) => [`stick ${kind}`, as(stick(kind))])];
  const others = Object.keys(PLANTS).filter((kind) => !HARDY.includes(kind));
  return {
    'bed dug': dug(cold), bed: bed(cold),
    ...Object.fromEntries([1, 2, 3, 4, 5].map((step) => [`lookout ${step}`, lookout(step, cold)])),
    ...((cold || season === 'bare') && {
      'bed warm': warm(bed(cold, true), FOOT - BED.earth[1]), 'glass shut': glass(cold), 'glass open': lids(),
      ...Object.fromEntries([...rows(HARDY, warm), ...sticks(HARDY, warm), ...(cold ? [...rows(others, snowed), ...sticks(others, snowed)] : [])]),
    }),
  };
};
/** All else of it. */
const builds = () => ({
  ...Object.fromEntries(Object.keys(PLANTS).flatMap((kind) => [1, 2, 3].map((when) => [`${kind} ${when}`, row(kind, when)]))),
  ...Object.fromEntries(Object.keys(ONES).flatMap((kind) => [[`stick ${kind}`, stick(kind)], [`one ${kind}`, board(11, 12, [5, 10], (a) => single(a, kind, 5, 10))]])),
  basket: basket(), 'basket front': basketfront(), can: can(), pours: pours(), spade: spade(), pit: pit(false), 'pit snow': pit(true), seeds: seeds(), boards: boards(), rail: before(),
});

module.exports = { BED, PLANTS, STICKS, LOOKOUT, builds, inSeason, all: (season) => ({ ...builds(), ...inSeason(season) }) };
