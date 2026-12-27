'use strict';
/**
 * The line its clothes hang on, at the end of the garden: two posts, and a rope between them that hangs down a little in the
 * middle. And each of its clothes as it hangs there, larger than it is on the buddy and in the same colours, with the pegs
 * that hold it.
 */
const { R, mix, at, tone, board } = require('./kit');
const { SNOW } = require('./lands');

/** So far apart are the posts, so much of one is over the grass, and so far down the rope hangs in the middle. */
const [APART, POST, SAG] = [128, 50, 6];
/** The board the line is on, and the foot of its first post there. */
const [WIDE, TALL] = [APART + 18, POST + 12];
const [FX, FY] = [8, TALL - 5];
/** The row of the rope at the column [x], both from the foot of the first post. */
const rope = (x) => 5 - POST + Math.round(SAG * Math.sin((x / APART) * Math.PI));
const [HEMP, DARKER] = ['#b58a5c', '#8a6246'];
/** The rope by night, when it is lighter than what is behind it. */
const AT_NIGHT = '#8b93b8';
/** What hangs on it is so much darker by night and no more, or nobody would know it. The hat is as dark as the night itself: that has the moon on its edges. */
const DIM = ['#141a3c', 0.36];
const MOON = { '#4a57a8': '#8492d8', '#2c336c': '#36407c', '#1b1f48': '#272d5c' };
const byNight = (c) => MOON[c] || mix(c, ...DIM);

/** The posts and the rope, with snow on them in winter. It says where each of its clothes hangs: the place on the rope, from the foot of the first post. */
function line(cold) {
  const a = board(WIDE, TALL, [FX, FY], (b) => {
    for (const x of [FX, FX + APART]) {
      b.rect(x - 2, FY - POST + 3, 4, POST - 2, (px, py) => tone(R.wood, [4, 3, 2.4, 1.6][px - x + 2] + (at(px, py >> 2, 3) - 0.5) * 0.9));
      b.rect(x - 3, FY - POST, 6, 3, (px, py) => tone(R.wood, 4.6 - (px - x + 3) * 0.35 - (py - FY + POST) * 0.6));
      b.cast(x + 1, FY + 1, 7, 2);
    }
  });
  // It has no line round it: that would make three rows of it.
  for (let x = 3; x < APART - 2; x++) a.set(FX + x, FY + rope(x), x % 3 ? HEMP : DARKER, AT_NIGHT);
  for (const x of [0, APART]) { a.rect(FX + x - 2, FY + rope(x), 4, 1, R.wood[5], AT_NIGHT); a.rect(FX + x - 2, FY + rope(x) + 1, 4, 1, DARKER); }
  if (cold) {
    for (const x of [FX, FX + APART]) {
      a.rect(x - 2, FY - POST - 2, 4, 1, SNOW[5]); a.rect(x - 3, FY - POST - 1, 6, 1, SNOW[5]); a.rect(x - 3, FY - POST, 6, 1, SNOW[3]);
      a.rect(x - 3, FY, 6, 1, SNOW[5]); a.rect(x - 4, FY + 1, 8, 1, SNOW[4]);
    }
    for (let x = 4; x < APART - 3; x++) if (at(x >> 2, 0, 8) > 0.45) a.set(FX + x, FY + rope(x) - 1, SNOW[5]);
  }
  a.hangs = Object.fromEntries(Object.entries(CLOTHES).map(([id, { x }]) => [id, [x, rope(x)]]));
  return a;
}

/** What they are made of: the colours each has on the buddy (lib/buddy/art.js), and some that are lighter or darker than those. */
const COLOURS = {
  p: '#ff9c8a', r: '#e2544c', R: '#a5303b', s: '#ffc9b4', 3: '#4a57a8', 1: '#2c336c', 2: '#1b1f48', l: '#b4f5e2', u: '#4fdcb8', U: '#2b9c93', V: '#1f7272',
  n: '#97643e', N: '#603c28', w: '#ffffff', i: '#aeeaf7', o: '#8a94ac', P: '#c4a5f7', q: '#9a70e4', Q: '#5e3eab', f: '#fff4bd', y: '#ffe071', g: '#f3c548', G: '#b57d20',
};
/**
 * Its clothes, in the order they hang there: the column [x] of each from the first post, where its [pegs] are beside that, how
 * many rows under the rope it begins, and what it looks like.
 */
