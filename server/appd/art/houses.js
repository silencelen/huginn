'use strict';
/**
 * What stands on the meadow at home: the silo the buddy lives in, and a house for each kind of work it makes. Each is there in
 * three sizes: built of stone, timber, boards and tiles as in a village; larger, with a tower or a dome to it; and a palace.
 */
const K = require('./kit');
const { R, mix, mod, at, rough, tone, tiles, bricks, plain, planks, barrel, leaves } = K;

/** The board one is drawn on, and the pixel of that where its door is. */
const [W, H, X, F] = [128, 112, 64, 104];
const WARM = '#ffcf76';
const HOT = '#fff0bb';
const BOOKS = [R.red, R.gold, R.blue, R.leaf, R.plum, R.rose, R.teal];

// ---- what they are built of ------------------------------------------------------------------------------------------

const arched = (x, y, w, h, r) => (px, py) => px >= x && px < x + w && py >= y && py < y + h && (py >= y + r || ((px + 0.5 - x - w / 2) / (w / 2)) ** 2 + ((py + 0.5 - y - r) / r) ** 2 <= 1);
/** A window: its frame, the sky in it by day, and somebody's lamp by night. */
function pane(it, x, y, w, h, { arch = 0, frame = R.cream, bars = 1, books = 0, box = false, sill = true } = {}) {
  it.fill(x - 1, y - 1, x + w, y + h, arched(x - 1, y - 1, w + 2, h + 1 + (sill ? 0 : 1), arch ? arch + 1 : 0), (px) => tone(frame, px < x ? 4 : 2.6));
  it.fill(x, y, x + w, y + h, arched(x, y, w, h, arch), (px, py) => { const k = (px - x) + (py - y); return tone(R.blue, mod(k, 9) < 2 && k < w + h - 4 ? 5 : 3.4 - ((py - y) / h) * 1.4); }, (px, py) => (py > y + h * 0.35 ? WARM : mix(WARM, HOT, 0.6)));
  if (books) for (let i = 0; i < w; i++) { const n = at(i, books, 3); const tall = 3 + Math.floor(n * 3); const c = BOOKS[Math.floor(at(i, books, 4) * BOOKS.length)]; it.rect(x + i, y + h - tall, 1, tall, c[3], mix(c[3], WARM, 0.35)); }
  if (bars) { it.rect(x + Math.floor(w / 2), y, 1, h, frame[3], '#6b4a3c'); if (bars > 1 && h > 7) it.rect(x, y + Math.floor(h * 0.45), w, 1, frame[3], '#6b4a3c'); }
  if (sill) it.rect(x - 2, y + h, w + 4, 1, frame[4]);
  if (box) { it.rect(x - 2, y + h + 1, w + 4, 2, (px) => tone(R.wood, px < x + w / 2 ? 3 : 2)); for (let i = -2; i < w + 2; i++) { it.set(x + i, y + h, R.leaf[2 + (i & 1)]); if (at(i, box, 5) > 0.45) it.set(x + i, y + h - 1, ['#ff8c7a', '#ffe06a', '#fffdf2', '#e59adf'][Math.floor(at(i, box, 6) * 4)]); } }
  it.glow(x + w / 2, y + h / 2, Math.max(w, h) + 7, 0.42);
}
/** A round one. */
function round(it, cx, cy, r, { frame = R.cream, cross = true } = {}) {
  it.disc(cx, cy, r + 1.4, r + 1.4, (px, py) => tone(frame, px + py < cx + cy ? 4.2 : 2.2));
  it.disc(cx, cy, r, r, (px, py) => tone(R.blue, px + py < cx + cy - r * 0.6 ? 5 : 3), (px, py) => (py < cy ? HOT : WARM));
  if (cross) { it.fill(cx - r, cy - 0.5, cx + r, cy, (px, py) => Math.abs(px + 0.5 - cx) < r && py === Math.floor(cy), frame[3], '#6b4a3c'); it.fill(cx - 0.5, cy - r, cx, cy + r, (px, py) => Math.abs(py + 0.5 - cy) < r && px === Math.floor(cx), frame[3], '#6b4a3c'); }
  it.glow(cx, cy, r + 9, 0.45);
}
function door(it, cx, foot, w, h, ramp = R.wood, { frame = R.stone, step = true, arch = w / 2, light = false, lamp = 0 } = {}) {
  const x = Math.round(cx - w / 2);
  it.door = [cx, foot];
  // What opens of it, from its first column and row on, and how high its round top is.
  it.leaf = [x, foot - h, w, h, Math.floor(arch)];
  it.fill(x - 2, foot - h - 2, x + w + 1, foot, arched(x - 2, foot - h - 2, w + 4, h + 2, arch + 1.5), (px, py) => tone(frame, (px < cx ? 4 : 2.6) - (at(Math.floor(px / 3), Math.floor(py / 4), 5) > 0.7 ? 0.8 : 0)));
  it.fill(x, foot - h, x + w, foot, arched(x, foot - h, w, h, arch), light ? (px, py) => tone(R.gold, 3 + (py - foot + h) / h) : planks(ramp, { w: 3, t: 3.1, lit: (px) => -(px - cx) * 0.12 }), light ? HOT : null);
  if (!light) { it.set(x + w - 2, foot - Math.floor(h * 0.42), R.gold[4]); it.set(x + w - 2, foot - Math.floor(h * 0.42) + 1, R.gold[2]); it.rect(x, foot - h + arch, 1, h - arch, ramp[1]); }
  if (step) { it.rect(x - 3, foot - 1, w + 6, 1, R.stone[5]); it.rect(x - 4, foot, w + 8, 1, R.stone[2]); }
  if (lamp) { const lx = Math.round(cx + lamp * (w / 2 + 5)); it.rect(lx, foot - h - 1, 1, 2, '#3b2c38'); it.rect(lx - 1, foot - h + 1, 3, 4, '#ffe9a0', '#fff6cf'); it.rect(lx - 1, foot - h, 3, 1, '#3b2c38'); it.glow(lx, foot - h + 3, 17, 0.55); }
}
function chimney(it, x, y, w, h, ramp = R.brick) { it.rect(x, y, w, h, bricks(ramp, { w: 4, h: 3, t: 3, some: 0.5, lit: (px) => -(px - x - w / 2) * 0.35 })); it.rect(x - 1, y - 1, w + 2, 2, (px) => tone(R.stone, px < x + w / 2 ? 4 : 2.6)); it.rect(x + 1, y - 2, w - 2, 1, ramp[0]); }
/** A bush or two at the foot of a wall. */
const bushes = (it, some, s = 3, ramp = R.leaf) => { for (const [x, r] of some) leaves(it, [[x - r * 0.5, F - r * 0.45, r * 0.75, r * 0.62], [x + r * 0.5, F - r * 0.4, r * 0.75, r * 0.6], [x, F - r * 0.8, r * 0.8, r * 0.62]], ramp, { s: s + x, t: 2.8, much: 1.6, w: 3, h: 2, spots: x % 2 ? { much: 0.12, ramp: R.rose } : null }); };
const pot = (it, x, c = R.red) => { it.rect(x - 2, F - 4, 5, 4, (px) => tone(c, 3.4 - (px - x) * 0.6)); it.rect(x - 3, F - 5, 7, 1, c[4]); leaves(it, [[x + 0.5, F - 8, 4, 3.4]], R.leaf, { s: x, t: 3, w: 2, h: 2, spots: { much: 0.2, ramp: R.gold } }); };
/** Ivy that has come up a wall from ([x], F). */
const ivy = (it, x, h, d = 1, s = 2) => leaves(it, Array.from({ length: Math.ceil(h / 5) }, (_, i) => [x + d * Math.sin(i * 1.3 + s) * 2.6, F - 2 - i * 5, 4.4 - i * 0.28, 3.8]), R.leaf, { s, t: 2.5, much: 1.3, w: 3, h: 2 });
/** A roof whose long side is to the front: eaves [w] wide at row [y], its ridge [r] wide and [h] rows higher. */
function roof(it, cx, y, w, r, h, ramp, { tw = 6, th = 4, sag = 1.6, t = 2.9 } = {}) {
  const [x0, x1] = [cx - w / 2, cx + w / 2];
  const top = (px) => { const u = Math.abs(px + 0.5 - cx); return u <= r / 2 ? y - h + Math.cos((u / (r / 2 || 1)) * Math.PI / 2) * sag : y - h + ((u - r / 2) / (w / 2 - r / 2)) ** 0.86 * h; };
  it.fill(x0, y - h - 1, x1, y - 1, (px, py) => py >= Math.round(top(px)), tiles(ramp, { w: tw, h: th, y: y - h, t, round: true, lit: (px, py) => -(px - cx) / (w * 0.42) + (py < top(px) + 2 ? 0.5 : 0) }));
  it.rect(x0 - 1, y, w + 2, 2, (px, py) => tone(ramp, (py === y ? 1.7 : 0.5) - (px - cx) / w));
  it.rect(cx - r / 2, Math.round(y - h + sag) - 1, r, 2, (px, py) => tone(ramp, (py < y - h + sag ? 4.6 : 3.4) - (mod(px, 5) === 0 ? 1.2 : 0)));
}
/** The front of one that has its gable to us, with boards along its edges. */
function gable(it, cx, y, w, h, wall, edge) {
  it.poly([[cx - w / 2, y], [cx, y - h], [cx + w / 2, y]], wall);
  it.way([[cx - w / 2 - 3, y + 1], [cx, y - h - 2]], 3, (px, py) => tone(edge, 4)); it.way([[cx, y - h - 2], [cx + w / 2 + 3, y + 1]], 3, () => edge[2]);
}
const beam = (it, points, w = 2) => it.way(points, w, (px, py) => tone(R.bark, 1.6 + at(px, py, 3) * 0.9));
const sun = (cx, w, much = 1.3) => (px) => -((px - cx) / (w / 2)) * much * 0.6;

