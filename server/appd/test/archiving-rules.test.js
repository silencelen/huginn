'use strict';
// lib/archiving.js by itself: whether a session on its way into the archive may be ended, who is on that way, and what becomes of a card
// whose end was cut off.
const test = require('node:test');
const assert = require('node:assert/strict');
const { goesOn, book, unfinished, wordOf, WORDS } = require('../lib/archiving');

test('one that wrapped up is ended only where it still stands idle with the same conversation', () => {
  const job = { id: 'a', now: false };
  assert.equal(goesOn(job, { state: 'idle', sessionId: 'a' }), null);
  assert.equal(goesOn(job, { state: 'running', sessionId: 'a' }), 'running');
  assert.equal(goesOn(job, { state: 'attention', sessionId: 'a' }), 'attention');
  assert.equal(goesOn(job, { state: 'idle', sessionId: 'b' }), 'other');
  assert.equal(goesOn(job, null), 'closed', 'its state file is gone: Claude Code was closed there, and a shell may stand open');
});

test('one that is archived at once is ended whatever it does, but not when another conversation is there', () => {
  const job = { id: 'a', now: true };
  for (const state of ['idle', 'running', 'attention']) assert.equal(goesOn(job, { state, sessionId: 'a' }), null);
  assert.equal(goesOn(job, null), null);
  assert.equal(goesOn(job, { state: 'running', sessionId: 'b' }), 'other');
});

test('the book goes with a new name, and a name that somebody else has now is not the job\'s any more', () => {
  const b = book();
  const job = b.begin('one', { id: 'a' });
  b.move('one', 'two');
  assert.deepEqual([b.of('one'), b.of('two'), job.name, b.ofId('a')], [null, job, 'two', job]);
  b.drop('two');
  const next = b.begin('two', { id: 'b' });
  b.over(job);
  assert.equal(b.of('two'), next, 'the end of the old one takes nothing from the new one');
  b.over(next);
  assert.deepEqual(b.all(), []);
});

test('a card without an end: finished where its session has ended, taken back where it lives', () => {
  const ours = { id: 'a', before: null };
  assert.equal(unfinished(ours, null, true), 'end');
  assert.equal(unfinished(ours, 'work', true), 'back');
  assert.equal(unfinished({ ...ours, before: { id: 'a' } }, 'work', true), 'back');
  for (const over of [{ endedAt: 1 }, { revivedAt: 1 }]) assert.equal(unfinished({ ...ours, ...over }, null, true), null);
  assert.equal(unfinished(null, null, true), null);
  // A card of the daemon before this one does not say what was there before it: it is never taken away, and never written over a guess.
  assert.equal(unfinished({ id: 'a' }, 'work', true), 'mark');
  assert.equal(unfinished({ id: 'a' }, null, false), 'end');
  assert.equal(unfinished({ id: 'a' }, null, true), null, 'the restart brings that one back');
});

test('every reason has its words, but the one that tells of itself', () => {
  assert.deepEqual(Object.keys(WORDS).filter((k) => !WORDS[k]), ['attention']);
  assert.deepEqual(['ENOSPC', 'EDQUOT', 'EISDIR'].map((code) => wordOf({ code })), ['full', 'full', 'card']);
});
