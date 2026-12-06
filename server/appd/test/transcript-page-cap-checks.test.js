'use strict';
// Hostile checks of the 256 KB earlier-history pages (historyStart / drawGuess /
// pageCut). Scratch files only, no daemon. Each test is an attack:
//   1. walking to the top over real-shaped records gives every event once, in order,
//      the same as the base reader's walk (by mark, not by count);
//   2. a page is never empty above the top, whatever the window guess said;
//   3. hidden records told from raw bytes: shown ones never hidden, and back;
//   5. a ruler jump (four reads back from the next message) still lands;
//   6. read cost per page (measured, printed as a diagnostic).
// CHECK_PAGECAP_READER=base runs the attacks against the reader before the change.

const { test, after, afterEach } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const u = require('./transcript-page-up-checks-util');

const BASE = u.readerAt('7d3a0fd7');
const NEW = process.env.CHECK_PAGECAP_READER === 'base' ? BASE : u.NEW;
const KB = 1024;
const MiB = u.MiB;
const PAGE = 256 * KB;
after(() => u.cleanup());
const realReadSync = fs.readSync;
afterEach(() => { fs.readSync = realReadSync; });

// ---- records in Claude Code's own key order --------------------------------------
const T0 = Date.parse('2026-11-02T08:00:00.000Z');
let tick = 0;
let serial = 0;
const ts = () => new Date(T0 + (tick++) * 1000).toISOString();
const uid = () => `00000000-0000-4000-8000-${String(serial++).padStart(12, '0')}`;
let markNo = 0;
const mk = (p = 'CK') => `${p}${String(markNo++).padStart(5, '0')}`;
const fill = (n, c = 'x') => c.repeat(Math.max(0, n));
const MB_TEXT = String.fromCodePoint(0x65e5, 0x672c, 0x8a9e, 0x1f642, 0xe9);   // 3+3+3+4+2 bytes

const head = (side = false) => ({ parentUuid: 'p', isSidechain: side, userType: 'external', cwd: '/work/app', sessionId: 's', version: '2.1.300', gitBranch: 'main' });
const person = (text) => ({ ...head(), type: 'user', message: { role: 'user', content: text }, uuid: uid(), timestamp: ts() });
const reply = (block, side = false) => ({
  ...head(side),
  message: { id: 'msg_1', type: 'message', role: 'assistant', model: 'model-x', content: [block], stop_reason: null, usage: { input_tokens: 1, output_tokens: 1 } },
  requestId: 'req_1', type: 'assistant', uuid: uid(), timestamp: ts(),
});
const result = (id, text) => ({
  ...head(), type: 'user', message: { role: 'user', content: [{ tool_use_id: id, type: 'tool_result', content: text, is_error: false }] },
  uuid: uid(), timestamp: ts(), toolUseResult: { stdout: text, stderr: '', interrupted: false },
});
const request = (kb) => ({ type: 'api-request', sessionId: 's', uuid: uid(), timestamp: ts(), body: { system: [{ type: 'text', text: fill(kb * KB, 'r') }] } });
const requestLate = (kb) => ({ sessionId: 's', uuid: uid(), type: 'api-request', timestamp: ts(), body: { text: fill(kb * KB, 'r') } });
const blob = (kb) => ({ type: 'api-request-blob', sessionId: 's', uuid: uid(), data: fill(kb * KB, 'b') });
const summary = (text) => ({ ...head(), type: 'user', message: { role: 'user', content: text }, isVisibleInTranscriptOnly: true, isCompactSummary: true, uuid: uid(), timestamp: ts() });
const sysRec = (content, subtype) => ({ ...head(), type: 'system', subtype, content, isMeta: false, timestamp: ts(), uuid: uid(), level: 'info' });

