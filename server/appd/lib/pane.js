'use strict';
// Pure pane-text analysis, split out of the daemon so it can be tested with
// `node --test` against real captured panes (server/test/).

const { createHash } = require('node:crypto');
const { familyOf } = require('./models');

/** The letters of the fingerprint an answer is bound to, and of what goes into it. */
const PRINT = 32;
const { columnsOf, sentenceOf, titleOf, answersFrom, bareAnswer } = require('./drawn');
const { hidesAcross, HIDDEN } = require('./secrets');

/**
 * Cheap stable hash of the screen text. Used to answer "did anything change?"
 * for long-polling, so an idle session costs one held request instead of a
 * capture every second. FNV-1a: not cryptographic, just needs to be fast and
 * to differ when a single cell differs.
 */
function screenHash(text) {
  let h = 0x811c9dc5;
  for (let i = 0; i < text.length; i++) {
    h ^= text.charCodeAt(i);
    h = (h + (h << 1) + (h << 4) + (h << 7) + (h << 8) + (h << 24)) >>> 0;
  }
  return h.toString(16);
}

const ESC = '\u001B';

/** Strips CSI/OSC escapes. Mirrors the client's Ansi.strip. */
function stripAnsi(line) {
  let out = '';
  let i = 0;
  while (i < line.length) {
    if (line[i] === ESC) {
      if (line[i + 1] === '[') {
        let j = i + 2;
        while (j < line.length && !(line[j] >= '@' && line[j] <= '~')) j++;
        i = j < line.length ? j + 1 : line.length;
      } else if (line[i + 1] === ']') {
        let j = i + 2;
        while (j < line.length && line[j] !== '\u0007' && line[j] !== ESC) j++;
        i = j < line.length && line[j] === '\u0007' ? j + 1 : j;
      } else i += 2;
    } else { out += line[i]; i++; }
  }
  return out;
}

// Claude Code's TUI furniture, so a preview can skip it and show real content.
// Verified against live panes on 2026-07-27: '─' rules frame the composer, '❯'
// is the input prompt, '⏵⏵' is the permission-mode hint, and the status line
// carries the model and branch.
const RULE_RE = /^[─-╿\s]+$/;                 // box-drawing only
const PROMPT_MARK_RE = /^\s*[❯>]\s*/;              // '❯ ' input line
// '⏵⏵ auto mode on…', '⏸ manual mode on…', '⏸ plan mode on…'. The paused/plan
// glyph ⏸ (U+23F8) and stop ⏹ (U+23F9) were missing, so a manual- or plan-mode
// hint line was NOT recognised as chrome: it leaked into previews and spent one
// of detectPrompt's four footer-line budget units (captured live 2026-08-10,
// fixtures statusline-{manual,plan}).
const MODE_HINT_RE = /^\s*[⏵⏴⏸⏹▶]{1,2}\s/;
const STATUS_RE = /^\s*\[[^\]]+\]\s+\S/;                // '[andrev] Opus 5 · main'
// The RUNNING-turn spinner, e.g. '✽ Gallivanting…', '◷ …'. ENUMERATED, not a
// range: the old class was [◀-◿…] = U+25C0–U+25FF, which swept in the TUI's
// progress-row glyphs ◯ (workflow) and ◐◑◒◓ (phase) as well as the spinner.
// isChrome() uses this to decide a numbered run above it is a finished turn's
// history — so a workflow progress row drawn under a live plan-approval dialog
// was read as chrome and the whole prompt was discarded (no buttons on either
// client). Now only the true spinner glyphs: the sparkle/asterisk class shared
// with LIVE_STATUS_RE plus the four clock glyphs ◴◵◶◷; the progress/board/effort
// glyphs ◯◐◑◒◓◉⧉ are deliberately excluded (captured live 2026-08-10, fixture
// plan-approval-with-task).
// SPINNER_GLYPHS is that one glyph list, as a character class's contents: SPINNER_RE
// is built from it, and so are lib/typing's working-row patterns.
const SPINNER_GLYPHS = '✢✦✧✳✴✶✷✸✹✺✻✼✽◴◵◶◷·∙∗*+';
const SPINNER_RE = new RegExp(`^\\s*[${SPINNER_GLYPHS}]\\s`);
/** Those of them that Claude Code 2.1 turns through. The others are older, and a status line of somebody's own may begin with one (`◷ 12:45`). */
const SPINNER_NOW = '✢✳✶✻✽·∗*';
// A terminal ANSWERING a query, typed into the composer because nothing was
// reading the tty when the answer arrived. Captured live on 2026-08-26 from
// /v1/sessions?preview=1, where a session's headline was:
//
//     ❯ 4;21;22;23;24;28;32;42;52c
//
// — the tail of a Primary Device Attributes reply (CSI ? … c), whose escape
// prefix the TUI had already consumed, leaving the digits as ordinary typed
// text. DSR replies (CSI row;col R) land the same way.
//
// DELIBERATELY NARROW: anchored at both ends, so it can only ever drop a line
// that is NOTHING but the reply — never a line of content that happens to end
// in one. Written without a nested quantifier for the same reason `authorized`
// avoids one; the group needs a literal ';' to start, so a long run of digits
// cannot make this backtrack.
const DA_REPLY_RE = /^\[?[?>]?[0-9]+(?:;[0-9]+)*[cR]$/;
/** Long enough for the widest real reply seen; short enough to be a "tail". */
const DA_REPLY_MAX = 96;

/**
 * The most recent lines that say something about what the session is doing,
 * newest last. Skips the composer furniture and blank filler; keeps assistant
 * text, tool lines and the spinner status (which is often the only live signal).
 */
function previewLines(lines, max = 3) {
  const keep = [];
  for (let i = lines.length - 1; i >= 0 && keep.length < max; i--) {
    const raw = stripAnsi(lines[i]);
    const t = raw.replace(/\s+$/, '');
    if (!t.trim()) continue;
    if (RULE_RE.test(t)) continue;
    // Claude Code 2.1.355 writes the session's name into the box's top rule (`──── fixcap ─`,
    // the labelled shape BOX_TOP_END_RE reads) and, in its season, draws a lone `/buddy` hint
    // over the box. Neither says what the session is doing; both headlined every idle preview.
    if (BOX_TOP_END_RE.test(t) || t.trim() === '/buddy') continue;
    if (PROMPT_MARK_RE.test(t) && t.replace(PROMPT_MARK_RE, '').trim() === '') continue;
    if (MODE_HINT_RE.test(t)) continue;
    if (STATUS_RE.test(t)) continue;
    // The terminal talking to itself. Tested on the line WITH the prompt mark
    // stripped, because that is how it shows up: sitting in the composer.
    const bare = t.replace(PROMPT_MARK_RE, '').trim();
    if (bare.length <= DA_REPLY_MAX && DA_REPLY_RE.test(bare)) continue;
    // Footer furniture: workflow/board rows persist there long after the run
    // ends, so a dead workflow was headlining the session's preview forever;
    // selector help lines are instructions, not content.
    if (/^\s*[\u25EF\u25D0\u25D1\u25D2\u25D3\u29C9]\s/.test(t)) continue;
    if (/enter to select|to navigate|esc to cancel/i.test(t)) continue;
    keep.push(t.trim().slice(0, 220));
  }
  return keep.reverse();
}

/** So much of an answer is its label. */
const LABEL_MAX = 120;
/** So much of a question is kept, where only the pane has it. */
const QUESTION_MAX = 240;

/**
 * Finds a Claude Code choice prompt in the pane tail and returns it structured,
 * so the phone can offer real buttons instead of asking the user to hit a digit
 * on a screen with no keyboard. Shape being matched (verified against live
 * panes):
 *
 *     Do you want to proceed?
 *     ❯ 1. Yes
 *       2. Yes, and don't ask again
 *       3. No, and tell Claude what to do differently (esc)
 *
 * Only the LAST contiguous run of numbered options is considered, and only when
 * it sits near the bottom of the pane, because older prompts scrolled up in the
 * history are already answered. Returns null when there is nothing to answer —
 * a false positive here would put fake buttons in front of the user, so the
 * matching is deliberately strict: options must be numbered from 1, contiguous,
 * and at a consistent indent.
 */
function detectNumberedPrompt(lines, { body = false, shown = false } = {}) {
  const plain = lines.map((l) => stripAnsi(l).replace(/\s+$/, ''));
  let lastContent = -1;
  for (let i = plain.length - 1; i >= 0; i--) {
    if (plain[i].trim()) { lastContent = i; break; }
  }
  if (lastContent < 0) return null;
  // Look over the WHOLE captured pane, not a fixed lookback. captureScreen
  // captures the visible pane only (no `-S` scrollback), so there is nothing
  // above to climb into by accident, and the run is bounded structurally (it
  // stops AT option 1 and at the first non-indented line — the question). The
  // old `lastContent - 24` cap dropped option 1 whenever the dialog ran taller
  // than 24 rows: a 3-4 option AskUserQuestion with wrapping descriptions does
  // exactly that at a narrow pane width (verified: fine to 72 cols, option 1
  // falls off the window at 64), so the run started at option 2, the "must be
  // 1..n contiguous" check failed, and the whole prompt was discarded — which
  // the owner hit as a real single-question dialog served only as the degraded
  // "answer on the Screen tab" card. Fixture: ask-tall-desc-64.txt.
  const floor = 0;

  const OPTION_RE = /^(\s*)(?:[\u276F>]\s*)?(\d{1,2})[.)]\s+(\S.*)$/;
  // The selector's own help line, drawn under the options.
  const HINT_RE = /enter to select|to navigate|esc to cancel|tab\/arrows/i;

  // Lines that mean the ORDINARY chrome is drawn below this run: the composer,
  // the status line, the mode hint, a spinner. A live selector replaces all of
  // that while it is up, so finding one means the numbered run above it is
  // history rather than a question being asked now. This is the real test, and
  // it is why the footer walk below can afford to be forgiving.
  const isChrome = (line) =>
    PROMPT_MARK_RE.test(line) || STATUS_RE.test(line) ||
    MODE_HINT_RE.test(line) || SPINNER_RE.test(line);

  // How many unrecognised lines may sit between the last option and the bottom.
  // A selector footer is a couple of short help lines; prose under a stale list
  // runs longer, and the chrome test above catches the common case outright.
  const MAX_FOOTER_LINES = 4;

  // Step 1: from the bottom, walk up past the dialog's own furniture to the
  // last option line. Ordinary chrome down there means the options are history.
  //
  // This used to reject ANY line it did not recognise as a hint or a rule, with
  // HINT_RE listing the exact phrases Claude Code drew under a selector. Claude
  // Code then drew different ones — "shift+tab to approve with this feedback",
  // "ctrl+g to edit in Vim · ~/.claude/plans/….md" — and every plan approval and
  // every edit permission stopped being detected at all. The owner saw questions
  // vanish from both clients' conversation views and had to answer them through
  // the raw tmux screen. Matching a list of sentences was the mistake; a footer
  // is now allowed to say anything, in bounded quantity, as long as the chrome
  // that marks a finished turn is absent.
  let i = lastContent;
  let footerLines = 0;
  while (i >= floor && !OPTION_RE.test(plain[i])) {
    const t = plain[i].trim();
    if (t) {
      if (isChrome(plain[i])) return null;
      if (!HINT_RE.test(t) && !RULE_RE.test(plain[i]) && ++footerLines > MAX_FOOTER_LINES) return null;
    }
    i--;
  }
  if (i < floor) return null;

  // Step 2: collect the run, allowing what the AskUserQuestion dialog actually
  // draws between numbered lines (verified against a live capture): indented
  // description lines under each option, and a rule separating the built-in
  // trailing options. Everything else ends the run.
  const opts = [];
  let firstIdx = i;
  // Multi-select options carry a checkbox after the number: "2. [\u2714] Mushrooms".
  // The checkbox is STATE, not label — it is stripped so the label (and with it
  // the fingerprint) stays stable while the user toggles.
  const CHECK_RE = /^\[( |x|X|\u2714|\u2713)\]\s+/;
  const optRows = [];
  for (let j = i; j >= floor; j--) {
    const m = OPTION_RE.exec(plain[j]);
    if (m) {
      optRows.push(j);
      let label = m[3].trim();
      let checked = null;
      const cb = CHECK_RE.exec(label);
      if (cb) {
        checked = cb[1] !== ' ';
        label = label.slice(cb[0].length).trim();
      }
      opts.unshift({
        number: Number(m[2]),
        label: label.slice(0, LABEL_MAX),
        // Anchored to the line START, where the selection caret is actually
        // drawn. Testing the whole line meant any '>' inside an option's TEXT
        // counted as a caret — and "Yes, and don't ask again for echo a > b" is
        // ordinary Claude Code wording. The consequence was not a mis-marked
        // option but a prompt that vanished entirely: two options looked
        // selected, the exactly-one-caret guard below rejected the whole thing,
        // and that permission dialog got no buttons in the app, no options in
        // its notification, and no lock-screen answer. Verified: adding '>' to
        // one option's text flipped detection from true to false.
        selected: /^\s*[\u276F>]/.test(plain[j]),
        ...(checked === null ? {} : { checked }),
      });
      firstIdx = j;
      // The run STARTS at 1 — the contiguity check below requires it — so
      // nothing above option 1 can belong to this dialog. Stopping here is what
      // keeps a numbered PLAN BODY out of the run.
      //
      // Without it the walk kept climbing: the description-line rule two lines
      // down treats any 2+-space indent as an option's description, a plan
      // approval draws its question at indent-3, so the walk sailed past the
      // question and started collecting the plan's own "1. … 2. …" steps as
      // options. Contiguity then failed against the mixed run and the whole
      // prompt was discarded — no card on the phone, none on the desktop, no
      // options in the notification. Permission dialogs escaped only by accident,
      // their question being at indent-1.
      //
      // Asking for a plan and getting numbered steps is the DEFAULT shape, so
      // this was most plan approvals, and the owner had to answer them through
      // the raw Screen tab. Found in the 2026-08 audit; fixtures for both shapes
      // are in test/pane.test.js.
      if (Number(m[2]) === 1) break;
      continue;
    }
    const t = plain[j].trim();
    if (!t) continue;
    if (RULE_RE.test(plain[j])) continue;
    // A description line: indented under its option. A question or any other
    // flush-left content ends the run.
    if (/^\s{2,}/.test(plain[j]) && !MODE_HINT_RE.test(plain[j]) &&
        !STATUS_RE.test(plain[j]) && !PROMPT_MARK_RE.test(plain[j])) continue;
    break;
  }
  if (opts.length < 2) return null;
  // A real dialog is small: AskUserQuestion caps at 4 options and the TUI adds
  // at most "Type something" + "Chat about this" (so <=6), a permission dialog
  // ~4. Ten or more contiguous numbered rows with one caret is a numbered
  // document — a plan body, a markdown list — not a prompt. Refusing it also
  // retires the never-tested multi-digit send path for options >= 10.
  if (opts.length > 9) return null;
  // Must be 1..n contiguous, else this is prose that happens to have numbers.
  for (let k = 0; k < opts.length; k++) {
    if (opts[k].number !== k + 1) return null;
  }
  // A LIVE prompt always has exactly one option marked with the selection
  // caret. Without this, an assistant answer ending in a markdown numbered list
  // matched every other rule — and a false positive is not benign here, because
  // tapping the resulting button types a digit into Claude's composer.
  if (opts.filter((o) => o.selected).length !== 1) return null;

  // The multi-question tab strip, e.g. "\u2190  \u2610 Database  \u2611 Cache  \u2714 Submit  \u2192".
  // Skipped when hunting the question, but returned so the fusion layer can tell
  // WHICH of an N-question AskUserQuestion is on screen (its options alone can be
  // ambiguous between sibling questions with identical choices). Additive: absent
  // for ordinary single-question dialogs.
  const optIndent = Math.min(...optRows.map((k) => indentOf(plain[k])));
  const top = dialogTop(plain, firstIdx, optIndent);
  const title = askTitle(plain, top, firstIdx);
  // A dialog of Claude Code's own has none: a row of boxes over that is somebody's list of things to do.
  const headers = title ? title.headers : optIndent > 0 ? [] : askStrip(plain, firstIdx);

  // Question: the nearest line above the run that is not furniture or a tab
  // header. But a built-in dialog draws PROSE between its question and its
  // options \u2014 the trust dialog's OSC-8 "Security guide" link and a
  // "Claude can read/edit/execute\u2026" notice sit directly above the options, so
  // "nearest" picked the link text as the question. An AskUserQuestion question
  // ENDS with '?' and the built-in ones CONTAIN one, so a line bearing a '?'
  // beats the merely-nearest (captured live 2026-08-10, fixture trust-dialog).
  const wide = dialogWidth(plain, top);
  let asked = { rows: [], text: '' };
  let nearest = -1;
  // What stands over the border of a dialog of Claude Code's own was said before it.
  for (let k = firstIdx - 1; k > (optIndent > 0 ? top : floor - 1); k--) {
    const t = plain[k].trim();
    if (!t || RULE_RE.test(plain[k]) || HEADER_RE.test(plain[k])) continue;
    if (nearest < 0) nearest = k;
    if (t.includes('?')) { nearest = k; break; }
  }
  if (nearest >= 0) asked = questionTo(plain, nearest, top, wide);
  // Under a title of its own nothing but the question stands over the answers: all of it, in as many rows as it takes.
  if (title) {
    const rows = plain.slice(title.to + 1, firstIdx).filter((r) => r.trim());
    asked = isReview(title, opts) ? { rows: [], text: REVIEW }
      : { rows, text: sentenceOf(rows.map(withoutMargin), wide - (rows.some((r) => BODY_MARGIN_RE.test(r)) ? 6 : 4)) };
  }
  const question = asked.text.slice(0, QUESTION_MAX);
  const recommended = consentRecommended(plain, opts);
  const shows = dialogBody(plain, firstIdx, optRows);
  const bodyDigest = bodyDigestOf([...shows.rows, ...yesGoesOn(plain, optRows, opts)]);
  const asks = !!title || drawsAskRows({ options: opts });
  const prompt = {
    question,
    options: opts,
    // Any checkbox present means the dialog wants a SET, and answering it takes
    // the toggle-review-submit dance rather than digit-and-Enter.
    multiSelect: opts.some((o) => typeof o.checked === 'boolean'),
    ...(headers.length ? { headers } : {}),
    // Additive, and absent for every ordinary dialog: appd has an opinion about
    // exactly one prompt, and only because leaving it unanswered destroys work.
    ...(recommended ? { recommended } : {}),
    // What the dialog SHOWS above its options — the command, the diff, the plan.
    // A short digest rather than the text, because it rides every /screen poll;
    // promptFingerprint folds it in (see dialogBodyRows for why it exists).
    ...(bodyDigest ? { bodyDigest } : {}),
    // How long it still waits, where the dialog says so; and that it asks because something is deleted.
    ...(shows.waitsMs != null ? { waitsMs: shows.waitsMs } : {}),
    ...alsoSaid(shows),
    ...(shown ? { shown: shownOf(shows, question, opts, headers, asks), line: shows.line } : {}),
    ...(body ? bodySaid(shows, asked, optionsSaid(plain, optRows), opts.map((o) => o.label)) : {}),
  };
  // What only this daemon asks of it, and no client is told: whose question it is (`asks`: the model's; `own`: Claude Code's, whose
  // dialogs stand a column in and have no such title), and which answers have no more than their beginning for a label (`begun`).
  Object.defineProperties(prompt, { asks: { value: asks }, own: { value: !asks && optIndent > 0 }, begun: { value: begunOf(plain, optRows, asks) } });
  return prompt;
}

