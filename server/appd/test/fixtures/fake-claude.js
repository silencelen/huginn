#!/usr/bin/env node
'use strict';
/**
 * A stand-in for `claude` that reproduces the ONE thing the startup race is
 * about: the seconds between `tmux new-session` returning and there being
 * anything in the pane that reads stdin.
 *
 * Every number and every phase here was measured on this host against Claude
 * Code 2.1.258, sampling a real pane every 30 ms from the instant new-session
 * returned (spike `race/`, 2026-09-15):
 *
 *   t+0.03 s  new-session returns. The pane is COMPLETELY EMPTY — 0 non-blank
 *             lines — and stays that way for two seconds.
 *   t+0.8 s   in a cwd whose settings produce warnings, plain console text
 *             scrolls past. No box, no caret, still nothing reading stdin.
 *   t+2.1 s   the whole TUI lands in ONE write: banner, box, caret, status
 *             lines. There is no in-between frame even at 30 ms.
 *
 * ⚠ AND INPUT THAT ARRIVED BEFORE THAT IS GONE. This is the part a `cat` pane
 * cannot model and the reason this file exists: a pty buffers what nobody has
 * read yet, so a `cat` would happily hand back a paste from two seconds ago and
 * the bug would not reproduce. The real thing discards it — a message pasted at
 * t+1.1 s left no composer text, no turn and no transcript record at all. So
 * bytes arriving before the composer are read and thrown away here too, into a
 * `.lost` sidecar the test can assert on.
 *
 * ⚠ AND "GONE" IS ONLY ONE OF THE TWO WAYS IT GOES WRONG. Re-swept 2026-09-17
 * against the same binary, reading the outcome from the transcript rather than
 * the pane, the pre-composer window has two bands and they behave nothing alike:
 *
 *   pasted ~2.0 s to ~0.85 s before the paint   the bytes SURVIVE. The TUI
 *                                               renders them into the composer
 *                                               the instant it paints and drops
 *                                               the `\r` — text in the box,
 *                                               unsent, no transcript record.
 *                                               6/6. THE OWNER'S BUG.
 *   pasted ~0.6 s to ~0.3 s before the paint     the bytes are gone, as above. 4/4.
 *
 * `HG_FAKE_CLAUDE_PREBUF` picks which band this stand-in models, because a fix
 * for one is not a fix for the other and a fixture that can only do 'lost' can
 * only test the half that was already understood.
 *
 * Knobs (env): HG_FAKE_CLAUDE_OUT       file to append submitted lines to
 *              HG_FAKE_CLAUDE_BOOT_MS   empty-pane phase
 *              HG_FAKE_CLAUDE_BANNER_MS console-text phase
 *              HG_FAKE_CLAUDE_TRUST     '1' to draw the trust dialog and never
 *                                       accept input, whatever is typed at it
 *              HG_FAKE_CLAUDE_PREBUF    'lost' (default) — pre-composer bytes are
 *                                       read and discarded into `<out>.lost`, and
 *                                       the composer then paints EMPTY. This is
 *                                       the band a settle wait can only time out
 *                                       on, and the one the re-paste recovery in
 *                                       `sendTextToPane` exists for: `.lost` holds
 *                                       the copy nobody could read and `<out>`
 *                                       must end up holding the message exactly
 *                                       ONCE, never twice.
 *                                       'stuck' — pre-composer bytes are HELD and
 *                                       rendered into the composer at paint time
 *                                       with every newline stripped, i.e. the
 *                                       message arrives and its Enter does not
 *              HG_FAKE_CLAUDE_AFTER_INPUT  '1' — the composer is not drawn before something
 *                                       has arrived, however late that is, but a moment
 *                                       after it: for a test whose message has to beat
 *                                       the paint, on a machine that may hold up the
 *                                       sender for longer than the phases above take.
 *                                       `<out>.reads` is there from when this reads what
 *                                       arrives: before that nothing should be sent, or a
 *                                       late start counts as the phases do
 *              HG_FAKE_CLAUDE_BANNER_TEXT  what the caret-free console phase prints
 *                                       instead of the default warnings. A pane
 *                                       whose pre-composer text happens to END in
 *                                       a shell prompt terminator is the one shape
 *                                       the unmarked startup rule refuses to hold,
 *                                       so it is how a test can ask whether the
 *                                       MARK is doing the holding.
 *              HG_FAKE_CLAUDE_SHELL_OUT file to append SHELL-MODE commands to (as
 *                                       `!<command>`), beside <out>. Shell mode is
 *                                       modelled after 2.1.316: a `!` typed into an
 *                                       EMPTY box switches to it (the caret becomes
 *                                       `!` + NBSP, the footer `! for shell mode`),
 *                                       Enter runs the box and leaves the mode,
 *                                       Backspace on the empty box leaves it. A
 *                                       paste that STARTS with `!` enters it too.
 *              HG_FAKE_CLAUDE_TYPED     text the composer already holds when it
 *                                       paints (a `!` at its head: shell mode, holding the rest);
 *                                       paints — a person who started typing while
 *                                       the paste was being swallowed. Recovery
 *                                       must not re-paste over it, so the daemon's
 *                                       'leave' branch needs a pane in this state
 *                                       to be tested against at all. Since
 *                                       2026-09-19 it is also how the DRAFT GUARD
 *                                       is tested: a box with somebody's words in
 *                                       it that a send must wait for, and that
 *                                       C-u (below) gives back.
 */
