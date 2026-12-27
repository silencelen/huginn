'use strict';
/**
 * Small things that go about the garden: what a new work looks like in somebody's hands on the way to its
 * house, the instruments, and the flag that is up on a house until its person has seen what is new in there;
 * the blanket an egg lies in, with its lamp; who comes by on a busy day, and on a slow one; and the cloud over the head
 * of somebody who tells of something, or thinks of it.
 */

const { DAY: T, NIGHT, Board, mix } = require('./land');
const C = require('./postcards');
const { thought, found, FOUND_FOOT } = require('./thoughts');

/** No picture that is carried is larger than this in either direction, without its frame. */
const HANDY = 20;

/** Every [step]th pixel of a picture kept as rows of letters, and one at least of what is less wide or high than that. */
function smaller({ palette, rows }, step) {
  const some = (list) => (list.length < step ? [list[list.length >> 1]] : list.filter((_, i) => i % step === step >> 1));
  return { palette, rows: some(rows).map((row) => some([...row]).join('')) };
}

/** What a tune is played on, with its left upper corner at 0, 0: { size: [wide, tall], draw }. */
const INSTRUMENTS = {
  'music box': {
    size: [19, 15],
    draw({ box, put }) {
      box(1, 0, 15, 6, T.line); box(2, 1, 13, 4, T.red[1]); box(2, 1, 13, 1, T.red[0]);
      box(0, 6, 17, 9, T.line); box(1, 8, 15, 6, T.bark[1]); box(1, 8, 15, 1, T.bark[0]); box(1, 13, 15, 1, T.bark[2]);
      box(3, 5, 11, 3, T.gold[1]); box(3, 5, 11, 1, T.gold[0]);
      for (const x of [4, 7, 9, 12]) put(x, 6, T.gold[2]);
      box(17, 10, 2, 1, T.gold[2]); box(18, 8, 1, 3, T.gold[2]);
    },
  },
  console: {
    size: [13, 18],
    draw({ box, put }) {
      box(0, 0, 13, 18, T.line); box(1, 1, 11, 16, '#dcd8cc'); box(1, 1, 11, 1, '#f3f0e6'); box(1, 16, 11, 1, '#b9b4a4');
      box(2, 2, 9, 7, T.line); box(3, 3, 7, 5, '#a9c950');
      for (const [x, y] of [[4, 6], [5, 5], [6, 4], [7, 5], [8, 6]]) put(x, y, '#3f6b2c');
      box(3, 11, 3, 1, T.line); box(4, 10, 1, 3, T.line);
      put(8, 12, T.red[1]); put(10, 11, T.red[1]);
      box(8, 14, 3, 1, '#b9b4a4');
    },
  },
  flute: {
    size: [24, 5],
    draw({ box, put }) {
      box(0, 0, 24, 5, T.line); box(1, 1, 22, 3, '#dfe6ee'); box(1, 1, 22, 1, '#ffffff'); box(1, 3, 22, 1, '#a9b6c6');
      for (const x of [2, 19]) box(x, 1, 1, 3, T.gold[1]);
      for (const x of [6, 10, 12, 14, 16]) put(x, 2, T.line);
    },
  },
};

/** The same as a sign under a tune on the wall: no higher than six rows, around column [x] from row [y] on. */
const EMBLEMS = {
  'music box'({ box, put }, x, y) { box(x - 4, y, 8, 5, T.line); box(x - 3, y + 1, 6, 1, T.gold[1]); box(x - 3, y + 2, 6, 2, T.red[1]); box(x + 4, y + 2, 2, 1, T.gold[2]); put(x + 5, y + 1, T.gold[2]); },
  console({ box, put }, x, y) { box(x - 3, y, 6, 6, T.line); box(x - 2, y + 1, 4, 2, '#a9c950'); box(x - 2, y + 3, 4, 2, '#dcd8cc'); put(x - 1, y + 4, T.line); put(x + 1, y + 3, T.red[1]); },
  flute({ box, put }, x, y) { box(x - 7, y + 1, 14, 3, T.line); box(x - 6, y + 2, 12, 1, '#eef2f7'); put(x - 5, y + 2, T.gold[1]); for (const dx of [-2, 0, 2]) put(x + dx, y + 2, T.line); },
};

