'use strict';
/**
 * Behind the doors of the garden: a room for each kind of work, where all the family has made
 * hangs and stands, the eldest at the left and the newest at the right.
 *
 * A room comes in parts of one width, side by side, and begins small and cosy. With a few works in it it is open to the garden, and
 * after some more like a palace (walls.js): then it is another room, but within each of these what is once in a part stays in it.
 * After the last work there are some more parts to live in, so that a wide window shows no end of the room.
 *
 * It does not grow for ever. When there would be more than a few parts with works in it, the eldest
 * of them is in the attic from then on, with all that hangs there as it hung downstairs, and at the
 * room's left end there is a ladder to it. The attic is as long as the family is old.
 *
 * The walls and all that stands before them have been drawn beforehand (art/rooms.js). Here the works are put where they
 * belong, the land there is outside behind the windows, and by night the light of the lamps on all of it.
 *
 * As in the garden (garden.js) a part says what is where, and which rows have to be seen. A view
 * that is less high leaves out rows of plain wall, below the ceiling, and of the floor.
 */

const { Scene } = require('./drawn');
const { LAND, moonOver, seesMoon } = require('./garden');
const { mix, Board } = require('./land');
const R = require('./ramps');
const C = require('./postcards');
const { speck } = require('./rng');
const { WIDE, FLOOR, TALL, LOOKS, lookOf, COVER, HIGH, EDGE, PAPERS, CARD, WALLS, HOUSES, LADDER } = require('./walls');

/** So many parts with works in them there are downstairs, and so many after them at least. */
const MOST = 6;
const EMPTY = 3;
/** The last row that has to be seen. */
const LOWEST = FLOOR + 44;
/** Where the buddy stands: on the rug in the middle of a part. */
const STAND = [WIDE / 2, FLOOR + 27];
/** What the ground under its feet is mixed with, by day and by night. */
const SHADES = ['#24182c58', '#0c081870'];
/** What a house's attic is called: a room of its own. */
const ATTIC = '-attic';
const UNDER_THE_ROOF = 'attic';

/** What [table] has for a work's size, which may be any word at all. */
const sized = (table, { size }) => (Object.hasOwn(table, size) ? table[size] : undefined);
const hash = (id) => { let h = 2166136261; for (const c of String(id)) h = Math.imul(h ^ c.charCodeAt(0), 16777619) >>> 0; return h; };
/** The [t]th colour of a ramp, however far off its ends that is. */
const tone = (ramp, t) => ramp[Math.max(0, Math.min(ramp.length - 1, Math.round(t)))];

// ---- which works are in which part ---------------------------------------------------------------------------------------

/** How thick a book is: thicker for a longer text. */
const THICK = { snack: 5, meal: 8, feast: 11 };
const thickness = (w) => sized(THICK, w) || (w.body.length > 1200 ? 11 : w.body.length > 400 ? 8 : 5);
/** On these boards, from the first on, as many of [works] as there is room for. */
function shelved(boards, works) {
  const items = [];
  let [board, x] = [0, boards[0][0]];
  for (const work of works) {
    const wide = thickness(work);
    if (x + wide > boards[board][1]) { board++; if (board === boards.length) break; [x] = boards[board]; }
    items.push({ work, x, y: boards[board][2], wide, board });
    x += wide + 1;
  }
  return items;
}
/** Which of [works] go on a wall, the first of them first, and where: x and y are what [WALLS] says of it. */
function placed({ boards, covers, spots, pins }, works) {
  if (boards) return shelved(boards, works);
  return (covers || spots || pins).slice(0, works.length).map(([x, y], i) => ({ work: works[i], x, y }));
}
/** The column in the middle of an item. */
const middle = ({ x, wide = 0 }) => x + (wide >> 1);
/** All of them, shared out over the kinds of parts [walls] has, by turns: [{ kind, items }]. */
function share(walls, works) {
  const kinds = Object.keys(walls);
  const parts = [];
  for (let rest = works; rest.length;) {
    const kind = kinds[parts.length % kinds.length];
    const items = placed(walls[kind], rest);
    parts.push({ kind, items });
    rest = rest.slice(items.length);
  }
  return parts;
}

