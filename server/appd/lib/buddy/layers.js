'use strict';
/**
 * The garden in layers, for a client that paints what is far off by itself: whoever goes along in it goes past the hills more slowly than past
 * the houses, and the sky stays where it is.
 *
 * It is the picture there is without that (garden.js), only that there is nothing in it where one sees the sky or what is far off. What only
 * colours those, such as the light of a lamp, is in it half see-through, in a colour with two more letters. And there is what is [behind] it,
 * the first of them the furthest off:
 *
 *   sky     a few columns of it from the top down to the grass, which go on beside themselves, without anything that is in it
 *   stars   { wide, at } by night: over so many columns, and then again the same: { colour: [x, y, x, y, …] }
 *   moon    or the sun, one of either: a picture with its foot in the middle of it, half see-through where it shines
 *   bow     the same of a rainbow, with its foot under the middle, on the first row of grass
 *   clouds  { wide, goes, lags, pictures, at } of a sky so wide, after which it begins anew: [picture, x, y] of each by its foot. In a second one
 *           goes on by so many columns, and stays behind the land by such a share of the way somebody goes along
 *   far     { from, top, rests, lags, covers, least, seen, water } and a picture of each: what is far off, in pieces that are longer than what is
 *           seen of them. A piece lies as it was drawn, with its first column at [from] of the land and its first row at [top], while [rests] is in
 *           the middle of a view, and stays behind the land by that share of the way from there. It has to be there in the columns it [covers], from
 *           and to: at the edge of a view it goes no further than that takes, and nowhere further to the left than [least]. [seen]: from the third
 *           of these, a row, on down it is seen between the two others, which are columns of the land, and nowhere else. Of water: the first row
 *           of that in each of its columns, or 0
 *   way     the way of the moon on the water: a picture with its foot over the middle of it, on the row SEA of the land
 *
 * The first piece is behind home, the next are the mountains, and then the sea with its lighthouse. Between each two of them the land hides
 * where they end: the woods, in the middle of which the one is over and the other begins, and the rock from which the firs look down on the sea.
 */

const G = require('./garden');
const D = require('./drawn');
const F = require('./festive');
const { hidesSun } = require('./sky');

const { sky: SKY, far: FAR } = D.NEAR;
/** What is far off stays behind the land by this share of the way somebody goes along. */
const LAGS = 0.33;
/** The clouds stay behind it nearly all of that, and go so many columns in a second by themselves. */
const CLOUDS = Object.freeze({ lags: 0.94, goes: 1.2 });
/** So many columns of the sky are all there is of it: it was drawn in dots that come again after these. */
const DOTS = 4;
/** The stars are those left of the first of these columns of the land and right of the second: between them are the woods. */
const STARRY = Object.freeze([1030, 1580]);
/** The sun by day, from the outside: how far each of its rings goes, its colour, and how much of that there is in the sky (art/lands.js). */
const SUN = Object.freeze([[21, '#fff6c9', 0.22], [15, '#fff6c9', 0.4], [11, '#fff6c9', 0.75], [8.4, '#fffbe6', 1]]);
/** Half of the box the moon is in with all its light. */
const MOON = 31;
/** Half of the box its way on the sea is in, and how many rows of that there are. */
const WAY = Object.freeze([38, 30]);

/** The middle of the woods: a column of the land where one sees nothing that is far off. */
const IN_WOODS = 1300;
/**
 * The pieces, in columns of the land as it was drawn: [drawn] from and to where something of it is seen there, and [more] of it on both sides of
 * that, as in a mirror; or, to the left, what is [again] so many columns further on: a slope that is as high where the first summit begins, and
 * water without a lighthouse. Those further to the right [fall] by so much a column: from the mountains the land goes down to the sea.
 * What moves by itself (moving.js) and is on one of them, that [carries]: it goes along with that and not with the land.
 */
