'use strict';
// The shape of a session, read off its transcript: what it has spent, how fast,
// and a map of what it actually did.
//
// This is the OTHER way to read a transcript. lib/transcript.js tails it for a
// conversation — the last few hundred events, newest first, because that is what
// a phone renders. Nothing there can answer "how many tokens has this session
// spent" or "which turn spawned that agent", because those questions are about
// the WHOLE file and the tail is deliberately not the whole file. So this walks
// forward from byte zero, keeps a running summary, and remembers where it
// stopped: the second call parses only what was appended since the first.
//
// ⚠ readTranscript's tail-only behaviour is load-bearing for the phone and is not
// touched here. The two share an idiom (a byte window, JSON.parse per line, a
// partial trailing line left for next time) and nothing else.
//
// WHAT THE FILE ACTUALLY CONTAINS (measured 2026-08-27 across three real
// transcripts on this host — 832KB / 15.5MB / 33.8MB, 4,942 assistant records):
//
//   • Records that share a `requestId` describe ONE API call and every one of
//     them carries an IDENTICAL `message.usage`. 1,378 multi-record requestIds,
//     1,378 with identical usage, zero differing. Summing per RECORD overcounted
//     cache reads by 2.4-2.7x (1,017,507,823 vs 530,134,922 on the 33.8MB file).
//     So usage is counted ONCE PER DISTINCT requestId.
//   • `usage.iterations[]` is a BREAKDOWN of that same call, not extra spend:
//     the sum of its output_tokens equalled the top-level output_tokens on
//     4,940 of 4,940 records carrying it. Adding it would double-count, so the
//     top-level numbers are used and iterations is read only for the count.
//   • `system/turn_duration.durationMs` is NOT this turn's duration. Observed:
//     30,942,368 ms (8.6h) and 69,980,631 ms (19.4h) on a session whose turns
//     were minutes long, both resolving back to the session's FIRST prompt. It
//     is used here as a boundary MARKER only; every duration on the wire is
//     computed from record timestamps, which cannot disagree with themselves.
//   • `<synthetic>` appears as a model id on records the CLI generates itself.
//     It is not a model anybody chose, so it is kept out of `models`.
//   • `usage.cache_creation` is a NESTED breakdown of the flat
//     `cache_creation_input_tokens` by TTL — {ephemeral_5m_input_tokens,
//     ephemeral_1h_input_tokens} — and the two halves summed to the flat total
//     on every record measured. It is read for pricing (the two TTLs bill at
//     1.25x and 2x input), but the FLAT number stays the source of truth: what
//     the halves do not account for is carried as `unsplit` rather than assigned
//     to a TTL nobody reported.

const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const {
  listAgentFiles, journalIndexCached, agentTaskCached, agentMetaCached, isRequestLine, nextTurn, ACTIVE_S,
  journalIndexCachedAsync, agentTaskCachedAsync, agentMetaRecordAsync, forgetAgentTask,
} = require('./agents');
const { priceTokens, bucketKey, ofPrompt } = require('./pricing');
const { unwrapPasted } = require('./pasted');
const { picture } = require('./daypicture');
const { agentSnapshot, resetAgentDirs, RECHECK_MS: AGENT_RECHECK_MS } = require('./agentdir');
const keptMaps = require('./keptmaps');
const { stamp, newsOf } = require('./mapnews');

/** Bytes read per pass. Bounded so a 32MB transcript never lands in RAM whole. */
const CHUNK = 4 * 1024 * 1024;
const MB = 1024 * 1024;

/** A knob for tests, from the environment: `dflt` unless a number of at least `lo` is set (held to `hi`). */
function knob(name, dflt, lo, hi) {
  const v = Number(process.env[name]);
  return Number.isFinite(v) && v >= lo ? Math.min(v, hi) : dflt;
}

/**
 * Sessions kept warm, at the least.
 *
 * Was 8 — a phone and a desktop watching two sessions each, plus slack. A
 * PROJECT is up to twelve sessions summed on a five-second poll, and against an
 * eight-entry LRU that evicted every member on every tick AND the two sessions
 * the desktop was watching alongside them: each miss is a walk from byte zero of
 * a file that can be tens of megabytes. Twenty-four holds a full cluster plus
 * the clients' own sessions. Each entry is a parsed spine, tens of KB.
 *
 * The size is half the fix; the other half is that a project dashboard does not
 * ASK for a member whose transcript has not grown (`rollupMembers`).
 *
 * ⚠ AND MORE THAN 24 WHEN THEY ARE LIGHT (2026-12-09). Counted, the cache let a
 * member with 3,149 agent transcripts (6.0 GB) and a 1.5 GB parent go as soon as
 * 24 other sessions had been asked about — and a dashboard asks only for members
 * that grew, so an idle big member is the least recent one — and its next ask
 * was a walk of 7.5 GB from byte zero. What an entry holds is a key per request,
 * a node per turn and a summary per agent file (weightOf), not the bytes walked;
 * so past CACHE_MAX the cache keeps entries while their weights stay under
 * CACHE_BYTES, and only then lets the least recent go. Never fewer than 24.
 */
const CACHE_MAX = 24;
const CACHE_BYTES = knob('HUGINN_APPD_GRAPH_CACHE_BYTES', 256 * MB, 1, 4096 * MB);
/**
 * weightOf's estimates: an entry, a kept key (a request id, a file path), a spine
 * node, an agent's summary. MEASURED (2026-12-09, the heap an entry frees after a
 * full gc, by shape): an entry about 4.6 KB, a node 0.8-1.25 KB (its label and
 * its detail of up to 400 characters, since clip copies), a request id 64 bytes,
 * an agent's summary about 720 bytes. Set so the real heap is within about a
 * fifth of the estimate either way: 0.87-1.21x over six shapes, a node-heavy one
 * at the top. They were a third of a node and three times an entry, and the
 * cache held about 1.9x its bound.
 */
const ENTRY_BYTES = 4 * 1024;
const KEY_BYTES = 80;
const NODE_BYTES = 1024;
const AGENT_BYTES = 640;
/** What the numbers of a map's revisions hold, per node and per agent (lib/mapnews.js). */
const REV_NODE_BYTES = 80;
const REV_AGENT_BYTES = 130;

/** Longest label that travels; the client ellipsizes, it does not need the rest. */
const LABEL_MAX = 80;
const USER_LABEL_MAX = 120;
const DETAIL_MAX = 400;

/** Tool names whose input names a file this session changed. */
const EDIT_TOOLS = new Set(['Edit', 'Write', 'NotebookEdit', 'MultiEdit']);

/** The rate windows, in seconds. */
const RATE_10M = 600;
const RATE_60M = 3600;

function clip(s, n) {
  const t = String(s == null ? '' : s).replace(/\s+/g, ' ').trim();
  return own(t.length > n ? `${t.slice(0, n - 1)}…` : t);
}

/**
 * `s` as a string of its own.
 *
 * ⚠ A SLICE IS A VIEW (2026-12-09). V8 keeps a slice of a long string as a
 * pointer into it, so a node's 80-character label held the whole message it was
 * cut from: measured, a node of a 4 KB message held 5.5 KB, and a pasted log
 * would have held all of itself in the graph cache. Copied, a node holds at most
 * its label and detail, which is what the cache's weight counts (weightOf).
 * JSON's round trip keeps every code unit, a lone surrogate included.
 */
function own(s) {
  return typeof s === 'string' && s.length > 12 ? JSON.parse(JSON.stringify(s)) : s;
}

function tsOf(d) {
  if (!d || !d.timestamp) return null;
  const n = Date.parse(d.timestamp);
  return Number.isFinite(n) ? Math.floor(n / 1000) : null;
}

function zeroTokens() {
  return { input: 0, output: 0, cacheRead: 0, cacheCreation: 0 };
}

function addTokens(into, from) {
  into.input += from.input; into.output += from.output;
  into.cacheRead += from.cacheRead; into.cacheCreation += from.cacheCreation;
  return into;
}

// ------------------------------------------------------------ per-model spend
//
// A parallel accumulation to `tokens`, kept per MODEL because that is the only
// unit a price applies to: the same session can run opus for the work and haiku
// for a subagent, and one blended figure over both is not a number about
// anything. Deliberately NOT folded into zeroTokens(): that shape is on the wire
// under every node and every agent, and widening it would change the client's
// contract for a field only the pricing pass reads.

function zeroModelTokens() {
  return {
    input: 0,
    output: 0,
    cacheRead: 0,
    cacheCreation5m: 0,
    cacheCreation1h: 0,
    cacheCreationUnsplit: 0,
  };
}

/**
 * One counted call's cache-creation tokens, split by TTL.
 *
 * The flat `cache_creation_input_tokens` is the total that has always been
 * there; the nested `cache_creation` object is the breakdown. So the flat number
 * decides how much was written and the split only decides how it is priced —
 * anything the two named halves do not cover comes back as `unsplit`, which
 * lib/pricing.js charges at the cheaper of the two rates rather than picking a
 * TTL the record never claimed.
 */
function creationSplit(d, cacheCreation) {
  const cc = d && d.message && d.message.usage && d.message.usage.cache_creation;
  const c5m = (cc && cc.ephemeral_5m_input_tokens) || 0;
  const c1h = (cc && cc.ephemeral_1h_input_tokens) || 0;
  const named = c5m + c1h;
  return { c5m, c1h, unsplit: named >= cacheCreation ? 0 : cacheCreation - named };
}

/**
 * Adds one counted call to the per-model accumulation.
 *
 * A record with no model at all is filed under 'unknown' rather than dropped —
 * it lands in the estimate's `unpricedTokens`, which is the honest place for
 * spend nobody can attribute.
 *
 * ⚠ THE RECORD'S OWN TIMESTAMP IS PART OF THE BUCKET. A list price is a fact
 * about a moment, and lib/pricing.js owns every judgment about which one was in
 * force — this passes `ts` and asks for a key back. Dropping it here does not
 * break anything visibly: the pricer falls back to the cheaper of the candidate
 * rates, so the estimate stays renderable and quietly understates any model that
 * has ever changed price.
 */
function addModelUsage(byModel, model, ts, tok, split) {
  const key = bucketKey(ofPrompt(model || 'unknown', tok.input + tok.cacheRead + tok.cacheCreation), ts);
  let m = byModel.get(key);
  if (!m) { m = zeroModelTokens(); byModel.set(key, m); }
  m.input += tok.input;
  m.output += tok.output;
  m.cacheRead += tok.cacheRead;
  m.cacheCreation5m += split.c5m;
  m.cacheCreation1h += split.c1h;
  m.cacheCreationUnsplit += split.unsplit;
  return m;
}

/**
 * Merges per-model accumulations into the plain object lib/pricing.js prices.
 *
 * ⚠ ALWAYS INTO A FRESH OBJECT. The session's own accumulation is cached across
 * polls; folding the agents' totals into it in place would add them again on
 * every five-second poll, and the estimate would climb on a session that had
 * stopped running — the same trap the spine nodes' `agents` array is assigned
 * rather than appended for.
 */
function mergeByModel(...maps) {
  const out = {};
  for (const map of maps) {
    for (const [model, t] of map) {
      const into = out[model] || (out[model] = zeroModelTokens());
      for (const k of Object.keys(into)) into[k] += t[k] || 0;
    }
  }
  return out;
}

/**
 * Reads whole lines appended since `from`, in bounded chunks.
 *
 * Returns where to resume, which is the byte after the LAST COMPLETE LINE — a
 * half-written record at the live end of the file is left for the next call
 * rather than parsed as garbage and skipped forever.
 *
 * The carry between chunks is a Buffer, not a string: a record boundary and a
 * UTF-8 character boundary are different things, and slicing a chunk into a
 * string first turns a multi-byte character straddling the seam into two
 * replacement characters inside a JSON string.
 *
 * ⚠ WITH A `clock`, REQUEST RECORDS ARE NOT DECODED. Since mid-October the CLI
 * writes the whole API request into the transcript before every call — 40-150
 * KB a line, 63-70% of a long session's bytes and 85-90% of an agent's
 * (measured on this host, 2026-10-20). Neither consumer does anything with one
 * but move its clock (`firstTs`/`lastTs`, from the record's timestamp), so a
 * line that BEGINS `{"type":"api-request` — the CLI writes `type` first — is
 * stepped over by its bytes, and its timestamp is read back only if it turns
 * out to matter: when nothing after it in this walk moves the clock (it is the
 * last word), or when the clock has no first reading yet. That is exactly when
 * the old per-line walk let it change anything, so `clock` ends as it would have
 * and `onLine` sees every other record, in order, as before. `clock` is the
 * object the consumer keeps those two fields on. Without one, the walk is the
 * old one, line for line.
 */
function walkLines(file, from, to, onLine, clock = null) {
  if (to <= from) return from;
  let fd;
  try { fd = fs.openSync(file, 'r'); } catch { return from; }
  try {
    return walkSource({ read: (b, off, len, at) => fs.readSync(fd, b, off, len, at) }, from, to, onLine, clock);
  } finally { try { fs.closeSync(fd); } catch { } }
}

/**
 * walkLines with the bytes [from, to) read on libuv's pool first (P10b: the budget reads walk
 * member transcripts every minute), a CHUNK per read as walkLines reads them, then walked by the
 * same walk over those bytes (walkSource over memSource), so the cursor it returns, the clock
 * and every onLine are walkLines'. A read that comes up short is the end, as it is there; a file
 * that cannot be opened is `from`. A read that fails (a bad sector partway) fails the walk where
 * walkLines' failed: the lines of the chunks read before it are handed on first, then the error
 * is thrown at that chunk, as walkLines' readSync threw there, and the caller takes back what the
 * failed step handed on. Not stepOffLoop/readWholeLines: those cut a step at its last newline and
 * widen a STEP at a time, and a caller that steps and widens by itself (lib/projectbudget.js)
 * must see the same cursors and byte counts it saw before.
 */
