'use strict';
// Cleaning anything a model wrote before the buddy keeps or shows it.
//
// The buddy's lines, its Learned notes and the texts it makes for the library are
// model output. They are shown in the apps and fed back into later prompts, so
// they are held to a narrow shape: plain text, nothing a person cannot see, no
// links, addresses or paths, no markup that could pass for a heading or a code
// block, and a length cap. A line that comes out empty after cleaning is not used.
//
// Claude Code puts a little context of its own into every run, the account's email
// and the working folder among it (seen on 2.1.322), so a buddy could echo them.
// The talker throws away a reply that holds this server's own; anything that looks
// like one is taken out here, however it is wrapped.
//
// NOTE: a reply is read on the daemon's one thread, so every step here costs about
// the same per letter whatever the letters are: repeats have a bound or run to the
// next space, and what needs a whole word is read word by word.
//
// The source stays 7-bit: special characters are built from their code points.

const chars = (...codes) => String.fromCharCode(...codes);
/** [s] as part of a character class. */
const inClass = (s) => s.replace(/[\\\]^-]/g, '\\$&');

/** What breaks a line or controls a terminal (but not tab and newline) becomes a space. */
const BREAKS_RE = /(?![\t\n])[\p{Cc}\p{Zl}\p{Zp}]/gu;
/** Joins two pictures into one: a face breathing out, a heart on fire. */
const JOINER = chars(0x200d);
/** What a person cannot see is dropped: zero-width and direction marks, soft hyphens, tags, private use, half characters. Not a joiner between two pictures. */
const UNSEEN_RE = new RegExp(`(?<!\\p{Extended_Pictographic}[${chars(0xfe0f)}\\u{1f3fb}-\\u{1f3ff}]?)${JOINER}|${JOINER}(?!\\p{Extended_Pictographic})|(?!${JOINER})[\\p{Cf}\\p{Co}\\p{Cs}]`, 'gu');
/** An at sign drawn wide or small is one all the same. */
const AT_RE = new RegExp(`[${chars(0xff20, 0xfe6b)}]`, 'g');
const ELLIPSIS = chars(0x2026);
const LETTER_RE = /\p{L}/u;
const WORDY_RE = /[\p{L}\p{N}\p{M}]/u;

const DOUBLE_QUOTES = `"${chars(0x201c, 0x201d)}`;
/** Marks that open something, marks that close it, and a sentence's own. A straight quote does both. */
const OPENING = `"'(<{[${chars(0x201c, 0x2018, 0xab)}`;
const CLOSING = `"')>}]${chars(0x201d, 0x2019, 0xbb)}`;
const STOPS = `.,!?;:${ELLIPSIS}`;
/** Marks a path can come after: these, and a straight quote that opens something. */
const BEFORE_PATH = `(<{[${chars(0x201c, 0x2018, 0xab, 0x2013, 0x2014)}=:,;|-\0`;

/** Stands where something was taken out until the marks around it are tidied. No text brings one: BREAKS_RE. */
const GONE = '\0';
/** What says something: a letter, a number, or a sign or picture. Marks alone, left where a link was, do not. */
const SAYS_RE = /[\p{L}\p{N}\p{S}]/u;

// Stars and underscores at the edge of a word are emphasis. Inside one (7*9, a_b) or in a face they are its own.
const EMPHASIS_BEFORE_RE = new RegExp(`(^|[\\s${inClass(OPENING)}])[*_]+(?=[\\p{L}\\p{N}/~.\\\\${inClass(OPENING)}])`, 'gu');
const EMPHASIS_AFTER_RE = new RegExp(`(?<=[\\p{L}\\p{N}\\p{M}])[*_]+(?=$|[\\s${inClass(STOPS + CLOSING)}])|(?<=[/${inClass(STOPS + CLOSING)}])[*_]+(?=$|\\s)`, 'gu');

/** Where a sentence ends, before the next one. */
const SENTENCE_END_RE = new RegExp(`[.!?${ELLIPSIS}][${inClass(CLOSING)}]?(?=\\s)`, 'g');

