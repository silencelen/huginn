'use strict';
// Claude Code asks which account a session goes on with when the host's login is no longer the one
// the session was started with (2.1.347 and later). The question takes the prompt box's place, its
// highlighted row is "Exit Claude Code", and it is framed by `▔`, which no check here knew: a
// message sent then was pasted into it and lost, and the Enter behind it ended the session.
//
// The screen is a real one (2.1.355, 80x24), the two addresses on it replaced by placeholders of
// the same length.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { detectPrompt, detectAccountDialog, accountDialogUp, promptFingerprint, stripAnsi } = require('../lib/pane');
const t = require('../lib/typing');
const { parseAskSidecar, fuseAskPrompt } = require('../lib/ask');

const REAL = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'account-dialog-80.txt'), 'utf8')
  .replace(/\n$/, '').split('\n');
const A = 'alex.placeho@example.net';
const B = 'sam.placeho@example.org';
const LABELS = ['Exit Claude Code', 'Change login', `Copy to ${B} and continue`,
  `Continue, and don't ask again for ${A} → ${B}`];
const QUESTION = 'This session belongs to another account';
const MESSAGE = 'and what about the other two files?';
const TOP = '▔'.repeat(80);

/** The real screen without its colours, from the frame down. */
const FRAME = (() => {
  const plain = REAL.map((l) => stripAnsi(l).replace(/\s+$/, ''));
  return plain.slice(plain.findIndex((l) => l.startsWith('▔')));
})();
const BOX = ['─'.repeat(80), '❯ ', '─'.repeat(80), '  [alex] Opus 5.6 · ctx 12% · main', '  ⏵⏵ auto mode on (shift+tab to cycle)'];
const why = (lines) => t.paneReadyForInput(lines).why;

test('the question holds a message, and an Enter behind one is refused', () => {
  for (const [label, pane] of Object.entries({
    'as captured': REAL,
    'under a conversation': ['● I will look at the parser first.', '', '✻ Waiting for 1 background agent to finish', ...FRAME],
    'blank rows under it': [...FRAME, '', '', ''],
  })) {
    assert.equal(why(pane), 'modal', label);
    assert.equal(t.paneBlocks(why(pane)), true, label);
    assert.deepEqual(t.releaseDecision({ idle: true, paneWhy: why(pane) }), { release: false, blockedBy: 'modal' }, label);
    for (const hadComposer of [false, true]) {
      assert.equal(t.enterRefusal(pane, MESSAGE, { hadComposer })?.blockedBy, 'modal', `${label}, a box before: ${hadComposer}`);
    }
  }
});

test('the message just sent, echoed above the question, does not let a second Enter through', () => {
  const pane = [`❯ ${MESSAGE}`, '', ...FRAME];
  assert.equal(why(pane), 'modal');
  assert.equal(t.enterRefusal(pane, MESSAGE, { hadComposer: true })?.blockedBy, 'modal');
});

test('it is offered as a question, each row under its whole label', () => {
  const p = detectPrompt(REAL);
  assert.equal(p.question, QUESTION);
  assert.deepEqual(p.options, LABELS.map((label, i) => ({ number: i + 1, label, selected: i === 0 })));
  assert.equal(p.unnumbered, true, 'answered with arrow keys: a digit does nothing in it');
  assert.equal(p.multiSelect, false);
  assert.match(p.bodyDigest, /^[0-9a-f]{12}$/);
});

/** The same frame with the caret on row n. */
const caretOn = (n) => {
  const at = [6, 7, 8, 9][n];
  const out = [...FRAME];
  assert.match(out[6], /^ {2}❯ Exit/);
  out[6] = out[6].replace('❯', ' ');
  out[at] = out[at].replace(/^ {4}/, '  ❯ ');
  return out;
};

test('it stays the same question while the caret walks, and is another one for other accounts', () => {
  const id = promptFingerprint(detectPrompt(REAL));
  for (let n = 0; n < 4; n++) {
    const p = detectPrompt(caretOn(n));
    assert.deepEqual(p.options.map((o) => [o.label, o.selected]), LABELS.map((l, i) => [l, i === n]), `row ${n + 1}`);
    assert.equal(promptFingerprint(p), id, `row ${n + 1}`);
  }
  assert.equal(promptFingerprint(detectPrompt(['● something else was said', '', ...FRAME])), id,
    'what is above the frame is no part of it');
  const started = FRAME.map((l) => (l.includes('Started as') ? l.replace(A, 'kim.placehol@example.net') : l));
  assert.notEqual(promptFingerprint(detectPrompt(started)), id, 'the account it names is');
});

