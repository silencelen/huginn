'use strict';
/**
 * A PDF, written by hand: pages with words, boxes of one colour and pictures on them, and nothing else.
 *
 * Its letters are those that every reader of PDFs brings itself, so that none have to go along: Times, upright and slanted, and
 * Symbol and Zapf Dingbats for Greek and for signs. That is all Western Europe writes with. A letter with a mark that is not among
 * them is put together from both; one they do not have is written with the nearest they have, by its sound or by its look; and
 * where there is nothing near, three dots stand for the words that are left out. Whatever a word is drawn with, it is found and
 * copied as it was written (ActualText).
 *
 * A picture is an image, but each of its pixels is many of that: a reader that smooths what it enlarges does so along their edges only.
 * One that is on many pages is in the file once.
 */

const zlib = require('node:zlib');
const { promisify } = require('node:util');

const deflate = promisify(zlib.deflate);

// ---- letters -------------------------------------------------------------------------------------------------------------

/** What a page calls its letters: upright, slanted, and those with Greek and with signs. */
const FACES = Object.freeze({ R: 'Times-Roman', I: 'Times-Italic', S: 'Symbol', Z: 'ZapfDingbats' });

/** Which letter each code from 128 to 159 stands for in a page's words; the others are those of Latin-1. */
const WINDOWS = '€\0‚ƒ„…†‡ˆ‰Š‹Œ\0Ž\0\0‘’“”•–—˜™š›œ\0žŸ';
/** What Times has besides, under the first codes: what that is called there, and what is written with it. A mark stands by itself in all of these. */
const MORE = ['Lslash Ł', 'lslash ł', 'dotlessi ı', 'breve ˘', 'dotaccent ˙', 'ring ˚', 'hungarumlaut ˝', 'ogonek ˛', 'caron ˇ', 'fraction ⁄'].map((m) => m.split(' '));
const CODES = new Map([
  ...Array.from({ length: 95 }, (_, i) => [String.fromCharCode(32 + i), 32 + i]), ...[...WINDOWS].map((c, i) => [c, 128 + i]).filter(([c]) => c !== '\0'),
  ...Array.from({ length: 96 }, (_, i) => [String.fromCharCode(160 + i), 160 + i]).filter(([c]) => c !== '\u00ad'), ...MORE.map(([, c], i) => [c, 1 + i]),
]);

/** How wide the letters are, in thousandths of their size: those of the codes from 32 on, and before them the ten of [MORE]. */
const widths = (more, all) => { const by = all.trim().split(/\s+/).map(Number); return (code) => (code < 32 ? more[code - 1] : by[code - 32]); };
const WIDE = {
  R: widths([611, 278, 278, 333, 333, 333, 333, 333, 333, 167], `
    250 333 408 500 500 833 778 180 333 333 500 564 250 333 250 278 500 500 500 500 500 500 500 500 500 500 278 278 564 564 564 444
    921 722 667 667 722 611 556 722 722 333 389 722 611 889 722 722 556 722 667 556 611 722 722 944 722 722 611 333 278 333 469 500
    333 444 500 444 500 444 333 500 500 278 278 500 278 778 500 500 500 500 333 389 278 500 500 722 500 500 444 480 200 480 541 0
    500 0 333 500 444 1000 500 500 333 1000 556 333 889 0 611 0 0 333 333 444 444 350 500 1000 333 980 389 333 722 0 444 722
    250 333 500 500 500 500 200 500 333 760 276 500 564 333 760 333 400 564 300 300 333 500 453 250 333 300 310 500 750 750 750 444
    722 722 722 722 722 722 889 667 611 611 611 611 333 333 333 333 722 722 722 722 722 722 722 564 722 722 722 722 722 722 556 500
    444 444 444 444 444 444 667 444 444 444 444 444 278 278 278 278 500 500 500 500 500 500 500 564 500 500 500 500 500 500 500 500`),
  I: widths([556, 278, 278, 333, 333, 333, 333, 333, 333, 167], `
    250 333 420 500 500 833 778 214 333 333 500 675 250 333 250 278 500 500 500 500 500 500 500 500 500 500 333 333 675 675 675 500
    920 611 611 667 722 611 611 722 722 333 444 667 556 833 667 722 611 722 611 500 556 722 611 833 611 556 556 389 278 389 422 500
    333 500 500 444 500 444 278 500 500 278 278 444 278 722 500 500 500 500 389 389 278 500 444 667 444 444 389 400 275 400 541 0
    500 0 333 500 556 889 500 500 333 1000 500 333 944 0 556 0 0 333 333 556 556 350 500 889 333 980 389 333 667 0 389 556
    250 389 500 500 500 500 275 500 333 760 276 500 675 333 760 333 400 675 300 300 333 500 523 250 333 300 310 500 750 750 750 500
    611 611 611 611 611 611 889 667 611 611 611 611 333 333 333 333 722 667 722 722 722 722 722 675 722 722 722 722 722 556 611 500
    500 500 500 500 500 500 667 444 444 444 444 444 278 278 278 278 500 500 500 500 500 500 500 675 500 500 500 500 500 444 500 444`),
};

