'use strict';
// A hostile look at what is sent when one question ends and another one stands. The watcher is that of alert-words.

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
const { lift } = require('./appd-lift');

const T0 = 1_760_000_000_000;
const fixture = (name) => fs.readFileSync(path.join(__dirname, 'fixtures', 'prompts', `${name}.txt`), 'utf8').split('\n');

function watcher() {
  const clock = { ms: T0 };
  class FakeDate extends Date { static now() { return clock.ms; } }
  let saved = { enabled: true, mode: 'always', sent: {}, prev: null, delivered: 0, lastAt: null };
  const world = { row: {}, questions: [], lines: null, back: [], pushed: [] };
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
    deliverPush: async (a) => { world.pushed.push(copy(a)); return { sent: 1 }; },
    clientsLib, clientState: clientsLib.emptyState(), deliverTelegram: async () => true,
    loadAlertState: () => copy(saved), saveAlertState: (st) => { saved = copy(st); },
  });
  let at = T0;
  world.tick = async (state, more = {}) => { world.row = { state, ...more }; clock.ms = at; at += 10_000; await fns.alertTickInner(copy(saved)); };
  return world;
}
const asks = (command, more = {}) => ({
  ...questionsLib.buildQuestions({ now: T0, requests: [{ v: 1, id: `${T0}000000-7`, pid: 7, sessionId: 's', tool: 'Bash', input: { command }, ts: T0, agentId: null }] })[0], ...more,
});


test('of two questions the first ends: its notice does not stay up over the second one, and the second is told', async () => {
  const w = watcher();
  await w.tick('running');
  w.questions = [asks('rm -f "$X"/home/*')];          // the second waits behind it, or is parked before the next look at the list
  await w.tick('attention');
  w.questions = [asks('rm -f "$Y"/srv/*')];           // the first ran out; the session needs somebody all the same
  await w.tick('attention');
  const last = w.pushed[w.pushed.length - 1];
  assert.match(last.text, /srv/, `all that was ever sent: ${JSON.stringify(w.pushed.map((p) => [p.kind, p.text]))}`);
});

test('a helper\'s command that nobody was asked to send goes no further than the words it had', async () => {
  const w = watcher();
  await w.tick('running');
  w.lines = fixture('agents/bash-from-agent-90').map((r) => (r === ' touch probe2.txt' ? ' PGPASSWORD=correct-horse psql -c "drop table a"' : r));
  w.back = [{ id: '1', tool: 'Bash', input: { command: 'PGPASSWORD=correct-horse psql -c "drop table a"' }, agentId: 'a1', ts: T0, at: T0 }];
  await w.tick('attention', { helperAsks: true });
  assert.doesNotMatch(JSON.stringify(w.pushed), /correct-horse/, w.pushed[0].text);
});

test('a password at the start of a command is not in the notice', async () => {
  const w = watcher();
  await w.tick('running');
  w.questions = [asks(`curl -s -H "${['Author', 'ization'].join('')}: ${['Bea', 'rer'].join('')} correct-horse-battery" https://example.net/a`)];
  await w.tick('attention');
  assert.doesNotMatch(JSON.stringify(w.pushed), /correct-horse/, w.pushed[0].text);
});
