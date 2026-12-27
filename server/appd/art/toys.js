'use strict';
/**
 * What the buddy plays with on a trip, by itself and with its person: its guitar, its kite, its board and the wave under that,
 * its skis, something sweet to hold over the fire, a stone that hops, and a treasure. Each is a board, or as many of them as it
 * has pictures.
 *
 * What it holds, and what goes along with it, has its foot where the feet of the buddy are: the guitar is for one that looks to
 * the right, all that goes along and what is held over the fire for one that looks to the left.
 */
const { R, mix, mod, at, rough, tone, board, frames } = require('./kit');
const { SNOW } = require('./lands');

const flat = false;
const TURN = Math.PI * 2;
/** The same in a mirror, for one that looks the other way. */
function turned(a) {
  const { cells, dark, wide } = a;
  const other = (i) => i - (i % wide) + wide - 1 - (i % wide);
  a.cells = cells.map((_, i) => cells[other(i)]);
  a.dark = new Map([...dark].map(([i, c]) => [other(i), c]));
  a.foot = [wide - 1 - a.foot[0], a.foot[1]];
  return a;
}
/** What is held in the light of a fire has the colours of the day at night as well, as whoever holds it. */
function byTheFire(a) {
  a.cells.forEach((c, i) => { if (c && !a.dark.has(i)) a.dark.set(i, c); });
  return a;
}

// ---- its guitar --------------------------------------------------------------------------------------------------------

/** At its side and before its belly: nothing of its face is behind it. It sways as it is played, and its strings shine. */
const guitar = () => frames(4, 50, 40, [12, 34], (a, t, i) => {
  const dy = [0, 0, 1, 1][i];
  const on = (x, y) => [x + 14, y + 34 + dy];
  a.way([on(17, -11), on(27, -20)], 2.6, (x, y) => R.bark[(x + y) % 3 ? 3 : 2]);
  a.poly([on(25, -21), on(29, -25), on(32, -22), on(28, -18)], R.bark[2]);
  for (const [x, y] of [[26, -25], [31, -20], [30, -25]]) a.set(...on(x, y), R.cream[4]);
  const [bx, by] = on(9, -3.6); const [cx, cy] = on(14.6, -8);
  a.disc(bx, by, 6, 5.2, (x, y) => tone(R.gold, 3.9 - (x - bx) * 0.12 - (y - by) * 0.2));
  a.disc(cx, cy, 4.4, 4.2, (x, y) => tone(R.gold, 4.2 - (x - cx) * 0.12 - (y - cy) * 0.2));
  a.way([on(7, -2.4), on(18, -12)], 1, i % 2 ? '#ffffff' : R.cream[3]);
  a.disc(...on(12.3, -6), 2.3, 2.1, R.bark[0]);
  a.rect(...on(5, -3), 3, 2, R.bark[1]);
}).map(byTheFire);

const NOTES = [['..x', '..xx', '..x.x', '..x', 'xxx', 'xxx'], ['.xxxx', '.x..x', '.x..x', '.x..x', 'xx.xx', 'xx.xx'], ['..x', '..xx', '..x.x', '..x', 'xxx', 'xxx']];
/** Each by day and by night. */
const TUNEFUL = [['#e8842c', '#ffe071'], ['#3478c4', '#9fd8ff'], ['#d0487e', '#ffb0c4']];
/** So many pictures until the first of three notes is where the fourth was, and each of them is there for as long as five take to come. */
const NOTES_MANY = 18;
/** What comes out of it: one note after the other rises, sways and goes out. */
const notes = () => frames(NOTES_MANY, 64, 104, [4, 100], (a, t) => {
  for (let k = -5; k < 3; k++) {
    const u = (t * 3 - k) / 5;
    if (u < 0 || u >= 1) continue;
    const n = mod(k, 3);
    const [x, y] = [21 + u * 24 + 6 * Math.sin(u * 7 + n * 2), 72 - u * 64];
    const [day, night] = TUNEFUL[n].map((c, i) => (u > 0.72 ? mix(c, ['#dcebdd', '#46558a'][i], (u - 0.72) * 2.6) : c));
    NOTES[n].forEach((row, r) => [...row].forEach((q, c) => { if (q === 'x') a.set(Math.round(x) + c, Math.round(y) + r, day, night); }));
  }
}, flat);