// ---- the dialog's BODY, which is half of what a question IS -----------------
//
// ⚠ THE OPTIONS ARE NOT THE QUESTION. Every Bash permission dialog asks "Do you
// want to proceed?" over the same Yes / Yes, and don't ask again… / No rows, and
// every Edit, Write, MCP-tool and plan-approval dialog shares its wording with
// every other one of its kind. The answer fingerprint used to be the question
// and the labels and nothing else, so two DIFFERENT commands waiting in the same
// pane — parallel subagents queue their prompts there — had one identity: a Yes
// tapped on a notification for one command passed the guard while the pane was
// showing the other, and both the hook path and the keystroke path approved it.
// The command, the diff, the plan: that is what the owner actually looked at.
//
// So the body is the dialog's own rows between its top border and option 1, as
// DRAWN. Normalised only where the TUI's drawing carries no meaning of its own:
// trailing blanks (tmux trims them anyway), blank rows, the width of the
// dialog's structural rules, and the multi-question tab strip, whose ☐/☒ marks
// are answer STATE. The rows are NOT re-joined into one line to undo the
// wrapping: tmux drops the space a wrap leaves at the end of a row, so a
// rejoined `rm -rf ~ /tmp/x` and `rm -rf ~/tmp/x` would be the same string at the
// width where that space falls on the edge. Binding to the rows as drawn means a
// RESIZE between the read and the tap changes the identity, and that answer is
// refused as `changed` and re-offered — a re-tap, never a wrong approval.
//
// ⚠ WHERE THE DIALOG STARTS IS DECIDED BY ITS STRUCTURE, NOT ITS GLYPHS. A rule
// is a run of `─` — and a command can print one. If the nearest `─` row above
// the options counted as the border, a command could carry a fake border and
// make everything above it (`rm -rf ~`) vanish from its identity. Claude Code
// draws a permission dialog's own rules at the dialog's edge and every row of
// its CONTENT one column in (` Bash command`, ` rm -rf …`, ` ❯ 1. Yes`), so a
// rule only counts as the dialog's own when it sits left of the options. A
// dialog that draws its content at the edge (AskUserQuestion — model-written,
// and answered through the hook's own exact text when it is installed) falls
// back to the nearest rule of any indent.
const HEADER_RE = /^\s*([☐☑☒]\s|←\s)/;
// A dialog's top border: `─` and nothing else (a rule that carries a session
// name is the input box's, not a dialog's); corners for the older boxed layout.
const DIALOG_TOP_RE = /^\s*[╭┌]?─{20,}[╮┐]?\s*$/;
// The dashed rule a dialog draws around a command, a diff or a plan.
const DASHED_RULE_RE = /^\s*╌{10,}\s*$/;
const indentOf = (s) => /^\s*/.exec(String(s))[0].length;

/**
 * Where the dialog whose option 1 sits on row `firstIdx` begins: the index of
 * its top border, or -1 when the border is not on screen (a dialog taller than
 * the pane, whose visible rows are then all its own).
 *
 * A plan approval draws the PLAN in a dashed box above a second border that
 * carries the question, so a border with a structural dashed rule straight above
 * it is followed up past that box to the plan's own border. Since 2.1.355 it has
 * none of its own: it stands right under the row of `▔` that ends the conversation.
 */
const PLAN_TOP_RE = /^(?:▔{3}|.*▔$|\s*[╭┌]?─{20,}[╮┐]?\s*$)/;
function dialogTop(plain, firstIdx, optIndent) {
  const structural = (row) => indentOf(row) < optIndent;
  const above = (from, re) => {
    for (let k = from; k >= 0; k--) {
      if (re.test(plain[k]) && structural(plain[k])) return k;
    }
    return -1;
  };
  if (optIndent === 0) {
    // No pad to tell a border from content: the nearest rule of any indent.
    for (let k = firstIdx - 1; k >= 0; k--) if (DIALOG_TOP_RE.test(plain[k])) return k;
    return -1;
  }
  let top = above(firstIdx - 1, DIALOG_TOP_RE);
  while (top > 0) {
    let k = top - 1;
    while (k >= 0 && !plain[k].trim()) k--;
    if (k < 0 || !DASHED_RULE_RE.test(plain[k]) || !structural(plain[k])) break;
    const open = above(k - 1, DASHED_RULE_RE);
    top = open < 0 ? -1 : above(open - 1, PLAN_TOP_RE);
  }
  return top;
}

/** How many columns the window has: as many as the dialog's border, or as the last rule of its that is in sight. Null where there is none. */
function dialogWidth(plain, top) {
  const rule = top >= 0 ? plain[top] : plain.findLast((r) => DASHED_RULE_RE.test(r) || /^─{20,}$/.test(r));
  return rule === undefined ? null : rule.trim().length;
}

/**
 * The question that ends on row `last`: its rows, and its words in one line. It begins further up where the next word had no room in the
 * row over it: "Do you want to allow Claude to fetch this" and, under that, "content?".
 */
function questionTo(plain, last, top, wide) {
  let from = last;
  const goesOn = (over, row) => over.trim() && !RULE_RE.test(over) && !HEADER_RE.test(over) && !NOTE_RE.test(over) && indentOf(over) === indentOf(row)
    && columnsOf(over.trim()) + 1 + columnsOf(/\S+/.exec(row)[0]) > wide - 2;
  while (wide && from - 1 > top && goesOn(plain[from - 1], plain[from])) from--;
  const rows = plain.slice(from, last + 1);
  return { rows, text: sentenceOf(rows, wide - 2) };
}

/** The parts of a question that has several, as it was drawn before 2.1.355: a row of boxes right under the border over it. */
function askStrip(plain, firstIdx) {
  for (let k = firstIdx - 1; k >= 0; k--) {
    if (!HEADER_RE.test(plain[k])) continue;
    let over = k - 1;
    while (over >= 0 && !plain[over].trim()) over--;
    if (over >= 0 && !DIALOG_TOP_RE.test(plain[over])) continue;
    return plain[k].trim().split(/\s{2,}/).map((part) => /^([☐☑☒])\s+(.+)$/.exec(part.trim()))
      .filter((m) => m && !/^submit$/i.test(m[2].trim())).map((m) => ({ label: m[2].trim(), checked: m[1] !== '☐' }));
  }
  return [];
}

