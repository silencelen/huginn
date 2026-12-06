'use strict';
// lib/ccqueue.js — the messages still waiting in Claude Code's OWN input queue,
// replayed from the `queue-operation` records it writes into the transcript.
//
// Fixtures are real Claude Code 2.1.322 records (fixtures/transcripts/README.md).
// Filesystem-only, in a scratch directory; the cost test injects a counting fs.

const { test } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const cq = require('../lib/ccqueue');

const FIX = path.join(__dirname, 'fixtures', 'transcripts');
const lines = (f) => fs.readFileSync(path.join(FIX, f), 'utf8').trim().split('\n');
const OPS = lines('queue-operations-2.1.322.jsonl').map((l) => JSON.parse(l));
const ABSORBED = lines('queue-remove-absorbed.jsonl').map((l) => JSON.parse(l));
const SID = '00000000-0000-4000-8000-000000000002';

const replay = (records, s = cq.empty()) => records.reduce((st, r) => cq.apply(st, r), s);
const texts = (s) => s.items.map((i) => i.text);
let seq = 0;
const op = (operation, content, extra = {}) => ({
  type: 'queue-operation', operation, sessionId: SID,
  timestamp: new Date(Date.UTC(2026, 10, 29, 3, 0, 0, seq++)).toISOString(),
  ...(content === undefined ? {} : { content }), ...extra,
});
function scratch() { return fs.mkdtempSync(path.join(os.tmpdir(), 'ccqueue-')); }

// ---- apply: the pure replay ------------------------------------------------

test('the 2.1.322 fixture: the popped two gone, the dequeued one gone, the notification left until its own dequeue', () => {
  const beforeLast = replay(OPS.slice(0, -1));
  assert.equal(beforeLast.certain, true);
  assert.equal(beforeLast.items.length, 1, JSON.stringify(texts(beforeLast)));
  assert.match(beforeLast.items[0].text, /^<task-notification>/);
  assert.equal(beforeLast.items[0].system, true);
  assert.equal(beforeLast.items[0].at, Date.parse('2026-11-29T02:40:21.726Z'));
  // The fixture's last record is the dequeue that took the notification as a prompt.
  const end = replay(OPS);
  assert.deepEqual(end.items, []);
  assert.equal(end.certain, true);
});

test('remove (absorbed mid-turn) takes the message out', () => {
  const s = replay(ABSORBED);
  assert.deepEqual(s.items, []);
  assert.equal(s.certain, true);
  const mid = replay(ABSORBED.slice(0, 1));
  assert.deepEqual(texts(mid), ['also check the tests']);
  assert.equal(mid.items[0].system, false);
});

test('the same text queued twice: remove and popAll take ONE, the other stays with its own id', () => {
  const a = op('enqueue', 'same words');
  const b = op('enqueue', 'same words');
  const two = replay([a, b]);
  assert.equal(two.items.length, 2);
  assert.notEqual(two.items[0].id, two.items[1].id, 'distinct ids');
  const keep = two.items[1].id;
  const afterRemove = cq.apply(two, op('remove', 'same words', { reason: 'absorbed_mid_turn' }));
  assert.equal(afterRemove.items.length, 1);
  assert.equal(afterRemove.items[0].id, keep, 'first match taken, the second keeps its id');
  assert.equal(afterRemove.certain, true);
  const afterPop = cq.apply(two, op('popAll', 'same words'));
  assert.equal(afterPop.items.length, 1);
  assert.equal(afterPop.items[0].id, keep);
  // Same timestamp AND same text still gets two ids.
  const t = op('enqueue', 'x');
  const dup = replay([t, { ...t }]);
  assert.notEqual(dup.items[0].id, dup.items[1].id);
});

test('ids are stable: the same records replayed again give the same ids', () => {
  assert.deepEqual(replay(OPS.slice(0, 5)).items.map((i) => i.id), replay(OPS.slice(0, 5)).items.map((i) => i.id));
  assert.match(replay(OPS.slice(0, 1)).items[0].id, /^[0-9a-f]{8,16}$/);
});

