'use strict';
/**
 * Huginn looks in now and then: on some evenings it comes flying with its lantern, sits down on a roof, and it and the buddy tell each
 * other about the day. Which evenings these are, when it comes and for how long, what the two have to tell, by the counts of that day
 * and in fixed words, and its pictures (art/raven.js). The way it flies is the client's. No call is made for any of it.
 *
 * It comes while its person looks into the garden, and before their eyes: an evening on which nobody does is one like the others.
 */

const { boardsOf } = require('./outside');
const { framed } = require('./things');
const { Board } = require('./land');
const D = require('./days');
const { HOURS } = require('./clock');
const { stream } = require('./rng');
const { WORK } = require('./world');

const MINUTE = 60_000;
const DAY = 24 * 60 * MINUTE;

// ---- when --------------------------------------------------------------------------------------------------------------

/** Its evening begins at that minute after midnight, and goes on until the morning. It comes once it is dark. */
const EVENING = 19 * 60;
/** So long after midnight it comes no more. */
const LATEST = 60;
const STAYS_MS = 50 * MINUTE;
/** Of so many days it comes on one of the first ones: never on two evenings in a row. */
const EVERY = 4;

/** Which day of the [four]th four since 1970 that is, the first being 0. */
const turnOf = (seed, four) => stream(seed, 'huginn', four).int(EVERY - 1);
/** Whether the evening of [day] ('YYYY-MM-DD') is one on which it looks in on the family with that [seed]. */
function comesOn(seed, day) {
  const n = Date.parse(`${day}T00:00:00Z`) / DAY;
  const four = Math.floor(n / EVERY);
  return n - four * EVERY === turnOf(seed, four);
}
/** Whether that [minute] of the day is in the evening, which goes on until the morning; and whether it can still come then. */
const isEvening = (minute) => minute >= EVENING || minute < HOURS.morning;
const mayCome = (minute) => minute >= EVENING || minute < LATEST;
/** Whether it is still there at [t], having come [at]. By a clock that was put back it has not come yet. */
const isThere = ({ at }, t) => t >= at && t < at + STAYS_MS;

// ---- what they tell each other -------------------------------------------------------------------------------------------

/** What Huginn has seen on its way, by the season. */
const ON_ITS_WAY = Object.freeze({
  winter: ['flake', 'there is snow on the mountains'], spring: ['flower', 'the woods are in leaf again'],
  summer: ['sun', 'the sea is warm'], autumn: ['leaf', 'the leaves are coming down in the woods'],
});
/** What the buddy tells of a work, by the house that belongs in. */
const MADE = Object.freeze({ library: ['page', 'what it wrote'], 'art-museum': ['picture', 'its new picture'], 'music-hall': ['note', 'its new tune'], 'travel-museum': ['card', 'its new postcard'] });
/** And of what it did for what it builds at home (builds.js). */
const BUILT = Object.freeze({
  dig: ['carrot', 'its vegetable bed'], boards: ['carrot', 'its vegetable bed'], sow: ['carrot', 'what it sowed'], pick: ['carrot', 'what it brought in'],
  legs: ['home', 'its lookout'], floor: ['home', 'its lookout'], ladder: ['home', 'its lookout'], roof: ['home', 'its lookout'], lantern: ['home', 'its lookout'], stars: ['star', 'the stars'],
  watches: ['rain', 'the rain at the window'], shelters: ['rain', 'the rain under the oak'], splashes: ['rain', 'the puddles'], snowman: ['flake', 'its snowman'], skates: ['flake', 'the ice on the pond'],
});
/** So many things each of them has to tell. */
const TELLS = 3;

