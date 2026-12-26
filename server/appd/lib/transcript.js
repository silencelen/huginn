'use strict';
// Reads a Claude Code transcript (~/.claude/projects/<slug>/<session>.jsonl) and
// normalizes it into the event stream the app renders.
//
// This is the primary render path for BOTH surfaces: a phone chat and a tmux
// session both have a transcript here, so thinking, tool calls, subagent output
// and workflow runs come from structured data rather than from scraping a TUI.
// Screen capture is kept only for live interaction, not for content.
//
// Transcripts are append-only, so tailing is a byte offset: callers pass the
// `nextOffset` from the previous response and get only what is new.

const fs = require('node:fs');
const { QUEUE_DISCARD_REASONS, pairText } = require('./ccqueue');
const outboxLib = require('./outbox');
const { stopInBytes } = require('./accountstop');

// A cold open reads at most this much from the END of the file. A long session's
// transcript reaches many MB and a phone neither needs nor wants the head of it.
const TAIL_BYTES = 256 * 1024;
// Fewer events than this in the tail window means the window was mostly one
// giant row (an embedded image) and must grow. Small on purpose: it only has
// to distinguish "a screenful of conversation" from "half a base64 blob".
const MIN_TAIL_EVENTS = 12;
/**
 * The most an earlier-history page (`until`, no offset) SENDS: its events as
 * JSON, with the page's other fields. The first page reads TAIL_BYTES; an
 * earlier page stops at the same size, at the record where its events would pass
 * it, and always holds the newest record that draws something (one larger than
 * this is sent whole). Nothing is lost: the next page starts where this one stops.
 */
const HISTORY_PAGE_BYTES = TAIL_BYTES;
/** What the window guess ([historyStart]) leaves of HISTORY_PAGE_BYTES for a page's other fields. */
const HISTORY_PAGE_REST = 2 * 1024;
/**
 * What the guess takes one event to cost besides its text: the fields every event
 * has (about 75 bytes sent). A tool card counts it ONCE, with its detail and its
 * result: a card of a 600-character result is guessed at about 855 bytes against
 * about 830 sent. It counted three of these (about 980), and pages came out ~15%
 * under HISTORY_PAGE_BYTES, so a far jump needed more of them.
 */
const GUESS_EVENT_BYTES = 128;
/**
 * How an earlier page's window grows downwards while its records draw too little
 * ([historyStart]): doubling from TAIL_BYTES up to this, then this much per step.
 * Doubling all the way read up to twice the window a page needed (64 MiB for a
 * page past 40.4 MiB of api-request records); steps of 8 MiB read at most 8 MiB
 * more than it needs, and windowBytes' reserve still grows the buffer only twice.
 */
const HISTORY_STEP_BYTES = 8 * 1024 * 1024;

/**
 * The record types readTranscript has a case for. Every other type falls
 * through to `default: continue` and draws nothing.
 */
const HANDLED_TYPES = new Set(['queue-operation', 'ai-title', 'custom-title', 'permission-mode', 'mode', 'user', 'assistant', 'system']);
const TYPE_FIRST = Buffer.from('{"type":"');

/**
 * The type a record names in its FIRST key, read off the raw bytes of
 * buf[a, b) without decoding or parsing the line; null when the line does not
 * open with `{"type":"<name>"` or the name carries an escape.
 *
 * ⚠ WHY THE BYTES AND NOT JSON.parse. Claude Code 2.1.300 writes every API
 * request it sends into the transcript: `api-request` records of 100 KB to over
 * a megabyte each, beside `api-request-blob` and `api-request-shape`. In real
 * transcripts written by 2.1.300 and 2.1.302 they are 25 to 86% of the bytes,
 * and one history page of 400 events had to read a 64 MB window to find them.
 * Every one of those records was decoded and JSON.parsed so that the switch
 * below could send it to `default: continue`. All of them write `type` first, so
 * the first bytes of the line say what the record is.
 *
 * Exact for a line JSON.stringify wrote: the first key of an object it writes is
 * the key `JSON.parse` reports, because a stringified object never repeats one.
 */
function leadingType(buf, a, b) {
  const at = a + TYPE_FIRST.length;
  if (b - at < 2 || buf[a] !== 0x7b || buf.compare(TYPE_FIRST, 0, TYPE_FIRST.length, a, at) !== 0) return null;
  const name = buf.subarray(at, Math.min(b, at + 65));
  const q = name.indexOf(0x22);
  if (q === -1) return null;
  if (name.subarray(0, q).indexOf(0x5c) !== -1) return null;   // an escape: let JSON.parse read it
  return name.toString('latin1', 0, q);
}

/** A record readTranscript would parse only to drop: see [leadingType]. */
function ignoredRecord(buf, a, b) {
  const t = leadingType(buf, a, b);
  return t !== null && !HANDLED_TYPES.has(t);
}

/** Parse failed: the record is skipped exactly as a `JSON.parse` throw skipped it. */
const UNPARSEABLE = Symbol('unparseable');
/**
 * How many bytes of records one read keeps parsed between the window sizes it
 * tries. Past it a record is parsed again on every size, which is what all of
 * them used to be; the cap bounds what a pathological history page can hold in
 * memory at once.
 */
const PARSED_KEEP_BYTES = 24 * 1024 * 1024;

/**
 * The bytes of one transcript that one read is working through, ending at
 * `end` and grown DOWNWARDS as a cold open tries larger windows.
 *
 * ⚠ THE COST THIS REMOVES. A cold open probes window sizes 256 KB, 512 KB, 1 MB
 * … until one holds enough events, and every probe re-read and re-parsed its
 * whole window from scratch, then the winning size was read and parsed AGAIN to
 * build the answer: about three times the final window, read and parsed, for one
 * page. Here each probe reads only the bytes the previous one did not have, and
 * each record is parsed once however many sizes include it.
 */
function openWindow(path, st, end) {
  // `cap` holds the bytes [lo, end) at its END: cap[i] is byte `capLo + i`.
  // `nls`: where every newline in [lo, end) is, ascending, found once per byte.
  // `keep`: how many bytes of records parseRecord keeps parsed; an earlier page's
  // single pass raises it to the window (see readTranscript).
  return { path, st, end, lo: end, cap: Buffer.alloc(0), capLo: end, nls: [], parsed: new Map(), keptBytes: 0, keep: PARSED_KEEP_BYTES };
}

/**
 * A window that already holds the file's bytes [lo, end), read by the caller
 * OFF THE LOOP (`bytes` is [lo, lo + bytes.length), at least to `end`). Given
 * to readTranscript as `_win`, a read inside [lo, end) reads nothing more:
 * windowBytes reads only below `lo`, and with `readsBelow: false` not even
 * that: it throws WindowShort instead (the caller widens its read and asks
 * again, off the loop). `st` needs only `size`.
 *
 * `ahead`: read ahead by a caller for a read of its own, never a probe's (a
 * probe gets its read's window, and passes `_resuming`). A history page
 * (`until`) pages up in it as in a window of its own, and `end` may lie past
 * the page's: a small file read whole holds the records below the page too,
 * which deliveredBelow then takes from it.
 */
function windowOf(path, st, lo, bytes, end, { readsBelow = true } = {}) {
  const cap = bytes.subarray(0, end - lo);
  const nls = [];
  for (let i = cap.indexOf(0x0a); i !== -1; i = cap.indexOf(0x0a, i + 1)) nls.push(lo + i);
  return { path, st, end, lo, cap, capLo: lo, nls, parsed: new Map(), keptBytes: 0, readsBelow, ahead: true };
}

/**
 * The non-empty lines of the file's bytes [s, e) — both inside win — as
 * [from, to) offsets from `s`: exactly the pieces `split('\n')` leaves once the
 * empty ones are dropped, the first and the last included whole or not.
 */
function windowLines(win, s, e) {
  const nls = win.nls;
  let i = 0;
  for (let hi = nls.length; i < hi;) {
    const mid = (i + hi) >> 1;
    if (nls[mid] < s) i = mid + 1; else hi = mid;
  }
  const out = [];
  let a = s;
  for (; i < nls.length && nls[i] < e; i++) {
    if (nls[i] > a) out.push([a - s, nls[i] - s]);
    a = nls[i] + 1;
  }
  if (e > a) out.push([a - s, e - s]);
  return out;
}

/**
 * How much further down a window reserves room when it has to grow, as a
 * multiple of what it needs now. Reserved, not touched: the pages of a buffer
 * nobody has written cost nothing, and growing in place is what saves copying
 * (and first-touching) every byte already read at every doubling.
 */
const WINDOW_RESERVE = 16;

/**
 * The most bytes one read window ever holds, and so the largest single
 * allocation a read makes. Real transcripts reach about 1 GB and a request's
 * `offset`/`until` can span all of it; past this a read keeps only the NEWEST
 * WINDOW_MAX_BYTES before its end and reports `truncated`. 64 MiB covers
 * thousands of turns, far more than any page asks for.
 */
const WINDOW_MAX_BYTES = 64 * 1024 * 1024;

/** What windowBytes throws for a read below a window that may not read (windowOf's `readsBelow: false`). */
class WindowShort extends Error {
  constructor(start) {
    super('transcript window: a read below the bytes read ahead');
    this.start = start;
  }
}

/**
 * startsAtBoundary(path, start), answered from win's bytes when it holds the byte before `start`
 * (no open on the loop). A window that may not read (readsBelow: false) throws WindowShort rather
 * than read that byte from the file.
 */
function windowAtBoundary(win, path, start) {
  if (start <= 0) return true;
  if (start - 1 >= win.lo && start - 1 < win.end) return win.cap[start - 1 - win.capLo] === 0x0a;
  if (win.readsBelow === false) throw new WindowShort(start - 1);
  return startsAtBoundary(path, start);
}

/** win's bytes [start, end), reading only what it does not hold yet. */
function windowBytes(win, start, end) {
  if (start < win.lo) {
    if (win.readsBelow === false) throw new WindowShort(start);
    if (start < win.capLo) {
      // Out of room: a bigger buffer, the bytes held so far copied to its end.
      let want = Math.min(win.end, Math.max(win.end - start, (win.end - win.lo) * WINDOW_RESERVE));
      if (want > WINDOW_MAX_BYTES) want = WINDOW_MAX_BYTES;
      if (win.end - start > want) throw new RangeError('transcript window over cap');
      // The bound the allocation itself sits behind. The clamp above already
      // holds it; this check is the one a reader (and the code scanner) sees.
      if (!(want >= 0 && want <= WINDOW_MAX_BYTES)) throw new RangeError('transcript window over cap');
      const next = Buffer.allocUnsafe(want);
      const nextLo = win.end - want;
      win.cap.copy(next, win.lo - nextLo, win.lo - win.capLo);
      win.cap = next;
      win.capLo = nextLo;
    }
    readFully(win.path, win.cap, start - win.capLo, win.lo - start, start);
    const found = [];
    for (let i = start - win.capLo, stop = win.lo - win.capLo; ;) {
      const j = win.cap.indexOf(0x0a, i);
      if (j === -1 || j >= stop) break;
      found.push(win.capLo + j);
      i = j + 1;
    }
    win.nls = win.nls.length ? found.concat(win.nls) : found;
    win.lo = start;
  }
  return win.cap.subarray(start - win.capLo, end - win.capLo);
}

/**
 * Reads `len` bytes at `pos` into buf at `at`. A file that has shrunk under the
 * read leaves ZEROS behind, never what the reused memory held before: the old
 * zero-filled buffer did the same, and it is the bytes after a short read that
 * would otherwise reach a client.
 */
function readFully(path, buf, at, len, pos) {
  const fd = fs.openSync(path, 'r');
  try {
    let got = 0;
    while (got < len) {
      const n = fs.readSync(fd, buf, at + got, len - got, pos + got);
      if (n <= 0) break;
      got += n;
    }
    if (got < len) buf.fill(0, at + got, at + len);
  } finally { fs.closeSync(fd); }
}

/** The record in buf[a, b), which starts at byte `abs` of the file, parsed at most once per read. */
function parseRecord(win, abs, buf, a, b) {
  const hit = win.parsed.get(abs);
  if (hit && hit.len === b - a) return hit.d;
  let d;
  try { d = JSON.parse(buf.toString('utf8', a, b)); } catch { d = UNPARSEABLE; }
  if (win.keptBytes + (b - a) <= win.keep) {
    win.parsed.set(abs, { len: b - a, d });
    win.keptBytes += b - a;
  }
  return d;
}

/** Trims a tool input down to the one field a human would want to see. */
function digestToolInput(input, limit = 400) {
  if (input == null) return '';
  if (typeof input === 'string') return clip(input, limit);
  if (typeof input !== 'object') return String(input);
  const pick = input.command ?? input.file_path ?? input.pattern ?? input.url ??
    input.query ?? input.prompt ?? input.description ?? input.path;
  if (typeof pick === 'string') return clip(pick, limit);
  try { return clip(JSON.stringify(input), limit); } catch { return ''; }
}

/**
 * AskUserQuestion input, reduced to what a card needs. Defensive throughout:
 * this shape belongs to the CLI and may grow fields; a question we cannot parse
 * falls back to the generic tool card rather than a broken one.
 */
function parseAsk(input) {
  if (!input || !Array.isArray(input.questions) || !input.questions.length) return null;
  const questions = [];
  for (const q of input.questions.slice(0, 4)) {
    if (!q || typeof q.question !== 'string' || !q.question.trim()) continue;
    questions.push({
      question: clip(q.question.trim(), 240),
      header: typeof q.header === 'string' ? clip(q.header, 24) : null,
      multiSelect: q.multiSelect === true,
      options: Array.isArray(q.options)
        ? q.options.slice(0, 6).map((o) => clip(
            typeof o === 'string' ? o : (o && o.label) || '', 80,
          )).filter(Boolean)
        : [],
    });
  }
  return questions.length ? { questions } : null;
}

/**
 * Machine-generated text that Claude Code injects into the conversation
 * (background-task notifications, hook output). It is real input to the model
 * but it is not something a person said, so it is shown as a one-line note
 * rather than a message bubble.
 */
