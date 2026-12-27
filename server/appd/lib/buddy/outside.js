'use strict';
/**
 * What the buddy does on a trip, to be seen: where in each of the three lands it stands for that and which way it looks, what
 * there is beside it and in its paws, the way it goes when it goes one for that, and all of it as moving pictures (drawn by
 * art/outside.js and art/toys.js). When it does what, outing.js says. And what its person can play with it there, and where.
 * The same for what it builds at home (builds.js, drawn by art/builds.js), and for what it does there because of the weather (skies.js, drawn
 * by art/weather.js).
 *
 * What stands still for days is painted into the land itself: a castle that grows, beside the path. All else is a sheet of its
 * own, so that the land need not be painted again whenever it does something else.
 */

const { Board } = require('./land');
const { Scene } = require('./drawn');
const { framed } = require('./things');
const { AWAY, TURF, UNDER, UNDER_THE_OAK, BUILDS, PLACES, STANDS, POND, POOLS, SNOWMEN, beyond } = require('./garden');
const { LANDS } = require('./outing');
const { INSIDE } = require('./again');
const { isRain, flies } = require('./sky');

const code = (n) => `#${n.toString(16).padStart(6, '0')}`;
/** What there is to be found lies so in the grass: from where it goes about looking for it. */
const LIES = Object.freeze([[-36, 6], [28, 2], [52, 9]]);
/** By its shelter, asleep or while a storm goes over. */
const BESIDE = 26;

/**
 * Where it is for each of the things it does in a land: [column, row] of its feet, whether it looks to the right, and what
 * belongs to that, { id: [column, row] of its foot }. What it holds stands where it stands.
 *
 * Where it does not stay in one place it goes a [way], round and round: from each of its points, { at, ms, up, clip }, it takes
 * so long to the next one, [up] pixels in the air in the middle of that, and where two are in one place it stands there. On a
 * still picture it is at [still], with what goes along with it there.
 *
 * ⚠ NOBODY FISHES FURTHER THAN THE LINE REACHES: the float is as far from its feet as art/outside.js has drawn it, and there
 * has to be water. NOR DOES A WAVE GO OVER WHAT STANDS ON THE BEACH: its castle does, and the bucket.
 */
