'use strict';
/**
 * The pictures the buddy's land is put together from, which art/draw.js has drawn beforehand, and the board they are put on.
 *
 * Every colour in them is there for the day and for the night, and says how near it is: a storm, or fog, takes more from what is
 * far off. By night the windows of a house throw their light on all that is round it, whatever that is. While the sun goes down the
 * sky is red, and all under it is on its way from the one to the other.
 *
 * What is inside a house has the light of the lamps in there, and no weather (rooms.js).
 *
 * Such a picture has many more colours than land.js needs. Its rows name them in letters all the same, those there is most of in
 * letters that take one byte.
 */

const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const { Board } = require('./land');
const { hidesSun } = require('./sky');

const FOLDER = path.join(__dirname, 'drawn');
/** The file of what looks the same all the year. Each of the others is for a season. */
const THINGS = 'things';
/** Those of the rooms, one for each look they have. */
const ROOMS = 'rooms-';
/** So many seasons, and looks of rooms, are kept once they have been read: the one there is, and one that somebody has looked back at. */
const KEPT = 2;

/** How near something is (art/lands.js), and what stands on the land. */
const SKY = 1;
const NEAR = Object.freeze({ stands: 0, sky: SKY, far: 2, behind: 3, here: 4 });
/** Each of them by its number. */
const HOW = Object.fromEntries(Object.entries(NEAR).map(([how, n]) => [n, how]));
/** Whether that is the colour of snow, on the ground by day: while there is none at home, some lies in the mountains. */
const isSnow = (c) => (c & 255) > c >> 16;
/** What is in a room, and from there on what gives light in it: that has its own colours by night too. */
const INSIDE = 5;
/**
 * What a weather mixes into the colours of each of those, and how much of it. Snow stays light in a storm: a grey buddy would be lost on anything
 * darker. And the grass shines in the rain: in autumn an old golden one would be lost on anything darker than it is.
 */
const AIRS = {
  storm: {
    day: { sky: ['#5a677f', 0.76], far: ['#566678', 0.6], behind: ['#3c4c5e', 0.42], here: ['#22384a', 0.3], snow: ['#1f3f7a', 0.04], stands: ['#22384a', 0.16] },
    night: { sky: ['#10152f', 0.72], far: ['#161d38', 0.55], behind: ['#141c34', 0.42], here: ['#101a30', 0.28], stands: ['#101a30', 0.12] },
  },
  fog: {
    day: { sky: ['#ccd5d8', 0.9], far: ['#ced7d8', 0.86], behind: ['#cfd8d7', 0.64], here: ['#cddbd2', 0.3], stands: ['#cfd8d7', 0.16] },
    night: { sky: ['#2b345a', 0.88], far: ['#2e385c', 0.82], behind: ['#303a5e', 0.6], here: ['#34405f', 0.24], stands: ['#303a5e', 0.14] },
  },
  rain: {
    day: { sky: ['#a9b6c4', 0.72], far: ['#a3b2c0', 0.5], behind: ['#7f95a3', 0.26], here: ['#6f9fae', 0.2], snow: ['#5b7ba6', 0.06], stands: ['#4c6a78', 0.08] },
    night: { sky: ['#1a2145', 0.6], far: ['#20284a', 0.42], behind: ['#1c2544', 0.3], here: ['#162040', 0.18], stands: ['#162040', 0.08] },
  },
  shower: {
    day: { sky: ['#b3c3d2', 0.36], far: ['#abbccb', 0.28], behind: ['#8ba1ad', 0.14], here: ['#6f9fae', 0.1], snow: ['#5b7ba6', 0.03], stands: ['#5d7a86', 0.04] },
    night: { sky: ['#1a2145', 0.36], far: ['#20284a', 0.26], behind: ['#1c2544', 0.18], here: ['#162040', 0.1], stands: ['#162040', 0.05] },
  },
  snow: {
    day: { sky: ['#cfd9e4', 0.7], far: ['#d3dde6', 0.5], behind: ['#d3dde6', 0.26], here: ['#cfdbe6', 0.1], snow: ['#cfdbe6', 0.04], stands: ['#cfdbe6', 0.06] },
    night: { sky: ['#2b345a', 0.6], far: ['#2e385c', 0.45], behind: ['#303a5e', 0.3], here: ['#34405f', 0.12], stands: ['#303a5e', 0.08] },
  },
  grey: {
    day: { sky: ['#b4bfca', 0.55], far: ['#aebac5', 0.34], behind: ['#93a4ad', 0.14], here: ['#a0aab0', 0.08], snow: ['#5b7ba6', 0.03], stands: ['#5d7684', 0.03] },
    night: { sky: ['#1c2346', 0.5], far: ['#20284a', 0.34], behind: ['#1c2544', 0.2], here: ['#162040', 0.08], stands: ['#162040', 0.04] },
  },
  mist: {
    day: { sky: ['#ccd5d8', 0.66], far: ['#ced7d8', 0.6], behind: ['#cfd8d7', 0.38], here: ['#cddbd2', 0.16], stands: ['#cfd8d7', 0.08] },
    night: { sky: ['#2b345a', 0.62], far: ['#2e385c', 0.56], behind: ['#303a5e', 0.36], here: ['#34405f', 0.14], stands: ['#303a5e', 0.08] },
  },
};

