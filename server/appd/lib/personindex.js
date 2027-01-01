'use strict';
/**
 * The PERSON's own messages over a whole session transcript, for the scroll
 * ruler: where each one sits in the paging space, when, and a short clean
 * preview, so the ruler can mark the whole conversation before the pages that
 * hold those messages have loaded, and a tap can load up to one of them.
 *
 * `at` is the byte of the record that draws the bubble. The reader stamps the
 * same number on the bubble (readTranscript, `at`), and a client that pages back
 * with `until` until its `windowStart <= at` has it. A message typed while
 * Claude was busy is placed at its ENQUEUE, the earliest byte that can draw it,
 * so paging to it always brings it in (a page that splits the enqueue from its
 * delivery draws it at the delivery, which is below).
 *
 * ⚠ NOT THE READER RUN OVER THE WHOLE FILE. Measured on the largest transcript
 * on one working host (1.1 GB, 200 messages of the person): paging the reader
 * back over all of it took 21 s, single pages up to 1.1 s, all of it blocking the
 * daemon. This reads the file once, a chunk at a time with a yield between
 * chunks, and parses only the records that can draw a bubble of the person's:
 * queue operations and `user` records with text in them. Tool results, by far
 * the largest `user` records (234 of 273 MB in that file), are known by their
 * bytes and passed unparsed. Which of the parsed records draw a bubble is decided
 * by the reader's own rules, mirrored in [apply] for a cold read of the whole
 * file as one window; transcript-person-index.test.js holds the two to the same
 * answer.
 *
 * Cached per file by identity (device, inode) and the byte the scan reached: a
 * grown file is read from there on, a replaced or shortened one from the start.
 * Bounded: the newest MAX_ENTRIES messages per file (`dropped` counts the rest),
 * MAX_FILES files, and STATE_MAX entries of queue state carried between scans.
 */
const fs = require('node:fs');
const T = require('./transcript');

/** Bytes read per step; the scan yields to the event loop between steps. */
const CHUNK = 4 * 1024 * 1024;
/**
 * Bytes of a step parsed between yields (Train L). A whole 4 MB step parsed at once held the
 * loop about 0.6 s on a box at a quarter of a CPU; the read stays one step, the parse yields
 * after each piece of whole records this long (a longer record is parsed whole first).
 */
const PIECE = 256 * 1024;
/** A longer record is skipped, as the reader skips one longer than its window. */
const MAX_LINE = 64 * 1024 * 1024;
/** Messages kept per file, the newest. */
const MAX_ENTRIES = 5000;
/** Files kept indexed, the least recently asked for dropped first. */
const MAX_FILES = 16;
/** A preview's length, in UTF-16 units, before the ellipsis. */
const PREVIEW_CHARS = 60;
/** Queue state (waiting, drained, notifications) carried between scans. */
const STATE_MAX = 512;

const TYPE_FIRST = Buffer.from('{"type":"');
const QUEUE_LEAD = Buffer.from('{"type":"queue-operation"');
const USER_LEAD = Buffer.from('{"type":"user"');
// JSON.stringify writes these keys exactly so, and a string value cannot hold
// them: its quotes are escaped. So their absence is proof, never a guess.
const TYPE_USER = Buffer.from('"type":"user"');
const TYPE_TEXT = Buffer.from('"type":"text"');
const MESSAGE_KEY = Buffer.from('"message":');
const USER_ARRAY = Buffer.from('{"role":"user","content":[');
/** How a tool_result block opens, in either key order Claude Code has written. */
const TOOL_RESULT_LEADS = [Buffer.from('{"tool_use_id":'), Buffer.from('{"type":"tool_result"')];
/** How a text block opens: JSON.stringify writes `type` first, as Claude Code builds it. */
const TEXT_BLOCK = Buffer.from('{"type":"text"');

const cache = new Map();

function startsWith(buf, a, b, lit) {
  return b - a >= lit.length && buf.compare(lit, 0, lit.length, a, a + lit.length) === 0;
}

/**
 * Whether the record in buf[a, b) can draw a bubble of the person's, from its
 * bytes. Only `queue-operation` and `user` records ever do. A `user` record whose
 * array has no text block anywhere draws nothing (the reader takes a bubble's text
 * from the array's text blocks only). One whose array LEADS with a tool_result
 * block is a tool's answer, passed unparsed even when that answer is itself text
 * blocks, unless a text block of its own stands beside it in the array: the reader
 * draws those words, so the index marks them too ([topLevelBlock], no parse).
 */
function candidate(buf, a, b) {
  if (startsWith(buf, a, b, TYPE_FIRST)) {
    if (startsWith(buf, a, b, QUEUE_LEAD)) return true;
    if (!startsWith(buf, a, b, USER_LEAD)) return false;
  }
  const line = buf.subarray(a, b);
  if (line.indexOf(TYPE_USER) === -1) return false;
  const m = line.indexOf(MESSAGE_KEY);
  const s = m + MESSAGE_KEY.length;
  if (m !== -1 && s + USER_ARRAY.length <= line.length
    && line.compare(USER_ARRAY, 0, USER_ARRAY.length, s, s + USER_ARRAY.length) === 0) {
    if (line.indexOf(TYPE_TEXT) === -1) return false;
    const first = s + USER_ARRAY.length;
    if (TOOL_RESULT_LEADS.some((lead) => startsWith(line, first, line.length, lead))) {
      return topLevelBlock(line, first, TEXT_BLOCK);
    }
  }
  return true;
}

