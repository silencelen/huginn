'use strict';
// Claude Code's OWN input queue: the messages a person sent while Claude was
// working, which Claude Code is holding for its next prompt.
//
// The daemon types a person's message at once (3.0.3/3.5.1 rule — delivery is
// not this module's business). While a turn runs, Claude Code queues it and
// writes the queue's changes into the transcript as records of their own
// (verified on 2.1.322, test/fixtures/transcripts/queue-operations-2.1.322.jsonl):
//
//   {"type":"queue-operation","operation":"enqueue","timestamp":…,"sessionId":…,"content":"…"}
//   {"type":"queue-operation","operation":"dequeue",…}            ← the head became the next prompt
//   {"type":"queue-operation","operation":"remove",…,"content":"…","reason":"absorbed_mid_turn"}
//   {"type":"queue-operation","operation":"popAll",…,"content":"…"}  ← ONE record per message
//                                                     the person pulled back into the input with Up
//   {"type":"queue-operation","operation":"popOne",…,"content":"…"}  ← one queued message
//                                                     selected and pulled back into the input
//
// System items share the queue (`<task-notification>`, `<cross-session-message`,
// other tag-wrapped harness text); Up only pops the person-typed ones.
//
// Everything here is pure except [QueueTracker] and [scanQueueOps], which read a
// transcript forward from where the last look ended — the same shape as the
// `/context` cache (lib/contextusage.js): a poll with no new bytes is one stat.
//
// CERTAINTY. The replay is only as good as the records it saw. An operation
// that does not fit (a dequeue/remove/popAll with nothing matching, an unknown
// operation, a broken queue record) or a read that began mid-file makes the
// queue `certain: false`; it becomes certain again when a consistent operation
// leaves it empty, because an empty queue has no history to be wrong about.
// Nothing uncertain is offered for editing.

const crypto = require('node:crypto');
const realFs = require('node:fs');

/**
 * The `remove` reasons that take a message out of Claude Code's queue WITHOUT
 * delivering it: the queue's discard path as read from Claude Code 2.1.322
 * (`remove` / `removeByFilter`, which emit commandsDiscarded, not `consume`) —
 * an interrupt clearing the queue, a rewind, a stopped agent, a message not
 * carried into the background, a hook dropping it (that one names no text), a
 * message cancelled by its sender, a woken agent that could not resume, an
 * ended session. The other reasons (`absorbed_mid_turn`,
 * `delivered_as_tool_result`, `delivered_to_agent`, `carried_to_background`) and
 * a `remove` that names no reason are deliveries. Shared by transcript.js.
 */
const QUEUE_DISCARD_REASONS = new Set(['cleared_on_cancel', 'rewound', 'agent_stopped', 'not_carried_to_background',
  'dropped_by_hook', 'cancelled_by_sender', 'resume_failed', 'session_ended']);

/** A queue with nothing in it. `certain` false for a read that began mid-file. */
function empty(certain = true) { return { items: [], certain }; }

// Harness text Claude Code queues beside the person's messages.
const SYSTEM_PREFIX_RE = /^<(task-notification|cross-session-message)[\s>]/;
const TAG_WRAPPED_RE = /^<([a-z][a-z0-9_-]*)(?:\s[^>]*)?>[\s\S]*<\/\1>\s*$/;
/** Whether a queued text is the harness's rather than the person's. */
function isSystemText(text) {
  const t = String(text || '');
  if (SYSTEM_PREFIX_RE.test(t)) return true;
  // Wrapped in ONE tag from first character to last, with a hyphenated or
  // underscored name or a newline after the opening tag: harness envelopes look
  // like that, a person's `<b>bold</b> and more` does not.
  const m = TAG_WRAPPED_RE.exec(t);
  if (!m) return false;
  return /[-_]/.test(m[1]) || /^<[^>]*>\n/.test(t);
}

function itemId(sessionId, timestamp, text, n) {
  return crypto.createHash('sha256')
    .update(`${sessionId || ''}\0${timestamp || ''}\0${text}${n ? `\0${n}` : ''}`)
    .digest('hex').slice(0, 12);
}