test('dequeue / remove / popAll with nothing queued: certain=false, no throw; recovers on a consistent empty', () => {
  for (const bad of [op('dequeue'), op('remove', 'ghost', { reason: 'absorbed_mid_turn' }), op('popAll', 'ghost')]) {
    const s = cq.apply(cq.empty(), bad);
    assert.equal(s.certain, false, bad.operation);
    assert.deepEqual(s.items, []);
  }
  // A non-matching remove on a non-empty queue: nothing taken, uncertain.
  const s1 = cq.apply(replay([op('enqueue', 'real')]), op('remove', 'other'));
  assert.equal(s1.certain, false);
  assert.deepEqual(texts(s1), ['real']);
  // Uncertain, then a consistent op leaves it empty: certain again.
  const s2 = cq.apply(s1, op('dequeue'));
  assert.deepEqual(s2.items, []);
  assert.equal(s2.certain, true);
  // An unknown operation, and an enqueue without content, also fit nothing.
  assert.equal(cq.apply(cq.empty(), op('shuffle', 'x')).certain, false);
  assert.equal(cq.apply(cq.empty(), op('enqueue')).certain, false);
  // Not a queue record at all: untouched.
  const e = cq.empty();
  assert.equal(cq.apply(e, { type: 'user', message: {} }), e);
  assert.equal(cq.apply(e, null), e);
});

test('apply never mutates the state it was given', () => {
  const s = replay([op('enqueue', 'a'), op('enqueue', 'b')]);
  const snap = JSON.stringify(s);
  cq.apply(s, op('dequeue'));
  cq.apply(s, op('popAll', 'b'));
  assert.equal(JSON.stringify(s), snap);
});

test('system items: task-notification, cross-session-message, other tag-wrapped harness text', () => {
  assert.equal(cq.isSystemText('<task-notification>\n<task-id>x</task-id>\n</task-notification>'), true);
  assert.equal(cq.isSystemText('<cross-session-message from="a">hi</cross-session-message>'), true);
  assert.equal(cq.isSystemText('<system-reminder>\nsomething\n</system-reminder>'), true);
  assert.equal(cq.isSystemText('please fix <div> in the page'), false);
  assert.equal(cq.isSystemText('<b>bold</b> is what I typed and then more'), false);
  assert.equal(cq.isSystemText('plain words'), false);
});

// ---- the wire view ---------------------------------------------------------

test('system items never reach the wire (appd 3.29); an uncertain queue makes nothing editable', () => {
  const s = replay(OPS.slice(0, 5));
  assert.ok(s.items.some((i) => i.system), 'kept inside, to pair records against');
  const w = cq.wire(s, { now: Date.parse('2026-11-29T02:40:22Z') });
  assert.equal(w.certain, true);
  const byText = Object.fromEntries(w.items.map((i) => [i.text.slice(0, 12), i]));
  assert.equal(byText['queued three'].editable, true);
  assert.equal(byText['<task-notifi'], undefined, 'a harness item is never a queued message');
  assert.equal(w.count, 2);
  const u = cq.wire({ ...s, certain: false }, { now: Date.parse('2026-11-29T02:40:22Z') });
  assert.equal(u.certain, false);
  assert.ok(u.items.every((i) => i.editable === false));
});

test('text over 4 KB is truncated on the wire only, at a character boundary', () => {
  const long = 'é'.repeat(3000); // 6000 bytes
  const s = replay([op('enqueue', long), op('enqueue', 'short')]);
  assert.equal(s.items[0].text, long, 'the state keeps it whole');
  const w = cq.wire(s, { now: Date.now() });
  assert.equal(w.items[0].truncated, true);
  assert.ok(Buffer.byteLength(w.items[0].text) <= 4096);
  assert.ok(long.startsWith(w.items[0].text));
  assert.ok(!w.items[0].text.includes('�'));
  assert.equal(w.items[1].truncated, false);
  assert.equal(w.items[1].text, 'short');
  // A popAll still matches the WHOLE text, not the wire's cut.
  assert.deepEqual(texts(cq.apply(s, op('popAll', long))), ['short']);
});

test('idle for more than 10 s with items listed and no new queue records: certain=false', () => {
  const s = replay([op('enqueue', 'waiting')]);
  const lastOpAt = s.items[0].at;
  const t = lastOpAt + 30_000;
  const idleLong = cq.wire(s, { sessionState: 'idle', stateSinceMs: t - 11_000, lastOpAt, now: t });
  assert.equal(idleLong.certain, false);
  assert.equal(idleLong.items[0].editable, false);
  assert.equal(cq.wire(s, { sessionState: 'idle', stateSinceMs: t - 5_000, lastOpAt, now: t }).certain, true, 'idle only 5 s');
  assert.equal(cq.wire(s, { sessionState: 'running', stateSinceMs: t - 60_000, lastOpAt, now: t }).certain, true, 'still working');
  assert.equal(cq.wire(s, { sessionState: 'idle', stateSinceMs: t - 60_000, lastOpAt: t - 3_000, now: t }).certain, true, 'a queue record 3 s ago');
  assert.equal(cq.wire(cq.empty(), { sessionState: 'idle', stateSinceMs: t - 60_000, lastOpAt, now: t }).certain, true, 'empty and idle is just empty');
});

