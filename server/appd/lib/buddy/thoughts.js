'use strict';
/**
 * What can be on the buddy's mind, and what it can bring home, as small pictures. The first are seen in a cloud over its
 * head (things.js), the others stand in the garden (garden.js) and are in its hands on the way there. Which of them it
 * has, it decides by itself (mind.js).
 *
 * All of them are drawn without their line, which goes round them at the end.
 */

const { DAY: T, Board, mix } = require('./land');

const WHITE = '#fffaf0';

/** Fills the shape between [points] on [b]. */
function shape(b, points, colour) {
  const ys = points.map(([, y]) => y);
  for (let y = Math.floor(Math.min(...ys)); y <= Math.max(...ys); y++) {
    const cuts = [];
    points.forEach(([ax, ay], i) => {
      const [bx, by] = points[(i + 1) % points.length];
      if (ay <= y + 0.5 !== by <= y + 0.5) cuts.push(ax + ((y + 0.5 - ay) / (by - ay)) * (bx - ax));
    });
    cuts.sort((p, q) => p - q);
    for (let i = 0; i + 1 < cuts.length; i += 2) b.box(Math.round(cuts[i]), y, Math.max(1, Math.round(cuts[i + 1]) - Math.round(cuts[i])), 1, colour);
  }
}

/** [draw]'s picture on a board of this size, with a line round it. */
function drawn(wide, tall, draw, line = T.line) {
  const b = new Board(wide, tall);
  draw(b);
  b.outline(line);
  return b;
}

/** What [table] draws under the name [id], and only what it has of its own: every object also answers to `constructor`. */
function drawerOf(table, id) {
  const draw = Object.hasOwn(table, id) ? table[id] : null;
  if (typeof draw !== 'function') throw new TypeError(`there is no picture called ${id}`);
  return draw;
}

/** So wide and high is each thought at most: what a cloud has room for. */
const SIDE = 26;

