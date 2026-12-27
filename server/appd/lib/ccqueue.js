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
// that does not fit (a dequeue with nothing queued and nothing let go of, a
// remove/popAll naming a typed message that is not there, an unknown operation,
// a broken queue record) makes the queue `certain: false`; it becomes certain
// again when a consistent operation leaves no typed message in it, because an
// empty queue has no history to be wrong about. Nothing uncertain is offered
// for editing.
//
// THE DEQUEUE (appd 3.29). A `dequeue` names no message. Claude Code (2.1.322)
// takes the first item of the LOWEST rank (now 0, next 1, later 2): a background
// task's notification is `later`, everything else `next` (a typed message and a
// peer's message alike, so a peer's message ahead of a typed one leaves first).
// A poll event (`<event …>`) leaves by a dequeue of its own, filtered to poll
// events. Taking the head of the line kept, at every such turn, the item that
// really left, and the leftovers piled up (a busy lead showed 317 system items,
// 18 of 21 sessions uncertain for good). When a dequeue may have taken either a
// typed message or something not listed (a poll event, an item let go of past
// SYSTEM_KEEP_MAX), the typed one stays listed and the queue uncertain: no
// typed message is hidden on a guess. System items (harness text) are kept to
// replay that order, bounded, and never leave this module. A read that began
// mid-file stays uncertain (`blind`) whatever it replays: an empty replay of
// half a file proves nothing.
//
// IDLE. A session idle for more than IDLE_STALE_MS ended its turn, but a turn
// Claude Code starts itself (a peer's message, a queued /compact) runs with the
// state still idle, and what waits behind it is still pending. So an idle never
// drops a typed message: it stays listed and, with no queue record for that
// long, is not trusted (see [wire]). A queue holding no typed message is known
// drained there, blind read or not; that much is kept for the next look.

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

/**
 * A queue with nothing in it. `blind`: the read began mid-file, so the replay
 * cannot vouch for an empty queue (see CERTAINTY).
 */
function empty(certain = true, blind = false) { return { items: [], certain: certain && !blind, blind }; }

/** System items kept for pairing (the oldest go first); never on the wire. */
const SYSTEM_KEEP_MAX = 64;

// Harness text Claude Code queues beside the person's messages; `event` is a
// poll event's envelope (`<event nonce="…">…</event>`, or the JSON form that
// ends `</event nonce="…">`).
const SYSTEM_PREFIX_RE = /^<(task-notification|cross-session-message|event)[\s>]/;
const NOTIFICATION_RE = /^<task-notification[\s>]/;
const POLL_EVENT_RE = /^<event[\s>]/;
/** Claude Code's rank for a queued item: a task notification `later` (2), all else `next` (1). */
const rank = (item) => (NOTIFICATION_RE.test(item.text) ? 2 : 1);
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
/**
 * Whether it is the harness's, or another agent's, by its very name. isSystemText goes by the shape too, and markup
 * that a person pasted can have that: what Up pulled back is typed back unless it is one of these.
 */
const isEnvelope = (text) => SYSTEM_PREFIX_RE.test(String(text || '')) || /^<agent-message[\s>]/.test(String(text || ''));

// Claude Code writes a peer's message with a ` hop-chain="…"` attribute in its
// opening tag on the `enqueue`, and WITHOUT it on the `remove` that takes the
// same message (absorbed_mid_turn): unpaired, the message stayed as a phantom
// and the next dequeue was paired with it instead of the typed message that left.
// Only that attribute, only in a `<cross-session-message …>` tag that opens the
// text: no other attribute, no tag anywhere else, no trimming.
const PEER_HOP_CHAIN_RE = /^(<cross-session-message(?:\s+[^\s=>"]+="[^"]*")*?) hop-chain="[^"]*"(?=(?:\s+[^\s=>"]+="[^"]*")*\s*>)/;
/**
 * The text an `enqueue` is paired with a `remove`/`popAll`/`popOne` by: the same
 * text, a leading peer tag's hop-chain left out. Every text this changes is a
 * system one (it opens with that tag); a typed message is compared as it is.
 */
