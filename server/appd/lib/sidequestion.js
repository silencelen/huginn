'use strict';
// Claude Code's side question (`/btw <question>`) exists only as an overlay on
// the pane: Claude Code 2.1.322 writes nothing of it to the transcript, and Esc
// closes it. This module reads that overlay off the screen appd already captures
// for the Screen tab, and closes it for the Conversation tab's Dismiss.
//
// ⚠ BY ITS STRUCTURE, NEVER BY ITS WORDS. A session that has been TALKING about
// `/btw` and "Esc to close" shows those words in its conversation all day, and
// an Esc sent to a pane with no overlay up interrupts a running turn or clears
// the person's draft. So the whole frame has to be there, from the bottom of
// the pane up, as Claude Code draws it (captured 2026-12-02, both TUI modes):
//
//   fullscreen (`tui: fullscreen`)              inline (the default TUI)
//   ▔▔▔▔▔▔▔▔ <a notice, sometimes> ▔▔▔ ▔       ❯ /btw <the question as typed>
//                                                 <wrapped on, indented 2>
//       /btw <an earlier question>
//       /btw <this question>                      /btw <an earlier question>
//                                                 /btw <this question>
//         <the answer, or ✻ Answering…>
//                                                   <the answer>
//       ↑/↓ to scroll · c to copy · Esc to close
//   (the footer is the pane's last row)           ↑/↓ to scroll · … · Esc to close
//                                                 (only blank rows below it)
//
// The footer is the last thing on the pane, every item of it reads "<key> to
// <verb>" and the last is "Esc to close"; the questions sit at the footer's
// indent, the answer two columns further in, one blank row between each part;
// and above the questions (and the `(+N earlier /btw)` row past five earlier
// ones), after one blank row, the overlay's top: the border
// row of U+2594 (fullscreen) or the echo of the typed command (inline). A
// conversation always has the composer and the status line under it, so it
// fails the first test, whatever it says.

const crypto = require('node:crypto');
const { stripAnsi, screenHash } = require('./pane');

const ESC = '\u001B';
const BORDER = '▔';
// ⚠ CASE-BLIND: Claude Code 2.1.355 draws `c to copy · f to fork · esc to close` (fixture
// btw/inline-answered-v3-80x24); 2.1.322 drew `… Esc to close`.
const FOOTER_END_RE = /(?:^|\s)esc to close$/i;
/** One footer item: `↑/↓ to scroll`, `c to copy`, `x to clear history`, `Esc to close`. */
const FOOTER_ITEM_RE = /^\S+ to [a-z][a-z ]*$/;
const FOOTER_MAX_ROWS = 8;       // a pane as narrow as 20 columns wraps the 74-character footer onto six rows; the item checks below bound it anyway
const QUESTION_PREFIX = '/btw ';
const QUESTIONS_MAX = 64;
/** Above five earlier questions Claude Code lists the last five under `(+N earlier /btw)`. */
const EARLIER_RE = /^\(\+(\d+) earlier \/btw\)$/;
/** The inline TUI's echo of the command that opened the overlay. */
const ECHO_RE = /^[❯>] \/btw(?:\s|$)/;
const ECHO_MAX_ROWS = 12;
/** Claude Code's own row while the answer is still coming: `✻ Answering…`. */
const ANSWERING_RE = /^\S\s+Answering(?:…|\.\.\.)$/;
/**
 * The answer's box, as Claude Code 2.1.322 sizes it: `maxHeight = max(5, rows -
 * 11 - h)`, h the rows of earlier questions shown (and their `(+N earlier)`
 * row), and content-sized under that. `rows` is the pane's height inline and
 * three less in the fullscreen TUI (measured: 25 answer rows on a 40-row pane,
 * 15 on a 30-row one, one earlier question each). A box shorter than that shows
 * the whole answer; one that tall may hold more below, or be scrolled.
 */
