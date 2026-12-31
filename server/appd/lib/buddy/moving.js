'use strict';
/**
 * What goes on in the land by itself, whether the buddy is there or not: the mill turns, one boat sails before the cliffs and
 * another lies at anchor, gulls fly over the sea, there are fireflies in the woods on summer nights, the chimney of the cabin
 * smokes while somebody lives there, the wind can be seen where a kite flies in it, and drops fall into the puddles while it rains. The
 * drawn ones are from art/moves.js, and those from art/weather.js. Each
 * is a sheet of its own like the flag's (things.js), so that the land is painted once and stands still.
 *
 * ⚠ ALL OF IT IS PAINTED OVER THE LAND. So a boat goes only where nothing is nearer than the water it is on, not even a castle on
 * the beach, and of the sails whatever is behind a house, or behind what stands beside that, is cut away.
 */

const L = require('./land');
const { Scene } = require('./drawn');
const { framed } = require('./things');
const { boardsOf, placeOf } = require('./outside');
const { found, FOUND_FOOT } = require('./thoughts');
const { TURF, DOORS, PLACES, CORNERS, SAILS, BOATS, POOLS, beyond } = require('./garden');
const { isRain, isCalm } = require('./sky');
const { stream } = require('./rng');

const { Board } = L;

/** The top of the cabin's chimney. */
const CHIMNEY = Object.freeze([beyond(714), 153]);

/** So long each of the pictures of the sails is there: in the wind of a storm not as long, and in fog there is none. By the wind in the town, where that is known. */
const TURNS = Object.freeze({ storm: 90, fog: null, '': 210, winds: [210, 150, 105] });
/** The drops in a puddle: so many pictures, each for so long, and in each of the puddles so much later in it. */
const DROPS = Object.freeze({ many: 8, ms: 110, later: 3 });

/** A boat that sails goes along one column in this time, from the first of these to the last and back again. The other bobs where it lies. */
const SAILING = Object.freeze({ from: beyond(1410), to: beyond(1568), ms: 420, rests: 9_000 });
const BOBS = 900;

/** Gulls: where each of them comes in and goes out, how high, how long it is away after that, and which way it goes first. */
const GULLS = Object.freeze([
  { from: beyond(1105), to: beyond(1575), y: 118, away: [17_000, 26_000], right: true },
  { from: beyond(1105), to: beyond(1575), y: 129, away: [31_000, 12_000], right: false },
]);
/** It goes this far in a step, and glides now and then. */
const GULL = { by: 2, ms: 105, glides: 9 };

/** Fireflies: so many, among the trees, and in the seasons there are any. */
const FIREFLIES = Object.freeze({ many: 9, across: [beyond(175), beyond(435)], down: [TURF - 34, TURF + 30], seasons: ['summer'] });

/** What rises from the chimney, in so many pictures, with a lit side and one in the shade. */
const SMOKE = Object.freeze({ wide: 27, tall: 40, many: 12, ms: 190, puffs: 4, day: ['#fbfbf8', '#b3bccb'], night: ['#8d9abf', '#5a6896'] });

/**
 * Gusts of wind: so many by how much of it there is (hub.js WIND). Each is a streak that runs along, curls up and is gone, over
 * and over, now here and now there: { from the buddy's column, row, and when it comes }. [long] and [fast]: how much of it there
 * is at once, and how far it gets with each picture.
 */
const GUSTS = Object.freeze([
  [], [{ x: -74, y: TURF - 52, waits: [1_900, 2_600] }, { x: 26, y: TURF + 8, waits: [3_300, 1_500] }],
  [{ x: -78, y: TURF - 58, waits: [900, 1_300] }, { x: 34, y: TURF - 24, waits: [1_600, 700] }, { x: -30, y: TURF + 10, waits: [500, 1_900] }],
]);
const STREAK = Object.freeze({ wide: 62, tall: 26, line: 44, curl: 6, ms: 80, long: [0, 26, 36], fast: [0, 7, 9], drifts: 3 });
/** From its head to where it ends. */
const BREATH = ['#ffffffe6', '#ffffffb8', '#ffffff80', '#ffffff48'];

