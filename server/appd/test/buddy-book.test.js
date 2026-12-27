'use strict';
// The book of all a buddy has made, and of its diary: a PDF put together by hand, so it is taken apart by hand here, and
// what stands on its pages is held against the works and the days that went in. Whatever those are, nothing of them is lost,
// cut or written in letters nobody can read; and the server goes on with everything else while it is bound.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const zlib = require('node:zlib');
const { spawnSync } = require('node:child_process');
const { bind, fileName } = require('../lib/buddy/book');
const { cuts, wordsOf, linesOf } = require('../lib/pdf');
const { staves } = require('../lib/buddy/staves');
const C = require('../lib/buddy/postcards');
const FR = require('../lib/buddy/frames');
const G = require('../lib/buddy/genome');
const W = require('../lib/buddy/works');
const S = require('../lib/buddy/state');
const { KINDS, KEEP } = require('../lib/buddy/days');
const { DIARY_MAX } = require('../lib/buddy/mind');
const { STORY_MAX, WHY_MAX } = require('../lib/buddy/outing');
const { works: some } = require('./fixtures/buddy-works');
const { T0, MIN, DAY, NEXT_DAY, USAGE, GROWN, SLOW_DISK_MS, scratch, listing, file, fakeTalker, setup, timed, until, plan } = require('./fixtures/buddy-rig');

// ---- a book taken apart ----------------------------------------------------------------------------------------------------

/** What the codes of its letters stand for: Windows' own table, and before that the few it gives others. */
const LETTERS = Array.from({ length: 256 }, (_, i) => (i >= 32 ? new TextDecoder('windows-1252').decode(Uint8Array.of(i)) : 'xŁłı˘˙˚˝˛ˇ⁄'[i]));
const codesIn = (string) => [...string.replace(/\\(\d{3}|.)/g, (_, c) => (c.length === 3 ? String.fromCharCode(parseInt(c, 8)) : c))].map((c) => c.charCodeAt(0));
const utf16 = (hex) => { const b = Buffer.from(hex, 'hex'); assert.strictEqual(b.readUInt16BE(0), 0xfeff); return Buffer.from(b.subarray(2)).swap16().toString('utf16le'); };

/** Its title and its pages in their order, each as it is written, { says }, and with its pictures. All that is in it is found where the table at its end says it is. */
function opened(pdf) {
  const text = pdf.toString('latin1');
  assert.match(text, /^%PDF-1\.4\n/);
  const [, table] = /startxref\n(\d+)\n%%EOF\n$/.exec(text);
  const [, size, rows] = /^xref\n0 (\d+)\n((?:\d{10} \d{5} [nf] \n)+)trailer\n/.exec(text.slice(Number(table)));
  const starts = rows.match(/.{20}/gs).map((r) => Number(r.slice(0, 10)));
  assert.strictEqual(starts.length, Number(size));
  const object = (n) => {
    const at = starts[n];
    assert.ok(text.startsWith(`${n} 0 obj\n`, at), `object ${n} is where the table says`);
    return text.slice(at, text.indexOf('\nendobj\n', at));
  };
  /** What is packed in one of them, and what is said about it. */
  const unpacked = (n) => {
    const [head, about, long] = /^\d+ 0 obj\n<< (.*)\/Filter \/FlateDecode \/Length (\d+) >>\nstream\n/.exec(object(n));
    const [from, to] = [starts[n] + head.length, starts[n] + head.length + Number(long)];
    assert.ok(text.startsWith('\nendstream\nendobj\n', to));
    return { about, bytes: zlib.inflateSync(pdf.subarray(from, to)) };
  };
  // Each of its fonts is an object of its own: there are readers that take it for broken else.
  const fonts = [...object(4).matchAll(/\/[RISZ] (\d+) 0 R/g)].map(([, n]) => object(Number(n)));
  assert.deepStrictEqual(fonts.map((f) => /\/Type \/Font .*\/BaseFont \/(\S+)/.exec(f)[1]), ['Times-Roman', 'Times-Italic', 'Symbol', 'ZapfDingbats']);
  const all = object(2);
  const kids = /\/Kids \[([^\]]*)\]/.exec(all)[1].match(/\d+ 0 R/g).map((r) => Number.parseInt(r, 10));
  assert.strictEqual(Number(/\/Count (\d+)/.exec(all)[1]), kids.length);
  const pages = kids.map((n) => {
    const [, its, content] = /\/XObject << (.*?)>> >> \/Contents (\d+) 0 R/.exec(object(n));
    const says = unpacked(Number(content)).bytes.toString('latin1');
    const has = new Map([...its.matchAll(/\/(P\d+) (\d+) 0 R/g)].map(([, name, k]) => [name, unpacked(Number(k))]));
    return { says, pictures: [...says.matchAll(/^q ([\d.]+) 0 0 ([\d.]+) ([\d.]+) ([\d.-]+) cm \/(P\d+) Do Q$/gm)].map(([, wide, tall, x, foot, name]) => ({ ...pictureIn(has.get(name)), wide: Number(wide), tall: Number(tall), x: Number(x), foot: Number(foot) })) };
  });
  return { pages, title: utf16(/\/Title <([0-9a-f]+)>/.exec(object(3))[1]) };
}
/** A picture as rows of colours, one for each of its own pixels: the smallest there is when all that are alike on every side are one. */
function pictureIn({ about, bytes }) {
  const [, across, down, most, hex] = /\/Width (\d+) \/Height (\d+) \/BitsPerComponent 8 \/ColorSpace \[\/Indexed \/DeviceRGB (\d+) <([0-9a-f]*)>\] $/.exec(about);
  assert.deepStrictEqual([bytes.length, hex.length], [across * down, 6 * (Number(most) + 1)]);
  const colours = hex.match(/.{6}/g).map((c) => `#${c}`);
  return { across: Number(across), at: (x, y) => colours[bytes[y * across + x]] };
}
/** The lines of words on a page, from the first to the last, as somebody finds and copies them; and with { drawn } as they look. */
function linesOn({ says: page }, { drawn = false } = {}) {
  return (page.match(/^BT\n.*?\nET$/gms) || []).map((line) => {
    const says = drawn ? line : line.replace(/\/Span << \/ActualText <([0-9a-f]*)> >> BDC\n.*?EMC/gs, (_, hex) => `\0${hex}\0`);
    let face = 'R';
    return says.replace(/\0([0-9a-f]*)\0|^\/([RISZ]) [\d.]+ Tf$|\((.*)\) Tj$|^.*$|\n/gm, (_, hex, to, words) => {
      if (hex !== undefined) return utf16(hex);
      if (to) face = to;
      return words === undefined ? '' : codesIn(words).map((c) => (face === 'S' || face === 'Z' ? `<${face}${c}>` : LETTERS[c])).join('');
    });
  });
}
const wordsIn = (text) => text.split(/\s+/).filter(Boolean);
/** Whether [picture] has [is](x, y) at every place of a grid of so many [wide] by [tall], beginning so many of its own [from] each side, and nothing else between them. */
function shows({ across, at, ...picture }, [wide, tall], [left, top, size], is) {
  const fine = across / Math.round(picture.wide / size);
  assert.ok(Number.isInteger(fine) && fine >= 2 * size, `${fine} of its pixels for each of ${size} points`);
  assert.ok(wide > 0 && tall > 0);
  for (let y = 0; y < tall * fine; y++) for (let x = 0; x < wide * fine; x++) {
    const colour = is(Math.floor(x / fine), Math.floor(y / fine));
    if (colour) assert.strictEqual(at(left * fine + x, top * fine + y), colour, `${x / fine}, ${y / fine}`);
  }
}

// ---- what goes in ------------------------------------------------------------------------------------------------------------

const genome = G.genomeFromSeed('ab'.repeat(32));
const day = (at) => new Date(at).toISOString().slice(0, 10);
const who = { name: 'Pontu', look: genome, wears: { stage: 'grown', dressed: null }, from: '2026-10-03', until: null };
let made = 0;
const work = (kind, more) => ({ id: `w${++made}`, at: T0, generation: 1, maker: 'Pontu', kind, title: `Work ${made}`, building: W.BUILDING_FOR[kind], size: 'snack', ...more });
const text = (body, more) => work('text', { body, ...more });
const painting = (rows, more) => work('painting', { palette: ['#8fd3ef', '#e2544c'], rows, ...more });
const tune = (notes, more) => work('tune', { instrument: 'flute', notes, ...more });
/** What its days are called, as they say of themselves. */
const calledIn = (diary) => { const names = new Map((diary || []).map((d) => [d.day, d])); return (d) => { const { name = '', years = 0 } = names.get(d); return { name, years }; }; };
/** The book of these, and of a [diary] if there is one, taken apart. Its works begin on the third page. */
async function bookOf(works, { logs = [], diary, ...more } = {}) {
  const pdf = await bind({ who: { ...who, ...more }, works, diary, called: calledIn(diary), day, today: '2026-12-24', log: (l) => logs.push(l) });
  return { pdf, logs, ...opened(pdf) };
}

