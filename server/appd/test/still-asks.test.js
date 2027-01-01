'use strict';
// Does a question still stand where no request tells of it (lib/stillasks.js)? Claude Code's own word begins a need, and only what is on the
// screen ends it. The file with a clock, screens and words of the test; the rows of the dialogs are those of Claude Code 2.1.355.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { book, readScreen } = require('../lib/stillasks');
const typing = require('../lib/typing');

const RULE = '─'.repeat(60);
const DASH = '╌'.repeat(60);
const BOX = [RULE, '❯ ', RULE, '  ⏵⏵ auto mode on (shift+tab to cycle)'];
const VIEW = (status, text = []) => ['● Bash(sleep 900)', '  ⎿  Running…', ...text, '', RULE, `  ${status}Showing detailed transcript · ctrl+o to toggle · ? for shortcuts`];
const asks = (command, { count = '', answers = [' ❯ No', '   Yes'], foot = ' tab to amend · esc to cancel' } = {}) => [RULE,
  ` Bash command${count ? count.padStart(40) : ''}`, DASH, ...[].concat(command).map((l) => ` ${l}`), DASH, ' Do you want to proceed?', ...answers, '', foot];
const captured = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', 'asks-2.1.355', `${name}.txt`), 'utf8').replace(/\n$/, '')
  .replace(/\u001b\[[0-9;]*m/g, '').split('\n').map((l) => l.trimEnd());

const T0 = 1_760_000_000_000;
const SID = '11111111-2222-4333-8444-555555555555';
const OTHER = '99999999-2222-4333-8444-555555555555';

/** One session called `plum`: its hooks, its screen, and a look at that by `at(seconds)`, which says what is told of it then. */
function world(t, { word = 'running' } = {}) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'still-asks-'));
  t.after(() => fs.rmSync(dir, { recursive: true, force: true }));
  const w = { dir, now: T0, sid: SID, word, since: T0, lines: BOX, request: null, looks: 0 };
  const put = (sub, o) => { fs.mkdirSync(path.join(dir, sub), { recursive: true }); fs.writeFileSync(path.join(dir, sub, 'plum'), JSON.stringify({ v: 1, sessionId: w.sid, ts: w.now, ...o })); };
  const begin = () => { w.book = book(dir, { now: () => w.now, waits: () => w.request }); };
  begin();
  w.restarts = begin;
  const st = () => (w.request && w.word === 'running' ? { state: 'attention', sessionId: w.sid, stateSinceMs: w.request } : { state: w.word, sessionId: w.sid, stateSinceMs: w.since, ...(w.noted ? { noted: true } : {}) });
  w.st = st;
  w.told = () => { const s = w.book.say('plum', st()); return `${s.state} since ${(s.stateSinceMs - T0) / 1000}`; };
  /** Which need it is, where no request says it. */
  w.need = () => { const { need } = w.book.say('plum', st()); return need ? { run: need.run, at: need.at } : null; };
  /** A hook has just written this word. */
  w.hook = (state, s = (w.now - T0) / 1000) => { w.now = T0 + s * 1000; w.word = state; w.since = w.now; w.noted = false; w.book.say('plum', st()); };
  /** Claude Code says that it needs somebody. The note is there before the word. */
  w.needs = (s, type = 'permission_prompt', more = {}) => { w.now = T0 + s * 1000; put('.needs', { type, ...more }); w.hook('attention', s); };
  w.answered = (s, at = s) => { fs.mkdirSync(path.join(dir, '.perm', 'plum'), { recursive: true }); fs.writeFileSync(path.join(dir, '.perm', 'plum', '.over'), JSON.stringify({ v: 1, sessionId: w.sid, at: T0 + at * 1000 })); };
  w.at = (s, lines) => {
    w.now = T0 + s * 1000;
    if (lines) w.lines = lines;
    if (w.book.watched('plum', st())) { w.looks += 1; w.changed = w.book.look('plum', st(), w.lines, w.now); }
    // What one look has to have confirmed is looked at again at once.
    if (w.book.unsure('plum')) { w.now += 500; w.changed = w.book.look('plum', st(), w.lines, w.now) || w.changed; }
    return w.told();
  };
  return w;
}