const number = (c) => parseInt(c.replace('#', ''), 16);
const code = (n) => `#${n.toString(16).padStart(6, '0')}`;
/** The same of one that covers only so much of what is behind it: [much] of 255, in the eight bits above the others. */
const thin = (n, much) => (much << 24) | n;
const codeOf = (n) => (n >>> 24 ? `${code(n & 0xffffff)}${(n >>> 24).toString(16).padStart(2, '0')}` : code(n));
/** The colour between [a] and [b], numbers both. */
function between(a, b, t) {
  const [r, g, u] = [(a >> 16) & 255, (a >> 8) & 255, a & 255];
  return Math.round(r + (((b >> 16) & 255) - r) * t) << 16 | Math.round(g + (((b >> 8) & 255) - g) * t) << 8 | Math.round(u + ((b & 255) - u) * t);
}
/** What the sun leaves behind in the sky as it goes down, from over one's head to the hills, and the rows of the land between which that is. */
const RED = ['#3d3a78', '#5f4688', '#8b5390', '#bb6288', '#e2786f', '#f79a5f', '#ffc06a', '#ffdf92'].map(number);
const RED_ROWS = [20, 180];
/** A cloud is lit from below then: what each colour it has by day becomes. */
const RED_CLOUDS = new Map(Object.entries({ '#ffffff': '#ffd7bd', '#eff7fa': '#fdbda2', '#d9e9f2': '#e08f8c', '#bfd6e8': '#a96a8a' }).map((pair) => pair.map(number)));
/** In the woods there is no sky, but light between the trees: from the one of these columns of the land to the other. */
const WOODS = Object.freeze([1050, 1515]);
/** Left of the one of these and right of the other there is nothing of the woods. */
const OUTSIDE = [980, 1600];
const redAt = (row) => { const k = Math.max(0, Math.min(1, (row - RED_ROWS[0]) / (RED_ROWS[1] - RED_ROWS[0]))) * (RED.length - 1); const i = Math.min(RED.length - 2, Math.floor(k)); return between(RED[i], RED[i + 1], k - i); };
/** What has the colour [day] by day and [night] by night looks so in red light: not yet as dark as it will be, and warm. */
function inRed(day, night) {
  const c = between(day, night, 0.42);
  const of = (shift, much, more) => Math.min(255, Math.round(((c >> shift) & 255) * much + more)) << shift;
  return of(16, 1.12, 14) | of(8, 0.9, 2) | of(0, 0.86, 6);
}
/** The same for a colour that is only known by day, `#rrggbb`, as those of what is put up in the garden for a day are. One that lies over others, with two more letters, stays as it is. */
const redLight = (colour) => (colour.length > 7 ? colour : code(inRed(number(colour), between(number(colour), ...LATER))));
const LATER = [number('#141a3c'), 0.38];
/** What a colour of the day is by night, `#rrggbb` both, as the land was drawn (art/kit.js moonlit): what is painted by itself and has no light of its own stands in the same light as all that is round it. */
function moonlight(colour) {
  const c = number(colour);
  const all = [(c >> 16) & 255, (c >> 8) & 255, c & 255];
  const grey = 0.3 * all[0] + 0.59 * all[1] + 0.11 * all[2];
  const [r, g, b] = all.map((v) => v * 0.72 + grey * 0.28);
  return code(Math.round(r * 0.33 + 9) << 16 | Math.round(g * 0.4 + 14) << 8 | Math.round(b * 0.52 + 36));
}
/** What has the colour [colour], `#rrggbb`, and stands on the land, as it is seen in that [weather] by day or [night]: like a house there, or a tree. */
function inAir(colour, weather, night) {
  if (!weather) return colour;
  const [other, much] = AIRS[weather][night ? 'night' : 'day'].stands;
  return code(between(number(colour), number(other), much));
}
/** Whether something is lit already then: it gives light by night, and is not much brighter by day. */
const isLitBy = (day, night) => isLamp(night) && bright(night) > bright(day) - 30;
const bright = (n) => (n >> 16) * 0.3 + ((n >> 8) & 255) * 0.59 + (n & 255) * 0.11;

