'use strict';
// E3 hostile check, attack 1: no record lost or duplicated at any page boundary, paging
// UP with `until` from a cold open and reading DOWN with `offset` (live-tail polls and
// the apps' offset+until forward reads) from 0, over generated transcripts whose record
// sizes cluster around the read window (64 MiB) and the tail-window edges (256 KiB x 2^k),
// with blank lines, CRLF records and a partial last line. Paging up must show every
// complete record exactly once in order, plus exactly one "too large" note per record
// over the window, at its place; reading down shows the same minus the notes.
// CHECK_E3_READER=old runs it against d4c40158's reader (expected red: it loops).
// SAFETY: scratch files only; no daemon is started.
const { test, after } = require('node:test');
const assert = require('node:assert');
const u = require('./transcript-page-up-checks-util');

const { MiB, CAP, NOTE } = u;
const TAIL = 256 * 1024;
after(u.cleanup);

const R = u.UNDER_TEST;
const LIMITS = [1, 3, 400];
const EDGE = [300, 1200, TAIL - 1, TAIL, TAIL + 1, 2 * TAIL - 1, 2 * TAIL, 4 * TAIL - 1, 2 * MiB - 1];
const OVER = [CAP + 1, CAP + 2, CAP + 4096, 65 * MiB + 123, 70 * MiB];
const UNDER = [CAP - 1, CAP, CAP - 2, CAP - TAIL, CAP - TAIL + 1];

function gen(r, blanks) {
  const pick = (a) => a[Math.floor(r() * a.length)];
  const specs = [];
  let k = 0;
  const n = 6 + Math.floor(r() * 12);
  for (let i = 0; i < n; i++) {
    const x = r();
    if (x < 0.42) specs.push({ text: `r${k++}`, crlf: r() < 0.25 });
    else if (x < 0.62) specs.push({ pad: pick(EDGE), text: `p${k++}`, crlf: r() < 0.25 });
    else if (x < 0.80) specs.push({ hole: pick(OVER) });
    else if (x < 0.92) specs.push({ hole: pick(UNDER) });
    else if (blanks) specs.push({ blank: 1 + Math.floor(r() * 2) });
    else specs.push({ text: `r${k++}` });
  }
  if (r() < 0.35) specs.push({ partial: r() < 0.5 ? `cut${k++}` : 700 });
  return specs;
}

const describe = (specs) => specs.map((s) => (typeof s === 'string' ? s
  : s.hole != null ? `hole:${s.hole}` : s.pad != null ? `pad:${s.pad}${s.crlf ? 'crlf' : ''}`
    : s.blank != null ? `blank:${s.blank}` : s.partial != null ? `partial:${s.partial}` : `${s.text}${s.crlf ? 'crlf' : ''}`)).join(' ');

/** Every check of one layout, both directions; returns the problems (empty when it holds). */
function checkLayout(specs, limits = LIMITS) {
  const l = u.writeLayout(specs);
  const problems = [];
  try {
    const wantUp = u.expectedUp(l);
    const wantDown = u.expectedDown(l);
    const over = l.recs.filter((r) => r.complete && r.size > CAP);
    for (const limit of limits) {
      const w = u.walkUp(R, l.file, limit);
      if (w.error) { problems.push(`up limit ${limit}: ${w.error}`); continue; }
      try { assert.deepStrictEqual(w.shown, wantUp); } catch { problems.push(`up limit ${limit}: shown ${JSON.stringify(w.shown)} want ${JSON.stringify(wantUp)}`); }
      // Each note: a page of its own spanning exactly its record.
      const notes = w.pages.filter((p) => p.events.some((e) => u.TOO_LARGE.test(e.text || '')));
      const spans = notes.map((p) => [p.windowStart, p.nextOffset]);
      try { assert.deepStrictEqual(spans, over.map((r) => [r.start, r.end])); } catch { problems.push(`up limit ${limit}: note spans ${JSON.stringify(spans)} want ${JSON.stringify(over.map((r) => [r.start, r.end]))}`); }
      // The pages tile: each ends where the one below begins.
      for (let i = 0; i + 1 < w.pages.length; i++) {
        if (w.pages[i].nextOffset !== w.pages[i + 1].windowStart) problems.push(`up limit ${limit}: page ${i} ends ${w.pages[i].nextOffset}, next starts ${w.pages[i + 1].windowStart}`);
      }
    }
    for (const chunk of [null, 64 * 1024, 3 * MiB]) {
      const d = u.walkDown(R, l.file, l.size, chunk);
      if (d.error) { problems.push(`down ${chunk}: ${d.error}`); continue; }
      try { assert.deepStrictEqual(d.shown, wantDown); } catch { problems.push(`down ${chunk}: shown ${JSON.stringify(d.shown)} want ${JSON.stringify(wantDown)}`); }
    }
  } finally {
    require('node:fs').rmSync(l.file, { force: true });
  }
  return problems;
}

const seedRange = () => {
  const s = (process.env.CHECK_E3_SEEDS || '1-14').split('-').map(Number);
  return Array.from({ length: s[s.length - 1] - s[0] + 1 }, (_, i) => s[0] + i);
};

test('attack 1 (generated): every complete record once, in order, both directions; one note per record over the window', () => {
  const bad = [];
  for (const seed of seedRange()) {
    const specs = gen(u.rng(seed), false);
    const p = checkLayout(specs);
    if (p.length) bad.push(`seed ${seed} [${describe(specs)}]:\n    ${p.slice(0, 4).join('\n    ')}`);
  }
  assert.deepStrictEqual(bad, [], bad.join('\n'));
});

