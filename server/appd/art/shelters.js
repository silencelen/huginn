'use strict';
/** Where it stays when it is away from home, from outside: a tent in the woods, a cabin under the mountains, and a hut by the sea. */
const { R, mod, tone, bricks, planks, board } = require('./kit');
const { SNOW } = require('./lands');
const { round, pane, door } = require('./houses');

/** By the sea: a hut of boards, a towel, and something to sit under. */
const hut = () => board(112, 78, [44, 70], (a) => {
  const [x, F] = [40, 68];
  for (const dx of [-15, -1, 13]) a.rect(x + dx, F - 4, 3, 5, (px) => R.wood[px === x + dx ? 3 : 1]);
  a.rect(x - 17, F - 33, 34, 29, (px, py) => { const n = mod(Math.floor((px - x + 17) / 4), 2); return tone(n ? R.cream : R.red, (n ? 4.2 : 3.4) - (px - x) * 0.03 - (py < F - 30 ? 1 : 0)); }); a.rect(x - 19, F - 5, 38, 2, (px, py) => R.wood[py === F - 5 ? 5 : 3]);
  a.poly([[x - 17, F - 33], [x, F - 50], [x + 17, F - 33]], (px) => { const n = mod(Math.floor((px - x + 17) / 4), 2); return tone(n ? R.cream : R.red, (n ? 4.2 : 3.4) - (px - x) * 0.03); });
  a.way([[x - 21, F - 31], [x, F - 53]], 3, () => R.teal[4]); a.way([[x, F - 53], [x + 21, F - 31]], 3, () => R.teal[2]);
  round(a, x, F - 38, 3.2, { frame: R.cream });
  a.rect(x - 6, F - 26, 12, 21, planks(R.teal, { w: 3, t: 3.4 })); a.rect(x - 7, F - 27, 14, 1, R.cream[5]); a.rect(x - 7, F - 27, 1, 22, R.cream[4]); a.rect(x + 6, F - 27, 1, 22, R.cream[2]); a.set(x + 3, F - 15, R.gold[4]); a.rect(x - 5, F - 2, 10, 2, (px, py) => R.wood[py === F - 2 ? 5 : 2]);
  // A ring to hold on to in the water.
  a.fill(x + 8, F - 26, x + 17, F - 16, (px, py) => { const d = Math.hypot(px + 0.5 - x - 12.5, py + 0.5 - F + 20); return d < 4.4 && d > 1.9; }, (px, py) => (mod(Math.floor(Math.atan2(py - F + 20, px - x - 12.5) / (Math.PI / 4) + 0.5), 2) ? R.red[3] : '#ffffff'));
  // Something to sit under.
  const u = 84; a.way([[u + 1, F], [u - 3, F - 44]], 1.6, () => R.wood[4]); a.fill(u - 24, F - 52, u + 19, F - 33, (px, py) => { const q = (px + 0.5 - u + 2.5) / 21; return Math.abs(q) < 1 && py + 0.5 > F - 50 + 13 * q * q && py + 0.5 < F - 36 + 1.6 * Math.cos(q * Math.PI * 4); }, (px, py) => { const q = (px + 0.5 - u + 2.5) / 21; const n = Math.floor((Math.asin(q) / Math.PI + 0.5) * 7); return tone(mod(n, 2) ? R.gold : R.red, 3.8 - q * 1.2 - (py - F + 50) * 0.05); }); a.disc(u - 3, F - 51, 1.6, 1.6, R.gold[5]);
  a.poly([[u - 18, F - 1], [u - 13, F - 6], [u + 17, F - 6], [u + 12, F - 1]], (px, py) => (mod(Math.floor((px + py) / 4), 2) ? R.blue[4] : R.cream[5])); a.poly([[u - 18, F - 1], [u + 12, F - 1], [u + 12, F], [u - 18, F]], R.blue[2]);
  a.poly([[x + 25, F - 7], [x + 33, F - 7], [x + 32, F], [x + 26, F]], (px) => tone(R.gold, 4 - (px - x - 29) * 0.3)); a.way([[x + 25, F - 7], [x + 29, F - 11], [x + 33, F - 7]], 1, () => R.gold[2]); a.way([[x + 31, F - 6], [x + 36, F - 14]], 1.2, () => R.teal[3]);
  a.cast(x + 3, F + 1.5, 24, 2.6); a.cast(u, F + 1.5, 22, 2.4); a.glow(x, F - 30, 26, 0.45); a.door = [x, F]; a.leaf = [x - 6, F - 26, 12, 21, 0];
});
/** Under the mountains: a cabin of logs, with a fire in it. */
const cabin = (snow = false) => board(104, 82, [48, 74], (a) => {
  const [x, F] = [46, 72]; const w = 25;
  a.rect(x + 16, F - 58, 9, 26, bricks(R.stone, { w: 5, h: 4, t: 3.2, some: 0.7, lit: (px) => -(px - x - 20) * 0.2 })); a.rect(x + 15, F - 59, 11, 2, snow ? SNOW[5] : R.stone[4]);
  a.rect(x - w, F - 27, 2 * w, 27, (px, py) => { const v = mod(py - F, 5); return tone(R.wood, (v === 0 ? 1.2 : v === 1 ? 4.2 : v < 4 ? 3.2 : 2.2) - (px - x) * 0.025 - (py < F - 24 ? 1 : 0)); }); for (const d of [-1, 1]) for (let y = F - 25; y < F; y += 5) a.disc(x + d * w, y + 1.5, 2.6, 2.6, (px, py) => (Math.hypot(px + 0.5 - x - d * w, py + 0.5 - y - 1.5) < 1.2 ? R.thatch[2] : R.thatch[4]));
  a.rect(x - w - 1, F - 3, 2 * w + 2, 3, bricks(R.stone, { w: 6, h: 3, t: 3, some: 0.8 }));
  const slope = (px) => F - 52 + Math.abs(px + 0.5 - x) * 0.82;
  a.fill(x - w, F - 52, x + w, F - 27, (px, py) => py > slope(px), planks(R.wood, { w: 4, t: 3 }));
  const roofed = snow ? (px, py) => tone(SNOW, 4.8 - (py - slope(px)) * 0.3 - (px > x ? 1.2 : 0)) : (px, py) => tone(R.bark, 4 - (py - slope(px) + 5) * 0.5 - (px > x ? 0.9 : 0) + (mod(px, 5) === 0 ? -0.8 : 0));
  a.fill(x - w - 7, F - 60, x + w + 7, F - 20, (px, py) => py > slope(px) - 6 && py < slope(px) + (snow ? 1.5 : 1), roofed); for (const d of [-1, 1]) a.rect(x + d * (w + 6) - 1, F - 25, 2, 2, R.bark[1]);
  round(a, x, F - 36, 3.4, { frame: R.cream });
  pane(a, x - 20, F - 20, 11, 10, { bars: 2, box: snow ? false : 5 }); pane(a, x + 10, F - 20, 11, 10, { bars: 2, box: snow ? false : 6 }); door(a, x, F, 10, 17, R.red, { frame: R.cream, lamp: 0 }); a.glow(x, F - 14, 34, 0.4);
  // Wood for it, and an axe in a block.
  for (let r = 0; r < 3; r++) for (let i = 0; i < 4 - r; i++) { const [lx, ly] = [x + 34 + i * 5 + r * 2.5, F - 2.4 - r * 4.4]; a.disc(lx, ly, 2.7, 2.7, (px, py) => (Math.hypot(px + 0.5 - lx, py + 0.5 - ly) < 1.1 ? R.thatch[2] : Math.hypot(px + 0.5 - lx, py + 0.5 - ly) < 2 ? R.thatch[4] : R.bark[2])); if (snow && r === 2) a.rect(lx - 2, ly - 3, 5, 1, SNOW[5]); }
  a.rect(x - 41, F - 7, 9, 7, (px, py) => (py < F - 5 ? R.thatch[4] : tone(R.bark, 3.4 - (px - x + 41) * 0.2))); a.way([[x - 36, F - 7], [x - 41, F - 17]], 1.6, () => R.wood[4]); a.poly([[x - 38, F - 11], [x - 32, F - 12], [x - 33, F - 7], [x - 36, F - 7]], R.iron[4]);
  a.cast(x + 6, F + 1.5, 36, 2.8);
});
/** In the woods: a tent, and a log beside the fire. */
const tent = () => board(116, 74, [44, 66], (a) => {
  const [x, F] = [40, 64];
  for (const [ax, bx] of [[-4, 6], [4, -6], [1, -1]]) a.way([[x + ax, F - 44], [x + bx * 0.4, F - 58]], 1.4, () => R.bark[4]);
  a.poly([[x - 27, F], [x - 3, F - 50], [x + 3, F - 50], [x + 27, F]], (px, py) => { const u = (px - x) / 27; const v = (py - F + 50) / 50; const band = (y0, h) => py > F - y0 && py < F - y0 + h; if (band(12, 7)) return tone(mod(Math.floor((px - x + (py - F + 12)) / 4), 2) ? R.red : R.gold, 3.4 - u); if (band(14, 2) || band(5, 2)) return R.teal[3]; if (v < 0.24) return tone(R.teal, 3 - u * 2); return tone(R.sand, 4.2 - u * 1.2 - v * 0.4 + (mod(px * 3 + py, 23) === 0 ? -0.6 : 0)); });
  a.poly([[x - 7, F], [x, F - 32], [x + 7, F]], (px, py) => tone(['#3b2436', '#5a3442', '#7a4a4a'], (py - F + 32) / 16), (px, py) => (py > F - 20 ? '#e9a052' : '#a8633f')); a.poly([[x, F - 32], [x + 7, F], [x + 13, F], [x + 6, F - 24]], (px, py) => tone(R.sand, 4.6 - (py - F + 30) * 0.03)); a.glow(x, F - 10, 26, 0.5); a.door = [x, F];
  a.disc(x - 9, F - 20, 3, 3, R.gold[4]); a.disc(x + 14, F - 24, 2.4, 2.4, R.red[3]);
  // A ring of stones for a fire, and somewhere to sit.
  const f = 84; for (let i = 0; i < 9; i++) { const w = (i / 9) * Math.PI * 2; a.disc(f + Math.cos(w) * 9, F - 1 + Math.sin(w) * 2.6, 2.4, 1.9, (px, py) => tone(R.stone, 3.6 - (py - F + 1) * 0.5)); } a.way([[f - 5, F - 1], [f + 4, F - 4]], 2, () => R.bark[2]); a.way([[f + 5, F - 1], [f - 4, F - 4]], 2, () => R.bark[3]);
  a.rect(f + 14, F - 6, 15, 7, (px, py) => tone(R.bark, 4 - (py - F + 6) * 0.45)); a.disc(f + 14, F - 2.5, 2.4, 3.6, (px, py) => R.thatch[Math.hypot(px + 0.5 - f - 14, py + 0.5 - F + 2.5) < 1.6 ? 3 : 4]);
  a.cast(x + 5, F + 1.5, 32, 2.8);
});

module.exports = { hut, cabin, tent };