/**
 * Since Claude Code 2.1.355 a question of the model's own stands a column in like every other dialog, under a title that only it has:
 * `Ask · Trees`, or the parts of one that has several, `Ask  Trees ✔   Time   Submit`, which take more rows in a narrow pane. `top`:
 * the border over it, `from` and `to`: the rows of that title; `headers`: its parts, as before. Null where there is none in sight.
 *
 * It stands right under the dialog's border, where neither a command nor the words of a question can.
 */
const ASK_TITLE_RE = /^ {1,3}Ask(?: · | {2,})(\S.*)$/;
const ASK_LAST_RE = /(?:^|\s)Submit$/;
const ASK_TITLE_ROWS = 6;
/** What it asked over its last answers before that form had no words for it. */
const REVIEW = 'Ready to submit your answers?';
/** Is it that page? A question may have such an answer, too, but not in several parts and with nothing beside it but this. */
const isReview = (title, opts) => title.several && opts.map((o) => o.label).join() === 'Submit answers,Cancel';
function askTitle(plain, top, firstIdx) {
  if (top < 0) return null;
  let from = top + 1;
  while (from < firstIdx && !plain[from].trim()) from++;
  const m = from < firstIdx ? ASK_TITLE_RE.exec(plain[from]) : null;
  if (!m) return null;
  if (/^ *Ask · /.test(plain[from])) return { top, from, to: from, headers: [{ label: m[1].trim(), checked: false }] };
  let to = from;
  while (to < firstIdx - 1 && to - from < ASK_TITLE_ROWS && plain[to].trim() && !ASK_LAST_RE.test(plain[to])) to++;
  if (!ASK_LAST_RE.test(plain[to])) to = from;
  const parts = [m[1], ...plain.slice(from + 1, to + 1)].join('   ').trim().split(/\s{2,}/).filter((t) => !/^submit$/i.test(t));
  return { top, from, to, several: true, headers: parts.map((t) => ({ label: t.replace(/\s[✔✓]$/, ''), checked: /\s[✔✓]$/.test(t) })) };
}

/**
 * The dialog's body rows, as drawn, between its top border and option 1.
 *
 * @param plain    the pane, ANSI stripped and right-trimmed
 * @param firstIdx the row option 1 is drawn on
 * @param optRows  every option row of the run (their indent is the dialog's
 *                 content column; the selection caret is drawn in that column,
 *                 so the minimum over the run does not move with the caret)
 */
function dialogBodyRows(plain, firstIdx, optRows) {
  return dialogBody(plain, firstIdx, optRows).rows;
}

/**
 * `Bash command          1 of 2`, since Claude Code 2.1.355: the place of this request in the line of those that wait, and how many
 * have come into that. The first number stays while its question stands, and the next one has the next; once nobody waits it begins
 * again. The second goes up whenever another helper asks for something: read as a part of the question it made ANOTHER of the dialog
 * that stood, whose answer was refused then and which was told of anew.
 */
const COUNT_RE = /(\S) {2,}(\d{1,3}) of (\d{1,3})$/;
/** Where the title leaves less room than this beside it, the count is not drawn. */
const COUNT_ROOM = 14;

/**
 * The same, with the places in them where the dialog leaves a gap or draws a rule (`gaps`), and whether its top border is on the
 * pane (`whole`): without that nobody can say what else belongs to it. `line`: its `place` in the line, null where it does not say that,
 * and whether that is `counted` there. `head`: its title and who asks, in as many `rows` as those take. `note`: what Claude Code itself
 * says over its question of why it asks.
 */
function dialogBody(plain, firstIdx, optRows) {
  const indents = (optRows && optRows.length ? optRows : [firstIdx]).map((k) => indentOf(plain[k]));
  const optIndent = Math.min(...indents);
  const top = dialogTop(plain, firstIdx, optIndent);
  const rows = [];
  const gaps = new Set();
  // Where what the dialog itself says begins: under the last rule round the command. Without a rule that is nowhere: a tool's
  // input may stand there, or a question of the model's own, whose words are not believed.
  let own = Infinity;
  // The tab strip is the first thing under the border, and stands by itself. Any other row that looks like one is somebody's list of
  // things to do, or a question that begins with a box.
  let strip = top + 1;
  while (strip < firstIdx && !plain[strip].trim()) strip++;
  const headed = top >= 0 && optIndent > 0 ? strip : -1;
  const line = { place: null, counted: false };
  if (top < 0 || !HEADER_RE.test(plain[strip]) || (plain[strip + 1] || '').trim()) strip = -1;
  const title = askTitle(plain, top, firstIdx);
  for (let k = top + 1; k < firstIdx; k++) {
    const row = plain[k];
    // The dialog's own rules, whose width is the pane's and nothing else's.
    if (!row.trim() || (RULE_RE.test(row) && indentOf(row) < optIndent)) {
      if (DASHED_RULE_RE.test(row)) own = rows.length;
      gaps.add(rows.length);
      continue;
    }
    if (k === strip || (title && k >= title.from && k <= title.to)) continue;
    const count = k === headed ? COUNT_RE.exec(row) : null;
    if (count) Object.assign(line, { place: Number(count[2]), counted: true });
    else if (k === headed && columnsOf(row) + COUNT_ROOM <= plain[top].trim().length) line.place = 1;
    rows.push(count ? row.slice(0, count.index + 1) : row);
  }
  const { title: what, by, rows: high } = headed >= 0 && !title && rows.length ? titleOf(rows) : { rows: 0 };
  const head = high ? { rows: high, text: [what, by].filter(Boolean).join(' · ') } : null;
  // Without a rule in sight (a window too low for it) the clock is no part of the question all the same, but nobody says whose it
  // is. A question of the model's own is drawn at the edge, and keeps every word.
  const waitsMs = own < Infinity ? takeCountdown(rows, gaps, own, optIndent)
    : (optIndent > 0 && takeCountdown(rows, gaps, 0, optIndent), null);
  const removes = rows.some((r, k) => k >= own && REMOVES_RE.test(withoutMargin(r)));
  // Of a dialog that is taller than its pane, what is there of the command: the rows over the rule that ends it.
  const tail = top < 0 && Number.isFinite(own) ? rows.slice(0, own) : null;
  return { rows, gaps, whole: top >= 0, waitsMs, removes, tail, line, head, note: top >= 0 && optIndent > 0 ? remarks(rows, gaps, own, plain[top].trim().length) : '' };
}

/** The margin beside what Claude Code says over its question, where that takes more than one row. */
const NOTE_RE = /^\s*│ ?/;

/**
 * That itself, a line for each remark: they stand under the last rule, with a blank row after each. Of one that has a password broken into
 * two of its rows nothing is said but that (HIDDEN): how those go together is not known for certain.
 */
function remarks(rows, gaps, own, wide) {
  const ends = [...gaps].filter((g) => g > own && g < rows.length).sort((a, b) => a - b);
  return ends.map((end, n) => rows.slice(n ? ends[n - 1] : own, end)).filter((r) => r.length).map((r) => {
    const said = r.map((row) => row.replace(NOTE_RE, ''));
    return hidesAcross(said.join('\n')) ? HIDDEN : sentenceOf(said, wide - (NOTE_RE.test(r[0]) ? 4 : 2));
  }).join('\n');
}

// Claude Code takes some permission questions back by itself (a command that may delete more than it should, asked while nobody
// may be there: two minutes, measured on 2.1.355), and counts down in a row between the command and the question. Read as a row
// like the others, that clock made ANOTHER question of the dialog every second: the answer to the one that was shown was refused,
// and each poll brought a "new" one. So the sentence is taken out of the rows, and its clock is handed on by itself.
//
// Only that very sentence goes, only from under the rules round the command, and only where the dialog draws its own words: a
// command that prints it stays in the identity and is not believed about the time.
const COUNTDOWN_RE = /^⚠ Claude Code will automatically block this request in (\d{1,3}):([0-5]\d), to avoid holding up an unattended session$/;
const COUNTDOWN_ROWS = 12;
/** Its reason for asking about a command that deletes. */
const REMOVES_RE = /^\s*Dangerous rm operation\b/;

/** Takes the countdown out of `rows` (and moves `gaps` with it): the milliseconds it says, or null when there is none. */
function takeCountdown(rows, gaps, from, indent) {
  for (let k = rows.length - 1; k >= from; k--) {
    if (indentOf(rows[k]) !== indent || !rows[k].trim().startsWith('⚠ ')) continue;
    for (let n = 1; n <= COUNTDOWN_ROWS && k + n <= rows.length; n++) {
      const m = COUNTDOWN_RE.exec(rows.slice(k, k + n).map((r) => r.trim()).join(' '));
      if (!m) continue;
      rows.splice(k, n);
      const moved = [...gaps].map((g) => (g <= k ? g : Math.max(k, g - n)));
      gaps.clear();
      for (const g of moved) gaps.add(g);
      return (Number(m[1]) * 60 + Number(m[2])) * 1000;
    }
    return null;
  }
  return null;
}

/**
 * Which question this is for somebody who has been told of it: the same whatever the width of the pane, the caret or what is being
 * typed into an answer; null when that cannot be said (a part of it is out of sight, or it has several parts). To tell a new
 * question by, never to answer one: that is the fingerprint, which is bound to every row.
 */
function shownOf({ rows, whole, head }, question, opts, headers, asks = drawsAskRows({ options: opts })) {
  if (!whole || headers.length > 1) return null;
  const said = asks ? [question] : head ? [head.text, ...rows.slice(head.rows).map(withoutMargin)] : rows.map(withoutMargin);
  return createHash('sha256').update(said.join('').replace(/\s+/g, '')).digest('hex').slice(0, PRINT);
}

/** The body as a digest, or null when the dialog draws nothing above its options. It goes into the fingerprint, and is as hard to make as that. */
function bodyDigestOf(rows) {
  if (!rows.length) return null;
  return createHash('sha256').update(rows.join('\n')).digest('hex').slice(0, PRINT);
}

// ---- the body in words, for whoever is asked away from the screen -----------
//
// "Do you want to proceed?" says nothing about what it is that would proceed, so
// a client that offers a Yes outside the session's screen has to show that too,
// or it must not offer the Yes. The digest above only names the body; this is it.
//
// It rides a /screen answer only when it was asked for (`?body=1`): the frame
// already carries the same rows among its lines, and the apps poll it for hours.

/** So much of a body is said in words. More than that is read on the screen. */
const BODY_ROWS_MAX = 40;
const BODY_CHARS_MAX = 4000;
/** Claude Code's own note that it draws less than there is. */
const BODY_MORE_RE = /^\s*(?:…|\.\.\.)\s*(?:\+\s*)?\d+\s+(?:more\s+)?lines?\b/i;
/** These have what stands beside them drawn in another order than it is in. */
const BODY_TURNED_RE = /[\u061c\u200e\u200f\u202a-\u202e\u2066-\u2069]/;
const drawnTurned = (...texts) => texts.some((t) => BODY_TURNED_RE.test(t));
/** What it advertises over a command, about the row below. It says nothing of what is asked. */
const BODY_TIP = 'Tip: auto mode handles these prompts for you — choose "switch to auto mode" below';
const BODY_TIP_ROWS = 6;
/** The margin it draws beside a command of more than one row. */
const BODY_MARGIN_RE = /^(\s*)│ ?/;
/** Whether an answer is ticked says nothing of what it is. */
const BODY_TICK_RE = /^(\s*(?:[❯>]\s*)?\d+\.\s+)\[[ xX✔✓]\]\s+/;
/** Under the last option of a dialog that is taller than its pane: so much of it is out of sight. */
const HIDDEN_ABOVE_RE = /^ ?↑ \d+ more lines?$/;
const withoutMargin = (row) => row.replace(BODY_MARGIN_RE, '$1');
/** Under the last box of a question that takes several answers. It is none of them. */
const ASK_SUBMIT_RE = /^\s+(?:❯\s*)?Submit$/;
/** Under the last option: which keys do what. */
const BODY_KEYS_RE = /enter to select|to navigate|esc to cancel|tab\/arrows|shift\+tab to /i;

/**
 * The options that go on in the rows under them, as those are drawn: the rest of a long answer, or what it means. A button has only
 * the first row of that, so whoever presses it has to be told of the others.
 */
