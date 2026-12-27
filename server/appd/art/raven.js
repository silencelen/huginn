'use strict';
/**
 * Huginn: an old raven with a ruffled beard and a bag. It brings a server its very first egg, in a red cloth, and in some evenings
 * it comes to a roof, with a lantern. It heads to the left. Its foot is where it stands, and in the air what its claws hold: the
 * knot of the cloth, or the ring of the lantern. The foot of the cloth is under the egg, and that of the lantern under it.
 */
const { R, mix, mod, tone, frames } = require('./kit');

const DARK = '#141a3c';
/** What has no colour of its own for the night is so much darker then, and no more: by the moon alone a bird as dark as this would be nowhere to be seen. */
function byNight(all, much = () => 0.3) {
  for (const a of all) a.cells.forEach((c, i) => { if (c && !a.dark.has(i)) a.dark.set(i, mix(c, DARK, much(c))); });
  return all;
}
/** What is not feathers is less dark, and the moon is on its upper edges. */
function moonlit(all) {
  for (const a of byNight(all, (c) => (JET.includes(c) ? 0.3 : 0.2))) {
    const open = (x, y) => !a.has(x, y);
    const edge = [];
    for (let y = 0; y < a.tall; y++) for (let x = 0; x < a.wide; x++) if (a.has(x, y) && ([1, 2, 3].every((n) => open(x, y - n)) || [1, 2, 3].every((n) => open(x - n, y)))) edge.push(y * a.wide + x);
    for (const i of edge) a.dark.set(i, mix(a.dark.get(i), '#b9c9ff', 0.4));
    // And its lantern on what is near that.
    a.colours(true).forEach((c, i) => { if (c) a.dark.set(i, c); });
    a.glows = [];
  }
  return all;
}

// ---- its feathers ------------------------------------------------------------------------------------------------------

const JET = ['#1b2038', '#262c50', '#353d6a', '#4a5588', '#6d7bb0', '#a3b0d8'];
const HORN = ['#3a3d52', '#565b75', '#7d839c', '#a9aec2'];
const LEG = ['#565b75', '#7d839c'];
const LEATHER = ['#4a2a1c', '#6e4128', '#935a34', '#b87a48', '#dba66c'];
/** Its board, and the pixel of that it stands on. */
const [WIDE, TALL] = [128, 104];
const [FX, FY] = [62, 78];

const put = (a, x, y, k) => a.set(x, y, tone(JET, k));
/** Small feathers one over the other, as a little more or less light. */
const scales = (x, y, w = 6, h = 4) => (mod(y, h) === h - 1 ? -0.55 : mod(x + (mod(Math.floor(y / h), 2) * w) / 2, w) === 0 ? -0.35 : 0.12);
/** An oval, [turn]ed by so many degrees. [k] says how light it is so far to the right and down of its middle, as parts of it. */
function oval(a, cx, cy, rx, ry, turn, k) {
  const [c, s] = [Math.cos((turn * Math.PI) / 180), Math.sin((turn * Math.PI) / 180)];
  const r = Math.max(rx, ry) + 1;
  const inside = (x, y) => { const [u, v] = [x + 0.5 - cx, y + 0.5 - cy]; return ((u * c + v * s) / rx) ** 2 + ((v * c - u * s) / ry) ** 2 <= 1; };
  a.fill(cx - r, cy - r, cx + r, cy + r, inside, (x, y) => tone(JET, k((x - cx) / rx, (y - cy) / ry, x, y)));
}
/** From one round end to another, each as thick as its r. [k] is told how far along, and how far from the middle. */
function limb(a, [x0, y0, r0], [x1, y1, r1], k) {
  const [dx, dy] = [x1 - x0, y1 - y0];
  const l2 = dx * dx + dy * dy;
  const r = Math.max(r0, r1) + 1;
  const on = (x, y) => { const u = Math.max(0, Math.min(1, ((x + 0.5 - x0) * dx + (y + 0.5 - y0) * dy) / l2)); return [u, x + 0.5 - x0 - dx * u, y + 0.5 - y0 - dy * u, r0 + (r1 - r0) * u]; };
  a.fill(Math.min(x0, x1) - r, Math.min(y0, y1) - r, Math.max(x0, x1) + r, Math.max(y0, y1) + r, (x, y) => { const [, p, q, wide] = on(x, y); return p * p + q * q <= wide * wide; },
    (x, y) => { const [u, , q, wide] = on(x, y); return tone(JET, k(u, q / wide, x, y)); });
}
/** One feather from here to there, [w] wide where it begins and round at its end, light along its middle, and a little bent. */
function plume(a, x0, y0, x1, y1, w, k, bent = 0) {
  const [dx, dy] = [x1 - x0, y1 - y0];
  const long = Math.hypot(dx, dy) || 1;
  for (let i = 0; i <= long * 2; i++) {
    const u = i / (long * 2);
    const half = (w / 2) * Math.sqrt(1 - (Math.max(0, u - 0.72) / 0.28) ** 2) + 0.2;
    const off = bent * Math.sin(u * Math.PI);
    const [cx, cy] = [x0 + dx * u - (dy / long) * off, y0 + dy * u + (dx / long) * off];
    for (let d = -half; d <= half; d += 0.5) put(a, cx - (dy / long) * d, cy + (dx / long) * d, k + (Math.abs(d) < 0.6 ? 0.55 : d > half - 1 ? -0.75 : 0) - u * 0.25);
  }
}

