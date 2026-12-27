'use strict';
/**
 * What there is in the garden on a special day (calendar.js), and in the meadow: something on a string from the family's
 * tree to the silo, and something that stands on the grass between them. Drawn on a board (land.js) in the colours of the
 * day or the night, each thing with its foot at [x], [y].
 *
 * What stands there is drawn before snow falls on it, and what hangs, or shines, after that.
 *
 * On the longest night there are lanterns on the string, and it lights them. On the day its family and its person met there
 * is a cake, for all of them. Until that has happened neither is in the picture: a client shows how it goes, with the
 * sheets of a lantern that is lit and of the cake, and says so when it is over.
 */

const L = require('./land');
const { framed } = require('./things');

/** Colours that stay what they are, by day; at night they are darker, but for what shines. */
const DYES = Object.freeze({
  red: ['#ff9c8a', '#e2544c', '#a5303b'], gold: ['#fff0b0', '#f3c548', '#b9822a'], green: ['#8fd694', '#3f9a5a', '#2a6b3f'], blue: ['#9cc9e8', '#3f6fb8', '#274a85'],
  pink: ['#ffd3de', '#ff8fab', '#c95c7c'], orange: ['#ffc08a', '#ee8434', '#b0561c'], violet: ['#d9c2f7', '#9a70e4', '#5e3eab'], white: ['#ffffff', '#f4f1ea', '#c9c6d2'], brown: ['#c79867', '#97643e', '#603c28'],
});
const DARK = '#141a3c';
const dyes = (night) => (night ? Object.fromEntries(Object.entries(DYES).map(([k, all]) => [k, all.map((c) => L.mix(c, DARK, 0.38))])) : DYES);
/** What shines, in its middle and at its edge. */
const SHINES = Object.freeze({ red: ['#ffd9d0', '#ff6a5a'], gold: ['#fff9dc', '#ffd84a'], green: ['#e2ffd9', '#6fe07c'], blue: ['#e0f4ff', '#62b8ff'], orange: ['#fff0c2', '#ffa53a'] });

/** Small pictures: a letter for a colour, "." for nothing there. */
const PICTURES = Object.freeze({
  heart: ['.oo.oo.', 'orrorro', 'orwrrro', '.orrro.', '..oro..', '...o...'],
  shamrock: ['..ooo..', '.oglgo.', 'ooggooo', 'oglogLo', 'oggoggo', '.oogoo.', '...go..'],
  egg: ['.ooo.', 'oaaao', 'obbbo', 'occco', 'obbbo', '.oao.', '..o..'],
  star: ['...o...', '..oyo..', 'oooyooo', 'oyywyyo', '.oyyyo.', 'oyyoyyo', 'ooo.ooo'],
  bat: ['o.......o', 'oo.o.o.oo', 'ooooooooo', 'ooopopooo', '.o.ooo.o.', '....o....'],
  ghost: ['.ooooo.', 'owwwwwo', 'owkwkwo', 'owwwwwo', 'owwkwwo', 'owwwwwo', 'owowowo', '.o.o.o.'],
  leaf: ['...o...', '.ooaoo.', 'oaoaoao', 'oaabaao', '.oabao.', '..oao..', '...o...'],
});
/** One of them, with the middle of its upper edge at ([x], [y]). */
function picture({ put }, name, x, y, ink) {
  const rows = PICTURES[name];
  const left = Math.round(x - rows[0].length / 2);
  rows.forEach((row, j) => [...row].forEach((c, i) => { if (ink[c]) put(left + i, y + j, ink[c]); }));
}

/** What a light throws on all that is near it at night: one colour for all of them, in two steps, for a picture has only so many. */
const GLOW = '#ffc45c';
/** The [spots], each [x, y, how far it reaches], light up what is round them. What more than one of them reaches is lit once. */
function glow({ cells, wide, tall }, spots) {
  const lit = new Map();
  for (const [x, y, far] of spots) for (let j = -far; j <= far; j++) for (let i = -far; i <= far; i++) {
    const d = Math.hypot(i, j);
    const [px, py] = [Math.round(x) + i, Math.round(y) + j];
    if (d <= far && px >= 0 && py >= 0 && px < wide && py < tall && cells[py * wide + px]) lit.set(py * wide + px, Math.max(lit.get(py * wide + px) || 0, d <= far * 0.6 ? 0.3 : 0.14));
  }
  for (const [at, much] of lit) cells[at] = L.mix(cells[at], GLOW, much);
}
/** A light with its middle at ([x], [y]). */
function shine({ box }, [middle, edge], x, y) {
  box(x - 1, y - 1, 3, 3, edge);
  box(x, y, 1, 1, middle);
}

