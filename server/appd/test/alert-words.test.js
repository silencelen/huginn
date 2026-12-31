'use strict';
// What the notice of a waiting session says (lib/askwords.js), as the daemon's own alertTickInner sends it: what is wanted, then
// the start of the command; how long it waits, where that is known; and what became of a helper's question that nobody answered,
// or whose refusal stopped the session (#65), once.

const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const alertsLib = require('../lib/alerts');
const clientsLib = require('../lib/clients');
const questionsLib = require('../lib/questions');
const permhook = require('../lib/permhook');
const { detectPrompt, promptFingerprint } = require('../lib/pane');
const { digest } = require('../lib/watch');
const { TOO_LONG } = require('../lib/askwords');
const { lift } = require('./appd-lift');

const T0 = 1_760_000_000_000;
const fixture = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').split('\n');

function watcher() {
  const clock = { ms: T0 };
  class FakeDate extends Date { static now() { return clock.ms; } }
  let saved = { enabled: true, mode: 'always', sent: {}, prev: null, delivered: 0, lastAt: null };
  const world = { row: {}, others: [], questions: [], lines: null, back: [], pushed: [], reach: true, waited: [], later: () => {} };
  const copy = (o) => JSON.parse(JSON.stringify(o));
  const { fns } = lift(['alertTickInner'], {
    Date: FakeDate, restarts: new Map(), log: () => {}, STATE_DIR: '/nowhere',
    listSessions: async () => (world.rows !== undefined ? world.rows : [{ name: 'planner', attachedClients: 0, ...world.row }, ...world.others]),
    chatStates: () => [], chatAsksNow: () => ({}), headroomFacts: () => ({}), digest,
    decideAlerts: alertsLib.decideAlerts, routeAlerts: alertsLib.routeAlerts, telegramText: alertsLib.telegramText,
    pruneSent: alertsLib.pruneSent, carryRunStarts: alertsLib.carryRunStarts,
    projectSessions: alertsLib.projectSessions, carryProjectBursts: alertsLib.carryProjectBursts,
    captureScreen: async () => (world.lines ? { lines: world.lines } : null),
    accountDialogUp: () => false, DIALOG_LATE_MS: 700, sleep: async (ms) => { world.waited.push(ms); world.later(); },
    permhook: { ...permhook, handedBack: () => world.back },
    questionsFor: () => world.questions, questionsLib,
    promptFor: (_, lines) => { const p = detectPrompt(lines); return { prompt: p && { ...p, fingerprint: promptFingerprint(p) } }; },
    deliverPush: async (a) => { world.pushed.push(copy(a)); return { sent: world.reach ? 1 : 0 }; },
    clientsLib, clientState: clientsLib.emptyState(), deliverTelegram: async () => world.reach,
    loadAlertState: () => copy(saved), saveAlertState: (st) => { saved = copy(st); },
  });
  let at = T0;
  world.passes = (ms) => { at += ms; };
  world.tick = async (state, more = {}) => { world.row = { state, ...more }; clock.ms = at; at += 10_000; await fns.alertTickInner(copy(saved)); };
  return world;
}
/** A dialog that is about to be drawn. */
const NOTHING = ['● Done.', '', '─'.repeat(60), '❯ ', '─'.repeat(60)];
const asks = (command, more = {}) => ({
  ...questionsLib.buildQuestions({ now: T0, requests: [{ v: 1, id: `${T0}000000-7`, pid: 7, sessionId: 's', tool: 'Bash', input: { command }, ts: T0, agentId: null }] })[0], ...more,
});

test('a command that runs out: the words, the command, the time, and the time as a field', async () => {
  const w = watcher();
  await w.tick('running');
  const until = new Date(2026, 11, 28, 16, 59).getTime();
  w.questions = [asks('rm -f "$X"/home/*', { removes: true, waitsUntil: until })];
  await w.tick('attention');
  const [p] = w.pushed;
  assert.equal(p.text, 'Wants to run a command that deletes files\n$ rm -f "$X"/home/*\nIt waits until 16:59.');
  assert.deepEqual(p.options.map((o) => o.label), ['Yes', 'No']);
  assert.equal(p.waitsUntil, until);
});