// ---- its face ----------------------------------------------------------------------------------------------------------

/**
 * Its head with the middle at ([hx], [hy]), [turn]ed down by so much: a beard, a heavy lid, and a brow with white in it. Its beak is
 * [open] by so many rows, and its tip so much lower with a [dip].
 */
function head(a, hx, hy, { open = 0, dip = 0, shut = false, turn = 0 } = {}) {
  const [c, s] = [Math.cos(turn), Math.sin(turn)];
  /** So far behind the middle of its head, and so far under that, as it holds it. */
  const on = (u, v) => [hx + u * c + v * s, hy - u * s + v * c];
  const under = (x, y) => (x - hx) * s + (y - hy) * c;
  // Its beard hangs from its throat, ruffled and grey at the ends.
  for (const [dx, l, k] of [[8, 9, 2.2], [5, 13, 2.7], [1, 16, 3.2], [-3, 14, 3.6], [-6, 9, 3.2]]) {
    plume(a, hx + dx, hy + 5, hx + dx - 3, hy + 6 + l, 4.2, k, 1.2);
    plume(a, hx + dx - 2, hy + 3 + l, hx + dx - 3, hy + 7 + l, 2.6, 4.7);
  }
  oval(a, hx, hy, 11, 10, 0, (u, v, x, y) => 2.9 - v * 1.3 - u * 0.4 + scales(x, y, 5) * 0.4);
  const [long, high, hook] = [20, 12, 3.4];
  const beak = (points, light) => a.poly(points.map(([u, v]) => on(u - 7, v + 1)), light);
  if (open) {
    beak([[0, high * 0.2], [-long * 0.62, high * 0.42 + dip * 0.6 + open], [-1, high * 0.62 + open * 0.5]], HORN[0]);
    beak([[0, 1], [-long * 0.4, high * 0.3 + open * 0.4], [0, high * 0.4]], '#b0485c');
  }
  beak([[1, -high * 0.5], [-long * 0.55, -high * 0.34 + dip * 0.4], [-long * 0.93, high * 0.05 + dip], [-long, high * 0.1 + hook + dip], [-long * 0.78, high * 0.22 + dip * 0.8], [1, high * 0.3]],
    (x, y) => tone(HORN, 2.8 - ((under(x, y) - 1 + high / 2) / high) * 2.2));
  if (!open) beak([[1, high * 0.28], [-long * 0.72, high * 0.24 + dip * 0.8], [0, high * 0.56]], HORN[0]);
  const [ex, ey] = on(-2, -1);
  if (shut) for (let i = -3; i <= 2; i++) a.set(...on(-2 + i, -1 + Math.round(Math.sqrt(1 - (i / 3.2) ** 2) * 1.1)), '#c9d2ec', '#c9d2ec');
  else {
    a.disc(ex, ey, 3.2, 3.2, '#f8f2e2', '#f8f2e2');
    a.disc(...on(-3, -0.4), 1.8, 2, '#1a1424', '#1a1424');
    a.set(...on(-4, -2), '#ffffff', '#ffffff');
    a.fill(ex - 4, ey - 4, ex + 4, ey + 4, (x, y) => (x - ex) ** 2 + (y - ey) ** 2 < 14 && under(x, y) <= -2, () => tone(JET, 1.8));
  }
  for (const [dx, dy, l, k] of [[3, -5, 11, 4.4], [1, -4, 10, 5], [4, -3, 9, 4.6]]) plume(a, ...on(-7, -3), ...on(-7 + l + dx * 0.4, -3 + dy * 1.15), 2.6, k, -1.4);
  a.rect(...on(0, 4), 3, 2, '#e58a9a');
}

