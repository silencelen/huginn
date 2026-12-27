'use strict';
/**
 * What stands, lies and hangs in the rooms (rooms.js), and what lights them. Everything on the floor is drawn from the row of its feet
 * up. No book is among it that is not there to be read, no painting but the one that is not finished yet, and nobody.
 */
const { R, Art, mix, mod, at, rough, tone, BAYER, planks, leaves } = require('./kit');

/** How wide a part of a room is, how many rows it can have, and the first of the floor. */
const [WIDE, TALL, FLOOR] = [144, 300, 196];
/** What is in a room has the light of that, whatever the weather is; and what gives light keeps its own colours by night. */
const INSIDE = 5;
const ALIGHT = 6;
const SHADE = '#24182c';

/** One part of a room, from the row [cut] on. Where nothing is drawn, or something was taken away again, one sees what is outside. */
class Room extends Art {
  constructor(cut) {
    super(WIDE, TALL);
    Object.assign(this, { cut, lamps: [], layer: INSIDE, foot: [0, 0] });
    /** Where something stands or hangs before the wall, and whether what is drawn now does. */
    this.stands = new Uint8Array(WIDE * TALL);
    this.before = true;
  }
  set(x, y, c, n) {
    if (Math.round(y) < this.cut) return;
    super.set(x, y, c, n);
    if (this.before && this.has(Math.round(x), Math.round(y))) this.stands[Math.round(y) * WIDE + Math.round(x)] = 1;
  }
  /** What [draw] draws is of the wall itself, and works hang and stand before it. */
  wall(draw) { const was = this.before; this.before = false; draw(); this.before = was; }
  /** What [draw] draws on the board it is given is before all the works there will be. */
  last(draw) { this.over ||= new Room(this.cut); draw(this.over); }
  /** Nothing is before the wall in this box: from the column [x0] and the row [y0] to those before [x1] and [y1]. */
  free([x0, y0, x1, y1]) { for (let y = Math.max(this.cut, y0); y < y1; y++) for (let x = Math.max(0, x0); x < Math.min(WIDE, x1); x++) if (this.stands[y * WIDE + x]) return false; return true; }
  hole(x, y) { const i = y * this.wide + x; if (this.has(x, y)) { this.cells[i] = null; this.dark.delete(i); this.plain.delete(i); } }
  /** What [draw] draws gives light of its own. */
  lit(draw) { this.layer = ALIGHT; draw(); this.layer = INSIDE; }
  /** What [draw] draws is there only while the sun shines, or the moon. */
  sunny(draw) { this.shining = true; draw(); this.shining = false; }
  /** The light of a lamp at ([x], [y]), so far and so strong, on what is there already: strongest in the middle, in steps. */
  shine(x, y, rx, ry, much, c = '#ffe3a3') {
    this.lamps.push([x, y, rx, ry, c]);
    for (let py = Math.max(this.cut, Math.floor(y - ry)); py <= Math.min(TALL - 1, y + ry); py++) for (let px = Math.max(0, Math.floor(x - rx)); px <= Math.min(WIDE - 1, x + rx); px++) {
      const d = Math.hypot((px + 0.5 - x) / rx, (py + 0.5 - y) / ry);
      const i = py * WIDE + px;
      const k = d < 1 && this.cells[i] ? Math.ceil((1 - d) * 3 + BAYER[mod(py, 4) * 4 + mod(px, 4)] * 0.7) / 3 : 0;
      if (k > 0) this.cells[i] = mix(this.cells[i], c, Math.min(1, k * much));
    }
  }
  /** What is there already is that much darker. */
  dim(x, y, w, h, much = 0.36) { this.wall(() => this.rect(x, y, w, h, (px, py) => mix(this.get(px, py), SHADE, much))); }
}
/** The shade of something on the floor. */
const shadow = (it, x, y, rx, ry = 3, much = 0.34) => it.disc(x, y, rx, ry, (px, py) => mix(it.get(px, py), SHADE, much));
/** What [draw] draws on a board of its own, with an edge in the colours of what it is beside, its foot at ([x], [foot]). */
function own(it, x, foot, wide, tall, draw) { const b = new Art(wide, tall); draw(b, wide >> 1, tall - 4); it.stamp(b.rim(0.6, 0.4), Math.round(x) - (wide >> 1), Math.round(foot) - tall + 4); }
/** Something round, or lying, lighter where it is turned to the light. */
const ball = (it, cx, cy, rx, ry, ramp, t = 3.6) => it.disc(cx, cy, rx, ry, (x, y) => tone(ramp, t - ((x + 0.5 - cx) / rx) * 0.9 - ((y + 0.5 - cy) / ry) * 0.9));
/** Something with an upper edge and sides. */
const slab = (it, x, y, w, h, ramp, t = 3.4) => it.rect(x, y, w, h, (px, py) => tone(ramp, py === y ? t + 1.2 : px === x ? t + 0.6 : px === x + w - 1 ? t - 1.2 : t - ((py - y) / h) * 0.6));

// ---- on shelves and tables: none is higher than sixteen rows ---------------------------------------------------------