// ---- what hangs on a string ----------------------------------------------------------------------------------------------

/** A flag of three corners. */
function flag({ box }, line, colour, x, y) {
  for (let j = 0; j < 7; j++) { const half = (7 - j) >> 1; box(x - half - 1, y + j, half * 2 + 3, 1, line); box(x - half, y + j, half * 2 + 1, 1, colour); }
  box(x, y + 7, 1, 1, line);
}
/** The [n]th on the string of each day, under row [y] at column [x]. */
const HANGS = Object.freeze({
  /** For a party, and also where nobody has said for what. */
  party: { apart: 10, draw: (b, T, x, y, n) => flag(b, T.line, [T.red[1], T.gold[1], T.teal[1], T.plum[1]][n % 4], x, y) },
  'new-year': {
    apart: 11,
    draw(b, T, x, y, n, night) { const D = dyes(night); if (n % 2) picture(b, 'star', x, y, { o: T.line, y: D.gold[1], w: D.gold[0] }); else flag(b, T.line, [D.blue[1], D.violet[1], D.red[1]][(n / 2) % 3], x, y); },
  },
  valentine: { apart: 11, draw(b, T, x, y, n, night) { const D = dyes(night); const [w, r] = n % 2 ? D.pink : D.red; picture(b, 'heart', x, y, { o: T.line, r, w }); } },
  patrick: { apart: 11, draw(b, T, x, y, n, night) { const [l, g, L2] = dyes(night).green; picture(b, 'shamrock', x, y, { o: T.line, g, l, L: L2 }); } },
  easter: {
    apart: 10,
    draw(b, T, x, y, n, night) { const D = dyes(night); const [one, two] = [[D.pink, D.gold], [D.blue, D.white], [D.gold, D.green], [D.violet, D.pink]][n % 4]; picture(b, 'egg', x, y, { o: T.line, a: one[0], b: one[1], c: two[1] }); },
  },
  fourth: { apart: 10, draw(b, T, x, y, n, night) { const D = dyes(night); flag(b, T.line, [D.red[1], D.white[1], D.blue[1]][n % 3], x, y); } },
  halloween: {
    apart: 13,
    draw(b, T, x, y, n, night) { const D = dyes(night); if (n % 2) picture(b, 'ghost', x, y, { o: T.line, w: D.white[1], k: '#1d1836' }); else picture(b, 'bat', x, y + 1, { o: night ? '#5a4a86' : '#3a3158', p: '#ffd84a' }); },
  },
  thanksgiving: { apart: 11, draw(b, T, x, y, n, night) { const D = dyes(night); const [, a, c] = [D.orange, D.red, D.gold][n % 3]; picture(b, 'leaf', x, y, { o: T.line, a, b: c }); } },
  christmas: {
    apart: 9,
    draw(b, T, x, y, n) { b.box(x - 1, y, 3, 2, T.line); b.box(x - 2, y + 2, 5, 5, T.line); shine(b, Object.values(SHINES)[n % 4], x, y + 4); },
    /** Its light is so far under the string, and reaches so far. */
    light: [4, 6],
  },
});
const hangsFor = (feast) => HANGS[feast === 'flag' ? 'fourth' : feast] || HANGS.party;

