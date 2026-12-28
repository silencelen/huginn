'use strict';
/**
 * What the buddy gets up to at home by itself (lib/buddy/doings.js): all it has with it for that, and what it leaves lying there. Where each of
 * them stands, and which picture of it is there when, is in lib/buddy/scenes.js.
 */
const { R, BAYER, tone, mix, at, board, frames } = require('./kit');

const flat = false;
/** One picture that never moves. */
const one = (...a) => [board(...a)];
const AUTUMN = ['#8a3b22', '#b5542a', '#d9772f', '#eb9c3c', '#f4c25a', '#a8652c'];
const SNOW = ['#7f9bc8', '#97b2d8', '#b4c9e6', '#d6e3f3', '#f6fafd'];
const ROPE = ['#c9ad78', '#e8d3a0'];

// ---- the swing ---------------------------------------------------------------------------------------------------------------

/**
 * Its swing as it goes to and fro: from the one end to the other in so many pictures, whose foot is where it hangs. The ropes are so long on a
 * young oak, and on an old one. The one that is further away is behind who sits there.
 */
const SWINGS = Object.freeze({ many: 25, far: 0.66, long: [27, 50] });
const swung = (i) => SWINGS.far * Math.sin(((i / (SWINGS.many - 1)) * 2 - 1) * (Math.PI / 2));
const swing = (long, near) => frames(SWINGS.many, 88, long + 12, [44, 2], (a, t, i) => {
  const turn = swung(i); const [x, y] = [44 + Math.sin(turn) * long, 2 + Math.cos(turn) * long]; const [dx, dy] = [Math.cos(turn) * 8, -Math.sin(turn) * 8];
  if (!near) { a.way([[38, 2], [x - dx, y - dy]], 1, ROPE[0]); return; }
  a.way([[50, 2], [x + dx, y + dy]], 1, ROPE[1]);
  a.way([[x - dx * 1.3, y - dy * 1.3], [x + dx * 1.3, y + dy * 1.3]], 1.4, R.wood[4]); a.way([[x - dx * 1.3, y - dy * 1.3 + 1.6], [x + dx * 1.3, y + dy * 1.3 + 1.6]], 1, R.wood[1]);
}, flat);
/** What it hangs on, where the oak has no bough for that yet: from the trunk to a little beyond where it hangs, which is its foot. */
const bough = (long) => one(long + 24, 26, [long + 8, 12], (a) => a.way([[1, 24], [long * 0.42, 14], [long + 8, 10], [long + 18, 6]], (t) => 6 - t * 3.4, (x, y) => tone(R.bark, 3.4 - (y - 10) * 0.22 - (x % 5 ? 0 : 1))));
/** The same where somebody has a nest on that side: it goes on from under that nest, as the one does on which the swing of that tree hangs (art/oak.js). */
const onward = () => one(30, 12, [9, 6], (a) => a.way([[1, 5], [12, 5], [27, 6]], (t) => 4 - t * 2, (x, y) => tone(R.bark, 3.4 - (y - 4) * 0.3 - (x % 5 ? 0 : 1))));

/** Leaves that fly up out of a heap and come down again, from where they fly. */
const flurry = () => frames(18, 124, 92, [62, 76], (a, t, i) => {
  const u = i * 0.085;
  for (let n = 0; n < 26; n++) {
    const [p, q] = [at(n, 1, 9) * 2 - 1, 0.5 + at(n, 2, 9) * 0.7];
    const [x, y] = [62 + p * 56 * Math.min(u * 1.8, 1.4) * 0.72, Math.min(88, 76 - 88 * q * u + 130 * u * u * 0.5)];
    // The last of them lie in the grass, and are gone one by one.
    if (u > 1.05 && at(n, 3, 9) < (u - 1.05) / 0.45) continue;
    a.rect(x, y, 2, (n + i) % 3 ? 1 : 2, AUTUMN[n % 5]);
  }
}, flat);

// ---- small things ------------------------------------------------------------------------------------------------------------

