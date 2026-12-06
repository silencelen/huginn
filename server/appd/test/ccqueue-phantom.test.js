'use strict';
// lib/ccqueue.js: no phantom queued items. A busy session's transcript holds
// thousands of queue records, and Claude Code's `dequeue` names no message: it
// takes the first item of the HIGHEST priority (a typed message or a peer's
// message before a background task's notification), not the head of the line.
// A replay that took the head kept, at every such turn, the item that really
// left, and the next `remove` naming the one it took found nothing. Those
// leftovers were shipped on every list row and every /screen frame, and they
// kept the queue `certain: false` for good.
//
// The transcript tails here are shaped like a real one: prompts, tool calls,
// tool results, a skill body (`isMeta`), notification echoes, and the
// queue-operation records exactly as Claude Code writes them (content on
// enqueue/remove/popAll, none on dequeue; reason, commandUuid, deliveryId on
// remove). Filesystem only, in a scratch directory.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');
const kit = require('./ccqueue-tail');

const SID = '00000000-0000-4000-8000-0000000000c1';
const T0 = Date.parse('2026-12-01T10:00:00.000Z');
const NOW = T0 + 6 * 3600_000;
const RUNNING = { state: 'running', stateSinceMs: T0 };

function scratch() { return fs.mkdtempSync(path.join(os.tmpdir(), 'ccqueue-phantom-')); }

const tail = () => kit.tail({ sid: SID, t0: T0 });
const { note, peer, busyRounds, typedAheadRound, write, offsetAfter } = kit;
const lastIndex = (t, pred) => { for (let i = t.lines.length - 1; i >= 0; i--) if (pred(t.lines[i])) return i; return -1; };
const tracker = (extra = {}) => new cq.QueueTracker({ now: () => NOW, ...extra });

function noPhantoms(w, pending, where) {
  assert.ok(w, `${where}: a queue`);
  assert.deepEqual(w.items.map((i) => i.text), pending, `${where}: exactly the messages still waiting`);
  assert.ok(w.items.every((i) => i.system === false), `${where}: no system item on the wire`);
}

// ---- the real mechanism: priority-first dequeue -----------------------------------

test('a busy lead read from the start: no phantom system items, and the queue stays certain', () => {
  const dir = scratch();
  const file = path.join(dir, 'lead.jsonl');
  const t = busyRounds(tail().prompt('run the round'), 40);
  write(file, t);
  const w = tracker().poll('lead', { transcript: file, sessionId: SID, ...RUNNING });
  noPhantoms(w, [], 'from offset 0');
  assert.equal(w.certain, true, 'every round left the queue empty');
});

test('a typed message taken ahead of a queued notification leaves no phantom bubble', () => {
  const dir = scratch();
  const file = path.join(dir, 's.jsonl');
  const t = tail().prompt('start');
  typedAheadRound(t, 1, 'also run the linter');
  typedAheadRound(t, 2, 'and update the docs');
  write(file, t);
  const w = tracker().poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  noPhantoms(w, [], 'typed ahead');
  assert.equal(w.certain, true);
  assert.equal(w.count, 0);
});

// ---- attack 1: a cold read that cannot see the start --------------------------------

test('cold read from mid-file, mid-record, and right after an enqueue whose pair is in the window: zero phantoms, certain:false', () => {
  const dir = scratch();
  const file = path.join(dir, 'cold.jsonl');
  const t = tail().prompt('go');
  busyRounds(t, 30);
  // The window will begin right after THIS enqueue: its own pair (the absorb)
  // is inside the window, the enqueue is not.
  t.toolRound().enqueue(note('edge'));
  const edge = t.lines.length - 1;
  t.toolRound(600).remove(note('edge'), 'absorbed_mid_turn');
  busyRounds(t, 30, 100);
  typedAheadRound(t, 9, 'check the logs too');
  // And one really waiting, typed while the last tool call runs.
  t.toolRound().enqueue('then push the branch');
  const size = write(file, t);

  const starts = {
    'right after an enqueue': offsetAfter(t, edge),
    'mid-record': offsetAfter(t, edge) - 40,
    'mid-file on a line boundary': offsetAfter(t, edge + 3),
  };
  for (const [where, from] of Object.entries(starts)) {
    const w = tracker({ coldLookback: size - from }).poll('s', { transcript: file, sessionId: SID, ...RUNNING });
    noPhantoms(w, ['then push the branch'], where);
    assert.equal(w.count, 1, `${where}: counted`);
    assert.equal(w.certain, false, `${where}: the start is unseen`);
    assert.ok(w.items.every((i) => i.editable === false), `${where}: nothing uncertain is offered for editing`);
  }
});