const step = (at, ms, clip = 'now', up = 0) => ({ at, ms, up, clip });
/** A place out there: so far beyond the end of home, and so many rows under the turf. */
const out = (x, down) => [beyond(x), TURF + down];
const DOES = Object.freeze({
  woods: {
    fire: { at: out(278, 16), things: { fire: out(245, 2) } },
    fish: { at: out(301, 16), right: true },
    castle: { at: out(390, 17), right: true },
    paint: { at: out(318, 22), right: true, things: { easel: out(358, 21) } },
    look: { at: out(316, 29), right: true },
    guitar: { at: out(286, 19), right: true, things: { fire: out(245, 2) } },
    roam: [beyond(175), beyond(425)], castleAt: out(432, 4),
  },
  mountains: {
    fire: { at: out(802, 28), things: { hearth: out(769, 16), fire: out(769, 14) } },
    fish: { at: out(698, 16), right: true },
    castle: { at: out(798, 17), right: true },
    paint: { at: out(812, 22), right: true, things: { easel: out(852, 21) } },
    look: { at: out(804, 31), right: true },
    stars: { at: out(770, 20), right: true, things: { falling: out(894, -112), telescope: out(797, 21) } },
    guitar: { at: out(810, 31), right: true, things: { hearth: out(769, 16), fire: out(769, 14) } },
    kite: { at: out(812, 34), right: true },
    // Down over a mound, and up again on foot.
    ski: {
      at: out(720, 16), right: true, things: { tracks: out(718, 16), mound: out(790, 28), landing: out(830, 31) },
      way: [step(out(720, 16), 4_600), step(out(720, 16), 1_900), step(out(794, 26), 900, 'now', 26), step(out(829, 31), 1_700), step(out(896, 41), 1_500), step(out(896, 41), 6_400, 'walk'), step(out(717, 16), 250, 'walk')],
      still: [...out(760, 22), 1],
    },
    roam: [beyond(640), beyond(900)], castleAt: out(840, 4),
  },
  sea: {
    fire: { at: out(1245, 30), things: { hearth: out(1212, 18), fire: out(1212, 16) } },
    fish: { at: out(1158, 16), right: true },
    castle: { at: out(1326, 17), right: true },
    paint: { at: out(1415, 24), right: true, things: { easel: out(1455, 23) } },
    look: { at: out(1350, 29), right: true },
    stars: { at: out(1300, 24), right: true, things: { falling: out(1432, -112), telescope: out(1327, 25) } },
    guitar: { at: out(1253, 33), right: true, things: { hearth: out(1212, 18), fire: out(1212, 16) } },
    kite: { at: out(1318, 34), right: true },
    // Out from the edge of the water, and in again on a wave.
    surf: {
      at: out(1442, -9),
      way: [step(out(1442, -9), 5_000), step(out(1442, -9), 500, 'walk'), step(out(1452, -15), 3_600, 'walk'), step(out(1536, -20), 1_800), step(out(1536, -20), 4_800), step(out(1448, -20), 600)],
      still: [...out(1435, -20), 4],
    },
    roam: [beyond(1140), beyond(1490)], castleAt: out(1368, -1), bucketAt: out(1404, 4),
  },
});
/**
 * The same at home, for each of the things it is at there (builds.js DOES), told from the foot of its bed or of its lookout. Its can goes
 * with it along the bed, and back. Up on the lookout, which is so many rows over the grass, it comes [by] the ladder: that is
 * where the foot of it is.
 *
 * ⚠ IT STANDS THERE BEHIND THE RAIL, where art/builds.js has drawn the head of the ladder: the rail is over the picture once more, before it.
 */
const bed = (dx, dy) => [BUILDS.patch[0] + dx, BUILDS.patch[1] + dy];
const tower = (dx, dy) => [BUILDS.lookout[0] + dx, BUILDS.lookout[1] + dy];
const hall = (dx, dy) => [PLACES['music-hall'] + dx, TURF + dy];
/** From one puddle into the next and back again: it stands in each of them for as long as the water flies, and rests for a while on the grass before the first. */
const JUMPS = Object.freeze({ many: 4, before: 38, ms: 520, up: 15, stays: 560, rests: 3_000 });
const splashes = () => {
  const { many, before, ms, up, stays, rests } = JUMPS;
  const pools = POOLS.slice(0, many).map(([at]) => at);
  const all = [...pools, ...pools.slice(0, -1).reverse()];
  const start = [pools[0][0] - before, pools[0][1]];
  const jumps = all.flatMap((at, i) => [step(at, stays), step(at, ms, 'now', up)].slice(0, i === all.length ? 1 : 2));
  return { at: start, right: true, holds: [], way: [step(start, rests), step(start, ms, 'now', up), ...jumps], rides: [{ id: 'splash', on: all.map((_, i) => 2 + 2 * i), at: [0, 0] }], still: [...pools[1], 4] };
};
/** On the ice of the pond: twice round in so many steps, then it turns about itself so often, and stands still for a moment. */
const ICE = Object.freeze({ mid: [POND[0], POND[1] - 6], far: [23, 2], steps: 12, rounds: 2, ms: 210, turns: 10, spins: 130, rests: 1_200 });
const skates = () => {
  const { mid: [x, y], far: [across, down], steps, rounds, ms, turns, spins, rests } = ICE;
  const round = Array.from({ length: steps * rounds }, (_, i) => { const u = (i / steps) * 2 * Math.PI; return step([x + Math.round(across * Math.sin(u)), y + Math.round(down * Math.cos(u))], ms); });
  const front = round[0].at;
  const way = [...round, ...Array.from({ length: turns }, (_, i) => step([front[0] + (i % 2), front[1]], spins)), step(front, rests)];
  return { at: front, holds: [], way, rides: [{ id: 'skates', on: way.map((_, i) => i), at: [0, 1] }], still: [...front, 0] };
};
/**
 * Beside the snowman, in the [spot] that has (garden.js SNOWMEN), while that is at this [stage] (skies.js): it goes and rolls the next of its
 * three balls there. Once all of them are on each other it goes from one side of it to the other with what else belongs to it. The snowman
 * itself is in the picture of the land, as far as it has come.
 */
