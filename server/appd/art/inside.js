'use strict';
/**
 * Inside the hut, the cabin and the tent it stays in when it is away from home (lib/buddy/walls.js): each is one room, with a bed, a
 * shelf that is free for what it finds out there, and something to play with. What is seen through a window, or where there is no
 * wall, is not in these pictures: that is the land it stands in, as it is just then.
 */
const { R, mix, mod, at, rough, tone, bricks } = require('./kit');
const F = require('./furniture');
const { SHELTERS, TAKEN, CAMP, FIND } = require('../lib/buddy/walls');

const { WIDE, TALL, FLOOR, Room } = F;
const { cut } = CAMP;

/** Which of its toys a room is drawn without just now. */
let gone = null;
const unless = (toy, draw) => { if (gone !== toy) draw(); };

/** The rows a floor's boards end on: broader the nearer they are. */
const ROWS = [0, 4, 9, 15, 22, 30, 39, 49, 60, 72, 85, 99, 114];
function boards(it, ramp, { t = 3, sandy = () => 0 } = {}) {
  it.rect(0, FLOOR, WIDE, TALL - FLOOR, (x, y) => {
    const d = y - FLOOR; const n = ROWS.findLastIndex((r) => d >= r);
    let k = t + (at(Math.floor((x + n * 31) / 52), n, 5) - 0.5) * 0.9 + (at(Math.floor(x / 9), y, 6) > 0.84 ? -0.5 : 0) - (d < 3 ? 1.1 : d < 7 ? 0.5 : 0);
    if (d === ROWS[n]) k += 0.7;
    if (d === ROWS[n + 1] - 1) k -= 1.1;
    if (mod(x + n * 31, 52) === 0) k -= 1;
    return rough(x / 11, y / 4, 8) > 1 - sandy(x, y) ? tone(R.sand, 4 + (at(x, y, 7) - 0.5)) : tone(ramp, k);
  });
}
/** Of rags, in rings of these colours: where the buddy stands. */
function rag(it, ramps, { x = WIDE / 2, y = FLOOR + 27, rx = 42, ry = 12 } = {}) {
  it.lamps.push([WIDE / 2, FLOOR + 20, 40, 15, '#ffdca4']);
  F.shadow(it, x, y + 1.6, rx, ry, 0.4);
  it.disc(x, y, rx, ry, (px, py) => { const d = Math.hypot((px + 0.5 - x) / rx, (py + 0.5 - y) / ry); return tone(ramps[Math.floor(d * 6) % ramps.length], 3.4 + (mod(px + py * 2, 5) === 0 ? 0.8 : 0) - (py - y) * 0.05); });
}
/** A lantern, hung from the ceiling or standing. */
function lantern(it, x, y, { hung = true, far = 58, much = 0.26 } = {}) {
  if (hung) it.rect(x, cut, 1, y - cut - 8, R.bark[1]);
  it.way([[x - 3, y - 7], [x, y - 11], [x + 3, y - 7]], 1, R.iron[4]);
  it.rect(x - 4, y - 7, 9, 2, R.iron[3]); it.lit(() => it.rect(x - 3, y - 5, 7, 8, (px) => (px === x ? '#fff6cf' : '#ffd76a'))); it.rect(x - 4, y + 3, 9, 2, R.iron[2]);
  it.shine(x + 0.5, y + 6, far, far * 0.86, much);
}
/** A board on the wall with nothing on it. */
function shelf(it, x, y, w, ramp = R.wood) {
  it.wall(() => { it.rect(x, y, w, 3, (px, py) => tone(ramp, 4.8 - (py - y) * 1.1)); for (const dx of [6, w - 8]) { it.rect(x + dx, y + 3, 2, 5, ramp[1]); it.rect(x + dx, y + 3, 1, 4, ramp[3]); } });
  it.dim(x + 1, y + 3, w - 2, 2, 0.24);
}
/** Cloth that moves in the wind at the side of an opening, from the row [y0] to [y1]; [d] is the way it hangs into it. */
function blown(it, x, d, y0, y1, ramp = R.cream) {
  for (let y = y0; y < y1; y++) { const w = 11 - Math.sin(((y - y0) / (y1 - y0)) * Math.PI) * 4 + Math.sin(y / 9) * 1.4; for (let k = 0; k < w; k++) it.set(x + d * k, y, tone(ramp, 4.6 + Math.cos(k * 1.3 + y / 22) * 0.8 - (k > w - 2 ? 1 : 0))); }
}

// ---- by the sea: boards and wind, and no wall towards the water ----------------------------------------------------------