test('what is asked before its dialog is drawn is looked at once more: only that says that something is deleted', async () => {
  const removes = 'rm -f "$X"/home/*';
  for (const [late, words] of [[true, 'Wants to run a command that deletes files'], [false, 'Wants to run a command']]) {
    const w = watcher();
    await w.tick('running');
    w.questions = [asks(removes)];
    w.lines = NOTHING;
    if (late) w.later = () => { w.lines = dialog(removes); w.questions = [asks(removes, { removes: true })]; };
    await w.tick('attention');
    assert.deepEqual([w.waited, w.pushed.map((p) => p.text)], [[700], [`${words}\n$ ${removes}`]]);
  }
  // Nothing to wait for where the dialog stands there already, and where nobody can look.
  for (const lines of [dialog(removes), null]) {
    const w = watcher();
    await w.tick('running');
    Object.assign(w, { questions: [asks(removes)], lines });
    await w.tick('attention');
    assert.deepEqual([w.waited, w.pushed.length], [[], 1]);
  }
});

test('those that draw no question yet are looked at again together, after one wait', async () => {
  const w = watcher();
  w.others = ['plums', 'pears', 'figs'].map((name) => ({ name, attachedClients: 0, state: 'running' }));
  await w.tick('running');
  for (const o of w.others) o.state = 'attention';
  w.lines = NOTHING;
  w.later = () => { w.lines = dialog('npm test'); };
  await w.tick('attention');
  assert.deepEqual(w.waited, [700]);
  assert.deepEqual(w.pushed.map((p) => [p.subject, p.options.length]), [['planner', 2], ['plums', 2], ['pears', 2], ['figs', 2]]);
});

test('of what is over before its dialog is drawn nothing is said, and what was said before is taken back', async () => {
  const w = watcher();
  await w.tick('running');
  // Another hook of the user's own answers it, for one.
  const over = () => { w.row.state = 'running'; w.questions = []; };
  Object.assign(w, { questions: [asks('npm test')], lines: NOTHING, later: over });
  await w.tick('attention');
  await w.tick('running');
  assert.deepEqual([w.waited, w.pushed], [[700], []]);
  // Its run goes on as if nothing had been, and the end of that is told.
  w.passes(alertsLib.LONG_RUN_MS);
  await w.tick('idle');
  assert.deepEqual(w.pushed.map((p) => [p.kind, p.ranForMs]), [['session_finished', alertsLib.LONG_RUN_MS + 30_000]]);

  w.pushed.length = 0;
  Object.assign(w, { questions: [asks('npm test')], lines: dialog('npm test'), later: () => {} });
  await w.tick('attention');
  Object.assign(w, { questions: [two('npm test', 'npm run build')[1]], lines: NOTHING, later: over });
  await w.tick('attention');
  assert.deepEqual(w.pushed.map((p) => p.kind), ['session_attention']);
  await w.tick('running');
  assert.deepEqual(w.pushed.map((p) => p.kind), ['session_attention', 'session_resolved']);
});

test('a session that is gone after that wait, or a list that cannot be read, is no trouble', async () => {
  for (const [rows, said] of [[[], []], [null, ['session_attention']]]) {
    const w = watcher();
    await w.tick('running');
    w.lines = NOTHING;
    w.later = () => { w.rows = rows; };
    await w.tick('attention');
    assert.deepEqual(w.pushed.map((p) => p.kind), said);
  }
});

test('a long command is not answered from the notice', async () => {
  const w = watcher();
  await w.tick('running');
  w.questions = [asks(`cat > a <<'EOF'\n${'line\n'.repeat(3000)}EOF`)];
  await w.tick('attention');
  const [p] = w.pushed;
  assert.equal(p.text, `Wants to run a command\n$ cat > a <<'EOF'\n  line…\n${TOO_LONG}`);
  assert.deepEqual(p.options, []);
  assert.equal('waitsUntil' in p, false);
});

