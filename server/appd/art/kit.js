'use strict';
/**
 * What the buddy's land and all that stands in it are drawn with (draw.js). A board holds a colour for each pixel by day, and for some of them another by night: a
 * window with somebody in it. Everything else gets its night from one rule, so that all of it stands in the same light.
 * Light comes from the upper left. Nothing has a black line round it, as the buddies have none: what stands against
 * something else has one of its own colour, only darker.
 */

/** Its colours, each from its deepest shade to its light. */
const R = require('../lib/buddy/ramps');
const NIGHT_SKY = ['#0d1236', '#131a46', '#1c2757', '#283769', '#3a4b7d', '#53648f'];
const DAY_SKY = ['#67b1e4', '#82c3ea', '#a0d4ee', '#bfe3ef', '#dceee6', '#f7f2d6'];

const rgb = (c) => [1, 3, 5].map((i) => parseInt(c.slice(i, i + 2), 16));
const hex = (v) => `#${v.map((n) => Math.max(0, Math.min(255, Math.round(n))).toString(16).padStart(2, '0')).join('')}`;
const mixed = new Map();
function mix(a, b, t) {
  if (!a || !b) return a || b;
  const key = a + b + t;
  if (!mixed.has(key)) { const [p, q] = [rgb(a), rgb(b)]; mixed.set(key, hex(p.map((n, i) => n + (q[i] - n) * t))); }
  return mixed.get(key);
}
const mod = (a, n) => ((a % n) + n) % n;

/** Always the same number from 0 to 1 for the same place. */
const at = (x, y = 0, s = 0) => { let h = Math.imul(x | 0, 374761393) + Math.imul(y | 0, 668265263) + Math.imul(s | 0, 1442695041); h = Math.imul(h ^ (h >>> 13), 1274126177); return ((h ^ (h >>> 16)) >>> 0) / 4294967296; };
/** The same, and what is between two places is between their numbers. */
function soft(x, y, s = 0) {
  const [i, j] = [Math.floor(x), Math.floor(y)];
  const [u, v] = [x - i, y - j].map((t) => t * t * (3 - 2 * t));
  const [a, b, c, d] = [at(i, j, s), at(i + 1, j, s), at(i, j + 1, s), at(i + 1, j + 1, s)];
  return (a + (b - a) * u) * (1 - v) + (c + (d - c) * u) * v;
}
const rough = (x, y, s = 0) => soft(x, y, s) * 0.6 + soft(x * 2.1, y * 2.1, s + 9) * 0.28 + soft(x * 4.3, y * 4.3, s + 17) * 0.12;
/** The [t]th colour of a ramp, however far off its ends that is. */
const tone = (ramp, t) => ramp[Math.max(0, Math.min(ramp.length - 1, Math.round(t)))];
const BAYER = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5].map((n) => (n + 0.5) / 16 - 0.5);
/** The same, with the step from one to the next in a pattern of dots. */
const dots = (ramp, t, x, y, much = 1) => tone(ramp, t + BAYER[mod(y, 4) * 4 + mod(x, 4)] * much);

/** The same in flat steps, with dots only where one goes over into the next. */
const bands = (ramp, t, x, y, wide = 0.42) => { const k = Math.floor(t); return tone(ramp, k + ((t - k - 0.5) / wide + 0.5 + BAYER[mod(y, 4) * 4 + mod(x, 4)] > 0.5 ? 1 : 0)); };
/** A ramp with a step between every two of its own. */
const steps = new WeakMap();
const finer = (ramp) => { if (!steps.has(ramp)) steps.set(ramp, ramp.flatMap((c, i) => (i ? [mix(ramp[i - 1], c, 0.5), c] : [c]))); return steps.get(ramp); };

/** Moonlight: what a colour of the day is by night. */
const seen = new Map();
function moonlit(c) {
  if (seen.has(c)) return seen.get(c);
  const [r, g, b] = rgb(c);
  const grey = 0.3 * r + 0.59 * g + 0.11 * b;
  const [p, q, s] = [r, g, b].map((n) => n * 0.72 + grey * 0.28);
  const is = hex([p * 0.33 + 9, q * 0.4 + 14, s * 0.52 + 36]);
  seen.set(c, is);
  return is;
}

const LINE = '#241d3a';
/** Whether [c] gives light of its own: no lamp makes that brighter. */
const lamp = (c) => !!c && rgb(c).reduce((s, v) => s + v, 0) > 480;

