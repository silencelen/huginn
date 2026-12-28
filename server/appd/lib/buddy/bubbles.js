'use strict';
/**
 * The small pictures in the bubbles an app has round the buddy: one for each thing one can do with it. Most of them are there
 * already, as something on its mind (thoughts.js), as one of its clothes (clothes.js) or as its ball (toys.js). The others are
 * drawn here, some of them only because the one there is too large for something round. All of them come in one answer, by
 * their names, and without anything empty round them. They look the same by day and by night: a bubble is not lit by the sun.
 */

const crypto = require('node:crypto');
const { THOUGHTS, thought } = require('./thoughts');
const { hangingSheet } = require('./clothes');
const { ballSheet } = require('./toys');
const { WARDROBE } = require('./state');

/** The colours of those that are drawn here, by their letters. */
const INK = Object.freeze({
  k: '#39405a', w: '#ffffff', s: '#dfe3f2', g: '#8e97b8', l: '#e8ecf6', b: '#3f78ba', c: '#a6daf2', d: '#6f79a3',
  r: '#e2544c', p: '#ff9db3', o: '#c4472c', y: '#ffe27a', a: '#e8a93a', n: '#8a5a22', m: '#6b3f1f', t: '#f6e6b8', e: '#dcc48a',
  f: '#6f9a55', h: '#3f7a45', u: '#fff4bd', i: '#fffaf0', x: '#f1e8d6', v: '#bfb196', z: '#d2486a', j: '#45ab93',
});

