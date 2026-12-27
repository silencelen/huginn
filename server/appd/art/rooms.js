'use strict';
/**
 * The rooms behind the garden's doors, in each of their looks (lib/buddy/walls.js): cosy, open to the garden, like a palace, and the
 * attic under its roof. Each picture is one part of a room, with its places for works left free. What is seen through a window is not
 * in it: that is the land outside, as it is just then.
 */
const { R, mix, mod, at, rough, tone, bands, planks } = require('./kit');
const F = require('./furniture');
const { LOOKS, WALLS, HOUSES, COVER, LADDER, largest } = require('../lib/buddy/walls');

const { WIDE, TALL, FLOOR, Room } = F;
/** Where the wood, or the marble, on the lower part of a wall begins. */
const PANEL = FLOOR - 32;
const MARBLE = FLOOR - 24;

// ---- floors and walls -------------------------------------------------------------------------------------------------

/** The rows a floor's boards end on: broader the nearer they are. */
const ROWS = [0, 4, 9, 15, 22, 30, 39, 49, 60, 72, 85, 99, 114];
const rowOf = (d) => ROWS.findLastIndex((r) => d >= r);
function boards(it, ramp, { t = 3, joints = 48 } = {}) {
  it.rect(0, FLOOR, WIDE, TALL - FLOOR, (x, y) => {
    const d = y - FLOOR; const n = rowOf(d);
    let k = t + (at(Math.floor((x + n * 31) / joints), n, 5) - 0.5) * 0.9 + (at(Math.floor(x / 9), y, 6) > 0.84 ? -0.5 : 0) - (d < 3 ? 1.2 : d < 7 ? 0.5 : 0);
    if (d === ROWS[n]) k += 0.7;
    if (d === ROWS[n + 1] - 1) k -= 1.1;
    if (mod(x + n * 31 + Math.floor(at(n, 0, 3) * 20), joints) === 0) k -= 1;
    return tone(ramp, k);
  });
}
function squares(it, light, dark, w = 18) {
  it.rect(0, FLOOR, WIDE, TALL - FLOOR, (x, y) => { const d = y - FLOOR; const n = rowOf(d); const is = mod(Math.floor(x / w) + n, 2); return tone(is ? light : dark, (is ? 3.8 : 2.2) + (rough(x / 7, y / 3, 4) - 0.5) * 1.4 - (d < 4 ? 0.9 : 0) + (d === ROWS[n] || mod(x, w) === 0 ? 0.6 : 0)); });
}
/** By night there is some light where the buddy stands. */
const lightHere = (it) => it.lamps.push([WIDE / 2, FLOOR + 20, 40, 15, '#ffdca4']);
/** In the middle of a part, where the buddy stands. */
function rug(it, ramp, trim, { rx = 46, ry = 13, star = false } = {}) {
  const [x, y] = [WIDE / 2, FLOOR + 27];
  lightHere(it);
  F.shadow(it, x, y + 1.6, rx, ry, 0.5);
  it.disc(x, y, rx, ry, (px, py) => {
    const [dx, dy] = [(px + 0.5 - x) / rx, (py + 0.5 - y) / ry]; const d = Math.hypot(dx, dy);
    if (d > 0.93) return mod(px + py, 2) ? trim[5] : trim[3];
    if (d > 0.82) return ramp[2];
    if (d > 0.74 || (star ? d < 0.42 + 0.14 * Math.cos(Math.atan2(dy, dx) * 8) : d > 0.36 && d < 0.44)) return trim[4];
    return tone(ramp, 3 + (mod(Math.floor(px / 2) + Math.floor(py), 7) === 0 ? 0.8 : 0) - dy * 0.7);
  });
}
const runner = (it, ramp) => { lightHere(it); it.rect(0, FLOOR + 16, WIDE, 24, (x, y) => { const d = y - FLOOR - 16; if (d === 0 || d === 23) return ramp[1]; if (d < 3 || d > 20) return R.gold[3]; return tone(ramp, 2.8 + (mod(x + (mod(Math.floor(d / 6), 2) * 9), 18) < 2 && mod(d, 6) === 3 ? 1.6 : 0) + (at(Math.floor(x / 2), y, 6) - 0.5) * 0.5); }); };