class Art {
  constructor(wide, tall) {
    Object.assign(this, { wide, tall, cells: new Array(wide * tall).fill(null), dark: new Map(), glows: [], shades: [] });
    /** How near is what is drawn now, and what is in each place: a weather changes what is far off more than what is near. */
    this.layer = 0;
    this.layers = new Uint8Array(wide * tall);
    /** While this is set, what is drawn is a light in the sky, or the shine of one: [plain] keeps what is there without it. */
    this.shining = false;
    this.plain = new Map();
  }
  /** The shade of what stands at ([x], [y]), [w] to each side: it lies on whatever is under it. */
  cast(x, y, w, h = 3) { this.shades.push([x, y, w, h]); }

  /** [c] by day, and by night [n]: a colour of its own, or the one that c becomes. */
  set(x, y, c, n = null) {
    x = Math.round(x); y = Math.round(y);
    if (!c || x < 0 || y < 0 || x >= this.wide || y >= this.tall) return;
    const i = y * this.wide + x;
    if (!this.shining) this.plain.delete(i); else if (!this.plain.has(i)) this.plain.set(i, [this.cells[i], this.dark.get(i) || null]);
    // A light on something is as near as that is.
    if (!this.shining || !this.cells[i]) this.layers[i] = this.layer;
    this.cells[i] = c;
    if (n) this.dark.set(i, n); else if (this.dark.size) this.dark.delete(i);
  }
  has(x, y) { return x >= 0 && y >= 0 && x < this.wide && y < this.tall && !!this.cells[y * this.wide + x]; }
  get(x, y) { return x >= 0 && y >= 0 && x < this.wide && y < this.tall ? this.cells[y * this.wide + x] : null; }

  /** Whatever of the box is [inside], in a colour or what [c] says for each place. */
  fill(x0, y0, x1, y1, inside, c, n) {
    const [f, m] = [typeof c === 'function' ? c : () => c, typeof n === 'function' ? n : () => n];
    for (let y = Math.floor(y0); y <= y1; y++) for (let x = Math.floor(x0); x <= x1; x++) if (!inside || inside(x, y)) this.set(x, y, f(x, y), m(x, y));
  }
  rect(x, y, w, h, c, n) { this.fill(Math.round(x), Math.round(y), Math.round(x) + Math.round(w) - 1, Math.round(y) + Math.round(h) - 1, null, c, n); }
  disc(cx, cy, rx, ry, c, n) { this.fill(cx - rx - 1, cy - ry - 1, cx + rx + 1, cy + ry + 1, (x, y) => ((x + 0.5 - cx) / rx) ** 2 + ((y + 0.5 - cy) / ry) ** 2 <= 1, c, n); }
  /** Within the corners [points]. */
  poly(points, c, n) {
    const xs = points.map((p) => p[0]); const ys = points.map((p) => p[1]);
    const inside = (x, y) => {
      const [px, py] = [x + 0.5, y + 0.5];
      let is = false;
      for (let i = 0, j = points.length - 1; i < points.length; j = i++) {
        const [[ax, ay], [bx, by]] = [points[i], points[j]];
        if ((ay > py) !== (by > py) && px < ((bx - ax) * (py - ay)) / (by - ay) + ax) is = !is;
      }
      return is;
    };
    this.fill(Math.min(...xs) - 1, Math.min(...ys) - 1, Math.max(...xs) + 1, Math.max(...ys) + 1, inside, c, n);
  }
  /** A line through [points], as thick as [w] says along it from 0 to 1. */
  way(points, w, c, n) {
    const f = typeof w === 'function' ? w : () => w;
    const long = points.slice(1).map((p, i) => Math.hypot(p[0] - points[i][0], p[1] - points[i][1]));
    const all = long.reduce((s, v) => s + v, 0) || 1;
    let gone = 0;
    long.forEach((l, i) => {
      const [[ax, ay], [bx, by]] = [points[i], points[i + 1]];
      for (let k = 0; k <= l * 2; k++) { const t = k / (l * 2 || 1); const r = f((gone + l * t) / all) / 2; const [x, y] = [ax + (bx - ax) * t, ay + (by - ay) * t]; if (r <= 0.6) this.set(Math.floor(x), Math.floor(y), typeof c === 'function' ? c(Math.floor(x), Math.floor(y)) : c, n); else this.disc(x, y, r, r, c, n); }
      gone += l;
    });
  }
  /** Light round a place by night. */
  glow(x, y, r, much = 0.5, c = '#ffc46b') { this.glows.push([x, y, r, much, c]); }

