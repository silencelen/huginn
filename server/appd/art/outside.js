'use strict';
/**
 * What the buddy has with it on a trip, what it does with that, and what there is to be found out there. Each is a board that
 * stands on its foot, or as many of them as it has pictures. What it holds is drawn for one that looks to the right, and its
 * foot is where the feet of the buddy are.
 */
const { R, mod, at, rough, tone, board, frames } = require('./kit');
const { SNOW } = require('./lands');
const { toys, turned } = require('./toys');
const { band } = require('./band');

const flat = false;

// ---- the pond in the woods -------------------------------------------------------------------------------------------

/** Water between the trees, with reeds behind it, and leaves on it: or with ice on it, and snow on all of that. */
const pond = (frozen) => board(86, 40, [43, 32], (a) => {
  const [cx, cy, rx, ry] = [43, 25, 32, 6.6];
  const wave = (x, y) => (rough(x / 9, y / 4, 3) - 0.5) * 0.2;
  for (const [x, h, l] of [[66, 17, 2], [69, 21, 1], [72, 15, 3], [75, 19, 2], [13, 13, -2], [17, 17, -1]]) {
    a.way([[x, 21], [x + l * 0.4, 21 - h * 0.6], [x + l, 21 - h]], 1, (px, py) => tone(frozen ? R.thatch : R.leaf, 3.6 - (py - 21 + h) * 0.08));
    if (h > 16) a.rect(x + l - 1, 21 - h - 4, 3, 6, (px) => tone(R.bark, 3.6 - (px - x - l) * 0.8));
  }
  a.fill(cx - rx - 5, cy - ry - 3, cx + rx + 5, cy + ry + 4, (x, y) => Math.hypot((x + 0.5 - cx) / (rx + 3), (y + 0.5 - cy) / (ry + 2.2)) + wave(x, y) < 1, (x, y) => tone(frozen ? SNOW : R.bark, frozen ? 4.6 - (y > cy ? 0.8 : 0) : (y < cy ? 2.2 : 3.4) + (at(x, y, 2) - 0.5)));
  a.fill(cx - rx, cy - ry, cx + rx, cy + ry, (x, y) => Math.hypot((x + 0.5 - cx) / rx, (y + 0.5 - cy) / ry) + wave(x, y) < 1, (x, y) => {
    const d = (y - cy + ry) / (2 * ry); const n = at(Math.floor((x + mod(y, 3) * 4) / 8), y, 4);
    return frozen ? tone(R.sea, 4.8 - d * 0.6 + (n > 0.8 ? 0.6 : 0)) : tone(R.sea, 3.4 - d * 2 + (n > 0.84 ? 1.6 : n < 0.12 ? -0.7 : 0) - (y < cy - ry + 2 ? 0.8 : 0));
  });
  if (frozen) { for (const [x, y, w] of [[30, 24, 9], [50, 27, 12], [55, 21, 6]]) a.rect(x, y, w, 1, '#ffffff'); return; }
  for (const [x, y, r, bloom] of [[24, 27, 4, 1], [32, 29, 3.4, 0], [61, 22, 3.4, 0], [66, 26, 4, 0]]) {
    a.disc(x, y, r, r * 0.42, (px, py) => (Math.abs(py + 0.5 - y) < 0.6 && px > x ? null : tone(R.leaf, py < y ? 4 : 2.8)));
    if (bloom) { a.rect(x - 2, y - 2, 4, 2, '#ffd7e4'); a.rect(x - 1, y - 3, 2, 2, '#ffffff'); a.set(x, y - 2, '#ffe06a'); }
  }
}, flat);

// ---- fishing ---------------------------------------------------------------------------------------------------------

const LINE = '#eef6f8';
/** How often it goes round in its jump, and how high that is. */
const JUMP = 8;
/**
 * Its rod, the line, and what is at the end of that: two pictures of the float on the water, one as it goes under, the fish
 * as it jumps out and back in, and where it went in. The float is [dx], [dy] from its feet.
 */
