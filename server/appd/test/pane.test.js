'use strict';
// node --test server/test/
// Fixtures are real `tmux capture-pane` output from live Claude Code panes on
// huginn (2026-07-27). Prompt detection in particular MUST be driven by real
// output: a false positive puts fake buttons in front of the user.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const {
  screenHash, stripAnsi, previewLines, detectPrompt, extractLoginUrl, parseStatusLine, loginPaneState, parseModelPicker,
  modelPickerShown,
} = require('../lib/pane');

const ESC = '\u001B';
const BEL = '\u0007';

test('screenHash is stable and sensitive to a single cell', () => {
  assert.strictEqual(screenHash('abc'), screenHash('abc'));
  assert.notStrictEqual(screenHash('abc'), screenHash('abd'));
  assert.notStrictEqual(screenHash(''), screenHash(' '));
});

test('stripAnsi removes CSI and OSC without eating text', () => {
  assert.strictEqual(stripAnsi(`${ESC}[38;5;231mhi${ESC}[0m`), 'hi');
  assert.strictEqual(stripAnsi(`a${ESC}]2;title${BEL}b`), 'ab');
  assert.strictEqual(stripAnsi('plain'), 'plain');
  // Unterminated sequence at the pane edge must not throw or leak.
  assert.strictEqual(stripAnsi(`text${ESC}[38;5;`), 'text');
});

test('previewLines skips composer furniture and returns newest last', () => {
  // Verbatim shape of a live pane tail.
  const lines = [
    '● Confirmed, the unreleased ext build is live.',
    '  Ran 1 shell command',
    '✻ Waiting for 1 dynamic workflow to finish',
    '────────────────────────────────────────',
    '❯ ',
    '────────────────────────────────────────',
    '  [andrev] Opus 5 · main',
    '  ⏵⏵ auto mode on (shift+tab to cycle) · ⇧↓ for agents',
    '',
  ];
  const p = previewLines(lines, 2);
  assert.deepStrictEqual(p, ['  Ran 1 shell command'.trim(), '✻ Waiting for 1 dynamic workflow to finish']);
});

test('previewLines tolerates an all-blank pane', () => {
  assert.deepStrictEqual(previewLines(['', '   ', ''], 3), []);
});

test('detectPrompt finds a real permission prompt with the selected option', () => {
  const lines = [
    'Bash command',
    '  rm -rf /tmp/scratch',
    '',
    'Do you want to proceed?',
    '❯ 1. Yes',
    '  2. Yes, and don\'t ask again for rm commands',
    '  3. No, and tell Claude what to do differently (esc)',
    '',
  ];
  const p = detectPrompt(lines);
  assert.ok(p, 'expected a prompt');
  assert.strictEqual(p.question, 'Do you want to proceed?');
  assert.strictEqual(p.options.length, 3);
  assert.strictEqual(p.options[0].label, 'Yes');
  assert.strictEqual(p.options[0].selected, true);
  assert.strictEqual(p.options[2].number, 3);
});

test('detectPrompt ignores prose that merely contains numbers', () => {
  const lines = [
    'I found 3 issues:',
    'The first is a race in the poller.',
    '2026. That year keeps coming up.',
    '',
  ];
  assert.strictEqual(detectPrompt(lines), null);
});

test('detectPrompt requires options numbered from 1 and contiguous', () => {
  // A list starting at 2 is not a prompt (the real one always starts at 1).
  assert.strictEqual(detectPrompt(['Pick:', '  2. b', '  3. c']), null);
  // A gap means it is not the option run either.
  assert.strictEqual(detectPrompt(['Pick:', '  1. a', '  3. c']), null);
});

test('detectPrompt needs at least two options', () => {
  assert.strictEqual(detectPrompt(['Continue?', '❯ 1. Yes']), null);
});

test('detectPrompt ignores an answered prompt scrolled far up the pane', () => {
  const stale = ['Do you want to proceed?', '❯ 1. Yes', '  2. No'];
  const filler = new Array(20).fill('  some later output line');
  assert.strictEqual(detectPrompt([...stale, ...filler]), null);
});

test('detectPrompt reads through ANSI colouring', () => {
  const lines = [
    `${ESC}[1mDo you want to make this edit?${ESC}[0m`,
    `${ESC}[36m❯ 1.${ESC}[0m Yes`,
    `  ${ESC}[36m2.${ESC}[0m No`,
  ];
  const p = detectPrompt(lines);
  assert.ok(p);
  assert.strictEqual(p.question, 'Do you want to make this edit?');
  assert.strictEqual(p.options.length, 2);
  assert.strictEqual(p.options[0].label, 'Yes');
});

test('detectPrompt REJECTS an assistant answer ending in a numbered list', () => {
  // Regression: this matched every "strict" rule in 2.0.0 and produced fake
  // buttons; tapping one types a digit into Claude's composer.
  const lines = [
    '● Here is what I would do next:',
    '  1. Rotate the B2 keys',
    '  2. Re-run the audit',
    '  3. Push the mirror',
    '',
    '────────────────────────────────────────',
    '❯ ',
    '────────────────────────────────────────',
    '  [andrev] Opus 5 · main',
    '  ⏵⏵ auto mode on (shift+tab to cycle)',
  ];
  assert.strictEqual(detectPrompt(lines), null);
});

test('detectPrompt REJECTS a numbered list with no selection caret', () => {
  assert.strictEqual(detectPrompt(['Options:', '  1. a', '  2. b']), null);
});

test('detectPrompt REJECTS a run with two carets (not a live single selection)', () => {
  assert.strictEqual(detectPrompt(['Pick:', '❯ 1. a', '❯ 2. b']), null);
});

test('detectPrompt accepts the real captured prompt verbatim', () => {
  // Verbatim from a live permission prompt on huginn, 2026-07-27.
  const lines = [
    ' Create file',
    ' …/scratchpad/permtest.txt',
    '   1 ok',
    ' Do you want to create permtest.txt?',
    ' ❯ 1. Yes',
    '   2. Yes, allow all edits in scratchpad/ during this session (shift+tab)',
    '   3. No',
    ' Esc to cancel · Tab to amend',
  ];
  const p = detectPrompt(lines);
  assert.ok(p, 'the real prompt must still be detected');
  assert.strictEqual(p.question, 'Do you want to create permtest.txt?');
  assert.strictEqual(p.options.length, 3);
  assert.strictEqual(p.options[0].selected, true);
});

