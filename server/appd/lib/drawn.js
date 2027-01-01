'use strict';
// A text that Claude Code broke into rows to fit its window, read back. Measured on 2.1.355, over ninety dialogs at ten widths:
//
//   * a word that has no room left goes into the next row, AND THE BLANK BEFORE IT GOES WITH IT: that row begins with it
//     (2.1.306 dropped the blank). Any more blanks before that one are drawn as far as there is room, and the rest goes along;
//   * a word that is too wide for any row, that blank counted, is broken right at the edge, and goes on at the start of the next one;
//   * a line of the text's own begins a row without a blank, or with those it has itself;
//   * blanks at the end of a row are not seen, and a tab is drawn as the blanks up to the next stop, each of eight columns;
//   * a command of several lines, or of more than 80 columns, stands behind a margin (` │ `), and so does a path of several rows;
//   * a QUESTION loses the blank where it is broken, whoever asks it: it is not seen there, but it takes its column.
//
// ⚠ SO TWO ROWS OF A COMMAND MAY BE ONE LINE OR TWO, and nobody can tell from the screen. A remark that ended at the edge and, under it,
// a line that began with a blank read as one remark, whose Yes ran the second line. What is SAID of a command that only the screen
// knows are its rows as they are drawn; and which command a dialog is for is told by drawing that (isDrawnAs), never by reading.

// The columns that Claude Code gives a text. Measured on its rows (test/drawn-rows.test.js): a letter that stands on another takes none; those of
// Chinese, Japanese and Korean take two, and so does a sign that is a picture by itself (✅) or is made one by U+FE0F (⚠️, 1️⃣); a sign that may
// be one (⚠, 🗑) takes one. What makes ONE picture or one syllable of several signs takes nothing more: a skin, a flag's second letter, what is
// joined with U+200D, the rest of a syllable in Hangul.
const ONE_EACH = '\\x20-\\x7e\\u00a1-\\u00ac\\u00ae-\\u02ff\\u0370-\\u0482\\u048a-\\u052f\\u2010-\\u2027\\u2030-\\u205e\\u2190-\\u2199\\u2500-\\u259f';
const TWO_EACH = '\\u3001-\\u3029\\u3041-\\u3096\\u309b-\\u30ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uac00-\\ud7a3\\uff01-\\uff60';
/** Text of those two kinds alone needs no look at every sign. */
const PLAIN_RE = new RegExp(`^[${ONE_EACH}${TWO_EACH}]*$`);
const TWO_EACH_RE = new RegExp(`[${TWO_EACH}]`, 'g');
const ONE_EACH_RE = new RegExp(`^[${ONE_EACH}]*$`);
const NO_COLUMN_RE = /[\p{Mn}\p{Me}\u1160-\u11ff\ud7b0-\ud7ff\u200b-\u200f\u2060-\u2064\ufe00-\ufe0f\ufeff\u{e0000}-\u{e0fff}]/u;
const TWO_COLUMNS_RE = /[\p{Emoji_Presentation}\u1100-\u115f\u2e80-\u303e\u3041-\u33ff\u3400-\u4dbf\u4e00-\u9fff\ua000-\ua4cf\ua960-\ua97c\uac00-\ud7a3\uf900-\ufaff\ufe10-\ufe19\ufe30-\ufe6f\uff01-\uff60\uffe0-\uffe6\u{17000}-\u{18d08}\u{1b000}-\u{1b2fb}\u{1f200}-\u{1f265}\u{20000}-\u{3fffd}]/u;
const PICTURE_RE = /[\p{Emoji}\p{Extended_Pictographic}]/u;
const SKIN_RE = /\p{Emoji_Modifier}/u;
const FLAG_RE = /\p{Regional_Indicator}/u;

/** `s` in the signs that are drawn as one each, with the columns they take: `[sign, columns]`. */
function signsOf(s) {
  const out = [];
  let had = '';
  for (const c of String(s)) {
    const last = out.at(-1);
    const joins = last && (had === '\u200d' || (SKIN_RE.test(c) && PICTURE_RE.test(had)) || (FLAG_RE.test(c) && last[0] === had && FLAG_RE.test(had)) || NO_COLUMN_RE.test(c));
    if (joins) {
      last[0] += c;
      if (c === '\ufe0f' && last[1] === 1 && PICTURE_RE.test(had)) last[1] = 2;
    } else out.push([c, NO_COLUMN_RE.test(c) ? 0 : TWO_COLUMNS_RE.test(c) ? 2 : 1]);
    had = c;
  }
  return out;
}
const columnsOf = (s) => (PLAIN_RE.test(s) ? String(s).length + (String(s).match(TWO_EACH_RE) || []).length : signsOf(s).reduce((n, [, wide]) => n + wide, 0));
/** The first sign of `row`. */
const firstOf = (row) => signsOf(row.slice(0, 16))[0][0];
/** No terminal and no version of Claude Code gives it more. */
const mostColumnsOf = (s) => (PLAIN_RE.test(s) ? columnsOf(s) : [...String(s)].reduce((n, c) => n + (ONE_EACH_RE.test(c) ? 1 : 2), 0));