/** A paper lantern: its frame, its paper, and the light in it. Unlit it is dark. */
const LANTERN = ['..ooo..', '.occco.', 'occlcco', 'occllco', 'occllco', 'occlcco', '.occco.', '..ooo..', '...t...'];
const LANTERNS = Object.freeze({ red: ['#ff6a5a', '#ffe0b0', '#7a3440'], gold: ['#ffc83d', '#fff7cf', '#7d6230'], teal: ['#5fe0c4', '#eafff5', '#2c6a68'] });
const LANTERN_COLOURS = Object.freeze(Object.keys(LANTERNS));
/** They hang so many columns apart. */
const LANTERNS_APART = 11;
function lantern({ put }, x, y, colour, lit) {
  const [paper, light, dark] = LANTERNS[colour];
  const ink = lit ? { o: '#4a2c1c', c: paper, l: light, t: paper } : { o: '#1b2036', c: dark, l: dark, t: dark };
  LANTERN.forEach((row, j) => [...row].forEach((c, i) => { if (ink[c]) put(x - 3 + i, y + j, ink[c]); }));
}
/** So far a lantern lights what is round it. */
const LIGHT_FAR = 11;
/** A lantern that is lit, with its light round it, which flickers: a clip for each colour. It hangs from [foot]. */
function lanternSheet() {
  const size = 2 * LIGHT_FAR + 1;
  const middle = LIGHT_FAR;
  const boards = LANTERN_COLOURS.flatMap((colour) => [0, 1].map((n) => {
    const b = new L.Board(size, size);
    for (const [r, much] of [[LIGHT_FAR - n, '24'], [LIGHT_FAR - 4 - n, '4d']]) b.oval(middle + 0.5, middle + 0.5, r, r, `${GLOW}${much}`);
    lantern(b, middle, middle - 4, colour, true);
    return b;
  }));
  return { size, foot: [middle, middle - 4], ...framed(boards), clips: Object.fromEntries(LANTERN_COLOURS.map((colour, i) => [colour, [[i * 2, 640], [i * 2 + 1, 420]]])) };
}

// ---- what stands on the grass ----------------------------------------------------------------------------------------------