test('a book is a sound PDF: a cover, a title page, each work with its title and its day, and how many they are', async () => {
  const works = ['library', 'art-museum', 'music-hall', 'travel-museum'].flatMap((house) => some(house, 5)).map((w, i) => ({ ...w, id: `w${i + 1}`, title: `Number ${i + 1}`, at: T0 - (20 - i) * DAY }));
  const { pages, title } = await bookOf(works);
  assert.strictEqual(title, 'The book of Pontu');
  assert.deepStrictEqual(linesOn(pages[0]).filter((l, i) => i % 2), ['Pontu', '3 October 2026 until today']);
  assert.deepStrictEqual(linesOn(pages[1]).join(' '), 'Pontu Everything it has made, from the first to the last');
  const inside = pages.slice(2, -1).map((p) => linesOn(p));
  const titled = inside.flatMap((lines) => lines.flatMap((l, i) => (/^Number \d+$/.test(l) ? [`${l}: ${lines[i + 1].split(', ').at(-1)}`] : [])));
  assert.deepStrictEqual(titled, works.map((w, i) => `Number ${i + 1}: ${new Date(w.at).toLocaleDateString('en-GB', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' })}`));
  // Each page has the number a reader of PDFs gives it.
  assert.deepStrictEqual(inside.map((lines) => lines[0]), inside.map((_, i) => String(i + 3)));
  assert.deepStrictEqual(linesOn(pages.at(-1)), ['20 works by Pontu', '5 texts, 5 paintings, 5 tunes and 5 postcards', 'Bound for its person on 24 December 2026']);
  const lived = async (until) => linesOn((await bookOf([works[0]], { until })).pages[0])[3];
  assert.strictEqual(await lived('2027-01-21'), '3 October 2026 to 21 January 2027');
  assert.strictEqual(await lived('2026-10-03'), '3 October 2026');
  assert.deepStrictEqual(linesOn((await bookOf([works[7]])).pages.at(-1)), ['1 work by Pontu', 'Bound for its person on 24 December 2026']);
});

test('all it wrote is there, word for word, however long it is, and no page is left with a line or two', async () => {
  const sentence = 'The rain made rings, and every ring ran into the next one, and nobody was in anybody’s way. ';
  for (const body of ['One drop.', 'You again.\nI thought you had gone.\n\nThen stay.', sentence.repeat(33).slice(0, 3000).trim(), Array.from({ length: 12 }, () => sentence.repeat(3).trim()).join('\n\n'),
    Array.from({ length: 120 }, (_, i) => `Line ${i + 1}`).join('\n'), `Dear wind,\n\n${sentence.repeat(4)}\n\nYours,\nPontu`, `${'  '.repeat(3)}far in\nnot far in`]) {
    const { pages } = await bookOf([text(body, { title: 'Its title' })]);
    const inside = pages.slice(2, -1).map((p) => linesOn(p).slice(1));
    assert.deepStrictEqual(wordsIn(inside.flat().join(' ')), ['Its', 'title', '22', 'December', '2026', ...wordsIn(body)]);
    if (inside.length > 1) assert.ok(inside.at(-1).length >= 5, `${inside.at(-1).length} lines on the last page of ${inside.length}`);
    for (const lines of inside) assert.ok(lines.length <= 32);
  }
});

test('verses that belong together are on one page', async () => {
  const verses = Array.from({ length: 24 }, (_, i) => Array.from({ length: 4 }, (_l, k) => `Verse ${i + 1}, line ${k + 1}`).join('\n')).join('\n\n');
  const { pages } = await bookOf([text(verses)]);
  assert.ok(pages.length > 6);
  for (const p of pages.slice(2, -1)) {
    const own = linesOn(p).filter((l) => l.startsWith('Verse'));
    assert.strictEqual(own.length % 4, 0, own[0]);
    assert.match(own[0], /line 1$/);
  }
});

test('lines are no wider than they may be, and what is too long for one goes on in the next', () => {
  const wide = 303;
  const all = (words, o = {}) => linesOf(wordsOf(words, o.face), { size: 11, wide, ...o });
  const says = (line) => line.words.map((w, i) => (i && !w.glued ? ' ' : '') + w.strokes.map((s) => LETTERS[s.code]).join('')).join('');
  const long = 'a'.repeat(120) + 'W'.repeat(80);
  for (const words of [long, `so ${long} it went`, 'well-known, up-to-date and never-before-seen things — or not — '.repeat(9).trim(), 'i '.repeat(400).trim()]) for (const o of [{}, { inward: 16 }, { even: true }, { face: 'I' }]) {
    const lines = all(words, o);
    for (const [i, line] of lines.entries()) assert.ok(line.wide <= wide - (i ? 0 : o.inward || 0) + 1e-6, `${line.wide}`);
    assert.strictEqual(lines.map(says).join('').replace(/ /g, ''), words.replace(/ /g, ''));
  }
  assert.deepStrictEqual(all('up-to-date '.repeat(12).trim()).length, 2);
  // The least there is between two of them, by trying all there are.
  const cost = (from, to) => (to - from > 4 ? null : (4 - (to - from)) ** 2 + (to % 5));
  const every = (n) => (n ? [1, 2, 3, 4].filter((k) => k <= n).flatMap((k) => every(n - k).map((c) => [...c, [n - k, n]])) : [[]]);
  const sum = (c) => c.reduce((s, [a, b]) => s + cost(a, b), 0);
  assert.strictEqual(sum(cuts(11, cost)), Math.min(...every(11).map(sum)));
  assert.deepStrictEqual(cuts(0, cost), []);
});

test('words of other languages are found as they were written, and drawn with letters there are', async () => {
  const body = [
    'Žluťoučký kůň úpěl ďábelské ódy, łódź i jaźń, őrült nagy fű, ığdır, ăâîșț', 'Привет, мой друг! Как дела? Щука ёжик їжак', 'Καλημέρα κόσμε, Άνοιξη και θάλασσα', '“Ça va?” — «été», „Grüße“, ¿qué?, œuvre… 5 € ½',
    'Ein 🌸, ein ❤️, 👩‍👩‍👧 und 🇩🇪, ⭐ ☃', '今日は雨。 静かな 夜', 'שלום עולם', 'Tiếng Việt đẹp quá', 'a\u00adb\u200bc and ﬁ ② ™ → ∞', '⁇ ⸮ \ud83d',
  ].join('\n\n');
  const { pages } = await bookOf([text(body, { title: 'Łódź, Привет, 今日' })]);
  const inside = pages.slice(2, -1);
  const found = inside.flatMap((p) => linesOn(p).slice(1)).join(' ');
  assert.deepStrictEqual(wordsIn(found).slice(3 + 3), wordsIn(body.normalize('NFC')).map((w) => w.toWellFormed()));
  const drawn = inside.flatMap((p) => linesOn(p, { drawn: true })).join(' ');
  assert.ok(!/[\0\x7f-\x9f]|undefined/.test(drawn), drawn);
  // The only question marks are those somebody asked with.
  assert.deepStrictEqual(drawn.match(/\S*\?\S*/g), ['dela?', 'va?”', '¿qué?,', '??']);
  for (const as of ['Privet, moy drug! Kak dela? Shchuka', 'yizhak', '<S75><S97><S108><S104>', '“Ça va?” — «été», „Grüße“, ¿qué?, œuvre… 5 € ½', 'Ein <Z95>, ein <S169>, <Z95> und <Z95>, <Z72> <Z100>', 'łód', 'abc and fi 2 ™ <S174> <S165>']) {
    assert.ok(drawn.replace(/ +/g, ' ').includes(as), `${as} in ${drawn}`);
  }
  // Of a language nobody can write here three dots are left, for however many words there are.
  assert.strictEqual(inside.flatMap((p) => linesOn(p, { drawn: true })).filter((l) => l === '…').length, 2);
});

test('quotation marks that were only typed are those of a book', async () => {
  const { pages } = await bookOf([text(`"It's 'mine'," said the '90s lamp, "isn't it?"\n('Twas a "gift" - "really".)\n—"No."`, { title: `"Mine", or the moth's` })]);
  assert.deepStrictEqual(linesOn(pages[2]).slice(1), ['“Mine”, or the moth’s', '22 December 2026', '“It’s ‘mine’,” said the ’90s lamp, “isn’t it?”', '(’Twas a “gift” - “really”.)', '—“No.”']);
});

test('a letter has a few marks at most, however many are piled on it', async () => {
  const marked = async (many) => linesOn((await bookOf([text(`x${'\u0301'.repeat(many)}`, { title: 'Marks' })])).pages[2], { drawn: true }).join('').split('´').length - 1;
  assert.deepStrictEqual([await marked(1), await marked(2), await marked(4), await marked(5), await marked(3000)], [1, 2, 4, 4, 4]);
});

test('what was made while the clock was far off is in the book as well', async () => {
  const { pages } = await bookOf([text('Oh.', { title: 'Late', at: 8e15 })], { from: day(8e15), until: day(8e15) });
  assert.ok(linesOn(pages[2]).join(' ').includes(`Late ${day(8e15)}`), linesOn(pages[2]).join(' '));
});

test('a painting is there to the pixel, the smallest and the largest, in its frame and within the page', async () => {
  const grid = (wide, tall) => Array.from({ length: tall }, (_, y) => Array.from({ length: wide }, (_x, x) => '01.'[(x * 7 + y * 3) % 3]).join(''));
  for (const rows of [['1'], grid(24, 24), grid(24, 1), grid(1, 24), grid(8, 8), grid(13, 17), ['17']]) {
    const { pages } = await bookOf([painting(rows)]);
    assert.strictEqual(pages.length, 4);
    // Four grains of three points are its frame on each side, and two more its shade.
    const [picture] = pages[2].pictures;
    const size = (picture.wide / 3 - 10) / rows[0].length;
    assert.ok(Number.isInteger(size) && size >= 3, `${size}`);
    assert.strictEqual(picture.tall / 3 - 10, size * rows.length);
    shows(picture, [rows[0].length * size, rows.length * size], [4, 4, 3], (x, y) => ({ 0: '#8fd3ef', 1: '#e2544c' }[rows[Math.floor(y / size)][Math.floor(x / size)]] || '#f7efe0'));
    assert.ok(picture.x > 40 && picture.x + picture.wide < 380 && picture.foot > 100 && picture.foot + picture.tall < 550);
  }
});

