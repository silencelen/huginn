'use strict';
/** What moves out there: a fire, the sails of the mill, clouds, boats and gulls. Each a board, or as many as it has pictures. */
const { R, mix, tone, bands, board, frames } = require('./kit');
const { SKY, BEHIND } = require('./lands');

const FLAME = ['#d9472f', '#f0782f', '#f9a63a', '#fdd25c', '#fff3b0'];
/** A fire, burning. */
const fire = () => frames(4, 20, 26, [10, 23], (a, t, i) => {
  a.fill(0, 0, 19, 25, (x, y) => { const v = (23 - y) / (15 + (i % 2) * 3); if (v < 0 || v > 1) return false; const c = 10 + Math.sin(v * 5 + i * 1.7) * 1.8 * v; return Math.abs(x + 0.5 - c) < 5.4 * Math.sin(Math.min(1, 1 - v * 0.96) * 1.5) * (1 - v * 0.42); }, (x, y) => { const v = (23 - y) / 17; const c = 10 + Math.sin(v * 5 + i * 1.7) * 1.8 * v; return tone(FLAME, 4.4 - v * 2.6 - Math.abs(x + 0.5 - c) * 0.62); }, (x, y) => { const v = (23 - y) / 17; const c = 10 + Math.sin(v * 5 + i * 1.7) * 1.8 * v; return tone(FLAME, 4.6 - v * 2.4 - Math.abs(x + 0.5 - c) * 0.6); });
  a.set(6 + i * 2, 5 - i, '#fdd25c', '#fdd25c'); a.set(13 - i, 3 + i, '#f9a63a', '#f9a63a'); 
}, false);

/** The sails of the mill, one quarter of the way round. */
const sails = () => frames(8, 31, 31, [15, 15], (a, t) => {
  a.layer = BEHIND;
  for (let q = 0; q < 4; q++) { const w = ((q + t) * Math.PI) / 2 + 0.4; const [c, s] = [Math.cos(w), Math.sin(w)]; a.way([[15, 15], [15 + c * 13, 15 + s * 13]], 1, '#6e4b41'); for (let k = 4; k < 13; k++) for (const o of [1, 2]) a.set(15 + c * k - s * o, 15 + s * k + c * o, o === 1 ? '#fffaf0' : '#e6d9c6'); }
  a.rect(14, 14, 2, 2, '#4a3540');
}, false);
const CLOUD = ['#a5c3df', '#bfd6e8', '#d9e9f2', '#eff7fa', '#ffffff'];
const NIGHT_CLOUD = ['#1c2858', '#253366', '#2f3f75', '#3c4e86', '#4b5f97'];
const cloud = (s, form) => board(Math.round(76 * s), Math.round(44 * s), [Math.round(38 * s), Math.round(36 * s)], (a) => {
  a.layer = SKY;
  const [x, y] = [38 * s, 31 * s]; const balls = form.map(([dx, dy, r]) => [x + dx * s, y + dy * s, r * s]); const foot = y + 5 * s;
  const lit = (px, py, p, q, b) => { let k = null; for (const [cx, cy, r] of balls) { const [dx, dy] = [(px + 0.5 - cx) / r, (py + 0.5 - cy) / r]; if (dx * dx + dy * dy <= 1) k = Math.max(k ?? -9, b - dy * p - dx * q); } return k; };
  a.fill(0, 0, a.wide - 1, foot, null, (px, py) => { const k = lit(px, py, 1.7, 0.7, 3.1); return k === null ? null : bands(CLOUD, k - ((py - y) / (6 * s)) * 0.9, px, py, 0.3); }, (px, py) => tone(NIGHT_CLOUD, lit(px, py, 1.5, -0.6, 2.6) ?? 0));
}, false);
const FORMS = [[[-15, 0, 8], [15, 1, 8], [-6, -5, 11], [6, -8, 12], [0, 0, 12], [22, 4, 5], [-22, 4, 5]], [[-20, 1, 7], [-9, -4, 10], [4, -6, 9], [15, -10, 11], [22, 0, 8], [2, 1, 9], [30, 4, 5], [-28, 4, 5]], [[-10, 0, 9], [4, -4, 11], [14, 1, 8], [-18, 3, 6], [22, 4, 4]]];
const clouds = () => [cloud(1.1, FORMS[0]), cloud(1, FORMS[1]), cloud(0.72, FORMS[2])];
const boat = (sail, jib) => frames(2, 30, 28, [15, 25], (a, t, i) => { a.layer = BEHIND; const [x, y] = [15, 21 + i]; a.poly([[x - 1, y - 16], [x - 1, y - 2], [x - 10, y - 2]], (px) => (px < x - 4 ? mix(sail, '#ffffff', 0.3) : sail)); a.poly([[x + 1, y - 14], [x + 1, y - 2], [x + 8, y - 2]], jib); a.rect(x, y - 18, 1, 17, '#6e4b41'); a.rect(x + 1, y - 18, 3, 2, '#d76851'); a.poly([[x - 11, y - 1], [x + 11, y - 1], [x + 7, y + 4], [x - 8, y + 4]], (px, py) => (py < y ? '#e0a06a' : py < y + 2 ? '#c97b50' : '#8c4b40')); a.rect(x - 13, y + 4 - i, 26, 1, '#d9f2ec'); a.rect(x - 9, y + 5 - i, 18, 1, '#9cd0d9'); }, false);
const boats = () => [boat('#fffaf0', '#f2c6a8'), boat('#ee8d6d', '#fff3d6')];
const gull = () => frames(4, 15, 11, [7, 6], (a, t, i) => { a.layer = BEHIND; const h = [-3, -1, 2, -1][i]; for (const d of [-1, 1]) a.way([[7, 6], [7 + d * 3, 6 + h * 0.7], [7 + d * 6, 6 + h]], 1.4, d < 0 ? '#ffffff' : '#dfe9ee'); a.rect(5, 6, 5, 2, '#ffffff'); a.set(10, 6, '#f2b63d'); a.set(4, 7, '#dfe9ee'); for (const d of [-6, 6]) a.set(7 + d, 6 + h, '#4b4d63'); }, false);

module.exports = { fire, sails, clouds, boats, gull };