const flame = (it, x, y) => it.lit(() => { it.rect(x, y, 1, 3, '#ffc24a'); it.set(x, y + 2, '#fff6cf'); });
/** Each with its width: drawn from its middle, with its feet on the row [f]. */
const THINGS = [
  [11, (a, x, f) => { slab(a, x - 3, f - 5, 7, 6, R.brick); leaves(a, [[x - 3, f - 8, 4, 3], [x + 3, f - 9, 4, 3], [x, f - 11, 4, 3]], R.leaf, { s: x, t: 3, w: 2, h: 2 }); a.way([[x + 4, f - 7], [x + 5, f - 1]], 1, R.leaf[3]); }],
  [11, (a, x, f) => { ball(a, x + 0.5, f - 8, 4.6, 4.6, R.blue); for (const [dx, dy, w] of [[-2, -10, 3], [1, -8, 3], [-3, -6, 2], [1, -5, 2]]) a.rect(x + dx, f + dy, w, 2, R.leaf[4]); a.way([[x - 5, f - 11], [x - 5, f - 5], [x, f - 2], [x + 5, f - 5]], 1, R.gold[3]); a.rect(x, f - 2, 1, 2, R.wood[2]); a.rect(x - 3, f, 7, 1, R.wood[3]); }],
  [9, (a, x, f) => { slab(a, x - 4, f - 11, 9, 12, R.wood); a.poly([[x - 5, f - 11], [x + 0.5, f - 16], [x + 6, f - 11]], R.wood[4]); a.disc(x + 0.5, f - 6.5, 3, 3, '#fffaf0'); a.rect(x, f - 8, 1, 2, R.iron[1]); a.rect(x, f - 7, 2, 1, R.iron[1]); }],
  [8, (a, x, f) => { a.rect(x - 3, f - 9, 7, 10, (px) => tone(['#8fb9b4', '#b9dcd2', '#dcf1e6', '#ffffff'], 2.4 - (px - x) * 0.3)); [R.red, R.gold, R.blue, R.leaf, R.rose, R.plum].forEach((c, i) => a.rect(x - 2 + (i % 3) * 2, f - 1 - Math.floor(i / 3) * 3, 2, 2, c[3])); a.rect(x - 3, f - 11, 7, 2, R.wood[3]); }],
  [6, (a, x, f) => { a.rect(x - 1, f - 9, 3, 9, (px) => tone(R.cream, 5 - (px - x))); a.rect(x - 3, f, 7, 1, R.gold[3]); flame(a, x, f - 12); }],
  [12, (a, x, f) => { ball(a, x, f - 3.5, 4.6, 4.4, R.teal, 3.8); a.rect(x - 2, f - 9, 5, 2, R.teal[4]); a.rect(x, f - 11, 1, 2, R.gold[3]); a.way([[x + 4, f - 3], [x + 7, f - 7]], 1.4, R.teal[3]); a.way([[x - 4, f - 6], [x - 7, f - 5], [x - 6, f - 2], [x - 4, f - 2]], 1, R.teal[2]); }],
  [12, (a, x, f) => { slab(a, x - 5, f - 7, 11, 8, R.red); a.rect(x - 5, f - 5, 11, 1, R.gold[4]); a.rect(x, f - 6, 2, 3, R.gold[5]); }],
  [8, (a, x, f) => { a.poly([[x - 2, f + 1], [x - 4, f - 6], [x - 1, f - 11], [x + 2, f - 11], [x + 5, f - 6], [x + 3, f + 1]], (px, py) => tone(R.plum, 3.8 - (px - x) * 0.35 - (py - f + 6) * 0.05)); a.rect(x - 2, f - 13, 5, 2, R.plum[4]); a.rect(x - 3, f - 6, 7, 1, R.gold[4]); }],
  [7, (a, x, f) => { a.rect(x - 3, f - 13, 7, 1, R.wood[4]); a.rect(x - 3, f, 7, 1, R.wood[3]); a.poly([[x - 2, f - 12], [x + 3, f - 12], [x + 1, f - 6], [x, f - 6]], '#dff2ee'); a.poly([[x, f - 6], [x + 1, f - 6], [x + 3, f], [x - 2, f]], '#cfe6e2'); a.rect(x - 1, f - 2, 3, 2, R.gold[4]); a.rect(x - 1, f - 10, 3, 1, R.gold[4]); }],
  [13, (a, x, f) => { for (const [dx, dy, c] of [[-4, -1, 0], [1, -1, 1], [-1.5, -5, 2]]) { a.rect(x + dx - 2, f + dy - 2, 8, 3, (px, py) => tone(R.cream, 4.6 - (py - f - dy + 2) * 0.9)); a.rect(x + dx + 1, f + dy - 2, 2, 3, [R.red, R.blue, R.leaf][c][3]); } }],
  [9, (a, x, f) => { for (const [dx, h, w, c] of [[-2, 8, 3, R.sea], [1, 12, 4, R.sea], [3, 6, 2, R.blue]]) a.poly([[x + dx - w / 2, f + 1], [x + dx - w / 2, f - h + 3], [x + dx, f - h], [x + dx + w / 2, f - h + 3], [x + dx + w / 2, f + 1]], (px) => tone(c, 4.4 - (px - x - dx + w / 2) * 0.7)); a.rect(x - 4, f, 9, 1, R.stone[2]); }],
  [9, (a, x, f) => { a.way([[x - 3, f - 10], [x, f - 14], [x + 3, f - 10]], 1, R.iron[4]); a.rect(x - 3, f - 10, 7, 2, R.iron[3]); a.rect(x - 3, f - 1, 7, 2, R.iron[2]); a.lit(() => a.rect(x - 2, f - 8, 5, 7, (px) => (px === x ? '#fff6cf' : '#ffd76a'))); }],
  [13, (a, x, f) => { a.rect(x - 5, f - 5, 12, 6, (px, py) => tone(R.thatch, 3.6 - (mod(px + py, 3) === 0 ? 1.2 : 0) - (px - x) * 0.06)); for (const [dx, c] of [[-3, R.rose], [1, R.teal], [4, R.gold]]) ball(a, x + dx + 0.5, f - 6, 2.8, 2.6, c); }],
  [8, (a, x, f) => { a.fill(x - 4, f - 12, x + 4, f, (px, py) => ((px + 0.5 - x) / 4) ** 2 + ((py + 0.5 - f + 5) / (py < f - 5 ? 7 : 5.4)) ** 2 < 1, (px, py) => (mod(Math.floor(py - f + 12), 5) === 2 ? R.rose[3] : tone(R.cream, 4.4 - (px - x) * 0.35))); a.rect(x - 2, f, 5, 1, R.gold[3]); }],
  [13, (a, x, f) => { a.fill(x - 6, f - 9, x + 6, f, (px, py) => Math.hypot((px + 0.5 - x) / 6, (py + 0.5 - f - 0.5) / 9.4) < 1, (px, py) => tone(R.rose, 4 - (mod(Math.round((px - x) / ((py - f + 13) / 9)), 3) === 0 ? 1.3 : 0) - (px - x) * 0.08)); a.rect(x - 2, f - 1, 5, 2, R.rose[2]); }],
  [10, (a, x, f) => { a.rect(x - 4, f - 12, 9, 13, (px, py) => tone(R.gold, px === x - 4 || py === f - 12 ? 4.4 : px === x + 4 || py === f ? 2 : 3)); a.rect(x - 2, f - 10, 5, 9, R.sea[4]); a.rect(x - 2, f - 4, 5, 3, R.leaf[3]); a.poly([[x - 2, f - 4], [x + 0.5, f - 8], [x + 3, f - 4]], R.rock[3]); }],
  [9, (a, x, f) => { slab(a, x - 3, f - 4, 7, 5, R.cream); a.way([[x + 3, f - 4], [x + 5, f - 2], [x + 3, f]], 1, R.cream[3]); slab(a, x - 2, f - 9, 6, 5, R.rose); a.way([[x - 3, f - 9], [x - 5, f - 7], [x - 3, f - 5]], 1, R.rose[3]); }],
];
/** So many things are on a board from [x0] to [x1], others for another [s]; not where something is to be ([free] is a list of those: from, to). */
function trinkets(it, x0, x1, f, s, { much = 0.8, free = [], high = 16 } = {}) {
  let last = -1;
  for (let x = x0, i = 0; x < x1 && i < 60; i++) {
    const n = Math.floor(at(i, s, 61) * THINGS.length);
    const [wide, draw] = THINGS[n];
    const taken = free.find(([from, to]) => x < to && x + wide > from);
    if (taken) { x = taken[1] + 1; continue; }
    if (x + wide > x1) { if (i > 40) break; if (x + 6 > x1) break; continue; }
    if (at(i, s, 62) > much || n === last || (high < 15 && [2, 8, 11].includes(n))) { x += 3 + Math.floor(at(i, s, 63) * 5); continue; }
    draw(it, x + (wide >> 1), f);
    last = n;
    x += wide + 1 + Math.floor(at(i, s, 64) * 3);
  }
}
/** A case with boards at [rows], where things stand on each; [free] says for the i-th where something else is to be. */
function shelves(it, x, y, w, foot, rows, ramp, s, { much = 0.8, free = () => [], crown = true, back = 0 } = {}) {
  it.wall(() => it.rect(x, y, w, foot - y, (px, py) => tone(ramp, px < x + 2 ? 4 : px >= x + w - 2 ? 1.6 : back + (py < y + 4 ? -0.5 : 0.4))));
  rows.forEach((by, i) => {
    trinkets(it, x + 3, x + w - 3, by - 1, s + i * 7, { much, free: free(i), high: by - (i ? rows[i - 1] + 2 : y) - 2 });
    it.wall(() => { it.rect(x + 2, by, w - 4, 2, (px, py) => (py === by ? ramp[4] : ramp[2])); if (by + 2 < foot) it.rect(x + 3, by + 2, w - 6, Math.min(2, foot - by - 2), ramp[0]); });
  });
  it.rect(x + 2, foot - 2, w - 4, 2, (px, py) => tone(ramp, 3 - (py - foot + 2) * 0.6));
  if (crown) { it.rect(x - 2, y - 3, w + 4, 3, (px, py) => tone(ramp, 4.6 - (py - y + 3))); it.rect(x - 1, y - 4, w + 2, 1, ramp[5]); }
}
/** A board on the wall with things on it. */
function board(it, x, y, w, s, ramp = R.wood) {
  trinkets(it, x + 2, x + w - 2, y - 1, s, { much: 0.94 });
  it.rect(x, y, w, 3, (px, py) => tone(ramp, 4.8 - (py - y) * 1.1));
  for (const dx of [5, w - 7]) { it.rect(x + dx, y + 3, 2, 5, ramp[1]); it.rect(x + dx, y + 3, 1, 4, ramp[3]); }
  it.dim(x + 1, y + 3, w - 2, 2, 0.24);
}