/** The same, only so exactly that there are not all too many of them: light falls on hundreds of colours. */
const roughly = (c) => [16, 8, 0].reduce((all, shift) => all | Math.min(255, Math.round(((c >> shift) & 255) / COARSE) * COARSE) << shift, 0);
const COARSE = 7;
/** Whether a colour gives light of its own: no lamp makes that brighter. */
const isLamp = (n) => (n >> 16) + ((n >> 8) & 255) + (n & 255) > 480;

/** One file: its pictures, and its colours as they are in some light. */
class Drawn {
  constructor(name) {
    const { colours, pictures, cells } = JSON.parse(fs.readFileSync(path.join(FOLDER, `${name}.json`), 'utf8'));
    const bytes = zlib.brotliDecompressSync(Buffer.from(cells, 'base64'));
    this.pictures = pictures;
    this.cells = new Uint16Array(bytes.length / 2);
    for (let i = 0, high = this.cells.length; i < high; i++) this.cells[i] = bytes[i] | (bytes[high + i] << 8);
    this.colours = colours.map((of) => { const [day, night, near, plain = day, dark = night] = of.split(' '); return { day: [day, plain], night: [night, dark], near: +near, snows: +near === NEAR.here && (name === 'winter' || (name === 'bare' && isSnow(number(day)))) }; });
    this.near = Uint8Array.from([{ near: 0 }, ...this.colours], (c) => c.near);
    this.lights = new Map();
  }

  /** Of the colours that are in the sky of the land, by their numbers: how far down each of them is, and what share of it is in the woods. */
  rowsOf() {
    if (this.rows) return this.rows;
    const { at, wide, tall } = this.pictures.land;
    const all = new Map();
    for (let y = 0; y < tall; y++) for (let x = 0; x < wide; x++) {
      const n = this.cells[at + y * wide + x];
      if (this.near[n] !== SKY) continue;
      const colour = this.colours[n - 1].day[1];
      const is = all.get(colour) || { many: 0, rows: 0, woods: 0 };
      all.set(colour, { many: is.many + 1, rows: is.rows + y, woods: is.woods + (x >= WOODS[0] && x <= WOODS[1] ? 1 : 0) });
    }
    this.rows = new Map([...all].map(([colour, { many, rows, woods }]) => [colour, { row: rows / many, woods: woods / many }]));
    return this.rows;
  }
  /**
   * Of the land: whether one looks through each place of it to the sky and to what is far off (1), or not (0). In the woods there is only light
   * between the trees: nothing of that is open, however far off it is.
   */
  open() {
    if (this.seesThrough) return this.seesThrough;
    const { at, wide, tall } = this.pictures.land;
    const far = (i) => { const near = this.near[this.cells[at + i]]; return near === SKY || near === NEAR.far; };
    const open = new Uint8Array(wide * tall);
    const next = [];
    const goes = (i) => { if (!open[i] && far(i)) { open[i] = 1; next.push(i); } };
    // From both sides of the woods as far as one gets without going through a tree.
    for (let y = 0; y < tall; y++) for (let x = 0; x < wide; x++) if (x < OUTSIDE[0] || x > OUTSIDE[1]) goes(y * wide + x);
    while (next.length) {
      const i = next.pop();
      const x = i % wide;
      if (x) goes(i - 1);
      if (x < wide - 1) goes(i + 1);
      if (i >= wide) goes(i - wide);
      if (i < wide * (tall - 1)) goes(i + wide);
    }
    this.seesThrough = open;
    return open;
  }