// ---- the incremental reader --------------------------------------------------

function tracker(extra = {}) { return new cq.QueueTracker({ now: () => Date.parse('2026-11-29T02:40:22Z'), ...extra }); }
const STATE = { state: 'running', stateSinceMs: null };

test('from offset 0 the queue is certain; a cold start mid-file is not, even once its replay empties (appd 3.29)', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  const fromZero = OPS.slice(0, 5).map((r) => JSON.stringify(r)).join('\n') + '\n';
  fs.writeFileSync(file, fromZero);
  const w0 = tracker().poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.equal(w0.certain, true);
  assert.equal(w0.items.length, 2, 'the two typed ones; the notification is not a queued message');

  // Big padding ahead of the queue records puts a cold start mid-file.
  const pad = JSON.stringify({ type: 'user', message: { content: 'x'.repeat(5000) } });
  // (From the third record on: the first two empty the queue consistently,
  // which would itself make the replay certain again.)
  const tail = OPS.slice(2, 5).map((r) => JSON.stringify(r)).join('\n') + '\n';
  fs.writeFileSync(file, `${pad}\n`.repeat(4) + tail);
  const tr = tracker({ coldLookback: 8000 });
  const w1 = tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.equal(w1.certain, false, 'began mid-file');
  assert.ok(w1.items.every((i) => !i.editable));
  // The rest of the fixture: popAll x2 + dequeue empties the replay consistently,
  // but half a file cannot vouch for the queue: what came before may still wait.
  fs.appendFileSync(file, OPS.slice(5).map((r) => JSON.stringify(r)).join('\n') + '\n');
  const w2 = tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.deepEqual(w2.items, []);
  assert.equal(w2.certain, false, 'an empty replay of half a file proves nothing');
  // Idle past the guard: Claude Code drained its queue; now it is known empty.
  const idle = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: Date.parse('2026-11-29T02:40:00Z') });
  assert.deepEqual(idle.items, []);
  assert.equal(idle.certain, true, 'seen drained by an idle session');
});

test('a new transcript or sessionId for the same name starts empty; the old items never leak', () => {
  const dir = scratch();
  const a = path.join(dir, 'a.jsonl');
  const b = path.join(dir, 'b.jsonl');
  fs.writeFileSync(a, [op('enqueue', 'old one')].map((r) => JSON.stringify(r)).join('\n') + '\n');
  fs.writeFileSync(b, JSON.stringify({ type: 'user', message: { content: 'hello' } }) + '\n');
  const tr = tracker();
  assert.deepEqual(tr.poll('s', { transcript: a, sessionId: SID, ...STATE }).items.map((i) => i.text), ['old one']);
  const nb = tr.poll('s', { transcript: b, sessionId: 'other', ...STATE });
  assert.deepEqual(nb.items, []);
  assert.equal(nb.certain, true);
  // Same file, the state names a new session id: re-read, nothing carried over by name.
  fs.writeFileSync(a, JSON.stringify(op('enqueue', 'fresh', { sessionId: 'new-sid' })) + '\n');
  const na = tr.poll('s', { transcript: a, sessionId: 'new-sid', ...STATE });
  assert.deepEqual(na.items.map((i) => i.text), ['fresh']);
  // A sessionId switch INSIDE the stream: the earlier session's items are dropped.
  fs.appendFileSync(a, JSON.stringify(op('enqueue', 'third', { sessionId: 'newer-sid' })) + '\n');
  const nn = tr.poll('s', { transcript: a, sessionId: 'new-sid', ...STATE });
  assert.deepEqual(nn.items.map((i) => i.text), ['third']);
  // No transcript: null, and the memory is gone.
  assert.equal(tr.poll('s', { transcript: null }), null);
  assert.equal(tr.poll('s', { transcript: path.join(dir, 'missing.jsonl') }), null);
});