const FIGURES = {
  leaf: (u, v) => (u === 6 && v > 3 && v < 9) || (Math.abs(u - 6) === 1 && (v === 5 || v === 7)) || (Math.abs(u - 6) === 2 && v === 4),
  dot: (u, v) => (u === 6 && (v === 5 || v === 7)) || (v === 6 && (u === 5 || u === 7)),
};
/** Beams above, wood below, and between them paper with a small figure. */
function cosyShell(it, { wall, figure }) {
  it.rect(0, 0, WIDE, FLOOR, (x, y) => tone(wall, 3 + (FIGURES[figure](mod(x + mod(Math.floor(y / 12), 2) * 6, 12), mod(y, 12)) ? 0.7 : 0) - (y < 98 ? 0.4 : 0)));
  it.rect(0, PANEL, WIDE, 32, (x, y) => { const u = mod(x, 24); const d = y - PANEL; if (d < 3) return tone(R.wood, 4.6 - d); if (d > 27) return tone(R.wood, 3.4 - (d - 27) * 0.7); if (u < 3) return R.wood[3]; const [e, f] = [u - 3, d - 3]; if (e < 1 || f < 1) return R.wood[1]; if (e > 19 || f > 23) return R.wood[4]; return tone(R.wood, 2.6 + (at(Math.floor(x / 24), 0, 3) - 0.5) + (at(x, Math.floor(y / 9), 2) > 0.8 ? -0.5 : 0)); });
  it.rect(0, 0, WIDE, 79, (x, y) => (y > 77 ? R.bark[1] : y < 63 ? tone(R.bark, 3.4 - (y - 60) * 0.3) : tone(R.bark, 2.4 + (at(Math.floor(x / 11), Math.floor(y / 3), 4) - 0.5) * 1.2)));
  for (const x of [20, 92]) { it.rect(x, 78, 12, 8, (px, py) => tone(R.bark, 3.4 - (px - x) * 0.14 - (py > 83 ? 1 : 0))); it.dim(x, 86, 12, 3); }
  boards(it, R.wood, { t: 2.8 });
}
/** Light walls, with a white edge under the ceiling. */
function brightShell(it, { wall }) {
  it.rect(0, 0, WIDE, FLOOR, (x, y) => tone(wall, 3.8 - (y < 56 ? 0.5 : 0) + (rough(x / 30, y / 20, 3) - 0.5) * 0.6));
  it.rect(0, 36, WIDE, 11, (x, y) => tone(wall, [4.4, 5, 5, 3, 4.6, 5, 5, 3.4, 2.4, 1.6, 1][y - 36]));
  it.rect(0, FLOOR - 9, WIDE, 9, (x, y) => tone(wall, y === FLOOR - 9 ? 5 : y === FLOOR - 1 ? 1 : 4)); it.rect(0, FLOOR - 10, WIDE, 1, wall[1]);
  boards(it, ['#8a6b5a', '#b08d70', '#cfae88', '#e2c79f', '#efdcb9', '#faeed4'], { t: 3.1, joints: 40 });
}
/** Of glass where the ceiling is, and the light that comes in there. */
function skylight(it, xs) {
  it.wall(() => {
    it.rect(0, 36, WIDE, 17, R.cream[4]);
    for (let y = 38; y < 50; y++) for (let x = 0; x < WIDE; x++) if (mod(x, 24) > 1) it.hole(x, y);
    it.rect(0, 50, WIDE, 3, (x, y) => R.cream[[5, 3, 1][y - 50]]);
    it.sunny(() => { for (const x of xs) it.poly([[x, 53], [x + 26, 53], [x + 56, FLOOR], [x + 30, FLOOR]], (px, py) => mix(it.get(px, py), '#fffbe4', 0.6)); });
  });
}
function grandShell(it, { wall }) {
  const damask = (x, y) => { const [u, v] = [mod(x + mod(Math.floor(y / 20), 2) * 9, 18) - 9, mod(y, 20) - 10]; const d = Math.abs(u) * 1.1 + Math.abs(v) * 0.75; return (d < 6.4 && d > 4.4) || (Math.abs(u) < 1.2 && Math.abs(v) < 4) || (Math.abs(v) < 1 && Math.abs(u) < 3) || (Math.abs(u) === 8 && Math.abs(v) < 2); };
  it.rect(0, 0, WIDE, FLOOR, (x, y) => bands(wall, 2 + Math.max(0, Math.min(1, (y - 24) / 60)) + (damask(x, y) ? 1 : 0), x, y));
  it.rect(0, MARBLE, WIDE, 24, (x, y) => { const d = y - MARBLE; const u = mod(x, 36); if (d < 3) return tone(R.gold, 4.4 - d * 0.9); if (d > 20) return tone(R.cream, 3 - (d - 20) * 0.6); if (u < 4) return R.cream[3]; if (u === 4 || d === 5) return R.cream[1]; if (u === 35 || d === 20) return R.cream[5]; return tone(R.cream, 2.8 + (Math.abs(rough(x / 9, y / 6, 5) - 0.5) < 0.03 ? -1.2 : 0) + (rough(x / 14, y / 9, 7) - 0.5)); });
  it.rect(0, 0, WIDE, 14, (x, y) => { if (y < 3) return tone(R.cream, 3.4); if (y < 5) return R.gold[4 - (y - 3)]; if (y < 9) return mod(x, 6) < 3 ? R.cream[4] : R.cream[2]; if (y < 11) return R.gold[4 - (y - 9) * 2]; return mix(wall[1], '#1c1230', 0.4); });
  squares(it, R.cream, R.iron);
}
const pillar = (it, x) => { it.rect(x - 5, 11, 10, FLOOR - 11, (px) => tone(R.cream, [3.6, 5, 4.4, 3.4, 4.2, 3.2, 2.4, 3, 1.8, 1.2][px - x + 5])); it.rect(x - 7, 11, 14, 6, (px, py) => tone(R.gold, 4.4 - (px - x) * 0.14 - (py - 11) * 0.4)); it.rect(x - 7, FLOOR - 7, 14, 7, (px, py) => tone(R.cream, 4.4 - (px - x) * 0.18 - (py - FLOOR + 7) * 0.2)); };
const goldBar = (it, x) => it.rect(x - 1, 13, 3, MARBLE - 13, (px) => tone(R.gold, 4 - (px - x + 1) * 0.9));

/** Planks and rafters, and all of it a little dusty. */
const DUST = ['#3a2a2c', '#553d39', '#725346', '#8f6b55', '#a98468', '#c4a283'];
function atticShell(it) {
  it.rect(0, 0, WIDE, FLOOR, (x, y) => { const n = Math.floor(y / 11); const v = mod(y, 11); return tone(DUST, 2.5 + (at(Math.floor((x + n * 37) / 53), n, 3) - 0.5) * 0.9 - (v === 10 ? 1.5 : v === 0 ? -0.6 : 0) - (mod(x + n * 37, 53) === 0 ? 1.2 : 0) + (at(Math.floor(x / 11), y, 6) > 0.86 ? -0.6 : 0) - (y < 72 ? 0.6 : 0)); });
  for (let i = 0; i < 9; i++) { const [x, n] = [Math.floor(at(i, 3, 8) * 138), Math.floor(at(i, 4, 8) * 11)]; it.disc(x + 2, 77 + n * 11, 2.2, 1.6, DUST[1]); it.set(x + 2, 77 + n * 11, DUST[0]); }
  for (const x of [0, 140]) it.rect(x, 46, 4, FLOOR - 46, (px) => tone(R.bark, x ? 3.4 - (px - x) * 0.3 : 2.4 - px * 0.5));
  it.rect(0, 46, WIDE, 11, (x, y) => tone(R.bark, 3.6 - (y - 46) * 0.16 + (at(Math.floor(x / 13), Math.floor(y / 3), 4) - 0.5))); it.rect(0, 57, WIDE, 3, (x, y) => (y === 57 ? R.bark[0] : mix(it.get(x, y), F.SHADE, 0.45)));
  for (const [x, d] of [[4, 1], [139, -1]]) it.way([[x, 84], [x + d * 26, 57]], 5, (px, py) => tone(R.bark, 3 - (px - x) * d * 0.02 + (mod(px + py, 9) === 0 ? -0.8 : 0)));
  boards(it, DUST, { t: 3, joints: 44 });
}