  /** The colours of the sky in this light without the sun and the stars, each at its number. */
  plain(night, weather, dusk = false) {
    if (dusk && !night && !weather) return this.red().rgb;
    const key = `${night} ${weather} plain`;
    if (!this.lights.has(key)) {
      const [other, much] = weather ? AIRS[weather][night ? 'night' : 'day'].sky : ['#000000', 0];
      this.lights.set(key, Int32Array.from([-1, ...this.colours.map((c) => between(number(c[night ? 'night' : 'day'][1]), number(other), much))]));
    }
    return this.lights.get(key);
  }

  /** The colours while the sun goes down, as light() has them. That is painted by itself: it moves. */
  red() {
    if (!this.lights.has('red')) {
      const sky = this.pictures.land ? this.rowsOf() : new Map();
      const all = this.colours.map(({ day: [, plain], night: [, dark], near }) => {
        const [d, n] = [number(plain), number(dark)];
        if (near >= INSIDE) return [d, 0];
        const is = near === SKY && sky.get(plain);
        if (is) return [between(redAt(is.row), inRed(d, n), is.woods / 2), 0];
        if (near === SKY && RED_CLOUDS.has(d)) return [RED_CLOUDS.get(d), 0];
        return isLitBy(d, n) ? [n, 1] : [inRed(d, n), 0];
      });
      this.lights.set('red', { rgb: Int32Array.from([-1, ...all.map(([c]) => c)]), lamp: Uint8Array.from([0, ...all.map(([, lamp]) => lamp)]) });
    }
    return this.lights.get('red');
  }

  /** The colours in this light, each at its number: { rgb, lamp }. Neither the sun nor the stars are to be seen in a [weather], but for a shower. */
  light(night, weather, dusk = false) {
    if (dusk && !night && !weather) return this.red();
    const key = `${night} ${weather}`;
    if (!this.lights.has(key)) {
      const of = weather ? AIRS[weather][night ? 'night' : 'day'] : {};
      const air = Object.fromEntries(Object.entries(of).map(([how, [c, much]]) => [how, [number(c), much]]));
      const own = this.colours.map((c) => number(c[night ? 'night' : 'day'][hidesSun(weather) ? 1 : 0]));
      const rgb = own.map((c, i) => { const { near, snows } = this.colours[i]; const [other, much] = (snows && air.snow) || air[HOW[near]] || [c, 0]; return between(c, other, much); });
      this.lights.set(key, { rgb: Int32Array.from([-1, ...rgb]), lamp: Uint8Array.from([0, ...own.map((c) => (night && isLamp(c) ? 1 : 0))]) });
    }
    return this.lights.get(key);
  }
}

const files = new Map();
function file(name) {
  const is = files.get(name) || new Drawn(name);
  // The last one asked for is the last to go.
  files.delete(name);
  files.set(name, is);
  const alike = [...files.keys()].filter((k) => k !== THINGS && k.startsWith(ROOMS) === name.startsWith(ROOMS));
  if (alike.length > KEPT) files.delete(alike[0]);
  return is;
}

/** A picture by itself, for a sheet, and the [n]th of something that has several: how large it is, which pixel of it is its foot, and what is in each place, from the left to the right, a row at a time. */
function piece(name, { season = 'summer', night = false, weather = null, dusk = false, n = 0 } = {}) {
  const s = new Scene(0, 0, { season, night, weather, dusk });
  const { from, is: { wide, tall, foot, at }, rgb } = s.of(name);
  return { wide, tall, foot, cells: Array.from({ length: wide * tall }, (_, i) => { const c = from.cells[at + n * wide * tall + i]; return c ? code(rgb[c]) : null; }) };
}

