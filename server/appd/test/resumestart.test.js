'use strict';
// lib/resumestart.js: how long a relaunched conversation may take to show its prompt box (#90).
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { capMs, starts, shows, BASE_MS, MAX_MS, DRAWN_MS } = require('../lib/resumestart.js');

test('the time grows with the conversation, from three minutes to ten, as every other wait in the queue', () => {
  assert.equal(BASE_MS, 3 * 60_000);
  assert.equal(MAX_MS, require('../lib/typing').QUEUE_MAX_WAIT_MS);
  assert.equal(capMs(0), BASE_MS);
  for (const odd of [null, undefined, NaN, -5, 'x', Infinity]) assert.ok(capMs(odd) >= BASE_MS && capMs(odd) <= MAX_MS, String(odd));
  assert.equal(capMs(200e6), BASE_MS + Math.round(200e6 / 1048.576));
  assert.ok(capMs(200e6) > 6 * 60_000 && capMs(200e6) < 7 * 60_000);
  assert.equal(capMs(546e6), MAX_MS);
  assert.equal(capMs(1e12), MAX_MS);
});

test('by name: added, moved with a rename, dropped; loading and then over', () => {
  let t = 1000;
  const s = starts({ now: () => t });
  assert.equal(s.state('a'), null);
  s.add('a', 0);
  t += BASE_MS - 1;
  assert.equal(s.state('a'), 'loading');
  s.move('a', 'b'); s.move('b', 'b'); s.move('zz', 'a');
  assert.deepEqual(s.names(), ['b']);
  t += 1;
  assert.equal(s.state('b'), 'over');
  s.add('b', 0);
  assert.equal(s.state('b'), 'loading', 'relaunched: from the start again');
  s.drop('b'); s.drop('b');
  assert.equal(s.size, 0);
  assert.equal(s.ageMs('b'), null);
});

const RULE = '─'.repeat(40);
const framed = (caret, text = '') => [RULE, `${caret} ${text}`, RULE, '  [name] Opus 5.6', '  ? for shortcuts'];

test('what a pane shows: a caret in front of an answer is no prompt box', () => {
  assert.equal(shows(['', '  ', '']), 'nothing');
  assert.equal(shows(framed('❯')), 'box');
  assert.equal(shows(framed('❯', 'a draft')), 'box');
  assert.equal(shows(['❯ ']), 'box', 'a plain empty prompt');
  for (const [what, lines] of [
    ['a list', [RULE, ' New MCP server found in this project: notes', '', ' ❯ 1. Use this MCP server', '   2. Continue without it', '', ' Enter to confirm · Esc to cancel']],
    ['trust', [RULE, ' Do you trust the files in this folder?', '', ' ❯ 1. Yes, I trust this folder', '   2. No, exit', '', ' Enter to confirm · Esc to cancel']],
    ['a sign-in', [' Browser didn\'t open? Use the url below to sign in', '', ' Paste code here if prompted >']],
  ]) assert.equal(shows(lines), 'question', what);
  assert.equal(shows([' Pick a colour', ' ❯ Dark mode', '   Light mode']), 'other', 'a list that no reading knows');
  assert.equal(shows(framed('>')), 'other', 'the box of a version that no reading knows');
  assert.equal(shows(['Loading']), 'other');
});

test('its end: the box, or something else that stays; a question stops the clock', () => {
  let t = 0;
  const s = starts({ now: () => t });
  s.add('a', 0);
  assert.equal(s.look('a', 'nothing'), false);
  assert.ok(s.reads('a'));
  assert.equal(s.look('a', 'other'), false);
  assert.equal(s.reads('a'), false);
  t += DRAWN_MS - 1;
  assert.equal(s.look('a', 'other'), false);
  assert.equal(s.look('a', 'nothing'), false, 'gone again: from the start');
  t += DRAWN_MS;
  assert.equal(s.look('a', 'other'), false);
  t += DRAWN_MS;
  assert.equal(s.look('a', 'other'), true, 'it stays');
  assert.equal(s.look('a', 'box'), true);
  t = 3 * MAX_MS;
  assert.equal(s.state('a'), 'over');
  assert.equal(s.look('a', 'question'), false, 'however long that stands');
  t += BASE_MS - 1;
  assert.equal(s.state('a'), 'loading', 'what is read after its answer has its time');
  assert.equal(s.look('nobody', 'box'), false);
  // Relaunched by an earlier run of the daemon.
  s.add('b', 0, BASE_MS - 10);
  assert.equal(s.state('b'), 'loading');
  assert.equal(s.ageMs('b'), BASE_MS - 10);
  t += 10;
  assert.equal(s.state('b'), 'over');
});
