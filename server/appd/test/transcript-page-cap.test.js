'use strict';
// An earlier-history page (`until`, no offset) stops at 256 KB of the events it
// sends, and its window is found in ONE backward pass over the records above
// `until`, not by trying window sizes one after another and building each.
//
// The attacks, in order: (1) paging up from the end shows every event once, in
// order, none lost at a page edge, over records of a byte, 200 KB, 300 KB and
// 70 MB, runs of hidden records across page edges, and files whose FIRST record
// is huge; (2) every page's payload is at most 256 KB unless it is one event,
// and only the page that reaches byte 0 is not `truncated`; (3) 5 MB of hidden
// records between a page's end and its events; (4) a writer appending during the
// walk; (5) the tail and resuming reads answer exactly as the base reader does;
// (6) one pass per page. Entirely synthetic content.

const { test, after, afterEach } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const u = require('./transcript-page-up-checks-util');

const BASE = u.readerAt('7d3a0fd7');
// CHECK_PAGECAP_READER=base runs the attacks against the reader before this change.
const NEW = process.env.CHECK_PAGECAP_READER === 'base' ? BASE : u.NEW;
const KB = 1024;
const PAGE = 256 * KB;
after(() => u.cleanup());

const realDateParse = Date.parse;
const realJsonParse = JSON.parse;
const realReadSync = fs.readSync;
afterEach(() => { Date.parse = realDateParse; JSON.parse = realJsonParse; fs.readSync = realReadSync; });

const T0 = realDateParse('2026-11-02T08:00:00.000Z');
let tick = 0;
let stamps = [];
const stamp = () => { const s = new Date(T0 + (tick++) * 1000).toISOString(); stamps.push(s); return s; };
const fill = (n) => 'x'.repeat(Math.max(0, n));
let serial = 0;
const mk = () => `MK${String(serial++).padStart(4, '0')}`;

// Claude Code's key order: a conversation's records name `type` after
// parentUuid/isSidechain; the bulk request records name it first. Like Claude
// Code's, every conversation record carries cwd and gitBranch.
const userRec = (content) => JSON.stringify({
  parentUuid: null, isSidechain: false, type: 'user', message: { role: 'user', content },
  uuid: `u${tick}`, timestamp: stamp(), cwd: '/work/app', sessionId: 's', gitBranch: 'main',
});
const replyRec = (content) => JSON.stringify({
  parentUuid: null, isSidechain: false, message: { model: 'model-x', role: 'assistant', content },
  type: 'assistant', uuid: `a${tick}`, timestamp: stamp(), cwd: '/work/app', sessionId: 's', gitBranch: 'main',
});
const requestRec = (kb) => JSON.stringify({
  type: 'api-request', sessionId: 's', id: `r${tick}`, timestamp: stamp(),
  params: { system: [{ type: 'text', text: fill(kb * KB) }] },
});

/**
 * Appends records to `file` (a new one by default); each spec is one or two lines:
 *   { u: mark, kb }     a person's message: the mark, then kb KB of text
 *   { a: mark, kb }     an answer, the same
 *   { one: c }          a person's message of one byte
 *   { triple: mark }    an answer drawing three events: thinking, text, a tool card
 *   { tool: mark, kb }  a tool card and, on the next line, its result of kb KB
 *   { hidden: kb }      an api-request record of about kb KB
 *   { pad: n, u: mark } a person's message padded with spaces to exactly n bytes
 * Returns the file, its size, each spec's [start, end), the marks it draws and the
 * timestamps its lines carry, and `want`: every mark in file order.
 */