/**
 * How [works] stand in the rooms of [house], the eldest first.
 * @returns the room, and the attic once there is one, each { name, from, parts, newest, end }: from is the number of the
 *   first part, and one with works keeps its number for as long as the room has this look; newest is the column somebody comes in
 *   at, that of the last work or of the ladder down, and end the one it is walked to, both counted from the left of the first part.
 *   A part is { house, look, kind, up, part, more, ladder, items, left, right }: up in the attic; part its number, from the eldest
 *   work on; more says that there are works after it as well; ladder that there is one, and no works; left and right are the
 *   pictures beside it, and an item is { work, x, y } and what else its house wants to know
 */
function partsOf(house, works) {
  const look = lookOf(works.length);
  const { works: walls, more: rest } = WALLS[look][house];
  const full = share(walls, works);
  const above = Math.max(0, full.length - MOST);
  const one = (up, part) => ({ house, look, up, part, more: part + 1 < full.length, ladder: false, items: [], kind: rest[part % rest.length], ...full[part] });
  const climb = (up) => ({ house, look, up, part: 0, more: false, ladder: true, items: [], kind: 'ladder' });
  const beside = (parts) => { const names = parts.map(pictureOf); return parts.map((p, i) => ({ ...p, left: names[i - 1] || null, right: names[i + 1] || null })); };
  const shown = full.length - above;
  const down = [...(above ? [climb(false)] : []), ...Array.from({ length: Math.max(LOOKS[look].parts, shown + EMPTY) }, (_, i) => one(false, above + i))];
  const newest = full.length ? ((above ? 1 : 0) + shown - 1) * WIDE + middle(full.at(-1).items.at(-1)) : 0;
  const rooms = [{ name: house, from: Math.max(0, above - 1), parts: beside(down), newest, end: down.length * WIDE }];
  if (above) {
    const old = Array.from({ length: above }, (_, i) => one(true, i));
    const junk = ['a', 'b', 'c'];
    const after = Array.from({ length: Math.max(EMPTY - 1, LOOKS.attic.parts - above) }, (_, i) => ({ ...one(true, i), more: false, items: [], kind: junk[i % junk.length] }));
    const parts = beside([...old, climb(true), ...after]);
    rooms.push({ name: house + ATTIC, from: 0, parts, newest: above * WIDE + LADDER, end: parts.length * WIDE });
  }
  return rooms;
}
/** What the picture of a part is called. In the attic there are works on bare planks, or on boards of them. */
function pictureOf({ house, up, kind, items }) {
  if (!up) return `${house} ${kind}`;
  return items.length ? (house === 'library' ? 'shelves' : 'wall') : kind;
}
/** All that [p], a part, is drawn from but its works and the sky: with the same of both its picture is the same. */
const drawnFrom = ({ house, look, kind, up, part, more, ladder, left, right }, { night = false } = {}) => [house, look, kind, up, ladder ? 0 : part, more && house === 'travel-museum', ...(night ? [left, right] : [])];

// ---- how the works look --------------------------------------------------------------------------------------------------

/** What is drawn here goes on the scene [s] like this: a box in a colour, or in what [c] says of each place; and all of it is in the light of the room. */
function pen(s) {
  const box = (x, y, wide, tall, c) => { for (let py = y; py < y + tall; py++) for (let px = x; px < x + wide; px++) { const is = typeof c === 'function' ? c(px, py) : c; if (is) s.dot(px, py, is); } };
  return { box, dim: (x, y, wide, tall, much = 0.38) => s.dim(x, y, wide, tall, much), stamp: (name, x, y) => s.stamp(name, x, y) };
}
/** The box round all of these. */
function around(...boxes) {
  const [x, y] = [Math.min(...boxes.map((b) => b[0])), Math.min(...boxes.map((b) => b[1]))];
  return { x, y, wide: Math.max(...boxes.map((b) => b[0] + b[2])) - x, tall: Math.max(...boxes.map((b) => b[1] + b[3])) - y };
}
/** A frame round so many places, lit from the left upper corner, and the shade it throws on the wall. */
function framed({ box, dim }, x, y, wide, tall, ramp, thick) {
  dim(x - thick + 2, y - thick + 3, wide + thick * 2, tall + thick * 2);
  box(x - thick, y - thick, wide + thick * 2, tall + thick * 2, (px, py) => {
    const [near, far] = [Math.min(px - x, py - y) + thick, Math.min(x + wide - 1 - px, y + tall - 1 - py) + thick];
    return tone(ramp, near <= far ? (near === 0 ? 4.6 : near === thick - 1 ? 2 : 3.6) : far === 0 ? 1 : far === thick - 1 ? 3.6 : 2);
  });
  return [x - thick, y - thick, wide + thick * 2, tall + thick * 2];
}

