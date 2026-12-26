'use strict';
// A message that the daemon queues for a reason (`still`) leaves the queue when that is over, without a word: the
// other sessions are told to go on only while their stop stands (lib/accountgoon.js). It is asked right before each look
// at the gates, so what is typed was wanted a moment ago.
//
// enqueueSend and pumpQueue, lifted. The gate, tmux and the pane are stubs. No daemon, no tmux.

const { test, after } = require('node:test');
const assert = require('node:assert');
const crypto = require('node:crypto');
require('./no-owner-contact');
const { lift } = require('./appd-lift');
const typing = require('../lib/typing');

const unhandled = [];
process.on('unhandledRejection', (e) => { unhandled.push(e); });
after(() => { assert.deepEqual(unhandled, []); });

/** The queue of one session, with somebody's draft in its box while [holds] says so. `did`: what happened, in order. */
function session() {
  const q = { entries: [], pumping: false, timer: null, blockedBy: null, lastError: null, deliveredAt: 0 };
  const box = { q, did: [], logs: [], settled: [], holds: '', dialog: false, lands: () => null };
  const { fns } = lift(['pumpQueue', 'enqueueSend', 'failSend'], {
    crypto, typing, log: (l) => { box.logs.push(String(l)); }, queueFor: () => q, sendQueues: new Map([['s', q]]),
    sessionBorn: { get: () => 1_700_000_000 }, sessionExists: async () => true, transcriptPath: () => null, transcriptSize: () => null,
    checkGates: async () => {
      box.did.push('gate');
      return { idle: true, lastKind: 'assistant', noTurnYet: false, paneWhy: box.dialog ? 'modal' : null, paneSide: false, starting: false, composer: !box.shell, shell: !!box.shell,
        shellMode: false, sessionState: { state: 'idle' }, transcript: null, composerHolds: box.holds, composerEmpty: !box.holds, lines: [] };
    },
    armQueueTimer: () => { }, shellAlone: async () => false, unmarkedHeld: new Map(), draftHeld: new Set(), humanSpokeSince: async () => false, familyProbe: null,
    lastPastedText: () => null, liveKeysAgoMs: () => null, LIVE_KEYS_WINDOW_MS: 3000, EMPTY_BOX_WAIT_MS: 60_000,
    EMPTY_BOX_GAVE_UP: 'gave up', EMPTY_BOX_RENAME_GAVE_UP: 'gave up', deliveryShownUp: () => true, noteOwnPrompt: () => { },
    noteTypedSend: () => { }, noteIntoDraft: () => { }, clearIntoDraft: () => { }, unseenDelivery: new Map(),
    sendTextToPane: async (_, text, { typed }) => { box.did.push(typed ? `${text}: Enter` : text); return box.lands() || { ok: true, submitted: true }; },
  }, { constants: ['SEND_SESSION_ENDED', 'SEND_SESSION_REPLACED'] });
  /** The daemon's own message, for as long as [still] says so. */
  box.queued = (still, send) => fns.enqueueSend('s', 'go on', { automated: true, kind: 'goOn', bareCaret: true, still, send, onSettle: (v) => { box.settled.push(v); } });
  box.said = (text) => fns.enqueueSend('s', text);
  box.pass = (name = 's') => fns.pumpQueue(name);
  return box;
}

test('one that is still wanted is typed, and it was asked right before the look at the gates', async () => {
  const s = session();
  const out = await s.queued(async () => { s.did.push('still?'); return true; });
  assert.deepEqual([out.delivered, s.did], [true, ['still?', 'gate', 'go on']]);
});

test('one that is not wanted any more leaves without a word, and what is behind it goes', async () => {
  const s = session();
  const out = await s.queued(async () => false);
  assert.deepEqual([out.delivered, out.dropped, s.did, s.settled.length], [false, 'gone', [], 1]);
  s.holds = 'a draft';
  let wanted = true;
  await s.queued(async () => wanted);
  assert.equal(s.q.blockedBy, 'draft');
  const next = s.said('from its person');
  await next;
  s.holds = '';
  wanted = false;
  await s.pass();
  assert.deepEqual(s.did.filter((d) => d !== 'gate'), ['from its person']);
  assert.deepEqual([s.q.entries.length, s.q.lastError, s.settled.map((v) => v.dropped)], [0, null, ['gone', 'gone']]);
  assert.doesNotMatch(s.logs.join('\n'), /dropped|gave up|wrap-up/);
});