/** One stroke for each code in each face, the same for all who are written with it: { face, code, wide, over }. */
const PLAIN = Object.fromEntries(Object.keys(WIDE).map((face) => [face, Array.from({ length: 256 }, (_, code) => ({ face, code, wide: WIDE[face](code) || 0, over: [] }))]));

/** Greek, as Symbol has it: under the codes of these letters, and so wide. */
const GREEK = Object.freeze({
  'ΑΒΧΔΕΦΓΗΙϑΚΛΜΝΟΠΘΡΣΤΥςΩΞΨΖ': [65, [722, 667, 722, 612, 611, 763, 603, 722, 333, 631, 722, 686, 889, 722, 722, 768, 741, 556, 592, 611, 690, 439, 768, 645, 795, 611]],
  'αβχδεφγηιϕκλμνοπθρστυϖωξψζ': [97, [631, 549, 549, 494, 439, 521, 411, 603, 329, 603, 549, 549, 576, 521, 549, 549, 521, 549, 603, 439, 576, 713, 686, 493, 686, 494]],
});
/** Signs, each with its code in one of those faces, and how wide it is there. */
const signs = (face, all) => all.split(', ').map((s) => { const [c, code, wide] = s.split(' '); return [c, [face, Number(code), Number(wide)]]; });
const SIGNS = new Map([
  ...Object.entries(GREEK).flatMap(([all, [from, wide]]) => [...all].map((c, i) => [c, ['S', from + i, wide[i]]])),
  ...signs('S', '♣ 167 753, ♦ 168 753, ♥ 169 753, ♠ 170 753, ↔ 171 1042, ← 172 987, ↑ 173 603, → 174 987, ↓ 175 603, ⇒ 222 987, ⇔ 219 1042, ≤ 163 549, ≥ 179 549, ∞ 165 713, ≠ 185 549, ≈ 187 549, √ 214 549, ∑ 229 713, ∂ 182 494, − 45 549'),
  ...signs('Z', '★ 72 816, ✩ 73 823, ✓ 51 755, ✔ 52 846, ✗ 55 571, ✘ 56 677, ✿ 95 826, ❀ 96 815, ❄ 100 687, ● 108 791, ■ 110 761, ▲ 115 892, ▼ 116 892, ◆ 117 788'),
]);

/** The marks a letter can have: the one of [MORE] or of the others that is put over it, or under it. */
const ABOVE = new Map([['\u0300', '`'], ['\u0301', '´'], ['\u0302', 'ˆ'], ['\u0303', '˜'], ['\u0304', '¯'], ['\u0306', '˘'], ['\u0307', '˙'], ['\u0308', '¨'], ['\u030a', '˚'], ['\u030b', '˝'], ['\u030c', 'ˇ']]);
const BELOW = new Map([['\u0326', '¸'], ['\u0327', '¸'], ['\u0328', '˛']]);
/** So many of them one letter has at most: nobody writes more, and they would go up through the lines above. */
const MARKS_MOST = 4;
/** So much further up a mark is over a letter that is tall, and the second one of two. */
const TALL_BY = 212;
const NEXT_BY = 150;
/** What leans, leans by so much as it goes up. */
const LEANS = 0.28;