const ROLLS_FROM = 46;
const snowman = ({ spot = 0, stage = 0 }) => {
  const [x, y] = SNOWMEN[spot][1];
  const [near, far, left] = [[x + 30, y + 6], [x + 30 + ROLLS_FROM, y + 6], [x - 30, y + 6]];
  const is = { at: near, holds: [] };
  if (stage > 2) return { ...is, way: [step(near, 5_000), step(near, 2_600, 'walk'), step(left, 5_000), step(left, 2_600, 'walk')], still: [...near, 0] };
  return { ...is, way: [step(near, 3_400), step(near, 1_900, 'walk'), step(far, 1_300), step(far, 4_600, 'walk')], rides: [{ id: 'snowball', on: [3], at: [-16, 1], front: true }], still: [x + 48, y + 6, 3] };
};
/** Before the door of one of its houses. */
const doorOf = (house) => [PLACES[house], TURF + 16];
const HOME = Object.freeze({
  dig: { at: bed(-43, 6), right: true, things: { pit: bed(-17, 5) }, holds: ['spade'] },
  boards: { at: bed(-48, 6), right: true, things: { boards: bed(-48, 6) }, holds: [] },
  sow: { at: bed(-37, 5), right: true, holds: ['seeds'] },
  water: {
    at: bed(-47, 5), right: true, holds: [],
    way: [
      step(bed(-47, 5), 5_000), step(bed(-47, 5), 1_200, 'walk'), step(bed(-11, 5), 3_000), step(bed(-11, 5), 2_000, 'walk'), step(bed(49, 5), 200, 'walk'),
      step(bed(45, 5), 3_000), step(bed(45, 5), 3_200, 'walk'), step(bed(-51, 5), 200, 'walk'),
    ],
    rides: [{ id: 'pours', on: [0, 2, 5], at: [0, 0], front: true }, { id: 'can', on: [1, 3, 4, 6, 7], at: [0, 0], front: true }],
    still: [...bed(-47, 5), 0],
  },
  pick: { at: bed(27, 5), right: true, holds: ['picks'] },
  lookout: { at: tower(-33, 5), right: true, things: { boards: tower(-33, 5) }, holds: [] },
  stars: { at: tower(-11, -68), right: true, by: tower(-11, 3), things: { falling: tower(-42, -128) }, holds: [], before: ['rail'] },
  // With Huginn, who looks in: that depends on where that sits (garden.js perchOf).
  talks: { at: null, right: true, holds: [] },
  // With the old ones, on a Sunday (together.js).
  plays: { at: hall(-24, 30), right: true, holds: ['notes', 'guitar'] },
  // Because of the weather. It is at a window of the library then: that is in its rooms (rooms.js looksOut), and this is before the door.
  watches: { at: doorOf('library'), holds: [] },
  shelters: { at: UNDER_THE_OAK, holds: [] },
  splashes: splashes(), skates: skates(), snowman,
  // In one of its houses, because it has thought of that (again.js): in a room of that as well (rooms.js sitsIn).
  ...Object.fromEntries(Object.values(INSIDE).map((does) => [does, ({ house }) => ({ at: doorOf(house), holds: [] })])),
});
/** Where those are while they play, the first of them first: that one's feet, and what it plays and where that is. And what comes out of it. */
const BAND = Object.freeze([{ at: hall(17, 22), plays: ['drum', hall(17, 34)] }, { at: hall(74, 30), plays: ['horn', hall(65, 21)], more: ['notes-2', hall(50, 24)] }]);
/** Each of the places it can be in, by the land. */
const ALL = Object.freeze({ ...DOES, home: HOME });
/** What there is of [all] for what it [does]: that can depend on how far it has come with it. */
const isFor = (all, does, o) => (typeof all[does] === 'function' ? all[does](o) : all[does]);