const fs = require('node:fs');

const OUT = process.env.HG_FAKE_CLAUDE_OUT || '/dev/null';
const BOOT_MS = Number(process.env.HG_FAKE_CLAUDE_BOOT_MS || 1200);
const BANNER_MS = Number(process.env.HG_FAKE_CLAUDE_BANNER_MS || 600);
const TRUST = process.env.HG_FAKE_CLAUDE_TRUST === '1';
const PREBUF = process.env.HG_FAKE_CLAUDE_PREBUF === 'stuck' ? 'stuck' : 'lost';
const TYPED = process.env.HG_FAKE_CLAUDE_TYPED || '';
const AFTER_INPUT = process.env.HG_FAKE_CLAUDE_AFTER_INPUT === '1';
/** So long after its first bytes a paste has arrived, and the Enter that rides with it. */
const AFTER_INPUT_MS = 300;
/**
 * The dim inline SUGGESTION the real TUI offers in an EMPTY box (P-14) — the
 * last thing typed here, drawn in SGR-2 and taken with →. It is not typed and
 * nobody has agreed to it, but strip the escapes and it is byte-identical to a
 * draft, which is how `composerHoldsDraft` came to hold sends over one.
 */
const GHOST = process.env.HG_FAKE_CLAUDE_GHOST || '';
const SHELL_OUT = process.env.HG_FAKE_CLAUDE_SHELL_OUT || `${OUT}.shell`;
/**
 * Three more ways the real 2.1.316 TUI draws its box, read from its bundle and
 * from tmux 3.6b's own `capture-pane -e` (2026-11-03):
 *   HG_FAKE_CLAUDE_BUSY=1          both carets dim, as while Claude is working
 *                                  (`dimColor: isLoading` on the `❯` and the `!`)
 *   HG_FAKE_CLAUDE_SHELL_GHOST=cmd in shell mode, the rest of an earlier command
 *                                  that starts with what is in the box (two
 *                                  characters or more), dim after it: the history
 *                                  completion. The Enter runs only what was typed.
 *   HG_FAKE_CLAUDE_TRUECOLOR=1     the `!` caret in its bashBorder colour as a
 *                                  truecolor cell, `\x1b[38;2;253;93;177m`, the way
 *                                  a pane drawn in truecolor captures it
 */
const BUSY = process.env.HG_FAKE_CLAUDE_BUSY === '1';
const SHELL_GHOST = process.env.HG_FAKE_CLAUDE_SHELL_GHOST || '';
const TRUECOLOR = process.env.HG_FAKE_CLAUDE_TRUECOLOR === '1';
let shellMode = false;