async function walkLinesAsync(file, from, to, onLine, clock = null) {
  if (to <= from) return from;
  let fh;
  try { fh = await fs.promises.open(file, 'r'); } catch { return from; }
  let buf;
  let got = 0;
  let failure = null;
  try {
    buf = Buffer.allocUnsafe(to - from);
    while (got < buf.length) {
      let n;
      try {
        ({ bytesRead: n } = await fh.read(buf, got, Math.min(CHUNK, buf.length - got), from + got));
      } catch (err) { failure = err; break; }
      if (n <= 0) break;
      got += n;
    }
  } finally { await fh.close().catch(() => { }); }
  const mem = memSource(buf.subarray(0, got), from);
  if (!failure) return walkSource(mem, from, from + got, onLine, clock);
  // Without `view` the walk asks a CHUNK at a time, as it asks the file, and meets the failure
  // at the chunk the file's read failed at, after handing on the lines below it.
  const end = from + got;
  const failing = { read: (b, off, len, pos) => { if (pos >= end) throw failure; return mem.read(b, off, len, pos); } };
  return walkSource(failing, from, to, onLine, clock);
}

/**
 * walkLines over any byte source `{read(buf, off, len, pos) -> n}`: the file
 * itself (sync), or bytes already read off the loop (memSource). The same walk
 * either way, so the two can never compute different things. A source with
 * `view(pos, len)` (memSource) is walked in place, as one chunk: no copy per
 * CHUNK, and no carry grown a CHUNK at a time to the length of a long line.
 */
function walkSource(src, from, to, onLine, clock = null) {
  if (to <= from) return from;
  const fd = src;
  let pos = from;
  let carry = Buffer.alloc(0);
  // Request lines met since the last record that moved the clock, as file
  // ranges: whether their timestamps matter is known only later.
  let pending = [];
  try {
    while (pos < to) {
      let buf;
      let n;
      if (fd.view) { buf = fd.view(pos, to - pos); n = buf.length; } else {
        const want = Math.min(CHUNK, to - pos);
        buf = Buffer.allocUnsafe(want);
        n = fd.read(buf, 0, want, pos);
      }
      if (n <= 0) break;
      const base = pos - carry.length;               // where chunk[0] sits in the file
      pos += n;
      const chunk = carry.length ? Buffer.concat([carry, buf.subarray(0, n)]) : buf.subarray(0, n);
      const lastNl = chunk.lastIndexOf(0x0a);
      if (lastNl === -1) { carry = chunk; continue; }
      if (!clock) {
        const text = chunk.toString('utf8', 0, lastNl + 1);
        for (const line of text.split('\n')) {
          if (!line) continue;
          let d;
          try { d = JSON.parse(line); } catch { continue; }
          onLine(d);
        }
      } else {
        for (let at = 0; at <= lastNl;) {
          const end = chunk.indexOf(0x0a, at);
          if (end > at) {
            if (isRequestLine(chunk, at, end)) pending.push([base + at, base + end]);
            else {
              let d;
              let ok = true;
              try { d = JSON.parse(chunk.toString('utf8', at, end)); } catch { ok = false; }
              if (ok) {
                if (pending.length && tsOf(d)) { settleFirst(fd, pending, clock); pending = []; }
                onLine(d);
              }
            }
          }
          at = end + 1;
        }
      }
      carry = Buffer.from(chunk.subarray(lastNl + 1));
    }
    // A clock with `settle: false` (the budget's ledger) wants the request
    // lines stepped over and nothing else: their timestamps are never read back.
    if (pending.length && clock.settle !== false) settleLast(fd, pending, clock);
  } finally { /* the source's owner closes it */ }
  return pos - carry.length;
}

/** What a stepped-over request line would have done to the clock: its timestamp. */
function requestTs(fd, [start, end]) {
  const buf = Buffer.allocUnsafe(end - start);
  let d;
  try { d = JSON.parse(buf.toString('utf8', 0, fd.read(buf, 0, buf.length, start))); } catch { return null; }
  return tsOf(d);
}

/**
 * A record that moves the clock is next. The request lines before it matter
 * only if the clock has no first reading: then the earliest of them with a
 * timestamp is that reading. Its `lastTs` is about to be overwritten either way.
 */
function settleFirst(fd, pending, clock) {
  if (clock.firstTs) return;
  for (const r of pending) {
    const ts = requestTs(fd, r);
    if (ts) { clock.firstTs = ts; clock.lastTs = ts; return; }
  }
}

/** The walk ended on request lines: the newest of them with a timestamp is the last word. */
function settleLast(fd, pending, clock) {
  settleFirst(fd, pending, clock);
  for (let i = pending.length - 1; i >= 0; i--) {
    const ts = requestTs(fd, pending[i]);
    if (ts) { clock.lastTs = ts; return; }
  }
}

// ------------------------------------------------------------------ usage

/**
 * One API call's usage, or null when this record repeats a call already counted.
 *
 * The dedupe set is the whole trick: see the requestId finding at the top.
 * Records without a requestId (rare, and none were seen in the three files
 * measured) fall back to their own uuid, which counts them once each rather
 * than collapsing them all into one.
 */
function usageOnce(d, seen) {
  const u = d && d.message && d.message.usage;
  if (!u || typeof u !== 'object') return null;
  const key = d.requestId || (d.uuid ? `u:${d.uuid}` : null);
  if (key) {
    if (seen.has(key)) return null;
    seen.add(key);
  }
  return {
    input: u.input_tokens || 0,
    output: u.output_tokens || 0,
    cacheRead: u.cache_read_input_tokens || 0,
    cacheCreation: u.cache_creation_input_tokens || 0,
  };
}

// ------------------------------------------------------------- spine state

function newTurn(ts) {
  return {
    startTs: ts,
    lastTs: ts,
    lastToolTs: null,
    toolCalls: 0,
    errors: 0,
    tools: new Map(),
    files: new Set(),
    firstText: null,
    tailText: null,
    tokensAction: zeroTokens(),
    tokensTail: zeroTokens(),
    models: new Set(),
  };
}

function newState(sessionId) {
  return {
    sessionId,
    parsedBytes: 0,
    nodes: [],
    turn: null,
    seenRequests: new Set(),
    // SendMessage tool_use ids already counted in `totals.messagesOut`.
    sentMessages: new Set(),
    totals: {
      turns: 0,
      userMessages: 0,
      toolCalls: 0,
      errors: 0,
      tokens: zeroTokens(),
      compactions: 0,
      droppedTokens: 0,
      // Distinct API calls (the same dedupe as `tokens`), the context they carried,
      // and the messages this session exchanged with other sessions: one
      // `<cross-session-message>` enqueue per message received, one SendMessage
      // call per message sent. What a project's dashboard divides by.
      requests: 0,
      contextTokens: 0,
      messagesIn: 0,
      messagesOut: 0,
    },
    files: new Set(),
    models: new Set(),
    efforts: new Set(),
    // model id -> zeroModelTokens(), for the cost estimate. Same dedup as
    // `totals.tokens` — it is filled from the same `usageOnce` result.
    tokensByModel: new Map(),
    // tool_use id -> the spine node that issued it, for the agent join.
    spawns: new Map(),
    // tool_use id -> {ts, isError}, for the agent merge point.
    merges: new Map(),
    // workflow run id -> {nodeId, ts}, joined through the Workflow tool_result.
    workflows: new Map(),
    // {ts, written, all} per API call, pruned to the trailing rate window.
    samples: [],
    // {id, from, to} per question of Claude's to the person; `to` null: still open.
    asks: [],
    // [from, to] when it was cut off in the middle of a turn (stoodStill); `silent` is
    // what may turn out to be one, and `calls` are the tool calls without a result.
    off: [],
    silent: [],
    calls: new Set(),
    wrote: null,                               // when the last record was written, by a clock that may have been set back
    older: null,                               // the last record's time, when that is older than the one before it
    ends: [],                                  // [place of a block, until when its turn went on after it] (lastedLonger)
    resets: [],                                // {n, ts}: that clock was set back to `ts` when there were `n` blocks
    firstTs: null,
    lastTs: null,
  };
}

/** The tokens a rate is about: what this session WROTE, not what it re-read. */
function written(t) { return t.input + t.output + t.cacheCreation; }
function allOf(t) { return t.input + t.output + t.cacheCreation + t.cacheRead; }

function pushSample(s, ts, tok) {
  if (!ts) return;
  s.samples.push({ ts, written: written(tok), all: allOf(tok) });
  // Bounded by the widest window the rate ever asks for, so a 33MB transcript
  // holds a handful of samples rather than one per API call.
  const cut = ts - RATE_60M;
  if (s.samples.length > 512 && s.samples[0].ts < cut) {
    s.samples = s.samples.filter((x) => x.ts >= cut);
  }
}

/**
 * A synthesized label for a turn that produced no prose at all — which is most
 * of a long auto-mode run, where the model works for twenty minutes without
 * addressing anybody.
 */
function synthLabel(turn) {
  const parts = [`${turn.toolCalls} tool call${turn.toolCalls === 1 ? '' : 's'}`];
  if (turn.files.size) parts.push(`edited ${turn.files.size} file${turn.files.size === 1 ? '' : 's'}`);
  else {
    const top = [...turn.tools.entries()].sort((a, b) => b[1] - a[1])[0];
    if (top) parts.push(`mostly ${top[0]}`);
  }
  return parts.join(' · ');
}

function toolHistogram(turn) {
  return [...turn.tools.entries()].sort((a, b) => b[1] - a[1]).slice(0, 8)
    .map(([name, count]) => ({ name, count }));
}

/**
 * Closes the open turn into its spine nodes WITHOUT mutating state, so the same
 * function serves both the real close and the preview of a turn still running.
 *
 * The split is where the last tool call sits: everything up to it is the work
 * (an `action` block), and prose after it is the model turning back to the
 * person (a `response` block). A turn that only ever spoke is a response alone.
 */
function turnNodes(turn, baseIndex) {
  if (!turn) return [];
  const out = [];
  const idAt = (i) => `n${baseIndex + i}`;
  if (turn.toolCalls > 0) {
    const endTs = turn.lastToolTs || turn.lastTs;
    out.push({
      id: idAt(out.length),
      kind: 'action',
      ts: turn.startTs,
      endTs,
      durMs: turn.startTs && endTs ? Math.max(0, (endTs - turn.startTs) * 1000) : 0,
      label: turn.firstText ? clip(turn.firstText, LABEL_MAX) : synthLabel(turn),
      detail: toolHistogram(turn).map((t) => `${t.name}×${t.count}`).join(' · ') || null,
      tokens: turn.tokensAction,
      toolCalls: turn.toolCalls,
      tools: toolHistogram(turn),
      files: turn.files.size,
      errors: turn.errors,
      agents: [],
      models: [...turn.models],
    });
  }
  if (turn.tailText) {
    const startTs = turn.toolCalls > 0 ? (turn.lastToolTs || turn.startTs) : turn.startTs;
    out.push({
      id: idAt(out.length),
      kind: 'response',
      ts: startTs,
      endTs: turn.lastTs,
      durMs: startTs && turn.lastTs ? Math.max(0, (turn.lastTs - startTs) * 1000) : 0,
      label: clip(turn.tailText, LABEL_MAX),
      detail: clip(turn.tailText, DETAIL_MAX) || null,
      tokens: turn.tokensTail,
      toolCalls: 0,
      tools: [],
      files: 0,
      errors: 0,
      agents: [],
      models: [...turn.models],
    });
  }
  return out;
}

function closeTurn(s) {
  if (!s.turn) return;
  // ⚠ THE ONLY PLACE PER-TURN ERRORS BECOME A TOTAL, and it is why the roll-up
  // sits above the `made.length` check rather than inside it. Failures are
  // counted on the OPEN turn as tool_results arrive and the turn object is then
  // dropped, so `totals.errors` — which the overview card and the map header
  // both render — read zero for a session with a hundred failed tool calls. A
  // number that is always zero is worse than no number: it says the run went
  // fine.
  s.totals.errors += s.turn.errors;
  const made = turnNodes(s.turn, s.nodes.length);
  if (made.length) {
    s.ends.push(...lastedLonger(s.turn, s.nodes.length));
    for (const n of made) s.nodes.push(n);
    s.totals.turns++;
  }
  s.turn = null;
  s.calls.clear();
  s.silent = [];
}

/**
 * [[place of its block, until when]] for a turn that went on after its last tool was called and
 * has no last word: a tool that was stopped after hours, or runs. Its block ends with the call.
 */
function lastedLonger(turn, place) {
  const more = turn && turn.toolCalls > 0 && !turn.tailText && turn.lastTs - (turn.lastToolTs || turn.lastTs) > SKEW_S;
  return more ? [[place, turn.lastTs]] : [];
}

function ensureTurn(s, ts) {
  if (!s.turn) s.turn = newTurn(ts);
  return s.turn;
}

/** The tools that stand still until the person has answered. */
const ASKING = new Set(['AskUserQuestion', 'ExitPlanMode']);

/** The question [id] is answered; without one, whatever was still open is over, by a message (its session was ended over it). */
function answered(s, ts, id = null) {
  for (const q of s.asks) if (q.to === null && (id === null || q.id === id)) q.to = Math.max(q.from, ts || 0);
}

/** Nothing written for longer than this, in the middle of a turn, is looked at. */
const SILENT_S = 900;
/** Two records may be so much out of order, and no clock was set back. */
const SKEW_S = 120;
const RESETS_MAX = 50;

/** Moves the session's clock to [ts], the time of a new record. */
function clock(s, ts) {
  const back = s.wrote !== null && ts < s.wrote - SKEW_S;
  // The summary after a compaction has the time of what it sums up: one that is older, and the next is not.
  if (back && s.older === null) { s.older = ts; return; }
  if (back) {
    // It ran ahead, and what was noted by it was not in the time that is coming now.
    const set = Math.min(s.older, ts);
    s.asks = s.asks.filter((q) => q.from <= set).map((q) => (q.to > set ? { ...q, to: set } : q));
    s.off = s.off.filter(([, to]) => to <= set);
    s.silent = [];
    s.resets = [...s.resets.slice(1 - RESETS_MAX), { n: s.nodes.length, ts: set }];
  } else if (s.turn && s.wrote !== null && ts - s.wrote > SILENT_S) s.silent.push([s.wrote, ts]);
  s.older = null;
  s.wrote = ts;
}

/**
 * What came after a silence in a turn tells what it was. A result or an answer: a tool that
 * ran for hours, a long thought. A message, while nothing had answered yet: Claude was not
 * there (the server was switched off over it). [cut] is whether that is so.
 */
function stoodStill(s, cut) {
  if (cut) { s.off.push(...s.silent); s.calls.clear(); }
  s.silent = [];
}