/** What each kind of work is in the hands: a board as large as it. [cover] is the colour a text has on its shelf. */
const HELD = {
  text(work, cover) {
    const b = new Board(15, 18);
    b.box(0, 0, 15, 18, T.line);
    b.box(1, 1, 13, 16, cover);
    b.box(1, 1, 2, 16, mix(cover, T.line, 0.3));
    b.box(3, 1, 11, 1, mix(cover, '#ffffff', 0.35));
    b.box(3, 16, 11, 1, T.wall[0]);
    b.box(5, 4, 7, 5, T.wall[0]);
    b.box(6, 5, 5, 1, T.gold[2]);
    b.box(6, 7, 3, 1, T.gold[2]);
    b.box(5, 12, 7, 1, T.gold[1]);
    return b;
  },
  painting(work) {
    const it = smaller(work, Math.ceil(Math.max(work.rows.length, work.rows[0].length) / HANDY));
    const scale = Math.max(it.rows.length, it.rows[0].length) * 2 <= HANDY ? 2 : 1;
    const [wide, tall] = [it.rows[0].length * scale, it.rows.length * scale];
    const b = new Board(wide + 6, tall + 6);
    b.box(0, 0, wide + 6, tall + 6, T.line);
    b.box(1, 1, wide + 4, tall + 4, T.gold[1]);
    b.box(1, tall + 4, wide + 4, 1, T.gold[2]);
    b.box(3, 3, wide, tall, T.wall[0]);
    b.picture(it, 3, 3, scale);
    return b;
  },
  tune(work) {
    const { size, draw } = INSTRUMENTS[work.instrument];
    const b = new Board(...size);
    draw(b);
    return b;
  },
  postcard(work) {
    const it = smaller(C.picture(work), 2);
    const b = new Board(it.rows[0].length + 4, it.rows.length + 4);
    b.box(0, 0, b.wide, b.tall, T.line);
    b.box(1, 1, b.wide - 2, b.tall - 2, T.wall[0]);
    b.picture(it, 2, 2);
    return b;
  },
};
/** [work] as somebody carries it: { wide, tall, palette, rows }. */
function held(work, cover) {
  const b = HELD[work.kind](work, cover);
  return { wide: b.wide, tall: b.tall, ...b.soften().pack() };
}

// ---- the flag ------------------------------------------------------------------------------------------------------

/** Boards of one size as the frames of a sheet, with one palette for all of them. */
function framed(boards) {
  const [{ wide, tall }] = boards;
  const all = new Board(wide, tall * boards.length);
  boards.forEach((b, i) => all.lay(b.soften(), 0, i * tall));
  const { palette, rows } = all.pack();
  return { palette, frames: boards.map((_, i) => rows.slice(i * tall, (i + 1) * tall)) };
}

const FLAG = 18;
/** Where its pole stands on a roof, in its picture. */
const FOOT = [2, FLAG - 1];
const POLE = 14;
const WAVES = 8;
const UP = 7;

/**
 * The flag, blowing (now, a loop), and going up (up, once): a sheet as a buddy's (frames.js), and the
 * pixel its pole stands on.
 */
function flagSheet(night) {
  const dim = (c) => (night ? mix(c, '#0c1027', 0.22) : c);
  const [light, red, dark, pole] = ['#ff6f5e', T.red[1], T.red[2], T.line].map(dim);
  const boards = [];
  const draw = (wave, high) => {
    const b = new Board(FLAG, FLAG);
    const top = FOOT[1] - Math.round(POLE * high);
    b.box(FOOT[0], top, 1, FOOT[1] - top + 1, pole);
    for (let i = 0; i < 11; i++) {
      const y = top + Math.round(1.2 * Math.sin((wave / WAVES) * 2 * Math.PI - i * 0.7) * (i / 10));
      const tall = Math.max(1, 7 - Math.round(i * 0.55));
      b.box(FOOT[0] + 1 + i, y, 1, Math.min(tall + 1, FOOT[1] - y), dark);
      b.box(FOOT[0] + 1 + i, y, 1, Math.min(tall, FOOT[1] - y), i % 5 < 3 ? light : red);
    }
    return boards.push(b) - 1;
  };
  const now = Array.from({ length: WAVES }, (_, i) => [draw(i, 1), 134]);
  const up = Array.from({ length: UP }, (_, i) => [draw(i, (i + 1) / (UP + 1)), 100]);
  return { size: FLAG, foot: FOOT, ...framed(boards), clips: { now, up } };
}

// ---- an egg's blanket and its lamp ---------------------------------------------------------------------------------

const COSY = 76;
/** The pixel the egg stands on, in their picture. */
const COSY_FOOT = [20, 56];
/** The lamp stands so far beside the egg. */
const BESIDE = 27;
const STRIPES = [T.red[1], '#fffaf0', T.teal[1], T.gold[1]];
/** Rings of light, the widest first: how far they go, and how much of it. */
const LIGHT = [[28, 0.1], [20, 0.13], [13, 0.17]];

