'use strict';
// typing.workingRowShows (Train M, M3 fix 3): the glyph rows the restart quit's last look counts
// above the composer box, on the real lib/typing and lib/pane. No daemon, no tmux, no port, no disk
// but the fixtures.
//
//   1  a verb the pane's width splits, its next row indented under it and opening with ❯ ● ─ │ ⏵,
//      is seen, also under a head that reads as a finished row; ⎿ in any column, those characters
//      at column 0, a row that is only a rule and a blank row end a finished row;
//   2  every glyph of lib/pane's SPINNER_RE and ∴, with and without an ellipsis, at any height, and
//      wrapped at every width from 30 columns three ways, counts; `*`, `+` and `·` (M3 fix 4: they
//      double as text) count without an ellipsis only with an -ing verb, a "Waiting for" start, or
//      rows under them that carry them on to an ellipsis, alone or with other words;
//   3  every finished row the fixtures show, the thinking row's, and the same words after any glyph
//      never count, wrapped the same ways, whatever is under them;
//   4  `·` the width moved to a row's start under a non-blank row carries that row on (the fixtures'
//      tool rows, finished rows and answered questions); `*`, `+` and `·` count with an -ing verb, a
//      "Waiting for" start or the cut verb's ellipsis under them, and (M3 fix 4) alone or with other
//      words, under a blank row or as the first row too, hold nothing; every other glyph counts;
//   5  the prompt fixtures: every one that held before this round still holds;
//   6  (M3 fix 4) an idle screen with a diff or a `*`, `·` or `+` item list holds nothing, at 80 and
//      44 columns; 7: the working rows under them hold; 8: one glyph list, lib/pane's.
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const typing = require('../lib/typing');
const pane = require('../lib/pane');

const NBSP = String.fromCharCode(0xa0);
const RULE = '─'.repeat(80);
// The composer box and its footer as Claude Code 2.1.x draws them (fixtures/prompts/statusline-background-80).
const BOX = [RULE, '❯' + NBSP, RULE, '  [user] Opus 5 · main', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
const TOP = ['● Bash(npm test)', '  ⎿  Done', '', '● The tests pass.', ''];
const screen = (rows) => [...TOP, ...rows, ...BOX];
const shows = (rows) => typing.workingRowShows(screen(rows));
const TIP = '  ⎿ ' + NBSP + 'Tip: Connect Claude to your IDE · /ide';
const TASKS = (n) => Array.from({ length: n }, (_, i) => `${i === 0 ? '  ⎿  ' : '     '}☐ Step ${i + 1} of the plan, run the tests…`);
const DIR = path.join(__dirname, 'fixtures', 'prompts');
const FIXTURES = fs.readdirSync(DIR).filter((n) => n.endsWith('.txt')).sort();
const rowsOf = (f) => fs.readFileSync(path.join(DIR, f), 'utf8').split('\n');
const WIDTHS = Array.from({ length: 91 }, (_, i) => 30 + i);
const REPLY = '● A reply that names nothing';
const MONITOR = '  ⎿  Monitor started · task b5hn0ywo7';

/** lib/pane's SPINNER_RE glyphs, and ∴. */
const GLYPHS = [...pane.SPINNER_RE.source.match(/\[([^\]]+)\]/)[1], '∴'];
/** The glyphs that double as text, opening a diff's rows and a markdown list's (M3 fix 4). */
const TEXT_GLYPHS = ['*', '+', '·'];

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
const WRAPS = { word: (r, w) => wordWrap(r, w), indented: (r, w) => wordWrap(r, w, '  '), cut: hardCut };
/** The row whole, then wrapped at every width from 30 columns three ways. */
function* shapes(row) {
  yield ['whole', [row]];
  for (const w of WIDTHS) for (const [name, fn] of Object.entries(WRAPS)) yield [`${name} at ${w}`, fn(row, w)];
}

