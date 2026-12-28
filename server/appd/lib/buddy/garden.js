'use strict';
/**
 * The garden: one long walk from home in the hills, with the oak the family lives in, the silo, and a house for each kind of work
 * it has made, through the woods and under the mountains to the sea. A client shows as much of it as it has room for, and goes
 * along it.
 *
 * Every place in it stays where it is: a house comes with its first work and grows with those that follow, and so does the silo
 * with the largest of them; the oak grows a bough with every generation. Only when an oak is full does the next one begin, between
 * it and the silo. In the woods the buddy has a tent, under the mountains a cabin, and by the sea a hut.
 *
 * A picture says what is where, so that a client can tell what is touched and where the buddy may
 * go, and what of it has to be seen: a view that is less high leaves out rows of the sky and of the
 * grass, never those.
 *
 * It has the season its person has, and the season's weather, or that of the town it is in once one is set (skies.js). Only when the
 * server itself is in trouble is there a storm with lightning here, or a thick fog.
 *
 * At the very end of it, on the left, its clothes hang on a line (clothes.js), from the first it can wear on.
 *
 * On the grass at home there is a flower for every day of its life, each in a bed of its own: a bud while the day goes on, and
 * open from the next one on, in the colour of what kind of day it was (days.js). And what the family has found and
 * brought home stands where they put it (mind.js), with what it brought from its trips along the path (outing.js). On a special
 * day it is dressed for that (festive.js).
 *
 * While it is on a trip the picture has its place out there (outside.js), and home stays as it was.
 *
 * Beyond the last of the houses there is room for what it builds itself: a bed for its vegetables, and a lookout for the stars
 * (builds.js). Until it has begun with that there is open grass. And beside where the lookout goes is the apple tree, which was
 * planted on the day they met.
 *
 * By night the moon is over all of it as it is outside (heavens.js).
 */

const { stream } = require('./rng');
const L = require('./land');
const D = require('./drawn');
const S = require('./sprite');
const { BRIM } = require('./frames');
const W = require('./weather');
const { isTrouble, isHazy, hidesSun } = require('./sky');
const F = require('./festive');
const { found, FOUND_FOOT } = require('./thoughts');
const { framed } = require('./things');
const { litIn, discOf, MOONLIGHT } = require('./heavens');

/** How long the land is and how high, and how much of it is home (art/walk.js). */
const LAND = Object.freeze({ wide: 2645, tall: 300, home: 1060 });
/** The column so far beyond the end of home. All that is out there is told from there, however long home is. */
const beyond = (x) => LAND.home + x;
/** The first row of grass. Doors are a little further down, and so is the foot of the tree. */
const TURF = 210;
const DOORS = TURF + 5;
/** What moves out there by itself (moving.js): the middle of the mill's sails, the boat that sails and the one at anchor. In a still picture they stand there. */
const SAILS = Object.freeze([452, 187]);
const BOATS = Object.freeze([[beyond(1426), 188], [beyond(1214), 188]]);
const FOOT = TURF + 9;
/** So many live in one oak (art/oak.js), and so far apart are two of them. */
const TO_A_TREE = 6;
const NEXT_TREE = 150;
const TREE = 208;
const SILO = 320;
const PLACES = Object.freeze({ library: 396, 'art-museum': 502, 'music-hall': 602, 'travel-museum': 686 });
/** Where it builds: the foot of the front board of its bed, in the middle of that, and the foot of its lookout. */
const BUILDS = Object.freeze({ patch: [823, TURF + 12], lookout: [932, TURF + 13] });
/** The foot of the apple tree, between the lookout and the first trees of the woods. There is a picture of it for each of so many years, and then it stays as it is (art/apple.js). */
const APPLE = Object.freeze([1012, TURF + 10]);
const GROWN = 10;
/** In its bed so many rows over that foot each of the three kinds stands, the one at the back first, and so far beside its middle the little stick that says what it is. */
const ROWS = Object.freeze([26, 18, 10]);
const STICKS = Object.freeze([-46, 0, 46]);
/** The basket with what it has brought in, before the end of the bed, from its foot, and in it one of each kind. */
const BASKET = Object.freeze({ at: [53, 4], holds: [[-7, -9], [7, -9], [0, -10]] });
/** Where it stays when it is away from home: what stands there, and where. */
const AWAY = Object.freeze({ woods: ['tent', beyond(205)], mountains: ['cabin', beyond(695)], sea: ['hut', beyond(1265)] });
/** In the small meadow (meadow.js) its feet are so many rows under the turf, and no more than that wherever it is. */
const UNDER = 23;
/** The pond in the woods, between two of the trees behind the path. */
const POND = Object.freeze([beyond(350), TURF + 3]);
/**
 * Where the snowman stands, or is being built, by where there is room for it (snowmanSpot): in one of the corners below while nothing has
 * been put there, and else beyond the lookout.
 */
const SNOWMEN = Object.freeze([['path', [370, TURF + 16]], ['meadow', [146, TURF + 16]], [null, [992, TURF + 16]]]);
/** Where water stands in the grass after rain, and which of its shapes that has. It jumps from each of the first ones to the next. */
const POOLS = Object.freeze([[[478, TURF + 31], 1], [[514, TURF + 31], 0], [[556, TURF + 31], 2], [[594, TURF + 31], 1], [[332, TURF + 41], 0], [[420, TURF + 41], 1]].map(Object.freeze));
/** The first column it goes about in by itself, and its guests do: its clothes are further to the left, and some of what it brought along the path. */
const FIRST = 124;
/**
 * More trees than one make the land longer: it goes on to the left as in a mirror, for so many columns, and then back.
 * @returns the column of the land for the one [x] from where it begins
 */