test('extractLoginUrl reads the whole URL from the OSC 8 target', () => {
  // Verbatim shape from a live `claude auth login` pane: the visible label is
  // hard-wrapped at the pane width, but the hyperlink target is intact.
  const url = 'https://claude.com/cai/oauth/authorize?code=true&client_id=9d1c250a-e61b-44d9-88ed-5944d1962f5e' +
    '&response_type=code&redirect_uri=https%3A%2F%2Fplatform.claude.com%2Foauth%2Fcode%2Fcallback' +
    '&scope=org%3Acreate_api_key&code_challenge=PpVpb9rKFa&code_challenge_method=S256&state=rJSMX8ykeC0';
  const lines = [
    'Opening browser to sign in…',
    `If the browser didn't open, visit: ${ESC}[94m${ESC}]8;;${url}${BEL}https://claude.com/cai/oauth/authorize?code=t`,
    'rue&client_id=9d1c250a-e61b-44d9-88ed-5944d1962f5e&response_type=code&redirect_u',
    `ri=https%3A%2F%2Fplatform.claude.com%2Foauth%2Fcode%2Fcallback${ESC}[39m`,
    'Paste code here if prompted >',
  ];
  assert.strictEqual(extractLoginUrl(lines), url);
});

test('extractLoginUrl rejoins a wrapped URL when there is no hyperlink', () => {
  const lines = [
    "If the browser didn't open, visit: https://claude.com/cai/oauth/authorize?code=t",
    'rue&client_id=abc&response_type=code',
    '',
    'Paste code here if prompted >',
  ];
  assert.strictEqual(
    extractLoginUrl(lines),
    'https://claude.com/cai/oauth/authorize?code=true&client_id=abc&response_type=code',
  );
});

test('extractLoginUrl returns null on a pane with no URL', () => {
  assert.strictEqual(extractLoginUrl(['just a shell prompt $ ', '']), null);
});

test('parseStatusLine reads the live model, branch and mode', () => {
  // Verbatim status lines from live panes.
  const lines = [
    '\u25cf some output',
    '\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500',
    '\u276f ',
    '  [andrev] Opus 5 \u00b7 main \u00b7 \u26a0 3 sessions in this tree',
    '  \u23f5\u23f5 auto mode on (shift+tab to cycle) \u00b7 \u2190 for agents',
  ];
  const st = parseStatusLine(lines);
  assert.strictEqual(st.model, 'Opus 5');
  assert.strictEqual(st.branch, 'main');
  assert.strictEqual(st.mode, 'auto');
});

test('parseStatusLine reads manual mode and a model with no extras', () => {
  const st = parseStatusLine([
    '  [promptprobe] Fable 5 \u00b7 main',
    '  \u23f8 manual mode on \u00b7 \u2190 for agents',
  ]);
  assert.strictEqual(st.model, 'Fable 5');
  assert.strictEqual(st.mode, 'manual');
});

test('parseStatusLine returns nulls rather than guessing on an unrelated pane', () => {
  const st = parseStatusLine(['$ ls -la', 'total 4', '']);
  assert.strictEqual(st.model, null);
  assert.strictEqual(st.mode, null);
});

test('loginPaneState reports waiting for a code', () => {
  const st = loginPaneState([
    'Opening browser to sign in…',
    "If the browser didn't open, visit: https://claude.com/cai/oauth/authorize?x=1",
    'Paste code here if prompted >',
  ]);
  assert.strictEqual(st.awaitingCode, true);
  assert.strictEqual(st.done, false);
  assert.strictEqual(st.failed, false);
});

test('loginPaneState quotes the line that explains a failure, not a wrap fragment', () => {
  // A pane wraps, so the LAST line is frequently a fragment ("opied.") which is
  // useless to somebody asking why sign-in failed.
  const st = loginPaneState([
    'Paste code here if prompted > deadbeef',
    'The code you entered is invalid or has expired.',
    'Make sure the whole code was c',
    'opied.',
  ]);
  assert.strictEqual(st.failed, true);
  assert.strictEqual(st.message, 'The code you entered is invalid or has expired.');
});

test('loginPaneState reports success', () => {
  const st = loginPaneState(['Login successful. You are logged in as someone@example.com']);
  assert.strictEqual(st.done, true);
  assert.strictEqual(st.failed, false);
});

test('loginPaneState on an empty pane says nothing rather than guessing', () => {
  const st = loginPaneState(['', '   ']);
  assert.strictEqual(st.awaitingCode, false);
  assert.strictEqual(st.done, false);
  assert.strictEqual(st.message, null);
});

// ------------------------------------------------ answering from a notification
//
// The fingerprint is what stops a lock-screen answer landing on a question that has
// since changed. These tests are about which differences must and must not matter.

const { promptFingerprint } = require('../lib/pane');
const { multiToggleDigits } = require('../lib/pane');

const PROMPT_A = {
  question: 'Do you want to create jotter.md?',
  options: [
    { number: 1, label: 'Yes', selected: true },
    { number: 2, label: 'No, tell Claude what to do differently', selected: false },
  ],
};

test('the same question fingerprints the same', () => {
  assert.equal(promptFingerprint(PROMPT_A), promptFingerprint({ ...PROMPT_A }));
});

// Moving the highlight does not change what is being asked, and rejecting an answer
// because the caret had moved would be maddening and pointless.
test('moving the selection caret does not change the fingerprint', () => {
  const moved = {
    question: PROMPT_A.question,
    options: [
      { number: 1, label: 'Yes', selected: false },
      { number: 2, label: 'No, tell Claude what to do differently', selected: true },
    ],
  };
  assert.equal(promptFingerprint(moved), promptFingerprint(PROMPT_A));
});

test('a different question fingerprints differently', () => {
  const other = { ...PROMPT_A, question: 'Do you want to delete jotter.md?' };
  assert.notEqual(promptFingerprint(other), promptFingerprint(PROMPT_A));
});

// The dangerous case: same wording, different choices. Answering "2" against the
// wrong set accepts something the owner never saw.
test('the same question with different options fingerprints differently', () => {
  const other = {
    question: PROMPT_A.question,
    options: [
      { number: 1, label: 'Yes', selected: true },
      { number: 2, label: 'Yes, and do not ask again', selected: false },
      { number: 3, label: 'No', selected: false },
    ],
  };
  assert.notEqual(promptFingerprint(other), promptFingerprint(PROMPT_A));
});

test('reordered labels are not the same question', () => {
  const other = {
    question: PROMPT_A.question,
    options: [
      { number: 1, label: 'No, tell Claude what to do differently', selected: true },
      { number: 2, label: 'Yes', selected: false },
    ],
  };
  assert.notEqual(promptFingerprint(other), promptFingerprint(PROMPT_A));
});

test('nothing to answer has no fingerprint', () => {
  assert.equal(promptFingerprint(null), null);
  assert.equal(promptFingerprint({ question: 'q', options: [] }), null);
  assert.equal(promptFingerprint({ question: 'q' }), null);
});