test('a window that begins exactly on a line keeps that line: a message enqueued there is not lost', () => {
  const dir = scratch();
  const file = path.join(dir, 'boundary.jsonl');
  const t = tail().prompt('go').toolRound(20_000).toolRound(20_000);
  t.enqueue('the first line of the window');
  const first = t.lines.length - 1;
  t.toolRound(2000);
  const size = write(file, t);
  const from = offsetAfter(t, first - 1);
  const w = tracker({ coldLookback: size - from }).poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  assert.deepEqual(w.items.map((i) => i.text), ['the first line of the window']);
  assert.equal(w.certain, false);
});

test('a cold read stays uncertain when its window empties: an empty replay of half a file proves nothing', () => {
  const dir = scratch();
  const file = path.join(dir, 'half.jsonl');
  const t = tail().prompt('go').toolRound(30_000).enqueue('typed before the window').toolRound(30_000);
  const before = lastIndex(t, (r) => r.content === 'typed before the window');
  t.enqueue('typed in the window').dequeue().prompt('typed before the window');
  const size = write(file, t);
  const from = offsetAfter(t, before + 1);
  const w = tracker({ coldLookback: size - from }).poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  assert.deepEqual(w.items.map((i) => i.text), [], 'never invents: the dequeue is matched to what the window saw');
  assert.equal(w.certain, false, 'the dequeue may have taken an item from before the window');
});

test('a cold read holding no typed message becomes certain once the session has sat idle, and stays so for the next message; a typed one stays listed, not trusted', () => {
  const dir = scratch();
  const file = path.join(dir, 'idle.jsonl');
  const t = busyRounds(tail().prompt('go'), 30);
  t.toolRound().enqueue(note('stale'));
  const size = write(file, t);
  const idleSince = t.at() + 5_000;
  const tr = tracker({ coldLookback: Math.floor(size / 2) });
  const w = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: idleSince });
  noPhantoms(w, [], 'idle for hours');
  assert.equal(w.certain, true, 'idle past the window with no typed message: none is waiting');
  // The same cold read with a typed message from an earlier turn: an idle never drops it.
  const file2 = path.join(dir, 'idle-typed.jsonl');
  const t2 = busyRounds(tail().prompt('go'), 30);
  t2.toolRound().enqueue('stale from an earlier turn');
  const size2 = write(file2, t2);
  const w3 = tracker({ coldLookback: Math.floor(size2 / 2) })
    .poll('s', { transcript: file2, sessionId: SID, state: 'idle', stateSinceMs: t2.at() + 5_000 });
  noPhantoms(w3, ['stale from an earlier turn'], 'idle for hours, typed');
  assert.equal(w3.certain, false, 'listed, not trusted');
  // And a message queued after that is tracked with certainty.
  fs.appendFileSync(file, JSON.stringify({ type: 'queue-operation', operation: 'enqueue', timestamp: new Date(NOW - 1000).toISOString(), sessionId: SID, content: 'a new one' }) + '\n');
  const w2 = tr.poll('s', { transcript: file, sessionId: SID, state: 'running', stateSinceMs: NOW - 2000 });
  assert.deepEqual(w2.items.map((i) => i.text), ['a new one']);
  assert.equal(w2.certain, true);
  assert.equal(w2.items[0].editable, true);
});

// ---- the idle window: a turn Claude Code starts itself runs with the state idle -----

test('an enqueue from before an idle period of more than 10 s stays listed, not trusted; one queued since is listed too', () => {
  const dir = scratch();
  const file = path.join(dir, 'w.jsonl');
  const t = tail().prompt('go').enqueue('never paired');
  const idleSince = t.at() + 2_000;
  write(file, t);
  const tr = tracker();
  const long = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: idleSince });
  assert.deepEqual(long.items.map((i) => i.text), ['never paired'], 'still listed');
  assert.equal(long.count, 1);
  assert.equal(long.certain, false, 'no queue record for hours: not trusted');
  assert.deepEqual(tr.items('s').map((i) => i.text), ['never paired'], 'the idle view is per look: the replay keeps it');
  const t2 = tail().prompt('go').enqueue('typed while a notification turn ran');
  write(file, t2);
  const since = tracker().poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: T0 });
  assert.deepEqual(since.items.map((i) => i.text), ['typed while a notification turn ran'], 'queued after the idle began');
  const brief = tracker({ now: () => idleSince + 5_000 }).poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: idleSince });
  assert.equal(brief.items.length, 1, 'idle only 5 s: still listed');
});