test('a question that Claude Code told of stands until the message box is back, whatever the hooks of others say meanwhile', (t) => {
  const w = world(t);
  w.needs(6);
  assert.equal(w.at(6.2, asks('mkdir plums')), 'attention since 6');
  for (const [s, word] of [[7, 'running'], [11, 'idle'], [15, 'running'], [3000, 'running']]) {
    w.hook(word, s);
    assert.equal(w.at(s + 1), 'attention since 6', `the word is ${word}`);
  }
  assert.equal(w.at(3010, BOX), 'running since 3000', 'the word is right again by itself');
});

test('no key that is pressed in it, no small window and no other program takes it for answered', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.hook('running', 7);
  const screens = {
    'Tab on No': asks('mkdir plums', { answers: [' ❯ No, and tell Claude what to do differently', '   Yes'], foot: ' esc to cancel' }),
    'words behind it': asks('mkdir plums', { answers: [' ❯ No, water them first', '   Yes'], foot: ' esc to cancel' }),
    'Tab on Yes': asks('mkdir plums', { answers: ['   No', ' ❯ Yes, and tell Claude what to do next'], foot: ' esc to cancel' }),
    'ctrl+d once': asks('mkdir plums', { foot: ' ctrl+d again to cancel' }),
    'the head of it alone': asks('mkdir plums').slice(0, 5),
    'nothing at all': [''],
    'a shell': ['[1]+  Stopped                 claude', 'root@host:~#'],
    'the transcript view': VIEW('dialog waiting · '),
    'the same, cut': ['● Bash(mkdir plums)', RULE, '  dialog waiting · Showing …'],
    'a view that says nothing of it': VIEW(''),
  };
  for (const box of [['╭───╮', '│   │'], [RULE, '❯ ', RULE]]) {
    screens[`a box in the command (${box[1]})`] = asks(['cat <<X', ...box, 'X'], { answers: [' ❯ No, and tell Claude what to do differently', '   Yes'], foot: ' esc to cancel' });
  }
  let s = 10;
  for (const [what, lines] of Object.entries(screens)) assert.equal(w.at(s += 4, lines), 'attention since 6', what);
  assert.equal(w.at(s += 4, asks('mkdir plums')), 'attention since 6');
  assert.equal(w.at(s += 4, BOX), 'running since 7');
});

test('after a Yes the session is at work, however long its command takes, and its next question is another matter', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('sleep 900'));
  assert.equal(w.at(10, ['✻ Working… (2s)', '', ...BOX]), 'running since 10', 'its file goes on saying `attention`');
  assert.equal(w.changed, true, 'and the notices go out with it');
  for (const s of [14, 500, 900]) assert.equal(w.at(s), 'running since 10');
  assert.equal(w.looks, 2, 'no screen is looked at for nothing');
  w.hook('running', 901);
  assert.equal(w.at(901), 'running since 901');
  w.needs(920);
  assert.equal(w.at(920.2, asks('sleep 900')), 'attention since 920');
});

test('the transcript view that says that Claude works ends it, too, and what is drawn in its text does not matter', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('sleep 900'));
  for (const text of [asks('mkdir pears'), BOX]) assert.equal(w.at(10, VIEW('dialog waiting · ', text)), 'attention since 6');
  assert.equal(w.at(14, VIEW('working · ', asks('mkdir pears'))), 'running since 14');
  assert.equal(w.at(18, VIEW('working · ')), 'running since 14');
});

test('a dialog of which Claude Code says nothing asks nobody: it is not even looked for', (t) => {
  const w = world(t);
  for (const s of [1, 5, 60, 600]) assert.equal(w.at(s, asks('mkdir plums')), 'running since 0');
  w.hook('idle', 700);
  assert.equal(w.at(701), 'idle since 700');
  assert.equal(w.looks, 0);
});

test('the next question is told of when Claude Code says so, and not to who has just answered the one before', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.hook('running', 8);
  assert.equal(w.at(10.2, asks('mkdir pears')), 'running since 8');
  w.needs(14);
  assert.equal(w.at(14.2), 'attention since 14');
  // The very same words, in the next place of the line. Its own note came before anybody looked.
  w.needs(30);
  assert.equal(w.at(30.2, asks('mkdir pears', { count: '2 of 3' })), 'attention since 30');
  w.hook('running', 31);
  assert.equal(w.at(34.2, asks('mkdir pears', { count: '3 of 3' })), 'running since 31');
  assert.equal(w.at(38.2, BOX), 'running since 31');
  assert.equal(w.at(42.2, asks('mkdir figs')), 'running since 31', 'not one behind another any more');
});

