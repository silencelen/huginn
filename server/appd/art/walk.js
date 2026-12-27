'use strict';
/**
 * The whole way the buddy can go on foot, in one picture: the four lands side by side, the hills it lives in, the woods, the
 * mountains and the sea, and what is between each of them and the next.
 */
const K = require('./kit');
const L = require('./lands');
const { R, mod, at, rough, tone, leaves } = K;
const { TURF, BEHIND, HERE, LANDS, PATHS, SNOW, ALPS, COAST, WOODS } = L;

/** How far the hills go: past the last of its houses, and past what it builds beside that. */
const HOME = 1060;
const WIDE = HOME + 1585;
/** Each land: which column of it is at which of this one, and from where to where it goes. */
const PARTS = [
  { land: 'hills', shift: 0, from: 0, to: HOME },
  { land: 'clearing', shift: 325 - HOME, from: HOME, to: HOME + 475 },
  { land: 'alps', shift: -275 - HOME, from: HOME + 475, to: HOME + 1010 },
  { land: 'coast', shift: -715 - HOME, from: HOME + 1010, to: WIDE },
];
/** Where the land goes over into the next, so many columns to each side. */
const SEAMS = [[HOME, 46], [HOME + 475, 40], [HOME + 1010, 60]];
/** How wide a land is drawn: as far as it can be seen, for none of them can go on where it began. */
const EACH = 880;
const wideOf = (land) => (land === 'hills' ? HOME + SEAMS[0][1] : EACH);
const landAt = (x) => PARTS.find((p) => x < p.to) || PARTS.at(-1);