const fishing = (dx, dy) => frames(3 + JUMP + 1, 100, 76, [6, 68], (a, t, i) => {
  const [fx, fy] = [6, 68];
  const [hx, hy] = [fx + 10, fy - 12];
  const tip = [hx + 37, hy - 25];
  const [wx, wy] = [fx + dx, fy + dy];
  const leaps = i >= 3 && i < 3 + JUMP; const u = (i - 2.5) / JUMP;
  const end = leaps ? [wx - 4 + u * 19, wy - 4 - 58 * u * (1 - u) * 1.6] : i === 3 + JUMP ? [wx + 6, wy - 12] : [wx, wy - (i === 2 ? 1 : 3)];
  a.way([[hx - 2, hy + 2], [hx + 17, hy - 15], [tip[0], tip[1]]], (k) => 1.9 - k * 1.2, (x) => (x < hx + 7 ? R.red[3] : x < hx + 9 ? R.gold[4] : R.wood[4]));
  a.disc(hx + 4, hy - 3, 1.8, 1.8, R.iron[4]);
  for (let k = 0; k <= 40; k++) { const w = k / 40; a.set(tip[0] + (end[0] - tip[0]) * w, tip[1] + (end[1] - tip[1]) * w + Math.sin(w * Math.PI) * 3, LINE, '#8a97b8'); }
  if (leaps) {
    const turn = -0.9 + u * 1.8; const [c, s] = [Math.cos(turn), Math.sin(turn)]; const [ex, ey] = end; const to = (p, q) => [ex + p * c - q * s, ey + p * s + q * c];
    a.poly([to(-6, -3), to(-3, 0), to(-6, 3)], R.gold[2]);
    a.fill(ex - 7, ey - 7, ex + 7, ey + 7, (x, y) => { const [p, q] = [(x + 0.5 - ex) * c + (y + 0.5 - ey) * s, -(x + 0.5 - ex) * s + (y + 0.5 - ey) * c]; return (p / 5) ** 2 + (q / 2.7) ** 2 < 1; }, (x, y) => tone(R.gold, 4.4 - (y - ey + 1) * 0.5));
    const [x, y] = to(3, -0.6); a.set(Math.floor(x), Math.floor(y), '#2a2140');
  } else if (i < 3) {
    const deep = i === 2 ? 2 : 0;
    a.disc(wx + 0.5, wy - 1.5 + deep, 2, 2, (x, y) => (y < wy - 2 + deep ? R.red[3] : '#ffffff')); a.rect(wx, wy - 5 + deep, 1, 2, R.red[2]);
    a.rect(wx - 3 - (i === 1 ? 1 : 0), wy + 1, i === 1 ? 9 : 7, 1, '#d5eee8');
  }
  const splash = (x) => { for (const d of [-6, -3, 3, 6]) a.rect(x + d, wy - 2 - Math.abs(Math.abs(d) - 6), 1, 2, '#eafaf4'); a.rect(x - 5, wy + 1, 11, 1, '#d5eee8'); };
  if (i === 3 || i === 4) splash(wx - 3); if (i === 3 + JUMP || i === 2 + JUMP) splash(wx + 14);
}, flat);

// ---- a castle, of sand or of snow ------------------------------------------------------------------------------------

/** From a heap to one with a flag on it. */
const castle = (snow) => frames(5, 62, 46, [31, 38], (a, t, i) => {
  const F = 38; const C = snow ? SNOW : R.sand; const own = (k) => tone(C, snow ? k + 0.7 : k); const light = snow ? 0.6 : 0;
  const block = (x0, w, h) => a.rect(x0, F - h, w, h, (x, y) => own(4 + light - ((x - x0) / w) * 1.7 + (at(x, y, 5) - 0.5) * 0.7 - (y > F - 2 ? 0.6 : 0)));
  a.fill(4, F - 6, 58, F + 5, (x, y) => ((x + 0.5 - 31) / 27) ** 2 + ((y + 0.5 - F) / 5.4) ** 2 < 1, (x, y) => own(3.2 + light + (rough(x / 5, y / 3, 6) - 0.5) * 2 - (y - F) * 0.14));
  if (!i) a.fill(17, F - 9, 45, F, (x, y) => ((x + 0.5 - 31) / 13) ** 2 + ((y + 0.5 - F) / 8.6) ** 2 < 1, (x, y) => own(4.2 - (x - 24) * 0.07 + (at(x, y, 7) - 0.5) * 0.6));
  const crown = (x0, w, h) => { for (let k = 0; k < w; k += 4) a.rect(x0 + k, F - h - 2, 2, 2, own(k < w / 2 ? 5 : 3)); };
  if (i > 0) { block(12, 38, 9 + (i > 1 ? 3 : 0)); if (i > 1) crown(12, 38, 12); }
  if (i > 1) { block(9, 11, 19); crown(9, 11, 19); block(42, 11, 19); crown(42, 11, 19); }
  if (i > 2) {
    block(24, 14, 25); crown(24, 14, 25);
    a.fill(27, F - 9, 34, F - 1, (x, y) => ((x + 0.5 - 31) / 3.6) ** 2 + ((y + 0.5 - F + 4) / (y < F - 4 ? 5 : 9)) ** 2 < 1, snow ? '#5f7d9f' : C[0]);
    for (const x of [13, 46]) a.rect(x, F - 14, 2, 4, snow ? '#7f9cbb' : C[1]);
    a.rect(30, F - 20, 2, 4, snow ? '#7f9cbb' : C[1]);
  }
  if (i > 3) {
    a.rect(31, F - 38, 1, 12, R.wood[2]); a.poly([[32, F - 38], [40, F - 35], [32, F - 32]], R.red[3]);
    // Shells on it, or cones.
    for (const [x, y, r, c] of [[20, 2, 2, '#ffc9b4'], [44, 3, 2, '#ffe9df'], [37, 1, 1.6, '#ee8a62']]) a.disc(x, F + y, r, r * 0.8, snow ? R.bark[3] : c);
  }
  a.cast(33, F + 3, 29, 3);
}, flat);
const bucket = () => board(22, 22, [11, 19], (a) => {
  a.poly([[4, 8], [15, 8], [13, 19], [6, 19]], (x, y) => tone(R.blue, 4.2 - (x - 5) * 0.2 - (y > 10 && y < 12 ? -1 : 0))); a.way([[4, 8], [9.5, 2], [15, 8]], 1, R.iron[4]); a.rect(4, 7, 12, 2, R.blue[5]);
  a.way([[17, 19], [19, 8]], 1.2, R.wood[4]); a.rect(16, 15, 4, 5, R.red[3]);
});