const MIRROR = 640;
const landAt = (x) => { const n = -1 - x; return x >= 0 ? x : n % (2 * MIRROR) < MIRROR ? n % MIRROR : MIRROR - 1 - (n % MIRROR); };
/** How far the light of a fire goes by night, how much of it there is, and its colour. */
const FIRELIGHT = Object.freeze([38, 0.42, '#ffb84d']);
/** Rows of grass the buddy walks on, and the last one that has to be seen. */
const GROUND = [TURF + 16, TURF + 42];
const LOWEST = TURF + 48;
/**
 * Where the buddy is when nobody has gone anywhere, by where it likes it best (mind.js SPOTS): beside the silo while it
 * does not know that yet. Where an egg lies, and how far beside that it sits while there is one.
 */
const STANDS = Object.freeze({
  silo: [SILO - 34, TURF + 30], tree: [TREE + 30, TURF + 24], meadow: [SILO + 66, TURF + 38],
  library: [PLACES.library + 34, TURF + 24], 'art-museum': [PLACES['art-museum'] + 38, TURF + 24], 'music-hall': [PLACES['music-hall'] + 34, TURF + 24], 'travel-museum': [PLACES['travel-museum'] + 36, TURF + 24],
});
/** Under the branches of the oak, before its trunk, where the rain hardly gets to it: beside that is what there is on a special day. */
const UNDER_THE_OAK = Object.freeze([TREE - 6, TURF + 22]);
const EGG = [SILO + 28, TURF + 14];
const NEXT_TO = 30;
/** So far beside where it stands, and nearer than that, its ball lies: at the first of these where nothing else is. */
const BALL = Array.from({ length: 10 }, (_, i) => 24 + 4 * i).flatMap((along) => [8, 6, 10, 4].flatMap((down) => [[along, down], [-along, down]]));
/** @param taken [column, row, how far it is from that along, and up and down] of whatever is there */
function ballBy([x, y], taken) {
  const all = BALL.map(([dx, dy]) => [x + dx, y + dy]).filter(([, by]) => by <= LOWEST - 2);
  return all.find(([bx, by]) => taken.every(([tx, ty, along, down]) => Math.abs(bx - tx) >= along || Math.abs(by - ty) >= down)) || all[0];
}
/**
 * Where the foot of something is that was brought home, by the corner it was put in (mind.js CORNERS).
 *
 * ⚠ NONE IS FURTHER DOWN THAN THE FIRST ROW THE BUDDY WALKS ON. It is painted over the picture, and so in front of all
 * that is in it: it would walk over what it should walk behind.
 */
const CORNERS = Object.freeze({
  door: [SILO + 24, DOORS + 1], silo: [SILO - 26, DOORS + 1], tree: [TREE - 30, GROUND[0]], path: [SILO + 50, GROUND[0]], meadow: [FIRST + 22, GROUND[0]],
  library: [PLACES.library + 52, DOORS + 1], 'art-museum': [PLACES['art-museum'] + 58, DOORS + 1], 'music-hall': [PLACES['music-hall'] + 42, DOORS + 1], 'travel-museum': [PLACES['travel-museum'] + 50, DOORS + 1],
});
/**
 * Where what it brought from a trip stands at home, the first of them first: along the path, between what else is there. The
 * foot of it, as with what is in a corner, and for the same reason no further down.
 */
const SHOWN = Object.freeze([[265, TURF + 8], [122, TURF + 9], [103, TURF + 6], [412, TURF + 7], [478, TURF + 8], [87, TURF + 9], [582, TURF + 8], [667, TURF + 7], [702, TURF + 8], [530, TURF + 8], [622, TURF + 7], [30, TURF + 8]].map(Object.freeze));
/**
 * The line its clothes hang on, by the foot of its first post: behind the path and what stands along that, before the fence.
 * It is at the beginning of the land however many trees there are, for only there is never one of them. And where the buddy
 * stands to put something on: before the path, between two of the places SHOWN, under the middle of the rope.
 */
const LINE = Object.freeze([4, TURF + 3]);
const DRESSES = Object.freeze([LINE[0] + 62, TURF + 20]);
let hangs = null;
/** The place on the rope where this one of its clothes hangs, which is always the same (art/line.js), whatever [season] it is. */
function hangsAt(id, season) {
  hangs = hangs || new D.Scene(0, 0, { season }).of('line').is.hangs;
  return [LINE[0] + hangs[id][0], LINE[1] + hangs[id][1]];
}
/** So much of the sky is seen around what stands there, and a flag is so high. */
const AIR = 6;
const FLAG = 16;

/** The flowers there are, by the kind of the day: petals (p, and P where there is no light on them), a heart (h, H), a stem and leaves (s, l). */
const BLOOMS = Object.freeze({
  quiet: ['..p.p..', '.ppppp.', 'pphhhpp', '.phHhp.', 'PphhhpP', '.PPPPP.', '..P.P..', '...s...', '.l.s...', '..ls.l.', '...sl..', '...s...'],
  busy: ['..ppp..', '.ppppp.', 'pphhhpp', 'pphHhpp', 'PphhhpP', '.PPPPP.', '..PPP..', '...s...', '.l.s.l.', '.llsll.', '...s...', '...s...'],
  calm: ['...p...', '.ppppp.', '.pphpp.', '.ppppp.', '.PP.PP.', '...s...', '.l.s...', '..ls.l.', '...sl..', '...s...'],
  stormy: ['.p.p.p.', '.ppppp.', '.pPpPp.', '.PPPPP.', '..PPP..', '...s...', '...s.l.', '.l.sl..', '..ls...', '...s...'],
  special: ['p..p..p', '.ppppp.', '.pphpp.', 'pphhhpp', '.PphpP.', '.PP.PP.', 'P.....P', '...s...', '.l.s.l.', '..lsl..', '...s...'],
});
/** One that is closed for the night, and a bud while the day goes on. */
const CLOSED = ['...p...', '..ppp..', '..pPp..', '..LPL..', '...L...', '...s...', '.l.s.l.', '..lsl..', '...s...'];
const BUD = ['...l...', '..lll..', '..lLl..', '...L...', '...s...', '.l.s...', '..ls...', '...s...'];
const PETALS = Object.freeze({ special: ['#c79bff', '#9466d8', '#ffe071', '#f3b13c'], stormy: ['#f4604f', '#b9342f'], busy: ['#ffd23c', '#e09a22', '#8a5230', '#633620'], calm: ['#7cc4ff', '#4689d8', '#ffe071'], quiet: ['#ffffff', '#cdd6e6', '#ffd23c', '#e09a22'] });
/** What they are in by night. */
const DUSK = '#18204a';