// ---- what it has with it -----------------------------------------------------------------------------------------------

/** Its bag at ([x], [y]), on a strap that goes along [straps]. What it [holds] looks out of it. */
function bag(a, x, y, straps, { holds = null } = {}) {
  const c = (k) => tone(LEATHER, k);
  straps.forEach((points, n) => a.way(points, 2, c(3 - n)));
  if (holds) holds(a, x, y);
  a.fill(x - 8, y - 2, x + 9, y + 10, (px, py) => !((px === x - 8 || px === x + 9) && (py < y - 1 || py > y + 8)), (px, py) => c(2.6 - (py - y) * 0.12 - (px - x) * 0.03));
  a.fill(x - 8, y - 2, x + 9, y + 5, (px, py) => py < y + 3 + (Math.abs(px - x - 0.5) < 6 ? 2 : 0), (px, py) => c(py === y - 2 ? 4 : 3.2 - (px - x) * 0.04));
  a.rect(x - 1, y + 3, 4, 4, R.gold[3]);
  a.rect(x, y + 4, 2, 2, R.gold[5]);
}
/** What it brings somebody: it is rolled up, and its end looks out of the bag. In the air the bag is shut. */
function scroll(a, x, y) {
  a.poly([[x + 1, y - 8], [x + 6, y - 9.5], [x + 7, y + 2], [x + 2, y + 2]], (px) => tone(['#fff6dc', '#f1dfb4', '#d9bf8a'], (px - x - 1) / 2 - 0.5));
  a.rect(x + 2, y - 6, 5, 2, '#d2473f');
}
/** So many rows the lantern hangs down from its ring. By night its light goes so far on whoever has it, and is so strong: they stay blue. */
const HANGS = 16;
const SHINES = [34, 0.3];
/** Its lantern, with the ring at ([x], [y]). */
function light(a, x, y) {
  const [i, j] = [R.iron[1], R.iron[3]];
  a.way([[x - 2, y + 3], [x, y], [x + 2, y + 3]], 1, j);
  a.rect(x - 4, y + 4, 9, 2, i);
  a.rect(x - 3, y + 3, 7, 1, j);
  const flame = (of) => (px, py) => (px === x - 4 || px === x + 4 ? null : Math.hypot(px - x, py - y - 10.5) < 2.4 ? '#fffbe2' : py > y + 11 ? '#ffc65c' : of);
  a.fill(x - 4, y + 6, x + 4, y + 14, null, (px, py) => flame('#ffe08a')(px, py) || i, flame('#ffe594'));
  a.rect(x - 5, y + 15, 11, 2, i);
  a.glow(x, y + 10, ...SHINES);
}

// ---- in the air --------------------------------------------------------------------------------------------------------