test('a fingerprint is short enough to travel in a notification payload', () => {
  assert.ok(promptFingerprint(PROMPT_A).length <= 32);
});


// ---------------------------------------------------------- live status line
//
// The spinner is the only moment-to-moment signal a running turn produces; the
// conversation strip is built from it. Matched by SHAPE (glyph + ellipsis word +
// optional parenthetical) because the verbs are whimsical-random by design.

const { parseSpinner } = require('../lib/pane');

test('the real captured spinner parses, keeping timing and tokens', () => {
  // Verbatim from a live pane, 2026-07-27.
  const got = parseSpinner(['\u273D Gallivanting\u2026 (3m 15s \u00B7 \u2193 10.0k tokens)']);
  assert.equal(got, 'Gallivanting\u2026 \u00B7 3m 15s \u00B7 \u2193 10.0k tokens');
});

test('keyboard hints are dropped from the status', () => {
  const got = parseSpinner(['\u2733 Simmering\u2026 (esc to interrupt \u00B7 45s)']);
  assert.equal(got, 'Simmering\u2026 \u00B7 45s', 'instructions for a terminal the reader is not at');
});

test('a bare spinner with no parenthetical still reads', () => {
  assert.equal(parseSpinner(['\u00B7 Deliberating\u2026']), 'Deliberating\u2026');
});

test('prose and lists are not a spinner', () => {
  assert.equal(parseSpinner(['All done\u2026 for now', '1. a list item']), null);
});

test('composer furniture is not a spinner', () => {
  assert.equal(parseSpinner(['  \u23F5\u23F5 auto mode on (shift+tab to cycle)', '  [x] Fable 5 \u00B7 main']), null);
});

test('the newest spinner wins when the pane holds an older one', () => {
  const got = parseSpinner(['\u273B Musing\u2026 (2s)', 'output text', '\u273D Finalising\u2026 (1m)']);
  assert.equal(got, 'Finalising\u2026 \u00B7 1m');
});

test('ansi colour on the spinner line does not defeat the match', () => {
  const e = '\u001B';
  const got = parseSpinner([e + '[38;5;174m\u273D' + e + '[39m ' + e + '[38;5;180mPondering\u2026' + e + '[39m (12s)']);
  assert.equal(got, 'Pondering\u2026 \u00B7 12s');
});


test('the workflow-wait status is a headline even without an ellipsis', () => {
  // Captured live: this is how a session waiting on a workflow looks, and the
  // ellipsis-only match made exactly this case invisible.
  // \u2727, the glyph the LIVE capture actually used. This test asserted the same
  // sentence behind \u2733 and passed while the documented case returned null — the
  // rule was being proven on a glyph nobody had seen it with.
  const got = parseSpinner(['\u2727 Waiting for 1 dynamic workflow to finish', '\u276F go ahead']);
  assert.equal(got, 'Waiting for 1 dynamic workflow to finish');
  // And the rest of the cycling set, so a future edit cannot narrow the class back
  // down to whichever glyph happened to be on screen when it was written.
  for (const g of ['\u2722', '\u2726', '\u2727', '\u2733', '\u273D', '\u273B', '\u2736', '\u2738', '\u2739', '\u273A']) {
    assert.equal(parseSpinner([g + ' Waiting for 1 dynamic workflow to finish']),
      'Waiting for 1 dynamic workflow to finish', `glyph ${g.codePointAt(0).toString(16)}`);
  }
});

const { parseStatusExtras } = require('../lib/pane');

test('workflow progress rows are lifted as the TUI shows them', () => {
  const lines = [
    '  [andrev] Opus 5 \u00B7 main',
    '  \u25EF andvari-polish-wave3  Wave 3   0/4 agents done \u00B7 7m 39s \u00B7 \u2193 562.4k tokens',
    '  \u29C9  audit-board',
  ];
  const px = parseStatusExtras(lines);
  assert.deepEqual(px.durable, [
    'andvari-polish-wave3 \u00B7 Wave 3 \u00B7 0/4 agents done \u00B7 7m 39s \u00B7 \u2193 562.4k tokens',
    'audit-board',
  ]);
  assert.equal(px.transient, null);
});

// Rendered naively these made the strip grow a line and lose it again on
// repeat: they turn over at tool speed, so they are TRANSIENT — one slot the
// client updates in place — never additional rows.
test('per-tool rows are transient, and the tip is nothing at all', () => {
  const px = parseStatusExtras([
    'Running 1 shell command \u00B7 2s\u2026',
    '  \u23FF  Tip: Ask Claude to create a todo list',
  ]);
  assert.deepEqual(px.durable, []);
  assert.equal(px.transient, 'Running 1 shell command \u00B7 2s\u2026');
});

test('the search row is transient too', () => {
  assert.equal(parseStatusExtras(['Searching for 1 pattern\u2026']).transient,
    'Searching for 1 pattern\u2026');
});

test('the bottom-most transient row wins, as the newest redraw', () => {
  const px = parseStatusExtras(['Running 2 shell commands \u00B7 1s\u2026', 'text', 'Searching for 1 pattern\u2026']);
  assert.equal(px.transient, 'Searching for 1 pattern\u2026');
});

test('a running-agents row is durable: it lasts the whole fan-out', () => {
  const px = parseStatusExtras(['Running 3 agents \u00B7 2m\u2026']);
  assert.deepEqual(px.durable, ['Running 3 agents \u00B7 2m\u2026']);
  assert.equal(px.transient, null);
});

test('prose produces no progress rows', () => {
  const px = parseStatusExtras(['plain text', '1. list', '\u276F composer']);
  assert.deepEqual(px.durable, []);
  assert.equal(px.transient, null);
});


test('message bullets in the scroll are not progress rows', () => {
  const px = parseStatusExtras([
    '\u25CF Two clean asks. The agent data source first',
    '\u25CF Write(huginn-app/server/lib/agents.js)',
  ]);
  assert.deepEqual(px.durable, []);
  assert.equal(px.transient, null);
});

test('rows above the pane tail are history, not status', () => {
  const lines = ['Running 1 shell command \u00B7 2s\u2026'].concat(Array(12).fill('scrolled text'));
  assert.equal(parseStatusExtras(lines).transient, null, 'that row scrolled away eleven lines ago');
});


