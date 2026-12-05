'use strict';
// E3 hostile check, attack 2: only `until`-alone reads change. For every other argument
// shape (offset, offset+until, offset+until as lib/agents.js asks it, an offset out of
// range with and without until, limit, tail reads, and so the window-size probes and the
// forward skip's resume inside them) this tree's reader answers byte for byte what
// d4c40158's reader answers on the same file. Both readers are loaded side by side.
// SAFETY: scratch files only; no daemon is started.
const { test, after } = require('node:test');
const assert = require('node:assert');
const u = require('./transcript-page-up-checks-util');

const { MiB, CAP } = u;
const TAIL = 256 * 1024;
after(u.cleanup);

const OLD = u.readerAt('d4c40158');
const NEW = u.NEW;
const eAcute = String.fromCodePoint(0xe9);
const raven = String.fromCodePoint(0x1f426);

/** A few hundred records of mixed size: CRLF ends, blank lines, multi-byte text. */
function smallLayout(seed, blanks = true) {
  const r = u.rng(seed);
  const specs = [];
  for (let i = 0; i < 320; i++) {
    const x = r();
    if (x < 0.06) { if (blanks) specs.push({ blank: 1 }); }
    else if (x < 0.5) specs.push({ text: `m${i} ${eAcute.repeat(1 + Math.floor(r() * 40))}${raven}`, crlf: r() < 0.2 });
    else specs.push({ pad: 200 + Math.floor(r() * 3000), text: `s${i}`, crlf: r() < 0.2 });
  }
  return u.writeLayout(specs);
}

// Blank lines are the one place the readers now differ on purpose: d4c40158 did not count
// them in a record's offset (`at`, and the `windowStart` of a page trimmed to its limit),
// this tree does. `lenient` leaves those out ('at' alone, or 'ws' also the windowStart);
// the layouts without blank lines compare everything.
const strip = (x, lenient) => JSON.stringify(x, (k, v) => (lenient && (k === 'at' || (lenient === 'ws' && k === 'windowStart')) ? undefined : v));
const same = (a, b, lenient) => strip(a, lenient) === strip(b, lenient);

function compare(l, shapes, lenient) {
  const diffs = [];
  for (const opts of shapes) {
    let a; let b;
    try { a = OLD.readTranscript(l.file, { ...opts }); } catch (e) { a = { threw: String(e && e.code || e && e.message) }; }
    try { b = NEW.readTranscript(l.file, { ...opts }); } catch (e) { b = { threw: String(e && e.code || e && e.message) }; }
    if (!same(a, b, lenient)) diffs.push({ opts, old: [a.windowStart, a.nextOffset, a.events && a.events.length], new: [b.windowStart, b.nextOffset, b.events && b.events.length] });
  }
  return diffs;
}

/**
 * Where the readers may differ (blank lines, see above), this tree's answer is checked against the FILE instead of
 * against d4c40158, which was wrong there: every event drawn from a text record carries that record's true start as
 * `at`, and a page trimmed to its limit starts at or after the end of the record above its first record and at or
 * before that first record (a `windowStart` inside the record above is the old bug: that record is never shown).
 */
function truthDiffs(l, shapes) {
  const recs = l.recs.filter((r) => r.text != null);
  const byText = new Map(recs.map((r, i) => [r.text, { ...r, i }]));
  const bytes = require('node:fs').readFileSync(l.file);
  const diffs = [];
  for (const opts of shapes) {
    let b;
    try { b = NEW.readTranscript(l.file, { ...opts }); } catch { continue; }
    if (!b || !Array.isArray(b.events)) continue;
    // A read that OPENS on a UTF-8 continuation byte (mid-character) numbers what follows 2 bytes high per stray
    // byte (each decodes to U+FFFD, three bytes): d4c40158 the same, older than this change, and no client sends
    // such an offset (they send offsets the daemon gave them). Those reads are compared with d4c40158 only.
    const midChar = typeof opts.offset === 'number' && opts.offset >= 0 && opts.offset < bytes.length
      && (bytes[opts.offset] & 0xc0) === 0x80;
    if (!midChar) for (const e of b.events) {
      const r = byText.get(e.text);
      if (r && e.at != null && e.at !== r.start) diffs.push({ opts, text: e.text, at: e.at, start: r.start });
    }
    // The windowStart rule is for the pages clients ask for from the END: a cold tail ({} or a limit) and a page up
    // (`until` alone). A read that opens at an offset starts where it was asked; an offset OUT OF RANGE (read as a
    // tail) reports its raw window start, as d4c40158 did (no client sends one): both compared with d4c40158 only.
    const fromEnd = opts.offset == null;
    // The old bug, stated exactly: a page from the end must never START STRICTLY INSIDE a record (its own start, a
    // record's end, a blank line between two records, or the start of a record it steps over are all fine).
    const cut = fromEnd && typeof b.windowStart === 'number'
      && l.recs.find((r) => r.complete && r.start < b.windowStart && b.windowStart < r.end);
    if (cut) diffs.push({ opts, windowStart: b.windowStart, insideRecord: [cut.start, cut.end], text: cut.text });
  }
  return diffs;
}