const FLOWER = 9;
const BEDS_MANY = 72;
/**
 * Where a flower can stand: [column, row of its foot], spread over the grass from the family's tree to where the last
 * house would be, and none where the buddy sits, its ball or its egg lies, or somebody goes in at a door.
 */
const BEDS = (() => {
  const out = [];
  const r = stream('beds');
  const near = ([x, y], [cx, cy], side, up, down = up) => Math.abs(x - cx) < side && y > cy - up && y < cy + down;
  /** How much grass there is between a place and the nearest flower: up and down there is less of it. */
  const alone = ([x, y]) => Math.min(...out.map(([ox, oy]) => Math.hypot(x - ox, (y - oy) * 1.8)));
  while (out.length < BEDS_MANY) {
    const some = Array.from({ length: 24 }, () => [FIRST + 16 + r.int(620), TURF + 22 + r.int(26)])
      .filter(([x, y]) => out.every(([ox, oy]) => Math.abs(x - ox) >= FLOWER || Math.abs(y - oy) >= BLOOMS.quiet.length + 1))
      .filter((p) => !near(p, EGG, 36, 16) && !near(p, [EGG[0] - NEXT_TO, EGG[1] + 2], 18, 14))
      .filter((p) => !Object.values(STANDS).some(([x, y]) => near(p, [x, y], 16, 8, 14) || near(p, [x + BALL[0][0], y + BALL[0][1]], 11, 9, 14)) && !Object.values(CORNERS).some((at) => near(p, at, 21, 27, 15)));
    if (some.length) out.push(some.reduce((best, p) => (alone(p) > alone(best) ? p : best)));
  }
  return Object.freeze(out);
})();
/** How far to the right one goes in a garden with these [houses] standing. */
const reach = (houses) => { const last = Object.keys(PLACES).findLast((house) => houses.includes(house)); return last ? PLACES[last] + 96 : SILO + 100; };
/**
 * The bed of the next flower: one that is not [taken], where somebody comes by with these [houses] standing. [day] says
 * which, so that they do not come in a row.
 * @returns its number, or null when there is a flower in every one
 */
function bedFor(day, taken, houses) {
  const free = BEDS.flatMap(([x], i) => (taken.has(i) || x > reach(houses) - 10 ? [] : [i]));
  return free.length ? stream('bed', day).pick(free) : null;
}

/** A flower: a bud while it has no [kind] yet, open by day, and at night closed over its colour. On a board that ends with its foot. */
const drawnFlowers = new Map();
function flower(kind, night) {
  const key = `${kind} ${night}`;
  if (!drawnFlowers.has(key)) {
    const [p, P = p, h, H = h] = PETALS[kind] || [];
    const dim = (c) => (night && c ? L.mix(c, DUSK, 0.42) : c);
    const rows = !kind ? BUD : night ? CLOSED : BLOOMS[kind];
    const b = new L.Board(FLOWER, rows.length + 1);
    b.picture({ palette: Object.fromEntries(Object.entries({ p, P, h, H, s: '#3d8250', l: '#94c662', L: '#4f8f53' }).map(([k, c]) => [k, dim(c)])), rows }, 1, 1);
    drawnFlowers.set(key, b.rim());
  }
  return drawnFlowers.get(key);
}

/**
 * Where it stands at the party there is when it has grown, and where the old ones take their seats, the first to come
 * down first: from the foot of the tree the youngest of them lives in.
 */
const PARTY = Object.freeze({ at: [26, TURF + 28], seats: Object.freeze([[58, TURF + 36], [-24, TURF + 34], [6, TURF + 41]]) });
/** The string with the flags for that: from the family's tree, or from one nobody lives in yet, to the silo, and how far it hangs down. */
const STRING = Object.freeze({ from: [6, TURF - 36], small: [12, TURF - 22], to: [-13, TURF - 40], sag: 9 });
/**
 * Where the name goes of whoever sits in a nest: so far from its middle, and from its foot. The string passes right under one of
 * them, the second in the tree it is tied to: the name of that one is beside it meanwhile, on the branch.
 */
const SIGN = Object.freeze({ under: [0, 2], beside: [33, -13], nest: 1 });
/**
 * What there is on the grass on a special day stands between the family's tree and the silo, below the lowest branch and
 * where the buddy walks before it: so high at most, and so far to each side.
 */
const FESTIVE = Object.freeze({ at: [30, TURF + 12], high: 37, side: 17 });
/**
 * The cake stands there, too. The buddy is on its left side, and there is a place for each of the old ones, the first to
 * come down first: beside it, and in a row before it. From the foot of the tree, too.
 */
const CAKE = Object.freeze({
  stand: [2, TURF + 24],
  seats: Object.freeze([[59, TURF + 24], [-24, TURF + 29], [86, TURF + 28], [17, TURF + 42], [44, TURF + 42], [-10, TURF + 42], [71, TURF + 42], [-50, TURF + 34]]),
});
/** Where it stands when it tells of its trip, and where the old ones sit down to listen: from the foot of the tree, too. */
const TELLS = Object.freeze({ at: [30, TURF + 26], seats: Object.freeze([[62, TURF + 32], [-24, TURF + 34], [4, TURF + 41]]) });
/**
 * Where an old one sits down when it tells something out of its diary: the first of these seats, by the lamp of the silo. The buddy hears it
 * from its place, and so do the others.
 */
const HEARS = Object.freeze({ at: [SILO - 13, TURF + 31], seats: Object.freeze([[SILO - 48, TURF + 30], [SILO + 20, TURF + 32], [SILO + 52, TURF + 33]]) });
/** Where its rockets stand, from where it lights them, and where it looks at them from. */
const LIGHTS = Object.freeze({ at: [520, TURF + 30], from: [548, TURF + 30], stand: [580, TURF + 30] });
/** So many eggs lie in the grass at Easter, on beds that have no flower. */
const EGGS_MANY = 9;