function machineText(s) {
  // The bracketed preamble is the newer wrapper around task notifications:
  // "[SYSTEM NOTIFICATION - NOT USER INPUT] …" followed by the tagged element.
  // Without matching it, the whole notification rendered as a message the user
  // supposedly sent.
  // "[Image: original 1530x2048, displayed at 1494x2000. Multiply…]" is the
  // caption Claude Code writes beside an image it ingested — coordinate-mapping
  // instructions for the MODEL. Rendered as a user bubble it reads like the
  // owner recited camera metadata at their own phone.
  // "[Your previous response had no visible output…]" is Claude Code prodding
  // the model after an empty turn. Found in real transcripts on this host; it
  // rendered as a bubble the owner appeared to have typed.
  //
  // Deliberately a list of KNOWN openings rather than "any bracketed line":
  // this app's own attachment markers ("[Attached image at …]") are bracketed
  // too and ARE the user's message, so a blanket rule would silently swallow
  // every photo and file the owner sends.
  // "[Earlier usage-limit notes no longer apply. Continue working normally.
  // Don't mention this to the user.]" is Claude Code's note to the MODEL after
  // a rate-limit window reset (an isMeta user record, 2026-11-02): rendered as a
  // bubble it read as the owner telling Claude to keep quiet.
  return /^\s*(<(task-notification|system-reminder|command-name|command-message|command-args|local-command)|\[SYSTEM NOTIFICATION|\[Image: original \d+x\d+|\[Your previous response|\[Earlier usage-limit notes)/.test(s);
}

// ---- tags, found in one pass -------------------------------------------------
//
// ⚠ LAZY TAG PATTERNS ARE QUADRATIC, OR WORSE, IN THE TEXT THEY ARE GIVEN, and
// that text is a transcript record a model wrote: a background agent's report
// is copied into its parent's transcript word for word. `/<x>[\s\S]*?<\/x>/`
// retries from every opening it finds and scans to the end each time the closer
// is missing, and `/<x>\s*([^<]+?)\s*<\/x>/` backtracks through every split of
// a run of spaces: 2,000 spaces after an unclosed `<command-name>` held the
// event loop 3 s, ten thousand would hold it for minutes, and every transcript
// read (each poll, each tick) starts over. These do the same jobs with indexOf.
// A closer that is not after the first opening is not after any later one.

/**
 * The first `open … close` in [s] as [start, end), or null: what
 * `/<open>[\s\S]*?<close>/` finds. `boundary` adds the `\b` after the opening.
 */
function elementSpan(s, open, close, { boundary = false } = {}) {
  let i = s.indexOf(open);
  while (i >= 0 && boundary && /\w/.test(s.charAt(i + open.length))) i = s.indexOf(open, i + 1);
  if (i < 0) return null;
  const j = s.indexOf(close, i + open.length);
  return j < 0 ? null : [i, j + close.length];
}

/** The text inside the first `open … close` in [s], or null. */
function innerText(s, open, close) {
  const span = elementSpan(s, open, close);
  return span ? s.slice(span[0] + open.length, span[1] - close.length) : null;
}

/**
 * The text inside the first `open … close` with no `<` in it (and, with
 * `nonEmpty`, at least one character), or null: the reading of
 * `/<open>\s*([^<]*?)\s*<close>/`, untrimmed.
 */
function plainInner(s, open, close, { nonEmpty = false } = {}) {
  let i = s.indexOf(open);
  while (i >= 0) {
    const start = i + open.length;
    const lt = s.indexOf('<', start);
    if (lt < 0) return null;
    if (s.startsWith(close, lt) && (!nonEmpty || lt > start)) return s.slice(start, lt);
    i = s.indexOf(open, lt);
  }
  return null;
}

/**
 * [s] with every element of the given kinds removed, earliest first: what
 * `.replace(/<a>[\s\S]*?<\/a>|<b>[\s\S]*?<\/b>/g, '')` leaves.
 * @param pairs [[open, close], …]
 */
function stripElements(s, pairs) {
  const next = pairs.map(([open]) => s.indexOf(open));
  let out = '';
  let at = 0;
  for (;;) {
    let k = -1;
    for (let p = 0; p < pairs.length; p++) {
      if (next[p] >= 0 && next[p] < at) next[p] = s.indexOf(pairs[p][0], at);
      if (next[p] >= 0 && (k < 0 || next[p] < next[k])) k = p;
    }
    if (k < 0) break;
    const [open, close] = pairs[k];
    const j = s.indexOf(close, next[k] + open.length);
    if (j < 0) { next[k] = -1; continue; }
    out += s.slice(at, next[k]);
    at = j + close.length;
  }
  return out + s.slice(at);
}

/**
 * Turns Claude Code's slash-command bookkeeping into something worth reading, or
 * into nothing.
 *
 * Running `/model fable` writes THREE separate `user` records: a caveat telling
 * the model to ignore what follows, the command itself wrapped in tags, and the
 * command's stdout. Rendered verbatim they look like three garbled messages the
 * user never sent — which is exactly how it looked in the app.
 *
 * @returns {{kind: string, text: string}|null} null means "show nothing"
 */
function describeMachineText(s) {
  // Pure plumbing aimed at the model, not at a reader.
  if (/^\s*<local-command-caveat/.test(s)) return null;
  if (/^\s*<system-reminder/.test(s)) return null;

  const cmd = plainInner(s, '<command-name>', '</command-name>', { nonEmpty: true });
  if (cmd !== null) {
    const args = (plainInner(s, '<command-args>', '</command-args>') || '').trim();
    const text = args ? `${cmd.trim()} ${args}` : cmd;
    return { kind: 'command', text: text.trim() };
  }

  const out = innerText(s, '<local-command-stdout>', '</local-command-stdout>');
  if (out !== null) {
    const body = stripAnsiText(out).trim();
    // The `/context` table (2.1.306): a grid of glyphs and a dozen rows that
    // GET /v1/sessions/<name>/context serves parsed. Clipped to 300 characters
    // it is a block of ⛶ with no numbers in it, so it draws nothing here.
    if (/^Context Usage\b/.test(body)) return null;
    return body ? { kind: 'command_result', text: clip(body, 300) } : null;
  }

  // The image-ingestion caption: the Read card above it already says an image
  // was viewed, and coordinate-mapping instructions add nothing for a person.
  if (/^\s*\[Image: original \d+x\d+/.test(s)) return null;

  // A nudge aimed at the model after an empty turn; nothing for a reader to do.
  if (/^\s*\[Your previous response/.test(s)) return null;

  // Claude Code's note to the model after a limit reset: the session's own
  // headroom card says the window reset; this adds nothing a reader can act on.
  if (/^\s*\[Earlier usage-limit notes/.test(s)) return null;

  if (/<task-notification/.test(s) || /^\s*\[SYSTEM NOTIFICATION/.test(s)) {
    // The summary is written for exactly this purpose; use it.
    const sum = innerText(s, '<summary>', '</summary>');
    return { kind: 'system', text: sum !== null ? clip(sum.trim().replace(/\s+/g, ' '), 160) : 'background task reported back' };
  }
  return { kind: 'system', text: 'injected input' };
}

/**
 * The `/context` usage breakdown, when `s` is its `<local-command-stdout>`
 * record: the ANSI stripped, trimmed, and returned whole for a folded card;
 * null when `s` is not that record. It is command OUTPUT, never the owner's
 * words, so it folds like a compaction summary even when Claude Code
 * attributes the locally-run command to the human who typed it
 * (origin.kind 'human'), and is shown rather than dropped when it is not.
 */
function contextBreakdownBody(s, { meta = true } = {}) {
  const out = innerText(s, '<local-command-stdout>', '</local-command-stdout>');
  if (out === null) {
    if (!meta) return null;
    // ⚠ THE MARKDOWN TWIN (Claude Code 2.1.316, 2026-11-02): `/context` is now
    // recorded TWICE - the terminal table above, and right after it an isMeta
    // user record with no wrapper at all, the same figures as a Markdown table
    // starting "## Context Usage". With no rule for it, that 9 KB table
    // rendered as a message the owner had sent. It is the same card.
    const md = String(s || '').trim();
    return /^## Context Usage\b/.test(md) ? md : null;
  }
  const body = stripAnsiText(out).trim();
  return /^Context Usage\b/.test(body) ? body : null;
}

/**
 * Pushes the `/context` card, or - when the previous event IS that card (the
 * terminal copy and its Markdown twin arrive back to back) - gives the card the
 * Markdown body instead of drawing it twice. The Markdown is the better read.
 */
function pushContextCard(out, seqRef, ts, sidechain, body) {
  const last = out.events[out.events.length - 1];
  if (last && last.fold === 'context' && last.kind === 'system') {
    last.body = clip(body, FOLD_MAX);
    return;
  }
  seqRef.seq += 1;
  out.events.push({ seq: seqRef.seq, kind: 'system', ts, sidechain, text: 'Context usage', body: clip(body, FOLD_MAX), fold: 'context' });
}

/**
 * Whether a `user` record is content a TOOL pushed back into the conversation
 * rather than anything a person sent.
 *
 * A skill — invoked by the `Skill` tool, by a slash command that is backed by
 * one, or auto-loaded — has its ENTIRE instruction body written into the
 * transcript as a `user` record, and nothing in the text marks it: it opens
 * with "Base directory for this skill: …" or straight into the skill's own
 * prose, so every machine-text heuristic in this file sails past it and it
 * rendered as a multi-KB message the owner appeared to have typed. That is the
 * complaint this function answers ("the skill is being printed in the session
 * chat tab as a message from the user").
 *
 * `sourceToolUseID` is the record naming the tool call it came out of, and it
 * is exact: across all 891 transcripts on this host, every one of the 65
 * records carrying it is a Skill body, all 65 are `type: 'user'` with
 * `isMeta: true`, and no other record carries the field at all. Keyed on the
 * field rather than on `isMeta`, which is far broader — an image caption, a
 * `/model` caveat and a resumed session's "Continue from where you left off"
 * are all `isMeta` too, and two of those the reader must keep showing.
 */
function injectedByTool(d) {
  return typeof d.sourceToolUseID === 'string' && d.sourceToolUseID !== '';
}

/**
 * Whether a record is one the CLI recorded as actually coming from the person.
 *
 * `origin.kind === 'human'` accompanies `promptSource` "typed"/"queued"/
 * "suggestion_accepted" and appears on nothing the CLI writes for itself: of
 * the 459 machine-text records on this host (command plumbing, task
 * notifications, image captions) not one carries it. So it settles the
 * otherwise-unanswerable case — a person who literally types "<command-name>"
 * into the chat gets their message, while the CLI's identical-looking
 * bookkeeping still collapses to a chip.
 *
 * Absent from older transcripts, where it reads as false and the content
 * heuristic decides exactly as it did before. That is the safe direction: with
 * no evidence of a human, injected wins.
 */
function typedByHuman(d) {
  return !!(d && d.origin && d.origin.kind === 'human');
}

/**
 * Whether a `user` record is Claude Code's ECHO of a background-task
 * notification it has ALREADY written as a queue record.
 *
 * A task-notification is written twice. First as a `queue-operation` enqueue
 * carrying the `<task-notification>` element; then — only when the queue drains
 * into a Claude that has gone idle — as an ordinary `user` record carrying the
 * same element about 40 ms later. Both drew a note, which is the pairs of
 * identical `system` events the phone review found: same `ts`, same text,
 * adjacent `seq`, twice per finished agent and twice per background command.
 *
 * Keyed on `origin.kind`, the structural tell `peerNote` and `injectedByTool`
 * are keyed on, because the echo has to be told apart from machine text that
 * never went through the queue at all — a slash command, an image caption, a
 * harness nudge — which is the ONLY copy there is and must keep rendering.
 * Exact on this host: of 955 transcripts, 386 `user` records carry
 * `origin.kind === 'task-notification'`, every one of them has an identical
 * enqueue above it, and they are exactly the 386 records whose text opens
 * `<task-notification` — the field and the shape never disagree.
 */
function notificationEcho(d) {
  return !!(d && d.origin && d.origin.kind === 'task-notification');
}

// ------------------------------------------------- another Claude session
//
// Claude Code 2.1.258 lets one session message another: `SendMessage` travels
// process-to-process over `/tmp/cc-socks/<pid>.sock`, identity kernel-verified
// by peer credentials, and AUTO-TRIGGERS A TURN in the recipient with no
// keypress. On this side it lands as three records in a row — a `queue-operation`
// enqueue whose content is a `<cross-session-message …>` element, a `dequeue`
// about 40 ms later, and a `type:"user"` record carrying the same element inside
// a longer safety preamble, with `isMeta:true`, `promptSource:"system"`,
// `userType:"external"` and an `origin:{kind:"peer", name, verifiedPeerPid, …}`.
//
// ⚠ UNTIL NOW BOTH OF THOSE RENDERED AS THE OWNER'S OWN MESSAGES — two bubbles
// for one peer message, the second one carrying the whole "this came from
// another Claude session" paragraph as if the owner had recited it. The same
// family as the skill-body bug, and worse on a Projects surface, where the
// sessions talk to each other constantly and nothing else distinguishes a
// teammate's request from an instruction the person gave.
//
// Keyed STRUCTURALLY on `origin.kind === 'peer'` rather than on the text, for
// the reason `injectedByTool` is keyed on `sourceToolUseID`: the preamble is
// English that a person could type, and the field is written by the harness.
// The queue record has no `origin` to key on, so it is matched on the element
// itself — which is also what pairs the two records, since the enqueue's content
// is exactly the element the `user` record embeds.

/** The `<cross-session-message …>…</cross-session-message>` element (elementSpan). */
const CROSS_TAG = ['<cross-session-message', '</cross-session-message>'];

/**
 * A subagent's report, `<agent-message from="…">…</agent-message>`, with no
 * cross-session wrapper. Its QUEUE copy carries the bare element (the `user`
 * record a moment later says "Another Claude session sent a message:" before
 * it), so it matched nothing here and was drawn as a raw bubble beside the note.
 */
const AGENT_TAG = ['<agent-message', '</agent-message>'];

/** The first element of [tag] in [s] as {text, index}, or null. */
function firstElement(s, [open, close]) {
  const span = elementSpan(s, open, close, { boundary: true });
  return span ? { text: s.slice(span[0], span[1]), index: span[0] } : null;
}

/** The largest peer or summary body sent for a folded card; past it, clipped. */
const FOLD_MAX = 200_000;

// A long paste into Claude Code's prompt is stored wrapped:
//   <pasted_content id="d842">\n…\n</pasted_content id="d842">\n
// The id is four hex digits, repeats across messages, and the closer names its
// opener's, which is what keeps a paste that QUOTES the tag from closing early.
// The clients fold the block into a card; text that is a title or a label
// wants the words without the markup.
const PASTE_OPEN = '<pasted_content id="';
const PASTE_CLOSE = '</pasted_content id="';

/**
 * The id of the paste tag whose literal ends at `at` — 1 to 32 characters that
 * are neither a quote nor a newline, then `">` — and where the tag ends; null
 * when what follows the literal is not that.
 */
function pasteTag(s, at) {
  const lim = Math.min(s.length, at + 33);
  let k = at;
  while (k < lim && s[k] !== '"' && s[k] !== '\n') k++;
  if (k === at || k === lim || s[k] !== '"' || s[k + 1] !== '>') return null;
  return { id: s.slice(at, k), end: k + 2 };
}

/**
 * The text with every paste unwrapped: the pasted words stay, the tags go.
 *
 * Left to right, a block is an opener, one optional newline, the body up to the
 * FIRST closer naming the same id (less one newline right before that closer),
 * the closer, and one optional newline; it becomes its body and a newline.
 * Scanning resumes after the closer, so a block inside another one's body is
 * left as it is, and an opener with no closer after it is left as text.
 *
 * ⚠ A SCAN, NOT A REGEX. This was one backreferenced regex with a lazy body,
 * and that restarts at every opener: a text of many openers whose closer never
 * comes walked to the end once per opener, which is quadratic, and a check that
 * both literals occur somewhere does not stop it — one stray closer is enough.
 * Here every closer is indexed by id in one pass, and each id's cursor only
 * moves forward, so the cost is linear in the text whatever it holds.
 */
function unwrapPasted(t) {
  const s = String(t || '');
  if (!s.includes(PASTE_OPEN) || !s.includes(PASTE_CLOSE)) return s;
  const closers = new Map();   // id -> { at: [closer offsets, ascending], next }
  for (let at = s.indexOf(PASTE_CLOSE); at >= 0; at = s.indexOf(PASTE_CLOSE, at + 1)) {
    const tag = pasteTag(s, at + PASTE_CLOSE.length);
    if (!tag) continue;
    let c = closers.get(tag.id);
    if (!c) closers.set(tag.id, (c = { at: [], next: 0 }));
    c.at.push(at);
  }
  let out = '';
  let copied = 0;              // s[0, copied) is already in `out`
  let at = s.indexOf(PASTE_OPEN);
  while (at >= 0) {
    const tag = pasteTag(s, at + PASTE_OPEN.length);
    const c = tag && closers.get(tag.id);
    if (c) {
      const body = s[tag.end] === '\n' ? tag.end + 1 : tag.end;
      // Openers of one id are met in order and their bodies start in order, so
      // a closer before this body can never pair with a later opener either.
      while (c.next < c.at.length && c.at[c.next] < body) c.next++;
      if (c.next < c.at.length) {
        const close = c.at[c.next];
        const bodyEnd = close > body && s[close - 1] === '\n' ? close - 1 : close;
        let end = close + PASTE_CLOSE.length + tag.id.length + 2;
        if (s[end] === '\n') end++;
        out += s.slice(copied, at) + s.slice(body, bodyEnd) + '\n';
        copied = end;
        at = s.indexOf(PASTE_OPEN, end);
        continue;
      }
    }
    at = s.indexOf(PASTE_OPEN, at + 1);
  }
  return out + s.slice(copied);
}

/** The peer's own words, with the subagent wrapper (if any) taken off. */
function peerBody(raw) {
  const s = String(raw || '');
  const inner = /<agent-message\b[^>]*>([\s\S]*?)<\/agent-message>/.exec(s);
  let body = inner ? inner[1] : s.replace(/<\/?cross-session-message\b[^>]*>/g, '');
  // A subagent's hand-back opens with the harness's one-line frame ("[Subagent
  // hand-back] The text below is the final report … The report follows:") and
  // indents every line of the report by two spaces. Read back as is, the frame
  // was the preview line of every report and the indent made a four-space list
  // into a code block. Display only: nothing here decides who sent it.
  const frame = /^\s*\[Subagent hand-back\][^\n]*\n/.exec(body);
  if (frame) body = body.slice(frame[0].length).replace(/^ {2}/gm, '');
  return body.trim();
}

/**
 * The harness's own idle notice — the completion signal a lead waits on when it
 * sends work with `notify_when_idle`.
 *
 * It arrives as a `user` record with `isMeta` and `promptSource:"system"` and NO
 * `origin` at all (it is harness-generated, not a peer message), so it has to be
 * recognised by its opening, which the CLI writes verbatim. Included here
 * because on a project surface these are most of the traffic: a lead running
 * four members gets one per finished task, and drawn as owner bubbles they read
 * as the person narrating their own cluster back to themselves.
 */
const IDLE_NOTICE_RE = /^\s*\[Cross-session idle notice\]\s*"([^"]+)"/;
const IDLE_DETAIL_RE = /«([^»]*)»/;

/**
 * ─── A PROJECT MESSAGE THE DAEMON RELAYED ──────────────────────────────────
 *
 * ⚠ M1 (round-2 review, 2026-09-19). `POST /v1/projects/:id/message` is the
 * button a person presses to put one member's words in another member's pane.
 * It does not travel Claude Code's native peer channel — appd PASTES a frame —
 * so the record it leaves behind is a plain `user` one with no `origin`, and
 * `peerNote` above, which keys structurally on `origin.kind === 'peer'`, had
 * nothing to recognise. The member's transcript therefore drew the owner's relay
 * as the member's OWN bubble, safety paragraph and all:
 *
 *   {"seq":17,"kind":"user","text":"[Huginn] Relayed message from rv-proj/lead
 *    (a peer session, not your owner):\nPEER-PING …"}
 *
 * The 3.4.0 changelog claimed the opposite of this route specifically. So the
 * frame is recognised by its header, and the header now carries the project.
 *
 * ⚠ THE 3.5.x HEADER IS STILL MATCHED. Transcripts written before the project
 * clause existed are on disk and will be read; they produce the same system note
 * with `project.id`/`project.name` null rather than a user bubble.
 */
const RELAY_HEAD_RE = new RegExp(
  '^\\s*\\[Huginn\\] Relayed message from (.+?)'
  + '(?: in project "([^"]*)" ([0-9a-fA-F][0-9a-fA-F-]{7,63}))?'
  + ' \\(a peer session, not your owner\\):[ \\t]*\\r?\\n',
);
/** The closing bookkeeping line, which is for the model and not for the reader. */
const RELAY_TAIL_RE = /\n\[End of message from [^\]]*\]\s*$/;

function projectRelayNote(text) {
  const s = String(text || '');
  const head = RELAY_HEAD_RE.exec(s);
  if (!head) return null;
  const from = head[1];
  const body = s.slice(head[0].length).replace(RELAY_TAIL_RE, '').trim();
  return {
    key: head[0].trim(),
    text: body ? `Message from ${from}: ${clip(body, 300)}` : `Message from ${from}`,
    // The same `peer` shape the native channel produces, so a client written
    // against 3.4.0 draws this note without knowing the route exists.
    peer: { name: from, sessionId: null, pid: null },
    project: { id: head[3] || null, name: head[2] || null, from },
  };
}

/**
 * The one-line note a peer record becomes, or null if this is not one.
 *
 * `peerIds` maps a verified peer PID to that session's Claude session id. The
 * record cannot say it itself — the address of record is the socket path — and
 * the only thing that can answer it is the daemon's native-registry reader,
 * which has no business being called from a pure tail parser. Absent, the id is
 * null and clients label from the NAME, which is what the spike says to do
 * anyway (the `@handle` spelling slugifies `/` to `-`, so the rendered preview
 * is not the identity).
 */
function peerNote(d, text, peerIds) {
  // appd's own relay first: it is the only one of the three that is recognised
  // by its text alone, and the `user` record it produces carries no origin for
  // the structural rule below to key on.
  const relay = projectRelayNote(text);
  if (relay) return relay;
  const origin = d && d.origin;
  if (origin && origin.kind === 'peer') {
    const name = typeof origin.name === 'string' && origin.name ? origin.name : 'another session';
    const element = firstElement(String(text || ''), CROSS_TAG)?.text || firstElement(String(text || ''), AGENT_TAG)?.text || '';
    const body = peerBody(origin.body || element);
    const pid = Number(origin.verifiedPeerPid) || null;
    return {
      key: element ? pairText(element) : null,   // as peerNoteFromQueue keys it: hop-chain-blind
      text: body ? `Message from ${name}: ${clip(body, 300)}` : `Message from ${name}`,
      // The whole message, for a client that folds it into a card (2026-10-17:
      // the note clipped at 300 characters was the only way to read a report).
      body: body ? clip(body, FOLD_MAX) : null,
      peer: { name, sessionId: (pid && peerIds && peerIds.get(pid)) || null, pid },
    };
  }
  const idle = IDLE_NOTICE_RE.exec(String(text || ''));
  if (idle) {
    const detail = IDLE_DETAIL_RE.exec(String(text || ''));
    return {
      key: String(text || '').trim(),
      text: detail && detail[1] ? `${idle[1]} is idle — ${clip(detail[1], 200)}` : `${idle[1]} is idle`,
      peer: { name: idle[1], sessionId: null, pid: null },
    };
  }
  return null;
}

/** The same note, from the QUEUE record that lands ~90 ms before the user one. */
function peerNoteFromQueue(content, peerIds) {
  const s = String(content || '');
  const block = firstElement(s, CROSS_TAG);
  if (block) {
    const name = /from-name="([^"]*)"/.exec(block.text);
    const pid = /from="uds:[^"]*?\/(\d+)\.sock"/.exec(block.text);
    const body = peerBody(block.text);
    const who = (name && name[1]) || 'another session';
    return {
      // Hop-chain-blind (lib/ccqueue.js pairText): Claude Code writes the
      // attribute on a peer message's enqueue and not on its remove, and the
      // two must find one note. peerNote keys the `user` record the same way.
      key: pairText(block.text),
      text: body ? `Message from ${who}: ${clip(body, 300)}` : `Message from ${who}`,
      body: body ? clip(body, FOLD_MAX) : null,
      peer: {
        name: who,
        sessionId: (pid && peerIds && peerIds.get(Number(pid[1]))) || null,
        pid: pid ? Number(pid[1]) : null,
      },
    };
  }
  // A subagent's report: the bare element. Its name comes with the `user`
  // record that follows (origin.name), which then relabels this note.
  const agent = firstElement(s, AGENT_TAG);
  if (agent && agent.index <= 2) {
    const body = peerBody(agent.text);
    const who = 'a subagent';
    return {
      key: agent.text,
      text: body ? `Message from ${who}: ${clip(body, 300)}` : `Message from ${who}`,
      body: body ? clip(body, FOLD_MAX) : null,
      peer: { name: who, sessionId: null, pid: null },
    };
  }
  return peerNote({}, s, peerIds);
}

/**
 * The skill name to put on a chip, from the injected body when the `Skill` call
 * it came from is not in this window. Project skills open with their own
 * directory, whose last segment is the name; bundled ones ("artifact-design")
 * carry no marker at all and get a generic label rather than a guess.
 */
function skillNameFromBody(s) {
  const m = /^\s*Base directory for this skill:\s*(\S+)/.exec(String(s || ''));
  if (!m) return '';
  const seg = m[1].replace(/\/+$/, '').split('/').pop();
  return seg && seg !== '.' ? seg : '';
}

/**
 * Whatever the user actually wrote in a record that also carries command
 * plumbing. Dropping a record wholesale because it STARTS with a machine tag
 * would silently swallow a real message if the two were ever concatenated —
 * the worst failure this file can have, and cheap to rule out.
 */
/**
 * Removes every `[<prefix>…]` note from [s] - with [shape], only those whose text
 * right after the prefix matches it (a sticky regex) - by indexOf, in time linear
 * in [s]. A `[^\]]*` regex would rescan to the end of the text from every
 * unclosed opening: quadratic in text a model writes (transcript-tags-linear).
 * An opening with no `]` anywhere after it ends the scan, since none can close.
 */
function stripBracketNotes(s, prefix, shape) {
  let out = '';
  let from = 0;
  for (;;) {
    const at = s.indexOf(prefix, from);
    if (at < 0) break;
    const end = s.indexOf(']', at + prefix.length);
    if (end < 0) break;
    if (shape) shape.lastIndex = at + prefix.length;
    if (shape && !shape.test(s)) {
      out += s.slice(from, at + prefix.length);
      from = at + prefix.length;
      continue;
    }
    out += s.slice(from, at);
    from = end + 1;
  }
  return out + s.slice(from);
}

function humanRemainder(s) {
  let t = stripElements(String(s), [['<local-command-caveat>', '</local-command-caveat>']]);
  t = stripElements(t, [['<local-command-stdout>', '</local-command-stdout>']]);
  t = stripElements(t, [['<command-name>', '</command-name>'], ['<command-message>', '</command-message>'],
    ['<command-args>', '</command-args>']]);
  // The bracketed preamble FIRST, while its terminating tag still exists —
  // stripped after the element it would run to end-of-string and eat any real
  // message concatenated behind the notification.
  t = t.replace(/\[SYSTEM NOTIFICATION - NOT USER INPUT\][\s\S]*?(?=<task-notification|$)/g, '');
  // Then the WHOLE element, not just its tags: stripping tags alone left the
  // inner task-id/summary text to render as a message the user supposedly wrote.
  t = stripElements(t, [['<task-notification>', '</task-notification>']]);
  t = stripElements(t, [['<system-reminder>', '</system-reminder>']]);
  // The two bracketed notes describeMachineText DROPS. Left here they came back
  // as the "human remainder" and rendered as a message the owner typed: the
  // caption Claude Code writes after it reads an image ("[Image: original
  // 1536x2048, displayed at …. Multiply coordinates by 1.02 …]", an `isMeta`
  // user record of its own) showed under every attached photo (2026-10-31).
  t = stripBracketNotes(t, '[Image: original ', /\d+x\d+/y);
  t = stripBracketNotes(t, '[Your previous response', null);
  t = stripBracketNotes(t, '[Earlier usage-limit notes', null);
  // Stray tags. Only text up to the last `>` can hold one, and an opening past
  // it would scan to the end of the string for a `>` that is not there.
  const gt = t.lastIndexOf('>');
  const stripped = (t.slice(0, gt + 1).replace(/<\/?(task-notification|system-reminder)[^>]*>/g, '')
    + t.slice(gt + 1)).trim();
  // Short leftovers are tag debris, not prose.
  return stripped.length >= 12 ? stripped : '';
}

const ESC_RE = /\u001B\[[0-9;?]*[a-zA-Z]/g;
function stripAnsiText(s) { return String(s).replace(ESC_RE, ''); }

function clip(s, n) {
  s = String(s);
  return s.length > n ? s.slice(0, n) + '…' : s;
}

/** Text out of a content field that may be a string or a block array. */
function textOf(content) {
  if (typeof content === 'string') return content;
  if (!Array.isArray(content)) return '';
  return content
    .filter((b) => b && typeof b === 'object' && b.type === 'text' && typeof b.text === 'string')
    .map((b) => b.text)
    .join('\n');
}

/**
 * Workflow scripts start with `export const meta = {name: '...'}`. Pulling the
 * name out turns an opaque 4KB script blob into a legible card title.
 */
function workflowName(script) {
  if (typeof script !== 'string') return null;
  const m = /name:\s*['"`]([^'"`]{1,80})['"`]/.exec(script);
  return m ? m[1] : null;
}

/**
 * @returns {{events: Array, nextOffset: number, truncated: boolean, title: string|null,
 *            permissionMode: string|null, model: string|null, gitBranch: string|null,
 *            cwd: string|null, lastActivityTs: number|null}}
 */
/**
 * Whether a byte offset sits immediately after a newline, i.e. at the start of a
 * whole record. One byte read; cheaper than being wrong.
 */
function startsAtBoundary(path, start) {
  if (start <= 0) return true;
  let fd;
  try {
    fd = fs.openSync(path, 'r');
    const b = Buffer.alloc(1);
    fs.readSync(fd, b, 0, 1, start - 1);
    return b[0] === 0x0a;
  } catch { return false; } finally {
    if (fd !== undefined) { try { fs.closeSync(fd); } catch { } }
  }
}

// QUEUE_DISCARD_REASONS (the `remove` reasons that are not deliveries) lives in lib/ccqueue.js,
// shared with the queue tracker.

/**
 * Whether a queue record took a waiting message out WITHOUT delivering it.
 *
 * Edit and Delete press Up in the pane, and Up pulls the person's waiting
 * messages back into the input — one `popAll` record each, oldest first; the
 * ones that should stay are typed back as NEW enqueues. Selecting one queued
 * message pulls only that one (`popOne`). A pulled message was never delivered
 * and never will be, so it is no longer a message at all: not waiting, not sent.
 */
function leftUndelivered(d) {
  return d.operation === 'popAll' || d.operation === 'popOne'
    || (d.operation === 'remove' && QUEUE_DISCARD_REASONS.has(d.reason));
}

const QUEUE_OP = Buffer.from('queue-operation');
const SCAN_CHUNK = 4 * 1024 * 1024;

/**
 * Which of a history page's still-queued messages a record BELOW the page
 * accounted for: the first `remove`, `popAll` or `popOne` of the same text (the
 * queue gives copies up oldest first), or any `dequeue`, which drains everything
 * waiting. Delivered, the page below draws it; pulled back out, nothing does,
 * because it was never sent. Either way this page must not call it waiting.
 *
 * Reads forward from `from` only as far as it takes to account for every one of
 * them, and parses only the lines that are queue records — the rest of a long
 * session is tool output, and a page should not pay for parsing it.
 *
 * `win`, the page's window: one read ahead past the page (windowOf's, holding
 * [from, to): a small file read whole, off the loop) gives the bytes, and
 * nothing is read. One that may not read (readsBelow: false) and does not hold
 * them throws WindowShort, for its caller to have the page read elsewhere.
 */
function deliveredBelow(path, from, to, queued, win = null) {
  const waiting = new Map();
  for (const [content, evs] of queued) if (evs.length) waiting.set(content, evs.slice());
  const done = new Set();
  // What the whole lines of `chunk` account for; a line its end cuts is still
  // being written, or is carried into the next chunk.
  const scan = (chunk) => {
    for (let at = 0; waiting.size;) {
      const hit = chunk.indexOf(QUEUE_OP, at);
      if (hit === -1) break;
      const lineEnd = chunk.indexOf(0x0a, hit);
      if (lineEnd === -1) break;                   // still being written: the carry has it
      const lineStart = chunk.lastIndexOf(0x0a, hit) + 1;
      at = lineEnd + 1;
      let d;
      try { d = JSON.parse(chunk.toString('utf8', lineStart, lineEnd)); } catch { continue; }
      if (!d || d.type !== 'queue-operation') continue;
      if (d.operation === 'dequeue') {
        for (const evs of waiting.values()) for (const ev of evs) done.add(ev);
        waiting.clear();
      } else if (d.operation === 'remove' || d.operation === 'popAll' || d.operation === 'popOne') {
        const content = typeof d.content === 'string' ? d.content : '';
        const evs = waiting.get(content);
        if (evs) {
          done.add(evs.shift());
          if (!evs.length) waiting.delete(content);
        }
      }
    }
  };
  if (win && from >= win.lo && to <= win.end) {
    if (from < to) scan(win.cap.subarray(from - win.capLo, to - win.capLo));
    return done;
  }
  if (win && win.readsBelow === false) throw new WindowShort(from);
  let fd;
  try { fd = fs.openSync(path, 'r'); } catch { return done; }
  try {
    let pos = from;
    let carry = Buffer.alloc(0);
    while (pos < to && waiting.size) {
      const buf = Buffer.alloc(Math.min(SCAN_CHUNK, to - pos));
      const n = fs.readSync(fd, buf, 0, buf.length, pos);
      if (n <= 0) break;
      pos += n;
      const chunk = carry.length ? Buffer.concat([carry, buf.subarray(0, n)]) : buf.subarray(0, n);
      scan(chunk);
      const lastNl = chunk.lastIndexOf(0x0a);
      carry = Buffer.from(lastNl === -1 ? chunk : chunk.subarray(lastNl + 1));
    }
  } finally { try { fs.closeSync(fd); } catch { } }
  return done;
}

const DRAIN_LOOKBACK_BYTES = 256 * 1024;

/**
 * The queue drain just above `start` whose echoes may still be arriving: the
 * last `dequeue` before `start`, unless an assistant record of the turn it fed
 * (stamped at or after it) has followed it since. Null when there is none.
 *
 * Bounded: an echo lands a second or two behind its drain, behind at most a few
 * records the old turn flushed late, so a drain further up than
 * DRAIN_LOOKBACK_BYTES is not one this window can be the rest of.
 *
 * `win`, the read's window: bytes it holds are taken from it, not read again (P10b: a page
 * whose bytes were read off the loop reads nothing on it). A window that may not read
 * (windowOf's `readsBelow: false`) throws WindowShort for bytes it does not hold, as
 * windowBytes does; its caller reads them elsewhere.
 */
function drainAbove(path, start, win = null) {
  if (!(start > 0)) return null;
  const from = Math.max(0, start - DRAIN_LOOKBACK_BYTES);
  let buf;
  if (win && from >= win.lo && start <= win.end) {
    buf = win.cap.subarray(from - win.capLo, start - win.capLo);
  } else if (win && win.readsBelow === false) {
    throw new WindowShort(from);
  } else {
    let fd;
    try {
      fd = fs.openSync(path, 'r');
      buf = Buffer.alloc(start - from);
      buf = buf.subarray(0, fs.readSync(fd, buf, 0, buf.length, from));
    } catch { return null; } finally {
      if (fd !== undefined) { try { fs.closeSync(fd); } catch { } }
    }
  }
  // The first line is a fragment unless the read began at the top of the file.
  const first = from > 0 ? buf.indexOf(0x0a) + 1 : 0;
  if (from > 0 && first === 0) return null;
  let drain = null;
  for (let a = first; a < buf.length;) {
    let b = buf.indexOf(0x0a, a);
    if (b === -1) b = buf.length;
    const at = a;
    a = b + 1;
    if (b === at) continue;
    // Only a dequeue and an assistant record decide anything here: a record that
    // names any other type first is skipped unread (see [leadingType]).
    const t = leadingType(buf, at, b);
    if (t !== null && t !== 'queue-operation' && t !== 'assistant') continue;
    let d;
    try { d = JSON.parse(buf.toString('utf8', at, b)); } catch { continue; }
    const tsMs = d.timestamp ? Date.parse(d.timestamp) || null : null;
    if (d.type === 'queue-operation' && d.operation === 'dequeue') drain = { tsMs };
    else if (drain && d.type === 'assistant'
      && (drain.tsMs === null || tsMs === null || tsMs >= drain.tsMs)) drain = null;
  }
  return drain;
}

function readTranscript(path, { offset = null, limit = 400, until = null, peerIds = null, _resuming = null, _win = null, _from = null } = {}) {
  // A window-size probe (below) reads the file as the open that asked for it saw
  // it: one stat, one end, and the bytes already read.
  const st = _win ? _win.st : fs.statSync(path);
  // Where this window ENDS. Normally the end of the file; `until` walks backwards
  // into history instead, and is how a reader gets the part of a conversation the
  // tail cut off. Pass the PREVIOUS window's `windowStart` and the two abut
  // exactly — no overlap to dedupe, no gap to notice — because a windowStart is
  // always a record boundary.
  let end = until == null ? st.size : Math.max(0, Math.min(until, st.size));
  let start = offset;
  let truncated = false;
  // Is the caller RESUMING a tail it has already read, or opening cold?
  //
  // It changes what an orphaned `remove` means (see the queue-operation case).
  // `_resuming` exists because the cold-open windowing below calls this function
  // recursively WITH an offset to probe window sizes; those probes are still
  // part of a cold open and must not be classified as resumption.
  const resuming = _resuming != null
    ? _resuming
    : (offset != null && offset >= 0 && offset <= st.size);
  // A RESUMING read (a valid offset) is a continuation: the reader appends what it
  // gets after what it holds, so skipping ahead would leave a silent hole. Cap the
  // window's END instead; the partial-final-line rule below then hands back the
  // last newline inside it as nextOffset, and the reader catches up over a few
  // polls. (The tail and `until` paths clamp the START instead, see below.)
  let forwardCapped = false;
  if (!_win && resuming && start != null && start >= 0 && start <= st.size
    && end - start > WINDOW_MAX_BYTES) {
    end = start + WINDOW_MAX_BYTES;
    forwardCapped = true;
  }
  const win = _win || openWindow(path, st, end);
  // A history page a reader asked for (`until` alone), as opposed to a window-size
  // probe below or a read that resumes: the one read that may step over a record no
  // window can hold (see the step further down). `_from` is the same page built
  // again from a later record boundary, when the first build sent too much (pageCut).
  // Its window may be one a caller read ahead (windowOf's `ahead`: a small file read
  // whole, off the loop), which it pages up in as in its own; a probe's never does.
  //
  // It starts where ONE pass backwards over the records above `end` stopped,
  // at about HISTORY_PAGE_BYTES of events or `limit` of them (historyStart). It
  // used to try window sizes like the tail below, building the page once per
  // size, toward a 64 MB window of records it never shows.
  let pagingUp = false;
  if ((start == null || start < 0 || start > st.size) && until != null && _resuming == null && (!_win || _win.ahead || _from != null)) {
    pagingUp = true;
    // The pass parses each record it walks once and the build takes it from the
    // cache: kept up to the window (at most WINDOW_MAX_BYTES), not PARSED_KEEP_BYTES,
    // past which a page whose records pass 24 MB parsed them all twice.
    win.keep = WINDOW_MAX_BYTES;
    start = _from != null ? _from : historyStart(path, win, end, limit);
    truncated = start > 0;
  }
  if (start == null || start < 0 || start > st.size) {
    // Tail by EVENTS, not by a fixed byte count. A transcript row that Read an
    // image carries the whole image as base64 — megabytes per photo — so a
    // fixed window measured in bytes holds an arbitrary, sometimes zero, number
    // of turns. Measured on a real chat: two photos made the file 2.1MB, the
    // 256KB tail started mid-turn-2, and the app rendered the second exchange
    // only — which read, from the phone, as sending a photo having DELETED the
    // conversation above it. The window doubles until it holds a useful number
    // of events or spans the whole file.
    let size = TAIL_BYTES;
    for (;;) {
      if (size > WINDOW_MAX_BYTES) size = WINDOW_MAX_BYTES;
      start = Math.max(0, end - size);
      truncated = start > 0;
      if (start === 0) break;
      const probe = readTranscript(path, { offset: start, limit, until, peerIds, _resuming: false, _win: win });
      // A TAIL only has to be worth showing — MIN_TAIL_EVENTS distinguishes "a
      // screenful of conversation" from "half a base64 blob", and reading more
      // than that costs a phone bytes it did not ask for. A HISTORY page is the
      // opposite: it was asked for explicitly, and stopping at twelve events
      // would make walking back through a long session a hundred round trips.
      const want = until == null ? Math.min(limit, MIN_TAIL_EVENTS) : limit;
      if (probe.events.length >= want || size >= WINDOW_MAX_BYTES) break;
      size *= 2;
    }
  }

  // A window never spans more than WINDOW_MAX_BYTES: a request whose offset
  // reaches further back gets the newest bytes instead, as a tail would.
  let clamped = false;
  if (end - start > WINDOW_MAX_BYTES) {
    start = end - WINDOW_MAX_BYTES;
    truncated = true;
    clamped = true;
  }

  const buf = end > start ? windowBytes(win, start, end) : Buffer.alloc(0);

  // The records are found and measured on the RAW BYTES, and only the ones that
  // are read get decoded. A newline is one byte in UTF-8 and never part of a
  // multi-byte character, so these are the cuts `text.split('\n')` made.
  let consumed = buf.length;
  let usable = buf.length;
  // A concurrent writer can leave a partial final line; leave it for next time.
  // Only at the LIVE end of the file — a window that stops at `until` ends on a
  // record boundary we chose, so there is nothing half-written down there.
  // Except a RESUMING read whose `until` falls inside a record (a client reading
  // forward a page's worth of bytes): it ends at the last whole record, exactly as
  // the forward cap does, and nextOffset says where. A record cut there would be
  // half in this page and half in the next, and in neither.
  const midRecord = until != null && resuming && buf.length > 0 && buf[buf.length - 1] !== 0x0a;
  if (until != null && !forwardCapped && !midRecord) {
    if (buf.length === 0 && offset != null) return emptyResult(start, truncated);
  } else {
    const lastNl = buf.lastIndexOf(0x0a);
    if (lastNl === -1) {
      if (forwardCapped) {
        // One record longer than the whole window. It is SKIPPED, the way a cold
        // open never shows one either: find its newline in bounded chunks (never one
        // big allocation), put nextOffset past it and carry on with what follows.
        // Backlog: a forward read over a run of records each over the window
        // recurses through all of them (six 70 MB records read 420 MiB, ~385 MiB
        // alive at once). Known, the same before paging up stepped over records.
        const nl = nextNewlineAfter(path, end);
        if (nl === -1) return emptyResult(start, truncated);   // still being written
        return readTranscript(path, { offset: nl + 1, limit, until, peerIds, _resuming: true });
      }
      if (offset != null) return emptyResult(start, truncated);
    } else if (lastNl !== buf.length - 1) {
      // In BYTES, off the buffer — never `Buffer.byteLength` of the decoded text.
      // A tail window is a byte count and lands where it lands, including inside a
      // multi-byte character, and `toString('utf8')` turns each stray continuation
      // byte into U+FFFD: three bytes where the file has one. Measuring the
      // decoded string therefore overshot by two bytes per stray byte, `nextOffset`
      // landed INSIDE the next record, and that record's line failed JSON.parse and
      // vanished from the live view until a cold reload — always the newest record,
      // which is the one the reader opened the session to watch. Same byte-wise
      // pattern `copyTranscriptForArchive` already uses.
      consumed = lastNl + 1;
      usable = consumed;
    }
  }
  // [from, to) of each non-empty line, as offsets into buf.
  let lines = end > start ? windowLines(win, start, start + usable) : [];
  // Where the records below actually START, which is not `start` when the window
  // opened mid-record. This is what a reader pages backwards with: hand it back
  // as `until` and the next window ends exactly where this one begins.
  let windowStart = start;
  // A tail read USUALLY starts mid-line, and that fragment is not JSON — but not
  // always: when the window lands exactly on a record boundary the first line is
  // whole, and dropping it unconditionally lost a real message from the top of
  // the view. Ask the file instead of assuming: the byte before the window is a
  // newline exactly when the window starts at a boundary.
  if (truncated && lines.length && (offset == null || clamped) && !windowAtBoundary(win, path, start)) {
    // Where the fragment ends, in bytes — decoded length lies here for exactly
    // the reason it lies above, and this number is what a reader pages BACKWARDS
    // with, so a wrong one leaves a gap or an overlap between two pages.
    //
    // The fragment runs to the FIRST newline in the window. A window that opens
    // on that newline holds nothing of the record before it but its end, and its
    // first line is a whole record. That record used to be dropped as the
    // fragment; when it was the only one in the window (a record a byte under
    // WINDOW_MAX_BYTES, right above `until`), the page came back empty at
    // windowStart = `until`, and every Retry asked the same thing again.
    const nl = buf.indexOf(0x0a);
    if (nl === 0) {
      windowStart = start + lines[0][0];
    } else {
      windowStart = nl === -1 ? start + consumed : start + nl + 1;
      lines = lines.slice(1);
    }
  }

  // ⚠ A RECORD NO WINDOW CAN HOLD, RIGHT ABOVE `until`. A record longer than
  // WINDOW_MAX_BYTES leaves the history page that ends below it nothing but its
  // own fragment: no record, and windowStart back at `until`, so the reader's next
  // page asked the very same thing, forever. The forward direction skips such a
  // record (forwardCapped above); paging up steps over it too. The page starts
  // where the record starts and ends at `until`, and holds one line at its place
  // saying a record was too large to show; the next page goes on above it. One
  // record per page, so a page never reads more than one window and one record's
  // bytes. The tail and the window-size probes are left as they were.
  if (pagingUp && truncated && !lines.length && windowStart === end && end - start >= WINDOW_MAX_BYTES) {
    const nl = lastNewlineBefore(path, start);
    if (nl !== null && nl + 1 < start) return tooLargePage(nl + 1, end);
  }

  const out = {
    events: [],
    // Text of queued messages DELIVERED in this window whose enqueue was in an
    // earlier one. The reader already holds those bubbles, still badged
    // `queued`; this is how it learns to drop the badge without the message
    // being sent twice. Empty on a cold open, where the bubble is emitted
    // outright instead.
    deliveredQueued: [],
    nextOffset: start + consumed,
    /**
     * The byte this window's first record begins at. Zero means the reader is
     * looking at the very start of the conversation; anything else is where to
     * resume reading BACKWARDS, by passing it as `until`.
     */
    windowStart,
    truncated,
    title: null,
    // The last `custom-title` in the window: a /rename, or the `--name` a launch
    // passed. Returned as it is; the daemon, which knows the session's own
    // names, decides whether it is a description (lib/session-names).
    customTitle: null,
    // Every custom title in the window, oldest first, each once at its last
    // place (at most 8): the person's /rename title is still here after the
    // daemon's own `/rename <new name>` wrote one after it.
    customTitles: [],
    permissionMode: null,
    model: null,
    gitBranch: null,
    cwd: null,
    effort: null,
    // Fast mode as the LAST `/fast on|off` in the window set it; null when no
    // such command is in view (the status-line record is the live source).
    fast: null,
    lastActivityTs: null,
  };

  // tool_use id -> the event we appended, so a later tool_result can complete it
  // in place instead of arriving as a separate orphan card.
  const pendingTools = new Map();
  // The same index, but kept AFTER the result lands: a tool can go on producing
  // records once it has returned (a skill's body arrives behind its
  // "Launching skill: …" result), and those need to find the card they belong
  // to, which `pendingTools` has by then deleted. Bounded by the window, like
  // every other map here.
  const toolById = new Map();
  // Queued messages by content, so a later `remove` can mark the same event
  // delivered instead of adding a duplicate, and a pull can take it out.
  // content -> FIFO of still-queued events with that exact text. A plain
  // one-event-per-content map lost a duplicate: sending "ok" twice while Claude
  // was busy overwrote the first event, leaving it stuck with a `queued` badge
  // forever, and the second `remove` then found nothing and pushed a THIRD
  // bubble. Two sends, three messages, one of them permanently "queued".
  const queued = new Map();
  /**
   * Messages the queue DRAINED, by content — a FIFO per content, for the same
   * duplicate reason `queued` above is one.
   *
   * `remove` and `dequeue` are not two names for one thing. A `remove` hands a
   * message into a turn that is STILL RUNNING, and Claude Code never writes it
   * as a `user` record afterwards. A `dequeue` drains the queue into a Claude
   * that has gone IDLE, and every message it drained is then written as an
   * ordinary `user` record a second or two later. Measured across all 907
   * transcripts on this host: 1,244 of 1,281 drained messages have a matching
   * `user` record after them, and removed ones have none at all.
   *
   * So a drained message's bubble has to SWALLOW the record that follows it,
   * once per drained copy — keyed by content and left standing, the guard would
   * swallow every later "ok" / "continue" / "yes" as well.
   */
  const drained = new Map();
  /**
   * A drain ran in this window whose enqueues were all ABOVE it — so `queued`
   * was empty, nothing could be moved, and the record carries no content to name
   * what it drained with. The `user` records that follow ARE those messages,
   * written by Claude Code a second or two later.
   *
   * A reader RESUMING a tail already holds them, badged `queued` from the page
   * the enqueue landed in, so emitting them again appends a second identical
   * bubble while the first keeps a badge nothing will ever clear (#34/#37). The
   * delivery is reported through `deliveredQueued` instead, exactly as an
   * orphaned `remove` does — the one difference being that a drain can cover
   * several messages, so this stands until the turn it fed begins.
   */
  let drainedAbove = false;
  /**
   * The drain's own timestamp, and whether a drain in this window has already
   * delivered something.
   *
   * Both are bounds on the guard above, and both were written from real data
   * (930 transcripts, replayed — they cost two real messages before they were
   * added). A dequeue that drains nothing AFTER one that drained everything is
   * a no-op the CLI writes in pairs, not a drain whose messages are above; and
   * the records a drain produces land a second or two behind it, so a message
   * typed long afterwards is a new message even when no assistant record happens
   * to sit between the two (measured: seven hours, in one real transcript).
   */
  let drainedAboveTs = null;
  let drainedHere = false;
  const DRAIN_ECHO_S = 120;
  /**
   * What this window knows of a drain on the other side of its own start: whether
   * it has a dequeue of its own, whether it has already asked above (once per
   * read), and the newest assistant record it has passed — a turn that began in
   * here ends the echoes of a drain up there. See [drainAbove].
   */
  let sawDequeue = false;
  let lookedAbove = false;
  let newestAssistantMs = null;
  let seq = 0;
  /**
   * A queued message has been delivered: un-badge it and move it to HERE.
   *
   * MOVED to the delivery point, not just un-badged where it sat. An enqueue
   * happens mid-turn, so the bubble first appears INTERLEAVED into the output of
   * the turn that was still running. Clearing the badge in place left it
   * stranded there — above the rest of an answer it was sent after, and above
   * the answer it actually prompted. What a reader expects is what the pane
   * does: the message waits at the bottom while queued, then takes its real
   * place in the conversation once delivered. Re-seq'd so ordering stays
   * monotonic.
   */
  const deliverQueued = (ev, atTs) => {
    const at = out.events.indexOf(ev);
    if (at >= 0) out.events.splice(at, 1);
    delete ev.queued;
    ev.seq = ++seq;
    if (atTs) ev.ts = atTs;
    out.events.push(ev);
  };
  /**
   * A queued message left the queue WITHOUT being delivered (see
   * [leftUndelivered]): its copy leaves the output. Kept, it stayed badged
   * `queued` for good, and the next delivery of the same words was credited to
   * it — the message Delete removed came back as sent, re-stamped with the
   * delivery of the one typed back, which itself then stayed "queued" forever;
   * and on a cold read a later send of the same words was dropped as its echo.
   */
  const dropQueued = (ev) => {
    const at = out.events.indexOf(ev);
    if (at >= 0) out.events.splice(at, 1);
  };
  /**
   * Text of waiting messages PULLED back out of the queue in this window (see
   * [leftUndelivered]) whose enqueue was in an earlier one. The reader holds
   * those bubbles, badged `queued`, and drops one per entry, oldest first, as
   * the queue gives them up — `deliveredQueued`'s twin, for a message that was
   * never sent. Only a RESUMING read has an earlier page to correct; anywhere
   * else a pulled copy is simply never drawn. On the wire as `pulledQueued`,
   * and only when something is in it, so a page with no pull is what it was.
   */
  const pulled = [];
  // Which record each event came out of, by byte. Kept OUTSIDE the events so it
  // never reaches the wire, and in a WeakMap rather than a parallel array
  // because the queued-message handling below moves events around — an index
  // would desync, an object identity cannot.
  const recordAt = new WeakMap();
  /**
   * The peer messages already drawn from their QUEUE record, so the `user`
   * record that follows ~90 ms later does not draw a second note for the same
   * message. Keyed on the `<cross-session-message>` element the two records
   * share; one-shot per copy, because the same peer saying the same words again
   * later IS a second message.
   */
  const peerSeen = [];
  // The note a queue copy drew, by its element, so the `user` record can name the sender.
  const peerEvents = new Map();
  /**
   * The machine-text notes already drawn from their QUEUE record, by content, so
   * the `user` record repeating the same notification ~40 ms later does not draw
   * a second one. A list rather than a set, and consumed one entry per match,
   * because the guard is ONE-SHOT: the same background command finishing twice
   * writes the same text twice and both times it is news.
   */
  const notifySeen = [];
  let lineOffset = windowStart;
  // Where the previous line ended in the buffer (its newline not counted): the
  // empty lines between two records are real bytes, and an offset that skipped
  // them came out short for every record after one.
  let prevEnd = windowStart - start - 1;
  // The lines [ignoredRecord] sent past unparsed, and the last PARSED line that
  // set each of the three fields every record sets before its switch — the
  // skipped ones after it are read once the loop is done. See below.
  const skipped = [];
  const setAt = { ts: -1, git: -1, cwd: -1 };

  for (let li = 0; li < lines.length; li++) {
    const [a, b] = lines[li];
    const eventsBefore = out.events.length;
    // The empty lines before this one, one byte each (the newline), counted as
    // the file has them. The first line of a window whose start was moved up to it
    // has no gap; one with blank lines in front of it does.
    if (a > prevEnd + 1) lineOffset += a - prevEnd - 1;
    prevEnd = b;
    const recordOffset = lineOffset;
    // The DECODED length, as it always was: a line a window cut mid-character
    // opens with stray continuation bytes, and each decodes to three. Whole lines
    // are valid UTF-8 and decode to exactly their bytes.
    lineOffset += (buf[a] >= 0x80 && buf[a] < 0xc0
      ? Buffer.byteLength(buf.toString('utf8', a, b), 'utf8') : b - a) + 1;
    // `finally` because almost every branch below ends in `continue`; this has to
    // run whichever way the record leaves.
    try {
    if (ignoredRecord(buf, a, b)) { skipped.push(li); continue; }
    const d = parseRecord(win, start + a, buf, a, b);
    if (d === UNPARSEABLE) continue;
    const ts = d.timestamp ? Math.floor(Date.parse(d.timestamp) / 1000) || null : null;
    // The same instant in MILLISECONDS, for the one question a second's
    // resolution cannot answer: whether an assistant record written after a
    // dequeue belongs to the turn the dequeue started or is a late flush of the
    // one before it. Real transcripts carry both, 150 ms apart, in that order.
    const tsMs = d.timestamp ? Date.parse(d.timestamp) || null : null;
    if (ts) { out.lastActivityTs = ts; setAt.ts = li; }
    if (d.gitBranch) { out.gitBranch = d.gitBranch; setAt.git = li; }
    if (d.cwd) { out.cwd = d.cwd; setAt.cwd = li; }
    const sidechain = d.isSidechain === true;

    switch (d.type) {
      case 'queue-operation': {
        // A message typed while Claude is mid-turn is QUEUED, and while it waits
        // these records are the ONLY trace of it. Dropping them (as v2.2.0 did)
        // made every follow-up message invisible in the conversation while still
        // being visible in the pane, which is exactly what a user notices.
        //
        // Whether a `user` record ever follows depends on HOW the queue let it
        // go, and this comment used to say flatly that none ever does. That is
        // true of a `remove` — absorbed into a turn already running — and false
        // of a `dequeue`, which drains into an idle Claude and is written out
        // again as an ordinary `user` record a moment later. Both branches below
        // are built on the distinction (see `drained`), and the one place that
        // still believed the flat version drew every background-task
        // notification twice. See [notificationEcho].
        const content = typeof d.content === 'string' ? d.content : '';
        if (d.operation === 'enqueue') {
          if (!content.trim()) continue;
          // ANOTHER CLAUDE SESSION, not the owner. A peer message and a harness
          // idle notice both arrive through this queue, and both used to become
          // user bubbles. Drawn here rather than waiting for the `user` record
          // because the tail can begin between the two; whichever of them this
          // window holds produces exactly one note.
          const peerQ = peerNoteFromQueue(content, peerIds);
          if (peerQ) {
            const ev = {
              seq: ++seq, kind: 'system', ts, sidechain, text: peerQ.text, peer: peerQ.peer,
              ...(peerQ.body ? { body: peerQ.body, fold: 'peer' } : {}),
              ...(peerQ.project ? { project: peerQ.project } : {}),
            };
            out.events.push(ev);
            if (peerQ.key) { peerSeen.push(peerQ.key); peerEvents.set(peerQ.key, ev); }
            continue;
          }
          let ev;
          if (machineText(content)) {
            const d2 = describeMachineText(content);
            if (!d2) continue;
            ev = { seq: ++seq, kind: d2.kind, ts, sidechain, text: d2.text };
            // ...and the `user` record that repeats this notification verbatim a
            // moment later must not draw it again. See [notificationEcho].
            notifySeen.push(content);
          } else {
            ev = { seq: ++seq, kind: 'user', ts, sidechain, text: content, queued: true };
          }
          out.events.push(ev);
          if (ev.kind === 'user') {
            const pending = queued.get(content) || [];
            pending.push(ev);
            queued.set(content, pending);
          }
        } else if (d.operation === 'remove' || d.operation === 'popAll' || d.operation === 'popOne') {
          // A `remove` is usually a delivery into the turn: it is now an
          // ordinary message. A pull, or a `remove` on the queue's discard path,
          // takes it out undelivered: it is no message at all.
          const undelivered = leftUndelivered(d);
          // Oldest first: the queue gives copies up in send order, so the first
          // still-pending copy is the one leaving now.
          const pending = queued.get(content);
          const ev = pending && pending.length ? pending.shift() : null;
          if (pending && pending.length === 0) queued.delete(content);
          if (ev && undelivered) dropQueued(ev);
          else if (ev) {
            // Delivered INTO a running turn, so no `user` record will follow it
            // and nothing needs to swallow one — the difference from the drain
            // below, and the whole reason the two operations are read apart.
            deliverQueued(ev, ts);
          }
          else if (content.trim() && !machineText(content) && peerNoteFromQueue(content, peerIds)) {
            // A PEER NOTE, which the enqueue drew and never queued. A subagent's
            // hand-back absorbed into a running turn leaves only this record and
            // no `user` one, and read as text it was the whole report in a bubble.
            // Drawn here only on a cold open whose enqueue scrolled off the top; a
            // resumed tail already has the note from an earlier page.
            const peerR = peerNoteFromQueue(content, peerIds);
            // Each pairing is used once (the keys are hop-chain-blind, so two
            // messages with the same words look alike): the note an enqueue drew
            // above is this remove's, and its key is taken. A remove leaves no
            // key behind: it is its message's last record, so nothing later (a
            // twin's `user` record) may pair with it.
            const at = peerR.key ? peerSeen.indexOf(peerR.key) : -1;
            if (at >= 0) {
              peerSeen.splice(at, 1);
              if (!peerSeen.includes(peerR.key)) peerEvents.delete(peerR.key);
            } else if (!resuming) {
              out.events.push({
                seq: ++seq, kind: 'system', ts, sidechain, text: peerR.text, peer: peerR.peer,
                ...(peerR.body ? { body: peerR.body, fold: 'peer' } : {}),
                ...(peerR.project ? { project: peerR.project } : {}),
              });
            }
          }
          else if (content.trim() && !machineText(content)) {
            // The enqueue is outside this window, and what to do about that
            // depends entirely on whether the reader has seen it already.
            //
            // COLD OPEN: it scrolled off the top. This is the only copy the
            // reader will get, so emit it.
            //
            // RESUMING a tail: they have it — it arrived in an earlier page,
            // badged `queued`. Emitting it again appended a SECOND identical
            // bubble, and since the client merge is a plain concat with no
            // reconciliation, the first copy also kept its badge. Two bubbles,
            // one of them permanently claiming to be still waiting, on the
            // primary conversation view of both clients. It fired on nearly
            // every send-while-busy: the poll is 2.5s and real enqueue->remove
            // gaps run to minutes, so the two records almost always land in
            // different windows.
            //
            // `deliveredQueued` carries the news instead, so a client that
            // understands it can drop the badge from the copy it already has.
            //
            // PULLED instead of delivered, there is nothing to emit on a cold
            // open, and a resumed reader drops its copy (see [pulled]).
            if (undelivered) {
              if (resuming) pulled.push(content);
            } else if (!resuming) {
              out.events.push({ seq: ++seq, kind: 'user', ts, sidechain, text: content });
            } else {
              out.deliveredQueued.push(content);
            }
          }
        } else if (d.operation === 'dequeue') {
          sawDequeue = true;
          // THE QUEUE DRAINED, into a Claude that had gone idle: everything
          // still waiting was delivered HERE, in the order it was sent.
          //
          // Read as a no-op until 2026-09-15, which is how the owner's opening
          // message ended up UNDERNEATH the answer to it. A `dequeue` carries no
          // content, so nothing cleared the `queued` badge its enqueue had set;
          // the badge then floated the message to the bottom, and its real
          // `user` record was swallowed by the duplicate guard as an echo of a
          // message that was still, as far as this reader knew, waiting to be
          // sent. Claude Code writes an enqueue/dequeue pair for the FIRST
          // prompt of every run, so every chat and every session opened with its
          // own opening prompt printed last — loudest in the escalate-to-Claude
          // handoff, where the conversation is one long message and one answer
          // and the whole screen therefore read upside down.
          const waiting = [];
          for (const [content, pending] of queued) {
            for (const ev of pending) waiting.push({ content, ev, at: out.events.indexOf(ev) });
          }
          // SEND order, not content-bucket order: `queued` is grouped by text, so
          // iterating it delivers all the copies of one message before the first
          // copy of another. Position in the events list is the order they were
          // typed, which is the order the queue hands them over.
          waiting.sort((a, b) => a.at - b.at);
          queued.clear();
          for (const w of waiting) {
            deliverQueued(w.ev, ts);
            const copies = drained.get(w.content) || [];
            copies.push(w.ev);
            drained.set(w.content, copies);
          }
          if (waiting.length) drainedHere = true;
          // Nothing here to drain, and no earlier drain in this window took
          // anything either — so whatever this one drained was enqueued above,
          // where the reader has it badged. See [drainedAbove].
          else if (resuming && !drainedHere) {
            drainedAbove = true;
            drainedAboveTs = tsMs;
          }
        }
        // A `dequeue` whose enqueues are all above this window drained messages
        // this pass never saw, and the record carries no content to name them
        // with — so there is nothing to say about them here, and the `user`
        // records that follow are read as the ordinary messages they are.
        continue;
      }
      case 'ai-title':
        if (d.aiTitle) out.title = d.aiTitle;
        continue;
      case 'custom-title':
        if (typeof d.customTitle === 'string' && d.customTitle) {
          out.customTitle = d.customTitle;
          out.customTitles = [...out.customTitles.filter((x) => x !== d.customTitle), d.customTitle].slice(-8);
        }
        continue;
      case 'permission-mode':
        if (d.permissionMode) out.permissionMode = d.permissionMode;
        continue;
      case 'mode':
        continue;
      case 'user': {
        const c = d.message && d.message.content;
        // A "user" record also carries tool_result blocks, which are Claude Code
        // handing a tool's output back to the model, not something a human said.
        if (Array.isArray(c)) {
          for (const b of c) {
            if (!b || typeof b !== 'object') continue;
            if (b.type === 'tool_result') {
              const ev = pendingTools.get(b.tool_use_id);
              const body = clip(textOf(b.content) || '', 600);
              if (ev) {
                ev.result = body;
                ev.ok = b.is_error !== true;
                // A file Claude SENT the person (send_file): the result names the
                // outbox copy, and the card the clients draw is built from it.
                // Read from the FULL text - the 600-char clip above is for display.
                if (ev.name === outboxLib.SEND_FILE_TOOL && ev.ok) {
                  const file = outboxLib.fileFromResult(textOf(b.content));
                  if (file) ev.file = file;
                }
                pendingTools.delete(b.tool_use_id);
              } else {
                out.events.push({ seq: ++seq, kind: 'tool_result', ts, sidechain, ok: b.is_error !== true, result: body });
              }
            }
          }
        }
        const t = textOf(c);
        if (!t.trim() || queued.has(t)) continue;
        // The compaction summary Claude Code writes as a `user` record: the
        // model's own account of the conversation so far, never the owner's
        // words. A card, folded (2026-10-17); it read as a page-long message
        // the owner had typed.
        if (d.isCompactSummary === true) {
          out.events.push({
            seq: ++seq, kind: 'system', ts, sidechain,
            text: 'Summary of the earlier conversation', body: clip(t.trim(), FOLD_MAX), fold: 'compact',
          });
          continue;
        }
        // A skill's instruction body, pushed in by the tool call that loaded it.
        // The `Skill` card a couple of records above is ALREADY the one event
        // this invocation deserves — it carries the skill's name and, opened,
        // its "Launching skill: …" result — so the body is the same news twice
        // and belongs to that card, exactly as a tool_result does.
        //
        // Only when the call itself fell outside this window (the tail begins
        // between the two records, or the reader paged to here) does the body
        // become the only trace a skill loaded, and then it is worth one chip.
        if (injectedByTool(d)) {
          if (!toolById.has(d.sourceToolUseID)) {
            const name = skillNameFromBody(t);
            out.events.push({
              seq: ++seq, kind: 'command', ts, sidechain,
              text: name ? `Skill: ${name}` : 'Skill loaded',
            });
          }
          continue;
        }
        // A message from another Claude session, or the harness's idle notice
        // about one. Never a user bubble — see [peerNote]. The queue record
        // above has usually already drawn it, in which case this one is
        // bookkeeping; when the window began after that record, this is the only
        // trace and it draws the note itself.
        const peerU = peerNote(d, t, peerIds);
        if (peerU) {
          const at = peerU.key ? peerSeen.indexOf(peerU.key) : -1;
          if (at >= 0) {
            peerSeen.splice(at, 1);
            // The queue copy drew the note without the sender's name (a
            // subagent's report names nobody); this record has it.
            const drawn = peerEvents.get(peerU.key);
            if (drawn && drawn.peer && drawn.peer.name === 'a subagent' && peerU.peer && peerU.peer.name) {
              drawn.peer = peerU.peer;
              drawn.text = peerU.text;
            }
            peerEvents.delete(peerU.key);
            continue;
          }
          out.events.push({
            seq: ++seq, kind: 'system', ts, sidechain, text: peerU.text, peer: peerU.peer,
            ...(peerU.body ? { body: peerU.body, fold: 'peer' } : {}),
            ...(peerU.project ? { project: peerU.project } : {}),
          });
          continue;
        }
        // The record Claude Code writes for a message the queue just DRAINED.
        // Its bubble is already in this window — moved down to the drain point a
        // few records ago — so this is bookkeeping, not a second message. Shifted
        // rather than merely looked up, because the guard is one-shot per drained
        // copy: the same words typed again later are a real second message.
        const drainedCopies = drained.get(t);
        if (drainedCopies && drainedCopies.length) {
          drainedCopies.shift();
          if (!drainedCopies.length) drained.delete(t);
          continue;
        }
        // Claude Code's ECHO of a background-task notification — the element it
        // already wrote as a queue record a few records above, which is where
        // the note was drawn. See [notificationEcho].
        //
        // Drawn from the QUEUE record and suppressed HERE, rather than the other
        // way round, because the queue record is the copy that ALWAYS exists: a
        // notification landing while Claude is still working is absorbed into
        // the running turn (`remove`, `reason: "absorbed_mid_turn"`) and no
        // `user` record ever follows it. Measured across 955 transcripts on this
        // host, 645 of 1031 notification enqueues have no echo at all, so
        // drawing from the echo instead would lose two notifications in three.
        // It also leaves the note where the agent actually reported back — above
        // the turn the notification started, not inside it.
        //
        // One-shot per copy, like every other dedupe in this file.
        if (notificationEcho(d)) {
          const at = notifySeen.indexOf(t);
          if (at >= 0) { notifySeen.splice(at, 1); continue; }
          // The queue record is ABOVE this window. A reader RESUMING a tail
          // holds the note already, from the page that record landed in, and the
          // client merge is a plain concat with no reconciliation — so emitting
          // it here appends a second identical note, the same failure as #34/#37
          // one record class over. A COLD open has no such page, and then this
          // record is the only copy of the notification it will ever get.
          if (resuming) continue;
        }
        // The `/context` usage table is command OUTPUT, not a message. When the
        // owner runs /context in the pane its `user` record is human-attributed,
        // so the gate below (which spares human text) let it through to a bubble —
        // a page-long table the owner appeared to have sent; unattributed, it was
        // dropped and the owner saw nothing. Fold it like the compaction summary.
        // The Markdown twin folds only when Claude Code wrote it (isMeta, no
        // origin): a peer's message starting with the same heading is a message.
        const ctxBreakdown = contextBreakdownBody(t, { meta: d.isMeta === true && !d.origin });
        if (ctxBreakdown !== null) {
          const ref = { seq }; pushContextCard(out, ref, ts, sidechain, ctxBreakdown); seq = ref.seq;
          continue;
        }
        // Recorded as typed: no heuristic gets to overrule that. Without it a
        // person asking about "<command-name>" had their question collapsed
        // into a `/…` chip, because the CLI's own command bookkeeping is the
        // same record type with the same-looking text.
        if (machineText(t) && !typedByHuman(d)) {
          // Slash-command bookkeeping arrives as ordinary user records.
          const d2 = describeMachineText(t);
          if (d2) {
            out.events.push({ seq: ++seq, kind: d2.kind, ts, sidechain, text: d2.text });
            // `/effort max` changes the setting NOW. Waiting for the next
            // assistant record to stamp it would leave a control showing the
            // previous value for as long as the turn takes.
            if (d2.kind === 'command') {
              const setting = /^\/(effort|model|fast)\s+(\S+)$/.exec(d2.text);
              if (setting) {
                if (setting[1] === 'effort') out.effort = setting[2].toLowerCase();
                else if (setting[1] === 'model') out.model = setting[2].toLowerCase();
                // `/fast on|off` (2.1.306) is recorded like `/effort`: a user
                // record of command tags. A bare `/fast` toggles, and what it
                // toggled TO is not in the transcript, so only an explicit
                // argument sets anything here.
                else if (/^on$/i.test(setting[2])) out.fast = true;
                else if (/^off$/i.test(setting[2])) out.fast = false;
              }
            }
          }
          // ...and if a human wrote something in the same record, show that too.
          const rest = humanRemainder(t);
          if (rest) out.events.push({ seq: ++seq, kind: 'user', ts, sidechain, text: rest });
          continue;
        }
        // ⚠ THE DRAIN MAY BE JUST ABOVE THIS WINDOW. Claude Code writes the
        // dequeue and then its echoes, and a poll can end between the two —
        // right after the dequeue, or after records the old turn flushed behind
        // it. Knowing only a dequeue in its own window, the next read took each
        // echo for a new message: the bubble twice, and the badge on the
        // reader's copy never cleared. So a resumed read that reaches a message
        // with no drain of its own in view asks the records above its start
        // whether one is still waiting for echoes — the state this guard would
        // have had if the poll had not split there.
        if (!drainedAbove && resuming && !sawDequeue && !lookedAbove) {
          lookedAbove = true;
          const above = drainAbove(path, windowStart, win);
          if (above && (newestAssistantMs === null || above.tsMs === null || newestAssistantMs < above.tsMs)) {
            drainedAbove = true;
            drainedAboveTs = above.tsMs;
          }
        }
        // The records a drain we could not see delivered — see [drainedAbove].
        // Reported, not emitted: the reader is resuming and already has them.
        //
        // ⚠ ONLY RECORDS STAMPED AT OR AFTER THE DRAIN. An echo is written behind
        // its dequeue — across this host's transcripts, 1,663 echoes and every one
        // 4 ms to 9 s after it — but the old turn's own records are flushed behind
        // the dequeue too, stamped BEFORE it, and a person's message among those
        // is a message, not the echo of one. Taking it for an echo dropped it.
        if (drainedAbove
          && (drainedAboveTs === null || tsMs === null
            || (tsMs >= drainedAboveTs && tsMs - drainedAboveTs <= DRAIN_ECHO_S * 1000))) {
          out.deliveredQueued.push(t);
          continue;
        }
        out.events.push({ seq: ++seq, kind: 'user', ts, sidechain, text: t });
        continue;
      }
      case 'assistant': {
        // The turn the drain fed has begun, so the drained messages are all
        // behind us: anything typed from here on is a NEW message. Without this
        // bound the guard would swallow every later thing the owner said.
        //
        // By TIMESTAMP, not by position: Claude Code flushes the previous turn's
        // assistant records AFTER the dequeue record on nearly every real drain
        // (seen 150 ms out of order in three transcripts), and taking those as
        // the new turn released the guard before the drained `user` record it
        // exists for even arrived.
        if (drainedAboveTs === null || tsMs === null || tsMs >= drainedAboveTs) drainedAbove = false;
        if (tsMs !== null && (newestAssistantMs === null || tsMs > newestAssistantMs)) newestAssistantMs = tsMs;
        const m = d.message || {};
        if (m.model) out.model = m.model;
        // Claude Code stamps the effort level on each assistant record, so the
        // app can show the session's current setting without asking for it.
        if (d.effort) out.effort = d.effort;
        // An API error is written as an ORDINARY assistant record whose text is
        // the apology — "You've hit your session limit · resets 10:10pm …".
        // Without this flag it renders as Claude choosing to say that, and the
        // only thing that distinguishes a stalled session from an idle one is
        // invisible to every client. The kind stays `assistant` so old clients
        // keep rendering the text; `apiError` is the new, nullable fact.
        // `?? 0` because the flag can land without a status and "an error with
        // no number" must not read as "no error" (lib/limits.js keys on 429).
        const apiError = d.isApiErrorMessage === true ? (d.apiErrorStatus ?? 0) : null;
        const c = m.content;
        if (!Array.isArray(c)) {
          const t = textOf(c);
          if (t.trim()) {
            const ev = { seq: ++seq, kind: 'assistant', ts, sidechain, text: t };
            if (apiError !== null) ev.apiError = apiError;
            out.events.push(ev);
          }
          continue;
        }
        for (const b of c) {
          if (!b || typeof b !== 'object') continue;
          if (b.type === 'text' && b.text && b.text.trim()) {
            const ev = { seq: ++seq, kind: 'assistant', ts, sidechain, text: b.text };
            if (apiError !== null) ev.apiError = apiError;
            out.events.push(ev);
          } else if (b.type === 'thinking' && typeof b.thinking === 'string' && b.thinking.trim()) {
            out.events.push({ seq: ++seq, kind: 'thinking', ts, sidechain, text: b.thinking });
          } else if (b.type === 'tool_use') {
            const ev = {
              seq: ++seq,
              kind: 'tool',
              ts,
              sidechain,
              name: b.name || 'tool',
              input: digestToolInput(b.input),
              result: null,
              ok: null,
            };
            if (b.name === 'Workflow') {
              // The script is a multi-KB blob; its meta name is the whole story,
              // so carry that as the detail and show no raw input at all.
              ev.detail = workflowName(b.input && b.input.script) || 'workflow';
              ev.input = '';
            } else if (b.name === 'Agent' || b.name === 'Task') {
              const t = b.input && (b.input.description || b.input.subagent_type);
              if (t) ev.detail = clip(t, 80);
            } else if (b.name === 'Skill') {
              // This card is the WHOLE of what a skill load shows now, so it has
              // to say which skill: `digestToolInput` found no field it knows
              // and fell back to dumping the JSON, which read as
              // `Skill {"skill":"incident-triage","args":"monitor-down alerts…`.
              // Name on the card, the prompt that invoked it behind the tap.
              if (b.input && typeof b.input.skill === 'string') ev.detail = clip(b.input.skill, 80);
              ev.input = b.input && typeof b.input.args === 'string' ? clip(b.input.args, 400) : '';
            } else if (b.name === 'AskUserQuestion') {
              // Rendered as a question card, never as raw JSON — which is
              // exactly how it looked: `{"questions":[{"question":"The push…`.
              const ask = parseAsk(b.input);
              if (ask) {
                ev.ask = ask;
                ev.detail = clip(ask.questions[0].question, 80);
                ev.input = '';
              }
            }
            out.events.push(ev);
            if (b.id) { pendingTools.set(b.id, ev); toolById.set(b.id, ev); }
          }
        }
        continue;
      }
      case 'system': {
        // Compaction notices and similar. Only surface ones with real content.
        const t = typeof d.content === 'string' ? d.content : textOf(d.content);
        if (!t || !t.trim()) continue;
        // ⚠ A LOCAL COMMAND'S BOOKKEEPING IS NOT A NOTICE. Since 2.1.306 `/context`
        // writes `system`/`local_command` records: `<command-name>/context…` and
        // then the whole table inside `<local-command-stdout>`. The first is
        // short enough to have drawn here as a system note of raw tags; the
        // table is read by lib/contextusage.js for GET /context and is nothing
        // a reader wants as a message. Both go the way a `/model` typed into a
        // `user` record goes: a `/…` chip, and the stdout dropped or clipped.
        // The `/context` table is the exception: it folds into a card rather
        // than being dropped (contextBreakdownBody), matching the user-record path.
        const ctxBreakdown = contextBreakdownBody(t);
        if (ctxBreakdown !== null) {
          const ref = { seq }; pushContextCard(out, ref, ts, sidechain, ctxBreakdown); seq = ref.seq;
          continue;
        }
        if (d.subtype === 'local_command' || machineText(t)) {
          const d2 = describeMachineText(t);
          if (d2) out.events.push({ seq: ++seq, kind: d2.kind, ts, sidechain, text: d2.text });
          continue;
        }
        if (t.length < 400) {
          out.events.push({ seq: ++seq, kind: 'system', ts, sidechain, text: t.trim() });
        }
        continue;
      }
      default:
        continue;
    }
    } finally {
      for (let k = eventsBefore; k < out.events.length; k++) {
        recordAt.set(out.events[k], recordOffset);
      }
    }
  }

  // ⚠ WHAT A SKIPPED RECORD STILL SAYS. A record [ignoredRecord] sent past draws
  // nothing, but before the switch EVERY record sets the window's last activity,
  // git branch and cwd when it carries them, and an `api-request` carries a
  // timestamp. The last record to set a field is the one the page reports, so a
  // skipped record matters only when it comes after every parsed record that set
  // it: those are read now, newest first, and that is ordinarily the one or two
  // at the end of a live tail. Not in the window-size probes, which only count.
  if (skipped.length && _resuming == null) {
    let tsOpen = true;
    let gitOpen = true;
    let cwdOpen = true;
    for (let k = skipped.length - 1; k >= 0; k--) {
      const li = skipped[k];
      tsOpen = tsOpen && li > setAt.ts;
      gitOpen = gitOpen && li > setAt.git;
      cwdOpen = cwdOpen && li > setAt.cwd;
      if (!tsOpen && !gitOpen && !cwdOpen) break;
      const [a, b] = lines[li];
      const d = parseRecord(win, start + a, buf, a, b);
      if (d === UNPARSEABLE) continue;
      if (tsOpen) {
        const ts = d.timestamp ? Math.floor(Date.parse(d.timestamp) / 1000) || null : null;
        if (ts) { out.lastActivityTs = ts; tsOpen = false; }
      }
      if (gitOpen && d.gitBranch) { out.gitBranch = d.gitBranch; gitOpen = false; }
      if (cwdOpen && d.cwd) { out.cwd = d.cwd; cwdOpen = false; }
    }
  }

  // ⚠ A HISTORY PAGE DOES NOT DRAW A MESSAGE THAT WAS DELIVERED BELOW IT. A
  // window that ends at `until` sees a mid-turn enqueue but not the remove or
  // dequeue that delivered it minutes of tool output later — and kept it
  // `queued`, floated to the bottom of the page. The page below already drew it:
  // it was read cold (a tail, or a newer history page; `until` is always where
  // one of those began), and a cold read draws a delivery whose enqueue it
  // cannot see as the message itself, at its delivery point. The client
  // prepends pages without reconciling them, so the view showed it twice, one
  // copy forever claiming to be waiting. Only a message nothing below delivered
  // is still waiting, and only that one keeps its badge and its float.
  // Not in the window-size probes at the top, which only count.
  if (until != null && _resuming == null && end < st.size && queued.size) {
    const below = deliveredBelow(path, end, st.size, queued, win);
    if (below.size) out.events = out.events.filter((e) => !below.has(e));
  }

  // Anything STILL waiting floats to the bottom.
  //
  // An enqueue is recorded the moment it is typed, which is mid-turn — so left
  // where it lands, a waiting message sits interleaved above the rest of the
  // answer it was typed during, and above the answer it is waiting for. That is
  // not where the pane shows it and not where a reader looks for it: a message
  // that has not been delivered has not happened yet, so it belongs after
  // everything that has. Relative order among several waiting messages is
  // preserved, because that is the order they will be delivered in.
  const waiting = out.events.filter((e) => e.queued);
  if (waiting.length && waiting.length < out.events.length) {
    out.events = out.events.filter((e) => !e.queued).concat(waiting);
  }

  // ⚠ A HISTORY PAGE IS MEASURED AS IT WILL BE SENT. historyStart sized its
  // window on a guess. A page whose events still pass HISTORY_PAGE_BYTES or
  // `limit` is built again from the record where they fit, out of the bytes and
  // parsed records this read already holds (nothing is read again), and is never
  // cut INSIDE a record: the trim below keeps the newest `limit` events, and the
  // older events of a record it cut through were then on no page at all.
  if (pagingUp) {
    const cut = pageCut(out, recordAt, limit, pulled);
    if (cut !== null) return readTranscript(path, { until, limit, peerIds, _from: cut, _win: win });
    // ⚠ NO PAGE OF ZERO EVENTS ABOVE THE TOP. The guess (drawGuess) counted
    // something the build drew nothing for, and stopped the pass above a record too
    // big to join it: the reader would get a page that shows nothing. The pass goes
    // on from this page's start, as if the records below drew nothing (they did
    // not), and the page is built again from where it stops. Each round starts
    // higher, and a window that cannot grow further ends it.
    if (!out.events.length && start > 0 && out.windowStart === start) {
      const from = historyStart(path, win, end, limit, start);
      if (from < start) return readTranscript(path, { until, limit, peerIds, _from: from, _win: win });
    }
  }
  if (out.events.length > limit) {
    const kept = out.events.slice(-limit);
    // windowStart MOVES with the trim. It is the promise that paging backwards
    // from it loses nothing, and dropping the oldest events while still pointing
    // at the record they came from silently breaks that: the next page ends
    // before them, so they are never returned by any page. Rare — across 400
    // real transcripts on this host the trim never fired, the largest tail being
    // 54 events against a limit of 400 — which is exactly why it would have gone
    // unnoticed.
    const firstKeptAt = recordAt.get(kept[0]);
    if (firstKeptAt != null) out.windowStart = firstKeptAt;
    out.events = kept;
    out.truncated = true;
  }
  // The person's bubbles say which record drew them: the byte a reader pages
  // back to (`until`) to have them, and how a client finds the bubble an entry
  // of the person's index (lib/personindex.js) names. Only theirs, so a page
  // costs a few bytes more, not one field per event.
  for (const e of out.events) {
    if (e.kind !== 'user') continue;
    const at = recordAt.get(e);
    if (at != null) e.at = at;
  }
  // Renumbered last, so list keys stay monotonic after a float or a move. The
  // seq is a per-response ordinal, not an identity that outlives the request.
  out.events.forEach((e, i) => { e.seq = i + 1; });
  if (pulled.length) out.pulledQueued = pulled;
  return out;
}