/** The rows in which a line of a command is drawn where each has room for `room` columns, without the blanks at their ends. */
function rowsOf(line, room) {
  const rows = [''];
  let used = 0;
  for (const word of line.match(/ ?[^ ]+| /g) || []) {
    const wide = columnsOf(word);
    if (used + wide > room && wide <= room) { rows.push(''); used = 0; }
    for (const [sign, n] of (used + wide <= room ? [[word, wide]] : signsOf(word))) {
      if (used + n > room) { rows.push(''); used = 0; }
      rows[rows.length - 1] += sign;
      used += n;
    }
  }
  return rows.map((r) => r.trimEnd());
}

/**
 * The lines of the text in `rows`, each of which has room for `room` columns: of a path, or of a remark, that is a line for certain.
 *
 * ⚠ TWO ROWS ARE ONE LINE ONLY WHERE THAT IS HOW THEY WOULD BE DRAWN, never because the first is a full one.
 */
function linesOf(rows, room, columns = columnsOf) {
  const out = [];
  let above = null;     // the row over it: its columns, and those of the word it ends with, as much of that as stands over it too
  for (const row of rows) {
    const word = /^ ?\S+/.exec(row);
    const goesOn = above && word && (word[0][0] === ' '
      ? above.wide + columns(word[0]) > room
      : above.wide + columns(firstOf(row)) > room && above.last + columns(word[0]) > room);
    if (goesOn) out.at(-1).push(row);
    else out.push([row]);
    const wide = columns(row);
    above = { wide, last: goesOn && !/\s/.test(row) ? above.last + wide : columns(/ ?\S*$/.exec(row)[0]) };
  }
  return out.map((parts) => parts.join(''));
}

/** A question in one line: `rows` without what stands before them, each of which has room for `room` columns. */
function sentenceOf(rows, room) {
  const text = [];
  let above = null;     // as in linesOf
  for (const row of rows.map((r) => r.trim()).filter(Boolean)) {
    const broken = above && above.used + columnsOf(firstOf(row)) > room && above.last + columnsOf(/^\S*/.exec(row)[0]) > room;
    // The blank before the first word of a row is not seen there, and there is one column less for the others.
    const blank = above && !broken ? 1 : 0;
    const wide = columnsOf(row);
    text.push(`${blank ? ' ' : ''}${row}`);
    above = { used: wide + blank, last: /\s/.test(row) ? columnsOf(/ ?\S*$/.exec(row)[0]) : wide + (broken ? above.last : blank) };
  }
  return text.join('');
}

const MARGIN_RE = /^ │(?: |$)/;
/** Wider than this, a command of one line has the margin too. */
const ONE_LINE = 80;
/** The rows of a command or a path (`drawn`, with what stands before them), without the margin or the column they stand in. */
function withoutEdge(drawn) {
  const rows = drawn.map((r) => String(r).replace(/\s+$/, ''));
  const margin = rows.every((r) => MARGIN_RE.test(r)) && (rows.length > 1 || columnsOf(rows[0].slice(3)) > ONE_LINE);
  return { margin, rows: rows.map((r) => (margin ? r.slice(3) : r.replace(/^ /, ''))) };
}

/** The rows of a path, or of what else is said over a dialog, as lines of text, in a window `wide` columns wide. */
function textOf(drawn, wide) {
  const { margin, rows } = withoutEdge(drawn);
  return linesOf(rows, wide - (margin ? 4 : 2));
}

/** A line as it is drawn: a tab is the blanks up to the next stop. */
const untab = (l) => l.split('\t').reduce((all, part) => `${all}${' '.repeat(8 - (columnsOf(all) % 8))}${part}`);

const squash = (s) => String(s).replace(/\s+/g, '');
/**
 * Can `row` be nothing but the beginning of a line, under `above`?
 *
 * ⚠ BLANKS AT THE END OF A ROW ARE NOT SEEN. So many of them may stand there that any row which begins with a blank had no room over it, and
 * so may the one before a word that fills a row of its own. And there was room only where that is so with every sign as wide as it can be.
 */
function beginsLine(above, row, room) {
  const wide = mostColumnsOf(/^\S*/.exec(row)[0]);
  return wide > 0 && wide < room - 1 && linesOf([above, row], room, mostColumnsOf).length === 2;
}