/** How many trees [elders] fill: the eldest are in the first. */
/** No app takes a picture of the land that is wider than this. So many of the old ones there is a seat for: for fifteen years or so. */
const WIDEST = 4096;
const MOST_ELDERS = TO_A_TREE * (1 + Math.floor((WIDEST - LAND.wide) / NEXT_TREE));
const treesFor = (elders) => Math.max(1, Math.ceil(elders / TO_A_TREE));
/** So many columns further to the right all of it is than where this file says, with so many [elders]. */
const shiftOf = (elders) => (treesFor(elders) - 1) * NEXT_TREE;

/** Where the flag of a house of each size is put up, from its door: where there is roof under it, and nothing in its way. */
const POLES = { library: [0, 0, 0], 'art-museum': [0, 0, 0], 'music-hall': [0, 29, 28], 'travel-museum': [0, 0, 5] };
/**
 * Where Huginn sits in the evening, and where it has set its lantern down (huginn.js), for each size of a house told from its door as the
 * flag is: where that has a level piece of roof. It takes the first of these houses that stands, and while there is none the fence.
 */
const PERCHES = Object.freeze({
  library: [[[6, -66], [-10, -66]], [[8, -69], [-8, -69]], [[6, -70], [-12, -70]]],
  'art-museum': [[[32, -36], [16, -35]], [[37, -38], [20, -38]], [[35, -37], [19, -37]]],
  'travel-museum': [[[19, -44], [4, -44]], [[16, -47], [1, -46]], [[17, -44], [2, -45]]],
});
const FENCE = [[414, 204], [395, 214]];
/** The buddy looks up at it from the grass, so many columns before it. Over its feet there is so much of it, and of what it says. */
const LISTENS = [-48, TURF + 30];
const HIGH = 78;
/** The same for these [houses], as if no more old ones were there than one tree holds (shiftOf): { on, at, lamp, stands, top }. It is [on] what it sat down on, where that is said and still stands. */
function perchOf(houses, on = null) {
  const stand = Object.keys(PERCHES).filter((name) => houses[name] !== undefined);
  const house = on === 'fence' ? undefined : stand.includes(on) ? on : stand[0];
  const [at, lamp] = house ? PERCHES[house][houses[house]].map(([dx, dy]) => [PLACES[house] + dx, DOORS + dy]) : FENCE.map((p) => p.slice());
  return { on: house || 'fence', at, lamp, stands: [at[0] + LISTENS[0], LISTENS[1]], top: at[1] - HIGH };
}
/** In the sky over all of the land: how far apart by how many there are, how far when there is nothing else, and from which row to which. */
const CLOUDS = { many: [230, 80, 52], covered: 34, rows: [40, 122], clear: 54 };
/** Where the rainbows end, on their left side, and how far that is from their middle: over home, and over the sea. */
const BOWS = Object.freeze([[404, 104], [beyond(1180), 86]]);
/** So much of its colours there is in the sky. */
const BRIGHT = 0.62;
/** Where the sun is in it, which none of them hides: over home, the mountains and the sea. */
const SUNS = [348, beyond(574), beyond(1262)];
/** And the moon, by the middle of it: there as well, only low over the sea and beside the hut, where one sees it from in there; and beside the lookout, from where it is looked at. */
const MOONS = Object.freeze([[348, 114], [990, 101], [beyond(575), 120], [beyond(1212), 158]].map(Object.freeze));
/** The light round it, in rings: how far each of them goes, and how much of that there is in the sky when it is full. */
const HALO = Object.freeze([[30, 0.08], [22, 0.11], [15, 0.16]]);
/** The first row of the water of the sea. */
const SEA = TURF - 29;
/** The clouds in so [wide] a sky: { which, x, y } each, its picture, and the column and the row of its foot. In a mist there are none. */
function cloudsOver(wide, { weather = null, clouds = 1, trees = 1 } = {}) {
  const all = [];
  if (isHazy(weather)) return all;
  const r = stream('clouds', trees);
  for (let x = r.int(40); x < wide; x += Math.round((hidesSun(weather) ? CLOUDS.covered : CLOUDS.many[clouds]) * (0.7 + r.int(60) / 100))) all.push({ x, which: r.int(3), y: CLOUDS.rows[0] + r.int(CLOUDS.rows[1] - CLOUDS.rows[0]) });
  return all;
}
/** Whether a cloud over that column of the land would hide one of them. */
const hidesOne = (x) => [...SUNS, ...MOONS.map(([mx]) => mx)].some((it) => Math.abs(x - it) < CLOUDS.clear);
/**
 * Paints picture [n] of the moon (heavens.js) in all of these places in the sky of [s], in which the column x of the land is at x + [dx],
 * and its row y at y + [dy]. It shines as far as it is full, and lays its way on the sea.
 */
function moonOver(s, n, dx = 0, dy = 0) {
  const lit = litIn(n);
  for (const [mx, my] of MOONS) {
    const [x, y] = [mx + dx, my + dy];
    for (const [r, much] of [...HALO.map(([far, most]) => [far, most * Math.sqrt(lit)]), discOf(n)]) s.colourSky([x - r, y - r], [x + r, y + r], much, (px, py) => Math.hypot(px + 0.5 - x, py + 0.5 - y) < r && MOONLIGHT);
    s.stamp('moon', x, y, { n, sky: true });
  }
  if (lit > 0.1) s.stamp('moon way', MOONS.at(-1)[0] + dx, SEA + dy, { n: Math.min(2, Math.floor(lit * 3)), water: true });
}

/** So far to each side goes what there is of it: its shine, and its way on the sea. */
const SHINES = 48;
/** Whether something of the moon is in the [wide] columns of the land from [x] on. */
const seesMoon = (x, wide) => MOONS.some(([mx]) => mx > x - SHINES && mx < x + wide + SHINES);