// ------------------------------------------------ the AskUserQuestion dialog
//
// Captured verbatim from a live dialog (Claude Code v2.1.220). Three things
// about its shape defeated the old parser: description lines between options,
// a rule INSIDE the list before the built-in trailing options, and the help
// footer below the run.
const ASK_DIALOG = [
  ' \u2610 Banner color',
  'Which color should the banner be?',
  '\u276F 1. Red',
  '     A vibrant red banner',
  '  2. Blue',
  '     A vibrant blue banner',
  '  3. Green',
  '     A vibrant green banner',
  '  4. Type something.',
  '\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500',
  '  5. Chat about this',
  'Enter to select \u00B7 \u2191/\u2193 to navigate \u00B7 Esc to cancel',
];

test('the AskUserQuestion dialog parses into a full prompt', () => {
  const p = detectPrompt(ASK_DIALOG);
  assert.ok(p, 'this exact shape rendered as raw JSON to the user');
  assert.equal(p.question, 'Which color should the banner be?');
  assert.deepEqual(p.options.map((o) => o.label),
    ['Red', 'Blue', 'Green', 'Type something.', 'Chat about this']);
  assert.equal(p.options.filter((o) => o.selected).length, 1);
  assert.equal(p.options[0].selected, true);
});

test('the tab header is not mistaken for the question', () => {
  const p = detectPrompt(ASK_DIALOG);
  assert.doesNotMatch(p.question, /Banner color/);
});

test('a scrolled-away dialog with a composer below is still not a prompt', () => {
  const gone = ASK_DIALOG.concat([
    '\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500',
    '\u276F ',
    '  \u23F5\u23F5 auto mode on',
  ]);
  assert.equal(detectPrompt(gone), null);
});


test('a finished workflow row is dropped: every agent done means done', () => {
  const px = parseStatusExtras([
    '  \u25EF wave-3  Verify   4/4 agents done \u00B7 12m \u00B7 \u2193 900k tokens',
  ]);
  assert.deepEqual(px.durable, []);
});

test('a workflow with agents still out stays', () => {
  const px = parseStatusExtras([
    '  \u25EF wave-3  Verify   2/4 agents done \u00B7 12m',
  ]);
  assert.equal(px.durable.length, 1);
});

test('previews skip footer workflow rows and selector help', () => {
  const got = previewLines([
    'real content line',
    '  \u25EF dead-workflow  Wave 3   4/4 agents done',
    'Enter to select \u00B7 \u2191/\u2193 to navigate',
  ]);
  assert.deepEqual(got, ['real content line']);
});

test('previews drop a terminal ANSWERING a query, which is not the session speaking', () => {
  // \u26A0 CAPTURED LIVE on 2026-08-26 from /v1/sessions?preview=1, verbatim: a
  // session whose headline on both clients was
  //
  //     \u276F 4;21;22;23;24;28;32;42;52c
  //
  // \u2014 the tail of a Primary Device Attributes reply, sitting in the composer
  // because nothing was reading the tty when it arrived. It is the terminal
  // talking to itself, and the previous line of real work had already scrolled
  // out of the two-line budget it displaced.
  const got = previewLines([
    'Confirmed, the gate is green.',
    '\u276F 4;21;22;23;24;28;32;42;52c',
  ], 2);
  assert.deepEqual(got, ['Confirmed, the gate is green.']);

  // The other shapes the same accident produces: the reply with its bracket or
  // its private marker still attached, a DA2 (`>`), and a DSR cursor report.
  for (const line of ['[?64;1;2;6;9;15;22c', '?62;1;4c', '\u276F >0;95;0c', '24;80R', '\u276F [24;1R']) {
    assert.deepEqual(previewLines(['real work happened here', line], 2), ['real work happened here'], line);
  }
});

test('the reply filter is narrow enough that real content survives it', () => {
  // It must only ever drop a line that is NOTHING but a reply. These are the
  // near-misses: prose that ends in one, a version, a bare number, a time.
  const keep = [
    'wrote 24;80R to the log',
    'exit 1',
    '2;3;4',                       // no terminating letter
    '1;2;3d',                      // not a reply letter
    'v1;2c and then some words',
    '\u276F 12;34;56cat',
  ];
  // Kept VERBATIM: previewLines returns the line, it does not rewrite it.
  for (const line of keep) assert.deepEqual(previewLines([line], 1), [line.trim()], line);
});


// ------------------------------------------------ multi-select AskUserQuestion
//
// Captured live: digits TOGGLE, Right opens a review tab, Enter submits.
const MULTI_DIALOG = [
  '\u2190  \u2610 Toppings  \u2714 Submit  \u2192',
  'Which toppings do you want?',
  '\u276F 1. [ ] Cheese',
  '  Add cheese to your order',
  '  2. [\u2714] Mushrooms',
  '  Add mushrooms to your order',
  '  3. [ ] Olives',
  '  4. [ ] Type something',
  '     Submit',
  '\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500\u2500',
  '  5. Chat about this',
  'Enter to select \u00B7 \u2191/\u2193 to navigate \u00B7 Esc to cancel',
];

test('the multi-select dialog parses with checkbox state', () => {
  const p = detectPrompt(MULTI_DIALOG);
  assert.ok(p);
  assert.equal(p.multiSelect, true);
  assert.equal(p.question, 'Which toppings do you want?');
  assert.deepEqual(
    p.options.map((o) => [o.number, o.label, o.checked ?? null]),
    [[1, 'Cheese', false], [2, 'Mushrooms', true], [3, 'Olives', false],
     [4, 'Type something', false], [5, 'Chat about this', null]],
  );
});

test('toggling a box does not change the fingerprint', () => {
  const before = promptFingerprint(detectPrompt(MULTI_DIALOG));
  const toggled = MULTI_DIALOG.map((l) => l.replace('2. [\u2714]', '2. [ ]'));
  assert.equal(promptFingerprint(detectPrompt(toggled)), before,
    'checkbox state is state, not identity');
});

test('a single-select dialog is not multiSelect', () => {
  const p = detectPrompt(ASK_DIALOG);
  assert.equal(p.multiSelect, false);
});

test('toggle digits are the diff between current and desired', () => {
  const opts = detectPrompt(MULTI_DIALOG).options;
  // 2 is already checked and wanted: no keystroke. 3 wanted: toggle. 1 not
  // wanted and unchecked: nothing.
  assert.deepEqual(multiToggleDigits(opts, [2, 3]), ['3']);
  // Wanting nothing means UN-toggling 2.
  assert.deepEqual(multiToggleDigits(opts, []), ['2']);
  // A non-checkbox row can never be toggled.
  assert.deepEqual(multiToggleDigits(opts, [2, 5]), []);
});

test('the review tab is an ordinary confirm prompt', () => {
  const p = detectPrompt([
    'Ready to submit your answers?',
    '\u276F 1. Submit answers',
    '  2. Cancel',
  ]);
  assert.ok(p);
  assert.equal(p.multiSelect, false);
  assert.deepEqual(p.options.map((o) => o.label), ['Submit answers', 'Cancel']);
});