function uncertain(state) { return state.certain ? { items: state.items, certain: false } : state; }
/** After a consistent operation: an empty queue is certain again. */
function settled(items, state) { return { items, certain: items.length === 0 ? true : state.certain }; }

/**
 * The queue after one transcript record. Records that are not queue operations
 * leave `state` as it is (the same object). Never throws, never mutates.
 */
function apply(state, record) {
  if (!record || typeof record !== 'object' || record.type !== 'queue-operation') return state;
  const s = state && Array.isArray(state.items) ? state : empty();
  const text = typeof record.content === 'string' ? record.content : null;
  switch (record.operation) {
    case 'enqueue': {
      if (text === null) return uncertain(s);
      // Stable for the same records replayed; a twin (same session, timestamp
      // and text) is told apart by how many came before it.
      let n = 0;
      let id = itemId(record.sessionId, record.timestamp, text, 0);
      while (s.items.some((i) => i.id === id)) id = itemId(record.sessionId, record.timestamp, text, ++n);
      const at = typeof record.timestamp === 'string' ? Date.parse(record.timestamp) : NaN;
      const item = { id, text, at: Number.isFinite(at) ? at : null, system: isSystemText(text) };
      return { items: [...s.items, item], certain: s.certain };
    }
    case 'dequeue':
      if (s.items.length === 0) return uncertain(s);
      return settled(s.items.slice(1), s);
    case 'remove':
    case 'popAll':
    case 'popOne': {
      if (text === null) return uncertain(s);
      const at = s.items.findIndex((i) => i.text === text);
      if (at === -1) return uncertain(s);
      return settled([...s.items.slice(0, at), ...s.items.slice(at + 1)], s);
    }
    default:
      return uncertain(s);
  }
}

// ---- the wire ------------------------------------------------------------------

const WIRE_TEXT_MAX = 4096;   // bytes of UTF-8
const IDLE_STALE_MS = 10_000;

/** `text` cut to at most `max` UTF-8 bytes, on a character boundary. */
function capText(text, max = WIRE_TEXT_MAX) {
  if (Buffer.byteLength(text) <= max) return { text, truncated: false };
  let bytes = 0;
  let out = '';
  for (const ch of text) {
    const b = Buffer.byteLength(ch);
    if (bytes + b > max) break;
    bytes += b;
    out += ch;
  }
  return { text: out, truncated: true };
}

/**
 * What the session list row and `/screen` carry as `ccQueue`.
 *
 * STALENESS: Claude Code takes the head of its queue the moment a turn ends. If
 * the session has been idle for more than 10 s, items are still listed, and no
 * queue record has arrived in that time, a record was missed — the list is
 * reported uncertain (and so nothing on it is editable).
 *
 * @param opts.sessionState  running | idle | attention | null (the state file)
 * @param opts.stateSinceMs  when that state began
 * @param opts.lastOpAt      when the last queue record was written (ms)
 */
function wire(state, { sessionState = null, stateSinceMs = null, lastOpAt = null, now = Date.now() } = {}) {
  const s = state && Array.isArray(state.items) ? state : empty(false);
  let certain = !!s.certain;
  if (certain && s.items.length && sessionState === 'idle' && Number.isFinite(stateSinceMs)
      && now - stateSinceMs > IDLE_STALE_MS && (!Number.isFinite(lastOpAt) || now - lastOpAt > IDLE_STALE_MS)) {
    certain = false;
  }
  return {
    certain,
    items: s.items.map((i) => {
      const c = capText(i.text);
      return { id: i.id, text: c.text, at: i.at, system: !!i.system, editable: !i.system && certain, truncated: c.truncated };
    }),
  };
}

// ---- reading the transcript -------------------------------------------------------

const QUEUE_MARK = Buffer.from('queue-operation');
const COLD_LOOKBACK = 4 * 1024 * 1024;
const SCAN_CHUNK = 1024 * 1024;