test('a helper\'s question that went back unanswered is said once, with the dialog\'s own answers, and taken back', async () => {
  const w = watcher();
  await w.tick('running');
  w.lines = fixture('agents/bash-from-agent-90');
  w.back = [{ id: '1', tool: 'Bash', input: { command: 'touch probe2.txt' }, agentId: 'a1', ts: T0, at: T0 }];
  await w.tick('attention', { helperAsks: true });
  await w.tick('attention', { helperAsks: true });
  assert.equal(w.pushed.length, 1);
  assert.equal(w.pushed[0].text, `${questionsLib.HELPER_ASKS}\nA helper wants to run a command\n$ touch probe2.txt`);
  assert.deepEqual(w.pushed[0].options.map((o) => o.number), [1, 3, 4], 'the second goes on in the next row: it is not whole');
  await w.tick('running');
  assert.deepEqual(w.pushed.slice(1).map((p) => p.kind), ['session_resolved']);
});

test('where the screen asks something else, the helper\'s command does not stand over its answers', async () => {
  const w = watcher();
  await w.tick('running');
  w.lines = fixture('agents/bash-from-agent-90');
  w.back = [{ id: '1', tool: 'Bash', input: { command: 'rm -rf build' }, agentId: 'a1', ts: T0, at: T0 }];
  await w.tick('attention', { helperAsks: true });
  assert.equal(w.pushed[0].text, `${questionsLib.HELPER_ASKS}\nA helper wants to run a command\n$ touch probe2.txt`);
});

test('a session that a refused question stopped is said once, without answers, and taken back when it goes on', async () => {
  const w = watcher();
  await w.tick('running');
  await w.tick('attention', { helperStopped: true });
  await w.tick('attention', { helperStopped: true });
  assert.equal(w.pushed.length, 1);
  assert.equal(w.pushed[0].text, questionsLib.HELPER_STOPPED);
  assert.ok(!w.pushed[0].options || !w.pushed[0].options.length);
  await w.tick('running');
  assert.deepEqual(w.pushed.slice(1).map((p) => p.kind), ['session_resolved']);
});

// ---- one question after another, while the session needs somebody all the time -----------------------------------------------

const dialog = (command, { width = 60, caret = 1 } = {}) => ['─'.repeat(width), ' Bash command', '╌'.repeat(width), ` ${command}`, '╌'.repeat(width), ' Do you want to proceed?',
  ` ${caret === 1 ? '❯' : ' '} 1. Yes`, ` ${caret === 2 ? '❯' : ' '} 2. No`, '', ' Esc to cancel'];
const two = (a, b, n = 8) => [asks(a), { ...asks(b), id: `${T0}000001-${n}`, hookId: `${T0}000001-${n}` }];

test('the next question is told once, in place of the first, and no "over" goes out that could take it down', async () => {
  const w = watcher();
  await w.tick('running');
  const [a, b] = two('npm test', 'rm -rf build');
  w.questions = [a, b];
  w.lines = dialog('npm test');
  await w.tick('attention');
  await w.tick('attention');
  assert.equal(w.pushed.length, 1, 'both wait: the one on the screen is told');
  w.questions = [b];                                   // its dialog is not drawn yet
  await w.tick('attention');
  w.lines = dialog('rm -rf build');
  await w.tick('attention');
  await w.tick('attention');
  assert.deepEqual(w.pushed.map((p) => p.kind), ['session_attention', 'session_attention']);
  assert.match(w.pushed[1].text, /\$ rm -rf build/);
  assert.equal(w.pushed[1].fingerprint, b.fingerprint, 'the answer under it is for that one');
  assert.notEqual(w.pushed[1].fingerprint, w.pushed[0].fingerprint);
  await w.tick('running');
  assert.equal(w.pushed.at(-1).kind, 'session_resolved');
});