const HOST = '(?:[a-z0-9-]{1,63}\\.){1,5}[a-z]{2,24}';
const LINK_RE = new RegExp(`\\b(?:${[
  '[a-z][a-z0-9+.-]{1,30}:\\/\\/\\S+',
  'www\\.\\S+',
  `(?:${HOST}(?::\\d{2,5}|(?=\\/|[?#][a-z0-9]))|localhost:\\d{2,5})(?:[/?#]\\S*)?`,
  '(?:\\d{1,3}\\.){3}\\d{1,3}(?!\\d)(?::\\d{2,5})?(?:\\/\\S*)?',
  // name:port/..., but not a mark out of ten.
  '[a-z][a-z0-9-]{0,62}:\\d{2,5}\\/(?!\\d)\\S*',
].join('|')})`, 'gi');

const MARK = `[${inClass(OPENING + CLOSING)}]?`;
/** An address with room around its sign, or with the sign spelt out in brackets. One without is found word by word. */
const SPACED_ADDRESS_RE = new RegExp(`[^\\s@]{1,64}\\s?(?:${MARK}@${MARK}|[(\\[{<]\\s?at\\s?[)\\]}>])\\s?[^\\s@]{1,64}\\.[a-z]{2,24}\\b`, 'gi');

/** C:\... and \\server\... */
const DRIVE_RE = /(^|[^\p{L}\p{N}])(?:[a-z]:\\(?=.)|\\\\(?=[\p{L}\p{N}]))/iu;
/** From a slash on: whether a name follows it, and whether another one follows that. */
const NAMES_RE = /\/+([^/]*[\p{L}\p{N}_.-]{2})?[^/]*(\/+[^/])?/uy;

/** Marks left with nothing between them, and the room left before a sentence's own. */
const EMPTY_RE = new RegExp(`[${inClass(OPENING)}] ?\\0 ?[${inClass(CLOSING)}]`, 'g');
const ROOM_RE = new RegExp(` \\0(?=[${inClass(STOPS)}])`, 'g');
/** What starts a list or a heading. Not a countdown (3. 2. 1.), a number that is all there is, or #1. */
const LIST_MARKS_RE = /^(?:[#>*\-+]+(?:\s+|$)|\d{1,2}[.)]\s+(?!\d))+/;
const HEADING_RE = /^[#>]+(?=[\p{L}\s])\s*/u;

/** A reply longer than this is cut before it is read at all: many times what any kind of text may keep. */
const INPUT_MAX = 20_000;

/** [word] with what begins at [from] taken out, but for the marks at its end that are the sentence's. */
function without(word, from) {
  let end = word.length;
  while (end > from && (STOPS.includes(word[end - 1]) || CLOSING.includes(word[end - 1]))) end--;
  return word.slice(0, from) + GONE + word.slice(end);
}

/** The same for an [address], which leaves the marks that open it too. */
function withoutAddress(address) {
  let from = 0;
  while (OPENING.includes(address[from])) from++;
  return without(address, from);
}

/** Whether something can begin at [i]: the start of [word], or after a mark that opens it. */
function opens(word, i) {
  let at = i;
  while (at > 0 && (word[at - 1] === '"' || word[at - 1] === '\'')) at--;
  return at === 0 || BEFORE_PATH.includes(word[at - 1]);
}

/**
 * Where a path begins in [word], or -1. After any other mark than one that opens
 * something it has to be two names deep, and after a letter it is none: a slash is
 * also part of and/or, a.m./p.m., C#/Db and many faces.
 */
function pathAt(word) {
  const drive = DRIVE_RE.exec(word);
  if (drive) return drive.index + drive[1].length;
  let last = word.length - 1;
  while (last >= 0 && !LETTER_RE.test(word[last])) last--;
  for (let i = word.indexOf('/'); i >= 0 && i < last; i = word.indexOf('/', i + 1)) {
    if (word[i - 1] === '/') continue;
    NAMES_RE.lastIndex = i;
    const [, named, deep] = NAMES_RE.exec(word);
    if (!named && !deep) continue;
    for (const start of ['..', '.', '~', '']) {
      const from = i - start.length;
      if (from >= 0 && word.startsWith(start, from) && opens(word, from)) return from;
    }
    if (deep && !WORDY_RE.test(word[i - 1])) return i;
  }
  return -1;
}

/** One word, without the address or the path in it. */
function plain(word) {
  const sign = word.indexOf('@');
  if (sign > 0 && WORDY_RE.test(word.slice(0, sign)) && WORDY_RE.test(word.slice(sign + 1))) return withoutAddress(word);
  const from = pathAt(word);
  return from < 0 ? word : without(word, from);
}

/** One line of text, single-spaced, without what a buddy may not say, and without markup. */
function strip(text) {
  let s = text.replace(BREAKS_RE, ' ').replace(UNSEEN_RE, '').replace(AT_RE, '@').replace(/\s+/g, ' ').trim();
  let took = false;
  // Taking one thing out can put two halves of another together: again, until nothing more comes out.
  for (let pass = 0; pass < 5; pass++) {
    const before = s;
    s = s.replace(/`+|\*{2,}/g, '').replace(EMPHASIS_BEFORE_RE, '$1').replace(EMPHASIS_AFTER_RE, '');
    if (/@|[(\[{<]\s?at\s?[)\]}>]/i.test(s)) s = s.replace(SPACED_ADDRESS_RE, (m) => withoutAddress(m));
    s = s.replace(LINK_RE, (m) => without(m, 0));
    if (/[@/\\]/.test(s)) s = s.split(' ').map(plain).join(' ');
    took = took || s.includes(GONE);
    s = s.replace(/\0(?: ?\0)+/g, GONE).replace(EMPTY_RE, GONE).replace(EMPTY_RE, GONE);
    s = s.replace(ROOM_RE, '').replace(/\0/g, '').replace(/ {2,}/g, ' ').trim();
    if (s === before) return took && !SAYS_RE.test(s) ? '' : s;
  }
  return '';
}