const OWN = Object.freeze({
  camera: ['....kkkkk......', '....kgggk......', 'kkkkkkkkkkkkkkk', 'kggggwwwwwggrgk', 'kgggwwbbbwwgggk', 'kgggwbbcbbwgggk', 'kgggwbbbbbwgggk', 'kgggwwbbbwwgggk', 'kggggwwwwwggggk', 'kkkkkkkkkkkkkkk'],
  map: ['tttt.....tttt', 'tttteeeeetttt', 'ttfteeeeetttt', 'tfffeeoeotttt', 'ttfteeeoetttt', 'tttteeoeotttt', 'tttteoeeettft', 'tooteoeeettft', 'tttooeeeetttt', 'tttteeeeetttt', 'tttt.....tttt'],
  picture: ['nnnnnnnnnnnnnnnnn', 'naaaaaaaaaaaaaaan', 'nacccccccccccccan', 'nacccccccccyyccan', 'nacccccccccyyccan', 'nacccccccccccccan', 'nacchhhccccccccan', 'nachhhhhccfffffan', 'nafhhhhhfffffffan', 'nafffffffffffffan', 'nafffffffffffffan', 'naaaaaaaaaaaaaaan', 'nnnnnnnnnnnnnnnnn'],
  dots: ['.kk...kk...kk.', 'kwwk.kwwk.kwwk', 'kwsk.kwsk.kwsk', '.kk...kk...kk.'],
  back: ['....kk.....', '...kwk.....', '..kwwkkkkkk', '.kwwwwwwwwk', 'kwwwwwwwwwk', '.ksswwwwwsk', '..kswkkkkkk', '...ksk.....', '....kk.....'],
  next: ['.....kk....', '.....kwk...', 'kkkkkkwwk..', 'kwwwwwwwwk.', 'kwwwwwwwwwk', 'kswwwwwssk.', 'kkkkkkwsk..', '.....ksk...', '.....kk....'],
  away: ['.kk.....kk.', 'kwwk...kwwk', 'kwwwk.kwwwk', '.kwwwkwwwk.', '..kwwwwwk..', '...kwwwk...', '..kwwwwwk..', '.kwwwkwwwk.', 'kwwwk.kwwwk', 'kssk...kssk', '.kk.....kk.'],
  hand: ['....kk.......', '...kwwk......', '...kwwk......', '...kwwkkk....', '...kwwkwwkkk.', '.kkkwwkwwkwwk', 'kwwkwwwwwwwwk', 'kwwwwwwwwwwwk', '.kwwwwwwwwwwk', '..kwwwwwwwwsk', '..kkwwwwwwsk.', '...kkkkkkkk..'],
  finger: ['...kkkkkkk......', '..kwwwwwwwkkkkk.', '.kwwwwwwwwwwwwwk', 'kwwwwwwwkkkkkkk.', 'kwwwwwwwwwk.....', 'kwwwwwwwkk......', 'kswwwwwwwwk.....', '.ksswwwwkk......', '..kkkkkkk.......'],
  letter: ['kkkkkkkkkkkkkkkkk', 'kwkwwwwwwwwwwwkwk', 'kwwkwwwwwwwwwkwwk', 'kwwwkwwwwwwwkwwwk', 'kwwwwkwwwwwkwwwwk', 'kwwwwwkrrrkwwwwwk', 'kwwwwkwrrrwkwwwwk', 'kwwwkwwwrwwwkwwwk', 'kwwkwwwwwwwwwkwwk', 'kwksssssssssssswk', 'kkkkkkkkkkkkkkkkk'],
  postcard: ['kkkkkkkkkkkkkkkkkkk', 'kwwwwwwwwwwwwwwwwwk', 'kwccccccccwwwwrrrwk', 'kwccyyccccwwwwrrrwk', 'kwccyyccccwwwwrrrwk', 'kwccccccccwwwwwwwwk', 'kwccccfcccwdddddddk', 'kwccfffffcwwwwwwwwk', 'kwffffffffwdddddwwk', 'kwffffffffwwwwwwwwk', 'kwbbbbbbbbwddddddwk', 'kwwwwwwwwwwwwwwwwwk', 'kkkkkkkkkkkkkkkkkkk'],
  page: ['kkkkkkkkkk...', 'kwwwwwwwwkk..', 'kwddddddwkwk.', 'kwwwwwwwwkkkk', 'kwdddddddwwwk', 'kwwwwwwwwwwwk', 'kwdddddddddwk', 'kwwwwwwwwwwwk', 'kwdddddddddwk', 'kwwwwwwwwwwwk', 'kwdddddddwwwk', 'kwwwwwwwwwwwk', 'kwddddddwwwwk', 'kwwwwwwwwwwwk', 'kkkkkkkkkkkkk'],
  birth: ['kkkkkkkkkkkkkkk', 'kiiiiiiiiiiiiik', 'kiaiiaaaaaiiaik', 'kiiiiiiiiiiiiik', 'kiidddddddddiik', 'kiiiiiiiiiiiiik', 'kiiidddddddiiik', 'kiiiiiiiiiiiiik', 'kiiiiiiiiirrrik', 'kiiiiiiiirrprrk', 'kiaiiiiiirrrrrk', 'kkkkkkkkkkrrrkk', '.........rr.rr.', '.........r...r.'],
  listen: ['hh.........', 'hffh.......', 'hffffh.....', 'hffffffh...', 'hffffffffh.', 'hfffffffffh', 'hffffffffh.', 'hffffffh...', 'hffffh.....', 'hffh.......', 'hh.........'],
  stop: ['ooooooooo', 'orrrrrrro', 'orrrrrrro', 'orrrrrrro', 'orrrrrrro', 'orrrrrrro', 'orrrrrrro', 'orrrrrrro', 'ooooooooo'],
  save: ['.....bbb.....', '.....bbb.....', '.....bbb.....', '..bbbbbbbbb..', '...bbbbbbb...', '....bbbbb....', '.....bbb.....', '......b......', 'k...........k', 'kk.........kk', 'kkkkkkkkkkkkk', '.kkkkkkkkkkk.'],
  share: ['......b......', '.....bbb.....', '....bbbbb....', '...bbbbbbb...', '.....bbb.....', '.....bbb.....', 'kkkk.bbb.kkkk', 'k....bbb....k', 'k...........k', 'k...........k', 'k...........k', 'kkkkkkkkkkkkk'],
  hush: ['..kkkkkkkkkkkkk..', '.kwwwwwwwwwwwwwk.', 'kwwwwwwwwwwwwwwwk', 'kwwbbbbwwwwwwwwwk', 'kwwwwbwwwbbbwwwwk', 'kwwwbwwwwwbwwwwwk', 'kwwbbbbwwbbbwwwwk', 'kwwwwwwwwwwwwwwwk', '.kwwwwwwwwwwwwwk.', '..kkkkwwwkkkkkk..', '.....kwwk........', '.....kwk.........', '.....kk..........'],
  talk: ['..kkkkkkkkkkkkk..', '.kwwwwwwwwwwwwwk.', 'kwwwwwwwwwwwwwwwk', 'kwwwwwwwwwwwwwwwk', 'kwwbbwwwbbwwwbbwk', 'kwwbbwwwbbwwwbbwk', 'kwwwwwwwwwwwwwwwk', 'kwwwwwwwwwwwwwwwk', '.kwwwwwwwwwwwwwk.', '..kkkkwwwkkkkkk..', '.....kwwk........', '.....kwk.........', '.....kk..........'],
  idea: ['....aaaaa....', '..aayyyyyaa..', '.ayyuuyyyyya.', '.ayuuyyyyyya.', 'ayyuyyyyyyyya', 'ayyyyyyyyyyya', 'ayyyyyyyyyyya', '.ayyyayayyya.', '.ayyyyayyyya.', '..ayyyayyya..', '...ayyayya...', '...kkkkkkk...', '...kgglggk...', '...kkkkkkk...', '....kgggk....', '.....kkk.....'],
  hanger: ['........kkk........', '.......kk.kk.......', '..........kk.......', '.........kk........', '.........k.........', '.......nnnnn.......', '.....nnaaaaann.....', '...nnaaan.naaann...', '.nnaaan.....naaann.', 'naaan.........naaan', 'naaaaaaaaaaaaaaaaan', 'nnnnnnnnnnnnnnnnnnn'],
  line: ['m.................m', 'mk...............km', 'm.kkkk.......kkkk.m', 'm...akkkkkkkkka...m', 'm.rrarrr..ccaccc..m', 'm.rrrrrr..cbcbcb..m', 'mrrrrrrrr.cccccc..m', 'mrrwrrwrr.bcbcbc..m', 'm..rrrr...cccccc..m', 'm..rrrr...cbcbcb..m', 'm..rrrr...cccccc..m', 'm.................m', 'm.................m'],
  fire: ['.......r........', '......rr....kkkk', '......rar..kwwwk', '..r..raar..kwwsk', '..rr.raaarmkkkk.', '..rarraaarm.....', '..raaraayam.....', '.raaaayyaar.....', '.raayyyuyar.....', '.rayyuuuyar.....', '.raayuuyyar.....', '..raayyyar......', '.nnnraarnnnn....', 'nmmnnnnnnmmn....', '.nnnnmmnnnn.....'],
  stones: ['..........kkkk...', '.........kgggdk..', '..kkk....kddddk..', '.kggdk....kkkk...', '.kdddk...........', '..kkk............', '.................', '...bbbb....bbb...', '..b....bbbb...bb.', 'bb..............b', '....cccc...cccc..', '..cc....ccc....cc'],
  chest: ['..kkkkkkkkkkkkk..', '.knaaannnnnaaank.', 'knnaaannnnnaaannk', 'knnaaannnnnaaannk', 'kkkkkkkaaakkkkkkk', 'kmmaaammkmmaaammk', 'kmmaaamaaamaaammk', 'kmmaaammmmmaaammk', 'kmmaaammmmmaaammk', 'kmmaaammmmmaaammk', 'kkkkkkkkkkkkkkkkk'],
  painting: ['kkkkkkkkkkkkkkkkk', 'kyyyyyyyyyyyyyyyk', 'kyaaaaaaaaaaaaayk', 'kyacccccccccccayk', 'kyacccrrcrrcccayk', 'kyaccrrrrrrrccayk', 'kyaccrrryrrrccayk', 'kyaccrryyyrrccayk', 'kyaccrrryrrrccayk', 'kyaccrrrrrrrccayk', 'kyacccrrhrrcccayk', 'kyacchcchcchccayk', 'kyacchhchchhccayk', 'kyaccchhhhhcccayk', 'kyafffffhfffffayk', 'kyaaaaaaaaaaaaayk', 'kyyyyyyyyyyyyyyyk', 'knnnnnnnnnnnnnnnk', 'kkkkkkkkkkkkkkkkk'],
  book: ['..k..............k..', '.kiikk........kkxxk.', '.kiiiikkk..kkkxxxxk.', 'kriiiiiiikkxxxxxxxrk', 'kriivvvviixxvvvvxxrk', 'kriiiiiiivxxxxxxxxrk', 'kriivvvvivxxvvvvxxrk', 'kriiiiiiivxxxxxxxxrk', 'kriivvvvivxxvvvvxxrk', 'kriiiiiiivxxxxxxxxrk', 'kriiiiiiivxxxxxxxxrk', 'krrriiiiivxxxxxxrrrk', 'krrrrrriivxxxrrrrrrk', '.kkrrrrrrrrrrrrrrkk.', '...kkkkrrrrrrkkkk...', '.......kkkkkk.......'],
  story: ['.kkkkkkkkkkkk.', 'kbbcbbbbbbbbbk', 'kbbcbbbbbbbbbk', 'kbbcbbyybyybbk', 'kbbcbyyyyyyybk', 'kbbcbyyyyyyybk', 'kbbcbbyyyyybbk', 'kbbcbbbyyybbbk', 'kbbcbbbbybbbbk', 'kbbcbbbbbbbbbk', 'kbbcbbbbbbbbbk', 'kbbkkkkkkkkkkk', 'kbkiiiiiiiiiik', 'kbkxxxxxxxxxxk', 'kbbkkkkkkkkkkk', '.kbbbbbbbbbbbk', '..kkkkkkkkkkk.'],
  tune: ['.....kkkkkkkkkkkk.', '.....kzzzzzzzzzzzk', '.....kzzzzzzzzzzzk', '.....kzzzzzzzzzzzk', '.....kzzkkkkkkkzzk', '.....kzzk.....kzzk', '.....kzzk.....kzzk', '.....kzzk.....kzzk', '.....kzzk.....kzzk', '.....kzzk...kkkzzk', '.....kzzk..kzzzzzk', '..kkkkzzk.kzppzzzk', '.kzzzzzzk.kzzzzzzk', 'kzppzzzzk.kzzzzzk.', 'kzzzzzzzk..kzzzk..', 'kzzzzzzk....kkk...', '.kzzzzk...........', '..kkkk............'],
  cake: ['.........kk........', '........kffk.......', '.......kkkk........', '......krrrrk.......', '......krpprk.......', '......krrrrk.......', '.kkkkkkrrrrkkkkkkk.', 'kwwwwwwwwwwwwwwwwwk', 'kwwwwwwwwwwwwwwwwwk', 'ktttwwttttwwwttwwtk', 'ktttwwttttttwwttttk', 'ktttttttttttttttttk', 'kpppppppppppppppppk', 'kpppppppppppppppppk', 'ktttttttttttttttttk', 'ktttttttttttttttttk', 'keeeeeeeeeeeeeeeeek', '.kkkkkkkkkkkkkkkkk.'],
  kite: ['.........k.......', '........kjk......', '.......kjjak.....', '......kjjjaak....', '.....kjjjjaaak...', '....kjjjjjaaaak..', '...kjjjjjjaaaaak.', '..krrrrrrrjjjjjjk', '...krrrrrrjjjjjk.', '....krrrrrjjjjk..', '.....krrrrjjjk...', '......krrrjjk....', '.......krrjk.....', '........krk......', '...kk...kk.......', '..krrk.knk.......', '..krkkknk........', '...kknnkk........', '.kkak............', '.kak.............', '..k..............'],
  gear: ['.......kkk.......', '......ksssk......', '...kk.ksssk.kk...', '..ksskkssskkssk..', '..kgsssssssssgk..', '...ksssssssssk...', '.kkksssgggssskkk.', 'ksssssskkksssssgk', 'kssssssk.kssssggk', 'kgggssskkksssgggk', '.kkkssssssssgkkk.', '...ksssssssggk...', '..kssggsssggggk..', '..kggkkssgkkggk..', '...kk.ksggk.kk...', '......kgggk......', '.......kkk.......'],
});