/** What is written with others: letters of the Latin alphabet by their look, those of the Cyrillic by their sound, and marks. */
const NEAR = new Map([
  ...'đd Đ\u00d0 ħh ĦH ŧt ŦT ŋn ŊN ĸk ſs əe ƏE ɛe ɔo ‐- ‑- ‒– ―— ʼ’ ʹ’ ʻ‘ ′\' ″" ‛‘ ‟“ ∕/ ◦• ‣• ∙· ⋅· ☆✩ ♡♥ ❤♥ ♪✿ ♫✿ ☑✓ ✅✓ ❌✗ ⭐★ 🌟★ ✨★ 💫★ ☃❄ ⛄❄'.split(' ').map((p) => { const [c, ...as] = p; return [c, as.join('')]; }),
  ['ẞ', 'SS'],
  ...'а a б b в v г g д d е e ж zh з z и i й y к k л l м m н n о o п p р r с s т t у u ф f х kh ц ts ч ch ш sh щ shch ъ ’ ы y ь ’ э e ю yu я ya і i ї yi є ye ґ g ў w ђ dj ј j љ lj њ nj ћ c џ dz ѕ dz ә a ғ g қ k ң n ө o ұ u ү u һ h'
    .split(' ').flatMap((c, i, all) => (i % 2 ? [] : [[c, all[i + 1]], [c.toUpperCase(), all[i + 1][0].toUpperCase() + all[i + 1].slice(1)]])),
]);
/** Where nothing is near: hearts are hearts, any other picture is a flower, and what remains are three dots. */
const HEART = /^[\u{1f493}-\u{1f49f}\u{1f5a4}\u{1f90d}\u{1f90e}\u{1f9e1}\u{1fa75}-\u{1fa77}]/u;
const PICTURE = /^(?:\p{Extended_Pictographic}|\p{RI})/u;
const DOTS = '…';

/** One letter with its marks, or one picture, whatever that is made of. */
const ONE = /\p{RI}{2}|\p{Extended_Pictographic}(?:[\u{1f3fb}-\u{1f3ff}\ufe0f]|\u200d\p{Extended_Pictographic})*|\P{M}\p{M}*|\p{M}+/gsu;
const isTall = (c) => /[\p{Lu}bdfhklt]/u.test(c);

/** What [c], a letter with its marks or a sign, is written with in [face]: its strokes, each { face, code, wide, over }, or null for what is left out. */
function strokes(as, face) {
  const c = as.replace(/\ufe0f/g, '');
  if (CODES.has(c)) return [PLAIN[face][CODES.get(c)]];
  if (SIGNS.has(c)) { const [other, at, wide] = SIGNS.get(c); return [{ face: other, code: at, wide, over: [] }]; }
  if (NEAR.has(c)) return spelt(NEAR.get(c), face);
  // What nobody can see is nothing at all.
  if (/^[\p{C}\p{M}]/u.test(c)) return [];
  const [first, ...marks] = c.normalize('NFD');
  if (marks.length) return marked(strokes(first, face), marks, first, face);
  const plain = c.normalize('NFKD');
  if (plain !== c) return spelt(plain, face);
  if (HEART.test(c)) return strokes('♥', face);
  return PICTURE.test(c) ? strokes('✿', face) : null;
}
/** All of [text] that way. */
function spelt(text, face) {
  const all = [...text.match(ONE)].map((c) => strokes(c, face));
  return all.includes(null) ? null : all.flat();
}
/** The letter [first] with these marks, on the last of its strokes. One that has a dot of its own loses that under them. */
function marked(all, marks, first, face) {
  if (!all || !all.length) return all;
  const last = { ...all.at(-1) };
  const letter = last.face === face ? String.fromCharCode(last.code) : first;
  if (letter === 'i' && marks.some((m) => ABOVE.has(m))) last.code = CODES.get('ı');
  // A small hook at the side of such a letter: there is no room for it above.
  if ('dtlL'.includes(letter) && marks[0] === '\u030c') return [...all.slice(0, -1), last, { face, code: CODES.get('’'), wide: 180, over: [] }];
  let up = isTall(letter) ? TALL_BY : 0;
  for (const m of marks.filter((it) => ABOVE.has(it) || BELOW.has(it)).slice(0, MARKS_MOST)) {
    const mark = CODES.get(ABOVE.get(m) || BELOW.get(m));
    const room = last.wide - WIDE[face](mark);
    if (BELOW.has(m)) last.over = [...last.over, { code: mark, at: m === '\u0328' ? room + 40 : room / 2, up: 0 }];
    else { last.over = [...last.over, { code: mark, at: room / 2 + (face === 'I' ? up * LEANS : 0), up }]; up += NEXT_BY; }
  }
  return [...all.slice(0, -1), last];
}