const DRIFT = ['#7d6a5f', '#a08b79', '#c0aa92', '#dcc8ac', '#efe0c6', '#fbf3e0'];
const WASHED = ['#5f8fa6', '#7dabbb', '#a0c8cf', '#c3e0df', '#e0f1ea', '#f7fcf6'];
/** [mid] is the middle of the whole hut in this part, where it is open. */
function hutShell(it, mid) {
  it.rect(0, cut, WIDE, FLOOR - cut, (x, y) => { const n = Math.floor(y / 9); const v = mod(y, 9); return tone(WASHED, 3.4 + (at(Math.floor((x + n * 37) / 58), n, 3) - 0.5) * 0.8 - (v === 8 ? 1.4 : v === 0 ? -0.7 : 0) - (mod(x + n * 37, 58) === 0 ? 1.2 : 0) + (at(Math.floor(x / 12), y, 6) > 0.86 ? -0.5 : 0)); });
  // The roof from below, and what carries it.
  it.rect(0, cut, WIDE, 13, (x, y) => tone(R.teal, 2.5 - (y - cut) * 0.07 + (mod(x, 9) === 0 ? -1.1 : mod(x, 9) === 1 ? 0.5 : 0) + (at(Math.floor(x / 9), 2, 5) - 0.5) * 0.7));
  it.rect(0, cut + 13, WIDE, 6, (x, y) => tone(DRIFT, [4.6, 3.6, 3.2, 2.8, 2, 1][y - cut - 13] + (at(Math.floor(x / 13), y, 4) - 0.5) * 0.7)); it.dim(0, cut + 19, WIDE, 2, 0.2);
  for (const x of [30, 102]) { it.rect(x, cut + 11, 10, 11, (px, y) => tone(DRIFT, 4 - (px - x) * 0.18 - (y > cut + 20 ? 1.2 : 0))); it.dim(x, cut + 22, 10, 2, 0.24); }
  boards(it, DRIFT, { sandy: (x, y) => Math.max(0, 0.46 - Math.hypot((x - mid) / 190, (y - FLOOR) / 60) * 0.5) });
}
/** Its net, between two hooks. Whoever sleeps in it has their chin at ([x], [y]), on the side that is turned to us: only that is the [front]. */
function hammock(it, x, y, { front = false } = {}) {
  const u2 = (px) => ((px + 0.5 - x) / 33) ** 2;
  const low = (px) => y + 13 - 22 * u2(px);
  const cloth = (px, t) => tone([R.cream, R.blue, R.red][mod(Math.floor((px - x + 40) / 5), 3)], t);
  if (!front) {
    for (const d of [-1, 1]) { it.rect(x + d * 40 - 1, y - 34, 3, 4, R.iron[3]); for (const [dx, dy] of [[30, 10], [33, 5]]) it.way([[x + d * 39, y - 31], [x + d * dx, y - dy]], 1, R.cream[2]); }
    F.shadow(it, x, FLOOR + 12, 34, 4, 0.22);
    it.fill(x - 33, y - 16, x + 33, y + 13, (px, py) => u2(px) < 1 && py < low(px) && py > low(px) - 16 + 9 * u2(px), (px) => cloth(px, 1.6));
  }
  // With a fringe.
  it.fill(x - 33, y - 16, x + 33, y + 17, (px, py) => u2(px) < 1 && py < low(px) + (mod(px, 3) === 0 ? 2.6 : 0) && py >= low(px) - 13 + 8 * u2(px), (px, py) => cloth(px, 4.4 - (py - low(px) + 13) * 0.2));
}
const HUT = {
  a(it, { bed: [, x, y] }) {
    F.outlook(it, 100, 108, 30, 40, { frame: R.cream, bars: [2, 2] }); it.rect(96, 150, 38, 3, (x, y) => tone(R.cream, 4.6 - (y - 150)));
    // Its shutter is propped open above it.
    it.poly([[97, 99], [133, 99], [137, 106], [93, 106]], (x, y) => tone(R.teal, 3.8 - (y - 99) * 0.12 - (mod(x, 6) === 0 ? 0.9 : 0)));
    it.sunny(() => it.poly([[100, 150], [130, 150], [112, FLOOR + 34], [78, FLOOR + 34]], (x, y) => (y > 154 ? mix(it.get(x, y), '#fff6d8', y > FLOOR ? 0.3 : 0.24) : null)));
    ring(it, 48, 106);
    hammock(it, x, y);
    lantern(it, 92, 104);
    F.shadow(it, 122, FLOOR + 9, 17); slats(it, 107, FLOOR - 10, 30, 19, DRIFT); F.cup(it, 112, FLOOR - 11); shellOn(it, 128, FLOOR - 11);
  },
  b(it) {
    const [x0, x1, y0] = [17, 126, cut + 32];
    for (let y = y0; y < FLOOR + 3; y++) for (let x = x0; x <= x1; x++) it.hole(x, y);
    it.wall(() => { it.rect(x0, FLOOR + 1, x1 - x0 + 1, 3, (x, y) => tone(R.sand, 4 - (y - FLOOR))); it.rect(x0 - 4, FLOOR + 4, x1 - x0 + 9, 2, (x, y) => tone(DRIFT, y === FLOOR + 4 ? 5 : 2)); });
    for (const x of [x0 - 6, x1 + 1]) it.rect(x, y0 - 6, 6, FLOOR - y0 + 11, (px) => tone(R.wood, 4.2 - (px - x) * 0.45)); it.rect(x0 - 11, y0 - 9, x1 - x0 + 23, 6, (x, y) => tone(R.wood, 4.4 - (y - y0 + 9) * 0.5));
    // Cloth against the sun, and at the sides some that the wind plays with.
    for (let x = x0; x <= x1; x++) { const n = Math.floor((x - x0) / 10) % 2; const u = mod(x - x0, 10); const long = 15 + Math.round(Math.sin(x / 8) * 1.4) - (u === 0 || u === 9 ? 3 : u === 1 || u === 8 ? 1 : 0); it.rect(x, y0 - 3, 1, long, (px, y) => tone(n ? R.cream : R.red, (n ? 4.6 : 3.8) - (y - y0) * 0.09)); }
    blown(it, x0, 1, y0 + 9, FLOOR - 4); blown(it, x1, -1, y0 + 9, FLOOR - 4);
    it.sunny(() => it.poly([[x0 + 8, FLOOR + 6], [x1 - 8, FLOOR + 6], [x1 - 26, FLOOR + 46], [x0 - 12, FLOOR + 46]], (x, y) => mix(it.get(x, y), '#fff6d8', 0.34)));
    rag(it, [R.blue, R.cream, R.teal]);
    lantern(it, 8, 128, { far: 40 });
  },
  c(it) {
    shelf(it, 7, 122, 78); shelf(it, 7, 150, 78);
    unless('kite', () => kite(it, 103, 114));
    unless('surfboard', () => surfboard(it, 131, FLOOR + 6));
    // Something to dig with, and a boat that has not been to sea yet.
    F.shadow(it, 28, FLOOR + 24, 22); slats(it, 10, FLOOR + 8, 36, 16, DRIFT); F.ship(it, 28, FLOOR + 5);
    pail(it, 104, FLOOR + 14);
    it.lamps.push([44, 126, 56, 44, '#ffe3a3'], [112, 140, 44, 60, '#ffe3a3']);
    rag(it, [R.teal, R.cream, R.gold], { x: 62, y: FLOOR + 30, rx: 34, ry: 9 });
  },
};
function ring(it, x, y) { it.fill(x - 11, y - 11, x + 10, y + 10, (px, py) => { const d = Math.hypot(px + 0.5 - x, py + 0.5 - y); return d < 10.4 && d > 4.8; }, (px, py) => (mod(Math.floor(Math.atan2(py - y, px - x) / (Math.PI / 4) + 0.5), 2) ? tone(R.red, 3.8 - (px - x + py - y) * 0.05) : tone(R.cream, 5 - (px - x + py - y) * 0.06))); }
/** A crate. */
function slats(it, x, y, w, h, ramp) { it.rect(x, y, w, h, (px, py) => (px < x + 2 || px > x + w - 3 || py < y + 3 || py > y + h - 3 ? tone(ramp, 4.2 - (py - y) * 0.06) : mod(py - y - 3, 6) === 5 ? ramp[1] : tone(ramp, 3.2))); it.rect(x - 1, y - 2, w + 2, 2, (px, py) => ramp[py === y - 2 ? 5 : 3]); }
const shellOn = (it, x, f) => it.fill(x - 5, f - 7, x + 5, f, (px, py) => Math.hypot((px + 0.5 - x) / 5, (py + 0.5 - f - 0.5) / 7.4) < 1, (px, py) => tone(R.rose, 4 - (mod(Math.round((px - x) / ((py - f + 11) / 9)), 3) === 0 ? 1.3 : 0) - (px - x) * 0.08));
/** A kite with its tail, by the middle of its cross. */
function kite(it, x, y) {
  it.poly([[x, y - 21], [x + 15, y - 2], [x, y + 25], [x - 15, y - 2]], (px, py) => tone((px < x) === (py < y - 2) ? R.gold : R.red, 3.9 - (px - x) * 0.03 - (py - y) * 0.01));
  it.rect(x, y - 20, 1, 44, R.wood[2]); it.rect(x - 14, y - 2, 28, 1, R.wood[2]);
  it.way([[x, y + 24], [x + 6, y + 32], [x - 1, y + 39], [x + 7, y + 46], [x + 2, y + 54]], 1, R.cream[2]);
  for (const [px, py] of [[x + 5, y + 32], [x, y + 40], [x + 6, y + 47]]) { it.poly([[px - 4, py - 2], [px, py], [px - 4, py + 3]], R.teal[3]); it.poly([[px + 4, py - 2], [px, py], [px + 4, py + 3]], R.teal[4]); }
}
/** To ride the waves on: it leans on the wall. */
function surfboard(it, x, foot) {
  F.shadow(it, x + 2, foot, 9, 2);
  F.own(it, x, foot, 30, 112, (b, cx, f) => b.fill(cx - 12, f - 102, cx + 12, f, (px, py) => { const v = (py - f + 102) / 102; return Math.abs(px + 0.5 - cx - (v - 0.5) * 3) < 9 * Math.sin(Math.min(1, v * 0.86 + 0.08) * Math.PI) ** 0.55; }, (px, py) => (Math.abs(px + 0.5 - cx - ((py - f + 51) / 102) * 3) < 1.1 ? '#ffffff' : tone(py < f - 71 || py > f - 27 ? R.red : R.gold, 4.4 - (px - cx + 9) * 0.1))));
}
function pail(it, x, foot) {
  F.shadow(it, x + 2, foot, 11, 2);
  F.own(it, x, foot, 34, 30, (b, cx, f) => { b.poly([[cx - 7, f - 11], [cx + 6, f - 11], [cx + 4, f], [cx - 5, f]], (px, py) => tone(R.blue, 4.2 - (px - cx + 6) * 0.2 + (py > f - 9 && py < f - 6 ? 1 : 0))); b.way([[cx - 7, f - 11], [cx - 0.5, f - 17], [cx + 6, f - 11]], 1, R.iron[4]); b.rect(cx - 7, f - 12, 14, 2, R.blue[5]); b.way([[cx + 11, f - 13], [cx + 11, f - 5]], 1.4, R.wood[4]); b.rect(cx + 9, f - 6, 5, 6, (px) => tone(R.red, 4 - (px - cx - 9) * 0.4)); });
}