test('a narrow pane wraps the title and the rows, and it reads the same', () => {
  const narrow = [
    '▔'.repeat(34),
    '  This session belongs to another', '  account', '',
    `  Started as    ${A.slice(0, 18)}`, `  ${A.slice(18)}`, '',
    '    Exit Claude Code', '    Change login',
    '    Copy to', `    ${B}`, '    and continue',
    "  ❯ Continue, and don't ask", '    again for', `    ${A} →`, `    ${B}`, '', '',
    '  enter to confirm · esc to exit',
  ];
  assert.equal(why(narrow), 'modal');
  assert.deepEqual(detectPrompt(narrow).options.map((o) => [o.label, o.selected]), LABELS.map((l, i) => [l, i === 3]));
});

/** The question as Claude Code draws it over a border row of its own (its captures: model-picker-window-80x24, full-answered-100x40). */
const NOTICES = [`${' '.repeat(60)}● high · /effort ▔`, `▔▔ You've used 75% of your weekly limit · resets 9pm ${'▔'.repeat(20)}`];

test('a notice drawn over its border changes nothing', () => {
  for (const notice of NOTICES) {
    const pane = ['● something was said before it', '', notice, ...FRAME.slice(1)];
    assert.equal(why(pane), 'modal', notice);
    assert.deepEqual(detectPrompt(pane).options.map((o) => o.label), LABELS, notice);
    assert.equal(promptFingerprint(detectPrompt(pane)), promptFingerprint(detectPrompt(REAL)), 'the same question');
  }
});

test('a pane too short or too narrow for it holds the message, down to its last line, and offers only what is whole', () => {
  const foot = FRAME.findIndex((l) => /enter to confirm/.test(l));
  for (let rows = 1; rows < foot + 1; rows++) {
    const pane = FRAME.slice(foot + 1 - rows, foot + 1);
    assert.equal(why(pane), 'modal', `its last ${rows} rows`);
    assert.equal(t.enterRefusal(pane, MESSAGE, { hadComposer: true })?.blockedBy, 'modal', `its last ${rows} rows`);
    assert.equal(detectPrompt(pane), null, `its last ${rows} rows`);
  }
  // Its footer wrapped, in the narrowest pane a live view may ask for and in one a little wider.
  for (const wrapped of [['  enter to confirm', '  · esc to exit'], ['  enter to confirm · esc', '  to exit'], ['  enter to confirm · esc to', '  exit']]) {
    const pane = [...FRAME.slice(0, foot), ...wrapped];
    assert.equal(why(pane), 'modal', wrapped.join('|'));
    assert.deepEqual(detectPrompt(pane).options.map((o) => o.label), LABELS, wrapped.join('|'));
    assert.equal(why(wrapped), 'modal', wrapped.join('|'));
  }
});

const read = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', name), 'utf8').replace(/\n$/, '').split('\n');

test('after the question only the live prompt box takes a message, at once or once it has stood a while', () => {
  const idle = read('slash-menu/idle-inline-v355-80x24.txt');
  const exiting = read('slash-menu/exit-fullscreen-exiting-v355-80x24.txt').filter((l) => stripAnsi(l).trim());
  const back = (lines) => t.promptBackAfterMs(lines);
  assert.equal(back(idle), t.PROMPT_BACK_MS);
  assert.equal(back(BOX), t.PROMPT_BACK_MS);
  assert.equal(back([...BOX.slice(0, 3), 'main · 12% used']), t.PROMPT_BACK_UNSURE_MS, 'a status line set to start at the edge');
  const rule = '─'.repeat(80);
  assert.equal(back([`${'─'.repeat(73)} 備份 ─`, '❯ ', rule, '  ? for shortcuts']), t.PROMPT_BACK_UNSURE_MS, 'a top rule no reading knows');
  for (const [label, pane] of Object.entries({
    'the question itself': REAL,
    'nothing drawn yet': ['', ''],
    'the exit lines, fullscreen': exiting,
    'the exit lines under the question, inline': [...FRAME, ...exiting],
    'the exit lines under an earlier box': [...BOX, ...exiting],
    'the shell under an earlier box': [...BOX, ...exiting, 'root@host:~#'],
    'a sign-in': ['▔'.repeat(80), '  Login', '', '  Paste code here if prompted >'],
    'a sign-in under what was asked before it': ['❯ fix the backup job', '', '● Done.', rule, '  Login', '', '  Paste code here if prompted >'],
    'a sign-in under an earlier box': [...BOX, '', ' Paste code here if prompted', ' >', '', ' esc to go back'],
    'any panel under an earlier box': [...BOX, '▔'.repeat(80), '  Login', '', '  Opening the browser…'],
    'a shell whose prompt is the same arrow': ['~/netplan main', '❯ '],
  })) assert.equal(back(pane), null, label);
  const command = [...BOX, 'root@host:~# claude --resume 0123', ''];
  assert.equal(back(command), t.PROMPT_BACK_UNSURE_MS, 'a command typed under an earlier box');
});