/** Writes records one by one; each knows the marks it should show (CK…) and its results (RS…). */
function writer(dir = u.scratch()) {
  const file = path.join(dir, `c-${serial++}.jsonl`);
  const fd = fs.openSync(file, 'w');
  let at = 0;
  const recs = [];
  const put = (b) => { fs.writeSync(fd, b, 0, b.length, at); at += b.length; };
  const spaces = Buffer.alloc(MiB, 0x20);
  const w = {
    file,
    line(o, marks = [], results = [], eol = '\n') {
      const start = at;
      put(Buffer.from((typeof o === 'string' ? o : JSON.stringify(o)) + eol));
      recs.push({ start, end: at, marks, results });
      return start;
    },
    /** A record of exactly n bytes: the JSON, spaces, a newline. */
    pad(o, n, marks) {
      const start = at;
      const h = Buffer.from(JSON.stringify(o));
      put(h);
      for (let left = n - h.length - 1; left > 0;) { const k = Math.min(left, spaces.length); put(spaces.subarray(0, k)); left -= k; }
      put(Buffer.from('\n'));
      recs.push({ start, end: at, marks, results: [] });
    },
    /** n bytes no read can parse (zeros, sparse) ending in a newline. */
    hole(n) { fs.writeSync(fd, Buffer.from('\n'), 0, 1, at + n - 1); at += n; },
    blank(k) { put(Buffer.from('\n'.repeat(k))); },
    partial(o) { const b = Buffer.from(JSON.stringify(o)); put(b.subarray(0, b.length >> 1)); },
    close() { fs.closeSync(fd); return { file, size: at, recs, want: recs.flatMap((r) => r.marks), results: recs.flatMap((r) => r.results).sort() }; },
  };
  return w;
}

// What a list of events shows: the CK marks outside a card's result, in order, and
// the RS marks of results (a card's, or a result drawn on its own), as a sorted set.
const CK = /CK\d{5}/g;
const RS = /RS\d{5}/g;
function shown(events) {
  const marks = [];
  const results = [];
  for (const e of events) {
    if (e.kind === 'system' && u.TOO_LARGE.test(e.text || '')) { marks.push(u.NOTE); continue; }
    const { result: r, ...rest } = e;
    marks.push(...new Set(JSON.stringify(rest).match(CK) || []));   // a card names its mark in several fields
    if (typeof r === 'string') results.push(...(r.match(RS) || []));
  }
  return { marks, results: results.sort() };
}
const pageBytes = (p) => Buffer.byteLength(JSON.stringify(p));

// A tiny seeded PRNG: the same file every run.
function rng(seed) { let s = seed >>> 0; return () => { s = (s * 1664525 + 1013904223) >>> 0; return s / 2 ** 32; }; }