const THOUGHTS = Object.freeze({
  moon(b) {
    for (let y = 1; y < 24; y++) for (let x = 1; x < 24; x++) if (Math.hypot(x - 11.5, y - 12.5) < 10.5 && Math.hypot(x - 16.5, y - 8.5) >= 9) b.put(x, y, x + y < 20 ? '#fff4bd' : '#ffe071');
    for (const [x, y, w, h] of [[19, 4, 1, 5], [17, 6, 5, 1]]) b.box(x, y, w, h, T.gold[1]);
  },
  sun(b) {
    for (let i = 0; i < 8; i++) { const a = (i * Math.PI) / 4; b.box(12 + Math.cos(a) * 10, 12 + Math.sin(a) * 10, 2, 2, T.gold[1]); }
    b.oval(13, 13, 6.5, 6.5, '#ffe071');
    b.oval(12, 12, 4, 4, '#fff4bd');
  },
  star(b) {
    shape(b, Array.from({ length: 10 }, (_, i) => { const a = ((i * 36 - 90) * Math.PI) / 180; const r = i % 2 ? 5 : 11.5; return [13 + r * Math.cos(a), 13.5 + r * Math.sin(a)]; }), '#ffe071');
    b.oval(11.5, 12, 3, 3, '#fff4bd');
  },
  rain(b) {
    b.oval(12, 10, 10, 4, '#aab3c0'); b.oval(8, 7, 5, 5, '#aab3c0'); b.oval(15, 6, 6, 5, '#aab3c0'); b.oval(14, 5, 3, 2, '#d3dae2');
    for (const [x, y] of [[6, 17], [12, 19], [18, 17]]) { b.box(x, y, 2, 4, '#5aa9d6'); b.box(x, y, 1, 2, '#9fdcf0'); }
  },
  snowman(b) {
    b.oval(13, 18, 7.5, 6.5, '#ffffff'); b.oval(13, 9.5, 5, 4.5, '#ffffff'); b.box(16, 19, 4, 3, '#dbe7ee'); b.box(15, 10, 2, 3, '#dbe7ee');
    b.box(9, 2, 8, 4, '#3b4470'); b.box(7, 5, 12, 1, '#3b4470'); b.box(9, 13, 9, 2, T.red[1]); b.box(16, 14, 2, 4, T.red[1]);
    b.put(11, 8, T.line); b.put(14, 8, T.line); b.box(12, 10, 3, 1, '#f2a33a'); b.put(13, 17, T.line); b.put(13, 20, T.line);
  },
  flower(b) {
    b.box(12, 13, 2, 11, T.leaf[1]); b.oval(16.5, 19, 3.5, 2, T.leaf[1]); b.box(12, 14, 1, 9, T.leaf[0]);
    for (const [x, y] of [[13, 4], [18, 8], [16, 13], [10, 13], [8, 8]]) b.oval(x, y, 3.4, 3.4, '#ffb3c1');
    b.oval(13, 9, 3, 3, T.gold[1]);
  },
  tree(b) {
    b.box(11, 15, 4, 9, T.bark[1]); b.box(14, 15, 1, 9, T.bark[2]);
    b.oval(8, 13, 6, 5, T.leaf[1]); b.oval(18, 13, 6, 5, T.leaf[1]); b.oval(13, 8, 8, 6.5, T.leaf[1]); b.oval(10, 6, 4, 2.5, T.leaf[0]); b.oval(18, 15, 4, 2, T.leaf[2]);
    for (const [x, y] of [[8, 13], [16, 10], [19, 13]]) b.box(x, y, 2, 2, T.red[1]);
  },
  home(b) {
    b.oval(13, 10, 7.5, 8, T.red[1]); b.box(15, 4, 3, 5, T.red[2]); b.box(6, 10, 15, 14, T.wall[1]); b.box(16, 10, 5, 14, T.wall[2]); b.box(7, 10, 2, 14, T.wall[0]);
    b.oval(13, 14, 2.4, 2.4, T.glass[0]); b.box(10, 18, 6, 6, T.bark[1]); b.box(15, 21, 1, 1, T.gold[1]);
  },
  egg(b) {
    b.oval(13, 15, 8, 9, '#f6ecd9'); b.oval(13, 11, 6.5, 8.5, '#f6ecd9'); b.oval(10.5, 9, 2.5, 3.5, '#ffffff');
    for (const [x, y, r] of [[16, 11, 1.8], [10, 17, 2.2], [17, 18, 1.6]]) b.oval(x, y, r, r, '#97a4c0');
  },
  heart(b) {
    b.oval(8.5, 9.5, 5.5, 5.5, T.red[1]); b.oval(17.5, 9.5, 5.5, 5.5, T.red[1]); shape(b, [[3.4, 11], [22.6, 11], [13, 23]], T.red[1]); b.oval(8, 8, 2, 2, T.red[0]);
  },
  soup(b) {
    for (const x of [8, 13, 18]) { b.box(x, 2, 1, 3, '#cdd6dd'); b.box(x + 1, 5, 1, 3, '#cdd6dd'); }
    b.slope(13, 13, 22, 11, 10, T.blue[1]); b.box(3, 13, 3, 6, T.blue[0]); b.oval(13, 13, 11, 3, '#e8a13c'); b.box(8, 12, 2, 1, T.leaf[1]); b.box(14, 13, 2, 1, T.red[1]); b.box(11, 14, 2, 1, T.leaf[1]);
  },
  cake(b) {
    b.box(3, 11, 20, 12, '#f3d9a2'); b.box(3, 15, 20, 2, '#ffb3c1'); b.box(3, 9, 20, 3, WHITE); for (const x of [5, 11, 18]) b.box(x, 12, 2, 2, WHITE);
    b.oval(13, 6.5, 3, 3, T.red[1]); b.put(12, 5, T.red[0]); b.box(12, 2, 3, 1, T.leaf[1]); b.box(3, 21, 20, 2, '#dcb877');
  },
  book(b) {
    shape(b, [[2, 7], [13, 10], [24, 7], [24, 21], [13, 24], [2, 21]], T.red[1]);
    shape(b, [[3, 4.5], [13, 7.5], [13, 21.5], [3, 18.5]], WHITE); shape(b, [[23, 4.5], [13, 7.5], [13, 21.5], [23, 18.5]], '#f1e8d6');
    b.box(13, 8, 1, 13, T.wall[2]);
    for (const y of [9, 12, 15]) { b.box(5, y, 6, 1, T.wall[3]); b.box(16, y, 5, 1, T.wall[3]); }
  },
  tune(b) {
    b.box(9, 3, 13, 4, '#d2486a'); b.box(9, 3, 2, 17, '#d2486a'); b.box(20, 3, 2, 14, '#d2486a');
    b.oval(7, 20, 4, 3, '#d2486a'); b.oval(18, 17, 4, 3, '#d2486a'); b.box(5, 18, 2, 1, '#ff9db3'); b.box(16, 15, 2, 1, '#ff9db3');
  },
  painting(b) {
    b.box(1, 3, 24, 20, T.gold[1]); b.box(1, 21, 24, 2, T.gold[2]); b.box(4, 6, 18, 14, '#9fdcf0'); b.box(4, 14, 18, 6, T.leaf[1]); b.oval(9, 15, 5, 3, T.leaf[2]); b.oval(17, 9, 2.5, 2.5, '#ffe071');
  },
  ship(b) {
    b.box(12, 3, 1, 15, T.bark[2]); shape(b, [[14, 3], [22, 15], [14, 15]], T.red[1]); shape(b, [[11, 6], [11, 15], [5, 15]], WHITE);
    b.slope(13, 17, 20, 13, 4, T.bark[1]); b.box(1, 21, 24, 3, '#5aa9d6'); for (const x of [3, 10, 18]) b.box(x, 21, 4, 1, '#d4f1f7');
  },
  mountain(b) {
    shape(b, [[17, 7], [25, 23], [8, 23]], '#8a95b0'); shape(b, [[9, 3], [18, 23], [1, 23]], '#a9b4cb'); shape(b, [[9, 3], [12.2, 10], [10, 9], [8.5, 11], [6, 9.5]], '#ffffff'); shape(b, [[17, 7], [19.5, 12], [17, 11], [15, 12]], '#ffffff');
    b.box(1, 21, 24, 2, T.leaf[1]);
  },
  kite(b) {
    shape(b, [[14, 1], [22, 8], [14, 18], [6, 8]], T.teal[1]); shape(b, [[14, 1], [22, 8], [14, 8]], T.gold[1]); shape(b, [[14, 8], [14, 18], [6, 8]], T.red[1]);
    for (const [x, y] of [[13, 18], [12, 19], [10, 20], [8, 20], [7, 21], [6, 22], [4, 23]]) b.box(x, y, 2, 1, T.bark[1]); b.box(8, 18, 2, 2, T.red[1]); b.box(3, 21, 2, 2, T.gold[1]);
  },
  fish(b) {
    shape(b, [[17, 13], [24, 6], [24, 20]], '#e8862a'); b.oval(11, 13, 9.5, 6.5, '#ffb45e'); b.oval(11, 16, 7, 3, '#ffd9a3'); shape(b, [[9, 7], [15, 7], [12, 2]], '#e8862a');
    b.box(5, 10, 3, 3, '#ffffff'); b.box(5, 11, 2, 2, T.line); for (const x of [12, 15]) b.box(x, 11, 1, 4, '#e8862a');
  },
  lantern(b) {
    b.box(10, 1, 6, 1, T.bark[2]); b.box(9, 2, 1, 4, T.bark[2]); b.box(16, 2, 1, 4, T.bark[2]); b.box(7, 6, 12, 3, T.gold[2]); b.box(7, 21, 12, 3, T.gold[2]);
    b.box(8, 9, 10, 12, '#ffd866'); b.box(10, 11, 6, 9, '#fff4bd'); b.box(12, 13, 2, 6, '#ffffff'); b.box(8, 9, 1, 12, T.gold[2]); b.box(17, 9, 1, 12, T.gold[2]);
  },
  umbrella(b) {
    b.box(12, 10, 2, 12, T.bark[1]); b.box(8, 22, 5, 2, T.bark[1]); b.box(8, 20, 2, 3, T.bark[1]); b.oval(13, 12, 11.5, 10, T.red[1]); for (const x of [2, 9, 17]) for (let y = 12; y < 24; y++) for (let i = 0; i < 8; i++) if (b.cells[y * 26 + x + i] === T.red[1]) b.cells[y * 26 + x + i] = null;
    b.box(12, 12, 2, 10, T.bark[1]); shape(b, [[13, 2], [17, 12], [9, 12]], WHITE); b.box(12, 1, 2, 2, T.bark[2]);
  },
  cookie(b) {
    b.oval(13, 13, 10.5, 10.5, '#d99a4e'); b.oval(11, 11, 7, 7, '#e8b56e'); for (const [x, y] of [[8, 8], [15, 7], [11, 13], [17, 14], [8, 17], [14, 19]]) b.box(x, y, 3, 2, '#6b3f1f');
  },
  sock(b) {
    b.box(9, 2, 9, 4, WHITE); b.box(9, 6, 9, 10, T.red[1]); b.oval(9, 19, 7, 4.5, T.red[1]); b.box(9, 14, 9, 8, T.red[1]); b.oval(4.5, 19, 3, 3.5, WHITE); for (const y of [8, 12]) b.box(9, y, 9, 2, WHITE); b.oval(16, 20, 2.5, 3, WHITE);
  },
  cheese(b) {
    shape(b, [[2, 14], [20, 5], [24, 11], [24, 22], [2, 22]], '#ffd84a'); shape(b, [[2, 14], [20, 5], [24, 11], [24, 13]], '#fff0a0'); for (const [x, y, r] of [[8, 18, 2.2], [16, 17, 2.8], [21, 20, 1.6]]) b.oval(x, y, r, r, '#dba526');
  },
});
/** The picture of a thought, by its name: a board. */
const thought = (id) => drawn(SIDE, SIDE, drawerOf(THOUGHTS, id));

