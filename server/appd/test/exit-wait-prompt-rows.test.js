'use strict';
// After a question that can end Claude Code a message waits until its prompt box is back, or a shell's prompt,
// which refuses it by name. Other rows end like a shell's prompt too: a banner's `#####`, printed by the login
// shell as it starts, or the last words of the conversation. Under one of them the message at hand is refused,
// and the others go on waiting: the shell that comes next runs what is typed into it.

const { test } = require('node:test');
const assert = require('node:assert');
const { world, QUESTION, BOX } = require('./exit-wait-world');
const typing = require('../lib/typing');

const TALK = '❯ fix the coverage\n\n● Done, all of it.\n';
const HARM = 'please rewrite > notes.txt tomorrow';
const BANNER = `${'#'.repeat(30)}\n`;
const NOT_RUNNING = /^claude is not running in this session/;

/** A session that shows the question under [talk], and [sends] waiting for its answer, which then ends Claude Code. */
async function answeredExit(sends = [HARM], talk = TALK) {
  const w = world();
  w.runs('sh', 'claude');
  w.shows(`${talk}\n${QUESTION}`);
  for (const text of sends) w.send(text);
  await w.pump();
  assert.deepEqual([w.typed, w.waiting()], [[], sends], 'they wait while it is up');
  w.later(1_500);
  w.runs('bash');
  w.shows(talk);
  return w;
}

test('a banner row that ends in # does not end the wait, whoever looks at it', async () => {
  for (const next of ['  welcome, loading the environment\n', '  welcome\n➜  proj git:(main) ✗ ']) {
    const w = await answeredExit();
    w.writes(BANNER);
    await w.look();
    w.writes(next);
    await w.pump();
    assert.deepEqual([w.typed, w.waiting()], [[], [HARM]], JSON.stringify(next));
  }
});

test('of two that wait, the one that is refused under such a row leaves the other one waiting', async () => {
  const w = await answeredExit([HARM, 'and the other one']);
  w.writes(BANNER);
  const pumped = w.pump();
  while (!w.over.length) await null;
  w.writes('  welcome\n');
  await pumped;
  await w.pump();
  assert.deepEqual([w.typed, w.waiting()], [[], ['and the other one']]);
  assert.match(w.over[0][1], NOT_RUNNING);
});

test('nor do the last words of the conversation', async () => {
  const w = await answeredExit([HARM], '❯ fix the coverage\n\n● Coverage is now 85%\n');
  await w.look();
  w.writes('➜  proj ');
  await w.pump();
  assert.deepEqual([w.typed, w.waiting()], [[], [HARM]]);
});

const PROMPTS = ['root@box:~# ', '$ ', 'bash-5.2$ ', '[me@box proj]$ ', 'me@box ~ % ', 'me@box ~/proj> ', '┌─(me@box)-[~]\n└─$ ', '\x1b[1;32mme@box\x1b[0m:\x1b[34m~\x1b[0m$ '];

test('a shell\'s own prompt ends it: the message is refused by name, and what is started there gets the next one at once', async () => {
  for (const prompt of PROMPTS) {
    const w = await answeredExit();
    w.writes(`${BANNER}  welcome\n${prompt}`);
    await w.pump();
    assert.deepEqual([w.typed, w.waiting(), w.over.length], [[], [], 1], prompt);
    assert.match(w.over[0][1], NOT_RUNNING);
    // A Claude Code on another machine: nothing here can tell what runs behind `ssh`.
    w.later(5_000);
    w.writes(`ssh there\n${BOX}`);
    w.runs('bash', 'ssh');
    w.send('hello');
    await w.pump();
    assert.deepEqual([w.typed, w.waiting()], [['hello -> ssh'], []], prompt);
  }
});

test('a prompt is the last row with the cursor behind it', () => {
  const at = (rows, x, y) => typing.atShellPrompt(rows, { x, y });
  const rows = ['● Coverage is now 85%', 'root@box:~#', '', ''];
  assert.equal(at(rows, 12, 1), true);
  assert.equal(at(['\x1b[32mroot@box\x1b[0m:~#', ''], 12, 0), true, 'its colours do not count');
  assert.equal(at(rows, 0, 2), false, 'the cursor on the next row: it was printed');
  assert.equal(at(rows, 11, 1), false, 'nor with no blank between them, as a progress bar has it');
  assert.equal(at(rows, 12, 0), false, 'on another row');
  assert.equal(at(['  43%', ''], 6, 0), false, 'indented: a row of Claude Code\'s own');
  assert.equal(at(['➜  proj', ''], 8, 0), false, 'a prompt that no reading knows');
  assert.equal(at(['', ''], 0, 0), false);
  assert.equal(at(rows, NaN, NaN), false, 'tmux did not say where it is');
});

test('its columns count, not its characters: an accent of its own, or a joined emoji, takes none', () => {
  // Each with the columns that it takes in tmux, from its first to its last sign.
  for (const [row, columns] of [['me ~/cafe\u0301 $', 11], ['~/e\u0301te\u0301 %', 7], ['\u2699\ufe0f ~ #', 5], ['\u{1F468}\u200D\u{1F469}\u200D\u{1F467} $', 4], ['~/\u200b\u2060notes >', 9]]) {
    assert.equal(typing.atShellPrompt([row, ''], { x: columns + 1, y: 0 }), true, row);
    assert.equal(typing.atShellPrompt([row, ''], { x: 0, y: 1 }), false, `${row}: printed`);
  }
  assert.equal(typing.atShellPrompt(['cafe\u0301 45%', ''], { x: 8, y: 0 }), false, 'a progress bar');
});