/** A conversation of real shapes, in a seeded order; `huge` adds a record over the window. */
function realShaped({ huge = true, seed = 7 } = {}) {
  const w = writer();
  const r = rng(seed);
  const pick = (n) => Math.floor(r() * n);
  const items = [];
  const add = (k, f) => { for (let i = 0; i < k; i++) items.push(f); };
  add(220, () => { const m = mk(); w.line(person(`${m} ${fill(pick(400))}`), [m]); });
  add(220, () => { const m = mk(); w.line(reply({ type: 'text', text: `${m} ${fill(pick(2000))}` }), [m]); });
  add(300, () => {   // a tool call: the card, a request, the result (cut to 600 on the wire)
    const m = mk(); const rs = mk('RS'); const id = `toolu_${m}`;
    w.line(reply({ type: 'tool_use', id, name: 'Bash', input: { command: `echo ${m} ${fill(pick(150))}` } }), [m]);
    if (r() < 0.5) w.line(request(16));
    w.line(result(id, `${rs} ${fill(1000 + pick(6000))}`), [], [rs]);
  });
  add(100, () => { const m = mk(); w.line(reply({ type: 'thinking', thinking: `${m} ${fill(pick(4000))}`, signature: 'sig' }), [m]); });
  add(60, () => w.line(reply({ type: 'thinking', thinking: '', signature: 'sig' })));   // redacted: draws nothing
  add(20, () => { for (let i = 0, k = 2 + pick(10); i < k; i++) w.line(request(64)); if (r() < 0.5) w.line(blob(8)); });
  add(5, () => { const m = mk(); w.line(summary(`${m} This session is being continued. ${fill(30 * KB)}`), [m]); });
  add(5, () => { const m = mk(); w.line(sysRec(`Conversation compacted ${m}`, 'compact_boundary'), [m]); });
  add(40, () => { const m = mk(); w.line(reply({ type: 'text', text: `${m} side ${fill(pick(800))}` }, true), [m]); });
  add(60, () => { const m = mk(); w.line(person(`${m} ${MB_TEXT.repeat(1 + pick(30000))}`), [m]); });   // multi-byte, up to ~450 KB
  add(30, () => { const m = mk(); w.line(reply({ type: 'text', text: `${m} crlf ${fill(pick(500))}` }), [m], [], '\r\n'); });
  add(10, () => w.blank(1 + pick(3)));
  add(4, () => { const m = mk(); w.line(person(`${m} ${fill(200 * KB + pick(150 * KB))}`), [m]); });
  // Hidden or shown by raw bytes: a request whose `type` is not first is still hidden;
  // a message whose text holds the words of a hidden type is still shown.
  add(10, () => w.line(requestLate(32)));
  add(10, () => { const m = mk(); w.line(person(`${m} {"type":"api-request","x":1} ${fill(pick(300))}`), [m]); });
  add(10, () => { const m = mk(); w.line({ type: 'user', message: { role: 'user', content: `${m} type-first` }, timestamp: ts(), isSidechain: false }, [m]); });
  add(5, () => {   // `type` spelled with an escape: only JSON.parse can read it
    const m = mk();
    const esc = String.fromCharCode(92) + 'u0075ser';
    w.line(`{"type":"${esc}","message":{"role":"user","content":"${m} escaped"},"timestamp":"${ts()}","isSidechain":false}`, [m]);
  });
  for (let i = items.length - 1; i > 0; i--) { const j = pick(i + 1); [items[i], items[j]] = [items[j], items[i]]; }
  const at = huge ? Math.floor(items.length * 0.6) : -1;
  items.forEach((f, i) => {
    if (i === at) w.pad(person(mk()), 64 * MiB + 4096, [u.NOTE]);
    f();
  });
  // The live end: a few short turns and a half-written last line.
  for (let i = 0; i < 6; i++) { const m = mk(); w.line(person(m), [m]); }
  w.partial(person('half written'));
  return w.close();
}

/** Walks up from the tail; returns the pages oldest first, failing on a page that reaches no further back. */
function walk(reader, l, limit) {
  const r = u.walkUp(reader, l.file, limit, 20000);
  assert.ok(!r.error, r.error);
  return r.pages;
}

let realFile = null;
const real = () => (realFile = realFile || realShaped());

test('attack 1: walking to the top over real-shaped records shows every event once, in order, as the base reader did', () => {
  const l = real();
  const pagesNew = walk(NEW, l, 400);
  const got = shown(pagesNew.flatMap((p) => p.events));
  assert.deepStrictEqual(got.marks, l.want, 'limit 400: the marks shown, in order');
  assert.deepStrictEqual(got.results, l.results, 'limit 400: every result once');
  const pagesBase = walk(BASE, l, 400);
  const was = shown(pagesBase.flatMap((p) => p.events));
  assert.deepStrictEqual(got.marks, was.marks, 'the same marks as the base walk');
  assert.deepStrictEqual(got.results, was.results, 'the same results as the base walk');
  assert.strictEqual(pagesNew[0].windowStart, 0);
});

test('attack 1: the same walk with limit 7 and limit 1 (page edges on nearly every record)', () => {
  const l = realShaped({ huge: false, seed: 11 });
  for (const limit of [7, 1]) {
    const got = shown(walk(NEW, l, limit).flatMap((p) => p.events));
    assert.deepStrictEqual(got.marks, l.want, `limit ${limit}: the marks shown, in order`);
    assert.deepStrictEqual(got.results, l.results, `limit ${limit}: every result once`);
  }
});