/** A heap of leaves, and the same with a hollow where somebody went in. */
const heap = [0, 1].map((gone) => board(64, 32, [32, 29], (a) => {
  a.cast(32, 29, 27, 3);
  a.fill(0, 0, 63, 31, (x, y) => { const u = (x + 0.5 - 32) / 28; const top = 29 - 22 * Math.sqrt(Math.max(0, 1 - u * u)) * (gone && Math.abs(u) < 0.42 ? 0.62 : 1) + at(x, 3, 2) * 3; return Math.abs(u) < 1 && y >= top && y < 30; },
    (x, y) => tone(AUTUMN, at(x >> 1, y >> 1, 5) * 4.6 + (y < 14 ? 0.8 : 0) - (y > 25 ? 1 : 0)));
}));
const leaf = [0, 1, 2].map((n) => board(6, 5, [3, 2], (a) => { a.way([[1, 3], [4, 1]], 2, AUTUMN[[4, 2, 1][n]]); a.set(0, 4, AUTUMN[0]); }, flat));

const boat = [['#fffaf0', '#dcd4e4', '#b8b0c8'], ['#ffd1c4', '#ee8d6d', '#c96a50'], ['#d8eefc', '#83b8dc', '#5690b5']].map(([light, mid, dark]) => board(21, 16, [10, 13], (a) => {
  a.poly([[10, 1], [15, 8], [10, 8]], mid); a.poly([[10, 1], [10, 8], [5, 8]], light);
  a.poly([[1, 6], [5, 8], [15, 8], [19, 6], [15, 13], [5, 13]], (x, y) => (x > 10 ? mid : light)); a.rect(6, 12, 9, 1, dark);
}));

const PUFF = ['#b9d3ea', '#d3e4f2', '#e9f3fa', '#ffffff'];
const puffs = (a, all) => all.forEach(([x, y, r, k = r]) => a.disc(x, y, r, k, (px, py) => tone(PUFF, 2.6 - (py - y) / k * 1.5 - (px - x) / r * 0.4)));
const cloudShip = one(62, 46, [31, 40], (a) => { puffs(a, [[12, 34, 8, 6], [24, 37, 10, 6], [38, 37, 10, 6], [50, 34, 8, 6]]); puffs(a, [[24, 21, 8, 8], [24, 11, 5, 5], [38, 23, 6, 6], [37, 15, 4, 4], [30, 28, 3, 3]]); }, flat);
const cloudCup = one(52, 42, [26, 38], (a) => { puffs(a, [[42, 22, 6, 7]]); a.disc(42, 22, 3, 3.4, null); puffs(a, [[16, 20, 8, 7], [27, 19, 9, 7], [34, 21, 6, 7], [18, 28, 9, 6], [30, 28, 9, 6], [25, 34, 12, 4]]); puffs(a, [[20, 7, 3, 4], [30, 5, 3, 4]]); }, flat);

const cloudSelf = one(62, 50, [31, 42], (a) => { puffs(a, [[13, 15, 8, 7], [49, 15, 8, 7], [31, 25, 19, 15], [22, 40, 5, 3], [40, 40, 5, 3]]); for (const x of [24, 36]) a.rect(x, 22, 3, 4, '#8fb6d6'); a.rect(29, 28, 5, 1, '#8fb6d6'); a.rect(30, 29, 3, 1, '#8fb6d6'); }, flat);