function write(specs, file = path.join(u.scratch(), 's.jsonl')) {
  const fd = fs.openSync(file, 'a');
  let at = fs.fstatSync(fd).size;
  const recs = [];
  const spaces = Buffer.alloc(u.MiB, 0x20);
  const put = (s) => { const b = Buffer.from(s); fs.writeSync(fd, b, 0, b.length, at); at += b.length; };
  try {
    for (const s of specs) {
      const start = at;
      stamps = [];
      let marks;
      if (s.hidden != null) {
        put(requestRec(s.hidden) + '\n');
        marks = [];
      } else if (s.one != null) {
        put(userRec(s.one) + '\n');
        marks = [s.one];
      } else if (s.triple != null) {
        const m = s.triple;
        put(replyRec([{ type: 'thinking', thinking: `${m}-t` }, { type: 'text', text: `${m}-a` },
          { type: 'tool_use', id: `toolu_${m}`, name: 'Bash', input: { command: `echo ${m}-c` } }]) + '\n');
        marks = [`${m}-t`, `${m}-a`, `${m}-c`];
      } else if (s.tool != null) {
        put(replyRec([{ type: 'tool_use', id: `toolu_${s.tool}`, name: 'Bash', input: { command: `echo ${s.tool}` } }]) + '\n');
        put(userRec([{ tool_use_id: `toolu_${s.tool}`, type: 'tool_result', content: fill(s.kb * KB) }]) + '\n');
        marks = [s.tool];
      } else if (s.pad != null) {
        const head = userRec(s.u);
        put(head);
        let left = s.pad - Buffer.byteLength(head) - 1;
        while (left > 0) { const n = Math.min(left, spaces.length); fs.writeSync(fd, spaces, 0, n, at); at += n; left -= n; }
        put('\n');
        marks = [s.pad > u.CAP ? u.NOTE : s.u];
      } else {
        const m = s.u != null ? s.u : s.a;
        const text = s.kb ? `${m} ${fill(s.kb * KB)}` : m;
        put((s.u != null ? userRec(text) : replyRec([{ type: 'text', text }])) + '\n');
        marks = [m];
      }
      recs.push({ start, end: at, marks, ts: stamps });
    }
  } finally { fs.closeSync(fd); }
  return { file, size: at, recs, want: recs.flatMap((r) => r.marks) };
}

const MARK = /MK\d{4}(?:-[a-z])?/;
/** What each event shows, as its mark: the note for a record over the window. */
const marksOf = (events) => events.map((e) => {
  if (e.kind === 'system' && u.TOO_LARGE.test(e.text || '')) return u.NOTE;
  const m = MARK.exec(JSON.stringify(e));
  return m ? m[0] : e.text;
});
const small = (k) => Array.from({ length: k }, (_, i) => (i % 2 ? { a: mk() } : { u: mk() }));
const pageBytes = (p) => Buffer.byteLength(JSON.stringify(p));

/** Every Date.parse, JSON.parse and file read the reader makes while watched. */
function watch() {
  const w = { dates: new Map(), parsed: [], reads: [] };
  Date.parse = function (s) { w.dates.set(s, (w.dates.get(s) || 0) + 1); return realDateParse.call(Date, s); };
  JSON.parse = function (t, r) { w.parsed.push(String(t).slice(0, 32)); return realJsonParse.call(JSON, t, r); };
  fs.readSync = function (fd, buf, off, len, pos) {
    const n = realReadSync.call(fs, fd, buf, off, len, pos);
    w.reads.push([pos, pos + n]);
    return n;
  };
  w.stop = () => { Date.parse = realDateParse; JSON.parse = realJsonParse; fs.readSync = realReadSync; };
  return w;
}

/**
 * One pass: no byte of the file read twice (the one-byte boundary probes aside),
 * and every record the page shows BUILT the same number of times — a record is
 * built (its timestamp read) once per pass over the window, so a page that tried
 * window sizes builds its newest records once per size.
 */
function assertOnePass(w, l, p) {
  const spans = w.reads.filter(([a, b]) => b - a > 1).sort((x, y) => x[0] - y[0]);
  for (let i = 1; i < spans.length; i++) {
    assert.ok(spans[i][0] >= spans[i - 1][1], `bytes ${spans[i][0]}..${spans[i - 1][1]} were read twice`);
  }
  const shown = new Set(marksOf(p.events));
  const ts = l.recs.filter((r) => r.marks.some((m) => shown.has(m))).flatMap((r) => r.ts);
  assert.ok(ts.length > 0, 'the page shows nothing to count');
  const counts = ts.map((t) => w.dates.get(t) || 0);
  assert.ok(Math.min(...counts) >= 1, 'a record the page shows was never built');
  assert.strictEqual(Math.max(...counts), Math.min(...counts),
    `records were built ${Math.min(...counts)} to ${Math.max(...counts)} times: more than one pass`);
  const requests = w.parsed.filter((s) => s.startsWith('{"type":"api-request')).length;
  assert.ok(requests <= 1, `${requests} api-request records were parsed (only the newest may be, for the page's last activity)`);
}