test('a postcard has its picture, wherever it is from, and all that it says', async () => {
  for (const scene of W.SCENES) {
    const card = work('postcard', { scene, tale: 'There are two palms here. '.repeat(scene === 'island' ? 70 : 1).trim(), title: 'The end of the map' });
    const { pages } = await bookOf([card]);
    const { palette, rows } = C.picture(card);
    const [wide, tall] = [3 * rows[0].length, 3 * rows.length];
    // Its stamp lies on the right upper corner of it.
    shows(pages[2].pictures[0], [wide, tall], [0, 0, 3], (x, y) => (x > wide - 18 && y < 20 ? null : palette[rows[Math.floor(y / 3)][Math.floor(x / 3)]]));
    const inside = pages.slice(2, -1).flatMap((p) => linesOn(p).slice(1));
    assert.deepStrictEqual(wordsIn(inside.join(' ')), wordsIn(`The end of the map 22 December 2026 ${card.tale}`));
  }
});

test('a tune has every note at its height, however high or low, and none is cut off', () => {
  const [ink, line, paper] = ['#000001', '#000002', '#000003'];
  const HEAD = ['.xxxx', 'xxxxx', 'xxxx.'];
  /** The places of the heads on a stave, by the row of its lowest line. */
  const heads = ({ draw, foot, wide, tall }) => {
    const { cells } = draw();
    const is = (x, y) => cells[y * wide + x] === ink;
    const out = [];
    for (let y = 0; y + 3 <= tall; y++) for (let x = 17; x + 5 <= wide; x++) if (HEAD.every((r, j) => [...r].every((c, i) => c !== 'x' || is(x + i, y + j))) && !is(x, y)) out.push([x, foot - (y + 1)]);
    return out.sort(([a], [b]) => a - b).map(([, high]) => high);
  };
  const all = [3, 4, 5, 6].flatMap((o) => [...'CDEFGAB'].map((c) => `${c}${o}`));
  // From E4 on the lowest line on, each step of the scale is two rows further up.
  const high = (pitch) => 2 * (all.indexOf(pitch) - all.indexOf('E4'));
  const many = [...all, ...all.toReversed()].map((p) => [p, 4]);
  const drawn = staves({ notes: many }, 200, { ink, line, paper });
  assert.deepStrictEqual(drawn.flatMap(heads), many.map(([p]) => high(p)));
  // A sharp or a flat stands on the line of its note, and a rest makes none. All low or all high, it is written an octave off.
  assert.deepStrictEqual(staves({ notes: [['F#4', 4], ['rest', 8], ['Bb4', 2]] }, 200, { ink, line, paper }).flatMap(heads), [high('F4'), high('B4')]);
  assert.deepStrictEqual(staves({ notes: [['C3', 4], ['G3', 1]] }, 200, { ink, line, paper }).flatMap(heads), [high('C4'), high('G4')]);
  assert.deepStrictEqual(staves({ notes: [['A6', 4], ['C6', 1]] }, 200, { ink, line, paper }).flatMap(heads), [high('A5'), high('C5')]);
  // Any note there is, with a sharp or a flat, and of any length, has as much ink as the others that are like it: nothing of it is beyond its stave.
  for (const sign of ['', '#', 'b']) for (const long of [1, 2, 3, 4, 6, 8]) {
    const much = all.map((p) => { const [s] = staves({ notes: [['C3', 1], ['E4', 1], ['F5', 1], [p[0] + sign + p[1], long], ['B6', 1]] }, 200, { ink, line, paper }); drawn.push(s); return s.draw().cells.filter((c) => c === ink).length; });
    const middle = all.indexOf('B4');
    assert.deepStrictEqual([new Set(much.slice(0, middle)).size, new Set(much.slice(middle)).size], [1, 1], `${sign} ${long}: ${much}`);
  }
  for (const s of drawn) assert.ok(s.wide <= 200 && s.draw().cells.length === s.wide * s.tall && s.draw().cells.every((c) => [ink, line, paper].includes(c)));
});

test('a tune of one note, and one of all there can be, with long rests, takes the pages it needs', async () => {
  const most = Array.from({ length: W.LIMITS.feast.tuneNotes }, (_, i) => (i % 5 === 3 ? ['rest', 8] : [`${'CDEFGAB'[(i * 5) % 7]}${['', '#', 'b'][i % 3]}${3 + (i % 4)}`, [1, 2, 3, 4, 6, 8][i % 6]]));
  for (const [notes, takes] of [[[['A4', 8]], 1], [[['rest', 8], ['B6', 1]], 1], [most, 2]]) {
    const { pages } = await bookOf([tune(notes, { title: 'Hum' })]);
    assert.strictEqual(pages.length - 3, takes);
    assert.deepStrictEqual(linesOn(pages[2]).slice(1), ['Hum', 'for the flute, 22 December 2026']);
    // Its staves, and at the end what it is played on, all of them over the number.
    for (const { pictures } of pages.slice(2, -1)) for (const { x, foot, wide } of pictures) assert.ok(foot > 74 && x >= 57 && x + wide <= 363, `${x}, ${foot}`);
  }
});

test('a title of any length, and a name of any, are whole and within the page', async () => {
  const title = 'What the lamp said to the moth, and what the moth said back, on the longest night of all';
  const { pages } = await bookOf([text('Oh.', { title }), painting(['01'], { title }), tune([['C4', 1]], { title: 'x'.repeat(5000) })], { name: 'Wolfeschlegelsteinhausen' });
  for (const p of pages.slice(2, 4)) assert.strictEqual(linesOn(p).slice(1).join(' ').startsWith(title), true);
  assert.strictEqual(linesOn(pages[4]).slice(1, -1).join(''), `${'x'.repeat(200)}…`);
  assert.deepStrictEqual(linesOn(pages[0]).slice(0, 2), ['Wolfeschlegelsteinhausen', 'Wolfeschlegelsteinhausen']);
  for (const { says } of pages) for (const [, x] of says.matchAll(/^([\d.-]+) [\d.]+ Td$/gm)) assert.ok(Number(x) > 40, x);
});

test('a work that is broken is left out, and the book is made without it', async () => {
  const good = text('Whole.', { title: 'Good' });
  const bad = [
    text('x', { at: 1e300 }), { ...good, kind: 'script' }, { ...good, body: 7 }, { ...good, title: null }, painting(['00'], { palette: null }), painting(['00', '0']),
    tune([['H9', 3]]), tune([['C4', 5]]), work('postcard', { scene: 'cellar', tale: 'x' }),
  ];
  const { pages, logs } = await bookOf([...bad.slice(0, 5), good, ...bad.slice(5)]);
  assert.strictEqual(linesOn(pages.at(-1))[0], '1 work by Pontu');
  assert.deepStrictEqual(linesOn(pages[2]).slice(1), ['Good', '22 December 2026', 'Whole.']);
  assert.strictEqual(pages.length, 4);
  assert.strictEqual(logs.length, bad.length, logs.join('\n'));
});

test('the loop goes round between any two works, one book is bound after the other, and none for somebody who has gone', async () => {
  let turns = 0;
  let going = true;
  const beat = () => { turns++; if (going) setImmediate(beat); };
  beat();
  const works = Array.from({ length: 30 }, (_, i) => (i % 2 ? painting(Array(24).fill('01'.repeat(12))) : text('Puddles. '.repeat(300))));
  const seen = [];
  const one = (of, more) => bind({ who, works, day: (at) => { seen.push([of, turns]); return day(at); }, today: '2026-12-24', log: () => { } }, more);
  // The second goes away with its third work, and the last before anything.
  const all = await Promise.all([one('a'), one('b', { gone: () => seen.filter(([of]) => of === 'b').length === 3 }), one('c'), one('d', { gone: () => true })]);
  going = false;
  assert.deepStrictEqual(all.map((b) => b && b.length > 1000), [true, null, true, null]);
  assert.strictEqual(seen.map(([of]) => of).join(''), `${'a'.repeat(30)}bbb${'c'.repeat(30)}`);
  seen.forEach(([, n], i) => assert.ok(!i || n > seen[i - 1][1], `${i}`));
});

// ---- its diary ---------------------------------------------------------------------------------------------------------------

/** '2026-12-24' as it is written there. */
const dated = (d) => new Date(`${d}T00:00:00Z`).toLocaleDateString('en-GB', { day: 'numeric', month: 'long', year: 'numeric', timeZone: 'UTC' });
/** So many days one after the other, the last of them on Christmas Eve, and what [of] says of each. */
const daysOf = (many, of = () => ({})) => Array.from({ length: many }, (_, i) => ({ day: day(Date.UTC(2026, 11, 24) - (many - 1 - i) * DAY), kind: KINDS[i % KINDS.length], line: `I counted to ${i + 1}.`, ...of(i) }));
/** What is written on a page, but for its number: each line, whether it is in red, and where it begins, from the left lower corner on. */
function writtenOn(page) {
  const says = linesOn(page);
  return [...page.says.matchAll(/^([\d.]+) ([\d.]+) ([\d.]+) rg\nBT\n.*?^([\d.-]+) ([\d.-]+) Td$.*?^ET$/gms)].map(([, r, g, b, x, y], i) => ({ says: says[i], red: r - Math.max(g, b) > 0.3, x: Number(x), y: Number(y) })).slice(1);
}
/** The days on these pages: the date of each, all that stands under it, how many lines that takes, the pages it is on, and the pictures beside it. */
function daysOn(pages) {
  const out = [];
  pages.forEach((page, n) => writtenOn(page).forEach((l, i, all) => {
    if (l.red && !(i && all[i - 1].red)) out.push({ date: [], says: [], on: new Set(), beside: page.pictures.filter((p) => p.foot < l.y && p.foot + p.tall > l.y) });
    const d = out.at(-1);
    d.on.add(n);
    d[l.red ? 'date' : 'says'].push(l.says);
  }));
  return out.map((d) => ({ date: d.date.join(' '), says: d.says.join(' '), lines: d.date.length + d.says.length, on: [...d.on], beside: d.beside }));
}
const read = (days) => days.map(({ date, says }) => [date, says]);