/** Where the sun goes down, over home, the mountains and the sea: its column, and the rows it is at as the sky turns red and when it is dark. */
const SETS = Object.freeze([[354, 126, 200], [beyond(574), 118, 203], [beyond(1211), 116, 190]]);
/** It in rings: how far each of them goes, its colour, and how much of that there is in it. */
const SUN = Object.freeze([[32, '#ffce78', 0.16], [23, '#ffce78', 0.24], [16, '#ffd682', 0.45], [12, '#ffd982', 1], [9, '#ffedb8', 1]]);

/** The first of the places for a snowman (SNOWMEN) that is free, by its number, when all of this has been brought [home]. */
const snowmanSpot = (home) => SNOWMEN.findIndex(([corner]) => !home.some((h) => h.corner === corner));

/** What its feet leave dark on the ground, whatever that is like: a shade with something of the ground in it. */
const SHADES = { day: '#1d4a4558', night: '#0a163070', dusk: '#2f2a4c60' };

/**
 * Paints what it has built at home (builds.js seenAs) on [s], all of which is [off] columns further on.
 * @returns where each of that is, as one of the places
 */
function paintBuilds(s, off, { patch, lookout }) {
  const places = [];
  const is = (build, all) => {
    const [x, y] = [Math.min(...all.map((q) => q.x)), Math.min(...all.map((q) => q.y))];
    places.push({ of: 'build', build, x, y, wide: Math.max(...all.map((q) => q.x + q.wide)) - x, tall: Math.max(...all.map((q) => q.y + q.tall)) - y });
  };
  if (patch) {
    const { step, kinds, grown, glass, basket } = patch;
    const put = (name, dx = 0, dy = 0) => s.stamp(name, off + BUILDS.patch[0] + dx, BUILDS.patch[1] + dy);
    const all = [put(step < 2 ? 'bed dug' : glass ? 'bed warm' : 'bed')];
    if (glass === 'open') all.push(put('glass open'));
    (kinds || []).forEach((kind, n) => {
      if (grown) all.push(put(`${kind} ${grown}`, 0, -ROWS[n]));
      // Until one can see what it is.
      if (grown < 2) all.push(put(`stick ${kind}`, STICKS[n], -ROWS[n]));
    });
    if (glass === 'shut') all.push(put('glass shut'));
    if (basket) {
      const [x, y] = BASKET.at;
      all.push(put('basket', x, y));
      basket.forEach((kind, n) => put(`one ${kind}`, x + BASKET.holds[n][0], y + BASKET.holds[n][1]));
      all.push(put('basket front', x, y));
    }
    is('patch', all);
  }
  if (lookout) is('lookout', [s.stamp(`lookout ${lookout}`, off + BUILDS.lookout[0], BUILDS.lookout[1])]);
  return places;
}

/**
 * The garden by [night] or day, in this [season], or as in winter without any snow ('bare'), and in this [weather] (sky.js), if it is not
 * the season's.
 * @param houses  { library: size, … } of those that stand, each size 0, 1 or 2
 * @param elders  the generations that live in the tree, the eldest first
 * @param flowers { day, bed, kind } of the days that have one
 * @param laid    whether an egg lies there: the buddy sits by it then
 * @param spot    where it likes it best otherwise, one of STANDS, or 'oak': beneath the branches of that
 * @param home    { thing, corner, placed } of what was brought home: it is in the picture once it is placed
 * @param party   it has grown: there are flags up
 * @param feast   the special day it is dressed for (calendar.js), or null
 * @param cake    { years, had } of the cake there is for the day its family and its person met, or null
 * @param lit     whether the lanterns of the longest night are
 * @param finds   { n, find, spot, placed } of what it brought from its trips: it stands in one of the places SHOWN once it is placed
 * @param clothes the names of those that have their place on the line. None: there is no line. What hangs there is not in the picture, only its pegs are
 * @param builds  what it has built at home, and how that looks now (builds.js seenAs)
 * @param swings  whether it is on its swing: that hangs in the tree beside the silo then, in place of the one that tree has (scenes.js)
 * @param tree    how many years old its apple tree is, or null: there is none before they have met
 * @param moon    which picture of the moon there is (heavens.js moonSeen), or null while nobody can see it
 * @param snowman { spot, n } of the one that stands there: in which place, and which of its pictures. Or null
 * @param clouds, much, flakes, pools, bow, ices   what else is to be seen of the weather in the town it is in (skies.js seenIn)
 * @param out     it is on a trip, or at what it builds: { stand, roam, still, top } where it is (outside.js placeOf), what stands there
 *                in the picture, { at, name, n, turned } of each, those the other way round about their foot, and the first row that
 *                has to be seen for what it does, if there is one. Or null
 * @returns the picture (wide, tall, palette, rows), its colours as the meadow has them (meadow.js), and
 *   line      the first row of grass
 *   seen      [first row, last row] that have to be seen: all that stands there, with a little air over it
 *   walk      [from, to] columns one goes along: all of it. No view has another end when the first of its clothes hangs there
 *   floor     [from, to] rows the buddy walks on
 *   stand     [x, y] where it is when nobody has gone anywhere, on a trip also
 *   roam      [from, to] columns it goes about in there
 *   egg       [x, y] where an egg lies
 *   ball      [x, y] where its ball does: beside where it stands at home, and on no flower
 *   tree      [x, y] the foot of the tree the youngest of the elders has its nest in: up there it climbs
 *   places    what is where: { of: 'silo' }, { of: 'house', house, door, opens, flag }, { of: 'elder', generation },
 *             { of: 'shelter', shelter, door, opens }, { of: 'build', build }, { of: 'flower', day, kind }, { of: 'thing', thing } and { of: 'find', n, find }, each with x, y, wide and tall. An elder's is where its
 *             picture goes, pixel for pixel, its tree the foot of the one its nest is in: [x, y], and its sign where its name goes: the
 *             column in the middle of that, and its first row. The door is where
 *             somebody goes in, and the flag where one is put up: [x, y], the last row of the roof under its pole. With a
 *             door that opens, opens is its leaf: [x, y, wide, tall, so many rows of a round top]
 *   corners   { thing: [x, y] } where the foot of each is to go that is not placed yet
 *   finds     { n: [x, y] } the same for what it brings from a trip
 *   tells     { at, seats } where it stands when it tells of one, and where the old ones sit down
 *   hears     { at, seats } where it sits when an old one tells something, and where the old ones do, the one that tells it first
 *   party     { at: [x, y], seats: [[x, y], …] } where it stands at its party, and where the old ones sit down, or null
 *   cake      { at, stand, seats } where the cake goes that they have not had yet, where the buddy stands by it, and where
 *             the old ones sit round it; or null. One that they have had is in the picture
 *   lanterns  { x, y, colour } of each that is to be lit and is not yet: where it hangs from
 *   air       what falls (weather.js)
 *   sky       from the red of the evening on: where it ends in each column, so that fireworks and Huginn are behind all that stands there. In a storm or a fog, and by day, []
 */
