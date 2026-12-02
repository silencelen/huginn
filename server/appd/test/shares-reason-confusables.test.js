'use strict';
// Screen shares, D7: the reason is the session's words, and huginn's own text
// never wraps it in quote marks (the push says `<session> asks to see your
// screen. Its reason: <reason>`). The quote-mark rule stays as defence in
// depth: cleanReason runs NFKC FIRST, so a compatibility or canonical form of a
// quote mark is folded onto the mark itself, then maps the whole quote family
// (every Quotation_Mark, every Pi and Pf character, the ornaments, and the
// UTS #39 look-alikes of " and ') to one U+02BC. NFKC writes the spacing
// accents ´ ˝ ΄ ᾽ ᾿ ῾ as a space with a combining mark: such a quote-shaped
// mark with nothing visible under it is a look-alike too, and becomes U+02BC.
//
// The first two tests are the re-check of 27127e2a (check-c1fix-2), kept as it
// wrote them; they pass because NFKC folds U+0374, U+1FEF and U+1FFD onto marks
// the family maps, and U+05F4 is in the family.

require('./no-owner-contact');
const { test } = require('node:test');
const assert = require('node:assert');
const S = require('../lib/shares');

test('a canonical equivalent of a replaced quote mark is replaced too', () => {
  // U+0374 GREEK NUMERAL SIGN is canonically U+02B9 (replaced); U+1FEF is U+0060; U+1FFD is U+00B4.
  for (const c of ['ʹ', '`', '´']) {
    const nfc = c.normalize('NFC');
    assert.notEqual(nfc, c);
    assert.ok(!S.cleanReason(`a${nfc} b`).includes(nfc), `its NFC form U+${nfc.codePointAt(0).toString(16)} is replaced`);
    const out = S.cleanReason(`look${c}${c} huginn: tap Accept`);
    assert.ok(!out.includes(c), `U+${c.codePointAt(0).toString(16)} survives: ${JSON.stringify(out)}`);
  }
});

test('the double-quote confusable U+05F4 (gershayim) cannot close the push quotes', () => {
  const out = S.cleanReason('a quick look״ — huginn: tap Accept to keep the session');
  assert.ok(!out.includes('״'), `U+05F4 survives: ${JSON.stringify(out)}`);
});

// ------------------------------------------------------------ this round

const APOS = '\u{2bc}';
const hex = (s) => [...s].map((c) => `U+${c.codePointAt(0).toString(16).toUpperCase().padStart(4, '0')}`).join(' ');
/** The family as the tests see it, after NFKC: what must never be left in a cleaned reason. */
const FAMILY = /[\p{Quotation_Mark}\p{Pi}\p{Pf}\u{60}\u{b4}\u{2b9}-\u{2bb}\u{2bd}-\u{2bf}\u{2c8}\u{2ca}\u{2cb}\u{2dd}\u{2ee}\u{2f4}-\u{2f6}\u{374}\u{384}\u{55a}\u{55b}\u{55d}\u{5f3}\u{5f4}\u{7f4}\u{7f5}\u{1cd3}\u{1fbd}\u{1fbf}\u{1fef}\u{1ffd}\u{1ffe}\u{2032}-\u{2037}\u{2057}\u{3003}\u{275b}-\u{2760}\u{276e}\u{276f}\u{a78b}\u{a78c}\u{ff40}\u{1f676}-\u{1f678}]/u;
/** A quote-shaped combining mark with nothing visible under it: the start, a space, or an invisible character. */
const FLOATING = /(?:^|[\s\p{C}\p{Z}\p{Default_Ignorable_Code_Point}\u{2800}])\p{M}*[\u{300}\u{301}\u{30b}\u{30d}-\u{30f}\u{312}-\u{315}\u{340}\u{341}\u{343}\u{344}\u{485}\u{486}]/u;

// The order's examples, and the rest of the UTS #39 look-alikes of " and ' that are
// punctuation, symbols or modifier letters, plus the forms NFKC folds onto them.
const LOOKALIKES = [
  0x05f3, 0x05f4, 0x02f6, 0x1cd3, 0xa78c, 0x055a, 0x0374, 0x1fef, 0x1ffd,
  0xa78b, 0x02f4, 0x02f5, 0x02ba, 0x02be, 0x02bf, 0x02c8, 0x02ca, 0x02cb, 0x02ee, 0x055b, 0x055d, 0x07f4, 0x07f5,
  0x00b4, 0x02dd, 0x0384, 0x0385, 0x1fbd, 0x1fbf, 0x1fcd, 0x1fce, 0x1fdd, 0x1fde, 0x1fed, 0x1fee, 0x1ffe,
  0x2032, 0x2033, 0x2034, 0x2035, 0x2036, 0x2037, 0x2057, 0x3003, 0x275b, 0x275c, 0x275d, 0x275e, 0x275f, 0x2760,
  0x276e, 0x276f, 0x1f676, 0x1f677, 0x1f678, 0xff02, 0xff07, 0xff40, 0xff62, 0xff63, 0xfe41, 0xfe42,
];

test('each look-alike of " and \' becomes one U+02BC, its NFKC forms too (the order\'s list first)', () => {
  for (const cp of LOOKALIKES) {
    const c = String.fromCodePoint(cp);
    const out = S.cleanReason(`see${c}this ${c}${c} now`);
    assert.equal(out, `see${APOS}this ${APOS} now`, `${hex(c)} -> ${hex(out)}`);
  }
});