function pairText(text) { return text.replace(PEER_HOP_CHAIN_RE, '$1'); }

function itemId(sessionId, timestamp, text, n) {
  return crypto.createHash('sha256')
    .update(`${sessionId || ''}\0${timestamp || ''}\0${text}${n ? `\0${n}` : ''}`)
    .digest('hex').slice(0, 12);
}

function uncertain(state) { return state.certain ? { ...state, certain: false } : state; }
const typedIn = (items) => items.some((i) => !i.system);
/** After a consistent operation: no typed message left is certain again (never for a blind read). */
function settled(items, state) {
  return { ...state, items, certain: !typedIn(items) && !state.blind ? true : state.certain };
}
const without = (items, at) => [...items.slice(0, at), ...items.slice(at + 1)];

/**
 * The queue after one transcript record. Records that are not queue operations
 * leave `state` as it is (the same object). Never throws, never mutates.
 * `off`: where the record's line begins in the transcript, kept on the item an
 * enqueue adds (QueueTracker.emptied compares an edit's mark with it).
 */
function apply(state, record, off = null) {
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
      const system = record.isMeta === true || isSystemText(text);
      const item = { id, text, at: Number.isFinite(at) ? at : null, system };
      if (Number.isFinite(off)) item.off = off;
      const items = [...s.items, item];
      if (!system || items.filter((i) => i.system).length <= SYSTEM_KEEP_MAX) return { ...s, items };
      // Let go of the oldest system item; `evicted` counts those Claude Code may still hold.
      return { ...s, items: without(items, items.findIndex((i) => i.system)), evicted: (s.evicted || 0) + 1 };
    }
    case 'dequeue': {
      // Nothing here: an item let go of left, or a record was missed.
      if (s.items.length === 0) return s.evicted > 0 ? { ...s, evicted: s.evicted - 1 } : uncertain(s);
      let at = -1;     // a turn's dequeue: the first item of the lowest rank
      let poll = -1;   // a poll events' dequeue: the first poll event
      s.items.forEach((i, k) => {
        if (POLL_EVENT_RE.test(i.text)) { if (poll === -1) poll = k; } else if (at === -1 || rank(i) < rank(s.items[at])) at = k;
      });
      if (at === -1) return settled(without(s.items, poll), s);
      if (!s.items[at].system) {
        // A typed message, unless the record was a poll events' dequeue or took
        // an item let go of: then the typed one stays, and is not trusted.
        if (poll !== -1) return settled(without(s.items, poll), uncertain(s));
        if (s.evicted > 0) return { ...uncertain(s), evicted: s.evicted - 1 };
      }
      return settled(without(s.items, at), s);
    }
    case 'remove':
    case 'popAll':
    case 'popOne': {
      if (text === null) return uncertain(s);
      // Paired by text: the exact text first (a twin that differs only in its
      // hop-chain is another message), then a peer message's hop-chain aside.
      let at = s.items.findIndex((i) => i.text === text);
      if (at === -1) {
        const key = pairText(text);
        at = s.items.findIndex((i) => pairText(i.text) === key);
      }
      // A system item that is not here was let go of, taken by an earlier
      // dequeue or queued before the read began: nothing typed is in doubt.
      if (at === -1) {
        if (!isSystemText(text)) return uncertain(s);
        return s.evicted > 0 ? { ...s, evicted: s.evicted - 1 } : s;
      }
      return settled(without(s.items, at), s);
    }
    default:
      return uncertain(s);
  }
}

/**
 * The queue as an idle session shows it, for one look (see IDLE): idle past
 * IDLE_STALE_MS since `stateSinceMs`, the system items queued before are
 * dropped, and a queue holding no typed message is certain. A typed message is
 * never dropped here. [QueueTracker.poll] never stores the result.
 */