/** The colours of each house: its walls, by day and in each look, and the rug that goes with them. */
const HOUSE = {
  library: { cosy: { wall: ['#1f4a4a', '#2a5c58', '#376e66', '#458075', '#5a9686', '#78ae98'], figure: 'leaf' }, bright: { wall: ['#8fa39a', '#afc0b2', '#cad8c8', '#dfe9da', '#eef4e9', '#ffffff'] }, grand: { wall: ['#17302e', '#1e3f3a', '#285048', '#336257', '#43786a', '#5d9484'], runner: R.red } },
  'art-museum': { cosy: { wall: ['#6e3f46', '#8f5650', '#b27562', '#cd9778', '#deb08c', '#efcfa8'], figure: 'dot' }, bright: { wall: ['#b9ad9f', '#d3c8b8', '#e7dfd0', '#f3ede0', '#fbf7ee', '#ffffff'] }, grand: { wall: ['#3a1026', '#561a30', '#73263a', '#8f3543', '#ab4a4f', '#c96a62'], runner: R.blue } },
  'music-hall': { cosy: { wall: ['#2f2450', '#43326a', '#584383', '#6d5599', '#866db0', '#a68ec8'], figure: 'dot' }, bright: { wall: ['#a29bb8', '#bcb5cf', '#d4cee2', '#e6e1ef', '#f3f0f8', '#ffffff'] }, grand: { wall: ['#0f1838', '#17234c', '#203062', '#2b3f78', '#3c5490', '#5872ac'], runner: R.plum } },
  'travel-museum': { cosy: { wall: ['#1d3a55', '#28506e', '#356787', '#4a80a0', '#669ab6', '#8bb8cc'], figure: 'dot' }, bright: { wall: ['#8aa5b0', '#abc3ca', '#c9dadd', '#dfeaeb', '#eff5f4', '#ffffff'] }, grand: { wall: ['#122a2c', '#1b3d3f', '#265154', '#35686a', '#4a8283', '#6aa09f'], runner: R.teal } },
};
const SHELLS = { cosy: cosyShell, bright: brightShell, grand: grandShell };

// ---- cosy ----------------------------------------------------------------------------------------------------------------

/** Curtains, and the sun on the floor. */
function cosyWindow(it, x, w, ramp, { h = 46, lean = 1 } = {}) { F.outlook(it, x, 100, w, h, { arch: 12, frame: R.wood, bars: [2, 3] }); F.drapes(it, x, 100, w, h + 14, ramp); F.sunbeam(it, x + 2, 112, w - 4, 34, 0.15, lean); }
/** Somewhere to sit by it, with two cushions. */
function windowSeat(it, x, w, seat, one, other) { F.shadow(it, x + w / 2, FLOOR + 1, w / 2 + 1, 2); it.rect(x, FLOOR - 14, w, 14, (px, y) => (y < FLOOR - 12 ? R.wood[5] : mod(px - x, 15) < 1 ? R.wood[1] : R.wood[3])); it.rect(x + 2, FLOOR - 18, w - 4, 5, (px, y) => tone(seat, 4 - (y - FLOOR + 18) * 0.5)); for (const [cx, c] of [[x + 6, one], [x + w - 12, other]]) F.ball(it, cx, FLOOR - 21, 6, 5, c, 3.8); }
/** Small lights along the beam. */
function lights(it) { for (let x = 0; x < WIDE; x++) { const y = 88 + Math.round(Math.sin((mod(x, 48) / 48) * Math.PI) * 7); it.set(x, y, R.bark[0]); if (x % 8 === 4) { it.lit(() => it.rect(x - 1, y + 1, 2, 3, ['#ffe06a', '#ff9c8a', '#a5e0cf'][(x >> 3) % 3])); it.shine(x, y + 3, 9, 9, 0.4); } } }
const COSY = {
  library: {
    a(it, { covers }) {
      F.shelves(it, 6, 94, 72, FLOOR, [120, 145, 169, 193], R.wood, 5, { much: 0.86, free: (i) => covers.filter(([, y]) => y === [119, 144, 168, 192][i]).map(([x]) => [x - COVER / 2 - 1, x + COVER / 2 + 1]) });
      cosyWindow(it, 94, 34, R.red, { lean: -1 }); windowSeat(it, 88, 46, R.teal, R.gold, R.red);
      F.hangingLamp(it, 84, 97); rug(it, R.teal, R.gold); F.armchair(it, 24, FLOOR + 18, R.red); F.table(it, 50, FLOOR + 14, 13, 12, R.wood); F.cup(it, 47, FLOOR + 1);
    },
    b(it) { cosyWindow(it, 20, 40, R.gold); F.board(it, 78, 128, 56, 12); F.desk(it, 104, FLOOR + 8, R.wood); F.letter(it, 98, FLOOR - 14); F.deskLamp(it, 122, FLOOR - 14, R.leaf); rug(it, R.red, R.gold, { star: true }); F.chair(it, 72, FLOOR + 14, R.red, R.wood); F.plant(it, 14, FLOOR + 8, 20, { s: 7 }); },
    c(it) { F.board(it, 74, 119, 60, 21); F.board(it, 82, 148, 52, 34); F.standingLamp(it, 62, FLOOR + 8, 58, R.gold); rug(it, R.gold, R.red); F.armchair(it, 34, FLOOR + 14, R.teal); F.plant(it, 128, FLOOR + 10, 24, { s: 3, pot: R.teal }); F.globe(it, 100, FLOOR + 6, 9); },
    d(it) { cosyWindow(it, 66, 38, R.teal, { lean: -1 }); F.clock(it, 20, FLOOR + 4); rug(it, R.plum, R.gold, { star: true }); F.settee(it, 78, FLOOR + 12, R.leaf, R.wood); F.plant(it, 126, FLOOR + 9, 22, { s: 9, pot: R.red }); F.hangingLamp(it, 46, 99); },
  },
  'art-museum': {
    a(it, { spots }) { for (const [x, y] of spots.slice(0, 3)) F.pictureLamp(it, x, y - 22); rug(it, R.blue, R.gold, { star: true }); F.bench(it, 38, FLOOR + 14, 34, R.red); F.easel(it, 116, FLOOR + 12); it.shine(72, 128, 60, 44, 0.14); },
    b(it) { cosyWindow(it, 16, 46, R.cream, { h: 50 }); F.board(it, 82, 124, 52, 41); rug(it, R.brick, R.gold); F.paints(it, 116, FLOOR + 10); F.canvases(it, 30, FLOOR + 8); F.easel(it, 78, FLOOR + 6, 1); F.hangingLamp(it, 72, 98); },
    c(it) { F.board(it, 58, 126, 62, 55); F.pedestal(it, 28, FLOOR + 10, 'egg', R.wood); F.pictureLamp(it, 28, 118); rug(it, R.teal, R.gold); F.settee(it, 80, FLOOR + 10, R.gold, R.wood); F.plant(it, 126, FLOOR + 12, 24, { s: 6, pot: R.blue }); F.hangingLamp(it, 90, 98); },
    d(it) { F.shelves(it, 86, 116, 50, FLOOR, [139, 164, 193], R.wood, 66, { much: 0.9 }); F.standingLamp(it, 64, FLOOR + 8, 58, R.rose); rug(it, R.plum, R.gold, { star: true }); F.armchair(it, 36, FLOOR + 14, R.blue); F.plant(it, 14, FLOOR + 6, 20, { s: 2, pot: R.gold }); },
  },
  'music-hall': {
    a(it) { lights(it); rug(it, R.plum, R.gold, { star: true }); F.cello(it, 12, FLOOR + 6); F.piano(it, 112, FLOOR + 14, R.wood); for (const x of [94, 129]) { it.rect(x, FLOOR - 31, 3, 6, R.cream[4]); it.lit(() => it.rect(x + 1, FLOOR - 34, 1, 3, '#ffc24a')); it.rect(x - 1, FLOOR - 25, 5, 1, R.gold[4]); it.shine(x + 1, FLOOR - 31, 16, 16, 0.4); } it.shine(72, 124, 66, 46, 0.14); },
    b(it) { lights(it); cosyWindow(it, 20, 40, R.plum); F.board(it, 84, 128, 48, 72); rug(it, R.rose, R.gold); F.musicStand(it, 86, FLOOR + 6); F.chair(it, 106, FLOOR + 10, R.rose, R.wood); F.guitar(it, 132, FLOOR + 6, R.gold); F.plant(it, 14, FLOOR + 8, 18, { s: 5 }); },
    c(it) { lights(it); F.gramophone(it, 34, FLOOR + 4); F.board(it, 80, 124, 54, 83); rug(it, R.teal, R.gold, { star: true }); F.records(it, 62, FLOOR + 6); F.standingLamp(it, 88, FLOOR + 6, 56, R.red); F.armchair(it, 116, FLOOR + 14, R.gold); },
    d(it) { lights(it); F.board(it, 74, 126, 58, 94); rug(it, R.red, R.gold); F.drums(it, 34, FLOOR + 10); F.settee(it, 104, FLOOR + 8, R.plum, R.wood); F.hangingLamp(it, 60, 104); },
  },
  'travel-museum': {
    a(it, { map }) { mapFrame(it, map, R.wood); F.hangingLamp(it, 62, 90); it.shine(62, 126, 60, 44, 0.1); F.board(it, 114, 128, 28, 17); rug(it, R.red, R.gold, { star: true }); F.cases(it, 26, FLOOR + 10, [[34, 14, R.brick], [26, 11, R.teal, -2], [16, 8, R.gold, 3]]); F.globe(it, 120, FLOOR + 10); },
    b(it) { cosyWindow(it, 22, 44, R.red, { h: 48 }); F.board(it, 88, 126, 46, 102); rug(it, R.blue, R.gold); F.spyglass(it, 92, FLOOR + 8); F.cases(it, 124, FLOOR + 8, [[30, 13, R.moss], [22, 10, R.red, 2]]); F.hangingLamp(it, 78, 98); },
    c(it) { F.rack(it, 26, FLOOR + 4); it.rect(72, 133, 48, 3, (x, y) => tone(R.wood, 4.8 - (y - 133) * 1.1)); it.dim(73, 136, 46, 2, 0.24); F.ship(it, 96, 132); rug(it, R.gold, R.blue, { star: true }); F.bench(it, 90, FLOOR + 6, 40, R.teal); F.plant(it, 128, FLOOR + 10, 22, { s: 1, pot: R.red }); F.hangingLamp(it, 60, 100); },
    d(it) { F.shelves(it, 84, 114, 52, FLOOR, [138, 163, 193], R.wood, 118, { much: 0.94 }); F.standingLamp(it, 62, FLOOR + 8, 58, R.teal); rug(it, R.teal, R.gold); F.armchair(it, 34, FLOOR + 14, R.brick); F.globe(it, 74, FLOOR + 4, 9, R.thatch, R.teal); },
  },
};
/** What a map hangs in; the map itself is put there with its cards. */
function mapFrame(it, [x, y, w, h], ramp, thick = 3) {
  it.dim(x - thick + 2, y - thick + 3, w + thick * 2, h + thick * 2, 0.4);
  it.wall(() => it.rect(x - thick, y - thick, w + thick * 2, h + thick * 2, (px, py) => tone(ramp, px < x || py < y ? 4.4 - (thick > 4 && mod(px + py, 6) === 0 ? -0.6 : 0) : 2 + (thick > 4 && mod(px + py, 6) === 0 ? 0.6 : 0))));
}