/** Things that stand in the garden, in the colours [t] of its hour: on a board that is this large, with their foot here. */
const GROUND = 38;
const FOOT = [19, 36];
const FOUND = Object.freeze({
  lantern(b, t, x, y, night) {
    b.box(x - 5, y - 2, 10, 3, t.wall[3]); b.box(x - 4, y - 5, 8, 3, t.gold[2]); b.box(x - 4, y - 15, 8, 10, night ? '#ffd866' : '#e6d9ae'); b.box(x - 2, y - 13, 4, 7, '#fff4bd'); b.box(x - 5, y - 17, 10, 2, t.gold[2]); b.box(x - 3, y - 19, 6, 2, t.gold[1]); b.box(x - 1, y - 22, 2, 3, t.gold[2]);
  },
  flowerpot(b, t, x, y) {
    for (const [dx, dy, i] of [[-4, -15, 0], [4, -16, 2], [0, -20, 1]]) {
      const c = [t.red[0], t.gold[1], t.plum[0]][i];
      b.box(x + dx, y + dy + 1, 1, -dy - 8, t.leaf[2]); b.oval(x + dx + 0.5, y + dy, 3, 3, c); b.box(x + dx, y + dy - 1, 2, 2, i === 1 ? t.red[1] : t.wall[0]);
    }
    b.oval(x, y - 9, 6, 2.4, t.leaf[1]); b.slope(x, y - 8, 13, 9, 9, t.red[1]); b.box(x - 7, y - 9, 14, 3, t.red[0]); b.box(x + 3, y - 6, 2, 6, t.red[2]);
  },
  bench(b, t, x, y) {
    b.box(x - 13, y - 13, 26, 3, t.bark[0]); b.box(x - 13, y - 9, 26, 3, t.bark[1]); b.box(x - 14, y - 5, 28, 3, t.bark[0]); b.box(x - 12, y - 14, 2, 15, t.bark[2]); b.box(x + 10, y - 14, 2, 15, t.bark[2]); b.box(x - 13, y - 5, 26, 1, t.sand[1]);
  },
  windmill(b, t, x, y) {
    b.box(x, y - 19, 1, 20, t.bark[1]);
    const [cx, cy] = [x + 0.5, y - 21];
    for (const [c, sx, sy] of [[t.red[1], 1, -1], [t.gold[1], 1, 1], [t.teal[1], -1, 1], [t.blue[1], -1, -1]]) {
      shape(b, sx === sy ? [[cx, cy], [cx + 9 * sx, cy + 2 * sy], [cx + 3 * sx, cy + 8 * sy]] : [[cx, cy], [cx + 2 * sx, cy + 9 * sy], [cx + 8 * sx, cy + 3 * sy]], c);
    }
    b.box(cx - 1, cy - 1, 2, 2, t.wall[0]);
  },
  birdhouse(b, t, x, y) {
    b.box(x - 1, y - 12, 2, 13, t.bark[2]); b.box(x - 6, y - 23, 12, 11, t.blue[0]); b.box(x + 3, y - 23, 3, 11, t.blue[1]); shape(b, [[x, y - 32], [x + 9.5, y - 22], [x - 9.5, y - 22]], t.red[1]); b.oval(x - 0.5, y - 18.5, 2.4, 2.4, t.line); b.box(x - 1, y - 14, 1, 1, t.gold[1]);
  },
  pumpkin(b, t, x, y) {
    const [light, mid, dark] = ['#ffb45e', '#e8862a', '#b85f18'].map((c) => mix(c, t.line, t.night ? 0.35 : 0));
    b.oval(x - 5, y - 6, 5, 6.5, mid); b.oval(x + 5, y - 6, 5, 6.5, dark); b.oval(x, y - 6, 5, 7.5, mid); b.oval(x - 5, y - 8, 2, 3, light); b.box(x - 3, y - 11, 1, 10, dark); b.box(x + 3, y - 11, 1, 10, dark); b.box(x - 1, y - 16, 2, 4, t.leaf[2]); b.box(x + 1, y - 16, 3, 1, t.leaf[2]);
  },
  shell(b, t, x, y) {
    shape(b, [[x - 4, y], [x + 4, y], [x + 11, y - 9], [x + 7, y - 15], [x, y - 18], [x - 7, y - 15], [x - 11, y - 9]], t.rose[1]);
    for (const [dx, dy] of [[-7, -13], [-2.5, -16], [2.5, -16], [7, -13]]) for (let k = 0; k <= 12; k++) b.put(x + (dx * k) / 12 - 0.5, y - 2 + ((dy + 2) * k) / 12, t.rose[2]);
    b.box(x - 5, y - 2, 10, 3, t.rose[0]); b.box(x - 6, y - 12, 2, 3, t.rose[0]);
  },
  stones(b, t, x, y) {
    const [light, mid, dark] = ['#d3dae2', '#aab3c0', '#838fa1'].map((c) => mix(c, t.line, t.night ? 0.35 : 0));
    for (const [dx, dy, rx, ry, c] of [[0, -3, 10, 4, mid], [1, -9, 7.5, 3.5, dark], [-1, -14.5, 6, 3, mid], [0, -19.5, 4, 2.6, light]]) { b.oval(x + dx, y + dy, rx, ry, c); b.oval(x + dx - rx * 0.4, y + dy - 1, rx * 0.4, 1, light); }
  },
  mushroom(b, t, x, y) {
    b.box(x - 3, y - 9, 6, 10, t.wall[0]); b.box(x + 1, y - 9, 2, 10, t.wall[2]); b.oval(x, y - 10, 9.5, 8.5, t.red[1]); for (let i = -10; i < 10; i++) for (let j = -9; j < 0; j++) if (b.cells[(y + j) * b.wide + x + i] === t.red[1]) b.cells[(y + j) * b.wide + x + i] = null;
    b.box(x - 3, y - 9, 6, 10, t.wall[0]); b.box(x + 1, y - 9, 2, 10, t.wall[2]); b.box(x - 9, y - 10, 18, 2, t.red[2]); for (const [dx, dy, r] of [[-5, -13, 1.6], [1, -16, 2], [5, -12, 1.4]]) b.oval(x + dx, y + dy, r, r, t.wall[0]);
  },
  gnome(b, t, x, y) {
    const skin = mix('#f3c9a5', t.line, t.night ? 0.35 : 0);
    b.box(x - 5, y - 2, 4, 3, t.bark[2]); b.box(x + 1, y - 2, 4, 3, t.bark[2]); b.slope(x, y - 11, 9, 13, 9, t.blue[1]); b.box(x - 6, y - 5, 12, 2, t.bark[2]); b.box(x - 1, y - 5, 2, 2, t.gold[1]);
    b.oval(x, y - 14, 5, 4, skin); shape(b, [[x - 5, y - 14], [x + 5, y - 14], [x + 3, y - 8], [x, y - 6], [x - 3, y - 8]], t.wall[0]); b.box(x - 1, y - 14, 2, 2, t.rose[2]); b.box(x - 3, y - 16, 1, 1, t.line); b.box(x + 2, y - 16, 1, 1, t.line);
    shape(b, [[x - 6, y - 16], [x + 6, y - 16], [x + 2, y - 27], [x + 3, y - 31]], t.red[1]);
  },
});
/** Something it has found, in the colours [t]: a board, and the pixel of it that is on the ground. */
function found(id, t, night) {
  const draw = drawerOf(FOUND, id);
  return drawn(GROUND, GROUND, (b) => draw(b, { ...t, night }, ...FOOT, night), t.line);
}

module.exports = { THOUGHTS, FOUND, FOUND_FOOT: FOOT, thought, found };