/** [colour] with so much of it there: two letters more. */
const thin = (colour, share) => `${colour}${Math.round(Math.min(1, share) * 255).toString(16).padStart(2, '0')}`;

/**
 * The blanket an egg lies in and the lamp beside it, painted over the egg: a sheet as the flag's. It has [now], in
 * which the lamp is lit at night and only glimmers by day, and [lit], once: it lights up, and goes down again.
 */
function cosySheet(night) {
  const [fx, fy] = COSY_FOOT;
  const dim = (c) => (night ? mix(c, '#0c1027', 0.3) : c);
  const boards = [];
  const draw = (bright) => {
    const b = new Board(COSY, COSY);
    const [x, y] = [fx + BESIDE, fy + 1];
    // One ring lies on the next, so the inner ones are added up: a picture has one colour in each pixel.
    let share = 0;
    if (bright > 0) for (const [r, much] of LIGHT) { share += much * bright; b.oval(x, y - 9, r, r, thin('#ffe071', share)); }
    for (let j = 0; j < 9; j++) { const half = Math.round(17 * Math.sqrt(Math.max(0, 1 - ((j - 2) / 8) ** 2))); b.box(fx - half - 1, fy - 7 + j, half * 2 + 2, 1, T.line); }
    for (let j = 1; j < 8; j++) {
      const half = Math.round(17 * Math.sqrt(1 - ((j - 2) / 8) ** 2)) - 1;
      for (let i = -half; i < half; i++) b.put(fx + i, fy - 7 + j, dim(j === 1 ? STRIPES[1] : STRIPES[((i + 40) >> 2) % 4]));
    }
    const glass = bright > 0.7 ? ['#fff4bd', '#ffffff'] : bright > 0.2 ? ['#ffd866', '#fff4bd'] : ['#e6d9ae', '#fff4bd'];
    b.box(x - 5, y - 15, 10, 15, T.line);
    b.box(x - 3, y - 19, 6, 1, T.line);
    b.box(x - 4, y - 18, 1, 3, T.line);
    b.box(x + 3, y - 18, 1, 3, T.line);
    b.box(x - 4, y - 14, 8, 2, dim(T.gold[2]));
    b.box(x - 4, y - 2, 8, 1, dim(T.gold[2]));
    b.box(x - 4, y - 12, 8, 10, glass[0]);
    b.box(x - 1, y - 9, 2, 5, glass[1]);
    return boards.push(b) - 1;
  };
  const rest = night ? [0.55, 0.62, 0.52, 0.6] : [0, 0];
  const now = rest.map((k, i) => [draw(k), [900, 420, 700, 380][i]]);
  const up = [0.35, 0.7, 1, 1.25].filter((k) => k > rest[0]).map((k) => [draw(k), 90]);
  const full = draw(1.4);
  const down = [1.1, 0.85, 0.7, 0.35].filter((k) => k > rest[0]).map((k) => [draw(k), 170]);
  return { size: COSY, foot: COSY_FOOT, ...framed(boards), clips: { now, lit: [...up, [full, 3_200], ...down] } };
}

// ---- while it is away ----------------------------------------------------------------------------------------------

const SIGN = 32;
/** The board on its two hooks, by how far the wind has it: every row of it hangs a little further than the one above. */
const SWINGS = [0, 1, 2];

/** What a sign shows: a suitcase, around column [x], its foot on row [y]. */
function suitcase({ box, put }, c, x, y) {
  box(x - 2, y - 9, 5, 1, c.line); box(x - 2, y - 8, 1, 1, c.line); box(x + 2, y - 8, 1, 1, c.line);
  box(x - 6, y - 7, 13, 8, c.line);
  box(x - 5, y - 6, 11, 6, c.red[1]); box(x - 5, y - 6, 11, 1, c.red[0]); box(x - 5, y - 1, 11, 1, c.red[2]);
  for (const dx of [-3, 3]) box(x + dx, y - 6, 1, 6, c.gold[1]);
  // A heart stuck on it.
  for (const [dx, dy] of [[-1, 0], [1, 0], [-1, 1], [0, 1], [1, 1], [0, 2]]) put(x + dx, y - 5 + dy, '#fffaf0');
}

/**
 * The sign that stands at its place while it is on a journey: a sheet as a buddy's (frames.js), which stands where that
 * would stand. The wind has hold of its board, and more so when somebody touches it.
 */