/** A cloth on a line between two posts, lit from the front. */
const screen = one(104, 78, [52, 75], (a) => {
  for (const x of [3, 98]) { a.cast(x + 1.5, 75, 5, 2); a.rect(x, 2, 3, 73, (px, y) => tone(R.wood, 3.4 - (px - x) - (y > 66 ? 1 : 0))); }
  a.way([[4, 6], [52, 8], [100, 6]], 1, R.cream[1]);
  a.fill(9, 7, 95, 66, (x, y) => y < 64 + Math.sin(x / 5) * 1.6, (x, y) => { const d = Math.hypot((x - 40) / 1.15, y - 44); return tone(['#8d6f70', '#b98f6e', '#dcb27c', '#f3d195', '#ffe7b8', '#fff3d4'], 5.4 - d * 0.062 - (Math.floor(x / 11) % 2 ? 0.25 : 0)); });
  for (const x of [14, 40, 66, 90]) a.rect(x, 5, 2, 5, R.red[3]);
}).map((a) => { a.cells.forEach((c, i) => c && a.dark.set(i, c)); return a; });
const lamp = one(13, 19, [6, 17], (a) => { a.way([[3, 5], [6, 1], [9, 5]], 1, R.iron[4]); a.rect(2, 5, 9, 2, R.iron[2]); a.rect(3, 7, 7, 8, '#ffd76e'); a.rect(5, 8, 3, 6, '#fff6cf'); a.rect(2, 15, 9, 2, R.iron[2]); }).map((a) => { a.cells.forEach((c, i) => c && a.dark.set(i, c)); return a; });
const crown = one(17, 10, [8, 9], (a) => { a.poly([[1, 2], [5, 5], [8, 0], [12, 5], [15, 2], [14, 9], [3, 9]], (x) => (x > 9 ? R.gold[2] : R.gold[4])); a.rect(3, 8, 11, 1, R.gold[1]); a.set(8, 6, R.red[3]); });

const pots = [[18, 15, R.red], [14, 12, R.teal], [22, 18, R.iron], [12, 10, R.gold], [16, 20, R.blue]].map(([w, h, ramp]) => board(w + 6, h + 4, [(w >> 1) + 3, h + 1], (a) => {
  a.cast((w >> 1) + 3, h + 1, w * 0.52, 2); a.fill(3, 2, w + 2, h + 1, (x, y) => { const u = (y - 2) / h; const half = (w / 2) * (u < 0.8 ? 1 : 1 - (u - 0.8) * 1.1); return Math.abs(x + 0.5 - 3 - w / 2) <= half; }, (x, y) => tone(ramp, 3.9 - (x - 3) / w * 2.4 + (y < 4 ? 1 : 0)));
  a.rect(2, 2, w + 2, 2, ramp[4]); a.rect(4, 2, w - 2, 1, '#cfe9f2');
}));
const parasol = one(42, 40, [21, 38], (a) => {
  a.way([[21, 12], [23, 25], [22, 37]], 1.8, R.leaf[2]);
  a.fill(0, 0, 41, 18, (x, y) => { const u = (x + 0.5 - 21) / 20; return Math.abs(u) < 1 && y > 14 - 12 * Math.sqrt(1 - u * u) && y < 15 + Math.sin(x / 2.6) * 1.2 - Math.abs(u) * 1.5; }, (x, y) => tone(R.leaf, 4.3 - (x - 12) * 0.05 - y * 0.1 - (Math.abs(((x - 21) * 0.5) % 6) < 0.6 ? 1 : 0)));
});

/** Where it lay in the snow: its wings beat, and the print grows. */
const angel = [0, 0.35, 0.7, 1].map((k) => board(70, 40, [35, 34], (a) => {
  const ink = (x, y) => tone(SNOW, 1.4 + (y / 40) * 1.2 - (at(x, y, 3) > 0.8 ? 0.6 : 0));
  for (const d of [-1, 1]) for (let q = 0; q <= k; q += 0.05) { const turn = -0.9 + q * 1.5; a.way([[35 + d * 8, 20], [35 + d * (10 + 20 * Math.cos(turn)), 20 + 14 * Math.sin(turn)]], 5, ink); }
  a.disc(35, 22, 14, 12, (x, y) => tone(SNOW, 0.9 + (y / 40) * 1.4)); a.disc(35, 21, 10, 8, (x, y) => tone(SNOW, 0.4 + (y / 40)));
  for (let x = 6; x < 64; x += 1) if (a.has(x, 33) && !a.has(x, 34)) a.set(x, 34, SNOW[4]);
}, flat));

