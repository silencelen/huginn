'use strict';
// A chat made in the same whole second as the watcher's previous look, and first
// seen already finished, still announces its finish.
//
// decideAlerts tells a newborn chat (absent from the previous observation) from
// history by when it was made. createdAt counts whole seconds and prevAt
// milliseconds, so a chat made at 22 s, after a look at 22.862 s, read as made
// before the look: a quick ask answered before the next tick was announced on no
// channel. Made since the look now means stamped in or after the look's second.
//
// Pure decideAlerts, no daemon.

const { test } = require('node:test');
const assert = require('node:assert');
const { decideAlerts } = require('../lib/alerts');

const PREV_AT = 1_760_000_022_862;            // the previous look, ms: 862 ms into its second
const LOOK_SEC = Math.floor(PREV_AT / 1000);  // that look's whole second
const NOW = PREV_AT + 10_000;                 // the next tick, one interval later

const obs = (chats) => ({ sessions: {}, chats });
const finished = (createdAt, extra = {}) => ({
  running: false, finishedRuns: 1, title: 'Quick question', snippet: 'Yes.', createdAt, ...extra,
});
const said = (alerts) => alerts.map((a) => [a.kind, a.subject, a.key]);

test('a chat absent from the last look, made in that look\'s second and finished, announces its finish once', () => {
  const { alerts, sentUpdates } = decideAlerts(obs({}), obs({ c1: finished(LOOK_SEC) }), {}, NOW, PREV_AT);
  assert.deepStrictEqual(said(alerts), [['chat_finished', 'c1', 'chat:c1:1']]);
  assert.strictEqual(alerts[0].text, 'Yes.');
  assert.deepStrictEqual(sentUpdates, { 'chat:c1:1': NOW });
  // A look taken exactly on a second's start: a chat stamped with that second still counts.
  const edge = decideAlerts(obs({}), obs({ c1: finished(LOOK_SEC) }), {}, NOW, LOOK_SEC * 1000);
  assert.deepStrictEqual(said(edge.alerts), [['chat_finished', 'c1', 'chat:c1:1']]);
});

test('a chat absent from the last look and made the second before it is still history', () => {
  assert.deepStrictEqual(decideAlerts(obs({}), obs({ c1: finished(LOOK_SEC - 1) }), {}, NOW, PREV_AT).alerts, []);
  // Made in the look's second but still running: not news yet.
  assert.deepStrictEqual(decideAlerts(obs({}), obs({ c1: finished(LOOK_SEC, { running: true, finishedRuns: 0 }) }),
    {}, NOW, PREV_AT).alerts, []);
});

test('the first tick (no recorded look-time) announces nothing, whatever second the chat was made in', () => {
  for (const createdAt of [LOOK_SEC - 1, LOOK_SEC, Math.floor(NOW / 1000)]) {
    assert.deepStrictEqual(decideAlerts(obs({}), obs({ c1: finished(createdAt) }), {}, NOW, 0).alerts, [],
      `prevAt 0, createdAt ${createdAt}`);
    assert.deepStrictEqual(decideAlerts(obs({}), obs({ c1: finished(createdAt) }), {}, NOW).alerts, [],
      `prevAt left out, createdAt ${createdAt}`);
  }
  assert.deepStrictEqual(decideAlerts(null, obs({ c1: finished(LOOK_SEC) }), {}, NOW, PREV_AT).alerts, [],
    'no previous observation at all');
});

test('a chat the last look held that finishes is announced as before, once; one it held unchanged is not news', () => {
  const running = obs({ c1: { running: true, finishedRuns: 0, title: 'Quick question', createdAt: LOOK_SEC } });
  assert.deepStrictEqual(said(decideAlerts(running, obs({ c1: finished(LOOK_SEC) }), {}, NOW, PREV_AT).alerts),
    [['chat_finished', 'c1', 'chat:c1:1']]);
  // Already finished when the last look held it, and unchanged since: nothing to say, whatever its second.
  assert.deepStrictEqual(decideAlerts(obs({ c1: finished(LOOK_SEC) }), obs({ c1: finished(LOOK_SEC) }),
    {}, NOW, PREV_AT).alerts, []);
});