/** The frames a look has, by turns. */
const FRAMES = { cosy: [R.gold, R.wood, R.bark], bright: [R.iron, R.wood, R.cream], grand: [R.gold] };
/** A painting with a small sign under it. */
function painting(p, { work, x: cx, y: cy }, i, look) {
  const [across, down] = [work.rows[0].length, work.rows.length];
  const scale = Math.max(across, down) <= 12 ? 2 : 1;
  const [wide, tall] = [across * scale, down * scale];
  const [x, y] = [cx - (wide >> 1), cy - (tall >> 1)];
  const [ramps, thick] = [FRAMES[look], EDGE[look]];
  const frame = framed(p, x, y, wide, tall, ramps[i % ramps.length], thick);
  p.box(x, y, wide, tall, (px, py) => work.palette[Number(work.rows[Math.floor((py - y) / scale)][Math.floor((px - x) / scale)])] || '#f7efe0');
  const sign = [cx - 4, y + tall + thick + 2, 9, 3];
  p.box(...sign, look === 'bright' ? R.stone[4] : R.gold[4]);
  p.box(sign[0] + 2, sign[1] + 1, 5, 1, '#7a5c4a');
  return around(frame, sign);
}

/** What books are bound in. */
const BOOKS = ['#e2544c', '#f3c548', '#4f8fbf', '#75b94d', '#9270cf', '#f2a33a', '#fffaf0'];
/** The colour of a text's cover, on its shelf and in somebody's hands. */
const coverOf = ({ id }) => BOOKS[Math.floor(hash(id) / 7) % BOOKS.length];
/** From its shade to its light. */
const shades = (c) => [mix(c, '#24182c', 0.5), mix(c, '#24182c', 0.26), c, mix(c, '#ffffff', 0.28), mix(c, '#ffffff', 0.55)];
/** Some of the wall over a board is one with what stands on it: a book is a small thing to touch. */
const above = (x, y, wide) => ({ x, y: y - HIGH, wide, tall: HIGH + 1 });
function spine(p, { work, x, y, wide }) {
  const ramp = shades(coverOf(work));
  const tall = 11 + (hash(work.id) % 5);
  const top = y - tall + 1;
  p.box(x, top, wide, tall, (px) => ramp[px === x ? 3 : px === x + wide - 1 ? 1 : 2]);
  p.box(x, top + 2, wide, 1, R.gold[4]);
  p.box(x, y - 2, wide, 1, R.gold[4]);
  if (wide > 6) p.box(x + 1, top + 4, wide - 2, 3, R.cream[4]);
  if (wide > 9) p.box(x + 3, top + 5, wide - 6, 1, R.stone[1]);
  return { ...above(x, y, wide + 1), book: [x, top, wide, tall], cover: boundAs(work), form: formOf(work) };
}
/** What is on a cover, one of these for each book. */
const SIGNS = [
  ['..#..', '.###.', '#####', '.###.', '.#.#.'], ['.#.#.', '#####', '#####', '.###.', '..#..'], ['.###.', '##...', '##...', '##...', '.###.'],
  ['..#..', '.##..', '.###.', '.###.', '..#..'], ['#.#.#', '.###.', '#####', '.###.', '#.#.#'], ['..#..', '.#.#.', '#####', '..#..', '..#..'],
];
const signOf = ({ id }) => SIGNS[Math.floor(hash(id) / 64) % SIGNS.length];
function cover(p, { work, x, y }) {
  const ramp = shades(coverOf(work));
  const [left, top, tall] = [x - (COVER >> 1), y - 16, 17];
  p.dim(left + 1, top + 1, COVER + 1, tall - 1, 0.4);
  p.box(left, top, COVER, tall, (px, py) => ramp[px < left + 2 ? 1 : px === left + 2 || py === top ? 3 : px === left + COVER - 1 || py === y ? 1 : 2]);
  p.box(left + 4, top + 2, COVER - 6, 1, R.gold[4]);
  p.box(left + 4, y - 2, COVER - 6, 1, R.gold[4]);
  const sign = signOf(work);
  p.box(left + 5, top + 5, 5, 5, (px, py) => (sign[py - top - 5][px - left - 5] === '#' ? R.gold[5] : null));
  return { ...above(left, y, COVER + 1), book: [left, top, COVER, tall], cover: boundAs(work), form: formOf(work) };
}

