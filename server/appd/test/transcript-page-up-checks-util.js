'use strict';
// Shared by the E3 hostile check's tests (transcript-page-up-checks-*.test.js). Scratch files only, no
// daemon. Loads the reader under test (this tree's lib/transcript.js) and, side by side,
// the reader as it was at d4c40158, compiled in place from git with lib/ as its folder so
// its own requires resolve exactly as the live one's do. Nothing is written into lib/.
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const Module = require('node:module');
const { execFileSync } = require('node:child_process');

const MiB = 1024 * 1024;
const CAP = 64 * MiB;
const T = '2026-07-27T08:00:00.000Z';
const TOO_LARGE = /^One record was too large to show/;
const NOTE = '<too large>';

const CLONE = path.resolve(__dirname, '..', '..', '..');
const LIB = path.join(__dirname, '..', 'lib');

const loaded = new Map();
/** The reader as it was at `rev`, its relative requires resolved from lib/. */
function readerAt(rev) {
  if (loaded.has(rev)) return loaded.get(rev);
  const src = execFileSync('git', ['-C', CLONE, 'show', `${rev}:server/appd/lib/transcript.js`],
    { encoding: 'utf8', maxBuffer: 64 * MiB });
  const file = path.join(LIB, `transcript-at-${rev}.js`);
  const m = new Module(file, module);
  m.filename = file;
  m.paths = Module._nodeModulePaths(LIB);
  m._compile(src, file);
  loaded.set(rev, m.exports);
  return m.exports;
}

const NEW = require('../lib/transcript');
/** The reader a property test runs against: this tree's, or d4c40158's with CHECK_E3_READER=old (to see it red). */
const UNDER_TEST = process.env.CHECK_E3_READER === 'old' ? readerAt('d4c40158') : NEW;

const dirs = [];
function scratch() {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'page-up-checks-'));
  dirs.push(d);
  return d;
}
function cleanup() { for (const d of dirs.splice(0)) fs.rmSync(d, { recursive: true, force: true }); }

const userLine = (text) => JSON.stringify({ type: 'user', message: { content: text }, timestamp: T, isSidechain: false });

/**
 * Writes a transcript record by record. Specs:
 *   'txt'                         a small user record
 *   { text, crlf }                the same, ending \r\n when crlf
 *   { pad: n, text, crlf }        a user record of EXACTLY n bytes (spaces before its end), dense
 *   { hole: n }                   n bytes no read can parse (zeros, sparse) ending in \n
 *   { partial: n } / { partial: 'txt' }   a last line with no newline (a hole, or a cut record)
 *   { blank: k }                  k empty lines
 * Returns the file, its size and each record's [start, end) and what a reader should draw.
 */
function writeLayout(specs, dir = scratch()) {
  const file = path.join(dir, `t-${Math.random().toString(36).slice(2)}.jsonl`);
  const fd = fs.openSync(file, 'w');
  const recs = [];
  let at = 0;
  const put = (b) => { fs.writeSync(fd, b, 0, b.length, at); at += b.length; };
  const spaces = Buffer.alloc(MiB, 0x20);
  try {
    for (const s0 of specs) {
      const s = typeof s0 === 'string' ? { text: s0 } : s0;
      const start = at;
      if (s.blank != null) {
        put(Buffer.from('\n'.repeat(s.blank)));
        continue;
      }
      if (s.hole != null) {
        fs.writeSync(fd, Buffer.from('\n'), 0, 1, at + s.hole - 1);
        at += s.hole;
        recs.push({ start, end: at, text: null, size: s.hole, complete: true });
        continue;
      }
      if (s.partial != null) {
        if (typeof s.partial === 'number') {
          fs.writeSync(fd, Buffer.from(' '), 0, 1, at + s.partial - 1);
          at += s.partial;
        } else {
          const b = Buffer.from(userLine(s.partial));
          put(b.subarray(0, Math.floor(b.length / 2)));
        }
        recs.push({ start, end: at, text: null, size: at - start, complete: false });
        continue;
      }
      const eol = s.crlf ? '\r\n' : '\n';
      const head = Buffer.from(userLine(s.text));
      if (s.pad == null) {
        put(Buffer.concat([head, Buffer.from(eol)]));
      } else {
        if (s.pad < head.length + eol.length) throw new Error(`pad ${s.pad} too small for ${s.text}`);
        put(head);
        let left = s.pad - head.length - eol.length;
        while (left > 0) { const n = Math.min(left, spaces.length); put(spaces.subarray(0, n)); left -= n; }
        put(Buffer.from(eol));
      }
      recs.push({ start, end: at, text: s.text, size: at - start, complete: true });
    }
  } finally { fs.closeSync(fd); }
  if (fs.statSync(file).size !== at) throw new Error('layout size mismatch');
  return { file, size: at, recs };
}