function optionsSaid(plain, optRows, only = null) {
  const at = [...optRows].sort((a, b) => a - b);
  return at.flatMap((k, n) => {
    if (only != null && k !== only) return [];
    const last = n === at.length - 1;
    const under = [];
    for (let j = k + 1; j < (last ? plain.length : at[n + 1]); j++) {
      const none = !plain[j].trim() || RULE_RE.test(plain[j]) || HIDDEN_ABOVE_RE.test(plain[j]) || ASK_SUBMIT_RE.test(plain[j]);
      if (last && (none || BODY_KEYS_RE.test(plain[j]))) break;
      if (!none) under.push(plain[j]);
    }
    const pad = Math.min(...under.map(indentOf));
    return under.length ? [plain[k].replace(BODY_TICK_RE, '$1').replace(/^\s*(?:[❯>]\s*)?/, ''), ...under.map((r) => `   ${r.slice(pad)}`)] : [];
  });
}

/**
 * The numbers of the answers whose label is only their beginning: it is longer than a label may be, or goes on in the row under it. In a
 * dialog of Claude Code's own that is all that stands there. Under an answer of a question it may be what that means as well: the label
 * goes on where the first word of that row had no room left beside it.
 */
function begunOf(plain, optRows, asks) {
  const at = [...optRows].sort((a, b) => a - b);
  const wide = Math.max(...plain.filter((r) => /^─{20,}$/.test(r)).map((r) => r.length), 0);
  return at.filter((k, n) => {
    const said = plain[k].replace(BODY_TICK_RE, '$1').replace(/^\s*(?:[❯>]\s*)?\d+[.)]\s+/, '');
    if (said.length > LABEL_MAX) return true;
    const next = plain[k + 1];
    const none = next === undefined || k + 1 === at[n + 1] || !next.trim() || RULE_RE.test(next) || HIDDEN_ABOVE_RE.test(next) || ASK_SUBMIT_RE.test(next)
      || (n === at.length - 1 && BODY_KEYS_RE.test(next));
    if (none) return false;
    return !asks || columnsOf(plain[k]) + 1 + columnsOf(/\S+/.exec(next)[0]) > (wide || Infinity) - 2;
  }).map((k) => parseInt(plain[k].replace(/^\s*(?:[❯>]\s*)?/, ''), 10));
}

/**
 * The rest of every "Yes, and …" that goes on in the rows under it. An option's label is only its first row, and what is allowed
 * for good may stand in the second ("Yes, and always allow access to … from this / project"), so a tap is bound to that as well.
 * Only for these: the rows under another option say what it means, and an AskUserQuestion's draw what is highlighted.
 */
function yesGoesOn(plain, optRows, opts) {
  const lasting = new Set(opts.filter((o) => /^yes, /i.test(o.label)).map((o) => o.number));
  if (!lasting.size) return [];
  // And what is on the row itself, where the label had no room for it.
  const long = optRows.filter((k) => plain[k].length > LABEL_MAX).map((k) => plain[k].replace(/^\s*(?:[\u276F>]\s*)?/, ''))
    .filter((r) => lasting.has(parseInt(r, 10)) && r.replace(/^\d+\.\s+/, '').length > LABEL_MAX);
  return [...long.sort(), ...optRows.filter((k) => lasting.has(Number(/^\s*(?:[\u276F>]\s*)?(\d+)\./.exec(plain[k])?.[1])))
    .sort((a, b) => a - b).flatMap((k) => optionsSaid(plain, optRows, k))];
}

/**
 * What a dialog shows above its options: the command, the diff, the folder, and its question. `body` is its rows as they are
 * drawn, without the indent that all of them have and with an empty row where it leaves a gap, and after those what belongs to
 * its `options` (optionsSaid). Its title and what is `asked` have one row each, however many they are drawn in. `bodyCut`: there is
 * more to it than that, or may be, or it is not in the order in which it is drawn, which goes for the `labels` of its options as well.
 */
function bodySaid({ rows, gaps, whole, tail, head }, asked = { rows: [] }, options = [], labels = []) {
  const parts = [[]];
  rows.forEach((row, k) => { if (gaps.has(k) && parts.at(-1).length) parts.push([]); parts.at(-1).push(row); });
  if (head && head.rows > 1 && head.rows <= parts[0].length) parts[0].splice(0, head.rows, `${' '.repeat(indentOf(parts[0][0]))}${head.text}`);
  const its = parts.at(-1).lastIndexOf(asked.rows.at(-1)) - asked.rows.length + 1;
  if (asked.rows.length > 1 && its >= 0 && asked.rows.every((r, k) => parts.at(-1)[its + k] === r)) {
    parts.at(-1).splice(its, asked.rows.length, `${' '.repeat(indentOf(asked.rows[0]))}${asked.text}`);
  }
  // Only the very words, and only in the part that comes before the command: a command may say the same.
  const first = parts[0];
  const tip = first.findIndex((r) => r.trim().startsWith('Tip: '));
  for (let n = 1; tip >= 0 && n <= BODY_TIP_ROWS; n++) {
    if (first.slice(tip, tip + n).map((r) => r.trim()).join(' ') === BODY_TIP) { first.splice(tip, n); break; }
  }
  const said = parts.filter((p) => p.length).map((p) => (p.every((r) => BODY_MARGIN_RE.test(r)) ? p.map(withoutMargin) : p));
  const pad = Math.min(...said.flat().map(indentOf));
  const lines = [...said.map((p) => p.map((r) => r.slice(pad))), ...(options.length ? [options] : [])].reduce((all, p) => (all.length ? [...all, '', ...p] : p), []);
  const body = lines.slice(0, BODY_ROWS_MAX).join('\n').slice(0, BODY_CHARS_MAX);
  const cut = !whole || body.length < lines.join('\n').length || [...rows, ...options].some((r) => BODY_MORE_RE.test(withoutMargin(r))) || drawnTurned(...rows, ...options, ...labels);
  // Its command's end, as it begins the body. Not for the apps: lib/askwords.js puts the command's start in its place.
  const end = tail && tail.length && said.length ? said[0].slice(0, tail.length).map((r) => r.slice(pad)).join('\n') : null;
  return { ...(body ? { body } : {}), ...(cut ? { bodyCut: true } : {}), ...(end !== null && body.startsWith(end) ? { tail: end } : {}) };
}

// ---- the folder-trust dialog, unnumbered ------------------------------------
//
// Claude Code 2.1.296 (captured live 2026-10-10, fixture
// trust-dialog-unnumbered-80) draws the trust dialog WITHOUT option numbers and
// with "No, exit" first and pre-selected:
//
//    ❯ No, exit
//      Yes, I trust this folder
//
//    Enter to confirm · Esc to cancel
//
// The numbered detector above rightly refuses that shape, and loosening it for
// every unnumbered list would read conversation as dialogs. So this recognises
// exactly this one dialog — the two known rows, the trust question above them,
// the `Enter to confirm` footer, one caret — and marks it `unnumbered`: its
// `number`s are positions, and /answer moves the caret with arrow keys instead
// of typing a digit (a digit typed here goes nowhere useful).
//
// Claude Code 2.1.355 (captured 2026-12-22, fixture trust-dialog-v3-80) keeps the two rows and
// the pre-selected "No, exit", but asks `Trust this folder?` where it used to ask "Is this a
// project you created or one you trust?", and lowercases the footer (`enter to confirm · esc to
// cancel`). Either question is the trust question; the footer is matched case-blind.
const TRUST_ROW_RE = /^\s*(❯)?\s*(No, exit|Yes, I trust this folder)\s*$/;
const TRUST_QUESTION_RE = /Is this a project you created or one you trust\?|^Trust this folder\?$/;

function detectTrustDialog(lines, { body = false } = {}) {
  const plain = (lines || []).map((l) => stripAnsi(l).replace(/\s+$/, ''));
  let i = plain.length - 1;
  while (i >= 0 && !plain[i].trim()) i--;
  if (i < 0 || !/^\s*enter to confirm\b/i.test(plain[i])) return null;
  i--;
  while (i >= 0 && !plain[i].trim()) i--;
  const rows = [];
  while (i >= 0 && TRUST_ROW_RE.test(plain[i])) { rows.unshift(i); i--; }
  if (rows.length !== 2) return null;
  const options = rows.map((k, idx) => {
    const m = TRUST_ROW_RE.exec(plain[k]);
    return { number: idx + 1, label: m[2], selected: !!m[1] };
  });
  if (options.filter((o) => o.selected).length !== 1) return null;
  if (options[0].label === options[1].label) return null;
  const q = plain.slice(Math.max(0, rows[0] - 20), rows[0]).map((t) => t.trim()).find((t) => TRUST_QUESTION_RE.test(t));
  if (!q) return null;
  // The folder it asks about is in the body: a trust answer binds to the path.
  const shows = dialogBody(plain, rows[0], rows);
  const bodyDigest = bodyDigestOf(shows.rows);
  return {
    question: q.slice(0, QUESTION_MAX), options, multiSelect: false, unnumbered: true,
    ...(bodyDigest ? { bodyDigest } : {}),
    ...(body ? bodySaid(shows) : {}),
  };
}

// ---- a permission that Claude Code would rather not give ----------------------
//
// Where auto mode may not decide by itself (its check is out of reach, or has flagged the action), Claude Code 2.1.355 asks with "No"
// first and chosen, and without numbers. It says why over the question:
//
//   ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌
//    │ Auto mode can't check actions in this session, so this one needs your
//    │ approval
//    Do you want to proceed?
//    ❯ No
//      Yes
//    tab to amend · esc to cancel
//
// As with the trust dialog its `number`s are places, and it is answered by moving the caret. Only one with a question of Claude Code's
// own over these two rows, and under its border or, where that is out of sight, under the rule that ends the command.
const BARE_ASKS_RE = /^Do you want to .*\?$/;
/** A dialog that is taller than its window says so under its answers. */
const ABOVE_RE = /^\s*↑ \d+ more lines?$/;

function detectBarePermission(lines, { body = false, shown = false } = {}) {
  const plain = (lines || []).map((l) => stripAnsi(l).replace(/\s+$/, ''));
  let i = plain.length - 1;
  while (i >= 0 && !plain[i].trim()) i--;
  if (i < 0 || !/^\s.*\besc to cancel$/i.test(plain[i])) return null;
  const first = answersFrom(plain.slice(0, i));
  const one = first < 0 ? null : bareAnswer(plain, first);
  if (!one) return null;
  const rows = [first, first + one.high];
  const two = bareAnswer(plain, rows[1]);
  if (plain.slice(rows[1] + two.high, i).some((r) => r.trim() && !ABOVE_RE.test(r))) return null;
  const shows = dialogBody(plain, first, rows);
  const over = shows.whole ? dialogTop(plain, first, Math.min(...rows.map((k) => indentOf(plain[k])))) : plain.slice(0, first).findLastIndex((r) => /^╌{10,}$/.test(r));
  if (over < 0) return null;
  let from = first;
  while (from - 1 > over && plain[from - 1].trim() && !NOTE_RE.test(plain[from - 1]) && !DASHED_RULE_RE.test(plain[from - 1])) from--;
  const asked = { rows: plain.slice(from, first), text: sentenceOf(plain.slice(from, first), plain[over].trim().length - 2) };
  const question = asked.text;
  if (!BARE_ASKS_RE.test(question)) return null;
  const options = [one, two].map(({ row }, n) => ({ number: n + 1, label: row.replace('❯', ' ').trim(), selected: row.includes('❯') }));
  // A page of the web is asked about with more words behind the No, and another last row. Over any other last row those words mean that
  // Tab was pressed: somebody writes there.
  if (options.some((o) => o.label !== 'Yes' && o.label !== 'No') && !/^\s*enter to confirm · esc to cancel$/i.test(plain[i])) return null;
  const bodyDigest = bodyDigestOf(shows.rows);
  return {
    question: question.slice(0, QUESTION_MAX), options, multiSelect: false, unnumbered: true, bodyDigest,
    ...alsoSaid(shows),
    ...(body ? bodySaid(shows, asked) : {}),
    ...(shown ? { shown: shownOf(shows, question, options, [], false), line: shows.line } : {}),
  };
}

/** What a dialog says besides its question, for whoever is told of it: only what is there. Its place in the line: only behind others. */
function alsoSaid({ line, note, removes }) {
  return { ...(line.place > 1 ? { place: line.place } : {}), ...(note ? { note } : {}), ...(removes ? { removes: true } : {}) };
}