function drainedByIdle(state, { sessionState = null, stateSinceMs = null, now = Date.now() } = {}) {
  if (sessionState !== 'idle' || !Number.isFinite(stateSinceMs) || now - stateSinceMs <= IDLE_STALE_MS) return state;
  const items = state.items.filter((i) => !i.system || (Number.isFinite(i.at) && i.at >= stateSinceMs));
  if (!typedIn(items)) return { ...state, items, certain: true };
  return items.length === state.items.length ? state : { ...state, items };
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
 * STALENESS: Claude Code takes from its queue the moment a turn ends. If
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
  // Only what a person typed: harness items are never a queued message, and
  // were most of the bytes (system items are paired here, never shipped).
  const typed = s.items.filter((i) => !i.system);
  let certain = !!s.certain;
  if (certain && typed.length && sessionState === 'idle' && Number.isFinite(stateSinceMs)
      && now - stateSinceMs > IDLE_STALE_MS && (!Number.isFinite(lastOpAt) || now - lastOpAt > IDLE_STALE_MS)) {
    certain = false;
  }
  return {
    certain,
    count: typed.length,
    items: typed.map((i) => {
      const c = capText(i.text);
      return { id: i.id, text: c.text, at: i.at, system: false, editable: certain, truncated: c.truncated, ...(i.ids && { first: i.ids[0] }) };
    }),
  };
}

/**
 * One hash per wire queue (16 hex): the same queue gives the same hash on every
 * look; a change of text, order, an item or certainty gives a new one. What
 * /screen sends as `ccQueueHash` and a client echoes back as `qheld`. Null for
 * no queue.
 */
function wireHash(w) {
  if (!w || !Array.isArray(w.items)) return null;
  return crypto.createHash('sha256').update(JSON.stringify([!!w.certain, w.items, ...(w.changing ? [true] : [])])).digest('hex').slice(0, 16);
}

/** What a list row asked with `queue=count` carries: the count and certain, no bodies. */
function countOnly(w) {
  if (!w || !Array.isArray(w.items)) return null;
  return { certain: !!w.certain, count: Number.isFinite(w.count) ? w.count : w.items.length };
}

// ---- reading the transcript -------------------------------------------------------

/** The records of one kind: what every line of them has in it, and their type. */
const QUEUE_OPS = Object.freeze({ mark: Buffer.from('queue-operation'), type: 'queue-operation' });
/** What became a prompt. A message typed while nothing runs goes straight in, and the queue has no record of it. */
const PROMPTS = Object.freeze({ mark: Buffer.from('"promptSource"'), type: 'user' });
const COLD_LOOKBACK = 4 * 1024 * 1024;
const SCAN_CHUNK = 1024 * 1024;

/** Where a cold start begins reading a transcript of `size` bytes. */
function coldStart(size, lookback = COLD_LOOKBACK) { return size > lookback ? size - lookback : 0; }

/**
 * The queue records (or those [of] another kind) whose lines are complete in [from, to), in order,
 * where each one's line begins (`starts`, in step with `records`), and how
 * far the read got (`scannedTo` is always just past a newline). Only lines that
 * carry the mark are decoded; a marked line that does not decode is counted in
 * `broken` (it may have been a queue record). A read that starts mid-file
 * (`aligned: false`) drops the fragment before its first newline.
 *
 * Opened as the reads off the loop open it (READ_FLAGS: a FIFO at the path never waits for a
 * writer), and a file the descriptor's own stat shows is not a regular one is never read: answered
 * as a file that could not be opened. An fs with no fstatSync is taken at its word.
 */