/** What each has to tell about [day], the most of it first: [sign, words] each, two at the least. */
function newsOf(day, { days = [], season, made = [], built = [] }) {
  const n = (what) => day[what] || 0;
  const much = D.muchOf(day, days);
  const huginn = [
    n('storm') >= D.STORMY_MINUTES && ['rain', 'there was a storm today, and it is over'],
    n('projects') && ['star', WORK.news.project],
    n('mends') && ['tick', WORK.news.mended],
    much === 'busy' ? ['hammer', WORK.news.busy] : much === 'quiet' ? ['moon', WORK.news.quiet] : ['hammer', WORK.news.day],
    ON_ITS_WAY[season],
  ];
  const buddy = [
    ...made.map((house) => MADE[house]), ...built.map((what) => BUILT[what]),
    n('balls') + n('finds') + n('lifts') && ['ball', 'playing with you'], n('fed') && ['cookie', 'its treat'], n('pets') && ['heart', 'you'],
    ['heart', 'its day'], ['star', 'the stars'],
  ];
  // Nobody says the same twice.
  const some = (all) => all.filter(Boolean).filter(([id], i, them) => them.findIndex((q) => q[0] === id) === i).slice(0, TELLS);
  return { huginn: some(huginn), buddy: some(buddy) };
}
/**
 * What the two tell each other about [day], a record of days.js: { talk: [{ who: 'huginn' | 'buddy', id }], says }, whose turn it is and
 * the sign (SIGNS) in what they say, one after the other, and that in two sentences for whoever asks.
 * @param o  { name: the buddy's, days: those before it, season, made: the houses its works of that day are in, built: what it did for what it
 *           builds at home }
 */
function toldOf(day, { name, ...more }) {
  const { huginn, buddy } = newsOf(day, more);
  const talk = huginn.flatMap(([id], i) => [{ who: 'huginn', id }, ...(buddy[i] ? [{ who: 'buddy', id: buddy[i][0] }] : [])]);
  return { talk, says: `It says that ${huginn[0][1]}. ${name} tells it about ${buddy[0][1]}.` };
}
/** Where it sat, in the buddy's words. */
const SEATS = Object.freeze({ library: 'the roof of the library', 'art-museum': 'the roof of the art museum', 'travel-museum': 'the roof of the travel museum' });
/** What the buddy has to say of the evening of [day] to itself: in fixed words, or nothing. */
const didOn = (huginn, day) => (huginn && huginn.day === day ? [`Huginn, the old raven, looked in this evening and sat on ${SEATS[huginn.on] || 'the fence'}. We told each other about the day.`] : []);

// ---- its pictures ------------------------------------------------------------------------------------------------------

/** Where they are in art/raven.js: with empty claws, with its lantern, how it glides with that, and as it sits beside it. */
const [EMPTY, HOLDS, GLIDES, SITS] = [0, 6, 12, 17];
const BEATS = 6;
const BEAT_MS = 105;

/**
 * Huginn by [night] or day as a sheet like the flag's (things.js); it heads left. It sits there and blinks (now, a loop), looks down at
 * whoever is telling it something (low, a loop), says something (says, once), and flies, beating its wings or gliding, with its lantern in
 * its claws, or with nothing in them (flies, glides, lands: loops). In the air its foot is what its claws are round.
 */