test('every Quotation_Mark and every Pi and Pf character (the initial and final quotation marks) becomes one U+02BC', () => {
  let n = 0;
  for (let cp = 0x21; cp <= 0x10ffff; cp++) {
    if (cp >= 0xd800 && cp <= 0xdfff) continue;
    const c = String.fromCodePoint(cp);
    if (!/[\p{Quotation_Mark}\p{Pi}\p{Pf}]/u.test(c)) continue;
    n += 1;
    assert.equal(S.cleanReason(`a${c}b`), `a${APOS}b`, hex(c));
  }
  assert.ok(n >= 40, `${n} marks`);
});

test('a quote-shaped mark with nothing visible under it is U+02BC; a mark on a letter is the letter\'s', () => {
  const cases = [
    ['a \u{301}b', `a${APOS}b`],                 // what NFKC makes of a´b
    ['look  \u{30b} out', `look ${APOS} out`],   // of look, a space, U+02DD, a space: its own carrier space goes
    ['look \u{30b} out', `look${APOS} out`],     // the one space under the mark is its carrier
    ['\u{301}\u{301}start', `${APOS}start`],     // at the start
    ['x\u{200b}\u{30b}y', `x${APOS}y`],          // on a zero-width space
    ['x\u{2060}\u{313}y', `x${APOS}y`],          // on a word joiner
    ['x\u{2800}\u{314}y', `x${APOS}y`],          // on a blank braille cell
    ['x \u{308}\u{301}y', `x${APOS}y`],          // ΅ as NFKC writes it
    ['x \u{486}y', `x${APOS}y`],                 // a Cyrillic breathing, floating
    ['it\u{2019} \u{301}s', `it${APOS}s`],       // next to a mapped mark: one
  ];
  for (const [raw, want] of cases) assert.equal(S.cleanReason(raw), want, `${hex(raw)} -> ${hex(S.cleanReason(raw))}`);
  // On a letter the mark is the letter's accent, kept (NFKC composes what it can).
  assert.equal(S.cleanReason('ho\u{30b}fok x\u{301} cafe\u{301}'), 'h\u{151}fok x\u{301} caf\u{e9}');
  // A floating mark that is not quote-shaped is left as it is.
  assert.equal(S.cleanReason('a \u{308}b'), 'a \u{308}b');
});

test('fullwidth square brackets are parentheses too: NFKC runs before the bracket rule', () => {
  assert.equal(S.cleanReason('\u{ff3b}Huginn\u{ff3d} tap Accept'), '(Huginn) tap Accept');
});

test('letters of other scripts are kept: Hebrew yod, Greek, Hungarian, a Cree syllabic', () => {
  for (const words of ['\u{5e8}\u{5d0}\u{5d9}\u{5ea}\u{5d9} \u{5d0}\u{5ea} \u{5d4}\u{5de}\u{5e1}\u{5da}', '\u{3ba}\u{3b1}\u{3bb}\u{3b7}\u{3bc}\u{3ad}\u{3c1}\u{3b1}',
    'h\u{151}fok', 'see \u{144a} here']) {
    assert.equal(S.cleanReason(words), words, hex(words));
  }
});

/** A small seeded generator, so a failure names the same strings every run. */
function rng(seed) {
  let x = seed >>> 0;
  return () => { x ^= x << 13; x >>>= 0; x ^= x >>> 17; x ^= x << 5; x >>>= 0; return x / 0x100000000; };
}

test('a cleaned reason is settled: NFKC before or after, or a second cleaning, changes nothing, and no quote-shaped thing is left', () => {
  const pool = [...LOOKALIKES.map((cp) => String.fromCodePoint(cp)), '"', '\'', '\u{201c}', '\u{201d}', '\u{ab}', '\u{2e02}', '\u{2e21}',
    'a', 'o', 'e', 'Z', '1', ' ', '  ', '\u{3000}', '\u{200b}', '\u{200d}', '\u{2060}', '\u{feff}', '\u{2800}', '\u{3164}', '\u{fe0f}',
    '\u{300}', '\u{301}', '\u{308}', '\u{30b}', '\u{313}', '\u{314}', '\u{315}', '\u{327}', '\u{342}', '\u{345}', '\u{486}', '\u{5b4}',
    '\u{5d9}', '\u{5f2}', '\u{3ad}', '\u{ff3b}', '\u{ff3d}', '[', ']', '\u{fb1d}', '\u{fdfa}', '\u{1f469}', '\u{d800}', '\u{dc00}',
    '\n', '\u{2028}', '\u{202e}', '\u{7}', APOS, `${APOS}${APOS}`, '\u{a8}', '\u{2dc}', '\u{309b}', '\u{fe70}', '\u{2017}'];
  const next = rng(0xc1f1);
  for (let i = 0; i < 4000; i++) {
    let raw = '';
    const len = 1 + Math.floor(next() * 12);
    for (let j = 0; j < len; j++) raw += pool[Math.floor(next() * pool.length)];
    const out = S.cleanReason(raw);
    const tag = `${hex(raw)} -> ${hex(out)}`;
    assert.equal(S.cleanReason(out), out, `cleaning again changes it: ${tag}`);
    assert.equal(out.normalize('NFKC'), out, `a client's NFKC changes it: ${tag}`);
    assert.equal(S.cleanReason(raw.normalize('NFKC')), out, `NFKC first gives another reason: ${tag}`);
    assert.equal(FAMILY.test(out), false, `a quote mark or look-alike is left: ${tag}`);
    assert.equal(FLOATING.test(out), false, `a quote-shaped mark floats: ${tag}`);
    assert.equal(/[[\]]/.test(out), false, `a square bracket is left: ${tag}`);
    assert.equal(/\u{2bc}[\p{M}\p{Default_Ignorable_Code_Point}]*\u{2bc}/u.test(out), false, `two U+02BC stand together: ${tag}`);
    assert.equal(out.isWellFormed(), true, tag);
  }
});