test('attack 2: every history page of the real-shaped walk sends at most 256 KB or holds one record', () => {
  const l = real();
  const pages = walk(NEW, l, 400).slice(0, -1);   // the last is the tail
  const starts = l.recs.map((r) => r.start);
  for (const p of pages) {
    const bytes = pageBytes(p);
    if (bytes <= PAGE) continue;
    // Over: allowed only when the page is one record (all its events from one start).
    const inside = starts.filter((s) => s >= p.windowStart && s < p.nextOffset);
    const drawn = l.recs.filter((r) => r.start >= p.windowStart && r.start < p.nextOffset && r.marks.length);
    assert.ok(drawn.length <= 1, `page ${p.windowStart}..${p.nextOffset}: ${bytes} bytes from ${drawn.length} drawing records (${inside.length} records)`);
  }
});

// ---- attack 2: a guess far ABOVE what a record draws ---------------------------
function emptyPages(pages) {
  return pages.slice(0, -1).filter((p) => p.windowStart > 0 && p.events.length === 0)
    .map((p) => `${p.windowStart}..${p.nextOffset}`);
}

test('attack 2: a system record of 300 KB, which draws nothing, never makes a page of zero events above the top', () => {
  const w = writer();
  for (let i = 0; i < 40; i++) { const m = mk(); w.line(person(m), [m]); }
  w.line(sysRec(fill(300 * KB, 'h'), undefined));   // over 400 characters: the reader drops it
  for (let i = 0; i < 400; i++) { const m = mk(); w.line(reply({ type: 'text', text: `${m} ${fill(KB)}` }), [m]); }
  const l = w.close();
  assert.deepStrictEqual(emptyPages(walk(BASE, l, 400)), [], 'precondition: the base walk has no empty page');
  const pages = walk(NEW, l, 400);
  assert.deepStrictEqual(shown(pages.flatMap((p) => p.events)).marks, l.want, 'nothing lost');
  assert.deepStrictEqual(emptyPages(pages), [], 'pages of zero events above the top');
});

test('attack 2: a 300 KB paste, a redacted thinking record, a 300 KB answer: no page of zero events above the top', () => {
  const w = writer();
  for (let i = 0; i < 40; i++) { const m = mk(); w.line(person(m), [m]); }
  const m1 = mk();
  w.line(person(`${m1} ${fill(300 * KB)}`), [m1]);
  w.line(reply({ type: 'thinking', thinking: '', signature: 'sig' }));
  const m2 = mk();
  w.line(reply({ type: 'text', text: `${m2} ${fill(300 * KB)}` }), [m2]);
  for (let i = 0; i < 40; i++) { const m = mk(); w.line(person(m), [m]); }
  const l = w.close();
  assert.deepStrictEqual(emptyPages(walk(BASE, l, 400)), [], 'precondition: the base walk has no empty page');
  const pages = walk(NEW, l, 400);
  assert.deepStrictEqual(shown(pages.flatMap((p) => p.events)).marks, l.want, 'nothing lost');
  assert.deepStrictEqual(emptyPages(pages), [], 'pages of zero events above the top');
});

// ---- attack 2: a guess far BELOW what a record draws (question cards) ----------
test('attack 2 (guard): question cards whose drawn size is far above the guess: pages stay at 256 KB, nothing lost', () => {
  const w = writer();
  for (let i = 0; i < 300; i++) {
    const m = mk(); const id = `toolu_${m}`;
    const q = (k) => ({ question: `${m} q${k} ${fill(200)}`, header: `h${k}`, multiSelect: false,
      options: [0, 1, 2, 3].map((o) => ({ label: `o${o}`, description: fill(300) })) });
    w.line(reply({ type: 'tool_use', id, name: 'AskUserQuestion', input: { questions: [0, 1, 2, 3].map(q) } }), [m]);
    w.line(result(id, 'User has answered your questions'));
  }
  const l = w.close();
  const pages = walk(NEW, l, 400);
  assert.deepStrictEqual(shown(pages.flatMap((p) => p.events)).marks, l.want);
  for (const p of pages.slice(0, -1)) assert.ok(pageBytes(p) <= PAGE || p.events.length === 1, `${p.events.length} events, ${pageBytes(p)} bytes`);
});