test('it is asked at every pass while something holds it', async () => {
  const s = session();
  let asked = 0;
  s.holds = 'a draft';
  await s.queued(async () => { asked++; return true; });
  await s.pass();
  await s.pass();
  assert.deepEqual([asked, s.q.entries.length], [3, 1]);
  s.holds = '';
  await s.pass();
  assert.deepEqual([asked, s.did.at(-1), s.q.entries.length], [4, 'go on', 0]);
});

test('it is told what the session is called by then', async () => {
  const s = session();
  const names = [];
  s.holds = 'a draft';
  await s.queued(async (_, name) => { names.push(name); return true; });
  await s.pass('renamed');                       // a rename takes the queue along
  assert.deepEqual(names, ['s', 'renamed']);
});

test('taken out of the queue while it was asked: the message behind it is not taken for it', async () => {
  const s = session();
  s.holds = 'a draft';
  let goes = false;
  await s.queued(async () => { if (goes) s.q.entries.shift(); return !goes; });
  await s.said('from its person');
  s.holds = '';
  goes = true;
  await s.pass();
  assert.deepEqual([s.did.filter((d) => d !== 'gate'), s.q.entries.length], [['from its person'], 0]);
});

test('a dialog takes the pane before its Enter: it is in the box then, and gets that once the dialog is answered', async () => {
  for (const over of [false, true]) {
    const s = session();
    const asked = [];
    let wanted = true;
    s.lands = () => { s.lands = () => null; s.dialog = true; s.holds = 'go on'; return { ok: true, held: { why: 'a dialog', blockedBy: 'modal' } }; };
    await s.queued(async (entry) => { asked.push(!!entry.typedInBox); return wanted; });
    assert.deepEqual([s.q.entries.length, s.q.blockedBy], [1, 'modal']);
    await s.pass();
    assert.deepEqual(s.did.filter((d) => d !== 'gate'), ['go on'], 'nothing is typed into the dialog');
    s.dialog = false;
    wanted = !over;                              // its person has answered, and may have said more than that
    await s.pass();
    assert.deepEqual(s.did.filter((d) => d !== 'gate'), over ? ['go on'] : ['go on', 'go on: Enter']);
    assert.deepEqual([asked, s.q.entries.length, s.settled.length], [[false, true, true], 0, 1]);
  }
});

test('in the box with somebody\'s words behind it, it waits like any other', async () => {
  const s = session();
  s.lands = () => { s.lands = () => null; s.holds = 'go on and look at the logs, too'; return { ok: true, held: { why: 'a dialog', blockedBy: 'modal' } }; };
  await s.queued(async () => true);
  await s.pass();
  assert.deepEqual([s.did.filter((d) => d !== 'gate'), s.q.entries.length, s.q.blockedBy], [['go on'], 1, 'draft']);
});

test('one with a `send` of its own is typed by that, and its Enter after a dialog is given by that as well', async () => {
  const s = session();
  const lands = [{ ok: true, submitted: false, held: { why: 'a dialog', blockedBy: 'modal' } }, { ok: true, submitted: true }];
  const send = async (name, text, { typed }) => { s.did.push([name, text, typed]); return lands.shift(); };
  await s.queued(async () => true, send);
  assert.deepEqual([s.q.entries.length, s.q.blockedBy], [1, 'modal']);
  await s.pass('renamed');
  assert.deepEqual(s.did.filter((d) => d !== 'gate'), [['s', 'go on', false], ['renamed', 'go on', true]]);
  assert.deepEqual([s.q.entries.length, s.q.lastError, s.settled.map((v) => v.delivered)], [0, null, [true]]);
});

test('left untyped by that, it leaves without a word, whatever is in front there, and what is behind it goes', async () => {
  for (const shell of [false, true]) {
    const s = session();
    s.holds = 'a draft';
    await s.queued(async () => true, async () => { s.did.push('its own'); s.shell = false; return { untyped: true }; });
    await s.said('from its person');
    Object.assign(s, { holds: '', shell });
    await s.pass();
    assert.deepEqual(s.did.filter((d) => d !== 'gate'), ['its own', 'from its person']);
    assert.deepEqual([s.q.entries.length, s.q.lastError, s.settled.map((v) => [v.delivered, v.dropped])], [0, null, [[false, 'gone']]]);
    assert.doesNotMatch(s.logs.join('\n'), /failed|refusing|not sent/);
  }
});