/** A fir as high as there is room for, bare. */
function fir({ box, slope }, T, x, y) {
  const green = [T.leaf[1], T.leaf[2]].map((c) => L.mix(c, '#1f5a3c', 0.55));
  box(x - 3, y - 4, 6, 5, T.line);
  box(x - 2, y - 4, 4, 4, T.bark[1]);
  const tiers = [[y - 15, 28, 12], [y - 23, 21, 11], [y - 30, 14, 10]];
  for (const [top, wide, high] of tiers) slope(x, top - 1, 3, wide + 3, high + 2, T.line);
  for (const [top, wide, high] of tiers) {
    slope(x, top, 2, wide, high, green[0]);
    for (let j = 3; j < high; j++) { const half = Math.round(((2 + ((wide - 2) * j) / (high - 1)) / 2)); box(x + Math.round(half * 0.3), top + j, half - Math.round(half * 0.3), 1, green[1]); }
    box(x - wide / 2, top + high - 1, wide, 1, green[1]);
  }
}
/** What hangs on that, and shines, with a star on top of it. */
function lightsOnFir(b, T, x, y, night) {
  picture(b, 'star', x, y - 36, { o: T.line, y: SHINES.gold[1], w: SHINES.gold[0] });
  const all = Object.values(SHINES);
  const spots = [[-3, -24], [4, -22], [-7, -16], [1, -15], [7, -15], [-10, -7], [-3, -7], [4, -8], [11, -7]].map(([dx, dy]) => [x + dx, y + dy, 4]);
  if (night) glow(b, spots);
  spots.forEach(([lx, ly], i) => shine(b, all[i % 4], lx, ly));
}
/** Something wrapped up, with a ribbon. */
function parcel({ box }, T, x, y, wide, tall, [light, colour, dark], ribbon) {
  box(x - 1, y - tall - 1, wide + 2, tall + 2, T.line);
  box(x, y - tall, wide, tall, colour);
  box(x, y - tall, wide, 1, light);
  box(x + wide - 1, y - tall, 1, tall, dark);
  const middle = x + (wide >> 1);
  box(middle - 1, y - tall, 2, tall, ribbon);
  box(middle - 3, y - tall - 2, 2, 2, ribbon);
  box(middle + 1, y - tall - 2, 2, 2, ribbon);
}
/** A pumpkin [r] to each side, with a face when it is [cut]: by night there is a light in it. */
function pumpkin(b, T, x, y, r, { cut = false, night = false } = {}) {
  const { box, oval } = b;
  const [light, colour, dark] = dyes(night && !cut).orange;
  const high = Math.round(r * 0.8);
  oval(x, y - high, r + 1, high + 1, T.line);
  oval(x, y - high, r, high, colour);
  for (const side of [-1, 1]) for (let j = -high + 2; j < high - 1; j++) box(x + side * Math.round(r * 0.45), y - high + j, 1, 1, dark);
  box(x - Math.round(r * 0.75), y - high - 1, 1, 2, light);
  box(x - 1, y - high * 2 - 2, 3, 3, T.line);
  box(x, y - high * 2 - 2, 1, 2, dyes(night).green[1]);
  if (!cut) return;
  const face = night ? '#fff0a0' : '#3a1c10';
  for (const side of [-1, 1]) { const ex = x + side * Math.max(2, Math.round(r * 0.4)); box(ex - 1, y - high - 1, 2, 2, face); }
  box(x - Math.round(r * 0.5), y - high + 2, Math.round(r * 0.5) * 2 + 1, 1, face);
  if (r > 5) { box(x - 2, y - high + 3, 1, 1, face); box(x + 2, y - high + 3, 1, 1, face); }
}
/** The flag of the United States on its pole. */
function stripes({ box }, T, x, y, night) {
  const D = dyes(night);
  // The pole stands to the left, so that the flag is in the middle.
  const px = x - 13;
  box(px - 1, y - 34, 3, 35, T.line);
  box(px, y - 33, 1, 33, D.white[2]);
  box(px - 1, y - 36, 3, 3, D.gold[1]);
  const wave = (i) => Math.round(1.4 * Math.sin(i / 4.2));
  for (let i = 0; i < 27; i++) {
    box(px + 2 + i, y - 34 + wave(i), 1, 16, T.line);
    for (let j = 0; j < 14; j++) box(px + 2 + i, y - 33 + wave(i) + j, 1, 1, i < 12 && j < 8 ? D.blue[1] : (j >> 1) % 2 ? D.white[1] : D.red[1]);
    if (i < 12 && i % 3 === 1) for (const j of [1, 3, 5]) box(px + 2 + i, y - 33 + wave(i) + j + (i % 2), 1, 1, D.white[0]);
  }
  box(px + 29, y - 34 + wave(27), 1, 16, T.line);
}
/** Two balloons like hearts, on a stake. */
function balloons(b, T, x, y, night) {
  const { box, oval } = b;
  const D = dyes(night);
  box(x - 1, y - 5, 3, 6, T.line);
  box(x, y - 5, 1, 5, T.bark[1]);
  for (const [dx, dy, r, [light, colour, dark]] of [[-8, -22, 7, D.pink], [7, -27, 8, D.red]]) {
    const [cx, cy] = [x + dx, y + dy];
    for (let j = cy + r; j < y - 4; j++) { const t = (j - cy - r) / (y - 4 - cy - r); box(cx + (x - cx) * t + 1.4 * Math.sin(j / 4), j, 1, 1, T.line); }
    const heart = (grow, c) => {
      for (const side of [-1, 1]) oval(cx + side * r * 0.5, cy - r * 0.3, r * 0.56 + grow, r * 0.56 + grow, c);
      for (let j = 0; j <= r + grow; j++) { const half = Math.round((r + grow * 1.4) * (1 - j / (r + 1 + grow))); box(cx - half, cy + j - r * 0.1, half * 2, 1, c); }
    };
    heart(1, T.line);
    heart(0, colour);
    for (let j = 2; j < r - 1; j++) box(cx + Math.round((r - j) * 0.5), cy + j, 1, 1, dark);
    oval(cx - r * 0.5, cy - r * 0.45, 1.6, 1.6, light);
  }
}
/** A pot with gold in it. */
function pot({ box, oval }, T, x, y, night) {
  const D = dyes(night);
  oval(x, y - 6, 11, 7, T.line);
  oval(x, y - 6, 10, 6, '#3a3f58');
  oval(x - 4, y - 7, 2, 3, '#5b6282');
  oval(x, y - 13, 9, 4.4, T.line);
  for (const [dx, dy, r] of [[-5, -13, 3], [5, -13, 3], [0, -14, 3.4], [-2, -16, 2.6], [3, -16, 2.6]]) { oval(x + dx, y + dy, r + 1, r * 0.8 + 1, D.gold[2]); oval(x + dx, y + dy, r, r * 0.8, D.gold[1]); box(x + dx - 1, y + dy - 1, 1, 1, D.gold[0]); }
  box(x - 11, y - 12, 22, 3, T.line);
  box(x - 10, y - 12, 20, 2, '#4b5170');
}
/** A painted egg in the grass. */
function painted({ box, oval }, T, x, y, [one, two]) {
  oval(x, y - 4, 4, 5, T.line);
  oval(x, y - 4, 3, 4, one[0]);
  box(x - 3, y - 5, 6, 1, two[1]);
  box(x - 2, y - 2, 4, 1, two[1]);
  for (const i of [-2, 0, 2]) box(x + i, y - 4, 1, 1, one[2]);
}
const EGGS = (D) => [[D.pink, D.violet], [D.blue, D.gold], [D.gold, D.red], [D.green, D.white], [D.violet, D.gold]];
/** A basket of them. */
function basket(b, T, x, y, night) {
  const { box, oval } = b;
  const D = dyes(night);
  for (let i = -10; i <= 10; i++) { const h = Math.round(13 * Math.sqrt(Math.max(0, 1 - (i / 10.4) ** 2))); box(x + i, y - 9 - h, 1, 2, D.brown[2]); }
  EGGS(D).slice(0, 4).forEach((egg, i) => painted(b, T, x - 6 + i * 4, y - 7 - (i % 2) * 2, egg));
  oval(x, y - 4, 12, 5, T.line);
  box(x - 12, y - 9, 24, 5, T.line);
  oval(x, y - 4, 11, 4, D.brown[1]);
  box(x - 11, y - 8, 22, 4, D.brown[1]);
  for (let j = 0; j < 7; j += 2) for (let i = -9 + (j % 4); i < 9; i += 4) box(x + i, y - 7 + j, 2, 1, j % 4 ? D.brown[2] : D.brown[0]);
}
/** A bale of hay, with what the harvest has brought. */
function harvest(b, T, x, y, night) {
  const { box, oval } = b;
  const D = dyes(night);
  box(x - 15, y - 11, 30, 12, T.line);
  box(x - 14, y - 10, 28, 10, D.gold[1]);
  for (let i = 0; i < 34; i++) box(x - 14 + ((i * 11) % 27), y - 10 + ((i * 7) % 10), 2, 1, i % 3 ? D.gold[2] : D.gold[0]);
  for (const i of [-7, 6]) box(x + i, y - 10, 1, 10, D.brown[1]);
  pumpkin(b, T, x - 6, y - 10, 7, { night });
  for (const [dx, [light, colour]] of [[3, D.red], [8, D.green]]) { oval(x + dx, y - 13, 3.4, 3.4, T.line); oval(x + dx, y - 13, 2.4, 2.4, colour); box(x + dx - 1, y - 14, 1, 1, light); box(x + dx, y - 17, 1, 2, D.brown[2]); }
  // An ear of corn that leans on it.
  for (let j = 0; j < 9; j++) { box(x + 12 + (j >> 2), y - 1 - j, 4, 1, T.line); box(x + 13 + (j >> 2), y - 1 - j, 2, 1, j < 5 ? D.green[1] : D.gold[1]); }
}
/** Rockets that wait for midnight. */
function rockets({ box, slope }, T, x, y, night) {
  const D = dyes(night);
  for (const [dx, high, [light, colour]] of [[-9, 15, D.blue], [0, 19, D.red], [9, 14, D.violet]]) {
    box(x + dx, y - high, 1, high + 1, D.brown[1]);
    box(x + dx - 3, y - high - 9, 7, 10, T.line);
    box(x + dx - 2, y - high - 8, 5, 8, colour);
    box(x + dx - 2, y - high - 8, 1, 8, light);
    box(x + dx - 2, y - high - 4, 5, 2, D.gold[1]);
    slope(x + dx + 0.5, y - high - 14, 1, 8, 5, T.line);
    slope(x + dx + 0.5, y - high - 13, 1, 5, 4, D.gold[1]);
  }
}
/** The candles there is room for. A family that is older has as many as there are. */
const CANDLES = 7;
/**
 * The cake for so many [years], and a candle for each: they are 'lit', or 'out', and in one that has been 'cut' there are
 * none, and a piece is gone. [flicker]: how the flames stand.
 */