/** At each beat: where the tip of its wing is from the shoulder, how far the feathers hang from that line, and how many rows lower its body is. */
const BEATS = [[26, -30, 15, 0], [33, -12, 17, -1], [31, 10, 14, -1], [20, 20, 10, 0], [31, 6, 14, 1], [32, -16, 16, 1]];
/** Wide open and still, as it glides. */
const GLIDES = [40, -7, 14, 0];
/** A wing from its shoulder at ([sx], [sy]) on, [long] of what a beat says: [n] feathers from the tip to the body, each a little shorter than the one before, and the arm over them. */
function wing(a, sx, sy, [tx, ty, deep], { long, n, light: lit }) {
  for (let f = 0; f < n; f++) {
    const u = f / (n - 1); const far = long * (1 - u * 0.85);
    const [bx, by] = [sx + tx * far, sy + ty * far];
    const l = deep * long * (0.72 + 0.5 * Math.sin((1 - u) * 1.9));
    const [ex, ey] = [bx + 5 + u * 3.5 + tx * 0.1, by + l * (ty < 0 ? 0.86 : 0.98)];
    for (let k = 0; k <= 18; k++) {
      const v = k / 18; const [x, y] = [bx + (ex - bx) * v, by + (ey - by) * v]; const w = 3.8 * (1 - v * 0.52);
      for (let d = -w / 2; d <= w / 2; d += 0.5) put(a, x + d, y, 2.8 + lit + (d > 0.8 ? -1.1 : 0) + (v < 0.28 ? 0.8 : 0) + (f % 2 ? 0.3 : 0) - v * 0.4);
    }
  }
  for (let k = 0; k <= 48; k++) { const v = k / 48; for (let d = -2; d <= 2; d++) put(a, sx + tx * long * v, sy + ty * long * v + d, 4 + lit - d * 0.6); }
}
/** At one [beat] of its wings, with its [lantern] or with nothing in its claws yet. Those stay where they are, whatever its body does. */
function flies(a, beat, lantern) {
  const [cx, cy] = [FX - 1, FY - 19 + beat[3]];
  const large = [beat[0] * 1.08, beat[1] * 1.04, beat[2] * 1.12];
  wing(a, cx - 12, cy - 5, large, { long: 0.94, n: 9, light: -1.3 });
  for (let f = -3; f <= 3; f++) plume(a, cx + 16, cy + 2 + f * 0.8, cx + 41 - Math.abs(f) * 1.5, cy + 4 + f * 2.6, 4, 1.7 - f * 0.2);
  if (lantern) light(a, FX, FY - 1);
  // Its legs go down to what it holds, and its toes round that.
  for (const [x, to, n] of [[cx + 6, FX + 2, 0], [cx - 3, FX - 2, 1]]) { a.way([[x, cy + 9], [to, FY - 3]], 2.4, LEG[n]); a.way([[to - 1, FY - 3], [to - 2, FY], [to, FY + 2]], 1, LEG[n]); a.way([[to + 1, FY - 3], [to + 2, FY], [to, FY + 2]], 1, LEG[n]); }
  oval(a, cx, cy, 23, 12.6, 0, (u, v, x, y) => 2.6 - v * 1.5 - u * 0.3 + scales(x, y) * 1.1);
  const [hx, hy] = [cx - 25, cy - 8];
  a.fill(hx - 2, hy - 4, hx + 14, hy + 13, (x, y) => y > hy - 6 && y < hy + 10 + (x - hx) * 0.2, (x, y) => tone(JET, 2.7 - ((y - hy) / 10) * 1.2 + scales(x, y, 5) * 0.7));
  head(a, hx, hy);
  bag(a, cx + 14, cy + 7, [[[cx - 12, cy - 9], [cx - 3, cy + 6], [cx + 10, cy + 7]]]);
  wing(a, cx - 7, cy, large, { long: 1.12, n: 10, light: 0 });
  oval(a, cx - 6, cy, 7, 5.6, 0, (_, v) => 3.6 - v * 1.2);
}

// ---- far off --------------------------------------------------------------------------------------------------------------

