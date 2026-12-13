'use strict';
// typing.workingRowShows (Train N, N4): working rows the restart quit's last look still missed, as
// Claude Code 2.1.322 draws them (read from its own code: the live notice row and the agents row), on
// the real lib/typing and lib/pane. No daemon, no tmux, no port, no disk but the fixtures.
//
//   1  the live notice row turns its glyph through ∴ ∷ ∵ ∷ (`∷` alone when motion is reduced) and is
//      drawn in place of the spinner while a conversation compacts: every frame counts, and so does
//      the row with its glyph hidden, at 80 and 44 columns, at any height above the box, under a blank
//      row or right under text, laid out by word wrap and by the terminal's cut;
//   2  the agents row, whose tool bullet blinks to a space while they run, counts the same ways;
//   3  the spinner's one verb that does not end in -ing, after the `·` and `*` frames Linux draws,
//      counts, its ellipsis on its row or moved down with the verb when the width splits the row;
//   4  finished rows never count: the same frames before a finished row's words, a notice no longer
//      live, the agents row once they finished or went to the background;
//   5  an idle screen with a diff, a `*`, `·` or `+` item list, or a notice no longer live above the
//      box holds nothing, at 80 and 44 columns;
//   6  the prompt fixtures: none that held loses its hold (the ones that hold nothing are listed).
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const typing = require('../lib/typing');