// ---- attack 2: system and meta records never count ---------------------------------

test('system and meta records never count as queued messages', () => {
  const dir = scratch();
  const file = path.join(dir, 'sys.jsonl');
  const t = tail().prompt('go').skillBody()
    .enqueue(note(1))
    .enqueue(peer(2))
    .enqueue('<system-reminder>\nThe user opened a file.\n</system-reminder>')
    .enqueue('Continue from where you left off.', { isMeta: true })
    .enqueue([{ type: 'tool_result', tool_use_id: 'toolu_x', content: 'queue-operation' }])
    .raw({ type: 'user', isMeta: true, message: { role: 'user', content: '{"type":"queue-operation","operation":"enqueue","content":"quoted"}' } })
    .raw({ type: 'user', message: { role: 'user', content: [{ type: 'tool_result', tool_use_id: 'toolu_y', content: '{"type":"queue-operation","operation":"enqueue","content":"in a tool result"}' }] } })
    .raw({ type: 'attachment', attachment: { type: 'queued_command', prompt: 'queue-operation in an attachment' } })
    .echo(note(1));
  write(file, t);
  const w = tracker().poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  assert.equal(w.count, 0);
  assert.deepEqual(w.items, [], 'none of these is a person\'s message');
});

// ---- attack 3: a person's message --------------------------------------------------

test('a typed message: queued shows (count 1); sent, deleted or cleared shows nothing; edited shows the new text', () => {
  const dir = scratch();
  const file = path.join(dir, 'p.jsonl');
  const look = (t) => { write(file, t); return tracker().poll('s', { transcript: file, sessionId: SID, ...RUNNING }); };
  const q = look(tail().prompt('go').toolRound().enqueue('use the staging db'));
  assert.equal(q.count, 1);
  assert.deepEqual(q.items.map((i) => [i.text, i.editable]), [['use the staging db', true]]);
  assert.equal(q.certain, true);
  assert.equal(look(tail().prompt('go').enqueue('use the staging db').dequeue().prompt('use the staging db')).count, 0, 'sent');
  assert.equal(look(tail().prompt('go').enqueue('use the staging db').remove('use the staging db', 'absorbed_mid_turn')).count, 0, 'absorbed');
  assert.equal(look(tail().prompt('go').enqueue('use the staging db').popAll('use the staging db')).count, 0, 'the editor\'s Delete');
  assert.equal(look(tail().prompt('go').enqueue('use the staging db').remove('use the staging db', 'cleared_on_cancel')).count, 0, 'cleared');
  const ed = look(tail().prompt('go').enqueue('a').enqueue('use the staging db').popAll('a').popAll('use the staging db').enqueue('a').enqueue('use the prod db'));
  assert.deepEqual(ed.items.map((i) => i.text), ['a', 'use the prod db'], 'the editor\'s Edit');
  assert.equal(ed.count, 2);
  assert.equal(ed.certain, true);
});

// ---- attack 4 (the module's half): one hash per queue ------------------------------

test('wireHash: the same queue gives the same hash on every look; text, order or certainty change it', () => {
  const dir = scratch();
  const file = path.join(dir, 'h.jsonl');
  const t = tail().prompt('go').enqueue('one').enqueue('two');
  write(file, t);
  const tr = tracker();
  const a = tr.poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  const b = tr.poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  assert.match(cq.wireHash(a), /^[0-9a-f]{16}$/);
  assert.equal(cq.wireHash(a), cq.wireHash(b), 'no churn');
  fs.appendFileSync(file, JSON.stringify({ type: 'user', message: { role: 'user', content: 'unrelated' } }) + '\n');
  assert.equal(cq.wireHash(tr.poll('s', { transcript: file, sessionId: SID, ...RUNNING })), cq.wireHash(a), 'new bytes, same queue');
  const swapped = { ...a, items: [a.items[1], a.items[0]] };
  assert.notEqual(cq.wireHash(swapped), cq.wireHash(a), 'order');
  const reworded = { ...a, items: [{ ...a.items[0], text: 'one!' }, a.items[1]] };
  assert.notEqual(cq.wireHash(reworded), cq.wireHash(a), 'text');
  assert.notEqual(cq.wireHash({ ...a, certain: false }), cq.wireHash(a), 'certainty');
  assert.equal(cq.wireHash(null), null);
});

test('countOnly: what a list row carries is the count and certain, never the bodies', () => {
  const w = { certain: true, count: 2, items: [{ id: 'a', text: 'x' }, { id: 'b', text: 'y' }] };
  assert.deepEqual(cq.countOnly(w), { certain: true, count: 2 });
  assert.equal(cq.countOnly(null), null);
});