/** The position of the first newline at or after `from`, read in 1 MiB chunks; -1 if none. */
function nextNewlineAfter(path, from) {
  const chunk = Buffer.alloc(1024 * 1024);
  const fd = fs.openSync(path, 'r');
  try {
    for (let pos = from; ;) {
      const n = fs.readSync(fd, chunk, 0, chunk.length, pos);
      if (n <= 0) return -1;
      const i = chunk.subarray(0, n).indexOf(0x0a);
      if (i !== -1) return pos + i;
      pos += n;
    }
  } finally { fs.closeSync(fd); }
}

/**
 * The position of the last newline before `pos`, read backwards in 1 MiB chunks;
 * -1 when there is none; null when the file reads short (it changed under the read).
 */
function lastNewlineBefore(path, pos) {
  const chunk = Buffer.alloc(1024 * 1024);
  const fd = fs.openSync(path, 'r');
  try {
    for (let hi = pos; hi > 0;) {
      const lo = Math.max(0, hi - chunk.length);
      const n = fs.readSync(fd, chunk, 0, hi - lo, lo);
      if (n !== hi - lo) return null;
      const i = chunk.subarray(0, n).lastIndexOf(0x0a);
      if (i !== -1) return lo + i;
      hi = lo;
    }
    return -1;
  } finally { fs.closeSync(fd); }
}

