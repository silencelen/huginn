'use strict';
// lib/ccqueue.js: a peer message's removal is paired with its enqueue.
//
// Claude Code writes a peer's message, `<cross-session-message from="…"
// hop-chain="…" from-name="…" from-mode="…">`, WITH the hop-chain attribute on
// its `enqueue` and WITHOUT it on the `remove` that takes it (reason
// absorbed_mid_turn). Matched by exact text, the remove found nothing and was
// let pass (a system item), the peer message stayed as a phantom, and the next
// `dequeue` (which names no message) was paired with it instead of the typed
// message Claude Code really took: that one stayed listed, certain and
// editable, and they piled up.
//
// Nothing else is matched more loosely: only that attribute, only in a peer tag
// that opens the text. The tails are shaped like real ones (ccqueue-tail.js);
// every name in them is made up. Filesystem only, in scratch directories.

const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');
const kit = require('./ccqueue-tail');

const SID = '00000000-0000-4000-8000-0000000000c7';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const NOW = T0 + 6 * 3600_000;
const RUNNING = { state: 'running', stateSinceMs: T0 };
const HOPS = '3f9a0c1d2e4b5a69,8c7d6e5f4a3b2c1d';

/** A peer's message as Claude Code queues it: with the hop-chain (its enqueue) or without (its remove). */
const peerMsg = (k, hops = null, name = 'peer') => `<cross-session-message from="uds:/tmp/cc-socks/1.sock"${
  hops ? ` hop-chain="${hops}"` : ''} from-name="${name}" from-mode="auto">\nround ${k}: the build is green\n</cross-session-message>`;

const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });
function scratchFile() {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'ccqueue-hop-chain-'));
  dirs.push(d);
  return path.join(d, 's.jsonl');
}
const tail = () => kit.tail({ sid: SID, t0: T0 });
const tracker = () => new cq.QueueTracker({ now: () => NOW });
/** The tail written out and read by a fresh tracker from its first byte. */
function look(t) {
  const file = scratchFile();
  kit.write(file, t);
  const tr = tracker();
  const w = tr.poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  return { tr, w };
}

// ---- the pairing ---------------------------------------------------------------------

test('a peer message enqueued with its hop-chain and removed without it leaves nothing queued', () => {
  const t = tail().prompt('run the round').toolRound()
    .enqueue(peerMsg(1, HOPS)).toolRound(600).remove(peerMsg(1), 'absorbed_mid_turn');
  const { tr, w } = look(t);
  assert.deepEqual(tr.items('s'), [], 'the peer message left with its remove');
  assert.deepEqual([w.count, w.certain], [0, true]);
});

test('a typed message queued after it and then taken by the dequeue: no phantom left, the typed one not kept', () => {
  const t = tail().prompt('run the round').toolRound()
    .enqueue(peerMsg(1, HOPS)).toolRound(600).remove(peerMsg(1), 'absorbed_mid_turn')
    .enqueue('also run the linter').dequeue().prompt('also run the linter').toolRound();
  const { tr, w } = look(t);
  assert.deepEqual(tr.items('s'), [], 'nothing left in the replay');
  assert.deepEqual(w.items, [], 'the typed message Claude Code took is not listed');
  assert.deepEqual([w.count, w.certain], [0, true]);
});

test('a busy lead: a peer message absorbed and a typed message taken every round, nothing piles up', () => {
  const t = tail().prompt('lead the rounds');
  for (let k = 0; k < 12; k++) {
    t.toolRound().enqueue(peerMsg(k, HOPS)).toolRound(400).remove(peerMsg(k), 'absorbed_mid_turn')
      .enqueue(`round ${k}: and check the docs`).dequeue().prompt(`round ${k}: and check the docs`);
  }
  const { tr, w } = look(t);
  assert.deepEqual(tr.items('s'), []);
  assert.deepEqual([w.count, w.certain], [0, true], 'every round left the queue empty');
});

