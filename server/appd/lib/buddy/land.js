'use strict';
/**
 * What the small things are drawn with that somebody holds, finds, or thinks of, and what is put up in the garden for a day: a
 * board of colours and a pen for it, and the colours of those things by day and by night, and in every season. The land itself, and
 * the rooms, are drawn beforehand (drawn.js).
 *
 * Light comes from the left. A finished board travels as a palette and as many strings as it has rows, like a buddy's pictures.
 */

const { speck } = require('./rng');
const { WEATHERS } = require('./sky');

const DAY = {
  line: '#2a3a3a', glass: ['#9fdcf0', '#d4f1f7'], wall: ['#fffaf0', '#efe7d6', '#cfc3ab', '#bfb196'], leaf: ['#b9e27a', '#75b94d', '#437f3b'], bark: ['#b98350', '#97643e', '#603c28'],
  blue: ['#9cc9e8', '#4f8fbf', '#2f6391'], red: ['#ff9c8a', '#e2544c', '#a5303b'], plum: ['#cdb3f2', '#9270cf', '#63479b'], teal: ['#9fe3cf', '#45ab93', '#2a7568'],
  gold: ['#fff0b0', '#f3c548', '#b9822a'], rose: ['#ffe3da', '#f6c3b4', '#d99c8f'], sand: ['#fff6dc', '#f0dcae', '#cdb27d'],
};
const NIGHT = {
  line: '#0c1027', glass: ['#ffe071', '#fff4bd'], wall: ['#d9d3e2', '#b9b3c4', '#8d88a3', '#7d7896'], leaf: ['#3f8a62', '#2c6a4c', '#1f4d3a'], bark: ['#7a5c4c', '#5c4238', '#3c2a28'],
  blue: ['#5f86b4', '#3a5f94', '#243f6b'], red: ['#c06a70', '#96404c', '#662a3a'], plum: ['#8d78bd', '#655092', '#45346c'], teal: ['#4f9a8e', '#2f6f69', '#1f4e4d'],
  gold: ['#f6dc8c', '#c99a3c', '#8a6326'], rose: ['#c5aab6', '#a78897', '#7d6476'], sand: ['#c9bba6', '#a99a87', '#7c705f'],
};
/** What a season changes of that; summer is as they are. [snow] lies on everything. [leaves] and [bloom], blossom, are on bushes: those have no colours for the night here, but are in the light of the land then (toys.js). */
const SEASONS = {
  spring: {
    day: { leaf: ['#cdec90', '#8ccc5c', '#4f9444'], bloom: ['#ffd3de', '#ffb3c1', '#fff1f4'] },
    night: { leaf: ['#4a9a6c', '#33785a', '#235443'] },
  },
  summer: { day: {}, night: {} },
  autumn: {
    day: { leaves: [['#ffd97a', '#e8b23a', '#a8781f'], ['#ffb45e', '#e07b2a', '#9c4a1c'], ['#ee8a62', '#c9482f', '#842a24']] },
    night: {},
  },
  winter: {
    day: { leaf: ['#a9c8a8', '#5f9a72', '#3d7058'], snow: ['#ffffff', '#e3eef4'] },
    night: { leaf: ['#4f7f74', '#33635c', '#234845'], snow: ['#c9d8ea', '#a9bdd6'] },
  },
  // Winter while no snow lies.
  bare: {
    day: { leaf: ['#c3b48d', '#968a66', '#6a5f4b'] },
    night: { leaf: ['#6d6a68', '#4f4c52', '#36343f'] },
  },
};
/** The colours of an hour: by [night] or day, and in this [season]. */
const colours = ({ night = false, season = 'summer' } = {}) => ({ ...(night ? NIGHT : DAY), ...SEASONS[season][night ? 'night' : 'day'] });

/** Words are written on the grass in the one of these that is told from it best, and how light a colour is for that. */
const INKS = ['#05120a', '#fffaf0'];
const light = (c) => [1, 3, 5].reduce((sum, i, n) => { const v = parseInt(c.slice(i, i + 2), 16) / 255; return sum + [0.2126, 0.7152, 0.0722][n] * (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4); }, 0);
const contrast = (a, b) => { const [hi, lo] = [light(a), light(b)].sort((x, y) => y - x); return (hi + 0.05) / (lo + 0.05); };
const inkOn = (ground) => { const [dark, pale] = INKS; return contrast(dark, ground) >= contrast(pale, ground) ? dark : pale; };