// ---- under the mountains: logs, and a fire --------------------------------------------------------------------------------

const LOG = ['#4a2f2c', '#6b4537', '#8d6144', '#ad8054', '#cba26d', '#e6c791'];
function cabinShell(it) {
  it.rect(0, cut, WIDE, FLOOR - cut, (x, y) => { const v = mod(y - 4, 12); const n = Math.floor((y - 4) / 12); return tone(LOG, [4.3, 4.1, 3.6, 3.2, 3, 2.8, 2.6, 2.4, 2, 1.6, 0.9, 0.4][v] + (at(Math.floor((x + n * 23) / 17), n * 3 + Math.floor(v / 4), 5) - 0.5) * 0.9 - (at(Math.floor(x / 7), y, 4) > 0.9 ? 0.7 : 0)); });
  it.rect(0, cut, WIDE, 14, (x, y) => tone(R.bark, 2.6 - (y > cut + 11 ? 1.4 : 0) + (at(Math.floor(x / 13), Math.floor(y / 3), 7) - 0.5))); it.dim(0, cut + 14, WIDE, 3, 0.4);
  for (const x of [22, 94]) { it.rect(x, cut + 12, 11, 9, (px, y) => tone(R.bark, 3.6 - (px - x) * 0.2 - (y > cut + 18 ? 1 : 0))); it.dim(x, cut + 21, 11, 2, 0.3); }
  boards(it, R.wood, { t: 2.7 });
}
/** Two panes across, with curtains in squares. */
function cottage(it, x, y, w, h) {
  F.outlook(it, x, y, w, h, { thick: 3, frame: R.cream, bars: [2, 2] });
  it.rect(x - 5, y + h + 3, w + 10, 2, (px, py) => R.cream[py === y + h + 3 ? 5 : 2]);
  for (const [cx, d] of [[x - 5, 1], [x + w + 4, -1]]) for (let py = y - 5; py < y + h + 8; py++) { const k = 8 - Math.sin(((py - y) / (h + 8)) * Math.PI) * 2.6; for (let i = 0; i < k; i++) it.set(cx + d * i, py, mod(i + Math.floor(py / 3), 4) < 2 ? R.red[3] : mod(Math.floor(py / 3), 2) ? R.cream[4] : R.rose[3]); }
  it.rect(x - 8, y - 7, w + 16, 2, R.bark[1]);
  it.sunny(() => it.poly([[x, y + h + 6], [x + w, y + h + 6], [x + w - 22, FLOOR + 36], [x - 26, FLOOR + 36]], (px, py) => mix(it.get(px, py), '#fff3c4', py > FLOOR ? 0.24 : 0.12)));
}
/** A bed of wood, with a cover of squares. Whoever sleeps in it has their chin at ([x], [y]), on the cover. */
const QUILT = [R.red, R.cream, R.gold, R.teal];
function bed(it, x, y, { front = false } = {}) {
  const [left, foot] = [x - 31, FLOOR + 12];
  // It is higher where somebody is under it.
  const top = (px) => y + (front ? 4 - 4 * Math.exp(-((Math.max(0, Math.abs(px + 0.5 - x) - 5) / 15) ** 2)) : 3);
  if (!front) {
    F.shadow(it, x + 9, foot + 1, 45, 4, 0.4);
    it.rect(left, y - 16, 6, foot - y + 16, (px) => tone(R.wood, 4 - (px - left) * 0.5)); it.disc(left + 3, y - 18, 3.4, 3.4, (px) => tone(R.wood, 4.4 - (px - left) * 0.4));
    it.rect(left + 6, y - 4, 70, 5, (px, py) => tone(R.wood, 2.2 - (py - y + 4) * 0.2)); it.rect(left + 6, y + 2, 70, 8, (px, py) => tone(R.cream, 3.2 - (py - y) * 0.06));
    it.fill(left + 6, y - 9, left + 34, y + 7, (px, py) => ((px + 0.5 - left - 20) / 13.6) ** 4 + ((py + 0.5 - y + 1) / 7.6) ** 4 < 1, (px, py) => tone(R.cream, 5 - (py - y + 9) * 0.16));
  }
  it.fill(left + 14, y - 1, left + 76, y + 17, (px, py) => py >= top(px), (px, py) => {
    const [u, v] = [px - left - 14, py - Math.round(top(px))]; if (v < 3) return tone(R.cream, v === 2 ? 3 : 5);
    return tone(QUILT[mod(Math.floor(u / 6) + Math.floor(v / 5) * 3, 4)], (mod(u, 6) === 0 || mod(v, 5) === 0 ? 2.6 : 3.9) - v * 0.05);
  });
  it.rect(left + 5, y + 17, 72, 7, (px, py) => tone(R.wood, 4.4 - (py - y - 17) * 0.4));
  it.rect(left + 76, y - 5, 6, foot - y + 5, (px) => tone(R.wood, 3.6 - (px - left - 76) * 0.5)); it.disc(left + 79, y - 7, 3.4, 3.4, (px) => tone(R.wood, 4.4 - (px - left - 76) * 0.4));
}
function hearth(it, f) {
  it.wall(() => {
    it.rect(f - 17, cut, 34, FLOOR - 46 - cut, bricks(R.stone, { w: 10, h: 6, t: 3, some: 0.8, lit: (px) => -(px - f) * 0.03 }));
    it.rect(f - 28, FLOOR - 50, 56, 50, bricks(R.stone, { w: 10, h: 6, t: 3.4, some: 0.8, lit: (px) => -(px - f) * 0.02 }));
  });
  it.rect(f - 33, FLOOR - 55, 66, 5, (x, y) => tone(R.wood, 4.6 - (y - FLOOR + 55) * 0.8)); it.dim(f - 29, FLOOR - 50, 58, 2, 0.4);
  const arch = (o) => (x, y) => Math.abs(x + 0.5 - f) < 18 + o && (y > FLOOR - 26 || ((x + 0.5 - f) / (18 + o)) ** 2 + ((y + 0.5 - FLOOR + 26) / (12 + o)) ** 2 < 1);
  it.fill(f - 22, FLOOR - 42, f + 22, FLOOR - 1, arch(3), (x) => tone(R.stone, x < f ? 4.8 : 3.4)); it.fill(f - 19, FLOOR - 39, f + 19, FLOOR - 1, arch(0), (x, y) => tone(['#1c1018', '#2c1820', '#4a2526', '#7e3a28'], (y - FLOOR + 38) / 11 - Math.abs(x - f) * 0.04));
  it.way([[f - 11, FLOOR - 2], [f + 8, FLOOR - 6]], 5, (x, y) => tone(R.bark, 3 - (y - FLOOR + 4) * 0.5)); it.way([[f + 11, FLOOR - 2], [f - 7, FLOOR - 7]], 5, (x, y) => tone(R.bark, 3.6 - (y - FLOOR + 5) * 0.5));
  it.rect(f - 31, FLOOR - 1, 62, 6, (x, y) => tone(R.stone, y < FLOOR ? 4.6 : y > FLOOR + 3 ? 1.6 : 3)); F.shadow(it, f, FLOOR + 6, 33, 2);
}
const candle = (it, x, f) => { it.rect(x - 1, f - 8, 3, 8, (px) => tone(R.cream, 5 - (px - x + 1))); it.rect(x - 2, f - 1, 5, 1, R.gold[3]); it.lit(() => { it.rect(x, f - 11, 1, 3, '#ffc24a'); it.set(x, f - 9, '#fff6cf'); }); it.shine(x, f - 10, 15, 15, 0.3); };
const CABIN = {
  a(it, { bed: [, x, y] }) {
    cottage(it, 102, 106, 28, 34);
    bed(it, x, y);
    lantern(it, 78, 106, { far: 62 });
    // Boots, and a chest.
    F.shadow(it, 116, FLOOR + 10, 20); F.own(it, 116, FLOOR + 10, 50, 34, (b, cx, f) => { b.rect(cx - 17, f - 20, 34, 20, (px, py) => tone(R.brick, 3.8 - (py - f + 20) * 0.08 - (mod(py - f, 7) === 0 ? 1 : 0))); b.rect(cx - 18, f - 22, 36, 6, (px, py) => tone(R.brick, 4.8 - (py - f + 22) * 0.4)); for (const dx of [-12, 9]) b.rect(cx + dx, f - 22, 3, 22, R.gold[3]); b.rect(cx - 2, f - 17, 4, 5, R.gold[4]); });
  },
  b(it, { fire: [, f] }) {
    hearth(it, f);
    for (const x of [f - 26, f - 20, f + 25]) candle(it, x, FLOOR - 55);
    // What hangs there to dry.
    it.way([[f - 24, 108], [f, 113], [f + 24, 108]], 1, R.bark[0]); for (const [x, c] of [[f - 13, R.red], [f + 9, R.teal]]) { it.rect(x, 111, 6, 11, (px) => tone(c, 4 - (px - x) * 0.4)); it.rect(x, 111, 6, 3, R.cream[4]); it.rect(x - 4, 120, 10, 5, (px, y) => tone(c, 3.8 - (y - 120) * 0.4)); }
    snowshoes(it, 22, 122); snowshoes(it, 122, 122);
    it.shine(f, FLOOR - 10, 92, 66, 0.38, '#ffb060'); it.shine(f, FLOOR - 6, 44, 34, 0.26, '#ffd890');
    skin(it, f, FLOOR + 27);
    F.armchair(it, 20, FLOOR + 14, R.teal);
    game(it, 122, FLOOR + 14);
  },
  c(it) {
    shelf(it, 7, 122, 78); shelf(it, 7, 150, 78);
    skis(it, 100, FLOOR + 5); unless('skis', () => skis(it, 114, FLOOR + 5, R.red));
    sledge(it, 133, FLOOR + 6);
    F.shadow(it, 40, FLOOR + 6, 30); wood(it, 14, FLOOR + 6);
    lantern(it, 92, 108, { far: 60 }); it.lamps.push([40, 128, 50, 40, '#ffe3a3']);
    rag(it, [R.red, R.cream, R.gold], { x: 66, y: FLOOR + 28, rx: 36, ry: 10 });
  },
};
/** Wood for the fire, in a pile. */
function wood(it, x, foot) { for (let r = 0; r < 3; r++) for (let i = 0; i < 6 - r; i++) { const [cx, cy] = [x + 5 + i * 9 + r * 4.5, foot - 4 - r * 7.4]; it.disc(cx, cy, 4.6, 4.4, (px, py) => { const d = Math.hypot(px + 0.5 - cx, py + 0.5 - cy); return d < 1.4 ? R.thatch[2] : d < 2.6 ? R.thatch[4] : d < 3.5 ? R.thatch[3] : R.bark[py < cy ? 3 : 1]; }); } }
/** To walk on snow with. */
function snowshoes(it, x, y) { for (const [dx, s] of [[-6, 1], [6, -1]]) { const cx = x + dx; it.fill(cx - 6, y - 16, cx + 6, y + 18, (px, py) => { const v = (py - y) / 16; const w = 5.4 * Math.sqrt(Math.max(0, 1 - v * v)) * (v > 0 ? 1 - v * 0.42 : 1); const d = Math.abs(px + 0.5 - cx); return d < w && (d > w - 1.6 || mod(px + py * s, 4) === 0 || Math.abs(py - y) < 1); }, (px, py) => (mod(px + py * s, 4) === 0 ? R.thatch[4] : tone(R.wood, 4 - (px - cx) * 0.2))); it.rect(cx, y + 14, 1, 7, R.wood[3]); } }
function skin(it, x, y) {
  it.lamps.push([WIDE / 2, FLOOR + 20, 40, 15, '#ffdca4']);
  const inside = (o) => (px, py) => { const [u, v] = [(px - x) / (44 + o), (py - y) / (12 + o)]; return Math.hypot(u, v) < 1 + 0.08 * Math.cos(Math.atan2(v, u) * 6) + (at(px, py, 3) - 0.5) * 0.09; };
  it.fill(x - 50, y - 14, x + 50, y + 18, (px, py) => inside(2)(px, py - 2), (px, py) => mix(it.get(px, py) || F.SHADE, F.SHADE, 0.3));
  it.fill(x - 50, y - 16, x + 50, y + 16, inside(0), (px, py) => tone(R.cream, 4.6 + (rough(px / 4, py / 3, 6) - 0.5) * 2.4 - (py - y) * 0.04));
}
/** A game that waits for its next move, on a low table. */
function game(it, x, foot) {
  F.shadow(it, x, foot, 20);
  it.rect(x - 18, foot - 18, 36, 3, (px, py) => R.wood[py === foot - 18 ? 5 : 3]); for (const dx of [-15, 12]) it.rect(x + dx, foot - 15, 3, 15, R.wood[2]);
  it.poly([[x - 12, foot - 23], [x + 12, foot - 23], [x + 15, foot - 18], [x - 15, foot - 18]], (px, py) => (mod(Math.floor((px - x + 15) / 4) + py, 2) ? R.cream[4] : R.bark[2])); it.rect(x - 15, foot - 18, 30, 1, R.bark[1]);
  for (const [dx, dy, c] of [[-10, 0, '#fffaf0'], [-4, 1, '#fffaf0'], [2, 0, '#3a2228'], [8, 1, '#3a2228'], [-1, -2, '#fffaf0']]) { it.rect(x + dx, foot - 27 + dy, 3, 6, c); it.rect(x + dx, foot - 29 + dy, 3, 2, mix(c, '#a08070', 0.4)); it.set(x + dx + 1, foot - 30 + dy, c); }
}
function skis(it, x, foot, ramp = R.blue) {
  F.shadow(it, x + 4, foot, 8, 2);
  F.own(it, x + 4, foot, 26, 100, (b, cx, f) => { for (const [dx, h] of [[-6, 84], [1, 88]]) { b.rect(cx + dx, f - h, 5, h, (px, py) => tone(ramp, 4.4 - (px - cx - dx) * 0.55 + (py > f - 12 ? -0.4 : 0))); b.rect(cx + dx + 1, f - h - 3, 4, 3, ramp[4]); b.rect(cx + dx + 2, f - h - 5, 3, 2, ramp[3]); b.rect(cx + dx, f - 46, 5, 7, R.iron[2]); b.rect(cx + dx, f - 44, 5, 2, R.iron[4]); b.rect(cx + dx, f - h + 10, 5, 2, R.cream[4]); } });
}
/** It leans on the wall, with its runners to us. */
function sledge(it, x, foot) {
  F.shadow(it, x, foot, 9, 2);
  F.own(it, x, foot, 28, 66, (b, cx, f) => { for (const dx of [-7, 5]) { b.rect(cx + dx, f - 48, 3, 48, (px) => tone(R.red, 4 - (px - cx - dx) * 0.8)); b.way([[cx + dx + 1, f - 47], [cx + dx + 1, f - 53], [cx + dx + 4, f - 56]], 2.4, R.red[4]); } for (let y = f - 42; y < f - 6; y += 7) b.rect(cx - 8, y, 17, 5, (px, py) => tone(R.wood, 4.8 - (py - y) * 0.5)); b.way([[cx - 5, f - 55], [cx + 1, f - 50], [cx + 8, f - 55]], 1, R.cream[4]); });
}