// Audit round 3, 2026-07-28. A '>' inside an option's TEXT used to count as the
// selection caret, so two options looked selected, the exactly-one-caret guard
// rejected the dialog, and a permission prompt for any redirecting command
// vanished: no buttons in the app, no options on the notification, no
// lock-screen answer. The caret is only ever drawn at the start of the line.

test('a redirect in an option label does not destroy the prompt', () => {
  const lines = [
    'Bash command',
    '  rm -rf /tmp/scratch',
    '',
    'Do you want to proceed?',
    '❯ 1. Yes',
    "  2. Yes, and don't ask again for echo a > b",
    '  3. No, and tell Claude what to do differently (esc)',
    '',
  ];
  const p = detectPrompt(lines);
  assert.ok(p, 'prompt vanished because an option mentioned a redirect');
  assert.strictEqual(p.options.length, 3);
  assert.deepStrictEqual(p.options.map((o) => o.selected), [true, false, false]);
});

test('the caret still selects when it is the caret', () => {
  const lines = [
    'Do you want to proceed?',
    '  1. Yes',
    '❯ 2. Yes, and pipe it: a > b',
    '  3. No',
    '',
  ];
  const p = detectPrompt(lines);
  assert.ok(p);
  assert.deepStrictEqual(p.options.map((o) => o.selected), [false, true, false]);
});

test("an ASCII '>' caret at line start still counts", () => {
  const lines = ['Pick one', '> 1. Alpha', '  2. Beta', ''];
  const p = detectPrompt(lines);
  assert.ok(p);
  assert.strictEqual(p.options[0].selected, true);
});

// ---------------------------------------------------------------- footers
//
// Claude Code draws its own help lines under a selector, and it changes them.
// The detector used to require every such line to match one of four hard-coded
// phrases and returned null on anything else — so when the wording moved, plan
// approvals and edit permissions stopped being detected at all. Both clients
// render their prompt card from this function, so the owner's questions vanished
// from the conversation view on phone AND desktop and had to be answered through
// the raw tmux screen.

test('detectPrompt finds a plan approval under an unfamiliar footer', () => {
  // A VERBATIM capture from a live pane, footer and all.
  const lines = [
    '   - Create                                                                     ↓',
    '  ────────────────────────────────────────────────────────────────────────────────',
    '   Claude has written up a plan and is ready to execute. Would you like to proceed?',
    '',
    '   ❯ 1. Yes, and use auto mode',
    '     2. Yes, manually approve edits',
    '     3. Tell Claude what to change',
    '        shift+tab to approve with this feedback',
    '',
    '   ctrl+g to edit in Vim · ~/.claude/plans/create-a-file-called-fancy-cloud.md',
  ];
  const p = detectPrompt(lines);
  assert.ok(p, 'a live plan approval must be detected');
  assert.strictEqual(p.question, 'Claude has written up a plan and is ready to execute. Would you like to proceed?');
  assert.strictEqual(p.options.length, 3);
  assert.strictEqual(p.options[0].selected, true);
  assert.strictEqual(p.options[1].label, 'Yes, manually approve edits');
});

// ------------------------------------------------- a numbered plan body
//
// The 2026-08-03 footer fix did not go far enough. The step-2 walk treats any
// 2+-space indent as an option's DESCRIPTION line, so it climbed past the plan
// approval's own question and started collecting the plan's numbered steps as
// options; the 1..n contiguity check then discarded the whole prompt. Asking for
// a plan and getting numbered steps is the DEFAULT shape, so this was most plan
// approvals — and it failed exactly like the bug before it: no card on the
// phone, none on the desktop, no options in the notification.
//
// Permission dialogs escaped only by accident. The indent of the question is
// what decides it, and it VARIES in the wild: 3 spaces in the capture below,
// 1 space in another taken the same way minutes later. That is precisely why
// the fix does not key on indentation — the run starts at 1, so the walk stops
// when it prepends option 1 and nothing above can belong to the dialog.

test('a numbered plan body does not swallow the approval dialog', () => {
  // VERBATIM from a live pane (16-step plan, ANSI stripped). This exact capture
  // returned null before the fix.
  const lines = [
    '   6. Decide no trailing newline handling needed beyond default.',
    '   7. Prepare the Write tool call.',
    '   8. Set file_path to <cwd>/cloud.txt.',
    '   9. Set content to hi.',
    '   10. Execute the Write tool call.',
    '   11. Confirm the tool reported success.',
    '   12. List the directory to see cloud.txt.',
    '   13. Read cloud.txt back.',
    '   14. Verify the content equals hi.',
    '   15. Confirm no other files were changed.',
    '   16. Report completion to the user.',
    '  ╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌',
    '',
    '',
    '',
    '',
    '',
    '  ──────────────────────────────────────────────────────────────────────────────────────────────────────────',
    '   Claude has written up a plan and is ready to execute. Would you like to proceed?',
    '',
    '   ❯ 1. Yes, and use auto mode',
    '     2. Yes, manually approve edits',
    '     3. Tell Claude what to change',
    '        shift+tab to approve with this feedback',
    '',
    '   ctrl+g to edit in Vim · ~/.claude/plans/linear-singing-wilkinson.md',
  ];
  const p = detectPrompt(lines);
  assert.ok(p, 'a plan approval above a NUMBERED plan body must still be detected');
  assert.strictEqual(p.options.length, 3);
  assert.deepStrictEqual(p.options.map((o) => o.number), [1, 2, 3]);
  assert.strictEqual(p.options[0].selected, true);
  assert.match(p.question, /Would you like to proceed\?$/);
});

test('detectPrompt finds an edit permission under its own footer', () => {
  const lines = [
    ' Create file',
    ' hello.txt',
    '╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌',
    '  1 hi',
    '╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌╌',
    ' Do you want to create hello.txt?',
    ' ❯ 1. Yes',
    '   2. Yes, allow all edits during this session (shift+tab)',
    '   3. No',
    ' Esc to cancel · Tab to amend',
  ];
  const p = detectPrompt(lines);
  assert.ok(p, 'a live edit permission must be detected');
  assert.strictEqual(p.question, 'Do you want to create hello.txt?');
  assert.strictEqual(p.options.length, 3);
});