function emptyResult(offset, truncated) {
  return {
    events: [], deliveredQueued: [], nextOffset: offset, windowStart: offset, truncated,
    title: null, customTitle: null, customTitles: [], permissionMode: null, model: null, gitBranch: null, cwd: null,
    effort: null, fast: null, lastActivityTs: null,
  };
}

/**
 * The history page that steps over ONE record longer than the whole read window,
 * the record [at, end): it starts where the record starts and ends at `until`, and
 * says in one system line, which every client draws as a note, that the record was
 * too large to show.
 */
function tooLargePage(at, end) {
  const out = emptyResult(at, at > 0);
  out.nextOffset = end;
  const mb = Math.round((end - at) / (1024 * 1024));
  out.events = [{ seq: 1, kind: 'system', ts: null, sidechain: false, text: `One record was too large to show (${mb} MB)` }];
  return out;
}

/**
 * Where an earlier-history page that ends at `end` starts, found in ONE pass
 * backwards over the records above `end`.
 *
 * ⚠ WHY ONE PASS. A page used to try window sizes (256 KB, 512 KB, 1 MB … up to
 * WINDOW_MAX_BYTES) and build itself from each until one held `limit` events.
 * The bytes were read once (openWindow), but each size built the page again from
 * every record in it, and a window of records that draw nothing (`api-request`:
 * 25 to 86% of a 2.1.300 transcript) grew to 64 MB for a few events. Pages were
 * 300-600 KB and took 150-530 ms.
 *
 * Here the records are walked newest first, each byte read once: the window
 * grows downwards as it needs to. A record no page draws is told by its
 * first key on the raw bytes ([ignoredRecord]) and passed over undecoded, at no
 * cost. Every other one is parsed once (the page's build takes it from the same
 * cache) and [drawGuess] says about what it draws. The page stops BELOW the
 * first record that would take it past HISTORY_PAGE_BYTES or `limit`, and holds
 * at least the newest record that draws something, whatever its size. A guess
 * that came out low is caught when the built page is measured ([pageCut]).
 *
 * At WINDOW_MAX_BYTES with a record still open below, the window starts where it
 * always did, `end - WINDOW_MAX_BYTES`: the caller drops that record's fragment,
 * or steps over the record when the fragment is all the window holds.
 *
 * `begin` (a record boundary, `end` unless given) is where the pass starts: the
 * empty-page backstop in readTranscript goes on from a built page's start. The
 * window is still the one that ends at `end`.
 */