// ---- its kite ----------------------------------------------------------------------------------------------------------

/** One with its middle at ([x], [y]), leaning over by [lean], and its tail in the wind: [stream] is how far that goes out to the side. [t]: 0 to 1, how far through its flutter it is. */
function kiteAt(a, x, y, { lean = 0, stream = 0.1, t = 0 }) {
  const [c, s] = [Math.cos(lean), Math.sin(lean)];
  const to = (p, q) => [x + p * c - q * s, y + p * s + q * c];
  // From its lower end, each piece of the tail a little further round.
  const line = [to(0, 21)];
  const BIT = 3;
  for (let k = 1; k <= 13; k++) { const w = stream + Math.sin(k * 0.62 - t * TURN) * (0.3 + k * 0.02); const [px, py] = line.at(-1); line.push([px + Math.sin(w) * BIT, py + Math.cos(w) * BIT]); }
  a.way(line, 1, R.cream[3]);
  for (const [k, ramp] of [[3, R.teal], [6, R.gold], [9, R.red], [12, R.teal]]) {
    const [[px, py], [ox, oy]] = [line[k], line[k - 1]]; const w = Math.atan2(py - oy, px - ox) + Math.PI / 2;
    const [p, q] = [Math.cos(w), Math.sin(w)]; const wing = (d) => [[px + d * 5 * p + 3 * q, py + d * 5 * q - 3 * p], [px, py], [px + d * 5 * p - 3 * q, py + d * 5 * q + 3 * p]];
    a.poly(wing(-1), ramp[3]); a.poly(wing(1), ramp[4]);
  }
  a.poly([to(0, -15), to(12, 0), to(0, 21), to(-12, 0)], (px, py) => {
    const [p, q] = [(px + 0.5 - x) * c + (py + 0.5 - y) * s, -(px + 0.5 - x) * s + (py + 0.5 - y) * c];
    return tone((p < 0) === (q < 0) ? R.gold : R.red, 4 - p * 0.05 - q * 0.02);
  });
  a.way([to(0, -14), to(0, 20)], 1, R.wood[2]); a.way([to(-11, 0), to(11, 0)], 1, R.wood[2]);
}
/** By itself, for whoever holds the string: the foot is where that is tied. */
const kite = () => frames(8, 52, 92, [24, 18], (a, t) => kiteAt(a, 24, 18, { t }));

/** So it flies by each of the winds: where it is from its feet, how far that goes about, how it leans, how far its tail is blown out to the side, and how much its string hangs through. */
const WINDS = [
  { by: [28, -66], about: [4, 2], lean: 0, stream: 0.12, sag: 11 },
  { by: [50, -92], about: [7, 4], lean: -0.13, stream: 0.5, sag: 7 },
  { by: [74, -118], about: [10, 6], lean: -0.26, stream: 0.9, sag: 4 },
];
const FLYING_MANY = 16;
/** From its paw up to the kite, and the kite on that: it goes about, and is back where it was with the last picture. */
const flying = ({ by: [dx, dy], about: [ax, ay], lean, stream, sag }) => frames(FLYING_MANY, 140, 152, [4, 146], (a, t) => {
  const [hx, hy] = [4 + 9, 146 - 13];
  const [x, y] = [4 + dx + ax * Math.sin(t * TURN), 146 + dy + ay * Math.sin(t * TURN * 2 + 1)];
  const long = Math.hypot(x - hx, y - hy);
  for (let k = 0; k <= long * 1.5; k++) { const u = k / (long * 1.5); a.set(hx + (x - hx) * u, hy + (y - hy) * u + Math.sin(u * Math.PI) * sag, '#f4f7f2', '#aab6d6'); }
  a.stamp(board(a.wide, a.tall, a.foot, (k) => kiteAt(k, Math.round(x), Math.round(y), { lean: lean + 0.05 * Math.sin(t * TURN + 0.6), stream, t: t * 3 })));
}, flat);