const PIECES = Object.freeze([
  { drawn: [0, 1000], more: [200, 80], rests: 300, covers: [0, G.LAND.home], seen: [0, IN_WOODS, 0] },
  { drawn: [1588, 2004], more: [194, 130], again: 246, falls: 0.4, rests: 1755, covers: [1540, 1960], seen: [IN_WOODS, G.LAND.wide, 0] },
  { drawn: [2125, G.LAND.wide], more: [65, 180], again: 285, rests: 2330, covers: [2060, G.LAND.wide], least: -120, seen: [2060, G.LAND.wide, G.SEA - 5], water: true, carries: ['boat-0', 'boat-1'] },
]);
/** Between these columns of the land there is nothing far off but the sea. */
const OPEN_SEA = Object.freeze([2262, 2440]);

/** What of the drawn land each place of a piece is, by the number of its colour, 0 where one sees the sky over it: { from, top, wide, tall, cells, water }. It is the same in every light. */
const cut = new WeakMap();
function pieceOf(from, is, n, trees) {
  if (!cut.has(from)) cut.set(from, new Map());
  const key = `${n} ${n ? 0 : trees}`;
  if (cut.get(from).has(key)) return cut.get(from).get(key);
  const { drawn: [first, end], more, again, falls = 0, covers, water } = PIECES[n];
  const { cells, near } = from;
  const open = from.open();
  const at = (x, y) => cells[is.at + y * is.wide + x];
  const isFar = (x, y) => open[y * is.wide + x] === 1 && near[at(x, y)] === FAR;
  const isSky = (x, y) => open[y * is.wide + x] === 1 && near[at(x, y)] === SKY;
  // The first and the last row in which there is anything of it, and what is seen under the hills that are nearer.
  let [top, foot] = [is.tall, 0];
  for (let y = 0; y < is.tall; y++) for (let x = first; x < end; x++) if (isFar(x, y)) { top = Math.min(top, y); break; }
  for (let y = 0; y < is.tall; y++) for (let x = Math.min(first, covers[0]); x < Math.max(end, covers[1]); x++) if (open[y * is.wide + x]) foot = y + 1;
  const tall = foot - top;
  // Where something stands before its upper edge, that goes on from the one side of it to the other.
  const edge = new Array(end - first).fill(null);
  for (let x = first; x < end; x++) { let y = 0; while (y < foot && isSky(x, y)) y++; if (y < foot && isFar(x, y)) edge[x - first] = y; }
  const known = edge.flatMap((y, i) => (y === null ? [] : [i]));
  for (let i = 0; i < edge.length; i++) if (edge[i] === null) {
    const [a, b] = [known.findLast((k) => k < i) ?? known[0], known.find((k) => k > i) ?? known.at(-1)];
    edge[i] = Math.round(a === b ? edge[a] : edge[a] + ((edge[b] - edge[a]) * (i - a)) / (b - a));
  }
  // What is hidden is as what is beside it in the same row, or else as what is over it.
  const whole = new Uint16Array((end - first) * tall);
  for (let y = top; y < foot; y++) {
    let left = -1;
    const right = new Int32Array(end - first).fill(-1);
    for (let x = end - 1, is_ = -1; x >= first; x--) { if (isFar(x, y)) is_ = x; right[x - first] = is_; }
    for (let x = first; x < end; x++) {
      if (isFar(x, y)) left = x;
      // Under the edge there is sky only at the sea: below what sticks out of the lighthouse.
      if (y < edge[x - first] || (water && isSky(x, y))) continue;
      const to = (y - top) * (end - first) + x - first;
      const by = left < 0 ? right[x - first] : right[x - first] < 0 || x - left <= right[x - first] - x ? left : right[x - first];
      whole[to] = by >= 0 && Math.abs(by - x) < BESIDE ? at(by, y) : (y > top && whole[to - (end - first)]) || (by >= 0 ? at(by, y) : 0);
    }
  }
  // Home goes on to the left as the land does (garden.js landAt).
  const long = more[0] + (n ? 0 : trees) + end - first + more[1];
  const out = { from: first - more[0] - (n ? 0 : trees), top, wide: long, tall, cells: new Uint16Array(long * tall), water: null };
  for (let i = 0; i < long; i++) {
    const x = out.from + i;
    const c = !n && x < 0 ? G.landAt(x) : x < first ? (again ? x + again : 2 * first - 1 - x) : x >= end ? 2 * end - 1 - x : x;
    const down = x >= end ? Math.round((x - end) * falls) : 0;
    for (let y = down; y < tall; y++) out.cells[y * long + i] = whole[(y - down) * (end - first) + c - first];
  }
  if (water) {
    const sea = new Set();
    for (let y = G.SEA; y < foot; y++) for (let x = OPEN_SEA[0]; x < OPEN_SEA[1]; x++) if (isFar(x, y)) sea.add(at(x, y));
    out.water = Array.from({ length: long }, (_, i) => { let y = tall; while (y > 0 && sea.has(out.cells[(y - 1) * long + i])) y--; return y < tall ? top + y : 0; });
  }
  cut.get(from).set(key, out);
  return out;
}
/** Further off than this nothing is as what is beside it. */
const BESIDE = 260;

