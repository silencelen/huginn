'use strict';
// Two questions that look just the same, one behind the other: when is it the next one (lib/alike.js)? And what is said of it (lib/questions.js askedNow).
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { book, lookOf, CLOSED_MS, STILL_MS } = require('../lib/alike');
const { askedNow, anotherAsked } = require('../lib/questions');
const { detectPrompt, promptFingerprint } = require('../lib/pane');

const F = 'f3b95bf2d6aa';
const [ONE, OTHER] = [{ look: 'aaaaaaaaaaaa', place: null }, { look: 'bbbbbbbbbbbb', place: null }];
function world(t) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'alike-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const w = { ms: 1_760_000_000_000, waiting: [] };
  const begin = () => { w.book = book(dir, { now: () => w.ms }); };
  begin();
  w.restarts = begin;
  /** A look at the screen, and the fingerprint of what stands there. */
  w.print = (on = ONE, print = on && F) => { w.book.sees('plum', on, () => w.waiting); return w.book.printOf('plum', print, on); };
  w.after = (ms) => { w.ms += ms; return w; };
  /** The daemon's look at the panes: when each of them had its last output. */
  w.tick = (last = null) => { for (const { name, at, out } of w.book.late()) if (out === null || last !== out) w.book.passed(name, at, w.waiting); return w; };
  return w;
}

test('a dialog that nobody has answered is what it looks like', (t) => {
  const w = world(t);
  assert.equal(w.print(), F);
  assert.equal(w.after(60_000).tick().print(), F);
  assert.equal(w.print(null), null);
  assert.deepEqual([w.book.knows('plum'), w.book.gone('plum')], [false, 0]);
});

test('one that looks the same long after an answer is the next one, and has one name of its own from then on', (t) => {
  const w = world(t);
  w.book.answered('plum', ONE);
  assert.equal(w.after(CLOSED_MS - 1).tick().print(), F, 'the pane may be late');
  const next = w.after(1).tick().print();
  assert.match(next, /^[0-9a-f]{12}$/);
  assert.notEqual(next, F);
  assert.equal(w.after(10 * CLOSED_MS).tick().print(), next, 'and that is no other for as long as it stands');
  assert.equal(w.book.gone('plum'), 1);
  w.book.answered('plum', ONE);
  assert.equal(w.print(), next, 'answered too, and not gone yet');
  const third = w.after(CLOSED_MS).tick().print();
  assert.equal(new Set([F, next, third]).size, 3);
});

test('no other width, no look at something else and no restart gives it the name of the one before', (t) => {
  const w = world(t);
  w.book.answered('plum', ONE);
  const next = w.after(CLOSED_MS).tick().print();
  const wide = w.print(ONE, '0123456789ab');
  assert.notEqual(wide, '0123456789ab', 'it is the next one there, too');
  for (const on of [ONE, null, OTHER]) { w.after(1_000).print(on, on && '0123456789ab'); assert.equal(w.print(), next); }
  w.restarts();
  assert.equal(w.print(), next);
  assert.equal(w.print(ONE, '0123456789ab'), wide);
});

test('a Claude Code that stands still has not read the answer: it is that one still', (t) => {
  const w = world(t);
  w.book.answered('plum', ONE);
  w.book.quiet('plum', 1_759_999_990);
  for (let s = 0; s < STILL_MS - CLOSED_MS; s += 4_000) assert.equal(w.after(4_000).tick(1_759_999_990).print(), F, `${s}`);
  assert.notEqual(w.after(8_000).tick(1_759_999_990).print(), F, 'but nobody is kept from answering for good');
  // It goes on after a while, and there is the next one.
  w.book.answered('plum', ONE);
  w.book.quiet('plum', 1_760_000_070);
  const next = w.print();
  assert.equal(w.after(20_000).tick(1_760_000_070).print(), next);
  assert.notEqual(w.tick(1_760_000_090).print(), next);
});

test('it is known at once where its place in the line is another one', (t) => {
  const w = world(t);
  w.book.answered('plum', { ...ONE, place: 1 });
  assert.equal(w.after(100).print({ ...ONE, place: 1 }), F);
  assert.notEqual(w.print({ ...ONE, place: 2 }), F);
  assert.notEqual(w.print(), F);
});