// ---- open to the garden ---------------------------------------------------------------------------------------------------

const PALE = ['#8f7f74', '#b3a190', '#d5c6b1', '#ebe0cd', '#f8f1e3', '#ffffff'];
/** Along the whole wall and only as high as somebody small: with a pot at each end of it. */
function lowCase(it, { boards: free }, s) {
  F.shelves(it, 4, 150, 136, FLOOR, [172, 193], PALE, s, { much: 0.9, back: 1, free: (i) => [[free[i][0] - 1, free[i][1] + 1]] });
  it.lamps.push(...[30, 72, 114].map((x) => [x, 174, 30, 20, '#fff0c8']));
  for (const [x, c] of [[11, R.brick], [129, R.teal]]) { it.rect(x - 3, 140, 7, 6, (px) => tone(c, 3.8 - (px - x) * 0.3)); F.tuft(it, x + 0.5, 138); }
}
const BRIGHT = {
  library: {
    a(it, wall) { for (const x of [12, 82]) F.outlook(it, x, 70, 50, 70, { arch: 20, bars: [3, 4], thick: 3 }); lowCase(it, wall, 61); F.patch(it, 18, 40); F.patch(it, 88, 40); F.hanging(it, 72, 82, 4); for (const x of [37, 107]) F.paperLamp(it, x, 66, 6.6); rug(it, R.teal, R.cream); F.armchair(it, 124, FLOOR + 18, R.gold); },
    b(it, wall) { for (const x of [12, 82]) F.outlook(it, x, 70, 50, 70, { arch: 20, bars: [3, 4], thick: 3 }); lowCase(it, wall, 74); F.patch(it, 18, 40); F.patch(it, 88, 40); F.hanging(it, 72, 80, 9); for (const x of [37, 107]) F.paperLamp(it, x, 66, 6.6); rug(it, R.rose, R.cream, { star: true }); F.tub(it, 24, FLOOR + 14, 3); },
    c(it) { F.outlook(it, 20, 66, 104, 118, { arch: 40, bars: [6, 5], thick: 3 }); F.patch(it, 26, 88); rug(it, R.gold, R.cream); F.settee(it, 72, FLOOR + 6, R.teal, R.wood); F.tub(it, 22, FLOOR + 10, 5); F.tub(it, 121, FLOOR + 10, 8); F.paperLamp(it, 12, 72); F.paperLamp(it, 132, 78); },
    d(it) { F.outlook(it, 16, 74, 48, 80, { arch: 20, bars: [3, 4], thick: 3 }); F.shelves(it, 86, 96, 50, FLOOR, [119, 144, 169, 193], PALE, 88, { much: 0.88, back: 1 }); F.patch(it, 20, 40); rug(it, R.leaf, R.cream, { star: true }); F.desk(it, 42, FLOOR + 6, PALE); F.letter(it, 36, FLOOR - 16); F.chair(it, 66, FLOOR + 12, R.leaf, R.wood); F.hanging(it, 76, 86, 12); F.paperLamp(it, 110, 72); },
  },
  'art-museum': {
    a(it) { skylight(it, [4, 52, 100]); F.patch(it, 10, 34); F.patch(it, 84, 34); rug(it, R.cream, R.gold); F.canvases(it, 26, FLOOR + 6); F.bench(it, 112, FLOOR + 12, 38, R.wood, R.iron); it.lamps.push([72, 60, 70, 80, '#fff0c8']); },
    b(it) { skylight(it, [4, 52, 100]); F.patch(it, 10, 34); F.patch(it, 84, 34); rug(it, R.blue, R.cream, { star: true }); F.paints(it, 118, FLOOR + 10); F.plant(it, 20, FLOOR + 10, 20, { pot: R.cream, s: 3 }); it.lamps.push([72, 60, 70, 80, '#fff0c8']); },
    c(it) { skylight(it, [4, 100]); F.outlook(it, 32, 72, 80, 112, { arch: 34, bars: [4, 5], thick: 3 }); F.patch(it, 34, 74); rug(it, R.teal, R.cream); F.tub(it, 23, FLOOR + 8, 2); F.tub(it, 120, FLOOR + 8, 6); F.bench(it, 72, FLOOR + 4, 46, R.wood, R.iron); it.lamps.push([16, 80, 40, 60, '#fff0c8'], [128, 80, 40, 60, '#fff0c8']); },
    d(it) { skylight(it, [4, 52, 100]); F.patch(it, 10, 34); F.patch(it, 84, 34); rug(it, R.gold, R.cream, { star: true }); F.statue(it, 26, FLOOR + 6); F.pedestal(it, 62, FLOOR + 6, 'jug'); F.pedestal(it, 98, FLOOR + 6, 'stone'); F.plant(it, 126, FLOOR + 12, 24, { pot: R.teal, s: 5 }); it.lamps.push([72, 60, 70, 80, '#fff0c8']); },
  },
  'music-hall': {
    a(it) { glass(it); rug(it, R.plum, R.cream); F.piano(it, 108, FLOOR + 12, R.cream, { upright: false }); F.plant(it, 19, FLOOR + 10, 30, { pot: R.teal, s: 8 }); F.plant(it, 46, FLOOR + 3, 20, { pot: R.cream, s: 5 }); },
    b(it) { glass(it); rug(it, R.rose, R.cream, { star: true }); F.harp(it, 114, FLOOR + 14); F.chair(it, 30, FLOOR + 8, R.plum, R.wood); F.chair(it, 48, FLOOR + 10, R.plum, R.wood);  },
    c(it) { glass(it); rug(it, R.teal, R.cream); F.cello(it, 104, FLOOR + 8); F.musicStand(it, 84, FLOOR + 4); F.chair(it, 126, FLOOR + 8, R.rose, R.wood); F.tub(it, 23, FLOOR + 10, 4); F.plant(it, 54, FLOOR + 5, 20, { pot: R.rose, s: 7 }); },
    d(it) { glass(it); rug(it, R.gold, R.cream, { star: true }); F.settee(it, 72, FLOOR + 4, R.plum, R.wood); F.tub(it, 23, FLOOR + 10, 7); F.guitar(it, 126, FLOOR + 8, R.gold); },
  },
  'travel-museum': {
    a(it, wall) { postWall(it, wall); F.patch(it, 12, 34); rug(it, R.blue, R.cream, { star: true }); F.balloon(it, 30, 92, R.red); F.cases(it, 118, FLOOR + 10, [[34, 13, R.teal], [24, 10, R.rose, -3]]); F.plant(it, 21, FLOOR + 10, 26, { pot: R.gold, s: 12 }); },
    b(it, wall) { postWall(it, wall); F.patch(it, 12, 34); rug(it, R.teal, R.cream); F.spyglass(it, 28, FLOOR + 10); F.globe(it, 122, FLOOR + 15); },
    c(it) { for (const x of [12, 82]) F.outlook(it, x, 72, 50, 108, { arch: 22, bars: [3, 5], thick: 3 }); F.patch(it, 18, 40); F.patch(it, 88, 40); rug(it, R.gold, R.cream, { star: true }); F.spyglass(it, 40, FLOOR + 8); F.tub(it, 72, FLOOR + 2, 9); F.bench(it, 112, FLOOR + 6, 40, R.teal); F.paperLamp(it, 72, 74); },
    d(it) { F.outlook(it, 66, 72, 62, 106, { arch: 26, bars: [3, 5], thick: 3 }); F.patch(it, 70, 52); F.balloon(it, 96, 96, R.teal); rug(it, R.red, R.cream); F.rack(it, 24, FLOOR + 4); F.settee(it, 100, FLOOR + 8, R.blue, R.wood); F.paperLamp(it, 40, 74); },
  },
};
/** A wall of glass, with lamps of paper between the panes. */
function glass(it) { for (const x of [6, 54, 102]) F.outlook(it, x, 78, 36, 104, { arch: 16, bars: [2, 5], frame: R.cream }); for (const x of [8, 56, 104]) F.patch(it, x, 28); for (const x of [24, 72, 120]) F.paperLamp(it, x, 65, 6.6); for (const [x, s] of [[47, 6], [96, 9]]) F.hanging(it, x, 73, s); }
/** A window, a map beside it, and under that a line for cards. */
function postWall(it, { map, line }) {
  F.outlook(it, 8, 76, 42, 104, { arch: 18, bars: [2, 5], thick: 3 });
  mapFrame(it, map, R.cream, 2);
  const [from, to] = [line[0][0] - 2, line.at(-1)[0] + 19];
  it.wall(() => { for (let x = from; x < to; x++) it.set(x, 152 + Math.round(Math.sin(((x - from) / (to - from)) * Math.PI) * 2.4), R.iron[4]); });
  for (const x of [82, 122]) F.paperLamp(it, x, 66, 6.6);
  it.lamps.push([97, 158, 46, 24, '#fff0c8']);
}

