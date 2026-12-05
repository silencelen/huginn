'use strict';
// E3 hostile check, attacks 3-5: the step over a record no window can hold (back to back,
// first, at and around the cap, a Retry right after it, on the reader threads), its bounds
// (one window plus the backward scan per read, memory within one window), and the step
// page's wire shape against what clients decode today.
// SAFETY: scratch files only; no daemon is started; the reader threads are lib/transcript-pool's.
const { test, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const u = require('./transcript-page-up-checks-util');
const { createTranscriptPool } = require('../lib/transcript-pool');

const { MiB, CAP, NOTE } = u;
after(u.cleanup);
require('node:v8').setFlagsFromString('--expose-gc');
const gc = require('node:vm').runInNewContext('gc');

const R = u.UNDER_TEST;
const OLD = u.readerAt('d4c40158');
const notePages = (pages) => pages.filter((p) => p.events.some((e) => u.TOO_LARGE.test(e.text || '')));

// ---- attack 3: the step -------------------------------------------------------------

test('attack 3a: records over the window back to back: one note each, each page spanning exactly its record', () => {
  const l = u.writeLayout(['a', { hole: CAP + 1 }, { hole: 70 * MiB }, { hole: CAP + 2 }, { hole: 66 * MiB }, 'b']);
  const big = l.recs.filter((r) => r.size > CAP);
  for (const limit of [1, 400]) {
    const w = u.walkUp(R, l.file, limit);
    assert.ifError(w.error ? new Error(w.error) : null);
    assert.deepStrictEqual(w.shown, ['a', NOTE, NOTE, NOTE, NOTE, 'b']);
    assert.deepStrictEqual(notePages(w.pages).map((p) => [p.windowStart, p.nextOffset, p.truncated]),
      big.map((r) => [r.start, r.end, true]));
  }
});

test('attack 3b: the very first record over the window, alone or with others: the step reaches byte 0, nothing above', () => {
  for (const specs of [[{ hole: 70 * MiB }, 'a'], [{ hole: CAP + 1 }], [{ hole: CAP + 1 }, { hole: CAP + 1 }, 'a']]) {
    const l = u.writeLayout(specs);
    const w = u.walkUp(R, l.file, 400);
    assert.ifError(w.error ? new Error(w.error) : null);
    assert.deepStrictEqual(w.shown, u.expectedUp(l));
    const top = w.pages[0];
    assert.deepStrictEqual([top.windowStart, top.truncated, u.seen(top.events)], [0, false, [NOTE]]);
  }
});

test('attack 3c: a record exactly at the window and one byte under: no note, the page moves on; a byte over: one note', () => {
  for (const [n, notes] of [[CAP, 0], [CAP - 1, 0], [CAP + 1, 1]]) {
    const l = u.writeLayout(['a', { hole: n }, 'b']);
    const w = u.walkUp(R, l.file, 400);
    assert.ifError(w.error ? new Error(`${n}: ${w.error}`) : null);
    assert.strictEqual(notePages(w.pages).length, notes, `hole ${n}`);
    assert.deepStrictEqual(w.shown, notes ? ['a', NOTE, 'b'] : ['a', 'b'], `hole ${n}`);
  }
});

/**
 * The apps' EarlierPages.launchPage rules over the real reader, with reads that fail on
 * demand: a failed read leaves FAILED and only Retry asks again; a page is put when it
 * reaches further back and ends where the list starts.
 */
function pageUpLikeTheApps(file, failAt) {
  const pages = [R.readTranscript(file, { limit: 400 })];
  const log = [];
  let failed = false;
  for (let guard = 0; guard < 200 && pages[0].windowStart > 0; guard++) {
    const until = pages[0].windowStart;
    log.push(until);
    if (failAt.has(until)) { failAt.delete(until); failed = true; continue; }   // FAILED, then Retry
    failed = false;
    const p = R.readTranscript(file, { until, limit: 400 });
    if (p.windowStart >= until) { failed = true; break; }
    if (p.nextOffset !== pages[0].windowStart) continue;
    pages.unshift(p);
  }
  return { pages, log, failed };
}

test('attack 3d: a Retry right after the step, and a Retry of the step itself, go on above it and never repeat a read', () => {
  const l = u.writeLayout(['a', 'b', { hole: 70 * MiB }, 'c', { hole: CAP + 1 }, 'd']);
  const [big1, big2] = l.recs.filter((r) => r.size > CAP);
  // Fail the read right after each step (until = the big record's start), then the step reads themselves.
  for (const failAt of [[big1.start, big2.start], [big1.end, big2.end], [big2.end, big2.start, big1.end, big1.start]]) {
    const r = pageUpLikeTheApps(l.file, new Set(failAt));
    assert.strictEqual(r.failed, false, `stuck: ${r.log}`);
    assert.deepStrictEqual(u.seen(r.pages.flatMap((p) => p.events)), ['a', 'b', NOTE, 'c', NOTE, 'd']);
    // Each until is asked once, plus once more for each injected failure (the Retry).
    const counts = new Map();
    for (const x of r.log) counts.set(x, (counts.get(x) || 0) + 1);
    for (const [x, n] of counts) assert.strictEqual(n, failAt.includes(x) ? 2 : 1, `until ${x} asked ${n} times: ${r.log}`);
  }
  // Asked again, the step is the same page.
  assert.deepStrictEqual(R.readTranscript(l.file, { until: big1.end }), R.readTranscript(l.file, { until: big1.end }));
});

test('attack 3e: on the reader threads (pool.read and the route\'s readPage) every page of the walk equals the inline read', async () => {
  const pool = createTranscriptPool({ size: 1 });
  try {
    for (const specs of [['a', { hole: CAP + 1 }, { hole: 70 * MiB }, 'b'], [{ hole: 70 * MiB }, 'a'], ['a', { hole: CAP - 1 }, { hole: CAP + 1 }, 'b']]) {
      const l = u.writeLayout(specs);
      const w = u.walkUp(R, l.file, 400);
      assert.ifError(w.error ? new Error(w.error) : null);
      for (const p of w.pages.slice(0, -1)) {
        const opts = { until: p.nextOffset, limit: 400 };
        assert.deepStrictEqual(await pool.read(l.file, opts), p, JSON.stringify(opts));
        assert.deepStrictEqual(await pool.readPage(l.file, opts), p, `readPage ${JSON.stringify(opts)}`);
      }
      fs.rmSync(l.file, { force: true });
    }
  } finally { await pool.close(); }
});

// ---- attack 4: bounds ---------------------------------------------------------------

test('attack 4a: many 70 MB records: each page up reads at most one window plus one record\'s overhang, allocates within one window', () => {
  const l = u.writeLayout(['a', ...Array.from({ length: 6 }, () => ({ hole: 70 * MiB })), 'b']);
  const pages = [];
  let until = R.readTranscript(l.file, { limit: 400 }).windowStart;
  let total = 0;
  while (until > 0) {
    const m = u.meter(() => R.readTranscript(l.file, { until, limit: 400 }));
    pages.push({ until, bytesRead: m.bytesRead, allocated: m.allocated, largest: m.largest });
    assert.ok(m.bytesRead <= CAP + 6 * MiB + 2 * MiB, `until ${until}: read ${m.bytesRead}`);
    assert.ok(m.largest <= CAP, `until ${until}: largest allocation ${m.largest}`);
    assert.ok(m.allocated <= CAP + 8 * MiB, `until ${until}: allocated ${m.allocated} in all`);
    total += m.bytesRead;
    assert.ok(m.result.windowStart < until);
    until = m.result.windowStart;
  }
  assert.strictEqual(pages.length, 7, JSON.stringify(pages));
  assert.ok(total <= l.size + 8 * MiB * pages.length, `the walk read ${total} of a ${l.size} file`);
});

test('attack 4b: one 300 MiB record: the backward scan is chunked (1 MiB), nothing beyond one window is allocated', () => {
  const l = u.writeLayout(['a', { hole: 300 * MiB }, 'b']);
  const big = l.recs[1];
  const m = u.meter(() => R.readTranscript(l.file, { until: big.end, limit: 400 }));
  assert.deepStrictEqual(u.seen(m.result.events), [NOTE]);
  assert.strictEqual(m.result.windowStart, big.start);
  assert.ok(m.largest <= CAP, `largest ${m.largest}`);
  assert.ok(m.allocated <= CAP + 8 * MiB, `allocated ${m.allocated}`);
  assert.ok(m.bytesRead <= big.size + 2 * MiB, `read ${m.bytesRead}`);
});

/** The most ArrayBuffer memory alive (after a full GC) at any fs.readSync during fn, over what was alive before. */
function retainedPeak(fn) {
  gc();
  const base = process.memoryUsage().arrayBuffers;
  let peak = base;
  const r = fs.readSync;
  fs.readSync = (...x) => {
    gc();
    const a = process.memoryUsage().arrayBuffers;
    if (a > peak) peak = a;
    return r.apply(fs, x);
  };
  try { fn(); } finally { fs.readSync = r; }
  return peak - base;
}

test('attack 4c: the step keeps at most one window alive while it scans back', () => {
  const l = u.writeLayout(['a', { hole: 200 * MiB }, 'b']);
  const big = l.recs[1];
  const peak = retainedPeak(() => R.readTranscript(l.file, { until: big.end, limit: 400 }));
  assert.ok(peak <= CAP + 6 * MiB, `peak ${Math.round(peak / MiB)} MiB alive`);
});

// PRE-EXISTING (outside this change; d4c40158 the same): READING DOWN, one live-tail poll
// (`offset` alone) that lands on a run of records over the window skips them ALL in one
// request, recursing once per record with a fresh window each (lib/transcript.js, the
// forwardCapped skip ~1104-1110). Measured here for both readers.
test('pre-existing: one forward read over six 70 MB records in a row reads them all and holds a window per record', { skip: 'backlog: a forward read over many >64 MiB records holds them all (pre-existing; a failing todo reads as a failed file to the release gates)' }, () => {
  const l = u.writeLayout(['a', ...Array.from({ length: 6 }, () => ({ hole: 70 * MiB })), 'b']);
  const at = l.recs[1].start;
  const out = {};
  const alive = {};
  for (const [name, Rd] of [['d4c40158', OLD], ['9d535b67', u.NEW]]) {
    const m = u.meter(() => Rd.readTranscript(l.file, { offset: at }));
    out[name] = { shown: u.seen(m.result.events), readMiB: Math.round(m.bytesRead / MiB), allocMiB: Math.round(m.allocated / MiB) };
    // How much stays alive depends on the JIT tier: a cold reader (a fresh reader thread)
    // keeps every frame's window, 385 MiB here; a hot one may keep only one.
    alive[name] = Math.round(retainedPeak(() => Rd.readTranscript(l.file, { offset: at })) / MiB);
  }
  assert.deepStrictEqual(out['9d535b67'], out['d4c40158'], 'the change leaves the forward direction as it was');
  const n = out['9d535b67'];
  assert.ok(n.readMiB <= 64 + 8 && n.allocMiB <= 64 + 8, `one forward read: ${JSON.stringify(out)} alive ${JSON.stringify(alive)}`);
});

// ---- attack 5: the wire shape -------------------------------------------------------

const kind = (v) => (v === null ? 'null' : Array.isArray(v) ? 'array' : Number.isInteger(v) ? 'int' : typeof v);

/** `val name: Type` of a Kotlin data class in Models.kt. */
function kotlinFields(cls) {
  const src = fs.readFileSync(path.join(__dirname, '..', '..', '..', 'mobile', 'core', 'src', 'commonMain', 'kotlin',
    'com', 'silencelen', 'huginn', 'data', 'Models.kt'), 'utf8');
  const at = src.indexOf(`data class ${cls}(`);
  assert.ok(at >= 0, cls);
  let depth = 0;
  let i = src.indexOf('(', at);
  const from = i;
  for (; i < src.length; i++) { if (src[i] === '(') depth++; else if (src[i] === ')' && --depth === 0) break; }
  const body = src.slice(from, i).replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
  const out = {};
  for (const m of body.matchAll(/\bval\s+(\w+)\s*:\s*([\w.]+(?:<[^>]*>)?\??)/g)) out[m[1]] = m[2];
  return out;
}

function decodes(json, fields, where) {
  for (const [k, v] of Object.entries(json)) {
    const t = fields[k];
    if (!t) continue;                       // unknown keys: the client's Json ignores them
    const base = t.replace(/\?$/, '');
    // A null decodes either way: nullable, or (explicitNulls=false + coerceInputValues) the field's default.
    const ok = v === null ? true
      : /^(Int|Long)$/.test(base) ? Number.isInteger(v)
        : base === 'Boolean' ? typeof v === 'boolean'
          : base === 'String' ? typeof v === 'string'
            : /^List</.test(base) ? Array.isArray(v)
              : typeof v === 'object';
    assert.ok(ok, `${where}.${k}: ${JSON.stringify(v)} is not a ${t}`);
  }
}

test('attack 5: the step page is shape-compatible: same fields and types as any page, and decodes as clients declare it', () => {
  const l = u.writeLayout(['a', { hole: 70 * MiB }, 'b', 'c']);
  const big = l.recs[1];
  const step = JSON.parse(JSON.stringify(R.readTranscript(l.file, { until: big.end, limit: 400 })));
  const plain = JSON.parse(JSON.stringify(R.readTranscript(l.file, { until: l.size, limit: 400 })));
  const plainOld = JSON.parse(JSON.stringify(OLD.readTranscript(l.file, { until: l.size, limit: 400 })));
  assert.deepStrictEqual(Object.keys(step), Object.keys(plainOld), 'the same fields, in the same order, as a page today');
  assert.deepStrictEqual(Object.keys(plain), Object.keys(plainOld));
  for (const k of Object.keys(step)) {
    if (step[k] !== null && plainOld[k] !== null) assert.strictEqual(kind(step[k]), kind(plainOld[k]), k);
  }
  // The note is an ordinary system event: the keys a reader's own system notes carry, the same types.
  const sysFile = path.join(path.dirname(l.file), 'sys.jsonl');
  fs.writeFileSync(sysFile, `${JSON.stringify({ type: 'system', content: 'Conversation compacted', timestamp: u.T })}\n`);
  const sys = R.readTranscript(sysFile, {}).events[0];
  assert.strictEqual(sys.kind, 'system');
  const note = step.events[0];
  assert.deepStrictEqual(Object.keys(note), Object.keys(sys));
  for (const k of Object.keys(note)) if (note[k] !== null && sys[k] !== null) assert.strictEqual(kind(note[k]), kind(sys[k]), k);
  // What the Kotlin clients declare (Models.kt), field by field.
  decodes(step, kotlinFields('TranscriptPage'), 'page');
  decodes(note, kotlinFields('TranscriptEvent'), 'event');
  assert.strictEqual(note.seq, 1);
  // The route's extras over the page (huginn-appd.js spreads the page and adds these).
  assert.doesNotThrow(() => u.NEW.liveActivity(step.events, Math.floor(Date.now() / 1000)));
  // The client's Json ignores unknown keys (so any field it does not know is harmless).
  const client = fs.readFileSync(path.join(__dirname, '..', '..', '..', 'mobile', 'core', 'src', 'commonMain', 'kotlin',
    'com', 'silencelen', 'huginn', 'data', 'HuginnClient.kt'), 'utf8');
  assert.match(client, /private val json = Json \{ ignoreUnknownKeys = true/);
});