const ANSWER_MIN_ROWS = 5;
const ANSWER_CHROME_ROWS = 11;
const FULLSCREEN_ROWS_LOST = 3;
/** Claude Code's prompt box: a column-0 rule with its caret row right under it. */
const RULE_RE = /^[─━—–_=-]{3,}$/;
/**
 * The prompt box's TOP rule: plain, or with a label at its end, the shape lib/pane
 * BOX_TOP_END_RE reads (`──────── fixcap ─`). Claude Code 2.1.355 writes the session's
 * name there, and appd names every session, so a plain-rule test never saw the box come
 * back (overlayGone) or the rule the inline overlay now draws under its echo.
 */
const TOP_RULE_RE = /^[─━—–_=-]{2,}(?: [^\s\p{Cc}](?:[^\p{Cc}]*[^\s\p{Cc}])? [─━—–_=-])?$/u;
const CARET_ROW_RE = /^[❯!](?:\s|$)/;
const PROMPT_LOOKBACK = 20;

const lead = (s) => s.length - s.replace(/^ +/, '').length;

/** The border row: U+2594 to the right edge, a notice drawn over its left part or not. */
function isBorderRow(s) {
  return s.endsWith(BORDER) && (s[0] === BORDER || s[0] === ' ');
}

function isQuestionRow(s, indent) {
  return lead(s) === indent && s.startsWith(QUESTION_PREFIX, indent) && s.length > indent + QUESTION_PREFIX.length;
}

/**
 * Is the character at plain-text column `col` of a captured row drawn bold?
 * Walks the row the way pane.js stripAnsi does, so the columns agree with the
 * plain text, and keeps the SGR bold state as it goes (38/48/58 colour
 * arguments are skipped, so the 1 of `38;5;1` is not read as bold).
 */
function boldAt(raw, col) {
  let bold = false;
  let seen = 0;
  let i = 0;
  while (i < raw.length) {
    if (raw[i] === ESC) {
      if (raw[i + 1] === '[') {
        let j = i + 2;
        while (j < raw.length && !(raw[j] >= '@' && raw[j] <= '~')) j++;
        if (raw[j] === 'm') {
          const ps = raw.slice(i + 2, j).split(';');
          for (let k = 0; k < ps.length; k++) {
            const n = ps[k] === '' ? 0 : Number(ps[k]);
            if (n === 0 || n === 22) bold = false;
            else if (n === 1) bold = true;
            else if (n === 38 || n === 48 || n === 58) k += ps[k + 1] === '5' ? 2 : ps[k + 1] === '2' ? 4 : 0;
          }
        }
        i = j < raw.length ? j + 1 : raw.length;
      } else if (raw[i + 1] === ']') {
        let j = i + 2;
        while (j < raw.length && raw[j] !== '\u0007' && raw[j] !== ESC) j++;
        i = j < raw.length && raw[j] === '\u0007' ? j + 1 : j;
      } else i += 2;
      continue;
    }
    if (seen === col) return bold;
    seen++;
    i++;
  }
  return false;
}

/**
 * The id the Conversation tab's card and its Dismiss carry: which question of
 * how many, and ALL of it as the overlay's row shows it. Not the answer, which
 * grows while it streams. A pane resized between the card's read and the
 * Dismiss cuts the row elsewhere, so the id changes and the Dismiss is a 409
 * `changed` with the overlay as it is now — never an Esc for a card the person
 * did not see. (It used to be the first 24 characters, and two questions that
 * agreed on them closed each other.)
 */
function sideId(question, index, count) {
  const h = crypto.createHash('sha256').update(`${count}\n${index}\n${question}`).digest('hex');
  return `btw-${h.slice(0, 20)}`;
}

/** The pane's rows, escapes stripped and right-trimmed. */
function plainRows(lines) {
  const raw = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  return raw.map((l) => stripAnsi(String(l ?? '')).replace(/\s+$/, ''));
}