  /** A line round all that is on it, of the colour beside it, darker where no light falls. */
  rim(much = 0.62, up = 0.42) {
    const { cells, wide, tall } = this;
    const was = cells.slice();
    for (let y = 0; y < tall; y++) for (let x = 0; x < wide; x++) {
      const i = y * wide + x;
      if (was[i]) continue;
      const below = y < tall - 1 && was[i + wide]; const right = x < wide - 1 && was[i + 1];
      const above = y > 0 && was[i - wide]; const left = x > 0 && was[i - 1];
      const by = below || right || above || left;
      if (by) this.set(x, y, mix(by, LINE, below || right ? up : much));
    }
    return this;
  }
  /** What is on [other] over what is here. */
  stamp(other, x = 0, y = 0) {
    for (const [sx, sy, w, h] of other.shades) this.fill(x + sx - w, y + sy - h, x + sx + w, y + sy + h, (px, py) => this.has(px, py) && ((px + 0.5 - x - sx) / w) ** 2 + ((py + 0.5 - y - sy) / h) ** 2 < 1, (px, py) => mix(this.get(px, py), '#1d4a45', 0.42));
    for (let j = 0; j < other.tall; j++) for (let i = 0; i < other.wide; i++) { const k = j * other.wide + i; if (other.cells[k]) this.set(x + i, y + j, other.cells[k], other.dark.get(k) || null); }
    for (const [gx, gy, ...more] of other.glows) this.glows.push([gx + x, gy + y, ...more]);
    return this;
  }
  /** The colours of the day, or of the night with its lights. */
  colours(night = false) {
    if (!night) return this.cells.slice();
    const out = this.cells.map((c, i) => (c ? this.dark.get(i) || moonlit(c) : null));
    for (const [gx, gy, r, much, c] of this.glows) {
      for (let y = Math.max(0, Math.floor(gy - r)); y <= Math.min(this.tall - 1, gy + r); y++) for (let x = Math.max(0, Math.floor(gx - r)); x <= Math.min(this.wide - 1, gx + r); x++) {
        const d = Math.hypot(x + 0.5 - gx, y + 0.5 - gy) / r;
        const i = y * this.wide + x;
        if (d >= 1 || !out[i] || lamp(this.dark.get(i))) continue;
        // In rings, not in a haze: this is made of pixels.
        const k = Math.ceil((1 - d) * 4 + BAYER[mod(y, 4) * 4 + mod(x, 4)] * 0.8) / 4;
        if (k > 0) out[i] = mix(out[i], c, Math.min(1, k * much));
      }
    }
    return out;
  }
}

// ---- what walls and roofs are of -----------------------------------------------------------------------------------

/** Rows of tiles: light on the upper edge of each, and the shade of the one above it. [lit] adds to that for each place. */
const tiles = (ramp, { w = 6, h = 4, x: ox = 0, y: oy = 0, t = 2.7, vary = 1.1, lit = null, round = false } = {}) => (x, y) => {
  const row = Math.floor((y - oy) / h); const v = mod(y - oy, h);
  const from = x - ox + (mod(row, 2) * w) / 2;
  const col = Math.floor(from / w); const u = Math.floor(mod(from, w));
  let k = t + (at(col, row, 7) - 0.5) * vary + (lit ? lit(x, y) : 0);
  if (v === h - 1 || (round && v === h - 2 && (u === 0 || u === w - 1))) k -= 1.4; else if (u === 0) k -= 0.8; else if (v === 0) k += 0.7;
  return tone(ramp, k);
};
/** A wall with a brick showing here and there. */
const bricks = (ramp, { w = 7, h = 4, t = 3, some = 0.3, lit = null } = {}) => (x, y) => {
  const row = Math.floor(y / h); const v = mod(y, h);
  const from = x + (mod(row, 2) * w) / 2;
  const col = Math.floor(from / w); const u = Math.floor(mod(from, w));
  const is = at(col, row, 3);
  let k = t + (lit ? lit(x, y) : 0);
  if (is < some) k += v === h - 1 || u === w - 1 ? -0.9 : is < some / 2 ? -0.5 : 0.6; else if (is > 0.9 && v === h - 1) k -= 0.7;
  return tone(ramp, k);
};
const plain = (ramp, { t = 3.6, lit = null, much = 0.7, s = 5 } = {}) => (x, y) => tone(ramp, t + (rough(x / 9, y / 7, s) - 0.5) * much + (lit ? lit(x, y) : 0));
/** Boards side by side, or lying one over the other. */
const planks = (ramp, { w = 5, t = 3, lit = null, lying = false, s = 1 } = {}) => (x, y) => {
  const [p, q] = lying ? [y, x] : [x, y];
  const n = Math.floor(p / w); const u = mod(p, w);
  let k = t + (at(n, 0, s) - 0.5) * 0.9 + (lit ? lit(x, y) : 0) + (at(Math.floor(p), Math.floor(q / 7), s + 3) > 0.82 ? -0.6 : 0);
  if (u === 0) k -= 1.3; else if (u === 1) k += 0.5;
  return tone(ramp, k);
};
const straw = (ramp, { t = 3, lit = null } = {}) => (x, y) => tone(ramp, t + (at(x, Math.floor((y + at(x, 0, 2) * 5) / 5), 4) - 0.5) * 1.6 + (mod(y + Math.floor(at(x, 1, 2) * 3), 7) === 0 ? -0.8 : 0) + (lit ? lit(x, y) : 0));
/** Light on something round between two columns: most of it a third from the left. */
const barrel = (x0, x1, much = 1.6) => (x) => { const u = (x + 0.5 - x0) / (x1 - x0); return (Math.cos((u - 0.3) * 2.6) - 0.72) * much; };
/** The shade under an eave at row [y]. */
const under = (y0, rows = 3, much = 1) => (x, y) => (y < y0 + rows ? -much : 0);
const both = (...f) => (x, y) => f.reduce((s, g) => s + g(x, y), 0);

