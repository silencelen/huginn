'use strict';
/**
 * A tune as somebody can play it: notes on staves, drawn in pixels.
 *
 * It has no bars, for a buddy counts none: every note is as long as it looks, a sharp or a flat is for the one note it stands before, and
 * two lines are its end. A tune that is all high or all low is written an octave off, as its clef says with a small 8.
 */

const { Board } = require('./land');
const { cuts } = require('../pdf');

/** Rows from one line of a stave to the next, and from its first to its last. */
const GAP = 4;
const TALL = 4 * GAP;
/** What it is drawn with. A head is as wide as the first row of [full]. */
const SHAPES = {
  clef: ['.....xx....', '....xxxx...', '....x..xx..', '...xx..xx..', '...xx..xx..', '...xx..xx..', '...xx.xxx..', '...xx.xx...', '...xxxxx...', '...xxxx....', '..xxxx.....', '.xxxx......', '.xxx.x.....', 'xxx..x.....', 'xx...xxxx..',
    'xx..xxxxxx.', 'xx.xx.x..xx', 'xx.xx.x..xx', 'xx.xx.xx.xx', 'xx..x..x.xx', '.xx....xxx.', '..xxxxxxx..', '....xxxx...', '.......x...', '..xx...x...', '.xxxx..x...', '.xxxx.xx...', '..xxxxx....', '...xxx.....'],
  eight: ['xxx', 'x.x', 'xxx', 'x.x', 'xxx'],
  '#': ['.x.x.', '.x.x.', 'xxxxx', '.x.x.', 'xxxxx', '.x.x.', '.x.x.'],
  b: ['x...', 'x...', 'x...', 'x...', 'x.x.', 'xx.x', 'x..x', 'x.x.', 'xx..'],
  full: ['.xxxx', 'xxxxx', 'xxxx.'],
  hollow: ['.xxxx', 'x...x', 'xxxx.'],
  1: ['x...', 'xx..', '.xx.', 'x.xx', 'xx.x', '.xxx', '..xx', '...x', '...x', '..x.'],
  2: ['x...', 'xx..', '.xx.', '..xx', '...x', '...x', '..x.'],
  rest1: ['.xx..x', '.xx..x', '..xxx.', '....x.', 'xx..x.', 'xx.x..', '.xxx..', '...x..', '..x...', '..x...'],
  rest2: ['xx..x', 'xx..x', '.xxx.', '...x.', '..x..', '..x..', '.x...'],
  rest4: ['.x...', '.xx..', '..xx.', '..xxx', '.xxx.', '.xx..', '..x..', '..xx.', '.xxxx', 'xx...', 'x....', '.xx..'],
  rest8: ['xxxxxxx', 'xxxxxxx'],
};
/** Which rest there is for so many sixteenths, and in which row under the first line it begins. A half and a quarter more are a dot. */
const RESTS = { 1: ['rest1', 4], 2: ['rest2', 5], 3: ['rest2', 5], 4: ['rest4', 2], 6: ['rest4', 2], 8: ['rest8', 6] };
/** How much room there is after a note or a rest, by how long it is, and how much there has to be: a flag is there too. */
const AFTER = { 1: 7, 2: 8, 3: 8, 4: 11, 6: 13, 8: 18 };
const LEAST = 6;
const STEM = 12;
const HEAD = SHAPES.full[0].length;
/** The columns the clef takes, and those after the last note. */
const CLEF = 17;
const END = 9;

/** How many steps of the scale [pitch] is over the lowest line of a stave, which is E4. */
const stepOf = (pitch) => 7 * Number(pitch.at(-1)) + 'CDEFGAB'.indexOf(pitch[0]) - 30;
/** By how many octaves the tune is written off, so that as little as can be is far from the lines. */
function octaveOf(steps) {
  const far = (o) => steps.reduce((sum, s) => sum + Math.max(0, -(s - 7 * o), s - 7 * o - 8), 0);
  return [0, -1, 1].reduce((best, o) => (far(o) < far(best) ? o : best));
}

/**
 * The staves of a tune, none wider than [most] columns, in these colours: { ink, line, paper }.
 * @returns [{ wide, tall, foot, draw }]: `foot` is the row of its lowest line, and draw() a board with all of it
 */