test('a malformed line, a line split across two reads, and a 1 MB unrelated record between', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  const tr = tracker();
  const e1 = JSON.stringify(op('enqueue', 'first'));
  const big = JSON.stringify({ type: 'attachment', data: 'y'.repeat(1024 * 1024) });
  const e2 = JSON.stringify(op('enqueue', 'second'));
  fs.writeFileSync(file, `${e1}\n{"type":"queue-operation","operation":"enq\n${big}\n${e2.slice(0, 40)}`);
  const w1 = tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.deepEqual(w1.items.map((i) => i.text), ['first'], 'the half-written line waits');
  assert.equal(w1.certain, false, 'a broken queue record means we may have missed one');
  fs.appendFileSync(file, `${e2.slice(40)}\n`);
  const w2 = tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.deepEqual(w2.items.map((i) => i.text), ['first', 'second']);
  fs.appendFileSync(file, `${JSON.stringify(op('dequeue'))}\n${JSON.stringify(op('dequeue'))}\n`);
  const w3 = tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.deepEqual(w3.items, []);
  assert.equal(w3.certain, true);
});

test('a transcript that shrank is read again from a cold start', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  const tr = tracker();
  fs.writeFileSync(file, [op('enqueue', 'a'), op('enqueue', 'b')].map((r) => JSON.stringify(r)).join('\n') + '\n');
  assert.equal(tr.poll('s', { transcript: file, sessionId: SID, ...STATE }).items.length, 2);
  fs.writeFileSync(file, JSON.stringify(op('enqueue', 'c')) + '\n');
  assert.deepEqual(tr.poll('s', { transcript: file, sessionId: SID, ...STATE }).items.map((i) => i.text), ['c']);
});

test('the tracker applies the idle staleness guard with the last queue record time', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  const rec = op('enqueue', 'stuck');
  fs.writeFileSync(file, JSON.stringify(rec) + '\n');
  const at = Date.parse(rec.timestamp);
  const tr = new cq.QueueTracker({ now: () => at + 60_000 });
  // Queued BEFORE the idle began (appd 3.29): the queue was drained when that
  // turn ended, so it is not pending — not listed, and the queue is known empty.
  const w = tr.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: at + 1_000 });
  assert.deepEqual(w.items, [], 'an unpaired enqueue older than the idle window is not pending');
  assert.equal(w.certain, true);
  // Queued AFTER it began (a notification's turn runs with the state still idle)
  // and no record for 10 s: still listed, just not trusted.
  const tr2 = new cq.QueueTracker({ now: () => at + 60_000 });
  const w2 = tr2.poll('s', { transcript: file, sessionId: SID, state: 'idle', stateSinceMs: at - 1_000 });
  assert.equal(w2.certain, false);
  assert.equal(w2.items.length, 1, 'still listed, just not trusted');
});

test('cost: a poll with no new bytes is one stat and no read', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  fs.writeFileSync(file, OPS.map((r) => JSON.stringify(r)).join('\n') + '\n');
  const calls = { stat: 0, open: 0, read: 0 };
  const countingFs = {
    statSync: (...a) => { calls.stat++; return fs.statSync(...a); },
    openSync: (...a) => { calls.open++; return fs.openSync(...a); },
    readSync: (...a) => { calls.read++; return fs.readSync(...a); },
    closeSync: (...a) => fs.closeSync(...a),
  };
  const tr = tracker({ fs: countingFs });
  tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.ok(calls.read >= 1);
  const before = { ...calls };
  tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.equal(calls.stat - before.stat, 2, 'one stat per poll');
  assert.equal(calls.open, before.open, 'no open');
  assert.equal(calls.read, before.read, 'no read');
});

test('forget drops a name', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  fs.writeFileSync(file, JSON.stringify(op('enqueue', 'a')) + '\n');
  const tr = tracker();
  tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.equal(tr.size, 1);
  tr.forget('s');
  assert.equal(tr.size, 0);
});

// ---- the seam for editing (A3b drives the pane) -----------------------------

test('planRetype: delete and edit by text or id, first match only; not found retypes what was popped', () => {
  const popped = ['one', 'two', 'two', 'three'];
  assert.deepEqual(cq.planRetype(popped, { targetText: 'two', action: 'delete' }), { retype: ['one', 'two', 'three'], found: true });
  assert.deepEqual(cq.planRetype(popped, { targetText: 'two', action: 'edit', newText: 'TWO' }), { retype: ['one', 'TWO', 'two', 'three'], found: true });
  assert.deepEqual(cq.planRetype(popped, { targetText: 'nine', action: 'delete' }), { retype: popped, found: false });
  const items = [{ id: 'a1', text: 'one' }, { id: 'b2', text: 'two' }];
  assert.deepEqual(cq.planRetype(items, { targetId: 'b2', action: 'edit', newText: 'zwei' }), { retype: ['one', 'zwei'], found: true });
  assert.deepEqual(cq.planRetype(items, { targetId: 'zz', action: 'delete' }), { retype: ['one', 'two'], found: false });
  assert.deepEqual(cq.planRetype(items, { targetId: 'a1', action: 'explode' }), { retype: ['one', 'two'], found: false });
  assert.deepEqual(cq.planRetype(items, { targetId: 'a1', action: 'edit' }), { retype: ['one', 'two'], found: false }, 'edit needs newText');
  assert.deepEqual(cq.planRetype([], { targetText: 'x', action: 'delete' }), { retype: [], found: false });
  const input = ['p', 'q'];
  cq.planRetype(input, { targetText: 'p', action: 'delete' });
  assert.deepEqual(input, ['p', 'q'], 'pure');
});