// ---- on the water ------------------------------------------------------------------------------------------------------

/** Whatever stands on it has its feet at the foot of it. It is drawn for one that goes to the right, and then turned. */
const surfboard = () => turned(board(50, 16, [25, 6], (a) => {
  a.poly([[8, 9], [13, 9], [8, 13]], R.red[2]);
  a.fill(1, 2, 48, 11, (x, y) => ((x + 0.5 - 25) / 23) ** 2 + ((y + 0.5 - 6.5) / 3.6) ** 2 < 1, (x, y) => (Math.abs(y + 0.5 - 6.5) < 0.7 ? '#ffffff' : tone(x > 33 || x < 14 ? R.red : R.gold, 4.4 - (y - 3) * 0.5)));
}));

/** It rises in so many pictures, rolls in so many, over and over, and breaks in so many. */
const WAVE = { rises: 3, rolls: 4, breaks: 3 };
/** How high it is in each of them, and how far its crest has come over. */
const HIGH = [0.3, 0.6, 0.88, 1, 1, 1, 1, 0.8, 0.5, 0.24];
const OVER = [0, 0.2, 0.7, 1, 1, 1, 1, 1.25, 1.5, 0];
const GLASS = ['#2d6d9d', '#3c8bb0', '#58adc0', '#83cbc9', '#b2e2d3', '#dcf5e6'];
/** One to ride to the left on: the feet of whoever rides it are at its foot, and its crest comes over behind them. */
const wave = () => frames(WAVE.rises + WAVE.rolls + WAVE.breaks, 140, 58, [40, 47], (a, t, i) => {
  const F = 47; const high = HIGH[i]; const over = OVER[i]; const white = Math.max(0, i - WAVE.rises - WAVE.rolls + 1) / WAVE.breaks;
  const X = 74; const long = 41 * high; const T = F - long;
  const back = (x) => F - long * (0.7 * Math.exp(-(((x - X) / 23) ** 2)) + 0.32 * Math.exp(-(((x - X - 27) / 27) ** 2)));
  // Its face is hollow, from the crest down to where it is flat.
  const up = (y) => Math.max(0, Math.min(1, (F - y) / long));
  const face = (y) => X - 5 - 50 * (1 - up(y)) ** 2.4 + 4 * Math.sin(up(y) * Math.PI) * Math.min(1, over);
  const low = (x) => F + 2.4 * Math.sin(Math.max(0, Math.min(1, (x - 6) / 128)) * Math.PI);
  const ridge = (y) => X + 1 + (1 - up(y)) ** 1.5 * 30 + (at(1, y >> 1, 6) - 0.5) * 4;
  a.fill(4, 2, 138, F + 4, (x, y) => (x + 0.5 >= X - 5 ? y >= back(x) : x + 0.5 >= face(y + 0.5)) && y >= T && y < low(x), (x, y) => {
    const v = up(y);
    if (x < ridge(y)) {
      // Light comes through it at the top, and the water is drawn up in it.
      const w = (x - face(y + 0.5)) / Math.max(6, ridge(y) - face(y + 0.5)); const run = at(Math.floor(w * 21 + v * 7), Math.floor((y + i * 3) / 8), 4);
      return run > 0.88 ? '#eafaf6' : tone(GLASS, 1.4 + v * 3.3 + (0.5 - w) * 0.9 + (run < 0.22 ? -0.7 : run > 0.74 ? 0.6 : 0));
    }
    const run = at(Math.floor((x + i * 5 + mod(y, 3) * 4) / 7), y, 4); const d = y - back(x);
    return d < 1.5 || run > 0.88 ? '#eafaf6' : tone(R.sea, 3.9 - d * 0.07 + (run < 0.2 ? -0.7 : 0));
  });
  if (over && high > 0.4) {
    // The crest, over to the left and down: thick where it leaves the water, and thinner to its end.
    const many = 26; const r = 10 * Math.min(1, over);
    for (let k = 0; k <= many; k++) {
      const u = k / many; const w = -Math.PI / 2 + 0.35 - u * (1.9 + 0.5 * Math.min(1.4, over)) * Math.min(1, over);
      const [px, py] = [X - 4 - 0.2 * r + Math.cos(w) * r * 1.35, T + 9.5 + Math.sin(w) * r * 0.95 + Math.max(0, over - 1) * u * 14];
      const thick = 4.2 * (1 - u) + 1.3 + (at(k, i, 15) - 0.5) * 1.1;
      a.disc(px, py, thick, thick * 0.86, (x, y) => (y > py + thick * 0.25 && x > px - thick * 0.4 ? '#c9ecdf' : '#ffffff'));
    }
  }
  if (high > 0.4) a.disc(X, T + 3, 5.5, 3.4, (x, y) => (y > T + 4 ? '#e3f6f2' : '#ffffff'));
  // Foam along its back, where it comes down, and in the air.
  for (let k = 0; k < 10; k++) { const x = X + k * 5; a.disc(x, back(x) + 0.4, 4 - k * 0.28, 1.9 - k * 0.12 + white, k % 3 ? '#ffffff' : '#e3f6f2'); }
  for (let k = 0; k < 34 * high; k++) { const u = mod(at(k, 3) + t * 2, 1); const [x, y] = [X - 24 + at(k, 1) * 50, T - 1 - 8 * u * high + at(k, 2) * 10]; const n = 1 + (k % 4 === 0); if (y > 1) a.rect(x, y, n, n, '#ffffff'); }
  if (white) for (let k = 0; k < 64 * white; k++) { const x = 24 + at(k, i, 8) * 104; const y = Math.min(F, Math.max(T, x < X ? F - 14 * high * at(k, i, 9) : back(x) + at(k, i, 9) * 9)); a.disc(x, y, 3.4, 2.2, k % 3 ? '#ffffff' : '#dcf5ee'); }
  for (let x = 18; x < 134; x += 3) if (at(x, i, 11) > 0.3) a.rect(x, low(x) - 1 + at(x, i, 12) * 2, 4, 1, '#ffffff');
  for (let k = 0; k < 9; k++) a.disc(22 + k * 5 + at(k, i, 13) * 3, F - 1 + at(k, i, 14) * 2, 3.4, 1.7, k % 2 ? '#ffffff' : '#e3f6f2');
}, flat);