test('after its works comes its diary: a page that says so, and its days from the first to the last, each under its date in red', async () => {
  const diary = [
    { day: '2026-10-12', kind: 'stormy', line: 'Rain all day. You came back at four.' },
    { day: '2026-11-02', kind: 'calm', line: 'I am home, and the silo has not moved.', story: 'I was by the sea for three days. "Who are you?" asked a gull. One day I found a shell.' },
    { day: '2026-12-24', kind: null, line: "It's late, and the lamps are on." },
  ];
  const { pages } = await bookOf([text('One drop.', { title: 'Rain' }), painting(['01'])], { diary });
  assert.strictEqual(pages.length, 7);
  assert.strictEqual(linesOn(pages[1]).join(' '), 'Pontu Everything it has made, from the first to the last, and its diary');
  assert.strictEqual(linesOn(pages[4]).join(' '), 'Its diary What it wrote about its days');
  assert.strictEqual(linesOn(pages[5])[0], '6', 'and the number of a page goes on being that a reader of PDFs gives it');
  assert.deepStrictEqual(read(daysOn([pages[5]])), [
    ['12 October 2026', 'Rain all day. You came back at four.'],
    ['2 November 2026', 'I am home, and the silo has not moved. I was by the sea for three days. “Who are you?” asked a gull. One day I found a shell.'],
    ['24 December 2026', 'It’s late, and the lamps are on.'],
  ]);
  assert.deepStrictEqual(linesOn(pages[6]), ['2 works by Pontu', '1 text and 1 painting,', 'and 3 days in its diary', 'Bound for its person on 24 December 2026']);
});

test('one that has only written has a book of its diary, and one that has only made something has none in its', async () => {
  const { pages } = await bookOf([], { diary: daysOf(1) });
  assert.deepStrictEqual(pages.slice(1).map((p) => linesOn(p).join(' ')), ['Pontu Its diary, from the first day to the last', '3 24 December 2026 I counted to 1.', '1 day in the diary of Pontu Bound for its person on 24 December 2026']);
  assert.strictEqual(linesOn((await bookOf([], { diary: daysOf(2) })).pages.at(-1))[0], '2 days in the diary of Pontu');
  assert.strictEqual(linesOn((await bookOf([text('Oh.')], { diary: daysOf(1) })).pages.at(-1))[1], 'and 1 day in its diary');
  for (const diary of [undefined, []]) {
    const all = (await bookOf([text('Oh.')], { diary })).pages;
    assert.deepStrictEqual([all.length, linesOn(all[1]).join(' '), all.some((p) => /diary/.test(linesOn(p).join(' ')))], [4, 'Pontu Everything it has made, from the first to the last', false]);
  }
});

test('a special day says what it was', async () => {
  const all = [
    [{ name: 'Christmas Day', years: 0 }, ', Christmas Day'], [{ name: '', years: 1 }, ', one year since we met'], [{ name: "New Year's Eve", years: 2 }, ', New Year’s Eve, two years since we met'],
    [{ name: '', years: 13 }, ', 13 years since we met'], [{}, ''], [{ name: 'the longest night of the year', years: 12 }, ', the longest night of the year, twelve years since we met'],
  ];
  const diary = daysOf(all.length, (i) => all[i][0]);
  const days = daysOn((await bookOf([], { diary })).pages.slice(2, -1));
  assert.deepStrictEqual(read(days), diary.map((d, i) => [dated(d.day) + all[i][1], d.line]));
});

test('that it goes on a trip, and why, is a paragraph of its own after its line, and before the story of the last one', async () => {
  const all = [
    [{ line: 'My bundle is packed.', goes: { to: 'sea', why: 'It is so wide.' } }, ['My bundle is packed.', 'I have made up my mind to go to the sea. It is so wide.']],
    [{ line: 'I am home.', goes: { to: 'mountains', why: '"Snow!"' }, story: 'I was by the sea. It was wide.' }, ['I am home.', 'I have made up my mind to go to the mountains. “Snow!”', 'I was by the sea. It was wide.']],
    // A day on which it has written nothing else is one, too.
    [{ line: '', goes: { to: 'woods', why: null } }, ['I have made up my mind to go to the woods.']],
    [{ line: null, goes: { to: 'woods', why: ' \n' }, story: 'I was in the snow.' }, ['I have made up my mind to go to the woods.', 'I was in the snow.']],
  ];
  const { pages } = await bookOf([], { diary: daysOf(all.length, (i) => all[i][0]) });
  const lines = writtenOn(pages[2]).filter((l) => !l.red);
  const paragraphs = all.flatMap(([, its]) => its);
  assert.deepStrictEqual(lines.map((l) => l.says), paragraphs, 'none of these is longer than a line');
  assert.deepStrictEqual(lines.map((l) => l.x), all.flatMap(([, its]) => its.map((_, i) => (i ? 58 + 16 : 58))), 'each but the first of a day begins further in');
  assert.strictEqual(linesOn(pages.at(-1))[0], '4 days in the diary of Pontu');
});

test('each day has its flower in the margin, in the colour the garden has it', async () => {
  const kinds = [...KINDS, null];
  const days = daysOn((await bookOf([], { diary: daysOf(3 * kinds.length, (i) => ({ kind: kinds[i % kinds.length] })) })).pages.slice(2, -1));
  /** Its colours, those there is most of first. */
  const coloursOf = ({ across, at, wide, tall }) => {
    const many = new Map();
    for (let y = 0; y < (across * tall) / wide; y++) for (let x = 0; x < across; x++) many.set(at(x, y), (many.get(at(x, y)) || 0) + 1);
    return [...many].sort(([, a], [, b]) => b - a).map(([c]) => c);
  };
  /** Which of these a colour is: by its largest and its smallest part, and by where between them the third is. */
  const nameOf = (colour) => {
    const [r, g, b] = [1, 3, 5].map((i) => parseInt(colour.slice(i, i + 2), 16));
    const most = Math.max(r, g, b);
    if (most - Math.min(r, g, b) < 0.16 * most) return 'white';
    if (most === g && g - r > 20) return 'green';
    if (most === b) return r > g ? 'purple' : 'blue';
    return g - b > 0.55 * (r - b) ? 'yellow' : 'red';
  };
  const looks = days.map(({ beside }) => {
    assert.strictEqual(beside.length, 1);
    const [it] = beside;
    // Beside what is written, on the paper still, and no other is in its place.
    assert.ok(it.x + it.wide <= 58 || it.x >= 419.53 - 58, `${it.x}`);
    assert.ok(it.x > 12 && it.x + it.wide < 419.53 - 12, `${it.x}`);
    return coloursOf(it).filter((c) => c !== '#fff8e6');
  });
  for (const [i, colours] of looks.entries()) assert.deepStrictEqual(colours, looks[i % kinds.length], 'the same for the same kind');
  assert.deepStrictEqual(kinds.map((_, i) => nameOf(looks[i].find((c) => nameOf(c) !== 'green') || looks[i][0])), ['purple', 'red', 'yellow', 'blue', 'white', 'green']);
  assert.ok(looks.every((colours) => colours.some((c) => nameOf(c) === 'green')), 'and each has its stem');
  for (const [a, b] of days.slice(1).map((d, i) => [days[i], d])) if (a.on[0] === b.on[0]) assert.ok(a.beside[0].foot >= b.beside[0].foot + b.beside[0].tall, 'one under the other');
});

test('no day is torn that fits on a page, nothing of one is lost, and no page is left with a line or two', async () => {
  const words = 'The rain made rings, and every ring ran into the next one, and nobody was in anybody’s way, for once and for all. '.split(' ');
  const some = (from, long) => { let out = `${from}.`; for (let i = from; ; i++) { const next = `${out} ${words[i % words.length]}`.trim(); if (next.length > long) return out; out = next; } };
  for (const many of [1, 2, 7, 8, 9, 16, 60]) for (const of of [
    (i) => ({ line: some(i, 12) }), (i) => ({ line: some(i, DIARY_MAX) }), (i) => ({ line: some(i, 10 + ((i * 37) % (DIARY_MAX - 10))), story: i % 6 === 5 ? some(i, STORY_MAX) : '' }), (i) => ({ line: '', story: some(i, STORY_MAX) }),
    (i) => ({ line: some(i, DIARY_MAX), goes: { to: 'sea', why: some(i, WHY_MAX) }, story: some(i, STORY_MAX) }),
  ]) {
    const diary = daysOf(many, of);
    const pages = (await bookOf([], { diary })).pages.slice(2, -1);
    const days = daysOn(pages);
    assert.deepStrictEqual(read(days), diary.map((d) => [dated(d.day), [d.line, d.goes && `I have made up my mind to go to the sea. ${d.goes.why}`, d.story].filter(Boolean).join(' ')]));
    assert.ok(days.every((d) => d.on.length === 1), `${many}`);
    const most = Math.max(...days.map((d) => d.lines));
    for (const [n, page] of pages.entries()) {
      const lines = writtenOn(page);
      for (const { x, y } of lines) assert.ok(x >= 58 && y > 74 && y < 595.28 - 60, `${x}, ${y}`);
      if (n) assert.ok(lines.length >= 4, `${lines.length} lines on page ${n + 1} of ${pages.length}`);
      if (n < pages.length - 1) assert.ok(lines.at(-1).y - 74 < 15.5 * (most + 2), `no more is left free on page ${n + 1} of ${pages.length} than the longest day takes`);
    }
  }
});