test('another note of the same question changes nothing', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.at(10, VIEW('dialog waiting · '));
  w.at(14, asks('mkdir plums'));
  w.needs(20);
  assert.equal(w.told(), 'attention since 6', 'before the look, too');
  assert.equal(w.at(20.2), 'attention since 6');
  assert.equal(w.changed, false);
  w.hook('running', 21);
  assert.equal(w.at(24.2, asks('mkdir pears')), 'running since 21', 'and that note is not of the next one');
});

// ---- questions that cannot be told apart by what is drawn --------------------

/** Taller than its window: which it is, it does not say. */
const TALL = captured('bash-auto-mode-tall-80x24');
const TALL_TOO = TALL.map((l) => l.replace(/\d+/, (n) => String(Number(n) + 100)));
/** Of a kind that is not known at all. */
const FORM = ['● Calling orchard · 25s…', RULE, '  MCP server “orchard” requests your input', '  How many plums should I pick?', '', '  ❯ Count*:  ▸ not set', '', '    Accept    Decline', '', '  ↑/↓ to navigate · esc to cancel'];

test('the one behind another is told of as well where one of the two cannot be read, whichever comes first', (t) => {
  const SHORT = asks('mkdir plums');
  for (const [what, first, second] of [['tall, short', TALL, SHORT], ['short, tall', SHORT, TALL], ['tall, tall', TALL, TALL_TOO], ['unknown, short', FORM, SHORT], ['short, unknown', SHORT, FORM], ['unknown, tall', FORM, TALL]]) {
    for (const event of ['idle', 'running', null]) {     // a No in auto mode has none
      const w = world(t);
      const which = `${what}, ${event}`;
      w.needs(6);
      assert.equal(w.at(6.2, first), 'attention since 6', which);
      const { at } = w.need();
      if (event) w.hook(event, 21);
      for (const s of [22, 26, 30]) assert.equal(w.at(s, second), 'attention since 6', `${which}: nobody can tell yet`);
      assert.equal(w.changed, false, which);
      w.needs(33);
      assert.equal(w.at(33.2), 'attention since 33', which);
      assert.deepEqual([w.changed, w.need().at === at], [true, false], `${which}: and that is news`);
      if (event) w.hook(event, 35);
      assert.equal(w.at(37, BOX), event ? `${event} since 35` : 'running since 37', which);
    }
  }
});

test('the note that comes behind the transcript view is of the same question', (t) => {
  for (const [what, lines, busy] of [['short', asks('mkdir plums'), false], ['short, and a helper goes on working', asks('mkdir plums'), true], ['tall', TALL, false], ['unknown', FORM, false]]) {
    const w = world(t);
    w.needs(6);
    w.at(6.2, lines);
    assert.equal(w.at(20, VIEW('dialog waiting · ')), 'attention since 6', what);
    w.at(24, lines);
    if (busy) w.hook('running', 30);
    w.needs(35);
    assert.equal(w.at(35.2), 'attention since 6', what);
    assert.equal(w.changed, false, what);
    // And the one after that is another.
    w.hook('running', 50);
    w.needs(60);
    assert.equal(w.at(60.2, TALL_TOO), 'attention since 60', what);
  }
});

test('who looks at the transcript view before the answer is told of the next one, too', (t) => {
  for (const [what, first, second] of [['short, tall', asks('mkdir plums'), TALL], ['tall, short', TALL, asks('mkdir plums')], ['tall, tall', TALL, TALL_TOO]]) {
    const w = world(t);
    w.needs(6);
    w.at(6.2, first);
    w.at(10, VIEW('dialog waiting · '));
    w.at(14, first);
    // A Yes whose command takes long has no event.
    for (const s of [18, 22]) assert.equal(w.at(s, second), 'attention since 6', `${what}: nobody can tell yet`);
    w.needs(24);
    assert.equal(w.at(24.2), 'attention since 24', what);
  }
});

test('the very same words again are another question when something has happened since, and the same one when nothing has', (t) => {
  for (const [what, lines] of [['short', asks('npm test')], ['tall', TALL]]) {
    for (const [event, since] of [['running', 40], [null, 6]]) {
      const w = world(t);
      w.needs(6);
      w.at(6.2, lines);
      if (event) w.hook(event, 30);
      w.needs(40);
      assert.equal(w.at(40.2), `attention since ${since}`, `${what}, ${event}`);
    }
  }
});