// ---- in the woods: cloth, a lantern, and trees outside ----------------------------------------------------------------------

/** From where the ridge is the cloth comes down on both sides, in long folds. [mid] is the middle of the whole tent in this part. */
function tentShell(it, mid) {
  const band = FLOOR - 46;
  it.rect(0, cut, WIDE, FLOOR - cut, (x, y) => {
    const u = (x + 0.5 - mid) / 216; const fold = Math.floor(Math.atan2(x - mid, y - cut + 60) * 8 + 90);
    return tone(R.sand, 3.7 - Math.abs(u) * 1.1 + (mod(fold, 2) ? 0.34 : 0) + (mod(Math.atan2(x - mid, y - cut + 60) * 8 + 90, 1) < 0.06 ? -0.8 : 0) + (rough(x / 17, y / 21, 4) - 0.5) * 0.8 - (u > 0 ? 0.3 : 0));
  });
  it.rect(0, band, WIDE, 9, (x, y) => (y === band || y === band + 8 ? R.teal[3] : mod(Math.floor((x + Math.abs(y - band - 4) * 1.5) / 8), 2) ? tone(R.red, 3.4) : tone(R.gold, 3.8)));
  it.rect(0, cut, WIDE, 7, (x, y) => tone(R.wood, 4 - (y - cut) * 0.5 + (at(Math.floor(x / 17), y, 4) - 0.5) * 0.6)); it.dim(0, cut + 7, WIDE, 3, 0.3);
  for (let x = 12; x < WIDE; x += 24) { it.rect(x, cut + 5, 1, 7, R.cream[4]); it.rect(x - 1, cut + 11, 3, 2, R.cream[3]); }
  // A cloth on the ground, and leaves that came in.
  it.rect(0, FLOOR, WIDE, TALL - FLOOR, (x, y) => { const d = y - FLOOR; return tone(R.moss, 2.4 + (mod(x + y * 2, 16) < 1 || mod(x - y * 2, 16) < 1 ? 0.7 : 0) + (rough(x / 13, y / 6, 7) - 0.5) * 0.5 - (d < 3 ? 1 : d < 9 ? 0.4 : 0)); });
  for (let i = 0; i < 12; i++) { const [x, y] = [Math.floor(at(i, 1, 9 + mid) * WIDE), FLOOR + 10 + Math.floor(at(i, 2, 9 + mid) * 60)]; it.rect(x, y, 2, 1, [R.gold[3], R.leaf[3], R.red[3]][i % 3]); }
}
const pole = (it, x) => { it.rect(x, cut, 4, FLOOR + 6 - cut, (px) => tone(R.wood, 4.4 - (px - x) * 0.8)); F.shadow(it, x + 2, FLOOR + 7, 6, 1.6); };
/** A sleeping bag. Whoever sleeps in it has their chin at ([x], [y]), on its edge. */
function bag(it, x, y, { front = false } = {}) {
  const [cx, cy] = [x + 16, y + 10];
  const inside = (px, py) => ((px + 0.5 - cx) / 43) ** 6 + ((py + 0.5 - cy) / 7.4) ** 4 < 1;
  const top = (px) => y - 1 + 10 * (1 - Math.exp(-((Math.max(0, Math.abs(px + 0.5 - x) - 7) / 16) ** 2)));
  if (!front) {
    F.shadow(it, cx + 2, cy + 7, 45, 6, 0.4);
    it.fill(cx - 43, cy - 8, cx + 43, cy + 8, inside, (px, py) => tone(R.cream, 4.6 - (py - cy + 8) * 0.14));
    it.disc(cx - 26, cy - 7, 13, 6, (px, py) => tone(R.rose, 4.8 - (py - cy + 13) * 0.22));
  }
  // Round whoever is in it, with a warm edge.
  it.fill(x - 17, y - 3, cx + 43, cy + 8, (px, py) => (inside(px, py) || (front && py < cy)) && py >= (front ? top(px) : cy - 8), (px, py) => (px < x - 12 || (front ? py < top(px) + 3 && px < x + 15 : px < x - 11) ? tone(R.gold, 4.6 - (py - y) * 0.1) : tone(R.blue, 4 - (py - cy + 10) * 0.12 + (mod(px - x + 40, 11) === 0 ? -1.1 : mod(px - x + 40, 11) === 1 ? 0.6 : 0))));
}
const TENT = {
  a(it, { bed: [, x, y] }) {
    pole(it, 104);
    lantern(it, 92, 112, { far: 70, much: 0.24 });
    bag(it, x, y);
    // What it carries, and a cup.
    F.shadow(it, 124, FLOOR + 12, 14); F.own(it, 124, FLOOR + 12, 40, 46, (b, cx, f) => { b.fill(cx - 12, f - 30, cx + 12, f, (px, py) => Math.hypot((px + 0.5 - cx) / 12, Math.min(0, py + 0.5 - f + 18) / 12) < 1 && py < f, (px, py) => tone(R.leaf, 3.8 - (px - cx) * 0.08)); b.rect(cx - 8, f - 14, 16, 11, (px, py) => tone(R.leaf, py === f - 14 ? 5 : 3)); b.rect(cx - 1, f - 12, 3, 3, R.gold[4]); b.rect(cx - 12, f - 36, 24, 7, (px, py) => (mod(px - cx, 8) === 0 ? R.red[1] : tone(R.red, 4.2 - (py - f + 36) * 0.3))); for (const dx of [-7, 5]) b.rect(cx + dx, f - 37, 2, 22, R.bark[2]); });
  },
  b(it) {
    const top = cut + 12; const open = (y) => 11 + (y - top) * 0.33;
    for (let y = top; y < FLOOR + 8; y++) for (let x = 0; x < WIDE; x++) if (Math.abs(x + 0.5 - 72) < open(Math.min(y, FLOOR))) it.hole(x, y);
    // The two sides of the cloth, tied back.
    for (const d of [-1, 1]) for (let y = top; y < FLOOR + 6; y++) { const e = 72 + d * open(y); const w = 7 + Math.sin(((y - top) / 128) * Math.PI) * 9; for (let k = -1; k < w; k++) it.set(Math.round(e + d * k), y, tone(R.sand, 5 - (k + 1) * 0.34 + (d < 0 ? 0 : -0.5))); }
    for (const d of [-1, 1]) { const x = 72 + d * (open(FLOOR - 46) + 9); it.rect(x - 4, FLOOR - 47, 9, 4, (px, py) => tone(R.red, 4 - (py - FLOOR + 47) * 0.6)); it.rect(x + d * 2, FLOOR - 43, 2, 8, R.red[2]); }
    it.sunny(() => it.poly([[34, FLOOR + 8], [110, FLOOR + 8], [126, FLOOR + 44], [18, FLOOR + 44]], (x, y) => mix(it.get(x, y), '#f2f5b0', 0.2)));
    rag(it, [R.gold, R.cream, R.brick]);
  },
  c(it) {
    // Two boards on ropes.
    for (const x of [13, 78]) it.wall(() => it.rect(x, cut + 7, 1, 150 - cut - 6, R.thatch[2]));
    for (const y of [122, 150]) { it.wall(() => it.rect(7, y, 78, 3, (px, py) => tone(R.wood, 4.8 - (py - y) * 1.1))); it.dim(8, y + 3, 76, 2, 0.24); for (const x of [13, 78]) it.wall(() => it.rect(x - 1, y - 1, 3, 1, R.thatch[4])); }
    pole(it, 92);
    F.shadow(it, 122, FLOOR + 10, 20); slats(it, 104, FLOOR - 12, 36, 22, R.wood);
    unless('guitar', () => guitar(it, 108, FLOOR + 14));
    dice(it, 128, FLOOR - 14);
    cushion(it, 42, FLOOR + 12, R.red);
    lantern(it, 118, 112, { far: 58 }); it.lamps.push([44, 126, 56, 46, '#ffe3a3']);
    it.lamps.push([WIDE / 2, FLOOR + 20, 40, 15, '#ffdca4']);
  },
};
function guitar(it, x, foot) {
  F.shadow(it, x, foot, 12, 2.4);
  F.own(it, x, foot, 38, 84, (b, cx, f) => {
    b.disc(cx, f - 12, 12, 12, (px, py) => tone(R.gold, 3.8 - (px - cx) * 0.12 - (py - f + 12) * 0.04)); b.disc(cx, f - 28, 8.6, 8.6, (px) => tone(R.gold, 4 - (px - cx) * 0.12)); b.rect(cx - 7, f - 25, 14, 6, R.gold[3]); b.disc(cx, f - 20, 4, 4, R.bark[0]);
    b.rect(cx - 2, f - 66, 4, 42, (px) => R.bark[px < cx ? 2 : 1]); b.rect(cx - 4, f - 74, 8, 9, R.bark[2]); for (const [dx, dy] of [[-6, -72], [-6, -68], [4, -72], [4, -68]]) b.rect(cx + dx, f + dy, 2, 2, R.cream[4]);
    for (const dx of [-1, 0]) b.rect(cx + dx, f - 65, 1, 56, R.cream[dx ? 4 : 3]); b.rect(cx - 6, f - 9, 12, 2, R.bark[1]);
  });
}
/** Two of them, and cards. */
function dice(it, x, f) {
  it.poly([[x - 12, f], [x - 9, f - 4], [x - 2, f - 4], [x - 5, f]], '#fffaf0'); it.poly([[x - 7, f - 1], [x - 4, f - 5], [x + 3, f - 5], [x, f - 1]], '#ffffff'); it.set(x - 3, f - 3, R.red[3]); it.set(x - 9, f - 2, R.red[3]);
  for (const [dx, c] of [[4, R.red], [10, R.cream]]) { it.rect(x + dx, f - 4, 5, 5, (px, py) => tone(c, 4.6 - (px - x - dx) * 0.4 - (py - f + 4) * 0.2)); it.set(x + dx + 1, f - 3, c === R.red ? '#ffffff' : '#3a2228'); it.set(x + dx + 3, f - 1, c === R.red ? '#ffffff' : '#3a2228'); }
}
function cushion(it, x, foot, ramp) { F.shadow(it, x, foot, 19); it.disc(x, foot - 6, 18, 7, (px, py) => tone(ramp, 4.2 - (py - foot + 12) * 0.2 - (Math.abs(px + 0.5 - x) < 1 ? 1 : 0))); it.rect(x - 1, foot - 11, 3, 2, R.gold[4]); }