// ---- in the snow -------------------------------------------------------------------------------------------------------

const skis = () => turned(board(56, 16, [28, 8], (a) => {
  a.way([[4, 7], [44, 7], [49, 4]], 2, (x) => tone(R.red, x > 41 ? 3.8 : 2.8)); a.way([[4, 12], [46, 12], [52, 8]], 2, (x) => tone(R.red, x > 42 ? 4.4 : 3.4));
}, flat));
/** Before it: they are in its paws. */
const poles = () => turned(board(56, 36, [28, 30], (a) => {
  for (const [x, y, to, foot] of [[40, 12, 30, 32], [17, 13, 10, 32]]) { a.way([[x, y], [to, foot]], 1, R.iron[2]); a.rect(x - 2, y - 1, 4, 2, R.blue[3]); a.rect(to - 2, foot - 3, 5, 1, R.iron[1]); }
}, flat));
/** What flies up behind it. */
const SPRAY = 6;
const spray = () => frames(SPRAY, 60, 28, [6, 22], (a, t) => {
  for (let k = 0; k < 16; k++) { const u = mod(t + at(k, 3), 1); const size = u < 0.7 ? 2 : 1; a.rect(26 + u * 26, 23 - 14 * u * (1 - u) * 4 * at(k, 4) - at(k, 6) * 2, size, size, k % 3 ? '#ffffff' : SNOW[3]); }
}, flat);
/** Those of both skis, from the foot on over [wide] columns and [down] rows. */
const tracks = (wide, down) => board(wide + 4, down + 10, [2, 4], (a) => {
  for (const dy of [-1, 4]) for (let x = 0; x < wide; x++) { const y = 4 + dy + (x / wide) * down; a.set(x + 2, y, SNOW[1 + (at(x >> 2, dy, 7) > 0.4)]); a.set(x + 2, y + 1, '#ffffff'); }
}, flat);
/** To hop from: all of its foot is on the snow, and the shade of it to the right of that. */
const mound = () => board(56, 18, [25, 14], (a) => {
  const w = (x) => Math.cos(Math.min(1, Math.abs((x + 0.5 - 26) / 22)) * Math.PI * 0.5);
  a.disc(33, 14, 20, 2.2, SNOW[2]);
  a.fill(2, 2, 48, 16, (x, y) => w(x) > 0 && y >= 14 - 11 * w(x) ** 1.4 && y < 14.4 + 1.2 * w(x), (x, y) => {
    const steep = (x + 0.5 - 26) / 22;
    return tone(SNOW, 5.6 - Math.max(0, steep + 0.12) * 4.4 - (y > 13 ? 1.4 : y > 11 ? 0.6 : 0) + (at(x >> 2, y, 5) - 0.5) * 0.9);
  });
}, flat);