/** Does this read open exactly on a newline byte (its first line empty)? */
function opensOnNewline(l, opts) {
  if (typeof opts.offset !== 'number' || opts.offset < 0 || opts.offset >= l.size) return false;
  if (!l._bytes) l._bytes = require('node:fs').readFileSync(l.file);
  return l._bytes[opts.offset] === 0x0a;
}

/** Offsets worth asking: each record's start, a byte in, its middle (inside a multi-byte character too). */
function points(l) {
  const out = new Set([0, l.size]);
  for (const r of l.recs) { out.add(r.start); out.add(r.start + 1); out.add(r.start + Math.floor(r.size / 2)); out.add(r.end - 1); }
  return [...out].filter((x) => x >= 0 && x <= l.size).sort((a, b) => a - b);
}

test('attack 2: offset, offset+until, agents-style and out-of-range-offset reads are identical to d4c40158 (small records)', () => {
  const all = [];
  for (const [seed, blanks] of [[11, true], [12, true], [13, false], [14, false]]) {
    const l = smallLayout(seed, blanks);
    const pts = points(l);
    const shapes = [];
    for (const limit of [1, 3, 400]) {
      for (let i = 0; i < pts.length; i += 1) {
        const off = pts[i];
        shapes.push({ offset: off, limit });
        if (i % 3 === 0) {
          for (const until of [pts[Math.min(pts.length - 1, i + 1)], pts[Math.min(pts.length - 1, i + 7)], l.size, l.size + 99, off - 5]) {
            shapes.push({ offset: off, until, limit });
            shapes.push({ offset: off, until, limit, _resuming: false });
          }
        }
      }
      for (const until of pts.filter((_, i) => i % 5 === 0)) {
        shapes.push({ offset: -1, until, limit });
        shapes.push({ offset: l.size + 7, until, limit });
      }
    }
    // Blank-free layouts: byte for byte as d4c40158, except a read that OPENS on the newline ending a record (its
    // first line is empty, a blank line in effect: d4c40158 numbered what follows one byte short). Those, and every
    // read of a layout with blank lines, are compared without the offsets d4c40158 got wrong there, and those
    // offsets are checked against the file itself.
    const nl = shapes.filter((s) => opensOnNewline(l, s));
    const rest = shapes.filter((s) => !opensOnNewline(l, s));
    const d = blanks ? [...compare(l, shapes, 'ws'), ...truthDiffs(l, shapes)]
      : [...compare(l, rest), ...compare(l, nl, 'ws'), ...truthDiffs(l, nl)];
    all.push(...d.map((x) => ({ seed, ...x })));
  }
  assert.deepStrictEqual(all.slice(0, 6), [], `${all.length} reads differ`);
});

test('attack 2: the same over records past, at and under the window (forward skip, forward cap, resumes)', () => {
  const l = u.writeLayout(['a', { hole: 70 * MiB }, 'b', { hole: CAP + 1 }, { hole: CAP - 1 }, { hole: CAP }, 'c', { hole: 65 * MiB }, { hole: 66 * MiB }, 'd', { partial: 'cut' }]);
  const shapes = [];
  for (const r of l.recs) {
    for (const off of [r.start, r.start + 1, r.end - 1]) {
      shapes.push({ offset: off });
      shapes.push({ offset: off, limit: 1 });
      shapes.push({ offset: off, until: Math.min(l.size, off + 3 * MiB) });
      shapes.push({ offset: off, until: Math.min(l.size, off + CAP + 2 * MiB) });
      shapes.push({ offset: off, until: l.size, limit: 2 });
    }
    shapes.push({ offset: -1, until: r.end });
    shapes.push({ offset: r.start, until: r.end, _resuming: false });
  }
  // 'at': a read that opens on the newline ending a skipped record has a blank line first.
  // A read that opens on the newline ending a skipped record has an empty first line: the offsets d4c40158 got
  // wrong there are left out of the comparison and checked against the file.
  const nl = shapes.filter((s) => opensOnNewline(l, s));
  const rest = shapes.filter((s) => !opensOnNewline(l, s));
  const d = [...compare(l, rest, 'at'), ...compare(l, nl, 'ws'), ...truthDiffs(l, shapes)];
  assert.deepStrictEqual(d.slice(0, 6), [], `${d.length} reads differ`);
});