/** Of a drawn land, the same in every light: one place of the sky for each of its dots, in a row from the top down, or -1 where there is none in that row, and the places of its stars. */
const skies = new WeakMap();
function skyIn(from, is) {
  if (skies.has(from)) return skies.get(from);
  const { cells, near, colours } = from;
  const open = from.open();
  const isSky = (i) => open[i] === 1 && near[cells[is.at + i]] === SKY;
  const dots = new Int32Array(DOTS * G.TURF).fill(-1);
  const stars = [];
  const isStar = Uint8Array.from([0, ...colours.map(({ night: [here, plain] }) => (here === plain ? 0 : 1))]);
  for (let y = 0; y < G.TURF; y++) {
    for (let x = 0; x < DOTS; x++) for (let c = x; c < is.wide; c += DOTS) if (isSky(y * is.wide + c)) { dots[y * DOTS + x] = is.at + y * is.wide + c; break; }
    for (let x = 0; x < is.wide; x++) {
      const i = y * is.wide + x;
      if (isStar[cells[is.at + i]] && (x < STARRY[0] || x >= STARRY[1]) && isSky(i)) stars.push([x < STARRY[0] ? x : x - STARRY[1] + STARRY[0], y, is.at + i]);
    }
  }
  const out = { dots, stars };
  skies.set(from, out);
  return out;
}

/** What a small board has on it, as a picture, with its foot at ([x], [y]). */
const picture = (s, x, y) => ({ wide: s.wide, tall: s.tall, foot: [x, y], ...s.pack() });