/** So much smaller it is on the far side of its round, and there is so much of the sky in its colours. */
const FAR = 0.36;
const HAZE = [0.3, '#a9d6ee', '#33447a'];
/** There it is at one [beat] of its wings, with its lantern: a light that goes along over the hills. */
function away(a, beat) {
  const sky = ([much, day, night], c) => [mix(c, day, much), mix(mix(c, DARK, 0.3), night, much)];
  const jet = (k) => sky(HAZE, tone(JET, k));
  const [cx, cy] = [20, 19 + Math.round(beat[3] / 2)];
  const [tx, ty, deep] = [beat[0] * 1.15 * FAR, beat[1] * 1.15 * FAR, Math.max(6, beat[2] * 1.3 * FAR)];
  const open = (x, y, long, k) => a.poly([[x, y], [x + tx * long, y + ty * long], [x + tx * long + 2.4, y + ty * long + deep * 0.8], [x + tx * long * 0.5 + 4.5, y + ty * long * 0.5 + deep * 1.25], [x + 7, y + 3]], ...jet(k));
  open(cx - 4, cy - 2, 0.94, 1.4);
  a.poly([[cx + 5, cy - 2], [cx + 15, cy - 1], [cx + 15.5, cy + 3], [cx + 6, cy + 3]], ...jet(1.4));
  a.disc(cx, cy, 8.4, 4.6, (x, y) => jet(2.8 - (y - cy) * 0.35)[0], (x, y) => jet(2.8 - (y - cy) * 0.35)[1]);
  a.poly([[cx - 12, cy], [cx - 7, cy], [cx - 6.5, cy + 5.4], [cx - 9.4, cy + 6.4]], ...jet(3.8));
  a.disc(cx - 9, cy - 2.6, 4.1, 3.7, (x, y) => jet(3 - (y - cy + 2.6) * 0.3)[0], (x, y) => jet(3 - (y - cy + 2.6) * 0.3)[1]);
  a.poly([[cx - 12, cy - 4.4], [cx - 19, cy - 1.6], [cx - 12, cy + 0.2]], ...sky(HAZE, HORN[2]));
  a.set(cx - 11, cy - 3, '#ffffff', '#ffffff');
  a.rect(cx + 3, cy + 1, 5, 4, ...sky(HAZE, LEATHER[2]));
  open(cx - 2, cy - 1, 1.12, 2.6);
  a.way([[cx, cy + 4], [cx, cy + 7]], 1, ...sky(HAZE, LEG[0]));
  a.rect(cx - 1, cy + 8, 3, 1, ...sky(HAZE, R.iron[1]));
  a.rect(cx - 1, cy + 9, 3, 4, '#ffd56e', '#ffe594');
}
/** At each beat, with the foot where the lantern hangs. */
const distant = () => frames(BEATS.length, 46, 46, [20, 27], (a, t, i) => away(a, BEATS[i]), false);

// ---- on its feet -------------------------------------------------------------------------------------------------------

/** How it holds its head: upright, down to what is before it, and so low that its beard is on the ground. */
const HEADS = { up: [-18, -37], down: [-19, -33], low: [-17, -27] };
/** Upright, looking down before it, with its eyes shut, and with its head low, as one who bows. */
const STANDS = [['up'], ['down', { dip: 3 }], ['up', { shut: true }], ['low', { shut: true, turn: 0.75 }]];
/** With its lantern beside it: the first three of these, and as it says something. */
const SITS = [...STANDS.slice(0, 3), ['up', { open: 5 }], ['up', { open: 2 }]];
const BESIDE = [-16, -7];
function stands(a, how, face) {
  const [bx, by] = [FX + 3, FY - 24];
  for (let f = -3; f <= 3; f++) plume(a, bx + 12, by + 9 + f * 0.6, bx + 34 - Math.abs(f), by + 21 + f * 1.5, 4, 1.6 - f * 0.2);
  for (const [x, to, n] of [[bx + 2, bx + 1, 0], [bx - 7, bx - 9, 1]]) { a.way([[x, by + 13], [to, FY - 2]], 2.6, LEG[0]); a.rect(to - 5, FY - 1, 7, 2, LEG[1]); a.rect(to + 1, FY, 3, 1, LEG[n]); a.set(to - 3, FY - 1, LEG[0]); }
  const [hx, hy] = [FX + HEADS[how][0], FY + HEADS[how][1]];
  oval(a, bx + 1, by, 21, 14.6, 40, (u, v, x, y) => 2.8 - v * 1.2 - u * 0.4 + scales(x, y) * 0.8);
  // Its shoulders are higher than its head.
  limb(a, [bx - 5, by - 5, 14], [hx + 5, hy + 3, 9.4], (u, v, x, y) => 2.9 + u * 0.3 - v * 1.05 + scales(x, y) * 0.6);
  // Not all feathers of its wing lie as they should, and their tips are grey.
  for (const [i, l, k] of [[4, 17, 1.3], [3, 21, 1.7], [2, 24, 2], [1, 25, 2.4], [0, 24, 2.8]]) {
    const [x0, y0] = [bx - 5 + i * 3.4, by - 6 + i * 2.6];
    const [x1, y1] = [x0 + l * 0.86 + (i === 2 ? 2 : 0), y0 + l * 0.66 + (i === 3 ? 3 : 0)];
    plume(a, x0, y0, x1, y1, 5.6, k, -2);
    plume(a, x0 + (x1 - x0) * 0.82, y0 + (y1 - y0) * 0.82, x1, y1, 3.4, 4.4);
  }
  oval(a, bx - 5, by - 6, 9, 7, 35, (u, v) => 3.3 - v * 1.1);
  head(a, hx, hy, face);
  // The strap comes from under its beard, and goes over its back.
  const [x, y] = [bx + 8, by + 7];
  const throat = [hx + 3, Math.min(hy + 15, by + 4)];
  bag(a, x, y, [[throat, [(throat[0] + x) / 2, (throat[1] + y) / 2 - 1], [x - 4, y - 2]], [[bx - 5, by - 14], [x + 3, y - 4]]], { holds: scroll });
}

