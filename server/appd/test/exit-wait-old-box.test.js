'use strict';
// Behind `ssh` or a tmux inside the pane nobody can tell Claude Code from a shell: after a question that can end it,
// the prompt box says that it goes on. An earlier run may have left its box on the screen, above the question. That
// one says nothing: it stays there whatever is answered, and what comes under it may be a shell's prompt.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { world, QUESTION, BOX } = require('./exit-wait-world');
const { stripAnsi } = require('../lib/pane');

const HARM = 'please rewrite > notes.txt tomorrow';
const MIN = 60_000;
/** The other questions with an answer that ends it, as they are drawn, from their frame down. */
const capture = (name) => {
  const rows = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').trimEnd().split('\n');
  return rows.slice(rows.findLastIndex((l) => /^[─▔]{3}/.test(stripAnsi(l)))).join('\n');
};
const QUESTIONS = {
  'which account': QUESTION, 'the folder trust': capture('trust-dialog-v3-80'),
  'the background work': capture('exit-background-work-v2-80'), 'the worktree': capture('exit-worktree-80'),
};
const OLD = `$ claude\n● Done, all of it.\n\n${BOX}\n`;

/** A session with such a program in it, that shows [question] under [above], and a message waiting for its answer. */
async function asked(above, question) {
  const w = world();
  w.runs('bash', 'ssh');
  w.shows(`${above}${question}`);
  w.send(HARM);
  await w.pump();
  assert.deepEqual([w.typed, w.waiting()], [[], [HARM]]);
  w.later(5_000);
  return w;
}
/** The same picture for that long, looked at as often. */
async function stands(w, ms, every = 500) { for (let t = 0; t <= ms; t += every) { await w.pump(); w.later(every); } }

test('an earlier run\'s box above the question is not the prompt being back, whatever comes under it', async () => {
  for (const [which, question] of Object.entries(QUESTIONS)) {
    for (const prompt of ['  me@there  ~/x ', ' me@there  ~/x (main)\n  ❯ ', '  Last login: yesterday\n  ~/x  ']) {
      const w = await asked(OLD, question);
      w.shows(OLD);
      await w.pump();                                          // nothing there yet
      w.writes(prompt);
      await stands(w, 15_000);
      await stands(w, 8 * MIN, 10_000);
      assert.deepEqual([w.typed, w.waiting()], [[], [HARM]], `${which}: ${prompt}`);
      await stands(w, 2 * MIN, 10_000);
      assert.match(w.over[0][1], /has not come back to its prompt/, `${which}: its sender is told`);
      w.send('sent again');
      await stands(w, 15_000);
      assert.deepEqual(w.typed, [], `${which}: nor is what is sent after that`);
    }
  }
});

test('Claude Code\'s own box, drawn anywhere after the answer, takes the message two seconds later, as it did', async () => {
  const live = `${'─'.repeat(80)}\n❯ \n${'─'.repeat(80)}\n  [alex] Opus 5.6 · ctx 12% · main\n  ⏵⏵ auto mode on (shift+tab to cycle)\n`;
  const talk = '● I will look at the parser first.\n\n';
  const ways = {
    'where the question was, nothing above it': ['', live],
    'where the question was, under an older box': [OLD, `${OLD}${live}`],
    'the same box as the older one': [OLD, `${OLD}${BOX}\n`],
    'with more of the conversation': [OLD, `${OLD}${talk}${live}`],
    'on a cleared screen': [OLD, `${talk}${live}`],
    'at the top of a cleared screen': [OLD, live],
    'the older one scrolled up': [OLD, `${OLD}${'● more of it\n'.repeat(17)}${live}`],
    'the older one gone from the screen': [OLD, `${OLD}${'● more of it\n'.repeat(30)}${live}`],
    'where a copy of it stood above, left by a resize': [`${talk}${live}\n`, `${talk}${live}\n${live}`],
  };
  for (const [which, question] of Object.entries(QUESTIONS)) {
    for (const [how, [above, after]] of Object.entries(ways)) {
      const w = await asked(above, question);
      w.shows(after);
      await w.pump();
      assert.deepEqual(w.typed, [], `${which}, ${how}: not at once`);
      await stands(w, 2_000);
      assert.deepEqual([w.typed, w.waiting()], [[`${HARM} -> ssh`], []], `${which}, ${how}`);
    }
  }
});

test('a screen drawn afresh that is the older one to the letter takes it after ten', async () => {
  const w = await asked(OLD, QUESTION);
  w.shows(OLD);
  await stands(w, 9_000);
  assert.deepEqual(w.typed, []);
  await stands(w, 2_000);
  assert.deepEqual(w.typed, [`${HARM} -> ssh`]);
});

test('and so does one that is started at that prompt afterwards', async () => {
  const w = await asked(OLD, QUESTION);
  w.shows(`${OLD}  me@there  ~/x `);
  await stands(w, 15_000);
  assert.deepEqual(w.typed, []);
  w.writes(`claude\n${BOX}\n`);
  await stands(w, 2_500);
  assert.deepEqual(w.typed, [`${HARM} -> ssh`]);
});