test('whatever is in a line of its diary, it is on its day, in letters there are, and within the page', async () => {
  const odd = [
    'Žluťoučký kůň, Привет, Καλημέρα!', 'Ein 🌸, ein ❤️, ⭐ ☃', '今日は雨。', 'שלום עולם', 'שלום, wind.', 'one\nline\r\n\tand no more', '"Mine", said the \'90s lamp.', `x${'\u0301'.repeat(200)}`, 'half a \ud83d pair', '\u202eback\u202c \u0007bell',
  ];
  const long = ['W'.repeat(DIARY_MAX), `so ${'a'.repeat(DIARY_MAX - 3)}`, 'щ'.repeat(DIARY_MAX)];
  const diary = daysOf(odd.length + long.length, (i) => ({ line: [...odd, ...long][i] }));
  const { pages } = await bookOf([], { diary });
  const inside = pages.slice(2, -1);
  assert.deepStrictEqual(daysOn(inside).slice(0, odd.length).map((d) => wordsIn(d.says)), diary.slice(0, odd.length).map((d) => wordsIn(d.line.normalize('NFC').toWellFormed().replace('"Mine",', '“Mine”,').replace("'90s", '’90s'))));
  assert.deepStrictEqual(daysOn(inside).slice(odd.length).map((d) => d.says.replace(/ /g, '')), long.map((l) => l.replace(/ /g, '')));
  const drawn = inside.flatMap((p) => linesOn(p, { drawn: true })).join(' ');
  assert.ok(!/[\0-\x09\x0b-\x1f\x7f-\x9f]|undefined/.test(drawn), drawn);
  assert.ok(drawn.includes('Privet, <S75>') && drawn.includes('… wind.'), drawn);
});

test('a day of nonsense is no longer than any other could be, or not there', async () => {
  const [first, last] = daysOf(2);
  const none = ['', '   ', '\n\t\n', '\u200b\u200d'].map((line) => ({ ...first, line, goes: null, story: line }));
  const { pages } = await bookOf([], { diary: [...none, first, { ...first, line: 'x'.repeat(4_000_000), story: 'y '.repeat(2_000_000) }, { ...first, line: 'Ĳ'.repeat(5000), goes: { to: 'sea', why: 'z '.repeat(2_000_000) }, story: '㏂ '.repeat(5000) }, last] });
  const inside = pages.slice(2, -1);
  const days = daysOn(inside);
  assert.deepStrictEqual([days.length, read(days)[0], read(days).at(-1)], [4, [dated(first.day), first.line], [dated(last.day), last.line]]);
  assert.strictEqual(linesOn(pages.at(-1))[0], '4 days in the diary of Pontu');
  assert.match(days[1].says, /^x[x ]+… y( y)+ ?…$/);
  assert.ok(inside.length < 8, `${inside.length}`);
  for (const p of inside) for (const { x, y } of writtenOn(p)) assert.ok(x >= 58 && y > 74 && y < 595.28 - 60, `${x}, ${y}`);
  // Who has written nothing but that has no diary.
  const { pages: other } = await bookOf([text('Oh.')], { diary: none });
  assert.deepStrictEqual([other.length, linesOn(other.at(-1))[0]], [4, '1 work by Pontu']);
});

test('ten years of days are bound in no time, and into a small book, and the loop goes round meanwhile', async () => {
  const many = 3650;
  const line = (i) => `${i}. ${'The lamp and I counted the moths. '.repeat(9)}`;
  const diary = daysOf(many, (i) => ({ line: line(i).slice(0, DIARY_MAX).trim(), story: i % 7 ? '' : line(i).slice(0, STORY_MAX).trim() }));
  let [turns, going] = [0, true];
  const beat = () => { turns++; if (going) setImmediate(beat); };
  beat();
  const { user } = process.cpuUsage();
  const pdf = await bind({ who, works: [], diary, called: calledIn(diary), day, today: '2026-12-24', log: () => { } });
  const took = (process.cpuUsage().user - user) / 1000;
  going = false;
  const { pages } = opened(pdf);
  const days = daysOn(pages.slice(2, -1));
  assert.deepStrictEqual([days.length, days.every((d) => d.on.length === 1), linesOn(pages.at(-1))[0]], [many, true, `${many} days in the diary of Pontu`]);
  assert.ok(pdf.length < 1_000_000, `${pdf.length} bytes`);
  assert.strictEqual(pdf.toString('latin1').match(/\/Subtype \/Image/g).length, 1 + 3 + KINDS.length + 1, 'its cover, the flowers of its title page and of its days, each once, and itself on the last page');
  assert.ok(turns > pages.length + many / 10, `${turns} turns`);
  // Of the processor's own time: a machine with much else to do is no slower by that.
  assert.ok(took < 15_000, `${took} ms`);
  // Nobody waits for it any more, in the middle of that.
  let asked = 0;
  assert.strictEqual(await bind({ who, works: [], diary, called: calledIn(diary), day, today: '2026-12-24', log: () => { } }, { gone: () => ++asked === 40 }), null);
  assert.strictEqual(asked, 40);
});

test('a file is called what its buddy is called, as far as that is a name for a file', () => {
  const names = { Pontu: 'Pontu', 'Zoë': 'Zoe', 'Bjørn': 'Bjorn', 'Æsa': 'Aesa', 'Þorin': 'Thorin', 'Łuna': 'Luna', 'Groß': 'Gross', 'Ðuro': 'Duro', '../../etc/passwd': 'etc passwd', 'a"b\r\nSet-Cookie: x': 'a b Set Cookie x', con: 'buddy con', 'LPT1': 'buddy LPT1', '': 'buddy', '今日': 'buddy', '...': 'buddy', 'Little Bo Peep': 'Little Bo Peep', ['x'.repeat(300)]: 'x'.repeat(40) };
  for (const [name, is] of Object.entries(names)) assert.strictEqual(fileName(name), `${is}.pdf`);
});

const has = (command) => !spawnSync(command, ['-v']).error;
test('another reader opens it, and finds its words', { skip: !has('pdftotext') && 'there is no pdftotext here' }, async () => {
  const file = path.join(scratch(), 'book.pdf');
  fs.writeFileSync(file, (await bookOf([text('Eleven steps to the well.\nTwelve, if I look at the moon.', { title: 'Counting' }), text('Žluťoučký kůň, Привет, 今日は', { title: 'Łódź' }), painting(['01'], { title: 'Two' })])).pdf);
  const r = spawnSync('pdftotext', ['-layout', '-enc', 'UTF-8', file, '-'], { encoding: 'utf8' });
  assert.deepStrictEqual([r.status, r.stderr], [0, '']);
  for (const words of ['Pontu', 'Counting', 'Eleven steps to the well.', 'Twelve, if I look at the moon.', 'Žluťoučký kůň, Привет, 今日は', 'Łódź', '3 works by Pontu']) assert.ok(r.stdout.normalize('NFC').includes(words), `${words} in ${r.stdout}`);
});

// ---- on a server ---------------------------------------------------------------------------------------------------------------

const get = (w, q, method = 'GET') => new Promise((ok, no) => {
  const req = http.request(`${w.base}/v1/garden/book${q}`, { method }, (res) => {
    const got = [];
    res.on('data', (d) => got.push(d)).on('end', () => { const body = Buffer.concat(got); ok({ status: res.statusCode, headers: res.headers, body, error: res.statusCode === 200 ? null : JSON.parse(body).error }); }).on('error', no);
  }).on('error', no);
  req.end();
});
const poem = (title, more) => ({ ok: true, work: { kind: 'text', title, body: `All about ${title}.`, building: 'library', size: 'snack' }, usage: USAGE, ...more });

test('each buddy of the family has its book from its first work on, with its own works only', async () => {
  const w = await setup({ talker: fakeTalker([poem('rain'), poem('snow', { usage: { inputTokens: 5_000_000, outputTokens: 0 } })]) });
  const treat = async () => { assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true })).status, 202); await w.hub.settle(); };
  const titles = async (generation) => { const r = await get(w, `?generation=${generation}`); assert.strictEqual(r.status, 200); return opened(r.body).pages.flatMap((p) => linesOn(p)).filter((l) => /^All about/.test(l)); };
  try {
    for (const q of ['', '?generation=1', '?generation=', '?generation=__proto__', '?generation=0']) assert.strictEqual((await get(w, q)).status, 404, q);
    const { name } = (await w.call('POST', '/v1/buddy/hatch', { client: 'desktop', tz: 'Pacific/Kiritimati' })).body.buddy;
    const none = await get(w, '?generation=1');
    assert.deepStrictEqual([none.status, none.error], [409, 'it has made nothing yet']);
    assert.strictEqual((await get(w, '?generation=2')).status, 404);
    assert.strictEqual((await get(w, '?generation=1', 'POST')).status, 405);

    await treat();
    const first = await get(w, '?generation=1');
    const { 'content-type': type, 'content-disposition': kept, 'x-content-type-options': sniff, 'cache-control': cache, 'content-length': long } = first.headers;
    assert.deepStrictEqual([first.status, type, kept, sniff, cache, Number(long)], [200, 'application/pdf', `attachment; filename="${fileName(name)}"`, 'nosniff', 'no-store', first.body.length]);
    // It is a day later where its person is.
    const { pages } = opened(first.body);
    assert.deepStrictEqual([linesOn(pages[0]).at(-1), linesOn(pages[2])[2], linesOn(pages[3]).at(-1)], ['23 December 2026 until today', '23 December 2026', 'Bound for its person on 23 December 2026']);
    await treat();
    assert.deepStrictEqual(await titles(1), ['All about rain.', 'All about snow.']);

    w.at(NEXT_DAY);
    const child = (await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).body.buddy.name;
    assert.strictEqual((await get(w, '?generation=2')).status, 409);
    w.talker.next.push(poem('hail'));
    await treat();
    assert.deepStrictEqual([await titles(1), await titles(2)], [['All about rain.', 'All about snow.'], ['All about hail.']]);
    const covers = await Promise.all([1, 2].map(async (n) => linesOn(opened((await get(w, `?generation=${n}`)).body).pages[0]).filter((_, i) => i % 2)));
    assert.deepStrictEqual(covers, [[name, '23 December 2026 to 24 December 2026'], [child, '24 December 2026 until today']]);
    const { family } = (await w.call('GET', '/v1/garden')).body;
    assert.deepStrictEqual(family.map((m) => m.works), [2, 1]);
  } finally { await w.close(); }
});