/** What paging UP must show: each complete record's text, a note per record over the cap. */
function expectedUp(l) {
  const out = [];
  for (const r of l.recs) {
    if (!r.complete) continue;
    if (r.size > CAP) out.push(NOTE);
    else if (r.text != null) out.push(r.text);
  }
  return out;
}
/** What reading DOWN must show: each complete record's text that fits the window; no notes. */
function expectedDown(l) {
  return l.recs.filter((r) => r.complete && r.size <= CAP && r.text != null).map((r) => r.text);
}

const seen = (events) => events.map((e) => (e.kind === 'system' && TOO_LARGE.test(e.text || '') ? NOTE : e.text));

/**
 * Pages up as the apps do (a cold open, then `until` = the previous windowStart) and
 * checks each page the way EarlierPages.launchPage/readBack accept one. Returns
 * { pages, shown } or { error } (a page that reaches no further back, an until asked twice).
 */
function walkUp(reader, file, limit, maxPages = 2000) {
  const pages = [reader.readTranscript(file, { limit })];
  const asked = new Set();
  for (let until = pages[0].windowStart; until > 0; until = pages[0].windowStart) {
    if (asked.has(until)) return { error: `until ${until} asked twice`, pages };
    if (asked.size >= maxPages) return { error: `still paging after ${maxPages} pages`, pages };
    asked.add(until);
    const p = reader.readTranscript(file, { until, limit });
    if (!(p.windowStart < until)) {
      return { error: `page until ${until} reaches no further back (windowStart ${p.windowStart}, ${p.events.length} events)`, pages };
    }
    if (p.nextOffset !== until) return { error: `page until ${until} ends at ${p.nextOffset}`, pages };
    pages.unshift(p);
  }
  return { pages, shown: seen(pages.flatMap((p) => p.events)) };
}

/**
 * Reads DOWN from 0. `chunk` null: live-tail polls (`offset` alone, nextOffset to
 * nextOffset). `chunk` n: the apps' forward reads (`offset` + `until` = offset + n,
 * reaching four times as far when a read holds no whole record).
 */
function walkDown(reader, file, size, chunk = null) {
  const events = [];
  const pages = [];
  let pos = 0;
  let reach = chunk;
  for (let i = 0; i < 5000 && pos < size; i++) {
    const opts = chunk == null ? { offset: pos, limit: 100000 } : { offset: pos, until: Math.min(size, pos + reach), limit: 100000 };
    const p = reader.readTranscript(file, opts);
    pages.push({ opts, windowStart: p.windowStart, nextOffset: p.nextOffset, n: p.events.length });
    if (p.nextOffset <= pos) {
      if (chunk == null || pos + reach >= size) break;   // only a partial last line is left
      reach *= 4;
      continue;
    }
    if (p.windowStart < pos) return { error: `read from ${pos} starts before it (${p.windowStart})`, pages };
    events.push(...p.events);
    pos = p.nextOffset;
    reach = chunk;
  }
  return { pages, shown: seen(events), end: pos };
}

/** Records every Buffer allocation's size and every fs.readSync byte count while fn runs. */
function meter(fn) {
  const sizes = [];
  let bytesRead = 0;
  let reads = 0;
  const a = Buffer.allocUnsafe;
  const b = Buffer.alloc;
  const c = Buffer.allocUnsafeSlow;
  const r = fs.readSync;
  Buffer.allocUnsafe = (n, ...x) => { sizes.push(n); return a.call(Buffer, n, ...x); };
  Buffer.alloc = (n, ...x) => { sizes.push(n); return b.call(Buffer, n, ...x); };
  Buffer.allocUnsafeSlow = (n, ...x) => { sizes.push(n); return c.call(Buffer, n, ...x); };
  fs.readSync = (...x) => { const n = r.apply(fs, x); bytesRead += n; reads += 1; return n; };
  try {
    const result = fn();
    return { result, sizes, bytesRead, reads, allocated: sizes.reduce((s, n) => s + n, 0), largest: Math.max(0, ...sizes) };
  } finally {
    Buffer.allocUnsafe = a; Buffer.alloc = b; Buffer.allocUnsafeSlow = c; fs.readSync = r;
  }
}

/** A seeded PRNG (mulberry32), so a red case can be replayed from its seed. */
function rng(seed) {
  let s = seed >>> 0;
  return () => {
    s = (s + 0x6D2B79F5) >>> 0;
    let t = s;
    t = Math.imul(t ^ (t >>> 15), t | 1);
    t ^= t + Math.imul(t ^ (t >>> 7), t | 61);
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

module.exports = {
  MiB, CAP, T, TOO_LARGE, NOTE, NEW, UNDER_TEST, readerAt, scratch, cleanup, userLine, writeLayout,
  expectedUp, expectedDown, seen, walkUp, walkDown, meter, rng,
};
