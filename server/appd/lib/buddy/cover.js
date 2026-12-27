'use strict';
/**
 * The cover of a buddy's book (book.js): teal cloth, a little worn towards its foot, with two lines of gold round it, and in a ring the
 * buddy itself. The words on it are not in this picture: they are letters, and whoever shows it has their own.
 */

const { speck } = require('./rng');
const { Board, mix } = require('./land');
const RAMPS = require('./ramps');
const FR = require('./frames');

/** So many pixels it is wide and high, the shape of a page of the book. */
const [WIDE, TALL] = [100, 142];
/** The columns of its back, and the middle one of what is right of that. */
const BACK = 9;
const MIDDLE = (BACK + WIDE) >> 1;
/** The middle of the ring, and how far it reaches from there. */
const RING = [MIDDLE, 56, 25];

/** Four sides, so [thick], lit from the left upper corner. */
function sides(box, x, y, wide, tall, thick, lit, dim) {
  box(x + wide - thick, y, thick, tall, dim);
  box(x, y + tall - thick, wide, thick, dim);
  box(x, y, wide, thick, lit);
  box(x, y, thick, tall, lit);
}
/** All that is no further than [r] pixels from one. */
function disc(b, cx, cy, r, colour) {
  for (let y = -r; y <= r; y++) { const half = Math.floor(Math.sqrt((r + 0.4) ** 2 - y * y)); b.box(cx - half, cy + y, 2 * half + 1, 1, colour); }
}
/** From 0 to 1, going over softly from one square to the next. */
const ease = (t) => t * t * (3 - 2 * t);
function soft(x, y) {
  const [i, j] = [Math.floor(x), Math.floor(y)];
  const u = ease(x - i);
  const over = speck(i, j) * (1 - u) + speck(i + 1, j) * u;
  const under = speck(i, j + 1) * (1 - u) + speck(i + 1, j + 1) * u;
  return over + (under - over) * ease(y - j);
}

/** The cloth all of them are bound in, with its lines and its ring: its colours, once it is woven. */
let cloth = null;
let weaving = null;
async function weave() {
  const { teal, gold } = RAMPS;
  const b = new Board(WIDE, TALL);
  const fresh = mix(teal[2], teal[3], 0.6);
  for (let y = 0; y < TALL; y++) {
    if (y % 10 === 9) await new Promise(setImmediate);
    for (let x = 0; x < WIDE; x++) {
      const worn = soft(x / 6, y / 6) * 0.6 + soft(x / 2.7 + 40, y / 2.7) * 0.4 > 0.94 - (y / TALL) * 0.4;
      b.cells[y * WIDE + x] = x === BACK ? teal[0] : x < BACK ? teal[x === 2 ? 2 : 1] : worn ? teal[2] : fresh;
    }
  }
  for (const [off, lit, dim] of [[5, gold[4], gold[3]], [8, gold[3], gold[2]]]) sides(b.box, BACK + off, off, WIDE - BACK - 2 * off + 1, TALL - 2 * off, 1, lit, dim);
  const [cx, cy, r] = RING;
  disc(b, cx, cy + 1, r, teal[1]);
  disc(b, cx, cy, r, gold[4]);
  disc(b, cx, cy, r - 2, teal[2]);
  b.oval(cx, cy + 16, 11, 2.4, teal[1]);
  cloth = b.cells;
}
/** Has it woven, if nobody has yet: some rows at a time, so that the loop is free in between. To wait for before the first bookCover(). */
const woven = () => { weaving ||= weave(); return weaving; };

/** The cover for whoever [look]s so and [wears] that (sprite.js), as a board. */
function bookCover(look, wears) {
  const b = new Board(WIDE, TALL);
  b.cells = cloth.slice();
  b.picture(FR.still(look, { pose: 'idle', mood: 'glad', ...wears }), RING[0] - 16, RING[1] - 16);
  return b;
}

module.exports = { WIDE, TALL, MIDDLE, sides, woven, bookCover };
