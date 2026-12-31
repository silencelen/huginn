'use strict';
// An answer to the account question walks the caret with arrow keys, and one that gives up leaves its arrow on the
// way: the next answer waits for that one first (`arrowOwed`). A session that is renamed in between takes it along.
//
// The daemon's own answer and the rename's own moves, over a pane in memory that handles every key late.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { lift, between } = require('./appd-lift');
const { detectPrompt, promptFingerprint } = require('../lib/pane');

const SCREEN = fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'account-dialog-80.txt'), 'utf8')
  .replace(/\x1b\[[0-9;]*m/g, '').replace(/\n$/, '').split('\n').map((l) => l.replace('  ❯ Exit', '    Exit'));
const ROWS = ['Exit Claude Code', 'Change login', 'Copy to ', 'Continue, '];
const LAG_MS = 1_000;

function world() {
  const w = { name: 'before', caret: 0, taken: null };
  let now = 1_700_000_000_000;
  const keys = [];
  const screen = () => SCREEN.map((l) => (l.startsWith(`    ${ROWS[w.caret]}`) ? l.replace(/^ {4}/, '  ❯ ') : l));
  const later = (ms) => {
    now += ms;
    while (keys.length && keys[0].at <= now) {
      const { key } = keys.shift();
      if (key === 'Enter') w.taken = ROWS[w.caret];
      else w.caret += key === 'Down' ? 1 : -1;
    }
  };
  // Everything the rename moves from one name to the other.
  const moves = between('        if (leases.has(from)) {', '          armQueueTimer(actual);\n        }\n');
  const maps = [...new Set([...moves.matchAll(/\b(\w+)\.(?:has|get|delete)\(from\)/g)].map((m) => m[1]))].filter((n) => !['exitAsked', 'arrowOwed'].includes(n));
  const { fns } = lift(['answerByArrows'], {
    Date: class extends Date { static now() { return now; } },
    ...Object.fromEntries(maps.map((n) => [n, /Held$/.test(n) ? new Set() : new Map()])),
    armQueueTimer: () => { }, ccQueueTracker: { move() { } }, detectPrompt, promptFingerprint, PICKER_MOVE_MS: 700, sleep: async (ms) => later(ms),
    run: async (_, args) => {
      if (!args.includes(`=${w.name}:`)) return { err: new Error('no such session'), stdout: '', stderr: '' };
      if (args[0] === 'send-keys') keys.push({ key: args.at(-1), at: now + LAG_MS });
      return { err: null, stdout: `${screen().join('\n')}\n`, stderr: '' };
    },
  }, { constants: ['exitAsked', 'arrowOwed', 'ARROW_OWED_MS', 'DIALOG_FRESH_MS'], extra: `function renamed(from, actual) {\n${moves}\n}`, exports: ['renamed', 'exitAsked'] });
  return Object.assign(w, {
    later,
    exitAsked: fns.exitAsked,
    answer: (n) => {
      const prompt = detectPrompt(screen());
      return fns.answerByArrows(w.name, promptFingerprint(prompt), prompt.options[n - 1]);
    },
    rename(to) { fns.renamed(w.name, to); w.name = to; },
  });
}

test('answered again after a rename, it takes the row that was chosen', async () => {
  for (const [rename, chosen] of [[false, 2], [true, 2], [true, 3]]) {
    const w = world();
    assert.equal((await w.answer(chosen)).ok, false, 'the first one gives up, its arrow still on the way');
    if (rename) w.rename('after');
    for (let i = 0; i < 8 && !(await w.answer(chosen)).ok; i++);
    w.later(2 * LAG_MS);
    assert.equal(w.taken, ROWS[chosen - 1], rename ? 'under its new name' : 'under the same name');
  }
});

test('the wait after such a question goes with the name too', () => {
  const w = world();
  const mark = {};
  w.exitAsked.set('before', mark);
  w.rename('after');
  assert.deepEqual([...w.exitAsked], [['after', mark]]);
});
