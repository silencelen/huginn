'use strict';
// The side question's id.
//
// The id used to be hash(question count, selected index, first 24 characters of the
// question). Two different side questions that share those three get the same
// id, so a Dismiss sent from a card drawn for one closes the other. The
// builder's own fixtures already collide: "list the integers from 1 to 60, …"
// (full-history-cut) and "list the integers from 1 to 70, …"
// (inline-history-cut) are both question 2 of 2 and agree on 24 characters.

const { test } = require('node:test');
const assert = require('node:assert');
const { sideQuestion, dismissSide, sideId } = require('../lib/sidequestion');
const { screen } = require('./btw-screens');

test('G4: two different side questions do not share an id (builder fixtures)', () => {
  const a = sideQuestion(screen('full-history-cut-100x40'));
  const b = sideQuestion(screen('inline-history-cut-100x40'));
  assert.notStrictEqual(a.question, b.question);
  assert.notStrictEqual(a.id, b.id, `"${a.question}" and "${b.question}" are both ${a.id}`);
});

test('G4: a Dismiss from the card of one question does not close a different one', async () => {
  const seen = sideQuestion(screen('full-history-cut-100x40')); // the card the person read
  const up = screen('inline-history-cut-100x40');                // what the pane shows now
  const calls = [];
  let memo = null;
  const r = await dismissSide({
    now: () => 0,
    capture: async () => { calls.push('capture'); return up; },
    escape: async () => { calls.push('escape'); return true; },
    sleep: async () => {},
    recent: { get: () => memo, set: (v) => { memo = v; }, clear: () => { memo = null; } },
  }, seen.id, { settleMs: 0 });
  assert.strictEqual(r.status, 409, `answered ${JSON.stringify(r.body)}`);
  assert.strictEqual(r.body.reason, 'changed');
  assert.deepStrictEqual(calls, ['capture'], 'an Esc went to a side question the person never saw');
});

test('G4: a question of exactly 24 characters and a longer one that starts with it are different ids', () => {
  const q24 = 'what is the capital of F';
  assert.strictEqual(q24.length, 24);
  assert.notStrictEqual(sideId(q24, 0, 1), sideId(`${q24}rance? one word`, 0, 1));
});