/** What is on a board or in rows of colours, as a picture without anything empty round it. */
function trimmed(at, wide, tall) {
  const cells = Array.from({ length: tall }, (_, y) => Array.from({ length: wide }, (_, x) => at(x, y) || null));
  const rows = cells.flatMap((row, y) => (row.some(Boolean) ? [y] : []));
  const columns = cells[0].flatMap((_, x) => (cells.some((row) => row[x]) ? [x] : []));
  const [top, left, right] = [rows[0], columns[0], columns.at(-1)];
  const letters = new Map();
  /** Nothing that is written another way in JSON, and not the full stop. */
  const letterOf = (c) => { if (!letters.has(c)) { const n = letters.size + 35; letters.set(c, String.fromCharCode(n + (n > 45) + (n > 90))); } return letters.get(c); };
  const out = cells.slice(top, rows.at(-1) + 1).map((row) => row.slice(left, right + 1).map((c) => (c ? letterOf(c) : '.')).join(''));
  return { wide: right - left + 1, tall: out.length, palette: Object.fromEntries([...letters].map(([c, k]) => [k, c])), rows: out };
}
const ofBoard = (b) => trimmed((x, y) => b.cells[y * b.wide + x], b.wide, b.tall);
const ofSheet = (s) => { const [frame] = s.frames; return trimmed((x, y) => s.palette[frame[y][x]], frame[0].length, frame.length); };

/** What goes with a bubble that says none of the above, by the thought it is. */
const THOUGHT = Object.freeze(['moon', 'star', 'flower', 'tree', 'home', 'egg', 'heart', 'soup', 'cookie']);

let all = null;
/** All of them by their names, and a key that says which these are. */
function bubbleSheet() {
  if (all) return all;
  const pictures = {
    ...Object.fromEntries(Object.entries(OWN).map(([id, rows]) => [id, trimmed((x, y) => INK[rows[y][x]], rows[0].length, rows.length)])),
    ...Object.fromEntries(THOUGHT.filter((id) => Object.hasOwn(THOUGHTS, id)).map((id) => [id, ofBoard(thought(id))])),
    ...Object.fromEntries(WARDROBE.map(({ id }) => [`wear ${id}`, ofSheet(hangingSheet(id, 0, { night: false }))])),
    ball: ofSheet(ballSheet(false)),
  };
  all = Object.freeze({ key: crypto.createHash('sha1').update(JSON.stringify(pictures)).digest('hex').slice(0, 16), pictures });
  return all;
}

module.exports = { bubbleSheet };