/** Where a cold start begins reading a transcript of `size` bytes. */
function coldStart(size, lookback = COLD_LOOKBACK) { return size > lookback ? size - lookback : 0; }

/**
 * The queue records whose lines are complete in [from, to), in order, and how
 * far the read got (`scannedTo` is always just past a newline). Only lines that
 * carry the mark are decoded; a marked line that does not decode is counted in
 * `broken` (it may have been a queue record). A read that starts mid-file
 * (`aligned: false`) drops the fragment before its first newline.
 */
function scanQueueOps(fsImpl, file, from, to, { aligned = true } = {}) {
  let fd;
  try { fd = fsImpl.openSync(file, 'r'); } catch { return { records: [], scannedTo: from, broken: 0 }; }
  const records = [];
  let broken = 0;
  let scannedTo = from;
  try {
    let pos = from;
    let skipFirst = !aligned && from > 0;
    let carry = Buffer.alloc(0);
    while (pos < to) {
      const buf = Buffer.alloc(Math.min(SCAN_CHUNK, to - pos));
      const n = fsImpl.readSync(fd, buf, 0, buf.length, pos);
      if (n <= 0) break;
      pos += n;
      const chunk = carry.length ? Buffer.concat([carry, buf.subarray(0, n)]) : buf.subarray(0, n);
      let at = 0;
      for (;;) {
        const nl = chunk.indexOf(0x0a, at);
        if (nl === -1) break;
        const lineStart = at;
        at = nl + 1;
        scannedTo = pos - chunk.length + at;
        if (skipFirst) { skipFirst = false; continue; }
        const line = chunk.subarray(lineStart, nl);
        if (line.indexOf(QUEUE_MARK) === -1) continue;
        let d;
        try { d = JSON.parse(line.toString('utf8')); } catch { broken++; continue; }
        if (d && d.type === 'queue-operation') records.push(d);
      }
      carry = Buffer.from(chunk.subarray(at));
    }
  } finally {
    try { fsImpl.closeSync(fd); } catch { /* closed */ }
  }
  return { records, scannedTo, broken };
}

/** How many departed ids a name remembers (the oldest go first). */
const DEPARTED_MAX = 200;
function noteDeparted(map, id, kind) {
  map.delete(id);
  map.set(id, kind);
  while (map.size > DEPARTED_MAX) map.delete(map.keys().next().value);
}

/**
 * Per tmux name, the queue replayed from its transcript, kept up to date by
 * reading forward. Reset when the transcript or the session id behind the name
 * changes, when the file shrinks, and on [forget].
 */
class QueueTracker {
  constructor({ fs = realFs, now = Date.now, coldLookback = COLD_LOOKBACK } = {}) {
    this.fs = fs;
    this.now = now;
    this.coldLookback = coldLookback;
    this.byName = new Map();   // name -> { transcript, sessionId, scannedTo, state, recordSid, lastOpAt }
  }

  get size() { return this.byName.size; }
  forget(name) { this.byName.delete(name); }

  /**
   * The queue as last replayed for `name`, with the FULL texts (the wire cuts
   * them at 4 KB) — what an edit matches popped messages against. Null when
   * nothing has been read for the name. Call [poll] first to bring it up to date.
   */
  items(name) {
    const e = this.byName.get(name);
    return e ? e.state.items.slice() : null;
  }

  /**
   * How an id left this name's queue, as far as this tracker saw it:
   * 'delivered' (a dequeue took it as the next prompt, or the running turn
   * absorbed it), 'popped' (pulled back into the input: Up, or that one message
   * selected) or null (never seen leaving — never seen at all, or forgotten
   * with the name).
   */
  departed(name, id) {
    const e = this.byName.get(name);
    return (e && e.departed.get(id)) || null;
  }

