'use strict';
// After a question that can end Claude Code a message waits until its prompt box is back, or a shell's prompt,
// which refuses it by name. Other rows end like a shell's prompt too: a banner's `#####`, printed by the login
// shell as it starts, or the last words of the conversation. Under one of them the message at hand is refused,
// and the others go on waiting: the shell that comes next runs what is typed into it.
// A shell that is known for one is refused as soon as it is alone in the pane, whatever that shows.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { world, QUESTION, BOX } = require('./exit-wait-world');
const typing = require('../lib/typing');

const TALK = '❯ fix the coverage\n\n● Done, all of it.\n';
const HARM = 'please rewrite > notes.txt tomorrow';
const BANNER = `${'#'.repeat(30)}\n`;
const NOT_RUNNING = /^claude is not running in this session/;

/** A session that shows the question under [talk], and [sends] waiting for its answer, which then ends Claude Code. The login shell is on no list of shells. */
async function answeredExit(sends = [HARM], talk = TALK) {
  const w = world();
  w.runs('sh', 'claude');
  w.shows(`${talk}\n${QUESTION}`);
  for (const text of sends) w.send(text);
  await w.pump();
  assert.deepEqual([w.typed, w.waiting()], [[], sends], 'they wait while it is up');
  w.later(1_500);
  w.runs('nu');
  w.shows(talk);
  return w;
}

test('a question that nobody asks any more holds no message back where only a shell is left: its sender is told that', async () => {
  const picker = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'model-picker-v3-80.txt'), 'utf8').trimEnd();
  const trust = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'trust-dialog-v3-80.txt'), 'utf8').trimEnd();
  for (const [what, [frame, why]] of Object.entries({ 'which account': [`${TALK}\n${QUESTION}`, 'modal'], 'the folder trust': [trust, 'trust'], 'which model': [`${TALK}\n${picker}`, 'modal'] })) {
    const inIt = frame.split('\n');                            // where the cursor was, in front of what stood there
    inIt[inIt.length - 4] = `❯ ${inIt.at(-4).slice(2)}`;
    for (const [then, left] of Object.entries({
      'it was killed, and its last frame stands': frame, 'the same, with the shell\'s prompt in it': inIt.join('\n'), 'it was answered with No': `${frame}\n❯ `, 'it was answered, over a prompt that no reading knows': `${frame}\n➜  garden-shed `,
    })) {
      for (const waits of [true, false]) {                     // since before that, or only sent then
        const w = world();
        const how = `${what}, ${then}, ${waits ? 'sent before' : 'sent after'}`;
        w.runs('bash', 'claude');
        w.shows(frame);
        if (waits) w.send(HARM);
        await w.pump();
        await w.look();                                        // as an app does that shows the session
        assert.deepEqual([w.typed, w.waiting(), w.blockedBy()], [[], waits ? [HARM] : [], waits ? why : null], `${how}: while it is up`);
        w.later(3_000);
        w.runs('bash');
        w.shows(left);
        if (!waits) w.send(HARM);
        await w.pump();
        assert.deepEqual([w.typed, w.waiting(), w.over], [[], [], [[HARM, typing.submitRefusal({ shell: true })]]], how);
        w.send('git sta', { submit: false });                  // but the Screen tab's own typing goes to that shell
        await w.pump();
        assert.deepEqual([w.typed, w.waiting()], [['git sta -> bash'], []], how);
      }
    }
    // A program that may have a Claude Code behind it, a Claude Code itself, and a shell on no list are no shell that is left.
    for (const names of [['bash', 'ssh'], ['bash', 'claude'], ['nu']]) {
      const w = world();
      w.runs(...names);
      w.shows(frame);
      w.send(HARM);
      await w.pump();
      assert.deepEqual([w.typed, w.waiting(), w.over, w.blockedBy()], [[], [HARM], [], why], `${what}, ${names.join(' in ')}`);
    }
  }
  // Of a question that is on the screen no more, the hook's word is left in the state file.
  for (const [names, over, waits] of [[['bash'], [[HARM, typing.submitRefusal({ shell: true })]], []], [['bash', 'ssh'], [], [HARM]]]) {
    const w = world();
    w.runs(...names);
    w.hookSays('attention');
    w.shows('$ ');
    w.send(HARM);
    await w.pump();
    assert.deepEqual([w.typed, w.over, w.waiting(), w.blockedBy()], [[], over, waits, waits.length ? 'attention' : null], names.join(' in '));
  }
});

