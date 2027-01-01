'use strict';
// The pending-message queue for a chat whose run is still in flight.
//
// A headless `claude -p` cannot take input mid-run — its stdin is closed at
// spawn — so "send while busy" has to mean "hold it and deliver when the run
// ends". That is also exactly what Claude Code's own composer does in a tmux
// session, so the app ends up behaving the same on both surfaces instead of
// dead-ending with an error on one of them.
//
// Pure functions over the chat's meta object, so the rules live in one place and
// under test; the route and the run-close handler just call these.

const crypto = require('node:crypto');

const MAX_PENDING = 20;
const MAX_TEXT = 100_000;
// How many delivered ids a chat remembers, so a late edit of one is answered
// `already_delivered` rather than `unknown`.
const DELIVERED_MAX = 50;
// And so many names of messages (noteMid): somebody asks for one within seconds of sending it.
const MIDS_MAX = 50;

function list(meta) {
  return Array.isArray(meta.pending) ? meta.pending : [];
}

function newId() { return crypto.randomBytes(6).toString('hex'); }

/**
 * Each pending message's id, in order. Messages queued since ids exist carry
 * their own; one queued before (or put back by startQueuedRun) gets one derived
 * from its stamp and text, with twins told apart by how many came before — so
 * the same list read twice gives the same ids.
 */
function pendingIds(meta) {
  const seen = new Map();
  return list(meta).map((p) => {
    if (p && typeof p.id === 'string' && p.id) return p.id;
    const key = `${p && p.ts}\0${p && p.text}`;
    const n = seen.get(key) || 0;
    seen.set(key, n + 1);
    return crypto.createHash('sha256').update(`${key}\0${n}`).digest('hex').slice(0, 12);
  });
}

/** Writes the derived ids down, so removing one item cannot renumber its twins. */
function pinIds(meta) {
  const ids = pendingIds(meta);
  meta.pending = list(meta).map((p, i) => (p.id === ids[i] ? p : { ...p, id: ids[i] }));
  return ids;
}

function noteDelivered(meta, ids) {
  if (!ids.length) return;
  const had = Array.isArray(meta.pendingDelivered) ? meta.pendingDelivered : [];
  meta.pendingDelivered = had.concat(ids).slice(-DELIVERED_MAX);
}

function wasDelivered(meta, id) {
  return Array.isArray(meta.pendingDelivered) && meta.pendingDelivered.includes(id);
}

/** The name that a sender gave its message (`mid`), or null where that is none. */
function midOf(mid) { return typeof mid === 'string' && /^[A-Za-z0-9-]{8,64}$/.test(mid) ? mid : null; }

/** Writes down that the chat has the message of this name: begun, or waiting under the id [pid]. Without a name there is nothing to write. */
function noteMid(meta, mid, pid = null) {
  if (mid) meta.mids = (Array.isArray(meta.mids) ? meta.mids : []).concat(pid ? `${mid} ${pid}` : mid).slice(-MIDS_MAX);
}

/** What waited is dropped, and Claude never had it: whoever asks for one of them by its name is told that it is not here. */
function forgetWaiting(meta) {
  if (!Array.isArray(meta.mids)) return;
  const ids = new Set(pendingIds(meta));
  meta.mids = meta.mids.filter((m) => !ids.has(m.split(' ')[1]));
}

/**
 * Has the chat had the message of this name? For a sender whose link broke before the answer, and who would otherwise have to compare words. Null where
 * nobody can say by this alone: no name is asked for, or nothing was written down here yet, as the message may have come to a daemon that knew of no names.
 */
function gotMid(meta, mid) { return mid && Array.isArray(meta.mids) ? meta.mids.some((m) => m.split(' ')[0] === mid) : null; }

/** @returns {{ok: true, position: number, id: string} | {ok: false, code: number, error: string}} */
function pushPending(meta, text, now) {
  if (typeof text !== 'string' || !text.trim()) {
    return { ok: false, code: 400, error: 'text required' };
  }
  if (text.length > MAX_TEXT) return { ok: false, code: 400, error: 'text too long' };
  const pending = list(meta);
  if (pending.length >= MAX_PENDING) {
    return { ok: false, code: 429, error: `too many queued messages (${MAX_PENDING})` };
  }
  const id = newId();
  meta.pending = pending.concat([{ id, text: text.trim(), ts: now }]);
  meta.updatedAt = now;
  return { ok: true, position: meta.pending.length, id };
}