/**
 * The overlay's footer, the last thing drawn on the pane: the bottom run of
 * filled rows (more than one only when it wraps), all at one indent, every item
 * "<key> to <verb>", the last "Esc to close", with a blank row above it.
 * `{top, last, indent}` (row indexes), or null.
 */
function footerOf(plain) {
  let last = plain.length - 1;
  while (last >= 0 && !plain[last]) last--;
  if (last < 1) return null;
  let top = last;
  while (top > 0 && plain[top - 1]) top--;
  if (top < 1 || last - top >= FOOTER_MAX_ROWS) return null;
  const indent = lead(plain[top]);
  if (indent < 1 || indent > 8) return null;
  for (let r = top; r <= last; r++) if (lead(plain[r]) !== indent) return null;
  const footer = plain.slice(top, last + 1).map((s) => s.trim()).join(' ');
  if (!FOOTER_END_RE.test(footer) || !footer.split(' · ').every((it) => FOOTER_ITEM_RE.test(it))) return null;
  return { top, last, indent };
}

/**
 * Is a side-question overlay up — its footer the last thing on the pane? The
 * send gate's question (typing.dialogWhy), and looser than sideQuestion on
 * purpose: the overlay holds the keyboard however its middle is drawn, and a
 * conversation can never END the pane this way, since the prompt box and its
 * status line are always drawn under it.
 */
function overlayUp(lines) {
  return !!footerOf(plainRows(lines));
}

/**
 * Does this read show the overlay GONE — Claude Code's own prompt box back on
 * the pane, and no footer? A torn or half-drawn frame shows neither, and says
 * nothing: only this ends the memo of an Esc (dismissSide, forgetIfGone).
 */
function overlayGone(lines) {
  if (!lines) return false;
  const plain = plainRows(lines);
  if (footerOf(plain)) return false;
  let last = plain.length - 1;
  while (last >= 0 && !plain[last]) last--;
  for (let i = last; i >= Math.max(1, last - PROMPT_LOOKBACK); i--) {
    if (CARET_ROW_RE.test(plain[i]) && TOP_RULE_RE.test(plain[i - 1])) return true;
  }
  return false;
}

/**
 * The side question open on this pane, or null when no overlay is up.
 *
 * @param lines  the pane's rows, as `capture-pane -p -e` gives them (escapes in
 *               or out: the escapes only decide WHICH question the overlay shows
 *               when it lists several — the bold one; with none, the last)
 * @returns {{id:string, question:string, answer:string, answering:boolean, cut:boolean}|null}
 *   question   as the overlay's row shows it (a long one ends in "…" there)
 *   answer     what the overlay shows of the answer, its margin taken off; ''
 *              while Claude Code still says Answering…
 *   cut        the pane does not show all of it: the question's row is cut, or
 *              the overlay is as tall as it gets (the answer may go on below,
 *              or have been scrolled) — the card points at the Screen tab
 */