// ---- windows, and what the sun does -----------------------------------------------------------------------------------

/** A window [w] by [h] with its left upper corner at ([x], [y]), round at the top for [arch] rows, with [bars] panes across and down. */
function outlook(it, x, y, w, h, { arch = 0, frame = R.cream, bars = [2, 3], thick = 2 } = {}) {
  const inside = (o) => (px, py) => px >= x - o && px < x + w + o && py >= y - o && py < y + h + o && (py >= y + arch || ((px + 0.5 - x - w / 2) / (w / 2 + o)) ** 2 + ((py + 0.5 - y - arch) / (arch + o)) ** 2 <= 1);
  it.fill(x - thick, y - thick, x + w + thick, y + h + thick, inside(thick), (px, py) => tone(frame, px < x + w / 2 && py < y + h ? 4.4 : 3));
  const is = inside(0);
  for (let py = y; py < y + h; py++) for (let px = x; px < x + w; px++) if (is(px, py)) it.hole(px, py);
  for (let i = 1; i < bars[0]; i++) it.fill(x + Math.round((w * i) / bars[0]), y, x + Math.round((w * i) / bars[0]), y + h - 1, is, frame[4]);
  for (let i = 1; i < bars[1]; i++) it.fill(x, y + Math.round((h * i) / bars[1]), x + w - 1, y + Math.round((h * i) / bars[1]), is, frame[4]);
}
/** Curtains at both sides of such a window, on a rod. */
function drapes(it, x, y, w, h, ramp, { wide = 8, rod = R.gold } = {}) {
  for (const [from, d] of [[x - wide + 3, 1], [x + w + wide - 4, -1]]) for (let py = y - 3; py < y + h; py++) { const k = wide + 1 - Math.max(0, Math.sin(((py - y) / h) * Math.PI) * wide * 0.45); for (let i = 0; i < k; i++) it.set(from + d * i, py, tone(ramp, 3.2 + Math.cos(i * 1.7) * 1.1 - ((py - y) / h) * 0.5)); }
  it.rect(x - wide - 1, y - 5, w + wide * 2 + 2, 2, rod[3]);
  for (const ex of [x - wide - 2, x + w + wide + 1]) it.rect(ex - 1, y - 6, 3, 4, rod[4]);
}
/** The sun through it, slantwise on the wall and the floor: to the right, or with [lean] -1 to the left. */
const sunbeam = (it, x, y, w, h, much = 0.2, lean = 1) => it.sunny(() => it.poly([[x, y], [x + w, y], [x + w + (TALL - y) * 0.36 * lean, TALL], [x + (TALL - y) * 0.36 * lean, TALL]], (px, py) => (py > y + h ? mix(it.get(px, py), '#fff3c4', py > FLOOR ? much * 1.5 : much) : null)));
/** Where it falls on the floor through a window that comes down to it. */
const patch = (it, x, w) => it.sunny(() => it.poly([[x, FLOOR + 4], [x + w, FLOOR + 4], [x + w + 14, FLOOR + 36], [x + 14, FLOOR + 36]], (px, py) => (mod(px - Math.round((py - FLOOR - 4) * 0.44) - x, Math.floor(w / 2)) === 0 || py === FLOOR + 19 ? null : mix(it.get(px, py), '#fffbe0', 0.5))));

// ---- lamps ------------------------------------------------------------------------------------------------------------

const cord = (it, x, y, ramp = R.bark) => it.rect(x, it.cut, 1, y - it.cut, ramp[1]);
function hangingLamp(it, x, y, c = R.gold) {
  cord(it, x, y - 7);
  it.poly([[x - 3, y - 8], [x + 4, y - 8], [x + 9, y], [x - 8, y]], (px) => tone(c, 4 - (px - x) * 0.2));
  it.rect(x - 8, y, 17, 1, c[1]);
  it.lit(() => it.rect(x - 2, y + 1, 5, 2, '#fff6cf'));
  it.shine(x + 0.5, y + 14, 50, 34, 0.26);
}
function standingLamp(it, x, foot, h, ramp) {
  it.rect(x, foot - h, 1, h, R.gold[3]);
  it.rect(x - 4, foot - 2, 9, 2, R.gold[2]);
  it.poly([[x - 5, foot - h - 9], [x + 6, foot - h - 9], [x + 10, foot - h + 2], [x - 9, foot - h + 2]], (px) => tone(ramp, 4.4 - (px - x) * 0.12));
  it.lit(() => it.rect(x - 8, foot - h + 2, 17, 1, '#fff6cf'));
  it.shine(x, foot - h + 8, 42, 34, 0.3);
}
/** On a table: its foot is [w] below the shade. */
function deskLamp(it, x, foot, ramp = R.leaf) {
  it.rect(x, foot - 9, 1, 9, R.gold[3]); it.rect(x - 3, foot - 1, 7, 1, R.gold[2]);
  it.rect(x - 6, foot - 13, 13, 4, (px, py) => (Math.abs(px - x) < 5 + (py - foot + 13) * 0.6 ? tone(ramp, 4.6 - (px - x) * 0.2) : null));
  it.lit(() => it.rect(x - 5, foot - 9, 11, 1, '#fff6cf'));
  it.shine(x, foot - 4, 34, 24, 0.3);
}
/** Candles on the wall, one or two, whose light goes so [far]. */
function sconce(it, x, y, { two = true, far = 40 } = {}) {
  it.rect(x - 1, y, 3, 8, R.gold[2]); it.rect(x, y + 8, 1, 3, R.gold[4]);
  if (two) it.way([[x - 6, y + 1], [x, y + 5], [x + 6, y + 1]], 1.6, R.gold[4]);
  for (const dx of two ? [-6, 6] : [0]) { it.rect(x + dx - 1, y - 5, 3, 6, R.cream[4]); flame(it, x + dx, y - 8); it.rect(x + dx - 2, y + 1, 5, 1, R.gold[4]); }
  it.shine(x + 0.5, y - 3, far, Math.max(far, 20), 0.34);
}
function chandelier(it, x, y) {
  it.rect(x, it.cut, 1, y - it.cut - 4, (px, py) => R.gold[mod(py, 3) ? 3 : 1]);
  it.disc(x + 0.5, y - 4, 3, 3, R.gold[4]);
  it.way([[x - 15, y - 1], [x - 9, y + 4], [x, y + 1], [x + 9, y + 4], [x + 15, y - 1]], 2, (px) => tone(R.gold, 3.6 - (px - x) * 0.05));
  for (const dx of [-15, -8, 0, 8, 15]) { const up = Math.abs(dx) === 8 ? 1 : -3; it.rect(x + dx - 1, y + up - 3, 2, 4, R.cream[4]); it.lit(() => it.rect(x + dx - 1, y + up - 6, 2, 3, '#ffd061')); it.set(x + dx, y + up + 4, '#d5f0f5'); it.set(x + dx, y + up + 6, '#ffffff'); }
  it.disc(x + 0.5, y + 7, 1.6, 2.4, '#d5f0f5');
  it.shine(x, y + 4, 66, 56, 0.3);
}
/** A lamp over a picture, that hangs from the ceiling or sits on the wall. */
function pictureLamp(it, x, y, { hung = false, w = 15 } = {}) {
  if (hung) it.rect(x, it.cut + 12, 1, y - it.cut - 12, R.gold[3]); else it.rect(x - 1, y - 3, 2, 3, R.gold[2]);
  it.rect(x - (w >> 1), y, w, 2, (px, py) => R.gold[py === y ? 4 : 2]);
  it.shine(x, y + 25, 26, 38, 0.36, '#fff0c0');
}
/** Of paper, which is white by day and gives light by night. */
function paperLamp(it, x, y, r = 7) {
  cord(it, x, y - r, R.thatch);
  it.layer = ALIGHT;
  it.disc(x + 0.5, y, r, r * 0.92, (px, py) => tone(['#c9bfae', '#e2d9c8', '#f3ecdf', '#ffffff'], 2.4 - (px - x) * 0.12 - (mod(py - y, 3) === 0 ? 0.8 : 0)), (px, py) => (mod(py - y, 3) === 0 ? '#ffe3a0' : '#fff6d6'));
  it.layer = INSIDE;
  it.lamps.push([x, y + 12, 46, 52, '#ffe0a6']);
}