/** The other way round, about its foot. */
function mirrored(board, foot) {
  const b = new Board(board.wide, board.tall);
  for (let y = 0; y < b.tall; y++) for (let x = 0; x < b.wide; x++) {
    const from = 2 * foot - x;
    if (from >= 0 && from < b.wide) b.cells[y * b.wide + x] = board.cells[y * b.wide + from];
  }
  return b;
}

/** The corner that is before the mill, and what has been put there at home: that, or null. */
const BY_THE_MILL = 'library';
const byTheMill = (home) => (home.find((h) => h.placed && h.corner === BY_THE_MILL) || { thing: null }).thing;

/** Whether a column and a row are behind a house that stands: { house: size } of them. */
function behind(houses, season) {
  const s = new Scene(0, 0, { season });
  const all = Object.entries(houses).map(([house, size]) => ({ x: PLACES[house], ...s.of(`${house} ${size}`) }));
  return (x, y) => all.some(({ x: at, from, is }) => {
    const [i, j] = [x - at + is.foot[0], y - DOORS + is.foot[1]];
    return i >= 0 && i < is.wide && j >= 0 && j < is.tall && from.cells[is.at + j * is.wide + i] !== 0;
  });
}

function sails({ weather, houses = {}, beside = null, season = 'summer', night = false, dusk = false, blows = null }) {
  const { size, foot, boards } = boardsOf('sails', { weather, night, dusk });
  const [left, top] = [SAILS[0] - foot[0], SAILS[1] - foot[1]];
  const covered = behind(houses, season);
  // What stands in that corner, as the garden has it (garden.js compose), with the first row under the sails: there is snow over that.
  const near = new Board(size, size + 1);
  if (beside) {
    const T = L.colours({ night, season });
    const [x, y] = CORNERS[BY_THE_MILL];
    found(beside, T, night).drawnAt(near, x - FOUND_FOOT[0] - left, y - FOUND_FOOT[1] - top);
    if (T.snow) L.snow(near, T);
  }
  for (const b of boards) for (let y = 0; y < size; y++) for (let x = 0; x < size; x++) if (near.cells[y * size + x] || covered(left + x, top + y)) b.cells[y * size + x] = null;
  const ms = weather in TURNS ? TURNS[weather] : TURNS.winds[blows || 0];
  return { size, foot, boards, clips: { now: ms ? boards.map((_, n) => [n, ms]) : [[0, 1_000]] } };
}

/** It bobs where it lies. One that [sails] goes from one end to the other and back as well, a column at a time: it turns there, and lies still for a while. */
function boat(n, sails, { night = false, weather = null, dusk = false }) {
  const { size, foot, boards } = boardsOf(`boat ${n}`, { night, weather, dusk });
  // By night there is a light at its mast.
  if (night || dusk) for (const b of boards) b.cells[(foot[1] - 9) * size + foot[0]] = '#ffe08a';
  const { from, to, ms, rests } = SAILING;
  const along = Array.from({ length: to - from + 1 }, (_, i) => i);
  const bob = (i) => Math.floor((i * ms) / BOBS) % 2;
  const now = [[0, BOBS], [1, BOBS]];
  if (!sails) return { size, foot, boards, clips: { now } };
  return {
    size, foot, boards: [...boards, ...boards.map((b) => mirrored(b, foot[0]))],
    clips: { now, sails: [...along.map((i) => [bob(i), ms, i, 0]), [0, rests, to - from, 0], ...along.map((i) => [2 + bob(i), ms, to - from - i, 0]), [2, rests]] },
  };
}

function gull(light) {
  const { size, foot, boards } = boardsOf('gull', light);
  const all = [...boards, ...boards.map((b) => mirrored(b, foot[0])), new Board(size, size)];
  const fly = (g, k) => {
    const many = Math.floor((g.to - g.from) / GULL.by);
    const right = k ? !g.right : g.right;
    return Array.from({ length: many + 1 }, (_, i) => {
      const wings = Math.floor(i / GULL.glides) % 3 === 2 ? 1 : i % 4;
      return [(right ? 0 : 4) + wings, GULL.ms, right ? i * GULL.by : g.to - g.from - i * GULL.by, Math.round(5 * Math.sin(i / 11 + k * 2))];
    });
  };
  const clips = Object.fromEntries(GULLS.map((g, n) => [n ? String(n) : 'now', g.away.flatMap((ms, k) => [...fly(g, k), [8, ms]])]));
  return { size, foot, boards: all, clips };
}

