'use strict';
/**
 * The postcards a buddy brings back from its journeys, and the map they are pinned on.
 *
 * The picture on one is drawn for the scene its maker chose (works.js), at an hour of its own and
 * with something there that the next one may not have. The map is one long world, the same for
 * every family: any stretch of it can be drawn by itself, and fits the one beside it.
 */

const { DAY: T, Board } = require('./land');
const { stream, speck } = require('./rng');

/** The picture on a card. */
const WIDE = 30;
const TALL = 18;

/** The hours a picture can show: the sky from the top down, the sun or the moon, water, and how light the land is. */
const HOURS = {
  morning: { sky: ['#ffd9b8', '#ffeacf'], light: '#ffb88a', sea: ['#6fa9cf', '#b9d9ea'], dark: false },
  day: { sky: ['#a8def2', '#d6f0f0'], light: '#ffe071', sea: ['#3f86b8', '#9cc9e8'], dark: false },
  evening: { sky: ['#f59a86', '#ffd0a0'], light: '#ff7d5a', sea: ['#4a6a9c', '#f0b7a4'], dark: false },
  night: { sky: ['#161d4a', '#2a386b'], light: '#fff4bd', sea: ['#1f3a68', '#5f86b4'], dark: true },
};
const GREEN = { false: ['#8cc984', '#75b94d', '#437f3b'], true: ['#2f6151', '#235442', '#173a2d'] };

function sky(b, h, r, foot) {
  b.box(0, 0, WIDE, foot, h.sky[1]);
  b.box(0, 0, WIDE, Math.ceil(foot / 2), h.sky[0]);
  for (let x = 1; x < WIDE; x += 2) b.put(x, Math.ceil(foot / 2), h.sky[0]);
  if (h.dark) for (let i = 0; i < 7; i++) b.put(r.int(WIDE), r.int(Math.max(1, foot - 3)), i % 3 ? '#8a95b0' : '#fff4bd');
}
/** The rows of a small disc, by how wide it is. */
const DISC = { 5: [3, 5, 5, 5, 3], 7: [3, 5, 7, 7, 7, 5, 3] };
/** The sun or the moon, [size] across, with its middle at [x], [y]. */
function light(b, h, x, y, size = 5) {
  const half = size >> 1;
  DISC[size].forEach((w, j) => { b.box(x - (w >> 1), y - half + j, w, 1, h.light); if (h.dark) b.box(x - (w >> 1) - 2, y - half + j - (j > half ? 1 : 0), w - 1, 1, h.sky[0]); });
}
function birds(b, x, y) { for (const [dx, dy] of [[0, 0], [6, 2]]) { b.put(x + dx, y + dy, '#5a6b6b'); b.put(x + dx + 1, y + dy + 1, '#5a6b6b'); b.put(x + dx + 2, y + dy, '#5a6b6b'); } }
function waves(b, h, r, from) { for (let i = 0; i < 7; i++) b.box(r.int(WIDE - 4), from + 1 + r.int(TALL - from - 1), 3 + r.int(5), 1, h.sea[1]); }
function palm(b, x, y, high) {
  for (let i = 0; i < high; i++) b.put(x + Math.round(i * i * 0.03), y - i, '#7a4a2a');
  const [tx, ty] = [x + Math.round(high * high * 0.03), y - high];
  for (const [dx, dy] of [[-3, 1], [-2, 0], [-1, -1], [0, -1], [1, -1], [2, 0], [3, 1], [-4, 2], [4, 2], [0, 0], [1, 0], [-1, 0]]) b.put(tx + dx, ty + dy, dy < 0 ? '#75b94d' : '#437f3b');
}
function pine(b, x, foot, high, colour) { b.slope(x, foot - high, 1, Math.round(high * 0.62), high, colour); b.box(x - 0.5, foot - 1, 1, 1, '#603c28'); }
function pine2(b, x, foot, high, [lit, dark]) { pine(b, x, foot, high, dark); b.slope(x - 1, foot - high + 1, 1, Math.round(high * 0.3), high - 3, lit); }