/**
 * A `user` record that a PERSON produced.
 *
 * Everything else wearing the user role — tool results, the injected skill and
 * reminder blocks (`isMeta`), Claude Code's own notifications, and the pane's
 * bash mode — is machinery. Counting those as messages made a session that had
 * been given one instruction look like a conversation of fourteen hundred.
 */
const MACHINE_USER = /^\s*(<(task-notification|system-reminder|command-name|command-message|command-args|local-command|bash-input|bash-stdout|bash-stderr)|\[SYSTEM NOTIFICATION|\[Image: original \d+x\d+|\[Your previous response|Caveat: The messages below)/;

function userText(d) {
  const c = d && d.message && d.message.content;
  if (typeof c === 'string') return c;
  if (!Array.isArray(c)) return '';
  if (c.some((b) => b && b.type === 'tool_result')) return null;      // machinery
  return c.filter((b) => b && b.type === 'text').map((b) => b.text || '').join(' ');
}

function firstLine(s) {
  for (const l of String(s || '').split('\n')) if (l.trim()) return l.trim();
  return '';
}

// -------------------------------------------------------------- the walker

function consume(s, d) {
  const ts = tsOf(d);
  if (ts) {
    if (!s.firstTs) s.firstTs = ts;
    s.lastTs = ts;
    clock(s, ts);
  }

  // A message from another Claude session arrives through the queue first, as a
  // `<cross-session-message …>` element, whether it then starts a turn or is
  // absorbed into one — so the enqueue is counted, once per message.
  if (d.type === 'queue-operation') {
    if (d.operation === 'enqueue' && typeof d.content === 'string'
      && d.content.trimStart().startsWith('<cross-session-message')) s.totals.messagesIn++;
    return;
  }

  if (d.type === 'system') {
    if (d.subtype === 'compact_boundary') {
      closeTurn(s);
      const cm = d.compactMetadata || {};
      const dropped = cm.cumulativeDroppedTokens || Math.max(0, (cm.preTokens || 0) - (cm.postTokens || 0));
      s.totals.compactions++;
      s.totals.droppedTokens += dropped;
      s.nodes.push({
        id: `n${s.nodes.length}`,
        kind: 'compact',
        ts,
        endTs: ts,
        durMs: cm.durationMs || 0,
        label: cm.trigger === 'manual' ? 'Compacted (manual)' : 'Compacted',
        detail: `${(cm.preTokens || 0).toLocaleString('en-US')} → ${(cm.postTokens || 0).toLocaleString('en-US')} tokens`,
        tokens: zeroTokens(),
        toolCalls: 0,
        tools: [],
        files: 0,
        errors: 0,
        agents: [],
        models: [],
        pre: cm.preTokens ?? null,
        post: cm.postTokens ?? null,
        dropped,
      });
      return;
    }
    // A boundary marker, and only that — see the durationMs finding up top.
    if (d.subtype === 'turn_duration') closeTurn(s);
    return;
  }

  if (d.type === 'user') {
    const text = userText(d);
    if (text === null) {
      // A tool result. Its only contribution is whether the tool failed and how
      // far the turn's clock has run.
      const c = d.message && d.message.content;
      if (Array.isArray(c)) {
        for (const b of c) {
          if (!b || b.type !== 'tool_result' || !b.tool_use_id) continue;
          s.calls.delete(b.tool_use_id);
          // Inside a turn it rides the turn and reaches the totals at close.
          // OUTSIDE one it is counted straight into the totals: a result landing
          // after a compact boundary (or a `turn_duration` marker) closed the
          // turn it belonged to still describes a tool that failed, and the
          // alternative to counting it here is not counting it at all.
          if (b.is_error === true) { if (s.turn) s.turn.errors++; else s.totals.errors++; }
          if (s.asks.length) answered(s, ts, b.tool_use_id);
          if (!s.spawns.has(b.tool_use_id)) continue;
          s.merges.set(b.tool_use_id, { ts, isError: b.is_error === true });
          // The Workflow tool_result is the ONE place the parent names the run
          // directory its agents will write into, so it is the only honest join
          // between a workflow's transcripts and the turn that launched it.
          const sp = s.spawns.get(b.tool_use_id);
          if (sp.kind === 'workflow') {
            const body = typeof b.content === 'string' ? b.content
              : Array.isArray(b.content) ? b.content.map((x) => (x && x.text) || '').join(' ') : '';
            const run = /(wf_[A-Za-z0-9_-]+)/.exec(body);
            if (run) s.workflows.set(run[1], { nodeId: sp.nodeId, ts: sp.ts });
          }
        }
      }
      stoodStill(s, false);
      if (s.turn && ts) s.turn.lastTs = ts;
      return;
    }
    // The summary Claude Code writes after a compaction wears the user role and
    // no isMeta; the boundary above is already its node, and nobody said it.
    if (d.isMeta === true || d.isCompactSummary === true || MACHINE_USER.test(text) || !text.trim()) {
      stoodStill(s, true);
      if (s.turn && ts) s.turn.lastTs = ts;
      return;
    }
    // A turn that was over and was not marked so waited for this message.
    stoodStill(s, s.calls.size > 0);
    closeTurn(s);
    answered(s, ts);
    s.totals.userMessages++;
    s.nodes.push({
      id: `n${s.nodes.length}`,
      kind: 'user',
      ts,
      endTs: ts,
      durMs: 0,
      label: clip(firstLine(unwrapPasted(text)), USER_LABEL_MAX),
      detail: clip(unwrapPasted(text), DETAIL_MAX) || null,
      tokens: zeroTokens(),
      toolCalls: 0,
      tools: [],
      files: 0,
      errors: 0,
      agents: [],
      models: [],
    });
    s.turn = newTurn(ts);
    return;
  }

  if (d.type !== 'assistant') return;

  const turn = ensureTurn(s, ts);
  if (ts) turn.lastTs = ts;
  stoodStill(s, false);
  // Claude goes on only with the answer: a question it asked before is over, answered or not.
  const request = d.requestId || (d.message && d.message.id) || null;
  if (s.asks.some((q) => q.to === null && q.request !== request)) answered(s, ts);
  const model = d.message && d.message.model;
  if (model && model !== '<synthetic>') { s.models.add(model); turn.models.add(model); }
  if (d.effort) s.efforts.add(d.effort);

  const tok = usageOnce(d, s.seenRequests);
  if (tok) {
    // A request is an API call the tokens were counted for, off the same
    // deduped result. Claude Code's `<synthetic>` record (an API error, an
    // interrupted turn) carries a usage block of zeros: no call was billed,
    // and counting it would pull the context per request down.
    if (model !== '<synthetic>') {
      s.totals.requests++;
      s.totals.contextTokens += (tok.input || 0) + (tok.cacheRead || 0) + (tok.cacheCreation || 0);
    }
    addTokens(s.totals.tokens, tok);
    addTokens(turn.tokensTail, tok);
    // Off the SAME deduped result, so the priced tokens and the displayed
    // tokens can never be two different numbers about one API call.
    addModelUsage(s.tokensByModel, model, ts, tok, creationSplit(d, tok.cacheCreation));
    pushSample(s, ts, tok);
  }

  const content = d.message && d.message.content;
  if (!Array.isArray(content)) return;
  for (const b of content) {
    if (!b) continue;
    if (b.type === 'text' && b.text && b.text.trim()) {
      const line = firstLine(b.text);
      if (line) {
        if (!turn.firstText) turn.firstText = line;
        turn.tailText = turn.tailText ? `${turn.tailText} ${line}` : line;
      }
      continue;
    }
    if (b.type !== 'tool_use') continue;
    // Prose BEFORE a tool call is the intent of the work; prose after the LAST
    // one is the model addressing the reader. Only the second is a response, so
    // the tail resets every time work resumes.
    turn.tailText = null;
    addTokens(turn.tokensAction, turn.tokensTail);
    turn.tokensTail = zeroTokens();
    turn.toolCalls++;
    s.totals.toolCalls++;
    // One message per call, by its tool_use id: a record written twice is one message sent.
    if (b.name === 'SendMessage' && !(b.id && s.sentMessages.has(b.id))) {
      if (b.id) s.sentMessages.add(b.id);
      s.totals.messagesOut++;
    }
    turn.lastToolTs = ts;
    const name = b.name || 'tool';
    turn.tools.set(name, (turn.tools.get(name) || 0) + 1);
    const input = b.input || {};
    if (EDIT_TOOLS.has(name) && typeof input.file_path === 'string') {
      turn.files.add(input.file_path);
      s.files.add(input.file_path);
    }
    if (b.id && (name === 'Agent' || name === 'Task')) {
      // The node this belongs to is not built yet; its id is where the turn's
      // action block will land, which is knowable because nodes only append.
      s.spawns.set(b.id, {
        kind: 'agent',
        nodeId: `n${s.nodes.length}`,
        ts,
        description: typeof input.description === 'string' ? clip(input.description, 160) : null,
        agentType: typeof input.subagent_type === 'string' ? input.subagent_type : null,
      });
    }
    if (b.id && ts && ASKING.has(name)) s.asks.push({ id: b.id, request, from: ts, to: null });
    else if (b.id) s.calls.add(b.id);
    if (b.id && name === 'Workflow') {
      s.spawns.set(b.id, { kind: 'workflow', nodeId: `n${s.nodes.length}`, ts });
    }
  }
}

// --------------------------------------------------------------- the agents

/**
 * One agent transcript's cost, walked the same way and cached the same way.
 *
 * Agents are where a fan-out session actually spends: a parent that issued six
 * Agent calls has six transcripts roughly the size of its own. Re-reading all of
 * them on a five-second poll is the difference between this surface being free
 * and it being the most expensive thing the daemon does, so each file keeps its
 * own resume point and a poll costs only what was appended.
 */
function agentStats(cache, file, fileStat) {
  for (;;) {
    const st = agentEntry(cache, file, fileStat);
    // Only NOW is an unchanged file free (see agentEntry for what runs first).
    if (advanceSync(st, file, fileStat.size, agentLine(st))) return st;
    st.over = true;
  }
}

/**
 * One agent file's running summary, created on first sight, with its meta and
 * task brought up to date — the part of agentStats that happens whether or not
 * there is anything new to walk. A SMALLER file than was walked is a different
 * file, and starts again; so is one with another inode, which is a file put in
 * this one's place (a rename over it), whatever its size and mtime say. One that
 * was made smaller and has grown again since is found by the walk, which says so
 * with `over` (REWRITTEN).
 */
function agentEntry(cache, file, fileStat, look = true) {
  const size = fileStat.size;
  const hit = cache.get(file);
  const st = hit && !hit.over && hit.parsedBytes <= size && hit.ino === fileStat.ino ? hit : {
    parsedBytes: 0, seen: new Set(), tokens: zeroTokens(), byModel: new Map(), toolCalls: 0,
    firstTs: null, lastTs: null, spans: [], meta: null, metaOf: null, task: null, taskSure: false, ino: fileStat.ino,
  };
  if (st !== hit) cache.set(file, st);
  if (hit && st !== hit) forgetAgentTask(file);
  // The meta file and the task line live outside the append window — one is a
  // sibling, the other is the file's HEAD — so they are read beside the walk and
  // kept. Retried while empty rather than cached as empty: an agent directory is
  // created a moment before it is populated, and a null taken in that moment
  // would be the label for the rest of the run.
  //
  // ⚠ THE RETRY MUST SIT ABOVE THE EQUAL-SIZE EARLY RETURN, which is where it
  // did NOT sit. `.meta.json` is a SIBLING of the transcript and lands on its
  // own schedule, so the ordinary case is a first poll that reads an agent with
  // bytes already written and no meta yet — and every poll after that returned
  // on size alone without ever looking again. The retry the comment promises
  // could only ever run on a poll that also found new bytes, which for a
  // finished agent is never: it kept the null forever, and the branch was drawn
  // with no name and no parent for the rest of the session.
  //
  // Both are REMEMBERED per file version (lib/agents.js), so a retry is a stat,
  // not a read: an agent whose head yields no label (a first record with no
  // text, a garbled line) used to re-read up to a megabyte of head on every
  // poll, and a meta that never lands re-tried its read the same way.
  if (!look) return st;   // agentLooksAsync looks, off the loop
  if (!st.meta || !Object.keys(st.meta).length) st.meta = agentMetaCached(file) || {};
  if (!st.task) st.task = own(agentTaskCached(file, fileStat));
  // Cheap by construction: what runs above is a stat or two for agents still
  // missing a meta or a label, and nothing at all for the ones that have both —
  // which is all of them, a moment after they start.
  return st;
}

/**
 * agentEntry's looks for the async walk, once its steps are read: the meta and
 * the task head read on libuv's pool, every byte counted (countedFsp).
 *
 * ⚠ THE HEAD IS THE FIRST STEP'S (2026-12-09). The task head used to be read
 * before the steps, 64 KB at a time, and then the steps read the same bytes
 * again: a session of many small agents read about twice its size, and its
 * cold walk twice what its budget paid for. An agent walked from byte zero
 * keeps its first step's head (stepOffLoop), and the task is read from that,
 * by lib/agents' own reader, past it from the file.
 */
async function agentLooksAsync(st, file, fileStat) {
  const head = heads.get(st);
  if (head) heads.delete(st);
  if (!st.meta || !Object.keys(st.meta).length) {
    st.metaOf = await agentMetaRecordAsync(file, st.metaOf, countedFsp);
    st.meta = (st.metaOf && st.metaOf.value) || {};
  }
  if (!st.task || !st.taskSure) {
    st.task = own(await agentTaskCachedAsync(file, fileStat, head ? fspWithHead(file, head) : countedFsp));
    st.taskSure = st.parsedBytes > 0;      // of a first line that ended: until then it may turn out another
  }
}

/** The agent states whose walk is from byte zero, and the head each one's first step read. */
const wantHead = new WeakSet();
const heads = new WeakMap();
/** The most of a head kept: lib/agents reads a task head no further (TASK_MAX); past it reads from the file. */
const HEAD_KEEP = 1024 * 1024;

/** The first line of `mem` (at most HEAD_KEEP bytes of it), as bytes of its own. */
function headOf(mem) {
  const nl = mem.indexOf(0x0a);
  return Buffer.from(mem.subarray(0, Math.min(nl < 0 ? mem.length : nl + 1, HEAD_KEEP)));
}

/**
 * fs.promises for the reads beside the steps (an agent's task head and meta, a
 * run's journal), with every byte they read counted where the steps' are
 * (stepBytes): the cold walks' budget is the disk's.
 */
const countedFsp = {
  stat: (...a) => fs.promises.stat(...a),
  async readFile(...a) {
    const r = await fs.promises.readFile(...a);
    stepBytes += Buffer.byteLength(r);
    return r;
  },
  async open(...a) {
    const fh = await fs.promises.open(...a);
    return {
      async read(...b) { const r = await fh.read(...b); stepBytes += r.bytesRead; return r; },
      stat: (...b) => fh.stat(...b),
      close: () => fh.close(),
    };
  },
};

/** countedFsp, with the bytes of `file` below head.length read from `head`, which a step read already. */
function fspWithHead(file, head) {
  return {
    ...countedFsp,
    async open(p, ...rest) {
      if (String(p) !== file) return countedFsp.open(p, ...rest);
      let real = null;
      return {
        async read(buf, off, len, pos) {
          if (pos >= 0 && pos < head.length) {
            return { bytesRead: head.copy(buf, off, pos, Math.min(head.length, pos + len)), buffer: buf };
          }
          if (!real) real = await countedFsp.open(p, ...rest);
          return real.read(buf, off, len, pos);
        },
        async close() { if (real) await real.close(); },
      };
    },
  };
}

/** A helper that is silent for longer, and is then written to, was not at work meanwhile. */
const REST_S = 60;

/** What one agent record adds to its file's summary `st`. */
function agentLine(st) {
  return (d) => {
    const ts = tsOf(d);
    if (ts) {
      if (!st.firstTs) st.firstTs = ts;
      st.lastTs = ts;
      // A helper that was done and is written to again rested in between; one whose tool runs for an hour did not.
      // And what a clock that ran ahead said is let go when it is set back.
      while (st.spans.length && st.spans[st.spans.length - 1][0] > ts + SKEW_S) st.spans.pop();
      const span = st.spans[st.spans.length - 1];
      if (!span || (ts - span[1] > REST_S && d.type === 'user' && userText(d) !== null)) st.spans.push([ts, ts]);
      else span[1] = span[1] > ts + SKEW_S ? ts : Math.max(span[1], ts);
    }
    if (d.type !== 'assistant') return;
    const tok = usageOnce(d, st.seen);
    if (tok) {
      addTokens(st.tokens, tok);
      // An agent picks its own model — a haiku Explore under an opus parent is
      // the ordinary shape of a fan-out — so its spend is priced against the
      // model ITS records name, never the parent's. And against the rate in
      // force at ITS timestamps: an agent outlives the turn that spawned it, so
      // the spine's clock is not a stand-in for this file's.
      addModelUsage(st.byModel, d.message && d.message.model, ts, tok, creationSplit(d, tok.cacheCreation));
    }
    const c = d.message && d.message.content;
    if (Array.isArray(c)) for (const b of c) if (b && b.type === 'tool_use') st.toolCalls++;
  };
}

/**
 * Every agent this session spawned, joined to the spine.
 *
 * A DIRECT agent's `.meta.json` carries the parent's `Agent` tool_use id, so the
 * join is exact in both directions: the tool_use says where it branched, the
 * matching tool_result says where it came back. A WORKFLOW member's meta carries
 * no such id — it is `{agentType:"workflow-subagent", spawnDepth:1}` and nothing
 * else — so those hang off the workflow run, which is joined to its turn through
 * the run directory named in the Workflow tool_result.
 *
 * An agent with neither join is `orphan` rather than dropped: it ran, it cost
 * tokens, and a map that silently omits work is worse than one with a loose end.
 *
 * [pre] is the async walk's catch-up (walkAgentsAsync): the session's kept
 * listing (lib/agentdir.js) with each file's stat, every byte of which was walked
 * already, off the loop, and each run's journal read the same way. Given, no
 * file is stat'd or read here: the stat used to be the SECOND of every agent per
 * request, and the reads were the catch-up's, on the loop. [light] is the
 * header's pass: each agent is only its spend and its status, the two things the
 * totals read, decided by the same lines as the map's.
 */
function collectAgents(dir, state, nodes, agentCache, nowSec, pre = null, light = false) {
  const files = pre ? pre.files : listAgentFiles(dir);
  const agents = [];
  const runs = new Map();
  const agentModelMaps = [];
  const agentSpans = [];
  let agentBytes = 0;
  // Each run's journal, read once per call through the remembered index —
  // it used to be read twice per call (summaries, then settled), and it reaches
  // a megabyte on a real fan-out.
  const journals = new Map();
  for (const f of files) {
    let st = f.st;
    if (!st) { try { st = fs.statSync(f.file); } catch { continue; } }
    agentBytes += st.size;
    const id = path.basename(f.file).replace(/^agent-|\.jsonl$/g, '');
    const stats = pre ? agentCache.get(f.file) : agentStats(agentCache, f.file, st);
    agentModelMaps.push(stats.byModel);
    const meta = stats.meta || {};
    const mtime = Math.floor(st.mtimeMs / 1000);
    const spawn = meta.toolUseId ? state.spawns.get(meta.toolUseId) : null;
    const merge = meta.toolUseId ? state.merges.get(meta.toolUseId) : null;
    const wf = f.workflow ? state.workflows.get(f.workflow) : null;
    if (f.workflow && !journals.has(f.workflow)) {
      journals.set(f.workflow, pre ? pre.journals.get(f.workflow)
        : journalIndexCached(path.join(path.dirname(f.file), 'journal.jsonl')));
    }
    const journal = f.workflow ? journals.get(f.workflow) : null;
    // An agent leaves no completion marker in its OWN file (see lib/agents.js),
    // so finishing is something a third party has to say. A direct agent's
    // epitaph is the parent's tool_result; a workflow member's is a `result`
    // line in the run journal, which its parent never sees because the Workflow
    // tool returns the moment the run is launched. Neither, and still growing,
    // is running. Neither, and cold, is an agent that stopped without being
    // collected — which is worth a different word from "done".
    const done = merge || (journal && journal.settled.has(id));
    const status = merge && merge.isError ? 'failed'
      : done ? 'done'
        : nowSec - mtime <= ACTIVE_S ? 'running'
          : (spawn || wf) ? 'stalled' : 'orphan';
    for (const span of stats.spans) agentSpans.push(span);
    if (light) { agents.push({ tokens: stats.tokens, status }); continue; }
    const summary = journal ? journal.summaries.get(id) || null : null;
    const spawnTs = spawn ? spawn.ts : (wf ? wf.ts : stats.firstTs);
    if (f.workflow && !runs.has(f.workflow)) {
      runs.set(f.workflow, {
        id: f.workflow,
        nodeId: wf ? wf.nodeId : null,
        ts: wf ? wf.ts : stats.firstTs,
        members: 0,
      });
    }
    if (f.workflow) runs.get(f.workflow).members++;
    agents.push({
      id,
      agentType: meta.agentType || null,
      description: (spawn && spawn.description) || summary || stats.task || null,
      summary,
      spawnNodeId: spawn ? spawn.nodeId : (wf ? wf.nodeId : null),
      spawnTs,
      mergeNodeId: merge ? nodeAt(nodes, merge.ts) : null,
      mergeTs: merge ? merge.ts : null,
      status,
      tokens: stats.tokens,
      toolCalls: stats.toolCalls,
      durMs: stats.firstTs && stats.lastTs ? (stats.lastTs - stats.firstTs) * 1000 : 0,
      updatedAt: mtime,
      workflowId: f.workflow,
      depth: typeof meta.spawnDepth === 'number' ? meta.spawnDepth : 1,
    });
  }
  if (!light) agents.sort((a, b) => (a.spawnTs || 0) - (b.spawnTs || 0) || a.id.localeCompare(b.id));
  return { agents, workflows: [...runs.values()], agentBytes, agentModelMaps, agentSpans };
}

/**
 * The spine node a moment in time belongs to — where a returning agent rejoins.
 *
 * Over the FULL node list including the turn still in flight, which is the
 * common case: an agent that comes back during the turn that spawned it merges
 * into a block that has not been closed yet, and matching against the closed
 * nodes alone rejoined it to the user message above.
 */
function nodeAt(nodes, ts) {
  if (!ts) return null;
  let best = null;
  for (const n of nodes) {
    if (n.ts != null && n.ts <= ts) best = n.id; else break;
  }
  return best;
}

// ----------------------------------------------------------------- the wire

function rateOf(state, nowSec) {
  // Anchored on the last API CALL, not on the last record in the file. Measured
  // on a real transcript: its final record is an `attachment` written 108 minutes
  // after the last assistant record, so a window ending at the file's last
  // timestamp contained no spend at all and the screen reported a rate of zero
  // for a session that had been burning 40k/min while it worked. `activeRecently`
  // is the field that answers "is this rate current" — it is still measured
  // against the wall clock.
  const lastSample = state.samples.length ? state.samples[state.samples.length - 1].ts : 0;
  const last = lastSample || state.lastTs || 0;
  const win = (secs, field) => {
    if (!state.samples.length) return 0;
    const cut = last - secs;
    let sum = 0;
    for (const x of state.samples) if (x.ts >= cut) sum += x[field];
    const span = Math.max(60, Math.min(secs, last - (state.firstTs || last)));
    return Math.round((sum / span) * 60);
  };
  return {
    tokensPerMin10: win(RATE_10M, 'written'),
    tokensPerMin60: win(RATE_60M, 'written'),
    allTokensPerMin10: win(RATE_10M, 'all'),
    allTokensPerMin60: win(RATE_60M, 'all'),
    lastActivityTs: state.lastTs,
    activeRecently: !!(state.lastTs && nowSec - state.lastTs <= ACTIVE_S),
  };
}

/** A session with no agents directory: fresh each time, since the wire hands its arrays out. */
const noAgents = () => ({ agents: [], workflows: [], agentBytes: 0, agentModelMaps: [], agentSpans: [] });

/** When a session needed a person and its transcript does not say so (lib/needs.js): (session id) => [[from, to], …]. */
let needsOf = () => [];
function needsFrom(of) { needsOf = of; }

const pictureOf = (state, nodes, helpers, now) => picture({
  nodes, ends: new Map([...state.ends, ...lastedLonger(state.turn, state.nodes.length)]), asks: state.asks, needs: needsOf(state.sessionId), off: state.off, resets: state.resets, helpers, working: !!state.turn, now,
});

function buildWire(state, dir, agentCache, nowSec, size, pre = null) {
  const preview = turnNodes(state.turn, state.nodes.length);
  const nodes = preview.length ? state.nodes.concat(preview) : state.nodes;
  const { agents, workflows, agentBytes, agentModelMaps, agentSpans } = dir
    ? collectAgents(dir, state, nodes, agentCache, nowSec, pre)
    : noAgents();
  // The branches are read off the AGENTS, not built during the walk: which node
  // an agent hangs from is known only once its meta file has been matched to a
  // tool_use, which happens here. Assigned fresh rather than appended to — the
  // spine nodes are cached objects and would otherwise collect a duplicate set
  // of branches on every poll.
  const byNode = new Map();
  for (const a of agents) {
    if (!a.spawnNodeId) continue;
    if (!byNode.has(a.spawnNodeId)) byNode.set(a.spawnNodeId, []);
    byNode.get(a.spawnNodeId).push(a.id);
  }
  for (const n of nodes) n.agents = byNode.get(n.id) || [];
  return {
    v: 1,
    sessionId: state.sessionId,
    generatedAt: nowSec,
    totals: totalsOf(state, preview, agents, agentModelMaps),
    rate: rateOf(state, nowSec),
    picture: pictureOf(state, nodes, agentSpans, nowSec),
    nodes,
    agents,
    workflows,
    cursor: { size, agentBytes },
  };
}

/**
 * The overview: the wire without its map — what the header draws, and no more.
 *
 * It used to BE the wire with nodes, agents and workflows thrown away after
 * they were built: every agent's object, its merge point found by a scan of the
 * spine, the branches hung on every node. The totals come from the same
 * totalsOf over the same agents' spend and status, so the two cannot disagree.
 */
function buildHeader(state, dir, agentCache, nowSec, size, pre = null) {
  const preview = turnNodes(state.turn, state.nodes.length);
  const { agents, agentBytes, agentModelMaps, agentSpans } = dir
    ? collectAgents(dir, state, null, agentCache, nowSec, pre, true)
    : noAgents();
  return {
    v: 1,
    sessionId: state.sessionId,
    generatedAt: nowSec,
    totals: totalsOf(state, preview, agents, agentModelMaps),
    rate: rateOf(state, nowSec),
    picture: pictureOf(state, preview.length ? state.nodes.concat(preview) : state.nodes, agentSpans, nowSec),
    cursor: { size, agentBytes },
  };
}

/** The header's numbers, from the spine's state and each agent's spend and status. */
function totalsOf(state, preview, agents, agentModelMaps) {
  const agentTokens = zeroTokens();
  for (const a of agents) addTokens(agentTokens, a.tokens);
  // The estimate covers the WHOLE session — the parent's own calls and every
  // agent it spawned — because that is what a person means by "what did this
  // cost". `agentEstCostUsd` is the share of it that came from agent files, so a
  // fan-out can say how much of the bill it was.
  //
  // Null only when nothing carried usage at all. A session that ran entirely on
  // models this table has never seen still gets an object, with usd 0 and the
  // tokens counted in `unpricedTokens` — null there would drop the one fact
  // worth knowing, which is that there is spend nobody could price.
  const byModel = mergeByModel(state.tokensByModel, ...agentModelMaps);
  const estCost = Object.keys(byModel).length ? priceTokens(byModel) : null;
  // The turn still in flight is PREVIEWED, not closed, so its failures have not
  // reached state.totals yet — added here for exactly the reason `turns` is, and
  // so the header and the nodes under it never disagree while a turn is running.
  let previewErrors = 0;
  for (const n of preview) previewErrors += n.errors || 0;
  return {
    wallMs: state.firstTs && state.lastTs ? (state.lastTs - state.firstTs) * 1000 : 0,
    startedAt: state.firstTs,
    lastActivityTs: state.lastTs,
    turns: state.totals.turns + (preview.length ? 1 : 0),
    userMessages: state.totals.userMessages,
    toolCalls: state.totals.toolCalls,
    errors: state.totals.errors + previewErrors,
    tokens: { ...state.totals.tokens },
    agentCount: agents.length,
    agentTokens,
    estCost,
    agentEstCostUsd: estCost ? priceTokens(mergeByModel(...agentModelMaps)).usd : null,
    activeAgents: agents.filter((a) => a.status === 'running').length,
    compactions: state.totals.compactions,
    droppedTokens: state.totals.droppedTokens,
    requests: state.totals.requests,
    avgContext: state.totals.requests ? Math.round(state.totals.contextTokens / state.totals.requests) : 0,
    messagesIn: state.totals.messagesIn,
    messagesOut: state.totals.messagesOut,
    filesTouched: state.files.size,
    models: [...state.models],
    efforts: [...state.efforts],
  };
}

// ---------------------------------------------------------------- the cache

/** claudeSessionId -> {file, state, agentCache, weight}. Plain Map, LRU by insertion. */
const cache = new Map();
/** The weights of the entries in the cache, each as it was when last touched. */
let cacheBytes = 0;

function touch(key, value) {
  const old = cache.get(key);
  if (old) { cacheBytes -= old.weight || 0; cache.delete(key); }
  value.weight = weightOf(value);
  cacheBytes += value.weight;
  cache.set(key, value);
  while (cache.size > CACHE_MAX && cacheBytes > CACHE_BYTES) {
    const k = cache.keys().next().value;
    const gone = cache.get(k);
    cacheBytes -= gone.weight || 0;
    cache.delete(k);
    keepSoon(gone, { all: true });
  }
}

/**
 * What an entry holds, estimated from what grows with its session: the request
 * keys of the usage dedupe (the parent's and each agent's), the spine's nodes,
 * the paths it touched, and one running summary per agent file.
 */
function weightOf(entry) {
  const s = entry.state;
  let w = ENTRY_BYTES + (s.seenRequests.size + s.sentMessages.size + s.files.size) * KEY_BYTES + s.nodes.length * NODE_BYTES;
  for (const a of entry.agentCache.values()) w += AGENT_BYTES + a.seen.size * KEY_BYTES;
  if (entry.revs) w += entry.revs.nodes.length * REV_NODE_BYTES + entry.revs.agents.size * REV_AGENT_BYTES;
  return w;
}

/**
 * key -> {entry, n}: the entries walks are under way on, and how many walks. A
 * walk can outlast its entry's place in the cache (a cold one runs for minutes
 * while other sessions are asked about), and a caller that found no entry then
 * began a second walk from byte zero beside the first. It finds the entry here.
 */
const walking = new Map();

/** Notes a walk under way on `entry`; returns the function that notes its end. */
function walkOn(key, entry) {
  let w = walking.get(key);
  if (!w || w.entry !== entry) { w = { entry, n: 0 }; walking.set(key, w); }
  w.n += 1;
  return () => { w.n -= 1; if (w.n === 0 && walking.get(key) === w) walking.delete(key); };
}

/**
 * The graph for one session, parsing only what is new since last time.
 *
 * A transcript is append-only, so equal size means an unchanged answer and a
 * larger size means the tail is the only thing worth reading. But for the last
 * messages: Claude Code takes one back by shortening the file in place and writing
 * on. SHRUNK, or other bytes before the cursor than were walked (REWRITTEN), is
 * another file, and the only correct response is to forget all that was counted
 * of it.
 */
function sessionGraph(file, sessionId, { now = Date.now() } = {}) {
  return walkedSync(file, sessionId, now, false);
}

/** The whole walk on the loop, and its answer: the map, or with [header] the overview. */
function walkedSync(file, sessionId, now, header) {
  const st = statOf(file, sessionId);
  if (!st) return null;
  const key = sessionId || file;
  for (;;) {
    const entry = entryFor(key, file, sessionId, st);
    if (advanceSync(entry.state, file, st.size, (d) => consume(entry.state, d))) {
      return finishGraph(entry, key, file, sessionId, st.size, Math.floor(now / 1000), null, header);
    }
    entry.over = true;         // and once more, from the start: a walk from there finds nothing before it to be wrong
  }
}

/**
 * The transcript's stat, or null. One that is gone takes with it what was counted of
 * it, in memory and on disk: there are words of its messages in it.
 */
function statOf(file, sessionId) {
  try { return fs.statSync(file); } catch (e) {
    if (keptMaps.notThere(e)) forgetSession(file, sessionId);
    return null;
  }
}

function forgetSession(file, sessionId) {
  const key = sessionId || file;
  const was = inMemory(key);
  if (was && was.file === file) {
    was.over = true;
    if (cache.get(key) === was) { cacheBytes -= was.weight || 0; cache.delete(key); }
  }
  // Behind the writes: one of this session that is under way or waits is taken back.
  if (keeper && sessionId) { const store = keeper; keepChain = keepChain.then(() => store.forget(file, sessionId)); }
}

/** What the memory has of this session, good or not. */
const inMemory = (key) => cache.get(key) || (walking.get(key) || {}).entry || null;

/** The cached walk for this session, or null when the cache cannot be it: another file, one put in its place, a shorter one. */
function entryHeld(key, file, st) {
  const entry = inMemory(key);
  return entry && !entry.over && entry.file === file && entry.ino === st.ino && entry.state.parsedBytes <= st.size ? entry : null;
}

/** The cached walk for this session, or a fresh one: in the cache at once, or two who ask together would each begin one. */
function entryFor(key, file, sessionId, st) {
  const held = entryHeld(key, file, st);
  if (held) return held;
  const entry = takeOver(key, newEntry(file, sessionId, st.ino));
  touch(key, entry);
  return entry;
}

/**
 * `entry`, which takes the place of what the memory has of its session. The walks
 * still under way on that one begin again (`over`). The agents' files are counted
 * each for itself, with an inode, a length and a tail of its own, so what was
 * counted of them holds: gigabytes, where the transcript lost one message.
 */
function takeOver(key, entry) {
  const was = inMemory(key);
  if (was && was.file === entry.file) { was.over = true; entry.agentCache = was.agentCache; }
  return entry;
}

function newEntry(file, sessionId, ino) {
  return {
    file, ino, sessionId: sessionId || null, state: newState(sessionId || null), agentCache: new Map(),
    cold: null, wants: new Set(), wantedUntil: 0,   // whether its cold walk is still waited for (stillWanted)
    kept: null, keeping: false, keepAgain: false,   // what of it is on disk (keepSoon)
    revs: null,                                     // the revisions its map was sent in (lib/mapnews.js)
    over: false,                                    // its file is another one by now: no walk ends on it, nothing of it is kept
  };
}

/** entryFor, with what was kept on disk when the memory has nothing of this session (a restart). */
async function entryOf(key, file, sessionId, st) {
  if (keeper && !entryHeld(key, file, st)) await restored(key, file, sessionId, st);
  return entryFor(key, file, sessionId, st);
}

function agentsDirOf(file, sessionId) {
  return sessionId ? path.join(path.dirname(file), sessionId, 'subagents') : null;
}

/**
 * Walks whatever is left of the agents, then builds the wire, or with [header] only
 * the overview's part of it. With [pre] (the async walk's catch-up, walkAgentsAsync)
 * everything was walked already, off the loop, from the agents' kept listing, and
 * nothing here stats or reads a file; without it (walkedSync) every agent file is
 * stat'd and its rest walked here. With [news] the map comes with its revision, and
 * only what is new to whoever holds `news.since` (lib/mapnews.js).
 */
function finishGraph(entry, key, file, sessionId, size, nowSec, pre = null, header = false, news = null) {
  const wire = (header ? buildHeader : buildWire)(entry.state, agentsDirOf(file, sessionId), entry.agentCache, nowSec, size, pre);
  if (news) entry.revs = stamp(entry.revs, wire, entry.state.nodes.length);
  touch(key, entry);
  keepSoon(entry);
  return news ? newsOf(entry.revs, wire, news.since) : wire;
}

// ------------------------------------------------------------ without blocking
//
// A cold walk is the whole of a session: on the heaviest one measured, a 600
// MB parent and 840 MB of agents, about four seconds even with the request
// records stepped over — and appd has one thread, so a /graph, an /overview or
// a project dashboard that met a cold session (after a restart, or after the
// LRU let it go) held every other request for that long. The async walk is the
// SAME walk cut into bounded steps with a turn of the event loop between them.
// The cursors stay the source of truth: every step starts where the cursor IS,
// and moves it in the same synchronous stretch that parsed the bytes, so a
// second caller — sync or async — that walks the same file in between only
// shortens the remaining work, never doubles it.

/** What one step may parse before the loop gets its turn. */
const STEP = 2 * 1024 * 1024;

/**
 * Each cursor's last step (a walk's state, or one agent's): the one being read,
 * or what the last one came to. `from` is the cursor it was read at and `seq`
 * its place among every step begun; `error` its read's failure; `end`, when it
 * found no whole line, how far that holds (bytes [from, end) of the file it
 * stat'd, `ino` and `mtimeMs`), and -1 otherwise.
 */
const stepping = new WeakMap();

/** Steps begun so far, of every cursor: a walk notes the count when it comes to a cursor. */
let stepsBegun = 0;

/** Bytes the steps have read so far, of every walk: what a cold walk's budget counts (coldPace). */
let stepBytes = 0;

/**
 * Whether a step that found no whole line answers for a walk that goes to
 * `seen` (the size, inode and mtime it stat'd): the walk ends no further than
 * the step looked, in the same file, not written since the step's stat.
 */
function noLineFor(step, seen) {
  if (step.end < 0 || seen.size > step.end) return false;
  if (seen.ino !== undefined && step.ino !== undefined && seen.ino !== step.ino) return false;
  return !(seen.mtimeMs > step.mtimeMs);
}

/**
 * Advances `target` (anything with a `parsedBytes` cursor and a clock) to
 * `seen.size`, a STEP at a time. A line longer than a step is read on, a STEP
 * more at a time, until it completes, a cold walk's `pause.piece` between the
 * pieces (coldPace); an unfinished line at the end is left for the next call,
 * as the sync walk leaves it, and not read again until the file has grown past
 * where that read stopped, or changed. Pauses only after a step that parsed
 * something.
 */
async function advance(target, file, seen, onLine, pause) {
  const size = seen.size;
  let at = -1;        // the cursor this walk came to
  let since = 0;      // the steps begun, of any cursor, when it came there
  while (target.parsedBytes < size) {
    // ⚠ ONE READER PER CURSOR, AND ITS OUTCOME IS EVERY WAITER'S (2026-12-09).
    // Overlapping walks of one session share its entry, but each used to read
    // every step and only then find the cursor moved: the polls that came while
    // a cold walk ran each read the whole session again (2 GB in 14 s for one
    // 0.69 GB session, four requests). A walk that finds this cursor's step
    // being read waits for it and takes what it came to. Not only a parse: a
    // step that found no whole line (a session being written ends inside one)
    // and a step whose read failed were read again by every waiter, one after
    // another (ten walks 4.2 s where one took 0.55 s, and 1.5 s to fail where
    // one failed in 0.17 s). Now "no whole line up to here" holds for every walk
    // that goes no further in the same unchanged file, the next one included,
    // and a failure is shared with the walks that came before the failing read
    // began; the walks that came while it was under way read once more,
    // together, as each would have read for itself.
    if (target.parsedBytes !== at) { at = target.parsedBytes; since = stepsBegun; }
    const last = stepping.get(target);
    if (last && last.from === at) {
      if (!last.settled) { await last.done; continue; }
      if (last.error) { if (last.seq > since) throw last.error; } else if (noLineFor(last, seen)) return;
    }
    const step = { from: at, seq: ++stepsBegun, settled: false, done: null, error: null, end: -1, ino: undefined, mtimeMs: 0 };
    let settle;
    step.done = new Promise((r) => { settle = r; });
    stepping.set(target, step);
    let r;
    try {
      r = await stepOffLoop(target, file, at, size, onLine, step, pause.piece || null);
    } catch (e) {
      step.error = e;
      throw e;
    } finally {
      step.settled = true;
      settle();
    }
    // 'moved': another walk parsed this step meanwhile; the loop gets its turn as
    // after any step that parsed something, then this walk goes on from the cursor.
    if (r !== 'parsed' && r !== 'moved') return;
    await pause();
  }
}

/**
 * ⚠ THE BYTES ARE READ OFF THE LOOP (Train F, 2026-12-05). A step used to read
 * with fs.readSync, and on this host's disk a read of an agent transcript that
 * Claude is appending to can sit in the kernel (state D, `__lock_buffer`) while
 * the filesystem journal commits: measured 7.6 s of one 8.1 s /graph, every
 * other request held behind it. Now the step's bytes come from libuv's pool, and
 * only the parse runs on the loop, over those bytes, by the same walk.
 *
 * The cursor rule above still holds: the bytes are parsed, and the cursor moved,
 * in ONE synchronous stretch after the read returns, and only if the cursor is
 * still where the read began ('moved' otherwise: the caller starts again from
 * where it is now, so a walk that ran meanwhile is never parsed twice).
 * 'short': no whole line between `from` and the end (`size`, or less if the
 * file is shorter now); how far that holds goes on `found` (see stepping).
 * 'parsed': the cursor moved. Throws REWRITTEN when the file has other bytes before
 * `from` than were walked.
 */
async function stepOffLoop(target, file, from, size, onLine, found, between = null) {
  const tail = from === 0 ? null : target.tail && target.tail.at === from ? target.tail : NO_TAIL;
  const { mem, before } = await readWholeLines(file, from, size, found, between, tail);
  // An agent's first step holds its head: kept for its task (agentLooksAsync).
  if (mem && from === 0 && wantHead.has(target)) heads.set(target, headOf(mem));
  if (target.parsedBytes !== from) return 'moved';
  if (!mem) return 'short';
  const at = walkSource(memSource(mem, from), from, from + mem.length, onLine, target);
  if (at <= from) return 'short';
  target.parsedBytes = at;
  target.tail = tailOf(mem.subarray(0, at - from), at, before);
  return 'parsed';
}

/**
 * The last bytes before the cursor [at], as a sum: whether a file is still the one
 * that was walked. [bytes] end there; short of TAIL, [before] is what came before
 * them (a line of a hundred bytes says little by itself).
 */
const TAIL = 1024;
function tailOf(bytes, at, before = null) {
  const all = before && bytes.length < TAIL ? Buffer.concat([before, bytes]) : bytes;
  const end = all.subarray(Math.max(0, all.length - TAIL));
  return { at, len: end.length, sum: crypto.createHash('sha1').update(end).digest('base64') };
}
/** The tail of a cursor that has none: no file holds it. */
const NO_TAIL = Object.freeze({ at: 1, len: 1, sum: '' });

/** The bytes that [tail] is the sum of, read again through `read(buf, off, len, pos) -> n`; null when they are others now. */
async function tailBytes(read, tail) {
  const buf = Buffer.alloc(tail.len);
  return (await read(buf, 0, tail.len, tail.at - tail.len)) === tail.len && tailOf(buf, tail.at).sum === tail.sum ? buf : null;
}

/** Whether [file] still has, before the cursor, the bytes that were walked last. */
async function tailHolds(file, { tail, parsedBytes }) {
  if (!tail || tail.at !== parsedBytes) return false;
  const fh = await countedFsp.open(file, 'r');
  try { return !!await tailBytes(async (...a) => (await fh.read(...a)).bytesRead, tail); } finally { await fh.close().catch(() => { }); }
}

/**
 * ⚠ A FILE THAT GREW MAY BE ANOTHER ONE ALL THE SAME (2026-12-28). One shortened in
 * place and written on is as long as before, and longer, by the next look: it has
 * its inode, and the walk went on in the middle of a line, with what had been taken
 * back still counted. So every step reads the bytes before its cursor again, through
 * the same handle and AFTER the new ones: what was exchanged before or during the
 * read is seen, what is exchanged later is the next step's. This ends the step.
 */
const REWRITTEN = Object.assign(new Error('the file was written anew while it was walked'), { code: 'REWRITTEN' });

/**
 * advance on the loop: `target` to `size`, its tail with it. False, with nothing
 * walked, when the file has other bytes before the cursor than were walked.
 */
function advanceSync(target, file, size, onLine) {
  const from = target.parsedBytes;
  if (from >= size) return true;
  let fd;
  try { fd = fs.openSync(file, 'r'); } catch { return true; }      // as walkLines: nothing to be had
  try {
    const t = target.tail;
    const bytes = (len, end) => { const buf = Buffer.alloc(len); return buf.subarray(0, fs.readSync(fd, buf, 0, len, end - len)); };
    if (from > 0 && !(t && t.at === from && tailOf(bytes(t.len, from), from).sum === t.sum)) return false;
    const at = walkSource({ read: (...a) => fs.readSync(fd, ...a) }, from, size, onLine, target);
    target.parsedBytes = at;
    if (at > from) target.tail = tailOf(bytes(Math.min(at, TAIL), at), at);
  } finally { fs.closeSync(fd); }
  return true;
}

/**
 * The bytes of `file` from `from` through the last newline of the first STEP
 * that has one, read on libuv's pool; null when no line ends before the end,
 * or the file cannot be opened.
 *
 * ⚠ BOUNDED BY WHAT IS THERE (Train F checks, 2026-12-05). The end is `limit`
 * (the size the walk began with) or the file's size NOW, whichever is less, and
 * a short read is the end: sized from the stale size alone, a 1 GB
 * file cut to nothing mid-walk got buffers doubled up to 1022 MB for 0 bytes.
 * And a line longer than a step keeps the bytes already read and reads only
 * the next STEP, so a step holds the line and at most one STEP more, never a
 * doubled window on top of the walk's carry (128 MB for a 70 MB line): the
 * pieces are joined once, cut at the last newline, and walked in place.
 *
 * Returns them as `mem`, with `before`, the bytes that `tail` is the sum of; throws
 * REWRITTEN when those are not there any more.
 *
 * A null after the file was stat'd notes on `found` how far there is
 * no newline (`end`: every byte from `from` up to it was looked at) and the
 * file that holds for (`ino`, `mtimeMs`). A file that cannot be opened or
 * stat'd notes nothing.
 *
 * ⚠ A LONG LINE IS PACED PIECE BY PIECE (2026-12-09). The turn and the pace of
 * a cold walk were looked at only between steps, and a line longer than a step
 * is read in one: a walk whose stuck read came back read the line's other
 * pieces (3.76 MB) while another walk had the turn, and a line of tens of MB
 * (one tool result) went at the disk's speed. `between`, a cold walk's
 * `paced.piece`, is awaited before every piece after the first: the turn,
 * taken again if the lease ran out, and the rest the budget asks.
 */
async function readWholeLines(file, from, limit, found, between, tail) {
  let fh;
  try { fh = await fs.promises.open(file, 'r'); } catch { return { mem: null, before: null }; }
  try {
    const mem = await wholeLines(fh, file, from, limit, found, between);
    const before = tail && await tailBytes(async (...a) => { const { bytesRead } = await fh.read(...a); stepBytes += bytesRead; return bytesRead; }, tail);
    if (tail && !before) throw REWRITTEN;
    return { mem, before };
  } finally { await fh.close().catch(() => { }); }
}

/** readWholeLines' reads, through the handle `fh`. */
async function wholeLines(fh, file, from, limit, found, between) {
  // The path's size, not the handle's: the step opened the path just now, so
  // it is the same file, and only read() and close() are asked of the handle.
  let fst;
  try { fst = await fs.promises.stat(file); } catch { return null; }   // gone since the open
  const none = (to) => {
    found.end = Math.max(from, to);
    found.ino = fst.ino;
    found.mtimeMs = fst.mtimeMs;
    return null;
  };
  const end = Math.min(limit, fst.size);
  const pieces = [];
  let held = 0;                                    // bytes in `pieces`: no newline in any
  for (let pos = from; pos < end;) {
    if (between && pos > from) await between();
    const want = Math.min(STEP, end - pos);
    const buf = Buffer.allocUnsafe(want);
    let got = 0;
    while (got < want) {
      const { bytesRead } = await fh.read(buf, got, want - got, pos + got);
      if (bytesRead <= 0) break;
      got += bytesRead;
    }
    stepBytes += got;
    const nl = buf.subarray(0, got).lastIndexOf(0x0a);
    if (nl !== -1) {
      if (!pieces.length) return buf.subarray(0, nl + 1);
      pieces.push(buf);
      return Buffer.concat(pieces, held + nl + 1);
    }
    if (got < want) return none(pos + got);        // the end came first, and no line ended
    pieces.push(buf);
    held += got;
    pos += got;
  }
  return none(end);
}

/** A byte source over `mem`, which holds the file's bytes from `base` on; past it reads as the end. */
function memSource(mem, base) {
  return {
    read(buf, off, len, pos) {
      const at = pos - base;
      if (at < 0 || at >= mem.length) return 0;
      return mem.copy(buf, off, at, Math.min(mem.length, at + len));
    },
    /** Bytes [pos, pos + len) as a view of `mem`, no copy (fewer at its end, none past it). */
    view(pos, len) {
      const at = pos - base;
      if (at < 0 || at >= mem.length) return mem.subarray(0, 0);
      return mem.subarray(at, Math.min(mem.length, at + len));
    },
  };
}

// ------------------------------------------------------------------ cold walks
//
// ⚠ THE STEPS KEEP THE LOOP FREE, NOT THE DISK (2026-12-09). After a restart a
// project dashboard walked its members from byte zero (this cache is in memory
// only), one of them 3,149 agent transcripts (6.0 GB) and a 1.5 GB parent: about
// 600 MB a minute, mostly from disk, for two hours, the daemon's io.pressure near
// 45%, and every synchronous file call left on the loop waited behind those reads
// (holds of 4-66 s). The restart before did the same.
//
// So a walk with more than COLD_MIN bytes left to read is COLD — its entry's
// first walk, or one that grew by that much while nobody asked (a fan-out nobody
// watched) — and reads under four rules (coldCatchUp):
//   - one cold walk reads at a time across the daemon (coldHold), the one with the
//     least left to read first, and every COLD_OLDEST-th turn the one that has
//     waited longest (coldNext). A turn is COLD_TURN steps, then it is looked who is
//     next; a warm walk, which reads only what is new, is never held back;
//   - the turn is a LEASE on each step (each piece of a line longer than one): a
//     read not back within COLD_LEASE_MS gives the turn up, and the walk asks
//     for it again before it reads on, its task heads and metas included;
//   - at most COLD_BPS bytes a second, counting every read's bytes (coldPace);
//   - after each step it rests COLD_REST times as long as the stretch before took,
//     so on a slow disk its reads take at most a quarter of the time.
// A walk of the same session that comes meanwhile — a dashboard poll, a /graph —
// waits for it and goes on from where it got to, which is only what landed since:
// one walk. The dashboard answers with the member `pending` meanwhile, as before.
//
// ⚠ AND ONLY WHILE SOMEBODY WAITS FOR IT (2026-12-28). A phone whose request ran
// out of time left its walk behind, and eight of those read 23 GB for nobody while
// the session on screen waited behind them. A walk nobody has asked about for
// COLD_KEEP_MS stops at its next step (stillWanted), keeps what it has, in memory
// and on disk (keepSoon), and goes on from there when somebody asks again.

/** More than this left to read makes a walk cold, whether its entry was walked before or not. */
const COLD_MIN = knob('HUGINN_APPD_COLDWALK_MIN', 64 * MB, MB, 2 ** 40);
/** What the cold walks may read per second, together. */
const COLD_BPS = knob('HUGINN_APPD_COLDWALK_BPS', 32 * MB, MB, 1024 * MB);
/** A cold walk rests this many times as long as its last stretch took. */
const COLD_REST = 3;
/**
 * How long a step of a cold walk may be out before the walk gives the turn up.
 *
 * ⚠ A READ CAN NEVER COME BACK (2026-12-09). The turn was held until the walk
 * ended, so a read stuck in the kernel (a disk that hangs, a file being
 * journalled) held it for good: every other big session's /graph and dashboard
 * row waited until a restart. Now the stuck walk holds only its own read; at
 * most one more cold walk starts per lease, so a disk that hangs for good costs
 * one stuck read per COLD_LEASE_MS, not the daemon's answers.
 */
const COLD_LEASE_MS = knob('HUGINN_APPD_COLDWALK_LEASE_MS', 30_000, 10, 3_600_000);
/** The steps of one turn: some seconds on a slow disk, and it stays in one place of it for so long. */
const COLD_TURN = 8;
/** One turn in so many is the longest waiting walk's, however much it has left: small ones never starve it. */
const COLD_OLDEST = 4;
/** How long after the last question for it a cold walk goes on. The apps ask every 5 s, and every 30 s behind another tab. */
const COLD_KEEP_MS = knob('HUGINN_APPD_COLDWALK_KEEP_MS', 90_000, 10, 3_600_000);

/** A clock that only goes forward: what is waited and rested by never hangs on the time of day. */
const mono = () => performance.now();

/** What ends a cold walk that nobody waits for. */
const NOT_WANTED = Object.assign(new Error('nobody waits for this walk any more'), { code: 'NOT_WANTED' });

let coldHolder = null;       // the hold that has the turn
const coldWaiting = [];      // the holds that asked for it meanwhile, in order: {hold, grant, drop}
let coldDue = 0;             // when what the cold walks read so far is paid for (mono's clock)
let coldTurns = 0;           // the turns that were given

/** Whether somebody waits for a cold walk of `entry`: a walk under way that wants it, or a question not long ago. */
function stillWanted(entry) {
  if (entry.over) return false;      // whoever waited for it waits for the one that took its place
  if (entry.wantedUntil > mono()) return true;
  for (const w of entry.wants) if (w()) return true;
  return false;
}

/**
 * Whether somebody looks at `entry` now: a question for it not long ago, or a walk under way whose `wanted` says `now`.
 * The other walks are only finished for whoever comes back (a closed project page's), and go when none of these waits.
 */
const lookedAt = (entry) => entry.wantedUntil > mono() || [...entry.wants].some((w) => w() === 'now');

/** Which of the holds is next: of those that somebody looks at, else of all, the one with the least left to read, or in its turn the one that asked first. */
function coldNext(all) {
  coldTurns += 1;
  const seen = all.filter((h) => lookedAt(h.entry));
  const holds = seen.length ? seen : all;
  const by = coldTurns % COLD_OLDEST === 0 ? (h) => h.asked : (h) => h.left;
  return holds.reduce((best, h) => (by(h) < by(best) ? h : best));
}

/** Sends home, of those that wait for the turn, the ones that nobody waits for any more. */
function coldSift() {
  for (let i = coldWaiting.length - 1; i >= 0; i--) {
    if (!stillWanted(coldWaiting[i].hold.entry)) coldWaiting.splice(i, 1)[0].drop(NOT_WANTED);
  }
}

/** The turn to the next hold that asked for it, or free. */
function coldPass() {
  coldHolder = null;
  coldSift();
  if (coldWaiting.length) coldGrant(coldNext(coldWaiting.map((w) => w.hold)));
}

function coldGrant(hold) {
  const [w] = coldWaiting.splice(coldWaiting.findIndex((x) => x.hold === hold), 1);
  w.grant();
}

/**
 * One cold walk's hold on the turn. `take()` resolves once the walk has it; the
 * lease runs while a step is out (`renew()` as a step begins, `rest()` when it
 * is back), and when it runs out the turn passes on and `has` is false: the walk
 * takes it again before it reads on (coldPace). `yields()` is asked after every
 * step: when its turn is over (at once, if nobody looks at this one and somebody at
 * one that waits) and another is next, that one has the turn, and this one waits again. `end()` gives it up, if held. `left` is what the walk has to
 * read, as last counted.
 */
function coldHold(entry, left) {
  let timer = null;
  const hold = {
    entry,
    left,
    asked: mono(),
    made: 0,                       // the steps of this turn
    has: false,
    take() {
      return new Promise((resolve, reject) => {
        const grant = () => { hold.has = true; hold.made = 0; coldHolder = hold; hold.renew(); resolve(); };
        if (coldHolder) coldWaiting.push({ hold, grant, drop: reject }); else grant();
      });
    },
    async yields(count) {
      if (!hold.has || (++hold.made < COLD_TURN && (lookedAt(entry) || !coldWaiting.some((w) => lookedAt(w.hold.entry))))) return;
      hold.made = 0;
      coldSift();
      if (!coldWaiting.length) return;
      hold.left = count();
      const next = coldNext([hold, ...coldWaiting.map((w) => w.hold)]);
      if (next === hold) return;
      hold.has = false;
      const again = hold.take();     // among the waiting before the turn is another's
      coldHolder = null;
      coldGrant(next);
      await again;
      hold.rest();
    },
    renew() {
      hold.rest();
      timer = setTimeout(() => { timer = null; if (hold.has) { hold.has = false; coldPass(); } }, COLD_LEASE_MS);
    },
    rest() { if (timer !== null) { clearTimeout(timer); timer = null; } },
    end() { hold.rest(); if (hold.has) { hold.has = false; coldPass(); } },
  };
  return hold;
}

/**
 * A cold walk's pause between steps: `pause`, after a rest as long as the budget
 * and the rest rule ask, the turn taken again first if the lease ran out while
 * the step was out. The bytes are every read's since the last rest, a warm
 * walk's included, and the agents' heads, metas and journals beside the steps
 * (countedFsp): the budget is the disk's. `paced.book()` counts the last
 * stretch when the walk ends, for the next cold walk to pay; `paced.piece()` is
 * the turn and the rest between the pieces of a line longer than a step.
 *
 * Between two steps, after the rest, it is also looked whether anybody still waits
 * for this walk (NOT_WANTED ends it) and whether another is next (`count()` is what
 * this one has left), and what it has is kept from time to time.
 */
function coldPace(pause, hold, count) {
  let counted = stepBytes;
  let mark = mono();
  const book = () => {
    const now = mono();
    const busy = now - mark;
    const bytes = stepBytes - counted;
    counted = stepBytes;
    coldDue = Math.max(coldDue, now - busy) + (bytes * 1000) / COLD_BPS;
    return busy;
  };
  // After a stretch of reads: the turn, taken again if the lease ran out while
  // they were out, then the rest; the loop's turn (`pause`) only between steps.
  const between = async (turn) => {
    hold.rest();
    const busy = book();
    if (!hold.has) { await hold.take(); hold.rest(); }
    // Never more than a lease: a step that hung for minutes would rest three times that, holding the turn.
    const rest = Math.min(Math.max(coldDue - mono(), busy * COLD_REST), COLD_LEASE_MS);
    if (rest >= 1) await new Promise((r) => setTimeout(r, rest));
    if (turn) {
      await pause();
      if (!stillWanted(hold.entry)) throw NOT_WANTED;
      await hold.yields(count);
      keepSoon(hold.entry);
    }
    hold.renew();
    mark = mono();
  };
  const paced = () => between(true);
  paced.book = book;
  // Between the pieces of a line longer than a step (readWholeLines): the turn and the rest, not the
  // loop's turn: the reads are off the loop, and the pauses a caller counts stay the steps'.
  paced.piece = () => between(false);
  // Before a run of steps: the turn, taken again if the lease ran out between steps (a stat, a listing, a meta).
  paced.ready = async () => { if (!hold.has) await hold.take(); };
  return paced;
}

/** What a walk of `entry` has to read: the parent from its cursor to `st`, each listed agent from its own. */
function unreadOf(entry, st, snap) {
  let n = Math.max(0, st.size - entry.state.parsedBytes);
  if (snap) {
    for (const f of snap.files) {
      const a = entry.agentCache.get(f.file);
      n += Math.max(0, f.st.size - (a && a.ino === f.st.ino ? a.parsedBytes : 0));
    }
  }
  return n;
}

/**
 * A walk with more than COLD_MIN left to read is COLD, whether its entry was
 * walked before or not, and reads under the rules above (coldCatchUp); a walk
 * of the same entry that comes meanwhile waits for it and goes on from where it
 * got to: one walk. Less than that to read, the everyday case, goes on at once.
 * A failed cold walk fails its caller; a walk that waited for it looks again,
 * and paces what is left.
 */
async function coldFirst(entry, file, sessionId, st, pause) {
  const dir = agentsDirOf(file, sessionId);
  for (;;) {
    while (entry.cold) await entry.cold;
    const snap = dir ? await agentSnapshot(dir, { wait: false }) : null;
    if (entry.over) throw REWRITTEN;
    if (entry.cold) continue;   // another walk of it turned cold meanwhile: join it
    const left = unreadOf(entry, st, snap);
    if (left <= COLD_MIN) return;
    if (!stillWanted(entry)) throw NOT_WANTED;
    await beginCold(entry, file, sessionId, pause, left);
    return;
  }
}

/** Begins a cold walk of `entry`; `entry.cold` is it until it ends, and says then how: done, dropped or failed. */
function beginCold(entry, file, sessionId, pause, left) {
  const run = coldCatchUp(entry, file, sessionId, pause, left);
  entry.cold = run.then(
    () => { entry.cold = null; return { how: 'done' }; },
    (error) => { entry.cold = null; return { how: error === NOT_WANTED ? 'dropped' : 'failed', error }; },
  );
  return run;
}

/**
 * Null when this session's map can be had at once (what is left to read is under
 * COLD_MIN), else how far its cold walk is after at most `waitMs`:
 * `{readBytes, totalBytes}`. The walk is begun if there is none, and wanted for
 * COLD_KEEP_MS from now on: whoever asks again within that keeps it going.
 */
async function sessionReadyAsync(file, sessionId, { waitMs = 0, pause = nextTurn } = {}) {
  let st;
  const key = sessionId || file;
  const until = mono() + waitMs;
  const dir = agentsDirOf(file, sessionId);
  const listed = () => (dir ? agentSnapshot(dir, { wait: false }) : null);
  let entry = null;
  for (;;) {
    if (!entry || entry.over) {
      st = statOf(file, sessionId);
      if (!st) return null;
      entry = await entryOf(key, file, sessionId, st);
      touch(key, entry);
      entry.wantedUntil = Math.max(entry.wantedUntil, mono() + COLD_KEEP_MS);
    }
    if (!entry.cold) {
      const left = unreadOf(entry, st, await listed());
      if (left <= COLD_MIN) return null;
      if (!entry.cold) {
        const leave = walkOn(key, entry);
        beginCold(entry, file, sessionId, pause, left).catch(() => { }).finally(leave);
      }
    }
    const more = until - mono();
    if (more <= 0) break;
    let timer;
    const end = await Promise.race([entry.cold, new Promise((r) => { timer = setTimeout(r, more, null); })]);
    clearTimeout(timer);
    if (end && end.how === 'failed' && end.error !== REWRITTEN) throw end.error;
    if (end && end.how === 'done') return null;
  }
  st = statOf(file, sessionId);
  if (!st) return null;
  const snap = await listed();
  const totalBytes = st.size + (snap ? snap.agentBytes : 0);
  return { readBytes: Math.max(0, totalBytes - unreadOf(entry, st, snap)), totalBytes };
}

/** advance over the transcript of `entry`, which is `over` when the file turns out to be written anew. */
async function advanceParent(entry, file, st, pause) {
  if (entry.over) throw REWRITTEN;
  try { await advance(entry.state, file, st, (d) => consume(entry.state, d), pause); } catch (e) { if (e === REWRITTEN) entry.over = true; throw e; }
}

/**
 * A cold walk's reads, under the turn: the parent and every listed agent
 * advanced to their sizes, stat'd and listed again once the turn came (which can
 * be a long wait: what landed meanwhile is paced too). Nothing is built here;
 * the walk that called goes on from the cursors as from any other walk's.
 *
 * ⚠ WHAT LANDS WHILE IT WALKS IS PACED TOO (2026-12-09). It made one paced
 * pass, and the walk went on warm: 12.4 MB that a fan-out wrote while the pass
 * rested was read in 151 ms against a 1 MB/s budget. Now it is stat'd and
 * listed again (the watches' news delivered) after each pass, and walked again,
 * paced, while more than COLD_MIN is left; only the last stretch under it is
 * the calling walk's, unpaced. A pass that moved no cursor ends it as well:
 * what is left ends inside a line (a record still being written), and another
 * pass would find no more than this one did.
 */
async function coldCatchUp(entry, file, sessionId, pause, unread) {
  const hold = coldHold(entry, unread);
  await hold.take();
  let st = null;
  let snap = null;
  const paced = coldPace(pause, hold, () => (st ? unreadOf(entry, st, snap) : unread));
  try {
    const dir = agentsDirOf(file, sessionId);
    for (let pass = 0; ; pass++) {
      try { st = await fs.promises.stat(file); } catch { return; }
      snap = dir ? await agentSnapshot(dir, { wait: pass > 0 }) : null;
      const left = unreadOf(entry, st, snap);
      if (pass > 0 && left <= COLD_MIN) return;
      await paced.ready();
      await advanceParent(entry, file, st, paced);
      if (snap) await walkAgentsAsync(snap, entry.agentCache, paced, false);
      if (unreadOf(entry, st, snap) >= left) return;
    }
  } finally { paced.book(); hold.end(); keepSoon(entry, { all: true }); }
}

/**
 * sessionGraph without holding the event loop: the same answer, with the walk
 * done in steps that pause between them. A graph with nothing new to walk never
 * pauses. `opts.pause` replaces the pause, for tests that count them.
 */
function sessionGraphAsync(file, sessionId, opts = {}) {
  return walkAsync(file, sessionId, opts, 0, false);
}

/** sessionOverview, walked the way sessionGraphAsync walks. */
function sessionOverviewAsync(file, sessionId, opts = {}) {
  return walkAsync(file, sessionId, opts, 0, true);
}

/**
 * sessionGraphAsync with the map's revision (`rev`), and for whoever holds
 * `since` of it only what is new (`delta: true`; lib/mapnews.js).
 */
function sessionMapAsync(file, sessionId, { since = null, ...opts } = {}) {
  return walkAsync(file, sessionId, opts, 0, false, { since });
}

/**
 * The walk behind both async shapes; [header] picks the overview's.
 *
 * The agents come from the session's kept listing (lib/agentdir.js): when
 * nothing in their directories has changed since it was taken, no agent file is
 * stat'd at all — they used to be stat'd twice per request, once here and once
 * in collectAgents.
 *
 * `wanted()` says whether the caller still waits; without it, it does until it has
 * its answer. A cold walk that nobody waits for ends with NOT_WANTED.
 */
async function walkAsync(file, sessionId, { now = Date.now(), pause = nextTurn, wanted = () => true } = {}, again = 0, header = false, news = null) {
  const st = statOf(file, sessionId);
  if (!st) return null;
  const key = sessionId || file;
  const entry = keeper ? await entryOf(key, file, sessionId, st) : entryFor(key, file, sessionId, st);
  // In the cache before the first pause, so a second caller shares this walk;
  // and among the walks under way, so one that comes after the cache let it go does too.
  touch(key, entry);
  const leave = walkOn(key, entry);
  const waits = () => wanted();
  entry.wants.add(waits);
  try {
    // A cold walk of this entry under way is JOINED, never repeated (coldFirst).
    await coldFirst(entry, file, sessionId, st, pause);
    return await walkOnward(entry, key, file, sessionId, st, { now, pause }, header, news);
  } catch (e) {
    if (e !== REWRITTEN && !entry.over) throw e;
  } finally { entry.wants.delete(waits); leave(); }
  // It is another file by now: once more, from the start of that one.
  if (again < 2) return walkAsync(file, sessionId, { now, pause, wanted }, again + 1, header, news);
  return walkedSync(file, sessionId, now, header);
}

/** The rest of walkAsync: from the cursors as they are, to the answer. */
async function walkOnward(entry, key, file, sessionId, st, { now, pause }, header, news) {
  await advanceParent(entry, file, st, pause);
  const dir = agentsDirOf(file, sessionId);
  // The first listing is taken without waiting for the watches' news (see
  // agentSnapshot), so this walk steps beside other walks as it always did.
  let snap = dir ? await agentSnapshot(dir, { wait: false }) : null;
  // Every agent byte is read here, off the loop (walkAgentsAsync): the listing
  // says WHICH files there are and how far each goes, so an unchanged directory
  // costs no stat per file. Then the listing is taken again WITH the news
  // delivered: a write that finished before this request, or landed while the
  // bytes were read, changes it, and the change is walked in another pass.
  for (let pass = 0; snap && pass < 3; pass++) {
    await walkAgentsAsync(snap, entry.agentCache, pause, false);
    const latest = await agentSnapshot(dir);
    if (latest === snap) break;
    snap = latest;
  }
  // What landed during the pauses is the catch-up's. A file that SHRANK
  // meanwhile, or that another was put in the place of, is another session: start again.
  st = statOf(file, sessionId);
  if (!st) return null;
  if (entry.state.parsedBytes > st.size || entry.ino !== st.ino) throw REWRITTEN;
  // ⚠ THE CATCH-UP IS READ OFF THE LOOP TOO (Train F, 2026-12-05). It was the
  // sync pass's: finishGraph's walkLines over the parent, and collectAgents'
  // walks, task heads, metas and journals, all read on the loop, and all of
  // files being appended to right then. Now it is advanced the way the walk
  // is — the parent to its size now, the agents to the last listing's — and the
  // wire is built from what was walked, reading nothing.
  await advanceParent(entry, file, st, pause);
  const pre = snap ? await walkAgentsAsync(snap, entry.agentCache, pause, true) : NO_AGENTS;
  if (entry.over) throw REWRITTEN;      // another walk found it out meanwhile
  return finishGraph(entry, key, file, sessionId, st.size, Math.floor(now / 1000), pre, header, news);
}

/** The catch-up of a session with no agents folder: nothing more to read. */
const NO_AGENTS = Object.freeze({ files: [], journals: new Map() });

/**
 * Every agent file in the kept listing [snap] advanced, off the loop, to the
 * size the listing stat'd it at, its meta and task head read too; with
 * [journals], each run's journal as well. Nothing is listed or stat'd here: the
 * listing decided which files there are and how far each goes. Returns what
 * collectAgents builds from, the listing and the journals, so the wire is this
 * walk's.
 */
async function walkAgentsAsync(snap, agentCache, pause, journals) {
  const runs = new Map();
  for (const f of snap.files) {
    let st = agentEntry(agentCache, f.file, f.st, false);
    while (st.parsedBytes < f.st.size) {
      if (pause.ready) await pause.ready();
      const head = st.parsedBytes === 0;
      if (head) wantHead.add(st);
      try {
        await advance(st, f.file, f.st, agentLine(st), pause);
        break;
      } catch (e) {
        heads.delete(st);
        if (e !== REWRITTEN) throw e;
      } finally { if (head) wantHead.delete(st); }
      st.over = true;
      st = agentEntry(agentCache, f.file, f.st, false);
    }
    st.size = f.st.size;       // the file this was walked from: unchanged, it needs no look after a restart
    st.mtimeMs = f.st.mtimeMs;
    // The looks read too (a meta, a task head past what the step kept): under the
    // turn. A step that ended inside a line ('short') comes back without a pause,
    // its lease maybe run out while it was out (a first record still being
    // written): an agent's head was read beside the walk that had the turn.
    if (pause.ready) await pause.ready();
    await agentLooksAsync(st, f.file, f.st);
    if (journals && f.workflow && !runs.has(f.workflow)) {
      runs.set(f.workflow, await journalIndexCachedAsync(path.join(path.dirname(f.file), 'journal.jsonl'), countedFsp));
    }
  }
  return { files: snap.files, journals: runs };
}

/** Totals and rate without the map — what the overview card needs, and no more. */
function sessionOverview(file, sessionId, { now = Date.now() } = {}) {
  return walkedSync(file, sessionId, now, true);
}

/**
 * Where a session is, as the graph's cursor says it — its transcript's size and
 * its agents' bytes — without walking anything: one stat and the kept agent
 * listing. What a cursored /graph poll compares before it builds anything, so a
 * session that has not moved is answered for the price of the question.
 *
 * Null when the transcript is not there. `opts.now` is the clock the kept
 * listing is aged by (tests).
 */
async function sessionCursorAsync(file, sessionId, { now = Date.now() } = {}) {
  const dir = agentsDirOf(file, sessionId);
  const snap = dir ? await agentSnapshot(dir, { now }) : null;
  const st = statOf(file, sessionId);
  if (!st) return null;
  return { size: st.size, agentBytes: snap ? snap.agentBytes : 0 };
}

/**
 * The cursor's second number without parsing anything: the bytes this session's
 * agent transcripts hold, summed over the same files collectAgents sums.
 *
 * For a caller that keeps an overview and has to know when it went stale. The
 * parent's size cannot tell it: a parent writes nothing while its agents run,
 * so on its own it says "unchanged" for the whole of a fan-out.
 */
function agentBytesOf(file, sessionId) {
  if (!file || !sessionId) return 0;
  let total = 0;
  for (const f of listAgentFiles(path.join(path.dirname(file), sessionId, 'subagents'))) {
    try { total += fs.statSync(f.file).size; } catch { /* gone between the listing and the stat */ }
  }
  return total;
}

// ---------------------------------------------------------------- kept on disk
//
// The cursors and everything counted up to them, written now and then
// (lib/keptmaps.js), so that a restart goes on from there. Only when a folder was
// named (keepMapsIn): without one, this is the cache in memory and nothing else.
//
// ⚠ WHAT IS KEPT IS WHAT THIS CODE COUNTED. A state counted by another version
// goes on with other rules from its cursor, and nothing would look wrong. So each
// file names how it was counted: the sum of the whole text of every module that has
// a say in it. Nobody has to remember anything: a number to be raised by hand is
// forgotten one day, and so is a function on a list. The price: a release that
// changes any of these files, if only a comment, reads each long session once more
// when it is asked for (5 of the last 45 changed one).

/** The text of what decides the state: which records are read, what they count for, and what is noted of an agent. */
const WALK_PARTS = ['sessiongraph', 'agents', 'pricing', 'pasted'].map((m) => fs.readFileSync(path.join(__dirname, `${m}.js`), 'utf8'));
const WALK_TAG = crypto.createHash('sha256').update(WALK_PARTS.join('\0')).digest('hex').slice(0, 16);

/** A session with less walked than this is read again sooner than it is looked up. */
const KEEP_FROM = knob('HUGINN_APPD_MAPS_KEEP_FROM', 16 * MB, 1, 1024 * MB);
/** Written again when this much more was walked (an eighth of all of it, for a big one) … */
const KEEP_STEP = 4 * KEEP_FROM;
/** … or when it is so long ago, and there is a KEEP_FROM / 4 to keep. */
const KEEP_EVERY_MS = 10 * 60_000;
const KEEP_SWEEP_MS = 60 * 60_000;
/** How long the words of a deleted transcript stay when nobody asks for its session. */
const KEEP_GONE_MS = 60_000;

let keeper = null;           // the store (lib/keptmaps.js), once a folder was named
let keeperLog = () => { };
let keeperFailedAt = null;   // mono: a write failed; nothing is written for a while
let keepChain = Promise.resolve();
const restoring = new Map();

/** What `entry` has walked, of its transcript and its agents'. */
function walkedOf(entry) {
  let n = entry.state.parsedBytes;
  for (const a of entry.agentCache.values()) n += a.parsedBytes;
  return n;
}

/**
 * Has `entry` written when it is worth it: one at a time, off the answer's way.
 * `all`: when its walk ends or the cache lets it go, whatever is new is worth it.
 */
function keepSoon(entry, { all = false } = {}) {
  if (!keeper || !entry.sessionId || entry.over) return;
  if (entry.keeping) { entry.keepAgain = entry.keepAgain || all; return; }   // what it came to since, once this is written
  const now = mono();
  if (keeperFailedAt !== null && now - keeperFailedAt < KEEP_EVERY_MS) return;
  const walked = walkedOf(entry);
  const fresh = Math.abs(walked - (entry.kept ? entry.kept.walked : 0));
  if (walked < KEEP_FROM || fresh < KEEP_FROM / 4) return;
  if (entry.kept && !all && fresh < Math.max(KEEP_STEP, walked / 8) && now - entry.kept.at < KEEP_EVERY_MS) return;
  entry.keeping = true;
  const store = keeper;
  keepChain = keepChain.then(async () => {
    if (entry.over) return;
    const at = { walked: walkedOf(entry), at: mono() };
    try {
      await store.save(entry.file, entry.sessionId, packEntry(entry));
      if (entry.over) { await store.forget(entry.file, entry.sessionId); return; }     // since it was begun
      entry.kept = at;
      if (keeperFailedAt !== null) { keeperFailedAt = null; keeperLog('session maps: kept again'); }
    } catch (e) {
      if (keeperFailedAt === null) keeperLog(`session maps: could not be kept (${e && e.message}); a restart reads them again`);
      keeperFailedAt = mono();
    } finally { entry.keeping = false; }
    if (entry.keepAgain) { entry.keepAgain = false; keepSoon(entry, { all: true }); }
  });
}

/**
 * The state of `entry` as JSON texts. The loop gets its turn between them, and the
 * walk may go on meanwhile: what changes in place is taken in the first stretch,
 * what only grows is taken as far as it went then, and an agent's in one stretch,
 * with its own cursor.
 */
async function* packEntry(entry) {
  const s = entry.state;
  const { nodes, seenRequests, sentMessages, files, turn, models, efforts, tokensByModel, spawns, merges, workflows, samples, calls, ...plain } = s;
  const many = nodes.length;
  const lists = { seenRequests: [...seenRequests], sentMessages: [...sentMessages], files: [...files] };
  yield JSON.stringify({
    ino: entry.ino,
    state: {
      ...plain,
      turn: turn && { ...turn, tools: [...turn.tools], files: [...turn.files], models: [...turn.models] },
      models: [...models], efforts: [...efforts], tokensByModel: [...tokensByModel],
      spawns: [...spawns], merges: [...merges], workflows: [...workflows], samples, calls: [...calls],
    },
  });
  for (let i = 0; i < many; i += 200) {
    yield JSON.stringify({ nodes: nodes.slice(i, Math.min(i + 200, many)).map((n) => ({ ...n, agents: [] })) });
    await nextTurn();
  }
  for (const [name, all] of Object.entries(lists)) {
    for (let i = 0; i < all.length; i += 2000) { yield JSON.stringify({ [name]: all.slice(i, i + 2000) }); await nextTurn(); }
  }
  const dir = agentsDirOf(entry.file, entry.sessionId);
  let some = 0;
  for (const [file, a] of entry.agentCache) {
    // What it is said to be stands in another file, which has no cursor: that one is looked at again (metaOf).
    yield JSON.stringify({ agent: path.relative(dir, file), is: { ...a, meta: null, seen: [...a.seen], byModel: [...a.byModel] } });
    if ((some += a.seen.size + 20) > 2000) { some = 0; await nextTurn(); }
  }
}

/** The entry packEntry took apart. Throws when it is not one. */
async function unpackEntry(text, file, sessionId) {
  const entry = newEntry(file, sessionId, undefined);
  const dir = agentsDirOf(file, sessionId);
  let whole = false;
  let since = 0;
  for (let at = 0; at < text.length;) {
    const nl = text.indexOf(0x0a, at);
    if (nl < 0) break;
    const d = JSON.parse(text.toString('utf8', at, nl));
    if ((since += nl - at) > 256 * 1024) { since = 0; await nextTurn(); }
    at = nl + 1;
    const s = entry.state;
    if (d.state) {
      const { turn, ...k } = d.state;
      entry.ino = d.ino;
      Object.assign(s, k, {
        turn: turn && { ...turn, tools: new Map(turn.tools), files: new Set(turn.files), models: new Set(turn.models) },
        models: new Set(k.models), efforts: new Set(k.efforts), tokensByModel: new Map(k.tokensByModel),
        spawns: new Map(k.spawns), merges: new Map(k.merges), workflows: new Map(k.workflows), calls: new Set(k.calls),
      });
    } else if (d.nodes) for (const n of d.nodes) s.nodes.push(n);
    else if (d.agent) entry.agentCache.set(path.join(dir, d.agent), { ...d.is, seen: new Set(d.is.seen), byModel: new Map(d.is.byModel) });
    else if (d.end) whole = true;
    else for (const name of ['seenRequests', 'sentMessages', 'files']) for (const x of d[name] || []) s[name].add(x);
  }
  if (!whole || !(entry.state.parsedBytes >= 0) || entry.state.sessionId !== sessionId) throw new Error('not a whole one');
  return entry;
}

/** Puts this session's kept state into the cache, if there is one that still holds. Never throws. */
function restored(key, file, sessionId, st) {
  let p = restoring.get(key);
  if (!p) {
    p = restore(key, file, sessionId, st).catch(() => { }).finally(() => { if (restoring.get(key) === p) restoring.delete(key); });
    restoring.set(key, p);
  }
  return p;
}

/**
 * ⚠ A CURSOR HOLDS FOR THE FILE IT WAS WALKED IN. The transcript must have the
 * inode it had, be no shorter than the cursor, and have before it the bytes that
 * were walked last (tailHolds): one shortened and written on again in place has the
 * inode and the length, and is another. The agents' files are held to the same, the
 * bytes only when size or time say that a file was written since.
 */
async function restore(key, file, sessionId, st) {
  const [store, gen] = [keeper, cacheGen];
  if (!sessionId) return;
  const text = await store.load(file, sessionId);
  if (!text) return;
  let entry = null;
  try { entry = await unpackEntry(text, file, sessionId); } catch { /* thrown away below */ }
  if (!entry || entry.ino !== st.ino || entry.state.parsedBytes > st.size
    || (entry.state.parsedBytes > 0 && !await tailHolds(file, entry.state))) { await store.forget(file, sessionId); return; }
  const snap = await agentSnapshot(agentsDirOf(file, sessionId), { wait: false });
  const good = new Map();
  for (const f of snap.files) {
    const a = entry.agentCache.get(f.file);
    if (!a || a.ino !== f.st.ino || !(a.parsedBytes <= f.st.size)) continue;
    const same = a.size === f.st.size && a.mtimeMs === f.st.mtimeMs;
    if (same || a.parsedBytes === 0 || await tailHolds(f.file, a).catch(() => false)) good.set(f.file, a);
  }
  entry.agentCache = good;
  if (gen !== cacheGen || entryHeld(key, file, st)) return;   // reset, or walked by another meanwhile
  entry.kept = { walked: walkedOf(entry), at: mono() };
  touch(key, takeOver(key, entry));
}

/**
 * Keeps the walks' states in the folder `dir` from now on (null: no more), sweeps it
 * now and every hour, and looks every minute for transcripts that are gone. Returns
 * the store.
 */
function keepMapsIn(dir, { log = () => { }, ...limits } = {}) {
  keeper = dir ? keptMaps.open({ dir, walk: WALK_TAG, ...limits }) : null;
  keeperLog = log;
  keeperFailedAt = null;
  for (const t of keepClocks.splice(0)) clearInterval(t);
  if (!keeper) return null;
  const store = keeper;
  const sweep = () => { keepChain = keepChain.then(() => store.sweep()).catch(() => { }); };
  sweep();
  keepClocks.push(setInterval(sweep, KEEP_SWEEP_MS), setInterval(forgetGoneMaps, KEEP_GONE_MS));
  for (const t of keepClocks) t.unref();
  return store;
}
const keepClocks = [];

/** Forgets on disk what belongs to transcripts that are gone: every minute, and at once when the daemon deleted some. */
function forgetGoneMaps() {
  if (keeper) { const store = keeper; keepChain = keepChain.then(() => store.dropGone()); }
  return keepChain;
}

/** Once everything there was to write is written (tests). */
const mapsKept = () => keepChain;

/** Counts the resets: what was on its way from the disk before one is not put into the cache after it. */
let cacheGen = 0;

/** Forgets every walk, and every kept agent listing with its watches. */
function resetCache() { cache.clear(); cacheBytes = 0; walking.clear(); cacheGen += 1; resetAgentDirs(); }

module.exports = {
  sessionGraph, sessionOverview, sessionGraphAsync, sessionOverviewAsync, sessionMapAsync, sessionReadyAsync,
  sessionCursorAsync, agentBytesOf, resetCache, needsFrom, keepMapsIn, mapsKept, forgetGoneMaps, WALK_PARTS, COLD_KEEP_MS,
  walkLines, walkLinesAsync, usageOnce, creationSplit, turnNodes, newState, consume, buildWire, buildHeader, clip,
  CACHE_MAX, CACHE_BYTES, COLD_MIN, COLD_BPS, COLD_LEASE_MS, LABEL_MAX, AGENT_RECHECK_MS,
};