// ---- to sit on, and to put things on -----------------------------------------------------------------------------------

function armchair(it, x, foot, ramp) {
  shadow(it, x, foot, 19);
  own(it, x, foot, 60, 58, (b, cx, f) => {
    b.fill(cx - 13, f - 31, cx + 13, f - 6, (px, py) => py > f - 27 || Math.hypot((px + 0.5 - cx) / 13, (py - f + 25) / 7) < 1, (px, py) => tone(ramp, 3.4 - (px - cx) * 0.06 - (py - f + 30) * 0.02 + (mod(px - cx, 8) === 0 && mod(py, 6) === 0 ? -1.4 : 0)));
    b.rect(cx - 11, f - 14, 22, 8, (px, py) => tone(ramp, (py < f - 12 ? 4.6 : 3.4) - (px - cx) * 0.05));
    for (const d of [-1, 1]) { b.disc(cx + d * 14, f - 15, 4, 4, (px, py) => tone(ramp, 4 - (px - cx - d * 14) * 0.2 - (py - f + 15) * 0.2)); b.rect(cx + d * 14 - 3.5, f - 15, 7, 12, (px) => tone(ramp, 3 - (px - cx - d * 14) * 0.25)); b.rect(cx + d * 13 - 1, f - 3, 3, 3, R.bark[2]); }
  });
}
/** For two, or for one who lies down. */
function settee(it, x, foot, ramp, trim = R.gold) {
  shadow(it, x, foot, 30);
  own(it, x, foot, 74, 44, (b, cx, f) => {
    b.fill(cx - 26, f - 25, cx + 26, f - 8, (px, py) => py > f - 25 + 6 * ((px + 0.5 - cx) / 26) ** 2 - 1, (px, py) => tone(ramp, 3.4 - (px - cx) * 0.03 + (mod(px - cx, 9) === 0 && mod(py, 6) === 0 ? -1.4 : 0)));
    b.fill(cx - 26, f - 27, cx + 26, f - 18, (px, py) => Math.abs(py + 0.5 - (f - 25 + 6 * ((px + 0.5 - cx) / 26) ** 2 - 1)) < 1.1, trim[4]);
    b.rect(cx - 24, f - 12, 48, 6, (px, py) => tone(ramp, (py < f - 10 ? 4.6 : 3.2) - (px - cx) * 0.03));
    for (const d of [-1, 1]) { ball(b, cx + d * 27, f - 14, 4, 4, ramp, 3.6); b.rect(cx + d * 27 - 2.5, f - 13, 5, 9, (px) => tone(ramp, 3 - (px - cx - d * 27) * 0.3)); b.rect(cx + d * 25 - 1, f - 4, 3, 4, trim[3]); }
    b.rect(cx - 26, f - 6, 52, 2, trim[3]);
  });
}
function chair(it, x, foot, ramp, trim = R.gold) {
  shadow(it, x, foot, 9, 2);
  own(it, x, foot, 28, 42, (b, cx, f) => { b.rect(cx - 6, f - 30, 13, 15, trim[3]); b.rect(cx - 5, f - 29, 11, 12, (px, py) => tone(ramp, 3.8 - (px - cx) * 0.1 - (py - f + 29) * 0.04)); b.rect(cx - 7, f - 15, 15, 4, (px, py) => tone(ramp, py === f - 15 ? 4.6 : 3)); b.rect(cx - 7, f - 11, 15, 1, trim[2]); for (const dx of [-7, 6]) b.rect(cx + dx, f - 10, 2, 10, trim[dx < 0 ? 4 : 2]); });
}
function bench(it, x, foot, w, ramp, legs = R.wood) {
  shadow(it, x, foot, w / 2 + 2, 2.4);
  it.rect(x - w / 2, foot - 14, w, 5, (px, py) => tone(ramp, 4.2 - (py - foot + 14) * 0.5));
  it.rect(x - w / 2 - 1, foot - 9, w + 2, 2, legs[3]);
  for (const dx of [-w / 2 + 2, w / 2 - 5]) it.rect(x + dx, foot - 7, 3, 7, legs[2]);
}
function table(it, x, foot, w, h, ramp) {
  shadow(it, x, foot, w / 2 + 1, 2);
  it.rect(x - w / 2, foot - h, w, 2, (px, py) => (py === foot - h ? ramp[5] : ramp[3]));
  for (const d of [-1, 1]) it.rect(x + d * (w / 2 - 2) - 1, foot - h + 2, 2, h - 2, ramp[d < 0 ? 3 : 2]);
}
/** A cup, and what rises from it. */
const cup = (it, x, y) => { it.rect(x, y - 3, 5, 4, (px) => tone(R.cream, 5 - (px - x) * 0.4)); it.set(x + 5, y - 2, R.cream[3]); it.rect(x + 1, y - 7, 1, 2, '#ffffff'); it.rect(x + 3, y - 9, 1, 2, '#ffffff'); };
/** To write at, with drawers on one side. */
function desk(it, x, foot, ramp) {
  shadow(it, x, foot, 28);
  own(it, x, foot, 66, 40, (b, cx, f) => {
    b.rect(cx - 25, f - 22, 50, 3, (px, py) => tone(ramp, 4.8 - (py - f + 22) * 0.9)); b.rect(cx - 23, f - 19, 46, 3, ramp[2]);
    b.rect(cx + 5, f - 16, 18, 14, planks(ramp, { w: 18, t: 3 })); for (const y of [f - 15, f - 8]) { b.rect(cx + 7, y, 14, 5, ramp[4]); b.rect(cx + 8, y + 1, 12, 4, ramp[3]); b.rect(cx + 13, y + 2, 2, 1, R.gold[4]); }
    for (const dx of [-23, -20]) b.rect(cx + dx, f - 16, 2, 16, ramp[dx === -23 ? 3 : 1]); for (const dx of [6, 20]) b.rect(cx + dx, f - 2, 2, 2, ramp[1]);
  });
}
/** What is on it: a sheet that is not full yet, ink, and something to write with. */
function letter(it, x, y) {
  it.poly([[x - 9, y], [x - 7, y - 4], [x + 5, y - 4], [x + 3, y]], '#fffaf0'); for (const k of [0, 1]) it.rect(x - 6 + k, y - 3 + k, 7 - k * 3, 1, R.stone[2]);
  it.rect(x + 9, y - 4, 5, 5, (px) => R.blue[px < x + 11 ? 3 : 1]); it.rect(x + 10, y - 5, 3, 1, R.gold[3]); it.way([[x + 11, y - 5], [x + 16, y - 15]], 1, R.cream[4]); it.way([[x + 13, y - 9], [x + 17, y - 16]], 2, R.cream[5]);
}
/** A clock as high as somebody grown. */
function clock(it, x, foot, ramp = R.wood) {
  shadow(it, x, foot, 11, 2.4);
  own(it, x, foot, 34, 80, (b, cx, f) => {
    slab(b, cx - 9, f - 10, 18, 10, ramp); slab(b, cx - 7, f - 46, 14, 36, ramp); b.rect(cx - 4, f - 42, 8, 28, ramp[0]);
    b.rect(cx, f - 42, 1, 18, R.gold[2]); b.disc(cx + 0.5, f - 22, 2.6, 2.6, R.gold[4]); b.rect(cx - 3, f - 42, 1, 12, R.gold[2]); b.rect(cx - 4, f - 32, 2, 5, R.gold[3]);
    slab(b, cx - 9, f - 64, 18, 18, ramp); b.poly([[cx - 10, f - 64], [cx, f - 72], [cx + 10, f - 64]], ramp[4]); b.disc(cx, f - 66, 1.6, 1.6, R.gold[4]);
    b.disc(cx, f - 55, 7, 7, R.gold[3]); b.disc(cx, f - 55, 5.8, 5.8, '#fffaf0'); b.rect(cx - 1, f - 59, 1, 5, R.iron[1]); b.rect(cx - 1, f - 55, 4, 1, R.iron[1]);
  });
}
/** For cups and plates. */
function dresser(it, x, foot, ramp, s) {
  shadow(it, x, foot, 32);
  it.rect(x - 28, foot - 74, 56, 46, (px, py) => tone(ramp, px < x - 26 ? 4 : px > x + 25 ? 1.6 : 1.2 + (py < foot - 70 ? -0.4 : 0)));
  it.rect(x - 30, foot - 77, 60, 3, (px, py) => tone(ramp, 4.8 - (py - foot + 77)));
  for (const [i, by] of [[0, foot - 54], [1, foot - 34]]) {
    for (let k = 0; k < 5; k++) { const cx = x - 21 + k * 10.5; const c = [R.blue, R.cream, R.red, R.teal, R.gold][(k + i * 2 + s) % 5]; if ((k + i) % 2) { it.rect(cx - 3, by - 6, 6, 6, (px) => tone(c, 4 - (px - cx) * 0.3)); it.way([[cx + 3, by - 5], [cx + 5, by - 3], [cx + 3, by - 1]], 1, c[2]); } else { it.disc(cx, by - 6.5, 6, 6, c[4]); it.disc(cx, by - 6.5, 3.8, 3.8, R.cream[5]); it.disc(cx, by - 6.5, 1.6, 1.6, c[3]); } }
    it.rect(x - 26, by, 52, 2, (px, py) => ramp[py === by ? 4 : 2]);
  }
  slab(it, x - 30, foot - 28, 60, 27, ramp, 3); it.rect(x - 31, foot - 29, 62, 3, (px, py) => tone(ramp, 5 - (py - foot + 29) * 0.9));
  for (const dx of [-26, 1]) { it.rect(x + dx, foot - 23, 25, 18, ramp[4]); it.rect(x + dx + 1, foot - 22, 24, 17, ramp[1]); it.rect(x + dx + 2, foot - 21, 22, 15, ramp[3]); it.rect(x + dx + (dx < 0 ? 20 : 4), foot - 14, 2, 3, R.gold[4]); }
  it.rect(x - 30, foot - 1, 60, 1, ramp[0]);
}