/** The letters of a palette, in the order they are given out: what needs no escaping in JSON, and not "."; and after those some that take two bytes, so that no picture runs out of them. */
const LETTERS = [...Array.from({ length: 94 }, (_, i) => 33 + i), ...Array.from({ length: 64 }, (_, i) => 192 + i)].map((c) => String.fromCharCode(c)).filter((c) => !'."\\'.includes(c));

/** Two letters of a colour, from [0] to [1]. */
const letters = (much) => Math.round(much * 255).toString(16).padStart(2, '0');
/** So much of [b] over [a], of which two more letters say how much it covers of what is behind it: that is more then. */
function over(a, b, t) {
  const was = parseInt(a.slice(7), 16) / 255;
  const all = 1 - (1 - was) * (1 - t);
  return all > 0 ? `${mix(a.slice(0, 7), b, t / all)}${all < 1 ? letters(all) : ''}` : a;
}
/** The colour between [a] and [b], which has [t] of the second. */
const mix = (a, b, t) => (a.length > 7 ? over(a, b, t) : `#${[1, 3, 5].map((i) => { const [p, q] = [a, b].map((c) => parseInt(c.slice(i, i + 2), 16)); return Math.round(p + (q - p) * t).toString(16).padStart(2, '0'); }).join('')}`);
/** There is nothing here, but what shines on it lies there half see-through. */
const NOTHING = '#00000000';

/** The line round things by day and by night, and what is mixed into the colour of something for its edge. */
const LINES = [DAY.line, NIGHT.line];
const EDGE = '#241d3a';

/** [wide] by [tall] colours, and what puts them there. What is drawn beyond its edges is not there. */
class Board {
  constructor(wide, tall, fill = null) {
    this.wide = wide;
    this.tall = tall;
    this.cells = new Array(wide * tall).fill(fill);
    this.seen = null;
    // So that a drawing can take what it needs of them by name.
    for (const pen of ['box', 'put', 'oval', 'slope', 'picture']) this[pen] = this[pen].bind(this);
  }

  box(x, y, w, h, colour) {
    const [x0, y0] = [Math.round(x), Math.round(y)];
    const [x1, y1] = [Math.min(this.wide, x0 + Math.round(w)), Math.min(this.tall, y0 + Math.round(h))];
    const left = Math.max(0, x0);
    if (x1 <= left || y1 <= Math.max(0, y0)) return;
    for (let py = Math.max(0, y0); py < y1; py++) this.cells.fill(colour, py * this.wide + left, py * this.wide + x1);
    if (this.seen) this.seen = [Math.min(this.seen[0], left), Math.min(this.seen[1], Math.max(0, y0)), Math.max(this.seen[2], x1), Math.max(this.seen[3], y1)];
  }

  /** The smallest box round all that [draw] draws. */
  around(draw) {
    this.seen = [this.wide, this.tall, 0, 0];
    draw();
    const [x, y, right, foot] = this.seen;
    this.seen = null;
    return { x, y, wide: right - x, tall: foot - y };
  }

  put(x, y, colour) { this.box(x, y, 1, 1, colour); }

  oval(cx, cy, rx, ry, colour) {
    for (let y = Math.floor(cy - ry); y <= cy + ry; y++) {
      const t = 1 - ((y + 0.5 - cy) / ry) ** 2;
      if (t > 0) { const half = Math.round(rx * Math.sqrt(t)); this.box(Math.round(cx - half), y, half * 2, 1, colour); }
    }
  }

  /** A slope of [h] rows from [y] on, [top] wide at first and [foot] at last, around [cx]. */
  slope(cx, y, top, foot, h, colour) {
    for (let i = 0; i < h; i++) { const half = Math.round((top + ((foot - top) * i) / Math.max(1, h - 1)) / 2); this.box(cx - half, y + i, half * 2, 1, colour); }
  }

  /** A picture as a painting is kept: [rows] of digits that pick from [palette], each [scale] wide, "." for nothing there. */
  picture({ palette, rows }, x, y, scale = 1) {
    rows.forEach((row, j) => [...row].forEach((c, i) => { if (palette[c]) this.box(x + i * scale, y + j * scale, scale, scale, palette[c]); }));
  }