/** [s] in at most [max] characters, ended between two words and never inside a character. */
function cut(s, max) {
  if (s.length <= max) return s;
  let t = s.slice(0, max - 1);
  const last = t.charCodeAt(t.length - 1);
  if (last >= 0xd800 && last <= 0xdbff) t = t.slice(0, -1);
  if (t.endsWith(JOINER)) t = t.slice(0, -1);
  return `${t.replace(/\s+\S*$/, '')}${ELLIPSIS}`;
}

/** A line that stands in quotation marks as a whole, without them. */
function unquoted(s) {
  const quote = (i) => DOUBLE_QUOTES.includes(s[i]);
  if (s.length < 2 || !quote(0) || !quote(s.length - 1)) return s;
  for (let i = 1; i < s.length - 1; i++) if (quote(i)) return s;
  return s.slice(1, -1).trim();
}

/** The whole sentences at the beginning of [s] that fit into [max] characters. Nothing where that is very little. */
function sentences(s, max) {
  let end = 0;
  for (const m of s.slice(0, max + 1).matchAll(SENTENCE_END_RE)) end = m.index + m[0].length;
  return end * 4 > max ? s.slice(0, end) : '';
}

/**
 * One line: single-spaced, no links, no leading markdown, at most `max` characters.
 * @param spoken  somebody says it: one that is too long ends with a sentence rather than in the middle of one
 */
function cleanLine(text, max = 140, { spoken = false } = {}) {
  if (typeof text !== 'string') return '';
  const s = unquoted(strip(text.slice(0, INPUT_MAX)).replace(LIST_MARKS_RE, '').replace(HEADING_RE, '').trim());
  return (spoken && s.length > max && sentences(s, max)) || cut(s, max);
}

/**
 * A block of text (a poem, a tale): lines kept, each cleaned, blank runs folded, capped.
 * Someone speaking keeps the quotation marks, and a list its marks.
 */
function cleanBlock(text, { maxChars = 1200, maxLines = 60 } = {}) {
  if (typeof text !== 'string') return '';
  const out = [];
  for (const l of text.slice(0, INPUT_MAX).split(/\r?\n/)) {
    const indent = /^[ \t]{1,8}/.exec(l);
    const body = strip(l).replace(HEADING_RE, '');
    if (!body && (!out.length || !out[out.length - 1])) continue;
    out.push(body && indent ? indent[0].replace(/\t/g, '  ') + body : body);
    if (out.length >= maxLines) break;
  }
  while (out.length && !out[out.length - 1]) out.pop();
  return cut(out.join('\n'), maxChars);
}

module.exports = { cleanLine, cleanBlock, ELLIPSIS, INPUT_MAX };