/** What is in a book: a poem has short lines, and more than two of them. All else that it writes tells something. */
function formOf({ body = '' }) {
  const lines = body.split('\n').map((l) => l.trim().length).filter(Boolean);
  return lines.length > 2 && lines.filter((n) => n > VERSE).length * 5 <= lines.length ? 'poem' : 'story';
}
/** A line of a poem is no longer than so many letters, but for one in five. */
const VERSE = 60;

/** A book that somebody has before them, and not on its shelf: so large, and its sign as many times. */
const LARGE = [34, 44];
const MORE = 3;
const covers = new Map();
/** Books of one colour with one sign are bound alike, and have one name for that. */
const boundAs = (work) => `${BOOKS.indexOf(coverOf(work))}-${SIGNS.indexOf(signOf(work))}`;
/** The cover of all that are bound like [work], large: { wide, tall, palette, rows }. */
function large(work) {
  const name = boundAs(work);
  if (!covers.has(name)) {
    const [wide, tall] = LARGE;
    const [b, ramp, sign] = [new Board(wide, tall), shades(coverOf(work)), signOf(work)];
    // On paper there is no gold to be seen.
    const gold = coverOf(work) === R.cream[5] || coverOf(work) === '#fffaf0' ? R.gold[2] : R.gold[5];
    b.box(0, 0, wide, tall, ramp[2]);
    b.box(0, 0, 4, tall, ramp[1]);
    b.box(4, 0, 1, tall, ramp[3]);
    b.box(0, 0, wide, 1, ramp[3]);
    b.box(wide - 1, 1, 1, tall - 1, ramp[1]);
    b.box(1, tall - 1, wide - 1, 1, ramp[1]);
    for (const y of [3, tall - 4]) b.box(7, y, wide - 10, 1, gold);
    const [x0, y0] = [4 + ((wide - 4 - 5 * MORE) >> 1), (tall - 5 * MORE) >> 1];
    sign.forEach((row, y) => [...row].forEach((c, x) => { if (c === '#') b.box(x0 + x * MORE, y0 + y * MORE, MORE, MORE, gold); }));
    covers.set(name, { wide, tall, ...b.pack() });
  }
  return covers.get(name);
}
/** On a board from [x0] to [x1], or where a cover is still to come, things until there are books. */
function trinkets(s, p, x0, x1, y, seed) {
  const many = Object.keys(s.files.at(-1).pictures).filter((name) => name.startsWith('thing ')).length;
  let last = -1;
  for (let x = x0, i = 0; x < x1 && i < 24; i++) {
    const n = Math.floor(hash(`${seed} ${i}`) / 64) % many;
    const { wide, foot, tall } = s.of(`thing ${n}`).is;
    if (n === last || x + wide > x1 || tall > HIGH - 2) continue;
    p.stamp(`thing ${n}`, x + foot[0], y);
    last = n;
    x += wide + 2 + (hash(`${seed} gap ${i}`) >> 6) % 7;
  }
}
function library(s, p, { look, items, part }, wall) {
  const seed = `${look} ${part}`;
  if (wall.covers) {
    wall.covers.slice(items.length).forEach(([x, y], i) => trinkets(s, p, x - (COVER >> 1), x + (COVER >> 1), y, `${seed} ${items.length + i}`));
    return items.map((it) => cover(p, it));
  }
  wall.boards.forEach(([x0, x1, y], n) => { if (!items.some((it) => it.board === n)) trinkets(s, p, x0, x1, y, `${seed} ${n}`); });
  return items.map((it) => spine(p, it));
}

