'use strict';
// Paging UP (a history page: `until` alone) past a record longer than appd's whole read
// window (WINDOW_MAX_BYTES, 64 MiB). No window can hold such a record, so the page ending
// right below it came back with no record and the same windowStart, and the client's
// Retry asked the same thing again, forever. The page now steps OVER it: one system line
// at its place says a record was too large to show, the page starts where that record
// starts, and the next page goes on above it. Pages abut (nextOffset is the `until` asked
// for), so nothing a read can show is ever passed, and nothing is shown twice.
//
// SAFETY: scratch files only; no daemon is started.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const tr = require('../lib/transcript');
const { createTranscriptPool } = require('../lib/transcript-pool');

const MiB = 1024 * 1024;
const CAP = 64 * MiB;
const T = '2026-07-27T08:00:00.000Z';
const TOO_LARGE = /^One record was too large to show/;
const SKIPPED = '<too large>';

const dirs = [];
after(() => { for (const d of dirs) fs.rmSync(d, { recursive: true, force: true }); });

const line = (text) => JSON.stringify({ type: 'user', message: { content: text }, timestamp: T, isSidechain: false });

/**
 * A transcript laid out record by record: a string is a small record with that text; a
 * number is a record of that many bytes no read can parse (a hole ending in its newline,
 * sparse on disk); `{ json: n, text }` is a valid record of exactly n bytes (the record,
 * then spaces up to its newline), which a read that holds it whole shows.
 */
function layout(specs) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'appd-pageup-'));
  dirs.push(dir);
  const file = path.join(dir, 's.jsonl');
  const fd = fs.openSync(file, 'w');
  const recs = [];
  let at = 0;
  try {
    for (const s of specs) {
      if (typeof s === 'string') {
        const b = Buffer.from(`${line(s)}\n`);
        fs.writeSync(fd, b, 0, b.length, at);
        recs.push({ start: at, end: at + b.length, text: s });
        at += b.length;
      } else if (typeof s === 'number') {
        fs.writeSync(fd, Buffer.from('\n'), 0, 1, at + s - 1);
        recs.push({ start: at, end: at + s, text: null });
        at += s;
      } else {
        const head = Buffer.from(line(s.text));
        fs.writeSync(fd, head, 0, head.length, at);
        const spaces = Buffer.alloc(MiB, 0x20);
        let pos = at + head.length;
        const stop = at + s.json - 1;
        while (pos < stop) {
          const n = Math.min(spaces.length, stop - pos);
          fs.writeSync(fd, spaces, 0, n, pos);
          pos += n;
        }
        fs.writeSync(fd, Buffer.from('\n'), 0, 1, stop);
        recs.push({ start: at, end: at + s.json, text: s.text });
        at += s.json;
      }
    }
  } finally { fs.closeSync(fd); }
  return { file, dir, recs, size: at };
}

const done = (l) => fs.rmSync(l.dir, { recursive: true, force: true });

/** What a reader sees: the records' texts, a record too large to show as SKIPPED. */
const seen = (events) => events.map((e) => (e.kind === 'system' && TOO_LARGE.test(e.text || '') ? SKIPPED : e.text));

/**
 * Pages up as the apps do: a cold open, then each page `until` the windowStart of the
 * page before, until the start of the conversation. Every page must reach further back
 * than the `until` it was asked for (a page that does not is the Retry that fails
 * forever) and end exactly there.
 */
function pageUp(file, limit = 400) {
  const pages = [tr.readTranscript(file, { limit })];
  const asked = [];
  while (pages[0].windowStart > 0) {
    const until = pages[0].windowStart;
    assert.ok(asked.length < 30, `still paging after ${asked.length} pages: ${asked.join(', ')}`);
    assert.ok(!asked.includes(until), `until ${until} asked twice`);
    asked.push(until);
    const p = tr.readTranscript(file, { until, limit });
    assert.ok(p.windowStart < until,
      `the page ending at ${until} reaches no further back (windowStart ${p.windowStart}, ${p.events.length} events): ` +
      'Retry would ask the same thing again');
    assert.strictEqual(p.nextOffset, until, `the page asked to end at ${until} ends there`);
    pages.unshift(p);
  }
  return { pages, asked, shown: seen(pages.flatMap((p) => p.events)) };
}

/** The pages that hold a too-large line, each checked for the shape the apps draw. */
function skipPages(pages) {
  const out = pages.filter((p) => p.events.some((e) => TOO_LARGE.test(e.text || '')));
  for (const p of out) {
    assert.strictEqual(p.events.length, 1, 'the step is a page of its own');
    const e = p.events[0];
    assert.strictEqual(e.kind, 'system');
    assert.strictEqual(e.seq, 1);
    assert.strictEqual(e.sidechain, false);
    assert.strictEqual(e.body, undefined, 'a plain note line, not a card to open');
    assert.ok(e.text.length < 80, `a short line: ${e.text}`);
  }
  return out;
}

function recordAllocs(fn) {
  const sizes = [];
  const a = Buffer.allocUnsafe;
  const b = Buffer.alloc;
  Buffer.allocUnsafe = (n, ...r) => { sizes.push(n); return a.call(Buffer, n, ...r); };
  Buffer.alloc = (n, ...r) => { sizes.push(n); return b.call(Buffer, n, ...r); };
  try { return { result: fn(), sizes }; } finally { Buffer.allocUnsafe = a; Buffer.alloc = b; }
}