/** What covers less than this of what is behind it is not seen. */
const FAINTEST = 1 / 255;
/** What the shade of something in a room is mixed with. */
const IN_SHADE = number('#24182c');
/** What the shade of something is mixed into the ground with, by day, by night and in red light, and how much. */
const SHADES = { day: number('#1d4a45'), night: number('#152a47'), dusk: number('#2f2a4c') };
const SHADE = 0.42;
/** While it is not dark yet a lamp throws so much of its light. */
const DIM = 0.5;
/** Light goes out in so many rings, with dots where one goes over into the next. */
const RINGS = 4;
const DOTS = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5].map((n) => ((n + 0.5) / 16 - 0.5) * 0.8);

/** The letters of a palette, in the order they are given out: what needs no escaping in JSON, and not ".". The first take one byte, the next ones two, the others three. */
const LETTERS = [[33, 126], [0xc0, 0x2ff], [0x370, 0x58f], [0x4e00, 0x9fff]].flatMap(([from, to]) => Array.from({ length: to - from + 1 }, (_, i) => from + i)).filter((c) => !'."\\'.includes(String.fromCharCode(c)));
const NOTHING = '.'.charCodeAt(0);
/** Whether what is at ([x], [y]) of a picture is far off. */
const isFar = (from, is, x, y) => from.near[from.cells[is.at + Math.floor(y) * is.wide + Math.floor(x)]] === NEAR.far;
/** Room for so many colours, twice. */
const SLOTS_BITS = 14;
const SLOTS = 1 << SLOTS_BITS;

/**
 * [wide] by [tall] places, in the light of this [season], hour and weather. All of its columns and rows are those of the land it is a part of, from [left] and [top] on; or those of a room with this [look].
 *
 * A [clear] one has nothing where one sees the sky or what is far off: that is painted behind it (layers.js). What only colours that, such as the
 * light of a lamp, lies there half see-through.
 */
class Scene {
  constructor(wide, tall, { season = 'summer', night = false, weather = null, dusk = false, left = 0, top = 0, look = null, clear = false } = {}) {
    Object.assign(this, { wide, tall, left, top, clear, night, weather, dusk: dusk && !night && !weather, files: [file(season), file(THINGS), ...(look ? [file(ROOMS + look)] : [])] });
    this.cells = new Int32Array(wide * tall).fill(-1);
    this.near = new Uint8Array(wide * tall);
    this.lamps = new Uint8Array(wide * tall);
    this.glows = [];
    // What lies half see-through where there is nothing, by its place: [red, green, blue, how much of that covers what is behind it].
    this.veils = new Map();
    if (clear) this.near.fill(SKY);
  }

  /** Whether there is a picture of this name. */
  has(name) { return this.files.some((f) => f.pictures[name]); }
  /** The file a picture is in, and what that says of it: how large it is, and which pixel of it is its foot. */
  of(name) {
    const from = this.files.find((f) => f.pictures[name]);
    if (!from) throw new Error(`there is no picture of ${name}`);
    return { from, is: from.pictures[name], ...from.light(this.night, this.weather, this.dusk) };
  }

  /** Where the place ([x], [y]) is, which has to be in it. */
  at(x, y) { return (y - this.top) * this.wide + x - this.left; }

  /** All over it a picture as high as the land, of which the column [at](x) goes to the column x, and the row y + [down] to the row y. */
  spread(name, at, down = 0) {
    const { from, is, rgb, lamp } = this.of(name);
    const columns = Int32Array.from({ length: this.wide }, (_, x) => at(this.left + x));
    const open = this.clear && from.open();
    for (let y = 0; y < this.tall; y++) for (let x = 0, to = y * this.wide, row = is.at + Math.max(0, Math.min(is.tall - 1, this.top + y + down)) * is.wide; x < this.wide; x++, to++) {
      const n = from.cells[row + columns[x]];
      this.near[to] = from.near[n];
      if (open && open[row - is.at + columns[x]]) continue;
      this.cells[to] = rgb[n];
      this.lamps[to] = lamp[n];
    }
    // A light that is far off is painted with what it is on.
    if (this.night || this.dusk) for (const [gx, gy, ...more] of is.glows || []) if (!(open && isFar(from, is, gx, gy))) columns.forEach((c, x) => { if (c === Math.floor(gx)) this.glows.push([this.left + x + (gx % 1), gy, ...more]); });
  }