// ---- to play on ------------------------------------------------------------------------------------------------------------

function piano(it, x, foot, ramp, { upright = true } = {}) {
  shadow(it, x, foot, upright ? 26 : 32, 3.4);
  own(it, x, foot, 80, 68, (b, cx, f) => {
    if (upright) {
      b.rect(cx - 21, f - 36, 42, 34, planks(ramp, { w: 42, t: 3, lit: (px) => -(px - cx) * 0.03 })); b.rect(cx - 23, f - 38, 46, 3, (px, py) => tone(ramp, 4.6 - (py - f + 38)));
      b.rect(cx - 17, f - 33, 34, 11, ramp[1]); b.rect(cx - 16, f - 32, 32, 9, (px, py) => tone(ramp, 2.4 + (Math.hypot(px - cx, (py - f + 28) * 2) < 7 ? 1.8 : 0)));
      b.rect(cx - 23, f - 21, 46, 3, ramp[4]); b.rect(cx - 21, f - 18, 42, 4, (px) => (mod(px - cx, 3) === 0 ? '#cfc7bd' : '#fffaf0'));
      for (let k = -20; k < 20; k++) if ([1, 2, 4, 5, 6].includes(mod(Math.floor((k + 21) / 3), 7)) && mod(k + 21, 3) === 2) b.rect(cx + k, f - 18, 2, 2, '#2d2940');
      b.rect(cx - 23, f - 14, 46, 2, ramp[2]); for (const d of [-1, 1]) b.rect(cx + d * 20 - 1.5, f - 12, 4, 12, ramp[2]);
      b.rect(cx - 3, f - 3, 2, 2, R.gold[4]); b.rect(cx + 2, f - 3, 2, 2, R.gold[4]);
    } else {
      b.poly([[cx - 24, f - 26], [cx + 26, f - 26], [cx + 28, f - 20], [cx - 24, f - 20]], (px, py) => tone(ramp, 4 - (py - f + 26) * 0.35)); b.poly([[cx - 20, f - 27], [cx + 4, f - 52], [cx + 25, f - 40], [cx + 25, f - 27]], (px, py) => tone(ramp, 3.4 - (px - cx) * 0.03 - (py - f + 40) * 0.05));
      b.rect(cx + 6, f - 42, 1, 16, R.gold[3]); b.rect(cx - 27, f - 20, 14, 3, '#fffaf0'); for (let k = 0; k < 13; k += 3) b.rect(cx - 26 + k, f - 20, 1, 2, '#2d2940');
      b.rect(cx - 28, f - 22, 5, 5, ramp[3]); for (const dx of [-20, 4, 22]) b.rect(cx + dx, f - 18, 3, 18, ramp[2]);
    }
  });
}
function harp(it, x, foot) {
  shadow(it, x + 4, foot, 14, 2.6);
  own(it, x, foot, 50, 68, (b, cx, f) => {
    b.way([[cx + 9, f - 2], [cx + 11, f - 30], [cx + 8, f - 52]], 3, (px) => tone(R.gold, 4 - (px - cx - 9) * 0.5)); b.way([[cx + 8, f - 52], [cx, f - 46], [cx - 8, f - 49], [cx - 12, f - 44]], (t) => 4 - t, R.gold[4]); b.way([[cx - 12, f - 44], [cx - 4, f - 20], [cx + 6, f - 4]], (t) => 3 + t * 3, (px) => tone(R.gold, 3 - (px - cx) * 0.06));
    for (let k = 0; k < 7; k++) b.way([[cx - 9 + k * 2.6, f - 45 + (k % 2)], [cx - 7 + k * 2.4, f - 33 + k * 4]], 1, R.cream[4]);
    b.rect(cx - 4, f - 4, 18, 4, (px, py) => tone(R.gold, 3.6 - (py - f + 4) * 0.5));
  });
}
function cello(it, x, foot, ramp = R.brick) {
  shadow(it, x, foot, 10, 2.2);
  own(it, x, foot, 34, 66, (b, cx, f) => {
    const y = f - 60; b.disc(cx, y + 47, 9, 9, (px, py) => tone(ramp, 3.6 - (px - cx) * 0.14 - (py - y - 47) * 0.04)); b.disc(cx, y + 33, 7, 7, (px) => tone(ramp, 3.8 - (px - cx) * 0.14)); b.rect(cx - 5, y + 38, 11, 4, ramp[3]);
    b.rect(cx - 1.5, y + 6, 3, 28, (px) => R.bark[px < cx ? 2 : 1]); b.rect(cx - 3, y + 3, 6, 5, R.bark[2]); b.rect(cx - 1, y + 9, 1, 42, R.cream[4]); b.rect(cx + 1, y + 9, 1, 42, R.cream[3]);
    b.rect(cx - 3, y + 50, 7, 2, R.bark[1]); b.set(cx - 4, y + 42, R.bark[0]); b.set(cx + 4, y + 42, R.bark[0]); b.rect(cx - 0.5, y + 56, 1, 5, R.iron[4]);
  });
}
function guitar(it, x, foot, ramp = R.gold) {
  own(it, x, foot, 40, 78, (b, cx, f) => {
    const y = f - 70; b.disc(cx, y + 56, 11, 11, (px, py) => tone(ramp, 3.6 - (px - cx) * 0.12 - (py - y - 56) * 0.04)); b.disc(cx, y + 40, 8, 8, (px) => tone(ramp, 3.8 - (px - cx) * 0.12)); b.rect(cx - 6, y + 45, 13, 5, ramp[3]); b.disc(cx, y + 49, 3.6, 3.6, R.bark[0]);
    b.rect(cx - 2, y + 8, 4, 36, (px) => R.bark[px < cx ? 2 : 1]); b.rect(cx - 4, y + 3, 8, 7, R.bark[2]); for (const dx of [-1, 0]) b.rect(cx + dx, y + 9, 1, 52, R.cream[dx ? 4 : 3]); b.rect(cx - 5, y + 60, 10, 2, R.bark[1]);
  });
}
function drums(it, x, foot, ramp = R.red) {
  shadow(it, x, foot, 20);
  const drum = (dx, w, h, dy = 0) => own(it, x + dx, foot - dy, w + 10, h + 12, (b, cx, f) => { b.rect(cx - w / 2, f - h + 3, w, h - 4, (px) => tone(ramp, 3.8 - ((px - cx) / w) * 2.6)); for (let k = 0; k < w; k++) { const v = Math.abs(mod(k, 10) - 5) / 5; b.set(cx - w / 2 + k, f - 3 - v * (h - 9), R.cream[4]); } b.disc(cx, f - 1.5, w / 2, 2, ramp[1]); b.rect(cx - w / 2, f - h + 2, w, 2, R.gold[4]); b.rect(cx - w / 2, f - 3, w, 2, R.gold[3]); b.disc(cx, f - h + 2, w / 2, 2.6, R.cream[5]); b.disc(cx, f - h + 2, w / 2 - 2, 1.6, R.cream[3]); });
  drum(9, 18, 15, 3); drum(-6, 26, 22);
  it.way([[x - 13, foot - 25], [x + 3, foot - 21]], 1.4, R.wood[4]); it.disc(x - 13, foot - 25, 1.8, 1.8, R.wood[5]);
}
/** It turns, and a tune comes out of its horn. */
function gramophone(it, x, foot) {
  shadow(it, x, foot, 18);
  slab(it, x - 15, foot - 26, 30, 25, R.wood, 3); for (const dx of [-13, 1]) { it.rect(x + dx, foot - 22, 12, 18, R.wood[4]); it.rect(x + dx + 1, foot - 21, 11, 17, R.wood[2]); it.rect(x + dx + (dx < 0 ? 9 : 2), foot - 13, 1, 3, R.gold[4]); } it.rect(x - 16, foot - 28, 32, 3, (px, py) => tone(R.wood, 5 - (py - foot + 28)));
  own(it, x, foot - 28, 60, 52, (b, cx, f) => {
    slab(b, cx - 11, f - 8, 22, 8, R.brick); b.disc(cx - 1, f - 9, 9, 2, R.iron[1]); b.disc(cx - 1, f - 9, 2.6, 1, R.red[3]);
    b.way([[cx + 9, f - 9], [cx + 11, f - 16], [cx + 5, f - 21]], (t) => 2 + t * 2, R.gold[3]);
    b.fill(cx - 20, f - 44, cx + 12, f - 14, (px, py) => Math.hypot((px + 0.5 - cx + 3) / 14, (py + 0.5 - f + 29) / 13) < 1 + 0.06 * Math.cos(Math.atan2(py - f + 29, px - cx + 3) * 8), (px, py) => { const d = Math.hypot((px + 0.5 - cx + 3) / 14, (py + 0.5 - f + 29) / 13); const w = Math.atan2(py - f + 29, px - cx + 3); return d < 0.3 ? R.gold[0] : tone(R.gold, 1.4 + d * 3 + (mod(Math.floor((w / Math.PI) * 8 + 16), 2) ? 0.6 : 0) - (px - cx) * 0.03); });
  });
}
/** Records in a crate, on end. */
function records(it, x, foot) { shadow(it, x, foot, 11, 2); [R.red, R.gold, R.blue, R.leaf, R.plum].forEach((c, i) => it.rect(x - 8 + i * 3, foot - 17 + (i % 2), 3, 12, (px) => c[px === x - 8 + i * 3 ? 4 : 2])); it.rect(x - 10, foot - 9, 20, 9, planks(R.wood, { w: 4, t: 3.2, lying: true })); }
function musicStand(it, x, foot) {
  shadow(it, x, foot, 8, 2);
  it.rect(x, foot - 34, 1, 32, R.iron[3]); it.way([[x - 6, foot], [x, foot - 6], [x + 7, foot]], 1.2, R.iron[2]);
  it.poly([[x - 9, foot - 48], [x + 10, foot - 48], [x + 11, foot - 33], [x - 10, foot - 33]], R.iron[2]); it.rect(x - 7, foot - 47, 15, 12, R.cream[4]);
  for (let k = 0; k < 3; k++) { it.rect(x - 6, foot - 45 + k * 4, 13, 1, R.cream[2]); it.rect(x - 4 + k * 3, foot - 46 + k * 4, 2, 2, R.blue[2]); it.rect(x + 2 - k, foot - 44 + k * 4, 2, 2, R.red[3]); }
}