test('a row it does not know is not offered, and still holds the message', () => {
  const extra = [...FRAME];
  extra.splice(8, 0, '    Start a new session');
  assert.equal(detectAccountDialog(extra), null);
  assert.equal(detectPrompt(extra), null);
  assert.equal(accountDialogUp(extra), true);
  assert.equal(why(extra), 'modal');
});

test('words Claude Code draws between the rows and the footer change nothing', () => {
  const foot = FRAME.findIndex((l) => /enter to confirm/.test(l));
  const said = [...FRAME.slice(0, foot - 1), "  You won't be asked again about sessions started as", `  ${A}.`, '', ...FRAME.slice(foot)];
  assert.equal(why(said), 'modal');
  assert.deepEqual(detectPrompt(said).options.map((o) => o.label), LABELS);
});

test('a numbered list in the conversation above it does not take its place', () => {
  const pane = ['❯ 1. fix the backup job', '  2. then rerun the audit', '', ...FRAME];
  assert.equal(detectPrompt(pane).question, QUESTION);
  assert.equal(why(pane), 'modal');
});

test('a question of the model\'s, left behind, does not put its words over one of Claude Code\'s own', () => {
  const asked = (labels) => ({ question: 'Shall I tidy up now?', options: labels.map((label) => ({ label, description: 'no more than that' })) });
  for (const [name, labels] of [['account-dialog-80', ['Exit', 'Change']], ['trust-dialog-v3-80', ['No, exit', 'Yes, I trust']], ['trust-dialog-unnumbered-80', ['No, exit', 'Yes, I trust']]]) {
    const own = detectPrompt(read(`prompts/${name}.txt`));
    assert.equal(own.unnumbered, true, name);
    for (const questions of [[asked(labels)], [asked(labels), asked(['One', 'Two'])]]) {
      const left = parseAskSidecar({ v: 1, tool: 'AskUserQuestion', ts: 1, input: { questions } });
      assert.equal(left.questions.length, questions.length);
      assert.equal(fuseAskPrompt(own, left), null, name);
    }
  }
});

test('the same words anywhere but at the bottom of the pane are not the question', () => {
  for (const [label, pane] of Object.entries({
    'quoted, with the prompt box under it': ['● The question looks like this:', ...FRAME, '', ...BOX],
    'the title, and no rows or footer': [TOP, `  ${QUESTION}`, '', '  Started as    x', ...BOX],
    'a shell prompt under it': [...FRAME, 'root@host:~#'],
    'another footer': [...FRAME.slice(0, -1), '  enter to confirm · esc to cancel'].slice(2),
  })) {
    assert.equal(accountDialogUp(pane), false, label);
    assert.equal(detectAccountDialog(pane), null, label);
  }
  // At the bottom, and not whole or not this question: whatever asks there, a message is held and nothing is offered.
  for (const [label, pane] of Object.entries({
    'no frame above it': ['● It says:', ...FRAME.slice(1)],
    'another title in the frame': [TOP, '  Pick a theme', ...FRAME.slice(2)],
  })) {
    assert.equal(why(pane), 'modal', label);
    assert.equal(detectAccountDialog(pane), null, label);
  }
  assert.equal(t.paneBlocks(why(['● The question looks like this:', ...FRAME, '', ...BOX])), false,
    'a message still goes into the box');
  for (const nothing of [null, [], [''], ['▔▔▔▔']]) assert.equal(accountDialogUp(nothing), false);
});