// ---- attack 3: one page, every record decided on its own -----------------------
test('attack 3 (guard): hidden and shown records told from raw bytes, page by page and record by record', () => {
  const w = writer();
  const esc = String.fromCharCode(92) + 'u0075ser';
  for (let i = 0; i < 12; i++) {
    let m = mk(); w.line(person(`${m} not-first`), [m]);
    w.line(requestLate(8));
    m = mk(); w.line(person(`${m} says {"type":"api-request"} and "type":"api-request-blob"`), [m]);
    m = mk(); w.line(reply({ type: 'tool_use', id: `toolu_${m}`, name: 'Bash', input: { type: 'api-request', command: `echo ${m}` } }), [m]);
    w.line(request(8));
    w.line(blob(4));
    m = mk(); w.line(`{"type":"${esc}","message":{"role":"user","content":"${m}"},"timestamp":"${ts()}"}`, [m]);
    m = mk(); w.line({ type: 'user', message: { role: 'user', content: `${m} first` }, timestamp: ts() }, [m]);
    m = mk(); w.line({ type: 'assistant', message: { role: 'assistant', content: [{ type: 'text', text: `${m} first` }] }, timestamp: ts() }, [m]);
  }
  const l = w.close();
  const one = NEW.readTranscript(l.file, { until: l.size, limit: 400 });
  assert.deepStrictEqual(shown(one.events).marks, l.want);
  assert.deepStrictEqual(shown(one.events).marks, shown(BASE.readTranscript(l.file, { until: l.size, limit: 400 }).events).marks);
  for (const limit of [1, 2, 3]) assert.deepStrictEqual(shown(walk(NEW, l, limit).flatMap((p) => p.events)).marks, l.want, `limit ${limit}`);
});

// ---- attack 5: the ruler jump --------------------------------------------------
/** EarlierPages.readBack: from `end`, at most `max` pages back until one starts at or above `at`. */
function readBack(reader, file, at, end, max = 50) {
  let until = end;
  for (let reads = 1; reads <= max; reads++) {
    const p = reader.readTranscript(file, { until, limit: 400 });
    if (p.windowStart >= until || p.nextOffset !== until) return { reads, failed: true };
    if (p.windowStart <= at) return { reads, events: p.events.length };
    until = p.windowStart;
  }
  return { reads: Infinity };
}

test('attack 5: a ruler jump to a message at 10 % of a 200 MB file, a long turn after it, lands within the app\'s MAX_READS = 8', () => {
  const w = writer();
  for (let i = 0; i < 3; i++) w.hole(8 * MiB);
  for (let i = 0; i < 50; i++) { const m = mk(); w.line(person(`${m} earlier`), [m]); }
  const target = mk();
  const at = w.line(person(`${target} the message the ruler jumps to`), [target]);
  // One long turn: 1,200 tool calls (a 3 KB output each, cut to 600 characters on
  // the wire), a short note and a thinking block every eighth, a request per call.
  for (let i = 0; i < 1200; i++) {
    const m = mk(); const rs = mk('RS'); const id = `toolu_${m}`;
    if (i % 8 === 0) { const t = mk(); w.line(reply({ type: 'thinking', thinking: `${t} ${fill(1000)}`, signature: 'sig' }), [t]); }
    w.line(reply({ type: 'tool_use', id, name: 'Bash', input: { command: `echo ${m} ${fill(110)}` } }), [m]);
    w.line(request(24));
    w.line(result(id, `${rs} ${fill(3 * KB)}`), [], [rs]);
    if (i % 8 === 7) { const t = mk(); w.line(reply({ type: 'text', text: `${t} ${fill(250)}` }), [t]); }
  }
  const next = mk();
  const end = w.line(person(`${next} the next message`), [next]);
  for (let i = 0; i < 20; i++) w.hole(8 * MiB);
  for (let i = 0; i < 30; i++) { const m = mk(); w.line(person(m), [m]); }
  const l = w.close();
  assert.ok(l.size > 190 * MiB && at < l.size * 0.12, `file ${l.size}, target at ${at}`);
  const base = readBack(BASE, l.file, at, end);
  assert.ok(!base.failed && base.reads <= 4, `precondition: the base reader lands in ${base.reads} reads`);
  const now = readBack(NEW, l.file, at, end);
  assert.ok(!now.failed, 'a read failed');
  // 4 → 8 (owner, 12-05): with 256 KB pages this turn (~1.21 MB of events) cannot fit in 4 pages (≤ ~1.04 MB);
  // the app's readBack now allows MAX_READS = 8, which is what a jump must land within.
  assert.ok(now.reads <= 8, `the jump needs ${now.reads} reads now (base ${base.reads}); EarlierPages.readBack gives up after 8`);
});