/**
 * The umbrella it has over it in the rain, wherever it stands or walks out there: behind it, so far from its feet when it looks to the left. A
 * small one holds it lower. Not when it is on the water: there one gets wet anyway.
 */
const OVER = Object.freeze({ hatchling: [4, 5], fledgling: [4, 2] });
const overOf = (stage, does) => (does === 'surf' ? null : (OVER[stage] || [4, 0]).slice());

/** What it holds as it does that, before it. */
const HOLDS = Object.freeze({ fire: ['stick'], fish: ['rod'], castle: ['digging'], paint: ['brush'], guitar: ['notes', 'guitar'] });
/** What is there for as long as it stands in its place, whatever else it does in that. */
const KEEPS = Object.freeze({ kite: ['flying'] });
/**
 * What goes along with it on its way, in the order it is painted: on which stretches of that, the first of them being 0, where its
 * foot is from the buddy's, for one that looks to the left, and whether it is before it.
 */
const RIDES = Object.freeze({
  surf: [{ id: 'wave', on: [4], at: [0, 10] }, { id: 'surfboard', on: [0, 1, 2, 3, 4, 5], at: [0, 0] }],
  ski: [{ id: 'spray', on: [1, 3], at: [0, 0] }, { id: 'skis', on: [0, 1, 2, 3, 4, 5, 6], at: [0, 0] }, { id: 'poles', on: [0, 1, 2, 3, 4, 5, 6], at: [0, 0], front: true }],
});

/**
 * Where it is and what is there while it does [does] in the land [to], or at 'home': { stand, right, by, roam, way, things }, those in the
 * order they are painted, { id, at, front, held, rides } each: before it while it stands there and does nothing else, there for as long as
 * it stands there, and the stretches of its way it goes along on, [at] then from its feet. [lie] is what lies there to be found,
 * [stands] where it is for what has no place of its own, [folk] are the generations of the old ones it plays with: `old-2` is one of them, and
 * [spot] and [stage] say where its snowman is, and how far it has come with that; [house] is the one it is in. In its bed, and in a storm, it is beside its shelter. [by]: the
 * foot of the ladder it comes there by, or null; [roam]: null at home (garden.js).
 */
function placeOf(to, does, { lie = [], stands = null, folk = [], spot = 0, stage = 0, house = 'library' } = {}) {
  const all = ALL[to];
  const { at: where, right = false, by = null, things = {}, way = [], keeps = KEEPS[does] || [], rides = RIDES[does] || [], holds = HOLDS[does] || [], before = [] } = isFor(all, does, { spot, stage, house }) || { at: [AWAY[to][1] + BESIDE, TURF + 16] };
  const at = where || stands;
  const thing = (id, there, more = {}) => ({ id, at: there.slice(), front: false, held: false, rides: [], ...more });
  return {
    stand: at.slice(), right, by: by && by.slice(), roam: all.roam ? all.roam.slice() : null, way: way.map((p) => ({ ...p, at: p.at.slice() })),
    things: [
      ...(does === 'look' ? lie.map((find, i) => thing(`find-${find}`, [at[0] + LIES[i][0], at[1] + LIES[i][1]])) : []),
      ...Object.entries(things).map(([id, there]) => thing(id, there)),
      ...(does === 'plays' ? folk.flatMap((n, i) => [thing(`old-${n}`, BAND[i].at, { of: 'band' }), ...[BAND[i].plays, BAND[i].more].filter(Boolean).map((q) => thing(...q, { of: 'band' }))]) : []),
      ...keeps.map((id) => thing(id, at, { held: true })),
      ...rides.map(({ id, on, at: from, front = false }) => thing(id, from, { front, rides: on.slice() })),
      ...holds.map((id) => thing(id, at, { front: true })),
      ...before.map((id) => thing(id, at, { front: true, held: true })),
    ],
  };
}