test('attack 1 (generated, blank lines, pages never trimmed to their limit): the same', () => {
  const bad = [];
  for (const seed of seedRange()) {
    const specs = gen(u.rng(1000 + seed), true);
    const p = checkLayout(specs, [400]);
    if (p.length) bad.push(`seed ${1000 + seed} [${describe(specs)}]:\n    ${p.slice(0, 4).join('\n    ')}`);
  }
  assert.deepStrictEqual(bad, [], bad.join('\n'));
});

// PRE-EXISTING (d4c40158 the same, outside this change): readTranscript numbers each
// record from windowStart by adding (line length + 1) per NON-EMPTY line (`lineOffset`,
// lib/transcript.js ~1349-1364), so the empty lines windowLines skips are never counted.
// Every record after a blank line in the window gets an `at` (and recordAt) too small by
// the blank lines' bytes, and a page trimmed to `limit` hands back windowStart = recordAt
// of its first kept event: the next page's `until` then cuts the record above in two and
// it is never shown (seed 6 of the generated run lost r3 this way at limit 1).
// FIXED in this tree (blank lines are counted); d4c40158 handed back r3's start minus the two blank bytes, inside r1.
test('a page trimmed to its limit after blank lines starts where its first record starts (the record above is never cut)', () => {
  const l = u.writeLayout(['r0', 'r1', { blank: 2 }, 'r3', 'r4', 'r5']);
  const R = u.NEW;
  const want = ['r5', 'r4', 'r3', 'r1', 'r0'];
  for (let limit = 1; limit <= 4; limit++) {
    const p = R.readTranscript(l.file, { until: l.size, limit });
    const shown = u.seen(p.events);
    assert.deepStrictEqual(shown, want.slice(0, limit).reverse(), `limit ${limit}`);
    const first = l.recs.find((r) => r.text === shown[0]);
    assert.strictEqual(p.windowStart, first.start, `limit ${limit}: the page starts where ${shown[0]} starts (${first.start}), not ${p.windowStart}`);
  }
  // Walking up one record at a time shows every record once, in order.
  const seen = [];
  let until = l.size;
  for (let i = 0; i < 10 && until > 0; i++) {
    const p = R.readTranscript(l.file, { until, limit: 1 });
    seen.unshift(...u.seen(p.events));
    if (p.windowStart >= until) break;
    until = p.windowStart;
  }
  assert.deepStrictEqual(seen, ['r0', 'r1', 'r3', 'r4', 'r5']);
});

test('attack 1 (edges by hand): a newline exactly at a window start, at every tail size and at the cap', () => {
  const cases = [
    // A record a byte under a tail window right above a page boundary: the window opens on the newline before it.
    ['x', 'y', { pad: TAIL - 1, text: 'under256k' }, 'z'],
    ['x', { pad: 2 * TAIL - 1, text: 'under512k', crlf: true }, 'z'],
    // The same at the cap, invisible (sparse) so it is cheap; then with a record over the window above it.
    ['x', { hole: CAP - 1 }, 'z'],
    ['x', { hole: 70 * MiB }, { hole: CAP - 1 }, 'z'],
    ['x', { hole: CAP + 1 }, { hole: CAP }, 'z'],
    // CRLF ends: a window opening on the \n of a \r\n, or on its \r.
    ['x', { pad: TAIL, text: 'crlf256k', crlf: true }, 'z'],
    ['x', { pad: TAIL + 1, text: 'crlf256k+1', crlf: true }, 'z'],
    // The newest record over the window, and over the window only by a byte, with a cut last line below it.
    ['x', { hole: CAP + 1 }, { partial: 'cut' }],
    [{ hole: CAP + 1 }],
    [{ hole: 70 * MiB }, { hole: CAP + 1 }, 'only'],
  ];
  const bad = [];
  for (const specs of cases) {
    const p = checkLayout(specs);
    if (p.length) bad.push(`[${describe(specs)}]:\n    ${p.slice(0, 4).join('\n    ')}`);
  }
  // Blank lines next to a record over the window (limit 400: no page is trimmed, see the pre-existing test).
  for (const specs of [['x', { hole: CAP + 1 }, { blank: 2 }, { hole: CAP }, 'z'], ['x', { blank: 1 }, { hole: 70 * MiB }, { blank: 1 }, 'z']]) {
    const p = checkLayout(specs, [400]);
    if (p.length) bad.push(`[${describe(specs)}]:\n    ${p.slice(0, 4).join('\n    ')}`);
  }
  assert.deepStrictEqual(bad, [], bad.join('\n'));
});

test('attack 1 (dense, at the cap): records a byte under, at, and with CRLF at the window are read whole both ways', () => {
  const cases = [
    ['a', { pad: CAP - 1, text: 'capMinus1' }, 'b'],
    ['a', { pad: CAP, text: 'capCrlf', crlf: true }, { hole: CAP + 1 }, 'b'],
    [{ pad: CAP - TAIL, text: 'capMinusTail' }, { pad: TAIL - 1, text: 'tailMinus1' }, 'b'],
  ];
  const bad = [];
  for (const specs of cases) {
    const p = checkLayout(specs);
    if (p.length) bad.push(`[${describe(specs)}]:\n    ${p.slice(0, 4).join('\n    ')}`);
  }
  assert.deepStrictEqual(bad, [], bad.join('\n'));
});

test('observation: a cut last line longer than the window (still being written) gets one note going up', () => {
  const l = u.writeLayout(['a', { partial: CAP + 5 }]);
  const w = u.walkUp(R, l.file, 400);
  assert.ifError(w.error ? new Error(w.error) : null);
  assert.deepStrictEqual(w.shown, ['a', NOTE]);
});