function historyStart(path, win, end, limit, begin = end) {
  const budget = HISTORY_PAGE_BYTES - HISTORY_PAGE_REST;
  const answered = new Set();
  let bytes = 0;
  let events = 0;
  // The line looked at ends at `top` (its newline, or `begin`); win.nls[j] is the
  // newest newline not yet passed.
  let top = begin;
  let j = win.nls.length - 1;
  for (;;) {
    while (j >= 0 && win.nls[j] >= top) j--;
    let from;
    if (j >= 0) {
      from = win.nls[j] + 1;
    } else if (win.lo > 0 && end - win.lo < WINDOW_MAX_BYTES) {
      // Nothing held below `top`: read on downwards, the window doubling from
      // TAIL_BYTES up to HISTORY_STEP_BYTES, then growing by that much a step, so
      // it reads at most a step more than the page needs. Its buffer grows in the
      // same few steps (windowBytes reserves WINDOW_RESERVE times ahead) and never
      // holds more than one window. windowBytes puts the newlines it finds in
      // front of the ones held, so j moves up by as many.
      const have = end - win.lo;
      const size = Math.min(WINDOW_MAX_BYTES, have === 0 ? TAIL_BYTES : have < HISTORY_STEP_BYTES ? 2 * have : have + HISTORY_STEP_BYTES);
      const had = win.nls.length;
      windowBytes(win, Math.max(0, end - size), end);
      j += win.nls.length - had;
      continue;
    } else if (win.lo === 0 || startsAtBoundary(path, win.lo)) {
      from = win.lo;   // the first record of the file, or one that starts exactly at the window
    } else {
      return win.lo;   // a record longer than what is left of the window: as it always was
    }
    if (from < top && !ignoredRecord(win.cap, from - win.capLo, top - win.capLo)) {
      const g = drawGuess(parseRecord(win, from, win.cap, from - win.capLo, top - win.capLo), answered);
      if (events > 0 && (bytes + g.bytes > budget || events + g.events > limit)) return top + 1;
      bytes += g.bytes;
      events += g.events;
      if (events >= limit) return from;
    }
    if (from === win.lo) return from;
    top = from - 1;
  }
}