function cake(b, T, x, y, { years = 1, night = false, is = 'lit', flicker = 0 } = {}) {
  const { box, oval } = b;
  const D = dyes(night);
  // Its plate, and two tiers with icing that runs down them.
  oval(x, y - 1, 15, 2.4, T.line);
  oval(x, y - 1, 14, 1.4, D.white[1]);
  for (const [half, top, high, [light, colour, dark], icing] of [[12, y - 10, 9, D.brown, D.pink], [8, y - 17, 7, D.gold, D.pink]]) {
    box(x - half - 1, top - 1, half * 2 + 2, high + 1, T.line);
    box(x - half, top, half * 2, high - 1, colour);
    box(x + half - 3, top, 3, high - 1, dark);
    box(x - half, top + high - 3, half * 2, 1, light);
    box(x - half, top - 1, half * 2, 3, icing[1]);
    box(x - half, top - 1, half * 2, 1, icing[0]);
    for (let i = -half; i < half; i += 4) box(x + i + 1, top + 2, 2, 1 + (Math.abs(i) % 3), icing[1]);
  }
  for (let i = -10; i <= 9; i += 4) box(x + i, y - 5, 2, 2, D.red[1]);
  if (is === 'cut') {
    // The piece that is gone: one sees into it.
    box(x + 3, y - 18, 7, 17, T.line);
    box(x + 4, y - 9, 5, 7, D.gold[0]);
    box(x + 4, y - 6, 5, 1, D.pink[1]);
    box(x + 3, y - 18, 7, 8, null);
    box(x + 3, y - 17, 1, 7, T.line);
    return;
  }
  const many = Math.min(CANDLES, Math.max(1, years));
  for (let i = 0; i < many; i++) {
    const cx = x + Math.round((i - (many - 1) / 2) * 2.4);
    box(cx, y - 22, 1, 4, [D.blue[1], D.white[1], D.green[1]][i % 3]);
    if (is === 'lit') { box(cx, y - 24, 1, 2, SHINES.gold[1]); box(cx, y - 25 + ((i + flicker) % 2), 1, 1, SHINES.gold[0]); }
  }
}
/**
 * The cake for the party, which stands on [foot]: its candles burn (now, a loop), are blown out (blown, once), and then it is
 * cut (cut).
 */