test('from its first evening on it has a book, with what it wrote then, whether it has made anything or not', async () => {
  const thoughts = { ok: true, usage: USAGE, thoughts: { diary: 'I counted the clouds.', mind: [], wish: null, spot: null, pastime: null, home: null, idea: null, make: false, calls: null, letter: null, name: null } };
  const w = await timed({ readPlan: () => plan(30, 40), talker: fakeTalker(Array(4).fill(thoughts)) });
  const cover = async () => (await w.call('GET', '/v1/buddy/sheet?of=cover&generation=1')).status;
  const diary = async () => (await w.call('GET', '/v1/garden')).body.family.map((m) => [m.works, m.diary]);
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.tick();
    assert.deepStrictEqual([(await get(w, '?generation=1')).status, await cover(), await diary()], [409, 404, [[0, 0]]]);
    w.to(T0 + 12 * 60 * MIN);
    await w.tick();
    assert.deepStrictEqual(await diary(), [[0, 1]]);
    const { status, body } = await get(w, '?generation=1');
    assert.deepStrictEqual([status, await cover()], [200, 200]);
    const { pages } = opened(body);
    const [today] = daysOn([pages[2]]);
    assert.deepStrictEqual([pages.length, today.date, today.says, linesOn(pages[3]).at(-1)], [4, '22 December 2026', 'I counted the clouds.', 'Bound for its person on 22 December 2026']);
  } finally { await w.close(); }
});

/** What is in one of its files, and these [values] in files of those names. */
const load = (dataDir, name) => JSON.parse(fs.readFileSync(file(dataDir, name), 'utf8'));
const write = (dataDir, values) => { for (const [name, value] of Object.entries(values)) fs.writeFileSync(file(dataDir, name), JSON.stringify(value)); };
/** What is under each date in the diary of that one, by its book. */
const diaryIn = async (w, generation = 1) => {
  const r = await get(w, `?generation=${generation}`);
  assert.strictEqual(r.status, 200, r.error);
  const { pages } = opened(r.body);
  const title = pages.findIndex((p) => linesOn(p)[0] === 'Its diary');
  return read(daysOn(pages.slice(title < 0 ? 2 : title + 1, -1)));
};
/** A family of two in a folder of its own: the second hatched on 23 December 2026, and the first has made something. */
async function twoOfThem() {
  const dataDir = scratch();
  const w = await setup({ dataDir, talker: fakeTalker([poem('rain', { usage: { inputTokens: 5_000_000, outputTokens: 0 } })]) });
  await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
  await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true });
  await w.hub.settle();
  w.at(NEXT_DAY);
  assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
  await w.close();
  return { dataDir, state: load(dataDir, 'state.json') };
}

test('in a diary are the days that one of the family wrote about itself, the stories it told, and where it went, whatever else is in the file', async () => {
  const { dataDir, state } = await twoOfThem();
  state.family[0].bornAt = state.hatch.at = T0 - 60 * DAY;
  state.hatch.day = '2025-12-24';
  const written = (d, more) => ({ day: d, bed: 0, kind: 'calm', ...more });
  state.days = [
    written('2026-11-30', { line: 'One.', by: 1 }), written('2026-12-01', { line: '', by: 1 }), written('2026-12-02', { turns: 9 }), written('2026-12-03', { line: 'Whose is this?' }),
    // It told a story, and nobody asked it about that day.
    written('2026-12-10', { story: 'I was in the woods.' }), written('2026-12-21', { kind: 'special', line: 'Two.', by: 1, story: 'I was in the mountains.' }),
    // It made up its mind to go there, and wrote no more than that. Who has written a line of a day has made up its mind on it as well.
    written('2026-12-12', { goes: { to: 'mountains', why: 'I miss the snow.' } }), written('2026-12-13', { line: '', goes: { to: 'nowhere', why: 'No.' } }),
    // On the day its egg hatched it had told one as well. The line is by its child.
    written('2026-12-23', { kind: 'special', line: 'Three.', by: 2, story: 'I was by the sea.' }), written('2026-12-24', { kind: 'special', line: 'Four.', by: 2, goes: { to: 'sea', why: null } }), written('2026-12-25', { kind: null, line: 'Five.', by: 2 }),
    7, null, 'x', [], {}, written('soon', { line: 'No.', by: 1 }), written('2026-12-15', { kind: 'odd', line: 'No.', by: 1 }), written('2026-12-16', { line: 7, by: 1, story: {} }), written('2026-12-17', { line: 'No.', by: 'x' }), written('2026-12-18', { line: ' \n', by: 1 }),
    written('2040-05-05', { line: 'No.', by: 2 }),
  ];
  write(dataDir, { 'state.json': state, 'state.backup.json': state });
  const w = await setup({ dataDir, start: NEXT_DAY + 2 * DAY });
  const book = async (generation) => { const r = await get(w, `?generation=${generation}`); assert.strictEqual(r.status, 200); return opened(r.body).pages; };
  try {
    const [old, young] = [await book(1), await book(2)];
    assert.deepStrictEqual(read(daysOn(old.slice(4, -1))), [
      ['30 November 2026', 'One.'], ['10 December 2026', 'I was in the woods.'], ['12 December 2026', 'I have made up my mind to go to the mountains. I miss the snow.'], ['21 December 2026, the longest night of the year', 'Two. I was in the mountains.'], ['23 December 2026', 'I was by the sea.'],
    ]);
    assert.deepStrictEqual(read(daysOn(young.slice(2, -1))), [['23 December 2026', 'Three.'], ['24 December 2026, Christmas Eve, one year since we met', 'Four. I have made up my mind to go to the sea.'], ['25 December 2026, Christmas Day', 'Five.']]);
    const names = state.family.map((m) => m.name);
    assert.deepStrictEqual([old, young].map((pages) => linesOn(pages.at(-1)).slice(0, -1)), [[`1 work by ${names[0]}`, 'and 5 days in its diary'], [`3 days in the diary of ${names[1]}`]]);
    assert.deepStrictEqual((await w.call('GET', '/v1/garden')).body.family.map((m) => [m.works, m.diary]), [[1, 5], [0, 3]]);
  } finally { await w.close(); }
});

// ---- its diary, for good -------------------------------------------------------------------------------------------------------

const DIARY = ['diary.json', 'diary.backup.json'];
/** A buddy that hatched so many days before 22 December 2026, in a folder of its own, with what [of] says of each of those days, and whatever else is in there. */
function lived(many, of = (i) => ({ line: `Day ${i + 1}.`, by: 1 }), more = {}) {
  const born = T0 - many * DAY;
  const { state } = S.hatch(S.freshState({ now: born }), { client: 'desktop', now: born, serverZone: 'UTC' });
  state.days = Array.from({ length: many }, (_, i) => ({ day: day(born + i * DAY), bed: i % 72, kind: 'calm', ...of(i) }));
  const dataDir = scratch();
  fs.mkdirSync(path.join(dataDir, 'buddy'));
  write(dataDir, { 'state.json': state, ...more });
  return { dataDir, days: state.days };
}
/** Three looks at the clock, a minute apart, and all it has to write on the disk after each. */
const passes = async (w, t) => { for (const at of [t, t + MIN, t + 2 * MIN]) { await w.tickAt(at); assert.ok(await w.hub.flush(SLOW_DISK_MS)); } };

test('what it has written stays in its book for good, also when nothing else is kept of that day', async () => {
  // Of its first days one has a line, one nothing, one a story, and one that it goes on a trip.
  const first = [{ line: 'One.', by: 1, turns: 3 }, { line: '', visits: 2 }, { story: 'I was in the woods.' }, { goes: { to: 'sea', why: 'It is so wide.' } }];
  const { dataDir, days } = lived(KEEP, (i) => first[i] || { line: `Day ${i + 1}.`, by: 1 });
  let w = await setup({ dataDir });
  try {
    const all = await diaryIn(w);
    assert.deepStrictEqual([all.length, all.slice(0, 3).map(([, says]) => says)], [KEEP - 1, ['One.', 'I was in the woods.', 'I have made up my mind to go to the sea. It is so wide.']]);
    for (let n = 0; n < 6; n++) await passes(w, T0 + n * DAY);
    // The garden goes by the last ones, as ever.
    assert.deepStrictEqual([w.hub.state().days.length, w.hub.state().days[0].day], [KEEP, days[6].day]);
    const garden = (await w.call('GET', '/v1/garden')).body;
    assert.deepStrictEqual([garden.days.length, garden.family[0].diary], [100, KEEP - 1]);
    assert.deepStrictEqual(await diaryIn(w), all);
    const kept = { v: 1, days: [0, 2, 3, 4, 5].map((i) => { const { bed, turns, ...d } = days[i]; return d; }) };
    assert.deepStrictEqual(DIARY.map((f) => load(dataDir, f)), [kept, kept], 'what is written there, and nothing else');
    await w.close();
    w = await setup({ dataDir, start: T0 + 6 * DAY });
    assert.deepStrictEqual(await diaryIn(w), all);
  } finally { await w.close(); }
});