/**
 * The session-cycling knobs (appd 3.19.0), modelled on 2.1.316 (2026-11-07, a
 * throwaway session on a private socket):
 *   HG_FAKE_CLAUDE_ARGV_OUT        a file that gets one JSON line of this process's
 *                                  flags (argv after the script) at every start —
 *                                  how a test proves a relaunch replayed the argv
 *                                  and put `--resume <id>` in. `/exit` typed at the
 *                                  composer quits the process at once, as the real
 *                                  CLI does (no confirmation; the pane falls through
 *                                  to whatever follows `claude` in its command), and
 *                                  notes `exit` in `<file>.exit` first.
 *   HG_FAKE_CLAUDE_DIE_WITH_RESUME '1': a start carrying `--resume` exits 1 at once,
 *                                  before any composer — a relaunch that fails.
 */
const ARGV_OUT = process.env.HG_FAKE_CLAUDE_ARGV_OUT || '';
/**
 * The three things `/exit` does on 2.1.316 besides quitting (appd 3.19.1,
 * measured 2026-11-08 in a throwaway session with a background shell and a
 * Monitor; fixture prompts/exit-background-work-80.txt):
 *   HG_FAKE_CLAUDE_EXIT_ASKS_FILE  while this file exists, `/exit` draws Claude
 *                                  Code's "Background work is running" selector in
 *                                  place of the composer instead of quitting. Esc
 *                                  is `Stay` (the box comes back, empty); Enter
 *                                  takes the highlighted row — `Exit and stop
 *                                  tasks` — which is noted as `answered` in
 *                                  `<argv>.exit` before the process ends, so a test
 *                                  can tell a dismissal from the one answer that
 *                                  kills the work. The file gone, `/exit` quits.
 *   HG_FAKE_CLAUDE_EXIT_IGNORED    '1': `/exit` is taken as a command and nothing
 *                                  happens — the box redraws empty, the process
 *                                  stays; 'once': only the first `/exit` is.
 *   HG_FAKE_CLAUDE_BG_HINT_FILE    while this file exists, the mode hint under the
 *                                  box reads `⏵⏵ auto mode on · <its contents> · ↓
 *                                  to manage` — Claude Code's own count of its
 *                                  background work, which is how a Monitor shows
 *                                  (nothing of it is in the tasks directory). The
 *                                  box is redrawn when the file comes or goes.
 */
/**
 * HG_FAKE_CLAUDE_SLASH_MENU '1': while a bare command sits in the box (`/exit` typed, no Enter
 * yet), Claude Code's slash-command menu is drawn UNDER the box in place of the status lines,
 * the inline renderer's shape (2.1.355, fixture slash-menu/exit-inline-v355-80x24.txt, verbatim
 * rows): the typed command highlighted, then two more. Enter runs the box as before.
 */
const SLASH_MENU = process.env.HG_FAKE_CLAUDE_SLASH_MENU === '1';
/**
 * HG_FAKE_CLAUDE_EXIT_LINES_MS '<ms>': `/exit` ends as Claude Code 2.1.322 and 2.1.355 end a session
 * with a conversation in the inline view (fixtures slash-menu/exit-inline-exiting-*): the last
 * frame stays drawn (with SLASH_MENU, the box and its menu), `Resume this session with:` and the
 * `claude --resume <id>` line come under it, and the process ends that many ms later, reading no
 * more input meanwhile.
 */