test('the same words asked again are another question', async () => {
  const w = watcher();
  await w.tick('running');
  const [a, b] = two('npm test', 'npm test');
  w.questions = [a];
  await w.tick('attention');
  w.questions = [b];
  await w.tick('attention');
  assert.equal(w.pushed.length, 2);
});

/** The same dialog as one of several: its place in the line stands in the corner, where there is room for it. */
const counted = (command, count, width = 60) => dialog(command, { width }).map((l) => (l === ' Bash command' ? `${l}${count.padStart(width - 2 - l.length)}` : l));

test('two helpers that want the very same are each told of, once, whatever comes to wait meanwhile', async () => {
  const same = 'npm test';
  const [a, b] = two(same, same);
  const c = { ...asks('rm -rf build'), id: `${T0}000002-9`, hookId: `${T0}000002-9` };
  for (const [what, ...looks] of [
    ['counted', [[a], dialog(same)], [[a, b], counted(same, '1 of 2')], [[a, b, c], counted(same, '1 of 3')], [[b, c], counted(same, '2 of 3')], [[b, c], counted(same, '2 of 3')]],
    ['both from the first look on', [[a, b], counted(same, '1 of 2')], [[a, b], counted(same, '1 of 2')], [[b], counted(same, '2 of 2')], [[b], counted(same, '2 of 2')]],
    ['in a window without room for the count', [[a, b], dialog(same, { width: 24 })], [[a, b], dialog(same, { width: 24 })], [[b], dialog(same, { width: 24 })], [[b], dialog(same, { width: 24 })]],
    ['with no hook that knows them', [[], counted(same, '1 of 2')], [[], counted(same, '1 of 3')], [[], counted(same, '2 of 3')], [[], counted(same, '2 of 4')], [[], dialog(same, { width: 24 })]],
    ['of a version that does not count', [[a, b], dialog(same)], [[a, b], dialog(same)], [[b], dialog(same)], [[b], dialog(same)]],
  ]) {
    const w = watcher();
    await w.tick('running');
    for (const [questions, lines] of looks) { w.questions = questions; w.lines = lines; await w.tick('attention'); }
    assert.equal(w.pushed.length, 2, `${what}: ${JSON.stringify(w.pushed.map((p) => p.text))}`);
    for (const p of w.pushed) assert.match(p.text, /\$ npm test$/, what);
  }
});

test('nothing new: another width, the caret, a second one behind it, a pane or a hook that went away', async () => {
  const w = watcher();
  await w.tick('running');
  const [a, b] = two('npm test', 'rm -rf build');
  for (const [questions, lines] of [
    [[a], dialog('npm test')], [[a], dialog('npm test', { width: 90, caret: 2 })], [[a, b], dialog('npm test')], [[a], null], [[], dialog('npm test')], [[], null], [[], ['', '❯ ']], [[a], dialog('npm test')],
  ]) { w.questions = questions; w.lines = lines; await w.tick('attention'); }
  assert.equal(w.pushed.length, 1, JSON.stringify(w.pushed.map((p) => p.text)));
});

test('without a hook the screen says it: another command is another question', async () => {
  const w = watcher();
  await w.tick('running');
  for (const c of ['npm test', 'npm test', 'npm run all']) { w.lines = dialog(c); await w.tick('attention'); }
  assert.equal(w.pushed.length, 2);
});

