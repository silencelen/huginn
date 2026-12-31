'use strict';
// A notice about a dialog that only the pane tells of, as where two ask at once: what it is for, and the answers under that. It had
// the bare question, and of a yes for good that goes on in the next row only the beginning.

const { test, after } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { detectPrompt } = require('../lib/pane');
const { paneNotice, handedBackNotice, HELPER_ASKS } = require('../lib/questions');
const { TOO_LONG, SECRET, UNSAID } = require('../lib/askwords');
const { rig, bashDialog, BOX } = require('./asks-rig');

const captured = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').split('\n');
const read = (lines) => detectPrompt(lines, { body: true });
const noticed = (lines) => paneNotice(read(lines), lines);
const answers = (...labels) => labels.map((label, i) => ({ number: i + 1, label })).filter((o) => o.label);
const ALWAYS = 'Yes, and always allow access to /srv/x from this project';

test('a command is named, and its answers are those of the dialog', () => {
  assert.deepEqual(noticed(captured('bash-permission-80')), { text: 'Wants to run a command\n$ touch probe.txt', whole: true, options: read(captured('bash-permission-80')).options.map(({ number, label }) => ({ number, label })) });
  assert.deepEqual(noticed(bashDialog('rm -rf build')), { text: 'Wants to run a command\n$ rm -rf build', whole: true, options: answers('Yes', ALWAYS, 'No') });
});

test('an answer that goes on in the next row is none of them, and the others keep their numbers', () => {
  const asks = (...rows) => noticed(['─'.repeat(46), ' Bash command', '╌'.repeat(46), ' cat /srv/orchard/notes.txt', '╌'.repeat(46), ' Do you want to proceed?', ...rows, '', ' Esc to cancel']);
  const cut = asks(' ❯ 1. Yes', '   2. Yes, allow reading from', '      orchard-with-a-long-name-that-has-no-end/', '   3. No');
  assert.deepEqual(cut, { text: 'Wants to run a command\n$ cat /srv/orchard/notes.txt', whole: true, options: answers('Yes', '', 'No') });
  // A Yes alone is none: who does not want it would not know what to press.
  assert.deepEqual(asks(' ❯ 1. Yes', '   2. No, and tell Claude what to do', '      differently (esc)'), { text: `Wants to run a command\n$ cat /srv/orchard/notes.txt\n${TOO_LONG}`, whole: false, options: [] });
  // A row of the command that looks like an answer takes only from what there is.
  const like = noticed(bashDialog('cat <<E\n2. Yes\nE'));
  assert.deepEqual([like.whole, like.options], [true, answers('Yes', ALWAYS, 'No')]);
});

const LOGIN = 'Authorization: Bearer abcdefghijklmnopqrstuvwxyz012345';
test('where not all of it can be said, or something is hidden, nobody answers it there', () => {
  const long = noticed(bashDialog(Array.from({ length: 9 }, (_, i) => `echo ${i}`).join('\n')));
  assert.ok(long.text.startsWith('Wants to run a command\n$ echo 0\n  echo 1…') && long.text.endsWith(TOO_LONG), long.text);
  const secret = noticed(bashDialog(`curl -H "${LOGIN}" example.net`));
  assert.ok(secret.text.endsWith(SECRET) && !secret.text.includes('mnopqrst'), secret.text);
  assert.deepEqual([long.options, secret.options], [[], []]);
  // The top of the dialog is out of sight.
  const cut = noticed(bashDialog('rm -rf build').slice(2));
  assert.deepEqual(cut, { text: `Do you want to proceed?\n${UNSAID}`, whole: false, options: [] });
  // Claude Code draws less of it than there is.
  const less = noticed(bashDialog('echo one\n… +12 lines (ctrl+o to expand)'));
  assert.ok(!less.whole && less.text.endsWith(TOO_LONG), less.text);
  assert.deepEqual(less.options, []);
});