function scanQueueOps(fsImpl, file, from, to, { aligned = true, of = QUEUE_OPS } = {}) {
  let fd;
  try { fd = fsImpl.openSync(file, READ_FLAGS); } catch { return { records: [], starts: [], scannedTo: from, broken: 0 }; }
  if (typeof fsImpl.fstatSync === 'function') {
    let regular = false;
    try { regular = fsImpl.fstatSync(fd).isFile(); } catch { /* answered as a failed open */ }
    if (!regular) {
      try { fsImpl.closeSync(fd); } catch { /* closed */ }
      return { records: [], starts: [], scannedTo: from, broken: 0 };
    }
  }
  const records = [];
  const starts = [];
  let broken = 0;
  let scannedTo = from;
  try {
    let pos = from;
    let skipFirst = !aligned && from > 0;
    if (skipFirst) {
      // A start that lands exactly on a line keeps that line: only a fragment is dropped.
      const prev = Buffer.alloc(1);
      if (fsImpl.readSync(fd, prev, 0, 1, from - 1) === 1 && prev[0] === 0x0a) skipFirst = false;
    }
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
        if (line.indexOf(of.mark) === -1) continue;
        let d;
        try { d = JSON.parse(line.toString('utf8')); } catch { broken++; continue; }
        if (d && d.type === of.type) { records.push(d); starts.push(pos - chunk.length + lineStart); }
      }
      carry = Buffer.from(chunk.subarray(at));
    }
  } finally {
    try { fsImpl.closeSync(fd); } catch { /* closed */ }
  }
  return { records, starts, scannedTo, broken };
}

/** The words of what went straight in as a prompt in [from, to) of a transcript, and never waited in the queue. */
function promptsIn(fsImpl, file, from, to) {
  return scanQueueOps(fsImpl, file, from, to, { of: PROMPTS }).records.filter((r) => r.promptSource !== 'queued').flatMap((r) => {
    const c = r.message && r.message.content;
    return typeof c === 'string' ? [c] : Array.isArray(c) ? [c.map((b) => (b && typeof b.text === 'string' ? b.text : '')).join('\n')] : [];
  });
}

/**
 * An fs for one QueueTracker.poll() replay: `file` stats as `stat` and reads from `bytes`, its
 * bytes from offset `lo` on; every other path is `real`'s. A read before `lo` throws. `failed`:
 * what the read off the loop met, met again here, so poll() answers as it does over the file —
 * `{open: e}` (it could not be opened, or was not a regular file) throws from the open, and
 * `{read: e}` from the first read.
 */
function prefetched(real, file, stat, lo, bytes, failed = null) {
  const fd = { prefetched: file };   // never a real descriptor
  return {
    statSync: (p, ...a) => (p === file ? stat : real.statSync(p, ...a)),
    openSync: (p, ...a) => {
      if (p !== file) return real.openSync(p, ...a);
      if (failed && failed.open) throw failed.open;
      return fd;
    },
    closeSync: (f, ...a) => (f === fd ? undefined : real.closeSync(f, ...a)),
    // The read off the loop found a regular file (one that was not is `failed.open`).
    fstatSync: (f, ...a) => (f === fd ? REGULAR : real.fstatSync(f, ...a)),
    readSync: (f, buf, off, len, pos) => {
      if (f !== fd) return real.readSync(f, buf, off, len, pos);
      if (failed && failed.read) throw failed.read;
      if (pos < lo) throw new Error('read before the prefetched bytes');
      const s = pos - lo;
      if (s >= bytes.length) return 0;
      return bytes.copy(buf, off, s, Math.min(bytes.length, s + len));
    },
  };
}

// O_NONBLOCK: a FIFO at a transcript's path opens at once instead of holding a libuv thread until a
// writer comes; O_NOCTTY: a terminal device there never becomes the daemon's controlling terminal.
const READ_FLAGS = realFs.constants.O_RDONLY | realFs.constants.O_NONBLOCK | (realFs.constants.O_NOCTTY || 0);
const NO_BYTES = Buffer.alloc(0);
const REGULAR = Object.freeze({ isFile: () => true });
/**
 * How many times another look may move the name under pollAsync: at the ASYNC_TRIES-th move it
 * answers from the name as it stands, so it reads at most ASYNC_TRIES times (its first read, then
 * one after each earlier move).
 */
const ASYNC_TRIES = 3;