/** What most words are made of: letters that are there as they are, one by one. */
const COMMON = /^[!-~\u00a1-\u00ac\u00ae-\u00ff‘’“”„–—…]*$/;
/** One [word] in [face]; [known] is what has been found out for others already. */
function wordOf(word, face, glued, known) {
  const it = { strokes: [], wide: 0, says: null, glued, left: false };
  if (COMMON.test(word)) for (const c of word) it.strokes.push(PLAIN[face][CODES.get(c)]);
  else {
    // However many letters nobody can read here follow one another, they are left out once.
    let [out, some, was] = [false, false, false];
    for (const c of word.match(ONE)) {
      if (!known.has(c)) known.set(c, strokes(c, face));
      const is = known.get(c);
      if (!is || is.length !== 1 || is[0].over.length || !CODES.has(c)) it.says = word;
      if (is) it.strokes.push(...is); else if (!was) it.strokes.push(...strokes(DOTS, face));
      was = !is;
      if (was) out = true; else if (!/^[\p{P}\p{C}\p{M}]/u.test(c)) some = true;
    }
    // And so is the whole word, with its full stop, where nothing else is in it.
    if (out && !some) { it.strokes = strokes(DOTS, face); it.left = true; }
  }
  for (const s of it.strokes) it.wide += s.wide;
  return it;
}
/**
 * [text] in [face], word by word: { strokes, wide, says, glued }. `wide` is in thousandths of its size, `says` what is written there where
 * its strokes alone would not say so, and `glued` that there is no room before it: a line may end between the two all the same.
 */
function wordsOf(text, face = 'R') {
  const known = new Map();
  const words = [];
  for (const part of text.normalize('NFC').split(/[^\S\u00a0]+/)) {
    const pieces = /[\p{Pd}/]/u.test(part) ? part.split(/(?<=[^\s\p{Pd}/][\p{Pd}/]+)(?=[^\s\p{Pd}/])/u) : [part];
    pieces.forEach((piece, i) => {
      if (!piece) return;
      const it = wordOf(piece, face, i > 0, known);
      const was = words.at(-1);
      if (was && was.left && it.left) was.says += (it.glued ? '' : ' ') + piece; else words.push(it);
    });
  }
  return words;
}

/** [word] in pieces no wider than [most], where it is wider than that. */
function broken(word, most) {
  if (word.wide <= most) return [word];
  const pieces = [];
  for (const s of word.strokes) {
    const last = pieces.at(-1);
    if (!last || last.wide + s.wide > most) pieces.push({ strokes: [s], wide: s.wide, says: word.says && '', glued: pieces.length > 0 || word.glued, left: false });
    else { last.strokes.push(s); last.wide += s.wide; }
  }
  // All of it is said once, with its first piece.
  if (word.says) pieces[0].says = word.says;
  return pieces;
}

// ---- lines ---------------------------------------------------------------------------------------------------------------

/**
 * Where to cut [n] things that follow one another, so that all the pieces together cost the least: [[from, to], …]. [cost](from, to) is what
 * one piece costs, or null for one that is too long, as every longer one that ends there is then. One thing alone never is.
 */
function cuts(n, cost) {
  const best = [0];
  const start = [0];
  for (let to = 1; to <= n; to++) {
    best[to] = Infinity;
    for (let from = to - 1; from >= 0; from--) {
      const c = cost(from, to);
      if (c === null) break;
      if (best[from] + c < best[to]) { best[to] = best[from] + c; start[to] = from; }
    }
  }
  const pieces = [];
  for (let to = n; to > 0; to = start[to]) pieces.push([start[to], to]);
  return pieces.reverse();
}

/** How wide the room between two words is, in thousandths. */
const ROOM = 250;

/** How wide these [words] are on one line, in points. */
const wideOf = (words, size) => (words.reduce((sum, w, i) => sum + w.wide + (i && !w.glued ? ROOM : 0), 0) * size) / 1000;

/**
 * [words] of one [face] (wordsOf) in lines of [size] points, no wider than [wide], and the first of them by [inward] less: { face, size, words,
 * wide, rooms }, with how often there is room between two words. All of them are as full as they can be together, but the last one; or where
 * they are to be [even], that one too.
 */
function linesOf(words, { face = 'R', size, wide, inward = 0, even = false }) {
  const [most, less] = [(wide * 1000) / size, (inward * 1000) / size];
  const all = words.flatMap((w) => broken(w, most - less));
  const upTo = [0];
  all.forEach((w, i) => upTo.push(upTo[i] + w.wide + (w.glued ? 0 : ROOM)));
  const long = (from, to) => upTo[to] - upTo[from] - (all[from].glued ? 0 : ROOM);
  const cost = (from, to) => {
    const left = most - (from ? 0 : less) - long(from, to);
    if (left < 0 && to - from > 1) return null;
    if (to < all.length || even) return left ** 2;
    // A single short word is a poor last line.
    return left > most * 0.88 ? most ** 2 / 16 : 0;
  };
  return cuts(all.length, cost).map(([from, to]) => {
    const of = all.slice(from, to);
    return { face, size, words: of, wide: (long(from, to) * size) / 1000, rooms: of.filter((w, i) => i && !w.glued).length };
  });
}