// One file for attacks 1 and 2: small records, single bytes, 200 and 300 KB
// records side by side, a 2.5 MB run of hidden records, records drawing three
// events, a 70 MB record, hidden records between small ones, and 1 KB answers.
let mixedFile = null;
const walks = new Map();
function mixed() {
  if (!mixedFile) {
    mixedFile = write([
      ...small(150),
      { one: 'a' },
      { u: mk(), kb: 200 }, { u: mk(), kb: 300 },
      ...Array.from({ length: 40 }, () => ({ hidden: 64 })),
      ...small(60),
      { triple: mk() }, { triple: mk() }, { triple: mk() }, { triple: mk() },
      { pad: 70 * u.MiB, u: mk() },
      ...small(30).flatMap((s, i) => (i % 3 ? [s] : [s, { hidden: 32 }])),
      { a: mk(), kb: 200 }, { one: 'b' }, { a: mk(), kb: 300 }, { one: 'c' },
      ...Array.from({ length: 160 }, (_, i) => (i % 2 ? { a: mk(), kb: 1 } : { u: mk() })),
    ]);
  }
  return mixedFile;
}
function walk(limit) {
  if (!walks.has(limit)) walks.set(limit, u.walkUp(NEW, mixed().file, limit));
  return walks.get(limit);
}

test('attack 1: paging up shows every event once, in order, over records of 1 B, 200 KB, 300 KB and 70 MB and runs of hidden records', () => {
  const l = mixed();
  for (const limit of [400, 7]) {
    const r = walk(limit);
    assert.ok(!r.error, `limit ${limit}: ${r.error}`);
    assert.deepStrictEqual(marksOf(r.pages.flatMap((p) => p.events)), l.want, `limit ${limit}`);
  }
});

test('attack 1: a file whose first record is huge (300 KB, 70 MB) is walked to that record, which comes once, last, alone', () => {
  for (const first of [{ u: mk(), kb: 300 }, { pad: 70 * u.MiB, u: mk() }]) {
    // Enough small records between that the first page up holds some of them.
    const l = write([first, ...small(300), { u: mk(), kb: 200 }, ...small(40)]);
    const r = u.walkUp(NEW, l.file, 400);
    assert.ok(!r.error, r.error);
    assert.deepStrictEqual(marksOf(r.pages.flatMap((p) => p.events)), l.want);
    assert.deepStrictEqual(marksOf(r.pages[0].events), [l.want[0]], 'the first record is a page of its own');
    assert.strictEqual(r.pages[0].windowStart, 0);
    assert.strictEqual(r.pages[0].truncated, false);
  }
});

test('attack 2: every page sends at most 256 KB unless it is one event; only the page at byte 0 is not truncated', () => {
  for (const limit of [400, 7]) {
    const r = walk(limit);
    assert.ok(!r.error, `limit ${limit}: ${r.error}`);
    // The last page of the walk is the cold open (the tail), which is not a history page.
    for (const p of r.pages.slice(0, -1)) {
      const bytes = pageBytes(p);
      assert.ok(bytes <= PAGE || p.events.length === 1,
        `limit ${limit}: a page of ${p.events.length} events at ${p.windowStart} sends ${bytes} bytes`);
      assert.strictEqual(p.truncated, p.windowStart > 0, `limit ${limit}: truncated ${p.truncated} at ${p.windowStart}`);
    }
    assert.strictEqual(r.pages[0].windowStart, 0);
  }
});

test('attack 2: a page still fills: `limit` small events, or near 256 KB of 1 KB answers or of tool cards with 100 KB results', () => {
  const smallOnes = write(small(600));
  const a = NEW.readTranscript(smallOnes.file, { until: smallOnes.size, limit: 400 });
  assert.strictEqual(a.events.length, 400);
  assert.deepStrictEqual(marksOf(a.events), smallOnes.want.slice(-400));

  const answers = write(Array.from({ length: 600 }, () => ({ a: mk(), kb: 1 })));
  const b = NEW.readTranscript(answers.file, { until: answers.size, limit: 400 });
  assert.ok(pageBytes(b) <= PAGE && pageBytes(b) >= PAGE * 0.75, `1 KB answers: ${b.events.length} events, ${pageBytes(b)} bytes`);
  assert.deepStrictEqual(marksOf(b.events), answers.want.slice(-b.events.length));

  // 40 MB of file for a page of cards: each result is cut to 600 characters on
  // the wire, so the record's size says nothing about what it sends.
  const tools = write(Array.from({ length: 400 }, () => ({ tool: mk(), kb: 100 })));
  const c = NEW.readTranscript(tools.file, { until: tools.size, limit: 400 });
  assert.ok(pageBytes(c) <= PAGE && (pageBytes(c) >= PAGE * 0.75 || c.events.length === 400),
    `tool cards: ${c.events.length} events, ${pageBytes(c)} bytes`);
  assert.deepStrictEqual(marksOf(c.events), tools.want.slice(-c.events.length));
});