/**
 * About what one parsed record draws, for sizing a history page before it is
 * built ([historyStart]): { bytes, events }. A guide only, since the built page is
 * measured exactly ([pageCut]); it errs high on bytes, which only makes a page
 * shorter. A tool result counts as its own event until the card it belongs to
 * turns up further back (`answered`: the tool_use ids whose result a newer record
 * holds); the card then counts once, with the result's bytes.
 */
function drawGuess(d, answered) {
  const g = { bytes: 0, events: 0 };
  if (!d || typeof d !== 'object') return g;
  const sized = (s) => Buffer.byteLength(JSON.stringify(typeof s === 'string' ? s : ''));
  const draw = (s) => { g.events += 1; g.bytes += GUESS_EVENT_BYTES + sized(s); };
  // ⚠ WHAT THE READER DROPS COUNTS NOTHING. A record guessed to draw something it
  // does not (a blank thinking block, a long system note) could end the pass on
  // its own above a record too big to join it: a page of zero events.
  const shows = (s) => typeof s === 'string' && s.trim() !== '';
  const c = d.message && d.message.content;
  switch (d.type) {
    case 'user':
    case 'assistant':
      if (!Array.isArray(c)) { const t = textOf(c); if (t.trim()) draw(t); break; }
      for (const b of c) {
        if (!b || typeof b !== 'object') continue;
        if (b.type === 'tool_result') {
          if (b.tool_use_id) answered.add(b.tool_use_id);
          draw(clip(textOf(b.content) || '', 600));   // as the `user` case cuts a result
        } else if (b.type === 'tool_use') {
          // The card: its fixed fields once, its detail, and its result. A newer
          // record holds the result and counted it as an event of its own, which
          // is this card: only the detail is added.
          if (b.id && answered.delete(b.id)) g.bytes += sized(digestToolInput(b.input));
          else draw(digestToolInput(b.input));
        } else if (d.type === 'assistant' && b.type === 'text') {
          if (shows(b.text)) draw(b.text);
        } else if (d.type === 'assistant' && b.type === 'thinking') {
          if (shows(b.thinking)) draw(b.thinking);
        }
        // Any other block (an image, a redacted thinking block …) draws nothing.
      }
      // A person's text blocks make one bubble (textOf joins them).
      if (d.type === 'user') { const t = textOf(c); if (t.trim()) draw(t); }
      break;
    case 'system': {
      // As the reader's `system` case: blank text, and a note of 400 characters or
      // more that is neither a command (local_command) nor machine text, draw nothing.
      const t = typeof d.content === 'string' ? d.content : textOf(d.content);
      if (!t || !t.trim()) break;
      if (contextBreakdownBody(t) !== null) draw(t);
      else if (d.subtype === 'local_command' || machineText(t)) { const m = describeMachineText(t); if (m) draw(m.text); }
      else if (t.length < 400) draw(t.trim());
      break;
    }
    case 'queue-operation':
      if (typeof d.content === 'string') draw(d.content);
      break;
    default:
      break;
  }
  return g;
}