const dialog = (title, about, question, ...options) => ['─'.repeat(60), ` ${title}`, '', ` ${about}`, '', ` ${question}`, ...options.map((o, i) => ` ${i ? ' ' : '❯'} ${i + 1}. ${o}`), '', ' Esc to cancel'];
test('a tool of which only the dialog says what it is given has no answers, a file is named by its question', () => {
  const always = "Yes, and don't ask again for orchard - plant commands in /srv/x";
  for (const asks of ['Do you want to proceed?', 'Do you want to allow Claude to fetch this content?', 'Do you want to run it?']) {
    assert.deepEqual(noticed(dialog('Tool use', 'orchard - plant(tree: "plum") (MCP)', asks, 'Yes', always, 'No')), { text: `${asks}\n${UNSAID}`, whole: false, options: [] });
  }
  const ANSWERS = answers('Yes', 'Yes, allow all edits during this session (shift+tab)', 'No');
  const edit = (...asks) => noticed(dialog('Edit file', 'notes.txt', asks.join('\n '), 'Yes', 'Yes, allow all edits during this session (shift+tab)', 'No').join('\n').split('\n'));
  assert.deepEqual(edit('Do you want to make this edit to notes.txt?'), { text: 'Do you want to make this edit to notes.txt?', whole: true, options: ANSWERS });
  for (const asks of ['Do you want to create notes.txt?', 'Do you want to overwrite my notes.txt?', 'Do you want to insert this cell into day.ipynb?']) assert.deepEqual([edit(asks).text, edit(asks).options], [asks, ANSWERS]);
  // The question goes on over two rows.
  assert.deepEqual(edit('Do you want to make this edit to', 'notes.txt?'), { text: 'Do you want to make this edit to notes.txt?', whole: true, options: ANSWERS });
  // What stands there is not what is meant.
  assert.equal(edit('Do you want to make this edit to notes\u202etxt.exe?').whole, false);
});

test('a question that is no permission keeps its own words and all of its answers', () => {
  const plan = noticed(captured('plan-approval-v3-80'));
  assert.ok(plan.whole && plan.text, JSON.stringify(plan));
  assert.deepEqual(plan.options.map((o) => o.label), ['Yes, and use auto mode', 'Yes, manually approve edits'], 'the third one only opens a box for words');
  const asked = noticed(captured('ask-simple-v2-80'));
  assert.ok(asked.whole && asked.options.length >= 2 && asked.options.every((o) => o.label !== 'Type something.'), JSON.stringify(asked));
  assert.deepEqual(noticed(captured('ask-multi-80')).options, [], 'one tap is no set of answers');
  const lines = captured('ask-simple-v2-80');
  assert.deepEqual(paneNotice({ ...read(lines), questionCount: 2 }, lines).options, [], 'nor an answer to two questions');
});

test('what a helper asks in the session after nobody answered it says the same', () => {
  const lines = bashDialog('rm -rf build'); const prompt = read(lines);
  assert.deepEqual(handedBackNotice([], prompt, paneNotice(prompt, lines)), { text: `${HELPER_ASKS}\nWants to run a command\n$ rm -rf build`, whole: true });
  const cut = lines.slice(2); const less = read(cut);
  assert.equal(handedBackNotice([], less, paneNotice(less, cut)).whole, false);
});

const R = rig('pane-notice');
after(() => R.end());
test('two ask at once, and the daemon tells of the one that stands there', async () => {
  await R.start();
  const s = await R.session(BOX, { state: 'running' });
  await R.until('it is seen at work', async () => ((await R.api('/v1/sessions')).body.sessions || []).some((x) => x.name === s.name && x.state === 'running'));
  R.park(s, { tool: 'Bash', input: { command: 'rm -rf build' } });
  R.park(s, { tool: 'Bash', input: { command: 'touch other' } });
  s.shows(bashDialog('rm -rf build'));
  s.word('attention');
  const line = await R.until('its notice', () => R.log.split('\n').find((l) => l.includes(`alerts: enriched ${s.name} q=`)));
  assert.match(line, /q="Wants to run a command\\n\$ rm -rf build" opts=3$/);
});