function awaySheet(night) {
  const c = night ? NIGHT : T;
  const boards = [];
  const known = new Map();
  const draw = (swing) => {
    if (known.has(swing)) return known.get(swing);
    const b = new Board(SIGN, SIGN);
    b.box(4, 3, 4, 28, c.line); b.box(5, 4, 2, 26, c.bark[1]); b.box(5, 4, 1, 26, c.bark[0]);
    b.box(2, 5, 27, 4, c.line); b.box(3, 6, 25, 2, c.bark[1]); b.box(3, 6, 25, 1, c.bark[0]);
    // Its post looks the same wherever the wind has the board.
    b.soften();
    const board = new Board(SIGN, SIGN);
    board.box(9, 11, 19, 16, c.line);
    board.box(10, 12, 17, 14, c.sand[1]); board.box(10, 12, 17, 1, c.sand[0]); board.box(10, 25, 17, 1, c.sand[2]);
    suitcase(board, c, 18, 23);
    board.soften();
    // Its hooks stay where they are: a row further down hangs further out.
    for (let y = 9; y < 27; y++) {
      const off = Math.round((swing * (y - 8)) / 18);
      if (y < 11) for (const x of [12, 24]) b.put(x + off, y, c.line);
      else for (let x = 9; x < 28; x++) { const colour = board.cells[y * SIGN + x]; if (colour) b.put(x + off, y, colour); }
    }
    known.set(swing, boards.push(b) - 1);
    return boards.length - 1;
  };
  const by = (steps) => steps.map(([swing, ms]) => [draw(swing), ms]);
  const [still, a, far] = SWINGS;
  const wind = by([[still, 1800], [a, 320], [still, 260], [-a, 320], [still, 1500], [a, 320], [still, 260]]);
  const touched = by([[a, 90], [far, 150], [a, 90], [still, 80], [-a, 90], [-far, 150], [-a, 90], [still, 90], [a, 170], [still, 130], [-a, 200], [still, 260]]);
  return { size: SIGN, ...framed(boards), clips: { now: wind, walk: wind, petted: touched, poked: touched } };
}

const BUNDLE = { wide: 28, tall: 32, foot: [6, 31] };

/** What it has over its shoulder when it comes home, all of it tied up in a cloth: for one that heads left and stands on its [foot]. */
function bundle() {
  const b = new Board(BUNDLE.wide, BUNDLE.tall);
  const [fx, fy] = BUNDLE.foot;
  for (let i = 0; i < 20; i++) { const y = fy - 13 - Math.floor(i * 0.62); b.box(fx - 3 + i, y - 1, 1, 3, T.line); if (i && i < 19) b.put(fx - 3 + i, y, T.bark[1]); }
  const cloth = new Board(b.wide, b.tall);
  const [x, y] = [fx + 14, fy - 17];
  cloth.oval(x, y, 5.6, 5.4, T.red[1]);
  cloth.oval(x - 1.5, y - 1.5, 2.8, 2.4, T.red[0]);
  for (const [dx, dy] of [[-4, 1], [-1, -4], [2, -2], [-1, 1], [3, 2], [0, 4]]) cloth.put(x + dx, y + dy, '#fffaf0');
  // It is knotted round the stick, and its two ends stand up.
  for (let i = 0; i < 4; i++) { cloth.box(x - 1 - i, y - 6 - i, 2, 2, T.red[1]); cloth.box(x + i, y - 6 - i, 2, 2, T.red[2]); }
  cloth.outline(T.line);
  b.lay(cloth);
  return { wide: b.wide, tall: b.tall, foot: BUNDLE.foot, ...b.soften().pack() };
}

// ---- who comes by --------------------------------------------------------------------------------------------------

const GUEST = 22;
/** A guest stands here in its picture; one that flies has the middle of its body there. */
const GUEST_FOOT = [11, 18];