// ---- to paint with, and to look at ------------------------------------------------------------------------------------------

/** One that is not finished yet. */
function easel(it, x, foot, s = 0) {
  shadow(it, x, foot, 13, 2.4);
  own(it, x, foot, 50, 62, (b, cx, f) => {
    b.way([[cx - 12, f], [cx - 3, f - 52]], 2, R.wood[3]); b.way([[cx + 10, f], [cx + 1, f - 52]], 2, R.wood[2]);
    b.rect(cx - 16, f - 44, 29, 24, (px) => tone(R.cream, 4.6 - (px - cx + 16) * 0.03));
    if (s === 0) { b.fill(cx - 14, f - 34, cx + 11, f - 22, null, (px, py) => (py > f - 28 - 3 * Math.sin(px / 5) ? R.leaf[3] : py > f - 31 ? '#8fd0ea' : null)); b.disc(cx + 5, f - 38, 3, 3, R.gold[3]); } else { b.fill(cx - 14, f - 42, cx - 1, f - 22, null, (px, py) => (Math.hypot(px - cx + 8, py - f + 32) < 6 ? R.red[3] : R.sea[4])); b.way([[cx + 1, f - 40], [cx + 9, f - 26]], 1, R.stone[3]); b.way([[cx + 9, f - 40], [cx + 3, f - 26]], 1, R.stone[3]); }
    b.rect(cx - 18, f - 20, 34, 3, R.wood[4]);
  });
}
/** Those that wait, with their faces to the wall or not begun. */
function canvases(it, x, foot) {
  shadow(it, x, foot, 17, 2.4);
  for (const [dx, w, h, c] of [[-9, 22, 28, R.wood], [2, 18, 21, R.cream], [8, 13, 15, R.thatch]]) own(it, x + dx, foot, w + 12, h + 10, (b, cx, f) => { b.poly([[cx - w / 2, f], [cx - w / 2 + 3, f - h], [cx + w / 2 + 3, f - h], [cx + w / 2, f]], c[3]); b.poly([[cx - w / 2 + 3, f - 2], [cx - w / 2 + 5, f - h + 3], [cx + w / 2, f - h + 3], [cx + w / 2 - 2, f - 2]], (px) => tone(R.cream, 4.6 - (px - cx) * 0.05)); });
}
/** Pots of colour, and brushes in a glass. */
function paints(it, x, foot) {
  table(it, x, foot, 36, 20, R.wood);
  const y = foot - 21; [R.red, R.gold, R.blue, R.leaf].forEach((c, i) => { it.rect(x - 16 + i * 6, y - 4, 5, 5, (px) => R.stone[px === x - 16 + i * 6 ? 4 : 3]); it.rect(x - 15 + i * 6, y - 5, 3, 2, c[3]); });
  it.rect(x + 10, y - 6, 6, 7, (px) => (px < x + 12 ? '#e6f6f4' : '#b9d8d6')); for (const [dx, c] of [[10, R.red], [12, R.blue], [14, R.gold]]) { it.way([[x + 12.5, y - 5], [x + dx + 0.5, y - 14]], 1, R.wood[4]); it.rect(x + dx, y - 16, 2, 3, c[3]); }
}
/** On something square: an egg, a jug, or a stone somebody found. */
function pedestal(it, x, foot, what, ramp = R.cream) {
  shadow(it, x, foot, 14, 2.6);
  own(it, x, foot, 40, 66, (b, cx, f) => {
    b.rect(cx - 10, f - 28, 20, 26, (px) => tone(ramp, 4.4 - (px - cx + 10) * 0.12 - (Math.abs(rough(px / 7, f / 5, 5) - 0.5) < 0.03 ? 1 : 0))); b.rect(cx - 12, f - 30, 24, 3, ramp[5]); b.rect(cx - 12, f - 3, 24, 4, ramp[3]);
    if (what === 'egg') b.fill(cx - 10, f - 56, cx + 10, f - 30, (px, py) => ((px + 0.5 - cx) / 9) ** 2 + ((py + 0.5 - f + 41) / (py < f - 41 ? 14 : 11)) ** 2 < 1, (px, py) => (mod(Math.floor((px + py * 1.4) / 5), 3) === 0 ? tone(R.gold, 4 - (px - cx) * 0.14) : tone(R.teal, 4 - (px - cx) * 0.16 - (py - f + 42) * 0.06)));
    if (what === 'jug') { b.fill(cx - 9, f - 52, cx + 9, f - 30, (px, py) => Math.abs(px + 0.5 - cx) < 3.4 + 5.6 * Math.sin(Math.max(0, Math.min(1, (py - f + 48) / 19)) * Math.PI), (px, py) => (py > f - 43 && py < f - 37 ? (mod(px + Math.abs(py - f + 40), 4) < 2 ? R.gold[4] : R.red[2]) : tone(R.red, 3.8 - (px - cx) * 0.2))); b.rect(cx - 5, f - 53, 10, 2, R.red[4]); for (const [dx, c] of [[-5, R.leaf], [0, R.gold], [5, R.rose]]) { b.way([[cx, f - 52], [cx + dx, f - 59]], 1, R.leaf[2]); b.disc(cx + dx, f - 59, 2.4, 2.4, c[4]); } }
    if (what === 'stone') { b.poly([[cx - 9, f - 30], [cx - 7, f - 42], [cx - 1, f - 52], [cx + 5, f - 45], [cx + 9, f - 34], [cx + 8, f - 30]], (px, py) => tone(R.plum, 4.4 - (px - cx) * 0.18 - (py - f + 40) * 0.04)); b.poly([[cx - 4, f - 31], [cx - 2, f - 44], [cx + 1, f - 44], [cx, f - 31]], R.plum[5]); b.poly([[cx + 5, f - 30], [cx + 9, f - 38], [cx + 12, f - 30]], R.plum[3]); }
  });
}
/** One of the first of the family, in stone. */
function statue(it, x, foot) {
  shadow(it, x, foot, 14, 2.6);
  own(it, x, foot, 40, 66, (b, cx, f) => {
    b.rect(cx - 10, f - 31, 20, 30, (px) => tone(R.cream, 4 - (px - cx + 10) * 0.12)); b.rect(cx - 12, f - 33, 24, 3, R.cream[5]); b.rect(cx - 12, f - 4, 24, 4, R.cream[3]);
    b.disc(cx, f - 42, 9, 8.6, (px, py) => tone(R.stone, 4.4 - (px - cx) * 0.14 - (py - f + 42) * 0.12)); for (const d of [-1, 1]) b.disc(cx + d * 7, f - 50, 3, 3.4, () => tone(R.stone, d < 0 ? 4.4 : 3));
    b.rect(cx - 5, f - 43, 2, 3, R.stone[1]); b.rect(cx + 3, f - 43, 2, 3, R.stone[1]); b.rect(cx - 1, f - 40, 3, 1, R.stone[2]);
  });
}
/** Nobody is to touch what is behind it. */
function ropes(it, xs, foot, ramp = R.red) {
  xs.slice(1).forEach((to, i) => { const from = xs[i]; for (let k = 2; k < to - from; k++) { const y = foot - 14 + Math.round(Math.sin((k / (to - from)) * Math.PI) * 7); it.set(from + k, y, ramp[3]); it.set(from + k, y + 1, ramp[1]); } });
  for (const x of xs) { it.rect(x, foot - 16, 2, 16, (px) => R.gold[px === x ? 5 : 2]); it.disc(x + 1, foot - 17, 2, 2, R.gold[4]); it.rect(x - 2, foot - 1, 6, 2, R.gold[2]); }
}