// ---- small and cosy ---------------------------------------------------------------------------------------------------

const SMALL = {
  home: Object.assign((it) => {
    it.rect(X - 13, F - 38, 26, 38, bricks(R.stone, { w: 7, h: 5, t: 3.3, some: 0.45, lit: (px, py) => barrel(X - 13, X + 13, 2)(px) - (py < F - 34 ? 1 : 0) }));
    it.poly([[X - 20, F - 36], [X - 12, F - 47], [X, F - 70], [X + 12, F - 47], [X + 20, F - 36]], tiles(R.red, { w: 5, h: 4, y: F - 70, round: true, lit: (px) => barrel(X - 18, X + 18, 2.4)(px) }));
    it.rect(X - 20, F - 37, 41, 2, (px) => tone(R.red, 1.4 - (px - X) * 0.04));
    it.rect(X, F - 77, 1, 8, '#4f566d'); it.rect(X - 3, F - 75, 7, 1, '#4f566d'); it.set(X + 3, F - 76, R.gold[4]); it.set(X + 4, F - 75, R.gold[3]);
    round(it, X, F - 28, 3.6);
    door(it, X, F, 9, 15, R.teal, { lamp: 1 });
    ivy(it, X - 11, 26, 1, 4); pot(it, X + 13);
  }, { shade: [0, 22] }),
  library: Object.assign((it) => {
    chimney(it, X + 17, F - 74, 7, 22);
    it.rect(X - 21, F - 21, 42, 21, bricks(R.stone, { w: 8, h: 5, t: 3.5, some: 0.4, lit: sun(X, 42) }));
    it.rect(X - 25, F - 41, 50, 20, plain(R.plaster, { t: 4, lit: (px, py) => sun(X, 50)(px) - (py < F - 38 ? 1.2 : 0) }));
    beam(it, [[X - 25, F - 21], [X + 24, F - 21]], 3); beam(it, [[X - 25, F - 31], [X + 24, F - 31]], 1.4);
    for (const dx of [-25, -13, 11, 23]) beam(it, [[X + dx, F - 40], [X + dx, F - 21]]);
    for (const d of [-1, 1]) beam(it, [[X + d * 23, F - 39], [X + d * 13, F - 24]], 1.4);
    for (let dx = -23; dx < 24; dx += 6) it.rect(X + dx, F - 19, 2, 2, R.bark[1]);
    roof(it, X, F - 41, 60, 34, 25, R.blue);
    // A gable in the roof, with an open book on it.
    gable(it, X, F - 41, 22, 19, plain(R.plaster, { t: 4 }), R.bark);
    pane(it, X - 4, F - 53, 8, 9, { arch: 4, books: 5, bars: 0 });
    for (const dx of [-21, 12]) pane(it, X + dx + 1, F - 37, 8, 13, { bars: 2, books: dx + 40 });
    pane(it, X - 7, F - 37, 14, 13, { bars: 2, books: 8 });
    pane(it, X - 18, F - 15, 10, 9, { bars: 2, books: 11, box: 3 });
    door(it, X + 8, F, 9, 14, R.red, { lamp: -1 });
    // Somebody has left some there.
    for (const [i, [dx, c]] of [[0, R.red], [1, R.gold], [0, R.leaf]].entries()) it.rect(X + 20 + dx, F - 2 - i * 2, 8, 2, (px, py) => (mod(py, 2) ? c[2] : c[4]));
    bushes(it, [[X - 25, 7]], 5); ivy(it, X + 22, 34, -1, 7);
  }, { shade: [0, 34] }),
  museum: Object.assign((it) => {
    // Two wings with light from above, and a front with steps on both sides.
    for (const d of [-1, 1]) {
      it.rect(X + d * 27 - 14, F - 23, 28, 23, bricks(R.brick, { t: 3.2, some: 0.5, lit: (px, py) => sun(X, 84)(px) - (py < F - 20 ? 0.9 : 0) }));
      roof(it, X + d * 28, F - 23, 32, 20, 13, R.brick, { t: 2.3 });
      it.poly([[X + d * 28 - 9, F - 26], [X + d * 28 - 6, F - 33], [X + d * 28 + 8, F - 33], [X + d * 28 + 11, F - 26]], (px, py) => (mod(px - X, 6) === 0 ? R.cream[3] : tone(R.blue, 4.6 - (py - F + 33) * 0.2)), (px) => (mod(px - X, 6) === 0 ? '#6b4a3c' : WARM));
    }
    const steps = (px, py) => { const u = Math.abs(px + 0.5 - X); const row = F - py; return u < 17 && (row < 34 || u < 17 - (Math.floor((row - 34) / 5) + 1) * 4); };
    it.fill(X - 18, F - 53, X + 18, F - 1, steps, bricks(R.brick, { t: 3.3, some: 0.5, lit: sun(X, 34, 1.7) }));
    it.fill(X - 18, F - 55, X + 18, F, (px, py) => !steps(px, py) && steps(px, py + 1) && steps(px, py + 2), R.cream[4]);
    it.rect(X - 17, F - 31, 34, 1, R.cream[3]); it.rect(X - 17, F - 1, 34, 1, R.stone[2]);
    // A palette for a sign.
    it.disc(X, F - 40, 6.4, 5, R.wood[4]); it.disc(X + 3, F - 38, 1.6, 1.4, R.brick[1]); for (const [dx, dy, c] of [[-4, 0, '#e8543f'], [-2, -3, '#ffe06a'], [1, -4, '#5690b5'], [4, -2, '#62a553']]) it.rect(X + dx - 1, F - 40 + dy, 2, 2, c);
    // Big pictures behind big windows.
    pane(it, X - 13, F - 28, 26, 11, { bars: 0, frame: R.gold });
    it.rect(X - 12, F - 27, 24, 9, (px, py) => (py > F - 21 ? '#5aa05a' : py > F - 23 ? '#83bf62' : Math.hypot(px - X - 5, py - F + 25) < 2.6 ? '#fff0ae' : '#8fd0ea'), (px, py) => (py > F - 21 ? '#7a9a4a' : Math.hypot(px - X - 5, py - F + 25) < 2.6 ? '#fff6cf' : '#f0c98a'));
    for (const [d, c, e] of [[-1, '#e5786a', '#ffe0a8'], [1, '#6a7fd0', '#cfe3ff']]) { pane(it, X + d * 29 - 7, F - 18, 14, 11, { bars: 0 }); it.rect(X + d * 29 - 5, F - 16, 10, 7, (px, py) => (Math.hypot(px - X - d * 29, py - F + 12) < 3 ? e : c), (px, py) => (Math.hypot(px - X - d * 29, py - F + 12) < 3 ? '#fff6cf' : mix(c, WARM, 0.4))); }
    door(it, X, F, 9, 13, R.gold, { frame: R.cream });
    pot(it, X - 13, R.teal); pot(it, X + 12, R.teal); bushes(it, [[X - 38, 6], [X + 39, 6]], 8);
  }, { shade: [0, 42] }),
  hall: Object.assign((it) => {
    // A barn with a roof that breaks, and a stage behind its door.
    const wide = (py) => { const h = F - 24 - py; return h < 0 ? 25 : h < 14 ? 25 - h * 0.42 + 3 : 22 - (h - 14) * 1.35; };
    it.fill(X - 30, F - 56, X + 30, F, (px, py) => Math.abs(px + 0.5 - X) < (py > F - 24 ? 23 : wide(py) - 2), planks(R.plum, { w: 5, t: 3.4, lit: sun(X, 46, 1.6) }));
    for (let py = F - 57; py < F - 21; py++) { const u = wide(py); if (u < 1) continue; for (const d of [-1, 1]) for (let k = 0; k < 4; k++) it.set(X + d * (u - k) - (d > 0 ? 1 : 0), py, tone(R.plum, d < 0 ? 5 - k : 2 - (k > 2 ? 1 : 0))); }
    for (const d of [-1, 1]) it.rect(d < 0 ? X - 30 : X + 25, F - 24, 5, 2, R.plum[d < 0 ? 4 : 1]);
    // The bell over it.
    it.rect(X - 6, F - 66, 12, 12, (px) => (Math.abs(px + 0.5 - X) > 4 ? tone(R.cream, 4 - (px - X) * 0.16) : '#4a3a5e')); it.poly([[X - 9, F - 65], [X, F - 76], [X + 9, F - 65]], tiles(R.gold, { w: 4, h: 3, y: F - 76, t: 3 })); it.disc(X, F - 60, 3, 3.6, (px) => tone(R.gold, 4 - (px - X) * 0.6)); it.rect(X - 4, F - 58, 8, 1, R.gold[2]);
    it.fill(X - 13, F - 24, X + 13, F, arched(X - 13, F - 24, 26, 24, 11), (px) => tone(R.cream, px < X ? 4 : 2.8));
    it.fill(X - 11, F - 22, X + 11, F, arched(X - 11, F - 22, 22, 22, 10), (px, py) => tone(R.gold, 5 - Math.hypot(px - X, py - F + 14) * 0.13), (px, py) => (Math.hypot(px - X, py - F + 12) < 9 ? HOT : WARM));
    for (let i = 0; i < 5; i++) for (const d of [-1, 1]) for (let py = F - 22 + Math.round(i * 0.2); py < F - 3 - i * 2; py++) { const px = d < 0 ? X - 11 + i : X + 10 - i; if (arched(X - 11, F - 22, 22, 22, 10)(px, py)) it.set(px, py, tone(R.red, i % 2 ? 3.6 : 2.2), tone(R.red, i % 2 ? 3 : 1.8)); }
    it.rect(X - 11, F - 3, 22, 3, planks(R.wood, { w: 4, t: 3.6 }), '#c78a39'); it.glow(X, F - 10, 34, 0.5);
    round(it, X, F - 38, 4.6, { frame: R.gold });
    // Lights along the eave.
    for (let k = -22; k <= 22; k += 4) { const y = F - 27 + Math.round(Math.abs(Math.sin((k / 22) * Math.PI)) * 2); it.set(X + k, y, ['#ffe06a', '#ff9c8a', '#a5e0cf'][mod(k / 4, 3)], '#fff4ba'); if (k % 8 === 0) it.glow(X + k, y, 8, 0.4); }
    pot(it, X - 19); pot(it, X + 18);
  }, { shade: [0, 32] }),
  travels: Object.assign((it) => {
    // A round tower with somewhere to look out from, and a house beside it.
    it.rect(X - 10, F - 27, 34, 27, planks(R.teal, { w: 4, t: 3.6, lying: true, lit: (px, py) => -(px - X) * 0.03 - (py < F - 24 ? 1.1 : 0) }));
    roof(it, X + 8, F - 27, 42, 24, 17, R.brick, { t: 2.7 });
    it.rect(X - 27, F - 47, 22, 47, planks(R.cream, { w: 4, t: 3.9, lying: true, lit: barrel(X - 27, X - 5, 2) }));
    it.rect(X - 30, F - 50, 28, 3, (px) => tone(R.wood, 4 - (px - X + 16) * 0.07)); for (let k = -29; k < -2; k += 4) it.rect(X + k, F - 55, 1, 5, R.wood[3]); it.rect(X - 30, F - 56, 28, 1, R.wood[5]);
    it.rect(X - 23, F - 60, 14, 10, (px) => tone(R.teal, 3.4 - (px - X + 16) * 0.12)); it.rect(X - 21, F - 58, 10, 6, (px) => (mod(px - X, 4) === 0 ? R.cream[3] : R.blue[4]), (px) => (mod(px - X, 4) === 0 ? '#6b4a3c' : HOT)); it.glow(X - 16, F - 55, 30, 0.5);
    it.poly([[X - 27, F - 59], [X - 16, F - 70], [X - 5, F - 59]], tiles(R.brick, { w: 5, h: 3, y: F - 70, t: 2.9 }));
    it.disc(X - 16, F - 74, 4, 4, (px, py) => (at(Math.floor(px / 2), Math.floor(py / 2), 9) > 0.55 ? R.leaf[3] : tone(R.blue, px + py < X - 16 + F - 74 ? 4 : 3)));
    round(it, X - 16, F - 36, 3.6); round(it, X - 16, F - 21, 3.6);
    pane(it, X + 12, F - 20, 9, 10, { bars: 2, box: 4 });
    door(it, X + 1, F, 9, 15, R.red, { lamp: 0 });
    // Signs to elsewhere, and what they came with.
    it.rect(X + 32, F - 24, 2, 24, (px) => R.wood[px === X + 32 ? 4 : 2]); for (const [y, d, c] of [[22, 1, R.red], [16, -1, R.blue], [10, 1, R.gold]]) it.poly(d > 0 ? [[X + 29, F - y], [X + 41, F - y], [X + 44, F - y + 2.5], [X + 41, F - y + 5], [X + 29, F - y + 5]] : [[X + 37, F - y], [X + 25, F - y], [X + 22, F - y + 2.5], [X + 25, F - y + 5], [X + 37, F - y + 5]], (px, py) => c[py === F - y ? 4 : 3]);
    it.rect(X - 38, F - 8, 12, 8, (px, py) => (Math.abs(px - X + 32) === 3 ? R.bark[1] : tone(R.wood, 3.4 - (py - F + 8) * 0.12))); it.rect(X - 34, F - 10, 4, 2, R.bark[2]); it.rect(X - 36, F - 14, 9, 4, (px) => tone(R.red, 3.4 - (px - X + 32) * 0.16));
  }, { shade: [0, 36] }),
};