/** What each scene shows: [h] is the hour, and [n] picks what else is there. */
const DRAW = {
  sea(b, h, r, n) {
    sky(b, h, r, 9);
    light(b, h, 6 + r.int(18), 8, 7);
    b.box(0, 9, WIDE, TALL - 9, h.sea[0]);
    waves(b, h, r, 9);
    if (n === 0) { const x = 9 + r.int(12); b.slope(x + 1, 2, 1, 8, 8, '#ffffff'); b.box(x - 3, 3, 4, 7, h.sky[0]); b.slope(x - 1, 4, 1, 4, 6, '#ff7d6b'); b.box(x - 4, 10, 10, 1, '#7a4a2a'); b.box(x - 3, 11, 8, 1, '#603c28'); }
    if (n === 1) { b.oval(25, 14, 7, 3, '#6f7f8a'); b.box(23, 2, 4, 11, '#fffaf0'); for (const y of [4, 8]) b.box(23, y, 4, 2, '#e2544c'); b.box(22, 1, 6, 1, '#2a3a3a'); b.box(24, 0, 2, 1, '#ffe071'); }
    if (n === 2) { b.oval(15, 14, 6, 3, '#2f4a6b'); b.box(9, 14, 13, 4, h.sea[0]); b.box(20, 11, 2, 2, '#2f4a6b'); b.put(22, 10, '#2f4a6b'); b.put(12, 12, '#ffffff'); for (const [x, y] of [[13, 9], [12, 8], [14, 8], [11, 7], [15, 7]]) b.put(x, y, '#ffffff'); }
  },
  island(b, h, r, n) {
    sky(b, h, r, 10);
    light(b, h, 5 + r.int(5), 4);
    b.box(0, 10, WIDE, TALL - 10, h.sea[0]);
    waves(b, h, r, 10);
    b.oval(18, 14, 10, 3.4, '#ffe9b0');
    b.oval(18, 15.4, 9, 2.2, '#e8c987');
    palm(b, 17, 12, 8);
    if (n !== 1) palm(b, 21, 13, 5);
    if (n === 1) { b.box(21, 11, 5, 2, '#7a4a2a'); b.box(22, 10, 3, 1, '#b98350'); b.put(23, 11, '#ffe071'); }
    if (n === 2) birds(b, 3, 2);
  },
  river(b, h, r, n) {
    const [far, near, deep] = GREEN[h.dark];
    sky(b, h, r, 8);
    light(b, h, 23, 4);
    b.oval(6, 9, 12, 5, far);
    b.oval(25, 10, 11, 5, far);
    b.box(0, 9, WIDE, TALL - 9, near);
    for (let y = 9; y < TALL; y++) { const mid = 15 + 5 * Math.sin((y - 9) / 2.4); const half = 1 + (y - 9) * 0.55; b.box(mid - half, y, half * 2, 1, h.sea[0]); if (y % 3 === 0) b.box(mid - half + 1, y, half, 1, h.sea[1]); }
    if (n === 0) { b.box(8, 12, 15, 1, '#b98350'); b.box(8, 13, 15, 1, '#603c28'); for (const x of [8, 15, 22]) b.box(x, 10, 1, 3, '#603c28'); b.box(8, 10, 15, 1, '#b98350'); }
    if (n === 1) { b.box(3, 9, 6, 5, '#efe7d6'); b.slope(6, 5, 1, 9, 4, '#e2544c'); b.box(5, 11, 2, 3, '#603c28'); }
    if (n === 2) for (const x of [3, 7, 25]) pine2(b, x, 13 + (x % 3), 7, [near, deep]);
  },
  meadow(b, h, r, n) {
    const [far, near, deep] = GREEN[h.dark];
    sky(b, h, r, 9);
    light(b, h, 5 + r.int(20), 4);
    b.oval(22, 11, 14, 5, far);
    b.box(0, 11, WIDE, TALL - 11, near);
    for (let i = 0; i < 9; i++) { const [x, y] = [r.int(WIDE), 13 + r.int(5)]; b.put(x, y, r.pick(['#ffffff', '#ffb3c1', '#ffe071', '#ff7d6b'])); b.put(x, y + 1, deep); }
    if (n === 0) { b.box(19, 6, 5, 7, '#efe7d6'); b.slope(21.5, 3, 1, 6, 3, '#e2544c'); for (let i = -4; i <= 4; i++) { b.put(21 + i, 6 + i, '#603c28'); b.put(21 + i, 6 - i, '#603c28'); } }
    if (n === 1) for (const [x, y] of [[8, 12], [15, 14], [22, 12]]) { b.box(x, y, 4, 2, '#ffffff'); b.put(x - 1, y, '#2a3a3a'); b.put(x, y + 2, '#2a3a3a'); b.put(x + 3, y + 2, '#2a3a3a'); }
    if (n === 2) { for (const [x, y, c] of [[9, 6, '#e2544c'], [20, 4, '#4f8fbf']]) { b.slope(x, y - 2, 1, 5, 3, c); b.slope(x, y + 1, 5, 1, 3, c); for (let i = 0; i < 6; i++) b.put(x + 1 + (i % 2), y + 4 + i, '#fffaf0'); } }
  },
  forest(b, h, r, n) {
    const [far, near, deep] = GREEN[h.dark];
    sky(b, h, r, 14);
    light(b, h, 7 + r.int(16), 4);
    for (let x = 1; x < WIDE + 2; x += 4) pine(b, x, 15, 8 + r.int(4), far);
    b.box(0, 14, WIDE, 4, near);
    for (let x = 3; x < WIDE; x += 7) if (n === 2 || Math.abs(x - 16) > 5) pine2(b, x, 17, 10 + r.int(4), [near, deep]);
    if (n === 0) { b.slope(16, 9, 1, 11, 7, '#f2a33a'); b.slope(16, 11, 1, 4, 5, '#603c28'); b.box(24, 15, 2, 1, '#ff7d6b'); b.put(24, 14, '#ffe071'); }
    if (n === 1) for (const [x, c] of [[13, '#e2544c'], [18, '#e2544c']]) { b.box(x, 14, 2, 3, '#fffaf0'); b.box(x - 2, 12, 6, 2, c); b.box(x - 1, 11, 4, 1, c); b.put(x - 1, 12, '#ffffff'); b.put(x + 2, 12, '#ffffff'); }
  },
  mountains(b, h, r, n) {
    const [, near, deep] = GREEN[h.dark];
    sky(b, h, r, 15);
    light(b, h, 25 - r.int(6), 3);
    const stone = h.dark ? ['#3d4a6b', '#303b58'] : ['#6f7f9a', '#8794ab'];
    const at = 8 + r.int(4);
    b.slope(at + 14, 7, 1, 20, 9, stone[1]);
    b.slope(at + 14, 7, 1, 6, 3, '#e8f1f6');
    b.slope(at, 3, 1, 24, 13, stone[0]);
    b.slope(at, 3, 1, 9, 5, '#ffffff');
    b.box(0, 15, WIDE, 3, near);
    if (n === 0) { b.box(18, 12, 6, 4, '#97643e'); b.slope(21, 9, 1, 9, 4, '#603c28'); b.box(20, 13, 2, 2, '#ffe071'); }
    if (n === 1) { b.oval(20, 16.5, 8, 1.6, h.sea[0]); b.box(16, 16, 5, 1, h.sea[1]); }
    if (n === 2) for (const x of [3, 25, 28]) pine2(b, x, 17, 6, [near, deep]);
  },
  desert(b, h, r, n) {
    const sand = h.dark ? ['#8a7a7e', '#6f6169', '#57495a'] : ['#f0c987', '#e8b56a', '#d99c4e'];
    sky(b, h, r, 12);
    light(b, h, 22 + r.int(4), 4);
    if (n === 0) for (const [x, y, w] of [[9, 4, 17], [20, 7, 11]]) { b.slope(x, y, 1, w, 13 - y, sand[1]); b.slope(x + 2, y + 1, 1, w / 2, 12 - y, sand[2]); }
    b.oval(7, 16, 14, 5, sand[1]);
    b.oval(24, 17, 12, 5, sand[2]);
    b.box(0, 15, WIDE, 3, sand[1]);
    b.oval(12, 18, 13, 2.4, sand[0]);
    if (n !== 0) { b.box(12, 6, 2, 9, '#5a9a3c'); b.box(9, 9, 3, 1, '#5a9a3c'); b.box(9, 7, 1, 2, '#5a9a3c'); b.box(14, 10, 3, 1, '#5a9a3c'); b.box(16, 8, 1, 2, '#5a9a3c'); b.box(12, 6, 1, 9, '#75b94d'); }
    if (n === 1) { b.box(12, 5, 2, 1, '#ff7d6b'); b.box(21, 13, 2, 1, '#5a9a3c'); b.box(21, 14, 2, 1, '#437f3b'); }
    if (n === 2) { b.box(21, 11, 6, 2, '#a86d3c'); b.box(23, 9, 2, 2, '#a86d3c'); b.box(27, 8, 1, 4, '#a86d3c'); b.box(28, 8, 1, 1, '#a86d3c'); for (const x of [21, 23, 26]) b.box(x, 13, 1, 2, '#7a4a2a'); }
  },
  snow(b, h, r, n) {
    const white = h.dark ? ['#8fa5c4', '#7088ac', '#d4e0ee'] : ['#ffffff', '#dfeaf1', '#ffffff'];
    sky(b, h, r, 12);
    if (h.dark) for (let x = 0; x < WIDE; x++) { const y = 3 + Math.round(1.6 * Math.sin(x / 4)); b.box(x, y, 1, 3, '#4fdcb8'); b.box(x, y + 3, 1, 2, '#6f6fd0'); } else light(b, h, 24, 4);
    b.oval(6, 13, 12, 4, white[1]);
    b.box(0, 12, WIDE, 6, white[0]);
    b.oval(22, 13, 11, 2.4, white[1]);
    b.box(0, 14, WIDE, 4, white[0]);
    if (n === 0) { b.oval(15, 14, 7, 6.4, '#7fa4bd'); b.oval(15, 14, 6, 5.4, '#eef6fa'); b.box(8, 14, 15, 1, white[1]); b.box(0, 15, WIDE, 3, white[0]); for (const [x, y, w] of [[11, 11, 3], [16, 10, 3], [13, 13, 2]]) b.box(x, y, w, 1, '#b7d0de'); b.oval(19, 13, 2.4, 2.6, '#3d5a70'); b.box(16, 15, 7, 1, white[0]); }
    if (n === 1) { b.oval(15, 14, 4, 3.6, '#b7c9d6'); b.oval(15, 13.6, 3.4, 3, '#ffffff'); b.oval(15, 8.6, 2.6, 2.6, '#ffffff'); b.put(14, 8, '#1d2233'); b.put(16, 8, '#1d2233'); b.put(17, 9, '#f2a33a'); b.box(12, 6, 6, 1, '#2a3a3a'); b.box(13, 4, 4, 2, '#2a3a3a'); b.box(13, 11, 4, 1, '#e2544c'); }
    if (n === 2) for (const [x, high] of [[5, 9], [14, 12], [23, 10]]) { pine(b, x, 16, high, '#3d7058'); for (let j = 1; j < high - 1; j += 3) { const half = Math.round(j * 0.3); b.box(x - half - 1, 16 - high + j, half * 2 + 2, 1, '#ffffff'); } }
    for (let i = 0; i < 9; i++) b.put(r.int(WIDE), r.int(TALL), white[2]);
  },
  city(b, h, r, n) {
    const towers = h.dark ? ['#10153a', '#1b2250'] : ['#7d8ba5', '#96a3b9'];
    const lit = h.dark ? '#ffe071' : '#d6e6f0';
    sky(b, h, r, 15);
    light(b, h, 4 + r.int(22), 3);
    for (const [row, colour] of [[0, towers[1]], [1, towers[0]]]) for (let x = -1 - row; x < WIDE;) {
      const [wide, high] = [4 + r.int(3), 6 + row * 2 + r.int(row ? 6 : 8)];
      b.box(x, TALL - high, wide, high, colour);
      if (row) for (let j = 2; j < high - 1; j += 2) for (let i = 1; i < wide - 1; i += 2) if (r.chance(0.7)) b.put(x + i, TALL - high + j, lit);
      x += wide + (row ? 1 + r.int(2) : 0);
    }
    if (n === 0) { b.slope(15.5, 7, 1, 5, 11, towers[0]); b.box(15, 1, 1, 7, towers[0]); b.put(15, 1, '#ff7d6b'); b.box(13, 5, 5, 3, '#e2544c'); b.box(13, 6, 5, 1, '#fffaf0'); }
    if (n === 1) { for (let a = 0; a < 40; a++) b.put(20 + 6 * Math.cos(a / 6.4), 9 + 6 * Math.sin(a / 6.4), '#fffaf0'); for (let a = 0; a < 8; a++) b.box(19.5 + 6 * Math.cos(a * 0.785), 8.5 + 6 * Math.sin(a * 0.785), 2, 2, ['#e2544c', '#f3c548', '#4f8fbf', '#75b94d'][a % 4]); b.box(20, 10, 1, 8, '#fffaf0'); }
  },
  moon(b, h, r, n) {
    b.box(0, 0, WIDE, TALL, '#10153a');
    for (let i = 0; i < 16; i++) b.put(r.int(WIDE), r.int(13), i % 3 ? '#8a95b0' : '#fff4bd');
    const x = 7 + r.int(16);
    b.oval(x, 5, 4, 4, '#6fb7e8');
    b.oval(x - 1, 4, 2, 1.6, '#75b94d');
    b.oval(x + 1.6, 6.6, 1.6, 1, '#75b94d');
    b.oval(15, 19, 20, 6, '#c6d0e2');
    for (const [cx, cy, w] of [[6, 16, 3], [22, 15, 4], [14, 17, 3]]) { b.box(cx, cy, w, 1, '#8a95b0'); b.box(cx, cy + 1, w, 1, '#e4eaf3'); }
    if (n === 0) { b.box(24, 6, 1, 8, '#fffaf0'); b.box(25, 6, 4, 3, '#e2544c'); }
    if (n === 1) { b.slope(9, 5, 1, 5, 3, '#e2544c'); b.box(7, 8, 5, 5, '#fffaf0'); b.oval(9, 10, 1.4, 1.4, '#4f8fbf'); b.box(6, 11, 1, 3, '#e2544c'); b.box(12, 11, 1, 3, '#e2544c'); }
    if (n === 2) for (const [fx, fy] of [[9, 15], [11, 14], [13, 15], [15, 14], [17, 15], [19, 14]]) b.put(fx, fy, '#5a6480');
  },
};