/**
 * Where an earlier-history page has to start instead, when the page built from
 * its window would send more than HISTORY_PAGE_BYTES or more than `limit` events:
 * the start of the oldest record whose events, with every newer record's, still
 * fit. Null when the page fits, and when its events all come from one record: a
 * page starts on a record boundary, so a record is never split between pages.
 */
function pageCut(out, recordAt, limit, pulled) {
  const rest = Buffer.byteLength(JSON.stringify({ ...out, events: [], pulledQueued: pulled.length ? pulled : undefined }));
  const room = HISTORY_PAGE_BYTES - rest;
  const per = new Map();
  let total = 0;
  for (const e of out.events) {
    // As it will be sent: a person's bubble still gains its `at`, and no seq grows.
    const n = Buffer.byteLength(JSON.stringify(e)) + 1 + (e.kind === 'user' ? 24 : 0);
    total += n;
    const at = recordAt.get(e);
    const s = per.get(at);
    if (s) { s.bytes += n; s.count += 1; } else per.set(at, { bytes: n, count: 1 });
  }
  if (out.events.length <= limit && total <= room) return null;
  const starts = [...per.keys()].filter((x) => x != null).sort((a, b) => b - a);
  let bytes = 0;
  let count = 0;
  for (let i = 0; i < starts.length; i++) {
    const s = per.get(starts[i]);
    if (i > 0 && (bytes + s.bytes > room || count + s.count > limit)) return starts[i - 1];
    bytes += s.bytes;
    count += s.count;
  }
  return null;
}