/** Each goes about in its own way, and its light goes out now and then. */
function firefly() {
  const [bright, dim] = [['#f8ffb4', '#d4f27a90', '#b8e06a38'], ['#b9d878', '#a9d67a40', null]].map(([core, near, far]) => {
    const b = new Board(5, 5);
    for (let y = 0; y < 5; y++) for (let x = 0; x < 5; x++) { const d = Math.abs(x - 2) + Math.abs(y - 2); const c = d === 0 ? core : d === 1 ? near : d === 2 ? far : null; if (c) b.cells[y * 5 + x] = c; }
    return b;
  });
  const clips = {};
  for (let n = 0; n < FIREFLIES.many; n++) {
    const r = stream(`firefly ${n}`);
    const [a, b, c, d] = [0, 0, 0, 0].map(() => r.int(628) / 100);
    const many = 40;
    clips[n ? String(n) : 'now'] = Array.from({ length: many }, (_, i) => {
      const u = (i / many) * 2 * Math.PI;
      const glow = Math.sin(u * 3 + a);
      return [glow > 0.35 ? 0 : glow > -0.25 ? 1 : 2, 330 + ((n * 37) % 120), Math.round(11 * Math.sin(u + b) + 5 * Math.sin(2 * u + c)), Math.round(6 * Math.sin(u + d) + 3 * Math.sin(3 * u + b))];
    });
  }
  return { size: 5, foot: [2, 2], boards: [bright, dim, new Board(5, 5)], clips };
}

/** It rises, is wider the higher it is, and is gone: the last picture goes over into the first. */
function smoke({ night = false }) {
  const { wide, tall, many, ms, puffs } = SMOKE;
  const [lit, shaded] = SMOKE[night ? 'night' : 'day'];
  const [x0, y0] = [wide >> 1, tall - 1];
  const boards = Array.from({ length: many }, (_, i) => {
    const b = new Board(tall, tall);
    // The highest first: each is before the one over it.
    for (let p = puffs - 1; p >= 0; p--) {
      const t = (p + i / many) / puffs;
      const [cx, cy, r] = [x0 + 5 * t * Math.sin(t * 5 + 0.6), y0 - 3 - t * (tall - 10), 1.8 + 4.4 * t];
      const much = Math.round(((1 - t) * 0.86 * 10)) / 10;
      if (much > 0) for (let y = 0; y < tall; y++) for (let x = 0; x < wide; x++) {
        const [dx, dy] = [x + 0.5 - cx, y + 0.5 - cy];
        if (dx * dx + dy * dy <= r * r) b.cells[y * tall + x] = `${dx * 0.6 + dy > r * 0.28 ? shaded : lit}${Math.round(much * 255).toString(16).padStart(2, '0')}`;
      }
    }
    return b;
  });
  return { size: tall, foot: [x0, y0], boards, clips: { now: boards.map((_, n) => [n, ms]) } };
}

/** Along its line to the right, a little up and down, and then round. */
function gust({ wind = 1 }) {
  const { wide, tall, line, curl, ms, drifts, long: { [wind]: long }, fast: { [wind]: fast } } = STREAK;
  const bend = Math.PI * 2 * curl * 0.92;
  const on = (d) => {
    if (d < line) return [d, 19 - 2.4 * Math.sin((d / line) * Math.PI * 1.5) - (d / line) * 1.4];
    const w = (d - line) / curl; const r = curl - ((d - line) / bend) * 1.8;
    return [line + r * Math.sin(w), 20 - curl + r * Math.cos(w)];
  };
  const many = Math.ceil((line + bend + long) / fast) - 1;
  const boards = Array.from({ length: many }, (_, i) => {
    const b = new Board(wide, wide);
    const head = (i + 1) * fast;
    for (let d = Math.max(0, head - long); d <= Math.min(head, line + bend); d += 0.5) { const [x, y] = on(d); b.cells[Math.round(y) * wide + Math.round(x)] = BREATH[Math.min(3, Math.floor(((head - d) / long) * 4))]; }
    return b;
  });
  const blows = (x, y) => boards.map((_, i) => [i, ms, x + i * drifts, y]);
  const clips = Object.fromEntries(GUSTS[wind].map(({ waits: [a, z] }, n) => [n ? String(n) : 'now', [[many, a], ...blows(0, 0), [many, z], ...blows(22, n % 2 ? -13 : 15)]]));
  return { size: wide, foot: [0, tall - 7], boards: [...boards, new Board(wide, wide)], clips };
}