test('one that waits behind another has a note of its own while the first still stands there, and that is told of when it has its turn', (t) => {
  for (const [what, first, longer, second] of [
    ['both can be read', asks('mkdir plums', { count: '1 of 1' }), asks('mkdir plums', { count: '1 of 2' }), asks('mkdir pears', { count: '2 of 2' })],
    ['the very same words', asks('npm test'), asks('npm test', { count: '1 of 2' }), asks('npm test', { count: '2 of 2' })],
    ['the second is tall', asks('mkdir plums'), asks('mkdir plums', { count: '1 of 2' }), TALL],
  ]) {
    for (const [asked, noted] of [[1, 7.2], [14, 20], [21, 27]]) {
      const w = world(t);
      w.needs(6);
      // Both notes may be there before anybody looks.
      const since = asked > 6 ? 6 : noted;
      if (asked > 6) { assert.equal(w.at(6.2, first), 'attention since 6', what); w.hook('running', asked); }
      w.needs(noted);
      for (const s of [noted + 0.2, noted + 4]) assert.equal(w.at(s, longer), `attention since ${since}`, `${what}, ${asked}: the first still stands there`);
      assert.equal(w.changed, false);
      w.hook('running', 33);
      for (const s of [33.2, 37, 41, 44.9]) w.at(s, second);
      const was = w.need();
      w.needs(45);
      assert.equal(w.at(45.2), 'attention since 45', `${what}, ${asked}`);
      assert.notDeepEqual(w.need(), was, 'and that is news');
      w.hook('running', 46);
      assert.equal(w.at(49, BOX), 'running since 46');
    }
  }
});

test('two notes that come close together ring once: of a cut-off dialog nobody can say whose the second one is', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, TALL);
  const was = w.need();
  w.hook('running', 6.5);
  w.needs(7.2);
  for (const s of [7.4, 11, 15]) assert.equal(w.at(s), 'attention since 6');
  assert.deepEqual(w.need(), was);
  // The first is answered, and the second has its turn: six seconds later at the soonest it is said once more.
  w.hook('running', 16);
  w.at(16.2, TALL_TOO);
  w.needs(22.1);
  assert.equal(w.at(22.3), 'attention since 22.1');
});

test('which of its needs it is, is said only where no request does', (t) => {
  const w = world(t);
  assert.equal(w.need(), null);
  w.needs(6);
  w.request = T0 + 5_000;
  assert.equal(w.at(6.2, asks('mkdir plums')), 'attention since 6');
  assert.equal(w.need(), null);
  w.request = null;
  const { run, at } = w.need();
  assert.equal(at, T0 + 6_000);
  w.restarts();
  w.at(8);
  assert.notEqual(w.need().run, run, 'and another daemon counts them anew');
});

test('half a dialog, in a window that is just being drawn in another size, is no other question', (t) => {
  const w = world(t);
  const whole = asks('mkdir plums/early plums/late plums/very-late');
  w.needs(6);
  w.at(6.2, whole);
  w.hook('running', 7);
  w.now = T0 + 10_000;
  assert.equal(w.book.look('plum', w.st(), whole.map((l) => l.slice(0, 32)), w.now), false);
  assert.deepEqual([w.told(), w.book.unsure('plum')], ['attention since 6', true]);
  w.now += 500;
  assert.equal(w.book.look('plum', w.st(), whole, w.now), false);
  assert.deepEqual([w.told(), w.book.unsure('plum')], ['attention since 6', false]);
});

test('an answer from the apps that was to another question leaves this one standing', (t) => {
  // The model's own question has a request in auto mode, too, and can be answered while a helper's command stands on the screen.
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.hook('running', 9);
  w.answered(9);
  assert.equal(w.told(), 'running since 9');
  for (const s of [9.3, 10, 16.9]) assert.equal(w.at(s), 'running since 9', 'its dialog may be on its way out');
  assert.equal(w.at(17.2), 'attention since 6');
  assert.equal(w.changed, true);
  assert.equal(w.at(21.2), 'attention since 6', 'and that is that');
  assert.equal(w.at(22.2, BOX), 'running since 9');
  const { looks } = w;
  for (const s of [26, 30, 300]) w.at(s);
  assert.equal(w.looks, looks);
});