function garden(o = {}) {
  const { s, ...all } = compose(o);
  return { ...all, wide: s.wide, tall: s.tall, ...s.pack() };
}
/**
 * The same before it is a picture, with the board [s] it is on: all of it, or only the part of it that [part] says, told where
 * the buddy stands: { left, top, wide, tall, bare }. Between the two columns of [bare] no flower grows. A [clear] one has no sky
 * and nothing that is far off: those are painted behind it (layers.js).
 */
function compose({ night = false, season = 'summer', weather = null, dusk = false, houses = {}, elders = [], flowers = [], laid = false, spot = 'silo', home = [], party = false, feast = null, cake = null, lit = false, finds = [], clothes = [], builds = {}, swings = false, tree: apple = null, moon = null, snowman = null, huginn = null, out = null, clouds = 1, much = 1, flakes = true, pools = false, bow = false, ices = season === 'winter' } = {}, part = null, clear = false) {
  // Behind clouds nobody sees the sun go down.
  if (night || weather) dusk = false;
  const T = L.colours({ night, season });
  const trees = treesFor(elders.length);
  const off = shiftOf(elders.length);
  // Under the tree it would stand before what there is for a special day.
  const own = laid ? [EGG[0] - NEXT_TO, EGG[1] + 2] : spot === 'oak' ? UNDER_THE_OAK : STANDS[spot === 'tree' && (feast || cake) ? 'silo' : spot] || STANDS.silo;
  const [sx, sy] = out ? out.stand : own;
  const land = { left: 0, top: 0, wide: off + LAND.wide, tall: LAND.tall };
  const { wide, tall, bare = null, ...from } = part ? part([off + sx, sy]) : land;
  const s = new D.Scene(wide, tall, { season, night, weather, dusk, clear, ...from });
  // What is drawn here has the colours it has by day or by night, and in red light others.
  const now = (b) => (dusk ? b.turn(D.redLight) : b);
  const places = [];
  const crowns = [];
  s.spread('land', (x) => landAt(x - off));
  if (night && moon !== null && !clear) moonOver(s, moon, off);
  // In a picture that stays as it is it is half way down.
  if (dusk && part) for (const [x, from, to] of SETS) for (const [r, colour, much] of SUN) { const [cx, cy] = [off + x, (from + to) >> 1]; s.colourSky([cx - r, cy - r], [cx + r, cy + r], much, (px, py) => Math.hypot(px + 0.5 - cx, py + 0.5 - cy) < r && colour); }
  if (pools) for (const [[x, y], n] of POOLS) s.stamp(`puddle ${n}`, off + x, y);
  if (!clear) for (const { which, x, y } of cloudsOver(land.wide, { weather, clouds, trees })) {
    const at = landAt(x - off);
    if (at > D.WOODS[0] && at < D.WOODS[1]) continue;
    if (hidesSun(weather) || !hidesOne(at)) s.stamp(`cloud ${which}`, x, y, { sky: true });
  }
  if (bow && !clear) for (const [x, r] of BOWS) { const { from: a, to: z, colour } = F.rainbow(off + x, TURF, r); s.colourSky(a, z, BRIGHT, colour); }
  // This one ends where something stands in the grass, and goes along with that.
  if (feast === 'patrick' && !cake && !night && !weather) { const { from: a, to: z, colour } = F.rainbow(off + TREE + FESTIVE.at[0], TURF, 58); s.colourSky(a, z, BRIGHT, colour, { far: true }); }
  if (part) for (const [name, [x, y]] of [['sails', SAILS], ...BOATS.map((at, n) => [`boat ${n}`, at])]) s.stamp(name, off + x, y);
  const standing = Object.keys(PLACES).filter((house) => houses[house] !== undefined);
  const hung = feast || (party || cake ? 'party' : null);
  const fronts = [];
  for (let i = 0; i < trees; i++) {
    const here = elders.slice(i * TO_A_TREE, (i + 1) * TO_A_TREE);
    const [x, last] = [TREE + i * NEXT_TREE, i === trees - 1];
    const tree = `oak ${here.length}`;
    crowns.push(s.stamp(here.length > 1 && (!last || swings) ? `${tree} plain` : tree, x, FOOT));
    fronts.push([`${tree} front`, x]);
    const { seats = [] } = s.of(tree).is;
    here.forEach((generation, n) => {
      const [mid, y] = [x + seats[n][0], FOOT + seats[n][1] - BRIM];
      const [across, down] = SIGN[hung && last && n === SIGN.nest ? 'beside' : 'under'];
      places.push({ of: 'elder', generation, x: mid - S.SIZE / 2, y, wide: S.SIZE, tall: S.SIZE, tree: [x, FOOT], sign: [mid + across, y + S.SIZE + down] });
    });
  }
  // The leaves of the first tree reach as far as its last post, and not over that.
  if (clothes.length) s.stamp(season === 'winter' ? 'line snow' : 'line', ...LINE);
  for (const id of clothes) s.stamp(`pegs ${id}`, ...hangsAt(id, season));
  // How far beside the middle of a house its door is.
  const doorOf = (name) => s.of(name).is.door[0];
  // And what opens of it, where it is not a flap of cloth and does not stand open anyway.
  const opens = (name, x) => { const { leaf } = s.of(name).is; return leaf && { opens: [x + leaf[0], DOORS + leaf[1], ...leaf.slice(2)] }; };
  // It has grown with the largest of its houses.
  places.push({ of: 'silo', ...s.stamp(`silo ${Math.max(0, ...standing.map((house) => houses[house]))}`, off + SILO, DOORS) });
  for (const house of standing) {
    const [x, name] = [off + PLACES[house], `${house} ${houses[house]}`];
    const pole = POLES[house][houses[house]];
    places.push({ of: 'house', house, ...s.stamp(name, x, DOORS), door: [x + doorOf(name), DOORS], ...opens(name, x), flag: [x + pole, DOORS + s.roof(name, pole)] });
  }
  for (const [shelter, x] of Object.values(AWAY)) places.push({ of: 'shelter', shelter, ...s.stamp(shelter, off + x, DOORS), door: [off + x + doorOf(shelter), DOORS], ...opens(shelter, off + x) });
  s.stamp(ices ? 'pond ice' : 'pond', off + POND[0], POND[1]);
  const built = paintBuilds(s, off, builds);
  places.push(...built);
  if (apple !== null) places.push({ of: 'build', build: 'tree', ...s.stamp(`apple ${Math.min(GROWN, apple)}`, off + APPLE[0], APPLE[1]) });
  for (const { at: [x, y], name, n = 0, turned = false } of out ? out.still : []) {
    s.stamp(name, off + x, y, { n, turned });
    if (name === 'fire' && (night || dusk)) s.glows.push([off + x, y - 8, ...FIRELIGHT]);
  }
  const put = {};
  for (const { n, find, spot: at, placed } of finds) {
    const [x, y] = SHOWN[at];
    if (placed) places.push({ of: 'find', n, find, ...s.stamp(`find ${find}`, off + x, y) }); else put[n] = [off + x, y];
  }
  if (snowman) { const [x, y] = SNOWMEN[snowman.spot][1]; places.push({ of: 'build', build: 'snowman', ...s.stamp(`snowman ${snowman.n}`, off + x, y) }); }
  if (huginn && huginn.lamp) s.stamp('raven lantern', off + huginn.lamp[0], huginn.lamp[1]);
  s.shine();
  // The light of its lantern is on it already.
  if (huginn && huginn.lamp) s.stamp('raven', off + huginn.at[0], huginn.at[1], { n: huginn.n });
  // Whoever sits in a nest has the front of it with them (frames.js), which no lamp shines on.
  for (const [name, x] of fronts) s.stamp(name, x, FOOT);

  // What is there only now and then is drawn on a board of its own: snow falls on that, too.
  const on = new L.Board(LAND.home, LAND.tall);
  const [fx, fy] = [TREE + FESTIVE.at[0], FESTIVE.at[1]];
  for (const [name, x] of [['silo 0', SILO], ...standing.map((house) => [`${house} ${houses[house]}`, PLACES[house]])]) F.atDoor(on, T, feast, x + doorOf(name), DOORS, night);
  const corners = {};
  for (const { thing, corner, placed } of home) {
    const [x, y] = CORNERS[corner];
    if (!placed) { corners[thing] = [off + x, y]; continue; }
    const at = found(thing, T, night).drawnAt(on, x - FOUND_FOOT[0], y - FOUND_FOOT[1]);
    places.push({ of: 'thing', thing, ...at, x: off + at.x });
  }
  // Rather the cake than what is there for a feast on the same day.
  if (!cake) F.stands(on, T, feast, fx, fy, night);
  if (T.snow) L.snow(on, T);
  // A cake has none: it was on the grass a moment ago as it is in its own sheet.
  if (cake && cake.had) F.cake(on, T, fx, fy, { years: cake.years, night, is: 'cut' });
  s.lay(now(on.soften()), off);
  // Before the string is up there: its light is laid over all of the sky round it.
  const sky = (night || dusk) && !isTrouble(weather) && !part ? s.skyline() : [];
  let lanterns = [];
  if (hung) {
    // What hangs there throws its light on all that is round it.
    const [left, wide] = [TREE - 20, SILO - TREE + 40];
    const [x0, y0] = elders.length ? STRING.from : STRING.small;
    const hangs = (near) => {
      if (!cake) F.shines(near, T, feast, fx - left, fy, night);
      lanterns = F.string(near, T, hung, [TREE + x0 - left, y0], [SILO + STRING.to[0] - left, STRING.to[1]], STRING.sag, night, { lit }).map((q) => ({ ...q, x: off + left + q.x }));
      return now(near.soften());
    };
    if (dusk) s.lay(hangs(new L.Board(wide, LAND.tall)), off + left);
    else s.lay(hangs(s.cut(off + left, 0, wide, LAND.tall, L.NOTHING)), off + left);
  }
  // The nearest over what is behind them.
  const grass = new L.Board(LAND.home, LAND.tall);
  if (feast === 'easter') {
    const taken = new Set(flowers.map((f) => f.bed));
    const free = BEDS.filter(([x], i) => !taken.has(i) && x <= reach(standing) - 10);
    const by = stream('eggs', trees);
    F.eggs(grass, T, Array.from({ length: Math.min(EGGS_MANY, free.length) }, () => free.splice(by.int(free.length), 1)[0]), night);
    grass.soften();
  }
  const grows = ({ bed }) => BEDS[bed] && !(bare && off + BEDS[bed][0] > bare[0] && off + BEDS[bed][0] < bare[1]);
  for (const { day, bed, kind } of flowers.filter(grows).toSorted((p, q) => BEDS[p.bed][1] - BEDS[q.bed][1])) {
    const it = flower(kind, night);
    const at = it.drawnAt(grass, BEDS[bed][0] - (FLOWER >> 1), BEDS[bed][1] - it.tall);
    places.push({ of: 'flower', day, kind, ...at, x: off + at.x });
  }
  s.lay(now(grass), off);
  const all = [...places.filter((q) => q.of !== 'flower' && q.of !== 'shelter'), ...crowns];
  const ball = ballBy(own, [...flowers.filter((f) => BEDS[f.bed]).map((f) => [...BEDS[f.bed], 10, 14]), ...(laid ? [[...EGG, 26, 16]] : [])]);
  const ground = part ? null : s.most(...GROUND);
  return {
    s, night: !!night, season, weather, ...(dusk && { dusk }), line: TURF,
    seen: [Math.min(...all.map((p) => Math.min(p.y - AIR, p.flag ? p.flag[1] - FLAG : p.y)), out?.top ?? LOWEST), LOWEST], walk: [0, land.wide],
    floor: GROUND.slice(), stand: [off + sx, sy], roam: out && out.roam ? out.roam.map((x) => off + x) : [off + FIRST, Math.max(off + reach(standing), ...built.map((q) => q.x + q.wide))], egg: [off + EGG[0], EGG[1]], ball: [off + ball[0], ball[1]], tree: [off + TREE, FOOT],
    party: party ? { at: [off + TREE + PARTY.at[0], PARTY.at[1]], seats: PARTY.seats.map(([x, y]) => [off + TREE + x, y]) } : null,
    cake: cake && !cake.had ? { at: [off + fx, fy], stand: [off + TREE + CAKE.stand[0], CAKE.stand[1]], seats: CAKE.seats.map(([x, y]) => [off + TREE + x, y]) } : null,
    lanterns: lit ? [] : lanterns,
    tells: { at: [off + TREE + TELLS.at[0], TELLS.at[1]], seats: TELLS.seats.map(([x, y]) => [off + TREE + x, y]) },
    hears: { at: [off + HEARS.at[0], HEARS.at[1]], seats: HEARS.seats.map(([x, y]) => [off + x, y]) },
    ground, ink: ground && L.inkOn(ground), shade: SHADES[night ? 'night' : dusk ? 'dusk' : 'day'], places, corners, finds: put, air: W.air({ night, season, weather, much, flakes }), sky, ...(!part && { flies: Math.min(...['fence', ...standing].map((on) => perchOf(houses, on).top)) }),
  };
}