test('the removal is a delivery of that item, which kept the text it was queued with', () => {
  const file = scratchFile();
  const t = tail().prompt('go').toolRound().enqueue(peerMsg(1, HOPS));
  kit.write(file, t);
  const tr = tracker();
  tr.poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  const [peer] = tr.items('s');
  assert.ok(peer && peer.system, 'the peer message is queued, as a system item');
  assert.equal(peer.text, peerMsg(1, HOPS), 'its text as Claude Code wrote it, hop-chain and all');
  t.toolRound(600).remove(peerMsg(1), 'absorbed_mid_turn');
  kit.write(file, t);   // the same lines and more: the tracker reads on
  tr.poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  assert.deepEqual(tr.items('s'), []);
  assert.equal(tr.departed('s', peer.id), 'delivered');
});

test('both ways round: an enqueue without the hop-chain is paired with a remove that has it', () => {
  const t = tail().prompt('go').toolRound()
    .enqueue(peerMsg(2)).toolRound(300).remove(peerMsg(2, HOPS), 'absorbed_mid_turn')
    .enqueue('and then the tests').dequeue().prompt('and then the tests');
  const { tr, w } = look(t);
  assert.deepEqual(tr.items('s'), []);
  assert.deepEqual([w.count, w.certain], [0, true]);
});

test('an exact remove takes its own item, not an earlier twin that differs only in its hop-chain', () => {
  const p1 = peerMsg(6, 'aaaa1111aaaa1111');
  const p2 = peerMsg(6, 'bbbb2222bbbb2222');
  const { tr, w } = look(tail().prompt('go').toolRound().enqueue(p1).enqueue(p2).toolRound(300).remove(p2, 'absorbed_mid_turn'));
  assert.deepEqual(tr.items('s').map((i) => i.text), [p1], 'the exact text is matched before the hop-chain-blind one');
  assert.equal(w.certain, true);
});

// ---- nothing else gets looser ------------------------------------------------------------

test('a typed message holding hop-chain="…" outside a leading peer tag is neither altered nor matched loosely', () => {
  const h = ` hop-chain="${HOPS}"`;
  const shapes = [
    (x) => `see <cross-session-message from="uds:/tmp/cc-socks/1.sock"${x}> in the log`,
    (x) => ` <cross-session-message from="uds:/tmp/cc-socks/1.sock"${x} from-name="peer">\nhi\n</cross-session-message>`,
    (x) => `the header said${x} and nothing more`,
  ];
  for (const shape of shapes) {
    const typed = shape(h);
    assert.equal(cq.isSystemText(typed), false, `a typed message: ${JSON.stringify(typed)}`);
    const { tr, w } = look(tail().prompt('go').enqueue(typed).popAll(shape('')));
    assert.deepEqual(tr.items('s').map((i) => i.text), [typed], 'still queued, its text as it was');
    assert.deepEqual(w.items.map((i) => i.text), [typed], 'drawn as it was queued');
    assert.equal(w.certain, false, 'a pull naming a typed message that is not there: not trusted');
  }
});

test('a peer tag is paired only when the hop-chain is in its opening tag and nothing else differs', () => {
  const h = ` hop-chain="${HOPS}"`;
  const pairs = [
    // the attribute's words in the body, not in the tag
    [`<cross-session-message from="uds:/tmp/cc-socks/1.sock" from-name="peer">\nthe header said${h}\n</cross-session-message>`,
      '<cross-session-message from="uds:/tmp/cc-socks/1.sock" from-name="peer">\nthe header said\n</cross-session-message>'],
    // another attribute differs as well
    [peerMsg(3, HOPS), peerMsg(3, null, 'peer-2')],
    // another tag
    [`<cross-session-messages from="uds:/tmp/cc-socks/1.sock"${h}>\nhi\n</cross-session-messages>`,
      '<cross-session-messages from="uds:/tmp/cc-socks/1.sock">\nhi\n</cross-session-messages>'],
  ];
  for (const [queued, removed] of pairs) {
    const { tr, w } = look(tail().prompt('go').enqueue(queued).toolRound(300).remove(removed, 'absorbed_mid_turn'));
    assert.deepEqual(tr.items('s').map((i) => i.text), [queued], `not paired: ${JSON.stringify(removed)}`);
    assert.equal(w.certain, true, 'a system remove that names nothing queued is let pass; nothing typed is in doubt');
  }
});