// ---- the account question, unnumbered ----------------------------------------
//
// Claude Code 2.1.339 and later asks before a conversation goes on under another login than the
// one it was started with, so a host that is moved to another login (lib/accounts.js) meets it in
// session after session. Captured on 2.1.355 (fixture account-dialog-80):
//
//   ▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔▔
//     This session belongs to another account
//
//     Started as    alex@example.net
//     Logged in as  sam@example.org
//
//     ❯ Exit Claude Code
//       Change login
//       Copy to sam@example.org and continue
//       Continue, and don't ask again for alex@example.net →
//       sam@example.org
//
//     enter to confirm · esc to exit
//
// ⚠ ITS PRE-SELECTED ROW ENDS THE SESSION, AND SO DOES ESCAPE. It is framed by a row of `▔` where
// every other dialog here has a `─` rule, so nothing in this file knew it for a dialog: a message
// was pasted into it and lost, and the Enter behind the message chose "Exit Claude Code".
//
// Two answers come out of it, and they ask for different things:
//   accountDialogUp      the question has the keyboard: nothing is typed. Its last line is enough,
//                        as the last thing on the pane (Claude Code draws its prompt box under
//                        everything it says, so words quoted in a conversation are never last): a
//                        pane too short for the question shows little more than that.
//   detectAccountDialog  the question can be offered: whole, its title first under its border,
//                        everything between indented, and every row one it knows. `unnumbered`, so
//                        /answer walks its caret with arrow keys and presses Enter only on the row
//                        whose label is the chosen one.
const ACCOUNT_QUESTION = 'This session belongs to another account';
const ACCOUNT_TOP_RE = /^[▔─]{3,}$/;
/** Its last line: only a dialog that Escape ENDS CLAUDE CODE from says "exit" there. */
const ACCOUNT_FOOT_RE = /^enter to confirm · esc to exit$/i;
const ACCOUNT_ROW_RE = /^(?:Exit Claude Code|Change login|Copy to\b|Continue\b)/;
const ACCOUNT_ROWS_MAX = 40;      // rows from its footer up to its border; a narrow pane wraps its text
const ACCOUNT_FOOT_ROWS = 4;      // and its footer

/** Its border, which Claude Code may draw a notice over: the effort, or how much of a limit is used. */
const isAccountTop = (row) => ACCOUNT_TOP_RE.test(row) || /^[▔ ].*▔$/.test(row);

/** The footer that is the last thing on this pane: its first row, and its words. Or null. */
function accountFoot(plain) {
  let last = plain.length - 1;
  while (last >= 0 && !plain[last].trim()) last--;
  for (let k = last; k >= 0 && last - k < ACCOUNT_FOOT_ROWS && /^\s+\S/.test(plain[k]); k--) {
    if (/^\s+enter to confirm\b/i.test(plain[k])) return { row: k, says: plain.slice(k, last + 1).map((l) => l.trim()).join(' ') };
  }
  return null;
}

/** Where the whole account dialog sits on this pane: its border row, the row under its title, its footer. Or null. */
function accountDialogAt(plain) {
  const last = accountFoot(plain);
  if (!last) return null;
  const foot = last.row;
  let top = foot - 1;
  // Its own rows are indented, and so may its border be, under a notice: that is looked for first.
  while (top >= 0 && foot - top <= ACCOUNT_ROWS_MAX && !isAccountTop(plain[top]) && (!plain[top].trim() || /^\s/.test(plain[top]))) top--;
  if (top < 0 || !isAccountTop(plain[top])) return null;
  let k = top + 1;
  while (k < foot && !plain[k].trim()) k++;
  const title = [];
  while (k < foot && plain[k].trim()) title.push(plain[k++].trim());
  return title.join(' ') === ACCOUNT_QUESTION ? { top, body: k, foot } : null;
}

const plainRows = (lines) => (lines || []).map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));

/** Is Claude Code asking which account this session goes on with, or anything else that Escape ends it from? */
function accountDialogUp(lines) {
  const plain = plainRows(lines);
  const foot = accountFoot(plain);
  return !!foot && (ACCOUNT_FOOT_RE.test(foot.says) || accountDialogAt(plain) !== null);
}

function detectAccountDialog(lines, { body = false } = {}) {
  const plain = plainRows(lines);
  const at = accountDialogAt(plain);
  if (!at) return null;
  // A row's text, the column it starts in, and whether the caret is on it.
  const read = (row) => {
    const m = /^(\s+)(❯\s+)?(\S.*)$/.exec(row);
    return m && { text: m[3], col: m[1].length + (m[2] ? m[2].length : 0), caret: !!m[2] };
  };
  let first = at.body;
  while (first < at.foot && !(plain[first].trim() && ACCOUNT_ROW_RE.test(read(plain[first]).text))) first++;
  if (first >= at.foot) return null;
  const col = read(plain[first]).col;
  const options = [];
  for (let k = first; k < at.foot && plain[k].trim(); k++) {
    const r = read(plain[k]);
    if (r.col !== col) return null;
    if (ACCOUNT_ROW_RE.test(r.text)) {
      options.push({ number: options.length + 1, label: r.text, selected: r.caret });
    } else if (r.caret || (/^[A-Z]/.test(r.text) && !r.text.includes('@'))) {
      return null;                                   // a row this does not know: not offered
    } else {
      options[options.length - 1].label += ` ${r.text}`;       // the row above, wrapped
    }
  }
  if (options.length < 2 || options.filter((o) => o.selected).length !== 1) return null;
  if (new Set(options.map((o) => o.label)).size !== options.length) return null;
  // The two accounts it names are half of what is asked: an answer binds to them.
  const rows = plain.slice(at.body, first).filter((r) => r.trim());
  const bodyDigest = bodyDigestOf(rows);
  const shows = { rows: [plain[at.body - 1], ...rows], gaps: new Set([1]), whole: true };
  return {
    question: ACCOUNT_QUESTION, options, multiSelect: false, unnumbered: true,
    ...(bodyDigest ? { bodyDigest } : {}),
    ...(body ? bodySaid(shows) : {}),
  };
}

/**
 * The question on this pane: the account question, a permission without numbers, a numbered selector, or the unnumbered trust dialog.
 *
 * @param opts.body also what it is about, in words (bodySaid)
 */
function detectPrompt(lines, opts) {
  // The account question first: it is the last thing on the pane or it is not up at all, while a
  // numbered list in the conversation above it can look like a selector.
  // The one without numbers before the one with them: that is looked for in the conversation over it as well.
  return detectAccountDialog(lines, opts) || detectBarePermission(lines, opts) || detectNumberedPrompt(lines, opts) || detectTrustDialog(lines, opts);
}

// ---- any other unnumbered selector -------------------------------------------
//
// Claude Code 2.1.302 draws 58 of its selectors with `hideIndexes`: no `1.`
// before a row, and digits do nothing. EnterPlanMode ("❯ Yes, enter plan mode"),
// the decline-first permission ask ("❯ No" over "Yes"), "Claude wants to use
// your browser", a message held from another session. While one is up the
// composer is not drawn at all, so a message pasted then goes into the
// selector, which takes arrows, Tab, space and digits and nothing else — it was
// lost with no trace while every check here read the pane as an idle one.
//
// Recognised by the frame a selector is drawn in, the way detectTrustDialog
// recognises its one dialog, never by the words on it:
//   - a run of rows with ONE caret, `❯` INDENTED inside the frame, and at least
//     one sibling whose label starts in the column the caret row's label does
//     (rows indented deeper are a row's description)
//   - below the run, at most a few footer rows and none of the chrome a live
//     selector replaces: a rule, a caret, the status line, the mode hint, a
//     spinner
//   - above it, the frame's top border: a column-0 rule, with every row
//     between it and the run indented as the dialog's own content
// The composer's caret and an echoed message's are drawn at column 0, so
// neither can start a run. This says only that a selector has the keyboard; it
// is not offered as a prompt, so nothing here answers one.
const UNNUMBERED_CARET_RE = /^(\s+)❯\s+(\S.*)$/;
const FRAME_TOP_RE = /^─{3,}$/;
const UNNUMBERED_FOOTER_MAX = 4;
const UNNUMBERED_SCAN_MAX = 24;   // rows under the caret: options, their descriptions, the footer

function detectUnnumberedSelector(lines) {
  const plain = (lines || []).map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const chrome = (row) => RULE_RE.test(row) || PROMPT_MARK_RE.test(row) || STATUS_RE.test(row)
    || MODE_HINT_RE.test(row) || SPINNER_RE.test(row);
  // Up from the bottom to the caret row, past nothing that is chrome.
  let at = -1;
  for (let i = plain.length - 1, seen = 0; i >= 0; i--) {
    const row = plain[i];
    if (!row.trim()) continue;
    if (UNNUMBERED_CARET_RE.test(row)) { at = i; break; }
    if (chrome(row) || ++seen > UNNUMBERED_SCAN_MAX) return false;
  }
  if (at < 0) return false;
  const m = UNNUMBERED_CARET_RE.exec(plain[at]);
  const col = plain[at].length - m[2].length;          // where the caret row's label starts
  const inRun = (row) => !!row.trim() && !row.includes('❯') && indentOf(row) >= col;
  let top = at;
  while (top > 0 && inRun(plain[top - 1])) top--;
  let end = at;
  while (end < plain.length - 1 && inRun(plain[end + 1])) end++;
  let siblings = 0;
  for (let k = top; k <= end; k++) if (k !== at && indentOf(plain[k]) === col) siblings++;
  if (!siblings) return false;
  if (plain.slice(end + 1).filter((r) => r.trim()).length > UNNUMBERED_FOOTER_MAX) return false;
  for (let k = top - 1; k >= 0; k--) {
    const row = plain[k];
    if (!row.trim() || /^\s/.test(row)) continue;       // the dialog's own content
    return FRAME_TOP_RE.test(row);
  }
  return false;
}

// ---- the Fable consent dialog ----------------------------------------------
//
// When a Fable session passes the point where further Fable use bills usage
// credits, the CLI shows a dialog on the interactive main thread: continue on
// usage credits / switch for this session / cancel. Measured (native-rl §7), an
// UNANSWERED one loses the turn outright — `{reason:"model_error"}`, "nothing
// was sent" — which makes it the one prompt where doing nothing is the
// expensive option rather than the safe one.
//
// So it is surfaced as an ordinary prompt card (the clients need no new
// surface) carrying `recommended`: the session-only switch. That row is the
// recommendation because it is the only one that neither spends money nor
// throws the turn away, and because it writes nothing to the shared
// `~/.claude/settings.json` that every concurrent session on this host reads.
//
// ⚠ THE DIALOG'S OWN SHAPE IS THE GATE — not the mere presence of words on the
// pane. This dialog is the ONLY prompt appd will press a key on by itself, so
// recognising the wrong thing approves something no one chose. The old gate was
// `plain.some(line matches the heading)` over the WHOLE pane plus "any option
// whose label contains 'for this session'". Both halves are attacker-reachable:
// a prompt-injected model prints the heading as prose and issues a Bash command
// whose "Yes, and don't ask again … for this session" row carries the phrase, so
// the gate fired on a real permission dialog and the backstop pressed Yes on it.
// So the gate is now the consent dialog's
// exact measured rows (native-rl §7, fixture fable-consent-80):
//
//     Fable limit reached · continuing on <M> uses usage credits      (heading)
//   1. Continue on <M> (uses usage credits)
//   2. Switch to <M> for this session                                 (recommended)
//   3. Cancel
//
// — option 1 as "Continue on … (uses usage credits)", the recommended row as
// "Switch to … for this session", and the heading found ONLY in the block
// directly above option 1. A session merely DISCUSSING its limits, and any
// Yes/No permission dialog, fail every one of those.
const CONSENT_HEAD_RE = /\bfable\b/i;
const CONSENT_CREDITS_RE = /\busage credits\b/i;
const CONSENT_COPY_RE = /\blimit reached\b|\bnow uses usage credits\b/i;
// Option 1 of the real dialog: continue AND pay. Anchored, so "Yes" is not it.
const CONSENT_CONTINUE_ROW_RE = /^continue on .+\(uses usage credits\)\s*$/i;
// The recommended row: switch the model for this session only. Anchored to the
// whole label, so a permission dialog's "Yes, and don't ask again … for this
// session" — which merely CONTAINS the phrase — is not mistaken for it.
const CONSENT_SESSION_ROW_RE = /^switch to .+\bfor this session\b\s*$/i;
// The permission dialog's shape (Yes / … / No). The backstop never answers one.
const PERM_YES_RE = /^yes\b/i;
const PERM_NO_RE = /^no\b/i;
// '❯'/'>' caret, then "1." — used to locate the live dialog's first option so
// the heading is read from its own region rather than from anywhere on the pane.
const CONSENT_OPT1_RE = /^\s*(?:[❯>]\s*)?1[.)]\s/;

/** Is the consent heading in the block DIRECTLY above option 1 (its own region,
 *  below the top rule) — never in prose or a command echoed elsewhere? */
function consentHeadingInRegion(plain) {
  let i = -1;
  for (let k = plain.length - 1; k >= 0; k--) {
    if (CONSENT_OPT1_RE.test(plain[k])) { i = k; break; }
  }
  if (i < 0) return false;
  for (let k = i - 1, seen = 0; k >= 0 && seen < 6; k--) {
    const t = plain[k];
    if (!t.trim()) continue;            // blank filler inside the dialog
    if (RULE_RE.test(t)) break;         // the dialog's top border: stop here
    seen++;
    if (CONSENT_HEAD_RE.test(t) && CONSENT_CREDITS_RE.test(t) && CONSENT_COPY_RE.test(t)) return true;
  }
  return false;
}