// ---- larger -----------------------------------------------------------------------------------------------------------

/** A dome with ribs, [w] wide at row [y] and [h] high; or one of tiles, where it is [roofed]. */
function dome(it, cx, y, w, h, ramp, ribs = 6, line = R.gold, roofed = false) {
  const t = roofed ? tiles(ramp, { w: 5, h: 3, y: y - h, t: 2.9, round: true }) : null;
  it.fill(cx - w / 2, y - h, cx + w / 2, y, (px, py) => ((px + 0.5 - cx) / (w / 2)) ** 2 + ((py + 0.5 - y) / h) ** 2 < 1, (px, py) => {
    const v = Math.sqrt(Math.max(0.02, 1 - ((py + 0.5 - y) / h) ** 2)); const u = (px + 0.5 - cx) / (w / 2) / v;
    const a = (Math.asin(Math.max(-1, Math.min(1, u))) / Math.PI + 0.5) * ribs; const near = Math.abs(a - Math.round(a));
    if (near < 0.075 && Math.round(a) > 0 && Math.round(a) < ribs) return tone(line, 3.4 - u * 1.4);
    if (t) return tiles(ramp, { w: 5, h: 3, y: y - h, t: 2.9 - u * 1.3 + ((y - py) / h) * 0.6, round: true })(px, py);
    return tone(ramp, 2.7 - u * 1.6 + ((y - py) / h) * 1 + (near > 0.4 ? 0.3 : 0) - (py > y - 2 ? 0.8 : 0));
  });
}
function column(it, x, y0, y1, w = 4) { it.rect(x, y0, w, y1 - y0, (px) => tone(R.cream, [4.8, 4.2, 3, 2][Math.min(3, Math.floor(((px - x) / w) * 4))])); it.rect(x - 1, y0, w + 2, 2, R.cream[4]); it.rect(x - 1, y1 - 2, w + 2, 2, (px) => R.cream[px < x + w / 2 ? 4 : 2]); }
/** A raven that turns with the wind. */
const vane = (it, x, y) => { it.rect(x, y, 1, 9, '#4f566d'); it.rect(x - 4, y + 5, 9, 1, '#4f566d'); it.set(x - 4, y + 4, R.gold[4]); it.set(x + 4, y + 4, R.gold[4]); it.poly([[x - 5, y + 1], [x - 1, y - 3], [x + 2, y - 4], [x + 5, y - 2], [x + 2, y], [x - 1, y + 2]], '#33384d'); it.set(x + 5, y - 2, R.gold[4]); it.set(x + 6, y - 2, R.gold[3]); };

