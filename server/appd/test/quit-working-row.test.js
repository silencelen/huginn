'use strict';
// typing.workingRowShows, the restart quit's last look for a turn Claude Code runs on its own
// (Train M, M3 fix 2): the rows it reads run from the composer box's top rule up to the top of the
// screen, on the real lib/typing and lib/pane. No daemon, no tmux, no port, no disk but a fixture.
//
//   1  the working row at any height above the box (a task list, the transcript or blank rows
//      under it), and as the screen's first row, is seen; so is every spinner glyph;
//   2  the working row wrapped at every width from 30 to 120 columns, three ways (a greedy word
//      wrap with its next rows at column 0, the same indented two columns, and the terminal's own
//      cut at the width), under a box drawn at that width or at 80, is seen; so is a verb the wrap
//      splits, with its ellipsis on a later row (one starts the next row), the glyph alone on the
//      first row, and a verb whose next part is code;
//   3  a finished turn's row (no ellipsis) never counts, at every width, wrap and height, with a
//      task list, a tip that ends in an ellipsis or the transcript under it;
//   4  no lines, or no box: true, as before.
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const pane = require('../lib/pane');
const typing = require('../lib/typing');

const BASE = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'statusline-background-80.txt'), 'utf8').split('\n');
// The live working row as Claude Code 2.1.258 draws it (fixtures/prompts/autoupdate-banner-tip-110).
const LIVE = '✽ Photosynthesizing… (3m 52s · ↓ 9.1k tokens)';
const TASK = '✶ Running the full appd test suite in batches of ten files with node --test… (12m 4s · ↑ 31.2k tokens · esc to interrupt)';
const WORD = '✻ Supercalifragilisticexpialidociously… (2s · esc to interrupt)';
const CODE = '✢ Running `node --test --test-concurrency=2 test/quit-working-row.test.js`… (40s · ↓ 1.2k tokens)';
const VERBS = [LIVE, TASK, WORD, CODE];
const GLYPHS = ['✢', '✦', '✧', '✳', '✽', '✻', '✶', '✸', '✹', '✺', '·', '∙', '∗', '*', '+'];
const FINISHED = [
  '✻ Worked for 6s', '✻ Baked for 6s', 'Worked for 6s', '✻ Baked for 1m · 1 background task still running',
  '✻ Churned for 5s · done', '✻ Worked for 6s · done 12:59 AM · 1 shell, 1 monitor still running',
];
const TIP = '  ⎿  Tip: Run /statusline to set up a status line that shows the model and the branch…';
const taskRows = (n) => Array.from({ length: n }, (_, i) => `${i === 0 ? '  ⎿  ' : '     '}${i < 2 ? '☒' : '☐'} Step ${i + 1} of the plan, run the tests…`);
const FILL = [...taskRows(12), '', '● A reply in the transcript that names nothing', '  and its second row', '',
  '● Bash(npm test)', '  ⎿  ok 1 - the first test', ''];
const filler = (n) => Array.from({ length: n }, (_, i) => FILL[i % FILL.length]);
const WIDTHS = Array.from({ length: 91 }, (_, i) => 30 + i);
const RULE = /^─{8,}$/;

/** A greedy word wrap at `w` columns; `indent` leads each next row (Ink indents a wrapped row under its text). */
function wordWrap(rows, w, indent = '') {
  const out = [];
  for (const raw of rows) {
    const t = pane.stripAnsi(raw).replace(/\s+$/, '');
    if (RULE.test(t)) { out.push('─'.repeat(w)); continue; }
    if (t.length <= w) { out.push(t); continue; }
    let cur = t.match(/^\s*/)[0];
    let fresh = true;
    for (const word of t.trim().split(/\s+/)) {
      const next = fresh ? cur + word : `${cur} ${word}`;
      if (next.length > w && !fresh) { out.push(cur); cur = indent + word; } else cur = next;
      fresh = false;
    }
    out.push(cur);
  }
  return out;
}
/** The terminal's own wrap: each row cut at exactly `w` columns, the rest at column 0. */
function hardCut(rows, w) {
  const out = [];
  for (const raw of rows) {
    const t = pane.stripAnsi(raw).replace(/\s+$/, '');
    if (RULE.test(t)) { out.push('─'.repeat(w)); continue; }
    for (let i = 0; i === 0 || i < t.length; i += w) out.push(t.slice(i, i + w));
  }
  return out;
}
const WRAPS = { word: (r, w) => wordWrap(r, w), indented: (r, w) => wordWrap(r, w, '  '), cut: hardCut };