  /**
   * A picture with its foot at ([x], [y]), and its shade under it. Its lights are still to [shine].
   * @param o.n    which of them, of something that moves
   * @param o.sky  only where there is nothing but sky, behind all that stands there
   * @param o.water  only on the water, before any strand
   * @param o.inside  it is in a room: whatever the hour and the weather, it has the light of the lamps there
   * @param o.turned  the other way round, about its foot
   * @returns the box it is in, whether all of that is in this part or not: { x, y, wide, tall }
   */
  stamp(name, x, y, { n = 0, sky = false, water = false, inside = false, turned = false } = {}) {
    const { from, is, ...by } = this.of(name);
    const { rgb, lamp } = inside ? from.light(false, null) : by;
    const [left, top] = [x - (turned ? is.wide - 1 - is.foot[0] : is.foot[0]), y - is.foot[1]];
    for (const [sx, sy, w, h] of is.shades || []) this.shade(left + sx, top + sy, w, h);
    const [x0, y0, x1, y1] = [Math.max(this.left, left), Math.max(this.top, top), Math.min(this.left + this.wide, left + is.wide), Math.min(this.top + this.tall, top + is.tall)];
    for (let py = y0; py < y1; py++) for (let px = x0; px < x1; px++) {
      const c = from.cells[is.at + (n * is.tall + py - top) * is.wide + (turned ? is.wide - 1 - px + left : px - left)];
      const to = this.at(px, py);
      if (!c || (sky && this.near[to] !== SKY) || (water && this.near[to] !== NEAR.far)) continue;
      this.cells[to] = rgb[c];
      this.lamps[to] = lamp[c];
      if (!sky && !water) this.near[to] = inside ? INSIDE : from.near[c] >= INSIDE ? from.near[c] : 0;
    }
    if (this.night || this.dusk) for (const [gx, gy, ...more] of is.glows || []) this.glows.push([left + gx, top + gy, ...more]);
    return { x: left, y: top, wide: is.wide, tall: is.tall };
  }

  /** Where the sky ends in each column: the first row with something else in it than sky and clouds. Of a clear one, the first with anything in it. */
  skyline() {
    const isSky = this.clear ? (i) => this.cells[i] < 0 : (i) => this.near[i] === SKY;
    return Array.from({ length: this.wide }, (_, x) => { let y = 0; while (y < this.tall && isSky(y * this.wide + x)) y++; return this.top + y; });
  }

  /** So [much] of [colour] in what is in the place [i], or over whatever is seen through that where there is nothing. What is there becomes [how] of the two. */
  tint(i, colour, much, how = (c) => c) {
    if (this.cells[i] >= 0) { this.cells[i] = how(between(this.cells[i], colour, much)); return; }
    if (!this.clear || much <= 0) return;
    const [r, g, b, covers] = this.veils.get(i) || [0, 0, 0, 0];
    const all = 1 - (1 - covers) * (1 - much);
    if (all >= 1) { this.cells[i] = colour; return; }
    const over = (was, shift) => (was * covers * (1 - much) + ((colour >> shift) & 255) * much) / all;
    this.veils.set(i, [over(r, 16), over(g, 8), over(b, 0), all]);
  }

  /** The first row of a picture that has something in the column [dx] from its foot, reckoned from that. */
  roof(name, dx) {
    const { from: { cells }, is } = this.of(name);
    for (let y = 0; y < is.tall; y++) if (cells[is.at + y * is.wide + is.foot[0] + dx]) return y - is.foot[1];
    return 0;
  }

  /** Whatever is within [w] and [h] of ([cx], [cy]) is in the shade of something. */
  shade(cx, cy, w, h) {
    const with_ = SHADES[this.night ? 'night' : this.dusk ? 'dusk' : 'day'];
    this.round(cx, cy, w, h, (i) => this.tint(i, with_, SHADE));
  }