/**
 * Whether the array whose elements begin at line[from] has an element of its own
 * (not one nested in another) that opens with [lit]: a walk over the bytes that
 * keeps the depth and skips strings, so a block quoted inside a tool's answer, or
 * nested in its content, never counts.
 */
function topLevelBlock(line, from, lit) {
  let depth = 0;
  for (let k = from; k < line.length; k++) {
    const c = line[k];
    if (c === 0x22) {
      for (k++; k < line.length && line[k] !== 0x22; k++) if (line[k] === 0x5c) k++;
    } else if (c === 0x7b || c === 0x5b) {
      if (depth === 0 && c === 0x7b && startsWith(line, k, line.length, lit)) return true;
      depth++;
    } else if (c === 0x7d || c === 0x5d) {
      if (depth === 0) return false;
      depth--;
    }
  }
  return false;
}

/** Code points a one-line preview never carries: controls, bidi, zero-width, separators, tags. */
function stripped(c) {
  return c < 0x20 || (c >= 0x7f && c <= 0x9f) || (c >= 0x200b && c <= 0x200f) || (c >= 0x2028 && c <= 0x202e)
    || (c >= 0x2060 && c <= 0x206f) || c === 0xfeff || c === 0x061c || (c >= 0xe0000 && c <= 0xe007f);
}

/** One clean line of at most PREVIEW_CHARS, an ellipsis when cut. */
function preview(text) {
  let out = '';
  let gap = false;
  for (const ch of String(text).slice(0, PREVIEW_CHARS * 8)) {
    if (stripped(ch.codePointAt(0)) || /\s/.test(ch)) { gap = out.length > 0; continue; }
    const piece = gap ? ` ${ch}` : ch;
    if (out.length + piece.length > PREVIEW_CHARS) return `${out}…`;
    out += piece;
    gap = false;
  }
  return out;
}

function boundedPush(map, key, value) {
  const list = map.get(key);
  if (list) list.push(value);
  else {
    if (map.size >= STATE_MAX) map.delete(map.keys().next().value);
    map.set(key, [value]);
  }
}

/**
 * One parsed record through the reader's rules for the person's bubbles: the
 * `queue-operation` case and the `user` case of readTranscript, cold, in the
 * same order, keeping only what decides whether a bubble of theirs is drawn.
 * `add` draws one and returns it; a delivered queued message keeps its place. `take`
 * takes one out again.
 */
function apply(st, d, at, add, take) {
  const ts = d.timestamp ? Math.floor(Date.parse(d.timestamp) / 1000) || null : null;
  const sidechain = d.isSidechain === true;
  if (d.type === 'queue-operation') {
    const content = typeof d.content === 'string' ? d.content : '';
    if (d.operation === 'enqueue') {
      if (!content.trim() || T.peerNoteFromQueue(content, null)) return;
      if (T.machineText(content)) {
        if (T.describeMachineText(content)) {
          st.notifySeen.push(content);
          if (st.notifySeen.length > STATE_MAX) st.notifySeen.shift();
        }
        return;
      }
      boundedPush(st.queued, content, add(at, ts, content, sidechain));
    } else if (d.operation === 'remove' || T.leftUndelivered(d)) {
      const pending = st.queued.get(content);
      const e = pending && pending.length ? pending.shift() : null;
      if (pending && pending.length === 0) st.queued.delete(content);
      // Pulled back out of the queue: it was never sent, and the reader takes its bubble away.
      if (T.leftUndelivered(d)) { if (e) take(e); return; }
      if (e) { if (ts) e.ts = ts; return; }
      if (content.trim() && !T.machineText(content) && !T.peerNoteFromQueue(content, null)) add(at, ts, content, sidechain);
    } else if (d.operation === 'dequeue') {
      for (const [content, pending] of st.queued) {
        for (const e of pending) {
          if (ts) e.ts = ts;
          boundedPush(st.drained, content, 1);
        }
      }
      st.queued.clear();
    }
    return;
  }
  if (d.type !== 'user') return;
  const t = T.textOf(d.message && d.message.content);
  if (!t.trim() || st.queued.has(t)) return;
  if (d.isCompactSummary === true || T.injectedByTool(d) || T.cutOffNote(d, t) || T.peerNote(d, t, null)) return;
  const copies = st.drained.get(t);
  if (copies && copies.length) {
    copies.shift();
    if (!copies.length) st.drained.delete(t);
    return;
  }
  if (T.notificationEcho(d)) {
    const i = st.notifySeen.indexOf(t);
    if (i >= 0) { st.notifySeen.splice(i, 1); return; }
  }
  if (T.contextBreakdownBody(t, { meta: d.isMeta === true && !d.origin }) !== null) return;
  if (T.machineText(t) && !T.typedByHuman(d)) {
    const rest = T.humanRemainder(t);
    if (rest) add(at, ts, rest, sidechain);
    return;
  }
  add(at, ts, t, sidechain);
}