test('what is asked anew after it was seen gone is another one with the same name, but where somebody else waited for the same', (t) => {
  for (const on of [null, OTHER]) {
    for (const others of [[], ['b']]) {
      const w = world(t);
      w.book.answered('plum', ONE, ['a', ...others]);
      w.after(100).print(on);
      assert.deepEqual([w.print() === F, w.book.turnOf('plum', ONE.look), w.book.isDone('plum', 'a')], [!others.length, 1, true]);
      const name = w.print();
      w.book.answered('plum', ONE);
      w.after(100).print(on);
      assert.deepEqual([w.print(), w.book.turnOf('plum', ONE.look)], [name, 2], 'the third one, too');
      w.restarts();
      assert.deepEqual([w.print(), w.book.turnOf('plum', ONE.look)], [name, 2]);
    }
  }
});

test('a look says so when it sees the answered one gone, once', (t) => {
  const w = world(t);
  const looks = (on) => w.book.sees('plum', on, () => []);
  assert.equal(looks(null), false, 'nobody has answered anything');
  w.book.answered('plum', ONE);
  assert.deepEqual([looks(ONE), looks(null), looks(null), looks(ONE)], [false, true, false, false]);
  // An answer to a question that nobody can read is no answer to the one before it.
  w.book.answered('plum', ONE);
  w.book.answered('plum', null);
  assert.equal(looks(null), false);
});

test('while an answer is on its way nobody knows whether what looks so is that one still, or the next', (t) => {
  const w = world(t);
  const unsure = (on = ONE) => { w.print(on); return w.book.unsure('plum', on); };
  assert.equal(unsure(), false, 'nobody has answered anything');
  w.book.answered('plum', OTHER, ['b']);
  assert.equal(unsure(), false, 'that was another one');
  w.book.answered('plum', ONE, ['a']);
  w.waiting = ['a', 'c'];
  assert.deepEqual([unsure(), unsure()], [true, true]);
  w.after(CLOSED_MS).tick();
  assert.equal(unsure(), false, 'it is the next one');
  w.book.answered('plum', ONE, ['c']);
  assert.deepEqual([unsure(null), unsure()], [false, false], 'it was seen to go');
  w.book.answered('plum', { ...ONE, place: 1 });
  assert.deepEqual([unsure({ ...ONE, place: 1 }), unsure({ ...ONE, place: 2 })], [true, false], 'its place says it');
});

test('it is known at once where the request that was answered is gone, and another one waits for the same', (t) => {
  const w = world(t);
  w.waiting = ['a', 'b'];
  w.book.answered('plum', ONE, ['a']);
  assert.equal(w.after(100).print(), F, 'both are there still');
  w.waiting = [];
  assert.equal(w.after(100).print(), F, 'nobody waits: the pane is late');
  assert.equal(w.book.isDone('plum', 'a'), false);
  w.waiting = ['b'];
  assert.notEqual(w.after(100).print(), F);
  assert.deepEqual(['a', 'b'].map((id) => w.book.isDone('plum', id)), [true, false]);
});

test('one whose answer was lost can be answered anew, and goes on waiting for that', (t) => {
  const w = world(t);
  w.waiting = ['a'];
  w.book.answered('plum', ONE, ['a']);
  assert.notEqual(w.after(CLOSED_MS).tick().print(), F);
  assert.equal(w.book.isDone('plum', 'a'), false, 'nobody else asks for the same: it may be that one still');
  w.book.answered('plum', ONE, ['a']);
  w.waiting = ['a', 'b'];
  w.after(CLOSED_MS).tick();
  assert.equal(w.book.isDone('plum', 'a'), true);
});

test('an answer to another dialog says that the one before is gone', (t) => {
  const w = world(t);
  w.book.answered('plum', ONE, ['a']);
  w.book.answered('plum', OTHER, ['b']);
  assert.deepEqual([w.book.turnOf('plum', ONE.look), w.book.turnOf('plum', OTHER.look), w.book.isDone('plum', 'a')], [1, 0, true]);
  // What was known of the one before does not end this one.
  w.after(CLOSED_MS);
  const [was] = w.book.late();
  w.after(1).book.answered('plum', OTHER, ['b']);
  w.book.passed('plum', was.at, []);
  assert.equal(w.book.turnOf('plum', OTHER.look), 0);
});