/** The sun as it goes down, as a sheet like the flag's (things.js), with its foot in the middle of it. */
function sunsetSheet() {
  const [[size]] = SUN;
  const b = new L.Board(2 * size, 2 * size);
  let [colour, much] = [null, 0];
  for (const [r, c, share] of SUN) {
    const all = 1 - (1 - much) * (1 - share);
    [colour, much] = [colour ? L.mix(colour, c, share / all) : c, all];
    b.oval(size, size, r, r, much < 1 ? `${colour}${Math.round(much * 255).toString(16).padStart(2, '0')}` : colour);
  }
  return { size: 2 * size, foot: [size, size], ...framed([b]), clips: { now: [[0, 1_000]] } };
}
/** Where it does so in this garden with so many old ones: { at, down } each, its place as the sky turns red, and how many rows down it is when it is dark. */
const sunsIn = (elders) => SETS.map(([x, from, to]) => ({ at: [shiftOf(elders) + x, from], down: to - from }));

/** Who comes by: how many of each there are, how far up over their row of grass, and which rows that is. */
const GUESTS = {
  busy: { bee: [7, 26, [TURF + 26, TURF + 44]] },
  slow: { snail: [1, 0, [TURF + 44, TURF + 48]], butterfly: [3, 22, [TURF + 22, TURF + 40]] },
  '': { butterfly: [1, 22, [TURF + 22, TURF + 40]] },
};
/** In rain only a snail does. In winter there are only robins. */
const IN_RAIN = { snail: GUESTS.slow.snail };
const IN_WINTER = { busy: { robin: [3, 0, [TURF + 20, TURF + 40]] }, slow: { robin: [1, 0, [TURF + 20, TURF + 40]] }, '': {} };
/** They are this far apart, and the first of each kind is about where somebody comes in. */
const APART = 96;