// ---- like a palace ----------------------------------------------------------------------------------------------------------

const DARK = ['#24161f', '#3a2228', '#54322f', '#744936', '#97663f', '#c0905a'];
/** Two rows of cases over each other with a walk between them, and over that windows to the sky. [free]: the boards that are to have books. */
function stacks(it, s, free) {
  const on = (left, rows) => (i) => (free ? free.filter(([x, , y]) => x === left + 3 && y === rows[i] - 1).map(([x0, x1]) => [x0 - 2, x1 + 2]) : []);
  [3, 77].forEach((left, n) => {
    F.outlook(it, left + 11, 22, 42, 54, { arch: 21, bars: [3, 4], frame: R.cream, thick: 3 });
    F.shelves(it, left, 90, 64, 140, [114, 137], DARK, s + n * 10, { much: 0.92, free: on(left, [114, 137]) });
    F.shelves(it, left, 150, 64, FLOOR, [172, 193], DARK, s + n * 10 + 20, { much: 0.92, crown: false, free: on(left, [172, 193]) });
  });
  it.wall(() => it.rect(0, 140, WIDE, 5, (x, y) => tone(DARK, 4.6 - (y - 140) * 0.7))); it.dim(0, 145, WIDE, 4, 0.45);
  it.lamps.push(...[35, 109].map((x) => [x, 172, 40, 30, '#ffd9a0']));
  it.last((over) => { over.rect(0, 129, WIDE, 1, R.gold[4]); for (let x = 3; x < WIDE; x += 12) over.rect(x, 130, 1, 10, R.gold[2]); });
  pillar(it, 72); F.sconce(it, 72, 93); for (const x of [35, 109]) F.chandelier(it, x, 66);
}
/** To go along the cases on. */
function libraryLadder(it, x) { for (const dx of [0, 11]) it.way([[x + dx + 6, 146], [x + dx, FLOOR + 10]], 2, () => R.wood[4]); for (let k = 0; k < 10; k++) it.rect(x + 6 - k * 0.7, 152 + k * 6, 11, 1, R.wood[5]); }
/** As high as the room, with curtains that reach the floor. */
function highWindow(it, ramp, { x = 46, w = 52 } = {}) { F.outlook(it, x, 28, w, 136, { arch: 26, bars: [3, 8], thick: 3 }); F.drapes(it, x, 34, w, 152, ramp, { wide: 13 }); it.fill(x - 14, 26, x + w + 13, 46, (px, py) => py < 34 + Math.abs(Math.sin(((px - x) / 14) * Math.PI)) * 9, (px, py) => tone(ramp, 3 + Math.cos(px * 1.1) - (py - 26) * 0.03)); it.rect(x - 15, 25, w + 30, 2, R.gold[4]); F.sunbeam(it, x + 4, 60, w - 8, 104, 0.14); }
function mapLamp(it, x, y, w) { for (const dx of [-w / 3, w / 3]) it.way([[x + dx, y + 6], [x + dx, y]], 1.4, R.gold[2]); it.rect(x - w / 2, y - 2, w, 3, (px, py) => R.gold[4 - (py - y + 2)]); it.shine(x, y + 44, 74, 56, 0.26); }
const GRAND = {
  library: {
    a(it, { boards: free }) { stacks(it, 21, free); libraryLadder(it, 121); runner(it, R.red); F.globe(it, 60, FLOOR + 12, 12, R.thatch, R.teal); },
    b(it, { boards: free }) { stacks(it, 35, free); runner(it, R.red); F.chair(it, 53, FLOOR + 12, R.teal); F.table(it, 70, FLOOR + 12, 13, 12, R.wood); F.cup(it, 67, FLOOR - 1); F.pedestal(it, 131, FLOOR + 10, 'egg'); },
    c(it, { boards: free }) { stacks(it, 49, free); libraryLadder(it, 47); runner(it, R.red); F.pedestal(it, 131, FLOOR + 10, 'stone'); },
    d(it) { stacks(it, 63); runner(it, R.red); F.settee(it, 72, FLOOR + 10, R.red); F.globe(it, 20, FLOOR + 10, 10, R.leaf, R.blue); },
    e(it) { for (const x of [3, 107]) F.shelves(it, x, 90, 34, FLOOR, [114, 140, 167, 193], DARK, 77 + x, { much: 0.94 }); highWindow(it, R.red); F.sconce(it, 19, 72, { far: 19 }); F.sconce(it, 124, 72, { far: 19 }); runner(it, R.red); F.desk(it, 72, FLOOR + 8, R.brick); F.letter(it, 64, FLOOR - 14); F.deskLamp(it, 88, FLOOR - 14, R.leaf); },
  },
  'art-museum': {
    a(it, wall) { gallery(it, wall); F.ropes(it, [6, 45, 84], FLOOR + 6); F.settee(it, 115, FLOOR + 10, R.red); },
    b(it, wall) { gallery(it, wall); F.settee(it, 72, FLOOR + 10, R.blue); F.plant(it, 18, FLOOR + 10, 26, { pot: R.gold, s: 4 }); F.plant(it, 126, FLOOR + 10, 26, { pot: R.gold, s: 7 }); },
    c(it, wall) { gallery(it, wall); F.canvases(it, 24, FLOOR + 8); F.ropes(it, [48, 93, 138], FLOOR + 6); },
    d(it) { for (const x of [15, 128]) F.sconce(it, x, 92, { far: 16 }); highWindow(it, R.gold); runner(it, R.blue); F.settee(it, 72, FLOOR + 10, R.red); },
    e(it) { for (const x of [48, 96]) pillar(it, x); for (const [x, what] of [[24, 'egg'], [120, 'stone']]) { F.pictureLamp(it, x, 104, { hung: true, w: 17 }); F.pedestal(it, x, FLOOR + 6, what); } F.pictureLamp(it, 72, 98, { hung: true, w: 17 }); runner(it, R.blue); F.statue(it, 72, FLOOR + 6); F.chandelier(it, 72, 68); },
  },
  'music-hall': {
    a(it) { it.wall(() => stage(it)); runner(it, R.plum); F.piano(it, 98, FLOOR + 2, R.iron, { upright: false }); F.harp(it, 46, FLOOR + 2); for (const x of [6, 137]) F.sconce(it, x, 120, { two: false, far: 7 }); },
    b(it, wall) { concert(it, wall); for (const x of [12, 36, 60, 84, 108, 132]) F.chair(it, x, FLOOR + 9, R.red); },
    c(it, wall) { concert(it, wall); for (const x of [12, 36, 60]) F.chair(it, x, FLOOR + 9, R.red); F.drums(it, 114, FLOOR + 9); },
    d(it) { for (const x of [15, 128]) F.sconce(it, x, 92, { far: 16 }); highWindow(it, R.plum); runner(it, R.plum); F.settee(it, 72, FLOOR + 10, R.gold); F.cello(it, 18, FLOOR + 8); F.musicStand(it, 124, FLOOR + 8); },
    e(it) { for (const x of [30, 114]) pillar(it, x); F.chandelier(it, 72, 72); runner(it, R.plum); F.gramophone(it, 72, FLOOR + 6); F.plant(it, 18, FLOOR + 10, 26, { pot: R.gold, s: 9 }); F.plant(it, 126, FLOOR + 10, 26, { pot: R.gold, s: 2 }); },
  },
  'travel-museum': {
    a(it, { map }) { mapFrame(it, map, R.gold, 5); mapLamp(it, 72, 63, 46); runner(it, R.teal); F.spyglass(it, 28, FLOOR + 14); F.globe(it, 116, FLOOR + 14, 13, R.thatch, R.teal); },
    b(it, { map }) { mapFrame(it, map, R.gold, 5); mapLamp(it, 72, 63, 46); runner(it, R.teal); F.desk(it, 112, FLOOR + 8, R.brick); F.letter(it, 104, FLOOR - 14); F.deskLamp(it, 128, FLOOR - 14, R.leaf); F.cases(it, 26, FLOOR + 11, [[34, 14, R.brick], [26, 11, R.gold, 2]]); },
    c(it, { map }) { mapFrame(it, map, R.gold, 5); mapLamp(it, 72, 63, 46); runner(it, R.teal); F.settee(it, 104, FLOOR + 11, R.teal); F.globe(it, 24, FLOOR + 13, 12, R.leaf, R.blue); },
    d(it) { for (const x of [15, 128]) F.sconce(it, x, 92, { far: 16 }); highWindow(it, R.teal); runner(it, R.teal); F.spyglass(it, 40, FLOOR + 12); F.cases(it, 112, FLOOR + 11, [[36, 14, R.moss], [28, 11, R.brick, -3], [18, 8, R.gold, 2]]); },
    e(it) { for (const x of [48, 96]) pillar(it, x); F.board(it, 4, 112, 38, 131, DARK); F.board(it, 102, 112, 38, 143, DARK); F.board(it, 102, 146, 38, 163, DARK); F.chandelier(it, 72, 72); runner(it, R.teal); F.balloon(it, 72, 112, R.red); F.table(it, 23, FLOOR + 10, 38, 18, R.brick); F.ship(it, 23, FLOOR - 9); F.chair(it, 118, FLOOR + 8, R.teal); },
  },
};
/** Three columns of paintings under their lamps, with gold between them. */
function gallery(it, { spots }) {
  for (const x of [49, 95]) goldBar(it, x);
  for (const [x, y] of [spots[0], spots[2], spots[4]]) { F.pictureLamp(it, x, y - 26, { hung: true, w: 17 }); it.shine(x, y + 40, 26, 34, 0.24, '#ffd9a0'); }
  runner(it, R.blue);
}
function concert(it) {
  goldBar(it, 72); for (const x of [38, 106]) F.pictureLamp(it, x, 64, { hung: true, w: 25 });
  for (const x of [38, 106]) it.shine(x, 118, 38, 46, 0.22, '#ffd9a0'); runner(it, R.plum);
}
/** An arch with a curtain, and boards before it. */
function stage(it) {
  const [cx, w, y0] = [72, 108, 40]; const [r, h] = [w / 2, 30];
  const arch = (o) => (x, y) => y > y0 - o && Math.abs(x + 0.5 - cx) < r + o && (y > y0 + h || ((x + 0.5 - cx) / (r + o)) ** 2 + ((y - y0 - h) / (h + o)) ** 2 < 1);
  it.fill(cx - 62, y0 - 6, cx + 62, FLOOR + 3, arch(5), (x, y) => tone(R.gold, 3.4 - (x - cx) * 0.02 + (mod(Math.floor(Math.atan2(y - y0 - h, x - cx) * 14), 2) && y < y0 + h ? 0.9 : 0)));
  it.fill(cx - 58, y0, cx + 58, FLOOR + 1, arch(0), (x, y) => tone(R.plum, 1 + (1 - Math.hypot((x - cx) / 62, (y - y0 - 70) / 100)) * 1.6));
  it.shine(cx, 118, 60, 92, 0.26, '#ffd9a0');
  const long = FLOOR - y0;
  for (const d of [-1, 1]) for (let k = 0; k < 21; k++) { const x = d < 0 ? cx - r + k : cx + r - 1 - k; for (let y = y0; y < FLOOR + 1; y++) if (arch(0)(x, y) && k < 20 - Math.max(0, Math.sin(((y - y0) / long) * Math.PI) * 9)) it.set(x, y, tone(R.red, 2.6 + Math.cos(k * 1.35) * 1.2 - (y - y0) * 0.004)); }
  it.fill(cx - 58, y0, cx + 58, y0 + 24, (x, y) => arch(0)(x, y) && y < y0 + 20 - Math.abs(Math.sin(((x - cx) / 18) * Math.PI)) * 6, (x) => tone(R.red, 3 + Math.cos(x * 1.1)));
  it.rect(cx - 60, FLOOR, 120, 9, (x, y) => (y < FLOOR + 2 ? R.gold[4] : y === FLOOR + 8 ? R.wood[0] : planks(R.wood, { w: 9, t: 3 })(x, y)));
}