test('1: a split verb whose next row opens with ❯ ● ─ │ ⏵ under it is seen; ⎿ anywhere and those at column 0 end a finished row', () => {
  const tails = [
    '  ❯ caret row under its rule… (3m 52s · ↓ 9.1k tokens)',
    '  ● message bullet row… (1m 4s · ↓ 2.0k tokens)',
    '  ─── rule under the box… (12s · esc to interrupt)',
    '  │ box edge rows… (40s · ↑ 1.2k tokens)',
    '  ⏵⏵ mode hint row… (8s · esc to interrupt)',
  ];
  const heads = ['✶ Matching the restart quit\'s', '✢ Reading each', '✻ Drawing the', '✽ Checking the', '✳ Parsing the',
    // Heads that read as a finished row: only the rows under them say the width cut a verb.
    '✻ Waited for 2s on the restart quit\'s', '✶ Checked for 3s each', '✢ Baked for 1m 3s and'];
  const missed = [];
  for (const head of heads) {
    for (const tail of tails) {
      for (const under of [[], [TIP, ''], ['', ...TASKS(3), '']]) {
        if (shows([head, tail, ...under]) !== true) missed.push(`${head} / ${tail} / ${under.length} under`);
      }
    }
  }
  assert.deepStrictEqual(missed, [], 'working rows missed: the /exit Enter would go while Claude Code runs a turn');
  const enders = [
    ['  ⎿  Tip: Run /statusline to set up a status line…'], ['     ⎿ indented deeper…'], ['⎿ at column 0…'],
    ['● A reply at column 0…'], ['❯ a prompt at column 0…'], ['⏵⏵ auto mode on at column 0…'], ['│ a box edge at column 0…'],
    ['╭─── a box top at column 0…'], [RULE, 'a row after the rule…'], ['   ' + '─'.repeat(40), 'a row after an indented rule…'],
    ['', 'a row after a blank row…'],
  ];
  for (const fin of ['✻ Worked for 6s', '✻ Baked for 1m 3s · 1 shell still running', '∴ Thought for 3s (ctrl+o to show thinking)']) {
    for (const rows of enders) assert.strictEqual(shows([fin, ...rows]), false, `${fin} / ${rows.join(' / ')}`);
  }
});

test('2: every SPINNER_RE glyph and ∴, with and without an ellipsis, at any height and wrapped, counts; `*`, `+`, `·` without one only with an -ing verb, a "Waiting for" or rows that carry them on to one', () => {
  for (const g of ['✴', '✷', '✼', '◴', '◵', '◶', '◷', '∴', '·', '✧', '*', '+']) assert.ok(GLYPHS.includes(g), `the glyph set holds ${g}`);
  const words = [
    (g) => `${g} Photosynthesizing… (3m 52s · ↓ 9.1k tokens · esc to interrupt)`,
    (g) => `${g} Running 2 agents`,
    (g) => `${g} Spawning 3 agents`,
    (g) => `${g} Thinking`,
    (g) => `${g}`,
    (g) => `${g} Running 2 agents and 3 background shells for the restart quit tests`,
    (g) => `${g} Run the quit tests, then the guards, then the raw-character scan`,
    (g) => `${g} Waiting for 1 dynamic workflow to finish`,
  ];
  const heights = {
    'under the transcript': (rows) => screen([...rows, '']),
    'the first row': (rows) => [...rows, '', ...BOX],
    'a tip, 14 tasks and a rule under it': (rows) => screen([...rows, TIP, ...TASKS(14), '', RULE, '']),
    '40 transcript rows over it': (rows) => [...Array.from({ length: 8 }, () => TOP).flat(), ...rows, '', ...BOX],
  };
  // M3 fix 4 (restated): after `*`, `+` or `·`, the glyph alone (words[4]) and "Run the quit tests, …"
  // (words[6]) have no ellipsis, no -ing verb and nothing under them that carries them on to one, so
  // they hold nothing; they held while any text-glyph row did. Every other case still counts.
  const textOnly = (g, word) => TEXT_GLYPHS.includes(g) && (word === words[4] || word === words[6]);
  const missed = [];
  const held = [];
  for (const g of GLYPHS) {
    for (const word of words) {
      const want = !textOnly(g, word);
      for (const [shape, rows] of shapes(word(g))) {
        for (const [h, fn] of Object.entries(heights)) {
          if (typing.workingRowShows(fn(rows)) !== want) (want ? missed : held).push(`${word(g)}, ${shape}, ${h}`);
        }
      }
    }
  }
  assert.deepStrictEqual(missed.slice(0, 10), [], `${missed.length} working rows missed`);
  assert.deepStrictEqual(held.slice(0, 10), [], `${held.length} text rows held`);
  // Any glyph alone with its verb, the width moved whole to the next row, on to the ellipsis, counts.
  for (const g of GLYPHS) {
    for (const [h, fn] of Object.entries(heights)) {
      assert.strictEqual(typing.workingRowShows(fn([g, 'Photosynthesizing… (3m 52s · ↓ 9.1k tokens)'])), true, `${g} / its verb, ${h}`);
    }
  }
});