const INK = ['#e2544c', '#f2a33a', '#d9a514', '#5a9a3c', '#3f86b8', '#7d5cc0'];
const SEMITONES = { C: 0, D: 2, E: 4, F: 5, G: 7, A: 9, B: 11 };
/** How high a pitch is, in semitones: C4 is 60. */
const height = (pitch) => 12 * (Number(pitch.at(-1)) + 1) + SEMITONES[pitch[0]] + (pitch[1] === '#' ? 1 : pitch[1] === 'b' ? -1 : 0);
/** What a tune is played on, small, around the column [x] from the row [y] on. */
const PLAYED_ON = {
  'music box'({ box }, x, y) { box(x - 4, y + 1, 9, 5, (px, py) => tone(R.brick, py === y + 1 ? 4.4 : 3.4 - (px - x) * 0.15)); box(x - 5, y, 11, 1, R.gold[4]); box(x - 3, y + 3, 7, 1, R.gold[5]); box(x + 5, y + 2, 2, 1, R.gold[3]); box(x + 6, y, 1, 3, R.gold[4]); },
  console({ box }, x, y) { box(x - 3, y, 7, 6, (px) => tone(R.stone, 4.4 - (px - x) * 0.3)); box(x - 2, y + 1, 5, 2, '#8fb64a'); box(x - 2, y + 4, 2, 1, R.iron[1]); box(x + 2, y + 4, 1, 1, R.red[3]); },
  flute({ box }, x, y) { box(x - 7, y + 2, 15, 2, (px, py) => R.iron[py === y + 2 ? 5 : 3]); box(x - 6, y + 2, 1, 2, R.gold[4]); for (const dx of [-2, 0, 2, 4]) box(x + dx, y + 2, 1, 1, R.iron[1]); },
};
/** Its notes on their lines: a tune hangs from the ceiling where a room is open to the garden. */
function score(p, { work, x: cx, y: cy }, i, look, paper) {
  const [wide, tall] = paper || sized(PAPERS, work) || PAPERS.meal;
  const [x, y] = [cx - (wide >> 1), cy - (tall >> 1)];
  if (look === 'bright') { const from = i % 2 ? y - 14 : LOOKS.bright.cut + LOOKS.bright.crown; for (const px of [x + 3, x + wide - 4]) p.box(px, from, 1, y - 2 - from, R.iron[4]); }
  const frame = framed(p, x, y, wide, tall, look === 'cosy' ? [R.gold, R.wood][i % 2] : look === 'bright' ? R.wood : R.gold, look === 'grand' ? 3 : 2);
  p.box(x, y, wide, tall, (px, py) => tone(R.cream, 4.4 - ((py - y) / tall) * 0.8));
  for (let k = 0; k < 5; k++) p.box(x + 1, y + 2 + Math.round((k * (tall - 5)) / 4), wide - 2, 1, R.cream[2]);
  const long = work.notes.reduce((sum, [, n]) => sum + n, 0);
  const pitches = work.notes.filter(([name]) => name !== 'rest').map(([name]) => height(name));
  const low = Math.min(...pitches);
  const span = Math.max(5, Math.max(...pitches) - low);
  const notes = [];
  let at = 0;
  for (const [pitch, n] of work.notes) {
    const left = Math.round((at / long) * (wide - 4));
    at += n;
    if (pitch === 'rest') continue;
    const h = height(pitch);
    const note = [x + 2 + left, y + tall - 3 - Math.round(((h - low) / span) * (tall - 5)), Math.max(1, Math.round((n / long) * (wide - 4)) - 1)];
    p.box(...note, 2, INK[h % INK.length]);
    notes.push(note);
  }
  const under = y + tall + (look === 'grand' ? 3 : 2) + 1;
  PLAYED_ON[work.instrument](p, cx, under);
  return { ...around(frame, [cx - 7, under, 15, 6]), notes };
}

