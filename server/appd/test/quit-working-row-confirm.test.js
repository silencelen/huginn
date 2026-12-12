'use strict';
// typing.workingRowShows, a hostile check (Train M, M3 confirm 3) of the working row the restart
// quit's last look reads above the composer box, on the real lib/typing and lib/pane. No daemon,
// no tmux, no port, no disk but a fixture.
//
//   1  GUARD: a blank row, a tip, a task list (14 rows of it) or a rule between the working row and
//      the box cuts nothing: the row, whole, as the -e capture gives it, or wrapped with its verb
//      split and the ellipsis on the next row, is seen, also as the screen's first row; the same
//      screens with a finished row instead do not count;
//   2  GUARD: the row as the -e capture gives it with what that capture can carry: a hyperlink's
//      OSC 8 around the row or its close carried from the row above (ST and BEL forms), colour in
//      colon form, an underline style, a colour per character with the ellipsis in its own run,
//      and the same on a wrapped row, is seen; a finished row in the same escapes is not;
//   3  FINDING: a verb the pane's width splits whose next row, indented under the verb, starts with
//      a character the stop rules take for Claude Code's own screen (❯ ● ─ │ ⏵): the search stops
//      before the ellipsis, the working row is missed, and the /exit's Enter goes while the turn
//      runs. (⎿ is left out: a tip under a finished row starts that way, and must not count.)
const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
require('./no-owner-contact');
require('./tmux-cleanup');
const typing = require('../lib/typing');

const ESC = String.fromCharCode(27);
const BEL = String.fromCharCode(7);
const NBSP = String.fromCharCode(0xa0);
const RULE = '─'.repeat(80);
// The composer box and its footer as Claude Code 2.1.x draws them (fixtures/prompts/statusline-background-80).
const BOX = [RULE, '❯' + NBSP, RULE, '  [user] Opus 5 · main', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
const TOP = ['● Bash(npm test)', '  ⎿  Done', '', '● The tests pass.', ''];
const screen = (rows) => [...TOP, ...rows, ...BOX];
const LIVE = '✽ Photosynthesizing… (3m 52s · ↓ 9.1k tokens)';
const REAL = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'autoupdate-banner-tip-110.txt'), 'utf8')
  .split('\n').find((l) => l.includes('Photosynthesizing'));
const WRAPPED = ['✶ Running the full appd test', '  suite in batches of ten… (12m 4s · ↑ 31.2k tokens)'];
const FINISHED = '✻ Worked for 6s · 1 shell still running';
const TIP = '  ⎿ ' + NBSP + 'Tip: Connect Claude to your IDE · /ide';
const TASKS = ['  ⎿  ☒ Read the quit files', '     ☐ Run the quit tests', '     ☐ Commit'];

test('1 GUARD: a blank row, a tip, a task list or a rule between the working row and the box cuts nothing', () => {
  assert.ok(REAL && REAL.includes(ESC), 'the fixture holds the escaped working row');
  const unders = [
    ['', '', ''],
    [TIP, '', ...TASKS, RULE, ''],
    [RULE, '', ''],
    [TIP, ...Array.from({ length: 14 }, (_, i) => `     ☐ task ${i + 1}`), ''],
    ['', ...TASKS, '', RULE, '', TIP, ''],
  ];
  for (const [k, under] of unders.entries()) {
    for (const [name, rows] of [['whole', [LIVE]], ['-e capture', [REAL]], ['wrapped', WRAPPED]]) {
      assert.strictEqual(typing.workingRowShows(screen([...rows, ...under])), true, `${name} working row, rows under it #${k}`);
      assert.strictEqual(typing.workingRowShows([...rows, ...under, ...BOX]), true, `${name} working row as the first row, rows under it #${k}`);
    }
    assert.strictEqual(typing.workingRowShows(screen([FINISHED, ...under])), false, `finished row, rows under it #${k}`);
  }
});

test('2 GUARD: the row as the -e capture gives it, hyperlinks and colour forms included, is seen', () => {
  const C = (n) => `${ESC}[${n}m`;
  const ST = `${ESC}\\`;
  const UNLINK = `${ESC}]8;;${ST}`;
  const rows = {
    'a hyperlink close carried from the row above, before the glyph': [UNLINK + REAL],
    'the row inside a hyperlink, ST form': [`${ESC}]8;id=1;file:///tmp/x${ST}` + REAL + UNLINK],
    'the row inside a hyperlink, BEL form': [`${ESC}]8;;file:///tmp/x${BEL}` + REAL + `${ESC}]8;;${BEL}`],
    'colour in colon form and an underline style': [`${C('38:5:174')}✽${C(39)} ${C('4:3')}${C('38:2::255:153:51')}Photosynthesizing${C(24)}…${C(39)} ${C('38;5;246')}(3m 52s · ↓ 9.1k tokens)${C(39)}`],
    'a colour per character, the ellipsis in its own run': [`${C('38;5;174')}✽${C(39)} ` + [...'Photosynthesizing…'].map((c, i) => C(`38;2;${200 + i};150;100`) + c).join('') + C(39)],
    'wrapped, a hyperlink close and colour at the next row start': [
      `${C('38;5;174')}✶${C(39)} ${C('38;5;180')}Running the full appd test${C(39)}`,
      `${UNLINK}${C(39)}  ${C('38;5;180')}suite in batches of ten…${C(39)} ${C('38;5;246')}(12m 4s)${C(39)}`,
    ],
  };
  for (const [name, r] of Object.entries(rows)) {
    assert.strictEqual(typing.workingRowShows(screen(r)), true, name);
    assert.strictEqual(typing.workingRowShows(screen([...r, '', ...TASKS, ''])), true, `${name}, a task list under it`);
  }
  const done = UNLINK + `${C('38;5;246')}✻${C(39)} ${C('38;5;246')}Worked for 6s${C(39)}`;
  assert.strictEqual(typing.workingRowShows(screen([done, TIP])), false, 'a finished row in the same escapes');
});

test('3 FINDING: a split verb whose next row starts with ❯ ● ─ │ ⏵ under the verb is cut by the stop rules and missed', () => {
  const cases = [
    ['✶ Matching the restart quit\'s', '  ❯ caret row under its rule… (3m 52s · ↓ 9.1k tokens)'],
    ['✢ Reading each', '  ● message bullet row… (1m 4s · ↓ 2.0k tokens)'],
    ['✻ Drawing the', '  ─── rule under the box… (12s · esc to interrupt)'],
    ['✽ Checking the', '  │ box edge rows… (40s · ↑ 1.2k tokens)'],
    ['✳ Parsing the', '  ⏵⏵ mode hint row… (8s · esc to interrupt)'],
  ];
  const missed = cases.filter((rows) => typing.workingRowShows(screen([...rows, TIP, ''])) !== true).map((rows) => rows.join(' / '));
  assert.deepStrictEqual(missed, [], 'working rows missed: the /exit Enter would go while Claude Code runs a turn');
});