// ---- what an edit needs from the tracker (A3b) ------------------------------

test('items(name): the full texts behind the wire, never the 4 KB cut', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  const long = 'L'.repeat(5000);
  fs.writeFileSync(file, [op('enqueue', 'short'), op('enqueue', long)].map((r) => JSON.stringify(r)).join('\n') + '\n');
  const tr = tracker();
  const w = tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.equal(w.items[1].truncated, true);
  const full = tr.items('s');
  assert.deepEqual(full.map((i) => i.id), w.items.map((i) => i.id));
  assert.equal(full[1].text, long);
  assert.equal(tr.items('nobody'), null);
});

test('departed(name, id): delivered for dequeue and absorbed, popped for popAll, null for an id never seen', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  fs.writeFileSync(file, [op('enqueue', 'a'), op('enqueue', 'b'), op('enqueue', 'c')].map((r) => JSON.stringify(r)).join('\n') + '\n');
  const tr = tracker();
  const ids = tr.poll('s', { transcript: file, sessionId: SID, ...STATE }).items.map((i) => i.id);
  fs.appendFileSync(file, [op('dequeue'), op('remove', 'b', { reason: 'absorbed_mid_turn' }), op('popAll', 'c')]
    .map((r) => JSON.stringify(r)).join('\n') + '\n');
  assert.equal(tr.poll('s', { transcript: file, sessionId: SID, ...STATE }).items.length, 0);
  assert.equal(tr.departed('s', ids[0]), 'delivered');
  assert.equal(tr.departed('s', ids[1]), 'delivered');
  assert.equal(tr.departed('s', ids[2]), 'popped');
  assert.equal(tr.departed('s', 'ffffffffffff'), null);
  assert.equal(tr.departed('nobody', ids[0]), null);
  tr.forget('s');
  assert.equal(tr.departed('s', ids[0]), null, 'forgotten with the name');
});

test('departed is bounded', () => {
  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  const recs = [];
  for (let i = 0; i < 400; i++) { recs.push(op('enqueue', `m${i}`)); recs.push(op('dequeue')); }
  fs.writeFileSync(file, recs.map((r) => JSON.stringify(r)).join('\n') + '\n');
  const tr = tracker();
  tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.ok(tr.byName.get('s').departed.size <= cq.DEPARTED_MAX);
});

test('popOne (one queued message selected and pulled into the input) takes that ONE out and is popped, not delivered', () => {
  // Claude Code 2.1.322 writes `popOne` when a single queued message is pulled
  // back to be edited (popEditableAt), beside `popAll` for Up. Unknown to the
  // replay, it left the message listed (and the list uncertain) after it had left.
  const two = replay([op('enqueue', 'same words'), op('enqueue', 'same words'), op('enqueue', 'other')]);
  const keep = two.items.slice(1).map((i) => i.id);
  const after = cq.apply(two, op('popOne', 'same words'));
  assert.deepEqual(after.items.map((i) => i.id), keep, 'the first match taken, the rest keep their ids');
  assert.equal(after.certain, true);
  assert.equal(cq.apply(cq.empty(), op('popOne', 'ghost')).certain, false, 'nothing to take: uncertain');

  const dir = scratch();
  const file = path.join(dir, 't.jsonl');
  fs.writeFileSync(file, [op('enqueue', 'a'), op('enqueue', 'b')].map((r) => JSON.stringify(r)).join('\n') + '\n');
  const tr = tracker();
  const ids = tr.poll('s', { transcript: file, sessionId: SID, ...STATE }).items.map((i) => i.id);
  fs.appendFileSync(file, `${JSON.stringify(op('popOne', 'a'))}\n`);
  const w = tr.poll('s', { transcript: file, sessionId: SID, ...STATE });
  assert.deepEqual(w.items.map((i) => i.id), [ids[1]]);
  assert.equal(w.certain, true);
  assert.equal(tr.departed('s', ids[0]), 'popped');
});