const stump = one(40, 20, [20, 17], (a) => { a.cast(20, 17, 17, 2.4); a.rect(5, 6, 30, 11, (x, y) => tone(R.bark, 3.3 - (x - 5) * 0.06 - (x % 4 ? 0 : 1))); a.disc(20, 6, 16, 4, R.bark[4]); a.disc(20, 6, 11, 2.6, R.bark[5]); a.disc(20, 6, 6, 1.5, R.bark[4]); });
const cup = one(13, 10, [5, 8], (a) => { a.way([[9, 3], [11, 4], [9, 6]], 1, R.red[4]); a.rect(1, 1, 8, 7, (x) => tone(R.red, 4.3 - (x - 1) * 0.22)); a.rect(2, 1, 6, 1, '#7a4a2a'); });

/** A book that stands, and falls to the right in five steps until it lies on the next. */
const INKS = [R.red, R.teal, R.gold, R.plum, R.blue, R.leaf];
const book = INKS.flatMap((ramp, c) => [0, 14, 30, 47, 62, 84].map((deg) => board(34, 26, [8, 22], (a) => {
  const turn = (deg * Math.PI) / 180; const [w, h] = [6, 18 + (c % 3)]; const by = [[0, 0], [w, 0], [w, -h], [0, -h]].map(([x, y]) => { const [px, py] = [x - w, y]; return [8 + w - 3 + px * Math.cos(turn) - py * Math.sin(turn), 22 + px * Math.sin(turn) + py * Math.cos(turn)]; });
  const low = Math.max(...by.map(([, y]) => y)) - 22; const all = by.map(([x, y]) => [x, y - low]); a.poly(all, (x) => tone(ramp, 3.4 - (x - 8) * 0.05));
  const mid = (u) => [0, 1].map((k) => { const p = all[3 - k * 0]; const q = all[2]; const r = all[0]; const s = all[1]; return k ? [q[0] + (s[0] - q[0]) * u, q[1] + (s[1] - q[1]) * u] : [p[0] + (r[0] - p[0]) * u, p[1] + (r[1] - p[1]) * u]; });
  for (const u of [0.18, 0.8]) a.way(mid(u), 1, ramp[5]);
})));

/** Blankets over two chairs, and light in it. */
const PATCH = [R.red, R.teal, R.gold, R.rose, R.blue, R.plum];
const tent = one(116, 60, [58, 56], (a) => {
  a.cast(58, 56, 54, 3); const top = (x) => { const u = (x - 58) / 52; return 10 + Math.abs(u) ** 1.5 * 14 + Math.sin(x / 9) * 1.2 - (Math.abs(Math.abs(x - 58) - 30) < 5 ? 3 : 0); };
  a.fill(4, 4, 111, 56, (x, y) => y >= top(x), (x, y) => { const [p, q] = [Math.floor((x + (y >> 3)) / 13), Math.floor((y - top(x) * 0.5) / 12)]; const ramp = PATCH[Math.floor(at(p, q, 8) * PATCH.length)]; const edge = (x + (y >> 3)) % 13 === 0 || Math.floor(y - top(x) * 0.5) % 12 === 0; return tone(ramp, (edge ? 4.4 : 3.1) + (x < 40 ? 0.5 : 0) - (x > 86 ? 0.8 : 0) + (at(x >> 2, y >> 2, 6) - 0.5) * 0.7); });
  const inside = (x, y) => { const u = (x + 0.5 - 58) / 25; return Math.abs(u) < 1 && y > 24 + u * u * 18 && y < 56; };
  a.fill(30, 20, 86, 56, inside, (x, y) => tone(['#7a3e2a', '#a85a32', '#d58840', '#f0b45c', '#ffd888'], 4.4 - Math.hypot(x - 58, (y - 44) * 1.2) * 0.12));
  for (let x = 32; x < 85; x++) { const u = (x + 0.5 - 58) / 25; if (Math.abs(u) < 1) { const y = Math.round(24 + u * u * 18); a.set(x, y, R.cream[4]); if (x % 3 === 0) a.set(x, y + 1, R.cream[3]); } }
}).map((a) => { a.cells.forEach((c, i) => { if (!c) return; const [x, y] = [i % a.wide, Math.floor(i / a.wide)]; const u = (x + 0.5 - 58) / 25; if (Math.abs(u) < 1 && y > 24 + u * u * 18) a.dark.set(i, c); else a.dark.set(i, mix(c, '#2a2f5c', 0.45)); }); return a; });

