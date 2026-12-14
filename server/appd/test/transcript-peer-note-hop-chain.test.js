'use strict';
// lib/transcript.js: a peer's message is drawn as ONE note on a cold open,
// whatever Claude Code did with its hop-chain.
//
// Claude Code writes a peer's message, `<cross-session-message from="…"
// hop-chain="…" from-name="…" from-mode="…">`, WITH the hop-chain attribute on
// its queue `enqueue` and WITHOUT it on the `remove` that absorbs it into a
// running turn. The note drawn from the enqueue is remembered by a key; a cold
// open that holds the remove too looked that key up with the attribute missing,
// did not find it, and drew the message a second time. The keys are now
// hop-chain-blind by the queue tracker's own rule (lib/ccqueue.js pairText), on
// every side that meets: the enqueue, the remove, and the `user` record a
// dequeued message leaves, which relabels the queue's note.
//
// Every name here is made up; records are shaped like Claude Code's.

const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { readTranscript } = require('../lib/transcript');

const STAMP = '2026-12-01T10:00:00.000Z';
const SID = '00000000-0000-4000-8000-0000000000cb';
const HOPS = '3f9a0c1d2e4b5a69,8c7d6e5f4a3b2c1d';
const BODY = 'the build for round 4 is green';
/** The peer's message: with the hop-chain (its enqueue) or without (its remove). */
const block = (hops = null, body = BODY) => `<cross-session-message from="uds:/tmp/cc-socks/1.sock"${
  hops ? ` hop-chain="${hops}"` : ''} from-name="peer" from-mode="auto">\n${body}\n</cross-session-message>`;

let tmp;
before(() => { tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'transcript-peer-hop-')); });
after(() => { if (tmp) fs.rmSync(tmp, { recursive: true, force: true }); });
let n = 0;
function notesOf(records) {
  const file = path.join(tmp, `t${++n}.jsonl`);
  fs.writeFileSync(file, records.map((r) => JSON.stringify(r)).join('\n') + '\n');
  return readTranscript(file, { limit: 50 }).events.filter((e) => e.peer);
}
const prompt = { type: 'user', message: { content: 'lead the round' }, origin: { kind: 'human' }, promptSource: 'typed', timestamp: STAMP, sessionId: SID };
const answer = { type: 'assistant', message: { model: 'claude-opus-5-5', content: [{ type: 'text', text: 'on it' }] }, timestamp: STAMP, sessionId: SID };
const op = (operation, content, extra = {}) => ({
  type: 'queue-operation', operation, timestamp: STAMP, sessionId: SID, ...(content === undefined ? {} : { content }), ...extra,
});
const userRecord = (text) => ({
  type: 'user',
  message: { role: 'user', content: `Another Claude session sent a message:\n${text}\n\nThis came from another Claude session.` },
  isMeta: true,
  origin: { kind: 'peer', from: 'uds:/tmp/cc-socks/1.sock', verifiedPeerPid: 1, name: 'peer', fromMode: 'auto', body: BODY },
  promptSource: 'system',
  timestamp: STAMP,
  sessionId: SID,
});

test('enqueued with its hop-chain, absorbed by a remove without it: a cold open draws one note', () => {
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), op('remove', block(), { reason: 'absorbed_mid_turn' }), answer]);
  assert.equal(notes.length, 1, JSON.stringify(notes.map((e) => e.text)));
  assert.equal(notes[0].peer.name, 'peer');
  assert.ok(notes[0].text.includes(BODY));
});

test('taken by a dequeue, its user record carrying the hop-chain: one note, relabelled as before', () => {
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), op('dequeue'), userRecord(block(HOPS)), answer]);
  assert.equal(notes.length, 1, JSON.stringify(notes.map((e) => e.text)));
});

test('taken by a dequeue, its user record without the hop-chain: one note', () => {
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), op('dequeue'), userRecord(block()), answer]);
  assert.equal(notes.length, 1, JSON.stringify(notes.map((e) => e.text)));
});

test('nothing looser: a different message from the same peer is still a note of its own', () => {
  const other = 'the build for round 5 is red';
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), op('remove', block(null, other), { reason: 'absorbed_mid_turn' }), answer]);
  assert.equal(notes.length, 2, 'the second message, whose enqueue is not in the window, is drawn from its remove');
  assert.ok(notes[1].text.includes(other));
});