const EXIT_LINES_MS = Number(process.env.HG_FAKE_CLAUDE_EXIT_LINES_MS) || 0;
const EXIT_ASKS_FILE = process.env.HG_FAKE_CLAUDE_EXIT_ASKS_FILE || '';
const EXIT_IGNORED = process.env.HG_FAKE_CLAUDE_EXIT_IGNORED || '';
const BG_HINT_FILE = process.env.HG_FAKE_CLAUDE_BG_HINT_FILE || '';
let exitDialogUp = false;
let exitsSeen = 0;
const bgHintNow = () => {
  if (!BG_HINT_FILE) return '';
  try { return fs.readFileSync(BG_HINT_FILE, 'utf8').trim(); } catch { return ''; }
};
let lastBgHint = bgHintNow();
const FLAGS = process.argv.slice(2);
const RESUME_ID = (() => {
  const i = FLAGS.indexOf('--resume');
  return i >= 0 && FLAGS[i + 1] && !FLAGS[i + 1].startsWith('-') ? FLAGS[i + 1] : null;
})();
if (ARGV_OUT) fs.appendFileSync(ARGV_OUT, `${JSON.stringify(FLAGS)}\n`);
if (process.env.HG_FAKE_CLAUDE_DIE_WITH_RESUME === '1' && FLAGS.includes('--resume')) {
  process.stdout.write('Error: nothing to resume\n');
  process.exit(1);
}

/** The box, with the status lines UNDER it — the shape that matters. */
const RULE = '─'.repeat(70);
function drawComposer(typed = '') {
  // A suggestion only ever shows in an empty box, and the first keystroke ends it.
  const body = typed || (GHOST ? `\u001B[2m${GHOST}\u001B[0m` : '');
  const [dimOn, dimOff] = BUSY ? ['\x1b[2m', '\x1b[22m'] : ['', ''];
  if (shellMode) {
    // The real caret is `!` + NBSP in its own colour; the footer changes with it.
    const caret = TRUECOLOR ? '\x1b[38;2;253;93;177m!\xa0\x1b[39m' : '!\xa0';
    const rest = SHELL_GHOST && typed.length >= 2 && SHELL_GHOST !== typed && SHELL_GHOST.startsWith(typed)
      ? `\x1b[2m${SHELL_GHOST.slice(typed.length)}\x1b[0m` : '';
    process.stdout.write(`${RULE}\n${dimOn}${caret}${dimOff}${typed}${rest}\n${RULE}\n`
      + '  [fake] Fable 5.1 · ctx 4%\n'
      + '  ! for shell mode\n');
    return;
  }
  if (SLASH_MENU && /^\/[a-z][a-z0-9:_-]*$/.test(typed)) {
    // `<argv>.menu`: one line per command the menu was drawn for, so a test can tell it was on the pane.
    if (ARGV_OUT) fs.appendFileSync(`${ARGV_OUT}.menu`, `${typed}\n`);
    const desc = typed === '/exit' ? 'Exit the CLI' : 'Run this command';
    process.stdout.write(`${RULE}\n❯ ${typed}\n${RULE}\n`
      + `  ❯ ${typed.padEnd(32)}${desc}\n`
      + '    /context                        Show what fills the context\n'
      + '    /usage-credits                  Configure usage credits or request them\n'
      + '                                    from your admin when you hit a limit\n');
    return;
  }
  const hint = bgHintNow();
  process.stdout.write(`${RULE}\n${dimOn}❯${dimOff} ${body}\n${RULE}\n`
    + '  [fake] Fable 5.1 · ctx 4%\n'
    + (hint ? `  ⏵⏵ auto mode on · ${hint} · ↓ to manage\n` : '  ⏵⏵ auto mode on (shift+tab to cycle) · ← for agents\n'));
}

/** Claude Code's `/exit` prompt, as 2.1.316 draws it over background work (the fixture, verbatim rows). */
function drawExitDialog() {
  process.stdout.write(`\n❯ /exit\n${RULE}\n`
    + '  Background work is running\n'
    + '  The following will stop when you exit:\n'
    + '  shell · sleep 900\n'
    + '  monitor · r5 probe\n'
    + '  ❯ 1. Exit and stop tasks\n'
    + '    2. Move to background and exit\n'
    + '    3. Stay\n'
    + '  Enter to confirm · Esc to cancel\n');
}

/** The one dialog whose default is destructive. Drawn INSTEAD of a composer. */
function drawTrust() {
  process.stdout.write('\n Accessing workspace:\n\n'
    + ' Quick safety check: Is this a project you created or one you trust?\n\n'
    + ' ❯ 1. Yes, I trust this folder\n'
    + '   2. No, exit\n\n'
    + ' Enter to confirm · Esc to cancel\n');
}