const CLOTHES = {
  bow: {
    x: 11, pegs: [0], from: 0,
    rows: [
      'pp.........rr',
      'prrr.....rrrR',
      'prrrrr.rrrrrR',
      'prrrrpprrrrRR',
      'rrrrRprrRrrRR',
      'rrrrRrrRRrrRR',
      'rrrRR.R.RRrRR',
      'rrR.......RRR',
      'rR.........RR',
    ],
  },
  scarf: {
    x: 25, pegs: [-2, 2], from: -1,
    rows: [
      'prrrrrrR',
      'prrrrrRR',
      'sssssRRR',
      'prrrrRRR',
      'prrrrRRR',
      'prrrrRpp',
      'prrrrRRR',
      'sssssRRR',
      'prrrrRRR',
      'prrrrRRR',
      'prrrrRpp',
      'prrrrRRR',
      'sssssRRR',
      'prrrrRRR',
      'prrrrR.R',
      'prrrrR..',
      'prrrrR..',
      'sssssR..',
      'prrrrR..',
      'r.r.r...',
    ],
  },
  hat: {
    x: 38, pegs: [0], from: 1,
    rows: [
      '...3333332...',
      '...3111112...',
      '...3111112...',
      '...3111112...',
      '...3111112...',
      '...3111112...',
      '...3111112...',
      '...prrrrrR...',
      '...rrrrrRR...',
      '.33331111122.',
      '3331111111222',
      '.22222222222.',
    ],
  },
  cap: {
    x: 54, pegs: [-5, 4], from: 0,
    rows: [
      '......VV.....',
      '......VV.....',
      '...uuuUUuu...',
      '.llluuuuuuuU.',
      'llluuuuuuuuUU',
      'lluuuuuuuuuUU',
      'uuuuuuuuuuUUU',
      '.uuuuuuuUUUU.',
      '..VVVVVVVVV..',
      '...VVVVVVV...',
    ],
  },
  spectacles: {
    x: 71, pegs: [0], from: 1,
    rows: [
      '.......o.......',
      '.......o.......',
      '.nnnn..o..nnnn.',
      'nwwiin.o.nwwiin',
      'nwiiinnnnnwiiin',
      'niiiiN...niiiiN',
      'niiiiN...niiiiN',
      '.nNNN.....nNNN.',
    ],
  },
  cloak: {
    x: 89, pegs: [-3, 2], from: 0,
    rows: [
      '...PP....qQ...',
      '...PqqqqqqQ...',
      '...PqqgygqQ...',
      '..PPqqGgGqqQ..',
      '..PqqqqQqqqQ..',
      '..PqPqqQqqPQ..',
      '.PPqPqqQqqPqQ.',
      '.PqqPqqQqqPqQ.',
      '.PqqPqqQqqPqQ.',
      '.PqPqqqQqqqPQ.',
      '.PqPqqqQqqqPqQ',
      'PPqPqqqQqqqPqQ',
      'PqqPqqqQqqqPqQ',
      'PqqPqqqQqqqPqQ',
      'PqPqqqqQqqqqPQ',
      'PqPqqqqQqqqqPQ',
      'PqPqqqqQqqqqPQ',
      'PPPPPPPQPPPPPQ',
      '.QQQQQQQQQQQQ.',
    ],
  },
  heirloom: {
    x: 103, pegs: [0], from: 0,
    rows: [
      '....g....',
      '...g.G...',
      '..g...G..',
      '.g.....G.',
      '.g.....G.',
      'g.......G',
      'g.......G',
      '.g.....G.',
      '..g...G..',
      '...gyG...',
      '..fyyyG..',
      '.fyrrryG.',
      '.yyrprgG.',
      '.yyrrRgG.',
      '..yggGG..',
      '...GGG...',
    ],
  },
  circlet: {
    x: 117, pegs: [0], from: 0,
    rows: [
      '....GGGGG....',
      '..GG.....GG..',
      '.G.........G.',
      'gG.........GG',
      'fgg..prr..gGG',
      'fyyggrrRggyGG',
      '.fyyyrrRyyGG.',
      '..gyygRgyGG..',
      '....gGGGG....',
    ],
  },
};

/** A peg, with the rope at ([x], [y]). */
const peg = (a, x, y) => { for (let k = -2; k <= 2; k++) for (const side of [0, 1]) { const c = tone(R.wood, (k < 1 ? 5 : 4) - side); a.set(x + side, y + k, c, byNight(c)); } };
/** The room there is round a place on the rope: to each side, above it, and below. */
const [SIDE, OVER, UNDER] = [12, 4, 24];
const pegsOf = (id) => (a) => { for (const dx of CLOTHES[id].pegs) peg(a, SIDE + dx, OVER + rope(CLOTHES[id].x + dx) - rope(CLOTHES[id].x)); };
/** What goes to and fro is so many columns further along at its lower end, in the pictures one after the other. */
const SWAYS = [-2, -1, 0, 1, 2];
/** One of its clothes as it hangs on the rope, which is the row its foot is on. */
function hanging(id) {
  const { rows, from } = CLOTHES[id];
  const long = rows.length + from;
  return SWAYS.map((sway) => {
    const a = board(2 * SIDE + 1, OVER + UNDER, [SIDE, OVER], (b) => rows.forEach((row, y) => {
      const along = SIDE - (row.length >> 1) + Math.round(sway * (Math.max(0, y + from) / long) ** 1.3);
      [...row].forEach((c, x) => b.set(along + x, OVER + from + y, COLOURS[c] || null));
    }));
    a.cells.forEach((c, i) => { if (c) a.dark.set(i, byNight(c)); });
    pegsOf(id)(a);
    return a;
  });
}

/** All that is to be drawn of it: the line, and for each of its clothes that and its pegs. */
const clothesline = () => ({
  line: line(false), 'line snow': line(true),
  ...Object.fromEntries(Object.keys(CLOTHES).flatMap((id) => [[`pegs ${id}`, board(2 * SIDE + 1, OVER + UNDER, [SIDE, OVER], pegsOf(id), false)], [`hanging ${id}`, hanging(id)]])),
});

module.exports = { clothesline };