function staves(tune, most, { ink, line, paper }) {
  const octave = octaveOf(tune.notes.filter(([p]) => p !== 'rest').map(([p]) => stepOf(p)));
  const all = tune.notes.map(([pitch, long]) => {
    const [rest, lead, dot] = [pitch === 'rest', '#b'.includes(pitch[1]) ? SHAPES[pitch[1]][0].length + 1 : 0, long === 3 || long === 6 ? 4 : 0];
    const body = rest ? SHAPES[RESTS[long][0]][0].length : HEAD;
    return { rest, long, step: rest ? 4 : stepOf(pitch) - 7 * octave, sign: rest ? null : { '#': '#', b: 'b' }[pitch[1]], lead, body, wide: lead + body + dot + AFTER[long] };
  });
  // As much room as there can be between them, but less of it where the last stave would be for a few notes only.
  const ways = [1, 0.85, 0.7].map((dense) => sharedOut(all.map((n) => ({ ...n, wide: n.wide - AFTER[n.long] + Math.max(LEAST, Math.round(AFTER[n.long] * dense)) })), most));
  const { notes, pieces, upTo } = ways.find((w) => w.last >= 0.4 || w.pieces.length === 1) || ways[0];
  return pieces.map(([from, to]) => {
    const last = to === notes.length;
    const long = upTo[to] - upTo[from];
    return stave(notes.slice(from, to), { wide: last ? CLEF + long + END : most, more: last ? 0 : (most - CLEF - END - long) / (to - from), octave, last, ink, line, paper });
  });
}
/** [notes] shared out over staves of [most] columns, and how full the last of them is. */
function sharedOut(notes, most) {
  const upTo = [0];
  notes.forEach((n, i) => upTo.push(upTo[i] + n.wide));
  const room = most - CLEF - END;
  const pieces = cuts(notes.length, (from, to) => {
    const left = room - (upTo[to] - upTo[from]);
    return left < 0 && to - from > 1 ? null : to < notes.length ? left ** 2 : 0;
  });
  return { notes, pieces, upTo, last: (upTo.at(-1) - upTo[pieces.at(-1)[0]]) / room };
}

/** One of them: [notes] with so many [more] columns after each. */
function stave(notes, { wide, more, octave, last, ink, line, paper }) {
  const row = (step) => TALL - (step * GAP) / 2;
  // It is as high as all of it: its clef, and every note with its stem, or with a flat over its head or a sharp under it.
  const heads = notes.filter((n) => !n.rest).map((n) => row(n.step));
  const top = Math.min(-6 - (octave > 0 ? 6 : 0), ...heads.map((y) => y - (y > TALL / 2 ? STEM : 6)));
  const tall = Math.max(TALL + 7 + (octave < 0 ? 6 : 0), ...heads.map((y) => y + (y > TALL / 2 ? 4 : STEM))) - top + 1;
  function draw() {
    const b = new Board(wide, tall, paper);
    const box = (x, y, w, h, c) => b.box(x, y - top, w, h, c);
    const stamp = (name, x, y, down = false) => { const rows = down ? SHAPES[name].toReversed() : SHAPES[name]; b.picture({ palette: { x: ink }, rows }, x, y - top); };
    for (let k = 0; k <= TALL; k += GAP) box(0, k, wide, 1, line);
    stamp('clef', 2, -6);
    if (octave) stamp('eight', 6, octave > 0 ? -12 : TALL + 8);
    let at = CLEF;
    for (const n of notes) {
      const x = Math.round(at) + n.lead;
      const y = row(n.step);
      if (n.rest) stamp(RESTS[n.long][0], x, RESTS[n.long][1]);
      else {
        // Short lines of its own for one that is beyond them.
        for (let k = -GAP; k >= y; k -= GAP) box(x - 2, k, HEAD + 4, 1, line);
        for (let k = TALL + GAP; k <= y; k += GAP) box(x - 2, k, HEAD + 4, 1, line);
        if (n.sign) stamp(n.sign, x - n.lead, y - (n.sign === 'b' ? 6 : 3));
        stamp(n.long === 8 ? 'hollow' : 'full', x, y - 1);
        const up = n.step < 4;
        const stem = up ? x + HEAD - 1 : x;
        box(stem, up ? y - STEM : y, 1, STEM + 1, ink);
        const flag = n.long < 4 ? Math.min(n.long, 2) : 0;
        if (flag) stamp(flag, stem + 1, up ? y - STEM : y + STEM - SHAPES[flag].length + 1, !up);
      }
      // Beside a head that is on a line the dot is over that.
      if (n.long === 3 || n.long === 6) box(x + n.body + 2, (n.rest ? 6 : n.step % 2 ? y : y - 2) - 1, 2, 2, ink);
      at += n.wide + more;
    }
    if (last) { box(wide - 4, 0, 1, TALL + 1, ink); box(wide - 2, 0, 2, TALL + 1, ink); }
    return b;
  }
  return { wide, tall, foot: TALL - top, draw };
}

module.exports = { staves };