// ---- up the ladder ------------------------------------------------------------------------------------------------------------

/** Up to a hatch in the ceiling. */
function ladderUp(it) {
  it.rect(LADDER - 14, 0, 28, 14, (x, y) => (x < LADDER - 12 || x > LADDER + 11 ? R.gold[3] : tone(['#1c1018', '#2c1820', '#3c2426'], y / 7)));
  for (const x of [LADDER - 9, LADDER + 7]) it.rect(x, 2, 3, FLOOR + 8, (px) => R.wood[px === x ? 5 : px === x + 1 ? 4 : 2]);
  for (let y = 12; y < FLOOR + 6; y += 9) it.rect(LADDER - 6, y, 13, 2, (px, py) => R.wood[py === y ? 5 : 2]);
  F.shadow(it, LADDER, FLOOR + 10, 14, 2.4);
}
/** What has been put away up there. */
const JUNK = {
  a(it) { F.canvases(it, 30, FLOOR + 6); F.cases(it, 76, FLOOR + 8, [[36, 15, R.bark], [28, 11, R.moss, 3]]); F.gramophone(it, 116, FLOOR + 4); },
  b(it) { F.clock(it, 26, FLOOR + 4, R.bark); sheeted(it); F.globe(it, 118, FLOOR + 6, 9, R.thatch, R.moss); },
  c(it) { F.records(it, 24, FLOOR + 6); F.drums(it, 60, FLOOR + 10, R.brick); F.rack(it, 104, FLOOR + 4); },
};
/** An armchair under a sheet. */
function sheeted(it) { F.shadow(it, 76, FLOOR + 10, 24); F.own(it, 76, FLOOR + 10, 60, 52, (b, cx, f) => b.fill(cx - 22, f - 36, cx + 22, f, (x, y) => Math.abs(x + 0.5 - cx) < 13 + Math.max(0, (y - f + 24) / 24) * 8 + (y > f - 3 ? Math.sin(x * 0.9) * 1.2 : 0) && (y > f - 28 || Math.hypot((x + 0.5 - cx) / 13, (y - f + 28) / 8) < 1), (x, y) => tone(R.stone, 4 - (x - cx) * 0.05 + (mod(x + Math.floor((y - f) * 0.3) * (x < cx ? 1 : -1), 9) < 2 ? -0.8 : 0) - (y > f - 4 ? 0.6 : 0)))); }
/** Round, under the roof. */
function porthole(it, x, y) {
  it.disc(x, y, 17, 17, (px, py) => tone(R.bark, 3.6 - (px - x + py - y) * 0.05));
  for (let py = y - 14; py <= y + 14; py++) for (let px = x - 14; px <= x + 14; px++) if (Math.hypot(px + 0.5 - x, py + 0.5 - y) < 13.4) it.hole(px, py);
  it.fill(x - 1, y - 14, x, y + 13, (px, py) => Math.hypot(px + 0.5 - x, py + 0.5 - y) < 13.6, R.bark[3]); it.fill(x - 14, y - 1, x + 13, y, (px, py) => Math.hypot(px + 0.5 - x, py + 0.5 - y) < 13.6, R.bark[3]);
  it.sunny(() => it.poly([[x - 12, y + 13], [x + 12, y + 13], [x + 44, FLOOR + 40], [x + 14, FLOOR + 40]], (px, py) => (py > y + 17 ? mix(it.get(px, py), '#fff3c4', py > FLOOR ? 0.26 : 0.16) : null)));
}
const ATTIC = {
  wall(it) { F.hangingLamp(it, 72, 67, R.stone); it.lamps.push([20, 110, 40, 50, '#ffe3a3'], [124, 110, 40, 50, '#ffe3a3']); rug(it, R.moss, R.thatch); },
  shelves(it) {
    for (const left of [3, 77]) for (const y of [114, 137, 172, 193]) { F.trinkets(it, left + 43, left + 61, y - 1, left + y, { much: 0.8, high: 14 }); it.rect(left, y, 64, 3, (x, py) => tone(R.bark, 4.6 - (py - y))); it.dim(left, y + 3, 64, 2, 0.3); }
    for (const x of [3, 64, 77, 138]) it.rect(x, 90, 3, FLOOR - 88, (px) => tone(R.bark, 4 - (px - x)));
    F.hangingLamp(it, 72, 67, R.stone); it.lamps.push([20, 110, 40, 50, '#ffe3a3'], [124, 110, 40, 50, '#ffe3a3']); rug(it, R.moss, R.thatch);
  },
  ladder(it) {
    porthole(it, 104, 100); rug(it, R.moss, R.thatch);
    it.rect(LADDER - 17, FLOOR + 1, 34, 11, (x, y) => (x < LADDER - 15 || x > LADDER + 14 || y < FLOOR + 3 || y > FLOOR + 9 ? tone(R.wood, 3.6) : tone(['#4a2a28', '#5e3a2e', '#7a5038'], (y - FLOOR - 3) / 3)));
    for (const x of [LADDER - 9, LADDER + 7]) it.rect(x, FLOOR - 26, 3, 35, (px) => R.wood[px === x ? 5 : px === x + 1 ? 4 : 2]); for (let y = FLOOR - 22; y < FLOOR + 6; y += 9) it.rect(LADDER - 6, y, 13, 2, (px, py) => R.wood[py === y ? 5 : 2]);
    it.shine(LADDER, FLOOR + 2, 34, 26, 0.34); F.cases(it, 112, FLOOR + 8, [[36, 14, R.brick], [26, 11, R.teal, -3]]);
  },
  a(it) { JUNK.a(it); porthole(it, 72, 98); rug(it, R.moss, R.thatch); },
  b(it) { F.hangingLamp(it, 98, 78, R.stone); rug(it, R.moss, R.thatch); JUNK.b(it); },
  c(it) { rug(it, R.moss, R.thatch); JUNK.c(it); F.hangingLamp(it, 60, 80, R.stone); },
};

