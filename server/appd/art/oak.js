'use strict';
/**
 * The oak the family lives in, for as many of them as there are, the eldest lowest: what is behind whoever sits there, what is
 * before them, and where that is: [column, row of their feet, whether they look to the right].
 */
const K = require('./kit');
const { R, at, tone, leaves, tufts } = K;

/** Where the nest of each of them is, from the foot of the trunk, and so many rows further down their feet are in it. */
const SEATS = [[-36, -33], [34, -45], [-31, -74], [30, -87], [-32, -116], [29, -129]];
const SITS = 4;

/** Bark on something that goes up and is [w](t) wide: ridges along it, light on its left. */
function trunk(a, points, w, ramp = R.bark, s = 1) {
  const long = points.slice(1).map((p, i) => Math.hypot(p[0] - points[i][0], p[1] - points[i][1]));
  const all = long.reduce((x, y) => x + y, 0);
  const mid = (t) => { let gone = 0; for (let i = 0; i < long.length; i++) { if (gone + long[i] >= t * all || i === long.length - 1) { const k = (t * all - gone) / long[i]; return points[i].map((v, j) => v + (points[i + 1][j] - v) * k); } gone += long[i]; } return points.at(-1); };
  // Rounded through its points.
  const curve = Array.from({ length: Math.ceil(all) + 1 }, (_, i) => { const t = i / Math.ceil(all); const some = [-0.09, -0.045, 0, 0.045, 0.09].map((d) => mid(Math.max(0, Math.min(1, t + d)))); return [0, 1].map((j) => some.reduce((v, p) => v + p[j], 0) / some.length); });
  curve.forEach(([cx, cy], i) => {
    const t = i / (curve.length - 1); const wide = w(t);
    const [nx, ny] = i < curve.length - 1 ? [curve[i + 1][0] - cx, curve[i + 1][1] - cy] : [cx - curve[i - 1][0], cy - curve[i - 1][1]];
    const l = Math.hypot(nx, ny) || 1; const [px, py] = [-ny / l, nx / l];
    for (let d = -wide / 2; d <= wide / 2; d += 0.45) {
      const u = d / wide;
      const lit = Math.abs(ny / l) > 0.55 ? -Math.sign(px) * u : -Math.sign(py) * u;
      const ridge = at(Math.floor((d + wide / 2) / 2.2 + Math.sin(i / 9 + s) * 0.8), Math.floor(i / 11), s);
      let k = 2.5 + lit * 3.4 + (ridge > 0.66 ? 0.8 : ridge < 0.3 ? -0.9 : 0);
      if (Math.abs(u) > 0.42 && lit < 0) k -= 0.7;
      a.set(Math.floor(cx + px * d), Math.floor(cy + py * d), tone(ramp, k));
      a.set(Math.floor(cx + px * d), Math.floor(cy + py * d) + (wide > 3 ? 1 : 0), tone(ramp, k));
    }
  });
  return curve;
}
/** A line of the ground's own round the foot of something, and its shade on the grass. */
const shade = (a, x, y, w) => a.cast(x + w * 0.18, y + 1.5, w, 3.2);

/** A nest of twigs, or the front of one: all of them are alike. */
function twigs(a, x, y, front) {
  const from = front ? 0 : -4;
  a.fill(x - 17, y + from, x + 17, y + 8, (px, py) => ((px + 0.5 - x) / 17) ** 2 + ((py + 0.5 - y) / (py < y ? 4 : 8)) ** 2 < 1, (px, py) => {
    const [u, v] = [px - x, py - y];
    const k = at(Math.floor((u + v * 2) / 3), Math.floor((v * 2 - u * 0.3) / 3), 7);
    return py < y && !front ? tone(R.bark, 0.6 + k) : tone(k > 0.72 ? R.thatch : R.bark, 2.4 + (k - 0.5) * 2.4 - (py - y) * 0.22 - (px - x) * 0.03);
  });
  if (front) for (let i = 0; i < 9; i++) { const dx = -16 + i * 4 + at(i, 1, 9) * 2; a.way([[x + dx, y + 2], [x + dx + (i % 2 ? 4 : -3), y - at(i, 2, 9) * 1.5]], 1, tone(R.thatch, 2 + at(i, 3, 9) * 2)); }
}

/** The board it is drawn on, and the pixel its foot is on. */
const [WIDE, TALL, X, Y] = [216, 232, 108, 219];

/** Before anybody lives in it: a young one. */
function young() {
  const [back, front] = [new K.Art(WIDE, TALL), new K.Art(WIDE, TALL)];
  shade(back, X, Y, 18);
  leaves(back, [[X - 10, Y - 38, 13, 11], [X + 12, Y - 40, 13, 11], [X + 1, Y - 50, 14, 12]], R.leaf, { s: 4, t: 1.2, much: 1.1 });
  const all = new K.Art(WIDE, TALL);
  for (const d of [-1, 1]) trunk(all, [[X + d, Y - 16], [X + d * 6, Y - 25], [X + d * 11, Y - 36]], (t) => 4 - t * 2.4, R.bark, d + 3);
  trunk(all, [[X + 1, Y + 1], [X - 1, Y - 14], [X + 2, Y - 30], [X, Y - 46]], (t) => 4 + 6 * (1 - t) ** 1.6 + (t < 0.12 ? (0.12 - t) * 46 : 0), R.bark, 2);
  back.stamp(all.rim(0.55, 0.3));
  leaves(back, [[X - 15, Y - 34, 11, 9], [X + 15, Y - 36, 12, 9], [X - 7, Y - 47, 13, 11], [X + 9, Y - 49, 12, 10], [X, Y - 57, 13, 10]], R.leaf, { s: 7, t: 2.9, much: 1.9 });
  tufts(front, X - 15, X + 18, Y + 3, R.grass, { s: 5, high: 4, much: 0.4 });
  for (const a of [back, front]) a.foot = [X, Y];
  return { back, front, seats: [] };
}