/** It in this [season]: a board. */
function walk(season = 'summer') {
  const out = new K.Art(WIDE, 300);
  const own = {};
  for (const p of PARTS) { const a = own[p.land] = new K.Art(wideOf(p.land), 300); LANDS[p.land](a, season, p.land === 'alps' ? { ends: true } : undefined); PATHS[p.land](a, 0, a.wide, season); }
  const copy = (p, x, y) => {
    const a = own[p.land];
    const [i, to] = [y * a.wide + x + p.shift, y * WIDE + x];
    out.cells[to] = a.cells[i];
    out.layers[to] = a.layers[i];
    if (a.dark.has(i)) out.dark.set(to, a.dark.get(i));
    if (a.plain.has(i)) out.plain.set(to, a.plain.get(i));
  };
  for (let x = 0; x < WIDE; x++) {
    const p = landAt(x); const n = PARTS.indexOf(p);
    for (let y = 0; y < 300; y++) {
      let q = p;
      SEAMS.forEach(([sx, half], i) => {
        if (Math.abs(x - sx) >= half || (i !== n && i !== n - 1)) return;
        const t = (x - sx) / half / 2 + 0.5; const [a, b] = [PARTS[i], PARTS[i + 1]];
        // The ground in patches, the sky in dots.
        const k = y >= TURF ? 0.5 + (rough(x / 13, y / 5, 60 + i) - 0.5) * 2.2 : i === 2 ? 0.5 + K.BAYER[mod(y, 4) * 4 + mod(x, 4)] * 0.94 : 0.5;
        q = k < t ? b : a;
      });
      copy(q, x, y);
    }
  }
  for (const p of PARTS) for (const [gx, gy, ...more] of own[p.land].glows) { const x = gx - p.shift; if (x >= p.from && x < p.to) out.glow(x, gy, ...more); }
  const cold = season === 'winter';
  // Up in the mountains snow lies in every winter, and on their first and last firs.
  const white = cold ? 0.95 : ALPS[season].white ? 0.5 : 0;
  // The edge of the woods, on both sides: leaves from their crowns down to the ground.
  const edge = (cx, d, s) => {
    const P = WOODS[season];
    // Its outline goes up nearly straight; inside that the leaves make an arch.
    const wall = (y) => cx + d * (-66 + 56 * Math.sin(Math.min(1, (198 - y) / 150) * Math.PI * 0.5) ** 0.8); const arch = (y) => cx + d * (-40 + 112 * (1 - Math.cos(Math.min(1, Math.max(0, (196 - y) / 122)) * Math.PI * 0.5)));
    const trunk = (x, w) => { for (let y = 60; y < TURF + 2; y++) { if (d * (x - wall(y)) < 14) continue; const more = Math.max(0, (y - TURF + 12) / 14) ** 2 * w * 0.6; for (let k = -w / 2 - more; k < w / 2 + more; k++) out.set(x + k, y, k < -w * 0.18 ? P.big[2] : k > w * 0.22 ? P.big[0] : P.big[1]); } };
    for (const [dx, w] of [[-26, 6], [-6, 9], [18, 10], [44, 9]]) trunk(cx + d * dx, w);
    const far = []; const near = [];
    for (let y = 200, r = 0; y > -10; y -= 12, r++) {
      const [x0, x1] = [wall(y), arch(y)]; const n = Math.max(1, Math.round(Math.abs(x1 - x0) / 14));
      for (let i = 0; i <= n; i++) { const x = x0 + ((x1 - x0) * (i + at(r, i, s) * 0.6 - 0.3)) / n; near.push([x, y + (at(r, i, s + 1) - 0.5) * 9, 12 + at(r, i, s + 2) * 7, 10 + at(r, i, s + 2) * 5]); }
      if (y > 60 && y < 186) far.push([x1 + d * 13, y + 3, 19, 15], [x1 + d * 20, Math.min(192, y + 20), 15, 13]);
    }
    const { high, crown } = P.edge || P;
    const fine = P.edge && { w: 2, h: 2, ragged: 0.45 };
    leaves(out, far, high, { s, much: 1.3, t: 1.4, w: 5, h: 3, ...fine });
    if (P.edge) K.twigged(out, far, P.high, { s, t: 1.6 });
    leaves(out, near, crown, { s: s + 2, much: 1.8, t: 2.3, ...fine });
    if (P.edge) K.twigged(out, near, P.crown, { s: s + 2, t: 2.6 });
    leaves(out, Array.from({ length: 11 }, (_, i) => [cx + d * (-78 + i * 13), TURF - 7 - at(i, 5, s) * 4, 9 + at(i, 6, s) * 5, 6 + at(i, 6, s) * 3]), P.bush, { s: s + 4, much: 1.5, t: 2.4, w: 3, h: 2 });
  };
  out.layer = BEHIND;
  edge(HOME, 1, 31);
  edge(HOME + 475, -1, 47);
  out.layer = HERE;
  // Firs stand before that on the side of the mountains.
  const P = ALPS[season];
  for (const [x, h] of [[503, 40], [517, 52], [531, 44], [544, 34], [558, 38], [572, 27], [587, 30]].map(([dx, tall]) => [HOME + dx, tall])) L.fir(out, x, TURF + 1, h, P.larch && at(x, 0, 3) < 0.4 ? P.larch : P.near, { t: 2.2, snow: white, s: x });
  // From the mountains down to the sea: a head of rock, with firs on its landward side.
  const C = COAST[season];
  const cliff0 = HOME + 925;
  out.layer = BEHIND;
  const head = (x) => { const u = (x - cliff0) / 150; if (u < 0 || u > 1) return TURF; const rise = Math.min(1, u * 1.7); return TURF - (Math.sin(rise * Math.PI * 0.5) * 42 + (rough(x / 14, 3, 5) - 0.5) * 9) * (u < 0.8 ? 1 : Math.max(0, 1 - ((u - 0.8) / 0.2) ** 2.2) * 0.86 + 0.02); };
  for (let x = cliff0; x < cliff0 + 152; x++) { const top = Math.round(head(x)); for (let y = top; y < TURF + 1; y++) { const d = y - top; const sea = x > cliff0 + 96; const cliff = rough((x + d * 0.3) / 4.2, y / 9, 71); const grass = d < 4 + rough(x / 7, 2, 9) * 6 || (!sea && rough(x / 9, y / 5, 13) > 0.42 + d * 0.004); const c = grass ? (cold ? tone(SNOW, 4.6 - d * 0.12) : tone((P.white ? C : P).grass, 3.4 - d * 0.16 + (rough(x / 6, y / 4, 8) - 0.5) * 2)) : tone(P.rock, 1.1 + cliff * 3.6 - (sea ? 0.2 : 0.8) + (d < 8 ? 0.4 : 0)); out.set(x, y, c); } }
  for (let x = cliff0 + 128; x < cliff0 + 164; x++) if (at(x, 0, 12) > 0.3) { out.set(x, 198 + Math.round(at(x, 1, 12) * 3), C.sea[5]); }
  for (const [x, h] of [[-4, 24], [8, 30], [21, 26], [35, 33], [48, 24], [63, 20]].map(([dx, tall]) => [cliff0 + dx, tall])) L.fir(out, x, Math.round(head(x)) + 4, h, P.larch && at(x, 0, 3) < 0.4 ? P.larch : P.near, { t: 2.2, snow: white, s: x });
  // Reeds and grass hide where its foot is.
  out.layer = HERE;
  K.tufts(out, cliff0 - 20, cliff0 + 160, TURF + 1, cold ? R.thatch : C.grass, { s: 77, high: 7, much: 0.5, t: 2.2 });
  return out;
}

module.exports = { WIDE, PARTS, walk };