/**
 * `len` bytes of `file` from `from`, on libuv's pool: `{bytes, failed, size, noted}`. `bytes` is
 * short when the file shrank under the read. `failed` is null, `{open: e}` when it could not be
 * opened or the descriptor's own stat says it is not a regular file (a FIFO, a device: never read),
 * or `{read: e}` when a read failed. `size` is that stat's size (null when there was none, or the
 * file is not a regular one), and `noted` what `note()` gave just before the stat was asked for.
 * A `len` of 0 opens and stats only.
 */
async function readRange(fsp, file, from, len, note = () => null) {
  let fh;
  try { fh = await fsp.open(file, READ_FLAGS); } catch (e) { return { bytes: NO_BYTES, failed: { open: e }, size: null, noted: null }; }
  let size = null;
  let noted = null;
  try {
    noted = note();
    if (!(await fh.stat().then((s) => { if (s.isFile()) size = s.size; return s.isFile(); }))) {
      return { bytes: NO_BYTES, failed: { open: Object.assign(new Error(`${file} is not a regular file`), { code: 'EFTYPE' }) }, size, noted };
    }
    if (len <= 0) return { bytes: NO_BYTES, failed: null, size, noted };
    const bytes = Buffer.alloc(len);
    const { bytesRead } = await fh.read(bytes, 0, len, from);
    return { bytes: bytesRead === len ? bytes : bytes.subarray(0, Math.max(0, bytesRead)), failed: null, size, noted };
  } catch (e) {
    return { bytes: NO_BYTES, failed: { read: e }, size, noted };
  } finally {
    await fh.close().catch(() => { /* closed */ });
  }
}

/** Whether tracker entry `e` reads `file` for session `sid` (poll() keeps it rather than starting cold). */
function sameRun(e, file, sid) {
  return !!e && e.transcript === file && !(sid && e.sessionId && sid !== e.sessionId);
}