  /** Does [what] to every place there is something in, within so much of ([cx], [cy]). */
  round(cx, cy, w, h, what) {
    for (let y = Math.max(this.top, Math.floor(cy - h)); y <= Math.min(this.top + this.tall - 1, cy + h); y++) for (let x = Math.max(this.left, Math.floor(cx - w)); x <= Math.min(this.left + this.wide - 1, cx + w); x++) {
      const d = Math.hypot((x + 0.5 - cx) / w, (y + 0.5 - cy) / h);
      const i = this.at(x, y);
      if (d < 1 && (this.clear || this.cells[i] >= 0)) what(i, d, x, y);
    }
  }

  /** The lights of all that has been put there so far, on what is there so far. */
  shine() {
    for (const [gx, gy, r, much, colour] of this.glows) {
      const light = number(colour);
      this.round(gx, gy, r, r, (i, d, x, y) => {
        if (this.lamps[i]) return;
        const k = Math.ceil((1 - d) * RINGS + DOTS[(y & 3) * 4 + (x & 3)]) / RINGS;
        if (k > 0) this.tint(i, light, Math.min(1, k * much * (this.dusk ? DIM : 1)), roughly);
      });
    }
    this.glows = [];
  }

  /** One place of something in a room, in the colour [c]. */
  dot(x, y, c) {
    if (x < this.left || y < this.top || x >= this.left + this.wide || y >= this.top + this.tall) return;
    const i = this.at(x, y);
    this.cells[i] = number(c);
    this.near[i] = INSIDE;
  }
  /** What is there already is that much darker. */
  dim(x, y, wide, tall, much) {
    for (let py = Math.max(this.top, y); py < Math.min(this.top + this.tall, y + tall); py++) for (let px = Math.max(this.left, x); px < Math.min(this.left + this.wide, x + wide); px++) this.cells[this.at(px, py)] = between(this.cells[this.at(px, py)], IN_SHADE, much);
  }
  /** By night a room is dark but for its [lamps], [x, y, how far across, how far down, colour], and where they shine things have their colours back. */
  lamplight(lamps) {
    const light = new Float32Array(this.cells.length);
    const tint = new Int32Array(this.cells.length).fill(-1);
    for (const [x, y, across, down, colour] of lamps) {
      const c = number(colour);
      this.round(x, y, across * 1.75 + 6, down * 1.75 + 6, (i, d, px, py) => {
        const much = Math.min(0.92, (Math.ceil((1 - d) * 5 + DOTS[(py & 3) * 4 + (px & 3)]) / 5) * 1.15);
        if (much <= 0) return;
        if (much > light[i] || tint[i] < 0) tint[i] = c;
        light[i] = 1 - (1 - light[i]) * (1 - much);
      });
    }
    for (let i = 0; i < this.cells.length; i++) if (this.near[i] === INSIDE) {
      const c = this.cells[i];
      const dusk = Math.round((c >> 16) * 0.4 + 14) << 16 | Math.round(((c >> 8) & 255) * 0.43 + 18) << 8 | Math.round((c & 255) * 0.56 + 38);
      this.cells[i] = roughly(light[i] ? between(dusk, between(c, tint[i], 0.14), light[i]) : dusk);
    }
  }

  /** What the weather makes of a [colour] in the sky. */
  aired(colour) {
    if (!this.weather) return colour;
    const [other, much] = AIRS[this.weather][this.night ? 'night' : 'day'].sky;
    return code(between(number(colour), number(other), much));
  }

  /** Mixes the colour [what](x, y) says, if there is one, into every place of the sky that is between these. In a clear one it can go over what is [far] off as well. */
  colourSky([x0, y0], [x1, y1], much, what, { far = false } = {}) {
    for (let y = Math.max(this.top, y0); y < Math.min(this.top + this.tall, y1); y++) for (let x = Math.max(this.left, x0); x < Math.min(this.left + this.wide, x1); x++) {
      const i = this.at(x, y);
      const c = (this.near[i] === SKY || (far && this.clear && this.near[i] === NEAR.far && this.cells[i] < 0)) && what(x, y);
      if (c) this.tint(i, number(c), much);
    }
  }