/** The colours of the map in each look: the sea and its lines, the land, the coast, the way that was taken, and what the mountains, woods and ships on it have of another colour. */
const MAPS = {
  cosy: { sea: ['#4f93b8', '#5fa5c6', '#74b8d2'], land: ['#c9a765', '#dcbc78', '#ecd293'], coast: '#8a6a4d', way: '#c93f33', ink: ['#8a6a4d', 0.1] },
  bright: { sea: ['#a5d6e8', '#b5dfed', '#c6e8f2'], land: ['#8cc08a', '#9dcc94', '#b1d8a2'], coast: '#6f9f86', way: '#d9483b', ink: ['#ffffff', 0.2] },
  grand: { sea: ['#cdb98f', '#d9c79e', '#e5d6b0'], land: ['#8d6a45', '#a37d53', '#b99265'], coast: '#5f4431', way: '#a5303b', ink: ['#5f4431', 0.6] },
};
/** A card on the wall: every second pixel of its picture, with a white edge. */
function card({ box, dim }, work, x, y) {
  const { palette, rows } = C.picture(work);
  dim(x + 1, y + 2, ...CARD);
  box(x, y, ...CARD, (px, py) => { const [u, v] = [px - x - 1, py - y - 1]; return u < 0 || v < 0 || u > 14 || v > 9 ? '#fffaf0' : v > 8 ? '#efe4cf' : palette[rows[v * 2 + 1][u * 2 + 1]]; });
  return [x, y, ...CARD];
}
const pin = ({ box }, x, y, c) => { box(x, y - 1, 2, 2, c); box(x, y - 1, 1, 1, mix(c, '#ffffff', 0.7)); };
/** The world is one long map, and each part has the next stretch of it. Where a card was sent from is a place at sea or on land, as its picture is. */
function from(work, [x, y], [left, top, wide], part) {
  const seen = work.scene === 'sea' || work.scene === 'island';
  const near = Array.from({ length: 81 }, (_, k) => [x - 4 + (k % 9), y - 3 + Math.floor(k / 9)]);
  const first = hash(work.id) % near.length;
  return [...near.slice(first), ...near.slice(0, first)].find(([px, py]) => C.isLand(part * wide + px - left, py - top) !== seen) || [x, y];
}
/** The row where the way from one part to the next leaves the map of [part], and goes on in the next one. */
const crossing = (part, [, top, , tall]) => top + 10 + (hash(`way ${part}`) % (tall - 20));
function travels(s, p, { look, items, part, more, up }, { map, pins, line }) {
  const { sea, land, coast, way, ink } = MAPS[look];
  const [left, top, wide, tall] = map;
  if (up) framed(p, left, top, wide, tall, R.wood, 3);
  const is = (x, y) => C.isLand(part * wide + x - left, y - top);
  p.box(left, top, wide, tall, (x, y) => {
    const on = is(x, y);
    if (!on && (is(x - 1, y) || is(x, y - 1))) return coast;
    if (!on && ((part * wide + x - left) % 16 === 0 || (y - top) % 13 === 0)) return sea[2];
    return tone(on ? land : sea, 0.4 + speck((part * wide + x - left) >> 2, (y - top) >> 1) * 1.2);
  });
  C.marks(part * wide, wide, tall, sea[1]).cells.forEach((c, i) => { if (c) p.box(left + (i % wide), top + Math.floor(i / wide), 1, 1, c === sea[1] ? c : mix(c, ...ink)); });
  const places = items.map(({ work }, i) => from(work, pins[i], map, part));
  const along = [...(part && places.length ? [[left, crossing(part, map)]] : []), ...places, ...(more ? [[left + wide - 1, crossing(part + 1, map)]] : [])];
  for (let i = 1; i < along.length; i++) {
    const [[ax, ay], [bx, by]] = [along[i - 1], along[i]];
    const long = Math.hypot(bx - ax, by - ay);
    for (let k = 0; k <= long; k++) if (k % 4 < 2) { const [x, y] = [Math.round(ax + ((bx - ax) * k) / long), Math.round(ay + ((by - ay) * k) / long - 5 * Math.sin((k / long) * Math.PI) * Math.min(1, long / 40))]; if (x >= left && x < left + wide && y >= top && y < top + tall) p.box(x, y, 1, 1, way); }
  }
  const PINS = [R.red[3], R.blue[3], R.gold[3]];
  return items.map(({ work }, i) => {
    const [x, y] = places[i];
    if (!line) { const at = card(p, work, x - 8, y); pin(p, x, y, PINS[(part + i) % 3]); return around(at, [x, y - 1, 2, 2]); }
    pin(p, x, y, PINS[(part + i) % 3]);
    const at = card(p, work, ...line[i]);
    const peg = [line[i][0] + 8, line[i][1] - 2, 2, 4];
    p.box(...peg, (px) => R.wood[px === peg[0] ? 5 : 3]);
    return around(at, peg);
  });
}