/** All that is behind the land in this garden, as garden() is told of it (garden.js). */
function behind({ night = false, season = 'summer', weather = null, dusk = false, elders = [], moon = null, clouds = 1, bow = false } = {}) {
  if (night || weather) dusk = false;
  const off = G.shiftOf(elders.length);
  const light = { season, night, weather, dusk };
  const board = (wide, tall, o = {}) => new D.Scene(wide, tall, { ...light, ...o, clear: true });
  const { from, is, rgb, lamp } = board(0, 0).of('land');
  const { cells, near } = from;
  const plain = from.plain(night, weather, dusk);
  const { dots, stars } = skyIn(from, is);

  const sky = new D.Scene(DOTS, G.TURF, light);
  dots.forEach((at, i) => { sky.cells[i] = at < 0 ? sky.cells[i - DOTS] : plain[cells[at]]; });

  const out = { sky: { wide: DOTS, tall: sky.tall, ...sky.pack() } };
  const hidden = hidesSun(weather);
  if (night && !hidden) {
    const at = {};
    for (const [x, y, place] of stars) (at[`#${rgb[cells[place]].toString(16).padStart(6, '0')}`] ||= []).push(x, y);
    out.stars = { wide: is.wide - STARRY[1] + STARRY[0], at };
  }
  if (night && moon !== null) {
    const s = board(2 * MOON, 2 * MOON);
    const [[x, y]] = G.MOONS;
    G.moonOver(s, moon, MOON - x, MOON - y);
    out.moon = picture(s, MOON, MOON);
    const [sx] = G.MOONS.at(-1);
    const sea = board(2 * WAY[0], WAY[1], { left: sx - WAY[0], top: G.SEA });
    sea.near.fill(FAR);
    G.moonOver(sea, moon);
    if (sea.cells.some((c) => c >= 0)) out.way = picture(sea, WAY[0], 0);
  } else if (!night && !dusk && !hidden) {
    const [[size]] = SUN;
    const s = board(2 * size, 2 * size);
    for (const [r, colour, much] of SUN) s.colourSky([0, 0], [s.wide, s.tall], much, (x, y) => Math.hypot(x + 0.5 - size, y + 0.5 - size) < r && s.aired(colour));
    out.sun = picture(s, size, size);
  }
  if (bow) {
    const [[, r]] = G.BOWS;
    const { from: [x0, y0], to: [x1, y1], colour } = F.rainbow(0, 0, r);
    const s = board(x1 - x0 + 1, y1 - y0, { left: Math.floor(x0), top: y0 });
    s.colourSky([x0, y0], [x1 + 1, y1], G.BRIGHT, colour);
    out.bow = picture(s, Math.round(r - x0), y1 - y0);
  }

  const wide = off + is.wide;
  const all = G.cloudsOver(wide, { weather, clouds, trees: 1 + off / G.NEXT_TREE });
  if (all.length) {
    const pictures = ['cloud 0', 'cloud 1', 'cloud 2'].map((name) => {
      const p = board(0, 0).of(name).is;
      const s = board(p.wide, p.tall);
      s.stamp(name, ...p.foot);
      return picture(s, ...p.foot);
    });
    out.clouds = { wide, ...CLOUDS, pictures, at: all.map(({ which, x, y }) => [which, x, y]) };
  }

  out.far = PIECES.map(({ drawn, rests, covers, least, seen, carries }, n) => {
    const p = pieceOf(from, is, n, off);
    const lights = night || dusk ? (is.glows || []).filter(([x, y]) => x >= drawn[0] && x < drawn[1] && near[cells[is.at + Math.floor(y) * is.wide + Math.floor(x)]] === FAR) : [];
    // The air over it is lit, too.
    const top = Math.min(p.top, ...lights.map(([, y, r]) => Math.floor(y - r)));
    const s = board(p.wide, p.top + p.tall - top, { left: p.from, top });
    for (let i = 0, up = (p.top - top) * p.wide; i < p.cells.length; i++) if (p.cells[i]) { s.cells[up + i] = rgb[p.cells[i]]; s.lamps[up + i] = lamp[p.cells[i]]; s.near[up + i] = FAR; }
    s.glows.push(...lights);
    s.shine();
    return {
      from: p.from + off, top, rests: rests + off, lags: LAGS, covers: [n ? covers[0] + off : 0, covers[1] + off], ...(least && { least }), seen: [n ? seen[0] + off : 0, seen[1] + off, seen[2]], ...(p.water && { water: p.water }), ...(carries && { carries }),
      wide: s.wide, tall: s.tall, ...s.pack(),
    };
  });
  return out;
}

/** The land as garden() has it, with nothing behind it. */
function land(o) {
  const { s, ...all } = G.compose(o, null, true);
  return { ...all, wide: s.wide, tall: s.tall, ...s.pack() };
}
/** The garden as garden() has it, in layers. */
const layers = (o = {}) => ({ ...land(o), behind: behind(o) });
/** The same, and between the land and what is behind it all others have their turn: each of the two takes a while. */
async function inTurns(o = {}) {
  const it = land(o);
  await new Promise(setImmediate);
  return { ...it, behind: behind(o) };
}

module.exports = { layers, inTurns, behind, PIECES, LAGS };