// ---- for going away, and what came back ---------------------------------------------------------------------------------

function cases(it, x, foot, list) {
  shadow(it, x, foot, list[0][0] / 2 + 2, 2.4);
  let y = foot;
  for (const [w, h, ramp, d = 0] of list) {
    own(it, x + d, y, 60, 38, (b, cx, f) => { b.rect(cx - w / 2, f - h, w, h, (px, py) => tone(ramp, 3.7 - (px - cx) * 0.04 - ((py - f + h) / h) * 0.9)); for (const s of [-1, 1]) b.rect(cx + s * w * 0.28 - 1, f - h, 3, h, (px, py) => (py === f - Math.floor(h / 2) ? R.gold[4] : ramp[1])); b.rect(cx - 3, f - h - 2, 7, 1, ramp[1]); b.set(cx - 3, f - h - 1, ramp[1]); b.set(cx + 3, f - h - 1, ramp[1]); });
    y -= h;
  }
}
function globe(it, x, foot, r = 11, land = R.leaf, sea = R.blue) {
  shadow(it, x, foot, 11, 2.4);
  own(it, x, foot, 50, 62, (b, cx, f) => {
    const cy = f - 16 - r; b.disc(cx, cy, r, r, (px, py) => tone(rough((px - cx) / 5 + 40, (py - cy) / 5 + 9, 3) > 0.52 ? land : sea, 3 - ((px - cx) + (py - cy)) / (r * 1.2)));
    b.fill(cx - r - 3, cy - r - 3, cx + r + 3, cy + r + 3, (px, py) => { const d = Math.hypot(px + 0.5 - cx, py + 0.5 - cy); return d > r + 1 && d < r + 2.8 && px < cx + r * 0.7; }, R.gold[3]);
    b.rect(cx - 1, cy + r + 2, 3, 10, R.wood[2]); b.way([[cx - 9, f], [cx, f - 6], [cx + 9, f]], 2, R.wood[3]);
  });
}
function spyglass(it, x, foot) {
  shadow(it, x, foot, 12, 2.4);
  own(it, x, foot, 56, 64, (b, cx, f) => { for (const d of [-10, 0, 10]) b.way([[cx, f - 34], [cx + d, f]], 2, () => tone(R.wood, 3.6 - d * 0.07)); b.way([[cx - 16, f - 28], [cx + 2, f - 38]], 5, (px, py) => tone(R.gold, 4 - (py - f + 34) * 0.14)); b.way([[cx + 2, f - 38], [cx + 16, f - 46]], 7, (px, py) => tone(R.gold, 4 - (py - f + 42) * 0.16)); b.way([[cx + 15, f - 46], [cx + 18, f - 48]], 9, R.gold[2]); b.disc(cx, f - 34, 2.4, 2.4, R.iron[3]); });
}
/** On a thread, for going nowhere in. */
function balloon(it, x, y, c = R.red) {
  cord(it, x, y - 12, R.thatch);
  it.disc(x + 0.5, y, 11, 12, (px, py) => tone(mod(Math.floor((px - x + 11) / 4.4), 2) ? R.cream : c, 4 - (px - x) * 0.14 - (py - y) * 0.04)); it.poly([[x - 6, y + 9], [x + 7, y + 9], [x + 4, y + 15], [x - 3, y + 15]], c[2]);
  for (const d of [-3, 3]) it.rect(x + d, y + 15, 1, 5, R.thatch[2]); it.rect(x - 4, y + 20, 9, 6, (px, py) => tone(R.thatch, 3.6 - (px - x) * 0.2 - (mod(py, 2) ? 0.7 : 0)));
}
/** What one puts on to go out, and takes along. */
function rack(it, x, foot) {
  shadow(it, x, foot, 11, 2.4);
  own(it, x, foot, 48, 78, (b, cx, f) => {
    b.rect(cx - 1, f - 66, 3, 64, (px) => R.wood[px < cx + 1 ? 4 : 2]); b.way([[cx - 8, f], [cx + 0.5, f - 5], [cx + 9, f]], 2, R.wood[3]); for (const d of [-1, 1]) b.way([[cx + 0.5, f - 58], [cx + 0.5 + d * 9, f - 63]], 1.6, R.wood[4]);
    b.fill(cx - 16, f - 73, cx - 2, f - 62, (px, py) => Math.hypot((px + 0.5 - cx + 9) / 5, (py + 0.5 - f + 66) / 6) < 1 || (py > f - 67 && py < f - 63), (px, py) => (py === f - 67 ? R.red[2] : tone(R.thatch, 4 - (px - cx + 9) * 0.2)));
    b.way([[cx + 9, f - 63], [cx + 7, f - 44], [cx + 10, f - 30]], 4, (px, py) => (mod(Math.floor(py / 4), 2) ? R.red[3] : R.cream[4])); b.way([[cx + 9, f - 63], [cx + 13, f - 46]], 3, (px, py) => (mod(Math.floor(py / 4), 2) ? R.red[3] : R.cream[4]));
    b.fill(cx - 14, f - 50, cx - 1, f - 30, (px, py) => py > f - 50 + Math.abs(px - cx + 7) * 0.4, (px, py) => (py > f - 41 && py < f - 38 ? R.bark[1] : tone(R.moss, 3.6 - (px - cx + 7) * 0.2))); b.rect(cx - 8, f - 40, 3, 3, R.gold[4]); b.way([[cx - 12, f - 49], [cx - 7, f - 58], [cx - 2, f - 49]], 1, R.bark[2]);
  });
  for (const dx of [17, 25]) own(it, x + dx, foot + 2, 18, 20, (b, cx, f) => { b.rect(cx - 3, f - 13, 5, 10, (px) => tone(R.gold, 3.8 - (px - cx) * 0.3)); b.rect(cx - 4, f - 14, 7, 2, R.gold[5]); b.rect(cx - 3, f - 4, 9, 4, R.gold[3]); b.rect(cx - 3, f, 9, 1, R.bark[1]); });
}
/** A ship with its sails up, on its stand. */
function ship(it, x, foot) {
  own(it, x, foot, 50, 46, (b, cx, f) => {
    for (const dx of [-7, 7]) b.rect(cx + dx, f - 5, 2, 5, R.wood[2]); b.rect(cx - 12, f, 24, 1, R.wood[3]); b.poly([[cx - 17, f - 11], [cx + 18, f - 11], [cx + 12, f - 4], [cx - 12, f - 4]], (px, py) => (py < f - 9 ? R.gold[4] : tone(R.wood, 3.4 - (px - cx) * 0.03 - (mod(py, 2) ? 0.5 : 0))));
    for (const [dx, h] of [[-8, 24], [3, 30], [12, 20]]) b.rect(cx + dx, f - 11 - h, 1, h, R.wood[2]); for (const [dx, w, y0, h, c] of [[-8, 10, 32, 8, R.cream], [-8, 12, 23, 9, R.cream], [3, 11, 38, 9, R.red], [3, 14, 28, 13, R.cream], [12, 8, 28, 12, R.cream]]) b.fill(cx + dx - 2, f - y0, cx + dx + w, f - y0 + h, (px, py) => px < cx + dx - 1 + w * (0.72 + 0.28 * Math.sin(((py - f + y0) / h) * Math.PI)), (px) => tone(c, 5 - (px - cx - dx) * 0.14));
    b.rect(cx + 3, f - 43, 6, 3, R.red[3]);
  });
}