test('3: every finished row the fixtures show, the thinking row, and the same words after any glyph never count', () => {
  const seen = new Set();
  for (const f of FIXTURES) {
    for (const l of rowsOf(f)) {
      const p = pane.stripAnsi(l).trim();
      if (/^\S\s+\p{L}+\s+for\s+\d/u.test(p) && !p.includes('…') && GLYPHS.includes(p[0])) seen.add(p);
    }
  }
  assert.ok(seen.size >= 8, `the fixtures' finished rows: ${[...seen].join(' | ')}`);
  const finished = [...seen, '✻ Worked for 6s', '✻ Baked for 1m 3s', '✻ Waited for 6s', '✻ Sautéed for 1m 41s',
    '∴ Thought for 3s (ctrl+o to show thinking)', '✻ Churned for 5s · done',
    '✻ Worked for 6s · done 12:59 AM · 1 shell, 1 monitor still running',
    ...GLYPHS.map((g) => `${g} Worked for 2h 5m · 1 background task still running`)];
  const unders = [[], [''], [TIP], ['', '● A reply that ends in an ellipsis…'], [TIP, '', ...TASKS(3), ''], ['', ...TASKS(14), '', RULE, '']];
  const counted = [];
  for (const row of finished) {
    for (const [shape, rows] of shapes(row)) {
      for (const under of unders) {
        if (shows([...rows, ...under]) !== false) counted.push(`${row}, ${shape}, ${under.length} under`);
      }
    }
  }
  assert.deepStrictEqual(counted.slice(0, 10), [], `${counted.length} finished rows counted`);
});

test('4: a `·` the width moved to a row start under a non-blank row carries it on; an -ing verb, a "Waiting for" or an ellipsis under it counts; `*`, `+`, `·` alone or with other words hold nothing', () => {
  const runOns = [
    [MONITOR, '· timeout 600s'],
    [MONITOR, '  · timeout 600s'],
    [MONITOR, ' · timeout 600s'],
    ['✻ Worked for 6s · done 12:59 AM', '· 1 shell, 1 monitor still running'],
    ['✻ Worked for 6s · done 12:59 AM', '  · 1 shell, 1 monitor still', '  running'],
    ['● User answered the questions:', '  ⎿  · Which database? → Postgres', '     · Which cache layer should sit in front of it? (Redis / In-process LRU)'],
  ];
  for (const rows of runOns) {
    assert.strictEqual(shows(rows), false, rows.join(' / '));
    assert.strictEqual(shows([...rows, TIP, '']), false, `${rows.join(' / ')}, a tip under it`);
  }
  const counts = [
    [REPLY, '· Running 2 agents'],
    ['  ⎿  Monitor started', '  · Spawning 3 agents'],
    [REPLY, '· Thinking'],
    [REPLY, '· Compacting conversation'],
    [REPLY, '· Supercalifragilisticexpialido', 'ciously… (2s · esc to interrupt)'],
    [REPLY, '· Waiting for 1 dynamic workflow to finish'],
    ...GLYPHS.filter((g) => !TEXT_GLYPHS.includes(g)).map((g) => [REPLY, `${g} 2 agents still at work`]),
    ...GLYPHS.filter((g) => !TEXT_GLYPHS.includes(g)).map((g) => [MONITOR, `${g} timeout 600s`]),
    // M3 fix 4: the restated rows below, with the rows under them carrying them on to an ellipsis.
    ...TEXT_GLYPHS.map((g) => [REPLY, g, 'Photosynthesizing… (2s · esc to interrupt)']),
    ...TEXT_GLYPHS.map((g) => [REPLY, `${g} 2 agents still at`, 'work… (2s · esc to interrupt)']),
  ];
  for (const rows of counts) assert.strictEqual(shows(rows), true, rows.join(' / '));
  // M3 fix 4 (restated; they held while any text-glyph row did): `*`, `+` and `·` double as text, so
  // alone or with other words, with nothing under them carrying them on to an ellipsis, they hold nothing.
  const textRows = [
    [REPLY, '·'],
    ['', '· 2 agents still at work'],
    ...['*', '+'].map((g) => [REPLY, `${g} 2 agents still at work`]),
    ...['*', '+'].map((g) => [MONITOR, `${g} timeout 600s`]),
  ];
  for (const rows of textRows) assert.strictEqual(shows(rows), false, rows.join(' / '));
  assert.strictEqual(typing.workingRowShows(['· 2 agents still at work', '', ...BOX]), false, 'the screen first row');
});