  /** The colour there is most of between these rows, as far as they are in this part. */
  most(from, to) {
    const many = new Map();
    const row = (y) => Math.min(Math.max(y - this.top, 0), this.tall) * this.wide;
    for (let i = row(from); i < row(to); i++) many.set(this.cells[i], (many.get(this.cells[i]) || 0) + 1);
    return code([...many].reduce((a, b) => (b[1] > a[1] ? b : a))[0]);
  }

  /** What is on a board of land.js over what is here, with its left upper corner at ([x], [y]). A colour with two more letters is mixed into what is here. */
  lay(board, x = 0, y = 0) {
    const seen = new Map();
    const [dx, dy] = [this.left - x, this.top - y];
    for (let j = Math.max(0, dy); j < Math.min(board.tall, dy + this.tall); j++) for (let i = Math.max(0, dx); i < Math.min(board.wide, dx + this.wide); i++) {
      const c = board.cells[j * board.wide + i];
      if (!c) continue;
      if (!seen.has(c)) seen.set(c, [number(c.slice(0, 7)), c.length > 7 ? parseInt(c.slice(7), 16) / 255 : 1]);
      const to = this.at(x + i, y + j);
      const [colour, much] = seen.get(c);
      if (much < 1) { this.tint(to, colour, much); continue; }
      this.cells[to] = colour;
      this.near[to] = 0;
    }
  }

  /** So much of it as such a board, for what is drawn on that and then laid back. There is nothing where it goes beyond this part. Where there is nothing in this one there is [empty]. */
  cut(x, y, wide, tall, empty = null) {
    const b = new Board(wide, tall);
    const seen = new Map();
    for (let j = 0; j < tall; j++) for (let i = 0; i < wide; i++) {
      if (x + i < this.left || y + j < this.top || x + i >= this.left + this.wide || y + j >= this.top + this.tall) continue;
      const c = this.cells[this.at(x + i, y + j)];
      if (!seen.has(c)) seen.set(c, c < 0 ? empty : code(c));
      b.cells[j * wide + i] = seen.get(c);
    }
    return b;
  }

  /** The palette and the rows of it, as those of such a board. */
  pack() {
    const { wide, tall, veils } = this;
    const cells = veils.size ? this.cells.slice() : this.cells;
    for (const [i, [r, g, b, covers]] of veils) if (cells[i] < 0 && covers >= FAINTEST) cells[i] = thin(roughly(Math.round(r) << 16 | Math.round(g) << 8 | Math.round(b)), Math.min(254, Math.round(covers * 255)));
    // Which colours there are, and how many of each. A table of our own: this looks at every place in it.
    const [keys, many, letters] = [new Int32Array(SLOTS).fill(-2), new Uint32Array(SLOTS), new Uint16Array(SLOTS)];
    const is = new Uint16Array(cells.length);
    const found = [];
    for (let i = 0, last = -2, slot = 0; i < cells.length; i++) {
      const c = cells[i];
      if (c !== last) {
        slot = Math.imul(c, 0x9e3779b1) >>> (32 - SLOTS_BITS);
        while (keys[slot] !== c && keys[slot] !== -2) slot = (slot + 1) % SLOTS;
        if (keys[slot] === -2) { keys[slot] = c; found.push(slot); if (found.length > SLOTS / 2) throw new Error('more colours than there is room for'); }
        last = c;
      }
      many[slot]++;
      is[i] = slot;
    }
    const colours = found.filter((slot) => keys[slot] !== -1).sort((a, b) => many[b] - many[a]);
    found.forEach((slot) => { letters[slot] = NOTHING; });
    colours.forEach((slot, i) => { letters[slot] = LETTERS[i]; });
    for (let i = 0; i < is.length; i++) is[i] = letters[is[i]];
    const text = Buffer.from(is.buffer);
    return {
      palette: Object.fromEntries(colours.map((slot) => [String.fromCharCode(letters[slot]), codeOf(keys[slot])])),
      rows: Array.from({ length: tall }, (_, y) => text.toString('utf16le', y * wide * 2, (y + 1) * wide * 2)),
    };
  }
}

module.exports = { Scene, piece, redLight, moonlight, inAir, NEAR, INSIDE, WOODS };
