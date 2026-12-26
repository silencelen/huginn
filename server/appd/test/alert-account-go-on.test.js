'use strict';
// The notice of sessions that Claude Code stopped over their account says what one answer does for the others
// (lib/accountgoon.js), where that is so for every one that it names. One that goes on by itself is not named.
//
// The daemon's own alertTickInner, lifted into a sandbox with the real lib/alerts and lib/alerthold, a fake clock, and
// a push and a relay that record what they were given. What the session list knows of each stop is the test's.

const { test } = require('node:test');
const assert = require('node:assert');
const alertsLib = require('../lib/alerts');
const alertHoldLib = require('../lib/alerthold');
const clientsLib = require('../lib/clients');
const questionsLib = require('../lib/questions');
const { digest } = require('../lib/watch');
const { lift } = require('./appd-lift');

const T0 = 1_760_000_000_000;
const S = 1000;
const [A, B] = ['a1', 'b2'].map((n) => `00000000-0000-4000-8000-0000000000${n}`);
const ONE_ANSWER = ' Answer one of them with "Continue, and don\'t ask again", and the others from that account go on by themselves.';
const several = (names, more = '') => `${names.length} Claude Code sessions stopped: ${names.join(', ')}. They were started with another account. `
  + `Your next message to each brings up the question of how it goes on.${more}`;
const alone = (name) => `Claude Code session ${name} stopped: it was started with another account. Your next message to it brings up the question of how it goes on.`;

function watcher() {
  const clock = { ms: T0 };
  class FakeDate extends Date { static now() { return clock.ms; } }
  const copy = (o) => JSON.parse(JSON.stringify(o));
  let saved = { enabled: true, mode: 'always', sent: {}, prev: null, delivered: 0, lastAt: null };
  const world = { sessions: [], pushed: [], relayed: [], stops: new Map() };
  const { fns } = lift(['alertTickInner'], {
    Date: FakeDate, restarts: new Map(), log: () => { }, listSessions: async () => copy(world.sessions),
    chatStates: () => [], chatAsksNow: () => ({}), headroomFacts: () => ({}), digest, ...alertsLib, listedStops: world.stops,
    captureScreen: async (name) => ({ lines: [name] }), questionsFor: () => [], questionsLib, promptFor: () => ({ prompt: null }), accountDialogUp: () => false,
    deliverPush: async (a) => { world.pushed.push(copy(a)); return { sent: 1 }; }, clientsLib, clientState: clientsLib.emptyState(),
    deliverTelegram: async (text) => { world.relayed.push(text); return true; },
    loadAlertState: () => copy(saved), saveAlertState: (st) => { saved = copy(st); }, alertHoldLib,
  });
  /** Every tick of ten seconds, from [a] to [b]. */
  world.run = async (a, b, hold = null) => { for (let t = a; t <= b; t += 10) { clock.ms = T0 + t * S; await fns.alertTickInner(copy(saved), hold); } };
  world.texts = () => world.pushed.filter((a) => a.kind !== 'session_resolved').map((a) => a.text);
  /** These stand stopped: name -> what the list knows of the stop, and what else is in its row. */
  world.stopped = (all) => {
    world.sessions = Object.entries(all).map(([name, { row = {} }]) => ({ name, state: 'attention', stateSince: T0 / S + 5, claudeSessionId: `id-${name}`, needs: 'account', attachedClients: 0, project: null, headroom: { autoResume: true }, ...row }));
    for (const [name, { row, ...stop }] of Object.entries(all)) world.stops.set(name, { moved: true, ...stop });
  };
  return world;
}
/** What is said of sessions that stop, all in the same minute. */
async function noticeOf(all) {
  const w = watcher();
  await w.run(0, 0);
  w.stopped(all);
  await w.run(10, 120);
  assert.equal(w.texts().length, 1, w.texts().join('\n'));
  return w.texts()[0];
}
const off = { headroom: { autoResume: false } };

test('several from one account: it says what one answer does', async () => {
  assert.equal(await noticeOf({ a: { from: A }, b: { from: A } }), several(['a', 'b'], ONE_ANSWER));
  assert.equal(await noticeOf({ a: { from: A }, b: { from: B }, c: { from: A } }), several(['a', 'b', 'c'], ONE_ANSWER));
});

test('and not where that is not so for every one of them', async () => {
  assert.equal(await noticeOf({ a: { from: A } }), alone('a'));
  assert.equal(await noticeOf({ a: { from: A }, b: { from: B } }), several(['a', 'b']));
  assert.equal(await noticeOf({ a: { from: A }, b: { from: A }, c: {} }), several(['a', 'b', 'c']), 'nobody knows with which account that one was started');
  for (const row of [off, { softEnding: true }, { addressable: false }]) {
    assert.equal(await noticeOf({ a: { from: A }, b: { from: A }, c: { from: A, row } }), several(['a', 'b', 'c']), JSON.stringify(row));
  }
  assert.match(await noticeOf({ a: { from: A }, b: { from: A }, c: { moved: false } }), /^3 Claude Code sessions stopped: a, b, c\. They could not go on with the sign-in [^"]*$/);
});

test('one that goes on by itself is not said, unless it does not after all', async () => {
  const w = watcher();
  await w.run(0, 0);
  w.stopped({ a: { from: A }, b: { from: A } });
  await w.run(10, 30);
  w.stopped({ a: { goesOn: true }, b: { goesOn: true }, c: { from: B } });
  await w.run(40, 200);
  assert.deepEqual(w.texts(), [alone('c')]);
  w.stops.set('a', { moved: true });               // the answer was too long ago, say
  await w.run(210, 1800);
  assert.deepEqual(w.texts(), [alone('c'), several(['a', 'c'])], 'and with it the one that was told of and stands there still');
});

test('nor is it in a notice that was held back until then', async () => {
  const w = watcher();
  const hold = { since: T0, until: T0 + 900 * S, by: 'a display' };
  await w.run(0, 0);
  w.stopped({ a: { from: A }, b: { from: A }, c: { from: A } });
  await w.run(10, 120, hold);
  assert.deepEqual(w.texts(), []);
  w.stopped({ a: { goesOn: true }, b: { from: A }, c: { from: A } });
  await w.run(130, 130);
  assert.deepEqual(w.texts(), [several(['b', 'c'], ONE_ANSWER)]);

  const all = watcher();
  await all.run(0, 0);
  all.stopped({ a: { from: A }, b: { from: A } });
  await all.run(10, 120, hold);
  all.stopped({ a: { goesOn: true }, b: { goesOn: true } });
  await all.run(130, 200);
  assert.deepEqual([all.pushed, all.relayed], [[], []]);
});

test('held back until one that it names is too old to go on by itself, it does not say that any more', async () => {
  const w = watcher();
  await w.run(0, 0);
  w.stopped({ a: { from: A }, b: { from: A }, c: { from: A } });
  await w.run(10, 120, { since: T0, until: T0 + 900 * S, by: 'a display' });
  w.stopped({ a: {}, b: { from: A }, c: { from: A } });
  await w.run(130, 200);
  assert.deepEqual(w.texts(), [several(['a', 'b', 'c'])]);
});