test('nor are several lines that the Screen tab typed without an Enter run there: such a shell takes each but the last for a command', async () => {
  const refused = (text) => [[text, typing.submitRefusal({ shell: true })]];
  for (const several of ['cd /srv/orchard\nrm notes.txt\nls', 'cd /srv/orchard\rls']) {
    for (const waits of [true, false]) {
      const w = world();
      w.runs('sh', 'claude');
      w.shows(`${TALK}\n${QUESTION}`);
      if (waits) w.send(several, { submit: false });
      await w.pump();
      assert.deepEqual([w.typed, w.waiting()], [[], waits ? [several] : []], 'while it is up');
      w.later(3_000);
      w.runs('sh');
      if (!waits) w.send(several, { submit: false });
      await w.pump();
      assert.deepEqual([w.typed, w.waiting(), w.over], [[], [], refused(several)], waits ? 'typed before' : 'typed after');
    }
    // Also where the question has made room for the shell's own prompt, and for the second of two that waited.
    const w = world();
    w.runs('sh', 'claude');
    w.shows(`${TALK}\n${QUESTION}`);
    w.send('one line', { submit: false });
    w.send(several, { submit: false });
    await w.pump();
    w.later(3_000);
    w.runs('sh');
    w.shows(`${TALK}\n$ `);
    await w.pump();
    assert.deepEqual([w.typed, w.waiting(), w.over], [['one line -> sh'], [], refused(several)], 'under the shell\'s prompt');
    // Whoever types it there on purpose, with that prompt in front of them, does as ever, however long the server takes to get to it.
    for (const ms of [0, 1_500]) {
      w.send(several, { submit: false });
      w.later(ms);
      await w.pump();
      assert.deepEqual([w.typed.length, w.typed.at(-1), w.waiting()], [ms ? 3 : 2, `${several} -> sh`, []], 'on purpose');
    }
    // It has been held, be it for a moment.
    const soon = world();
    soon.runs('sh', 'claude');
    soon.shows(`${TALK}\n${QUESTION}`);
    soon.send(several, { submit: false });
    await soon.pump();
    soon.later(400);
    soon.runs('sh');
    soon.shows(`${TALK}\n$ `);
    await soon.pump();
    assert.deepEqual([soon.typed, soon.waiting(), soon.over], [[], [], refused(several)], 'for a moment');
  }
});

test('nobody\'s draft is in the way there: the next command is refused by name at once, as the first one was, and what is typed goes in', async () => {
  const left = { 'its last words': `${TALK}\nResume this session with:\nclaude --resume 0000\n~/proj$ `, 'an empty box': `${BOX}\n~/proj$ `, 'a box with a draft in it': `${BOX.replace('❯ ', '❯ and then the')}\n~/proj$ `, 'a prompt like Claude Code\'s': '❯ ' };
  for (const [what, picture] of Object.entries(left)) {
    const w = world();
    w.runs('bash');
    w.shows(picture);
    w.keys();                                                // the first command: its text, and its Enter
    w.later(700);
    w.send('ls -la');
    await w.pump();
    assert.deepEqual([w.typed, w.waiting(), w.over], [[], [], [['ls -la', typing.submitRefusal({ shell: true })]]], what);
    w.send('ls -la', { submit: false });
    await w.pump();
    assert.deepEqual([w.typed, w.waiting()], [['ls -la -> bash'], []], what);
  }
  // Where a Claude Code reads the pane that is somebody's draft as ever.
  const w = world();
  w.runs('bash', 'claude');
  w.shows(`${TALK}\n${BOX.replace('❯ ', '❯ and then the')}`);
  w.keys();
  w.later(700);
  w.send('ls -la');
  await w.pump();
  assert.deepEqual([w.typed, w.waiting(), w.blockedBy()], [[], ['ls -la'], 'draft']);
});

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
