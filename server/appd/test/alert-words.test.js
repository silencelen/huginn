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
  const world = { row: {}, questions: [], lines: null, back: [], pushed: [], reach: true };
  const copy = (o) => JSON.parse(JSON.stringify(o));
  const { fns } = lift(['alertTickInner'], {
    Date: FakeDate, restarts: new Map(), log: () => {}, STATE_DIR: '/nowhere',
    listSessions: async () => [{ name: 'planner', attachedClients: 0, ...world.row }],
    chatStates: () => [], chatAsksNow: () => ({}), headroomFacts: () => ({}), digest,
    decideAlerts: alertsLib.decideAlerts, routeAlerts: alertsLib.routeAlerts, telegramText: alertsLib.telegramText,
    pruneSent: alertsLib.pruneSent, carryRunStarts: alertsLib.carryRunStarts,
    projectSessions: alertsLib.projectSessions, carryProjectBursts: alertsLib.carryProjectBursts,
    captureScreen: async () => (world.lines ? { lines: world.lines } : null),
    accountDialogUp: () => false,
    permhook: { ...permhook, handedBack: () => world.back },
    questionsFor: () => world.questions, questionsLib,
    promptFor: (_, lines) => { const p = detectPrompt(lines); return { prompt: p && { ...p, fingerprint: promptFingerprint(p) } }; },
    deliverPush: async (a) => { world.pushed.push(copy(a)); return { sent: world.reach ? 1 : 0 }; },
    clientsLib, clientState: clientsLib.emptyState(), deliverTelegram: async () => world.reach,
    loadAlertState: () => copy(saved), saveAlertState: (st) => { saved = copy(st); },
  });
  let at = T0;
  world.tick = async (state, more = {}) => { world.row = { state, ...more }; clock.ms = at; at += 10_000; await fns.alertTickInner(copy(saved)); };
  return world;
}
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
  assert.equal(w.pushed[0].options.length, 4);
  await w.tick('running');
  assert.deepEqual(w.pushed.slice(1).map((p) => p.kind), ['session_resolved']);
});

test('where the screen asks something else, the helper\'s command does not stand over its answers', async () => {
  const w = watcher();
  await w.tick('running');
  w.lines = fixture('agents/bash-from-agent-90');
  w.back = [{ id: '1', tool: 'Bash', input: { command: 'rm -rf build' }, agentId: 'a1', ts: T0, at: T0 }];
  await w.tick('attention', { helperAsks: true });
  assert.equal(w.pushed[0].text, `${questionsLib.HELPER_ASKS}\nDo you want to proceed?`);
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