// ---- what takes days ---------------------------------------------------------------------------------------------------------

/** Its cart: with as many wheels as it has, that turn. */
const cart = [0, 1, 2, 3].map((n) => board(58, 26, [29, 23], (a) => {
  a.rect(4, 8, 46, 9, (x, y) => tone(R.wood, 3.7 - (y - 8) * 0.24 - (x % 11 === 4 ? 1 : 0))); a.poly([[46, 7], [55, 11], [55, 15], [46, 17]], R.red[3]); a.rect(4, 3, 4, 7, R.wood[2]); a.way([[40, 8], [36, 1], [41, 1]], 1.4, R.iron[3]); a.rect(10, 10, 16, 4, R.red[3]); a.rect(12, 11, 3, 2, R.cream[5]); a.rect(17, 11, 3, 2, R.cream[5]); a.rect(22, 11, 3, 2, R.cream[5]);
  for (const x of n === 3 ? [14] : [14, 43]) { a.disc(x, 18, 6, 6, R.bark[1]); a.disc(x, 18, 4, 4, R.wood[4]); const [dx, dy] = [[4, 0], [2.8, 2.8], [0, 4]][n % 3]; a.way([[x - dx, 18 - dy], [x + dx - 0.5, 18 + dy - 0.5]], 1, R.wood[1]); a.rect(x - 1, 17, 2, 2, R.iron[4]); }
}));
const wheel = [0, 1, 2].map((n) => board(14, 14, [7, 13], (a) => { a.disc(7, 7, 6, 6, R.bark[1]); a.disc(7, 7, 4, 4, R.wood[4]); const [dx, dy] = [[4, 0], [2.8, 2.8], [0, 4]][n]; a.way([[7 - dx, 7 - dy], [6.5 + dx, 6.5 + dy]], 1, R.wood[1]); a.rect(6, 6, 2, 2, R.iron[4]); }));
const planks = one(50, 14, [25, 12], (a) => { a.cast(25, 12, 22, 2); a.rect(3, 7, 40, 4, (x, y) => tone(R.wood, 3.6 - (y - 7) * 0.4)); a.poly([[8, 7], [44, 3], [45, 6], [10, 9]], R.wood[4]); a.rect(30, 1, 7, 3, R.iron[3]); });