/** Each guest's own frames: [ms, draw], with (0, 0) where its foot is. All of them head left. */
const GUESTS = {
  bee: [0, 1].map((up) => [70, ({ box }) => {
    box(-3, -1, 6, 4, T.line);
    box(-2, 0, 4, 2, T.gold[1]);
    box(-1, 0, 1, 2, T.line);
    box(1, 0, 1, 2, T.line);
    box(-1, up ? -3 : -2, 2, 2, '#ffffff');
  }]),
  butterfly: [0, 1].map((open) => [160, ({ box }) => {
    box(0, -2, 1, 5, T.line);
    if (open) for (const s of [-1, 1]) { box(s < 0 ? -3 : 1, -3, 3, 3, '#ffb45e'); box(s < 0 ? -2 : 1, 0, 2, 2, '#e8862a'); box(s < 0 ? -3 : 3, -3, 1, 1, '#fff4bd'); }
    else { box(-1, -3, 1, 5, '#ffb45e'); box(1, -3, 1, 5, '#e8862a'); }
  }]),
  snail: [0, 1].map((long) => [700, ({ box }) => {
    box(-9 - long, -2, 17 + long, 4, T.line);
    box(-3, -9, 9, 8, T.line);
    box(-4, -8, 11, 6, T.line);
    box(-9 - long, -6, 1, 4, T.line);
    box(-6 - long, -6, 1, 4, T.line);
    box(-8 - long, -1, 15 + long, 2, '#e9c9a0');
    box(-2, -8, 7, 6, '#b06a4a');
    box(-3, -7, 9, 4, '#b06a4a');
    box(-1, -7, 4, 1, '#e39a6e');
    box(-1, -7, 1, 3, '#e39a6e');
    box(1, -5, 2, 1, '#e39a6e');
  }]),
  // It pecks now and then.
  robin: [[1_300, 0], [160, 1], [200, 0], [160, 1]].map(([ms, down]) => [ms, ({ box, oval }) => {
    oval(0, -5, 6, 5.5, T.line);
    oval(0, -5, 5, 4.5, '#8a6a4f');
    const y = down ? -5 : -10;
    oval(-3, y, 4.6, 4.4, T.line);
    oval(-3, y, 3.6, 3.4, '#8a6a4f');
    oval(-4, y + 2, 3, 2.6, '#e8683a');
    oval(-3, -4, 3, 2.6, '#e8683a');
    box(-5, y - 1, 1, 1, T.line);
    box(-8, y, 2, 1, T.gold[1]);
    box(4, -7, 4, 2, T.line);
    box(4, -7, 3, 1, '#6d503a');
    box(-2, 0, 1, 2, T.line);
    box(1, 0, 1, 2, T.line);
  }]),
};

/** All that come by, each a clip of its own: a sheet as the flag's. They are seen by day only. */
function guestSheet() {
  const boards = new Map();
  const clips = {};
  for (const [kind, frames] of Object.entries(GUESTS)) {
    clips[kind] = frames.map(([ms, draw]) => {
      const b = new Board(GUEST, GUEST);
      const [fx, fy] = GUEST_FOOT;
      const at = (pen) => (x, y, ...rest) => b[pen](x + fx, y + fy, ...rest);
      draw({ box: at('box'), oval: at('oval') });
      const as = b.cells.join();
      if (!boards.has(as)) boards.set(as, b);
      return [[...boards.keys()].indexOf(as), ms];
    });
  }
  return { size: GUEST, foot: GUEST_FOOT, ...framed([...boards.values()]), clips };
}

// ---- what it thinks of -----------------------------------------------------------------------------------------------

/** A cloud: how large, and the box in it for what it holds. */
const CLOUD = { wide: 58, tall: 60, x: 29, y: 24, foot: [36, 59] };
const ROOM_IN_IT = 26;

/** [b], a small picture, in a cloud whose lower end is over somebody's head: { wide, tall, foot, palette, rows }. */
function inCloud(it) {
  const b = new Board(CLOUD.wide, CLOUD.tall);
  const { x, y } = CLOUD;
  for (const [grow, colour] of [[1, T.line], [0, '#ffffff']]) {
    for (const [dx, dy, rx, ry] of [[0, 0, 22, 18], [-14, -6, 12, 11], [14, 5, 12, 11], [12, -8, 12, 10], [-13, 7, 11, 10]]) b.oval(x + dx, y + dy, rx + grow, ry + grow, colour);
    b.oval(x + 6, y + 25, 4 + grow, 3 + grow, colour);
    b.oval(x + 9, y + 31, 2.4 + grow, 2 + grow, colour);
  }
  b.lay(it.soften(), x - (it.wide >> 1), y - (it.tall >> 1));
  return { wide: b.wide, tall: b.tall, foot: CLOUD.foot, ...b.soften().pack() };
}
/** Somebody tells of [work], or has this [thought] (thoughts.js) on its mind. */
const tale = (work, cover) => inCloud(HELD[work.kind](work, cover));
const thinks = (id) => inCloud(thought(id));

/** Something it brings home, in its hands: { wide, tall, foot, palette, rows }. */
function brought(thing, night) {
  const b = found(thing, night ? NIGHT : T, night);
  return { wide: b.wide, tall: b.tall, foot: FOUND_FOOT, ...b.soften().pack() };
}

module.exports = { INSTRUMENTS, EMBLEMS, ROOM_IN_IT, framed, held, flagSheet, cosySheet, guestSheet, awaySheet, bundle, tale, thinks, brought };