/**
 * The row appd would pick on this dialog, or null when it is not that dialog.
 *
 * Returns a NUMBER, not a label: it is fed to the same `/answer` path a person's
 * tap uses, which validates the digit against a freshly-read fingerprint.
 */
function consentRecommended(plain, opts) {
  if (!Array.isArray(opts) || opts.length < 2) return null;
  const labels = opts.map((o) => String(o.label || ''));
  // ⚠ NEVER a permission dialog. Its rows are Yes / Yes, and don't ask again … /
  // No, and that "don't ask again" is the owner's standing approval — the one
  // thing the backstop must never press on its own.
  if (PERM_YES_RE.test(labels[0] || '') && labels.some((l) => PERM_NO_RE.test(l))) return null;
  // Both of the consent dialog's own rows must be present, by their exact shape.
  if (!labels.some((l) => CONSENT_CONTINUE_ROW_RE.test(l))) return null;
  const row = opts.find((o) => CONSENT_SESSION_ROW_RE.test(o.label));
  if (!row) return null;
  // And the heading, read only from the dialog's own region.
  if (!consentHeadingInRegion(plain)) return null;
  return row.number;
}

/**
 * Is the dialog on screen NOW the same one a digit was chosen against?
 *
 * The auto-answer is a keystroke into a pane, and a keystroke into a pane that
 * has moved on is a chat message: a bare digit and an Enter, submitted into a
 * live conversation. `consentRecommended`'s contract says the number is checked
 * against a freshly-read fingerprint the way `/answer` does it for a person's
 * tap — this is that fingerprint, and it is deliberately BOTH halves. The number
 * alone is what a renumbered list keeps; the label alone is what a dialog
 * redrawn in a different order keeps. Neither on its own is identity.
 *
 * @param before the prompt the decision was taken on
 * @param after  the prompt read immediately before the key goes out
 */
function sameConsent(before, after) {
  if (!before || !after) return false;
  if (before.recommended == null) return false;
  if (after.recommended !== before.recommended) return false;
  const rowOf = (p) => (Array.isArray(p.options) ? p.options : [])
    .find((o) => o && o.number === p.recommended) || null;
  const a = rowOf(before);
  const b = rowOf(after);
  if (!a || !b) return false;
  return a.label === b.label;
}

// ---- the `/model` picker ---------------------------------------------------
//
// The argument-less `/model` opens a selector whose `s` key is the ONLY
// in-session model change that does not rewrite `~/.claude/settings.json`
// (measured, native-rl spike §3-4: `/model <name>` takes no flags and always
// persists the host default). The ladder therefore drives this picker, which
// means something has to read it off the pane.
//
// ⚠ ROWS ARE IDENTIFIED BY LABEL, NEVER BY NUMBER. The list is built from the
// installed CLI's model table: a `claude update` that adds a 1M-context variant
// renumbers every row below it, and a ladder that remembered "opus is 2" would
// then press `s` on something else entirely and report success. The numbers are
// parsed only so a caller can say how far the cursor has to travel.
//
// The heading is the gate. A numbered list is an extremely common thing for
// Claude to WRITE, and a parser that accepted any numbered run would read an
// answer as a dialog and start pressing keys into a live conversation.
//
// ⚠ A SHORT PANE SHOWS A WINDOW OF THE LIST, NOT THE LIST (Claude Code 2.1.316,
// measured 2026-11-05). At 80x24 — the size of every session no client has
// open, which includes every project member appd spawns — the picker draws two
// rows: the highlighted one and one neighbour, the neighbour marked `↑` when
// rows are hidden above it and `↓` when rows are hidden below it, then
// `… +N models` while any remain below. The highlight opens on the session's
// CURRENT model, so the window starts at row 2 or 3 as readily as at row 1. A
// parser that wanted the rows numbered from 1, with nothing but a caret before
// the number, read that window as no picker at all: the ladder left it open,
// and four project sessions sat behind an open `/model` picker for a week with
// every message from the apps queued behind it as a dialog.
const PICKER_HEAD_RE = /^\s*Select model\s*$/;
const PICKER_ROW_RE = /^(\s*)([❯>↑↓]?)\s*(\d{1,2})[.)]\s+(\S.*)$/;
/** `… +11 models`, `… +1 model`: the rows the window hides below it. */
const PICKER_MORE_RE = /^\s*…\s*\+(\d+) models?$/;
/**
 * The picker's last line: `Enter to set as default · s to use this session only · Esc to cancel`
 * (2.1.322), `↑/↓ to navigate · s to use this session only · enter to save · esc to cancel`
 * (2.1.355, fixture model-picker-v3-80). ⚠ CASE-BLIND: 2.1.355 lowercased every footer it draws,
 * and a picker whose footer no longer matched read as no picker at all, so the ladder could not
 * use it and the Claude Code update was rolled back (2026-12-22).
 */
const PICKER_FOOT_RE = /(?:^|\s)esc to cancel$/i;
/** A composer's or a dialog's own rule. Every box Claude Code draws opens with one. */
const PICKER_RULE_RE = /[─━]{8,}/;
/** The composer's own rule: the whole row, from column 0. A status line's bar inside its text is not one. */
const PICKER_BOX_RULE_RE = /^[─━]{8,}$/;
const CHECK_RE = /[✔✓]/;

/**
 * Is the `/model` picker ITSELF on screen, as opposed to a picture of one?
 *
 * The picker is drawn at the bottom of the pane, in place of the composer, and
 * ends on its own footer. So: a `Select model` heading, the footer (`… Esc to
 * cancel`) among the last three non-blank lines — nothing under it but perhaps
 * a status line — and no rule between the two. The same words quoted in an
 * answer always have the composer under them, which opens with a rule and puts
 * three lines of its own below any footer.
 *
 * This is the only test that licenses an Escape. Escape on a busy Claude
 * interrupts the turn and on a dialog it answers it, so a pane that does not
 * pass this gets no key at all, picker-shaped or not.
 */
function modelPickerShown(lines) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  const filled = [];
  for (let i = 0; i < plain.length; i++) if (plain[i].trim()) filled.push(i);
  let foot = -1;
  for (const i of filled.slice(-3).reverse()) {
    // A pane narrower than the footer wraps it at a space: `… · Esc to` / `cancel`.
    const two = i > 0 && plain[i - 1].trim() ? `${plain[i - 1].trim()} ${plain[i].trim()}` : '';
    if (PICKER_FOOT_RE.test(plain[i]) || PICKER_FOOT_RE.test(two)) { foot = i; break; }
  }
  if (foot < 0) return false;
  // ⚠ NO BOX RULE UNDER THE FOOTER (Train M). The picker is the bottom of the
  // pane. A composer's closing rule (a whole row of rule, from column 0) under
  // the footer means these words are IN a box: a person's draft holding a
  // pasted capture of the picker, where Escape and C-u land on their text.
  for (let i = foot + 1; i < plain.length; i++) if (PICKER_BOX_RULE_RE.test(plain[i])) return false;
  for (let i = foot - 1; i >= 0; i--) {
    if (PICKER_HEAD_RE.test(plain[i])) return true;
    if (PICKER_RULE_RE.test(plain[i])) return false;
  }
  return false;
}

/**
 * Read the `/model` picker off a captured pane.
 *
 * @returns {Array<{n:number,label:string,family:string|null,current:boolean,cursor:boolean}>|null}
 *          null when this pane is not showing the picker.
 *
 *   n        the row's printed number — for counting cursor moves, nothing else
 *   label    the row's name column ("Opus (1M context)"), check mark removed
 *   family   fable|opus|sonnet|haiku from the label's first word, or null for
 *            rows like "Default (recommended)" that name no model of their own
 *   current  the ✔ row: the model this SESSION is on right now
 *   cursor   the ❯ row: where the selector's highlight sits
 *
 * The array also carries two non-enumerable counts, so every caller that reads
 * it as a plain list of rows sees exactly what it always saw:
 *
 *   more     rows hidden BELOW what is drawn (`… +N models`); 0 for a whole list
 *   total    the length of the list: the last row drawn plus `more`
 *
 * Rows hidden ABOVE are the first drawn row's number less one. The list is the
 * whole list when `rows[0].n === 1 && more === 0`.
 */
function parseModelPicker(lines) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let head = -1;
  for (let i = plain.length - 1; i >= 0; i--) {
    if (PICKER_HEAD_RE.test(plain[i])) { head = i; break; }
  }
  if (head < 0) return null;

  const rows = [];
  let more = 0;
  let nameCol = 0;
  for (let i = head + 1; i < plain.length; i++) {
    const line = plain[i];
    if (rows.length) {
      const below = PICKER_MORE_RE.exec(line);
      if (below) { more = Number(below[1]); break; }
      // A description too long for the pane wraps onto lines of its own,
      // indented to the description column (captured: `❯ 3. Fable ✔  Fable 5.1 ·
      // Most capable for your hardest and` / `longest-running tasks`). It belongs
      // to the row above and does not end the run, even if it begins with a
      // number. Everything that does end it — the effort line, the footer, a
      // blank — starts left of the name column.
      if (line.trim() && /^\s*/.exec(line)[0].length > nameCol) continue;
    }
    const m = PICKER_ROW_RE.exec(line);
    if (!m) {
      if (!rows.length) continue;      // the blurb, and the blank line under it
      break;                           // the run has ended: effort line, footer
    }
    // The name column is separated from the description by a run of spaces.
    const cells = m[4].split(/\s{2,}/);
    const nameCell = (cells[0] || '').trim();
    nameCol = line.length - m[4].length;
    rows.push({
      n: Number(m[3]),
      label: nameCell.replace(CHECK_RE, '').trim(),
      family: familyOf(nameCell.replace(CHECK_RE, '').trim()),
      current: CHECK_RE.test(nameCell),
      cursor: m[2] === '❯' || m[2] === '>',
    });
  }
  // Contiguous, or this is not the picker — the same strictness detectPrompt
  // uses, for the same reason. A run that does not start at 1 is a window onto
  // the list, and a window is believed only with the picker's own footer under
  // it: `3.` and `4.` after a line reading "Select model" is a thing an answer
  // can say.
  if (rows.length < 2) return null;
  for (let i = 0; i < rows.length; i++) if (rows[i].n !== rows[0].n + i) return null;
  if (rows[0].n !== 1 && !modelPickerShown(arr)) return null;
  Object.defineProperty(rows, 'more', { value: more });
  Object.defineProperty(rows, 'total', { value: rows[rows.length - 1].n + more });
  return rows;
}

/**
 * The keystrokes that move a multi-select dialog from its CURRENT state to the
 * DESIRED one: a digit per option whose state must flip (digits toggle,
 * verified live), computed as a diff because the user may have half-answered in
 * tmux already — blindly pressing every desired digit would UN-check those.
 */
function multiToggleDigits(options, desired) {
  const want = new Set(desired);
  const digits = [];
  for (const o of options || []) {
    if (typeof o.checked !== 'boolean') continue;      // not a checkbox row
    const should = want.has(o.number);
    if (should !== o.checked) digits.push(String(o.number));
  }
  return digits;
}

/**
 * The live "what is Claude doing right now" line, read off the pane.
 *
 * While a turn runs, Claude Code renders a spinner line like
 *
 *     ✽ Gallivanting… (3m 15s · ↓ 10.0k tokens)
 *
 * (captured verbatim from a live pane) and that line is the ONLY place the
 * moment-to-moment status exists: the transcript stays silent until whole blocks
 * complete, which is exactly why the conversation view felt dead right after
 * sending a message. The glyph cycles and the verb is whimsical-random, so the
 * match keys on the shape — glyph, a word ending in an ellipsis, an optional
 * parenthetical — rather than any word list.
 *
 * Keyboard hints inside the parenthetical ("esc to interrupt", "ctrl+t …") are
 * dropped: they are instructions for the terminal the reader is not at.
 */