/** How many departed ids a name remembers (the oldest go first), and how many typed messages that were queued or popped. */
const DEPARTED_MAX = 200;
/** So many of the ids that a message had are known: the first one, and the last. */
const IDS_MAX = 8;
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
    this.byName = new Map();   // name -> { transcript, sessionId, scannedTo, state, recordSid, lastOpAt, departed, moves }
    this.edited = new Map();   // name -> the queue as it was, for as long as an edit has it out of Claude Code
  }

  get size() { return this.byName.size; }
  forget(name) { this.byName.delete(name); }
  /** The session has another name now: what is known of its queue goes with it. */
  move(from, to) {
    const e = this.byName.get(from);
    if (!e || from === to) return;
    this.byName.set(to, e);
    this.byName.delete(from);
  }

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
   * Does `edit` (lib/queueedit.js), and until that is done says so with `changing` on the wire. It
   * types the messages back one after the other, for seconds: meanwhile the wire has them all as they
   * were, or whoever comes to look just then would take the ones that are not back yet for delivered.
   */
  async whileChanging(name, edit) {
    this.edited.set(name, null);
    try { return await edit(); } finally { this.edited.delete(name); }
  }

  /**
   * The messages this name's records have queued (`typed`) and popped (`popped`) since the transcript
   * was `mark` bytes long, each in the order of the records, also when they have left since. One that
   * only looks like the harness's (isSystemText, not isEnvelope) is among them, marked `system` as
   * ever. Reads on first. Kept only [whileChanging]. Null when nothing was read for the name or the run
   * changed.
   */
  since(name, mark) {
    const e = this.byName.get(name);
    if (!e || !Number.isSafeInteger(mark) || mark < 0) return null;
    this.poll(name, { transcript: e.transcript, sessionId: e.sessionId });
    if (this.byName.get(name) !== e || e.scannedTo < mark) return null;
    const of = (how) => e.moves.filter((m) => m.how === how && m.off >= mark).map((m) => m.item);
    return { typed: of('typed'), popped: of('popped') };
  }

  /**
   * An edit typed messages back (lib/queueedit.js): each of `pairs` is one of them as it was
   * popped, and as it is queued now. Its `ids` are all it had before, the first one first, so that
   * whoever knows it by one of those finds it again; the wire gives the `first`.
   */
  renamed(name, pairs) {
    const e = this.byName.get(name);
    if (!e) return;
    const ids = new Map(pairs.map(([was, now]) => {
      const all = [...(was.ids || []), was.id];
      return [now.id, all.length > IDS_MAX ? [all[0], ...all.slice(1 - IDS_MAX)] : all];
    }));
    e.state = { ...e.state, items: e.state.items.map((i) => (ids.has(i.id) ? { ...i, ids: ids.get(i.id) } : i)) };
    for (const [now, before] of ids) {
      for (const id of before) {
        // It waits again, or Claude took it before this could be said of it.
        if (e.departed.has(now)) noteDeparted(e.departed, id, e.departed.get(now)); else e.departed.delete(id);
      }
    }
  }

  /**
   * Up pulled nothing back into the input (lib/queueedit.js): Claude Code's
   * queue held no typed message when it was pressed, just after the transcript
   * was `mark` bytes long. Every typed message enqueued before the mark is gone
   * (still listed only because a record was not paired); one enqueued at or
   * past it stays, as replayed. System items all stay: Up never pulls them
   * back, so it proves nothing about them, and one taken out here that was
   * still queued would let the next dequeue take a typed message in its place.
   * Reads on first, so everything written before the mark is in. Certain,
   * unless a typed message that stays was already in doubt (as settled(): a
   * system item never makes the queue uncertain). False, and nothing changed,
   * when nothing was read for the name or the run changed.
   */
  emptied(name, mark) {
    const e = this.byName.get(name);
    if (!e || !Number.isSafeInteger(mark) || mark < 0) return false;
    this.poll(name, { transcript: e.transcript, sessionId: e.sessionId });
    if (this.byName.get(name) !== e || e.scannedTo < mark) return false;
    const items = e.state.items.filter((i) => i.system || (Number.isFinite(i.off) && i.off >= mark));
    e.state = { ...e.state, items, ...(typedIn(items) ? {} : { certain: true, blind: false }) };
    return true;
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
        transcript: file, sessionId: sid, scannedTo: from, state: empty(true, from > 0), recordSid: null, lastOpAt: null,
        departed: new Map(), moves: [],
      };
      this.byName.set(name, e);
      this.read(e, from, size, from === 0);
    } else if (size > e.scannedTo) {
      if (!e.sessionId) e.sessionId = sid;
      this.read(e, e.scannedTo, size, true);
    }
    if (!this.edited.has(name)) e.moves = [];   // only an edit asks for them, and they are whole messages
    const look = {
      sessionState: st.state || null,
      stateSinceMs: Number.isFinite(st.stateSinceMs) ? st.stateSinceMs : null,
      lastOpAt: e.lastOpAt,
      now: this.now(),
    };
    const view = drainedByIdle(e.state, look);
    // What an idle look proves is kept, or a read that began mid-file would
    // never be trusted again: no typed message was waiting. The replay itself
    // is never cut.
    if (view.certain && !e.state.certain && !typedIn(e.state.items)) e.state = { ...e.state, certain: true, blind: false };
    const w = wire(view, look);
    if (!this.edited.has(name)) return w;
    // The edit looks first of all, before it presses anything.
    if (!this.edited.get(name)) this.edited.set(name, w);
    return { ...this.edited.get(name), changing: true };
  }

  /**
   * poll() with the transcript's stat and read on libuv's pool, never on the event loop (Train F,
   * F-b: the session list polls every row's queue, and a read of a transcript Claude is appending
   * to can wait in the kernel for the filesystem journal). The bytes poll() is about to read are
   * read first, and poll() then replays over them (prefetched), so the answer is the one it gives
   * over the file. Nothing here reads on the loop (P10b): a read that came up short is replayed as
   * poll() reads a file that shrank under it, a file that cannot be opened (or is not a regular
   * file: opened O_NONBLOCK, a FIFO never waits for a writer, and is never read) as poll() answers
   * one it cannot open, a read that failed as poll() throws it, a stat that failed as poll() answers.
   *
   * ⚠ THE REPLAY RUNS ONLY OVER THE ENTRY AS IT WAS BEFORE THE READ: the same object at the same
   * scannedTo. A look that ran while this one waited at its stat or its read (/screen's sync
   * poll, a second list call) may have read past this stat; a replay over the older, smaller
   * stat reads that as a file that shrank and RESETS the name: a queued message lost, a proven
   * queue turned uncertain, and still wrong on the next look. Comparing where the read would
   * begin was not enough: once the file grew by more than the cold lookback, the reset's own
   * start passes it.
   *
   * ⚠ AND A LOOK THAT RAN MEANWHILE NEVER SENDS THIS ONE TO THE LOOP (P10b: two watchers of one
   * session, two listings at once fell back to a sync poll). When the name moved under the read:
   * if the look that moved it read this run at least as far as this stat, the queue as it left it
   * is the answer, with no read; else this look reads on from where the name stands now, over the
   * same stat, and replays. At the ASYNC_TRIES-th such move it answers from the name as it stands
   * (null when another run holds it), so it reads at most ASYNC_TRIES times. A stat below an
   * UNTOUCHED entry's scannedTo is a file that really shrank (nothing read the name since before
   * the stat): replayed as poll() resets.
   *
   * ⚠ A STAT BELOW A MOVED SAME-RUN scannedTo IS ONE OF TWO THINGS (P10b): older than that
   * look's read (the file grew past this stat and the look read on: the queue as it left it is the
   * answer), or the file was rewritten shorter since that look read (poll() starts again from it;
   * answering from the name hands back messages from bytes the file no longer holds). Only a size
   * asked for AFTER that look's read tells them apart: this look's own read's descriptor when its
   * stat was asked for with the name standing as it stands now, else one open and its descriptor's
   * stat (never a second path stat or read: a look held at one waits there). Shorter than what the
   * name read: replayed as poll() resets, from that size. Not shorter, or no size: the name as it stands.
   */
  async pollAsync(name, st = {}) {
    const fsp = this.fs.promises;
    const file = st && st.transcript ? st.transcript : null;
    if (!file || !fsp) return this.poll(name, st);
    const sid = st.sessionId || null;
    // Where the name stands (its entry and how far it read); still(m): nothing moved it since `m`.
    const mark = () => { const e = this.byName.get(name); return { e, at: e ? e.scannedTo : null }; };
    const still = (m) => { const e = this.byName.get(name); return e === m.e && (!e || e.scannedTo === m.at); };
    const asItStands = (e) => (sameRun(e, file, sid) ? this.replay(name, st, file, { size: e.scannedTo }, e.scannedTo) : null);
    let base = mark();   // the name as it stood when `stat` was asked for
    let stat;
    try { stat = await fsp.stat(file); } catch {
      // poll()'s answer for a file it cannot stat; a name another look polled meanwhile is left as that look left it.
      if (still(base)) this.byName.delete(name);
      return null;
    }
    let seen = null;     // { size, m }: the last descriptor's size this look saw, and the name as it stood when it was asked
    for (let moves = 0; ;) {
      if (!still(base)) {
        const e = this.byName.get(name);
        if (++moves >= ASYNC_TRIES) return asItStands(e);
        if (sameRun(e, file, sid) && e.scannedTo >= stat.size) {
          if (e.scannedTo === stat.size) return asItStands(e);
          if (!seen || !still(seen.m)) {
            const m = mark();
            const o = await readRange(fsp, file, 0, 0);
            if (!still(m)) continue;                   // moved again while the size was asked for
            if (o.size === null) return asItStands(e);   // no size to judge by
            seen = { size: o.size, m };
          }
          if (seen.size >= e.scannedTo) return asItStands(e);
          stat = { size: seen.size };   // rewritten shorter: read and replay from it as poll() resets
        }
        base = mark();
      }
      const from = this.readFrom(name, file, sid, stat.size);
      let got = { bytes: NO_BYTES, failed: null };
      if (from !== null && from < stat.size) {
        got = await readRange(fsp, file, from, stat.size - from, mark);
        if (got.size !== null) seen = { size: got.size, m: got.noted };
      }
      // Checked again after the read, which waited too; from here to the replay's end nothing awaits.
      if (!still(base) || this.readFrom(name, file, sid, stat.size) !== from) continue;
      return this.replay(name, st, file, stat, from === null ? stat.size : from, got.bytes, got.failed);
    }
  }

  /**
   * poll() over bytes already read (prefetched): `file` stats as `stat` and reads as `bytes` from
   * `lo` on, meeting `failed` as the read off the loop met it. A replay that failed for any other
   * reason (a read outside the bytes) puts the name back as it was and throws.
   */
  replay(name, st, file, stat, lo, bytes = NO_BYTES, failed = null) {
    const held = this.fs;
    const before = this.byName.get(name);
    this.fs = prefetched(held, file, stat, lo, bytes, failed);
    try {
      return this.poll(name, st);
    } catch (e) {
      if (!(failed && e === failed.read)) {
        if (before) this.byName.set(name, before); else this.byName.delete(name);
      }
      throw e;
    } finally { this.fs = held; }
  }

  /**
   * Where poll() would begin reading `file` for `name` when it is `size` bytes long (the byte
   * before a mid-file start included: the newline check), or null when it would read nothing.
   */
  readFrom(name, file, sid, size) {
    const e = this.byName.get(name);
    if (!sameRun(e, file, sid) || size < e.scannedTo) {
      const from = coldStart(size, this.coldLookback);
      return from > 0 ? from - 1 : 0;
    }
    return size > e.scannedTo ? e.scannedTo : null;
  }

  read(e, from, to, aligned) {
    const r = scanQueueOps(this.fs, e.transcript, from, to, { aligned });
    e.scannedTo = r.scannedTo;
    let s = e.state;
    if (r.broken) s = uncertain(s);
    for (let k = 0; k < r.records.length; k++) {
      const rec = r.records[k];
      // A different session writing into the stream: what the earlier one had
      // queued is not this one's, and this one's ops all follow.
      if (rec.sessionId && e.recordSid && rec.sessionId !== e.recordSid) s = empty(true);
      if (rec.sessionId) e.recordSid = rec.sessionId;
      const before = s.items;
      s = apply(s, rec, r.starts[k]);
      if (s.items !== before && s.items.length < before.length) {
        const kind = rec.operation === 'popAll' || rec.operation === 'popOne'
          || (rec.operation === 'remove' && QUEUE_DISCARD_REASONS.has(rec.reason)) ? 'popped' : 'delivered';
        for (const i of before) if (!s.items.some((j) => j.id === i.id)) {
          for (const id of [i.id, ...(i.ids || [])]) noteDeparted(e.departed, id, kind);
          if (kind === 'popped' && !isEnvelope(i.text)) e.moves.push({ how: 'popped', off: r.starts[k], item: i });
        }
      }
      const last = s.items.at(-1);
      if (rec.operation === 'enqueue' && last && !before.includes(last) && !isEnvelope(last.text)) e.moves.push({ how: 'typed', off: r.starts[k], item: last });
      if (e.moves.length > DEPARTED_MAX) e.moves.splice(0, e.moves.length - DEPARTED_MAX);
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
  QUEUE_DISCARD_REASONS, empty, apply, isSystemText, isEnvelope, pairText, wire, wireHash, countOnly, drainedByIdle, capText, planRetype,
  scanQueueOps, promptsIn, coldStart, QueueTracker,
  WIRE_TEXT_MAX, IDLE_STALE_MS, COLD_LOOKBACK, DEPARTED_MAX, SYSTEM_KEEP_MAX,
};