function cakeSheet({ years = 1, night = false, season = 'summer' } = {}) {
  const T = L.colours({ night, season });
  const size = 32;
  const [fx, fy] = [16, 30];
  const boards = [['lit', 0], ['lit', 1], ['out', 0], ['out', 1], ['out', 2], ['cut', 0]].map(([is, n]) => {
    const b = new L.Board(size, size);
    cake(b, T, fx, fy, { years, night, is, flicker: n });
    // Smoke goes up from where the flames were.
    if (is === 'out') for (const [i, dy] of [[0, 0], [1, -2], [0, -4]]) if (dy > -2 * n - 3 && n < 2) b.box(fx - 1 + i + n, fy - 24 + dy, 1, 1, '#e8ecf4b0');
    return b;
  });
  return { size, foot: [fx, fy], ...framed(boards), clips: { now: [[0, 260], [1, 260]], blown: [[2, 260], [3, 260], [4, 700]], cut: [[5, 1_000]] } };
}

/** A wreath on a door. */
function wreath({ box, oval }, T, x, y) {
  oval(x, y, 4, 4, T.line);
  oval(x, y, 3.2, 3.2, DYES.green[1]);
  oval(x, y, 1.4, 1.4, T.bark[1]);
  box(x - 2, y - 2, 1, 1, DYES.red[1]);
  box(x + 1, y - 1, 1, 1, DYES.red[1]);
  box(x - 1, y + 2, 3, 2, DYES.red[1]);
}