/** The column of a part that has least before its wall and floor, which are [plain], and none of its [works]: near an edge, if there is one. */
function bareOf(it, plain, works) {
  const free = Array.from({ length: WIDE }, (_, i) => (i % 2 ? WIDE - 1 - (i >> 1) : i >> 1)).filter((x) => works.every(([from, , to]) => x < from || x >= to));
  const other = (x) => { let n = 0; for (let y = it.cut; y < TALL; y++) if (it.cells[y * WIDE + x] !== plain.cells[y * WIDE + x]) n++; return n; };
  return free.map((x) => [other(x), x]).reduce((a, b) => (b[0] < a[0] ? b : a))[1];
}
/** All the parts there are in one look of the rooms, { name: board }; and what is put on shelves where no book is yet. */
function rooms(look) {
  const all = {};
  const { cut } = LOOKS[look];
  const part = (name, shell, draw, house, wall) => {
    const [it, plain] = [new Room(cut), new Room(cut)];
    for (const one of [it, plain]) one.wall(() => shell(one));
    draw(it, wall);
    const works = wall ? largest(look, house, wall) : [];
    for (const place of works) if (!it.free(place)) throw new Error(`something stands where a work goes, in ${look} ${name}: ${place}`);
    it.bare = bareOf(it, plain, works);
    all[name] = it;
    if (it.over) all[`${name} over`] = it.over;
  };
  if (look === 'attic') for (const [name, draw] of Object.entries(ATTIC)) part(name, atticShell, draw);
  else for (const house of HOUSES) {
    const { works, more } = WALLS[look][house];
    const draws = { cosy: COSY, bright: BRIGHT, grand: GRAND }[look][house];
    for (const kind of [...Object.keys(works), ...more]) part(`${house} ${kind}`, (it) => SHELLS[look](it, HOUSE[house][look]), draws[kind], house, works[kind]);
    if (look === 'grand') part(`${house} ladder`, (it) => grandShell(it, HOUSE[house].grand), (it) => { runner(it, HOUSE[house].grand.runner); ladderUp(it); F.sconce(it, 96, 100); F.plant(it, 112, FLOOR + 10, 30, { pot: R.gold, s: 3 }); });
  }
  F.THINGS.forEach(([wide, draw], i) => { const it = new Room(0); draw(it, wide >> 1, 20); it.foot = [wide >> 1, 20]; all[`thing ${i}`] = it; });
  return all;
}

module.exports = { rooms };