const cloth = one(70, 18, [35, 14], (a) => { a.cast(35, 14, 32, 2); a.fill(2, 2, 67, 14, (x, y) => ((x + 0.5 - 35) / 32) ** 2 + ((y + 0.5 - 9) / 6) ** 2 < 1, (x, y) => tone(PATCH[Math.floor(at(Math.floor(x / 9), Math.floor(y / 5), 11) * 6)], x % 9 === 0 ? 4.6 : 3.4)); });
const bag = (r, k) => (a) => {
  const [cx, cy] = [36, 6 + k]; a.fill(0, 0, 71, cy + k + 14, (x, y) => { const v = (y + 0.5 - cy) / k; const w = v < 0.35 ? Math.sqrt(Math.max(0, 1 - v * v)) : Math.max(0, Math.sqrt(1 - 0.1225) * (1 - (v - 0.35) * 0.86)); return y >= cy - k && v < 1.3 && Math.abs(x + 0.5 - cx) < r * w; },
    (x, y) => { const v = (y + 0.5 - cy) / k; const w = Math.max(0.2, Math.sqrt(Math.max(0.05, 1 - Math.min(0.9, v * v)))); const u = (x + 0.5 - cx) / (r * w); const seam = Math.abs((u * 3) % 1) < 0.1; return tone(PATCH[Math.floor(at(Math.floor(u * 3 + 9), Math.floor(v * 3 + 9), 21) * 6)], 3.9 - u * 1.2 - v * 0.8 + (seam ? 0.8 : 0)); });
};
const balloon = one(72, 84, [36, 82], (a) => { bag(29, 28)(a); for (const x of [26, 45]) a.way([[x, 66], [x < 36 ? 28 : 44, 72]], 1, R.cream[1]); a.rect(26, 71, 20, 11, (x, y) => tone(R.wood, 3.8 - ((x + y) % 3 ? 0 : 1) - (x - 26) * 0.04)); a.rect(25, 70, 22, 2, R.wood[4]); });
const half = [0, 1].map((n) => board(72, 40, [36, 36], (a) => { a.cast(36, 36, 30, 3); a.fill(4, 2, 67, 36, (x, y) => { const u = (x + 0.5 - 36) / 30; return Math.abs(u) < 1 && y > 36 - (22 + n * 5) * Math.sqrt(1 - u * u) + Math.sin(x / 4 + n) * 1.6; }, (x, y) => tone(PATCH[Math.floor(at(Math.floor(x / 10), Math.floor(y / 9), 21) * 6)], 3.6 - (x - 36) * 0.03 + (x % 10 === 0 ? 0.8 : 0))); }));
const basket = one(26, 16, [13, 14], (a) => { a.cast(13, 14, 11, 2); a.rect(3, 3, 20, 11, (x, y) => tone(R.wood, 3.8 - ((x + y) % 3 ? 0 : 1) - (x - 3) * 0.04)); a.rect(2, 2, 22, 2, R.wood[4]); });

const mark = one(17, 22, [8, 20], (a) => { a.rect(7, 4, 2, 16, R.wood[2]); a.poly([[9, 3], [16, 6], [9, 9]], R.red[3]); a.disc(8, 20, 7, 2, '#64463a'); });
const letter = one(15, 11, [7, 9], (a) => { a.rect(1, 1, 13, 9, R.cream[4]); a.way([[1, 1], [7, 6], [13, 1]], 1, R.cream[1]); a.rect(6, 5, 3, 3, R.red[3]); });

// ---- what moves with that ----------------------------------------------------------------------------------------------------

/** One drop into a pot, whose foot is where it falls: the drop, how it splashes, and the note one hears then. */
const NOTES = ['#ff9c7a', '#ffd95e', '#8fe0c8', '#b9b4ff', '#8fcaff'];
const drip = (n) => frames(5, 16, 12, [8, 10], (a, t, i) => {
  if (i === 0) a.rect(8, 5, 1, 5, '#ffffff');
  else if (i < 4) for (const d of [-1, 1]) { a.rect(8 + d * i * 2, 10 - [2, 4, 3][i - 1], 2, 1, '#e6f6ff'); a.rect(8 + d * i, 10 - [3, 5, 2][i - 1], 1, 1, '#ffffff'); }
  else for (const [dx, dy, w, h] of [[0, 5, 3, 2], [2, 0, 1, 6], [3, 0, 2, 1], [4, 1, 1, 1]]) a.rect(6 + dx, 3 + dy, w, h, NOTES[n]);
}, flat);
/** All its pots in a row, one picture: how far each is from the first, and how much further down the grass. */
const ROW = Object.freeze([[0, 0], [25, 3], [52, 0], [80, 3], [103, 0]]);
const potRow = () => one(138, 40, [17, 32], (a) => ROW.forEach(([x, y], n) => a.stamp(pots[n], 17 + x - pots[n].foot[0], 32 + y - pots[n].foot[1])), flat);