/** Small rings, where one drop after the other falls into the water. */
function rings(light) {
  const { size, foot, boards } = boardsOf('rings', light);
  const { many, ms, later } = DROPS;
  return { size, foot, boards, clips: Object.fromEntries(POOLS.map((_, n) => [n ? String(n) : 'now', Array.from({ length: many }, (_x, i) => [(i + n * later) % many, ms])])) };
}

const SHEETS = Object.freeze({ rings, sails, 'boat-0': (o) => boat(0, true, o), 'boat-1': (o) => boat(1, false, o), gull, firefly, smoke, gust });

/**
 * What moves in the land at this hour: { id, clip, at } of each, its sheet, which of that one's clips it plays over and over, and
 * the [column, row] its foot is at when that has not moved it.
 * @param o  { season, night, weather, pools, smokes, flies }   [pools]: water stands in the grass; [smokes]: somebody lives in the cabin;
 *           [flies]: { to, wind } of the land it flies its kite in, and how much wind there is, or null
 */
function movingIn({ season = 'summer', night = false, weather = null, pools = false, smokes = false, flies = null } = {}) {
  // In the dark, in fog, in a storm and in rain both boats lie at anchor, and no gull is out.
  const calm = !night && isCalm(weather);
  const { many, across, down, seasons } = FIREFLIES;
  const r = stream('fireflies');
  const glows = night && !weather && seasons.includes(season);
  return [
    { id: 'sails', clip: 'now', at: SAILS.slice() },
    { id: 'boat-1', clip: 'now', at: BOATS[1].slice() },
    { id: 'boat-0', ...(calm ? { clip: 'sails', at: [SAILING.from, BOATS[0][1]] } : { clip: 'now', at: BOATS[0].slice() }) },
    ...(calm ? GULLS.map(({ from, y }, n) => ({ id: 'gull', clip: n ? String(n) : 'now', at: [from, y] })) : []),
    ...(pools && isRain(weather) ? POOLS.map(([at], n) => ({ id: 'rings', clip: n ? String(n) : 'now', at: at.slice() })) : []),
    ...(smokes ? [{ id: 'smoke', clip: 'now', at: CHIMNEY.slice() }] : []),
    ...(flies ? GUSTS[flies.wind].map(({ x, y }, n) => ({ id: 'gust', clip: n ? String(n) : 'now', at: [placeOf(flies.to, 'kite').stand[0] + x, y] })) : []),
    ...(glows ? Array.from({ length: many }, (_, n) => ({ id: 'firefly', clip: n ? String(n) : 'now', at: [across[0] + Math.round(((n + 0.5) / many) * (across[1] - across[0])) + r.int(15) - 7, down[0] + r.int(down[1] - down[0])] })) : []),
  ];
}

/**
 * One of those as a sheet: { size, foot, palette, frames, clips }. [o]: { season, night, weather, dusk, houses, beside, wind, blows }, the light
 * it is in, the houses that stand, what is before the mill (byTheMill), how much wind there is for its kite, and how much there is in the
 * town, or null.
 */
function movingSheet(id, o = {}) {
  // Only what the table has of its own: every object also answers to `constructor`.
  const sheet = Object.hasOwn(SHEETS, id) ? SHEETS[id] : null;
  if (typeof sheet !== 'function') throw new TypeError(`nothing that moves is called ${id}`);
  const { size, foot, boards, clips } = sheet(o);
  return { size, foot, ...framed(boards), clips };
}

/** What of [o] it looks another way for: so much of its name. */
const movingFrom = (id, { season, night, weather, dusk = false, houses, beside = null, wind = null, blows = null }) => [id, night, weather, ...(dusk ? ['dusk'] : []), ...(id === 'sails' ? [season, houses, beside, ...(blows ? [blows] : [])] : id === 'gust' ? [wind] : [])];

module.exports = { movingIn, movingSheet, movingFrom, byTheMill, MOVES: Object.keys(SHEETS), SAILING, GULLS, GUSTS };