test('that holds for one of which nothing can be read as well, and for one that waits behind the transcript view', (t) => {
  for (const [what, first, then, told] of [['unknown', FORM, FORM, 'attention since 6'], ['read before', asks('mkdir plums'), VIEW('dialog waiting · '), 'attention since 6'],
    // What had been read is not there, and what is there says nothing: that may be the end of it.
    ['read before, and now nothing', asks('mkdir plums'), ['', ''], 'running since 9']]) {
    const w = world(t);
    w.needs(6);
    w.at(6.2, first);
    w.hook('running', 9);
    w.answered(9);
    for (const s of [9.3, 13, 16.9]) assert.equal(w.at(s, then), 'running since 9', what);
    assert.equal(w.at(17.2), told, what);
    assert.equal(w.at(60), told, what);
    assert.equal(w.at(61, BOX), 'running since 9', what);
  }
  // What was typed into the very dialog on the screen was to that one.
  const w = world(t);
  w.needs(6);
  w.at(6.2, FORM);
  w.now = T0 + 9_000;
  w.book.answered('plum');
  for (const s of [9.3, 17.2, 60]) assert.equal(w.at(s), 'running since 6', `${s}`);
});

test('what stands there behind one that was answered from the apps waits for its own note, and is not forgotten without', (t) => {
  for (const next of [asks('mkdir pears'), TALL]) {
    const w = world(t);
    w.needs(6);
    w.at(6.2, asks('mkdir plums'));
    w.answered(9);
    w.hook('running', 9.2);
    for (const s of [9.5, 17.2, 21, 40]) assert.equal(w.at(s, next), 'running since 9.2', `${s}`);
    assert.equal(w.at(48), 'attention since 48');
  }
});

test('a look agrees with an answer from the apps, and that is the last one', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.answered(9);
  w.hook('running', 9.2);
  assert.equal(w.at(9.5, BOX), 'running since 9.2');
  const { looks } = w;
  for (const s of [14, 18, 300]) assert.equal(w.at(s), 'running since 9.2');
  assert.equal(w.looks, looks);
});

test('a word that comes long after its note is the word of that note', (t) => {
  // The hook on a very busy machine. By the word alone the next event of a helper would be the end of it.
  const w = world(t);
  w.needs(6);
  Object.assign(w, { since: T0 + 9_000, now: T0 + 9_000, noted: true });
  assert.equal(w.told(), 'attention since 6');
  w.hook('running', 9.1);
  assert.equal(w.at(9.3, asks('mkdir plums')), 'attention since 6');
});

test('a screen that cannot be read is tried again soon, then less and less often, and at once when something happens there', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  const tries = [];
  for (let s = 10; s < 300; s += 4) if (w.book.watched('plum', w.st(), T0 + s * 1000)) { tries.push(s); w.book.blind('plum', T0 + s * 1000); }
  assert.deepEqual(tries, [10, 14, 22, 38, 70, 130, 190, 250]);
  w.book.awake('plum');
  assert.equal(w.book.watched('plum', w.st(), T0 + 252_000), true);
  assert.equal(w.at(254, BOX), 'running since 254');
});

test('the pane is that of its Claude Code, where the note says so', (t) => {
  for (const [pane, says] of [['%7', '%7'], [undefined, null], ['%7 ; kill-server', null], [7, null]]) {
    const w = world(t);
    w.needs(6, 'permission_prompt', { pane });
    w.told();
    assert.equal(w.book.paneOf('plum'), says, `${pane}`);
    w.sid = OTHER;
    w.told();
    assert.equal(w.book.paneOf('plum'), null, 'and that of another conversation is not looked at');
  }
});

test('the one behind it is told of in the end, should no note of it come', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.hook('running', 8);
  for (const s of [10, 20, 39]) assert.equal(w.at(s, asks('mkdir pears')), 'running since 8');
  assert.equal(w.at(41), 'attention since 41');
  w.hook('running', 42);
  assert.equal(w.at(45), 'attention since 41');
  assert.equal(w.at(49, BOX), 'running since 42');
});

test('the same question in another width is the same', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, captured('bash-auto-mode-80'));
  w.hook('running', 7);
  assert.equal(w.at(10, captured('bash-auto-mode-46')), 'attention since 6');
  assert.equal(w.at(14, asks('mkdir plums')), 'running since 7');
});