test('nobody could look: it may be that one still, and after a minute its session is gone', async (t) => {
  const w = world(t);
  const box = require('./lift-appd').lift(['lookAfter'], { alike: w.book, alikeLib: { STILL_MS }, Date: { now: () => w.ms }, paneLines: async () => null });
  w.book.answered('plum', ONE, ['1', '2']);
  const [{ at }] = w.after(CLOSED_MS).book.late();
  assert.deepEqual([await box.lookAfter('plum', at), w.book.late().length], [false, 1]);
  w.after(STILL_MS);
  assert.deepEqual([await box.lookAfter('plum', at), w.book.late(), w.book.isDone('plum', '1')], [true, [], false], 'nobody looks for it any more');
});

test('it goes with the name of its session, and with the session', (t) => {
  const w = world(t);
  w.book.answered('plum', ONE);
  w.after(CLOSED_MS).tick();
  w.book.move('plum', 'pear');
  assert.equal(w.book.turnOf('pear', ONE.look), 1);
  w.book.keep(new Set(['fig']));
  assert.equal(w.book.knows('pear'), false);
});

test('what is kept of a session does not grow for ever', (t) => {
  const w = world(t);
  for (let k = 0; k < 100; k++) { w.book.answered('plum', { look: `${k}`, place: null }, [`r${k}`]); w.print(null); }
  assert.deepEqual([w.book.isDone('plum', 'r59'), w.book.isDone('plum', 'r60'), w.book.turnOf('plum', '59'), w.book.turnOf('plum', '60')], [false, true, 0, 1]);
  // But each that goes is one more, for whoever waits for a change: with a sum of what is kept the forty-first was none.
  assert.equal(w.book.gone('plum'), 100);
  w.restarts();
  assert.equal(w.book.gone('plum'), 100);
});

const RULE = (n) => '─'.repeat(n);
/** A helper's command at this width: its title leaves room for its place in the line only in a wide window. */
const dialog = (command, width, count = '') => [RULE(width),
  ...(width < 60 ? [' Bash command · from the general-purpose', '              agent'] : [` Bash command · from the general-purpose agent${count.padStart(width - 47)}`.trimEnd()]),
  '╌'.repeat(width), ` ${command}`, '╌'.repeat(width), ' Do you want to proceed?', ' ❯ 1. Yes', '   2. No', '', ' esc to cancel'];

test('a dialog looks the same in every width, and says its place where it has room for that', () => {
  const [narrow, wide] = [dialog('mkdir plums', 46), dialog('mkdir plums', 80, '2 of 2')];
  assert.equal(lookOf(narrow).look, lookOf(wide).look);
  assert.deepEqual([lookOf(narrow).place, lookOf(wide).place, lookOf(dialog('mkdir plums', 80)).place], [null, 2, 1]);
  assert.notEqual(promptFingerprint(detectPrompt(narrow)), promptFingerprint(detectPrompt(wide)));
  assert.equal(lookOf(['❯ ']), null);
});

test('the next of two that look the same is asked anew, once: by its request where one tells, and by the ones that have gone where none does', () => {
  const lines = dialog('mkdir plums', 46);
  const { look } = lookOf(lines);
  const back = ['a', 'b'].map((id) => ({ id, tool: 'Bash', input: { command: 'mkdir plums' } }));
  const knows = (turn, ...done) => ({ turnOf: (l) => (l === look ? turn : 0), isDone: (id) => done.includes(id) });
  for (const requests of [back, []]) {
    let had = askedNow([], lines, requests, null, null, knows(0));
    const news = (rows, waiting, before) => { const now = askedNow([], rows, waiting, had, null, before); const is = anotherAsked(had, now); had = now; return is; };
    assert.equal(news(lines, requests, knows(0)), false);
    assert.equal(news(lines, requests, knows(1, 'a')), true, 'the first one has gone; its command is still running');
    assert.equal(news(lines, requests, knows(1, 'a')), false);
    assert.equal(news(lines, requests.slice(1), knows(1, 'a')), false, 'it has run');
    assert.equal(news(null, requests.slice(1), knows(1, 'a')), false, 'nobody could look');
    assert.equal(news(dialog('mkdir plums', 80, '2 of 2'), requests.slice(1), knows(1, 'a')), false, 'another width');
    assert.equal(news(lines, requests.slice(1), knows(0)), false, 'nothing is known of the one before any more');
    assert.equal(news(lines, requests, knows(2, 'a', 'b')), true, 'and the one after that');
  }
});