const LIVE_STATUS_RE = /^\s*[\u2722\u2726\u2727\u2733\u273D\u273B\u2736\u2738\u2739\u273A\u00B7\u2219\u2217*+]\s+(\S[^(]*?\u2026)\s*(?:\((.*)\))?\s*$/;

function parseSpinner(lines) {
  for (let i = lines.length - 1; i >= 0; i--) {
    const m = LIVE_STATUS_RE.exec(stripAnsi(lines[i]).trimEnd());
    if (!m) continue;
    const verb = m[1].trim();
    const extra = (m[2] || '')
      .split('\u00B7')
      .map((part) => part.trim())
      .filter((part) => part && !/esc to interrupt|ctrl\+|shift\+|tab to/i.test(part));
    return [verb, ...extra].join(' \u00B7 ').slice(0, 140);
  }
  // No ellipsis form on screen. The TUI also uses the spinner glyph for waiting
  // states with no ellipsis at all — captured live: "\u2727 Waiting for 1 dynamic
  // workflow to finish" — which is exactly the workflow case, so missing it made
  // workflows invisible in the status strip.
  for (let i = lines.length - 1; i >= 0; i--) {
    const m = GLYPH_STATUS_RE.exec(stripAnsi(lines[i]).trimEnd());
    if (m && /waiting|running|finishing|spawning|workflow|agent|task/i.test(m[1])) {
      return m[1].trim().slice(0, 140);
    }
  }
  return null;
}

// \u2726\u2727 (\u2726\u2727) are in the class because of the capture recorded above: the
// comment documenting "\u2727 Waiting for 1 dynamic workflow to finish" as the reason
// this second pass exists sat directly over a class that could not match it, so the
// one case it was written for returned null. The pass had been proving itself on a
// DIFFERENT glyph.
const GLYPH_STATUS_RE = /^\s*[\u2722\u2726\u2727\u2733\u273D\u273B\u2736\u2738\u2739\u273A\u00B7\u2219\u2217*+]\s+(\S.*)$/;

// The TUI's own progress furniture, captured live 2026-07-27:
//   \u25EF andvari-polish-wave3  Wave 3   0/4 agents done \u00B7 7m 39s \u00B7 \u2193 562.4k tokens
//   \u29C9  audit-board
//   Running 1 shell command \u00B7 2s\u2026
// ONLY the glyphs observed on real progress rows: \u25EF workflow, \u29C9 board,
// \u25D0-\u25D3 phase spinner. \u25CF is NOT here — it is the TUI's ordinary message
// bullet, and including it promoted scroll text ("\u25CF Two clean asks…",
// "\u25CF Write(file)") into the status strip.
const PROGRESS_ROW_RE = /^\s*[\u25EF\u25D0\u25D1\u25D2\u25D3\u29C9]\s+(\S.*)$/;
const RUNNING_ROW_RE = /^\s*(Running \d+ (?:agents?|shells?|shell commands?|tasks?|commands?)\b.*)$/i;

// The transient per-tool summary the TUI redraws constantly: "Running 2 shell
// commands \u00B7 4s\u2026", "Searching for 1 pattern\u2026". Distinct from the durable rows
// because it appears and vanishes at tool speed — rendered naively it made the
// strip grow a line and lose it again on repeat.
const TRANSIENT_ROW_RE = /^\s*((?:Running|Searching|Spawning|Reading|Writing|Fetching|Building|Testing|Analyzing|Editing)\b.*(?:\d.*|\u2026))$/i;

/**
 * The progress rows the TUI draws besides the spinner, split by lifetime.
 * Durable rows (workflow phases \u25EF, boards \u29C9, "Running N agents") persist for
 * the length of the work; the transient row turns over with every tool call and
 * is reported separately so the client can update it in place.
 */
function parseStatusExtras(lines, max = 3) {
  const durable = [];
  let transient = null;
  // Only the pane tail: the live status area is always at the bottom, and the
  // scroll above it can contain text that LOOKS like a status row — old renders
  // of tool activity, prose bullets — which is history, not status.
  for (const raw of lines.slice(-10)) {
    const t = stripAnsi(raw).trimEnd();
    if (!t.trim() || /Tip:/.test(t)) continue;
    const p = PROGRESS_ROW_RE.exec(t);
    if (p) {
      const text = p[1].replace(/\s{2,}/g, ' \u00B7 ').trim().slice(0, 120);
      if (!durable.includes(text) && durable.length < max) durable.push(text);
      continue;
    }
    const r = RUNNING_ROW_RE.exec(t) || TRANSIENT_ROW_RE.exec(t);
    // Bottom-most wins: the newest state of a row that redraws in place.
    if (r) transient = r[1].replace(/\s{2,}/g, ' \u00B7 ').trim().slice(0, 120);
  }
  // "Running N agents" is durable in spirit (it lasts the fan-out), so promote it.
  if (transient && /^Running \d+ agents?\b/i.test(transient) && durable.length < max) {
    durable.push(transient);
    transient = null;
  }
  // A workflow row reporting every agent done is FINISHED — the TUI keeps the
  // row on screen, but mirrored into a status strip it reads as still running.
  // Confirmed as a ghost by the user against the actual pane.
  const alive = durable.filter((d) => {
    const m = /(\d+)\/(\d+) agents done/.exec(d);
    return !(m && m[1] === m[2]);
  });
  return { durable: alive, transient };
}

/**
 * The identity of a question, so an answer can be matched to what it answers.
 *
 * This exists to close a race with teeth. An alert can offer "1) Yes  2) No" on a
 * lock screen, and by the time it is tapped the session may have been answered in
 * tmux, moved to an entirely different question, or gone back to an idle composer.
 * Sending the digit regardless would type it into whatever is there now — which in a
 * Claude Code pane is not a harmless no-op; it could accept a *different* prompt.
 *
 * So an answer carries the fingerprint of the question it was offered for, and the
 * host refuses to deliver it if the pane no longer shows that same question. The
 * selection caret is deliberately EXCLUDED: moving the highlight up and down does not
 * change which question is being asked, and including it would reject a valid answer
 * simply because the cursor had moved.
 *
 * ⚠ AND THE BODY IS INCLUDED (`bodyDigest`, see dialogBodyRows): the question and
 * the labels are the same for every Bash command there is. A prompt without one —
 * the hook-fused AskUserQuestion, whose exact question text IS its identity, and
 * the degraded card computed from the same sidecar — fingerprints exactly as it
 * always did, so those two keep agreeing with each other.
 */
function promptFingerprint(prompt) {
  if (!prompt || !Array.isArray(prompt.options) || !prompt.options.length) return null;
  // Neither the caret nor a checkbox state is part of the question's identity:
  // moving the highlight or half-toggling in tmux does not change what is asked,
  // and labels arrive with checkbox markers already stripped.
  const parts = [
    prompt.question || '',
    prompt.options.map((o) => [o.number, o.label]),
  ];
  if (typeof prompt.bodyDigest === 'string' && prompt.bodyDigest) parts.push(prompt.bodyDigest);
  // Two helpers may ask for the very same, one after the other: the answer to the first is none to the second.
  if (prompt.place > 1) parts.push(prompt.place);
  return createHash('sha256').update(JSON.stringify(parts)).digest('hex').slice(0, PRINT);
}

/**
 * Does this prompt draw the rows only an AskUserQuestion dialog has — the TUI's
 * own "Type something." ("Type something else" since 2.1.355) and "Chat about this"? Hook fusion may drop the pane's
 * body for exactly those (the hook's question text is exact); any other dialog
 * that merely matched a sidecar's labels keeps its body in its identity.
 */
function drawsAskRows(prompt) {
  return !!prompt && Array.isArray(prompt.options)
    && prompt.options.some((o) => /^(?:type something(?:\.| else)?|chat about this)$/i.test(String(o && o.label || '').trim()));
}

/**
 * Reads the live model, branch and permission mode off Claude Code's status
 * line, e.g.
 *
 *     [huginnapp] Fable 5 · main · ⚠ 3 sessions in this tree
 *     ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents
 *
 * The pane is the only source that is current: the transcript reports the model
 * of the LAST assistant turn, so after a `/model` change it keeps naming the old
 * one until the next turn happens — which made the app's model control look like
 * it had done nothing.
 */
function parseStatusLine(lines) {
  const out = { model: null, branch: null, mode: null, contextPercent: null };
  const plain = lines.map((l) => stripAnsi(l).replace(/\s+$/, ''));
  for (let i = plain.length - 1; i >= 0 && i >= plain.length - 8; i--) {
    const t = plain[i].trim();
    if (!t) continue;
    if (!out.mode) {
      // Most modes read "<word> mode on" (auto/manual/plan), but accept-edits
      // reads "accept edits on" — no "mode", two words. The old `(\w+)\s+mode`
      // matched neither the space nor the missing "mode", so accept-edits gave
      // liveMode: null. Lazy multi-word capture with an optional "mode" covers
      // both (captured live 2026-08-10, fixture statusline-plan).
      const m = /^[⏵⏴⏸⏹▶]{1,2}\s*(.+?)\s+(?:mode\s+)?on\b/.exec(t);
      if (m) { out.mode = m[1].toLowerCase(); continue; }
    }
    if (out.model == null) {
      // huginn-statusline.sh draws "[name] Model · ctx N% · branch ~N · ⚠ N …".
      // The fields after the model are OPTIONAL and order-independent (ctx only
      // when the harness reports a context window; the tree-session warning and
      // the git branch may each be absent), so split on the ` · ` separators and
      // classify — the old regex grabbed the SECOND field as the branch, which
      // put "ctx N%" in `branch` and dropped both the real branch AND the context
      // pressure the context meter needs.
      const bracket = /^\[[^\]]+\]\s+(.+)$/.exec(t);
      if (bracket) {
        const fields = bracket[1].split(/\s+·\s+/).map((f) => f.trim()).filter(Boolean);
        if (fields.length) {
          out.model = fields[0] || null;
          for (const f of fields.slice(1)) {
            const cm = /^ctx\s+(\d+)%/.exec(f);
            if (cm) { out.contextPercent = Number(cm[1]); continue; }
            // The concurrency warning ("⚠ N sessions in this tree"), not a branch.
            if (/^⚠/.test(f) || /sessions?\s+in\s+this\s+tree/i.test(f)) continue;
            // The git branch, minus the "~N" dirty-count the statusline appends.
            if (out.branch == null) out.branch = f.replace(/\s+~\d+\s*$/, '').trim() || null;
          }
        }
      }
    }
  }
  return out;
}

/**
 * Claude Code's own sentence for a fast mode that cannot be used, if one is on
 * screen, else null. The status-line JSON says only whether fast mode is ON
 * (`fast_mode`); when a `/fast on` does not take, the TUI prints why, in one of
 * these shapes (2.1.306):
 *
 *     Fast mode disabled · <why>
 *     Fast mode unavailable <why>
 *     Fast mode requires usage credits <why>
 *     auto mode unavailable while fast mode is on
 *
 * The bottom of the pane is read, newest row first — the last `rows` rows that
 * say anything, since a capture carries every blank row of a tall pane — and
 * the sentence is returned as drawn (minus a leading glyph), so the apps can
 * show Claude Code's wording rather than invent their own.
 * Fixture: test/fixtures/prompts/fast-mode-unavailable-80.txt.
 */
const FAST_UNAVAILABLE_RE = /^\s*(?:[^\w\s]\s+)?((?:Fast mode (?:disabled|unavailable|requires usage credits)|auto mode unavailable while fast mode is on)\b.*)$/i;
function fastModeUnavailable(lines, rows = 12) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  let seen = 0;
  for (let i = arr.length - 1; i >= 0 && seen < rows; i--) {
    const plain = stripAnsi(String(arr[i])).replace(/\s+$/, '');
    if (!plain.trim()) continue;
    seen += 1;
    const m = FAST_UNAVAILABLE_RE.exec(plain);
    if (m) return m[1].trim().slice(0, 160);
  }
  return null;
}

/**
 * Is the session compacting its context right now? Claude Code draws
 * "Compacting conversation…" as the live spinner while it does; that arrives via
 * parseSpinner as the spinner string, so this reads it there. A dedicated
 * PreCompact/PostCompact marker (huginn-claude-title) is the reliable,
 * poll-independent signal the daemon layers on top for the sessions list.
 */
function spinnerIsCompacting(spinner) {
  return !!spinner && /compact/i.test(spinner);
}

/**
 * Pulls the sign-in URL out of a `claude auth login` pane.
 *
 * Claude Code wraps the URL in an OSC 8 hyperlink, whose target carries the
 * whole 450-character URL on one line — the visible label is hard-wrapped at the
 * pane width and is useless to copy on a phone. Prefer the OSC target; fall back
 * to rejoining the wrapped label for a terminal that dropped the hyperlink.
 */
function extractLoginUrl(lines) {
  for (const line of lines) {
    const m = /\u001B\]8;;(https?:\/\/[^\u0007\u001B]+)/.exec(line);
    if (m && m[1].length > 20) return m[1];
  }
  // Fallback: the label, rejoined. Continuation lines of a wrapped URL contain
  // no spaces, so the first line with a space (or a blank) ends it.
  const plain = lines.map(stripAnsi);
  for (let i = 0; i < plain.length; i++) {
    const at = plain[i].indexOf('https://');
    if (at < 0) continue;
    let url = plain[i].slice(at).trim();
    for (let j = i + 1; j < plain.length; j++) {
      const next = plain[j].replace(/\s+$/, '');
      if (!next.trim() || /\s/.test(next.trim())) break;
      url += next.trim();
    }
    if (url.length > 20) return url;
  }
  return null;
}

/**
 * Where a `claude auth login` pane has got to, so the app can run the whole
 * sign-in itself instead of sending the user into a terminal to type.
 *
 * Read from the pane because the flow is a TUI: there is no status file or exit
 * code to consult while it waits.
 */