test('what a daemon has seen, the next one knows', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('sleep 900'));
  w.hook('running', 7);
  w.restarts();
  assert.equal(w.at(8), 'attention since 6', 'that it stands, though its file says otherwise');
  w.needs(20);
  assert.equal(w.at(24, BOX), 'running since 24');
  w.restarts();
  assert.equal(w.at(30), 'running since 24', 'and that it is over, though its file says otherwise');
  w.sid = OTHER;
  w.needs(40);
  assert.equal(w.at(40.2, asks('mkdir plums')), 'attention since 40', 'of another conversation nothing was over');
});

test('a request says itself that it waits, and its question goes on when it has waited its hour', (t) => {
  const w = world(t);
  w.request = T0 + 1000;
  assert.equal(w.at(2, asks('mkdir plums')), 'attention since 1');
  w.needs(7);
  w.hook('running', 8);
  assert.equal(w.at(8.2), 'attention since 1');
  w.request = null;
  assert.equal(w.at(3601), 'attention since 1');
  assert.equal(w.at(3605, BOX), 'running since 8');
});

test('one that was answered through a hook is over with that', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.hook('running', 9);
  w.answered(9);
  assert.equal(w.told(), 'running since 9');
  w.needs(15.2);
  assert.equal(w.at(15.4), 'attention since 15.2');
});

test('a note that comes when all is over is not said, and one that nobody can look at is', (t) => {
  const w = world(t);
  w.needs(6);
  assert.equal(w.told(), 'running since 6', 'before the look');
  assert.equal(w.at(6.2, BOX), 'running since 6.2');
  w.needs(20);
  w.now = T0 + 21_400;
  assert.equal(w.told(), 'running since 6.2');
  w.now = T0 + 21_500;
  assert.equal(w.told(), 'attention since 20');
});

test('a look ends only what was there when it began', (t) => {
  // An MCP server asks as soon as its tool is called: a moment after a Yes, and it may be in the middle of a look.
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  assert.equal(w.at(9.5, BOX), 'running since 9.5');
  w.needs(10, 'elicitation_dialog');
  assert.equal(w.told(), 'running since 9.5', 'nobody has looked yet');
  w.now = T0 + 10_100;
  w.book.look('plum', { state: 'attention', sessionId: SID, stateSinceMs: T0 + 10_000 }, BOX, T0 + 9_900);
  assert.equal(w.told(), 'running since 9.5');
  assert.equal(w.at(10.4, ['  Which orchard?', '  ❯ ', '  Accept   Decline']), 'attention since 10');
  assert.equal(w.changed, true);
  assert.equal(w.at(14, BOX), 'running since 14');
});

test('what a look finds is news against the last one, and not against what time has made of it since', (t) => {
  const w = world(t);
  w.needs(6);
  assert.deepEqual([w.at(6.2, asks('mkdir plums')), w.changed], ['attention since 6', true]);
  assert.deepEqual([w.at(10), w.changed], ['attention since 6', false]);
  assert.deepEqual([w.at(14, BOX), w.changed], ['running since 14', true]);
  w.needs(40);
  assert.equal(w.told(), 'running since 14');
  w.now = T0 + 41_600;
  assert.equal(w.told(), 'attention since 40', 'the look is late');
  assert.deepEqual([w.at(42, asks('mkdir pears')), w.changed], ['attention since 40', true], 'and whoever rings has not heard of it');
});

test('by the word alone, of an older hook, it is what it was until a question was seen there', (t) => {
  const w = world(t);
  w.hook('attention', 6);
  assert.equal(w.told(), 'attention since 6');
  for (const s of [7, 11, 300]) assert.equal(w.at(s, BOX), 'attention since 6');
  w.hook('running', 301);
  assert.equal(w.told(), 'running since 301');
  w.hook('attention', 320);
  w.at(320.2, asks('mkdir plums'));
  w.hook('running', 321);
  assert.equal(w.at(324), 'attention since 320', 'whatever the next hook writes over it');
  w.hook('attention', 329);
  assert.equal(w.at(332, BOX), 'running since 332');
});