const NBSP = String.fromCharCode(0xa0);
/** The composer box and its footer as Claude Code 2.1.x draws them, `w` columns wide. */
const boxAt = (w) => ['─'.repeat(w), '❯' + NBSP, '─'.repeat(w), '  [user] Opus 5 · main', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
const TOP = ['● Bash(npm test)', '  ⎿  Done', '', '● The tests pass.', ''];
const REPLY = '● A reply that names nothing';
const TIP = '  ⎿ ' + NBSP + 'Tip: Connect Claude to your IDE · /ide';
const TASKS = (n) => Array.from({ length: n }, (_, i) => `${i === 0 ? '  ⎿  ' : '     '}☐ Step ${i + 1} of the plan, run the tests…`);
const DIR = path.join(__dirname, 'fixtures', 'prompts');
const FIXTURES = fs.readdirSync(DIR).filter((n) => n.endsWith('.txt')).sort();
const rowsOf = (f) => fs.readFileSync(path.join(DIR, f), 'utf8').split('\n');

/** A greedy word wrap at `w` columns; `indent` leads each next row. */
function wordWrap(row, w, indent = '') {
  if (row.length <= w) return [row];
  const out = [];
  let cur = row.match(/^\s*/)[0];
  let fresh = true;
  for (const word of row.trim().split(/\s+/)) {
    const next = fresh ? cur + word : `${cur} ${word}`;
    if (next.length > w && !fresh) { out.push(cur); cur = indent + word; } else cur = next;
    fresh = false;
  }
  out.push(cur);
  return out;
}
/** The terminal's own wrap: the row cut at exactly `w` columns. */
function hardCut(row, w) {
  const out = [];
  for (let i = 0; i === 0 || i < row.length; i += w) out.push(row.slice(i, i + w));
  return out;
}
/** `rows` at `w` columns: word-wrapped with each row's indent carried on, and cut by the terminal. */
const layouts = (rows, w) => [
  ['word', rows.flatMap((r) => wordWrap(r, w, r.match(/^\s*/)[0]))],
  ['cut', rows.flatMap((r) => hardCut(r, w))],
];
/** Where above the box a row shows. Claude Code draws the spinner and the notice row a blank row under the transcript. */
const HEIGHTS = {
  'under a blank row': (rows) => [...TOP, ...rows, ''],
  'right under a reply': (rows) => [REPLY, ...rows, ''],
  'the first row': (rows) => [...rows, ''],
  'a tip, 14 tasks and a rule under it': (rows) => [...TOP, ...rows, TIP, ...TASKS(14), '', '─'.repeat(40), ''],
  '40 transcript rows over it': (rows) => [...Array.from({ length: 8 }, () => TOP).flat(), ...rows, ''],
};
/** Every layout of `rows` at 80 and 44 columns, at every height, whose answer is not `want`. */
function wrong(rows, want) {
  const out = [];
  for (const w of [80, 44]) {
    for (const [h, at] of Object.entries(HEIGHTS)) {
      for (const [how, laid] of layouts(rows, w)) {
        if (typing.workingRowShows([...at(laid), ...boxAt(w)]) !== want) out.push(`${rows.join(' / ')}, ${how} at ${w}, ${h}`);
      }
    }
  }
  return out;
}

/** The live notice row's frames, in Claude Code's order ∴ ∷ ∵ ∷; `∷` is also its glyph when motion is reduced. */
const FRAMES = ['∴', '∷', '∵'];
const COMPACTING = 'Compacting conversation…';

test('1: the compacting row, drawn in place of the spinner, counts in every frame of its glyph and with the glyph hidden', () => {
  const rows = [...FRAMES.map((g) => [`${g} ${COMPACTING}`]), [`  ${COMPACTING}`]];
  const missed = rows.flatMap((r) => wrong(r, true));
  assert.deepStrictEqual(missed.slice(0, 10), [], `${missed.length} working rows missed: the /exit Enter would go while Claude Code compacts`);
});

test('2: the agents row counts with its tool bullet drawn and blinked away, with or without the agents\' type', () => {
  const rows = ['● Running 2 agents…', '  Running 2 agents…', '● Running 3 Explore agents…', '  Running 3 Explore agents…']
    .map((r) => [r, '   ├─ Explore · 3 tool uses · 1.2k tokens', '   └─ Explore · 1 tool use · 0.4k tokens']);
  const missed = rows.flatMap((r) => wrong(r, true));
  assert.deepStrictEqual(missed.slice(0, 10), [], `${missed.length} working rows missed: the /exit Enter would go while agents run`);
});

test('3: the one spinner verb that does not end in -ing counts after the `·` and `*` frames, its ellipsis on its row or moved down with it', () => {
  const rows = [];
  for (const g of ['·', '*']) {
    rows.push([`${g} Beboppin'… (3m 52s · ↓ 9.1k tokens)`], [g, 'Beboppin\'… (3m 52s · ↓ 9.1k tokens)'], [`${g} Beboppin'…`]);
  }
  const missed = rows.flatMap((r) => wrong(r, true));
  assert.deepStrictEqual(missed.slice(0, 10), [], `${missed.length} working rows missed`);
});

test('4: finished rows never count, whatever frame opens them', () => {
  const finished = [
    ...FRAMES.map((g) => `${g} Thought for 3s (ctrl+o to show thinking)`),
    ...FRAMES.map((g) => `${g} Worked for 6s · done 12:59 AM`),
    // A notice no longer live keeps `∷`: words with no -ing verb and no ellipsis.
    '∷ Conversation compacted (ctrl+o for history)',
    '● 2 agents finished',
    '● 2 Explore agents finished',
    '● 2 background agents launched (↓ to manage)',
  ];
  const counted = finished.flatMap((r) => wrong([r], false));
  assert.deepStrictEqual(counted.slice(0, 10), [], `${counted.length} finished rows counted`);
});

const DIFF = [
  '● Bash(git diff src/pick.js)',
  '  ⎿  diff --git a/src/pick.js b/src/pick.js',
  '     index 1a2b3c4..5d6e7f8 100644',
  '     --- a/src/pick.js',
  '     +++ b/src/pick.js',
  '     @@ -10,7 +10,8 @@ function pick(x, y, options) {',
  '       if (options.first) {',
  '     -    return y;',
  '     +    return x;',
  '     +',
  '       }',
  '     -    return computeTheAnswerFrom(y, x, options.fallback);',
  '     +    return computeTheAnswerFrom(x, y, options.fallback);',
  '     }',
];
const ITEMS = ['item one: the quit tests', 'item two: the guards and the port blocks', 'item three: the raw-character scan before the commit'];

test('5: an idle screen with a diff, a `*`, `·` or `+` item list or a notice no longer live holds nothing, at 80 and 44 columns', () => {
  const idle = { 'a git diff of indented code': DIFF, 'a notice no longer live': ['● Done.', '', '∷ Conversation compacted (ctrl+o for history)'] };
  for (const g of ['*', '·', '+']) {
    idle[`a ${g} item list right under a reply`] = ['● Three things to check before the release:', ...ITEMS.map((t) => `  ${g} ${t}`)];
    idle[`a ${g} item list printed by a Bash tool`] = ['● Bash(cat NOTES.md)', '  ⎿  # Notes', '', ...ITEMS.map((t) => `     ${g} ${t}`)];
  }
  const held = [];
  for (const [name, rows] of Object.entries(idle)) {
    for (const w of [80, 44]) {
      for (const [how, laid] of layouts(rows, w)) {
        if (typing.workingRowShows([...laid, '', ...boxAt(w)]) !== false) held.push(`${name}, ${how} at ${w}`);
      }
    }
  }
  assert.deepStrictEqual(held, [], 'an idle screen held: every restart of that session would wait');
});

// The prompt fixtures quit-working-row-fix3 lets hold nothing; every other one holds.
const HELD_NOT = ['ask-preview-80.txt', 'fast-mode-unavailable-80.txt', 'statusline-background-80.txt', 'statusline-manual-80.txt'];

test('6: no prompt fixture that held loses its hold', (t) => {
  assert.ok(FIXTURES.length >= 36, `${FIXTURES.length} fixtures`);
  const none = FIXTURES.filter((f) => typing.workingRowShows(rowsOf(f)) !== true);
  t.diagnostic(`fixtures that hold nothing: ${none.join(', ') || 'none'}`);
  assert.deepStrictEqual(none.filter((f) => !HELD_NOT.includes(f)), [], 'a hold lost');
});