/** What is hot steams. */
const steam = () => frames(6, 9, 18, [4, 17], (a, t, i) => { for (let k = 0; k < 3; k++) { const u = (t + k / 3) % 1; if (u < 0.85) a.rect(4 + Math.sin(u * 7 + k) * 1.7, 15 - u * 14, 1, u < 0.5 ? 2 : 1, '#ffffff'); } }, flat);
/** Somebody thinks of what to say, and says nothing: a dot, two, three. */
const dots = () => frames(3, 17, 5, [8, 4], (a, t, i) => { for (let k = 0; k <= i; k++) a.rect(1 + k * 6, 1, 3, 3, '#ffffff'); });
/** And somebody tells something. */
const talk = () => frames(2, 7, 6, [0, 3], (a, t, i) => { a.rect(0, 0, 5 - i, 1, '#fff6dc'); a.rect(1, 3, 3 + i, 1, '#fff6dc'); }, flat);

/** All of its books in a row, and one falls on the next: which picture each of them is in, from the first to the last of those. */
const BOOKS = Object.freeze({ many: 11, apart: 11, frames: 18 });
const bookRow = () => frames(BOOKS.frames, BOOKS.many * BOOKS.apart + 34, 28, [8, 24], (a, t, i) => {
  for (let k = BOOKS.many - 1; k >= 0; k--) { const n = Math.max(0, Math.min(k === BOOKS.many - 1 ? 5 : 4, Math.floor((i - k * 1.1) * 2))); const b = book[(k % 6) * 6 + n]; a.stamp(b, 8 + k * BOOKS.apart - b.foot[0], 24 - b.foot[1]); }
}, flat);

/** The same tent with its lamp out: dark, and somebody's eyes in there. */
const inTent = (eyes) => { const a = board(116, 60, [58, 56], () => {}, flat); a.stamp(tent[0]); a.cells.forEach((c, i) => { const [x, y] = [i % a.wide, Math.floor(i / a.wide)]; const u = (x + 0.5 - 58) / 25; if (Math.abs(u) < 1 && y > 25 + u * u * 18 && y < 56) a.set(x, y, '#1d1b3a', '#1d1b3a'); });
  if (eyes) for (const d of [-5, 3]) { a.rect(58 + d, 41, 3, 3, '#ffffff', '#ffffff'); a.rect(58 + d + eyes - 1, 42, 2, 2, '#231d35', '#231d35'); } return a; };

/** What flies up as somebody digs, as sparks where a hammer falls, and dust as something heavy goes by or falls over. */
const puff = (inks, { many, up, far, falls }) => frames(7, 60, 44, [30, 38], (a, t, i) => { const u = (i + 0.6) * 0.075; for (let n = 0; n < many; n++) { const [p, q] = [at(n, 1, 4) * 2 - 1, 0.5 + at(n, 2, 4) * 0.7]; if (i < 5 || n % 2) a.rect(30 + p * far * Math.min(u * 2.4, 1.3), Math.min(40, 38 - up * q * u * 2 + falls * u * u), 2, n % 2 ? 1 : 2, inks[n % inks.length]); } }, flat);
const spark = () => frames(2, 13, 11, [6, 8], (a, t, i) => { for (const [x, y] of i ? [[1, 1], [11, 2], [6, 0]] : [[4, 5], [8, 4], [6, 7], [3, 3]]) a.set(x, y, '#fff4ba', '#fff4ba'); }, flat);
/** The rope that keeps its balloon, by how high that is: from the peg, its foot, to the basket on the left. */
const ROPES = 16;
const tether = () => frames(ROPES, 56, 46, [50, 42], (a, t, i) => { a.way([[4, 40 - i * 2], [28, 42 - i * 0.8], [50, 40]], 1, ROPE[0]); a.rect(49, 38, 3, 4, R.wood[1]); }, flat);
/** Its needle, and the thread. */
const needle = () => frames(2, 14, 14, [2, 8], (a, t, i) => { a.way([[2, 8 - i * 3], [11, 12]], 1, '#ffffff'); a.rect(2, 6 - i * 3, 1, 3, '#d5d9de'); }, flat);
/** It blows into something. */
const breath = () => frames(3, 14, 9, [0, 4], (a, t, i) => { if (i < 2) { a.rect(i * 3, 2, 4, 1, '#ffffff'); a.rect(1 + i * 3, 5, 5, 1, '#ffffff'); } else a.rect(9, 3, 3, 1, '#ffffff'); }, flat);