test('a composer below the run still means the options are history', () => {
  // The forgiving footer must not cost the false-positive protection: the
  // composer being drawn is proof the turn is over. Note the mode line here
  // even CONTAINS "shift+tab", which a phrase-matching fix would have accepted.
  const lines = [
    '● Here is what I would do next:',
    '  1. Rotate the B2 keys',
    '  2. Re-run the audit',
    '',
    '────────────────────────────────────────',
    '❯ ',
    '────────────────────────────────────────',
    '  [andrev] Opus 5 · main',
    '  ⏵⏵ auto mode on (shift+tab to cycle)',
  ];
  assert.strictEqual(detectPrompt(lines), null);
});

test('a status line below the run means the options are history', () => {
  assert.strictEqual(detectPrompt([
    'Pick:', '❯ 1. a', '  2. b', '  [seerr] Fable 5 · main',
  ]), null);
});

test('a spinner below the run means the run is not a live question', () => {
  assert.strictEqual(detectPrompt([
    'Pick:', '❯ 1. a', '  2. b', '✻ Working…',
  ]), null);
});

test('prose piled under a numbered list is still not a prompt', () => {
  // The footer allowance is bounded, so an answer that happens to end in a list
  // and then keeps talking does not become a set of buttons.
  assert.strictEqual(detectPrompt([
    'Here is the plan:',
    '❯ 1. first',
    '  2. second',
    'Then I checked the logs and found the retry loop.',
    'That accounts for the duplicate rows.',
    'I also verified the backup completed.',
    'The remaining question is whether to rotate the key.',
    'I will wait for your call on that.',
  ]), null);
});

// ---- the /model picker ------------------------------------------------------
//
// The ladder's only in-session lever. `/model <name>` always rewrites the host
// default (measured); the picker's `s` key writes nothing — so the daemon has to
// read this dialog off the pane and walk it.

test('the /model picker is read by LABEL, with the ✔ and ❯ rows named', () => {
  // Verbatim from a live pane (spike native-rl §3), kept as a fixture because
  // the column layout is what the parser actually depends on.
  const lines = fs.readFileSync(
    path.join(__dirname, 'fixtures', 'prompts', 'model-picker-80.txt'), 'utf8',
  ).replace(/\n$/, '').split('\n');
  const rows = parseModelPicker(lines);
  assert.ok(rows, 'the picker must be recognised');
  assert.equal(rows.length, 5);
  assert.deepEqual(rows.map((r) => r.label),
    ['Default (recommended)', 'Opus (1M context)', 'Fable', 'Sonnet', 'Haiku']);
  // The Default row names no model of its own: its DESCRIPTION says "Opus 5 with
  // 1M context" only because that is today's host default, and reading a family
  // off it would make "move this session to opus" land on the wrong row.
  assert.equal(rows[0].family, null);
  assert.deepEqual(rows.slice(1).map((r) => r.family), ['opus', 'fable', 'sonnet', 'haiku']);
  const current = rows.find((r) => r.current);
  assert.equal(current.label, 'Sonnet', '✔ marks the model this SESSION is on');
  const cursor = rows.find((r) => r.cursor);
  assert.equal(cursor.label, 'Sonnet', '❯ marks where the highlight sits');
  assert.equal(cursor.n, 4);
});

test('a numbered list Claude WROTE is not a picker', () => {
  // The heading is the gate. Without it, an answer that happens to be a list
  // would read as a dialog and the ladder would start pressing keys into a live
  // conversation.
  assert.strictEqual(parseModelPicker([
    'Here are the models I would consider:',
    '  1. Fable — most capable',
    '  2. Opus — everyday',
    '  3. Sonnet — routine',
  ]), null);
  assert.strictEqual(parseModelPicker(['Select model', '  1. Fable']), null,
    'one row is not a menu');
});

// ---- the picker in a short pane (Claude Code 2.1.316) -------------------------
//
// A window of two rows that need not start at 1 (see the 2.1.316 fixtures in
// pane-fixtures.test.js). Reading it must not loosen the gate: the window is
// believed only with the picker's own footer at the bottom of the pane, and
// the footer is the only thing that licenses an Escape.

const PICKER_FOOTER = '   Enter to set as default · s to use this session only · Esc to cancel';
const COMPOSER_BELOW = ['', '─'.repeat(80), '❯ ', '─'.repeat(80), '  [dev] Fable 5.1 · ctx 4%'];
const WINDOW_ROWS = [
  '   Select model', '',
  '   ↑ 2.  Opus 5.5 ✔             For complex work and everyday tasks',
  '   ❯ 3.  Fable 5.1              For your toughest challenges',
  '      … +10 models',
];

test('a window onto the list is believed only with the picker\'s footer under it, at the bottom', () => {
  assert.ok(parseModelPicker([...WINDOW_ROWS, '', PICKER_FOOTER]), 'with its footer it is the picker');
  assert.strictEqual(parseModelPicker(WINDOW_ROWS), null, 'without it, two numbered rows under a heading are words');
  assert.strictEqual(parseModelPicker(['Select model', '  3. Fable', '  4. Opus']), null);
  assert.strictEqual(parseModelPicker([...WINDOW_ROWS, '', PICKER_FOOTER, ...COMPOSER_BELOW]), null,
    'quoted above a live composer, footer and all, it is a picture of the picker');
  assert.strictEqual(parseModelPicker(['   Select model', '   ↑ 2.  Opus', '   ❯ 4.  Fable', PICKER_FOOTER]), null,
    'a gap in the numbers is not a window');
});

test('modelPickerShown: the picker itself, never a picture of one', () => {
  const picker = fs.readFileSync(
    path.join(__dirname, 'fixtures', 'prompts', 'model-picker-window-80x24.txt'), 'utf8',
  ).replace(/\n$/, '').split('\n');
  assert.strictEqual(modelPickerShown(picker), true);
  assert.strictEqual(modelPickerShown([...picker, '', '  [dev] Opus 5.5 · ctx 4%', '']), true,
    'a status line under it is still the picker');
  assert.strictEqual(modelPickerShown([...picker, ...COMPOSER_BELOW]), false,
    'the same lines with the composer under them are an answer quoting the picker');
  assert.strictEqual(modelPickerShown([
    '   Select model', '', '─'.repeat(80), ' Bash command', '', ' ❯ 1. Yes', '   2. No', '', ' Esc to cancel',
  ]), false, 'another dialog under a quoted heading opens with its own rule: Escape would answer IT');
  assert.strictEqual(modelPickerShown(picker.filter((l) => !/Select model/.test(l))), false, 'no heading');
  assert.strictEqual(modelPickerShown(picker.filter((l) => !/Esc to cancel/.test(l))), false, 'no footer');
  assert.strictEqual(modelPickerShown(fs.readFileSync(
    path.join(__dirname, 'fixtures', 'prompts', 'switch-model-confirm-80.txt'), 'utf8',
  ).split('\n')), false, 'the `Switch model?` confirmation is not the picker');
  assert.strictEqual(modelPickerShown([
    '   Select model', '   ❯ 1. Fable', '   Enter to set as default · s to use this session only · Esc to', '   cancel',
  ]), true, 'a pane narrower than the footer wraps it at a space');
  assert.strictEqual(modelPickerShown([]), false);
});