function fresh(stat) {
  return {
    dev: stat.dev, ino: stat.ino, end: 0,
    st: { queued: new Map(), drained: new Map(), notifySeen: [] },
    list: [], total: 0, building: null,
    stats: { scans: 0, bytesScanned: 0, parsed: 0 },
  };
}

/** Reads [e.end, size) and moves e.end to the end of the last whole record in it. */
async function scan(e, path, size) {
  e.stats.scans += 1;
  e.stats.bytesScanned = 0;
  e.stats.parsed = 0;
  const add = (at, ts, text, sidechain) => {
    const entry = { at, ts, text: preview(text) };
    if (sidechain) return entry;
    e.list.push(entry);
    e.total += 1;
    if (e.list.length > MAX_ENTRIES + 1024) e.list.splice(0, e.list.length - MAX_ENTRIES);
    return entry;
  };
  const take = (entry) => {
    const i = e.list.lastIndexOf(entry);
    if (i >= 0) { e.list.splice(i, 1); e.total -= 1; }
  };
  // On libuv's pool (Train L): a first scan reads a whole transcript, and on the loop it
  // held the daemon's main thread in pread for seconds. O_NONBLOCK: a FIFO never holds the open.
  const fh = await fs.promises.open(path, fs.constants.O_RDONLY | fs.constants.O_NONBLOCK | (fs.constants.O_NOCTTY || 0));
  try {
    const chunk = Buffer.allocUnsafe(CHUNK);
    let pos = e.end;
    let lineStart = pos;
    let partial = [];
    let partialLen = 0;
    let skipping = false;
    while (pos < size) {
      const { bytesRead: n } = await fh.read(chunk, 0, Math.min(CHUNK, size - pos), pos);
      if (n <= 0) break;
      e.stats.bytesScanned += n;
      const view = chunk.subarray(0, n);
      let i = 0;
      let piece = 0;   // where in `view` this piece of the parse began
      for (;;) {
        if (i - piece >= PIECE) {
          // `view` is `chunk`, which is not read into again until this step is parsed.
          piece = i;
          await new Promise((r) => setImmediate(r));
        }
        const nl = view.indexOf(0x0a, i);
        if (nl === -1) {
          if (!skipping && partialLen + (n - i) > MAX_LINE) { skipping = true; partial = []; partialLen = 0; }
          if (!skipping && n > i) { partial.push(Buffer.from(view.subarray(i, n))); partialLen += n - i; }
          break;
        }
        if (!skipping) {
          const line = partialLen ? Buffer.concat([...partial, view.subarray(i, nl)]) : view;
          const a = partialLen ? 0 : i;
          const b = partialLen ? line.length : nl;
          if (b > a && candidate(line, a, b)) {
            e.stats.parsed += 1;
            let d = null;
            try { d = JSON.parse(line.toString('utf8', a, b)); } catch { d = null; }
            if (d && typeof d === 'object') apply(e.st, d, lineStart, add, take);
          }
        }
        skipping = false;
        partial = [];
        partialLen = 0;
        lineStart = pos + nl + 1;
        i = nl + 1;
      }
      pos += n;
      e.end = lineStart;
      await new Promise((r) => setImmediate(r));
    }
  } finally {
    await fh.close().catch(() => { });
  }
}

function result(e) {
  const kept = e.list.length > MAX_ENTRIES ? e.list.slice(-MAX_ENTRIES) : e.list;
  return {
    messages: kept.map(({ at, ts, text }) => ({ at, ts, text })),
    size: e.end,
    dropped: e.total - kept.length,
  };
}

/**
 * The person's messages in the transcript at `path`: `{ messages: [{ at, ts,
 * text }], size, dropped }`. `size` is the byte the index reaches (the end of the
 * last whole record); `dropped` how many older messages the cap left out.
 * Callers at once share one scan.
 */
async function personIndex(path) {
  const held = cache.get(path);
  if (held && held.building) return held.building;
  const stat = await fs.promises.stat(path);
  // A caller that came while this one stat'ed may be scanning already: share its scan.
  const now = cache.get(path);
  if (now && now.building) return now.building;
  let e = now;
  if (!e || e.dev !== stat.dev || e.ino !== stat.ino || stat.size < e.end) e = fresh(stat);
  cache.delete(path);
  cache.set(path, e);
  for (const [k, v] of cache) {
    if (cache.size <= MAX_FILES) break;
    if (!v.building && k !== path) cache.delete(k);
  }
  if (stat.size === e.end) return result(e);
  e.building = (async () => {
    try { await scan(e, path, stat.size); } finally { e.building = null; }
    return result(e);
  })();
  return e.building;
}

/** What the last scan of `path` cost, for tests: scans so far, bytes read and records parsed by the last. */
function personIndexStats(path) {
  const e = cache.get(path);
  return e ? { ...e.stats } : null;
}

module.exports = { personIndex, personIndexStats, preview, PREVIEW_CHARS, MAX_ENTRIES, MAX_FILES };