/** What puts a house's works on its wall, and says for each the box it is in. */
const ROOMS = Object.freeze({
  library,
  'art-museum': (s, p, { look, items }) => items.map((it, i) => painting(p, it, i, look)),
  'music-hall': (s, p, { look, items }, { paper }) => items.map((it, i) => score(p, it, i, look, paper)),
  'travel-museum': travels,
});

/** The part with the best window in each look of the library, and the column of it before which one looks out of that. */
const WINDOWS = Object.freeze({ cosy: ['a', 111], bright: ['c', WIDE / 2], grand: ['e', WIDE / 2] });
/**
 * Where the buddy stands at a window of the library: in a room of its (partsOf), { room, part, at }. [part] is the place of it in the row of
 * them, and [at] the column and the row from the left end of all, as a client has it.
 */
function looksOut([{ name, parts }]) {
  const { [parts[0].look]: [kind, column] } = WINDOWS;
  const part = parts.findIndex((p) => p.kind === kind);
  return { room: name, part, at: [part * WIDE + column, STAND[1] - LOOKS[parts[0].look].cut] };
}

// ---- a part of a room ------------------------------------------------------------------------------------------------------

/** Where each house is, and how far from there one looks out in the next part: these are columns of the land. The row where that meets the sky, and the one of a window that is in. */
const AT = { library: 396, 'art-museum': 502, 'music-hall': 602, 'travel-museum': 686 };
const ON = 40;
const FAR = 196;
const EYES = { cosy: 128, bright: 134, grand: 112, attic: 104 };
/** The first column one sees of a land so [wide] from part [part] of the room in [house]. In a very long room one goes to the end of it, and back again. */
function seesFrom(house, part, wide) {
  const first = AT[house] - WIDE / 2;
  const last = wide - WIDE - first;
  const far = (part * ON) % (2 * last);
  return first + Math.min(far, 2 * last - far);
}
/** Whether its picture depends on the moon: only where that is before one of its windows. */
const hasMoon = ({ house, part }) => seesMoon(seesFrom(house, part, LAND.wide), WIDE);
/** The land outside, wherever there is a window. */
function outside(s, { house, part, up }, look, moon) {
  const from = seesFrom(house, part, s.of('land').is.wide);
  s.spread('land', (x) => from + x, FAR - EYES[look]);
  if (s.night && moon !== null) moonOver(s, moon, -from, EYES[look] - FAR);
  if (s.weather) return;
  for (let i = 0; i < 2; i++) { const n = hash(`cloud ${house} ${part} ${i} ${up}`); s.stamp(`cloud ${n % 3}`, 20 + i * 70 + (n >> 4) % 40, EYES[look] - 34 - ((n >> 9) % 26) - i * 30, { sky: true }); }
}
/** A colour that is seen on the walls of a look. */
const INKS = { cosy: R.gold[5], bright: R.iron[1], grand: R.gold[4], attic: R.gold[4] };