// ---- leaves ----------------------------------------------------------------------------------------------------------

/** The boughs of such balls without their leaves: twigs that go up and out from the foot of each, and fork. */
function twigged(a, balls, ramp, { s = 1, t = 2.7 } = {}) {
  balls.forEach(([cx, cy, r, ry = r], i) => {
    const n = Math.max(4, Math.round(r * 0.62));
    for (let k = 0; k < n; k++) {
      const turn = ((k + at(i, k, s) * 0.8) / (n - 0.2) - 0.5) * 2.7; const long = 0.8 + at(k, i, s + 1) * 0.32;
      const [fx, fy] = [cx + (at(i, k, s + 2) - 0.5) * r * 0.3, cy + ry * 0.86];
      const [tx, ty] = [cx + Math.sin(turn) * r * long, cy - Math.cos(turn) * ry * long];
      const [kx, ky] = [cx + Math.sin(turn) * r * 0.34 + (at(k, 3, s) - 0.5) * 3, cy + ry * 0.3];
      const c = tone(ramp, t + (at(i, k, s + 5) - 0.5) * 1.4 - (Math.sin(turn) > 0 ? 0.5 : -0.4));
      a.way([[fx, fy], [kx, ky], [tx, ty]], 1, c);
      for (const d of [-1, 1]) if (at(k, d + 5, s + i) > 0.25) {
        const u = 0.5 + at(k, d, s) * 0.3; const [px, py] = [kx + (tx - kx) * u, ky + (ty - ky) * u];
        a.way([[px, py], [px + d * r * 0.26 + Math.sin(turn) * 2, py - ry * 0.3]], 1, c);
      }
    }
  });
}

/** A bough without leaves from ([x], [y]) on, [long] and [w] thick, that goes [turn] from straight up: it forks, and each part of it forks again, down to its twigs. */
function bough(a, x, y, turn, long, w, ramp, { s = 1, t = 2.4 } = {}) {
  const n = (k) => at(Math.round(x) * 7 + k, Math.round(y) * 3 + Math.round(long), s);
  const [tx, ty] = [x + Math.sin(turn) * long, y - Math.cos(turn) * long];
  const [kx, ky] = [x + Math.sin(turn * 1.25) * long * 0.5 + (n(1) - 0.5) * long * 0.12, y - Math.cos(turn * 1.25) * long * 0.5];
  a.way([[x, y], [kx, ky], [tx, ty]], (u) => Math.max(1, w * (1 - u * 0.4)), tone(ramp, t + (turn > 0 ? -0.5 : 0.4) + (n(2) - 0.5) * 0.8));
  if (long < 6) return;
  const many = n(3) > 0.45 ? 3 : 2;
  for (let i = 0; i < many; i++) {
    // The first of them where it bends, the last at its end; what grows to a side turns up again.
    const [px, py] = i === many - 1 ? [tx, ty] : i ? [(kx + tx) / 2, (ky + ty) / 2] : [kx, ky];
    const side = i === many - 1 ? (n(4) - 0.5) * 0.7 : (i + (n(5) > 0.5 ? 1 : 0)) % 2 ? 1 : -1;
    bough(a, px, py, Math.max(-1.35, Math.min(1.35, turn * 0.75 + side * (0.42 + n(6 + i) * 0.4))), long * (0.56 + n(9 + i) * 0.2), w * 0.6, ramp, { s: s + 1, t: t + 0.25 });
  }
}