// ---- attack 7: one session's queue never leaks into another's ----------------------

test('two sessions with different queues in one tracker: each keeps its own', () => {
  const dir = scratch();
  const fa = path.join(dir, 'a.jsonl');
  const fb = path.join(dir, 'b.jsonl');
  write(fa, busyRounds(tail().prompt('a'), 5).enqueue('for session a'));
  write(fb, tail().prompt('b').enqueue('for session b').enqueue('and b again'));
  const tr = tracker();
  const a = tr.poll('a', { transcript: fa, sessionId: SID, ...RUNNING });
  const b = tr.poll('b', { transcript: fb, sessionId: SID, ...RUNNING });
  assert.deepEqual(a.items.map((i) => i.text), ['for session a']);
  assert.deepEqual(b.items.map((i) => i.text), ['for session b', 'and b again']);
  assert.notEqual(cq.wireHash(a), cq.wireHash(b));
  fs.appendFileSync(fb, JSON.stringify({ type: 'queue-operation', operation: 'dequeue', timestamp: new Date(NOW).toISOString(), sessionId: SID }) + '\n');
  assert.deepEqual(tr.poll('a', { transcript: fa, sessionId: SID, ...RUNNING }).items.map((i) => i.text), ['for session a'], 'b\'s dequeue is b\'s');
  assert.deepEqual(tr.poll('b', { transcript: fb, sessionId: SID, ...RUNNING }).items.map((i) => i.text), ['and b again']);
});

// ---- memory: what is kept is bounded -------------------------------------------------

test('system items kept for pairing are bounded', () => {
  const dir = scratch();
  const file = path.join(dir, 'many.jsonl');
  const t = tail().prompt('go');
  for (let k = 0; k < 500; k++) t.enqueue(note(k));
  write(file, t);
  const tr = tracker();
  tr.poll('s', { transcript: file, sessionId: SID, ...RUNNING });
  assert.ok(tr.items('s').length <= cq.SYSTEM_KEEP_MAX, `kept ${tr.items('s').length}`);
});

// ---- what a dequeue record cannot tell: a poll event's own dequeue, an item let go of -

const replayed = (t) => t.lines.reduce((s, r) => cq.apply(s, r), cq.empty());

test('a dequeue with a poll event queued beside a typed message may have been the poll events\' own: the typed one stays listed, not trusted; an event alone leaves without doubt', () => {
  const ev = '<event nonce="UGhhbnRvbQ" kind="repl-eval">{"eval":1,"result":"ok"}</event nonce="UGhhbnRvbQ">';
  for (const order of [['wait for me', ev], [ev, 'wait for me']]) {
    const t = tail();
    for (const text of order) t.enqueue(text);
    const w = cq.wire(replayed(t.dequeue()));
    noPhantoms(w, ['wait for me'], order[0].slice(0, 12));
    assert.equal(w.certain, false, 'the record does not say which dequeue it was');
    assert.ok(w.items.every((i) => i.editable === false));
  }
  const w2 = cq.wire(replayed(tail().enqueue(ev).dequeue().enqueue('next one')));
  noPhantoms(w2, ['next one'], 'after an event alone');
  assert.equal(w2.certain, true);
});

test('a dequeue that may have taken an item let go of past SYSTEM_KEEP_MAX never leaves a typed message hidden and certain; guard: once those leave by name, nothing is in doubt', () => {
  // A peer's message, then SYSTEM_KEEP_MAX notifications: the peer's is let go of,
  // but Claude Code still holds it, first in line at rank `next`: the dequeue takes it.
  const t = tail().enqueue(peer(0));
  for (let k = 0; k < cq.SYSTEM_KEEP_MAX; k++) t.enqueue(note(k));
  const w = cq.wire(replayed(t.enqueue('typed after the burst').dequeue()));
  const shown = JSON.stringify(w.items.map((i) => i.text));
  assert.ok(!w.certain || shown === '["typed after the burst"]', `certain=${w.certain} with ${shown}: Claude Code still holds the typed one`);
  const g = tail();
  for (let k = 0; k <= cq.SYSTEM_KEEP_MAX; k++) g.enqueue(note(`g${k}`));
  for (let k = 0; k <= cq.SYSTEM_KEEP_MAX; k++) g.remove(note(`g${k}`), 'absorbed_mid_turn');
  const wg = cq.wire(replayed(g.enqueue('typed A').enqueue('typed B').dequeue()));
  noPhantoms(wg, ['typed B'], 'after the burst left by name');
  assert.equal(wg.certain, true);
});