/** What a client is told of a part of a room that is on the scene [s] now, whose first row is [cut]: its columns, and its rows from there on. */
function seenAs(s, { cut, crown, seen, lowest, stand, bare, ink, night, places, more = {} }) {
  const down = ({ y, notes, at, book, ...of }) => ({ ...of, y: y - cut, ...(book && { book: [book[0], book[1] - cut, book[2], book[3]] }), ...(at && { at: [at[0], at[1] - cut] }), ...(notes && { notes: notes.map(([x, row, wide]) => [x, row - cut, wide]) }) });
  return {
    wide: WIDE, tall: TALL - cut, line: FLOOR - cut, crown, bare, seen: [seen - cut, lowest - cut], stand: [stand[0], stand[1] - cut],
    ground: s.most(FLOOR + 44, TALL), ink, shade: SHADES[night ? 1 : 0], places: places.map(down), ...more, ...s.pack(),
  };
}

/**
 * One part of a room under this sky: { season, night, weather, dusk, moon }.
 * @returns the picture and what a client needs to show it, as the garden's (garden.js), with
 *   crown     how many rows of the ceiling stay at the top of a view, whatever it leaves out below them
 *   bare      a column with nothing before the wall and the floor: what there is to show of a part that has not come yet
 *   places    { of: 'work', id, title, maker, x, y, wide, tall } for each work in it, and with a tune the notes it has
 *             there; { of: 'ladder', house, … } for a ladder, with the name of the room it goes to. A book is only a part
 *             of its place: book is [x, y, wide, tall] of that, cover how it is bound, and form
 *             whether it is a 'story' or a 'poem'
 *   covers    each of those, large: { wide, tall, palette, rows }
 */
function room(p, { season = 'summer', night = false, weather = null, dusk = false, moon = null } = {}) {
  const look = p.up ? UNDER_THE_ROOF : p.look;
  const { cut, crown, seen } = LOOKS[look];
  const s = new Scene(WIDE, TALL - cut, { season, night, weather, dusk, top: cut, look });
  outside(s, p, look, moon);
  const name = pictureOf(p);
  s.stamp(name, 0, 0);
  const places = [];
  const bound = p.house === 'library' && p.items.length ? { covers: Object.fromEntries(p.items.map(({ work }) => [boundAs(work), large(work)])) } : {};
  if (p.ladder) places.push({ of: 'ladder', house: p.up ? p.house : p.house + ATTIC, ...(p.up ? { x: LADDER - 17, y: FLOOR - 26, wide: 34, tall: 38 } : { x: LADDER - 9, y: seen, wide: 19, tall: FLOOR + 10 - seen }) });
  else if (p.items.length) ROOMS[p.house](s, pen(s), p, WALLS[p.look][p.house].works[p.kind]).forEach((box, i) => { const { id, title, maker } = p.items[i].work; places.push({ of: 'work', id, title, maker, ...box }); });
  if (s.has(`${name} over`)) s.stamp(`${name} over`, 0, 0);
  if (night) s.lamplight([[p.left, -WIDE], [name, 0], [p.right, WIDE]].flatMap(([of, dx]) => ((of && s.of(of).is.lamps) || []).map(([x, y, ...more]) => [x + dx, y + cut, ...more])));
  return seenAs(s, { cut, crown, seen, lowest: LOWEST, stand: STAND, bare: s.of(name).is.bare, ink: INKS[look], night, places, more: bound });
}

/** Where it is in a room of a house (partsOf) while it reads there, paints or takes a nap, in the same way: on the rug of the part with the newest work. */
function sitsIn([{ name, parts, newest }]) {
  const part = Math.floor(newest / WIDE);
  return { room: name, part, at: [part * WIDE + STAND[0], STAND[1] - LOOKS[parts[0].look].cut] };
}

module.exports = { ROOMS, ATTIC, MOST, WIDE, partsOf, looksOut, sitsIn, pictureOf, drawnFrom, hasMoon, room, seenAs, seesFrom, height, coverOf };