// ---- what grows ------------------------------------------------------------------------------------------------------------

function plant(it, x, foot, h, { pot = R.brick, ramp = R.leaf, s = 1, wide = 1 } = {}) {
  shadow(it, x, foot, 9, 2.4);
  it.rect(x - 5, foot - 9, 11, 9, (px, py) => (Math.abs(px - x) <= 5 - (py > foot - 4 ? 1 : 0) ? tone(pot, 3.6 - (px - x) * 0.3) : null));
  it.rect(x - 6, foot - 11, 13, 3, (px, py) => tone(pot, 4.2 - (px - x) * 0.2 - (py - foot + 11) * 0.5));
  for (let i = 0; i < 9; i++) {
    const w = (i / 8 - 0.5) * 2.5 * wide; const l = h * (0.7 + at(i, s, 31) * 0.4);
    let [px, py] = [x + w * 2, foot - 11];
    for (let k = 0; k < l; k++) { const t = k / l; px += Math.sin(w) * (0.35 + t * 0.7); py -= Math.cos(w * 0.7) * (1 - t * 0.7); const r = Math.sin(Math.min(1, t * 1.15) * Math.PI) * 2.3; for (let d = -r; d <= r; d++) it.set(px + d * 0.8, py + d * 0.5, tone(ramp, 3.1 - d * 0.6 + t * 0.6 - (i % 2 ? 0.8 : 0))); }
  }
}
/** What looks out of a small pot. */
const tuft = (it, x, y) => leaves(it, [[x, y, 6, 5]], R.leaf, { s: Math.round(x), t: 3.2, w: 3, h: 2 });
/** In a pot that hangs from the ceiling. */
function hanging(it, x, y, s, ramp = R.leaf) {
  cord(it, x, y - 5, R.thatch);
  it.disc(x + 0.5, y, 5, 4, (px, py) => tone(R.cream, 3.8 - (px - x) * 0.3 - (py - y) * 0.2));
  for (let i = 0; i < 7; i++) {
    const w = (i / 6 - 0.5) * 2.6; const l = 11 + at(i, s, 5) * 14;
    let [px, py] = [x + w * 2, y - 3];
    for (let k = 0; k < l; k++) { px += Math.sin(w) * (0.7 - (k / l) * 0.6); py += k < 3 ? -0.8 : 0.85; it.set(px, py, tone(ramp, 3.4 - (i % 2) * 0.8)); if (k % 3 === 0) { it.set(px - 1, py, tone(ramp, 4)); it.set(px + 1, py + 1, tone(ramp, 2.4)); } }
  }
}
/** A small tree in a tub. */
function tub(it, x, foot, s = 1) {
  shadow(it, x, foot, 13);
  own(it, x, foot, 48, 76, (b, cx, f) => { slab(b, cx - 9, f - 14, 18, 14, R.cream, 3.6); b.rect(cx - 10, f - 15, 20, 3, R.cream[5]); b.rect(cx - 1, f - 36, 3, 22, (px) => R.bark[px === cx - 1 ? 3 : 2]); leaves(b, [[cx - 7, f - 40, 9, 8], [cx + 8, f - 42, 9, 8], [cx + 1, f - 50, 11, 10], [cx, f - 38, 8, 7]], R.leaf, { s, t: 2.9, w: 3, h: 2, spots: { ramp: R.gold, much: 0.06 } }); });
}

/** What is of the wall and the floor themselves. */
const ofWall = (draw) => (it, ...how) => it.wall(() => draw(it, ...how));

module.exports = {
  WIDE, TALL, FLOOR, INSIDE, ALIGHT, SHADE, THINGS, Room, shadow, own, ball, slab, trinkets, shelves, board, outlook: ofWall(outlook), drapes: ofWall(drapes), sunbeam: ofWall(sunbeam), patch: ofWall(patch), cord, hangingLamp, standingLamp, deskLamp, sconce, chandelier, pictureLamp, paperLamp,
  armchair, settee, chair, bench, table, cup, desk, letter, clock, dresser, piano, harp, cello, guitar, drums, gramophone, records, musicStand, easel, canvases, paints, pedestal, statue, ropes, cases, globe, spyglass, balloon, rack, ship, plant, tuft, hanging, tub,
};
