'use strict';
/**
 * How the rooms behind the garden's doors are laid out: how large each look of them is, and where works go in it. art/ leaves those
 * places free, and rooms.js puts there what the family has made.
 *
 * A house begins small and cosy, is open to the garden once it has a few works, and like a palace after that.
 */

/** How wide a part of a room is; and in the rows everything here is counted in, the first one of the floor and the last one there is. */
const WIDE = 144;
const FLOOR = 196;
const TALL = 300;

/**
 * Each look: from how many works on, which row its ceiling begins in, how many rows of that stay at the top of a view, the first one
 * that has to be seen, and how many parts such a room has at least. The attic is under the roof of a palace.
 */
const LOOKS = Object.freeze({
  cosy: { from: 1, cut: 60, crown: 30, seen: 91, parts: 4 },
  bright: { from: 5, cut: 36, crown: 11, seen: 60, parts: 6 },
  grand: { from: 10, cut: 0, crown: 14, seen: 58, parts: 7 },
  attic: { cut: 46, crown: 14, seen: 62, parts: 5 },
});
/** Of what a house with so many works has the look. */
const lookOf = (many) => (many >= LOOKS.grand.from ? 'grand' : many >= LOOKS.bright.from ? 'bright' : 'cosy');

/** How wide a book is that shows its cover, and how high no book on a shelf is. */
const COVER = 14;
const HIGH = 18;
/** How thick a frame is in each look; how large a painting can be, the paper of a tune where its wall says nothing of that, and a card. */
const EDGE = { cosy: 3, bright: 2, grand: 4 };
const PAINTING = 24;
const PAPERS = { snack: [34, 16], meal: [44, 19], feast: [54, 22] };
const CARD = [17, 12];
/** What is under a painting, and under a tune: a small sign, and what it is played on. Each is so wide and so high. */
const UNDER = { 'art-museum': [9, 5], 'music-hall': [15, 7] };
/** The boards of a bookcase: [the column books begin at, the one they end before, the row they stand on]. */
const cases = (lefts, rows) => lefts.flatMap((x) => rows.map((y) => [x, x + 38, y]));
const PALACE = cases([6, 80], [113, 136, 171, 192]);

/**
 * For each house the parts of its room there are works in, by turns, and those there are after that. For each of the first: of books
 * the boards, or where they show their covers; of what hangs, the middle of it; of a tune how large its paper is, where that does
 * not follow what it is; of postcards the map, and where each of them goes.
 */