// ---- with whoever comes by ---------------------------------------------------------------------------------------------

/**
 * Something sweet on a stick, held over the tip of a fire: white, golden, brown, and burnt, with what still glows in that. Each its
 * light side and its dark one. The stick is peeled: it is lighter than the wood behind it, and has a shade below for the snow.
 */
const DONE = [['#fffaf0', '#e2bf9d'], ['#ffdc90', '#e9a548'], ['#cd8440', '#8e4f28'], ['#51393c', '#2e2229'], ['#51393c', '#2e2229']];
const mallow = () => frames(DONE.length, 44, 46, [4, 42], (a, t, i) => {
  const [light, dark] = DONE[i];
  a.way([[12, 36], [37, 9]], 1, '#a9713f'); a.way([[12, 35], [37, 8]], 1, '#f6e2b4');
  a.fill(32, 3, 42, 13, (x, y) => ((x + 0.5 - 37) / 4.1) ** 4 + ((y + 0.5 - 8) / 3.6) ** 4 < 1, (x, y) => tone([light, mix(light, dark, 0.35), mix(light, dark, 0.7), dark], (40 - x + (y - 5) * 1.3) / 3.6));
  if (i === 1) for (const [x, y] of [[38, 6], [36, 9], [39, 10]]) a.set(x, y, dark);
  if (i === 2) for (const [x, y] of [[34, 6], [37, 7], [35, 10], [39, 9]]) a.set(x, y, R.bark[1]);
  if (i > 2) { for (const [x, y] of [[39, 5 + i - 3], [36, 7], [34, 10 - i + 3], [38, 9]]) a.set(x, y, '#f0782f'); a.set(36, 7, '#fdd25c'); }
}, flat).map(turned).map(byTheFire);

const pebble = () => board(11, 7, [5, 4], (a) => a.disc(5.5, 3.4, 4, 2.2, (x, y) => tone(R.stone, 4.6 - (y - 2) * 0.9 - (x - 5) * 0.12)));