/**
 * Where its person can play with it in each of the lands: the columns it runs along under its kite; where it stands to throw a
 * stone, and where that can touch the water, away from it; and where there is nothing in the way of who digs, from one corner to
 * the other. By its fire it sits as it does by itself.
 */
const PLAYS = Object.freeze({
  woods: { stones: { at: out(301, 16), hops: [out(343, -2), out(351, -5), out(357, -7), out(361, -9)] }, digs: [out(150, 30), out(350, 42)] },
  mountains: { runs: [beyond(760), beyond(900)], stones: { at: out(730, 17), hops: [out(749, -3), out(754, -7), out(758, -10), out(761, -12), out(762, -13)] }, digs: [out(700, 30), out(940, 42)] },
  sea: { runs: [beyond(1240), beyond(1440)], stones: { at: out(1144, 17), hops: [out(1167, -12), out(1183, -14), out(1196, -16), out(1207, -18), out(1216, -19), out(1223, -20), out(1229, -21)] }, digs: [out(1240, 34), out(1500, 42)] },
});
/** Whether [game] is one for the land [to]: no kite flies under the trees, and no stone hops where there is [ice] on the lake. That is never so on the sea. */
const isGameIn = (to, game, ice) => ({ kite: LANDS[to].sky, stones: to === 'sea' || !ice, roast: true, treasure: true })[game] === true;
/** Whether there is any on the water of the land [to]: on the pond in the woods by itself, and on the lake in the mountains with the snow. */
const hasIce = (to, { snow = false, ices = snow } = {}) => (to === 'woods' ? ices : to === 'mountains' && snow);
/** So often a stone can hop there. */
const hopsIn = (to) => PLAYS[to].stones.hops.length;
/**
 * What there is to play with it in the land [to] just now, in the order a client offers it: { id, sheets } each, those being what is
 * drawn for it, with what else that game has: { at, right, roam, things, hops, area }. Nothing while it sleeps, nor while it is inside
 * because of a storm or the rain. At home there are others (state.js AT_HOME).
 */
function gamesOf({ to, does, snow = false, ices = snow, night = false, weather = null }) {
  if (to === 'home' || does === 'sleep' || does === 'inside') return [];
  const { fire, kite } = DOES[to];
  const { runs, stones, digs } = PLAYS[to];
  const ice = hasIce(to, { snow, ices });
  return [
    ...(isGameIn(to, 'kite', ice) && !night && flies(weather) ? [{ id: 'kite', at: kite.at.slice(), roam: runs.slice(), sheets: ['kite'] }] : []),
    // No fire burns in the rain.
    ...(isRain(weather) ? [] : [{ id: 'roast', at: fire.at.slice(), right: false, things: Object.entries(fire.things).map(([id, at]) => ({ id, at: at.slice() })), sheets: ['mallow'] }]),
    ...(isGameIn(to, 'stones', ice) ? [{ id: 'stones', at: stones.at.slice(), right: true, hops: stones.hops.map((at) => at.slice()), sheets: ['pebble'] }] : []),
    { id: 'treasure', area: digs.map((at) => at.slice()), sheets: ['hole', 'chest', 'digging'] },
  ];
}
/** Whether a sheet of [id] is wanted while it is like that out there ([out] as outAt in hub.js has it, with the light): for what it does, or for a game there is. */
const isThere = (id, out) => placeOf(out.to, out.does, out).things.some((q) => q.id === id) || gamesOf(out).some((g) => g.sheets.includes(id) || (g.things || []).some((q) => q.id === id));