test('attack 3: 5 MB of hidden records inside a page: the page gets its events from beyond them, in one pass', () => {
  // The page ends on the newest message (a page in a walk ends on a record it
  // shows: the page below starts right after the record that stopped it). Above
  // it, 5 MB of nothing but request records, then 300 messages of 1 KB.
  const l = write([
    ...Array.from({ length: 300 }, () => ({ u: mk(), kb: 1 })),
    ...Array.from({ length: 80 }, () => ({ hidden: 64 })),
    { u: mk() },
  ]);
  const w = watch();
  const p = NEW.readTranscript(l.file, { until: l.size, limit: 400 });
  w.stop();
  const shown = marksOf(p.events);
  assert.ok(shown.length >= 200, `only ${shown.length - 1} events came from beyond the hidden records`);
  assert.deepStrictEqual(shown, l.want.slice(l.want.length - shown.length));
  assert.ok(pageBytes(p) <= PAGE, `${pageBytes(p)} bytes`);
  assert.strictEqual(p.nextOffset, l.size);
  assertOnePass(w, l, p);
});

test('attack 4 (guard): a writer appending during the walk: every event once, in order; the appended ones come once after', () => {
  const l = write([...small(1500), ...Array.from({ length: 20 }, () => ({ a: mk(), kb: 30 })), ...small(1500)]);
  const tail = NEW.readTranscript(l.file, { limit: 400 });
  const seen = marksOf(tail.events);
  const appended = [];
  let pages = 0;
  for (let until = tail.windowStart; until > 0; pages++) {
    assert.ok(pages < 200, 'still paging');
    const p = NEW.readTranscript(l.file, { until, limit: 400 });
    assert.ok(p.windowStart < until && p.nextOffset === until, `page until ${until}: ${p.windowStart}..${p.nextOffset}`);
    seen.unshift(...marksOf(p.events));
    until = p.windowStart;
    appended.push(...write([{ u: mk() }, { hidden: 16 }, { a: mk(), kb: 20 }], l.file).want);
  }
  assert.ok(pages >= 2, 'the walk took one page: too small to test this');
  assert.deepStrictEqual(seen, l.want);
  const more = NEW.readTranscript(l.file, { offset: tail.nextOffset, limit: 400 });
  assert.deepStrictEqual(marksOf(more.events), appended);
});

test('attack 5 (guard): the tail and resuming reads answer exactly as the base reader does', () => {
  const l = write([
    ...small(50), { u: mk(), kb: 200 }, ...Array.from({ length: 10 }, () => ({ hidden: 64 })),
    { tool: mk(), kb: 50 }, { triple: mk() }, { a: mk(), kb: 300 }, ...small(30), { one: 'd' },
  ]);
  const shapes = [{}, { limit: 400 }, { limit: 12 }, { limit: 3 }, { limit: 1 }];
  for (const r of l.recs) {
    shapes.push({ offset: r.start }, { offset: r.start + 5 }, { offset: r.start, until: r.end }, { offset: r.start, until: l.size });
  }
  for (const opts of shapes) {
    assert.strictEqual(JSON.stringify(NEW.readTranscript(l.file, opts)), JSON.stringify(BASE.readTranscript(l.file, opts)),
      `${JSON.stringify(opts)} differs from the base reader`);
  }
});

test('attack 6: one pass per page: each byte read once, each record built once', () => {
  const turns = [];
  for (let i = 0; i < 150; i++) turns.push({ u: mk() }, { hidden: 12 }, { tool: mk(), kb: 8 }, { a: mk(), kb: 1 });
  const l = write(turns);
  const tail = NEW.readTranscript(l.file, { limit: 400 });
  const w = watch();
  const p = NEW.readTranscript(l.file, { until: tail.windowStart, limit: 400 });
  w.stop();
  assert.ok(p.events.length > 50, `${p.events.length} events`);
  assert.ok(pageBytes(p) <= PAGE, `${pageBytes(p)} bytes`);
  assertOnePass(w, l, p);
});