  /**
   * The wire `ccQueue` for `name`, or null when there is no transcript.
   * @param st  { transcript, sessionId, state, stateSinceMs } — the session's state file
   */
  poll(name, st = {}) {
    const file = st && st.transcript ? st.transcript : null;
    if (!file) { this.byName.delete(name); return null; }
    let size;
    try { size = this.fs.statSync(file).size; } catch { this.byName.delete(name); return null; }
    const sid = st.sessionId || null;
    let e = this.byName.get(name);
    if (!e || e.transcript !== file || (sid && e.sessionId && sid !== e.sessionId) || size < e.scannedTo) {
      const from = coldStart(size, this.coldLookback);
      e = {
        transcript: file, sessionId: sid, scannedTo: from, state: empty(from === 0), recordSid: null, lastOpAt: null,
        departed: new Map(),
      };
      this.byName.set(name, e);
      this.read(e, from, size, from === 0);
    } else if (size > e.scannedTo) {
      if (!e.sessionId) e.sessionId = sid;
      this.read(e, e.scannedTo, size, true);
    }
    return wire(e.state, {
      sessionState: st.state || null,
      stateSinceMs: Number.isFinite(st.stateSinceMs) ? st.stateSinceMs : null,
      lastOpAt: e.lastOpAt,
      now: this.now(),
    });
  }

  read(e, from, to, aligned) {
    const r = scanQueueOps(this.fs, e.transcript, from, to, { aligned });
    e.scannedTo = r.scannedTo;
    let s = e.state;
    if (r.broken) s = uncertain(s);
    for (const rec of r.records) {
      // A different session writing into the stream: what the earlier one had
      // queued is not this one's, and this one's ops all follow.
      if (rec.sessionId && e.recordSid && rec.sessionId !== e.recordSid) s = empty(true);
      if (rec.sessionId) e.recordSid = rec.sessionId;
      const before = s.items;
      s = apply(s, rec);
      if (s.items !== before && s.items.length < before.length) {
        const kind = rec.operation === 'popAll' || rec.operation === 'popOne'
          || (rec.operation === 'remove' && QUEUE_DISCARD_REASONS.has(rec.reason)) ? 'popped' : 'delivered';
        for (const i of before) if (!s.items.some((j) => j.id === i.id)) noteDeparted(e.departed, i.id, kind);
      }
      const t = typeof rec.timestamp === 'string' ? Date.parse(rec.timestamp) : NaN;
      const at = Number.isFinite(t) ? t : this.now();
      if (e.lastOpAt === null || at > e.lastOpAt) e.lastOpAt = at;
    }
    e.state = s;
  }
}

// ---- the seam for editing ------------------------------------------------------

/**
 * What to type back into the input after the queue was popped into it (Up), so
 * that one queued message is deleted or replaced and the rest go back as they
 * were. Pure: the caller drives the pane.
 *
 * @param poppedTexts  the popped messages in queue order: strings or {id, text}
 * @param opts.targetId | opts.targetText  which one (first match)
 * @param opts.action  'delete' | 'edit'
 * @param opts.newText the replacement, for 'edit'
 * @returns {{retype: string[], found: boolean}} — not found: the popped texts unchanged
 */
function planRetype(poppedTexts, { targetId = null, targetText = null, action, newText } = {}) {
  const items = (Array.isArray(poppedTexts) ? poppedTexts : [])
    .map((p) => (typeof p === 'string' ? { id: null, text: p } : { id: p && p.id ? p.id : null, text: String(p && p.text != null ? p.text : '') }));
  const original = items.map((i) => i.text);
  const at = targetId != null
    ? items.findIndex((i) => i.id === targetId)
    : targetText != null ? items.findIndex((i) => i.text === targetText) : -1;
  if (at === -1) return { retype: original, found: false };
  if (action === 'delete') return { retype: [...original.slice(0, at), ...original.slice(at + 1)], found: true };
  if (action === 'edit' && typeof newText === 'string') {
    return { retype: [...original.slice(0, at), newText, ...original.slice(at + 1)], found: true };
  }
  return { retype: original, found: false };
}

module.exports = {
  QUEUE_DISCARD_REASONS, empty, apply, isSystemText, wire, capText, planRetype,
  scanQueueOps, coldStart, QueueTracker,
  WIRE_TEXT_MAX, IDLE_STALE_MS, COLD_LOOKBACK, DEPARTED_MAX,
};
