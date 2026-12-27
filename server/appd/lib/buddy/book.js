'use strict';
/**
 * The book of a buddy: everything it has made in its life, and its diary, bound, to keep or to show to somebody.
 *
 * A small one, in teal cloth with gold lines: on its cover the buddy itself in a ring, a title page, then its works from the first to the
 * last, each on pages of its own with its title and its day. After them comes its diary, several days to a page, each under its date in
 * red and with its flower in the margin. A last page says how much there is of both. It is a PDF (lib/pdf.js), made from what the garden
 * has when somebody asks for it. No word in it is anybody's but the buddy's own, and the few it is bound with.
 */

const { stream } = require('./rng');
const { Board } = require('./land');
const RAMPS = require('./ramps');
const FR = require('./frames');
const C = require('./postcards');
const { held } = require('./things');
const { staves } = require('./staves');
const { WIDE: ACROSS, MIDDLE, sides, woven, bookCover } = require('./cover');
const { LIMITS, isWhole } = require('./works');
const { DIARY_MAX } = require('./mind');
const { LANDS, WHY_MAX, STORY_MAX } = require('./outing');
const { isSaid, isWritten } = require('./days');
const { cuts, wordsOf, wideOf, linesOf, Page, createPdf } = require('../pdf');

/** A5, in points. */
const [WIDE, TALL] = [419.53, 595.28];
/** What is left free at the sides, at the head and at the foot of a page, and the row its number is in. */
const [SIDE, HEAD, FOOT, NUMBER] = [58, 60, 74, TALL - 40];
const MEASURE = WIDE - 2 * SIDE;
const ROOM = TALL - HEAD - FOOT;
/** The size of its words, and how far it is from one line to the next. */
const [SIZE, LEAD] = [11, 15.5];
const FULL = Math.floor(ROOM / LEAD);

/** Its paper, what it is written with, the second, quieter voice of days and numbers, and the red of the dates in its diary. */
const [PAPER, INK, QUIET, FAINT, RED] = ['#fff8e6', '#3f394c', '#7d7056', '#cdbf9e', '#b4552f'];
/** What a frame and a card throw on it, and what a card is of. */
const [SHADE, CARD] = ['#ece0c4', '#fffdf6'];

/** What is longer than this no buddy has made: it goes no further in here. */
const MOST = { title: 200, text: 2 * LIMITS.feast.textChars, notes: 4 * LIMITS.feast.tuneNotes, line: 2 * DIARY_MAX, goes: 2 * WHY_MAX, story: 2 * STORY_MAX };
const cut = (text, most) => (text.length > most ? `${text.slice(0, most).toWellFormed()}…` : text);

/** A picture as it travels, on its paper. */
const onPaper = (it) => { const b = new Board(it.rows[0].length, it.rows.length, PAPER); b.picture(it, 0, 0); return b; };

