'use strict';
// A headless run cannot be fed mid-flight, so "send while busy" means queue and
// deliver on completion — the same thing the interactive composer does.

const { test } = require('node:test');
const assert = require('node:assert');
const {
  pushPending, takePending, clearPending, drainPending, queuedEvents, removePending, editPending, pendingIds, MAX_PENDING, MAX_TEXT,
} = require('../lib/chatqueue');

test('messages queue in order and report their position', () => {
  const meta = {};
  const a = pushPending(meta, 'first', 100);
  const b = pushPending(meta, 'second', 101);
  assert.deepStrictEqual([a.ok, a.position, b.ok, b.position], [true, 1, true, 2]);
  assert.match(a.id, /^[0-9a-f]{12}$/, 'every queued message has an id of its own');
  assert.notStrictEqual(a.id, b.id);
  assert.deepStrictEqual(meta.pending.map((p) => p.id), [a.id, b.id]);
  assert.deepStrictEqual(meta.pending.map((p) => p.text), ['first', 'second']);
  assert.strictEqual(meta.updatedAt, 101);
});

test('the queue drains as ONE prompt in send order', () => {
  // One run for the batch, not one run per message: the same as the composer.
  const meta = {};
  pushPending(meta, 'do this', 1);
  pushPending(meta, 'then this', 2);
  assert.strictEqual(takePending(meta), 'do this\n\nthen this');
  assert.deepStrictEqual(meta.pending, [], 'and the queue is emptied by taking it');
});

test('taking an empty queue yields nothing to run', () => {
  assert.strictEqual(takePending({}), null);
  assert.strictEqual(takePending({ pending: [] }), null);
});

test('blank and oversized messages are refused', () => {
  const meta = {};
  assert.strictEqual(pushPending(meta, '   ', 1).code, 400);
  assert.strictEqual(pushPending(meta, null, 1).code, 400);
  assert.strictEqual(pushPending(meta, 'x'.repeat(100_001), 1).code, 400);
  assert.deepStrictEqual(meta.pending, undefined);
});

test('the queue has a ceiling', () => {
  const meta = {};
  for (let i = 0; i < MAX_PENDING; i++) assert.ok(pushPending(meta, `m${i}`, i).ok);
  const over = pushPending(meta, 'one too many', 99);
  assert.strictEqual(over.ok, false);
  assert.strictEqual(over.code, 429);
  assert.strictEqual(meta.pending.length, MAX_PENDING);
});

test('cancelling drops the queue and reports how much it dropped', () => {
  // Otherwise pressing stop would immediately start the next queued message,
  // making the stop button launch the thing it was pressed to end.
  const meta = {};
  pushPending(meta, 'a', 1);
  pushPending(meta, 'b', 2);
  assert.strictEqual(clearPending(meta), 2);
  assert.deepStrictEqual(meta.pending, []);
  assert.strictEqual(clearPending(meta), 0);
});

test('queued messages render as pending user events after the real ones', () => {
  const meta = {};
  pushPending(meta, 'waiting here', 500);
  const evs = queuedEvents(meta, 7);
  assert.strictEqual(evs.length, 1);
  assert.strictEqual(evs[0].kind, 'user');
  assert.strictEqual(evs[0].queued, true);
  assert.strictEqual(evs[0].text, 'waiting here');
  assert.strictEqual(evs[0].seq, 8, 'sequenced after the transcript events');
  assert.strictEqual(evs[0].ts, 500);
});

test('a chat with nothing queued adds no events', () => {
  assert.deepStrictEqual(queuedEvents({}, 3), []);
});

test('text is trimmed but not otherwise altered', () => {
  const meta = {};
  pushPending(meta, '  spaced out  ', 1);
  assert.strictEqual(meta.pending[0].text, 'spaced out');
});

// ---- delete / edit a queued message by id (A3b) -------------------------------

test('delete and edit by id; the rest keep their order and ids', () => {
  const meta = {};
  const a = pushPending(meta, 'first', 1);
  const b = pushPending(meta, 'second', 2);
  const c = pushPending(meta, 'third', 3);
  assert.deepStrictEqual(editPending(meta, b.id, '  second, reworded ', 9), { ok: true, result: 'edited' });
  assert.deepStrictEqual(removePending(meta, a.id, 10), { ok: true, result: 'deleted' });
  assert.deepStrictEqual(meta.pending.map((p) => [p.id, p.text]), [[b.id, 'second, reworded'], [c.id, 'third']]);
  assert.strictEqual(meta.updatedAt, 10);
});

test('edit with empty text is a delete; too long is a 413-style refusal and changes nothing', () => {
  const meta = {};
  const a = pushPending(meta, 'first', 1);
  const b = pushPending(meta, 'second', 2);
  const over = editPending(meta, a.id, 'x'.repeat(MAX_TEXT + 1), 3);
  assert.strictEqual(over.ok, false);
  assert.strictEqual(over.code, 413);
  assert.strictEqual(meta.pending[0].text, 'first');
  assert.deepStrictEqual(editPending(meta, a.id, '   ', 4), { ok: true, result: 'deleted' });
  assert.deepStrictEqual(meta.pending.map((p) => p.id), [b.id]);
});

test('a delivered id is already_delivered; a dropped or never-seen id is unknown', () => {
  const meta = {};
  const a = pushPending(meta, 'first', 1);
  assert.strictEqual(takePending(meta), 'first');
  assert.deepStrictEqual(removePending(meta, a.id, 2), { ok: false, result: 'already_delivered' });
  assert.deepStrictEqual(editPending(meta, a.id, 'late', 2), { ok: false, result: 'already_delivered' });
  const b = pushPending(meta, 'dropped on cancel', 3);
  drainPending(meta);
  assert.deepStrictEqual(removePending(meta, b.id, 4), { ok: false, result: 'unknown' });
  assert.deepStrictEqual(removePending(meta, 'ffffffffffff', 4), { ok: false, result: 'unknown' });
});

test('the delivered-id memory is bounded', () => {
  const meta = {};
  for (let i = 0; i < 200; i++) { pushPending(meta, `m${i}`, i); takePending(meta); }
  assert.ok(meta.pendingDelivered.length <= 50);
});

test('an item queued before ids existed gets a stable one, and can be deleted by it', () => {
  const meta = { pending: [{ text: 'old', ts: 5 }, { text: 'old', ts: 5 }, { text: 'newer', ts: 6 }] };
  const ids = pendingIds(meta);
  assert.strictEqual(ids.length, 3);
  assert.strictEqual(new Set(ids).size, 3, 'twins told apart');
  assert.deepStrictEqual(pendingIds(meta), ids, 'stable across reads');
  assert.deepStrictEqual(removePending(meta, ids[1], 7), { ok: true, result: 'deleted' });
  assert.deepStrictEqual(meta.pending.map((p) => p.text), ['old', 'newer']);
});

test('queued events carry the id a client deletes or edits by', () => {
  const meta = {};
  const a = pushPending(meta, 'waiting', 1);
  assert.strictEqual(queuedEvents(meta, 0)[0].pendingId, a.id);
});
