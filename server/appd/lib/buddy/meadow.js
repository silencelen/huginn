'use strict';
/**
 * The meadow the buddy stands in where a client has room for more than itself: a phone's sheet, and the widget on its home
 * screen. It is so much of the garden as there is round the place where the buddy is, with all that stands there, and with
 * the old ones who sit in that tree.
 *
 * It is wider and higher than any client shows. A client cuts it to the size it has, around
 * its middle but never without the buddy's place, and stands the buddy on it with its feet
 * a few rows under the turf: on row [feet] it stands right for what it has with it on a trip,
 * and for its bundle.
 *
 * While it looks out of a window of the library it is so much of that room.
 *
 * A picture is [tall] strings of [wide] letters, as a buddy's is, and every pixel is filled.
 */

const { Board, inkOn } = require('./land');
const { Scene } = require('./drawn');
const { bundle } = require('./things');
const G = require('./garden');

const WIDE = 260;
/** Under its feet there is room for two lines of words on a widget. */
const TALL = 164;
/** The first row of grass, and the column the buddy stands on: there is more to be seen on its right, where the houses are. */
const TURF = 115;
const STAND = 110;
/** It stands further back here, or nearer, than in the garden: so far to each side of it no flower is in its way. */
const BESIDE = 18;

/** What is under its feet: the colour there is most of there, and what is written on that. */
function groundOf(s) {
  const ground = s.most(s.top + TURF + 12, s.top + TURF + 34);
  return { ground, ink: inkOn(ground) };
}

/**
 * The same of a room, round the place where it stands at a window ([at], rooms.js looksOut): [parts] are the pictures of all its parts, as
 * room() has them, from the left end on, each when it is asked for. Near one of the ends it does not stand where it does on the grass: there is nothing beyond that.
 */
function indoors({ at: [x, y], parts, wide }, { night = false, season = 'summer', weather = null } = {}) {
  const s = new Scene(WIDE, TALL, { left: Math.max(0, Math.min(x - STAND, parts.length * wide - WIDE)), top: y - TURF - G.UNDER });
  let shade = null;
  for (let i = Math.max(0, Math.floor(s.left / wide)); i <= Math.min(parts.length - 1, Math.floor((s.left + WIDE - 1) / wide)); i++) {
    const { tall, ...it } = parts[i]();
    const b = new Board(wide, tall);
    b.picture(it, 0, 0);
    s.lay(b, i * wide, 0);
    shade = it.shade;
  }
  return { night, season, weather, wide: WIDE, tall: TALL, turf: TURF, stand: x - s.left, feet: TURF + G.UNDER, ...groundOf(s), shade, air: [], ...s.pack() };
}

/**
 * The meadow, as the garden is for the same (garden.js).
 * @param o.sits  told the number of one of the old ones, a picture of it in its nest: { palette, rows }, or null of one that is not in it
 * @param o.pack  whether it has its bundle with it there: on its way out, or home
 * @param o.folk  who and what else is there with it, in the order they are painted: { at, size, foot, palette, rows } each
 * @param o.over  what it has over it, in the same way, only that [at] is told from its feet: its umbrella
 * @returns { night, season, weather, wide, tall, turf, stand, feet, ground, ink, shade, air, palette, rows }: ground is its
 *   plain grass, ink what words on that are written in, shade what the buddy darkens where it stands, and air what falls
 *   (weather.js)
 */
function meadow({ sits = null, pack = false, folk = [], over = null, ...o } = {}) {
  // On the water it is further back than any grass: then all of the picture is, and its feet are where they always are.
  const back = (y) => (y < G.TURF ? y - G.TURF - G.UNDER : 0);
  const { s, stand: [at, feet], night, season, weather, dusk, places, shade, air } = G.compose(o, ([x, y]) => ({ left: x - STAND, top: G.TURF - TURF + back(y), wide: WIDE, tall: TALL, bare: [x - BESIDE, x + BESIDE] }));
  for (const { generation, x, y, wide, tall } of places.filter((q) => sits && q.of === 'elder')) {
    if (x + wide <= s.left || x >= s.left + WIDE || y + tall <= s.top) continue;
    const it = sits(generation);
    if (!it) continue;
    const b = new Board(wide, tall);
    b.picture(it, 0, 0);
    s.lay(b, x, y);
  }
  const under = o.out ? Math.min(G.UNDER, feet - back(feet) - G.TURF) : G.UNDER;
  // Its own feet are further up than in the garden: so are theirs.
  for (const { at: [x, y], size, foot: [fx, fy], ...it } of folk) {
    const b = new Board(size, size);
    b.picture(it, 0, 0);
    s.lay(b, at - o.out.stand[0] + x - fx, y - fy - (feet - G.TURF - under));
  }
  if (over) {
    const { at: [dx, dy], size, foot: [fx, fy], ...it } = over;
    const b = new Board(size, size);
    b.picture(it, 0, 0);
    s.lay(b, at + dx - fx, G.TURF + under + dy - fy);
  }
  if (pack) {
    const { wide, tall, foot: [fx, fy], ...it } = bundle();
    const b = new Board(wide, tall);
    b.picture(it, 0, 0);
    s.lay(b, at - fx, G.TURF + under - fy);
  }
  // Where its feet are, and somebody's words.
  return { night, season, weather, ...(dusk && { dusk }), wide: WIDE, tall: TALL, turf: TURF, stand: STAND, feet: TURF + under, ...groundOf(s), shade, air, ...s.pack() };
}

module.exports = { meadow, indoors };