function huginnSheet(night) {
  const { size, foot, boards } = boardsOf('raven', { night, weather: null });
  const [UP, DOWN, SHUT, WIDE, OPEN] = [0, 1, 2, 3, 4].map((n) => GLIDES + 1 + n);
  const beats = (from) => Array.from({ length: BEATS }, (_, i) => [from + i, BEAT_MS]);
  return {
    size, foot, ...framed([...boards.slice(EMPTY, GLIDES + 1), ...boards.slice(SITS)]),
    clips: {
      now: [[UP, 2_600], [SHUT, 140], [UP, 1_900], [DOWN, 1_400], [UP, 1_200], [SHUT, 130], [UP, 300], [SHUT, 130]],
      low: [[DOWN, 2_300], [SHUT, 140], [DOWN, 900]],
      says: [[WIDE, 170], [UP, 120], [OPEN, 210], [UP, 130], [WIDE, 240], [UP, 160], [OPEN, 170], [UP, 230]],
      flies: beats(HOLDS), glides: [[GLIDES, 1_000]], lands: beats(EMPTY),
    },
  };
}
/** The same far off, on the other side of its round: it beats its wings (now, a loop). */
function farSheet(night) {
  const { size, foot, boards } = boardsOf('raven far', { night, weather: null });
  return { size, foot, ...framed(boards), clips: { now: boards.map((_, i) => [i, BEAT_MS + 25]) } };
}
/** By night its light goes so far, in rings, and is so strong in each: a little more, and a little less. */
const LIGHT = Object.freeze([[38, 0.07], [27, 0.09], [16, 0.12]]);
const GLOW = '#ffb84d';
const share = (much) => Math.round(Math.min(1, much) * 255).toString(16).padStart(2, '0');
/** Its lantern where it has set that down, with the light round it. Its claws are round the ring of it, which is the `knot`. */
function lampSheet(night) {
  const [FLAME, RING] = [7, 16];
  const { size, foot, boards: [lamp] } = boardsOf('raven lantern', { night, weather: null }, night ? [40, 48, 41, 34] : undefined);
  const all = (night ? [1, 0.82] : [1]).map((flickers) => {
    const b = new Board(size, size);
    let much = 0;
    if (night) for (const [r, k] of LIGHT) { much += k * flickers; b.oval(foot[0], foot[1] - FLAME, r, r, `${GLOW}${share(much)}`); }
    b.lay(lamp);
    return b;
  });
  return { size, foot, knot: [foot[0], foot[1] - RING], ...framed(all), clips: { now: all.length > 1 ? [[0, 1_100], [1, 160], [0, 700], [1, 220]] : [[0, 1_000]] } };
}

/** What can be in what they say: a few rows of pixels each, and their colours. */
const C = { g: '#4f9d45', G: '#2f6b30', s: '#b9c3d3', S: '#7e8aa0', b: '#8a5a34', B: '#5d3a22', w: '#8fa2bd', W: '#66799a', d: '#4a8fd6', y: '#f2b93a', Y: '#c98518', r: '#d9493f', R: '#a22f33', p: '#ee8fb0', o: '#ec8a35', O: '#b95f1d',
  i: '#57506e', k: '#efe2bd', c: '#7fc4e8', C: '#3f8dc4', h: '#fffaf0' };