/**
 * What a session is in the middle of, judged from its transcript tail.
 *
 * The transcript only speaks when a block completes, so "in the middle of" means
 * an unresolved tool: a call whose result has not landed. Freshness-capped
 * because a cancelled or crashed turn leaves its last call unresolved forever,
 * and a strip claiming "running npm test" about yesterday would be worse than
 * nothing. Subagents are counted the same way — their own unresolved tools —
 * which approximates active agents well, since an agent runs one tool at a time.
 */
const ACTIVITY_FRESH_S = 3600;

function liveActivity(events, nowSec) {
  let tool = null;
  let subagents = 0;
  for (let i = events.length - 1; i >= 0; i--) {
    const e = events[i];
    if (e.kind !== 'tool' || e.result || e.ok !== undefined && e.ok !== null) continue;
    if (e.ts && nowSec - e.ts > ACTIVITY_FRESH_S) break;   // older is only older
    if (e.sidechain) subagents++;
    else if (!tool) tool = { tool: e.name || 'tool', detail: e.detail || null, sinceTs: e.ts || null };
  }
  if (!tool && subagents === 0) return null;
  return { ...(tool || {}), subagents };
}

/**
 * When this conversation last did something a person would call work, in epoch
 * seconds: a message, a tool call or its result, the end of a turn, a
 * compaction. Null when the tail holds none.
 *
 * ⚠ NOT tmux's window_activity, which is what "last activity" used to be. Every
 * redraw of the TUI and every title the state hook writes counts as pane output,
 * so a session idle for a day read "5 minutes ago". Nor the file's mtime: an
 * idle transcript is touched without a record being added (seen on this host,
 * 2026-10-17: mtime 17 minutes old, last record 26 hours old). Only records of
 * these three types carry a timestamp a person did something at.
 *
 * Cached on size and mtime, so a poll of an unchanged transcript reads nothing;
 * a changed one costs one tail read, parsed from the end until the first hit.
 */
const WORK_RECORD_TYPES = new Set(['user', 'assistant', 'system']);
const TIMESTAMP_KEY = Buffer.from('"timestamp"');
const lastWorkCache = new Map();

/** One long tool result can be a whole tail on its own, hence the second try. */
const LAST_WORK_TRIES = [256 * 1024, 4 * 1024 * 1024];

function lastWorkAt(file) {
  let st;
  try { st = fs.statSync(file); } catch { return null; }
  const hit = lastWorkHit(file, st);
  if (hit) return hit.at;
  let last = null;
  let tail = null;
  for (const want of LAST_WORK_TRIES) {
    tail = tailBytesSync(file, st.size, want);
    last = lastWorkInBytes(tail, st.size);
    if (last || want >= st.size) break;
  }
  return lastWorkKeep(file, st, last, tail);
}

/**
 * lastWorkAt with the stat and the tail read on libuv's pool, never on the loop:
 * the same cache, the same tries, the same parse over the same bytes.
 *
 * ⚠ WHY (Train F, 2026-12-05). The project watch asked this of every member on
 * every pass, and on this host a read of a transcript Claude is appending to
 * can wait in the kernel (state D, `__lock_buffer`) for the filesystem journal:
 * the whole daemon waited with it, for 7-42 s at a time. An unchanged member
 * costs one async stat. A file that changes during the read is remembered
 * under the stat taken before it, so the next look reads it again.
 */
async function lastWorkAtAsync(file) {
  let st;
  try { st = await fs.promises.stat(file); } catch { return null; }
  const hit = lastWorkHit(file, st);
  if (hit) return hit.at;
  let last = null;
  let tail = null;
  for (const want of LAST_WORK_TRIES) {
    tail = await tailBytesAsync(file, st.size, want);
    last = lastWorkInBytes(tail, st.size);
    if (last || want >= st.size) break;
  }
  // Not kept over a reading another look stored while this one read, of this
  // version or a later one (the same inode, at least this size, no older):
  // the next look would find the older one and read the unchanged file again.
  const cur = lastWorkCache.get(file);
  if (cur && cur.ino === st.ino && cur.size >= st.size && cur.mtimeMs >= st.mtimeMs) return last ? last.at : null;
  return lastWorkKeep(file, st, last, tail);
}

function lastWorkHit(file, st) {
  const hit = lastWorkCache.get(file);
  // The inode too: a transcript replaced by another of the same size and mtime is another file.
  return hit && hit.ino === st.ino && hit.size === st.size && hit.mtimeMs === st.mtimeMs ? hit : null;
}

function lastWorkKeep(file, st, last, tail) {
  if (lastWorkCache.size > 500) lastWorkCache.clear();
  const { at, turn } = last || { at: null, turn: null };
  const stop = stopInBytes(tail);
  if (stop && at !== null) stop.at ??= at * 1000;
  lastWorkCache.set(file, { size: st.size, mtimeMs: st.mtimeMs, ino: st.ino, at, turn, stop });
  return at;
}

/**
 * The stop over its account that the transcript ended on (lib/accountstop stopInBytes) when lastWorkAt or
 * lastWorkAtAsync last looked at it, or null. From memory: the same bytes answered both, and nothing is read here.
 */
function accountStopAt(file) {
  const seen = lastWorkCache.get(file);
  return seen ? seen.stop : null;
}

/** What the last work was for its turn then (turnOf), or null. From the same memory. */
function lastTurnAt(file) {
  const seen = lastWorkCache.get(file);
  return seen ? seen.turn : null;
}

/** `on`: Claude is in the middle of a turn. `over`: it has answered. Null: a message, an error, or no turn at all. */
function turnOf(rec) {
  const said = rec.message || {};
  if (rec.type === 'user') return Array.isArray(said.content) && said.content.some((b) => b && b.type === 'tool_result') ? 'on' : null;
  if (rec.type === 'system') return rec.subtype === 'turn_duration' || rec.subtype === 'stop_hook_summary' ? 'over' : null;
  if (rec.isApiErrorMessage === true) return null;
  return said.stop_reason === 'end_turn' ? 'over' : 'on';
}

/** The last min(size, want) bytes of `file` as of `size`; null when it cannot be read. A short read leaves zeros. */
function tailBytesSync(file, size, want) {
  const len = Math.min(size, want);
  if (len <= 0) return null;
  const buf = Buffer.alloc(len);
  let fd;
  try {
    fd = fs.openSync(file, 'r');
    fs.readSync(fd, buf, 0, len, size - len);
  } catch { return null; } finally { if (fd !== undefined) try { fs.closeSync(fd); } catch { /* closed */ } }
  return buf;
}

/** tailBytesSync, read on libuv's pool. */
async function tailBytesAsync(file, size, want) {
  const len = Math.min(size, want);
  if (len <= 0) return null;
  const buf = Buffer.alloc(len);
  let fh;
  try {
    fh = await fs.promises.open(file, 'r');
    await fh.read(buf, 0, len, size - len);
  } catch { return null; } finally { if (fh) await fh.close().catch(() => { /* closed */ }); }
  return buf;
}

/** The last work record in `buf`, the file's last bytes as of `size`: { at, turn }, its time and turnOf it; or null. */
function lastWorkInBytes(buf, size) {
  if (!buf) return null;
  const len = buf.length;
  // Line by line from the end, on the raw bytes: only a line that can answer is
  // decoded, and a record that names another type first (the `api-request`
  // records Claude Code now writes between turns, up to MBs each) is passed over
  // unread — see [leadingType].
  for (let b = buf.length; ;) {
    const nl = b > 0 ? buf.lastIndexOf(0x0a, b - 1) : -1;
    const a = nl + 1;
    // Started mid-file: the first line is the end of a record, not a record.
    if (a === 0 && size > len) return null;
    if (b > a && buf[a] === 0x7b /* { */ && buf.subarray(a, b).indexOf(TIMESTAMP_KEY) !== -1) {
      const t = leadingType(buf, a, b);
      if (t === null || WORK_RECORD_TYPES.has(t)) {
        let d;
        try { d = JSON.parse(buf.toString('utf8', a, b)); } catch { d = null; }
        if (d && WORK_RECORD_TYPES.has(d.type) && typeof d.timestamp === 'string') {
          const ms = Date.parse(d.timestamp);
          if (Number.isFinite(ms)) return { at: Math.floor(ms / 1000), turn: turnOf(d) };
        }
      }
    }
    if (nl === -1) return null;
    b = nl;
  }
}

/** The most of a member's tail sentMessageSince looks through. */
const SENT_TAIL_MAX = 8 * 1024 * 1024;
const SENT_MESSAGE_KEY = '"name":"SendMessage"';

/**
 * Whether a member's transcript gained a SendMessage call after byte `offset`
 * (the project watch's "did it make contact"): the last min(new bytes, 8 MB).
 * Sync, for a caller that must stay sync; the watch uses sentMessageSinceAsync.
 */
function sentMessageSince(file, offset) {
  if (!file || !Number.isFinite(offset)) return false;
  try {
    const size = fs.statSync(file).size;
    if (size <= offset) return false;
    const len = Math.min(size - offset, SENT_TAIL_MAX);
    const fd = fs.openSync(file, 'r');
    try {
      const buf = Buffer.alloc(len);
      fs.readSync(fd, buf, 0, len, size - len);
      return buf.toString('utf8').includes(SENT_MESSAGE_KEY);
    } finally { fs.closeSync(fd); }
  } catch { return false; }
}

/** sentMessageSince with the stat and the read on libuv's pool (see lastWorkAtAsync for why). */
async function sentMessageSinceAsync(file, offset) {
  if (!file || !Number.isFinite(offset)) return false;
  try {
    const size = (await fs.promises.stat(file)).size;
    if (size <= offset) return false;
    const len = Math.min(size - offset, SENT_TAIL_MAX);
    const fh = await fs.promises.open(file, 'r');
    try {
      const buf = Buffer.alloc(len);
      await fh.read(buf, 0, len, size - len);
      return buf.toString('utf8').includes(SENT_MESSAGE_KEY);
    } finally { await fh.close().catch(() => { /* closed */ }); }
  } catch { return false; }
}

/**
 * What a LIST row takes from a transcript: Claude Code's own title and the
 * permission mode, exactly as `readTranscript(file, { limit: 1 })` reports them.
 *
 * ⚠ CACHED ON SIZE AND MTIME, like lastWorkAt. The session list and the chat
 * list are polled by every client every few seconds, and both read this for
 * every row on every poll — a tail read and parse per session or chat, of a
 * file that had not changed since the last poll. A row whose transcript has not
 * moved now costs one stat.
 */
const headCache = new Map();

/** The kept head of `file` when `st` (a stat of it) is the version it was read from, else null. */
function headHit(file, st) {
  const hit = headCache.get(file);
  // The inode too: a transcript replaced by another of the same size and mtime is another file.
  return hit && hit.ino === st.ino && hit.size === st.size && hit.mtimeMs === st.mtimeMs ? hit.head : null;
}

function headOf(t) {
  return { title: t.title, customTitle: t.customTitle, customTitles: t.customTitles || [], permissionMode: t.permissionMode };
}

function headKeep(file, st, head) {
  if (headCache.size > 500) headCache.clear();
  headCache.set(file, { ino: st.ino, size: st.size, mtimeMs: st.mtimeMs, head });
  return head;
}

function transcriptHead(file) {
  const st = fs.statSync(file);
  const hit = headHit(file, st);
  if (hit) return hit;
  return headKeep(file, st, headOf(readTranscript(file, { limit: 1 })));
}

/**
 * transcriptHead with the stat and the read on libuv's pool, never on the loop: the same cache,
 * and the same readTranscript over the same bytes, handed to it already read.
 *
 * ⚠ WHY (Train F, F-b). The session list asks this of every row on every poll of every client,
 * and a moved transcript is one Claude is appending to: on this host such a read can wait in the
 * kernel for the filesystem journal, and the whole daemon waited with it (lastWorkAtAsync). A
 * file that changed while it was read is not kept, so the next look reads it again.
 */
async function transcriptHeadAsync(file) {
  const st = await fs.promises.stat(file);
  const hit = headHit(file, st);
  if (hit) return hit;
  const head = headOf(await readTranscriptTailAsync(file, st, { limit: 1 }));
  const now = await fs.promises.stat(file).catch(() => null);
  if (!now || now.ino !== st.ino || now.size !== st.size || now.mtimeMs !== st.mtimeMs) return head;
  // Not kept over a reading another look stored meanwhile, of this version or a later one.
  const cur = headCache.get(file);
  if (cur && cur.ino === st.ino && cur.size >= st.size && cur.mtimeMs >= st.mtimeMs) return head;
  return headKeep(file, st, head);
}

/** How much of a transcript's end readTranscriptTailAsync reads first: four of the cold open's first windows. */
const TAIL_READ_AHEAD_BYTES = 4 * TAIL_BYTES;

/**
 * readTranscript(file, { limit }) of the tail, with its bytes read on libuv's pool first: the last
 * TAIL_READ_AHEAD_BYTES as of `st` (the caller's stat; its size is the end), handed over as the
 * window (windowOf), so the cold open's window probe reads nothing itself.
 *
 * A tail whose last bytes hold too few events (one base64 image line, a run of them) has the
 * probe widen below what was read. That read was made on the loop; now the window refuses it
 * (WindowShort) and the tail is read again with the read-ahead at least doubled, off the loop
 * too, up to the cap the probe itself stops at (WINDOW_MAX_BYTES): a read-ahead of the whole
 * file or of the cap holds every byte the probe can ask for, and is the last try. One byte more
 * than `want` is read: the byte before a window of exactly `want`, which says whether its first
 * line is whole (windowAtBoundary). Throws when the file cannot be read, as readTranscript does.
 */
async function readTranscriptTailAsync(file, st, { limit }) {
  for (let want = TAIL_READ_AHEAD_BYTES; ;) {
    const bytes = st.size > 0 ? await tailBytesAsync(file, st.size, want + 1) : Buffer.alloc(0);
    if (!bytes) throw new Error('transcript unreadable');
    const lo = st.size - bytes.length;
    const last = lo === 0 || want >= WINDOW_MAX_BYTES;
    try {
      return readTranscript(file, { limit, _win: windowOf(file, st, lo, bytes, st.size, { readsBelow: last }) });
    } catch (e) {
      if (!(e instanceof WindowShort)) throw e;
      want = Math.min(WINDOW_MAX_BYTES, Math.max(2 * want, st.size - e.start));
    }
  }
}

module.exports = { readTranscript, digestToolInput, workflowName, textOf, liveActivity, machineText, describeMachineText, humanRemainder, parseAsk, startsAtBoundary,
  injectedByTool, typedByHuman, notificationEcho, skillNameFromBody,
  peerBody, peerNote, peerNoteFromQueue, projectRelayNote, unwrapPasted, lastWorkAt, lastWorkAtAsync, accountStopAt, lastTurnAt,
  sentMessageSince, sentMessageSinceAsync, transcriptHead, transcriptHeadAsync, readTranscriptTailAsync, windowOf,
  WindowShort, DRAIN_LOOKBACK_BYTES, firstElement, CROSS_TAG, AGENT_TAG, contextBreakdownBody,
};