/**
 * Is `drawn` (the rows of a command, with what stands before them) how `command` is drawn in a window `wide` columns wide? `it`; and `sure`
 * where no other command would be drawn like that, but for blanks at the ends of its lines: each of them is one row, and none of those
 * could be the rest of the one over it.
 *
 * A dialog of an older version has no margin beside several lines either, and breaks a row wherever that ends, or drops the blank there:
 * of several rows nobody can say then what they are.
 *
 * Letters that were written in parts are drawn as one each (a syllable of Hangul): `it` may be, but nobody is `sure` of that.
 */
function isDrawnAs(command, drawn, wide) {
  const none = { it: false, sure: false };
  const { margin, rows } = withoutEdge(drawn);
  if (squash(rows.join('')) !== squash(command)) {
    const whole = String(command).normalize('NFC');
    return { it: whole !== command && isDrawnAs(whole, drawn.map((r) => String(r).normalize('NFC')), wide).it, sure: false };
  }
  const room = wide - (margin ? 4 : 2);
  const lines = String(command).split('\n').map(untab);
  const as = lines.flatMap((l) => rowsOf(l, room));
  const it = { it: true, sure: rows.length === lines.length && rows.every((r, k) => !k || (margin && beginsLine(rows[k - 1], r, room))) };
  if (as.length === rows.length && as.every((r, k) => r === rows[k])) return it;
  if (margin || rows.join('') !== lines.map((l) => l.trimEnd()).join('')) return none;
  // A row that begins with a blank in the middle of a line had no room for that word over it. Else it is a line of its own.
  const begins = new Set(lines.reduce((all, l) => [...all, all.at(-1) + l.trimEnd().length], [0]));
  let at = 0;
  const own = rows.every((r, k) => {
    const goesOn = !begins.has(at) && r[0] === ' ';
    at += r.length;
    return !goesOn || columnsOf(rows[k - 1]) + columnsOf(/^ *\S*/.exec(r)[0]) > room;
  });
  return own ? it : none;
}

/**
 * The title of a dialog and who asks, which stand side by side (` Bash command · from the general-purpose agent`). In a window without
 * room for that each goes on under itself:
 *
 *    Bash        · from the general-purpose
 *    command     agent
 *
 * `rows`: those from the title on, without the count at its right end. `by`: null where it is not said; `rows`: how many of them it takes.
 */
const TITLE_ROWS = 6;
function titleOf(rows) {
  const at = rows[0].indexOf(' · from ') + 1;
  if (!at) return { title: rows[0].trim(), by: null, rows: 1 };
  const [left, right] = [[], []];
  for (const row of rows.slice(0, TITLE_ROWS)) {
    // Another row, one that is not in two columns.
    if (right.length && (row[at - 1] !== ' ' || !(row[at] || '').trim())) break;
    left.push(row.slice(0, at).trim());
    right.push(row.slice(at).trim());
    if (/(?:^| )agent$/.test(right.at(-1))) return { title: left.join(' ').trim(), by: right.join(' ').slice(2), rows: left.length };
  }
  return { title: left[0], by: right[0].slice(2), rows: 1 };
}

const FIRST_RE = /^\s*(?:❯\s*)?1\.\s/;
const BARE_RE = /^\s+(?:❯ )?(?:Yes|No(?:, and tell Claude what to do differently)?)$/;
/**
 * The answer of a permission without numbers (lib/pane.js detectBarePermission) that begins in `rows[at]`, as one row, and how many rows it takes; null where
 * none does. The No of a page of the web has more words, which a narrow window breaks.
 */
function bareAnswer(rows, at) {
  const row = String(rows[at]).trimEnd();
  if (BARE_RE.test(row)) return { row, high: 1 };
  const rest = /^ {3}(\S.*)$/.exec(String(rows[at + 1] ?? '').trimEnd());
  const both = rest && `${row} ${rest[1]}`;
  return both && BARE_RE.test(both) ? { row: both, high: 2 } : null;
}
/** Where the answers of the lowest dialog in `rows` begin: at its `1.`, or at the upper of the two that have no numbers; -1 where there is none. */
function answersFrom(rows) {
  for (let i = rows.length - 1; i >= 0; i--) {
    if (FIRST_RE.test(rows[i])) return i;
    const one = bareAnswer(rows, i);
    const two = one && bareAnswer(rows, i + one.high);
    if (two && `${one.row}${two.row}`.split('❯').length === 2) return i;
  }
  return -1;
}

module.exports = { columnsOf, rowsOf, sentenceOf, withoutEdge, textOf, isDrawnAs, titleOf, answersFrom, bareAnswer };