// ---- attack 6: what a page reads ---------------------------------------------
test('attack 6 (measure): bytes read for a page whose events lie beyond 40 MB of hidden records', (t) => {
  const w = writer();
  for (let i = 0; i < 5; i++) w.hole(8 * MiB);   // older history, so the window is not stopped by byte 0
  for (let i = 0; i < 300; i++) { const m = mk(); w.line(person(`${m} ${fill(KB)}`), [m]); }
  for (let i = 0; i < 640; i++) w.line(request(64));
  const m = mk();
  w.line(person(m), [m]);
  const l = w.close();
  const spans = [];
  fs.readSync = function (fd, buf, off, len, pos) { const n = realReadSync.call(fs, fd, buf, off, len, pos); spans.push(n); return n; };
  const p = NEW.readTranscript(l.file, { until: l.size, limit: 400 });
  fs.readSync = realReadSync;
  const read = spans.filter((n) => n > 1).reduce((a, b) => a + b, 0);
  const needed = l.size - p.windowStart;
  // The same window grown 256 KB, 512 KB … up to 8 MiB, then 8 MiB at a time.
  let stepped = TAIL_STEPS(needed);
  t.diagnostic(`page: ${p.events.length} events, ${pageBytes(p)} bytes; window ${(needed / MiB).toFixed(1)} MiB; read ${(read / MiB).toFixed(1)} MiB `
    + `(overshoot ${((read - needed) / MiB).toFixed(1)} MiB); 8 MiB steps would read ${(stepped / MiB).toFixed(1)} MiB`);
  assert.ok(p.events.length >= 150, `${p.events.length} events`);
  assert.ok(read <= 2 * needed + PAGE, `read ${read} for a window of ${needed}`);
});
test('attack 6 (measure): records parsed for a page whose shown records pass the 24 MB parse cache', (t) => {
  const w = writer();
  for (let i = 0; i < 300; i++) { const m = mk(); w.line(person(`${m} ${fill(KB)}`), [m]); }
  // 40 tool calls whose result records carry 800 KB each (Claude Code's toolUseResult): 32 MB to parse.
  for (let i = 0; i < 40; i++) {
    const m = mk(); const id = `toolu_${m}`;
    w.line(reply({ type: 'tool_use', id, name: 'Read', input: { file_path: `/work/${m}.log` } }), [m]);
    w.line(result(id, fill(800 * KB)));
  }
  const l = w.close();
  const realParse = JSON.parse;
  let big = 0;
  JSON.parse = function (s, r) { if (s.length > 100 * KB) big++; return realParse.call(JSON, s, r); };
  let p;
  try { p = NEW.readTranscript(l.file, { until: l.size, limit: 400 }); } finally { JSON.parse = realParse; }
  t.diagnostic(`page: ${p.events.length} events, ${pageBytes(p)} bytes; 40 result records of 800 KB parsed ${big} times`);
  assert.ok(big <= 80, `${big} parses of 40 records`);
});
function TAIL_STEPS(needed) {
  let size = PAGE;
  while (size < needed) size = size < 8 * MiB ? size * 2 : size + 8 * MiB;
  return size;
}