  /** A line round all that is on it so far, where there is room for one. */
  outline(colour) {
    const { cells, wide, tall } = this;
    const was = cells.slice();
    for (let y = 0; y < tall; y++) for (let x = 0; x < wide; x++) {
      const at = y * wide + x;
      if (!was[at] && ((x > 0 && was[at - 1]) || (x < wide - 1 && was[at + 1]) || (y > 0 && was[at - wide]) || (y < tall - 1 && was[at + wide]))) cells[at] = colour;
    }
  }

  /** What is round the cell [i] in [was]: the colour of the edge there, which is that of what it is beside, only darker. Light comes from the upper left. */
  edge(was, i, but = []) {
    const { wide, tall } = this;
    const at = (j, is) => (is && was[j] && !but.includes(was[j]) ? was[j] : null);
    const lit = at(i + wide, i < wide * (tall - 1)) || at(i + 1, i % wide < wide - 1);
    const by = lit || at(i - wide, i >= wide) || at(i - 1, i % wide > 0);
    return by && mix(by, EDGE, lit ? 0.36 : 0.55);
  }

  /** Each colour of it becomes what [how] makes of it. */
  turn(how) {
    this.cells = this.cells.map((c) => c && how(c));
    return this;
  }

  /** An edge round all that is on it so far. */
  rim() {
    const was = this.cells.slice();
    was.forEach((c, i) => { if (!c) this.cells[i] = this.edge(was, i); });
    return this;
  }

  /** A dark line round something becomes such an edge: nothing that grows or stands there has a line round it (art/kit.js). */
  soften() {
    for (let left = Infinity; ;) {
      const was = this.cells.slice();
      const lines = was.flatMap((c, i) => (LINES.includes(c) ? [i] : []));
      if (!lines.length || lines.length === left) return this;
      left = lines.length;
      for (const i of lines) this.cells[i] = this.edge(was, i, LINES) || was[i];
    }
  }

  /** What is on [other], over what is here, with its left upper corner at [x], [y]. */
  lay(other, x = 0, y = 0) {
    for (let j = 0; j < other.tall; j++) for (let i = 0; i < other.wide; i++) {
      const colour = other.cells[j * other.wide + i];
      if (colour) this.cells[(y + j) * this.wide + x + i] = colour;
    }
  }

  /** The same, and the smallest box round all of it over there. */
  drawnAt(other, x, y) {
    const { cells, wide, tall } = this;
    const is = cells.flatMap((c, i) => (c ? [i] : []));
    const [left, right] = [Math.min(...is.map((i) => i % wide)), Math.max(...is.map((i) => i % wide))];
    const [top, foot] = [Math.floor(is[0] / wide), Math.floor(is.at(-1) / wide)];
    other.lay(this, x, y);
    return { x: x + left, y: y + top, wide: right - left + 1, tall: foot - top + 1 };
  }

  /** The palette and the rows of it. */
  pack() {
    const { cells, wide, tall } = this;
    const letters = new Map([[null, '.']]);
    const rows = [];
    for (let y = 0; y < tall; y++) {
      let row = '';
      const end = (y + 1) * wide;
      for (let i = y * wide; i < end;) {
        const colour = cells[i];
        let n = i + 1;
        while (n < end && cells[n] === colour) n++;
        if (!letters.has(colour)) letters.set(colour, LETTERS[letters.size - 1]);
        row += letters.get(colour).repeat(n - i);
        i = n;
      }
      rows.push(row);
    }
    letters.delete(null);
    return { palette: Object.fromEntries([...letters].map(([colour, letter]) => [letter, colour])), rows };
  }
}

/** How many rows above a place keep the snow from it. */
const SHELTER = 30;
/** Snow on what is on [b], where there is nothing over it. */
function snow(b, T) {
  const { cells, wide, tall } = b;
  const was = cells.slice();
  for (let x = 0; x < wide; x++) for (let y = 1, over = -SHELTER; y < tall; y++) {
    const at = y * wide + x;
    if (!was[at]) continue;
    if (y - over > SHELTER) {
      cells[at] = T.snow[0];
      cells[at - wide] = T.snow[0];
      if (was[at + wide] && speck(x, y) < 0.6) cells[at + wide] = T.snow[1];
    }
    over = y;
  }
}

module.exports = { DAY, NIGHT, SEASONS: Object.keys(SEASONS), WEATHERS, colours, inkOn, Board, NOTHING, mix, snow };