// ---- pages ---------------------------------------------------------------------------------------------------------------

/** A number as a page writes it. */
const num = (n, exact = 100) => String(Math.round(n * exact) / exact);
/** What says that all that follows is of this colour, '#rrggbb'. */
const ink = (colour) => `${[1, 3, 5].map((i) => num(parseInt(colour.slice(i, i + 2), 16) / 255, 10000)).join(' ')} rg`;
/** Words as a page has them. */
const shown = (codes) => `(${codes.map((c) => (c < 32 || c > 126 ? `\\${c.toString(8).padStart(3, '0')}` : c === 40 || c === 41 || c === 92 ? `\\${String.fromCharCode(c)}` : String.fromCharCode(c))).join('')})`;
/** Words that are not on a page, but about it. */
const told = (text) => `<feff${Buffer.from(text.toWellFormed(), 'utf16le').swap16().toString('hex')}>`;

/** One page [tall] points high, as it is written. All places on it are counted from its left upper corner. */
class Page {
  constructor(tall) {
    this.tall = tall;
    this.says = [];
    this.pictures = [];
  }

  box(x, y, wide, tall, colour) { this.says.push(`${ink(colour)} ${num(x)} ${num(this.tall - y - tall)} ${num(wide)} ${num(tall)} re f`); }

  /** A picture, { wide, tall, cells }, with its left upper corner there and each pixel [px] points wide and high. Each of them has to have a colour, and there can be 256 of those. The same cells are the same picture. */
  picture({ wide, tall, cells }, x, y, px) {
    this.pictures.push({ wide, tall, cells, fine: Math.ceil(px * 2) });
    this.says.push(`q ${num(wide * px)} 0 0 ${num(tall * px)} ${num(x)} ${num(this.tall - y - tall * px)} cm /P${this.pictures.length} Do Q`);
  }

  /** A line of words (linesOf) with its foot at row [y], from [x] on, in this colour, and with so much more room between any two of them. */
  line({ face, size, words }, x, y, colour, more = 0) {
    const out = [ink(colour), 'BT', `/${face} ${num(size)} Tf`, ...(more ? [`${num(more)} Tw`] : []), `${num(x)} ${num(this.tall - y)} Td`];
    let run = [];
    let on = face;
    const flush = () => { if (run.length) out.push(`${shown(run)} Tj`); run = []; };
    const turn = (to) => { if (to !== on) { flush(); out.push(`/${to} ${num(size)} Tf`); on = to; } };
    const push = (points) => { flush(); if (points) out.push(`[${num(-points)}] TJ`); };
    words.forEach((w, i) => {
      if (i && !w.glued) { turn(face); run.push(32); }
      if (w.says !== null) { flush(); out.push(`/Span << /ActualText ${told(w.says)} >> BDC`); }
      for (const s of w.strokes) {
        turn(s.face);
        run.push(s.code);
        const natural = s.face === face ? WIDE[face](s.code) : s.wide;
        for (const { code, at, up } of s.over) {
          turn(face);
          const wide = WIDE[face](code);
          push(at - s.wide);
          if (up) out.push(`${num((up * size) / 1000)} Ts`);
          run.push(code);
          flush();
          if (up) out.push('0 Ts');
          push(s.wide - at - wide);
        }
        if (natural !== s.wide) push(s.wide - natural);
      }
      if (w.says !== null) { flush(); out.push('EMC'); }
    });
    flush();
    out.push(...(more ? ['0 Tw'] : []), 'ET');
    this.says.push(out.join('\n'));
  }

}

/** A picture as a file has it: for each of its pixels [fine] by [fine] of that one's, and for each of those the number of its colour. */
function grained({ wide, tall, cells, fine }) {
  const colours = new Map();
  const across = wide * fine;
  const grains = Buffer.alloc(across * tall * fine);
  for (let y = 0; y < tall; y++) {
    const at = y * fine * across;
    for (let x = 0, to; x < wide; x = to) {
      const colour = cells[y * wide + x];
      for (to = x + 1; to < wide && cells[y * wide + to] === colour;) to++;
      if (!colours.has(colour)) colours.set(colour, colours.size);
      grains.fill(colours.get(colour), at + x * fine, at + to * fine);
    }
    for (let k = 1; k < fine; k++) grains.copy(grains, at + k * across, at, at + across);
  }
  return { across, down: tall * fine, colours: [...colours.keys()], grains };
}