const SIGNS = Object.freeze({
  tick: ['.........gg', '........ggG', '.......ggG.', 'gg....ggG..', 'ggg..ggG...', '.gggggG....', '..gggG.....', '...gG......'],
  hammer: ['..sssss....', '.sSSSSSs...', '.SSSSSSS...', '...Sbb.....', '....bbB....', '.....bbB...', '......bbB..', '.......bbB.', '........bB.'],
  rain: ['...wwww....', '..wwwwwww..', '.wwwwwwwww.', '.WWWWWWWWW.', '...........', '..d..d..d..', '..d..d..d..', '.d..d..d...'],
  moon: ['...yyy.....', '..yyy......', '.yyy.......', '.yyy.......', '.yyyy....y.', '.Yyyyyyyyy.', '..Yyyyyyy..', '...YYYYY...'],
  sun: ['.....y.....', '.y...y...y.', '...yyyyy...', '..yyyyyyy..', 'yyyyyyyyyyy', '..yyyyyyY..', '...yyyYY...', '.y...y...y.', '.....y.....'],
  flake: ['.....C.....', '..C..C..C..', '...C.C.C...', '....CCC....', 'CCCCCcCCCCC', '....CCC....', '...C.C.C...', '..C..C..C..', '.....C.....'],
  flower: ['....ppp....', '..pppppppp.', '..ppyyypp..', '..ppyyypp..', '..ppppppp..', '....pgp....', '..gg.g.....', '...ggg.gg..', '.....ggg...', '.....g.....'],
  leaf: ['.......ooo.', '....oooooo.', '..ooooooOo.', '.oooooOooo.', '.ooooOoooo.', '.oooOooooo.', '..oOooooo..', '..Ooooo....', '.O.........'],
  page: ['.kkkkkkkk..', '.kiiiiikk..', '.kkkkkkkk..', '.kiiiiikk..', '.kkkkkkkk..', '.kiiiikkk..', '.kkkkkkkk..', '.kiiiiikk..', '.kkkkkkkk..'],
  picture: ['bbbbbbbbbbb', 'bcccccccccb', 'bcccccyyccb', 'bcccccyyccb', 'bccgccccccb', 'bcgggccggcb', 'bggggggggGb', 'bGGGGGGGGGb', 'bbbbbbbbbbb'],
  note: ['...iiiiii..', '...iiiiii..', '...i....i..', '...i....i..', '...i....i..', '...i....i..', '.iii..iii..', 'iiii.iiii..', 'iii..iii...'],
  card: ['kkkkkkkkkkk', 'kkkkkkkrrkk', 'kiiikkkrrkk', 'kkkkkkkkkkk', 'kiiiikkkkkk', 'kkkkkkkkkkk', 'kiiikiiiikk', 'kkkkkkkkkkk'],
  carrot: ['..g...g....', '...g.g..g..', '...ggggg...', '....ggg....', '...ooooo...', '...ooooo...', '...oooOo...', '....ooo....', '....oO.....', '.....o.....'],
  star: ['.....y.....', '....yyy....', '....yyy....', 'yyyyyyyyyyy', '.yyyyyyyyy.', '..yyyyyyY..', '..yyyyyyY..', '.yyyY.Yyyy.', '.yY.....Yy.'],
  home: ['.....r.....', '...rrrrr...', '..rrrrrrr..', '.rrrrrrrrr.', 'rRRRRRRRRRr', '..kkkkkkk..', '..kbbkcck..', '..kbbkcck..', '..kbbkkkk..'],
  heart: ['.rrr...rrr.', 'rrhrr.rrrrr', 'rhrrrrrrrrr', 'rrrrrrrrrrR', '.rrrrrrrrR.', '..rrrrrrR..', '...rrrrR...', '....rrR....', '.....R.....'],
  ball: ['...rrrrr...', '..rrrrrrr..', '.rrrrrrrrr.', '.hhhhhhhhh.', '.hhhhhhhhh.', '.rrrrrrrrR.', '.rrrrrrrRR.', '..rrrrRRR..', '...RRRRR...'],
  cookie: ['...ooooo...', '..obooooo..', '.ooooobooo.', '.ooboooobo.', '.ooooooooO.', '.obooobooO.', '.oooooooOO.', '..ooboOOO..', '...OOOOO...'],
});
const BUBBLE = Object.freeze({ wide: 23, tall: 23, high: 17, tail: 11 });
const [PAPER, EDGE] = ['#f4f7fd', '#93a5c6'];
/** What somebody says who has [id] to tell of, over their head: { wide, tall, foot, palette, rows }, its foot the tip that points at them. */
function said(id) {
  const { wide, tall, high, tail } = BUBBLE;
  const b = new Board(wide, tall);
  const round = (dx, c) => { b.box(1 + dx, dx, wide - 2 - 2 * dx, high + 2 - 2 * dx, c); b.box(dx, 1 + dx, wide - 2 * dx, high - 2 * dx, c); };
  round(0, EDGE);
  b.box(tail - 3, high + 1, 7, 2, EDGE); b.box(tail - 2, high + 3, 5, 1, EDGE); b.box(tail - 1, high + 4, 3, 1, EDGE); b.box(tail, high + 5, 1, 1, EDGE);
  round(1, PAPER);
  b.box(tail - 2, high, 5, 2, PAPER); b.box(tail - 1, high + 2, 3, 1, PAPER); b.box(tail, high + 3, 1, 1, PAPER);
  const rows = SIGNS[id];
  rows.forEach((row, y) => [...row].forEach((c, x) => { if (c !== '.') b.put(6 + x, 1 + Math.ceil((high - rows.length) / 2) + y, C[c]); }));
  return { wide, tall, foot: [tail, high + 5], ...b.pack() };
}

module.exports = { EVENING, STAYS_MS, EVERY, SITS, SIGNS, turnOf, comesOn, isEvening, mayCome, isThere, toldOf, didOn, huginnSheet, farSheet, lampSheet, said };