test('a day goes from the state only once it is on the disk in the diary, and in the copy of that', async () => {
  const { rename } = fs.promises;
  for (const slow of DIARY) {
    const { dataDir, days: [{ day: oldest }] } = lived(KEEP);
    const w = await setup({ dataDir });
    const there = (name) => load(dataDir, name).days.some((d) => d.day === oldest);
    let open;
    const held = new Promise((ok) => { open = ok; });
    try {
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      fs.promises.rename = async (from, to) => { if (to.endsWith(`/${slow}`)) await held; return rename.call(fs.promises, from, to); };
      for (let i = 0; i < 4; i++) {
        await w.tickAt(T0 + i * MIN);
        await w.call('POST', '/v1/buddy/pet', { client: 'desktop' });
        const { touch } = w.hub.state();
        await until(() => load(dataDir, 'state.json').touch.lastPetAt === touch.lastPetAt);
        assert.deepStrictEqual([there('state.json'), there(slow)], [true, false], `${slow}, ${i}`);
      }
      open();
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      await passes(w, T0 + 5 * MIN);
      assert.deepStrictEqual(['state.json', ...DIARY].map(there), [false, true, true], slow);
      assert.deepStrictEqual((await diaryIn(w)).length, KEEP);
    } finally { open(); fs.promises.rename = rename; await w.close(); }
  }
});

test('on a disk that takes no more nothing of its diary is lost, and the rest of its life goes on', async () => {
  const { dataDir } = lived(KEEP);
  const w = await setup({ dataDir });
  const full = `${file(dataDir, 'diary.json')}.tmp`;
  try {
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    fs.mkdirSync(full);
    for (let n = 0; n < 3; n++) for (const at of [0, MIN]) await w.tickAt(T0 + n * DAY + at);
    assert.deepStrictEqual([w.hub.state().days.length, (await diaryIn(w)).length], [KEEP + 3, KEEP]);
    assert.strictEqual((await w.call('GET', '/v1/garden')).body.days.length, 100);
    fs.rmdirSync(full);
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    await passes(w, T0 + 2 * DAY + 5 * MIN);
    assert.deepStrictEqual([w.hub.state().days.length, load(dataDir, 'diary.json').days.length, (await diaryIn(w)).length], [KEEP, 3, KEEP]);
  } finally { fs.rmSync(full, { recursive: true, force: true }); await w.close(); }
});

test('a stop after a day was written into the diary, and before it went from the state, leaves it in its book once', async () => {
  const entry = ({ bed, ...d }) => d;
  const { dataDir, days } = lived(KEEP + 2);
  const all = { v: 1, days: days.slice(0, 2).map(entry) };
  write(dataDir, { 'diary.json': all, 'diary.backup.json': { v: 1, days: [] } });
  const w = await setup({ dataDir });
  try {
    assert.strictEqual(w.hub.state().days.length, KEEP + 2);
    const said = await diaryIn(w);
    assert.deepStrictEqual([said.length, said.slice(0, 3).map(([, says]) => says)], [KEEP + 2, ['Day 1.', 'Day 2.', 'Day 3.']]);
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    await passes(w, T0);
    assert.deepStrictEqual([w.hub.state().days.length, load(dataDir, 'state.json').days.length], [KEEP, KEEP]);
    assert.deepStrictEqual(DIARY.map((f) => load(dataDir, f).days), Array(2).fill(days.slice(0, 3).map(entry)));
    assert.deepStrictEqual(await diaryIn(w), said);
  } finally { await w.close(); }
});

test('whose line and whose story it was is known of a day long ago as well', async () => {
  const { dataDir, state } = await twoOfThem();
  // The egg hatched on 9 August 2025. In the state there is nothing but the last days.
  const hatched = T0 - 500 * DAY;
  state.family[0].bornAt = state.hatch.at = T0 - 600 * DAY;
  state.hatch.day = '2025-05-01';
  state.family[0].retiredAt = state.family[1].bornAt = hatched;
  state.days = [{ day: '2026-12-21', bed: 1, kind: 'quiet', line: 'Yesterday.', by: 2 }];
  const on = (n, more) => ({ day: day(hatched + n * DAY), kind: 'calm', ...more });
  const diary = { v: 1, days: [on(-9, { goes: { to: 'sea', why: null } }), on(-1, { line: 'One.', by: 1 }), on(0, { kind: 'special', line: 'Two.', by: 2, story: 'I was by the sea.' }), on(1, { line: 'Three.', by: 2 }), on(20, { story: 'I was in the woods.' })] };
  write(dataDir, { 'state.json': state, 'state.backup.json': state, 'diary.json': diary });
  const w = await setup({ dataDir });
  try {
    assert.deepStrictEqual((await diaryIn(w, 1)).map(([, says]) => says), ['I have made up my mind to go to the sea.', 'One.', 'I was by the sea.']);
    assert.deepStrictEqual((await diaryIn(w, 2)).map(([, says]) => says), ['Two.', 'Three.', 'I was in the woods.', 'Yesterday.']);
  } finally { await w.close(); }
  // Its person has moved since, to where it was the evening before when it hatched, or the morning after.
  for (const [hour, tz] of [[0, 'America/New_York'], [22, 'Asia/Tokyo']]) {
    const at = Date.parse(`${day(hatched)}T00:00:00Z`) + hour * 60 * MIN;
    state.family[0].retiredAt = state.family[1].bornAt = at;
    state.settings.tz = tz;
    write(dataDir, { 'state.json': state, 'state.backup.json': state, 'diary.json': diary, 'diary.backup.json': diary });
    const moved = await setup({ dataDir });
    try {
      assert.deepStrictEqual([await diaryIn(moved, 1), await diaryIn(moved, 2)].map((d) => d.map(([, says]) => says)), [['I have made up my mind to go to the sea.', 'One.', 'I was by the sea.'], ['Two.', 'Three.', 'I was in the woods.', 'Yesterday.']], tz);
    } finally { await moved.close(); }
  }
});

test('however many of a family there are, their days are gone through once for all of their diaries', async () => {
  const [DAYS, LONG_AGO] = [300, 100];
  /** A family of so many that have all lived equally long, and written about each day: how many days there are in the diary of each, and how often one of those is looked at for that. */
  const looks = async (many) => {
    const [met, each] = [T0 - DAYS * DAY, DAYS / many];
    let st = S.hatch(S.freshState({ now: met }), { client: 'desktop', now: met, serverZone: 'UTC' }).state;
    for (let g = 1; g < many; g++) st = S.climbed(S.hatch(S.writeLife(st, 1e9, met + (g * each - 2) * DAY).state, { client: 'desktop', now: met + g * each * DAY }).state, g);
    const { dataDir, days } = lived(DAYS, (i) => ({ line: `Day ${i + 1}.`, by: 1 + Math.floor(i / each) }));
    write(dataDir, { 'state.json': { ...st, days: days.slice(LONG_AGO) }, 'diary.json': { v: 1, days: days.slice(0, LONG_AGO).map(({ bed, ...d }) => d) } });
    const w = await setup({ dataDir });
    try {
      const [d] = w.hub.state().days;
      const { line } = d;
      let n = 0;
      Object.defineProperty(d, 'line', { enumerable: true, get() { n++; return line; } });
      const { status, body: { family } } = await w.call('GET', '/v1/garden');
      assert.deepStrictEqual([status, family.map((m) => m.diary)], [200, Array(many).fill(each)]);
      return n;
    } finally { await w.close(); }
  };
  const few = await looks(2);
  assert.ok(few > 0);
  assert.deepStrictEqual([await looks(10), await looks(30)], [few, few]);
});

test('a diary nobody is left of is none of anybody', async () => {
  const { dataDir } = lived(1);
  fs.rmSync(file(dataDir, 'state.json'));
  write(dataDir, { 'diary.json': { v: 1, days: [{ day: '2026-12-01', kind: 'calm', line: 'Long ago.', by: 1, story: 'I was by the sea.' }] } });
  const w = await setup({ dataDir });
  try {
    const { status, body } = await w.call('GET', '/v1/garden');
    assert.deepStrictEqual([status, body.family], [200, []]);
    assert.strictEqual((await get(w, '?generation=1')).status, 404);
  } finally { await w.close(); }
});