/**
 * A new one, of pages [wide] by [tall] points.
 * @returns {{ page: (page: Page) => Promise<void>, end: () => Buffer }}  page() adds the next one, packed beside the loop, and end() is all of it
 */
function createPdf({ wide, tall, title, author }) {
  const parts = [];
  const starts = [];
  let long = 0;
  const add = (...some) => { for (const s of some) { const b = Buffer.isBuffer(s) ? s : Buffer.from(s, 'latin1'); parts.push(b); long += b.length; } };
  /** What is number [n] in it, from 1 on. */
  const put = (n, ...some) => { starts[n] = long; add(`${n} 0 obj\n`, ...some, '\nendobj\n'); };
  const names = Object.keys(FACES);
  const [CATALOG, PAGES, ABOUT, FONTS] = [1, 2, 3, 4];
  const pages = [];
  /** The numbers of the pictures in it, by their cells and by how fine they are. */
  const drawn = new WeakMap();
  let next = FONTS + 1 + names.length;
  /** The next number, with all these bytes, packed, and what is said about them. */
  const pack = async (bytes, about = '') => {
    const packed = await deflate(bytes);
    const n = next++;
    put(n, `<< ${about}/Filter /FlateDecode /Length ${packed.length} >>\nstream\n`, packed, '\nendstream');
    return n;
  };
  // The second line says that this is not only letters, to whatever sends it on.
  add('%PDF-1.4\n%\xe2\xe3\xcf\xd3\n');
  const own = `/Encoding << /Type /Encoding /BaseEncoding /WinAnsiEncoding /Differences [1 ${MORE.map(([name]) => `/${name}`).join(' ')}] >> `;
  put(FONTS, `<< ${names.map((f, i) => `/${f} ${FONTS + 1 + i} 0 R`).join(' ')} >>`);
  names.forEach((f, i) => put(FONTS + 1 + i, `<< /Type /Font /Subtype /Type1 /BaseFont /${FACES[f]} ${WIDE[f] ? own : ''}>>`));
  return {
    async page({ says, pictures }) {
      let its = '';
      for (const [i, picture] of pictures.entries()) {
        const same = drawn.get(picture.cells) || new Map();
        if (!same.has(picture.fine)) {
          const { across, down, colours, grains } = grained(picture);
          same.set(picture.fine, await pack(grains, `/Type /XObject /Subtype /Image /Width ${across} /Height ${down} /BitsPerComponent 8 /ColorSpace [/Indexed /DeviceRGB ${colours.length - 1} <${colours.map((c) => c.slice(1)).join('')}>] `));
          drawn.set(picture.cells, same);
        }
        its += `/P${i + 1} ${same.get(picture.fine)} 0 R `;
      }
      const content = await pack(Buffer.from(says.join('\n'), 'latin1'));
      pages.push(next++);
      put(pages.at(-1), `<< /Type /Page /Parent ${PAGES} 0 R /Resources << /Font ${FONTS} 0 R /XObject << ${its}>> >> /Contents ${content} 0 R >>`);
    },
    end() {
      put(CATALOG, `<< /Type /Catalog /Pages ${PAGES} 0 R /ViewerPreferences << /DisplayDocTitle true >> >>`);
      put(PAGES, `<< /Type /Pages /Count ${pages.length} /Kids [${pages.map((n) => `${n} 0 R`).join(' ')}] /MediaBox [0 0 ${num(wide)} ${num(tall)}] >>`);
      put(ABOUT, `<< /Title ${told(title)} /Author ${told(author)} >>`);
      const table = long;
      add(`xref\n0 ${next}\n0000000000 65535 f \n${Array.from({ length: next - 1 }, (_, i) => `${String(starts[i + 1]).padStart(10, '0')} 00000 n \n`).join('')}`);
      add(`trailer\n<< /Size ${next} /Root ${CATALOG} 0 R /Info ${ABOUT} 0 R >>\nstartxref\n${table}\n%%EOF\n`);
      return Buffer.concat(parts, long);
    },
  };
}

module.exports = { cuts, wordsOf, wideOf, linesOf, Page, createPdf };