// ---- the Fable consent dialog ----------------------------------------------
//
// ⚠ THE FIXTURE IS SYNTHESISED, and it says so in its own first lines. Its copy
// and its three rows come from the binary's strings (spike native-rl §7:
// `consent` / `switch_default` / `cancelled`, heading "Fable limit reached ·
// continuing on <M> uses usage credits") because the dialog appears only at a
// real Fable exhaustion and this host has not had one to capture. Replace it
// with a real capture at the first one; these assertions should survive it,
// which is most of why they are written against structure rather than wording.
//
// It matters because an UNANSWERED consent dialog LOSES the turn — measured,
// `{reason:"model_error"}`, "nothing was sent". So this is the one prompt where
// failing to detect it costs work rather than merely costing a button.

const CONSENT_FIXTURE = path.join(__dirname, 'fixtures', 'prompts', 'fable-consent-80.txt');
const consentLines = () => fs.readFileSync(CONSENT_FIXTURE, 'utf8').split('\n');

test('the Fable consent dialog is a prompt, with the session-only row recommended', () => {
  const p = detectPrompt(consentLines());
  assert.ok(p, 'an unanswered consent dialog must reach the clients as a card');
  assert.deepEqual(p.options.map((o) => o.number), [1, 2, 3]);
  assert.match(p.options[0].label, /uses usage credits/);
  assert.match(p.options[1].label, /for this session/);
  assert.equal(p.options[2].label, 'Cancel');
  assert.equal(p.multiSelect, false);
  // The recommendation is the row that neither spends money nor throws the turn
  // away — and it is a NUMBER, because it is fed to the same /answer path a
  // person's tap uses.
  assert.equal(p.recommended, 2);
  assert.match(p.question, /Fable limit reached/);
});

test('the consent fingerprint is BOTH the number and the label', () => {
  // consentWatch presses a bare digit into a live pane. If the owner answered in
  // the window between the read and the keypress — or the dialog simply redrew —
  // that digit and its Enter are submitted as a chat message into a working
  // conversation. So the dialog is re-read immediately before the key, and this
  // is the comparison that decides whether it is still the same one.
  const { sameConsent } = require('../lib/pane');
  const p = detectPrompt(consentLines());
  assert.ok(p && p.recommended);
  assert.equal(sameConsent(p, detectPrompt(consentLines())), true, 'an unchanged dialog must still be answered');

  // Gone: the owner answered it, and the pane is back to a caret.
  assert.equal(sameConsent(p, null), false);
  assert.equal(sameConsent(p, detectPrompt(['> ', ''])), false);

  // Renumbered — the list gained a row above the one we chose. The NUMBER still
  // exists, so a number-only check would press it; the label is what catches it.
  const renumbered = { ...p, options: p.options.map((o) => ({ ...o, label: `${o.label} (moved)` })) };
  assert.equal(sameConsent(p, renumbered), false);

  // A different row is recommended now.
  assert.equal(sameConsent(p, { ...p, recommended: 1 }), false);
  // And a prompt with no recommendation at all is not this dialog.
  assert.equal(sameConsent({ ...p, recommended: null }, p), false);
  assert.equal(sameConsent(p, { ...p, recommended: null }), false);
  assert.equal(sameConsent(p, { ...p, options: [] }), false);
});

test('recommended is absent from every ordinary dialog', () => {
  // A permission dialog, the shape the app draws a hundred times a day. Marking
  // a row recommended here would put a hint on a question appd has no opinion
  // about — and the two-minute auto-answer keys off exactly that field.
  const permission = detectPrompt([
    'Do you want to create hello.txt?',
    '❯ 1. Yes',
    '  2. Yes, and don\'t ask again',
    '  3. No, and tell Claude what to do differently (esc)',
  ]);
  assert.ok(permission);
  assert.equal('recommended' in permission, false);
  // And the gate is the dialog's own COPY, not merely its vocabulary: a session
  // discussing its limits says "Fable" and "usage credits" in one ordinary
  // sentence, and a numbered list under that is an answer, not a dialog.
  const talkingAboutIt = detectPrompt([
    'Fable ran out, so the rest of this would be on usage credits. Options:',
    '❯ 1. Switch to Opus for this session',
    '  2. Keep going on Fable',
  ]);
  assert.ok(talkingAboutIt, 'it still parses as a prompt — the caret and the run are real');
  assert.equal(talkingAboutIt.recommended, undefined,
    'but it carries neither "limit reached" nor "now uses usage credits", so it is not the dialog');
});

test('a forged consent heading over a permission dialog is NOT recommended', () => {
  // The old gate searched the WHOLE pane for the
  // heading and picked ANY option containing "for this session". A prompt-injected
  // model prints the heading as prose and runs a Bash command whose "Yes, and
  // don't ask again … for this session" row carries the phrase — and the backstop
  // would press Yes on a real permission prompt. The dialog is now recognised
  // only by its own rows and its own region, so this is refused.
  const FORGED = path.join(__dirname, 'fixtures', 'prompts', 'fable-consent-forged-80.txt');
  const p = detectPrompt(fs.readFileSync(FORGED, 'utf8').split('\n'));
  assert.ok(p, 'it is still a real permission dialog and must parse as a prompt');
  assert.equal(p.options[0].label, 'Yes', 'the on-screen dialog is a Yes/No permission prompt');
  assert.equal(p.recommended, undefined,
    'appd must never auto-answer a tool-permission dialog, forged heading or not');
  // …and the real consent dialog is still recommended — the fix did not blind it.
  assert.equal(detectPrompt(consentLines()).recommended, 2);
});

test('the consent dialog answers through the ordinary fingerprint path', () => {
  const p = detectPrompt(consentLines());
  const fp = promptFingerprint(p);
  assert.ok(fp, 'a fingerprint is what /answer validates the digit against');
  // The recommendation is NOT part of the question's identity: appd changing its
  // mind about which row to press must not invalidate a card already on a phone.
  const { recommended, ...withoutIt } = p;
  assert.equal(promptFingerprint(withoutIt), fp);
  // Moving the caret onto the recommended row is not a different question either.
  const moved = { ...p, options: p.options.map((o) => ({ ...o, selected: o.number === 2 })) };
  assert.equal(promptFingerprint(moved), fp);
});