test('a diary that is damaged comes from its copy, and both are kept as they were; one that is not its to touch leaves the buddy off', async () => {
  const { dataDir, days } = lived(5);
  const whole = { v: 1, days: Array.from({ length: 6 }, (_, i) => ({ day: `2024-05-0${i + 1}`, kind: 'busy', line: `Long ago ${i + 1}.`, by: 1, ...(i === 4 && { goes: { to: 'woods', why: 'Why not?' }, story: 'I was in the snow.' }) })) };
  const text = JSON.stringify(whole);
  let start = T0;
  const kept = () => DIARY.map((f) => { try { return fs.readFileSync(file(dataDir, `${f}.kept-${start}`), 'utf8'); } catch { return null; } });
  const opens = async (texts) => {
    DIARY.forEach((f, i) => (texts[i] === null ? fs.rmSync(file(dataDir, f), { force: true }) : fs.writeFileSync(file(dataDir, f), texts[i])));
    const w = await setup({ dataDir, start: start += 1000 });
    try {
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      return { many: (await w.call('GET', '/v1/garden')).body.family[0].diary, left: DIARY.map((f) => fs.readFileSync(file(dataDir, f), 'utf8')), kept: kept() };
    } finally { await w.close(); }
  };
  const all = { many: 6 + days.length, left: [text, text] };
  assert.deepStrictEqual(await opens([text, text]), { ...all, kept: [null, null] });
  assert.deepStrictEqual(await opens([null, text]), { ...all, kept: [null, null] }, 'gone');
  for (const hurt of [text.slice(0, 90), 'null', '[]', '{"v":1}', '{"v":1,"days":{}}']) {
    assert.deepStrictEqual(await opens([hurt, text]), { ...all, kept: [hurt, null] }, hurt);
    assert.deepStrictEqual(await opens([text, hurt]), { ...all, kept: [null, hurt] }, `${hurt}, in the copy`);
  }
  for (const [what, hurt] of Object.entries({
    'a line that is none': (d) => { d.line = 7; }, 'nobody it is by': (d) => { d.by = 'x'; }, 'a day there is not': (d) => { d.day = '2024-05-32'; }, 'a kind there is not': (d) => { d.kind = 'odd'; },
    'a land there is not': (d) => { d.goes.to = 'nowhere'; }, 'no trip': (d) => { d.goes = 'x'; }, 'a story that is none': (d) => { d.story = {}; }, 'nothing at all': (d) => { for (const k of Object.keys(d)) delete d[k]; },
  })) {
    const v = structuredClone(whole);
    hurt(v.days[4]);
    const torn = JSON.stringify(v);
    assert.deepStrictEqual(await opens([torn, text]), { ...all, kept: [torn, text] }, what);
    // Without a copy the others are there still, and so is the file as it was.
    const rest = JSON.stringify({ v: 1, days: whole.days.filter((_, i) => i !== 4) });
    assert.deepStrictEqual(await opens([torn, null]), { many: all.many - 1, left: [rest, rest], kept: [torn, null] }, `${what}, and no copy`);
  }
  // One it has lost altogether, and one that reads as if nothing were wrong.
  const short = JSON.stringify({ v: 1, days: whole.days.slice(1) });
  assert.deepStrictEqual(await opens([short, text]), { ...all, kept: [short, text] });
  const changed = text.replace('Long ago 2.', 'Long ago 7.');
  assert.deepStrictEqual(await opens([changed, text]), { ...all, left: [changed, changed], kept: [changed, text] });

  const newer = '{"v":2,"leaves":{}}';
  for (const [i, f] of DIARY.entries()) {
    DIARY.forEach((name, n) => (n === i ? fs.writeFileSync(file(dataDir, name), newer) : fs.rmSync(file(dataDir, name), { force: true })));
    const before = listing(dataDir);
    const w = await setup({ dataDir, start: start += 1000 });
    try {
      const r = await w.call('GET', '/v1/buddy');
      assert.deepStrictEqual([r.status, r.body.error], [503, 'the buddy is off: its files could not be read; the server log says which'], f);
      assert.ok(await w.hub.flush(SLOW_DISK_MS));
      assert.deepStrictEqual([listing(dataDir), fs.readFileSync(file(dataDir, f), 'utf8')], [before, newer]);
      assert.match(w.logs.join('\n'), new RegExp(`${f.replace(/\./g, '\\.')} was written by a newer huginn`));
    } finally { await w.close(); }
  }
});

test('the cover of a book is there as a picture, the very one that is on it, but for the words', async () => {
  const w = await setup({ talker: fakeTalker([poem('rain'), poem('snow', { usage: { inputTokens: 5_000_000, outputTokens: 0 } })]) });
  const treat = async () => { assert.strictEqual((await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true })).status, 202); await w.hub.settle(); };
  const cover = async (generation) => { const r = await w.call('GET', `/v1/buddy/sheet?of=cover&generation=${generation}`); assert.strictEqual(r.status, 200); return r.body; };
  const none = async (q) => assert.strictEqual((await w.call('GET', `/v1/buddy/sheet?of=cover${q}`)).status, 404, q);
  /** Its picture, which is that on the book to the pixel. */
  const same = async (generation) => {
    const it = await cover(generation);
    const { wide, tall, palette, rows } = it;
    assert.deepStrictEqual([wide, tall, rows.length, new Set(rows.map((r) => r.length)).size, rows[0].length], [100, 142, tall, 1, wide]);
    const [on] = opened((await get(w, `?generation=${generation}`)).body).pages[0].pictures;
    shows(on, [wide, tall], [0, 0, on.wide / wide], (x, y) => palette[rows[y][x]]);
    return it;
  };
  try {
    await none('&generation=1');
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    for (const q of ['', '&generation=', '&generation=1', '&generation=2']) await none(q);
    await treat();
    await none('&generation=2');
    const young = await same(1);
    assert.deepStrictEqual(await cover(1), young);
    // It is an old one there once it has handed over, and that is another picture.
    await treat();
    w.at(NEXT_DAY);
    assert.strictEqual((await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' })).status, 200);
    await none('&generation=2');
    const old = await same(1);
    assert.notStrictEqual(old.key, young.key);
    assert.notDeepStrictEqual(old.rows, young.rows);
  } finally { await w.close(); }
});

test('on its cover it has on what its person has picked', async () => {
  const dataDir = scratch();
  const w = await setup({ dataDir, talker: fakeTalker([poem('rain', { usage: { inputTokens: GROWN, outputTokens: 0 } })]) });
  try {
    await w.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
    await w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true });
    await w.hub.settle();
    const cover = async () => (await w.call('GET', '/v1/buddy/sheet?of=cover&generation=1')).body;
    const bare = await cover();
    assert.strictEqual((await w.call('POST', '/v1/buddy/dress', { outfit: 'bow' })).status, 200);
    const dressed = await cover();
    assert.notStrictEqual(dressed.key, bare.key);
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
    const { genome: look, book } = JSON.parse(fs.readFileSync(path.join(dataDir, 'buddy', 'state.json'), 'utf8')).family[0];
    const { palette, rows } = FR.still(look, { stage: book.stage, dressed: 'bow', pose: 'idle', mood: 'glad' });
    rows.forEach((row, y) => [...row].forEach((c, x) => { if (palette[c]) assert.strictEqual(dressed.palette[dressed.rows[40 + y][38 + x]], palette[c], `${x}, ${y}`); }));
    await w.call('POST', '/v1/buddy/dress', { outfit: null });
    assert.deepStrictEqual(await cover(), bare);
  } finally { await w.close(); }
});

test('nothing of its person is in it, nor of what it was told, but for the name it found for them where that stands in a work', async () => {
  const dataDir = scratch();
  const w0 = await setup({ dataDir });
  await w0.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
  await w0.close();
  const at = (name) => path.join(dataDir, 'buddy', name);
  const state = JSON.parse(fs.readFileSync(at('state.json'), 'utf8'));
  Object.assign(state.family[0], { calls: { name: 'Nightowl', since: null }, learned: ['They like tea.'], saying: 'Oh my moss.', memory: ['The build was red.'] });
  fs.writeFileSync(at('state.json'), JSON.stringify(state));
  const own = (body, i) => ({ id: `w${i + 1}`, at: T0, generation: 1, maker: state.family[0].name, kind: 'text', title: `Poem ${i + 1}`, body, building: 'library', size: 'snack' });
  const open = async (bodies) => {
    for (const f of ['works.json', 'works.backup.json']) fs.writeFileSync(at(f), JSON.stringify({ v: 1, seq: bodies.length, works: bodies.map(own) }));
    const w = await setup({ dataDir });
    try { return opened((await get(w, '?generation=1')).body).pages.flatMap((p) => linesOn(p)).join('\n'); } finally { await w.close(); }
  };
  const said = await open(['One drop.']);
  assert.match(said, /One drop\./);
  assert.doesNotMatch(said, /Nightowl|tea|moss|build/i);
  assert.match(await open(['Good night, Nightowl.']), /Good night, Nightowl\./);
});

test('while it is bound the buddy lives on, others are answered, and it is given up for somebody who goes away', async () => {
  const dataDir = scratch();
  const w0 = await setup({ dataDir });
  await w0.call('POST', '/v1/buddy/hatch', { client: 'desktop' });
  await w0.close();
  const works = Array.from({ length: 400 }, (_, i) => ({ id: `w${i + 1}`, at: T0, generation: 1, maker: 'x', kind: 'text', title: `Poem ${i + 1}`, body: 'Puddles. '.repeat(40), building: 'library', size: 'snack' }));
  // One of them is damaged, and there is no copy of it. The first and the last are of a day that there is not: a book that comes by them says so.
  delete works[7].body;
  works[0].at = works[399].at = 8.7e15;
  for (const f of ['works.json', 'works.backup.json']) fs.writeFileSync(path.join(dataDir, 'buddy', f), JSON.stringify({ v: 1, seq: 400, works }));
  const w = await setup({ dataDir, talker: fakeTalker([poem('rain')]) });
  const past = (id) => w.logs.filter((l) => l.includes(`${id} is not in the book`)).length;
  try {
    const goes = http.get(`${w.base}/v1/garden/book?generation=1`).on('error', () => { });
    await until(() => past('w1'));
    goes.destroy();
    const order = [];
    const books = [1, 2].map((n) => get(w, '?generation=1').then((r) => { order.push(`book ${n}`); return r; }));
    const fed = w.call('POST', '/v1/buddy/treat', { size: 'snack', confirm: true }).then((r) => { order.push('fed'); return r; });
    assert.strictEqual((await fed).status, 202);
    await w.hub.settle();
    const last = (r) => { assert.strictEqual(r.status, 200); const { pages } = opened(r.body); return [pages.length, linesOn(pages.at(-1))[0]]; };
    const { name } = (await w.call('GET', '/v1/buddy')).body.buddy;
    const [one, two] = (await Promise.all(books)).map(last);
    assert.deepStrictEqual([order[0], one, two], ['fed', [400, `397 works by ${name}`], [400, `397 works by ${name}`]]);
    assert.deepStrictEqual(last(await get(w, '?generation=1')), [401, `398 works by ${name}`], 'and what it has made meanwhile is in the next one');
    assert.deepStrictEqual([past('w1'), past('w400')], [4, 3], 'the first one was begun, and not finished');
    assert.ok(!w.logs.some((l) => /failed/.test(l)), w.logs.join('\n'));
    assert.ok(await w.hub.flush(SLOW_DISK_MS));
  } finally { await w.close(); }
});