/**
 * A tail read (no offset, no until; or an offset out of range, which is read as one)
 * whose window opens exactly on the newline that ends the record above it. The window
 * is the first tail size, 256 KiB, and the records below it are 20, more than the 12 a
 * tail wants, so it stops there.
 */
function alignedTail() {
  const specs = [{ pad: 500, text: 'head' }];
  for (let i = 0; i < 19; i++) specs.push({ pad: 13107, text: `t${i}` });
  specs.push({ pad: TAIL - 1 - 19 * 13107, text: 't19' });
  const l = u.writeLayout(specs);
  assert.strictEqual(l.size - TAIL, 499, 'the tail window opens on the head record\'s newline');
  return l;
}

test('attack 2: tail reads are identical to d4c40158 (generic: windows opening anywhere but on a newline)', () => {
  const diffs = [];
  const tailShapes = (l) => [{}, { limit: 1 }, { limit: 3 }, { limit: 12 }, { limit: 400 }, { offset: -1 }, { offset: l.size + 1, limit: 5 }];
  for (const seed of [21, 22, 23]) {
    const l = smallLayout(seed, false);
    for (const opts of tailShapes(l)) {
      const a = OLD.readTranscript(l.file, opts);
      const b = NEW.readTranscript(l.file, opts);
      if (!same(a, b)) diffs.push({ seed, opts, old: a.windowStart, new: b.windowStart });
    }
  }
  // With blank lines: as d4c40158 but for the offsets it got wrong there, and those against the file.
  for (const seed of [24, 25]) {
    const l = smallLayout(seed, true);
    for (const opts of tailShapes(l)) {
      const a = OLD.readTranscript(l.file, opts);
      const b = NEW.readTranscript(l.file, opts);
      if (!same(a, b, 'ws')) diffs.push({ seed, opts, old: a.windowStart, new: b.windowStart });
    }
    diffs.push(...truthDiffs(l, tailShapes(l)).map((x) => ({ seed, ...x })));
  }
  assert.deepStrictEqual(diffs, []);
});

// Pinned scope change: a cold-open tail whose window opens exactly on a newline now shows
// the first whole record in it (d4c40158 left it to the next page up). Nothing is lost
// or shown twice: the next page up starts above it.
test('attack 2 (scope, pinned): a tail read whose window opens on a newline shows that first record; the next page up does not repeat it', () => {
  const l = alignedTail();
  const want = Array.from({ length: 20 }, (_, i) => `t${i}`);
  const oldTail = OLD.readTranscript(l.file, {});
  assert.deepStrictEqual(u.seen(oldTail.events), want.slice(1), 'd4c40158 left t0 to the next page');
  // A cold tail starts at t0's first byte; an out-of-range offset (read as a tail) reports its raw window start,
  // head's newline, exactly as d4c40158 does. Either way the page up from it shows head once.
  for (const [opts, ws] of [[{}, l.recs[1].start], [{ limit: 400 }, l.recs[1].start], [{ offset: -1 }, l.recs[1].start - 1], [{ offset: l.size + 1 }, l.recs[1].start - 1]]) {
    const b = NEW.readTranscript(l.file, opts);
    assert.deepStrictEqual(u.seen(b.events), want, JSON.stringify(opts));
    assert.strictEqual(b.windowStart, ws, JSON.stringify(opts));
    if (opts.offset != null) assert.strictEqual(b.windowStart, OLD.readTranscript(l.file, opts).windowStart, `${JSON.stringify(opts)}: as d4c40158`);
    assert.deepStrictEqual(u.seen(NEW.readTranscript(l.file, { until: b.windowStart }).events), ['head'], `${JSON.stringify(opts)}: the page up`);
  }
  const tail = NEW.readTranscript(l.file, {});
  const up = NEW.readTranscript(l.file, { until: tail.windowStart });
  assert.deepStrictEqual(u.seen(up.events), ['head']);
  assert.strictEqual(up.windowStart, 0);
  assert.deepStrictEqual(u.seen([...up.events, ...tail.events]), ['head', ...want]);
});

test('attack 2 (scope, guard): where the two differ on that tail, nothing is lost or shown twice paging up from it', () => {
  const l = alignedTail();
  for (const [name, R] of [['d4c40158', OLD], ['9d535b67', NEW]]) {
    const w = u.walkUp(R, l.file, 400);
    assert.ifError(w.error ? new Error(`${name}: ${w.error}`) : null);
    assert.deepStrictEqual(w.shown, u.expectedUp(l), name);
  }
});