/** What stands on the grass on each day, with its foot at ([x], [y]), and [door]: what is at every door that stands at ([x], [y]). */
const STANDS = Object.freeze({
  christmas: {
    draw(b, T, x, y, night) { const D = dyes(night); fir(b, T, x, y); parcel(b, T, x - 13, y + 3, 8, 6, D.red, D.gold[1]); parcel(b, T, x + 5, y + 3, 10, 7, D.blue, D.white[0]); parcel(b, T, x - 3, y + 4, 7, 5, D.green, D.red[1]); },
    door: (b, T, x, y) => wreath(b, T, x, y - 8),
  },
  valentine: { draw: balloons },
  patrick: { draw: pot },
  easter: { draw: basket },
  fourth: { draw: stripes },
  flag: { draw: stripes },
  halloween: {
    draw(b, T, x, y, night) { pumpkin(b, T, x - 8, y, 8, { cut: true, night }); pumpkin(b, T, x + 9, y + 1, 6, { cut: true, night }); },
    door: (b, T, x, y, night) => pumpkin(b, T, x + 10, y + 1, 4, { cut: true, night }),
  },
  thanksgiving: { draw: harvest },
  'new-year': { draw: rockets },
});

/** What stands there on such a day, as snow may fall on it. */
function stands(b, T, feast, x, y, night) { if (STANDS[feast]) STANDS[feast].draw(b, T, x, y, night); }
/** What is at the door of a house. */
function atDoor(b, T, feast, x, y, night) { const { door } = STANDS[feast] || {}; if (door) door(b, T, x, y, night); }
/** What shines on what stands there, over the snow. */
function shines(b, T, feast, x, y, night) { if (feast === 'christmas') lightsOnFir(b, T, x, y, night); }
/** Painted eggs in the grass, with their feet at these [spots]: the nearest over what is behind them. */
function eggs(b, T, spots, night) {
  const all = EGGS(dyes(night));
  spots.toSorted(([, a], [, c]) => a - c).forEach(([x, y], i) => painted(b, T, x, y, all[i % all.length]));
}
/**
 * Something on a string between two points, [sag] rows lower in the middle of it.
 * @param o.lit  whether the lanterns are, on the longest night
 * @returns the lanterns, { x, y, colour } each: where it hangs from the string, from the left to the right. Of anything else none.
 */
function string(b, T, feast, [x0, y0], [x1, y1], sag, night, { lit = false } = {}) {
  const at = (x) => { const t = (x - x0) / (x1 - x0); return Math.round(y0 + (y1 - y0) * t + sag * 4 * t * (1 - t)); };
  for (let x = x0; x <= x1; x++) b.box(x, at(x), 1, 1, T.line);
  const lanterns = feast === 'longest-night';
  const { apart, draw, light } = lanterns ? { apart: LANTERNS_APART } : hangsFor(feast);
  const spots = [];
  for (let x = x0 + 7; x + 4 <= x1; x += apart) spots.push([x, at(x) + 1]);
  if (lanterns) {
    const all = spots.map(([x, y], i) => ({ x, y, colour: LANTERN_COLOURS[i % LANTERN_COLOURS.length] }));
    if (lit) glow(b, all.map(({ x, y }) => [x, y + 4, LIGHT_FAR]));
    for (const { x, y, colour } of all) lantern(b, x, y, colour, lit);
    return all;
  }
  if (light && night) glow(b, spots.map(([x, y]) => [x, y + light[0], light[1]]));
  spots.forEach(([x, y], n) => draw(b, T, x, y, n, night));
  return [];
}
/** A rainbow that ends at ([x], [y]), [r] from its middle: where it can be, and its colour in each place there, if it has one. */
const BOW = ['#f08a80', '#f6b26b', '#f7dc7a', '#9fd68c', '#8cc4ea', '#b8a2e0'];
function rainbow(x, y, r) {
  const far = r + 13;
  return { from: [x + r - far, y - far], to: [x + r + far, y], colour: (px, py) => BOW[Math.floor((r + 12 - Math.hypot(px - x - r, py - y)) / 2.2)] || null };
}

module.exports = { STANDS, LANTERN_COLOURS, stands, atDoor, shines, eggs, string, rainbow, cake, cakeSheet, lanternSheet };