/** The fixture's screen, its box empty, with `above` just over the box's top rule; `w` wraps it at that width. */
function screen(above, { w = null, wrap = 'word', baseAt80 = false } = {}) {
  const fn = WRAPS[wrap];
  const base = w && !baseAt80 ? fn(BASE, w) : BASE.map((l) => pane.stripAnsi(l).replace(/\s+$/, ''));
  let caret = -1;
  base.forEach((l, i) => { if (l.startsWith('❯')) caret = i; });
  assert.ok(caret >= 2 && RULE.test(base[caret - 1]), 'the box: its caret row under its top rule');
  const out = base.slice();
  out[caret] = '❯ ';
  out.splice(caret - 1, 0, ...(w ? fn(above, w) : above));
  return out;
}
const near = (s) => JSON.stringify(s.slice(-30));

test('1: the working row at any height above the box, and as the screen first row, is seen; every glyph', () => {
  for (let h = 1; h <= 60; h++) {
    const s = screen([LIVE, ...filler(h - 1)]);
    assert.strictEqual(typing.workingRowShows(s), true, `${h} rows above the box: ${near(s)}`);
  }
  const s = screen([LIVE, ...filler(30)]);
  const top = s.slice(s.indexOf(LIVE));
  assert.strictEqual(top[0], LIVE);
  assert.strictEqual(typing.workingRowShows(top), true, 'the working row as the first row of the screen');
  for (const g of GLYPHS) {
    for (const h of [1, 13, 40]) {
      const row = g + LIVE.slice(1);
      assert.strictEqual(typing.workingRowShows(screen([row, ...filler(h - 1)])), true, `${row} ${h} rows up`);
    }
  }
  assert.strictEqual(typing.workingRowShows(screen([])), false, 'the fixture alone: no working row');
});

test('2: the working row wrapped at every width from 30 columns, three ways, is seen; a verb the wrap splits too', () => {
  let split = 0;
  for (const w of WIDTHS) {
    for (const wrap of Object.keys(WRAPS)) {
      for (const baseAt80 of [false, true]) {
        for (const verb of VERBS) {
          const rows = WRAPS[wrap]([verb], w);
          if (!rows[0].includes('…')) split += 1;
          for (const h of [1, 13]) {
            const s = screen([verb, ...filler(h - 1)], { w, wrap, baseAt80 });
            assert.strictEqual(typing.workingRowShows(s), true, `${wrap} at ${w}, box at ${baseAt80 ? 80 : w}, ${h} up: ${near(s)}`);
          }
        }
      }
    }
  }
  assert.ok(split > 300, `the wrap split a verb before its ellipsis in many cases (${split})`);
  const at = TASK.indexOf('…');
  assert.ok(at >= 30);
  const cut = hardCut([TASK], at);
  assert.ok(cut[1].startsWith('…') && !cut[0].includes('…'), `the ellipsis starts the next row: ${JSON.stringify(cut)}`);
  assert.strictEqual(typing.workingRowShows(screen([TASK], { w: at, wrap: 'cut' })), true, 'the ellipsis alone on the next row');
  for (const g of GLYPHS) {
    const row = g + WORD.slice(1);
    assert.strictEqual(wordWrap([row], 30)[0], g, 'the glyph alone on the first row');
    assert.strictEqual(typing.workingRowShows(screen([row], { w: 30 })), true, `${g} alone, the verb on the next row`);
  }
  const code = wordWrap([CODE], 30);
  assert.ok(code[1].startsWith('--'), `the verb's next row starts with code: ${JSON.stringify(code)}`);
  assert.strictEqual(typing.workingRowShows(screen([CODE], { w: 30 })), true, 'a verb whose next part is code');
});

test('3: a finished turn row never counts, at every width, wrap and height, whatever is under it', () => {
  const unders = [[], [''], taskRows(12), [TIP], ['', '● A reply that ends in an ellipsis…'], [...taskRows(3), '', ...filler(20)]];
  for (const w of [null, ...WIDTHS]) {
    for (const wrap of Object.keys(WRAPS)) {
      for (const baseAt80 of [false, true]) {
        assert.strictEqual(typing.workingRowShows(screen([], { w, wrap, baseAt80 })), false, `the fixture alone, ${wrap} at ${w}`);
        for (const row of FINISHED) {
          for (const under of unders) {
            const s = screen([row, ...under], { w, wrap, baseAt80 });
            assert.strictEqual(typing.workingRowShows(s), false, `${row}, ${wrap} at ${w}: ${near(s)}`);
          }
        }
      }
    }
  }
});

test('4: no lines, or no box drawn: true, since no read says that no turn runs', () => {
  assert.strictEqual(typing.workingRowShows(null), true);
  assert.strictEqual(typing.workingRowShows(''), true);
  assert.strictEqual(typing.workingRowShows(['$ ']), true);
  assert.strictEqual(typing.workingRowShows([LIVE, 'no box under it']), true);
});