const WALLS = Object.freeze({
  cosy: {
    library: { works: { a: { covers: [[27, 144], [57, 144], [42, 119], [33, 168]] } }, more: ['b', 'c', 'd'] },
    'art-museum': { works: { a: { spots: [[72, 109], [27, 115], [117, 115], [72, 148]] } }, more: ['b', 'c', 'd'] },
    'music-hall': { works: { a: { spots: [[40, 113], [104, 113], [46, 146], [105, 146]] } }, more: ['b', 'c', 'd'] },
    'travel-museum': { works: { a: { map: [13, 97, 98, 62], pins: [[24, 106], [48, 128], [72, 104], [94, 130]] } }, more: ['b', 'c', 'd'] },
  },
  bright: {
    library: { works: { a: { boards: [[10, 98, 171], [10, 98, 192]] }, b: { boards: [[46, 134, 171], [46, 134, 192]] } }, more: ['c', 'd'] },
    'art-museum': { works: Object.fromEntries(['a', 'b'].map((k) => [k, { spots: [[26, 96], [26, 141], [72, 90], [72, 135], [118, 97], [118, 142]] }])), more: ['c', 'd'] },
    'music-hall': { works: Object.fromEntries(['a', 'b'].map((k) => [k, { spots: [[24, 103], [24, 136], [72, 99], [72, 132], [120, 103], [120, 136]], paper: [36, 17] }])), more: ['c', 'd'] },
    'travel-museum': { works: Object.fromEntries(['a', 'b'].map((k) => [k, { map: [60, 87, 74, 54], pins: [[71, 104], [89, 124], [106, 102], [123, 126]], line: [[60, 154], [80, 156], [100, 156], [119, 154]] }])), more: ['c', 'd'] },
  },
  grand: {
    library: { works: { a: { boards: PALACE }, b: { boards: PALACE }, c: { boards: PALACE } }, more: ['d', 'e'] },
    'art-museum': { works: Object.fromEntries(['a', 'b', 'c'].map((k) => [k, { spots: [[26, 98], [26, 144], [72, 92], [72, 138], [118, 99], [118, 145]] }])), more: ['d', 'e'] },
    'music-hall': { works: { a: { spots: [[72, 86], [72, 119]], paper: [54, 20] }, ...Object.fromEntries(['b', 'c'].map((k) => [k, { spots: [[38, 82], [38, 117], [38, 152], [106, 82], [106, 117], [106, 152]] }])) }, more: ['d', 'e'] },
    'travel-museum': { works: Object.fromEntries(['a', 'b', 'c'].map((k) => [k, { map: [13, 75, 118, 78], pins: [[30, 88], [34, 125], [70, 94], [76, 131], [112, 86], [108, 123]] }])), more: ['d', 'e'] },
  },
});
const HOUSES = Object.freeze(Object.keys(WALLS.cosy));
/** The largest each work can be on such a wall, and where that is: [the first column, the first row, the first column after it, the first row after it]. */
function largest(look, house, { covers = [], boards = [], spots = [], paper, map, line = [] }) {
  const edge = EDGE[look];
  const [wide, tall] = house === 'music-hall' ? paper || PAPERS.feast : [PAINTING, PAINTING];
  return [
    ...covers.map(([x, y]) => [x - COVER / 2, y - HIGH + 1, x + COVER / 2, y + 1]), ...boards.map(([from, to, y]) => [from, y - HIGH + 1, to, y + 1]),
    ...spots.flatMap(([x, y]) => { const [under, foot] = [UNDER[house], y + Math.ceil(tall / 2) + edge]; return [[x - wide / 2 - edge, y - Math.ceil(tall / 2) - edge, x + wide / 2 + edge, foot], [x - (under[0] >> 1), foot, x + (under[0] >> 1) + 1, foot + under[1]]]; }),
    ...(map ? [[map[0] - edge, map[1] - edge, map[0] + map[2] + edge, map[1] + map[3] + edge]] : []), ...line.map(([x, y]) => [x, y - 2, x + CARD[0], y + CARD[1]]),
  ];
}
/** The middle of a ladder in its part. */
const LADDER = 46;

/**
 * Where it stays when it is away from home: each is one room of three parts, with these rows, as a look of the houses' rooms has.
 * In [bed] there is the part its bed is in, and where its chin is as it sleeps there; that takes the box [lies]. What it finds out
 * there goes on the shelf, each thing with its foot in the next one of [finds]: the part, the column and the row. [toy] is what
 * there is to play with, and [fire] where one burns.
 */
const CAMP = Object.freeze({ cut: 60, crown: 20, seen: 84, parts: ['a', 'b', 'c'] });
/** No find is wider or higher than this, with one row of it below its foot. */
const FIND = [18, 18];
const ON_BOARDS = [121, 149].flatMap((y) => [17, 36, 55, 74].map((x) => [2, x, y]));
const SHELTERS = Object.freeze({
  tent: { bed: [0, 36, 204], lies: [8, 178, 88, 44], finds: ON_BOARDS, toy: { id: 'guitar', part: 2, box: [95, 135, 26, 76] } },
  cabin: { bed: [0, 38, 170], lies: [6, 146, 84, 64], finds: ON_BOARDS, toy: { id: 'game', part: 1, box: [103, 179, 39, 32] }, fire: [1, 72, FLOOR - 5] },
  hut: { bed: [0, 50, 162], lies: [8, 128, 84, 52], finds: ON_BOARDS, toy: { id: 'kite', part: 2, box: [87, 92, 32, 78] } },
});
/** What it has with it while it does one of those out there, and so is not in its room: the shelter, the part of that, and what it is. */
const TAKEN = Object.freeze({ guitar: ['tent', 2, 'guitar'], kite: ['hut', 2, 'kite'], surf: ['hut', 2, 'surfboard'], ski: ['cabin', 2, 'skis'] });

module.exports = { WIDE, FLOOR, TALL, LOOKS, lookOf, COVER, HIGH, EDGE, PAPERS, CARD, WALLS, HOUSES, LADDER, CAMP, FIND, SHELTERS, TAKEN, largest };