function sideQuestion(lines) {
  const raw = (Array.isArray(lines) ? lines : String(lines || '').split('\n')).map((l) => String(l ?? ''));
  const plain = raw.map((l) => stripAnsi(l).replace(/\s+$/, ''));

  // 1 — the footer (footerOf).
  const foot = footerOf(plain);
  if (!foot) return null;
  const { indent } = foot;

  // 2 — one blank row, then the answer: rows indented past the questions, or blank.
  const sep = foot.top - 1;
  if (sep < 1 || plain[sep]) return null;
  let q = sep - 1;
  while (q >= 0 && (!plain[q] || lead(plain[q]) >= indent + 2)) q--;
  if (q < 0 || !isQuestionRow(plain[q], indent)) return null;
  // ...which starts right under the one blank row below the questions.
  if (plain[q + 1] || !plain[q + 2] || q + 2 >= sep) return null;
  let end = sep;
  while (end > q + 2 && !plain[end - 1]) end--;
  const rows = plain.slice(q + 2, end);

  // 3 — the questions, one blank row, and the overlay's top.
  let qTop = q;
  while (qTop > 0 && q - qTop < QUESTIONS_MAX && isQuestionRow(plain[qTop - 1], indent)) qTop--;
  // Over five earlier questions, the rest are counted on one row above them.
  const more = qTop > 0 && lead(plain[qTop - 1]) === indent ? EARLIER_RE.exec(plain[qTop - 1].trim()) : null;
  const earlier = more ? Number(more[1]) : 0;
  const gap = qTop - 1 - (more ? 1 : 0);
  if (gap < 1 || plain[gap]) return null;
  let top = gap - 1;
  if (!isBorderRow(plain[top])) {
    // ⚠ Claude Code 2.1.355 (inline, fixture btw/inline-answered-v3-80x24) draws a column-0
    // rule between the echo and the blank row over the questions; the echo is right above it.
    const from = TOP_RULE_RE.test(plain[top]) && top > 0 ? top - 1 : top;
    let k = from;
    while (k > 0 && from - k < ECHO_MAX_ROWS && !ECHO_RE.test(plain[k]) && plain[k] && lead(plain[k]) >= 2) k--;
    if (!ECHO_RE.test(plain[k])) return null;
    top = k;
  }

  // Which question the answer belongs to: the bold row (the rest are dimmed).
  const bold = [];
  for (let r = qTop; r <= q; r++) if (boldAt(raw[r], indent)) bold.push(r);
  const sel = bold.length === 1 ? bold[0] : q;
  const question = plain[sel].slice(indent + QUESTION_PREFIX.length).trim();
  const answering = rows.length === 1 && ANSWERING_RE.test(rows[0].trim());
  const margin = indent + 2;
  // The answer is clipped only when its box is as tall as Claude Code lets it
  // be (ANSWER_*): `sep - q - 2` rows lie between the blank under the questions
  // and the blank over the footer. An answer exactly that tall reads as cut
  // too — the screen cannot tell it from a longer one.
  const fullscreen = isBorderRow(plain[top]);
  const shownEarlier = q - qTop + (more ? 1 : 0);
  const boxMax = Math.max(ANSWER_MIN_ROWS,
    plain.length - (fullscreen ? FULLSCREEN_ROWS_LOST : 0) - ANSWER_CHROME_ROWS - shownEarlier);
  return {
    id: sideId(question, earlier + sel - qTop, earlier + q - qTop + 1),
    question,
    answer: answering ? '' : rows.map((s) => s.slice(Math.min(margin, lead(s)))).join('\n'),
    answering,
    cut: question.endsWith('…') || sep - q - 2 >= boxMax,
  };
}

/** What the tmux server prints when the guarded Esc went, and when it did not. */
const ESC_SENT = 'huginn-side-esc-sent';
const ESC_HELD = 'huginn-side-esc-held';
const ESC_SCROLLED = 'huginn-side-esc-scrolled';

/**
 * The Esc as ONE tmux command, checked and sent inside the tmux server, to the
 * pane the read came from: `if-shell -F` evaluates "the footer's last row,
 * exactly as this read had it, is still the first such row on the pane and on
 * the same row" (`#{C/r:…}` searches the pane as tmux holds it right then) and
 * only then runs `send-keys` to that pane id — no second lookup of the
 * session's name, and no gap between the look and the key for a closed overlay
 * to fall into. The same text quoted higher up the pane makes it hold, never
 * send. argv for `tmux`, or null when this read shows no footer or no pane.
 */