// The prompt fixtures whose answer was false at e197fcd0c, before this round; every other one held.
const HELD_NOT = ['ask-preview-80.txt', 'fast-mode-unavailable-80.txt', 'statusline-background-80.txt', 'statusline-manual-80.txt'];

test('5: every prompt fixture that held before this round still holds', () => {
  assert.ok(FIXTURES.length >= 36, `${FIXTURES.length} fixtures`);
  const lost = FIXTURES.filter((f) => !HELD_NOT.includes(f) && typing.workingRowShows(rowsOf(f)) !== true);
  assert.deepStrictEqual(lost, [], 'a hold lost');
});

// M3 fix 4: `*`, `+` and `·` double as text, opening a diff's rows and a markdown list's, so a row
// one of them opens counts only with an ellipsis, a "Waiting for" start or a first word that ends
// in "ing"; every other glyph keeps the rule above.
const boxAt = (w) => ['─'.repeat(w), '❯' + NBSP, '─'.repeat(w), '  [user] Opus 5 · main', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
/** `rows` at `w` columns: word-wrapped with each row's indent carried on, and cut by the terminal. */
const layouts = (rows, w) => [
  ['word', rows.flatMap((r) => wordWrap(r, w, r.match(/^\s*/)[0]))],
  ['cut', rows.flatMap((r) => hardCut(r, w))],
];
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
/** A list `g` opens where a screen shows one. */
const LISTS = (g) => ({
  'a reply, a blank row over it': ['● Three things to check before the release:', '', ...ITEMS.map((t) => `  ${g} ${t}`)],
  'a reply, right under its words': ['● Three things to check before the release:', ...ITEMS.map((t) => `  ${g} ${t}`)],
  'a Bash tool printing a file': ['● Bash(cat NOTES.md)', '  ⎿  # Notes', '', ...ITEMS.map((t) => `     ${g} ${t}`)],
  'the screen\'s first rows': ITEMS.map((t) => `${g} ${t}`),
});
const IDLE = { 'a git diff of indented code': DIFF };
for (const g of ['*', '·', '+']) for (const [where, rows] of Object.entries(LISTS(g))) IDLE[`a ${g} item list, ${where}`] = rows;

test('6: an idle screen with a diff of indented code or a `*`, `·` or `+` item list above the box holds nothing, at 80 and 44 columns', () => {
  const held = [];
  for (const [name, rows] of Object.entries(IDLE)) {
    for (const w of [80, 44]) {
      for (const [how, laid] of layouts(rows, w)) {
        if (typing.workingRowShows([...laid, '', ...boxAt(w)]) !== false) held.push(`${name}, ${how} at ${w}`);
      }
    }
  }
  assert.deepStrictEqual(held, [], 'an idle screen held: every restart of that session would wait');
});

test('7: `· Running 2 agents`, `* Thinking…`, `✧ Running 2 agents` and `✧ Waiting for 1 dynamic workflow to finish` under those rows hold, at 80 and 44 columns', () => {
  const missed = [];
  for (const work of ['· Running 2 agents', '* Thinking…', '✧ Running 2 agents', '✧ Waiting for 1 dynamic workflow to finish']) {
    for (const [name, rows] of Object.entries(IDLE)) {
      for (const w of [80, 44]) {
        for (const [how, laid] of layouts([...rows, '', work], w)) {
          if (typing.workingRowShows([...laid, '', ...boxAt(w)]) !== true) missed.push(`${work} under ${name}, ${how} at ${w}`);
        }
      }
    }
  }
  assert.deepStrictEqual(missed, [], 'working rows missed: the /exit Enter would go while Claude Code runs a turn');
});

test('8: one glyph list: lib/pane exports SPINNER_GLYPHS, SPINNER_RE is built from it, lib/typing writes none of its own', () => {
  assert.strictEqual(typeof pane.SPINNER_GLYPHS, 'string');
  assert.strictEqual(pane.SPINNER_RE.source, `^\\s*[${pane.SPINNER_GLYPHS}]\\s`);
  const src = fs.readFileSync(path.join(__dirname, '..', 'lib', 'typing.js'), 'utf8');
  assert.ok(!src.includes('SPINNER_RE.source'), 'lib/typing parses no SPINNER_RE source');
  assert.ok(!/\[[^\]\n]*[✢✻✶]/.test(src), 'lib/typing writes no glyph class of its own');
});