function loginPaneState(lines) {
  const plain = lines.map((l) => stripAnsi(l).replace(/\s+$/, ''));
  const tail = plain.slice(-25).join('\n');
  const awaitingCode = /Paste code here/i.test(tail);
  const done = /(Login successful|Logged in|You are logged in|Signed in as)/i.test(tail);

  // Quote the line that SAYS something went wrong, not simply the last line: a
  // pane wraps, so the last line is often a fragment like "opied." and showing
  // that to somebody wondering why sign-in failed is worse than saying nothing.
  const ERROR_RE = /(error|failed|invalid|expired|denied|not authorized)/i;
  let failedLine = null;
  for (let i = plain.length - 1; i >= 0 && i >= plain.length - 25; i--) {
    const t = plain[i].trim();
    if (t.length >= 12 && ERROR_RE.test(t)) { failedLine = t.slice(0, 200); break; }
  }

  let message = failedLine;
  if (!message) {
    for (let i = plain.length - 1; i >= 0; i--) {
      const t = plain[i].trim();
      // Skip blanks, our own shell epilogue, and wrap fragments.
      if (t.length < 12 || /^\[done\]/.test(t)) continue;
      message = t.slice(0, 200);
      break;
    }
  }
  return { awaitingCode, done, failed: !!failedLine, message };
}

// ---- Claude Code's own count of its background work ---------------------------
//
// ⚠ THE TASKS DIRECTORY DOES NOT SEE A MONITOR (2026-11-08). A `Monitor` leaves
// nothing in `/tmp/claude-<uid>/<slug>/<id>/tasks/` until its first event, and
// the `<id>.output` it then writes is written by the claude process itself —
// never held open by a descendant shell, which is the one liveness signal
// lib/tasks.js has. So a session with a live Monitor read `bgShells: 0,
// bgAgents: 0`, the restart cycle took it for idle, typed `/exit`, and Claude
// Code answered with its "Background work is running" prompt (below), which
// then sat on the pane for two hours. The count that prompt is built from is
// on the pane the whole time: the mode hint under the box reads
//
//     ⏵⏵ auto mode on · 1 shell, 1 monitor · ↓ to manage        ◐ medium · /effort
//
// while work runs (2.1.316, fixture statusline-background-80) and
// `⏵⏵ auto mode on (shift+tab to cycle) · ← for agents` while none does. Read
// from the hint row only: the turn summary above the box (`… · 1 shell, 1
// monitor still running`) is history and does not change when the work ends.
const BG_COUNT_RE = /(\d+)\s+(shell|monitor|agent|subagent|task)s?\b/gi;
// The composer box as lib/typing composerBox finds it: a top rule from column 0 (boxTopRule) with
// the input row (`❯`, or `!` in shell mode) directly under it, closed by the next plain rule.
const BOX_RULE_RE = /^[─━—–_=-]{3,}$/;
const BOX_INPUT_RE = /^(?:\s*❯|!(?:\s|$))/;
// ⚠ A LABELLED TOP RULE (Train N). Claude Code 2.1.322 writes LABELS into the box's top rule, never
// the session's name: at its END the labels joined by two spaces ("ultracode", the fast-mode icon
// `↯` or `↯ /fast` or "fast mode" / "fast mode (cooling down)", the effort `● high · /effort` while
// it differs from the model's default), or at its START, two columns in, "History" / "History n/m"
// while history is browsed (never both). Its border placement, for text ` <labels> ` g wide on a
// rule v wide: g < v-2 draws (v-g-1 >= 2) rule characters, the text and exactly ONE rule character
// at the end, or 3 (2 when g = v-3), the text and the rest of the rule at the start, the row always
// v wide; g >= v-2 draws the text cut to v columns and rule characters up to v, so the row starts
// with a SPACE (a capture drops at most the two spaces a cut can end on). The closing rule never
// carries text. A labelled top counts only over the box's plain closing rule, as wide as itself.
const BOX_TOP_END_RE = /^[─━—–_=-]{2,} [^\s\p{Cc}](?:[^\p{Cc}]*[^\s\p{Cc}])? [─━—–_=-]$/u;
const BOX_TOP_HISTORY_RE = /^[─━—–_=-]{2,3} History(?: [1-9]\d*\/[1-9]\d*)? [─━—–_=-]+$/;
const BOX_TOP_CUT_RE = /^ [^\s\p{Cc}][^\p{Cc}]*$/u;

/**
 * What kind of top rule of the composer box `top` is, over `closing`, the plain rule that closes
 * the box (undefined when none does): 'plain', 'labelled', or null for neither. The one reading of
 * the box's top that lib/typing composerBox and boxBottomRow share. A plain rule counts as before;
 * a labelled one only over a closing rule exactly as wide (the cut row: 0 to 2 columns narrower).
 */
function boxTopRule(top, closing) {
  const row = String(top === undefined || top === null ? '' : top);
  if (BOX_RULE_RE.test(row)) return 'plain';
  if (typeof closing !== 'string' || !BOX_RULE_RE.test(closing)) return null;
  const width = closing.length;
  if (BOX_TOP_END_RE.test(row) || BOX_TOP_HISTORY_RE.test(row)) return row.length === width ? 'labelled' : null;
  if (BOX_TOP_CUT_RE.test(row) && row.length <= width && row.length >= width - 2) return 'labelled';
  return null;
}

/**
 * The row of the live box's closing rule in `plain` rows, or -1 when no box is closed.
 *
 * ⚠ IT SCANS ON PAST A BOX NO READING KNOWS (Train N, unread box), where lib/typing composerBox
 * finds no box unless a `!` box is above it. This row only says where the footer starts, for the
 * mode hint (parseBackgroundHint): past such a box the hint read is still the lowest hint row under
 * a box above it, the footer's when it has one, so a footer that counts work still holds the
 * restart's first /exit. -1 there would read no hint, and no hint lets the first /exit go.
 */
function boxBottomRow(plain) {
  for (let i = plain.length - 1; i >= 1; i--) {
    if (!BOX_INPUT_RE.test(plain[i])) continue;
    let bottom = -1;
    for (let j = i + 1; j < plain.length; j++) { if (BOX_RULE_RE.test(plain[j])) { bottom = j; break; } }
    const top = boxTopRule(plain[i - 1], bottom >= 0 ? plain[bottom] : undefined);
    if (!top) continue;
    return bottom;
  }
  return -1;
}

/**
 * What Claude Code says it is running in the background, off the mode-hint
 * row: `{shells, monitors, agents, total}`, zeros for a hint row that counts
 * nothing, null when no hint row is on the pane (a dialog has replaced the
 * box, or this is not a Claude pane).
 *
 * ⚠ ONLY UNDER THE BOX (Train L, typing-edges B). Claude Code draws the hint in
 * its footer, under the box's closing rule (a status line may come first): the
 * lowest row there that begins with a mode glyph is the hint; no closed box, or
 * no such row under it, is no hint. Read anywhere in the last ten rows, a reply
 * row above the box that begins with one (`  ▶ …`) passed for a hint counting
 * nothing on a pane with no hint row, and the quit typed its second /exit and
 * the Enter on that word. `anywhere` keeps that older read, for a caller whose
 * count only ever adds a hold (backgroundCount), never a key.
 *
 * ⚠ AND `anywhere` ONLY WHEN NO CLOSED BOX IS DRAWN (Train O, O3): a dialog has
 * replaced the box, and the hint (a monitor's count among it) may still show in
 * the last ten rows. With a closed box drawn the hint is read under it, as by
 * default: a reply row above the box that began with a mode glyph and named
 * `1 shell` held the restart on prose, for as long as it stayed on the screen.
 */
function parseBackgroundHint(lines, { anywhere = false } = {}) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let hint = null;
  const bottom = boxBottomRow(plain);
  if (anywhere && bottom < 0) {
    for (let i = plain.length - 1, seen = 0; i >= 0 && seen < 10; i--) {
      const t = plain[i];
      if (!t.trim()) continue;
      seen += 1;
      if (MODE_HINT_RE.test(t)) { hint = t; break; }
    }
  } else {
    for (let i = plain.length - 1; bottom >= 0 && i > bottom; i--) {
      if (MODE_HINT_RE.test(plain[i])) { hint = plain[i]; break; }
    }
  }
  if (hint === null) return null;
  const out = { shells: 0, monitors: 0, agents: 0, total: 0 };
  let m;
  // ⚠ `← N agent` IS THE AGENT SWITCHER, NOT WORK (Claude Code 2.1.355, measured 2026-12-22,
  // fixtures agent-switcher-idle-80 and agent-switcher-shell-80). 2.1.316 drew it as `← for
  // agents`, which counts nothing; 2.1.355 gives it a number, and every hint row ends in
  // `← 1 agent` — on a fresh idle session, during a foreground tool, beside a background shell,
  // and while a background subagent runs (which 2.1.355 shows as `↓ to manage` and an agent
  // panel under the hint, not as a count). Counted as work, it held every restart as
  // `background` with /exit never typed. Work keeps its own items (`1 shell`); should a running
  // subagent go uncounted here, the tasks directory still counts it, and an /exit over it meets
  // Claude Code's own `Background work is running` prompt, which quitClaude backs out of.
  hint = hint.replace(/←\s*\d+\s+(?:sub)?agents?\b/gi, '');
  BG_COUNT_RE.lastIndex = 0;
  while ((m = BG_COUNT_RE.exec(hint)) !== null) {
    const n = Number(m[1]);
    const kind = m[2].toLowerCase();
    if (kind === 'shell') out.shells += n;
    else if (kind === 'monitor') out.monitors += n;
    else out.agents += n;
  }
  out.total = out.shells + out.monitors + out.agents;
  return out;
}

// ---- the `/exit` prompt ---------------------------------------------------------
//
// `/exit` on a session with background work does not quit (2.1.316, measured
// 2026-11-08 in a throwaway session with a background shell and a Monitor,
// fixture exit-background-work-80): it draws a numbered selector in place of
// the composer —
//
//     Background work is running
//     The following will stop when you exit:
//     shell · sleep 900
//     monitor · r5 probe
//     ❯ 1. Exit and stop tasks
//       2. Move to background and exit
//       3. Stay
//     Enter to confirm · Esc to cancel
//
// — Enter takes the highlighted row, which is the one that kills the work, and
// Esc is `Stay`: the dialog closes, the composer is back and empty, the
// process is still there. The transcript records the command (`<local-command-
// stdout>(no content)`) only when the prompt ends, and Claude Code's own
// message queue holds behind it. Recognised by its rows, never by its heading
// alone, like every other dialog here.
const EXIT_HEADING_RE = /^\s*Background work is running\s*$/;
const EXIT_LIST_RE = /^\s*The following will stop when you exit:?\s*$/;
const EXIT_EXIT_ROW_RE = /^Exit and stop tasks$/i;
const EXIT_STAY_ROW_RE = /^Stay$/i;

/**
 * Is Claude Code's `/exit` prompt on this pane? `{work: ['shell · sleep 900',
 * 'monitor · r5 probe'], prompt}` when it is — `work` being the rows it says it
 * will stop, as drawn — else null.
 */
function exitDialog(lines) {
  const arr = Array.isArray(lines) ? lines : String(lines || '').split('\n');
  const prompt = detectNumberedPrompt(arr);
  if (!prompt || !Array.isArray(prompt.options)) return null;
  const labels = prompt.options.map((o) => String(o.label || '').trim());
  if (!labels.some((l) => EXIT_EXIT_ROW_RE.test(l)) || !labels.some((l) => EXIT_STAY_ROW_RE.test(l))) return null;
  const plain = arr.map((l) => stripAnsi(String(l)).replace(/\s+$/, ''));
  let first = -1;
  for (let i = plain.length - 1; i >= 0; i--) {
    if (/^\s*(?:[❯>]\s*)?1[.)]\s+Exit and stop tasks/i.test(plain[i])) { first = i; break; }
  }
  if (first < 0) return null;
  const from = Math.max(0, first - 24);
  const block = plain.slice(from, first);
  if (!block.some((l) => EXIT_HEADING_RE.test(l))) return null;
  const list = block.findIndex((l) => EXIT_LIST_RE.test(l));
  const work = (list >= 0 ? block.slice(list + 1) : []).map((l) => l.trim()).filter((l) => l && !RULE_RE.test(l));
  return { work, prompt };
}

module.exports = {
  boxTopRule,
  screenHash, stripAnsi, previewLines, detectPrompt, promptFingerprint, multiToggleDigits,
  detectTrustDialog, detectUnnumberedSelector, detectAccountDialog, accountDialogUp, dialogBodyRows, drawsAskRows, drawnTurned, askTitle, QUESTION_MAX,
  consentRecommended,
  sameConsent,
  parseModelPicker, modelPickerShown,
  parseSpinner, parseStatusExtras, spinnerIsCompacting, SPINNER_RE, SPINNER_GLYPHS, SPINNER_NOW,
  extractLoginUrl, parseStatusLine, fastModeUnavailable, loginPaneState,
  parseBackgroundHint, exitDialog,
};