/** The picture on [card], the same each time: how a client shows it, close. */
function picture({ scene, title, tale }) {
  const r = stream('postcard', scene, title, tale);
  const b = new Board(WIDE, TALL, '#ffffff');
  const hour = HOURS[r.pick(['morning', 'day', 'day', 'evening', 'night'])];
  DRAW[scene](b, hour, r, r.int(3));
  return b.pack();
}

// ---- the map ---------------------------------------------------------------------------------------------------------

/** How large its lands are. */
const WORLD = 30;

/** How high the world is at column [x] and row [y], from 0 to 1; what is above SHORE is land. */
function height(x, y) {
  const at = (px, py) => {
    const [i, j] = [Math.floor(px), Math.floor(py)];
    const [u, v] = [px - i, py - j].map((t) => t * t * (3 - 2 * t));
    const [a, b, c, d] = [speck(i, j), speck(i + 1, j), speck(i, j + 1), speck(i + 1, j + 1)];
    return a + (b - a) * u + (c - a) * v + (a - b - c + d) * u * v;
  };
  return 0.72 * at(x / WORLD, y / WORLD) + 0.28 * at(x / 11 + 40, y / 11 + 40);
}
const SHORE = 0.52;
const isLand = (x, y) => height(x, y) > SHORE;

/** What is drawn on it here and there: on high land, on low land, and far out at sea, which is [sea]. */
const MARKS = {
  peak(b, x, y) { b.slope(x, y - 5, 1, 9, 5, '#8a9a6a'); b.slope(x, y - 5, 1, 4, 2, '#ffffff'); b.slope(x + 5, y - 3, 1, 6, 3, '#7a8a5c'); },
  woods(b, x, y) { for (const [dx, dy] of [[0, 0], [4, 1], [2, -2]]) { b.oval(x + dx, y + dy - 2, 2, 2, '#75b94d'); b.put(x + dx - 1, y + dy, '#603c28'); } },
  ship(b, x, y) { b.box(x - 3, y - 1, 7, 2, '#7a4a2a'); b.box(x - 2, y + 1, 5, 1, '#603c28'); b.slope(x, y - 7, 1, 6, 5, '#fffaf0'); b.box(x, y - 2, 1, 1, '#603c28'); },
  whale(b, x, y) { b.oval(x, y, 4, 2, '#4f7f9f'); b.box(x + 4, y - 2, 1, 2, '#4f7f9f'); b.put(x + 5, y - 3, '#4f7f9f'); b.put(x + 3, y - 3, '#4f7f9f'); b.put(x - 2, y - 3, '#ffffff'); b.put(x - 3, y - 4, '#ffffff'); b.put(x - 1, y - 4, '#ffffff'); b.put(x - 2, y - 1, '#ffffff'); },
  snake(b, x, y, sea) { for (const dx of [0, 6]) { b.oval(x + dx, y, 2.4, 2.4, '#45ab93'); b.oval(x + dx, y + 0.6, 1, 1.4, sea); b.box(x + dx - 3, y + 1, 6, 2, sea); } b.box(x - 5, y - 3, 1, 4, '#45ab93'); b.box(x - 7, y - 4, 3, 2, '#45ab93'); b.put(x - 6, y - 4, '#fffaf0'); },
  rose(b, x, y) { for (const [w, h, c] of [[1, 11, '#2f6391'], [11, 1, '#2f6391'], [3, 5, '#fffaf0'], [5, 3, '#fffaf0']]) b.box(x - (w >> 1), y - (h >> 1), w, h, c); b.put(x, y, '#e2544c'); b.box(x, y - 6, 1, 2, '#e2544c'); },
};

/** All of that on the stretch of the world from its column [from] on, [wide] by [tall], on a board with nothing else: one to each square of the world at most, and none that would cross the edge of this stretch. */
function marks(from, wide, tall, sea) {
  const b = new Board(wide, tall);
  const square = 24;
  for (let i = Math.floor(from / square); i * square < from + wide; i++) for (let j = 0; (j + 1) * square <= tall; j++) {
    const n = speck(i + 71, j + 13);
    const [x, y] = [i * square + 7 + Math.floor(speck(i, j + 91) * 11) - from, j * square + 9 + Math.floor(speck(i + 33, j) * 9)];
    if (x < 9 || x > wide - 11) continue;
    const h = height(from + x, y);
    const kind = h > 0.64 ? 'peak' : h > 0.56 ? (n < 0.6 ? 'woods' : null) : h < 0.4 ? ['ship', 'whale', 'snake', 'rose', null][Math.floor(n * 5)] : null;
    if (kind) MARKS[kind](b, x, y, sea);
  }
  return b;
}

module.exports = { WIDE, TALL, picture, isLand, marks };
