'use strict';
/**
 * What there is on account of the weather in the town the garden is in: the umbrella, the water that stands in the grass after rain
 * and flies up when somebody jumps into it, the snowman from its first ball until there is little left of it, and what is under the
 * feet of whoever is on the ice. Each is as many boards as it has pictures.
 */
const { R, at, mix, mod, tone, frames, board } = require('./kit');

/** So much of its colour of the day something keeps by night that is beside whoever has a light with them. */
const NEAR_A_LIGHT = 0.45;
const NIGHT = '#141c40';

/** How much of a drop flies off the top of it, by the picture: [column, row from its top] of each. */
const OFF = [[[-9, 1], [6, -2], [13, 5]], [[-14, 6], [-3, -3], [10, 2]]];
/**
 * An umbrella over somebody whose feet are at its foot, who holds it behind their back: eight panels in two colours, a wave along its edge,
 * and a crook at the end of its stick. Two pictures of it held still, and two more for whoever walks. The rain flies off it.
 */
const umbrella = () => frames(4, 44, 54, [22, 51], (a, t, i) => {
  const [x, y] = [21, 51 - (i === 3 ? 1 : 0)];
  const top = y - 45;
  const [rx, ry] = [17, 13];
  a.way([[x + 0.5, top + 2], [x + 0.5, y - 12]], 1.2, tone(R.iron, 3));
  a.way([[x + 0.5, y - 12], [x + 0.5, y - 9.5], [x + 2.5, y - 9], [x + 3, y - 11]], 1.3, tone(R.wood, 2.4));
  const edge = (px) => { const u = mod(px - x + rx + 0.5, 8.5) / 8.5; return top + ry + 1 - Math.round(Math.sin(u * Math.PI) * 2.4); };
  a.fill(x - rx - 1, top, x + rx + 1, top + ry + 2, (px, py) => ((px - x) / rx) ** 2 + ((py - 0.5 - top - ry) / ry) ** 2 <= 1 && py <= edge(px), (px, py) => {
    const u = (px - x) / rx; const v = (py + 0.5 - top) / ry;
    const k = u / Math.max(0.24, Math.sqrt(Math.max(0, 1 - (1 - v) ** 2)));
    return tone(Math.floor((k + 1) * 2) % 2 ? R.red : R.cream, 3.8 - u * 1.1 - v * 0.9 - (Math.abs(mod((k + 1) * 2, 1) - 0.5) > 0.44 ? 0.9 : 0));
  });
  a.rect(x, top - 1, 2, 2, tone(R.iron, 3));
});
/** The same with what flies off it, which has no line round it; and by night not as dark as what nobody holds. */
const inRain = () => umbrella().map((a, i) => {
  a.cells.forEach((c, k) => { if (c && !a.dark.has(k)) a.dark.set(k, mix(c, NIGHT, NEAR_A_LIGHT)); });
  const top = 51 - (i === 3 ? 1 : 0) - 45;
  for (const [dx, dy] of OFF[i % 2]) { const [x, y] = [21 + dx, top + dy + Math.round((dx / 17) ** 2 * 9) - 2]; if (!a.has(x, y)) a.set(x, y, '#e4f0f8', '#a9bcd6'); if (!a.has(x + Math.sign(dx), y + 1)) a.set(x + Math.sign(dx), y + 1, '#c6dcea', '#7f95b5'); }
  return a;
});