/** Of what there is under its feet: what has been thrown up beside a hole, and what is deep down in that. */
const GROUNDS = { sand: [R.sand, '#7c5a3c', '#5a4030'], earth: [['#4a3230', '#64463a', '#805b46', '#9c7455', '#b8906a', '#d2ae84'], '#4a3230', '#33222a'], snow: [SNOW, '#6f8cb6', '#54709c'] };
const hole = ([ramp, side, deep]) => board(46, 20, [23, 12], (a) => {
  const heap = (cx, cy, rx, ry, s) => a.disc(cx, cy, rx, ry, (x, y) => tone(ramp, 4.6 - (y - cy + ry) * 0.26 - (x - cx) * 0.05 + (at(x, y, s) - 0.5) * 0.9));
  heap(35, 10, 9, 5.4, 3); heap(9, 11.4, 7, 3.8, 4);
  a.disc(21, 12, 11.4, 4.6, (x, y) => (y < 11 ? deep : side));
  // A little of it has come down over the edge.
  heap(28, 15.4, 5, 1.8, 5); heap(12, 14.6, 4, 1.6, 6);
}, flat);
/** What flies as it digs: from its paws in front of it, to one that looks to the right. */
const digging = ([ramp]) => frames(6, 50, 40, [6, 34], (a, t, i) => {
  const w = (i + 1) / 7;
  for (let k = 0; k < 9; k++) {
    const u = w - k * 0.05; const size = k % 3 ? 2 : 1;
    if (u > 0) a.rect(18 + u * 22 + at(k, 2) * 6, 21 - 12 * u - 30 * u * (1 - u) * (0.6 + at(k, 3) * 0.6) + at(k, 5) * 5, size, size, ramp[k % 2 ? 2 : 4]);
  }
}, flat);

const chest = () => frames(2, 40, 38, [20, 34], (a, t, open) => {
  const F = 34; const wood = (x, y) => tone(R.wood, 3.6 - (x - 8) * 0.05 + (mod(y, 5) === 0 ? -1.2 : 0));
  if (open) {
    a.poly([[7, 14], [10, 4], [31, 4], [34, 14]], (x, y) => tone(R.wood, 2.4 - (y - 4) * 0.04)); a.rect(8, 12, 26, 9, R.bark[0]);
    for (let k = 0; k < 30; k++) a.disc(10 + at(k, 1, 2) * 21, 19 - at(k, 2, 2) * 5 * Math.sin(((k % 10) / 10) * 3), 2, 1.6, k % 4 ? R.gold[4] : R.gold[5], '#ffe9a0');
    a.rect(15, 11, 3, 3, R.teal[4], '#8fe0c8'); a.rect(25, 12, 3, 3, R.rose[4], '#ffc4d4');
  } else a.fill(7, 8, 34, 19, (x, y) => y > 18 - 10 * Math.sqrt(Math.max(0, 1 - ((x - 20.5) / 14.5) ** 4)), wood);
  a.rect(7, 19, 27, F - 19, wood);
  for (const x of [10, 29]) a.rect(x, open ? 19 : 9, 3, F - (open ? 19 : 9), R.gold[3]);
  a.rect(7, 19, 27, 2, R.gold[2]); a.rect(18, 18, 5, 6, R.gold[4]); a.rect(20, 20, 1, 2, R.bark[0]);
});

/** All of it, by its name. */
const toys = () => ({
  guitar: guitar(), notes: notes(), kite: kite(), ...Object.fromEntries(WINDS.map((w, n) => [`flying ${n}`, flying(w)])),
  surfboard: surfboard(), wave: wave(), skis: skis(), poles: poles(), spray: spray(), mound: mound(), tracks: tracks(76, 10), landing: tracks(64, 9),
  mallow: mallow(), stick: mallow()[1], pebble: pebble(), chest: chest(), ...Object.fromEntries(Object.entries(GROUNDS).flatMap(([ground, of]) => [[`hole ${ground}`, hole(of)], [`digging ${ground}`, digging(of)]])),
});

module.exports = { toys, turned };