const LARGE = {
  home: Object.assign((it) => {
    it.rect(X - 13, F - 42, 26, 42, planks(R.cream, { w: 5, t: 3.8, lit: barrel(X - 13, X + 13, 2.6) }));
    it.rect(X - 14, F - 9, 28, 9, bricks(R.stone, { w: 6, h: 4, t: 3.1, some: 0.6, lit: barrel(X - 14, X + 14, 2.4) }));
    for (const y of [40, 27, 14]) it.rect(X - 14, F - y, 28, 2, (px, py) => tone(R.iron, 3.6 + barrel(X - 14, X + 14, 2.4)(px) - (py - F + y)));
    it.poly([[X - 20, F - 41], [X - 14, F - 49], [X - 5, F - 66], [X, F - 71], [X + 5, F - 66], [X + 14, F - 49], [X + 20, F - 41]], tiles(R.red, { w: 5, h: 4, y: F - 71, round: true, lit: (px) => barrel(X - 18, X + 18, 2.4)(px) }));
    it.rect(X - 20, F - 42, 41, 2, (px) => tone(R.red, 1.4 - (px - X) * 0.04)); vane(it, X, F - 80);
    round(it, X, F - 32, 3.8, { frame: R.wood }); door(it, X, F, 9, 15, R.teal, { lamp: 1 });
    for (let y = F - 3; y > F - 41; y -= 4) it.rect(X + 16, y, 5, 1, R.wood[4]); it.rect(X + 15, F - 42, 1, 42, R.wood[3]); it.rect(X + 21, F - 42, 1, 42, R.wood[2]);
    ivy(it, X - 12, 28, 1, 4); bushes(it, [[X - 17, 5]], 5);
  }, { shade: [0, 22] }),
  library: Object.assign((it) => {
    const w = 48;
    chimney(it, X - 22, F - 72, 7, 20);
    // Its clock has a tower of its own: stone below, timber above.
    it.rect(X + 23, F - 46, 18, 46, bricks(R.stone, { w: 7, h: 5, t: 3.6, some: 0.45, lit: sun(X + 32, 18, 1.8) }));
    it.rect(X + 21, F - 68, 22, 23, plain(R.plaster, { t: 4, lit: sun(X + 32, 22, 1.5) }));
    for (const dx of [21, 41]) beam(it, [[X + dx, F - 68], [X + dx, F - 46]]); beam(it, [[X + 21, F - 45], [X + 42, F - 45]], 3); beam(it, [[X + 21, F - 67], [X + 42, F - 67]]);
    it.poly([[X + 17, F - 67], [X + 25, F - 80], [X + 32, F - 96], [X + 39, F - 80], [X + 47, F - 67]], tiles(R.blue, { w: 5, h: 4, y: F - 96, t: 2.9, round: true, lit: (px) => -(px - X - 32) * 0.13 })); it.rect(X + 32, F - 100, 1, 6, '#4f566d'); it.disc(X + 32.5, F - 101, 1.8, 1.8, R.gold[4]);
    it.disc(X + 32, F - 56, 7, 7, (px, py) => tone(R.gold, 3.8 - (px + py - X - 32 - F + 56) * 0.12)); it.disc(X + 32, F - 56, 5.4, 5.4, '#fffaf0', HOT); it.rect(X + 32, F - 60, 1, 5, '#3b3350'); it.rect(X + 32, F - 56, 4, 1, '#3b3350'); it.glow(X + 32, F - 56, 14, 0.4);
    pane(it, X + 29, F - 38, 6, 11, { arch: 3, bars: 1 }); pane(it, X + 29, F - 18, 6, 11, { arch: 3, bars: 1 });
    it.rect(X - 26, F - 23, w, 23, bricks(R.stone, { w: 8, h: 5, t: 3.6, some: 0.42, lit: sun(X - 2, w, 1.5) }));
    it.rect(X - 28, F - 45, w + 3, 22, plain(R.plaster, { t: 4, lit: (px, py) => sun(X - 2, w)(px) - (py < F - 42 ? 1.2 : 0) }));
    beam(it, [[X - 28, F - 23], [X + 22, F - 23]], 3); beam(it, [[X - 28, F - 34], [X + 22, F - 34]], 1.4);
    for (const dx of [-28, -15, 9, 21]) beam(it, [[X + dx, F - 44], [X + dx, F - 23]]);
    beam(it, [[X - 26, F - 26], [X - 17, F - 33]], 1.4); beam(it, [[X + 19, F - 26], [X + 11, F - 33]], 1.4);
    for (let dx = -26; dx < 22; dx += 6) it.rect(X + dx, F - 21, 2, 2, R.bark[1]);
    roof(it, X - 3, F - 45, w + 13, 36, 24, R.blue);
    // An open book on its roof.
    gable(it, X - 3, F - 45, 26, 20, plain(R.plaster, { t: 4 }), R.bark);
    it.poly([[X - 11, F - 55], [X - 3, F - 52], [X + 5, F - 55], [X + 5, F - 48], [X - 3, F - 45], [X - 11, F - 48]], (px) => (px === X - 3 ? R.red[1] : px < X - 3 ? R.red[3] : R.red[2])); it.poly([[X - 10, F - 57], [X - 3, F - 54], [X + 4, F - 57], [X + 4, F - 50], [X - 3, F - 47], [X - 10, F - 50]], (px, py) => (px === X - 3 ? R.cream[2] : mod(py, 2) ? '#ffffff' : R.cream[3]));
    for (const dx of [-25, 11]) pane(it, X + dx, F - 40, 8, 13, { bars: 2, books: dx + 40 });
    pane(it, X - 11, F - 40, 17, 13, { bars: 2, books: 8 });
    pane(it, X - 23, F - 17, 12, 11, { arch: 4, bars: 2, books: 11, box: 3 }); pane(it, X + 11, F - 17, 8, 11, { arch: 4, bars: 2, books: 14 });
    door(it, X - 2, F, 10, 15, R.red, { lamp: 1 }); bushes(it, [[X - 28, 6]], 5); ivy(it, X + 40, 30, -1, 7);
    for (const [i, c] of [R.red, R.gold, R.leaf].entries()) it.rect(X + 12 + (i % 2), F - 2 - i * 2, 8, 2, (px, py) => (mod(py, 2) ? c[2] : c[4]));
  }, { shade: [4, 40] }),
  museum: Object.assign((it) => {
    for (const d of [-1, 1]) {
      it.rect(X + d * 32 - 14, F - 25, 28, 25, bricks(R.brick, { t: 3.2, some: 0.5, lit: (px, py) => sun(X, 92)(px) - (py < F - 22 ? 0.9 : 0) }));
      roof(it, X + d * 33, F - 25, 33, 21, 13, R.brick, { t: 2.3 });
      it.poly([[X + d * 33 - 9, F - 28], [X + d * 33 - 6, F - 35], [X + d * 33 + 8, F - 35], [X + d * 33 + 11, F - 28]], (px, py) => (mod(px - X, 6) === 0 ? R.cream[3] : tone(R.blue, 4.6 - (py - F + 35) * 0.2)), (px) => (mod(px - X, 6) === 0 ? '#6b4a3c' : WARM)); it.glow(X + d * 33, F - 31, 16, 0.3);
    }
    for (const [d, c, e] of [[-1, '#e5786a', '#ffe0a8'], [1, '#6a7fd0', '#cfe3ff']]) { pane(it, X + d * 34 - 7, F - 19, 14, 12, { bars: 0, frame: R.gold }); it.rect(X + d * 34 - 6, F - 18, 12, 10, (px, py) => (Math.hypot(px + 0.5 - X - d * 34, py - F + 13) < 3.4 ? e : py > F - 11 ? mix(c, '#2a1c30', 0.35) : c), (px, py) => (Math.hypot(px + 0.5 - X - d * 34, py - F + 13) < 3.4 ? '#fff6cf' : mix(c, WARM, 0.4))); }
    dome(it, X, F - 47, 28, 14, R.teal, 6, R.cream); it.rect(X, F - 65, 1, 5, '#4f566d'); it.disc(X + 0.5, F - 65, 1.8, 1.8, R.gold[4]);
    it.rect(X - 21, F - 36, 42, 33, bricks(R.brick, { t: 2.4, some: 0.5, lit: (px, py) => (py < F - 32 ? -1 : 0) }));
    door(it, X, F - 4, 10, 18, R.gold, { frame: R.cream, step: false });
    for (const x of [-20, -12, 8, 16]) column(it, X + x, F - 37, F - 4, 4);
    it.rect(X - 23, F - 41, 46, 4, (px, py) => tone(R.cream, 4.6 - (py - F + 41) * 0.8 - (px - X) * 0.02));
    it.poly([[X - 25, F - 41], [X, F - 55], [X + 25, F - 41]], (px, py) => tone(R.cream, 4.2 - (px - X) * 0.03)); it.poly([[X - 18, F - 42], [X, F - 52], [X + 18, F - 42]], bricks(R.brick, { t: 3, some: 0.4 }));
    // A palette for a sign.
    it.disc(X, F - 46, 6, 4, R.wood[4]); it.disc(X + 3, F - 45, 1.4, 1.2, R.brick[1]); for (const [dx, dy, c] of [[-4, 0, '#e8543f'], [-2, -2, '#ffe06a'], [1, -3, '#5690b5'], [4, -2, '#62a553']]) it.rect(X + dx - 1, F - 46 + dy, 2, 1, c);
    for (let i = 0; i < 4; i++) it.rect(X - 23 - i * 2, F - 4 + i, 46 + i * 4, 1, i % 2 ? R.stone[3] : R.stone[5]);
    pot(it, X - 25, R.teal); pot(it, X + 25, R.teal); bushes(it, [[X - 44, 5], [X + 45, 5]], 8);
  }, { shade: [0, 48] }),
  hall: Object.assign((it) => {
    for (const d of [-1, 1]) {
      it.rect(X + d * 29 - 7, F - 47, 14, 47, planks(R.plum, { w: 4, t: 4.2, lit: barrel(X + d * 29 - 7, X + d * 29 + 7, 2) })); it.rect(X + d * 29 - 7, F - 8, 14, 8, bricks(R.stone, { w: 6, h: 4, t: 3.2, some: 0.5, lit: barrel(X + d * 29 - 7, X + d * 29 + 7, 2) })); it.rect(X + d * 29 - 9, F - 49, 18, 3, (px, py) => tone(R.cream, 4.4 - (py - F + 49) * 0.9));
      dome(it, X + d * 29, F - 49, 20, 15, R.gold, 0, R.gold, true); it.rect(X + d * 29, F - 68, 1, 5, '#4f566d'); it.disc(X + d * 29 + 0.5, F - 68, 1.6, 1.6, R.gold[5]);
      it.fill(X + d * 29 - 4, F - 44, X + d * 29 + 4, F - 33, arched(X + d * 29 - 4, F - 44, 8, 11, 4), '#4a3566'); it.disc(X + d * 29, F - 38, 2.6, 3, (px) => tone(R.gold, 4 - (px - X - d * 29) * 0.6)); it.rect(X + d * 29 - 3, F - 36, 7, 1, R.gold[2]);
      pane(it, X + d * 29 - 3, F - 25, 6, 13, { arch: 3, bars: 1 });
    }
    // The barn between them, and what is played behind its door.
    const wide = (py) => { const h = F - 27 - py; return h < 0 ? 24 : h < 13 ? 24 - h * 0.42 + 3 : 21.5 - (h - 13) * 1.3; };
    it.fill(X - 30, F - 58, X + 30, F, (px, py) => Math.abs(px + 0.5 - X) < (py > F - 27 ? 22 : wide(py) - 2), planks(R.plum, { w: 5, t: 3.3, lit: sun(X, 46, 1.6) }));
    for (let py = F - 58; py < F - 24; py++) { const u = wide(py); if (u < 1) continue; for (const d of [-1, 1]) for (let k = 0; k < 4; k++) it.set(X + d * (u - k) - (d > 0 ? 1 : 0), py, tone(k === 0 ? R.cream : R.plum, d < 0 ? 5 - k : 2.4 - (k > 2 ? 1 : 0))); }
    it.fill(X - 14, F - 24, X + 14, F, arched(X - 14, F - 24, 28, 24, 12), (px) => tone(R.gold, px < X ? 4 : 2.8));
    it.fill(X - 12, F - 22, X + 12, F, arched(X - 12, F - 22, 24, 22, 11), (px, py) => tone(R.gold, 5 - Math.hypot(px - X, py - F + 13) * 0.13), (px, py) => (Math.hypot(px - X, py - F + 11) < 9 ? HOT : WARM));
    for (let i = 0; i < 6; i++) for (const d of [-1, 1]) for (let py = F - 22; py < F - 3 - i * 2; py++) { const px = d < 0 ? X - 12 + i : X + 11 - i; if (arched(X - 12, F - 22, 24, 22, 11)(px, py)) it.set(px, py, tone(R.red, i % 2 ? 3.6 : 2.2), tone(R.red, i % 2 ? 3 : 1.8)); }
    it.rect(X - 12, F - 3, 24, 3, planks(R.wood, { w: 4, t: 3.6 }), '#c78a39'); it.glow(X, F - 10, 36, 0.5);
    round(it, X, F - 40, 4.8, { frame: R.gold });
    for (let k = -20; k <= 20; k += 4) { const y = F - 28 + Math.round(Math.abs(Math.sin((k / 20) * Math.PI)) * 2); it.set(X + k, y, ['#ffe06a', '#ff9c8a', '#a5e0cf'][mod(k / 4, 3)], '#fff4ba'); if (k % 8 === 0) it.glow(X + k, y, 8, 0.4); }
    // Two notes over it.
    for (const [ox, oy, c] of [[1, 1, R.gold[1]], [0, 0, R.gold[4]]]) { it.poly([[X - 6 + ox, F - 74 + oy], [X + 7 + ox, F - 77 + oy], [X + 7 + ox, F - 73 + oy], [X - 6 + ox, F - 70 + oy]], c); it.rect(X - 6 + ox, F - 72 + oy, 2, 9, c); it.rect(X + 5 + ox, F - 75 + oy, 2, 9, c); it.disc(X - 6.5 + ox, F - 63 + oy, 3, 2.3, c); it.disc(X + 4.5 + ox, F - 66 + oy, 3, 2.3, c); }
    pot(it, X - 19); pot(it, X + 18);
  }, { shade: [0, 42] }),
  travels: Object.assign((it) => {
    // A tower to look out from, and beside it a dome that opens to the stars.
    it.rect(X - 14, F - 27, 40, 27, planks(R.teal, { w: 4, t: 3.6, lying: true, lit: (px, py) => -(px - X) * 0.03 - (py < F - 24 ? 1.1 : 0) })); it.rect(X - 14, F - 7, 40, 7, bricks(R.stone, { w: 6, h: 4, t: 3.4, some: 0.5, lit: sun(X + 6, 40) }));
    dome(it, X + 8, F - 28, 42, 19, R.red, 8, R.cream); it.rect(X - 14, F - 30, 43, 3, (px, py) => tone(R.cream, 4.6 - (py - F + 30) * 0.8 - (px - X) * 0.02));
    it.poly([[X + 10, F - 44], [X + 16, F - 42], [X + 20, F - 31], [X + 12, F - 31]], '#1d3a48', '#3c5a7a'); it.way([[X + 15, F - 39], [X + 29, F - 51]], 5, (px, py) => tone(R.gold, 4 - (py - F + 45) * 0.12 - (px - X - 22) * 0.08)); it.way([[X + 27, F - 49], [X + 31, F - 53]], 7, R.gold[2]);
    it.rect(X - 29, F - 49, 22, 49, planks(R.cream, { w: 4, t: 3.9, lying: true, lit: barrel(X - 29, X - 7, 2) })); it.rect(X - 30, F - 8, 24, 8, bricks(R.stone, { w: 6, h: 4, t: 3.4, some: 0.5, lit: barrel(X - 30, X - 6, 2) }));
    it.rect(X - 32, F - 52, 28, 3, (px) => tone(R.wood, 4 - (px - X + 18) * 0.07)); for (let k = -31; k < -4; k += 4) it.rect(X + k, F - 57, 1, 5, R.wood[3]); it.rect(X - 32, F - 58, 28, 1, R.wood[5]);
    it.rect(X - 25, F - 62, 14, 10, (px) => tone(R.teal, 3.4 - (px - X + 18) * 0.12)); it.rect(X - 23, F - 60, 10, 6, (px) => (mod(px - X, 4) === 0 ? R.cream[3] : R.blue[4]), (px) => (mod(px - X, 4) === 0 ? '#6b4a3c' : HOT)); it.glow(X - 18, F - 57, 30, 0.5);
    it.poly([[X - 29, F - 61], [X - 18, F - 71], [X - 7, F - 61]], tiles(R.red, { w: 5, h: 3, y: F - 71, t: 2.9, round: true }));
    const [gx, gy] = [X - 18, F - 79]; it.rect(gx - 1, gy + 6, 3, 3, R.gold[2]);
    it.disc(gx, gy, 7, 7, (px, py) => tone(rough((px - gx) / 4 + 40, (py - gy) / 4 + 9, 3) > 0.52 ? R.leaf : R.blue, 3 - ((px - gx) + (py - gy)) / 9)); it.fill(gx - 10, gy - 10, gx + 10, gy + 10, (px, py) => { const d = Math.hypot(px + 0.5 - gx, py + 0.5 - gy); return d > 7.6 && d < 9 && px < gx + 5; }, R.gold[4]);
    round(it, X - 18, F - 38, 3.6); round(it, X - 18, F - 23, 3.6);
    pane(it, X + 13, F - 21, 9, 9, { bars: 2, box: 4 }); door(it, X + 2, F, 9, 15, R.red, { lamp: 0 });
    it.rect(X + 34, F - 26, 2, 26, (px) => R.wood[px === X + 34 ? 4 : 2]); for (const [y, d, c] of [[24, 1, R.red], [18, -1, R.blue], [12, 1, R.gold]]) it.poly(d > 0 ? [[X + 31, F - y], [X + 43, F - y], [X + 46, F - y + 2.5], [X + 43, F - y + 5], [X + 31, F - y + 5]] : [[X + 39, F - y], [X + 27, F - y], [X + 24, F - y + 2.5], [X + 27, F - y + 5], [X + 39, F - y + 5]], (px, py) => c[py === F - y ? 4 : 3]);
    it.rect(X - 41, F - 8, 12, 8, (px, py) => (Math.abs(px - X + 35) === 3 ? R.bark[1] : tone(R.wood, 3.4 - (py - F + 8) * 0.12))); it.rect(X - 37, F - 10, 4, 2, R.bark[2]); it.rect(X - 39, F - 14, 9, 4, (px) => tone(R.red, 3.4 - (px - X + 35) * 0.16));
  }, { shade: [0, 40] }),
};