/** So many rows of a drawn thing are over its foot. */
const over = (name) => new Scene(0, 0).of(name).is.foot[1];

/** What is only there as something moves: a still picture has none of it. */
const MOVES = Object.freeze(['digging', 'falling', 'picks']);
/** Which of its pictures one that moves is in, on a still one. */
const STILL = Object.freeze({ wave: 4, splash: 2 });
/**
 * What the picture of the land has of that (garden.js [out]): its place there, what stands there for days, which is its castle and
 * the bucket for the sand, and while its kite is up there the [top] of that in the most wind there can be: it has to be seen, and the
 * picture is not to be another one whenever the wind is. In the [small] meadow, which is one still picture, all else that is there
 * stands as well, and moves up with it where that has no room for its feet (garden.js UNDER). What it holds is there while it is
 * [free] to.
 * @param o  { to, does, stage, snow, castle, lie, kinds }   [castle]: how far it has come with that, or null; [kinds]: what it brings in
 */
function inLand(o, { small = false, free = true } = {}) {
  const { to, does, snow, castle } = o;
  const { stand, right, roam, things } = placeOf(to, does, o);
  const { castleAt = null, bucketAt = null } = ALL[to];
  const { still: seen = stand } = isFor(ALL[to], does, o) || {};
  const still = castle === null ? [] : [{ name: `castle ${snow ? 'snow' : 'sand'}`, n: castle, at: castleAt }, ...(bucketAt && !snow ? [{ name: 'bucket', at: bucketAt }] : [])];
  const flies = things.find(({ id }) => id === 'flying');
  if (!small) return { stand, roam, still, ...(flies && { top: flies.at[1] - over(drawnAs(flies.id, { ...o, wind: FLIES.length - 1 }).name) }) };
  // On its way it is where it can be seen best.
  const [x0, y0, on] = seen;
  // What is before it for as long as it is there is a part of what it stands on, and in the land already.
  // Whoever plays with it there is in the hub's hands (meadow.js folk).
  for (const { id, at: [x, y], front, held, rides } of things.filter((q) => q.of !== 'band')) if (!MOVES.includes(id) && !(front && held) && (rides.length ? rides.includes(on) : free || !front)) {
    const [px, py] = rides.length ? [x0 + (right ? -x : x), y0 + y] : [x, y];
    still.push({ n: STILL[id] || 0, ...drawnAs(id, o), at: [px, py - Math.max(0, y0 - TURF - UNDER)], turned: right && rides.length > 0 });
  }
  return { stand: [x0, y0], roam, still };
}

/** The picture of the land and of the hour a thing out there is: its name in the files, and which one of them where that is not the clock's. */
const drawnAs = (id, { to, snow = false, stage = 0, wind = 0, kinds = null }) => {
  const ground = snow ? 'snow' : to === 'sea' ? 'sand' : 'earth';
  if (id.startsWith('find-')) return { name: `find ${id.slice(5)}` };
  if (id === 'notes-2') return { name: 'notes' };
  // One of each kind, one after the other.
  if (id === 'picks') return { name: `one ${kinds[0]}`, kinds };
  if (id === 'pit' && snow) return { name: 'pit snow' };
  return { rod: { name: to === 'sea' ? 'fishing sea' : 'fishing' }, digging: { name: `digging ${ground}` }, hole: { name: `hole ${ground}` }, easel: { name: `easel ${to}`, n: stage }, flying: { name: `flying ${wind}` } }[id] || { name: id };
};

/**
 * All pictures of a drawn thing as boards of one size, each with its foot at the same place of it, in the light of the hour. [more] is
 * room round that: to the left, above, to the right and below. [at]: where it is in the land, if a lamp there shines on it.
 */