let accepting = false;
let buf = '';
let held = '';   // 'stuck' mode only: bytes that arrived before the paint
let arrived = 0;      // when the first of those did: AFTER_INPUT goes by that
let comesUp = null;   // AFTER_INPUT only: what draws the composer, while that waits for them

const clean = (s) => String(s).replace(/\[20[01]~/g, '');

/**
 * ⚠ THE COMPOSER ECHOES WHAT IS IN IT, and it did not before.
 *
 * The real TUI redraws the box with the typed text the moment a paste lands —
 * which is the ONLY thing a "has the paste settled?" check can look at. A
 * stand-in that showed nothing until Enter made every settle wait run to its
 * bound, so the fixture would have reported the timing wrong in both directions.
 */
function render() { drawComposer(clean(buf)); }

// Raw mode for the same reason the real TUI uses it: no kernel echo, and Enter
// arrives as the '\r' tmux actually sends rather than a cooked line.
if (process.stdin.isTTY) process.stdin.setRawMode(true);
process.stdin.setEncoding('utf8');
process.stdin.on('data', (d) => {
  // The exit prompt has the keyboard: Esc is `Stay`, Enter is the highlighted
  // row (`Exit and stop tasks`), everything else is ignored, as on 2.1.316.
  if (exitDialogUp) {
    if (d.includes('\u001B')) { exitDialogUp = false; buf = ''; render(); return; }
    if (/[\r\n]/.test(d)) {
      if (ARGV_OUT) fs.appendFileSync(`${ARGV_OUT}.exit`, 'answered\n');
      process.stdout.write('\nGoodbye!\n');
      process.exit(0);
    }
    return;
  }
  if (!accepting) {
    // 'stuck': the pty holds it and the TUI picks it up at paint time, minus the
    // newline. 'lost': nobody is reading, and the real thing discards it.
    if (PREBUF === 'stuck') { held += d; fs.appendFileSync(`${OUT}.held`, d); }
    else fs.appendFileSync(`${OUT}.lost`, d);
    if (!arrived) { arrived = Date.now(); if (comesUp) setTimeout(comesUp, AFTER_INPUT_MS); }
    return;
  }
  buf += d;
  // Shell mode, as 2.1.316 does it: a `!` as the FIRST byte of an empty box
  // (typed, or at the head of a paste) is the mode, not text; Backspace on the
  // empty box leaves the mode.
  if (!shellMode && clean(buf).startsWith('!')) {
    shellMode = true;
    buf = clean(buf).slice(1);
  }
  if (shellMode && /\u007f$/.test(buf)) {
    buf = buf.slice(0, -1);
    if (!clean(buf)) { shellMode = false; buf = ''; }
    render();
    return;
  }
  // ⚠ CTRL-U CLEARS THE BOX, because a test needs a way to be the PERSON who
  // gives their draft back. The real TUI kills the line on C-u like every other
  // readline-shaped composer; without it a draft put here with
  // HG_FAKE_CLAUDE_TYPED can only ever be submitted or merged, and "held until
  // the draft is gone, then delivered" — the whole point of the draft guard —
  // has no second half to assert.
  if (buf.includes('\u0015')) {
    buf = buf.slice(buf.lastIndexOf('\u0015') + 1);
    render();
    return;
  }
  for (;;) {
    const i = buf.search(/[\r\n]/);
    if (i < 0) break;
    const line = clean(buf.slice(0, i));
    buf = buf.slice(i + 1);
    if (!line.trim()) continue;
    if (shellMode) {
      // The command runs (recorded, not executed here) and the box leaves the mode.
      fs.appendFileSync(SHELL_OUT, `!${line}\n`);
      process.stdout.write(`\n! ${line}\n  ⎿  (ran)\n`);
      shellMode = false;
      continue;
    }
    // `/exit` quits, as 2.1.316 does: the process ends and the pane runs whatever
    // follows `claude` in its command. Nothing is written to OUT — the line was
    // not a message.
    if (line.trim() === '/exit') {
      exitsSeen += 1;
      if (ARGV_OUT) fs.appendFileSync(`${ARGV_OUT}.exit`, 'exit\n');
      // Background work: the prompt instead of the exit (see the knobs above).
      if (EXIT_ASKS_FILE && fs.existsSync(EXIT_ASKS_FILE)) {
        exitDialogUp = true;
        buf = '';
        drawExitDialog();
        return;
      }
      // The command taken and nothing happening: the box redraws empty below.
      if (EXIT_IGNORED === '1' || (EXIT_IGNORED === 'once' && exitsSeen === 1)) {
        process.stdout.write('\n❯ /exit\n');
        continue;
      }
      if (EXIT_LINES_MS > 0) {
        process.stdout.write(`\n\nResume this session with:\nclaude --resume ${RESUME_ID || '00000000-0000-4000-8000-0000000000e1'}\n`);
        accepting = false;
        buf = '';
        setTimeout(() => process.exit(0), EXIT_LINES_MS);
        return;
      }
      process.stdout.write('\nGoodbye!\n');
      process.exit(0);
    }
    fs.appendFileSync(OUT, `${line}\n`);
    // What a submitted message looks like in the pane: it leaves the composer,
    // is echoed above it, and the box redraws empty underneath.
    process.stdout.write(`\n❯ ${line}\n\n● submitted\n`);
  }
  render();
});
process.stdin.resume();
if (AFTER_INPUT) fs.writeFileSync(`${OUT}.reads`, '');

// The hint under the box follows the file: a Monitor that ends redraws it on
// the real thing too, without a keystroke.
if (BG_HINT_FILE) {
  setInterval(() => {
    const now = bgHintNow();
    if (now === lastBgHint) return;
    lastBgHint = now;
    if (accepting && !exitDialogUp) render();
  }, 300);
}

setTimeout(() => {
  // Phase 2: console text. Deliberately caret-free — this is the frame that
  // looks like Claude is up and is not.
  process.stdout.write(process.env.HG_FAKE_CLAUDE_BANNER_TEXT
    ? `${process.env.HG_FAKE_CLAUDE_BANNER_TEXT}\n`
    : 'Claude Code v2.1.258\n'
    + 'Permission allow rule (settings): a wildcard before the rest of the command\n'
    + 'matches more than it looks like it does.\n');
  // A resumed conversation says which, where a pane capture can read it.
  if (RESUME_ID) process.stdout.write(`Resuming ${RESUME_ID}\n`);
  setTimeout(() => {
    if (TRUST) { drawTrust(); return; }   // never accepting: a blind Enter here exits
    if (!AFTER_INPUT) comeUp();
    else if (!arrived) comesUp = comeUp;
    else setTimeout(comeUp, Math.max(0, arrived + AFTER_INPUT_MS - Date.now()));
  }, BANNER_MS);
}, BOOT_MS);

function comeUp() {
  accepting = true;
  // ⚠ THE HELD BYTES ARRIVE, THE ENTER DOES NOT. Measured on the real
  // binary: a paste that beat the paint by ~1-2 s is rendered into the
  // composer at paint time with its newline gone, so the message is on
  // screen and no turn ever starts. That is the band the owner kept hitting.
  if (held) { buf = held.replace(/[\r\n]/g, ''); held = ''; }
  // Somebody was typing while the paste went nowhere. Whatever is in the box
  // at paint time is THEIRS, and a recovery that pastes over it turns a lost
  // message into a mangled one.
  else if (TYPED) {
    buf = TYPED;
    // A box whose text begins with `!` IS in shell mode holding the rest —
    // the same rule the data handler applies to a typed or pasted `!` — so
    // a test can stand up a pane with a `!`-headed message parked in it.
    if (buf.startsWith('!')) { shellMode = true; buf = buf.slice(1); }
  }
  render();
}