test('attack 1: a 70 MiB record between small ones: paging up steps over it once and reaches the first record', () => {
  const l = layout(['a', 70 * MiB, 'b', 'c']);
  try {
    const big = l.recs[1];
    const { pages, shown } = pageUp(l.file);
    assert.deepStrictEqual(shown, ['a', SKIPPED, 'b', 'c'], 'every record in order, the big one said once at its place');
    const [step] = skipPages(pages);
    assert.strictEqual(step.windowStart, big.start, 'the step starts where the big record starts');
    assert.strictEqual(step.nextOffset, big.end, 'and ends where it ends');
    assert.strictEqual(step.truncated, true, 'there is more above it');
    assert.match(step.events[0].text, /\b70 MB\b/, 'the line says how big it was');
    // Asked again, the same page: a client whose page was dropped (the window moved)
    // asks again and gets the step again, never a page that skips more.
    assert.deepStrictEqual(tr.readTranscript(l.file, { until: big.end }), step);
  } finally { done(l); }
});

test('attack 2a: two records over the window in a row: each said once, at its place', () => {
  const l = layout(['a', 70 * MiB, 66 * MiB, 'b']);
  try {
    const { pages, shown } = pageUp(l.file);
    assert.deepStrictEqual(shown, ['a', SKIPPED, SKIPPED, 'b']);
    const steps = skipPages(pages);
    assert.deepStrictEqual(steps.map((p) => [p.windowStart, p.nextOffset]),
      [[l.recs[1].start, l.recs[1].end], [l.recs[2].start, l.recs[2].end]]);
  } finally { done(l); }
});

test('attack 2b: the very first record over the window: the step reaches the start of the conversation', () => {
  const l = layout([70 * MiB, 'a', 'b']);
  try {
    const { pages, shown } = pageUp(l.file);
    assert.deepStrictEqual(shown, [SKIPPED, 'a', 'b']);
    const [step] = skipPages(pages);
    assert.strictEqual(step.windowStart, 0);
    assert.strictEqual(step.truncated, false, 'nothing above it');
  } finally { done(l); }
});

test('attack 2c: a record exactly at the window, and one byte under it, is read whole; one byte over is stepped over', () => {
  for (const [n, name] of [[CAP, 'at the cap'], [CAP - 1, 'one under']]) {
    const l = layout(['a', { json: n, text: name }, 'b']);
    try {
      const { pages, shown } = pageUp(l.file);
      assert.deepStrictEqual(shown, ['a', name, 'b'], `${name}: shown, never called too large`);
      assert.deepStrictEqual(skipPages(pages), []);
    } finally { done(l); }
  }
  const l = layout(['a', CAP + 1, 'b']);
  try {
    const { pages, shown } = pageUp(l.file);
    assert.deepStrictEqual(shown, ['a', SKIPPED, 'b']);
    const [step] = skipPages(pages);
    assert.strictEqual(step.windowStart, l.recs[1].start);
  } finally { done(l); }
});

test('attack 2d: the newest record over the window: the cold open draws nothing, the first page up steps over it', () => {
  const l = layout(['a', 'b', 70 * MiB]);
  try {
    const { pages, shown } = pageUp(l.file);
    assert.deepStrictEqual(pages[pages.length - 1].events, [], 'the tail read is as it was');
    assert.deepStrictEqual(shown, ['a', 'b', SKIPPED]);
  } finally { done(l); }
});

test('attack 2e: a 200 MiB record: found in bounded reads, no allocation over the window', () => {
  const l = layout(['a', 200 * MiB, 'b']);
  try {
    const big = l.recs[1];
    const { result: step, sizes } = recordAllocs(() => tr.readTranscript(l.file, { until: big.end }));
    assert.deepStrictEqual(seen(step.events), [SKIPPED]);
    assert.strictEqual(step.windowStart, big.start);
    assert.ok(Math.max(...sizes) <= CAP, `largest allocation ${Math.max(...sizes)}`);
  } finally { done(l); }
});

test('attack 2f: an `until` inside a record over the window steps back to where that record starts', () => {
  const l = layout(['a', 150 * MiB, 'b']);
  try {
    const big = l.recs[1];
    const until = big.start + 100 * MiB;
    const p = tr.readTranscript(l.file, { until });
    assert.deepStrictEqual(seen(p.events), [SKIPPED]);
    assert.strictEqual(p.windowStart, big.start);
    assert.strictEqual(p.nextOffset, until);
    assert.deepStrictEqual(seen(tr.readTranscript(l.file, { until: p.windowStart }).events), ['a']);
  } finally { done(l); }
});

test('guard: forward reads and tail reads over the same record are as they were', () => {
  const l = layout(['a', 70 * MiB, 'b', 'c']);
  try {
    const big = l.recs[1];
    // The forward direction skips it silently (the apps' readForward rule relies on it).
    const fwd = tr.readTranscript(l.file, { offset: big.start, until: l.size, limit: 400 });
    assert.deepStrictEqual(seen(fwd.events), ['b', 'c']);
    assert.strictEqual(fwd.windowStart, big.end);
    assert.strictEqual(fwd.truncated, false);
    const live = tr.readTranscript(l.file, { offset: big.start });
    assert.deepStrictEqual(seen(live.events), ['b', 'c'], 'a live-tail poll draws no line');
  } finally { done(l); }
});

test('the reader thread answers the step exactly as the loop does', async () => {
  const l = layout(['a', 70 * MiB, 'b']);
  const pool = createTranscriptPool({ size: 1 });
  try {
    const big = l.recs[1];
    for (const opts of [{ until: big.end }, { until: big.end, limit: 1 }, { until: big.start + 66 * MiB }]) {
      const inline = tr.readTranscript(l.file, opts);
      assert.deepStrictEqual(seen(inline.events), [SKIPPED], JSON.stringify(opts));
      assert.deepStrictEqual(await pool.read(l.file, opts), inline, JSON.stringify(opts));
    }
  } finally {
    await pool.close();
    done(l);
  }
});
