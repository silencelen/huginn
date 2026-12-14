'use strict';
// lib/transcript.js: a peer's message is drawn as ONE note on a cold open,
// whatever Claude Code did with its hop-chain, and each message keeps its own.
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
// Blind keys make two DIFFERENT messages with the same words from the same
// sender (sent from two turns, so with different hop-chains) look alike, so
// each pairing is used once: a remove or a `user` record takes the key it
// matched, and a remove leaves none behind (it is that message's last record).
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
const H1 = '3f9a0c1d2e4b5a69';
const BODY = 'the build for round 4 is green';
/** The peer's message: with the hop-chain (its enqueue) or without (its remove). */
const block = (hops = null, body = BODY) => `<cross-session-message from="uds:/tmp/cc-socks/1.sock"${
  hops ? ` hop-chain="${hops}"` : ''} from-name="peer" from-mode="auto">\n${body}\n</cross-session-message>`;

let tmp;
before(() => { tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'transcript-peer-hop-')); });
after(() => { if (tmp) fs.rmSync(tmp, { recursive: true, force: true }); });
let n = 0;
function write(records) {
  const file = path.join(tmp, `t${++n}.jsonl`);
  fs.writeFileSync(file, records.map((r) => JSON.stringify(r)).join('\n') + '\n');
  return file;
}
const notesOf = (records, opts = {}) => readTranscript(write(records), { limit: 50, ...opts }).events.filter((e) => e.peer);
const prompt = { type: 'user', message: { content: 'lead the round' }, origin: { kind: 'human' }, promptSource: 'typed', timestamp: STAMP, sessionId: SID };
const answer = (text = 'on it') => ({ type: 'assistant', message: { model: 'claude-opus-5-5', content: [{ type: 'text', text }] }, timestamp: STAMP, sessionId: SID });
const op = (operation, content, extra = {}) => ({
  type: 'queue-operation', operation, timestamp: STAMP, sessionId: SID, ...(content === undefined ? {} : { content }), ...extra,
});
const absorbed = (content) => op('remove', content, { reason: 'absorbed_mid_turn' });
const userRecord = (text) => ({
  type: 'user',
  message: { role: 'user', content: `Another Claude session sent a message:\n${text}\n\nThis came from another Claude session.` },
  isMeta: true,
  origin: { kind: 'peer', from: 'uds:/tmp/cc-socks/1.sock', verifiedPeerPid: 1, name: 'peer', fromMode: 'auto', body: BODY },
  promptSource: 'system',
  timestamp: STAMP,
  sessionId: SID,
});

// ---- one message, one note -------------------------------------------------------------

test('enqueued with its hop-chain, absorbed by a remove without it: a cold open draws one note', () => {
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), absorbed(block()), answer()]);
  assert.equal(notes.length, 1, JSON.stringify(notes.map((e) => e.text)));
  assert.equal(notes[0].peer.name, 'peer');
  assert.ok(notes[0].text.includes(BODY));
});

test('taken by a dequeue, its user record carrying the hop-chain: one note, the queue\'s, with its sender and words', () => {
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), op('dequeue'), userRecord(block(HOPS)), answer()]);
  assert.equal(notes.length, 1, JSON.stringify(notes.map((e) => e.text)));
  assert.deepEqual([notes[0].kind, notes[0].peer.name, notes[0].peer.pid], ['system', 'peer', 1]);
  assert.equal(notes[0].text, `Message from peer: ${BODY}`);
  assert.equal(notes[0].body, BODY);
});

test('taken by a dequeue, its user record without the hop-chain: one note', () => {
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), op('dequeue'), userRecord(block()), answer()]);
  assert.equal(notes.length, 1, JSON.stringify(notes.map((e) => e.text)));
});

test('nothing looser: a different message from the same peer is still a note of its own', () => {
  const other = 'the build for round 5 is red';
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), absorbed(block(null, other)), answer()]);
  assert.equal(notes.length, 2, 'the second message, whose enqueue is not in the window, is drawn from its remove');
  assert.ok(notes[1].text.includes(other));
});

// ---- twins: the same words from two turns, each pairing used once ---------------------------

test('twins, the window beginning after the first enqueue: both absorbed, two notes', () => {
  const notes = notesOf([prompt, op('enqueue', block(HOPS)), answer(), absorbed(block()), absorbed(block()), answer('done')]);
  assert.equal(notes.length, 2, 'each message leaves one note');
});

test('twins through a real cold window (the first enqueue scrolled off the top): two notes at every page size', () => {
  const recs = [prompt, op('enqueue', block(H1)), answer('x'.repeat(300 * 1024)), op('enqueue', block(HOPS)), answer(),
    absorbed(block()), absorbed(block())];
  for (let k = 0; k < 20; k++) recs.push(answer(`step ${k}`));
  const file = write(recs);
  for (const limit of [24, 26, 30, 40]) {
    assert.equal(readTranscript(file, { limit }).events.filter((e) => e.peer).length, 2, `limit ${limit}`);
  }
});

test('twins: the first absorbed (a remove), the second dequeued later (its user record): two notes', () => {
  const notes = notesOf([prompt, absorbed(block()), answer(), op('dequeue'), userRecord(block(HOPS)), answer('done')]);
  assert.equal(notes.length, 2, 'the dequeued message is drawn too');
});

test('twins read live, page by page: one note per message', () => {
  const file = write([prompt, op('enqueue', block(H1)), answer()]);
  const first = readTranscript(file, { limit: 50 });
  fs.appendFileSync(file, [op('enqueue', block(HOPS)), absorbed(block()), absorbed(block()), answer('done')]
    .map((r) => JSON.stringify(r)).join('\n') + '\n');
  const next = readTranscript(file, { offset: first.nextOffset, limit: 50 });
  assert.equal(first.events.filter((e) => e.peer).length + next.events.filter((e) => e.peer).length, 2);
});