// ---- like a palace -----------------------------------------------------------------------------------------------------

const PALACE = {
  home: Object.assign((it) => {
    it.rect(X - 13, F - 44, 26, 44, planks(R.cream, { w: 5, t: 3.8, lit: barrel(X - 13, X + 13, 2.6) }));
    for (const y of [40, 28, 16, 4]) it.rect(X - 13, F - y, 26, 2, (px, py) => tone(R.iron, 3.4 + barrel(X - 13, X + 13, 2.4)(px) - (py - F + y)));
    it.fill(X - 16, F - 62, X + 16, F - 44, (px, py) => ((px + 0.5 - X) / 16) ** 2 + ((py + 0.5 - F + 44) / 17) ** 2 < 1, tiles(R.red, { w: 5, h: 3, y: F - 62, t: 2.9, round: true, lit: barrel(X - 16, X + 16, 3) }));
    it.rect(X - 16, F - 45, 32, 2, (px) => tone(R.red, 2 - (px - X) * 0.06)); it.rect(X - 1, F - 66, 3, 5, R.gold[4]); it.disc(X + 0.5, F - 67, 2, 2, R.gold[4]);
    round(it, X, F - 32, 3.8, { frame: R.wood }); door(it, X, F, 9, 15, R.wood, { lamp: 1 });
    for (let y = F - 2; y > F - 43; y -= 4) it.rect(X + 15, y, 5, 1, R.iron[4]); it.rect(X + 14, F - 44, 1, 44, R.iron[3]); it.rect(X + 20, F - 44, 1, 44, R.iron[2]);
    bushes(it, [[X - 14, 5]], 5);
  }, { shade: [0, 20] }),
  library: Object.assign((it) => {
    const w = 48;
    // A clock in its own tower.
    it.rect(X + 23, F - 64, 18, 64, bricks(R.stone, { w: 7, h: 5, t: 3.7, some: 0.3, lit: sun(X + 32, 18, 1.8) }));
    it.poly([[X + 19, F - 63], [X + 32, F - 92], [X + 45, F - 63]], tiles(R.blue, { w: 5, h: 4, y: F - 92, t: 2.9, lit: (px) => -(px - X - 32) * 0.13 })); it.rect(X + 31, F - 97, 2, 6, R.gold[4]); it.rect(X + 21, F - 65, 22, 3, (px, py) => tone(R.cream, 4.4 - (px - X - 32) * 0.1 - (py - F + 65) * 0.6));
    it.disc(X + 32, F - 54, 7, 7, (px, py) => tone(R.gold, 3.8 - (px + py - X - 32 - F + 54) * 0.12)); it.disc(X + 32, F - 54, 5.4, 5.4, '#fffaf0', HOT); it.rect(X + 32, F - 58, 1, 5, '#3b3350'); it.rect(X + 32, F - 54, 4, 1, '#3b3350'); it.glow(X + 32, F - 54, 14, 0.4);
    pane(it, X + 29, F - 41, 6, 12, { arch: 3, bars: 1 }); pane(it, X + 29, F - 20, 6, 12, { arch: 3, bars: 1 });
    it.rect(X - 26, F - 44, w, 44, bricks(R.stone, { w: 8, h: 5, t: 3.8, some: 0.26, lit: sun(X - 2, w, 1.5) }));
    for (const x of [X - 26, X + 19]) for (let y = 0; y < 44; y += 5) it.rect(x + (y % 10 ? 0 : x < X ? 0 : -1), F - 44 + y, y % 10 ? 3 : 4, 4, (px, py) => tone(R.cream, 4.3 - (x > X ? 1 : 0) - (py === F - 41 + y ? 1 : 0)));
    it.rect(X - 27, F - 23, w + 2, 2, (px, py) => tone(R.cream, 4.2 - (py - F + 23) * 1.3 - (px - X) * 0.02)); it.rect(X - 28, F - 46, w + 4, 3, (px, py) => tone(R.cream, 4.6 - (py - F + 46) - (px - X) * 0.02));
    roof(it, X - 2, F - 46, w + 8, 34, 22, R.blue, { sag: 0 });
    for (const dx of [-17, 13]) { gable(it, X - 2 + dx, F - 46, 12, 9, plain(R.cream, { t: 4 }), R.blue); round(it, X - 2 + dx, F - 49, 2.2); }
    // An open book in the middle of it.
    it.poly([[X - 13, F - 47], [X - 2, F - 64], [X + 9, F - 47]], plain(R.cream, { t: 4 })); it.way([[X - 14, F - 46], [X - 2, F - 65], [X + 10, F - 46]], 2, R.gold[3]); it.poly([[X - 9, F - 55], [X - 2, F - 53], [X + 5, F - 55], [X + 5, F - 49], [X - 2, F - 47], [X - 9, F - 49]], (px) => (px === X - 2 ? R.blue[1] : px < X - 2 ? R.blue[3] : R.blue[2])); it.poly([[X - 8, F - 56], [X - 2, F - 54], [X + 4, F - 56], [X + 4, F - 51], [X - 2, F - 49], [X - 8, F - 51]], (px, py) => (px === X - 2 ? R.cream[2] : mod(py, 2) ? '#ffffff' : R.cream[3]));
    for (const dx of [-22, -6, 10]) pane(it, X + dx, F - 40, 8, 14, { arch: 4, bars: 2, books: dx + 30 });
    for (const dx of [-22, 10]) pane(it, X + dx, F - 18, 8, 14, { arch: 4, bars: 2, books: dx + 60 });
    door(it, X - 2, F, 10, 16, R.wood, { frame: R.cream, lamp: 1 }); bushes(it, [[X - 28, 5]], 4);
  }, { shade: [4, 40] }),
  museum: Object.assign((it) => {
    for (const d of [-1, 1]) {
      it.rect(X + d * 32 - 13, F - 26, 26, 26, bricks(R.rose, { w: 8, h: 5, t: 3.6, some: 0.2, lit: sun(X, 90) })); it.rect(X + d * 32 - 15, F - 29, 30, 3, (px, py) => tone(R.cream, 4.4 - (py - F + 29) * 0.8 - (px - X) * 0.012));
      it.poly([[X + d * 32 - 10, F - 29], [X + d * 32 - 6, F - 36], [X + d * 32 + 6, F - 36], [X + d * 32 + 10, F - 29]], (px, py) => (mod(px - X - d * 32, 5) === 0 ? R.iron[3] : tone(R.teal, 4.8 - (py - F + 36) * 0.24)), (px) => (mod(px - X - d * 32, 5) === 0 ? '#5d4a55' : WARM)); it.glow(X + d * 32, F - 32, 16, 0.35);
      // Banners for what is on.
      it.rect(X + d * 32 - 4, F - 23, 8, 18, (px, py) => tone(d < 0 ? R.red : R.blue, 3.6 - (px - X - d * 32) * 0.2)); it.poly([[X + d * 32 - 4, F - 5], [X + d * 32 + 4, F - 5], [X + d * 32, F - 2]], (d < 0 ? R.red : R.blue)[2]); it.disc(X + d * 32, F - 15, 2.6, 2.6, R.gold[4]);
    }
    dome(it, X, F - 45, 30, 15, R.teal, 6, R.cream); it.rect(X - 1, F - 64, 3, 5, R.gold[4]);
    it.rect(X - 21, F - 34, 42, 30, plain(R.rose, { t: 2.2, lit: (px, py) => (py < F - 30 ? -1 : 0) }));
    door(it, X, F - 4, 10, 18, R.gold, { frame: R.cream, step: false });
    for (const x of [-20, -12, 8, 16]) column(it, X + x, F - 35, F - 4, 4);
    it.rect(X - 23, F - 39, 46, 4, (px, py) => tone(R.cream, 4.6 - (py - F + 39) * 0.8 - (px - X) * 0.02));
    it.poly([[X - 25, F - 39], [X, F - 52], [X + 25, F - 39]], (px, py) => tone(R.cream, 4.2 - (px - X) * 0.03)); it.poly([[X - 18, F - 40], [X, F - 49], [X + 18, F - 40]], R.rose[3]); it.rect(X - 5, F - 46, 10, 6, R.gold[3]); it.rect(X - 4, F - 45, 8, 4, (px, py) => (py > F - 43 ? '#6fae58' : '#8fd0ea'));
    for (let i = 0; i < 4; i++) it.rect(X - 23 - i * 2, F - 4 + i, 46 + i * 4, 1, i % 2 ? R.stone[3] : R.stone[5]);
  }, { shade: [0, 48] }),
  hall: Object.assign((it) => {
    for (const d of [-1, 1]) {
      it.rect(X + d * 28 - 7, F - 45, 14, 45, plain(R.plum, { t: 4.3, lit: sun(X + d * 28, 14, 1.4) })); it.rect(X + d * 28 - 9, F - 47, 18, 3, (px, py) => tone(R.cream, 4.4 - (py - F + 47) * 0.9));
      dome(it, X + d * 28, F - 47, 18, 13, R.plum, 4); it.rect(X + d * 28, F - 64, 1, 5, R.gold[4]); it.rect(X + d * 28 - 4, F - 42, 8, 11, (px, py) => (arched(X + d * 28 - 4, F - 42, 8, 11, 4)(px, py) ? '#4a3566' : null)); it.disc(X + d * 28, F - 36, 2.6, 3, (px) => tone(R.gold, 4 - (px - X - d * 28) * 0.6)); it.rect(X + d * 28 - 3, F - 34, 7, 1, R.gold[2]);
      pane(it, X + d * 28 - 3, F - 25, 6, 13, { arch: 3, bars: 1 }); it.rect(X + d * 28 - 7, F - 28, 14, 1, R.cream[3]);
    }
    dome(it, X, F - 29, 50, 28, R.plum, 8);
    it.rect(X - 24, F - 28, 48, 28, plain(R.plum, { t: 4.2, lit: sun(X, 48) })); it.rect(X - 26, F - 31, 52, 4, (px, py) => tone(R.cream, 4.6 - (py - F + 31) * 0.7 - (px - X) * 0.02)); for (let k = -24; k < 24; k += 4) it.rect(X + k, F - 27, 2, 1, R.gold[3]);
    it.fill(X - 15, F - 23, X + 15, F, arched(X - 15, F - 23, 30, 23, 12), (px) => tone(R.gold, px < X ? 4 : 2.6)); it.fill(X - 13, F - 21, X + 13, F, arched(X - 13, F - 21, 26, 21, 11), (px, py) => tone(R.gold, 5 - Math.hypot(px - X, py - F + 12) * 0.13), (px, py) => (Math.hypot(px - X, py - F + 10) < 9 ? HOT : WARM));
    for (let i = 0; i < 6; i++) for (const d of [-1, 1]) for (let py = F - 21; py < F - 3 - i * 2; py++) { const px = d < 0 ? X - 13 + i : X + 12 - i; if (arched(X - 13, F - 21, 26, 21, 11)(px, py)) it.set(px, py, tone(R.red, i % 2 ? 3.6 : 2.2), tone(R.red, i % 2 ? 3 : 1.8)); }
    it.rect(X - 13, F - 3, 26, 3, planks(R.wood, { w: 4, t: 3.6 }), '#c78a39'); it.glow(X, F - 10, 36, 0.5);
    for (const d of [-1, 1]) column(it, X + d * 20 - 2, F - 27, F, 4);
    // Two notes over it.
    for (const [ox, oy, c] of [[1, 1, R.gold[1]], [0, 0, R.gold[4]]]) { it.poly([[X - 6 + ox, F - 71 + oy], [X + 7 + ox, F - 74 + oy], [X + 7 + ox, F - 70 + oy], [X - 6 + ox, F - 67 + oy]], c); it.rect(X - 6 + ox, F - 69 + oy, 2, 9, c); it.rect(X + 5 + ox, F - 72 + oy, 2, 9, c); it.disc(X - 6.5 + ox, F - 60 + oy, 3, 2.3, c); it.disc(X + 4.5 + ox, F - 63 + oy, 3, 2.3, c); }
  }, { shade: [0, 42] }),
  travels: Object.assign((it) => {
    it.rect(X - 38, F - 32, 18, 32, plain(R.sand, { t: 3.7, lit: sun(X - 29, 18, 1.2) })); it.poly([[X - 42, F - 31], [X - 29, F - 49], [X - 16, F - 31]], tiles(R.teal, { w: 5, h: 4, y: F - 49, t: 2.9, lit: (px) => -(px - X + 29) * 0.1 })); it.rect(X - 30, F - 54, 2, 6, R.gold[4]); it.disc(X - 29, F - 55, 2.4, 2.4, (px, py) => tone(R.gold, px + py < X + F - 84 ? 5 : 3));
    pane(it, X - 32, F - 25, 7, 12, { arch: 3, bars: 2 });
    it.rect(X - 21, F - 26, 44, 26, plain(R.sand, { t: 3.9, lit: sun(X, 44, 1.1) })); for (let k = -20; k < 22; k += 5) it.rect(X + k, F - 5, 4, 5, (px, py) => tone(R.stone, 3.6 - (px - X) * 0.03 - (py === F - 1 ? 1 : 0)));
    dome(it, X + 1, F - 27, 50, 18, R.teal, 8, R.cream); it.rect(X - 25, F - 29, 52, 4, (px, py) => tone(R.cream, 4.6 - (py - F + 29) * 0.7 - (px - X) * 0.02));
    // Open to the sky, with something to look at it through.
    it.poly([[X + 8, F - 42], [X + 14, F - 40], [X + 18, F - 29], [X + 10, F - 29]], '#1d3a48', '#3c5a7a'); it.way([[X + 13, F - 37], [X + 27, F - 49]], 5, (px, py) => tone(R.gold, 4 - (py - F + 43) * 0.12 - (px - X - 20) * 0.08)); it.way([[X + 25, F - 47], [X + 29, F - 51]], 7, R.gold[2]);
    const [gx, gy] = [X - 7, F - 53]; it.rect(gx - 1, gy + 7, 3, 4, R.gold[2]);
    it.disc(gx, gy, 8.6, 8.6, (px, py) => tone(rough((px - gx) / 5 + 40, (py - gy) / 5 + 9, 3) > 0.52 ? R.leaf : R.blue, 3 - ((px - gx) + (py - gy)) / 11)); it.fill(gx - 11, gy - 11, gx + 11, gy + 11, (px, py) => { const d = Math.hypot(px + 0.5 - gx, py + 0.5 - gy); return d > 9.2 && d < 10.6 && px < gx + 6; }, R.gold[4]);
    door(it, X + 1, F, 10, 17, R.teal, { frame: R.cream, lamp: 0 }); round(it, X - 12, F - 14, 4, { frame: R.wood }); round(it, X + 14, F - 14, 4, { frame: R.wood });
    it.rect(X + 27, F - 10, 13, 10, (px, py) => (Math.abs(px - X - 33) === 3 ? R.bark[1] : tone(R.wood, 3.4 - (py - F + 10) * 0.12))); it.rect(X + 31, F - 12, 5, 2, R.bark[2]); it.rect(X + 29, F - 16, 9, 4, (px) => tone(R.red, 3.4 - (px - X - 33) * 0.16));
  }, { shade: [0, 44] }),
};

/** By the name of what is in it, from the smallest on. */
const HOUSES = Object.fromEntries(Object.entries({ silo: 'home', library: 'library', 'art-museum': 'museum', 'music-hall': 'hall', 'travel-museum': 'travels' })
  .map(([house, name]) => [house, [SMALL, LARGE, PALACE].map((all) => all[name])]));

/** One of them on a board of its own, with its shade. */
function house(name, size) {
  const draw = HOUSES[name][size];
  const it = new K.Art(W, H);
  // Where its door is, which its drawing says if that is not in the middle.
  it.door = [X, F];
  draw(it);
  const [to, wide] = draw.shade;
  it.rim(0.6, 0.38).cast(X + to + wide * 0.14, F + 1.5, wide, 2.8);
  return it;
}

module.exports = { HOUSES: Object.keys(HOUSES), DOOR: [X, F], house, BOOKS, WARM, HOT, arched, pane, round, door, chimney, bushes, pot, roof, gable, dome, column };