const SNOWBALL = ['#8fa9cc', '#b4c8e0', '#d3e1ef', '#edf4fa', '#ffffff'];
const CARROT = ['#8a3d1e', '#c95d26', '#ee8a3a', '#ffb45e'];
/** A ball of snow round ([cx], [cy]), a little flat below. */
const ball = (a, cx, cy, r, s, flat = 1.06) => a.fill(cx - r - 1, cy - r - 1, cx + r + 1, cy + r + 1, (px, py) => Math.hypot(px + 0.5 - cx, (py + 0.5 - cy) * flat) <= r, (px, py) => {
  const d = -((px - cx) * 0.6 + (py - cy) * 0.8) / r;
  return SNOWBALL[Math.max(0, Math.min(4, Math.round(2.9 + d * 1.9 + (at(px >> 1, py >> 1, s) - 0.5) * 0.7)))];
});
/** One that is rolled along the ground to the left: four pictures of it, a quarter of the way round further on in each. */
const snowball = () => frames(4, 22, 16, [11, 14], (a, t) => {
  const [cx, cy, r] = [11.5, 8.5, 5.8];
  a.cast(12, 14, 6, 2);
  a.fill(4, 1, 18, 15, (px, py) => Math.hypot(px + 0.5 - cx, py + 0.5 - cy) <= r, (px, py) => {
    const [u, v] = [px + 0.5 - cx, py + 0.5 - cy];
    // What has stuck to it goes round with it, the light on it does not.
    const [p, q] = [u * Math.cos(t * 2 * Math.PI) - v * Math.sin(t * 2 * Math.PI), u * Math.sin(t * 2 * Math.PI) + v * Math.cos(t * 2 * Math.PI)];
    const mark = [[2.6, 1.4, 1.5], [-2.4, -2.2, 1.2], [-1.6, 3.2, 1.1]].some(([mx, my, mr]) => Math.hypot(p - mx, q - my) < mr);
    return SNOWBALL[Math.max(0, Math.min(4, Math.round(2.9 - ((u * 0.6 + v * 0.8) / r) * 1.9 - (mark ? 1.3 : 0))))];
  });
});
const hat = (a, x, y) => { a.rect(x - 7, y, 15, 2, tone(R.iron, 1.6)); a.rect(x - 4, y - 7, 9, 7, (px) => tone(R.iron, 2.4 - (px - x) * 0.18)); a.rect(x - 4, y - 2, 9, 2, tone(R.red, 3)); };
const eyes = (a, x, y) => { for (const dx of [-3, 2]) a.rect(x + dx, y, 2, 2, '#2a2140'); };
const nose = (a, x, y, droops = 0) => a.poly([[x, y], [x - 7, y + 2 + droops], [x, y + 2]], (px, py) => tone(CARROT, 2 - (py - y) * 0.6));
const scarf = (a, x, y, wide = 7.4) => {
  a.fill(x - wide - 1, y - 2, x + wide + 1, y + 2, (px, py) => Math.abs(py + 0.5 - (y + Math.sin((px - x) / 5) * 0.8)) < 1.8 && Math.abs(px + 0.5 - x) < wide, (px) => tone(R.teal, 3.6 - (px - x) / 9 - (mod(px, 4) < 1 ? 1.3 : 0)));
  a.fill(x + 3, y, x + 7, y + 10, null, (px, py) => (mod(py, 4) < 1 ? tone(R.teal, 2) : tone(R.teal, 3.2 - (px - x) * 0.1)));
};
const twig = (a, x, y, d) => { const c = tone(R.bark, 2.4); a.way([[x, y], [x + d * 7, y - 6], [x + d * 10, y - 9]], 1.3, c); a.way([[x + d * 7, y - 6], [x + d * 10, y - 5]], 1, c); };

/** It in seven steps: a ball, a large one, two, with a head, with all that belongs to it; and then it leans, and at last there is a heap with its hat and its carrot on it. */
const snowman = () => frames(7, 44, 58, [21, 54], (a, t, i) => {
  const [x, y] = [21, 54];
  a.cast(x + 2, y, [6, 12, 13, 13, 13, 15, 16][i], 3);
  if (i === 0) { ball(a, x + 0.5, y - 5, 5.5, 1); return; }
  if (i < 5) {
    ball(a, x + 0.5, y - 10, 11, 2);
    if (i > 1) ball(a, x + 0.5, y - 25, 8.4, 3);
    if (i > 2) ball(a, x + 0.5, y - 36, 6.4, 4);
    if (i < 4) return;
    eyes(a, x, y - 38); nose(a, x, y - 36);
    for (const k of [0, 1, 2]) a.rect(x - 1, y - 28 + k * 5, 2, 2, '#3c3350');
    scarf(a, x, y - 30); hat(a, x, y - 43);
    for (const d of [-1, 1]) twig(a, x + d * 7, y - 25, d);
    return;
  }
  // Water runs out from under it.
  a.disc(x + 1, y - 0.5, 15 + (i - 5) * 3, 2.4, (px, py) => (py < y - 1 ? '#c3d8e4' : '#9dbccd'));
  if (i === 5) {
    // It has got smaller, and leans over.
    ball(a, x + 0.5, y - 7, 10.4, 2, 1.36); ball(a, x + 2, y - 18, 7.2, 3, 1.14); ball(a, x + 5, y - 26.5, 5.3, 4, 1.1);
    eyes(a, x + 5, y - 28); nose(a, x + 4, y - 26, 2); for (const k of [0, 1]) a.rect(x + 1 - k, y - 20 + k * 6, 2, 2, '#3c3350');
    scarf(a, x + 4, y - 21, 6.6);
    a.stamp(leaning(), x - 6, y - 43); twig(a, x - 5, y - 17, -1); a.way([[x + 9, y - 15], [x + 15, y - 10], [x + 16, y - 7]], 1.3, tone(R.bark, 2.4));
    return;
  }
  ball(a, x - 1, y - 3.4, 10.4, 2, 2.5); ball(a, x + 5, y - 4, 6, 3, 1.6);
  a.stamp(leaning(), x - 9, y - 17); a.rect(x + 6, y - 6, 2, 2, '#3c3350'); a.rect(x - 9, y - 2, 2, 2, '#3c3350');
  a.poly([[x + 11, y - 1], [x + 18, y - 3], [x + 12, y - 4]], (px, py) => tone(CARROT, 2.4 - (py - y + 4) * 0.5)); a.way([[x - 18, y - 1], [x - 10, y - 5]], 1.3, tone(R.bark, 2.4)); a.fill(x + 1, y - 3, x + 9, y - 1, null, (px) => tone(R.teal, 3.2 - (mod(px, 4) < 1 ? 1.3 : 0)));
});
/** Its hat, as it sits on something that leans. */
function leaning() {
  return board(24, 18, [0, 0], (a) => {
    const [c, s] = [Math.cos(0.32), Math.sin(0.32)];
    const [x, y] = [11, 11];
    a.fill(0, 0, 23, 17, (px, py) => { const [u, v] = [(px - x) * c + (py - y) * s, -(px - x) * s + (py - y) * c]; return (Math.abs(u) <= 7.4 && v >= 0 && v < 2) || (Math.abs(u) <= 4.4 && v >= -7 && v < 0); }, (px, py) => { const [u, v] = [(px - x) * c + (py - y) * s, -(px - x) * s + (py - y) * c]; return v >= 0 ? tone(R.iron, 1.6) : v >= -2 ? tone(R.red, 3) : tone(R.iron, 2.4 - u * 0.18); });
  }, false);
}