function boardsOf(name, { night, weather, dusk }, more = [0, 0, 0, 0], at = null) {
  const { wide, tall, many = 1, foot: [fx, fy] } = new Scene(0, 0).of(name).is;
  // Its foot is in it, also where the picture begins beside that.
  const foot = [Math.max(fx, more[0], 0), Math.max(fy, more[1], 0)];
  const size = Math.max(foot[0] + Math.max(wide - fx, more[2], 1), foot[1] + Math.max(tall - fy, more[3], 1));
  const [x, y] = at || foot;
  const boards = Array.from({ length: many }, (_, n) => {
    const s = new Scene(size, size, { night, weather, dusk, left: x - foot[0], top: y - foot[1] });
    s.stamp(name, x, y, { n });
    if (at) s.shine();
    const b = new Board(size, size);
    s.cells.forEach((c, i) => { if (c >= 0) b.cells[i] = code(c); });
    return b;
  });
  return { size, foot, boards };
}

/** It bobs for a while, goes under twice, and there is a fish: that jumps out and in again, and is gone. */
const BOBS = 14;
const FISHING = [...Array.from({ length: BOBS * 2 }, (_, i) => [i % 2, 420]), [2, 130], [0, 150], [2, 130], [0, 150], [2, 220], ...Array.from({ length: 8 }, (_, i) => [3 + i, 115]), [11, 300], [0, 420], [1, 420], [0, 420]];
/** A star falls so far to the left and down, in so many steps, and there is nothing for so long. */
const FALLS = Object.freeze({ steps: 14, ms: 62, by: [-124, 38], every: [13_000, 21_000] });
/** The light of the fire by night, in rings: how far they go, and how much of it. */
const LIGHT = Object.freeze([[40, 0.08], [28, 0.1], [17, 0.14]]);
const GLOW = '#ffb84d';
const share = (much) => Math.round(Math.min(1, much) * 255).toString(16).padStart(2, '0');

/** The pictures [from] the first of them on, so many, each for so long. */
const each = (many, ms, from = 0) => Array.from({ length: many }, (_, i) => [from + i, ms]);
/** Its wave rises, rolls so many times and breaks: for as long as it is ridden (DOES). */
const ROLLS = 8;
/** The clip each of them plays over and over: the steps of a sheet (frames.js). What is not here stands still. */
const CLIPS = Object.freeze({
  fire: [[0, 130], [1, 120], [2, 140], [3, 120]],
  rod: FISHING,
  stick: [[0, 900], [0, 700, 0, -1]],
  brush: [[0, 260], [0, 260, 2, -2], [0, 240, 3, -5], [0, 420, 1, -1], [1, 260], [1, 260, 3, -3], [1, 700, 2, 0]],
  digging: [[6, 900], ...Array.from({ length: 6 }, (_, i) => [i, 90]), [6, 500], ...Array.from({ length: 6 }, (_, i) => [i, 90]), [6, 2_400]],
  guitar: each(4, 230), notes: each(18, 120), 'notes-2': [...each(9, 120, 9), ...each(9, 120)], drum: each(4, 210), horn: [0, 1, 2, 1, 0, 0, 3, 3].map((n) => [n, 210]), kite: each(8, 110), spray: each(6, 70),
  wave: [...each(3, 160), ...Array.from({ length: ROLLS }, () => each(4, 120, 3)).flat(), ...each(3, 160, 7)],
  // Down into the ground, up with some of that, and off with it: twice, and a rest.
  splash: each(7, 80), skates: each(2, 160), snowball: each(4, 180).reverse(), umbrella: each(2, 240),
  spade: Array.from({ length: 2 }, () => [[0, 240], [1, 160], [2, 420], [3, 160], [4, 240], [5, 200], [6, 220]]).flat().concat([[0, 1_300]]),
  seeds: each(6, 120), pours: each(6, 90),
});
/** What it brings in it pulls out, holds up for a moment and throws into its basket: from its feet, where its paw is, and how far away and how high that goes. */
const PICKS = Object.freeze({ paw: [13, -14], basket: 13, over: 15, room: [5, 10, 6, 2] });
const PICKING = (() => {
  const { paw: [x, y], basket, over: high } = PICKS;
  const flies = Array.from({ length: 6 }, (_, i) => (i + 1) / 7).map((u) => [60, Math.round(x + basket * u), Math.round(y - 4 * high * u * (1 - u))]);
  return Array.from({ length: 3 }, (_, n) => [[n, 90, x, y + 6], [n, 90, x, y + 3], [n, 900, x, y], ...flies.map((to) => [n, ...to]), [3, 700]]).flat();
})();
/** With more wind it goes about faster. */
const FLIES = Object.freeze([330, 220, 140]);
/** What a client shows of one of those by the name of a clip, and not one after the other. */
const NAMED = Object.freeze({ umbrella: { walk: each(2, 130, 2) }, chest: { shut: [[0, 1_000]], open: [[1, 1_000]] }, mallow: { white: [[0, 1_000]], golden: [[1, 1_000]], brown: [[2, 1_000]], burnt: [[3, 170], [4, 210]] } });