// ---- painting --------------------------------------------------------------------------------------------------------

/** What it sees of each land, for each place of a picture of 30 by 21: from which of its stages on that is there, and its colour. Null: sky. [i]: which of its pictures it is for. The small things come with the last two of them, and are only told of from then on. */
const SIGHTS = {
  mountains: (u, v, i) => {
    const far = 11 - Math.max(0, 9 - Math.abs(u - 9) * 0.9, 7 - Math.abs(u - 21) * 0.9); const near = 16 - Math.sin(u / 6) * 1.5;
    if (i > 3 && Math.hypot(u - 25, v - 4) < 2.4) return [4, '#fff3b8'];
    if (i > 4 && v > near + 1 && at(u, v, 5) > 0.9) return [5, ['#f3564b', '#ffffff', '#ffe06a'][Math.floor(at(u, v, 6) * 3)]];
    return v > near ? [3, tone(R.grass, 4 - (v - near) * 0.5)] : v > far ? [2, v < far + 3 ? '#ffffff' : u % 21 < 10 ? '#a2aabd' : '#7d86a0'] : null;
  },
  sea: (u, v, i) => {
    if (i > 3 && Math.hypot(u - 23, v - 4) < 2.4) return [4, '#fff3b8'];
    if (i > 4 && u > 7 && u < 14 && v > 3 && v < 11 && u - 7 < (v - 3) * 0.9) return [5, u < 10 ? '#ffffff' : '#ee8d6d'];
    if (i > 4 && v === 11 && u > 5 && u < 15) return [5, '#94623f'];
    return v > 15 + Math.sin(u / 5) ? [3, tone(R.sand, 4.4 - (v - 15) * 0.3)] : v > 9 ? [2, tone(R.sea, 4 - (v - 9) * 0.45 + (at(u >> 2, v, 3) > 0.7 ? 1 : 0))] : null;
  },
  woods: (u, v, i) => {
    if (i > (u < 14 ? 3 : 4) && v > 14 && at(u, v, 9) > 0.93) return [4, '#f3564b'];
    if (v < 4 + Math.sin(u / 2.2) * 1.4) return [3, tone(R.leaf, 2.4 + at(u >> 1, v, 4) * 1.6)];
    const trunk = [4, 12, 23].find((x) => u >= x && u < x + 3);
    return v > 15 ? [3, tone(R.moss, 4 - (v - 15) * 0.5)] : trunk !== undefined ? [2, R.bark[u === trunk ? 4 : 2]] : [8, 18, 27].includes(u) ? [2, '#a8c8a4'] : null;
  },
};
/** Its easel, with more and more on it: first the sky, then what is far, what is near, and last the smallest things. */
const easel = (land) => frames(6, 46, 52, [22, 48], (a, t, i) => {
  a.way([[12, 48], [21, 6]], 2, R.wood[3]); a.way([[32, 48], [23, 6]], 2, R.wood[2]); a.way([[22, 6], [24, 44]], 1.4, R.wood[1]);
  a.rect(5, 11, 34, 25, (x, y) => tone(R.cream, 4.8 - (x - 5) * 0.02 - (y - 11) * 0.02)); a.rect(3, 36, 38, 3, (x, y) => R.wood[y === 36 ? 5 : 3]); a.rect(18, 8, 8, 4, R.wood[3]);
  const sky = land === 'woods' ? ['#cfe6c4', '#d9ecc8', '#e2f0cc', '#eaf4d2'] : ['#67b1e4', '#82c3ea', '#a0d4ee', '#bfe3ef'];
  a.rect(7, 13, 30, 21, (x, y) => {
    const [u, v] = [x - 7, y - 13];
    const [when, c] = SIGHTS[land](u, v, i) || [1, sky[Math.min(3, Math.floor(v / 4))]];
    return i >= when ? c : R.cream[4];
  });
  a.cast(24, 49, 15, 2.4);
});
const brush = () => frames(2, 34, 34, [4, 30], (a, t, i) => { const [x, y] = [14, 18]; a.way([[x, y], [x + 7, y - 6 - i]], 1.4, R.wood[4]); a.disc(x + 8, y - 7 - i, 1.8, 1.8, [R.red[3], R.blue[3]][i]); }, flat);