test('where Claude Code alone tells of its needs, the next dialog is no news before it is known whether anybody has to be told of it', async () => {
  const need = (at, lines, run = 'a') => ({ need: { run, at, seen: lines && { shown: detectPrompt(lines, { shown: true }).shown, place: null, last: at } } });
  const [first, next] = [dialog('mkdir plums'), dialog('mkdir pears')];
  const w = watcher();
  await w.tick('running');
  w.lines = first;
  await w.tick('attention', need(1, first));
  assert.equal(w.pushed.length, 1);
  // Somebody has answered it there, and sits before the next one. A look at the screen has not seen that yet.
  w.lines = next;
  for (const had of [first, null]) await w.tick('attention', need(1, had));
  assert.equal(w.pushed.length, 1);
  // Nobody has answered that for six seconds: so says Claude Code.
  await w.tick('attention', need(2, next));
  assert.deepEqual(w.pushed.map((p) => p.text.split('\n').at(-1)), ['$ mkdir plums', '$ mkdir pears']);
  await w.tick('attention', need(2, next));
  await w.tick('attention', need(7, next, 'b'));
  assert.equal(w.pushed.length, 2, 'another daemon counts them anew');
  // What the look itself has read is told.
  w.lines = first;
  await w.tick('attention', need(7, first, 'b'));
  assert.equal(w.pushed.length, 3);
});

test('a next question that reached nobody is told by the next look', async () => {
  const w = watcher();
  await w.tick('running');
  const [a, b] = two('npm test', 'rm -rf build');
  w.questions = [a];
  await w.tick('attention');
  w.reach = false;
  w.questions = [b];
  await w.tick('attention');
  w.reach = true;
  await w.tick('attention');
  await w.tick('attention');
  assert.deepEqual(w.pushed.map((p) => /build/.test(p.text)), [false, true, true], 'tried, and told once');
});

test('a helper\'s question on the screen is told, not the one another helper asks in the background', async () => {
  const w = watcher();
  await w.tick('running');
  w.lines = fixture('agents/bash-from-agent-90');
  w.back = [{ id: '1', tool: 'Bash', input: { command: 'touch probe2.txt' }, agentId: 'a1', ts: T0, at: T0 }];
  w.questions = [asks('rm -rf build', { agentId: 'b1' })];
  await w.tick('attention', { helperAsks: true });
  assert.match(w.pushed[0].text, /touch probe2/);
  assert.doesNotMatch(w.pushed[0].text, /build/);
});

test('nor the one that the session asks itself, which waits behind it and is told of when it has its turn', async () => {
  const w = watcher();
  await w.tick('running');
  w.lines = fixture('agents/bash-from-agent-90');
  w.back = [{ id: '1', tool: 'Bash', input: { command: 'touch probe2.txt' }, agentId: 'a1', ts: T0, at: T0 }];
  w.questions = [asks('rm -rf build')];
  await w.tick('attention', { helperAsks: true });
  assert.match(w.pushed[0].text, /touch probe2/);
  assert.doesNotMatch(w.pushed[0].text, /build/);
  assert.notEqual(w.pushed[0].fingerprint, w.questions[0].fingerprint, 'and the answer is to that one');
  // Answered there: its request goes on being there while the command runs.
  w.lines = fixture('agents/bash-from-agent-90').map((l) => l.replace('touch probe2.txt', 'rm -rf build'));
  await w.tick('attention', { alike: { turnOf: () => 0, isDone: (id) => id === '1' } });
  assert.match(w.pushed[1].text, /rm -rf build/);
  assert.equal(w.pushed[1].fingerprint, w.questions[0].fingerprint);
});

test('whose dialog it is says the second look, where the first came before it was drawn: the other one is still told of when it has its turn', async () => {
  const w = watcher();
  await w.tick('running');
  const [helpers, own] = ['touch probe2.txt', 'rm -rf build'].map((c) => fixture('agents/bash-from-agent-90').map((l) => l.replace('touch probe2.txt', c)));
  w.lines = NOTHING;
  w.back = [{ id: '1', tool: 'Bash', input: { command: 'touch probe2.txt' }, agentId: 'a1', ts: T0, at: T0 }];
  w.questions = [asks('rm -rf build')];
  w.later = () => { w.lines = helpers; };
  await w.tick('attention', { helperAsks: true });
  assert.equal(w.waited.length, 1);
  await w.tick('attention', { helperAsks: true });
  w.back = [];
  w.lines = own;
  await w.tick('attention');
  await w.tick('attention');
  assert.deepEqual(w.pushed.map((p) => /build/.test(p.text)), [false, true]);
});