const MONTHS = ['January', 'February', 'March', 'April', 'May', 'June', 'July', 'August', 'September', 'October', 'November', 'December'];
/** '2026-12-24' as one says it. A year of more than four digits, as a clock far off would have it, stays as it is. */
const said = (day) => { const [, y, m, d] = /^(\d{4})-(\d\d)-(\d\d)$/.exec(day) || []; return y ? `${Number(d)} ${MONTHS[m - 1]} ${y}` : day; };
const many = (n, one) => `${n} ${one}${n === 1 ? '' : 's'}`;
const NUMBERS = 'one two three four five six seven eight nine ten eleven twelve'.split(' ');
/** Quotation marks as a book has them, where only plain ones were typed. */
const quoted = (text) => text
  .replace(/(^|[\s([{\p{Pd}‘])"(?=\S)/gmu, '$1“').replace(/"/g, '”')
  .replace(/(^|[\s([{\p{Pd}“])'(?=(?:twas|tis|em|cause|til)\b|\d)/gimu, '$1’').replace(/(^|[\s([{\p{Pd}“])'(?=\S)/gmu, '$1‘').replace(/'/g, '’');

// ---- small things in pixels ----------------------------------------------------------------------------------------------

/** What stands at the end of a text, one of these for each. */
const LEAF = { s: '#5fa843', S: '#437f3b' };
const FLOWERS = [
  { palette: { ...LEAF, a: '#e2544c', b: '#ff9c8a', c: '#a5303b' }, rows: ['a.a.a....', 'ababac...', 'abaaac...', 'aaaacc...', '.aacc....', '...s.....', '...s..ss.', '...s.ssS.', '.ssssS...', '..Sss....', '...s.....', '...s.....'] },
  { palette: { ...LEAF, a: '#f3c548', b: '#fff0b0', c: '#b9822a', d: '#7a4a2a' }, rows: ['..bab....', '.a.a.a...', 'babdbab..', '.addda...', 'babdbac..', '.a.a.c...', '..aac....', '...s.....', '...s.ss..', '.ssssS...', '..Ss.....', '...s.....'] },
  { palette: { ...LEAF, a: '#4f8fbf', b: '#9cc9e8', c: '#2f6391', d: '#fff0b0' }, rows: ['..bb.....', '.bbaa....', 'bb.d.aa..', 'aaddcaa..', '.aa.cc...', '..acc....', '...s.....', '.s.s..s..', '.sss.sS..', '..Sssss..', '...s.....', '...s.....'] },
  { palette: { ...LEAF, a: '#9270cf', b: '#cdb3f2', c: '#63479b' }, rows: ['...b.....', '..bab....', '..aac....', '.b.a.b...', 'baa.bac..', 'aac.aac..', '.c.s.c...', '...s.....', '...s.ss..', '.sssssS..', '..Sss....', '...s.....'] },
];
/** The flower of a day in its diary, by the kind of that (days.js), as the garden has it; and the bud of one that goes on still. */
const OF_DAYS = Object.fromEntries(Object.entries({
  special: { palette: { ...LEAF, a: '#a883e0', b: '#d8c2f8', c: '#7753b4', d: '#f8d667', e: '#d99a2b' }, rows: ['b..b..a..', '.bbbaa...', '.bbdaa...', 'bbdddac..', '.aaeac...', '.aaacc...', 'a..c..c..', '...s.....', '...s.ss..', '.ssssS...', '..Ss.....', '...s.....'] },
  stormy: FLOWERS[0],
  busy: { palette: { ...LEAF, a: '#f3c548', b: '#ffe59a', c: '#cf9030', d: '#8a5230', e: '#633620' }, rows: ['..b.a....', '.bbbaa...', 'bbdddaa..', '.addeac..', 'aadeecc..', '.aaacc...', '..a.c....', '...s.....', '...s.ss..', '.ssssS...', '..Ss.....', '...s.....'] },
  calm: { palette: { ...LEAF, a: '#5c9fd8', b: '#a8d4f5', c: '#3a70b0', d: '#f8d667', e: '#d99a2b' }, rows: ['.........', '...b.....', '..bba....', 'bbbdaaa..', 'abddeac..', '.aa.cc...', '.aa.cc...', '...s.....', '.s.s..s..', '.sss.sS..', '..Sssss..', '...s.....'] },
  quiet: { palette: { ...LEAF, a: '#cbd5e8', b: '#ffffff', c: '#9fadcb', d: '#f3c548', e: '#c98d2a' }, rows: ['..a.a....', '.abbba...', 'abdddbc..', '.bdedb...', 'abddebc..', '.cbbbc...', '..c.c....', '...s.....', '...s.ss..', '.ssssS...', '..Ss.....', '...s.....'] },
}).map(([kind, it]) => [kind, onPaper(it)]));
const BUD = onPaper({ palette: { ...LEAF, l: '#94c662' }, rows: ['.........', '.........', '...l.....', '..lls....', '..lsS....', '..sSS....', '...S.....', '...s.....', '...s.ss..', '.ssssS...', '..Ss.....', '...s.....'] });
/** What a card is sent with: its egg, on red. */
const STAMP = {
  palette: { w: '#fffaf0', r: '#e2544c', d: '#c4403c', e: '#fff0d8', g: '#f6c3b4', t: '#45ab93' },
  rows: ['w.w.w.w.w.w.w', 'wwwwwwwwwwwww', '.wrrrrrrrrrw.', 'wwrrreeerrdww', '.wrreeeeerdw.', 'wwrreeteerdww', '.wreeeeeeedw.', 'wwreteeeeedww', '.wreeeetegdw.', 'wwrreeeegrdww', '.wrrrggggrdw.', 'wwrddddddddww', '.wdddddddddw.', 'wwwwwwwwwwwww', 'w.w.w.w.w.w.w'],
};

// ---- its pages -----------------------------------------------------------------------------------------------------------

/** The first of these sizes at which [words] go on one line, or the last. */
const fits = (words, sizes, wide) => sizes.find((size) => wideOf(words, size) <= wide) || sizes.at(-1);

/** Its cover, with who it is and when they [lived] in letters of gold. */
function* cover({ name, look, wears }, lived) {
  const { teal, gold } = RAMPS;
  const b = bookCover(look, wears);
  yield null;
  const px = WIDE / ACROSS;
  const page = new Page(TALL);
  page.picture(b, 0, 0, px);
  const middle = (MIDDLE + 0.5) * px;
  let y = 416;
  for (const [text, face, sizes] of [[name, 'R', [44, 36, 30, 24]], [lived, 'I', [13, 12, 11]]]) {
    const words = wordsOf(text, face);
    const size = fits(words, sizes, 260);
    for (const line of linesOf(words, { face, size, wide: 270, even: true })) {
      for (const [off, colour] of [[1.4, teal[0]], [0, gold[4]]]) page.line(line, middle - line.wide / 2, y + off, colour);
      y += size * 1.2;
    }
    y += 28 - size * 1.2;
  }
  yield null;
  yield page;
}

/** A page of its paper, with its number, but for those that have none. */
function leaf(number = null) {
  const page = new Page(TALL);
  page.box(0, 0, WIDE, TALL, PAPER);
  if (number === null) return page;
  const [line] = linesOf(wordsOf(String(number), 'I'), { face: 'I', size: 10, wide: MEASURE });
  page.line(line, (WIDE - line.wide) / 2, NUMBER, QUIET);
  for (const x of [-line.wide / 2 - 13, line.wide / 2 + 9]) page.box(WIDE / 2 + x, NUMBER - 5, 4, 4, FAINT);
  return page;
}
/** [text] in the middle of the page, from row [y] on. @returns the row it ends in */
function middled(page, text, y, { size, colour = QUIET, lead = size * 1.25, face = 'I', wide = MEASURE }) {
  let foot = y;
  for (const line of linesOf(wordsOf(text, face), { face, size, wide, even: true })) { page.line(line, (WIDE - line.wide) / 2, foot + size * 0.72, colour); foot += lead; }
  return foot;
}
/** A title, and under it what it is for, and its day: how high that is, and what puts it on a page from row [y] on. */
function heading({ title, day }, more = '') {
  const how = { size: 17, lead: 21, colour: INK, wide: MEASURE - 20 };
  return {
    tall: linesOf(wordsOf(title, 'I'), { face: 'I', even: true, ...how }).length * how.lead + 12,
    draw: (page, y) => { middled(page, more + day, middled(page, title, y, how) + 1, { size: 10 }); },
  };
}

/** So much further in a paragraph begins that comes right after another one. */
const INWARD = 16;
/**
 * How [text] stands on its pages: the column it begins in, and its rows, each with a line and how far in that begins, or null for an empty one.
 * Verses end where their maker has ended them, and stand in the middle of the page. Anything else is set as a book is, from side to side.
 */
function rowsFor(text) {
  const all = text.split('\n').map((l) => { const words = wordsOf(l); const inward = Math.min(/^\s*/.exec(l)[0].length, 8) * 5; return { words, inward, wide: inward + wideOf(words, SIZE) }; });
  const some = all.filter((o) => o.words.length);
  const rows = [];
  if (some.filter((o) => o.wide <= MEASURE).length >= some.length * 0.8) {
    for (const o of all) {
      if (!o.words.length) { rows.push(null); continue; }
      // What is too long for one line goes on a little further in.
      linesOf(o.words, { size: SIZE, wide: o.wide <= MEASURE ? MEASURE : MEASURE - o.inward - 18 }).forEach((line, i) => rows.push({ line, x: o.inward + (i ? 18 : 0), more: 0, verse: true }));
    }
    return { rows, x: (WIDE - rows.reduce((most, r) => Math.max(most, r ? r.x + r.line.wide : 0), 0)) / 2 };
  }
  // Paragraphs are told apart by an empty line where only some have one after them. Else each but the first begins further in.
  const apart = some.length < all.length && all.some((o, i) => i && o.words.length && all[i - 1].words.length);
  for (const { words } of all) {
    if (!words.length) { if (apart) rows.push(null); continue; }
    const inward = rows.length && !apart ? INWARD : 0;
    linesOf(words, { size: SIZE, wide: MEASURE, inward }).forEach((line, i, lines) => {
      const x = i ? 0 : inward;
      const more = i < lines.length - 1 && line.rooms ? (MEASURE - x - line.wide) / line.rooms : 0;
      // A line with too few words to be drawn out ends where it ends.
      rows.push({ line, x, more: more < SIZE * 0.6 ? more : 0, first: i === 0, last: i === lines.length - 1 });
    });
  }
  return { rows, x: SIDE };
}

/** So many lines there are on the last page of a text rather than fewer, and so many of its end are for the flower. */
const [FEWEST, FLOWER] = [5, 3];
/** [rows] shared out over pages, of which the first has room for so many. What belongs together stays together where it can. */
function sharedOut(rows, first) {
  /** Without the empty ones at both ends. */
  const full = (from, to) => { let [a, b] = [from, to]; while (a < b && !rows[a]) a++; while (b > a && !rows[b - 1]) b--; return [a, b]; };
  return cuts(rows.length, (from, to) => {
    const last = to === rows.length;
    const [top, foot] = full(from, to);
    const free = (from ? FULL : first) - (last ? FLOWER : 0) - (foot - top);
    if (free < 0 && to - from > 1) return null;
    if (last) return from ? 20 * Math.max(0, FEWEST - (foot - top)) ** 2 : 0;
    // Verses are torn anywhere but at an empty line; a paragraph where one line of it would be alone at the foot of a page, or at the head of the next.
    const [a, b] = [rows[to - 1], rows[to]];
    return free ** 2 + (!a || !b ? 0 : a.verse ? 50 : (a.first && !a.last ? 200 : 0) + (b.last && !b.first ? 200 : 0));
  }).map(([from, to]) => rows.slice(...full(from, to)));
}
/** [rows] written on [page], [x] from its left and [y] from its top. One with a flower has that beside it, in the margin. @returns how far down they go */
function written(page, rows, x, y) {
  let foot = y;
  for (const r of rows) {
    if (r) page.line(r.line, x + r.x, foot + SIZE * 0.72, r.colour || INK, r.more);
    if (r && r.flower) page.picture(r.flower, x - 12 - 2 * r.flower.wide, foot - 1, 2);
    foot += LEAD;
  }
  return foot;
}
/** A text on its pages, from number [number] on: what [begin] puts over it, { tall, draw }, then its rows, and at its end a flower. */
function* set(text, begin, number, { gap = 18, high = 0.36 } = {}) {
  const { rows, x } = rowsFor(quoted(text));
  yield null;
  const parts = sharedOut(rows.length ? rows : [null], Math.max(1, Math.floor((ROOM - begin.tall - gap) / LEAD)));
  for (const [i, its] of parts.entries()) {
    const page = leaf(number + i);
    let y = HEAD;
    // What goes on one page stands a little above the middle of it.
    if (parts.length === 1) y += Math.max(0, ROOM - begin.tall - gap - (its.length + FLOWER) * LEAD) * high;
    if (!i) { begin.draw(page, y); y += begin.tall + gap; }
    y = written(page, its, x, y);
    if (i === parts.length - 1) { const it = stream('flower', text).pick(FLOWERS); page.picture(onPaper(it), WIDE / 2 - it.rows[0].length, y + 12, 2); }
    yield page;
  }
}

/** A painting and a card are drawn in grains, so many points wide each, so that all that is finer about them is in the same picture. */
const GRAIN = 3;
/** So many of them a frame of gilded wood is thick. */
const EDGE = 4;
/** A painting in such a frame, each pixel of it [size] grains wide, and the shade that throws. */
function framed(w, size) {
  const { gold } = RAMPS;
  const [wide, tall] = [w.rows[0].length * size, w.rows.length * size];
  const [across, down] = [wide + 2 * EDGE, tall + 2 * EDGE];
  const b = new Board(across + 2, down + 2, PAPER);
  b.box(1, 1, across + 1, down + 1, SHADE);
  [[5, 1], [4, 2], [4, 2], [2, 4]].forEach(([lit, dim], k) => sides(b.box, k, k, across - 2 * k, down - 2 * k, 1, gold[lit], gold[dim]));
  b.box(EDGE, EDGE, wide, tall, '#f7efe0');
  b.picture(w, EDGE, EDGE, size);
  return b;
}

/** The pages each kind of work takes, from number [number] on; and between two of them, or two parts of one, null. */
const PAGES = {
  text: (w, about, number) => set(cut(w.body, MOST.text), heading(about), number),
  *painting(w, about, number) {
    const [across, down] = [w.rows[0].length, w.rows.length];
    const head = heading(about);
    const [edge, under] = [EDGE * GRAIN, EDGE * GRAIN + 22];
    const size = Math.max(1, Math.floor(Math.min(42, 288 / across, (ROOM - edge - under - head.tall) / down) / GRAIN));
    const [wide, tall] = [across * size * GRAIN, down * size * GRAIN];
    const y = HEAD + edge + (ROOM - edge - tall - under - head.tall) * 0.42;
    const page = leaf(number);
    page.picture(framed(w, size), (WIDE - wide) / 2 - edge, y - edge, GRAIN);
    head.draw(page, y + tall + under);
    yield page;
  },
  *tune(w, about, number) {
    const px = 1.5;
    const GAP = 16;
    const all = staves({ ...w, notes: w.notes.slice(0, MOST.notes) }, Math.floor(MEASURE / px), { ink: '#4a4358', line: '#c8bb9c', paper: PAPER });
    const head = heading(about, `for the ${w.instrument}, `);
    const it = held(w, null);
    const begins = head.tall + 22;
    const tall = (from, to) => (from ? 0 : begins) + all.slice(from, to).reduce((sum, s) => sum + s.tall * px + GAP, 0) + (to === all.length ? it.tall * 2 + 10 : 0);
    const parts = cuts(all.length, (from, to) => {
      const free = ROOM - tall(from, to);
      if (free < 0 && to - from > 1) return null;
      return to < all.length ? free ** 2 : from ? 2 * Math.max(0, free - ROOM / 2) ** 2 : 0;
    });
    for (const [i, [from, to]] of parts.entries()) {
      const page = leaf(number + i);
      let y = HEAD + (parts.length === 1 ? Math.max(0, ROOM - tall(from, to)) * 0.36 : 0);
      if (!i) { head.draw(page, y); y += begins; }
      for (const s of all.slice(from, to)) { yield null; page.picture(s.draw(), all.length === 1 ? (WIDE - s.wide * px) / 2 : SIDE, y, px); y += s.tall * px + GAP; }
      if (to === all.length) page.picture(onPaper(it), WIDE / 2 - it.wide, y + 10, 2);
      yield page;
    }
  },
  postcard(w, about, number) {
    const px = 3 * GRAIN;
    const [wide, tall] = [(C.WIDE + 2) * px, (C.TALL + 2) * px];
    const head = heading(about);
    const x = (WIDE - wide) / 2;
    const begin = {
      tall: tall + 22 + head.tall,
      draw(page, y) {
        page.box(x + 3, y + 3, wide, tall, SHADE);
        page.box(x, y, wide, tall, '#dccfb1');
        page.box(x + 1, y + 1, wide - 2, tall - 2, CARD);
        const b = new Board(3 * C.WIDE, 3 * C.TALL, CARD);
        b.picture(C.picture(w), 0, 0, 3);
        b.picture(STAMP, b.wide - STAMP.rows[0].length - 3, 3);
        page.picture(b, x + px, y + px, GRAIN);
        head.draw(page, y + tall + 22);
      },
    };
    return set(cut(w.tale, MOST.text), begin, number, { gap: 12, high: 0.4 });
  },
};

// ---- its diary -----------------------------------------------------------------------------------------------------------

/** That it goes on a trip, to that land, and why. */
const goesOff = ({ to, why }) => `I have made up my mind to go to ${LANDS[to].to}.${isSaid(why) ? ` ${why}` : ''}`;
/**
 * A day on which something is written (days.js) as rows: its date, with what day that was, then what it wrote about it, that it goes on a
 * trip, and the story of the last one, each a paragraph of its own that is not drawn out to the full width.
 */
function rowsOf({ day, kind, line, goes, story }, { name, years }) {
  const texts = [[line, MOST.line], [goes && goesOff(goes), MOST.goes], [story, MOST.story]].filter(([text]) => isSaid(text)).map(([text, most]) => wordsOf(quoted(cut(text, most))));
  const met = years ? `${NUMBERS[years - 1] || years} year${years === 1 ? '' : 's'} since we met` : '';
  const date = linesOf(wordsOf(quoted([said(day), name, met].filter(Boolean).join(', ')), 'I'), { face: 'I', size: SIZE, wide: MEASURE });
  return [
    ...date.map((it, i) => ({ line: it, x: 0, colour: RED, flower: i ? null : OF_DAYS[kind] || BUD })),
    ...texts.flatMap((words, n) => linesOf(words, { size: SIZE, wide: MEASURE, inward: n && INWARD }).map((it, i, all) => ({ line: it, x: i ? 0 : n && INWARD, first: i === 0, last: i === all.length - 1 }))),
  ];
}
/** The pages of its diary, from number [number] on: one day after the other, with an empty row between them, and each whole on one page if that has room for it. */
function* diaryPages(days, called, number) {
  const all = [];
  for (const d of days) { const rows = rowsOf(d, called(d.day)); all.push(...(rows.length > FULL ? sharedOut(rows, FULL) : [rows])); yield null; }
  const upTo = [0];
  all.forEach((rows, i) => upTo.push(upTo[i] + rows.length + 1));
  const parts = cuts(all.length, (from, to) => {
    const rows = upTo[to] - upTo[from] - 1;
    if (rows > FULL) return null;
    return to < all.length ? (FULL - rows) ** 2 : from ? 20 * Math.max(0, FEWEST - rows) ** 2 : 0;
  });
  for (const [i, [from, to]] of parts.entries()) {
    const rows = all.slice(from, to).flatMap((its, k) => (k ? [null, ...its] : its));
    const page = leaf(number + i);
    written(page, rows, SIDE, HEAD + (parts.length === 1 ? (ROOM - rows.length * LEAD) * 0.36 : 0));
    yield page;
  }
}

// ---- the whole book ------------------------------------------------------------------------------------------------------

/** A page with a [title] in the first of these [sizes] it fits in, [flowers] in a row under it, and then these [lines]. */
function titlePage(title, sizes, flowers, lines) {
  const page = leaf();
  let y = middled(page, title, 190, { size: fits(wordsOf(title), sizes, MEASURE), colour: INK, face: 'R' }) + 14;
  flowers.forEach((it, i) => page.picture(it, WIDE / 2 + (i - (flowers.length - 1) / 2) * 34 - 8, y, 2));
  y += 52;
  for (const line of lines) y = middled(page, line, y, { size: 13, lead: 18 });
  return page;
}
function* lastPage({ name, look, wears }, works, days, today) {
  const it = FR.still(look, { pose: 'idle', mood: 'glad', ...wears, wave: true });
  yield null;
  const page = leaf();
  page.picture(onPaper(it), WIDE / 2 - 48, 176, 3);
  let y = middled(page, days && !works.length ? `${many(days, 'day')} in the diary of ${name}` : `${many(works.length, 'work')} by ${name}`, 296, { size: 17, colour: INK, lead: 21 }) + 2;
  if (works.length > 1) {
    const kinds = Object.keys(PAGES).map((k) => [works.filter((w) => w.kind === k).length, k]).filter(([n]) => n).map(([n, k]) => many(n, k));
    y = middled(page, `${[kinds.slice(0, -1).join(', '), kinds.at(-1)].filter(Boolean).join(' and ')}${days ? ',' : ''}`, y, { size: 11, wide: 220 }) + 2;
  }
  if (days && works.length) y = middled(page, `and ${many(days, 'day')} in its diary`, y, { size: 11 }) + 2;
  middled(page, `Bound for its person on ${said(today)}`, y + 16, { size: 11 });
  yield page;
}

/** The pages of that book, one after the other, and null wherever the loop may go round once. A work that cannot be set is left out of it, and is not counted. */
function* pages({ who, works, diary = [], called, day, today, log }) {
  const days = diary.filter(isWritten);
  const [from, until] = [said(who.from), who.until && said(who.until)];
  yield* cover(who, until ? (until === from ? from : `${from} to ${until}`) : `${from} until today`);
  const all = ['Everything it has made,', 'from the first to the last'];
  yield titlePage(who.name, [36, 30, 24], FLOWERS.slice(0, 3).map(onPaper), !days.length ? all : works.length ? [all[0], `${all[1]},`, 'and its diary'] : ['Its diary,', 'from the first day to the last']);
  const bound = [];
  // Its numbers are those a reader of PDFs counts, with the cover as the first.
  let number = 3;
  for (const w of works) {
    const its = [];
    try {
      if (!isWhole(w)) throw new Error('it is damaged');
      for (const page of PAGES[w.kind](w, { title: quoted(cut(w.title, MOST.title)), day: said(day(w.at)) }, number)) if (page) its.push(page); else yield null;
    } catch (e) { log(`buddy: ${w.id} is not in the book of ${who.name}: ${(e && e.message) || e}`); continue; }
    yield* its;
    number += its.length;
    bound.push(w);
  }
  // Where there is nothing but that, the title page has said so already.
  if (days.length && works.length) { yield titlePage('Its diary', [30], Object.values(OF_DAYS), ['What it wrote about its days']); number++; }
  if (days.length) yield* diaryPages(days, called, number);
  yield* lastPage(who, bound, days.length, today);
}

/** The book that is being bound, or was last. */
let press = Promise.resolve();
/**
 * All of that as a PDF. One book at a time, and a page or less of it at a time: the loop is free after each, however many ask, and however much there is.
 * @param of.who    { name, look, wears: { stage, dressed }, from, until }: what it looks like (sprite.js) and has on; its first day and its last,
 *                  'YYYY-MM-DD', the last being null while it lives
 * @param of.works  what it has made, the first first
 * @param of.diary  the entries of its diary (days.js), the first first
 * @param of.called  (day) => { name, years } of one of its days: what it is called, and how many years before it they had met
 * @param of.day    (ms) => the day that was where its person is; of.today is that day now
 * @param of.log    for a work that cannot be in it
 * @param gone      () => whether nobody waits for it any more
 * @returns a buffer, or null when that is so
 */
function bind(of, { gone = () => false } = {}) {
  const book = press.then(async () => {
    await woven();
    const pdf = createPdf({ wide: WIDE, tall: TALL, title: `The book of ${of.who.name}`, author: of.who.name });
    for (const page of pages(of)) {
      if (gone()) return null;
      if (page) await pdf.page(page); else await new Promise(setImmediate);
    }
    return pdf.end();
  });
  press = book.catch(() => { });
  return book;
}

/** What letters of the Latin alphabet are written with where there are only the plain ones, if they are not one of those with a mark. */
const PLAINLY = new Map('æ ae Æ Ae œ oe Œ Oe ø o Ø O þ th Þ Th ð d Ð D đ d Đ D ł l Ł L ß ss ẞ SS ħ h Ħ H ı i ĸ k ŋ ng Ŋ Ng ŧ t Ŧ T ə e Ə E ɖ d Ɖ D ƒ f Ƒ F ƙ k Ƙ K ɓ b Ɓ B ɗ d Ɗ D ƴ y Ƴ Y ǝ e Ǝ E ǥ g Ǥ G ƶ z Ƶ Z'
  .split(' ').flatMap((c, i, all) => (i % 2 ? [] : [[c, all[i + 1]]])));
/** What Windows keeps for itself, whatever comes after the point. */
const TAKEN = /^(?:con|prn|aux|nul|com\d|lpt\d)$/i;
/** What a file with the book of [name] is called, so that any system takes it. */
function fileName(name) {
  const plain = name.normalize('NFKD').replace(/\p{M}/gu, '').replace(/[^\x00-\x7f]/gu, (c) => PLAINLY.get(c) || c).replace(/[^A-Za-z0-9]+/g, ' ').trim().slice(0, 40).trim();
  return `${!plain || TAKEN.test(plain) ? `buddy ${plain}`.trim() : plain}.pdf`;
}

module.exports = { bind, fileName };