// ---- by the fire, and at night ----------------------------------------------------------------------------------------

/** Where there is no place for a fire yet: a ring of stones with wood in it. */
const hearth = () => board(30, 14, [15, 9], (a) => {
  a.cast(16, 10, 14, 3);
  for (const [x, y] of [[7, 5], [12, 4], [18, 4], [23, 5]]) a.disc(x, y, 3, 2.2, (px, py) => tone(R.stone, 3.6 - (py - y) * 0.7));
  a.way([[8, 8], [21, 5]], 2.6, (x, y) => tone(R.bark, 3 - (y - 6) * 0.5)); a.way([[9, 5], [22, 8]], 2.6, (x, y) => tone(R.bark, 3.6 - (y - 6) * 0.5));
  for (const [x, y] of [[4, 8], [9, 10.5], [15, 11], [21, 10.5], [26, 8]]) a.disc(x, y, 3.2, 2.4, (px, py) => tone(R.stone, 4.4 - (py - y) * 0.8 - (px - x) * 0.2));
}, flat);
const telescope = () => board(46, 46, [18, 42], (a) => {
  for (const [x, c] of [[-9, 3], [9, 1], [1, 2]]) a.way([[18, 20], [18 + x, 42]], 2, R.wood[c]);
  a.disc(18, 20, 2.6, 2.6, R.iron[3]); a.way([[8, 27], [32, 11]], 6, (x, y) => tone(R.gold, 4.2 - (y - 19 + (x - 20) * 0.66) * 0.5)); a.way([[30, 12.4], [37, 7.6]], 8, (x, y) => tone(R.gold, 4.6 - (y - 10 + (x - 33) * 0.66) * 0.5));
  a.way([[3, 30], [8, 27]], 3.4, R.iron[3]); a.way([[15, 22.5], [17, 21]], 7, R.red[3]);
});
/** A star that falls to the left: as it comes, on its way, and as it goes out. Its foot is its head. */
const falling = () => frames(3, 56, 24, [6, 18], (a, t, i) => { const [from, to] = [[0, 9], [0, 26], [10, 26]][i]; for (let k = from; k < to; k++) { const c = k < 3 ? '#ffffff' : k < 12 ? '#cfe0ff' : '#7f93cf'; a.set(6 + k * 1.65, 18 - k * 0.5, c, c); if (k < 2 && !i) a.set(7 + k, 19, '#ffffff', '#ffffff'); } }, flat);

// ---- what there is to be found -----------------------------------------------------------------------------------------