/** The chain of daisies somebody made who has lain in the grass; how that is pressed is in lib/buddy/props.js. */
const lay = () => one(58, 18, [29, 13], (a) => {
  for (let k = 0; k < 9; k++) { const u = (k / 9) * Math.PI * 2; const [x, y] = [38 + Math.cos(u) * 7, 8 + Math.sin(u) * 3.4]; a.rect(x - 1, y, 3, 1, '#ffffff'); a.rect(x, y - 1, 1, 3, '#ffffff'); a.set(x, y, R.gold[4]); }
}, flat);
/** What is left of an evening with its shadow, and of its tea. */
const evening = () => one(48, 22, [24, 18], (a) => { a.stamp(lamp[0], 6, 1); a.stamp(crown[0], 25, 9); }, flat);
const table = () => one(40, 32, [20, 29], (a) => { a.stamp(stump[0], 0, 12); a.stamp(cup[0], 8, 9); a.stamp(cup[0], 23, 9); }, flat);
/** Where a box has been in the ground: the hole, and the box open beside that with a letter in it. */
const opened = (hole, chest) => one(76, 34, [22, 28], (a) => { a.stamp(hole, 22 - hole.foot[0], 28 - hole.foot[1]); a.stamp(chest, 56 - chest.foot[0], 28 - chest.foot[1]); a.stamp(letter[0], 50, 8); }, flat);

/** Only so [much] of something: there is less and less of an angel that it snows on, and a cloud comes out of nothing. */
const partOf = (a, much) => { const b = board(a.wide, a.tall, a.foot, () => {}, flat); b.stamp(a); b.cells = b.cells.map((c, i) => (c && BAYER[(Math.floor(i / a.wide) % 4) * 4 + ((i % a.wide) % 4)] + 0.5 < much ? c : null)); return b; };
const comes = ([a]) => [partOf(a, 0.3), partOf(a, 0.65), a];

/** All of it by its name. A name of these begins with `own`: there are other boats, and other tents. */
const doings = ({ hole, chest }) => Object.fromEntries(Object.entries({
  ...Object.fromEntries(SWINGS.long.flatMap((long, n) => [[`ropes ${n}`, swing(long, false)], [`swing ${n}`, swing(long, true)]])), 'bough 0': bough(20), 'bough 1': bough(54), 'bough 2': onward(),
  heap, leaf, flurry: flurry(), ...Object.fromEntries(boat.map((a, n) => [`boat ${n}`, a])), 'cloud ship': comes(cloudShip), 'cloud self': comes(cloudSelf), 'cloud cup': comes(cloudCup), screen, lamp, crown, parasol, pots: potRow(),
  ...Object.fromEntries(NOTES.map((_, n) => [`drip ${n}`, drip(n)])), angel: [...angel, partOf(angel[3], 0.65), partOf(angel[3], 0.3)], steam: steam(), dots: dots(), talk: talk(), books: bookRow(), tent: [tent[0], inTent(0), inTent(1), inTent(2)],
  planks, wheel, cart, cloth, needle: needle(), half, breath: breath(), balloon, basket, tether: tether(), mark, spark: spark(),
  dirt: puff(['#805b46', '#9c7455', '#5a4030'], { many: 9, up: 34, far: 18, falls: 60 }), dust: puff(['#e8dcc0', '#cdbd98', '#f6eeda'], { many: 9, up: 16, far: 24, falls: 20 }),
  lay: lay(), evening: evening(), table: table(), opened: opened(hole, chest),
}).map(([name, a]) => [`own ${name}`, a]));

module.exports = { doings, SWINGS, ROW, BOOKS, ROPES };