/**
 * Leaves in balls [[x, y, r, ry], ...], those further on in front: each is lit where it is turned to the light, its edge is
 * made of leaves, and where one is before another it throws its shade. A ramp that is [bare] is that of trees without any:
 * there are twigs, and where many trees stand one behind the other, what those come to, in the colours of its [mass].
 */
function leaves(a, balls, ramp, { s = 1, t = 2.7, much = 1.9, w = 4, h = 3, ragged = 0.2, spots = null } = {}) {
  if (ramp.bare) {
    if (ramp.mass) leaves(a, balls, ramp.mass, { s, t, much: much * 0.7, w: 2, h: 2, ragged: 0.5 });
    twigged(a, balls, ramp, { s, t });
    return;
  }
  const most = [Math.min(...balls.map(([x, , r]) => x - r * 1.2)), Math.min(...balls.map(([, y, r, ry = r]) => y - ry * 1.2)), Math.max(...balls.map(([x, , r]) => x + r * 1.2)), Math.max(...balls.map(([, y, r, ry = r]) => y + ry * 1.2))];
  a.fill(...most, null, (x, y) => {
    const row = Math.floor(y / h);
    const from = x + (mod(row, 2) * w) / 2;
    const col = Math.floor(from / w);
    const n = at(col, row, s);
    // A leaf is there or is not there, as a whole.
    const [mx, my] = [(col + 0.5) * w - (mod(row, 2) * w) / 2, (row + 0.5) * h];
    let best = null; let shade = 0;
    balls.forEach(([cx, cy, r, ry = r], i) => {
      const [dx, dy] = [(mx - cx) / r, (my - cy) / ry];
      const d = Math.hypot(dx, dy) + (n - 0.5) * ragged;
      if (d > 1) { if (best !== null && d < 1.25 && dy < 0) shade = 0; return; }
      best = { dx, dy, d, i };
    });
    if (!best) return null;
    // Whatever is in front and a little higher keeps the light from it.
    for (let i = best.i + 1; i < balls.length; i++) { const [cx, cy, r, ry = r] = balls[i]; const d = Math.hypot((mx - 1 - cx) / r, (my - 3 - cy) / ry); if (d < 1.12) { shade = 1; break; } }
    const light = -(best.dx * 0.55 + best.dy * 0.95);
    const [u, v] = [Math.floor(mod(from, w)), mod(y, h)];
    let k = t + light * much + (n - 0.5) * 1.5 - shade * 1.1;
    if (v === h - 1 && u > 0) k -= 0.6; else if (v === 0 && u < w - 1) k += 0.45;
    if (spots && n > 1 - spots.much) return tone(spots.ramp, 3 + light * 1.2 + (v === 0 ? 1 : 0));
    return tone(ramp, k);
  });
}

/** Grass that stands up along a row, or along the one that [y] says for each column. */
function tufts(a, x0, x1, y, ramp, { s = 3, high = 4, much = 0.5, t = 2.4 } = {}) {
  const row = typeof y === 'function' ? y : () => y;
  for (let x = x0; x < x1; x++) { const n = at(x, 0, s); if (n < much) { const tall = 1 + Math.floor(at(x, 1, s) * high); for (let k = 0; k < tall; k++) a.set(x, row(x) - k, tone(ramp, t + (k / tall) * 1.8 + (n < much / 3 ? 0.6 : 0))); } }
}

/** What [draw] draws on a board of its own that stands on the pixel [foot] of it: with a [rim] in the colours of what it is beside. */
function board(wide, tall, foot, draw, rim = true) {
  const a = new Art(wide, tall);
  draw(a);
  if (rim) a.rim(0.55, 0.36);
  a.foot = foot;
  return a;
}
/** [n] of them: draw is told how far through them it is, from 0 to 1, and which it is at. */
const frames = (n, wide, tall, foot, draw, rim = true) => Array.from({ length: n }, (_, i) => board(wide, tall, foot, (a) => draw(a, i / n, i), rim));

const Kit = { R, DAY_SKY, NIGHT_SKY, LINE, lamp, Art, rgb, hex, mix, mod, at, soft, rough, tone, dots, bands, finer, BAYER, moonlit, tiles, bricks, plain, planks, straw, barrel, under, both, leaves, twigged, bough, tufts, board, frames };
module.exports = Kit;