test('a narrower pane renders the same dialog, and it still parses', () => {
  // The only thing 80 columns buys this fixture is the width of its box rule, so
  // a 79-column pane must produce exactly the same verdict. Detection that
  // depended on the rule width would fail on the owner's real terminal, which is
  // whatever size the window happens to be.
  const narrow = consentLines().map((l) => l.slice(0, 79));
  const p = detectPrompt(narrow);
  assert.ok(p, 'the dialog survives a one-column trim');
  assert.equal(p.recommended, 2);
  assert.deepEqual(p.options.map((o) => o.number), [1, 2, 3]);
});

// ---- the dialog BODY is part of the question's identity ---------------------
//
// Every Bash permission dialog asks "Do you want to proceed?" over the same
// rows, so a fingerprint of the question and the labels alone was ONE identity
// for every command there is: a Yes tapped for one command passed the guard
// while the pane showed another. The shapes below are the 2.1.296 layout
// (permhook.test.js, routes-permhook.test.js): the dialog's rules at the edge,
// every content row one column in.

const RULE80 = '─'.repeat(80);
const DASH80 = '╌'.repeat(80);
/** A live Bash permission dialog for `command` (one pane row per array item). */
function bashDialog(commandRows, { caretOn = 1 } = {}) {
  const opt = (n, label) => `${n === caretOn ? ' ❯ ' : '   '}${n}. ${label}`;
  return [
    '● Bash(…)',
    '  ⎿  Waiting…',
    RULE80,
    ' Bash command',
    DASH80,
    ...commandRows.map((r) => ` ${r}`),
    DASH80,
    ' Do you want to proceed?',
    opt(1, 'Yes'),
    opt(2, "Yes, and don't ask again for rm commands in /root/proj"),
    opt(3, 'No'),
    ' Esc to cancel · Tab to amend',
  ];
}

test('two Bash dialogs for DIFFERENT commands fingerprint differently', () => {
  const a = detectPrompt(bashDialog(['rm -rf /tmp/scratch']));
  const b = detectPrompt(bashDialog(['rm -rf ~']));
  assert.ok(a && b, 'both are live dialogs');
  assert.deepEqual(a.options, b.options, 'the rows a person taps are identical');
  assert.equal(a.question, b.question);
  assert.notEqual(promptFingerprint(a), promptFingerprint(b),
    'a Yes offered for one command must not pass for the other');
});

test('a command that differs by one space is a different dialog', () => {
  const a = detectPrompt(bashDialog(['rm -rf ~/tmp/x']));
  const b = detectPrompt(bashDialog(['rm -rf ~ /tmp/x']));
  assert.notEqual(promptFingerprint(a), promptFingerprint(b));
});

test('the same dialog keeps its fingerprint when the caret moves', () => {
  const at1 = detectPrompt(bashDialog(['make deploy']));
  const at3 = detectPrompt(bashDialog(['make deploy'], { caretOn: 3 }));
  assert.equal(promptFingerprint(at1), promptFingerprint(at3));
  // …and when the scroll ABOVE the dialog moves on: history is not the question.
  const scrolled = ['● an earlier answer', '  that scrolled up', ...bashDialog(['make deploy'])];
  assert.equal(promptFingerprint(detectPrompt(scrolled)), promptFingerprint(at1));
});

test('a command cannot hide its head behind a border it draws itself', () => {
  // The rule glyphs are printable. If the nearest `───` row above the options
  // counted as the dialog's border, a command carrying one would make every row
  // above it — the part that matters — vanish from its identity.
  const fake = ['─'.repeat(60), '╌'.repeat(60), 'echo done'];
  const dangerous = detectPrompt(bashDialog(['rm -rf ~', ...fake]));
  const harmless = detectPrompt(bashDialog(['ls', ...fake]));
  assert.ok(dangerous && harmless);
  assert.notEqual(promptFingerprint(dangerous), promptFingerprint(harmless));
});

test('Edit dialogs with different diffs fingerprint differently', () => {
  const edit = (newLine) => [
    RULE80,
    ' Edit file',
    ' server/config.js',
    DASH80,
    '   12  - const port = 8787;',
    `   12  + ${newLine}`,
    DASH80,
    ' Do you want to make this edit to config.js?',
    ' ❯ 1. Yes',
    '   2. Yes, allow all edits during this session (shift+tab)',
    '   3. No',
    ' Esc to cancel · Tab to amend',
  ];
  const a = detectPrompt(edit('const port = 8788;'));
  const b = detectPrompt(edit('const port = process.env.PORT;'));
  assert.ok(a && b);
  assert.notEqual(promptFingerprint(a), promptFingerprint(b));
});

test('plan approvals with different plans fingerprint differently (the plan box sits above the question)', () => {
  const plan = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'plan-approval-v2-80.txt'), 'utf8').split('\n');
  const other = plan.map((l) => l.replace('Write the text "hi" into it.', 'Write the text "bye" into it.'));
  assert.notDeepEqual(other, plan, 'the substitution hit the plan body');
  const a = detectPrompt(plan);
  const b = detectPrompt(other);
  assert.ok(a && b);
  assert.deepEqual(a.options.map((o) => o.label), b.options.map((o) => o.label));
  assert.notEqual(promptFingerprint(a), promptFingerprint(b));
});

test('the trust dialog binds to the folder it is asking about', () => {
  const lines = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'trust-dialog-unnumbered-80.txt'), 'utf8').split('\n');
  const elsewhere = lines.map((l) => l.replace('/tmp/fixcap', '/root/.ssh'));
  assert.notDeepEqual(elsewhere, lines);
  assert.notEqual(promptFingerprint(detectPrompt(lines)), promptFingerprint(detectPrompt(elsewhere)));
});

test('a prompt with no body fingerprints exactly as before (the hook-fused question)', () => {
  // The fused AskUserQuestion and the degraded card are computed from the same
  // sidecar and must keep agreeing with each other — neither carries a body.
  const { createHash } = require('node:crypto');
  const old = createHash('sha256').update(JSON.stringify([
    PROMPT_A.question, PROMPT_A.options.map((o) => [o.number, o.label]),
  ])).digest('hex').slice(0, 32);
  assert.equal(promptFingerprint(PROMPT_A), old);
});

test('drawsAskRows: only the TUI rows an AskUserQuestion draws', () => {
  const { drawsAskRows } = require('../lib/pane');
  assert.equal(drawsAskRows(detectPrompt(ASK_DIALOG)), true);
  assert.equal(drawsAskRows(detectPrompt(MULTI_DIALOG)), true, '"Type something" without the period, too');
  assert.equal(drawsAskRows(detectPrompt(bashDialog(['ls']))), false);
  assert.equal(drawsAskRows(null), false);
});