const ROOMS = { hut: [HUT, hutShell], cabin: [CABIN, cabinShell], tent: [TENT, tentShell] };
const FRONTS = { hut: hammock, cabin: bed, tent: bag };

/** What there is in the room [other] where that is not the same as in [it]. */
function apart(it, other) {
  const p = new Room(cut);
  other.cells.forEach((c, i) => {
    if (c === it.cells[i] && other.layers[i] === it.layers[i] && ['dark', 'plain'].every((of) => String(other[of].get(i)) === String(it[of].get(i)))) return;
    p.cells[i] = c; p.layers[i] = other.layers[i];
    for (const of of ['dark', 'plain']) if (other[of].has(i)) p[of].set(i, other[of].get(i));
  });
  return p;
}

/**
 * All of them, { name: board }: the parts of each; what is to be seen where something was that it has with it out there; and what is
 * over whoever lies in the bed there, from the place of its feet.
 */
function camps() {
  const all = {};
  for (const [what, is] of Object.entries(SHELTERS)) {
    const [draws, shell] = ROOMS[what];
    Object.keys(draws).forEach((part, n, { length }) => {
      // The middle of a tent is in the middle of its parts.
      const empty = () => { const one = new Room(cut); one.wall(() => shell(one, WIDE * (length / 2 - n))); return one; };
      const full = (toy = null) => { const one = empty(); gone = toy; draws[part](one, is); gone = null; return one; };
      const [it, plain] = [full(), empty()];
      for (const [of, x, y] of is.finds) if (of === n && !it.free([x - FIND[0] / 2, y - FIND[1] + 2, x + FIND[0] / 2, y + 2])) throw new Error(`something stands where a find goes, in the ${what}: ${x}, ${y}`);
      let least = Infinity;
      for (let x = 0; x < WIDE; x++) { let other = 0; for (let y = cut; y < TALL; y++) if (it.cells[y * WIDE + x] !== plain.cells[y * WIDE + x]) other++; if (other < least) { least = other; it.bare = x; } }
      all[`${what} ${part}`] = it;
      for (const [shelter, where, toy] of Object.values(TAKEN)) if (shelter === what && where === n) all[`${what} ${part} without ${toy}`] = apart(it, full(toy));
    });
    const cover = new Room(cut);
    FRONTS[what](cover, ...is.bed.slice(1), { front: true });
    cover.foot = is.bed.slice(1);
    all[`${what} cover`] = cover;
  }
  return all;
}

module.exports = { camps };