/**
 * Removes and returns everything deliverable as ONE prompt, in send order —
 * drained together, matching the interactive queue rather than firing a separate
 * run per message. Null when there is nothing to deliver.
 */
function takePending(meta) {
  const pending = list(meta);
  if (!pending.length) return null;
  noteDelivered(meta, pendingIds(meta));
  meta.pending = [];
  return pending.map((p) => p.text).join('\n\n');
}

/**
 * Deletes one pending message by id. A message already handed to a run is
 * `already_delivered`; an id this chat never queued, or one dropped on cancel,
 * is `unknown` — never a guess.
 *
 * @returns {{ok: true, result: 'deleted'} | {ok: false, result: 'already_delivered'|'unknown'}}
 */
function removePending(meta, id, now) {
  const ids = pinIds(meta);
  const at = ids.indexOf(id);
  if (at === -1) return { ok: false, result: wasDelivered(meta, id) ? 'already_delivered' : 'unknown' };
  meta.pending = meta.pending.filter((_, i) => i !== at);
  meta.updatedAt = now;
  return { ok: true, result: 'deleted' };
}

/**
 * Rewords one pending message in place (same id, same place in the queue).
 * Empty text is a delete; text over MAX_TEXT is refused with a 413 and changes
 * nothing.
 *
 * @returns {{ok: true, result: 'edited'|'deleted'} | {ok: false, result: string}
 *           | {ok: false, code: 413, error: string}}
 */
function editPending(meta, id, text, now) {
  const t = typeof text === 'string' ? text.trim() : '';
  if (!t) return removePending(meta, id, now);
  if (t.length > MAX_TEXT) return { ok: false, code: 413, error: 'text too long' };
  const ids = pinIds(meta);
  const at = ids.indexOf(id);
  if (at === -1) return { ok: false, result: wasDelivered(meta, id) ? 'already_delivered' : 'unknown' };
  meta.pending = meta.pending.map((p, i) => (i === at ? { ...p, text: t } : p));
  meta.updatedAt = now;
  return { ok: true, result: 'edited' };
}

/** Cancel means stop: a cancelled run must not immediately respawn from the queue. */
function clearPending(meta) {
  const had = list(meta).length;
  forgetWaiting(meta);
  meta.pending = [];
  return had;
}

/**
 * The same, but hands back WHAT was dropped rather than only how many.
 *
 * ⚠ Because a count is not enough to be honest with the sender. A message
 * accepted with 202 `{queued:true}` and then destroyed leaves nothing anywhere —
 * not in the transcript, not in a reply — and the retry gets a 409 off a sealed
 * run, so it is simply gone. The route that queues it already says why that is
 * unacceptable ("worse than being told to wait"); the drop sites need the text
 * to be able to say it.
 */
function drainPending(meta) {
  const had = list(meta);
  forgetWaiting(meta);
  meta.pending = [];
  return had;
}

/**
 * Pending messages as transcript events, so the conversation shows them where
 * they will land rather than swallowing them until delivery. They exist only
 * until they are delivered — at which point they appear in the real transcript
 * as ordinary user records and the queue is empty — so they cannot duplicate.
 */
function queuedEvents(meta, baseSeq = 0) {
  const ids = pendingIds(meta);
  return list(meta).map((p, i) => ({
    seq: baseSeq + i + 1,
    kind: 'user',
    ts: p.ts ?? null,
    sidechain: false,
    text: p.text,
    queued: true,
    // What a client deletes or edits it by (POST /v1/chats/<id>/pending/<pendingId>/…).
    pendingId: ids[i],
  }));
}

module.exports = {
  pushPending, takePending, clearPending, drainPending, queuedEvents,
  removePending, editPending, pendingIds, midOf, noteMid, gotMid,
  MAX_PENDING, MAX_TEXT, DELIVERED_MAX, MIDS_MAX,
};