/**
 * The guests of a 'busy' hour, a 'slow' one, or one like most (''), or while it [rains], with these [houses] standing: { kind, x, y } each,
 * the column it goes about and the row it is at. The [day] says where, so that they are not always in the same places.
 */
function guestsOf({ hour = '', season = 'summer', rains = false, day = '', houses = [], elders = 0 } = {}) {
  const off = shiftOf(elders);
  const r = stream('guests', day);
  const span = reach(houses) - FIRST;
  const wintry = season === 'winter' || season === 'bare';
  return Object.entries(rains ? (wintry ? {} : IN_RAIN) : (wintry ? IN_WINTER : GUESTS)[hour]).flatMap(([kind, [many, up, [from, to]]]) => {
    const first = SILO - 40 + r.int(80) - FIRST;
    return Array.from({ length: many }, (_, i) => ({ kind, x: off + FIRST + ((first + i * APART + r.int(40)) % span), y: from + r.int(to - from + 1) - up }));
  });
}

/** Whether the [n]th of the elders sits left of the trunk, and so looks right: they take turns. */
const looksRight = (n) => n % 2 === 0;

module.exports = { LAND, NEXT_TREE, beyond, TURF, DOORS, PLACES, BUILDS, POND, POOLS, SNOWMEN, snowmanSpot, SAILS, BOATS, UNDER, SUNS, TO_A_TREE, MOST_ELDERS, BEDS, STANDS, UNDER_THE_OAK, CORNERS, SHOWN, FESTIVE, AWAY, DRESSES, LIGHTS, APPLE, GROWN, MOONS, SEA, BOWS, BRIGHT, landAt, moonOver, cloudsOver, seesMoon, hangsAt, perchOf, sunsetSheet, sunsIn, garden, compose, shiftOf, bedFor, guestsOf, looksRight };