/** Water in the grass in three shapes, with the sky in it. */
const POOLS = [[[0, 0, 14, 3.4], [6, 1, 11, 2.6]], [[0, 0, 10, 2.8], [-6, 1, 7, 2]], [[-3, 0, 15, 3], [7, -1, 10, 2.4]]];
const puddle = () => POOLS.map((some, i) => board(42, 14, [21, 8], (a) => {
  const [x, y] = [21, 7];
  for (const [dx, dy, rx, ry] of some) a.disc(x + dx, y + dy + 0.8, rx + 1, ry + 0.8, '#4d6f63');
  for (const [dx, dy, rx, ry] of some) a.disc(x + dx, y + dy, rx, ry, (px, py) => mix('#8fb0c4', '#c9dbe6', Math.max(0, Math.min(1, 0.55 - (py - y) * 0.16 + (at(px >> 2, py, 3 + i) - 0.5) * 0.5))));
}, false));
/** Small rings where drops fall into it, one after the other: each grows and is gone. */
const RINGS = 8;
const rings = () => frames(RINGS, 34, 9, [17, 4], (a, t, i) => {
  for (const [k, [cx, cy]] of [[-9, 0], [4, 1], [-2, -1], [10, 0]].entries()) {
    const r = mod(i - k * 2, RINGS);
    if (r > 4) continue;
    if (!r) { a.set(17 + cx, 4 + cy, '#ffffff', '#a9bcd6'); continue; }
    for (const d of [-1, 1]) for (let q = 0; q < (r > 1 ? 2 : 1); q++) a.set(17 + cx + d * (r - q), 4 + cy + (q ? 1 : 0), r > 3 ? '#b9d2e0' : '#eef6fa', r > 3 ? '#4e658c' : '#8ea3c4');
  }
}, false);

/** Water that flies up to both sides of whoever has jumped into it. */
const SPLASH = 7;
const splash = () => frames(SPLASH, 46, 34, [23, 31], (a, t) => {
  const u = t + 0.5 / SPLASH;
  for (let i = 0; i < 18; i++) {
    const side = i % 2 ? 1 : -1;
    const [dx, high] = [side * (4 + at(i, 2, 2) * 15), 7 + at(i, 3, 2) * 13];
    const [x, y] = [23 + side * 3 + dx * u, 30 - high * 4 * u * (1 - u)];
    const c = i % 3 ? ['#cfe6f2', '#8fa8c8'] : ['#ffffff', '#c3d2e8'];
    a.set(x, y, ...c); if (i % 4 === 0 && u < 0.7) a.set(x, y + 1, ...c);
  }
  // Where it came down the water goes apart.
  const r = 6 + u * 11;
  for (const d of [-1, 1]) for (let k = 0; k < 3; k++) if (u < 0.85) a.set(23 + d * (r + k), 31 - (k === 1 ? 1 : 0), '#eef6fa', '#8ea3c4');
}, false);

/** Two blades under the feet of whoever is on the ice, and the ice that comes off where they go: two pictures. */
const skates = () => frames(2, 30, 6, [15, 3], (a, t, i) => {
  for (const d of [-1, 1]) {
    const x = 15 + d * 5;
    a.rect(x - 3, 3, 7, 1, '#dfeaf2', '#aebfd6'); a.set(x - 4, 2, '#dfeaf2', '#aebfd6'); a.set(x - 2, 2, '#7f8ea6'); a.set(x + 2, 2, '#7f8ea6');
  }
  for (const [x, y] of i ? [[24, 3], [27, 2], [26, 4]] : [[25, 4], [28, 3]]) a.set(x, y, '#ffffff', '#c3d2e8');
}, false);

/** All of it, by its name. */
const weather = () => ({
  umbrella: inRain(), rings: rings(), splash: splash(), skates: skates(), snowball: snowball(),
  ...Object.fromEntries(snowman().map((a, i) => [`snowman ${i}`, a])), ...Object.fromEntries(puddle().map((a, i) => [`puddle ${i}`, a])),
});

module.exports = { weather, RINGS, SPLASH };