test('what does not stand in place of the message box is over by it only when the box was away', (t) => {
  // Auto mode says that it cannot check, and asks how to go on; the same kind of note is sent for a session in the background.
  const w = world(t);
  w.needs(6, 'agent_needs_input');
  assert.equal(w.told(), 'attention since 6');
  assert.equal(w.at(6.2, captured('auto-mode-explains-80')), 'attention since 6');
  w.hook('running', 7);
  assert.equal(w.at(10), 'attention since 6');
  assert.equal(w.at(14, asks('mkdir plums')), 'running since 7', 'the question behind it is another one');
  w.needs(17);
  assert.equal(w.at(17.2), 'attention since 17');
  assert.equal(w.at(18, BOX), 'running since 18');
  w.needs(20, 'agent_needs_input');
  for (const s of [21, 25, 90]) assert.equal(w.at(s), 'attention since 20');
  w.hook('running', 91);
  assert.equal(w.told(), 'running since 91');
});

test('a session in the background has no screen here: its word is what counts', (t) => {
  const w = world(t);
  w.needs(6, 'permission_prompt', { bg: true });
  for (const s of [6, 10, 300]) assert.equal(w.at(s, BOX), 'attention since 6');
  w.hook('running', 301);
  assert.equal(w.at(302), 'running since 301');
  assert.equal(w.looks, 0);
});

test('a helper that asks when the turn has ended leaves the session at rest with its answer', (t) => {
  const w = world(t, { word: 'idle' });
  assert.equal(w.told(), 'idle since 0');
  w.needs(6);
  assert.equal(w.at(6.2, asks('mkdir plums')), 'attention since 6');
  assert.equal(w.at(10, BOX), 'idle since 10');
});

test('another conversation in that session has nothing to do with it, and a new name keeps it', (t) => {
  const w = world(t);
  w.needs(6);
  w.at(6.2, asks('mkdir plums'));
  w.sid = OTHER;
  w.hook('running', 7);
  assert.equal(w.at(8, asks('mkdir plums')), 'running since 7');
  w.sid = SID;
  assert.equal(w.at(9), 'attention since 6');
  w.at(10, asks('mkdir plums'));
  w.at(14, asks('mkdir pears'));
  w.book.move('plum', 'pear');
  for (const d of ['.needs', '.needs-over']) fs.renameSync(path.join(w.dir, d, 'plum'), path.join(w.dir, d, 'pear'));
  const st = { state: 'attention', sessionId: SID, stateSinceMs: T0 + 6000 };
  assert.equal(w.book.watched('pear', st), true, 'the one behind it is waited for');
  w.book.keep(new Set());
  assert.equal(w.book.say('pear', st).state, 'running', 'what is over is over by its file, too');
});

test('a session without a conversation, or without a word, is what it was', (t) => {
  const w = world(t);
  for (const st of [null, { state: null, sessionId: SID }, { state: 'attention', sessionId: null, stateSinceMs: T0 }]) {
    assert.equal(w.book.say('plum', st), st);
    assert.equal(w.book.watched('plum', st), false);
  }
});

test('in no capture of a dialog is the message box read, and in those without one it is', () => {
  const dir = path.join(__dirname, 'fixtures', 'prompts');
  const files = fs.readdirSync(dir, { recursive: true }).map(String).filter((f) => f.endsWith('.txt'));
  const over = files.filter((f) => (readScreen(fs.readFileSync(path.join(dir, f), 'utf8').replace(/\n$/, '').replace(/\u001b\[[0-9;]*m/g, '').split('\n')) || {}).over);
  assert.ok(files.length > 60, `${files.length}`);
  // In these there is no dialog but the box, once with a long message in it.
  assert.deepEqual(over.map((f) => f.replace('.txt', '')).sort(), ['ask-preview-80', 'autoupdate-banner-tip-110', 'fast-mode-unavailable-80', 'statusline-background-80', 'statusline-manual-80']);
});

test('a question without numbers is not taken for the one whether to trust a folder: a message that waits for its answer says so, and what follows it does not wait for a new prompt', () => {
  const dir = path.join(__dirname, 'fixtures', 'prompts');
  const why = (f) => typing.paneReadyForInput(fs.readFileSync(path.join(dir, f), 'utf8').replace(/\n$/, '').split('\n')).why;
  const asks = fs.readdirSync(path.join(dir, 'asks-2.1.355')).filter((f) => /^bash-auto-mode/.test(f));
  assert.ok(asks.length >= 4, `${asks}`);
  for (const f of asks) assert.equal(why(path.join('asks-2.1.355', f)), 'modal', f);
  for (const f of fs.readdirSync(dir).filter((f) => /^trust-dialog/.test(f))) assert.equal(why(f), 'trust', f);
});