function guardedEscape(pane, lines) {
  if (!/^%\d+$/.test(String(pane || ''))) return null;
  const plain = plainRows(lines);
  const foot = footerOf(plain);
  if (!foot) return null;
  const ere = plain[foot.last].replace(/[.[\]()*+?{}|^$\\]/g, '\\$&');
  const fmt = ere.replace(/[#,}]/g, '#$&');
  // A pane in copy mode takes the Esc itself (and #{C/r:} still searches the base screen): send nothing.
  return ['if-shell', '-F', '-t', pane, `#{&&:#{==:#{pane_in_mode},0},#{==:#{C/r:^${fmt}$},${foot.last + 1}}}`,
    `send-keys -t ${pane} Escape ; display-message -p ${ESC_SENT}`,
    `if-shell -F -t ${pane} '#{pane_in_mode}' 'display-message -p ${ESC_SCROLLED}' 'display-message -p ${ESC_HELD}'`];
}

/**
 * Dismiss: close the overlay with ONE Esc, sent only when a read of the pane
 * taken right before the send still shows THIS side question.
 *
 * ⚠ AN ESC WITH NO OVERLAY UP INTERRUPTS A RUNNING TURN (or empties the
 * person's draft). So: a pane with no overlay, or a different one, gets no key
 * at all; the key itself is checked and sent inside the tmux server (`escape`,
 * guardedEscape); and once an Esc has gone, NO further Esc goes while the pane
 * is byte-for-byte what it was when that one was sent. A Claude Code that has
 * not read the first Esc yet (its event loop stalled) has not repainted either,
 * and a second Esc there closes the overlay AND interrupts the turn under it
 * when it catches up. A repaint means its loop ran, and with it the read of the
 * key. The memo ends only on a read that shows the overlay GONE (overlayGone):
 * never on time, and never on a torn or unreadable frame.
 *
 * The caller holds the session's check-and-act lock around this.
 *
 * @param io.capture  () => rows of the pane (with escapes) or null
 * @param io.escape   (rows) => true when the key went, 'scrolled' when the pane is in tmux copy mode, 'held' when the check in
 *                    the tmux server found the overlay no longer as `rows` had
 *                    it, anything else when tmux failed
 * @param io.recent   { get, set, clear } — the session's memo of the last Esc
 * @returns {{unreadable:true}|{status:number, body:object}}
 */
async function dismissSide(io, id, { settleMs = 1_500, stepMs = 100 } = {}) {
  const now = io.now || Date.now;
  const lines = await io.capture();
  if (!lines) return { unreadable: true };
  const side = sideQuestion(lines);
  if (!side) {
    if (overlayGone(lines)) io.recent.clear();
    return { status: 409, body: { ok: false, reason: 'gone', error: 'no side question is open on that session' } };
  }
  if (side.id !== id) {
    return { status: 409, body: { ok: false, reason: 'changed', error: 'the session shows a different side question now', side } };
  }
  const shot = screenHash(lines.join('\n'));
  const memo = io.recent.get();
  if (memo && memo.id === id && memo.shot === shot) {
    return { status: 409, body: { ok: false, reason: 'pending', error: 'Esc already went to this side question and the screen has not changed since' } };
  }
  const went = await io.escape(lines);
  if (went === 'scrolled') {
    return { status: 409, body: { ok: false, reason: 'scrolled', error: 'the pane is scrolled in tmux (copy mode); leave it, then dismiss again' } };
  }
  if (went === 'held') {
    return { status: 409, body: { ok: false, reason: 'moved', error: 'the screen changed as the key was due, so no Esc was sent' } };
  }
  if (went !== true) {
    return { status: 503, body: { ok: false, reason: 'failed', error: 'tmux did not take the key' } };
  }
  io.recent.set({ id, shot, at: now() });
  for (const until = now() + settleMs; now() < until;) {
    await io.sleep(stepMs);
    const after = await io.capture();
    if (overlayGone(after)) {
      io.recent.clear();
      return { status: 200, body: { ok: true, sent: true, closed: true } };
    }
  }
  return { status: 200, body: { ok: true, sent: true, closed: false } };
}

/** A read that shows the overlay gone ends the session's memo of an Esc; no other read does. */
function forgetIfGone(memos, name, lines) {
  if (memos.has(name) && overlayGone(lines)) memos.delete(name);
}

module.exports = {
  sideQuestion, overlayUp, overlayGone, guardedEscape, dismissSide, forgetIfGone, boldAt, sideId,
  ESC_SENT, ESC_HELD, ESC_SCROLLED,
};