/**
 * One of the things out there as a sheet like the flag's (things.js): { size, foot, palette, frames, clips: { now } }, and what there
 * is by name.
 * @param o  { to, snow, stage, wind, kinds, night, weather, dusk }   which land, whether there is snow, how far it has come with its picture,
 *           how much wind there is, what it brings in, and the light
 */
function outsideSheet(id, o) {
  const { night = false, weather = null, dusk = false } = o;
  const { name, n = null } = drawnAs(id, o);
  if (id === 'picks') {
    const all = o.kinds.map((kind) => boardsOf(`one ${kind}`, { night, weather, dusk }, PICKS.room));
    const [{ size, foot }] = all;
    return { size, foot, ...framed([...all.flatMap((one) => one.boards), new Board(size, size)]), clips: { now: PICKING } };
  }
  const lit = id === 'fire' && night;
  const { size, foot, boards } = boardsOf(name, { night: night && id !== 'falling', weather, dusk: dusk && id !== 'falling' }, lit ? [40, 48, 41, 33] : undefined, id === 'rail' ? HOME.stars.at : null);
  let clip = id === 'flying' ? each(boards.length, FLIES[o.wind || 0]) : CLIPS[id] || [[0, 1_000]];
  let all = n === null ? boards : [boards[n]];
  if (id === 'digging') all = [...boards, new Board(size, size)];
  if (id === 'falling') {
    all = [...boards, new Board(size, size)];
    const { steps, ms, by: [dx, dy], every } = FALLS;
    const falls = Array.from({ length: steps }, (_, i) => [i < 2 ? 0 : i > steps - 3 ? 2 : 1, ms, Math.round((dx * i) / steps), Math.round((dy * i) / steps)]);
    clip = every.flatMap((wait) => [[3, wait], ...falls]);
  }
  if (lit) {
    all = boards.map((b, i) => {
      const at = new Board(size, size);
      let much = 0;
      for (const [r, k] of LIGHT) { much += k * (i % 2 ? 1 : 0.86); at.oval(foot[0], foot[1] - 8, r, r, `${GLOW}${share(much)}`); }
      at.lay(b);
      return at;
    });
  }
  return { size, foot, ...framed(all), clips: { now: clip, ...NAMED[id] } };
}

/** Something it has found, in its hands: { wide, tall, foot, palette, rows }, as what it brings home (things.js brought). */
function foundOut(find, night) {
  const { foot, boards: [b] } = boardsOf(`find ${find}`, { night, weather: null });
  return { wide: b.wide, tall: b.tall, foot, ...b.pack() };
}

module.exports = { DOES, HOLDS, RIDES, PLAYS, BAND, placeOf, overOf, hasIce, isGameIn, hopsIn, gamesOf, isThere, inLand, drawnAs, boardsOf, outsideSheet, foundOut };