const find = (draw) => board(18, 18, [9, 16], draw);
const finds = () => ({
  shell: find((a) => { a.fill(2, 4, 15, 15, (x, y) => { const [u, v] = [(x + 0.5 - 9) / 7, (y + 0.5 - 15) / 11]; return v < 0 && u * u + v * v < 1 && Math.abs(u) < 0.32 - v * 1.1; }, (x, y) => { const w = Math.atan2(x + 0.5 - 9, 16 - y); return tone(R.rose, Math.abs(mod(w * 6.4 + 0.5, 1) - 0.5) < 0.13 ? 2 : 4.6 - (x - 9) * 0.12); }); a.rect(7, 14, 5, 2, R.rose[3]); }),
  star: find((a) => { a.fill(1, 2, 16, 16, (x, y) => { const [u, v] = [x + 0.5 - 9, y + 0.5 - 9.4]; return Math.hypot(u, v) < 4.6 + 2.8 * Math.cos(Math.atan2(u, -v) * 5); }, (x, y) => tone(['#a83c3c', '#cf5a44', '#ee8a62', '#ffb48a'], 2.6 - (x + y - 18) * 0.12 + (at(x, y, 3) > 0.8 ? 0.8 : 0))); }),
  cone: find((a) => { a.fill(3, 2, 14, 16, (x, y) => Math.abs(x + 0.5 - 9) < 5.4 * Math.sin(Math.min(1, ((y - 2) / 14) * 0.8 + 0.22) * Math.PI) ** 0.7, (x, y) => tone(R.bark, (mod(x + mod(Math.floor(y / 3), 2) * 2, 4) === 0 || mod(y, 3) === 0 ? 1.6 : 3.8) - (x - 9) * 0.14)); a.rect(8, 1, 2, 2, R.bark[2]); }),
  crystal: find((a) => { for (const [p, c] of [[[[3, 16], [2, 9], [5, 6], [7, 10], [7, 16]], 0], [[[11, 16], [11, 9], [14, 7], [16, 11], [15, 16]], 1], [[[6, 16], [5, 5], [9, 1], [13, 5], [12, 16]], 0]]) { const left = (x) => x < (p[0][0] + p[4][0]) / 2; a.poly(p, (x, y) => tone(R.plum, (left(x) ? 4.8 : 3) - c * 0.5 + (mod(x * 2 + y, 9) === 0 ? 0.8 : 0)), (x) => (left(x) ? '#c5a8ff' : '#8f6fd8')); } a.glow(9, 9, 15, 0.35, '#c9a0ff'); }),
  mushroom: find((a) => { a.rect(7, 9, 4, 7, (x) => R.plaster[x < 9 ? 4 : 2]); a.fill(2, 2, 16, 10, (x, y) => ((x + 0.5 - 9) / 6.6) ** 2 + ((y + 0.5 - 10) / 7) ** 2 < 1 && y < 10, (x) => tone(R.red, 3.8 - (x - 9) * 0.16)); for (const [x, y] of [[6, 5], [10, 4], [12, 7], [7, 8]]) a.rect(x, y, 2, 1, '#fff4e4'); }),
  stone: find((a) => { a.disc(9, 11.5, 6.6, 4.8, (x, y) => tone(R.rock, 4 - (x - 9) * 0.14 - (y - 11) * 0.25)); a.fill(2, 5, 16, 17, (x, y) => ((x + 0.5 - 9) / 6.6) ** 2 + ((y + 0.5 - 11.5) / 4.8) ** 2 < 1 && Math.abs(y - 11 + (x - 9) * 0.3) < 1, '#fffaf0'); }),
  acorn: find((a) => { a.disc(9, 11, 4, 5.4, (x) => tone(R.gold, 3.6 - (x - 9) * 0.3)); a.fill(4, 3, 14, 8, (x, y) => ((x + 0.5 - 9) / 5) ** 2 + ((y + 0.5 - 8) / 4.6) ** 2 < 1 && y < 8, (x, y) => tone(R.bark, mod(x + y, 2) ? 3.6 : 2.4)); a.rect(9, 1, 1, 3, R.bark[2]); }),
  feather: find((a) => { a.way([[4, 16], [8, 9], [13, 2]], (t) => 1.6 + Math.sin(t * Math.PI) * 5, (x, y) => tone(R.blue, 3.8 - (x - 9) * 0.1 - (y - 9) * 0.05 + (mod(x + y, 4) === 0 ? -1 : 0))); a.way([[3, 17], [8, 9], [12, 3]], 1, R.cream[4]); }),
});

/** All of it, by its name. */
const outside = () => ({
  pond: pond(false), 'pond ice': pond(true), 'castle sand': castle(false), 'castle snow': castle(true), bucket: bucket(), ...toys(), ...band(),
  // Over the path into the pond, or the lake; and over the beach into the sea.
  fishing: fishing(54, -20), 'fishing sea': fishing(62, -31),
  ...Object.fromEntries(Object.keys(SIGHTS).map((land) => [`easel ${land}`, easel(land)])), brush: brush(), hearth: hearth(), telescope: telescope(), falling: falling(),
  ...Object.fromEntries(Object.entries(finds()).map(([id, a]) => [`find ${id}`, a])),
});

module.exports = { outside };