/** For [many] of them. On its last bough hangs a swing, if [swings]. */
function oak(many, swings = true) {
  if (!many) return young();
  const [x, y] = [X, Y];
  const [back, front] = [new K.Art(WIDE, TALL), new K.Art(WIDE, TALL)];
  const seats = SEATS.slice(0, many);
  const top = seats.at(-1)[1];
  shade(back, x, y, 34);
  const spine = [[x + 1, y + 1], [x - 3, y - 22], [x + 4, y - 48], [x - 2, y - 74], ...(top < -76 ? [[x + 3, y - 100]] : []), ...(top < -110 ? [[x - 1, y - 128]] : []), [x + 1, y + top - 24]];
  const w = (t) => 11 + 17 * (1 - t) ** 1.6 + (t < 0.09 ? (0.09 - t) * 130 : 0);
  // The leaves farther back are in the shade of the others.
  const far = [];
  for (const [sx, sy] of seats) { const d = Math.sign(sx); far.push([x + sx * 0.7, y + sy - 26, 17, 14], [x + sx + d * 12, y + sy - 16, 17, 14], [x + sx * 0.2, y + sy - 36, 18, 14]); }
  far.push([x - 14, y + top - 30, 22, 17], [x + 16, y + top - 32, 22, 17]);
  leaves(back, far, R.leaf, { s: 4, t: 1.2, much: 1.1 });
  const all = new K.Art(WIDE, TALL);
  for (const [sx, sy] of seats) {
    const d = Math.sign(sx);
    trunk(all, [[x + d * 2, y + sy + 24], [x + sx * 0.45, y + sy + 14], [x + sx * 0.86, y + sy + 7], [x + sx + d * 14, y + sy - 6], [x + sx + d * 20, y + sy - 18]], (t) => 8 - t * 5.5, R.bark, sx);
    trunk(all, [[x + sx * 0.5, y + sy + 13], [x + sx * 0.72, y + sy - 6], [x + sx * 0.6, y + sy - 22]], (t) => 4 - t * 2.5, R.bark, sx + 3);
  }
  trunk(all, spine, w, R.bark, 2);
  for (const [d, long, h] of [[-1, 25, 1], [1, 27, 2], [-1, 15, 4], [1, 13, 5]]) trunk(all, [[x + d * 9, y - 10], [x + d * (long * 0.62), y - 3 + (h > 3 ? 2 : 0)], [x + d * long, y + h]], (t) => 9 - t * 7, R.bark, long);
  // A hollow in it, and somebody's lamp in that.
  all.disc(x + 1, y - 39, 4.5, 6, R.bark[4]); all.disc(x + 1.5, y - 38.5, 3.8, 5.3, R.bark[0]); all.disc(x + 1.5, y - 37, 2.4, 3, '#4a2c34', '#ffcf70');
  all.glow(x + 1, y - 37, 17, 0.5);
  back.stamp(all.rim(0.55, 0.3));
  // Moss on its feet.
  for (let i = 0; i < 46; i++) { const [mx, my] = [Math.round(x - 24 + at(i, 1, 6) * 50), Math.round(y - 9 + at(i, 2, 6) * 11)]; if (all.has(mx, my) && !all.has(mx, my - 2)) for (let k = 0; k < 2; k++) back.set(mx, my + k, tone(R.moss, 4 - k)); }
  for (const [sx, sy] of seats) twigs(back, x + sx, y + sy, false);
  // And what is before the branches is in the light, but not before anybody's face.
  const near = [[x - 20, y + top - 38, 19, 15], [x + 21, y + top - 39, 18, 14], [x, y + top - 49, 23, 17]];
  for (const [sx, sy] of seats) { const d = Math.sign(sx); near.unshift([x + sx + d * 27, y + sy - 8, 12, 9], [x + sx + d * 21, y + sy - 27, 13, 10], [x + sx - d * 2, y + sy - 39, 14, 10]); }
  leaves(back, near.sort((p, q) => p[1] - q[1]), R.leaf, { s: 7, t: 2.9, much: 1.9 });
  if (many > 1 && swings) { const [sx, sy] = [x + 58, y - 38]; for (const d of [0, 11]) back.way([[sx + d, sy], [sx + d, y - 9]], 1, '#d9c08f'); back.rect(sx - 2, y - 9, 16, 2, '#a0704d'); back.rect(sx - 2, y - 7, 16, 1, '#553538'); trunk(back, [[x + 30, y - 36], [x + 52, y - 41], [x + 76, y - 40]], (t) => 5 - t * 3, R.bark, 5); leaves(back, [[x + 80, y - 42, 11, 8], [x + 68, y - 47, 9, 7]], R.leaf, { s: 9, t: 2.9 }); }
  for (const [sx, sy] of seats) twigs(front, x + sx, y + sy, true);
  tufts(front, x - 30, x + 34, y + 3, R.grass, { s: 5, high: 4, much: 0.4 });
  for (const a of [back, front]) a.foot = [X, Y];
  return { back, front, seats: seats.map(([sx, sy]) => [sx, sy + SITS, sx < 0]) };
}

/** The front of a nest alone, where [NEST] of its board is the pixel somebody in it has under their feet. */
const NEST = [16, 30];
function nest() {
  const a = new K.Art(32, 32);
  twigs(a, NEST[0], NEST[1] - SITS, true);
  a.foot = NEST;
  return a;
}

module.exports = { SEATS, oak, nest };