/**
 * All of its pictures, one board after the other: at each beat of its wings with nothing of its own in its claws, at each with its
 * lantern, as it glides with that, as it stands, and as it sits beside its lantern.
 */
const ALL = [
  ...BEATS.map((beat) => (a) => flies(a, beat, false)), ...[...BEATS, GLIDES].map((beat) => (a) => flies(a, beat, true)),
  ...STANDS.map((how) => (a) => stands(a, ...how)), ...SITS.map((how) => (a) => { stands(a, ...how); a.glow(FX + BESIDE[0], FY + BESIDE[1], ...SHINES); }),
];
const raven = () => moonlit(frames(ALL.length, WIDE, TALL, [FX, FY], (a, t, i) => ALL[i](a), false));
/** Its lantern by itself. */
const lantern = () => byNight(frames(1, 13, 20, [6, 18], (a) => { light(a, 6, 18 - HANGS); a.glows = [[6, 12, 40, 0.5, '#ffc46b']]; }));

// ---- the cloth ---------------------------------------------------------------------------------------------------------

/** The pixel under the egg, and so far over that is the middle of the knot. */
const [CX, CY] = [24, 52];
const KNOT = 45;
const RED = R.red;
const dotted = (x, y, c) => (mod(x + y, 9) < 2 && mod(x - y, 9) < 2 ? '#fff3dc' : c);
/** Its knot, with the two ends that stick out of that. */
function knot(a) {
  const y = CY - KNOT;
  a.poly([[CX - 5, y + 1], [CX - 11, y - 5], [CX - 2, y - 2]], RED[3]);
  a.poly([[CX + 5, y + 1], [CX + 11, y - 5], [CX + 2, y - 2]], RED[2]);
  a.disc(CX, y, 6, 3.4, (_, py) => tone(RED, 4 - (py - y + 2) * 0.5));
}
/** What of it is before the egg; and with nothing in it, as it goes to and fro in the air. */
const SWAYS = 4;
const cloth = () => byNight(frames(1 + SWAYS, 49, 58, [CX, CY], (a, t, i) => {
  const top = CY - KNOT;
  if (!i) {
    a.way([[CX - 16, top + 25], [CX - 6, top + 1]], 2, RED[3]);
    a.way([[CX + 16, top + 25], [CX + 6, top + 1]], 2, RED[2]);
    a.fill(CX - 19, top + 20, CX + 19, CY + 1, (x, y) => ((x + 0.5 - CX) / 17.4) ** 2 + ((y + 0.5 - CY + 18) / 18.4) ** 2 < 1 && y > CY - 11 - ((x - CX) / 17) ** 2 * 10, (x, y) => dotted(x, y, tone(RED, 3.8 - (x - CX + 8) * 0.05 - (y - CY + 18) * 0.05)));
  } else {
    const sway = [0, 2, 0, -2][i - 1];
    // The further down it is, the further it goes.
    const lean = (y) => sway * ((y - top) / 34) ** 2;
    a.fill(CX - 14, top + 2, CX + 14, top + 36, (x, y) => { const d = (y - top) / 34; const [u, half] = [x + 0.5 - CX - lean(y), 4 + 6.5 * Math.sin(Math.min(1, d * 1.25) * Math.PI * 0.62)]; return Math.abs(u) < half && y < top + 33 + 2 * Math.sin(u * 0.62 + i * 1.6); }, (x, y) => { const u = x + 0.5 - CX - lean(y); return dotted(Math.round(x - lean(y)), y, tone(RED, 3.2 + 1.1 * Math.sin(u * 0.8 + 1.2) - u * 0.06)); });
  }
  knot(a);
}));

module.exports = { raven, distant, lantern, cloth };
