'use strict';
// A chat's turn after an account switch: since when Claude Code takes the option that lets it go on, how a refusal is
// told from everything else, and what a chat on a device and a Round's run say of one.
// (The same in a real daemon, chats on the server: routes-chat-account-switch.test.js.)

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const { lift } = require('./appd-lift');
const { takesAccountSwitch } = require('../lib/runtime');
const accountStop = require('../lib/accountstop');
const Q = require('../lib/chatqueue');

const FLAG = '--allow-account-switch';
// Put together from the program's own words; the whole sentence was not seen.
const BEFORE_IT_BEGAN = 'This session was started with sam.placeho@example.org, and this run would send its history using '
  + `kim.placeho@example.net. To continue on the current sign-in, add ${FLAG} (same session) or --fork-session (a copy).`;
const RECORD = JSON.parse(fs.readFileSync(path.join(__dirname, 'fixtures', 'transcripts', 'account-refused.jsonl'), 'utf8').trim().split('\n').pop());
const IN_ITS_MIDDLE = RECORD.message.content[0].text;
const said = (text, extra = {}) => ({ type: 'assistant', message: { model: 'claude-opus-5-6', content: [{ type: 'text', text }] }, ...extra });
const failed = (extra) => ({ type: 'result', is_error: true, num_turns: 0, ...extra });

test('Claude Code takes the option from 2.1.341 on, and an unknown version counts as an older one', () => {
  for (const v of ['2.1.341', '2.1.341+build.2', '2.1.342-beta', '2.1.355', '2.2.0', '3.0.0']) assert.equal(takesAccountSwitch(v), true, v);
  // One before 2.1.341 itself may have been made without it.
  for (const v of ['2.1.340', '2.1.341-beta', '2.1.341-beta.1', '2.0.399', '1.9.999', 'unknown', '', null, undefined]) assert.equal(takesAccountSwitch(v), false, String(v));
});

test('a refusal over the account is told from an answer that speaks of one, and from every other failure', () => {
  for (const ev of [
    failed({ errors: [BEFORE_IT_BEGAN] }),
    failed({ errors: ['This session was started with an API key, and this run would send its history using kim.placeho@example.net. To continue in a copy on the current sign-in, add --fork-session.'] }),
    failed({ result: IN_ITS_MIDDLE }),
    { type: 'assistant', message: RECORD.message, is_api_error_message: true, api_error: RECORD.apiError },
  ]) assert.equal(accountStop.refusesRun(ev), true, JSON.stringify(ev));
  for (const ev of [
    said(IN_ITS_MIDDLE),
    { type: 'result', is_error: false, result: BEFORE_IT_BEGAN },
    said('API Error: Overloaded', { is_api_error_message: true }),
    failed({ errors: ['No conversation found with session ID: 11111111-2222-4333-8444-555555555555'] }),
    failed({ result: "You've hit your session limit · resets 10:10pm" }),
    failed({ errors: [null, 7] }), failed({ errors: 'none' }), failed({}),
    { type: 'system', subtype: 'init' },
  ]) assert.equal(accountStop.refusesRun(ev), false, JSON.stringify(ev));
  assert.equal(accountStop.refusedResume(`claude exited 1: ${BEFORE_IT_BEGAN}`), true);
  for (const why of [`claude exited 1: error: unknown option '${FLAG}'`, 'claude exited 1', '', null]) assert.equal(accountStop.refusedResume(why), false, String(why));
});

/** One run of a chat [meta] from its [events] to its end; what the chat holds afterwards. */
function runOf(meta, events, { remote = null, supported = true, failureText = null } = {}) {
  const chat = { id: 'c1', pending: [], ...meta };
  const store = [];
  const filed = [];
  const started = [];
  const journal = [];
  const { fns } = lift(['Run', 'handleClaudeEvent', 'toolInputDigest', 'isSessionId', 'refusedWord', 'noteRefused', 'settleRun'], {
    accountStop,
    activeRuns: new Map(),
    log: (line) => { journal.push(line); },
    appendMsg: (id, rec) => { store.push(rec); },
    loadMeta: () => structuredClone(chat),
    saveMeta: (m) => { Object.assign(chat, structuredClone(m)); },
    updateMeta: (id, fn) => { fn(chat); return chat; },
    humanizeUserText: (t) => t,
    ranOnLabel: () => null,
    noteRunStall: () => false,
    accountSwitchSupported: () => supported,
    drainPending: Q.drainPending,
    takePending: Q.takePending,
    startQueuedRun: (m, text) => { started.push(text); },
    roundRunFailure: () => null,
    finishRoundRun: (m, failure) => { filed.push(failure); },
  }, { constants: ['isLocalFamily'] });
  const run_ = new fns.Run('c1');
  Object.assign(run_, { sent: 'what is new?', resumes: true, remote });
  for (const ev of events) fns.handleClaudeEvent(chat, run_, ev);
  fns.settleRun(run_, { exitCode: 1, failureText });
  const everything = JSON.stringify([chat, store, run_.buffer, journal]);
  assert.doesNotMatch(everything, /placeho/, 'no account is named');
  return { chat, store, filed, started, notes: (chat.closingNotes || []).map((n) => n.text) };
}

const START_ANEW = 'To go on under the account in use now, start a new chat. To go on in this one, switch back to the account it was started with.';

test('a chat on a device does not promise that the next message goes on: its `claude` is not started here', () => {
  const pending = [{ text: 'and one more thing', ts: 1 }];
  for (const how of [[[failed({ errors: [BEFORE_IT_BEGAN] })]], [[], { failureText: `claude exited 1: ${BEFORE_IT_BEGAN}` }]]) {
    const r = runOf({ pending }, how[0], { remote: { deviceId: 'd' }, ...how[1] });
    assert.deepEqual(r.notes, ['2 messages you sent were not delivered, because this conversation was started with another account.\n\n'
      + `“what is new?”\n\n“and one more thing”\n\nNothing was sent to Claude. ${START_ANEW}`]);
    assert.deepEqual([r.started, r.chat.pending, r.chat.lastSnippet], [[], [], 'Not sent: this conversation was started with another account.']);
  }
  const stopped = [said('I have begun.'), { ...said(IN_ITS_MIDDLE), is_api_error_message: true }, failed({ result: IN_ITS_MIDDLE })];
  const r = runOf({ pending }, stopped, { remote: { deviceId: 'd' } });
  assert.deepEqual(r.notes, [`Claude's answer stops here, because the account changed while it was working. What you sent since was not delivered.\n\n“and one more thing”\n\n${START_ANEW}`]);
  assert.deepEqual(r.store.filter((m) => m.type === 'assistant').map((m) => m.text), ['I have begun.'], 'its page is this store');
});

test('a chat on the server says that the next message goes on, unless the option was there and did not help', () => {
  const refusal = [failed({ errors: [BEFORE_IT_BEGAN] })];
  assert.match(runOf({}, refusal).notes[0], /Nothing was sent to Claude\. Send it again if you still want it\. The next message goes on under the account in use now, and the conversation so far is sent with it\.$/);
  assert.ok(runOf({}, refusal, { supported: false }).notes[0].endsWith(START_ANEW));
});

test('a Round files why its run ended, once, and leaves no note', () => {
  const r = runOf({ roundId: 'r1' }, [failed({ errors: [BEFORE_IT_BEGAN] })]);
  assert.deepEqual([r.filed, r.notes], [[null], []]);
  assert.equal(r.store.find((m) => m.type === 'result').errorText, 'Not sent: this conversation was started with another account.');
});
